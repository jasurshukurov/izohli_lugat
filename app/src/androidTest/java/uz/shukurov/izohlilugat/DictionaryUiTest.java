package uz.shukurov.izohlilugat;

import android.app.UiAutomation;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.lifecycle.Lifecycle;
import androidx.recyclerview.widget.RecyclerView;
import androidx.test.core.app.ActivityScenario;
import androidx.test.espresso.UiController;
import androidx.test.espresso.ViewAction;
import androidx.test.espresso.ViewInteraction;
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
import static androidx.test.espresso.Espresso.pressBack;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.action.ViewActions.closeSoftKeyboard;
import static androidx.test.espresso.action.ViewActions.pressImeActionButton;
import static androidx.test.espresso.action.ViewActions.replaceText;
import static androidx.test.espresso.action.ViewActions.scrollTo;
import static androidx.test.espresso.assertion.ViewAssertions.doesNotExist;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.RootMatchers.isDialog;
import static androidx.test.espresso.matcher.ViewMatchers.hasDescendant;
import static androidx.test.espresso.matcher.ViewMatchers.isDisplayed;
import static androidx.test.espresso.matcher.ViewMatchers.isChecked;
import static androidx.test.espresso.matcher.ViewMatchers.isDisplayingAtLeast;
import static androidx.test.espresso.matcher.ViewMatchers.isRoot;
import static androidx.test.espresso.matcher.ViewMatchers.withContentDescription;
import static androidx.test.espresso.matcher.ViewMatchers.withHint;
import static androidx.test.espresso.matcher.ViewMatchers.withId;
import static androidx.test.espresso.matcher.ViewMatchers.withText;
import static org.hamcrest.Matchers.allOf;
import static org.hamcrest.Matchers.anyOf;
import static org.hamcrest.Matchers.containsString;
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
                    if (SystemClock.uptimeMillis() > deadline) {
                        StringBuilder context = new StringBuilder(getDescription())
                                .append(" focus=").append(root.hasWindowFocus());
                        for (int id : new int[]{R.id.search_input, R.id.reader_word, R.id.results_count,
                                R.id.row_word, R.id.empty_title, R.id.find_count}) {
                            TextView field = root.findViewById(id);
                            if (field != null && field.isShown()) {
                                context.append(" ").append(field.getResources().getResourceEntryName(id))
                                        .append("=").append(field.getText());
                            }
                        }
                        fail(context.toString());
                    }
                    ui.loopMainThreadForAtLeast(32);
                }
            }
        });
    }

    private static ViewAction awaitWindowFrame() {
        return new ViewAction() {
            @Override public Matcher<View> getConstraints() { return isDisplayed(); }
            @Override public String getDescription() { return "Wait for the focused window to draw"; }

            @Override public void perform(UiController ui, View target) {
                // A recreated window or dialog can report a visible control
                // while its input channel and keyboard are still changing.
                // Wait for a complete frame before injecting a single tap.
                boolean[] drawn = {false};
                target.postOnAnimation(() -> target.postOnAnimation(() -> drawn[0] = true));
                long deadline = SystemClock.uptimeMillis() + 5000;
                while (!drawn[0] || !target.hasWindowFocus() || target.isLayoutRequested()) {
                    if (SystemClock.uptimeMillis() >= deadline) fail(getDescription());
                    ui.loopMainThreadForAtLeast(16);
                }
            }
        };
    }

    private static void query(String text) {
        onView(withId(R.id.search_input)).perform(replaceText(text), closeSoftKeyboard());
    }

    private static void tapAfterTransition(ViewInteraction control) {
        int[] point = new int[2];
        control.perform(awaitWindowFrame()).check((target, missing) -> {
            if (missing != null) throw missing;
            assertTrue(target.isShown() && target.hasWindowFocus() && target.isEnabled());
            target.getLocationOnScreen(point);
            point[0] += target.getWidth() / 2;
            point[1] += target.getHeight() / 2;
        });
        // Don't wait for a renderer fence between DOWN and UP. On a busy
        // Android 12L tablet Espresso can turn that wait into a long press.
        UiAutomation ui = InstrumentationRegistry.getInstrumentation().getUiAutomation();
        long down = SystemClock.uptimeMillis();
        for (int action : new int[]{MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP}) {
            MotionEvent event = MotionEvent.obtain(down, SystemClock.uptimeMillis(),
                    action, point[0], point[1], 0);
            event.setSource(InputDevice.SOURCE_TOUCHSCREEN);
            try {
                assertTrue(ui.injectInputEvent(event, action == MotionEvent.ACTION_UP));
            } finally {
                event.recycle();
            }
        }
    }

    private static Matcher<View> row(String word) {
        return allOf(withId(R.id.row_word), withText(word));
    }

    private static void read(String word) {
        await(allOf(withId(R.id.reader_word), withText(word)));
        onView(withId(R.id.reader_definition)).check(matches(not(withText(""))));
    }

    @Test public void tappingTheActiveTabStopsAnEarlierListFling() {
        try (ActivityScenario<MainActivity> activity = ActivityScenario.launch(MainActivity.class)) {
            await(row("abad"));
            activity.onActivity(screen -> {
                RecyclerView list = screen.findViewById(R.id.word_list);
                assertTrue(list.fling(0, 8000));
                assertEquals(RecyclerView.SCROLL_STATE_SETTLING, list.getScrollState());
                screen.findViewById(R.id.nav_dictionary).performClick();
                assertEquals(RecyclerView.SCROLL_STATE_IDLE, list.getScrollState());
            });
            await(row("abad"));
        }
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

    @Test @SdkSuppress(maxSdkVersion = 25)
    public void recreatingWithAnOpenTooltipClosesTheOldHint() {
        try (ActivityScenario<MainActivity> activity = ActivityScenario.launch(MainActivity.class)) {
            onView(withId(R.id.search_input)).perform(replaceText("kitob"), pressImeActionButton());
            read("kitob");
            activity.onActivity(screen -> assertTrue(screen.findViewById(R.id.reader_find).performLongClick()));
            int hint = com.google.android.material.R.id.snackbar_text;
            await(allOf(withId(hint), withText(R.string.find_in_definition)));
            activity.recreate();
            read("kitob");
            onView(withId(hint)).check(doesNotExist());
            activity.onActivity(screen -> assertTrue(screen.findViewById(R.id.reader_find).performLongClick()));
            await(allOf(withId(hint), withText(R.string.find_in_definition)));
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
            tapAfterTransition(onView(withId(R.id.find_close)).perform(closeSoftKeyboard()));
            await(allOf(withId(R.id.reader_find), withContentDescription("Izohdan qidirish")));
            await(allOf(withId(R.id.reader_back), isDisplayingAtLeast(90)));
            onView(withId(R.id.reader_find)).check(matches(withContentDescription("Izohdan qidirish")));
            tapAfterTransition(onView(withId(R.id.reader_back)));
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
            await(allOf(withId(R.id.find_count), withText("0/0"), withContentDescription(R.string.no_match)));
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

    @Test public void longDefinitionSearchWrapsWithoutClippingOrRepeatedVisits() {
        try (ActivityScenario<MainActivity> activity = ActivityScenario.launch(MainActivity.class)) {
            onView(withId(R.id.search_input)).perform(replaceText("bosh"), pressImeActionButton());
            read("bosh");
            onView(withId(R.id.reader_find)).perform(click());
            onView(withId(R.id.find_input)).perform(replaceText("a"), closeSoftKeyboard());
            await(allOf(withId(R.id.find_count), withText(startsWith("1/"))));
            // Reflowing the long article can stall Espresso between DOWN and
            // UP long enough to open the tooltip instead of taking one step.
            tapAfterTransition(onView(withId(R.id.find_previous)));
            await(allOf(withId(R.id.find_count), not(withText(startsWith("1/")))));
            activity.onActivity(screen -> {
                TextView count = screen.findViewById(R.id.find_count);
                int total = LookupText.matches(screen.<TextView>findViewById(R.id.reader_definition)
                        .getText().toString(), "a").size();
                assertTrue(total > 1000);
                int format = count.getMaxLines() > 1 ? R.string.stacked_match_position : R.string.match_position;
                assertEquals(app.getString(format, total, total), count.getText().toString());
                assertEquals(app.getString(R.string.match_announcement, total, total),
                        count.getContentDescription().toString());
                assertTrue(screen.findViewById(R.id.find_input).getWidth() > 0);
                assertTrue(count.getLineCount() > 0);
                assertTrue(count.getLineCount() <= screen.getResources().getInteger(R.integer.find_count_lines));
                for (int line = 0; line < count.getLineCount(); line++) {
                    assertEquals(0, count.getLayout().getEllipsisCount(line));
                }
                assertEquals(count.length(), count.getLayout().getLineEnd(count.getLineCount() - 1));
            });
            tapAfterTransition(onView(withId(R.id.find_next)));
            await(allOf(withId(R.id.find_count), withText(startsWith("1/"))));
            assertEquals(1, DictionaryRepository.get(app).count(Section.HISTORY, ""));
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

    @Test public void systemBackClosesFindThenTheReaderThenTheFilter() {
        try (ActivityScenario<MainActivity> ignored = ActivityScenario.launch(MainActivity.class)) {
            onView(withId(R.id.search_input)).perform(replaceText("КИТОБ"), pressImeActionButton());
            read("kitob");
            onView(withId(R.id.reader_find)).perform(click());
            onView(withId(R.id.find_input)).perform(replaceText("kitob"), closeSoftKeyboard());
            pressBack();
            await(allOf(withId(R.id.reader_find), withContentDescription("Izohdan qidirish")));
            pressBack();
            await(row("kitob"));
            onView(withId(R.id.search_input)).check(matches(withText("КИТОБ")));
            pressBack();
            await(row("abad"));
            onView(withId(R.id.search_input)).check(matches(withText("")));
        }
    }

    private static void control(MainActivity screen, int key, int repeat) {
        long now = SystemClock.uptimeMillis();
        assertTrue(screen.dispatchKeyShortcutEvent(new KeyEvent(
                now, now, KeyEvent.ACTION_DOWN, key, repeat, KeyEvent.META_CTRL_ON)));
    }

    @Test public void returningFromEmptyListsPreservesTheDictionaryQuery() {
        try (ActivityScenario<MainActivity> activity = ActivityScenario.launch(MainActivity.class)) {
            query("КИТОБ");
            await(row("kitob"));
            for (int tab : new int[]{R.id.nav_favorites, R.id.nav_history}) {
                onView(withId(tab)).perform(click());
                await(withText(R.string.open_dictionary));
                onView(withId(R.id.retry)).perform(scrollTo(), click());
                onView(withId(R.id.search_input)).check(matches(withText("КИТОБ")));
                await(row("kitob"));
            }
            onView(withId(R.id.nav_favorites)).perform(click());
            query("bahor");
            await(withText(R.string.search_dictionary));
            onView(withId(R.id.retry)).perform(scrollTo(), click());
            await(row("bahor"));
            onView(withId(R.id.search_input)).check(matches(withText("bahor")));
        }
    }

    @Test public void holdingEscapeClosesOnlyFind() {
        try (ActivityScenario<MainActivity> activity = ActivityScenario.launch(MainActivity.class)) {
            onView(withId(R.id.search_input)).perform(replaceText("kitob"), pressImeActionButton());
            read("kitob");
            onView(withId(R.id.reader_find)).perform(click());
            onView(withId(R.id.find_input)).perform(closeSoftKeyboard());
            activity.onActivity(screen -> {
                for (int repeat = 0; repeat < 3; repeat++) {
                    int key = KeyEvent.KEYCODE_ESCAPE;
                    screen.dispatchKeyEvent(new KeyEvent(0, 0, KeyEvent.ACTION_DOWN, key, repeat));
                }
                screen.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ESCAPE));
            });
            onView(withId(R.id.find_input)).check(matches(not(isDisplayed())));
            read("kitob");
        }
    }

    @Test public void keyboardShortcutsPreserveQueriesAndAHeldKeyOnlySavesOnce() {
        try (ActivityScenario<MainActivity> activity = ActivityScenario.launch(MainActivity.class)) {
            onView(withId(R.id.search_input)).perform(replaceText("КИТОБ"), pressImeActionButton());
            read("kitob");
            activity.onActivity(screen -> {
                control(screen, KeyEvent.KEYCODE_D, 0);
                control(screen, KeyEvent.KEYCODE_D, 1);
                control(screen, KeyEvent.KEYCODE_2, 0);
            });
            await(row("kitob"));
            onView(withId(R.id.section_title)).check(matches(withText(R.string.favorites_title)));
            query("yozmoq");
            await(withText(R.string.no_match));
            activity.onActivity(screen -> control(screen, KeyEvent.KEYCODE_3, 0));
            await(row("kitob"));
            onView(withId(R.id.section_title)).check(matches(withText(R.string.history_title)));
            activity.onActivity(screen -> control(screen, KeyEvent.KEYCODE_1, 0));
            await(row("kitob"));
            onView(withId(R.id.search_input)).check(matches(withText("КИТОБ")));
            activity.onActivity(screen -> control(screen, KeyEvent.KEYCODE_2, 0));
            await(withText(R.string.no_match));
            onView(withId(R.id.search_input)).check(matches(withText("yozmoq")));
        }
    }

    @Test public void goAndDoneOnSoftKeyboardsSubmitSearchAndFind() {
        try (ActivityScenario<MainActivity> activity = ActivityScenario.launch(MainActivity.class)) {
            query("bahor");
            activity.onActivity(screen -> screen.<EditText>findViewById(R.id.search_input)
                    .onEditorAction(EditorInfo.IME_ACTION_GO));
            read("bahor");
            onView(withId(R.id.reader_find)).perform(click());
            onView(withId(R.id.find_input)).perform(replaceText("bahor"), closeSoftKeyboard());
            await(allOf(withId(R.id.find_count), withText(startsWith("1/"))));
            activity.onActivity(screen -> screen.<EditText>findViewById(R.id.find_input)
                    .onEditorAction(EditorInfo.IME_ACTION_DONE));
            await(allOf(withId(R.id.find_count), withText(startsWith("2/"))));
        }
    }

    @Test public void readingPreferencesFollowChangesInOtherWindows() {
        SharedPreferences settings = app.getSharedPreferences("MyPref", Context.MODE_PRIVATE);
        settings.edit().clear().apply();
        try (ActivityScenario<MainActivity> activity = ActivityScenario.launch(MainActivity.class)) {
            onView(withId(R.id.search_input)).perform(replaceText("kitob"), pressImeActionButton());
            read("kitob");
            float[] sizes = new float[3];
            activity.onActivity(screen -> {
                TextView definition = screen.findViewById(R.id.reader_definition);
                sizes[0] = definition.getTextSize();
                settings.edit().putInt("fontsize", 21).apply();
                sizes[1] = definition.getTextSize();
            });
            assertTrue(sizes[1] > sizes[0]);
            activity.moveToState(Lifecycle.State.CREATED);
            settings.edit().putInt("fontsize", 28).putBoolean("show_previews", false).apply();
            activity.moveToState(Lifecycle.State.RESUMED);
            read("kitob");
            activity.onActivity(screen -> sizes[2] = screen.<TextView>findViewById(R.id.reader_definition)
                    .getTextSize());
            assertTrue(sizes[2] > sizes[1]);
            tapAfterTransition(onView(withId(R.id.reader_back)));
            await(row("kitob"));
            activity.onActivity(screen -> {
                View first = screen.<androidx.recyclerview.widget.RecyclerView>findViewById(R.id.word_list)
                        .getChildAt(0);
                assertEquals(View.GONE, first.findViewById(R.id.row_snippet).getVisibility());
            });
        } finally {
            settings.edit().clear().apply();
        }
    }

    @Test public void unfinishedSettingsSurviveRecreationAndCancelLeavesPreferencesAlone() {
        SharedPreferences settings = app.getSharedPreferences("MyPref", Context.MODE_PRIVATE);
        settings.edit().clear().apply();
        try (ActivityScenario<MainActivity> activity = ActivityScenario.launch(MainActivity.class)) {
            await(row("abad"));
            activity.onActivity(MainActivity::showSettings);
            onView(withId(R.id.font_larger)).inRoot(isDialog()).perform(scrollTo(), awaitWindowFrame(), click());
            onView(withId(R.id.font_value)).inRoot(isDialog()).check(matches(withText("19")));
            onView(withId(R.id.theme_night)).inRoot(isDialog()).perform(scrollTo(), click());
            onView(withId(R.id.show_previews)).inRoot(isDialog()).perform(scrollTo(), click());
            onView(withId(R.id.theme_night)).inRoot(isDialog()).check(matches(isChecked()));
            onView(withId(R.id.show_previews)).inRoot(isDialog()).check(matches(not(isChecked())));
            activity.recreate();
            onView(withId(R.id.font_value)).inRoot(isDialog()).check(matches(withText("19")));
            onView(withId(R.id.theme_night)).inRoot(isDialog()).check(matches(isChecked()));
            onView(withId(R.id.show_previews)).inRoot(isDialog()).check(matches(not(isChecked())));
            onView(withId(android.R.id.button2)).inRoot(isDialog()).perform(click());
            await(row("abad"));
            assertTrue(settings.getAll().isEmpty());
        } finally {
            settings.edit().clear().apply();
        }
    }

    @Test public void restoringClearConfirmationNeverClearsAListWithoutConsent() {
        DictionaryRepository library = DictionaryRepository.get(app);
        Entry word = library.list(Section.DICTIONARY, "kitob", 1, 0).get(0);
        library.setFavorite(word.id, true);
        try (ActivityScenario<MainActivity> activity = ActivityScenario.launch(MainActivity.class)) {
            onView(withId(R.id.nav_favorites)).perform(click());
            await(row("kitob"));
            onView(withId(R.id.clear_section)).perform(click());
            onView(withText(R.string.clear_favorites)).inRoot(isDialog()).check(matches(isDisplayed()));
            activity.recreate();
            onView(withText(R.string.clear_favorites)).inRoot(isDialog()).check(matches(isDisplayed()));
            assertEquals(1, library.count(Section.FAVORITES, ""));
            onView(withId(android.R.id.button2)).inRoot(isDialog()).perform(click());
            await(row("kitob"));
            assertEquals(1, library.count(Section.FAVORITES, ""));
        }
    }

    @Test public void meaningPickerStillTargetsTheOpenWordAfterRecreation() {
        try (ActivityScenario<MainActivity> activity = ActivityScenario.launch(MainActivity.class)) {
            onView(withId(R.id.search_input)).perform(replaceText("bosh"), pressImeActionButton());
            read("bosh");
            onView(withId(R.id.reader_senses)).perform(click());
            onView(withText(startsWith("1. "))).inRoot(isDialog()).check(matches(isDisplayed()));
            activity.recreate();
            tapAfterTransition(onView(withText(startsWith("3. "))).inRoot(isDialog()));
            // Android 5 may still expose the closing dialog as Espresso's
            // default root until the reader receives its next frame.
            onView(isRoot()).inRoot(not(isDialog())).perform(awaitWindowFrame());
            // The header scrolls out of view when jumping to a later meaning.
            onView(withId(R.id.reader_word)).inRoot(not(isDialog())).check(matches(withText("bosh")));
            activity.onActivity(screen -> assertTrue(screen.findViewById(R.id.reader_scroll).getScrollY() > 0));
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
            tapAfterTransition(onView(withId(R.id.reader_back)));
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
        List<Entry> words = DictionaryRepository.get(app).list(Section.DICTIONARY, "yozmoq", 4, 0);
        Set<String> labels = new HashSet<>();
        for (Entry word : words) {
            assertEquals("yozmoq", word.word);
            labels.add(Ui.actionDescription(app, R.string.save_word, word));
        }
        assertEquals(4, labels.size());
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
            tapAfterTransition(onView(withId(R.id.reader_back)));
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
            tapAfterTransition(onView(withId(R.id.reader_back)));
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
            tapAfterTransition(onView(withId(R.id.reader_back)));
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
    public void processTextPreservesTheExactMeaningOfAPrintedAlias() {
        Intent intent = new Intent(app, MainActivity.class).setAction(Intent.ACTION_PROCESS_TEXT)
                .setType("text/plain").putExtra(Intent.EXTRA_PROCESS_TEXT, "«(АКС(2))!»");
        try (ActivityScenario<MainActivity> activity = ActivityScenario.launch(intent)) {
            await(allOf(withId(R.id.search_input), withText("АКС(2)")));
            onView(withId(R.id.search_input)).perform(pressImeActionButton());
            read("aks");
            onView(withId(R.id.reader_definition)).check(matches(withText(containsString("jin, ajina"))));
            activity.onActivity(screen -> screen.onNewIntent(new Intent(intent)
                    .putExtra(Intent.EXTRA_PROCESS_TEXT, "БОРЖОМ[И]")));
            await(allOf(withId(R.id.search_input), withText("БОРЖОМ[И]")));
            onView(withId(R.id.search_input)).perform(pressImeActionButton());
            read("borjomi");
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
