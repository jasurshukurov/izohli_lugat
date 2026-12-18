package uz.shukurov.izohlilugat;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public final class LookupTextTest {
    @Test public void externalSelectionStripsQuotesAndControlCharacters() {
        assertEquals("", LookupText.selection(null));
        assertEquals("", LookupText.selection("…—!"));
        assertEquals("quyosh", LookupText.selection(" “quyosh.” \n"));
        assertEquals("O‘zbek tili", LookupText.selection("“O‘zbek\u0000\n\u00a0tili!”"));
        assertEquals("Ўзбекистон", LookupText.selection("«Ўзбекистон»"));
        assertEquals("toğ", LookupText.selection("«tog\u0306»"));
    }

    @Test public void trailingUzbekMarksAreRetained() {
        assertEquals("bog‘", LookupText.selection("“bog‘”"));
        assertEquals("Oʻ", LookupText.selection("(Oʻ)"));
        assertEquals("tog'", LookupText.selection("tog'"));
        assertEquals("ruju’", LookupText.selection("«ruju’»!"));
        assertEquals("ma’no", LookupText.selection("‘ma’no’"));
        assertEquals("bog‘", LookupText.selection("'bog‘'"));
        assertEquals(5, LookupText.matches("ruju’", "ruju").get(0).end);
    }

    @Test public void externalSelectionsAreBoundedWithoutHalfSurrogates() {
        StringBuilder word = new StringBuilder();
        for (int i = 0; i < 127; i++) word.append('a');
        assertEquals(word.toString(), LookupText.selection(word + "😀a"));
        assertEquals(128, LookupText.selection(word.toString() + word).length());
    }

    @Test public void externalSelectionsPreserveAffixes() {
        assertEquals("bio-", LookupText.selection("«bio-»"));
        assertEquals("g‘ayri-", LookupText.selection("g‘ayri-."));
        assertEquals("-chi", LookupText.selection("(-chi)"));
        assertEquals("radio‑", LookupText.selection("“radio‑”"));
        assertEquals("kitob", LookupText.selection("— kitob —"));
    }

    @Test public void matchesRetainDisplayedSpellingAndIndices() {
        String text = "1. KO‘NGIL.\n\nKoʻngil va ko‘ngil.";
        List<LookupText.Hit> hits = LookupText.matches(text, "кўнгил");
        assertEquals(3, hits.size());
        assertEquals("KO‘NGIL", text.substring(hits.get(0).start, hits.get(0).end));
        assertEquals("Koʻngil", text.substring(hits.get(1).start, hits.get(1).end));
        assertEquals("ko‘ngil", text.substring(hits.get(2).start, hits.get(2).end));
        assertEquals(3, LookupText.matches(text, "kongil").size());
        assertEquals(3, LookupText.matches(text, "köngil").size());
        String example = "O‘quvchi g‘isht terdi.";
        LookupText.Hit hit = LookupText.matches(example, "Öquvçi ğişt").get(0);
        assertEquals("O‘quvchi g‘isht", example.substring(hit.start, hit.end));
    }

    @Test public void handlesMultipleSpacesPunctuationAndRepeatedLetters() {
        String text = "bog‘\n  va tog‘";
        LookupText.Hit hit = LookupText.matches(text, "bog va tog").get(0);
        assertEquals(text, text.substring(hit.start, hit.end));
        assertEquals(3, LookupText.matches("aaa", "a").size());
        assertTrue(LookupText.matches(text, "‘").isEmpty());
        assertTrue(LookupText.matches(text, "").isEmpty());
        assertTrue(LookupText.matches(text, "b.g").isEmpty());
    }

    @Test public void numberGroupingDoesNotWrap() {
        assertEquals("0", LookupText.number(0));
        assertEquals("927", LookupText.number(927));
        assertEquals("31\u00a0126", LookupText.number(31126));
        assertEquals("1\u00a0234\u00a0567", LookupText.number(1234567));
    }
}
