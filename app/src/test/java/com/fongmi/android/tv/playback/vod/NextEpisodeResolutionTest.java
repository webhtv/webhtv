package com.fongmi.android.tv.playback.vod;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class NextEpisodeResolutionTest {
    private static final NextEpisodeResolution.Key KEY = new NextEpisodeResolution.Key("title", "site", "line", "play-flag", "episode");

    @Test public void queueDeadlineIncludesThreeSecondWallTimeMarginAndNeverRenews() throws Exception {
        long created = 1_000;
        java.lang.reflect.Method canStart;
        try { canStart = NextEpisodeResolution.class.getMethod("canStartBy", long.class, long.class, double.class); }
        catch (NoSuchMethodException oldPath) {
            assertFalse("old fresh-only gate arms a successor that starts after expiry",
                    NextEpisodeResolution.isFresh(created, 2_000));
            return;
        }
        assertEquals(false, canStart.invoke(null, 31_000L, 2_000L, 27_000d));
        assertEquals(true, canStart.invoke(null, 31_000L, 2_000L, 26_000d));
        assertEquals(false, canStart.invoke(null, 31_000L, 31_001L, 0d));
        assertEquals(false, canStart.invoke(null, 31_000L, 2_000L, Double.NaN));
    }

    @Test public void returnsTheMatchingResultOnlyOnce() {
        var resolved = new NextEpisodeResolution<String>();
        resolved.publish(KEY, "raw", 1_000);
        assertEquals("raw", resolved.take(KEY, 1_100));
        assertNull(resolved.take(KEY, 1_101));
    }

    @Test public void otherTitleOrLateResultCannotBeReplayed() {
        var resolved = new NextEpisodeResolution<String>();
        resolved.publish(KEY, "raw", 1_000);
        assertNull(resolved.take(new NextEpisodeResolution.Key("other title", "site", "line", "play-flag", "episode"), 1_100));
        assertNull(resolved.take(KEY, 1_101));
        resolved.publish(KEY, "new", 1_000);
        assertNull(resolved.take(KEY, 31_001));
    }

    @Test public void schedulesByRealTimeRemainingAndRequiresKnownPlaybackEnd() {
        assertFalse(NextEpisodeResolution.withinWindow(10_000, 100_000, 1));
        assertTrue(NextEpisodeResolution.withinWindow(76_000, 100_000, 1));
        assertTrue(NextEpisodeResolution.withinWindow(54_000, 100_000, 2));
        assertFalse(NextEpisodeResolution.withinWindow(10_000, -1, 1));
        assertFalse(NextEpisodeResolution.withinWindow(100_000, 100_000, 1));
    }
    @org.junit.Test public void sameEpisodeRecoveryIsSingleUseAndResetsOnlyWithNewOwner() {
        var recovery = new NextEpisodeResolution.Recovery();
        org.junit.Assert.assertFalse(recovery.pending());
        recovery.request();
        recovery.request();
        org.junit.Assert.assertTrue(recovery.pending());
        org.junit.Assert.assertTrue(recovery.claim());
        recovery.request();
        org.junit.Assert.assertFalse(recovery.claim());
        recovery.reset();
        recovery.request();
        org.junit.Assert.assertTrue(recovery.claim());
    }

    @org.junit.Test public void keepReadyResultForProjectionWithoutConsumingIt() {
        var cache = new NextEpisodeResolution<String>();
        var same = new NextEpisodeResolution.Key("title", "site", "line", "flag", "next");
        var differentLine = new NextEpisodeResolution.Key("title", "site", "other", "flag", "next");
        cache.publish(same, "prepared", 1000);
        org.junit.Assert.assertEquals("prepared", cache.peek(same, 9000));
        org.junit.Assert.assertEquals("prepared", cache.peek(same, 12000));
        org.junit.Assert.assertNull(cache.peek(differentLine, 12000));
        org.junit.Assert.assertEquals("prepared", cache.take(same, 12000));
        org.junit.Assert.assertNull(cache.take(same, 12000));
    }
    @org.junit.Test public void knownBufferedEndpointMustActuallyReachTail() {
        org.junit.Assert.assertTrue(NextEpisodeResolution.bufferedToEnd(32_600, 32_600));
        org.junit.Assert.assertTrue(NextEpisodeResolution.bufferedToEnd(32_600, 32_550));
        org.junit.Assert.assertFalse(NextEpisodeResolution.bufferedToEnd(32_600, 32_549));
        org.junit.Assert.assertFalse(NextEpisodeResolution.bufferedToEnd(32_600, 26_000));
        org.junit.Assert.assertFalse(NextEpisodeResolution.bufferedToEnd(0, 32_600));
        org.junit.Assert.assertFalse(NextEpisodeResolution.bufferedToEnd(-9223372036854775807L, 32_600));
    }
}
