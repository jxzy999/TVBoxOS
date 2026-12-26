package com.github.tvbox.osc.player;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.os.Handler;
import android.os.Looper;
import android.view.WindowManager;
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
    private int index;
    private VideoView<ExoPlayer> video;

    public static void showMenu(Activity host) {
        if (host == null || host.isFinishing() || host.isDestroyed()) return;
        PlaybackSample[] samples = PlaybackSample.values();
        String[] items = new String[samples.length + 1];
        items[0] = "连续测试全部四段（约 2 分钟）";
        for (int i = 0; i < samples.length; i++) items[i + 1] = samples[i].label;
        AlertDialog menu = new AlertDialog.Builder(host)
                .setTitle("内置测试片 · 每段 24 秒 · 静音" +
                        (PerformanceLog.enabled() ? "" : "\n性能日志已暂停"))
                .setItems(items, (d, which) -> {
                    if (host.isFinishing() || host.isDestroyed()) return;
                    PlaybackSample[] selection = which == 0 ? samples :
                            new PlaybackSample[]{samples[which - 1]};
                    new PlaybackCheck(host, selection).show();
                }).show();
        menu.getListView().requestFocus();
        menu.getListView().setSelection(0);
    }

    private PlaybackCheck(Activity activity, PlaybackSample[] clips) {
        super(activity, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        this.activity = activity;
        this.clips = clips;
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
        main.postDelayed(() -> finished(current, "timeout", "播放超时，已停止"), 45000);
        current.start();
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
                .setNegativeButton("再选一段", (d, which) -> showMenu(activity))
                .setPositiveButton("关闭", null).show();
    }

    private void releaseClip(String outcome) {
        main.removeCallbacksAndMessages(null);
        if (video == null) return;
        VideoView<ExoPlayer> old = video;
        video = null;
        PerformanceLog.event("sample_result", "sampleId", clips[index].id, "outcome", outcome);
        old.release();
        stage.removeView(old);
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
