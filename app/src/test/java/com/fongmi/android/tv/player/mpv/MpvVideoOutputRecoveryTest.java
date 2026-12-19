package com.fongmi.android.tv.player.mpv;

import org.junit.Test;
import static org.junit.Assert.*;

public class MpvVideoOutputRecoveryTest {
    @Test public void terminalDecoderFailureRecoversWithoutWaitingAndSharesTheOneAttemptBudget() throws Exception {
        var recovery = new MpvVideoOutputRecovery();
        var claim = MpvVideoOutputRecovery.class.getMethod("claimDecoderFailure", Object.class, boolean.class, boolean.class);
        Object media = new Object();
        assertEquals(false, claim.invoke(recovery, media, false, false));
        assertEquals(true, claim.invoke(recovery, media, true, false));
        assertEquals(false, claim.invoke(recovery, media, true, false));
        assertFalse(recovery.shouldRecover(media, 1000, true, false, 1000, 0));
        assertFalse(recovery.shouldRecover(media, 9000, true, false, 9000, 0));
        Object next = new Object();
        assertEquals(false, claim.invoke(recovery, next, true, true));
        assertEquals(false, claim.invoke(recovery, next, true, false));
        assertEquals(true, claim.invoke(recovery, new Object(), true, false));
    }

    @Test public void readyWithoutVideoFrameRecoversOncePerMedia() {
        var recovery = new MpvVideoOutputRecovery();
        Object episode = new Object();
        assertFalse(recovery.shouldRecover(episode, 1000, true, false, 1000, 0));
        assertFalse(recovery.shouldRecover(episode, 5999, true, false, 5999, 0));
        assertTrue("READY with absent video must not hide failure indefinitely", recovery.shouldRecover(episode, 6000, true, false, 6000, 0));
        assertFalse(recovery.shouldRecover(episode, 20000, true, false, 20000, 0));
        Object next = new Object();
        assertFalse(recovery.shouldRecover(next, 21000, true, false, 21000, 0));
        assertTrue(recovery.shouldRecover(next, 26000, true, false, 26000, 0));
    }

    @Test public void pauseSeekDisabledSettingAndValidFramesCannotConsumeRecoveryBudget() {
        var recovery = new MpvVideoOutputRecovery(); Object episode = new Object();
        assertFalse(recovery.shouldRecover(episode, 1000, true, false, 1000, 0));
        assertFalse(recovery.shouldRecover(episode, 5900, false, false, 5900, 0));
        assertFalse(recovery.shouldRecover(episode, 6000, true, false, 6000, 0));
        assertFalse(recovery.shouldRecover(episode, 10999, true, false, 10999, 0));
        assertTrue(recovery.shouldRecover(episode, 11000, true, false, 11000, 0));
        episode = new Object();
        assertFalse(recovery.shouldRecover(episode, 12000, true, false, 12000, 0));
        assertFalse(recovery.shouldRecover(episode, 12500, true, true, 12500, 0));
        assertFalse("later seek/reconfigure does not revoke proof that this item produced video", recovery.shouldRecover(episode, 50000, true, false, 50000, 0));
    }

    @Test public void stalledPositivePositionDoesNotCountAsProgress() {
        var recovery = new MpvVideoOutputRecovery(); Object media = new Object();
        assertFalse(recovery.shouldRecover(media, 1000, true, false, 50_000, 0));
        assertFalse(recovery.shouldRecover(media, 6000, true, false, 50_000, 0));
        assertFalse(recovery.shouldRecover(media, 11000, true, false, 50_000, 0));
        assertTrue(recovery.shouldRecover(media, 16000, true, false, 55_000, 0));
    }

    @Test public void unseenPauseSeekOrVideoOffChangesRestartConfirmationWithoutResettingBudget() {
        var recovery = new MpvVideoOutputRecovery(); Object media = new Object();
        assertFalse(recovery.shouldRecover(media, 1000, true, false, 10_000, 1));
        assertFalse(recovery.shouldRecover(media, 6000, true, false, 10_100, 3));
        assertFalse(recovery.shouldRecover(media, 10999, true, false, 15_099, 3));
        assertTrue(recovery.shouldRecover(media, 11000, true, false, 15_100, 3));
        assertFalse(recovery.shouldRecover(media, 20000, true, false, 25_000, 4));
    }

    @Test public void staleMediaAndClockReversalCannotInheritAnEarlierTimeout() {
        var recovery = new MpvVideoOutputRecovery(); Object first = new Object(), second = new Object();
        assertFalse(recovery.shouldRecover(first, 1000, true, false, 1000, 0));
        assertFalse(recovery.shouldRecover(second, 7000, true, false, 7000, 0));
        assertFalse(recovery.shouldRecover(second, 6000, true, false, 6000, 0));
        assertFalse(recovery.shouldRecover(second, 10999, true, false, 10999, 0));
        assertTrue(recovery.shouldRecover(second, 11000, true, false, 11000, 0));
        recovery.clear();
        assertFalse(recovery.shouldRecover(second, 12000, true, false, 12000, 0));
    }
}
