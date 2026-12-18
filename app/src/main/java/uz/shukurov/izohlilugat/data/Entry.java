package uz.shukurov.izohlilugat.data;

/** A headword is not unique. Use id for navigation, favorites and history. */
public final class Entry {
    public final long id;
    public final String word;
    public final String snippet;
    /** Empty in lists, populated by getEntry() and randomEntry(). */
    public final String definition;
    public final boolean favorite;

    public Entry(long id, String word, String snippet, String definition, boolean favorite) {
        this.id = id;
        this.word = word;
        this.snippet = snippet;
        this.definition = definition;
        this.favorite = favorite;
    }

    public Entry withFavorite(boolean favorite) {
        return this.favorite == favorite ? this : new Entry(id, word, snippet, definition, favorite);
    }
}
