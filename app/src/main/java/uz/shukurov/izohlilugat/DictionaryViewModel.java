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
public final class DictionaryViewModel extends AndroidViewModel {
    static final int PAGE_SIZE = 64;
    static final long RANDOM = -1;
    static final long NONE = 0;

    static final class Tab {
        String query = "";
        int position, offset;
    }

    static final class Results {
        final Section section;
        final String query;
        final int count;
        final List<Entry> suggestions;
        final LruCache<Integer, List<Entry>> pages = new LruCache<>(8);
        final Set<Integer> pending = new HashSet<>();
        int changedStart, changedSize;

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
        }

        Entry get(int position) {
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
                        return true;
                    }
                }
            }
            return false;
        }
    }

    static final class Reader {
        final long id;
        final Entry entry;
        final boolean failed;

        Reader(long id, Entry entry, boolean failed) {
            this.id = id;
            this.entry = entry;
            this.failed = failed;
        }
    }

    // A null result means loading. A null reader means no word is selected.
    final MutableLiveData<Results> results = new MutableLiveData<>();
    final MutableLiveData<Reader> reader = new MutableLiveData<>(null);
    final MutableLiveData<Integer> message = new MutableLiveData<>();
    private final EnumMap<Section, Tab> tabs = new EnumMap<>(Section.class);
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final DictionaryRepository repository;
    private final PendingFavorites favorites = new PendingFavorites();
    private final Runnable search = () -> query(null);
    private Section section = Section.DICTIONARY;
    private volatile int listVersion, readerVersion;
    private boolean initialized, submitWhenReady;

    public DictionaryViewModel(Application app) {
        super(app);
        repository = DictionaryRepository.get(app);
        for (Section key : Section.values()) tabs.put(key, new Tab());
    }

    void initialize(Bundle state) {
        if (initialized) return;
        initialized = true;
        if (state != null) {
            for (Section key : Section.values()) {
                if (key.name().equals(state.getString("section"))) section = key;
                Tab tab = tabs.get(key);
                tab.query = state.getString(key + ".query", "");
                tab.position = state.getInt(key + ".position");
                tab.offset = state.getInt(key + ".offset");
            }
            long id = state.getLong("reader.id", NONE);
            if (id != NONE) loadEntry(id, false);
        }
        refresh();
    }

    void save(Bundle state) {
        state.putString("section", section.name());
        for (Section key : Section.values()) {
            Tab tab = tabs.get(key);
            state.putString(key + ".query", tab.query);
            state.putInt(key + ".position", tab.position);
            state.putInt(key + ".offset", tab.offset);
        }
        Reader current = reader.getValue();
        if (current != null) state.putLong("reader.id", current.id);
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
        resetTab(query);
        start(null, !query.isEmpty());
    }

    private void resetTab(String query) {
        Tab tab = tab();
        tab.query = query;
        tab.position = tab.offset = 0;
    }

    void jumpTo(String letter) {
        resetTab("");
        start(letter, false);
    }

    void refresh() {
        start(null, false);
    }

    private void start(String letter, boolean debounce) {
        listVersion++;
        main.removeCallbacks(search);
        submitWhenReady = false;
        results.setValue(null);
        if (debounce) main.postDelayed(search, 75);
        else query(letter);
    }

    private void query(String letter) {
        int version = listVersion;
        Section selected = section;
        String text = tab().query.trim();
        int position = tab().position;
        worker.execute(() -> {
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
                    tab.position = Math.max(0, Math.min(target, count - 1));
                    if (position != tab.position || letter != null) tab.offset = 0;
                    results.setValue(next);
                    if (submitWhenReady) submit();
                });
            } catch (RuntimeException e) {
                reportReadFailure(version, selected, text);
            }
        });
    }

    private void reportReadFailure(int version, Section selected, String text) {
        main.post(() -> {
            if (listVersion != version) return;
            submitWhenReady = false;
            results.setValue(new Results(selected, text, -1, Collections.emptyList()));
        });
    }

    private static int pageStart(int position) {
        return position - position % PAGE_SIZE;
    }

    void loadPage(Results target, int position) {
        int start = pageStart(position);
        if (target != results.getValue() || !target.pending.add(start)) return;
        int version = listVersion;
        worker.execute(() -> {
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
                    if (start == 0 && submitWhenReady) submit();
                });
            } catch (RuntimeException e) {
                reportReadFailure(version, target.section, target.query);
            }
        });
    }

    void submit() {
        if (tab().query.trim().isEmpty()) return;
        Results data = results.getValue();
        if (data == null) {
            submitWhenReady = true;
            return;
        }
        submitWhenReady = false;
        if (data.count <= 0) return;
        Entry first = data.get(0);
        if (first == null) {
            submitWhenReady = true;
            loadPage(data, 0);
            return;
        }
        Entry second = data.count > 1 ? data.get(1) : null;
        SearchAction action = SearchAction.forResults(data.query, first, second);
        if (action == SearchAction.CHOOSE_MEANING) message.setValue(R.string.multiple_entries);
        if (action == SearchAction.OPEN) open(first.id);
    }

    void open(long id) {
        loadEntry(id, true);
    }

    private void loadEntry(long id, boolean visit) {
        int version = ++readerVersion;
        reader.setValue(new Reader(id, null, false));
        worker.execute(() -> {
            if (readerVersion != version) return;
            Entry entry;
            try {
                entry = id == RANDOM ? repository.randomEntry() : repository.getEntry(id);
            } catch (RuntimeException e) {
                entry = null;
            }
            Entry item = entry;
            main.post(() -> {
                if (readerVersion != version) return;
                reader.setValue(new Reader(item == null ? id : item.id, item, item == null));
                // A slow write or a full disk should never delay displaying the definition.
                if (item != null && visit) {
                    write(() -> repository.recordVisit(item.id), () -> {
                        if (section == Section.HISTORY && results.getValue() != null) refresh();
                    });
                }
            });
        });
    }

    void closeReader() {
        readerVersion++;
        reader.setValue(null);
    }

    void toggleFavorite(Entry entry) {
        PendingFavorites.Change change = favorites.toggle(entry);
        write(() -> repository.setFavorite(change.id, change.save), success -> {
            favorites.complete(change);
            if (!success) return;
            Results data = results.getValue();
            if (section == Section.FAVORITES) {
                if (data != null) refresh();
            } else if (data != null && data.updateFavorite(change.id, change.save)) {
                results.setValue(data);
            }
            updateReaderFavorite(change.id, change.save);
        });
    }

    private void updateReaderFavorite(long id, boolean save) {
        Reader current = reader.getValue();
        if (current != null && current.entry != null && current.id == id) {
            reader.setValue(new Reader(id, current.entry.withFavorite(save), false));
        }
    }

    void removeHistory(long id) {
        write(() -> repository.removeHistory(id), () -> {
            if (section == Section.HISTORY) refresh();
        });
    }

    void clear(Section selected) {
        if (selected == Section.DICTIONARY) return;
        write(() -> repository.clear(selected), () -> {
            if (selected == section) refresh();
            Reader current = reader.getValue();
            if (selected == Section.FAVORITES && current != null) {
                updateReaderFavorite(current.id, false);
                if (section != selected) refresh();
            }
        });
    }

    private interface WriteResult {
        void complete(boolean success);
    }

    private void write(Runnable action, Runnable done) {
        write(action, success -> {
            if (success) done.run();
        });
    }

    private void write(Runnable action, WriteResult result) {
        worker.execute(() -> {
            try {
                action.run();
                main.post(() -> {
                    if (!worker.isShutdown()) result.complete(true);
                });
            } catch (RuntimeException e) {
                main.post(() -> {
                    if (worker.isShutdown()) return;
                    result.complete(false);
                    message.setValue(R.string.save_failed);
                });
            }
        });
    }

    @Override protected void onCleared() {
        listVersion++;
        readerVersion++;
        main.removeCallbacksAndMessages(null);
        worker.shutdown();
    }
}
