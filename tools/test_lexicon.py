"""Run with python3 -m unittest discover -s tools -p 'test_lexicon*.py'."""

from collections import Counter
from contextlib import closing
from pathlib import Path
import sqlite3
import tempfile
import unittest

if __package__:
    from . import lexicon
    from .lexicon_corrections import fix_words
    from .lexicon_legacy import convert, transliterate
    from .lexicon_text import clean_ocr, legacy_text, spelling
else:
    import lexicon
    from lexicon_corrections import fix_words
    from lexicon_legacy import convert, transliterate
    from lexicon_text import clean_ocr, legacy_text, spelling


class EditorialTest(unittest.TestCase):
    def test_source_apostrophes(self):
        self.assertEqual(spelling("o'zbek g'alla ma‘no e‘lon"), "o‘zbek g‘alla ma’no e’lon")

    def test_context_sensitive_cyrillic(self):
        for word, expected in {
            "Ер": "Yer", "МЕЪЁР": "ME’YOR", "объект": "obyekt",
            "съезд": "syezd", "цирк": "sirk", "абзац": "abzas",
            "конституция": "konstitutsiya", "дўст": "do‘st", "шеър": "she’r",
            "судья": "sudya", "батальон": "batalyon", "поезд": "poyezd",
        }.items():
            with self.subTest(word=word):
                self.assertEqual(transliterate(word), expected)
        self.assertEqual(convert("эчки 6ўлиб"), "echki bo‘lib")
        self.assertEqual(convert("6 киши"), "6 kishi")

    def test_page_breaks_and_dates(self):
        counts = Counter({"kitob": 8, "ki": 5})
        self.assertEqual(clean_ocr("Ki\n\f\nZAR 340\n\ntob o'qimoq.", counts), "Kitob o‘qimoq.")
        self.assertEqual(clean_ocr("Yangi\n\f\nZAR 340\n\nkitob.", counts), "Yangi kitob.")
        self.assertEqual(clean_ocr("1991-yil 1 sentyabr‘.", counts), "1991-yil 1 sentabr.")
        self.assertEqual(clean_ocr("So'z.\n\n20 – O'zbek tilining izohli lug'ati\n\nMisol.", counts),
                         "So‘z.\n\nMisol.")

    def test_origins_senses_and_examples(self):
        self.assertEqual(clean_ocr("(a. 51 – ilm) 1 Bilim. shsh Ilm ol.\n\n2 Fan.", Counter()),
                         "[a. – ilm] 1. Bilim. Ilm ol.\n\n2. Fan.")
        self.assertEqual(legacy_text(" 1) [a. – ilm] Bilim.%n 2) Fan."),
                         "[a. – ilm] 1. Bilim.\n\n2. Fan.")
        self.assertEqual(clean_ocr("Til.\n\n2 So'z.\n\n8 Gap.\n\n4 Matn.", Counter()),
                         "1. Til.\n\n2. So‘z.\n\n3. Gap.\n\n4. Matn.")
        self.assertEqual(clean_ocr("q. kitob 1.", Counter()), "q. kitob 1.")

    def test_spelling_does_not_overwrite_other_words(self):
        self.assertEqual(fix_words("Aks ettirmoq. Etimologiya. Etim bola. Etti kun."),
                         "Aks ettirmoq. Etimologiya. Yetim bola. Yetti kun.")
        self.assertEqual(fix_words("Bu erda engil-bosh, engil kiyim va chang-chung."),
                         "Bu yerda engil-bosh, yengil kiyim va chang-chung.")
        self.assertEqual(fix_words("U aytadi. kYoshliko. «YTA». «Y3MD»."),
                         "U aytadi. «Yoshlik». «O‘TA». «O‘zME».")
        self.assertEqual(fix_words("4 Harorati, qo‘ri ketgan."), "4 Harorati, qo‘ri ketgan.")
        self.assertEqual(fix_words("xeli-xeshim"), "xeli-xeshim")

    def test_bad_data_is_rejected(self):
        for word, text in (
            ("", "Misol."), ("so'z", "Misol."), ("soz2", "Misol."),
            ("so‘z", ""), ("so‘z", "Yomon  oraliq."), ("so‘z", "Sahifa\f"),
            ("so‘z", "[a. – til]"), ("so‘z", "1. Bir.\n\n3. Uch."),
            ("so‘z", "[a. – til] 1. Bir.\n\n2. Ikki.\n\n2. Ikki."),
            ("so‘z", "So’z va misol."), ("so‘z", "[f. – (misol] So‘z."),
            ("so‘z", "«Yoshlik."), ("so‘z", "»Yoshlik«."),
            ("so‘z", "So‘z (misol."), ("so‘z", "So‘z misol)."),
            ("so‘z", "So‘z () misol."), ("so‘z", 'So‘z "misol."'),
            ("so‘z", "Ma’’no."), ("so‘z", "O‘‘zak."),
        ):
            with self.subTest(word=word, text=text):
                with self.assertRaises(ValueError):
                    lexicon.validate_entry(3, word, text)
        lexicon.validate_entry(3, "so‘z", "[a. – til] 1. Bir.\n\n2. Ikki.")
        lexicon.validate_entry(3, "so‘z", "Ma’nolar 1) bir (misol); 2) ikki.")
        lexicon.validate_entry(3, "so‘z", "Ma’nolar a) bir; b) ikki; v) uch.")

    def test_cross_references_need_a_reachable_definition(self):
        links = [(1, "a", "q. b."), (2, "b", "ayn. d.")]
        with self.assertRaises(ValueError):
            lexicon.validate_references(links)
        with self.assertRaises(ValueError):
            lexicon.validate_references(links + [(3, "d", "q. a.")])
        lexicon.validate_references(links + [(3, "d", "q. a."), (4, "d", "Izoh.")])

    def test_readings_require_the_right_heading_and_one_exact_match(self):
        change = ("10", "kitob", "Xato.", "Tuzatish.")
        for word, text in (("kotib", "Xato."), ("kitob", "Tuzatilgan."),
                           ("kitob", "Xato. Xato.")):
            with self.subTest(word=word, text=text):
                row = lexicon.Entry(word, text)
                with self.assertRaisesRegex(ValueError, "Stale or ambiguous reading"):
                    lexicon.apply_readings({10: row}, [change])
                self.assertEqual(row.text, text)
        row = lexicon.Entry("kitob", "Xato. Ikkinchi gap.")
        lexicon.apply_readings({10: row}, [change, ("10", "kitob", ". Ikkinchi", r".\n\nIkkinchi")])
        self.assertEqual(row.text, "Tuzatish.\n\nIkkinchi gap.")

    def test_unexpected_source_is_rejected(self):
        with tempfile.TemporaryDirectory() as temp:
            directory = Path(temp)
            bad = directory / "unexpected.sqlite"
            bad.write_bytes(b"not a dictionary")
            with self.assertRaisesRegex(ValueError, "Unexpected source file"):
                lexicon._source(bad, "A.sqlite", directory)


