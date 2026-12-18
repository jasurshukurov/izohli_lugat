# Dictionary data and quality checks

The app ships a read-only SQLite dictionary. Android and iOS can use the same
bundle without downloading word lists or contacting a dictionary service.
A row represents a headword with one or more related senses. Homonyms have
separate rows and IDs, so the row count includes repeated spellings.

The dictionary in this branch contains **32,662 entries** for **31,734 distinct
spellings**, plus 12,908 aliases. It restores 559 headings previously
embedded in other definitions and 340 earlier entries, with 661 supplementary
articles. The editorial files include 3,461 guarded headword changes,
1,248 reviewed opening notes and 728 corrections to source passages.
The 21,893 changes in `readings.tsv` cover 11,477 entries. A passage can
require several edits.

## Source material

The original title page identifies *O‘zbek tilining izohli lug‘ati* and
O‘zbekiston Respublikasi Fanlar akademiyasi, Alisher Navoiy nomidagi Til va
adabiyot instituti. It credits E. Begmatov, A. Madvaliyev, N. Mahkamov,
T. Mirzayev (rahbar), N. To‘xliyev, E. Umarov, D. Xudoyberganova and A. Hojiyev.
The [bibliography of the Uzbek dictionary project](https://www.ozbek-tili-uyushmamushtarak-lugati.uz/manba_root)
identifies the five-volume edition published by “O‘zbekiston milliy
ensiklopediyasi” Davlat ilmiy nashriyoti in Tashkent, 2006–2008. The printed
work's “80,000+” description covered the full reference work. This app contains
a partial digital transcription. The exact printing used for each file is
unknown.

Both input databases already appeared in this repository. The build pins and
checks their SHA-256 hashes in [lexicon.py](../tools/lexicon.py).

| Input | Contents | Use |
| --- | --- | --- |
| [2024 dictionary.sqlite](https://github.com/jasurshukurov/izohli_lugat/blob/7973945978be05b837f85ec1eb937cfae3cc6d2b/app/src/main/assets/dictionary.sqlite) | 31,126 Latin-script rows | Baseline IDs, headwords, definitions and examples |
| [2019 A.sqlite](https://github.com/jasurshukurov/izohli_lugat/blob/5005d60c4e8ee45d757e432973a088adfc5f7e6a/app/src/main/assets/A.sqlite) | 5,789 Cyrillic rows for А, Б, В and Г | Earlier digital text for overlapping entries and recovery of missing senses |

Editors checked spellings and disputed word boundaries against the two
versions, repeated examples, the [Uzbek spelling dictionary](https://imlo.uz/),
[Uzbek Hunspell](https://github.com/u2b3k/uz-hunspell/tree/a27cccf4f7dd06734b0bc66d56ce759f9fc28b61),
and [Uzbek Wiktionary](https://uz.wiktionary.org/) including a local December
2026 reference snapshot. Examples include [syomka](https://imlo.uz/word/syomka)
and [inyeksiya](https://imlo.uz/word/inyeksiya). The build consumes none of
these external resources. Newly written supplementary senses have individual
reference links in [supplements.tsv](../tools/lexicon_data/supplements.tsv).
The original databases remain the source of the literary examples. For
example, damaged initials for [G‘afur G‘ulom](https://theart.uz/shaxs/gafur-gulom/)
were repaired where a cited title identifies *Shum bola* or *Tirilgan murda*.
Roman numerals in chemical entries follow the historical group notation
used by the dictionary. Compare [disproziy](https://izoh.uz/word/disproziy),
[kalsiy](https://mylab.uz/elements/views?id=20) and
[marganes](https://mylab.uz/elements/views?id=25). The unreadable group
label for [toriy](https://izoh.uz/word/toriy) was omitted.
A two-way pointer between *semitologiya* and *somiyshunoslik* was resolved
using the neighboring *somiyshunos* entry and the cited *semitolog* gloss.

### Corrections since Android 4.0

The revised book retains all 32,577 IDs, 12,845 alias pairs and 37,205
search keys from 4.0. It adds 85 articles. Nine saved headings change,
each with the old spelling kept as a search alias. The definitions of
8,419 existing IDs change, including punctuation and spacing. The IDs of
the other headings keep their relative order in the index.

Seven more headings were embedded in other articles.
The new entry [*j-lovchilar*](https://lib.utu-ranch.uz/media/files/2024/08/22/OZBEK_TILINING_OQUV_IMLO_LUGATI.pdf#page=153)
starts where *jihozlamoq* ended, and [*nas*](https://uz.wiktionary.org/w/index.php?oldid=614266)
was split from *naryad*. The other five are [*ko‘paytma*](https://uz.wiktionary.org/w/index.php?oldid=573619),
[*xay*](https://ziyouz.com/books/uzbek_tilining_izohli_lugati/O%27zbek%20tilining%20izohli%20lug%27ati%20-%20X.pdf#page=8), [*yoshlay*](https://api.ziyonet.uz/uploads/books/696768/5b06894adc745.pdf?8a3rmFpDmPT0SjykcXPlt=#page=60),
[*do‘q*](https://uz.wiktionary.org/w/index.php?oldid=638091) and [*xo‘sh*](https://uz.wiktionary.org/w/index.php?oldid=607429).
A heading broken across the headword and definition
is now [*industriyalashmoq*](https://imlo.uz/uz/word/industriyalashmoq).
The search index also accepts *industrlashmoq* and the old label *industr*.

Saved entries follow their original definition. For example, ID 30544
contains the examples [*yig‘iq soch* and *yig‘iq gap*](https://izoh.uz/word/yig%E2%80%98iq).
It now displays *yig‘iq*. Its old heading [*yiriq*](https://izoh.uz/word/yiriq)
has its own entry for a split or crack. Searching *yiriq* shows that
definition first and keeps the previous match available. The same distinction
applies to *yig‘ilmoq* and [*yirilmoq*](https://uz.wiktionary.org/w/index.php?oldid=596752).
The two senses of [*objo‘sh*](https://uz.wiktionary.org/w/index.php?oldid=578382)
also retain their original ID and can be found with *obijo‘sh*.
The original example under ID 29987 belongs to [*yo*](https://uz.wiktionary.org/w/index.php?oldid=596777).
The earlier label *yop* still finds it. The split between [*qor*](https://ziyouz.com/books/uzbek_tilining_izohli_lugati/O%27zbek%20tilining%20izohli%20lug%27ati%20-%20Q.pdf#page=141)
and [*qoraqo‘tir*](https://ziyouz.com/books/uzbek_tilining_izohli_lugati/O%27zbek%20tilining%20izohli%20lug%27ati%20-%20Q.pdf#page=147) keeps the latter under ID 21021.
Two older articles about [braiding](https://uz.wiktionary.org/w/index.php?oldid=580260) both use *o‘rmoq*.
They overlap in meaning but have different wording and examples. Both
IDs, 16713 and 50416, still work in personal lists.

Each correction in `readings.tsv` names the ID, headword and a passage
that must occur exactly once at that step. This matters for *er* and *yer*,
which can both be valid in the same article. The examples in
[*uzatmoq*](https://uz.wiktionary.org/w/index.php?oldid=638884) describe
marriage, while [*o‘lpon*](https://izoh.uz/word/o%E2%80%98lpon) refers to
a tax on land. Other checks cover the fraction in
[*chaksa*](https://izoh.uz/word/chaksa), the wording in
[*koranda*](https://izoh.uz/word/koranda) and the examples under
[*rostgo‘y*](https://izoh.uz/word/rostgo%E2%80%98y).
In *ko‘ngil*, a quotation from Said Ahmad’s *Qadrdon dalalar* spans
[pages 459 and 460](https://www.ziyouz.com/books/uzbek_tilining_izohli_lugati/O%27zbek%20tilining%20izohli%20lug%27ati%20-%20K.pdf#page=173).
We joined the lines and used the comma after *O‘lmasam* shown in
[Rahmatullayev’s entry for *ko‘ngildan chiqarmoq*](https://tilbilig.uz/media/pdf-lugatlar/Ozbek_tilining_izohli_frazeologik_lugati.pdf/#page=160).
Where surviving quotations disagree about a credit or the spelling of a
title, the article keeps its own source reading. The automated checks below
cannot establish the accuracy of every quotation or attribution.

In the Q section, pages 295, 345 and 395 were out of sequence. The build
reattaches the split examples to *qorovul* and *quyulmoq*, keeping the
original IDs. Other recovered headings include *kuymanmoq*, *-oq* and
[*jayb*](https://www.uzlocal.uz/uz/articles/lexicon/explanatory/%D0%96%D0%90%D0%99%D0%91).
Two print credits were removed from *padarona* and *selsiy*. The source
credits A. Madvaliyev as a coauthor of the former section and author of the
latter section. Restored punctuation and speaker labels sometimes depend
on context where both transcriptions were damaged.

The same page-order check reassembles the ends of
[*simob*](https://uz.wiktionary.org/w/index.php?oldid=634850), [*suhbatoro*](https://uz.wiktionary.org/w/index.php?oldid=589708) and
[*sotsializm*](https://uz.wiktionary.org/w/index.php?oldid=612771) and a further sequence covering
[*taqriz*](https://uz.wiktionary.org/w/index.php?oldid=620568), [*tikilmoq*](https://uz.wiktionary.org/w/index.php?oldid=591772),
[*tolmoq*](https://uz.wiktionary.org/w/index.php?oldid=592309), [*to‘ngak*](https://uz.wiktionary.org/w/index.php?oldid=615098) and
[*tumoq*](https://uz.wiktionary.org/w/index.php?oldid=593255). Each edge checks the exact words on both
sides of a page break before moving the passage.

Other checks cover the opening example of [*po‘stak*](https://uz.wiktionary.org/w/index.php?oldid=620841),
the second meaning of [*ma’yus*](https://uz.wiktionary.org/w/index.php?oldid=626744), the subpoints of
[*mudofaa qilmoq*](https://uz.wiktionary.org/w/index.php?oldid=618406) and the four distinct uses of
[*yozmoq*](https://uz.wiktionary.org/w/index.php?oldid=640372). An example in *ter* retains the spelling
*bilaan* found in the [printed quotation](https://ziyouz.com/books/uzbek_tilining_izohli_lugati/O%27zbek%20tilining%20izohli%20lug%27ati%20-%20T.pdf#page=132). Corrections of
author and title readings include [Zafar Diyor](https://n.ziyouz.com/portal-haqida/xarita/o-zbek-ziyolilari/zafar-diyor-1912-1946),
[T. Z. Zohidov](https://www.academy.uz/uz/page/pdf/zohidov-tesha-zohidovich#page=1),
[Sadulla Siyoyev](https://ziyouz.uz/ozbek-nasri/sadulla-siyoyev/?lng=lat)
and [*Ufq*](https://kitobxon.com/oz/kitob/ufq).

The revised examples use the [Joule–Lenz law](https://journal.namspi.uz/articles_public_file/67dff07e1bc05c260810d57b895cf2f4.pdf#page=5),
the chemical symbols [Na and N](https://izoh.uz/word/simvol),
the historical [eighth century](https://til.uz/ru/soz/xalifalik/) and the
[origin of the word *hamburger*](https://www.etymonline.com/word/hamburger).
The planetary entries distinguish [the eight planets](https://science.nasa.gov/solar-system/planets/)
from [Pluto's historical and current classifications](https://science.nasa.gov/dwarf-planets/pluto/facts/).
The supplementary meaning of [*sariq*](https://izoh.uz/word/sariq) describes
[jaundice](https://www.nhs.uk/conditions/jaundice/). An earlier newspaper
claim under *sarg‘ayma* is marked as a quotation. The letter in the
*na’matak* example denotes [vitamin C](https://medlineplus.gov/druginfo/natural/839.html).

The [Uzbek educational corpus](https://uzschoolcorpara.uz/uz/Dictionary?q=sovitkich)
helped resolve temperature symbols in *sovitkich*. For *funt*, the weight
conversions follow [NIST tables](https://www.nist.gov/document/2025-nist-handbook-133-appendix-e#page=20),
the [historical metrology tables](https://history.niv.ru/doc/encyclopedia/soviet-historical/articles/131/metrologiya.htm)
and the [museum of scales and measures](https://museum.vzvt.ru/istoriya/takie-raznye-vesy/aptechnye-vesy-i-mery/).
Examples of former currencies follow the European Central Bank records for
[Ireland](https://www.ecb.europa.eu/euro/exchange/ir/html/index.en.html)
and [Cyprus](https://www.ecb.europa.eu/euro/changeover/cyprus/html/index.ga.html).
The *singa* entry omits a damaged example that confused
[scurvy](https://www.nhs.uk/conditions/scurvy/) with
[rickets](https://www.nhs.uk/conditions/rickets-and-osteomalacia/).

The text may still contain transcription errors, incomplete examples, and
missing words. Spelling checks and structural validation cannot certify every
quotation or interpretation against print. This documentation records
provenance and makes no determination about publication rights.

## Verify or regenerate

Use Python 3.10 or newer with its standard SQLite module. Run from the repository
root. Verification of the bundled file needs no Git history or network.

~~~sh
python3 tools/lexicon.py
python3 -m unittest discover -s tools -p 'test_lexicon*.py'
~~~

For a full source comparison, use a checkout containing both commits above.
The command below rebuilds in temporary storage and compares every ordered
entry and alias by SHA-256. It also regenerates and checks every index row.

~~~sh
python3 tools/lexicon.py --verify-sources
~~~

To regenerate the checked-in bundle after editing reviewed data, run the
following commands. The Java parity test requires a JDK.

~~~sh
python3 tools/lexicon.py --build
python3 -m unittest discover -s tools
~~~

For a shallow checkout, pass local copies of the two original Git blobs.
The hashes must match. The output can be a separate file for review.

~~~sh
python3 tools/lexicon.py --build \
  --source /path/to/original/dictionary.sqlite \
  --legacy /path/to/original/A.sqlite \
  --asset /path/to/preview.sqlite
~~~

Builds are checked in a temporary directory on the destination filesystem
before replacing the output. SQLite page layout can differ between library
versions. The CLI reports a digest of the ordered logical data so these
differences do not affect comparisons.

## Stable identifiers and search

The schema has SQLite user version 1. The app stores user data separately.

| Table | Purpose |
| --- | --- |
| izohli(id, latin, latin_def) | Canonical spelling and formatted explanation |
| alias(entry_id, word) | Old input strings, Cyrillic spellings and alternate forms |
| browse(position, entry_id, initial, preview) | Uzbek alphabetical order, initial letter and one-based preview offset |
| search(folded, normalized, entry_id, canonical) | Search with or without apostrophes, including Cyrillic input |
| phrase(folded, entry_id, preview) | One-based character offset of an expression in the full article |

The 2024 IDs survive spelling and text changes. Two title-page fragments
and two redundant records were removed. Twenty other fragments were joined
to their original entries. An older spelling remains available for migration,
even when the corrected spelling differs, such as *lukeat* → *lug‘at*. The
first word of a title-page credit, *alisher*, has no dictionary definition.
For homonyms and ambiguous old spellings, canonical results and the curated
primary meanings take precedence.

An alias can also point to a form or phrase explained inside another entry.
For example, *assalomu alaykum* and *va alaykum assalom* both appear under
*alaykum*. The source lists *sog‘liq* under *sog‘lik*, consistent with
[the spelling redirect](https://uz.wiktionary.org/w/index.php?oldid=405571)
and [the main entry](https://uz.wiktionary.org/w/index.php?oldid=621811).
For 24 indexed expressions, both the search preview and the reader begin
at the matching passage. For example, *ko‘zingga qara* starts at character
6,343 of *ko‘z*. SQLite counts Unicode characters from one. The apps convert
that position to a zero-based UTF-16 offset in the original text. An alias
without a matching passage still opens the article normally.
The search index preserves apostrophe placement so *og‘irlik* (weight) and
[*o‘g‘irlik*](https://uz.wiktionary.org/w/index.php?oldid=605317) (under
*o‘g‘irliq*) return different first results. Typing *ogirlik* offers both.
When a spelling has multiple matches the reader keeps the choices visible.
Search also accepts Ş, Ç, Ö and Ğ for sh, ch, o‘ and g‘, following the
[alternative alphabet table](https://gov.uz/oz/nurota/pages/yangilangan-alifbo).
These are input variants. The displayed headwords use the spellings of
the dictionary and the [Uzbek spelling rules](https://imlo.uz/collections/ozbek-tilining-asosiy-imlo-qoidalari).

Both apps remove quotation marks, surrounding sentence punctuation and
stress accents when looking up pasted words. This happens before converting
an initial Cyrillic *е*, so *‘ер’* finds *yer*. An indexed spelling such as
*БЕГИМ:* keeps its literal match. The final apostrophe in *yog‘* and the
hyphen in *avto-* remain significant.
Find inside a definition accepts the same stress marks and presentation
selectors. It keeps punctuation in the query and maps highlights back to
the displayed text, including a trailing letter mark in *bog‘*.

For an inflected word, the apps try a headword and then an exact alias
before looking for forms with omitted apostrophes. For example, *соғлиқни*
can reach *sog‘lik* through *sog‘liq*. A small set of common verb stems also
covers present-tense endings. For *aytaman*, both apps show *aytmoq* ahead
of the substring match *qaytaman*. Pressing Return leaves that choice open.
Searching for *qaytaman* itself still finds the dictionary entry directly.
Search within favorites and history stays limited to the user's own lists.

The 2019 alignment restores 5,443 overlapping definitions and adds 340 earlier
entries with IDs equal to 32,000 plus the old ID. Four other 2019 fragments
belong to adjacent entries. Two note-only rows keep their original spellings
as aliases of complete entries. IDs from 40,001 identify headings split from
the middle of a definition. IDs 50,001 through 50,999 are for supplementary
senses. Never renumber existing records to fill gaps.

Display text uses U+2018 in *o‘* and *g‘*, U+2019 for the tutuq belgisi in
*ma’no*, and two line feeds between paragraphs. A readable opening etymology
goes in square brackets. Unreadable foreign-letter fragments are omitted
where the boundary is clear. The first line of the definition follows the
note with one space. Major sense markers use decimal numbers and a period.
Inline subpoints, grammatical labels and cross-references retain their roles.
After the guarded edits, the formatter spaces speaker dashes and the
dashes around attributions. Tests cover hyphenated affixes, date ranges,
temperatures and the opening etymology.

## Editing and review

The tab-separated files in [tools/lexicon_data](../tools/lexicon_data) are
UTF-8 with a single header row and literal quotation marks. The last field
can represent an empty string with `\N` and a trailing space in a
passage with `\s`. Keep existing IDs. Use the narrowest applicable change and
preserve example attributions.

| File | Editorial input |
| --- | --- |
| legacy.tsv | Manually paired 2019 and 2024 rows whose spelling or homonyms prevent an unambiguous automatic match |
| headwords.tsv | Exact 2024 headword before and corrected display spelling after |
| splits.tsv | Parent ID, zero-based Unicode character offset, exact discarded print marker, new ID and word |
| passages.tsv | Literal source text before and after an edit, after splitting and rejoining rows and before Unicode conversion. Write line and page breaks as literal backslash-n and backslash-f |
| notes.tsv | Exact damaged opening text after line-wrap removal and its reviewed replacement |
| readings.tsv | Corrections to the normalized text of either source. Each row must match the entry ID, the heading and one unique passage. Use literal backslash-n for a line break and list dependent corrections in order |
| spellings.tsv | Whole-token OCR corrections using display apostrophes. Check ambiguous terms in context before applying a rule globally |
| senses.tsv | Checked sequences of misread major sense markers in source order |
| supplements.tsv | Stable ID, word, original gloss and evidence URL |
| primary.tsv | A restored sense that should lead other entries with exactly the same spelling |

The validator checks SQLite integrity, foreign keys, coverage, literal
headword edits, split and supplemental IDs, Unicode and paragraph formatting,
accidental duplicate rows, numbering gaps, paired guillemets, repeated
apostrophes, parentheses in notes and body text, search keys, order and preview
offsets. It follows 614 single-word redirects of the form *ayn. word.*
or *q. word.* to a reachable explanation, including qualified forms.
It checks 4,834 inline references for a matching heading or alias. For
example, *echkisoqol* leads to *takasoqol*, and *tintish* to *tintimoq*.
The numbers in an older citation can refer to positions in the printed
edition. Multiple printed senses sometimes share an article or have
separate IDs here. Interpreting these numbers and longer expressions
still requires editorial review. A full rebuild checks source hashes,
edit anchors, historical spellings and legacy matches.

When reviewing a new edit, inspect the full definition, its search preview
and any homonyms. Preserve uncertain material unless the surrounding text or a reliable reference supports a correction.
