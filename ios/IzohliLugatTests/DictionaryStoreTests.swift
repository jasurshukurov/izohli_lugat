import Foundation
import XCTest
@testable import IzohliLugat

/// Every test uses the exact book included in the app and a separate, disposable library.
final class DictionaryStoreTests: XCTestCase {
    private let folder = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
    private var library: URL { folder.appendingPathComponent("test library.sqlite") }
    private var store: DictionaryStore { DictionaryStore(libraryURL: library) }

    override func tearDownWithError() throws {
        if FileManager.default.fileExists(atPath: folder.path) {
            try FileManager.default.removeItem(at: folder)
        }
        try super.tearDownWithError()
    }

    func testSharedSearchIndexMatchesAllHeadwords() throws {
        let url = try XCTUnwrap(Bundle.main.url(forResource: "dictionary", withExtension: "sqlite"))
        let db = try SQLite(library: library, book: url)
        let count = try db.scalar("SELECT count(*) FROM book.izohli")
        XCTAssertGreaterThan(count, 31_000)
        XCTAssertEqual(count, try db.scalar("SELECT count(*) FROM book.browse"))
        let badKeys = try db.query("""
            SELECT i.latin, s.normalized, s.folded FROM book.search s
            JOIN book.izohli i ON i.id = s.entry_id WHERE s.canonical = 1
            """) { row -> String? in
                let key = SearchKey.normalize(row.text(0))
                return key == row.text(1) && key.replacingOccurrences(of: "'", with: "") == row.text(2)
                    ? nil : row.text(0)
            }
        XCTAssertEqual(Int64(badKeys.count), count)
        XCTAssertEqual(badKeys.compactMap { $0 }.prefix(5), [])
        XCTAssertThrowsError(try db.execute("DELETE FROM book.izohli WHERE 0"))
    }

    func testInvisibleFormattingDoesNotBreakTransliteration() {
        XCTAssertEqual(SearchKey.normalize("баталь\u{200B}он"), "batalyon")
        XCTAssertEqual(SearchKey.normalize("объ\u{200B}ект"), "obyekt")
        XCTAssertEqual(SearchKey.normalize("конституц\u{200B}ия"), "konstitutsiya")
        XCTAssertEqual(SearchKey.normalize("  GʿO‵ZA—OʼZBEK"), "g'o'za-o'zbek")
    }

    func testMixedScriptsApostrophesAndLiteralSearch() async throws {
        let db = store
        for (expected, inputs) in [
            ("kitob", ["КИТОБ", " kiTOb ", "kİtob", "ki\u{200B}tob"]),
            ("o'zbek", ["ўзбек", "o’zbek", "o‘zbek", "oʻzbek", "O'ZBEK", "o'zbеk", "ozbek"]),
            ("go'zal", ["гўзал", "go‘zal", "go\u{60}zal", "goʼzal"]),
            ("sog'lik", ["sog‘liq", "соғлиқ"]), ("bilmoq", ["bilgan"]),
            ("shovqin", ["shovqin"]), ("shovqin-suron", ["шовқин-сурон"]),
            ("ot", ["ОТ", "ot"]), ("o't", ["ЎТ", "o‘t"])
        ] {
            for input in inputs {
                let page = try await db.page(in: .dictionary, query: input)
                let entry = try XCTUnwrap(page.entries.first, input)
                XCTAssertEqual(SearchKey.normalize(entry.word), expected, input)
                XCTAssertFalse(entry.snippet.isEmpty)
                XCTAssertLessThanOrEqual(entry.snippet.count, 140)
                XCTAssertTrue(entry.definition.isEmpty)
                let full = try await db.entry(id: entry.id)
                XCTAssertFalse(try XCTUnwrap(full).definition.isEmpty)
            }
        }
        let suggestions = try await db.page(in: .dictionary, query: "ktiob")
        XCTAssertEqual(suggestions.total, 0)
        XCTAssertEqual(suggestions.suggestions.first?.word, "kitob")
        let infix = try await db.page(in: .dictionary, query: "itobxo")
        XCTAssertTrue(try XCTUnwrap(infix.entries.first).word.contains("itobxo"))
        for literal in ["%", "_", "'", "' OR 1=1 --", "no such word 8834", String(repeating: "a", count: 257)] {
            let result = try await db.page(in: .dictionary, query: literal)
            XCTAssertEqual(result.total, 0)
            XCTAssertTrue(result.entries.isEmpty)
        }
        let history = try await db.page(in: .history)
        XCTAssertEqual(history.total, 0)
    }

