#!/usr/bin/env python3
"""Rebuild or verify the dictionary bundled in the app. See docs/lexicon.md."""

import argparse
import csv
import hashlib
import json
import os
import re
import sqlite3
import subprocess
import tempfile
import unicodedata
from collections import defaultdict
from contextlib import closing
from dataclasses import dataclass, field
from pathlib import Path

if __package__:
    from .lexicon_legacy import legacy_rows
    from .lexicon_text import clean_ocr, legacy_text, spelling, word_counts
    from .search_index import build_index, normalize, validate_index
else:
    from lexicon_legacy import legacy_rows
    from lexicon_text import clean_ocr, legacy_text, spelling, word_counts
    from search_index import build_index, normalize, validate_index


ROOT = Path(__file__).resolve().parents[1]
EDITORIAL = ROOT / "tools/lexicon_data"
ASSET = ROOT / "app/src/main/assets/dictionary.sqlite"
SOURCES = {
    "dictionary.sqlite": (
        "7973945978be05b837f85ec1eb937cfae3cc6d2b",
        "32d12476b389b1125153ee699f7cb0a2448437798bdcb841e302b8fd43f83994",
    ),
    "A.sqlite": (
        "5005d60c4e8ee45d757e432973a088adfc5f7e6a",
        "79d45d35c6b7c0427002c09896f143f15fc3d852d0f85827829af62ef989eb6d",
    ),
}
# These entries appear in the later edition only, even in the A/B/V/G sections.
_LATER_ONLY = {1984, 2573, 3584, 3828, 3829, 3830, 3831, 3832, 3833, 4179, 8428}

