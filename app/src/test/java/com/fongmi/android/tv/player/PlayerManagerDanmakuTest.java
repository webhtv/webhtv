package com.fongmi.android.tv.player;

import android.os.Looper;
import android.os.HandlerThread;
import android.os.Handler;
import android.os.SystemClock;
import android.app.Activity;
import android.graphics.Typeface;

import androidx.media3.common.MediaMetadata;
import androidx.media3.ui.danmaku.DanmakuConfig;
import androidx.media3.ui.danmaku.DanmakuController;
import androidx.media3.ui.danmaku.DanmakuView;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.bean.Danmaku;
import com.fongmi.android.tv.bean.Result;
import com.fongmi.android.tv.player.engine.PlaySpec;
import com.fongmi.android.tv.player.engine.PlayerEngine;
import com.fongmi.android.tv.player.danmaku.DanmakuUrlPolicy;
import com.fongmi.android.tv.player.danmaku.LiveDanmakuMessage;
import com.fongmi.android.tv.player.danmaku.LiveDanmakuWebSocketSession;
import com.fongmi.android.tv.player.danmaku.SpiderDanmakuSession;
import com.fongmi.android.tv.setting.DanmakuSetting;
import com.github.catvod.Init;
import com.github.catvod.utils.Prefers;

import org.robolectric.util.ReflectionHelpers;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Robolectric;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;
import org.robolectric.shadows.ShadowLooper;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.lang.reflect.Proxy;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.LongConsumer;
import java.util.function.BiConsumer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = PlayerManagerDanmakuTest.TestApp.class,
        shadows = {PlayerManagerDanmakuTest.PlaybackIsolation.class, PlayerManagerDanmakuTest.ParseIsolation.class})
@LooperMode(LooperMode.Mode.PAUSED)
public class PlayerManagerDanmakuTest {

    private PlayerManager manager;
    private PlayerEngine originalEngine;
    private final List<DanmakuController> controllers = new ArrayList<>();
    private final List<DanmakuView> views = new ArrayList<>();
    private final List<ActivityController<Activity>> activities = new ArrayList<>();

    @Before
    public void setUp() {
        manager = new PlayerManager(null);
        originalEngine = ReflectionHelpers.getField(manager, "engine");
    }

    @After
    public void tearDown() {
        ReflectionHelpers.setField(manager, "engine", originalEngine);
        manager.release();
        for (DanmakuController controller : controllers) controller.release();
        for (DanmakuView view : views) view.release();
        for (ActivityController<Activity> activity : activities) activity.pause().stop().destroy();
    }

    @Test
    public void offsetListenersReceiveCurrentClampedValuesAndStopAfterRemoval() {
        List<Long> values = new ArrayList<>();
        LongConsumer listener = value -> {
            assertSame(Looper.getMainLooper(), Looper.myLooper());
            values.add(value);
        };

        manager.addDanmakuTimeOffsetListener(listener);
        assertEquals(Arrays.asList(0L), values);
        manager.setDanmakuTimeOffsetMs(345678L);
        manager.setDanmakuTimeOffsetMs(300000L);
        assertEquals(300000L, manager.getDanmakuTimeOffsetMs());
        assertEquals(Arrays.asList(0L, 300000L), values);

        manager.removeDanmakuTimeOffsetListener(listener);
        manager.setDanmakuTimeOffsetMs(-345678L);
        assertEquals(-300000L, manager.getDanmakuTimeOffsetMs());
        assertEquals(Arrays.asList(0L, 300000L), values);
    }

    @Test
    public void configRefreshAndGenericDanmakuClearPreserveTemporaryOffset() {
        DanmakuController controller = controllerWithView();
        manager.setDanmakuController(controller);
        manager.setDanmakuTimeOffsetMs(1240L);
        DanmakuConfig applied = ReflectionHelpers.getField(controller, "config");
        assertEquals(1240L, applied.timeOffsetMs);
        manager.setDanmakuConfig(DanmakuConfig.DEFAULT.buildUpon().setTimeOffsetMs(9999L).build());
        applied = ReflectionHelpers.getField(controller, "config");
        assertEquals(1240L, applied.timeOffsetMs);
        assertEquals(1240L, manager.getDanmakuConfig().timeOffsetMs);
        assertEquals(1240L, manager.getDanmakuTimeOffsetMs());

        manager.setDanmaku(Danmaku.empty());
        assertEquals(1240L, manager.getDanmakuTimeOffsetMs());
    }

