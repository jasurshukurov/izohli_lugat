package uz.shukurov.izohlilugat;

import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.KeyEvent;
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
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.TooltipCompat;
import androidx.core.graphics.Insets;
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

import uz.shukurov.izohlilugat.DictionaryViewModel.Results;
import uz.shukurov.izohlilugat.data.Entry;
import uz.shukurov.izohlilugat.data.Section;

import static uz.shukurov.izohlilugat.Ui.dp;
import static uz.shukurov.izohlilugat.Ui.visible;

public final class MainActivity extends AppCompatActivity {
    private DictionaryViewModel model;
    private ReadingSettings settings;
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
    private boolean syncing, wide, ime;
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
        settings = new ReadingSettings(this);
        getDelegate().setLocalNightMode(settings.mode());
        super.onCreate(state);
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        setContentView(R.layout.activity_main);
        model = new ViewModelProvider(this).get(DictionaryViewModel.class);
        model.initialize(state);
        reader = new ReaderPane(this, model, state, settings.size());
        browse = findViewById(R.id.browse);
        readerView = findViewById(R.id.reader);
        title = findViewById(R.id.section_title);
        count = findViewById(R.id.results_count);
        empty = findViewById(R.id.empty_state);
        empty.addOnLayoutChangeListener((view, l, t, r, b, oldL, oldT, oldR, oldB) -> {
            if (b - t != oldB - oldT) fitEmptyState();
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
        model.results.observe(this, this::showResults);
        model.reader.observe(this, this::showReader);
        model.message.observe(this, message -> {
            if (message == null) return;
            if (message == R.string.multiple_entries) layout.scrollToPositionWithOffset(0, 0);
            Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
            model.message.setValue(null);
        });
        if (state == null) processSelection(getIntent());
    }

    private void setupWindow() {
        View root = findViewById(R.id.window);
        View content = findViewById(R.id.content);
        View status = findViewById(R.id.status_background);
        system = WindowCompat.getInsetsController(getWindow(), root);
        boolean light = getResources().getBoolean(R.bool.light_system_bars);
        system.setAppearanceLightStatusBars(light);
        system.setAppearanceLightNavigationBars(light);
        ViewCompat.setOnApplyWindowInsetsListener(root, (view, insets) -> {
            Insets safe = insets.getInsets(WindowInsetsCompat.Type.systemBars()
                    | WindowInsetsCompat.Type.displayCutout());
            int keyboard = insets.getInsets(WindowInsetsCompat.Type.ime()).bottom;
            ime = insets.isVisible(WindowInsetsCompat.Type.ime());
            content.setPadding(safe.left, safe.top, safe.right, Math.max(safe.bottom, keyboard));
            if (status.getLayoutParams().height != safe.top) {
                status.getLayoutParams().height = safe.top;
                status.requestLayout();
            }
            adjustPanes(content);
            return WindowInsetsCompat.CONSUMED;
        });
        content.addOnLayoutChangeListener((v, l, t, r, b, oldL, oldT, oldR, oldB) -> adjustPanes(v));
        ViewCompat.requestApplyInsets(root);
    }

    private void adjustPanes(View content) {
        int width = content.getWidth() - content.getPaddingLeft() - content.getPaddingRight();
        int height = content.getHeight() - content.getPaddingTop() - content.getPaddingBottom();
        if (width <= 0 || height <= 0) return;
        wide = width >= dp(this, 720);
        boolean compact = height < dp(this, 420);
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
        visible(findViewById(R.id.compact_about), compact && !ime);
        View header = findViewById(R.id.header);
        header.setPadding(0, compact ? dp(this, 8) : 0, 0, dp(this, compact ? 8 : 18));
        visible(findViewById(R.id.results_bar), !(ime && compact));
        visible(findViewById(R.id.nav_divider), !ime);
        visible(navigation, !ime);
        boolean shortWindow = height < dp(this, 340);
        int navHeight = dp(this, shortWindow ? 56 : 68);
        if (navigation.getMinimumHeight() != navHeight) navigation.setMinimumHeight(navHeight);
        navigation.setLabelVisibilityMode(shortWindow
                ? NavigationBarView.LABEL_VISIBILITY_UNLABELED
                : NavigationBarView.LABEL_VISIBILITY_LABELED);
        visible(findViewById(R.id.pane_divider), wide);
        reader.compact(compact);
        updatePanes();
    }

    private void updatePanes() {
        boolean selected = model.reader.getValue() != null;
        visible(browse, wide || !selected);
        visible(readerView, wide || selected);
        back.setEnabled(selected || search.length() != 0 || model.section() != Section.DICTIONARY);
    }

    private void setupList() {
        list = findViewById(R.id.word_list);
        layout = new LinearLayoutManager(this);
        adapter = new WordAdapter(model, settings.previews());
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
            if (!syncing) layout.scrollToPositionWithOffset(0, 0);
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
        int[] icons = {R.id.about, R.id.compact_about, R.id.random_word, R.id.clear_query, R.id.reader_find,
                R.id.reader_size, R.id.reader_copy, R.id.reader_share, R.id.reader_back,
                R.id.find_previous, R.id.find_next, R.id.find_close};
        for (int id : icons) {
            View icon = findViewById(id);
            TooltipCompat.setTooltipText(icon, icon.getContentDescription());
        }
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
        boolean largeFont = getResources().getConfiguration().fontScale > 1.3f;
        search.setHint(largeFont ? R.string.short_search_hint : dictionary ? R.string.search_hint
                : saved ? R.string.search_favorites_hint : R.string.search_history_hint);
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
        if (!replaced) return;
        visible(list, results.count > 0);
        visible(empty, results.count <= 0);
        visible(clearSection, results.section != Section.DICTIONARY
                && results.query.isEmpty() && results.count > 0);
        int label = results.query.isEmpty() ? R.string.word_count : R.string.match_count;
        count.setText(results.failed() ? "" : getString(label, LookupText.number(results.count)));
        if (results.count > 0) {
            DictionaryViewModel.Tab tab = model.tab();
            layout.scrollToPositionWithOffset(tab.position, tab.offset);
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
            heading.setText(R.string.load_failed);
            hint.setText(R.string.load_failed_hint);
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
            button.setOnClickListener(v -> changeSection(Section.DICTIONARY, ""));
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
        boolean prioritizeWords = !displayed.suggestions.isEmpty() && height < dp(this, 165) * scale;
        visible(empty.findViewById(R.id.empty_icon), !shortView);
        visible(empty.findViewById(R.id.empty_title), !prioritizeWords);
        int vertical = dp(this, shortView ? 4 : 24);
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
    }

    private void confirmClear() {
        Section selected = model.section();
        if (selected == Section.DICTIONARY) return;
        boolean saved = selected == Section.FAVORITES;
        new MaterialAlertDialogBuilder(this)
                .setTitle(saved ? R.string.clear_favorites : R.string.clear_history)
                .setMessage(saved ? R.string.clear_favorites_hint : R.string.clear_history_hint)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.clear, (dialog, which) -> model.clear(selected))
                .show();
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
        AlertDialog dialog = new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.alphabet).setView(scroll)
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
                    model.jumpTo(letter);
                    syncSection();
                });
                row.addView(button, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            }
        }
        dialog.show();
    }

    private void about() {
        hideKeyboard();
        // A three-button Material action bar can be clipped on short or narrow screens.
        AlertDialog dialog = new MaterialAlertDialogBuilder(this,
                com.google.android.material.R.style.ThemeOverlay_Material3_MaterialAlertDialog_Centered)
                .setTitle(R.string.about)
                .setView(R.layout.about)
                .setPositiveButton(R.string.close, null)
                .show();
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
        AlertDialog dialog = new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.privacy_policy)
                .setMessage(R.string.privacy_text)
                .setNegativeButton(R.string.open_in_browser, null)
                .setPositiveButton(R.string.close, null)
                .show();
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
        int size = settings.size();
        boolean previews = settings.previews();
        settings.show(this, () -> {
            if (settings.size() != size) reader.resize(settings.size());
            if (settings.previews() != previews) {
                adapter.setPreviews(settings.previews());
                model.tab().offset = 0;
                layout.scrollToPositionWithOffset(model.tab().position, 0);
            }
        });
    }

    void showKeyboard(EditText field) {
        field.requestFocus();
        system.show(WindowInsetsCompat.Type.ime());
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
        if (!text.isEmpty()) lookup(text);
    }

    @Override public boolean onKeyShortcut(int keyCode, KeyEvent event) {
        if (event.isCtrlPressed()) {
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
                if (selected != null && selected.entry != null) model.toggleFavorite(selected.entry);
                return true;
            }
        }
        return super.onKeyShortcut(keyCode, event);
    }

    @Override public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_ESCAPE && back.isEnabled()) {
            back.handleOnBackPressed();
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    @Override protected void onSaveInstanceState(@NonNull Bundle state) {
        rememberScroll();
        model.save(state);
        reader.save(state);
        super.onSaveInstanceState(state);
    }

    @Override protected void onDestroy() {
        progress.removeCallbacks(showProgress);
        super.onDestroy();
    }
}
