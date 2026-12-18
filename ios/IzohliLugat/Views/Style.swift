import SwiftUI

enum Ink {
    private static func color(_ light: Int, _ dark: Int) -> UIColor {
        UIColor { traits in
            let rgb = traits.userInterfaceStyle == .dark ? dark : light
            return UIColor(red: CGFloat(rgb >> 16) / 255, green: CGFloat(rgb >> 8 & 255) / 255,
                           blue: CGFloat(rgb & 255) / 255, alpha: 1)
        }
    }

    // The same gold as the original Android app. Use it for type and icons
    // on dark backgrounds, preserving contrast instead of dimming the gold.
    static let gold = color(0xEDBE2E, 0xEDBE2E)
    static let onGold = color(0x281F0F, 0x281F0F)
    static let header = color(0xEDBE2E, 0x2C2415)
    static let onHeader = color(0x281F0F, 0xEDBE2E)
    static let ornament = color(0x694700, 0xEDBE2E)
    static let paper = color(0xFFFCF5, 0x171611)
    static let surface = color(0xFFFFFF, 0x24221D)
    static let text = color(0x292518, 0xF3EFE6)
    static let heading = color(0x2C2415, 0xFFF8E4)
    static let secondary = color(0x625B4E, 0xCBC3B3)
    static let muted = color(0x766C59, 0xBAAF9A)
    static let line = color(0xE6E0D3, 0x403C33)
    static let accent = color(0x765300, 0xEDBE2E)
    static let onAccent = color(0xFFFFFF, 0x281F0F)
    static let tint = color(0xFFEDAD, 0x51411C)
    static let saved = color(0x906306, 0xEDBE2E)
    static let match = color(0xFFE195, 0x6B4F08)
    static let warning = color(0xAE342F, 0xFFB4A9)

    static func serif(size: CGFloat, style: UIFont.TextStyle, weight: UIFont.Weight = .bold) -> UIFont {
        let font = UIFont.systemFont(ofSize: size, weight: weight)
        let descriptor = font.fontDescriptor.withDesign(.serif) ?? font.fontDescriptor
        return UIFontMetrics(forTextStyle: style).scaledFont(for: UIFont(descriptor: descriptor, size: size))
    }
}

extension LibrarySection {
    var name: String {
        switch self {
        case .dictionary: return "Izohli lug‘at"
        case .favorites: return "Saqlanganlar"
        case .history: return "Tarix"
        }
    }
    var shortName: String {
        switch self {
        case .dictionary: return "Lug‘at"
        case .favorites: return "Saqlangan"
        case .history: return "Tarix"
        }
    }
    var icon: String {
        switch self {
        case .dictionary: return "book"
        case .favorites: return "bookmark"
        case .history: return "clock"
        }
    }
    var placeholder: String {
        switch self {
        case .dictionary: return "Lotin yoki kirillda qidiring"
        case .favorites: return "Saqlanganlardan qidiring"
        case .history: return "Tarixdan qidiring"
        }
    }
}

/// Repeating eight-point tile used in the masthead and the reading view.
struct Tile: Shape {
    var ornament = true

    func path(in rect: CGRect) -> Path {
        var path = Path()
        let radius = min(rect.width, rect.height) * 0.5
        func polygon(_ count: Int, outer: CGFloat, inner: CGFloat) {
            for i in 0..<count {
                let angle = CGFloat(i) * 2 * .pi / CGFloat(count)
                let length = radius * (i.isMultiple(of: 2) ? outer : inner)
                let point = CGPoint(x: rect.midX + cos(angle) * length, y: rect.midY + sin(angle) * length)
                if i == 0 { path.move(to: point) }
                else { path.addLine(to: point) }
            }
            path.closeSubpath()
        }
        polygon(16, outer: 1, inner: 0.7654)
        if ornament {
            polygon(16, outer: 0.72, inner: 0.55)
            polygon(8, outer: 1, inner: 0.31)
            polygon(8, outer: 0.31, inner: 1)
            polygon(8, outer: 0.72, inner: 0.72)
            polygon(16, outer: 0.31, inner: 0.238)
            polygon(8, outer: 0.2, inner: 0.2)
        }
        return path
    }
}

struct TopBackground: View {
    var ornament = true

    var body: some View {
        Color(Ink.header)
            .ignoresSafeArea(.container, edges: [.top, .horizontal])
            .overlay(alignment: .topTrailing) {
                if ornament {
                    Tile().stroke(Color(Ink.ornament).opacity(0.23), lineWidth: 0.9)
                        .frame(width: 152, height: 152)
                        .offset(x: -12, y: -46)
                }
            }
            .allowsHitTesting(false)
    }
}

struct ToolButton: View {
    let symbol: String
    let label: String
    let id: String
    var color = Color(Ink.onHeader)
    var action: () -> Void

    var body: some View {
        Button(action: action) {
            Image(systemName: symbol)
                .font(.system(size: 19, weight: .medium))
                .foregroundColor(color)
                .frame(width: 44, height: 44)
                .contentShape(Rectangle())
        }
        .accessibilityLabel(label)
        .accessibilityIdentifier(id)
    }
}

struct MessageView: View {
    var id = "message"
    let symbol: String
    let title: String
    let explanation: String
    var actionLabel: String?
    var action: (() -> Void)?

    var body: some View {
        GeometryReader { size in
            ScrollView {
                VStack(spacing: 12) {
                    ZStack {
                        Tile(ornament: false).fill(Color(Ink.tint))
                        Tile().stroke(Color(Ink.accent).opacity(0.2), lineWidth: 1)
                        Image(systemName: symbol)
                            .font(.system(size: 43, weight: .medium))
                            .symbolRenderingMode(.palette)
                            .foregroundStyle(Color(Ink.accent), Color(Ink.saved))
                    }
                    .frame(width: 114, height: 114)
                    .padding(.bottom, 6)
                    .accessibilityHidden(true)
                    Text(title)
                        .font(.system(.title2, design: .serif).bold())
                        .foregroundColor(Color(Ink.heading))
                        .accessibilityIdentifier("\(id).title")
                    Text(explanation)
                        .font(.body)
                        .lineSpacing(3)
                        .foregroundColor(Color(Ink.secondary))
                        .frame(maxWidth: 340)
                    if let actionLabel, let action {
                        Button(action: action) {
                            Text(actionLabel)
                                .font(.headline)
                                .foregroundColor(Color(Ink.onAccent))
                                .padding(.horizontal, 20)
                                .frame(minHeight: 46)
                                .padding(.vertical, 2)
                                .background(Color(Ink.accent), in: Capsule())
                        }
                        .accessibilityIdentifier("\(id).action")
                        .padding(.top, 10)
                    }
                }
                .multilineTextAlignment(.center)
                .padding(22)
                .frame(maxWidth: .infinity, minHeight: size.size.height)
            }
        }
    }
}

struct Hairline: View {
    @Environment(\.displayScale) private var scale
    var body: some View { Color(Ink.line).frame(height: 1 / scale) }
}

enum ReadingSize {
    static let standard = 18
    static let range = 14...32

    // Restored preferences can be outside the bounds enforced by the stepper.
    static func bounded(_ value: Int) -> Int {
        min(range.upperBound, max(range.lowerBound, value))
    }
}

enum ReadingTheme: String, CaseIterable {
    case system, light, dark
    var scheme: ColorScheme? {
        switch self {
        case .system: return nil
        case .light: return .light
        case .dark: return .dark
        }
    }
    var title: String {
        switch self {
        case .system: return "Qurilmaga mos"
        case .light: return "Yorug‘"
        case .dark: return "Tungi"
        }
    }
}
