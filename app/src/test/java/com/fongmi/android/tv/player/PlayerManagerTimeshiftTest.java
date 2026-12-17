package com.fongmi.android.tv.player;

import static org.junit.Assert.*;

import android.os.Looper;
import androidx.media3.common.C;
import androidx.media3.common.Player;
import androidx.media3.ui.danmaku.DanmakuConfig;
import androidx.media3.ui.danmaku.DanmakuController;
import com.fongmi.android.tv.App;
import com.fongmi.android.tv.bean.Danmaku;
import com.fongmi.android.tv.bean.Result;
import com.fongmi.android.tv.bean.Sub;
import com.fongmi.android.tv.player.engine.PlaySpec;
import com.fongmi.android.tv.player.engine.PlayerEngine;
import com.fongmi.android.tv.setting.DanmakuSetting;
import com.github.catvod.Init;
import com.github.catvod.utils.Auth;
import com.google.common.util.concurrent.ListenableFuture;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import okhttp3.HttpUrl;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowLooper;
import org.robolectric.util.ReflectionHelpers;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = PlayerManagerTimeshiftTest.TestApp.class)
public class PlayerManagerTimeshiftTest {

    public static class TestApp extends App {
        @Override public void onCreate() { Init.set(this); }
    }

    @Test
    public void canSeekProgressLiveOriginAndLifecycleInvalidationMatchSpec() throws Exception {
        AtomicLong now = new AtomicLong(100_000);
        List<PlaySpec> startedSpecs = new ArrayList<>();
        List<Boolean> startedPlayFlags = new ArrayList<>();
        AtomicInteger changedCallbacks = new AtomicInteger();
        TimeshiftPlaybackTest.TestPlayer raw = new TimeshiftPlaybackTest.TestPlayer();
        raw.live = true;
        raw.play = false;
        raw.refresh();

        PlayerManager.Callback cb = new PlayerManager.Callback() {
            @Override public void onPrepare() { }
            @Override public void onTracksChanged() { }
            @Override public void onTitlesChanged() { }
            @Override public void onError(String msg) { }
            @Override public void onReload(String msg) { }
            @Override public void onTimeshiftChanged() { changedCallbacks.incrementAndGet(); }
            @Override public void onPlayerRebuild(Player newPlayer, boolean resetVideoSurface) { }
        };
        PlayerManager manager = new PlayerManager(cb);
        Object origEngine = ReflectionHelpers.getField(manager, "engine");
        Object origPlayer = ReflectionHelpers.getField(manager, "player");
        try (TimeshiftPlaybackTest.ControlledCalls calls = new TimeshiftPlaybackTest.ControlledCalls()) {
            PlayerEngine fakeEngine = (PlayerEngine) Proxy.newProxyInstance(
                    PlayerEngine.class.getClassLoader(),
                    new Class<?>[]{PlayerEngine.class},
                    (p, m, a) -> {
                        switch (m.getName()) {
                            case "start":
                                startedSpecs.add((PlaySpec) a[0]);
                                startedPlayFlags.add((Boolean) a[a.length - 1]);
                                raw.position = 0;
                                raw.windowStart = C.TIME_UNSET;
                                raw.refresh();
                                return null;
                            case "isLive": return raw.live;
                            case "isVod": return !raw.live;
                            case "getPlayer": return raw;
                            case "getDecode": return PlayerEngine.HARD;
                            default:
                                if (m.getReturnType() == boolean.class) return false;
                                if (m.getReturnType() == int.class) return 0;
                                if (m.getReturnType() == long.class) return 0L;
                                return null;
                        }
                    });
            ReflectionHelpers.setField(manager, "engine", fakeEngine);
            ReflectionHelpers.setField(manager, "player", raw);
            TimeshiftPlayback injected = new TimeshiftPlayback(new TimeshiftPlayback.Host() {
                @Override public Player getPlayer() { return manager.getPlayer(); }
                @Override public Object getPlaybackOwner() { return manager.getTimeshiftOwner(); }
                @Override public void applyTimeshift(Result result) { manager.applyTimeshift(result, false); }
                @Override public void applyTimeshift(Result result, boolean wasReplaying) { manager.applyTimeshift(result, wasReplaying); }
                @Override public void onTimeshiftChanged() { manager.onTimeshiftChanged(); }
                @Override public void onTimeshiftError() { manager.onTimeshiftError(); }
            }, calls, now::get, App::post);
            ReflectionHelpers.setField(manager, "timeshift", injected);

            // Ordinary live without timeshift cannot seek
            Result plainLive = Result.fromJson("{\"url\":\"https://media.test/plain.m3u8\"}");
            manager.start(PlaySpec.from(plainLive, "live-plain", null), 5_000, false);
            assertTrue(manager.isLive());
            assertFalse(manager.canSeek());
            assertFalse(manager.getTimeshift().isActive());

            // Live with valid timeshift activates canSeek, sliding duration/position, and preserves subtitle/auth
            Result tsResult = Result.fromJson("{\"url\":\"https://media.test/live.m3u8\",\"header\":{\"Authorization\":\"Basic c291cmNlOnBhc3M=\"},\"timeshift\":{\"url\":\"https://provider.test/resolve?time={time}\",\"start\":10000,\"window\":60000}}");
            tsResult.setAuth(Auth.Context.forPlayback(HttpUrl.parse("https://media.test/live.m3u8"), "Basic c291cmNlOnBhc3M=", null));
            tsResult.setSubs(new ArrayList<>(List.of(Sub.from("/tmp/live.srt"))));
            PlaySpec tsSpec = PlaySpec.from(tsResult, "live-ts", null);
            manager.start(tsSpec, 5_000, false);
            assertTrue(manager.getTimeshift().isActive());
            assertTrue(manager.canSeek());
            assertTrue(manager.isLive());
            assertFalse(manager.isVod());
            assertEquals(60_000L, manager.getDuration());
            assertEquals(60_000L, manager.getPosition());
            assertTrue(changedCallbacks.get() > 0);

            // Seek resolves new media, keeps paused intent, keeps live-origin and disables live-edge recovery
            manager.seekTo(25_000L);
            TimeshiftPlaybackTest.PendingRequest req = calls.awaitRequest(0);
            assertEquals("65000", req.originalRequest.url().queryParameter("time"));
            assertEquals(C.TIME_UNSET, raw.seeked);
            req.respond(200, "{\"url\":\"https://replay-cdn.test/seg.m3u8\",\"format\":\"hls\"}");
            long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(5);
            while (!manager.getTimeshift().isReplaying() && System.nanoTime() < deadline) {
                ShadowLooper.shadowMainLooper().idle();
                Thread.yield();
            }
            ShadowLooper.shadowMainLooper().idle();
            assertTrue(manager.getTimeshift().isReplaying());
            assertTrue(manager.isLive());
            assertFalse(manager.isVod());
            assertEquals(25_000L, manager.getPosition());
            assertFalse(startedPlayFlags.get(startedPlayFlags.size() - 1));
            PlaySpec replayedSpec = startedSpecs.get(startedSpecs.size() - 1);
            assertEquals("https://replay-cdn.test/seg.m3u8", replayedSpec.getUrl());
            assertSame(Auth.Context.NONE, replayedSpec.getAuth());
            assertEquals(1, replayedSpec.getSubs().size());
            assertNotNull(replayedSpec.getTimeshift());

            // Automatic live-edge recovery is suppressed while replaying
            Method edgeReliable = PlayerManager.class.getDeclaredMethod("isReliableDynamicLiveEdge", boolean.class, boolean.class, long.class);
            edgeReliable.setAccessible(true);
            assertFalse((Boolean) edgeReliable.invoke(manager, true, true, 5_000L));
            assertFalse(manager.isLiveLagRecoveryLiveInput(true, true));
            // Verify ExoRtspLiveLagPolicy itself produces HOLD/NOT_LIVE rather than REBUILD_SESSION during replay
            com.fongmi.android.tv.player.exo.ExoRtspLiveLagPolicy.Decision lagDecision =
                    com.fongmi.android.tv.player.exo.ExoRtspLiveLagPolicy.resolve(
                            new com.fongmi.android.tv.player.exo.ExoRtspLiveLagPolicy.Request(
                                    true, true, true,
                                    manager.isLiveLagRecoveryLiveInput(true, true),
                                    true, true, false, false, false, true,
                                    150_000L, 1_000L, 100_000L, 1_000L,
                                    3, 1_000L, 0, 0, 0,
                                    com.fongmi.android.tv.player.exo.ExoRtspLiveLagPolicy.Action.HOLD, -1L, 20_000L));
            assertEquals(com.fongmi.android.tv.player.exo.ExoRtspLiveLagPolicy.Action.HOLD, lagDecision.action());
            assertEquals(com.fongmi.android.tv.player.exo.ExoRtspLiveLagPolicy.Reason.NOT_LIVE, lagDecision.reason());

            // Pending seek is invalidated by stop, clear, and release
            ListenableFuture<?> pendingBeforeStop = manager.getTimeshift().seekTo(10_000L);
            TimeshiftPlaybackTest.PendingRequest stopReq = calls.awaitRequest(1);
            manager.stop();
            assertTrue(pendingBeforeStop.isCancelled());
            assertTrue(stopReq.isCancelled());
            assertFalse(manager.getTimeshift().isActive());

            manager.start(tsSpec, 5_000, true);
            ListenableFuture<?> pendingBeforeClear = manager.getTimeshift().seekTo(15_000L);
            TimeshiftPlaybackTest.PendingRequest clearReq = calls.awaitRequest(2);
            manager.clear();
            assertTrue(pendingBeforeClear.isCancelled());
            assertTrue(clearReq.isCancelled());
            assertFalse(manager.getTimeshift().isActive());
        } finally {
            ReflectionHelpers.setField(manager, "engine", origEngine);
            ReflectionHelpers.setField(manager, "player", origPlayer);
            manager.release();
        }
    }

