#!/usr/bin/env python3
"""
Downloads LXGW WenKai GB (SIL OFL 1.1) and subsets it into a compact WOFF2 file
covering 100% of the offline HSK 1-9 vocabulary, stroke data, lessons, phrases,
CC-CEDICT simplified entries, and CJK UI punctuation/radicals.
"""

import gzip
import io
import json
import tarfile
import urllib.request
import zipfile
from pathlib import Path

from fontTools.subset import Options, Subsetter, load_font, save_font
from fontTools.ttLib import TTFont

from secure_cache import (
    atomic_write_bytes,
    default_cache_dir,
    ensure_private_cache_dir,
    has_valid_cached_file,
    read_regular_file_bytes,
)

REPO_ROOT = Path(__file__).resolve().parent.parent
DATA_DIR = REPO_ROOT / "src" / "main" / "resources" / "data"
STATIC_DIR = REPO_ROOT / "src" / "main" / "resources" / "static"
FONTS_OUT = STATIC_DIR / "fonts"
CACHE_DIR = default_cache_dir("font-cache", "HSK_FONT_CACHE")

CJK_RANGES = [
    (0x2E80, 0x2EFF),  # CJK Radicals Supplement
    (0x2F00, 0x2FDF),  # Kangxi Radicals
    (0x2FF0, 0x2FFF),  # Ideographic Description Characters
    (0x3000, 0x303F),  # CJK Symbols and Punctuation
    (0x31C0, 0x31EF),  # CJK Strokes
    (0x3400, 0x4DBF),  # CJK Unified Ideographs Extension A
    (0x4E00, 0x9FFF),  # CJK Unified Ideographs
    (0xF900, 0xFAFF),  # CJK Compatibility Ideographs
    (0xFE30, 0xFE4F),  # CJK Compatibility Forms
    (0xFF00, 0xFFEF),  # Halfwidth and Fullwidth Forms
]

ALWAYS_INCLUDE_RANGES = [
    (0x2FF0, 0x2FFF),  # IDS description characters
    (0x3000, 0x303F),  # CJK symbols and punctuation
    (0x31C0, 0x31EF),  # CJK strokes
    (0xFF00, 0xFFEF),  # Fullwidth ASCII / punctuation
]

USER_AGENT = "hsk-revision-font-builder/1.0"


def in_cjk_ranges(cp: int) -> bool:
    return any(lo <= cp <= hi for lo, hi in CJK_RANGES)


def download_bytes(url: str) -> bytes:
    req = urllib.request.Request(url, headers={"User-Agent": USER_AGENT})
    with urllib.request.urlopen(req, timeout=120) as resp:
        return resp.read()


def ensure_source_font() -> tuple[Path, Path]:
    cache_dir = ensure_private_cache_dir(CACHE_DIR)
    ttf_path = cache_dir / "LXGWWenKaiGB-Regular.ttf"
    ofl_path = cache_dir / "OFL-LXGW-WenKai-GB.txt"

    if not has_valid_cached_file(ttf_path):
        print("Fetching latest lxgw/LxgwWenkaiGB release metadata...")
        release = json.loads(
            download_bytes("https://api.github.com/repos/lxgw/LxgwWenkaiGB/releases/latest").decode("utf-8")
        )
        assets = release.get("assets", [])
        ttf_asset = next(
            (a for a in assets if a["name"].endswith("LXGWWenKaiGB-Regular.ttf")),
            None,
        )
        if ttf_asset:
            print(f"Downloading {ttf_asset['name']} ({ttf_asset['size'] / 1024 / 1024:.2f} MB)...")
            atomic_write_bytes(ttf_path, download_bytes(ttf_asset["browser_download_url"]))
        else:
            archive_asset = next(
                (
                    a
                    for a in assets
                    if any(a["name"].endswith(ext) for ext in (".zip", ".tar.gz", ".tgz", ".tar.xz"))
                    and "mono" not in a["name"].lower()
                ),
                None,
            )
            if not archive_asset:
                raise RuntimeError(f"Could not locate LXGWWenKaiGB-Regular.ttf in release assets: {[a['name'] for a in assets]}")
            print(f"Downloading archive {archive_asset['name']}...")
            raw = download_bytes(archive_asset["browser_download_url"])
            if archive_asset["name"].endswith(".zip"):
                with zipfile.ZipFile(io.BytesIO(raw)) as zf:
                    member = next(m for m in zf.namelist() if m.endswith("LXGWWenKaiGB-Regular.ttf"))
                    atomic_write_bytes(ttf_path, zf.read(member))
                    ofl_member = next((m for m in zf.namelist() if m.upper().endswith("OFL.TXT")), None)
                    if ofl_member and not has_valid_cached_file(ofl_path):
                        atomic_write_bytes(ofl_path, zf.read(ofl_member))
            else:
                with tarfile.open(fileobj=io.BytesIO(raw), mode="r:*") as tf:
                    member = next(m for m in tf.getmembers() if m.name.endswith("LXGWWenKaiGB-Regular.ttf"))
                    extracted = tf.extractfile(member)
                    if extracted is None:
                        raise RuntimeError("Failed to extract font file from tar archive")
                    atomic_write_bytes(ttf_path, extracted.read())

    if not has_valid_cached_file(ofl_path):
        for branch in ("main", "master"):
            try:
                atomic_write_bytes(
                    ofl_path,
                    download_bytes(f"https://raw.githubusercontent.com/lxgw/LxgwWenkaiGB/{branch}/OFL.txt"),
                )
                break
            except Exception:
                continue
        if not has_valid_cached_file(ofl_path):
            raise RuntimeError("Could not download OFL.txt from lxgw/LxgwWenkaiGB")

    return ttf_path, ofl_path


