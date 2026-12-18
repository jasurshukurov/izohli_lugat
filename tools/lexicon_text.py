"""Clean print layout and OCR artefacts in the app's two dictionary sources."""

import re
from collections import Counter

if __package__:
    from .lexicon_corrections import fix_words
    from .lexicon_notes import repair_note
else:
    from lexicon_corrections import fix_words
    from lexicon_notes import repair_note


def spelling(text: str) -> str:
    """Decode the newer source's different marks for o‘/g‘ and the glottal stop."""
    return text.translate(str.maketrans({"'": "‘", "‘": "’", "ʻ": "‘", "ʼ": "’"}))


_WORD = re.compile("[a-zA-Z‘’]+")
_FOOTER = re.compile(
    r"^\s*\d{1,3}\s*[-—–]\s*O.?zbek tilining izohli lu.{0,3}ati[. ]*$", re.MULTILINE | re.I,
)
_PAGE = re.compile(r"^[ \t]*(?:[A-Za-z.'‘ ]{0,6}\d{2,3}|\d{2,3}[ A-Za-z.'‘]{0,6})[ \t]*$", re.MULTILINE)
_WRAP = re.compile(r"([a-zA-Z‘’]+)\s*\f\s*([a-z‘’]+)")


def word_counts(texts) -> Counter:
    """Corroborate possible broken words against intact uses in the source."""
    return Counter(w.lower() for text in texts for w in _WORD.findall(spelling(text)))


def _pages(text: str, counts: Counter) -> str:
    """Drop running headers, keeping the surrounding prose even inside a word."""
    def join(m):
        a, b = m.groups()
        together = (a + b).lower()
        separate = min(counts[a.lower()], counts[b])
        if counts[together] > 0 and counts[together] > separate:
            return a + b
        return a + " " + b

    text = _FOOTER.sub("", text)
    blocks = text.split("\f")
    for i in range(1, len(blocks)):
        line, _, tail = blocks[i].lstrip().partition("\n")
        # The page number and misread printer's ornament form a short line.
        if len(line.strip()) <= 12 or re.match(r"^\d{2,3}\s+.{1,14}$", line):
            blocks[i] = tail
    text = _WRAP.sub(join, "\f".join(blocks))
    text = _PAGE.sub("", text.replace("\f", "\n"))
    text = re.sub(r"\n\s*\d{1,3}\s+\d{1,3}\s*\n", "\n", text)
    text = re.sub(r"\s*\n[ \t]*\n\s*", "\n\n", text)
    text = re.sub(r"(?<=[.,!?])\n(?=(?:[2-9]|[1-3][0-9]) [A-Z])", "\n\n", text)
    # A page boundary inside a sentence is not a paragraph.
    return re.sub(r"(?<=[a-zA-Z‘’,;])\n\n(?=[a-z])", " ", text)


_LANGUAGES = {
    "a": "a.", "ga": "a.", "f": "f.", "r": "r.", "lot": "lot.", "yun": "yun.",
    "fr": "fr.", "nem": "nem.", "ital": "ital.", "ingl": "ingl.", "inga": "ingl.",
    "isp": "isp.", "xit": "xit.", "hind": "hind.", "goll": "goll.", "turk": "turk.",
    "ron": "yun.", "dot": "lot.", "lol": "lot.", "lngl": "ingl.",
    "mot": "lot.", "pot": "lot.", "yap": "yap.", "mo‘g‘": "mo‘g‘.", "port": "port.",
}
_PREFIX = re.compile(
    r"^(?:(?:1|I|P|Sh|II|III|IV|U)\s+)?(?:[(\[{1]|[A-Z]?[a-z]?[a-z]?\.\s*\d|"
    r"\d{1,2}[.:,]|[GJDFI]a\.|\}r\.|[A-Za-z]{1,4}\.\s*[^a-zA-Z])"
)
_BAD_ETYMON = re.compile(r"[0-9=+{}€£]|[a-z][A-Z]|(?:^| )X(?: |$)|[a-z]\.\s*[,.]|[,.]{2,}")
_ROMAN = re.compile(r"^(?:(?:I[IIV]*|P|Sh|NP|IP|TU|U|1U|11|111|1 1)(?:[.:]?\s+))(?=\S)")


