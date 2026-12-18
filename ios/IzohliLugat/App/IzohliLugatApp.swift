import SwiftUI

@main
struct IzohliLugatApp: App {
    private let store: DictionaryStore
    private let defaults: UserDefaults

    init() {
        #if DEBUG
        // UI tests must never clear the user's actual saved words or change preferences.
        if let token = ProcessInfo.processInfo.environment["IZOHLI_TEST_SESSION"], let session = UUID(uuidString: token) {
            let name = "uitest-" + session.uuidString
            let file = FileManager.default.temporaryDirectory.appendingPathComponent(name + ".sqlite")
            store = DictionaryStore(libraryURL: file)
            defaults = UserDefaults(suiteName: name) ?? .standard
            return
        }
        #endif
        store = DictionaryStore()
        defaults = .standard
    }

    var body: some Scene {
        WindowGroup {
            LibraryView(store: store).defaultAppStorage(defaults)
        }
    }
}
