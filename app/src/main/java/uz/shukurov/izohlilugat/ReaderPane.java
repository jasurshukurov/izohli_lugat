package uz.shukurov.izohlilugat;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.text.Layout;
import android.text.Spannable;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.BackgroundColorSpan;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.text.style.StyleSpan;
import android.view.ActionMode;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.widget.TooltipCompat;
import androidx.core.content.ContextCompat;
import androidx.core.view.OneShotPreDrawListener;
import androidx.core.view.ViewCompat;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.util.Collections;
import java.util.List;

import uz.shukurov.izohlilugat.data.Entry;

import static uz.shukurov.izohlilugat.Ui.visible;

final class ReaderPane {
    private final MainActivity activity;
    private final DictionaryViewModel model;
    private final View pane, toolbar, actions, state, progress, findBar, senses;
    private final ImageButton favorite, findToggle;
    private final TextView word, definition, findCount;
    private final EditText findInput;
    private final ScrollView scroll;
    private final BackgroundColorSpan highlight;
    private final int accent;
    private Entry entry;
    private DefinitionText article;
    private long restoringId;
    private int restoreLine, restoreScroll, restoreHit;
    private String restoreFind;
    private List<LookupText.Hit> matches = Collections.emptyList();
    private int currentHit;
    private boolean compact;

    ReaderPane(MainActivity activity, DictionaryViewModel model, Bundle saved, int size) {
        this.activity = activity;
        this.model = model;
        pane = activity.findViewById(R.id.reader);
        toolbar = pane.findViewById(R.id.reader_bar);
        actions = pane.findViewById(R.id.reader_actions);
        state = pane.findViewById(R.id.reader_state);
        progress = pane.findViewById(R.id.reader_progress);
        favorite = pane.findViewById(R.id.reader_favorite);
        scroll = pane.findViewById(R.id.reader_scroll);
        word = pane.findViewById(R.id.reader_word);
        definition = pane.findViewById(R.id.reader_definition);
        definition.setTextSize(size);
        senses = pane.findViewById(R.id.reader_senses);
        senses.setOnClickListener(v -> chooseSense());
        ViewCompat.setAccessibilityHeading(word, true);
        definition.setCustomSelectionActionModeCallback(new LookUpSelection());

        pane.findViewById(R.id.reader_back).setOnClickListener(v -> model.closeReader());
        pane.findViewById(R.id.reader_copy).setOnClickListener(v -> copy());
        pane.findViewById(R.id.reader_share).setOnClickListener(v -> share());
        pane.findViewById(R.id.reader_size).setOnClickListener(v -> activity.showSettings());
        favorite.setOnClickListener(v -> {
            if (entry != null) model.toggleFavorite(entry);
        });
        accent = ContextCompat.getColor(activity, R.color.accent);
        highlight = new BackgroundColorSpan(ContextCompat.getColor(activity, R.color.match));
        findBar = pane.findViewById(R.id.find_bar);
        findInput = pane.findViewById(R.id.find_input);
        findCount = pane.findViewById(R.id.find_count);
        Ui.listen(findInput, query -> find(query, 0), () -> move(1));
        findToggle = pane.findViewById(R.id.reader_find);
        findToggle.setOnClickListener(v -> {
            if (finding()) closeFind();
            else startFind();
        });
        pane.findViewById(R.id.find_previous).setOnClickListener(v -> move(-1));
        pane.findViewById(R.id.find_next).setOnClickListener(v -> move(1));
        pane.findViewById(R.id.find_close).setOnClickListener(v -> closeFind());
        if (saved != null) {
            restoringId = saved.getLong("reader.rendered");
            restoreLine = saved.getInt("reader.line", -1);
            restoreScroll = saved.getInt("reader.scroll");
            restoreFind = saved.getString("reader.find");
            restoreHit = saved.getInt("reader.hit");
        }
    }

