package xyz.doikki.videoplayer.exo;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import androidx.annotation.OptIn;
import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.ParserException;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.util.ExperimentalApi;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.datasource.DataSpec;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.dash.DashMediaSource;
import androidx.media3.exoplayer.hls.HlsMediaSource;
import androidx.media3.exoplayer.rtsp.RtspMediaSource;
import androidx.media3.exoplayer.source.LoadEventInfo;
import androidx.media3.exoplayer.source.MediaLoadData;
import androidx.media3.exoplayer.source.ProgressiveMediaSource;
import androidx.media3.exoplayer.source.SilenceMediaSource;
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy.LoadErrorInfo;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.util.Collections;

import xyz.doikki.videoplayer.player.AbstractPlayer;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 23, manifest = Config.NONE)
@OptIn(markerClass = {UnstableApi.class, ExperimentalApi.class})
public class Media3SmokeTest {
    private static final String BASE = "https://media.example/";

    @Test
    public void playerPreparesOfflineResetsAndReleases() {
        ExoMediaPlayer player = ExoMediaPlayerFactory.create().createPlayer(RuntimeEnvironment.getApplication());
        player.initPlayer();
        ExoPlayer engine = player.mInternalPlayer;
        try {
            assertNotNull(engine);
            assertTrue(engine.getPlayWhenReady());
            player.pause();
            assertFalse(engine.getPlayWhenReady());
            player.setLooping(true);
            assertEquals(Player.REPEAT_MODE_ALL, engine.getRepeatMode());
            player.setSpeed(1.5f);
            assertEquals(1.5f, engine.getPlaybackParameters().speed, 0f);

            // A real Media3 timeline without network access or a hardware decoder.
            player.mMediaSource = new SilenceMediaSource.Factory().setDurationUs(10_000_000L).createMediaSource();
            player.setStartPosition(1_250L);
            player.prepareAsync();
            assertTrue(player.isStartPositionApplied());
            assertEquals(1_250L, player.getCurrentPosition());
            assertEquals(1, engine.getMediaItemCount());
            player.reset();
            assertEquals(0, engine.getMediaItemCount());
            assertEquals(Player.STATE_IDLE, engine.getPlaybackState());
        } finally {
            player.release();
        }
        assertTrue(engine.isReleased());
        assertNull(player.mInternalPlayer);
        player.release();
    }

    @Test
    public void errorAfterReadyKeepsPositionAndNotifiesViewInsteadOfRestarting() {
        ExoMediaPlayer player = ExoMediaPlayerFactory.create().createPlayer(RuntimeEnvironment.getApplication());
        player.initPlayer();
        int[] errors = {0};
        player.setPlayerEventListener(new AbstractPlayer.PlayerEventListener() {
            @Override public void onError() { errors[0]++; }
            @Override public void onCompletion() {}
            @Override public void onInfo(int what, int extra) {}
            @Override public void onPrepared() {}
            @Override public void onVideoSizeChanged(int width, int height) {}
        });
        try {
            player.currentPlayPath = BASE + "extensionless";
            player.mMediaSource = new SilenceMediaSource.Factory().setDurationUs(360_000_000L).createMediaSource();
            player.setStartPosition(0);
            player.prepareAsync();
            player.onPlaybackStateChanged(Player.STATE_READY);
            player.seekTo(47_500);
            player.onPlayerError(new PlaybackException("test", null, PlaybackException.ERROR_CODE_IO_UNSPECIFIED));
            assertEquals(1, errors[0]);
            assertEquals(47_500L, player.getCurrentPosition());
            assertTrue(player.mMediaSource instanceof SilenceMediaSource);
        } finally {
            player.release();
        }
    }

    @Test
    public void choosesMediaSourcesWithoutOpeningStreams() {
        ExoMediaSourceHelper helper = ExoMediaSourceHelper.getInstance(RuntimeEnvironment.getApplication());
        assertTrue(helper.getMediaSource(BASE + "episode.mp4") instanceof ProgressiveMediaSource);
        assertTrue(helper.getMediaSource(BASE + "live/radio.mp3") instanceof ProgressiveMediaSource);
        assertTrue(helper.getMediaSource(BASE + "list.M3U8?token=test") instanceof HlsMediaSource);
        assertTrue(helper.getMediaSource("http://127.0.0.1:9978/proxy?do=m3u8&url=https%3A%2F%2Fmedia.example")
                instanceof HlsMediaSource);
        assertTrue(helper.getMediaSource(BASE + "manifest.mpd") instanceof DashMediaSource);
        assertTrue(helper.getMediaSource("rtsp://media.example/channel") instanceof RtspMediaSource);
        assertTrue(helper.getMediaSource("rtmp://media.example/live/1") instanceof ProgressiveMediaSource);
        assertTrue(helper.getMediaSource(BASE + "video.mp4",
                Collections.singletonMap(ExoMediaSourceHelper.HEADER_FORMAT, "hls")) instanceof HlsMediaSource);
        assertTrue(helper.getHlsMediaSource(BASE + "extensionless", null) instanceof HlsMediaSource);
    }

    @Test
    public void hlsWrapperForwardsSubtitleExtractionSettings() {
        ResyncHlsExtractorFactory factory = new ResyncHlsExtractorFactory();
        Format text = new Format.Builder().setSampleMimeType(MimeTypes.TEXT_VTT).build();
        factory.experimentalParseSubtitlesDuringExtraction(true);
        assertEquals(MimeTypes.APPLICATION_MEDIA3_CUES, factory.getOutputTextFormat(text).sampleMimeType);
        factory.experimentalParseSubtitlesDuringExtraction(false);
        assertEquals(MimeTypes.TEXT_VTT, factory.getOutputTextFormat(text).sampleMimeType);
    }

    @Test
    public void hlsRetryDistinguishesSyncLossFromOtherParserErrors() {
        HlsErrorHandlingPolicy policy = new HlsErrorHandlingPolicy();
        DataSpec spec = new DataSpec.Builder().setUri(BASE + "segment.ts").build();
        LoadEventInfo event = new LoadEventInfo.Builder(1, spec, 0).build();
        MediaLoadData segment = new MediaLoadData(C.DATA_TYPE_MEDIA);
        ParserException sync = ParserException.createForMalformedContainer("Cannot find sync byte.", null);
        ParserException other = ParserException.createForMalformedContainer("Unexpected payload", null);
        assertEquals(500L, policy.getRetryDelayMsFor(new LoadErrorInfo(event, segment, sync, 1)));
        assertEquals(C.TIME_UNSET, policy.getRetryDelayMsFor(new LoadErrorInfo(event, segment, other, 1)));
    }
}
