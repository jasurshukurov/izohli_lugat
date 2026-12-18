package uz.shukurov.izohlilugat;

import android.app.Application;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;

import androidx.lifecycle.AndroidViewModel;
import androidx.lifecycle.MutableLiveData;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import uz.shukurov.izohlilugat.data.DictionaryRepository;
import uz.shukurov.izohlilugat.data.Entry;
import uz.shukurov.izohlilugat.data.Section;

/**
 * All reads and writes share a queue. Search generations discard stale responses without
 * cancelling queued user actions, such as saving a word just before leaving the reader.
 */
public final class DictionaryViewModel extends AndroidViewModel implements DictionaryRepository.Listener {
    static final int PAGE_SIZE = 64;
    static final long RANDOM = -1;
    static final long NONE = 0;

    static final class Tab {
        String query = "";
        String pendingLetter;
        int position, offset;
    }

    static final class Results {
        final Section section;
        final String query;
        final int count;
        final List<Entry> suggestions;
        final LruCache<Integer, List<Entry>> pages = new LruCache<>(8);
        final Set<Integer> pending = new HashSet<>();
        int changedStart, changedSize, revision;

        Results(Section section, String query, int count, List<Entry> suggestions) {
            this.section = section;
            this.query = query;
            this.count = count;
            this.suggestions = suggestions;
        }

        boolean failed() {
            return count < 0;
        }

        void put(int start, List<Entry> page) {
            pages.put(start, new ArrayList<>(page));
            changedStart = start;
            changedSize = page.size();
            revision++;
        }

        Entry get(int position) {
            if (position < 0 || position >= count) return null;
            List<Entry> page = pages.get(pageStart(position));
            int index = position % PAGE_SIZE;
            return page != null && index < page.size() ? page.get(index) : null;
        }

        boolean updateFavorite(long id, boolean saved) {
            for (int start : pages.snapshot().keySet()) {
                List<Entry> page = pages.get(start);
                for (int i = 0; i < page.size(); i++) {
                    Entry item = page.get(i);
                    if (item.id == id) {
                        page.set(i, item.withFavorite(saved));
                        changedStart = start + i;
                        changedSize = 1;
                        revision++;
                        return true;
                    }
                }
            }
            return false;
        }
    }

    static final class Reader {
        final long id;
        final String query;
        final int version;
        final Entry entry;
        final boolean failed;

        private Reader(long id, String query, int version, Entry entry, boolean failed) {
            this.id = id;
            this.query = query;
            this.version = version;
            this.entry = entry;
            this.failed = failed;
        }

        Reader withResult(Entry result) {
            return new Reader(result == null ? id : result.id, query, version, result, result == null);
        }
    }

    // A null result means loading. A null reader means no word is selected.
    final MutableLiveData<Results> results = new MutableLiveData<>();
    final MutableLiveData<Reader> reader = new MutableLiveData<>(null);
    final MutableLiveData<Integer> message = new MutableLiveData<>();
    private final EnumMap<Section, Tab> tabs = new EnumMap<>(Section.class);
    // Windows created by PROCESS_TEXT share this queue. Never publish a stale page
    // between another window's write and its change notification.
    private static final ExecutorService DATABASE = Executors.newSingleThreadExecutor();
    // Reserve a visit when the reader taps a word or presses Return, even if
    // the search has yet to resolve its ID. Only successful later deletions
    // supersede that visit. Both sets are accessed exclusively on DATABASE.
    private static final Set<Visit> PENDING_VISITS = new HashSet<>();

    private static final class Visit {
        final Set<Long> removed = new HashSet<>();

        static Visit begin() {
            Visit visit = new Visit();
            DATABASE.execute(() -> PENDING_VISITS.add(visit));
            return visit;
        }

        void cancel() {
            DATABASE.execute(() -> PENDING_VISITS.remove(this));
        }

        boolean finish(long id) {
            return PENDING_VISITS.remove(this) && !removed.contains(id);
        }
    }

    // A restored Return can still resolve a word, but its history write must
    // never be replayed. Only a fresh key press reserves a visit.
    private static final class Submission {
        final Visit visit;

        Submission(Visit visit) {
            this.visit = visit;
        }
    }