# Most of these are author initials wrongly interpreted as new headwords.
# The index is alphabetical, so the rest of the example can be far from its
# source. Restore the original citation and any senses which follow it.
_CONTINUATIONS = {
    5921: (6037, "D."), 6269: (6268, "dog'"), 7218: (7217, "F."),
    8897: (8896, "H."), 9889: (9888, "I."), 11301: (11300, "J."),
    11907: (12898, "K."), 12912: (12911, ""), 13626: (13625, "L."),
    13956: (15474, "M."), 14503: (14502, ""), 16893: (16987, "O."),
    18223: (19136, "P."), 20336: (20335, "Q."), 21859: (21946, "R."),
    22348: (22629, "Sh."), 23193: (24584, ""), 25715: (27375, "T."),
    27877: (27945, "O'."), 29224: (29223, "X."),
}
# Title-page fragments, plus redundant material now present in the complete
# bilmol and ozodlik entries. Aliases below preserve migration where possible.
_REMOVED = {1, 1984, 15677, 16447}
_ALIASES = {
    # Attested participles where a longer heading (e.g. bilganicha) would
    # otherwise hide the verb before fallback suggestions could be shown.
    484: ["aytgan"], 3315: ["bilgan", "bilmadim", "bilmasam"], 4703: ["chiniqqan"],
    16582: ["o‘lgan"], 50269: ["o‘lgan"], 19798: ["qaragan"], 20950: ["qolgan"],
    21539: ["ranjigan"], 24387: ["sudlangan"], 27051: ["turgan"], 27375: ["topgan"],
    # Attested alternate forms and greetings that lead to the same definition.
    326: ["ajdahor"], 577: ["assalomu alaykum", "va alaykum assalom"],
    4669: ["chilton"], 7591: ["fojea"], 8009: ["g‘oyat"], 10899: ["jayron"],
    16878: ["o‘g‘irlik"], 20820: ["qichishish"], 24171: ["sog‘liq"],
    24748: ["sinchiklab"], 24955: ["sovutgich"], 25525: ["echkisoqol"],
    25913: ["tasbih"], 25941: ["tadbiq"], 26063: ["ta’minlash"], 26251: ["tintish"],
    29184: ["xoksor"], 29185: ["xoksorlik"], 50418: ["tasbih"],
    3314: ["b"], 7439: ["fermentlar"], 7498: ["filo-"], 10360: ["in’eksiya", "in’yeksiya"],
    11375: ["juzv"], 12690: ["konfutsiylik"], 14544: ["medalon"],
    13934: ["mayit"],
    15985: ["nevr-", "neyro-"], 17217: ["oktyabr"], 17121: ["n"], 18072: ["pavilon"],
    19113: ["pochtalon"], 23118: ["sad"], 23802: ["sentyabr"], 25771: ["taralabedod"],
    26221: ["timirskilanmoq"], 29883: ["yeyimlik"], 40538: ["zildek"], 50015: ["o'zbekiston"],
    # Printed headwords with optional endings, and alternate forms in the examples.
    1155: ["АРШ(2)"], 1990: ["БАХАЁЛ(ГА)"],
    9031: ["hayfkim"], 9983: ["ilashimlik"], 10208: ["industrlashmoq"],
    11373: ["jujuncha"], 12469: ["kodlashtirish"], 16894: ["obijo‘sh"],
    26305: ["tiriklayin"], 26489: ["tokaygacha"], 28871: ["xaliliy"], 40553: ["jlovchilar"],
    # Printed alternatives that share a heading or a numbered meaning.
    4493: ["changdovul"], 6227: ["dorulfunun"], 9356: ["haqqast rost"],
    15540: ["mushtdek"], 16968: ["obu taom"], 17492: ["opium"],
    18432: ["pasterizatsiya"], 23805: ["senora"], 23992: ["sigaret"], 29037: ["xemo-"],
    # References to expressions defined inside the article, without their own heading.
    2702: ["boy bermoq", "sir boy bermoq"],
    7270: ["falon-pismadon", "falon-piston", "falon-tugun"],
    8852: ["go‘rdami", "go‘rnimi"],
    11300: ["jon saqlamoq", "jondan to‘ymoq", "jonini koyitmoq"],
    11811: ["tinchlik kaptari"], 12898: ["ko‘zingga qara"], 13955: ["maymun yili"],
    17512: ["oppog‘im"], 19408: ["qabilida", "qabilidan"],
    23993: ["sigir yili"], 29989: ["yo pirim"],
    50036: ["qovog‘idan qor yog‘adi"],
    50097: ["xush yoqmoq"], 50290: ["o‘pkasi yo‘q"], 50300: ["qaddini yoy qilmoq"],
    50395: ["tuf deb tugmoq"], 50414: ["kindik qoni to‘kilgan yer"],
    50669: ["shira bog‘lamoq"], 50670: ["shaytonga dars beradi"],
    50673: ["sazosini qaytarmoq"], 50679: ["qildan qiyiq axtarmoq"],
}


@dataclass
class Entry:
    word: str
    text: str
    aliases: set[str] = field(default_factory=set)


def _read(name, columns):
    with (EDITORIAL / name).open(encoding="utf-8", newline="") as stream:
        rows = csv.reader(stream, delimiter="\t", quoting=csv.QUOTE_NONE)
        if next(rows) != columns.split():
            raise ValueError(f"Unexpected columns in {name}")
        for line, row in enumerate(rows, 2):
            if len(row) != len(columns.split()):
                raise ValueError(f"Check {name} line {line}")
            yield row


def _source(path: Path, name: str, cache: Path):
    revision, expected = SOURCES[name]
    if path is None:
        path = cache / name
        with path.open("wb") as out:
            subprocess.run(
                ["git", "show", f"{revision}:app/src/main/assets/{name}"],
                cwd=ROOT, stdout=out, check=True,
            )
    if hashlib.sha256(path.read_bytes()).hexdigest() != expected:
        raise ValueError(f"Unexpected source file: {path}")
    return _open(path)


def _open(path):
    return sqlite3.connect(path.resolve().as_uri() + "?mode=ro", uri=True)


def _legacy_key(word):
    # Only used to pair the same entry across two editions. Never a lookup key.
    return re.sub("[’‘ ' -]", "", word).replace("ts", "s").replace("ye", "e")


