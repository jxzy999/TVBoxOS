#!/usr/bin/env bash
# Test the signed Python32 artifact, including its merged manifests and DEX files.
set -euo pipefail
apk=${1:?Usage: bash scripts/test-x3-apk.sh path/to/signed-python32.apk}
sdk=${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}
if [[ -d "$sdk/build-tools/35.0.0" ]]; then
    export PATH="$sdk/build-tools/35.0.0:$PATH"
fi
apksigner verify --min-sdk-version 23 --verbose "$apk"
zipalign -c 4 "$apk"
python3 - "$apk" <<'PY'
import json
import re
import subprocess
import sys
from zipfile import ZipFile

apk = sys.argv[1]
package = 'com.github.tvbox.osc.jun.x3'
def check(ok, message):
    if not ok:
        sys.exit('FAIL ' + message)

def dump(kind, *args):
    return subprocess.check_output(['aapt', 'dump', kind, apk, *args], text=True)

info = dump('badging')
for item in [f"package: name='{package}'", "application-label:'TVBox X3'",
             "sdkVersion:'23'", "native-code: 'armeabi-v7a'"]:
    check(item in info, item)
manifest = dump('xmltree', 'AndroidManifest.xml')
authorities = re.findall(r'android:authorities[^=]+="([^"]+)"', manifest)
check(package + '.fileprovider' in authorities, 'FileProvider')
check(all(a.startswith(package + '.') for a in authorities), 'provider namespace')
check('android:sharedUserId' not in manifest, 'sharedUserId')
print('PASS X3 package, label, API 23 and private provider names')

with ZipFile(apk) as z:
    for name in ['assets/x3_avc.mp4', 'assets/x3_hevc.mp4', 'assets/x3_hdr.mp4', 'assets/x3_hdr4k.mp4',
                 'lib/armeabi-v7a/libffmpegJNI.so',
                 'lib/armeabi-v7a/libpython3.8.so', 'assets/chaquopy/app.imy',
                 'assets/chaquopy/requirements-common.imy']:
        check(name in z.namelist() and z.getinfo(name).file_size > 0, name)
    config = json.loads(z.read('assets/chaquopy/build.json'))
    check(config['python_version'] == '3.8', 'Python version')
    for name in config['assets']:
        check('assets/chaquopy/' + name in z.namelist(), name)
    required = {b'Landroidx/media3/exoplayer/ExoPlayer;', b'Landroidx/media3/exoplayer/hls/HlsMediaSource;',
                b'Landroidx/media3/decoder/ffmpeg/FfmpegAudioRenderer;'}
    for name in z.namelist():
        if re.fullmatch(r'classes[0-9]*\.dex', name):
            dex = z.read(name)
            check(b'Lcom/google/android/exoplayer2/' not in dex, 'legacy ExoPlayer in ' + name)
            required = {part for part in required if part not in dex}
    check(not required, 'missing Media3 classes ' + str(required))
print('PASS Media3, FFmpeg, Python32 and X3 samples')
PY
