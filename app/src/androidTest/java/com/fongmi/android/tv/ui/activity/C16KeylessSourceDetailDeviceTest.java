package com.fongmi.android.tv.ui.activity;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.graphics.Bitmap;
import android.content.Context;
import android.content.Intent;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.test.core.app.ActivityScenario;
import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry;
import androidx.test.runner.lifecycle.Stage;

import com.fongmi.android.tv.api.config.VodConfig;
import com.fongmi.android.tv.bean.Config;
import com.fongmi.android.tv.bean.Episode;
import com.fongmi.android.tv.bean.TmdbConfig;
import com.fongmi.android.tv.bean.Vod;
import com.fongmi.android.tv.setting.DetailRuntimeModePolicy;
import com.fongmi.android.tv.impl.Callback;
import com.fongmi.android.tv.setting.Setting;

import org.junit.After;
import org.junit.Assume;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

@RunWith(AndroidJUnit4.class)
public class C16KeylessSourceDetailDeviceTest {

    private static final String FIXTURE_URL = "http://127.0.0.1:18080/config.json";
    private String previousTmdbConfig;
    private int previousDetailMode;
    private String previousConfigUrl;
    private int previousConfigId;
    private boolean fixtureLoaded;

    @Before
    public void loadKeylessFixture() throws Exception {
        if (meta1Fixture()) {
            requireMeta1Isolation();
            Setting.putTmdbConfig("");
            Setting.putTmdbEnabled(false);
            String url = META1_BASE + "/config.json";
            reload(Config.find(url, 0).url(url).name("META-1 fixture"), true);
            assertFalse("META-1 site did not load", VodConfig.get().getSite(META1_KEY).isEmpty());
            assertFalse("fixture must not have effective credentials", TmdbConfig.effectiveCurrent().isReady());
            return;
        }
        Assume.assumeTrue("C16 keyless fixture is not enabled",
                "true".equals(InstrumentationRegistry.getArguments().getString("c16KeylessFixture")));
        previousTmdbConfig = Setting.getTmdbConfig();
        previousDetailMode = Setting.getDetailOpenMode();
        previousConfigUrl = Config.vod().getUrl();
        previousConfigId = Config.vod().getId();
        fixtureLoaded = true;
        Setting.putTmdbConfig("");

        Config fixture = Config.find(FIXTURE_URL, 0).url(FIXTURE_URL).name("C16 keyless fixture");
        reload(fixture, true);
        assertFalse("fixture site did not load", VodConfig.get().getSite("c16_keyless_complete").isEmpty());
    }

    @After
    public void restoreConfiguration() throws Exception {
        if (!fixtureLoaded) return;
        Setting.putTmdbConfig(previousTmdbConfig);
        Setting.putDetailOpenMode(previousDetailMode);
        if (previousConfigUrl == null || previousConfigUrl.isBlank()) return;
        Config previous = Config.find(previousConfigUrl, 0);
        if (previousConfigId > 0) previous.setId(previousConfigId);
        reload(previous, false);
    }

    @Test
    public void completePayloadRendersStandaloneDetailWithoutKey() {
        Assume.assumeFalse(meta1Fixture());
        Setting.putDetailOpenMode(Setting.DETAIL_OPEN_ENHANCED);
        assertTextEventually(
                TmdbDetailActivity.class,
                "c16_keyless_complete",
                "C16 Keyless Complete",
                List.of("Keyless Complete TMDB", "Embedded keyless overview", "Keyless Actor"),
                true);
    }

    @Test
    public void completePayloadRendersNativeEnhancedDetailWithoutKey() {
        Assume.assumeFalse(meta1Fixture());
        Setting.putDetailOpenMode(Setting.DETAIL_OPEN_ORIGINAL_ENHANCED);
        assertTextEventually(
                VideoActivity.class,
                "c16_keyless_complete",
                "C16 Keyless Complete",
                List.of("Keyless Complete TMDB", "Embedded keyless overview", "Keyless Actor"),
                true);
    }

    @Test
    public void legacyPayloadKeepsSelectedEnhancedSkinWithoutKeyPrompt() {
        Assume.assumeFalse(meta1Fixture());
        Setting.putDetailOpenMode(Setting.DETAIL_OPEN_ENHANCED);
        assertTextEventually(
                TmdbDetailActivity.class,
                "c16_keyless_legacy",
                "Fight Club",
                List.of("Fight Club", "line-a", "正片"),
                false);
    }

    private static void reload(Config config, boolean required) throws Exception {
        CountDownLatch latch = new CountDownLatch(1);
        VodConfig.selectConfig(config.save(), new Callback() {
            @Override
            public void success() {
                latch.countDown();
            }

            @Override
            public void error(String msg) {
                latch.countDown();
            }
        });
        if (!latch.await(15, TimeUnit.SECONDS) && required) throw new AssertionError("fixture config timeout");
    }