    @Test
    public void ordinaryStartAndParseResetTemporaryOffset() {
        MediaMetadata metadata = new MediaMetadata.Builder().build();
        List<Long> observed = new ArrayList<>();
        DanmakuController controller = controllerWithView();
        manager.setDanmakuController(controller);
        manager.addDanmakuTimeOffsetListener(observed::add);
        manager.setDanmakuTimeOffsetMs(1200L);
        manager.start(PlaySpec.from("first", "https://example.test/first.mp4", Collections.emptyMap(), metadata), 1000L);
        assertEquals(0L, manager.getDanmakuTimeOffsetMs());
        assertEquals(0L, ((DanmakuConfig) ReflectionHelpers.getField(controller, "config")).timeOffsetMs);

        manager.setDanmakuTimeOffsetMs(-900L);
        manager.parse("second", result(), false, metadata);
        assertEquals(0L, manager.getDanmakuTimeOffsetMs());
        assertEquals(Arrays.asList(0L, 1200L, 0L, -900L, 0L), observed);
    }

    @Test
    public void onlyAcceptedPreparedAdvanceAndCommitResetOffset() {
        MediaMetadata metadata = new MediaMetadata.Builder().build();
        PlaySpec next = PlaySpec.from("next", "https://example.test/next.mp4", Collections.emptyMap(), metadata);
        List<Long> observed = new ArrayList<>();
        manager.addDanmakuTimeOffsetListener(observed::add);

        manager.setDanmakuTimeOffsetMs(400L);
        ReflectionHelpers.setField(manager, "engine", handoffEngine(PlayerEngine.VodAdvanceResult.REJECTED, false));
        assertEquals(PlayerEngine.VodAdvanceResult.REJECTED, manager.advancePreparedVod(next, "next", null));
        assertEquals(400L, manager.getDanmakuTimeOffsetMs());

        ReflectionHelpers.setField(manager, "engine", handoffEngine(PlayerEngine.VodAdvanceResult.PENDING_TRANSITION, false));
        assertEquals(PlayerEngine.VodAdvanceResult.PENDING_TRANSITION, manager.advancePreparedVod(next, "next", null));
        assertEquals(400L, manager.getDanmakuTimeOffsetMs());

        ReflectionHelpers.setField(manager, "engine", handoffEngine(PlayerEngine.VodAdvanceResult.STARTED, false));
        assertEquals(PlayerEngine.VodAdvanceResult.STARTED, manager.advancePreparedVod(next, "next", null));
        assertEquals(0L, manager.getDanmakuTimeOffsetMs());

        manager.setDanmakuTimeOffsetMs(-500L);
        ReflectionHelpers.setField(manager, "engine", handoffEngine(PlayerEngine.VodAdvanceResult.REJECTED, false));
        assertFalse(manager.commitPreparedVod(next, "next"));
        assertEquals(-500L, manager.getDanmakuTimeOffsetMs());

        ReflectionHelpers.setField(manager, "engine", handoffEngine(PlayerEngine.VodAdvanceResult.REJECTED, true));
        assertTrue(manager.commitPreparedVod(next, "next"));
        assertEquals(0L, manager.getDanmakuTimeOffsetMs());
        assertEquals(Arrays.asList(0L, 400L, 0L, -500L, 0L), observed);
    }

    @Test
    public void seekSourceClearControllerRebindAndPreloadCreationDoNotResetOffset() {
        MediaMetadata metadata = new MediaMetadata.Builder().build();
        manager.setDanmakuTimeOffsetMs(321L);
        manager.seekTo(100L);
        manager.setDanmaku(Danmaku.empty());
        DanmakuController first = new DanmakuController();
        DanmakuController second = new DanmakuController();
        controllers.add(first);
        controllers.add(second);
        manager.setDanmakuController(first);
        manager.setDanmakuController(second);
        ReflectionHelpers.setField(manager, "spec", PlaySpec.from("current", "https://example.test/current.mp4", Collections.emptyMap(), metadata));
        assertTrue(manager.createPreparedVodSpec(result(), metadata) != null);
        assertEquals(321L, manager.getDanmakuTimeOffsetMs());
    }

