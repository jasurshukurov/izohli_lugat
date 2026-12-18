package uz.shukurov.izohlilugat;

import java.util.HashMap;
import java.util.Map;

import uz.shukurov.izohlilugat.data.Entry;

/** A second tap can reach the main thread before the first write updates the reader and list. */
final class PendingFavorites {
    private final Map<Long, Change> latest = new HashMap<>();

    static final class Change {
        final long id;
        final boolean save;

        private Change(long id, boolean save) {
            this.id = id;
            this.save = save;
        }
    }

    Change toggle(Entry shown) {
        Change pending = latest.get(shown.id);
        Change next = new Change(shown.id, !(pending == null ? shown.favorite : pending.save));
        latest.put(shown.id, next);
        return next;
    }

    void complete(Change change) {
        if (latest.get(change.id) == change) latest.remove(change.id);
    }
}
