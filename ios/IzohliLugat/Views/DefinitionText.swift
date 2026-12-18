import Foundation

/// Keep the printed numbering. A missing number or a restarted sequence is
/// ambiguous, so only offer a jump list for complete sequences.
struct DefinitionText {
    struct Sense: Identifiable {
        let id: Int
        let range: NSRange
        let preview: String
    }

    let text: String
    let origin: NSRange?
    let senses: [Sense]
    let navigable: Bool

    private static let originPattern = try? NSRegularExpression(pattern: #"^\[[^\]\n]{1,220}\](?= )"#)
    private static let sensePattern = try? NSRegularExpression(
        pattern: #"(?m)^(?:[a-z‘’]{1,6}\. ){0,4}([1-9][0-9]?)[.)](?= )"#
    )

    init(_ definition: String) {
        let range = NSRange(location: 0, length: definition.utf16.count)
        let source = definition as NSString
        // A single space becomes a line break. All text selection and search
        // ranges remain valid in the original, unmodified definition.
        origin = Self.originPattern?.firstMatch(in: definition, range: range)?.range
        if let origin {
            text = source.replacingCharacters(in: NSRange(location: NSMaxRange(origin), length: 1), with: "\n")
        } else {
            text = definition
        }
        let body = text as NSString
        let markers = Self.sensePattern?.matches(in: text, range: range) ?? []
        senses = markers.compactMap { marker in
            let number = marker.range(at: 1)
            guard let id = Int(body.substring(with: number)) else { return nil }
            let token = NSRange(location: number.location, length: number.length + 1)
            let line = body.lineRange(for: token)
            let excerpt = body.substring(with: NSRange(location: token.location,
                                                       length: NSMaxRange(line) - token.location))
                .trimmingCharacters(in: .whitespacesAndNewlines)
            let prefix = excerpt.prefix(95)
            let boundary = prefix.lastIndex(of: " ") ?? prefix.endIndex
            let short = prefix.distance(from: prefix.startIndex, to: boundary) > 4 ? prefix[..<boundary] : prefix
            let preview = excerpt.count <= 96 ? excerpt : String(short) + "…"
            return Sense(id: id, range: token, preview: preview)
        }
        navigable = range.length >= 640 && senses.count >= 3 &&
            senses.enumerated().allSatisfy { index, sense in sense.id == index + 1 }
    }
}
