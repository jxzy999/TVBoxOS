#!/usr/bin/env python3
"""在已打开 TVBox X3 的模拟器上检查 HLS 点播断流恢复。"""

import argparse
from contextlib import ExitStack
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import json
from pathlib import Path
import re
import subprocess
import sys
import tempfile
import threading
import time
from urllib.parse import quote, urlencode, urlsplit
from urllib.request import ProxyHandler, build_opener


def generate(folder):
    print("生成 360 秒 H.264 + AAC 测试流…", flush=True)
    subprocess.run([
        "ffmpeg", "-nostdin", "-loglevel", "error",
        "-f", "lavfi", "-i", "smptehdbars=size=256x144:rate=6",
        "-f", "lavfi", "-i", "anullsrc=r=22050:cl=mono", "-t", "360",
        "-vf", r"drawtext=font=Monospace:text='%{pts\:hms}':fontsize=24:"
               "fontcolor=white:box=1:boxcolor=black:x=(w-tw)/2:y=(h-th)/2",
        "-c:v", "libx264", "-threads", "2", "-preset", "ultrafast",
        "-pix_fmt", "yuv420p", "-g", "24", "-sc_threshold", "0", "-c:a", "aac",
        "-f", "hls", "-hls_time", "4", "-hls_playlist_type", "vod",
        "-hls_segment_filename", "s%03d.ts", "index.m3u8",
    ], cwd=folder, check=True)


class Handler(BaseHTTPRequestHandler):
    def do_GET(self):
        s = self.server
        path = urlsplit(self.path).path
        name = path.rsplit("/", 1)[-1]
        if path != f"/{s.tag}/{name}" or not re.fullmatch(r"index\.m3u8|s\d{3}\.ts", name):
            return self.send_error(404)
        file = s.folder / name
        if not file.is_file():
            return self.send_error(404)

        playlist = name == "index.m3u8"
        with s.lock:
            if playlist and s.failures:
                s.reloaded = True
            fail = name == s.target and not s.reloaded
            if fail:
                s.failures += 1
        if fail:
            return self.send_error(503)

        data = file.read_bytes()
        start, end = 0, len(data) - 1
        byte_range = self.headers.get("Range")
        if byte_range:
            match = re.fullmatch(r"bytes=(\d+)-(\d*)", byte_range)
            if not match:
                return self.send_error(416)
            start = int(match[1])
            end = min(end, int(match[2] or end))
            if start > end:
                return self.send_error(416)
        self.send_response(206 if byte_range else 200)
        if byte_range:
            self.send_header("Content-Range", f"bytes {start}-{end}/{len(data)}")
        self.send_header("Accept-Ranges", "bytes")
        self.send_header("Content-Length", str(end - start + 1))
        self.send_header("Content-Type", "application/vnd.apple.mpegurl" if playlist else "video/mp2t")
        self.end_headers()
        self.wfile.write(data[start:end + 1])
        if name == s.target:
            s.delivered = True

    def log_error(self, *args):
        pass  # log_request already records the HTTP status.

    def log_request(self, code="-", size="-"):
        print(time.strftime("%H:%M:%S"), code, self.path, self.headers.get("Range", ""), flush=True)


def monitor(server, base, url, at, timeout, through):
    http = build_opener(ProxyHandler({}))
    with http.open(base + "/action", urlencode({"do": "push", "url": url}).encode(), timeout=10) as r:
        if r.read().strip() != b"ok":
            raise RuntimeError("TVBox 未确认推送")
    print("如停在详情页，请按确认播放。请保持正常速度，不要手动跳转。", flush=True)
    deadline = time.monotonic() + timeout
    peak = 0
    before = False
    after = None
    while time.monotonic() < deadline:
        time.sleep(2)
        try:
            with http.open(base + "/media", timeout=5) as r:
                media = json.load(r)
        except (OSError, ValueError) as e:
            print(e, flush=True)
            continue
        if server.tag not in media.get("url", ""):
            continue  # The detail activity may still be showing the previous episode.
        pos = media["position"] / 1000
        duration = media["duration"] / 1000
        print(time.strftime("%H:%M:%S"), f"state={media['state']} {pos:.2f}/{duration:.2f}s", flush=True)
        if duration <= 0:
            continue
        if abs(duration - 360) > 1:
            raise RuntimeError(f"总时长异常 {duration:.2f}s")
        if pos < peak - 2:
            raise RuntimeError(f"播放进度从 {peak:.2f}s 回退到 {pos:.2f}s")
        peak = max(peak, pos)
        if at - 10 <= pos <= at + 0.5:
            before = True
        if before and server.reloaded and server.delivered and pos >= at + 4 and media["state"] == 3:
            if after is None:
                after = pos
            elif pos >= after + 3 and pos >= through:
                print(f"PASS 断流 {at}s，503 共 {server.failures} 次，重取清单后播放到 {pos:.2f}s")
                return
    raise RuntimeError(f"超时，最高进度 {peak:.2f}s，503 共 {server.failures} 次，"
                       f"重取清单={server.reloaded}，分片送达={server.delivered}")


