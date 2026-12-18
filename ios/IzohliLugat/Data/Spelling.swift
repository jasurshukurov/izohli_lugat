import Foundation

enum Spelling {
    private static let restored = [
        "shahr": "shahar", "ogl": "o'g'il", "burn": "burun", "kongl": "ko'ngil",
        "orn": "o'rin", "ogz": "og'iz", "singl": "singil", "qorn": "qorin",
        "boyn": "bo'yin", "bagr": "bag'ir", "hiss": "his", "haqq": "haq"
    ]

    // Restrict present forms to verified bases. A general -adi rule makes
    // qaradi point at qarmoq, a fishing hook. Keep ota out for otamiz.
    private static let presentBases: Set<String> = [
        "ayta", "bera", "bila", "bora", "bo'la", "chiqa", "dey", "eshita", "gapira", "gaplasha",
        "icha", "ishlay", "kela", "keta", "kira", "ko'ra", "kuta", "ola", "o'la", "o'qiy",
        "o'rgana", "o'rgata", "o'ta", "o'ylay", "qila", "qayta", "qola", "qo'ya", "seva",
        "so'ray", "topa", "tura", "tushuna", "uchray", "xohlay", "yashay", "yey", "yoza", "yura"
    ]
    private static let unmarkedPresentBases: Set<String> = [
        "bola", "kora", "oqiy", "organa", "orgata", "oylay", "qoya", "soray"
    ]

    private static let person = ["dilar", "man", "san", "miz", "siz", "di"]

    private static func strip(_ text: String, _ endings: [String]) -> String {
        for suffix in endings where text.count >= suffix.count + 2 && text.hasSuffix(suffix) {
            return String(text.dropLast(suffix.count))
        }
        return text
    }

    // An omitted mark can produce a noun (bola-miz). Only fully spelled
    // present forms qualify for promotion alongside literal hits.
    static func presentInfinitive(_ key: String) -> String? {
        guard (5...60).contains(key.utf8.count) else { return nil }
        let base = strip(key, person)
        guard base != key, presentBases.contains(base) else { return nil }
        // bor-a-man and o‘qi-y-man lose the final linking letter.
        return String(base.dropLast()) + "moq"
    }