    func testInflectedWordsSuggestExistingEntriesWithoutRecordingVisits() async throws {
        let db = store
        for (input, root) in [
            ("kitoblarimdan", "kitob"), ("КИТОБЛАРИМНИ", "kitob"), ("kitoblaringizning", "kitob"),
            ("daraxtga", "daraxt"), ("qishlog‘ingiz", "qishloq"), ("yuragim", "yurak"),
            ("o‘g‘lim", "o‘g‘il"), ("uylarda", "uy"), ("lug‘atimdagi", "lug‘at"),
            ("o‘qiyapman", "o‘qimoq"), ("ishlayapman", "ishlamoq"), ("o‘qidim", "o‘qimoq"),
            ("chiqqan", "chiqmoq"), ("chiqqanlar", "chiqmoq"), ("эккан", "ekmoq"),
            ("haqiqatdan", "haqiqat"), ("darsini", "dars"), ("onangiz", "ona"),
            ("onangdan", "ona"), ("qalamni", "qalam"), ("ismga", "ism"),
            ("o‘qiyotgan", "o‘qimoq"), ("ishlayotgan", "ishlamoq"), ("ketayotgan", "ketmoq")
        ] {
            let result = try await db.page(in: .dictionary, query: input)
            XCTAssertEqual(result.total, 0, input)
            XCTAssertEqual(result.suggestions.first?.word, root, input)
        }
        let ambiguous = try await db.page(in: .dictionary, query: "yozgan")
        let exact = try await db.page(in: .dictionary, query: "yozmoq")
        XCTAssertEqual(ambiguous.suggestions.map(\.id), exact.entries.filter { $0.word == "yozmoq" }.map(\.id))
        XCTAssertGreaterThan(ambiguous.suggestions.count, 1)
        XCTAssertTrue(ambiguous.suggestions.allSatisfy(\.hasHomonyms))
        let passive = try await db.page(in: .dictionary, query: "tikilgan")
        XCTAssertEqual(Set(passive.suggestions.map(\.word)), ["tikmoq", "tikilmoq"])
        let homonyms = try await db.page(in: .dictionary, query: "otlarga")
        XCTAssertEqual(Set(homonyms.suggestions.map(\.word)), ["ot"])
        let recent = try await db.page(in: .history)
        XCTAssertEqual(recent.total, 0)
    }

    func testAlphabetAndPagination() async throws {
        let db = store
        var previous = -1
        let alphabet = "A B D E F G H I J K L M N O P Q R S T U V X Y Z O‘ G‘ Sh Ch"
        for letter in alphabet.components(separatedBy: " ") {
            let position = try await db.firstOffset(for: letter)
            let offset = try XCTUnwrap(position, letter)
            XCTAssertGreaterThan(offset, previous)
            let page = try await db.page(in: .dictionary, offset: offset, limit: 1)
            let entry = try XCTUnwrap(page.entries.first)
            XCTAssertTrue(SearchKey.normalize(entry.word).hasPrefix(SearchKey.normalize(letter)))
            previous = offset
        }
        let invalid = try await db.firstOffset(for: "?!")
        XCTAssertNil(invalid)
        let all = try await db.page(in: .dictionary, query: "kit", limit: 512)
        var seen = [Int64]()
        for offset in stride(from: 0, to: all.total, by: 7) {
            let page = try await db.page(in: .dictionary, query: "kit", offset: offset, limit: 7)
            seen.append(contentsOf: page.entries.map(\.id))
        }
        XCTAssertEqual(Set(seen).count, all.total)
        XCTAssertEqual(Array(seen.prefix(512)), all.entries.map(\.id))
        let end = try await db.page(in: .dictionary, query: "kit", offset: all.total)
        XCTAssertTrue(end.entries.isEmpty)
    }

    func testHomonymsMatchPrintedSpellingsAcrossAllPages() async throws {
        let db = store
        var counts = [String: Int]()
        var flagged = [String: Int]()
        var meanings = [String: Set<String>]()
        var offset = 0
        while true {
            let page = try await db.page(in: .dictionary, offset: offset, limit: 512)
            guard !page.entries.isEmpty else { return XCTFail("Missing page at offset \(offset)") }
            for entry in page.entries {
                counts[entry.word, default: 0] += 1
                if entry.hasHomonyms {
                    flagged[entry.word, default: 0] += 1
                    meanings[entry.word, default: []].insert(entry.snippet)
                }
            }
            offset += page.entries.count
            if offset == page.total { break }
        }
        let repeated = counts.filter { $0.value > 1 }
        XCTAssertFalse(repeated.isEmpty)
        XCTAssertEqual(flagged, repeated)
        XCTAssertEqual(meanings.mapValues(\.count), repeated)
    }

