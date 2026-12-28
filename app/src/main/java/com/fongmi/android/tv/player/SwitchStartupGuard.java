package com.fongmi.android.tv.player;

/** Main-thread, monotonic deadlines for one explicit VOD engine change. */
final class SwitchStartupGuard {
    private static final long SEGMENT_WINDOW_MS = 8_000;
    private static final long DECODE_WINDOW_MS = 5_000;
    private static final long MAX_EXTRA_MS = 10_000;

    private final long hardStop;
    private long deadline;
    private boolean receivedMedia;
    private boolean active = true;

    static boolean eligible(boolean armed, boolean live, String scheme) {
        return armed && !live && ("https".equalsIgnoreCase(scheme) || "http".equalsIgnoreCase(scheme));
    }

    SwitchStartupGuard(long now, long timeout) {
        deadline = now + timeout;
        hardStop = deadline + MAX_EXTRA_MS;
    }

    void manifest(long now, long bytes) {
        if (!receivedMedia) advance(now, bytes, SEGMENT_WINDOW_MS);
    }

    void media(long now, long bytes) {
        if (!receivedMedia && advance(now, bytes, DECODE_WINDOW_MS)) receivedMedia = true;
    }

    private boolean advance(long now, long bytes, long window) {
        if (!active || bytes <= 0 || now > deadline) return false;
        deadline = Math.min(hardStop, Math.max(deadline, now + window));
        return true;
    }

    long remaining(long now) {
        return active ? Math.max(0, deadline - now) : 0;
    }

    boolean takeRetry(boolean allowed) {
        boolean retry = active && allowed;
        cancel();
        return retry;
    }

    void cancel() {
        active = false;
    }
}
