package com.fongmi.android.tv.player.exo;

import android.content.Context;
import android.hardware.display.DisplayManager;
import android.os.Build;
import android.view.Display;

import androidx.annotation.Nullable;
import androidx.media3.common.C;
import androidx.media3.common.ColorInfo;
import androidx.media3.common.Format;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.exoplayer.mediacodec.MediaCodecInfo;
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * API 23/24/27-safe Dolby Vision capability and decoder-selection policy.
 *
 * <p>Uses numeric profile bitmasks and HDR type constants instead of high-API SDK fields so
 * policy evaluation never throws {@code NoSuchFieldError} on older Android versions.</p>
 *
 * <p>Implements:</p>
 * <ul>
 *   <li>{@code androidx/media#3486} guard: prevents non-Profile-7 Dolby Vision decoders (such
 *       as Profile 5-only decoders) from claiming Profile 7 streams, and checks HEVC base-layer
 *       backward compatibility (rejecting IPTPQc2 full-range streams).</li>
 *   <li>Guarded hidden DV8 hardware decoder recovery for TV boxes (e.g., Amlogic) that expose a
 *       working hardware {@code video/dolby-vision} decoder on a DV display without advertising
 *       Profile 8 ({@code 0x100}) in {@code profileLevels}.</li>
 * </ul>
 */
@UnstableApi
public final class DolbyVisionCapabilityPolicy {

    /** Raw MIME string usable on API 23+ without MediaFormat.MIMETYPE_VIDEO_DOLBY_VISION (API 24). */
    public static final String MIME_DOLBY_VISION = "video/dolby-vision";

    // Numeric Android constants: safe to use even on API levels predating the profile.
    private static final int PROFILE_DVHE_STN = 0x20; // P5
    public static final int PROFILE_DVHE_DTB = 0x80; // P7
    private static final int PROFILE_DVHE_ST = 0x100; // P8
    private static final int HDR_TYPE_DOLBY_VISION = 1;
    private static final int MIN_PLATFORM_DOVI_API = 24;

    public enum DisplaySupport {
        UNKNOWN,
        SUPPORTED,
        UNSUPPORTED
    }

    private DolbyVisionCapabilityPolicy() {
    }

    public static boolean isPlatformDolbyVisionAvailable(int sdkInt) {
        return sdkInt >= MIN_PLATFORM_DOVI_API;
    }

    public static int parseDolbyVisionProfile(@Nullable Format format) {
        if (format == null || !MIME_DOLBY_VISION.equals(format.sampleMimeType)
                || format.codecs == null) {
            return 0;
        }
        return parseDolbyVisionProfileCode(format.codecs);
    }

    public static int parseDolbyVisionProfileCode(@Nullable String codecs) {
        if (codecs == null) return 0;
        String first = codecs.trim().toLowerCase(Locale.US);
        int comma = first.indexOf(',');
        if (comma >= 0) first = first.substring(0, comma).trim();
        if (!(first.startsWith("dvhe.") || first.startsWith("dvh1.")
                || first.startsWith("dvav.") || first.startsWith("dva1.")
                || first.startsWith("dav1."))) {
            return 0;
        }
        int end = first.indexOf('.', 5);
        String profileStr = end < 0 ? first.substring(5) : first.substring(5, end);
        try {
            int profile = Integer.parseInt(profileStr);
            return Math.max(0, profile);
        } catch (NumberFormatException ignored) {
            return 0;
        }
    }

    public static boolean isDolbyVisionProfile7(@Nullable Format format) {
        return parseDolbyVisionProfile(format) == 7;
    }

    public static boolean isDolbyVisionProfile8(@Nullable Format format) {
        return parseDolbyVisionProfile(format) == 8;
    }

    static int parseDolbyVisionLevelMask(@Nullable String codecs) {
        if (codecs == null) return 0;
        String first = codecs.split(",", 2)[0].trim();
        int dot = first.indexOf('.', 5);
        if (dot < 0 || dot + 3 != first.length() || parseDolbyVisionProfileCode(first) == 0) {
            return 0;
        }
        int tens = Character.digit(first.charAt(dot + 1), 10);
        int units = Character.digit(first.charAt(dot + 2), 10);
        if (tens < 0 || units < 0) return 0;
        int level = tens * 10 + units;
        return level >= 1 && level <= 13 ? 1 << (level - 1) : 0;
    }

    /**
     * Checks whether a Dolby Vision Profile 7 stream is backward-compatible with an H.265/HEVC
     * base-layer decoder (matching {@code androidx/media@23f30658c9cf978cd148006e1b274c7e7f06a8a7}).
     *
     * <p>Profile 7 with IPTPQc2 base layer (cross-compatibility ID 0) signals full range with
     * PQ or unspecified transfer and must not fall back to raw HEVC.</p>
     */
    public static boolean isBackwardCompatibleProfile7(@Nullable Format format) {
        if (!isDolbyVisionProfile7(format) || format == null) return false;
        ColorInfo colorInfo = format.colorInfo;
        if (colorInfo != null
                && colorInfo.colorRange == C.COLOR_RANGE_FULL
                && (colorInfo.colorTransfer == C.COLOR_TRANSFER_ST2084
                        || colorInfo.colorTransfer == Format.NO_VALUE)) {
            return false;
        }
        return true;
    }

    public static DisplaySupport inspectDisplayDolbyVisionSupport(@Nullable Context context) {
        return inspectDisplayDolbyVisionSupport(context, Build.VERSION.SDK_INT);
    }

