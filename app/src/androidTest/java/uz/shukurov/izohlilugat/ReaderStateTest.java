package uz.shukurov.izohlilugat;

import android.app.Application;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;
import android.graphics.Rect;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.text.Layout;
import android.view.ActionMode;
import android.view.InputDevice;
import android.view.Menu;
import android.view.MenuItem;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatDelegate;
import androidx.core.view.OneShotPreDrawListener;
import androidx.lifecycle.Lifecycle;
import androidx.lifecycle.ViewModelProvider;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.filters.SdkSuppress;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import uz.shukurov.izohlilugat.data.DictionaryRepository;
import uz.shukurov.izohlilugat.data.Entry;
import uz.shukurov.izohlilugat.data.Section;

import static androidx.test.espresso.Espresso.onData;
import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.action.ViewActions.closeSoftKeyboard;
import static androidx.test.espresso.action.ViewActions.scrollTo;
import static androidx.test.espresso.matcher.RootMatchers.isDialog;
import static androidx.test.espresso.matcher.RootMatchers.isPlatformPopup;
import static androidx.test.espresso.matcher.ViewMatchers.isAssignableFrom;
import static androidx.test.espresso.matcher.ViewMatchers.withId;
import static androidx.test.espresso.matcher.ViewMatchers.withText;
import static org.hamcrest.CoreMatchers.anything;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

@RunWith(AndroidJUnit4.class)
public final class ReaderStateTest {
    private Application app;
    private DictionaryRepository library;
    private DictionaryViewModel model;
    private long otherWord;

    @Before public void createModel() {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        app = (Application) context.getApplicationContext();
        assertTrue(app instanceof DictionaryTestRunner.TestApplication);
        library = DictionaryRepository.get(app);
        library.clear(Section.HISTORY);
        otherWord = library.list(Section.DICTIONARY, "abad", 1, 0).get(0).id;
        main(() -> {
            model = new DictionaryViewModel(app);
            model.initialize(null);
        });
        awaitResults();
    }

    @After public void destroyModel() {
        if (model != null) main(model::onCleared);
    }

    private static void main(Runnable action) {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(action);
    }

    private void awaitResults() {
        long deadline = SystemClock.uptimeMillis() + 15000;
        AtomicBoolean ready = new AtomicBoolean();
        while (SystemClock.uptimeMillis() < deadline) {
            main(() -> {
                DictionaryViewModel.Reader reader = model.reader.getValue();
                ready.set(model.results.getValue() != null
                        && (reader == null || reader.entry != null || reader.failed));
            });
            if (ready.get()) return;
            SystemClock.sleep(15);
        }
        fail("The query or reader did not finish");
    }

    private static void awaitLayout(ActivityScenario<MainActivity> activity, int id) {
        long deadline = SystemClock.uptimeMillis() + 15000;
        AtomicBoolean ready = new AtomicBoolean();
        while (SystemClock.uptimeMillis() < deadline) {
            activity.onActivity(screen -> {
                View view = screen.findViewById(id);
                ready.set(screen.hasWindowFocus() && view.isShown() && view.getHeight() > 0
                        && !view.isLayoutRequested() && !view.getRootView().isLayoutRequested());
            });
            if (ready.get()) return;
            SystemClock.sleep(15);
        }
        fail("The reader did not finish laying out view " + id);
    }

    private static void shortWindow(ActivityScenario<MainActivity> activity) {
        awaitLayout(activity, R.id.word_list);
        onView(withId(R.id.search_input)).perform(closeSoftKeyboard());
        // The previous activity's keyboard insets may still be animating out.
        // Size the available space, even if those insets change on the next draw.
        long deadline = SystemClock.uptimeMillis() + 15000;
        AtomicBoolean measured = new AtomicBoolean();
        while (SystemClock.uptimeMillis() < deadline) {
            activity.onActivity(screen -> {
                View pane = screen.findViewById(R.id.content);
                ViewGroup.LayoutParams params = pane.getLayoutParams();
                int width = Ui.dp(screen, 320) + pane.getPaddingLeft() + pane.getPaddingRight();
                int height = Ui.dp(screen, 168) + pane.getPaddingTop() + pane.getPaddingBottom();
                if (params.width != width || params.height != height) {
                    params.width = width;
                    params.height = height;
                    pane.setLayoutParams(params);
                } else if (!pane.isLayoutRequested() && screen.findViewById(R.id.compact_menu).isShown()) {
                    measured.set(true);
                }
            });
            if (measured.get()) break;
            SystemClock.sleep(15);
        }
        assertTrue("Short window did not expose its menu", measured.get());
        awaitLayout(activity, R.id.compact_menu);
    }

