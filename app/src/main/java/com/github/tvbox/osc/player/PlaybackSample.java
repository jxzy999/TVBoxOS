package com.github.tvbox.osc.player;

/** Only these local test assets have public, stable identifiers in the performance log. */
enum PlaybackSample {
    AVC("x3_avc", "1080p60 · H.264 · SDR", 60),
    HEVC("x3_hevc", "4K30 · HEVC · SDR", 30),
    HDR("x3_hdr", "1080p30 · HEVC · HDR10", 30),
    HDR4K("x3_hdr4k", "4K30 · HEVC · HDR10", 30);

    final String id;
    final String uri;
    final String label;
    final int fps;

    PlaybackSample(String id, String label, int fps) {
        this.id = id;
        this.uri = "asset:///" + id + ".mp4";
        this.label = label;
        this.fps = fps;
    }

    static PlaybackSample[] selection(int position) {
        PlaybackSample[] all = values();
        return position == 0 ? all : new PlaybackSample[]{all[position - 1]};
    }

    static PlaybackSample fromUri(String path) {
        for (PlaybackSample sample : values()) {
            if (sample.uri.equals(path)) return sample;
        }
        return null;
    }
}
