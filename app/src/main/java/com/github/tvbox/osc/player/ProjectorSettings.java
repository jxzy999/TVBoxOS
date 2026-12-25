package com.github.tvbox.osc.player;

import android.app.ActivityManager;
import android.content.Context;
import android.os.Build;

import com.github.tvbox.osc.BuildConfig;
import com.github.tvbox.osc.util.HawkConfig;
import com.orhanobut.hawk.Hawk;

public final class ProjectorSettings {
    private static final boolean MATCHED = PlaybackProfile.matchesX3(Build.BRAND,
            Build.MANUFACTURER, Build.MODEL, Build.DEVICE, Build.PRODUCT);

    private ProjectorSettings() {}

    // The separately installable X3 build also covers firmware with generic board names.
    public static final int DEFAULT_MODE = BuildConfig.DEBUG ? PlaybackProfile.X3 : PlaybackProfile.AUTO;

    public static boolean isX3() {
        return PlaybackProfile.useX3(Hawk.get(HawkConfig.PLAY_PROFILE, DEFAULT_MODE), MATCHED);
    }

    public static int renderType() {
        return Hawk.get(HawkConfig.PLAY_RENDER, isX3() ? 1 : 0);
    }

    public static boolean showPreview() {
        return Hawk.get(HawkConfig.SHOW_PREVIEW, !isX3());
    }

    static PlaybackProfile profile(Context context, boolean live) {
        int mode = Hawk.get(HawkConfig.PLAY_PROFILE, DEFAULT_MODE);
        ActivityManager.MemoryInfo info = new ActivityManager.MemoryInfo();
        if (PlaybackProfile.useX3(mode, MATCHED)) {
            try {
                ActivityManager manager = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
                if (manager != null) manager.getMemoryInfo(info);
            } catch (RuntimeException ignored) {
                // Some vendor ROMs restrict memory queries. Keep the heap-based limit.
            }
        }
        return new PlaybackProfile(live, mode, MATCHED, Runtime.getRuntime().maxMemory(),
                info.availMem, info.lowMemory, Build.VERSION.SDK_INT,
                Hawk.get(HawkConfig.EXO_QUEUE, PlaybackProfile.QUEUE_AUTO));
    }
}
