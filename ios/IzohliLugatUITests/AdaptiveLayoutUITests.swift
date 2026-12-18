import XCTest

@MainActor
final class AdaptiveLayoutUITests: XCTestCase {
    private func launch() -> XCUIApplication {
        continueAfterFailure = false
        if XCUIDevice.shared.orientation != .portrait { XCUIDevice.shared.orientation = .portrait }
        let app = XCUIApplication()
        app.launchEnvironment["IZOHLI_TEST_SESSION"] = UUID().uuidString
        app.launch()
        XCTAssertTrue(app.textFields["browse.query"].waitForExistence(timeout: 15))
        return app
    }

    private func snapshot(_ name: String) {
        let image = XCTAttachment(screenshot: XCUIScreen.main.screenshot())
        image.name = name
        image.lifetime = .keepAlways
        add(image)
    }

    func testPrivacyInformationOpensInsideSettings() {
        let app = launch()
        app.buttons["browse.settings"].tap()
        let privacy = app.descendants(matching: .any)["settings.privacy"].firstMatch
        XCTAssertTrue(app.buttons["settings.close"].waitForExistence(timeout: 5))
        app.revealBelow(privacy)
        privacy.tap()
        let title = app.navigationBars["Maxfiylik siyosati"]
        XCTAssertTrue(title.waitForExistence(timeout: 5))
        XCTAssertTrue(app.staticTexts["privacy.offline"].label.contains("internetsiz"))
        snapshot("privacy")
        for (identifier, word) in [("local", "200"), ("backup", "zaxira"), ("sharing", "ulashish")] {
            let text = app.staticTexts["privacy.\(identifier)"]
            app.revealBelow(text)
            XCTAssertTrue(text.label.contains(word))
        }
        // iPhone Duo puts the system back button in a separate side bar.
        let inlineBack = title.buttons.firstMatch
        let back = inlineBack.exists ? inlineBack : app.buttons["BackButton"].firstMatch
        XCTAssertTrue(back.waitForExistence(timeout: 5))
        back.tap()
        XCTAssertTrue(privacy.waitForExistence(timeout: 5))
    }

    func testSubmittingAHomonymLeavesTheChoiceToTheReader() {
        let app = launch()
        let field = app.textFields["browse.query"]
        field.tap()
        field.typeText("ot\n")
        let alert = app.alerts.firstMatch
        XCTAssertTrue(alert.waitForExistence(timeout: 8))
        XCTAssertTrue(alert.staticTexts["Bir nechta izoh topildi. Keraklisini tanlang."].exists)
        alert.buttons["Yopish"].tap()

        let entries = app.buttons.matching(identifier: "word.ot")
        XCTAssertGreaterThanOrEqual(entries.count, 2)
        XCTAssertNotEqual(entries.element(boundBy: 0).value as? String, entries.element(boundBy: 1).value as? String)
        XCTAssertFalse(app.buttons["reader.back"].exists)
        entries.element(boundBy: 1).tap()
        XCTAssertTrue(app.buttons["reader.back"].waitForExistence(timeout: 5))
        app.buttons["reader.back"].tap()
        XCTAssertEqual(field.value as? String, "ot")
    }

    func testReadingAndSearchingAfterRotation() {
        let app = launch()
        let device = XCUIDevice.shared
        addTeardownBlock {
            await MainActor.run { XCUIDevice.shared.orientation = .portrait }
        }
        let field = app.textFields["browse.query"]
        field.tap()
        field.typeText("kitob\n")
        let back = app.buttons["reader.back"]
        XCTAssertTrue(back.waitForExistence(timeout: 8))
        device.orientation = .landscapeLeft
        let rotated = XCTNSPredicateExpectation(
            predicate: NSPredicate(format: "hittable == true"), object: app.buttons["reader.find"])
        XCTAssertEqual(XCTWaiter.wait(for: [rotated], timeout: 5), .completed)
        snapshot("landscape-reader")
        for control in ["reader.back", "reader.find", "reader.settings", "reader.copy", "reader.share", "reader.favorite"] {
            XCTAssertTrue(app.buttons[control].isHittable, control)
        }
        app.buttons["reader.find"].tap()
        let find = app.textFields["find.input"]
        XCTAssertTrue(find.waitForExistence(timeout: 5))
        XCTAssertEqual(find.placeholderValue, "So‘z yoki ibora")
        XCTAssertEqual(app.buttons["find.close"].label, "Qidiruvni yopish")
        find.tap()
        find.typeText("kitob")
        XCTAssertTrue(app.staticTexts["find.count"].label.hasPrefix("1/"))
        XCTAssertTrue(app.buttons["find.close"].isHittable)
        snapshot("landscape-find")
        app.buttons["find.close"].tap()
        XCTAssertEqual(app.buttons["reader.find"].label, "Izohdan qidirish")
        back.tap()
        XCTAssertEqual(field.value as? String, "kitob")
        field.tap()
        XCTAssertTrue(app.buttons["browse.dismissKeyboard"].waitForExistence(timeout: 5))
        XCTAssertTrue(app.buttons["word.kitob"].firstMatch.isHittable)
        snapshot("landscape-search")
        app.buttons["browse.dismissKeyboard"].tap()
        XCTAssertTrue(app.buttons["tab.history"].isHittable)
    }

