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

    def test_dialogue_dash_is_distinct_from_affixes_and_numbers(self):
        for original, formatted in [
            ("[a. – ovoz] -Salom,– dedi u.", "[a. – ovoz] — Salom, — dedi u."),
            ("[Hasan:] -Bir kun. - Nega? – dedi u.", "[Hasan:] — Bir kun. — Nega? — dedi u."),
            ("Gap.— Keldingmi? - Ha!", "Gap. — Keldingmi? — Ha!"),
            ("Xabar.\n\n-Salom!", "Xabar.\n\n— Salom!"),
        ]:
            self.assertEqual(lexicon.format_dialogue(original), formatted)
            self.assertEqual(lexicon.format_dialogue(formatted), formatted)
        for text in ["Masalan, -im, -chi, -lar, -(i)miz.", "1991–1994-yillarda.",
                     "Avto- va foto-.", "Harorat: -5 °C.", "1-Ukraina fronti."]:
            self.assertEqual(lexicon.format_dialogue(text), text)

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
            ("so‘z", "Savol:; Javob."), ("so‘z", "Gap;; davom."),
            ("so‘z", "Bir —– ikki."), ("so‘z", "Gap, –— dedi."),
            ("so‘z", "(Salimjon)1 Misol."), ("so‘z", "(o‘zingdami)2 Misol."),
            ("so‘z", "Ma’’no."), ("so‘z", "O‘‘zak."),
            ("-", "So‘z."), ("so‘z", "Ki\u200btob."),
            ("so‘z", "“Yo‘q, dedim."), ("so‘z", "«Yangi “kitob».”"),
            ("so‘z", "So‘z (misol.\n\n2. Dalil)."),
            ("so‘z", "So‘z.\n\n———————\n\nMisol."),
            ("so‘z", "[izoh] esk. kt. 1 Axloq."),
            ("so‘z", "1. To‘liq emas\n\n2. Boshqa."),
            ("so‘z", "1. Manba. b\n\n2. Misol."),
            ("so‘z", "So‘z.\n\n44———————— ash."),
            ("so‘z", "So‘z.,\n\nMisol."), ("so‘z", "Misol. –"),
            ("so‘z", "So‘z.\n\n2: Misol."), ("so‘z", "So‘z.\n\n2…misol."),
            ("so‘z", "So‘z,"), ("so‘z", "1. Yagona ma’no."),
            ("so‘z", r"1. Bir.\n\n2. Ikki."),
            ("so‘z", "snq. son 1. Bir.\n\n(3-sh. birl. burni) 3. Uch."),
        ):
            with self.subTest(word=word, text=text):
                with self.assertRaises(ValueError):
                    lexicon.validate_entry(3, word, text)
        lexicon.validate_entry(3, "so‘z", "[a. – til] 1. Bir.\n\n2. Ikki.")
        lexicon.validate_entry(3, "so‘z", "Ma’nolar 1) bir (misol); 2) ikki.")
        lexicon.validate_entry(3, "so‘z", "Ma’nolar a) bir; b) ikki; v) uch.")
        lexicon.validate_entry(3, "so‘z", "«Yangi “kitob”». Qisqa chiziqchalar (---).")
        lexicon.validate_entry(3, "so‘z", "snq. son 1. Bir.\n\n(3-sh. birl. burni) 2. Ikki.")

    def test_cross_references_need_a_reachable_definition(self):
        links = [(1, "a", "q. b."), (2, "b", "ayn. d.")]
        with self.assertRaises(ValueError):
            lexicon.validate_references(links)
        with self.assertRaises(ValueError):
            lexicon.validate_references(links + [(3, "d", "q. a.")])
        lexicon.validate_references(links + [(3, "d", "q. a."), (4, "d", "Izoh.")])

    def test_inline_references_include_searchable_phrases_and_sense_ranges(self):
        words = [(1, "tomon", "Yo‘nalish."), (2, "bilmoq", "Bilmadim 1) xabarim yo‘q.")]
        lexicon.validate_references(words + [
            (3, "taraf", "1. ayn. tomon 1–4. U taraf.\n\n2. Qarshi tomon (q. tomon I 2)."),
            (4, "bilmasam", "Bilmasam ayn. bilmadim 1)."),
            (5, "yo‘q", "Yo‘q. Maqol. Miltiq o‘q. Misol."),
            (6, "men", "ksh. olm. (q. k. — mening) So‘zlovchi."),
            (7, "madaniy", "q. x. Kishi qo‘li bilan ekilgan."),
        ], aliases=["bilmadim"])
        for text in ("Izoh (q. yo‘nalish).", "1. ayn. taraf 1–4. U taraf.",
                     "1. ayn. taraf (yana q. tomon).\n\n2. So‘z.",
                     "1. q. taraf\n\n2. So‘z.",
                     "Izoh (q. tomon 1 3).", "1. ayn.\n\ntomon 1–4. U taraf.",
                     "ayn. q. tomon."):
            with self.subTest(text=text), self.assertRaises(ValueError):
                lexicon.validate_references(words + [(8, "misol", text)])
        with self.assertRaisesRegex(ValueError, "Missing or circular"):
            lexicon.validate_references([(1, "a", "q. b."), (2, "b", "q. a.")], aliases=["b"])

    def test_redirects_with_qualifiers_and_roman_numerals_still_need_a_target(self):
        for text in ("shv. ayn. Suvliq.", "[izoh] fiziol. ayn. suvliq.",
                     "s. t. q. suvliq.", "q. suvliq II 2."):
            with self.subTest(text=text):
                links = [(1, "og‘izlik", text), (2, "suvliq", "ayn. og‘izlik III.")]
                with self.assertRaisesRegex(ValueError, "Missing or circular"):
                    lexicon.validate_references(links)
                lexicon.validate_references(links + [(3, "suvliq", "Izoh.")])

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
            (10208, "industr", "industriyalashmoq"), (10572, "itirqikxi", "itirqini"),
            (16894, "ob", "objo‘sh"), (30540, "yirilmoq", "yig‘ilmoq"),
            (30544, "yiriq", "yig‘iq"), (30570, "yiriqlik", "yig‘iqlik"),
            (5641, "ddt", "DDT"), (29987, "yop", "yo"), (21021, "qor", "qoraqo‘tir"),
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
            ("эчкисоқол", [25525]), ("tintish", [26251]),
            ("hayfkim", [9031]), ("ilashimlik", [9983]), ("industrlashmoq", [10208]),
            ("jujuncha", [11373]), ("kodlashtirish", [12469]), ("obijo‘sh", [16894]),
            ("tiriklayin", [26305]), ("tokaygacha", [26489]), ("xaliliy", [28871]),
            ("jlovchilar", [40553]), ("ж-ловчилар", [40553]), ("итирқини", [10572]),
            ("ob", [50284, 16894]), ("yirilmoq", [50632, 30540]), ("yiriq", [50633, 30544]),
            ("қорақўтир", [21021]), ("qor", [50028, 21021, 50351, 21246]),
            ("yop", [40512, 29987]), ("ДДТ", [5641]), ("xo‘sh", [50229, 29559, 40559]),
            ("дўқ", [6551, 40558]), ("кўпайтма", [40555]), ("xay", [40556]),
            ("yoshlay", [40557]), ("rukn", [50682, 22028]), ("билмасам", [3315]),
            ("бой бермоқ", [2702]), ("jon saqlamoq", [11300]), ("кўзингга қара", [12898]),
            ("қовоғидан қор ёғади", [50036]), ("qildan qiyiq axtarmoq", [50679]),
            ("опиум", [17492]), ("yo pirim", [29989]), ("sazosini qaytarmoq", [50673]),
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
                (40553, "j-lovchilar", "«y» o‘rnida «j»"),
                (40554, "nas", "s. t. Nahs."),
                (30540, "yig‘ilmoq", "Yig‘moq fl."),
                (30544, "yig‘iq", "Yig‘iq gap"),
                (50632, "yirilmoq", "Yirmoq fl."),
                (50633, "yiriq", "yoriq"),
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

    def test_printed_headings_are_separate_from_definitions(self):
        for i, prefix in ((10208, "Mashina texnikasiga"), (11373, "1. Ust kiyim"),
                          (12469, "Axborotlarni"), (16894, "[f. – qaynagan, qaynoq suv] 1. shv. Choy"),
                          (26305, "rvsh. Tirik holida"), (30544, "1. kam qo‘ll. Yig‘ib")):
            with self.subTest(entry_id=i):
                text, = self.db.execute("SELECT latin_def FROM izohli WHERE id=?", (i,)).fetchone()
                self.assertTrue(text.startswith(prefix), text[:100])
        for i, suffix in ((11262, "jihozlangan. Gazetadan."), (15838, "I. Rahim, Chin muhabbat.")):
            with self.subTest(entry_id=i):
                text, = self.db.execute("SELECT latin_def FROM izohli WHERE id=?", (i,)).fetchone()
                self.assertTrue(text.endswith(suffix), text[-100:])

    def test_questions_and_speech_keep_their_punctuation(self):
        for i, fragment in (
            (19384, "topa ola qoladi? — dedi Shum bola."),
            (19384, "(Muriddin baqqol:) Bu zamonda"),
            (7022, "Esing bormi (joyidami, o‘zingdami)?"),
            (2573, "«bundan qanday gap chiqarkin?»"),
            (29308, "oyimposhsho! Xotirjamlikda"),
            (16764, "O‘tmoq I fl. sfdsh."),
            (30032, "Yozmoq III 1 fl. ort. n."),
            (15762, "kamalak 2, yoy I 1."),
        ):
            with self.subTest(entry_id=i, fragment=fragment):
                text, = self.db.execute("SELECT latin_def FROM izohli WHERE id=?", (i,)).fetchone()
                self.assertIn(fragment, text)

    def test_context_preserves_similar_words_and_quoted_examples(self):
        for i, fragment in ((10572, "Itirqin yer edi"), (27925, "u erga tegishni"),
                            (30589, "belgilangan yer bo‘lagi"), (30589, "yo‘lga kirgan eding"),
                            (21127, "musichaning «qu-qu»si eshitiladi"),
                            (25155, "«Sharq yulduzi».\n\n4. mod. s.")):
            with self.subTest(entry_id=i, fragment=fragment):
                text, = self.db.execute("SELECT latin_def FROM izohli WHERE id=?", (i,)).fetchone()
                self.assertIn(fragment, text)

    def test_page_break_does_not_split_a_quotation(self):
        text, = self.db.execute("SELECT latin_def FROM izohli WHERE id=13199 AND latin='ko‘ngil'").fetchone()
        self.assertIn("O‘lmasam, bir yaxshi ish qilib, ko‘nglidan chiqarib yuboraman.", text)
        # Review unexpected lower-case continuations in this edition. A new
        # paragraph can begin with a grammatical label before a sense number.
        for i, text in self.db.execute("SELECT id, latin_def FROM izohli WHERE instr(latin_def, char(10))"):
            for paragraph in text.split("\n\n")[1:]:
                if paragraph[0].islower() and not lexicon._SENSE.match(paragraph):
                    self.fail(f"Check possible page break inside the text at {i}: {paragraph[:50]}")

    def test_a_similar_spelling_must_not_change_the_example(self):
        # The furnace (ko‘ra) is distinct from a sheep pen (qo‘ra), as
        # shuffling cards (chiylamoq) is from drawing (chizmoq). In the two
        # quotations below, other articles preserve the very same wording.
        for i, fragment in ((2423, "ko‘raga ko‘mir"), (19863, "Qarta chiylab"),
                            (19945, "juvozida, yaylovida"),
                            (19337, "ro‘molcha bilan qo‘rish"), (21250, "ro‘molcha bilan qo‘rish"),
                            (4112, "kalidi burnida"), (36064, "kalidi burnida")):
            with self.subTest(entry_id=i):
                text, = self.db.execute("SELECT latin_def FROM izohli WHERE id=?", (i,)).fetchone()
                self.assertIn(fragment, text)

    def test_overlapping_edits_do_not_duplicate_initials_or_opening_letters(self):
        for i, text in self.db.execute("SELECT id, latin_def FROM izohli"):
            self.assertNotRegex(text, r"\b[Yy]ye[a-z]|G‘G‘\. |G‘E\. |««Mushtum»»", i)
        for i, fragment in ((29953, "Tuyani yetaklamoq"), (29969, "vasliga yetishmoq"),
                            (29981, "Masalaning yechimi"), (27422, "noma’lum. «Mushtum».")):
            text, = self.db.execute("SELECT latin_def FROM izohli WHERE id=?", (i,)).fetchone()
            self.assertIn(fragment, text)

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

    def test_displaced_pages_are_attached_only_to_their_intended_articles(self):
        for correct, wrong, text in (
            (24110, 24650, "harakatlanishi bilan boshqa metallardan"),
            (25114, 24110, "inson xususiy mulkdan"),
            (24650, 25114, "buxoroliklarning nozik gapligi"),
            (26149, 26523, "tilga olinadigan bo‘ldi. O. Mo‘minov"),
            (26952, 26149, "birinchi marta ko‘rayotgandek"),
            (26523, 27305, "chamadonni tashlab yuborayozdim"),
            (27305, 27722, "kattakon to‘ngakda o‘tirgan"),
            (27722, 26952, "Boshida tumog‘isi burgut"),
            (2933, 3833, "botmon yer haydamaysan"),
        ):
            with self.subTest(entry=correct):
                pair = dict(self.db.execute("SELECT id, latin_def FROM izohli WHERE id IN (?,?)",
                                            (correct, wrong)))
                self.assertIn(text, pair[correct])
                self.assertNotIn(text.split(" ", 1)[1], pair[wrong])

    def test_detached_articles_keep_their_own_examples(self):
        for parent, article, heading, evidence in (
            (13221, 40555, "ko‘paytma", "ko‘paytmasi 12 ga teng"),
            (28841, 40556, "xay", "ishqilib, oxiri baxayr"),
            (30242, 40557, "yoshlay", "yoshlay o‘lmaydi. G‘. G‘ulom."),
            (6551, 40558, "do‘q", "Do‘q etgan ovoz eshitildi."),
            (29559, 40559, "xo‘sh", "Molni haydash yoki qaytarish"),
        ):
            with self.subTest(entry=article):
                word, text = self.db.execute(
                    "SELECT latin, latin_def FROM izohli WHERE id=?", (article,)).fetchone()
                self.assertEqual(word, heading)
                self.assertIn(evidence, text)
                self.assertNotIn(evidence, self.db.execute(
                    "SELECT latin_def FROM izohli WHERE id=?", (parent,)).fetchone()[0])

    def test_recovered_reader_sections(self):
        for i, count in ((11811, 2), (14440, 2), (15190, 2), (16283, 2), (32523, 2), (50682, 4),
                         (9428, 3), (18958, 3), (21598, 3), (21726, 3), (22761, 3),
                         (24187, 3), (40071, 3), (24868, 6), (26614, 6)):
            with self.subTest(entry=i):
                text, = self.db.execute("SELECT latin_def FROM izohli WHERE id=?", (i,)).fetchone()
                self.assertEqual([int(n) for n in lexicon._SENSE.findall(lexicon._NOTE.sub("", text))],
                                 list(range(1, count + 1)))

    def test_numbers_and_symbols_in_examples(self):
        for entry_id, fragment in (
                (18877, "T. Z. Zohidov"), (23105, "Joul-Lens qonuni."),
                (28874, "Arab xalifaligi VIII asrning"), (19751, "Z. Diyor."),
                (15063, "bil + im + li"), (26527, "6 ÷ 3"),
                (24955, "+6° dan −18°"), (7780, "0,4095 kg"),
                (4266, "pudning 1/3 qismiga"), (12726, "1/4 dan 1/2 gacha"),
                (4606, "15—20%"), (14836, "80°30′"), (28128, "«Universiada-2002»"),
                (29197, "Xolis guvoh 1)"), (25259, "Celsius"), (7599, "% belgisi"),
                (11916, "soat 6:00 da"), (16565, "To o‘lguncha"),
                (25289, "C vitamini"), (4822, "\n\n47. ")):
            with self.subTest(entry_id=entry_id):
                text, = self.db.execute(
                    "SELECT latin_def FROM izohli WHERE id=?", (entry_id,)).fetchone()
                self.assertIn(fragment, text)

    def test_recovered_sense_markers_and_page_breaks(self):
        for entry_id in (4467, 9026, 14956, 16986, 18735, 22505, 25699, 28318, 30442):
            with self.subTest(entry_id=entry_id):
                text, = self.db.execute(
                    "SELECT latin_def FROM izohli WHERE id=?", (entry_id,)).fetchone()
                self.assertEqual(lexicon._SENSE.findall(lexicon._NOTE.sub("", text)), ["1", "2"])
        for entry_id, fragment in (
                (5749, "hukumatning qisman"), (9705, "Shirakayf"), (7279, "bobo ismidan"),
                (10702, "(Ellikboshi:) Mahalladagi"), (12530, "vzvod har kuni"),
                (21983, "— Yo‘q, Boyxonov"), (40521, "(Zebo) Oynaga")):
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
