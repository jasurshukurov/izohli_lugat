package uz.shukurov.izohlilugat;

import android.annotation.SuppressLint;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.BackgroundColorSpan;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageButton;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.core.view.AccessibilityDelegateCompat;
import androidx.core.view.ViewCompat;
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat;
import androidx.recyclerview.widget.RecyclerView;

import uz.shukurov.izohlilugat.DictionaryViewModel.Results;
import uz.shukurov.izohlilugat.data.Entry;
import uz.shukurov.izohlilugat.data.SearchKey;
import uz.shukurov.izohlilugat.data.Section;

final class WordAdapter extends RecyclerView.Adapter<WordAdapter.Holder> {
    // Report the open row without propagating "selected" to its independent buttons.
    private static final AccessibilityDelegateCompat ROW_ACCESSIBILITY = new AccessibilityDelegateCompat() {
        @Override public void onInitializeAccessibilityNodeInfo(
                @NonNull View view, @NonNull AccessibilityNodeInfoCompat info) {
            super.onInitializeAccessibilityNodeInfo(view, info);
            info.setSelected(view.isActivated());
        }
    };

    private final DictionaryViewModel model;
    private Results results;
    private int revision;
    private long selected;
    private boolean previews;

    WordAdapter(DictionaryViewModel model, boolean previews) {
        this.model = model;
        this.previews = previews;
    }

    // Every row changes height when the user switches between previews and headwords.
    @SuppressLint("NotifyDataSetChanged")
    void setPreviews(boolean enabled) {
        previews = enabled;
        notifyDataSetChanged();
    }

    // A new term replaces the whole result set. Pages and individual saves use range updates.
    @SuppressLint("NotifyDataSetChanged")
    void show(Results next) {
        if (results == next && (next == null || revision == next.revision)) return;
        // LiveData only delivers the latest change when a stopped window resumes.
        boolean oneChange = results == next && next != null && next.revision == revision + 1;
        results = next;
        revision = next == null ? 0 : next.revision;
        if (!oneChange) {
            notifyDataSetChanged();
        } else if (next.changedSize > 0) {
            notifyItemRangeChanged(next.changedStart, next.changedSize);
        }
    }

    void select(RecyclerView list, long id) {
        selected = id;
        for (int i = 0; i < list.getChildCount(); i++) {
            View row = list.getChildAt(i);
            int position = list.getChildAdapterPosition(row);
            if (position != RecyclerView.NO_POSITION && results != null) {
                Entry entry = results.get(position);
                row.setActivated(entry != null && entry.id == id);
            }
        }
    }

    @Override public int getItemCount() {
        return results == null ? 0 : Math.max(0, results.count);
    }

    @NonNull @Override public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        return new Holder(LayoutInflater.from(parent.getContext())
                .inflate(R.layout.word_row, parent, false));
    }

    @Override public void onBindViewHolder(@NonNull Holder holder, int position) {
        Entry entry = results.get(position);
        if (entry == null) model.loadPage(results, position);
        // Recycling can clear item delegates when no accessibility service is running.
        // Install before RecyclerView wraps each bound row with collection metadata.
        ViewCompat.setAccessibilityDelegate(holder.itemView, ROW_ACCESSIBILITY);
        holder.bind(entry);
    }

    @Override public void onViewAttachedToWindow(@NonNull Holder holder) {
        holder.itemView.setActivated(holder.currentId != DictionaryViewModel.NONE
                && holder.currentId == selected);
    }

    final class Holder extends RecyclerView.ViewHolder {
        private final View content;
        private final TextView word, snippet;
        private final ImageButton bookmark, remove;
        private final int matchColor, normalHeight, compactHeight, compactLines;
        private long currentId;

        Holder(View view) {
            super(view);
            content = view.findViewById(R.id.row_content);
            normalHeight = content.getMinimumHeight();
            compactHeight = Ui.dp(view.getContext(), 56);
            // Allow space to distinguish homonyms with a common opening phrase.
            compactLines = view.getResources().getConfiguration().fontScale > 1.3f ? 2 : 1;
            word = view.findViewById(R.id.row_word);
            snippet = view.findViewById(R.id.row_snippet);
            bookmark = view.findViewById(R.id.row_favorite);
            remove = view.findViewById(R.id.row_remove);
            matchColor = ContextCompat.getColor(view.getContext(), R.color.match);
            view.setOnClickListener(v -> {
                Entry entry = current();
                if (entry != null) model.open(entry.id);
            });
            bookmark.setOnClickListener(v -> {
                Entry entry = current();
                if (entry != null) model.toggleFavorite(entry);
            });
            remove.setOnClickListener(v -> {
                Entry entry = current();
                if (entry != null) model.removeHistory(entry.id);
            });
        }

        private Entry current() {
            int index = getBindingAdapterPosition();
            return results != null && results == model.results.getValue() && index >= 0
                    ? results.get(index) : null;
        }

        void bind(Entry entry) {
            currentId = entry == null ? DictionaryViewModel.NONE : entry.id;
            int minimum = previews ? normalHeight : compactHeight;
            if (content.getMinimumHeight() != minimum) content.setMinimumHeight(minimum);
            int lines = previews ? 2 : compactLines;
            if (snippet.getMaxLines() != lines) snippet.setMaxLines(lines);
            // Saved words and history can contain one meaning without its neighbors.
            boolean show = entry != null && (previews || entry.homonym) && !entry.snippet.isEmpty();
            Ui.visible(snippet, show);
            itemView.setEnabled(entry != null);
            itemView.setActivated(entry != null && entry.id == selected);
            boolean personal = entry != null && !model.libraryUnavailable();
            Ui.visible(bookmark, personal);
            Ui.visible(remove, personal && results.section == Section.HISTORY);
            if (entry == null) {
                word.setText(R.string.loading);
                snippet.setText(null);
                return;
            }
            if (results.query.isEmpty()) {
                word.setText(entry.word);
            } else {
                SpannableString highlighted = new SpannableString(entry.word);
                for (LookupText.Hit hit : LookupText.matches(entry.word, SearchKey.lookup(results.query))) {
                    highlighted.setSpan(new BackgroundColorSpan(matchColor), hit.start,
                            hit.end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                }
                word.setText(highlighted);
            }
            snippet.setText(show ? entry.snippet : null);
            Ui.bookmark(bookmark, entry, false);
            if (results.section == Section.HISTORY) {
                remove.setContentDescription(Ui.actionDescription(
                        itemView.getContext(), R.string.remove_history, entry));
            }
        }
    }
}