    @Test
    public void realtimeWsAndSpiderDanmakuSuppressDuringReplayAndResumeWithoutLosingSelection() throws Exception {
        AtomicLong now = new AtomicLong(100_000);
        TimeshiftPlaybackTest.TestPlayer raw = new TimeshiftPlaybackTest.TestPlayer();
        raw.live = true;
        raw.play = true;
        raw.refresh();
        PlayerManager.Callback cb = new PlayerManager.Callback() {
            @Override public void onPrepare() { }
            @Override public void onTracksChanged() { }
            @Override public void onTitlesChanged() { }
            @Override public void onError(String msg) { }
            @Override public void onReload(String msg) { }
            @Override public void onPlayerRebuild(Player newPlayer, boolean resetVideoSurface) { }
        };
        PlayerManager manager = new PlayerManager(cb);
        Object origEngine = ReflectionHelpers.getField(manager, "engine");
        Object origPlayer = ReflectionHelpers.getField(manager, "player");
        try (TimeshiftPlaybackTest.ControlledCalls calls = new TimeshiftPlaybackTest.ControlledCalls()) {
            PlayerEngine fakeEngine = (PlayerEngine) Proxy.newProxyInstance(
                    PlayerEngine.class.getClassLoader(),
                    new Class<?>[]{PlayerEngine.class},
                    (p, m, a) -> {
                        if ("isLive".equals(m.getName())) return true;
                        if ("getPlayer".equals(m.getName())) return raw;
                        if ("getDecode".equals(m.getName())) return PlayerEngine.HARD;
                        if (m.getReturnType() == boolean.class) return false;
                        if (m.getReturnType() == int.class) return 0;
                        if (m.getReturnType() == long.class) return 0L;
                        return null;
                    });
            ReflectionHelpers.setField(manager, "engine", fakeEngine);
            ReflectionHelpers.setField(manager, "player", raw);
            TimeshiftPlayback injected = new TimeshiftPlayback(new TimeshiftPlayback.Host() {
                @Override public Player getPlayer() { return manager.getPlayer(); }
                @Override public Object getPlaybackOwner() { return manager.getTimeshiftOwner(); }
                @Override public void applyTimeshift(Result result) { manager.applyTimeshift(result, false); }
                @Override public void applyTimeshift(Result result, boolean wasReplaying) { manager.applyTimeshift(result, wasReplaying); }
                @Override public void onTimeshiftChanged() { manager.onTimeshiftChanged(); }
                @Override public void onTimeshiftError() { manager.onTimeshiftError(); }
            }, calls, now::get, App::post);
            ReflectionHelpers.setField(manager, "timeshift", injected);
            DanmakuSetting.putShow(true);
            DanmakuSetting.putLoad(true);
            ReflectionHelpers.setField(manager, "danmakuForeground", true);
            DanmakuController controller = new DanmakuController();
            ReflectionHelpers.setField(manager, "danmakuController", controller);

            Method canStartLive = PlayerManager.class.getDeclaredMethod("canStartLiveDanmaku", String.class);
            Method canStartSpider = PlayerManager.class.getDeclaredMethod("canStartSpiderDanmaku", String.class);
            canStartLive.setAccessible(true);
            canStartSpider.setAccessible(true);

            String wsUrl = "wss://danmaku.test/live?room_id=42";
            String spiderUrl = "spider://siteA/room42";
            Result res = Result.fromJson("{\"url\":\"https://media.test/live.m3u8\",\"timeshift\":{\"url\":\"https://provider.test/resolve?time={time}\",\"start\":10000,\"window\":60000}}");
            PlaySpec spec = PlaySpec.from(res, "live-danmaku", null);
            Danmaku ws = Danmaku.from(wsUrl);
            Danmaku spider = Danmaku.from(spiderUrl);
            spec.addDanmaku(ws);
            spec.addDanmaku(spider);
            spec.setDanmaku(ws);
            manager.start(spec, 5_000, true);
            ReflectionHelpers.setField(manager, "currentDanmakuUrl", wsUrl);
            assertTrue((Boolean) canStartLive.invoke(manager, wsUrl));

            // Enter replay: realtime WS and Spider danmaku are suppressed, selection preserved
            manager.seekTo(20_000L);
            calls.awaitRequest(0).respond(200, TimeshiftPlaybackTest.direct("replay-dm"));
            long d1 = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(5);
            while (!manager.getTimeshift().isReplaying() && System.nanoTime() < d1) {
                ShadowLooper.shadowMainLooper().idle();
                Thread.yield();
            }
            ShadowLooper.shadowMainLooper().idle();
            assertTrue(manager.getTimeshift().isReplaying());
            assertFalse((Boolean) canStartLive.invoke(manager, wsUrl));
            ReflectionHelpers.setField(manager, "currentDanmakuUrl", spiderUrl);
            assertFalse((Boolean) canStartSpider.invoke(manager, spiderUrl));
            assertTrue(manager.haveDanmaku());
            assertEquals(wsUrl, manager.getDanmakus().stream().filter(Danmaku::isSelected).findFirst().get().getUrl());

            // Return to live (time=0): realtime danmaku eligibility resumes with stored selection intact
            ReflectionHelpers.setField(manager, "currentDanmakuUrl", wsUrl);
            manager.seekTo(C.TIME_UNSET);
            TimeshiftPlaybackTest.PendingRequest backReq = calls.awaitRequest(1);
            assertEquals("0", backReq.originalRequest.url().queryParameter("time"));
            backReq.respond(200, TimeshiftPlaybackTest.direct("live-again"));
            long d2 = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(5);
            while (manager.getTimeshift().isReplaying() && System.nanoTime() < d2) {
                ShadowLooper.shadowMainLooper().idle();
                Thread.yield();
            }
            ShadowLooper.shadowMainLooper().idle();
            assertFalse(manager.getTimeshift().isReplaying());
            assertTrue((Boolean) canStartLive.invoke(manager, wsUrl));
            ReflectionHelpers.setField(manager, "currentDanmakuUrl", spiderUrl);
            assertTrue((Boolean) canStartSpider.invoke(manager, spiderUrl));
            assertEquals(wsUrl, manager.getDanmakus().stream().filter(Danmaku::isSelected).findFirst().get().getUrl());

            // Seeking to live edge while already live does not unnecessarily reconnect realtime danmaku
            long ownerBeforeSameLive = ReflectionHelpers.getField(manager, "danmakuSourceOwnerToken");
            ReflectionHelpers.setField(manager, "currentDanmakuUrl", wsUrl);
            ListenableFuture<?> stayLive = manager.getTimeshift().seekTo(C.TIME_UNSET);
            calls.awaitRequest(2).respond(200, TimeshiftPlaybackTest.direct("live-stay"));
            long d3 = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(5);
            while (!stayLive.isDone() && System.nanoTime() < d3) {
                ShadowLooper.shadowMainLooper().idle();
                Thread.yield();
            }
            ShadowLooper.shadowMainLooper().idle();
            long ownerAfterSameLive = ReflectionHelpers.getField(manager, "danmakuSourceOwnerToken");
            assertEquals(ownerBeforeSameLive, ownerAfterSameLive);

            // User manually disabling danmaku (Danmaku.empty()) stays disabled across timeshift seek
            manager.setDanmaku(Danmaku.empty());
            assertFalse(manager.haveDanmaku());
            assertNull(ReflectionHelpers.getField(manager, "currentDanmakuUrl"));
            ListenableFuture<?> offSeek = manager.getTimeshift().seekTo(15_000L);
            calls.awaitRequest(3).respond(200, TimeshiftPlaybackTest.direct("replay-off"));
            long d4 = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(5);
            while (!offSeek.isDone() && System.nanoTime() < d4) {
                ShadowLooper.shadowMainLooper().idle();
                Thread.yield();
            }
            ShadowLooper.shadowMainLooper().idle();
            assertTrue(manager.getTimeshift().isReplaying());
            assertFalse(manager.haveDanmaku());
            assertNull(ReflectionHelpers.getField(manager, "currentDanmakuUrl"));

            // Static danmaku items stay intact during timeshift replay (not wiped by clearItems)
            controller.setOkHttpClient(calls.client);
            String staticUrl = "https://danmaku.test/static.xml";
            Danmaku staticDm = Danmaku.from(staticUrl);
            manager.addDanmaku(staticDm);
            manager.setDanmaku(staticDm);
            controller.setItems(List.of(new androidx.media3.ui.danmaku.Danmaku("hello-static", 1_000L, androidx.media3.ui.danmaku.Danmaku.TYPE_SCROLL, 0xFFFFFFFF, 0f, androidx.media3.ui.danmaku.Danmaku.POOL_NORMAL, "", 0L)));
            java.lang.reflect.Field loaderField = DanmakuController.class.getDeclaredField("loaderHandler");
            loaderField.setAccessible(true);
            android.os.Handler loaderHandler = (android.os.Handler) loaderField.get(controller);
            if (loaderHandler != null) {
                java.util.concurrent.CountDownLatch loaded = new java.util.concurrent.CountDownLatch(1);
                loaderHandler.post(loaded::countDown);
                assertTrue(loaded.await(5, java.util.concurrent.TimeUnit.SECONDS));
            }
            ShadowLooper.shadowMainLooper().idle();
            assertEquals(1, manager.getDanmakuItems().size());
            ListenableFuture<?> staticReplay = manager.getTimeshift().seekTo(30_000L);
            calls.awaitRequest(4).respond(200, TimeshiftPlaybackTest.direct("replay-static"));
            long d5 = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(5);
            while (!staticReplay.isDone() && System.nanoTime() < d5) {
                ShadowLooper.shadowMainLooper().idle();
                Thread.yield();
            }
            ShadowLooper.shadowMainLooper().idle();
            assertTrue(manager.getTimeshift().isReplaying());
            assertEquals(staticUrl, ReflectionHelpers.getField(manager, "currentDanmakuUrl"));
            assertEquals(1, manager.getDanmakuItems().size());
            controller.release();
        } finally {
            ReflectionHelpers.setField(manager, "engine", origEngine);
            ReflectionHelpers.setField(manager, "player", origPlayer);
            manager.release();
        }
    }

