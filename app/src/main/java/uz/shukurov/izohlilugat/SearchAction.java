package uz.shukurov.izohlilugat;

import uz.shukurov.izohlilugat.data.Entry;
import uz.shukurov.izohlilugat.data.SearchKey;

/** Keyboard submissions and spelling suggestions follow the same choice of meaning. */
enum SearchAction {
    KEEP_RESULTS, CHOOSE_MEANING, OPEN;

    static SearchAction forResults(String query, Entry first, Entry second) {
        if (first == null) return KEEP_RESULTS;
        if (second == null) return OPEN;
        if (!SearchKey.fold(first.word).equals(SearchKey.fold(query))) return KEEP_RESULTS;
        return homonyms(first, second) ? CHOOSE_MEANING : OPEN;
    }

    static boolean homonyms(Entry first, Entry second) {
        return first != null && second != null && first.id != second.id
                && SearchKey.normalize(first.word).equals(SearchKey.normalize(second.word));
    }
}
