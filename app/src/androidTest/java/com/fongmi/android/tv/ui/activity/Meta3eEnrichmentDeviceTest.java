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
import com.fongmi.android.tv.api.config.VodConfig;
import com.fongmi.android.tv.bean.Config;
import com.fongmi.android.tv.bean.Vod;
import com.fongmi.android.tv.impl.Callback;
import com.fongmi.android.tv.metadata.DetailMetadata;
import com.fongmi.android.tv.metadata.DetailMetadata.*;
import com.fongmi.android.tv.metadata.MetadataAccess;
import com.fongmi.android.tv.metadata.MetadataPeople.*;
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
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

import com.fongmi.android.tv.ui.dialog.MetadataPeopleDialog;
import androidx.fragment.app.FragmentActivity;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

@RunWith(AndroidJUnit4.class)
public class Meta3eEnrichmentDeviceTest {
    @Test public void nativeImdbRatingHasOneValueAndPreservesOtherSources() throws Exception {
        if (!phone()) await(() -> onUi(() -> Boolean.TRUE.equals(call("isMetadataSessionBound", new Class<?>[]{}))), "native metadata session bound");
        Rating rating = new Rating(RatingSource.IMDB, 8.8, 10);
        DetailMetadata overlay = new DetailMetadata("META-3E native detail", "Local deterministic fixture only.", "", "", 2020, "movie", "", "", "", rating);
        ins.runOnMainSync(() -> {
            if (!phone()) {
                View root = current.getWindow().getDecorView();
                call("renderTmdbRatingChips", new Class<?>[]{View.class, ViewGroup.class, List.class},
                        root.findViewById(id("tmdbOmdbRatingsLabel")), root.findViewById(id("tmdbOmdbRatings")),
                        List.of(new String[]{"IMDB", "7.0", "#F5C518"}, new String[]{"烂番茄", "91%", "#FA320A"}, new String[]{"Metacritic", "82/100", "#FFCC33"}));
            }
            call(phone() ? "applyMetadataOverlay" : "applyDetailMetadataOverlay", new Class<?>[]{DetailMetadata.class}, overlay);
        });
        await(() -> hasText("8.8/10"), "IMDb rating is rendered in native detail");
        assertTrue("IMDb label", hasText("IMDb") || hasText("IMDB"));
        assertEquals("one visible IMDb label, no duplicate legacy chip", 1, visibleTextCount("imdb"));
        if (!phone()) {
            assertTrue("Rotten Tomatoes preserved", hasText("91%"));
            assertTrue("Metacritic preserved", hasText("82/100"));
        }
        ins.runOnMainSync(() -> {
            Class<?> labelType = phone() ? String.class : Object.class;
            for (String name : List.of("烂番茄", "Rotten Tomatoes", "Metacritic"))
                assertEquals("IMDb suppression must not match " + name, false,
                        call("matchesMetadataRatingSource", new Class<?>[]{labelType, RatingSource.class}, name, RatingSource.IMDB));
        });
        capture("imdb-native-detail-after"); assertRawUnchanged();
        evidence.append("PASS native IMDb 8.8/10 once; RT/MC suppression excluded; no key/network.\n");
    }

    @Test public void attributedBiographyLinksAndOriginalBiography() throws Exception {
        openPanel(); select(0); awaitText(BIO);
        assertEquals(string("metadata_biography_source", "en"), text("peopleBiographySource"));
        assertEquals("CC BY-SA 4.0", text("peopleBiographyLicense"));
        assertEquals(string("metadata_biography_attribution"), text("peopleBiographyArticle"));
        assertEquals(string("metadata_biography_modified"), text("peopleBiographyModified"));
        capture("biography-after");
        assertLink("peopleBiographyArticle", ARTICLE, "article-focused-after");
        assertLink("peopleBiographyLicense", LICENSE, "license-focused-after");
        activate(control("peopleBack")); select(1); awaitText(ORIGINAL);
        assertFalse("Original biography has no invented attribution", hasControl("peopleBiographyAttribution"));
        assertEquals(ORIGINAL, text("peopleBiographyText"));
        capture("original-biography-after");
        assertRawUnchanged();
    }

