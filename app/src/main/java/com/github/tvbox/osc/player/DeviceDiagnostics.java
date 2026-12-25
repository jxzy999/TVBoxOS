package com.github.tvbox.osc.player;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Point;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.text.TextUtils;
import android.view.Display;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.ScrollView;
import android.widget.TextView;

import com.github.tvbox.osc.BuildConfig;
import com.google.android.exoplayer2.mediacodec.MediaCodecInfo;
import com.google.android.exoplayer2.mediacodec.MediaCodecUtil;
import com.google.android.exoplayer2.util.MimeTypes;

import java.lang.ref.WeakReference;
import java.util.Locale;

/** 只读取本机的系统信息和解码器声明，不创建播放器或上传信息。 */
@SuppressWarnings("deprecation")
public final class DeviceDiagnostics {
    private static final String UNKNOWN = "未知";

    private DeviceDiagnostics() {}

    public static void show(Activity activity) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;
        AlertDialog.Builder builder = new AlertDialog.Builder(activity);
        ScrollView scroll = new ScrollView(builder.getContext());
        TextView text = new TextView(builder.getContext());
        int pad = Math.round(20 * text.getResources().getDisplayMetrics().density);
        text.setPadding(pad, pad / 2, pad, pad / 2);
        text.setTextSize(17);
        text.setLineSpacing(0, 1.15f);
        text.setText("正在读取设备和解码器信息…");
        scroll.addView(text);
        scroll.setFocusable(false);
        if (BuildConfig.DEBUG) {
            builder.setNeutralButton("测 1080p60", (d, which) -> new PlaybackCheck(activity, false).show());
            builder.setNegativeButton("测 4K30", (d, which) -> new PlaybackCheck(activity, true).show());
        }
        AlertDialog dialog = builder.setTitle("设备与解码能力")
                .setView(scroll)
                .setPositiveButton("关闭", null)
                .create();
        dialog.setOnKeyListener((d, key, event) -> {
            if (key != KeyEvent.KEYCODE_DPAD_UP && key != KeyEvent.KEYCODE_DPAD_DOWN) return false;
            if (event.getAction() == KeyEvent.ACTION_DOWN) {
                int distance = Math.max(text.getLineHeight(), scroll.getHeight() / 3);
                scroll.smoothScrollBy(0, key == KeyEvent.KEYCODE_DPAD_DOWN ? distance : -distance);
            }
            return true;
        });
        try {
            dialog.show();
        } catch (WindowManager.BadTokenException e) {
            return;
        }
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).requestFocus();

        View decor = activity.getWindow().getDecorView();
        View.OnAttachStateChangeListener listener = new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View view) {}
            @Override public void onViewDetachedFromWindow(View view) {
                dialog.dismiss();
            }
        };
        decor.addOnAttachStateChangeListener(listener);
        dialog.setOnDismissListener(d -> decor.removeOnAttachStateChangeListener(listener));

        // 部分旧设备枚举 MediaCodec 较慢。关闭对话框后，查询线程不持有 Activity。
        Context app = activity.getApplicationContext();
        WeakReference<TextView> target = new WeakReference<>(text);
        new Thread(() -> {
            String report = report(app);
            new Handler(Looper.getMainLooper()).post(() -> {
                TextView view = target.get();
                if (view != null && view.isAttachedToWindow()) view.setText(report);
            });
        }, "tvbox-device-info").start();
    }

    private static String report(Context app) {
        StringBuilder out = new StringBuilder();
        out.append("设备　").append(Build.BRAND).append("  ").append(Build.MODEL);
        out.append("\n系统　Android ").append(Build.VERSION.RELEASE)
                .append("（API ").append(Build.VERSION.SDK_INT).append("）");
        out.append("\n设备 ABI　").append(supportedAbis());
        out.append("\n应用进程　").append(Build.CPU_ABI);
        if (Build.VERSION.SDK_INT >= 23) out.append(Process.is64Bit() ? "（64 位）" : "（32 位）");
        out.append("\n总内存　").append(totalMemory(app))
                .append("　应用堆上限　").append(memory(Runtime.getRuntime().maxMemory()));
        out.append("\n显示　").append(displayInfo(app));
        out.append("\n\n").append(RecentPlayback.describe());
        appendDecoders(out, "H.264", MimeTypes.VIDEO_H264);
        appendDecoders(out, "HEVC / H.265", MimeTypes.VIDEO_H265);
        out.append("\n\n以上为系统声明，实际流畅度取决于片源和设备。");
        if (Build.VERSION.SDK_INT < 21) out.append("\nAndroid 5.0 以下无法查询分辨率和帧率组合。");
        return out.toString();
    }

    private static String supportedAbis() {
        if (Build.VERSION.SDK_INT >= 21 && Build.SUPPORTED_ABIS.length > 0) {
            return TextUtils.join("、", Build.SUPPORTED_ABIS);
        }
        return TextUtils.isEmpty(Build.CPU_ABI2) ? Build.CPU_ABI : Build.CPU_ABI + "、" + Build.CPU_ABI2;
    }

    private static String memory(long bytes) {
        return bytes <= 0 || bytes == Long.MAX_VALUE ? UNKNOWN : (bytes / 1048576L) + " MiB";
    }

    private static String totalMemory(Context app) {
        try {
            ActivityManager manager = (ActivityManager) app.getSystemService(Context.ACTIVITY_SERVICE);
            ActivityManager.MemoryInfo info = new ActivityManager.MemoryInfo();
            manager.getMemoryInfo(info);
            return memory(info.totalMem) + "　可用　" + memory(info.availMem);
        } catch (RuntimeException e) {
            return UNKNOWN;
        }
    }

    private static String displayInfo(Context app) {
        try {
            WindowManager manager = (WindowManager) app.getSystemService(Context.WINDOW_SERVICE);
            Display display = manager.getDefaultDisplay();
            Point size = new Point();
            display.getRealSize(size);
            float hz = display.getRefreshRate();
            String rate = hz > 0 ? String.format(Locale.ROOT, "%.2f Hz", hz) : UNKNOWN;
            String result = size.x + " × " + size.y + "　" + rate;
            if (Build.VERSION.SDK_INT >= 23) {
                Display.Mode mode = display.getMode();
                if (mode.getPhysicalWidth() != size.x || mode.getPhysicalHeight() != size.y) {
                    result += "\n输出模式　" + mode.getPhysicalWidth() + " × " + mode.getPhysicalHeight();
                }
            }
            return result;
        } catch (RuntimeException | LinkageError e) {
            return UNKNOWN;
        }
    }

    private static void appendDecoders(StringBuilder out, String label, String mime) {
        out.append("\n\n").append(label).append(" 硬解候选");
        try {
            boolean found = false;
            for (MediaCodecInfo decoder : MediaCodecUtil.getDecoderInfos(mime, false, false)) {
                if (!decoder.hardwareAccelerated) continue;
                found = true;
                out.append('\n').append(decoder.name)
                        .append("\n1080p60 ").append(support(decoder, 1920, 1080, 60))
                        .append("　4K30 ").append(support(decoder, 3840, 2160, 30))
                        .append("　4K60 ").append(support(decoder, 3840, 2160, 60));
            }
            if (!found) out.append("　未发现");
        } catch (MediaCodecUtil.DecoderQueryException | RuntimeException | LinkageError e) {
            out.append("　查询失败，能力未知");
        }
    }

    private static String support(MediaCodecInfo decoder, int width, int height, int fps) {
        if (Build.VERSION.SDK_INT < 21 || decoder.capabilities == null) return UNKNOWN;
        try {
            if (decoder.capabilities.getVideoCapabilities() == null) return UNKNOWN;
            return decoder.isVideoSizeAndRateSupportedV21(width, height, fps) ? "支持" : "不支持";
        } catch (RuntimeException | LinkageError e) {
            return UNKNOWN;
        }
    }
}
