import UIKit
import XCTest

extension XCUIApplication {
    /// SwiftUI lists don't create offscreen controls until they scroll into view.
    /// Move less than one page at a time so a short row can't be skipped.
    @MainActor
    func revealBelow(_ element: XCUIElement, showBottom: Bool = false,
                     file: StaticString = #filePath, line: UInt = #line) {
        for _ in 0..<12 {
            if element.exists && element.isHittable && (!showBottom || element.frame.maxY <= frame.maxY - 8) {
                return
            }
            let start = coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.72))
            let end = coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.35))
            start.press(forDuration: 0.05, thenDragTo: end, withVelocity: .fast, thenHoldForDuration: 0.15)
        }
        XCTAssertTrue(element.exists && element.isHittable, "Could not reach \(element)", file: file, line: line)
    }
}

/// The app uses an isolated library and preferences for every test session.
@MainActor
final class DictionaryUITests: XCTestCase {
    private func launch() -> XCUIApplication {
        continueAfterFailure = false
        let app = XCUIApplication()
        app.launchEnvironment["IZOHLI_TEST_SESSION"] = UUID().uuidString
        app.launch()
        XCTAssertTrue(app.tables["browse.results"].waitForExistence(timeout: 12))
        return app
    }

    private func item(_ id: String, in app: XCUIApplication) -> XCUIElement {
        app.descendants(matching: .any)[id].firstMatch
    }

    private func tap(_ id: String, in scope: XCUIElement,
                     file: StaticString = #filePath, line: UInt = #line) {
        let control = scope.buttons[id].firstMatch
        XCTAssertTrue(control.waitForExistence(timeout: 6), "Missing \(id)", file: file, line: line)
        control.tap()
    }

    private func search(_ text: String, in app: XCUIApplication) {
        let field = app.textFields["browse.query"]
        field.tap()
        field.typeText(text)
    }

    private func snapshot(_ name: String) {
        let attachment = XCTAttachment(screenshot: XCUIScreen.main.screenshot())
        attachment.name = name
        attachment.lifetime = .keepAlways
        add(attachment)
    }

    // The counter and caret can be correct while the text view renders a
    // blank page. Check for the active gold highlight inside the article,
    // excluding the toolbar, count and keyboard.
    private func assertMatch(in app: XCUIApplication, visible: Bool = true,
                             file: StaticString = #filePath, line: UInt = #line) {
        let capture = item("reader.content", in: app).screenshot()
        let width = Int(capture.image.size.width), height = Int(capture.image.size.height)
        guard let image = capture.image.cgImage, width > 0, height > 0,
              let space = CGColorSpace(name: CGColorSpace.sRGB),
              let rgb = CGContext(data: nil, width: width, height: height, bitsPerComponent: 8,
                                  bytesPerRow: width * 4, space: space,
                                  bitmapInfo: CGBitmapInfo.byteOrder32Big.rawValue | CGImageAlphaInfo.premultipliedLast.rawValue),
              let pixels = rgb.data?.assumingMemoryBound(to: UInt8.self) else {
            return XCTFail("Could not read the article screenshot", file: file, line: line)
        }
        rgb.draw(image, in: CGRect(x: 0, y: 0, width: width, height: height))
        let gold = withExtendedLifetime(rgb) {
            var total = 0
            for i in stride(from: 0, to: width * height * 4, by: 4) {
                if pixels[i] >= 210 && (155...215).contains(pixels[i + 1]) && pixels[i + 2] < 85 {
                    total += 1
                }
            }
            return total
        }
        if (gold >= 12) != visible {
            add(XCTAttachment(screenshot: capture))
            XCTFail(visible ? "The current match is outside the rendered article" : "The match should be offscreen",
                    file: file, line: line)
        }
    }

