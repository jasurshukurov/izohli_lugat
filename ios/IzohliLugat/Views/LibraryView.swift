import SwiftUI

private enum Panel: String, Identifiable {
    case settings, alphabet
    var id: String { rawValue }
}

// Two expressions can share the same dictionary article. Switching expressions
// opens a new passage, while changes to its bookmark keep the reader in place.
private struct ReadingTarget: Hashable {
    let entryID: Int64
    let phraseStart: Int?

    init(_ entry: WordEntry) {
        entryID = entry.id
        phraseStart = entry.phraseStart
    }
}

private extension LibrarySection {
    var tabKey: KeyEquivalent {
        switch self {
        case .dictionary: return "1"
        case .favorites: return "2"
        case .history: return "3"
        }
    }
}

/// Bookmark status is unknown while the personal library cannot be read.
/// Keep the sense available to VoiceOver even when the control is disabled.
struct BookmarkAccessibility {
    let label: String
    let value: String?

    init(_ entry: WordEntry, inList: Bool, unavailable: Bool) {
        let word = "“\(entry.word)”"
        let status: String
        if unavailable {
            label = inList ? "\(word) so‘zining xatcho‘pi" : "Xatcho‘p"
            status = "Saqlanganini aniqlab bo‘lmadi"
        } else if inList {
            label = entry.isFavorite ? "\(word) so‘zini saqlanganlardan olib tashlash" : "\(word) so‘zini saqlash"
            value = entry.hasHomonyms ? entry.snippet : nil
            return
        } else {
            label = entry.isFavorite ? "Saqlanganlardan olib tashlash" : "So‘zni saqlash"
            status = entry.isFavorite ? "Saqlangan" : "Saqlanmagan"
        }
        value = entry.hasHomonyms ? "\(status). \(entry.snippet)" : status
    }
}

/// Keep the same reader and text view when an iPad window crosses the
/// split-view threshold. Its Find query, active hit and text selection live there.
struct LibraryPanes<Browser: View, Reader: View>: View {
    let isPad: Bool
    let hasSelection: Bool
    @ViewBuilder let browser: (CGSize) -> Browser
    @ViewBuilder let reader: (Bool) -> Reader
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        GeometryReader { geometry in
            let width = geometry.size.width
            let split = isPad && width >= 740
            let sidebar = min(420, max(335, width * 0.38))
            let cover = !split && hasSelection
            // With the status controls at the side, the top safe area can be
            // zero. Keep the whole toolbar target below the system gesture edge.
            let topClearance = max(0, 16 - geometry.frame(in: .global).minY)
            HStack(spacing: 0) {
                browser(CGSize(width: split ? sidebar : width, height: geometry.size.height))
                    .frame(width: split ? sidebar : nil)
                    // Keep the list's scroll state, but move covered UIKit cells
                    // out of the reader's accessibility and touch regions.
                    .offset(x: cover ? -geometry.frame(in: .global).maxX : 0)
                    .disabled(cover)
                    .allowsHitTesting(!cover)
                if split {
                    Color(Ink.line).frame(width: 1)
                    Spacer(minLength: 0)
                }
            }
            .accessibilityHidden(cover)
            .overlay(alignment: .trailing) {
                if split || cover {
                    reader(split)
                        .frame(width: split ? width - sidebar - 1 : nil)
                        .padding(.top, topClearance)
                        .background(Color(Ink.header))
                        .accessibilityElement(children: .contain)
                        .accessibilityAddTraits(cover ? .isModal : [])
                        .transition(reduceMotion ? .opacity : .move(edge: .trailing))
                }
            }
            .animation(reduceMotion || split ? nil : .easeOut(duration: 0.21), value: hasSelection)
        }
    }
}

struct LibraryView: View {
    @StateObject private var model: DictionaryModel
    @AppStorage("readingTheme") private var theme = ReadingTheme.system
    @State private var panel: Panel?
    @State private var clearPrompt = false
    @State private var readerIsSplit = false
    @FocusState private var searching: Bool
    @Environment(\.dynamicTypeSize) private var typeSize
    @Environment(\.scenePhase) private var scenePhase
    @ScaledMetric(relativeTo: .caption) private var tabSize: CGFloat = 12

    private let libraryExplanation = "Lug‘atdan foydalanish mumkin, lekin yangi xatcho‘plar va ko‘rish tarixi saqlanmaydi."

    init(store: DictionaryStore) {
        _model = StateObject(wrappedValue: DictionaryModel(store: store))
    }

