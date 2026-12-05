package com.fongmi.android.tv.player.mpv;

/** One explicit software retry for a video input that never produces a frame. */
public final class MpvVideoOutputRecovery {
    private static final long CONFIRM_MS = 5_000;
    private Object media;
    private long missingSince = -1;
    private long previousTime = -1;
    private long previousPosition = -1;
    private long interruption = -1;
    private boolean attempted;
    private boolean rendered;

    public boolean shouldRecover(Object media, long now, boolean eligible, boolean frameSubmitted,
            long positionMs, long interruption) {
        if (media == null) { clear(); return false; }
        if (this.media != media) { clear(); this.media = media; }
        boolean advancing = previousPosition >= 0 && positionMs > previousPosition;
        if (now < 0 || previousTime > now || this.interruption != interruption || !advancing)
            missingSince = -1;
        previousTime = now;
        previousPosition = positionMs;
        this.interruption = interruption;
        rendered |= frameSubmitted;
        if (!eligible || rendered || attempted || now < 0 || positionMs < 0) {
            missingSince = -1;
            return false;
        }
        if (missingSince < 0) missingSince = now;
        if (now - missingSince < CONFIRM_MS || !advancing) return false;
        attempted = true;
        return true;
    }

    public boolean claimDecoderFailure(Object media, boolean eligible, boolean frameSubmitted) {
        if (media == null) return false;
        if (this.media != media) { clear(); this.media = media; }
        rendered |= frameSubmitted;
        if (!eligible || rendered || attempted) return false;
        attempted = true;
        missingSince = -1;
        return true;
    }

    public void clear() {
        media = null;
        missingSince = previousTime = previousPosition = interruption = -1;
        attempted = rendered = false;
    }
}