def _etymology(text: str) -> tuple[str, str]:
    """Keep readable glosses. A damaged foreign root must never become the preview."""
    text = _ROMAN.sub("", text, count=1)
    text = re.sub(r"^(?:1[.:]|[TI]I?\.) +(?=[a-z])", "", text)
    text = re.sub(r"^(?:: *|1: +)", "", text)
    text = re.sub(r"^= *dek", "-dek", text)
    text = re.sub(r"^\{1\s+", "1 ", text)
    prefix = re.match(r"^\S{1,5}\.\s+.{0,90}?\)[;:]?\s+", text)
    if text.startswith(")") and prefix:
        return "", text[prefix.end():]
    if not _PREFIX.match(text):
        return "", text
    # Some grammatical notes and prose also begin with parentheses. Only
    # process a compact source note, never scan through into a later paragraph.
    note = text.split("\n\n", 1)[0][:280]
    lang_match = re.match(r"^(?:1 )?[(\[1{ }]*(?:qad\.\s*)?([A-Za-z‘]{1,5})\.", note)
    lang = _LANGUAGES.get(lang_match[1].lower(), "") if lang_match else ""
    numeric = re.match(r"^(?:1 )?[({1]?(?:\d{1,2}|[a-zA-Z]{0,2})[.:,][\s.,\d]+", note)
    dash = re.search(r"[—–]", note)
    etymological = re.match(r"^(?:\(?\s*1\s*)?\((?:[a-zA-Z0-9]{1,7}\.|[a-z‘’]{1,15}\s+[+4=])", note)
    compound = re.match(r"^1(?:[a-z‘’]{1,20}[.\s]|\([a-z‘’]{1,12}[.\s]|[0-9]+[,.])", note)
    if not (lang or numeric or dash or compound or etymological or re.search(r"\d[\d.,]", note[:24])):
        return "", text
    # Retain nested parentheses, e.g. the '(narsa)' in maksimum.
    end = re.search(r"[)\]}](?:\s*[)\]}])*(?=[\s,;:]|$)", note)
    if not end or end.end() >= len(text) or "\n\n" in text[:end.end()]:
        return "", text
    raw = note[:end.end()]
    body = text[end.end():].lstrip(" ,:;")
    if not body or (re.search(r"\. [A-Z][a-z]{2}", raw[9:end.start()]) and not dash and not lang):
        return "", text
    if not (lang or etymological or compound or re.search(r"[0-9]{2}|[0-9][.,]|[.,][0-9]|[,]{2}|[.]\s+[.,]", raw)):
        return "", text
    if not dash or dash.start() >= end.start():
        return "", body
    meaning = raw[dash.end():].rstrip(")]} ").strip(" –—")
    if not meaning or _BAD_ETYMON.search(meaning) or len(meaning) > 165:
        return "", body
    if meaning.count("(") > meaning.count(")"):
        meaning += ")" * (meaning.count("(") - meaning.count(")"))
    if len(_WORD.findall(meaning)) < 1:
        return "", body
    if lang:
        return f"[{lang} – {meaning}]", body
    # Do not invent a language where the source letter is illegible.
    return f"[{meaning}]", body


# The diamond separating examples in print was repeatedly read as a short
# lower-case sequence. Restrict replacement to the gap between sentences.
_EXAMPLE = re.compile(
    r"(?<=[.!?])\s+(?:(?:shi+|shsh|shish|ish|shia|sh|shshsh|m{2,}|mum|ti|tt|iii|"
    r"it|k|ia|sht|ishi|tish|iv|sha|shsha|isha|mem|shtsh|tsh|iti|ash|shishi|shaa|tash|shta|shiv|"
    r"=+|—{2,}|\*+)(?:[.=:])?)\s+(?=[A-Z«“(])"
)
_ISSUES = {
    "iv.": "shv.", "miv.": "shv.", "resh.": "rvsh.", "fol’k.": "folk.",
    "taqa. s.": "taql. s.", "taql.s.": "taql. s.", "und.s.": "und. s.",
    "s.t.": "s. t.", "pozt.": "poet.", "taql.s": "taql. s.",
    "an.": "ayn.", "tmar.": "tar.", "sh.k.": "sh. k.", "rvesh.": "rvsh.",
    "folek.": "folk.", "folok.": "folk.", "lozt.": "poet.", "shav.": "shv.",
    "tpaql.": "taql.", "Makon.": "Maqol.", "Gazetalan.": "Gazetadan.",
}
_LABEL = re.compile(r"(?<![\w‘’])(?:" + "|".join(map(re.escape, _ISSUES)) + r")(?=[\s,]|$)")
_ORDINAL = re.compile(r"^(?:\{?\s*)?(\d{1,2})[.)]?\s+(?=\S)")
_FIRST = re.compile(r"^((?:[a-z‘’]{1,9}\. ){0,5})1[.)]?\s+(?=\S)")


