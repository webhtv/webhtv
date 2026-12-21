package com.fongmi.android.tv.player.engine;

import static org.junit.Assert.*;

import android.content.Intent;
import android.os.Looper;
import android.os.Parcel;
import androidx.fragment.app.FragmentActivity;
import com.fongmi.android.tv.App;
import com.fongmi.android.tv.api.DanmakuApi;
import com.fongmi.android.tv.api.SiteApi;
import com.fongmi.android.tv.api.config.VodConfig;
import com.fongmi.android.tv.bean.Danmaku;
import com.fongmi.android.tv.bean.Episode;
import com.fongmi.android.tv.bean.Flag;
import com.fongmi.android.tv.bean.History;
import com.fongmi.android.tv.bean.Result;
import com.fongmi.android.tv.bean.Site;
import com.fongmi.android.tv.player.PlayerManager;
import com.fongmi.android.tv.player.Source;
import com.fongmi.android.tv.service.PlaybackService;
import com.fongmi.android.tv.setting.DanmakuSetting;
import com.fongmi.android.tv.setting.PlayerSetting;
import com.fongmi.android.tv.ui.activity.PlaybackActivity;
import com.fongmi.android.tv.ui.activity.VideoActivity;
import com.fongmi.android.tv.ui.adapter.EpisodeAdapter;
import com.fongmi.android.tv.ui.adapter.FlagAdapter;
import com.fongmi.android.tv.ui.dialog.DanmakuDialog;
import com.fongmi.android.tv.utils.Util;
import com.github.catvod.Init;
import com.github.catvod.net.OkHttp;
import com.google.gson.JsonParser;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.annotation.LooperMode;
import org.robolectric.shadows.ShadowActivity;
import org.robolectric.shadows.ShadowLooper;
import org.robolectric.util.ReflectionHelpers;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import okhttp3.Call;
import okhttp3.OkHttpClient;
import okhttp3.Response;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = PlaySpecDanmakuTest.TestApp.class,
        shadows = {PlaySpecDanmakuTest.VideoUiIsolation.class, PlaySpecDanmakuTest.SurfaceIsolation.class, PlaySpecDanmakuTest.DialogCapture.class, PlaySpecDanmakuTest.SourceIsolation.class})
@LooperMode(LooperMode.Mode.PAUSED)
public class PlaySpecDanmakuTest {
    private MockWebServer server;
    private OkHttpClient client;
    private final List<RecordingManager> managers = new ArrayList<>();

    public static class TestApp extends App { @Override public void onCreate() { Init.set(this); } }

    @Before public void setup() throws Exception {
        server = new MockWebServer(); server.start();
        client = new OkHttpClient.Builder().build();
        ReflectionHelpers.setField(OkHttp.get(), "client", client);
        ReflectionHelpers.setField(VodConfig.get(), "sites", Collections.emptyList());
        ReflectionHelpers.setField(VodConfig.get(), "home", null);
        DialogCapture.reset();
        DanmakuSetting.putLoad(true); DanmakuSetting.putAuto(true); DanmakuSetting.putSpiderFirst(false);
        DanmakuSetting.putApiUrl(server.url("/danmaku").toString());
    }

    @After public void cleanup() throws Exception {
        DanmakuApi.cancel(); client.dispatcher().cancelAll(); server.shutdown();
        for (RecordingManager manager : managers) manager.release();
        client.connectionPool().evictAll(); client.dispatcher().executorService().shutdownNow();
        ReflectionHelpers.setField(VodConfig.get(), "sites", Collections.emptyList());
        ReflectionHelpers.setField(VodConfig.get(), "home", null);
        DialogCapture.reset();
    }

    @Test public void absentAndEmptyListsAreOwnedEmptyReadOnlyLists() {
        for (PlaySpec spec : Arrays.asList(PlaySpec.from("k", "https://example.test/v.mp4", Map.of(), null),
                PlaySpec.from(Result.objectFrom("{\"url\":\"https://example.test/v.mp4\",\"danmaku\":[]}"), "k", null))) {
            assertNotNull(spec.getDanmakus()); assertTrue(spec.getDanmakus().isEmpty());
            assertReadOnly(spec.getDanmakus());
            Danmaku manual = richDanmaku("Manual", "https://dm.test/manual.xml", "bili", "hub");
            spec.setDanmaku(manual);
            assertEquals(1, spec.getDanmakus().size());
            assertNotSame(manual, spec.getDanmakus().get(0));
            assertTrue(spec.getDanmakus().get(0).isSelected());
            assertFalse("setDanmaku must not mutate caller selection", manual.isSelected());
        }
    }

