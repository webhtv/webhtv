package androidx.media3.mpvplayer;

final class MpvSurfaceTeardownPolicy {

    private volatile boolean terminalReleaseRequested;

    boolean shouldResetVideoOutputOnSurfaceLoss(String videoOutput) {
        return "gpu-next".equals(videoOutput);
    }

    boolean requestTerminalRelease() {
        if (terminalReleaseRequested) return false;
        terminalReleaseRequested = true;
        return true;
    }

    void beginNewMedia() {
        terminalReleaseRequested = false;
    }

    boolean shouldBindSurface() {
        return !terminalReleaseRequested;
    }

    boolean shouldDetachSurface() {
        return !terminalReleaseRequested;
    }
}
