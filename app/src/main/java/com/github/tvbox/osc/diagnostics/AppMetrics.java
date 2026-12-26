package com.github.tvbox.osc.diagnostics;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.Application;
import android.os.Bundle;
import android.os.Debug;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.os.SystemClock;
import android.view.Choreographer;
import android.view.Display;
import android.view.ViewTreeObserver;

import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** API 23 has no FrameMetrics. Count UI draw passes and main-thread vsync gaps separately.
 * SurfaceView video frames are supplied by the player, not by these counters. */
final class AppMetrics implements Application.ActivityLifecycleCallbacks,
        Choreographer.FrameCallback, ViewTreeObserver.OnPreDrawListener {
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ActivityManager manager;
    private final ScheduledThreadPoolExecutor sampler = new ScheduledThreadPoolExecutor(1,
            r -> new Thread(r, "x3-resource-sampler"));
    private volatile String screen;
    private volatile long lastPulse;
    private long windowStart, lastFrame, maxGap;
    private int callbacks, draws, gaps;
    private float refresh;
    private long lastCpu, lastTime;
    private ViewTreeObserver observer;
    private final Runnable heartbeat = new Runnable() {
        @Override public void run() {
            lastPulse = SystemClock.uptimeMillis();
            main.postDelayed(this, 1000);
        }
    };

    AppMetrics(Application app) {
        manager = (ActivityManager) app.getSystemService(Application.ACTIVITY_SERVICE);
        sampler.scheduleWithFixedDelay(this::resources, 5, 5, TimeUnit.SECONDS);
    }

    private void resources() {
        String current = screen;
        if (current == null || !PerformanceLog.enabled()) {
            lastTime = 0;
            return;
        }
        long now = SystemClock.uptimeMillis();
        long cpu = Process.getElapsedCpuTime();
        long cpuPct = lastTime > 0 && now > lastTime ? (cpu - lastCpu) * 100 / (now - lastTime) : -1;
        lastCpu = cpu;
        lastTime = now;
        Runtime rt = Runtime.getRuntime();
        ActivityManager.MemoryInfo info = new ActivityManager.MemoryInfo();
        try {
            manager.getMemoryInfo(info);
        } catch (RuntimeException ignored) { /* Some vendor builds restrict this call. */ }
        PerformanceLog.event("resources", "screen", current, "cpuPct", cpuPct,
                "heapMiB", (rt.totalMemory() - rt.freeMemory()) / 1048576,
                "nativeHeapMiB", Debug.getNativeHeapAllocatedSize() / 1048576,
                "availableMiB", info.availMem / 1048576, "totalMiB", info.totalMem / 1048576,
                "lowMemory", info.lowMemory, "mainPulseAgeMs", Math.max(0, now - lastPulse));
    }

    @Override public void onActivityResumed(Activity activity) {
        stop();
        screen = activity.getClass().getSimpleName();
        Display display = activity.getWindowManager().getDefaultDisplay();
        refresh = display.getRefreshRate();
        PerformanceLog.event("foreground", "screen", screen, "displayHz", refresh,
                "displayWidth", display.getWidth(), "displayHeight", display.getHeight());
        observer = activity.getWindow().getDecorView().getViewTreeObserver();
        observer.addOnPreDrawListener(this);
        heartbeat.run();
        windowStart = SystemClock.uptimeMillis();
        Choreographer.getInstance().postFrameCallback(this);
    }

    @Override public boolean onPreDraw() { draws++; return true; }

    @Override public void doFrame(long nanos) {
        if (screen == null) return;
        if (PerformanceLog.enabled()) {
            if (lastFrame > 0) {
                long gap = nanos - lastFrame;
                maxGap = Math.max(maxGap, gap);
                if (refresh > 0 && gap * refresh > 1_500_000_000L) gaps++;
            }
            lastFrame = nanos;
            callbacks++;
            if (SystemClock.uptimeMillis() - windowStart >= 5000) reportUi();
            Choreographer.getInstance().postFrameCallback(this);
        } else {
            resetWindow();
            Choreographer.getInstance().postFrameCallbackDelayed(this, 1000);
        }
    }

    private void reportUi() {
        long ms = SystemClock.uptimeMillis() - windowStart;
        if (ms >= 500 && callbacks > 0) {
            PerformanceLog.event("ui_sample", "screen", screen, "sampleMs", ms,
                    "draws", draws, "uiDrawFps", 1000f * draws / ms,
                    "vsyncFps", 1000f * callbacks / ms, "displayHz", refresh,
                    "lateIntervals", gaps, "maxGapMs", maxGap / 1_000_000L);
        }
        resetWindow();
    }

    private void resetWindow() {
        windowStart = SystemClock.uptimeMillis();
        callbacks = draws = gaps = 0;
        maxGap = 0;
        lastFrame = 0;
    }

    private void stop() {
        if (screen == null) return;
        Choreographer.getInstance().removeFrameCallback(this);
        if (observer != null && observer.isAlive()) observer.removeOnPreDrawListener(this);
        observer = null;
        main.removeCallbacks(heartbeat);
        reportUi();
        PerformanceLog.event("background", "screen", screen);
        screen = null;
    }

    @Override public void onActivityPaused(Activity activity) { stop(); }
    @Override public void onActivityCreated(Activity a, Bundle b) {}
    @Override public void onActivityStarted(Activity a) {}
    @Override public void onActivityStopped(Activity a) {}
    @Override public void onActivitySaveInstanceState(Activity a, Bundle b) {}
    @Override public void onActivityDestroyed(Activity a) {}
}