    func testDifferentMeaningsHaveIndependentBookmarks() async throws {
        let db = store
        let results = try await db.page(in: .dictionary, query: "ota")
        let entries = results.entries.filter { $0.word == "ota" }
        let first = try XCTUnwrap(entries.first)
        let second = try XCTUnwrap(entries.dropFirst().first)
        XCTAssertNotEqual(first.id, second.id)
        for (index, entry) in [first, second].enumerated() {
            let page = try await db.page(in: .dictionary, query: "ota", offset: index, limit: 1)
            XCTAssertEqual(page.entries.map(\.id), [entry.id])
            XCTAssertTrue(try XCTUnwrap(page.entries.first).hasHomonyms)
        }
        try await db.setFavorite(true, for: second.id)
        let a = try await db.entry(id: first.id)
        let b = try await db.entry(id: second.id, recordVisit: true)
        XCTAssertNotEqual(a?.definition, b?.definition)
        XCTAssertFalse(try XCTUnwrap(a).isFavorite)
        XCTAssertTrue(try XCTUnwrap(b).isFavorite)
        XCTAssertTrue(try XCTUnwrap(b).hasHomonyms)
        for section in [LibrarySection.favorites, .history] {
            for query in ["", "ОТА"] {
                let page = try await db.page(in: section, query: query)
                XCTAssertEqual(page.entries.map(\.id), [second.id])
                let isolated = try XCTUnwrap(page.entries.first)
                XCTAssertTrue(isolated.hasHomonyms)
                XCTAssertEqual(isolated.snippet, second.snippet)
            }
        }
    }

    func testRestoredArticlesAndPhrasesLeadToTheIntendedDefinition() async throws {
        let db = store
        let expected: [(String, Int64)] = [
            ("qor", 50028), ("қорақўтир", 21021), ("yop", 40512),
            ("кўпайтма", 40555), ("yoshlay", 40557), ("билмасам", 3315),
            ("кўзингга қара", 12898), ("qovog‘idan qor yog‘adi", 50036),
            ("қилдан қийиқ ахтармоқ", 50679), ("ддт", 5641)
        ]
        for (query, id) in expected {
            let result = try await db.page(in: .dictionary, query: query)
            XCTAssertEqual(result.entries.first?.id, id, query)
        }
        let entries = try await db.page(in: .dictionary, query: "дўқ", limit: 2).entries
        XCTAssertEqual(entries.map(\.id), [6551, 40558])
        XCTAssertTrue(entries.allSatisfy(\.hasHomonyms))
        try await db.setFavorite(true, for: 40558)
        let saved = try await db.page(in: .favorites, query: "do‘q")
        XCTAssertEqual(saved.entries.map(\.id), [40558])
        let second = try await db.entry(id: 40558)
        let first = try await db.entry(id: 6551)
        XCTAssertTrue(try XCTUnwrap(second).definition.contains("ovoz"))
        XCTAssertFalse(try XCTUnwrap(first).definition.contains("Do‘q etgan ovoz"))
    }