    func testSearchSaveReopenAndClear() {
        let app = launch()
        snapshot("dictionary")
        search("kitob", in: app)
        tap("word.kitob", in: app)
        XCTAssertTrue(item("reader.content", in: app).waitForExistence(timeout: 6))
        let bookmark = app.buttons["reader.favorite"].firstMatch
        XCTAssertTrue(bookmark.waitForExistence(timeout: 5))
        if app.buttons["reader.back"].label == "Orqaga" {
            for control in [app.buttons["browse.settings"], app.tables["browse.results"]] where control.exists {
                XCTAssertFalse(control.isHittable)
            }
        }
        XCTAssertGreaterThanOrEqual(bookmark.frame.width, 44)
        XCTAssertGreaterThanOrEqual(bookmark.frame.height, 44)
        // A status area on the side leaves this corner close to the system edge.
        bookmark.coordinate(withNormalizedOffset: CGVector(dx: 0.1, dy: 0.1)).tap()
        XCTAssertTrue(app.buttons.matching(NSPredicate(format: "identifier == 'reader.favorite' AND value == 'Saqlangan'"))
            .firstMatch.waitForExistence(timeout: 5))
        bookmark.coordinate(withNormalizedOffset: CGVector(dx: 0.9, dy: 0.9)).tap()
        XCTAssertTrue(app.buttons.matching(NSPredicate(format: "identifier == 'reader.favorite' AND value == 'Saqlanmagan'"))
            .firstMatch.waitForExistence(timeout: 5))
        tap("reader.favorite", in: app)
        XCTAssertTrue(app.buttons.matching(NSPredicate(format: "identifier == 'reader.favorite' AND value == 'Saqlangan'"))
            .firstMatch.waitForExistence(timeout: 5))
        snapshot("definition")
        tap("reader.back", in: app)
        XCTAssertEqual(app.textFields["browse.query"].value as? String, "kitob")
        tap("tab.favorites", in: app)
        XCTAssertTrue(item("word.kitob", in: app).waitForExistence(timeout: 5))
        snapshot("favorites")
        app.terminate()
        app.launch()
        tap("tab.favorites", in: app)
        XCTAssertTrue(item("word.kitob", in: app).waitForExistence(timeout: 5))
        XCTAssertEqual(app.buttons["browse.clearList"].firstMatch.label, "Tozalash")
        tap("browse.clearList", in: app)
        tap("Bekor qilish", in: app.alerts.firstMatch)
        XCTAssertTrue(item("word.kitob", in: app).exists)
        tap("browse.clearList", in: app)
        tap("clear.confirm", in: app.alerts.firstMatch)
        XCTAssertTrue(item("message.title", in: app).waitForExistence(timeout: 5))
        tap("tab.history", in: app)
        XCTAssertTrue(item("word.kitob", in: app).waitForExistence(timeout: 5))
        tap("browse.clearList", in: app)
        tap("clear.confirm", in: app.alerts.firstMatch)
        XCTAssertTrue(item("message.title", in: app).waitForExistence(timeout: 5))
    }

    func testOpeningAResultDismissesSearchEvenWhenReselectingTheSameArticle() {
        let app = launch()
        let field = app.textFields["browse.query"]
        let hideKeyboard = app.buttons["browse.dismissKeyboard"]
        let tab = app.buttons["tab.history"]
        search("kitob", in: app)
        tap("word.kitob", in: app)
        let back = app.buttons["reader.back"]
        XCTAssertTrue(back.waitForExistence(timeout: 6))
        if back.label == "Orqaga" {
            // A narrow window covers the list until the reader closes.
            back.tap()
            XCTAssertTrue(tab.waitForExistence(timeout: 5))
            XCTAssertFalse(hideKeyboard.exists)
            return
        }

        // The iPad sidebar can activate the already open article without
        // changing the reader's identity. A bookmark must keep search focused.
        field.tap()
        XCTAssertTrue(hideKeyboard.waitForExistence(timeout: 5))
        tap("bookmark.kitob", in: app)
        let saved = NSPredicate(format: "identifier == 'reader.favorite' AND value == 'Saqlangan'")
        XCTAssertTrue(app.buttons.matching(saved).firstMatch.waitForExistence(timeout: 5))
        XCTAssertTrue(hideKeyboard.isHittable)
        XCTAssertFalse(tab.exists)
        tap("word.kitob", in: app)
        XCTAssertTrue(tab.waitForExistence(timeout: 5))
        XCTAssertFalse(hideKeyboard.exists)
        XCTAssertEqual(field.value as? String, "kitob")

        tap("browse.clear", in: app)
        search("ktiob", in: app)
        let suggested = NSPredicate(format: "identifier == 'browse.count' AND label == 'O‘xshash so‘zlar'")
        XCTAssertTrue(app.staticTexts.matching(suggested).firstMatch.waitForExistence(timeout: 8))
        XCTAssertTrue(hideKeyboard.isHittable)
        tap("word.kitob", in: app)
        XCTAssertTrue(tab.waitForExistence(timeout: 5))
        XCTAssertFalse(hideKeyboard.exists)
        XCTAssertEqual(field.value as? String, "ktiob")
        XCTAssertTrue(app.buttons.matching(saved).firstMatch.exists)
    }