def _paragraphs(body: str) -> str:
    body = body.removeprefix(". ")
    body = re.sub(r"[\t \u00a0]+", " ", body)
    body = re.sub(r"\n\nZ(?=ayn\.|\.s\.)", "\n\n3 ", body)
    body = re.sub(r"\n\nb(?=\.?s\.|rvsh\.)", "\n\n6 ", body)
    body = re.sub(r"\n\n(?:Ya\.s\.|Ya\. s\.) t\.", "\n\n9 s. t.", body)
    body = re.sub(r"\n\n([23])\.?s\. t\.", r"\n\n\1 s. t.", body)
    body = re.sub(r"\n\n([45])…deb", r"\n\n\1 …deb", body)
    body = re.sub(r"(?m)^ *(\d+\))(?=…)", r"\1 ", body)
    chunks = [p.strip() for p in body.split("\n\n") if p.strip()]
    if not chunks:
        return ""
    markers = [_ORDINAL.match(p) for p in chunks]
    numbered = {i: int(m[1]) for i, m in enumerate(markers) if i and m and int(m[1]) <= 40}
    if 2 in numbered.values():
        # Normalize the first sense only where subsequent senses exist.
        # In the OCR source a single leading 1 can instead mean homonym I.
        first = re.sub(r"^1 (?=1[.)]? )", "", chunks[0])
        first = re.sub(r"^1: ", "1. ", first)
        first = _FIRST.sub(r"\g<1>1. ", first, count=1)
        # Put the marker before any leading pronunciation or usage label.
        first = re.sub(
            r"^(?!1\. |ayn\. |q\. )((?:\([^)]{1,78}\) )?(?:[a-z‘’0-9.,-]{1,12} ){1,7})1[.)] ",
            r"1. \1", first,
        )
        first = re.sub(r"^(\([^)]{1,78}\) )1[.)]? ", r"1. \1", first)
        first = re.sub(r"^([a-z‘’]{1,5}\. \([^)]{1,78}\) )1[.)] ", r"1. \1", first)
        if not first.startswith("1. ") and next(iter(numbered.values())) == 2:
            first = "1. " + first
        chunks[0] = first
        for i, n in numbered.items():
            chunks[i] = _ORDINAL.sub(f"{n}. ", chunks[i], count=1)
        # Both neighbouring markers must corroborate a misread digit.
        for i in range(2, len(chunks) - 1):
            prev, after = numbered.get(i - 1), numbered.get(i + 1)
            if prev and after == prev + 2 and (i in numbered or chunks[i].startswith("P ")):
                chunks[i] = re.sub(r"^(?:\d{1,2}\.|P) ", f"{prev + 1}. ", chunks[i])
    elif not re.match(r"^1[.)]", chunks[0]):
        chunks[0] = re.sub(r"^\{?1\s+(?=[A-Za-z])", "", chunks[0])
    return "\n\n".join(chunks)


def legacy_text(text: str) -> str:
    """The older digital edition already contains legible etymologies."""
    text = re.sub(r"^\s*(?:I|II|III)\s+", "", text)
    text = re.sub(r"\s+", " ", text.strip(" :")).replace("%n", "\n\n")
    text = re.sub(r"(\d+\))(?=[A-Z])", r"\1 ", text)
    text = re.sub(r"\s+([.,;)])", r"\1", text)
    text = re.sub(r"(?<=[A-Za-z])\.(?=[A-Z])", ". ", text)
    text = text.replace("alifbosininng", "alifbosining").replace("nnng", "ning")
    text = text.replace("G‘.-p.", "o‘.-p.").replace("o‘zbekiston", "O‘zbekiston")
    text = text.replace("s.t..", "s. t.").replace("s.t.", "s. t.").replace("sh.k.", "sh. k.")
    text = text.replace(". o‘zbek", ". O‘zbek").replace("[f. Z –", "[f. –")
    text = re.sub(r"\.{2,}", "…", text)
    text = re.sub(r"^1\) (\[[^\]]+\]) (?:1\) )?", r"\1 1) ", text)
    note = re.match(r"^\[[^\]]+\]\s*", text)
    if note:
        return note[0].strip() + " " + _paragraphs(text[note.end():].lstrip(" :"))
    return _paragraphs(text)


