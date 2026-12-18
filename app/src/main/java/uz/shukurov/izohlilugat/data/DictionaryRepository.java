package uz.shukurov.izohlilugat.data;

import android.content.Context;
import android.database.Cursor;
import android.database.DatabaseUtils;
import android.database.sqlite.SQLiteDatabase;
import android.os.Handler;
import android.os.Looper;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArraySet;

/**
 * Process-wide offline repository. Operations are blocking and must run on a worker thread.
 * Only immutable values leave this class, never cursors, activities or callbacks.
 */
public final class DictionaryRepository {
    public interface Listener {
        /** Runs on the main thread after a successful write. Zero identifies an entire list. */
        void libraryChanged(Section section, long id, boolean favorite);
    }

    private static DictionaryRepository instance;
    private final LibraryDatabase library;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Set<Listener> listeners = new CopyOnWriteArraySet<>();
    private final Random random = new Random();
    private SearchPlan previous;

    public static synchronized DictionaryRepository get(Context context) {
        if (instance == null) instance = new DictionaryRepository(context.getApplicationContext());
        return instance;
    }

    DictionaryRepository(Context context) {
        library = new LibraryDatabase(context);
    }

    public void addListener(Listener listener) {
        listeners.add(listener);
    }

    public void removeListener(Listener listener) {
        listeners.remove(listener);
    }

    // Enqueue while holding the repository lock to deliver changes in commit order.
    // The origin window may already have closed by the time a queued save completes.
    private void changed(Section section, long id, boolean favorite) {
        previous = null;
        if (!listeners.isEmpty()) main.post(() -> {
            for (Listener listener : listeners) listener.libraryChanged(section, id, favorite);
        });
    }

    private SQLiteDatabase db() {
        return library.getWritableDatabase();
    }

    private SearchPlan plan(Section section, String query) {
        if (section == null) throw new IllegalArgumentException("Missing dictionary section");
        String normalized = SearchKey.normalize(query);
        if (previous == null || previous.section != section || !previous.normalized.equals(normalized)) {
            previous = new SearchPlan(db(), section, normalized);
        }
        return previous;
    }

    public synchronized int count(Section section, String query) {
        return plan(section, query).count;
    }

    public synchronized List<Entry> list(Section section, String query, int limit, int offset) {
        if (limit < 0 || offset < 0) throw new IllegalArgumentException("Negative page size or offset");
        SearchPlan search = plan(section, query);
        if (limit == 0 || offset >= search.count) return Collections.emptyList();
        List<Entry> entries = new ArrayList<>();
        try (Cursor cursor = search.page(db(), limit, offset)) {
            while (cursor.moveToNext()) entries.add(read(cursor));
        }
        return entries;
    }

    /** Returns the first index of an Uzbek letter or prefix in unfiltered browse, or -1. */
    public synchronized int firstOffset(String prefix) {
        String key = SearchKey.normalize(prefix);
        if (key.isEmpty()) return -1;
        if (key.length() == 1 || key.equals("o'") || key.equals("g'")
                || key.equals("sh") || key.equals("ch") || key.equals("ng")) {
            return (int) DatabaseUtils.longForQuery(db(),
                    "SELECT coalesce(min(position), -1) FROM book.browse WHERE initial = ?",
                    new String[]{key});
        }
        String fold = key.replace("'", "");
        return (int) DatabaseUtils.longForQuery(db(),
                "SELECT coalesce(min(b.position), -1) FROM book.search s"
                        + " JOIN book.browse b ON b.entry_id = s.entry_id"
                        + " WHERE s.canonical = 1 AND s.folded >= ? AND s.folded < ?"
                        + " AND instr(s.normalized, ?) = 1",
                new String[]{fold, fold + '\uffff', key});
    }

    /** Null if a saved navigation state refers to an entry absent from this edition. */
    public synchronized Entry getEntry(long id) {
        return find(id, true);
    }

    private Entry find(long id, boolean full) {
        String columns = SearchPlan.UNRANKED + (full ? ", i.latin_def" : "");
        try (Cursor cursor = db().rawQuery(columns + SearchPlan.ENTRIES + " WHERE b.entry_id = ?",
                new String[]{Long.toString(id)})) {
            return cursor.moveToFirst() ? read(cursor) : null;
        }
    }