    private Submission pendingSubmit;
    private Visit loadingVisit;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final DictionaryRepository repository;
    // Main thread only. Each window interprets taps against its own displayed
    // button. Clearing bookmarks ends any earlier sequence of taps in all windows.
    private static long favoriteClearVersion;
    private long favoritesVersion = favoriteClearVersion;
    private PendingFavorites favorites = new PendingFavorites();
    private final Runnable search = this::query;
    private Section section = Section.DICTIONARY;
    private volatile int listVersion, readerVersion;
    private boolean initialized, cleared;

    public DictionaryViewModel(Application app) {
        super(app);
        repository = DictionaryRepository.get(app);
        for (Section key : Section.values()) tabs.put(key, new Tab());
    }

    void initialize(Bundle state) {
        if (initialized) return;
        initialized = true;
        repository.addListener(this);
        if (libraryUnavailable()) message.setValue(R.string.library_unavailable);
        if (state != null) {
            for (Section key : Section.values()) {
                if (key.name().equals(state.getString("section"))) section = key;
                Tab tab = tabs.get(key);
                tab.query = state.getString(key + ".query", "");
                tab.pendingLetter = state.getString(key + ".letter");
                tab.position = state.getInt(key + ".position");
                tab.offset = state.getInt(key + ".offset");
            }
            long id = state.getLong("reader.id", NONE);
            if (id != NONE) {
                readerVersion = state.getInt("reader.version");
                readEntry(id, state.getString("reader.query", tab().query), null);
            }
            if (state.getBoolean("submit.pending") && tab().pendingLetter == null
                    && !tab().query.trim().isEmpty()) {
                pendingSubmit = new Submission(null);
            }
        }
        requestResults(false);
    }

    void save(Bundle state) {
        state.putString("section", section.name());
        for (Section key : Section.values()) {
            Tab tab = tabs.get(key);
            state.putString(key + ".query", tab.query);
            state.putString(key + ".letter", tab.pendingLetter);
            state.putInt(key + ".position", tab.position);
            state.putInt(key + ".offset", tab.offset);
        }
        Reader current = reader.getValue();
        if (current != null) {
            state.putLong("reader.id", current.id);
            state.putInt("reader.version", current.version);
            state.putString("reader.query", current.query);
        }
        state.putBoolean("submit.pending", pendingSubmit != null);
    }

    Section section() {
        return section;
    }

    Tab tab() {
        return tabs.get(section);
    }

    void switchTo(Section next, String query) {
        section = next;
        if (query != null) resetTab(query);
        refresh();
    }

    void filter(String query) {
        if (query.equals(tab().query)) return;
        cancelPendingOpen();
        resetTab(query);
        start(!query.isEmpty());
    }

    private void resetTab(String query) {
        Tab tab = tab();
        tab.query = query;
        tab.pendingLetter = null;
        tab.position = tab.offset = 0;
    }

    void jumpTo(String letter) {
        cancelPendingOpen();
        resetTab("");
        // Keep the requested letter across a failed read, retry or recreation.
        tab().pendingLetter = letter;
        refresh();
    }

    void refresh() {
        start(false);
    }

    private void start(boolean debounce) {
        cancelSubmit();
        requestResults(debounce);
    }

    private void requestResults(boolean debounce) {
        listVersion++;
        main.removeCallbacks(search);
        results.setValue(null);
        if (debounce) main.postDelayed(search, 75);
        else query();
    }

    private void query() {
        int version = listVersion;
        Section selected = section;
        String letter = tab().pendingLetter;
        String text = tab().query.trim();
        int position = tab().position;
        DATABASE.execute(() -> {
            if (listVersion != version) return;
            try {
                int target = letter == null ? position : repository.firstOffset(letter);
                int count = repository.count(selected, text);
                if (listVersion != version) return;
                int start = pageStart(Math.max(0, Math.min(target, count - 1)));
                List<Entry> alternatives = count == 0 && selected == Section.DICTIONARY
                        && text.length() >= 3 ? repository.suggestions(text, 3) : Collections.emptyList();
                Results next = new Results(selected, text, count, alternatives);
                if (count > 0) next.put(start, repository.list(selected, text, PAGE_SIZE, start));
                main.post(() -> {
                    if (listVersion != version) return;
                    if (target < 0) message.setValue(R.string.letter_missing);
                    Tab tab = tab();
                    tab.pendingLetter = null;
                    tab.position = Math.max(0, Math.min(target, count - 1));
                    if (position != tab.position || letter != null) tab.offset = 0;
                    results.setValue(next);
                    resumeSubmit();
                });
            } catch (RuntimeException e) {
                reportReadFailure(version, selected, text);
            }
        });
    }

