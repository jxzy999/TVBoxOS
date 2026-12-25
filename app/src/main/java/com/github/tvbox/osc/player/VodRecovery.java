package com.github.tvbox.osc.player;

/** 同一次中断最多刷新两次播放地址。仅重新进入 READY 不代表已经恢复。 */
public final class VodRecovery {
    private static final long STABLE_PROGRESS_MS = 30_000;
    private int attempts;
    private long lastPosition;

    public boolean isRetrying() {
        return attempts > 0;
    }

    /** 返回重试等待时间，负数表示停止。切集、手动重播时由调用者清空。 */
    public long nextDelayMs(long position) {
        if (position - lastPosition >= STABLE_PROGRESS_MS) reset();
        if (attempts >= 2) return -1;
        lastPosition = position;
        return ++attempts == 1 ? 750 : 2_000;
    }

    public void reset() {
        attempts = 0;
        lastPosition = 0;
    }
}
