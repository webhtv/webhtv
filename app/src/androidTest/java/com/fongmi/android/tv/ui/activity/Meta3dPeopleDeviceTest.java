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
import android.view.FocusFinder;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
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
import com.fongmi.android.tv.bean.Flag;
import com.fongmi.android.tv.bean.History;
import com.fongmi.android.tv.bean.Vod;
import com.fongmi.android.tv.impl.Callback;
import com.fongmi.android.tv.metadata.DetailMetadata;
import com.fongmi.android.tv.metadata.DetailMetadata.*;
import com.fongmi.android.tv.metadata.MetadataAccess;
import com.fongmi.android.tv.metadata.MetadataFieldRules;
import com.fongmi.android.tv.metadata.MetadataFieldRules.*;
import com.fongmi.android.tv.metadata.MetadataPeople.*;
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
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import org.json.JSONArray;
import org.json.JSONObject;

/** Isolated opt-in physical-input fixture. Never exercises real external Douban. */
@RunWith(AndroidJUnit4.class)
public class Meta3dPeopleDeviceTest {
    private static final String BASE = "http://127.0.0.1:18586";
    private static final String SITE = "meta-three-d-fixture", VOD = "meta3d-vod-1";
    private static final String TITLE = "META-3D Raw Source Title", TEXT = "META-3D Enhanced Text";
    private static final String WORK = "META-3D Work title — not a TMDB ID";
    private static final Resource A = new Resource("meta3d-config-a", SITE, VOD);
    private static final Resource B = new Resource("meta3d-config-b", SITE, VOD);
    private static final Identity PIN = new Identity(Source.DOUBAN, MediaType.MOVIE, "301");
    private static final Identity OTHER = new Identity(Source.BANGUMI, MediaType.MOVIE, "401");
    private final Instrumentation ins = InstrumentationRegistry.getInstrumentation();
    private final Map<Source, Boolean> enabled = new EnumMap<>(Source.class);
    private final List<Fixture> fixtures = new ArrayList<>();
    private final StringBuilder evidence = new StringBuilder();
    private Map<Source, MetadataProvider> original;
    private MetadataFieldRules oldRules;
    private Fixture fixture;
    private Activity current;
    private boolean isolated, master, tmdbEnabled;
    private String tmdbConfig;
    private int oldMode, oldTheme;
    private long detailLaunchTime;

    @Before public void setUp() throws Exception {
        Assume.assumeTrue("Explicit fixture opt-in required", "true".equals(InstrumentationRegistry.getArguments().getString("meta3dFixture")));
        String pkg = ins.getTargetContext().getPackageName();
        assertTrue("Never target production or unowned package: " + pkg,
                pkg.equals("com.silent.android.webhtv.meta3dphone") || pkg.equals("com.silent.android.webhtv.meta3dtv"));
        isolated = true;
        master = MetadataPreferences.isEnabled(); oldRules = MetadataPreferences.fieldRules();
        tmdbEnabled = Setting.isTmdbEnabled(); tmdbConfig = Setting.getTmdbConfig();
        oldMode = Setting.getDetailOpenMode(); oldTheme = Setting.getDetailThemeMode();
        original = new EnumMap<>(providers());
        for (Source source : Source.values()) {
            enabled.put(source, MetadataPreferences.isSourceEnabled(source));
            MetadataPreferences.setSourceEnabled(source, true);
        }
        MetadataPreferences.setEnabled(true); MetadataPreferences.setFieldRules(rules());
        Setting.putTmdbEnabled(false); Setting.putTmdbConfig("");
        fresh();
        CountDownLatch loaded = new CountDownLatch(1); String[] failure = {null};
        Config config = Config.find(BASE + "/config1.json", 0).url(BASE + "/config1.json").name("META-3D Fixture").interfaceKey(A.configKey()).save();
        VodConfig.selectConfig(config, new Callback() {
            public void success() { loaded.countDown(); }
            public void error(String message) { failure[0] = message; loaded.countDown(); }
        });
        assertTrue("fixture config load", loaded.await(20, TimeUnit.SECONDS)); assertNull(failure[0]);
        assertFalse(VodConfig.get().getSite(SITE).isEmpty());
        assertEquals(A, MetadataAccess.currentResource(SITE, VOD));
        evidence.append("Fixture-only; no real external Douban. After-only: no reliable identical Before.\n");
    }

    @After public void tearDown() throws Exception {
        if (!isolated) return;
        for (Fixture f : fixtures) f.release.countDown();
        try {
            appendCounters(); finishAll(); providers().clear(); providers().putAll(original); resetRepository();
            MetadataPreferences.setEnabled(master); MetadataPreferences.setFieldRules(oldRules);
            enabled.forEach(MetadataPreferences::setSourceEnabled);
            Setting.putTmdbEnabled(tmdbEnabled); Setting.putTmdbConfig(tmdbConfig);
            Setting.putDetailOpenMode(oldMode); Setting.putDetailThemeMode(oldTheme);
        } finally {
            File file = new File(evidenceDir(), "evidence-" + SystemClock.uptimeMillis() + ".txt");
            try (FileOutputStream stream = new FileOutputStream(file)) { stream.write(evidence.toString().getBytes(StandardCharsets.UTF_8)); }
        }
    }

