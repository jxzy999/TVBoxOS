package com.github.tvbox.osc.player;

public final class VodRecoveryTest {
    public static void main(String[] args) {
        VodRecovery recovery = new VodRecovery();
        assert !recovery.isRetrying();
        assert recovery.nextDelayMs(155_990) == 750;
        assert recovery.isRetrying();
        // Repreparing the same bad segment, even with a brief READY, must end.
        assert recovery.nextDelayMs(156_000) == 2_000;
        assert recovery.nextDelayMs(156_100) < 0;
        assert recovery.nextDelayMs(157_000) < 0;
        // A later interruption is independent after the stream really advances.
        assert recovery.nextDelayMs(191_000) == 750;
        assert recovery.nextDelayMs(191_000) == 2_000;
        assert recovery.nextDelayMs(0) < 0;
        // Switching episodes and explicit user retries start a new budget.
        recovery.reset();
        assert !recovery.isRetrying();
        assert recovery.nextDelayMs(0) == 750;
        assert recovery.nextDelayMs(0) == 2_000;
        assert recovery.nextDelayMs(0) < 0;
        System.out.println("PASS VOD interruption limits, progress and manual reset");
    }
}
