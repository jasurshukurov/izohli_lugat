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
        // The single code point U+0958 expands to a consonant and a combining mark in NFC.
        assertTrue(LookupText.selection(word.toString().replace('a', '\u0958')).length() <= 128);
        String expanded = "\u0958" + word.substring(0, 125);
        assertEquals(127, LookupText.selection(expanded + "😀z").length());
    }

    @Test public void selectionsKeepPrintedAliasEndingsAndPeelOffEnclosingPunctuation() {
        for (String alias : new String[]{"АКС(2)", "БОРЖОМ[И]", "БАЛХ(И)(2)", "БЕГИМ:",
                "АРШ(2", "БАХАЁЛ(ГА"}) {
            assertEquals(alias, LookupText.selection(alias));
            assertEquals(alias, LookupText.selection("«([" + alias + "])!»"));
        }
        assertEquals("kitob", LookupText.selection("[kitob]"));
        assertEquals("kitob", LookupText.selection("kitob)]"));
        assertEquals("kitob", LookupText.selection("kitob.)"));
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

    @Test public void foldingMapsBackToWholeDisplayedLetters() {
        for (String[] row : new String[][]{
                {"Röntgen", "Röntgen"}, {"Ro\u0308ntgen", "Röntgen"},
                {"ko\u200bngil", "кўнгил"}, {"s\u0327ahar", "shahar"},
                {"Ğişt", "g‘isht"}, {"şç", "shch"}, {"Щ", "h"},
                {"a\u2009\uFEFFb", "a b"}, {"батальон", "batalyon"},
                {"O\u0313", "ў"}, {"👋", "👋"}, {"O\u200b\u0308", "ö"}}) {
            String source = "📚 " + row[0] + ".";
            List<LookupText.Hit> hits = LookupText.matches(source, row[1]);
            assertEquals(row[0], 1, hits.size());
            assertEquals(row[0], source.substring(hits.get(0).start, hits.get(0).end));
        }
        assertEquals(2, LookupText.matches("ma’no", "ma").get(0).end);
        assertTrue(LookupText.matches("bir ikki", "‘ ‘").isEmpty());
        assertEquals("ko‘ngil", LookupText.selection("«ko\u200b‘n\u00ADgil»"));
        assertEquals("o\u0313", LookupText.selection(" o\u0313. "));
        assertEquals("Ў", LookupText.selection("У\u200B\u0306"));
    }

    @Test public void readerIgnoresStressAndVariationButKeepsTheOriginalRangeAndPunctuation() {
        String[] spellings = {"kitob", "kitób", "kito\u0301b", "кито\u0301б", "китоб\ufe0f"};
        for (String source : spellings) {
            String text = "📚 " + source + ".";
            for (String query : spellings) {
                List<LookupText.Hit> hits = LookupText.matches(text, query);
                assertEquals(source + " / " + query, 1, hits.size());
                assertEquals(source, text.substring(hits.get(0).start, hits.get(0).end));
            }
            assertTrue(LookupText.matches(text, "«kitob»").isEmpty());
            assertEquals(1, LookupText.matches(text, "kitób.").size());
        }
        assertEquals(1, LookupText.matches("ке\u0301ча", "kecha").size());
        assertEquals(1, LookupText.matches("aц\u0301ия", "atsiya").size());
        assertEquals(1, LookupText.matches("ў\u0301қиш", "o‘qish").size());
        assertEquals(5, LookupText.matches("bog‘\uFE0F", "bog‘").get(0).end);
        assertEquals(2, LookupText.matches("ma’\u0301no", "ma").get(0).end);
        assertTrue(LookupText.matches("kitob", "\u0301\uFE0F").isEmpty());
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