    @Test
    public void loadedItemAccessorIsEmptyWithoutControllerOrStaticCurrentSource() {
        assertTrue(manager.getDanmakuItems().isEmpty());
        ReflectionHelpers.setField(manager, "currentDanmakuUrl", "https://example.test/danmaku.xml");
        assertTrue(manager.getDanmakuItems().isEmpty());
        DanmakuController controller = new DanmakuController();
        controllers.add(controller);
        ReflectionHelpers.setField(manager, "danmakuController", controller);
        ReflectionHelpers.setField(manager, "currentDanmakuUrl", "wss://example.test/live");
        assertTrue(manager.getDanmakuItems().isEmpty());
    }

    @Test
    public void currentStaticControllerItemsAreExposedAsImmutableSnapshot() throws Exception {
        DanmakuController controller = new DanmakuController();
        controllers.add(controller);
        androidx.media3.ui.danmaku.Danmaku item = liveItem("browser item");
        controller.setItems(Collections.singletonList(item));
        Handler loader = ReflectionHelpers.getField(controller, "loaderHandler");
        CountDownLatch idle = new CountDownLatch(1);
        loader.post(idle::countDown);
        assertTrue("controller loader drains before manager snapshot", idle.await(5, TimeUnit.SECONDS));
        ShadowLooper.idleMainLooper();

        ReflectionHelpers.setField(manager, "danmakuController", controller);
        ReflectionHelpers.setField(manager, "currentDanmakuUrl", "https://example.test/danmaku.xml");
        List<androidx.media3.ui.danmaku.Danmaku> items = manager.getDanmakuItems();
        assertEquals(Collections.singletonList(item), items);
        try {
            items.add(liveItem("must not mutate snapshot"));
            fail("manager must preserve controller snapshot immutability");
        } catch (UnsupportedOperationException expected) {
        }

        ReflectionHelpers.setField(manager, "currentDanmakuUrl", "spider://site/room");
        assertTrue(manager.getDanmakuItems().isEmpty());
    }

    @Test
    public void preparedDanmakuUsesOwnedNormalizedSpecListAndNullIsSafe() {
        DanmakuSetting.putLoad(true);
        Result source = result();
        Danmaku original = Danmaku.from("https://example.test/original.xml");
        Danmaku second = Danmaku.from("https://example.test/second.xml");
        ReflectionHelpers.setField(source, "danmaku", Arrays.asList(null, Danmaku.empty(), original, second));
        PlaySpec prepared = PlaySpec.from(source, "site", new MediaMetadata.Builder().build());
        ReflectionHelpers.setField(manager, "spec", prepared);
        manager.setDanmakuController(controllerWithView());
        manager.applyPreparedVodDanmaku(source);
        assertFalse(original.isSelected());
        assertFalse(second.isSelected());
        assertTrue(prepared.getDanmakus().get(0).isSelected());
        assertEquals("https://example.test/original.xml", ReflectionHelpers.getField(manager, "currentDanmakuUrl"));
        manager.setDanmaku(null);
        assertEquals(null, ReflectionHelpers.getField(manager, "currentDanmakuUrl"));
        assertEquals(null, ReflectionHelpers.getField(manager, "currentDanmakuUrl"));
    }

    @Test
    public void autoSearchSelectsCandidateWhenSiteDanmakuIsNotLoaded() {
        PlaySpec spec = PlaySpec.from("site", "https://example.test/video.mp4", null, null);
        spec.setDanmaku(Danmaku.from("https://example.test/site.xml"));
        ReflectionHelpers.setField(manager, "spec", spec);
        manager.setDanmakuController(controllerWithView());
        Danmaku auto = Danmaku.from("https://example.test/auto.xml");

        manager.addDanmaku(auto);

        assertEquals(auto.getUrl(), ReflectionHelpers.getField(manager, "currentDanmakuUrl"));
        assertEquals(2, spec.getDanmakus().size());
        assertFalse(spec.getDanmakus().get(0).isSelected());
        assertTrue(spec.getDanmakus().get(1).isSelected());
        assertFalse(auto.isSelected());
    }

