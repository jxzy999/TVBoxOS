package com.github.tvbox.osc.ui.dialog;

import com.github.tvbox.osc.util.HawkConfig;
import java.util.HashMap;
import java.util.Map;

public final class PlaybackBackupTest {
    private static void reject(Runnable action) {
        try {
            action.run();
            throw new AssertionError("Invalid backup accepted");
        } catch (IllegalArgumentException | IllegalStateException | ArithmeticException expected) {
            // A malformed entry must stop restore before the database is touched.
        }
    }

    public static void main(String[] args) {
        Map<String, String> current = new HashMap<>();
        current.put(HawkConfig.PLAY_PROFILE, "override");
        current.put(HawkConfig.EXO_QUEUE, "override");
        current.put(HawkConfig.PLAY_RENDER, "override");
        current.put(HawkConfig.LIVE_PLAY_TYPE, "override");
        current.put(HawkConfig.SUBTITLE_EXO_SCALE, "override");
        current.put(HawkConfig.API_HISTORY, "later history");
        String legacy = "{\"play_type\":\"saved\",\"exo_queue\":\"saved queue\",\"cipher_key\":\"placeholder\"}";
        Map<String, String> changes = PlaybackBackup.hawkChanges(legacy);
        assert "placeholder".equals(changes.remove("cipher_key"));
        for (Map.Entry<String, String> entry : changes.entrySet()) {
            if (entry.getValue() == null) current.remove(entry.getKey());
            else current.put(entry.getKey(), entry.getValue());
        }
        assert current.size() == 3;
        assert "saved".equals(current.get(HawkConfig.PLAY_TYPE));
        assert "saved queue".equals(current.get(HawkConfig.EXO_QUEUE));
        assert "later history".equals(current.get(HawkConfig.API_HISTORY));
        assert PlaybackBackup.audioTracks("{}").isEmpty();
        assert PlaybackBackup.audioTracks("{\"movie_exo_track\":2}").get("movie_exo_track") == 2;
        reject(() -> PlaybackBackup.hawkChanges("{}"));
        reject(() -> PlaybackBackup.hawkChanges("{\"play_type\":false}"));
        reject(() -> PlaybackBackup.audioTracks("{\"movie_exo_group\":1.5}"));
        reject(() -> PlaybackBackup.audioTracks("{\"movie_exo_track\":\"2\"}"));
        System.out.println("PASS legacy playback defaults, explicit options, audio tracks and invalid snapshots");
    }
}