    @Test public void lateAttributionCannotCrossSelectionClosePolicyOrLifecycle() throws Exception {
        for (String transition : java.util.List.of("selection", "close", "policy", "lifecycle")) {
            resetFixture(); openPanel(); fixture.hold = true; select(0);
            assertTrue("delayed person entered", fixture.entered.await(10, java.util.concurrent.TimeUnit.SECONDS));
            if (transition.equals("selection")) {
                activate(control("peopleBack")); select(1); awaitText(ORIGINAL);
            } else if (transition.equals("close")) activate(control("peopleClose"));
            else if (transition.equals("policy")) {
                ins.runOnMainSync(() -> MetadataPreferences.setWikidataEnabled(false));
                await(() -> !hasControl("peopleClose"), "policy closes dialog");
            } else ins.runOnMainSync(current::finish);
            fixture.release.countDown();
            assertTrue("late provider finished", fixture.finished.await(10, java.util.concurrent.TimeUnit.SECONDS));
            await(() -> workers.get() == 0, "late callback drained"); settleFrames();
            assertFalse("no stale attribution after " + transition, hasControl("peopleBiographyAttribution"));
            assertFalse("no stale text after " + transition, hasText(BIO));
            if (transition.equals("selection")) {
                assertEquals(ORIGINAL, text("peopleBiographyText"));
                activate(control("peopleClose"));
            }
            evidence.append("PASS late attribution rejected: ").append(transition).append('\n');
            MetadataPreferences.setWikidataEnabled(true);
        }
    }

    private static final String BASE = "http://127.0.0.1:18587", SITE = "meta3e-fixture", VOD = "meta3e-vod";
    private static final String ARTICLE = "https://en.wikipedia.org/wiki/Tom_Hanks";
    private static final String LICENSE = "https://creativecommons.org/licenses/by-sa/4.0/";
    private static final String BIO = "Thomas Jeffrey Hanks is an American actor and filmmaker.\n"
            + "This deterministic English-language introduction exercises the native biography panel.\n"
            + "Article, authors and Creative Commons license remain available through touch and D-pad navigation.";
    private static final String ORIGINAL = "Original provider biography must remain unchanged.";
    private static final Resource RESOURCE = new Resource("meta3e-config", SITE, VOD);
    private static final Identity PIN = new Identity(Source.DOUBAN, MediaType.MOVIE, "301");
    private final Instrumentation ins = InstrumentationRegistry.getInstrumentation();
    private final StringBuilder evidence = new StringBuilder();
    private final Map<Source, Boolean> enabled = new EnumMap<>(Source.class);
    private final ExecutorService executor = Executors.newCachedThreadPool();
    private final AtomicInteger workers = new AtomicInteger();
    private Map<Source, MetadataProvider> original;
    private Activity current;
    private Fixture fixture;
    private String rawJson, oldTmdbConfig;
    private boolean isolated, oldMaster, oldWikidata, oldImdb, oldTmdb;
    private int oldMode, oldTheme;

