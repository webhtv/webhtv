package com.fongmi.android.tv.player.exo;

import org.junit.Test;

import static org.junit.Assert.*;

public class NextEpisodeDiagnosticTest {
    @Test public void stableStateRepeatsEveryFiveSeconds() {
        var throttle = new NextEpisodePreload.DiagnosticThrottle();
        assertTrue(throttle.allow("waiting:1", 100));
        assertFalse(throttle.allow("waiting:1", 101));
        assertFalse(throttle.allow("waiting:1", 5099));
        assertTrue(throttle.allow("waiting:1", 5100));
        assertFalse(throttle.allow("waiting:1", 5101));
    }

    @Test public void transitionsAndNewSessionsAreImmediate() {
        var throttle = new NextEpisodePreload.DiagnosticThrottle();
        assertTrue(throttle.allow("waiting:1", 100));
        assertTrue(throttle.allow("resolving:1", 101));
        assertTrue(throttle.allow("resolving:2", 102));
        assertFalse(throttle.allow("resolving:2", 103));
    }

    @Test public void clockRollbackDoesNotSuppressDiagnostics() {
        var throttle = new NextEpisodePreload.DiagnosticThrottle();
        assertTrue(throttle.allow("waiting:1", 100));
        assertTrue(throttle.allow("waiting:1", 99));
        assertFalse(throttle.allow("waiting:1", 100));
    }
}
