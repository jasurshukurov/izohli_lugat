import SwiftUI

/// Expose just the loaded window to UIKit. Accessibility services may request
/// every cell in the data source, even if only a handful are visible.
struct WordList: UIViewRepresentable {
    let snapshot: BrowseResult
    let model: DictionaryModel
    let selectedID: Int64?
    let writing: Bool
    let onOpen: () -> Void
    @AppStorage("showPreviews") private var showPreviews = true
    @Environment(\.dynamicTypeSize) private var typeSize

    func makeCoordinator() -> Coordinator { Coordinator(model) }

    func makeUIView(context: Context) -> UITableView {
        Self.makeTable(context.coordinator)
    }

    @MainActor
    static func makeTable(_ coordinator: Coordinator) -> UITableView {
        let table = ResultsTable(frame: .zero, style: .plain)
        table.accessibilityIdentifier = "browse.results"
        table.backgroundColor = Ink.paper
        table.separatorColor = Ink.line
        table.separatorInset = UIEdgeInsets(top: 0, left: 20, bottom: 0, right: 20)
        table.keyboardDismissMode = .onDrag
        table.contentInsetAdjustmentBehavior = .never
        table.rowHeight = UITableView.automaticDimension
        table.estimatedRowHeight = 98
        table.sectionHeaderTopPadding = 0
        table.register(WordCell.self, forCellReuseIdentifier: "word")
        table.dataSource = coordinator
        table.delegate = coordinator
        return table
    }

    func updateUIView(_ table: UITableView, context: Context) {
        table.accessibilityElementsHidden = !context.environment.isEnabled
        table.isUserInteractionEnabled = context.environment.isEnabled
        context.coordinator.onOpen = onOpen
        context.coordinator.apply(snapshot, selection: selectedID, writing: writing,
                                  showPreviews: showPreviews,
                                  previewLines: showPreviews || typeSize.isAccessibilitySize ? 2 : 1, to: table)
    }

    static func dismantleUIView(_ table: UITableView, coordinator: Coordinator) {
        coordinator.fetch?.cancel()
    }

    @MainActor
    final class Coordinator: NSObject, UITableViewDataSource, UITableViewDelegate {
        private let model: DictionaryModel
        private var snapshot: BrowseResult?
        private var selectedID: Int64?
        private var writing = false
        private var showPreviews = true
        private var previewLines = 2
        private var adjusting = false
        private var first = 0
        private var rows: [WordEntry] = []
        var fetch: Task<Void, Never>?
        var onOpen: (() -> Void)?

        init(_ model: DictionaryModel) { self.model = model }

        func apply(_ result: BrowseResult, selection: Int64?, writing: Bool, showPreviews: Bool,
                   previewLines: Int, to table: UITableView) {
            selectedID = selection
            self.writing = writing
            let resized = self.showPreviews != showPreviews || self.previewLines != previewLines
            self.showPreviews = showPreviews
            self.previewLines = previewLines
            if resized { table.estimatedRowHeight = showPreviews ? 98 : 52 }
            guard snapshot?.id != result.id else {
                if resized {
                    // Changing the number of visible lines should keep the same word at the top.
                    restore(table, position: top(of: table)?.position ?? result.target, delta: 0)
                    return
                }
                for case let cell as WordCell in table.visibleCells {
                    cell.update(active: selectedID == cell.entryID, writing: writing)
                }
                return
            }
            let anchor = top(of: table)
            let keep = snapshot?.section == result.section && snapshot?.query == result.query &&
                anchor?.position == result.target
            fetch?.cancel()
            fetch = nil
            snapshot = result
            first = result.start
            rows = result.suggested ? result.page.suggestions : result.page.entries
            restore(table, position: result.target, delta: keep ? anchor?.delta ?? 0 : 0)
        }

        private func top(of table: UITableView) -> (position: Int, delta: CGFloat)? {
            guard let path = table.indexPathsForVisibleRows?.first else { return nil }
            return (first + path.row, table.contentOffset.y - table.rectForRow(at: path).minY)
        }