    func testExactPhrasesUseTheIndexedPassageWithoutCreatingVisits() async throws {
        let db = store
        let url = try XCTUnwrap(Bundle.main.url(forResource: "dictionary", withExtension: "sqlite"))
        let book = try SQLite(library: library, book: url)
        let anchors = try book.query("""
            SELECT p.folded, p.entry_id, p.preview, substr(i.latin_def, p.preview, 141)
            FROM book.phrase p JOIN book.izohli i ON i.id = p.entry_id
            """) { ($0.text(0), $0.int(1), Int($0.int(2)), $0.text(3)) }
        XCTAssertFalse(anchors.isEmpty)
        for (query, id, position, text) in anchors {
            let page = try await db.page(in: .dictionary, query: query)
            let row = try XCTUnwrap(page.entries.first { $0.id == id }, query)
            XCTAssertTrue(row.definition.isEmpty)
            XCTAssertEqual(row.phraseStart, position, query)
            XCTAssertEqual(row.snippet, WordEntry.snippet(text), query)
            let loaded = try await db.entry(id: id, query: query)
            let article = try XCTUnwrap(loaded)
            XCTAssertEqual(article.snippet, row.snippet, query)
            XCTAssertEqual(article.phraseStart, position, query)
            let offset = try XCTUnwrap(DefinitionText(article.definition).phraseLocation(startingAt: position))
            XCTAssertTrue((article.definition as NSString).substring(from: offset).hasPrefix(text), query)
        }
        let examples: [(String, Int64, String)] = [
            ("«КЎЗИНГГА ҚАРА!»", 12898, "Ko‘zingga qara"),
            ("жон сақламоқ", 11300, "Jon saqlamoq"),
            ("sigir yili", 23993, "Sigir yili"),
            ("sir boy bermoq", 2702, "Sir boy bermoq")
        ]
        for (query, id, start) in examples {
            let page = try await db.page(in: .dictionary, query: query)
            XCTAssertEqual(page.submission, .open(id), query)
            XCTAssertTrue(try XCTUnwrap(page.entries.first).snippet.hasPrefix(start), query)
        }
        // A shorter prefix, a different entry, and a multiword headword without
        // a phrase index use the dictionary's usual first preview.
        for (query, id) in [("kozingga qar", 12898), ("bir necha", 3440)] {
            let page = try await db.page(in: .dictionary, query: query)
            let ordinary = try await db.entry(id: Int64(id))
            XCTAssertEqual(page.entries.first?.id, Int64(id))
            XCTAssertEqual(page.entries.first?.snippet, ordinary?.snippet)
            XCTAssertNil(page.entries.first?.phraseStart)
        }
        let unrelated = try await db.entry(id: 11300, query: "sir boy bermoq")
        XCTAssertNil(unrelated?.phraseStart)
        let wildcard = try await db.page(in: .dictionary, query: "kozingga *qara")
        XCTAssertEqual(wildcard.total, 0)
        XCTAssertTrue(wildcard.suggestions.isEmpty)
        let history = try await db.page(in: .history)
        XCTAssertEqual(history.total, 0)
    }

    func testRecentWordsAndSavedEntriesPersistSeparately() async throws {
        let db = store
        let entries = try await db.page(in: .dictionary, limit: 203).entries
        for entry in entries {
            _ = try await db.entry(id: entry.id, recordVisit: true)
        }
        for entry in entries.prefix(25) { try await db.setFavorite(true, for: entry.id) }
        let item = try XCTUnwrap(entries.last)
        let first = try XCTUnwrap(entries.first)
        try await db.setFavorite(true, for: first.id)
        try await db.setFavorite(true, for: first.id)
        try await db.setFavorite(true, for: -1)
        let invalid = try await db.entry(id: -1, recordVisit: true)
        XCTAssertNil(invalid)

        let reopened = store
        let recent = try await reopened.page(in: .history, limit: 250)
        XCTAssertEqual(recent.total, 200)
        XCTAssertEqual(recent.entries.map(\.id), entries.suffix(200).reversed().map(\.id))
        let revisit = try XCTUnwrap(entries.dropFirst(15).first)
        _ = try await reopened.entry(id: revisit.id, recordVisit: true)
        try await reopened.removeFromHistory(item.id)
        let updated = try await reopened.page(in: .history)
        XCTAssertEqual(updated.entries.first?.id, revisit.id)
        XCTAssertEqual(updated.total, 199)
        try await reopened.clear(.history)
        let saved = try await db.page(in: .favorites)
        let emptyHistory = try await db.page(in: .history)
        XCTAssertEqual(emptyHistory.total, 0)
        XCTAssertEqual(saved.total, 25)
        try await db.setFavorite(false, for: first.id)
        let afterRemoval = try await reopened.page(in: .favorites)
        XCTAssertEqual(afterRemoval.total, 24)
        try await db.clear(.favorites)
        let emptyFavorites = try await db.page(in: .favorites)
        XCTAssertEqual(emptyFavorites.total, 0)
        let random = try await db.randomEntry()
        XCTAssertFalse(try XCTUnwrap(random).definition.isEmpty)
    }

    func testDamagedLibrarySchemaDoesNotBreakSearchOrAllowTemporaryWrites() async throws {
        let book = try XCTUnwrap(Bundle.main.url(forResource: "dictionary", withExtension: "sqlite"))
        do {
            let db = try SQLite(library: library, book: book)
            try db.execute("DROP TABLE favorites")
            // The right columns without a unique key allow duplicate bookmarks.
            try db.execute("CREATE TABLE favorites(seq INTEGER PRIMARY KEY, entry_id INTEGER NOT NULL)")
        }
        let original = try Data(contentsOf: library)
        let db = store
        let page = try await db.page(in: .dictionary, query: "kitob")
        XCTAssertTrue(page.libraryUnavailable)
        let entry = try XCTUnwrap(page.entries.first)
        XCTAssertEqual(entry.word, "kitob")
        do {
            try await db.recordVisit(entry.id)
            XCTFail("A temporary visit would be lost")
        } catch SQLite.Failure.libraryUnavailable {}
        do {
            try await db.clear(.history)
            XCTFail("An unavailable library cannot be cleared")
        } catch SQLite.Failure.libraryUnavailable {}
        XCTAssertEqual(try Data(contentsOf: library), original)
    }

