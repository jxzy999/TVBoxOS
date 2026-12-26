package com.github.tvbox.osc.player;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.WindowManager;
import android.widget.TextView;
import android.widget.FrameLayout;

import androidx.lifecycle.Lifecycle;
import androidx.lifecycle.LifecycleEventObserver;
import androidx.lifecycle.LifecycleOwner;

import com.github.tvbox.osc.diagnostics.PerformanceLog;
import com.github.tvbox.osc.player.render.SurfaceRenderViewFactory;

import xyz.doikki.videoplayer.player.VideoView;
import xyz.doikki.videoplayer.render.TextureRenderViewFactory;

/** Runs the built-in clips through the normal VOD EXO factory, one decoder at a time. */
public final class PlaybackCheck extends Dialog {
    private final Activity activity;
    private final PlaybackSample[] clips;
    private final FrameLayout stage;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final StringBuilder results = new StringBuilder();
    private final LifecycleEventObserver observer = (owner, event) -> {
        if (event == Lifecycle.Event.ON_STOP) dismiss();
    };
    private final int selected;
    private int index;
    private VideoView<ExoPlayer> video;

    public static void showMenu(Activity host) {
        showMenu(host, 0);
    }

    private static void showMenu(Activity host, int selected) {
        if (host == null || host.isFinishing() || host.isDestroyed()) return;
        new PlaybackSampleMenu(host, selected).show();
    }

    static void start(Activity host, int selected) {
        PlaybackCheck check = new PlaybackCheck(host, selected);
        check.setOnCancelListener(dialog -> showMenu(host, selected));
        check.show();
    }

    private PlaybackCheck(Activity activity, int selected) {
        super(activity, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        this.activity = activity;
        this.selected = selected;
        this.clips = PlaybackSample.selection(selected);
        setOwnerActivity(activity);
        stage = new FrameLayout(activity);
        setContentView(stage);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        setOnShowListener(dialog -> playNext());
    }

    @Override protected void onStart() {
        super.onStart();
        if (activity instanceof LifecycleOwner) {
            ((LifecycleOwner) activity).getLifecycle().addObserver(observer);
        }
    }

    private void playNext() {
        if (!isShowing() || activity.isFinishing() || activity.isDestroyed()) return;
        PlaybackSample sample = clips[index];
        RecentPlayback.clear();
        VideoView<ExoPlayer> current = new VideoView<>(activity);
        video = current;
        current.setPlayerFactory(ExoMediaPlayerFactory.create(false));
        current.setRenderViewFactory(ProjectorSettings.renderType() == 1
                ? SurfaceRenderViewFactory.create() : TextureRenderViewFactory.create());
        current.setProgressManager(null);
        current.setLooping(false);
        current.setUrl(sample.uri);
        current.addOnStateChangeListener(new VideoView.SimpleOnStateChangeListener() {
            @Override public void onPlayStateChanged(int state) {
                // Finish outside the player callback. An old callback cannot end the next clip.
                if (state == VideoView.STATE_PLAYBACK_COMPLETED) {
                    main.post(() -> finished(current, "ended", RecentPlayback.sampleSummary()));
                } else if (state == VideoView.STATE_ERROR) {
                    main.post(() -> finished(current, "error", "播放失败，请查看性能日志"));
                }
            }
        });
        stage.addView(current);
        showStartup(current, sample, SystemClock.elapsedRealtime());
        main.postDelayed(() -> finished(current, "timeout", "播放超时，已停止"), 45000);
        current.start();
    }

    // On Android 6 a SurfaceView without a decoded frame can expose the settings window.
    // STATE_PLAYING and a running playback clock do not imply that a frame was rendered.
    private void showStartup(VideoView<ExoPlayer> current, PlaybackSample sample, long start) {
        TextView message = new TextView(getContext());
        message.setBackgroundColor(0xff0b1626);
        message.setGravity(Gravity.CENTER);
        message.setTextColor(0xffffffff);
        message.setTextSize(TypedValue.COMPLEX_UNIT_PX,
                getContext().getResources().getDisplayMetrics().heightPixels / 21f);
        stage.addView(message);
        Runnable update = new Runnable() {
            private long lastSecond = -1;
            @Override public void run() {
                if (current != video || !isShowing()) return;
                if (RecentPlayback.hasFirstFrame()) {
                    stage.removeView(message);
                    return;
                }
                long seconds = (SystemClock.elapsedRealtime() - start) / 1000;
                if (lastSecond != seconds) {
                    lastSecond = seconds;
                    String status = seconds < 8 ? "正在等待首帧" : "尚未出画，请留意解码测试结果";
                    message.setText(sample.label + "\n\n" + status + "  ·  " + seconds + " 秒\n\n按返回键重新选片");
                }
                main.postDelayed(this, 100);
            }
        };
        update.run();
    }

    private void finished(VideoView<ExoPlayer> current, String outcome, String detail) {
        if (video != current || !isShowing()) return;
        if (index > 0) results.append("\n\n");
        results.append(clips[index].label).append('\n').append(detail);
        releaseClip(outcome);
        if (++index < clips.length) {
            main.postDelayed(this::playNext, 400);
            return;
        }
        dismiss();
        if (activity.isFinishing() || activity.isDestroyed()) return;
        new AlertDialog.Builder(activity).setTitle("本地播放测试结果")
                .setMessage(results.toString())
                .setNegativeButton("再选一段", (d, which) -> showMenu(activity, selected))
                .setPositiveButton("关闭", null).show();
    }

    private void releaseClip(String outcome) {
        main.removeCallbacksAndMessages(null);
        if (video == null) return;
        VideoView<ExoPlayer> old = video;
        video = null;
        PerformanceLog.event("sample_result", "sampleId", clips[index].id, "outcome", outcome);
        old.release();
        stage.removeAllViews();
    }

    @Override public void dismiss() {
        // Dialog.onStop follows surface destruction. Release first on Back and
        // activity stop, so an overloaded decoder doesn't time out detaching it.
        if (Looper.myLooper() == main.getLooper()) releaseClip("cancelled");
        super.dismiss();
    }

    @Override protected void onStop() {
        if (activity instanceof LifecycleOwner) {
            ((LifecycleOwner) activity).getLifecycle().removeObserver(observer);
        }
        releaseClip("cancelled");
        super.onStop();
    }
}
