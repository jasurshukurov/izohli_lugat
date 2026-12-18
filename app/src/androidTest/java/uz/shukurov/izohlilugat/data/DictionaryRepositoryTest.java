package uz.shukurov.izohlilugat.data;

import android.content.Context;
import android.content.ContextWrapper;
import android.database.DatabaseErrorHandler;
import android.database.DatabaseUtils;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteException;
import android.system.ErrnoException;
import android.system.OsConstants;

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
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.Assert.assertArrayEquals;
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
    private boolean blockLibrary;
    private int libraryOpens;

    @Before public void create() throws IOException {
        Context app = InstrumentationRegistry.getInstrumentation().getTargetContext();
        root = File.createTempFile("repository-", ".test", app.getCacheDir());
        assertTrue(root.delete() && root.mkdir());
        isolated = new ContextWrapper(app) {
            @Override public File getDatabasePath(String name) {
                if ("library.sqlite".equals(name)) {
                    libraryOpens++;
                    if (blockLibrary) throw new SQLiteException("Test storage unavailable");
                }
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

    @Test public void pastedPunctuationAndInflectedAliasesKeepTheCorrectMeaning() {
        for (String word : new String[]{"sog‘liqni", "соғлиғим", "соғлиқни", "sogliqni"}) {
            List<Entry> suggestions = repo.suggestions(word, 8);
            assertFalse(word, suggestions.isEmpty());
            assertEquals(word, 24171L, suggestions.get(0).id);
        }
        for (String word : new String[]{"«китоб»", "kitob,", "кито́б"}) {
            assertEquals(word, 12368L, first(DICTIONARY, word).id);
        }
        assertEquals(29937L, first(DICTIONARY, "‘ер’").id);
        assertEquals(16854L, first(DICTIONARY, "'o‘qish'").id);
        assertEquals(30173L, first(DICTIONARY, "«yog‘»").id);
        assertEquals(19965L, first(DICTIONARY, "‘qat’’").id);
        assertEquals(138L, first(DICTIONARY, "«avto-»").id);
    }

    @Test public void presentTenseSuggestionsRespectHomonymsAndNouns() {
        for (String verb : new String[]{"o‘qiyman", "ўқийман"}) {
            assertEquals(verb, 40353L, repo.suggestions(verb, 8).get(0).id);
        }
        assertEquals(28274L, repo.suggestions("учрайди", 8).get(0).id);
        assertEquals(2862L, repo.suggestions("boraman", 8).get(0).id);
        assertEquals(2862L, repo.suggestions("боради", 8).get(0).id);
        assertEquals(10721L, repo.suggestions("ишлайман", 8).get(0).id);
        assertEquals(50026L, repo.suggestions("ёзаман", 8).get(0).id);
        assertEquals(50001L, repo.suggestions("otamiz", 8).get(0).id);
        List<Entry> past = repo.suggestions("qaradi", 8);
        assertEquals(19798L, past.get(0).id);
        for (Entry word : past) assertNotEquals(19839L, word.id);
    }

    private void assertVerbResults(String[] queries, long... ids) {
        for (String query : queries) {
            List<Entry> all = repo.list(DICTIONARY, query, 16, 0);
            assertEquals(query, ids.length, repo.count(DICTIONARY, query));
            assertEquals(query, ids.length, all.size());
            assertEquals(query, Entry.Match.NONE, all.get(0).match);
            for (int i = 0; i < ids.length; i++) {
                assertEquals(query, ids[i], all.get(i).id);
                assertEquals(query, ids[i], repo.list(DICTIONARY, query, 1, i).get(0).id);
            }
            assertTrue(query, repo.list(DICTIONARY, query, 1, ids.length).isEmpty());
        }
    }

    @Test public void presentVerbsPrecedeAccidentalInfixAndFoldedMatches() {
        assertVerbResults(new String[]{"aytaman", "айтаман"}, 484, 19598);
        assertVerbResults(new String[]{"aytasan", "айтасан"}, 484, 19606);
        assertVerbResults(new String[]{"bo'lasiz", "bo‘lasiz", "бўласиз"}, 36335, 3721, 2764, 2765);
        assertVerbResults(new String[]{"olasiz", "оласиз"}, 17345, 2764, 2765);
        assertVerbResults(new String[]{"o'lasiz", "o‘lasiz", "ўласиз"}, 50269, 16582, 2764, 2765);
        assertVerbResults(new String[]{"o'tadi", "o‘tadi", "ўтади"}, 16797, 40334, 15672);

        for (String query : new String[]{"qaytaman", "қайтаман", "qaytasan", "қайтасан", "bolasiz"}) {
            List<Entry> exact = repo.list(DICTIONARY, query, 2, 0);
            assertEquals(query, Entry.Match.EXACT, exact.get(0).match);
            assertEquals(query, SearchKey.lookup(query), exact.get(0).word);
            if (exact.size() > 1) assertEquals(query, Entry.Match.NONE, exact.get(1).match);
        }
        assertEquals(0, repo.count(HISTORY, ""));
        for (long id : new long[]{484, 19598}) {
            repo.setFavorite(id, true);
            repo.recordVisit(id);
        }
        for (Section section : new Section[]{FAVORITES, HISTORY}) {
            assertEquals(1, repo.count(section, "aytaman"));
            assertEquals(19598L, first(section, "aytaman").id);
        }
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

    @Test public void exactStemsOutrankAnEarlierApostropheFallbackEvenWithOneSuggestion() {
        for (String[] pair : new String[][]{
                {"borayotgan", "bormoq"}, {"borayotganlar", "bormoq"},
                {"bo‘rayotgan", "bo‘ramoq"}, {"ortayotgan", "ortmoq"},
                {"o‘rtayotgan", "o‘rtamoq"}, {"qarayotgan", "qaramoq"},
                {"bog‘imni", "bog‘"}, {"qogozni", "qog‘oz"}, {"o‘qiyotgan", "o‘qimoq"},
                {"darsini", "dars"}, {"qalamni", "qalam"}, {"ismga", "ism"}}) {
            assertEquals(pair[0], 0, repo.count(DICTIONARY, pair[0]));
            List<Entry> choices = repo.suggestions(pair[0], 1);
            assertEquals(pair[0], 1, choices.size());
            assertEquals(pair[0], pair[1], choices.get(0).word);
        }
        for (Entry item : repo.suggestions("bog‘imni", 3)) assertEquals("bog‘", item.word);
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

    @Test public void restoredArticlesAndIdiomsResolveToTheRightMeaningInBothScripts() {
        assertEquals(50028L, first(DICTIONARY, "qor").id);
        assertEquals(21021L, first(DICTIONARY, "қорақўтир").id);
        assertEquals(40512L, first(DICTIONARY, "yop").id);
        assertEquals(40555L, first(DICTIONARY, "кўпайтма").id);
        assertEquals(40557L, first(DICTIONARY, "yoshlay").id);
        assertEquals(3315L, first(DICTIONARY, "билмасам").id);
        assertEquals(12898L, first(DICTIONARY, "кўзингга қара").id);
        assertEquals(50036L, first(DICTIONARY, "qovog‘idan qor yog‘adi").id);
        assertEquals(50679L, first(DICTIONARY, "қилдан қийиқ ахтармоқ").id);
        assertEquals(5641L, first(DICTIONARY, "ддт").id);

        List<Entry> senses = repo.list(DICTIONARY, "дўқ", 2, 0);
        assertEquals(6551L, senses.get(0).id);
        assertEquals(40558L, senses.get(1).id);
        assertTrue(senses.get(0).homonym && senses.get(1).homonym);
        repo.setFavorite(40558L, true);
        reopen();
        assertEquals(40558L, first(FAVORITES, "do‘q").id);
        assertTrue(repo.getEntry(40558L).definition.contains("ovoz"));
        assertFalse(repo.getEntry(6551L).favorite);
        assertFalse(repo.getEntry(6551L).definition.contains("Do‘q etgan ovoz"));
    }

    @Test public void exactPhrasesHaveMatchingPreviewsAndReaderOffsetsAcrossPersonalLists() {
        for (String[] pair : new String[][]{
                {"кўзингга қара", "Ko‘zingga qara"}, {"kozingga qara", "Ko‘zingga qara"},
                {"жон сақламоқ", "Jon saqlamoq"}, {"jondan to'ymoq", "Jondan to‘ymoq"},
                {"sigir yili", "Sigir yili"}, {"sir boy bermoq", "Sir boy bermoq"}}) {
            String query = pair[0], phrase = pair[1];
            Entry result = first(DICTIONARY, query);
            assertTrue(query, result.snippet.startsWith(phrase));
            assertTrue(result.definition.isEmpty());
            Entry full = repo.getEntry(result.id, query);
            assertEquals(phrase, full.definition.indexOf(phrase), full.phraseStart);
            assertTrue(full.phraseStart > 0);
            assertEquals(full.phraseStart, full.withFavorite(true).phraseStart);
            assertEquals(0, repo.getEntry(result.id).phraseStart);
            repo.setFavorite(result.id, true);
            repo.recordVisit(result.id);
            assertEquals(result.snippet, first(FAVORITES, query).snippet);
            assertEquals(result.snippet, first(HISTORY, query).snippet);
        }
        assertEquals(0, repo.getEntry(12898L, "ko‘zingga qa").phraseStart);
        assertEquals(0, repo.getEntry(12898L, "sir boy bermoq").phraseStart);
        assertFalse(first(DICTIONARY, "ko‘z").snippet.startsWith("Ko‘zingga qara"));
        assertFalse(repo.getEntry(5382L).snippet.endsWith("……"));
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

    @Test public void clearingHistoryCannotEraseAnUnrelatedLegacyList() {
        try (SQLiteDatabase old = openLegacy("dictionary.sqlite")) {
            seed(old, "favourite", "kitob");
            seed(old, "history", "olma");
            old.execSQL("CREATE TRIGGER erase_saved AFTER DELETE ON history"
                    + " BEGIN DELETE FROM favourite; END");
        }
        assertEquals(1, repo.count(HISTORY, ""));
        repo.clear(HISTORY);
        reopen();
        assertEquals(0, repo.count(HISTORY, ""));
        assertEquals("kitob", first(FAVORITES, "").word);
        // Roll back the damaged legacy copy as a unit. The current library
        // remembers that this history must never be imported a second time.
        try (SQLiteDatabase old = openLegacy("dictionary.sqlite")) {
            assertEquals(1, DatabaseUtils.queryNumEntries(old, "favourite"));
            assertEquals(1, DatabaseUtils.queryNumEntries(old, "history"));
        }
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

    @Test public void malformedLegacyRowsDoNotHideTheRestOfTheList() {
        try (SQLiteDatabase old = openLegacy("dictionary.sqlite")) {
            old.execSQL("CREATE TABLE izohli (id INTEGER PRIMARY KEY, latin TEXT)");
            old.execSQL("INSERT INTO izohli VALUES (205, 'agentlik')");
            for (String table : new String[]{"history", "favourite"}) {
                seed(old, table, "kitob");
                old.execSQL("INSERT INTO " + table + " VALUES (2, CAST('olma' AS BLOB)),"
                        + " (3, CAST(zeroblob(2097153) AS TEXT)), (4, 'abad' || char(0) || 'x'),"
                        + " (5, 'agentlik')");
            }
        }
        for (Section section : new Section[]{FAVORITES, HISTORY}) {
            assertEquals(2, repo.count(section, ""));
            assertEquals(205, first(section, "").id);
            assertEquals("kitob", first(section, "kitob").word);
        }
        reopen();
        assertEquals(2, repo.count(FAVORITES, ""));
        assertEquals(2, repo.count(HISTORY, ""));
    }

    @Test public void unavailableLibraryKeepsTheBookReadableAndRetriesOnlyOnPersonalAccess() {
        Entry book = first(DICTIONARY, "kitob");
        Entry other = first(DICTIONARY, "abad");
        repo.setFavorite(book.id, true);
        repo.recordVisit(book.id);
        reopen();
        List<Boolean> transitions = new ArrayList<>();
        repo.addListener(new DictionaryRepository.Listener() {
            @Override public void libraryChanged(Section section, long id, boolean favorite) {
                fail("No write should reach the unavailable library");
            }

            @Override public void libraryAvailabilityChanged() {
                transitions.add(repo.isLibraryUnavailable());
            }
        });
        blockLibrary = true;
        assertEquals(book.id, first(DICTIONARY, "китоб").id);
        assertTrue(repo.isLibraryUnavailable());
        int attempts = libraryOpens;
        assertTrue(repo.firstOffset("K") > 0);
        assertFalse(repo.getEntry(book.id).definition.isEmpty());
        assertFalse(repo.randomEntry().definition.isEmpty());
        assertEquals(book.id, repo.suggestions("kitoblarimdan", 1).get(0).id);
        assertEquals(10, repo.list(DICTIONARY, "", 10, 10).size());
        expectUnavailable(() -> repo.recordVisit(other.id));
        expectUnavailable(() -> repo.setFavorite(book.id, false));
        expectUnavailable(() -> repo.removeHistory(book.id));
        expectUnavailable(() -> repo.clear(FAVORITES));
        assertEquals(attempts, libraryOpens);
        expectUnavailable(() -> repo.count(FAVORITES, ""));
        expectUnavailable(() -> repo.list(HISTORY, "kitob", 1, 0));
        assertTrue(libraryOpens > attempts);
        InstrumentationRegistry.getInstrumentation().waitForIdleSync();
        assertEquals(Arrays.asList(true), transitions);

        blockLibrary = false;
        assertEquals(1, repo.count(FAVORITES, ""));
        assertFalse(repo.isLibraryUnavailable());
        assertTrue(repo.getEntry(book.id).favorite);
        assertTrue(first(DICTIONARY, "kitob").favorite);
        assertEquals(1, repo.count(HISTORY, ""));
        assertEquals(book.id, first(HISTORY, "").id);
        InstrumentationRegistry.getInstrumentation().waitForIdleSync();
        assertEquals(Arrays.asList(true, false), transitions);
    }

    private static void expectUnavailable(Runnable access) {
        try {
            access.run();
            fail("Expected a retryable personal-library error");
        } catch (SQLiteException expected) {
            // The error must reach the UI instead of being reported as an empty list or a save.
        }
    }

    @Test public void corruptPersonalFileIsPreservedDuringDictionaryOnlyAccess() throws IOException {
        File personal = isolated.getDatabasePath("library.sqlite");
        byte[] original = new byte[4096];
        Arrays.fill(original, (byte) 0x41);
        try (FileOutputStream out = new FileOutputStream(personal)) {
            out.write(original);
        }
        assertEquals("kitob", first(DICTIONARY, "kitob").word);
        assertTrue(repo.isLibraryUnavailable());
        expectUnavailable(() -> repo.count(FAVORITES, ""));
        repo.close();
        byte[] retained = new byte[original.length];
        try (RandomAccessFile file = new RandomAccessFile(personal, "r")) {
            assertEquals(original.length, file.length());
            file.readFully(retained);
        }
        assertArrayEquals(original, retained);
    }

    @Test public void rejectedBookmarkIsNeverReportedAsSaved() {
        Entry book = first(DICTIONARY, "kitob");
        repo.close();
        try (SQLiteDatabase partial = openLegacy("library.sqlite")) {
            partial.execSQL("DROP TABLE favorites");
            partial.execSQL("CREATE TABLE favorites (seq INTEGER PRIMARY KEY,"
                    + " entry_id INTEGER UNIQUE NOT NULL CHECK (entry_id < 0))");
            assertEquals("ok", DatabaseUtils.stringForQuery(partial, "PRAGMA quick_check(1)", null));
        }
        reopen();
        List<Long> changes = new ArrayList<>();
        repo.addListener((section, id, saved) -> changes.add(id));
        expectUnavailable(() -> repo.setFavorite(book.id, true));
        InstrumentationRegistry.getInstrumentation().waitForIdleSync();
        assertTrue(changes.isEmpty());
        assertFalse(repo.getEntry(book.id).favorite);
        assertEquals(0, repo.count(FAVORITES, ""));
    }

    @Test public void silentWriteFailuresRollBackAndNeverNotifyOtherWindows() {
        long id = first(DICTIONARY, "kitob").id;
        long other = first(DICTIONARY, "olma").id;
        repo.setFavorite(id, true);
        repo.setFavorite(other, true);
        repo.recordVisit(id);
        repo.recordVisit(other);
        repo.close();
        try (SQLiteDatabase partial = openLegacy("library.sqlite")) {
            partial.execSQL("CREATE TRIGGER skip_save AFTER INSERT ON favorites BEGIN"
                    + " DELETE FROM favorites WHERE entry_id = NEW.entry_id; END");
            partial.execSQL("CREATE TRIGGER skip_visit BEFORE INSERT ON history BEGIN SELECT RAISE(IGNORE); END");
            for (String table : new String[]{"history", "favorites"}) {
                partial.execSQL("CREATE TRIGGER keep_" + table + " BEFORE DELETE ON " + table
                        + " WHEN OLD.entry_id = " + id + " BEGIN SELECT RAISE(IGNORE); END");
            }
        }
        reopen();
        long third = first(DICTIONARY, "kitobxon").id;
        List<Long> changes = new ArrayList<>();
        repo.addListener((section, entry, saved) -> changes.add(entry));
        expectUnavailable(() -> repo.setFavorite(third, true));
        expectUnavailable(() -> repo.setFavorite(id, false));
        expectUnavailable(() -> repo.recordVisit(id));
        expectUnavailable(() -> repo.removeHistory(id));
        expectUnavailable(() -> repo.clear(FAVORITES));
        expectUnavailable(() -> repo.clear(HISTORY));
        InstrumentationRegistry.getInstrumentation().waitForIdleSync();
        assertTrue(changes.isEmpty());
        reopen();
        assertFalse(repo.getEntry(third).favorite);
        for (Section list : new Section[]{HISTORY, FAVORITES}) {
            assertEquals(2, repo.count(list, ""));
            assertEquals(other, first(list, "").id);
        }
    }

    @Test public void savedWordCannotDisappearAsASideEffectOfEditingHistory() {
        long id = first(DICTIONARY, "kitob").id;
        repo.setFavorite(id, true);
        repo.recordVisit(id);
        repo.close();
        try (SQLiteDatabase partial = openLegacy("library.sqlite")) {
            partial.execSQL("CREATE TRIGGER erase_saved AFTER DELETE ON history"
                    + " BEGIN DELETE FROM favorites; END");
        }
        reopen();
        expectUnavailable(() -> repo.removeHistory(id));
        expectUnavailable(() -> repo.clear(HISTORY));
        reopen();
        assertTrue(repo.getEntry(id).favorite);
        assertEquals(id, first(HISTORY, "").id);
    }

    @Test
    @androidx.test.filters.SdkSuppress(minSdkVersion = 26) // Requires SQLite expression indexes.
    public void restoredUniqueIndexCannotSilentlyEvictAnotherVisit() {
        long first = first(DICTIONARY, "kitob").id;
        long next = first(DICTIONARY, "olma").id;
        repo.recordVisit(first);
        repo.close();
        try (SQLiteDatabase partial = openLegacy("library.sqlite")) {
            partial.execSQL("CREATE UNIQUE INDEX one_session ON history((entry_id > 0))");
        }
        reopen();
        expectUnavailable(() -> repo.recordVisit(next));
        reopen();
        assertEquals(1, repo.count(HISTORY, ""));
        assertEquals(first, first(HISTORY, "").id);
    }

    @Test public void restoredOrderColumnMustAllocateASequenceAutomatically() {
        long id = first(DICTIONARY, "kitob").id;
        repo.setFavorite(id, true);
        repo.recordVisit(id);
        rejectRestoredTable(id, "history",
                "seq INTEGER PRIMARY KEY DESC, entry_id INTEGER UNIQUE NOT NULL", null);
        rejectRestoredTable(id, "favorites",
                "seq INTEGER PRIMARY KEY, entry_id INTEGER UNIQUE NOT NULL", null, " WITHOUT ROWID");
        assertEquals(id, first(HISTORY, "").id);
        assertEquals(id, first(FAVORITES, "").id);
    }

    @Test public void incompleteLibrarySchemaCannotHideOrClearSavedWords() {
        Entry book = first(DICTIONARY, "kitob");
        repo.setFavorite(book.id, true);
        repo.recordVisit(book.id);
        repo.close();
        try (SQLiteDatabase partial = openLegacy("library.sqlite")) {
            partial.execSQL("ALTER TABLE history RENAME TO restored_history");
            partial.execSQL("CREATE TABLE history (seq INTEGER PRIMARY KEY, word TEXT)");
            assertEquals(1, partial.getVersion());
            assertEquals("ok", DatabaseUtils.stringForQuery(partial, "PRAGMA quick_check(1)", null));
        }
        reopen();
        assertEquals(book.id, first(DICTIONARY, "kitob").id);
        assertTrue(repo.isLibraryUnavailable());
        expectUnavailable(() -> repo.clear(FAVORITES));
        expectUnavailable(() -> repo.count(HISTORY, ""));
        try (SQLiteDatabase restored = openLegacy("library.sqlite")) {
            restored.execSQL("DROP TABLE history");
            restored.execSQL("ALTER TABLE restored_history RENAME TO history");
        }
        assertEquals(book.id, first(HISTORY, "").id);
        assertFalse(repo.isLibraryUnavailable());
        assertTrue(repo.getEntry(book.id).favorite);
    }

    @Test public void incompleteRestoreCannotDuplicateBookmarksOrHistory() {
        long id = first(DICTIONARY, "kitob").id;
        repo.setFavorite(id, true);
        repo.recordVisit(id);
        String noUnique = "seq INTEGER PRIMARY KEY, entry_id INTEGER NOT NULL";
        rejectRestoredTable(id, "favorites", noUnique, null);
        rejectRestoredTable(id, "history", noUnique + ", UNIQUE(entry_id, seq)", null);
        rejectRestoredTable(id, "history", noUnique,
                "CREATE UNIQUE INDEX partial_key ON history(entry_id) WHERE entry_id < 0");
        rejectRestoredTable(id, "favorites", "seq INTEGER, entry_id INTEGER UNIQUE NOT NULL", null);
        rejectRestoredTable(id, "history", "seq INTEGER PRIMARY KEY, entry_id INTEGER UNIQUE", null);
        rejectRestoredTable(id, "migrations", "source TEXT NOT NULL", null);
        assertEquals(id, first(FAVORITES, "").id);
        assertEquals(id, first(HISTORY, "").id);
        repo.setFavorite(id, true);
        repo.recordVisit(id);
        assertEquals(1, repo.count(FAVORITES, ""));
        assertEquals(1, repo.count(HISTORY, ""));
    }

    private void rejectRestoredTable(long id, String table, String columns, String index) {
        rejectRestoredTable(id, table, columns, index, "");
    }

    private void rejectRestoredTable(long id, String table, String columns, String index, String options) {
        repo.close();
        try (SQLiteDatabase partial = openLegacy("library.sqlite")) {
            partial.execSQL("ALTER TABLE " + table + " RENAME TO intact");
            partial.execSQL("CREATE TABLE " + table + " (" + columns + ")" + options);
            if (index != null) partial.execSQL(index);
            partial.execSQL("INSERT INTO " + table + " SELECT * FROM intact");
            assertEquals("ok", DatabaseUtils.stringForQuery(partial, "PRAGMA quick_check(1)", null));
        }
        reopen();
        assertEquals(id, first(DICTIONARY, "kitob").id);
        assertTrue(table + " " + columns + options, repo.isLibraryUnavailable());
        expectUnavailable(() -> repo.setFavorite(id, true));
        expectUnavailable(() -> repo.recordVisit(id));
        expectUnavailable(() -> repo.count(FAVORITES, ""));
        try (SQLiteDatabase restored = openLegacy("library.sqlite")) {
            assertEquals(DatabaseUtils.queryNumEntries(restored, "intact"),
                    DatabaseUtils.queryNumEntries(restored, table));
            restored.execSQL("DROP TABLE " + table);
            restored.execSQL("ALTER TABLE intact RENAME TO " + table);
        }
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
        File previous = new File(cache.getParentFile(), "book-1600000000000.sqlite");
        assertTrue(cache.renameTo(previous));
        // An app-only update can run on a full device. Prevent any new staged copy.
        File blocked = new File(cache.getParentFile(), "installing.tmp");
        assertTrue(blocked.mkdir());
        reopen();
        assertEquals(book.id, first(FAVORITES, "").id);
        assertFalse(previous.exists());
        assertEquals(expected, cache.length());

        // An older edition that passes SQLite integrity checks still needs replacement.
        repo.close();
        assertTrue(cache.renameTo(previous));
        try (SQLiteDatabase old = SQLiteDatabase.openDatabase(previous.getPath(), null,
                SQLiteDatabase.OPEN_READWRITE | SQLiteDatabase.NO_LOCALIZED_COLLATORS)) {
            assertTrue(old.delete("search", "entry_id = ?", new String[]{Long.toString(book.id)}) > 0);
        }
        try {
            DictionaryAsset.install(isolated);
            fail("A different book must not be reused even when storage is unavailable");
        } catch (IllegalStateException expectedFailure) {
            assertTrue(previous.isFile());
            assertFalse(cache.exists());
        }
        assertTrue(blocked.delete());
        reopen();
        assertEquals(book.id, first(FAVORITES, "kitob").id);
        assertFalse(previous.exists());
    }

    @Test public void fullDiskRetryOnlyReclaimsReplaceableBooks() throws IOException {
        Entry book = first(DICTIONARY, "kitob");
        repo.setFavorite(book.id, true);
        repo.close();
        File cache = DictionaryAsset.install(isolated);
        File previous = new File(cache.getParentFile(), "book-1600000000000.sqlite");
        File unrelated = new File(cache.getParentFile(), "book-personal.sqlite");
        assertTrue(cache.renameTo(previous));
        assertTrue(unrelated.createNewFile());
        try (FileOutputStream out = new FileOutputStream(cache)) { out.write(1); }
        File[] obsolete = {previous};
        IOException denied = new IOException(new ErrnoException("write", OsConstants.EACCES));
        assertFalse(DictionaryAsset.reclaimSpace(denied, cache, obsolete));
        assertTrue(previous.exists() && cache.exists());
        IOException full = new IOException(new ErrnoException("write", OsConstants.ENOSPC));
        assertTrue(DictionaryAsset.reclaimSpace(full, cache, obsolete));
        assertFalse(previous.exists() || cache.exists());
        assertFalse(DictionaryAsset.reclaimSpace(full, cache, null));
        reopen();
        assertEquals(book.id, first(FAVORITES, "").id);
        assertTrue(unrelated.exists());
    }

    @Test public void stagingFilesAreReusedOrDiscardedWithoutStrandingDiskSpace() throws IOException {
        File cache = DictionaryAsset.install(isolated);
        File staged = new File(cache.getParentFile(), "installing.tmp");
        long length = cache.length();
        // A crash just before rename leaves a complete, usable copy behind.
        assertTrue(cache.renameTo(staged));
        assertTrue(staged.setLastModified(1_600_000_000_000L));
        long originalTime = staged.lastModified();
        assertEquals(cache, DictionaryAsset.install(isolated));
        assertEquals(originalTime, cache.lastModified());
        assertFalse(staged.exists());

        // With a healthy cache, an abandoned staging file should still be removed.
        try (FileOutputStream out = new FileOutputStream(staged)) { out.write(1); }
        assertEquals(cache, DictionaryAsset.install(isolated));
        assertFalse(staged.exists());
        // Simulate a failed rename. The previous directory must stay untouched.
        assertTrue(cache.delete());
        assertTrue(cache.mkdir());
        try {
            DictionaryAsset.install(isolated);
            fail("An incomplete install cannot be used as a dictionary");
        } catch (IllegalStateException expected) {
            assertFalse(staged.exists());
            assertTrue(cache.isDirectory());
        }
        assertTrue(cache.delete());
        assertEquals(length, DictionaryAsset.install(isolated).length());
    }

    @Test public void missingSearchRowsAreRepairedEvenWhenSqliteIntegrityPasses() {
        Entry book = first(DICTIONARY, "kitob");
        repo.setFavorite(book.id, true);
        repo.recordVisit(book.id);
        repo.close();
        File cache = DictionaryAsset.install(isolated);
        try (SQLiteDatabase damaged = SQLiteDatabase.openDatabase(cache.getPath(), null,
                SQLiteDatabase.OPEN_READWRITE | SQLiteDatabase.NO_LOCALIZED_COLLATORS)) {
            assertTrue(damaged.delete("search", "entry_id = ?", new String[]{Long.toString(book.id)}) > 0);
            assertEquals("ok", DatabaseUtils.stringForQuery(damaged, "PRAGMA quick_check(1)", null));
        }
        reopen();
        assertEquals(book.id, first(DICTIONARY, "kitob").id);
        assertEquals(book.id, first(FAVORITES, "китоб").id);
        assertEquals(book.id, first(HISTORY, "kitob").id);
    }

    @Test public void installationDiscardsOnlyReplaceableBookJournals() throws IOException {
        File cache = DictionaryAsset.install(isolated);
        File personal = isolated.getDatabasePath("library.sqlite");
        File legacy = isolated.getDatabasePath("dictionary.sqlite");
        String[] suffixes = {"-wal", "-shm", "-journal"};
        for (String suffix : suffixes) {
            for (File file : new File[]{cache, personal, legacy}) {
                try (FileOutputStream out = new FileOutputStream(file.getPath() + suffix)) {
                    out.write(1);
                }
            }
        }
        assertEquals(cache, DictionaryAsset.install(isolated));
        for (String suffix : suffixes) {
            assertFalse(new File(cache.getPath() + suffix).exists());
            assertEquals(1, new File(personal.getPath() + suffix).length());
            assertEquals(1, new File(legacy.getPath() + suffix).length());
        }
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
