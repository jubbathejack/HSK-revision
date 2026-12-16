#!/usr/bin/env python3
"""
Builds the offline HSK 1-9 MP3 audio pack and audio-manifest.json using sherpa-onnx
(matcha-icefall-zh-baker + vocos-22khz-univ) and ffmpeg (SoXR 48 kHz resampling + 128 kbps MP3).

Supports generating both normal (1.0x) and dedicated native slow (0.75x) TTS clips
(`*_slow.mp3`) so slow playback sounds smooth without browser WSOLA time-stretching artifacts.

Clip key formula (must match com.hsk.app.audio.AudioKeyGenerator byte-for-byte):
  - reading:         "rd_" + sha256("reading|" + norm_text + "|" + norm_pinyin_numbered)[:16]
  - phrase:          "ph_" + sha256("phrase|" + norm_text + "|")[:16]
  - grammar_example: "gr_" + sha256("grammar_example|" + norm_text + "|")[:16]
"""

from __future__ import annotations

import argparse
import concurrent.futures
import gzip
import hashlib
import json
import os
import re
import shutil
import subprocess
import time
import unicodedata
from dataclasses import dataclass
from pathlib import Path

import numpy as np
import sherpa_onnx

MODEL_DIR = Path(os.environ.get("HSK_TTS_MODEL_DIR", "/models/tts/matcha-icefall-zh-baker"))
VOCODER_PATH = Path(os.environ.get("HSK_TTS_VOCODER", "/models/tts/vocos-22khz-univ.onnx"))
DEFAULT_DATA_DIR = Path("src/main/resources/data")
DEFAULT_OUT_DIR = Path("data/audio")
DEFAULT_OVERRIDES_DIR = Path("data-prep/audio-overrides")

DEFAULT_SAMPLE_RATE = 48000
DEFAULT_BITRATE = "128k"
DEFAULT_SLOW_SPEED = 0.75

TONE_CHAR_MAP: dict[str, tuple[str, int]] = {}
for _base, _accented in [
    ("a", "āáǎà"),
    ("e", "ēéěè"),
    ("i", "īíǐì"),
    ("o", "ōóǒò"),
    ("u", "ūúǔù"),
    ("v", "ǖǘǚǜ"),
    ("n", "nńňǹ"),
    ("m", "mḿmm"),
]:
    for _idx, _ch in enumerate(_accented):
        if _ch != _base:
            TONE_CHAR_MAP[_ch] = (_base, _idx + 1)

SPECIAL_SYLLABLE_MAP: dict[str, list[str]] = {
    "shei2": ["shui2"],
    "huir4": ["hui4", "er"],
    "kuair4": ["kuai4", "er"],
    "hair2": ["hai2", "er"],
    "tiaor2": ["tiao2", "er"],
    "ng": ["n"],
    "ng1": ["n1"],
    "ng2": ["n2"],
    "ng3": ["n3"],
    "ng4": ["n4"],
}


@dataclass(frozen=True)
class ClipSpec:
    clip_key: str
    target_type: str
    chinese_text: str
    pinyin_numbered: str
    tts_tokens: list[str] | None


def compute_clip_key(target_type: str, chinese_text: str, pinyin_numbered: str) -> str:
    norm_text = chinese_text.strip()
    if target_type == "reading":
        norm_pinyin = " ".join(pinyin_numbered.strip().lower().split())
        raw = f"reading|{norm_text}|{norm_pinyin}"
        prefix = "rd"
    elif target_type == "phrase":
        raw = f"phrase|{norm_text}|"
        prefix = "ph"
    elif target_type == "grammar_example":
        raw = f"grammar_example|{norm_text}|"
        prefix = "gr"
    else:
        raise ValueError(f"Unsupported target_type: {target_type}")
    digest = hashlib.sha256(raw.encode("utf-8")).hexdigest()[:16]
    return f"{prefix}_{digest}"


