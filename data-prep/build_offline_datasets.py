#!/usr/bin/env python3
"""
Builds compact, normalized offline datasets for the HSK 3.0 application from:
- src/main/resources/data/hsk-vocab-1-3.json (extracted from the 3 PDFs)
- CC-CEDICT (cedict.txt.gz)
- Make Me a Hanzi (mmh-dictionary.txt, mmh-graphics.txt)
- Tatoeba Mandarin-English parallel corpus (cmn_sentences.tsv.bz2, eng_sentences.tsv.bz2, cmn-eng_links.tsv.bz2)
"""

import bz2
import gzip
import json
import re
from collections import defaultdict
from pathlib import Path

CACHE_DIR = Path("/home/workshop/.cache/hsk-datasets")
DATA_OUT = Path("/project/src/main/resources/data")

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
    vocab_json = json.loads((DATA_OUT / "hsk-vocab-1-3.json").read_text(encoding="utf-8"))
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

    # 1. Process CC-CEDICT and build Traditional->Simplified char map + word dictionary
    trad_to_simp_char: dict[str, set[str]] = defaultdict(set)
    cedict_word_pinyin: dict[str, str] = {}
    cedict_rows: list[str] = []

    with gzip.open(CACHE_DIR / "cedict.txt.gz", "rt", encoding="utf-8") as f:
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

    with gzip.open(DATA_OUT / "cedict-simplified.tsv.gz", "wt", encoding="utf-8") as out_f:
        out_f.write("\n".join(cedict_rows))
    print(f"Wrote {len(cedict_rows)} CC-CEDICT entries to cedict-simplified.tsv.gz")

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
    with bz2.open(CACHE_DIR / "cmn_sentences.tsv.bz2", "rt", encoding="utf-8") as f:
        for line in f:
            parts = line.rstrip("\n").split("\t")
            if len(parts) >= 3:
                cmn_map[parts[0]] = parts[2].strip()

    eng_map: dict[str, str] = {}
    with bz2.open(CACHE_DIR / "eng_sentences.tsv.bz2", "rt", encoding="utf-8") as f:
        for line in f:
            parts = line.rstrip("\n").split("\t")
            if len(parts) >= 3:
                eng_map[parts[0]] = parts[2].strip()

    # Keep candidate pairs
    candidates: list[tuple[str, str, list[str], float, int]] = []
    seen_cmn: set[str] = set()
    with bz2.open(CACHE_DIR / "cmn-eng_links.tsv.bz2", "rt", encoding="utf-8") as f:
        for line in f:
            parts = line.rstrip("\n").split("\t")
            if len(parts) < 2:
                continue
            cid, eid = parts[0], parts[1]
            cmn_raw = cmn_map.get(cid)
            eng = eng_map.get(eid)
            if not cmn_raw or not eng:
                continue
            if len(cmn_raw) < 4 or len(cmn_raw) > 28 or len(eng) > 120:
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

    # Sort best beginner-friendly sentences first (highest HSK 1-3 coverage, concise length)
    candidates.sort(key=lambda item: (-item[3], item[4], len(item[0])))
    print(f"Evaluated {len(candidates)} candidate Tatoeba pairs")

    # Select up to 3 phrases per HSK 1-3 word, capping total phrases reasonably (~2500)
    word_phrase_counts: dict[str, int] = defaultdict(int)
    selected_phrases: list[dict] = []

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

    for cmn_simp, eng, tokens, ratio, max_lvl in candidates:
        cjk_tokens = list(dict.fromkeys(t for t in tokens if t in hsk_words_by_text))
        needed_by = [w for w in cjk_tokens if word_phrase_counts[w] < 2]
        if not needed_by:
            continue
        if ratio < 0.45 and len(selected_phrases) > 800:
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
        if len(selected_phrases) >= 2400:
            break

    # Ensure every HSK 1-3 word has at least 1 matched phrase if any candidate exists
    covered_words = {w for w, c in word_phrase_counts.items() if c > 0}
    if len(covered_words) < len(hsk_words_by_text):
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
    print(f"Wrote {len(selected_phrases)} example phrases covering {len(covered_words)}/{len(hsk_words_by_text)} unique HSK 1-3 words")

    # 3. Extract Make Me a Hanzi strokes for all HSK 1-3 chars + phrase chars + top 2000 common chars
    needed_chars = set(hsk_chars)
    for p in selected_phrases:
        for ch in p["chineseText"]:
            if is_cjk(ch):
                needed_chars.add(ch)

    mmh_dict: dict[str, dict] = {}
    with open(CACHE_DIR / "mmh-dictionary.txt", "r", encoding="utf-8") as f:
        for line in f:
            obj = json.loads(line)
            ch = obj.get("character")
            if ch:
                mmh_dict[ch] = obj

    hanzi_items: list[dict] = []
    with open(CACHE_DIR / "mmh-graphics.txt", "r", encoding="utf-8") as f:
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
                    "strokes": obj.get("strokes", []),
                    "medians": obj.get("medians", []),
                })

    with gzip.open(DATA_OUT / "hanzi-strokes.json.gz", "wt", encoding="utf-8") as f:
        json.dump(hanzi_items, f, ensure_ascii=False)

    missing_hsk_chars = [c for c in hsk_chars if c not in {h["character"] for h in hanzi_items}]
    print(f"Wrote {len(hanzi_items)} Hanzi stroke records (missing HSK 1-3 chars: {len(missing_hsk_chars)}: {missing_hsk_chars})")


if __name__ == "__main__":
    main()
