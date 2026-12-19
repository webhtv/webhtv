package com.fongmi.android.tv.ui.activity;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.os.SystemClock;
import android.view.KeyEvent;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.TextView;

import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentActivity;
import androidx.recyclerview.widget.RecyclerView;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry;
import androidx.test.runner.lifecycle.Stage;

import com.fongmi.android.tv.R;
import com.fongmi.android.tv.api.config.VodConfig;
import com.fongmi.android.tv.bean.Config;
import com.fongmi.android.tv.bean.Episode;
import com.fongmi.android.tv.bean.TmdbConfig;
import com.fongmi.android.tv.bean.Vod;
import com.fongmi.android.tv.impl.Callback;
import com.fongmi.android.tv.metadata.DetailMetadata;
import com.fongmi.android.tv.metadata.DetailMetadata.Candidate;
import com.fongmi.android.tv.metadata.DetailMetadata.Identity;
import com.fongmi.android.tv.metadata.DetailMetadata.MediaType;
import com.fongmi.android.tv.metadata.DetailMetadata.Query;
import com.fongmi.android.tv.metadata.DetailMetadata.Rating;
import com.fongmi.android.tv.metadata.DetailMetadata.Resource;
import com.fongmi.android.tv.metadata.DetailMetadata.Source;
import com.fongmi.android.tv.metadata.MetadataAccess;
import com.fongmi.android.tv.metadata.MetadataPreferences;
import com.fongmi.android.tv.metadata.MetadataProvider;
import com.fongmi.android.tv.metadata.MetadataRepository;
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
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

@RunWith(AndroidJUnit4.class)
public class Meta2DetailMetadataDeviceTest {

    private static final String BASE = "http://127.0.0.1:18582";
    private static final String CONFIG_A_URL = BASE + "/config1.json";
    private static final String CONFIG_B_URL = BASE + "/config2.json";
    private static final String CONFIG_A_KEY = "meta2-cfg-a";
    private static final String CONFIG_B_KEY = "meta2-cfg-b";
    private static final String SITE_KEY = "meta-two-fixture";
    private static final String VOD_ID = "meta2-vod-1";
    private static final String RAW_TITLE = "META-2 Raw Source Title";
    private static final String RAW_LINE = "Fixture Line A";
    private static final String RAW_EP_1 = "Raw Episode 01";
    private static final String RAW_EP_2 = "Raw Episode 02";
    private static final String RAW_URL_1 = BASE + "/video/first.mp4";
    private static final String RAW_URL_2 = BASE + "/video/second.mp4";

    private static final String DOUBAN_TITLE = "Douban Matched Title";
    private static final String DOUBAN_OVERVIEW = "Douban fake overview for META-2";
    private static final String BANGUMI_TITLE = "Bangumi Matched Title";
    private static final String BANGUMI_OVERVIEW = "Bangumi fake overview for META-2";

    private Map<Source, MetadataProvider> savedProviders;
    private boolean isolated;
    private boolean prevMetaEnabled;
    private boolean prevDoubanEnabled;
    private boolean prevBangumiEnabled;
    private boolean prevTmdbEnabled;
    private String prevTmdbConfig;
    private int prevDetailMode;
    private boolean capturedDialog;
    private boolean capturedStandalone;
    private boolean capturedNative;

    @Before
    public void setUp() throws Exception {
        Assume.assumeTrue("META-2 fixture was not explicitly requested",
                "true".equals(InstrumentationRegistry.getArguments().getString("meta2Fixture")));
        String pkg = InstrumentationRegistry.getInstrumentation().getTargetContext().getPackageName();
        assertTrue("Never run META-2 fixture against non-isolated package: " + pkg,
                pkg.equals("com.silent.android.webhtv.meta2phone") || pkg.equals("com.silent.android.webhtv.meta2tv"));

        prevMetaEnabled = MetadataPreferences.isEnabled();
        prevDoubanEnabled = MetadataPreferences.isSourceEnabled(Source.DOUBAN);
        prevBangumiEnabled = MetadataPreferences.isSourceEnabled(Source.BANGUMI);
        prevTmdbEnabled = Setting.isTmdbEnabled();
        prevTmdbConfig = Setting.getTmdbConfig();
        prevDetailMode = Setting.getDetailOpenMode();

        isolated = true;
        Setting.putTmdbConfig("");
        Setting.putTmdbEnabled(false);
        MetadataPreferences.setEnabled(true);
        MetadataPreferences.setSourceEnabled(Source.DOUBAN, true);
        MetadataPreferences.setSourceEnabled(Source.BANGUMI, true);

        injectFakeProviders();
        MetadataAccess.repository().clearCache();
        MetadataAccess.repository().clear(new Resource(CONFIG_A_KEY, SITE_KEY, VOD_ID));
        MetadataAccess.repository().clear(new Resource(CONFIG_B_KEY, SITE_KEY, VOD_ID));

        loadConfig(CONFIG_A_URL, CONFIG_A_KEY, "META-2 Fixture A");
        assertFalse("META-2 site did not load", VodConfig.get().getSite(SITE_KEY).isEmpty());
        assertFalse("fixture must not have TMDB credentials", TmdbConfig.effectiveCurrent().isReady());
    }

