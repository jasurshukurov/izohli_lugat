"""Regression checks for OCR note boundaries and repaired opening senses."""

from collections import Counter
from pathlib import Path
import tempfile
import unittest

if __package__:
    from . import lexicon
    from .lexicon_notes import _NOTES, _load_notes, repair_note
    from .lexicon_text import clean_ocr
else:
    import lexicon
    from lexicon_notes import _NOTES, _load_notes, repair_note
    from lexicon_text import clean_ocr


class NoteTest(unittest.TestCase):
    def test_nested_note_and_parenthetical_definition(self):
        source = ("1 (f. 511. — chap qo'l bilan o'q (kamon) otuvchi; chapdast; mohir) "
                  "1 Ot choptirish (minish).\n\n2 Mahoratli otliq.")
        self.assertEqual(clean_ocr(source, Counter(), 4211),
                         "[f. – chap qo‘l bilan o‘q (kamon) otuvchi; chapdast; mohir] "
                         "1. Ot choptirish (minish).\n\n2. Mahoratli otliq.")

    def test_prose_and_corrupt_note(self):
        prose = "19-asr oxiri va 20-asr boshlaridagi Yevropa madaniyati."
        self.assertEqual(repair_note(5650, prose), ("", prose))
        self.assertIsNone(repair_note(None, prose))
        self.assertIsNone(repair_note(0, prose))
        self.assertEqual(repair_note(16048, "{ turk. pey S f. 2,43 Yonilg‘i (neft)."),
                         ("", "Yonilg‘i (neft)."))
        with self.assertRaisesRegex(ValueError, "Missing definition"):
            repair_note(16048, "{ turk. pey S f. 2,43")
        with self.assertRaisesRegex(ValueError, "Stale source"):
            repair_note(16048, "Boshqa ta’rif.")

    def test_page_break_and_subsequent_senses_survive(self):
        source = ("(nem. Magag‘(2e, goll. ta(gaz Xa.\n\n22 — ichiga jun tiqilgan yostiq "
                  "yoki ko‘rpa) { Ichiga paxta solingan to‘shak.")
        self.assertEqual(repair_note(14317, source),
                         ("[ichiga jun tiqilgan yostiq yoki ko‘rpa]", "Ichiga paxta solingan to‘shak."))
        source = ("(ingl. 87 21 1 Angliyada 1120 funt sterlingga teng tanga pul."
                  "\n\n2 Boshqa pul birligi.")
        self.assertEqual(clean_ocr(source, Counter(), 22547),
                         "1. Angliyada funt sterlingning yigirmadan biriga teng bo‘lgan tanga pul."
                         "\n\n2. Boshqa pul birligi.")

    def test_malformed_table_rejected(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "notes.tsv"
            header = "entry_id\tbefore\tafter\n"
            for row in (
                "0\tx\ty", "1\t\ty", "1\tx\t", "1\tx\ty\n1\tx\tz",
                "1\tx\t[", "1\tx\t[matn)]", "1\tx\t[ ]", "1\tx\t[a] [b]",
                "1\tx\t[" + "a" * 221 + "]",
            ):
                with self.subTest(row=row), self.assertRaises(ValueError):
                    path.write_text(header + row + "\n", encoding="utf-8")
                    _load_notes(path)

    def test_reviewed_glosses_and_numerals_in_bundle(self):
        db = lexicon._open(lexicon.ASSET)
        self.addCleanup(db.close)
        for entry_id, (_, note, _) in _NOTES.items():
            row = db.execute("SELECT latin_def FROM izohli WHERE id = ?", (entry_id,)).fetchone()
            self.assertIsNotNone(row, entry_id)
            if note:
                self.assertTrue(row[0].startswith(note + " "), entry_id)
        for entry_id, word, numeral in (
            (17359, "olti", 6), (29976, "yetti", 7), (27858, "to‘qqiz", 9),
            (20712, "qirq", 40), (30326, "yuz", 100), (14801, "ming", 1000),
        ):
            actual, definition = db.execute(
                "SELECT latin, latin_def FROM izohli WHERE id = ?", (entry_id,)
            ).fetchone()
            self.assertEqual(actual, word)
            self.assertRegex(definition, rf"^(?:1\. )?snq\. son {numeral} raqami ")
