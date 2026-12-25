package com.github.tvbox.osc.player;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.view.View;
import android.view.WindowManager;

import com.github.tvbox.osc.player.render.SurfaceRenderViewFactory;

import xyz.doikki.videoplayer.player.VideoView;
import xyz.doikki.videoplayer.render.TextureRenderViewFactory;

/** Run a short local sample through the same EXO factory and render path as VOD. */
final class PlaybackCheck extends Dialog {
    private final Activity activity;
    private final VideoView<ExoPlayer> video;
    private final Runnable timeout = () -> finishCheck("测试超时，请尝试同步解码或其他渲染方式。");

    PlaybackCheck(Activity activity, boolean hevc) {
        super(activity, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        this.activity = activity;
        setOwnerActivity(activity);
        video = new VideoView<>(activity);
        video.setPlayerFactory(ExoMediaPlayerFactory.create(false));
        video.setRenderViewFactory(ProjectorSettings.renderType() == 1
                ? SurfaceRenderViewFactory.create() : TextureRenderViewFactory.create());
        video.setProgressManager(null);
        video.setLooping(false);
        video.setUrl(hevc ? "asset:///x3_hevc.mp4" : "asset:///x3_avc.mp4");
        video.addOnStateChangeListener(new VideoView.SimpleOnStateChangeListener() {
            @Override public void onPlayStateChanged(int state) {
                if (state == VideoView.STATE_PLAYBACK_COMPLETED) {
                    video.post(() -> finishCheck(RecentPlayback.describe()));
                } else if (state == VideoView.STATE_ERROR) {
                    video.post(() -> finishCheck("无法播放此测试片，请检查解码器支持情况。"));
                }
            }
        });
        setContentView(video);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        setOnShowListener(dialog -> {
            if (!isShowing()) return;
            RecentPlayback.clear();
            video.postDelayed(timeout, 20000);
            video.start();
        });
        View decor = activity.getWindow().getDecorView();
        View.OnAttachStateChangeListener listener = new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View view) {}
            @Override public void onViewDetachedFromWindow(View view) { dismiss(); }
        };
        decor.addOnAttachStateChangeListener(listener);
        setOnDismissListener(dialog -> decor.removeOnAttachStateChangeListener(listener));
    }

    @Override protected void onStop() {
        video.removeCallbacks(timeout);
        video.release();
        super.onStop();
    }

    private void finishCheck(String result) {
        if (!isShowing()) return;
        dismiss();
        if (!activity.isFinishing() && !activity.isDestroyed()) {
            new AlertDialog.Builder(activity).setTitle("本地播放测试")
                    .setMessage(result).setPositiveButton("关闭", null).show();
        }
    }
}
