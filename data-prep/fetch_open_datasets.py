#!/usr/bin/env python3
"""
Fetches openly licensed upstream datasets into HSK_DATA_CACHE (default: private per-user
~/.cache/hsk-revision/datasets-cache) and generates src/main/resources/data/hsk-vocab-1-9.json
in the normalized schema expected by OfflineDataSeeder, data-prep/build_offline_datasets.py,
and data-prep/build_lessons.py.

Upstream open-source datasets:
- HSK 3.0 (2025/2026 syllabus, 11,000 entries): itsyujay/hsk3-vocabulary (CC BY 4.0)
- CC-CEDICT: MDBG (CC BY-SA 4.0)
- Make Me a Hanzi: skishore/makemeahanzi (Arphic Public License / LGPL)
- Tatoeba Mandarin-English corpus: downloads.tatoeba.org (CC BY 2.0 FR)
"""

import bz2
import json
import re
import tarfile
import urllib.error
import urllib.request
from collections import Counter
from pathlib import Path

from secure_cache import (
    atomic_exclusive_write,
    default_cache_dir,
    ensure_private_cache_dir,
    has_valid_cached_file,
    open_regular_file,
)

REPO_ROOT = Path(__file__).resolve().parent.parent
DATA_OUT = REPO_ROOT / "src" / "main" / "resources" / "data"
CACHE_DIR = default_cache_dir("datasets-cache", "HSK_DATA_CACHE")

HSK3_WORDS_URL = "https://raw.githubusercontent.com/itsyujay/hsk3-vocabulary/main/dist/hsk3_words.json"
CEDICT_URL = "https://www.mdbg.net/chinese/export/cedict/cedict_1_0_ts_utf-8_mdbg.txt.gz"
MMH_DICT_URL = "https://raw.githubusercontent.com/skishore/makemeahanzi/master/dictionary.txt"
MMH_GRAPHICS_URL = "https://raw.githubusercontent.com/skishore/makemeahanzi/master/graphics.txt"
TATOEBA_CMN_URL = "https://downloads.tatoeba.org/exports/per_language/cmn/cmn_sentences.tsv.bz2"
TATOEBA_ENG_URL = "https://downloads.tatoeba.org/exports/per_language/eng/eng_sentences.tsv.bz2"
TATOEBA_LINKS_URL = "https://downloads.tatoeba.org/exports/per_language/cmn/cmn-eng_links.tsv.bz2"
TATOEBA_ALL_LINKS_URL = "https://downloads.tatoeba.org/exports/links.tar.bz2"

TONE_MAP = {
    "a": "āáǎàa",
    "e": "ēéěèe",
    "i": "īíǐìi",
    "o": "ōóǒòo",
    "u": "ūúǔùu",
    "ü": "ǖǘǚǜü",
}

TONE_MARK_TO_BASE = {
    "ā": ("a", 1), "á": ("a", 2), "ǎ": ("a", 3), "à": ("a", 4),
    "ē": ("e", 1), "é": ("e", 2), "ě": ("e", 3), "è": ("e", 4),
    "ī": ("i", 1), "í": ("i", 2), "ǐ": ("i", 3), "ì": ("i", 4),
    "ō": ("o", 1), "ó": ("o", 2), "ǒ": ("o", 3), "ò": ("o", 4),
    "ū": ("u", 1), "ú": ("u", 2), "ǔ": ("u", 3), "ù": ("u", 4),
    "ǖ": ("ü", 1), "ǘ": ("ü", 2), "ǚ": ("ü", 3), "ǜ": ("ü", 4),
    "ń": ("n", 2), "ň": ("n", 3), "ǹ": ("n", 4),
    "ḿ": ("m", 2),
}

POS_ABBR = {
    "noun": "n.",
    "verb": "v.",
    "adjective": "adj.",
    "adverb": "adv.",
    "pronoun": "pron.",
    "numeral": "num.",
    "classifier": "m.",
    "numeral-classifier": "num.-m.",
    "preposition": "prep.",
    "conjunction": "conj.",
    "particle": "part.",
    "interjection": "interj.",
    "onomatopoeia": "onom.",
    "prefix": "pref.",
    "suffix": "suff.",
}

