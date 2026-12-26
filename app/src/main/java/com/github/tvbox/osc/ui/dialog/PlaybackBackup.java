package com.github.tvbox.osc.ui.dialog;

import com.github.tvbox.osc.util.HawkConfig;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.HashMap;
import java.util.Map;

/** The legacy Hawk snapshot omits settings that had never changed from their defaults. */
final class PlaybackBackup {
    private static final String[] PLAYBACK_KEYS = {
            HawkConfig.PLAY_PROFILE, HawkConfig.EXO_QUEUE, HawkConfig.PLAY_TYPE,
            HawkConfig.PLAY_RENDER, HawkConfig.PLAY_SCALE, HawkConfig.PLAY_TIME_STEP,
            HawkConfig.IJK_CODEC, HawkConfig.IJK_CACHE_PLAY, HawkConfig.SHOW_PREVIEW,
            HawkConfig.AUTO_SWITCH_LINE, HawkConfig.M3U8_PURIFY, HawkConfig.SCREEN_DISPLAY,
            HawkConfig.LIVE_PLAY_TYPE, HawkConfig.LIVE_PLAY_SCALE, HawkConfig.LIVE_CONNECT_TIMEOUT,
            HawkConfig.LIVE_SHOW_TIME, HawkConfig.LIVE_SHOW_NET_SPEED, HawkConfig.LIVE_SHOW_RESOLUTION,
            HawkConfig.LIVE_CHANNEL_REVERSE, HawkConfig.LIVE_CROSS_GROUP,
            HawkConfig.SUBTITLE_TEXT_SIZE, HawkConfig.SUBTITLE_TIME_DELAY,
            HawkConfig.SUBTITLE_EXO_SCALE, HawkConfig.SUBTITLE_EXO_POSITION,
            HawkConfig.DANMU_OPEN, HawkConfig.DANMU_MAX_LINE, HawkConfig.DANMU_SPEED,
            HawkConfig.DANMU_ALPHA, HawkConfig.DANMU_SIZE_SCALE, HawkConfig.DANMU_RANDOM_COLOR
    };

    private PlaybackBackup() {}

    // A null entry means remove the later override so the normal, profile-dependent default applies.
    static Map<String, String> hawkChanges(String json) {
        JsonObject values = JsonParser.parseString(json).getAsJsonObject();
        Map<String, String> changes = new HashMap<>();
        for (Map.Entry<String, JsonElement> entry : values.entrySet()) {
            JsonElement value = entry.getValue();
            if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) {
                throw new IllegalArgumentException("Invalid Hawk preference");
            }
            changes.put(entry.getKey(), value.getAsString());
        }
        if (changes.isEmpty() || (changes.size() == 1 && changes.containsKey("cipher_key"))) {
            throw new IllegalArgumentException("Missing Hawk preferences");
        }
        for (String key : PLAYBACK_KEYS) {
            if (!changes.containsKey(key)) changes.put(key, null);
        }
        return changes;
    }

    static Map<String, Integer> audioTracks(String json) {
        Map<String, Integer> tracks = new HashMap<>();
        for (Map.Entry<String, JsonElement> entry : JsonParser.parseString(json).getAsJsonObject().entrySet()) {
            JsonElement value = entry.getValue();
            if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()) {
                throw new IllegalArgumentException("Invalid audio track");
            }
            tracks.put(entry.getKey(), value.getAsBigDecimal().intValueExact());
        }
        return tracks;
    }
}
