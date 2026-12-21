package com.fongmi.android.tv.ui.activity;

import static org.junit.Assert.*;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.os.SystemClock;
import android.util.Log;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ListView;
import android.widget.TextView;
import androidx.recyclerview.widget.RecyclerView;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry;
import androidx.test.runner.lifecycle.Stage;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.api.config.VodConfig;
import com.fongmi.android.tv.bean.Config;
import com.fongmi.android.tv.bean.Episode;
import com.fongmi.android.tv.bean.Vod;
import com.fongmi.android.tv.impl.Callback;
import com.fongmi.android.tv.metadata.DetailMetadata;
import com.fongmi.android.tv.metadata.DetailMetadata.*;
import com.fongmi.android.tv.metadata.MetadataAccess;
import com.fongmi.android.tv.metadata.MetadataComments;
import com.fongmi.android.tv.metadata.MetadataComments.*;
import com.fongmi.android.tv.metadata.MetadataFieldRules;
import com.fongmi.android.tv.metadata.MetadataFieldRules.*;
import com.fongmi.android.tv.metadata.MetadataPreferences;
import com.fongmi.android.tv.metadata.MetadataProvider;
import com.fongmi.android.tv.metadata.MetadataRepository;
import com.fongmi.android.tv.setting.Setting;
import com.fongmi.android.tv.ui.helper.DetailMetadataSession;
import org.junit.After;
import org.junit.Assume;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

@RunWith(AndroidJUnit4.class)
public class Meta3cCommentsDeviceTest {
    private static final String BASE = "http://127.0.0.1:18585";
    private static final String SITE = "meta-three-c-fixture", VOD = "meta3c-vod-1";
    private static final String TITLE = "META-3C Raw Source Title", TEXT = "META-3C Enhanced Text", NEW_TITLE = "META-3C Selected Other Title";
    private static final Resource A = new Resource("meta3c-config-a", SITE, VOD), B = new Resource("meta3c-config-b", SITE, VOD);
    private static final Identity PIN = new Identity(Source.DOUBAN, MediaType.MOVIE, "301");
    private static final Identity OTHER = new Identity(Source.BANGUMI, MediaType.MOVIE, "401");
    private static final Identity CROSS = new Identity(Source.DOUBAN, MediaType.MOVIE, "302");
    private final Instrumentation ins = InstrumentationRegistry.getInstrumentation();
    private final Map<Source, Boolean> enabled = new EnumMap<>(Source.class);
    private final StringBuilder evidence = new StringBuilder();
    private final List<Fixture> fixtures = new ArrayList<>();
    private Map<Source, MetadataProvider> original;
    private MetadataFieldRules oldRules;
    private Fixture fixture;
    private Activity current;
    private boolean isolated, master, tmdbEnabled;
    private String tmdbConfig;
    private int oldMode, oldTheme;
    private long detailLaunchTime;
    private String controlBounds = "";
    private final AtomicInteger forbidden = new AtomicInteger();

    @Before public void setUp() throws Exception {
        Assume.assumeTrue("Explicit fixture opt-in required", "true".equals(InstrumentationRegistry.getArguments().getString("meta3cFixture")));
        String pkg = ins.getTargetContext().getPackageName();
        assertTrue("Never target main/unowned package: " + pkg, pkg.equals("com.silent.android.webhtv.meta3cphone") || pkg.equals("com.silent.android.webhtv.meta3ctv"));
        isolated = true;
        master = MetadataPreferences.isEnabled(); oldRules = MetadataPreferences.fieldRules();
        tmdbEnabled = Setting.isTmdbEnabled(); tmdbConfig = Setting.getTmdbConfig();
        oldMode = Setting.getDetailOpenMode(); oldTheme = Setting.getDetailThemeMode();
        original = new EnumMap<>(providers());
        for (Source source : Source.values()) {
            enabled.put(source, MetadataPreferences.isSourceEnabled(source));
            MetadataPreferences.setSourceEnabled(source, source != Source.TMDB);
            providers().put(source, new MetadataProvider() {
                public Source source() { return source; }
                public List<Candidate> search(Resource r, Query q) { return source == Source.BANGUMI ? List.of(new Candidate(OTHER, NEW_TITLE, 2021, "")) : List.of(); }
                public DetailMetadata detail(Resource r, Identity id, String language) { return source == Source.BANGUMI ? data(NEW_TITLE, 2021) : null; }
                public List<String> photos(Resource r, Identity id, String language) { return List.of(); }
                public Page comments(Resource r, Identity id, Kind kind, int offset, String language) { forbidden.incrementAndGet(); throw new AssertionError("non-Douban comments"); }
            });
        }
        MetadataPreferences.setEnabled(true); MetadataPreferences.setFieldRules(rules());
        Setting.putTmdbEnabled(false); Setting.putTmdbConfig("");
        fresh();
        CountDownLatch loaded = new CountDownLatch(1);
        Config config = Config.find(BASE + "/config1.json", 0).url(BASE + "/config1.json").name("META-3C Fixture").interfaceKey(A.configKey()).save();
        VodConfig.selectConfig(config, new Callback() {
            @Override public void success() { loaded.countDown(); }
            @Override public void error(String error) { loaded.countDown(); }
        });
        assertTrue("local fixture load", loaded.await(15, TimeUnit.SECONDS));
        assertFalse(VodConfig.get().getSite(SITE).isEmpty());
        assertEquals(A, MetadataAccess.currentResource(SITE, VOD));
    }