    @Test
    public void queuedWebSocketBatchIsRejectedAfterSwitchToSpiderSource() throws Exception {
        DanmakuController controller = controllerWithView();
        ReflectionHelpers.setField(manager, "danmakuController", controller);
        ReflectionHelpers.setField(manager, "currentDanmakuUrl", DanmakuUrlPolicy.spiderUrl("site", "room"));
        ReflectionHelpers.setField(manager, "liveDanmakuPlaybackActive", true);
        ReflectionHelpers.setField(manager, "liveDanmakuGeneration", 9L);
        ReflectionHelpers.setField(manager, "danmakuSourceOwnerToken", 20L);
        ReflectionHelpers.setField(manager, "liveDanmakuOwnerToken", 10L);
        ReflectionHelpers.setField(manager, "liveDanmakuOwnerGeneration", 9L);
        DanmakuSetting.putShow(true);

        LiveDanmakuMessage late = new LiveDanmakuMessage(LiveDanmakuMessage.Type.NORMAL, "late websocket", 0xffffffff,
                SystemClock.elapsedRealtime(), 9L);
        ReflectionHelpers.callInstanceMethod(manager, "onLiveDanmakuBatch",
                ReflectionHelpers.ClassParameter.from(long.class, 9L),
                ReflectionHelpers.ClassParameter.from(List.class, Collections.singletonList(late)));
        ShadowLooper.idleMainLooper();
        assertEquals(0L, controller.getLiveStats().offered);
    }

    @Test
    public void websocketRetryGenerationRefreshesOwnerAndRejectsStaleOrSwitchedCallbacks() {
        long ownerToken = 71L;
        long initialGeneration = 12L;
        LiveDanmakuWebSocketSession session = new LiveDanmakuWebSocketSession(new LiveDanmakuWebSocketSession.Listener() {
            @Override public void onStateChanged(LiveDanmakuWebSocketSession.State state, long generation, String url, int code, String detail) {}
            @Override public void onMessage(long generation, String text) {}
        });
        ReflectionHelpers.setField(session, "generation", initialGeneration);
        ReflectionHelpers.setField(manager, "liveDanmakuSession", session);
        ReflectionHelpers.setField(manager, "currentDanmakuUrl", "wss://example.test/live");
        ReflectionHelpers.setField(manager, "danmakuSourceOwnerToken", ownerToken);
        ReflectionHelpers.setField(manager, "liveDanmakuOwnerToken", ownerToken);
        ReflectionHelpers.setField(manager, "liveDanmakuOwnerGeneration", initialGeneration - 1L);

        ReflectionHelpers.callInstanceMethod(manager, "onLiveDanmakuStateChanged",
                ReflectionHelpers.ClassParameter.from(LiveDanmakuWebSocketSession.State.class, LiveDanmakuWebSocketSession.State.CONNECTING),
                ReflectionHelpers.ClassParameter.from(long.class, initialGeneration),
                ReflectionHelpers.ClassParameter.from(String.class, "wss://example.test/live"),
                ReflectionHelpers.ClassParameter.from(int.class, -1),
                ReflectionHelpers.ClassParameter.from(String.class, "retry"));
        assertEquals("a current retry attempt rebinds the owner generation", initialGeneration,
                (long) ReflectionHelpers.getField(manager, "liveDanmakuOwnerGeneration"));

        ReflectionHelpers.callInstanceMethod(manager, "onLiveDanmakuStateChanged",
                ReflectionHelpers.ClassParameter.from(LiveDanmakuWebSocketSession.State.class, LiveDanmakuWebSocketSession.State.OPEN),
                ReflectionHelpers.ClassParameter.from(long.class, initialGeneration - 1L),
                ReflectionHelpers.ClassParameter.from(String.class, "wss://example.test/live"),
                ReflectionHelpers.ClassParameter.from(int.class, 101),
                ReflectionHelpers.ClassParameter.from(String.class, "stale"));
        assertEquals("old-generation state cannot overwrite current owner", initialGeneration,
                (long) ReflectionHelpers.getField(manager, "liveDanmakuOwnerGeneration"));

        ReflectionHelpers.setField(manager, "danmakuSourceOwnerToken", ownerToken + 1L);
        ReflectionHelpers.setField(manager, "liveDanmakuOwnerToken", ownerToken);
        ReflectionHelpers.setField(manager, "liveDanmakuOwnerGeneration", initialGeneration);
        ReflectionHelpers.callInstanceMethod(manager, "onLiveDanmakuStateChanged",
                ReflectionHelpers.ClassParameter.from(LiveDanmakuWebSocketSession.State.class, LiveDanmakuWebSocketSession.State.OPEN),
                ReflectionHelpers.ClassParameter.from(long.class, initialGeneration),
                ReflectionHelpers.ClassParameter.from(String.class, "wss://example.test/live"),
                ReflectionHelpers.ClassParameter.from(int.class, 101),
                ReflectionHelpers.ClassParameter.from(String.class, "old source owner"));
        assertEquals("a callback after source ownership changed cannot regain ownership", -1L,
                (long) ReflectionHelpers.getField(manager, "liveDanmakuOwnerGeneration"));

        ReflectionHelpers.setField(manager, "liveDanmakuOwnerToken", 0L);
        ReflectionHelpers.setField(session, "generation", initialGeneration + 1L);
        ReflectionHelpers.callInstanceMethod(manager, "onLiveDanmakuStateChanged",
                ReflectionHelpers.ClassParameter.from(LiveDanmakuWebSocketSession.State.class, LiveDanmakuWebSocketSession.State.RELEASED),
                ReflectionHelpers.ClassParameter.from(long.class, initialGeneration + 1L),
                ReflectionHelpers.ClassParameter.from(String.class, "wss://example.test/live"),
                ReflectionHelpers.ClassParameter.from(int.class, 1000),
                ReflectionHelpers.ClassParameter.from(String.class, "release"));
        assertEquals("stop/release never retain a usable owner generation", -1L,
                (long) ReflectionHelpers.getField(manager, "liveDanmakuOwnerGeneration"));
        session.release();
    }

