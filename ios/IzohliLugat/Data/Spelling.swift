import Foundation

enum Spelling {
    // Mirror Spelling.forms in Android. A match can only be offered as a
    // suggestion after the ordinary search failed and the book verified it.
    static func forms(_ key: String) -> [String] {
        guard (4...60).contains(key.utf8.count),
              key.utf8.allSatisfy({ (97...122).contains($0) || $0 == 39 }) else { return [] }
        func strip(_ text: String, _ endings: [String]) -> String {
            for suffix in endings where text.count >= suffix.count + 2 && text.hasSuffix(suffix) {
                return String(text.dropLast(suffix.count))
            }
            return text
        }
        var words = [String]()
        func add(_ text: String) {
            if text != key && !words.contains(text) { words.append(text) }
        }
        let base = strip(key, ["dagi", "ning", "dan", "ga", "ka", "qa", "da", "ni"])
        let noun = strip(base, ["ingiz", "imiz", "ngiz", "ing", "im", "si", "i", "m"])
        if noun.count >= 5 && noun.hasSuffix("lar") { add(String(noun.dropLast(3))) }
        if noun != base {
            if noun.hasSuffix("g'") { add(String(noun.dropLast(2)) + "q") }
            if noun.hasSuffix("g") { add(String(noun.dropLast()) + "k") }
            let restored = ["shahr": "shahar", "o'g'l": "o'g'il", "burn": "burun",
                            "ko'ngl": "ko'ngil", "o'rn": "o'rin", "og'z": "og'iz"]
            if let full = restored[noun] { add(full) }
        }
        add(noun)
        add(base)
        let participles = ["qqanlar", "qqanim", "qqanda", "qqan", "kkanlar", "kkanim", "kkanda", "kkan"]
        for form in [key, base, noun] {
            if let ending = participles.first(where: { form.count > $0.count && form.hasSuffix($0) }) {
                add(String(form.dropLast(ending.count - 1)) + "moq")
            }
            let verb = strip(form, ["moqchiman", "moqchimiz", "moqchisiz", "yapsiz", "yapman",
                                    "yapmiz", "yapti", "ganlar", "ganim", "ganda", "gan", "dim", "dik",
                                    "ding", "di", "ib"])
            guard verb != form else { continue }
            add(verb + "moq")
            if verb.count >= 4 && verb.hasSuffix("il") { add(String(verb.dropLast(2)) + "moq") }
        }
        return words
    }

    /// Optimal string alignment distance. Adjacent transposed letters cost one edit.
    static func suggest(_ key: String, candidates: [(Int64, String)], maxDistance: Int) throws -> [Int64] {
        let query = Array(key.utf8)
        let width = query.count + maxDistance + 1
        var costs = Array(repeating: 0, count: (query.count + 1) * width)
        for i in 0...query.count { costs[i * width] = i }
        for j in 0..<width { costs[j] = j }

        func distance(_ word: [UInt8]) -> Int {
            guard !word.isEmpty, abs(word.count - query.count) <= maxDistance else { return maxDistance + 1 }
            for i in 1...query.count {
                var lowest = maxDistance + 1
                let row = i * width
                for j in 1...word.count {
                    let change = query[i - 1] == word[j - 1] ? 0 : 1
                    var edits = min(costs[row - width + j - 1] + change,
                                    1 + min(costs[row - width + j], costs[row + j - 1]))
                    if i > 1, j > 1, query[i - 1] == word[j - 2], query[i - 2] == word[j - 1] {
                        edits = min(edits, 1 + costs[row - 2 * width + j - 2])
                    }
                    costs[row + j] = edits
                    lowest = min(lowest, edits)
                }
                if lowest > maxDistance { return lowest }
            }
            return costs[query.count * width + word.count]
        }

        var matches = [(edits: Int, prefix: Int, word: String, id: Int64)]()
        var seen = Set<String>()
        for (id, text) in candidates {
            try Task.checkCancellation()
            let edits = distance(Array(text.utf8))
            guard edits > 0, edits <= maxDistance, seen.insert(text).inserted else { continue }
            matches.append((edits, -key.commonPrefix(with: text).count, text, id))
        }
        return matches.sorted { ($0.edits, $0.prefix, $0.word) < ($1.edits, $1.prefix, $1.word) }
            .prefix(5).map(\.id)
    }
}