    @Test public void shortWindowKeepsListNavigationAndReaderReachable() {
        try (ActivityScenario<MainActivity> activity = ActivityScenario.launch(MainActivity.class)) {
            shortWindow(activity);
            activity.onActivity(screen -> {
                assertTrue(screen.findViewById(R.id.word_list).getHeight() >= Ui.dp(screen, 88));
                assertFalse(screen.findViewById(R.id.navigation).isShown());
                assertFalse(screen.findViewById(R.id.results_bar).isShown());
            });
            onView(withId(R.id.compact_menu)).perform(click());
            onData(anything()).inRoot(isPlatformPopup()).atPosition(1).perform(click());
            awaitLayout(activity, R.id.compact_menu);
            activity.onActivity(screen -> assertEquals(Section.FAVORITES,
                    new ViewModelProvider(screen).get(DictionaryViewModel.class).section()));
            onView(withId(R.id.compact_menu)).perform(click());
            onData(anything()).inRoot(isPlatformPopup()).atPosition(0).perform(click());
            awaitLayout(activity, R.id.word_list);
            activity.onActivity(screen -> {
                EditText field = screen.findViewById(R.id.search_input);
                field.setText("ko‘z");
                field.onEditorAction(EditorInfo.IME_ACTION_SEARCH);
                // Open the menu before the debounced query resolves. The reader
                // must dismiss it and receive window focus without another tap.
                assertTrue(screen.findViewById(R.id.compact_menu).performClick());
            });
            awaitLayout(activity, R.id.reader_definition);
            activity.onActivity(screen -> {
                assertTrue(screen.findViewById(R.id.reader_scroll).getHeight() >= Ui.dp(screen, 88));
                assertTrue(screen.findViewById(R.id.reader_back).isShown());
                screen.findViewById(R.id.reader_find).performClick();
            });
            onView(withId(R.id.find_input)).perform(closeSoftKeyboard());
            awaitLayout(activity, R.id.find_input);
            activity.onActivity(screen -> {
                assertTrue(screen.findViewById(R.id.reader_scroll).getHeight() >= Ui.dp(screen, 88));
                assertTrue(screen.findViewById(R.id.find_close).isShown());
                assertFalse(screen.findViewById(R.id.reader_bar).isShown());
                screen.findViewById(R.id.find_close).performClick();
                screen.findViewById(R.id.reader_back).performClick();
            });
            awaitLayout(activity, R.id.word_list);
        }
    }