    func testUnexpectedRequiredColumnLeavesRestoredLibraryIntact() async throws {
        let book = try XCTUnwrap(Bundle.main.url(forResource: "dictionary", withExtension: "sqlite"))
        do {
            let db = try SQLite(library: library, book: book)
            try db.execute("DROP TABLE favorites")
            try db.execute("""
                CREATE TABLE favorites(seq INTEGER PRIMARY KEY, entry_id INTEGER UNIQUE NOT NULL,
                                       restore_tag TEXT NOT NULL)
                """)
            try db.execute("INSERT INTO favorites(entry_id, restore_tag) SELECT entry_id, 'original' FROM book.browse LIMIT 1")
        }
        let original = try Data(contentsOf: library)
        let db = store
        let page = try await db.page(in: .dictionary, query: "kitob")
        XCTAssertTrue(page.libraryUnavailable)
        let entry = try XCTUnwrap(page.entries.first)
        do {
            try await db.setFavorite(true, for: entry.id)
            XCTFail("An incompatible library accepted a bookmark")
        } catch SQLite.Failure.libraryUnavailable {}
        do {
            try await db.retryLibrary()
            XCTFail("Retry accepted the same incompatible schema")
        } catch SQLite.Failure.libraryUnavailable {}
        XCTAssertEqual(try Data(contentsOf: library), original)
    }

    func testRequiredRestoreColumnDistinguishesSQLNullFromLiteralDefaults() async throws {
        let book = try XCTUnwrap(Bundle.main.url(forResource: "dictionary", withExtension: "sqlite"))
        let defaults: [(String, String?)] = [
            ("NULL", nil), ("(( \tNuLl ))", nil), ("'NULL'", "NULL"), ("0", "0")
        ]
        for (index, item) in defaults.enumerated() {
            let (sql, expected) = item
            let file = folder.appendingPathComponent("default-\(index).sqlite")
            do {
                let db = try SQLite(library: file, book: book)
                try db.execute("DROP TABLE favorites")
                try db.execute("""
                    CREATE TABLE favorites(seq INTEGER PRIMARY KEY, entry_id INTEGER UNIQUE NOT NULL,
                                           restore_tag TEXT NOT NULL DEFAULT \(sql))
                    """)
                try db.execute("""
                    INSERT INTO favorites(entry_id, restore_tag)
                    SELECT entry_id, 'original' FROM book.browse WHERE position = 0
                    """)
            }
            let original = try Data(contentsOf: file)
            let db = DictionaryStore(libraryURL: file)
            let page = try await db.page(in: .dictionary, limit: 2)
            let second = try XCTUnwrap(page.entries.dropFirst().first).id
            XCTAssertEqual(page.libraryUnavailable, expected == nil, sql)
            if let expected {
                try await db.setFavorite(true, for: second)
                let check = try SQLite(library: file, book: book)
                let tags = try check.query("SELECT restore_tag FROM favorites ORDER BY seq") { $0.text(0) }
                XCTAssertEqual(tags, ["original", expected], sql)
            } else {
                do {
                    try await db.setFavorite(true, for: second)
                    XCTFail("A required SQL NULL default cannot accept a bookmark")
                } catch SQLite.Failure.libraryUnavailable {}
                do {
                    try await db.clear(.favorites)
                    XCTFail("Clearing a read-only library should be blocked")
                } catch SQLite.Failure.libraryUnavailable {}
                XCTAssertEqual(try Data(contentsOf: file), original, sql)
            }
        }
    }