    @After public void tearDown() throws Exception {
        if (!isolated) return;
        for (Fixture f : fixtures) f.release.countDown();
        finishAll();
        MetadataAccess.repository().clear(A); MetadataAccess.repository().clear(B); MetadataAccess.repository().clearCache();
        if (original != null) { providers().clear(); providers().putAll(original); }
        MetadataPreferences.setFieldRules(oldRules); MetadataPreferences.setEnabled(master);
        for (Source source : enabled.keySet()) MetadataPreferences.setSourceEnabled(source, enabled.get(source));
        Setting.putTmdbEnabled(tmdbEnabled); Setting.putTmdbConfig(tmdbConfig); Setting.putDetailOpenMode(oldMode); Setting.putDetailThemeMode(oldTheme);
        save("checks.txt", evidence.toString());
    }

    @Test public void realEntryActivationTabsPaginationRetryAndDistinctGallery() throws Exception {
        for (int route = 0; route < 4; route++) {
            fresh(); current = launchDetail(route);
            awaitText(TEXT); Snapshot raw = snapshot();
            assertEquals("no eager comment requests", 0, fixture.calls.size());
            assertFalse(Setting.isTmdbEnabled()); assertEquals("", Setting.getTmdbConfig());
            View action = action("metadata_comments_action");
            View gallery = galleryAction();
            assertNotSame("gallery and comments are distinct actions", gallery, action);
            assertEquals(ins.getTargetContext().getString(R.string.metadata_comments_title), ((TextView) action).getText().toString());
            capture("route-" + route + "-action-row-after");
            if (!phone() && current instanceof VideoActivity) traverseComments(gallery, action, KeyEvent.KEYCODE_DPAD_RIGHT);
            else activate(action);
            await(() -> fixture.calls.size() == 1, "first real entry request");
            awaitRows(2); assertEquals(List.of("301:SHORT:0"), fixture.calls);
            assertCard(0, Kind.SHORT, "Short one", "5/5");
            bounds(control("commentsShort")); bounds(control("commentsReview")); bounds(control("commentsFooter"));
            capture("route-" + route + "-short-first-after");
            activate(control("commentsPage"));
            awaitText(ins.getTargetContext().getString(R.string.metadata_comments_error));
            assertFalse("known error is not empty", hasText(ins.getTargetContext().getString(R.string.metadata_comments_empty)));
            awaitRows(2);
            assertEquals(List.of("301:SHORT:0", "301:SHORT:5"), fixture.calls);
            assertEquals(ins.getTargetContext().getString(R.string.metadata_comments_retry), ((TextView) control("commentsPage")).getText().toString());
            activate(control("commentsPage")); awaitRows(3);
            assertEquals("retry preserves raw cursor, dedups previous id", List.of("301:SHORT:0", "301:SHORT:5", "301:SHORT:5"), fixture.calls);
            activate(control("commentsPage")); awaitRows(3);
            await(() -> fixture.calls.size() == 4, "short final raw cursor 10");
            assertEquals("301:SHORT:10", fixture.calls.get(3));
            await(() -> !hasControl("commentsPage"), "terminal duplicate/empty page hides more");
            activate(control("commentsReview")); awaitRows(1);
            assertEquals("301:REVIEW:0", fixture.calls.get(4));
            assertCard(0, Kind.REVIEW, "Review preview only", "4/5");
            assertTrue("review explicitly summary/摘要", hasText(ins.getTargetContext().getString(R.string.metadata_comments_review)));
            capture("route-" + route + "-review-after");
            activate(control("commentsShort")); awaitRows(3);
            assertEquals("tab switch uses retained items", 5, fixture.calls.size());
            activate(control("commentsClose")); await(() -> !hasControl("commentsClose"), "real close");
            raw.assertUnchanged();
            evidence.append("PASS primary comments invariant route=").append(route).append("\n");
            if (current instanceof VideoActivity) verifyNativeFallbackOrFocus(route);
            raw.assertUnchanged(); assertEquals(0, forbidden.get());
            evidence.append("PASS route=").append(route).append(" real ").append(phone() ? "touch" : "DPAD").append(" entry/more/retry/tabs/close; offsets 0,5,5,10; source-native scale; raw playback/history unchanged\n");
            finishAll();
        }
    }