    @Test public void shortDialogsLeaveRoomForLettersAndSelectTheRightSense() {
        try (ActivityScenario<MainActivity> activity = ActivityScenario.launch(MainActivity.class)) {
            shortWindow(activity);
            onView(withId(R.id.compact_menu)).perform(click());
            onData(anything()).inRoot(isPlatformPopup()).atPosition(3).perform(click());
            onView(withText(R.string.alphabet)).inRoot(isDialog()).check((heading, missing) -> {
                if (missing != null) throw missing;
                assertTrue(heading.getParent().getParent() instanceof ScrollView);
                ScrollView body = (ScrollView) heading.getParent().getParent();
                // A dialog has a separate window. Reserve its 10 dp inset on each side.
                View content = heading.getRootView().findViewById(android.R.id.content);
                Context context = content.getContext();
                content.measure(View.MeasureSpec.makeMeasureSpec(Ui.dp(context, 300), View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(Ui.dp(context, 148), View.MeasureSpec.EXACTLY));
                assertTrue(body.getMeasuredHeight() >= Ui.dp(context, 48));
                content.requestLayout();
            });
            onView(withText("B")).inRoot(isDialog()).perform(scrollTo(), click());
            awaitLayout(activity, R.id.word_list);
            activity.onActivity(screen -> {
                EditText field = screen.findViewById(R.id.search_input);
                field.setText("bosh");
                field.onEditorAction(EditorInfo.IME_ACTION_SEARCH);
            });
            awaitLayout(activity, R.id.reader_definition);
            activity.onActivity(screen -> screen.findViewById(R.id.reader_senses).performClick());
            onView(isAssignableFrom(ListView.class)).inRoot(isDialog()).check((view, missing) -> {
                if (missing != null) throw missing;
                ListView list = (ListView) view;
                assertEquals(1, list.getHeaderViewsCount());
                assertFalse(list.getAdapter().isEnabled(0));
                assertTrue(list.getItemAtPosition(3).toString().startsWith("3. "));
                assertTrue(list.performItemClick(list.getAdapter().getView(3, null, list), 3,
                        list.getItemIdAtPosition(3)));
            });
            awaitLayout(activity, R.id.reader_definition);
            activity.onActivity(screen -> {
                TextView definition = screen.findViewById(R.id.reader_definition);
                int third = new DefinitionText(definition.getText().toString()).numbers.get(2).start;
                int expected = lineTop(definition, third) - Ui.dp(screen, 12);
                assertEquals(expected, screen.findViewById(R.id.reader_scroll).getScrollY());
            });
        }
    }

    @Test public void phraseSearchRevealsTheExpressionOnceAndRespectsManualScrolling() {
        try (ActivityScenario<MainActivity> activity = ActivityScenario.launch(MainActivity.class)) {
            activity.onActivity(screen -> {
                EditText field = screen.findViewById(R.id.search_input);
                field.setText("кўзингга қара");
                field.onEditorAction(EditorInfo.IME_ACTION_SEARCH);
            });
            awaitLayout(activity, R.id.reader_definition);
            activity.onActivity(screen -> {
                TextView definition = screen.findViewById(R.id.reader_definition);
                ScrollView scroll = screen.findViewById(R.id.reader_scroll);
                int offset = definition.getText().toString().indexOf("Ko‘zingga qara");
                assertTrue(offset > 6000);
                Layout layout = definition.getLayout();
                int line = layout.getLineForOffset(offset);
                int top = definition.getTop() + definition.getTotalPaddingTop() - scroll.getScrollY();
                assertTrue(top + layout.getLineTop(line) >= 0);
                assertTrue(top + layout.getLineBottom(line) <= scroll.getHeight());
                scroll.scrollTo(0, 0);
            });
            activity.recreate();
            awaitLayout(activity, R.id.reader_definition);
            activity.onActivity(screen -> assertEquals(0, screen.findViewById(R.id.reader_scroll).getScrollY()));
        }
    }

    private static DictionaryViewModel.Reader awaitChangedReader(DictionaryViewModel window,
                                                                  DictionaryViewModel.Reader previous) {
        long deadline = SystemClock.uptimeMillis() + 15000;
        while (SystemClock.uptimeMillis() < deadline) {
            DictionaryViewModel.Reader current = window.reader.getValue();
            if (current != null && current != previous && current.entry != null) return current;
            SystemClock.sleep(15);
        }
        throw new AssertionError("The new reader did not finish loading");
    }

    @Test public void stoppedReaderRevealsANewPhraseButKeepsProgressOnLibraryUpdates() {
        try (ActivityScenario<MainActivity> activity = ActivityScenario.launch(MainActivity.class)) {
            AtomicReference<DictionaryViewModel> reference = new AtomicReference<>();
            activity.onActivity(screen -> {
                reference.set(new ViewModelProvider(screen).get(DictionaryViewModel.class));
                EditText field = screen.findViewById(R.id.search_input);
                field.setText("ko‘z");
                field.onEditorAction(EditorInfo.IME_ACTION_SEARCH);
            });
            awaitLayout(activity, R.id.reader_definition);
            DictionaryViewModel window = reference.get();
            DictionaryViewModel.Reader original = window.reader.getValue();
            activity.onActivity(screen -> {
                screen.findViewById(R.id.reader_find).performClick();
                screen.<EditText>findViewById(R.id.find_input).setText("zzxx98765");
            });
            awaitLayout(activity, R.id.find_input);
            onView(withId(R.id.find_input)).perform(closeSoftKeyboard());

            // Only the latest value reaches this window when it resumes.
            activity.moveToState(Lifecycle.State.CREATED);
            main(() -> {
                window.filter("ko‘zingga qara");
                window.submit();
            });
            DictionaryViewModel.Reader phrase = awaitChangedReader(window, original);
            assertEquals(original.id, phrase.id);
            assertTrue(phrase.entry.phraseStart > 6000);
            activity.moveToState(Lifecycle.State.RESUMED);
            awaitLayout(activity, R.id.reader_definition);
            activity.onActivity(screen -> {
                assertFalse(screen.findViewById(R.id.find_input).isShown());
                ScrollView scroll = screen.findViewById(R.id.reader_scroll);
                TextView definition = screen.findViewById(R.id.reader_definition);
                int top = lineTop(definition, phrase.entry.phraseStart) - scroll.getScrollY();
                assertTrue(top >= 0 && top < scroll.getHeight());
                scroll.scrollTo(0, 0);
                window.libraryChanged(Section.FAVORITES, phrase.id, !phrase.entry.favorite);
            });
            DictionaryViewModel.Reader changed = window.reader.getValue();
            assertEquals(!phrase.entry.favorite, changed.entry.favorite);
            main(window::libraryAvailabilityChanged);
            DictionaryViewModel.Reader refreshed = awaitChangedReader(window, changed);
            assertEquals(phrase.entry.phraseStart, refreshed.entry.phraseStart);
            awaitLayout(activity, R.id.reader_definition);
            activity.onActivity(screen -> assertEquals(0, screen.findViewById(R.id.reader_scroll).getScrollY()));
        }
    }

    @Test public void aDraftForAnotherPhraseDoesNotRetargetTheSavedReader() {
        main(() -> {
            model.filter("sir boy bermoq");
            model.submit();
        });
        DictionaryViewModel.Reader phrase = awaitChangedReader(model, null);
        assertTrue(phrase.entry.phraseStart > 0);
        main(() -> {
            // Both expressions are indexed under the same entry, boy.
            model.filter("boy bermoq");
            Bundle saved = new Bundle();
            model.save(saved);
            model.onCleared();
            model = new DictionaryViewModel(app);
            model.initialize(saved);
        });
        awaitResults();
        DictionaryViewModel.Reader restored = model.reader.getValue();
        assertEquals(phrase.id, restored.id);
        assertEquals(phrase.entry.phraseStart, restored.entry.phraseStart);
        main(model::submit);
        DictionaryViewModel.Reader second = awaitChangedReader(model, restored);
        assertEquals(phrase.id, second.id);
        assertEquals(0, second.entry.phraseStart);
    }

    private static void openFind(ActivityScenario<MainActivity> activity) {
        activity.onActivity(screen -> {
            EditText field = screen.findViewById(R.id.search_input);
            field.setText("bosh");
            field.onEditorAction(EditorInfo.IME_ACTION_SEARCH);
        });
        awaitLayout(activity, R.id.reader_definition);
        activity.onActivity(screen -> screen.findViewById(R.id.reader_find).performClick());
        awaitLayout(activity, R.id.find_input);
        onView(withId(R.id.find_input)).perform(closeSoftKeyboard());
    }

    private static int lineTop(TextView definition, int offset) {
        Layout text = definition.getLayout();
        return definition.getTop() + definition.getTotalPaddingTop()
                + text.getLineTop(text.getLineForOffset(offset));
    }

    @Test @SuppressWarnings("deprecation")
    public void touchingAVisibleWordDoesNotScrollTheEntireDefinitionIntoView() {
        try (ActivityScenario<MainActivity> activity = ActivityScenario.launch(MainActivity.class)) {
            activity.onActivity(screen -> {
                EditText field = screen.findViewById(R.id.search_input);
                field.setText("bosh");
                field.onEditorAction(EditorInfo.IME_ACTION_SEARCH);
            });
            awaitLayout(activity, R.id.reader_definition);
            InstrumentationRegistry.getInstrumentation().setInTouchMode(true);
            activity.onActivity(screen -> {
                ScrollView scroll = screen.findViewById(R.id.reader_scroll);
                TextView article = screen.findViewById(R.id.reader_definition);
                assertTrue(article.getHeight() > scroll.getHeight());
                assertTrue(article.isInTouchMode());
                scroll.scrollTo(0, 0);
                assertTrue(article.requestFocus());
                assertEquals(0, scroll.getScrollY());
                // Some OS versions request the full bounds again from onFocusChanged.
                article.requestRectangleOnScreen(new Rect(0, 0, article.getWidth(), article.getHeight()), true);
                assertEquals(0, scroll.getScrollY());
                // A drag handle or accessibility action still needs to reveal
                // a particular line beyond the bottom of the viewport.
                int end = article.getHeight();
                article.requestRectangleOnScreen(new Rect(0, end - 24, 40, end), true);
                assertTrue(scroll.getScrollY() > 0);
            });
        }
    }

    @Test @SdkSuppress(minSdkVersion = 23)
    public void recreationFinishesTheSelectionToolbar() {
        AtomicBoolean finished = new AtomicBoolean();
        try (ActivityScenario<MainActivity> activity = ActivityScenario.launch(MainActivity.class)) {
            activity.onActivity(screen -> {
                EditText input = screen.findViewById(R.id.search_input);
                input.setText("kitob");
                input.requestFocus();
                input.setSelection(1, 4);
                ActionMode toolbar = input.startActionMode(new ActionMode.Callback() {
                    @Override public boolean onCreateActionMode(ActionMode mode, Menu menu) {
                        menu.add("Nusxalash");
                        return true;
                    }
                    @Override public boolean onPrepareActionMode(ActionMode mode, Menu menu) { return false; }
                    @Override public boolean onActionItemClicked(ActionMode mode, MenuItem item) { return false; }
                    @Override public void onDestroyActionMode(ActionMode mode) { finished.set(true); }
                }, ActionMode.TYPE_FLOATING);
                assertNotNull(toolbar);
                assertFalse(finished.get());
                if (Build.VERSION.SDK_INT >= 37) {
                    assertEquals(ActionMode.TYPE_PRIMARY, toolbar.getType());
                    assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS,
                            screen.findViewById(R.id.masthead).getImportantForAccessibility());
                }
            });
            InstrumentationRegistry.getInstrumentation().waitForIdleSync();
            activity.recreate();
            assertTrue("The old window still owns its selection toolbar", finished.get());
            activity.onActivity(screen -> {
                EditText input = screen.findViewById(R.id.search_input);
                assertEquals("kitob", input.getText().toString());
                assertEquals(1, input.getSelectionStart());
                assertEquals(4, input.getSelectionEnd());
            });
        }
    }

