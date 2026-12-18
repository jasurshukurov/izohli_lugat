package uz.shukurov.izohlilugat;

import android.app.Application;
import android.os.Bundle;
import android.os.SystemClock;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.List;

import uz.shukurov.izohlilugat.data.DictionaryRepository;
import uz.shukurov.izohlilugat.data.Entry;
import uz.shukurov.izohlilugat.data.Section;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

@RunWith(AndroidJUnit4.class)
public final class HistoryOrderTest {
    private Application app;
    private DictionaryRepository library;
    private DictionaryViewModel first, second;
    private long book, other;

    @Before public void setUp() {
        app = (Application) InstrumentationRegistry.getInstrumentation()
                .getTargetContext().getApplicationContext();
        assertTrue(app instanceof DictionaryTestRunner.TestApplication);
        library = DictionaryRepository.get(app);
        library.clear(Section.HISTORY);
        library.clear(Section.FAVORITES);
        List<Entry> words = library.list(Section.DICTIONARY, "", 2, 0);
        book = words.get(0).id;
        other = words.get(1).id;
        library.recordVisit(book);
        main(() -> {
            first = new DictionaryViewModel(app);
            second = new DictionaryViewModel(app);
            first.initialize(null);
            second.initialize(null);
        });
    }

    @After public void tearDown() {
        main(() -> {
            if (first != null) first.onCleared();
            if (second != null) second.onCleared();
        });
    }

    private static void main(Runnable action) {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(action);
    }

    // All actions in each test run together on the main thread. The word can
    // finish loading only after both windows' commands have been queued.
    private long displayed(DictionaryViewModel window) {
        long deadline = SystemClock.uptimeMillis() + 15000;
        while (SystemClock.uptimeMillis() < deadline) {
            DictionaryViewModel.Reader reader = window.reader.getValue();
            if (reader != null && reader.entry != null) return reader.id;
            SystemClock.sleep(15);
        }
        throw new AssertionError("Reader did not load");
    }

    private void expectHistory(long... ids) {
        expectSection(Section.HISTORY, ids);
    }

    private void expectSection(Section section, long... ids) {
        // A fresh query waits for the writes queued by the preceding callbacks.
        main(() -> second.switchTo(section, null));
        long deadline = SystemClock.uptimeMillis() + 15000;
        while (SystemClock.uptimeMillis() < deadline) {
            DictionaryViewModel.Results data = second.results.getValue();
            if (data != null) {
                assertFalse(data.failed());
                assertEquals(ids.length, data.count);
                for (int i = 0; i < ids.length; i++) assertEquals(ids[i], data.get(i).id);
                return;
            }
            SystemClock.sleep(15);
        }
        fail(section + " query did not finish");
    }

    @Test public void twoWindowsShowingSaveDoNotUndoEachOthersBookmark() {
        Entry shown = library.getEntry(book);
        assertFalse(shown.favorite);
        main(() -> {
            first.toggleFavorite(shown);
            second.toggleFavorite(shown);
        });
        expectSection(Section.FAVORITES, book);
    }

    @Test public void rapidTapsInOneWindowStillToggleAcrossAHistoryClear() {
        Entry shown = library.getEntry(book);
        main(() -> {
            first.toggleFavorite(shown);
            second.clear(Section.HISTORY);
            first.toggleFavorite(shown);
        });
        expectSection(Section.FAVORITES);
        expectHistory();
    }

    @Test public void bookmarkClearEndsAnEarlierTapSequenceBeforeItFinishes() {
        Entry unsaved = library.getEntry(book);
        main(() -> {
            first.toggleFavorite(unsaved);
            second.clear(Section.FAVORITES);
            first.toggleFavorite(unsaved);
        });
        expectSection(Section.FAVORITES, book);
        Entry saved = library.getEntry(book);
        assertTrue(saved.favorite);
        main(() -> {
            first.toggleFavorite(saved);
            second.clear(Section.FAVORITES);
            first.toggleFavorite(saved);
        });
        expectSection(Section.FAVORITES);
        expectHistory(book);
    }

