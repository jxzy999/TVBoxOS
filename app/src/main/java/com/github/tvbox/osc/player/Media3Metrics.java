package com.github.tvbox.osc.player;

import android.os.Handler;
import android.os.SystemClock;

import androidx.annotation.OptIn;
import androidx.media3.common.ColorInfo;
import androidx.media3.common.Format;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.datasource.HttpDataSource;
import androidx.media3.exoplayer.DecoderCounters;
import androidx.media3.exoplayer.DecoderReuseEvaluation;
import androidx.media3.exoplayer.analytics.AnalyticsListener;
import androidx.media3.exoplayer.source.LoadEventInfo;
import androidx.media3.exoplayer.source.MediaLoadData;

import com.github.tvbox.osc.diagnostics.PerformanceLog;

import java.io.IOException;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;

/** One source per listener. All counter reads run on the player's application looper. */
@OptIn(markerClass = UnstableApi.class)
final class Media3Metrics implements AnalyticsListener, Runnable {
    private static final AtomicInteger NEXT = new AtomicInteger();
    private static final Pattern CODEC = Pattern.compile("[a-zA-Z0-9 .,_+-]{1,96}");
    private static final Pattern MIME = Pattern.compile("(video|audio)/[a-zA-Z0-9.+_-]{1,48}");
    private final int id = NEXT.incrementAndGet();
    private final androidx.media3.exoplayer.ExoPlayer player;
    private final Handler handler;
    private boolean closed, started, seeking;
    private String decoder = "unknown", kind = "unknown";
    private long bufferingSince = -1;
    private String bufferingKind;
    private long bytes, loadMs;
    private int loads;
    private DecoderCounters counters;
    private int epoch, lastRendered, lastDropped, lastQueued;
    private long lastMs = -1, lastPosition;

    Media3Metrics(androidx.media3.exoplayer.ExoPlayer player, boolean live, PlaybackProfile profile,
                  PlaybackSample sample) {
        this.player = player;
        handler = new Handler(player.getApplicationLooper());
        player.addAnalyticsListener(this);
        PerformanceLog.event("playback_start", "player", id, "engine", "exo", "live", live,
                "queue", profile.queue, "targetBytes", profile.targetBytes, "original", profile.original,
                "sampleId", sample == null ? null : sample.id);
        handler.postDelayed(this, 5000);
    }

    @Override public void run() {
        if (closed) return;
        sample("periodic");
        handler.postDelayed(this, 5000);
    }

    void close() {
        if (closed) return;
        handler.removeCallbacks(this);
        player.removeAnalyticsListener(this);
        endBuffering("release");
        sample("release");
        PerformanceLog.event("playback_end", "player", id, "positionMs", player.getCurrentPosition());
        closed = true;
    }

    // playback_end must stay the final row with "player" for existing log verifiers.
    // The collector may deliver release callbacks after ExoPlayer.release() returns.
    void releaseStarted(boolean surfaceReady) {
        player.addAnalyticsListener(new AnalyticsListener() {
            @Override public void onVideoDecoderReleased(EventTime time, String name) {
                PerformanceLog.event("decoder_release", "releasedPlayer", id, "track", "video",
                        "decoder", token(name));
            }

            @Override public void onPlayerError(EventTime time, PlaybackException error) {
                PerformanceLog.event("release_error", "releasedPlayer", id, "code", error.errorCode);
            }

            @Override public void onPlayerReleased(EventTime time) {
                PerformanceLog.event("player_released", "releasedPlayer", id);
            }
        });
        PerformanceLog.event("release_start", "releasedPlayer", id, "surfaceReady", surfaceReady);
    }

    void releaseFinished(boolean returned, long durationMs) {
        PerformanceLog.event("release_end", "releasedPlayer", id, "returned", returned,
                "durationMs", durationMs);
    }

    private static String state(int state) {
        switch (state) {
            case Player.STATE_BUFFERING: return "buffering";
            case Player.STATE_READY: return "ready";
            case Player.STATE_ENDED: return "ended";
            default: return "idle";
        }
    }

    @Override public void onEvents(Player source, Events events) {
        if (closed || !events.containsAny(EVENT_PLAYBACK_STATE_CHANGED, EVENT_PLAY_WHEN_READY_CHANGED,
                EVENT_IS_PLAYING_CHANGED, EVENT_PLAYBACK_SUPPRESSION_REASON_CHANGED,
                EVENT_POSITION_DISCONTINUITY, EVENT_PLAYBACK_PARAMETERS_CHANGED, EVENT_VIDEO_INPUT_FORMAT_CHANGED)) return;
        int state = source.getPlaybackState();
        boolean waiting = state == Player.STATE_BUFFERING && source.getPlayWhenReady()
                && source.getPlaybackSuppressionReason() == Player.PLAYBACK_SUPPRESSION_REASON_NONE;
        if (waiting && bufferingSince < 0) {
            bufferingSince = SystemClock.elapsedRealtime();
            bufferingKind = seeking ? "seek" : started ? "rebuffer" : "startup";
        } else if (!waiting) {
            endBuffering(state(state));
        }
        if (source.isPlaying()) started = true;
        seeking = false;
        lastMs = -1; // Never average across seeks, format/speed changes, buffering or pauses.
        sample("transition");
    }