    @After
    public void tearDown() {
        if (!isolated) return;
        try {
            MetadataAccess.repository().clear(new Resource(CONFIG_A_KEY, SITE_KEY, VOD_ID));
            MetadataAccess.repository().clear(new Resource(CONFIG_B_KEY, SITE_KEY, VOD_ID));
            MetadataAccess.repository().clearCache();
            restoreProviders();
        } finally {
            MetadataPreferences.setEnabled(prevMetaEnabled);
            MetadataPreferences.setSourceEnabled(Source.DOUBAN, prevDoubanEnabled);
            MetadataPreferences.setSourceEnabled(Source.BANGUMI, prevBangumiEnabled);
            Setting.putTmdbEnabled(prevTmdbEnabled);
            Setting.putTmdbConfig(prevTmdbConfig);
            Setting.putDetailOpenMode(prevDetailMode);
        }
    }

    @Test
    public void standaloneModesSupportCrossSourceMatchAndPreserveRawPlayback() throws Exception {
        verifyStandaloneMatch(Setting.DETAIL_OPEN_ENHANCED, Source.DOUBAN, DOUBAN_TITLE, DOUBAN_OVERVIEW, "9.1", false);
        verifyStandaloneMatch(Setting.DETAIL_OPEN_FUSION, Source.BANGUMI, BANGUMI_TITLE, BANGUMI_OVERVIEW, "8.7", true);
        verifyStandaloneMatch(Setting.DETAIL_OPEN_PLAYER, Source.DOUBAN, DOUBAN_TITLE, DOUBAN_OVERVIEW, "9.1", false);
    }

    @Test
    public void nativeAndDirectModesAllowVisibleMatchActionWithoutTmdbKey() throws Exception {
        verifyNativeMatch(Setting.DETAIL_OPEN_ORIGINAL_ENHANCED, true);
        verifyNativeMatch(Setting.DETAIL_OPEN_DIRECT, false);
    }

    @Test
    public void twoConfigResourceScopeIsolatesPinsAndResetPreservesOtherSettings() throws Exception {
        Setting.putDetailOpenMode(Setting.DETAIL_OPEN_ENHANCED);
        Setting.putTmdbEnabled(false);

        loadConfig(CONFIG_A_URL, CONFIG_A_KEY, "META-2 Fixture A");
        openAndPinInStandalone(Setting.DETAIL_OPEN_ENHANCED, Source.DOUBAN, DOUBAN_TITLE, DOUBAN_OVERVIEW, false);

        loadConfig(CONFIG_B_URL, CONFIG_B_KEY, "META-2 Fixture B");
        assertStandaloneDisplays(Setting.DETAIL_OPEN_ENHANCED, RAW_TITLE, "Raw source overview", false);
        openAndPinInStandalone(Setting.DETAIL_OPEN_ENHANCED, Source.BANGUMI, BANGUMI_TITLE, BANGUMI_OVERVIEW, false);
        assertEquals(Source.DOUBAN, MetadataAccess.repository().pinned(new Resource(CONFIG_A_KEY, SITE_KEY, VOD_ID)).source());
        assertEquals(Source.BANGUMI, MetadataAccess.repository().pinned(new Resource(CONFIG_B_KEY, SITE_KEY, VOD_ID)).source());

        loadConfig(CONFIG_A_URL, CONFIG_A_KEY, "META-2 Fixture A");
        assertStandaloneDisplays(Setting.DETAIL_OPEN_ENHANCED, DOUBAN_TITLE, DOUBAN_OVERVIEW, true);
        assertNull(MetadataAccess.repository().pinned(new Resource(CONFIG_A_KEY, SITE_KEY, VOD_ID)));
        assertEquals(Source.BANGUMI, MetadataAccess.repository().pinned(new Resource(CONFIG_B_KEY, SITE_KEY, VOD_ID)).source());

        loadConfig(CONFIG_B_URL, CONFIG_B_KEY, "META-2 Fixture B");
        assertStandaloneDisplays(Setting.DETAIL_OPEN_ENHANCED, BANGUMI_TITLE, BANGUMI_OVERVIEW, true);
        assertNull(MetadataAccess.repository().pinned(new Resource(CONFIG_B_KEY, SITE_KEY, VOD_ID)));

        assertEquals("detail mode must stay unchanged", Setting.DETAIL_OPEN_ENHANCED, Setting.getDetailOpenMode());
        assertFalse("TMDB switch must stay off", Setting.isTmdbEnabled());
    }

