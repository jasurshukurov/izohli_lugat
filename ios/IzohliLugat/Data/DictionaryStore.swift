import Foundation

enum LibrarySection: String, CaseIterable, Identifiable, Sendable {
    case dictionary, favorites, history
    var id: String { rawValue }

    fileprivate var list: String? {
        switch self {
        case .dictionary: return nil
        case .favorites: return "favorites"
        case .history: return "history"
        }
    }
}

struct WordEntry: Identifiable, Hashable, Sendable {
    let id: Int64
    let word: String
    let snippet: String
    let definition: String
    let hasHomonyms: Bool
    var isFavorite: Bool

    fileprivate init(_ row: SQLite.Row, full: Bool = false) {
        id = row.int(0)
        word = row.text(1)
        let text = row.text(2).components(separatedBy: "\n\n")[0]
            .replacingOccurrences(of: "\n", with: " ").trimmingCharacters(in: .whitespacesAndNewlines)
        if text.count > 140 {
            let prefix = text.prefix(139)
            let boundary = prefix.lastIndex(of: " ") ?? prefix.endIndex
            snippet = String(prefix[..<boundary].count >= 90 ? prefix[..<boundary] : prefix) + "…"
        } else {
            snippet = text
        }
        isFavorite = row.int(3) != 0
        hasHomonyms = row.int(4) != 0
        definition = full ? row.text(5) : ""
    }
}

struct WordPage: Sendable {
    enum Submission: Equatable, Sendable {
        case keepResults, chooseMeaning, open(Int64)
    }

    let entries: [WordEntry]
    let total: Int
    let suggestions: [WordEntry]
    var submission = Submission.keepResults
}

