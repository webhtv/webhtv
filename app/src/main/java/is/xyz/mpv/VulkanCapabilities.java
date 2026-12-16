package is.xyz.mpv;

/** Conservative, cached per-process view of the independent Vulkan probe. */
public final class VulkanCapabilities {
    public static final int FLAG_ORDINARY_RENDER = 1;
    public static final int FLAG_MEDIACODEC_IMPORT = 1 << 1;
    private static final int VULKAN_1_3 = 0x00403000;
    private static final int PLATFORM_VULKAN_1_3_API = 33;
    private static final VulkanCapabilities UNSUPPORTED = new VulkanCapabilities(0, 0, 0, 1, false);
    private static volatile VulkanCapabilities cached;
    private final int loaderVersion, deviceVersion, failureReason, effectiveVersion;
    private final boolean ordinaryCandidate, mediaCodecCandidate;

    private VulkanCapabilities(int loaderVersion, int deviceVersion, int flags, int failureReason,
                               boolean platformAllowed) {
        this.loaderVersion = loaderVersion;
        this.deviceVersion = deviceVersion;
        this.failureReason = failureReason;
        int platformVersion = VULKAN_1_3;
        // Existing mpv has no max_api_version option: do not advertise a cap it will ignore.
        effectiveVersion = Math.min(platformVersion | 0xfff, Math.min(loaderVersion, deviceVersion));
        boolean validVersions = isOnePointTwoOrNewer(loaderVersion)
                && isOnePointTwoOrNewer(deviceVersion)
                && (deviceVersion & ~0xfff) == (loaderVersion & ~0xfff)
                && (loaderVersion & ~0xfff) <= platformVersion
                && (deviceVersion & ~0xfff) <= platformVersion;
        ordinaryCandidate = failureReason == 0 && platformAllowed && validVersions
                && (flags & FLAG_ORDINARY_RENDER) != 0;
        mediaCodecCandidate = ordinaryCandidate && (flags & FLAG_MEDIACODEC_IMPORT) != 0;
    }

    public static VulkanCapabilities probe(int sdkInt) {
        if (sdkInt < PLATFORM_VULKAN_1_3_API) return UNSUPPORTED;
        VulkanCapabilities result = cached;
        if (result != null) return result;
        synchronized (VulkanCapabilities.class) {
            result = cached;
            if (result != null) return result;
            try {
                NativeLibrary.load();
                result = fromNative(sdkInt, probeNative());
            } catch (Throwable error) {
                result = new VulkanCapabilities(0, 0, 0, 2, false);
            }
            cached = result;
            return result;
        }
    }

    static VulkanCapabilities fromNative(int sdkInt, int[] raw) {
        if (sdkInt < PLATFORM_VULKAN_1_3_API || raw == null || raw.length != 4) return UNSUPPORTED;
        int flags = raw[2], reason = raw[3];
        if (reason < 0 || (flags & ~(FLAG_ORDINARY_RENDER | FLAG_MEDIACODEC_IMPORT)) != 0) {
            return UNSUPPORTED;
        }
        return new VulkanCapabilities(raw[0], raw[1], flags, reason, true);
    }

    public static boolean isOnePointTwoOrNewer(int version) {
        int variant = version >>> 29;
        int major = (version >>> 22) & 0x7f;
        int minor = (version >>> 12) & 0x3ff;
        return variant == 0 && (major > 1 || major == 1 && minor >= 2);
    }

    public boolean supports(boolean hardwareDecode) {
        return ordinaryCandidate && (!hardwareDecode || mediaCodecCandidate);
    }
    public int loaderVersion() { return loaderVersion; }
    public int deviceVersion() { return deviceVersion; }
    public int effectiveVersion() { return effectiveVersion; }
    public int failureReason() { return failureReason; }
    public boolean ordinaryCandidate() { return ordinaryCandidate; }
    public boolean mediaCodecCandidate() { return mediaCodecCandidate; }
    public String diagnostic() {
        return "loader=" + formatVersion(loaderVersion) + " device=" + formatVersion(deviceVersion)
                + " effective=" + formatVersion(effectiveVersion) + " ordinary=" + ordinaryCandidate
                + " mediacodec=" + mediaCodecCandidate + " reason=" + failureReason;
    }
    private static String formatVersion(int value) {
        return ((value >>> 22) & 0x7f) + "." + ((value >>> 12) & 0x3ff) + "." + (value & 0xfff);
    }
    private static final class NativeLibrary {
        static { System.loadLibrary("mpv_vulkan_probe"); }
        static void load() { }
    }
    private static native int[] probeNative();
}
