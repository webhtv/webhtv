package androidx.media3.mpvplayer;

/** Associates a native clipping EOF with one ad boundary, never the real file end. */
final class MpvHlsAdBoundaryState {
    private static final long LAST_FRAME_TOLERANCE_MS = 250;

    private HlsAdTimeline.Range range;
    private long pendingTargetMs = -1;
    private long recentTargetMs = -1;
    private String committedUri;
    private HlsAdTimeline committedTimeline;

    void bindCommittedTimeline(String uri, HlsAdTimeline timeline) {
        committedUri = uri;
        committedTimeline = uri == null ? null : timeline;
    }

    HlsAdTimeline committedTimeline(String uri) {
        return uri != null && uri.equals(committedUri) ? committedTimeline : null;
    }

    boolean canYieldNativeEndEvents(boolean nativeClipOptionsActive) {
        return range == null && !pending() && recentTargetMs < 0 && !nativeClipOptionsActive;
    }

    HlsAdTimeline.Range nextNativeRange(HlsAdTimeline timeline, long positionMs, boolean queueOwnsEndEvents) {
        return queueOwnsEndEvents ? null : timeline.nextRange(positionMs);
    }

    HlsAdTimeline.Range range() {
        return range;
    }

    void arm(HlsAdTimeline.Range range) {
        this.range = range;
    }

    long consumeEof(long positionMs, boolean seeking) {
        if (range == null || seeking || pendingTargetMs >= 0
                || positionMs < Math.max(0, range.startMs() - LAST_FRAME_TOLERANCE_MS)
                || positionMs > range.startMs() + LAST_FRAME_TOLERANCE_MS) return -1;
        skipStarted(range.endMs());
        range = null;
        return pendingTargetMs;
    }

    void skipStarted(long targetMs) {
        pendingTargetMs = targetMs;
        recentTargetMs = targetMs;
    }

    boolean suppressesEof(long positionMs, long durationMs) {
        if (durationMs > 0 && positionMs >= Math.max(0, durationMs - LAST_FRAME_TOLERANCE_MS)) {
            return false;
        }
        if (pending()) return true;
        return recentTargetMs >= 0 && positionMs <= recentTargetMs + LAST_FRAME_TOLERANCE_MS;
    }

    void playbackPositionChanged(long positionMs) {
        if (!pending() && recentTargetMs >= 0
                && positionMs > recentTargetMs + LAST_FRAME_TOLERANCE_MS) recentTargetMs = -1;
    }

    boolean pending() {
        return pendingTargetMs >= 0;
    }

    void playbackRestarted(long positionMs) {
        if (pendingTargetMs >= 0 && Math.abs(positionMs - pendingTargetMs)
                <= MpvSeekPositionState.TARGET_TOLERANCE_MS) pendingTargetMs = -1;
    }

    void clear() {
        range = null;
        pendingTargetMs = -1;
        recentTargetMs = -1;
    }

    // libmpv print_rel_time returns absolute seconds via %g (six significant digits).
    // Match that exact echo, not a wider time tolerance that could erase a user edit.
    static boolean sameOptionValue(String applied, String current) {
        if (applied == null || current == null) return false;
        if (applied.equals(current)) return true;
        if (current.startsWith("+") || current.startsWith("-")) return false;
        try {
            double seconds = Double.parseDouble(applied);
            double observed = Double.parseDouble(current);
            if (!Double.isFinite(seconds) || !Double.isFinite(observed)) return false;
            return seconds == observed || new java.math.BigDecimal(seconds)
                    .round(new java.math.MathContext(6, java.math.RoundingMode.HALF_EVEN))
                    .doubleValue() == observed;
        } catch (NumberFormatException ignored) {
            return false;
        }
    }
}
