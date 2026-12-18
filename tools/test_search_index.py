"""Run with python3 -m unittest discover -s tools -p 'test_search_index.py'."""

import base64
from contextlib import closing
from pathlib import Path
import sqlite3
import subprocess
import tempfile
import unittest

if __package__:
    from .search_index import build_index, normalize, validate_index
else:
    from search_index import build_index, normalize, validate_index

MAIN = Path(__file__).resolve().parents[1] / "app" / "src" / "main"
ASSET = MAIN / "assets" / "dictionary.sqlite"
JAVA = MAIN / "java" / "uz" / "shukurov" / "izohlilugat" / "data" / "SearchKey.java"
SAMPLES = {
    "  OʻZBEKISTON ": "o'zbekiston",
    "ЎЗБЕКИСТОН": "o'zbekiston",
    "ҒИШТ": "g'isht",
    "ÖZBEK": "o'zbek",
    "Ğişt": "g'isht",
    "G\u0306is\u0327t": "g'isht",
    "Öquvçi": "o'quvchi",
    "Şahar": "shahar",
    "ҚЎЛ": "qo'l",
    "Маъно": "ma'no",
    "МЕЪЁР": "me'yor",
    "маъюс": "ma'yus",
    "объект": "obyekt",
    "съезд": "syezd",
    "абзац": "abzas",
    "конституция": "konstitutsiya",
    "цирк": "sirk",
    "батальон": "batalyon",
    "Ер": "yer",
    "келажак": "kelajak",
    "ЮРАК": "yurak",
    "Ёмғир": "yomg'ir",
    "ҳақиқат": "haqiqat",
    "У\u0306ЗБЕК": "o'zbek",
    "g\u200b’аlabа": "g'alaba",
    " БИР\n\t ИККИ ": "bir ikki",
    "Ҳаво–ранг": "havo-rang",
    "Iİıi": "iiii",
    "O‘ZBEK TILINING IZOHLI LUG‘ATI": "o'zbek tilining izohli lug'ati",
}

# UTF-8 input rows are encoded so embedded whitespace also crosses the process boundary.
CHECK_JAVA = """
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import uz.shukurov.izohlilugat.data.SearchKey;

public class Check {
    public static void main(String[] args) throws IOException {
        BufferedReader rows = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
        PrintWriter out = new PrintWriter(new OutputStreamWriter(System.out, StandardCharsets.UTF_8));
        String row;
        while ((row = rows.readLine()) != null) {
            String value = new String(Base64.getDecoder().decode(row), StandardCharsets.UTF_8);
            out.println(SearchKey.normalize(value));
        }
        out.flush();
    }
}
"""


class SearchIndexTest(unittest.TestCase):
    def test_spelling(self):
        for source, expected in SAMPLES.items():
            self.assertEqual(expected, normalize(source), source)

    def test_index_coverage_ranking_aliases_and_validation(self):
        with closing(sqlite3.connect(":memory:")) as db:
            db.execute("CREATE TABLE izohli (id INTEGER PRIMARY KEY, latin TEXT, latin_def TEXT)")
            db.execute("CREATE TABLE alias (entry_id INTEGER, word TEXT)")
            words = ("shahar", "chiroq", "o‘t", "ot", "G‘isht", "gul", "soy", "ota")
            db.executemany("INSERT INTO izohli VALUES (?, ?, ?)",
                           [(i, word, "1. So‘z.") for i, word in enumerate(words, 1)])
            db.execute("INSERT INTO izohli VALUES (50001, 'ota', '[a.] 1. Dada.')")
            db.execute("INSERT INTO alias VALUES (1, 'ШАҲАР'), (1, 'shaxar'), (1, 'shaxar')")
            build_index(db)
            validate_index(db)
            self.assertEqual([6, 4, 50001, 8, 7, 3, 5, 1, 2], [
                row[0] for row in db.execute("SELECT entry_id FROM browse ORDER BY position")])
            self.assertEqual([("shahar", 1), ("shaxar", 0)], list(db.execute(
                "SELECT folded, canonical FROM search WHERE entry_id=1 ORDER BY folded")))
            self.assertEqual("Dada.", db.execute(
                "SELECT substr(latin_def, preview) FROM browse JOIN izohli ON id=entry_id "
                "WHERE entry_id=50001").fetchone()[0])
            db.execute("DELETE FROM search WHERE canonical=0")
            with self.assertRaisesRegex(ValueError, "search"):
                validate_index(db)
            build_index(db)
            db.execute("UPDATE browse SET preview=1 WHERE entry_id=50001")
            with self.assertRaisesRegex(ValueError, "browse"):
                validate_index(db)
            db.execute("INSERT INTO alias VALUES (777, 'absent')")
            with self.assertRaisesRegex(ValueError, "missing entry"):
                build_index(db)

    def test_primary_meanings_precede_rare_homonyms_without_changing_ids(self):
        with closing(sqlite3.connect(ASSET.as_uri() + "?mode=ro", uri=True)) as db:
            for word, entry_id in {"va": 36455, "bu": 35848, "osh": 40368, "gul": 37580,
                                   "gap": 37072, "ota": 50001, "ot": 50002}.items():
                rows = db.execute("SELECT entry_id FROM browse JOIN izohli ON id=entry_id "
                                  "WHERE latin=? ORDER BY position", (word,)).fetchall()
                self.assertGreaterEqual(len(rows), 2, word)
                self.assertEqual(rows[0][0], entry_id, word)
            for term in ["elektr", "dori", "suli", "qiyma", "haq", "shart", "qavat"]:
                self.assertIsNotNone(db.execute(
                    "SELECT 1 FROM search WHERE canonical=1 AND normalized=?", (term,)).fetchone(), term)

    def test_shipped_index_and_java_match_every_spelling(self):
        with closing(sqlite3.connect(ASSET.as_uri() + "?mode=ro", uri=True)) as db:
            self.assertEqual(1, db.execute("PRAGMA user_version").fetchone()[0])
            validate_index(db)
            spellings = [r[0] for r in db.execute(
                "SELECT latin FROM izohli UNION ALL SELECT word FROM alias")]
            keys = set(db.execute("SELECT entry_id, normalized FROM search"))
            for entry_id, alias in db.execute("SELECT entry_id, word FROM alias"):
                self.assertIn((entry_id, normalize(alias.upper())), keys, alias)
                spellings.append(alias.upper())
        spellings.extend(SAMPLES)
        spellings.extend("O" + mark + "rik" for mark in "'`´ʻʼʹʽʾˈ‘’‛′＇ꞌ")
        with tempfile.TemporaryDirectory() as directory:
            check = Path(directory) / "Check.java"
            check.write_text(CHECK_JAVA, encoding="utf-8")
            subprocess.run(["javac", "-encoding", "UTF-8", "-d", directory,
                            str(JAVA), str(check)], check=True)
            output = subprocess.run(
                ["java", "-cp", directory, "Check"], check=True,
                input=b"".join(base64.b64encode(word.encode()) + b"\n" for word in spellings),
                stdout=subprocess.PIPE).stdout.decode().splitlines()
        self.assertEqual(len(spellings), len(output))
        for word, actual in zip(spellings, output):
            self.assertEqual(normalize(word), actual, f"SearchKey mismatch for {word!r}")


if __name__ == "__main__":
    unittest.main()
