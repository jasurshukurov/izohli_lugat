import SwiftUI

struct ReaderView: View {
    @ObservedObject var model: DictionaryModel
    let entry: WordEntry
    let definition: DefinitionText
    let split: Bool
    let settings: () -> Void
    @AppStorage("readingSize") private var size = 18
    @State private var selectedText = ""
    @State private var sharing = false
    @State private var showSenses = false
    @State private var jump: DefinitionView.Jump?
    @State private var copied = false
    @State private var finding = false
    @State private var query = ""
    @State private var hits: [NSRange] = []
    @State private var match = 0
    @FocusState private var searchFocused: Bool
    @Environment(\.verticalSizeClass) private var height

    private var shareText: String { entry.word + "\n\n" + entry.definition }

    private var bookmarkValue: String {
        let state = entry.isFavorite ? "Saqlangan" : "Saqlanmagan"
        return entry.hasHomonyms ? "\(state). \(entry.snippet)" : state
    }

    var body: some View {
        VStack(spacing: 0) {
            if !finding || height != .compact {
                HStack(spacing: 0) {
                    ToolButton(symbol: split ? "xmark" : "chevron.left", label: split ? "Yopish" : "Orqaga",
                               id: "reader.back") { model.closeReader() }
                        .keyboardShortcut("[", modifiers: .command)
                    Spacer(minLength: 0)
                    if definition.navigable {
                        ToolButton(symbol: "list.number", label: "Ma’nolar", id: "reader.senses") {
                            if finding { toggleFind() }
                            showSenses = true
                        }
                    }
                    ToolButton(symbol: "magnifyingglass",
                               label: finding ? "Qidiruvdan chiqish" : "Izohdan qidirish",
                               id: "reader.find") {
                        toggleFind()
                    }
                    .keyboardShortcut("f", modifiers: .command)
                    ToolButton(symbol: "textformat.size", label: "O‘qish sozlamalari",
                               id: "reader.settings", action: settings)
                        .shortcut(",", when: !split)
                    ToolButton(symbol: "doc.on.doc", label: "So‘z va izohni nusxalash", id: "reader.copy") {
                        UIPasteboard.general.string = shareText
                        copied = true
                        UIAccessibility.post(notification: .announcement, argument: "Nusxa olindi")
                    }
                    ToolButton(symbol: "square.and.arrow.up", label: "So‘z va izohni ulashish", id: "reader.share") {
                        sharing = true
                    }
                    ToolButton(symbol: entry.isFavorite ? "bookmark.fill" : "bookmark",
                               label: entry.isFavorite ? "Saqlanganlardan olib tashlash" : "So‘zni saqlash",
                               id: "reader.favorite") {
                        model.toggleFavorite(entry)
                    }
                    .disabled(model.writing)
                    .keyboardShortcut("d", modifiers: .command)
                    .accessibilityValue(bookmarkValue)
                }
                .padding(.horizontal, 6)
                .frame(minHeight: height == .compact ? 44 : 56)
                .background(TopBackground(ornament: false))
            }
            if finding { findBar }
            DefinitionView(entry: entry, definition: definition, size: size, ranges: hits,
                           match: match, jump: jump, selectedText: $selectedText)
                .frame(maxWidth: 770)
                .frame(maxWidth: .infinity)
                .overlay(alignment: .bottom) {
                    if copied {
                        Label("Nusxa olindi", systemImage: "checkmark")
                            .font(.subheadline.bold())
                            .padding(.horizontal, 18)
                            .padding(.vertical, 10)
                            .foregroundColor(Color(Ink.onAccent))
                            .background(Color(Ink.accent), in: Capsule())
                            .padding(12)
                            .task {
                                try? await Task.sleep(nanoseconds: 1_600_000_000)
                                if !Task.isCancelled { copied = false }
                            }
                    }
                }
            if !selectedText.isEmpty {
                Hairline()
                Button {
                    model.selectSection(.dictionary, search: selectedText)
                } label: {
                    Label("“\(selectedText)” so‘zini qidirish", systemImage: "magnifyingglass")
                        .font(.headline)
                        .lineLimit(1)
                        .padding(.horizontal, 18)
                        .frame(minHeight: 48)
                }
                .accessibilityIdentifier("reader.lookup")
            }
        }
        .background(Color(Ink.paper).ignoresSafeArea(.container))
        .simultaneousGesture(DragGesture(minimumDistance: 20).onEnded { value in
            if !split && value.startLocation.x < 30 && value.translation.width > 75
                && value.translation.width > abs(value.translation.height) * 2 {
                model.closeReader()
            }
        })
        .sheet(isPresented: $sharing) {
            ShareSheet(text: shareText)
        }
        .sheet(isPresented: $showSenses) {
            NavigationView {
                List(definition.senses) { sense in
                    Button {
                        jump = DefinitionView.Jump(location: sense.range.location)
                        showSenses = false
                    } label: {
                        Text(sense.preview)
                            .font(.system(.body, design: .serif))
                            .foregroundColor(Color(Ink.text))
                            .lineSpacing(3)
                            .padding(.vertical, 8)
                            .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
                            .contentShape(Rectangle())
                    }
                    .accessibilityIdentifier("sense.\(sense.id)")
                }
                .navigationTitle("Ma’nolar")
                .navigationBarTitleDisplayMode(.inline)
                .toolbar {
                    ToolbarItem(placement: .cancellationAction) {
                        Button("Yopish") { showSenses = false }
                    }
                }
            }
            .navigationViewStyle(.stack)
            .tint(Color(Ink.accent))
        }
        .accessibilityAction(.escape, leaveCurrentMode)
    }

