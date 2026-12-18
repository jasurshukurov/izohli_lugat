package uz.shukurov.izohlilugat;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public final class MeaningPreviewTest {
    @Test public void retainsTheDistinguishingWordsAfterASharedOpening() {
        String first = Ui.meaningPreview("Ufq chizig‘iga parallel yo‘nalgan, tik chiziqqa perpendikulyar.");
        String second = Ui.meaningPreview("Ufq chizig‘iga parallel to‘g‘ri chiziq; tik chiziqqa perpendikulyar.");
        assertTrue(first.contains("yo‘nalgan"));
        assertTrue(second.contains("to‘g‘ri chiziq"));
        assertTrue(first.length() <= 49 && second.length() <= 49);
    }

    @Test public void finishesAtACompleteDefinitionBeforeAnExample() {
        assertEquals("Kishining shaxsiy ismi, nom.", Ui.meaningPreview(
                "Kishining shaxsiy ismi, nom. Chaqaloqqa ot qo‘ymoq."));
        assertEquals("Agnostitsizm tarafdori.", Ui.meaningPreview("Agnostitsizm tarafdori."));
    }

    @Test public void truncatesWithoutCuttingWordsOrDoublingPunctuation() {
        assertEquals("Biror maqsadga erishish uchun qilinadigan ish…", Ui.meaningPreview(
                "Biror maqsadga erishish uchun qilinadigan ish, harakat. Diplomatik aksiya."));
    }
}