def to_numbered_pinyin(tone_pinyin: str) -> str:
    if not tone_pinyin or not tone_pinyin.strip():
        return ""
    normalized = unicodedata.normalize("NFC", tone_pinyin.strip())
    parts = re.split(r"[\s/]+", normalized)
    out: list[str] = []
    for part in parts:
        if not part:
            continue
        lower = part.lower()
        buf: list[str] = []
        tone = 5
        for ch in lower:
            if ch in TONE_CHAR_MAP:
                base, t = TONE_CHAR_MAP[ch]
                buf.append(base)
                if t != 5:
                    tone = t
            elif ch == "ü":
                buf.append("v")
            elif ch.isalpha():
                buf.append(ch)
        if not buf:
            continue
        syl = "".join(buf)
        if 1 <= tone <= 4:
            syl += str(tone)
        out.append(syl)
    return " ".join(out)


def map_pinyin_to_tts_tokens(pinyin_numbered: str, valid_tokens: set[str]) -> list[str]:
    raw_syllables = pinyin_numbered.strip().lower().split()
    mapped: list[str] = []
    # Handle slash-separated alternative readings like "shei2 shui2" for 谁 -> pick first valid/mapped reading
    if raw_syllables == ["shei2", "shui2"]:
        return ["shui2"]

    for syl in raw_syllables:
        if syl.endswith("5"):
            syl = syl[:-1]
        if syl in valid_tokens:
            mapped.append(syl)
        elif syl in SPECIAL_SYLLABLE_MAP:
            for sub in SPECIAL_SYLLABLE_MAP[syl]:
                if sub not in valid_tokens:
                    raise ValueError(f"Mapped token '{sub}' for '{syl}' missing from tokens.txt")
                mapped.append(sub)
        elif syl.endswith("r") and len(syl) > 2 and syl[:-1] in valid_tokens:
            mapped.extend([syl[:-1], "er"])
        elif len(syl) > 3 and syl[-1] in "1234" and syl[-2] == "r":
            base_syl = syl[:-2] + syl[-1]
            if base_syl in valid_tokens:
                mapped.extend([base_syl, "er"])
            else:
                raise ValueError(f"Cannot map erhua syllable '{syl}' to tokens.txt")
        else:
            raise ValueError(f"Syllable '{syl}' from '{pinyin_numbered}' missing from tokens.txt")
    return mapped


def collect_clip_specs(
    data_dir: Path,
    valid_tokens: set[str],
    allowed_levels: set[int] | None = None,
) -> list[ClipSpec]:
    specs: dict[str, ClipSpec] = {}

    vocab_data = json.loads((data_dir / "hsk-vocab-1-9.json").read_text(encoding="utf-8"))
    for entry in vocab_data["entries"]:
        if allowed_levels is not None and entry["hskLevel"] not in allowed_levels:
            continue
        simplified = entry["simplified"].strip()
        for reading in entry["readings"]:
            pinyin_num = " ".join(reading["pinyinNumbered"].strip().lower().split())
            key = compute_clip_key("reading", simplified, pinyin_num)
            if key not in specs:
                tts_tokens = map_pinyin_to_tts_tokens(pinyin_num, valid_tokens)
                specs[key] = ClipSpec(key, "reading", simplified, pinyin_num, tts_tokens)

    with gzip.open(data_dir / "example-phrases.json.gz", "rt", encoding="utf-8") as fp:
        phrases_data = json.load(fp)
    for phrase in phrases_data:
        if allowed_levels is not None and phrase["hskLevel"] not in allowed_levels:
            continue
        text = phrase["chineseText"].strip()
        pinyin_num = to_numbered_pinyin(phrase.get("pinyinTone", ""))
        key = compute_clip_key("phrase", text, pinyin_num)
        if key not in specs:
            specs[key] = ClipSpec(key, "phrase", text, pinyin_num, None)

    lessons_data = json.loads((data_dir / "lessons-1-9.json").read_text(encoding="utf-8"))
    for lesson in lessons_data["lessons"]:
        if allowed_levels is not None and lesson["hskLevel"] not in allowed_levels:
            continue
        for note in lesson.get("grammarNotes", []):
            for ex in note.get("examples", []):
                text = ex["chinese"].strip()
                pinyin_num = to_numbered_pinyin(ex.get("pinyin", ""))
                key = compute_clip_key("grammar_example", text, pinyin_num)
                if key not in specs:
                    specs[key] = ClipSpec(key, "grammar_example", text, pinyin_num, None)

    return list(specs.values())


