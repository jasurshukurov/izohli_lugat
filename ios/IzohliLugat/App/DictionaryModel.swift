import Combine
import Foundation

/// A request and its first visible page. Every subsequent page uses the same filters.
struct BrowseResult {
    let id = UUID()
    let section: LibrarySection
    let query: String
    let target: Int
    let start: Int
    let page: WordPage
    var suggested: Bool { page.total == 0 && !page.suggestions.isEmpty }
    var count: Int { suggested ? page.suggestions.count : page.total }
}

enum LibraryNotice: Identifiable {
    case writeFailed, entryFailed, letterUnavailable, severalMeanings
    var id: Self { self }

    var title: String {
        switch self {
        case .writeFailed: return "O‘zgarishlarni saqlab bo‘lmadi"
        case .entryFailed: return "Izohni ochib bo‘lmadi"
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
    @Published private(set) var selection: WordEntry?
    @Published private(set) var writing = false
    @Published var notice: LibraryNotice?

    private var savedQueries: [LibrarySection: String] = [:]
    private var anchors: [LibrarySection: Int] = [:]
    private var searchTask: Task<Void, Never>?
    private var readerTask: Task<Void, Never>?
    private var submitAfterLoad = false

    // Each iPad window has its own query, reading position and selection, but
    // all windows using the same store must see changes to saved words and history.
    private enum Change {
        case history
        case favorite(Int64?, Bool)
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
            }
            // Keep a pending letter jump or debounced search in progress.
            if self.result != nil { self.reload(keepVisible: true) }
        }
    }

    func setQuery(_ text: String) {
        let limited = String(text.prefix(128))
        guard query != limited else { return }
        query = limited
        anchors[section] = 0
        reload(debounce: true)
    }

    func selectSection(_ next: LibrarySection, search: String? = nil) {
        savedQueries[section] = query
        if section == next || search != nil { anchors[next] = 0 }
        section = next
        query = search.map { String($0.prefix(128)) } ?? savedQueries[next] ?? ""
        closeReader()
        reload()
    }

    func remember(position: Int, for snapshot: BrowseResult) {
        guard snapshot.id == result?.id else { return }
        anchors[snapshot.section] = max(0, position)
    }

    func jump(to letter: String) {
        query = ""
        reload(letter: letter)
    }

    func reload(debounce: Bool = false, letter: String? = nil, keepVisible: Bool = false) {
        searchTask?.cancel()
        submitAfterLoad = false
        if !keepVisible { result = nil }
        loadFailed = false
        let anchor = anchors[section] ?? 0
        searchTask = Task { [weak self, section, query, store] in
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
                target = min(target, max(0, page.total - 1))
                self.anchors[section] = target
                self.result = BrowseResult(section: section, query: query, target: target, start: start, page: page)
                if self.submitAfterLoad { self.submit() }
            } catch is CancellationError {
                return
            } catch {
                guard !Task.isCancelled else { return }
                self?.result = nil
                self?.loadFailed = true
            }
        }
    }

    func pageFailed(_ snapshot: BrowseResult) {
        guard snapshot.id == result?.id else { return }
        result = nil
        loadFailed = true
    }

    /// A Return key press never chooses a random homonym or a spelling suggestion.
    func submit() {
        let key = SearchKey.normalize(query)
        guard !key.isEmpty else { return }
        guard let result else {
            submitAfterLoad = !loadFailed
            return
        }
        // An inferred root is a suggestion even when it has just one meaning.
        guard !result.suggested else { return }
        if result.start != 0 {
            anchors[section] = 0
            reload()
            submitAfterLoad = true
            return
        }
        guard let first = result.page.entries.first else { return }
        let exact = result.page.entries.prefix { SearchKey.normalize($0.word) == key }
        if exact.count > 1 { notice = .severalMeanings }
        else if exact.count == 1 || result.page.total == 1 { open(id: first.id) }
    }

    func open(id: Int64? = nil) {
        readerTask?.cancel()
        readerTask = Task { [weak self, store] in
            do {
                let target: Int64?
                if let id { target = id }
                else { target = try await store.randomEntry()?.id }
                try Task.checkCancellation()
                guard let target, let entry = try await store.entry(id: target, recordVisit: true) else {
                    if !Task.isCancelled { self?.notice = .entryFailed }
                    return
                }
                try Task.checkCancellation()
                self?.selection = entry
                self?.anchors[.history] = 0
                Self.changes.send((store, .history))
            } catch {
                if !Task.isCancelled { self?.notice = .entryFailed }
            }
        }
    }

    func closeReader() {
        readerTask?.cancel()
        selection = nil
    }

    func toggleFavorite(_ entry: WordEntry) {
        let next = !entry.isFavorite
        write(.favorite(entry.id, next)) { [store] in
            try await store.setFavorite(next, for: entry.id)
        }
    }

    func removeFromHistory(_ id: Int64) {
        write(.history) { [store] in try await store.removeFromHistory(id) }
    }

    func clear(_ section: LibrarySection) {
        write(section == .favorites ? .favorite(nil, false) : .history) { [store] in
            try await store.clear(section)
            self.anchors[section] = 0
        }
    }

    private func write(_ change: Change, _ operation: @escaping @MainActor () async throws -> Void) {
        guard !writing else { return }
        writing = true
        Task {
            defer { writing = false }
            do {
                try await operation()
                Self.changes.send((store, change))
            } catch {
                notice = .writeFailed
            }
        }
    }
}
