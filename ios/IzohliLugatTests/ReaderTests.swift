import Foundation
import SwiftUI
import UIKit
import XCTest
@testable import IzohliLugat

final class ReaderTests: XCTestCase {
    func testRestoredReadingSizeStaysInsideTheReaderAndPreviewRange() {
        XCTAssertEqual(ReadingSize.standard, 18)
        for value in [Int.min, -1, 0, 13] {
            XCTAssertEqual(ReadingSize.bounded(value), 14)
        }
        for value in 14...32 {
            XCTAssertEqual(ReadingSize.bounded(value), value)
        }
        for value in [33, Int.max] {
            XCTAssertEqual(ReadingSize.bounded(value), 32)
        }
    }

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
    func testPhraseReturnAndTapOpenOnlyTheirPassageAndVisitOnce() async throws {
        let file = temporaryLibrary()
        let url = try XCTUnwrap(Bundle.main.url(forResource: "dictionary", withExtension: "sqlite"))
        let observer = try SQLite(library: file, book: url)
        // Re-recording an existing visit would first delete the prior row.
        try observer.execute("CREATE TRIGGER onceOnly BEFORE DELETE ON history BEGIN SELECT RAISE(ABORT, 'duplicate visit'); END")
        let store = DictionaryStore(libraryURL: file)
        let reader = DictionaryModel(store: store)
        reader.setQuery("жон сақламоқ")
        reader.submit()
        await store.libraryOrder.enqueue {}.value
        let first = try XCTUnwrap(reader.selection)
        XCTAssertEqual(first.id, 11300)
        XCTAssertTrue(first.snippet.hasPrefix("Jon saqlamoq"))
        XCTAssertEqual(first.phraseStart, reader.result?.page.entries.first?.phraseStart)
        reader.toggleFavorite(first)
        await store.libraryOrder.enqueue {}.value
        XCTAssertEqual(reader.selection?.phraseStart, first.phraseStart)
        reader.closeReader()

        reader.setQuery("ko‘zingga qara")
        try await waitFor("Phrase in list") { reader.result?.page.entries.first?.id == 12898 }
        let tapped = try XCTUnwrap(reader.result?.page.entries.first)
        reader.open(id: tapped.id)
        await store.libraryOrder.enqueue {}.value
        let selected = try XCTUnwrap(reader.selection)
        XCTAssertTrue(selected.snippet.hasPrefix("Ko‘zingga qara"))
        XCTAssertEqual(selected.phraseStart, tapped.phraseStart)
        XCTAssertNil(reader.notice)
        let history = try await store.page(in: .history)
        XCTAssertEqual(history.entries.map(\.id), [tapped.id, first.id])
        XCTAssertTrue(history.entries.allSatisfy { $0.phraseStart == nil })
        let saved = try await store.page(in: .favorites, query: "jon saqlamoq")
        XCTAssertEqual(saved.entries.first?.phraseStart, first.phraseStart)
        let recent = try await store.page(in: .history, query: "кўзингга қара")
        XCTAssertEqual(recent.entries.first?.phraseStart, tapped.phraseStart)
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
    func testReturnBringsScrolledHomonymsBackIntoView() async throws {
        let reader = DictionaryModel(store: DictionaryStore(libraryURL: temporaryLibrary()))
        reader.setQuery("ot")
        try await waitFor("Homonyms") { reader.result != nil }
        let original = try XCTUnwrap(reader.result)
        XCTAssertGreaterThan(original.count, 30)
        reader.remember(position: 30, for: original)
        reader.submit()
        try await waitFor("Choose a visible meaning") { reader.notice == .severalMeanings }
        let refreshed = try XCTUnwrap(reader.result)
        XCTAssertNotEqual(original.id, refreshed.id)
        XCTAssertEqual(refreshed.target, 0)
        XCTAssertEqual(refreshed.page.entries.prefix(2).map(\.word), ["ot", "ot"])
        XCTAssertNil(reader.selection)
    }

    @MainActor
    func testRetryRepeatsFailedLetterJumpUnlessNavigationChanged() async throws {
        let file = temporaryLibrary()
        let store = DictionaryStore(dictionaryURL: file, libraryURL: temporaryLibrary())
        let retry = DictionaryModel(store: store)
        let search = DictionaryModel(store: store)
        let browse = DictionaryModel(store: store)
        for model in [retry, search, browse] { model.jump(to: "Ch") }
        try await waitFor("Book unavailable") { retry.loadFailed && search.loadFailed && browse.loadFailed }

        let book = try XCTUnwrap(Bundle.main.url(forResource: "dictionary", withExtension: "sqlite"))
        try FileManager.default.copyItem(at: book, to: file)
        retry.reload()
        search.setQuery("kitob")
        browse.selectSection(.dictionary)
        try await waitFor("Book reopened") {
            retry.result != nil && search.result != nil && browse.result != nil
        }
        let position = try await store.firstOffset(for: "Ch")
        XCTAssertEqual(retry.result?.target, try XCTUnwrap(position))
        XCTAssertTrue(try XCTUnwrap(retry.result?.page.entries.first).word.hasPrefix("ch"))
        XCTAssertEqual(search.result?.target, 0)
        XCTAssertEqual(search.result?.page.entries.first?.word, "kitob")
        XCTAssertEqual(browse.result?.target, 0)
        XCTAssertEqual(browse.result?.page.entries.first?.word, "a")
    }

    @MainActor
    func testLaterNavigationSupersedesPendingReturnAndUnreadVisits() async throws {
        let store = DictionaryStore(libraryURL: temporaryLibrary())
        let entry = try await store.page(in: .dictionary, query: "asal").entries.first
        let id = try XCTUnwrap(entry).id
        let reader = DictionaryModel(store: store)
        reader.setQuery("kitob")
        reader.submit()
        reader.open(id: id)
        try await waitFor("Explicit selection wins") { reader.result?.query == "kitob" && reader.selection != nil }
        XCTAssertEqual(reader.selection?.word, "asal")
        let firstVisits = try await store.page(in: .history)
        XCTAssertEqual(firstVisits.entries.map(\.word), ["asal"])
        reader.closeReader()
        try await store.clear(.history)

        reader.setQuery("lugat")
        reader.submit()
        reader.closeReader()
        try await waitFor("Closed during search") { reader.result?.query == "lugat" }
        XCTAssertNil(reader.selection)
        reader.open(id: id)
        reader.setQuery("kitob")
        try await waitFor("New query") { reader.result?.query == "kitob" }
        XCTAssertNil(reader.selection)
        reader.open(id: id)
        reader.jump(to: "Ch")
        try await waitFor("Alphabet jump") { reader.result?.page.entries.first?.word.hasPrefix("ch") == true }
        XCTAssertNil(reader.selection)
        let visits = try await store.page(in: .history)
        XCTAssertEqual(visits.total, 0)
    }

    @MainActor
    func testHistoryWriteFailureLeavesDefinitionReadable() async throws {
        let file = temporaryLibrary()
        let book = try XCTUnwrap(Bundle.main.url(forResource: "dictionary", withExtension: "sqlite"))
        let db = try SQLite(library: file, book: book)
        try db.execute("CREATE TRIGGER reject_visit BEFORE INSERT ON history BEGIN SELECT RAISE(ABORT,'denied'); END")
        let store = DictionaryStore(libraryURL: file)
        let reader = DictionaryModel(store: store)
        reader.setQuery("kitob")
        reader.submit()
        try await waitFor("Failed to save visit") { reader.notice != nil }
        XCTAssertEqual(reader.notice, .writeFailed)
        let entry = try XCTUnwrap(reader.selection)
        XCTAssertEqual(entry.word, "kitob")
        XCTAssertFalse(entry.definition.isEmpty)
        let visits = try await store.page(in: .history)
        XCTAssertEqual(visits.total, 0)
    }

    @MainActor
    func testRejectedBookmarkLeavesReaderAndOtherWindowsUnsaved() async throws {
        let file = temporaryLibrary()
        let book = try XCTUnwrap(Bundle.main.url(forResource: "dictionary", withExtension: "sqlite"))
        do {
            let db = try SQLite(library: file, book: book)
            try db.execute("DROP TABLE favorites")
            try db.execute("""
                CREATE TABLE favorites(seq INTEGER PRIMARY KEY, entry_id INTEGER UNIQUE NOT NULL CHECK(entry_id < 0))
                """)
        }
        let store = DictionaryStore(libraryURL: file)
        let reader = DictionaryModel(store: store)
        let saved = DictionaryModel(store: store)
        saved.selectSection(.favorites)
        reader.setQuery("kitob")
        reader.submit()
        try await waitFor("Open definition") { reader.selection != nil && saved.result != nil }
        let entry = try XCTUnwrap(reader.selection)
        XCTAssertFalse(reader.libraryUnavailable)
        reader.toggleFavorite(entry)
        try await waitFor("Rejected bookmark") { !reader.writing }
        XCTAssertEqual(reader.notice, .writeFailed)
        XCTAssertEqual(reader.selection?.isFavorite, false)
        XCTAssertEqual(reader.result?.page.entries.first?.isFavorite, false)
        XCTAssertEqual(saved.result?.count, 0)
        let stored = try await store.page(in: .favorites)
        XCTAssertEqual(stored.total, 0)
    }

    @MainActor
    func testIgnoredDeletesDoNotClearListsOrNotifyOtherWindows() async throws {
        let file = temporaryLibrary()
        let book = try XCTUnwrap(Bundle.main.url(forResource: "dictionary", withExtension: "sqlite"))
        let observer = try SQLite(library: file, book: book)
        let store = DictionaryStore(libraryURL: file)
        let entries = try await store.page(in: .dictionary, limit: 2).entries
        for entry in entries {
            try await store.recordVisit(entry.id)
            try await store.setFavorite(true, for: entry.id)
        }
        let blocked = try XCTUnwrap(entries.last).id
        let writer = DictionaryModel(store: store)
        let other = DictionaryModel(store: store)
        for section in [LibrarySection.history, .favorites] {
            other.selectSection(section)
            try await waitFor("Original list") { other.result?.count == 2 }
            let snapshot = try XCTUnwrap(other.result).id
            let opposite = section == .history ? "favorites" : "history"
            try observer.execute("""
                CREATE TRIGGER skip_delete BEFORE DELETE ON \(section.rawValue) WHEN OLD.entry_id = \(blocked) BEGIN
                    DELETE FROM \(opposite);
                    SELECT RAISE(IGNORE);
                END
                """)
            if section == .history {
                writer.removeFromHistory(blocked)
                try await waitFor("Ignored deletion") { !writer.writing }
                XCTAssertEqual(writer.notice, .writeFailed)
            }
            writer.notice = nil
            writer.clear(section)
            try await waitFor("Rejected clear") { !writer.writing }
            XCTAssertEqual(writer.notice, .writeFailed)
            XCTAssertEqual(other.result?.id, snapshot)
            XCTAssertEqual(try observer.scalar("SELECT count(*) FROM history"), 2)
            XCTAssertEqual(try observer.scalar("SELECT count(*) FROM favorites"), 2)
            try observer.execute("DROP TRIGGER skip_delete")
        }
        try await store.removeFromHistory(blocked)
        try await store.removeFromHistory(blocked)
        try await store.clear(.favorites)
        try await store.clear(.favorites)
        XCTAssertEqual(try observer.scalar("SELECT count(*) FROM history"), 1)
        XCTAssertEqual(try observer.scalar("SELECT count(*) FROM favorites"), 0)
    }

    @MainActor
    private func performSwipe(_ action: UIContextualAction) async -> Bool {
        await withCheckedContinuation { continuation in
            action.handler(action, UIView()) { accepted in continuation.resume(returning: accepted) }
        }
    }

    @MainActor
    func testRetainedBookmarkAndSwipeCannotEditAReplacedResult() async throws {
        let store = DictionaryStore(libraryURL: temporaryLibrary())
        let words = try await store.page(in: .dictionary, query: "kitob")
        let entry = try XCTUnwrap(words.entries.first)
        try await store.recordVisit(entry.id)
        let reader = DictionaryModel(store: store)
        reader.selectSection(.history)
        try await waitFor("History row") { reader.result?.count == 1 }
        let original = try XCTUnwrap(reader.result)
        let cell = WordCell(style: .default, reuseIdentifier: "word")
        cell.configure(entry, snapshot: original, showPreviews: true, previewLines: 2, model: reader)
        cell.update(active: false, writing: false)
        let button = try XCTUnwrap(cell.contentView.subviews.first { $0.accessibilityIdentifier == "bookmark.kitob" } as? UIButton)
        XCTAssertTrue(button.isEnabled)
        let swipe = WordList.Coordinator(reader).historyAction(for: entry.id, resultID: original.id)

        // A new query may contain the same word, but only its new controls are valid.
        reader.setQuery("kitob")
        button.sendActions(for: .touchUpInside)
        XCTAssertFalse(reader.writing)
        try await waitFor("Filtered history") { reader.result?.query == "kitob" }
        let removed = await performSwipe(swipe)
        XCTAssertFalse(removed)
        let saved = try await store.page(in: .favorites)
        let visits = try await store.page(in: .history)
        XCTAssertEqual(saved.total, 0)
        XCTAssertEqual(visits.entries.map(\.id), [entry.id])

        cell.configure(entry, snapshot: try XCTUnwrap(reader.result), showPreviews: true, previewLines: 2, model: reader)
        cell.update(active: false, writing: false)
        button.sendActions(for: .touchUpInside)
        try await waitFor("Current bookmark") { reader.result?.page.entries.first?.isFavorite == true }
    }

    @MainActor
    func testSwipeCompletionReflectsTheCommittedHistoryChange() async throws {
        let file = temporaryLibrary()
        let book = try XCTUnwrap(Bundle.main.url(forResource: "dictionary", withExtension: "sqlite"))
        let observer = try SQLite(library: file, book: book)
        let store = DictionaryStore(libraryURL: file)
        let page = try await store.page(in: .dictionary, limit: 1)
        let id = try XCTUnwrap(page.entries.first).id
        try await store.recordVisit(id)
        let reader = DictionaryModel(store: store)
        reader.selectSection(.history)
        try await waitFor("History row") { reader.result?.count == 1 }
        let resultID = try XCTUnwrap(reader.result).id
        let swipe = WordList.Coordinator(reader).historyAction(for: id, resultID: resultID)
        try observer.execute("CREATE TRIGGER skip BEFORE DELETE ON history BEGIN SELECT RAISE(IGNORE); END")
        let rejected = await performSwipe(swipe)
        XCTAssertFalse(rejected)
        XCTAssertFalse(reader.writing)
        XCTAssertEqual(reader.notice, .writeFailed)
        XCTAssertEqual(try observer.scalar("SELECT entry_id FROM history"), id)
        try observer.execute("DROP TRIGGER skip")
        reader.notice = nil
        let removed = await performSwipe(swipe)
        XCTAssertTrue(removed)
        XCTAssertFalse(reader.writing)
        XCTAssertNil(reader.notice)
        XCTAssertEqual(try observer.scalar("SELECT count(*) FROM history"), 0)
        try await waitFor("List updated after the commit") { reader.result?.count == 0 }
    }

    @MainActor
    private func readingView() -> DefinitionView.ReadingTextView {
        let text = DefinitionView.ReadingTextView.articleView()
        text.frame = CGRect(x: 0, y: 0, width: 360, height: 320)
        text.isEditable = false
        text.isSelectable = true
        text.textContainerInset = UIEdgeInsets(top: 26, left: 20, bottom: 44, right: 20)
        text.textContainer.lineFragmentPadding = 0
        text.replaceArticle(article(size: 16), newWord: true)
        return text
    }

    @MainActor
    private func article(size: CGFloat) -> NSAttributedString {
        let lines = (1...60).map { "Izoh \($0). Kitob o‘qish uchun kutubxonaga bordim. 📚" }
        return NSAttributedString(string: lines.joined(separator: "\n"),
                                  attributes: [.font: UIFont.systemFont(ofSize: size)])
    }

    @MainActor
    private func line(_ index: Int, in text: UITextView) throws -> CGRect {
        text.layoutIfNeeded()
        let position = try XCTUnwrap(text.position(from: text.beginningOfDocument, offset: index))
        let caret = text.caretRect(for: position)
        XCTAssertFalse(caret.isNull)
        XCTAssertGreaterThan(caret.height, 0)
        return caret
    }

    @MainActor
    private func isVisible(_ index: Int, in text: UITextView) throws -> Bool {
        let caret = try line(index, in: text)
        return caret.minY >= text.bounds.minY - 1 && caret.maxY <= text.bounds.maxY + 1
    }

    @MainActor
    func testInitialPhraseWaitsForLayoutAndNeverOverridesManualReading() throws {
        let text = readingView()
        let content = article(size: 16)
        let phrase = (content.string as NSString).range(of: "Izoh 42.").location
        text.frame = .zero
        text.replaceArticle(content, newWord: true, phrase: phrase)
        text.frame = CGRect(x: 0, y: 0, width: 350, height: 300)
        XCTAssertTrue(try isVisible(phrase, in: text))
        XCTAssertGreaterThan(text.contentOffset.y, 0)

        text.setContentOffset(.zero, animated: false)
        text.replaceArticle(article(size: 20), newWord: false, phrase: phrase)
        text.frame.size.width = 270
        text.layoutIfNeeded()
        XCTAssertEqual(text.contentOffset.y, 0, accuracy: 1)
        XCTAssertFalse(try isVisible(phrase, in: text))

        let early = (content.string as NSString).range(of: "Izoh 2.").location
        text.replaceArticle(content, newWord: true, phrase: early)
        XCTAssertTrue(try isVisible(early, in: text))
        XCTAssertEqual(text.contentOffset.y, 0, accuracy: 1)
        text.replaceArticle(content, newWord: true, phrase: phrase)
        XCTAssertTrue(try isVisible(phrase, in: text))
        text.replaceArticle(content, newWord: true)
        XCTAssertEqual(text.contentOffset.y, 0, accuracy: 1)
    }

    @MainActor
    func testDeferredNavigationUsesTheLastCommandBeforeLayout() throws {
        let value = article(size: 22)
        let source = value.string as NSString
        let first = source.range(of: "Izoh 13.")
        let last = source.range(of: "Izoh 58.")
        for command in ["meaning", "find", "top", "cancel", "replace"] {
            let text = readingView()
            text.frame = .zero
            text.replaceArticle(value, newWord: true, phrase: first.location)
            text.focusHit(first)
            text.jump(to: last.location)
            switch command {
            case "find": text.focusHit(first)
            case "top": text.jump(to: 0)
            case "cancel":
                text.focusHit(first)
                text.focusHit(nil)
            case "replace": text.replaceArticle(value, newWord: true)
            default: break
            }
            text.frame = CGRect(x: 0, y: 0, width: 236, height: 165)
            text.layoutIfNeeded()
            if command == "meaning" {
                XCTAssertTrue(try isVisible(last.location, in: text), command)
            } else if command == "find" {
                XCTAssertTrue(try isVisible(first.location, in: text), command)
            } else {
                XCTAssertEqual(text.contentOffset.y, 0, accuracy: 1, command)
            }
        }
    }

    @MainActor
    func testVisiblePassageSurvivesAZeroSizedIntermediateLayout() throws {
        let text = readingView()
        let source = text.attributedText.string as NSString
        let passage = source.range(of: "Izoh 31.")
        text.jump(to: passage.location)
        XCTAssertTrue(try isVisible(passage.location, in: text))
        text.frame.size = .zero
        text.layoutIfNeeded()
        text.replaceArticle(article(size: 28), newWord: false)
        text.frame.size = CGSize(width: 246, height: 176)
        text.layoutIfNeeded()
        XCTAssertTrue(try isVisible(passage.location, in: text))
    }

    @MainActor
    func testDistantDestinationsUseTheFinalLinePositionsOnFirstOpen() throws {
        let article = article(size: 22)
        let late = (article.string as NSString).range(of: "Izoh 58.")
        for destination in ["meaning", "find", "expression"] {
            let text = readingView()
            text.frame.size = CGSize(width: 228, height: 164)
            text.replaceArticle(article, newWord: true,
                                phrase: destination == "expression" ? late.location : nil)
            if destination == "meaning" { text.jump(to: late.location) }
            if destination == "find" { text.focusHit(late) }
            XCTAssertTrue(try isVisible(late.location, in: text), destination)
            text.layoutManager.ensureLayout(for: text.textContainer)
            XCTAssertTrue(try isVisible(late.location, in: text), destination)
        }
    }

    @MainActor
    func testGrowingTextAndNarrowingReaderPreserveManualPassageInsteadOfOffscreenFind() throws {
        let text = readingView()
        let source = text.attributedText.string as NSString
        let hit = source.range(of: "Izoh 5.")
        let passage = source.range(of: "Izoh 32.")
        text.focusHit(hit)
        // The reader scrolls away from the active match with Find still open.
        let top = try line(passage.location, in: text).minY
        text.setContentOffset(CGPoint(x: 0, y: top), animated: false)
        text.selectedRange = passage
        let previous = try line(passage.location, in: text).minY - text.bounds.minY
        XCTAssertLessThan(try line(hit.location, in: text).maxY, text.bounds.minY)
        text.replaceArticle(article(size: 28), newWord: false)
        let larger = try line(passage.location, in: text)
        XCTAssertEqual(larger.minY - text.bounds.minY, previous, accuracy: larger.height)
        XCTAssertEqual(text.selectedRange, passage)
        text.frame.size = CGSize(width: 240, height: 170)
        let narrower = try line(passage.location, in: text)
        XCTAssertEqual(narrower.minY - text.bounds.minY, previous, accuracy: narrower.height)
        XCTAssertLessThan(try line(hit.location, in: text).maxY, text.bounds.minY)
        XCTAssertEqual(text.selectedRange, passage)
    }

    @MainActor
    func testVisibleHitSurvivesKeyboardAndTextGrowthUntilDeliberateNavigation() throws {
        let text = readingView()
        let source = text.attributedText.string as NSString
        let hit = source.range(of: "Izoh 20.")
        text.focusHit(hit)
        let initial = try line(hit.location, in: text)
        text.setContentOffset(CGPoint(x: 0, y: initial.minY - 240), animated: false)
        XCTAssertTrue(try isVisible(hit.location, in: text))
        text.frame.size.height = 125
        XCTAssertTrue(try isVisible(hit.location, in: text))
        text.replaceArticle(article(size: 30), newWord: false)
        XCTAssertTrue(try isVisible(hit.location, in: text))

        text.focusHit(nil)
        let sense = source.range(of: "Izoh 45.")
        text.jump(to: sense.location)
        XCTAssertTrue(try isVisible(sense.location, in: text))
        text.focusHit(hit)
        XCTAssertTrue(try isVisible(hit.location, in: text))
        text.replaceArticle(article(size: 16), newWord: true)
        text.frame.size.height = 310
        text.layoutIfNeeded()
        XCTAssertEqual(text.contentOffset.y, 0, accuracy: 1)
    }

    @MainActor
    func testResizingAcrossSplitViewKeepsTheReaderAndTextSelection() async throws {
        let model = DictionaryModel(store: DictionaryStore(libraryURL: temporaryLibrary()))
        model.setQuery("kitob")
        model.submit()
        try await waitFor("Open definition") { model.selection != nil }
        let entry = try XCTUnwrap(model.selection)
        let panes = LibraryPanes(isPad: true, hasSelection: true) { _ in
            Color.clear
        } reader: { split in
            ReaderView(model: model, entry: entry, definition: DefinitionText(entry.definition),
                       split: split, settings: {}).id(entry.id)
        }
        // Host the real reader in a resizable child without changing the
        // simulator's orientation or the test app's own window.
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        let window = UIWindow(windowScene: scene)
        let container = UIViewController()
        window.rootViewController = container
        window.isHidden = false
        defer { window.isHidden = true; window.rootViewController = nil }
        let host = UIHostingController(rootView: panes)
        host.safeAreaRegions = []
        container.addChild(host)
        container.view.addSubview(host.view)
        host.didMove(toParent: container)

        func article(in view: UIView) -> DefinitionView.ReadingTextView? {
            if let article = view as? DefinitionView.ReadingTextView { return article }
            for child in view.subviews {
                if let found = article(in: child) { return found }
            }
            return nil
        }
        var original: UITextView?
        let selection = NSRange(location: 0, length: entry.word.utf16.count)
        for width: CGFloat in [900, 480, 900] {
            host.view.frame = CGRect(x: 0, y: 0, width: width, height: 540)
            host.view.setNeedsLayout()
            host.view.layoutIfNeeded()
            let expected: CGFloat = width == 900 ? 557 : 480
            try await waitFor("Reader after resizing to \(width)") {
                guard let text = article(in: host.view) else { return false }
                return abs(text.bounds.width - expected) < 1
            }
            let text = try XCTUnwrap(article(in: host.view))
            if let original {
                XCTAssertTrue(text === original)
                XCTAssertEqual(text.selectedRange, selection)
            } else {
                original = text
                text.selectedRange = selection
            }
        }
    }

    @MainActor
    func testUnavailableBookmarksAndSplitViewSelectionRemainAccessible() async throws {
        let file = temporaryLibrary()
        try Data("Damaged library".utf8).write(to: file)
        let reader = DictionaryModel(store: DictionaryStore(libraryURL: file))
        reader.setQuery("ota")
        try await waitFor("Offline homonyms") { reader.libraryUnavailable && reader.result != nil }
        let result = try XCTUnwrap(reader.result)
        let entry = try XCTUnwrap(result.page.entries.first)
        XCTAssertTrue(entry.hasHomonyms)
        let cell = WordCell(style: .default, reuseIdentifier: "word")
        cell.configure(entry, snapshot: result, showPreviews: false, previewLines: 1, model: reader)
        cell.update(active: true, writing: false)
        let word = try XCTUnwrap(cell.contentView.subviews.first { $0.accessibilityIdentifier == "word.ota" })
        let bookmark = try XCTUnwrap(cell.contentView.subviews.first { $0.accessibilityIdentifier == "bookmark.ota" } as? UIButton)
        XCTAssertTrue(word.accessibilityTraits.contains([.button, .selected]))
        XCTAssertFalse(bookmark.isEnabled)
        XCTAssertEqual(bookmark.accessibilityLabel, "“ota” so‘zining xatcho‘pi")
        XCTAssertEqual(bookmark.accessibilityValue, "Saqlanganini aniqlab bo‘lmadi. \(entry.snippet)")
        let control = BookmarkAccessibility(entry, inList: false, unavailable: true)
        XCTAssertEqual(control.label, "Xatcho‘p")
        XCTAssertEqual(control.value, bookmark.accessibilityValue)

        // A previously selected row can be prefetched as the reader closes.
        let coordinator = WordList.Coordinator(reader)
        coordinator.tableView(UITableView(), willDisplay: cell, forRowAt: IndexPath(row: 0, section: 0))
        XCTAssertFalse(word.accessibilityTraits.contains(.selected))
        XCTAssertTrue(word.accessibilityTraits.contains(.button))
        XCTAssertTrue(word.accessibilityActivate())
        try await waitFor("Open selected meaning") { reader.selection?.id == entry.id }
        reader.closeReader()
        reader.setQuery("kitob")
        XCTAssertFalse(word.accessibilityActivate())
        try await waitFor("Updated results") { reader.result?.query == "kitob" }
        XCTAssertNil(reader.selection)
    }

    @MainActor
    func testUnavailableLibraryKeepsBookReadableAndRecoversAcrossWindows() async throws {
        let file = temporaryLibrary()
        let damaged = Data("Unreadable personal library".utf8)
        try damaged.write(to: file)
        let store = DictionaryStore(libraryURL: file)
        let saved = DictionaryModel(store: store)
        let reader = DictionaryModel(store: store)
        saved.selectSection(.favorites)
        reader.setQuery("kitob")
        reader.submit()
        try await waitFor("Read-only browsing") {
            saved.libraryUnavailable && reader.libraryUnavailable && reader.selection != nil
        }
        let entry = try XCTUnwrap(reader.selection)
        XCTAssertEqual(entry.word, "kitob")
        XCTAssertEqual(reader.notice, .libraryUnavailable)
        XCTAssertFalse(entry.isFavorite)
        do {
            try await store.setFavorite(true, for: entry.id)
            XCTFail("A temporary save would be lost")
        } catch SQLite.Failure.libraryUnavailable {}
        XCTAssertEqual(try Data(contentsOf: file), damaged)

        // Simulate access being restored to the original library.
        let original = temporaryLibrary()
        do {
            let book = try XCTUnwrap(Bundle.main.url(forResource: "dictionary", withExtension: "sqlite"))
            let db = try SQLite(library: original, book: book)
            try db.execute("INSERT INTO favorites(entry_id) VALUES (?)", [.integer(entry.id)])
        }
        try FileManager.default.removeItem(at: file)
        try FileManager.default.copyItem(at: original, to: file)
        saved.retryLibrary()
        try await waitFor("Bookmark restored in both windows") {
            !saved.libraryUnavailable && !reader.libraryUnavailable
                && saved.result?.page.entries.first?.id == entry.id && reader.selection?.isFavorite == true
        }
        XCTAssertNil(saved.notice)
        XCTAssertNil(reader.notice)
        let visits = try await store.page(in: .history)
        XCTAssertEqual(visits.total, 0)
    }

    @MainActor
    func testAutomaticLibraryRetryPreservesFirstNoticeAndRespectsDismissal() async throws {
        let file = temporaryLibrary()
        let damaged = Data("Unreadable library".utf8)
        try damaged.write(to: file)
        let store = DictionaryStore(libraryURL: file)
        let reader = DictionaryModel(store: store)
        reader.reload()
        try await waitFor("Initial unavailable notice") { reader.libraryUnavailable }
        XCTAssertEqual(reader.notice, .libraryUnavailable)

        reader.retryLibrary(automatically: true)
        await store.libraryOrder.enqueue {}.value
        XCTAssertEqual(reader.notice, .libraryUnavailable)
        reader.notice = nil
        reader.retryLibrary(automatically: true)
        await store.libraryOrder.enqueue {}.value
        XCTAssertNil(reader.notice)
        XCTAssertTrue(reader.libraryUnavailable)

        reader.retryLibrary()
        await store.libraryOrder.enqueue {}.value
        XCTAssertEqual(reader.notice, .libraryUnavailable)
        XCTAssertEqual(try Data(contentsOf: file), damaged)

        // Restoring access while backgrounded must still re-enable the lists.
        try FileManager.default.removeItem(at: file)
        reader.retryLibrary(automatically: true)
        try await waitFor("Library available again") { !reader.libraryUnavailable }
        XCTAssertNil(reader.notice)
    }

    @MainActor
    func testSlidingPagesDoNotEvictVisibleRowsAfterScrollReversal() {
        let size = DictionaryModel.pageSize
        let rows = 3 * size
        func trim(_ added: Int, prepend: Bool, top: Int) -> Int? {
            WordList.Coordinator.trimCount(rows: rows, added: added, prepend: prepend,
                                           firstVisible: top, lastVisible: top + 7)
        }
        XCTAssertEqual(trim(size, prepend: false, top: rows - 8), size)
        XCTAssertEqual(trim(size, prepend: true, top: 0), size)
        XCTAssertNil(trim(size, prepend: false, top: 0))
        XCTAssertNil(trim(size, prepend: true, top: rows - 8))
        XCTAssertEqual(trim(3, prepend: false, top: 3), 3)
        XCTAssertEqual(trim(3, prepend: true, top: rows - 11), 3)
    }

    func testLookupBoundsAndSelectedWordPunctuation() {
        let prefix = String(repeating: "a", count: 127)
        XCTAssertEqual(LookupText.limited(prefix + "xyz"), prefix + "x")
        XCTAssertEqual(LookupText.limited(prefix + "📚"), prefix)
        XCTAssertEqual(LookupText.limited(prefix + "a\u{301}"), prefix)
        XCTAssertEqual(LookupText.limited("X" + String(repeating: "\u{301}", count: 4096)), "")
        XCTAssertEqual(LookupText.selection(prefix + "xyz"), "")
        XCTAssertEqual(LookupText.selection("‘kitob’"), "kitob")
        XCTAssertEqual(LookupText.selection("«yog‘»"), "yog‘")
        XCTAssertEqual(LookupText.selection("(qat’),"), "qat’")
        XCTAssertEqual(LookupText.selection("‘qat’’"), "qat’")
        XCTAssertEqual(LookupText.selection("(avto-)"), "avto-")
        XCTAssertEqual(LookupText.selection("(-oq)"), "-oq")
        XCTAssertEqual(LookupText.selection("“radio‑”"), "radio‑")
        XCTAssertEqual(LookupText.selection("“O‘zbek\u{0}\n\u{a0}tili!”"), "O‘zbek tili")
        XCTAssertEqual(LookupText.selection("«ko\u{200b}‘n\u{ad}gil»"), "ko‘ngil")
        XCTAssertEqual(LookupText.selection("У\u{200b}\u{0306}"), "Ў")
        XCTAssertEqual(LookupText.selection(" – ‘ ’ "), "")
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

    func testExactStemsOutrankAnEarlierApostropheFallback() async throws {
        let store = DictionaryStore(libraryURL: temporaryLibrary())
        for (query, word) in [
            ("borayotgan", "bormoq"), ("borayotganlar", "bormoq"),
            ("bo‘rayotgan", "bo‘ramoq"), ("ortayotgan", "ortmoq"),
            ("o‘rtayotgan", "o‘rtamoq"), ("qarayotgan", "qaramoq"),
            ("bog‘imni", "bog‘"), ("qogozni", "qog‘oz"), ("o‘qiyotgan", "o‘qimoq"),
            ("darsini", "dars"), ("qalamni", "qalam"), ("ismga", "ism")
        ] {
            let page = try await store.page(in: .dictionary, query: query)
            XCTAssertEqual(page.total, 0, query)
            XCTAssertEqual(page.suggestions.first?.word, word, query)
            if query == "bog‘imni" { XCTAssertTrue(page.suggestions.allSatisfy { $0.word == word }) }
        }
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
        for (original, query) in [
            ("Röntgen", "Röntgen"), ("Ro\u{0308}ntgen", "Röntgen"),
            ("ko\u{200b}ngil", "кўнгил"), ("s\u{0327}ahar", "shahar"),
            ("Ğişt", "g‘isht"), ("şç", "shch"), ("Щ", "h"),
            ("a\u{2009}\u{feff}b", "a b"), ("батальон", "batalyon"),
            ("O\u{0313}", "ў"), ("👋", "👋"), ("O\u{200b}\u{0308}", "ö")
        ] {
            let sentence = "📚 \(original)."
            XCTAssertEqual(TextMatches.ranges(in: sentence, for: query),
                           [NSRange(location: 3, length: original.utf16.count)], original)
        }
        XCTAssertEqual(TextMatches.ranges(in: "ma’no", for: "ma"), [NSRange(location: 0, length: 2)])
        XCTAssertTrue(TextMatches.ranges(in: "bir ikki", for: "‘ ‘").isEmpty)
    }

    func testFindIgnoresStressAndVariationWithoutChangingIndexedSpellings() async throws {
        let store = DictionaryStore(libraryURL: temporaryLibrary())
        let loaded = try await store.entry(id: 12368)
        let article = try XCTUnwrap(loaded)
        let original = TextMatches.ranges(in: article.definition, for: "kitob")
        XCTAssertFalse(original.isEmpty)
        for query in ["kitób", "kito\u{0301}b", "кито\u{0300}б", "китоб\u{FE0F}"] {
            let page = try await store.page(in: .dictionary, query: query)
            XCTAssertEqual(page.submission, .open(article.id), query)
            XCTAssertEqual(TextMatches.ranges(in: article.definition, for: query), original, query)
        }
        XCTAssertEqual(SearchKey.fold("kitób"), "kitób")
        XCTAssertTrue(TextMatches.ranges(in: "kitob", for: "kitób,").isEmpty)
        XCTAssertTrue(TextMatches.ranges(in: "kitob", for: "\u{0301}\u{FE0F}").isEmpty)
    }

    func testFindKeepsSourceRangesAndCyrillicContextAcrossStressMarks() {
        for (source, query) in [
            ("kitób,", "kitob,"), ("kito\u{0301}b", "китоб"),
            ("lycée", "lycee"), ("o\u{0301}", "o"), ("✈\u{FE0F}", "✈"),
            ("📚\u{FE0E}", "📚"), ("Ё\u{0301}Л", "yol"),
            ("У\u{0301}\u{0306}збек", "o‘zbek"), ("ма\u{0301}естро", "mayestro"),
            ("конституц\u{0301}ия", "konstitutsiya"), ("баталь\u{FE0F}он", "batalyon"),
            ("объ\u{0301}ект", "obyekt")
        ] {
            let text = "📘 \(source)!"
            XCTAssertEqual(TextMatches.ranges(in: text, for: query),
                           [NSRange(location: 3, length: source.utf16.count)], source)
        }
    }

    func testPhraseLocationsAndPreviewBoundariesKeepUnicodeIntact() throws {
        let leading = "[izoh] 📚 o\u{0308}zbek "
        let text = DefinitionText(leading + "So‘z birikmasi")
        let position = leading.unicodeScalars.count + 1
        XCTAssertEqual(text.phraseLocation(startingAt: position), leading.utf16.count)
        XCTAssertEqual(text.phraseLocation(startingAt: 1), 0)
        for invalid in [Int.min, 0, text.text.unicodeScalars.count + 1, Int.max] {
            XCTAssertNil(text.phraseLocation(startingAt: invalid))
        }

        let words = String(repeating: "a", count: 95) + " " + String(repeating: "b", count: 43)
        XCTAssertEqual(WordEntry.snippet(words + " keyingi"), words + "…")
        XCTAssertEqual(WordEntry.snippet(words + "!"), words + "!")
        let clipped = String(repeating: "a", count: 138) + "…"
        XCTAssertEqual(WordEntry.snippet(clipped + " keyingi"), clipped)

        let sense = "1. Birinchi " + String(repeating: "a", count: 83)
        XCTAssertEqual(sense.count, 95)
        XCTAssertEqual(DefinitionText(sense + " keyingi").senses.first?.preview, sense + "…")
        XCTAssertEqual(DefinitionText(sense + "!").senses.first?.preview, sense + "!")
        let pause = String(sense.dropLast()) + "…"
        XCTAssertEqual(DefinitionText(pause + " keyingi").senses.first?.preview, pause)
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

    func testSenseNumbersAfterGrammaticalLabelsKeepOriginalOffsets() {
        let labels = ["snq. son", "(3-sh. birl. burni)", "1-sh. birl.", "ot, esk.", "kam qo‘ll.", "dona son", "s.t."]
        let example = String(repeating: "📚 Misol. ", count: 15)
        let text = labels.enumerated().map { "\($0.element) \($0.offset + 1). \(example)" }.joined(separator: "\n")
        let parsed = DefinitionText(text)
        XCTAssertTrue(parsed.navigable)
        XCTAssertEqual(parsed.senses.map { (text as NSString).substring(with: $0.range) },
                       labels.indices.map { "\($0 + 1)." })
        XCTAssertFalse(DefinitionText("Matn orasida 1. \(example)\n2. \(example)\n3. \(example)").navigable)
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
            guard LookupText.selection(title) == title,
                  match == NSRange(location: 0, length: title.utf16.count) else { return row.int(0) }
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

    @MainActor
    func testVisibleRefreshFollowsScrollingWithinAndBeyondTheRequestedPage() async throws {
        let store = DictionaryStore(libraryURL: temporaryLibrary())
        let reader = DictionaryModel(store: store)
        reader.reload()
        try await waitFor("Initial rows") { reader.result != nil }
        for (start, latest) in [(100, 122), (122, 184), (184, 420), (420, 215)] {
            let old = try XCTUnwrap(reader.result)
            reader.remember(position: start, for: old)
            reader.reload(keepVisible: true)
            // Simulate scrolling while another window's bookmark change is loading.
            reader.remember(position: latest, for: old)
            reader.pageFailed(old)
            try await waitFor("Refreshed page at \(latest)") {
                reader.result != nil && reader.result?.id != old.id
            }
            let result = try XCTUnwrap(reader.result)
            XCTAssertFalse(reader.loadFailed)
            XCTAssertEqual(result.target, latest)
            let index = latest - result.start
            let expected = try await store.page(in: .dictionary, offset: latest, limit: 1)
            XCTAssertGreaterThanOrEqual(index, 0)
            XCTAssertGreaterThanOrEqual(result.page.entries.count - index, DictionaryModel.pageSize / 2)
            if result.page.entries.indices.contains(index) {
                XCTAssertEqual(result.page.entries[index].id, expected.entries.first?.id)
            }
        }
    }

    @MainActor
    func testSuggestionPositionSurvivesBookmarkRefreshAndLateScrolling() async throws {
        let reader = DictionaryModel(store: DictionaryStore(libraryURL: temporaryLibrary()))
        reader.setQuery("yux")
        try await waitFor("Spelling suggestions") { reader.result != nil }
        let initial = try XCTUnwrap(reader.result)
        XCTAssertEqual(initial.page.total, 0)
        XCTAssertTrue(initial.suggested)
        let position = initial.count / 2
        XCTAssertGreaterThan(position, 0)
        let chosen = try XCTUnwrap(initial.page.suggestions.dropFirst(position).first)
        reader.remember(position: position, for: initial)
        reader.toggleFavorite(chosen)
        try await waitFor("Bookmark in suggestions") {
            reader.result?.page.suggestions.contains { $0.id == chosen.id && $0.isFavorite } == true
        }
        XCTAssertEqual(reader.result?.target, position)
        XCTAssertEqual(reader.result?.start, 0)
        XCTAssertEqual(reader.result?.count, initial.count)

        reader.selectSection(.favorites)
        try await waitFor("Saved suggestion") { reader.result?.page.entries.first?.id == chosen.id }
        reader.selectSection(.dictionary)
        try await waitFor("Suggestions restored") { reader.result?.suggested == true }
        XCTAssertEqual(reader.result?.target, position)

        // A newer scroll can arrive while a bookmark in another window refreshes the list.
        for latest in [1, Int.max, -1] {
            let old = try XCTUnwrap(reader.result)
            reader.reload(keepVisible: true)
            reader.remember(position: latest, for: old)
            try await waitFor("Refreshed suggestions") { reader.result != nil && reader.result?.id != old.id }
            let updated = try XCTUnwrap(reader.result)
            XCTAssertEqual(updated.target, min(max(0, latest), initial.count - 1))
            XCTAssertTrue(updated.page.suggestions.indices.contains(updated.target))
        }
    }

    @MainActor
    func testExplicitJumpAndReturnOverrideScrollingDuringRefresh() async throws {
        let store = DictionaryStore(libraryURL: temporaryLibrary())
        let reader = DictionaryModel(store: store)
        reader.setQuery("ot")
        try await waitFor("Homonyms") { reader.result != nil }
        let old = try XCTUnwrap(reader.result)
        reader.remember(position: 24, for: old)
        reader.reload(keepVisible: true)
        reader.submit()
        reader.remember(position: 48, for: old)
        try await waitFor("Return shows the choices") { reader.notice == .severalMeanings }
        XCTAssertEqual(reader.result?.target, 0)
        XCTAssertNil(reader.selection)

        let beforeJump = try XCTUnwrap(reader.result)
        reader.remember(position: 52, for: beforeJump)
        reader.jump(to: "Ch")
        reader.reload(keepVisible: true)
        reader.remember(position: 60, for: beforeJump)
        try await waitFor("Jump survives the refresh") { reader.result != nil }
        let expected = try await store.firstOffset(for: "Ch")
        XCTAssertEqual(reader.result?.target, try XCTUnwrap(expected))
        XCTAssertEqual(reader.query, "")
    }

    @MainActor
    func testHistoryClearOrdersPendingAndLaterOpensAcrossWindows() async throws {
        let store = DictionaryStore(libraryURL: temporaryLibrary())
        let page = try await store.page(in: .dictionary, limit: 2)
        let first = try XCTUnwrap(page.entries.first).id
        let second = try XCTUnwrap(page.entries.last).id
        let reader = DictionaryModel(store: store)
        let random = DictionaryModel(store: store)
        let manager = DictionaryModel(store: store)
        try await store.recordVisit(first)
        manager.selectSection(.history)
        try await waitFor("History before clearing") { manager.result?.count == 1 }

        // All three actions occur before either reader can return its lookup.
        reader.open(id: second)
        random.open()
        manager.clear(.history)
        try await waitFor("Earlier definitions stay open after clearing") {
            reader.selection?.id == second && random.selection != nil && !manager.writing
                && manager.result?.count == 0
        }
        let cleared = try await store.page(in: .history)
        XCTAssertEqual(cleared.total, 0)

        // An explicit new visit immediately after Clear must be retained.
        reader.open(id: first)
        manager.clear(.history)
        random.open(id: second)
        try await waitFor("Only the later visit survives") {
            reader.selection?.id == first && random.selection?.id == second && !manager.writing
                && manager.result?.page.entries.map(\.id) == [second]
        }
        let reopened = try await store.page(in: .history)
        XCTAssertEqual(reopened.entries.map(\.id), [second])
        XCTAssertNil(manager.notice)
    }

    @MainActor
    func testRemovingOneHistoryRowDoesNotSuppressOtherPendingVisits() async throws {
        let store = DictionaryStore(libraryURL: temporaryLibrary())
        let page = try await store.page(in: .dictionary, limit: 2)
        let removed = try XCTUnwrap(page.entries.first).id
        let kept = try XCTUnwrap(page.entries.last).id
        let reader = DictionaryModel(store: store)
        let other = DictionaryModel(store: store)
        let manager = DictionaryModel(store: store)
        try await store.recordVisit(removed)

        reader.open(id: removed)
        other.open(id: kept)
        manager.removeFromHistory(removed)
        try await waitFor("Targeted removal and both definitions") {
            !manager.writing && reader.selection?.id == removed && other.selection?.id == kept
        }
        let remaining = try await store.page(in: .history)
        XCTAssertEqual(remaining.entries.map(\.id), [kept])

        other.closeReader()
        other.open()
        manager.removeFromHistory(removed)
        try await waitFor("Random definition after targeted removal") {
            !manager.writing && other.selection != nil
        }
        let chosen = try XCTUnwrap(other.selection).id
        let recent = try await store.page(in: .history)
        let expected = chosen == removed || chosen == kept ? [kept] : [chosen, kept]
        XCTAssertEqual(recent.entries.map(\.id), expected)
        XCTAssertNil(manager.notice)
    }

    @MainActor
    func testPendingExactReturnPrecedesAnotherWindowsHistoryClear() async throws {
        let store = DictionaryStore(libraryURL: temporaryLibrary())
        let reader = DictionaryModel(store: store)
        let manager = DictionaryModel(store: store)
        reader.setQuery("kitob")
        reader.submit()
        manager.clear(.history)
        try await waitFor("Submitted word remains readable after clearing") {
            reader.selection?.word == "kitob" && !manager.writing
        }
        let cleared = try await store.page(in: .history)
        XCTAssertEqual(cleared.total, 0)
        XCTAssertNil(reader.notice)
        XCTAssertNil(manager.notice)
    }

    @MainActor
    func testBookmarkChangesAndReaderFollowWindowOrderOnlyWithinOneStore() async throws {
        let store = DictionaryStore(libraryURL: temporaryLibrary())
        let page = try await store.page(in: .dictionary, query: "kitob")
        let entry = try XCTUnwrap(page.entries.first)
        let reader = DictionaryModel(store: store)
        let writer = DictionaryModel(store: store)
        let manager = DictionaryModel(store: store)
        let independent = DictionaryModel(store: DictionaryStore(libraryURL: temporaryLibrary()))

        // Hold just one library's queue while the other commits a bookmark.
        let gate = AsyncStream<Void>.makeStream()
        defer { gate.continuation.finish() }
        store.libraryOrder.enqueue { for await _ in gate.stream {} }
        writer.toggleFavorite(entry)
        reader.open(id: entry.id)
        manager.clear(.favorites)
        independent.toggleFavorite(entry)
        try await waitFor("Unrelated library can write") { !independent.writing }
        XCTAssertTrue(writer.writing)
        let isolated = try await independent.store.page(in: .favorites)
        XCTAssertEqual(isolated.entries.map(\.id), [entry.id])
        gate.continuation.finish()

        try await waitFor("Clear follows the earlier save and open") {
            !writer.writing && !manager.writing && reader.selection?.isFavorite == false
        }
        let cleared = try await store.page(in: .favorites)
        XCTAssertEqual(cleared.total, 0)

        reader.closeReader()
        manager.clear(.favorites)
        writer.toggleFavorite(entry)
        reader.open(id: entry.id)
        try await waitFor("New bookmark survives earlier clear") {
            !writer.writing && !manager.writing && reader.selection?.isFavorite == true
        }
        await store.libraryOrder.enqueue {}.value
        let saved = try await store.page(in: .favorites)
        XCTAssertEqual(saved.entries.map(\.id), [entry.id])
        XCTAssertNil(writer.notice)
        XCTAssertNil(manager.notice)
    }

    @MainActor
    func testAlphabetChoiceOnlyKeepsADefinitionWhenTheListIsStillVisible() async throws {
        let model = DictionaryModel(store: DictionaryStore(libraryURL: temporaryLibrary()))
        model.setQuery("kitob")
        model.submit()
        try await waitFor("Open definition") { model.selection != nil }
        let id = try XCTUnwrap(model.selection?.id)
        model.jump(to: "Ch", keepReader: true)
        try await waitFor("Sidebar shows Ch") { model.result?.page.entries.first?.word.hasPrefix("ch") == true }
        XCTAssertEqual(model.selection?.id, id)
        model.jump(to: "Sh", keepReader: false)
        try await waitFor("Narrow window shows Sh") { model.result?.page.entries.first?.word.hasPrefix("sh") == true }
        XCTAssertNil(model.selection)
    }

    @MainActor
    func testAlphabetJumpExposesEarlierRowsWithoutDraggingOrMovingTheTarget() async throws {
        let store = DictionaryStore(libraryURL: temporaryLibrary())
        let reader = DictionaryModel(store: store)
        reader.jump(to: "Ch")
        try await waitFor("Ch rows") { reader.result != nil }
        let jump = try XCTUnwrap(reader.result)
        let target = try XCTUnwrap(jump.page.entries.first)
        let preceding = try await store.page(in: .dictionary, offset: jump.target - 1, limit: 1)
        let previous = try XCTUnwrap(preceding.entries.first)
        let coordinator = WordList.Coordinator(reader)
        let table = WordList.makeTable(coordinator)
        table.frame = CGRect(x: 0, y: 0, width: 320, height: 380)
        coordinator.apply(jump, selection: nil, writing: false, showPreviews: true, previewLines: 2, to: table)

        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        let window = UIWindow(windowScene: scene)
        let host = UIViewController()
        window.rootViewController = host
        window.isHidden = false
        defer {
            coordinator.fetch?.cancel()
            window.isHidden = true
            window.rootViewController = nil
        }
        host.view.addSubview(table)
        table.layoutIfNeeded()
        func checkAnchor(_ row: Int, id: Int64, gap: CGFloat) {
            table.layoutIfNeeded()
            let path = IndexPath(row: row, section: 0)
            XCTAssertEqual((table.cellForRow(at: path) as? WordCell)?.entryID, id)
            XCTAssertEqual(table.rectForRow(at: path).minY - table.contentOffset.y, gap, accuracy: 1)
        }
        checkAnchor(0, id: target.id, gap: 0)
        let size = DictionaryModel.pageSize
        try await waitFor("Earlier page without a pan gesture") {
            coordinator.fetch == nil && table.numberOfRows(inSection: 0) == 2 * size
        }
        await Task.yield()
        checkAnchor(size, id: target.id, gap: 0)

        // A focus move can now reach and activate the previous dictionary row.
        let path = IndexPath(row: size - 1, section: 0)
        table.scrollToRow(at: path, at: .top, animated: false)
        table.layoutIfNeeded()
        let cell = try XCTUnwrap(table.cellForRow(at: path) as? WordCell)
        XCTAssertEqual(cell.entryID, previous.id)
        let button = try XCTUnwrap(cell.contentView.subviews.first {
            $0.accessibilityIdentifier == "word.\(previous.word)"
        })
        XCTAssertTrue(button.accessibilityActivate())
        await store.libraryOrder.enqueue {}.value
        XCTAssertEqual(reader.selection?.id, previous.id)
        reader.closeReader()

        // Only three earlier entries exist here. Preserve a partial scroll
        // that happened between the compact list's layout and the fetch.
        reader.remember(position: 3, for: jump)
        reader.reload(keepVisible: true)
        try await waitFor("Short preceding page") { reader.result != nil && reader.result?.id != jump.id }
        let nearStart = try XCTUnwrap(reader.result)
        let fourth = try XCTUnwrap(nearStart.page.entries.first)
        coordinator.apply(nearStart, selection: nil, writing: false, showPreviews: false, previewLines: 1, to: table)
        table.setContentOffset(CGPoint(x: 0, y: 9), animated: false)
        checkAnchor(0, id: fourth.id, gap: -9)
        try await waitFor("Three compact rows inserted above the partial row") {
            coordinator.fetch == nil && table.numberOfRows(inSection: 0) == size + 3
        }
        await Task.yield()
        checkAnchor(3, id: fourth.id, gap: -9)
    }

    @MainActor
    func testLoadedReturnCancelsPendingTapWithoutRecordingAnUnreadVisit() async throws {
        let store = DictionaryStore(libraryURL: temporaryLibrary())
        let reader = DictionaryModel(store: store)
        let recent = DictionaryModel(store: store)
        recent.selectSection(.history)
        try await waitFor("Empty history") { recent.result?.count == 0 }
        let original = try XCTUnwrap(recent.result).id
        for query in ["ot", "kitobx", "ktiob"] {
            reader.notice = nil
            reader.setQuery(query)
            try await waitFor("Loaded results for \(query)") { reader.result?.query == query }
            let result = try XCTUnwrap(reader.result)
            let entry = try XCTUnwrap(result.page.entries.first ?? result.page.suggestions.first)
            reader.open(id: entry.id)
            reader.submit()
            await store.libraryOrder.enqueue {}.value
            XCTAssertNil(reader.selection, query)
            XCTAssertEqual(reader.notice, query == "ot" ? .severalMeanings : nil, query)
            XCTAssertEqual(reader.result?.id, result.id)
            XCTAssertEqual(recent.result?.id, original)
            let visits = try await store.page(in: .history)
            XCTAssertEqual(visits.total, 0, query)
        }

        let suggestion = try XCTUnwrap(reader.result?.page.suggestions.first)
        reader.open(id: suggestion.id)
        try await waitFor("A later explicit selection is a visit") {
            reader.selection?.id == suggestion.id && recent.result?.page.entries.map(\.id) == [suggestion.id]
        }
    }

    @MainActor
    func testRetryThenImmediateOpenRecordsOnlyRecoveredVisitAcrossWindows() async throws {
        let file = temporaryLibrary()
        try Data("Unreadable library".utf8).write(to: file)
        let store = DictionaryStore(libraryURL: file)
        let reader = DictionaryModel(store: store)
        let saved = DictionaryModel(store: store)
        let recent = DictionaryModel(store: store)
        reader.reload()
        saved.selectSection(.favorites)
        recent.selectSection(.history)
        try await waitFor("All windows using the fallback") {
            reader.libraryUnavailable && saved.libraryUnavailable && recent.libraryUnavailable
        }
        let rows = try XCTUnwrap(reader.result).page.entries
        let first = try XCTUnwrap(rows.first).id
        let second = try XCTUnwrap(rows.dropFirst().first).id
        reader.notice = nil
        reader.open(id: first)
        await store.libraryOrder.enqueue {}.value
        XCTAssertEqual(reader.selection?.id, first)
        XCTAssertNil(reader.notice, "Opening while unavailable should not repeat the alert")

        let book = try XCTUnwrap(Bundle.main.url(forResource: "dictionary", withExtension: "sqlite"))
        let original = temporaryLibrary()
        do {
            let db = try SQLite(library: original, book: book)
            try db.execute("INSERT INTO favorites(entry_id) VALUES (?)", [.integer(second)])
        }
        try FileManager.default.removeItem(at: file)
        try FileManager.default.copyItem(at: original, to: file)
        // Retry and the new open precede any refreshed rows reaching the reader.
        saved.retryLibrary()
        reader.open(id: second)
        try await waitFor("Restored bookmark and the first new visit") {
            !reader.libraryUnavailable && !saved.libraryUnavailable && !recent.libraryUnavailable
                && reader.selection?.id == second && reader.selection?.isFavorite == true
                && saved.result?.page.entries.map(\.id) == [second]
                && recent.result?.page.entries.map(\.id) == [second]
        }
        XCTAssertNil(reader.notice)
        XCTAssertNil(saved.notice)
        XCTAssertNil(recent.notice)

        saved.clear(.favorites)
        recent.clear(.history)
        reader.open(id: first)
        reader.closeReader()
        await store.libraryOrder.enqueue {}.value
        try await waitFor("Later clears and a cancelled open") {
            reader.selection == nil && reader.result?.page.entries.dropFirst().first?.isFavorite == false
                && saved.result?.count == 0 && recent.result?.count == 0
        }
        let visits = try await store.page(in: .history)
        XCTAssertEqual(visits.total, 0)
    }
}
