#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "$SCRIPT_DIR/.." && pwd)"

docker build -t hsk-audio-gen -f "$SCRIPT_DIR/Dockerfile.audio" "$SCRIPT_DIR"
docker run --rm \
  --user "$(id -u):$(id -g)" \
  -v "$REPO_ROOT:/workspace" \
  -w /workspace \
  hsk-audio-gen \
  python3 /workspace/data-prep/build_audio.py "$@"
