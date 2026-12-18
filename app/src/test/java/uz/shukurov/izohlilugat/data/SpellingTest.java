package uz.shukurov.izohlilugat.data;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;

import static org.junit.Assert.assertEquals;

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
}