def clean_ocr(text: str, counts: Counter, entry_id: int | None = None) -> str:
    """The newer edition is hard-wrapped and includes printing debris."""
    text = _pages(spelling(text), counts) if "\n" in text or "\f" in text else spelling(text)
    text = re.sub(r"(?<!\n)\n(?!\n)|[ \t]+", " ", text).strip()
    etymon, text = repair_note(entry_id, text) or _etymology(text)
    text = _LABEL.sub(lambda m: _ISSUES[m[0]], text)
    text = re.sub(r"^((?:ayn|q)\. [a-z‘’-]+) P\.", r"\1 II.", text)
    text = re.sub(r" +", " ", text)
    text = text.replace("’‘", "‘").replace("‘’", "‘")
    text = fix_words(text)
    text = text.replace("€", "–").replace("£", "–")
    text = _EXAMPLE.sub(" ", text)
    text = re.sub(r"(?m) ‘$", "", text)
    text = re.sub(r"(?:^|\n\n)\s*=\s*(?=[A-Z])", " ", text)
    text = re.sub(r"(?<=\.)\s*=\s*(?=[A-Z«(])", " ", text)
    text = re.sub(r"(?<=[a-z‘])2(?=[ .!?,\n]|$)", "?", text)
    # Parenthetical speakers and subjects sometimes have a 1 in place of
    # their opening parenthesis. Require the closing mark as confirmation.
    text = re.sub(r"(?<!\w)\(?1([A-Za-z‘’]{2,}(?: [A-Za-z‘’]+){0,2}:?)\)", r"(\1)", text)
    text = re.sub(r"(?<!\w)1([A-Z][a-z‘’]+(?: [A-Za-z‘’]+)?:)[1(]", r"(\1)", text)
    text = re.sub(r"(?<!\w)1(?=[A-Z][a-z]+(?:ov|ev|va)\b)", "", text)
    text = re.sub(r"\b(\d{1,4})(?=asr|yil)", r"\1-", text)
    text = re.sub(r"\.{2,}", "…", text)
    text = re.sub(r"\s+([,.;?!])", r"\1", text)
    text = re.sub(r"(\() +", r"\1", text)
    text = re.sub(r"(?<=[a-z’‘])7(?=[ .!?»,\n]|$)", "?", text)
    text = re.sub(r"(?<=[a-z’‘])1(?=[ .!?»,\n]|$)", "!", text)
    text = re.sub(r"(?<=[a-zA-Z])0(?=[a-z‘])", "o", text)
    text = re.sub(r"(?<=[a-zA-Z])3(?=[a-z])", "z", text)
    text = re.sub(r"(?<!\w)60(?=[a-z‘])", "bo", text)
    text = re.sub(r"(?<=[a-z])\.(?=[A-Z])", ". ", text)
    text = text.replace("{", "(").replace("}", ")")
    # The example separator often adjoins an opening quote, a speaker
    # attribution or a dialogue dash. Wait until those have been repaired.
    text = re.sub(r"(?<=[.!?]) *(?:={1,2}(?:sh|a|i|t|sha|sht|shsh)?|shi|shsh|shish|sht) +(?=[A-Z…])", " ", text)
    text = re.sub(r"(?<=[.!?]) +={1,2} +\( *(?=[A-Z])", " (", text)
    text = re.sub(r"(?<=[.!?]) +(?:={1,2}|shish|shsh|shi|ish|sht|mm|it|ia) +[-–—] *(?=[A-Z])", " — ", text)
    text = re.sub(r"(?<=[.!?]) +(?:shish|shsh|shi|sht) +(?=…)", " ", text)
    text = _EXAMPLE.sub(" ", text)
    text = re.sub(r"\( +", "(", text)
    text = _paragraphs(text)
    return (etymon + " " + text).strip()
