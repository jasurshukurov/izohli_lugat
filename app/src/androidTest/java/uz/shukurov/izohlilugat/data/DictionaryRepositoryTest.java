package uz.shukurov.izohlilugat.data;

import android.content.Context;
import android.content.ContextWrapper;
import android.database.DatabaseErrorHandler;
import android.database.DatabaseUtils;
import android.database.sqlite.SQLiteDatabase;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static uz.shukurov.izohlilugat.data.Section.DICTIONARY;
import static uz.shukurov.izohlilugat.data.Section.FAVORITES;
import static uz.shukurov.izohlilugat.data.Section.HISTORY;

/** Exercises the shipped book and Android SQLite. No test opens the device owner's library. */
@RunWith(AndroidJUnit4.class)
public class DictionaryRepositoryTest {
    private File root;
    private Context isolated;
    private DictionaryRepository repo;

    @Before public void create() throws IOException {
        Context app = InstrumentationRegistry.getInstrumentation().getTargetContext();
        root = File.createTempFile("repository-", ".test", app.getCacheDir());
        assertTrue(root.delete() && root.mkdir());
        isolated = new ContextWrapper(app) {
            @Override public File getDatabasePath(String name) {
                return new File(root, name);
            }

            @Override public File getNoBackupFilesDir() {
                return root;
            }

            @Override public SQLiteDatabase openOrCreateDatabase(String name, int mode,
                    SQLiteDatabase.CursorFactory factory, DatabaseErrorHandler handler) {
                return SQLiteDatabase.openOrCreateDatabase(getDatabasePath(name).getPath(),
                        factory, handler);
            }
        };
        repo = new DictionaryRepository(isolated);
    }

    @After public void clean() {
        if (repo != null) repo.close();
        if (root != null) delete(root);
    }

    private void delete(File file) {
        File[] children = file.listFiles();
        if (children != null) for (File child : children) delete(child);
        assertTrue(file.delete());
    }

    private void reopen() {
        repo.close();
        repo = new DictionaryRepository(isolated);
    }

    private Entry first(Section section, String query) {
        List<Entry> list = repo.list(section, query, 1, 0);
        assertEquals(section + " / " + query, 1, list.size());
        return list.get(0);
    }

    @Test public void searchIsLiteralRankedAndScriptIndependent() {
        assertTrue(repo.count(DICTIONARY, "") >= 30000);
        Entry book = first(DICTIONARY, "  КИТОБ ");
        assertEquals("kitob", book.word);
        assertTrue(book.definition.isEmpty());
        assertFalse(book.snippet.isEmpty());
        assertFalse(book.snippet.contains("\n"));
        assertTrue(book.snippet.length() <= 140);
        assertEquals(book.id, first(DICTIONARY, "KiToB").id);
        assertFalse(repo.getEntry(book.id).definition.isEmpty());
        assertEquals("ot", SearchKey.normalize(first(DICTIONARY, "OT").word));
        assertEquals("o't", SearchKey.normalize(first(DICTIONARY, "ЎТ").word));
        for (String query : new String[]{"ozbek", "O‘ZBEK", "Oʻzbek", "ўзбек", "o`zbek", "Özbek"}) {
            assertEquals("o'zbek", SearchKey.normalize(first(DICTIONARY, query).word));
        }
        assertTrue(first(DICTIONARY, "itobxo").word.contains("itobxo"));
        assertEquals("kitob", repo.suggestions("ktiob", 3).get(0).word);
        assertEquals("sog‘lik", first(DICTIONARY, "соғлиқ").word);
        assertEquals("bilmoq", first(DICTIONARY, "bilgan").word);
        assertEquals("shovqin", first(DICTIONARY, "shovqin").word);
        assertEquals("shovqin-suron", first(DICTIONARY, "шовқин-сурон").word);
        assertTrue(repo.suggestions("ki", 3).isEmpty());
        assertTrue(repo.suggestions("zzzzzzzq", 3).isEmpty());
        for (String literal : new String[]{"%", "_", "'", "' OR 1=1 --", "no such word 8834"}) {
            assertEquals(0, repo.count(DICTIONARY, literal));
            assertTrue(repo.list(DICTIONARY, literal, 30, 0).isEmpty());
        }
        assertEquals(0, repo.count(HISTORY, ""));
        assertNull(repo.getEntry(-1));
        assertFalse(repo.randomEntry().definition.isEmpty());
    }

