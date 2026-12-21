package com.fongmi.android.tv.ui.activity;

import static org.junit.Assert.*;
import android.app.Activity;
import android.app.Instrumentation;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.graphics.drawable.BitmapDrawable;
import android.os.SystemClock;
import android.util.Log;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.ListView;
import android.widget.TextView;
import androidx.recyclerview.widget.RecyclerView;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry;
import androidx.test.runner.lifecycle.Stage;
import androidx.viewpager2.widget.ViewPager2;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.api.config.VodConfig;
import com.fongmi.android.tv.bean.Config;
import com.fongmi.android.tv.bean.Episode;
import com.fongmi.android.tv.bean.Vod;
import com.fongmi.android.tv.impl.Callback;
import com.fongmi.android.tv.metadata.DetailMetadata;
import com.fongmi.android.tv.metadata.DetailMetadata.*;
import com.fongmi.android.tv.metadata.MetadataAccess;
import com.fongmi.android.tv.metadata.MetadataFieldRules;
import com.fongmi.android.tv.metadata.MetadataFieldRules.*;
import com.fongmi.android.tv.metadata.MetadataPreferences;
import com.fongmi.android.tv.metadata.MetadataProvider;
import com.fongmi.android.tv.metadata.MetadataRepository;
import com.fongmi.android.tv.setting.Setting;
import com.fongmi.android.tv.ui.adapter.TmdbPhotoAdapter;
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
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

@RunWith(AndroidJUnit4.class)
public class Meta3bGalleryDeviceTest {
    private static final String BASE = "http://127.0.0.1:18584";
    private static final String SITE = "meta-three-b-fixture", VOD = "meta3b-vod-1";
    private static final String TITLE = "META-3B Raw Source Title", TEXT = "META-3B Enhanced Text";
    private static final List<String> PHOTOS = List.of(BASE + "/still-a.png", BASE + "/still-b.png");
    private static final Resource A = new Resource("meta3b-config-a", SITE, VOD), B = new Resource("meta3b-config-b", SITE, VOD);
    private static final Identity PIN_A = new Identity(Source.DOUBAN, MediaType.MOVIE, "301"), PIN_B = new Identity(Source.DOUBAN, MediaType.MOVIE, "302");
    private final Instrumentation ins = InstrumentationRegistry.getInstrumentation();
    private final StringBuilder evidence = new StringBuilder();
    private final Map<Source, Boolean> enabled = new EnumMap<>(Source.class);
    private final AtomicInteger forbiddenCalls = new AtomicInteger();
    private Map<Source, MetadataProvider> original;
    private MetadataFieldRules oldRules;
    private Fixture fixture;
    private boolean isolated, master, tmdbEnabled;
    private String tmdbConfig;
    private int oldMode, oldTheme;

    @Before public void setUp() throws Exception {
        Assume.assumeTrue("Explicit fixture opt-in required", "true".equals(InstrumentationRegistry.getArguments().getString("meta3bFixture")));
        String pkg = ins.getTargetContext().getPackageName();
        assertTrue("Non-isolated target " + pkg, pkg.equals("com.silent.android.webhtv.meta3bphone") || pkg.equals("com.silent.android.webhtv.meta3btv"));
        isolated = true;
        master = MetadataPreferences.isEnabled(); oldRules = MetadataPreferences.fieldRules();
        tmdbEnabled = Setting.isTmdbEnabled(); tmdbConfig = Setting.getTmdbConfig(); oldMode = Setting.getDetailOpenMode(); oldTheme = Setting.getDetailThemeMode();
        for (Source source : Source.values()) { enabled.put(source, MetadataPreferences.isSourceEnabled(source)); MetadataPreferences.setSourceEnabled(source, true); }
        MetadataPreferences.setEnabled(true);
        MetadataPreferences.setFieldRules(MetadataFieldRules.defaults().withRule(Field.TITLE, new Rule(Mode.PRIORITY, List.of(Origin.DOUBAN, Origin.SOURCE))));
        Setting.putTmdbEnabled(false); Setting.putTmdbConfig("");
        original = new EnumMap<>(providers());
        for (Source source : Source.values()) providers().put(source, new MetadataProvider() {
            public Source source() { return source; }
            public List<Candidate> search(Resource r, Query q) { return List.of(); }
            public DetailMetadata detail(Resource r, Identity id, String language) { return null; }
            public List<String> photos(Resource r, Identity id, String language) { forbiddenCalls.incrementAndGet(); return List.of(BASE + "/poster.png"); }
        });
        freshFixture();
        MetadataAccess.repository().clear(A); MetadataAccess.repository().clear(B);
        CountDownLatch loaded = new CountDownLatch(1);
        Config config = Config.find(BASE + "/config1.json", 0).url(BASE + "/config1.json").name("META-3B Fixture").interfaceKey(A.configKey()).save();
        VodConfig.selectConfig(config, new Callback() {
            @Override public void success() { loaded.countDown(); }
            @Override public void error(String error) { loaded.countDown(); }
        });
        assertTrue("fixture load timeout", loaded.await(15, TimeUnit.SECONDS));
        assertFalse("fixture site missing", VodConfig.get().getSite(SITE).isEmpty());
        assertEquals(A, MetadataAccess.currentResource(SITE, VOD));
    }