    var body: some View {
        LibraryPanes(isPad: UIDevice.current.userInterfaceIdiom == .pad, hasSelection: model.selection != nil) { size in
            let compact = size.height < 390 || typeSize.isAccessibilitySize && searching
            let hideResultBar = size.height < 260 && typeSize.isAccessibilitySize && searching
            browser(width: size.width, compact: compact, hideResultBar: hideResultBar)
        } reader: { split in
            reader(split: split)
        }
        .background(Color(Ink.paper).ignoresSafeArea())
        .tint(Color(Ink.accent))
        .preferredColorScheme(theme.scheme)
        .onAppear {
            if model.result == nil { model.reload() }
        }
        .onChange(of: scenePhase) { phase in
            if phase == .active && model.libraryUnavailable { model.retryLibrary(automatically: true) }
        }
        .onChange(of: model.selection.map(ReadingTarget.init)) { _ in searching = false }
        .sheet(item: $panel) { item in
            Group {
                switch item {
                case .settings:
                    SettingsView()
                case .alphabet:
                    // A split window may have narrowed while the sheet was open.
                    AlphabetView { letter in model.jump(to: letter, keepReader: readerIsSplit) }
                }
            }
            .tint(Color(Ink.accent))
            .preferredColorScheme(theme.scheme)
        }
        .alert(item: $model.notice) { notice in
            if notice == .libraryUnavailable {
                return Alert(title: Text(notice.title), message: Text(libraryExplanation),
                             dismissButton: .default(Text("Yopish")))
            }
            return Alert(title: Text(notice.title), dismissButton: .default(Text("Yopish")))
        }
        .alert(model.section == .favorites ? "Saqlangan so‘zlar o‘chirilsinmi?" : "Tarix tozalansinmi?",
               isPresented: $clearPrompt) {
            Button("Tozalash", role: .destructive) { model.clear(model.section) }
                .accessibilityIdentifier("clear.confirm")
            Button("Bekor qilish", role: .cancel) {}
        } message: {
            Text(model.section == .favorites
                 ? "Barcha xatcho‘plar olib tashlanadi. So‘zlarning o‘zi lug‘atda qoladi."
                 : "Yaqinda ko‘rilgan so‘zlar tarixi o‘chiriladi. Saqlangan so‘zlar o‘zgarmaydi.")
        }
    }

    @ViewBuilder
    private func reader(split: Bool) -> some View {
        if let word = model.selection {
            ReaderView(model: model, entry: word, definition: DefinitionText(word.definition),
                       split: split, settings: { show(.settings) })
                .id(ReadingTarget(word))
                .onAppear { readerIsSplit = split }
                .onChange(of: split) { readerIsSplit = $0 }
        } else {
            VStack(spacing: 0) {
                HStack {
                    Spacer()
                    ToolButton(symbol: "textformat.size", label: "O‘qish sozlamalari", id: "reader.settings") {
                        show(.settings)
                    }
                }
                .padding(.horizontal, 12)
                .frame(minHeight: 56)
                .background(TopBackground(ornament: false))
                MessageView(id: "reader.placeholder", symbol: "book", title: "So‘zni tanlang",
                            explanation: "Izohni o‘qish uchun ro‘yxatdagi so‘zni bosing.",
                            actionLabel: "Tasodifiy so‘z", action: { model.open() })
            }
            .background(Color(Ink.paper))
        }
    }

    private func show(_ destination: Panel) {
        searching = false
        panel = destination
    }