def process_samples(samples: np.ndarray, sample_rate: int) -> tuple[np.ndarray, int]:
    arr = np.asarray(samples, dtype=np.float32)
    if arr.size == 0:
        return np.zeros(int(sample_rate * 0.2), dtype=np.int16), 200

    # Trim leading/trailing silence while keeping gentle padding
    active = np.flatnonzero(np.abs(arr) > 0.005)
    if active.size > 0:
        lead_pad = int(sample_rate * 0.035)
        tail_pad = int(sample_rate * 0.060)
        start = max(0, int(active[0]) - lead_pad)
        end = min(arr.size, int(active[-1]) + 1 + tail_pad)
        arr = arr[start:end]

    # RMS normalization (~ -17 dBFS) with soft peak clamp at -0.7 dBFS
    rms = float(np.sqrt(np.mean(np.square(arr)))) if arr.size else 0.0
    if rms > 1e-5:
        gain = min(0.14 / rms, 0.92 / max(float(np.max(np.abs(arr))), 1e-5))
        arr = arr * gain

    # 5ms fade-in/out to prevent clicks
    fade_len = min(int(sample_rate * 0.005), arr.size // 4)
    if fade_len > 1:
        arr[:fade_len] *= np.linspace(0.0, 1.0, fade_len, dtype=np.float32)
        arr[-fade_len:] *= np.linspace(1.0, 0.0, fade_len, dtype=np.float32)

    arr = np.clip(arr, -1.0, 1.0)
    pcm16 = (arr * 32767.0).astype(np.int16)
    duration_ms = max(1, round((pcm16.size * 1000) / sample_rate))
    return pcm16, duration_ms


def encode_pcm_to_mp3(
    pcm16: np.ndarray,
    sample_rate: int,
    out_path: Path,
    target_sample_rate: int = DEFAULT_SAMPLE_RATE,
    bitrate: str = DEFAULT_BITRATE,
) -> str:
    out_path.parent.mkdir(parents=True, exist_ok=True)
    tmp_path = out_path.with_suffix(".mp3.tmp")
    cmd = [
        "ffmpeg",
        "-y",
        "-loglevel",
        "error",
        "-f",
        "s16le",
        "-ar",
        str(sample_rate),
        "-ac",
        "1",
        "-i",
        "pipe:0",
        "-af",
        f"aresample={target_sample_rate}:resampler=soxr:precision=28",
        "-ac",
        "1",
        "-ar",
        str(target_sample_rate),
        "-codec:a",
        "libmp3lame",
        "-b:a",
        bitrate,
        "-compression_level",
        "2",
        "-f",
        "mp3",
        str(tmp_path),
    ]
    subprocess.run(cmd, input=pcm16.tobytes(), check=True)
    tmp_path.replace(out_path)
    os.chmod(out_path, 0o644)
    return hashlib.sha256(out_path.read_bytes()).hexdigest()


def probe_mp3_duration_ms(mp3_path: Path) -> int:
    cmd = [
        "ffprobe",
        "-v",
        "error",
        "-show_entries",
        "format=duration",
        "-of",
        "default=noprint_wrappers=1:nokey=1",
        str(mp3_path),
    ]
    res = subprocess.run(cmd, capture_output=True, text=True, check=True)
    seconds = float(res.stdout.strip() or "0")
    return max(1, round(seconds * 1000))


def build_augmented_lexicon(specs: list[ClipSpec], base_lexicon: Path, dest_lexicon: Path) -> dict[str, str]:
    base_text = base_lexicon.read_text(encoding="utf-8")
    # Normalize Baker lexicon variants using 'shei2' (missing from tokens.txt) to 'shui2'
    base_text = re.sub(r"\bshei2\b", "shui2", base_text)
    pua_map: dict[str, str] = {}
    pua_idx = 0
    lines = [base_text.rstrip("\n")]
    for spec in specs:
        if spec.tts_tokens is not None:
            if pua_idx >= 6400:
                raise RuntimeError("Exceeded Unicode Private Use Area token capacity")
            pua_char = chr(0xE000 + pua_idx)
            pua_idx += 1
            lines.append(f"{pua_char} {' '.join(spec.tts_tokens)}")
            pua_map[spec.clip_key] = pua_char
    dest_lexicon.write_text("\n".join(lines) + "\n", encoding="utf-8")
    return pua_map


MAX_PUA_BATCH_SIZE = 5000


def create_tts_engine(augmented_lexicon: Path, tokens_path: Path) -> sherpa_onnx.OfflineTts:
    tts_config = sherpa_onnx.OfflineTtsConfig(
        model=sherpa_onnx.OfflineTtsModelConfig(
            matcha=sherpa_onnx.OfflineTtsMatchaModelConfig(
                acoustic_model=str(MODEL_DIR / "model-steps-3.onnx"),
                vocoder=str(VOCODER_PATH),
                lexicon=str(augmented_lexicon),
                tokens=str(tokens_path),
                dict_dir=str(MODEL_DIR / "dict"),
            ),
            num_threads=max(2, min(8, os.cpu_count() or 4)),
            provider="cpu",
        ),
        rule_fsts=f"{MODEL_DIR}/phone.fst,{MODEL_DIR}/date.fst,{MODEL_DIR}/number.fst",
    )
    return sherpa_onnx.OfflineTts(tts_config)


def parse_levels_arg(raw: str | None) -> set[int] | None:
    if not raw or not raw.strip():
        return None
    levels: set[int] = set()
    for part in raw.split(","):
        part = part.strip()
        if not part:
            continue
        lvl = int(part)
        if not 1 <= lvl <= 7:
            raise ValueError(f"Invalid HSK level '{part}'; expected 1..7 (7=HSK 7-9)")
        levels.add(lvl)
    return levels or None


def main() -> None:
    parser = argparse.ArgumentParser(description="Generate offline HSK 1-9 MP3 pronunciation clips.")
    parser.add_argument("--data-dir", type=Path, default=DEFAULT_DATA_DIR)
    parser.add_argument("--out-dir", type=Path, default=DEFAULT_OUT_DIR)
    parser.add_argument("--overrides-dir", type=Path, default=DEFAULT_OVERRIDES_DIR)
    parser.add_argument("--levels", type=str, default=None, help="Comma-separated HSK levels (1..7, default all)")
    parser.add_argument("--limit", type=int, default=0, help="Optional limit on number of clips for smoke testing")
    parser.add_argument("--workers", type=int, default=4, help="Parallel ffmpeg encoding workers")
    parser.add_argument("--sample-rate", type=int, default=DEFAULT_SAMPLE_RATE, help="Output MP3 sample rate in Hz")
    parser.add_argument("--bitrate", type=str, default=DEFAULT_BITRATE, help="Output MP3 bitrate (e.g. 128k)")
    parser.add_argument("--slow-speed", type=float, default=DEFAULT_SLOW_SPEED, help="TTS speed factor for slow clips")
    parser.add_argument("--no-slow", action="store_true", help="Skip generating native slow *_slow.mp3 clips")
    parser.add_argument("--force", action="store_true", help="Regenerate existing MP3 clips")
    args = parser.parse_args()

    if not args.no_slow and not (0.4 <= args.slow_speed < 1.0):
        raise ValueError(f"--slow-speed must be in [0.4, 1.0), got {args.slow_speed}")

    t0 = time.monotonic()
    allowed_levels = parse_levels_arg(args.levels)
    tokens_path = MODEL_DIR / "tokens.txt"
    valid_tokens = {line.strip().split()[0] for line in tokens_path.read_text(encoding="utf-8").splitlines() if line.strip()}

    specs = collect_clip_specs(args.data_dir, valid_tokens, allowed_levels)
    if args.limit > 0:
        specs = specs[: args.limit]
    target_keys = {s.clip_key for s in specs}

    args.out_dir.mkdir(parents=True, exist_ok=True)
    augmented_lexicon = Path("/tmp/matcha-lexicon-augmented.txt")

    existing_manifest: dict[str, dict] = {}
    existing_sample_rate: int | None = None
    existing_bitrate: str | None = None
    manifest_path = args.out_dir / "audio-manifest.json"
    if manifest_path.exists():
        try:
            old = json.loads(manifest_path.read_text(encoding="utf-8"))
            existing_sample_rate = old.get("sampleRateHz")
            existing_bitrate = old.get("bitrate")
            for item in old.get("clips", []):
                existing_manifest[item["clipKey"]] = item
        except Exception:
            existing_manifest = {}

    manifest_by_key: dict[str, dict] = {}
    if allowed_levels is not None:
        # Keep previously indexed clips from other levels when generating incrementally.
        for key, item in existing_manifest.items():
            if key not in target_keys and (args.out_dir / item["filePath"]).exists():
                retained = dict(item)
                slow_rel = retained.get("slowFilePath")
                if slow_rel and not (args.out_dir / slow_rel).exists():
                    retained.pop("slowFilePath", None)
                    retained.pop("slowDurationMs", None)
                    retained.pop("slowSha256", None)
                manifest_by_key[key] = retained

    encode_futures: list[
        tuple[ClipSpec, str, int, concurrent.futures.Future, str | None, int | None, concurrent.futures.Future | None]
    ] = []
    pending_synthesis: list[tuple[ClipSpec, Path, str, Path, str]] = []

    skipped = 0
    overridden = 0
    generated = 0

    with concurrent.futures.ThreadPoolExecutor(max_workers=max(1, args.workers)) as pool:
        for spec in specs:
            prefix = spec.clip_key.split("_", 1)[0]
            rel_path = f"clips/{prefix}/{spec.clip_key}.mp3"
            slow_rel_path = f"clips/{prefix}/{spec.clip_key}_slow.mp3"
            out_path = args.out_dir / rel_path
            slow_out_path = args.out_dir / slow_rel_path
            override_path = args.overrides_dir / f"{spec.clip_key}.mp3"
            slow_override_path = args.overrides_dir / f"{spec.clip_key}_slow.mp3"

            if override_path.exists():
                out_path.parent.mkdir(parents=True, exist_ok=True)
                shutil.copyfile(override_path, out_path)
                os.chmod(out_path, 0o644)
                sha256 = hashlib.sha256(out_path.read_bytes()).hexdigest()
                duration_ms = probe_mp3_duration_ms(out_path)
                entry: dict = {
                    "clipKey": spec.clip_key,
                    "targetType": spec.target_type,
                    "chineseText": spec.chinese_text,
                    "pinyinNumbered": spec.pinyin_numbered,
                    "filePath": rel_path,
                    "mimeType": "audio/mpeg",
                    "durationMs": duration_ms,
                    "source": "human",
                    "sha256": sha256,
                    "sampleRateHz": args.sample_rate,
                }
                if slow_override_path.exists():
                    shutil.copyfile(slow_override_path, slow_out_path)
                    os.chmod(slow_out_path, 0o644)
                    entry["slowFilePath"] = slow_rel_path
                    entry["slowDurationMs"] = probe_mp3_duration_ms(slow_out_path)
                    entry["slowSha256"] = hashlib.sha256(slow_out_path.read_bytes()).hexdigest()
                manifest_by_key[spec.clip_key] = entry
                overridden += 1
                continue

            existing_item = existing_manifest.get(spec.clip_key)
            has_matching_slow = args.no_slow or (
                existing_item is not None
                and bool(existing_item.get("slowFilePath"))
                and (args.out_dir / existing_item["slowFilePath"]).exists()
            )
            if (
                not args.force
                and existing_item is not None
                and existing_sample_rate == args.sample_rate
                and existing_bitrate == args.bitrate
                and out_path.exists()
                and has_matching_slow
            ):
                manifest_by_key[spec.clip_key] = existing_item
                skipped += 1
                continue

            pending_synthesis.append((spec, out_path, rel_path, slow_out_path, slow_rel_path))

        # Partition pending synthesis into <= MAX_PUA_BATCH_SIZE chunks so the PUA table never overflows
        reading_pending = [item for item in pending_synthesis if item[0].tts_tokens is not None]
        non_pua_pending = [item for item in pending_synthesis if item[0].tts_tokens is None]

        chunks: list[list[tuple[ClipSpec, Path, str, Path, str]]] = [
            reading_pending[i : i + MAX_PUA_BATCH_SIZE]
            for i in range(0, len(reading_pending), MAX_PUA_BATCH_SIZE)
        ]
        if not chunks and non_pua_pending:
            chunks = [[]]
        if non_pua_pending:
            chunks[-1].extend(non_pua_pending)

        for chunk_idx, chunk in enumerate(chunks, start=1):
            pua_map = build_augmented_lexicon([item[0] for item in chunk], MODEL_DIR / "lexicon.txt", augmented_lexicon)
            tts = create_tts_engine(augmented_lexicon, tokens_path)
            for spec, out_path, rel_path, slow_out_path, slow_rel_path in chunk:
                tts_input = pua_map.get(spec.clip_key, spec.chinese_text)
                audio = tts.generate(tts_input, sid=0, speed=1.0)
                pcm16, duration_ms = process_samples(audio.samples, audio.sample_rate)
                fut = pool.submit(
                    encode_pcm_to_mp3,
                    pcm16,
                    audio.sample_rate,
                    out_path,
                    args.sample_rate,
                    args.bitrate,
                )

                slow_fut: concurrent.futures.Future | None = None
                slow_duration_ms: int | None = None
                resolved_slow_rel: str | None = None
                if not args.no_slow:
                    slow_audio = tts.generate(tts_input, sid=0, speed=args.slow_speed)
                    slow_pcm16, slow_duration_ms = process_samples(slow_audio.samples, slow_audio.sample_rate)
                    slow_fut = pool.submit(
                        encode_pcm_to_mp3,
                        slow_pcm16,
                        slow_audio.sample_rate,
                        slow_out_path,
                        args.sample_rate,
                        args.bitrate,
                    )
                    resolved_slow_rel = slow_rel_path

                encode_futures.append((spec, rel_path, duration_ms, fut, resolved_slow_rel, slow_duration_ms, slow_fut))
                generated += 1
                if generated % 200 == 0:
                    print(
                        f"[batch {chunk_idx}/{len(chunks)}] synthesized {generated}/{len(pending_synthesis)} "
                        f"entries in {time.monotonic() - t0:.1f}s"
                    )

        for spec, rel_path, duration_ms, fut, resolved_slow_rel, slow_duration_ms, slow_fut in encode_futures:
            sha256 = fut.result()
            entry = {
                "clipKey": spec.clip_key,
                "targetType": spec.target_type,
                "chineseText": spec.chinese_text,
                "pinyinNumbered": spec.pinyin_numbered,
                "filePath": rel_path,
                "mimeType": "audio/mpeg",
                "durationMs": duration_ms,
                "source": "tts",
                "sha256": sha256,
                "sampleRateHz": args.sample_rate,
            }
            if slow_fut is not None and resolved_slow_rel is not None and slow_duration_ms is not None:
                entry["slowFilePath"] = resolved_slow_rel
                entry["slowDurationMs"] = slow_duration_ms
                entry["slowSha256"] = slow_fut.result()
            manifest_by_key[spec.clip_key] = entry

    manifest_entries = sorted(manifest_by_key.values(), key=lambda c: c["clipKey"])
    manifest = {
        "version": 2,
        "engine": "sherpa-onnx/matcha-icefall-zh-baker",
        "format": "audio/mpeg",
        "sampleRateHz": args.sample_rate,
        "bitrate": args.bitrate,
        "slowSpeed": None if args.no_slow else args.slow_speed,
        "clips": manifest_entries,
    }
    manifest_path.write_text(json.dumps(manifest, ensure_ascii=False, indent=2), encoding="utf-8")
    os.chmod(manifest_path, 0o644)

    total_bytes = 0
    slow_clips = 0
    for c in manifest_entries:
        total_bytes += (args.out_dir / c["filePath"]).stat().st_size
        slow_rel = c.get("slowFilePath")
        if slow_rel and (args.out_dir / slow_rel).exists():
            total_bytes += (args.out_dir / slow_rel).stat().st_size
            slow_clips += 1

    elapsed = time.monotonic() - t0
    print(
        f"Done in {elapsed:.1f}s: {len(manifest_entries)} total clips ({slow_clips} with native slow), "
        f"(generated={generated}, reused={skipped}, human={overridden}), "
        f"{args.sample_rate} Hz @ {args.bitrate}, total audio size={total_bytes / (1024 * 1024):.2f} MiB"
    )


if __name__ == "__main__":
    main()