EXPECTED_LEVEL_COUNTS = {
    1: 300,
    2: 200,
    3: 500,
    4: 1000,
    5: 1600,
    6: 1800,
    7: 5600,
}

USER_AGENT = "hsk-revision-dataprep/1.0 (+https://github.com/jubbathejack/HSK-revision)"


def download_file(url: str, dest: Path) -> None:
    """Downloads a remote file to dest using exclusive temporary creation inside a private cache."""
    if has_valid_cached_file(dest):
        print(f"Using cached {dest.name} ({dest.stat().st_size:,} bytes)")
        return
    print(f"Downloading {url} -> {dest.name} ...")
    req = urllib.request.Request(url, headers={"User-Agent": USER_AGENT})
    with urllib.request.urlopen(req, timeout=120) as resp, atomic_exclusive_write(dest, mode="wb") as out:
        while chunk := resp.read(65536):
            out.write(chunk)
    print(f"Downloaded {dest.name} ({dest.stat().st_size:,} bytes)")


def download_tatoeba_links(cmn_path: Path, eng_path: Path, dest: Path) -> None:
    """Downloads per-language cmn-eng links, falling back to filtering the global links archive."""
    if has_valid_cached_file(dest):
        print(f"Using cached {dest.name} ({dest.stat().st_size:,} bytes)")
        return
    try:
        download_file(TATOEBA_LINKS_URL, dest)
        return
    except urllib.error.HTTPError as err:
        if err.code != 404:
            raise
        print("cmn-eng_links.tsv.bz2 not found (404); falling back to filtering global links.tar.bz2 ...")

    cmn_ids = set()
    with open_regular_file(cmn_path, "rb") as raw_cmn, bz2.open(raw_cmn, "rt", encoding="utf-8") as f:
        for line in f:
            parts = line.split("\t", 1)
            if parts and parts[0]:
                cmn_ids.add(parts[0])
    eng_ids = set()
    with open_regular_file(eng_path, "rb") as raw_eng, bz2.open(raw_eng, "rt", encoding="utf-8") as f:
        for line in f:
            parts = line.split("\t", 1)
            if parts and parts[0]:
                eng_ids.add(parts[0])

    all_links = ensure_private_cache_dir(CACHE_DIR) / "links.tar.bz2"
    download_file(TATOEBA_ALL_LINKS_URL, all_links)
    count = 0
    with (
        open_regular_file(all_links, "rb") as raw_tar,
        tarfile.open(fileobj=raw_tar, mode="r:bz2") as tf,
        atomic_exclusive_write(dest, mode="wb") as raw_out,
        bz2.open(raw_out, "wt", encoding="utf-8") as out,
    ):
        member = next((m for m in tf.getmembers() if m.name.endswith("links.csv")), None)
        if member is None:
            raise RuntimeError("links.csv not found inside Tatoeba links.tar.bz2")
        extracted = tf.extractfile(member)
        if extracted is None:
            raise RuntimeError("Could not extract links.csv from Tatoeba links.tar.bz2")
        for raw_line in extracted:
            line = raw_line.decode("utf-8", errors="ignore").rstrip("\r\n")
            parts = line.split("\t")
            if len(parts) >= 2 and parts[0] in cmn_ids and parts[1] in eng_ids:
                out.write(f"{parts[0]}\t{parts[1]}\n")
                count += 1
    print(f"Filtered {count:,} cmn-eng links into {dest.name}")


def tone_marked_to_numbered_syllable(raw: str) -> str:
    """Converts a single pinyin syllable (tone-marked or numbered) into normalized numbered form."""
    s = raw.strip().lower().replace("u:", "ü").replace("v", "ü")
    if not s:
        return ""
    if s[-1] in "12345":
        return s
    tone = 5
    out_chars = []
    for ch in s:
        if ch in TONE_MARK_TO_BASE:
            base, t = TONE_MARK_TO_BASE[ch]
            out_chars.append(base)
            tone = t
        else:
            out_chars.append(ch)
    base_str = "".join(out_chars)
    return f"{base_str}{tone}" if tone != 5 else base_str