    private func browser(width: CGFloat, compact: Bool, hideResultBar: Bool) -> some View {
        VStack(spacing: 0) {
            VStack(spacing: compact ? 4 : 12) {
                if !compact || !searching {
                    HStack(spacing: 0) {
                        Text(model.section.name)
                            .font(.system(.largeTitle, design: .serif).bold())
                            .foregroundColor(Color(Ink.onHeader))
                            .lineLimit(1)
                            .minimumScaleFactor(0.40)
                            .accessibilityAddTraits(.isHeader)
                            .accessibilityIdentifier("browse.title")
                        Spacer(minLength: 4)
                        ToolButton(symbol: "gearshape", label: "Sozlamalar", id: "browse.settings") {
                            show(.settings)
                        }
                        .keyboardShortcut(",", modifiers: .command)
                    }
                    .frame(minHeight: 44)
                }
                searchBox(hint: hideResultBar ? countLabel : "")
            }
            .padding(.vertical, compact ? 8 : 16)
            .padding(.horizontal, 18)
            .background(TopBackground(ornament: !compact || !searching))

            // Leave room for a full headword above the landscape keyboard.
            if !hideResultBar { resultBar }
            Hairline()
            Group {
                if model.loadFailed {
                    MessageView(symbol: "exclamationmark.triangle", title: "Lug‘atni ochib bo‘lmadi",
                                explanation: "Qurilmada bo‘sh joy borligini tekshirib, qayta urinib ko‘ring.",
                                actionLabel: "Qayta urinish", action: { model.reload() })
                } else if model.libraryUnavailable && model.section != .dictionary {
                    MessageView(symbol: "exclamationmark.triangle", title: LibraryNotice.libraryUnavailable.title,
                                explanation: libraryExplanation, actionLabel: "Qayta urinish",
                                action: { model.retryLibrary() })
                } else if let result = model.result {
                    if result.count > 0 {
                        WordList(snapshot: result, model: model, selectedID: model.selection?.id,
                                 writing: model.writing || model.libraryUnavailable,
                                 onOpen: { searching = false })
                    } else {
                        emptyState
                    }
                } else {
                    ProgressView().accessibilityLabel("Yuklanmoqda")
                }
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)

            if !searching {
                Hairline()
                tabs(width: width)
            }
        }
        .background(Color(Ink.paper))
    }

    private func searchBox(hint: String) -> some View {
        HStack(spacing: 0) {
            Button {
                searching = true
            } label: {
                Image(systemName: "magnifyingglass")
                    .font(.system(size: 18, weight: .semibold))
                    .frame(width: 44, height: 44)
                    .foregroundColor(Color(Ink.accent))
            }
            .keyboardShortcut("l", modifiers: .command)
            .accessibilityLabel("Qidirish")
            TextField(model.section.placeholder, text: Binding(get: { model.query }, set: { model.setQuery($0) }),
                      prompt: Text(typeSize.isAccessibilitySize ? "Qidirish" : model.section.placeholder).foregroundColor(Color(Ink.secondary)))
                .textInputAutocapitalization(.never)
                .disableAutocorrection(true)
                .submitLabel(.search)
                .font(.body)
                .foregroundColor(Color(Ink.text))
                .focused($searching)
                .onSubmit { searching = false; model.submit() }
                .accessibilityLabel(model.section.placeholder)
                .accessibilityIdentifier("browse.query")
                .accessibilityHint(Text(hint))
                .frame(minHeight: 44)
                .fixedSize(horizontal: false, vertical: true)
            if !model.query.isEmpty {
                ToolButton(symbol: "xmark.circle.fill", label: "Qidiruvni tozalash", id: "browse.clear",
                           color: Color(Ink.muted)) {
                    model.setQuery("")
                }
            }
            if searching {
                ToolButton(symbol: "keyboard.chevron.compact.down", label: "Klaviaturani yashirish",
                           id: "browse.dismissKeyboard", color: Color(Ink.accent)) {
                    searching = false
                }
            }
        }
        .padding(.horizontal, 2)
        .frame(minHeight: 48)
        .background(Color(Ink.surface), in: RoundedRectangle(cornerRadius: 14, style: .continuous))
    }

    private var resultBar: some View {
        HStack(spacing: 4) {
            Text(countLabel)
                .font((typeSize.isAccessibilitySize ? Font.caption : .subheadline).weight(.medium))
                .foregroundColor(Color(Ink.secondary))
                .lineLimit(typeSize.isAccessibilitySize ? 2 : 1)
                .minimumScaleFactor(0.45)
                .accessibilityIdentifier("browse.count")
            Spacer(minLength: 2)
            if model.section == .dictionary {
                Button { show(.alphabet) } label: {
                    HStack(spacing: 6) {
                        Text("Alifbo")
                        Image(systemName: "chevron.down")
                            .font(.system(size: min(tabSize, 17), weight: .bold))
                            .accessibilityHidden(true)
                    }
                    .font((typeSize.isAccessibilitySize ? Font.caption : .subheadline).weight(.semibold))
                    .lineLimit(1)
                    .minimumScaleFactor(0.65)
                    .frame(minWidth: 44, minHeight: 44)
                    .contentShape(Rectangle())
                }
                .foregroundColor(Color(Ink.accent))
                .accessibilityIdentifier("browse.alphabet")
                ToolButton(symbol: "shuffle", label: "Tasodifiy so‘z", id: "browse.random",
                           color: Color(Ink.accent)) { searching = false; model.open() }
            } else if (model.result?.count ?? 0) > 0 && model.query.isEmpty {
                Button {
                    searching = false
                    clearPrompt = true
                } label: {
                    HStack(spacing: 5) {
                        Image(systemName: "trash").font(.system(size: 18, weight: .medium))
                        Text("Tozalash")
                            .font((typeSize.isAccessibilitySize ? Font.caption : .subheadline).weight(.medium))
                            .lineLimit(1)
                            .minimumScaleFactor(0.55)
                    }
                    .frame(minHeight: 44)
                    .padding(.horizontal, 8)
                    .contentShape(Rectangle())
                }
                .foregroundColor(Color(Ink.warning))
                .disabled(model.writing)
                .accessibilityLabel("Tozalash")
                .accessibilityIdentifier("browse.clearList")
            }
        }
        .padding(.leading, 20)
        .padding(.trailing, 8)
        .frame(minHeight: 48)
    }

