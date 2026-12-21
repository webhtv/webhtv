package com.fongmi.android.tv.playback.vod;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class VodPreloaderTest {
    private final VodPreloader.Target target = new VodPreloader.Target("series", "site", "route", "1", "2");

    @Test public void fiveSecondEpisodeStartsAfterHalfSecondOfActualPlaying() throws Exception {
        var preloader = new VodPreloader();
        java.lang.reflect.Method adaptive;
        try { adaptive = VodPreloader.class.getMethod("update", VodPreloader.Target.class, long.class, boolean.class, boolean.class, long.class); }
        catch (NoSuchMethodException oldPath) { adaptive = null; }
        if (adaptive == null) {
            preloader.update(target, 0, true, true);
            assertNotNull("approved 5s threshold is 500ms, not legacy 15s", preloader.update(target, 500, true, true));
        } else {
            adaptive.invoke(preloader, target, 0L, true, true, 5_000L);
            assertNotNull(adaptive.invoke(preloader, target, 500L, true, true, 5_000L));
        }
    }

    @Test public void admitsOneCandidateAfterFifteenSecondsOfActualPlayback() {
        var preloader = new VodPreloader();
        for (int second = 0; second < 15; second++) {
            assertNull(preloader.update(target, second * 1000, true, true));
        }
        var candidate = preloader.update(target, 15_000, true, true);
        assertNotNull(candidate);
        assertTrue(preloader.accepts(candidate));
        assertNull(preloader.update(target, 16_000, true, true));
    }

    @Test public void pauseAndClockGapDoNotCountAndBufferGateDelaysTheAttempt() {
        var preloader = new VodPreloader();
        for (int second = 0; second <= 10; second++) preloader.update(target, second * 1000, true, true);
        assertNull(preloader.update(target, 11_000, false, true));
        assertNull(preloader.update(target, 90_000, true, true));
        for (int second = 91; second <= 95; second++) assertNull(preloader.update(target, second * 1000, true, false));
        assertNotNull(preloader.update(target, 96_000, true, true));
    }

    @Test public void oldCandidateCannotPublishAfterSwitchingAwayAndBack() {
        var preloader = new VodPreloader();
        for (int second = 0; second < 15; second++) preloader.update(target, second * 1000, true, true);
        var old = preloader.update(target, 15_000, true, true);
        assertNotNull(old);
        preloader.reset();
        for (int second = 16; second < 31; second++) preloader.update(target, second * 1000, true, true);
        var selected = preloader.update(target, 31_000, true, true);
        assertNotNull(selected);
        assertFalse(preloader.accepts(old));
        assertTrue(preloader.accepts(selected));
    }
}
