"""Targeted repairs to OCR mistakes in the 2024 digital text."""

import re
from pathlib import Path

_EDITORIAL = Path(__file__).resolve().parent / "lexicon_data"
_REPAIRS = dict(
    row.split("\t") for row in (_EDITORIAL / "spellings.tsv").read_text(encoding="utf-8").splitlines()[1:]
)
_TOKEN = re.compile("[A-Za-z‘’0-9]+")
# Productive stems can have many case and possessive endings. These are
# unambiguous even when followed by a suffix, e.g. "fil’mlar" and "fil’mni".
_STEMS = {
    "evtiqod": "e’tiqod", "evtibor": "e’tibor", "mavlum": "ma’lum",
    "mavrif": "ma’rif", "mavno": "ma’no", "mavqul": "ma’qul", "mavmur": "ma’mur",
    "suvrat": "surat", "survat": "sur’at", "sanvat": "san’at", "tavlim": "ta’lim",
    "tavsir": "ta’sir", "tavrif": "ta’rif", "tavmir": "ta’mir", "tavkid": "ta’kid",
    "ob’ekt": "obyekt", "sub’ekt": "subyekt", "qaer": "qayer",
    "poezd": "poyezd", "yanvar’": "yanvar", "fevral’": "fevral", "aprel’": "aprel",
    "iyun’": "iyun", "iyul’": "iyul", "sentyabr’": "sentabr", "oktyabr’": "oktabr",
    "noyabr’": "noyabr", "dekabr’": "dekabr", "fil’m": "film", "kinofil’m": "kinofilm",
    "fel’eton": "felyeton", "fol’klor": "folklor", "pal’to": "palto", "palbto": "palto",
    "ital’yan": "italyan", "tsement": "sement", "tsilindr": "silindr", "tsirk": "sirk",
    "tsell": "sell", "tsiviliz": "siviliz", "tsex": "sex", "tsentr": "sentr",
    "konstrukts": "konstruks", "reaktsiya": "reaksiya", "lektsiya": "leksiya",
    "kontsert": "konsert", "frants": "frans", "aktsiya": "aksiya", "stantsiya": "stansiya",
    "funktsiya": "funksiya", "entsiklopedi": "ensiklopedi", "konferentsiya": "konferensiya",
    "sentyabr": "sentabr", "oktyabr": "oktabr", "xattiharakat": "xatti-harakat",
    "oziqovqat": "oziq-ovqat", "qayg‘ualam": "qayg‘u-alam",
    "oldisotdi": "oldi-sotdi", "kechakunduz": "kecha-kunduz", "ko‘zko‘z": "ko‘z-ko‘z",
    "evrop": "yevrop", "evro": "yevro", "etishtir": "yetishtir", "etkaz": "yetkaz",
    "engil": "yengil", "etuk": "yetuk", "etim": "yetim", "etarli": "yetarli",
    "egulik": "yegulik", "erdagi": "yerdagi", "erosti": "yerosti", "erto‘la": "yerto‘la",
    "etti": "yetti", "etmish": "yetmish", "elka": "yelka", "elmoya": "yelmoya",
    "elpi": "yelpi", "engmoq": "yengmoq", "engib": "yengib", "engdi": "yengdi",
    "enggan": "yenggan", "yengilelpi": "yengil-yelpi", "engilelpi": "yengil-yelpi",
    "yetimesir": "yetim-yesir", "etimesir": "yetim-yesir",
}
_STEM = re.compile("^(?:" + "|".join(map(re.escape, sorted(_STEMS, key=len, reverse=True))) + ")")
_TITLES = (
    "Yoshlik", "Mushtum", "Fan va turmush", "O‘zME", "Sharq yulduzi", "Saodat",
    "Qo‘shiqlar", "O‘TA", "Nurali", "Malikai ayyor", "O‘zbekiston qo‘riqlari",
    "Guldasta", "Yusuf va Ahmad", "Oysuluv", "Luqmoni Hakim", "Erali va Sherali",
    "Oq olma, qizil olma", "Murodxon", "Bahrom va Gulandom", "Alpomish", "Ravshan",
    "Qanotli so‘zlar", "Gulnorpari", "Boychechak", "O‘zbek tili darsligi", "Askiya",
    "Guliston", "Ertaklar", "Gulixiromon", "Nigor va Zamon", "Intizor", "Shirin bilan Shakar",
    "Gulshanbog‘", "Tohir va Zuhra", "Yodgor", "Go‘ro‘g‘lining tug‘ilishi", "Astronomiya",
    "Latifalar", "Hasanxon", "Rustamxon", "Zoologiya", "Go‘ro‘g‘li", "Yosh kuch",
    "Geografiya", "Aql aqldan quvvat oladi", "Anatomiya", "Politexnika lug‘ati", "Yunus pari",
    "Xushkeldi", "Bo‘tako‘z", "Ishchilar", "Rustam", "Zumrad va Qimmat", "Zulfizar bilan Avazxon",
    "Oltin beshik", "Logika", "Folklor", "Tafakkur", "Salomatlik", "Chalpak yoqqan kun",
    "Kuntug‘mish", "Kimyo", "Fiziologiya", "Latofat", "Shirin", "O‘tgan kunlar",
    "Hadis", "Fizika", "Adabiyot nazariyasi", "Muloqot", "Falsafa", "Qobusnoma",
    "Ish yuritish", "Yangi tarix", "Oltin olma", "Hayot va qonun", "O‘zbek adabiyoti",
    "Xalq durdonalari", "Balogardon", "Orzigul", "Bulbuligo‘yo", "Tanish basharalar",
    "Boburnoma", "Xamsa", "Iqtisodiyot nazariyasi", "Vatan adabiyoti", "Iqtisodiy geografiya",
    "Avazxon", "Geometriya", "Qunduz bilan Yulduz", "O‘qish kitobi", "Yangi texnika",
    "O‘zbekiston parrandachiligi", "O‘zbek adabiyoti tarixi", "Odam anatomiyasi va fiziologiyasi",
    "O‘zbekiston geografiyasi", "O‘zbek shoiralari", "Harorat", "Qahramonnoma", "Xoldorxon",
)
# Titles and periodicals recur throughout both editions. Limit recognition
# to the /end/ of a sentence and require an opening quote or its OCR residue.
_TITLES_BY_KEY = {name.lower(): name for name in _TITLES}
_TITLES_BY_KEY.update({
    "dan va turmush": "Fan va turmush", "eshlik": "Yoshlik",
    "yoshjihk": "Yoshlik", "fol’klor": "Folklor", "uta": "O‘TA",
    "o‘zm e": "O‘zME", "o‘zm3e": "O‘zME", "o‘zme3": "O‘zME", "ko‘zme": "O‘zME",
    "yta": "O‘TA", "kuta": "O‘TA", "yamd": "O‘zME", "y3md": "O‘zME", "yi3md": "O‘zME",
    "y3m3": "O‘zME", "y3mi": "O‘zME", "y3mo": "O‘zME", "o‘zm 3": "O‘zME", "o‘zm 2": "O‘zME",
    "o‘zmze": "O‘zME", "o‘zmzu": "O‘zME", "o‘zm u": "O‘zME", "mushtym": "Mushtum",
    "kmushtum": "Mushtum", "o‘shlik": "Yoshlik", "eyoshlik": "Yoshlik", "o‘yoshlik": "Yoshlik",
    "yoshliq": "Yoshlik", "yo.shjihk": "Yoshlik", "ksharq yulduzi": "Sharq yulduzi",
    "kalpomish": "Alpomish", "kshirin bilan shakar": "Shirin bilan Shakar",
    "yusuluv": "Oysuluv", "yuysuluv": "Oysuluv", "gulshanbor": "Gulshanbog‘",
    "mupojixoh": "Murodxon", "murolxon": "Murodxon", "kintizor": "Intizor",
    "uzbekiston qo‘riqlari": "O‘zbekiston qo‘riqlari", "g‘uldasta": "Guldasta",
})
_TITLE = re.compile(
    r"(?<![\w‘’])(?!^4 )(?:[«\"“(]|[kKaAxX4])\s*(?=(?-i:[A-Z]))("
    + "|".join(map(re.escape, _TITLES_BY_KEY))
    + r")(?:[a-z’‘1-5]{0,2}|»)[\"»”)]?(?=\s*[.,;!?…]|\s*$)", re.I | re.M,
)
# An inline title followed by a case suffix or the rest of a book title.
_EMBEDDED = re.compile(
    r"(?<!\w)[kx](Latofat|O‘zbek tili|Kimyo|Fizika|Geometriya|Xamsa|Boburnoma|"
    r"Hadis|Mustaqillik)[zraeij)](?=\b|ni\b|dan\b|ning\b|ga\b|da\b| )"
)
_CAPITALS = {
    "Uzbek": "O‘zbek", "Uzbekiston": "O‘zbekiston", "Uzbeksiton": "O‘zbekiston",
    "Urta": "O‘rta", "Uzga": "O‘zga", "Utgan": "O‘tgan",
    "Rulom": "G‘ulom", "Eulom": "G‘ulom", "Rulomjon": "G‘ulomjon", "Eulomjon": "G‘ulomjon",
    "Kahhor": "Qahhor", "Qodirii": "Qodiriy",
    "Uqituvchi": "O‘qituvchi", "Uquvchi": "O‘quvchi", "Usimlik": "O‘simlik",
    "Usimliklar": "O‘simliklar", "Uzbekcha": "O‘zbekcha", "Uzbekistonda": "O‘zbekistonda",
    "XalQ": "Xalq",
}


