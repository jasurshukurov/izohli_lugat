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

fileprivate struct PhrasePreview {
    let start: Int
    let text: String
}

/// Fit complete words when possible. A space in the final allowed position
/// leaves exactly enough room for the ellipsis.
enum PreviewText {
    static func clipped(_ text: String, limit: Int, minimum: Int) -> String {
        let sample = text.prefix(limit)
        guard sample.endIndex != text.endIndex else { return text }
        var prefix = sample.dropLast()
        if let boundary = sample.lastIndex(of: " "), sample[..<boundary].count >= minimum {
            prefix = sample[..<boundary]
        }
        return String(prefix) + (prefix.last == "…" ? "" : "…")
    }
}

struct WordEntry: Identifiable, Hashable, Sendable {
    let id: Int64
    let word: String
    let snippet: String
    let definition: String
    let hasHomonyms: Bool
    let phraseStart: Int?
    var isFavorite: Bool

    fileprivate init(_ row: SQLite.Row, full: Bool = false, phrase: PhrasePreview? = nil) {
        id = row.int(0)
        word = row.text(1)
        phraseStart = phrase?.start
        snippet = Self.snippet(phrase?.text ?? row.text(2))
        isFavorite = row.int(3) != 0
        hasHomonyms = row.int(4) != 0
        definition = full ? row.text(5) : ""
    }

    static func snippet(_ source: String) -> String {
        let text = source.components(separatedBy: "\n\n")[0]
            .replacingOccurrences(of: "\n", with: " ").trimmingCharacters(in: .whitespacesAndNewlines)
        return PreviewText.clipped(text, limit: 140, minimum: 90)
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
    var libraryUnavailable = false
}

/// Independent of the view lifetime. Calls are serialized off the main actor.
actor DictionaryStore {
    // A lookup and its visit span two actor calls. Reserve user actions
    // before the first await so a later clear wins, including its bookmark
    // notification to open readers. Searches never wait on this queue.
    @MainActor
    final class LibraryOrder {
        nonisolated init() {}
        private var tail: Task<Void, Never>?

        @discardableResult
        func enqueue(_ operation: @escaping @MainActor () async -> Void) -> Task<Void, Never> {
            let previous = tail
            let next = Task {
                await previous?.value
                await operation()
            }
            tail = next
            return next
        }
    }

    nonisolated let libraryOrder = LibraryOrder()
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
        let db: SQLite
        do {
            let library = try libraryURL ?? FileManager.default.url(for: .applicationSupportDirectory,
                                                                    in: .userDomainMask, appropriateFor: nil,
                                                                    create: true).appendingPathComponent("library.sqlite")
            db = try SQLite(library: library, book: dictionaryURL)
        } catch {
            // An inaccessible personal database must not lock readers out of
            // the bundled book. Never remove or replace the original file.
            db = try SQLite(library: nil, book: dictionaryURL)
        }
        connection = db
        return db
    }

    private func writableLibrary() throws -> SQLite {
        let db = try database()
        guard !db.isFallback else { throw SQLite.Failure.libraryUnavailable }
        return db
    }

