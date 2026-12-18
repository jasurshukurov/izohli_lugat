package uz.shukurov.izohlilugat;

import org.junit.Test;

import uz.shukurov.izohlilugat.data.Entry;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class SearchActionTest {
    private static Entry word(long id, String word) {
        return new Entry(id, word, "", "", false);
    }

    @Test public void suggestedVerbWithSeveralMeaningsKeepsTheChoiceVisible() {
        Entry write = word(50026, "yozmoq");
        Entry unfold = word(50027, "yozmoq");
        Entry auxiliary = word(30045, "yozmoq");
        assertEquals(SearchAction.CHOOSE_MEANING, SearchAction.forResults("yozmoq", write, unfold));
        assertEquals(SearchAction.CHOOSE_MEANING, SearchAction.forResults("ёзмоқ", write, unfold));
        assertTrue(SearchAction.homonyms(write, unfold));
        assertTrue(SearchAction.homonyms(unfold, auxiliary));
        assertFalse(SearchAction.homonyms(write, null));
        assertFalse(SearchAction.homonyms(write, write));
    }

    @Test public void aPartialMatchLeavesTheListOpenUnlessItIsTheOnlyResult() {
        Entry book = word(1, "kitob");
        Entry writer = word(2, "kitobxon");
        assertEquals(SearchAction.KEEP_RESULTS, SearchAction.forResults("kit", book, writer));
        assertEquals(SearchAction.KEEP_RESULTS, SearchAction.forResults("k", null, null));
        assertEquals(SearchAction.OPEN, SearchAction.forResults("kitob", book, writer));
        assertEquals(SearchAction.OPEN, SearchAction.forResults("kitobx", writer, null));
    }

    @Test public void equivalentApostrophesAreGroupedButDifferentLettersAreDistinct() {
        Entry grass = word(1, "o‘t");
        Entry fire = word(2, "OʻT");
        Entry horse = word(3, "ot");
        assertTrue(SearchAction.homonyms(grass, fire));
        assertFalse(SearchAction.homonyms(grass, horse));
        assertEquals(SearchAction.OPEN, SearchAction.forResults("ot", horse, grass));
    }
}
