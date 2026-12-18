package uz.shukurov.izohlilugat.data;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Verified present-tense roots and bounded suggestions after a failed lookup. */
final class Spelling {
    // One layer of case, possession and plural endings in reverse order. These
    // are lookup candidates, never automatic replacements for the user's text.
    private static final String[] CASES = {"dagi", "ning", "dan", "ga", "ka", "qa", "da", "ni"};
    private static final String[] POSSESSIVE =
            {"ingiz", "imiz", "ngiz", "ing", "miz", "im", "si", "ng", "i", "m"};
    private static final String[] VERBS = {"moqchiman", "moqchimiz", "moqchisiz", "moqchilar", "moqchi",
            "mayman", "maymiz", "maysiz", "yapsiz", "yapman", "yapmiz", "yapti",
            "ganlar", "ganim", "ganda", "gan", "dim", "dik", "ding", "di", "ib"};
    private static final String[] PARTICIPLES = {"qqanlar", "qqanim", "qqanda", "qqan",
            "kkanlar", "kkanim", "kkanda", "kkan"};

    // Only verified present-tense bases. A general -adi rule would turn
    // qaradi (qaramoq) into qarmoq, a fishing hook. Keep ota out of this
    // list so otamiz keeps its possessive reading.
    private static final List<String> PRESENT = Arrays.asList(
            "ayta", "bera", "bila", "bora", "bo'la", "chiqa", "dey", "eshita", "gapira", "gaplasha",
            "icha", "ishlay", "kela", "keta", "kira", "ko'ra", "kuta", "ola", "o'la", "o'qiy",
            "o'rgana", "o'rgata", "o'ta", "o'ylay", "qila", "qayta", "qola", "qo'ya", "seva",
            "so'ray", "topa", "tura", "tushuna", "uchray", "xohlay", "yashay", "yey", "yoza", "yura");
    private static final List<String> UNMARKED_PRESENT = Arrays.asList(
            "bola", "kora", "oqiy", "organa", "orgata", "oylay", "qoya", "soray");
    private static final String[] PERSON = {"dilar", "man", "san", "miz", "siz", "di"};

    private static String strip(String text, String[] suffixes) {
        for (String suffix : suffixes) {
            int n = text.length() - suffix.length();
            if (n >= 2 && text.endsWith(suffix)) return text.substring(0, n);
        }
        return text;
    }

    // Missing apostrophes can create legitimate nouns (bola-miz), so only
    // fully spelled present forms qualify for promotion beside literal hits.
    static String presentInfinitive(String key) {
        if (key.length() < 5 || key.length() > 60) return null;
        String base = strip(key, PERSON);
        if (base.equals(key) || !PRESENT.contains(base)) return null;
        // bor-a-man and o‘qi-y-man both lose the final linking letter.
        return base.substring(0, base.length() - 1) + "moq";
    }

    private static String possessiveStem(String text) {
        for (String suffix : POSSESSIVE) {
            int n = text.length() - suffix.length();
            if (n < 2 || !text.endsWith(suffix)) continue;
            // -si, -m, -ng, -miz, -ngiz follow vowels. Also keep vodiy-si,
            // but retain the final consonants in dars-i and ism.
            String stem = text.substring(0, n);
            if (suffix.charAt(0) == 'i' || "aeiou".indexOf(stem.charAt(n - 1)) >= 0
                    || stem.endsWith("o'") || (suffix.equals("si") && stem.endsWith("iy"))) {
                return stem;
            }
        }
        return text;
    }

    private static void restoreStem(Set<String> words, String stem) {
        switch (stem.replace("'", "")) {
            case "shahr": words.add("shahar"); break;
            case "ogl": words.add("o'g'il"); break;
            case "burn": words.add("burun"); break;
            case "kongl": words.add("ko'ngil"); break;
            case "orn": words.add("o'rin"); break;
            case "ogz": words.add("og'iz"); break;
            case "singl": words.add("singil"); break;
            case "qorn": words.add("qorin"); break;
            case "boyn": words.add("bo'yin"); break;
            case "bagr": words.add("bag'ir"); break;
            case "hiss": words.add("his"); break;
            case "haqq": words.add("haq"); break;
        }
    }