    private void endBuffering(String reason) {
        if (bufferingSince < 0) return;
        PerformanceLog.event("buffering_end", "player", id, "kind", bufferingKind,
                "durationMs", SystemClock.elapsedRealtime() - bufferingSince, "reason", reason);
        bufferingSince = -1;
    }

    @Override public void onPositionDiscontinuity(EventTime time, Player.PositionInfo from,
                                                    Player.PositionInfo to, int reason) {
        if (closed || reason != Player.DISCONTINUITY_REASON_SEEK) return;
        endBuffering("seek");
        seeking = true;
        PerformanceLog.event("seek", "player", id, "fromMs", from.positionMs, "toMs", to.positionMs);
    }

    @Override public void onVideoEnabled(EventTime time, DecoderCounters value) {
        if (closed || value == counters) return;
        counters = value;
        epoch++;
        lastMs = -1;
    }

    @Override public void onVideoDisabled(EventTime time, DecoderCounters value) {
        if (closed || value != counters) return;
        sample("disabled");
        counters = null;
        lastMs = -1;
    }

    private void sample(String reason) {
        if (!PerformanceLog.enabled()) {
            lastMs = -1;
            return;
        }
        long now = SystemClock.elapsedRealtime();
        boolean playing = player.isPlaying();
        long position = player.getCurrentPosition();
        Format v = player.getVideoFormat();
        DecoderCounters c = counters;
        if (c != null) c.ensureUpdated();
        int rendered = c == null ? -1 : c.renderedOutputBufferCount;
        int dropped = c == null ? -1 : c.droppedBufferCount;
        int queued = c == null ? -1 : c.queuedInputBufferCount;
        boolean active = playing && c != null && v != null;
        if (lastMs >= 0 && (rendered < lastRendered || dropped < lastDropped || queued < lastQueued)) {
            epoch++;
            lastMs = -1;
        }
        long window = active && lastMs >= 0 && now - lastMs >= 500 ? now - lastMs : 0;
        long advanced = window > 0 ? position - lastPosition : 0;
        int frames = window > 0 ? rendered - lastRendered : 0;
        // A moving clock without rendered frames is a warning, not evidence of a black image.
        long noRenderMs = window >= 2000 && advanced > 0 && frames == 0 ? window : 0;
        PerformanceLog.event("video_sample", "player", id, "reason", reason,
                "state", state(player.getPlaybackState()), "playing", playing, "positionMs", position,
                "bufferMs", player.getTotalBufferedDuration(), "speed", player.getPlaybackParameters().speed,
                "decoder", decoder, "decoderKind", kind, "width", v == null ? -1 : v.width,
                "height", v == null ? -1 : v.height, "sourceFps", fps(v),
                "epoch", epoch, "rendered", rendered, "dropped", dropped, "queued", queued,
                "skipped", c == null ? -1 : c.skippedOutputBufferCount,
                "maxConsecutiveDrops", c == null ? -1 : c.maxConsecutiveDroppedBufferCount,
                "keyframeDrops", c == null ? -1 : c.droppedToKeyframeCount,
                "sampleMs", window, "advancedMs", advanced, "renderedDelta", frames,
                "droppedDelta", window > 0 ? dropped - lastDropped : 0,
                "queuedDelta", window > 0 ? queued - lastQueued : 0,
                "renderFps", window > 0 ? Math.round(frames * 100000.0 / window) / 100.0 : -1,
                "noRenderMs", noRenderMs, "loads", loads, "loadBytes", bytes, "loadMs", loadMs);
        lastMs = active ? now : -1;
        lastPosition = position;
        lastRendered = rendered;
        lastDropped = dropped;
        lastQueued = queued;
    }

    private static float fps(Format f) {
        return f != null && f.frameRate > 0 && f.frameRate < 1000 ? f.frameRate : -1;
    }

    private static String token(String value) {
        return value != null && CODEC.matcher(value).matches() ? value : "unknown";
    }

