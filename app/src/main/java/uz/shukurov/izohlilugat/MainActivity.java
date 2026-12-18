package uz.shukurov.izohlilugat;

import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.res.Configuration;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.ActionMode;
import android.view.KeyEvent;
import android.view.KeyboardShortcutGroup;
import android.view.KeyboardShortcutInfo;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import androidx.annotation.RequiresApi;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.PopupMenu;
import androidx.core.graphics.Insets;
import androidx.core.view.OneShotPreDrawListener;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import androidx.lifecycle.ViewModelProvider;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.bottomnavigation.BottomNavigationView;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.navigation.NavigationBarView;

import java.util.List;

import uz.shukurov.izohlilugat.DictionaryViewModel.Results;
import uz.shukurov.izohlilugat.data.Entry;
import uz.shukurov.izohlilugat.data.Section;

import static uz.shukurov.izohlilugat.Ui.dp;
import static uz.shukurov.izohlilugat.Ui.visible;

public final class MainActivity extends AppCompatActivity {
    enum Panel { ABOUT, PRIVACY, SETTINGS, ALPHABET, CLEAR, SENSES }

    private AlertDialog dialog;
    private PopupMenu compactMenu;
    private ActionMode selectionToolbar;
    private Panel panel;
    private Bundle pendingPanel;
    private DictionaryViewModel model;
    private ReadingSettings settings;
    private int fontSize;
    private boolean previews;
    private ReaderPane reader;
    private WindowInsetsControllerCompat system;
    private BottomNavigationView navigation;
    private EditText search;
    private View browse, readerView, clearQuery, clearSection, progress;
    private TextView title, count;
    private ScrollView empty;
    private RecyclerView list;
    private LinearLayoutManager layout;
    private WordAdapter adapter;
    private Results displayed;
    private boolean syncing, wide, ime, handlingEscape;
    private final Runnable showProgress = () -> {
        if (model.results.getValue() == null) {
            visible(progress, true);
            visible(list, false);
        }
    };
    private final OnBackPressedCallback back = new OnBackPressedCallback(false) {
        @Override public void handleOnBackPressed() {
            if (reader.finding()) reader.closeFind();
            else if (model.reader.getValue() != null) model.closeReader();
            else if (search.length() > 0) search.setText("");
            else changeSection(Section.DICTIONARY, null);
        }
    };

    @Override protected void onCreate(Bundle state) {
        settings = new ReadingSettings(getApplication());
        getDelegate().setLocalNightMode(settings.mode());
        super.onCreate(state);
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        setContentView(R.layout.activity_main);
        model = new ViewModelProvider(this).get(DictionaryViewModel.class);
        model.initialize(state);
        if (state != null) pendingPanel = state.getBundle("panel");
        fontSize = settings.size();
        previews = settings.previews();
        reader = new ReaderPane(this, model, state, fontSize);
        browse = findViewById(R.id.browse);
        readerView = findViewById(R.id.reader);
        title = findViewById(R.id.section_title);
        count = findViewById(R.id.results_count);
        empty = findViewById(R.id.empty_state);
        empty.addOnLayoutChangeListener((view, l, t, r, b, oldL, oldT, oldR, oldB) -> {
            if (b - t != oldB - oldT) OneShotPreDrawListener.add(view, this::fitEmptyState);
        });
        progress = findViewById(R.id.progress);
        clearSection = findViewById(R.id.clear_section);
        clearQuery = findViewById(R.id.clear_query);
        ViewCompat.setAccessibilityHeading(title, true);
        getOnBackPressedDispatcher().addCallback(this, back);
        setupList();
        setupControls();
        setupWindow();
        syncSection();
        if (state != null && model.section().name().equals(state.getString("section"))) {
            restoreSelection(search, state.getString(model.section() + ".query"),
                    state.getIntArray("search.selection"));
        }
        model.results.observe(this, this::showResults);
        model.reader.observe(this, this::showReader);
        model.message.observe(this, message -> {
            if (message == null) return;
            if (message == R.string.multiple_entries) jumpToResult(0, 0);
            Toast.makeText(this, message, message == R.string.library_unavailable
                    ? Toast.LENGTH_LONG : Toast.LENGTH_SHORT).show();
            model.message.setValue(null);
        });
        if (state == null) processSelection(getIntent());
    }

