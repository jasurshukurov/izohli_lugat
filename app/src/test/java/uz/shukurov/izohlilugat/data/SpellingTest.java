package uz.shukurov.izohlilugat.data;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class SpellingTest {
    @Test public void handlesTyposAndAdjacentTranspositionsWithoutDistantGuesses() {
        for (String typed : new String[]{"ktiob", "kiob", "kitab", "kitobb"}) {
            Spelling spelling = new Spelling(typed, 3);
            spelling.offer(1, "quyosh");
            spelling.offer(2, "kitob");
            spelling.offer(3, "kitob");
            spelling.offer(4, "kitobxon");
            assertEquals(typed, Collections.singletonList(2L), spelling.ids());
        }
    }

    @Test public void ranksFewerEditsThenSharedPrefixAndCapsTheResult() {
        Spelling spelling = new Spelling("kitobxan", 2);
        spelling.offer(1, "kitobxon");
        spelling.offer(2, "kitobchi");
        spelling.offer(3, "kitobxona");
        spelling.offer(4, "xitobxan");
        spelling.offer(5, "kitobxan");
        assertEquals(Arrays.asList(1L, 4L), spelling.ids());
    }

    @Test public void suffixCandidatesAreBoundedAndRespectApostrophes() {
        assertEquals("kitob", Spelling.forms("kitoblaringizdan").get(0));
        assertEquals("o'qituvchi", Spelling.forms("o'qituvchilarni").get(0));
        assertEquals("o'g'il", Spelling.forms("o'g'lim").get(0));
        assertEquals("shahar", Spelling.forms("shahrim").get(0));
        assertEquals("chiqmoq", Spelling.forms("chiqqan").get(0));
        assertEquals("ekmoq", Spelling.forms("ekkan").get(0));
        assertEquals(Arrays.asList("chiqqan", "chiqmoq"), Spelling.forms("chiqqanlar"));
        assertEquals(Arrays.asList("tikilmoq", "tikmoq"), Spelling.forms("tikilgan"));
        assertEquals(Collections.emptyList(), Spelling.forms("ktio%"));
        assertEquals(Collections.emptyList(), Spelling.forms("ad"));
    }

    @Test public void caseAndPossessionKeepStemConsonantsAndVowels() {
        assertEquals("dars", Spelling.forms("darsini").get(0));
        assertEquals("ism", Spelling.forms("ismga").get(0));
        assertEquals("qalam", Spelling.forms("qalamni").get(0));
        assertEquals("olim", Spelling.forms("olimning").get(0));
        assertEquals("tong", Spelling.forms("tongni").get(0));
        assertEquals("ona", Spelling.forms("onamiz").get(0));
        assertTrue(Spelling.forms("onangdan").contains("ona"));
        assertTrue(Spelling.forms("o'qituvchimga").contains("o'qituvchi"));
        assertTrue(Spelling.forms("ishchimiz").contains("ishchi"));
        assertTrue(Spelling.forms("kuning").contains("kun"));
        assertTrue(Spelling.forms("asosi").containsAll(Arrays.asList("aso", "asos")));
        assertEquals("vodiy", Spelling.forms("vodiysidan").get(0));
        assertEquals("ro'baro'", Spelling.forms("ro'baro'sidagi").get(0));
        assertEquals("haq", Spelling.forms("haqqimda").get(0));
        assertTrue(Spelling.forms("hissini").containsAll(Arrays.asList("his", "hiss")));
    }

    @Test public void contractedStemsAndOmittedApostrophes() {
        assertEquals("o'g'il", Spelling.forms("oglim").get(0));
        assertEquals("ko'ngil", Spelling.forms("konglim").get(0));
        assertEquals("singil", Spelling.forms("singlim").get(0));
        assertEquals("burun", Spelling.forms("burni").get(0));
        assertEquals("tog'", Spelling.forms("tog'im").get(0));
        assertTrue(Spelling.forms("qorni").containsAll(Arrays.asList("qor", "qorin")));
        assertTrue(Spelling.forms("qishlogim").contains("qishloq"));
    }

    @Test public void progressiveParticiplesRecoverInfinitives() {
        assertTrue(Spelling.forms("o'qiyotganimda").contains("o'qimoq"));
        assertTrue(Spelling.forms("ishlayotgan").contains("ishlamoq"));
        assertTrue(Spelling.forms("kelayotganlar").contains("kelmoq"));
        assertTrue(Spelling.forms("borayotgan").contains("bormoq"));
        assertTrue(Spelling.forms("tomayotgan").contains("tommoq"));
        assertTrue(Spelling.forms("kelayotib").contains("kelmoq"));
    }

    @Test public void intentionsAndNegativesKeepLexicalStems() {
        assertTrue(Spelling.forms("olmoqchi").contains("olmoq"));
        assertTrue(Spelling.forms("kelmaydi").contains("kelmoq"));
        assertTrue(Spelling.forms("ishlamagan").contains("ishlamoq"));
        assertTrue(Spelling.forms("bormayapman").contains("bormoq"));
        assertTrue(Spelling.forms("jilmaydi").contains("jilmaymoq"));
        assertTrue(Spelling.forms("qamadi").contains("qamamoq"));
    }

    @Test public void invalidInputsDoNotAllocateLargeMatricesOrReturnGuesses() {
        char[] chars = new char[100_000];
        Arrays.fill(chars, 'a');
        String huge = new String(chars);
        for (String query : new String[]{null, "", "ad", "ki%ob", "'itob", "KITOB", huge}) {
            Spelling spelling = new Spelling(query, 5);
            spelling.offer(1, "kitob");
            spelling.offer(2, "ada");
            assertTrue(spelling.ids().isEmpty());
            assertTrue(Spelling.forms(query).isEmpty());
        }
        Spelling valid = new Spelling("ktiob", 5);
        valid.offer(1, null);
        valid.offer(2, "");
        valid.offer(3, huge);
        valid.offer(4, "kitob");
        assertEquals(Collections.singletonList(4L), valid.ids());
    }

    @Test public void entryTogglesAreImmutable() {
        Entry before = new Entry(33, "kitob", "izoh", "to‘liq izoh", false);
        Entry after = before.withFavorite(true);
        assertEquals(false, before.favorite);
        assertEquals(true, after.favorite);
        assertEquals(before.id, after.id);
        assertEquals(before.word, after.word);
        assertEquals(before.snippet, after.snippet);
        assertEquals(before.definition, after.definition);
    }

    @Test public void commonPresentFormsKeepTheirInfinitive() {
        for (String ending : new String[]{"man", "san", "di", "miz", "siz", "dilar"}) {
            assertEquals(Collections.singletonList("o'qimoq"), Spelling.forms("o'qiy" + ending));
            assertEquals(Collections.singletonList("bormoq"), Spelling.forms("bora" + ending));
        }
        assertEquals(Collections.singletonList("o'qimoq"), Spelling.forms(SearchKey.lookup("«ЎҚИЙМАН»")));
        assertEquals(Collections.singletonList("uchramoq"), Spelling.forms(SearchKey.lookup("учрайди")));
        assertEquals(Collections.singletonList("yozmoq"), Spelling.forms(SearchKey.lookup("ёзаман")));
        assertEquals(Collections.singletonList("olmoq"), Spelling.forms("olaman"));
        assertEquals(Collections.singletonList("o'lmoq"), Spelling.forms("o'laman"));
        assertTrue(Spelling.forms("oqiyman").contains("oqimoq"));
    }

    @Test public void ambiguousEndingsPreservePossessiveNounsAndPastTense() {
        assertEquals(Collections.singletonList("ota"), Spelling.forms("otamiz"));
        assertEquals(Collections.singletonList("ona"), Spelling.forms("onamiz"));
        assertTrue(Spelling.forms("bolamiz").contains("bola"));
        assertTrue(Spelling.forms("qaradi").contains("qaramoq"));
        assertTrue(!Spelling.forms("qaradi").contains("qarmoq"));
    }
}
