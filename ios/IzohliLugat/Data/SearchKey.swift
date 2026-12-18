import Foundation

/// Produces the same lookup key as tools/search_index.py. Display text stays intact.
enum SearchKey {
    private static let apostrophes = Set("'`´ʻʼʹʽʾʿˈˊˋ‘’‛′‵＇ꞌ\u{0312}\u{0313}\u{0314}".unicodeScalars)
    private static let outerPunctuation = Set("\"«»“”„‟‹›.,!?;:…。、，；：！？".unicodeScalars)
    private static let stressAndVariation = Set("\u{0300}\u{0301}\u{FE0E}\u{FE0F}".unicodeScalars)
    private static let dashes = Set("‐‑‒–—―−".unicodeScalars)
    private static let vowels = Set("аеёиоуыэюяўaeiouö".unicodeScalars)
    private static let invisible = Set(("\u{AD}\u{0307}\u{034F}\u{061C}\u{200B}\u{200C}\u{200D}\u{200E}\u{200F}"
        + "\u{202A}\u{202B}\u{202C}\u{202D}\u{202E}\u{2060}\u{2066}\u{2067}\u{2068}\u{2069}\u{FEFF}").unicodeScalars)
    private static let transliteration: [Unicode.Scalar: String] = [
        "а": "a", "б": "b", "в": "v", "г": "g", "д": "d", "ё": "yo",
        "ж": "j", "з": "z", "и": "i", "й": "y", "к": "k", "л": "l", "м": "m",
        "н": "n", "о": "o", "п": "p", "р": "r", "с": "s", "т": "t", "у": "u",
        "ф": "f", "х": "x", "ч": "ch", "ш": "sh", "щ": "shch", "ы": "i", "э": "e",
        "ю": "yu", "я": "ya", "ў": "o'", "ғ": "g'", "қ": "q", "ҳ": "h",
        "ı": "i", "ş": "sh", "ç": "ch", "ö": "o'", "ğ": "g'"
    ]

    static func isApostrophe(_ scalar: Unicode.Scalar) -> Bool {
        apostrophes.contains(scalar)
    }

    static func isInvisible(_ scalar: Unicode.Scalar) -> Bool {
        invisible.contains(scalar)
    }

    static func isLetter(_ scalar: Unicode.Scalar) -> Bool {
        switch scalar.properties.generalCategory {
        case .uppercaseLetter, .lowercaseLetter, .titlecaseLetter, .modifierLetter, .otherLetter:
            return !isApostrophe(scalar)
        default: return false
        }
    }

    // Decompose first so a precomposed stressed vowel and a separate accent
    // are treated alike. Keep the breve in ў and the diaeresis in ё.
    private static func searchScalars(_ text: String) -> String.UnicodeScalarView {
        text.decomposedStringWithCanonicalMapping.unicodeScalars.filter {
            !isInvisible($0) && !stressAndVariation.contains($0)
        }
    }

    /// Find keeps punctuation literal, including punctuation at either end.
    static func readerText(_ text: String) -> String {
        String(searchScalars(text)).precomposedStringWithCanonicalMapping
    }

    /// Strip pasted punctuation before transliterating the initial е in «ер».
    /// Preserve internal marks, affix hyphens and the final apostrophe in yog‘.
    static func lookup(_ text: String) -> String {
        let scalars = searchScalars(text)
        var content = scalars[...]
        func outer(_ scalar: Unicode.Scalar) -> Bool {
            scalar.properties.isWhitespace || scalar.properties.generalCategory == .control
                || outerPunctuation.contains(scalar)
        }
        while !content.isEmpty {
            while let first = content.first, outer(first) { content = content.dropFirst() }
            while let last = content.last, outer(last) { content = content.dropLast() }
            // Brackets can be part of a printed alias such as АКС(2).
            guard let first = content.first, let last = content.last, content.prefix(3).count == 3,
                  (first == "(" && last == ")") || (first == "[" && last == "]")
                    || (first == "{" && last == "}") || (isApostrophe(first) && isApostrophe(last))
            else { break }
            content = content.dropFirst().dropLast()
        }
        // Punctuation and isolated soft signs must never become "browse all".
        guard !content.isEmpty else { return normalize(text) }
        let word = String(content)
        let key = normalize(word)
        return key.isEmpty ? word : key
    }

    static func normalize(_ text: String) -> String {
        // Strip formatting before composing letters and looking ahead from ц, ъ and ь.
        let clean = String(text.unicodeScalars.filter { !isInvisible($0) })
        let scalars = Array(clean.precomposedStringWithCanonicalMapping.lowercased().unicodeScalars)
        var result = ""
        var previous: Unicode.Scalar?
        var space = false
        for (index, scalar) in scalars.enumerated() {
            if isInvisible(scalar) { continue } // Lowercasing İ can add a combining dot.
            if scalar.properties.isWhitespace || scalar.properties.generalCategory == .control {
                space = !result.isEmpty
                previous = nil
                continue
            }
            if space { result += " "; space = false }
            let next: Unicode.Scalar? = index + 1 < scalars.count ? scalars[index + 1] : nil
            let replacement = spelling(of: scalar, previous: previous, next: next)
            result += replacement
            previous = replacement == "-" ? "-" : scalar
        }
        return result.trimmingCharacters(in: .whitespacesAndNewlines)
    }

    /// The reader also uses this mapping to keep matches in the displayed spelling.
    static func spelling(of scalar: Unicode.Scalar, previous: Unicode.Scalar?, next: Unicode.Scalar?) -> String {
        let vowel = previous.map(vowels.contains) ?? false
        switch scalar {
        case "е":
            return (previous == nil || vowel || previous == "ъ" || previous == "ь" || previous == "-") ? "ye" : "e"
        case "ц":
            return vowel && next.map(isLetter) == true ? "ts" : "s"
        case "ъ":
            let startsVowel = next.map { "еёюя".unicodeScalars.contains($0) } ?? false
            return previous == nil || vowel || !startsVowel ? "'" : ""
        case "ь":
            return next == "о" ? "y" : ""
        default:
            if isApostrophe(scalar) { return "'" }
            if dashes.contains(scalar) { return "-" }
            return transliteration[scalar] ?? String(scalar)
        }
    }

    static func fold(_ text: String) -> String {
        normalize(text).replacingOccurrences(of: "'", with: "")
    }
}
