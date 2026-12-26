#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
pkg=com/github/tvbox/osc/server
src=app/src/main/java/$pkg
tests=app/src/test/java/$pkg
out=app/build/lan-test
mkdir -p "$out"
javac --release 8 -encoding UTF-8 -d "$out" "$src"/{FileRange,TransferStore}.java "$tests/LanTest.java"
java -ea -Djava.io.tmpdir="$out" -cp "$out" com.github.tvbox.osc.server.LanTest

# Optional wire-level checks use the same NanoHTTPD 2.3.1 jar as the app, without downloading it.
if [[ -z "${NANOHTTPD_JAR:-}" ]]; then
    for jar in "${GRADLE_USER_HOME:-$HOME/.gradle}"/caches/modules-2/files-2.1/org.nanohttpd/nanohttpd/2.3.1/*/nanohttpd-2.3.1.jar; do
        if [[ -f "$jar" ]]; then NANOHTTPD_JAR=$jar; break; fi
    done
fi
if [[ -n "${NANOHTTPD_JAR:-}" ]]; then
    javac --release 8 -encoding UTF-8 -cp "$out:$NANOHTTPD_JAR" -d "$out" \
        "$src/FileDownload.java" "$tests/FileDownloadTest.java" \
        "$src/LogDownload.java" "$tests/LogDownloadTest.java"
    java -ea -Djava.io.tmpdir="$out" -cp "$out:$NANOHTTPD_JAR" com.github.tvbox.osc.server.FileDownloadTest
    java -ea -Djava.io.tmpdir="$out" -cp "$out:$NANOHTTPD_JAR" com.github.tvbox.osc.server.LogDownloadTest
else
    echo "Set NANOHTTPD_JAR to also run local HTTP checks."
fi