    @Test
    public void settingsMasterAndIndividualTogglesPersistAndLeaveOtherControlsIntact() throws Exception {
        var instrumentation = InstrumentationRegistry.getInstrumentation();
        var context = instrumentation.getTargetContext();
        boolean phone = context.getPackageName().endsWith(".meta2phone");

        Setting.putDetailOpenMode(Setting.DETAIL_OPEN_ENHANCED);
        Setting.putTmdbEnabled(false);
        MetadataPreferences.setEnabled(true);
        MetadataPreferences.setSourceEnabled(Source.DOUBAN, true);
        MetadataPreferences.setSourceEnabled(Source.BANGUMI, true);

        Intent root = new Intent().setClassName(context, "com.fongmi.android.tv.ui.activity."
                + (phone ? "HomeActivity" : "SettingActivity"));
        if (phone) root.putExtra("nav_position", 1);
        try (ActivityScenario<Activity> scenario = ActivityScenario.launch(root)) {
            try {
                clickSettingsView("tmdb");
                awaitSettingsView("metadataEnabled");
            awaitSettingsView("metadataDouban");
            awaitSettingsView("metadataBangumi");
            capture("meta2-settings");

            clickSettingsView("metadataDouban");
            assertFalse("Douban toggle should turn off", MetadataPreferences.isSourceEnabled(Source.DOUBAN));
            assertTrue("Master toggle should remain on", MetadataPreferences.isEnabled());
            assertTrue("Bangumi toggle should remain on", MetadataPreferences.isSourceEnabled(Source.BANGUMI));

            clickSettingsView("metadataBangumi");
            assertFalse("Bangumi toggle should turn off", MetadataPreferences.isSourceEnabled(Source.BANGUMI));

            clickSettingsView("metadataEnabled");
            assertFalse("Master toggle should turn off", MetadataPreferences.isEnabled());
            awaitGone("metadataDouban");
            awaitGone("metadataBangumi");
            assertEquals(Setting.DETAIL_OPEN_ENHANCED, Setting.getDetailOpenMode());
            assertFalse(Setting.isTmdbEnabled());

            clickSettingsView("metadataEnabled");
            assertTrue("Master toggle should turn back on", MetadataPreferences.isEnabled());
            awaitSettingsView("metadataDouban");
            awaitSettingsView("metadataBangumi");

            pressBack(instrumentation);
            clickSettingsView("tmdb");
            awaitSettingsView("metadataEnabled");
            assertFalse("Douban off state should persist", MetadataPreferences.isSourceEnabled(Source.DOUBAN));
            assertFalse("Bangumi off state should persist", MetadataPreferences.isSourceEnabled(Source.BANGUMI));
            } finally {
                finishResumed(instrumentation);
            }
        }
    }

    private void verifyStandaloneMatch(int mode, Source source, String expectedTitle, String expectedOverview,
                                       String expectedRating, boolean resetAfter) throws Exception {
        MetadataAccess.repository().clear(new Resource(CONFIG_A_KEY, SITE_KEY, VOD_ID));
        Setting.putDetailOpenMode(mode);
        var instrumentation = InstrumentationRegistry.getInstrumentation();
        try (ActivityScenario<AppBrandingActivity> host = ActivityScenario.launch(AppBrandingActivity.class)) {
            host.onActivity(a -> VideoActivity.start(a, SITE_KEY, VOD_ID, RAW_TITLE));
            Activity detail = awaitDetailActivity(TmdbDetailActivity.class, mode);
            try {
                awaitDetailText(detail, RAW_TITLE);
                int actionId = mode == Setting.DETAIL_OPEN_FUSION ? R.id.rematchFusion : R.id.rematch;
                clickDialogOrActivityView(actionId, null);
                selectSourceAndPin(source, expectedTitle);
                awaitDetailText(detail, expectedTitle);
                awaitDetailText(detail, expectedOverview);
                awaitDetailText(detail, expectedRating);
                awaitDetailText(detail, source == Source.DOUBAN ? "Douban Actor" : "Bangumi VA");
                awaitDetailText(detail, source == Source.DOUBAN ? "Douban Genre" : "Bangumi Genre");
                assertRawVodPreserved(detail, false);
                invokeBindRatings(instrumentation, detail);
                awaitDetailText(detail, expectedRating);
                awaitDetailText(detail, source == Source.DOUBAN
                        ? InstrumentationRegistry.getInstrumentation().getTargetContext().getString(R.string.metadata_match_source_douban)
                        : InstrumentationRegistry.getInstrumentation().getTargetContext().getString(R.string.metadata_match_source_bangumi));
                if (!capturedStandalone && mode == Setting.DETAIL_OPEN_ENHANCED) {
                    capturedStandalone = true;
                    capture("meta2-standalone-matched");
                }
                if (resetAfter) {
                    clickDialogOrActivityView(actionId, null);
                    resetByVisibleTap();
                    awaitDetailText(detail, RAW_TITLE);
                    assertNull(MetadataAccess.repository().pinned(new Resource(CONFIG_A_KEY, SITE_KEY, VOD_ID)));
                }
            } finally {
                finishActivity(instrumentation, detail);
            }
        }
    }

    private void openAndPinInStandalone(int mode, Source source, String expectedTitle, String expectedOverview, boolean resetAfter) throws Exception {
        Setting.putDetailOpenMode(mode);
        var instrumentation = InstrumentationRegistry.getInstrumentation();
        try (ActivityScenario<AppBrandingActivity> host = ActivityScenario.launch(AppBrandingActivity.class)) {
            host.onActivity(a -> VideoActivity.start(a, SITE_KEY, VOD_ID, RAW_TITLE));
            Activity detail = awaitDetailActivity(TmdbDetailActivity.class, mode);
            try {
                awaitDetailText(detail, RAW_TITLE);
                clickDialogOrActivityView(mode == Setting.DETAIL_OPEN_FUSION ? R.id.rematchFusion : R.id.rematch, null);
                selectSourceAndPin(source, expectedTitle);
                awaitDetailText(detail, expectedTitle);
                awaitDetailText(detail, expectedOverview);
                if (resetAfter) {
                    clickDialogOrActivityView(R.id.rematch, null);
                    resetByVisibleTap();
                    awaitDetailText(detail, RAW_TITLE);
                }
            } finally {
                finishActivity(instrumentation, detail);
            }
        }
    }

