import Foundation

/// UITextView expects UTF-16 offsets in the original string. Track both
/// endpoints when folding letters, punctuation and whitespace for the reader.
enum TextMatches {
    private struct Letter {
        var scalar: Unicode.Scalar
        let start: Int
        var end: Int
    }

    private static func letters(in text: String) -> [Letter] {
        var letters: [Letter] = []
        letters.reserveCapacity(text.utf8.count)
        func append(_ original: Unicode.Scalar, start: Int, end: Int) {
            // Compose decomposed accents without losing the range in the source.
            if original.properties.generalCategory == .nonspacingMark,
               !SearchKey.isApostrophe(original), let base = letters.last {
                let composed = (String(base.scalar) + String(original)).precomposedStringWithCanonicalMapping
                if composed.unicodeScalars.count == 1, let scalar = composed.unicodeScalars.first {
                    letters[letters.count - 1] = Letter(scalar: scalar, start: base.start, end: end)
                    return
                }
            }
            let scalar = original.properties.lowercaseMapping.unicodeScalars.first ?? original
            letters.append(Letter(scalar: scalar, start: start, end: end))
        }
        var offset = 0
        for original in text.unicodeScalars {
            let start = offset
            offset += original.utf16.count
            if SearchKey.isInvisible(original) { continue }
            if original.isASCII || SearchKey.isApostrophe(original) {
                append(original, start: start, end: offset)
                continue
            }
            let filtered = SearchKey.readerText(String(original))
            if filtered.isEmpty, !letters.isEmpty {
                // Include a trailing stress mark or selector in the highlight.
                letters[letters.count - 1].end = offset
            }
            for scalar in filtered.unicodeScalars { append(scalar, start: start, end: offset) }
        }
        return letters
    }

    static func ranges(in text: String, for query: String) -> [NSRange] {
        guard !query.isEmpty else { return [] }
        let key = SearchKey.fold(SearchKey.readerText(query)).trimmingCharacters(in: .whitespacesAndNewlines)
        guard !key.isEmpty else { return [] }
        let letters = letters(in: text)
        var starts = [Int]()
        var ends = [Int]()
        var normalized = ""
        let capacity = text.utf8.count
        starts.reserveCapacity(capacity)
        ends.reserveCapacity(capacity)
        normalized.reserveCapacity(capacity)
        var previous: Unicode.Scalar?
        for (index, letter) in letters.enumerated() {
            let scalar = letter.scalar
            let next = index + 1 < letters.count ? letters[index + 1].scalar : nil
            if SearchKey.isApostrophe(scalar) {
                // Keep the mark in o‘, g‘ and word-final ruju’, but a search
                // for “ma” in “ma’no” should stop before the mark.
                if let previous, SearchKey.isLetter(previous), !ends.isEmpty,
                   previous == "o" || previous == "g" || next.map(SearchKey.isLetter) != true {
                    ends[ends.count - 1] = letter.end
                }
                previous = scalar
                continue
            }
            let replacement: String
            if scalar.properties.isWhitespace || scalar.properties.generalCategory == .control {
                previous = nil
                if normalized.isEmpty || normalized.last == " " { continue }
                replacement = " "
            } else {
                let value = SearchKey.spelling(of: scalar, previous: previous, next: next)
                previous = value == "-" ? "-" : scalar
                replacement = value.hasSuffix("'") ? String(value.dropLast()) : value
            }
            for _ in replacement.utf16 {
                starts.append(letter.start)
                ends.append(letter.end)
            }
            normalized += replacement
        }

        var hits: [NSRange] = []
        let source = normalized as NSString
        var cursor = 0
        while cursor < source.length {
            let range = source.range(of: key, options: .literal,
                                     range: NSRange(location: cursor, length: source.length - cursor))
            if range.location == NSNotFound { break }
            cursor = NSMaxRange(range)
            let start = starts[range.location]
            hits.append(NSRange(location: start, length: ends[cursor - 1] - start))
            while cursor < starts.count && starts[cursor] == starts[cursor - 1] { cursor += 1 }
        }
        return hits
    }
}