def _restore_legacy(raw, legacy):
    restored, pairs = {}, {}
    by_key = defaultdict(list)
    earlier = {}
    for j, word, text, aliases in legacy_rows(legacy):
        by_key[_legacy_key(word)].append(j)
        earlier[j] = Entry(word, legacy_text(text), set(aliases))

    # Never resolve an ambiguous name or homonym by position alone.
    for i, j, old, new in _read("legacy.tsv", "latin_id legacy_id before after"):
        i, j = int(i), int(j)
        if raw[i][0] != old or earlier[j].word != new or i in pairs:
            raise ValueError(f"Stale manual alignment at {i}/{j}")
        pairs[i] = j

    for i, (word, _) in raw.items():
        if i in _LATER_ONLY or not (3 <= i <= 4210 or 8091 <= i <= 8874 or 28326 <= i <= 28787):
            continue
        if i in pairs:
            j = pairs.pop(i)
        else:
            j, = by_key[_legacy_key(word)]
        entry = earlier.pop(j)
        entry.aliases.add(word)
        restored[i] = entry

    if pairs or len(restored) != 5443:
        raise ValueError("Unexpected legacy alignment")
    # These two earlier rows contain a broken etymology only. Retain their
    # Cyrillic spellings on the corresponding complete definitions instead.
    redirects = {50012: earlier.pop(2246).aliases, 8428: earlier.pop(5310).aliases}
    for j, entry in earlier.items():
        restored[32000 + j] = entry
    # These affix heads were split from the leading hyphen in the older
    # source. The term gemato- names the same combining form as gemo-.
    for i in (138, 3188, 36757, 37181):
        entry = restored[i]
        entry.aliases.add(entry.word)
        entry.word += "-"
        entry.text = entry.text.removeprefix("- ").removeprefix("gemato- ").replace("[ ", "[")
    restored[37181].aliases.add("gemato-")
    for i, alternative in {
        1683: "bakrabaliq", 2500: "birrov", 3985: "barahman", 3987: "barahmanzoda",
        8658: "gubernya", 34367: "bedanamoshak",
    }.items():
        entry = restored[i]
        entry.aliases.add(alternative)
        entry.text = entry.text.removeprefix(alternative + " ")
    return restored, redirects


def _split_headings(raw, entries):
    grouped = defaultdict(list)
    for parent, offset, marker, new_id, word in _read(
        "splits.tsv", "parent_id offset marker new_id latin",
    ):
        grouped[int(parent)].append((int(offset), marker, int(new_id), word))
    for parent, splits in grouped.items():
        word, text = raw[parent]
        for start, marker, new_id, name in sorted(splits, reverse=True):
            if not text.startswith(marker, start) or new_id in entries or new_id in raw:
                raise ValueError(f"Stale embedded heading at {parent}:{start}")
            entries[new_id] = Entry(name, text[start + len(marker):].strip(" :"))
            left = text[:start].rstrip()
            text = re.sub(r"\n[ \t]*[-–—=.,:\"\s]*$", "", left)
        raw[parent] = (word, text)


