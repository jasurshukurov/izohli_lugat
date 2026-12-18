package uz.shukurov.izohlilugat.data;

import java.text.Normalizer;
import java.util.Locale;

/**
 * Converts either script into the spelling used by the offline search index.
 * Keep in sync with tools/search_index.py. Display text is never transliterated.
 */
public final class SearchKey {
    private static final String VOWELS = "аеёиоуыэюяўaeiouö";
    private static final String APOSTROPHES = "'`´ʻʼʹʽʾˈ‘’‛′＇ꞌ";
    private static final String INVISIBLE = "\u00ad\u200b\u200c\u200d\u2060\ufeff\u0307";
    private static final String DASHES = "‐‑‒–—―−";

    private SearchKey() {}

    /** Canonical Latin spelling. Uzbek O‘, G‘ and tutuq retain a straight apostrophe. */
    public static String normalize(String input) {
        if (input == null || input.isEmpty()) return "";
        String value = Normalizer.normalize(input, Normalizer.Form.NFC).toLowerCase(Locale.ROOT);
        StringBuilder result = new StringBuilder(value.length());
        boolean space = false;
        char previous = 0;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (INVISIBLE.indexOf(c) >= 0) continue;
            if (Character.isSpaceChar(c) || Character.isWhitespace(c) || c == '\u0085') {
                space = result.length() > 0;
                previous = 0;
                continue;
            }
            if (space) {
                result.append(' ');
                space = false;
            }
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
                    if (VOWELS.indexOf(previous) >= 0 && i + 1 < value.length()
                            && Character.isLetter(value.charAt(i + 1))) result.append('t');
                    result.append('s');
                    break;
                case 'ç':
                case 'ч': result.append("ch"); break;
                case 'ş':
                case 'ш': result.append("sh"); break;
                case 'щ': result.append("shch"); break;
                case 'ъ':
                    if (previous == 0 || VOWELS.indexOf(previous) >= 0
                            || i + 1 == value.length() || "еёюя".indexOf(value.charAt(i + 1)) < 0) {
                        result.append('\'');
                    }
                    break;
                case 'ь':
                    if (i + 1 < value.length() && value.charAt(i + 1) == 'о') result.append('y');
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
                default: result.append(APOSTROPHES.indexOf(c) >= 0 ? '\'' : c);
            }
            previous = c;
        }
        return result.toString().trim();
    }

    /** A fallback for keyboards and queries that omit apostrophes. */
    public static String fold(String input) {
        return normalize(input).replace("'", "");
    }
}