    @Test public void clearSupersedesAnEarlierOpenButKeepsTheBookmark() {
        library.setFavorite(book, true);
        main(() -> {
            first.open(book);
            second.clear(Section.HISTORY);
        });
        assertEquals(book, displayed(first));
        expectHistory();
        assertTrue(library.getEntry(book).favorite);
    }

    @Test public void removalOnlySuppressesPendingVisitsToThatWord() {
        main(() -> {
            first.open(book);
            second.open(other);
            second.removeHistory(book);
        });
        assertEquals(book, displayed(first));
        assertEquals(other, displayed(second));
        expectHistory(other);
    }

    private Entry firstResult(String query) {
        main(() -> first.filter(query));
        DictionaryViewModel.Results data = awaitResults(query);
        assertTrue(data.count > 0);
        return data.get(0);
    }

    private DictionaryViewModel.Results awaitResults(String query) {
        long deadline = SystemClock.uptimeMillis() + 15000;
        while (SystemClock.uptimeMillis() < deadline) {
            DictionaryViewModel.Results data = first.results.getValue();
            if (data != null && query.equals(data.query)) {
                assertFalse(data.failed());
                return data;
            }
            SystemClock.sleep(15);
        }
        throw new AssertionError("Search did not finish for " + query);
    }

    @Test public void ambiguousOrPartialReturnCancelsAPendingOpenAndItsVisit() {
        for (String query : new String[]{"ota", "kitobdo"}) {
            Entry row = firstResult(query);
            main(() -> {
                first.open(row.id);
                first.submit();
                assertNull(first.reader.getValue());
            });
            expectHistory(book);
            main(() -> assertNull(first.reader.getValue()));
        }
    }

    @Test public void ambiguousReturnKeepsAnAlreadyDisplayedMeaning() {
        Entry row = firstResult("ota");
        main(() -> first.open(row.id));
        assertEquals(row.id, displayed(first));
        main(() -> {
            DictionaryViewModel.Reader loaded = first.reader.getValue();
            first.submit();
            assertSame(loaded, first.reader.getValue());
        });
        expectHistory(row.id, book);
    }

    @Test public void delayedExactReturnRecordsOnlyTheRequestedWord() {
        long kitob = library.list(Section.DICTIONARY, "kitob", 1, 0).get(0).id;
        main(() -> {
            first.filter("kitob");
            first.open(other);
            first.submit();
            assertNull(first.reader.getValue());
        });
        assertEquals(kitob, displayed(first));
        expectHistory(kitob, book);
    }

    @Test public void refreshingBookmarksWhileReturnReloadsPageZeroKeepsTheVisit() {
        Entry match = firstResult("kitob");
        main(() -> {
            // Scrolling a long result set evicts page zero. A library change
            // in the other window can arrive before its replacement page.
            first.results.getValue().pages.remove(0);
            first.submit();
            first.libraryChanged(Section.FAVORITES, DictionaryViewModel.NONE, false);
        });
        assertEquals(match.id, displayed(first));
        expectHistory(match.id, book);
    }

    @Test public void aDifferentQueryStillCancelsReturnDuringABookmarkRefresh() {
        firstResult("kitob");
        main(() -> {
            first.results.getValue().pages.remove(0);
            first.submit();
            first.libraryChanged(Section.FAVORITES, DictionaryViewModel.NONE, false);
            first.filter("lugat");
        });
        firstResult("lugat");
        expectHistory(book);
        main(() -> assertNull(first.reader.getValue()));
    }

    @Test public void clearingAfterReturnDoesNotRestoreADelayedExactMatch() {
        long kitob = library.list(Section.DICTIONARY, "kitob", 1, 0).get(0).id;
        main(() -> {
            first.filter("kitob");
            first.submit();
            second.clear(Section.HISTORY);
        });
        assertEquals(kitob, displayed(first));
        expectHistory();
    }

    @Test public void removingAfterReturnOnlyCancelsTheMatchingVisit() {
        long kitob = library.list(Section.DICTIONARY, "kitob", 1, 0).get(0).id;
        main(() -> {
            first.filter("kitob");
            first.submit();
            second.removeHistory(kitob);
        });
        assertEquals(kitob, displayed(first));
        expectHistory(book);
        main(() -> {
            first.closeReader();
            first.filter("abad");
            first.submit();
            second.removeHistory(kitob);
        });
        long opened = displayed(first);
        assertEquals("abad", library.getEntry(opened).word);
        expectHistory(opened, book);
    }