def _restore_page_order(raw):
    # Several 50-page runs were scanned out of sequence. At each boundary
    # the OCR row owns its opening and a different article owns the tail.
    # Check BOTH edges, including empty footers, before moving any text.
    # Each tuple lists the row, last words, page header, first words after
    # the header, intended recipient and joiner (no space inside a word).
    boundaries = (
        (20239, "qimmatsirab olmadi.", "345 o'sha", "zaladi. Go'riston", 21119, ""),
        (20636, "hol-jonimga qo'ymasdi.", "295 5).", "", 20239, ""),
        (21119, "qirtishlab to", "395 ur", "Ko'nglimda, bola-chaqalik", 20636, " "),
        (24110, "tekis yuzada.. harakat", "557", "inson xususiy mulkdan", 25114, " "),
        (24650, "muomalaligini buxorolik", "507", "lanishi bilan boshqa", 24110, ""),
        (25114, "shi Sotsializmda", "", "larning nozik gapligi", 24650, ""),
        (26149, "tilga olinadi", "89 5)", "ko'rayotgandek, unga", 26952, " "),
        (26523, "chamadonni tashlab", "39 9252", "gan bo'ldi. O. Mo'minov", 26149, ""),
        (26952, "hamsuhbatini birinchi marta", "189 5).", "", 27722, ""),
        (27305, "yo'l bo'yidagi kattakon", "739", "yuborayozdim.", 26523, " "),
        (27722, "qizil olmar.", "299 uz.", "to'ngakda o'tirgan", 27305, " "),
    )
    beginnings, endings = {}, {}
    for i, suffix, header, prefix, target, joiner in boundaries:
        start, cut, rest = raw[i][1].partition("\f")
        start, rest = start.rstrip(), rest.lstrip()
        tail = rest[len(header):].lstrip()
        if (not cut or "\f" in rest or not start.endswith(suffix) or not rest.startswith(header)
                or (not tail.startswith(prefix) if prefix else bool(tail))
                or i in beginnings or target in endings):
            raise ValueError(f"Unexpected page boundary at {i}")
        beginnings[i] = start
        endings[target] = joiner + tail
    if beginnings.keys() != endings.keys():
        raise ValueError("Unpaired page boundaries")
    for i in beginnings:
        raw[i] = raw[i][0], beginnings[i] + endings[i]


def _restore_ocr(raw, restored):
    counts = word_counts(text for _, text in raw.values())
    entries = {}
    _restore_page_order(raw)
    _split_headings(raw, entries)
    for source, (parent, initials) in _CONTINUATIONS.items():
        word, text = raw[parent]
        part = raw[source][1]
        if source == 12912:
            # A damaged example before the second complete illustration.
            part = part[part.index("Kuzov to'la"):]
        if source == 23193:
            text = " (r. suxoy — quruq, qurigan, qotib qolgan)"
            part = part.split(")", 1)[1]
        raw[parent] = (word, " ".join([text.strip(), initials, part.strip()]))
    for i, (word, text) in raw.items():
        if i not in restored and i not in _CONTINUATIONS and i not in _REMOVED:
            entries[i] = Entry(spelling(word), text, {word})
    for source, (parent, _) in _CONTINUATIONS.items():
        entries[parent].aliases.add(raw[source][0])
    for i, before, after in _read("headwords.tsv", "entry_id before after"):
        i = int(i)
        if raw[i][0] != before or entries[i].word != spelling(before):
            raise ValueError(f"Stale spelling edit at {i}")
        entries[i].word = after

    # OCR cut some headwords at internal punctuation or stored part of the
    # heading on the following line. Keep the complete spelling on its own.
    for i, piece in {
        6746: "(O)PAYVANDChI", 7498: "FILO-", 9955: "YuZLAMAChI", 9983: "(K)",
        10208: "(IYa)LAShMOQ", 11375: "JUZV", 12469: "(TIRISh)", 12690: "(ChI)LIK",
        15932: "NAMO", 15985: "NEVR(O)-, NEYRO-", 17623: "ORFO-", 17630: "ORTO-",
        19437: "QAVAT", 20145: "QIYMA:", 21348: "MOQ", 23118: "(D)",
        25771: "(L)ABEDOD", 26221: "(R)SKILANMOQ", 26305: "(IN)", 26889: "TETRA-", 28871: "(Y)",
        29883: "MLIK", 30046: "QISh",
    }.items():
        text = entries[i].text.lstrip()
        if not text.startswith(piece):
            raise ValueError(f"Stale continuation at {i}")
        entries[i].text = text[len(piece):]
    # Small passages checked against the original spelling and examples.
    # Use the literal old text as a guard against stale or misapplied edits.
    for i, before, after in _read("passages.tsv", "entry_id before after"):
        entry = entries[int(i)]
        before = before.replace(r"\n", "\n").replace(r"\f", "\f")
        after = "" if after == r"\N" else after.replace(r"\s", " ")
        after = after.replace(r"\n", "\n").replace(r"\f", "\f")
        if not before or before not in entry.text:
            raise ValueError(f"Stale passage at {i}: {before}")
        entry.text = entry.text.replace(before, after)
    for i, entry in entries.items():
        entry.text = clean_ocr(entry.text, counts, i)
    return entries


