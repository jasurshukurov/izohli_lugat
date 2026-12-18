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

import androidx.appcompat.app.AlertDialog;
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
    private static final class Anchor {
        final int offset, scrollY;
        final boolean hitOffscreen;

        Anchor(int offset, int scrollY, boolean hitOffscreen) {
            this.offset = offset;
            this.scrollY = scrollY;
            this.hitOffscreen = hitOffscreen;
        }
    }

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
    private int renderedVersion, restoringVersion;
    private Anchor savedAnchor, pendingAnchor;
    private int restoreHit;
    private String restoreFind;
    private int[] restoreSelection;
    private boolean restoringInput;
    private List<LookupText.Hit> matches = Collections.emptyList();
    private LookupText.Hit pendingReveal;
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
        Ui.listen(findInput, query -> {
            if (!restoringInput) find(query, 0, true);
        }, () -> move(1));
        scroll.addOnLayoutChangeListener((v, l, t, r, b, oldL, oldT, oldR, oldB) -> {
            int previousHeight = oldB - oldT;
            if (pendingAnchor == null && b > t && b - t < previousHeight && finding() && !matches.isEmpty()) {
                revealHit(matches.get(currentHit), previousHeight);
            }
        });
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
            restoringVersion = saved.getInt("reader.renderedVersion");
            savedAnchor = new Anchor(saved.getInt("reader.line", -1), saved.getInt("reader.scroll"),
                    saved.getBoolean("reader.hit.offscreen"));
            restoreFind = saved.getString("reader.find");
            restoreSelection = saved.getIntArray("reader.selection");
            restoreHit = saved.getInt("reader.hit");
        }
    }

    void show(DictionaryViewModel.Reader current) {
        if (current == null || current.id != restoringId || current.version != restoringVersion) {
            savedAnchor = null;
        }
        boolean loaded = current != null && current.entry != null;
        visible(progress, current != null && !loaded && !current.failed);
        visible(actions, loaded);
        visible(scroll, loaded);
        visible(state, current == null || current.failed);
        // A stopped window can miss the loading state between two phrases
        // in one article. Bookmark and library updates retain the same version.
        boolean same = loaded && entry != null && entry.id == current.id
                && renderedVersion == current.version;
        if (!same) closeFind();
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
            pendingAnchor = null;
            entry = null;
            article = null;
            ViewCompat.setAccessibilityPaneTitle(pane, null);
            word.setText(null);
            definition.setText(null);
            return;
        }
        entry = current.entry;
        renderedVersion = current.version;
        visible(favorite, !model.libraryUnavailable());
        Ui.bookmark(favorite, entry, true);
        if (same) return;

        word.setText(entry.word);
        article = new DefinitionText(entry.definition);
        visible(senses, article.navigable);
        definition.setText(format(article), TextView.BufferType.SPANNABLE);
        ViewCompat.setAccessibilityPaneTitle(pane, entry.word);
        jumpTo(0);
        if (entry.id == restoringId && savedAnchor != null) {
            if (restoreFind != null) {
                setFinding(true);
                restoringInput = true;
                findInput.setText(restoreFind);
                restoringInput = false;
                findInput.setSelection(findInput.length());
                MainActivity.restoreSelection(findInput, restoreFind, restoreSelection);
                find(findInput.getText().toString(), restoreHit, !savedAnchor.hitOffscreen);
            }
            // Preserve a passage the reader scrolled to after finding a match.
            if (restoreFind == null || matches.isEmpty() || savedAnchor.hitOffscreen) {
                restore(savedAnchor);
            }
        } else if (entry.phraseStart > 0) {
            restore(new Anchor(entry.phraseStart, 0, false), true);
        }
        savedAnchor = null;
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

    void chooseSense() {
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
        boolean scrollingTitle = activity.shortDialog();
        AlertDialog sensesDialog = new MaterialAlertDialogBuilder(activity)
                .setTitle(scrollingTitle ? null : entry.word)
                .setAdapter(new ArrayAdapter<>(activity, R.layout.sense_item, labels), (dialog, index) -> {
                    if (article != current) return;
                    // ListView counts the non-selectable heading in item positions.
                    int sense = scrollingTitle ? index - 1 : index;
                    if (sense < 0 || sense >= current.numbers.size()) return;
                    int position = current.numbers.get(sense).start;
                    Layout layout = definition.getLayout();
                    if (layout == null) {
                        restore(new Anchor(position, 0, false));
                        return;
                    }
                    int y = definition.getTop() + definition.getTotalPaddingTop()
                            + layout.getLineTop(layout.getLineForOffset(position));
                    jumpTo(Math.max(0, y - Ui.dp(activity, 12)));
                })
                .setNegativeButton(R.string.close, null)
                .create();
        if (scrollingTitle) {
            sensesDialog.getListView().addHeaderView(activity.dialogHeading(entry.word), null, false);
        }
        activity.present(MainActivity.Panel.SENSES, sensesDialog);
    }

    private void jumpTo(int y) {
        pendingAnchor = null;
        // ScrollView handles back-to-back requests by cancelling the previous
        // animation and moving immediately. fling(0) leaves one frame that
        // can undo a newer wheel scroll just before the position is saved.
        scroll.smoothScrollBy(0, 0);
        scroll.smoothScrollTo(0, y);
    }

    private Anchor anchor() {
        // setTextSize clears TextView's layout. Until the next draw, another
        // resize or a recreation must reuse the original visible character.
        if (pendingAnchor != null) return pendingAnchor;
        Layout layout = definition.getLayout();
        int y = scroll.getScrollY() - definition.getTop() - definition.getTotalPaddingTop();
        int offset = layout == null || y < 0 ? -1 : layout.getLineStart(layout.getLineForVertical(y));
        return new Anchor(offset, scroll.getScrollY(), finding() && hitOffscreen());
    }

    private void restore(Anchor anchor) {
        restore(anchor, false);
    }

    private void restore(Anchor anchor, boolean openingPhrase) {
        if (pendingAnchor == anchor) return;
        pendingAnchor = anchor;
        DefinitionText current = article;
        OneShotPreDrawListener.add(definition, () -> {
            if (article != current || pendingAnchor != anchor) return;
            Layout layout = definition.getLayout();
            int top = anchor.scrollY;
            if (layout != null && anchor.offset >= 0 && anchor.offset < definition.length()) {
                int line = layout.getLineForOffset(anchor.offset);
                int origin = definition.getTop() + definition.getTotalPaddingTop();
                top = origin + layout.getLineTop(line);
                if (openingPhrase) {
                    // Leave the heading in view if the phrase and its first
                    // lines of explanation are already on screen.
                    int last = Math.min(line + 2, layout.getLineCount() - 1);
                    top = origin + layout.getLineBottom(last) <= scroll.getHeight() ? 0
                            : Math.max(0, top - Ui.dp(activity, 12));
                }
            }
            jumpTo(top);
        });
    }

    void resize(int size) {
        if (entry != null) restore(anchor());
        definition.setTextSize(size);
    }

    void save(Bundle state) {
        if (entry != null) {
            boolean open = finding();
            savePassage(state, entry.id, renderedVersion, anchor(), open ? findInput.getText().toString() : null,
                    open ? MainActivity.selection(findInput) : null, currentHit);
            return;
        }
        // A second rotation can interrupt a cold start before the book opens.
        DictionaryViewModel.Reader current = model.reader.getValue();
        if (savedAnchor != null && current != null && current.id == restoringId
                && current.version == restoringVersion) {
            savePassage(state, restoringId, restoringVersion, savedAnchor, restoreFind, restoreSelection, restoreHit);
        }
    }

    private static void savePassage(Bundle state, long id, int version, Anchor anchor, String query,
                                    int[] selection, int hit) {
        state.putLong("reader.rendered", id);
        state.putInt("reader.renderedVersion", version);
        state.putInt("reader.line", anchor.offset);
        state.putInt("reader.scroll", anchor.scrollY);
        if (query != null) {
            state.putString("reader.find", query);
            state.putIntArray("reader.selection", selection);
            state.putInt("reader.hit", hit);
            state.putBoolean("reader.hit.offscreen", anchor.hitOffscreen);
        }
    }

    private boolean hitOffscreen() {
        Layout layout = definition.getLayout();
        if (matches.isEmpty() || layout == null || scroll.getHeight() <= 0) return false;
        LookupText.Hit hit = matches.get(currentHit);
        // A just-selected hit is still waiting for its first frame. The reader
        // hasn't scrolled away from it, so reveal it again after recreation.
        if (pendingReveal == hit) return false;
        // A phrase can wrap. Any visible line of the selection keeps it in view after reflow.
        int top = scroll.getScrollY() - definition.getTop() - definition.getTotalPaddingTop();
        return layout.getLineBottom(layout.getLineForOffset(hit.end - 1)) <= top
                || layout.getLineTop(layout.getLineForOffset(hit.start)) >= top + scroll.getHeight();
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
        Ui.tooltip(findToggle);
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

    private void find(String query, int index, boolean reveal) {
        if (entry == null) return;
        matches = LookupText.matches(article.text, query);
        currentHit = Math.max(0, Math.min(index, matches.size() - 1));
        showHit(reveal);
    }

    private void move(int delta) {
        if (matches.isEmpty()) return;
        currentHit = (currentHit + matches.size() + delta) % matches.size();
        showHit(true);
    }

    private void showHit(boolean reveal) {
        pendingReveal = null;
        if (entry == null || !(definition.getText() instanceof Spannable)) return;
        Spannable text = (Spannable) definition.getText();
        text.removeSpan(highlight);
        boolean searching = findInput.length() != 0;
        int index = matches.isEmpty() ? 0 : currentHit + 1;
        findCount.setContentDescription(!searching ? null : matches.isEmpty()
                ? activity.getString(R.string.no_match)
                : activity.getString(R.string.match_announcement, index, matches.size()));
        // In narrow windows break at the slash, never in the middle of a number.
        int format = findCount.getMaxLines() > 1 && matches.size() >= 10
                ? R.string.stacked_match_position : R.string.match_position;
        findCount.setText(searching ? activity.getString(format, index, matches.size()) : "");
        if (matches.isEmpty()) return;
        LookupText.Hit hit = matches.get(currentHit);
        text.setSpan(highlight, hit.start, hit.end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        if (reveal) {
            pendingAnchor = null;
            pendingReveal = hit;
            OneShotPreDrawListener.add(scroll, () -> {
                if (pendingReveal != hit) return;
                pendingReveal = null;
                revealHit(hit, 0);
            });
        }
        scroll.invalidate();
    }

    private void revealHit(LookupText.Hit hit, int previousHeight) {
        Layout layout = definition.getLayout();
        if (layout == null || matches.isEmpty() || matches.get(currentHit) != hit) return;
        int line = layout.getLineForOffset(hit.start);
        int y = definition.getTop() + definition.getTotalPaddingTop() + layout.getLineTop(line);
        int lineHeight = layout.getLineBottom(line) - layout.getLineTop(line);
        int height = scroll.getHeight();
        if (previousHeight > 0) {
            // A keyboard can open after the highlight was restored. Only move a
            // previously visible match that the smaller viewport has obscured.
            int top = y - scroll.getScrollY();
            if (top < 0 || top >= previousHeight || top + lineHeight <= height) return;
        }
        int above = Math.min(height / 3, Math.max(0, (height - lineHeight) / 2));
        jumpTo(Math.max(0, y - above));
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
            menu.add(Menu.NONE, R.id.lookup_selection, Menu.NONE, R.string.search_dictionary);
            return true;
        }

        @Override public boolean onPrepareActionMode(ActionMode mode, Menu menu) {
            return false;
        }

        @Override public boolean onActionItemClicked(ActionMode mode, MenuItem item) {
            if (item.getItemId() != R.id.lookup_selection) return false;
            int start = definition.getSelectionStart(), end = definition.getSelectionEnd();
            String text = definition.getText().toString();
            if (start < 0 || end < 0 || start == end || Math.max(start, end) > text.length()) return false;
            String query = LookupText.selection(text.substring(Math.min(start, end), Math.max(start, end)));
            mode.finish();
            if (!query.isEmpty()) activity.lookup(query);
            return true;
        }

        @Override public void onDestroyActionMode(ActionMode mode) {}
    }
}