    void show(DictionaryViewModel.Reader current) {
        boolean loaded = current != null && current.entry != null;
        visible(progress, current != null && !loaded && !current.failed);
        visible(actions, loaded);
        visible(scroll, loaded);
        visible(state, current == null || current.failed);
        if (!loaded || entry == null || entry.id != current.id) closeFind();
        visible(toolbar, current != null && !(compact && finding()));
        if (current == null || current.failed) {
            boolean failed = current != null;
            TextView title = state.findViewById(R.id.reader_state_title);
            TextView hint = state.findViewById(R.id.reader_state_hint);
            MaterialButton action = state.findViewById(R.id.reader_state_action);
            title.setText(failed ? R.string.reader_load_failed : R.string.reader_idle);
            hint.setText(failed ? R.string.load_failed_hint : R.string.reader_idle_hint);
            action.setText(failed ? R.string.retry : R.string.random_word);
            action.setIconResource(failed ? 0 : R.drawable.ic_shuffle);
            action.setOnClickListener(v -> model.open(failed ? current.id : DictionaryViewModel.RANDOM));
        }
        if (!loaded) {
            entry = null;
            article = null;
            ViewCompat.setAccessibilityPaneTitle(pane, null);
            word.setText(null);
            definition.setText(null);
            return;
        }
        boolean same = entry != null && entry.id == current.id;
        entry = current.entry;
        Ui.bookmark(favorite, entry, true);
        if (same) return;

        word.setText(entry.word);
        article = new DefinitionText(entry.definition);
        visible(senses, article.navigable);
        definition.setText(format(article), TextView.BufferType.SPANNABLE);
        ViewCompat.setAccessibilityPaneTitle(pane, entry.word);
        scroll.scrollTo(0, 0);
        if (entry.id == restoringId) {
            if (restoreFind != null) {
                setFinding(true);
                findInput.setText(restoreFind);
                findInput.setSelection(findInput.length());
                find(restoreFind, restoreHit);
            }
            // A match scrolls itself into view. Empty and unsuccessful searches have no target.
            if (restoreFind == null || matches.isEmpty()) restore(restoreLine, restoreScroll);
        }
        restoringId = DictionaryViewModel.NONE;
    }