def apply_readings(entries, changes):
    """Apply individually checked passages in normalized display text, including legacy rows."""
    for entry_id, word, before, after in changes:
        entry = entries[int(entry_id)]
        before = before.replace(r"\n", "\n")
        after = after.replace(r"\n", "\n")
        if (entry.word != word or not before or not after or before == after
                or entry.text.count(before) != 1):
            raise ValueError(f"Stale or ambiguous reading at {entry_id}: {before}")
        entry.text = entry.text.replace(before, after, 1)


def _supplements():
    for i, word, text, url in _read("supplements.tsv", "entry_id latin latin_def source"):
        yield int(i), word, text.replace(r"\n", "\n"), url


def format_dialogue(text):
    """Space dialogue dashes without changing affixes, ranges or etymologies."""
    note = _NOTE.match(text)
    start = note.end() if note else 0
    body = text[start:]
    # A new speaker follows a complete sentence or a bracketed speaker label.
    body = re.sub(r"(?m)(?:^|(?<=[.!?;:…)\]] ))[-–—] *(?=[A-Z])", "— ", body)
    # An attribution may interrupt a sentence. Keep attached suffixes such
    # as the -sa in "agar, -sa" distinct from this punctuation.
    body = re.sub(r"(?<=[,!?…]) *(?:[–—] *|- +)(?=[a-zA-Z(])", " — ", body)
    body = re.sub(r"(?<=[.:])[–—] *(?=[A-Z])", " — ", body)
    return text[:start] + body


def recover(source, legacy):
    raw = {i: (w, d) for i, w, d in source.execute(
        "SELECT id, latin, latin_def FROM izohli ORDER BY id"
    )}
    entries, redirects = _restore_legacy(raw, legacy)
    entries.update(_restore_ocr(raw, entries))
    # These headings were checked individually. Number the existing senses
    # in reading order without guessing any additional definition.
    number = re.compile(r"(?m)^(\d{1,2})\.(?= )")
    for i, word, expected in _read("senses.tsv", "entry_id latin before"):
        entry = entries[int(i)]
        note, _, body = entry.text.partition("] ") if entry.text.startswith("[") else ("", "", entry.text)
        if word != entry.word or number.findall(body) != expected.split(","):
            raise ValueError(f"Stale sense markers for {word}: {number.findall(body)}")
        sequence = iter(range(1, len(expected.split(",")) + 1))
        body = number.sub(lambda _: f"{next(sequence)}.", body)
        entry.text = (note + "] " if note else "") + body
    for i, word, text, source_url in _supplements():
        if i in entries or not 50001 <= i <= 50999 or not source_url.startswith("https://"):
            raise ValueError(f"Invalid supplement {i}")
        entries[i] = Entry(word, text)
    for source_aliases in (_ALIASES, redirects):
        for i, names in source_aliases.items():
            entries[i].aliases.update(names)
    apply_readings(entries, _read("readings.tsv", "entry_id latin before after"))
    for entry in entries.values():
        entry.text = format_dialogue(entry.text)

    # Existing bookmarks used a literal headword. Check the two complete
    # vocabularies, including the original Cyrillic and OCR spellings.
    available = {entry.word for entry in entries.values()}
    available.update(alias for entry in entries.values() for alias in entry.aliases)
    missing = {word for (word,) in legacy.execute("SELECT word FROM dictionary")}
    # The isolated name "alisher" in row 1 was the first word of a title page.
    missing.update(word for (word,) in source.execute("SELECT latin FROM izohli WHERE id != 1"))
    missing.difference_update(available)
    if missing:
        raise ValueError(f"Unreachable original spellings: {sorted(missing)}")
    return entries


