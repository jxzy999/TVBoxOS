#!/usr/bin/env python3
"""Regression checks for counters in exported diagnostic logs."""
from contextlib import redirect_stdout
from io import StringIO
from pathlib import Path
import runpy

report = runpy.run_path(str(Path(__file__).with_name("analyze-x3-log.py")))["report"]


def sample(epoch, rendered, dropped, delta, duration, **extra):
    return dict(type="video_sample", player=1, run="one", t=1000,
                playing=duration > 0, epoch=epoch, rendered=rendered, skipped=1, dropped=dropped,
                sampleMs=duration, renderedDelta=delta, renderFps=delta * 1000 / duration if duration else -1,
                **extra)


stream = StringIO()
with redirect_stdout(stream):
    report([dict(type="session", run="one", t=1),
            dict(type="playback_start", run="one", player=1, engine="exo", live=False, t=1),
            sample(1, 25, 0, 25, 1000), sample(1, 75, 2, 50, 2000),
            sample(1, 75, 2, 0, 0), sample(2, 25, 1, 25, 1000),
            dict(type="playback_start", run="two", player=1, engine="exo", live=True, t=3000),
            dict(sample(1, 0, 0, 0, 5000, noRenderMs=5000, positionMs=5000), run="two")])
text = stream.getvalue()
assert "渲染 100 帧  丢弃 3 帧  掉帧率 2.913%  跳过 2 帧" in text
assert "平均渲染 25.00 fps" in text
assert "掉帧率 未知" in text and "疑似画面停滞" in text
assert text.count("#1") == 2
assert "点播 #1" in text and "直播 #1" in text
print("PASS playback grouping, cumulative counters, pauses, decoder reset, no-frame windows")

stream = StringIO()
with redirect_stdout(stream):
    report([dict(type="session", run="one", t=1)] + [
        dict(type="playback_start", run="one", player=i, engine="exo", live=False, t=1000,
             sampleId=key)
        for i, key in enumerate(["x3_avc", "x3_hevc", "x3_hdr", "x3_hdr4k", "private"], 1)] + [
        dict(type="sample_result", run="one", t=2000, sampleId="x3_hdr", outcome="timeout")])
text = stream.getvalue()
assert "内置测试片 1080p60 H.264 SDR #1" in text
assert "内置测试片 4K30 HEVC SDR #2" in text
assert "内置测试片 1080p30 HEVC HDR10 #3" in text
assert "内置测试片 4K30 HEVC HDR10 #4" in text
assert "1080p30 HEVC HDR10 播放超时" in text
assert "点播 #5" in text and "private" not in text
print("PASS built-in sample identification before decoder initialization and unknown-ID fallback")

stream = StringIO()
with redirect_stdout(stream):
    report([dict(type="session", run="one", t=1),
            dict(type="playback_start", run="one", player=1, engine="exo", t=1, sampleId="x3_hdr"),
            sample(1, 0, 0, 0, 0, state="ended"),
            dict(type="playback_end", run="one", player=1, t=24001, positionMs=24000)])
assert "未记录到首帧，渲染计数为零" in stream.getvalue()
print("PASS ended sample with no output frames")

lifecycle = runpy.run_path(str(Path(__file__).with_name("analyze-x3-log.py")))["lifecycle"]


def events(*rows):
    out = StringIO()
    with redirect_stdout(out):
        lifecycle(rows)
    return out.getvalue()


start = dict(type="playback_start", run="one", player=1, engine="exo", live=False, t=1)
other = dict(start, player=2)
late = dict(type="video_sample", run="one", player=1, reason="periodic", t=5)
end = dict(late, type="playback_end")
releasing = dict(type="release_start", run="one", releasedPlayer=1, t=2)
done = dict(releasing, type="release_end", returned=True, durationMs=35)
assert events(start, other, late, late).count("点播会话重叠") == 1
assert "重叠" not in events(start, other, end, late)
assert "重叠" not in events(start, dict(other, run="two"), late)
assert "重叠" not in events(start, dict(other, live=True), late)
assert "重叠" not in events(start, other, dict(late, reason="release"))
assert "尚未记录" in events(start, end, releasing, other)
fixed = events(start, end, releasing, done, other)
assert "正常返回" in fixed and "尚未记录" not in fixed and "重叠" not in fixed
assert "释放时报错" in events(done, dict(releasing, type="release_error", code=1003))
print("PASS cross-player lifecycle and release timing")