    @Test public void searchCaretSurvivesRecreationAndRejectsStaleOrInvalidSelections() {
        try (ActivityScenario<MainActivity> activity = ActivityScenario.launch(MainActivity.class)) {
            activity.onActivity(screen -> {
                EditText field = screen.findViewById(R.id.search_input);
                field.requestFocus();
                field.setText("КИТОБ");
                field.setSelection(2);
            });
            activity.recreate();
            activity.onActivity(screen -> {
                EditText field = screen.findViewById(R.id.search_input);
                assertEquals("КИТОБ", field.getText().toString());
                assertEquals(2, field.getSelectionStart());
                assertEquals(2, field.getSelectionEnd());
                MainActivity.restoreSelection(field, "kitob", new int[]{0, 5});
                MainActivity.restoreSelection(field, "КИТОБ", new int[]{-1, 3});
                MainActivity.restoreSelection(field, "КИТОБ", new int[]{1, 6});
                assertEquals(2, field.getSelectionStart());
                assertEquals(2, field.getSelectionEnd());
            });
        }
    }

    @Test public void anotherRecreationDuringColdStartKeepsThePendingPassage() {
        long id = library.list(Section.DICTIONARY, "bosh", 1, 0).get(0).id;
        Bundle prior = new Bundle();
        prior.putLong("reader.id", id);
        prior.putLong("reader.rendered", id);
        prior.putInt("reader.line", 680);
        prior.putInt("reader.scroll", 920);
        prior.putString("reader.find", "bosh");
        prior.putIntArray("reader.selection", new int[]{1, 3});
        prior.putInt("reader.hit", 2);
        prior.putBoolean("reader.hit.offscreen", true);
        try (ActivityScenario<MainActivity> activity = ActivityScenario.launch(MainActivity.class)) {
            activity.onActivity(screen -> {
                // A new model simulates process loss. Keep both saves on one
                // main-thread turn so no database callback can race the test.
                model.onCleared();
                model = new DictionaryViewModel(app);
                model.initialize(prior);
                ReaderPane pane = new ReaderPane(screen, model, prior, 18);
                pane.show(model.reader.getValue());
                assertNull(model.reader.getValue().entry);
                Bundle saved = new Bundle();
                model.save(saved);
                pane.save(saved);
                assertEquals(id, saved.getLong("reader.id"));
                assertEquals(id, saved.getLong("reader.rendered"));
                assertEquals(680, saved.getInt("reader.line"));
                assertEquals(920, saved.getInt("reader.scroll"));
                assertEquals("bosh", saved.getString("reader.find"));
                assertArrayEquals(new int[]{1, 3}, saved.getIntArray("reader.selection"));
                assertEquals(2, saved.getInt("reader.hit"));
                assertTrue(saved.getBoolean("reader.hit.offscreen"));

                model.open(otherWord);
                pane.show(model.reader.getValue());
                Bundle replaced = new Bundle();
                pane.save(replaced);
                assertFalse(replaced.containsKey("reader.rendered"));
                model.closeReader();
            });
        }
    }

