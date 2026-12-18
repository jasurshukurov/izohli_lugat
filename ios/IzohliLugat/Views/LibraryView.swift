import SwiftUI

private enum Panel: String, Identifiable {
    case settings, alphabet
    var id: String { rawValue }
}

struct LibraryView: View {
    @StateObject private var model: DictionaryModel
    @AppStorage("readingTheme") private var theme = ReadingTheme.system
    @State private var panel: Panel?
    @State private var clearPrompt = false
    @FocusState private var searching: Bool
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.dynamicTypeSize) private var typeSize

    init(store: DictionaryStore) {
        _model = StateObject(wrappedValue: DictionaryModel(store: store))
    }

    var body: some View {
        GeometryReader { geometry in
            let split = UIDevice.current.userInterfaceIdiom == .pad && geometry.size.width >= 740
            let cover = !split && model.selection != nil
            let compact = geometry.size.height < 390 || typeSize.isAccessibilitySize && searching
            HStack(spacing: 0) {
                browser(compact: compact)
                    .frame(width: split ? min(420, max(335, geometry.size.width * 0.38)) : nil)
                    .accessibilityHidden(cover)
                    .disabled(cover)
                    .allowsHitTesting(!cover)
                if split {
                    Color(Ink.line).frame(width: 1)
                    reader(split: true)
                }
            }
            .overlay {
                if cover {
                    reader(split: false)
                        .transition(reduceMotion ? .opacity : .move(edge: .trailing))
                }
            }
            .animation(reduceMotion ? nil : .easeOut(duration: 0.21), value: cover)
        }
        .background(Color(Ink.paper).ignoresSafeArea())
        .tint(Color(Ink.accent))
        .preferredColorScheme(theme.scheme)
        .onAppear {
            if model.result == nil { model.reload() }
        }
        .onChange(of: model.selection?.id) { _ in searching = false }
        .sheet(item: $panel) { item in
            Group {
                switch item {
                case .settings:
                    SettingsView()
                case .alphabet:
                    AlphabetView { letter in model.jump(to: letter) }
                }
            }
            .tint(Color(Ink.accent))
            .preferredColorScheme(theme.scheme)
        }
        .alert(item: $model.notice) { notice in
            Alert(title: Text(notice.title), dismissButton: .default(Text("Yopish")))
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
                .id(word.id)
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

    private func browser(compact: Bool) -> some View {
        VStack(spacing: 0) {
            VStack(spacing: compact ? 4 : 12) {
                if !compact || !searching {
                    HStack(spacing: 0) {
                        Text(model.section.name)
                            .font(.system(.largeTitle, design: .serif).bold())
                            .foregroundColor(Color(Ink.onHeader))
                            .lineLimit(1)
                            .minimumScaleFactor(0.55)
                            .accessibilityAddTraits(.isHeader)
                            .accessibilityIdentifier("browse.title")
                        Spacer(minLength: 4)
                        ToolButton(symbol: "gearshape", label: "Sozlamalar", id: "browse.settings") {
                            show(.settings)
                        }
                        .keyboardShortcut(",", modifiers: .command)
                    }
                    .dynamicTypeSize(...DynamicTypeSize.xxxLarge)
                    .frame(minHeight: 44)
                }
                searchBox
            }
            .padding(.vertical, compact ? 8 : 16)
            .padding(.horizontal, 18)
            .background(TopBackground(ornament: !compact || !searching))

            resultBar
            Hairline()
            Group {
                if model.loadFailed {
                    MessageView(symbol: "exclamationmark.triangle", title: "Lug‘atni ochib bo‘lmadi",
                                explanation: "Qurilmada bo‘sh joy borligini tekshirib, qayta urinib ko‘ring.",
                                actionLabel: "Qayta urinish", action: { model.reload() })
                } else if let result = model.result {
                    if result.count > 0 {
                        WordList(snapshot: result, model: model, selectedID: model.selection?.id, writing: model.writing)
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
                tabs
            }
        }
        .background(Color(Ink.paper))
    }

    private var searchBox: some View {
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
                      prompt: Text(model.section.placeholder).foregroundColor(Color(Ink.secondary)))
                .textInputAutocapitalization(.never)
                .disableAutocorrection(true)
                .submitLabel(.search)
                .font(.body)
                .foregroundColor(Color(Ink.text))
                .focused($searching)
                .onSubmit { searching = false; model.submit() }
                .accessibilityIdentifier("browse.query")
                .padding(.vertical, 8)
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
                .font(.subheadline.weight(.medium))
                .foregroundColor(Color(Ink.secondary))
                .lineLimit(1)
                .minimumScaleFactor(0.65)
                .accessibilityIdentifier("browse.count")
            Spacer(minLength: 2)
            if model.section == .dictionary {
                Button { show(.alphabet) } label: {
                    HStack(spacing: 6) {
                        Text("Alifbo")
                        Image(systemName: "chevron.down").font(.caption.bold())
                    }
                    .font(.subheadline.weight(.semibold))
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
                    Label("Tozalash", systemImage: "trash")
                        .font(.subheadline.weight(.medium))
                        .frame(minHeight: 44)
                        .padding(.horizontal, 8)
                }
                .foregroundColor(Color(Ink.warning))
                .disabled(model.writing)
                .accessibilityIdentifier("browse.clearList")
            }
        }
        .dynamicTypeSize(...DynamicTypeSize.xxLarge)
        .padding(.leading, 20)
        .padding(.trailing, 8)
        .frame(minHeight: 48)
    }

    private var countLabel: String {
        guard let result = model.result else { return "" }
        if result.suggested { return "O‘xshash so‘zlar" }
        let count = result.page.total.formatted(.number.locale(Locale(identifier: "uz_UZ")))
        return result.query.isEmpty ? "\(count) ta so‘z" : "\(count) ta natija"
    }

    private var tabs: some View {
        HStack(spacing: 0) {
            ForEach(LibrarySection.allCases) { tab in
                let selected = model.section == tab
                Button { model.selectSection(tab) } label: {
                    VStack(spacing: 4) {
                        Image(systemName: tab.icon + (selected ? ".fill" : ""))
                            .font(.system(size: 21, weight: selected ? .semibold : .regular))
                        Text(tab.shortName)
                            .font(.caption.weight(selected ? .semibold : .medium))
                            .lineLimit(1)
                            .minimumScaleFactor(0.7)
                    }
                    .foregroundColor(Color(selected ? Ink.accent : Ink.secondary))
                    .padding(.vertical, 9)
                    .frame(maxWidth: .infinity, minHeight: 56)
                    .contentShape(Rectangle())
                }
                .accessibilityAddTraits(selected ? .isSelected : [])
                .accessibilityIdentifier("tab.\(tab.rawValue)")
            }
        }
        .dynamicTypeSize(...DynamicTypeSize.xxxLarge)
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
