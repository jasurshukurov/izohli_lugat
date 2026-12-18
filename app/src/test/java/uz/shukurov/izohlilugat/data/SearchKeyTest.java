package uz.shukurov.izohlilugat.data;

import org.junit.Test;

import java.util.Locale;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;

public class SearchKeyTest {
    @Test public void keyboardsAndMissingApostrophes() {
        for (char mark : "'`´ʻʼʹʽʾˈ‘’‛′＇ꞌ".toCharArray()) {
            assertEquals("o'zbek", SearchKey.normalize(" O" + mark + "ZBEK "));
            assertEquals("mano", SearchKey.fold("ma" + mark + "no"));
        }
        assertNotEquals(SearchKey.normalize("o‘t"), SearchKey.normalize("ot"));
        assertEquals(SearchKey.fold("o‘t"), SearchKey.fold("ot"));
        assertEquals("lug'at", SearchKey.normalize("\u200bLUG‘AT\u00ad"));
        assertEquals("bir ikki", SearchKey.normalize("\t  Bir\n\u00a0 ikki  "));
        assertEquals("", SearchKey.normalize(null));
        assertEquals("", SearchKey.fold("\u200b\n"));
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
}
