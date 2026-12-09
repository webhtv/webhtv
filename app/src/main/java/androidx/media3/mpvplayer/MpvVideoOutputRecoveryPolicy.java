package androidx.media3.mpvplayer;

import java.util.Locale;

/** Detects missing initial video output, never infers progress from the playback clock. */
final class MpvVideoOutputRecoveryPolicy {
    enum Decision { NONE, NO_VIDEO_OUTPUT, DECODER_INIT_FAILED }

    private static final long OUTPUT_GRACE_MS = 8_000;
    private static final long FAILED_DECODER_GRACE_MS = 1_000;
    private long generation = -1;
    private long eligibleSinceMs = -1;
    private boolean submitted;
    private boolean decoderInitFailed;
    private boolean reported;

    void begin(long generation) {
        this.generation = generation;
        eligibleSinceMs = -1;
        submitted = decoderInitFailed = reported = false;
    }

    void noteSubmitted(long generation) {
        if (this.generation == generation) submitted = true;
    }

    void noteDecoderInitFailure(long generation) {
        if (this.generation == generation) decoderInitFailed = true;
    }

    boolean hasDecoderFailure(long generation) {
        return this.generation == generation && decoderInitFailed;
    }

    Decision evaluate(long generation, long nowMs, boolean ordinaryVideo,
                      boolean activelyPlaying, boolean alreadySoftware) {
        if (this.generation != generation || reported || submitted) return Decision.NONE;
        if (!ordinaryVideo || !activelyPlaying || alreadySoftware) {
            eligibleSinceMs = -1;
            return Decision.NONE;
        }
        if (eligibleSinceMs < 0 || nowMs < eligibleSinceMs) eligibleSinceMs = nowMs;
        long graceMs = decoderInitFailed ? FAILED_DECODER_GRACE_MS : OUTPUT_GRACE_MS;
        if (nowMs - eligibleSinceMs < graceMs) return Decision.NONE;
        reported = true;
        return decoderInitFailed ? Decision.DECODER_INIT_FAILED : Decision.NO_VIDEO_OUTPUT;
    }

    static String nativeSoftwareFallbackOption(String vo, String configuredFallback) {
        return "mediacodec_embed".equals(vo) ? "no" : configuredFallback;
    }

    static boolean isSoftwareMode(String configuredHwdec, boolean observedHwdecCurrent,
                                  String hwdecCurrent) {
        return "no".equals(configuredHwdec)
                || (observedHwdecCurrent && ("no".equals(hwdecCurrent) || "none".equals(hwdecCurrent)));
    }

    static boolean isMotionVideoTrack(String type, boolean albumArt, boolean image) {
        return "video".equals(type) && !albumArt && !image;
    }

    static boolean isExplicitVideoDisabled(String configChoice, String appChoice) {
        return "no".equalsIgnoreCase(configChoice) || "false".equalsIgnoreCase(configChoice)
                || "no".equalsIgnoreCase(appChoice) || "false".equalsIgnoreCase(appChoice);
    }

    static boolean isDecoderInitFailure(String prefix, String text) {
        if (prefix == null || text == null || !prefix.equals("vd")) return false;
        String lower = text.toLowerCase(Locale.ROOT);
        return lower.contains("failed to initialize a decoder for codec")
                || lower.contains("failed to initialize decoder for codec")
                || lower.contains("no decoders available");
    }
}