def _spell(match: re.Match) -> str:
    word = match[0]
    if word in _CAPITALS:
        return _CAPITALS[word]
    if len(word) < 3 or word.isupper():
        return word
    lower = word.lower()
    # Retain the distinct meanings of etmoq in davom ettirmoq and the
    # initial vowel of etimologiya. Hyphen components may be valid words
    # on their own, as in chang-chung and engil-bosh.
    if lower.startswith(("ettir", "etimolog")):
        return word
    if lower in {"engil", "haha", "chung"} and (
            match.string[match.end():match.end() + 1] == "-"
            or (match.start() and match.string[match.start() - 1] == "-")):
        return word
    result = _REPAIRS.get(lower)
    if not result:
        stem = _STEM.match(lower)
        if not stem:
            return word
        result = _STEMS[stem[0]] + lower[stem.end():]
    return result.capitalize() if word[0].isupper() else result


def fix_words(text: str) -> str:
    text = _TITLE.sub(lambda m: "«" + _TITLES_BY_KEY[m[1].lower()] + "»", text)
    text = _EMBEDDED.sub(r"«\1»", text)
    text = re.sub(r"(?<!\w)Er (?=Quyosh|sayyora|shari|aylan|kurrasi|yuz|usti|osti|bilan Oy)", "Yer ", text)
    text = re.sub(r"(?<!\w)er (?=yuz|usti|osti|shari|maydon|kurrasi)", "yer ", text)
    text = text.replace("sh. k. Joylashishi", "sh. k. joylashishi")
    text = text.replace("Erning Quyosh", "Yerning Quyosh")
    text = re.sub(r"\berga (?=tush|uril|yot|qo‘y|egil|yiqil|to‘kil|qada|tashla|qadal)", "yerga ", text)
    text = re.sub(r"\b([Bb]u|[Uu]|[Ss]hu|[Oo]‘sha|[Hh]amma|[Hh]ech|[Bb]ir) er(da|dan|ga)\b", r"\1 yer\2", text)
    text = _TOKEN.sub(_spell, text)
    text = re.sub(r"\b(kashf|ijro) yetilish", r"\1 etilish", text)
    text = text.replace("Egniga yengil bitmagan", "Egniga engil bitmagan")
    text = text.replace("chiroyli yengillar olib", "chiroyli engillar olib")
    return text