    @After public void tearDown() throws Exception {
        if (!isolated) return;
        finishAll();
        if (fixture != null) fixture.release.countDown();
        MetadataAccess.repository().clear(A); MetadataAccess.repository().clear(B); MetadataAccess.repository().clearCache();
        if (original != null) { providers().clear(); providers().putAll(original); }
        MetadataPreferences.setFieldRules(oldRules); MetadataPreferences.setEnabled(master);
        for (Source source : enabled.keySet()) MetadataPreferences.setSourceEnabled(source, enabled.get(source));
        Setting.putTmdbEnabled(tmdbEnabled); Setting.putTmdbConfig(tmdbConfig); Setting.putDetailOpenMode(oldMode); Setting.putDetailThemeMode(oldTheme);
        try (FileOutputStream stream = new FileOutputStream(new File(evidenceDir(), "checks.txt"), true)) { stream.write(evidence.toString().getBytes(StandardCharsets.UTF_8)); }
    }

    @Test public void standaloneAutomaticPhotosFollowTextAcrossFourSkins() throws Exception {
        for (int mode : new int[]{Setting.DETAIL_OPEN_FUSION, Setting.DETAIL_OPEN_ENHANCED, Setting.DETAIL_OPEN_CINEMA, Setting.DETAIL_OPEN_PLAYER}) verifyDetail(mode, false);
    }

    @Test public void nativeAndDirectGalleryPreservePlaybackAndDiscardClosedActivity() throws Exception {
        for (int mode : new int[]{Setting.DETAIL_OPEN_FUSION, Setting.DETAIL_OPEN_ORIGINAL_ENHANCED, Setting.DETAIL_OPEN_DIRECT}) verifyDetail(mode, true);
        freshFixture(); Activity activity = launchDetail(Setting.DETAIL_OPEN_ORIGINAL_ENHANCED, true);
        assertTrue("photos entered before close", fixture.entered.await(15, TimeUnit.SECONDS));
        awaitText(activity, TEXT); Fixture stale = fixture;
        ins.runOnMainSync(activity::finish);
        await(() -> onUi(activity::isDestroyed), "old activity destroyed");
        stale.release.countDown(); assertTrue("cancelled provider exits", stale.done.await(5, TimeUnit.SECONDS));
        Activity host = launchHost();
        assertFalse("late callback cannot open gallery on next activity", shown("metadataGalleryAction"));
        assertFalse("late callback cannot open old dialog", shown("close"));
        assertTrue(onUi(() -> resumed() == host));
        evidence.append("PASS closed-activity stale provider completion cannot open gallery on new host\n");
    }

