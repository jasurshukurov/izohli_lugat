package uz.shukurov.izohlilugat;

import android.content.Context;
import android.content.Intent;
import android.os.SystemClock;
import android.view.KeyEvent;
import android.view.View;
import android.widget.EditText;
import android.widget.ScrollView;

import androidx.lifecycle.Lifecycle;
import androidx.test.core.app.ActivityScenario;
import androidx.test.espresso.UiController;
import androidx.test.espresso.ViewAction;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.filters.SdkSuppress;
import androidx.test.platform.app.InstrumentationRegistry;

import org.hamcrest.Matcher;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import uz.shukurov.izohlilugat.data.DictionaryRepository;
import uz.shukurov.izohlilugat.data.Entry;
import uz.shukurov.izohlilugat.data.Section;

import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.action.ViewActions.closeSoftKeyboard;
import static androidx.test.espresso.action.ViewActions.pressImeActionButton;
import static androidx.test.espresso.action.ViewActions.replaceText;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.RootMatchers.isDialog;
import static androidx.test.espresso.matcher.ViewMatchers.hasDescendant;
import static androidx.test.espresso.matcher.ViewMatchers.isDisplayed;
import static androidx.test.espresso.matcher.ViewMatchers.isDisplayingAtLeast;
import static androidx.test.espresso.matcher.ViewMatchers.isRoot;
import static androidx.test.espresso.matcher.ViewMatchers.withContentDescription;
import static androidx.test.espresso.matcher.ViewMatchers.withHint;
import static androidx.test.espresso.matcher.ViewMatchers.withId;
import static androidx.test.espresso.matcher.ViewMatchers.withText;
import static org.hamcrest.Matchers.allOf;
import static org.hamcrest.Matchers.anyOf;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.startsWith;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

@RunWith(AndroidJUnit4.class)
public final class DictionaryUiTest {
    private Context app;

    @Before public void freshLists() {
        app = InstrumentationRegistry.getInstrumentation().getTargetContext().getApplicationContext();
        assertTrue(app instanceof DictionaryTestRunner.TestApplication);
        DictionaryRepository repository = DictionaryRepository.get(app);
        repository.clear(Section.FAVORITES);
        repository.clear(Section.HISTORY);
    }

    private static void await(Matcher<View> matcher) {
        onView(isRoot()).perform(new ViewAction() {
            @Override public Matcher<View> getConstraints() { return isRoot(); }
            @Override public String getDescription() { return "Wait for " + matcher; }

            @Override public void perform(UiController ui, View root) {
                long deadline = SystemClock.uptimeMillis() + 15000;
                Matcher<View> visible = hasDescendant(allOf(matcher, isDisplayed()));
                // A recreated activity can lay out its controls before the window
                // manager has returned input focus from the old window or IME.
                while (!root.hasWindowFocus() || !visible.matches(root)) {
                    if (SystemClock.uptimeMillis() > deadline) fail(getDescription());
                    ui.loopMainThreadForAtLeast(32);
                }
            }
        });
    }

    private static void query(String text) {
        onView(withId(R.id.search_input)).perform(replaceText(text), closeSoftKeyboard());
    }

    private static Matcher<View> row(String word) {
        return allOf(withId(R.id.row_word), withText(word));
    }

    private static void read(String word) {
        await(allOf(withId(R.id.reader_word), withText(word)));
        onView(withId(R.id.reader_definition)).check(matches(not(withText(""))));
    }

    @Test public void typingDoesNotDimTheVisibleResults() {
        try (ActivityScenario<MainActivity> activity = ActivityScenario.launch(MainActivity.class)) {
            await(row("abad"));
            activity.onActivity(screen -> {
                EditText input = screen.findViewById(R.id.search_input);
                input.setText("kit");
                assertEquals(1f, screen.findViewById(R.id.word_list).getAlpha(), 0f);
            });
            await(row("kitob"));
        }
    }