    @Test
    public void currentSpiderBatchReachesRendererOnlyWhilePlaybackActive() throws Exception {
        DanmakuController controller = controllerWithView();
        ReflectionHelpers.setField(manager, "danmakuController", controller);
        ReflectionHelpers.setField(manager, "currentDanmakuUrl", DanmakuUrlPolicy.spiderUrl("site", "room"));
        ReflectionHelpers.setField(manager, "danmakuForeground", true);
        ReflectionHelpers.setField(manager, "liveDanmakuPlaybackActive", true);
        ReflectionHelpers.setField(manager, "danmakuSourceOwnerToken", 30L);
        ReflectionHelpers.setField(manager, "spiderDanmakuOwnerToken", 30L);
        DanmakuSetting.putShow(true);
        assertTrue(ReflectionHelpers.callInstanceMethod(manager, "canAcceptSpiderBatch",
                ReflectionHelpers.ClassParameter.from(long.class, 30L)));
        DanmakuView view = ReflectionHelpers.getField(controller, "danmakuView");
        assertNotNull(view);
        List<androidx.media3.ui.danmaku.Danmaku> batch = Collections.singletonList(liveItem("current spider"));

        ReflectionHelpers.callInstanceMethod(manager, "onSpiderDanmakuBatch",
                ReflectionHelpers.ClassParameter.from(long.class, 30L),
                ReflectionHelpers.ClassParameter.from(List.class, batch));
        ShadowLooper.idleMainLooper();
        assertNotNull(ReflectionHelpers.getField(view, "backgroundThread"));
        awaitLiveOffered(controller, 1L);

        ReflectionHelpers.setField(manager, "liveDanmakuPlaybackActive", false);
        ReflectionHelpers.callInstanceMethod(manager, "onSpiderDanmakuBatch",
                ReflectionHelpers.ClassParameter.from(long.class, 30L),
                ReflectionHelpers.ClassParameter.from(List.class, batch));
        ShadowLooper.idleMainLooper();
        assertEquals(1L, controller.getLiveStats().offered);
    }