    private static void assertTextEventually(Class<? extends android.app.Activity> activityClass, String key, String name,
                                             List<String> expectedTexts, boolean sourceTmdb) {
        Context context = ApplicationProvider.getApplicationContext();
        Intent intent = new Intent(context, activityClass)
                .putExtra("detail_mode", sourceTmdb ? Setting.getDetailOpenMode() : Setting.DETAIL_OPEN_ENHANCED)
                .putExtra("fusion", false)
                .putExtra("auto_play", false)
                .putExtra("key", key)
                .putExtra("id", key.replace('_', '-') + "-1")
                .putExtra("name", name)
                .putExtra("pic", "")
                .putExtra("mark", "");
        try (ActivityScenario<?> scenario = ActivityScenario.launch(intent)) {
            long deadline = SystemClock.uptimeMillis() + 20_000L;
            List<String> texts = new ArrayList<>();
            while (SystemClock.uptimeMillis() < deadline) {
                scenario.onActivity(activity -> {
                    texts.clear();
                    collectText(activity.findViewById(android.R.id.content), texts);
                });
                if (containsAll(texts, expectedTexts)) {
                    assertFalse("source-only page must not show a TMDB key prompt", contains(texts, "请先配置"));
                    return;
                }
                SystemClock.sleep(250L);
            }
            assertTrue("missing UI text for " + key + "; visible=" + texts, containsAll(texts, expectedTexts));
        }
    }

    private static boolean containsAll(List<String> texts, List<String> expectedTexts) {
        for (String expected : expectedTexts) if (!contains(texts, expected)) return false;
        return true;
    }

    private static boolean contains(List<String> texts, String expected) {
        return texts.stream().anyMatch(text -> text != null && text.contains(expected));
    }

    private static void collectText(View view, List<String> texts) {
        if (view == null || view.getVisibility() != View.VISIBLE) return;
        if (view instanceof TextView textView) {
            CharSequence text = textView.getText();
            if (text != null && !text.toString().isBlank()) texts.add(text.toString());
        }
        if (!(view instanceof ViewGroup group)) return;
        for (int i = 0; i < group.getChildCount(); i++) collectText(group.getChildAt(i), texts);
    }

    private static final String META1_BASE = "http://127.0.0.1:18581";
    private static final String META1_KEY = "meta-one-fixture";
    private static final String META1_ORDINARY = "meta1-ordinary";
    private static final String META1_EMBEDDED = "meta1-source";
    private static final String META1_TITLE = "META-1 Ordinary Detail";
    private static final String META1_OVERVIEW = "Ordinary fixture synopsis";
    private static final String META1_LINE = "Fixture Line A";
    private static final String META1_FIRST = "Raw Episode 01";
    private static final String META1_SECOND = "Raw Episode 02";
    private static final String META1_FIRST_URL = META1_BASE + "/video/first.mp4";
    private static final String META1_SECOND_URL = META1_BASE + "/video/second.mp4";

    private static boolean meta1Fixture() {
        return "true".equals(InstrumentationRegistry.getArguments().getString("meta1Fixture"));
    }

    static void requireMeta1Isolation() {
        Assume.assumeTrue("META-1 fixture was not explicitly requested", meta1Fixture());
        String pkg = InstrumentationRegistry.getInstrumentation().getTargetContext().getPackageName();
        assertTrue("Never run META-1 fixture against a user's package: " + pkg,
                pkg.equals("com.silent.android.webhtv.meta1phone") || pkg.equals("com.silent.android.webhtv.meta1tv"));
    }

    @Test
    public void ordinaryVodKeepsSelectedStandaloneSkinsWithSourceDisabled() throws Exception {
        Assume.assumeTrue(meta1Fixture());
        assertMeta1Route(Setting.DETAIL_OPEN_ENHANCED, TmdbDetailActivity.class, META1_ORDINARY, "ordinary-enhanced", META1_OVERVIEW);
        assertMeta1Route(Setting.DETAIL_OPEN_FUSION, TmdbDetailActivity.class, META1_ORDINARY, "ordinary-fusion", META1_OVERVIEW);
        assertMeta1Route(Setting.DETAIL_OPEN_PLAYER, TmdbDetailActivity.class, META1_ORDINARY, "ordinary-detail-play", META1_OVERVIEW);
    }

    @Test
    public void ordinaryVodKeepsNativeEnhancedAndNativePlaybackSeparate() throws Exception {
        Assume.assumeTrue(meta1Fixture());
        assertMeta1Route(Setting.DETAIL_OPEN_ORIGINAL_ENHANCED, VideoActivity.class, META1_ORDINARY, "ordinary-native-enhanced", "Fixture Actor");
        assertMeta1Route(Setting.DETAIL_OPEN_DIRECT, VideoActivity.class, META1_ORDINARY, null, null);
    }

