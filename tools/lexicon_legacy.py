"""Recover the earlier, pre-OCR A–G definitions from the app's 2019 dictionary."""

import re
import sqlite3
from collections.abc import Iterator


# Some source lines use Latin homoglyphs when Cyrillic letters were intended,
# and vice versa in etymologies. Do not transliterate foreign roots as Uzbek.
_LOOKALIKE_CYR = str.maketrans("АВСЕНКМОРТХасеорху", "ABCEHKMOPTXaceopxy")
_LOOKALIKE_LAT = str.maketrans("ACFHMTXaceimnopruyx6", "АСҒНМТХасеитпоргиухб")
_UZBEK = re.compile("[а-яА-ЯҚҒҲЎқғҳўёЁ]+")
_CYR = dict(zip(
    "абвгғдеёжзийкқлмнопрстуўфхҳцчшщъыьэюя",
    "a b v g g‘ d e yo j z i y k q l m n o p r s t u o‘ f x h s ch sh sh ’ i _ e yu ya".split(),
))
_CYR["ь"] = ""


def transliterate(word: str) -> str:
    """Convert a Cyrillic token to Uzbek Latin, preserving names and initials."""
    lower = word.lower()
    upper = word.isupper() and len(word) > 1
    latin = []
    for i, c in enumerate(lower):
        piece = _CYR[c]
        prev = lower[i - 1] if i else ""
        after = lower[i + 1:i + 2]
        if c == "е" and (not prev or prev in "аеёиоуюяэўъь"):
            piece = "ye"
        elif c == "ц" and prev and prev in "аеёиоуюяэў" and after:
            piece = "ts"
        elif c == "ъ" and after and after in "еюяё" and prev not in "аеёиоуўэюя":
            piece = ""
        elif c == "ь" and after == "о":
            piece = "y"
        if word[i].isupper():
            piece = piece.upper() if upper else piece.capitalize()
        latin.append(piece)
    return "".join(latin)


def _fix_mixed(match: re.Match) -> str:
    token = match[0]
    latin = token.translate(_LOOKALIKE_CYR)
    if latin.isascii() and sum(ch.isascii() for ch in token) > 1:
        return latin
    return token.translate(_LOOKALIKE_LAT)


def convert(text: str) -> str:
    text = text.replace("\xad", "").replace("¬", "")
    text = text.translate(str.maketrans({"ґ": "ў", "і": "қ", "µ": "ҳ", "є": "s"}))
    text = re.sub("Ў(?=[аеиоуў])", "Ҳ", text)
    text = re.sub(r"\bў(?=[аеоиуў])", "Ғ", text)
    text = re.sub(r"\bў\.\s*(?=Ғулом|Саломов)", "Ғ. ", text)
    text = re.sub(r"\bў\.\s*(?=[ҲУ])", "Ў. ", text)
    text = re.sub(r"\bЎ\.\s*(?=Ғулом|Назир|Олимжон|Нуъмон|Аҳмар|Шамс|Зиёхонова|Хоразмий|Салоҳ)", "Ҳ. ", text)
    text = text.replace("Узбек", "Ўзбек").replace("Урта", "Ўрта")
    # The ten isolated sixes embedded in Cyrillic prose are misread б.
    text = re.sub(r"(?<=[а-яғқҳў])6(?!\d)|(?<!\d)6(?=[а-яғқҳў])", "б", text)
    text = text.replace("(-75о гача)", "(−75° гача)")
    text = text.replace("Hyp", "Нур").replace("F.", "Ғ.").replace("ХI", "XI").replace("IХ", "IX")
    for debris in ("a[w", "Еқyv^", "y[u", "ғ[uy\\^"):
        text = text.replace(debris, "")
    text = text.replace("ВЅГ –", "–").replace("ҳcџy –", "–").replace("‚јzџ –", "–")
    text = re.sub(r"\b(?=\w*[а-яА-ЯўқғҳЎҚҒҲёЁ])(?=\w*[A-Za-z])\w+", _fix_mixed, text)
    return _UZBEK.sub(lambda m: transliterate(m[0]), text)


# Repair broken adjacent rows and the few headings misread as Latin characters.
# The separate source number '(2)' etc. is handled as a distinct dictionary entry.
_HEADWORDS = {
    86: "АВАҒА",
    523: "АЙҲАЙ СОЛМОҚ",
    1202: "АРШ",
    2091: "БАХАЁЛГА",
    2141: "БАЧЧАҒАР",
    2287: "БЕ",
    3176: "БИРУ БОР",
    3280: "БО-",
    4455: "ВА",
    4457: "ВА АЛАЙКУМ",
    4553: "ВАНГ-ВАНГ",
    4910: "ВОҚЕ",
    5506: "ГРАЖДАНИН",
}
_JOINED = {892: 891, 3175: 3176, 4552: 4553, 5505: 5506}
_FRAGMENTS = {parent: child for child, parent in _JOINED.items()}


def legacy_rows(db: sqlite3.Connection) -> Iterator[tuple[int, str, str, list[str]]]:
    rows = {i: (w, d) for i, w, d in db.execute("SELECT id, word, meaning FROM dictionary ORDER BY id")}
    for i, (word, meaning) in rows.items():
        if i in _JOINED:
            continue
        name = _HEADWORDS.get(i, word).strip().lower().strip(":")
        name = re.sub(r"\(\d\)$", "", name)
        aliases = [word]
        if i in _FRAGMENTS:
            aliases.append(rows[_FRAGMENTS[i]][0])
        if "(" in name or "[" in name:
            aliases.append(convert(re.sub(r"\([^)]*\)|\[[^]]*\]", "", name)))
            name = re.sub("[()\\[\\]]", "", name)
        if i == 891:
            meaning += rows[892][0] + rows[892][1]
        if i in (1202, 2091, 5506):
            meaning = meaning.lstrip(")")
        if i in (23, 934, 1941, 1976, 5073):
            meaning = meaning.replace(".", ".]", 1)
        if i == 605:
            meaning = meaning.replace("бўлинг)]", "бўлинг)")
        if i == 15:
            meaning = meaning.replace("сузлар", "сўзлар")
        if i == 2156:
            meaning = meaning.replace("Унсиннинг}", "Унсиннинг]")
        if i == 5358:
            meaning = meaning.replace("қ. мадхия.", "қ. мадҳия.")
        if i == 3280:
            meaning = meaning.lstrip("- ")
        # These entries explicitly identify the modern orthography.
        if i in (3149, 3150, 3172, 3174, 3177, 3180, 3181, 3182, 3227, 3738, 3873):
            correct = re.match(r"\s*\(тўғриси:? (.+?)\.?\)\s*", meaning)
            aliases.append(convert(name))
            name = correct[1]
            meaning = meaning[correct.end():]
        if i == 3178:
            name = "бир хил"
        yield i, convert(name), convert(meaning), aliases
