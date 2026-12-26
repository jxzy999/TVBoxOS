package com.github.tvbox.osc.player;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Pair;
import android.view.Surface;

import androidx.annotation.OptIn;
import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.Timeline;
import androidx.media3.common.TrackSelectionOverride;
import androidx.media3.common.Tracks;
import androidx.media3.common.text.Cue;
import androidx.media3.common.text.CueGroup;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.exoplayer.DecoderCounters;
import androidx.media3.exoplayer.DefaultLoadControl;
import androidx.media3.exoplayer.DefaultRenderersFactory;
import androidx.media3.exoplayer.ExoPlaybackException;
import androidx.media3.exoplayer.ForwardingRenderer;
import androidx.media3.exoplayer.Renderer;
import androidx.media3.exoplayer.RendererConfiguration;
import androidx.media3.exoplayer.RenderersFactory;
import androidx.media3.exoplayer.analytics.AnalyticsListener;
import androidx.media3.exoplayer.source.MediaSource;
import androidx.media3.exoplayer.source.SampleStream;
import androidx.media3.exoplayer.text.TextOutput;
import androidx.media3.exoplayer.text.TextRenderer;

import com.github.tvbox.osc.util.AudioTrackMemory;
import com.github.tvbox.osc.util.LOG;
import com.github.tvbox.osc.util.SubtitleHelper;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import xyz.doikki.videoplayer.exo.ExoMediaPlayer;

@OptIn(markerClass = UnstableApi.class)
public class ExoPlayer extends ExoMediaPlayer {

    private static final long BUFFERING_TIMEOUT_MS = 15_000;
    private static final long RECOVERY_SUCCESS_PROGRESS_MS = 5_000;
    private static AudioTrackMemory memory;
    private volatile long internalSubtitleDelayUs;
    private OnCuesListener onCuesListener;
    private boolean defaultSubtitleTrackSelected;
    private boolean defaultSubtitleTrackSelectionClosed;
    private Handler bufferingHandler;
    private boolean vodPlaybackReady;
    private boolean bufferingRecoveryAttempted;
    private long bufferingRecoveryReadyPosition = C.TIME_UNSET;
    private long bufferingPosition;
    private long bufferingBufferedPosition;
    private final Runnable bufferingTimeout = new Runnable() {
        @Override
        public void run() {
            if (!shouldCheckBuffering()) return;
            long position = mInternalPlayer.getCurrentPosition();
            long bufferedPosition = mInternalPlayer.getBufferedPosition();
            if (position != bufferingPosition || bufferedPosition > bufferingBufferedPosition) {
                scheduleBufferingCheck();
                return;
            }
            LOG.i("echo-exo-buffering-stalled position=" + position
                    + ", buffered=" + bufferedPosition + ", loading=" + mInternalPlayer.isLoading()
                    + ", speed=" + mInternalPlayer.getPlaybackParameters().speed
                    + ", totalBuffered=" + mInternalPlayer.getTotalBufferedDuration()
                    + ", recoveryAttempted=" + bufferingRecoveryAttempted
                    + ", recoveryReadyPosition=" + bufferingRecoveryReadyPosition);
            logBufferingDecoders("stalled");
            if (bufferingRecoveryAttempted) {
                mInternalPlayer.stop();
                onPlayerError(new PlaybackException("echo-exo-buffering-stalled-after-recovery", null,
                        PlaybackException.ERROR_CODE_TIMEOUT));
                return;
            }
            bufferingRecoveryAttempted = true;
            // 同一次持续卡死只重载一次；确认恢复播放后，后续独立卡顿可以再次恢复。
            mInternalPlayer.setMediaSource(mMediaSource, position);
            mInternalPlayer.prepare();
            mInternalPlayer.setPlayWhenReady(true);
            // BUFFERING 到 BUFFERING 不一定产生新的状态回调。
            scheduleBufferingCheck();
        }
    };

    private long dataSourceStartMs = C.TIME_UNSET;
    private String decoderName = "未知";
    private final int targetBytes;
    private final boolean live;
    private final PlaybackProfile profile;
    private Media3Metrics metrics;
    private boolean localCheck, surfaceReady, pendingCheck;

