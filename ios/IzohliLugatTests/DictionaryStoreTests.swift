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
            ("haqiqatdan", "haqiqat")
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
}
