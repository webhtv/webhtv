package com.fongmi.android.tv.playback.vod;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class ShortVodTailBufferPolicyTest {
    @Test public void permitRequiresCurrentOwnerItemAndSession() {
        Object owner = new Object();
        Object item = new Object();
        var permit = new ShortVodTailBufferPolicy.Permit(owner, item, "session", 1_000);
        assertTrue(permit.matches(owner, item, new String("session"), 2_000));
        assertFalse(permit.matches(new Object(), item, "session", 2_000));
        assertFalse(permit.matches(owner, new Object(), "session", 2_000));
        assertFalse(permit.matches(owner, item, "new-session", 2_000));
        assertFalse(permit.matches(null, item, "session", 2_000));
    }

    @Test public void permitExpiresAndRejectsClockRollback() {
        Object owner = new Object();
        Object item = new Object();
        var permit = new ShortVodTailBufferPolicy.Permit(owner, item, "session", 1_000);
        assertTrue(permit.matches(owner, item, "session", 3_500));
        assertFalse(permit.matches(owner, item, "session", 3_501));
        assertFalse(permit.matches(owner, item, "session", 999));
        assertFalse(new ShortVodTailBufferPolicy.Permit(owner, item, null, 1_000)
                .matches(owner, item, null, 2_000));
    }

    @Test public void targetsRemainingMediaRatherThanDefaultWindow() {
        assertEquals(117_000, ShortVodTailBufferPolicy.targetDurationMs(true, 120_000, 3_000));
    }

    @Test public void includesExistingShortVodBoundary() {
        assertEquals(180_000, ShortVodTailBufferPolicy.targetDurationMs(true, 180_000, 0));
        assertEquals(0, ShortVodTailBufferPolicy.targetDurationMs(true, 180_001, 0));
    }

    @Test public void requiresEngineAdmission() {
        assertEquals(0, ShortVodTailBufferPolicy.targetDurationMs(false, 120_000, 3_000));
    }

    @Test public void rejectsUnknownAndInvalidDurations() {
        for (long duration : new long[] {Long.MIN_VALUE, -1, 0, Long.MAX_VALUE}) {
            assertEquals(0, ShortVodTailBufferPolicy.targetDurationMs(true, duration, 0));
        }
    }

    @Test public void rejectsUnknownAndOutOfRangePositions() {
        for (long position : new long[] {Long.MIN_VALUE, -1, 120_000, 120_001, Long.MAX_VALUE}) {
            assertEquals(0, ShortVodTailBufferPolicy.targetDurationMs(true, 120_000, position));
        }
    }

    @Test public void recomputesAfterSeekWithoutRetainingOldTarget() {
        assertEquals(110_000, ShortVodTailBufferPolicy.targetDurationMs(true, 120_000, 10_000));
        assertEquals(20_000, ShortVodTailBufferPolicy.targetDurationMs(true, 120_000, 100_000));
        assertEquals(115_000, ShortVodTailBufferPolicy.targetDurationMs(true, 120_000, 5_000));
        assertEquals(0, ShortVodTailBufferPolicy.targetDurationMs(false, 120_000, 5_000));
    }

    @Test public void retainsMillisecondPrecisionNearTail() {
        assertEquals(1, ShortVodTailBufferPolicy.targetDurationMs(true, 120_000, 119_999));
    }
}