    private var countLabel: String {
        if model.libraryUnavailable && model.section != .dictionary { return "" }
        guard let result = model.result else { return "" }
        if result.suggested { return "O‘xshash so‘zlar" }
        let count = result.page.total.formatted(.number.locale(Locale(identifier: "uz_UZ")))
        return result.query.isEmpty ? "\(count) ta so‘z" : "\(count) ta natija"
    }

    private func tabs(width: CGFloat) -> some View {
        // Fit the longest selected label once for the whole bar. Independent
        // scaling moves the icons up and down at accessibility sizes.
        let sections = LibrarySection.allCases
        let font = UIFont.systemFont(ofSize: tabSize, weight: .semibold)
        let longest = sections.map {
            ($0.shortName as NSString).size(withAttributes: [.font: font]).width
        }.max() ?? 1
        let available = max(1, width / CGFloat(sections.count) - 12)
        let size = min(tabSize, max(12, tabSize * available / longest))
        return HStack(spacing: 0) {
            ForEach(sections) { tab in
                let selected = model.section == tab
                Button { model.selectSection(tab) } label: {
                    VStack(spacing: 4) {
                        Image(systemName: tab.icon + (selected ? ".fill" : ""))
                            .font(.system(size: 21, weight: selected ? .semibold : .regular))
                        Text(tab.shortName)
                            .font(.system(size: size, weight: selected ? .semibold : .medium))
                            .lineLimit(1)
                            .minimumScaleFactor(0.8)
                            .padding(.horizontal, 6)
                    }
                    .foregroundColor(Color(selected ? Ink.accent : Ink.secondary))
                    .padding(.vertical, 9)
                    .frame(maxWidth: .infinity, minHeight: 56)
                    .contentShape(Rectangle())
                }
                .keyboardShortcut(tab.tabKey, modifiers: .command)
                .accessibilityAddTraits(selected ? .isSelected : [])
                .accessibilityIdentifier("tab.\(tab.rawValue)")
            }
        }
        .background(Color(Ink.surface).ignoresSafeArea(.container, edges: .bottom))
    }

    @ViewBuilder private var emptyState: some View {
        if !model.query.isEmpty && model.section != .dictionary {
            MessageView(symbol: "magnifyingglass", title: "Natija topilmadi",
                        explanation: "Bu bo‘limda mos so‘z yo‘q. Lug‘atdan qidirib ko‘ring.",
                        actionLabel: "Lug‘atdan qidirish") {
                model.selectSection(.dictionary, search: model.query)
            }
        } else if model.section == .favorites {
            MessageView(symbol: "bookmark", title: "Hali so‘z saqlanmadi",
                        explanation: "So‘zni saqlash uchun uning yonidagi xatcho‘p belgisini bosing.",
                        actionLabel: "Lug‘atga o‘tish") { model.selectSection(.dictionary) }
        } else if model.section == .history {
            MessageView(symbol: "clock", title: "Tarix bo‘sh",
                        explanation: "Yaqinda ko‘rgan so‘zlaringiz shu yerda ko‘rinadi.",
                        actionLabel: "Lug‘atga o‘tish") { model.selectSection(.dictionary) }
        } else {
            MessageView(symbol: "magnifyingglass", title: "So‘z topilmadi",
                        explanation: "Imlo va harflarni tekshiring yoki so‘zning bir qismini kiriting.",
                        actionLabel: "Qidiruvni tozalash") { model.setQuery("") }
        }
    }
}
