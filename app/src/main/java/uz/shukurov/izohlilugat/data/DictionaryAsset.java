package uz.shukurov.izohlilugat.data;

import android.content.Context;
import android.content.pm.PackageManager;
import android.database.DatabaseErrorHandler;
import android.database.DatabaseUtils;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteException;
import android.system.ErrnoException;
import android.system.OsConstants;
import android.util.Log;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** Installs the replaceable book separately from the user's library. */
final class DictionaryAsset {
    private static final String TAG = "DictionaryAsset";
    private static final String ASSET = "dictionary.sqlite";
    private static final int SCHEMA = 1;

    // Android's default handler may delete both a corrupt database and its attachments.
    static final DatabaseErrorHandler PRESERVE_FILES =
            db -> Log.e(TAG, "Database corruption detected. Keeping the original files.");

    private DictionaryAsset() {}

    @SuppressWarnings("deprecation")
    static synchronized File install(Context context) {
        try {
            long installed = context.getPackageManager()
                    .getPackageInfo(context.getPackageName(), 0).lastUpdateTime;
            File directory = new File(context.getNoBackupFilesDir(), "dictionary");
            if (!directory.isDirectory() && !directory.mkdirs()) {
                throw new IOException("Could not create the dictionary directory");
            }
            File book = new File(directory, "book-" + installed + ".sqlite");
            long expected = assetChecksum(context);
            removeCacheJournals(book);
            File[] previous = directory.listFiles(file -> !book.equals(file) && file.isFile()
                    && file.getName().matches("book-[0-9]+\\.sqlite"));
            boolean ready = matches(book, expected);
            if (!ready && previous != null) {
                // Updating only the app changes lastUpdateTime too. Reuse an identical
                // verified book without requiring free space for a second full copy.
                for (File old : previous) {
                    if (!matches(old, expected)) continue;
                    removeCacheJournals(old);
                    if (valid(old) && old.renameTo(book)) {
                        ready = true;
                        break;
                    }
                }
            }
            File staged = new File(directory, "installing.tmp");
            try {
                if (!ready) {
                    removeCacheJournals(staged);
                    // The process might have stopped between sync and rename.
                    if (!matches(staged, expected)) {
                        try {
                            copyBook(context, staged, expected);
                        } catch (IOException failure) {
                            // An update may fit only after freeing the old cached edition.
                            // Retry once, exclusively for an actual out-of-space write.
                            if (!reclaimSpace(failure, book, previous)) throw failure;
                            copyBook(context, staged, expected);
                        }
                    }
                    if (!valid(staged) || !staged.renameTo(book)) {
                        throw new IOException("Dictionary installation failed");
                    }
                }
            } finally {
                // Do not leave a partial dictionary occupying the user's remaining
                // storage after a failed write or an interrupted earlier install.
                if (staged.isFile() && !staged.delete()) {
                    Log.w(TAG, "Could not discard the unfinished dictionary copy");
                }
            }
            if (previous != null) {
                for (File file : previous) SQLiteDatabase.deleteDatabase(file);
            }
            return book;
        } catch (IOException | PackageManager.NameNotFoundException e) {
            throw new IllegalStateException("Could not install the offline dictionary", e);
        }
    }

    // Called only after the current cache has failed verification. Neither this
    // cache nor previous editions contain personal lists or legacy databases.
    static boolean reclaimSpace(IOException failure, File book, File[] previous) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof ErrnoException && ((ErrnoException) cause).errno == OsConstants.ENOSPC) {
                boolean freed = book.isFile() && SQLiteDatabase.deleteDatabase(book);
                if (previous != null) {
                    for (File old : previous) freed |= SQLiteDatabase.deleteDatabase(old);
                }
                return freed;
            }
        }
        return false;
    }

    private static void copyBook(Context context, File staged, long expected) throws IOException {
        try (InputStream in = context.getAssets().open(ASSET);
             FileOutputStream out = new FileOutputStream(staged)) {
            byte[] buffer = new byte[64 * 1024];
            int size;
            while ((size = in.read(buffer)) != -1) out.write(buffer, 0, size);
            out.getFD().sync();
        }
        if (!matches(staged, expected)) throw new IOException("Incomplete dictionary copy");
    }

    // SQLite can replay a stale WAL or rollback journal over a byte-perfect copy.
    // Only the replaceable book has no valid writes. Never clean personal databases.
    private static void removeCacheJournals(File book) throws IOException {
        for (String suffix : new String[]{"-wal", "-shm", "-journal"}) {
            File sidecar = new File(book.getPath() + suffix);
            if (sidecar.exists() && !sidecar.delete()) {
                throw new IOException("Could not reset the cached dictionary journal");
            }
        }
    }

    // SQLite's quick_check accepts a well-formed database missing individual words
    // or search rows. Compare the cached bytes with the asset's APK checksum on
    // each cold open instead. Check the schema before installing a new or reused copy.
    private static long assetChecksum(Context context) throws IOException {
        try (ZipFile apk = new ZipFile(context.getPackageCodePath())) {
            ZipEntry entry = apk.getEntry("assets/" + ASSET);
            if (entry != null && entry.getCrc() != -1) return entry.getCrc();
        } catch (IOException ignored) {
            // AssetManager can still provide the book when the base ZIP is unavailable.
        }
        try (InputStream in = context.getAssets().open(ASSET)) {
            return checksum(in);
        }
    }

    private static boolean matches(File file, long expected) {
        if (!file.isFile() || file.length() == 0) return false;
        try (FileInputStream in = new FileInputStream(file)) {
            return checksum(in) == expected;
        } catch (IOException e) {
            return false;
        }
    }

    private static long checksum(InputStream in) throws IOException {
        CRC32 crc = new CRC32();
        byte[] buffer = new byte[64 * 1024];
        int size;
        while ((size = in.read(buffer)) > 0) crc.update(buffer, 0, size);
        return crc.getValue();
    }

    private static boolean valid(File file) {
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
