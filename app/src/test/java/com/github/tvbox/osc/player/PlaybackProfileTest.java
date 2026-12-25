package com.github.tvbox.osc.player;

import static com.github.tvbox.osc.player.PlaybackProfile.*;

public class PlaybackProfileTest {
    public static void main(String[] args) {
        assert matchesX3("JMGO", "MStar", "X3", "unknown", "tv");
        assert matchesX3("unknown", "坚果", "TV", "jmgoX3", "tv");
        assert !matchesX3("unknown", "MStar", "X3", "", "");
        assert !matchesX3("JMGO", "", "X3S", "X30", "");
        assert useX3(X3, false) && !useX3(ORIGINAL, true);
        PlaybackProfile live = new PlaybackProfile(true, AUTO, true, 256L << 20, 0, false, 22, ASYNC);
        assert live.queue == SYNC && live.startMs == 800 && live.targetBytes == 32 << 20;
        PlaybackProfile vod = new PlaybackProfile(false, X3, false, 96L << 20, 0, false, 23, QUEUE_AUTO);
        assert vod.queue == SYNC && vod.startMs == 1200 && vod.targetBytes == 24 << 20;
        assert new PlaybackProfile(false, X3, false, 512L << 20, 0, false, 23, ASYNC).queue == ASYNC;
        assert new PlaybackProfile(false, AUTO, false, 512L << 20, 0, false, 31, QUEUE_AUTO).queue == QUEUE_AUTO;
        assert new PlaybackProfile(false, ORIGINAL, true, 512L << 20, 0, false, 31, QUEUE_AUTO).original;
        long free = 367L << 20;
        assert new PlaybackProfile(false, X3, false, 256L << 20, free, false, 22, SYNC).targetBytes == free / 10;
        assert new PlaybackProfile(false, X3, false, 256L << 20, free, true, 22, SYNC).targetBytes == 12 << 20;
        for (PlaybackProfile p : new PlaybackProfile[]{live, vod}) {
            assert 0 < p.startMs && p.startMs < p.resumeMs && p.resumeMs < p.minMs && p.minMs <= p.maxMs;
        }
        System.out.println("PASS projector detection, heap budget, EXO modes and API fallback");
    }
}