    @Test public void pendingCloseRebindSourceAndFieldDisableDiscardLateResults() throws Exception {
        for (String cause : List.of("close", "bind", "source", "field")) {
            fresh(); fixture.block = true; current = launchDetail(0); awaitText(TEXT); Snapshot raw = snapshot();
            activate(action("metadata_comments_action"));
            assertTrue("pending worker entered", fixture.entered.await(15, TimeUnit.SECONDS));
            Fixture pending = fixture;
            if (cause.equals("close")) activate(control("commentsClose"));
            else if (cause.equals("bind")) ins.runOnMainSync(() -> session().bind(B, new Query(NEW_TITLE, 2021, MediaType.MOVIE, "en"), MetadataAccess.fromVod(raw.vod), null));
            else if (cause.equals("source")) MetadataPreferences.setSourceEnabled(Source.DOUBAN, false);
            else MetadataPreferences.setFieldRules(rules().withRule(Field.COMMENTS, new Rule(Mode.PRIORITY, List.of())));
            pending.release.countDown();
            await(() -> pending.active.get() == 0, "cancelled/late provider exits");
            if (cause.equals("close") || cause.equals("bind")) await(() -> !hasControl("commentsClose"), "old panel removed");
            else {
                await(() -> !hasControl("commentsClose") || hasText(ins.getTargetContext().getString(R.string.metadata_comments_disabled)), "scope invalidation clears pending panel");
                if (!hasControl("commentsClose")) activate(action("metadata_comments_action"));
                awaitText(ins.getTargetContext().getString(R.string.metadata_comments_disabled));
                awaitRows(0); assertFalse("late comments not rendered", hasText("Short one"));
                activate(control("commentsClose"));
            }
            raw.assertUnchanged(cause.equals("close") || cause.equals("field"));
            MetadataPreferences.setSourceEnabled(Source.DOUBAN, true); MetadataPreferences.setFieldRules(rules());
            finishAll();
            evidence.append("PASS pending ").append(cause).append(" ignores late completion; raw identities unchanged\n");
        }
        fresh(); current = launchDetail(0); awaitText(TEXT); Snapshot raw = snapshot();
        MetadataPreferences.setFieldRules(rules().withRule(Field.TITLE, new Rule(Mode.PRIORITY, List.of(Origin.BANGUMI, Origin.DOUBAN, Origin.SOURCE))));
        assertTrue(MetadataAccess.repository().pin(A, OTHER));
        ins.runOnMainSync(() -> session().bind(A, new Query(TITLE, 2020, MediaType.MOVIE, "en"), MetadataAccess.fromVod(raw.vod), null));
        awaitText(NEW_TITLE);
        activate(action("metadata_comments_action")); awaitRows(2);
        assertEquals("selected snapshot not old raw title", NEW_TITLE, fixture.lastSearch);
        assertEquals(List.of("302:SHORT:0"), fixture.calls);
        assertFalse("old-title identity not fetched", fixture.calls.stream().anyMatch(s -> s.startsWith("301:")));
        activate(control("commentsClose")); raw.assertUnchanged(false);
        evidence.append("PASS direct repository pin + session bind seam cross-source snapshot, not manual picker UI; no stale-title comments\n");
    }

    @Test public void actualSettingsDisableRestoreRetainsBindingAndLandscapeFooterTouch() throws Exception {
        fresh(); assertTrue(MetadataAccess.repository().pin(A, PIN));
        current = launchSettings();
        activate(revealControl("tmdb"));
        if (!phone()) await(() -> onUi(() -> { Activity next = resumed(); if (next != null && next.getClass().getSimpleName().equals("SettingTmdbActivity")) { current = next; return true; } return false; }), "TMDB settings resumed");
        activate(control("metadataFieldRules")); activate(control("fieldSelector"));
        ListView picker = type(ListView.class);
        ins.runOnMainSync(() -> picker.setSelectionFromTop(Field.COMMENTS.ordinal(), 0));
        tap(text(ins.getTargetContext().getString(R.string.metadata_comments_title)));
        await(() -> onUi(() -> controlNow("fieldSelector") instanceof TextView && ((TextView) controlNow("fieldSelector")).getText().toString().contains(ins.getTargetContext().getString(R.string.metadata_comments_title))), "COMMENTS field selected");
        capture("settings-comments-selected-after");
        bounds(control("sourceDouban"));
        assertFalse("COMMENTS has no TMDB placeholder", hasControl("sourceTmdb"));
        assertFalse("COMMENTS has no Bangumi placeholder", hasControl("sourceBangumi"));
        Rule photos = MetadataPreferences.fieldRules().rule(Field.PHOTOS), rating = MetadataPreferences.fieldRules().rule(Field.RATING);
        activate(control("sourceDouban")); tap(text(ins.getTargetContext().getString(R.string.metadata_fields_disable)));
        await(() -> MetadataPreferences.fieldRules().rule(Field.COMMENTS).order().isEmpty(), "COMMENTS disabled by actual setting");
        assertEquals(PIN, MetadataAccess.repository().pinned(A));
        assertEquals(photos, MetadataPreferences.fieldRules().rule(Field.PHOTOS)); assertEquals(rating, MetadataPreferences.fieldRules().rule(Field.RATING));
        capture("settings-comments-disabled-after");
        activate(control("reset"));
        await(() -> MetadataFieldRules.defaults().equals(MetadataPreferences.fieldRules()), "field rules reset by actual setting");
        assertEquals(PIN, MetadataAccess.repository().pinned(A));
        assertEquals(photos, MetadataPreferences.fieldRules().rule(Field.PHOTOS)); assertEquals(rating, MetadataPreferences.fieldRules().rule(Field.RATING));
        assertFalse(Setting.isTmdbEnabled()); assertEquals("", Setting.getTmdbConfig());
        tap(control("cancel"));
        // HomeActivity.onDestroy clears VodConfig site APIs: retain settings Home until detail finishes.
        assertFalse(VodConfig.get().getSite(SITE).getApi().isEmpty());
        current = launchDetail(0); awaitText(TEXT); Snapshot raw = snapshot();
        tap(action("metadata_comments_action")); awaitRows(2);
        Rect screen = bounds(control("commentsFooter"));
        assertTrue("device scenario must actually be landscape", ins.getTargetContext().getResources().getDisplayMetrics().widthPixels > ins.getTargetContext().getResources().getDisplayMetrics().heightPixels);
        bounds(control("commentsShort")); bounds(control("commentsReview")); bounds(control("commentsPage")); bounds(control("commentsClose"));
        assertTrue(screen.width() > 0);
        capture("landscape-footer-first-touch-after");
        tap(control("commentsReview")); awaitRows(1);
        assertEquals("first touch selects REVIEW", "301:REVIEW:0", fixture.calls.get(1));
        tap(control("commentsClose")); await(() -> !hasControl("commentsClose"), "first footer close touch works");
        raw.assertUnchanged(); assertEquals(PIN, MetadataAccess.repository().pinned(A)); assertEquals(0, forbidden.get());
        evidence.append("PASS actual COMMENTS settings disable/reset; pin/photos/rating preserved; landscape bounds and first real touch; After-only new panel, no reliable same-fixture Before\n");
    }