    func testBookmarkWritesVerifyTheResultAndRollBackSilentFailures() async throws {
        let book = try XCTUnwrap(Bundle.main.url(forResource: "dictionary", withExtension: "sqlite"))
        let db = store
        let entries = try await db.page(in: .dictionary, limit: 2).entries
        let first = try XCTUnwrap(entries.first).id
        let second = try XCTUnwrap(entries.dropFirst().first).id
        let observer = try SQLite(library: library, book: book)
        try await db.setFavorite(true, for: first)
        try await db.setFavorite(true, for: -1)
        XCTAssertEqual(try observer.scalar("SELECT count(*) FROM favorites"), 1)

        // Even a successful INSERT can be undone by a trigger. Preserve existing
        // bookmarks and reject a change which didn't survive the statement.
        try observer.execute("CREATE TRIGGER undo_save AFTER INSERT ON favorites BEGIN DELETE FROM favorites; END")
        try await db.setFavorite(true, for: first)
        do {
            try await db.setFavorite(true, for: second)
            XCTFail("A missing bookmark was reported as saved")
        } catch SQLite.Failure.listWriteFailed {}
        XCTAssertEqual(try observer.query("SELECT entry_id FROM favorites") { $0.int(0) }, [first])
        try observer.execute("DROP TRIGGER undo_save")
        try observer.execute("CREATE TRIGGER skip_delete BEFORE DELETE ON favorites BEGIN SELECT RAISE(IGNORE); END")
        do {
            try await db.setFavorite(false, for: first)
            XCTFail("A retained bookmark was reported as removed")
        } catch SQLite.Failure.listWriteFailed {}
        let reopened = try await store.page(in: .favorites)
        XCTAssertEqual(reopened.entries.map(\.id), [first])
    }

    func testRestoredConflictPolicyCannotReplaceAnotherWord() async throws {
        let book = try XCTUnwrap(Bundle.main.url(forResource: "dictionary", withExtension: "sqlite"))
        let observer = try SQLite(library: library, book: book)
        try observer.execute("DROP TABLE favorites")
        try observer.execute("""
            CREATE TABLE favorites(seq INTEGER PRIMARY KEY, entry_id INTEGER UNIQUE NOT NULL,
                                   session INTEGER DEFAULT 0 UNIQUE ON CONFLICT REPLACE)
            """)
        try observer.execute("CREATE UNIQUE INDEX one_session ON history((entry_id > 0))")
        let db = store
        let entries = try await db.page(in: .dictionary, limit: 2).entries
        let first = try XCTUnwrap(entries.first).id
        let next = try XCTUnwrap(entries.dropFirst().first).id
        try await db.setFavorite(true, for: first)
        try await db.recordVisit(first)
        do {
            try await db.setFavorite(true, for: next)
            XCTFail("A bookmark silently replaced a different word")
        } catch SQLite.Failure.sqlite {}
        do {
            try await db.recordVisit(next)
            XCTFail("A new visit silently erased an unrelated one")
        } catch SQLite.Failure.sqlite {}
        for table in ["favorites", "history"] {
            XCTAssertEqual(try observer.query("SELECT entry_id FROM \(table)") { $0.int(0) }, [first])
        }
    }

    func testRestoredListsRequireAutomaticallyAssignedSequenceNumbers() async throws {
        let book = try XCTUnwrap(Bundle.main.url(forResource: "dictionary", withExtension: "sqlite"))
        for (table, ordering, suffix) in [("history", " DESC", ""), ("favorites", "", " WITHOUT ROWID")] {
            let file = folder.appendingPathComponent(table + ".sqlite")
            do {
                let db = try SQLite(library: file, book: book)
                try db.execute("DROP TABLE \(table)")
                try db.execute("CREATE TABLE \(table)(seq INTEGER PRIMARY KEY\(ordering), entry_id INTEGER UNIQUE NOT NULL)\(suffix)")
                try db.execute("INSERT INTO \(table)(seq,entry_id) SELECT 1,entry_id FROM book.browse LIMIT 1")
            }
            let original = try Data(contentsOf: file)
            let db = DictionaryStore(libraryURL: file)
            let page = try await db.page(in: .dictionary, query: "kitob")
            XCTAssertTrue(page.libraryUnavailable, table)
            XCTAssertEqual(page.entries.first?.word, "kitob")
            XCTAssertEqual(try Data(contentsOf: file), original)
        }
    }

