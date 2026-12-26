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
print("PASS playback grouping, cumulative counters, pauses, decoder reset, no-frame windows")
