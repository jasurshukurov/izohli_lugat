import Combine
import Foundation

enum LookupText {
    // A single extended grapheme can contain thousands of UTF-16 units.
    // Keep both search fields bounded without splitting a character.
    static let limit = 128

    static func limited(_ text: String) -> String {
        // Look one scalar beyond the cap to detect a continuing cluster.
        // Segment just that prefix, even for very large pasted strings.
        let units = text.utf16.prefix(limit + 2)
        guard units.count > limit else { return text }
        let prefix = String(decoding: units, as: UTF16.self)
        var length = 0
        return String(prefix.prefix { character in
            length += character.utf16.count
            return length <= limit
        })
    }

    /// Keep word-final marks (yog‘, qat’) and affixes (-oq, avto-) when
    /// stripping the surrounding punctuation from a selected passage.
    static func selection(_ text: String) -> String {
        guard text.utf16.count <= limit else { return "" }
        let visible = String(text.unicodeScalars.filter { !SearchKey.isInvisible($0) })
            .precomposedStringWithCanonicalMapping
        let words = visible.split { $0.isWhitespace || $0.unicodeScalars.first?.properties.generalCategory == .control }
        let characters = Array(words.joined(separator: " "))
        func apostrophe(_ c: Character) -> Bool {
            c.unicodeScalars.count == 1 && c.unicodeScalars.allSatisfy(SearchKey.isApostrophe)
        }
        func content(_ c: Character) -> Bool {
            c.isNumber || (c.isLetter && !apostrophe(c))
        }
        guard var first = characters.firstIndex(where: content),
              var last = characters.lastIndex(where: content) else { return "" }
        let hyphens = "-‐‑"
        if first > 0 && hyphens.contains(characters[first - 1]) { first -= 1 }
        let quoted = first > 0 && apostrophe(characters[first - 1])
        if last + 1 < characters.count {
            let next = characters[last + 1]
            let doubleMark = last + 2 < characters.count && apostrophe(characters[last + 2])
            if hyphens.contains(next) || apostrophe(next) && (!quoted || doubleMark) { last += 1 }
        }
        return String(characters[first...last])
    }
}

private extension WordPage {
    // Suggestions occupy the whole visible list when the SQL match count is zero.
    var displayedCount: Int { total == 0 ? suggestions.count : total }

    func clampedPosition(_ position: Int) -> Int {
        min(max(0, position), max(0, displayedCount - 1))
    }
}

/// A request and its first visible page. Every subsequent page uses the same filters.
struct BrowseResult {
    let id = UUID()
    let section: LibrarySection
    let query: String
    let target: Int
    let start: Int
    let page: WordPage
    var suggested: Bool { page.total == 0 && !page.suggestions.isEmpty }
    var count: Int { page.displayedCount }
}

enum LibraryNotice: Identifiable {
    case writeFailed, entryFailed, libraryUnavailable, letterUnavailable, severalMeanings
    var id: Self { self }

    var title: String {
        switch self {
        case .writeFailed: return "O‘zgarishlarni saqlab bo‘lmadi"
        case .entryFailed: return "Izohni ochib bo‘lmadi"
        case .libraryUnavailable: return "Saqlangan so‘zlar va tarixni ochib bo‘lmadi"
        case .letterUnavailable: return "Bu harf bilan boshlanadigan so‘z topilmadi"
        case .severalMeanings: return "Bir nechta izoh topildi. Keraklisini tanlang."
        }
    }
}

@MainActor
final class DictionaryModel: ObservableObject {
    static let pageSize = 64
    let store: DictionaryStore
    @Published private(set) var section = LibrarySection.dictionary
    @Published private(set) var query = ""
    @Published private(set) var result: BrowseResult?
    @Published private(set) var loadFailed = false
    @Published private(set) var libraryUnavailable = false
    @Published private(set) var selection: WordEntry?
    @Published private(set) var writing = false
    @Published var notice: LibraryNotice?

    private var savedQueries: [LibrarySection: String] = [:]
    private var anchors: [LibrarySection: Int] = [:]
    private var searchTask: Task<Void, Never>?
    private var readerTask: Task<Void, Never>?
    private var submitAfterLoad = false
    private var pendingLetter: String?

    // Each iPad window has its own query, reading position and selection, but
    // all windows using the same store must see changes to saved words and history.
    private enum Change {
        case history
        case favorite(Int64?, Bool)
        case libraryRestored
    }
    private static let changes = PassthroughSubject<(DictionaryStore, Change), Never>()
    private var subscription: AnyCancellable?