    private void reportReadFailure(int version, Section selected, String text) {
        main.post(() -> {
            if (listVersion != version) return;
            cancelSubmit();
            results.setValue(new Results(selected, text, -1, Collections.emptyList()));
        });
    }

    private static int pageStart(int position) {
        return position - position % PAGE_SIZE;
    }

    void keepVisible(Results target, int first, int last) {
        if (target != results.getValue() || first < 0 || last < first || last >= target.count) return;
        for (int start = pageStart(first); start <= last; start += PAGE_SIZE) {
            if (target.get(start) == null) loadPage(target, start);
        }
    }

    void loadPage(Results target, int position) {
        if (target == null || position < 0 || position >= target.count) return;
        int start = pageStart(position);
        if (target != results.getValue() || !target.pending.add(start)) return;
        int version = listVersion;
        DATABASE.execute(() -> {
            if (listVersion != version) return;
            try {
                List<Entry> rows = repository.list(target.section, target.query, PAGE_SIZE, start);
                main.post(() -> {
                    if (target != results.getValue() || listVersion != version) return;
                    target.pending.remove(start);
                    // Another app window may have cleared this saved list.
                    if (rows.size() != Math.min(PAGE_SIZE, target.count - start)) {
                        refresh();
                        return;
                    }
                    target.put(start, rows);
                    results.setValue(target);
                    if (start == 0) resumeSubmit();
                });
            } catch (RuntimeException e) {
                reportReadFailure(version, target.section, target.query);
            }
        });
    }

    void submit() {
        if (tab().query.trim().isEmpty()) return;
        // A split-pane reader may still be loading a tap when Return asks
        // to choose a meaning or keep browsing a partial spelling.
        cancelPendingOpen();
        cancelSubmit();
        pendingSubmit = new Submission(Visit.begin());
        resumeSubmit();
    }

    private void cancelSubmit() {
        if (pendingSubmit != null && pendingSubmit.visit != null) pendingSubmit.visit.cancel();
        pendingSubmit = null;
    }

    private void resumeSubmit() {
        if (pendingSubmit == null) return;
        Results data = results.getValue();
        if (data == null) return;
        if (data.count <= 0) {
            cancelSubmit();
            return;
        }
        Entry first = data.get(0);
        if (first == null) {
            loadPage(data, 0);
            return;
        }
        Entry second = data.count > 1 ? data.get(1) : null;
        SearchAction action = SearchAction.forResults(data.query, first.match,
                second == null ? Entry.Match.NONE : second.match);
        if (action == SearchAction.OPEN) {
            Visit visit = pendingSubmit.visit;
            pendingSubmit = null;
            loadEntry(first.id, visit);
        } else {
            cancelSubmit();
            if (action == SearchAction.CHOOSE_MEANING) message.setValue(R.string.multiple_entries);
        }
    }

    void open(long id) {
        cancelSubmit();
        loadEntry(id, Visit.begin());
    }

    private void loadEntry(long id, Visit visit) {
        readerVersion++;
        readEntry(id, id == RANDOM ? "" : tab().query, visit);
    }

    private void readEntry(long id, String query, Visit visit) {
        if (loadingVisit != null) loadingVisit.cancel();
        loadingVisit = visit;
        int version = readerVersion;
        Reader request = new Reader(id, query, version, null, false);
        reader.setValue(request);
        DATABASE.execute(() -> {
            if (readerVersion != version) return;
            Entry entry;
            try {
                entry = id == RANDOM ? repository.randomEntry() : repository.getEntry(id, query);
            } catch (RuntimeException e) {
                entry = null;
            }
            Entry item = entry;
            main.post(() -> {
                if (readerVersion != version) return;
                loadingVisit = null;
                reader.setValue(request.withResult(item));
                // A slow write or a full disk should never delay displaying the definition.
                if (visit == null) return;
                if (item != null && !libraryUnavailable()) {
                    write(() -> {
                        if (visit.finish(item.id)) repository.recordVisit(item.id);
                    }, null);
                } else visit.cancel();
            });
        });
    }

