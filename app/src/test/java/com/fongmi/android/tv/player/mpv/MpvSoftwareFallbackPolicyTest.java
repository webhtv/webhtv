package com.fongmi.android.tv.player.mpv;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public final class MpvSoftwareFallbackPolicyTest {
    @Test public void competingDetectorsShareOneAttemptAndOneAutomaticRestore() {
        MpvSoftwareFallbackPolicy owner = new MpvSoftwareFallbackPolicy();
        MpvVideoOutputRecovery detector = new MpvVideoOutputRecovery();
        Object item = new Object();
        assertTrue(detector.claimDecoderFailure(item, true, false));
        assertTrue("terminal recovery claims the common budget", owner.claim());
        assertFalse("later P13 error cannot trigger a second rebuild", owner.claim());
        assertFalse(detector.shouldRecover(item, 10_000, true, false, 10_000, 0));
        assertTrue(owner.restoreHardwareForNewItem());
        assertFalse("automatic software ownership is consumed once", owner.restoreHardwareForNewItem());
        owner.beginItem();
        assertTrue(owner.claim());
        owner.manualSelection();
        assertFalse("manual selection must not rearm the same item", owner.claim());
        assertFalse("manual software selection survives the next item", owner.restoreHardwareForNewItem());
    }

    @Test public void failedSoftwareRetryDoesNotPermitAnotherAttemptUntilNewItem() {
        MpvSoftwareFallbackPolicy policy = new MpvSoftwareFallbackPolicy();
        assertTrue(policy.claim());
        assertFalse(policy.claim());
        policy.beginItem();
        assertTrue(policy.claim());
    }

    @Test public void nextItemRestoresOnlyAutomaticSoftwareMode() {
        MpvSoftwareFallbackPolicy policy = new MpvSoftwareFallbackPolicy();
        assertFalse(policy.restoreHardwareForNewItem());
        assertTrue(policy.claim());
        assertTrue(policy.restoreHardwareForNewItem());
        policy.beginItem();
        assertTrue(policy.claim());
        policy.manualSelection();
        assertFalse(policy.restoreHardwareForNewItem());
    }

    @Test public void prefersPendingInitialPositionOverUnstartedPlayerClock() {
        assertEquals(9_000L, MpvSoftwareFallbackPolicy.resumePositionMs(0, 9_000));
        assertEquals(6_300L, MpvSoftwareFallbackPolicy.resumePositionMs(6_300, -1));
        assertEquals(0L, MpvSoftwareFallbackPolicy.resumePositionMs(-1, -1));
    }
}