class BundleTest(unittest.TestCase):
    def setUp(self):
        self.db = lexicon._open(lexicon.ASSET)
        self.addCleanup(self.db.close)

    def test_full_coverage_and_index(self):
        summary = lexicon.validate(self.db)
        self.assertGreaterEqual(summary["entries"], 32000)
        self.assertGreaterEqual(summary["aliases"], 12000)
        self.assertEqual(len(summary["sha256"]), 64)
        self.assertIsNone(self.db.execute("SELECT 1 FROM izohli WHERE id IN (1, 16447)").fetchone())

    def test_equal_spellings_are_adjacent_in_the_full_book(self):
        # The Android reader checks neighbors by position for its spoken and compact labels.
        disjoint = self.db.execute(
            "SELECT i.latin FROM browse b JOIN izohli i ON i.id=b.entry_id "
            "GROUP BY i.latin HAVING max(b.position)-min(b.position)+1 != count(*)"
        ).fetchall()
        self.assertEqual([], disjoint)

    def test_migration_and_spelling(self):
        for i, original, displayed in (
            (13755, "lukeat", "lug‘at"), (12898, "kuz", "ko‘z"), (6436, "dust", "do‘st"),
            (50012, "БАҲОДИР", "bahodir"), (50015, "o'zbekiston", "O‘zbekiston"),
            (10360, "in’eksiya", "inyeksiya"), (9326, "haqq", "haq"),
            (22741, "shovqin", "shovqin-suron"),
            (13934, "may", "mayyit"), (13934, "mayit", "mayyit"),
            (9068, "hali", "halp"), (40538, "zildek", "zilday"),
        ):
            with self.subTest(original=original):
                self.assertEqual((displayed,), self.db.execute(
                    "SELECT i.latin FROM alias a JOIN izohli i ON i.id = a.entry_id "
                    "WHERE i.id=? AND a.word=?", (i, original)).fetchone())

    def test_alternate_spellings_and_common_phrases(self):
        # These terms have no separate headword. An exact alias must win
        # over an unrelated word with the same apostrophe-free spelling.
        for query, expected in (
            ("sog‘liq", [24171]), ("соғлиқ", [24171]), ("SOGLIQ", [24171]),
            ("oʻgʻirlik", [16878, 18019]), ("ўғирлик", [16878, 18019]),
            ("og‘irlik", [18019, 16878]), ("оғирлик", [18019, 16878]),
            ("assalomu alaykum", [577]), ("ва алайкум ассалом", [577]),
            ("jayron", [10899]), ("tasbih", [50418, 25913]),
        ):
            with self.subTest(query=query):
                key = lexicon.normalize(query)
                matches = self.db.execute(
                    "SELECT s.entry_id FROM search s JOIN browse b ON b.entry_id=s.entry_id "
                    "WHERE s.folded=? GROUP BY s.entry_id "
                    "ORDER BY max(2 * (s.normalized=?) + s.canonical) DESC, b.position",
                    (key.replace("'", ""), key),
                )
                self.assertEqual(expected, [row[0] for row in matches])

    def test_repaired_opening_examples_in_search_previews(self):
        for entry_id, fragment in (
            (24171, "Sog‘-salomat"), (14345, "Maxsus topshiriq. Maxsus komissiya."),
            (16096, "Otingiz nima?"), (16515, "Ko‘p o‘yla, oz so‘zla."),
            (27170, "Yerdan chiqdimi"), (27531, "Avtomobil transporti."),
        ):
            with self.subTest(entry_id=entry_id):
                (preview,) = self.db.execute(
                    "SELECT substr(i.latin_def, b.preview, 141) FROM browse b "
                    "JOIN izohli i ON i.id=b.entry_id WHERE b.entry_id=?", (entry_id,)
                ).fetchone()
                self.assertIn(fragment, preview)

    def test_meanings_and_ranking(self):
        for word, expected in {
            "ota": "farzand", "ot": "Minish", "o‘t": "Yonish",
            "kuz": "qishdan", "ko‘z": "ko‘rish", "do‘st": "Qarashlari",
            "osh": "ovqat", "ko‘l": "suv", "maktab": "savod",
            "lug‘at": "so‘zlarni", "va": "bog‘lash", "gul": "chechak",
            "shovqin": "eshitiladigan", "ustunlik": "Yuqori",
            "may": "beshinchi oy",
            "pul": "almashuv vositasi", "og‘iz": "Ovqatni chaynash",
            "rasm": "tasviri", "chipta": "Poyezd", "ism": "Shaxsiy nom",
            "ma’ramoq": "Qo‘y ma’radi", "tuxum": "Urg‘ochi parranda",
            "o‘nlab": "Sanog‘i", "she’rxon": "yoddan", "o‘qishli": "Ravon",
            "qalay": "Qanday", "to‘p": "koptok", "halp": "Jon halpida",
        }.items():
            with self.subTest(word=word):
                (first,) = self.db.execute(
                    "SELECT i.latin_def FROM browse b JOIN izohli i ON i.id = b.entry_id "
                    "WHERE i.latin=? ORDER BY b.position LIMIT 1", (word,)).fetchone()
                self.assertIn(expected, first)
        self.assertEqual(3, self.db.execute(
            "SELECT count(*) FROM izohli WHERE latin='o‘t'").fetchone()[0])

    def test_recovered_headings_and_homonyms(self):
        for entry_id, word, fragment in (
                (40550, "kuymanmoq", "kuymalanmoq"),
                (40551, "-oq", "keliboq"),
                (40552, "jayb", "Cho‘ntak, hamyon"),
                (19301, "pul", "ko‘prik"),
                (50491, "pul", "mayda pul"),
                (50492, "pul", "mablag‘")):
            with self.subTest(entry_id=entry_id):
                heading, text = self.db.execute(
                    "SELECT latin, latin_def FROM izohli WHERE id=?", (entry_id,)).fetchone()
                self.assertEqual(heading, word)
                self.assertIn(fragment, text)
        self.assertNotIn("jaybiga", self.db.execute(
            "SELECT latin_def FROM izohli WHERE id=10895").fetchone()[0])

    def test_examples_follow_their_articles_after_page_reordering(self):
        rows = dict(self.db.execute(
            "SELECT latin, latin_def FROM izohli WHERE id IN (20239, 20636, 21119)"))
        self.assertTrue(rows["qimmatsiramoq"].endswith("paltoni qimmatsirab olmadi."))
        self.assertIn("Mozorni qirtishlab tozaladi.", rows["qorovul"])
        self.assertNotIn("quyulmaysiz", rows["qorovul"])
        self.assertIn("Qartaysangiz ham quyulmaysiz", rows["quyulmoq"])
        for word, count in (("qorovul", 5), ("quyulmoq", 3)):
            self.assertEqual([int(m[1]) for m in lexicon._SENSE.finditer(rows[word])],
                             list(range(1, count + 1)))

    def test_numbers_and_symbols_in_examples(self):
        for entry_id, fragment in (
                (15063, "bil + im + li"), (26527, "6 ÷ 3"),
                (24955, "+6° dan −18°"), (7780, "0,4095 kg"),
                (29197, "Xolis guvoh 1)"), (25259, "Celsius"),
                (25289, "C vitamini"), (4822, "\n\n47. ")):
            with self.subTest(entry_id=entry_id):
                text, = self.db.execute(
                    "SELECT latin_def FROM izohli WHERE id=?", (entry_id,)).fetchone()
                self.assertIn(fragment, text)

    def test_references_and_note_formatting(self):
        entries = dict(self.db.execute(
            "SELECT id, latin_def FROM izohli WHERE id IN (61, 9699, 25052, 50483, 50484, 50485)"))
        self.assertIn("xurrak", entries[50483])
        self.assertIn("Mushuk", entries[50484])
        self.assertIn("koloniyaga", entries[50485])
        self.assertIn("tillari", entries[25052])
        self.assertFalse(lexicon._NOTE.sub("", entries[61]).startswith(". "))
        self.assertTrue(lexicon._NOTE.sub("", entries[9699]).startswith("1. axloqi"))

    def test_reader_numbering_and_earlier_repairs(self):
        entries = dict(self.db.execute(
            "SELECT id, latin_def FROM izohli WHERE id IN (337, 2957, 12368, 25136, 29990, 32323)"))
        self.assertIn("echki bo‘lib", entries[337])
        self.assertIn("pichoqsiz. Bepichoq", entries[2957])
        self.assertNotIn("sht Ahmad", entries[12368])
        self.assertIn("juzlab tikilgan", entries[12368])
        self.assertNotIn("YuZ", entries[29990])
        self.assertTrue(entries[32323].startswith("[a. – oila; xotin] 1. "))
        self.assertEqual([int(m[1]) for m in lexicon._SENSE.finditer(entries[25136])],
                         list(range(1, 8)))

    def test_reviewed_passages_and_historical_numbering(self):
        definitions = dict(self.db.execute("SELECT id, latin_def FROM izohli"))
        for entry_id, fragment in (
            (5436, "1. Sutemizuvchi"), (8022, "Ichkarida kimdir g‘udrandi"),
            (11650, "Mendeleyev davriy sistemasining II guruhiga"),
            (18863, "Mendeleyev davriy sistemasining VIII guruhiga"),
            (19368, "po‘m bo‘ldingizmi?"),
        ):
            with self.subTest(entry_id=entry_id):
                self.assertIn(fragment, definitions[entry_id])
        for entry_id, text in definitions.items():
            self.assertNotRegex(text, r"^1\. (?:-dek|-day|ot) 1 ", str(entry_id))
            self.assertNotRegex(text, r"\b[EFR]\. G‘ulom, (?:Shum bola|Tirilgan murda)", str(entry_id))

    def test_truncation_fails_even_with_consistent_sqlite(self):
        with closing(sqlite3.connect(":memory:")) as db:
            self.db.backup(db)
            db.execute("DELETE FROM izohli WHERE id=40544")
            with self.assertRaises(ValueError):
                lexicon.validate(db)


if __name__ == "__main__":
    unittest.main()
