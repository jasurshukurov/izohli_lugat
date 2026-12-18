import SwiftUI

struct SettingsView: View {
    @Environment(\.dismiss) private var dismiss
    @Environment(\.dynamicTypeSize) private var typeSize
    @AppStorage("readingTheme") private var theme = ReadingTheme.system
    @AppStorage("readingSize") private var storedSize = ReadingSize.standard
    @AppStorage("showPreviews") private var showPreviews = true
    @ScaledMetric(relativeTo: .body) private var base: CGFloat = 1

    private var size: Int { ReadingSize.bounded(storedSize) }

    private var sizeBinding: Binding<Int> {
        Binding(get: { size }, set: { storedSize = ReadingSize.bounded($0) })
    }

    var body: some View {
        NavigationView {
            Form {
                Section(header: Text("O‘qish").foregroundColor(Color(Ink.secondary))) {
                    VStack(alignment: .leading, spacing: 8) {
                        if typeSize > .large {
                            Text("Matn o‘lchami").accessibilityHidden(true)
                        }
                        Stepper(value: sizeBinding, in: ReadingSize.range) {
                            HStack {
                                if typeSize <= .large {
                                    Text("Matn o‘lchami")
                                    Spacer(minLength: 0)
                                }
                                Text("\(size)").monospacedDigit().foregroundColor(Color(Ink.secondary))
                                    .accessibilityIdentifier("settings.size")
                            }
                        }
                        .accessibilityLabel("Matn o‘lchami")
                        .accessibilityValue("\(size)")
                        .accessibilityIdentifier("settings.adjust")
                    }
                    Text("Til — xalqning bebaho boyligi.")
                        .font(.system(size: CGFloat(size) * base, design: .serif))
                        .foregroundColor(Color(Ink.text))
                        .lineSpacing(4)
                        .padding(.vertical, 12)
                    if typeSize >= .xxLarge {
                        appearancePicker.pickerStyle(.inline)
                        VStack(alignment: .leading, spacing: 8) {
                            Text("Ro‘yxatda izohlarni ko‘rsatish").accessibilityHidden(true)
                            previewToggle.labelsHidden().frame(minHeight: 44)
                        }
                    } else {
                        appearancePicker
                        previewToggle
                    }
                }
                Section(header: Text("Ilova haqida").foregroundColor(Color(Ink.secondary))) {
                    NavigationLink {
                        PrivacyView()
                    } label: {
                        if typeSize.isAccessibilitySize {
                            Text("Maxfiylik siyosati")
                                .lineLimit(2)
                                .minimumScaleFactor(0.75)
                        } else {
                            Label("Maxfiylik siyosati", systemImage: "hand.raised")
                                .frame(minHeight: 44)
                        }
                    }
                    .accessibilityIdentifier("settings.privacy")
                    Text("Lug‘at internetsiz ishlaydi. Lotin yoki kirill yozuvida qidiring. Masalan, o‘zbek, özbek yoki ўзбек deb yozing.")
                    Text("Izohdagi so‘zni belgilang va uning ma’nosini lug‘atdan qidiring.")
                    Text("Lug‘at so‘zning asosiy shaklini ham taklif qiladi. Masalan, “yozgan” deb qidirsangiz, “yozmoq” so‘zining izohlarini ko‘rasiz.")
                }
                Section(header: Text("Manba").foregroundColor(Color(Ink.secondary))) {
                    Text("“O‘zbek tilining izohli lug‘ati”\n“O‘zbekiston milliy ensiklopediyasi” Davlat ilmiy nashriyoti")
                    credit("Ilova muallifi", "Jasur Shukurov, 2017")
                    credit("Hamkor", "O‘zbekiston yoshlar ittifoqi")
                    if let version = Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String {
                        credit("Ilova versiyasi", version)
                    }
                }
            }
            .navigationTitle("Sozlamalar")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button { dismiss() } label: {
                        Text("Tayyor").font(.body.bold()).foregroundColor(Color(Ink.text)).frame(minHeight: 44)
                    }
                        .accessibilityIdentifier("settings.close")
                }
            }
        }
        .navigationViewStyle(.stack)
    }

    private var appearancePicker: some View {
        Picker("Ko‘rinish", selection: $theme) {
            ForEach(ReadingTheme.allCases, id: \.self) { value in
                Text(value.title).lineLimit(2).minimumScaleFactor(0.75).tag(value)
            }
        }
        .accessibilityIdentifier("settings.theme")
    }

    private var previewToggle: some View {
        Toggle(isOn: $showPreviews) {
            Text("Ro‘yxatda izohlarni ko‘rsatish").fixedSize(horizontal: false, vertical: true)
        }
        .accessibilityIdentifier("settings.previews")
    }

    private func credit(_ heading: String, _ value: String) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(heading).font(.caption).foregroundColor(Color(Ink.secondary))
            Text(value)
        }
        .accessibilityElement(children: .combine)
    }
}