def numbered_to_tone_syllable(syl_num: str) -> str:
    """Converts a numbered pinyin syllable (e.g. 'fan4', 'ng4', 'ba5') into tone-marked form."""
    s = syl_num.strip().lower().replace("u:", "ü").replace("v", "ü")
    if not s:
        return ""
    if s[-1] not in "12345":
        return s
    tone = int(s[-1])
    letters = s[:-1]
    if tone == 5 or not letters:
        return letters
    idx = -1
    if "a" in letters:
        idx = letters.index("a")
    elif "e" in letters:
        idx = letters.index("e")
    elif "ou" in letters:
        idx = letters.index("ou")
    else:
        for i in range(len(letters) - 1, -1, -1):
            if letters[i] in "iouü":
                idx = i
                break
    if idx >= 0 and letters[idx] in TONE_MAP:
        return letters[:idx] + TONE_MAP[letters[idx]][tone - 1] + letters[idx + 1 :]
    # Nasal syllables such as ng4 -> ǹg, m2 -> ḿ
    nasal_map = {
        "n": "nńňǹn",
        "m": "mḿmmm",
    }
    for i, ch in enumerate(letters):
        if ch in nasal_map:
            return letters[:i] + nasal_map[ch][tone - 1] + letters[i + 1 :]
    return letters


def split_pinyin_reading(raw_num: str) -> tuple[str, str, str]:
    """
    Splits a joined/hyphenated/apostrophe-separated pinyin reading into normalized
    (pinyinTone, pinyinNumbered, pinyinPlain) strings with space-separated syllables.
    """
    cleaned = raw_num.replace("’", " ").replace("'", " ").replace("-", " ").replace("·", " ")
    chunks = [c for c in cleaned.strip().split() if c]
    syls_num: list[str] = []
    for chunk in chunks:
        if any(ch in "12345" for ch in chunk):
            # Split concatenated syllables on trailing tone digits (e.g. 'fan4guan3' -> ['fan4', 'guan3'])
            parts = re.findall(r"[^\d\s]+[1-5]?", chunk)
            for part in parts:
                n = tone_marked_to_numbered_syllable(part)
                if n:
                    syls_num.append(n)
        else:
            n = tone_marked_to_numbered_syllable(chunk)
            if n:
                syls_num.append(n)

    # Represent neutral tone consistently with tone-stripped numbered syllables (e.g. 'ba' not 'ba5')
    norm_num = [s[:-1] if s.endswith("5") and len(s) > 1 else s for s in syls_num]
    tone_syls = [numbered_to_tone_syllable(s) for s in syls_num]
    plain = "".join(re.sub(r"[1-5]", "", s).replace("ü", "v") for s in norm_num).lower()
    return (" ".join(tone_syls), " ".join(norm_num), plain)


def normalize_level(raw_level: object) -> int:
    """Maps HSK 3.0 level values (1..6, '7-9') to integer schema levels (1..7)."""
    if isinstance(raw_level, int):
        return 7 if raw_level >= 7 else raw_level
    s = str(raw_level).strip()
    if s.startswith("7"):
        return 7
    val = int(s)
    return 7 if val >= 7 else val


def format_pos_tags(pos_en: object, pos_raw: object) -> str:
    """Formats English POS list into compact dot-suffixed POS tags (e.g. 'n./v.')."""
    if isinstance(pos_en, list) and pos_en:
        tags = [POS_ABBR.get(str(p).strip().lower(), str(p).strip()) for p in pos_en if str(p).strip()]
        if tags:
            return "/".join(dict.fromkeys(tags))
    if isinstance(pos_raw, str) and pos_raw.strip():
        return pos_raw.strip()
    return ""