    private void setupWindow() {
        View root = findViewById(R.id.window);
        PaneLayout content = findViewById(R.id.content);
        content.setSizing(this::adjustPanes);
        View status = findViewById(R.id.status_background);
        system = WindowCompat.getInsetsController(getWindow(), root);
        boolean light = getResources().getBoolean(R.bool.light_system_bars);
        system.setAppearanceLightStatusBars(light);
        system.setAppearanceLightNavigationBars(light);
        ViewCompat.setOnApplyWindowInsetsListener(root, (view, insets) -> {
            Insets safe = insets.getInsets(WindowInsetsCompat.Type.systemBars()
                    | WindowInsetsCompat.Type.displayCutout());
            int keyboard = insets.getInsets(WindowInsetsCompat.Type.ime()).bottom;
            boolean nextIme = insets.isVisible(WindowInsetsCompat.Type.ime());
            if (ime != nextIme) {
                ime = nextIme;
                content.requestLayout();
            }
            content.setPadding(safe.left, safe.top, safe.right, Math.max(safe.bottom, keyboard));
            if (status.getLayoutParams().height != safe.top) {
                status.getLayoutParams().height = safe.top;
                status.requestLayout();
            }
            return WindowInsetsCompat.CONSUMED;
        });
        search.addOnLayoutChangeListener((v, l, t, r, b, oldL, oldT, oldR, oldB) -> {
            if (r - l != oldR - oldL) OneShotPreDrawListener.add(v, this::fitSearchHint);
        });
        EditText find = findViewById(R.id.find_input);
        find.addOnLayoutChangeListener((v, l, t, r, b, oldL, oldT, oldR, oldB) -> {
            if (r - l != oldR - oldL) OneShotPreDrawListener.add(v, () -> fitHint(find, R.string.find_hint));
        });
        ViewCompat.requestApplyInsets(root);
    }

    private void adjustPanes(int width, int height) {
        wide = width >= dp(this, 720);
        boolean compact = height < dp(this, 420);
        boolean selectionBar = Build.VERSION.SDK_INT >= 37 && selectionToolbar != null
                && selectionToolbar.getType() == ActionMode.TYPE_PRIMARY;
        int listWidth = wide ? Math.max(dp(this, 340), Math.min(dp(this, 460), width * 42 / 100)) : 0;
        LinearLayout.LayoutParams params = (LinearLayout.LayoutParams) browse.getLayoutParams();
        if (params.width != listWidth) {
            params.width = listWidth;
            params.weight = wide ? 0 : 1;
            browse.setLayoutParams(params);
        }
        View body = findViewById(R.id.reader_body);
        int margin = Math.max(dp(this, 24), (width - listWidth - dp(this, 720)) / 2);
        body.setPadding(margin, body.getPaddingTop(), margin, body.getPaddingBottom());
        visible(findViewById(R.id.masthead), !compact);
        // The decorative image has an intrinsic height of 122 dp. In a short window
        // it would keep the header that tall even after the title is hidden.
        visible(findViewById(R.id.header_ornament), !compact);
        // A keyboard-free split window can be shorter than the search field,
        // result controls and bottom tabs combined. Keep a full row usable.
        boolean minimal = height < dp(this, 240);
        visible(findViewById(R.id.compact_about), compact && !minimal && !ime);
        visible(findViewById(R.id.compact_menu), minimal && !ime);
        View header = findViewById(R.id.header);
        // A landscape keyboard can leave just 100 dp for both the field and a result.
        boolean tight = height < dp(this, 180);
        int inset = dp(this, tight ? 1 : 8);
        // The selection bar covers the title row. When the keyboard removes
        // that row, keep the search and Find fields below the actions.
        int barHeight = selectionBar ? getResources().getDimensionPixelSize(R.dimen.reader_toolbar_height) : 0;
        header.setPadding(0, compact ? inset + barHeight : 0, 0, compact ? inset : dp(this, 18));
        int fieldHeight = dp(this, tight ? 48 : 52);
        if (search.getMinimumHeight() != fieldHeight) search.setMinimumHeight(fieldHeight);
        if (search.getMinHeight() != fieldHeight) search.setMinHeight(fieldHeight);
        int padding = dp(this, tight ? 2 : 6);
        if (search.getPaddingTop() != padding) search.setPadding(0, padding, 0, padding);
        visible(findViewById(R.id.results_bar), !minimal && !(ime && compact));
        visible(findViewById(R.id.nav_divider), !minimal && !ime);
        visible(navigation, !minimal && !ime);
        boolean shortWindow = height < dp(this, 340);
        int navHeight = dp(this, shortWindow ? 56 : 68);
        if (navigation.getMinimumHeight() != navHeight) navigation.setMinimumHeight(navHeight);
        navigation.setLabelVisibilityMode(shortWindow
                ? NavigationBarView.LABEL_VISIBILITY_UNLABELED
                : NavigationBarView.LABEL_VISIBILITY_LABELED);
        visible(findViewById(R.id.pane_divider), wide);
        reader.compact(compact && !selectionBar);
        updatePanes();
    }

    private void updatePanes() {
        boolean selected = model.reader.getValue() != null;
        visible(browse, wide || !selected);
        visible(readerView, wide || selected);
        // A pending search can open the reader while the modal menu still has
        // focus. Also release it when a resize or the IME hides its anchor.
        if (compactMenu != null && !findViewById(R.id.compact_menu).isShown()) compactMenu.dismiss();
        back.setEnabled(selected || search.length() != 0 || model.section() != Section.DICTIONARY);
    }