    func testIgnoredVisitsAndTrimsCannotDamageEitherList() async throws {
        let book = try XCTUnwrap(Bundle.main.url(forResource: "dictionary", withExtension: "sqlite"))
        let db = store
        let observer = try SQLite(library: library, book: book)
        let ids = try await db.page(in: .dictionary, limit: 201).entries.map(\.id)
        let first = try XCTUnwrap(ids.first)
        let last = try XCTUnwrap(ids.last)
        try await db.setFavorite(true, for: first)
        try observer.execute("INSERT INTO history(entry_id) SELECT entry_id FROM book.browse ORDER BY position LIMIT 200")
        for (event, id) in [("INSERT", first), ("DELETE", last)] {
            try observer.execute("""
                CREATE TRIGGER skip BEFORE \(event) ON history BEGIN
                    DELETE FROM favorites;
                    SELECT RAISE(IGNORE);
                END
                """)
            do {
                try await db.recordVisit(id)
                XCTFail("An ignored \(event) was reported as a visit")
            } catch SQLite.Failure.listWriteFailed {}
            try observer.execute("DROP TRIGGER skip")
            let history = try await db.page(in: .history, limit: 201)
            XCTAssertEqual(history.entries.map(\.id), Array(ids.dropLast().reversed()))
            XCTAssertEqual(try observer.scalar("SELECT entry_id FROM favorites"), first)
        }
        // An unknown ID cannot prune a restored list.
        try observer.execute("INSERT INTO history(entry_id) VALUES (?)", [.integer(last)])
        try await db.recordVisit(-1)
        XCTAssertEqual(try observer.scalar("SELECT count(*) FROM history"), 201)
        try await db.recordVisit(first)
        let history = try await db.page(in: .history)
        XCTAssertEqual(history.total, 200)
        XCTAssertEqual(history.entries.first?.id, first)
    }

    func testBadRequestsLeaveTheBookIntact() async throws {
        let db = store
        for (offset, limit) in [(-1, 1), (0, 0), (0, 513)] {
            do {
                _ = try await db.page(in: .dictionary, offset: offset, limit: limit)
                XCTFail("Invalid page was accepted")
            } catch SQLite.Failure.invalidPage {}
        }
        do {
            try await db.clear(.dictionary)
            XCTFail("Clearing the bundled book was allowed")
        } catch SQLite.Failure.invalidSection {}
        let page = try await db.page(in: .dictionary, limit: 1)
        XCTAssertGreaterThan(page.total, 31_000)
        do {
            _ = try await DictionaryStore(dictionaryURL: nil, libraryURL: library).page(in: .dictionary)
            XCTFail("Missing book was silently accepted")
        } catch SQLite.Failure.missingBook {}
    }

    func testPastedWordsKeepTheirSpellingAndSubmission() async throws {
        let db = store
        for (input, id) in [
            ("«китоб»", 12368), ("kitob,", 12368), ("кито\u{0301}б", 12368),
            ("kitob\u{FE0F}", 12368), (" “(Ki\u{0301}tob!)” ", 12368),
            ("‘ер’", 29937), ("(Е\u{0301}р)", 29937), ("'o‘qish'", 16854),
            ("«yog‘»", 30173), ("«yog»", 30582), ("‘qat’’", 19965), ("«avto-»", 138),
            ("‘lugat’", 13755), ("«АКС(2)»", 537), ("БОРЖОМ[И]", 2850),
            ("БЕГИМ:", 2231), ("КИТОБ:", 12368)
        ] {
            let page = try await db.page(in: .dictionary, query: input)
            XCTAssertEqual(page.entries.first?.id, Int64(id), input)
            XCTAssertEqual(page.submission, .open(Int64(id)), input)
        }
        XCTAssertEqual(SearchKey.lookup("(-oq)"), "-oq")
        XCTAssertEqual(SearchKey.lookup("У\u{200B}\u{0306}збек!"), "o'zbek")
        XCTAssertEqual(SearchKey.normalize("КИТОБ."), "kitob.")
        let explicitMark = try await db.page(in: .dictionary, query: "'lu’gat'")
        XCTAssertEqual(explicitMark.submission, .keepResults)
        for literal in ["?!", "ь", "ki.tob", "kitob%", "ki_ob"] {
            let page = try await db.page(in: .dictionary, query: literal)
            XCTAssertEqual(page.total, 0, literal)
            XCTAssertTrue(page.suggestions.isEmpty, literal)
        }
    }

    func testInflectedAliasesAreSuggestionsAndDoNotOverrideExactRoots() async throws {
        let db = store
        for (input, id) in [
            ("sog‘liqni", 24171), ("соғлиқни", 24171), ("«соғлиғим»", 24171),
            ("sogliqni", 24171), ("sog‘liqlar", 24171), ("сентябрьда", 23802),
            ("o‘g‘irlikni", 16878), ("in’yeksiyani", 10360)
        ] {
            let page = try await db.page(in: .dictionary, query: input)
            XCTAssertEqual(page.total, 0, input)
            XCTAssertEqual(page.suggestions.map(\.id), [Int64(id)], input)
            XCTAssertEqual(page.submission, .keepResults, input)
        }
        let canonical = try await db.page(in: .dictionary, query: "borayotgan")
        XCTAssertEqual(canonical.suggestions.map(\.word), ["bormoq"])
        let history = try await db.page(in: .history)
        XCTAssertEqual(history.total, 0)
    }