    public ExoPlayer(Context context, boolean live) {
        super(context);
        this.live = live;
        profile = ProjectorSettings.profile(context, live);
        targetBytes = profile.targetBytes;
        DefaultLoadControl.Builder load = new DefaultLoadControl.Builder();
        if (!profile.original) {
            load.setBufferDurationsMs(profile.minMs, profile.maxMs, profile.startMs, profile.resumeMs);
            if (profile.targetBytes > 0) load.setTargetBufferBytes(profile.targetBytes);
        }
        setLoadControl(load.build());
        setRenderersFactory(buildRenderersFactory(context, profile.queue));
        LOG.i("echo-exo-profile live=" + live + ", original=" + profile.original
                + ", targetBytes=" + profile.targetBytes + ", queue=" + profile.queue);
        memory = AudioTrackMemory.getInstance(context);
    }

    @Override
    public void initPlayer() {
        super.initPlayer();
        bufferingHandler = new Handler(mInternalPlayer.getApplicationLooper());
        mInternalPlayer.addAnalyticsListener(new AnalyticsListener() {
            @Override
            public void onVideoDecoderInitialized(EventTime eventTime, String name, long initializedMs, long durationMs) {
                decoderName = name;
            }
        });
        mInternalPlayer.addListener(new Player.Listener() {
            @Override
            public void onRenderedFirstFrame() {
                if (dataSourceStartMs == C.TIME_UNSET) return;
                long elapsed = SystemClock.elapsedRealtime() - dataSourceStartMs;
                if (metrics != null) metrics.firstFrame(elapsed);
                RecentPlayback.record(elapsed, decoderName, mInternalPlayer.getVideoFormat(),
                        mInternalPlayer.getVideoDecoderCounters(), targetBytes);
                LOG.i("echo-exo-first-frame ms=" + elapsed);
                dataSourceStartMs = C.TIME_UNSET;
            }

            @Override
            public void onTracksChanged(Tracks tracks) {
                loadDefaultSubtitleTrackBeforeReady();
            }

            @Override
            public void onPlaybackStateChanged(int playbackState) {
                if (playbackState == Player.STATE_READY) {
                    defaultSubtitleTrackSelectionClosed = true;
                    vodPlaybackReady = !mInternalPlayer.isCurrentMediaItemLive()
                            && mInternalPlayer.isCurrentMediaItemSeekable() && mInternalPlayer.getDuration() > 0;
                    if (bufferingRecoveryAttempted && bufferingRecoveryReadyPosition == C.TIME_UNSET) {
                        bufferingRecoveryReadyPosition = mInternalPlayer.getCurrentPosition();
                    }
                } else if (playbackState == Player.STATE_BUFFERING && shouldCheckBuffering()) {
                    logBufferingDecoders("start");
                }
                scheduleBufferingCheck();
            }

            @Override
            public void onPlayWhenReadyChanged(boolean playWhenReady, int reason) {
                scheduleBufferingCheck();
            }

            @Override
            public void onPlaybackSuppressionReasonChanged(int playbackSuppressionReason) {
                scheduleBufferingCheck();
            }

            @Override
            public void onCues(CueGroup cueGroup) {
                OnCuesListener listener = onCuesListener;
                if (listener != null) {
                    listener.onCues(cueGroup.cues);
                }
            }
        });
        LOG.i("echo-exo-cues-listener-ready");
    }

    @Override
    public void setDataSource(String path, Map<String, String> headers) {
        closeMetrics();
        PlaybackSample sample = PlaybackSample.fromUri(path);
        localCheck = sample != null;
        if (mInternalPlayer != null) {
            metrics = new Media3Metrics(mInternalPlayer, live, profile, sample);
        }
        resetBufferingRecovery();
        defaultSubtitleTrackSelected = false;
        defaultSubtitleTrackSelectionClosed = false;
        setInternalSubtitleDelay(SubtitleHelper.getTimeDelay());
        decoderName = "未知";
        dataSourceStartMs = SystemClock.elapsedRealtime();
        super.setDataSource(path, headers);
    }