    @Before public void setUp() throws Exception {
        Assume.assumeTrue("Explicit opt-in", "true".equals(InstrumentationRegistry.getArguments().getString("meta3eFixture")));
        String pkg = ins.getTargetContext().getPackageName();
        assertTrue("Never target production: " + pkg, pkg.equals("com.silent.android.webhtv.meta3ephone") || pkg.equals("com.silent.android.webhtv.meta3etv"));
        isolated = true;
        oldMaster = MetadataPreferences.isEnabled(); oldWikidata = MetadataPreferences.isWikidataEnabled(); oldImdb = MetadataPreferences.isImdbEnabled();
        oldTmdb = Setting.isTmdbEnabled(); oldTmdbConfig = Setting.getTmdbConfig();
        oldMode = Setting.getDetailOpenMode(); oldTheme = Setting.getDetailThemeMode();
        original = new EnumMap<>(providers());
        for (Source source : Source.values()) { enabled.put(source, MetadataPreferences.isSourceEnabled(source)); MetadataPreferences.setSourceEnabled(source, true); }
        MetadataPreferences.setEnabled(true); MetadataPreferences.setWikidataEnabled(true); MetadataPreferences.setImdbEnabled(false);
        Setting.putTmdbEnabled(false); Setting.putTmdbConfig(""); resetFixture();
        CountDownLatch loaded = new CountDownLatch(1); String[] error = {null};
        Config config = Config.find(BASE + "/config.json", 0).url(BASE + "/config.json").name("META-3E isolated fixture").interfaceKey(RESOURCE.configKey()).save();
        VodConfig.selectConfig(config, new Callback() {
            public void success() { loaded.countDown(); }
            public void error(String message) { error[0] = message; loaded.countDown(); }
        });
        assertTrue("fixture config load", loaded.await(20, TimeUnit.SECONDS)); assertNull(error[0]);
        assertFalse(VodConfig.get().getSite(SITE).isEmpty());
        Intent home = new Intent().setClassName(ins.getTargetContext(), "com.fongmi.android.tv.ui.activity.HomeActivity").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        ins.getTargetContext().startActivity(home);
        Setting.putDetailOpenMode(Setting.DETAIL_OPEN_ORIGINAL_ENHANCED); Setting.putDetailThemeMode(Setting.DETAIL_STYLE_NATIVE);
        await(() -> onUi(() -> {
            Activity host = resumed();
            if (host == null || !host.getClass().getSimpleName().equals("HomeActivity")) return false;
            VideoActivity.startDirect(host, SITE, VOD, "META-3E native detail", "");
            return true;
        }), "Home alive and detail launched atomically");
        await(() -> onUi(() -> {
            if (!(resumed() instanceof VideoActivity)) return false;
            current = resumed(); Object raw = field(current, "mVod");
            return raw instanceof Vod && !((Vod) raw).getFlags().isEmpty();
        }), "real VideoActivity fixture loaded");
        ins.runOnMainSync(() -> rawJson = com.fongmi.android.tv.App.gson().toJson(field(current, "mVod")));
        evidence.append("After-only: additive attribution; no reliable identical Before. Mock provider, no Wikimedia requests. Real VideoActivity/native dialog.\n");
    }

    @After public void tearDown() throws Exception {
        if (!isolated) { executor.shutdownNow(); return; }
        fixture.release.countDown();
        ins.runOnMainSync(() -> { if (current != null && !current.isFinishing()) current.finish(); });
        executor.shutdownNow(); assertTrue(executor.awaitTermination(10, TimeUnit.SECONDS));
        providers().clear(); providers().putAll(original); MetadataAccess.repository().clearCache();
        MetadataPreferences.setWikidataEnabled(oldWikidata); MetadataPreferences.setImdbEnabled(oldImdb); MetadataPreferences.setEnabled(oldMaster);
        enabled.forEach(MetadataPreferences::setSourceEnabled);
        Setting.putTmdbEnabled(oldTmdb); Setting.putTmdbConfig(oldTmdbConfig);
        Setting.putDetailOpenMode(oldMode); Setting.putDetailThemeMode(oldTheme);
        try (FileOutputStream stream = new FileOutputStream(new File(evidenceDir(), "evidence-" + SystemClock.uptimeMillis() + ".txt"))) {
            stream.write(evidence.toString().getBytes(StandardCharsets.UTF_8));
        }
    }