    func retryLibrary() throws {
        if connection?.isFallback == true { connection = nil }
        _ = try writableLibrary()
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

    /// A complete expression can refer to a passage deep inside a headword.
    /// Resolve its exact spelling once per page, leaving prefix matches alone.
    private func phrases(for lookup: String, db: SQLite) throws -> [Int64: PhrasePreview] {
        guard lookup.contains(" "), lookup.utf16.count <= 256,
              try db.scalar("SELECT count(*) FROM book.sqlite_master WHERE type = 'table' AND name = 'phrase'") != 0
        else { return [:] }
        let folded = lookup.replacingOccurrences(of: "'", with: "")
        let matches = try db.query("""
            SELECT p.entry_id, p.preview, substr(i.latin_def, p.preview, 141)
            FROM book.phrase p JOIN book.izohli i ON i.id = p.entry_id
            WHERE p.folded = ? AND p.preview BETWEEN 1 AND length(i.latin_def)
            """, [.text(folded)]) { row in
            (row.int(0), PhrasePreview(start: Int(row.int(1)), text: row.text(2)))
        }
        return Dictionary(uniqueKeysWithValues: matches)
    }

    /// Search begins with indexed exact and prefix matches. Only a miss scans for an infix.
    func page(in section: LibrarySection, query: String = "", offset: Int = 0, limit: Int = 64) throws -> WordPage {
        try Task.checkCancellation()
        guard offset >= 0, (1...512).contains(limit) else { throw SQLite.Failure.invalidPage }
        let db = try database()
        var result = try page(in: section, query: query, offset: offset, limit: limit, db: db)
        result.libraryUnavailable = db.isFallback
        return result
    }

    private func page(in section: LibrarySection, query: String, offset: Int, limit: Int, db: SQLite) throws -> WordPage {
        let lookup = SearchKey.lookup(query)
        var normalized = lookup
        // A printed alias can itself end in punctuation (БЕГИМ:).
        let literal = SearchKey.normalize(query)
        if literal != normalized, !literal.isEmpty, literal.utf16.count <= 256,
           try db.scalar("SELECT EXISTS(SELECT 1 FROM book.search WHERE folded = ? AND normalized = ?)",
                         [.text(literal.replacingOccurrences(of: "'", with: "")), .text(literal)]) != 0 {
            normalized = literal
        }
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

        let browse = " JOIN book.browse b ON b.entry_id = s.entry_id" + membership
        var from = " FROM book.search s" + browse
        var predicate = " WHERE s.folded >= ? AND s.folded < ?"
        var terms: [SQLite.Binding] = [.text(folded), .text(folded + "\u{FFFF}")]
        let countSQL = "SELECT count(DISTINCT s.entry_id)" + from
        var count = try db.scalar(countSQL + predicate, terms)
        let substring = count == 0 && folded.count >= 2
        if substring {
            predicate = " WHERE instr(s.folded, ?) > 0"
            terms = [.text(folded)]
            count = try db.scalar(countSQL + predicate, terms)
        }
        try Task.checkCancellation()
        if count == 0 {
            let suggestions = section == .dictionary && offset == 0 ? try alternatives(folded, normalized: normalized, db: db) : []
            return WordPage(entries: [], total: 0, suggestions: suggestions)
        }

        // Preserve exact spellings, aliases and true prefixes. If only an infix
        // (aytaman in qaytaman) or folded spelling matches, put every verified
        // sense of the infinitive first. Rank -1 never triggers keyboard submission.
        var inferredRank = ""
        if section == .dictionary, let verb = Spelling.presentInfinitive(normalized) {
            let hasPrefix = substring ? false : try db.scalar(
                "SELECT EXISTS(SELECT 1 FROM book.search s" + predicate + " AND instr(s.normalized, ?) = 1)",
                terms + [.text(normalized)]) != 0
            if !hasPrefix {
                from = " FROM (SELECT s.*, 0 AS inferred FROM book.search s" + predicate
                    + " UNION ALL SELECT s.*, 1 AS inferred FROM book.search s"
                    + " WHERE s.folded = ? AND s.normalized = ? AND s.canonical = 1) s" + browse
                predicate = ""
                terms += [.text(verb.replacingOccurrences(of: "'", with: "")), .text(verb)]
                count = try db.scalar("SELECT count(DISTINCT s.entry_id)" + from, terms)
                inferredRank = "WHEN s.inferred = 1 THEN -1 "
            }
        }

        // Several aliases can refer to the same entry. Deduplicate before pagination.
        let order = section == .dictionary ? "b.position" : "-m.seq"
        let ranked = """
            SELECT b.entry_id, b.preview, b.position, \(order) AS sort_key,
                min((CASE \(inferredRank)WHEN s.normalized = ? THEN 0 WHEN s.folded = ? THEN 2
                     WHEN instr(s.normalized, ?) = 1 THEN 4 ELSE 6 END) + (1 - s.canonical)) AS relevance
            \(from) \(predicate)
            GROUP BY s.entry_id ORDER BY relevance, sort_key LIMIT ? OFFSET ?
            """
        let sql = Self.columns + ", b.relevance FROM (\(ranked)) b JOIN book.izohli i ON i.id = b.entry_id ORDER BY b.relevance, b.sort_key"
        let ranks: [SQLite.Binding] = [.text(normalized), .text(folded), .text(normalized)]
        let previews = try phrases(for: lookup, db: db)
        let rows = try db.query(sql, ranks + terms + pagination) {
            (entry: WordEntry($0, phrase: previews[$0.int(0)]), rank: $0.int(5))
        }
        var page = WordPage(entries: rows.map(\.entry), total: Int(count), suggestions: [])
        // Return considers exact spellings (0–1) before folded ones (2–3).
        // The low bit marks an alias, which can hide a second meaning even
        // when the displayed spelling differs. Prefixes and infixes stay in the list.
        guard offset == 0, let first = rows.first, first.rank >= 0, count == 1 || rows.count > 1,
              first.rank < 2 || (first.rank < 4 && !normalized.contains("'")) else { return page }
        let ambiguous = rows.count > 1 && rows[1].rank / 2 == first.rank / 2
        page.submission = ambiguous ? .chooseMeaning : .open(first.entry.id)
        return page
    }

    private func alternatives(_ key: String, normalized: String, db: SQLite) throws -> [WordEntry] {
        guard (3...48).contains(key.utf8.count), key.utf8.allSatisfy({ (97...122).contains($0) || $0 == 45 }) else {
            return []
        }
        // Compare every root before choosing a tier. Keep bormoq ahead of
        // bo‘ramoq for borayotgan and include the alias sog‘liq for sog‘liqni.
        var tiers = Array(repeating: [WordEntry](), count: 4)
        for form in Spelling.forms(normalized) {
            try Task.checkCancellation()
            let folded = form.replacingOccurrences(of: "'", with: "")
            let entries = try db.query(Self.columns + ", s.normalized, s.canonical" + Self.joinBook + """
                 JOIN book.search s ON s.entry_id = b.entry_id
                WHERE s.folded = ?
                ORDER BY b.position
                """, [.text(folded)]) { row in
                // Match the exact and folded ranks used by the main search.
                let rank = (form == row.text(5) ? 0 : 2) + (row.int(6) == 1 ? 0 : 1)
                return (entry: WordEntry(row), rank: rank)
            }
            // These rows open directly. Preserve every homonym, once per entry.
            for hit in entries where !tiers[hit.rank].contains(where: { $0.id == hit.entry.id }) {
                tiers[hit.rank].append(hit.entry)
            }
        }
        if let forms = tiers.first(where: { !$0.isEmpty }) { return forms }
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

    func entry(id: Int64, query: String = "", recordVisit: Bool = false) throws -> WordEntry? {
        let db = try database()
        let phrase = try phrases(for: SearchKey.lookup(query), db: db)[id]
        let sql = Self.columns + ", i.latin_def" + Self.joinBook + " WHERE b.entry_id = ?"
        guard let value = try db.query(sql, [.integer(id)], map: {
            WordEntry($0, full: true, phrase: phrase)
        }).first else { return nil }
        if recordVisit {
            try Task.checkCancellation()
            try self.recordVisit(id)
        }
        return value
    }

    func recordVisit(_ id: Int64) throws {
        let db = try writableLibrary()
        let key: [SQLite.Binding] = [.integer(id)]
        try db.transaction {
            guard try db.scalar("SELECT count(*) FROM book.browse WHERE entry_id = ?", key) == 1 else { return }
            // SQLite does not count rows implicitly deleted by REPLACE. Only
            // move this entry, even if a restored table has extra unique keys.
            if try db.scalar("SELECT count(*) FROM history WHERE entry_id = ?", key) != 0 {
                try db.changeList("DELETE FROM history WHERE entry_id = ?", key, expecting: 1)
            }
            try db.changeList("INSERT OR ABORT INTO history(entry_id) VALUES (?)", key, expecting: 1)
            let limit: Int64 = 200
            let count = try db.scalar("SELECT count(*) FROM history")
            if count > limit {
                try db.changeList("DELETE FROM history WHERE seq IN (SELECT seq FROM history ORDER BY seq DESC LIMIT -1 OFFSET ?)",
                                  [.integer(limit)], expecting: count - limit)
            }
            guard try db.scalar("SELECT entry_id FROM history ORDER BY seq DESC LIMIT 1") == id else {
                throw SQLite.Failure.listWriteFailed
            }
        }
    }

    func setFavorite(_ favorite: Bool, for id: Int64) throws {
        let db = try writableLibrary()
        let key: [SQLite.Binding] = [.integer(id)]
        func saved() throws -> Bool? {
            try db.query("""
                SELECT EXISTS(SELECT 1 FROM favorites WHERE entry_id = b.entry_id)
                FROM book.browse b WHERE b.entry_id = ?
                """, key) { $0.int(0) != 0 }.first
        }
        try db.transaction {
            // Keep repeated requests idempotent without suppressing unrelated
            // constraint failures in a restored library. Unknown IDs are ignored.
            guard let current = try saved(), current != favorite else { return }
            let statement = favorite ? "INSERT OR ABORT INTO favorites(entry_id) VALUES (?)"
                                     : "DELETE FROM favorites WHERE entry_id = ?"
            try db.changeList(statement, key, expecting: 1)
            // A trigger can silently skip or reverse a change. Only publish a
            // bookmark to the reader and other windows after it has stuck.
            guard try saved() == favorite else { throw SQLite.Failure.listWriteFailed }
        }
    }

    func removeFromHistory(_ id: Int64) throws {
        try deleteRows("history WHERE entry_id = ?", [.integer(id)])
    }

    func clear(_ section: LibrarySection) throws {
        guard let table = section.list else { throw SQLite.Failure.invalidSection }
        try deleteRows(table)
    }

    private func deleteRows(_ target: String, _ keys: [SQLite.Binding] = []) throws {
        let db = try writableLibrary()
        try db.transaction {
            let count = try db.scalar("SELECT count(*) FROM " + target, keys)
            guard count > 0 else { return }
            try db.changeList("DELETE FROM " + target, keys, expecting: count)
        }
    }
}
