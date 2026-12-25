package com.github.tvbox.osc.player;

import java.util.Locale;
import java.util.regex.Pattern;

/** Buffer times are targets in ms, not guarantees of wall-clock startup time. */
public final class PlaybackProfile {
    public static final int AUTO = 0, X3 = 1, ORIGINAL = 2;
    public static final int QUEUE_AUTO = 0, SYNC = 1, ASYNC = 2;
    private static final Pattern X3_TOKEN = Pattern.compile("(^|[^a-z0-9]|jmgo)x3($|[^a-z0-9])");

    final int minMs, maxMs, startMs, resumeMs, targetBytes;
    final int queue;
    final boolean original;

    public static boolean matchesX3(String brand, String manufacturer, String model, String device, String product) {
        String names = (model + " " + device + " " + product).toLowerCase(Locale.ROOT);
        String vendor = (brand + " " + manufacturer + " " + names).toLowerCase(Locale.ROOT);
        return (vendor.contains("jmgo") || vendor.contains("坚果"))
                && X3_TOKEN.matcher(names).find();
    }

    public static boolean useX3(int mode, boolean matched) {
        return mode == X3 || (mode != ORIGINAL && matched);
    }

    PlaybackProfile(boolean live, int mode, boolean matched, long heapBytes,
                    long availableBytes, boolean lowMemory, int sdk, int queuePref) {
        boolean x3 = useX3(mode, matched);
        original = mode == ORIGINAL;
        minMs = live ? 8_000 : 15_000;
        maxMs = live ? 15_000 : 30_000;
        startMs = live ? 800 : 1_200;
        resumeMs = live ? 2_000 : 3_000;
        // Let the byte threshold win on high-bitrate streams on memory-limited projectors.
        long budget = Math.min(heapBytes / 4, (live ? 32L : 48L) << 20);
        if (availableBytes > 0) budget = Math.min(budget, availableBytes / 10);
        if (lowMemory) budget = Math.min(budget, 12L << 20);
        targetBytes = x3 ? (int) Math.max(4L << 20, budget) : -1;
        if (sdk < 23 || queuePref == SYNC) queue = SYNC;
        else if (queuePref == ASYNC) queue = ASYNC;
        else queue = x3 || original ? SYNC : QUEUE_AUTO;
    }
}