def collect_codepoints() -> tuple[set[int], set[int]]:
    codepoints: set[int] = set()
    for lo, hi in ALWAYS_INCLUDE_RANGES:
        codepoints.update(range(lo, hi + 1))

    def add_text(text: str) -> None:
        for ch in text:
            cp = ord(ch)
            if in_cjk_ranges(cp):
                codepoints.add(cp)

    vocab_data = json.loads((DATA_DIR / "hsk-vocab-1-9.json").read_text(encoding="utf-8"))
    hsk_core_cjk: set[int] = set()
    for entry in vocab_data["entries"]:
        for ch in entry["simplified"]:
            cp = ord(ch)
            if 0x4E00 <= cp <= 0x9FFF:
                hsk_core_cjk.add(cp)
                codepoints.add(cp)

    add_text((DATA_DIR / "hsk-vocab-1-9.json").read_text(encoding="utf-8"))
    add_text((DATA_DIR / "lessons-1-9.json").read_text(encoding="utf-8"))

    with gzip.open(DATA_DIR / "hanzi-strokes.json.gz", "rt", encoding="utf-8") as f:
        add_text(f.read())
    with gzip.open(DATA_DIR / "example-phrases.json.gz", "rt", encoding="utf-8") as f:
        add_text(f.read())

    with gzip.open(DATA_DIR / "cedict-simplified.tsv.gz", "rt", encoding="utf-8") as f:
        for line in f:
            simplified = line.split("\t", 1)[0]
            add_text(simplified)

    static_files = [
        STATIC_DIR / "index.html",
        STATIC_DIR / "icon.svg",
        *sorted((STATIC_DIR / "js").glob("*.js")),
    ]
    for path in static_files:
        add_text(path.read_text(encoding="utf-8"))

    return codepoints, hsk_core_cjk


def main() -> None:
    ttf_path, ofl_path = ensure_source_font()
    codepoints, hsk_core_cjk = collect_codepoints()
    print(f"Collected {len(codepoints)} target Unicode codepoints ({len(hsk_core_cjk)} HSK 1-9 CJK chars).")

    FONTS_OUT.mkdir(parents=True, exist_ok=True)
    out_woff2 = FONTS_OUT / "LXGWWenKaiGB-Regular.woff2"
    out_ofl = FONTS_OUT / "OFL-LXGW-WenKai-GB.txt"

    options = Options()
    options.flavor = "woff2"
    options.desubroutinize = False
    options.layout_features = ["*"]

    ttf_bytes = read_regular_file_bytes(ttf_path)
    ofl_bytes = read_regular_file_bytes(ofl_path)

    font = load_font(io.BytesIO(ttf_bytes), options)
    subsetter = Subsetter(options=options)
    subsetter.populate(unicodes=codepoints)
    subsetter.subset(font)
    save_font(font, str(out_woff2), options)
    out_ofl.write_bytes(ofl_bytes)

    verify_font = TTFont(str(out_woff2))
    cmap = verify_font.getBestCmap() or {}
    for ch in ("包", "子", "汉"):
        assert ord(ch) in cmap, f"Missing expected character {ch} in WOFF2 output"
    missing_hsk = [chr(cp) for cp in sorted(hsk_core_cjk) if cp not in cmap]
    assert not missing_hsk, f"Missing HSK 1-9 characters from WOFF2: {missing_hsk[:20]}"

    size_mb = out_woff2.stat().st_size / (1024 * 1024)
    print(f"Wrote {out_woff2} ({size_mb:.2f} MB, {len(verify_font.getGlyphOrder())} glyphs, {len(cmap)} mapped codepoints).")
    print("Verified 100% coverage of all HSK 1-9 characters including 包 and 子.")


if __name__ == "__main__":
    main()