def serialize(db, entries):
    db.execute("PRAGMA user_version=1")
    db.execute("""CREATE TABLE izohli (
        id INTEGER PRIMARY KEY, latin TEXT NOT NULL, latin_def TEXT NOT NULL
    )""")
    db.execute("""CREATE TABLE alias (
        entry_id INTEGER NOT NULL REFERENCES izohli(id), word TEXT NOT NULL,
        PRIMARY KEY(entry_id, word)
    ) WITHOUT ROWID""")
    db.executemany("INSERT INTO izohli VALUES (?, ?, ?)", (
        (i, entry.word, entry.text) for i, entry in sorted(entries.items())
    ))
    db.executemany("INSERT INTO alias VALUES (?, ?)", (
        (i, alias) for i, entry in sorted(entries.items())
        for alias in sorted(entry.aliases - {entry.word})
    ))
    build_index(db)


_NOTE = re.compile(r"^\[[^\]\n]{1,220}\] (?=\S)")
# Keep the same printed grammatical prefixes as both DefinitionText readers.
_LABEL = (r"(?:(?:[a-z‘’]{1,9}\.){1,2}|[1-3]-sh\.|ot,?|son"
          r"|kam qo‘ll\.|dona son|\([^()\n]{1,110}\))")
_SENSE = re.compile(r"^(?:" + _LABEL + r" ){0,5}([1-9][0-9]?)[.)](?= )", re.M)
_UNPUNCTUATED_SENSE = re.compile(r"^(?:" + _LABEL + r" ){0,5}1 [A-Z][a-z]", re.M)
_BAD_LAYOUT = re.compile(
    r"""[\x00-\x09\x0b-\x1f\x7f-\x9f\u00ad\u200b\ufeff\ufffd'"]|[‘’]{2}|\(\)|"""
    r"\n{3,}|(?<!\n)\n(?!\n)| \n|\n |  |%n|\\|"
    r"[:;]{2}|[.!?…»”] [a-z]\n\n|(?<=[a-z‘’])\)[12](?=[ ,.;:!?])|"
    r"[–—]{2}|[-–—]{5,}|(?m:^[-–—]{2,}$|^[1-9]\d?(?:[:;] |…)|\. ?[-–—,;:]+$)|"
    r"(?<![oOgG])‘|[oOgG]’|\bY3M|\bYTA\b|O.zbek tilining izohli lu.ati"
)
_SUBPOINT = re.compile(r"\b(?:[1-9]\d?|[abvdgej])$")
_QUOTE_PAIRS = {"»": "«", "”": "“"}


def validate_entry(i, word, text):
    if (not word or not re.fullmatch("[a-zA-Z‘’ -]+", word) or word != word.strip()
            or not re.search("[a-zA-Z]", word) or "  " in word
            or re.search("(?<![oOgG])‘|[‘’]{2}", word) or not normalize(word)):
        raise ValueError(f"Invalid headword {i}: {word!r}")
    if not text or not text.strip():
        raise ValueError(f"Missing explanation for {i}: {word}")
    if text != text.strip() or text[-1] not in ".!?…»”" or _BAD_LAYOUT.search(text):
        raise ValueError(f"Broken formatting at {i}: {word}")
    if unicodedata.normalize("NFC", word + text) != word + text:
        raise ValueError(f"Unexpected Unicode at {i}")
    if text.startswith("["):
        note = _NOTE.match(text)
        if not note or note[0].count("(") != note[0].count(")"):
            raise ValueError(f"Broken opening note at {i}: {word}")
    if "(" in text or ")" in text:
        depth = 0
        for match in re.finditer(r"[()]|\n\n", text):
            if match[0] == "(":
                depth += 1
            elif match[0] == "\n\n":
                if depth:
                    raise ValueError(f"Parenthesis crosses paragraphs at {i}: {word}")
            elif depth:
                depth -= 1
            elif not _SUBPOINT.search(text, max(0, match.start() - 3), match.start()):
                raise ValueError(f"Unexpected closing parenthesis at {i}: {word}")
        if depth:
            raise ValueError(f"Unclosed parenthesis at {i}: {word}")
    quotes = []
    for mark in re.findall("[«»“”]", text):
        if mark in "«“":
            quotes.append(mark)
        elif not quotes or quotes.pop() != _QUOTE_PAIRS[mark]:
            raise ValueError(f"Mismatched quotation marks at {i}: {word}")
    if quotes:
        raise ValueError(f"Unclosed quotation marks at {i}: {word}")
    body = _NOTE.sub("", text)
    if not re.search("[a-zA-Z]", body):
        raise ValueError(f"Missing explanation after note at {i}: {word}")
    if _UNPUNCTUATED_SENSE.search(body):
        raise ValueError(f"Unpunctuated sense marker at {i}: {word}")
    markers = []
    for match in _SENSE.finditer(body):
        # The two line feeds between paragraphs follow the last printed character.
        if match.start() and body[match.start() - 3] not in ".!?…»”":
            raise ValueError(f"Unfinished paragraph before sense at {i}: {word}")
        markers.append(int(match[1]))
    if len(markers) == 1:
        raise ValueError(f"Isolated sense marker at {i}: {word}")
    if markers and markers != list(range(1, len(markers) + 1)):
        raise ValueError(f"Non-consecutive sense markers at {i}: {word} {markers}")