    @Test public void savingBeforeFindDrawsDoesNotTreatTheNewMatchAsScrolledAway() {
        try (ActivityScenario<MainActivity> activity = ActivityScenario.launch(MainActivity.class)) {
            openFind(activity);
            activity.onActivity(screen -> screen.<EditText>findViewById(R.id.find_input).setText("bosh"));
            awaitLayout(activity, R.id.find_count);
            activity.onActivity(screen -> {
                TextView definition = screen.findViewById(R.id.reader_definition);
                List<LookupText.Hit> hits = LookupText.matches(definition.getText().toString(), "bosh");
                int last = hits.size() - 1;
                ScrollView scroll = screen.findViewById(R.id.reader_scroll);
                scroll.scrollTo(0, 0);
                assertTrue(lineTop(definition, hits.get(last).start) > scroll.getHeight());
                screen.findViewById(R.id.find_previous).performClick();
                Bundle saved = new Bundle();
                screen.onSaveInstanceState(saved);
                assertEquals(last, saved.getInt("reader.hit"));
                assertFalse(saved.getBoolean("reader.hit.offscreen"));
            });
        }
    }

    @Test public void offscreenMatchKeepsThePassageSelectionAndOccurrenceAfterRecreation() {
        try (ActivityScenario<MainActivity> activity = ActivityScenario.launch(MainActivity.class)) {
            openFind(activity);
            activity.onActivity(screen -> {
                EditText input = screen.findViewById(R.id.find_input);
                input.setText("bosh");
                input.setSelection(1, 3);
                screen.findViewById(R.id.find_next).performClick();
            });
            awaitLayout(activity, R.id.find_count);
            int[] anchor = new int[1];
            activity.onActivity(screen -> {
                TextView definition = screen.findViewById(R.id.reader_definition);
                Layout text = definition.getLayout();
                anchor[0] = text.getLineStart(text.getLineCount() / 2);
                screen.<ScrollView>findViewById(R.id.reader_scroll).scrollTo(0, lineTop(definition, anchor[0]));
            });
            activity.recreate();
            awaitLayout(activity, R.id.find_count);
            activity.onActivity(screen -> {
                TextView definition = screen.findViewById(R.id.reader_definition);
                ScrollView scroll = screen.findViewById(R.id.reader_scroll);
                int top = lineTop(definition, anchor[0]) - scroll.getScrollY();
                assertTrue("Expected the passage halfway through the article", top >= 0 && top < scroll.getHeight());
                EditText field = screen.findViewById(R.id.find_input);
                assertEquals(1, field.getSelectionStart());
                assertEquals(3, field.getSelectionEnd());
                int total = LookupText.matches(definition.getText().toString(), "bosh").size();
                assertEquals(screen.getString(R.string.match_announcement, 2, total),
                        screen.findViewById(R.id.find_count).getContentDescription().toString());
            });
        }
    }

