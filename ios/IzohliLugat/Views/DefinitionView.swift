import SwiftUI

/// TextKit keeps long examples selectable and lets Find reveal the exact hit,
/// including when several matches occur in one very long paragraph.
struct DefinitionView: UIViewRepresentable {
    struct Jump {
        let id = UUID()
        let location: Int
    }

    let entry: WordEntry
    let definition: DefinitionText
    let size: Int
    let ranges: [NSRange]
    let match: Int
    let findCommand: Int
    let jump: Jump?
    @Binding var selectedText: String
    @Environment(\.colorScheme) private var scheme
    @Environment(\.dynamicTypeSize) private var dynamicType

    func makeCoordinator() -> Coordinator { Coordinator($selectedText) }

    func makeUIView(context: Context) -> ReadingTextView {
        // TextKit 2 can leave a blank viewport after a distant jump in large
        // type, even after ensuring layout. Use the same contiguous layout as
        // iOS 15 for this bounded, read-only article.
        let text = ReadingTextView.articleView()
        text.delegate = context.coordinator
        text.isEditable = false
        text.isSelectable = true
        text.backgroundColor = Ink.paper
        text.tintColor = Ink.accent
        text.textContainerInset = UIEdgeInsets(top: 26, left: 20, bottom: 44, right: 20)
        text.textContainer.lineFragmentPadding = 0
        text.keyboardDismissMode = .onDrag
        text.accessibilityIdentifier = "reader.content"
        return text
    }

    func updateUIView(_ text: ReadingTextView, context: Context) {
        let state = context.coordinator
        defer {
            if let jump, state.jump != jump.id {
                state.jump = jump.id
                text.jump(to: jump.location == 0 ? 0 : jump.location + state.bodyStart)
            }
        }
        let style = Style(id: entry.id, size: size, scheme: scheme, dynamicType: dynamicType)
        let restyle = style != state.style
        let changedHits = state.hits != ranges
        let refresh = restyle || changedHits
        let previous = state.active
        let requested = state.findCommand != findCommand
        state.findCommand = findCommand
        guard refresh || previous != match || requested else { return }
        state.updating = true
        defer { state.updating = false }
        let newWord = state.style?.id != entry.id
        let selected = text.selectedRange
        if changedHits, !restyle, let original = state.original {
            text.textStorage.setAttributedString(original)
        }
        if restyle {
            let heading = NSMutableParagraphStyle()
            heading.paragraphSpacing = 10
            let title = NSMutableAttributedString(string: entry.word + "\n", attributes: [
                .font: Ink.serif(size: 35, style: .largeTitle),
                .foregroundColor: Ink.heading, .paragraphStyle: heading
            ])
            title.append(NSAttributedString(attachment: divider(in: text.traitCollection)))
            title.append(NSAttributedString(string: "\n", attributes: [.paragraphStyle: heading]))
            state.bodyStart = title.length
            let bodyStyle = NSMutableParagraphStyle()
            bodyStyle.lineSpacing = 5
            bodyStyle.paragraphSpacing = 1
            let pointSize = CGFloat(ReadingSize.bounded(size))
            let body = NSMutableAttributedString(string: definition.text, attributes: [
                .font: Ink.serif(size: pointSize, style: .body, weight: .regular),
                .foregroundColor: Ink.text, .paragraphStyle: bodyStyle
            ])
            if let origin = definition.origin {
                let originStyle = NSMutableParagraphStyle()
                originStyle.lineSpacing = 3
                originStyle.paragraphSpacing = 12
                let font = UIFontMetrics(forTextStyle: .subheadline).scaledFont(for: .systemFont(ofSize: pointSize * 0.9))
                body.addAttributes([.font: font, .foregroundColor: Ink.secondary,
                                    .paragraphStyle: originStyle], range: origin)
            }
            for sense in definition.senses {
                body.addAttributes([.foregroundColor: Ink.accent,
                                    .font: Ink.serif(size: pointSize, style: .body)], range: sense.range)
            }
            title.append(body)
            let phrase = newWord ? entry.phraseStart.flatMap(definition.phraseLocation(startingAt:)) : nil
            text.replaceArticle(title, newWord: newWord, phrase: phrase.map { state.bodyStart + $0 })
            state.original = title
            state.style = style
        }
        state.hits = ranges
        state.active = match
        let storage = text.textStorage
        storage.beginEditing()
        func highlight(_ index: Int) {
            let hit = ranges[index]
            let range = NSRange(location: hit.location + state.bodyStart, length: hit.length)
            storage.addAttribute(.backgroundColor, value: index == match ? Ink.gold : Ink.match, range: range)
            storage.addAttribute(.foregroundColor, value: index == match ? Ink.onGold : Ink.text, range: range)
        }
        if refresh {
            for index in ranges.indices { highlight(index) }
        } else if previous != match {
            // Moving among thousands of matches changes only two highlights.
            if ranges.indices.contains(previous) { highlight(previous) }
            if ranges.indices.contains(match) { highlight(match) }
        }
        storage.endEditing()
        if !restyle && selected.length > 0 && NSMaxRange(selected) <= storage.length {
            text.selectedRange = selected
        }
        if newWord || changedHits || previous != match || requested {
            guard ranges.indices.contains(match) else {
                text.focusHit(nil)
                return
            }
            let hit = ranges[match]
            text.focusHit(NSRange(location: hit.location + state.bodyStart, length: hit.length))
        }
    }