    static List<String> forms(String normalized) {
        Set<String> words = new LinkedHashSet<>();
        if (normalized == null || normalized.length() < 4 || normalized.length() > 60
                || !normalized.matches("[a-z][a-z']+")) {
            return new ArrayList<>();
        }
        String infinitive = presentInfinitive(normalized);
        if (infinitive != null) return Collections.singletonList(infinitive);
        String present = strip(normalized, PERSON);
        if (!present.equals(normalized) && UNMARKED_PRESENT.contains(present)) {
            words.add(present.substring(0, present.length() - 1) + "moq");
        }
        String base = strip(normalized, CASES);
        String noun = possessiveStem(base);
        // The n in -ni or -ning may belong to the stem (burn-i, kun-ing).
        boolean mayEndInN = !normalized.equals(base)
                && (normalized.endsWith("ni") || normalized.endsWith("ning"));
        if (mayEndInN) restoreStem(words, base + "n");
        if (noun.length() >= 5 && noun.endsWith("lar")) {
            words.add(noun.substring(0, noun.length() - 3));
        }
        if (!noun.equals(base)) {
            restoreStem(words, noun);
            // Prefer a real stem ending in g‘ (tog‘im), then try a voiced q/k.
            if (noun.endsWith("g'")) {
                words.add(noun);
                words.add(noun.substring(0, noun.length() - 2) + "q");
            } else if (noun.endsWith("g")) {
                String stem = noun.substring(0, noun.length() - 1);
                words.add(stem + "k");
                words.add(stem + "q"); // qishlogim typed without an apostrophe
            }
            // Preserve the intact noun in qalam-ni, olim-ning and tong-ni.
            if (base.endsWith("m") || base.endsWith("ng")) words.add(base);
        }
        words.add(noun);
        // Both aso-si and asos-i, or -im and i-m (ishchi-m), are possible.
        if (base.endsWith("si") && noun.length() + 2 == base.length()) {
            words.add(base.substring(0, base.length() - 1));
        } else if (base.length() > noun.length() + 1 && base.charAt(noun.length()) == 'i'
                && !noun.endsWith("lar")) {
            words.add(noun + "i");
        }
        if (mayEndInN && "aeiou".indexOf(base.charAt(base.length() - 1)) >= 0) {
            words.add(base + "n");
        }
        words.add(base);
        words.remove(normalized);
        for (String form : new String[]{normalized, base, noun}) {
            // -gan becomes -qan after q and -kan after k. Keep the first consonant of the pair.
            for (String ending : PARTICIPLES) {
                if (form.length() > ending.length() && form.endsWith(ending)) {
                    words.add(form.substring(0, form.length() - ending.length() + 1) + "moq");
                    break;
                }
            }
            String verb = strip(form, VERBS);
            if (verb.equals(form)) continue;
            // o‘qi-yotgan, ishla-yotgan, kel-ayotgan and kel-ayotib.
            String ending = form.substring(verb.length());
            boolean progressive = verb.length() >= 5 && verb.endsWith("yot")
                    && (ending.startsWith("gan") || ending.equals("ib"))
                    && "aeiou".indexOf(verb.charAt(verb.length() - 4)) >= 0;
            if (progressive) verb = verb.substring(0, verb.length() - 3);
            words.add(verb + "moq");
            // Keep both tom-ayotgan and ishla-ma-yotgan possible. The book
            // also distinguishes jilmay-di from the negative kel-may-di.
            boolean ongoing = progressive || ending.startsWith("yap");
            if (ongoing && verb.length() >= 3 && verb.endsWith("a")) {
                words.add(verb.substring(0, verb.length() - 1) + "moq");
            }
            boolean negative = verb.endsWith("ma")
                    && (ongoing || ending.startsWith("gan") || ending.startsWith("di"));
            if (verb.length() >= 5 && verb.endsWith("may") && ending.equals("di")) {
                words.add(verb.substring(0, verb.length() - 3) + "moq");
            } else if (verb.length() >= 4 && (verb.endsWith("il") || negative)) {
                words.add(verb.substring(0, verb.length() - 2) + "moq");
            }
        }
        return new ArrayList<>(words);
    }

    private final String query;
    private final int limit;
    private final int[][] cost;
    private final List<Match> best = new ArrayList<>();
    final int maxEdits;

    Spelling(String query, int limit) {
        // Bound the matrix at the allocation site as well as at the SQL boundary.
        this.query = query != null && query.length() >= 3 && query.length() <= 48
                && query.matches("[a-z-]+") ? query : "";
        this.limit = this.query.isEmpty() ? 0 : limit;
        maxEdits = this.query.length() < 6 ? 1 : 2;
        // Reuse the score matrix for every candidate, even on a low-memory device.
        cost = new int[this.query.length() + 1][this.query.length() + maxEdits + 1];
        for (int i = 0; i < cost.length; i++) cost[i][0] = i;
        for (int j = 0; j < cost[0].length; j++) cost[0][j] = j;
    }

    // Optimal string alignment distance. An adjacent keyboard transposition is one edit.
    private int distance(String word) {
        if (Math.abs(query.length() - word.length()) > maxEdits) return maxEdits + 1;
        for (int i = 1; i <= query.length(); i++) {
            int lowest = maxEdits + 1;
            for (int j = 1; j <= word.length(); j++) {
                int replace = query.charAt(i - 1) == word.charAt(j - 1) ? 0 : 1;
                int edits = Math.min(cost[i - 1][j - 1] + replace,
                        1 + Math.min(cost[i][j - 1], cost[i - 1][j]));
                if (i > 1 && j > 1 && query.charAt(i - 1) == word.charAt(j - 2)
                        && query.charAt(i - 2) == word.charAt(j - 1)) {
                    edits = Math.min(edits, 1 + cost[i - 2][j - 2]);
                }
                cost[i][j] = edits;
                lowest = Math.min(lowest, edits);
            }
            if (lowest > maxEdits) return lowest;
        }
        return cost[query.length()][word.length()];
    }

    void offer(long id, String word) {
        if (limit <= 0 || word == null || word.isEmpty()) return;
        int edits = distance(word);
        if (edits > maxEdits || edits == 0) return;
        int prefix = 0;
        while (prefix < query.length() && prefix < word.length()
                && query.charAt(prefix) == word.charAt(prefix)) prefix++;
        Match candidate = new Match(id, word, edits, prefix);
        int position = 0;
        for (Match item : best) {
            if (item.word.equals(word)) return;
            if (item.compareTo(candidate) < 0) position++;
        }
        if (position < limit) {
            best.add(position, candidate);
            if (best.size() > limit) best.remove(limit);
        }
    }

    List<Long> ids() {
        List<Long> ids = new ArrayList<>(best.size());
        for (Match match : best) ids.add(match.id);
        return ids;
    }

    private static final class Match implements Comparable<Match> {
        final long id;
        final String word;
        final int edits;
        final int prefix;

        Match(long id, String word, int edits, int prefix) {
            this.id = id;
            this.word = word;
            this.edits = edits;
            this.prefix = prefix;
        }

        @Override public int compareTo(Match other) {
            if (edits != other.edits) return Integer.compare(edits, other.edits);
            if (prefix != other.prefix) return Integer.compare(other.prefix, prefix);
            return word.compareTo(other.word);
        }
    }
}
