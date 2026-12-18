# Dictionary data and quality checks

The app ships a read-only SQLite dictionary. Android and iOS can use the same
bundle without downloading word lists or contacting a dictionary service.
A row represents a headword with one or more related senses. Homonyms have
separate rows and IDs, so the row count includes repeated spellings.

The current release contains **32,577 entries** for **31,708 distinct
spellings**, plus 12,845 aliases. It restores 552 headings previously
embedded in other definitions and 340 earlier entries, with 583 new
supplementary senses. The editorial files include 3,452 guarded headword
changes, 1,248 reviewed opening notes and 716 targeted source corrections.
Another 11,093 changes to normalized passages cover 7,278 entries.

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

In the Q section, pages 295, 345 and 395 were out of sequence. The build
reattaches the split examples to *qorovul* and *quyulmoq*, keeping the
original IDs. Other recovered headings include *kuymanmoq*, *-oq* and
[*jayb*](https://www.uzlocal.uz/uz/articles/lexicon/explanatory/%D0%96%D0%90%D0%99%D0%91).
Two print credits were removed from *padarona* and *selsiy*. The source
credits A. Madvaliyev as a coauthor of the former section and author of the
latter section. Restored punctuation and speaker labels sometimes depend
on context where both transcriptions were damaged.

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
The search index preserves apostrophe placement so *og‘irlik* (weight) and
[*o‘g‘irlik*](https://uz.wiktionary.org/w/index.php?oldid=605317) (under
*o‘g‘irliq*) return different first results. Typing *ogirlik* offers both.
When a spelling has multiple matches the reader keeps the choices visible.
Search also accepts Ş, Ç, Ö and Ğ for sh, ch, o‘ and g‘, following the
[alternative alphabet table](https://gov.uz/oz/nurota/pages/yangilangan-alifbo).
These are input variants. The displayed headwords use the spellings of
the dictionary and the [Uzbek spelling rules](https://imlo.uz/collections/ozbek-tilining-asosiy-imlo-qoidalari).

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
offsets. It also follows every simple single-word redirect of the form
*ayn. word.* or *q. word.* to a reachable explanation. The current bundle
contains 454 such redirects. Longer references in examples, expressions
and numbered senses still require manual review. A full rebuild checks
source hashes, edit anchors, historical spellings and legacy matches.

When reviewing a new edit, inspect the full definition, its search preview
and any homonyms. Preserve uncertain material unless the surrounding text or a reliable reference supports a correction.