    public synchronized Entry randomEntry() {
        int size = count(Section.DICTIONARY, "");
        if (size == 0) return null;
        long id = DatabaseUtils.longForQuery(db(),
                "SELECT entry_id FROM book.browse WHERE position = ?",
                new String[]{String.valueOf(random.nextInt(size))});
        return getEntry(id);
    }

    private static Entry read(Cursor row) {
        String text = row.getString(2);
        int paragraph = text.indexOf("\n\n");
        if (paragraph > 0) text = text.substring(0, paragraph);
        text = text.replace('\n', ' ').trim();
        if (text.length() > 140) {
            int boundary = text.lastIndexOf(' ', 139);
            text = text.substring(0, boundary < 90 ? 139 : boundary) + "…";
        }
        return new Entry(row.getLong(0), row.getString(1), text,
                row.getColumnCount() > 6 ? row.getString(6) : "", row.getInt(3) != 0,
                row.getInt(4) != 0, SearchPlan.match(row.getInt(5)));
    }

    /** Close alternatives only. A suggestion is never opened or recorded automatically. */
    public synchronized List<Entry> suggestions(String query, int limit) {
        String normalized = SearchKey.normalize(query);
        String key = normalized.replace("'", "");
        int size = key.length();
        if (limit <= 0 || size < 3 || size > 48 || !key.matches("[a-z-]+")) {
            return Collections.emptyList();
        }
        // Inflected selections such as “kitoblarimdan” should suggest the book's
        // headword before trying edit distance. Only indexed canonical words qualify.
        List<Entry> result = new ArrayList<>();
        for (String form : Spelling.forms(normalized)) {
            String folded = form.replace("'", "");
            String lookup = "SELECT s.entry_id FROM book.search s"
                    + " JOIN book.browse b ON b.entry_id = s.entry_id"
                    + " WHERE s.folded = ? AND s.canonical = 1"
                    + " ORDER BY (s.normalized = ?) DESC, b.position LIMIT 1";
            try (Cursor rows = db().rawQuery(lookup, new String[]{folded, form})) {
                if (!rows.moveToFirst()) continue;
                long id = rows.getLong(0);
                boolean seen = false;
                for (Entry entry : result) if (entry.id == id) seen = true;
                if (!seen) result.add(find(id, false));
                if (result.size() == limit) break;
            }
        }
        if (!result.isEmpty()) return result;
        Spelling spelling = new Spelling(key, Math.min(limit, 8));
        // Narrow the candidates in SQLite before reading any words into Java.
        String sql = "SELECT entry_id, folded FROM book.search WHERE canonical = 1"
                + " AND length(folded) BETWEEN CAST(? AS INTEGER) AND CAST(? AS INTEGER)"
                + " AND (substr(folded, 1, 1) = ? OR substr(folded, -1) = ? OR instr(folded, ?) > 0)";
        int middle = (size - 2) / 2;
        String[] args = {String.valueOf(size - spelling.maxEdits), String.valueOf(size + spelling.maxEdits),
                key.substring(0, 1), key.substring(size - 1), key.substring(middle, middle + 2)};
        try (Cursor cursor = db().rawQuery(sql, args)) {
            while (cursor.moveToNext()) spelling.offer(cursor.getLong(0), cursor.getString(1));
        }
        for (long id : spelling.ids()) result.add(find(id, false));
        return result;
    }

    public synchronized void setFavorite(long id, boolean favorite) {
        LibraryDatabase.setFavorite(db(), id, favorite);
        changed(Section.FAVORITES, id, favorite);
    }

    public synchronized void recordVisit(long id) {
        LibraryDatabase.recordVisit(db(), id);
        changed(Section.HISTORY, id, false);
    }

    public synchronized void removeHistory(long id) {
        db().execSQL("DELETE FROM history WHERE entry_id = ?", new Object[]{id});
        changed(Section.HISTORY, id, false);
    }

    public synchronized void clear(Section section) {
        library.clear(section);
        changed(section, 0, false);
    }

    synchronized void close() {
        library.close();
        previous = null;
    }
}