    func testPresentVerbsPrecedeAccidentalInfixAndFoldedMatches() async throws {
        let db = store
        let cases: [([String], [Int64])] = [
            (["aytaman", "айтаман"], [484, 19598]),
            (["aytasan", "айтасан"], [484, 19606]),
            (["bo'lasiz", "bo‘lasiz", "бўласиз"], [36335, 3721, 2764, 2765]),
            (["olasiz", "оласиз"], [17345, 2764, 2765]),
            (["o'lasiz", "o‘lasiz", "ўласиз"], [50269, 16582, 2764, 2765]),
            (["o'tadi", "o‘tadi", "ўтади"], [16797, 40334, 15672])
        ]
        for (queries, ids) in cases {
            for query in queries {
                let all = try await db.page(in: .dictionary, query: query)
                XCTAssertEqual(all.total, ids.count, query)
                XCTAssertEqual(all.entries.map(\.id), ids, query)
                XCTAssertTrue(all.suggestions.isEmpty, query)
                XCTAssertEqual(all.submission, .keepResults, query)
                for (offset, id) in ids.enumerated() {
                    let page = try await db.page(in: .dictionary, query: query, offset: offset, limit: 1)
                    XCTAssertEqual(page.total, ids.count, query)
                    XCTAssertEqual(page.entries.map(\.id), [id], query)
                    XCTAssertEqual(page.submission, .keepResults, query)
                }
                let end = try await db.page(in: .dictionary, query: query, offset: ids.count, limit: 1)
                XCTAssertTrue(end.entries.isEmpty, query)
                XCTAssertEqual(end.total, ids.count, query)
            }
        }
        for (query, id) in [
            ("qaytaman", 19598), ("қайтаман", 19598), ("qaytasan", 19606), ("қайтасан", 19606), ("bolasiz", 2764)
        ] {
            let exact = try await db.page(in: .dictionary, query: query)
            XCTAssertEqual(exact.entries.first?.id, Int64(id), query)
            XCTAssertEqual(exact.submission, .open(Int64(id)), query)
        }
        let history = try await db.page(in: .history)
        XCTAssertEqual(history.total, 0)
        for id: Int64 in [484, 19598] {
            try await db.setFavorite(true, for: id)
            try await db.recordVisit(id)
        }
        for section in [LibrarySection.favorites, .history] {
            let page = try await db.page(in: section, query: "aytaman")
            XCTAssertEqual(page.entries.map(\.id), [19598])
            XCTAssertEqual(page.total, 1)
        }
    }

    func testPresentVerbsAndPossessivesKeepTheirMeanings() async throws {
        let db = store
        for (input, root) in [
            ("o‘qiyman", "o‘qimoq"), ("ЎҚИЙМАН", "o‘qimoq"), ("oqiyman", "o‘qimoq"),
            ("учрайди", "uchramoq"), ("ишлайман", "ishlamoq"), ("yozaman", "yozmoq"),
            ("ёзаман", "yozmoq"), ("boramiz", "bormoq"), ("боради", "bormoq"),
            ("olaman", "olmoq"), ("ўламан", "o‘lmoq"), ("qaradi", "qaramoq"),
            ("otamiz", "ota"), ("onamiz", "ona"), ("bolamiz", "bola")
        ] {
            let page = try await db.page(in: .dictionary, query: input)
            let direct = try await db.page(in: .dictionary, query: root)
            let meanings = direct.entries.filter { $0.word == root }.map(\.id)
            XCTAssertFalse(meanings.isEmpty, input)
            XCTAssertEqual(page.total, 0, input)
            XCTAssertEqual(page.suggestions.map(\.id), meanings, input)
            XCTAssertEqual(page.submission, .keepResults, input)
        }
        // There is a dialect headword spelled exactly like this conjugation.
        let exact = try await db.page(in: .dictionary, query: "қайтаман")
        XCTAssertEqual(exact.entries.first?.word, "qaytaman")
        XCTAssertTrue(exact.suggestions.isEmpty)
        let history = try await db.page(in: .history)
        XCTAssertEqual(history.total, 0)
    }
}
