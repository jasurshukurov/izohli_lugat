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
import androidx.recyclerview.widget.RecyclerView;

import uz.shukurov.izohlilugat.DictionaryViewModel.Results;
import uz.shukurov.izohlilugat.data.Entry;
import uz.shukurov.izohlilugat.data.Section;

final class WordAdapter extends RecyclerView.Adapter<WordAdapter.Holder> {
    private final DictionaryViewModel model;
    private Results results;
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
        if (results != next) {
            results = next;
            notifyDataSetChanged();
        } else if (next != null && next.changedSize > 0) {
            // Adjacent meanings can straddle two pages. Recheck the boundary rows as well.
            int padding = previews ? 0 : 1;
            int start = Math.max(0, next.changedStart - padding);
            int end = Math.min(next.count, next.changedStart + next.changedSize + padding);
            notifyItemRangeChanged(start, end - start);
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
        Entry entry = row(position);
        boolean clarify = !previews && entry != null
                && (SearchAction.homonyms(entry, row(position - 1))
                        || SearchAction.homonyms(entry, row(position + 1)));
        holder.bind(entry, clarify);
    }

    private Entry row(int position) {
        if (position < 0 || position >= results.count) return null;
        Entry entry = results.get(position);
        if (entry == null) model.loadPage(results, position);
        return entry;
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

        void bind(Entry entry, boolean clarify) {
            currentId = entry == null ? DictionaryViewModel.NONE : entry.id;
            int minimum = previews ? normalHeight : compactHeight;
            if (content.getMinimumHeight() != minimum) content.setMinimumHeight(minimum);
            int lines = previews ? 2 : compactLines;
            if (snippet.getMaxLines() != lines) snippet.setMaxLines(lines);
            boolean show = (previews || clarify) && entry != null && !entry.snippet.isEmpty();
            Ui.visible(snippet, show);
            itemView.setEnabled(entry != null);
            itemView.setActivated(entry != null && entry.id == selected);
            Ui.visible(bookmark, entry != null);
            Ui.visible(remove, entry != null && results.section == Section.HISTORY);
            if (entry == null) {
                word.setText(R.string.loading);
                snippet.setText(null);
                return;
            }
            if (results.query.isEmpty()) {
                word.setText(entry.word);
            } else {
                SpannableString highlighted = new SpannableString(entry.word);
                for (LookupText.Hit hit : LookupText.matches(entry.word, results.query)) {
                    highlighted.setSpan(new BackgroundColorSpan(matchColor), hit.start,
                            hit.end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                }
                word.setText(highlighted);
            }
            snippet.setText(show ? entry.snippet : null);
            Ui.bookmark(bookmark, entry, false);
            remove.setContentDescription(itemView.getContext()
                    .getString(R.string.remove_history, entry.word));
        }
    }
}
