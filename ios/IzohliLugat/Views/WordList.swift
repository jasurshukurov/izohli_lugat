import SwiftUI

/// Expose just the loaded window to UIKit. Accessibility services may request
/// every cell in the data source, even if only a handful are visible.
struct WordList: UIViewRepresentable {
    let snapshot: BrowseResult
    let model: DictionaryModel
    let selectedID: Int64?
    let writing: Bool
    @AppStorage("showPreviews") private var showPreviews = true

    func makeCoordinator() -> Coordinator { Coordinator(model) }

    func makeUIView(context: Context) -> UITableView {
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
        table.dataSource = context.coordinator
        table.delegate = context.coordinator
        return table
    }

    func updateUIView(_ table: UITableView, context: Context) {
        context.coordinator.apply(snapshot, selection: selectedID, writing: writing,
                                  showPreviews: showPreviews, to: table)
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
        private var adjusting = false
        private var first = 0
        private var rows: [WordEntry] = []
        private var homonyms = Set<String>()
        var fetch: Task<Void, Never>?

        init(_ model: DictionaryModel) { self.model = model }

        func apply(_ result: BrowseResult, selection: Int64?, writing: Bool, showPreviews: Bool, to table: UITableView) {
            selectedID = selection
            self.writing = writing
            let resized = self.showPreviews != showPreviews
            self.showPreviews = showPreviews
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
            // Suggestions and saved words can contain several different
            // entries with the same spelling, even in a compact list.
            var seen = Set<String>()
            homonyms.removeAll(keepingCapacity: true)
            for entry in rows where !seen.insert(entry.word).inserted {
                homonyms.insert(entry.word)
            }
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
            if position > first && !table.isTracking && !table.isDecelerating {
                // Self-sizing cells measured during the jump can change the
                // positions of rows above it on the following layout pass.
                Task { @MainActor [weak self, weak table, id = snapshot?.id] in
                    guard let self, self.snapshot?.id == id, let table,
                          !table.isTracking, !table.isDecelerating,
                          self.first + path.row == position, self.rows.indices.contains(path.row) else { return }
                    table.layoutIfNeeded()
                    let offset = table.rectForRow(at: path).minY + max(0, delta)
                    let maximum = max(0, table.contentSize.height - table.bounds.height)
                    table.setContentOffset(CGPoint(x: 0, y: min(offset, maximum)), animated: false)
                }
            }
        }

        func scrollViewDidScroll(_ scrollView: UIScrollView) {
            guard !adjusting, let snapshot, let table = scrollView as? UITableView,
                  let anchor = top(of: table), let last = table.indexPathsForVisibleRows?.last else { return }
            model.remember(position: anchor.position, for: snapshot)
            guard !snapshot.suggested, fetch == nil else { return }

            let size = DictionaryModel.pageSize
            // On an alphabet jump the first loaded row is deliberately at
            // the top. Prepend only when the reader scrolls toward earlier words.
            let towardStart = table.contentOffset.y < 0 || table.panGestureRecognizer.velocity(in: table).y > 0
            let prepend = first > 0 && anchor.position - first < 12 && (first != snapshot.target || towardStart)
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
                    guard !page.entries.isEmpty, let top = self.top(of: table) else { return }
                    if prepend {
                        self.first = start
                        self.rows.insert(contentsOf: page.entries, at: 0)
                        if self.rows.count > 3 * size { self.rows.removeLast(size) }
                    } else {
                        self.rows.append(contentsOf: page.entries)
                        if self.rows.count > 3 * size {
                            self.rows.removeFirst(size)
                            self.first += size
                        }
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
            let entry = rows[path.row]
            cell.configure(entry, query: snapshot?.query ?? "", section: snapshot?.section ?? .dictionary,
                           showPreviews: showPreviews, homonym: homonyms.contains(entry.word), model: model)
            cell.update(active: selectedID == entry.id, writing: writing)
            return cell
        }

        func tableView(_ table: UITableView, didSelectRowAt path: IndexPath) {
            table.deselectRow(at: path, animated: true)
            if rows.indices.contains(path.row) { model.open(id: rows[path.row].id) }
        }

        func tableView(_ table: UITableView, trailingSwipeActionsConfigurationForRowAt path: IndexPath)
            -> UISwipeActionsConfiguration? {
            guard !writing, snapshot?.section == .history, rows.indices.contains(path.row) else { return nil }
            let entry = rows[path.row]
            let remove = UIContextualAction(style: .destructive, title: "O‘chirish") { [weak self] _, _, complete in
                self?.model.removeFromHistory(entry.id)
                complete(true)
            }
            remove.image = UIImage(systemName: "trash")
            return UISwipeActionsConfiguration(actions: [remove])
        }
    }
}

private final class ResultsTable: UITableView {
    var afterLayout: (() -> Void)?

    override func layoutSubviews() {
        super.layoutSubviews()
        guard window != nil, !bounds.isEmpty, let action = afterLayout else { return }
        afterLayout = nil
        action()
    }
}

private final class EntryButton: UIStackView {
    var open: (() -> Void)?

    override func accessibilityActivate() -> Bool {
        guard let open else { return false }
        open()
        return true
    }
}

private final class WordCell: UITableViewCell {
    private let title = UILabel()
    private let preview = UILabel()
    private let bookmark = UIButton(type: .system)
    private let content = EntryButton()
    private var entry: WordEntry?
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

    func configure(_ entry: WordEntry, query: String, section: LibrarySection,
                   showPreviews: Bool, homonym: Bool, model: DictionaryModel) {
        self.entry = entry
        self.model = model
        let word = entry.word
        let text = NSMutableAttributedString(string: word)
        if let match = TextMatches.ranges(in: word, for: query).first {
            text.addAttribute(.backgroundColor, value: Ink.match, range: match)
        }
        title.attributedText = text
        preview.isHidden = !showPreviews && !homonym
        preview.numberOfLines = showPreviews ? 2 : 1
        preview.text = preview.isHidden ? nil : entry.snippet
        let saved = entry.isFavorite
        bookmark.setImage(UIImage(systemName: saved ? "bookmark.fill" : "bookmark"), for: .normal)
        bookmark.tintColor = saved ? Ink.saved : Ink.muted
        bookmark.accessibilityIdentifier = "bookmark.\(word)"
        bookmark.accessibilityValue = homonym ? entry.snippet : nil
        bookmark.accessibilityLabel = saved ? "“\(word)” so‘zini saqlanganlardan olib tashlash" : "“\(word)” so‘zini saqlash"
        content.accessibilityIdentifier = "word.\(word)"
        content.accessibilityLabel = word
        content.accessibilityValue = entry.snippet
        content.open = { [weak model] in model?.open(id: entry.id) }
        content.accessibilityCustomActions = []
        if section == .history {
            content.accessibilityCustomActions = [UIAccessibilityCustomAction(name: "Tarixdan o‘chirish") { [weak model] _ in
                model?.removeFromHistory(entry.id)
                return true
            }]
        }
    }

    func update(active: Bool, writing: Bool) {
        backgroundColor = active ? Ink.tint : Ink.paper
        content.accessibilityTraits = active ? [.button, .selected] : .button
        bookmark.isEnabled = !writing
    }

    @objc private func saveWord() {
        if let entry { model?.toggleFavorite(entry) }
    }
}