    @Test public void cyrillicKeyboardSearchAndFindSurviveRecreation() {
        try (ActivityScenario<MainActivity> activity = ActivityScenario.launch(MainActivity.class)) {
            onView(withId(R.id.search_input)).perform(replaceText("КИТОБ"), pressImeActionButton());
            read("kitob");
            onView(withId(R.id.reader_find)).check(matches(withContentDescription("Izohdan qidirish")));
            onView(withId(R.id.reader_find)).perform(click());
            onView(withId(R.id.reader_find)).check(matches(withContentDescription("Qidiruvdan chiqish")));
            onView(withId(R.id.find_close)).check(matches(withContentDescription("Qidiruvni yopish")));
            onView(withId(R.id.find_input)).check(matches(withHint("So‘z yoki ibora")));
            onView(withId(R.id.find_input)).perform(replaceText("китоб"), closeSoftKeyboard());
            await(allOf(withId(R.id.find_count), not(withText("0/0")), not(withText(""))));
            activity.recreate();
            await(allOf(withId(R.id.find_input), withText("китоб")));
            onView(withId(R.id.reader_find)).check(matches(withContentDescription("Qidiruvdan chiqish")));
            onView(withId(R.id.find_close)).perform(closeSoftKeyboard(), click());
            await(allOf(withId(R.id.reader_back), isDisplayingAtLeast(90)));
            onView(withId(R.id.reader_find)).check(matches(withContentDescription("Izohdan qidirish")));
            onView(withId(R.id.reader_back)).perform(click());
            await(row("kitob"));
            onView(withId(R.id.search_input)).check(matches(withText("КИТОБ")));
        }
    }

    @Test public void findWithoutMatchesKeepsTheReadingPositionAfterRecreation() {
        try (ActivityScenario<MainActivity> activity = ActivityScenario.launch(MainActivity.class)) {
            onView(withId(R.id.search_input)).perform(replaceText("bosh"), pressImeActionButton());
            read("bosh");
            onView(withId(R.id.reader_find)).perform(click());
            onView(withId(R.id.find_input)).perform(replaceText("zzxx98765"), closeSoftKeyboard());
            await(allOf(withId(R.id.find_count), withText("0/0")));
            activity.onActivity(screen -> {
                ScrollView scroll = screen.findViewById(R.id.reader_scroll);
                scroll.scrollTo(0, 1000);
                assertEquals(1000, scroll.getScrollY());
            });
            activity.recreate();
            await(allOf(withId(R.id.find_input), withText("zzxx98765")));
            onView(withId(R.id.reader_scroll)).check((view, missing) -> {
                if (missing != null) throw missing;
                assertTrue("Expected the same passage after reflow", view.getScrollY() > 600);
            });
        }
    }

