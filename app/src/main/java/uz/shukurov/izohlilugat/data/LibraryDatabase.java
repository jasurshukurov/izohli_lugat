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
        File book = DictionaryAsset.install(context);
        db.execSQL("ATTACH DATABASE ? AS book", new Object[]{book.getPath()});
        // Older releases used both a Cyrillic database and a Latin database, sometimes on one device.
        for (String name : LEGACY_FILES) {
            File file = context.getDatabasePath(name);
            if (!file.isFile()) continue;
            importSection(db, file, FAVORITE);
            importSection(db, file, HISTORY);
        }
    }

    private static void importSection(SQLiteDatabase db, File file, String table) {
        String key = file.getName() + "/" + table;
        if (DatabaseUtils.longForQuery(db, "SELECT count(*) FROM migrations WHERE source = ?",
                new String[]{key}) != 0) return;

        List<String> words = new ArrayList<>();
        Map<String, Long> originalIds = new HashMap<>();
        try (SQLiteDatabase legacy = openLegacy(file, SQLiteDatabase.OPEN_READONLY);
             Cursor rows = legacy.rawQuery("SELECT word FROM " + table + " ORDER BY id, rowid", null)) {
            while (rows.moveToNext()) {
                if (!rows.isNull(0)) words.add(rows.getString(0));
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
                if (FAVORITE.equals(table)) setFavorite(db, id, true);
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
                    + " WHERE " + column + " IN (SELECT word FROM " + table + ") GROUP BY " + column;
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

    private static void markImported(SQLiteDatabase db, String key) {
        db.execSQL("INSERT OR IGNORE INTO migrations(source) VALUES (?)", new Object[]{key});
    }

    static void setFavorite(SQLiteDatabase db, long id, boolean favorite) {
        if (favorite) {
            db.execSQL("INSERT OR IGNORE INTO favorites(entry_id)"
                    + " SELECT entry_id FROM book.browse WHERE entry_id = ?", new Object[]{id});
        } else {
            db.execSQL("DELETE FROM favorites WHERE entry_id = ?", new Object[]{id});
        }
    }

    static void recordVisit(SQLiteDatabase db, long id) {
        db.beginTransaction();
        try {
            insertVisit(db, id);
            trimHistory(db);
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    private static void insertVisit(SQLiteDatabase db, long id) {
        db.execSQL("INSERT OR REPLACE INTO history(entry_id)"
                + " SELECT entry_id FROM book.browse WHERE entry_id = ?", new Object[]{id});
    }

    private static void trimHistory(SQLiteDatabase db) {
        db.execSQL("DELETE FROM history WHERE seq IN"
                + " (SELECT seq FROM history ORDER BY seq DESC LIMIT -1 OFFSET " + HISTORY_LIMIT + ")");
    }

    void clear(Section section) {
        if (section != Section.HISTORY && section != Section.FAVORITES) {
            throw new IllegalArgumentException("Only personal lists can be cleared");
        }
        String table = section == Section.HISTORY ? HISTORY : FAVORITE;
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            db.delete(section == Section.HISTORY ? "history" : "favorites", null, null);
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
                legacy.delete(table, null, null);
            } catch (SQLiteException e) {
                Log.w(TAG, "Could not clear an unreadable legacy list. Re-import is disabled.");
            }
        }
    }
}
