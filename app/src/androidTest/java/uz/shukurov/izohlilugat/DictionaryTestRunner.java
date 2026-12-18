package uz.shukurov.izohlilugat;

import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.DatabaseErrorHandler;
import android.database.sqlite.SQLiteDatabase;

import androidx.test.runner.AndroidJUnitRunner;

import java.io.File;

/** The activity tests must never operate on a developer's real bookmarks or old lists. */
public final class DictionaryTestRunner extends AndroidJUnitRunner {
    @Override public Application newApplication(ClassLoader loader, String name, Context context)
            throws ClassNotFoundException, IllegalAccessException, InstantiationException {
        return super.newApplication(loader, TestApplication.class.getName(), context);
    }

    public static final class TestApplication extends Application {
        @Override public SharedPreferences getSharedPreferences(String name, int mode) {
            return super.getSharedPreferences("MyPref".equals(name) ? "ui-test-MyPref" : name, mode);
        }

        @Override public File getDatabasePath(String name) {
            return super.getDatabasePath("ui-test-" + name);
        }

        @Override public SQLiteDatabase openOrCreateDatabase(String name, int mode,
                SQLiteDatabase.CursorFactory factory, DatabaseErrorHandler handler) {
            return super.openOrCreateDatabase("ui-test-" + name, mode, factory, handler);
        }

        @Override public SQLiteDatabase openOrCreateDatabase(String name, int mode,
                SQLiteDatabase.CursorFactory factory) {
            return super.openOrCreateDatabase("ui-test-" + name, mode, factory);
        }
    }
}
