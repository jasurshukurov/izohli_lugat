package uz.shukurov.izohlilugat.data;

import android.content.Context;
import android.content.pm.PackageManager;
import android.database.DatabaseErrorHandler;
import android.database.DatabaseUtils;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteException;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;

/** Installs the replaceable book separately from the user's library. */
final class DictionaryAsset {
    private static final String TAG = "DictionaryAsset";
    private static final int SCHEMA = 1;

    // Android's default handler may delete both a corrupt database and its attachments.
    static final DatabaseErrorHandler PRESERVE_FILES =
            db -> Log.e(TAG, "Database corruption detected. Keeping the original files.");

    private DictionaryAsset() {}

    @SuppressWarnings("deprecation")
    static File install(Context context) {
        try {
            long installed = context.getPackageManager()
                    .getPackageInfo(context.getPackageName(), 0).lastUpdateTime;
            File directory = new File(context.getNoBackupFilesDir(), "dictionary");
            if (!directory.isDirectory() && !directory.mkdirs()) {
                throw new IOException("Could not create the dictionary directory");
            }
            File book = new File(directory, "book-" + installed + ".sqlite");
            if (!valid(book)) {
                // Never expose an incomplete copy, even if the OS kills us during installation.
                File staged = new File(directory, "installing.tmp");
                try (InputStream in = context.getAssets().open("dictionary.sqlite");
                     FileOutputStream out = new FileOutputStream(staged)) {
                    byte[] buffer = new byte[64 * 1024];
                    int size;
                    while ((size = in.read(buffer)) != -1) out.write(buffer, 0, size);
                    out.getFD().sync();
                }
                if (!valid(staged) || !staged.renameTo(book)) {
                    throw new IOException("Dictionary installation failed");
                }
            }
            File[] previous = directory.listFiles();
            if (previous != null) {
                for (File file : previous) {
                    if (!book.equals(file) && file.getName().startsWith("book-")
                            && file.getName().endsWith(".sqlite")) {
                        SQLiteDatabase.deleteDatabase(file);
                    }
                }
            }
            return book;
        } catch (IOException | PackageManager.NameNotFoundException e) {
            throw new IllegalStateException("Could not install the offline dictionary", e);
        }
    }

    private static boolean valid(File file) {
        if (!file.isFile() || file.length() == 0) return false;
        try (SQLiteDatabase db = SQLiteDatabase.openDatabase(file.getPath(), null,
                SQLiteDatabase.OPEN_READONLY | SQLiteDatabase.NO_LOCALIZED_COLLATORS,
                PRESERVE_FILES)) {
            return db.getVersion() == SCHEMA
                    && "ok".equals(DatabaseUtils.stringForQuery(db, "PRAGMA quick_check(1)", null))
                    && DatabaseUtils.longForQuery(db, "SELECT EXISTS(SELECT 1 FROM search)"
                    + " AND (SELECT count(*) FROM browse) = (SELECT count(*) FROM izohli)", null) == 1;
        } catch (SQLiteException e) {
            Log.w(TAG, "Cached dictionary could not be read. Reinstalling.");
            return false;
        }
    }
}
