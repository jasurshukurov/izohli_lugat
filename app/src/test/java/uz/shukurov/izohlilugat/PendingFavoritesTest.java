package uz.shukurov.izohlilugat;

import org.junit.Test;

import uz.shukurov.izohlilugat.data.Entry;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class PendingFavoritesTest {
    private final PendingFavorites changes = new PendingFavorites();
    private final Entry word = new Entry(42, "olma", "", "", false);

    @Test public void twoTapsBeforeDatabaseRespondsRestoreOriginalState() {
        assertTrue(changes.toggle(word).save);
        assertFalse(changes.toggle(word).save);
    }

    @Test public void oldCompletionCannotDiscardANewerTapWithTheSameTarget() {
        PendingFavorites.Change first = changes.toggle(word);
        changes.toggle(word);
        assertTrue(changes.toggle(word).save);
        changes.complete(first);
        assertFalse(changes.toggle(word).save);
    }

    @Test public void homonymsToggleIndependently() {
        assertTrue(changes.toggle(word).save);
        assertTrue(changes.toggle(new Entry(77, "olma", "", "", false)).save);
    }

    @Test public void failedWriteCanBeRetriedAgainstTheDisplayedState() {
        changes.complete(changes.toggle(word));
        assertTrue(changes.toggle(word).save);
    }
}
