package uz.shukurov.izohlilugat.data;

import android.content.Context;
import android.database.Cursor;
import android.database.DatabaseUtils;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteException;
import android.database.sqlite.SQLiteOpenHelper;
import android.util.Log;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** The only database that needs backing up. The book is attached for read-only queries. */
final class LibraryDatabase extends SQLiteOpenHelper {
    private static final String TAG = "LibraryDatabase";
    private static final String[] LEGACY_FILES = {"A.sqlite", "dictionary.sqlite"};
    private static final String FAVORITE = "favourite";
    private static final String HISTORY = "history";
    private static final int HISTORY_LIMIT = 200;
    // Both original UTF-8 books used at most 36 bytes per spelling. Reject malformed
    // rows before they reach CursorWindow, including BLOBs and unbounded pasted text.
    private static final String USABLE_WORD = "typeof(word) = 'text'"
            + " AND length(CAST(word AS BLOB)) BETWEEN 1 AND 1024 AND instr(word, char(0)) = 0";

    private final Context context;

    LibraryDatabase(Context context) {
        super(context, "library.sqlite", null, 1, DictionaryAsset.PRESERVE_FILES);
        this.context = context;
    }

    @Override public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE favorites (seq INTEGER PRIMARY KEY, entry_id INTEGER UNIQUE NOT NULL)");
        db.execSQL("CREATE TABLE history (seq INTEGER PRIMARY KEY, entry_id INTEGER UNIQUE NOT NULL)");
        db.execSQL("CREATE TABLE migrations (source TEXT PRIMARY KEY NOT NULL)");
    }

    @Override public void onUpgrade(SQLiteDatabase db, int from, int to) {
        throw new SQLiteException("Unsupported library migration from " + from + " to " + to);
    }

    @Override public void onOpen(SQLiteDatabase db) {
        // A damaged or partial restore can still have the right user_version. Check
        // the personal database on its own before attaching the replaceable book.
        if (!"ok".equals(DatabaseUtils.stringForQuery(db, "PRAGMA quick_check(1)", null))) {
            throw new SQLiteException("Personal library failed its integrity check");
        }
        if (!validList(db, "favorites") || !validList(db, "history") || !validMigrations(db)) {
            throw new SQLiteException("Incomplete personal library schema");
        }
        attachBook(db);
        // Older releases used both a Cyrillic database and a Latin database, sometimes on one device.
        for (String name : LEGACY_FILES) {
            File file = context.getDatabasePath(name);
            if (!file.isFile()) continue;
            importSection(db, file, FAVORITE);
            importSection(db, file, HISTORY);
        }
    }

    // quick_check also passes a rebuilt table with missing constraints. Saved
    // entries must be unique, and recency relies on the integer rowid.
    private static boolean validList(SQLiteDatabase db, String table) {
        boolean sequence = false, entry = false;
        try (Cursor columns = db.rawQuery("PRAGMA table_info(" + table + ")", null)) {
            // table_info returns cid, name, type, notnull, default value, pk.
            while (columns.moveToNext()) {
                if (!"INTEGER".equalsIgnoreCase(columns.getString(2))) return false;
                String name = columns.getString(1);
                if ("seq".equalsIgnoreCase(name)) {
                    sequence = columns.getInt(5) == 1;
                } else if ("entry_id".equalsIgnoreCase(name)) {
                    entry = columns.getInt(3) == 1 && columns.getInt(5) == 0;
                } else return false;
            }
        }
        if (!sequence || !entry) return false;
        boolean uniqueEntry = false;
        try (Cursor indexes = db.rawQuery("PRAGMA index_list(" + table + ")", null)) {
            int partial = indexes.getColumnIndex("partial");
            int origin = indexes.getColumnIndex("origin");
            // Older SQLite versions omit the primary index of a WITHOUT ROWID
            // table from index_list. Referencing rowid also checks an empty list.
            if (origin < 0 && DatabaseUtils.longForQuery(db, "SELECT count(*) FROM " + table
                    + " WHERE seq IS NULL OR seq <> rowid", null) != 0) return false;
            while (indexes.moveToNext()) {
                // A separate primary-key index means seq is not the rowid. This
                // happens with INTEGER PRIMARY KEY DESC and WITHOUT ROWID.
                if (origin >= 0 && "pk".equals(indexes.getString(origin))) return false;
                if (indexes.getInt(2) != 1) continue;
                String name = indexes.getString(1);
                // Early SQLite versions omit "partial". The original inline UNIQUE
                // constraint has an automatically generated index with no SQL text.
                if (partial >= 0 ? indexes.getInt(partial) != 0
                        : DatabaseUtils.longForQuery(db, "SELECT count(*) FROM sqlite_master"
                        + " WHERE type='index' AND name=? AND sql IS NULL", new String[]{name}) == 0) {
                    continue;
                }
                String sql = "PRAGMA index_info(" + DatabaseUtils.sqlEscapeString(name) + ")";
                try (Cursor key = db.rawQuery(sql, null)) {
                    if (key.getCount() != 1 || !key.moveToFirst()) continue;
                    if ("entry_id".equalsIgnoreCase(key.getString(2))) uniqueEntry = true;
                    if (origin < 0 && "seq".equalsIgnoreCase(key.getString(2))) return false;
                }
            }
        }
        return uniqueEntry;
    }

    private static boolean validMigrations(SQLiteDatabase db) {
        try (Cursor columns = db.rawQuery("PRAGMA table_info(migrations)", null)) {
            return columns.getCount() == 1 && columns.moveToFirst()
                    && "source".equalsIgnoreCase(columns.getString(1))
                    && "TEXT".equalsIgnoreCase(columns.getString(2))
                    && columns.getInt(3) == 1 && columns.getInt(5) == 1;
        }
    }

    private void attachBook(SQLiteDatabase db) {
        File book = DictionaryAsset.install(context);
        db.execSQL("ATTACH DATABASE ? AS book", new Object[]{book.getPath()});
    }

    /** A failed personal restore must not prevent reading the separately installed book. */
    SQLiteDatabase openBookOnly() {
        SQLiteDatabase db = SQLiteDatabase.openDatabase(":memory:", null,
                SQLiteDatabase.CREATE_IF_NECESSARY | SQLiteDatabase.NO_LOCALIZED_COLLATORS,
                DictionaryAsset.PRESERVE_FILES);
        try {
            attachBook(db);
            // Shared read queries project a favorite flag. No personal data or writable
            // substitute tables exist here. The UI hides the unavailable flag.
            db.execSQL("CREATE TEMP VIEW favorites AS SELECT 0 AS entry_id WHERE 0");
            db.execSQL("PRAGMA query_only = ON");
            return db;
        } catch (RuntimeException e) {
            db.close();
            throw e;
        }
    }

    private static void importSection(SQLiteDatabase db, File file, String table) {
        String key = file.getName() + "/" + table;
        if (DatabaseUtils.longForQuery(db, "SELECT count(*) FROM migrations WHERE source = ?",
                new String[]{key}) != 0) return;

        List<String> words = new ArrayList<>();
        Map<String, Long> originalIds = new HashMap<>();
        try (SQLiteDatabase legacy = openLegacy(file, SQLiteDatabase.OPEN_READONLY);
             Cursor rows = legacy.rawQuery("SELECT word FROM " + table + " WHERE " + USABLE_WORD
                     + " ORDER BY id, rowid", null)) {
            while (rows.moveToNext()) {
                words.add(rows.getString(0));
            }
            if (!words.isEmpty()) {
                readOriginalIds(legacy, table, "A.sqlite".equals(file.getName()), originalIds);
            }
        } catch (SQLiteException e) {
            // A failed copy in the old app may have left just one table unreadable. Retry next launch.
            Log.w(TAG, "Could not read a legacy list. Leaving it untouched.");
            return;
        }

        db.beginTransaction();
        try {
            for (String word : words) {
                long id = resolve(db, word, originalIds.get(word));
                if (id < 0) continue; // Previous versions also saved arbitrary unsuccessful queries.
                if (FAVORITE.equals(table)) insertFavorite(db, id);
                else insertVisit(db, id);
            }
            trimHistory(db);
            markImported(db, key);
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    /**
     * The old reader walked the source book in row order and displayed the last exact
     * match. Its lists saved only the spelling. Recover the ID from that edition before
     * considering newly restored meanings. Never require a working book to read a list.
     */
    private static void readOriginalIds(SQLiteDatabase legacy, String table, boolean cyrillic,
                                        Map<String, Long> result) {
        String book = cyrillic ? "dictionary" : "izohli";
        String column = cyrillic ? "word" : "latin";
        try {
            if (DatabaseUtils.longForQuery(legacy, "SELECT count(*) FROM sqlite_master"
                    + " WHERE type = 'table' AND name = ?", new String[]{book}) == 0) return;
            String sql = "SELECT " + column + ", max(id) FROM " + book
                    + " WHERE " + column + " IN (SELECT word FROM " + table + " WHERE "
                    + USABLE_WORD + ") GROUP BY " + column;
            try (Cursor matches = legacy.rawQuery(sql, null)) {
                while (matches.moveToNext()) {
                    // The data builder keeps 3.x IDs and offsets Cyrillic-only rows by 32,000.
                    result.put(matches.getString(0), matches.getLong(1) + (cyrillic ? 32000 : 0));
                }
            }
        } catch (SQLiteException e) {
            Log.w(TAG, "Legacy book unavailable. Matching saved spellings instead.");
        }
    }

    private static long resolve(SQLiteDatabase db, String word, Long originalId) {
        String normalized = SearchKey.normalize(word);
        String folded = normalized.replace("'", "");
        if (folded.isEmpty()) return -1;
        // Cyrillic senses also present in 3.x use a shared ID in the original 1–31126 range.
        String sql = "SELECT s.entry_id FROM book.search s WHERE s.folded = ?"
                + " ORDER BY s.entry_id = ? DESC, EXISTS(SELECT 1 FROM book.alias a"
                + " WHERE a.entry_id = s.entry_id AND a.word = ?) DESC, s.normalized = ? DESC,"
                + " s.entry_id <= 31126 DESC, s.canonical DESC, s.entry_id DESC LIMIT 1";
        String preferred = originalId == null ? "-1" : originalId.toString();
        try (Cursor rows = db.rawQuery(sql, new String[]{folded, preferred, word, normalized})) {
            return rows.moveToFirst() ? rows.getLong(0) : -1;
        }
    }

    private static SQLiteDatabase openLegacy(File file, int mode) {
        return SQLiteDatabase.openDatabase(file.getPath(), null,
                mode | SQLiteDatabase.NO_LOCALIZED_COLLATORS, DictionaryAsset.PRESERVE_FILES);
    }

    // Within a transaction the connection stays pinned to this thread. Check
    // both the direct effect and the total to catch a restored trigger that
    // silently skips a write or edits another personal list in the process.
    private static void changeList(SQLiteDatabase db, long expected, String sql, Object... args) {
        long before = DatabaseUtils.longForQuery(db, "SELECT total_changes()", null);
        db.execSQL(sql, args);
        try (Cursor result = db.rawQuery("SELECT changes(), total_changes()", null)) {
            if (!result.moveToFirst() || result.getLong(0) != expected
                    || (int) (result.getLong(1) - before) != expected) {
                throw new SQLiteException("Personal list update failed");
            }
        }
    }

    private static void markImported(SQLiteDatabase db, String key) {
        if (DatabaseUtils.longForQuery(db, "SELECT count(*) FROM migrations WHERE source = ?",
                new String[]{key}) == 0) {
            changeList(db, 1, "INSERT OR ABORT INTO migrations(source) VALUES (?)", key);
        }
    }

    private static boolean contains(SQLiteDatabase db, String table, long id) {
        return DatabaseUtils.longForQuery(db, "SELECT count(*) FROM " + table + " WHERE entry_id = ?",
                new String[]{Long.toString(id)}) != 0;
    }

    private static void insertFavorite(SQLiteDatabase db, long id) {
        // Only a duplicate is a successful no-op. OR IGNORE could conceal
        // unrelated constraints and leave the reader showing an unsaved word.
        if (!contains(db, "favorites", id)) {
            changeList(db, 1, "INSERT OR ABORT INTO favorites(entry_id) VALUES (?)", id);
        }
    }

    static boolean updateEntry(SQLiteDatabase db, Section section, long id, boolean include) {
        String table = listTable(section);
        db.beginTransaction();
        try {
            if (!contains(db, "book.browse", id)) return false;
            if (!include) {
                if (contains(db, table, id)) changeList(db, 1, "DELETE FROM " + table + " WHERE entry_id = ?", id);
            } else if (section == Section.FAVORITES) {
                insertFavorite(db, id);
            } else {
                insertVisit(db, id);
                trimHistory(db);
            }
            db.setTransactionSuccessful();
            return true;
        } finally {
            db.endTransaction();
        }
    }

    private static void insertVisit(SQLiteDatabase db, long id) {
        // REPLACE can silently delete an unrelated row if a restored database has
        // another unique index. SQLite excludes such deletes from both change counts.
        // Only move the requested word, rolling back the removal on any conflict.
        if (contains(db, "history", id)) {
            changeList(db, 1, "DELETE FROM history WHERE entry_id = ?", id);
        }
        changeList(db, 1, "INSERT OR ABORT INTO history(entry_id) VALUES (?)", id);
        if (DatabaseUtils.longForQuery(db, "SELECT entry_id FROM history ORDER BY seq DESC LIMIT 1",
                null) != id) throw new SQLiteException("Visit was not recorded");
    }

    private static void trimHistory(SQLiteDatabase db) {
        long excess = DatabaseUtils.queryNumEntries(db, "history") - HISTORY_LIMIT;
        if (excess > 0) {
            changeList(db, excess, "DELETE FROM history WHERE seq IN"
                    + " (SELECT seq FROM history ORDER BY seq DESC LIMIT -1 OFFSET " + HISTORY_LIMIT + ")");
        }
    }

    private static String listTable(Section section) {
        if (section == Section.HISTORY) return "history";
        if (section == Section.FAVORITES) return "favorites";
        throw new IllegalArgumentException("Only personal lists can be changed");
    }

    void clear(Section section) {
        String current = listTable(section);
        String table = section == Section.HISTORY ? HISTORY : FAVORITE;
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            long count = DatabaseUtils.queryNumEntries(db, current);
            if (count > 0) changeList(db, count, "DELETE FROM " + current);
            for (String name : LEGACY_FILES) markImported(db, name + "/" + table);
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
        // Explicit clear also applies to the old list. Never delete the other table or its file.
        for (String name : LEGACY_FILES) {
            File file = context.getDatabasePath(name);
            if (!file.isFile()) continue;
            try (SQLiteDatabase legacy = openLegacy(file, SQLiteDatabase.OPEN_READWRITE)) {
                // A partially restored legacy schema can include triggers. Apply
                // the same checks here so a history clear cannot remove bookmarks.
                legacy.beginTransaction();
                try {
                    long count = DatabaseUtils.queryNumEntries(legacy, table);
                    if (count > 0) changeList(legacy, count, "DELETE FROM " + table);
                    legacy.setTransactionSuccessful();
                } finally {
                    legacy.endTransaction();
                }
            } catch (SQLiteException e) {
                Log.w(TAG, "Could not clear an unreadable legacy list. Re-import is disabled.");
            }
        }
    }
}