/// Independent of the view lifetime. Calls are serialized off the main actor.
actor DictionaryStore {
    private let dictionaryURL: URL?
    private let libraryURL: URL?
    private var connection: SQLite?

    init(dictionaryURL: URL? = Bundle.main.url(forResource: "dictionary", withExtension: "sqlite"),
         libraryURL: URL? = nil) {
        self.dictionaryURL = dictionaryURL
        self.libraryURL = libraryURL
    }

    private func database() throws -> SQLite {
        if let connection { return connection }
        guard let dictionaryURL else { throw SQLite.Failure.missingBook }
        let library = try libraryURL ?? FileManager.default.url(for: .applicationSupportDirectory,
                                                                in: .userDomainMask, appropriateFor: nil,
                                                                create: true).appendingPathComponent("library.sqlite")
        let db = try SQLite(library: library, book: dictionaryURL)
        connection = db
        return db
    }

    // Identical spellings are adjacent in the complete dictionary. Check its
    // indexed neighbors even when a page or the user's list has one meaning.
    private static let columns = """
        SELECT b.entry_id, i.latin, substr(i.latin_def, b.preview, 141),
               EXISTS(SELECT 1 FROM favorites WHERE entry_id = b.entry_id),
               EXISTS(SELECT 1 FROM book.browse n JOIN book.izohli other ON other.id = n.entry_id
                      WHERE n.position IN (b.position - 1, b.position + 1) AND other.latin = i.latin)
        """
    private static let joinBook = " FROM book.browse b JOIN book.izohli i ON i.id = b.entry_id"

    /// Search begins with indexed exact and prefix matches. Only a miss scans for an infix.
    func page(in section: LibrarySection, query: String = "", offset: Int = 0, limit: Int = 64) throws -> WordPage {
        try Task.checkCancellation()
        guard offset >= 0, (1...512).contains(limit) else { throw SQLite.Failure.invalidPage }
        let db = try database()
        let normalized = SearchKey.normalize(query)
        let folded = normalized.replacingOccurrences(of: "'", with: "")
        let pagination: [SQLite.Binding] = [.integer(Int64(limit)), .integer(Int64(offset))]
        let membership = section.list.map { " JOIN \($0) m ON m.entry_id = b.entry_id" } ?? ""
        if normalized.isEmpty {
            let count = try db.scalar("SELECT count(*) FROM book.browse b" + membership)
            let order = section == .dictionary ? "b.position" : "m.seq DESC"
            let entries = try db.query(Self.columns + Self.joinBook + membership +
                                       " ORDER BY " + order + " LIMIT ? OFFSET ?", pagination) { WordEntry($0) }
            return WordPage(entries: entries, total: Int(count), suggestions: [])
        }
        if folded.isEmpty || folded.utf16.count > 256 {
            return WordPage(entries: [], total: 0, suggestions: [])
        }

        let from = " FROM book.search s JOIN book.browse b ON b.entry_id = s.entry_id" + membership
        var predicate = " WHERE s.folded >= ? AND s.folded < ?"
        var terms: [SQLite.Binding] = [.text(folded), .text(folded + "\u{FFFF}")]
        let countSQL = "SELECT count(DISTINCT s.entry_id)" + from
        var count = try db.scalar(countSQL + predicate, terms)
        if count == 0 && folded.count >= 2 {
            predicate = " WHERE instr(s.folded, ?) > 0"
            terms = [.text(folded)]
            count = try db.scalar(countSQL + predicate, terms)
        }
        try Task.checkCancellation()
        if count == 0 {
            let suggestions = section == .dictionary && offset == 0 ? try alternatives(folded, normalized: normalized, db: db) : []
            return WordPage(entries: [], total: 0, suggestions: suggestions)
        }

        // Several aliases can refer to the same entry. Deduplicate before pagination.
        let order = section == .dictionary ? "b.position" : "-m.seq"
        let ranked = """
            SELECT b.entry_id, b.preview, b.position, \(order) AS sort_key,
                min((CASE WHEN s.normalized = ? THEN 0 WHEN s.folded = ? THEN 2
                     WHEN instr(s.normalized, ?) = 1 THEN 4 ELSE 6 END) + (1 - s.canonical)) AS relevance
            \(from) \(predicate)
            GROUP BY s.entry_id ORDER BY relevance, sort_key LIMIT ? OFFSET ?
            """
        let sql = Self.columns + ", b.relevance FROM (\(ranked)) b JOIN book.izohli i ON i.id = b.entry_id ORDER BY b.relevance, b.sort_key"
        let ranks: [SQLite.Binding] = [.text(normalized), .text(folded), .text(normalized)]
        let rows = try db.query(sql, ranks + terms + pagination) { (entry: WordEntry($0), rank: $0.int(5)) }
        var page = WordPage(entries: rows.map(\.entry), total: Int(count), suggestions: [])
        // Return considers exact spellings (0–1) before folded ones (2–3).
        // The low bit marks an alias, which can hide a second meaning even
        // when the displayed spelling differs. Prefixes and infixes stay in the list.
        guard offset == 0, let first = rows.first, count == 1 || rows.count > 1,
              first.rank < 2 || (first.rank < 4 && !normalized.contains("'")) else { return page }
        let ambiguous = rows.count > 1 && rows[1].rank / 2 == first.rank / 2
        page.submission = ambiguous ? .chooseMeaning : .open(first.entry.id)
        return page
    }

    private func alternatives(_ key: String, normalized: String, db: SQLite) throws -> [WordEntry] {
        guard (3...48).contains(key.utf8.count), key.utf8.allSatisfy({ (97...122).contains($0) || $0 == 45 }) else {
            return []
        }
        var forms = [WordEntry]()
        for form in Spelling.forms(normalized) {
            try Task.checkCancellation()
            let folded = form.replacingOccurrences(of: "'", with: "")
            // Each suggestion row opens a definition directly. Offer all
            // homonyms for that spelling, with a folded fallback for keyboards
            // lacking the Uzbek apostrophe.
            let entries = try db.query(Self.columns + Self.joinBook + """
                 JOIN book.search s ON s.entry_id = b.entry_id
                WHERE s.folded = ? AND s.canonical = 1
                ORDER BY (s.normalized = ?) DESC, b.position
                """, [.text(folded), .text(form)]) { WordEntry($0) }
            let exact = entries.filter { SearchKey.normalize($0.word) == form }
            for entry in exact.isEmpty ? entries : exact where !forms.contains(where: { $0.id == entry.id }) {
                forms.append(entry)
            }
        }
        if !forms.isEmpty { return forms }
        let count = key.utf8.count
        let distance = count < 6 ? 1 : 2
        let middle = String(key.dropFirst((count - 2) / 2).prefix(2))
        let candidates = try db.query("""
            SELECT entry_id, folded FROM book.search
            WHERE canonical = 1 AND length(folded) BETWEEN ? AND ?
              AND (substr(folded, 1, 1) = ? OR substr(folded, -1) = ? OR instr(folded, ?) > 0)
            """, [.integer(Int64(count - distance)), .integer(Int64(count + distance)),
                   .text(String(key.prefix(1))), .text(String(key.suffix(1))), .text(middle)]) {
            ($0.int(0), $0.text(1))
        }
        let ids = try Spelling.suggest(key, candidates: candidates, maxDistance: distance)
        return try ids.flatMap { id -> [WordEntry] in
            guard let spelling = candidates.first(where: { $0.0 == id })?.1 else { return [] }
            return try db.query(Self.columns + Self.joinBook + """
                 JOIN book.search s ON s.entry_id = b.entry_id
                WHERE s.folded = ? AND s.canonical = 1 ORDER BY b.position
                """, [.text(spelling)]) { WordEntry($0) }
        }
    }

    func firstOffset(for letter: String) throws -> Int? {
        let index = try database().scalar("SELECT coalesce(min(position), -1) FROM book.browse WHERE initial = ?",
                                          [.text(SearchKey.normalize(letter))])
        return index < 0 ? nil : Int(index)
    }

    func randomEntry() throws -> WordEntry? {
        let db = try database()
        let total = try db.scalar("SELECT count(*) FROM book.browse")
        guard total > 0 else { return nil }
        let id = try db.scalar("SELECT entry_id FROM book.browse WHERE position = ?",
                               [.integer(Int64.random(in: 0..<total))])
        return try entry(id: id)
    }

    func entry(id: Int64, recordVisit: Bool = false) throws -> WordEntry? {
        let db = try database()
        let sql = Self.columns + ", i.latin_def" + Self.joinBook + " WHERE b.entry_id = ?"
        guard let value = try db.query(sql, [.integer(id)], map: { WordEntry($0, full: true) }).first else { return nil }
        if recordVisit {
            try Task.checkCancellation()
            try db.transaction {
                try db.execute("INSERT OR REPLACE INTO history(entry_id) VALUES (?)", [.integer(id)])
                try db.execute("DELETE FROM history WHERE seq IN (SELECT seq FROM history ORDER BY seq DESC LIMIT -1 OFFSET 200)")
            }
        }
        return value
    }

    func setFavorite(_ favorite: Bool, for id: Int64) throws {
        let statement = favorite
            ? "INSERT OR IGNORE INTO favorites(entry_id) SELECT entry_id FROM book.browse WHERE entry_id = ?"
            : "DELETE FROM favorites WHERE entry_id = ?"
        try database().execute(statement, [.integer(id)])
    }

    func removeFromHistory(_ id: Int64) throws {
        try database().execute("DELETE FROM history WHERE entry_id = ?", [.integer(id)])
    }

    func clear(_ section: LibrarySection) throws {
        guard let table = section.list else { throw SQLite.Failure.invalidSection }
        try database().execute("DELETE FROM " + table)
    }
}
