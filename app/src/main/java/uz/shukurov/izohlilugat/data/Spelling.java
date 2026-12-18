package uz.shukurov.izohlilugat.data;

import java.util.ArrayList;
import java.util.List;
import java.util.LinkedHashSet;
import java.util.Set;

/** Bounded spelling suggestions, used only after a failed lookup. */
final class Spelling {
    // One layer of case, possession and plural endings in reverse order. These
    // are lookup candidates, never automatic replacements for the user's text.
    private static final String[] CASES = {"dagi", "ning", "dan", "ga", "ka", "qa", "da", "ni"};
    private static final String[] POSSESSIVE = {"ingiz", "imiz", "ngiz", "ing", "im", "si", "i", "m"};
    private static final String[] VERBS = {"moqchiman", "moqchimiz", "moqchisiz", "yapsiz", "yapman",
            "yapmiz", "yapti", "ganlar", "ganim", "ganda", "gan", "dim", "dik", "ding", "di", "ib"};
    private static final String[] PARTICIPLES = {"qqanlar", "qqanim", "qqanda", "qqan",
            "kkanlar", "kkanim", "kkanda", "kkan"};

    private static String strip(String text, String[] suffixes) {
        for (String suffix : suffixes) {
            int n = text.length() - suffix.length();
            if (n >= 2 && text.endsWith(suffix)) return text.substring(0, n);
        }
        return text;
    }

    static List<String> forms(String normalized) {
        Set<String> words = new LinkedHashSet<>();
        if (normalized.length() < 4 || normalized.length() > 60 || !normalized.matches("[a-z']+")) {
            return new ArrayList<>();
        }
        String base = strip(normalized, CASES);
        String noun = strip(base, POSSESSIVE);
        if (noun.length() >= 5 && noun.endsWith("lar")) {
            words.add(noun.substring(0, noun.length() - 3));
        }
        if (!noun.equals(base)) {
            if (noun.endsWith("g'")) words.add(noun.substring(0, noun.length() - 2) + "q");
            if (noun.endsWith("g")) words.add(noun.substring(0, noun.length() - 1) + "k");
            switch (noun) {
                case "shahr": words.add("shahar"); break;
                case "o'g'l": words.add("o'g'il"); break;
                case "burn": words.add("burun"); break;
                case "ko'ngl": words.add("ko'ngil"); break;
                case "o'rn": words.add("o'rin"); break;
                case "og'z": words.add("og'iz"); break;
            }
        }
        words.add(noun);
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
            words.add(verb + "moq");
            if (verb.length() >= 4 && verb.endsWith("il")) {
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
        this.query = query;
        this.limit = limit;
        maxEdits = query.length() < 6 ? 1 : 2;
        // Reuse the score matrix for every candidate, even on a low-memory device.
        cost = new int[query.length() + 1][query.length() + maxEdits + 1];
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