    @Test public void resizesBeforeDrawPreserveThePassageUntilAnotherFindAction() {
        SharedPreferences prefs = app.getSharedPreferences("MyPref", Context.MODE_PRIVATE);
        Object before = prefs.getAll().get("fontsize");
        prefs.edit().putInt("fontsize", 16).apply();
        try (ActivityScenario<MainActivity> activity = ActivityScenario.launch(MainActivity.class)) {
            openFind(activity);
            activity.onActivity(screen -> screen.<EditText>findViewById(R.id.find_input).setText("bosh"));
            awaitLayout(activity, R.id.find_count);
            int[] anchor = new int[1];
            activity.onActivity(screen -> {
                TextView definition = screen.findViewById(R.id.reader_definition);
                ScrollView scroll = screen.findViewById(R.id.reader_scroll);
                Layout text = definition.getLayout();
                anchor[0] = text.getLineStart(text.getLineCount() / 2);
                scroll.scrollTo(0, lineTop(definition, anchor[0]));
                // No frame or new text layout between these two preference changes.
                prefs.edit().putInt("fontsize", 20).apply();
                prefs.edit().putInt("fontsize", 28).apply();
            });
            awaitLayout(activity, R.id.reader_definition);
            activity.onActivity(screen -> {
                TextView definition = screen.findViewById(R.id.reader_definition);
                ScrollView scroll = screen.findViewById(R.id.reader_scroll);
                int top = lineTop(definition, anchor[0]) - scroll.getScrollY();
                assertTrue("Expected the original passage after resizing", top >= 0 && top < scroll.getHeight());
                prefs.edit().putInt("fontsize", 22).apply();
                screen.findViewById(R.id.find_next).performClick();
                prefs.edit().putInt("fontsize", 18).apply();
            });
            awaitLayout(activity, R.id.reader_definition);
            activity.onActivity(screen -> {
                TextView definition = screen.findViewById(R.id.reader_definition);
                ScrollView scroll = screen.findViewById(R.id.reader_scroll);
                int second = LookupText.matches(definition.getText().toString(), "bosh").get(1).start;
                int top = lineTop(definition, second) - scroll.getScrollY();
                assertTrue("A pending resize must respect Find", top >= 0 && top < scroll.getHeight());
            });
        } finally {
            if (before instanceof Integer) prefs.edit().putInt("fontsize", (Integer) before).apply();
            else prefs.edit().remove("fontsize").apply();
        }
    }

    @Test public void aWheelScrollImmediatelyAfterFindSurvivesTheNextFrame() throws InterruptedException {
        try (ActivityScenario<MainActivity> activity = ActivityScenario.launch(MainActivity.class)) {
            openFind(activity);
            int[] positions = new int[3];
            CountDownLatch frame = new CountDownLatch(1);
            activity.onActivity(screen -> {
                ScrollView scroll = screen.findViewById(R.id.reader_scroll);
                screen.<EditText>findViewById(R.id.find_input).setText("bosh");
                screen.findViewById(R.id.find_next).performClick();
                // Run after the Find jump in the very same frame. Unlike a
                // drag, a wheel event has no touch down to cancel inertia.
                OneShotPreDrawListener.add(scroll, () -> {
                    positions[0] = scroll.getScrollY();
                    turnWheel(scroll);
                    positions[1] = scroll.getScrollY();
                    scroll.postOnAnimation(() -> {
                        scroll.computeScroll();
                        positions[2] = scroll.getScrollY();
                        frame.countDown();
                    });
                });
            });
            assertTrue("Expected a frame after the wheel event", frame.await(5, TimeUnit.SECONDS));
            assertTrue("Wheel did not advance the passage", positions[1] > positions[0]);
            assertEquals("A previous Find jump overrode the wheel", positions[1], positions[2]);
        }
    }

