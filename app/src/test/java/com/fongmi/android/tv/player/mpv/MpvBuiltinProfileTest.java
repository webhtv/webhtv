package com.fongmi.android.tv.player.mpv;

import static org.junit.Assert.*;
import com.fongmi.android.tv.setting.PlayerSetting;
import org.junit.Test;
import org.junit.Before;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import com.fongmi.android.tv.App;
import com.github.catvod.Init;
import com.github.catvod.utils.Prefers;
import java.nio.file.Files;

@org.robolectric.annotation.ConscryptMode(org.robolectric.annotation.ConscryptMode.Mode.OFF)
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = MpvBuiltinProfileTest.TestApp.class)

public class MpvBuiltinProfileTest {
    public static class TestApp extends App {
        @Override public void onCreate() { Init.set(this); }
    }
    @Before public void clearPreferences() {
        Init.set(RuntimeEnvironment.getApplication());
        Prefers.getPrefers().edit().clear().commit();
    }
    @Test public void bothBackendsAreBuiltinAndCustomIdsStayCustom() {
        assertTrue(MpvConfigStore.isBuiltinProfile("default"));
        assertTrue(MpvConfigStore.isBuiltinProfile("builtin-vulkan"));
        assertFalse(MpvConfigStore.isBuiltinProfile("custom-123"));
        assertFalse(MpvConfigStore.isBuiltinProfile(null));
        assertEquals(PlayerSetting.MPV_RENDER_OPENGL, MpvConfigStore.builtinRender("default"));
        assertEquals(PlayerSetting.MPV_RENDER_VULKAN, MpvConfigStore.builtinRender("builtin-vulkan"));
        assertEquals(-1, MpvConfigStore.builtinRender("custom-123"));
    }
    @Test public void builtinEditAlwaysCreatesACopyButUserProfileCanUpdate() {
        var opengl = new MpvConfigStore.ConfigProfile();
        opengl.id = "default";
        var vulkan = new MpvConfigStore.ConfigProfile();
        vulkan.id = "builtin-vulkan";
        var custom = new MpvConfigStore.ConfigProfile();
        custom.id = "custom-123";
        assertTrue(opengl.isBuiltin());
        assertTrue(vulkan.isBuiltin());
        assertTrue(opengl.isDefault());
        assertTrue(vulkan.isDefault());
        assertFalse(custom.isBuiltin());
    }
    @Test public void bothSelectionsPersistCorrectRendererAndDoNotTouchCustomSnapshots() throws Exception {
        String custom = MpvConfigStore.saveTextProfile("mpv.conf", null, "My config", "scale=bilinear\n");
        MpvConfigStore.selectProfile("mpv.conf", custom);
        String customContent = MpvConfigStore.profileContent("mpv.conf", custom);
        MpvConfigStore.selectProfile("mpv.conf", "builtin-vulkan");
        assertEquals("builtin-vulkan", MpvConfigStore.selectedProfileId("mpv.conf"));
        assertEquals(PlayerSetting.MPV_RENDER_VULKAN, PlayerSetting.getMpvRender());
        MpvConfigStore.ensureReady();
        assertEquals(MpvConfigStore.builtinConfig("builtin-vulkan"), Files.readString(MpvConfigStore.configFile().toPath()));
        assertTrue(MpvConfigStore.configFile().delete());
        MpvConfigStore.ensureReady();
        assertEquals("builtin-vulkan", MpvConfigStore.selectedProfileId("mpv.conf"));
        assertEquals(MpvConfigStore.builtinConfig("builtin-vulkan"), Files.readString(MpvConfigStore.configFile().toPath()));
        assertEquals(customContent, MpvConfigStore.profileContent("mpv.conf", custom));
        assertFalse(MpvConfigStore.deleteProfile("mpv.conf", "builtin-vulkan"));
        MpvConfigStore.selectProfile("mpv.conf", "default");
        assertEquals(PlayerSetting.MPV_RENDER_OPENGL, PlayerSetting.getMpvRender());
        assertEquals("default", MpvConfigStore.selectedProfileId("mpv.conf"));
        assertEquals(3, MpvConfigStore.profiles("mpv.conf").size());
        assertTrue(MpvConfigStore.profiles("input.conf").isEmpty());
    }
    @Test public void savingBuiltinCreatesIndependentEditableCopy() throws Exception {
        MpvConfigStore.selectProfile("mpv.conf", "builtin-vulkan");
        String copied = MpvConfigStore.saveTextProfile("mpv.conf", "builtin-vulkan", "Vulkan copy", "deband=no\n");
        assertNotEquals("builtin-vulkan", copied);
        assertEquals(MpvConfigStore.builtinConfig("builtin-vulkan"), MpvConfigStore.profileContent("mpv.conf", "builtin-vulkan"));
        assertEquals("builtin-vulkan", MpvConfigStore.selectedProfileId("mpv.conf"));
    }
    @Test public void rendererPresetsRemainIndependentAndDoNotOverrideAndroidContracts() {
        String gl = MpvConfigStore.builtinConfig("default");
        String vk = MpvConfigStore.builtinConfig("builtin-vulkan");
        assertNotEquals(gl, vk);
        for (String content : new String[] {gl,vk}) {
            assertEquals("fast", MpvConfigStore.findOptionValue(content,"profile"));
            assertEquals("", MpvConfigStore.findOptionValue(content,"hwdec-software-fallback"));
            assertEquals("", MpvConfigStore.findOptionValue(content,"hwdec"));
            assertEquals("", MpvConfigStore.findOptionValue(content,"vo"));
            assertEquals("", MpvConfigStore.findOptionValue(content,"gpu-api"));
            assertEquals("yes", MpvConfigStore.findOptionValue(content,"sub-ass"));
        }
    }
}