        private func restore(_ table: UITableView, position: Int, delta: CGFloat) {
            adjusting = true
            (table as? ResultsTable)?.releaseAnchor()
            table.reloadData()
            // The first layout establishes the real width and self-sizing
            // row heights. Scrolling to an estimated frame clips the headword.
            if let table = table as? ResultsTable, table.window == nil || table.bounds.isEmpty {
                table.afterLayout = { [weak self, weak table, id = snapshot?.id] in
                    guard let self, let table, self.snapshot?.id == id else { return }
                    self.align(table, position: position, delta: delta)
                }
                table.setNeedsLayout()
            } else {
                align(table, position: position, delta: delta)
            }
        }

        private func align(_ table: UITableView, position: Int, delta: CGFloat) {
            defer { adjusting = false }
            guard rows.indices.contains(position - first) else { return }
            let path = IndexPath(row: position - first, section: 0)
            table.layoutIfNeeded()
            table.scrollToRow(at: path, at: .top, animated: false)
            table.layoutIfNeeded()
            let bottom = max(0, table.contentSize.height - table.bounds.height)
            let offset = min(bottom, table.rectForRow(at: path).minY + max(0, delta))
            table.setContentOffset(CGPoint(x: 0, y: offset), animated: false)
            // VoiceOver and keyboard focus cannot pull past the first row.
            // Settle the exact jump before adding the preceding words above it.
            if position == first && first > 0 {
                requestPage(near: position, in: table)
            }
            if position > first {
                (table as? ResultsTable)?.preserve(path, delta: max(0, delta))
            }
        }

        // Scrolling can reverse during a fetch. Discard a late page
        // if adding it would evict any of the currently visible rows.
        static func trimCount(rows: Int, added: Int, prepend: Bool, firstVisible: Int, lastVisible: Int) -> Int? {
            let overflow = max(0, rows + added - 3 * DictionaryModel.pageSize)
            let available = prepend ? rows - 1 - lastVisible : firstVisible
            return overflow <= available ? overflow : nil
        }

        func scrollViewDidScroll(_ scrollView: UIScrollView) {
            guard !adjusting, let snapshot, let table = scrollView as? UITableView,
                  let anchor = top(of: table) else { return }
            model.remember(position: anchor.position, for: snapshot)
            requestPage(near: anchor.position, in: table)
        }

        private func requestPage(near position: Int, in table: UITableView) {
            guard let snapshot, !snapshot.suggested, fetch == nil,
                  let last = table.indexPathsForVisibleRows?.last else { return }
            let size = DictionaryModel.pageSize
            let prepend = first > 0 && position - first < 12
            let append = first + rows.count < snapshot.page.total && last.row >= rows.count - 12
            guard prepend || append else { return }
            let start = prepend ? max(0, first - size) : first + rows.count
            let limit = prepend ? first - start : size
            fetch = Task { [weak self, weak table, store = model.store] in
                do {
                    let page = try await store.page(in: snapshot.section, query: snapshot.query, offset: start, limit: limit)
                    try Task.checkCancellation()
                    guard let self, let table, self.snapshot?.id == snapshot.id else { return }
                    defer { self.fetch = nil }
                    guard self.model.result?.id == snapshot.id else { return }
                    guard page.total == snapshot.page.total, page.entries.count == min(limit, page.total - start) else {
                        self.model.reload(keepVisible: true)
                        return
                    }
                    guard let top = self.top(of: table), let last = table.indexPathsForVisibleRows?.last,
                          let trim = Self.trimCount(rows: self.rows.count, added: page.entries.count, prepend: prepend,
                                                    firstVisible: top.position - self.first, lastVisible: last.row) else {
                        return
                    }
                    if prepend {
                        self.first = start
                        self.rows.removeLast(trim)
                        self.rows.insert(contentsOf: page.entries, at: 0)
                        if trim == 0, table.window != nil, !table.bounds.isEmpty {
                            // Keep the visible cells and their accessibility focus.
                            // Re-anchor to the live row, including a partial scroll
                            // that occurred while this page was loading.
                            self.adjusting = true
                            (table as? ResultsTable)?.releaseAnchor()
                            UIView.performWithoutAnimation {
                                let paths = page.entries.indices.map { IndexPath(row: $0, section: 0) }
                                table.insertRows(at: paths, with: .none)
                                self.align(table, position: top.position, delta: top.delta)
                            }
                            return
                        }
                    } else {
                        self.first += trim
                        self.rows.removeFirst(trim)
                        self.rows.append(contentsOf: page.entries)
                    }
                    self.restore(table, position: top.position, delta: top.delta)
                } catch {
                    if !Task.isCancelled { self?.model.pageFailed(snapshot) }
                }
            }
        }