    @Test public void completeAliasMatchesKeepTheirRankWhenSavingAndFilteringLists() {
        List<Entry> mixed = repo.list(DICTIONARY, "ogirlik", 2, 0);
        assertEquals(2, mixed.size());
        assertEquals("og‘irlik", mixed.get(0).word);
        assertEquals("o‘g‘irliq", mixed.get(1).word);
        for (Entry entry : mixed) {
            assertEquals(Entry.Match.FOLDED, entry.match);
            assertEquals(Entry.Match.FOLDED, entry.withFavorite(true).match);
            repo.setFavorite(entry.id, true);
            repo.recordVisit(entry.id);
        }
        for (Section section : new Section[] {DICTIONARY, FAVORITES, HISTORY}) {
            for (String query : new String[] {"og‘irlik", "o‘g‘irlik"}) {
                List<Entry> results = repo.list(section, query, 2, 0);
                assertEquals(2, results.size());
                assertEquals(Entry.Match.EXACT, results.get(0).match);
                assertEquals(Entry.Match.FOLDED, results.get(1).match);
                assertEquals(mixed.get(query.equals("og‘irlik") ? 0 : 1).id, results.get(0).id);
                assertTrue(results.get(0).definition.isEmpty());
            }
        }
        assertEquals(Entry.Match.EXACT, first(DICTIONARY, "соғлиқ").match);
        assertEquals(Entry.Match.FOLDED, first(DICTIONARY, "lugat").match);
        for (String partial : new String[] {"kitobdo", "itobdo"}) {
            assertEquals(Entry.Match.NONE, first(DICTIONARY, partial).match);
        }
    }

    @Test public void inflectedWordsOfferRealHeadwordsOnlyAndDoNotCreateVisits() {
        for (String[] row : new String[][]{
                {"kitoblarimdan", "kitob"}, {"КИТОБЛАРИМНИ", "kitob"}, {"kitoblaringizning", "kitob"},
                {"daraxtga", "daraxt"}, {"qishlog‘ingiz", "qishloq"}, {"yuragim", "yurak"},
                {"o‘g‘lim", "o‘g‘il"}, {"uylarda", "uy"}, {"lug‘atimdagi", "lug‘at"},
                {"o‘qiyapman", "o‘qimoq"}, {"ishlayapman", "ishlamoq"}, {"o‘qidim", "o‘qimoq"},
                {"yozgan", "yozmoq"}, {"otlarga", "ot"}, {"chiqqan", "chiqmoq"},
                {"chiqqanlar", "chiqmoq"}, {"эккан", "ekmoq"}, {"haqiqatdan", "haqiqat"}}) {
            assertEquals(row[0], 0, repo.count(DICTIONARY, row[0]));
            List<Entry> suggested = repo.suggestions(row[0], 3);
            assertFalse(row[0], suggested.isEmpty());
            assertEquals(row[0], row[1], suggested.get(0).word);
        }
        List<Entry> passive = repo.suggestions("tikilgan", 3);
        assertEquals(2, passive.size());
        assertEquals("tikilmoq", passive.get(0).word);
        assertEquals("tikmoq", passive.get(1).word);
        assertEquals(1, repo.suggestions("tikilgan", 1).size());
        assertEquals(0, repo.count(HISTORY, ""));
    }

    @Test public void letterJumpsAndPaginationHaveStablePositions() {
        String letters = "A B D E F G H I J K L M N O P Q R S T U V X Y Z O‘ G‘ Sh Ch";
        int previous = -1;
        for (String letter : letters.split(" ")) {
            int index = repo.firstOffset(letter);
            assertTrue(letter, index > previous);
            Entry head = repo.list(DICTIONARY, "", 1, index).get(0);
            assertTrue(letter + " / " + head.word,
                    SearchKey.normalize(head.word).startsWith(SearchKey.normalize(letter)));
            previous = index;
        }
        assertEquals(-1, repo.firstOffset("zzzzzzzq"));
        int total = repo.count(DICTIONARY, "kit");
        Set<Long> ids = new HashSet<>();
        for (int offset = 0; offset < total; offset += 7) {
            for (Entry entry : repo.list(DICTIONARY, "kit", 7, offset)) {
                assertTrue(ids.add(entry.id));
            }
        }
        assertEquals(total, ids.size());
        assertTrue(repo.list(DICTIONARY, "kit", 7, total).isEmpty());
        assertTrue(repo.list(DICTIONARY, "", 0, 0).isEmpty());
    }