    @Test
    public void toggleDecodeSwitchPlayerAndRestoreReparseCancelPendingWithoutTriggeringTimeshiftSeek() throws Exception {
        AtomicLong now = new AtomicLong(100_000);
        TimeshiftPlaybackTest.TestPlayer raw = new TimeshiftPlaybackTest.TestPlayer();
        raw.live = true;
        raw.play = true;
        raw.position = 12_000;
        raw.refresh();
        TimeshiftPlaybackTest.TestPlayer rebuilt = new TimeshiftPlaybackTest.TestPlayer();
        rebuilt.live = true;
        rebuilt.play = true;
        rebuilt.position = 0;
        rebuilt.refresh();
        AtomicInteger decodeState = new AtomicInteger(PlayerEngine.HARD);
        PlayerManager.Callback cb = new PlayerManager.Callback() {
            @Override public void onPrepare() { }
            @Override public void onTracksChanged() { }
            @Override public void onTitlesChanged() { }
            @Override public void onError(String msg) { }
            @Override public void onReload(String msg) { }
            @Override public void onPlayerRebuild(Player newPlayer, boolean resetVideoSurface) { }
        };
        PlayerManager manager = new PlayerManager(cb);
        Object origEngine = ReflectionHelpers.getField(manager, "engine");
        Object origPlayer = ReflectionHelpers.getField(manager, "player");
        try (TimeshiftPlaybackTest.ControlledCalls calls = new TimeshiftPlaybackTest.ControlledCalls()) {
            PlayerEngine fakeEngine = (PlayerEngine) Proxy.newProxyInstance(
                    PlayerEngine.class.getClassLoader(),
                    new Class<?>[]{PlayerEngine.class},
                    (p, m, a) -> {
                        switch (m.getName()) {
                            case "isLive": return true;
                            case "isHard": return decodeState.get() == PlayerEngine.HARD;
                            case "getDecode": return decodeState.get();
                            case "setDecode": decodeState.set((Integer) a[0]); return null;
                            case "getPlayer": return raw;
                            case "rebuild": return rebuilt;
                            default:
                                if (m.getReturnType() == boolean.class) return false;
                                if (m.getReturnType() == int.class) return 0;
                                if (m.getReturnType() == long.class) return 0L;
                                return null;
                        }
                    });
            ReflectionHelpers.setField(manager, "engine", fakeEngine);
            ReflectionHelpers.setField(manager, "player", raw);
            TimeshiftPlayback injected = new TimeshiftPlayback(new TimeshiftPlayback.Host() {
                @Override public Player getPlayer() { return manager.getPlayer(); }
                @Override public Object getPlaybackOwner() { return manager.getTimeshiftOwner(); }
                @Override public void applyTimeshift(Result result) { manager.applyTimeshift(result, false); }
                @Override public void applyTimeshift(Result result, boolean wasReplaying) { manager.applyTimeshift(result, wasReplaying); }
                @Override public void onTimeshiftChanged() { manager.onTimeshiftChanged(); }
                @Override public void onTimeshiftError() { manager.onTimeshiftError(); }
            }, calls, now::get, App::post);
            ReflectionHelpers.setField(manager, "timeshift", injected);

            Result tsResult = Result.fromJson("{\"url\":\"https://media.test/live.m3u8\",\"timeshift\":{\"url\":\"https://provider.test/resolve?time={time}\",\"start\":10000,\"window\":60000}}");
            PlaySpec tsSpec = PlaySpec.from(tsResult, "live-switch", null);
            manager.start(tsSpec, 5_000, true);
            assertTrue(manager.getTimeshift().isActive());
            assertEquals(60_000L, manager.getPosition());

            // toggleDecode cancels pending seek, resets live anchor, does NOT issue any new resolver call or jump back
            ListenableFuture<?> pendingBeforeDecode = manager.getTimeshift().seekTo(20_000L);
            TimeshiftPlaybackTest.PendingRequest req0 = calls.awaitRequest(0);
            manager.toggleDecode();
            assertTrue(pendingBeforeDecode.isCancelled());
            assertTrue(req0.isCancelled());
            assertEquals(1, calls.requests.size());
            assertFalse(manager.getTimeshift().isReplaying());
            assertEquals(60_000L, manager.getPosition());

            // restoreAfterSwitchReparse with positive saved position must NOT seek into timeshift resolver
            ReflectionHelpers.setField(manager, "pendingSwitchRestore", true);
            ReflectionHelpers.setField(manager, "pendingSwitchPositionMs", 45_000L);
            Method restore = PlayerManager.class.getDeclaredMethod("restoreAfterSwitchReparse");
            restore.setAccessible(true);
            restore.invoke(manager);
            assertEquals(1, calls.requests.size());
            assertFalse(manager.getTimeshift().isReplaying());

            // switchPlayer(int, boolean) cancels pending seek and does NOT call seekTo(position) on active timeshift
            ListenableFuture<?> pendingBeforeSwitch = manager.getTimeshift().seekTo(15_000L);
            TimeshiftPlaybackTest.PendingRequest req1 = calls.awaitRequest(1);
            ReflectionHelpers.setField(manager, "playerType", com.fongmi.android.tv.setting.PlayerSetting.IJK);
            Method switchPlayer = PlayerManager.class.getDeclaredMethod("switchPlayer", int.class, boolean.class);
            switchPlayer.setAccessible(true);
            switchPlayer.invoke(manager, com.fongmi.android.tv.setting.PlayerSetting.EXO, false);
            assertTrue(pendingBeforeSwitch.isCancelled());
            assertTrue(req1.isCancelled());
            assertEquals(2, calls.requests.size());
            assertTrue(manager.getTimeshift().isActive());
            assertFalse(manager.getTimeshift().isReplaying());
            // Release newly built Exo engine before restoring original
            PlayerEngine builtExo = ReflectionHelpers.getField(manager, "engine");
            if (builtExo != null && builtExo != origEngine && builtExo != fakeEngine) builtExo.release();
        } finally {
            ReflectionHelpers.setField(manager, "engine", origEngine);
            ReflectionHelpers.setField(manager, "player", origPlayer);
            manager.release();
        }
    }
}
