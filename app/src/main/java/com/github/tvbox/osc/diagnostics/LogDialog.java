package com.github.tvbox.osc.diagnostics;

import android.app.Activity;
import android.app.AlertDialog;
import android.widget.Button;
import android.widget.Toast;

import com.github.tvbox.osc.server.ControlManager;

/** No device identifiers or secrets in the export. Authorization lasts only in this process. */
public final class LogDialog {
    private LogDialog() {}

    public static void show(Activity host) {
        AlertDialog dialog = new AlertDialog.Builder(host)
                .setTitle("性能日志")
                .setPositiveButton("允许下载", null)
                .setNegativeButton("暂停记录", null)
                .setNeutralButton("清空日志", null)
                .setMessage(" ")
                .create();
        dialog.show();
        Button access = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        Runnable update = new Runnable() {
            @Override public void run() {
                access.removeCallbacks(this);
                refresh(dialog, access);
                long remaining = PerformanceLog.remainingMs();
                if (remaining > 0) access.postDelayed(this, remaining + 1);
            }
        };
        dialog.setOnDismissListener(d -> access.removeCallbacks(update));
        update.run();
        access.setOnClickListener(v -> {
            // Bind to the operation shown, even when the timer expires while the app is asleep.
            PerformanceLog.allowDownload(Boolean.TRUE.equals(access.getTag()));
            update.run();
        });
        access.requestFocus();
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener(v -> {
            PerformanceLog.setEnabled(!PerformanceLog.enabled());
            update.run();
        });
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v ->
                new AlertDialog.Builder(host).setTitle("清空本机性能日志？")
                        .setMessage("已下载的文件不受影响。")
                        .setNegativeButton("取消", null)
                        .setPositiveButton("清空", (d, which) -> PerformanceLog.clear(
                                () -> toast(host, "已清空日志"), () -> toast(host, "清空失败")))
                        .show());
    }

    private static void refresh(AlertDialog dialog, Button access) {
        boolean open = PerformanceLog.downloadAllowed();
        boolean active = PerformanceLog.enabled();
        String url = ControlManager.get().getAddress(false);
        dialog.setMessage((active ? "正在记录" : "记录已暂停") + " · 最多 6 MiB · 不含片名和播放链接\n"
                + (open ? "下载已开放，授权满 15 分钟自动关闭" : "下载已关闭，请在可信局域网内允许下载")
                + "\n\n电脑浏览器打开 " + (url.isEmpty() ? "（服务未启动）" : url)
                + "\n选择「下载性能日志」，保存 JSONL 文件。\n开放期间同一局域网的其他设备也可读取。");
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setText(open ? "关闭下载" : "允许下载 15 分钟");
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setText(active ? "暂停记录" : "继续记录");
        access.setTag(!open);
    }

    private static void toast(Activity host, String text) {
        host.runOnUiThread(() -> Toast.makeText(host, text, Toast.LENGTH_SHORT).show());
    }
}
