package com.fongmi.android.tv.ui.debug;

import android.content.Context;

import com.fongmi.android.tv.ui.dialog.DebugLogDialog;
import com.github.catvod.Init;
import com.github.catvod.crawler.DebugLogStore;
import com.github.catvod.crawler.SpiderDebug;
import com.github.catvod.utils.Prefers;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class DebugLogStoreMigrationTest {
    private Context context;

    @Before
    public void setUp() {
        context = RuntimeEnvironment.getApplication();
        Init.set(context);
        DebugLogStore.setEnabled(false);
        DebugLogStore.setVerbose(false);
        Prefers.getPrefers().edit().clear().commit();
    }

    @After
    public void tearDown() {
        DebugLogStore.setVerbose(false);
        DebugLogStore.setEnabled(false);
        Prefers.getPrefers().edit().clear().commit();
    }

    @Test
    public void freshInstallStoresStandardRecordsButNotVerboseDiagnostics() {
        DebugLogStore.restoreEnabled();
        assertTrue(DebugLogStore.isEnabled());
        assertFalse(DebugLogStore.isVerbose());
        assertTrue(SpiderDebug.isEnabled());
        SpiderDebug.log("playback-flow", "lightweight-marker");
        assertTrue(DebugLogStore.text().contains("lightweight-marker"));
        String summary = DebugLogDialog.summary(context);
        assertFalse(summary.isEmpty());
        DebugLogStore.setVerbose(true);
        assertTrue(DebugLogStore.isVerbose());
        assertTrue(SpiderDebug.isEnabled());
        DebugLogStore.setVerbose(false);
        DebugLogStore.setEnabled(false);
        DebugLogStore.restoreEnabled();
        assertFalse(DebugLogStore.isEnabled());
        assertFalse(DebugLogStore.isVerbose());
    }

    @Test
    public void preservesExplicitLegacyFalseAndTrue() {
        Prefers.put("debug_log", false);
        DebugLogStore.restoreEnabled();
        assertFalse(DebugLogStore.isEnabled());
        Prefers.put("debug_log", true);
        DebugLogStore.restoreEnabled();
        assertTrue(DebugLogStore.isEnabled());
        assertFalse(DebugLogStore.isVerbose());
    }

    @Test
    public void crashSessionTreatsFreshInstallAsPersistentAndExplicitFalseAsTemporary() throws Exception {
        java.lang.reflect.Field crashSessionField = DebugLogStore.class.getDeclaredField("crashSession");
        java.lang.reflect.Field crashTempField = DebugLogStore.class.getDeclaredField("crashSessionTemporary");
        java.lang.reflect.Field bufferField = DebugLogStore.class.getDeclaredField("buffer");
        crashSessionField.setAccessible(true);
        crashTempField.setAccessible(true);
        bufferField.setAccessible(true);
        try {
            assertFalse(DebugLogStore.beginCrashSession());
            assertTrue(DebugLogStore.isCrashSession());
            assertFalse(DebugLogStore.isCrashSessionTemporary());

            DebugLogStore.setEnabled(false);
            crashSessionField.setBoolean(null, false);
            crashTempField.setBoolean(null, false);
            bufferField.set(null, null);
            Prefers.put("debug_log", false);
            assertTrue(DebugLogStore.beginCrashSession());
            assertTrue(DebugLogStore.isCrashSession());
            assertTrue(DebugLogStore.isCrashSessionTemporary());
            assertFalse(Prefers.getBoolean("debug_log", true));
        } finally {
            DebugLogStore.setEnabled(false);
            crashSessionField.setBoolean(null, false);
            crashTempField.setBoolean(null, false);
            bufferField.set(null, null);
        }
    }
}
