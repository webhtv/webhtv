package com.fongmi.android.tv.ui.activity;

import android.os.Bundle;
import android.view.View;

import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.bean.Config;
import com.fongmi.android.tv.bean.Site;
import com.fongmi.android.tv.databinding.ActivityHomeBinding;
import com.fongmi.android.tv.setting.Setting;
import com.fongmi.android.tv.web.WebHomeChrome;
import com.fongmi.android.tv.web.WebHomeChromeStartup;
import com.fongmi.android.tv.web.WebHomeViewport;
import com.github.catvod.Init;
import com.github.catvod.utils.Prefers;
import com.google.gson.JsonObject;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@org.robolectric.annotation.Config(sdk = 33, application = WebHomeChromeControllerTest.TestApp.class)
public class WebHomeChromeControllerTest implements WebHomeChromeController.Host {
    public static class TestApp extends App {
        @Override public void onCreate() { Init.set(this); }
    }

    private final Site site = new Site();
    private final Config config = new Config();
    private HomeActivity activity;
    private ActivityHomeBinding binding;
    private WebHomeChromeController chrome;
    private boolean active = true;

    @Before public void setUp() {
        Setting.putWebHomeFullscreen(true);
        site.setKey("test");
        site.setHomePage("https://example.org/");
        config.setHome(site.getKey());
        config.setUrl("https://example.org/config");
        activity = Robolectric.buildActivity(HomeActivity.class).get();
        activity.setTheme(R.style.Theme_App);
        binding = ActivityHomeBinding.inflate(activity.getLayoutInflater());
        start(null, null);
    }

    private void start(Bundle state, JsonObject startup) {
        chrome = new WebHomeChromeController(activity, binding, this, state, startup);
        insets(Insets.of(0, 42, 0, 24), Insets.NONE);
    }

    private void insets(Insets bars, Insets cutout) {
        ViewCompat.dispatchApplyWindowInsets(binding.getRoot(), new WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, bars.top, 0, 0))
                .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(bars.left, 0, bars.right, bars.bottom))
                .setInsets(WindowInsetsCompat.Type.displayCutout(), cutout).build());
    }

    private void assertEdge(boolean fused) {
        WebHomeViewport viewport = chrome.getViewport();
        assertEquals(WebHomeChrome.EDGE, viewport.getChromeMode());
        assertFalse(viewport.isSystemBarsHidden());
        assertEquals(View.GONE, binding.navigation.getVisibility());
        assertEquals(fused ? 0 : 42, binding.container.getPaddingTop());
        assertEquals(fused ? 42 : 0, viewport.getSafeTop());
        assertEquals(fused ? 0 : 24, binding.container.getPaddingBottom());
        assertEquals(fused ? 24 : 0, viewport.getSafeBottom());
        String script = viewport.script(1.75f, 700, 1400);
        assertTrue(script.contains("'--fm-status-bar-height','" + (fused ? 24 : 0) + "px'"));
    }

    @Test public void defaultEdgeReservesVisibleBarsOnceAndAdaptsToRotation() {
        chrome.applyDefault(WebHomeChromeStartup.resolve(config, site));
        assertEdge(false);
        insets(Insets.of(0, 30, 28, 0), Insets.of(64, 52, 0, 0));
        assertEquals(52, binding.container.getPaddingTop());
        assertEquals(64, binding.container.getPaddingLeft());
        assertEquals(28, binding.container.getPaddingRight());
        assertEquals(0, binding.container.getPaddingBottom());
        assertEquals(0, chrome.getViewport().getSafeLeft());
        assertEquals(0, chrome.getViewport().getSafeRight());
        active = false;
        chrome.refreshLayout();
        assertEquals(View.VISIBLE, binding.navigation.getVisibility());
        assertEquals(0, binding.container.getPaddingLeft());
        assertEquals(0, binding.container.getPaddingRight());
    }

    @Test public void nativeMenuDoesNotDeclareWebFusionOrLeavePaddingAfterExit() {
        chrome.setLegacyToolbar(true);
        chrome.enterFullscreen();
        assertEdge(false);
        chrome.setLegacyToolbar(false);
        assertEquals(0, binding.container.getPaddingBottom());
        chrome.restore();
        assertEdge(false);
        chrome.setLegacyToolbar(true);
        assertEquals(42, binding.container.getPaddingTop());
        assertEquals(0, binding.container.getPaddingBottom());
        assertEquals(View.VISIBLE, binding.navigation.getVisibility());
    }

    @Test public void startupStyleWithoutExplicitModeDoesNotOptInToFusion() {
        JsonObject request = new JsonObject();
        request.addProperty("statusBarStyle", "dark");
        request.addProperty("startup", true);
        chrome.applyDefault(WebHomeChromeStartup.resolve(config, site));
        chrome.setChrome(request);
        assertEdge(false);
        WebHomeChromeStartup.remember(config, site, request);
        start(null, WebHomeChromeStartup.restore(config));
        assertEdge(false);
        chrome.applyDefault(WebHomeChromeStartup.resolve(config, site));
        assertEdge(false);
    }

    @Test public void legacyAutomaticEdgeCacheDoesNotOptInToFusion() {
        Prefers.put("web_home_startup_config_url", config.getUrl());
        Prefers.put("web_home_startup_home_key", site.getKey());
        JsonObject cached = new JsonObject();
        cached.addProperty("mode", WebHomeChrome.EDGE);
        Prefers.put("web_home_startup_chrome", cached.toString());
        start(null, WebHomeChromeStartup.restore(config));
        assertEdge(false);
    }

    @Test public void defaultAndExplicitEdgeSurviveStartupAndImmersiveRestore() {
        for (boolean fused : new boolean[]{false, true}) {
            if (fused) site.setChromeMode(WebHomeChrome.EDGE);
            WebHomeChromeStartup.remember(config, site);
            start(null, WebHomeChromeStartup.restore(config));
            assertEdge(fused);
            chrome.setLegacyToolbar(false);
            assertEquals(0, binding.container.getPaddingTop());
            assertTrue(chrome.getViewport().isSystemBarsHidden());
            Bundle state = new Bundle();
            chrome.save(state);
            start(state, null);
            chrome.restore();
            assertEdge(fused);
        }
    }

    @Test public void pageCanTakeOverInsetsAndSwitchingSitesClearsOwnership() {
        JsonObject request = new JsonObject();
        request.addProperty("mode", WebHomeChrome.EDGE);
        chrome.setChrome(request);
        assertEdge(true);
        WebHomeChromeStartup.remember(config, site, request);
        start(null, WebHomeChromeStartup.restore(config));
        assertEdge(true);
        site.setKey("other");
        config.setHome(site.getKey());
        chrome.applyDefault(WebHomeChromeStartup.resolve(config, site));
        assertEdge(false);
        Setting.putWebHomeFullscreen(false);
        chrome.setChrome(request);
        assertEquals(WebHomeChrome.NORMAL, chrome.getViewport().getChromeMode());
        assertEquals(42, binding.container.getPaddingTop());
        assertEquals(0, binding.container.getPaddingBottom());
        assertEquals(24, binding.navigation.getPaddingBottom());
    }

    @Override public boolean isWebHomeChromeActive() { return active; }
    @Override public void onWebHomeChromeChanged(String mode) {}
    @Override public void onWebHomeViewportChanged(WebHomeViewport viewport) {}
}