    @Test public void randomVisitsUseTheResolvedIdAndRespectLaterClears() {
        main(() -> {
            first.open(DictionaryViewModel.RANDOM);
            second.removeHistory(book);
        });
        long chosen = displayed(first);
        if (chosen == book) expectHistory();
        else expectHistory(chosen);
        main(() -> {
            first.open(DictionaryViewModel.RANDOM);
            second.clear(Section.HISTORY);
        });
        displayed(first);
        expectHistory();
    }

    @Test public void reopeningAfterClearSurvivesAnUnrelatedFavoritesClear() {
        main(() -> {
            first.open(book);
            second.clear(Section.HISTORY);
            second.open(book);
            first.clear(Section.FAVORITES);
        });
        assertEquals(book, displayed(first));
        assertEquals(book, displayed(second));
        expectHistory(book);
    }

    // Run on the main thread before the queued search can resolve Return.
    // A new model, unlike an ordinary rotation, has only the saved state.
    private void recreateFirst() {
        Bundle state = new Bundle();
        first.save(state);
        first.onCleared();
        first = new DictionaryViewModel(app);
        first.initialize(state);
    }

    @Test public void interruptedReturnSurvivesTwoRecreationsWithoutReplayingHistory() {
        long kitob = library.list(Section.DICTIONARY, "kitob", 1, 0).get(0).id;
        main(() -> first.open(other));
        assertEquals(other, displayed(first));
        expectHistory(other, book);
        main(() -> {
            first.filter("kitob");
            first.submit();
            second.clear(Section.HISTORY);
            recreateFirst();
            recreateFirst();
        });
        awaitResults("kitob");
        // The previous split-pane reader can load before the exact search resolves.
        main(() -> assertEquals(kitob, first.reader.getValue().id));
        assertEquals(kitob, displayed(first));
        expectHistory();
    }

    @Test public void restoredReturnKeepsTheReaderForAmbiguousPartialAndMissingWords() {
        main(() -> first.open(other));
        assertEquals(other, displayed(first));
        for (String query : new String[]{"ota", "kitobdo", "zzxx98765"}) {
            main(() -> {
                first.filter(query);
                first.submit();
                recreateFirst();
            });
            DictionaryViewModel.Results data = awaitResults(query);
            assertEquals(query.equals("zzxx98765"), data.count == 0);
            main(() -> {
                if (query.equals("ota")) {
                    assertEquals(Integer.valueOf(R.string.multiple_entries), first.message.getValue());
                } else {
                    assertNull(first.message.getValue());
                }
                assertEquals(other, first.reader.getValue().id);
            });
            assertEquals(other, displayed(first));
        }
        expectHistory(other, book);
    }

    @Test public void aNewFilterOrTapSupersedesRestoredReturn() {
        main(() -> {
            first.filter("kitob");
            first.submit();
            recreateFirst();
            first.filter("abad");
        });
        awaitResults("abad");
        main(() -> assertNull(first.reader.getValue()));
        expectHistory(book);
        main(() -> {
            first.filter("kitob");
            first.submit();
            recreateFirst();
            first.open(other);
        });
        awaitResults("kitob");
        main(() -> assertEquals(other, first.reader.getValue().id));
        assertEquals(other, displayed(first));
        expectHistory(other, book);
    }

    @Test public void aFreshReturnAfterRestorationStillRecordsTheVisit() {
        long kitob = library.list(Section.DICTIONARY, "kitob", 1, 0).get(0).id;
        main(() -> {
            first.filter("kitob");
            first.submit();
            recreateFirst();
            first.submit();
        });
        assertEquals(kitob, displayed(first));
        expectHistory(kitob, book);
    }

    @Test public void restoringAnInterruptedReadCannotUndoTheOtherWindowsClear() {
        main(() -> {
            first.open(book);
            Bundle state = new Bundle();
            first.save(state);
            first.onCleared();
            second.clear(Section.HISTORY);
            first = new DictionaryViewModel(app);
            first.initialize(state);
        });
        assertEquals(book, displayed(first));
        expectHistory();
    }
}