    private void verifyNativeFallbackOrFocus(int route) throws Exception {
        if (phone()) {
            ins.runOnMainSync(() -> {
                View nativeHost = current.findViewById(id("actionRow"));
                assertNotNull(nativeHost); nativeHost.setVisibility(View.GONE);
                for (String name : List.of("tmdbActions", "tmdbActionsScroll")) {
                    View host = current.findViewById(id(name)); if (host != null) host.setVisibility(View.GONE);
                }
                invoke(current, "updateMetadataCommentsActions");
            });
            View fallback = action("metadata_comments_action");
            assertTrue("native host really hidden", onUi(() -> !current.findViewById(id("actionRow")).isShown()));
            for (String name : List.of("tmdbActions", "tmdbActionsScroll")) assertTrue("header host hidden/absent: " + name,
                    onUi(() -> current.findViewById(id(name)) == null || !current.findViewById(id(name)).isShown()));
            bounds(fallback); capture("native-" + route + "-both-hosts-hidden-fallback-after");
            assertFalse("fallback panel absent before first touch", hasControl("commentsList"));
            tap(fallback); await(() -> hasControl("commentsList"), "first touch opens fallback comments"); awaitRows(2);
            capture("native-" + route + "-fallback-first-touch-panel-after");
            tap(control("commentsClose")); await(() -> !hasControl("commentsClose"), "fallback first touch close");
            evidence.append("PASS mobile actual rendered both-hosts-hidden fallback first touch, fixture-forced host visibility\n");
        } else {
            // Force only gallery visibility, retaining the original metadata snapshot/playback state.
            View gallery = galleryAction();
            ins.runOnMainSync(() -> { gallery.setVisibility(View.GONE); invoke(current, "updateRematchFocusChain"); });
            assertFalse("gallery absent scenario actually hidden", onUi(gallery::isShown));
            View comments = action("metadata_comments_action");
            traverseComments(revealControl(current.getResources().getResourceEntryName(comments.getNextFocusLeftId())), comments, KeyEvent.KEYCODE_DPAD_RIGHT);
            awaitRows(2); capture("native-" + route + "-gallery-absent-right-comments-after");
            activate(control("commentsClose")); await(() -> !hasControl("commentsClose"), "traversal panel closed");
            traverseComments(revealControl("content", View.FOCUS_LEFT), comments, KeyEvent.KEYCODE_DPAD_DOWN);
            awaitRows(2); capture("native-" + route + "-gallery-absent-down-comments-after");
            activate(control("commentsClose")); await(() -> !hasControl("commentsClose"), "down traversal panel closed");
            ins.runOnMainSync(() -> { gallery.setVisibility(View.VISIBLE); invoke(current, "updateRematchFocusChain"); });
            evidence.append("PASS TV actual predecessor RIGHT/DOWN to comments + CENTER; gallery absent via documented fixture visibility seam\n");
        }
    }
    private void traverseComments(View predecessor, View comments, int direction) throws Exception {
        bounds(predecessor); bounds(comments);
        ins.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_UP);
        assertTrue("only predecessor explicitly focused", onUi(predecessor::requestFocus));
        ins.sendKeyDownUpSync(direction);
        await(() -> onUi(() -> current.getCurrentFocus() == comments), "DPAD traversal reaches comments without requesting comments focus");
        capture("tv-predecessor-" + direction + "-to-comments-after");
        ins.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_CENTER);
        await(() -> hasControl("commentsList"), "CENTER opens traversed comments action");
    }
    private static void invoke(Object target, String name) {
        try { var method = target.getClass().getDeclaredMethod(name); method.setAccessible(true); method.invoke(target); }
        catch (ReflectiveOperationException e) { throw new IllegalStateException(name, e); }
    }

    private MetadataFieldRules rules() { return MetadataFieldRules.defaults().withRule(Field.TITLE, new Rule(Mode.PRIORITY, List.of(Origin.DOUBAN, Origin.SOURCE))); }
    private void fresh() throws Exception {
        MetadataPreferences.setSourceEnabled(Source.DOUBAN, true); MetadataPreferences.setFieldRules(rules());
        MetadataAccess.repository().clear(A); MetadataAccess.repository().clear(B); MetadataAccess.repository().clearCache();
        fixture = new Fixture(); fixtures.add(fixture); providers().put(Source.DOUBAN, fixture);
        assertTrue(MetadataAccess.repository().pin(A, PIN));
    }
    private final class Fixture implements MetadataProvider {
        final List<String> calls = Collections.synchronizedList(new ArrayList<>());
        final CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1);
        final AtomicInteger active = new AtomicInteger();
        volatile boolean block;
        volatile String lastSearch = "";
        private boolean failed;
        public Source source() { return Source.DOUBAN; }
        public List<Candidate> search(Resource r, Query q) { lastSearch = q.title(); return List.of(new Candidate(q.title().equals(NEW_TITLE) ? CROSS : PIN, q.title(), q.year(), "")); }
        public DetailMetadata detail(Resource r, Identity id, String language) { return data(id.equals(CROSS) ? NEW_TITLE : TEXT, id.equals(CROSS) ? 2021 : 2020); }
        public List<String> photos(Resource r, Identity id, String language) { return List.of(BASE + "/still-a.png", BASE + "/still-b.png"); }
        public Page comments(Resource r, Identity id, Kind kind, int offset, String language) throws Exception {
            assertNotEquals("network is worker-only", android.os.Looper.getMainLooper(), android.os.Looper.myLooper());
            calls.add(id.id() + ":" + kind + ":" + offset); active.incrementAndGet(); entered.countDown();
            try {
                if (block) { long end = SystemClock.uptimeMillis() + 15000; while (release.getCount() > 0 && SystemClock.uptimeMillis() < end) { try { release.await(100, TimeUnit.MILLISECONDS); } catch (InterruptedException ignored) { /* Deliberately late provider proves result guard. */ } } }
                if (kind == Kind.REVIEW) return new Page(kind, List.of(entry(kind, "r1", "Review preview only", 4)), 1, offset, 1);
                if (offset == 0) return new Page(kind, List.of(entry(kind, "s1", "Short one", 5), entry(kind, "s1", "duplicate must vanish", 5), entry(kind, "s2", "Short two", 0)), 12, 0, MetadataComments.PAGE_SIZE);
                if (offset == 5 && !failed) { failed = true; throw new java.io.IOException("known fixture failure"); }
                if (offset == 5) return new Page(kind, List.of(entry(kind, "s1", "duplicate must vanish", 5), entry(kind, "s3", "Short three", 3)), 12, 5, 5);
                assertEquals("cursor uses raw count rather than filtered length", 10, offset);
                return new Page(kind, List.of(), 12, 10, 0);
            } finally { active.decrementAndGet(); }
        }
    }
    private static Entry entry(Kind kind, String id, String body, double rating) { return new Entry(Source.DOUBAN, kind, id, kind == Kind.REVIEW ? "Fixture review title" : "", body, "Fixture author", rating, rating == 0 ? 0 : 5, "2026-12-04", 7, kind == Kind.REVIEW ? 2 : 0, "https://movie.douban.com/review/123/"); }
    private static DetailMetadata data(String title, int year) { return new DetailMetadata(title, "DOUBAN fixture overview", "", "", year, "movie", "Fixture", "Fixture", "Fixture", new Rating(Source.DOUBAN, 8.2, 10), List.of(), List.of()); }
    @SuppressWarnings("unchecked") private Map<Source, MetadataProvider> providers() throws Exception { var f = MetadataRepository.class.getDeclaredField("providers"); f.setAccessible(true); return (Map<Source, MetadataProvider>) f.get(MetadataAccess.repository()); }
    private Activity launchHost() {
        ins.getTargetContext().startActivity(new Intent(ins.getTargetContext(), AppBrandingActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        Activity[] host = {null}; await(() -> onUi(() -> { host[0] = resumed(); return host[0] instanceof AppBrandingActivity; }), "host resumed"); return host[0];
    }
    private Activity launchDetail(int route) {
        int mode = route == 0 ? Setting.DETAIL_OPEN_ENHANCED : route == 1 ? Setting.DETAIL_OPEN_ORIGINAL_ENHANCED : Setting.DETAIL_OPEN_FUSION;
        Setting.putDetailOpenMode(mode); Setting.putDetailThemeMode(route == 1 ? Setting.DETAIL_STYLE_NATIVE : Setting.DETAIL_STYLE_PROFILE);
        Activity host = launchHost();
        detailLaunchTime = System.currentTimeMillis();
        ins.runOnMainSync(() -> { if (route == 0 || route == 3) TmdbDetailActivity.start(host, SITE, VOD, TITLE, BASE + "/poster.png", "", null, mode); else VideoActivity.startDirect(host, SITE, VOD, TITLE, BASE + "/poster.png"); });
        Activity[] target = {null};
        await(() -> onUi(() -> { Activity a = resumed(); if (a == null || ((route == 0 || route == 3) ? !(a instanceof TmdbDetailActivity) : !(a instanceof VideoActivity))) return false; Vod raw = (Vod) field(a, a instanceof VideoActivity ? "mVod" : "vod"); if (raw == null || raw.getFlags().isEmpty()) return false; target[0] = a; return true; }), "loaded route " + route);
        return target[0];
    }
    private Activity launchSettings() {
        String name = phone() ? "HomeActivity" : "SettingActivity";
        Intent intent = new Intent().setClassName(ins.getTargetContext(), "com.fongmi.android.tv.ui.activity." + name).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (phone()) intent.putExtra("nav_position", 1);
        ins.getTargetContext().startActivity(intent);
        Activity[] target = {null}; await(() -> onUi(() -> { target[0] = resumed(); return target[0] != null && target[0].getClass().getSimpleName().equals(name); }), "settings resumed"); return target[0];
    }
    private DetailMetadataSession session() { return (DetailMetadataSession) field(current, current instanceof VideoActivity ? "mMetadataSession" : "metadataSession"); }
    private Snapshot snapshot() {
        await(() -> onUi(() -> !"[]".equals(photoState())), "automatic gallery settled before identity snapshot");
        boolean nativeDetail = current instanceof VideoActivity;
        if (nativeDetail) text(ins.getTargetContext().getString(R.string.error_play_stage_external_local));
        if (nativeDetail || Setting.getDetailOpenMode() == Setting.DETAIL_OPEN_FUSION) {
            String historyField = nativeDetail ? "mHistory" : "history";
            await(() -> onUi(() -> ((com.fongmi.android.tv.bean.History) field(current, historyField)).getCreateTime() >= detailLaunchTime), "playback history initialized before comments");
            ins.runOnMainSync(() -> ((com.fongmi.android.tv.utils.Clock) field(current, nativeDetail ? "mClock" : "inlineClock")).release());
        }
        Snapshot[] value = {null}; ins.runOnMainSync(() -> value[0] = new Snapshot()); return value[0];
    }
    private final class Snapshot {
        final Vod vod;
        final List<Episode> episodes;
        final List<String> urls, names;
        final Object history;
        final String historyValue, rawName, playFrom, playUrl, photos;
        Snapshot() {
            vod = (Vod) field(current, current instanceof VideoActivity ? "mVod" : "vod");
            episodes = new ArrayList<>(vod.getFlags().get(0).getEpisodes());
            urls = episodes.stream().map(Episode::getUrl).collect(java.util.stream.Collectors.toList()); names = episodes.stream().map(Episode::getName).collect(java.util.stream.Collectors.toList());
            history = field(current, current instanceof VideoActivity ? "mHistory" : "history"); historyValue = com.fongmi.android.tv.App.gson().toJson(history);
            rawName = vod.getName(); playFrom = vod.getPlayFrom(); playUrl = vod.getPlayUrl(); photos = photoState();
            assertNull(vod.getTmdb()); assertEquals(TITLE, rawName); assertEquals(2, episodes.size());
            assertEquals(List.of(BASE + "/video/first.mp4", BASE + "/video/second.mp4"), urls);
        }
        void assertUnchanged() { assertUnchanged(true); }
        void assertUnchanged(boolean includePhotos) {
            assertSame(vod, field(current, current instanceof VideoActivity ? "mVod" : "vod"));
            assertEquals(rawName, vod.getName()); assertEquals(playFrom, vod.getPlayFrom()); assertEquals(playUrl, vod.getPlayUrl()); assertNull(vod.getTmdb());
            for (int i = 0; i < episodes.size(); i++) { Episode e = vod.getFlags().get(0).getEpisodes().get(i); assertSame(episodes.get(i), e); assertEquals(urls.get(i), e.getUrl()); assertEquals(names.get(i), e.getName()); assertNull(e.getTmdbEpisode()); }
            assertSame(history, field(current, current instanceof VideoActivity ? "mHistory" : "history")); assertEquals("history invariant Activity=" + current.getClass().getSimpleName() + " launch=" + detailLaunchTime, historyValue, com.fongmi.android.tv.App.gson().toJson(history)); if (includePhotos) assertEquals(photos, photoState());
        }
    }
    private String photoState() { return String.valueOf(field(current, current instanceof VideoActivity ? "mMetadataPhotos" : "metadataGalleryPhotos")); }
    private View action(String tag) { View[] result = {null}; await(() -> onUi(() -> { if (resumed() != current) return false; result[0] = find(current.findViewById(android.R.id.content), v -> tag.equals(v.getTag()) && v.isEnabled() && v.isClickable()); if (result[0] == null) return false; result[0].requestRectangleOnScreen(new Rect(0, 0, result[0].getWidth(), result[0].getHeight()), true); return visible(result[0]); }), "fully visible action " + tag); return result[0]; }
    private View galleryAction() { View[] result = {null}; await(() -> onUi(() -> { result[0] = find(current.findViewById(android.R.id.content), v -> v instanceof TextView && ins.getTargetContext().getString(R.string.metadata_gallery_action).contentEquals(((TextView) v).getText()) && v.isClickable()); return result[0] != null; }), "distinct gallery action"); return result[0]; }
    private void awaitRows(int count) { await(() -> onUi(() -> { View v = null; for (View root : ownedRoots()) { v = root.findViewById(id("commentsList")); if (v != null) break; } return v instanceof RecyclerView && ((RecyclerView) v).getAdapter() != null && ((RecyclerView) v).getAdapter().getItemCount() == count; }), "comments rows " + count); }
    private void assertCard(int index, Kind kind, String body, String scale) {
        RecyclerView rv = (RecyclerView) control("commentsList"); ins.runOnMainSync(() -> rv.scrollToPosition(index));
        View[] card = {null}; await(() -> onUi(() -> { var h = rv.findViewHolderForAdapterPosition(index); card[0] = h == null ? null : h.itemView; return card[0] != null; }), "bound comment card");
        assertTrue(onUi(() -> findText(card[0], body) != null));
        assertTrue("raw native rating", onUi(() -> findText(card[0], scale) != null));
        assertTrue("source attributed", onUi(() -> findText(card[0], ins.getTargetContext().getString(R.string.metadata_match_source_douban)) != null));
        assertTrue("kind labelled", onUi(() -> findText(card[0], ins.getTargetContext().getString(kind == Kind.REVIEW ? R.string.metadata_comments_review : R.string.metadata_comments_short)) != null));
    }
    private boolean phone() { return ins.getTargetContext().getPackageName().endsWith(".meta3cphone"); }
    private void activate(View v) { if (phone()) tap(v); else { bounds(v); ins.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_UP); assertTrue("DPAD focusable control", onUi(v::requestFocus)); ins.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_CENTER); } }
    private void tap(View v) { settleFrames(); Rect r = bounds(v); long down = SystemClock.uptimeMillis(); inject(down, MotionEvent.ACTION_DOWN, r.exactCenterX(), r.exactCenterY()); SystemClock.sleep(40); inject(down, MotionEvent.ACTION_UP, r.exactCenterX(), r.exactCenterY()); settleFrames(); }
    private void inject(long down, int action, float x, float y) { MotionEvent e = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0); e.setSource(InputDevice.SOURCE_TOUCHSCREEN); try { assertTrue(ins.getUiAutomation().injectInputEvent(e, true)); } finally { e.recycle(); } }
    private boolean onUi(BooleanSupplier test) { boolean[] value = {false}; ins.runOnMainSync(() -> value[0] = test.getAsBoolean()); return value[0]; }
    private static Activity resumed() { return ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).stream().findFirst().orElse(null); }
    private static Object field(Object target, String name) { try { var f = target.getClass().getDeclaredField(name); f.setAccessible(true); return f.get(target); } catch (ReflectiveOperationException e) { throw new IllegalStateException(name, e); } }
    private static View find(View root, java.util.function.Predicate<View> predicate) { if (root == null) return null; if (root.isShown() && predicate.test(root)) return root; if (root instanceof ViewGroup group) for (int i = 0; i < group.getChildCount(); i++) { View found = find(group.getChildAt(i), predicate); if (found != null) return found; } return null; }
    private static View findText(View root, String value) { return find(root, v -> v instanceof TextView && ((TextView) v).getText().toString().contains(value)); }
    private int id(String name) { int value = ins.getTargetContext().getResources().getIdentifier(name, "id", R.class.getPackage().getName()); return value != 0 ? value : ins.getTargetContext().getResources().getIdentifier(name, "id", ins.getTargetContext().getPackageName()); }
    @SuppressWarnings("unchecked") private List<View> ownedRoots() {
        assertEquals("only current Activity may be queried", current, resumed());
        try { Class<?> c = Class.forName("android.view.WindowManagerGlobal"); var f = c.getDeclaredField("mViews"); f.setAccessible(true); List<View> all = (List<View>) f.get(c.getMethod("getInstance").invoke(null)); List<View> result = new ArrayList<>(); for (int i = all.size() - 1; i >= 0; i--) { View root = all.get(i); if (!root.isShown() || !root.isAttachedToWindow()) continue; boolean owned = root == current.getWindow().getDecorView() || find(root, view -> { Context context = view.getContext(); while (context instanceof ContextWrapper && context != current) { Context next = ((ContextWrapper) context).getBaseContext(); if (next == context) break; context = next; } return context == current; }) != null; if (owned) result.add(root); } return result; } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
    }
    private View controlNow(String name) { for (View root : ownedRoots()) { View v = root.findViewById(id(name)); if (v != null && v.isShown()) return v; } return null; }
    private View revealControl(String name) { return revealControl(name, View.FOCUS_RIGHT); }
    private View revealControl(String name, int horizontalDirection) { ins.runOnMainSync(() -> { View v = current.findViewById(id(name)); assertNotNull(name, v); if (!phone()) assertTrue("scroll target focusable: " + name, v.requestFocus()); v.requestRectangleOnScreen(new Rect(0, 0, v.getWidth(), v.getHeight()), true); for (android.view.ViewParent parent = v.getParent(); parent != null; parent = parent.getParent()) if (parent instanceof android.widget.HorizontalScrollView row) row.fullScroll(horizontalDirection); }); settleFrames(); return control(name); }
    private View control(String name) { View[] value = {null}; await(() -> onUi(() -> { value[0] = controlNow(name); if (value[0] != null && !visible(value[0])) { View v = value[0]; Rect rect = new Rect(); v.getGlobalVisibleRect(rect); int[] xy = new int[2]; v.getLocationOnScreen(xy); controlBounds = name + " rect=" + rect + " origin=" + java.util.Arrays.toString(xy) + " size=" + v.getWidth() + "x" + v.getHeight() + " scale=" + v.getScaleX() + "," + v.getScaleY() + " shown=" + v.isShown() + " focus=" + v.hasFocus(); } return value[0] != null && visible(value[0]); }), "current Activity fully visible control " + name); return value[0]; }
    private boolean hasControl(String name) { return onUi(() -> controlNow(name) != null); }
    private View text(String label) { View[] value = {null}; await(() -> onUi(() -> { for (View root : ownedRoots()) { value[0] = findText(root, label); if (value[0] != null && visible(value[0])) return true; } return false; }), "visible text " + label); return value[0]; }
    private boolean hasText(String label) { return onUi(() -> { for (View root : ownedRoots()) if (findText(root, label) != null) return true; return false; }); }
    private void awaitText(String label) { await(() -> hasText(label), "text " + label); }
    private <T extends View> T type(Class<T> type) { View[] value = {null}; await(() -> onUi(() -> { for (View root : ownedRoots()) { value[0] = find(root, type::isInstance); if (value[0] != null) return true; } return false; }), "current Activity type " + type.getSimpleName()); return type.cast(value[0]); }
    private boolean visible(View v) {
        if (!v.isShown() || !v.isAttachedToWindow() || v.getAlpha() <= 0 || v.getWidth() <= 0 || v.getHeight() <= 0) return false;
        Rect visible = new Rect(), frame = new Rect(); int[] screen = new int[2], window = new int[2]; v.getLocationOnScreen(screen); v.getLocationInWindow(window); v.getWindowVisibleDisplayFrame(frame);
        if (!v.getGlobalVisibleRect(visible)) return false; visible.offset(screen[0] - window[0], screen[1] - window[1]);
        Rect full = new Rect(screen[0], screen[1], screen[0] + v.getWidth(), screen[1] + v.getHeight()); return full.equals(visible) && frame.contains(full);
    }
    private Rect bounds(View v) { Rect[] value = {null}; assertTrue("fully visible bounds", onUi(() -> { if (!visible(v)) return false; int[] p = new int[2]; v.getLocationOnScreen(p); value[0] = new Rect(p[0], p[1], p[0] + v.getWidth(), p[1] + v.getHeight()); return true; })); evidence.append("BOUNDS ").append(v.getClass().getSimpleName()).append(" ").append(value[0]).append('\n'); return value[0]; }
    private void finishAll() { List<Activity> closing = new ArrayList<>(); ins.runOnMainSync(() -> { for (Stage s : List.of(Stage.RESUMED, Stage.PAUSED, Stage.STARTED, Stage.STOPPED, Stage.CREATED)) for (Activity a : new ArrayList<>(ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(s))) if (!closing.contains(a)) { closing.add(a); a.finish(); } }); await(() -> onUi(() -> closing.stream().allMatch(Activity::isDestroyed) && resumed() == null), "activities destroyed"); }
    private void await(BooleanSupplier condition, String label) { long end = SystemClock.uptimeMillis() + 15000; do { if (condition.getAsBoolean()) return; SystemClock.sleep(100); } while (SystemClock.uptimeMillis() < end); try { capture("failure-" + label.replaceAll("[^A-Za-z0-9]+", "-")); } catch (Exception ignored) {} fail("Timeout: " + label + " " + controlBounds); }
    private File evidenceDir() { File dir = ins.getTargetContext().getExternalFilesDir("meta3c-evidence"); assertNotNull(dir); assertTrue(dir.isDirectory() || dir.mkdirs()); return dir; }
    private void save(String name, String text) throws Exception { try (FileOutputStream out = new FileOutputStream(new File(evidenceDir(), name), true)) { out.write(text.getBytes(StandardCharsets.UTF_8)); } Log.i("Meta3cTest", text); }
    private void settleFrames() { CountDownLatch frames = new CountDownLatch(1); ins.runOnMainSync(() -> current.getWindow().getDecorView().postOnAnimation(() -> current.getWindow().getDecorView().postOnAnimation(frames::countDown))); try { assertTrue("two rendered frames", frames.await(3, TimeUnit.SECONDS)); } catch (InterruptedException error) { Thread.currentThread().interrupt(); throw new AssertionError(error); } }
    private void capture(String name) throws Exception { settleFrames(); long end = SystemClock.uptimeMillis() + 3000; while (onUi(() -> { View view = controlNow("commentsList"); return view instanceof RecyclerView && ((RecyclerView) view).getItemAnimator() != null && ((RecyclerView) view).getItemAnimator().isRunning(); }) && SystemClock.uptimeMillis() < end) SystemClock.sleep(16); settleFrames(); Bitmap b = ins.getUiAutomation().takeScreenshot(); assertNotNull(b); try (FileOutputStream out = new FileOutputStream(new File(evidenceDir(), name + ".png"))) { assertTrue(b.compress(Bitmap.CompressFormat.PNG, 100, out)); } finally { b.recycle(); } }
}
