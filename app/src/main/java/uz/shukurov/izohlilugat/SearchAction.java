package uz.shukurov.izohlilugat;

import uz.shukurov.izohlilugat.data.Entry.Match;
import uz.shukurov.izohlilugat.data.SearchKey;

/** Keyboard submissions and spelling suggestions follow the same choice of meaning. */
enum SearchAction {
    KEEP_RESULTS, CHOOSE_MEANING, OPEN;

    static SearchAction forResults(String query, Match first, Match second) {
        if (first == Match.NONE) return KEEP_RESULTS;
        // With explicit apostrophes, only accept the requested spelling.
        if (first == Match.FOLDED && SearchKey.normalize(query).contains("'")) return KEEP_RESULTS;
        return first == second ? CHOOSE_MEANING : OPEN;
    }
}