    final class ReadingTextView: UITextView {
        static func articleView() -> ReadingTextView {
            let view: ReadingTextView
            if #available(iOS 16.0, *) {
                view = ReadingTextView(usingTextLayoutManager: false)
            } else {
                view = ReadingTextView()
            }
            // TextKit 1 can still estimate the heights of preceding paragraphs
            // on iOS 26. A distant Find result or a resize then uses the wrong
            // line. Lay out this single article in order on every OS version.
            view.layoutManager.allowsNonContiguousLayout = false
            return view
        }

        /// UTF-16 locations survive line wrapping and changes in type size.
        /// Keep the line's distance from the top, including partially visible lines.
        private struct Passage {
            let location: Int?
            let distance: CGFloat
            let offset: CGFloat
            let hitWasVisible: Bool
        }

        private enum Destination {
            case hit
            case passage(Int, keepingHeader: Bool)
        }

        private var activeHit: NSRange?
        private var pendingResize: Passage?
        private var positioning = false
        private var destination: Destination?
        private var hasArticle = false

        private func caret(at index: Int) -> CGRect? {
            guard let position = position(from: beginningOfDocument, offset: index) else { return nil }
            let rect = caretRect(for: position)
            return rect.isNull || rect.height <= 0 ? nil : rect
        }

        private func passage() -> Passage {
            let visible = activeHit.flatMap { caret(at: $0.location) }.map {
                $0.maxY > bounds.minY && $0.minY < bounds.maxY
            } ?? false
            let point = CGPoint(x: textContainerInset.left + textContainer.lineFragmentPadding,
                                y: bounds.minY + min(12, bounds.height / 4))
            guard bounds.minY > 0, let position = closestPosition(to: point) else {
                return Passage(location: nil, distance: 0, offset: max(0, bounds.minY), hitWasVisible: visible)
            }
            let index = offset(from: beginningOfDocument, to: position)
            let rect = caretRect(for: position)
            return Passage(location: rect.isNull ? nil : index, distance: rect.minY - bounds.minY,
                           offset: bounds.minY, hitWasVisible: visible)
        }

        private func restore(_ saved: Passage) {
            let line = saved.location.flatMap { caret(at: $0) }
            scroll(to: line.map { $0.minY - saved.distance } ?? saved.offset)
            // A resize must not pull the reader back to an old match after a manual scroll.
            if saved.hitWasVisible { revealHit(explicit: false) }
        }

        private func scroll(to y: CGFloat) {
            let bottom = max(0, contentSize.height - bounds.height)
            setContentOffset(CGPoint(x: 0, y: min(bottom, max(0, y))), animated: false)
        }

        private func stopMomentum() {
            guard isDecelerating, isScrollEnabled else { return }
            // Stop the old fling even if the destination is already visible.
            let current = contentOffset
            isScrollEnabled = false
            isScrollEnabled = true
            setContentOffset(current, animated: false)
        }

        func replaceArticle(_ article: NSAttributedString, newWord: Bool, phrase: Int? = nil) {
            positioning = true
            defer { positioning = false }
            let saved = newWord ? nil : pendingResize ?? passage()
            pendingResize = nil
            let selected = selectedRange
            if newWord {
                stopMomentum()
                activeHit = nil
                destination = phrase.map { .passage($0, keepingHeader: true) }
            }
            attributedText = article
            hasArticle = article.length > 0
            if !newWord && selected.length > 0 && NSMaxRange(selected) <= article.length {
                selectedRange = selected
            }
            layoutIfNeeded()
            if let saved, destination == nil {
                if bounds.isEmpty { pendingResize = saved }
                else { restore(saved) }
            } else if newWord {
                scroll(to: 0)
            }
            revealDestination()
        }

        // SwiftUI can deliver several commands before the first usable layout
        // or while resizing. Only the last one should move the reader.
        private func revealDestination() {
            guard !bounds.isEmpty, let destination else { return }
            self.destination = nil
            switch destination {
            case .hit: revealHit(explicit: true)
            case let .passage(index, keepingHeader):
                if index == 0 { scroll(to: 0) }
                else { positionPassage(at: index, keepingHeader: keepingHeader) }
            }
        }