    @Test public void photosRulesDisableSourcesEmptyAndResetPreservePins() throws Exception {
        fixture.result = List.of(PHOTOS.get(1)); fixture.release.countDown();
        Query query = new Query(TITLE, 2020, MediaType.MOVIE, "en");
        DetailMetadata embedded = data(List.of(PHOTOS.get(0)));
        MetadataPreferences.setFieldRules(MetadataFieldRules.defaults());
        assertEquals("unpinned embedded TMDB without extra fetch", PHOTOS, MetadataAccess.repository().resolvePhotos(A, query, embedded));
        MetadataPreferences.setSourceEnabled(Source.TMDB, false);
        assertEquals(List.of(PHOTOS.get(1)), MetadataAccess.repository().resolvePhotos(A, query, embedded));
        MetadataPreferences.setSourceEnabled(Source.DOUBAN, false);
        assertTrue("source-disabled images must not leak from embedded detail", MetadataAccess.repository().resolvePhotos(A, query, embedded).isEmpty());
        MetadataPreferences.setSourceEnabled(Source.DOUBAN, true);
        assertTrue(MetadataAccess.repository().pin(A, PIN_A)); assertTrue(MetadataAccess.repository().pin(B, PIN_B));
        MetadataPreferences.setSourceEnabled(Source.TMDB, true);
        assertEquals("pin must exclude unproven old TMDB snapshot", List.of(PHOTOS.get(1)), MetadataAccess.repository().resolvePhotos(A, query, embedded));
        MetadataPreferences.setSourceEnabled(Source.TMDB, false); MetadataPreferences.setSourceEnabled(Source.DOUBAN, false);
        assertEquals(0, forbiddenCalls.get());
        Intent intent = new Intent().setClassName(ins.getTargetContext(), "com.fongmi.android.tv.ui.activity." + (phone() ? "HomeActivity" : "SettingActivity")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (phone()) intent.putExtra("nav_position", 1);
        ins.getTargetContext().startActivity(intent); await(() -> onUi(() -> resumed() != null), "settings resumed");
        tap(view("tmdb")); if (!phone() && !shown("metadataFieldRules")) tap(view("tmdb"));
        MetadataPreferences.setSourceEnabled(Source.TMDB, true); MetadataPreferences.setSourceEnabled(Source.DOUBAN, true);
        tap(view("metadataFieldRules")); tap(view("fieldSelector"));
        ListView[] fieldPicker = {null};
        await(() -> onUi(() -> {
            for (View root : roots()) {
                fieldPicker[0] = findType(root, ListView.class);
                if (fieldPicker[0] != null) return true;
            }
            return false;
        }), "field picker list attached");
        ins.runOnMainSync(() -> fieldPicker[0].setSelectionFromTop(Field.PHOTOS.ordinal(), 0));
        tap(text(R.string.metadata_fields_photos));
        bounds(view("sourceTmdb")); bounds(view("sourceDouban")); bounds(view("ratingMode"));
        assertFalse("Bangumi photos unsupported", shown("sourceBangumi")); assertFalse("source cover unsupported", shown("sourceLocal"));
        tap(view("ratingMode")); tap(text(R.string.metadata_fields_priority));
        assertEquals(Mode.PRIORITY, MetadataPreferences.fieldRules().rule(Field.PHOTOS).mode());
        for (String source : List.of("sourceTmdb", "sourceDouban")) { tap(view(source)); tap(text(R.string.metadata_fields_disable)); }
        assertTrue(MetadataPreferences.fieldRules().rule(Field.PHOTOS).order().isEmpty());
        MetadataPreferences.setSourceEnabled(Source.TMDB, true); MetadataPreferences.setSourceEnabled(Source.DOUBAN, true);
        assertTrue("empty rule wins even over enabled sources and pins", MetadataAccess.repository().resolvePhotos(A, query, embedded).isEmpty());
        MetadataPreferences.setSourceEnabled(Source.TMDB, false); MetadataPreferences.setSourceEnabled(Source.DOUBAN, false); capture("photos-rules-empty");
        tap(view("reset")); assertEquals(MetadataFieldRules.defaults(), MetadataPreferences.fieldRules());
        assertEquals(PIN_A, MetadataAccess.repository().pinned(A)); assertEquals(PIN_B, MetadataAccess.repository().pinned(B));
        assertFalse(MetadataPreferences.isSourceEnabled(Source.TMDB)); assertFalse(MetadataPreferences.isSourceEnabled(Source.DOUBAN));
        assertFalse(Setting.isTmdbEnabled()); assertEquals("", Setting.getTmdbConfig());
        capture("photos-rules-reset"); tap(view("cancel"));
        // The mobile HomeActivity owns VodConfig; keep it alive until this flow ends.
        assertFalse("Source must remain loaded for the detail check", VodConfig.get().getSite(SITE).getApi().isEmpty());
        Activity empty = launchDetail(Setting.DETAIL_OPEN_ENHANCED, false); awaitText(empty, TITLE);
        assertFalse("no photos means no dedicated action", onUi(() -> galleryActions(empty).stream().anyMatch(v -> screenVisible(v, false))));
        assertRaw(empty, null); assertEquals(0, forbiddenCalls.get());
        evidence.append("PASS PHOTOS priority/empty/reset, unsupported sources hidden, disabled source privacy, two config-scoped pins preserved\n");
    }

    private void verifyDetail(int mode, boolean nativePage) throws Exception {
        freshFixture(); Activity activity = launchDetail(mode, nativePage);
        String label = (nativePage ? "native-" : "standalone-") + mode;
        try {
            assertTrue("automatic photos enters without gallery click", fixture.entered.await(15, TimeUnit.SECONDS));
            awaitText(activity, TEXT);
            assertEquals("provider must still be blocked after text", 1L, fixture.release.getCount());
            checkpoint(activity, label + "-blocked-before-release");
            assertTrue("expected target Activity resumed", onUi(() -> resumed() == activity));
            assertFalse("no screen-visible action on active target while blocked", onUi(() -> galleryActions(activity).stream().anyMatch(v -> screenVisible(v, false))));
            Vod raw = assertRaw(activity, null); List<Episode> episodes = new ArrayList<>(raw.getFlags().get(0).getEpisodes());
            List<String> legacy = legacyGallery(activity);
            capture(label + "-text-before-photos");
            fixture.release.countDown();
            checkpoint(activity, label + "-released");
            await(() -> onUi(() -> !photoSnapshot(activity).isEmpty()), label + " automatic photo callback snapshot");
            checkpoint(activity, label + "-callback-delivered");
            View action = activeGalleryAction(activity, label); bounds(action);
            assertTrue("active gallery action must handle a real click", onUi(action::isClickable));
            assertEquals(ins.getTargetContext().getString(R.string.metadata_gallery_action), ((TextView) action).getText().toString());
            capture(label + "-gallery-action-after"); activate(action);
            bounds(view("close")); bounds(view("title"));
            RecyclerView recycler = (RecyclerView) view("recycler");
            assertTrue(onUi(() -> recycler.getAdapter() instanceof TmdbPhotoAdapter));
            assertTrue(onUi(() -> PHOTOS.equals(((TmdbPhotoAdapter) recycler.getAdapter()).getItems())));
            for (int i = 0; i < PHOTOS.size(); i++) {
                final int position = i; ins.runOnMainSync(() -> recycler.scrollToPosition(position));
                View[] card = {null}; await(() -> { ins.runOnMainSync(() -> { var holder = recycler.findViewHolderForAdapterPosition(position); card[0] = holder == null ? null : holder.itemView; }); return card[0] != null; }, "photo card " + i);
                bounds(card[0]); ImageView image = card[0].findViewById(R.id.photo); assertImage(image, i);
                capture(label + "-thumbnail-" + i);
                if (i == 0) {
                    activate(card[0]); bounds(text(R.string.detail_image_save));
                    ViewPager2 pager = topPager(); await(() -> onUi(() -> pager.getCurrentItem() == 0), "first fullscreen page");
                    assertImage(pagerImage(pager), 0); capture(label + "-fullscreen");
                    page(pager, true); await(() -> onUi(() -> pager.getCurrentItem() == 1 && pager.getScrollState() == ViewPager2.SCROLL_STATE_IDLE), "real next page"); assertImage(pagerImage(pager), 1);
                    page(pager, false); await(() -> onUi(() -> pager.getCurrentItem() == 0 && pager.getScrollState() == ViewPager2.SCROLL_STATE_IDLE), "real previous page");
                    ins.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK); await(() -> onUi(() -> findType(roots().get(0), ViewPager2.class) == null), "fullscreen back");
                }
            }
            activate(view("close")); await(() -> !shown("close"), "gallery close");
            assertSame(raw, assertRaw(activity, episodes)); assertEquals("legacy gallery snapshot changed", legacy, legacyGallery(activity));
            assertEquals("no TMDB/Bangumi extra photo request", 0, forbiddenCalls.get());
            evidence.append("PASS mode=").append(mode).append(" native=").append(nativePage).append(" automatic text-before-photos, visible action/thumbnails/fullscreen/next/previous/back, raw identities/URLs and old galleries unchanged\n");
        } catch (AssertionError failure) {
            checkpoint(activity, label + "-failure"); capture(label + "-failure"); throw failure;
        } finally { finishAll(); fixture.release.countDown(); }
    }

