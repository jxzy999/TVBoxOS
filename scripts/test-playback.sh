#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
out=app/build/test-playback
mkdir -p "$out"
javac --release 8 -encoding UTF-8 -d "$out" \
  app/src/main/java/com/github/tvbox/osc/player/PlaybackProfile.java \
  app/src/main/java/com/github/tvbox/osc/player/PlaybackSample.java \
  app/src/main/java/com/github/tvbox/osc/player/VodRecovery.java \
  app/src/test/java/com/github/tvbox/osc/player/PlaybackProfileTest.java \
  app/src/test/java/com/github/tvbox/osc/player/PlaybackSampleTest.java \
  app/src/test/java/com/github/tvbox/osc/player/VodRecoveryTest.java
java -ea -cp "$out" com.github.tvbox.osc.player.PlaybackProfileTest
java -ea -cp "$out" com.github.tvbox.osc.player.PlaybackSampleTest
java -ea -cp "$out" com.github.tvbox.osc.player.VodRecoveryTest
