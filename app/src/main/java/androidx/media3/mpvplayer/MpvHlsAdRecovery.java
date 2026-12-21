package androidx.media3.mpvplayer;

/** One main-thread transaction, scoped to one media item and at most one replacement file. */
final class MpvHlsAdRecovery {
    private enum Phase { WATCH_SEEK, SKIPPING, WAIT_START, WAIT_LOADED, REOPENED }
    private static final long MIN_PROGRESS_MS = 250;
    private static final long WATCH_CONFIRM_PROGRESS_MS = 1_500;

    final long targetMs;
    private long generation;
    private Phase phase;
    private long restartNanos;
    private long landedMs = -1;

    MpvHlsAdRecovery(long generation, long targetMs, boolean manual) {
        this.generation = generation;
        this.targetMs = targetMs;
        phase = manual ? Phase.WATCH_SEEK : Phase.SKIPPING;
    }

    boolean watching() {
        return phase == Phase.WATCH_SEEK;
    }

    boolean waitingForStart() {
        return phase == Phase.WAIT_START;
    }

    boolean awaitingLoadedFile() {
        return phase == Phase.WAIT_START || phase == Phase.WAIT_LOADED;
    }

    boolean reserveReload() {
        if (phase == Phase.WAIT_START || phase == Phase.WAIT_LOADED || phase == Phase.REOPENED) return false;
        phase = Phase.WAIT_START;
        restartNanos = 0;
        landedMs = -1;
        return true;
    }

    boolean startFile(long file) {
        if (!waitingForStart() || file != generation + 1) return false;
        generation = file;
        phase = Phase.WAIT_LOADED;
        return true;
    }

    boolean fileLoaded(long file) {
        if (phase != Phase.WAIT_LOADED || file != generation) return false;
        phase = Phase.REOPENED;
        return true;
    }

    void restarted(long file, long receivedNanos) {
        if (awaitingLoadedFile() || file != generation) return;
        restartNanos = receivedNanos;
        landedMs = -1;
    }

    // Only native samples captured AFTER restart count. The adapter pre-fills its position
    // with the requested target, and coalesced pre-seek updates can arrive much later.
    boolean confirms(long file, long receivedNanos, long positionMs, boolean playing) {
        if (awaitingLoadedFile() || file != generation || restartNanos == 0
                || receivedNanos < restartNanos || positionMs < 0) return false;
        if (landedMs < 0) {
            if (Math.abs(positionMs - targetMs) > MpvSeekPositionState.TARGET_TOLERANCE_MS) return false;
            landedMs = positionMs;
        }
        if (watching()) {
            return playing && positionMs - landedMs >= WATCH_CONFIRM_PROGRESS_MS;
        }
        return !playing || positionMs - landedMs >= MIN_PROGRESS_MS && positionMs > targetMs + MIN_PROGRESS_MS;
    }
}
