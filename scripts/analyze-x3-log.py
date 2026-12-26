#!/usr/bin/env python3
"""离线汇总 X3 性能日志。只使用 Python 标准库，按进程和播放器分组。"""
import argparse
from collections import Counter, defaultdict
from datetime import datetime
import json
from pathlib import Path


BUILTIN_SAMPLES = {
    "x3_avc": "1080p60 H.264 SDR",
    "x3_hevc": "4K30 HEVC SDR",
    "x3_hdr": "1080p30 HEVC HDR10",
    "x3_hdr4k": "4K30 HEVC HDR10",
}


def when(row):
    return datetime.fromtimestamp(row["t"] / 1000).astimezone().isoformat(timespec="seconds")


def describe(values):
    return "未知" if not values else "、".join(dict.fromkeys(values))


def summarize_player(rows):
    start = next((r for r in rows if r["type"] == "playback_start"), {})
    label = ("直播" if start["live"] else "点播") if "live" in start else "片段"
    sample = BUILTIN_SAMPLES.get(start.get("sampleId"))
    if sample:
        label = f"内置测试片 {sample}"
    print(f'\n{when(rows[0])}  {label} #{rows[0]["player"]}  {start.get("engine", "未捕获起点")}')
    samples = [r for r in rows if r["type"] == "video_sample"]
    formats = [r for r in rows if r["type"] == "video_format"] or samples
    sizes = [f'{r["width"]}×{r["height"]}' for r in formats if r.get("width", 0) > 0]
    rates = [f'{r["sourceFps"]:.2f}' for r in formats if r.get("sourceFps", -1) > 0]
    decoders = [f'{r["decoder"]} ({r.get("decoderKind", "unknown")})' for r in rows
                if r["type"] in ("video_sample", "decoder_init") and r.get("track", "video") == "video"
                and r.get("decoder", "unknown") != "unknown"]
    if samples or formats:
        print(f"  视频 {describe(sizes)}  源帧率 {describe(rates)}  解码器 {describe(decoders)}")
    # Each epoch contains cumulative counters, not increments. Never sum adjacent totals.
    epochs = defaultdict(Counter)
    for row in samples:
        if row.get("rendered", -1) >= 0:
            totals = epochs[row["epoch"]]
            for k in ("rendered", "dropped", "skipped"):
                totals[k] = max(totals[k], row[k])
    if epochs:
        rendered, dropped, skipped = [sum(e[k] for e in epochs.values())
                                      for k in ("rendered", "dropped", "skipped")]
        ratio = f"{100 * dropped / (rendered + dropped):.3f}%" if rendered + dropped else "未知"
        print(f"  渲染 {rendered} 帧  丢弃 {dropped} 帧  掉帧率 {ratio}  跳过 {skipped} 帧")
    if (sample and epochs and rendered == 0 and any(r["type"] == "playback_end" for r in rows)
            and not any(r["type"] == "first_frame" for r in rows)):
        print("  未记录到首帧，渲染计数为零。即使进度到达片尾，也不能判为播放成功。")
    windows = [r for r in samples if r.get("playing") and r.get("sampleMs", 0) > 0
               and r.get("renderFps", -1) >= 0]
    if windows:
        seconds = sum(r["sampleMs"] for r in windows) / 1000
        fps = sum(r["renderedDelta"] for r in windows) / seconds
        print(f'  稳定播放采样 {seconds:.1f} 秒  平均渲染 {fps:.2f} fps  '
              f'最低窗口 {min(r["renderFps"] for r in windows):.2f} fps')
    stalls = [r for r in windows if r.get("noRenderMs", 0) > 0]
    for r in stalls:
        print(f'  疑似画面停滞，进度 {r["positionMs"]/1000:.1f} 秒，'
              f'过去 {r["noRenderMs"]/1000:.1f} 秒进度前进但无新渲染帧')
    ijk = [r for r in rows if r["type"] == "ijk_sample" and r.get("playing")]
    if ijk:
        kinds = [{1: "avcodec", 2: "MediaCodec"}.get(r.get("decoderId"), "未知") for r in ijk]
        print(f'  IJK {describe(kinds)}  最近解码 {ijk[-1].get("decodeFps", "未知")} fps  '
              f'最近输出 {ijk[-1].get("outputFps", "未知")} fps')
    ended = False
    for r in rows:
        if r["type"] == "video_sample":
            if r.get("state") == "ended":
                ended = True
            elif r.get("playing"):
                ended = False
        if r["type"] == "first_frame":
            print(f'  首帧 {r["firstFrameMs"]} ms')
        if r["type"] in ("player_error", "codec_error"):
            context = "播放结束后" if ended else "播放期间"
            detail = f' HTTP={r["httpStatus"]}' if r.get("httpStatus", -1) > 0 else ""
            print(f'  {when(r)}  {context}  {r["type"]} {r.get("error", "")} '
                  f'{r.get("cause", "")} code={r.get("code", "-")}{detail}  '
                  f'positionMs={r.get("positionMs", "-")}')
    waits = [r["durationMs"] for r in rows if r["type"] == "buffering_end" and r["kind"] == "rebuffer"]
    loads = Counter(r.get("httpStatus", -1) for r in rows if r["type"] == "load_error" and not r.get("canceled"))
    if samples:
        print(f'  中途缓冲 {len(waits)} 次，共 {sum(waits)} ms  '
              f'音频欠载 {sum(r["type"] == "audio_underrun" for r in rows)} 次')
    if loads:
        print(f"  加载错误 {sum(loads.values())} 次，HTTP 分布 {dict(loads)}")


