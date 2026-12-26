package com.github.tvbox.osc.player;

public final class PlaybackSampleTest {
    public static void main(String[] args) {
        String[] ids = {"x3_avc", "x3_hevc", "x3_hdr", "x3_hdr4k"};
        PlaybackSample[] samples = PlaybackSample.values();
        assert samples.length == ids.length;
        assert java.util.Arrays.equals(PlaybackSample.selection(0), samples);
        for (int i = 0; i < samples.length; i++) {
            PlaybackSample sample = samples[i];
            assert sample.id.equals(ids[i]);
            PlaybackSample[] selected = PlaybackSample.selection(i + 1);
            assert selected.length == 1 && selected[0] == sample;
            String uri = "asset:///" + ids[i] + ".mp4";
            assert PlaybackSample.fromUri(uri) == sample;
            assert sample.fps == (i == 0 ? 60 : 30);
            assert PlaybackSample.fromUri(uri + "?token=private") == null;
            assert PlaybackSample.fromUri("https://example.org/" + ids[i] + ".mp4") == null;
        }
        assert PlaybackSample.fromUri("asset:///private.mp4") == null;
        assert PlaybackSample.fromUri(null) == null;
        System.out.println("PASS stable sample IDs and exact local asset matching");
    }
}