    private void openPanel() {
        ins.runOnMainSync(() -> MetadataPeopleDialog.show((FragmentActivity) current, MetadataAccess.repository(), RESOURCE,
                new Query("META-3E native detail", 2020, MediaType.MOVIE, "en"), () -> RESOURCE,
                command -> { workers.incrementAndGet(); executor.execute(() -> { try { command.run(); } finally { workers.decrementAndGet(); } }); },
                ins::runOnMainSync));
        awaitRows(2);
    }
    private void resetFixture() throws Exception {
        if (fixture != null) fixture.release.countDown();
        MetadataAccess.repository().clearCache(); MetadataAccess.repository().clear(RESOURCE);
        fixture = new Fixture();
        for (Source source : Source.values()) providers().put(source, fixture.provider(source));
        assertTrue(MetadataAccess.repository().pin(RESOURCE, PIN));
    }
    @SuppressWarnings("unchecked") private Map<Source, MetadataProvider> providers() throws Exception {
        var f = MetadataRepository.class.getDeclaredField("providers"); f.setAccessible(true);
        return (Map<Source, MetadataProvider>) f.get(MetadataAccess.repository());
    }
    private final class Fixture {
        volatile boolean hold;
        final CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1), finished = new CountDownLatch(1);
        MetadataProvider provider(Source source) { return new MetadataProvider() {
            public Source source() { return source; }
            public List<Candidate> search(Resource r, Query q) { return List.of(new Candidate(new Identity(source, MediaType.MOVIE, "301"), q.title(), 2020, "")); }
            public DetailMetadata detail(Resource r, Identity id, String language) { return new DetailMetadata("META-3E native detail", "", "", "", 2020, "movie", "", "", "", null); }
            public List<Credit> people(Resource r, Identity id, String language) {
                return List.of(new Credit(new Ref(source, "701", EntityKind.PERSON), "English Wikipedia fixture", "Actor", ""),
                        new Credit(new Ref(source, "702", EntityKind.PERSON), "Original biography fixture", "Actor", ""));
            }
            public Person person(Resource r, Ref ref, String language) throws Exception {
                if (ref.id().equals("702")) return new Person(ref, "Original biography fixture", ORIGINAL, List.of(), "");
                if (hold) {
                    entered.countDown(); boolean done = false; long deadline = SystemClock.uptimeMillis() + 20000;
                    while (!done && SystemClock.uptimeMillis() < deadline) {
                        try { done = release.await(Math.max(1, deadline - SystemClock.uptimeMillis()), TimeUnit.MILLISECONDS); }
                        catch (InterruptedException ignored) { /* Simulate a provider that completes after cancellation. */ }
                    }
                    assertTrue("late fixture released", done); finished.countDown();
                }
                return new Person(ref, "English Wikipedia fixture", BIO, List.of(), "",
                        new BiographyAttribution("Wikipedia", "en", ARTICLE, LICENSE, true));
            }
        }; }
    }
    private Object call(String name, Class<?>[] types, Object... args) {
        try { var method = current.getClass().getDeclaredMethod(name, types); method.setAccessible(true); return method.invoke(current, args); }
        catch (Exception e) { throw new AssertionError(name, e); }
    }
    private int visibleTextCount(String text) {
        int[] count = {0};
        ins.runOnMainSync(() -> {
            ArrayDeque<View> views = new ArrayDeque<>(ownedRoots());
            while (!views.isEmpty()) {
                View view = views.removeFirst();
                if (view instanceof TextView && view.isShown() && ((TextView) view).getText().toString().toLowerCase(java.util.Locale.ROOT).contains(text)) count[0]++;
                if (view instanceof ViewGroup group) for (int i = 0; i < group.getChildCount(); i++) views.addLast(group.getChildAt(i));
            }
        });
        return count[0];
    }
    private void assertRawUnchanged() { ins.runOnMainSync(() -> assertEquals("Raw playback Vod is untouched", rawJson, com.fongmi.android.tv.App.gson().toJson(field(current, "mVod")))); }
    private void select(int index) { awaitRows(2); activate(row(index)); }
    private String string(String name, Object... args) { return ins.getTargetContext().getString(idString(name), args); }
    private String text(String name) { String[] value = {null}; View view = control(name); ins.runOnMainSync(() -> value[0] = ((TextView) view).getText().toString()); return value[0]; }
    private void assertLink(String id, String expected, String captureName) throws Exception {
        View view = control(id); focus(view); capture(captureName);
        List<Intent> intents = new ArrayList<>();
        Instrumentation.ActivityMonitor monitor = new Instrumentation.ActivityMonitor() {
            @Override public Instrumentation.ActivityResult onStartActivity(Intent intent) {
                intents.add(new Intent(intent)); return new Instrumentation.ActivityResult(Activity.RESULT_CANCELED, null);
            }
        };
        boolean resolvable = new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(expected)).resolveActivity(current.getPackageManager()) != null;
        ins.addMonitor(monitor);
        try { activate(view); } finally { ins.removeMonitor(monitor); }
        assertEquals("safe link launch count", resolvable ? 1 : 0, intents.size());
        if (resolvable) { assertEquals(Intent.ACTION_VIEW, intents.get(0).getAction()); assertEquals(expected, intents.get(0).getDataString()); }
        assertTrue("native dialog survives intercepted link/no handler", hasControl("peopleClose"));
        evidence.append("PASS link ").append(expected).append(" handler=").append(resolvable).append(" intercepted=").append(intents.size()).append('\n');
    }
    private void focus(View view) {
        if (phone()) return;
        if (onUi(view::isInTouchMode)) ins.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_DOWN);
        List<Integer>[] keys = new List[]{null};
        ins.runOnMainSync(() -> keys[0] = focusPath((ViewGroup) view.getRootView(), view));
        assertNotNull("D-pad route exists; never requestFocus target", keys[0]);
        for (int key : keys[0]) { ins.sendKeyDownUpSync(key); settleFrames(); }
        assertTrue("actual D-pad focus", onUi(view::hasFocus));
        evidence.append("DPAD ").append(view.getId()).append(" keys=").append(keys[0]).append('\n');
    }
    private void awaitRows(int count) { await(() -> onUi(() -> { View v = controlNow("peopleList"); return v instanceof RecyclerView && ((RecyclerView) v).getAdapter() != null && ((RecyclerView) v).getAdapter().getItemCount() == count; }), "people rows=" + count); }
    private View row(int index) {
        RecyclerView rv = (RecyclerView) control("peopleList"); ins.runOnMainSync(() -> rv.scrollToPosition(index));
        View[] value = {null}; await(() -> onUi(() -> { var holder = rv.findViewHolderForAdapterPosition(index); value[0] = holder == null ? null : holder.itemView; return value[0] != null && visible(value[0]); }), "visible people row=" + index); return value[0];
    }
    private boolean phone() { return ins.getTargetContext().getPackageName().endsWith(".meta3ephone"); }
    private void activate(View view) { if (phone()) tap(view); else { focus(view); ins.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_CENTER); settleFrames(); } }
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
    private File evidenceDir() { File dir = new File(ins.getTargetContext().getExternalFilesDir(null), "meta3e-evidence"); assertTrue(dir.isDirectory() || dir.mkdirs()); return dir; }
    private void capture(String name) throws Exception {
        settleFrames(); Bitmap bitmap = ins.getUiAutomation().takeScreenshot(); assertNotNull(bitmap);
        try (FileOutputStream stream = new FileOutputStream(new File(evidenceDir(), name + ".png"))) { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)); } finally { bitmap.recycle(); }
        evidence.append("AFTER ").append(name).append(" package=").append(ins.getTargetContext().getPackageName()).append(" viewport=").append(ins.getTargetContext().getResources().getDisplayMetrics()).append('\n');
    }
}