private struct PrivacyView: View {
    var body: some View {
        List {
            Section("Qidiruv") {
                Text("Lug‘at internetsiz ishlaydi. Unda foydalanuvchi hisoblari va reklama yo‘q. Ilova foydalanish statistikasini yig‘maydi va dasturchiga hech qanday ma’lumot yubormaydi.")
                    .accessibilityIdentifier("privacy.offline")
            }
            Section("Saqlash") {
                Text("Xatcho‘plar, ko‘rish tarixi va sozlamalar qurilmangizda saqlanadi. Tarixda siz ko‘rgan so‘nggi 200 ta so‘z qoladi.")
                    .accessibilityIdentifier("privacy.local")
                Text("Ro‘yxatni tozalash uchun “Saqlangan” yoki “Tarix” bo‘limini oching va “Tozalash” tugmasini bosing.")
                Text("Qurilmangiz sozlamalariga qarab, tizim bu ma’lumotlarni zaxira nusxasiga ham qo‘shishi mumkin.")
                    .accessibilityIdentifier("privacy.backup")
            }
            Section("Ulashish") {
                Text("So‘z va izoh faqat siz ulashishni tanlaganingizda boshqa ilovaga uzatiladi. Nusxa olishni tanlasangiz, matn almashuv buferiga joylanadi.")
                    .accessibilityIdentifier("privacy.sharing")
            }
        }
        .listStyle(.insetGrouped)
        .lineSpacing(3)
        .navigationTitle("Maxfiylik siyosati")
        .navigationBarTitleDisplayMode(.inline)
    }
}

struct AlphabetView: View {
    @Environment(\.dismiss) private var dismiss
    let choose: (String) -> Void
    private let letters = "A B D E F G H I J K L M N O P Q R S T U V X Y Z O‘ G‘ Sh Ch".split(separator: " ")
    @ScaledMetric private var minimum: CGFloat = 46

    var body: some View {
        // Let the letters grow with Dynamic Type without scaling the blank
        // space around a single letter to the full height of a text paragraph.
        let tile = min(96, max(46, minimum))
        NavigationView {
            ScrollView {
                LazyVGrid(columns: [GridItem(.adaptive(minimum: tile), spacing: 10)], spacing: 10) {
                    ForEach(letters, id: \.self) { letter in
                        Button {
                            dismiss()
                            choose(String(letter))
                        } label: {
                            Text(String(letter))
                                .font(.system(.title3, design: .serif).bold())
                                .lineLimit(1)
                                .minimumScaleFactor(0.85)
                                .foregroundColor(Color(Ink.heading))
                                .frame(maxWidth: .infinity, minHeight: tile + 6)
                                .background(Color(Ink.tint), in: RoundedRectangle(cornerRadius: 12))
                        }
                        .accessibilityIdentifier("letter.\(letter)")
                    }
                }
                .padding(20)
            }
            .accessibilityIdentifier("alphabet.grid")
            .background(Color(Ink.paper))
            .navigationTitle("Alifbo")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Yopish") { dismiss() }
                }
            }
        }
        .navigationViewStyle(.stack)
    }
}