    @Test public void resultSourcesDeepCopyNormalizeResetSelectionAndIsolatePeers() {
        for (boolean parse : new boolean[]{false, true}) {
            Result result = sources();
            Danmaku first = result.getDanmaku().get(0);
            Danmaku second = result.getDanmaku().get(1);
            first.setSelected(false);
            second.setSelected(true);
            Danmaku dup = richDanmaku("EP1-DUP", "https://dm.test/a.xml", "other", "otherApi");
            List<Danmaku> dirtyInput = new ArrayList<>(Arrays.asList(null, Danmaku.empty(), first, dup, second));
            ReflectionHelpers.setField(result, "danmaku", dirtyInput);

            PlaySpec spec = parse ? PlaySpec.fromParse(result, "k", null) : PlaySpec.from(result, "k", null);
            PlaySpec peer = PlaySpec.from(result, "k", null);

            assertEquals("Result input list structure must remain untouched", 5, dirtyInput.size());
            assertFalse("Result first item selected flag must not be mutated", first.isSelected());
            assertTrue("Result second item selected flag must not be mutated", second.isSelected());

            assertEquals(2, spec.getDanmakus().size());
            assertNotSame(first, spec.getDanmakus().get(0));
            assertNotSame(second, spec.getDanmakus().get(1));
            assertNotSame(spec.getDanmakus().get(0), peer.getDanmakus().get(0));
            assertTrue(spec.getDanmakus().get(0).isSelected());
            assertFalse(spec.getDanmakus().get(1).isSelected());
            assertEquals(1, selectedCount(spec));
            assertEquals("EP1-A", spec.getDanmakus().get(0).getName());
            assertEquals("api1 · bilibili", spec.getDanmakus().get(0).getSourceName());
            assertEquals("api2 · tencent", spec.getDanmakus().get(1).getSourceName());
            assertReadOnly(spec.getDanmakus());

            spec.setDanmaku(spec.getDanmakus().get(1));
            assertEquals("https://dm.test/b.xml", selected(spec).getUrl());
            assertEquals("peer PlaySpec from same Result must keep independent selection", "https://dm.test/a.xml", selected(peer).getUrl());
            assertTrue("Result second item remains untouched", second.isSelected());
        }
    }

    @Test public void internalAddSetNullEmptyAndDuplicateCloneWithoutLeakingOrMutatingCaller() {
        Result result = sources(); List<Danmaku> input = result.getDanmaku();
        input.get(1).setSelected(true);
        PlaySpec spec = PlaySpec.from(result, "k", null); List<Danmaku> view = spec.getDanmakus();

        Danmaku added = richDanmaku("Added", "https://dm.test/added.xml", "iqiyi", "hub");
        added.setSelected(true);
        spec.addDanmaku(null);
        spec.addDanmaku(Danmaku.empty());
        spec.addDanmaku(added);
        spec.addDanmaku(Danmaku.from("https://dm.test/added.xml"));
        assertEquals(3, view.size());
        assertNotSame(added, view.get(2));
        assertFalse(view.get(2).isSelected());
        assertTrue("addDanmaku must not mutate caller item selected flag", added.isSelected());
        assertEquals("hub · iqiyi", view.get(2).getSourceName());
        assertEquals(1, selectedCount(spec));

        Danmaku manual = richDanmaku("Manual", "https://dm.test/manual.xml", "youku", "api3");
        spec.setDanmaku(manual);
        assertEquals(4, view.size());
        assertNotSame(manual, view.get(0));
        assertSame(view.get(0), selected(spec));
        assertEquals(1, selectedCount(spec));
        assertFalse("setDanmaku must not mutate caller item selected flag", manual.isSelected());
        assertEquals("api3 · youku", view.get(0).getSourceName());
        manual.setName("MutatedAfterSet");
        assertEquals("Manual", view.get(0).getName());

        spec.setDanmaku(null);
        assertNull(selected(spec));
        assertEquals(0, selectedCount(spec));
        assertEquals(4, view.size());

        spec.setDanmaku(input.get(1));
        assertEquals("https://dm.test/b.xml", selected(spec).getUrl());
        assertNotSame(input.get(1), selected(spec));
        assertEquals(1, selectedCount(spec));

        spec.setDanmaku(Danmaku.empty());
        assertNull(selected(spec));
        assertEquals(0, selectedCount(spec));

        assertEquals(2, input.size());
        assertTrue(input.get(1).isSelected());
        input.clear();
        assertEquals(4, view.size());
        assertReadOnly(view);
    }