    // A small APK asset may finish preparation before the newly added SurfaceView
    // is attached. Some API 23 drivers cannot create Media3's fallback EGL surface.
    // Only defer built-in tests. VOD, audio-only and live keep their usual startup.
    @Override
    public void prepareAsync() {
        pendingCheck = localCheck && !surfaceReady;
        if (!pendingCheck) super.prepareAsync();
    }

    @Override
    public void setSurface(Surface surface) {
        super.setSurface(surface);
        surfaceReady = surface != null && surface.isValid();
        if (metrics != null) metrics.surfaceChanged(surface != null, surfaceReady);
        if (pendingCheck && surfaceReady) {
            pendingCheck = false;
            super.prepareAsync();
        }
    }

    @Override
    public void onPlayerError(PlaybackException error) {
        if (metrics != null) metrics.playerError(error);
        super.onPlayerError(error);
    }

    private void closeMetrics() {
        localCheck = pendingCheck = false;
        if (metrics != null) metrics.close();
        metrics = null;
    }

    private boolean shouldCheckBuffering() {
        return mInternalPlayer != null && mMediaSource != null && vodPlaybackReady
                && mInternalPlayer.getPlaybackState() == Player.STATE_BUFFERING
                && mInternalPlayer.getPlayWhenReady()
                && mInternalPlayer.getPlaybackSuppressionReason() == Player.PLAYBACK_SUPPRESSION_REASON_NONE
                && !mInternalPlayer.isCurrentMediaItemLive();
    }

    private void scheduleBufferingCheck() {
        if (bufferingHandler == null) return;
        bufferingHandler.removeCallbacks(bufferingTimeout);
        if (!shouldCheckBuffering()) return;
        bufferingPosition = mInternalPlayer.getCurrentPosition();
        // READY 可能只短暂出现，必须在 READY 之后实际推进进度，才重置恢复次数。
        if (bufferingRecoveryAttempted && bufferingRecoveryReadyPosition != C.TIME_UNSET
                && bufferingPosition - bufferingRecoveryReadyPosition >= RECOVERY_SUCCESS_PROGRESS_MS) {
            LOG.i("echo-exo-buffering-recovery-succeeded readyPosition=" + bufferingRecoveryReadyPosition
                    + ", position=" + bufferingPosition);
            bufferingRecoveryAttempted = false;
            bufferingRecoveryReadyPosition = C.TIME_UNSET;
        }
        bufferingBufferedPosition = mInternalPlayer.getBufferedPosition();
        bufferingHandler.postDelayed(bufferingTimeout, BUFFERING_TIMEOUT_MS);
    }

    private void resetBufferingRecovery() {
        dataSourceStartMs = C.TIME_UNSET;
        if (bufferingHandler != null) bufferingHandler.removeCallbacks(bufferingTimeout);
        vodPlaybackReady = false;
        bufferingRecoveryAttempted = false;
        bufferingRecoveryReadyPosition = C.TIME_UNSET;
    }

    private void logBufferingDecoders(String stage) {
        logBufferingDecoder(stage, "audio", mInternalPlayer.getAudioFormat(), mInternalPlayer.getAudioDecoderCounters());
        logBufferingDecoder(stage, "video", mInternalPlayer.getVideoFormat(), mInternalPlayer.getVideoDecoderCounters());
    }

    private void logBufferingDecoder(String stage, String type, Format format, DecoderCounters counters) {
        String counts = "none";
        if (counters != null) {
            counters.ensureUpdated();
            counts = "queued=" + counters.queuedInputBufferCount + ", rendered=" + counters.renderedOutputBufferCount
                    + ", skipped=" + counters.skippedOutputBufferCount + ", dropped=" + counters.droppedBufferCount;
        }
        LOG.i("echo-exo-buffering-decoder stage=" + stage + ", type=" + type
                + ", format=" + format + ", counters=" + counts);
    }

    @Override
    public void seekTo(long time) {
        bufferingRecoveryAttempted = false;
        bufferingRecoveryReadyPosition = C.TIME_UNSET;
        super.seekTo(time);
        scheduleBufferingCheck();
    }

