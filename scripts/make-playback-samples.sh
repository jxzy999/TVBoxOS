#!/usr/bin/env bash
# Regenerate the silent debug-only test patterns. Requires ffmpeg with libx264/libx265.
set -euo pipefail
cd "$(dirname "$0")/.."
dir=app/src/debug/assets
mkdir -p "$dir"
generate_signal() {
    local size=$1 rate=$2 name=$3
    shift 3
    ffmpeg -hide_banner -loglevel error -nostdin -y \
        -f lavfi -i "smptehdbars=size=$size:rate=$rate" \
        -f lavfi -i "color=white:size=80x80:rate=$rate" \
        -filter_complex "overlay=x='(W-w)*(1-cos(PI*t))/2':y='H/2-h/2'" \
        -t 8 -an -threads 2 -pix_fmt yuv420p -g "$rate" -preset ultrafast -crf 20 \
        "$@" -movflags +faststart "$dir/$name.mp4"
}
generate_signal 1920x1080 60 x3_avc -c:v libx264
generate_signal 3840x2160 30 x3_hevc -c:v libx265 -tag:v hvc1 -x265-params pools=none:frame-threads=2:log-level=error