    private void assertStandaloneDisplays(int mode, String expectedTitle, String expectedOverview, boolean resetAtEnd) throws Exception {
        Setting.putDetailOpenMode(mode);
        var instrumentation = InstrumentationRegistry.getInstrumentation();
        try (ActivityScenario<AppBrandingActivity> host = ActivityScenario.launch(AppBrandingActivity.class)) {
            host.onActivity(a -> VideoActivity.start(a, SITE_KEY, VOD_ID, RAW_TITLE));
            Activity detail = awaitDetailActivity(TmdbDetailActivity.class, mode);
            try {
                awaitDetailText(detail, expectedTitle);
                awaitDetailText(detail, expectedOverview);
                assertRawVodPreserved(detail, false);
                if (resetAtEnd) {
                    clickDialogOrActivityView(R.id.rematch, null);
                    resetByVisibleTap();
                    awaitDetailText(detail, RAW_TITLE);
                }
            } finally {
                finishActivity(instrumentation, detail);
            }
        }
    }

    private void verifyNativeMatch(int mode, boolean captureShot) throws Exception {
        MetadataAccess.repository().clear(new Resource(CONFIG_A_KEY, SITE_KEY, VOD_ID));
        Setting.putDetailOpenMode(mode);
        var instrumentation = InstrumentationRegistry.getInstrumentation();
        var context = instrumentation.getTargetContext();
        String actionLabel = context.getString(R.string.metadata_match_action);
        try (ActivityScenario<AppBrandingActivity> host = ActivityScenario.launch(AppBrandingActivity.class)) {
            host.onActivity(a -> VideoActivity.start(a, SITE_KEY, VOD_ID, RAW_TITLE));
            Activity detail = awaitDetailActivity(VideoActivity.class, mode);
            try {
                awaitDetailText(detail, RAW_TITLE);
                clickNativeMatchEntry(actionLabel);
                selectSourceAndPin(Source.DOUBAN, DOUBAN_TITLE);
                awaitDetailText(detail, DOUBAN_TITLE);
                awaitDetailText(detail, DOUBAN_OVERVIEW);
                awaitDetailText(detail, "Douban Actor");
                assertRawVodPreserved(detail, true);
                if (captureShot && !capturedNative) {
                    capturedNative = true;
                    capture("meta2-native-enhanced-matched");
                }
                Resource resource = MetadataAccess.currentResource(SITE_KEY, VOD_ID);
                Identity pinned = MetadataAccess.repository().pinned(resource);
                assertNotNull(pinned);
                clickNativeMatchEntry(actionLabel);
                assertFooterFullyVisible();
                tapVisibleFooter(R.id.cancel);
                awaitMatchDismissed();
                assertEquals("Cancel must preserve pin", pinned, MetadataAccess.repository().pinned(resource));
                awaitDetailText(detail, DOUBAN_TITLE);
                clickNativeMatchEntry(actionLabel);
                resetByVisibleTap();
                awaitDetailText(detail, RAW_TITLE);
                assertRawVodPreserved(detail, true);
            } finally {
                finishActivity(instrumentation, detail);
            }
        }
    }

    private void selectSourceAndPin(Source targetSource, String expectedCandidateTitle) throws Exception {
        awaitWindowViewById(R.id.sourceTmdb);
        awaitWindowViewById(R.id.sourceDouban);
        awaitWindowViewById(R.id.sourceBangumi);

        // Verify TMDB is visible and shows Not configured when keyless.
        String tmdbLabel = readWindowViewText(R.id.sourceTmdb);
        String notConfigured = InstrumentationRegistry.getInstrumentation().getTargetContext()
                .getString(R.string.metadata_match_status_not_configured);
        assertTrue("TMDB tab should show Not configured: " + tmdbLabel, tmdbLabel.contains(notConfigured));

        clickWindowViewById(R.id.sourceTmdb);
        String unavailableHint = InstrumentationRegistry.getInstrumentation().getTargetContext()
                .getString(R.string.metadata_match_unavailable_hint);
        awaitWindowViewText(R.id.status, unavailableHint);

        int tabId = targetSource == Source.DOUBAN ? R.id.sourceDouban : R.id.sourceBangumi;
        clickWindowViewById(tabId);
        setWindowEditText(R.id.query, "Fake Query");
        clickWindowViewById(R.id.querySearch);
        awaitWindowCandidateText(expectedCandidateTitle);
        if (!capturedDialog) {
            capturedDialog = true;
            capture("meta2-match-dialog");
        }
        assertFooterFullyVisible();
        clickWindowCandidateText(expectedCandidateTitle);
    }