    @Override public void onVideoInputFormatChanged(EventTime time, Format v, DecoderReuseEvaluation reuse) {
        if (closed) return;
        ColorInfo color = v.colorInfo;
        PerformanceLog.event("video_format", "player", id,
                "mime", v.sampleMimeType != null && MIME.matcher(v.sampleMimeType).matches() ? v.sampleMimeType : "unknown",
                "codecs", token(v.codecs), "width", v.width, "height", v.height, "sourceFps", fps(v),
                "bitrate", v.bitrate, "colorSpace", color == null ? -1 : color.colorSpace,
                "colorRange", color == null ? -1 : color.colorRange,
                "colorTransfer", color == null ? -1 : color.colorTransfer,
                "bitDepth", color == null ? -1 : color.lumaBitdepth);
    }

    // API 23 lacks MediaCodecInfo.isHardwareAccelerated(). Never classify an unfamiliar codec as hardware.
    private static String decoderKind(String decoder) {
        String name = decoder.toLowerCase(Locale.ROOT);
        if (name.startsWith("omx.google.") || name.startsWith("c2.android.") || name.startsWith("c2.google.")
                || name.contains(".sw.") || name.startsWith("ffmpeg") || name.startsWith("libdav1d")
                || name.startsWith("libvpx")) return "software";
        if (name.startsWith("omx.mstar.") || name.startsWith("omx.ms.") || name.startsWith("omx.mtk.")
                || name.startsWith("omx.amlogic.") || name.startsWith("omx.qcom.")
                || name.startsWith("omx.exynos.")) return "hardware_estimate";
        return "unknown";
    }

    @Override public void onVideoDecoderInitialized(EventTime time, String name, long at, long ms) {
        if (closed) return;
        decoder = token(name);
        kind = decoderKind(decoder);
        PerformanceLog.event("decoder_init", "player", id, "track", "video", "decoder", decoder,
                "decoderKind", kind, "initMs", ms);
    }

    @Override public void onVideoDecoderReleased(EventTime time, String name) {
        if (!closed) PerformanceLog.event("decoder_release", "player", id, "track", "video",
                "decoder", token(name));
    }

    void surfaceChanged(boolean attached, boolean valid) {
        PerformanceLog.event("surface_set", "player", id, "attached", attached, "valid", valid);
    }

    @Override public void onAudioDecoderInitialized(EventTime time, String name, long at, long ms) {
        if (!closed) PerformanceLog.event("decoder_init", "player", id, "track", "audio",
                "decoder", token(name), "initMs", ms);
    }

    void firstFrame(long elapsed) {
        PerformanceLog.event("first_frame", "player", id, "firstFrameMs", elapsed, "decoder", decoder);
    }

    @Override public void onSurfaceSizeChanged(EventTime time, int width, int height) {
        if (!closed) PerformanceLog.event("surface", "player", id, "width", width, "height", height);
    }

    @Override public void onLoadCompleted(EventTime time, LoadEventInfo info, MediaLoadData data) {
        loads++;
        bytes += info.bytesLoaded;
        loadMs += info.loadDurationMs;
    }

    private static int httpStatus(Throwable error) {
        for (int i = 0; error != null && i < 8; i++, error = error.getCause()) {
            if (error instanceof HttpDataSource.InvalidResponseCodeException)
                return ((HttpDataSource.InvalidResponseCodeException) error).responseCode;
        }
        return -1;
    }

    @Override public void onLoadError(EventTime time, LoadEventInfo info, MediaLoadData data,
                                      IOException error, boolean canceled) {
        if (!closed) PerformanceLog.event("load_error", "player", id, "httpStatus", httpStatus(error),
                "error", error.getClass().getSimpleName(), "canceled", canceled, "durationMs", info.loadDurationMs,
                "dataType", data.dataType, "positionMs", time.currentPlaybackPositionMs);
    }

    void playerError(PlaybackException error) {
        Throwable cause = error.getCause();
        PerformanceLog.event("player_error", "player", id, "code", error.errorCode,
                "error", error.getErrorCodeName(), "httpStatus", httpStatus(error),
                "cause", cause == null ? "unknown" : cause.getClass().getSimpleName(),
                "positionMs", player.getCurrentPosition());
    }

    @Override public void onVideoCodecError(EventTime time, Exception error) {
        if (!closed) PerformanceLog.event("codec_error", "player", id, "track", "video",
                "decoder", decoder, "error", error.getClass().getSimpleName());
    }

    @Override public void onAudioCodecError(EventTime time, Exception error) {
        if (!closed) PerformanceLog.event("codec_error", "player", id, "track", "audio",
                "error", error.getClass().getSimpleName());
    }

    @Override public void onAudioUnderrun(EventTime time, int size, long sizeMs, long sinceFeedMs) {
        if (!closed) PerformanceLog.event("audio_underrun", "player", id,
                "bufferBytes", size, "bufferMs", sizeMs, "sinceFeedMs", sinceFeedMs);
    }
}