    private static void turnWheel(ScrollView scroll) {
        long now = SystemClock.uptimeMillis();
        MotionEvent.PointerProperties pointer = new MotionEvent.PointerProperties();
        pointer.id = 0;
        pointer.toolType = MotionEvent.TOOL_TYPE_MOUSE;
        MotionEvent.PointerCoords coords = new MotionEvent.PointerCoords();
        coords.x = scroll.getWidth() / 2f;
        coords.y = scroll.getHeight() / 2f;
        coords.setAxisValue(MotionEvent.AXIS_VSCROLL, -4);
        MotionEvent event = MotionEvent.obtain(now, now, MotionEvent.ACTION_SCROLL, 1,
                new MotionEvent.PointerProperties[]{pointer}, new MotionEvent.PointerCoords[]{coords},
                0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_MOUSE, 0);
        try {
            scroll.onGenericMotionEvent(event);
        } finally {
            event.recycle();
        }
    }

    @Test public void nextMatchStopsAnEarlierFling() throws InterruptedException {
        try (ActivityScenario<MainActivity> activity = ActivityScenario.launch(MainActivity.class)) {
            openFind(activity);
            activity.onActivity(screen -> screen.<EditText>findViewById(R.id.find_input).setText("bosh"));
            awaitLayout(activity, R.id.find_count);
            CountDownLatch frames = new CountDownLatch(1);
            activity.onActivity(screen -> {
                TextView definition = screen.findViewById(R.id.reader_definition);
                ScrollView scroll = screen.findViewById(R.id.reader_scroll);
                scroll.scrollTo(0, lineTop(definition, definition.length() / 2));
                scroll.fling(8000);
                screen.findViewById(R.id.find_next).performClick();
                // Let the pre-draw jump and subsequent fling frames run before checking.
                scroll.postOnAnimation(() -> scroll.postOnAnimation(
                        () -> scroll.postOnAnimation(frames::countDown)));
            });
            assertTrue("Expected the reader to draw", frames.await(5, TimeUnit.SECONDS));
            activity.onActivity(screen -> {
                TextView definition = screen.findViewById(R.id.reader_definition);
                ScrollView scroll = screen.findViewById(R.id.reader_scroll);
                int second = LookupText.matches(definition.getText().toString(), "bosh").get(1).start;
                int top = lineTop(definition, second) - scroll.getScrollY();
                assertTrue("Expected the second match to remain visible", top >= 0 && top < scroll.getHeight());
            });
        }
    }

    @Test public void visibleEndOfMultilineMatchStillRevealsItsBeginningAfterRecreation() {
        try (ActivityScenario<MainActivity> activity = ActivityScenario.launch(MainActivity.class)) {
            openFind(activity);
            int[] span = new int[2];
            activity.onActivity(screen -> {
                TextView definition = screen.findViewById(R.id.reader_definition);
                String text = definition.getText().toString();
                int split = text.indexOf('\n', 100);
                assertTrue(split > 100);
                String phrase = text.substring(split - 40, split + 40).replace('\n', ' ');
                LookupText.Hit hit = LookupText.matches(text, phrase).get(0);
                span[0] = hit.start;
                span[1] = hit.end - 1;
                screen.<EditText>findViewById(R.id.find_input).setText(phrase);
            });
            awaitLayout(activity, R.id.find_count);
            activity.onActivity(screen -> {
                TextView definition = screen.findViewById(R.id.reader_definition);
                ScrollView scroll = screen.findViewById(R.id.reader_scroll);
                scroll.scrollTo(0, lineTop(definition, span[1]));
                assertTrue(lineTop(definition, span[0]) < scroll.getScrollY());
            });
            activity.recreate();
            awaitLayout(activity, R.id.find_count);
            activity.onActivity(screen -> {
                TextView definition = screen.findViewById(R.id.reader_definition);
                ScrollView scroll = screen.findViewById(R.id.reader_scroll);
                int top = lineTop(definition, span[0]) - scroll.getScrollY();
                assertTrue("Expected the selected phrase to remain visible", top >= 0 && top < scroll.getHeight());
            });
        }
    }

    private static void paneWidth(MainActivity screen, int dp) {
        View content = screen.findViewById(R.id.content);
        content.getLayoutParams().width = Ui.dp(screen, dp);
        content.requestLayout();
    }