    // Mirror Spelling.forms in Android for suggestions after a failed lookup.
    static func forms(_ key: String) -> [String] {
        guard (4...60).contains(key.utf8.count),
              key.first != "'",
              key.utf8.allSatisfy({ (97...122).contains($0) || $0 == 39 }) else { return [] }
        func possessiveStem(_ text: String) -> String {
            let endings = ["ingiz", "imiz", "ngiz", "ing", "miz", "im", "si", "ng", "i", "m"]
            for ending in endings where text.count >= ending.count + 2 && text.hasSuffix(ending) {
                let stem = text.dropLast(ending.count)
                // -si, -m, -ng, -miz, -ngiz follow vowels. Also keep vodiy-si,
                // but retain the final consonants in dars-i and ism.
                if ending.first == "i" || stem.last.map({ "aeiou".contains($0) }) == true
                    || stem.hasSuffix("o'") || (ending == "si" && stem.hasSuffix("iy")) {
                    return String(stem)
                }
            }
            return text
        }
        var words = [String]()
        func add(_ text: String) {
            if text != key && !words.contains(text) { words.append(text) }
        }
        func restoreStem(_ stem: String) {
            if let full = restored[stem.replacingOccurrences(of: "'", with: "")] { add(full) }
        }
        if let verb = presentInfinitive(key) { return [verb] }
        let present = strip(key, person)
        if present != key, unmarkedPresentBases.contains(present) {
            add(String(present.dropLast()) + "moq")
        }
        let base = strip(key, ["dagi", "ning", "dan", "ga", "ka", "qa", "da", "ni"])
        let noun = possessiveStem(base)
        // The n in -ni or -ning may belong to the stem (burn-i, kun-ing).
        let mayEndInN = key != base && (key.hasSuffix("ni") || key.hasSuffix("ning"))
        if mayEndInN { restoreStem(base + "n") }
        if noun.count >= 5 && noun.hasSuffix("lar") { add(String(noun.dropLast(3))) }
        if noun != base {
            restoreStem(noun)
            if noun.hasSuffix("g'") {
                add(noun) // tog‘im
                add(String(noun.dropLast(2)) + "q")
            } else if noun.hasSuffix("g") {
                add(String(noun.dropLast()) + "k")
                add(String(noun.dropLast()) + "q") // qishlogim
            }
            if base.hasSuffix("m") || base.hasSuffix("ng") { add(base) } // qalam-ni, tong-ni
        }
        add(noun)
        // Both aso-si and asos-i, or -im and i-m (ishchi-m), are possible.
        if base.hasSuffix("si") && noun.count + 2 == base.count {
            add(String(base.dropLast()))
        } else if base.count > noun.count + 1 && base.hasPrefix(noun + "i") && !noun.hasSuffix("lar") {
            add(noun + "i")
        }
        if mayEndInN, let last = base.last, "aeiou".contains(last) { add(base + "n") }
        add(base)
        let participles = ["qqanlar", "qqanim", "qqanda", "qqan", "kkanlar", "kkanim", "kkanda", "kkan"]
        for form in [key, base, noun] {
            if let ending = participles.first(where: { form.count > $0.count && form.hasSuffix($0) }) {
                add(String(form.dropLast(ending.count - 1)) + "moq")
            }
            var verb = strip(form, ["moqchiman", "moqchimiz", "moqchisiz", "moqchilar", "moqchi",
                                    "mayman", "maymiz", "maysiz", "yapsiz", "yapman", "yapmiz", "yapti",
                                    "ganlar", "ganim", "ganda", "gan", "dim", "dik", "ding", "di", "ib"])
            guard verb != form else { continue }
            // o‘qi-yotgan, ishla-yotgan, kel-ayotgan and kel-ayotib.
            let ending = form.dropFirst(verb.count)
            let progressive = verb.count >= 5 && verb.hasSuffix("yot")
                && (ending.hasPrefix("gan") || ending == "ib")
                && verb.dropLast(3).last.map { "aeiou".contains($0) } == true
            if progressive { verb.removeLast(3) }
            add(verb + "moq")
            // Keep both tom-ayotgan and ishla-ma-yotgan possible. The book
            // also distinguishes jilmay-di from the negative kel-may-di.
            let ongoing = progressive || ending.hasPrefix("yap")
            if ongoing && verb.count >= 3 && verb.hasSuffix("a") {
                add(String(verb.dropLast()) + "moq")
            }
            let negative = verb.hasSuffix("ma")
                && (ongoing || ending.hasPrefix("gan") || ending.hasPrefix("di"))
            if verb.count >= 5 && verb.hasSuffix("may") && ending == "di" {
                add(String(verb.dropLast(3)) + "moq")
            } else if verb.count >= 4 && (verb.hasSuffix("il") || negative) {
                add(String(verb.dropLast(2)) + "moq")
            }
        }
        return words
    }

    /// Optimal string alignment distance. Adjacent transposed letters cost one edit.
    static func suggest(_ key: String, candidates: [(Int64, String)], maxDistance: Int) throws -> [Int64] {
        // Guard the closed loop ranges and matrix dimensions even for direct callers.
        guard (3...48).contains(key.utf8.count), (1...2).contains(maxDistance),
              key.utf8.allSatisfy({ (97...122).contains($0) || $0 == 45 }) else { return [] }
        let query = Array(key.utf8)
        let width = query.count + maxDistance + 1
        var costs = Array(repeating: 0, count: (query.count + 1) * width)
        for i in 0...query.count { costs[i * width] = i }
        for j in 0..<width { costs[j] = j }

        func distance(_ word: [UInt8]) -> Int {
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
        for (id, text) in candidates {
            try Task.checkCancellation()
            guard abs(text.utf8.count - query.count) <= maxDistance else { continue }
            let edits = distance(Array(text.utf8))
            guard edits > 0, edits <= maxDistance, !matches.contains(where: { $0.word == text }) else { continue }
            let prefix = -key.commonPrefix(with: text).count
            let position = matches.firstIndex {
                (edits, prefix, text) < ($0.edits, $0.prefix, $0.word)
            } ?? matches.count
            if position < 5 {
                matches.insert((edits, prefix, text, id), at: position)
                if matches.count > 5 { matches.removeLast() }
            }
        }
        return matches.map(\.id)
    }
}
