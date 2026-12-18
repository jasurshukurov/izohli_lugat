package uz.shukurov.izohlilugat;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static uz.shukurov.izohlilugat.SearchAction.CHOOSE_MEANING;
import static uz.shukurov.izohlilugat.SearchAction.KEEP_RESULTS;
import static uz.shukurov.izohlilugat.SearchAction.OPEN;
import static uz.shukurov.izohlilugat.data.Entry.Match.EXACT;
import static uz.shukurov.izohlilugat.data.Entry.Match.FOLDED;
import static uz.shukurov.izohlilugat.data.Entry.Match.NONE;

public final class SearchActionTest {
    @Test public void severalExactMeaningsKeepTheChoiceVisible() {
        assertEquals(CHOOSE_MEANING, SearchAction.forResults("yozmoq", EXACT, EXACT));
        assertEquals(CHOOSE_MEANING, SearchAction.forResults("ёзмоқ", EXACT, EXACT));
        assertEquals(CHOOSE_MEANING, SearchAction.forResults("ot", EXACT, EXACT));
    }

    @Test public void prefixesAndSubstringsNeverChooseAnEntryOrAddHistory() {
        assertEquals(KEEP_RESULTS, SearchAction.forResults("kitobx", NONE, NONE));
        assertEquals(KEEP_RESULTS, SearchAction.forResults("kitobdo", NONE, NONE));
        assertEquals(KEEP_RESULTS, SearchAction.forResults("itobdo", NONE, NONE));
        assertEquals(OPEN, SearchAction.forResults("kitob", EXACT, NONE));
    }

    @Test public void exactWordsAndAliasesBeatApostropheFreeAlternatives() {
        assertEquals(OPEN, SearchAction.forResults("sher", EXACT, FOLDED));
        assertEquals(OPEN, SearchAction.forResults("she’r", EXACT, FOLDED));
        assertEquals(OPEN, SearchAction.forResults("o‘g‘irlik", EXACT, FOLDED));
        assertEquals(OPEN, SearchAction.forResults("sog‘liq", EXACT, NONE));
    }

    @Test public void missingApostrophesMayBeInferredOnlyForAnUnambiguousMatch() {
        assertEquals(OPEN, SearchAction.forResults("lugat", FOLDED, NONE));
        assertEquals(CHOOSE_MEANING, SearchAction.forResults("ogirlik", FOLDED, FOLDED));
        assertEquals(CHOOSE_MEANING, SearchAction.forResults("ogil", FOLDED, FOLDED));
        assertEquals(KEEP_RESULTS, SearchAction.forResults("lu’gat", FOLDED, NONE));
        assertEquals(KEEP_RESULTS, SearchAction.forResults("luʻgat", FOLDED, NONE));
    }

    @Test public void wrappingQuotesDoNotCountAsExplicitApostrophes() {
        assertEquals(OPEN, SearchAction.forResults("‘lugat’", FOLDED, NONE));
        assertEquals(CHOOSE_MEANING, SearchAction.forResults("'ogirlik'", FOLDED, FOLDED));
        assertEquals(KEEP_RESULTS, SearchAction.forResults("'lu’gat'", FOLDED, NONE));
        assertEquals(KEEP_RESULTS, SearchAction.forResults("‘qat’’", FOLDED, NONE));
    }
}