def lifecycle(rows):
    """Use continued periodic samples as evidence. Missing end rows alone prove nothing."""
    active, overlap, releasing = defaultdict(set), set(), set()
    for r in rows:
        event = r["type"]
        run = r.get("run")
        player = r.get("player", r.get("releasedPlayer"))
        key = (run, player)
        if event == "playback_start" and r.get("engine") == "exo" and r.get("live") is False:
            for old in active[run]:
                if old != player:
                    overlap.add((run, old, player))
            for old_run, old in sorted(releasing):
                if old_run == run:
                    print(f'{when(r)}  #{player} 启动时尚未记录 #{old} 释放返回')
            active[run].add(player)
        elif event == "video_sample" and r.get("reason") == "periodic":
            for item in sorted(overlap):
                old_run, old, new = item
                if (old_run, old) == key:
                    print(f'{when(r)}  点播会话重叠，#{new} 开始后 #{old} 仍在周期采样，'
                          '请核查后台释放。采样不能证明硬件在同时解码。')
                    overlap.remove(item)
        elif event == "playback_end":
            active[run].discard(player)
            overlap = {item for item in overlap if item[:2] != key}
        elif event == "release_start":
            releasing.add(key)
        elif event == "release_end":
            releasing.discard(key)
            outcome = "正常返回" if r.get("returned") else "未正常返回"
            print(f'{when(r)}  #{player} 释放调用{outcome}，耗时 {r.get("durationMs", "?")} ms')
        elif event == "release_error":
            print(f'{when(r)}  #{player} 释放时报错，code={r.get("code", "?")}')
        elif event in ("vod_suspend", "vod_resume"):
            phase = "退后台保存" if event == "vod_suspend" else "回到原页读取"
            print(f'{when(r)}  点播{phase}断点 {r["positionMs"]/1000:.3f} 秒')


def report(rows):
    if not rows:
        raise ValueError("没有有效记录")
    counts = Counter(r["type"] for r in rows)
    print(f'日志范围 {when(rows[0])} 至 {when(rows[-1])}，共 {len(rows)} 条')
    print(f'播放错误 {counts["player_error"]} 次，解码错误 {counts["codec_error"]} 次，'
          f'Java 崩溃 {counts["crash"]} 次，内存回收通知 {counts["trim_memory"]} 次')
    if counts["metrics_lost"] or counts["recording_paused"] or rows[0]["type"] != "session":
        print("记录有暂停、轮转或缺失，累计值可能包含采样范围之外的播放。")
    resources = [r for r in rows if r["type"] == "resources"]
    if resources:
        cpu = [r["cpuPct"] for r in resources if r["cpuPct"] >= 0]
        mem = [r["availableMiB"] for r in resources if r["availableMiB"] > 0]
        print(f'进程 CPU 峰值 {str(max(cpu))+"%" if cpu else "未知"}（单核为 100%）  '
              f'Java 堆峰值 {max(r["heapMiB"] for r in resources)} MiB  '
              f'系统最低可用内存 {min(mem) if mem else "未知"} MiB')
    ui = [r for r in rows if r["type"] == "ui_sample"]
    if ui:
        print(f'界面主线程最长帧回调间隔 {max(r["maxGapMs"] for r in ui)} ms，静态界面绘制次数少属正常。')
    lifecycle(rows)
    players = defaultdict(list)
    for row in rows:
        if row["type"] in ("crash", "resolve_timeout", "resolve_failure", "live_empty", "vod_error"):
            print(when(row), row["type"], row.get("error", ""),
                  f'进度 {row["positionMs"]/1000:.3f} 秒，重试延迟 {row["retryDelayMs"]} ms'
                  if row["type"] == "vod_error" else "")
        if row["type"] == "sample_result" and row.get("sampleId") in BUILTIN_SAMPLES:
            result = {"ended": "播放结束", "cancelled": "提前退出", "error": "播放失败",
                      "timeout": "播放超时"}.get(row.get("outcome"), "未知")
            print(when(row), BUILTIN_SAMPLES[row["sampleId"]], result)
        if "player" in row:
            players[(row["run"], row["player"])].append(row)
    for group in players.values():
        summarize_player(group)
    print("\n未知值不代表零。解码器名称仅供推断，渲染计数不能证明投影画面清晰或没有黑屏。")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("log", type=Path)
    args = parser.parse_args()
    try:
        with args.log.open(encoding="utf-8") as f:
            report([json.loads(line) for line in f if line.strip()])
    except (ValueError, KeyError, OSError, TypeError, OverflowError) as exc:
        parser.error(f"读取日志失败，请检查文件是否完整。{exc}")