    private List<View> galleryActions(Activity activity) {
        List<View> result = new ArrayList<>(); collectGalleryActions(activity.findViewById(android.R.id.content), result); return result;
    }
    private void collectGalleryActions(View root, List<View> result) {
        if (root == null) return;
        if (root.getId() == id("metadataGalleryAction") || root instanceof TextView tv && ins.getTargetContext().getString(R.string.metadata_gallery_action).contentEquals(tv.getText())) result.add(root);
        if (root instanceof ViewGroup group) for (int i = 0; i < group.getChildCount(); i++) collectGalleryActions(group.getChildAt(i), result);
    }
    private boolean screenVisible(View view, boolean fullRequired) {
        if (!view.isShown() || !view.isAttachedToWindow() || view.getAlpha() <= 0 || view.getWidth() <= 0 || view.getHeight() <= 0) return false;
        Rect visible = new Rect(), frame = new Rect(); int[] screen = new int[2], window = new int[2];
        view.getLocationOnScreen(screen); view.getLocationInWindow(window); view.getWindowVisibleDisplayFrame(frame);
        if (!view.getGlobalVisibleRect(visible)) return false;
        visible.offset(screen[0] - window[0], screen[1] - window[1]);
        Rect full = new Rect(screen[0], screen[1], screen[0] + view.getWidth(), screen[1] + view.getHeight());
        return fullRequired ? full.equals(visible) && frame.contains(full) : Rect.intersects(frame, visible);
    }
    private View activeGalleryAction(Activity activity, String label) {
        View[] action = {null};
        await(() -> onUi(() -> {
            if (resumed() != activity) return false;
            for (View candidate : galleryActions(activity)) if (candidate.isShown() && candidate.isEnabled() && candidate.isClickable()) {
                candidate.requestRectangleOnScreen(new Rect(0, 0, candidate.getWidth(), candidate.getHeight()), true);
                if (screenVisible(candidate, true)) { action[0] = candidate; return true; }
            }
            return false;
        }), label + " fully screen-visible active gallery action");
        checkpoint(activity, label + "-action-found"); return action[0];
    }
    @SuppressWarnings("unchecked") private List<String> photoSnapshot(Activity activity) { return (List<String>) field(activity, activity instanceof VideoActivity ? "mMetadataPhotos" : "metadataGalleryPhotos"); }
    private void checkpoint(Activity activity, String label) {
        StringBuilder state = new StringBuilder("CHECKPOINT ").append(label).append('\n');
        ins.runOnMainSync(() -> {
            boolean nativePage = activity instanceof VideoActivity;
            DetailMetadataSession session = (DetailMetadataSession) field(activity, nativePage ? "mMetadataSession" : "metadataSession");
            state.append("target=").append(activity).append(" resumed=").append(resumed()).append(" finishing=").append(activity.isFinishing()).append(" destroyed=").append(activity.isDestroyed())
                    .append(" mode=").append(Setting.getDetailOpenMode()).append(" theme=").append(Setting.getDetailThemeMode()).append(" intentMode=").append(activity.getIntent().getIntExtra("detail_mode", -1))
                    .append(" fusion=").append(activity.getIntent().getBooleanExtra("fusion", false)).append(" session=").append(session).append(" bound=").append(session != null && session.isBound())
                    .append(" resource=").append(MetadataAccess.currentResource(SITE, VOD)).append(" photos=").append(photoSnapshot(activity)).append(" fixtureEntered=").append(fixture.entered.getCount())
                    .append(" released=").append(fixture.release.getCount()).append(" done=").append(fixture.done.getCount()).append(" calls=").append(fixture.calls.get()).append(" active=").append(fixture.active.get())
                    .append(" cache=").append(photoCacheState()).append('\n');
            state.append("content ").append(viewState(activity.findViewById(android.R.id.content))).append('\n');
            for (String host : List.of("actionRow", "tmdbActions", "tmdbActionsScroll", "rematch", "rematchFusion", "tmdbRematch")) state.append("host ").append(host).append(' ').append(viewState(activity.findViewById(id(host)))).append('\n');
            List<View> actions = galleryActions(activity); state.append("matchingActions=").append(actions.size()).append('\n');
            for (View action : actions) {
                state.append("action ").append(viewState(action)).append('\n');
                View parent = action;
                for (int depth = 0; depth < 6 && parent.getParent() instanceof View; depth++) { parent = (View) parent.getParent(); state.append(" ancestor ").append(viewState(parent)).append('\n'); }
            }
        });
        String value = state.toString(); evidence.append(value); Log.i("Meta3bTest", value);
        try (FileOutputStream stream = new FileOutputStream(new File(evidenceDir(), "checkpoints.txt"), true)) { stream.write(value.getBytes(StandardCharsets.UTF_8)); }
        catch (java.io.IOException e) { throw new IllegalStateException("checkpoint write", e); }
    }
    private String viewState(View view) {
        if (view == null) return "null";
        Rect visible = new Rect(), frame = new Rect(); int[] location = new int[2]; view.getLocationOnScreen(location); boolean hasRect = view.getGlobalVisibleRect(visible); view.getWindowVisibleDisplayFrame(frame);
        String name; try { name = view.getResources().getResourceName(view.getId()); } catch (android.content.res.Resources.NotFoundException e) { name = Integer.toString(view.getId()); }
        return view.getClass().getSimpleName() + " id=" + name + " text=" + (view instanceof TextView tv ? tv.getText() : "") + " visibility=" + view.getVisibility() + " shown=" + view.isShown()
                + " attached=" + view.isAttachedToWindow() + " enabled=" + view.isEnabled() + " clickable=" + view.isClickable() + " alpha=" + view.getAlpha() + " full=" + new Rect(location[0], location[1], location[0] + view.getWidth(), location[1] + view.getHeight())
                + " globalRect=" + hasRect + ":" + visible + " frame=" + frame + " screenVisible=" + screenVisible(view, false) + " fullScreenVisible=" + screenVisible(view, true);
    }