    @Test public void fourRoutesThreeSourcesSectionsPreviewAndRawInvariants() throws Exception {
        for (int route = 0; route < 4; route++) {
            fresh(); current = launchDetail(route); awaitText(TEXT); Snapshot raw = snapshot();
            assertTrue("no eager source/list/person/section requests", fixture.peopleCalls().isEmpty());
            activateEntry(); awaitCredits(Source.DOUBAN);
            for (Source source : List.of(Source.DOUBAN, Source.TMDB, Source.BANGUMI)) {
                if (source != Source.DOUBAN) { activate(control(sourceControl(source))); awaitCredits(source); }
                assertEquals("lazy biography before selecting credit", 0, fixture.count(source, "person"));
                assertEquals("lazy photos before explicit tab", 0, fixture.count(source, "photos"));
                assertEquals("lazy works before explicit tab", 0, fixture.count(source, "works"));
                activate(creditRow(source, EntityKind.PERSON)); awaitText(bio(source, EntityKind.PERSON));
                assertEquals(1, fixture.count(source, "person"));
                assertEquals(0, fixture.count(source, "photos")); assertEquals(0, fixture.count(source, "works"));
                capture("route-" + route + "-" + source + "-biography-after");
                activate(control("peoplePhotos")); await(() -> fixture.count(source, "photos") == 1, "explicit photos call");
                if (source == Source.BANGUMI) awaitRows(0); else {
                    awaitRows(source == Source.TMDB ? 2 : 1);
                    assertEquals("preview honesty", source == Source.DOUBAN, hasControl("peoplePreview"));
                    activate(row(0)); await(() -> hasControl("peoplePhotoViewer"), "in-panel photo viewer");
                    capture("route-" + route + "-" + source + "-photo-viewer-after"); activate(control("peopleBack"));
                }
                activate(control("peopleWorks")); awaitRows(source == Source.TMDB ? 2 : 1);
                assertEquals("works preview honesty", source != Source.TMDB, hasControl("peoplePreview"));
                assertTrue(hasText(WORK)); capture("route-" + route + "-" + source + "-works-after");
                activate(control("peopleBack")); awaitCredits(source);
                activate(creditRow(source, EntityKind.COMPANY)); awaitText(bio(source, EntityKind.COMPANY));
                assertEquals("same numeric ID, distinct native kind", 2, fixture.count(source, "person"));
                activate(control("peopleBack")); awaitCredits(source);
            }
            activate(control("peopleClose")); await(() -> !hasControl("peopleClose"), "panel closed");
            raw.assertUnchanged(); fixture.assertNativeRefs();
            evidence.append("PASS route=").append(route).append(" three source-native refs, explicit sections/previews, full raw invariants\n");
            finishAll();
        }
    }

    @Test public void physicalFallbackPredecessorsEmptyErrorAndRetry() throws Exception {
        for (int route : List.of(1, 2)) {
            fresh(); current = launchDetail(route); awaitText(TEXT); Snapshot raw = snapshot();
            if (phone()) {
                ins.runOnMainSync(() -> {
                    current.findViewById(id("actionRow")).setVisibility(View.GONE);
                    for (String name : List.of("tmdbActions", "tmdbActionsScroll")) {
                        View v = current.findViewById(id(name)); if (v != null) v.setVisibility(View.GONE);
                    }
                    invoke(current, "updateMetadataPeopleActions");
                });
                assertTrue(onUi(() -> !current.findViewById(id("actionRow")).isShown()));
                for (String name : List.of("tmdbActions", "tmdbActionsScroll")) assertTrue(onUi(() -> current.findViewById(id(name)) == null || !current.findViewById(id(name)).isShown()));
                capture("native-" + route + "-both-hosts-hidden-fallback-after");
            } else {
                ins.runOnMainSync(() -> {
                    View root = current.findViewById(android.R.id.content);
                    for (String tag : List.of("metadata_gallery_action", "metadata_comments_action")) {
                        View v = find(root, child -> tag.equals(child.getTag())); if (v != null) v.setVisibility(View.GONE);
                    }
                    View gallery = current.findViewById(id("metadataGalleryAction"));
                    assertNotNull(gallery); gallery.setVisibility(View.GONE);
                    invoke(current, "updateMetadataPeopleActions");
                });
                assertTrue(onUi(() -> !current.findViewById(id("metadataGalleryAction")).isShown()));
                assertTrue(onUi(() -> find(current.findViewById(android.R.id.content), child -> child.isShown() && "metadata_comments_action".equals(child.getTag())) == null));
            }
            fixture.failPeopleOnce = true; activateEntry(); await(() -> hasControl("peopleRetry"), "people error retry rendered");
            capture("native-" + route + "-error-after"); activate(control("peopleRetry")); awaitCredits(Source.DOUBAN);
            activate(control("peopleClose")); raw.assertUnchanged();
            fixture.emptySource = Source.BANGUMI;
            activateEntry(); awaitCredits(Source.DOUBAN); activate(control("peopleSourceBangumi"));
            awaitText(ins.getTargetContext().getString(idString("metadata_people_empty"))); awaitRows(0);
            capture("native-" + route + "-empty-after"); activate(control("peopleClose")); raw.assertUnchanged();
            evidence.append("PASS native=").append(route).append(phone() ? " actual touch both-host-hidden fallback" : " physical predecessor DPAD with gallery/comments absent").append("; error/retry/empty\n");
            finishAll();
        }
    }