    @Test public void alphabetChoiceShowsTheListAfterASplitWindowNarrows() {
        try (ActivityScenario<MainActivity> activity = ActivityScenario.launch(MainActivity.class)) {
            activity.onActivity(screen -> {
                paneWidth(screen, 800);
                new ViewModelProvider(screen).get(DictionaryViewModel.class).open(otherWord);
            });
            awaitLayout(activity, R.id.reader_definition);
            awaitLayout(activity, R.id.alphabet);
            activity.onActivity(screen -> screen.findViewById(R.id.alphabet).performClick());
            activity.recreate();
            activity.onActivity(screen -> paneWidth(screen, 360));
            onView(withText("B")).inRoot(isDialog()).perform(scrollTo(), click());
            activity.onActivity(screen -> {
                assertNull(new ViewModelProvider(screen).get(DictionaryViewModel.class).reader.getValue());
                assertTrue(screen.findViewById(R.id.browse).isShown());
            });
            awaitLayout(activity, R.id.word_list);
        }
    }

    @Test public void retryAndRestorationKeepAnUnfinishedAlphabetJumpUntilTheUserTypes() {
        int position = library.firstOffset("Sh");
        assertTrue(position > 0);
        main(() -> {
            model.jumpTo("Sh");
            model.refresh();
        });
        awaitResults();
        main(() -> {
            assertEquals(position, model.tab().position);
            model.jumpTo("Sh");
            Bundle state = new Bundle();
            model.save(state);
            model.onCleared();
            model = new DictionaryViewModel(app);
            model.initialize(state);
        });
        awaitResults();
        main(() -> {
            assertEquals(position, model.tab().position);
            model.jumpTo("Sh");
            model.filter("kitob");
            model.refresh();
        });
        awaitResults();
        main(() -> {
            assertEquals(0, model.tab().position);
            assertEquals("kitob", model.results.getValue().get(0).word);
        });
    }

    @Test public void delayedSubmitCannotOverrideAnExplicitChoice() {
        main(() -> {
            model.filter("kitob");
            model.submit();
            model.open(otherWord);
        });
        awaitResults();
        main(() -> {
            assertEquals("kitob", model.results.getValue().query);
            assertNotNull(model.reader.getValue());
            assertEquals("abad", model.reader.getValue().entry.word);
        });
    }

    @Test public void closingAnEntryCancelsAnEarlierPendingSubmit() {
        main(() -> {
            model.filter("kitob");
            model.submit();
            model.open(otherWord);
            model.closeReader();
        });
        awaitResults();
        main(() -> {
            assertNull(model.reader.getValue());
            model.switchTo(Section.HISTORY, null);
        });
        awaitResults();
        assertEquals(0, model.results.getValue().count);
    }

    @Test public void restoredSettingsWithUnexpectedTypesStillAllowStartup() {
        SharedPreferences isolated = app.getSharedPreferences("ui-test-malformed", Context.MODE_PRIVATE);
        Context context = new ContextWrapper(app) {
            @Override public SharedPreferences getSharedPreferences(String name, int mode) {
                return isolated;
            }
        };
        try {
            isolated.edit().putString("fontsize", "invalid").putBoolean("theme", true)
                    .putInt("show_previews", 5).apply();
            ReadingSettings settings = new ReadingSettings(context);
            assertEquals(18, settings.size());
            assertEquals(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM, settings.mode());
            assertTrue(settings.previews());
            isolated.edit().putInt("fontsize", Integer.MAX_VALUE).apply();
            assertEquals(32, settings.size());
        } finally {
            isolated.edit().clear().apply();
        }
    }

    @Test public void aNewFilterOrAlphabetJumpCancelsAnUnfinishedOpen() {
        main(() -> {
            model.open(otherWord);
            model.filter("kitob");
        });
        awaitResults();
        main(() -> {
            assertNull(model.reader.getValue());
            model.open(otherWord);
            model.jumpTo("Sh");
        });
        awaitResults();
        main(() -> {
            assertNull(model.reader.getValue());
            assertTrue(model.tab().position > 0);
            model.switchTo(Section.HISTORY, null);
        });
        awaitResults();
        assertEquals(0, model.results.getValue().count);
    }

    @Test public void invalidPositionsAreIgnoredAndVisibleRowsSurviveRapidPaging() {
        main(() -> {
            DictionaryViewModel.Results data = model.results.getValue();
            assertNull(data.get(-1));
            assertNull(data.get(data.count));
            model.loadPage(data, -1);
            model.loadPage(data, data.count);
            assertTrue(data.pending.isEmpty());
            // Simulate a burst of completed pages after returning to the top.
            List<Entry> first = data.pages.get(0);
            for (int i = 1; i <= 20; i++) {
                data.put(i * DictionaryViewModel.PAGE_SIZE, first);
                model.keepVisible(data, 0, 9);
            }
            assertEquals(first.get(0).id, data.get(0).id);
            assertTrue(data.pending.isEmpty());
        });
    }
}