    static DisplaySupport inspectDisplayDolbyVisionSupport(@Nullable Context context, int sdkInt) {
        if (!isPlatformDolbyVisionAvailable(sdkInt)) return DisplaySupport.UNSUPPORTED;
        if (context == null) return DisplaySupport.UNKNOWN;
        try {
            DisplayManager manager = (DisplayManager) context.getSystemService(Context.DISPLAY_SERVICE);
            if (manager == null) return DisplaySupport.UNKNOWN;
            Display display = manager.getDisplay(Display.DEFAULT_DISPLAY);
            if (display == null) return DisplaySupport.UNKNOWN;
            Display.HdrCapabilities hdrCaps = display.getHdrCapabilities();
            if (hdrCaps == null) return DisplaySupport.UNKNOWN;
            int[] types = hdrCaps.getSupportedHdrTypes();
            if (types == null) return DisplaySupport.UNKNOWN;
            for (int type : types) {
                if (type == HDR_TYPE_DOLBY_VISION) return DisplaySupport.SUPPORTED;
            }
            return DisplaySupport.UNSUPPORTED;
        } catch (Throwable ignored) {
            return DisplaySupport.UNKNOWN;
        }
    }

    public static boolean advertisesProfileMask(MediaCodecInfo info, int profileMask) {
        if (info == null || profileMask == 0) return false;
        android.media.MediaCodecInfo.CodecProfileLevel[] levels = info.getProfileLevels();
        if (levels == null || levels.length == 0) return false;
        for (android.media.MediaCodecInfo.CodecProfileLevel level : levels) {
            if (level == null) continue;
            if (level.profile == profileMask || (level.profile & profileMask) != 0) {
                return true;
            }
        }
        return false;
    }

    private static boolean onlyProfile5(MediaCodecInfo info) {
        int profiles = 0;
        for (android.media.MediaCodecInfo.CodecProfileLevel entry : info.getProfileLevels()) {
            if (entry != null) profiles |= entry.profile;
        }
        return profiles == PROFILE_DVHE_STN;
    }

    // Media3 uses a private static query in supportsFormat. Scope the selector itself so the
    // initial query and actual decoder creation get exactly the same secure/tunneling filters.
    static MediaCodecSelector selectorForFormat(MediaCodecSelector delegate, Format format) {
        int profile = parseDolbyVisionProfile(format);
        if (profile != 7 && profile != 8) return delegate;
        return (mimeType, secure, tunneling) -> {
            List<MediaCodecInfo> infos = delegate.getDecoderInfos(mimeType, secure, tunneling);
            if (!MIME_DOLBY_VISION.equalsIgnoreCase(mimeType)) return infos;
            List<MediaCodecInfo> filtered = new ArrayList<>(infos.size());
            for (MediaCodecInfo info : infos) {
                if (info == null || !MIME_DOLBY_VISION.equalsIgnoreCase(info.mimeType)) continue;
                if (profile == 7 ? advertisesProfileMask(info, PROFILE_DVHE_DTB) : !onlyProfile5(info)) {
                    filtered.add(info);
                }
            }
            return filtered;
        };
    }

    // Only the missing P8 profile may be relaxed. In particular, a known level ceiling, a
    // rejected explicit P8 capability or an unknown picture size must never be overridden.
    static boolean isHiddenDv8HardwareCandidate(MediaCodecInfo info, Format format) {
        if (info == null || !MIME_DOLBY_VISION.equalsIgnoreCase(info.mimeType)
                || !info.hardwareAccelerated || info.softwareOnly || info.capabilities == null
                || !isDolbyVisionProfile8(format) || format.width <= 0 || format.height <= 0
                || format.drmInitData != null || format.cryptoType != C.CRYPTO_TYPE_NONE
                || onlyProfile5(info) || advertisesProfileMask(info, PROFILE_DVHE_ST)) return false;
        int required = parseDolbyVisionLevelMask(format.codecs);
        if (required == 0) return false;
        int ceiling = 0;
        for (android.media.MediaCodecInfo.CodecProfileLevel entry : info.getProfileLevels()) {
            if (entry != null) ceiling = Math.max(ceiling, entry.level);
        }
        if (ceiling != 0 && ceiling < required) return false;
        try {
            var caps = info.capabilities.getVideoCapabilities();
            int bitrate = Math.max(format.peakBitrate, format.averageBitrate);
            return caps != null && (bitrate <= 0 || caps.getBitrateRange().contains(bitrate))
                    && info.isVideoSizeAndRateSupportedV21(format.width, format.height, format.frameRate);
        } catch (RuntimeException invalidCapabilities) {
            return false;
        }
    }

    static List<MediaCodecInfo> promoteHiddenDv8(@Nullable Context context, Format format,
            List<MediaCodecInfo> candidates, boolean activeConversion, DisplaySupport display) {
        if (!activeConversion || display != DisplaySupport.SUPPORTED
                || !DolbyVisionP81ExtractorsFactory.isConvertedP81(format)) return candidates;
        for (MediaCodecInfo info : candidates) {
            if (MIME_DOLBY_VISION.equalsIgnoreCase(info.mimeType)
                    && info.isFormatSupported(context, format)) return candidates;
        }
        // Reorder only already-selected candidates; never requery past a runtime exclusion.
        List<MediaCodecInfo> promoted = new ArrayList<>();
        for (MediaCodecInfo info : candidates) {
            if (isHiddenDv8HardwareCandidate(info, format)) promoted.add(info);
        }
        if (promoted.isEmpty()) return candidates;
        for (MediaCodecInfo info : candidates) {
            if (!promoted.contains(info)) promoted.add(info);
        }
        return promoted;
    }
}