        func tableView(_ table: UITableView, numberOfRowsInSection section: Int) -> Int { rows.count }

        func tableView(_ table: UITableView, cellForRowAt path: IndexPath) -> UITableViewCell {
            let cell = table.dequeueReusableCell(withIdentifier: "word", for: path) as! WordCell
            guard let snapshot else { return cell }
            let entry = rows[path.row]
            cell.configure(entry, snapshot: snapshot, showPreviews: showPreviews,
                           previewLines: previewLines, model: model) { [weak self] in self?.onOpen?() }
            cell.update(active: selectedID == entry.id, writing: writing)
            return cell
        }

        func tableView(_ table: UITableView, willDisplay cell: UITableViewCell, forRowAt path: IndexPath) {
            // UIKit may configure a prefetched row before a split-view selection changes.
            guard let cell = cell as? WordCell else { return }
            cell.update(active: selectedID == cell.entryID, writing: writing)
        }

        func tableView(_ table: UITableView, didSelectRowAt path: IndexPath) {
            table.deselectRow(at: path, animated: true)
            guard model.result?.id == snapshot?.id, rows.indices.contains(path.row) else { return }
            let id = rows[path.row].id
            // A reselected article can keep the same identity, including when
            // reached through a spelling suggestion. End search on activation.
            onOpen?()
            model.open(id: id)
        }

        func tableView(_ table: UITableView, trailingSwipeActionsConfigurationForRowAt path: IndexPath)
            -> UISwipeActionsConfiguration? {
            guard !writing, let snapshot, snapshot.section == .history, model.canEditList(snapshot.id),
                  rows.indices.contains(path.row) else { return nil }
            let remove = historyAction(for: rows[path.row].id, resultID: snapshot.id)
            return UISwipeActionsConfiguration(actions: [remove])
        }

        func historyAction(for entryID: Int64, resultID: UUID) -> UIContextualAction {
            let remove = UIContextualAction(style: .destructive, title: "O‘chirish") { [weak model] _, _, complete in
                guard let model, model.canEditList(resultID) else {
                    complete(false)
                    return
                }
                model.removeFromHistory(entryID, completion: complete)
            }
            remove.image = UIImage(systemName: "trash")
            return remove
        }
    }
}

private final class ResultsTable: UITableView {
    var afterLayout: (() -> Void)?

    // UIKit can replace estimates for a whole page when an accessibility
    // client asks about offscreen cells. Preserve the headword at the top
    // only while the table is still at the offset we set ourselves.
    private var anchor: (path: IndexPath, delta: CGFloat, offset: CGFloat)?

    func preserve(_ path: IndexPath, delta: CGFloat) {
        anchor = (path, delta, contentOffset.y)
    }

    func releaseAnchor() {
        anchor = nil
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        if let saved = anchor {
            if isTracking || isDecelerating || abs(contentOffset.y - saved.offset) > 0.5 ||
                saved.path.row >= numberOfRows(inSection: 0) {
                releaseAnchor()
            } else {
                let bottom = max(0, contentSize.height - bounds.height)
                let offset = min(bottom, rectForRow(at: saved.path).minY + saved.delta)
                if abs(offset - saved.offset) > 0.5 {
                    anchor?.offset = offset
                    setContentOffset(CGPoint(x: 0, y: offset), animated: false)
                }
            }
        }
        guard window != nil, !bounds.isEmpty, let action = afterLayout else { return }
        afterLayout = nil
        action()
    }
}

private final class EntryButton: UIStackView {
    var open: (() -> Bool)?

    override func accessibilityActivate() -> Bool {
        open?() ?? false
    }
}

final class WordCell: UITableViewCell {
    private let title = UILabel()
    private let preview = UILabel()
    private let bookmark = UIButton(type: .system)
    private let content = EntryButton()
    private var entry: WordEntry?
    private var resultID: UUID?
    private weak var model: DictionaryModel?
    var entryID: Int64? { entry?.id }

