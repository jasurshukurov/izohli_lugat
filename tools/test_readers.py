"""Check the printed meaning numbers and jump lists against both app readers."""

import base64
from contextlib import closing
from pathlib import Path
import shutil
import sqlite3
import subprocess
import sys
import tempfile
import unittest

if __package__:
    from . import lexicon
else:
    import lexicon


JAVA = r"""
package uz.shukurov.izohlilugat;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.Base64;
import static java.nio.charset.StandardCharsets.UTF_8;

public class ReadDefinitions {
    public static void main(String[] args) throws Exception {
        var input = new BufferedReader(new InputStreamReader(System.in, UTF_8));
        String line;
        while ((line = input.readLine()) != null) {
            var article = new DefinitionText(new String(Base64.getDecoder().decode(line), UTF_8));
            var result = new StringBuilder(article.originEnd + " " + article.navigable);
            for (int i = 0; i < article.numbers.size(); i++) {
                var hit = article.numbers.get(i);
                result.append("\t" + hit.start + "-" + hit.end + " " + article.preview(i));
            }
            System.out.println(result);
        }
    }
}
"""

SWIFT = r"""
import Foundation

while let line = readLine() {
    let article = DefinitionText(String(decoding: Data(base64Encoded: line)!, as: UTF8.self))
    var result = "\(article.origin?.length ?? 0) \(article.navigable)"
    for sense in article.senses {
        result += "\t\(sense.range.location)-\(NSMaxRange(sense.range)) \(sense.preview)"
    }
    print(result)
}
"""


def utf16_length(text):
    return len(text.encode("utf-16-le")) // 2


def expected(text):
    # The book validator uses code points. Android and UIKit need UTF-16
    # offsets in the original string, including the introductory note.
    note = lexicon._NOTE.match(text)
    offset = note.end() if note else 0
    markers = list(lexicon._SENSE.finditer(text[offset:]))
    jumps = len(markers) >= 3 and utf16_length(text) >= 640
    origin_end = utf16_length(text[:offset - 1]) if note else 0
    fields = [f"{origin_end} {str(jumps).lower()}"]
    for marker in markers:
        first = offset + marker.start(1)
        start = utf16_length(text[:first])
        end = utf16_length(text[:offset + marker.end(1) + 1])
        line = text[first:].partition("\n")[0]
        if len(line) > 96:
            boundary = line.rfind(" ", 5, 96)
            line = line[:boundary if boundary >= 0 else 95]
            if not line.endswith("…"):
                line += "…"
        fields.append(f"{start}-{end} {line}")
    return "\t".join(fields)


class ReaderParityTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        with closing(sqlite3.connect(lexicon.ASSET.as_uri() + "?mode=ro", uri=True)) as db:
            rows = db.execute("SELECT id, latin, latin_def FROM izohli ORDER BY id")
            cls.articles = [(key, title, expected(text), base64.b64encode(text.encode()))
                            for key, title, text in rows]

    def check_reader(self, command):
        self.assertTrue(self.articles)
        data = b"\n".join(row[-1] for row in self.articles) + b"\n"
        result = subprocess.check_output(command, input=data).decode().splitlines()
        self.assertEqual(len(result), len(self.articles))
        for actual, (key, title, reference, _) in zip(result, self.articles):
            self.assertEqual(actual, reference, f"Article {key} ({title})")

    def test_android_meanings(self):
        source = lexicon.ROOT / "app/src/main/java/uz/shukurov/izohlilugat"
        with tempfile.TemporaryDirectory() as directory:
            check = Path(directory) / "ReadDefinitions.java"
            check.write_text(JAVA, encoding="utf-8")
            subprocess.run(["javac", "-encoding", "UTF-8", "-d", directory, check,
                            source / "data/SearchKey.java", source / "LookupText.java",
                            source / "DefinitionText.java"], check=True)
            self.check_reader(["java", "-Dfile.encoding=UTF-8", "-cp", directory,
                               "uz.shukurov.izohlilugat.ReadDefinitions"])

    @unittest.skipUnless(sys.platform == "darwin" and shutil.which("swiftc"),
                         "The iOS data layer requires the Apple SQLite3 module")
    def test_ios_meanings(self):
        source = lexicon.ROOT / "ios/IzohliLugat"
        with tempfile.TemporaryDirectory() as directory:
            check = Path(directory) / "main.swift"
            check.write_text(SWIFT, encoding="utf-8")
            runner = Path(directory) / "read-definitions"
            subprocess.run(["swiftc", "-swift-version", "5", *sorted((source / "Data").glob("*.swift")),
                            source / "Views/DefinitionText.swift", check, "-o", runner], check=True)
            self.check_reader([runner])
