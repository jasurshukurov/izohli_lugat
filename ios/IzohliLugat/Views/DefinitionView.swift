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
    let jump: Jump?
    @Binding var selectedText: String
    @Environment(\.colorScheme) private var scheme
    @Environment(\.dynamicTypeSize) private var dynamicType

    func makeCoordinator() -> Coordinator { Coordinator($selectedText) }

    func makeUIView(context: Context) -> ReadingTextView {
        let text = ReadingTextView()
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
                if jump.location == 0 { text.setContentOffset(.zero, animated: false) }
                else { reveal(jump.location + state.bodyStart, in: text) }
            }
        }
        let style = Style(id: entry.id, size: size, scheme: scheme, dynamicType: dynamicType)
        guard style != state.style || state.hits != ranges || state.active != match else { return }
        state.updating = true
        defer { state.updating = false }
        let newWord = state.style?.id != entry.id
        if state.style == style, let original = state.original {
            text.textStorage.setAttributedString(original)
        }
        let oldOffset = text.contentOffset
        if state.style != style {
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
            let pointSize = CGFloat(min(32, max(14, size)))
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
            text.attributedText = title
            state.original = title
            state.style = style
            if newWord { text.setContentOffset(.zero, animated: false) }
            else { text.setContentOffset(oldOffset, animated: false) }
        }
        state.hits = ranges
        state.active = match
        let storage = text.textStorage
        storage.beginEditing()
        for (index, hit) in ranges.enumerated() {
            let range = NSRange(location: hit.location + state.bodyStart, length: hit.length)
            storage.addAttribute(.backgroundColor, value: index == match ? Ink.gold : Ink.match, range: range)
            storage.addAttribute(.foregroundColor, value: index == match ? Ink.onGold : Ink.text, range: range)
        }
        storage.endEditing()
        if ranges.indices.contains(match) {
            let hit = ranges[match]
            let range = NSRange(location: hit.location + state.bodyStart, length: hit.length)
            text.activeHit = range
        } else {
            text.activeHit = nil
        }
    }

    // The keyboard and split-screen resizing can shrink the text viewport
    // after a new search hit was revealed. Keep at least one line of context.
    final class ReadingTextView: UITextView {
        private var viewport = CGSize.zero
        var activeHit: NSRange? { didSet { revealHit() } }

        override func layoutSubviews() {
            super.layoutSubviews()
            guard viewport != bounds.size else { return }
            viewport = bounds.size
            revealHit()
        }

        private func revealHit() {
            guard let activeHit, !bounds.isEmpty else { return }
            UIView.performWithoutAnimation {
                scrollRangeToVisible(activeHit)
                guard let position = position(from: beginningOfDocument, offset: activeHit.location) else { return }
                let caret = caretRect(for: position)
                let margin = min(bounds.height / 4, max(18, caret.height))
                if caret.minY < bounds.minY + margin || caret.maxY > bounds.maxY - margin {
                    let offset = caret.midY - bounds.height * 0.4
                    let bottom = max(0, contentSize.height - bounds.height)
                    setContentOffset(CGPoint(x: 0, y: min(bottom, max(0, offset))), animated: false)
                }
            }
        }
    }

    private func reveal(_ index: Int, in text: UITextView) {
        UIView.performWithoutAnimation {
            text.scrollRangeToVisible(NSRange(location: index, length: 1))
            text.layoutIfNeeded()
            guard let position = text.position(from: text.beginningOfDocument, offset: index) else { return }
            let top = text.caretRect(for: position).minY - text.textContainerInset.top
            let bottom = max(0, text.contentSize.height - text.bounds.height)
            text.setContentOffset(CGPoint(x: 0, y: min(bottom, max(0, top))), animated: false)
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
        var hits: [NSRange] = []

        init(_ selection: Binding<String>) { self.selection = selection }

        func textViewDidChangeSelection(_ textView: UITextView) {
            guard !updating else { return }
            let value = textView.selectedTextRange.flatMap { textView.text(in: $0) } ?? ""
            selection.wrappedValue = value.count <= 128
                ? value.trimmingCharacters(in: CharacterSet.alphanumerics.inverted)
                : ""
        }
    }
}
