package com.fongmi.android.tv.player.mpv;

/** One software recovery per playback item, independent of rebuild and error count. */
public final class MpvSoftwareFallbackPolicy {
    private boolean attempted;
    private boolean ownsSoftwareMode;

    public void beginItem() {
        attempted = false;
    }

    public boolean ownsSoftwareMode() {
        return ownsSoftwareMode;
    }

    public boolean restoreHardwareForNewItem() {
        boolean restore = ownsSoftwareMode;
        ownsSoftwareMode = false;
        return restore;
    }

    public void manualSelection() {
        ownsSoftwareMode = false;
    }

    public boolean claim() {
        if (attempted) return false;
        attempted = true;
        ownsSoftwareMode = true;
        return true;
    }

    public static long resumePositionMs(long currentPositionMs, long pendingInitialPositionMs) {
        return pendingInitialPositionMs >= 0
                ? pendingInitialPositionMs : Math.max(0, currentPositionMs);
    }
}