    private void freshFixture() throws Exception {
        if (fixture != null) { await(() -> fixture.active.get() == 0, "previous provider cancelled/completed before replacement"); fixture.release.countDown(); }
        evidence.append("FIXTURE cache-before-clear=").append(photoCacheState()).append(" oldCalls=").append(fixture == null ? 0 : fixture.calls.get()).append(" oldActive=").append(fixture == null ? 0 : fixture.active.get()).append('\n');
        MetadataAccess.repository().clearCache(); fixture = new Fixture(); providers().put(Source.DOUBAN, fixture);
        assertEquals("cache empty before new mode", "{}", photoCacheState());
    }
    private final class Fixture implements MetadataProvider {
        final CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1), done = new CountDownLatch(1);
        final AtomicInteger calls = new AtomicInteger(), active = new AtomicInteger();
        volatile List<String> result = PHOTOS;
        public Source source() { return Source.DOUBAN; }
        public List<Candidate> search(Resource r, Query q) { return List.of(new Candidate(PIN_A, TITLE, 2020, "")); }
        public DetailMetadata detail(Resource r, Identity id, String language) { return data(List.of()); }
        public List<String> photos(Resource r, Identity id, String language) throws Exception {
            calls.incrementAndGet(); active.incrementAndGet(); entered.countDown();
            try { if (!release.await(30, TimeUnit.SECONDS)) throw new IllegalStateException("unreleased fixture"); return result; } finally { active.decrementAndGet(); done.countDown(); }
        }
    }
    private static DetailMetadata data(List<String> photos) { return new DetailMetadata(TEXT, "DOUBAN fixture overview", "", "", 2020, "movie", "Fixture", "Fixture", "Fixture", null, List.of(), photos); }
    @SuppressWarnings("unchecked") private Map<Source, MetadataProvider> providers() throws Exception { var f = MetadataRepository.class.getDeclaredField("providers"); f.setAccessible(true); return (Map<Source, MetadataProvider>) f.get(MetadataAccess.repository()); }
    private Activity launchHost() {
        ins.getTargetContext().startActivity(new Intent(ins.getTargetContext(), AppBrandingActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        Activity[] host = {null}; await(() -> { ins.runOnMainSync(() -> host[0] = resumed()); return host[0] instanceof AppBrandingActivity; }, "bounded host resumed"); return host[0];
    }
    private Activity launchDetail(int mode, boolean nativePage) {
        Setting.putDetailOpenMode(mode);
        Setting.putDetailThemeMode(mode == Setting.DETAIL_OPEN_CINEMA ? Setting.DETAIL_STYLE_CINEMA : mode == Setting.DETAIL_OPEN_ORIGINAL_ENHANCED || mode == Setting.DETAIL_OPEN_DIRECT ? Setting.DETAIL_STYLE_NATIVE : Setting.DETAIL_STYLE_PROFILE);
        int canonicalMode = Setting.getDetailOpenMode();
        if (mode == Setting.DETAIL_OPEN_CINEMA) {
            assertEquals(Setting.DETAIL_OPEN_ENHANCED, canonicalMode);
            assertEquals(Setting.DETAIL_STYLE_CINEMA, Setting.getDetailThemeMode());
        }
        Activity host = launchHost();
        ins.runOnMainSync(() -> { if (nativePage) VideoActivity.startDirect(host, SITE, VOD, TITLE, BASE + "/poster.png"); else TmdbDetailActivity.start(host, SITE, VOD, TITLE, BASE + "/poster.png", "", null, canonicalMode); });
        Activity[] target = {null};
        await(() -> {
            ins.runOnMainSync(() -> {
                Activity current = resumed();
                if (current == null || (nativePage ? !(current instanceof VideoActivity) : !(current instanceof TmdbDetailActivity))) return;
                Vod raw = (Vod) field(current, nativePage ? "mVod" : "vod");
                if (raw != null && !raw.getFlags().isEmpty()) target[0] = current;
            });
            return target[0] != null;
        }, "loaded detail mode " + mode);
        return target[0];
    }
    private Vod assertRaw(Activity activity, List<Episode> identities) {
        Vod[] value = {null}; ins.runOnMainSync(() -> value[0] = (Vod) field(activity, activity instanceof VideoActivity ? "mVod" : "vod"));
        Vod raw = value[0]; assertNotNull(raw); assertNull(raw.getTmdb()); assertEquals(TITLE, raw.getName()); assertEquals("Fixture Line A", raw.getPlayFrom());
        assertEquals("Raw Episode 01$" + BASE + "/video/first.mp4#Raw Episode 02$" + BASE + "/video/second.mp4", raw.getPlayUrl());
        List<Episode> episodes = raw.getFlags().get(0).getEpisodes(); assertEquals(2, episodes.size());
        for (int i = 0; i < 2; i++) { Episode e = episodes.get(i); assertEquals("Raw Episode 0" + (i + 1), e.getName()); assertEquals(BASE + "/video/" + (i == 0 ? "first" : "second") + ".mp4", e.getUrl()); assertNull(e.getTmdbEpisode()); if (identities != null) assertSame(identities.get(i), e); }
        return raw;
    }
    private List<String> legacyGallery(Activity activity) {
        List<String> result = new ArrayList<>(); ins.runOnMainSync(() -> {
            if (activity instanceof TmdbDetailActivity) for (String name : List.of("detailTmdbPhotos", "detailTmdbPosters", "tmdbEpisodePhotos", "tmdbSeasonPhotos")) result.add(name + "=" + field(activity, name));
            for (String name : List.of("tmdbPhotos", "tmdbPosters", "episodePhotoList", "posterList")) { View v = activity.findViewById(id(name)); if (v instanceof RecyclerView rv) result.add(name + "=" + v.getVisibility() + ":" + (rv.getAdapter() instanceof TmdbPhotoAdapter adapter ? adapter.getItems() : "none")); }
        }); return result;
    }
    private void assertImage(ImageView image, int index) {
        assertNotNull("image view", image); bounds(image);
        await(() -> onUi(() -> { if (!(image.getDrawable() instanceof BitmapDrawable d)) return false; Bitmap original = d.getBitmap(); Bitmap b = original.getConfig() == Bitmap.Config.HARDWARE ? original.copy(Bitmap.Config.ARGB_8888, false) : original; int color = b.getPixel(b.getWidth() / 2, b.getHeight() / 2); if (b != original) b.recycle(); int red = (color >> 16) & 255, blue = color & 255; return index == 0 ? red > 180 && blue < 80 : blue > 180 && red < 80; }), "decoded distinct still " + index);
    }
    private ViewPager2 topPager() { ViewPager2[] pager = {null}; await(() -> { ins.runOnMainSync(() -> pager[0] = findType(roots().get(0), ViewPager2.class)); return pager[0] != null; }, "fullscreen pager"); return pager[0]; }
    private ImageView pagerImage(ViewPager2 pager) {
        ImageView[] image = {null}; await(() -> { ins.runOnMainSync(() -> { RecyclerView rv = (RecyclerView) pager.getChildAt(0); var holder = rv.findViewHolderForAdapterPosition(pager.getCurrentItem()); image[0] = holder == null ? null : findType(holder.itemView, ImageView.class); }); return image[0] != null; }, "fullscreen image"); return image[0];
    }
    private void page(ViewPager2 pager, boolean next) {
        if (!phone()) { ins.sendKeyDownUpSync(next ? KeyEvent.KEYCODE_DPAD_RIGHT : KeyEvent.KEYCODE_DPAD_LEFT); return; }
        Rect r = bounds(pager); float start = r.left + r.width() * (next ? .8f : .2f), end = r.left + r.width() * (next ? .2f : .8f); long time = SystemClock.uptimeMillis();
        for (int i = 0; i <= 12; i++) { inject(time, i == 0 ? MotionEvent.ACTION_DOWN : i == 12 ? MotionEvent.ACTION_UP : MotionEvent.ACTION_MOVE, start + (end - start) * i / 12, r.centerY()); SystemClock.sleep(20); }
    }
    private boolean phone() { return ins.getTargetContext().getPackageName().endsWith(".meta3bphone"); }
    private void activate(View v) { if (phone()) tap(v); else { bounds(v); ins.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_UP); assertTrue("focusable action/card", onUi(v::requestFocus)); ins.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_CENTER); } }
    private boolean onUi(BooleanSupplier predicate) { boolean[] value = {false}; ins.runOnMainSync(() -> value[0] = predicate.getAsBoolean()); return value[0]; }
    private static Object field(Object object, String name) { try { var f = object.getClass().getDeclaredField(name); f.setAccessible(true); return f.get(object); } catch (ReflectiveOperationException e) { throw new IllegalStateException(name, e); } }
    private static Activity resumed() { return ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).stream().findFirst().orElse(null); }
    private void finishAll() {
        List<Activity> closing = new ArrayList<>();
        ins.runOnMainSync(() -> { for (Stage stage : List.of(Stage.RESUMED, Stage.PAUSED, Stage.STARTED, Stage.STOPPED, Stage.CREATED)) for (Activity a : new ArrayList<>(ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(stage))) if (!closing.contains(a)) { closing.add(a); a.finish(); } });
        await(() -> onUi(() -> resumed() == null && closing.stream().allMatch(a -> a.isDestroyed() && !a.getWindow().getDecorView().isAttachedToWindow())), "destroyed activities and detached old windows");
        if (fixture != null) await(() -> fixture.active.get() == 0, "provider completion after activity cancellation");
    }
    private String photoCacheState() { MetadataRepository repository = MetadataAccess.repository(); synchronized (repository) { return field(repository, "photoCache").toString(); } }
    @SuppressWarnings("unchecked") private static List<View> roots() { try { Class<?> c = Class.forName("android.view.WindowManagerGlobal"); var f = c.getDeclaredField("mViews"); f.setAccessible(true); var views = (List<View>) f.get(c.getMethod("getInstance").invoke(null)); var reversed = new ArrayList<View>(); for (int i = views.size() - 1; i >= 0; i--) reversed.add(views.get(i)); return reversed; } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); } }
    private int id(String name) { int id = ins.getTargetContext().getResources().getIdentifier(name, "id", R.class.getPackage().getName()); return id != 0 ? id : ins.getTargetContext().getResources().getIdentifier(name, "id", ins.getTargetContext().getPackageName()); }
    private View findId(String name) { for (View root : roots()) { View v = root.findViewById(id(name)); if (v != null && v.isShown()) return v; } return null; }
    private boolean shown(String name) { return onUi(() -> findId(name) != null); }
    private View view(String name) { View[] result = {null}; await(() -> { ins.runOnMainSync(() -> result[0] = findId(name)); return result[0] != null; }, "view " + name); return result[0]; }
    private View text(int resource) { String label = ins.getTargetContext().getString(resource); View[] result = {null}; await(() -> { ins.runOnMainSync(() -> { for (View root : roots()) { result[0] = findText(root, label); if (result[0] != null) break; } }); return result[0] != null; }, "text " + label); return result[0]; }
    private static View findText(View root, String value) { if (!root.isShown()) return null; if (root instanceof TextView tv && tv.getText().toString().contains(value)) return root; if (root instanceof ViewGroup group) for (int i = 0; i < group.getChildCount(); i++) { View found = findText(group.getChildAt(i), value); if (found != null) return found; } return null; }
    private static <T extends View> T findType(View root, Class<T> type) { if (type.isInstance(root) && root.isShown()) return type.cast(root); if (root instanceof ViewGroup group) for (int i = 0; i < group.getChildCount(); i++) { T found = findType(group.getChildAt(i), type); if (found != null) return found; } return null; }
    private Rect bounds(View view) {
        Rect full = new Rect(), visible = new Rect(), frame = new Rect(); boolean[] state = new boolean[3];
        ins.runOnMainSync(() -> view.requestRectangleOnScreen(new Rect(0, 0, view.getWidth(), view.getHeight()), true));
        Rect previous = new Rect(); int[] stable = {0};
        await(() -> onUi(() -> {
            int[] point = new int[2]; view.getLocationOnScreen(point);
            Rect current = new Rect(point[0], point[1], point[0] + view.getWidth(), point[1] + view.getHeight());
            stable[0] = screenVisible(view, true) && current.equals(previous) ? stable[0] + 1 : 0;
            previous.set(current);
            return stable[0] >= 2;
        }), "stable full bounds id=" + view.getId() + " previous=" + previous);
        ins.runOnMainSync(() -> { int[] screen = new int[2], window = new int[2]; view.getLocationOnScreen(screen); view.getLocationInWindow(window); full.set(screen[0], screen[1], screen[0] + view.getWidth(), screen[1] + view.getHeight()); state[0] = view.getGlobalVisibleRect(visible); visible.offset(screen[0] - window[0], screen[1] - window[1]); view.getWindowVisibleDisplayFrame(frame); state[1] = view.isShown(); state[2] = view.isEnabled(); });
        String sample = "id=" + view.getId() + " full=" + full + " visible=" + visible + " frame=" + frame; evidence.append(sample).append('\n');
        assertTrue(sample, state[0] && state[1] && state[2]); assertFalse(sample, full.isEmpty()); assertEquals(sample, full, visible); assertTrue(sample, frame.contains(full)); return full;
    }
    private void tap(View view) { Rect r = bounds(view); long now = SystemClock.uptimeMillis(); inject(now, MotionEvent.ACTION_DOWN, r.exactCenterX(), r.exactCenterY()); SystemClock.sleep(40); inject(now, MotionEvent.ACTION_UP, r.exactCenterX(), r.exactCenterY()); SystemClock.sleep(150); }
    private void inject(long down, int action, float x, float y) { MotionEvent event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0); event.setSource(InputDevice.SOURCE_TOUCHSCREEN); try { assertTrue("physical touch injection", ins.getUiAutomation().injectInputEvent(event, true)); } finally { event.recycle(); } }
    private void awaitText(Activity activity, String value) { await(() -> onUi(() -> findText(activity.findViewById(android.R.id.content), value) != null), "text before photos: " + value); }
    private static void await(BooleanSupplier condition, String label) { long end = SystemClock.uptimeMillis() + 15000; do { if (condition.getAsBoolean()) return; SystemClock.sleep(100); } while (SystemClock.uptimeMillis() < end); fail("Timeout: " + label); }
    private File evidenceDir() { File dir = ins.getTargetContext().getExternalFilesDir("meta3b-evidence"); assertNotNull(dir); return dir; }
    private void capture(String name) throws Exception { Bitmap bitmap = ins.getUiAutomation().takeScreenshot(); assertNotNull(bitmap); try (FileOutputStream stream = new FileOutputStream(new File(evidenceDir(), name + ".png"))) { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)); } finally { bitmap.recycle(); } }
}