def main():
    parser = argparse.ArgumentParser(description=__doc__, epilog=(
        "需要 ffmpeg（libx264、drawtext、AAC）和 adb。请使用无外部插件的测试配置及 Exo 播放器。"
        "示例 python3 scripts/test-x3-hls.py --serial emulator-5554 --at 156"))
    mode = parser.add_mutually_exclusive_group(required=True)
    mode.add_argument("--serial", help="指定 emulator-数字，自动转发、推送和检查")
    mode.add_argument("--serve-only", action="store_true", help="仅启动本地测试源并打印播放地址，不操作 adb")
    parser.add_argument("--at", type=int, choices=(48, 156), default=48, help="断流时间（秒，默认 48）")
    parser.add_argument("--through", type=int, default=0, help="恢复后继续观察至第几秒，最大 359 秒")
    parser.add_argument("--port", type=int, default=18765, help="测试源及 reverse 端口（默认 18765）")
    parser.add_argument("--tv-port", type=int, default=9978, help="模拟器内 TVBox 端口（默认 9978）")
    parser.add_argument("--timeout", type=int, help="推送后的超时秒数（默认观察时间加 300）")
    args = parser.parse_args()
    if args.serial is not None and not re.fullmatch(r"emulator-\d+", args.serial):
        parser.error("--serial 必须是 emulator-数字")
    if not 0 <= args.port <= 65535 or not 1 <= args.tv_port <= 65535:
        parser.error("端口超出范围")
    if not 0 <= args.through <= 359:
        parser.error("--through 范围为 0 到 359")
    if args.timeout is not None and args.timeout <= 0:
        parser.error("--timeout 必须为正数")

    def adb(*cmd):
        return subprocess.check_output(["adb", "-s", args.serial, *cmd], text=True, timeout=15).strip()

    with ExitStack() as stack:
        folder = Path(stack.enter_context(tempfile.TemporaryDirectory(prefix="x3-hls-")))
        server = stack.enter_context(ThreadingHTTPServer(("127.0.0.1", args.port), Handler))
        server.folder = folder
        server.tag = f"x3-{time.time_ns()}"  # Unique playback history for every run.
        server.lock = threading.Lock()
        server.target = f"s{args.at // 4:03d}.ts"
        server.failures = 0
        server.reloaded = server.delivered = False
        generate(folder)
        upstream = f"http://127.0.0.1:{server.server_port}/{server.tag}/index.m3u8"
        url = f"http://127.0.0.1:{args.tv_port}/proxy?go=live&type=m3u8&url={quote(upstream, safe='')}"
        print(upstream, url, sep="\n", flush=True)
        if args.serve_only:
            server.serve_forever()
            return
        port = f"tcp:{server.server_port}"
        adb("reverse", "--no-rebind", port, port)
        stack.callback(adb, "reverse", "--remove", port)
        host = adb("forward", "tcp:0", f"tcp:{args.tv_port}")
        stack.callback(adb, "forward", "--remove", f"tcp:{host}")
        threading.Thread(target=server.serve_forever, daemon=True).start()
        stack.callback(server.shutdown)
        monitor(server, f"http://127.0.0.1:{host}", url, args.at,
                args.timeout or max(args.at, args.through) + 300, args.through)


if __name__ == "__main__":
    try:
        main()
    except (OSError, subprocess.SubprocessError, RuntimeError) as error:
        sys.exit(f"FAIL {error}")
    except KeyboardInterrupt:
        sys.exit(130)
