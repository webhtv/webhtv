package com.fongmi.android.tv.playback.vod;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class NextEpisodeResolutionTest {
    private static final NextEpisodeResolution.Key KEY = new NextEpisodeResolution.Key("title", "site", "line", "play-flag", "episode");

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
}
