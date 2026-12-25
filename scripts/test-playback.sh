#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
out=app/build/test-playback
mkdir -p "$out"
javac --release 8 -encoding UTF-8 -d "$out" \
  app/src/main/java/com/github/tvbox/osc/player/PlaybackProfile.java \
  app/src/test/java/com/github/tvbox/osc/player/PlaybackProfileTest.java
java -ea -cp "$out" com.github.tvbox.osc.player.PlaybackProfileTest