    @Test public void formatCopyDeepCopiesSelectionAndMetadataWithoutLeakage() {
        PlaySpec spec = PlaySpec.from(sources(), "k", null);
        spec.setDanmaku(spec.getDanmakus().get(1));
        PlaySpec copy = spec.copyWithFormat("application/x-mpegURL");

        assertNotSame(spec.getDanmakus().get(0), copy.getDanmakus().get(0));
        assertNotSame(spec.getDanmakus().get(1), copy.getDanmakus().get(1));
        assertEquals("https://dm.test/b.xml", selected(spec).getUrl());
        assertEquals("https://dm.test/b.xml", selected(copy).getUrl());
        assertEquals("api1 · bilibili", copy.getDanmakus().get(0).getSourceName());
        assertEquals("api2 · tencent", copy.getDanmakus().get(1).getSourceName());
        assertReadOnly(copy.getDanmakus());

        spec.setDanmaku(spec.getDanmakus().get(0));
        assertEquals("https://dm.test/a.xml", selected(spec).getUrl());
        assertEquals("mutating original PlaySpec selection must not leak into format copy", "https://dm.test/b.xml", selected(copy).getUrl());

        copy.addDanmaku(Danmaku.from("https://dm.test/extra.xml"));
        assertEquals(2, spec.getDanmakus().size());
        assertEquals(3, copy.getDanmakus().size());

        spec.setDanmaku(null);
        PlaySpec clearedCopy = spec.copyWithFormat("video/mp4");
        assertNull(selected(clearedCopy));
        assertEquals(0, selectedCount(clearedCopy));
    }

    @Test public void siteFlagDefaultsAndIntegerValuesSurviveJsonAndParcel() throws Exception {
        String[] flags = {"", ",\"danmaku\":null", ",\"danmaku\":0", ",\"danmaku\":1", ",\"danmaku\":2", ",\"danmaku\":-1"};
        int[] values = {1, 1, 0, 1, 2, -1};
        for (int i = 0; i < flags.length; i++) {
            Site site = site("s", flags[i]);
            assertEquals(Integer.valueOf(values[i]), site.getDanmaku());
            Parcel parcel = Parcel.obtain();
            try {
                site.writeToParcel(parcel, 0); parcel.setDataPosition(0);
                assertEquals(Integer.valueOf(values[i]), Site.CREATOR.createFromParcel(parcel).getDanmaku());
            } finally { parcel.recycle(); }
        }
    }

    @Test public void siteOptOutOnlyBlocksAutoAndKeepsManualAndSpiderFirstRules() throws Exception {
        assertFalse(DanmakuApi.canAutoSearch(site("off", ",\"danmaku\":0"), Collections.emptyList()));
        for (String value : new String[]{"", ",\"danmaku\":null", ",\"danmaku\":1", ",\"danmaku\":2", ",\"danmaku\":-1"})
            assertTrue(DanmakuApi.canAutoSearch(site("on", value), Collections.emptyList()));
        assertTrue(DanmakuApi.canAutoSearch(null, Collections.emptyList()));
        assertTrue(DanmakuApi.canAutoSearch(Collections.emptyList()));
        DanmakuSetting.putSpiderFirst(true);
        assertFalse(DanmakuApi.canAutoSearch(site("on", ""), Collections.singletonList(Danmaku.from("https://dm.test/spider.xml"))));
        assertTrue(DanmakuApi.canAutoSearch(site("on", ""), null));
        server.enqueue(new MockResponse().setBody("[{\"url\":\"" + server.url("/manual.xml") + "\"}]"));
        Call manual = new DanmakuApi().newScopedCall("manual", "1"); assertNotNull(manual);
        try (Response response = manual.execute()) { assertEquals(1, DanmakuApi.arrayFrom(DanmakuApi.readResponse(response)).size()); }
    }