    @Test public void physicalEnterKeysAdvanceFindExactlyOnceWithoutLosingFocus() {
        try (ActivityScenario<MainActivity> activity = ActivityScenario.launch(MainActivity.class)) {
            onView(withId(R.id.search_input)).perform(replaceText("bahor"), pressImeActionButton());
            read("bahor");
            onView(withId(R.id.reader_find)).perform(click());
            onView(withId(R.id.find_input)).perform(replaceText("bahor"), closeSoftKeyboard());
            await(allOf(withId(R.id.find_count), withText(startsWith("1/"))));
            int position = 1;
            for (int key : new int[]{KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER}) {
                activity.onActivity(screen -> {
                    EditText field = screen.findViewById(R.id.find_input);
                    field.requestFocus();
                    field.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, key));
                    field.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, key));
                    assertTrue(field.hasFocus());
                });
                await(allOf(withId(R.id.find_count), withText(startsWith(++position + "/"))));
            }
        }
    }

    @Test public void anotherWindowCanSaveAndClearWithoutLeavingStaleReaderActions() {
        DictionaryRepository library = DictionaryRepository.get(app);
        Entry word = library.list(Section.DICTIONARY, "kitob", 1, 0).get(0);
        try (ActivityScenario<MainActivity> activity = ActivityScenario.launch(MainActivity.class)) {
            onView(withId(R.id.nav_favorites)).perform(click());
            await(withText(R.string.empty_favorites));
            activity.moveToState(Lifecycle.State.CREATED);
            // A second window, for example the text selection action, writes to this same book.
            library.setFavorite(word.id, true);
            activity.moveToState(Lifecycle.State.RESUMED);
            await(row("kitob"));
            onView(row("kitob")).perform(click());
            read("kitob");
            await(allOf(withId(R.id.reader_favorite),
                    withContentDescription(app.getString(R.string.unsave_word, "kitob"))));
            library.clear(Section.FAVORITES);
            await(allOf(withId(R.id.reader_favorite),
                    withContentDescription(app.getString(R.string.save_word, "kitob"))));
            onView(withId(R.id.reader_back)).perform(click());
            await(withText(R.string.empty_favorites));
            onView(withId(R.id.nav_history)).perform(click());
            await(row("kitob"));
            library.removeHistory(word.id);
            await(withText(R.string.empty_history));
        }
    }

    @Test public void aStoppedWindowRebindsEveryChangedBookmarkWhenResumed() {
        DictionaryRepository library = DictionaryRepository.get(app);
        List<Entry> first = library.list(Section.DICTIONARY, "", 2, 0);
        try (ActivityScenario<MainActivity> activity = ActivityScenario.launch(MainActivity.class)) {
            await(row(first.get(1).word));
            activity.moveToState(Lifecycle.State.CREATED);
            for (Entry word : first) library.setFavorite(word.id, true);
            activity.moveToState(Lifecycle.State.RESUMED);
            for (Entry word : first) {
                String label = Ui.actionDescription(app, R.string.unsave_word, word);
                await(allOf(withId(R.id.row_favorite), withContentDescription(label)));
            }
        }
    }

    @Test public void eachHomonymHasItsOwnSpokenBookmarkAction() {
        List<Entry> words = DictionaryRepository.get(app).list(Section.DICTIONARY, "yozmoq", 3, 0);
        Set<String> labels = new HashSet<>();
        for (Entry word : words) {
            assertEquals("yozmoq", word.word);
            labels.add(Ui.actionDescription(app, R.string.save_word, word));
        }
        assertEquals(3, labels.size());
        try (ActivityScenario<MainActivity> ignored = ActivityScenario.launch(MainActivity.class)) {
            query("yozmoq");
            await(row("yozmoq"));
            for (String label : labels) {
                onView(allOf(withId(R.id.row_favorite), withContentDescription(label)))
                        .check(matches(isDisplayed()));
            }
        }
    }

    @Test public void repeatBookmarkingPersistsAcrossActivityLaunchesAndHistoryClearing() {
        String save = app.getString(R.string.save_word, "kitob");
        String remove = app.getString(R.string.unsave_word, "kitob");
        try (ActivityScenario<MainActivity> activity = ActivityScenario.launch(MainActivity.class)) {
            query("kitob");
            await(row("kitob"));
            onView(row("kitob")).perform(click());
            read("kitob");
            // A brand new, empty library and repeated saves both crashed older versions.
            await(allOf(withId(R.id.reader_favorite), withContentDescription(save)));
            onView(withId(R.id.reader_favorite)).perform(click(), click(), click());
            await(allOf(withId(R.id.reader_favorite), withContentDescription(remove)));
            activity.recreate();
            read("kitob");
            onView(withId(R.id.reader_back)).perform(click());
            await(allOf(withId(R.id.row_favorite), withContentDescription(remove)));
            onView(withId(R.id.nav_history)).perform(click());
            await(withId(R.id.clear_section));
            onView(withId(R.id.clear_section)).perform(click());
            onView(withId(android.R.id.button2)).perform(click());
            await(row("kitob"));
            onView(withId(R.id.clear_section)).perform(click());
            onView(withId(android.R.id.button1)).perform(click());
            await(withText(R.string.empty_history));
        }
        try (ActivityScenario<MainActivity> ignored = ActivityScenario.launch(MainActivity.class)) {
            onView(withId(R.id.nav_favorites)).perform(click());
            await(row("kitob"));
            onView(allOf(withId(R.id.row_favorite), withContentDescription(remove))).perform(click());
            await(withText(R.string.empty_favorites));
            onView(withId(R.id.nav_dictionary)).perform(click());
            query("kitob");
            await(allOf(withId(R.id.row_favorite), withContentDescription(save)));
        }
    }

    @Test public void partialWordsAndAmbiguousMeaningsDoNotAutoOpenAnArbitraryEntry() {
        try (ActivityScenario<MainActivity> ignored = ActivityScenario.launch(MainActivity.class)) {
            onView(withId(R.id.search_input)).perform(replaceText("ota"), pressImeActionButton());
            await(row("ota"));
            onView(withId(R.id.reader_definition)).check(matches(not(isDisplayed())));
            query("zzxx98765");
            await(withText(R.string.not_found));
            query("ktiob");
            await(withText("kitob"));
            onView(withText("kitob")).perform(click());
            read("kitob");
            onView(withId(R.id.reader_back)).perform(click());
            await(allOf(withId(R.id.search_input), withText("kitob")));
        }
    }

    @Test public void keyboardRespectsAliasesAndAmbiguousApostrophePositions() {
        try (ActivityScenario<MainActivity> ignored = ActivityScenario.launch(MainActivity.class)) {
            onView(withId(R.id.search_input)).perform(replaceText("ogirlik"), pressImeActionButton());
            await(row("og‘irlik"));
            await(row("o‘g‘irliq"));
            onView(withId(R.id.reader_definition)).check(matches(not(isDisplayed())));
            onView(withId(R.id.search_input)).perform(replaceText("kitobdo"), pressImeActionButton());
            await(row("kitobdor"));
            onView(withId(R.id.reader_definition)).check(matches(not(isDisplayed())));
            onView(withId(R.id.nav_history)).perform(click());
            await(withText(R.string.empty_history));
            onView(withId(R.id.nav_dictionary)).perform(click());
            onView(withId(R.id.search_input)).perform(replaceText("lugat"), pressImeActionButton());
            read("lug‘at");
            onView(withId(R.id.reader_back)).perform(click());
            await(row("lug‘at"));
            onView(withId(R.id.search_input)).perform(replaceText("o‘g‘irlik"), pressImeActionButton());
            read("o‘g‘irliq");
        }
    }

    @Test public void privacyInformationIsAvailableOfflineWithoutLeavingTheApp() {
        try (ActivityScenario<MainActivity> ignored = ActivityScenario.launch(MainActivity.class)) {
            // Wait for the first layout, then target each dialog's window explicitly.
            // The activity stays visible behind it while Android switches focus.
            await(row("abad"));
            Matcher<View> about = allOf(anyOf(withId(R.id.about), withId(R.id.compact_about)),
                    isDisplayingAtLeast(90));
            await(about);
            onView(about).perform(click());
            onView(withId(R.id.about_privacy)).inRoot(isDialog())
                    .check(matches(withText(R.string.privacy_policy))).perform(click());
            onView(withId(android.R.id.message)).inRoot(isDialog())
                    .check(matches(withText(R.string.privacy_text)));
            onView(withText(R.string.open_in_browser)).inRoot(isDialog()).check(matches(isDisplayed()));
            onView(withId(android.R.id.button1)).inRoot(isDialog()).perform(click());
            await(withId(R.id.search_input));
        }
    }

    @Test public void inflectedSuggestionKeepsEveryMeaningAvailable() {
        try (ActivityScenario<MainActivity> ignored = ActivityScenario.launch(MainActivity.class)) {
            query("ёзган");
            await(withText("yozmoq"));
            onView(withText("yozmoq")).perform(click());
            await(row("yozmoq"));
            onView(withId(R.id.reader_definition)).check(matches(not(isDisplayed())));
            onView(withId(R.id.nav_history)).perform(click());
            await(withText(R.string.empty_history));
            onView(withId(R.id.nav_dictionary)).perform(click());
            query("kitoblarimdan");
            await(withText("kitob"));
            onView(withText("kitob")).perform(click());
            read("kitob");
        }
    }

    @Test @SdkSuppress(minSdkVersion = 23)
    public void selectedTextFromAnotherAppIsTrimmedAndWrongTypesAreIgnored() {
        Intent intent = new Intent(app, MainActivity.class).setAction(Intent.ACTION_PROCESS_TEXT)
                .setType("text/plain").putExtra(Intent.EXTRA_PROCESS_TEXT, "  «ЎЗБЕК»!  ");
        try (ActivityScenario<MainActivity> activity = ActivityScenario.launch(intent)) {
            await(row("o‘zbek"));
            onView(withId(R.id.search_input)).check(matches(withText("ЎЗБЕК")));
            activity.onActivity(screen -> screen.onNewIntent(new Intent(intent)
                    .putExtra(Intent.EXTRA_PROCESS_TEXT, 17)));
            onView(withId(R.id.search_input)).check(matches(withText("ЎЗБЕК")));
        }
    }
}