    private void clickNativeMatchEntry(String actionLabel) {
        long deadline = SystemClock.uptimeMillis() + 8_000L;
        while (SystemClock.uptimeMillis() < deadline) {
            if (tryClickVisibleByIdOrDesc(R.id.tmdbRematch, actionLabel)) {
                // If mobile header rematch opened a ChoiceDialog first, click the generic option.
                SystemClock.sleep(250);
                if (findWindowViewById(R.id.sourceTmdb) == null) {
                    tryClickWindowText(actionLabel);
                }
                return;
            }
            SystemClock.sleep(150);
        }
        throw new AssertionError("No visible match action found for " + actionLabel);
    }

    private void injectFakeProviders() throws Exception {
        MetadataRepository repo = MetadataAccess.repository();
        Field field = MetadataRepository.class.getDeclaredField("providers");
        field.setAccessible(true);
        @SuppressWarnings("unchecked")
        Map<Source, MetadataProvider> map = (Map<Source, MetadataProvider>) field.get(repo);
        savedProviders = new EnumMap<>(Source.class);
        savedProviders.putAll(map);
        map.put(Source.DOUBAN, new FakeProvider(Source.DOUBAN, "101", DOUBAN_TITLE, DOUBAN_OVERVIEW, 2021, "Douban Genre", "Douban Region", "Douban Actor", "Douban Director", 9.1));
        map.put(Source.BANGUMI, new FakeProvider(Source.BANGUMI, "202", BANGUMI_TITLE, BANGUMI_OVERVIEW, 2022, "Bangumi Genre", "Japan", "Bangumi VA", "Bangumi Director", 8.7));
    }

    private void restoreProviders() {
        if (savedProviders == null) return;
        try {
            MetadataRepository repo = MetadataAccess.repository();
            Field field = MetadataRepository.class.getDeclaredField("providers");
            field.setAccessible(true);
            @SuppressWarnings("unchecked")
            Map<Source, MetadataProvider> map = (Map<Source, MetadataProvider>) field.get(repo);
            map.clear();
            map.putAll(savedProviders);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError("Failed to restore providers", e);
        }
    }

    private static final class FakeProvider implements MetadataProvider {
        private final Source source;
        private final String numericId;
        private final String title;
        private final String overview;
        private final int year;
        private final String genre;
        private final String region;
        private final String actors;
        private final String directors;
        private final double rating;

        FakeProvider(Source source, String numericId, String title, String overview, int year,
                     String genre, String region, String actors, String directors, double rating) {
            this.source = source;
            this.numericId = numericId;
            this.title = title;
            this.overview = overview;
            this.year = year;
            this.genre = genre;
            this.region = region;
            this.actors = actors;
            this.directors = directors;
            this.rating = rating;
        }

        @Override
        public Source source() {
            return source;
        }

        @Override
        public List<Candidate> search(Resource resource, Query query) {
            Identity id = new Identity(source, MediaType.MOVIE, numericId);
            return List.of(new Candidate(id, title, year, ""));
        }

        @Override
        public DetailMetadata detail(Resource resource, Identity identity, String language) {
            if (!numericId.equals(identity.id())) return null;
            return new DetailMetadata(title, overview, "", "", year, genre, region, actors, directors,
                    new Rating(source, rating, 10));
        }
    }

    private static void loadConfig(String url, String interfaceKey, String name) throws Exception {
        Config config = Config.find(url, 0).url(url).name(name).interfaceKey(interfaceKey).save();
        CountDownLatch latch = new CountDownLatch(1);
        VodConfig.selectConfig(config, new Callback() {
            @Override public void success() { latch.countDown(); }
            @Override public void error(String msg) { latch.countDown(); }
        });
        if (!latch.await(15, TimeUnit.SECONDS)) throw new AssertionError("fixture config timeout: " + url);
    }

