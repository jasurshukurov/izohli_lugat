package uz.shukurov.izohlilugat;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import uz.shukurov.izohlilugat.data.SearchKey;

/** Text offsets must refer to the displayed spelling, even when a query omits apostrophes. */
final class LookupText {
    // Same UTF-16 limit as the search field, including programmatic edits.
    private static final int MAX_QUERY = 128;

    private LookupText() {}

    private static int boundedEnd(CharSequence text) {
        int end = Math.min(MAX_QUERY, text.length());
        return end > 0 && Character.isHighSurrogate(text.charAt(end - 1)) ? end - 1 : end;
    }

    static String selection(CharSequence selected) {
        if (selected == null) return "";
        int end = boundedEnd(selected);
        StringBuilder clean = new StringBuilder(end);
        for (int i = 0; i < end; i++) {
            char c = selected.charAt(i);
            if (!SearchKey.isInvisible(c)) clean.append(c);
        }
        String text = Normalizer.normalize(clean, Normalizer.Form.NFC)
                .replaceAll("[\\p{Z}\\p{Cc}\\s]+", " ").trim();
        int first = 0;
        // NFC can expand a single code point to several code units.
        int last = boundedEnd(text);
        while (first < last && !letterOrDigit(text.charAt(first))) first++;
        // Dictionary affixes such as “bio-” include their adjacent hyphen.
        if (first > 0 && first < last && "-‐‑".indexOf(text.charAt(first - 1)) >= 0) first--;
        boolean quoted = first > 0 && SearchKey.isApostrophe(text.charAt(first - 1));
        int wrapper = first;
        while (last > first && !letterOrDigit(text.charAt(last - 1))) {
            char right = text.charAt(last - 1);
            if (right == ')' || right == ']') {
                int left = text.lastIndexOf(right == ')' ? '(' : '[', wrapper - 1);
                if (left >= 0) {
                    wrapper = left;
                    last--;
                    continue;
                }
                if (hasPrintedSuffix(text, first, last)) break;
            }
            // Some printed aliases end in punctuation (БЕГИМ:, АКС(2), БОРЖОМ[И]).
            // SearchKey.lookup still drops an ordinary colon unless the literal is indexed.
            if (last > first + 1 && "-‐‑:".indexOf(right) >= 0
                    && letterOrDigit(text.charAt(last - 2))) break;
            // Preserve the mark in “bog‘” and “ruju’”, but strip enclosing single quotes.
            if (SearchKey.isApostrophe(right)) {
                if (!quoted && last > first + 1 && letterOrDigit(text.charAt(last - 2))) break;
                quoted = false;
            }
            last--;
        }
        return text.substring(first, last);
    }

    private static boolean hasPrintedSuffix(String text, int first, int end) {
        // Work back through adjacent groups, e.g. БАЛХ(И)(2). An outer
        // bracket around a selection is not attached to a preceding letter.
        int i = end;
        while (i > first && (text.charAt(i - 1) == ')' || text.charAt(i - 1) == ']')) {
            i--;
            char open = text.charAt(i) == ')' ? '(' : '[';
            int contentEnd = i;
            while (i > first && letterOrDigit(text.charAt(i - 1))) i--;
            if (i == contentEnd || i <= first || text.charAt(i - 1) != open) return false;
            i--;
        }
        return i < end && i > first && letterOrDigit(text.charAt(i - 1));
    }

    private static boolean letterOrDigit(char c) {
        return Character.isLetterOrDigit(c) && !SearchKey.isApostrophe(c);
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
        // Keep punctuation literal here even when the dictionary would remove it.
        String needle = SearchKey.fold(SearchKey.withoutStress(query)).trim();
        if (needle.isEmpty()) return matches;

        // A single displayed letter can yield zero (’), one (ö), or several
        // (ş, щ) search characters. Track both ends in the original UTF-16.
        int[] starts = new int[text.length()];
        int[] ends = new int[text.length()];
        StringBuilder folded = new StringBuilder(text.length());
        char previous = 0;
        for (int i = 0; i < text.length();) {
            int start = i;
            char c = text.charAt(i++);
            if (SearchKey.isInvisible(c)) continue;
            int next = nextVisible(text, i);
            int size = folded.length();
            // Strip stress before contextual transliteration. The accented е in
            // ке́ча follows a consonant and yields e.
            String cluster = null;
            if (Character.isHighSurrogate(c) || (c >= 0xC0 && Character.isLetter(c))
                    || combiningAt(text, next) || combiningAt(text, start)) {
                i = start + Character.charCount(text.codePointAt(start));
                next = nextVisible(text, i);
                while (combiningAt(text, next)) {
                    i = next + 1;
                    next = nextVisible(text, i);
                }
                cluster = SearchKey.withoutStress(text.substring(start, i));
                if (cluster.isEmpty()) continue;
                c = cluster.charAt(0);
            }
            if (SearchKey.isApostrophe(c)) {
                // Keep the letter mark in o‘, g‘ and word-final ruju’, but
                // a search for “ma” in “ma’no” should stop before the mark.
                if (size > 0 && letterOrDigit(previous)
                        && (previous == 'o' || previous == 'g' || next == text.length()
                        || !letterOrDigit(text.charAt(next)))) ends[size - 1] = i;
                previous = c;
                continue;
            }
            if (Character.isSpaceChar(c) || Character.isISOControl(c)) {
                previous = 0;
                if (size == 0 || folded.charAt(size - 1) == ' ') continue;
                folded.append(' ');
            } else if (cluster != null && cluster.length() > 1) {
                String replacement = SearchKey.fold(cluster);
                folded.append(replacement);
                previous = replacement.isEmpty() ? 0 : replacement.charAt(replacement.length() - 1);
            } else {
                int after = next < text.length() ? Character.toLowerCase(text.codePointAt(next)) : -1;
                previous = SearchKey.appendLetter(folded, Character.toLowerCase(c), previous, after);
                if (folded.length() > size && folded.charAt(folded.length() - 1) == '\'') {
                    folded.setLength(folded.length() - 1);
                }
            }
            if (folded.length() > starts.length) {
                int capacity = Math.max(folded.length(), starts.length * 2);
                starts = Arrays.copyOf(starts, capacity);
                ends = Arrays.copyOf(ends, capacity);
            }
            for (int j = size; j < folded.length(); j++) {
                starts[j] = start;
                ends[j] = i;
            }
        }
        int index = 0;
        while ((index = folded.indexOf(needle, index)) >= 0) {
            int last = index + needle.length() - 1;
            matches.add(new Hit(starts[index], ends[last]));
            index = last + 1;
            while (index < folded.length() && starts[index] == starts[last]) index++;
        }
        return matches;
    }

    private static int nextVisible(String text, int index) {
        while (index < text.length() && SearchKey.isInvisible(text.charAt(index))) index++;
        return index;
    }

    private static boolean combiningAt(String text, int index) {
        if (index >= text.length()) return false;
        char c = text.charAt(index);
        return c >= 0x0300 && Character.getType(c) == Character.NON_SPACING_MARK
                && !SearchKey.isApostrophe(c);
    }

    static String number(int count) {
        StringBuilder result = new StringBuilder(Integer.toString(count));
        for (int i = result.length() - 3; i > 0; i -= 3) result.insert(i, '\u00a0');
        return result.toString();
    }
}
