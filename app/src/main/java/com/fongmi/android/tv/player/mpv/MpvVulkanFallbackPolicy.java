package com.fongmi.android.tv.player.mpv;

/** Bounds ordinary Vulkan renderer recovery to one genuine video failure. */
public final class MpvVulkanFallbackPolicy {
    private MpvVulkanFallbackPolicy() {
    }
    public static boolean shouldFallback(boolean actuallyVulkan, boolean alreadyFellBack,
                                         boolean videoOutputFailure, boolean firstFrameTimeout,
                                         boolean hasFirstFrame, boolean androidFel) {
        return actuallyVulkan && !alreadyFellBack && !androidFel
                && (videoOutputFailure || firstFrameTimeout && !hasFirstFrame);
    }
}
