package com.fongmi.android.tv.player;

import com.fongmi.android.tv.Constant;
import com.fongmi.android.tv.db.AppDatabase;

public final class PlaybackStartupPolicy {

    private static final long NETWORK_VOD_PREPARE_MS = 60_000L;

    // VideoActivity uses a site/episode/config history key. LiveActivity uses the stream URL.
    static boolean isVodRequest(String key) {
        if (key == null) return false;
        int first = key.indexOf(AppDatabase.SYMBOL);
        return first > 0 && first < key.lastIndexOf(AppDatabase.SYMBOL);
    }

    // Apply per prepare, including an automatic decoder retry, not to shared I/O or subtitle timers.
    static long prepareTimeoutMs(long requestedMs, boolean ordinaryVod, String scheme) {
        if (requestedMs != Constant.TIMEOUT_PLAY || !ordinaryVod) return requestedMs;
        return "http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme)
                ? NETWORK_VOD_PREPARE_MS : requestedMs;
    }

    private PlaybackStartupPolicy() {
    }

    public static Completion resolve(boolean ready, boolean hasVideoFrameEvidence, boolean hasVideo, boolean hasAudio) {
        if (!ready) return Completion.NONE;
        if (hasVideo && hasVideoFrameEvidence) return Completion.FIRST_FRAME;
        if (!hasVideo && hasAudio) return Completion.AUDIO_PLAYABLE;
        return Completion.NONE;
    }

    public enum Completion {
        NONE,
        FIRST_FRAME,
        AUDIO_PLAYABLE
    }
}
