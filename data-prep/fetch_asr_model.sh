#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "$SCRIPT_DIR/.." && pwd)"
DEST_DIR="$REPO_ROOT/data/models/asr"
MODEL_URL="https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-int8-2025-09-09.tar.bz2"
ARCHIVE_NAME="sherpa-onnx-sense-voice-zh-en-ja-ko-yue-int8-2025-09-09"

FORCE=false
if [[ "${1:-}" == "--force" ]]; then
  FORCE=true
fi

if [[ "$FORCE" != "true" && -f "$DEST_DIR/model.int8.onnx" && -f "$DEST_DIR/tokens.txt" ]]; then
  echo "ASR model already present at $DEST_DIR (pass --force to re-download)."
  exit 0
fi

mkdir -p "$DEST_DIR"
TMP_ARCHIVE="$DEST_DIR/${ARCHIVE_NAME}.tar.bz2"

echo "Downloading SenseVoice int8 ASR model to $DEST_DIR ..."
curl -fsSL -o "$TMP_ARCHIVE" "$MODEL_URL"

if command -v bzip2 >/dev/null 2>&1; then
  tar -xjf "$TMP_ARCHIVE" -C "$DEST_DIR" --strip-components=1
else
  docker run --rm -v "$DEST_DIR:/work" hsk-audio-gen \
    tar -xjf "/work/${ARCHIVE_NAME}.tar.bz2" -C /work --strip-components=1
fi

rm -f "$TMP_ARCHIVE"
rm -rf "$DEST_DIR/test_wavs"
ls -lh "$DEST_DIR"