    private void setupList() {
        list = findViewById(R.id.word_list);
        layout = new LinearLayoutManager(this);
        adapter = new WordAdapter(model, previews);
        list.setHasFixedSize(true);
        list.setLayoutManager(layout);
        list.setItemAnimator(null);
        list.setAdapter(adapter);
        list.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override public void onScrolled(@NonNull RecyclerView view, int dx, int dy) {
                rememberScroll();
            }

            @Override public void onScrollStateChanged(@NonNull RecyclerView view, int state) {
                if (state == RecyclerView.SCROLL_STATE_DRAGGING && search.hasFocus()) hideKeyboard();
            }
        });
    }

    private void jumpToResult(int position, int offset) {
        // A pending layout position alone doesn't cancel RecyclerView's fling.
        list.stopScroll();
        layout.scrollToPositionWithOffset(position, offset);
    }

    private void rememberScroll() {
        if (displayed == null || displayed != model.results.getValue() || !list.isShown()
                || list.hasPendingAdapterUpdates()) return;
        int position = layout.findFirstVisibleItemPosition();
        if (position == RecyclerView.NO_POSITION) return;
        View first = layout.findViewByPosition(position);
        if (first != null) {
            model.tab().position = position;
            model.tab().offset = first.getTop();
        }
    }

    private void setupControls() {
        search = findViewById(R.id.search_input);
        navigation = findViewById(R.id.navigation);
        navigation.setOnItemSelectedListener(item -> {
            if (!syncing) {
                int id = item.getItemId();
                changeSection(id == R.id.nav_history ? Section.HISTORY
                        : id == R.id.nav_favorites ? Section.FAVORITES : Section.DICTIONARY, null);
            }
            return true;
        });
        navigation.setOnItemReselectedListener(item -> {
            if (!syncing) jumpToResult(0, 0);
        });
        Ui.listen(search, text -> {
            visible(clearQuery, !text.isEmpty());
            if (syncing) return;
            model.filter(text);
            updatePanes();
        }, () -> {
            hideKeyboard();
            model.submit();
        });
        clearQuery.setOnClickListener(v -> {
            search.setText("");
            showKeyboard(search);
        });
        clearSection.setOnClickListener(v -> confirmClear());
        findViewById(R.id.alphabet).setOnClickListener(v -> alphabet());
        findViewById(R.id.random_word).setOnClickListener(v -> model.open(DictionaryViewModel.RANDOM));
        findViewById(R.id.about).setOnClickListener(v -> about());
        findViewById(R.id.compact_about).setOnClickListener(v -> about());
        findViewById(R.id.compact_menu).setOnClickListener(this::showCompactMenu);
        int[] icons = {R.id.about, R.id.compact_about, R.id.random_word, R.id.clear_query, R.id.reader_find,
                R.id.compact_menu, R.id.reader_size, R.id.reader_copy, R.id.reader_share, R.id.reader_back,
                R.id.find_previous, R.id.find_next, R.id.find_close};
        for (int id : icons) Ui.tooltip(findViewById(id));
    }

    private void showCompactMenu(View anchor) {
        PopupMenu popup = new PopupMenu(this, anchor);
        popup.inflate(R.menu.navigation);
        Menu menu = popup.getMenu();
        menu.setGroupCheckable(Menu.NONE, true, true);
        MenuItem current = menu.findItem(navigation.getSelectedItemId()).setChecked(true);
        if (count.length() > 0) {
            current.setTitle(getString(R.string.section_count, current.getTitle(), count.getText()));
        }
        if (model.section() == Section.DICTIONARY) {
            menu.add(R.id.results_bar, R.id.alphabet, Menu.NONE, R.string.alphabet);
            menu.add(R.id.results_bar, R.id.random_word, Menu.NONE, R.string.random_word);
        } else if (clearSection.getVisibility() == View.VISIBLE) {
            menu.add(R.id.results_bar, R.id.clear_section, Menu.NONE, R.string.clear);
        }
        menu.add(R.id.results_bar, R.id.about, Menu.NONE, R.string.about);
        popup.setOnMenuItemClickListener(item -> {
            int id = item.getItemId();
            if (item.getGroupId() == Menu.NONE) navigation.setSelectedItemId(id);
            else if (id == R.id.about) about();
            else if (findViewById(id).getVisibility() == View.VISIBLE) findViewById(id).performClick();
            return true;
        });
        compactMenu = popup;
        popup.setOnDismissListener(closed -> {
            if (compactMenu == closed) compactMenu = null;
        });
        popup.show();
    }

    private void changeSection(Section section, String query) {
        rememberScroll();
        hideKeyboard();
        model.closeReader();
        model.switchTo(section, query);
        syncSection();
    }

    private void syncSection() {
        syncing = true;
        Section section = model.section();
        boolean dictionary = section == Section.DICTIONARY;
        boolean saved = section == Section.FAVORITES;
        title.setText(dictionary ? R.string.dictionary_title
                : saved ? R.string.favorites_title : R.string.history_title);
        fitSearchHint();
        String query = model.tab().query;
        if (!query.contentEquals(search.getText())) {
            search.setText(query);
            search.setSelection(search.length());
        }
        int id = dictionary ? R.id.nav_dictionary : saved ? R.id.nav_favorites : R.id.nav_history;
        if (navigation.getSelectedItemId() != id) navigation.setSelectedItemId(id);
        visible(findViewById(R.id.alphabet), dictionary);
        visible(findViewById(R.id.random_word), dictionary);
        syncing = false;
        updatePanes();
    }

    private void fitSearchHint() {
        Section section = model.section();
        fitHint(search, section == Section.DICTIONARY ? R.string.search_hint
                : section == Section.FAVORITES ? R.string.search_favorites_hint : R.string.search_history_hint);
    }

    private void fitHint(EditText field, int fullHint) {
        String hint = getString(fullHint);
        int width = field.getWidth() - field.getCompoundPaddingLeft() - field.getCompoundPaddingRight();
        if (width > 0 && field.getPaint().measureText(hint) > width) {
            hint = getString(R.string.short_search_hint);
            if (field.getPaint().measureText(hint) > width) hint = getString(R.string.search_action);
        }
        if (!hint.equals(field.getHint())) field.setHint(hint);
    }

    private void showResults(Results results) {
        progress.removeCallbacks(showProgress);
        visible(progress, false);
        if (results == null) {
            list.stopScroll();
            count.setText("");
            visible(empty, false);
            visible(clearSection, false);
            // Keep the current rows readable until the replacement or progress indicator appears.
            if (displayed == null || displayed.section != model.section()) visible(list, false);
            progress.postDelayed(showProgress, 180);
            return;
        }
        boolean replaced = displayed != results;
        displayed = results;
        adapter.show(results);
        if (!replaced) {
            // A fast fling can leave older pages queued after the list has stopped.
            // Keep the visible pages in the cache as those requests finish.
            int first = layout.findFirstVisibleItemPosition();
            int last = layout.findLastVisibleItemPosition();
            model.keepVisible(results, first, last);
            return;
        }
        visible(list, results.count > 0);
        visible(empty, results.count <= 0);
        visible(clearSection, results.section != Section.DICTIONARY
                && results.query.isEmpty() && results.count > 0);
        int label = results.query.isEmpty() ? R.string.word_count : R.string.match_count;
        count.setText(results.failed() ? "" : getString(label, LookupText.number(results.count)));
        if (results.count > 0) {
            DictionaryViewModel.Tab tab = model.tab();
            jumpToResult(tab.position, tab.offset);
        } else {
            showEmpty(results);
        }
    }

    private void showEmpty(Results results) {
        empty.scrollTo(0, 0);
        TextView heading = empty.findViewById(R.id.empty_title);
        TextView hint = empty.findViewById(R.id.empty_hint);
        ImageView icon = empty.findViewById(R.id.empty_icon);
        Button button = empty.findViewById(R.id.retry);
        boolean dictionary = results.section == Section.DICTIONARY;
        LinearLayout alternatives = empty.findViewById(R.id.suggestions);
        alternatives.removeAllViews();
        visible(button, results.failed() || !dictionary);
        visible(hint, true);
        if (results.failed()) {
            icon.setImageResource(R.drawable.ic_info);
            heading.setText(dictionary ? R.string.load_failed : R.string.library_failed);
            hint.setText(dictionary ? R.string.load_failed_hint : R.string.library_failed_hint);
            button.setText(R.string.retry);
            button.setOnClickListener(v -> model.refresh());
        } else if (!results.query.isEmpty()) {
            icon.setImageResource(R.drawable.ic_search);
            heading.setText(dictionary ? R.string.not_found : R.string.no_match);
            visible(hint, dictionary);
            hint.setText(results.suggestions.isEmpty() ? R.string.not_found_hint : R.string.suggestions);
            button.setText(R.string.search_dictionary);
            button.setOnClickListener(v -> lookup(results.query));
            for (Entry item : results.suggestions) {
                MaterialButton suggestion = new MaterialButton(this);
                suggestion.setText(item.word);
                suggestion.setOnClickListener(v -> {
                    // A suggested spelling may cover multiple homonyms. Let the user choose.
                    lookup(item.word);
                    model.submit();
                });
                alternatives.addView(suggestion);
            }
        } else {
            boolean history = results.section == Section.HISTORY;
            icon.setImageResource(history ? R.drawable.ic_history : R.drawable.ic_bookmark);
            heading.setText(history ? R.string.empty_history : R.string.empty_favorites);
            hint.setText(history ? R.string.empty_history_hint : R.string.empty_favorites_hint);
            button.setText(R.string.open_dictionary);
            button.setOnClickListener(v -> changeSection(Section.DICTIONARY, null));
        }
        fitEmptyState();
    }

    private void fitEmptyState() {
        // Measure the actual space left by navigation, multi-window and the keyboard.
        // On small phones keep the first suggested spelling within reach while typing.
        int height = empty.getHeight();
        if (height <= 0 || displayed == null) return;
        float scale = Math.max(1f, getResources().getConfiguration().fontScale);
        boolean shortView = height < dp(this, 240) * scale;
        boolean suggested = !displayed.suggestions.isEmpty();
        boolean prioritizeWords = suggested && height < dp(this, 165) * scale;
        boolean buttonOnly = suggested && height < dp(this, 80) * scale;
        visible(empty.findViewById(R.id.empty_icon), !shortView);
        visible(empty.findViewById(R.id.empty_title), !prioritizeWords);
        if (suggested) visible(empty.findViewById(R.id.empty_hint), !buttonOnly);
        int vertical = buttonOnly ? 0 : dp(this, shortView ? 4 : 24);
        int horizontal = dp(this, shortView ? 16 : 24);
        empty.getChildAt(0).setPadding(horizontal, vertical, horizontal, vertical);
    }

    private void showReader(DictionaryViewModel.Reader current) {
        if (current != null && current.entry == null) {
            rememberScroll();
            hideKeyboard();
        }
        updatePanes();
        reader.show(current);
        adapter.select(list, current == null ? DictionaryViewModel.NONE : current.id);
        if (pendingPanel != null && Panel.SENSES.name().equals(pendingPanel.getString("name"))) {
            restorePanel();
        }
    }

    // Dialogs belong to this activity's window. Recreate them from a small
    // description, without retaining a detached view or replaying a button click.
    void present(Panel next, AlertDialog window) {
        if (isFinishing() || isDestroyed()) return;
        dismissPanel();
        panel = next;
        dialog = window;
        window.setOnDismissListener(closed -> {
            if (dialog == closed) dialog = null;
        });
        window.show();
        fitDialogButtons(window);
    }

    boolean shortDialog() {
        View pane = findViewById(R.id.content);
        int height = pane.getHeight() - pane.getPaddingTop() - pane.getPaddingBottom();
        Configuration screen = getResources().getConfiguration();
        // With large system text the title and buttons can each take a second line.
        int minimum = Math.round(240 * Math.max(1f, screen.fontScale));
        return !ime && height > 0 ? height < dp(this, minimum) : screen.screenHeightDp < minimum;
    }

    TextView dialogHeading(CharSequence title) {
        TextView heading = (TextView) getLayoutInflater().inflate(R.layout.dialog_heading, null);
        heading.setText(title);
        ViewCompat.setAccessibilityHeading(heading, true);
        return heading;
    }

    // In a tiny window a fixed headline and action bar can take up the entire
    // dialog. Scroll the full-size headline with the body and keep actions separate.
    MaterialAlertDialogBuilder dialogBody(MaterialAlertDialogBuilder builder, int title, View body) {
        if (shortDialog() && body instanceof ScrollView scroll
                && scroll.getChildAt(0) instanceof LinearLayout column) {
            column.setPadding(column.getPaddingLeft(), 0, column.getPaddingRight(), 0);
            column.addView(dialogHeading(getText(title)), 0);
        } else {
            builder.setTitle(title);
        }
        return builder.setView(body);
    }

    private MaterialAlertDialogBuilder messageDialog(int title, int message) {
        MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(this);
        if (!shortDialog()) return builder.setTitle(title).setMessage(message);
        View body = getLayoutInflater().inflate(R.layout.dialog_message, null);
        body.<TextView>findViewById(android.R.id.message).setText(message);
        return dialogBody(builder, title, body);
    }

    private void fitDialogButtons(AlertDialog window) {
        Button positive = window.getButton(AlertDialog.BUTTON_POSITIVE);
        Button negative = window.getButton(AlertDialog.BUTTON_NEGATIVE);
        Configuration screen = getResources().getConfiguration();
        boolean small = shortDialog();
        boolean both = positive != null && positive.getVisibility() == View.VISIBLE
                && negative != null && negative.getVisibility() == View.VISIBLE;
        if (small) {
            Button button = positive != null ? positive : negative;
            if (button != null && button.getParent() instanceof View actions) {
                int inset = dp(this, both ? 8 : 12);
                actions.setPadding(inset, 0, inset, 0);
                if (both) {
                    // Retain the full touch height and text size while making room for the message.
                    for (Button action : new Button[]{positive, negative}) {
                        action.setPadding(Math.min(action.getPaddingLeft(), inset), action.getPaddingTop(),
                                Math.min(action.getPaddingRight(), inset), action.getPaddingBottom());
                    }
                }
            }
        }
        if (!small && !both) return;
        // Let the actions share one row on small landscape phones when possible.
        if ((small || screen.screenHeightDp < 360) && screen.screenWidthDp < 560 && window.getWindow() != null) {
            window.getWindow().setLayout(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        if (!both) return;
        // Material puts stacked buttons inside a second scroll view and reserves
        // just a sliver of the last action. Keep both actions and room for the body.
        if (!(positive.getParent() instanceof ViewGroup actions)
                || !(actions.getParent() instanceof ScrollView bar)
                || !(bar.getParent() instanceof ViewGroup layout)) return;
        LinearLayout column = small ? window.findViewById(R.id.dialog_column) : null;
        Button action = panel == Panel.PRIVACY ? negative : positive;
        OneShotPreDrawListener.add(bar, () -> {
            // On a short window with large text two rows can fill the entire dialog.
            // Scroll the action with its message and keep Cancel or Close within reach.
            if (column != null && (negative.getTop() >= positive.getBottom()
                    || positive.getTop() >= negative.getBottom())) {
                actions.removeView(action);
                column.addView(action, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                return;
            }
            int available = bar.getBottom() - layout.getChildAt(0).getBottom() - dp(this, 56);
            int needed = Math.max(positive.getBottom(), negative.getBottom()) + actions.getPaddingBottom();
            int height = Math.min(available, needed);
            if (height > bar.getHeight()) bar.setMinimumHeight(height);
        });
    }

    private void dismissPanel() {
        pendingPanel = null;
        if (compactMenu != null) compactMenu.dismiss();
        if (dialog != null) dialog.dismiss();
        dialog = null;
    }

    private void restorePanel() {
        if (pendingPanel == null) return;
        Bundle saved = pendingPanel;
        pendingPanel = null;
        String name = saved.getString("name");
        if (Panel.ABOUT.name().equals(name)) about();
        else if (Panel.PRIVACY.name().equals(name)) showPrivacy();
        else if (Panel.ALPHABET.name().equals(name)) alphabet();
        else if (Panel.CLEAR.name().equals(name)) {
            if (model.section().name().equals(saved.getString("section"))) confirmClear();
        } else if (Panel.SETTINGS.name().equals(name)) {
            settings.show(this, saved);
        } else if (Panel.SENSES.name().equals(name)) {
            DictionaryViewModel.Reader current = model.reader.getValue();
            if (current == null || current.failed || current.id != saved.getLong("word")) return;
            if (current.entry == null) pendingPanel = saved;
            else reader.chooseSense();
        }
    }

    private void confirmClear() {
        Section selected = model.section();
        if (selected == Section.DICTIONARY) return;
        boolean saved = selected == Section.FAVORITES;
        present(Panel.CLEAR, messageDialog(saved ? R.string.clear_favorites : R.string.clear_history,
                saved ? R.string.clear_favorites_hint : R.string.clear_history_hint)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.clear, (dialog, which) -> model.clear(selected))
                .create());
    }

    private void alphabet() {
        hideKeyboard();
        String[] letters = "A B D E F G H I J K L M N O P Q R S T U V X Y Z O‘ G‘ Sh Ch".split(" ");
        ScrollView scroll = new ScrollView(this);
        LinearLayout grid = new LinearLayout(this);
        grid.setOrientation(LinearLayout.VERTICAL);
        int padding = dp(this, 12);
        grid.setPadding(padding, padding, padding, 0);
        scroll.addView(grid);
        AlertDialog dialog = dialogBody(new MaterialAlertDialogBuilder(this), R.string.alphabet, scroll)
                .setNegativeButton(R.string.close, null).create();
        for (int i = 0; i < letters.length; i += 4) {
            LinearLayout row = new LinearLayout(this);
            row.setBaselineAligned(false);
            grid.addView(row);
            for (int j = i; j < Math.min(i + 4, letters.length); j++) {
                String letter = letters[j];
                Button button = (Button) getLayoutInflater().inflate(R.layout.letter_button, row, false);
                button.setText(letter);
                button.setOnClickListener(v -> {
                    dialog.dismiss();
                    // A letter picker opened beside the reader can survive a
                    // rotation into a single pane. Show the chosen list there.
                    if (!wide) model.closeReader();
                    model.jumpTo(letter);
                    syncSection();
                });
                row.addView(button, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            }
        }
        present(Panel.ALPHABET, dialog);
    }

    private void about() {
        hideKeyboard();
        // A three-button Material action bar can be clipped on short or narrow screens.
        MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(this,
                com.google.android.material.R.style.ThemeOverlay_Material3_MaterialAlertDialog_Centered);
        AlertDialog dialog = dialogBody(builder, R.string.about,
                getLayoutInflater().inflate(R.layout.about, null))
                .setPositiveButton(R.string.close, null)
                .create();
        present(Panel.ABOUT, dialog);
        if (!dialog.isShowing()) return;
        dialog.findViewById(R.id.about_settings).setOnClickListener(v -> {
            dialog.dismiss();
            showSettings();
        });
        dialog.findViewById(R.id.about_privacy).setOnClickListener(v -> {
            dialog.dismiss();
            showPrivacy();
        });
    }

    private void showPrivacy() {
        AlertDialog dialog = messageDialog(R.string.privacy_policy, R.string.privacy_text)
                .setNegativeButton(R.string.open_in_browser, null)
                .setPositiveButton(R.string.close, null)
                .create();
        present(Panel.PRIVACY, dialog);
        if (!dialog.isShowing()) return;
        // Keep the local copy readable if the device has no browser or the user returns.
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener(v -> {
            Intent browser = new Intent(Intent.ACTION_VIEW, Uri.parse(getString(R.string.privacy_url)))
                    .addCategory(Intent.CATEGORY_BROWSABLE);
            try {
                startActivity(browser);
            } catch (ActivityNotFoundException | SecurityException e) {
                Toast.makeText(this, R.string.browser_unavailable, Toast.LENGTH_LONG).show();
            }
        });
    }

    void showSettings() {
        hideKeyboard();
        settings.show(this, null);
    }

    @Override protected void onStart() {
        super.onStart();
        settings.watch(this::applySettings);
        applySettings();
    }

    @Override protected void onPostResume() {
        super.onPostResume();
        // The reader observer may run after onStart returns. Its article must
        // be rendered before we can restore an open list of numbered senses.
        restorePanel();
    }

    @RequiresApi(23)
    @Override public ActionMode onWindowStartingActionMode(ActionMode.Callback callback, int type) {
        if (Build.VERSION.SDK_INT >= 37 && type == ActionMode.TYPE_FLOATING) {
            // Android 17 dismisses remote selection popups asynchronously.
            // Rotation can destroy the window before the popup is removed.
            // Delegate the same text actions to AppCompat's in-window bar.
            ActionMode local = getWindow().getCallback()
                    .onWindowStartingActionMode(callback, ActionMode.TYPE_PRIMARY);
            if (local != null) {
                selectionToolbar = local;
                showSelectionBar(true);
                return local;
            }
        }
        return super.onWindowStartingActionMode(callback, type);
    }

    private void showSelectionBar(boolean shown) {
        // Keep the covered controls out of the screen reader's navigation.
        int importance = shown ? View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                : View.IMPORTANT_FOR_ACCESSIBILITY_AUTO;
        findViewById(R.id.masthead).setImportantForAccessibility(importance);
        findViewById(R.id.reader_bar).setImportantForAccessibility(importance);
        findViewById(R.id.content).requestLayout();
    }

    @Override public void onActionModeStarted(ActionMode mode) {
        super.onActionModeStarted(mode);
        if (Build.VERSION.SDK_INT >= 23 && mode.getType() == ActionMode.TYPE_FLOATING) {
            selectionToolbar = mode;
        }
    }

    @Override public void onActionModeFinished(ActionMode mode) {
        if (selectionToolbar == mode) {
            selectionToolbar = null;
            if (Build.VERSION.SDK_INT >= 37 && mode.getType() == ActionMode.TYPE_PRIMARY) {
                showSelectionBar(false);
            }
        }
        super.onActionModeFinished(mode);
    }

    @Override protected void onStop() {
        if (compactMenu != null) compactMenu.dismiss();
        settings.stopWatching();
        super.onStop();
    }

    // Selecting text in another app can create a second dictionary window.
    private void applySettings() {
        int nextSize = settings.size();
        if (fontSize != nextSize) {
            fontSize = nextSize;
            reader.resize(fontSize);
        }
        boolean nextPreviews = settings.previews();
        if (previews != nextPreviews) {
            previews = nextPreviews;
            adapter.setPreviews(previews);
            model.tab().offset = 0;
            jumpToResult(model.tab().position, 0);
        }
        int mode = settings.mode();
        if (getDelegate().getLocalNightMode() != mode) getDelegate().setLocalNightMode(mode);
    }

    void showKeyboard(EditText field) {
        field.requestFocus();
        system.show(WindowInsetsCompat.Type.ime());
    }

    // The model restores the text. Save just the selection, without any IME composing spans.
    static int[] selection(EditText field) {
        return new int[]{field.getSelectionStart(), field.getSelectionEnd()};
    }

    static void restoreSelection(EditText field, String query, int[] selection) {
        if (selection == null || selection.length != 2 || query == null
                || !query.contentEquals(field.getText())) return;
        for (int index : selection) {
            if (index < 0 || index > query.length()) return;
            if (index > 0 && index < query.length() && Character.isHighSurrogate(query.charAt(index - 1))
                    && Character.isLowSurrogate(query.charAt(index))) return;
        }
        field.setSelection(selection[0], selection[1]);
    }

    void hideKeyboard() {
        system.hide(WindowInsetsCompat.Type.ime());
        View focused = getCurrentFocus();
        if (focused instanceof EditText) focused.clearFocus();
    }

    void lookup(String query) {
        changeSection(Section.DICTIONARY, query);
    }

    @Override protected void onNewIntent(@NonNull Intent intent) {
        super.onNewIntent(intent);
        processSelection(intent);
    }

    private void processSelection(Intent intent) {
        if (Build.VERSION.SDK_INT < 23 || intent == null
                || !Intent.ACTION_PROCESS_TEXT.equals(intent.getAction())
                || !"text/plain".equals(intent.getType())) return;
        String text;
        try {
            // This activity is exported. Strip spans and discard unexpected or malformed extras.
            text = LookupText.selection(intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT));
        } catch (RuntimeException e) {
            return;
        }
        if (!text.isEmpty()) {
            dismissPanel();
            lookup(text);
        }
    }

    @RequiresApi(24)
    @Override public void onProvideKeyboardShortcuts(
            List<KeyboardShortcutGroup> data, Menu menu, int deviceId) {
        super.onProvideKeyboardShortcuts(data, menu, deviceId);
        KeyboardShortcutGroup group = new KeyboardShortcutGroup(getString(R.string.app_name));
        addShortcut(group, R.string.nav_dictionary, KeyEvent.KEYCODE_1);
        addShortcut(group, R.string.nav_favorites, KeyEvent.KEYCODE_2);
        addShortcut(group, R.string.nav_history, KeyEvent.KEYCODE_3);
        addShortcut(group, R.string.search_action, KeyEvent.KEYCODE_L);
        DictionaryViewModel.Reader current = model.reader.getValue();
        if (current != null && current.entry != null) {
            addShortcut(group, R.string.find_in_definition, KeyEvent.KEYCODE_F);
            if (!model.libraryUnavailable()) addShortcut(group, R.string.toggle_bookmark, KeyEvent.KEYCODE_D);
        }
        data.add(group);
    }

    @RequiresApi(24)
    private void addShortcut(KeyboardShortcutGroup group, int label, int code) {
        group.addItem(new KeyboardShortcutInfo(getString(label), code, KeyEvent.META_CTRL_ON));
    }

    @Override public boolean onKeyShortcut(int keyCode, KeyEvent event) {
        if (event.hasModifiers(KeyEvent.META_CTRL_ON)) {
            if (keyCode >= KeyEvent.KEYCODE_1 && keyCode <= KeyEvent.KEYCODE_3) {
                Section next = keyCode == KeyEvent.KEYCODE_1 ? Section.DICTIONARY
                        : keyCode == KeyEvent.KEYCODE_2 ? Section.FAVORITES : Section.HISTORY;
                if (event.getRepeatCount() == 0) {
                    changeSection(next, null);
                    View target = navigation.isShown() ? navigation.findViewById(navigation.getSelectedItemId())
                            : findViewById(R.id.compact_menu);
                    target.requestFocus();
                }
                return true;
            }
            if (keyCode == KeyEvent.KEYCODE_F && model.reader.getValue() != null) {
                reader.startFind();
                return true;
            }
            if (keyCode == KeyEvent.KEYCODE_F || keyCode == KeyEvent.KEYCODE_L) {
                if (!wide) model.closeReader();
                search.requestFocus();
                search.selectAll();
                return true;
            }
            if (keyCode == KeyEvent.KEYCODE_D) {
                DictionaryViewModel.Reader selected = model.reader.getValue();
                if (selected != null && selected.entry != null && event.getRepeatCount() == 0) {
                    model.toggleFavorite(selected.entry);
                }
                return true;
            }
        }
        return super.onKeyShortcut(keyCode, event);
    }

    @Override public boolean dispatchKeyEvent(@NonNull KeyEvent event) {
        // Some versions of EditText consume Escape to clear focus before
        // onKeyDown runs. Handle one complete key press at the window level.
        if (event.getKeyCode() == KeyEvent.KEYCODE_ESCAPE) {
            if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                handlingEscape = event.hasNoModifiers() && back.isEnabled();
                if (handlingEscape) back.handleOnBackPressed();
            }
            if (handlingEscape) {
                if (event.getAction() == KeyEvent.ACTION_UP) handlingEscape = false;
                return true;
            }
        }
        return super.dispatchKeyEvent(event);
    }

    @Override protected void onSaveInstanceState(@NonNull Bundle state) {
        rememberScroll();
        model.save(state);
        state.putIntArray("search.selection", selection(search));
        reader.save(state);
        if (dialog != null && dialog.isShowing()) {
            Bundle saved = new Bundle();
            saved.putString("name", panel.name());
            if (panel == Panel.SETTINGS) settings.saveDraft(dialog, saved);
            if (panel == Panel.CLEAR) saved.putString("section", model.section().name());
            if (panel == Panel.SENSES && model.reader.getValue() != null) {
                saved.putLong("word", model.reader.getValue().id);
            }
            state.putBundle("panel", saved);
        } else if (pendingPanel != null) {
            state.putBundle("panel", pendingPanel);
        }
        super.onSaveInstanceState(state);
    }

    @Override protected void onDestroy() {
        // After saving the caret, hide the popup before finishing its action
        // mode. A delayed dismiss animation can outlive this window on rotation.
        if (Build.VERSION.SDK_INT >= 23 && selectionToolbar != null) {
            ActionMode toolbar = selectionToolbar;
            selectionToolbar = null;
            if (toolbar.getType() == ActionMode.TYPE_FLOATING) toolbar.hide(ActionMode.DEFAULT_HIDE_DURATION);
            toolbar.finish();
        }
        progress.removeCallbacks(showProgress);
        dismissPanel();
        super.onDestroy();
    }
}
