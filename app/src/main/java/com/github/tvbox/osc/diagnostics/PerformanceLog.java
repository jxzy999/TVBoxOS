package com.github.tvbox.osc.diagnostics;

import android.app.Application;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.SystemClock;

import com.github.tvbox.osc.BuildConfig;

import java.io.IOException;
import java.io.InputStream;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/** App-private metrics. Never forwards logcat or the app's verbose debug output. */
public final class PerformanceLog {
    private static final String RUN = Long.toHexString(System.currentTimeMillis());
    private static final ThreadPoolExecutor IO = new ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS,
            new ArrayBlockingQueue<>(256), task -> new Thread(task, "x3-metrics"));
    private static final AtomicInteger lost = new AtomicInteger();
    private static SharedPreferences preferences;
    private static LogStore store;
    private static volatile boolean enabled;
    private static volatile long downloadUntil;
    private PerformanceLog() {}

    public static void init(Application app) {
        store = new LogStore(app.getNoBackupFilesDir(), 3L * 1024 * 1024);
        preferences = app.getSharedPreferences("performance", 0);
        enabled = preferences.getBoolean("enabled", true);
        session();
        app.registerActivityLifecycleCallbacks(new AppMetrics(app));
        Thread.UncaughtExceptionHandler original = Thread.getDefaultUncaughtExceptionHandler();
        if (original != null) Thread.setDefaultUncaughtExceptionHandler((thread, error) -> {
            try {
                if (enabled && !(error instanceof OutOfMemoryError)) {
                    Throwable cause = error;
                    for (int i = 0; i < 6 && cause.getCause() != null; i++) cause = cause.getCause();
                    StackTraceElement[] stack = cause.getStackTrace();
                    event("crash", "error", cause.getClass().getName(),
                            "main", thread == android.os.Looper.getMainLooper().getThread());
                    for (int i = 0; i < Math.min(stack.length, 8); i++)
                        event("crash_frame", "class", stack[i].getClassName(),
                                "method", stack[i].getMethodName(), "line", stack[i].getLineNumber());
                    flush(350);
                }
            } finally {
                original.uncaughtException(thread, error);
            }
        });
    }

    private static void session() {
        event("session", "schema", 1, "app", BuildConfig.VERSION_NAME, "api", Build.VERSION.SDK_INT,
                "model", Build.MODEL, "abi", Build.SUPPORTED_ABIS.length > 0 ? Build.SUPPORTED_ABIS[0] : "unknown",
                "process64", android.os.Process.is64Bit(), "cores", Runtime.getRuntime().availableProcessors(),
                "heapLimitMiB", Runtime.getRuntime().maxMemory() / 1048576);
    }

    public static boolean enabled() { return enabled; }

    static void setEnabled(boolean value) {
        if (!value) event("recording_paused");
        enabled = value;
        preferences.edit().putBoolean("enabled", value).apply();
        if (value) session();
    }

    public static boolean downloadAllowed() {
        return SystemClock.elapsedRealtime() < downloadUntil;
    }

    static long remainingMs() {
        return Math.max(0L, downloadUntil - SystemClock.elapsedRealtime());
    }

    static void allowDownload(boolean value) {
        downloadUntil = value ? SystemClock.elapsedRealtime() + 15 * 60_000L : 0;
    }

    public static void event(String type, Object... fields) {
        if (!enabled) return;
        long wall = System.currentTimeMillis();
        long elapsed = SystemClock.elapsedRealtime();
        try {
            IO.execute(() -> {
                int skipped = lost.getAndSet(0);
                try {
                    if (skipped > 0) store.append(LogStore.encode(wall, elapsed, RUN,
                            "metrics_lost", "count", skipped));
                    store.append(LogStore.encode(wall, elapsed, RUN, type, fields));
                } catch (IOException | RuntimeException e) {
                    lost.incrementAndGet();
                }
            });
        } catch (RejectedExecutionException e) {
            lost.incrementAndGet(); // A full queue must never stall the player.
        }
    }

    private static boolean flush(long timeoutMs) {
        CountDownLatch ready = new CountDownLatch(1);
        try {
            IO.execute(ready::countDown);
            return ready.await(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (RejectedExecutionException e) {
            return false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    public static InputStream openSnapshot() throws IOException {
        if (!downloadAllowed() || !flush(2000) || !downloadAllowed())
            throw new IOException("Log unavailable");
        return store.snapshot();
    }

    static void clear(Runnable success, Runnable failure) {
        try {
            IO.execute(() -> {
                try {
                    store.clear();
                    lost.set(0);
                    session();
                    success.run();
                } catch (IOException e) {
                    failure.run();
                }
            });
        } catch (RejectedExecutionException e) {
            failure.run();
        }
    }
}