def validate_references(rows, aliases=()):
    """Check complete redirects and single-word pointers inside longer articles."""
    pointer = r"(?:q|ayn)\. ([a-zA-Z‘’\-]+)(?: [IVX]{1,5})?(?: [1-9]\d?(?:[–-][1-9]\d?)?)?"
    simple = re.compile(r"(?:[a-z‘’]{1,7}\. ){0,6}" + pointer + r"\.")
    inline = re.compile(r"(?<![\w‘’])" + pointer
                        + r"( [1-9]\d?)?(?=[.,;:!?»”)]| \(yana q\. |\n\n|$)")
    broken = re.compile(r"(?<![\w‘’])(?:q|ayn)\.(?:\n\n| (?:q|ayn)\. )")
    known = set()
    pending = {}
    embedded = {}
    for i, word, text in rows:
        body = _NOTE.sub("", text)
        if broken.search(body):
            raise ValueError(f"Broken reference at {i}: {word}")
        redirect = simple.fullmatch(body)
        if redirect:
            pending[i] = (word.lower(), redirect[1].lower())
        else:
            known.add(word.lower())
            for match in inline.finditer(body):
                # These identify agriculture and the genitive case.
                if match[0] in ("q. x", "q. k") and body[match.end():].startswith("."):
                    continue
                # Printed I 3 was sometimes scanned as two Arabic numbers.
                if match[2]:
                    raise ValueError(f"Malformed reference at {i}: {match[0]}")
                embedded.setdefault(match[1].lower(), i)
    # An entry can point through another reference. One complete homonym
    # provides a target even when other entries with that name are aliases.
    while pending:
        reachable = [i for i, (_, target) in pending.items() if target in known]
        if not reachable:
            raise ValueError(f"Missing or circular cross-references: {pending}")
        for i in reachable:
            word, _ = pending.pop(i)
            known.add(word)
    # Phrases defined inside a longer article may have an indexed alias.
    # An alias alone must never hide a missing or circular complete redirect.
    known.update(alias.lower() for alias in aliases)
    missing = {target: i for target, i in embedded.items() if target not in known}
    if missing:
        raise ValueError(f"Missing inline cross-references (target to entry ID): {missing}")


