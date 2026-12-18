package uz.shukurov.izohlilugat.data;

import android.database.Cursor;
import android.database.DatabaseUtils;
import android.database.sqlite.SQLiteDatabase;

/** One search mode and total shared by count() and every page of the same query. */
final class SearchPlan {
    // Equal spellings are contiguous in the full book. Two primary-key lookups identify
    // a homonym even if a filtered or saved list contains just one of its meanings.
    private static final String COLUMNS = "SELECT b.entry_id, i.latin, substr(i.latin_def, b.preview, 141),"
            + " EXISTS(SELECT 1 FROM favorites WHERE entry_id = b.entry_id),"
            + " EXISTS(SELECT 1 FROM book.browse n JOIN book.izohli other ON other.id = n.entry_id"
            + " WHERE n.position IN (b.position - 1, b.position + 1) AND other.latin = i.latin)";
    static final String UNRANKED = COLUMNS + ", -1 AS relevance";
    static final String ENTRIES = " FROM book.browse b JOIN book.izohli i ON i.id = b.entry_id";

    private static final String PREFIX = " WHERE s.folded >= ? AND s.folded < ?";
    private static final String CONTAINS = " WHERE instr(s.folded, ?) > 0";
    private static final String RANK = "min((CASE WHEN s.normalized = ? THEN 0"
            + " WHEN s.folded = ? THEN 2 WHEN instr(s.normalized, ?) = 1 THEN 4 ELSE 6 END)"
            + " + (1 - s.canonical))";

    // The low bit only breaks ties between a headword and an alias. Both
    // count when deciding whether Return can open an unambiguous meaning.
    static Entry.Match match(int rank) {
        if (rank == 0 || rank == 1) return Entry.Match.EXACT;
        if (rank == 2 || rank == 3) return Entry.Match.FOLDED;
        return Entry.Match.NONE;
    }

    final Section section;
    final String normalized;
    final int count;
    private final String folded;
    private final boolean substring;

    SearchPlan(SQLiteDatabase db, Section section, String normalized) {
        this.section = section;
        this.normalized = normalized;
        folded = normalized.replace("'", "");
        if (normalized.isEmpty()) {
            count = (int) DatabaseUtils.longForQuery(db,
                    "SELECT count(*) FROM book.browse b" + joinSection("b"), null);
            substring = false;
        } else if (folded.isEmpty() || folded.length() > 256) {
            count = 0;
            substring = false;
        } else {
            // Binary ranges use the primary key even on Android 5. A literal substring scan
            // is only needed when the faster prefix search returns no matches.
            String sql = "SELECT count(DISTINCT s.entry_id) FROM book.search s" + joinSection("s");
            int prefixes = (int) DatabaseUtils.longForQuery(db, sql + PREFIX,
                    new String[]{folded, folded + '\uffff'});
            substring = prefixes == 0 && folded.length() >= 2;
            count = substring ? (int) DatabaseUtils.longForQuery(db, sql + CONTAINS,
                    new String[]{folded}) : prefixes;
        }
    }

    private String joinSection(String alias) {
        if (section == Section.DICTIONARY) return "";
        String table = section == Section.FAVORITES ? "favorites" : "history";
        return " JOIN " + table + " m ON m.entry_id = " + alias + ".entry_id";
    }

    Cursor page(SQLiteDatabase db, int limit, int offset) {
        String take = String.valueOf(limit);
        String skip = String.valueOf(offset);
        if (normalized.isEmpty()) {
            if (section == Section.DICTIONARY) {
                // position is a dense zero-based INTEGER PRIMARY KEY, including after edits.
                return db.rawQuery(UNRANKED + ENTRIES + " WHERE b.position >= ? ORDER BY b.position LIMIT ?",
                        new String[]{skip, take});
            }
            return db.rawQuery(UNRANKED + " FROM "
                            + (section == Section.FAVORITES ? "favorites" : "history") + " m"
                            + " JOIN book.browse b ON b.entry_id = m.entry_id"
                            + " JOIN book.izohli i ON i.id = b.entry_id ORDER BY m.seq DESC LIMIT ? OFFSET ?",
                    new String[]{take, skip});
        }

        // Group aliases before pagination. Rank exact spellings ahead of folded and prefix
        // matches, then break ties by alphabet or list recency. Only fetch this page's text.
        String order = section == Section.DICTIONARY ? "b.position" : "m.seq DESC";
        String sql = COLUMNS + ", b.relevance FROM (SELECT b.entry_id, b.preview, b.position, "
                + (section == Section.DICTIONARY ? "b.position" : "-m.seq") + " AS sort_key, "
                + RANK + " AS relevance FROM book.search s"
                + " JOIN book.browse b ON b.entry_id = s.entry_id" + joinSection("s")
                + (substring ? CONTAINS : PREFIX)
                + " GROUP BY s.entry_id ORDER BY relevance, " + order + " LIMIT ? OFFSET ?) b"
                + " JOIN book.izohli i ON i.id = b.entry_id ORDER BY b.relevance, b.sort_key";
        String[] args = substring
                ? new String[]{normalized, folded, normalized, folded, take, skip}
                : new String[]{normalized, folded, normalized, folded, folded + '\uffff', take, skip};
        return db.rawQuery(sql, args);
    }
}
