package uz.shukurov.izohlilugat;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;

import uz.shukurov.izohlilugat.data.SearchKey;

/** Text offsets must refer to the displayed spelling, even when a query omits apostrophes. */
final class LookupText {
    private static final String MARKS = "'`´ʻʼʹʽʾˈ‘’‛′＇ꞌ";

    private LookupText() {}

    static String selection(CharSequence selected) {
        if (selected == null) return "";
        int end = Math.min(128, selected.length());
        if (end > 0 && Character.isHighSurrogate(selected.charAt(end - 1))) end--;
        String text = Normalizer.normalize(selected.subSequence(0, end), Normalizer.Form.NFC)
                .replaceAll("[\\p{Z}\\p{Cc}\\s]+", " ").trim();
        int first = 0;
        int last = text.length();
        while (first < last && !letterOrDigit(text.charAt(first))) first++;
        // Dictionary affixes such as “bio-” include their adjacent hyphen.
        if (first > 0 && first < last && "-‐‑".indexOf(text.charAt(first - 1)) >= 0) first--;
        boolean quoted = first > 0 && MARKS.indexOf(text.charAt(first - 1)) >= 0;
        while (last > first && !letterOrDigit(text.charAt(last - 1))) {
            if (last > first + 1 && "-‐‑".indexOf(text.charAt(last - 1)) >= 0
                    && letterOrDigit(text.charAt(last - 2))) break;
            // Preserve the mark in “bog‘” and “ruju’”, but strip enclosing single quotes.
            if (MARKS.indexOf(text.charAt(last - 1)) >= 0) {
                if (!quoted && last > first + 1 && letterOrDigit(text.charAt(last - 2))) break;
                quoted = false;
            }
            last--;
        }
        return text.substring(first, last);
    }

    private static boolean letterOrDigit(char c) {
        return Character.isLetterOrDigit(c) && MARKS.indexOf(c) == -1;
    }

    static final class Hit {
        final int start, end;

        Hit(int start, int end) {
            this.start = start;
            this.end = end;
        }
    }

    static List<Hit> matches(String text, String query) {
        List<Hit> matches = new ArrayList<>();
        String needle = SearchKey.fold(query);
        if (needle.isEmpty()) return matches;

        int[] positions = new int[text.length()];
        StringBuilder folded = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = Character.toLowerCase(text.charAt(i));
            if (MARKS.indexOf(c) >= 0) continue;
            if (Character.isWhitespace(c) || Character.isSpaceChar(c)) {
                if (folded.length() > 0 && folded.charAt(folded.length() - 1) == ' ') continue;
                c = ' ';
            }
            if ("‐‑‒–—―−".indexOf(c) >= 0) c = '-';
            positions[folded.length()] = i;
            folded.append(c);
        }
        int index = 0;
        while ((index = folded.indexOf(needle, index)) >= 0) {
            int end = positions[index + needle.length() - 1] + 1;
            if (end < text.length() && MARKS.indexOf(text.charAt(end)) >= 0
                    && ("oOgG".indexOf(text.charAt(end - 1)) >= 0 || end + 1 == text.length()
                    || !letterOrDigit(text.charAt(end + 1)))) end++;
            matches.add(new Hit(positions[index], end));
            index += needle.length();
        }
        return matches;
    }

    static String number(int count) {
        StringBuilder result = new StringBuilder(Integer.toString(count));
        for (int i = result.length() - 3; i > 0; i -= 3) result.insert(i, '\u00a0');
        return result.toString();
    }
}
