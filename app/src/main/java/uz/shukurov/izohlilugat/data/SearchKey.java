package uz.shukurov.izohlilugat.data;

import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Converts either script into the spelling used by the offline search index.
 * Keep in sync with tools/search_index.py. Display text is never transliterated.
 */
public final class SearchKey {
    private static final String VOWELS = "аеёиоуыэюяўaeiouö";
    private static final String APOSTROPHES = "'`´ʻʼʹʽʾʿˈˊˋ‘’‛′‵＇ꞌ\u0312\u0313\u0314";
    private static final String INVISIBLE = "\u00ad\u0307\u034f\u061c\u200b\u200c\u200d\u200e\u200f"
            + "\u202a\u202b\u202c\u202d\u202e\u2060\u2066\u2067\u2068\u2069\ufeff";
    private static final Pattern FORMATTING = Pattern.compile("[" + INVISIBLE + "]");
    private static final String DASHES = "‐‑‒–—―−";

    private static final String OUTER_PUNCTUATION = "\"«»“”„‟‹›.,!?;:…。、，；：！？";
    private static final Pattern STRESS_AND_VARIATION = Pattern.compile("[\u0300\u0301\ufe0e\ufe0f]");

    private SearchKey() {}

    public static boolean isApostrophe(char c) {
        return APOSTROPHES.indexOf(c) >= 0;
    }

    public static boolean isInvisible(char c) {
        return INVISIBLE.indexOf(c) >= 0;
    }

    /** Ignore pasted stress and emoji presentation marks while retaining Uzbek letters. */
    public static String withoutStress(String input) {
        if (input == null || input.isEmpty()) return "";
        String clean = FORMATTING.matcher(input).replaceAll("");
        String unstressed = STRESS_AND_VARIATION.matcher(
                Normalizer.normalize(clean, Normalizer.Form.NFD)).replaceAll("");
        return Normalizer.normalize(unstressed, Normalizer.Form.NFC);
    }

    /**
     * Clean pasted search text before transliteration. In particular, the first
     * е in «ер» must still become ye. Keep punctuation inside the word, affix
     * hyphens and unpaired apostrophes such as the last mark in yog‘.
     */
    public static String lookup(String input) {
        if (input == null || input.isEmpty()) return "";
        String text = withoutStress(input);
        int first = 0, end = text.length();
        while (first < end) {
            while (first < end && outer(text.charAt(first))) first++;
            while (end > first && outer(text.charAt(end - 1))) end--;
            if (end - first < 3) break;
            // Brackets can be part of a printed alias such as АКС(2).
            char left = text.charAt(first), right = text.charAt(end - 1);
            boolean wrapped = (left == '(' && right == ')') || (left == '[' && right == ']')
                    || (left == '{' && right == '}') || (isApostrophe(left) && isApostrophe(right));
            if (!wrapped) break;
            first++;
            end--;
        }
        // A punctuation-only query is literal. Never turn it into "browse all".
        if (first == end) return normalize(input);
        String content = text.substring(first, end);
        String key = normalize(content);
        // An isolated Cyrillic soft sign produces no transliteration.
        return key.isEmpty() ? content : key;
    }

    private static boolean outer(char c) {
        return Character.isSpaceChar(c) || Character.isISOControl(c)
                || OUTER_PUNCTUATION.indexOf(c) >= 0;
    }

    /** Canonical Latin spelling. Uzbek O‘, G‘ and tutuq retain a straight apostrophe. */
    public static String normalize(String input) {
        if (input == null || input.isEmpty()) return "";
        // A pasted formatting mark can split a decomposed letter or hide the
        // next letter from rules for ц, ъ and ь. Remove it before composing.
        String clean = FORMATTING.matcher(input).replaceAll("");
        String value = Normalizer.normalize(clean, Normalizer.Form.NFC).toLowerCase(Locale.ROOT);
        StringBuilder result = new StringBuilder(value.length());
        boolean space = false;
        char previous = 0;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (isInvisible(c)) continue; // Lowercasing İ can add a combining dot.
            if (Character.isSpaceChar(c) || Character.isISOControl(c)) {
                space = result.length() > 0;
                previous = 0;
                continue;
            }
            if (space) {
                result.append(' ');
                space = false;
            }
            int next = i + 1 < value.length() ? value.codePointAt(i + 1) : -1;
            previous = appendLetter(result, c, previous, next);
        }
        return result.toString().trim();
    }

    /**
     * Append a lowercase, non-space character in context. The reader uses the
     * same rules while recording which displayed characters produced the key.
     * Return the character to use as previous context for the following letter.
     */
    public static char appendLetter(StringBuilder result, char c, char previous, int next) {
        if (DASHES.indexOf(c) >= 0) c = '-';
        switch (c) {
            case 'а': result.append('a'); break;
            case 'б': result.append('b'); break;
            case 'в': result.append('v'); break;
            case 'г': result.append('g'); break;
            case 'д': result.append('d'); break;
            case 'е':
                if (previous == 0 || VOWELS.indexOf(previous) >= 0 || "ъь-".indexOf(previous) >= 0) {
                    result.append('y');
                }
                result.append('e');
                break;
            case 'ё': result.append("yo"); break;
            case 'ж': result.append('j'); break;
            case 'з': result.append('z'); break;
            case 'и':
            case 'ы':
            case 'ı': result.append('i'); break;
            case 'й': result.append('y'); break;
            case 'к': result.append('k'); break;
            case 'л': result.append('l'); break;
            case 'м': result.append('m'); break;
            case 'н': result.append('n'); break;
            case 'о': result.append('o'); break;
            case 'п': result.append('p'); break;
            case 'р': result.append('r'); break;
            case 'с': result.append('s'); break;
            case 'т': result.append('t'); break;
            case 'у': result.append('u'); break;
            case 'ф': result.append('f'); break;
            case 'х': result.append('x'); break;
            case 'ц':
                if (VOWELS.indexOf(previous) >= 0 && Character.isLetter(next)
                        && (next > Character.MAX_VALUE || !isApostrophe((char) next))) result.append('t');
                result.append('s');
                break;
            case 'ç':
            case 'ч': result.append("ch"); break;
            case 'ş':
            case 'ш': result.append("sh"); break;
            case 'щ': result.append("shch"); break;
            case 'ъ':
                if (previous == 0 || VOWELS.indexOf(previous) >= 0
                        || "еёюя".indexOf(next) < 0) {
                    result.append('\'');
                }
                break;
            case 'ь':
                if (next == 'о') result.append('y');
                break;
            case 'э': result.append('e'); break;
            case 'ю': result.append("yu"); break;
            case 'я': result.append("ya"); break;
            case 'ö':
            case 'ў': result.append("o'"); break;
            case 'ğ':
            case 'ғ': result.append("g'"); break;
            case 'қ': result.append('q'); break;
            case 'ҳ': result.append('h'); break;
            default: result.append(isApostrophe(c) ? '\'' : c);
        }
        return c;
    }

    /** A fallback for keyboards and queries that omit apostrophes. */
    public static String fold(String input) {
        return normalize(input).replace("'", "");
    }
}
