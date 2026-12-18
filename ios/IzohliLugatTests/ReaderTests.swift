import Foundation
import XCTest
@testable import IzohliLugat

final class ReaderTests: XCTestCase {
    private func temporaryLibrary() -> URL {
        let file = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        // XCTest runs this after the method's local database and views have
        // been released. Never unlink an open SQLite connection.
        addTeardownBlock {
            if FileManager.default.fileExists(atPath: file.path) {
                try FileManager.default.removeItem(at: file)
            }
        }
        return file
    }

    @MainActor
    func testReturnOpensUniqueFullMatchesEvenWithLongerPrefixes() async throws {
        let reader = DictionaryModel(store: DictionaryStore(libraryURL: temporaryLibrary()))
        for (query, word) in [
            ("lugat", "lug‘at"), ("OZBEK", "o‘zbek"), ("qogoz", "qog‘oz"),
            ("ўзбек", "o‘zbek"), ("ÖZBEK", "o‘zbek"), ("sog‘liq", "sog‘lik"),
            ("og‘irlik", "og‘irlik"), ("o‘g‘irlik", "o‘g‘irliq")
        ] {
            reader.setQuery(query)
            reader.submit()
            try await waitFor(query) { reader.selection != nil || reader.notice != nil }
            XCTAssertEqual(reader.selection?.word, word, query)
            XCTAssertNil(reader.notice, query)
            reader.closeReader()
        }
    }

    @MainActor
    func testReturnKeepsAmbiguousPartialAndInferredMatchesInTheList() async throws {
        let store = DictionaryStore(libraryURL: temporaryLibrary())
        let reader = DictionaryModel(store: store)
        let ambiguous = ["ot", "yozmoq", "dost", "ogil", "ogirlik"]
        let partial = ["kitobx", "kitobdo", "itobdo", "lu’gat"]
        let inferred = ["kitoblarimdan", "yozgan", "ktiob"]
        for query in ambiguous + partial + inferred {
            reader.notice = nil
            reader.setQuery(query)
            try await waitFor(query) { reader.result != nil }
            let result = try XCTUnwrap(reader.result)
            XCTAssertGreaterThan(result.count, 0, query)
            XCTAssertEqual(result.suggested, inferred.contains(query), query)
            if query == "kitobdo" || query == "itobdo" { XCTAssertEqual(result.count, 1, query) }
            reader.submit()
            XCTAssertEqual(result.page.submission, ambiguous.contains(query) ? .chooseMeaning : .keepResults, query)
            XCTAssertEqual(reader.notice, ambiguous.contains(query) ? .severalMeanings : nil, query)
            XCTAssertNil(reader.selection, query)
        }
        let history = try await store.page(in: .history)
        XCTAssertEqual(history.total, 0)
    }

    @MainActor
    func testWindowsShareSavedWordsAndHistoryButKeepTheirOwnQueries() async throws {
        try await verifyWindows(using: DictionaryStore(libraryURL: temporaryLibrary()))
    }

    @MainActor
    private func verifyWindows(using store: DictionaryStore) async throws {
        let reader = DictionaryModel(store: store)
        let saved = DictionaryModel(store: store)
        let recent = DictionaryModel(store: store)
        saved.selectSection(.favorites)
        recent.selectSection(.history)
        try await waitFor("Initial lists") { saved.result?.count == 0 && recent.result?.count == 0 }

        reader.setQuery("китоб")
        reader.submit()
        try await waitFor("Visit in another window") { reader.selection?.word == "kitob" && recent.result?.count == 1 }
        let entry = try XCTUnwrap(reader.selection)
        reader.toggleFavorite(entry)
        try await waitFor("Bookmark in all windows") {
            !reader.writing && saved.result?.page.entries.first?.id == entry.id
                && reader.result?.page.entries.first?.isFavorite == true
                && recent.result?.page.entries.first?.isFavorite == true
        }
        XCTAssertTrue(try XCTUnwrap(reader.selection).isFavorite)
        XCTAssertNil(saved.selection)
        XCTAssertEqual(saved.query, "")

        saved.clear(.favorites)
        try await waitFor("Removal in all windows") {
            !saved.writing && saved.result?.count == 0 && reader.selection?.isFavorite == false
                && reader.result?.page.entries.first?.isFavorite == false
                && recent.result?.page.entries.first?.isFavorite == false
        }
        XCTAssertEqual(reader.query, "китоб")
        XCTAssertEqual(recent.result?.count, 1)
    }

