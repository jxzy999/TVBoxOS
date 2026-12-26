#!/usr/bin/env bash
# Rebuild the four offline clips with Python 3, Pillow, NumPy, FFmpeg (x264/x265)
# and Noto Sans CJK SC. No downloaded footage or audio.
set -euo pipefail
cd "$(dirname "$0")/.."
python3 scripts/x3-patterns.py "$@"
