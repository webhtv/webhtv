package com.fongmi.android.tv.player.mpv;

import org.junit.Test;
import static org.junit.Assert.*;

public class MpvVulkanFallbackPolicyTest {
    @Test public void manualAndAutomaticVulkanOutputFailureCanFallBack() {
        assertTrue(MpvVulkanFallbackPolicy.shouldFallback(true,false,true,false,false,false));
        assertTrue(MpvVulkanFallbackPolicy.shouldFallback(true,false,true,false,true,false));
    }
    @Test public void firstFrameTimeoutCanFallBackButNetworkBufferingCannot() {
        assertTrue(MpvVulkanFallbackPolicy.shouldFallback(true,false,false,true,false,false));
        assertFalse(MpvVulkanFallbackPolicy.shouldFallback(true,false,false,true,true,false));
        assertFalse(MpvVulkanFallbackPolicy.shouldFallback(true,false,false,false,false,false));
    }
    @Test public void explicitFelRecoveryRemainsOnItsExistingStrictPath() {
        assertFalse(MpvVulkanFallbackPolicy.shouldFallback(true,false,true,false,false,true));
        assertFalse(MpvVulkanFallbackPolicy.shouldFallback(true,false,false,true,false,true));
    }
    @Test public void automaticFelRetainsExistingOpenGlRecovery() {
        assertTrue(MpvVulkanFallbackPolicy.shouldFallback(true,false,true,false,false,false));
    }
    @Test public void openglAndAlreadyRecoveredItemNeverRetry() {
        assertFalse(MpvVulkanFallbackPolicy.shouldFallback(false,false,true,true,false,false));
        assertFalse(MpvVulkanFallbackPolicy.shouldFallback(true,true,true,true,false,false));
    }
}