    @Test public void homonymsHaveSeparateDefinitionsAndBookmarks() {
        List<Entry> homonyms = repo.list(DICTIONARY, "ota", 2, 0);
        if (!homonyms.get(0).word.equals(homonyms.get(1).word)) {
            homonyms = repo.list(DICTIONARY, "yod", 2, 0);
        }
        Entry a = homonyms.get(0);
        Entry b = homonyms.get(1);
        assertEquals(a.word, b.word);
        assertTrue(a.homonym && b.homonym);
        assertFalse(first(DICTIONARY, "kitob").homonym);
        assertNotEquals(a.id, b.id);
        assertNotEquals(repo.getEntry(a.id).definition, repo.getEntry(b.id).definition);
        repo.setFavorite(b.id, true);
        assertTrue(first(FAVORITES, b.word).homonym);
        assertTrue(repo.getEntry(b.id).withFavorite(false).homonym);
        assertTrue(repo.getEntry(b.id).favorite);
        assertFalse(repo.getEntry(a.id).favorite);
        assertEquals(b.id, first(FAVORITES, a.word).id);
    }

    @Test public void favoritesPersistWithoutEvictionAndHistoryPromotesRecentWords() {
        List<Entry> entries = repo.list(DICTIONARY, "", 207, 0);
        for (Entry word : entries) repo.recordVisit(word.id);
        for (int i = 0; i < 25; i++) repo.setFavorite(entries.get(i).id, true);
        repo.setFavorite(entries.get(24).id, true);
        repo.setFavorite(-1, true);
        repo.recordVisit(-1);
        assertEquals(25, repo.count(FAVORITES, ""));
        assertEquals(200, repo.count(HISTORY, ""));
        assertEquals(entries.get(206).id, first(HISTORY, "").id);
        repo.recordVisit(entries.get(23).id);
        assertEquals(entries.get(23).id, first(HISTORY, "").id);
        assertEquals(200, repo.count(HISTORY, ""));
        repo.removeHistory(entries.get(23).id);
        assertEquals(199, repo.count(HISTORY, ""));
        assertEquals(entries.get(206).id, first(HISTORY, "").id);
        reopen();
        assertEquals(25, repo.count(FAVORITES, ""));
        assertTrue(repo.getEntry(entries.get(0).id).favorite);
        repo.setFavorite(entries.get(0).id, false);
        assertEquals(24, repo.count(FAVORITES, ""));
        repo.clear(HISTORY);
        assertEquals(0, repo.count(HISTORY, ""));
        assertEquals(24, repo.count(FAVORITES, ""));
        try {
            repo.clear(DICTIONARY);
            fail("The book must not be cleared");
        } catch (IllegalArgumentException expected) {
            assertNotNull(repo.getEntry(entries.get(0).id));
        }
    }

    @Test public void migratesBothLegacyReleasesOnlyOnceAndClearsOnlyRequestedTable() {
        try (SQLiteDatabase old = openLegacy("A.sqlite")) {
            seed(old, "favourite", "АБАД", "ЎЗБЕК");
            seed(old, "history", "КИТОБ ", "АБАД");
        }
        try (SQLiteDatabase old = openLegacy("dictionary.sqlite")) {
            seed(old, "favourite", "o'zbek", "kitob", "unknown query %%", null);
            seed(old, "history", "kitob", "olma", "KITOB");
        }
        assertEquals(3, repo.count(FAVORITES, ""));
        assertEquals(3, repo.count(HISTORY, ""));
        assertEquals("kitob", first(HISTORY, "").word);
        Entry uzbek = first(FAVORITES, "ўзбек");
        assertTrue(uzbek.favorite);
        repo.setFavorite(uzbek.id, false);
        reopen();
        assertEquals(2, repo.count(FAVORITES, ""));
        assertFalse(repo.getEntry(uzbek.id).favorite);
        repo.clear(HISTORY);
        for (String name : new String[]{"A.sqlite", "dictionary.sqlite"}) {
            try (SQLiteDatabase old = openLegacy(name)) {
                assertEquals(0, DatabaseUtils.queryNumEntries(old, "history"));
                assertTrue(DatabaseUtils.queryNumEntries(old, "favourite") > 0);
            }
        }
        repo.clear(FAVORITES);
        reopen();
        assertEquals(0, repo.count(FAVORITES, ""));
        assertEquals(0, repo.count(HISTORY, ""));
    }