    private CharSequence format(DefinitionText text) {
        SpannableString styled = new SpannableString(text.text);
        if (text.originEnd != 0) {
            int gray = ContextCompat.getColor(activity, R.color.secondary);
            styled.setSpan(new ForegroundColorSpan(gray), 0, text.originEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            styled.setSpan(new RelativeSizeSpan(0.92f), 0, text.originEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            styled.setSpan(new StyleSpan(Typeface.ITALIC), 0, text.originEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        for (LookupText.Hit number : text.numbers) {
            styleNumber(styled, number.start, number.end);
        }
        return styled;
    }

    private void styleNumber(SpannableString styled, int start, int end) {
        styled.setSpan(new StyleSpan(Typeface.BOLD), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        styled.setSpan(new ForegroundColorSpan(accent), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    }

    private void chooseSense() {
        if (article == null || !article.navigable) return;
        closeFind();
        DefinitionText current = article;
        CharSequence[] labels = new CharSequence[current.numbers.size()];
        for (int i = 0; i < labels.length; i++) {
            LookupText.Hit number = current.numbers.get(i);
            SpannableString label = new SpannableString(current.preview(i));
            styleNumber(label, 0, number.end - number.start);
            labels[i] = label;
        }
        new MaterialAlertDialogBuilder(activity)
                .setTitle(entry.word)
                .setAdapter(new ArrayAdapter<>(activity, R.layout.sense_item, labels), (dialog, index) -> {
                    if (article != current) return;
                    int position = current.numbers.get(index).start;
                    Layout layout = definition.getLayout();
                    if (layout == null) return;
                    int y = definition.getTop() + definition.getTotalPaddingTop()
                            + layout.getLineTop(layout.getLineForOffset(position));
                    scroll.scrollTo(0, Math.max(0, y - Ui.dp(activity, 12)));
                })
                .setNegativeButton(R.string.close, null)
                .show();
    }

    // Anchor to a character, not a pixel, so a long definition keeps its place after reflow.
    private int firstCharacter() {
        Layout layout = definition.getLayout();
        int y = scroll.getScrollY() - definition.getTop() - definition.getTotalPaddingTop();
        return layout == null || y < 0 ? -1 : layout.getLineStart(layout.getLineForVertical(y));
    }

    private void restore(int offset, int fallback) {
        long id = entry.id;
        OneShotPreDrawListener.add(definition, () -> {
            if (entry == null || entry.id != id) return;
            Layout layout = definition.getLayout();
            int top = fallback;
            if (layout != null && offset >= 0 && offset < definition.length()) {
                top = definition.getTop() + definition.getTotalPaddingTop()
                        + layout.getLineTop(layout.getLineForOffset(offset));
            }
            scroll.scrollTo(0, top);
        });
    }

    void resize(int size) {
        int offset = firstCharacter();
        definition.setTextSize(size);
        if (entry != null) restore(offset, scroll.getScrollY());
    }

    void save(Bundle state) {
        if (entry == null) return;
        state.putLong("reader.rendered", entry.id);
        state.putInt("reader.line", firstCharacter());
        state.putInt("reader.scroll", scroll.getScrollY());
        if (finding()) {
            state.putString("reader.find", findInput.getText().toString());
            state.putInt("reader.hit", currentHit);
        }
    }

    void compact(boolean value) {
        compact = value;
        visible(toolbar, model.reader.getValue() != null && !(compact && finding()));
    }

    boolean finding() {
        return findBar.getVisibility() == View.VISIBLE;
    }

    private void setFinding(boolean open) {
        visible(findBar, open);
        visible(toolbar, open ? !compact : model.reader.getValue() != null);
        String label = activity.getString(open ? R.string.exit_find : R.string.find_in_definition);
        findToggle.setContentDescription(label);
        TooltipCompat.setTooltipText(findToggle, label);
    }

    void startFind() {
        if (entry == null) return;
        setFinding(true);
        findInput.selectAll();
        activity.showKeyboard(findInput);
    }

    void closeFind() {
        if (!finding()) return;
        if (findInput.hasFocus()) activity.hideKeyboard();
        findInput.setText("");
        setFinding(false);
    }

    private void find(String query, int index) {
        if (entry == null) return;
        matches = LookupText.matches(article.text, query);
        currentHit = Math.min(index, Math.max(0, matches.size() - 1));
        showHit();
    }

    private void move(int delta) {
        if (matches.isEmpty()) return;
        currentHit = (currentHit + matches.size() + delta) % matches.size();
        showHit();
    }

    private void showHit() {
        if (entry == null || !(definition.getText() instanceof Spannable)) return;
        Spannable text = (Spannable) definition.getText();
        text.removeSpan(highlight);
        findCount.setText(findInput.length() == 0 ? "" : activity.getString(
                R.string.match_position, matches.isEmpty() ? 0 : currentHit + 1, matches.size()));
        if (matches.isEmpty()) return;
        LookupText.Hit hit = matches.get(currentHit);
        text.setSpan(highlight, hit.start, hit.end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        OneShotPreDrawListener.add(scroll, () -> {
            Layout layout = definition.getLayout();
            if (layout == null || matches.isEmpty() || matches.get(currentHit) != hit) return;
            int y = definition.getTop() + definition.getTotalPaddingTop()
                    + layout.getLineTop(layout.getLineForOffset(hit.start));
            scroll.scrollTo(0, Math.max(0, y - scroll.getHeight() / 3));
        });
        scroll.invalidate();
    }

    private String fullText() {
        return entry.word + "\n\n" + entry.definition;
    }

    private void copy() {
        if (entry == null) return;
        ClipboardManager clipboard = (ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
        try {
            clipboard.setPrimaryClip(ClipData.newPlainText(entry.word, fullText()));
            if (Build.VERSION.SDK_INT < 33) toast(R.string.copied);
        } catch (RuntimeException e) {
            toast(R.string.copy_failed);
        }
    }

    private void share() {
        if (entry == null) return;
        Intent text = new Intent(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_SUBJECT, entry.word)
                .putExtra(Intent.EXTRA_TEXT, fullText());
        try {
            activity.startActivity(Intent.createChooser(text, activity.getString(R.string.reader_share)));
        } catch (android.content.ActivityNotFoundException | SecurityException e) {
            toast(R.string.share_failed);
        }
    }

    private void toast(int text) {
        Toast.makeText(activity, text, Toast.LENGTH_SHORT).show();
    }

    private final class LookUpSelection implements ActionMode.Callback {
        @Override public boolean onCreateActionMode(ActionMode mode, Menu menu) {
            menu.add(Menu.NONE, R.id.reader_definition, Menu.NONE, R.string.search_dictionary);
            return true;
        }

        @Override public boolean onPrepareActionMode(ActionMode mode, Menu menu) {
            return false;
        }

        @Override public boolean onActionItemClicked(ActionMode mode, MenuItem item) {
            if (item.getItemId() != R.id.reader_definition) return false;
            int start = definition.getSelectionStart(), end = definition.getSelectionEnd();
            if (start < 0 || end < 0 || start == end) return false;
            String query = LookupText.selection(definition.getText()
                    .subSequence(Math.min(start, end), Math.max(start, end)));
            mode.finish();
            if (!query.isEmpty()) activity.lookup(query);
            return true;
        }

        @Override public void onDestroyActionMode(ActionMode mode) {}
    }
}