    @Test
    public void spiderCallbackFromOldOwnerCannotReachSwitchedWebSocketSource() throws Exception {
        DanmakuController controller = controllerWithView();
        ReflectionHelpers.setField(manager, "danmakuController", controller);
        ReflectionHelpers.setField(manager, "currentDanmakuUrl", "wss://example.test/live");
        ReflectionHelpers.setField(manager, "danmakuForeground", true);
        ReflectionHelpers.setField(manager, "liveDanmakuPlaybackActive", true);
        ReflectionHelpers.setField(manager, "danmakuSourceOwnerToken", 42L);
        ReflectionHelpers.setField(manager, "spiderDanmakuOwnerToken", 41L);
        DanmakuSetting.putShow(true);

        ReflectionHelpers.callInstanceMethod(manager, "onSpiderDanmakuBatch",
                ReflectionHelpers.ClassParameter.from(long.class, 41L),
                ReflectionHelpers.ClassParameter.from(List.class, Collections.singletonList(liveItem("stale spider"))));
        ShadowLooper.idleMainLooper();
        assertEquals(0L, controller.getLiveStats().offered);
    }

    @Test
    public void spiderRoutingStopsOnHideBackgroundClearAndRejectsStaleState() {
        DanmakuController controller = controllerWithView();
        manager.setDanmakuController(controller);
        DanmakuSetting.putShow(true);
        manager.setDanmakuForeground(true);
        String spiderUrl = DanmakuUrlPolicy.spiderUrl("site", "room");
        Danmaku spiderItem = Danmaku.from(spiderUrl);
        manager.setDanmaku(spiderItem);
        long activeOwner = ReflectionHelpers.getField(manager, "danmakuSourceOwnerToken");
        long spiderOwner = ReflectionHelpers.getField(manager, "spiderDanmakuOwnerToken");
        assertEquals(activeOwner, spiderOwner);
        assertTrue(activeOwner > 0L);

        ReflectionHelpers.callInstanceMethod(manager, "onSpiderDanmakuState",
                ReflectionHelpers.ClassParameter.from(long.class, activeOwner),
                ReflectionHelpers.ClassParameter.from(SpiderDanmakuSession.State.class, SpiderDanmakuSession.State.READY),
                ReflectionHelpers.ClassParameter.from(String.class, "connected"));
        assertEquals(SpiderDanmakuSession.State.READY, ReflectionHelpers.getField(manager, "spiderDanmakuState"));
        assertEquals("connected", ReflectionHelpers.getField(manager, "spiderDanmakuStatusMessage"));

        ReflectionHelpers.callInstanceMethod(manager, "onSpiderDanmakuState",
                ReflectionHelpers.ClassParameter.from(long.class, activeOwner - 1L),
                ReflectionHelpers.ClassParameter.from(SpiderDanmakuSession.State.class, SpiderDanmakuSession.State.ERROR),
                ReflectionHelpers.ClassParameter.from(String.class, "stale error"));
        assertEquals(SpiderDanmakuSession.State.READY, ReflectionHelpers.getField(manager, "spiderDanmakuState"));

        manager.setDanmakuEnabled(false);
        long afterHideOwner = ReflectionHelpers.getField(manager, "danmakuSourceOwnerToken");
        assertTrue(afterHideOwner > activeOwner);
        assertEquals(SpiderDanmakuSession.State.STOPPED, ReflectionHelpers.getField(manager, "spiderDanmakuState"));

        manager.setDanmakuEnabled(true);
        long afterShowOwner = ReflectionHelpers.getField(manager, "danmakuSourceOwnerToken");
        assertTrue(afterShowOwner > afterHideOwner);
        assertEquals(afterShowOwner, (long) ReflectionHelpers.getField(manager, "spiderDanmakuOwnerToken"));

        manager.setDanmakuForeground(false);
        assertEquals(SpiderDanmakuSession.State.STOPPED, ReflectionHelpers.getField(manager, "spiderDanmakuState"));
        manager.setDanmaku(Danmaku.empty());
        assertEquals(SpiderDanmakuSession.State.STOPPED, ReflectionHelpers.getField(manager, "spiderDanmakuState"));
    }