        // Capture against the old layout. By layoutSubviews the new width
        // can already have changed the number of lines above the viewport.
        override var frame: CGRect {
            willSet { if frame.size != newValue.size { prepareForResize() } }
        }

        override var bounds: CGRect {
            willSet { if bounds.size != newValue.size { prepareForResize() } }
        }

        private func prepareForResize() {
            guard hasArticle, !positioning, pendingResize == nil, destination == nil, !bounds.isEmpty else { return }
            positioning = true
            pendingResize = passage()
            positioning = false
        }

        override func layoutSubviews() {
            super.layoutSubviews()
            guard !positioning, !bounds.isEmpty else { return }
            positioning = true
            defer { positioning = false }
            if let saved = pendingResize {
                pendingResize = nil
                restore(saved)
            }
            revealDestination()
        }

        func focusHit(_ range: NSRange?) {
            activeHit = range
            guard range != nil else {
                if case .hit = destination { destination = nil }
                return
            }
            navigate(to: .hit)
        }

        private func navigate(to target: Destination) {
            pendingResize = nil
            stopMomentum()
            destination = target
            guard !bounds.isEmpty else { return }
            layoutIfNeeded()
            revealDestination()
        }

        private func revealHit(explicit: Bool) {
            guard let activeHit else { return }
            UIView.performWithoutAnimation {
                guard let caret = caret(at: activeHit.location) else {
                    scrollRangeToVisible(activeHit)
                    return
                }
                let margin = explicit ? min(bounds.height / 4, max(18, caret.height)) : 0
                if caret.minY < bounds.minY + margin || caret.maxY > bounds.maxY - margin {
                    // With the keyboard and Accessibility text, only a single
                    // line may fit. Center that line instead of clipping it.
                    let offset = caret.midY - bounds.height * (bounds.height < 2 * caret.height ? 0.5 : 0.4)
                    scroll(to: offset)
                }
            }
        }

        func jump(to index: Int) {
            navigate(to: .passage(max(0, index), keepingHeader: false))
        }

        private func positionPassage(at index: Int, keepingHeader: Bool) {
            guard index > 0, index < textStorage.length else { return }
            UIView.performWithoutAnimation {
                // Before the first draw TextKit can estimate distant lines. An
                // animated range scroll can also override our exact offset.
                layoutManager.ensureLayout(for: textContainer)
                layoutIfNeeded()
                guard let line = caret(at: index) else { return }
                let context = min(2 * line.height, max(0, bounds.height - line.height))
                if keepingHeader && line.minY >= bounds.minY && line.maxY + context <= bounds.maxY { return }
                let inset = min(textContainerInset.top, max(0, bounds.height - line.height))
                scroll(to: line.minY - inset)
            }
        }
    }

    private func divider(in traits: UITraitCollection) -> NSTextAttachment {
        let mark = NSTextAttachment()
        let bounds = CGRect(x: 0, y: 0, width: 92, height: 16)
        mark.image = UIGraphicsImageRenderer(bounds: bounds).image { renderer in
            let context = renderer.cgContext
            let gold = Ink.saved.resolvedColor(with: traits).cgColor
            context.setFillColor(gold)
            context.addPath(Tile(ornament: false).path(in: CGRect(x: 0, y: 0, width: 16, height: 16)).cgPath)
            context.fillPath()
            context.fill(CGRect(x: 22, y: 7.5, width: 70, height: 1))
            context.setFillColor(Ink.paper.resolvedColor(with: traits).cgColor)
            context.translateBy(x: 8, y: 8)
            context.rotate(by: .pi / 4)
            context.fill(CGRect(x: -2.8, y: -2.8, width: 5.6, height: 5.6))
        }
        return mark
    }

    fileprivate struct Style: Equatable {
        let id: Int64
        let size: Int
        let scheme: ColorScheme
        let dynamicType: DynamicTypeSize
    }

    final class Coordinator: NSObject, UITextViewDelegate {
        private let selection: Binding<String>
        fileprivate var style: Style?
        var updating = false
        var bodyStart = 0
        var jump: UUID?
        var original: NSAttributedString?
        var active = 0
        var findCommand = 0
        var hits: [NSRange] = []

        init(_ selection: Binding<String>) { self.selection = selection }

        func textViewDidChangeSelection(_ textView: UITextView) {
            guard !updating else { return }
            guard (1...LookupText.limit).contains(textView.selectedRange.length) else {
                selection.wrappedValue = ""
                return
            }
            let value = textView.selectedTextRange.flatMap { textView.text(in: $0) } ?? ""
            selection.wrappedValue = LookupText.selection(value)
        }
    }
}
