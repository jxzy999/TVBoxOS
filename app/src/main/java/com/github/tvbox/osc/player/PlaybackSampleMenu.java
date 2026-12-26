package com.github.tvbox.osc.player;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.github.tvbox.osc.diagnostics.PerformanceLog;

/** TV firmware may render only the title of AlertDialog.setItems(). Draw every row ourselves. */
final class PlaybackSampleMenu extends Dialog {
    private final TextView[] rows = new TextView[PlaybackSample.values().length + 1];
    private final float scale;
    private int selected;
    private int pressedKey = KeyEvent.KEYCODE_UNKNOWN;

    PlaybackSampleMenu(Activity host, int initial) {
        super(host, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        setOwnerActivity(host);
        // Fit every option into the visible area, irrespective of the vendor's Android density.
        DisplayMetrics screen = host.getResources().getDisplayMetrics();
        scale = Math.min(screen.widthPixels / 500f, screen.heightPixels / 360f);
        LinearLayout menu = new LinearLayout(getContext());
        menu.setOrientation(LinearLayout.VERTICAL);
        menu.setGravity(Gravity.CENTER);
        menu.setBackgroundColor(0xff0b1626);
        setContentView(menu);

        TextView heading = label("内置测试片", 22, 0xffffffff);
        heading.setTypeface(Typeface.DEFAULT_BOLD);
        menu.addView(heading, px(416), px(33));
        menu.addView(label("每段 24 秒  ·  静音  ·  " +
                (PerformanceLog.enabled() ? "正在记录性能" : "性能日志已暂停"), 14, 0xffc3d2e5),
                px(416), px(24));

        PlaybackSample[] samples = PlaybackSample.values();
        for (int i = 0; i < rows.length; i++) {
            int position = i;
            TextView row = label(i == 0 ? "连续测试全部四段（约 2 分钟）" : samples[i - 1].label,
                    17, 0xffffffff);
            rows[i] = row;
            row.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            row.setPadding(px(18), 0, px(12), 0);
            row.setFocusable(true);
            row.setOnFocusChangeListener((view, focused) -> {
                if (focused) highlight(position);
            });
            row.setOnClickListener(view -> {
                if (!isShowing() || host.isFinishing() || host.isDestroyed()) return;
                dismiss();
                PlaybackCheck.start(host, position);
            });
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(px(416), px(40));
            params.topMargin = px(6);
            menu.addView(row, params);
        }
        menu.addView(label("上下选择     确认播放     返回退出", 14, 0xffc3d2e5), px(416), px(36));
        highlight(initial);
        setOnShowListener(dialog -> rows[initial].requestFocusFromTouch());
        View decor = host.getWindow().getDecorView();
        View.OnAttachStateChangeListener listener = new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View view) {}
            @Override public void onViewDetachedFromWindow(View view) { dismiss(); }
        };
        decor.addOnAttachStateChangeListener(listener);
        setOnDismissListener(dialog -> decor.removeOnAttachStateChangeListener(listener));
    }

    private int px(int units) {
        return Math.round(units * scale);
    }

    private TextView label(String text, int size, int color) {
        TextView view = new TextView(getContext());
        view.setSingleLine();
        view.setText(text);
        view.setGravity(Gravity.CENTER);
        view.setTextSize(TypedValue.COMPLEX_UNIT_PX, px(size));
        view.setTextColor(color);
        return view;
    }

    private void highlight(int position) {
        selected = position;
        for (int i = 0; i < rows.length; i++) {
            boolean active = i == selected;
            GradientDrawable background = new GradientDrawable();
            background.setCornerRadius(px(6));
            background.setColor(active ? 0xffffd361 : 0xff243853);
            rows[i].setBackground(background);
            rows[i].setTextColor(active ? 0xff101b2e : 0xffffffff);
            rows[i].setTypeface(active ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            rows[i].setSelected(active);
        }
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        int key = event.getKeyCode();
        switch (key) {
            case KeyEvent.KEYCODE_DPAD_UP:
            case KeyEvent.KEYCODE_DPAD_LEFT:
            case KeyEvent.KEYCODE_DPAD_DOWN:
            case KeyEvent.KEYCODE_DPAD_RIGHT:
                if (event.getAction() == KeyEvent.ACTION_DOWN) {
                    pressedKey = KeyEvent.KEYCODE_UNKNOWN;
                    int step = key == KeyEvent.KEYCODE_DPAD_UP || key == KeyEvent.KEYCODE_DPAD_LEFT ? -1 : 1;
                    int next = Math.max(0, Math.min(rows.length - 1, selected + step));
                    rows[next].requestFocusFromTouch();
                }
                return true;
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_NUMPAD_ENTER:
            case KeyEvent.KEYCODE_BUTTON_A:
            case KeyEvent.KEYCODE_MEDIA_PLAY:
            case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE:
                // Ignore repeats and a stray key-up from the dialog that opened us.
                if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                    pressedKey = key;
                } else if (event.getAction() == KeyEvent.ACTION_UP && pressedKey == key) {
                    pressedKey = KeyEvent.KEYCODE_UNKNOWN;
                    if (!event.isCanceled()) rows[selected].performClick();
                }
                return true;
            default:
                return super.dispatchKeyEvent(event);
        }
    }
}
