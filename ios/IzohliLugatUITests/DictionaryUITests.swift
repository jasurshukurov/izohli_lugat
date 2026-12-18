import XCTest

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

    func testSearchSaveReopenAndClear() {
        let app = launch()
        snapshot("dictionary")
        search("kitob", in: app)
        tap("word.kitob", in: app)
        XCTAssertTrue(item("reader.content", in: app).waitForExistence(timeout: 6))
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
        snapshot("alphabet")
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

    func testJumpToPrintedMeaning() {
        let app = launch()
        search("bosh", in: app)
        tap("word.bosh", in: app)
        tap("reader.senses", in: app)
        XCTAssertTrue(item("sense.3", in: app).waitForExistence(timeout: 6))
        snapshot("meanings")
        tap("sense.3", in: app)
        XCTAssertTrue(item("reader.content", in: app).waitForExistence(timeout: 6))
        snapshot("third-meaning")
        tap("reader.senses", in: app)
        tap("sense.1", in: app)
        XCTAssertTrue(item("reader.content", in: app).waitForExistence(timeout: 6))
        snapshot("first-meaning")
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