    @Test public void upgradesPreserveTheMeaningDisplayedByEachSourceBook() {
        try (SQLiteDatabase old = openLegacy("dictionary.sqlite")) {
            old.execSQL("CREATE TABLE izohli (id INTEGER PRIMARY KEY, latin TEXT)");
            old.execSQL("INSERT INTO izohli VALUES (205,'agentlik'), (3674,'bo''ka'),"
                    + " (3675,'buka'), (6724,'el'), (29885,'el'), (22741,'shovqin')");
            seed(old, "favourite", "agentlik", "bo'ka", "buka", "el", "shovqin");
            seed(old, "history", "agentlik");
        }
        try (SQLiteDatabase old = openLegacy("A.sqlite")) {
            old.execSQL("CREATE TABLE dictionary (id INTEGER PRIMARY KEY, word TEXT)");
            old.execSQL("INSERT INTO dictionary VALUES (142,'АВТО'), (143,'АВТО'),"
                    + " (210,'АГЕНТЛИК'), (211,'АГЕНТЛИК'), (3537,'БОР')");
            seed(old, "favourite", "АВТО", "БОР", "АГЕНТЛИК");
            seed(old, "history", "АВТО", "АГЕНТЛИК");
        }
        assertEquals(7, repo.count(FAVORITES, ""));
        for (long id : new long[]{205, 3674, 3675, 29885, 138, 35537, 22741}) {
            assertTrue("old entry " + id, repo.getEntry(id).favorite);
        }
        assertEquals("shovqin-suron", repo.getEntry(22741).word);
        assertFalse(first(DICTIONARY, "shovqin").favorite);
        assertFalse(repo.getEntry(32210).favorite);
        assertFalse(repo.getEntry(32142).favorite);
        assertEquals(2, repo.count(HISTORY, ""));
        assertEquals(205, first(HISTORY, "").id);
        reopen();
        assertEquals(7, repo.count(FAVORITES, ""));
    }

    @Test public void unreadableLegacyListDoesNotEraseValidDataAndCanBeRetried() throws IOException {
        File broken = isolated.getDatabasePath("A.sqlite");
        try (FileOutputStream out = new FileOutputStream(broken)) {
            out.write(new byte[351]);
        }
        try (SQLiteDatabase old = openLegacy("dictionary.sqlite")) {
            seed(old, "history", "kitob");
        }
        Entry book = first(HISTORY, "");
        assertEquals("kitob", book.word);
        assertEquals(351L, broken.length());
        repo.removeHistory(book.id);
        repo.close();
        try (SQLiteDatabase old = openLegacy("dictionary.sqlite")) {
            seed(old, "favourite", "kitob");
        }
        reopen();
        assertEquals(0, repo.count(HISTORY, ""));
        assertEquals(book.id, first(FAVORITES, "").id);
        assertEquals(351L, broken.length());
    }

    @Test public void interruptedCopyAndDamagedCacheAreReplacedWithoutLosingFavorites() throws IOException {
        Entry book = first(DICTIONARY, "kitob");
        repo.setFavorite(book.id, true);
        repo.close();
        File cache = DictionaryAsset.install(isolated);
        long expected = cache.length();
        try (RandomAccessFile damaged = new RandomAccessFile(cache, "rw")) {
            damaged.setLength(256);
        }
        try (FileOutputStream out = new FileOutputStream(new File(cache.getParentFile(), "installing.tmp"))) {
            out.write(1);
        }
        reopen();
        assertEquals(book.id, first(FAVORITES, "").id);
        assertEquals(expected, cache.length());
        repo.close();
        File previous = new File(cache.getParentFile(), "book-previous.sqlite");
        assertTrue(cache.renameTo(previous));
        reopen();
        assertEquals(book.id, first(FAVORITES, "").id);
        assertFalse(previous.exists());
        assertEquals(expected, cache.length());
    }

    private SQLiteDatabase openLegacy(String name) {
        return SQLiteDatabase.openOrCreateDatabase(isolated.getDatabasePath(name), null);
    }

    private void seed(SQLiteDatabase db, String table, String... words) {
        db.execSQL("CREATE TABLE " + table + "(id INTEGER, word TEXT)");
        for (int i = 0; i < words.length; i++) {
            db.execSQL("INSERT INTO " + table + " VALUES (?, ?)", new Object[]{i + 1, words[i]});
        }
    }
}