    init(store: DictionaryStore) {
        self.store = store
        subscription = Self.changes.sink { [weak self] changedStore, change in
            guard let self, self.store === changedStore else { return }
            switch change {
            case .history:
                guard self.section == .history else { return }
            case let .favorite(id, saved):
                if id == nil || self.selection?.id == id { self.selection?.isFavorite = saved }
            case .libraryRestored:
                if self.libraryUnavailable || self.searchTask != nil { self.reload(keepVisible: true) }
                return
            }
            // Invalidate even the first page if a write overtook its fetch.
            if self.result != nil || self.searchTask != nil { self.reload(keepVisible: true) }
        }
    }

    func setQuery(_ text: String) {
        let limited = LookupText.limited(text)
        guard query != limited else { return }
        cancelOpen()
        pendingLetter = nil
        query = limited
        anchors[section] = 0
        reload(debounce: true)
    }

    func selectSection(_ next: LibrarySection, search: String? = nil) {
        savedQueries[section] = query
        pendingLetter = nil
        if section == next || search != nil { anchors[next] = 0 }
        section = next
        query = search.map(LookupText.limited) ?? savedQueries[next] ?? ""
        closeReader()
        reload()
    }

    func remember(position: Int, for snapshot: BrowseResult) {
        guard snapshot.id == result?.id else { return }
        anchors[snapshot.section] = max(0, position)
    }

    func jump(to letter: String, keepReader: Bool = false) {
        if keepReader { cancelOpen() }
        else { closeReader() }
        query = ""
        // Retry the same destination until it loads or the user navigates away.
        pendingLetter = letter
        reload()
    }

    func reload(debounce: Bool = false, keepVisible: Bool = false) {
        searchTask?.cancel()
        if !keepVisible {
            submitAfterLoad = false
            result = nil
        }
        loadFailed = false
        let anchor = anchors[section] ?? 0
        searchTask = Task { [weak self, section, query, store, letter = pendingLetter] in
            do {
                if debounce && !query.isEmpty { try await Task.sleep(nanoseconds: 90_000_000) }
                var target = anchor
                if let letter {
                    if let position = try await store.firstOffset(for: letter) {
                        target = position
                    } else if !Task.isCancelled {
                        self?.notice = .letterUnavailable
                        target = 0
                    }
                }
                let size = Self.pageSize
                // Start at the requested word so there are no estimated heights
                // above an alphabet jump. The list loads earlier rows on demand.
                var start = target
                var page = try await store.page(in: section, query: query, offset: start, limit: size)
                // Lists may shrink between visits. Fill a short tail with
                // preceding words so even the final row remains scrollable.
                if start > 0 && page.entries.count < size {
                    start = max(0, page.total - size)
                    page = try await store.page(in: section, query: query, offset: start, limit: size)
                }
                try Task.checkCancellation()
                guard let self else { return }
                if self.libraryUnavailable && !page.libraryUnavailable, let id = self.selection?.id {
                    let saved = try await store.entry(id: id)?.isFavorite ?? false
                    try Task.checkCancellation()
                    if self.selection?.id == id { self.selection?.isFavorite = saved }
                }
                // A background refresh leaves the old rows scrollable. Honor a
                // newer position unless a letter jump or Return takes priority.
                if keepVisible, letter == nil, !self.submitAfterLoad,
                   let latest = self.anchors[section], latest != anchor {
                    target = page.clampedPosition(latest)
                    let end = start + page.entries.count
                    // Leave enough rows below the anchor to fill a tall iPad.
                    if target < start || (end < page.total && end - target < size / 2) {
                        self.reload(keepVisible: true)
                        return
                    }
                }
                if page.libraryUnavailable && !self.libraryUnavailable { self.notice = .libraryUnavailable }
                if !page.libraryUnavailable && self.notice == .libraryUnavailable { self.notice = nil }
                self.libraryUnavailable = page.libraryUnavailable
                self.searchTask = nil
                self.pendingLetter = nil
                target = page.clampedPosition(target)
                self.anchors[section] = target
                self.result = BrowseResult(section: section, query: query, target: target, start: start, page: page)
            } catch is CancellationError {
                return
            } catch {
                guard !Task.isCancelled else { return }
                self?.searchTask = nil
                self?.result = nil
                self?.loadFailed = true
            }
        }
    }

    func pageFailed(_ snapshot: BrowseResult) {
        // A late error from the old window must not hide a replacement in flight.
        guard snapshot.id == result?.id, searchTask == nil else { return }
        result = nil
        loadFailed = true
    }

