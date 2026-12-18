package uz.shukurov.izohlilugat.data;

import org.junit.Test;

import java.util.Locale;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

public class SearchKeyTest {
    @Test public void keyboardsAndMissingApostrophes() {
        for (char mark : "'`´ʻʼʹʽʾʿˈˊˋ‘’‛′‵＇ꞌ\u0312\u0313\u0314".toCharArray()) {
            assertTrue(SearchKey.isApostrophe(mark));
            assertEquals("o'zbek", SearchKey.normalize(" O" + mark + "ZBEK "));
            assertEquals("mano", SearchKey.fold("ma" + mark + "no"));
            assertEquals("abzas'", SearchKey.normalize("абзац" + mark));
        }
        assertNotEquals(SearchKey.normalize("o‘t"), SearchKey.normalize("ot"));
        assertEquals(SearchKey.fold("o‘t"), SearchKey.fold("ot"));
        assertEquals("lug'at", SearchKey.normalize("\u200bLUG‘AT\u00ad"));
        assertEquals("bir ikki", SearchKey.normalize("\t  Bir\n\u00a0 ikki  "));
        assertEquals("", SearchKey.normalize(null));
        assertEquals("", SearchKey.fold("\u200b\n"));
    }

    @Test public void pastedControlsDoNotBreakLettersOrChangeTransliteration() {
        for (char mark : "\u00ad\u034f\u061c\u200b\u200d\u202e\u2060\u2066\u2069\ufeff".toCharArray()) {
            assertTrue(SearchKey.isInvisible(mark));
            assertEquals("o'zbek", SearchKey.normalize("У" + mark + "\u0306збек"));
            assertEquals("obyekt", SearchKey.normalize("объ" + mark + "ект"));
            assertEquals("konstitutsiya", SearchKey.normalize("конституц" + mark + "ия"));
            assertEquals("batalyon", SearchKey.normalize("баталь" + mark + "он"));
        }
        assertEquals("kitob yer", SearchKey.normalize("\u2066Kitob\u0000\u001d\u009fЕр\u2069"));
    }

    @Test public void alternateLatinLettersKeepTheSameUzbekSearchKeys() {
        assertEquals("o'zbek", SearchKey.normalize("ÖZBEK"));
        assertEquals("g'isht", SearchKey.normalize("Ğişt"));
        assertEquals("o'quvchi", SearchKey.normalize("Öquvçi"));
        assertEquals("g'isht", SearchKey.normalize("G\u0306is\u0327t"));
        assertEquals("shahar", SearchKey.normalize("Şahar"));
        assertNotEquals(SearchKey.normalize("sher"), SearchKey.normalize("şe’r"));
    }

    @Test public void uzbekCyrillicAndContextualLetters() {
        assertEquals("o'zbekiston", SearchKey.normalize("ЎЗБЕКИСТОН"));
        assertEquals("o'zbekiston", SearchKey.normalize("У\u0306збекистон"));
        assertEquals("g'isht", SearchKey.normalize("ҒИШТ"));
        assertEquals("haqiqat", SearchKey.normalize("ҳақиқат"));
        assertEquals("xato", SearchKey.normalize("хато"));
        assertEquals("so'z", SearchKey.normalize("сўз"));
        assertEquals("choy", SearchKey.normalize("Чой"));
        assertEquals("yomg'ir", SearchKey.normalize("Ёмғир"));
        assertEquals("yer", SearchKey.normalize("Ер"));
        assertEquals("kelajak", SearchKey.normalize("келажак"));
        assertEquals("yurak", SearchKey.normalize("юрак"));
        assertEquals("poyezd", SearchKey.normalize("поезд"));
        assertEquals("ma'no", SearchKey.normalize("маъно"));
        assertEquals("me'yor", SearchKey.normalize("меъёр"));
        assertEquals("batalyon", SearchKey.normalize("батальон"));
        assertEquals("obyekt", SearchKey.normalize("объект"));
        assertEquals("konstitutsiya", SearchKey.normalize("конституция"));
        assertEquals("sirk", SearchKey.normalize("цирк"));
        assertEquals("abzas", SearchKey.normalize("абзац"));
    }

    @Test public void caseFoldingIgnoresDeviceLocaleAndPreservesLiteralInput() {
        Locale before = Locale.getDefault();
        try {
            Locale.setDefault(new Locale("tr", "TR"));
            assertEquals("kitob", SearchKey.normalize("KITOB"));
            assertEquals("iiii", SearchKey.normalize("Iİıi"));
            assertEquals("kitob", SearchKey.normalize("KIТОБ"));
            assertEquals("a_100% --", SearchKey.normalize("A_100% --"));
        } finally {
            Locale.setDefault(before);
        }
    }

    @Test public void pastedWordsKeepTheirUzbekSpelling() {
        for (String input : new String[]{"«китоб»", "kitob,", "кито\u0301б", " “(Ki\u0301tob!)” ",
                "kitob\ufe0f", "kitob…", "«КИТОБ»."}) {
            assertEquals(input, "kitob", SearchKey.lookup(input));
        }
        assertEquals("yer", SearchKey.lookup("‘ер’"));
        assertEquals("yer", SearchKey.lookup("(Е\u0301р)"));
        assertEquals("o'qish", SearchKey.lookup("'o‘qish'"));
        assertEquals("o'zbek", SearchKey.lookup("У\u200b\u0306збек!"));
        assertEquals("yog'", SearchKey.lookup("«yog‘»"));
        assertEquals("qat'", SearchKey.lookup("‘qat’’"));
        assertEquals("avto-", SearchKey.lookup("«avto-»"));
        assertEquals("-oq", SearchKey.lookup("(-oq)"));
    }

    @Test public void onlyOuterPunctuationIsRemovedForLookup() {
        for (String input : new String[]{"%", "_", "'", "?!", "ь", "ki.tob", "o'quv-yozuv",
                "АКС(2)", "БОРЖОМ[И]", "kitob%", "ki_ob", "' OR 1=1 --"}) {
            String expected = "ь".equals(input) ? input : SearchKey.normalize(input);
            assertEquals(input, expected, SearchKey.lookup(input));
        }
        assertEquals("aks(2)", SearchKey.lookup("«АКС(2)»"));
        assertEquals("", SearchKey.lookup(" \t\u200b"));
        assertEquals("", SearchKey.lookup(null));
        assertEquals("kitob.", SearchKey.normalize("КИТОБ."));
    }
}
