"""Run with python3 -m unittest discover -s tools -p 'test_search_index.py'."""

import base64
from contextlib import closing
from pathlib import Path
import re
import shutil
import sqlite3
import subprocess
import tempfile
import unicodedata
import unittest

if __package__:
    from .search_index import build_index, normalize, validate_index
else:
    from search_index import build_index, normalize, validate_index

ROOT = Path(__file__).resolve().parents[1]
MAIN = ROOT / "app" / "src" / "main"
ASSET = MAIN / "assets" / "dictionary.sqlite"
JAVA = MAIN / "java" / "uz" / "shukurov" / "izohlilugat" / "data"
SWIFT = ROOT / "ios" / "IzohliLugat" / "Data"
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
    "У\u200b\u0306ЗБЕК": "o'zbek",
    "объ\u200bект": "obyekt",
    "конституц\u00adия": "konstitutsiya",
    "баталь\u2060он": "batalyon",
    "абзацʼ": "abzas'",
    "\u2066Kitob\0\u001d\u009fЕр\u2069": "kitob yer",
    "g\u200b’аlabа": "g'alaba",
    " БИР\n\t ИККИ ": "bir ikki",
    "Ҳаво–ранг": "havo-rang",
    "Iİıi": "iiii",
    "O‘ZBEK TILINING IZOHLI LUG‘ATI": "o'zbek tilining izohli lug'ati",
    **{"O" + mark + "rik": "o'rik" for mark in "'`´ʻʼʹʽʾʿˈˊˋ‘’‛′‵＇ꞌ\u0312\u0313\u0314"},
}

# First candidate that is also a canonical headword in the shipped book.
INFLECTIONS = {
    "КИТОБЛАРИМНИ": "kitob", "ўғлим": "o'g'il", "oglim": "o'g'il",
    "darsini": "dars", "qalamni": "qalam", "tongni": "tong", "onangdan": "ona",
    "onamiz": "ona", "olimning": "olim", "o‘qituvchimga": "o'qituvchi",
    "ishchimiz": "ishchi", "maydoni": "maydon", "burni": "burun", "kuning": "kun",
    "vodiysidan": "vodiy", "ro‘baro‘sidagi": "ro'baro'", "haqqimda": "haq", "hissini": "his",
    "qishlogim": "qishloq", "bog‘imni": "bog'", "yuragim": "yurak",
    "o‘qiyotganimda": "o'qimoq", "ишлаётган": "ishlamoq", "borayotgan": "bormoq",
    "kelayotganlar": "kelmoq", "chiqqanlar": "chiqmoq", "ekkan": "ekmoq",
    "olmoqchi": "olmoq", "kelmaydi": "kelmoq", "ishlamagan": "ishlamoq",
    "kelayapti": "kelmoq", "tomayotgan": "tommoq", "o‘qiyotib": "o'qimoq",
    "jilmaydi": "jilmaymoq", "bormayapman": "bormoq", "олмадим": "olmoq",
}

# UTF-8 input rows are encoded so embedded whitespace also crosses the process boundary.
CHECK_JAVA = r"""
package uz.shukurov.izohlilugat.data;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.Base64;

public class Check {
    public static void main(String[] args) throws IOException {
        BufferedReader rows = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
        PrintWriter out = new PrintWriter(new OutputStreamWriter(System.out, StandardCharsets.UTF_8));
        String row;
        while ((row = rows.readLine()) != null) {
            String value = new String(Base64.getDecoder().decode(row), StandardCharsets.UTF_8);
            String key = SearchKey.normalize(value);
            out.println(key + "\t" + String.join("|", Spelling.forms(key)));
        }
        out.flush();
    }
}
"""

CHECK_SWIFT = r"""
import Foundation
while let line = readLine(), let data = Data(base64Encoded: line) {
    let key = SearchKey.normalize(String(decoding: data, as: UTF8.self))
    print(key + "\t" + Spelling.forms(key).joined(separator: "|"))
}
"""

CHECK_SELECTION = r"""
package uz.shukurov.izohlilugat;
import java.io.*;
import java.nio.charset.StandardCharsets;
import uz.shukurov.izohlilugat.data.SearchKey;

public class SelectionCheck {
    public static void main(String[] args) throws IOException {
        BufferedReader rows = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
        String label;
        while ((label = rows.readLine()) != null) {
            String expected = SearchKey.normalize(label);
            for (String text : new String[] { label, "“(" + label.trim() + ")!”" }) {
                String actual = SearchKey.normalize(LookupText.selection(text));
                if (!expected.equals(actual)) throw new AssertionError(text + " → " + actual);
            }
        }
    }
}
"""