    private void cancelPendingOpen() {
        Reader current = reader.getValue();
        if (current != null && current.entry == null && !current.failed) closeReader();
    }

    void closeReader() {
        cancelRead();
        reader.setValue(null);
    }

    private void cancelRead() {
        cancelSubmit();
        readerVersion++;
        if (loadingVisit != null) loadingVisit.cancel();
        loadingVisit = null;
    }

    boolean libraryUnavailable() {
        return repository.isLibraryUnavailable();
    }

    void toggleFavorite(Entry entry) {
        if (libraryUnavailable()) {
            message.setValue(R.string.library_unavailable);
            return;
        }
        if (favoritesVersion != favoriteClearVersion) {
            favoritesVersion = favoriteClearVersion;
            favorites = new PendingFavorites();
        }
        PendingFavorites.Change change = favorites.toggle(entry);
        write(() -> repository.setFavorite(change.id, change.save), change);
    }

    @Override public void libraryAvailabilityChanged() {
        if (cleared) return;
        if (libraryUnavailable()) {
            message.setValue(R.string.library_unavailable);
            return;
        }

        // A retry in a second window can restore bookmark status for this one.
        // Pending searches already share the database queue and see the new state.
        if (results.getValue() != null) {
            if (section == Section.DICTIONARY) requestResults(false);
            else refresh();
        }
        Reader current = reader.getValue();
        if (current == null || current.entry == null) return;
        int version = readerVersion;
        DATABASE.execute(() -> {
            if (version != readerVersion) return;
            try {
                Entry updated = repository.getEntry(current.id, current.query);
                main.post(() -> {
                    if (version == readerVersion && updated != null) {
                        reader.setValue(current.withResult(updated));
                    }
                });
            } catch (RuntimeException ignored) {
                // Keep the readable definition if the library becomes unavailable again.
            }
        });
    }

    @Override public void libraryChanged(Section changed, long id, boolean saved) {
        Results data = results.getValue();
        // A pending query runs on the same queue and will see this change.
        if (data != null && section == changed) {
            refresh();
        } else if (data != null && changed == Section.FAVORITES && id == NONE) {
            // Only the bookmark icons changed here. Return may still be
            // waiting for an evicted page of the same dictionary or history.
            requestResults(false);
        } else if (data != null && changed == Section.FAVORITES && data.updateFavorite(id, saved)) {
            results.setValue(data);
        }
        Reader current = reader.getValue();
        if (changed == Section.FAVORITES && current != null && current.entry != null
                && (id == NONE || id == current.id) && current.entry.favorite != saved) {
            reader.setValue(current.withResult(current.entry.withFavorite(saved)));
        }
    }

    void removeHistory(long id) {
        write(() -> {
            repository.removeHistory(id);
            for (Visit visit : PENDING_VISITS) visit.removed.add(id);
        }, null);
    }

    void clear(Section selected) {
        if (selected == Section.DICTIONARY) return;
        if (selected == Section.FAVORITES) favoriteClearVersion++;
        write(() -> {
            repository.clear(selected);
            if (selected == Section.HISTORY) PENDING_VISITS.clear();
        }, null);
    }

    private void write(Runnable action, PendingFavorites.Change pending) {
        DATABASE.execute(() -> {
            try {
                action.run();
            } catch (RuntimeException e) {
                main.post(() -> {
                    if (!cleared) message.setValue(R.string.save_failed);
                });
            } finally {
                if (pending != null) main.post(() -> favorites.complete(pending));
            }
        });
    }

    @Override protected void onCleared() {
        listVersion++;
        cancelRead();
        main.removeCallbacksAndMessages(null);
        cleared = true;
        repository.removeListener(this);
    }
}
