package com.fongmi.android.tv.player.mpv;

/** Runtime evidence for the selected video only. Never infer decoding from a requested hwdec. */
public final class MpvDv5PlaybackPolicy {

    private Sample previous;
    private boolean fallingBehind;

    public static boolean isSoftwareProfile5(int profile, String hwdec, String decoder) {
        if (profile != 5) return false;
        // Some mpv builds clear hwdec-current rather than publishing "no".
        if (hwdec == null || hwdec.isEmpty()) return "hevc".equals(decoder);
        return "no".equals(hwdec) || "none".equals(hwdec);
    }

    public static boolean needsMapping(String vo, boolean hardRequested, boolean vulkan) {
        return hardRequested && !vulkan && "gpu".equals(vo);
    }

    public void reset() {
        previous = null;
        fallingBehind = false;
    }

    /** Two consecutive normal-speed telemetry windows. A fixed audio delay is not drift. */
    public boolean overloaded(int preparation, long interruption, long nowMs, long positionMs,
                              long dropped, double skewSeconds) {
        if (positionMs < 0 || dropped < 0 || !Double.isFinite(skewSeconds)) {
            reset();
            return false;
        }
        Sample last = previous;
        previous = new Sample(preparation, interruption, nowMs, positionMs, dropped, skewSeconds);
        boolean worse = last != null && previous.divergingFrom(last);
        boolean sustained = worse && fallingBehind;
        fallingBehind = worse;
        return sustained;
    }

    private record Sample(int preparation, long interruption, long time, long position,
                          long dropped, double skew) {
        boolean divergingFrom(Sample last) {
            long elapsed = time - last.time;
            long progress = position - last.position;
            // Nominal tick is 5 s. Reject stalls, jumps, timer bursts and stale counters.
            return preparation == last.preparation && interruption == last.interruption
                    && elapsed >= 3500 && elapsed <= 7500
                    && progress >= elapsed / 2 && progress <= elapsed * 3 / 2
                    && dropped - last.dropped >= 50 && Math.abs(skew) >= 1.5
                    && Math.abs(skew) - Math.abs(last.skew) >= 0.5
                    && skew * last.skew >= 0;
        }
    }
}