    @Test public void lateCompletionsCannotSurviveCloseSwitchPersonRebindPinDisableOrStop() throws Exception {
        String[] causes = {"close", "source-switch", "person-switch", "rebind", "pin", "field-disable", "stop"};
        String[] stages = {"people", "person", "photos", "works", "person", "works", "people"};
        for (int i = 0; i < causes.length; i++) {
            String cause = causes[i], stage = stages[i];
            fresh(); current = launchDetail(0); awaitText(TEXT); Snapshot raw = snapshot();
            fixture.hold = stage; activateEntry();
            if (!stage.equals("people")) {
                awaitCredits(Source.DOUBAN); activate(creditRow(Source.DOUBAN, EntityKind.PERSON));
                if (!stage.equals("person")) { awaitText(bio(Source.DOUBAN, EntityKind.PERSON)); activate(control(stage.equals("photos") ? "peoplePhotos" : "peopleWorks")); }
            }
            assertTrue("deterministic provider entered " + cause, fixture.entered.await(15, TimeUnit.SECONDS));
            Fixture pending = fixture;
            if (cause.equals("close")) activate(control("peopleClose"));
            else if (cause.equals("source-switch")) { activate(control("peopleSourceBangumi")); awaitCredits(Source.BANGUMI); }
            else if (cause.equals("person-switch")) { activate(control("peopleBack")); awaitCredits(Source.DOUBAN); activate(creditRow(Source.DOUBAN, EntityKind.COMPANY)); awaitText(bio(Source.DOUBAN, EntityKind.COMPANY)); }
            else if (cause.equals("rebind")) ins.runOnMainSync(() -> session().bind(B, new Query(TITLE, 2020, MediaType.MOVIE, "en"), MetadataAccess.fromVod(raw.vod), null));
            else if (cause.equals("pin")) assertTrue(MetadataAccess.repository().pin(A, OTHER));
            else if (cause.equals("field-disable")) MetadataPreferences.setFieldRules(rules().withRule(Field.PEOPLE, new Rule(Mode.PRIORITY, List.of())));
            else {
                Intent home = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                ins.getTargetContext().startActivity(home);
                await(() -> onUi(() -> ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.STOPPED).contains(current)), "detail truly stopped");
            }
            String expectedPhotos = raw.photos;
            if (cause.equals("rebind") || cause.equals("field-disable")) {
                if (cause.equals("rebind")) await(() -> onUi(() -> photoState().equals("[]")), "rebind clears prior A gallery");
                settleFrames(); String[] stable = {null}; ins.runOnMainSync(() -> stable[0] = photoState());
                settleFrames(); assertTrue("host reset gallery stable before stale release", onUi(() -> stable[0].equals(photoState()))); expectedPhotos = stable[0];
                evidence.append("HOST RESET ").append(cause).append(" gallery=").append(expectedPhotos).append(" before stale release\n");
            }
            pending.release.countDown(); await(() -> pending.active.get() == 0, "late provider exited"); settleFrames();
            if (cause.equals("source-switch")) { awaitCredits(Source.BANGUMI); assertFalse(hasText(bio(Source.DOUBAN, EntityKind.PERSON))); activate(control("peopleClose")); }
            else if (cause.equals("person-switch")) { assertTrue(hasText(bio(Source.DOUBAN, EntityKind.COMPANY))); assertFalse(hasControl("peoplePhotoViewer")); assertFalse(hasText(bio(Source.DOUBAN, EntityKind.PERSON))); activate(control("peopleClose")); }
            else await(() -> !hasControl("peopleClose") || hasText(ins.getTargetContext().getString(idString("metadata_people_disabled"))), "invalidated people cannot render late");
            assertFalse("late row/section not shown", hasText("LATE-STALE-PAYLOAD"));
            raw.assertUnchanged(expectedPhotos, false); appendCalls("late-" + cause);
            MetadataPreferences.setFieldRules(rules()); finishAll();
        }
    }

    @Test public void nativeWorksUseCurrentSiteThenSafeGlobalTitleSearch() throws Exception {
        fresh(); current = launchDetail(0); awaitText(TEXT); Snapshot control = snapshot();
        ins.runOnMainSync(() -> SearchActivity.direct(current, WORK));
        Activity[] controlSearch = {null}; await(() -> onUi(() -> { controlSearch[0] = resumed(); return controlSearch[0] != null && controlSearch[0].getClass().getSimpleName().equals(phone() ? "SearchActivity" : "CollectActivity"); }), "no-People SearchActivity control opened");
        ins.runOnMainSync(() -> controlSearch[0].finish()); await(() -> onUi(() -> resumed() == current), "control returns to same detail"); settleFrames();
        control.assertUnchanged(control.photos, true);
        boolean[] replaced = {false}; ins.runOnMainSync(() -> replaced[0] = control.history != field(current, "history"));
        evidence.append("CONTROL no People opened; full History equal; reference replaced=").append(replaced[0]).append('\n');
        assertEquals("no eager People during control", 0, fixture.calls.size());
        Snapshot raw = snapshot();
        activateEntry(); awaitCredits(Source.DOUBAN); activate(creditRow(Source.DOUBAN, EntityKind.PERSON)); awaitText(bio(Source.DOUBAN, EntityKind.PERSON));
        activate(control("peopleWorks")); awaitRows(1);
        int before = searchCount(WORK); activate(row(0));
        Activity[] search = {null}; await(() -> onUi(() -> { search[0] = resumed(); return search[0] != null && search[0].getClass().getSimpleName().equals(phone() ? "SearchActivity" : "CollectActivity"); }), "safe global title search after empty current site");
        assertEquals(WORK, search[0].getIntent().getStringExtra("keyword"));
        assertFalse("never reinterpret native 701 as TMDB route", search[0] instanceof TmdbDetailActivity);
        assertFalse(search[0].getIntent().hasExtra("tmdb_id"));
        await(() -> searchCount(WORK) > before, "current-site work title request recorded");
        capture("work-safe-current-site-global-title-search-after");
        ins.runOnMainSync(() -> search[0].finish()); await(() -> onUi(() -> resumed() == current), "return to original detail");
        raw.assertUnchanged(raw.photos, replaced[0]); appendCounters();
        evidence.append("PASS non-TMDB native work ID 701 used only for title search; current site then global fallback; no fake TMDB identity\n");
    }

    private MetadataFieldRules rules() {
        MetadataFieldRules value = MetadataFieldRules.defaults();
        for (Field f : List.of(Field.TITLE, Field.OVERVIEW, Field.POSTER, Field.BACKDROP, Field.YEAR, Field.GENRE, Field.REGION, Field.ACTORS, Field.DIRECTORS))
            value = value.withRule(f, new Rule(Mode.PRIORITY, List.of(Origin.DOUBAN, Origin.SOURCE)));
        return value.withRule(Field.PEOPLE, new Rule(Mode.PRIORITY, List.of(Origin.DOUBAN, Origin.TMDB, Origin.BANGUMI)));
    }
    private void fresh() throws Exception {
        if (fixture != null) { fixture.release.countDown(); await(() -> fixture.active.get() == 0, "previous fixture idle"); appendCalls("fixture-finished"); }
        resetRepository(); MetadataAccess.repository().clear(A); MetadataAccess.repository().clear(B);
        fixture = new Fixture(); fixtures.add(fixture);
        for (Source source : Source.values()) providers().put(source, fixture.provider(source));
        assertTrue(MetadataAccess.repository().pin(A, PIN));
        ins.runOnMainSync(() -> { if (current != null && !current.isFinishing()) current.finish(); }); settleFrames();
    }
    @SuppressWarnings("unchecked") private Map<Source, MetadataProvider> providers() throws Exception {
        var f = MetadataRepository.class.getDeclaredField("providers"); f.setAccessible(true); return (Map<Source, MetadataProvider>) f.get(MetadataAccess.repository());
    }
    private void resetRepository() { MetadataAccess.repository().clearCache(); }
    private DetailMetadata data() { return new DetailMetadata(TEXT, "People fixture overview", BASE + "/poster.png", "", 2020, "movie", "Fixture", "Fixture", "Fixture", null); }
    private final class Fixture {
        final List<String> calls = Collections.synchronizedList(new ArrayList<>());
        final CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1);
        final AtomicInteger active = new AtomicInteger();
        volatile String hold = "";
        volatile boolean failPeopleOnce;
        volatile Source emptySource;
        boolean call(Source source, String kind, String nativeId, EntityKind entity) throws Exception {
            calls.add(source + ":" + kind + ":" + nativeId + ":" + entity);
            if (source == Source.DOUBAN && kind.equals(hold) && entity != EntityKind.COMPANY) {
                active.incrementAndGet(); entered.countDown();
                try {
                    long deadline = SystemClock.uptimeMillis() + 20000;
                    boolean done = false;
                    while (!done && SystemClock.uptimeMillis() < deadline) {
                        try { done = release.await(Math.max(1, deadline - SystemClock.uptimeMillis()), TimeUnit.MILLISECONDS); }
                        catch (InterruptedException ignored) { /* Deliberately simulate a non-cancellable late external response. */ }
                    }
                    if (!done) throw new AssertionError("Lead must not receive a silently expired fixture latch");
                } finally { active.decrementAndGet(); }
                return true;
            }
            return false;
        }
        MetadataProvider provider(Source source) { return new MetadataProvider() {
            public Source source() { return source; }
            public List<Candidate> search(Resource r, Query q) { return List.of(new Candidate(subject(source), q.title(), q.year(), "")); }
            public List<Candidate> searchPeople(Resource r, Query q) throws Exception { call(source, "search", q.title(), EntityKind.UNKNOWN); return search(r, q); }
            public DetailMetadata detail(Resource r, Identity id, String language) { return data(); }
            public List<String> photos(Resource r, Identity id, String language) { return List.of(BASE + "/still-a.png", BASE + "/still-b.png"); }
            public List<Credit> people(Resource r, Identity id, String language) throws Exception {
                boolean late = call(source, "people", id.id(), EntityKind.UNKNOWN);
                if (source == Source.DOUBAN && failPeopleOnce) { failPeopleOnce = false; throw new java.io.IOException("META-3D deterministic people retry"); }
                if (source == emptySource) return List.of();
                return List.of(new Credit(ref(source, EntityKind.PERSON), late ? "LATE-STALE-PAYLOAD" : name(source, EntityKind.PERSON), "Native actor", BASE + "/poster.png"),
                        new Credit(ref(source, EntityKind.COMPANY), name(source, EntityKind.COMPANY), "Native production", BASE + "/poster.png"));
            }
            public Person person(Resource r, Ref ref, String language) throws Exception {
                assertEquals(source, ref.source()); boolean late = call(source, "person", ref.id(), ref.kind());
                return new Person(ref, name(source, ref.kind()), late ? "LATE-STALE-PAYLOAD" : bio(source, ref.kind()), List.of(new Attribute("Native kind", ref.kind().name())), BASE + "/poster.png");
            }
            public Photos personPhotos(Resource r, Ref ref, String language) throws Exception {
                assertEquals(source, ref.source()); call(source, "photos", ref.id(), ref.kind());
                return new Photos(source == Source.BANGUMI ? List.of() : source == Source.TMDB ? List.of(BASE + "/still-a.png", BASE + "/still-b.png") : List.of(BASE + "/still-a.png"), source != Source.DOUBAN);
            }
            public Works personWorks(Resource r, Ref ref, String language) throws Exception {
                assertEquals(source, ref.source()); boolean late = call(source, "works", ref.id(), ref.kind());
                Work first = new Work(source, "701", "native-movie", late ? "LATE-STALE-PAYLOAD" : WORK, "Native original title", 2020, BASE + "/poster.png", "Native role");
                return new Works(source == Source.TMDB ? List.of(first, new Work(source, "702", "tv", "Second work", "", 2021, "", "")) : List.of(first), source == Source.TMDB);
            }
        }; }
        int count(Source source, String kind) { synchronized (calls) { return (int) calls.stream().filter(s -> s.startsWith(source + ":" + kind + ":")).count(); } }
        List<String> peopleCalls() { synchronized (calls) { return new ArrayList<>(calls); } }
        void assertNativeRefs() {
            for (Source source : Source.values()) {
                assertTrue(calls.contains(source + ":person:701:PERSON")); assertTrue(calls.contains(source + ":person:701:COMPANY"));
                assertTrue(calls.contains(source + ":photos:701:PERSON")); assertTrue(calls.contains(source + ":works:701:PERSON"));
            }
        }
    }
    private static Identity subject(Source source) { return new Identity(source, MediaType.MOVIE, "301"); }
    private static Ref ref(Source source, EntityKind kind) { return new Ref(source, "701", kind); }
    private static String name(Source source, EntityKind kind) { return source + " native " + kind; }
    private static String bio(Source source, EntityKind kind) { return source + " biography " + kind + "\nNative biography line two"; }
    private static String sourceControl(Source source) { return "peopleSource" + (source == Source.TMDB ? "Tmdb" : source == Source.DOUBAN ? "Douban" : "Bangumi"); }
    private Activity launchDetail(int route) {
        int mode = route == 0 ? Setting.DETAIL_OPEN_ENHANCED : route == 1 ? Setting.DETAIL_OPEN_ORIGINAL_ENHANCED : Setting.DETAIL_OPEN_FUSION;
        Setting.putDetailOpenMode(mode); Setting.putDetailThemeMode(route == 1 ? Setting.DETAIL_STYLE_NATIVE : Setting.DETAIL_STYLE_PROFILE);
        ensureHome();
        Activity[] host = {null}; ins.runOnMainSync(() -> host[0] = resumed()); detailLaunchTime = System.currentTimeMillis();
        ins.runOnMainSync(() -> {
            if (route == 0 || route == 3) TmdbDetailActivity.start(host[0], SITE, VOD, TITLE, BASE + "/poster.png", "", null, mode);
            else VideoActivity.startDirect(host[0], SITE, VOD, TITLE, BASE + "/poster.png");
        });
        Activity[] result = {null};
        await(() -> onUi(() -> {
            Activity a = resumed();
            if (a == null || ((route == 0 || route == 3) ? !(a instanceof TmdbDetailActivity) : !(a instanceof VideoActivity))) return false;
            Vod raw = (Vod) field(a, a instanceof VideoActivity ? "mVod" : "vod");
            if (raw == null || raw.getFlags().isEmpty()) return false; result[0] = a; return true;
        }), "loaded route " + route);
        return result[0];
    }
    private void ensureHome() {
        Intent home = new Intent().setClassName(ins.getTargetContext(), "com.fongmi.android.tv.ui.activity.HomeActivity").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        ins.getTargetContext().startActivity(home); await(() -> onUi(() -> resumed() != null && resumed().getClass().getSimpleName().equals("HomeActivity")), "Home fixture alive; destroy would clear config");
        assertFalse(VodConfig.get().getSite(SITE).getApi().isEmpty());
    }
    private void finishAll() {
        ins.runOnMainSync(() -> {
            for (Stage stage : Stage.values()) for (Activity a : new ArrayList<>(ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(stage)))
                if (!(a.getClass().getSimpleName().equals("HomeActivity")) && !a.isFinishing()) a.finish();
        }); settleFrames();
    }
    private DetailMetadataSession session() { return (DetailMetadataSession) field(current, current instanceof VideoActivity ? "mMetadataSession" : "metadataSession"); }
    private Snapshot snapshot() {
        await(() -> onUi(() -> !"[]".equals(photoState())), "automatic gallery settled before baseline");
        boolean playingRoute = current instanceof VideoActivity || Setting.getDetailOpenMode() == Setting.DETAIL_OPEN_FUSION;
        if (playingRoute) {
            await(() -> onUi(() -> ((History) field(current, current instanceof VideoActivity ? "mHistory" : "history")).getCreateTime() >= detailLaunchTime), "history initialized before people baseline");
            String errorId = current instanceof VideoActivity ? (phone() ? "errorText" : "text") : "playerError";
            await(() -> onUi(() -> { View v = controlNow(errorId); return v instanceof TextView && !((TextView) v).getText().toString().isEmpty(); }), "fixture playback reached rendered terminal error");
            String error = ((TextView) control(errorId)).getText().toString();
            settleFrames();
            assertEquals("terminal fixture error stable before clock release", error, ((TextView) control(errorId)).getText().toString());
            evidence.append("PLAYBACK_ERROR ").append(error).append('\n');
            ins.runOnMainSync(() -> ((com.fongmi.android.tv.utils.Clock) field(current, current instanceof VideoActivity ? "mClock" : "inlineClock")).release());
            evidence.append("Stable rendered fixture playback error reached; ").append(current instanceof VideoActivity ? "mClock" : "inlineClock").append(" released ONLY before new full-history baseline\n");
        }
        Snapshot[] value = {null}; ins.runOnMainSync(() -> value[0] = new Snapshot()); return value[0];
    }
    private final class Snapshot {
        final Vod vod;
        final List<Flag> flags;
        final List<List<Episode>> episodes = new ArrayList<>();
        final List<List<String>> urls = new ArrayList<>(), names = new ArrayList<>();
        final List<List<Integer>> indices = new ArrayList<>();
        final List<List<Boolean>> selections = new ArrayList<>();
        final List<String> lines = new ArrayList<>();
        final Object history, selectedFlag, selectedEpisode;
        final String fullVod, fullHistory, photos;
        Snapshot() {
            vod = (Vod) field(current, current instanceof VideoActivity ? "mVod" : "vod");
            flags = new ArrayList<>(vod.getFlags()); fullVod = com.fongmi.android.tv.App.gson().toJson(vod);
            history = field(current, current instanceof VideoActivity ? "mHistory" : "history"); fullHistory = com.fongmi.android.tv.App.gson().toJson(history);
            selectedFlag = current instanceof VideoActivity ? invoke(current, "getFlag") : field(current, "selectedFlag");
            selectedEpisode = current instanceof VideoActivity ? invoke(current, "getEpisode") : field(current, "inlinePlaybackEpisode");
            photos = photoState(); assertEquals(TITLE, vod.getName()); assertNull(vod.getTmdb()); assertEquals(1, flags.size());
            for (Flag flag : flags) {
                List<Episode> list = new ArrayList<>(flag.getEpisodes()); episodes.add(list); lines.add(flag.getFlag());
                urls.add(list.stream().map(Episode::getUrl).collect(java.util.stream.Collectors.toList()));
                names.add(list.stream().map(Episode::getName).collect(java.util.stream.Collectors.toList()));
                indices.add(list.stream().map(Episode::getIndex).collect(java.util.stream.Collectors.toList()));
                selections.add(list.stream().map(Episode::isSelected).collect(java.util.stream.Collectors.toList()));
            }
            assertEquals(List.of(BASE + "/video/first.mp4", BASE + "/video/second.mp4"), urls.get(0));
            assertEquals(List.of("Raw Episode 01", "Raw Episode 02"), names.get(0));
        }
        void assertUnchanged() { assertUnchanged(photos, false); }
        void assertUnchanged(String expectedPhotos, boolean equivalentHistoryAfterActivity) { ins.runOnMainSync(() -> {
            assertSame(vod, field(current, current instanceof VideoActivity ? "mVod" : "vod"));
            assertEquals("all raw Vod fields", fullVod, com.fongmi.android.tv.App.gson().toJson(vod)); assertNull(vod.getTmdb());
            assertEquals(flags.size(), vod.getFlags().size());
            for (int f = 0; f < flags.size(); f++) {
                Flag flag = vod.getFlags().get(f); assertSame(flags.get(f), flag); assertEquals(lines.get(f), flag.getFlag()); assertEquals(episodes.get(f).size(), flag.getEpisodes().size());
                for (int i = 0; i < episodes.get(f).size(); i++) {
                    Episode e = flag.getEpisodes().get(i); assertSame(episodes.get(f).get(i), e); assertEquals(urls.get(f).get(i), e.getUrl()); assertEquals(names.get(f).get(i), e.getName());
                    assertEquals(indices.get(f).get(i).intValue(), e.getIndex()); assertEquals(selections.get(f).get(i).booleanValue(), e.isSelected()); assertNull(e.getTmdbEpisode());
                }
            }
            assertSame(selectedFlag, current instanceof VideoActivity ? invoke(current, "getFlag") : field(current, "selectedFlag"));
            assertSame(selectedEpisode, current instanceof VideoActivity ? invoke(current, "getEpisode") : field(current, "inlinePlaybackEpisode"));
            Object actualHistory = field(current, current instanceof VideoActivity ? "mHistory" : "history");
            evidence.append("HISTORY beforeIdentity=").append(System.identityHashCode(history)).append(" afterIdentity=").append(System.identityHashCode(actualHistory)).append(" before=").append(fullHistory).append(" after=").append(com.fongmi.android.tv.App.gson().toJson(actualHistory)).append('\n');
            assertEquals("fullHistory (no omitted fields)", fullHistory, com.fongmi.android.tv.App.gson().toJson(actualHistory));
            if (!equivalentHistoryAfterActivity) assertSame(history, actualHistory);
            assertEquals(expectedPhotos, photoState());
        }); }
    }
    private String photoState() { return String.valueOf(field(current, current instanceof VideoActivity ? "mMetadataPhotos" : "metadataGalleryPhotos")); }
    private void activateEntry() {
        View target = action("metadata_people_action");
        assertFalse("panel absent before physical entry", hasControl("peopleClose"));
        if (!phone()) {
            evidence.append("TV entry initialTouchMode=").append(onUi(target::isInTouchMode)).append('\n');
            if (onUi(target::isInTouchMode)) {
                ins.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_UP);
                await(() -> onUi(() -> !target.isInTouchMode()), "real DPAD leaves touch mode");
            }
            ins.runOnMainSync(() -> {
                assertFalse("TV predecessor setup must leave touch mode", target.isInTouchMode());
                ViewGroup root = (ViewGroup) target.getRootView();
                View predecessor = root.findViewById(target.getNextFocusLeftId());
                assertNotNull("people entry must have a genuine left predecessor", predecessor); assertNotSame(target, predecessor);
                assertTrue("configured predecessor shown", predecessor.isShown());
                assertEquals("genuine entry chain", target.getId(), predecessor.getNextFocusRightId());
                assertTrue("focus only predecessor, never people target", predecessor.requestFocus());
                evidence.append("entry predecessor=").append(predecessor.getId()).append(" target=").append(target.getId()).append('\n');
            });
            ins.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_RIGHT);
            await(() -> onUi(target::hasFocus), "actual predecessor DPAD_RIGHT reaches People");
        }
        try { capture("people-entry-" + SystemClock.uptimeMillis() + "-after"); } catch (Exception e) { throw new AssertionError(e); }
        activate(target); await(() -> hasControl("peopleClose"), "first physical entry opens people (including loading/error)");
    }
    private View action(String tag) {
        View[] value = {null}; await(() -> onUi(() -> {
            value[0] = find(current.findViewById(android.R.id.content), v -> tag.equals(v.getTag()) && v.isEnabled() && v.isClickable() && v.isShown());
            if (value[0] == null) return false;
            value[0].requestRectangleOnScreen(new Rect(0, 0, value[0].getWidth(), value[0].getHeight()), true); return visible(value[0]);
        }), "visible action " + tag); return value[0];
    }
    private void awaitCredits(Source source) { awaitRows(2); awaitText(name(source, EntityKind.PERSON)); awaitText(name(source, EntityKind.COMPANY)); }
    private View creditRow(Source source, EntityKind kind) { for (int i = 0; i < 2; i++) { View row = row(i); if (onUi(() -> findText(row, name(source, kind)) != null)) return row; } throw new AssertionError("credit native ref not rendered"); }
    private void awaitRows(int count) { await(() -> onUi(() -> { View v = controlNow("peopleList"); return v instanceof RecyclerView && ((RecyclerView) v).getAdapter() != null && ((RecyclerView) v).getAdapter().getItemCount() == count; }), "people rows=" + count); }
    private View row(int index) {
        RecyclerView rv = (RecyclerView) control("peopleList"); ins.runOnMainSync(() -> rv.scrollToPosition(index));
        View[] value = {null}; await(() -> onUi(() -> { var holder = rv.findViewHolderForAdapterPosition(index); value[0] = holder == null ? null : holder.itemView; return value[0] != null && visible(value[0]); }), "visible people row=" + index); return value[0];
    }
    private boolean phone() { return ins.getTargetContext().getPackageName().endsWith(".meta3dphone"); }
    private void activate(View v) {
        if (phone()) { tap(v); return; }
        bounds(v); List<Integer>[] keys = new List[]{null};
        ins.runOnMainSync(() -> keys[0] = focusPath((ViewGroup) v.getRootView(), v));
        assertNotNull("physical focus path exists; never requestFocus target", keys[0]);
        for (int key : keys[0]) { ins.sendKeyDownUpSync(key); settleFrames(); }
        assertTrue("physical DPAD reached requested target", onUi(v::hasFocus));
        ins.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_CENTER); settleFrames();
    }
    private List<Integer> focusPath(ViewGroup root, View target) {
        View start = root.findFocus(); assertNotNull("dialog must establish initial real focus", start);
        int[] directions = {View.FOCUS_RIGHT, View.FOCUS_DOWN, View.FOCUS_LEFT, View.FOCUS_UP};
        int[] keycodes = {KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_UP};
        ArrayDeque<View> queue = new ArrayDeque<>(); Map<View, List<Integer>> paths = new IdentityHashMap<>(); queue.add(start); paths.put(start, List.of());
        while (!queue.isEmpty() && paths.size() <= 256) {
            View node = queue.remove(); if (node == target) return paths.get(node);
            for (int i = 0; i < directions.length; i++) {
                View next = FocusFinder.getInstance().findNextFocus(root, node, directions[i]);
                if (next != null && next.isShown() && !paths.containsKey(next)) { List<Integer> path = new ArrayList<>(paths.get(node)); path.add(keycodes[i]); paths.put(next, path); queue.add(next); }
            }
        }
        return null;
    }
    private void tap(View v) { settleFrames(); Rect r = bounds(v); int[] screen = new int[2]; ins.runOnMainSync(() -> v.getLocationOnScreen(screen)); r.offsetTo(screen[0], screen[1]); long down = SystemClock.uptimeMillis(); inject(down, MotionEvent.ACTION_DOWN, r.exactCenterX(), r.exactCenterY()); inject(down, MotionEvent.ACTION_UP, r.exactCenterX(), r.exactCenterY()); settleFrames(); }
    private void inject(long down, int action, float x, float y) { MotionEvent event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0); event.setSource(InputDevice.SOURCE_TOUCHSCREEN); try { assertTrue(ins.getUiAutomation().injectInputEvent(event, true)); } finally { event.recycle(); } }
    private boolean onUi(BooleanSupplier test) { boolean[] value = {false}; ins.runOnMainSync(() -> value[0] = test.getAsBoolean()); return value[0]; }
    private static Activity resumed() { return ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).stream().findFirst().orElse(null); }
    private boolean hasControl(String name) { return onUi(() -> controlNow(name) != null); }
    private View controlNow(String name) { for (View root : ownedRoots()) { View v = root.findViewById(id(name)); if (v != null && v.isShown()) return v; } return null; }
    private View control(String name) { View[] value = {null}; await(() -> onUi(() -> { value[0] = controlNow(name); return value[0] != null; }), name + " shown"); bounds(value[0]); return value[0]; }
    private int id(String name) { return ins.getTargetContext().getResources().getIdentifier(name, "id", ins.getTargetContext().getPackageName()); }
    private int idString(String name) { int value = ins.getTargetContext().getResources().getIdentifier(name, "string", ins.getTargetContext().getPackageName()); assertTrue("string exists " + name, value != 0); return value; }
    private boolean hasText(String text) { return onUi(() -> ownedRoots().stream().anyMatch(root -> findText(root, text) != null)); }
    private void awaitText(String text) { await(() -> hasText(text), "text=" + text); }
    private View findText(View root, String text) { return find(root, v -> v instanceof TextView && ((TextView) v).getText().toString().contains(text) && v.isShown()); }
    private View find(View root, java.util.function.Predicate<View> test) { if (root == null) return null; if (test.test(root)) return root; if (root instanceof ViewGroup) { ViewGroup group = (ViewGroup) root; for (int i = 0; i < group.getChildCount(); i++) { View result = find(group.getChildAt(i), test); if (result != null) return result; } } return null; }
    @SuppressWarnings("unchecked") private List<View> ownedRoots() {
        try {
            Class<?> type = Class.forName("android.view.WindowManagerGlobal"); Object manager = type.getMethod("getInstance").invoke(null);
            var member = type.getDeclaredField("mViews"); member.setAccessible(true); List<View> roots = new ArrayList<>((List<View>) member.get(manager)); List<View> result = new ArrayList<>();
            for (View root : roots) { if (!root.isShown() || !root.isAttachedToWindow()) continue;
                boolean owned = root == current.getWindow().getDecorView() || find(root, v -> { Context context = v.getContext(); while (context instanceof ContextWrapper && context != current) { Context next = ((ContextWrapper) context).getBaseContext(); if (next == context) break; context = next; } return context == current; }) != null;
                if (owned) result.add(root);
            } return result;
        } catch (Exception e) { throw new AssertionError(e); }
    }
    private boolean visible(View view) { Rect r = new Rect(); return view.isShown() && view.getGlobalVisibleRect(r) && r.width() >= view.getWidth() - 2 && r.height() >= view.getHeight() - 2 && r.width() > 0 && r.height() > 0; }
    private Rect bounds(View view) { Rect r = new Rect(); assertTrue("view fully visible, nonzero bounds", onUi(() -> visible(view) && view.getGlobalVisibleRect(r))); evidence.append("BOUNDS id=").append(view.getId()).append(" rect=").append(r).append('\n'); return r; }
    private void await(BooleanSupplier condition, String message) { long deadline = SystemClock.uptimeMillis() + 20000; while (SystemClock.uptimeMillis() < deadline) { if (condition.getAsBoolean()) return; ins.waitForIdleSync(); SystemClock.sleep(30); } throw new AssertionError("render timeout: " + message); }
    private void settleFrames() {
        CountDownLatch done = new CountDownLatch(1); boolean[] posted = {false};
        ins.runOnMainSync(() -> {
            Activity activity = resumed();
            if (activity == null || !activity.getWindow().getDecorView().isShown()) return;
            View decor = activity.getWindow().getDecorView(); posted[0] = true;
            decor.postOnAnimation(() -> decor.postOnAnimation(done::countDown));
        });
        if (posted[0]) try { assertTrue("two rendered frames", done.await(3, TimeUnit.SECONDS)); }
        catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new AssertionError(e); }
        ins.waitForIdleSync();
    }
    private Object field(Object object, String name) { try { Class<?> type = object.getClass(); while (type != null) { try { var field = type.getDeclaredField(name); field.setAccessible(true); return field.get(object); } catch (NoSuchFieldException e) { type = type.getSuperclass(); } } throw new NoSuchFieldException(name); } catch (Exception e) { throw new AssertionError(name, e); } }
    private Object invoke(Object object, String name) { try { Class<?> type = object.getClass(); while (type != null) { try { var method = type.getDeclaredMethod(name); method.setAccessible(true); return method.invoke(object); } catch (NoSuchMethodException e) { type = type.getSuperclass(); } } throw new NoSuchMethodException(name); } catch (Exception e) { throw new AssertionError(name, e); } }
    private File evidenceDir() { File dir = new File(ins.getTargetContext().getExternalFilesDir(null), "meta3d-evidence"); assertTrue(dir.isDirectory() || dir.mkdirs()); return dir; }
    private void capture(String name) throws Exception {
        settleFrames(); Bitmap bitmap = ins.getUiAutomation().takeScreenshot(); assertNotNull(bitmap);
        try (FileOutputStream stream = new FileOutputStream(new File(evidenceDir(), name + ".png"))) { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)); } finally { bitmap.recycle(); }
        evidence.append("AFTER ").append(name).append(" package=").append(ins.getTargetContext().getPackageName()).append(" viewport=").append(ins.getTargetContext().getResources().getDisplayMetrics()).append('\n');
        appendCalls(name);
    }
    private JSONArray counters() {
        HttpURLConnection connection = null;
        try { connection = (HttpURLConnection) new URL(BASE + "/counters").openConnection(); connection.setConnectTimeout(3000); connection.setReadTimeout(3000); try (var stream = connection.getInputStream(); var bytes = new java.io.ByteArrayOutputStream()) { byte[] buffer = new byte[4096]; int count; while ((count = stream.read(buffer)) != -1) bytes.write(buffer, 0, count); return new JSONArray(new String(bytes.toByteArray(), StandardCharsets.UTF_8)); } }
        catch (Exception e) { throw new AssertionError("fixture counters unavailable", e); } finally { if (connection != null) connection.disconnect(); }
    }
    private int searchCount(String title) {
        JSONArray counters = counters(); int count = 0;
        for (int i = 0; i < counters.length(); i++) { JSONObject event = counters.optJSONObject(i); JSONObject q = event == null ? null : event.optJSONObject("query"); JSONArray wd = q == null ? null : q.optJSONArray("wd"); if (wd != null && title.equals(wd.optString(0))) count++; } return count;
    }
    private void appendCalls(String label) {
        if (fixture == null) return;
        List<String> calls = fixture.peopleCalls();
        evidence.append("COUNTERS ").append(label).append(' ').append(calls).append('\n'); Log.i("META3D_DEVICE", label + " " + calls);
        try (FileOutputStream stream = new FileOutputStream(new File(evidenceDir(), "source-requests-" + label + "-" + SystemClock.uptimeMillis() + ".json"))) {
            stream.write(com.fongmi.android.tv.App.gson().toJson(calls).getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) { throw new AssertionError("write source request evidence", e); }
    }
    private void appendCounters() { evidence.append("SOURCE_HTTP_COUNTERS ").append(counters()).append('\n'); appendCalls("final"); }
}
