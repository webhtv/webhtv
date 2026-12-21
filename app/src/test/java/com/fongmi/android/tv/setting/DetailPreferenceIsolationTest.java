package com.fongmi.android.tv.setting;

import android.app.Application;

import com.github.catvod.Init;
import com.github.catvod.utils.Prefers;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.ConscryptMode;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(sdk = 28, application = Application.class)
public class DetailPreferenceIsolationTest {
    @Before
    public void resetPreferences() {
        Init.set(RuntimeEnvironment.getApplication());
        Prefers.getPrefers().edit().clear().commit();
    }

    @Test
    public void changingSkinsDoesNotEnableAnExplicitlyDisabledProvider() {
        Setting.putTmdbEnabled(false);
        for (int mode : new int[]{5, 0, 1, 4, 2}) {
            Setting.putDetailOpenMode(mode);
            assertEquals(mode, Setting.getDetailOpenMode());
            assertFalse(Setting.isTmdbEnabled());
        }
    }

    @Test
    public void nativeSkinDoesNotDisableAnEnabledProvider() {
        Setting.putTmdbEnabled(true);
        Setting.putDetailOpenMode(2);
        assertTrue(Setting.isTmdbEnabled());
        assertEquals(2, Setting.getDetailOpenMode());
    }

    @Test
    public void firstSkinSelectionPreservesThePreviousDefaultProviderState() {
        assertFalse(Setting.isTmdbEnabled());
        Setting.putDetailOpenMode(1);
        assertFalse(Setting.isTmdbEnabled());
        assertEquals(1, Setting.getDetailOpenMode());
    }

    @Test
    public void legacyImplicitProviderStateIsFrozenBeforeChangingSkin() {
        Prefers.put("detail_open_mode", 1);
        assertTrue(Setting.isTmdbEnabled());
        Setting.putDetailOpenMode(2);
        assertTrue(Setting.isTmdbEnabled());
        Setting.putDetailOpenMode(4);
        assertTrue(Setting.isTmdbEnabled());
    }

    @Test
    public void legacyCinemaMigratesIdempotentlyWithoutEnablingProvider() {
        Prefers.put("detail_open_mode", 3);
        Setting.putTmdbEnabled(false);
        assertEquals(1, Setting.getDetailOpenMode());
        assertEquals(1, Setting.getDetailThemeMode());
        assertEquals(1, Setting.getDetailOpenMode());
        assertFalse(Setting.isTmdbEnabled());
    }
}
