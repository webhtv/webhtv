package com.fongmi.android.tv.player.exo;

import android.graphics.Color;
import android.provider.Settings;

import androidx.media3.ui.CaptionStyleCompat;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.setting.PlayerSetting;
import com.github.catvod.Init;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, manifest = Config.NONE, application = CaptionStyleTest.TestApp.class)
public class CaptionStyleTest {

    public static class TestApp extends App {
        @Override
        public void onCreate() {
            Init.set(this);
        }
    }

    @Test
    public void systemSelectedButDisabledDoesNotDrawAndroidDefaultBlackBox() {
        PlayerSetting.putCaption(true);
        setSystemCaptions(false);

        assertPreset(ExoUtil.getCaptionStyle());
        assertTrue(PlayerSetting.isCaption());
    }

    @Test
    public void appPresetWinsEvenWhenSystemCaptionsAreEnabled() {
        PlayerSetting.putCaption(false);
        setSystemCaptions(true);

        assertPreset(ExoUtil.getCaptionStyle());
    }

    @Test
    public void enablingSystemCaptionsRestoresSystemColorsWithoutChangingPreference() {
        PlayerSetting.putCaption(true);
        setSystemCaptions(true);
        Settings.Secure.putInt(App.get().getContentResolver(), "accessibility_captioning_preset", 2);

        CaptionStyleCompat style = ExoUtil.getCaptionStyle();
        assertEquals(Color.YELLOW, style.foregroundColor);
        assertEquals(Color.BLACK, style.backgroundColor);
        assertEquals(CaptionStyleCompat.EDGE_TYPE_NONE, style.edgeType);
        setSystemCaptions(false);
        assertPreset(ExoUtil.getCaptionStyle());
    }

    private static void setSystemCaptions(boolean enabled) {
        Settings.Secure.putInt(App.get().getContentResolver(), "accessibility_captioning_enabled", enabled ? 1 : 0);
    }

    private static void assertPreset(CaptionStyleCompat style) {
        assertEquals(Color.WHITE, style.foregroundColor);
        assertEquals(Color.TRANSPARENT, style.backgroundColor);
        assertEquals(Color.TRANSPARENT, style.windowColor);
        assertEquals(CaptionStyleCompat.EDGE_TYPE_OUTLINE, style.edgeType);
        assertEquals(Color.BLACK, style.edgeColor);
    }
}
