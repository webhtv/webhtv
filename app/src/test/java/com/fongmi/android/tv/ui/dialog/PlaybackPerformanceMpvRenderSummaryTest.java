package com.fongmi.android.tv.ui.dialog;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.os.Bundle;
import androidx.fragment.app.FragmentActivity;
import com.fongmi.android.tv.App;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.setting.PlaybackPerformanceCatalog;
import com.fongmi.android.tv.setting.PlaybackPerformanceSetting;
import com.fongmi.android.tv.setting.PlayerSetting;
import com.github.catvod.Init;
import com.github.catvod.utils.Prefers;
import is.xyz.mpv.MPVLib;
import is.xyz.mpv.VulkanCapabilities;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.ConscryptMode;
import org.robolectric.android.controller.ActivityController;
import java.lang.reflect.Field;
import java.lang.reflect.Method;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = PlaybackPerformanceMpvRenderSummaryTest.TestApp.class,
        instrumentedPackages = {"is.xyz.mpv"},
        shadows = PlaybackPerformanceMpvRenderSummaryTest.CapabilityQuery.class)
@ConscryptMode(ConscryptMode.Mode.OFF)
public class PlaybackPerformanceMpvRenderSummaryTest {
    private ActivityController<TestActivity> controller;
    private PlaybackPerformanceDialog fragment;
    private Object previousProbe;
    private Object previousBundled;
    private Object previousDevice;

    @org.robolectric.annotation.Implements(value = MPVLib.class, isInAndroidSdk = false)
    public static class CapabilityQuery {
        static VulkanCapabilities capabilities;
        @org.robolectric.annotation.Implementation
        protected static VulkanCapabilities getOrdinaryVulkanCapabilities() {
            return capabilities;
        }
    }

    public static class TestApp extends App {
        @Override public void onCreate() { Init.set(this); }
    }
    public static class TestActivity extends FragmentActivity {
        @Override protected void onCreate(Bundle state) {
            setTheme(R.style.Theme_Base);
            super.onCreate(state);
        }
    }

    @Before public void prepare() throws Exception {
        Init.set(RuntimeEnvironment.getApplication());
        Prefers.getPrefers().edit().clear().commit();
        PlaybackPerformanceSetting.ensureInitialized();
        PlayerSetting.putMpvRender(PlayerSetting.MPV_RENDER_VULKAN);
        PlaybackPerformanceSetting.markOverride(PlaybackPerformanceCatalog.MPV_RENDER);
        previousProbe = field(VulkanCapabilities.class, "cached").get(null);
        previousBundled = field(MPVLib.class, "bundledVulkanEnabled").get(null);
        previousDevice = field(MPVLib.class, "deviceVulkan13Capable").get(null);
        controller = Robolectric.buildActivity(TestActivity.class).setup();
        fragment = new PlaybackPerformanceDialog();
        controller.get().getSupportFragmentManager().beginTransaction().add(fragment, "render-summary").commitNow();
    }

    @After public void restore() throws Exception {
        if (controller != null) controller.pause().stop().destroy();
        field(VulkanCapabilities.class, "cached").set(null, previousProbe);
        field(MPVLib.class, "bundledVulkanEnabled").set(null, previousBundled);
        field(MPVLib.class, "deviceVulkan13Capable").set(null, previousDevice);
    }

    @Test public void softwareOnlyCandidateExplainsHardDecodeOpenGlFallback() throws Exception {
        capability(1, false, true);
        assertTrue(MPVLib.isVulkanRendererAvailable(RuntimeEnvironment.getApplication()));
        assertFalse(((VulkanCapabilities) field(VulkanCapabilities.class, "cached").get(null)).supports(true));
        assertEquals("Vulkan (software only; hardware decode falls back to OpenGL)", summary());
    }

    @Test public void fullImportCandidateKeepsUnqualifiedVulkanLabel() throws Exception {
        capability(3, false, true);
        assertEquals("Vulkan", summary());
    }

    @Test public void legacyVulkan13CapabilityKeepsItsExistingSummaryPath() throws Exception {
        capability(1, true, true);
        assertEquals("Vulkan", summary());
    }

    @Test public void missingBundledSupportExplainsOpenGlFallback() throws Exception {
        capability(3, false, false);
        assertEquals("Vulkan (using OpenGL fallback)", summary());
    }

    private void capability(int flags, boolean strict13, boolean bundled) throws Exception {
        Method fromNative = VulkanCapabilities.class.getDeclaredMethod("fromNative", int.class, int[].class);
        fromNative.setAccessible(true);
        Object caps = fromNative.invoke(null, 33, new int[] {0x00402000, 0x00402000, flags, 0});
        field(VulkanCapabilities.class, "cached").set(null, caps);
        CapabilityQuery.capabilities = (VulkanCapabilities) caps;
        field(MPVLib.class, "deviceVulkan13Capable").set(null, strict13);
        field(MPVLib.class, "bundledVulkanEnabled").set(null, bundled);
    }

    private String summary() throws Exception {
        Method method = PlaybackPerformanceDialog.class.getDeclaredMethod("mpvRenderText");
        method.setAccessible(true);
        return (String) method.invoke(fragment);
    }

    private static Field field(Class<?> type, String name) throws Exception {
        Field field = type.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }
}
