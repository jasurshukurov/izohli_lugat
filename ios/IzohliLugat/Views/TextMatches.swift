import Foundation

/// UITextView expects UTF-16 offsets in the original string. Keep a mapping
/// as we fold punctuation and whitespace for searches such as "o'quvchi".
enum TextMatches {
    private static let apostrophes = Set("'`´ʻʼʹʽʾˈ‘’‛′＇ꞌ")
    private static let dashes = Set("‐‑‒–—―−")

    static func ranges(in text: String, for query: String) -> [NSRange] {
        guard !query.isEmpty else { return [] }
        let key = SearchKey.fold(query)
        guard !key.isEmpty else { return [] }
        var starts = [Int]()
        var ends = [Int]()
        var normalized = ""
        let capacity = text.utf8.count
        starts.reserveCapacity(capacity)
        ends.reserveCapacity(capacity)
        normalized.reserveCapacity(capacity)
        var offset = 0
        for original in text {
            let end = offset + original.utf16.count
            defer { offset = end }
            if apostrophes.contains(original) {
                // Include the mark when a match ends at o‘, g‘, or a
                // word-final tutuq belgisi as in qat’ and ruju’.
                if normalized.last?.isLetter == true { ends[ends.count - 1] = end }
                continue
            }
            if original.isWhitespace && normalized.last == " " { continue }
            let letter = original.isWhitespace ? " " : (dashes.contains(original) ? "-" : original.lowercased())
            for _ in letter.utf16 {
                starts.append(offset)
                ends.append(end)
            }
            normalized += letter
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
        }
        return hits
    }
}
