#!/usr/bin/env python3
"""
Builds compact, normalized offline datasets for the HSK 3.0 application from:
- src/main/resources/data/hsk-vocab-1-9.json (extracted from the 7 PDFs covering Levels 1–9)
- CC-CEDICT (cedict.txt.gz or existing cedict-simplified.tsv.gz)
- Make Me a Hanzi (mmh-dictionary.txt, mmh-graphics.txt)
- Tatoeba Mandarin-English parallel corpus (cmn_sentences.tsv.bz2, eng_sentences.tsv.bz2, cmn-eng_links.tsv.bz2)
"""

import bz2
import gzip
import json
import re
from collections import defaultdict
from pathlib import Path

from secure_cache import (
    default_cache_dir,
    ensure_private_cache_dir,
    has_valid_cached_file,
    open_regular_file,
)

CACHE_DIR = default_cache_dir("datasets-cache", "HSK_DATA_CACHE")
DATA_OUT = Path(__file__).resolve().parent.parent / "src" / "main" / "resources" / "data"

TONE_MAP = {
    "a": "āáǎàa",
    "e": "ēéěèe",
    "i": "īíǐìi",
    "o": "ōóǒòo",
    "u": "ūúǔùu",
    "ü": "ǖǘǚǜü",
}
CEDICT_RE = re.compile(r"^(\S+)\s+(\S+)\s+\[([^\]]+)\]\s+/(.+)/\s*$")


def is_cjk(ch: str) -> bool:
    code = ord(ch)
    return 0x4E00 <= code <= 0x9FFF


def numbered_to_tone_syllable(token: str) -> str:
    s = token.lower().replace("u:", "ü").replace("v", "ü")
    if not s or s[-1] not in "12345":
        return s
    tone = int(s[-1])
    letters = s[:-1]
    if tone == 5:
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
    if idx < 0 or letters[idx] not in TONE_MAP:
        return letters
    return letters[:idx] + TONE_MAP[letters[idx]][tone - 1] + letters[idx + 1 :]


def numbered_to_tone(pinyin_num: str) -> str:
    return " ".join(numbered_to_tone_syllable(t) for t in pinyin_num.strip().split())


