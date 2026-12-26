"""Generate the X3 motion, colour and luminance charts at native resolution."""
from pathlib import Path
import math
import os
import random
import subprocess
import sys
import tempfile

import numpy as np
from PIL import Image, ImageDraw, ImageFont

ASSETS = Path(__file__).resolve().parents[1] / "app/src/main/assets"
FONT = os.environ.get("X3_FONT", "/usr/share/fonts/opentype/noto/NotoSansCJK-Bold.ttc")
INDEX = int(os.environ.get("X3_FONT_INDEX", "2"))
CLIPS = {
    "x3_avc": (1, 60, False),
    "x3_hevc": (2, 30, False),
    "x3_hdr": (1, 30, True),
    "x3_hdr4k": (2, 30, True),
}
BG = "#0a1526"


def pq(nits):
    """ST 2084 inverse EOTF. Inputs are absolute display luminances."""
    l = (np.asarray(nits) / 10000) ** (2610 / 16384)
    return ((3424 / 4096 + (2413 / 128) * l) / (1 + (2392 / 128) * l)) ** (2523 / 32)


def convert(image, hdr):
    # Author graphics in display-referred Rec.709 (gamma 2.4). Map diffuse white
    # to 203 cd/m² for PQ. The native ramp and highlights are added separately.
    rgb = np.asarray(image, dtype=np.float32) / 255
    if hdr:
        matrix = np.array([[.627404, .329283, .043313], [.069097, .919540, .011363],
                           [.016391, .088013, .895596]], dtype=np.float32)
        rgb = pq(((rgb ** 2.4) @ matrix.T) * 203)
    r, g, b = rgb.transpose(2, 0, 1)
    kr, kb = (.2627, .0593) if hdr else (.2126, .0722)
    y = kr * r + (1 - kr - kb) * g + kb * b
    scale, dtype = (4, '<u2') if hdr else (1, 'u1')
    planes = [np.rint((16 + 219 * y) * scale).astype(dtype)]
    for component, k in ((b, kb), (r, kr)):
        sub = (component - y).reshape(y.shape[0] // 2, 2, y.shape[1] // 2, 2).mean(axis=(1, 3))
        planes.append(np.rint((128 + 112 * sub / (1 - k)) * scale).astype(dtype))
    return planes


def frame_layers(s, rate, hdr):
    rng = random.Random(431)
    canvas = Image.new('RGB', (1920*s, 1080*s), BG)
    d = ImageDraw.Draw(canvas)
    def rect(x, y, w, h, fill):
        d.rectangle((x*s, y*s, (x+w)*s-1, (y+h)*s-1), fill)
    def label(x, y, string, size, color='white', anchor='lm'):
        face = ImageFont.truetype(FONT, size*s, index=INDEX)
        d.text((x*s, y*s), string, color, font=face, anchor=anchor)
    accent = '#ffbc68' if hdr else '#63e0cc'
    label(86, 58, 'JMGO  X3     /     离线播放测试', 27, accent)
    label(82, 126, ('4K' if s == 2 else '1080p') + '   ·   %d FPS' % rate, 55)
    label(770, 65, 'HEVC Main 10' if hdr else ('H.264 High' if rate == 60 else 'HEVC Main'), 32)
    label(770, 121, 'HDR10   /   PQ   /   BT.2020' if hdr else 'SDR   /   BT.709', 30, accent)
    label(1832, 56, '秒内帧序号', 25, '#9cb5c8', 'rm')
    label(1832, 120, '/  %02d' % rate, 40, '#9cb5c8', 'rm')
    # A seamless lateral pan. The slow skyline and faster white marker use
    # exact even-pixel offsets, including at the 8-second loop boundary.
    top, bottom = 190, 646
    for i in range((bottom-top)*s):
        t = i / ((bottom-top)*s)
        stops = [0, .30, .63, .84, 1]
        rgb = tuple(round(np.interp(t, stops, channel)) for channel in (
            [19, 60, 224, 251, 55], [41, 87, 132, 174, 78], [84, 140, 127, 114, 105]))
        d.line((0, top*s+i, 1920*s, top*s+i), rgb)
    for _ in range(95):
        x, y = rng.randrange(1920), rng.randrange(198, 350)
        rect(x, y, rng.randrange(1, 4), 2, '#b9cae2')
    d.ellipse((1310*s, 316*s, 1518*s-1, 524*s-1), '#ffe8ad')
    for layer, color in enumerate(('#996688', '#5e5076', '#344267')):
        points = []
        for x in range(0, 1921, 30):
            wave = 54 * math.sin(math.tau*x/640 + layer) + 27 * math.sin(math.tau*x/240)
            y = 431 + layer*56 + wave + (rng.randint(-14, 14) if x%1920 else 0)
            points.append((x*s, int(y*s)))
        d.polygon(points + [(1920*s, bottom*s-1), (0, bottom*s-1)], color)
    for row, color in enumerate(('#293957', '#101e38')):
        x = 0
        while x < 1920:
            w = min(1920-x, rng.randrange(30, 88))
            y = rng.randrange(410 + row*100, 584)
            rect(x, y, w, bottom-y, color)
            if w > 20 and rng.random() < .48:
                rect(x+6, y-15, w-16, 15, color)
                rect(x+10, y-45, 2, 30, color)
                rect(x+10, y-46, 3, 3, '#ffad72')
            for j in range(y+10, bottom-6, 13):
                for i in range(x+5, x+w-5, 10):
                    if rng.random() < .42:
                        rect(i, j, 5, 4, rng.choice(('#83acc6', '#f2ac67', '#ffda85')))
            x += w + rng.randrange(3, 14)
    for x in range(0, 1920, 24):
        rect(x, 675, 2, 29 if x % 120 == 0 else 13, '#617998')
    label(84, 765, '亮度阶梯    /    cd/m²' if hdr else '灰阶    /    视频信号电平', 26, '#b3c6dc')
    label(1836, 765, '观察横移是否连贯、相邻色阶是否可分辨', 25, '#b3c6dc', 'rm')
    levels = ([0, .01, .1, 1, 10, 50, 100, 203, 400, 600, 800, 1000] if hdr
              else [0, 2, 5, 10, 20, 30, 40, 50, 65, 80, 95, 100])
    for i, level in enumerate(levels):
        label(157+146*i, 917, str(level)+('' if hdr else '%'), 24, '#dfebf5', 'mm')
    for i, color in enumerate(('#ee5660', '#ffb141', '#f1e24c', '#5ddd88', '#44d4ec', '#5183f3', '#c277eb')):
        rect(84+i*120, 964, 120, 48, color)
    planes = convert(canvas, hdr)
    y = planes[0]
    # Legal-range signal values, 64..940 at 10 bit. Render the PQ ramp
    # directly into 10-bit luma without passing through an 8-bit RGB image.
    codes = np.rint(64+876*pq(levels) if hdr else 16+219*np.array(levels)/100)
    for i, code in enumerate(codes):
        start = 86 + 146*i
        y[810*s:886*s, start*s:(start+142)*s] = code
    y[964*s:1012*s, 960*s:1836*s] = np.rint(np.linspace(codes[0], codes[-1], 876*s))
    digits = []
    for f in range(1, rate+1):
        box = Image.new('RGB', (112*s, 76*s), BG)
        d = ImageDraw.Draw(box)
        label(56, 36, '%02d' % f, 54, accent, 'mm')
        digits.append(convert(box, hdr))
    for index, plane in enumerate(planes):
        k = 1 if index == 0 else 2
        sky = plane[top*s//k:bottom*s//k]
        ruler = plane[664*s//k:718*s//k].copy()
        yield (plane, sky, np.tile(sky, (1, 2)), ruler, [n[index] for n in digits], k)


def generate(name, out):
    s, rate, hdr = CLIPS[name]
    print('Encoding', name, flush=True)
    codec = 'libx264' if rate == 60 else 'libx265'
    options = ['-c:v', codec, '-preset', 'veryfast' if rate == 60 else 'superfast',
               '-threads', '3', '-g', str(rate*2), '-crf', '18' if rate == 60 else '23']
    if rate == 60:
        options += ['-profile:v', 'high', '-level:v', '4.2']
    else:
        params = 'pools=none:frame-threads=3:log-level=error:repeat-headers=1'
        if hdr:
            params += (':hdr10=1:master-display=G(8500,39850)B(6550,2300)R(35400,14600)'
                       'WP(15635,16450)L(10000000,1):max-cll=1000,100')
        options += ['-tag:v', 'hvc1', '-x265-params', params]
    # Keep partially encoded videos out of the asset packager.
    with tempfile.TemporaryDirectory(dir=out.parent.parent) as tmp:
        segment = Path(tmp) / 'loop.mp4'
        layers = list(frame_layers(s, rate, hdr))
        tags = ('bt2020', 'smpte2084', 'bt2020nc') if hdr else ('bt709',)*3
        filters = 'setsar=1,setparams=range=limited:color_primaries=%s:color_trc=%s:colorspace=%s' % tags
        cmd = ['ffmpeg', '-hide_banner', '-loglevel', 'error', '-f', 'rawvideo',
               '-pix_fmt', 'yuv420p10le' if hdr else 'yuv420p', '-s', '%dx%d' % (1920*s, 1080*s),
               '-r', str(rate), '-i', 'pipe:0', '-vf', filters, *options, str(segment)]
        with subprocess.Popen(cmd, stdin=subprocess.PIPE) as process:
            with process.stdin as pipe:
                for frame in range(rate*8):
                    for plane, sky, tiled, ruler, numbers, k in layers:
                        offset = frame*240*s//(rate*k)
                        sky[:] = tiled[:, offset:offset+sky.shape[1]]
                        plane[82*s//k:158*s//k, 1592*s//k:1704*s//k] = numbers[frame % rate]
                        band = plane[664*s//k:718*s//k]
                        band[:] = ruler
                        pos = frame*480*s//(rate*k) % plane.shape[1]
                        band[:, pos:pos+8*s//k] = ((721 if hdr else 235) if k == 1 else (512 if hdr else 128))
                        pipe.write(plane)
            if process.wait():
                raise RuntimeError('FFmpeg failed on '+name)
        (Path(tmp)/'entries.txt').write_text('file loop.mp4\n'*3)
        subprocess.run(['ffmpeg', '-hide_banner', '-loglevel', 'error', '-f', 'concat',
                        '-i', str(Path(tmp)/'entries.txt'), '-c', 'copy', '-movflags', '+faststart',
                        '-tag:v', 'avc1' if rate == 60 else 'hvc1', str(Path(tmp)/'clip.mp4')], check=True)
        (Path(tmp)/'clip.mp4').replace(out)
        print('Wrote', out, out.stat().st_size, flush=True)


if __name__ == '__main__':
    for clip in sys.argv[1:] or CLIPS:
        generate(clip, ASSETS/(clip+'.mp4'))
