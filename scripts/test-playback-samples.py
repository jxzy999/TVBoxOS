#!/usr/bin/env python3
"""Check the X3 test reels with ffprobe and ffmpeg, in source or inside a built APK."""
import argparse
from array import array
from fractions import Fraction
import json
from pathlib import Path
import subprocess
import sys
import tempfile
from zipfile import ZipFile


ASSETS = Path(__file__).resolve().parents[1] / "app/src/main/assets"
SECONDS = 24
SAMPLES = {
    "x3_avc.mp4": ("h264", 1920, 1080, 60, False),
    "x3_hevc.mp4": ("hevc", 3840, 2160, 30, False),
    "x3_hdr.mp4": ("hevc", 1920, 1080, 30, True),
    "x3_hdr4k.mp4": ("hevc", 3840, 2160, 30, True),
}


def verify(path, codec, width, height, fps, hdr):
    def check(ok, message):
        if not ok:
            raise SystemExit(f"FAIL {path.name}: {message}")

    check(path.is_file(), "missing sample")
    probe = json.loads(subprocess.check_output([
        "ffprobe", "-v", "error", "-read_intervals", "%+#8", "-show_streams",
        "-show_frames", "-of", "json", path]))
    check(len(probe["streams"]) == 1, "expected one silent video track")
    stream = probe["streams"][0]
    expected = dict(codec_type="video", codec_name=codec, width=width, height=height,
                    profile="Main 10" if hdr else ("High" if codec == "h264" else "Main"),
                    sample_aspect_ratio="1:1", field_order="progressive", color_range="tv",
                    pix_fmt="yuv420p10le" if hdr else "yuv420p",
                    color_space="bt2020nc" if hdr else "bt709",
                    color_primaries="bt2020" if hdr else "bt709",
                    color_transfer="smpte2084" if hdr else "bt709")
    for key, value in expected.items():
        check(stream.get(key) == value, f"{key}: expected {value}, got {stream.get(key)}")
    check(Fraction(stream["duration"]) == SECONDS, f"expected {SECONDS} seconds")
    for key in ("r_frame_rate", "avg_frame_rate"):
        check(Fraction(stream[key]) == fps, f"expected {key} of {fps} fps")
    if hdr:
        # Read the HDR10 SEI from decoded frames, not just the MP4 color tags.
        side = {item["side_data_type"]: item for frame in probe["frames"]
                for item in frame.get("side_data_list", [])}
        mastering = side.get("Mastering display metadata", {})
        light = side.get("Content light level metadata", {})
        check(Fraction(mastering.get("max_luminance", 0)) == 1000, "expected 1,000-nit mastering")
        check(light.get("max_content", 0) == 1000 >= light.get("max_average", 0) > 0,
              "missing or invalid MaxCLL / MaxFALL")

        # Inspect actual 10-bit legal-range PQ codes from the chart. A file
        # carrying HDR metadata on unconverted SDR pixels must fail this check.
        plane = array("H", subprocess.check_output([
            "ffmpeg", "-v", "error", "-nostdin", "-threads", "2", "-i", path,
            "-frames:v", "1", "-pix_fmt", "yuv420p10le", "-f", "rawvideo", "-"]))
        if sys.byteorder == "big":
            plane.byteswap()
        scale = width // 1920
        # ST 2084 luminance patches, 0, .01, .1, 1, 10 ... 1,000 cd/m².
        for i, expected_code in enumerate([64, 83, 119, 195, 327, 450, 509, 573, 636, 674, 701, 723]):
            code = plane[(845 * width + 157 + 146*i) * scale]
            check(abs(code - expected_code) <= 5, f"PQ step {i} out of range: {code}")
        start = (985 * width + 960) * scale
        check(len(set(plane[start:start + 876*scale])) > 256, "insufficient depth on PQ ramp")

    # Keep every decoded frame, including duplicates. Downsample only for comparison.
    pixels = 160 * 90
    raw = subprocess.check_output([
        "ffmpeg", "-v", "error", "-nostdin", "-xerror", "-threads", "2", "-i", path,
        "-filter_threads", "1", "-vf", "scale=160:90:flags=fast_bilinear,format=gray",
        "-vsync", "0", "-f", "rawvideo", "-"])
    frames = SECONDS * fps
    check(len(raw) == frames * pixels, f"expected {frames} decoded frames")
    # Require substantial luma changes in every second, catching stills and doubled frames.
    for second in range(SECONDS):
        start = second * fps * pixels
        changes = 0
        for offset in range(start, start + (fps - 1) * pixels, pixels):
            a = raw[offset:offset + pixels]
            b = raw[offset + pixels:offset + 2 * pixels]
            if any(abs(x - y) >= 12 for x, y in zip(a, b)):
                changes += 1
        check(changes >= 0.75 * (fps - 1), f"insufficient motion at second {second}")
    print(f"PASS {path.name}: {width}x{height} {fps} fps {codec} "
          f"{'HDR10' if hdr else 'SDR'}, {frames} decoded frames")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("source", nargs="?", type=Path, default=ASSETS,
                        help="APK file or directory of MP4s (default: app/src/main/assets)")
    source = parser.parse_args().source.resolve()
    if source.is_dir():
        for name, spec in SAMPLES.items():
            verify(source / name, *spec)
    else:
        if not source.is_file():
            parser.error(f"missing APK or directory: {source}")
        with ZipFile(source) as apk, tempfile.TemporaryDirectory() as directory:
            for name, spec in SAMPLES.items():
                entry = "assets/" + name
                if entry not in apk.namelist():
                    raise SystemExit(f"FAIL missing {entry}")
                verify(Path(apk.extract(entry, directory)), *spec)


if __name__ == "__main__":
    main()
