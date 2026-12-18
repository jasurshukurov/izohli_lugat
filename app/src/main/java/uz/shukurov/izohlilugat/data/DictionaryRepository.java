package uz.shukurov.izohlilugat.data;

import android.content.Context;
import android.database.Cursor;
import android.database.DatabaseUtils;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteException;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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

        /** Runs on the main thread when bookmark status becomes unavailable or returns. */
        default void libraryAvailabilityChanged() {}
    }

    private static DictionaryRepository instance;
    private final LibraryDatabase library;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Set<Listener> listeners = new CopyOnWriteArraySet<>();
    private final Random random = new Random();
    private SearchPlan previous;
    private volatile SQLiteDatabase bookOnly;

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

    /** Safe for row binding on the main thread. Never opens a file or waits for a query. */
    public boolean isLibraryUnavailable() {
        return bookOnly != null;
    }

    private void availabilityChanged() {
        previous = null;
        if (!listeners.isEmpty()) main.post(() -> {
            for (Listener listener : listeners) listener.libraryAvailabilityChanged();
        });
    }

    private SQLiteDatabase book() {
        if (bookOnly != null) return bookOnly;
        try {
            return library.getWritableDatabase();
        } catch (SQLiteException e) {
            Log.w("DictionaryRepository", "Personal library unavailable. Opening the book alone.");
            bookOnly = library.openBookOnly();
            availabilityChanged();
            return bookOnly;
        }
    }

    // A personal-list request explicitly retries the real library. Never present a
    // successfully loaded empty list if the user's data could not actually be read.
    private SQLiteDatabase database(Section section) {
        if (section == Section.DICTIONARY) return book();
        SQLiteDatabase db = library.getWritableDatabase();
        if (bookOnly != null) {
            bookOnly.close();
            bookOnly = null;
            availabilityChanged();
        }
        return db;
    }

    private SQLiteDatabase writable() {
        // Automatic history visits must not repeatedly reopen a damaged database.
        if (bookOnly != null) throw new SQLiteException("Personal library unavailable");
        return library.getWritableDatabase();
    }

    private SearchPlan plan(Section section, String query) {
        if (section == null) throw new IllegalArgumentException("Missing dictionary section");
        String normalized = SearchKey.lookup(query);
        // A printed alias can itself end in punctuation (БЕГИМ:). Preserve
        // an indexed spelling before applying the more permissive cleanup.
        String literal = SearchKey.normalize(query);
        if (!literal.equals(normalized) && !literal.isEmpty() && literal.length() <= 256
                && DatabaseUtils.longForQuery(database(section),
                "SELECT EXISTS(SELECT 1 FROM book.search WHERE folded = ? AND normalized = ?)",
                new String[]{literal.replace("'", ""), literal}) != 0) {
            normalized = literal;
        }
        if (previous == null || previous.section != section || !previous.normalized.equals(normalized)) {
            previous = new SearchPlan(database(section), section, normalized);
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
        try (Cursor cursor = search.page(database(section), limit, offset)) {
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
            return (int) DatabaseUtils.longForQuery(book(),
                    "SELECT coalesce(min(position), -1) FROM book.browse WHERE initial = ?",
                    new String[]{key});
        }
        String fold = key.replace("'", "");
        return (int) DatabaseUtils.longForQuery(book(),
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

    public synchronized Entry getEntry(long id, String query) {
        String folded = SearchKey.lookup(query).replace("'", "");
        if (folded.indexOf(' ') < 0 || folded.length() > 256) return find(id, true);
        String sql = SearchPlan.UNRANKED + ", i.latin_def, " + SearchPlan.PHRASE
                + SearchPlan.ENTRIES + " WHERE b.entry_id = ?";
        try (Cursor cursor = book().rawQuery(sql, new String[]{folded, Long.toString(id)})) {
            return cursor.moveToFirst() ? read(cursor) : null;
        }
    }

    private Entry find(long id, boolean full) {
        String columns = SearchPlan.UNRANKED + (full ? ", i.latin_def" : "");
        try (Cursor cursor = book().rawQuery(columns + SearchPlan.ENTRIES + " WHERE b.entry_id = ?",
                new String[]{Long.toString(id)})) {
            return cursor.moveToFirst() ? read(cursor) : null;
        }
    }

    public synchronized Entry randomEntry() {
        int size = count(Section.DICTIONARY, "");
        if (size == 0) return null;
        long id = DatabaseUtils.longForQuery(book(),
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
            int end = boundary < 90 ? 139 : boundary;
            if (Character.isHighSurrogate(text.charAt(end - 1))) end--;
            text = text.substring(0, end);
            if (!text.endsWith("…")) text += "…";
        }
        String definition = row.getColumnCount() > 6 ? row.getString(6) : "";
        int start = row.getColumnCount() > 7 ? row.getInt(7) - 1 : 0;
        // SQLite counts Unicode scalar values, while TextView uses UTF-16.
        int offset = start > 0 && start < definition.codePointCount(0, definition.length())
                ? definition.offsetByCodePoints(0, start) : 0;
        return new Entry(row.getLong(0), row.getString(1), text, definition, row.getInt(3) != 0,
                row.getInt(4) != 0, SearchPlan.match(row.getInt(5)), offset);
    }

    /** Close alternatives only. A suggestion is never opened or recorded automatically. */
    public synchronized List<Entry> suggestions(String query, int limit) {
        String normalized = SearchKey.lookup(query);
        String key = normalized.replace("'", "");
        int size = key.length();
        if (limit <= 0 || size < 3 || size > 48 || !key.matches("[a-z-]+")) {
            return Collections.emptyList();
        }
        // Try every root before choosing a tier. This keeps bormoq ahead of
        // bo‘ramoq for borayotgan and admits the indexed alias sog‘liq for sog‘liqni.
        List<Map<String, Long>> tiers = Arrays.asList(new LinkedHashMap<>(), new LinkedHashMap<>(),
                new LinkedHashMap<>(), new LinkedHashMap<>());
        String lookup = "SELECT s.entry_id, s.normalized, s.canonical, i.latin FROM book.search s"
                + " JOIN book.browse b ON b.entry_id = s.entry_id"
                + " JOIN book.izohli i ON i.id = s.entry_id"
                + " WHERE s.folded = ? ORDER BY b.position";
        for (String form : Spelling.forms(normalized)) {
            String folded = form.replace("'", "");
            try (Cursor rows = book().rawQuery(lookup, new String[]{folded})) {
                while (rows.moveToNext()) {
                    // Match the exact and folded ranks used by SearchPlan.
                    int rank = (form.equals(rows.getString(1)) ? 0 : 2) + (1 - rows.getInt(2));
                    Map<String, Long> matches = tiers.get(rank);
                    // One button per displayed spelling. Tapping it lists all meanings.
                    String word = rows.getString(3);
                    if (!matches.containsKey(word)) matches.put(word, rows.getLong(0));
                }
            }
            if (tiers.get(0).size() >= limit) break;
        }
        List<Entry> result = new ArrayList<>();
        for (Map<String, Long> matches : tiers) {
            for (long id : matches.values()) {
                result.add(find(id, false));
                if (result.size() == limit) break;
            }
            if (!result.isEmpty()) return result;
        }
        Spelling spelling = new Spelling(key, Math.min(limit, 8));
        // Narrow the candidates in SQLite before reading any words into Java.
        String sql = "SELECT entry_id, folded FROM book.search WHERE canonical = 1"
                + " AND length(folded) BETWEEN CAST(? AS INTEGER) AND CAST(? AS INTEGER)"
                + " AND (substr(folded, 1, 1) = ? OR substr(folded, -1) = ? OR instr(folded, ?) > 0)";
        int middle = (size - 2) / 2;
        String[] args = {String.valueOf(size - spelling.maxEdits), String.valueOf(size + spelling.maxEdits),
                key.substring(0, 1), key.substring(size - 1), key.substring(middle, middle + 2)};
        try (Cursor cursor = book().rawQuery(sql, args)) {
            while (cursor.moveToNext()) spelling.offer(cursor.getLong(0), cursor.getString(1));
        }
        for (long id : spelling.ids()) result.add(find(id, false));
        return result;
    }

    public synchronized void setFavorite(long id, boolean favorite) {
        if (LibraryDatabase.updateEntry(writable(), Section.FAVORITES, id, favorite)) {
            changed(Section.FAVORITES, id, favorite);
        }
    }

    public synchronized void recordVisit(long id) {
        if (LibraryDatabase.updateEntry(writable(), Section.HISTORY, id, true)) {
            changed(Section.HISTORY, id, false);
        }
    }

    public synchronized void removeHistory(long id) {
        if (LibraryDatabase.updateEntry(writable(), Section.HISTORY, id, false)) {
            changed(Section.HISTORY, id, false);
        }
    }

    public synchronized void clear(Section section) {
        writable();
        library.clear(section);
        changed(section, 0, false);
    }

    synchronized void close() {
        if (bookOnly != null) {
            bookOnly.close();
            bookOnly = null;
        }
        library.close();
        previous = null;
    }
}
