#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
if [[ -z "${GSON_JAR:-}" ]]; then
    for jar in "${GRADLE_USER_HOME:-$HOME/.gradle}"/caches/modules-2/files-2.1/com.google.code.gson/gson/2.10.1/*/gson-2.10.1.jar ../.tvbox/gson-2.10.1.jar; do
        if [[ -f "$jar" ]]; then GSON_JAR=$jar; break; fi
    done
fi
: "${GSON_JAR:?Set GSON_JAR to your local gson-2.10.1.jar}"
out=app/build/log-test
mkdir -p "$out"
pkg=com/github/tvbox/osc/diagnostics
javac --release 8 -encoding UTF-8 -d "$out" -cp "$GSON_JAR" \
    "app/src/main/java/$pkg/LogStore.java" "app/src/test/java/$pkg/LogStoreTest.java"
java -ea -Djava.io.tmpdir="$out" -cp "$out:$GSON_JAR" com.github.tvbox.osc.diagnostics.LogStoreTest
