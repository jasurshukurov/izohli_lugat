package uz.shukurov.izohlilugat.data;

/** A headword is not unique. Use id for navigation, favorites and history. */
public final class Entry {
    /** An exact or apostrophe-free match can come from a headword or an alias. */
    public enum Match { NONE, EXACT, FOLDED }

    public final long id;
    public final String word;
    public final String snippet;
    /** Empty in lists, populated by getEntry() and randomEntry(). */
    public final String definition;
    public final boolean favorite;
    /** The unfiltered dictionary has more than one entry with this exact spelling. */
    public final boolean homonym;
    public final Match match;
    /** UTF-16 offset for an exact phrase. Zero opens the article at the top. */
    public final int phraseStart;

    public Entry(long id, String word, String snippet, String definition, boolean favorite) {
        this(id, word, snippet, definition, favorite, false, Match.NONE, 0);
    }

    Entry(long id, String word, String snippet, String definition, boolean favorite, boolean homonym,
          Match match, int phraseStart) {
        this.id = id;
        this.word = word;
        this.snippet = snippet;
        this.definition = definition;
        this.favorite = favorite;
        this.homonym = homonym;
        this.match = match;
        this.phraseStart = phraseStart;
    }

    public Entry withFavorite(boolean favorite) {
        return this.favorite == favorite ? this
                : new Entry(id, word, snippet, definition, favorite, homonym, match, phraseStart);
    }
}
