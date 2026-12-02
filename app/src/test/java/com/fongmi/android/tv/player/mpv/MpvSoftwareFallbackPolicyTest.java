package com.fongmi.android.tv.player.mpv;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public final class MpvSoftwareFallbackPolicyTest {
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