    @Config(sdk = 27)
    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    @Test public void activityAutomaticLookupUsesResultKeyRatherThanActiveOrHomeSite() throws Exception {
        Site off = site("off", ",\"danmaku\":0"), on = site("on", ",\"danmaku\":1");
        ReflectionHelpers.setField(VodConfig.get(), "sites", Arrays.asList(off, on));
        ReflectionHelpers.setField(VodConfig.get(), "home", on);
        TestVideo activeOn = host("on"); lookup(activeOn, playbackResult("off"));
        assertNull(ReflectionHelpers.getField(activeOn, "mAutoDanmakuCall")); assertEquals(0, server.getRequestCount());
        ReflectionHelpers.setField(VodConfig.get(), "home", off);
        TestVideo activeOff = host("off");
        CountDownLatch idle = response("allowed.xml"); lookup(activeOff, playbackResult("on"));
        assertNotNull(ReflectionHelpers.getField(activeOff, "mAutoDanmakuCall"));
        assertTrue(idle.await(5, TimeUnit.SECONDS)); drain();
        assertEquals(Collections.singletonList(server.url("/allowed.xml").toString()), activeOff.manager.applied);
        TestVideo unknown = host("off"); idle = response("unknown.xml"); lookup(unknown, playbackResult("absent"));
        assertNotNull(ReflectionHelpers.getField(unknown, "mAutoDanmakuCall"));
        assertTrue(idle.await(5, TimeUnit.SECONDS)); drain();
        assertEquals(Collections.singletonList(server.url("/unknown.xml").toString()), unknown.manager.applied);
    }

    @Config(sdk = 27)
    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    @Test public void everyActivityManualEntryWiresCallbackBeforePlayerAndInvalidatesPostedAutomaticResult() throws Exception {
        String[] entries = Util.isMobile() ? new String[]{"onDanmaku", "onDanmakuPanel"} : new String[]{"onDanmaku"};
        for (String method : entries) {
            assertNotNull(method + " must exist in current flavor VideoActivity", VideoActivity.class.getDeclaredMethod(method));
            TestVideo host = host("on"); CountDownLatch idle = response("late.xml"); lookup(host, playbackResult("on"));
            DanmakuApi.OwnedSearch call = ReflectionHelpers.getField(host, "mAutoDanmakuCall"); assertNotNull(call);
            assertTrue(idle.await(5, TimeUnit.SECONDS));
            DialogCapture.reset();
            ReflectionHelpers.callInstanceMethod(VideoActivity.class, host, method);
            assertEquals(method + " must register onManualSelection before player() so pending URI is gated",
                    Arrays.asList("onManualSelection", "player", "show"), DialogCapture.callOrder);
            assertSame(host.manager, DialogCapture.player);
            assertNotNull(method + " must wire the manual callback", DialogCapture.callback);
            DialogCapture.callback.run();
            assertTrue((boolean) ReflectionHelpers.getField(call, "canceled"));
            assertNull(ReflectionHelpers.getField(host, "mAutoDanmaku"));
            assertNull(ReflectionHelpers.getField(host, "mAutoDanmakuCall"));
            drain(); assertTrue("posted auto result must not override manual choice", host.manager.applied.isEmpty());
        }
    }

    @Test public void danmakuCopyPreservesAllMetadataAndSelectedWithoutAliasing() {
        Danmaku input = richDanmaku("Source", "https://dm.test/copy.xml", "bilibili", "apiName");
        input.setSelected(true);
        Danmaku copy = input.copy();
        assertNotSame(input, copy);
        assertEquals(input.toString(), copy.toString());
        input.setName("Changed"); input.setUrl("https://dm.test/changed.xml"); input.setSelected(false);
        assertEquals("Source", copy.getName());
        assertEquals("https://dm.test/copy.xml", copy.getUrl());
        assertEquals("apiName · bilibili", copy.getSourceName());
        assertTrue(copy.isSelected());
    }

