package com.fongmi.android.tv.player;

import static org.junit.Assert.*;

import org.junit.Test;

public class SwitchStartupGuardTest {
    private final SwitchStartupGuard guard = new SwitchStartupGuard(0, 15_000);

    @Test public void slowMasterAndVariantLeaveTimeForFirstSegment() {
        guard.manifest(8_622, 410);
        guard.manifest(8_622 + 6_235, 38_558);
        assertEquals(7_857, guard.remaining(15_000));
        guard.media(19_500, 1024);
        assertEquals(2_500, guard.remaining(22_000));
    }

    @Test public void noResponseAndEmptyBodiesKeepOriginalTimeout() {
        guard.manifest(14_990, 0);
        guard.media(14_998, -1);
        assertEquals(0, guard.remaining(15_000));
        assertTrue(guard.takeRetry(true));
        assertFalse(guard.takeRetry(true));
    }

    @Test public void repeatedLoadsCannotKeepStartupAlive() {
        guard.manifest(14_990, 1);
        guard.manifest(22_980, 1);
        guard.media(23_400, 1);
        guard.media(24_800, 1);
        assertEquals(100, guard.remaining(24_900));
        assertEquals(0, guard.remaining(25_000));
    }

    @Test public void mediaOnlyAdvancesOnceAndManifestsCannotReviveIt() {
        guard.media(13_000, 1);
        guard.media(16_000, 1);
        guard.manifest(17_000, 1);
        assertEquals(0, guard.remaining(18_000));
    }

    @Test public void expiryAndCancellationRejectLateEvents() {
        guard.manifest(15_001, 1);
        assertEquals(0, guard.remaining(15_001));
        guard.cancel();
        assertFalse(guard.takeRetry(true));
    }

    @Test public void skipLocalLiveAndUnarmedAttempts() {
        assertTrue(SwitchStartupGuard.eligible(true, false, "https"));
        assertFalse(SwitchStartupGuard.eligible(true, true, "https"));
        assertFalse(SwitchStartupGuard.eligible(true, false, "file"));
        assertFalse(SwitchStartupGuard.eligible(false, false, "https"));
        assertFalse(SwitchStartupGuard.eligible(true, false, null));
    }

    @Test public void explicitOptOutNeverQueuesARefresh() {
        assertFalse(guard.takeRetry(false));
        assertFalse(guard.takeRetry(true));
    }
}