    private func useCompactList(in app: XCUIApplication) {
        app.buttons["browse.settings"].tap()
        let toggle = app.switches["settings.previews"].firstMatch
        XCTAssertTrue(app.buttons["settings.close"].waitForExistence(timeout: 5))
        app.revealBelow(toggle, showBottom: true)
        XCTAssertEqual(toggle.value as? String, "1")
        // SwiftUI can expose both the entire form row and its switch.
        let track = toggle.switches.firstMatch
        (track.exists ? track : toggle).tap()
        let inactive = NSPredicate(format: "value == '0'")
        let changed = XCTNSPredicateExpectation(predicate: inactive, object: toggle)
        XCTAssertEqual(XCTWaiter.wait(for: [changed], timeout: 4), .completed)
        snapshot("previews-off")
        // The system can collapse the navigation bar while scrolling down.
        let close = app.buttons["settings.close"]
        if !close.exists || !close.isHittable { app.swipeDown() }
        XCTAssertTrue(close.waitForExistence(timeout: 4))
        close.tap()
        XCTAssertTrue(app.buttons["word.a"].waitForExistence(timeout: 5))
    }

    func testInflectedWordsOfferDistinctMeaningsWithoutOpeningOne() throws {
        let app = launch()
        useCompactList(in: app)
        let shortHeight = app.buttons["word.a"].frame.height
        let field = app.textFields["browse.query"]
        field.tap()
        field.typeText("yozgan\n")
        let options = app.buttons.matching(identifier: "word.yozmoq")
        XCTAssertTrue(options.firstMatch.waitForExistence(timeout: 8))
        XCTAssertFalse(app.buttons["reader.back"].exists)
        XCTAssertEqual(app.staticTexts["browse.count"].label, "O‘xshash so‘zlar")
        XCTAssertEqual(options.count, 4)
        let definitions = options.allElementsBoundByIndex.compactMap { $0.value as? String }
        XCTAssertEqual(Set(definitions).count, 4)
        let chosen = try XCTUnwrap(definitions.dropFirst().first)
        XCTAssertGreaterThan(options.firstMatch.frame.height, shortHeight)
        snapshot("root-suggestions")
        let bookmarks = app.buttons.matching(identifier: "bookmark.yozmoq")
        let chosenBookmark = bookmarks.element(boundBy: 1)
        XCTAssertEqual(chosenBookmark.value as? String, chosen)
        chosenBookmark.tap()
        app.buttons["tab.favorites"].tap()
        let saved = app.buttons.matching(identifier: "word.yozmoq")
        XCTAssertTrue(saved.firstMatch.waitForExistence(timeout: 5))
        XCTAssertEqual(saved.count, 1)
        XCTAssertEqual(saved.firstMatch.value as? String, chosen)
        XCTAssertGreaterThan(saved.firstMatch.frame.height, shortHeight)
        XCTAssertEqual(bookmarks.firstMatch.value as? String, chosen)
        snapshot("compact-saved-meaning")
        saved.firstMatch.tap()
        let readerMark = app.buttons["reader.favorite"]
        XCTAssertTrue(readerMark.waitForExistence(timeout: 5))
        XCTAssertEqual(readerMark.value as? String, "Saqlangan. \(chosen)")
        app.buttons["reader.back"].tap()
        app.buttons["tab.history"].tap()
        let recent = app.buttons.matching(identifier: "word.yozmoq")
        XCTAssertTrue(recent.firstMatch.waitForExistence(timeout: 5))
        XCTAssertEqual(recent.count, 1)
        XCTAssertGreaterThan(recent.firstMatch.frame.height, shortHeight)
        XCTAssertEqual(bookmarks.firstMatch.value as? String, chosen)
        snapshot("compact-history-meaning")
    }

    func testCompactListPersistsWithoutHidingBookmarks() {
        let app = launch()
        let word = app.buttons["word.a"]
        XCTAssertTrue(word.waitForExistence(timeout: 8))
        let initialHeight = app.tables["browse.results"].cells.firstMatch.frame.height
        useCompactList(in: app)
        XCTAssertTrue(word.waitForExistence(timeout: 5))
        XCTAssertLessThan(app.tables["browse.results"].cells.firstMatch.frame.height, initialHeight)
        XCTAssertTrue(app.buttons["bookmark.a"].isHittable)
        snapshot("compact-list")
        app.terminate()
        app.launch()
        XCTAssertTrue(word.waitForExistence(timeout: 10))
        XCTAssertLessThan(app.tables["browse.results"].cells.firstMatch.frame.height, initialHeight)
    }
}