    @Test
    public void sourcePayloadStillRendersWithoutCredentials() throws Exception {
        Assume.assumeTrue(meta1Fixture());
        Setting.putTmdbEnabled(true);
        assertMeta1Route(Setting.DETAIL_OPEN_ENHANCED, TmdbDetailActivity.class, META1_EMBEDDED, "embedded-tmdb", "Embedded fixture synopsis");
    }

    private static void assertMeta1Route(int mode, Class<? extends Activity> expected, String id,
                                         String screenshot, String expectedText) throws Exception {
        boolean embedded = META1_EMBEDDED.equals(id);
        String title = embedded ? "META-1 Embedded Detail" : META1_TITLE;
        Setting.putDetailOpenMode(mode);
        assertEquals(mode, Setting.getDetailOpenMode());
        assertEquals("skin must not mutate the TMDB source switch", embedded, Setting.isTmdbEnabled());
        var instrumentation = InstrumentationRegistry.getInstrumentation();
        try (ActivityScenario<AppBrandingActivity> host = ActivityScenario.launch(AppBrandingActivity.class)) {
            host.onActivity(a -> VideoActivity.start(a, META1_KEY, id, title));
            Activity[] detail = new Activity[1];
            List<String> texts = new ArrayList<>();
            boolean[] complete = {false};
            long deadline = SystemClock.uptimeMillis() + 20_000L;
            try {
                while (SystemClock.uptimeMillis() < deadline) {
                    instrumentation.runOnMainSync(() -> {
                        detail[0] = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).stream()
                                .filter(a -> a instanceof TmdbDetailActivity || a instanceof VideoActivity)
                                .findFirst().orElse(null);
                        Activity a = detail[0];
                        if (a == null) return;
                        Vod raw = (Vod) field(a, a instanceof VideoActivity ? "mVod" : "vod");
                        if (raw == null || !id.equals(raw.getId()) || raw.getFlags().isEmpty()) return;
                        assertEquals("route for mode " + mode, expected, a.getClass());
                        if (a instanceof VideoActivity) {
                            if (!Integer.valueOf(mode).equals(field(a, "runtimeDetailMode"))) return;
                        } else {
                            DetailRuntimeModePolicy.Decision decision = (DetailRuntimeModePolicy.Decision) field(a, "activeRuntimeDecision");
                            if (decision == null) return;
                            assertEquals(mode, decision.runtimeMode());
                            assertFalse("keyless detail must not allow TMDB requests", decision.networkAllowed());
                        }
                        texts.clear();
                        collectText(a.findViewById(android.R.id.content), texts);
                        if (expectedText != null && (!contains(texts, title) || !contains(texts, expectedText))) return;
                        assertFalse("unexpected credential prompt", contains(texts, "请先配置"));
                        assertMeta1Playback(raw, embedded);
                        complete[0] = true;
                    });
                    if (complete[0]) {
                        if (screenshot != null) captureMeta1(screenshot);
                        return;
                    }
                    SystemClock.sleep(150);
                }
                assertTrue("fixture detail missing for mode " + mode + "; visible=" + texts, complete[0]);
            } finally {
                if (detail[0] != null) instrumentation.runOnMainSync(detail[0]::finish);
            }
        }
    }

    private static void assertMeta1Playback(Vod raw, boolean embedded) {
        if (embedded) {
            assertNotNull("embedded source payload missing", raw.getTmdb());
            assertEquals(550, raw.getTmdb().getTmdbId());
        } else assertNull("ordinary Vod must not acquire a fabricated payload", raw.getTmdb());
        assertEquals(META1_LINE, raw.getPlayFrom());
        assertEquals(META1_FIRST + "$" + META1_FIRST_URL + "#" + META1_SECOND + "$" + META1_SECOND_URL, raw.getPlayUrl());
        List<Episode> episodes = raw.getFlags().get(0).getEpisodes();
        assertEquals(2, episodes.size());
        assertEquals(META1_FIRST, episodes.get(0).getName());
        assertEquals(META1_SECOND, episodes.get(1).getName());
        assertEquals(META1_FIRST_URL, episodes.get(0).getUrl());
        assertEquals(META1_SECOND_URL, episodes.get(1).getUrl());
    }

    private static Object field(Activity activity, String name) {
        try {
            Field field = activity.getClass().getDeclaredField(name);
            field.setAccessible(true);
            return field.get(activity);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError("Cannot inspect " + name, e);
        }
    }

    static void captureMeta1(String name) throws Exception {
        var instrumentation = InstrumentationRegistry.getInstrumentation();
        SystemClock.sleep(300);
        Bitmap image = instrumentation.getUiAutomation().takeScreenshot();
        assertNotNull("no screenshot for " + name, image);
        File dir = instrumentation.getTargetContext().getExternalFilesDir("meta1-evidence");
        assertNotNull("external app evidence directory unavailable", dir);
        try (FileOutputStream output = new FileOutputStream(new File(dir, name + ".png"))) {
            assertTrue("could not write " + name, image.compress(Bitmap.CompressFormat.PNG, 100, output));
        } finally {
            image.recycle();
        }
    }
}