def main() -> None:
    vocab_json = json.loads((DATA_OUT / "hsk-vocab-1-9.json").read_text(encoding="utf-8"))
    hsk_entries = vocab_json["entries"]

    hsk_words_by_text: dict[str, dict] = {}
    hsk_chars: set[str] = set()
    for entry in hsk_entries:
        word = entry["simplified"]
        level = entry["hskLevel"]
        if word not in hsk_words_by_text or level < hsk_words_by_text[word]["hskLevel"]:
            hsk_words_by_text[word] = entry
        for ch in word:
            if is_cjk(ch):
                hsk_chars.add(ch)

    print(f"Loaded {len(hsk_entries)} HSK entries ({len(hsk_words_by_text)} unique words, {len(hsk_chars)} unique chars)")

    cache_dir = ensure_private_cache_dir(CACHE_DIR)

    # 1. Process CC-CEDICT (or reuse existing cedict-simplified.tsv.gz) and build T->S map + word dictionary
    trad_to_simp_char: dict[str, set[str]] = defaultdict(set)
    cedict_word_pinyin: dict[str, str] = {}
    cedict_raw_path = cache_dir / "cedict.txt.gz"
    cedict_out_path = DATA_OUT / "cedict-simplified.tsv.gz"

    if has_valid_cached_file(cedict_raw_path):
        cedict_rows: list[str] = []
        with open_regular_file(cedict_raw_path, "rb") as raw_cedict, gzip.open(raw_cedict, "rt", encoding="utf-8") as f:
            for line in f:
                if line.startswith("#") or not line.strip():
                    continue
                m = CEDICT_RE.match(line.strip())
                if not m:
                    continue
                trad, simp, py_num, defs = m.groups()
                if len(trad) == 1 and len(simp) == 1 and is_cjk(trad) and is_cjk(simp):
                    trad_to_simp_char[trad].add(simp)
                py_tone = numbered_to_tone(py_num)
                py_plain = re.sub(r"[1-5\s]", "", py_num.lower().replace("u:", "v"))
                defs_clean = "; ".join(d.strip() for d in defs.split("/") if d.strip())
                if not defs_clean:
                    continue
                cedict_rows.append(f"{simp}\t{trad}\t{py_tone}\t{py_num}\t{py_plain}\t{defs_clean}")
                if simp not in cedict_word_pinyin:
                    cedict_word_pinyin[simp] = py_tone

        with gzip.open(cedict_out_path, "wt", encoding="utf-8") as out_f:
            out_f.write("\n".join(cedict_rows))
        print(f"Wrote {len(cedict_rows)} CC-CEDICT entries to cedict-simplified.tsv.gz")
    elif cedict_out_path.exists():
        cedict_count = 0
        with gzip.open(cedict_out_path, "rt", encoding="utf-8") as f:
            for line in f:
                parts = line.rstrip("\n").split("\t")
                if len(parts) < 6:
                    continue
                cedict_count += 1
                simp, trad, py_tone = parts[0], parts[1], parts[2]
                if len(trad) == 1 and len(simp) == 1 and is_cjk(trad) and is_cjk(simp):
                    trad_to_simp_char[trad].add(simp)
                if simp not in cedict_word_pinyin:
                    cedict_word_pinyin[simp] = py_tone
        print(f"Reused {cedict_count} CC-CEDICT entries from existing cedict-simplified.tsv.gz")
    else:
        raise FileNotFoundError(f"Missing both {cedict_raw_path} and {cedict_out_path}")

    # Unambiguous single-character Traditional -> Simplified map
    unambiguous_t2s = {
        t: next(iter(simps)) for t, simps in trad_to_simp_char.items() if len(simps) == 1
    }

    def to_simplified(text: str) -> str:
        return "".join(unambiguous_t2s.get(ch, ch) for ch in text)

    # Known vocabulary for greedy longest-match segmentation
    known_words = set(cedict_word_pinyin.keys()) | set(hsk_words_by_text.keys())
    max_word_len = max((len(w) for w in known_words), default=4)
    max_word_len = min(max_word_len, 8)

    def segment_sentence(sentence: str) -> list[str]:
        tokens = []
        i = 0
        n = len(sentence)
        while i < n:
            ch = sentence[i]
            if not is_cjk(ch):
                tokens.append(ch)
                i += 1
                continue
            matched = None
            for length in range(min(max_word_len, n - i), 1, -1):
                cand = sentence[i : i + length]
                if cand in known_words:
                    matched = cand
                    break
            if matched:
                tokens.append(matched)
                i += len(matched)
            else:
                tokens.append(ch)
                i += 1
        return tokens

    # 2. Load Tatoeba sentences and links
    cmn_map: dict[str, str] = {}
    with open_regular_file(cache_dir / "cmn_sentences.tsv.bz2", "rb") as raw_cmn, bz2.open(raw_cmn, "rt", encoding="utf-8") as f:
        for line in f:
            parts = line.rstrip("\n").split("\t")
            if len(parts) >= 3:
                cmn_map[parts[0]] = parts[2].strip()

    eng_map: dict[str, str] = {}
    with open_regular_file(cache_dir / "eng_sentences.tsv.bz2", "rb") as raw_eng, bz2.open(raw_eng, "rt", encoding="utf-8") as f:
        for line in f:
            parts = line.rstrip("\n").split("\t")
            if len(parts) >= 3:
                eng_map[parts[0]] = parts[2].strip()

    # Preserve existing L1-3 phrases first so existing L1-3 audio clip keys continue to link cleanly
    word_phrase_counts: dict[str, int] = defaultdict(int)
    selected_phrases: list[dict] = []
    seen_cmn: set[str] = set()
    existing_phrases_path = DATA_OUT / "example-phrases.json.gz"
    if existing_phrases_path.exists():
        with gzip.open(existing_phrases_path, "rt", encoding="utf-8") as f:
            existing_phrases = json.load(f)
        for p in existing_phrases:
            text = p["chineseText"]
            if text in seen_cmn:
                continue
            seen_cmn.add(text)
            tokens = segment_sentence(text)
            cjk_tokens = list(dict.fromkeys(t for t in tokens if t in hsk_words_by_text))
            for w in cjk_tokens:
                word_phrase_counts[w] += 1
            selected_phrases.append({
                "hskLevel": p["hskLevel"],
                "chineseText": text,
                "pinyinTone": p["pinyinTone"],
                "englishTranslation": p["englishTranslation"],
                "tokens": p.get("tokens") or tokens,
                "matchedWords": list(dict.fromkeys((p.get("matchedWords") or []) + cjk_tokens)),
            })
        print(f"Preserved {len(selected_phrases)} existing example phrases for L1-3 audio compatibility.")

    # Evaluate Tatoeba candidate pairs for HSK 1-9 coverage
    candidates: list[tuple[str, str, list[str], float, int]] = []
    with open_regular_file(cache_dir / "cmn-eng_links.tsv.bz2", "rb") as raw_links, bz2.open(raw_links, "rt", encoding="utf-8") as f:
        for line in f:
            parts = line.rstrip("\n").split("\t")
            if len(parts) < 2:
                continue
            cid, eid = parts[0], parts[1]
            cmn_raw = cmn_map.get(cid)
            eng = eng_map.get(eid)
            if not cmn_raw or not eng:
                continue
            if len(cmn_raw) < 4 or len(cmn_raw) > 32 or len(eng) > 140:
                continue
            cmn_simp = to_simplified(cmn_raw)
            if cmn_simp in seen_cmn:
                continue
            # Ensure all CJK chars exist in HSK or CC-CEDICT simplified char inventory
            cjk_chars = [c for c in cmn_simp if is_cjk(c)]
            if not cjk_chars or any(c not in known_words for c in cjk_chars):
                continue
            tokens = segment_sentence(cmn_simp)
            cjk_tokens = [t for t in tokens if any(is_cjk(c) for c in t)]
            if not cjk_tokens:
                continue
            hsk_hits = [t for t in cjk_tokens if t in hsk_words_by_text]
            if not hsk_hits:
                continue
            ratio = len(hsk_hits) / len(cjk_tokens)
            max_lvl = max(hsk_words_by_text[t]["hskLevel"] for t in hsk_hits)
            seen_cmn.add(cmn_simp)
            candidates.append((cmn_simp, eng, tokens, ratio, max_lvl))

    # Sort best HSK-aligned concise sentences first
    candidates.sort(key=lambda item: (-item[3], item[4], len(item[0])))
    print(f"Evaluated {len(candidates)} additional candidate Tatoeba pairs")

    hsk_reading_pinyin: dict[str, str] = {}
    for e in hsk_entries:
        if e["simplified"] not in hsk_reading_pinyin and e["readings"]:
            hsk_reading_pinyin[e["simplified"]] = e["readings"][0]["pinyinTone"]

    def build_sentence_pinyin(tokens: list[str]) -> str:
        parts = []
        for tok in tokens:
            if tok in hsk_reading_pinyin:
                parts.append(hsk_reading_pinyin[tok])
            elif tok in cedict_word_pinyin:
                parts.append(cedict_word_pinyin[tok])
            elif tok in "，。！？；：、":
                if parts:
                    parts[-1] = parts[-1] + tok
                continue
            else:
                parts.append(tok)
        return " ".join(parts)

    # Select phrases prioritizing uncovered words (starting with L1-6 then L7-9)
    max_total_phrases = 7500
    for cmn_simp, eng, tokens, ratio, max_lvl in candidates:
        if len(selected_phrases) >= max_total_phrases:
            break
        cjk_tokens = list(dict.fromkeys(t for t in tokens if t in hsk_words_by_text))
        needed_by = [w for w in cjk_tokens if word_phrase_counts[w] < 1]
        if not needed_by:
            continue
        if ratio < 0.45 and len(selected_phrases) > 3000:
            continue
        for w in cjk_tokens:
            word_phrase_counts[w] += 1
        selected_phrases.append({
            "hskLevel": max_lvl,
            "chineseText": cmn_simp,
            "pinyinTone": build_sentence_pinyin(tokens),
            "englishTranslation": eng,
            "tokens": tokens,
            "matchedWords": cjk_tokens,
        })

    # Second pass: catch any remaining uncovered HSK 1-9 words regardless of ratio if space remains
    covered_words = {w for w, c in word_phrase_counts.items() if c > 0}
    if len(covered_words) < len(hsk_words_by_text) and len(selected_phrases) < max_total_phrases + 1000:
        for cmn_simp, eng, tokens, ratio, max_lvl in candidates:
            cjk_tokens = list(dict.fromkeys(t for t in tokens if t in hsk_words_by_text))
            missing_hits = [w for w in cjk_tokens if w not in covered_words]
            if not missing_hits:
                continue
            for w in cjk_tokens:
                covered_words.add(w)
                word_phrase_counts[w] += 1
            selected_phrases.append({
                "hskLevel": max_lvl,
                "chineseText": cmn_simp,
                "pinyinTone": build_sentence_pinyin(tokens),
                "englishTranslation": eng,
                "tokens": tokens,
                "matchedWords": cjk_tokens,
            })

    with gzip.open(DATA_OUT / "example-phrases.json.gz", "wt", encoding="utf-8") as f:
        json.dump(selected_phrases, f, ensure_ascii=False)
    print(f"Wrote {len(selected_phrases)} example phrases covering {len(covered_words)}/{len(hsk_words_by_text)} unique HSK 1-9 words")

    # 3. Extract Make Me a Hanzi strokes for all HSK 1-9 chars + phrase chars + top 2200 common chars
    needed_chars = set(hsk_chars)
    for p in selected_phrases:
        for ch in p["chineseText"]:
            if is_cjk(ch):
                needed_chars.add(ch)

    mmh_dict: dict[str, dict] = {}
    with open_regular_file(cache_dir / "mmh-dictionary.txt", "r", encoding="utf-8") as f:
        for line in f:
            obj = json.loads(line)
            ch = obj.get("character")
            if ch:
                mmh_dict[ch] = obj

    hanzi_items: list[dict] = []
    with open_regular_file(cache_dir / "mmh-graphics.txt", "r", encoding="utf-8") as f:
        for line in f:
            obj = json.loads(line)
            ch = obj.get("character")
            if not ch:
                continue
            if ch in needed_chars or len(hanzi_items) < 2200:
                meta = mmh_dict.get(ch, {})
                hanzi_items.append({
                    "character": ch,
                    "pinyin": meta.get("pinyin", []),
                    "radical": meta.get("radical", ""),
                    "decomposition": meta.get("decomposition", ""),
                    "etymology": meta.get("etymology"),
                    "matches": meta.get("matches", []),
                    "strokes": obj.get("strokes", []),
                    "medians": obj.get("medians", []),
                })

    with gzip.open(DATA_OUT / "hanzi-strokes.json.gz", "wt", encoding="utf-8") as f:
        json.dump(hanzi_items, f, ensure_ascii=False)

    missing_hsk_chars = sorted(c for c in hsk_chars if c not in {h["character"] for h in hanzi_items})
    print(f"Wrote {len(hanzi_items)} Hanzi stroke records (missing HSK 1-9 chars: {len(missing_hsk_chars)}: {missing_hsk_chars[:30]})")


if __name__ == "__main__":
    main()
