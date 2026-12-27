#!/usr/bin/env python3
"""
Builds app/src/main/assets/offline_dict.db from the CC BY 4.0 Open English WordNet
subset (source == 'oewn') of CloudBytes-Academy/English-Dictionary-Open-Source v2.1.1.

Requires only Python 3 standard library (no pip packages).
The generated SQLite database is gitignored and compressed inside the APK.
"""
from __future__ import annotations

import gzip
import json
import os
import sqlite3
import sys
import tempfile
import urllib.request
from pathlib import Path

RELEASE_URL = (
    "https://github.com/CloudBytes-Academy/English-Dictionary-Open-Source/"
    "releases/download/v2.1.1/dictionary.jsonl.gz"
)

REPO_ROOT = Path(__file__).resolve().parent.parent
OUTPUT_DB = REPO_ROOT / "app" / "src" / "main" / "assets" / "offline_dict.db"

POS_RANK = {
    "noun": 0,
    "verb": 1,
    "adjective": 2,
    "adverb": 3,
}


def pick_text(value) -> str | None:
    if value is None:
        return None
    if isinstance(value, str):
        cleaned = " ".join(value.split()).strip()
        return cleaned if cleaned else None
    if isinstance(value, list):
        for item in value:
            t = pick_text(item)
            if t:
                return t
    return None


def main() -> int:
    force = "--force" in sys.argv[1:]
    if OUTPUT_DB.exists() and OUTPUT_DB.stat().st_size > 0 and not force:
        print(f"Offline dictionary already present: {OUTPUT_DB} ({OUTPUT_DB.stat().st_size:,} bytes)")
        return 0

    OUTPUT_DB.parent.mkdir(parents=True, exist_ok=True)

    with tempfile.TemporaryDirectory(prefix="wordwhisper-dict-") as tmp_dir:
        gz_path = Path(tmp_dir) / "dictionary.jsonl.gz"
        tmp_db = Path(tmp_dir) / "offline_dict.db"

        print(f"Downloading {RELEASE_URL}...")
        req = urllib.request.Request(RELEASE_URL, headers={"User-Agent": "WordWhisper-Builder"})
        with urllib.request.urlopen(req, timeout=120) as resp, open(gz_path, "wb") as out:
            while True:
                chunk = resp.read(1024 * 64)
                if not chunk:
                    break
                out.write(chunk)
        print(f"Downloaded {gz_path.stat().st_size:,} bytes.")

        # Keep one crisp primary entry per lowercase word (preferring entries with an example
        # and common parts of speech).
        best_entries: dict[str, tuple[int, int, str | None, str, str | None]] = {}
        sample_printed = False
        oewn_rows = 0

        with gzip.open(gz_path, "rt", encoding="utf-8") as fh:
            for line in fh:
                line = line.strip()
                if not line:
                    continue
                row = json.loads(line)
                if row.get("source") != "oewn":
                    continue
                oewn_rows += 1
                if not sample_printed:
                    print(f"Sample oewn keys: {sorted(row.keys())}")
                    sample_printed = True

                raw_word = pick_text(row.get("word"))
                definition = pick_text(row.get("definition") or row.get("meaning") or row.get("gloss"))
                if not raw_word or not definition:
                    continue

                word = raw_word.lower()
                # Skip multi-word idioms/phrases to keep the DB compact and focused.
                if " " in word or len(word) < 2 or len(word) > 32:
                    continue

                pos = pick_text(row.get("part_of_speech") or row.get("pos") or row.get("wordtype"))
                if pos:
                    pos = pos.lower()
                example = pick_text(row.get("example") or row.get("examples"))

                has_example_rank = 0 if example else 1
                pos_rank = POS_RANK.get(pos or "", 4)
                candidate = (has_example_rank, pos_rank, pos, definition, example)

                existing = best_entries.get(word)
                if existing is None or (has_example_rank, pos_rank) < (existing[0], existing[1]):
                    best_entries[word] = candidate

        print(f"Parsed {oewn_rows:,} OEWN rows -> {len(best_entries):,} unique single-word entries.")
        if not best_entries:
            raise RuntimeError("No OEWN entries extracted from dictionary.jsonl.gz")

        conn = sqlite3.connect(tmp_db)
        try:
            cur = conn.cursor()
            cur.execute("PRAGMA page_size = 4096;")
            cur.execute("PRAGMA journal_mode = OFF;")
            cur.execute(
                """
                CREATE TABLE entries (
                    word TEXT PRIMARY KEY,
                    partOfSpeech TEXT,
                    definition TEXT NOT NULL,
                    example TEXT
                ) WITHOUT ROWID
                """
            )
            cur.executemany(
                "INSERT INTO entries (word, partOfSpeech, definition, example) VALUES (?, ?, ?, ?)",
                [
                    (word, pos, definition, example)
                    for word, (_, _, pos, definition, example) in sorted(best_entries.items())
                ],
            )
            conn.commit()
            cur.execute("VACUUM;")
        finally:
            conn.close()

        # Verify key literary test words are present.
        check_words = ["ephemeral", "phlegmatic", "serendipity", "ubiquitous", "obfuscate", "rendezvous", "quell"]
        vconn = sqlite3.connect(tmp_db)
        try:
            vcur = vconn.cursor()
            missing = [
                w for w in check_words
                if vcur.execute("SELECT 1 FROM entries WHERE word = ?", (w,)).fetchone() is None
            ]
            if missing:
                print(f"WARNING: Missing sample words: {missing}")
            else:
                print("Verified all 7 literary sample words are present.")
        finally:
            vconn.close()

        os.replace(tmp_db, OUTPUT_DB)

    print(f"Saved: {OUTPUT_DB} ({OUTPUT_DB.stat().st_size:,} bytes)")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
