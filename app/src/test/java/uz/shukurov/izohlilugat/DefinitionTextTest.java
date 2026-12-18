package uz.shukurov.izohlilugat;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class DefinitionTextTest {
    @Test public void originAndSenseFormattingKeepSearchOffsets() {
        String content = "[a. – yozilgan, muqovalangan asar] 1. Bosma asar.\n\n2. Daftar.";
        DefinitionText definition = new DefinitionText(content);
        assertEquals(content.length(), definition.text.length());
        assertEquals(content.indexOf(']') + 1, definition.originEnd);
        assertEquals('\n', definition.text.charAt(definition.originEnd));
        assertEquals(content.indexOf("1."), definition.numbers.get(0).start);
        assertEquals(content.indexOf("2."), definition.numbers.get(1).start);
        assertEquals("1. Bosma asar.", definition.preview(0));
        assertFalse(definition.navigable);
    }

    @Test public void meaningPreviewKeepsTheLastWholeWordAndAddsOnlyOneEllipsis() {
        String prefix = "1. " + "a".repeat(86) + " misol";
        assertEquals(95, prefix.length());
        assertEquals(prefix + "…", new DefinitionText(prefix + " davom etadi.").preview(0));
        String alreadyShortened = prefix.substring(0, 94) + "…";
        assertEquals(alreadyShortened, new DefinitionText(alreadyShortened + " Yana.").preview(0));
    }

    @Test public void longContiguousDefinitionsAreNavigable() {
        String paragraph = paragraph();
        String content = "[arabcha] esk. kt. 1) " + paragraph + "\n\n2. " + paragraph + "\n\n3. " + paragraph;
        DefinitionText definition = new DefinitionText(content);
        assertTrue(definition.navigable);
        assertEquals(3, definition.numbers.size());
        assertTrue(definition.preview(0).startsWith("1) "));
        assertTrue(definition.preview(1).startsWith("2. "));
        assertTrue(definition.preview(2).endsWith("…"));
        assertTrue(definition.preview(2).length() <= 96);
    }

    @Test public void noInferredSensesFromDatesOrIncompleteSeries() {
        String content = "1991. " + paragraph() + "\n\n1. " + paragraph() + "\n\n3. " + paragraph() + "\n\n4. ";
        DefinitionText definition = new DefinitionText(content);
        assertEquals(3, definition.numbers.size());
        assertFalse(definition.navigable);
        assertEquals(0, definition.originEnd);
        assertEquals(content, definition.text);
    }

    @Test public void grammaticalNotesPreserveTheFirstSenseAndItsPosition() {
        for (String label : new String[]{"(3-sh. birl. burni)", "snq. son", "dona son",
                "s.t.", "kam qo‘ll.", "ksh. olm. 1-sh. ko‘pl.", "ko‘m. (b. k. so‘z bilan)"}) {
            String text = label + " 1. " + paragraph() + "\n\n2. " + paragraph() + "\n\n3. " + paragraph();
            DefinitionText article = new DefinitionText(text);
            assertTrue(label, article.navigable);
            assertEquals(text.indexOf("1. "), article.numbers.get(0).start);
            assertTrue(article.preview(0).startsWith("1. "));
        }
    }

    @Test public void dictionaryCrossReferencesAreNotNumberedSenses() {
        DefinitionText article = new DefinitionText("q. dastur 1. Yana bir misol.\n\n2. " + paragraph()
                + "\n\n3. " + paragraph());
        assertEquals(2, article.numbers.size());
        assertFalse(article.navigable);
    }

    private static String paragraph() {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < 24; i++) out.append("So‘z ma’nosi. ");
        return out.toString().trim();
    }
}