    @Test
    public void loadedFontTypefaceUpdatesOnlyCurrentConfigOnMainThread() throws Exception {
        DanmakuController controller = new DanmakuController();
        controllers.add(controller);
        manager.setDanmakuController(controller);
        manager.setDanmakuTimeOffsetMs(1240L);
        Prefers.put("danmaku_font", "font-a");
        DanmakuConfig configured = DanmakuConfig.DEFAULT.buildUpon()
                .setTypeface(Typeface.SANS_SERIF).setTextScale(1.7f).build();
        manager.setDanmakuConfig(configured);
        BiConsumer<String, Typeface> listener = ReflectionHelpers.getField(manager, "danmakuFontTypefaceListener");
        Typeface loaded = Typeface.create("serif", Typeface.BOLD);
        Typeface stale = Typeface.create("monospace", Typeface.NORMAL);

        AtomicReference<Throwable> error = new AtomicReference<>();
        Thread wrongKey = new Thread(() -> {
            try { listener.accept("old-key", stale); } catch (Throwable failure) { error.set(failure); }
        });
        wrongKey.start();
        wrongKey.join(5000L);
        assertTrue(!wrongKey.isAlive());
        ShadowLooper.idleMainLooper();
        assertSame(Typeface.SANS_SERIF, controller.getConfig().typeface);

        Thread currentKey = new Thread(() -> {
            try { listener.accept("font-a", loaded); } catch (Throwable failure) { error.set(failure); }
        });
        currentKey.start();
        currentKey.join(5000L);
        assertTrue(!currentKey.isAlive());
        assertSame("font result must be marshalled to main", Typeface.SANS_SERIF, controller.getConfig().typeface);
        ShadowLooper.idleMainLooper();

        if (error.get() != null) throw new AssertionError(error.get());
        assertSame(loaded, controller.getConfig().typeface);
        assertEquals(1240L, controller.getConfig().timeOffsetMs);
        assertEquals(1.7f, controller.getConfig().textScale, 0f);
    }

    private static Result result() {
        return Result.objectFrom("{\"url\":\"https://example.test/next.mp4\"}");
    }

    private static PlayerEngine handoffEngine(PlayerEngine.VodAdvanceResult advance, boolean commit) {
        return (PlayerEngine) Proxy.newProxyInstance(PlayerEngine.class.getClassLoader(),
                new Class<?>[]{PlayerEngine.class}, (proxy, method, args) -> {
                    if (method.getName().equals("advancePreparedVod")) return advance;
                    if (method.getName().equals("commitVodPlaylistItem")) return commit;
                    Class<?> type = method.getReturnType();
                    if (type == boolean.class) return false;
                    if (type == int.class) return 0;
                    if (type == long.class) return 0L;
                    if (type == float.class) return 0f;
                    return null;
                });
    }

    private DanmakuController controllerWithView() {
        DanmakuController controller = new DanmakuController();
        DanmakuView view = new DanmakuView(RuntimeEnvironment.getApplication());
        ActivityController<Activity> activity = Robolectric.buildActivity(Activity.class);
        activity.create();
        activity.get().setContentView(view);
        activity.start().resume().visible();
        controller.setView(view);
        controllers.add(controller);
        views.add(view);
        activities.add(activity);
        return controller;
    }

    private static androidx.media3.ui.danmaku.Danmaku liveItem(String text) {
        return new androidx.media3.ui.danmaku.Danmaku(text, 0L,
                androidx.media3.ui.danmaku.Danmaku.TYPE_SCROLL, 0xffffffff, 0f);
    }

    private static void awaitLiveOffered(DanmakuController controller, long expected) throws Exception {
        long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(5);
        while (controller.getLiveStats().offered < expected && System.nanoTime() < deadline) {
            DanmakuView view = ReflectionHelpers.getField(controller, "danmakuView");
            HandlerThread thread = ReflectionHelpers.getField(view, "backgroundThread");
            if (thread != null) {
                CountDownLatch idle = new CountDownLatch(1);
                new Handler(thread.getLooper()).post(idle::countDown);
                assertTrue("danmaku renderer background queue drains", idle.await(5, TimeUnit.SECONDS));
            }
            ShadowLooper.idleMainLooper();
            Thread.sleep(10L);
        }
        assertEquals(expected, controller.getLiveStats().offered);
    }

    public static class TestApp extends App {
        @Override
        public void onCreate() {
            Init.set(this);
        }
    }

    @Implements(PlayerManager.class)
    public static class PlaybackIsolation {
        @Implementation protected void setMediaItem(long timeout) { }
        @Implementation protected void prepareMpvOutputForNewItem() { }
        @Implementation protected void prepareIjkRuntimeForUserPlayback() { }
    }

    @Implements(com.fongmi.android.tv.player.ParseJob.class)
    public static class ParseIsolation {
        @Implementation protected void execute(Result result) { }
    }
}
