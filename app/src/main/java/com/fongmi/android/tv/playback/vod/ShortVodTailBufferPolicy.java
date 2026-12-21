package com.fongmi.android.tv.playback.vod;

public final class ShortVodTailBufferPolicy {
    public record Permit(Object owner, Object item, Object session, long sampledAtMs) {
        public boolean matches(Object currentOwner, Object currentItem, Object currentSession, long nowMs) {
            return owner != null && item != null && session != null
                    && owner == currentOwner && item == currentItem && session.equals(currentSession)
                    && sampledAtMs >= 0 && nowMs >= sampledAtMs && nowMs - sampledAtMs <= 2_500;
        }
    }

    private ShortVodTailBufferPolicy() {
    }

    public static long targetDurationMs(boolean eligible, long durationMs, long positionMs) {
        if (!eligible || durationMs <= 0 || durationMs > 180_000
                || positionMs < 0 || positionMs >= durationMs) return 0;
        return durationMs - positionMs;
    }
}