    @Override
    public void reset() {
        closeMetrics();
        resetBufferingRecovery();
        super.reset();
    }

    @Override
    public void release() {
        Media3Metrics releasing = metrics;
        closeMetrics();
        resetBufferingRecovery();
        if (mInternalPlayer != null) {
            logBufferingDecoder("release", "video", mInternalPlayer.getVideoFormat(),
                    mInternalPlayer.getVideoDecoderCounters());
        }
        onCuesListener = null;
        if (releasing != null) releasing.releaseStarted(surfaceReady);
        long start = SystemClock.elapsedRealtime();
        boolean returned = false;
        try {
            super.release();
            returned = true;
        } finally {
            bufferingHandler = null;
            if (releasing != null) releasing.releaseFinished(returned, SystemClock.elapsedRealtime() - start);
        }
    }

    private RenderersFactory buildRenderersFactory(Context context, int queue) {
        DefaultRenderersFactory factory = new SubtitleOffsetRenderersFactory(context)
                .setEnableDecoderFallback(true)
                .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON);
        if (queue == PlaybackProfile.SYNC) {
            factory.forceDisableMediaCodecAsynchronousQueueing();
        } else if (queue == PlaybackProfile.ASYNC) {
            factory.forceEnableMediaCodecAsynchronousQueueing();
        }
        return factory;
    }

    public boolean isAudioOnly() {
        if (mInternalPlayer == null) return false;
        Tracks tracks = mInternalPlayer.getCurrentTracks();
        // 不支持的视频轨会从菜单隐藏，但不能因此让电影进入后台音乐播放模式。
        return tracks.containsType(C.TRACK_TYPE_AUDIO) && !tracks.containsType(C.TRACK_TYPE_VIDEO);
    }

    public TrackInfo getTrackInfo() {
        TrackInfo data = new TrackInfo();
        if (mInternalPlayer == null) return data;
        Tracks tracks = mInternalPlayer.getCurrentTracks();
        addTracks(tracks, C.TRACK_TYPE_AUDIO, "音轨", data.getAudio());
        addTracks(tracks, C.TRACK_TYPE_VIDEO, "视轨", data.getVideo());
        addTracks(tracks, C.TRACK_TYPE_TEXT, "字幕", data.getSubtitle());
        return data;
    }

    private void addTracks(Tracks tracks, int type, String label, List<TrackInfoBean> output) {
        // AudioTrackMemory 记录的是同类轨道中的组号，不能用所有轨道组的全局下标。
        int groupIndex = 0;
        for (Tracks.Group group : tracks.getGroups()) {
            if (group.getType() != type) continue;
            for (int trackIndex = 0; trackIndex < group.length; trackIndex++) {
                if (!group.isTrackSupported(trackIndex, true)) continue;
                Format fmt = group.getTrackFormat(trackIndex);
                if (type == C.TRACK_TYPE_TEXT && isUndeclaredClosedCaptionTrack(fmt)) continue;
                TrackInfoBean bean = new TrackInfoBean();
                bean.language = getLanguage(fmt);
                String detail = type == C.TRACK_TYPE_VIDEO ? getVideoName(fmt) : getName(fmt);
                bean.name = buildDisplayName(label, output.size() + 1, bean.language, detail);
                bean.renderId = type;
                bean.trackGroupId = bean.groupIndex = groupIndex;
                bean.trackId = bean.index = trackIndex;
                bean.selected = group.isTrackSelected(trackIndex);
                bean.bitmapSubtitle = type == C.TRACK_TYPE_TEXT && isBitmapSubtitle(fmt);
                output.add(bean);
            }
            groupIndex++;
        }
    }

    public void setTrack(int groupIndex, int trackIndex, String playKey) {
        setTrack(C.TRACK_TYPE_AUDIO, groupIndex, trackIndex, playKey);
    }

    public void setTrack(TrackInfoBean track, String playKey) {
        if (track == null) return;
        setTrack(track.renderId, track.trackGroupId, track.trackId, playKey);
    }

    private void setTrack(int type, int groupIndex, int trackIndex, String playKey) {
        if (mInternalPlayer == null || groupIndex < 0 || trackIndex < 0) return;
        int index = 0;
        for (Tracks.Group group : mInternalPlayer.getCurrentTracks().getGroups()) {
            if (group.getType() != type) continue;
            if (index++ != groupIndex) continue;
            if (trackIndex >= group.length || !group.isTrackSupported(trackIndex, true)) return;
            TrackSelectionOverride override = new TrackSelectionOverride(group.getMediaTrackGroup(), trackIndex);
            mInternalPlayer.setTrackSelectionParameters(mInternalPlayer.getTrackSelectionParameters()
                    .buildUpon()
                    .setTrackTypeDisabled(type, false)
                    .setOverrideForType(override)
                    .build());
            if (type == C.TRACK_TYPE_AUDIO && playKey != null && !playKey.isEmpty()) {
                memory.save(playKey, groupIndex, trackIndex);
            }
            return;
        }
    }

    public void loadDefaultTrack(String playKey) {
        Pair<Integer, Integer> pair = memory.exoLoad(playKey);
        if (pair != null) setTrack(pair.first, pair.second, "");
    }

    public void loadDefaultSubtitleTrack() {
        if (defaultSubtitleTrackSelected) return;
        TrackInfo trackInfo = getTrackInfo();
        List<TrackInfoBean> subtitles = trackInfo.getSubtitle();
        if (subtitles.isEmpty()) return;

        defaultSubtitleTrackSelected = true;
        TrackInfoBean target = subtitles.get(0);
        for (TrackInfoBean subtitle : subtitles) {
            if ("国语".equals(subtitle.language)) {
                target = subtitle;
                break;
            }
        }
        setTrack(target, "");
    }

    private void loadDefaultSubtitleTrackBeforeReady() {
        if (defaultSubtitleTrackSelectionClosed) return;
        loadDefaultSubtitleTrack();
    }

    public void setOnCuesListener(OnCuesListener listener) {
        onCuesListener = listener;
        // Media3 可能在播放界面绑定之前已经派发第一条字幕。
        if (listener != null && mInternalPlayer != null) {
            listener.onCues(mInternalPlayer.getCurrentCues().cues);
        }
    }

    public void setInternalSubtitleDelay(int milliseconds) {
        internalSubtitleDelayUs = milliseconds * 1000L;
    }

    private boolean isBitmapSubtitle(Format format) {
        // Media3 在提取阶段把字幕转换成 Cues，原始 MIME 类型保存在 codecs。
        String mimeType = MimeTypes.APPLICATION_MEDIA3_CUES.equals(format.sampleMimeType)
                ? format.codecs : format.sampleMimeType;
        if (mimeType != null && mimeType.indexOf(' ') > 0) {
            mimeType = mimeType.substring(0, mimeType.indexOf(' '));
        }
        return MimeTypes.APPLICATION_PGS.equals(mimeType)
                || MimeTypes.APPLICATION_DVBSUBS.equals(mimeType)
                || MimeTypes.APPLICATION_VOBSUB.equals(mimeType);
    }

    private boolean isUndeclaredClosedCaptionTrack(Format format) {
        if (format == null || format.accessibilityChannel != Format.NO_VALUE) return false;
        return MimeTypes.APPLICATION_CEA608.equals(format.sampleMimeType)
                || MimeTypes.APPLICATION_CEA708.equals(format.sampleMimeType);
    }

    private static final Map<String, String> LANG_MAP = new HashMap<>();

    static {
        LANG_MAP.put("zh", "\u56fd\u8bed");
        LANG_MAP.put("zh-cn", "\u56fd\u8bed");
        LANG_MAP.put("cmn", "\u56fd\u8bed");
        LANG_MAP.put("chi", "\u56fd\u8bed");
        LANG_MAP.put("zho", "\u56fd\u8bed");
        LANG_MAP.put("chs", "\u56fd\u8bed");
        LANG_MAP.put("yue", "\u7ca4\u8bed");
        LANG_MAP.put("zh-hk", "\u7ca4\u8bed");
        LANG_MAP.put("zh-yue", "\u7ca4\u8bed");
        LANG_MAP.put("en", "\u82f1\u8bed");
        LANG_MAP.put("en-us", "\u82f1\u8bed");
        LANG_MAP.put("eng", "\u82f1\u8bed");
        LANG_MAP.put("ja", "\u65e5\u8bed");
        LANG_MAP.put("jpn", "\u65e5\u8bed");
        LANG_MAP.put("ko", "\u97e9\u8bed");
        LANG_MAP.put("kor", "\u97e9\u8bed");
        LANG_MAP.put("th", "\u6cf0\u8bed");
        LANG_MAP.put("tha", "\u6cf0\u8bed");
    }

    private String getLanguage(Format fmt) {
        String language = matchLanguage(fmt.language);
        if (!language.isEmpty()) {
            return language;
        }
        return matchLanguage((fmt.label == null ? "" : fmt.label) + " "
                + (fmt.id == null ? "" : fmt.id) + " "
                + (fmt.codecs == null ? "" : fmt.codecs));
    }

    private String matchLanguage(String text) {
        if (text == null) return "";
        String value = text.toLowerCase();
        String mapped = LANG_MAP.get(value);
        if (mapped != null) return mapped;
        if (value.contains("yue") || value.contains("cantonese") || value.contains("\u7ca4") || value.contains("\u5e7f\u4e1c")) {
            return "\u7ca4\u8bed";
        }
        if (value.contains("zh") || value.contains("chi") || value.contains("zho") || value.contains("chs")
                || value.contains("cht") || value.contains("cmn") || value.contains("\u4e2d")
                || value.contains("\u56fd\u8bed") || value.contains("\u666e\u901a\u8bdd")) {
            return "\u56fd\u8bed";
        }
        if (value.contains("en") || value.contains("eng") || value.contains("english") || value.contains("\u82f1")) {
            return "\u82f1\u8bed";
        }
        if (value.contains("ja") || value.contains("jpn") || value.contains("japanese") || value.contains("\u65e5")) {
            return "\u65e5\u8bed";
        }
        if (value.contains("ko") || value.contains("kor") || value.contains("korean") || value.contains("\u97e9")) {
            return "\u97e9\u8bed";
        }
        if (value.contains("tha") || value.contains("thai") || value.contains("th")) {
            return "\u6cf0\u8bed";
        }
        return "";
    }

    private String getName(Format fmt) {
        String channelLabel;
        if (fmt.channelCount <= 0) {
            channelLabel = "";
        } else if (fmt.channelCount == 1) {
            channelLabel = "\u5355\u58f0\u9053";
        } else if (fmt.channelCount == 2) {
            channelLabel = "\u7acb\u4f53\u58f0";
        } else {
            channelLabel = fmt.channelCount + " \u58f0\u9053";
        }

        String codec = "";
        if (fmt.codecs != null && !fmt.codecs.isEmpty()) {
            codec = fmt.codecs.toUpperCase();
        }
        if (fmt.sampleMimeType != null && fmt.sampleMimeType.contains("/")) {
            String mime = fmt.sampleMimeType.substring(fmt.sampleMimeType.indexOf('/') + 1);
            if (codec.isEmpty()) {
                codec = mime.toUpperCase();
            }
        }
        StringBuilder builder = new StringBuilder();
        appendPart(builder, fmt.label);
        appendPart(builder, codec);
        appendPart(builder, channelLabel);
        return builder.toString();
    }

    private String getVideoName(Format fmt) {
        StringBuilder builder = new StringBuilder();
        appendPart(builder, fmt.label);
        if (fmt.width > 0 && fmt.height > 0) {
            appendPart(builder, fmt.width + "x" + fmt.height);
        }
        if (fmt.codecs != null && !fmt.codecs.isEmpty()) {
            appendPart(builder, fmt.codecs.toUpperCase());
        } else if (fmt.sampleMimeType != null && fmt.sampleMimeType.contains("/")) {
            appendPart(builder, fmt.sampleMimeType.substring(fmt.sampleMimeType.indexOf('/') + 1).toUpperCase());
        }
        return builder.toString();
    }

    private String buildDisplayName(String prefix, int number, String language, String detail) {
        StringBuilder builder = new StringBuilder(prefix).append(number);
        if (language != null && !language.isEmpty()) {
            builder.append(" - ").append(language);
        }
        if (detail != null && !detail.isEmpty()) {
            builder.append(" ").append(detail);
        }
        return builder.toString();
    }

    private void appendPart(StringBuilder builder, String value) {
        if (value == null) return;
        String part = value.trim();
        if (part.isEmpty() || "und".equalsIgnoreCase(part) || "\u672a\u77e5".equals(part)) return;
        if (builder.length() > 0) {
            builder.append(" / ");
        }
        builder.append(part);
    }

    public interface OnCuesListener {
        void onCues(List<Cue> cues);
    }

    private final class SubtitleOffsetRenderersFactory extends DefaultRenderersFactory {
        SubtitleOffsetRenderersFactory(Context context) {
            super(context);
        }

        @Override
        protected void buildTextRenderers(Context context, TextOutput output, Looper outputLooper,
                                          int extensionRendererMode, ArrayList<Renderer> out) {
            int first = out.size();
            super.buildTextRenderers(context, output, outputLooper, extensionRendererMode, out);
            for (int i = first; i < out.size(); i++) {
                Renderer renderer = out.get(i);
                if (renderer instanceof TextRenderer) {
                    out.set(i, new SubtitleOffsetRenderer((TextRenderer) renderer));
                }
            }
        }
    }

    private final class SubtitleOffsetRenderer extends ForwardingRenderer {
        private final TextRenderer textRenderer;
        private Timeline timeline = Timeline.EMPTY;
        private MediaSource.MediaPeriodId periodId;
        private long streamOffsetUs;
        private long endUs = C.TIME_UNSET;

        SubtitleOffsetRenderer(TextRenderer renderer) {
            super(renderer);
            textRenderer = renderer;
        }

        @Override
        public void setTimeline(Timeline timeline) {
            super.setTimeline(timeline);
            this.timeline = timeline;
            updateEndPosition();
        }

        @Override
        public void enable(RendererConfiguration configuration, Format[] formats, SampleStream stream,
                           long positionUs, boolean joining, boolean mayRenderStartOfStream,
                           long startPositionUs, long offsetUs, MediaSource.MediaPeriodId id)
                throws ExoPlaybackException {
            super.enable(configuration, formats, stream, positionUs, joining, mayRenderStartOfStream,
                    startPositionUs, offsetUs, id);
            periodId = id;
            streamOffsetUs = offsetUs;
            updateEndPosition();
        }

        @Override
        public void replaceStream(Format[] formats, SampleStream stream, long startPositionUs,
                                  long offsetUs, MediaSource.MediaPeriodId id) throws ExoPlaybackException {
            super.replaceStream(formats, stream, startPositionUs, offsetUs, id);
            periodId = id;
            streamOffsetUs = offsetUs;
            updateEndPosition();
        }

        @Override
        public void disable() {
            super.disable();
            periodId = null;
            endUs = C.TIME_UNSET;
        }

        private void updateEndPosition() {
            endUs = C.TIME_UNSET;
            if (periodId == null || periodId.isAd()) return;
            int index = timeline.getIndexOfPeriod(periodId.periodUid);
            if (index == C.INDEX_UNSET) return;
            long durationUs = timeline.getPeriod(index, new Timeline.Period()).getDurationUs();
            if (durationUs >= 0) endUs = streamOffsetUs + durationUs;
        }

        @Override
        public void render(long positionUs, long elapsedRealtimeUs) throws ExoPlaybackException {
            long subtitleUs = Math.max(0, positionUs - internalSubtitleDelayUs);
            if (endUs != C.TIME_UNSET && positionUs >= endUs) {
                // Media3 要先读到 EOS 才标记 final。片尾让延迟字幕赶上播放时间，
                // 保持提前字幕的时钟不回跳，并只在收到 final 后设置渲染终点。
                subtitleUs = Math.max(subtitleUs, positionUs);
                if (isCurrentStreamFinal()) textRenderer.setFinalStreamEndPositionUs(subtitleUs);
            }
            super.render(subtitleUs, elapsedRealtimeUs);
        }
    }
}
