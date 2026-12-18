"""Build the app's compact, read-only search index alongside the dictionary.

This module uses only the standard library. The caller owns the transaction.
Keep normalize() in sync with SearchKey.java and SearchKey.swift. The tests
compare keys for the complete dictionary and its alternate spellings.
"""

import csv
from pathlib import Path
import re
import sqlite3
import unicodedata

ALPHABET = "a b d e f g h i j k l m n o p q r s t u v x y z o' g' sh ch ng".split()
_ORDER = {letter: index for index, letter in enumerate(ALPHABET)}
# Restored primary meanings precede rarer senses with the same headword.
_SUPPLEMENT_IDS = range(50001, 51000)
# Some split records were recovered after a much rarer homonym. Stable IDs
# retain old bookmarks. Check the word too, in case a split is ever revised.
with (Path(__file__).parent / "lexicon_data" / "primary.tsv").open(encoding="utf-8") as _file:
    _PRIMARY_SENSES = {row["latin"]: int(row["entry_id"])
                       for row in csv.DictReader(_file, delimiter="\t")}
_APOSTROPHES = "'`´ʻʼʹʽʾʿˈˊˋ‘’‛′‵＇ꞌ\u0312\u0313\u0314"
_INVISIBLE = ("\u00ad\u0307\u034f\u061c\u200b\u200c\u200d\u200e\u200f"
              "\u202a\u202b\u202c\u202d\u202e\u2060\u2066\u2067\u2068\u2069\ufeff")
_DROP_INVISIBLE = str.maketrans("", "", _INVISIBLE)
_DASHES = "‐‑‒–—―−"
_CYRILLIC = dict(zip(
    "абвгдёжзийклмнопрстуфхчшщыэюяўғқҳ",
    "a b v g d yo j z i y k l m n o p r s t u f x ch sh shch i e yu ya o' g' q h".split()
))
_LATIN_VARIANTS = {"ş": "sh", "ç": "ch", "ö": "o'", "ğ": "g'", "ı": "i"}
_VOWELS = "аеёиоуыэюяўaeiouö"
_INTRO = re.compile(r"^\s*(?:\[[^\]]{1,220}\]\s*)?(?:1[.)]?\s+)?")


def normalize(value: str) -> str:
    """Uzbek Latin lookup spelling, retaining distinctions like ot and o‘t."""
    # Pasted formatting can hide the next letter or split a decomposed letter.
    value = unicodedata.normalize("NFC", value.translate(_DROP_INVISIBLE)).lower()
    result = []
    space = False
    previous = ""
    for index, char in enumerate(value):
        if char in _INVISIBLE:
            continue
        if char.isspace() or unicodedata.category(char) == "Cc":
            space = bool(result)
            previous = ""
            continue
        if space:
            result.append(" ")
            space = False
        if char == "е":
            text = "ye" if not previous or previous in _VOWELS + "ъь-" else "e"
        elif char == "ц":
            medial = (index + 1 < len(value) and value[index + 1].isalpha()
                      and value[index + 1] not in _APOSTROPHES)
            text = "ts" if medial and previous and previous in _VOWELS else "s"
        elif char == "ъ":
            cluster = previous and previous not in _VOWELS and index + 1 < len(value)
            text = "" if cluster and value[index + 1] in "еёюя" else "'"
        elif char == "ь":
            text = "y" if value.startswith("о", index + 1) else ""
        elif char in _APOSTROPHES:
            text = "'"
        elif char in _DASHES:
            text = "-"
        elif char in _LATIN_VARIANTS:
            text = _LATIN_VARIANTS[char]
        else:
            text = _CYRILLIC.get(char, char)
        result.append(text)
        previous = char if char not in _DASHES else "-"
    return "".join(result).strip()


def _letters(word):
    """Read O‘, G‘ and digraphs as Uzbek letters, e.g. S before Sh."""
    index = 0
    while index < len(word):
        pair = word[index:index + 2]
        if len(pair) == 2 and pair in _ORDER and not word.startswith("ng'", index):
            yield pair
            index += 2
        else:
            if word[index].isalpha():
                yield word[index]
            index += 1


