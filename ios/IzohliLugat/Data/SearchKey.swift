import Foundation

/// Produces the same lookup key as tools/search_index.py. Display text stays intact.
enum SearchKey {
    private static let apostrophes = Set("'`´ʻʼʹʽʾˈ‘’‛′＇ꞌ".unicodeScalars)
    private static let dashes = Set("‐‑‒–—―−".unicodeScalars)
    private static let vowels = Set("аеёиоуыэюяўaeiouö".unicodeScalars)
    private static let invisible = Set("\u{AD}\u{200B}\u{200C}\u{200D}\u{2060}\u{FEFF}\u{0307}".unicodeScalars)
    private static let transliteration: [Unicode.Scalar: String] = [
        "а": "a", "б": "b", "в": "v", "г": "g", "д": "d", "ё": "yo",
        "ж": "j", "з": "z", "и": "i", "й": "y", "к": "k", "л": "l", "м": "m",
        "н": "n", "о": "o", "п": "p", "р": "r", "с": "s", "т": "t", "у": "u",
        "ф": "f", "х": "x", "ч": "ch", "ш": "sh", "щ": "shch", "ы": "i", "э": "e",
        "ю": "yu", "я": "ya", "ў": "o'", "ғ": "g'", "қ": "q", "ҳ": "h",
        "ı": "i", "ş": "sh", "ç": "ch", "ö": "o'", "ğ": "g'"
    ]

    static func normalize(_ text: String) -> String {
        let scalars = Array(text.precomposedStringWithCanonicalMapping.lowercased().unicodeScalars)
        var result = ""
        var previous: Unicode.Scalar?
        var space = false
        for (index, scalar) in scalars.enumerated() {
            if invisible.contains(scalar) { continue }
            if scalar.properties.isWhitespace {
                space = !result.isEmpty
                previous = nil
                continue
            }
            if space { result += " "; space = false }
            let next: Unicode.Scalar? = index + 1 < scalars.count ? scalars[index + 1] : nil
            let vowel = previous.map(vowels.contains) ?? false
            switch scalar {
            case "е":
                result += (previous == nil || vowel || previous == "ъ" || previous == "ь" || previous == "-") ? "ye" : "e"
            case "ц":
                result += vowel && next?.properties.isAlphabetic == true ? "ts" : "s"
            case "ъ":
                let startsVowel = next.map { "еёюя".unicodeScalars.contains($0) } ?? false
                if previous == nil || vowel || !startsVowel { result += "'" }
            case "ь":
                if next == "о" { result += "y" }
            default:
                if apostrophes.contains(scalar) { result += "'" }
                else if dashes.contains(scalar) { result += "-" }
                else if let latin = transliteration[scalar] { result += latin }
                else { result.unicodeScalars.append(scalar) }
            }
            previous = dashes.contains(scalar) ? "-" : scalar
        }
        return result.trimmingCharacters(in: .whitespacesAndNewlines)
    }

    static func fold(_ text: String) -> String {
        normalize(text).replacingOccurrences(of: "'", with: "")
    }
}