    @Test public void normalTypeFourCmsAndPushResultsCarryTheirRequestedSiteKey() throws Exception {
        Site api = site("type4", ",\"type\":4,\"api\":\"" + server.url("/player") + "\",\"danmaku\":0");
        Site cms = site("cms", ",\"type\":1,\"danmaku\":0");
        ReflectionHelpers.setField(VodConfig.get(), "sites", Arrays.asList(api, cms));
        server.enqueue(new MockResponse().setBody("{\"url\":\"https://example.test/api.mp4\",\"parse\":0,\"key\":\"provider-spoof\"}"));
        Result fromApi = SiteApi.playerContent("type4", "line", "episode", PlayerSetting.EXO);
        assertEquals("type4", fromApi.getKey());
        assertEquals("https://example.test/api.mp4", fromApi.getRealUrl());
        assertFalse(DanmakuApi.canAutoSearch(VodConfig.get().getSite(fromApi.getKey()), fromApi.getDanmaku()));
        assertNotNull(server.takeRequest(5, TimeUnit.SECONDS));
        Result direct = SiteApi.playerContent("cms", "line", "https://example.test/direct.mp4", PlayerSetting.EXO);
        assertEquals("cms", direct.getKey());
        assertEquals("https://example.test/direct.mp4", direct.getRealUrl());
        assertFalse(DanmakuApi.canAutoSearch(VodConfig.get().getSite(direct.getKey()), direct.getDanmaku()));
        Result pushed = SiteApi.playerContent("push_agent", "line", "https://example.test/push.mp4", PlayerSetting.EXO);
        assertEquals("push_agent", pushed.getKey());
        assertEquals("https://example.test/push.mp4", pushed.getRealUrl());
    }

    @Config(sdk = 27)
    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    @Test public void restoredDialogHostExposesOnlyCurrentBoundNativeOwnerSession() {
        TestVideo host = host("on");
        assertTrue(host instanceof DanmakuDialog.Host);
        assertSame(host.manager, host.currentDanmakuPlayer());
        host.nativeOwner = false; assertNull(host.currentDanmakuPlayer()); host.nativeOwner = true;
        host.manager.released = true; assertNull(host.currentDanmakuPlayer()); host.manager.released = false;
        host.manager.trace = com.fongmi.android.tv.player.PlaybackTrace.NONE; assertNull(host.currentDanmakuPlayer());
        host.manager.trace = "p-contract-1";
        ReflectionHelpers.setField(host, "mDanmakuRetired", true); assertNull(host.currentDanmakuPlayer());
        ReflectionHelpers.setField(host, "mDanmakuRetired", false);
        ReflectionHelpers.setField(host, "redirect", true); assertNull(host.currentDanmakuPlayer());
        ReflectionHelpers.setField(host, "redirect", false);
        ReflectionHelpers.setField(host, "playbackExiting", true); assertNull(host.currentDanmakuPlayer());
        ReflectionHelpers.setField(host, "playbackExiting", false);
        ReflectionHelpers.setField(host.manager, "spec", null); assertNull(host.currentDanmakuPlayer());
        ReflectionHelpers.setField(host, "mService", null); assertNull(host.currentDanmakuPlayer());
        host.invalidateAutoDanmaku();
    }