FIND_JAVA = r"""
package uz.shukurov.izohlilugat;
import java.io.*;
import java.nio.charset.StandardCharsets;

public class FindCheck {
    public static void main(String[] args) throws IOException {
        BufferedReader rows = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
        String row;
        while ((row = rows.readLine()) != null) {
            String[] pair = row.split("\t");
            var hits = LookupText.matches("📚 " + pair[0] + ".", pair[1]);
            if (hits.size() != 1 || hits.get(0).start != 3 || hits.get(0).end != 3 + pair[0].length()) {
                throw new AssertionError("Incorrect UTF-16 range for " + row);
            }
        }
    }
}
"""

FIND_SWIFT = r"""
import Foundation
while let row = readLine() {
    let pair = row.components(separatedBy: "\t")
    let hits = TextMatches.ranges(in: "📚 " + pair[0] + ".", for: pair[1])
    precondition(hits == [NSRange(location: 3, length: pair[0].utf16.count)],
                 "Incorrect UTF-16 range for \(row)")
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

    def test_phrase_offsets_count_unicode_characters_and_detect_stale_text(self):
        with closing(sqlite3.connect(":memory:")) as db:
            db.execute("CREATE TABLE izohli (id INTEGER PRIMARY KEY, latin TEXT, latin_def TEXT)")
            db.execute("CREATE TABLE alias (entry_id INTEGER, word TEXT)")
            db.execute("INSERT INTO izohli VALUES (1, 'ko‘z', '📖. Ko‘zingga qara — ehtiyot bo‘l.')")
            db.execute("INSERT INTO alias VALUES (1, 'ko‘zingga qara'), (1, 'кўзингга қара')")
            build_index(db)
            validate_index(db)
            self.assertEqual([("kozingga qara", 1, 4)], list(db.execute("SELECT * FROM phrase")))
            db.execute("UPDATE phrase SET preview=5")
            with self.assertRaisesRegex(ValueError, "phrase"):
                validate_index(db)

    def test_every_indexed_expression_opens_the_correct_passage(self):
        with closing(sqlite3.connect(ASSET.as_uri() + "?mode=ro", uri=True)) as db:
            phrases = list(db.execute("SELECT folded, substr(latin_def, preview) FROM phrase "
                                      "JOIN izohli ON id=entry_id"))
            self.assertGreaterEqual(len(phrases), 24)
            for key, excerpt in phrases:
                self.assertTrue(normalize(excerpt).replace("'", "").startswith(key), key)
            self.assertEqual([(32523,)], list(db.execute(
                "SELECT DISTINCT s.entry_id FROM search s LEFT JOIN phrase p USING(folded, entry_id) "
                "WHERE s.canonical=0 AND instr(s.folded,' ')>0 AND p.entry_id IS NULL")))

    def test_primary_meanings_precede_rare_homonyms_without_changing_ids(self):
        with closing(sqlite3.connect(ASSET.as_uri() + "?mode=ro", uri=True)) as db:
            for word, entry_id in {"va": 36455, "bu": 35848, "osh": 40368, "gul": 37580,
                                   "gap": 37072, "ota": 50001, "ot": 50002,
                                   "tus": 27080, "oshirmoq": 17866, "tikilmoq": 26952,
                                   "so‘kmoq": 25172, "qadoqlamoq": 50701, "yozmoq": 50026}.items():
                rows = db.execute("SELECT entry_id FROM browse JOIN izohli ON id=entry_id "
                                  "WHERE latin=? ORDER BY position", (word,)).fetchall()
                self.assertGreaterEqual(len(rows), 2, word)
                self.assertEqual(rows[0][0], entry_id, word)
            for term in ["elektr", "dori", "suli", "qiyma", "haq", "shart", "qavat"]:
                self.assertIsNotNone(db.execute(
                    "SELECT 1 FROM search WHERE canonical=1 AND normalized=?", (term,)).fetchone(), term)

    def test_android_external_selection_keeps_headwords_and_aliases(self):
        # Some historical labels end in punctuation that is part of the lookup
        # key. Selecting them in a quoted sentence must still find the same word.
        with closing(sqlite3.connect(ASSET.as_uri() + "?mode=ro", uri=True)) as db:
            rows = db.execute("SELECT latin FROM izohli UNION SELECT word FROM alias")
            labels = "".join(label + "\n" for (label,) in rows)
        with tempfile.TemporaryDirectory() as directory:
            check = Path(directory) / "SelectionCheck.java"
            check.write_text(CHECK_SELECTION, encoding="utf-8")
            subprocess.run(["javac", "-encoding", "UTF-8", "-d", directory,
                            JAVA / "SearchKey.java", JAVA.parent / "LookupText.java", check], check=True)
            subprocess.run(["java", "-cp", directory, "uz.shukurov.izohlilugat.SelectionCheck"],
                           input=labels.encode(), check=True)

    def test_reader_find_keeps_utf16_offsets_for_every_headword(self):
        # Exercise accents in both directions. A trailing variation selector also
        # belongs to the highlighted word, including after an apostrophe in bog‘.
        def pairs(word):
            stressed = re.sub("[aeiou]", lambda m: m[0] + "\u0301", word, count=1, flags=re.I)
            yield word, stressed
            yield unicodedata.normalize("NFC", stressed), word
            yield word + "\ufe0f", word
            yield stressed + "\ufe0f", word

        with closing(sqlite3.connect(ASSET.as_uri() + "?mode=ro", uri=True)) as db:
            rows = db.execute("SELECT DISTINCT latin FROM izohli")
            cases = "".join(f"{s}\t{q}\n" for (word,) in rows for s, q in pairs(word)).encode()
        with tempfile.TemporaryDirectory() as directory:
            check = Path(directory) / "FindCheck.java"
            check.write_text(FIND_JAVA, encoding="utf-8")
            subprocess.run(["javac", "-encoding", "UTF-8", "-d", directory,
                            JAVA / "SearchKey.java", JAVA.parent / "LookupText.java", check], check=True)
            subprocess.run(["java", "-cp", directory, "uz.shukurov.izohlilugat.FindCheck"],
                           input=cases, check=True)
            if shutil.which("swiftc"):
                main = Path(directory) / "main.swift"
                runner = Path(directory) / "find-swift"
                main.write_text(FIND_SWIFT, encoding="utf-8")
                subprocess.run(["swiftc", "-O", SWIFT / "SearchKey.swift",
                                SWIFT.parent / "Views" / "TextMatches.swift", main, "-o", runner], check=True)
                subprocess.run([runner], input=cases, check=True)

    def test_shipped_index_and_apps_match_every_spelling(self):
        with closing(sqlite3.connect(ASSET.as_uri() + "?mode=ro", uri=True)) as db:
            self.assertEqual(1, db.execute("PRAGMA user_version").fetchone()[0])
            validate_index(db)
            spellings = [r[0] for r in db.execute(
                "SELECT latin FROM izohli UNION ALL SELECT word FROM alias")]
            keys = set(db.execute("SELECT entry_id, normalized FROM search"))
            canonical = {r[0] for r in db.execute("SELECT normalized FROM search WHERE canonical=1")}
            for entry_id, alias in db.execute("SELECT entry_id, word FROM alias"):
                self.assertIn((entry_id, normalize(alias.upper())), keys, alias)
        spellings += [word.upper() for word in spellings]
        spellings.extend(SAMPLES)
        spellings.extend(INFLECTIONS)
        data = b"".join(base64.b64encode(word.encode()) + b"\n" for word in spellings)

        def read_output(command):
            rows = subprocess.run(command, input=data, stdout=subprocess.PIPE, check=True)
            output = rows.stdout.decode().splitlines()
            self.assertEqual(len(spellings), len(output))
            return output

        with tempfile.TemporaryDirectory() as directory:
            check = Path(directory) / "Check.java"
            check.write_text(CHECK_JAVA, encoding="utf-8")
            subprocess.run(["javac", "-encoding", "UTF-8", "-d", directory,
                            JAVA / "SearchKey.java", JAVA / "Spelling.java", check], check=True)
            output = read_output(["java", "-cp", directory, "uz.shukurov.izohlilugat.data.Check"])
            if shutil.which("swiftc"):
                main = Path(directory) / "main.swift"
                runner = Path(directory) / "check-swift"
                main.write_text(CHECK_SWIFT, encoding="utf-8")
                subprocess.run(["swiftc", SWIFT / "SearchKey.swift", SWIFT / "Spelling.swift",
                                main, "-o", runner], check=True)
                for word, java, swift in zip(spellings, output, read_output([runner])):
                    self.assertEqual(java, swift, f"Java/Swift mismatch for {word!r}")
        for word, row in zip(spellings, output):
            actual, forms = row.split("\t")
            self.assertEqual(normalize(word), actual, f"SearchKey mismatch for {word!r}")
            if word in INFLECTIONS:
                first = next((form for form in forms.split("|") if form in canonical), None)
                self.assertEqual(INFLECTIONS[word], first, word)


if __name__ == "__main__":
    unittest.main()
