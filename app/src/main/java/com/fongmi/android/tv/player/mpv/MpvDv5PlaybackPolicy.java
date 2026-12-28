package com.fongmi.android.tv.player.mpv;

/** Runtime evidence for the selected video only. Never infer decoding from a requested hwdec. */
public final class MpvDv5PlaybackPolicy {

    public enum Action { NONE, WARN_DROPS, STOP_DRIFT }

    private Sample previous;
    private boolean fallingBehind;
    private boolean droppingHeavily;
    private boolean warned;

    public static boolean isSoftwareProfile5(int profile, String hwdec, String decoder) {
        if (profile != 5) return false;
        // Some mpv builds clear hwdec-current rather than publishing "no".
        if (hwdec == null || hwdec.isEmpty()) return "hevc".equals(decoder);
        return "no".equals(hwdec) || "none".equals(hwdec);
    }

    public static boolean needsMapping(String vo, boolean hardRequested, boolean vulkan) {
        return hardRequested && !vulkan && "gpu".equals(vo);
    }

    /** Interruptions clear the windows, but only a new item gets another advisory. */
    public void beginItem() {
        reset();
        warned = false;
    }

    public void reset() {
        previous = null;
        fallingBehind = false;
        droppingHeavily = false;
    }

    public Action evaluate(int preparation, long interruption, long nowMs, long positionMs,
                           long dropped, double skewSeconds, float contentFps, double displayFps) {
        if (positionMs < 0 || dropped < 0 || !Double.isFinite(skewSeconds)) {
            reset();
            return Action.NONE;
        }
        Sample last = previous;
        Sample current = new Sample(preparation, interruption, nowMs, positionMs, dropped, skewSeconds, contentFps);
        previous = current;
        boolean eligible = last != null && current.continuesPlayback(last);
        boolean drift = eligible && current.divergingFrom(last);
        boolean drops = eligible && !warned && current.droppingHeavilyFrom(last, displayFps);
        boolean stop = drift && fallingBehind;
        boolean warn = drops && droppingHeavily;
        fallingBehind = drift;
        droppingHeavily = drops;
        if (stop) return Action.STOP_DRIFT;
        if (!warn) return Action.NONE;
        warned = true;
        return Action.WARN_DROPS;
    }

    private record Sample(int preparation, long interruption, long time, long position,
                          long dropped, double skew, float fps) {
        boolean continuesPlayback(Sample last) {
            long elapsed = time - last.time;
            long progress = position - last.position;
            // Nominal tick is 5 s. Reject stalls, jumps, timer bursts and stale counters.
            return preparation == last.preparation && interruption == last.interruption
                    && elapsed >= 3500 && elapsed <= 7500
                    && progress >= elapsed / 5 && progress <= elapsed * 3 / 2
                    && dropped - last.dropped >= 50;
        }

        boolean divergingFrom(Sample last) {
            // A saturated decoder can advance less than half a second per wall second.
            // Require stronger evidence there; a fixed delay or sign reversal is not drift.
            boolean slow = position - last.position < (time - last.time) / 2;
            double lag = Math.abs(skew);
            return skew * last.skew >= 0 && lag >= (slow ? 3.0 : 1.5)
                    && lag - Math.abs(last.skew) >= (slow ? 1.0 : 0.5);
        }

        boolean droppingHeavilyFrom(Sample last, double displayFps) {
            if (!Float.isFinite(fps) || fps <= 0 || !Float.isFinite(last.fps) || last.fps <= 0) return false;
            // Nominal rates are estimates: only advise, never stop on this signal. Exclude
            // cadence conversion (e.g. 60 fps on 24 Hz) before counting half the displayable frames.
            double source = Math.max(fps, last.fps);
            double displayable = Double.isFinite(displayFps) && displayFps > 0
                    ? Math.min(source, displayFps) : source;
            double lostPerSecond = (dropped - last.dropped) * 1000.0 / (time - last.time);
            return lostPerSecond >= source - displayable / 2;
        }
    }
}