    private static Result sources() {
        return Result.objectFrom("{\"url\":\"https://example.test/v.mp4\",\"danmaku\":["
                + "{\"name\":\"EP1-A\",\"url\":\"https://dm.test/a.xml\",\"source\":\"bilibili\",\"apiSourceName\":\"api1\"},"
                + "{\"name\":\"EP1-B\",\"url\":\"https://dm.test/b.xml\",\"source\":\"tencent\",\"apiSourceName\":\"api2\"}]}");
    }
    private static Danmaku richDanmaku(String name, String url, String source, String apiSourceName) {
        return Danmaku.arrayFrom("{\"name\":\"" + name + "\",\"url\":\"" + url + "\",\"source\":\"" + source + "\",\"apiSourceName\":\"" + apiSourceName + "\"}").get(0);
    }
    private static Danmaku selected(PlaySpec spec) { return spec.getDanmakus().stream().filter(Danmaku::isSelected).findFirst().orElse(null); }
    private static long selectedCount(PlaySpec spec) { return spec.getDanmakus().stream().filter(Danmaku::isSelected).count(); }
    private static Site site(String key, String flag) {
        return Site.objectFrom(JsonParser.parseString("{\"key\":\"" + key + "\",\"name\":\"Site\"" + flag + "}"), "");
    }
    private static Result playbackResult(String key) {
        Result result = Result.objectFrom("{\"url\":\"https://example.test/same.mp4\",\"parse\":0}"); result.setKey(key); return result;
    }
    private static void lookup(TestVideo host, Result result) {
        ReflectionHelpers.callInstanceMethod(VideoActivity.class, host, "searchAutoDanmaku", ReflectionHelpers.ClassParameter.from(Result.class, result),
                ReflectionHelpers.ClassParameter.from(PlayerManager.class, host.manager), ReflectionHelpers.ClassParameter.from(String.class, "previous"));
    }
    private CountDownLatch response(String path) {
        CountDownLatch idle = new CountDownLatch(1); client.dispatcher().setIdleCallback(idle::countDown);
        server.enqueue(new MockResponse().setBody("[{\"url\":\"" + server.url("/" + path) + "\"}]")); return idle;
    }
    private TestVideo host(String activeSite) {
        Intent intent = new Intent().putExtra("key", activeSite).putExtra("id", "vod-1");
        var controller = Robolectric.buildActivity(TestVideo.class, intent); TestVideo host = controller.get();
        host.setTheme(com.google.android.material.R.style.Theme_MaterialComponents_DayNight_NoActionBar); controller.create();
        host.manager = new RecordingManager(); managers.add(host.manager);
        ReflectionHelpers.setField(host.manager, "spec", PlaySpec.from("test-key", "https://example.test/same.mp4", Map.of(), null));
        PlaybackService service = new PlaybackService(); ReflectionHelpers.setField(service, "player", host.manager); ReflectionHelpers.setField(host, "mService", service);
        Flag flag = Flag.create("line"); Episode episode = Episode.create("Episode A", "https://example.test/same.mp4");
        episode.setSelected(true); flag.getEpisodes().add(episode); flag.setSelected(flag);
        FlagAdapter flags = new FlagAdapter(host); flags.addAll(Collections.singletonList(flag)); ReflectionHelpers.setField(host, "mFlagAdapter", flags);
        EpisodeAdapter episodes = new EpisodeAdapter(host, 0); episodes.addAll(Collections.singletonList(episode)); ReflectionHelpers.setField(host, "mEpisodeAdapter", episodes);
        History history = new History(); history.setVodName("Test video"); ReflectionHelpers.setField(host, "mHistory", history); return host;
    }
    private static void assertReadOnly(List<Danmaku> list) {
        try { list.add(Danmaku.from("https://dm.test/illegal.xml")); fail("source list must reject add"); } catch (UnsupportedOperationException expected) { }
        if (!list.isEmpty()) {
            try { list.remove(0); fail("source list must reject remove"); } catch (UnsupportedOperationException expected) { }
            try { list.set(0, Danmaku.empty()); fail("source list must reject replacement"); } catch (UnsupportedOperationException expected) { }
            try { list.clear(); fail("source list must reject clear"); } catch (UnsupportedOperationException expected) { }
        }
    }
    private static void drain() { ((ShadowLooper) org.robolectric.shadow.api.Shadow.extract(Looper.getMainLooper())).idle(); }
    public static class TestVideo extends VideoActivity {
        RecordingManager manager;
        boolean nativeOwner = true;
        @Override protected void initView(android.os.Bundle state) { }
        @Override protected void initEvent() { }
        @Override protected boolean customWall() { return false; }
        @Override protected String getPlaybackKey() { return manager == null ? null : manager.getKey(); }
        @Override protected boolean isOwner() { return nativeOwner && super.isOwner(); }
        @Override protected void onError(String msg) { }
    }
    public static class RecordingManager extends PlayerManager {
        final List<String> applied = new ArrayList<>(); RecordingManager() { super(null); }
        String trace = "p-contract-1"; boolean released;
        @Override public String getPlaybackTraceId() { return trace; }
        @Override public boolean isReleased() { return released; }
        @Override public void setDanmaku(Danmaku item) { if (item != null && !item.isEmpty()) applied.add(item.getUrl()); }
    }
    @Implements(VideoActivity.class) public static class VideoUiIsolation extends SurfaceIsolation { @Implementation protected void hideControl() { } }
    @Implements(Source.class) public static class SourceIsolation {
        @Implementation protected void stop() { }
        @Implementation protected String fetch(Result result, int playerType) { return result.getUrl().v(); }
    }
    @Implements(PlaybackActivity.class) public static class SurfaceIsolation extends ShadowActivity { @Implementation protected void attachSurface() { } }
    @Implements(DanmakuDialog.class) public static class DialogCapture {
        static PlayerManager player; static Runnable callback; static final List<String> callOrder = new ArrayList<>();
        @org.robolectric.annotation.RealObject DanmakuDialog real;
        static void reset() { player = null; callback = null; callOrder.clear(); }
        @Implementation protected DanmakuDialog player(PlayerManager value) { callOrder.add("player"); player = value; return real; }
        @Implementation protected DanmakuDialog onManualSelection(Runnable value) { callOrder.add("onManualSelection"); callback = value; return real; }
        @Implementation protected void show(FragmentActivity activity) { callOrder.add("show"); }
    }
}
