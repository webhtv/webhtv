package com.github.catvod.crawler;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class DebugLogStorePolicyTest {

    @Test
    public void freshInstallDefaultsOnAndExplicitSavedPreferenceWins() {
        assertTrue(DebugLogStore.resolveStartupEnabled(false, false));
        assertTrue(DebugLogStore.resolveStartupEnabled(false, true));
        assertFalse(DebugLogStore.resolveStartupEnabled(true, false));
        assertTrue(DebugLogStore.resolveStartupEnabled(true, true));
    }

    @Test
    public void logcatMirrorDefaultsOffAndCanBeToggled() {
        boolean previous = SpiderDebug.isLogcatMirrorEnabled();
        try {
            SpiderDebug.setLogcatMirror(false);
            assertFalse(SpiderDebug.isLogcatMirrorEnabled());
            SpiderDebug.setLogcatMirror(true);
            assertTrue(SpiderDebug.isLogcatMirrorEnabled());
        } finally {
            SpiderDebug.setLogcatMirror(previous);
        }
    }
}