def _validate_coverage(db):
    headings = dict(db.execute("SELECT id, latin FROM izohli"))
    expected = set(range(1, 31127)) - _REMOVED - set(_CONTINUATIONS)
    legacy = {i for i in headings if 32000 < i <= 37789}
    if len(legacy) != 340:
        raise ValueError(f"Expected 340 recovered earlier entries, found {len(legacy)}")
    expected.update(legacy)
    for i, _, after in _read("headwords.tsv", "entry_id before after"):
        if headings.get(int(i)) != after:
            raise ValueError(f"Stale headword {i}: {after}")
    for _, _, _, i, word in _read("splits.tsv", "parent_id offset marker new_id latin"):
        if not 40001 <= int(i) < 50000 or int(i) in expected or headings.get(int(i)) != word:
            raise ValueError(f"Missing or stale split {i}: {word}")
        expected.add(int(i))
    for i, word, text, _ in _supplements():
        found = db.execute("SELECT latin_def FROM izohli WHERE id=?", (i,)).fetchone()
        if i in expected or headings.get(i) != word or not found or found[0] != text:
            raise ValueError(f"Missing or stale supplement {i}: {word}")
        expected.add(i)
    for i, word in _read("primary.tsv", "entry_id latin"):
        if headings.get(int(i)) != word:
            raise ValueError(f"Priority refers to missing headword {i}: {word}")
    if expected != set(headings):
        raise ValueError(f"Unexpected or missing entry IDs: {sorted(expected ^ set(headings))[:20]}")


def validate(db):
    if db.execute("PRAGMA user_version").fetchone()[0] != 1:
        raise ValueError("Expected dictionary schema version 1")
    if [row[0] for row in db.execute("PRAGMA integrity_check")] != ["ok"]:
        raise ValueError("SQLite integrity check failed")
    if db.execute("PRAGMA foreign_key_check").fetchone():
        raise ValueError("Broken alias link")
    _validate_coverage(db)
    validate_references(db.execute("SELECT id, latin, latin_def FROM izohli ORDER BY id"),
                        (word for word, in db.execute("SELECT word FROM alias")))
    digest = hashlib.sha256()
    seen = set()
    total = 0
    for i, word, text in db.execute("SELECT id, latin, latin_def FROM izohli ORDER BY id"):
        validate_entry(i, word, text)
        if (word, text) in seen:
            raise ValueError(f"Duplicate explanation at {i}: {word}")
        seen.add((word, text))
        digest.update(json.dumps([i, word, text], ensure_ascii=False).encode("utf-8") + b"\n")
        total += 1
    aliases = 0
    for row in db.execute("SELECT entry_id, word FROM alias ORDER BY entry_id, word"):
        digest.update(json.dumps(tuple(row), ensure_ascii=False).encode("utf-8") + b"\n")
        aliases += 1
    validate_index(db)
    return {"entries": total, "aliases": aliases, "sha256": digest.hexdigest()}


def build(args):
    with tempfile.TemporaryDirectory() as workdir:
        cache = Path(workdir)
        with closing(_source(args.source, "dictionary.sqlite", cache)) as source:
            with closing(_source(args.legacy, "A.sqlite", cache)) as legacy:
                entries = recover(source, legacy)
    # Build on the destination filesystem. Never replace a working bundle
    # until all integrity, entry and index checks have succeeded.
    with tempfile.TemporaryDirectory(dir=args.asset.parent) as workdir:
        path = Path(workdir) / "dictionary.sqlite"
        with closing(sqlite3.connect(path)) as db:
            with db:
                serialize(db, entries)
        with closing(_open(path)) as db:
            result = validate(db)
        os.replace(path, args.asset)
    return result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--build", action="store_true", help="Rebuild from the pinned Git blobs")
    mode.add_argument("--verify-sources", action="store_true",
                      help="Compare every entry and alias with a temporary rebuild")
    parser.add_argument("--source", type=Path, help="Optional local copy of the original dictionary.sqlite")
    parser.add_argument("--legacy", type=Path, help="Optional local copy of the original A.sqlite")
    parser.add_argument("--asset", type=Path, default=ASSET, help="Bundle to build or verify")
    args = parser.parse_args()
    if args.build:
        result = build(args)
    else:
        with closing(_open(args.asset)) as db:
            result = validate(db)
        if args.verify_sources:
            with tempfile.TemporaryDirectory() as workdir:
                args.asset = Path(workdir) / "check.sqlite"
                if result != build(args):
                    raise ValueError("Asset differs from the pinned sources and editorial files")
    print(json.dumps(result, indent=2))


if __name__ == "__main__":
    main()