    func testSpellingFindAndReaderTools() {
        let app = launch()
        search("ktiob", in: app)
        XCTAssertTrue(item("word.kitob", in: app).waitForExistence(timeout: 6))
        snapshot("suggestions")
        tap("word.kitob", in: app)
        let toggle = app.buttons["reader.find"]
        XCTAssertTrue(toggle.waitForExistence(timeout: 6))
        XCTAssertEqual(toggle.label, "Izohdan qidirish")
        toggle.tap()
        let find = app.textFields["find.input"]
        XCTAssertTrue(find.waitForExistence(timeout: 5))
        XCTAssertEqual(toggle.label, "Qidiruvdan chiqish")
        XCTAssertEqual(find.placeholderValue, "So‘z yoki ibora")
        XCTAssertEqual(find.label, "So‘z yoki ibora")
        XCTAssertEqual(app.buttons["find.close"].label, "Qidiruvni yopish")
        find.tap()
        find.typeText("kitob")
        let count = app.staticTexts["find.count"]
        XCTAssertTrue(count.label.hasPrefix("1/"))
        tap("find.next", in: app)
        XCTAssertTrue(count.label.hasPrefix("2/"))
        snapshot("find")
        tap("find.previous", in: app)
        XCTAssertTrue(count.label.hasPrefix("1/"))
        toggle.tap()
        XCTAssertFalse(find.exists)
        XCTAssertEqual(toggle.label, "Izohdan qidirish")
        toggle.tap()
        XCTAssertTrue(find.waitForExistence(timeout: 5))
        XCTAssertFalse(count.exists)
        tap("find.close", in: app)
        XCTAssertEqual(toggle.label, "Izohdan qidirish")
        tap("reader.settings", in: app)
        XCTAssertTrue(app.steppers.firstMatch.waitForExistence(timeout: 5))
        app.steppers.firstMatch.buttons.element(boundBy: 1).tap()
        snapshot("settings")
        tap("settings.close", in: app)
        tap("reader.copy", in: app)
        XCTAssertTrue(app.staticTexts["Nusxa olindi"].waitForExistence(timeout: 4))
        tap("reader.back", in: app)
        tap("tab.history", in: app)
        XCTAssertTrue(item("word.kitob", in: app).waitForExistence(timeout: 5))
        app.tables["browse.results"].cells.firstMatch.swipeLeft()
        tap("O‘chirish", in: app)
        XCTAssertTrue(item("message.title", in: app).waitForExistence(timeout: 5))
    }

    func testAlphabetJumpRandomAndNoResults() {
        let app = launch()
        tap("browse.alphabet", in: app)
        let grid = app.scrollViews["alphabet.grid"].firstMatch
        XCTAssertTrue(grid.waitForExistence(timeout: 6))
        snapshot("alphabet")
        // Large Dynamic Type moves the final letters below the fold.
        let ch = app.buttons["letter.Ch"].firstMatch
        for _ in 0..<10 {
            if ch.exists && ch.isHittable { break }
            grid.swipeUp()
        }
        XCTAssertTrue(ch.isHittable)
        snapshot("alphabet-end")
        tap("letter.Ch", in: app)
        let prefix = NSPredicate(format: "identifier BEGINSWITH[c] 'word.ch'")
        let target = app.tables["browse.results"].descendants(matching: .any).matching(prefix).firstMatch
        XCTAssertTrue(target.waitForExistence(timeout: 5))
        XCTAssertTrue(target.isHittable)
        XCTAssertGreaterThanOrEqual(target.frame.minY, app.tables["browse.results"].frame.minY - 1)
        snapshot("jump")
        tap("browse.random", in: app)
        XCTAssertTrue(item("reader.content", in: app).waitForExistence(timeout: 5))
        tap("reader.back", in: app)
        search("zzz000zzz", in: app)
        XCTAssertTrue(item("message.title", in: app).waitForExistence(timeout: 6))
        tap("browse.clear", in: app)
        XCTAssertTrue(app.tables["browse.results"].waitForExistence(timeout: 6))
    }