def _rows(db):
    order = []
    terms = set()
    for entry_id, word, definition in db.execute("SELECT id, latin, latin_def FROM izohli"):
        normalized = normalize(word)
        folded = normalized.replace("'", "")
        letters = list(_letters(normalized))
        if not letters or not folded or not definition.strip():
            raise ValueError(f"Unsearchable entry {entry_id}: {word!r}")
        # Store a one-based SQLite substr() offset instead of copying definitions.
        start = _INTRO.match(definition).end()
        if start >= len(definition):
            start = 0
        sort_key = tuple(_ORDER.get(letter, len(_ORDER)) for letter in letters)
        rank = 1 if entry_id in _SUPPLEMENT_IDS else 2
        if _PRIMARY_SENSES.get(word) == entry_id:
            rank = 0
        order.append((sort_key, normalized, rank,
                      entry_id, letters[0], start + 1))
        terms.add((folded, normalized, entry_id, 1))

    if not order:
        raise ValueError("Empty dictionary")
    browse = [(pos, entry_id, letter, start) for pos, (_, _, _, entry_id, letter, start)
              in enumerate(sorted(order))]
    ids = {row[1] for row in browse}
    for entry_id, alias in db.execute("SELECT entry_id, word FROM alias"):
        if entry_id not in ids:
            raise ValueError(f"Alias points to missing entry {entry_id}")
        # Uppercasing a damaged 2019 spelling can change its characters
        # (the micro sign in Айµай becomes Greek mu). Preserve both keys.
        for normalized in {normalize(alias), normalize(alias.upper())}:
            folded = normalized.replace("'", "")
            if not folded:
                raise ValueError(f"Empty alias for entry {entry_id}")
            if (folded, normalized, entry_id, 1) not in terms:
                terms.add((folded, normalized, entry_id, 0))
    return browse, sorted(terms)


def _phrase_rows(db, terms):
    """Use the same start for the result preview and the passage in the reader."""
    marks = str.maketrans({mark: "'" for mark in _APOSTROPHES})
    rows = {}
    for folded, normalized, entry_id, canonical in terms:
        if canonical or " " not in folded:
            continue
        definition, = db.execute("SELECT latin_def FROM izohli WHERE id=?", (entry_id,)).fetchone()
        # Preserve scalar offsets. Full transliteration can expand one character
        # to several and would select the wrong part of the original definition.
        match = re.search(r"(?<!\w)" + re.escape(normalized) + r"(?!\w)",
                          definition.translate(marks), re.IGNORECASE)
        if not match:
            # Some original OCR spellings exist only for legacy bookmark lookup.
            continue
        key = (folded, entry_id)
        start = match.start() + 1  # SQLite substr uses one-based Unicode character positions.
        if rows.setdefault(key, start) != start:
            raise ValueError(f"Ambiguous phrase position for {entry_id}: {folded}")
    return sorted((key, entry_id, start) for (key, entry_id), start in rows.items())


def build_index(db: sqlite3.Connection):
    """Populate the index once, at build time, even for older Android devices."""
    browse, terms = _rows(db)
    db.execute("DROP TABLE IF EXISTS browse")
    db.execute("DROP TABLE IF EXISTS search")
    db.execute("DROP TABLE IF EXISTS phrase")
    db.execute("""CREATE TABLE browse (
        position INTEGER PRIMARY KEY,
        entry_id INTEGER UNIQUE NOT NULL,
        initial TEXT NOT NULL,
        preview INTEGER NOT NULL
    )""")
    db.execute("""CREATE TABLE search (
        folded TEXT NOT NULL,
        normalized TEXT NOT NULL,
        entry_id INTEGER NOT NULL,
        canonical INTEGER NOT NULL,
        PRIMARY KEY(folded, normalized, entry_id)
    ) WITHOUT ROWID""")
    db.executemany("INSERT INTO browse VALUES (?, ?, ?, ?)", browse)
    db.execute("CREATE INDEX browse_initial ON browse(initial)")
    db.executemany("INSERT INTO search VALUES (?, ?, ?, ?)", terms)
    db.execute("""CREATE TABLE phrase (
        folded TEXT NOT NULL,
        entry_id INTEGER NOT NULL REFERENCES izohli(id),
        preview INTEGER NOT NULL CHECK(preview >= 1),
        PRIMARY KEY(folded, entry_id)
    ) WITHOUT ROWID""")
    db.executemany("INSERT INTO phrase VALUES (?, ?, ?)", _phrase_rows(db, terms))


def validate_index(db: sqlite3.Connection):
    """Check complete coverage, order, preview offsets and exact lookup keys."""
    browse, terms = _rows(db)
    for table, order, expected in (("browse", "position", browse),
                                   ("search", "folded, normalized, entry_id", terms),
                                   ("phrase", "folded, entry_id", _phrase_rows(db, terms))):
        rows = db.execute(f"SELECT * FROM {table} ORDER BY {order}")
        for index, row in enumerate(expected):
            actual = rows.fetchone()
            if actual is None or tuple(actual) != row:
                raise ValueError(f"Stale {table} index at {index}, expected {row!r}")
        if rows.fetchone() is not None:
            raise ValueError(f"Unexpected trailing {table} rows")