    override init(style: UITableViewCell.CellStyle, reuseIdentifier: String?) {
        super.init(style: style, reuseIdentifier: reuseIdentifier)
        backgroundColor = Ink.paper
        selectedBackgroundView = UIView()
        selectedBackgroundView?.backgroundColor = Ink.tint
        title.textColor = Ink.heading
        title.font = Ink.serif(size: 21, style: .title3)
        title.adjustsFontForContentSizeCategory = true
        title.numberOfLines = 0
        preview.textColor = Ink.secondary
        preview.font = .preferredFont(forTextStyle: .subheadline)
        preview.adjustsFontForContentSizeCategory = true
        bookmark.setPreferredSymbolConfiguration(.init(pointSize: 19, weight: .regular), forImageIn: .normal)
        bookmark.addTarget(self, action: #selector(saveWord), for: .touchUpInside)

        content.axis = .vertical
        content.spacing = 4
        content.addArrangedSubview(title)
        content.addArrangedSubview(preview)
        content.isAccessibilityElement = true
        content.accessibilityTraits = .button
        contentView.addSubview(content)
        contentView.addSubview(bookmark)
        content.translatesAutoresizingMaskIntoConstraints = false
        bookmark.translatesAutoresizingMaskIntoConstraints = false
        NSLayoutConstraint.activate([
            content.topAnchor.constraint(equalTo: contentView.topAnchor, constant: 13),
            content.bottomAnchor.constraint(equalTo: contentView.bottomAnchor, constant: -14),
            content.leadingAnchor.constraint(equalTo: contentView.leadingAnchor, constant: 20),
            content.trailingAnchor.constraint(equalTo: bookmark.leadingAnchor, constant: -8),
            bookmark.widthAnchor.constraint(equalToConstant: 44),
            bookmark.heightAnchor.constraint(equalToConstant: 48),
            bookmark.centerYAnchor.constraint(equalTo: contentView.centerYAnchor),
            bookmark.trailingAnchor.constraint(equalTo: contentView.trailingAnchor, constant: -9)
        ])
    }

    required init?(coder: NSCoder) { nil }

    func configure(_ entry: WordEntry, snapshot: BrowseResult, showPreviews: Bool,
                   previewLines: Int, model: DictionaryModel, onOpen: (() -> Void)? = nil) {
        self.entry = entry
        self.model = model
        let word = entry.word
        let text = NSMutableAttributedString(string: word)
        for match in TextMatches.ranges(in: word, for: SearchKey.lookup(snapshot.query)) {
            text.addAttribute(.backgroundColor, value: Ink.match, range: match)
        }
        title.attributedText = text
        preview.isHidden = !showPreviews && !entry.hasHomonyms
        preview.numberOfLines = previewLines
        preview.text = preview.isHidden ? nil : entry.snippet
        let saved = entry.isFavorite
        bookmark.setImage(UIImage(systemName: saved ? "bookmark.fill" : "bookmark"), for: .normal)
        bookmark.tintColor = saved ? Ink.saved : Ink.muted
        bookmark.accessibilityIdentifier = "bookmark.\(word)"
        content.accessibilityIdentifier = "word.\(word)"
        content.accessibilityLabel = word
        content.accessibilityValue = entry.snippet
        // VoiceOver can retain a cell briefly after its query has changed.
        // Apply the same snapshot check as a direct tap on the row.
        let resultID = snapshot.id
        self.resultID = resultID
        content.open = { [weak model] in
            guard let model, model.result?.id == resultID else { return false }
            onOpen?()
            model.open(id: entry.id)
            return true
        }
        content.accessibilityCustomActions = []
        if snapshot.section == .history {
            content.accessibilityCustomActions = [UIAccessibilityCustomAction(name: "Tarixdan o‘chirish") { [weak model] _ in
                guard let model, model.canEditList(resultID) else { return false }
                model.removeFromHistory(entry.id)
                return true
            }]
        }
    }

    func update(active: Bool, writing: Bool) {
        backgroundColor = active ? Ink.tint : Ink.paper
        content.accessibilityTraits = active ? [.button, .selected] : .button
        guard let entry, let resultID else { return }
        let unavailable = model?.libraryUnavailable ?? true
        let accessibility = BookmarkAccessibility(entry, inList: true, unavailable: unavailable)
        bookmark.accessibilityLabel = accessibility.label
        bookmark.accessibilityValue = accessibility.value
        bookmark.isEnabled = !writing && model?.canEditList(resultID) == true
    }

    @objc private func saveWord() {
        guard let model, let entry, let resultID, model.canEditList(resultID) else { return }
        model.toggleFavorite(entry)
    }
}
