package com.github.tvbox.osc.player;

import androidx.annotation.OptIn;
import androidx.media3.common.Format;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.exoplayer.DecoderCounters;

/** Last rendered EXO session only. Never retain a player, Context, title or media URI. */
@OptIn(markerClass = UnstableApi.class)
final class RecentPlayback {
    private static volatile RecentPlayback last;
    private final String summary;
    private final long firstFrameMs;
    private final DecoderCounters counters;

    private RecentPlayback(String summary, long firstFrameMs, DecoderCounters counters) {
        this.firstFrameMs = firstFrameMs;
        this.summary = summary;
        this.counters = counters;
    }

    static void record(long elapsed, String decoder, Format format, DecoderCounters counters, int targetBytes) {
        String resolution = format != null && format.width > 0 && format.height > 0
                ? format.width + " × " + format.height : "未知分辨率";
        String budget = targetBytes > 0 ? (targetBytes >> 20) + " MiB" : "默认";
        last = new RecentPlayback("最近 EXO 播放　" + resolution + "\n解码器　" + decoder
                + "\n首帧　" + elapsed + " ms　缓冲目标　" + budget, elapsed, counters);
    }

    static void clear() {
        last = null;
    }

    static boolean hasFirstFrame() {
        return last != null;
    }

    static String sampleSummary() {
        RecentPlayback session = last;
        if (session == null) return "未记录到首帧";
        String first = "首帧 " + session.firstFrameMs + " ms";
        DecoderCounters counters = session.counters;
        if (counters == null) return first + "　无帧计数";
        counters.ensureUpdated();
        return first + "　渲染 " + counters.renderedOutputBufferCount
                + " 帧　丢弃 " + counters.droppedBufferCount + " 帧";
    }

    static String describe() {
        RecentPlayback session = last;
        if (session == null) return "本次打开应用后尚无 EXO 首帧记录";
        DecoderCounters counters = session.counters;
        if (counters == null) return session.summary;
        counters.ensureUpdated();
        return session.summary + "\n已渲染　" + counters.renderedOutputBufferCount
                + " 帧　丢弃　" + counters.droppedBufferCount + " 帧";
    }
}