    func testExactExpressionShowsItsPreviewAndOpensWithoutFind() {
        let app = launch()
        search("kozingga qara", in: app)
        let row = app.buttons["word.ko‘z"].firstMatch
        let preview = XCTNSPredicateExpectation(
            predicate: NSPredicate(format: "value BEGINSWITH %@", "Ko‘zingga qara"), object: row)
        XCTAssertEqual(XCTWaiter.wait(for: [preview], timeout: 8), .completed)
        row.tap()
        XCTAssertTrue(item("reader.content", in: app).waitForExistence(timeout: 6))
        XCTAssertFalse(app.textFields["find.input"].exists)
        snapshot("expression-passage")
        tap("reader.back", in: app)
        XCTAssertEqual(app.textFields["browse.query"].value as? String, "kozingga qara")
        tap("tab.history", in: app)
        XCTAssertTrue(row.waitForExistence(timeout: 6))
        XCTAssertEqual(app.buttons.matching(identifier: "word.ko‘z").count, 1)
        XCTAssertFalse((row.value as? String ?? "").hasPrefix("Ko‘zingga qara"))
    }

    func testJumpToPrintedMeaning() {
        let app = launch()
        search("bosh", in: app)
        tap("word.bosh", in: app)
        tap("reader.senses", in: app)
        XCTAssertTrue(item("sense.1", in: app).waitForExistence(timeout: 6))
        app.revealBelow(app.buttons["sense.3"].firstMatch)
        snapshot("meanings")
        tap("sense.3", in: app)
        XCTAssertTrue(item("reader.content", in: app).waitForExistence(timeout: 6))
        snapshot("third-meaning")
        tap("reader.senses", in: app)
        tap("sense.1", in: app)
        XCTAssertTrue(item("reader.content", in: app).waitForExistence(timeout: 6))
        snapshot("first-meaning")
    }

    func testWrappingFindRendersBothEndsOfALongDefinition() {
        let app = launch()
        search("bosh", in: app)
        tap("word.bosh", in: app)
        // This long definition has thousands of matches. Wrap both ways
        // across its full length, including the previously offscreen hit.
        tap("reader.find", in: app)
        let input = app.textFields["find.input"]
        XCTAssertTrue(input.waitForExistence(timeout: 5))
        input.tap()
        input.typeText("a")
        let count = app.staticTexts["find.count"]
        XCTAssertTrue(count.waitForExistence(timeout: 5))
        let parts = count.label.split(separator: "/")
        guard parts.count == 2, parts[0] == "1", let total = parts.last, total != "1" else {
            return XCTFail("Expected multiple matches in bosh")
        }
        tap("find.previous", in: app)
        XCTAssertEqual(count.label, "\(total)/\(total)")
        assertMatch(in: app)
        snapshot("last-match")
        tap("find.next", in: app)
        XCTAssertEqual(count.label, "1/\(total)")
        assertMatch(in: app)
        snapshot("first-match")
    }

    func testFindReturnsToASingleMatchAfterManualScrolling() {
        let app = launch()
        search("olmoq", in: app)
        tap("word.olmoq", in: app)
        tap("reader.find", in: app)
        let field = app.textFields["find.input"]
        XCTAssertTrue(field.waitForExistence(timeout: 5))
        field.tap()
        field.typeText("kapalak\n")
        let count = app.staticTexts["find.count"]
        XCTAssertTrue(count.waitForExistence(timeout: 5))
        XCTAssertEqual(count.label, "1/1")
        assertMatch(in: app)
        for direction in ["find.next", "find.previous"] {
            item("reader.content", in: app).swipeUp()
            assertMatch(in: app, visible: false)
            tap(direction, in: app)
            XCTAssertEqual(count.label, "1/1")
            assertMatch(in: app)
        }
    }

    func testCyrillicSearchAndBookmarksFromList() {
        let app = launch()
        search("китоб", in: app)
        tap("browse.dismissKeyboard", in: app)
        XCTAssertTrue(item("word.kitob", in: app).waitForExistence(timeout: 6))
        snapshot("cyrillic")
        tap("bookmark.kitob", in: app)
        tap("tab.favorites", in: app)
        tap("bookmark.kitob", in: app)
        XCTAssertTrue(item("message.title", in: app).waitForExistence(timeout: 6))
        tap("tab.history", in: app)
        XCTAssertTrue(item("message.title", in: app).waitForExistence(timeout: 6))
        XCTAssertFalse(item("word.kitob", in: app).exists)
    }
}
