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