    private func leaveCurrentMode() {
        if finding { toggleFind() } else { model.closeReader() }
    }

    private func toggleFind() {
        finding.toggle()
        if !finding {
            query = ""
            hits = []
            match = 0
        }
        searchFocused = finding
    }

    private var findBar: some View {
        HStack(spacing: 0) {
            HStack(spacing: 4) {
                TextField("So‘z yoki ibora", text: $query)
                    .textInputAutocapitalization(.never)
                    .disableAutocorrection(true)
                    .submitLabel(.search)
                    .focused($searchFocused)
                    .accessibilityLabel("So‘z yoki ibora")
                    .accessibilityIdentifier("find.input")
                    .onChange(of: query) { text in
                        if text.count > 128 { query = String(text.prefix(128)); return }
                        match = 0
                        hits = TextMatches.ranges(in: entry.definition, for: text)
                    }
                    .onSubmit { searchFocused = false }
                if !query.isEmpty {
                    Text(hits.isEmpty ? "0" : "\(match + 1)/\(hits.count)")
                        .monospacedDigit().font(.caption)
                        .dynamicTypeSize(...DynamicTypeSize.xxxLarge)
                        .foregroundColor(Color(Ink.secondary))
                        .accessibilityIdentifier("find.count")
                }
            }
            .padding(.horizontal, 10)
            .frame(minHeight: 42)
            .background(Color(Ink.surface), in: RoundedRectangle(cornerRadius: 10))
            HStack(spacing: 0) {
                ToolButton(symbol: "chevron.up", label: "Oldingi natija", id: "find.previous") {
                    if !hits.isEmpty { match = (match - 1 + hits.count) % hits.count }
                }
                .keyboardShortcut("g", modifiers: [.shift, .command])
                ToolButton(symbol: "chevron.down", label: "Keyingi natija", id: "find.next") {
                    if !hits.isEmpty { match = (match + 1) % hits.count }
                }
                .keyboardShortcut("g", modifiers: .command)
            }
            .disabled(hits.isEmpty)
            .opacity(hits.isEmpty ? 0.5 : 1)
            ToolButton(symbol: "xmark", label: "Qidiruvni yopish", id: "find.close", action: toggleFind)
                .keyboardShortcut(height == .compact ? KeyboardShortcut("f", modifiers: .command) : .cancelAction)
        }
        .padding(.leading, 14)
        .padding(.trailing, 6)
        .padding(.bottom, 8)
        .background(TopBackground(ornament: false))
        .onAppear { searchFocused = true }
    }
}

private struct ShareSheet: UIViewControllerRepresentable {
    let text: String

    func makeUIViewController(context: Context) -> UIActivityViewController {
        UIActivityViewController(activityItems: [text], applicationActivities: nil)
    }

    func updateUIViewController(_ controller: UIActivityViewController, context: Context) {}
}

private extension View {
    // The optional KeyboardShortcut overload requires iOS 15.4.
    @ViewBuilder
    func shortcut(_ key: KeyEquivalent, modifiers: EventModifiers = .command, when enabled: Bool) -> some View {
        if enabled { keyboardShortcut(key, modifiers: modifiers) }
        else { self }
    }
}