    @MainActor
    private func waitFor(_ message: String, until ready: @MainActor () -> Bool) async throws {
        let deadline = ContinuousClock.now + .seconds(5)
        while !ready() && ContinuousClock.now < deadline {
            try await Task.sleep(for: .milliseconds(10))
        }
        XCTAssertTrue(ready(), message)
    }

    func testFindUsesOriginalUTF16OffsetsAndAcceptsCyrillic() {
        let text = "📚 O‘zbek, o'zbek va oʼzbek.\nKitob  —  bilim."
        func matches(_ query: String) -> [String] {
            TextMatches.ranges(in: text, for: query).map { (text as NSString).substring(with: $0) }
        }
        let spellings = ["O‘zbek", "o'zbek", "oʼzbek"]
        XCTAssertEqual(matches("ўзбек"), spellings)
        XCTAssertEqual(matches("özbek"), spellings)
        XCTAssertEqual(SearchKey.normalize("Öquvçi Ğişt Şahar"), "o'quvchi g'isht shahar")
        XCTAssertEqual(SearchKey.normalize("G\u{0306}is\u{0327}t"), "g'isht")
        XCTAssertEqual(matches("OZBEK"), spellings)
        XCTAssertEqual(matches("oʻzbek"), spellings)
        XCTAssertEqual(matches("kitob - bilim"), ["Kitob  —  bilim"])
        XCTAssertEqual(matches("ў"), ["O‘", "o'", "oʼ", "o"])
        XCTAssertTrue(matches(" ‘  ").isEmpty)
        XCTAssertTrue(matches("qidiruv").isEmpty)
    }

    func testOriginAndSenseNumbersStayAlignedWithSource() throws {
        let paragraph = String(repeating: "Misol uchun yana bir jumla. ", count: 10)
        let text = "[a. – yozilgan asar] 1. 📚 \(paragraph)\n\n2) \(paragraph)\n\nesk. 3. \(paragraph)"
        let parsed = DefinitionText(text)
        let origin = try XCTUnwrap(parsed.origin)
        XCTAssertEqual((text as NSString).substring(with: origin), "[a. – yozilgan asar]")
        XCTAssertTrue(parsed.text.hasPrefix("[a. – yozilgan asar]\n1."))
        XCTAssertEqual(parsed.text.utf16.count, text.utf16.count)
        XCTAssertTrue(parsed.navigable)
        XCTAssertEqual(parsed.senses.map(\.id), [1, 2, 3])
        XCTAssertEqual(parsed.senses.map { (text as NSString).substring(with: $0.range) }, ["1.", "2)", "3."])
        XCTAssertTrue(parsed.senses.allSatisfy { $0.preview.count <= 96 })
    }

    func testShortAndAmbiguousDefinitionsDoNotOfferMisleadingNavigation() {
        let example = String(repeating: "Misol. ", count: 100)
        for text in [
            "1. Bir\n2. Ikki\n3. Uch",
            "1. \(example)\n3. Uchinchi\n4. To‘rtinchi",
            "1. \(example)\n2. Ikkinchi\n1. Yana birinchi",
            "2001. \(example)\n2. Ikkinchi\n3. Uchinchi"
        ] {
            XCTAssertFalse(DefinitionText(text).navigable)
        }
    }

    func testBundledDefinitionsKeepValidTextAndSelectionOffsets() throws {
        let url = try XCTUnwrap(Bundle.main.url(forResource: "dictionary", withExtension: "sqlite"))
        let db = try SQLite(library: temporaryLibrary(), book: url)
        let checked = try db.query("SELECT id, latin_def, latin FROM book.izohli") { row -> Int64? in
            let title = row.text(2)
            let match = TextMatches.ranges(in: title, for: SearchKey.fold(title)).first
            guard match == NSRange(location: 0, length: title.utf16.count) else { return row.int(0) }
            let source = row.text(1)
            let parsed = DefinitionText(source)
            guard !source.isEmpty, parsed.text.utf16.count == source.utf16.count else { return row.int(0) }
            for sense in parsed.senses {
                guard let range = Range(sense.range, in: source),
                      source[range].hasPrefix(String(sense.id)), !sense.preview.isEmpty else { return row.int(0) }
            }
            return nil
        }
        XCTAssertGreaterThan(checked.count, 31_000)
        XCTAssertEqual(checked.compactMap { $0 }.prefix(5), [])
    }
}
