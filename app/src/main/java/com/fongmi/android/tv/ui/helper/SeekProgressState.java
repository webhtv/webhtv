package com.fongmi.android.tv.ui.helper;

public final class SeekProgressState {
    public static final long SHOW_DELAY_MS = 200;
    private long generation;
    private long startedAtMs;
    private boolean pending;
    private boolean sawBuffering;

    public long begin(long nowMs, boolean buffering) {
        generation++;
        startedAtMs = nowMs;
        pending = true;
        sawBuffering = buffering;
        return generation;
    }

    public boolean update(long request, boolean buffering, boolean ready, boolean terminal) {
        if (!pending || request != generation) return false;
        sawBuffering |= buffering;
        if (!terminal && !(sawBuffering && ready)) return false;
        pending = false;
        return true;
    }

    public boolean shouldShow(long request, long nowMs) {
        return pending && request == generation && nowMs - startedAtMs >= SHOW_DELAY_MS;
    }

    public boolean isPending() {
        return pending;
    }

    public void cancel() {
        generation++;
        pending = false;
        sawBuffering = false;
    }
}