    private static Activity awaitDetailActivity(Class<? extends Activity> expectedClass, int mode) {
        var instrumentation = InstrumentationRegistry.getInstrumentation();
        Activity[] result = new Activity[1];
        long deadline = SystemClock.uptimeMillis() + 20_000L;
        while (SystemClock.uptimeMillis() < deadline) {
            instrumentation.runOnMainSync(() -> {
                Activity a = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).stream()
                        .filter(expectedClass::isInstance)
                        .findFirst().orElse(null);
                if (a == null) return;
                Vod raw = (Vod) field(a, a instanceof VideoActivity ? "mVod" : "vod");
                if (raw == null || !VOD_ID.equals(raw.getId()) || raw.getFlags().isEmpty()) return;
                if (a instanceof VideoActivity) {
                    if (!Integer.valueOf(mode).equals(field(a, "runtimeDetailMode"))) return;
                }
                result[0] = a;
            });
            if (result[0] != null) return result[0];
            SystemClock.sleep(150);
        }
        throw new AssertionError("Timed out waiting for " + expectedClass.getSimpleName() + " mode=" + mode);
    }

    private static void awaitDetailText(Activity activity, String expected) {
        var instrumentation = InstrumentationRegistry.getInstrumentation();
        List<String> texts = new ArrayList<>();
        long deadline = SystemClock.uptimeMillis() + 12_000L;
        while (SystemClock.uptimeMillis() < deadline) {
            instrumentation.runOnMainSync(() -> {
                texts.clear();
                collectText(activity.findViewById(android.R.id.content), texts);
            });
            if (texts.stream().anyMatch(t -> t != null && t.contains(expected))) return;
            SystemClock.sleep(150);
        }
        throw new AssertionError("Missing text [" + expected + "] in " + activity.getClass().getSimpleName() + "; visible=" + texts);
    }

    private static void assertRawVodPreserved(Activity activity, boolean isVideoActivity) {
        Vod[] captured = new Vod[1];
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() ->
                captured[0] = (Vod) field(activity, isVideoActivity ? "mVod" : "vod"));
        Vod raw = captured[0];
        assertNotNull(raw);
        assertNull("raw Vod must not acquire fake TMDB payload", raw.getTmdb());
        assertEquals(RAW_LINE, raw.getPlayFrom());
        assertEquals(RAW_EP_1 + "$" + RAW_URL_1 + "#" + RAW_EP_2 + "$" + RAW_URL_2, raw.getPlayUrl());
        List<Episode> episodes = raw.getFlags().get(0).getEpisodes();
        assertEquals(2, episodes.size());
        assertEquals(RAW_EP_1, episodes.get(0).getName());
        assertEquals(RAW_EP_2, episodes.get(1).getName());
        assertEquals(RAW_URL_1, episodes.get(0).getUrl());
        assertEquals(RAW_URL_2, episodes.get(1).getUrl());
    }

    private static void clickDialogOrActivityView(int id, String fallbackDesc) {
        long deadline = SystemClock.uptimeMillis() + 8_000L;
        while (SystemClock.uptimeMillis() < deadline) {
            if (tryClickVisibleByIdOrDesc(id, fallbackDesc)) return;
            SystemClock.sleep(150);
        }
        throw new AssertionError("Clickable view not found for id=" + id);
    }

    private static boolean tryClickVisibleByIdOrDesc(int id, String desc) {
        boolean[] clicked = {false};
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            for (View root : windowRootsReversed()) {
                View target = id != 0 ? root.findViewById(id) : null;
                if (target != null && target.isShown()) {
                    clicked[0] = target.performClick();
                    if (clicked[0]) return;
                }
                if (desc != null) {
                    View byDesc = findByDesc(root, desc);
                    if (byDesc != null && byDesc.isShown()) {
                        clicked[0] = byDesc.performClick();
                        if (clicked[0]) return;
                    }
                }
            }
        });
        return clicked[0];
    }

    private static boolean tryClickWindowText(String text) {
        boolean[] clicked = {false};
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            for (View root : windowRootsReversed()) {
                View target = findByText(root, text);
                if (target != null && target.isShown()) {
                    clicked[0] = target.performClick();
                    if (clicked[0]) return;
                }
            }
        });
        return clicked[0];
    }

    private static View awaitWindowViewById(int id) {
        long deadline = SystemClock.uptimeMillis() + 8_000L;
        while (SystemClock.uptimeMillis() < deadline) {
            View found = findWindowViewById(id);
            if (found != null) return found;
            SystemClock.sleep(100);
        }
        throw new AssertionError("Window view not visible: " + id);
    }

    private static View findWindowViewById(int id) {
        View[] result = new View[1];
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            for (View root : windowRootsReversed()) {
                View v = root.findViewById(id);
                if (v != null && v.isShown()) {
                    result[0] = v;
                    return;
                }
            }
        });
        return result[0];
    }

    private static final class ScreenBounds {
        final Rect full = new Rect();
        final Rect visible = new Rect();
        final Rect frame = new Rect();
        boolean shown;
        boolean enabled;
        boolean intersects;
    }

    private static ScreenBounds assertFullyVisible(int id) {
        View view = awaitWindowViewById(id);
        ScreenBounds sample = new ScreenBounds();
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            int[] screen = new int[2];
            int[] window = new int[2];
            view.getLocationOnScreen(screen);
            view.getLocationInWindow(window);
            sample.full.set(screen[0], screen[1], screen[0] + view.getWidth(), screen[1] + view.getHeight());
            sample.intersects = view.getGlobalVisibleRect(sample.visible);
            sample.visible.offset(screen[0] - window[0], screen[1] - window[1]);
            view.getWindowVisibleDisplayFrame(sample.frame);
            sample.shown = view.isShown();
            sample.enabled = view.isEnabled();
        });
        String evidence = "id=" + id + " full=" + sample.full + " visible=" + sample.visible + " frame=" + sample.frame;
        assertTrue("Footer is not displayed: " + evidence, sample.shown && sample.enabled && sample.intersects);
        assertFalse("Footer has no area: " + evidence, sample.full.isEmpty());
        assertEquals("Footer is clipped: " + evidence, sample.full, sample.visible);
        assertTrue("Footer is outside visible window: " + evidence, sample.frame.contains(sample.full));
        return sample;
    }

    private static void assertFooterFullyVisible() {
        assertFullyVisible(R.id.reset);
        assertFullyVisible(R.id.cancel);
    }

    private static void tapVisibleFooter(int id) {
        ScreenBounds bounds = assertFullyVisible(id);
        var automation = InstrumentationRegistry.getInstrumentation().getUiAutomation();
        long now = SystemClock.uptimeMillis();
        MotionEvent down = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN,
                bounds.full.exactCenterX(), bounds.full.exactCenterY(), 0);
        MotionEvent up = MotionEvent.obtain(now, now + 40, MotionEvent.ACTION_UP,
                bounds.full.exactCenterX(), bounds.full.exactCenterY(), 0);
        down.setSource(InputDevice.SOURCE_TOUCHSCREEN);
        up.setSource(InputDevice.SOURCE_TOUCHSCREEN);
        try {
            assertTrue("Touch DOWN injection failed", automation.injectInputEvent(down, true));
            assertTrue("Touch UP injection failed", automation.injectInputEvent(up, true));
        } finally {
            down.recycle();
            up.recycle();
        }
    }

    private static void resetByVisibleTap() {
        Resource resource = MetadataAccess.currentResource(SITE_KEY, VOD_ID);
        assertNotNull("Reset scenario requires existing pin", MetadataAccess.repository().pinned(resource));
        assertFooterFullyVisible();
        tapVisibleFooter(R.id.reset);
        awaitMatchDismissed();
        assertNull("Physical Reset tap must clear current pin", MetadataAccess.repository().pinned(resource));
    }

    private static void awaitMatchDismissed() {
        long deadline = SystemClock.uptimeMillis() + 5_000L;
        while (SystemClock.uptimeMillis() < deadline) {
            if (findWindowViewById(R.id.sourceTmdb) == null) return;
            SystemClock.sleep(100);
        }
        throw new AssertionError("Match dialog did not dismiss after physical footer tap");
    }

    private static void clickWindowViewById(int id) {
        View v = awaitWindowViewById(id);
        boolean[] clicked = {false};
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> clicked[0] = v.performClick());
        assertTrue("View not clickable: " + id, clicked[0]);
    }

    private static String readWindowViewText(int id) {
        View v = awaitWindowViewById(id);
        String[] text = {""};
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            if (v instanceof TextView tv && tv.getText() != null) text[0] = tv.getText().toString();
        });
        return text[0];
    }

    private static void awaitWindowViewText(int id, String expected) {
        long deadline = SystemClock.uptimeMillis() + 8_000L;
        while (SystemClock.uptimeMillis() < deadline) {
            if (readWindowViewText(id).contains(expected)) return;
            SystemClock.sleep(100);
        }
        throw new AssertionError("Expected text [" + expected + "] in view " + id + " but got [" + readWindowViewText(id) + "]");
    }

    private static void setWindowEditText(int id, String value) {
        View v = awaitWindowViewById(id);
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> ((EditText) v).setText(value));
    }

    private static void awaitWindowCandidateText(String expectedTitle) {
        long deadline = SystemClock.uptimeMillis() + 8_000L;
        while (SystemClock.uptimeMillis() < deadline) {
            boolean[] found = {false};
            InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
                View recycler = null;
                for (View root : windowRootsReversed()) {
                    View v = root.findViewById(R.id.recycler);
                    if (v != null && v.isShown()) { recycler = v; break; }
                }
                if (recycler instanceof RecyclerView) {
                    List<String> items = new ArrayList<>();
                    collectText(recycler, items);
                    found[0] = items.stream().anyMatch(t -> t != null && t.contains(expectedTitle));
                }
            });
            if (found[0]) return;
            SystemClock.sleep(100);
        }
        throw new AssertionError("Candidate not visible: " + expectedTitle);
    }

    private static void clickWindowCandidateText(String expectedTitle) {
        boolean[] clicked = {false};
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            for (View root : windowRootsReversed()) {
                View v = root.findViewById(R.id.recycler);
                if (v instanceof RecyclerView recycler && v.isShown()) {
                    for (int i = 0; i < recycler.getChildCount(); i++) {
                        View row = recycler.getChildAt(i);
                        List<String> rowTexts = new ArrayList<>();
                        collectText(row, rowTexts);
                        if (rowTexts.stream().anyMatch(t -> t != null && t.contains(expectedTitle))) {
                            clicked[0] = row.performClick();
                            return;
                        }
                    }
                }
            }
        });
        assertTrue("Candidate row not clickable: " + expectedTitle, clicked[0]);
    }

    private static View awaitSettingsView(String name) {
        var instrumentation = InstrumentationRegistry.getInstrumentation();
        View[] result = new View[1];
        long deadline = SystemClock.uptimeMillis() + 8_000L;
        while (SystemClock.uptimeMillis() < deadline) {
            instrumentation.runOnMainSync(() -> {
                Activity activity = resumed();
                View row = activity == null ? null : findInActiveScreen(activity, name);
                result[0] = row != null && row.isShown() ? row : null;
            });
            if (result[0] != null) return result[0];
            SystemClock.sleep(100);
        }
        throw new AssertionError("Settings view not visible: " + name);
    }

    private static void awaitGone(String name) {
        var instrumentation = InstrumentationRegistry.getInstrumentation();
        long deadline = SystemClock.uptimeMillis() + 5_000L;
        while (SystemClock.uptimeMillis() < deadline) {
            boolean[] visible = {true};
            instrumentation.runOnMainSync(() -> {
                Activity activity = resumed();
                View row = activity == null ? null : findInActiveScreen(activity, name);
                visible[0] = row != null && row.isShown();
            });
            if (!visible[0]) return;
            SystemClock.sleep(100);
        }
        throw new AssertionError("Settings view still visible: " + name);
    }

    private static void clickSettingsView(String name) {
        View row = awaitSettingsView(name);
        boolean[] clicked = {false};
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> clicked[0] = row.performClick());
        assertTrue("Settings view not clickable: " + name, clicked[0]);
    }

    private static View findInActiveScreen(Activity activity, String name) {
        int id = activity.getResources().getIdentifier(name, "id", R.class.getPackage().getName());
        if (id == 0) id = activity.getResources().getIdentifier(name, "id", activity.getPackageName());
        if (id == 0) return null;
        if (activity instanceof FragmentActivity fa) {
            Fragment primary = fa.getSupportFragmentManager().getPrimaryNavigationFragment();
            if (primary != null && primary.getView() != null) return primary.getView().findViewById(id);
        }
        return activity.findViewById(id);
    }

    private static void pressBack(android.app.Instrumentation instrumentation) {
        instrumentation.runOnMainSync(() -> {
            Activity activity = resumed();
            if (activity instanceof androidx.activity.ComponentActivity component) {
                component.getOnBackPressedDispatcher().onBackPressed();
            } else {
                instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK);
            }
        });
    }

    private static void finishResumed(android.app.Instrumentation instrumentation) {
        instrumentation.runOnMainSync(() -> {
            Activity activity = resumed();
            if (activity != null) activity.finish();
        });
    }

    private static void finishActivity(android.app.Instrumentation instrumentation, Activity activity) {
        if (activity != null) instrumentation.runOnMainSync(activity::finish);
    }

    private static Activity resumed() {
        return ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).stream()
                .findFirst().orElse(null);
    }

    @SuppressWarnings("unchecked")
    private static List<View> windowRootsReversed() {
        try {
            Class<?> wmgClass = Class.forName("android.view.WindowManagerGlobal");
            Object wmg = wmgClass.getMethod("getInstance").invoke(null);
            Field viewsField = wmgClass.getDeclaredField("mViews");
            viewsField.setAccessible(true);
            List<View> views = (List<View>) viewsField.get(wmg);
            List<View> reversed = new ArrayList<>();
            if (views != null) {
                for (int i = views.size() - 1; i >= 0; i--) reversed.add(views.get(i));
            }
            return reversed;
        } catch (ReflectiveOperationException e) {
            throw new AssertionError("Cannot inspect window roots", e);
        }
    }

    private static View findByDesc(View view, String desc) {
        if (view == null || view.getVisibility() != View.VISIBLE) return null;
        CharSequence cd = view.getContentDescription();
        if (cd != null && cd.toString().contains(desc) && view.isClickable()) return view;
        if (view instanceof TextView tv && tv.getText() != null && tv.getText().toString().contains(desc) && view.isClickable()) return view;
        if (view instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) {
                View found = findByDesc(group.getChildAt(i), desc);
                if (found != null) return found;
            }
        }
        return null;
    }

    private static View findByText(View view, String text) {
        if (view == null || view.getVisibility() != View.VISIBLE) return null;
        if (view instanceof TextView tv && tv.getText() != null && tv.getText().toString().contains(text)) {
            View cur = view;
            while (cur != null) {
                if (cur.isClickable()) return cur;
                cur = cur.getParent() instanceof View p ? p : null;
            }
        }
        if (view instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) {
                View found = findByText(group.getChildAt(i), text);
                if (found != null) return found;
            }
        }
        return null;
    }

    private static void collectText(View view, List<String> texts) {
        if (view == null || view.getVisibility() != View.VISIBLE) return;
        if (view instanceof TextView tv) {
            CharSequence text = tv.getText();
            if (text != null && !text.toString().isBlank()) texts.add(text.toString());
        }
        if (view instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) collectText(group.getChildAt(i), texts);
        }
    }

    private static void invokeBindRatings(android.app.Instrumentation instrumentation, Activity activity) {
        instrumentation.runOnMainSync(() -> {
            try {
                java.lang.reflect.Method method = activity.getClass().getDeclaredMethod("bindRatings");
                method.setAccessible(true);
                method.invoke(activity);
            } catch (ReflectiveOperationException e) {
                throw new AssertionError("Cannot invoke bindRatings", e);
            }
        });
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

    private static void capture(String name) throws Exception {
        var instrumentation = InstrumentationRegistry.getInstrumentation();
        SystemClock.sleep(300);
        Bitmap image = instrumentation.getUiAutomation().takeScreenshot();
        assertNotNull("no screenshot for " + name, image);
        File dir = instrumentation.getTargetContext().getExternalFilesDir("meta2-evidence");
        assertNotNull("external app evidence directory unavailable", dir);
        try (FileOutputStream output = new FileOutputStream(new File(dir, name + ".png"))) {
            assertTrue("could not write " + name, image.compress(Bitmap.CompressFormat.PNG, 100, output));
        } finally {
            image.recycle();
        }
    }
}