    /// A Return key press never chooses a random homonym or a spelling suggestion.
    func submit() {
        guard !SearchKey.normalize(query).isEmpty, !loadFailed else { return }
        if searchTask == nil, let result, result.start == 0,
           result.page.submission != .chooseMeaning || (anchors[section] ?? 0) == 0 {
            // Keeping the list or asking the reader to choose a meaning
            // also supersedes a tap that has not opened its definition yet.
            if let id = submittedID() { open(id: id) }
            else { cancelOpen() }
            return
        }
        // Skip the typing delay and show any homonyms at the top. Reserve
        // Return's place in history now, before another window can clear it.
        anchors[section] = 0
        reload()
        open(id: nil, afterSearch: true)
    }

    private func submittedID() -> Int64? {
        // An inferred root is a suggestion even when it has just one meaning.
        guard let result, !result.suggested else { return nil }
        switch result.page.submission {
        case .keepResults: return nil
        case .chooseMeaning:
            notice = .severalMeanings
            return nil
        case .open(let id): return id
        }
    }

    func open(id: Int64? = nil) {
        open(id: id, afterSearch: false)
    }

    private func open(id: Int64?, afterSearch: Bool) {
        cancelOpen()
        submitAfterLoad = afterSearch
        readerTask = store.libraryOrder.enqueue { [weak self, store, query] in
            do {
                try Task.checkCancellation()
                var id = id
                if afterSearch {
                    // Another window can replace the search during a refresh.
                    while let pending = self?.searchTask {
                        await pending.value
                        try Task.checkCancellation()
                    }
                    guard self?.submitAfterLoad == true else { return }
                    self?.submitAfterLoad = false
                    guard let match = self?.submittedID() else { return }
                    id = match
                }
                let entry: WordEntry?
                if let id { entry = try await store.entry(id: id, query: query) }
                else { entry = try await store.randomEntry() }
                try Task.checkCancellation()
                guard let self else { return }
                guard let entry else {
                    self.notice = .entryFailed
                    return
                }
                // Only a displayed definition is a visit. A failed history
                // write must never prevent someone reading the word.
                self.selection = entry
                do {
                    // A retry may already have restored the database while
                    // this window is still refreshing its unavailable state.
                    try await store.recordVisit(entry.id)
                    self.anchors[.history] = 0
                    Self.changes.send((store, .history))
                } catch SQLite.Failure.libraryUnavailable {
                    guard !self.libraryUnavailable, !Task.isCancelled else { return }
                    self.libraryUnavailable = true
                    self.notice = .libraryUnavailable
                } catch {
                    if !Task.isCancelled { self.notice = .writeFailed }
                }
            } catch {
                if !Task.isCancelled { self?.notice = .entryFailed }
            }
        }
    }

    private func cancelOpen() {
        submitAfterLoad = false
        readerTask?.cancel()
    }

    func closeReader() {
        cancelOpen()
        selection = nil
    }

    func retryLibrary(automatically: Bool = false) {
        store.libraryOrder.enqueue { [self] in
            do {
                try await store.retryLibrary()
                Self.changes.send((store, .libraryRestored))
            } catch {
                // Foreground retries should not repeat an alert the reader dismissed.
                if !automatically { notice = .libraryUnavailable }
            }
        }
    }

    /// Retained cells and swipe actions must not edit an old result, including
    /// the short interval while a committed change is refreshing the visible list.
    func canEditList(_ resultID: UUID) -> Bool {
        result?.id == resultID && searchTask == nil && !writing && !libraryUnavailable
    }

    func toggleFavorite(_ entry: WordEntry) {
        let next = !entry.isFavorite
        write(.favorite(entry.id, next)) { [store] in
            try await store.setFavorite(next, for: entry.id)
        }
    }

    func removeFromHistory(_ id: Int64, completion: (@MainActor (Bool) -> Void)? = nil) {
        write(.history, completion: completion) { [store] in try await store.removeFromHistory(id) }
    }

    func clear(_ section: LibrarySection) {
        write(section == .favorites ? .favorite(nil, false) : .history) { [store] in
            try await store.clear(section)
            self.anchors[section] = 0
        }
    }

    private func write(_ change: Change, completion: (@MainActor (Bool) -> Void)? = nil,
                       _ operation: @escaping @MainActor () async throws -> Void) {
        guard !writing else {
            completion?(false)
            return
        }
        writing = true
        store.libraryOrder.enqueue { [self] in
            var committed = false
            defer {
                writing = false
                completion?(committed)
            }
            do {
                try await operation()
                committed = true
                Self.changes.send((store, change))
            } catch {
                notice = .writeFailed
            }
        }
    }
}