def build_hsk_vocab_json(hsk_src_path: Path, out_path: Path) -> None:
    """Converts itsyujay/hsk3-vocabulary hsk3_words.json into src/main/resources/data/hsk-vocab-1-9.json."""
    with open_regular_file(hsk_src_path, "r", encoding="utf-8") as handle:
        raw_items = json.load(handle)
    if not isinstance(raw_items, list):
        raise RuntimeError(f"Expected JSON list in {hsk_src_path}")

    entries: list[dict] = []
    level_counts: Counter[int] = Counter()
    sorted_items = sorted(enumerate(raw_items, start=1), key=lambda pair: int(pair[1].get("no") or pair[0]))

    for idx, item in sorted_items:
        simplified = (item.get("hanzi") or item.get("simplified") or "").strip()
        if not simplified:
            raise RuntimeError(f"Missing hanzi at index {idx}")
        hsk_level = normalize_level(item["level"])
        level_counts[hsk_level] += 1
        # sourceOrder is 1-based per HSK level, matching OfflineDataSeeder & build_lessons.py.
        source_order = level_counts[hsk_level]
        entry_type = "character" if len(simplified) == 1 else "word"

        pos_tags = format_pos_tags(item.get("pos_en"), item.get("pos"))
        gloss = (item.get("en") or "").strip()
        full_def = f"({pos_tags}) {gloss}" if pos_tags and gloss else (gloss or pos_tags)

        raw_py_num = (item.get("pinyin_numbered") or item.get("pinyin") or "").strip()
        reading_variants = [v.strip() for v in raw_py_num.split("/") if v.strip()]
        if not reading_variants:
            reading_variants = [""]

        readings: list[dict] = []
        seen_py: set[str] = set()
        for r_idx, variant in enumerate(reading_variants):
            py_tone, py_num, py_plain = split_pinyin_reading(variant)
            dedup_key = f"{py_tone}|{py_num}"
            if dedup_key in seen_py:
                continue
            seen_py.add(dedup_key)
            readings.append({
                "primary": len(readings) == 0,
                "pinyinTone": py_tone,
                "pinyinNumbered": py_num,
                "pinyinPlain": py_plain,
                "posTags": pos_tags,
                "gloss": gloss,
                "fullDefinition": full_def,
            })

        entries.append({
            "simplified": simplified,
            "hskLevel": hsk_level,
            "entryType": entry_type,
            "sourceOrder": source_order,
            "readings": readings,
        })

    if dict(sorted(level_counts.items())) != EXPECTED_LEVEL_COUNTS:
        raise RuntimeError(
            f"Unexpected HSK 3.0 level counts: {dict(sorted(level_counts.items()))} "
            f"(expected {EXPECTED_LEVEL_COUNTS})"
        )

    out_path.parent.mkdir(parents=True, exist_ok=True)
    out_path.write_text(
        json.dumps({"entries": entries}, ensure_ascii=False, indent=2),
        encoding="utf-8",
    )
    print(f"Wrote {len(entries)} HSK 3.0 entries to {out_path} ({dict(sorted(level_counts.items()))})")


def main() -> None:
    """Downloads open-licensed datasets and writes hsk-vocab-1-9.json."""
    cache_dir = ensure_private_cache_dir(CACHE_DIR)

    hsk_src = cache_dir / "hsk3_words.json"
    download_file(HSK3_WORDS_URL, hsk_src)
    download_file(CEDICT_URL, cache_dir / "cedict.txt.gz")
    download_file(MMH_DICT_URL, cache_dir / "mmh-dictionary.txt")
    download_file(MMH_GRAPHICS_URL, cache_dir / "mmh-graphics.txt")
    cmn_path = cache_dir / "cmn_sentences.tsv.bz2"
    eng_path = cache_dir / "eng_sentences.tsv.bz2"
    download_file(TATOEBA_CMN_URL, cmn_path)
    download_file(TATOEBA_ENG_URL, eng_path)
    download_tatoeba_links(cmn_path, eng_path, cache_dir / "cmn-eng_links.tsv.bz2")

    build_hsk_vocab_json(hsk_src, DATA_OUT / "hsk-vocab-1-9.json")


if __name__ == "__main__":
    main()
