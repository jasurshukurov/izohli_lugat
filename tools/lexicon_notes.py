"""Recover the boundary between an opening note and the definition in OCR text.

The anchors in notes.tsv match the result of spelling and line-wrap repair.
An optional [note] in the replacement is displayed separately from the body.
An unchanged replacement protects prose that could be mistaken for a note.
"""

import csv
from pathlib import Path
import re


_PATH = Path(__file__).resolve().parent / "lexicon_data" / "notes.tsv"
_PREFIX = re.compile(r"\[([^\[\]\n]{1,220})\](?: ([^\[\]\n]+))?")


def _load_notes(path: Path = _PATH) -> dict[int, tuple[str, str, str]]:
    notes = {}
    with path.open(encoding="utf-8", newline="") as stream:
        rows = csv.reader(stream, delimiter="\t", quoting=csv.QUOTE_NONE)
        if next(rows, None) != ["entry_id", "before", "after"]:
            raise ValueError("Unexpected columns in notes.tsv")
        for key, before, after in rows:
            entry_id = int(key)
            if entry_id <= 0 or entry_id in notes or not before or before != before.strip():
                raise ValueError(f"Invalid source note at {entry_id}")
            if not after or after != after.strip() or "  " in after:
                raise ValueError(f"Invalid replacement at {entry_id}")
            note = ""
            if after == r"\N":
                after = ""
            elif "[" in after or "]" in after:
                match = _PREFIX.fullmatch(after)
                if (not match or match[1] != match[1].strip()
                        or match[1].count("(") != match[1].count(")")):
                    raise ValueError(f"Malformed note at {entry_id}")
                note = f"[{match[1]}]"
                after = match[2] or ""
            notes[entry_id] = (before.replace(r"\n", "\n"), note, after)
    return notes


_NOTES = _load_notes()


def repair_note(entry_id: int | None, text: str) -> tuple[str, str] | None:
    """Apply a reviewed prefix only to the exact source entry it came from."""
    if entry_id not in _NOTES:
        return None
    before, note, after = _NOTES[entry_id]
    if not text.startswith(before):
        raise ValueError(f"Stale source note at {entry_id}")
    # Keep an existing paragraph break if the prefix includes an entire sense.
    tail = text[len(before):]
    if after and tail and not tail[0].isspace():
        tail = " " + tail
    body = (after + tail).strip()
    if not body:
        raise ValueError(f"Missing definition after note at {entry_id}")
    return note, body
