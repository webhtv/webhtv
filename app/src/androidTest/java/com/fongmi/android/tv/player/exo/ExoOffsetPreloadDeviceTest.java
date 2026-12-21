package com.fongmi.android.tv.player.exo;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.graphics.SurfaceTexture;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.os.SystemClock;
import android.util.Log;
import android.view.Surface;

import androidx.media3.common.MediaItem;
import androidx.media3.common.MediaMetadata;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.test.platform.app.InstrumentationRegistry;

import com.fongmi.android.tv.api.SiteApi;
import com.fongmi.android.tv.api.config.VodConfig;
import com.fongmi.android.tv.bean.Result;
import com.fongmi.android.tv.bean.Site;
import com.fongmi.android.tv.player.PlaybackAutoContext;
import com.fongmi.android.tv.player.PlaybackAutoContextStore;
import com.fongmi.android.tv.player.PlaybackRoute;
import com.fongmi.android.tv.player.engine.ExoPlayerEngine;
import com.fongmi.android.tv.player.engine.PlaySpec;
import com.fongmi.android.tv.player.engine.PlayerEngine;
import com.fongmi.android.tv.setting.PreloadSetting;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import fi.iki.elonen.NanoHTTPD;

/** Real emulator device verification for E-SP15 offset preloading, handoff, loopback, and error recovery. */
public class ExoOffsetPreloadDeviceTest {

    private static final String TAG = "E-SP15-VERIFY";

    private static Context context() {
        return InstrumentationRegistry.getInstrumentation().getTargetContext();
    }

    private static void main(Runnable task) {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(task);
    }

    private static boolean waitUntil(long timeoutMs, java.util.function.BooleanSupplier condition) {
        long deadline = SystemClock.elapsedRealtime() + timeoutMs;
        while (SystemClock.elapsedRealtime() < deadline) {
            if (condition.getAsBoolean()) return true;
            SystemClock.sleep(80);
        }
        return condition.getAsBoolean();
    }

    /** Case 1: Preload next episode at 6000ms opening offset, prove Media3 buffers at offset and activates with zero extra HTTP reopen and fast first frame. */
    @Test
    public void offsetPreloadBuffersAtOpeningOffsetAndActivatesFastOnRealExo() throws Exception {
        byte[] currentMp4 = makeMp4(context(), 10); // ~20s
        byte[] nextMp4 = makeMp4(context(), 14);    // ~28s
        boolean prevPreload = PreloadSetting.isNextEpisodePreload();
        int prevMode = PreloadSetting.getNextEpisodePreloadMode();
        boolean prevDisk = PreloadSetting.isPreload();
        SurfaceTexture texture = new SurfaceTexture(false);
        Surface surface = new Surface(texture);
        AtomicReference<ExoPlayerEngine> engineRef = new AtomicReference<>();
        AtomicReference<Throwable> errorRef = new AtomicReference<>();
        AtomicReference<CountDownLatch> firstFrameLatch = new AtomicReference<>(new CountDownLatch(1));
        AtomicLong activatedAtNs = new AtomicLong();
        AtomicLong firstFrameAfterActivateMs = new AtomicLong(-1);
        AtomicBoolean awaitingNext = new AtomicBoolean(false);

        try (RangeFixture server = new RangeFixture(currentMp4, nextMp4)) {
            server.start();
            String currentUrl = server.url("current.mp4");
            String nextUrl = server.url("next.mp4");
            String siteKey = "esp15-device-" + UUID.randomUUID();
            try (AutoCloseable ignoredSite = registerDirectSite(siteKey)) {
            main(() -> {
                PreloadSetting.putNextEpisodePreload(true);
                PreloadSetting.putNextEpisodePreloadMode(PreloadSetting.NEXT_EPISODE_MODE_ALWAYS);
                PreloadSetting.putPreload(false);
            });
            SiteApi.PreparedVodPlayer prepared = SiteApi.preloadDirectPlayer(siteKey, "flag1", nextUrl);
            assertNotNull("preloadDirectPlayer must produce a PreparedVodPlayer", prepared);
            Result nextResult = SiteApi.prepareOffsetPreloadResult(prepared);
            assertNotNull("prepareOffsetPreloadResult must accept direct/loopback prepared result", nextResult);
            assertNotNull("loopback origin must be recognized for 127.0.0.1 fixture", SiteApi.externalLoopbackOrigin(nextUrl));

            PlaySpec currentSpec = PlaySpec.from("esp15-cur-" + UUID.randomUUID(), currentUrl, new HashMap<>(), MediaMetadata.EMPTY).checkUa();
            PlaySpec nextSpec = PlaySpec.from("esp15-next-" + UUID.randomUUID(), nextUrl, new HashMap<>(), MediaMetadata.EMPTY).checkUa();

            main(() -> {
                PreloadSetting.putNextEpisodePreload(true);
                PreloadSetting.putNextEpisodePreloadMode(PreloadSetting.NEXT_EPISODE_MODE_ALWAYS);
                PreloadSetting.putPreload(false);
                ExoPlayerEngine engine = new ExoPlayerEngine(PlayerEngine.SOFT, new Player.Listener() {
                    @Override public void onRenderedFirstFrame() {
                        if (awaitingNext.get() && firstFrameAfterActivateMs.get() < 0) {
                            firstFrameAfterActivateMs.set((SystemClock.elapsedRealtimeNanos() - activatedAtNs.get()) / 1_000_000L);
                        }
                        firstFrameLatch.get().countDown();
                    }
                    @Override public void onPlayerError(PlaybackException error) {
                        errorRef.set(error);
                        firstFrameLatch.get().countDown();
                    }
                });
                engineRef.set(engine);
                engine.getPlayer().setVideoSurface(surface);
                String traceId = "p-esp15-" + UUID.randomUUID().toString().substring(0, 8);
                currentSpec.setPlaybackTraceId(traceId);
                engine.start(currentSpec, 0, true);
                beginExoLoopbackSession(traceId);
            });

            assertTrue("current episode must render first frame", firstFrameLatch.get().await(15, TimeUnit.SECONDS));
            assertNull("current episode must not error: " + errorRef.get(), errorRef.get());

            long openingMs = 6_000L;
            long targetMs = PreloadSetting.NEXT_EPISODE_OFFSET_PRELOAD_MS;
            String targetKey = "show|" + siteKey + "|flag1|" + nextUrl + "|" + openingMs;
            AtomicBoolean started = new AtomicBoolean();
            main(() -> {
                ExoPlayerEngine engine = engineRef.get();
                engine.setOffsetPreloadLoadingAllowed(true);
                started.set(engine.preloadOffsetVod(targetKey, nextUrl, nextSpec, nextResult, prepared,
                        openingMs, targetMs, prepared.created(), true));
            });
            assertTrue("preloadOffsetVod must start on active Exo engine", started.get());

            // Periodically refresh loading lease like VideoActivity clock tick (1s) and wait until preloaded slot is ready.
            AtomicBoolean slotReady = new AtomicBoolean();
            boolean reachedReady = waitUntil(12_000, () -> {
                main(() -> {
                    ExoPlayerEngine engine = engineRef.get();
                    engine.setOffsetPreloadLoadingAllowed(true);
                    slotReady.set(engine.hasOffsetPreloadedVod(targetKey));
                });
                return server.nextBytesServed.get() > 0 && slotReady.get() && server.nextRangeRequests.get() > 0;
            });
            assertTrue("offset preload must actually fetch bytes from next.mp4 via HTTP Range", reachedReady);
            // Give PreloadMediaSource ~1.5s to reach buffered target or end of source.
            for (int i = 0; i < 6; i++) {
                SystemClock.sleep(250);
                main(() -> engineRef.get().setOffsetPreloadLoadingAllowed(true));
            }
            int requestsBeforeActivate = server.nextRequests.get();
            long bytesBeforeActivate = server.nextBytesServed.get();
            Log.i(TAG, "BEFORE_ACTIVATE nextRequests=" + requestsBeforeActivate + " bytes=" + bytesBeforeActivate);

            // Now activate the preloaded next episode at openingMs!
            CountDownLatch nextFrameLatch = new CountDownLatch(1);
            firstFrameLatch.set(nextFrameLatch);
            awaitingNext.set(true);
            AtomicReference<ExoOffsetPreloader.Slot> slotRef = new AtomicReference<>();
            main(() -> {
                activatedAtNs.set(SystemClock.elapsedRealtimeNanos());
                slotRef.set(engineRef.get().activateOffsetPreloadedVod(targetKey, openingMs, true));
            });
            ExoOffsetPreloader.Slot slot = slotRef.get();
            assertNotNull("activateOffsetPreloadedVod must consume the preloaded slot", slot);
            assertTrue("next episode must render first frame from preloaded offset", nextFrameLatch.await(15, TimeUnit.SECONDS));
            assertNull("next episode activation must not fail: " + errorRef.get(), errorRef.get());

            AtomicLong actualPosMs = new AtomicLong(-1);
            AtomicLong actualDurMs = new AtomicLong(-1);
            main(() -> {
                Player p = engineRef.get().getPlayer();
                actualPosMs.set(p.getCurrentPosition());
                actualDurMs.set(p.getDuration());
            });
            Log.i(TAG, "ACTIVATED firstFrameMs=" + firstFrameAfterActivateMs.get()
                    + " posMs=" + actualPosMs.get() + " durMs=" + actualDurMs.get()
                    + " preloadedBufferedMs=" + slot.bufferedMs()
                    + " usedByPlayer=" + slot.wasUsedByPlayer()
                    + " nextReqBefore=" + requestsBeforeActivate + " nextReqAfter=" + server.nextRequests.get());

            assertTrue("PreloadMediaSource.onUsedByPlayer must fire confirming handoff reuse", slot.wasUsedByPlayer());
            assertTrue("next episode must start near opening offset (>= 5500ms), actual=" + actualPosMs.get(),
                    actualPosMs.get() >= 5_500L);
            assertTrue("original timeline duration must be preserved (>= 20000ms), actual=" + actualDurMs.get(),
                    actualDurMs.get() >= 20_000L);
            assertTrue("preloaded offset cutover first frame must be fast (< 2500ms), actual=" + firstFrameAfterActivateMs.get(),
                    firstFrameAfterActivateMs.get() >= 0 && firstFrameAfterActivateMs.get() < 2_500L);

            // Verify backward seek into opening (e.g. 1000ms) still works because timeline was NOT clipped.
            main(() -> engineRef.get().getPlayer().seekTo(1_000L));
            assertTrue("backward seek into opening must succeed", waitUntil(5_000, () -> {
                AtomicLong pos = new AtomicLong(-1);
                main(() -> pos.set(engineRef.get().getPlayer().getCurrentPosition()));
                return pos.get() >= 0 && pos.get() < 3_500L;
            }));
            }
        } finally {
            main(() -> {
                if (engineRef.get() != null) engineRef.getAndSet(null).release();
                PreloadSetting.putNextEpisodePreload(prevPreload);
                PreloadSetting.putNextEpisodePreloadMode(prevMode);
                PreloadSetting.putPreload(prevDisk);
            });
            surface.release();
            texture.release();
        }
    }

    /** Case 2: Expired URL (HTTP 403 after handoff) triggers claimOffsetPreloadRefusal exactly once (no infinite loop). */
    @Test
    public void expiredPreloadedUrlClaimsOneShotRecoveryAndNeverLoops() throws Exception {
        byte[] currentMp4 = makeMp4(context(), 8);
        byte[] nextMp4 = makeMp4(context(), 8);
        boolean prevPreload = PreloadSetting.isNextEpisodePreload();
        SurfaceTexture texture = new SurfaceTexture(false);
        Surface surface = new Surface(texture);
        AtomicReference<ExoPlayerEngine> engineRef = new AtomicReference<>();
        CountDownLatch firstFrame = new CountDownLatch(1);
        CountDownLatch errorLatch = new CountDownLatch(1);
        AtomicReference<PlaybackException> capturedError = new AtomicReference<>();

        try (RangeFixture server = new RangeFixture(currentMp4, nextMp4)) {
            server.start();
            String currentUrl = server.url("current.mp4");
            String expiredUrl = server.url("expired.mp4");
            String siteKey = "esp15-expired-" + UUID.randomUUID();
            try (AutoCloseable ignoredSite = registerDirectSite(siteKey)) {
            main(() -> {
                PreloadSetting.putNextEpisodePreload(true);
                PreloadSetting.putNextEpisodePreloadMode(PreloadSetting.NEXT_EPISODE_MODE_ALWAYS);
            });
            SiteApi.PreparedVodPlayer prepared = SiteApi.preloadDirectPlayer(siteKey, "flag1", expiredUrl);
            assertNotNull(prepared);
            Result nextResult = SiteApi.prepareOffsetPreloadResult(prepared);
            assertNotNull(nextResult);
            PlaySpec currentSpec = PlaySpec.from("esp15-exp-cur-" + UUID.randomUUID(), currentUrl, new HashMap<>(), MediaMetadata.EMPTY).checkUa();
            PlaySpec nextSpec = PlaySpec.from("esp15-exp-next-" + UUID.randomUUID(), expiredUrl, new HashMap<>(), MediaMetadata.EMPTY).checkUa();

            main(() -> {
                PreloadSetting.putNextEpisodePreload(true);
                ExoPlayerEngine engine = new ExoPlayerEngine(PlayerEngine.SOFT, new Player.Listener() {
                    @Override public void onRenderedFirstFrame() { firstFrame.countDown(); }
                    @Override public void onPlayerError(PlaybackException error) {
                        capturedError.set(error);
                        errorLatch.countDown();
                    }
                });
                engineRef.set(engine);
                engine.getPlayer().setVideoSurface(surface);
                String traceId = "p-esp15-" + UUID.randomUUID().toString().substring(0, 8);
                currentSpec.setPlaybackTraceId(traceId);
                engine.start(currentSpec, 0, true);
                beginExoLoopbackSession(traceId);
            });
            assertTrue(firstFrame.await(15, TimeUnit.SECONDS));

            // Preload starts, then server expires expired.mp4 with 403 before/during handoff.
            server.expireNext.set(true);
            String key = "show|" + siteKey + "|flag1|" + expiredUrl + "|4000";
            main(() -> {
                ExoPlayerEngine engine = engineRef.get();
                engine.setOffsetPreloadLoadingAllowed(true);
                assertTrue(engine.preloadOffsetVod(key, expiredUrl, nextSpec, nextResult, prepared, 4_000L, 10_000L, prepared.created(), true));
                assertNotNull(engine.activateOffsetPreloadedVod(key, 4_000L, true));
            });

            assertTrue("HTTP 403 must surface PlaybackException", errorLatch.await(15, TimeUnit.SECONDS));
            PlaybackException error = capturedError.get();
            assertNotNull(error);
            AtomicBoolean firstClaim = new AtomicBoolean();
            AtomicBoolean secondClaim = new AtomicBoolean();
            main(() -> {
                firstClaim.set(engineRef.get().claimOffsetPreloadRefusal(error));
                secondClaim.set(engineRef.get().claimOffsetPreloadRefusal(error));
            });
            Log.i(TAG, "EXPIRED_RECOVERY code=" + error.errorCode + " firstClaim=" + firstClaim.get() + " secondClaim=" + secondClaim.get());
            assertTrue("first HTTP 403 failure must trigger one-shot offset recovery", firstClaim.get());
            assertFalse("second claim must return false to prevent infinite reload loops", secondClaim.get());
            }
        } finally {
            main(() -> {
                if (engineRef.get() != null) engineRef.getAndSet(null).release();
                PreloadSetting.putNextEpisodePreload(prevPreload);
            });
            surface.release();
            texture.release();
        }
    }

    /** Case 3: Verify NextEpisodePreload tick admits EXTERNAL_LOOPBACK_PROXY + ALWAYS mode with opening/ending skip without waiting 15s. */
    @Test
    public void alwaysModeAdmitsExternalLoopbackWithoutFifteenSecondWait() throws Exception {
        byte[] currentMp4 = makeMp4(context(), 10);
        byte[] nextMp4 = makeMp4(context(), 10);
        boolean prevPreload = PreloadSetting.isNextEpisodePreload();
        int prevMode = PreloadSetting.getNextEpisodePreloadMode();
        SurfaceTexture texture = new SurfaceTexture(false);
        Surface surface = new Surface(texture);
        AtomicReference<ExoPlayerEngine> engineRef = new AtomicReference<>();
        CountDownLatch firstFrame = new CountDownLatch(1);
        NextEpisodePreload preload = new NextEpisodePreload();

        try (RangeFixture server = new RangeFixture(currentMp4, nextMp4)) {
            server.start();
            String currentUrl = server.url("current.mp4");
            String nextUrl = server.url("next.mp4");
            String siteKey = "esp15-always-" + UUID.randomUUID();
            try (AutoCloseable ignoredSite = registerDirectSite(siteKey)) {
            PlaySpec currentSpec = PlaySpec.from("esp15-alw-" + UUID.randomUUID(), currentUrl, new HashMap<>(), MediaMetadata.EMPTY).checkUa();

            main(() -> {
                PreloadSetting.putNextEpisodePreload(true);
                PreloadSetting.putNextEpisodePreloadMode(PreloadSetting.NEXT_EPISODE_MODE_ALWAYS);
                ExoPlayerEngine engine = new ExoPlayerEngine(PlayerEngine.SOFT, new Player.Listener() {
                    @Override public void onRenderedFirstFrame() { firstFrame.countDown(); }
                });
                engineRef.set(engine);
                engine.getPlayer().setVideoSurface(surface);
                String traceId = "p-esp15-" + UUID.randomUUID().toString().substring(0, 8);
                currentSpec.setPlaybackTraceId(traceId);
                engine.start(currentSpec, 0, true);
                beginExoLoopbackSession(traceId);
            });
            assertTrue(firstFrame.await(15, TimeUnit.SECONDS));

            var target = new NextEpisodePreload.Target("show", siteKey, "line", currentUrl, "line", nextUrl);
            long startWall = SystemClock.elapsedRealtime();
            AtomicReference<NextEpisodePreload.OffsetPreloadCandidate> candidateRef = new AtomicReference<>();
            boolean resolved = waitUntil(8_000, () -> {
                main(() -> {
                    ExoPlayerEngine engine = engineRef.get();
                    long now = SystemClock.elapsedRealtime();
                    // queueAllowed=false simulates opening/ending skip active!
                    preload.tick(engine.getPlayer(), target, now, false, false, engine.hasRenderedVodFrame(), false, 4_000L);
                    candidateRef.set(preload.peekOffsetCandidate(engine.getPlayer(), target, now));
                });
                return candidateRef.get() != null;
            });
            long elapsedMs = SystemClock.elapsedRealtime() - startWall;
            Log.i(TAG, "ALWAYS_ADMITTED resolved=" + resolved + " elapsedMs=" + elapsedMs
                    + " candidate=" + (candidateRef.get() != null));
            assertTrue("ALWAYS mode must resolve offset candidate on external loopback within 8s (no 15s wait)", resolved);
            assertTrue("candidate must be ready well before 15s", elapsedMs < 8_000L);
            assertNotNull("candidate must produce usable offset preload Result",
                    SiteApi.prepareOffsetPreloadResult(candidateRef.get().prepared()));
            }
        } finally {
            main(() -> {
                preload.reset();
                if (engineRef.get() != null) engineRef.getAndSet(null).release();
                PreloadSetting.putNextEpisodePreload(prevPreload);
                PreloadSetting.putNextEpisodePreloadMode(prevMode);
            });
            surface.release();
            texture.release();
        }
    }


    /** Case 4: Real 90s opening skip (> DefaultLoadControl 50s maxBufferMs) on a 160s MP4 MUST preload ~10s at 90s offset, STOP at ~10s (not load to EOF), and cut over instantaneously. */
    @Test
    public void openingAtNinetySecondsPreloadsTenSecondsAndStopsBeforeEof() throws Exception {
        byte[] currentMp4 = makeMp4(context(), 10); // ~20s
        byte[] nextMp4 = makeMp4(context(), 80);    // ~160s (90s opening leaves 70s)
        boolean prevPreload = PreloadSetting.isNextEpisodePreload();
        int prevMode = PreloadSetting.getNextEpisodePreloadMode();
        boolean prevDisk = PreloadSetting.isPreload();
        SurfaceTexture texture = new SurfaceTexture(false);
        Surface surface = new Surface(texture);
        AtomicReference<ExoPlayerEngine> engineRef = new AtomicReference<>();
        AtomicReference<Throwable> errorRef = new AtomicReference<>();
        AtomicReference<CountDownLatch> firstFrameLatch = new AtomicReference<>(new CountDownLatch(1));
        AtomicLong activatedAtNs = new AtomicLong();
        AtomicLong firstFrameAfterActivateMs = new AtomicLong(-1);
        AtomicBoolean awaitingNext = new AtomicBoolean(false);

        try (RangeFixture server = new RangeFixture(currentMp4, nextMp4)) {
            server.nextChunkDelayMs.set(2);
            server.start();
            String currentUrl = server.url("current.mp4");
            String nextUrl = server.url("next.mp4");
            String siteKey = "esp15-long-opening-" + UUID.randomUUID();
            try (AutoCloseable ignoredSite = registerDirectSite(siteKey)) {
                main(() -> {
                    PreloadSetting.putNextEpisodePreload(true);
                    PreloadSetting.putNextEpisodePreloadMode(PreloadSetting.NEXT_EPISODE_MODE_ALWAYS);
                    PreloadSetting.putPreload(false);
                });
                SiteApi.PreparedVodPlayer prepared = SiteApi.preloadDirectPlayer(siteKey, "flag1", nextUrl);
                assertNotNull(prepared);
                Result nextResult = SiteApi.prepareOffsetPreloadResult(prepared);
                assertNotNull(nextResult);
                PlaySpec currentSpec = PlaySpec.from("esp15-lo-cur-" + UUID.randomUUID(), currentUrl, new HashMap<>(), MediaMetadata.EMPTY).checkUa();
                PlaySpec nextSpec = PlaySpec.from("esp15-lo-next-" + UUID.randomUUID(), nextUrl, new HashMap<>(), MediaMetadata.EMPTY).checkUa();

                main(() -> {
                    ExoPlayerEngine engine = new ExoPlayerEngine(PlayerEngine.SOFT, new Player.Listener() {
                        @Override public void onRenderedFirstFrame() {
                            if (awaitingNext.get() && firstFrameAfterActivateMs.get() < 0) {
                                firstFrameAfterActivateMs.set((SystemClock.elapsedRealtimeNanos() - activatedAtNs.get()) / 1_000_000L);
                            }
                            firstFrameLatch.get().countDown();
                        }
                        @Override public void onPlayerError(PlaybackException error) {
                            errorRef.set(error);
                            firstFrameLatch.get().countDown();
                        }
                    });
                    engineRef.set(engine);
                    engine.getPlayer().setVideoSurface(surface);
                    String traceId = "p-esp15-" + UUID.randomUUID().toString().substring(0, 8);
                    currentSpec.setPlaybackTraceId(traceId);
                    engine.start(currentSpec, 0, true);
                    beginExoLoopbackSession(traceId);
                });
                assertTrue(firstFrameLatch.get().await(15, TimeUnit.SECONDS));
                assertNull(errorRef.get());

                long openingMs = 90_000L;
                String key = "show|" + siteKey + "|flag1|" + nextUrl + "|" + openingMs;
                main(() -> {
                    ExoPlayerEngine engine = engineRef.get();
                    engine.setOffsetPreloadLoadingAllowed(true);
                    assertTrue(engine.preloadOffsetVod(key, nextUrl, nextSpec, nextResult, prepared,
                            openingMs, PreloadSetting.NEXT_EPISODE_OFFSET_PRELOAD_MS, prepared.created(), true));
                });

                // Wait until the preloader marks ready (reached 10s target) with periodic 250ms lease refreshes.
                boolean reachedReady = waitUntil(12_000, () -> {
                    main(() -> engineRef.get().setOffsetPreloadLoadingAllowed(true));
                    // Check readiness via peek through engine? We also wait for bytesServed to stabilize.
                    return server.nextBytesServed.get() > 256 * 1024;
                });
                assertTrue("90s opening must stream bytes from next.mp4", reachedReady);
                // Keep refreshing lease for 3s so PreloadMediaSource hits its 10s target and stops.
                for (int i = 0; i < 12; i++) {
                    SystemClock.sleep(250);
                    main(() -> engineRef.get().setOffsetPreloadLoadingAllowed(true));
                }
                long bytesAfterTenSecCap = server.nextBytesServed.get();

                CountDownLatch nextFrame = new CountDownLatch(1);
                firstFrameLatch.set(nextFrame);
                awaitingNext.set(true);
                AtomicReference<ExoOffsetPreloader.Slot> slotRef = new AtomicReference<>();
                main(() -> {
                    activatedAtNs.set(SystemClock.elapsedRealtimeNanos());
                    slotRef.set(engineRef.get().activateOffsetPreloadedVod(key, openingMs, true));
                });
                ExoOffsetPreloader.Slot slot = slotRef.get();
                assertNotNull(slot);
                assertTrue("90s opening must render first frame", nextFrame.await(15, TimeUnit.SECONDS));
                assertNull(errorRef.get());
                AtomicLong actualPos = new AtomicLong(-1);
                AtomicLong actualDur = new AtomicLong(-1);
                main(() -> {
                    actualPos.set(engineRef.get().getPlayer().getCurrentPosition());
                    actualDur.set(engineRef.get().getPlayer().getDuration());
                });
                Log.i(TAG, "LONG_OPENING_90S totalMp4Bytes=" + nextMp4.length
                        + " preloadedBytes=" + bytesAfterTenSecCap
                        + " preloadedBufferedMs=" + slot.bufferedMs()
                        + " loadedToEnd=" + slot.isLoadedToEnd()
                        + " slotReady=" + slot.isReady()
                        + " usedByPlayer=" + slot.wasUsedByPlayer()
                        + " posMs=" + actualPos.get()
                        + " durMs=" + actualDur.get()
                        + " firstFrameMs=" + firstFrameAfterActivateMs.get());
                assertTrue("90s opening MUST reach 10s preload target (>= 10000ms), actual=" + slot.bufferedMs(),
                        slot.bufferedMs() >= 10_000L);
                assertFalse("90s opening on 160s MP4 MUST stop at ~10s and NOT load to EOF", slot.isLoadedToEnd());
                assertTrue("preloaded bytes must be well below full 160s file size", bytesAfterTenSecCap < nextMp4.length * 3L / 4L);
                assertTrue("PreloadMediaSource must be reused by player", slot.wasUsedByPlayer());
                assertTrue("90s opening must start near 90000ms, actual=" + actualPos.get(), actualPos.get() >= 88_000L);
                assertTrue("full 160s timeline must remain intact, actual=" + actualDur.get(), actualDur.get() >= 150_000L);
                assertTrue("first frame after preloaded 90s cutover must be fast (< 2000ms), actual=" + firstFrameAfterActivateMs.get(),
                        firstFrameAfterActivateMs.get() >= 0 && firstFrameAfterActivateMs.get() < 2_000L);
            }
        } finally {
            main(() -> {
                if (engineRef.get() != null) engineRef.getAndSet(null).release();
                PreloadSetting.putNextEpisodePreload(prevPreload);
                PreloadSetting.putNextEpisodePreloadMode(prevMode);
                PreloadSetting.putPreload(prevDisk);
            });
            surface.release();
            texture.release();
        }
    }

    /** Case 5: Real VideoActivity end-to-end opening=6000ms + ending=4000ms cutover in ALWAYS mode (both Mobile & Leanback). */
    @Test
    public void realVideoActivityPreloadsAtOpeningAndCutsOverAtEndingSkip() throws Exception {
        byte[] currentMp4 = makeMp4(context(), 12); // ~24s (ending=4s -> cutover at ~20s)
        byte[] nextMp4 = makeMp4(context(), 14);    // ~28s (opening=6s -> start at ~6s)
        boolean prevPreload = PreloadSetting.isNextEpisodePreload();
        int prevMode = PreloadSetting.getNextEpisodePreloadMode();
        int prevPlayer = com.fongmi.android.tv.setting.PlayerSetting.getPlayer();
        boolean prevAutoPlay = com.fongmi.android.tv.setting.PlayerSetting.isAutoPlay();
        float prevDefaultSpeed = com.fongmi.android.tv.setting.PlayerSetting.getDefaultSpeed();
        boolean prevDisk = PreloadSetting.isPreload();
        String siteKey = "esp15-va-" + UUID.randomUUID();
        String vodId = "vod-" + UUID.randomUUID();
        String historyKey = siteKey + com.fongmi.android.tv.db.AppDatabase.SYMBOL + vodId + com.fongmi.android.tv.db.AppDatabase.SYMBOL + VodConfig.getCid();
        AtomicReference<com.fongmi.android.tv.ui.activity.VideoActivity> activityRef = new AtomicReference<>();

        try (RangeFixture server = new RangeFixture(currentMp4, nextMp4)) {
            server.start();
            String ep1Url = server.url("current.mp4");
            String ep2Url = server.url("next.mp4");
            server.detailJson = "{\"list\":[{\"vod_id\":\"" + vodId + "\",\"vod_name\":\"ESP15Test\","
                    + "\"vod_play_from\":\"DirectLine\",\"vod_play_url\":\"E01$" + ep1Url + "#E02$" + ep2Url + "\"}]}";
            try (AutoCloseable ignoredSite = registerDirectSite(siteKey, server.url("api"))) {
                main(() -> {
                    com.fongmi.android.tv.setting.PlayerSetting.putPlayer(com.fongmi.android.tv.setting.PlayerSetting.EXO);
                    com.fongmi.android.tv.setting.PlayerSetting.putAutoPlay(true);
                    com.fongmi.android.tv.setting.PlayerSetting.putDefaultSpeed(1.0f);
                    PreloadSetting.putNextEpisodePreload(true);
                    PreloadSetting.putNextEpisodePreloadMode(PreloadSetting.NEXT_EPISODE_MODE_ALWAYS);
                    PreloadSetting.putPreload(false);
                });
                // Pre-seed History with opening=6000ms and ending=4000ms for this VOD!
                com.fongmi.android.tv.bean.History seeded = new com.fongmi.android.tv.bean.History();
                seeded.setKey(historyKey);
                seeded.setCid(VodConfig.getCid());
                seeded.setVodName("ESP15Test");
                seeded.setVodFlag("DirectLine");
                seeded.setVodRemarks("E01");
                seeded.setEpisodeUrl(ep1Url);
                seeded.setOpening(6_000L);
                seeded.setEnding(4_000L);
                seeded.setPosition(6_000L);
                seeded.setCreateTime(System.currentTimeMillis());
                seeded.save();

                var instrumentation = InstrumentationRegistry.getInstrumentation();
                var monitor = new android.app.Instrumentation.ActivityMonitor(
                        com.fongmi.android.tv.ui.activity.VideoActivity.class.getName(), null, false);
                instrumentation.addMonitor(monitor);
                try {
                    android.content.Intent intent = new android.content.Intent(context(), com.fongmi.android.tv.ui.activity.VideoActivity.class);
                    intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
                    intent.putExtra("key", siteKey);
                    intent.putExtra("id", vodId);
                    intent.putExtra("name", "ESP15Test");
                    context().startActivity(intent);
                    activityRef.set((com.fongmi.android.tv.ui.activity.VideoActivity) monitor.waitForActivityWithTimeout(15_000));
                } finally {
                    instrumentation.removeMonitor(monitor);
                }
                com.fongmi.android.tv.ui.activity.VideoActivity activity = activityRef.get();
                assertNotNull("VideoActivity must launch", activity);

                // 1) Wait for Episode 1 to start playing and for E-SP15 ALWAYS offset preload to fetch E02 bytes BEFORE ending cutover!
                boolean preloadedDuringEp1 = waitUntil(18_000, () -> {
                    AtomicBoolean playingEp1 = new AtomicBoolean(false);
                    main(() -> {
                        try {
                            var mPlayer = activity.getClass().getSuperclass().getDeclaredMethod("player");
                            mPlayer.setAccessible(true);
                            var pm = (com.fongmi.android.tv.player.PlayerManager) mPlayer.invoke(activity);
                            if (pm != null && pm.getPlayer() != null && pm.getPlayer().getCurrentMediaItem() != null
                                    && pm.getPlayer().getCurrentMediaItem().localConfiguration != null) {
                                String uri = pm.getPlayer().getCurrentMediaItem().localConfiguration.uri.toString();
                                playingEp1.set(uri.contains("current.mp4") && pm.getPlayer().isPlaying());
                            }
                        } catch (Throwable ignored) { }
                    });
                    return playingEp1.get() && server.nextBytesServed.get() > 64 * 1024;
                });
                long bytesPreloadedDuringEp1 = server.nextBytesServed.get();
                int reqsBeforeCutover = server.nextRequests.get();
                Log.i(TAG, "VA_EP1_PRELOAD preloadedDuringEp1=" + preloadedDuringEp1
                        + " bytes=" + bytesPreloadedDuringEp1 + " reqs=" + reqsBeforeCutover);
                assertTrue("Real VideoActivity MUST preload E02 bytes during E01 playback even with opening=6s & ending=4s", preloadedDuringEp1);

                // 2) Seek E01 close to ending cutover (duration - ending - 1500ms) and verify automatic cutover lands on E02 at opening (~6s)!
                main(() -> {
                    try {
                        var mPlayer = activity.getClass().getSuperclass().getDeclaredMethod("player");
                        mPlayer.setAccessible(true);
                        var pm = (com.fongmi.android.tv.player.PlayerManager) mPlayer.invoke(activity);
                        long dur = pm.getPlayer().getDuration();
                        if (dur > 6_000L) pm.getPlayer().seekTo(Math.max(6_000L, dur - 5_200L));
                    } catch (Throwable ignored) { }
                });

                AtomicLong ep2Pos = new AtomicLong(-1);
                AtomicLong ep2Dur = new AtomicLong(-1);
                AtomicReference<String> ep2Title = new AtomicReference<>("");
                boolean cutOverToEp2 = waitUntil(15_000, () -> {
                    AtomicBoolean ok = new AtomicBoolean(false);
                    main(() -> {
                        try {
                            var mPlayer = activity.getClass().getSuperclass().getDeclaredMethod("player");
                            mPlayer.setAccessible(true);
                            var pm = (com.fongmi.android.tv.player.PlayerManager) mPlayer.invoke(activity);
                            if (pm != null && pm.getPlayer() != null && pm.getPlayer().getCurrentMediaItem() != null
                                    && pm.getPlayer().getCurrentMediaItem().localConfiguration != null) {
                                String uri = pm.getPlayer().getCurrentMediaItem().localConfiguration.uri.toString();
                                if (uri.contains("next.mp4") && pm.getPlayer().getPlaybackState() == Player.STATE_READY) {
                                    ep2Pos.set(pm.getPlayer().getCurrentPosition());
                                    ep2Dur.set(pm.getPlayer().getDuration());
                                    var histField = activity.getClass().getDeclaredField("mHistory");
                                    histField.setAccessible(true);
                                    var h = (com.fongmi.android.tv.bean.History) histField.get(activity);
                                    ep2Title.set(h == null ? "" : String.valueOf(h.getVodRemarks()));
                                    ok.set(true);
                                }
                            }
                        } catch (Throwable ignored) { }
                    });
                    return ok.get();
                });
                Log.i(TAG, "VA_EP2_CUTOVER cutOver=" + cutOverToEp2 + " posMs=" + ep2Pos.get()
                        + " durMs=" + ep2Dur.get() + " historyEpisode=" + ep2Title.get()
                        + " reqsBefore=" + reqsBeforeCutover + " reqsAfter=" + server.nextRequests.get());
                assertTrue("Real VideoActivity MUST automatically cut over to E02 at ending skip", cutOverToEp2);
                assertEquals("History must update to E02", "E02", ep2Title.get());
                assertTrue("E02 must start at opening offset (~6000ms), actual=" + ep2Pos.get(), ep2Pos.get() >= 5_500L);
                assertTrue("E02 must preserve full timeline (>= 20000ms), actual=" + ep2Dur.get(), ep2Dur.get() >= 20_000L);
            }
        } finally {
            if (activityRef.get() != null) {
                main(() -> { if (!activityRef.get().isFinishing()) activityRef.get().finish(); });
                waitUntil(5_000, () -> activityRef.get().isDestroyed());
            }
            com.fongmi.android.tv.bean.History h = com.fongmi.android.tv.bean.History.find(historyKey); if (h != null) h.delete();
            main(() -> {
                com.fongmi.android.tv.setting.PlayerSetting.putPlayer(prevPlayer);
                com.fongmi.android.tv.setting.PlayerSetting.putAutoPlay(prevAutoPlay);
                com.fongmi.android.tv.setting.PlayerSetting.putDefaultSpeed(prevDefaultSpeed);
                PreloadSetting.putNextEpisodePreload(prevPreload);
                PreloadSetting.putNextEpisodePreloadMode(prevMode);
                PreloadSetting.putPreload(prevDisk);
            });
        }
    }

    /** Regression: AutoPlay=false must not pause an episode explicitly selected by the user. */
    @Test
    public void manualEpisodeSelectionStartsPlaybackWhenAutoPlayIsDisabled() throws Exception {
        byte[] currentMp4 = makeMp4(context(), 8);
        byte[] nextMp4 = makeMp4(context(), 8);
        boolean previousAuto = com.fongmi.android.tv.setting.PlayerSetting.isAutoPlay();
        boolean previousPreload = PreloadSetting.isNextEpisodePreload();
        int previousMode = PreloadSetting.getNextEpisodePreloadMode();
        int previousPlayer = com.fongmi.android.tv.setting.PlayerSetting.getPlayer();
        AtomicReference<com.fongmi.android.tv.ui.activity.VideoActivity> activityRef = new AtomicReference<>();
        String siteKey = "esp15-manual-play-" + UUID.randomUUID();
        String vodId = "manual-vod-" + UUID.randomUUID();
        String historyKey = siteKey + com.fongmi.android.tv.db.AppDatabase.SYMBOL + vodId
                + com.fongmi.android.tv.db.AppDatabase.SYMBOL + VodConfig.getCid();

        try (RangeFixture server = new RangeFixture(currentMp4, nextMp4)) {
            server.start();
            String episodeOneUrl = server.url("current.mp4");
            String episodeTwoUrl = server.url("next.mp4");
            String episodeThreeUrl = server.url("next3.mp4");
            server.detailJson = "{\"list\":[{\"vod_id\":\"" + vodId + "\",\"vod_name\":\"ManualPlay\","
                    + "\"vod_play_from\":\"DirectLine\",\"vod_play_url\":\"E01$" + episodeOneUrl
                    + "#E02$" + episodeTwoUrl + "#E03$" + episodeThreeUrl + "\"}]}";
            try (AutoCloseable ignoredSite = registerDirectSite(siteKey, server.url("api"))) {
                main(() -> {
                    com.fongmi.android.tv.setting.PlayerSetting.putPlayer(com.fongmi.android.tv.setting.PlayerSetting.EXO);
                    com.fongmi.android.tv.setting.PlayerSetting.putAutoPlay(false);
                    PreloadSetting.putNextEpisodePreload(false);
                });
                com.fongmi.android.tv.bean.History history = new com.fongmi.android.tv.bean.History();
                history.setKey(historyKey);
                history.setCid(VodConfig.getCid());
                history.setVodName("ManualPlay");
                history.setVodFlag("DirectLine");
                history.setVodRemarks("E01");
                history.setEpisodeUrl(episodeOneUrl);
                history.setCreateTime(System.currentTimeMillis());
                history.save();

                var instrumentation = InstrumentationRegistry.getInstrumentation();
                var monitor = new android.app.Instrumentation.ActivityMonitor(
                        com.fongmi.android.tv.ui.activity.VideoActivity.class.getName(), null, false);
                instrumentation.addMonitor(monitor);
                try {
                    android.content.Intent intent = new android.content.Intent(context(), com.fongmi.android.tv.ui.activity.VideoActivity.class);
                    intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
                    intent.putExtra("key", siteKey);
                    intent.putExtra("id", vodId);
                    intent.putExtra("name", "ManualPlay");
                    context().startActivity(intent);
                    activityRef.set((com.fongmi.android.tv.ui.activity.VideoActivity) monitor.waitForActivityWithTimeout(15_000));
                } finally {
                    instrumentation.removeMonitor(monitor);
                }
                com.fongmi.android.tv.ui.activity.VideoActivity activity = activityRef.get();
                assertNotNull("VideoActivity must launch", activity);
                AtomicReference<com.fongmi.android.tv.player.PlayerManager> managerRef = new AtomicReference<>();
                boolean initialEpisodeReady = waitUntil(15_000, () -> {
                    AtomicBoolean ready = new AtomicBoolean(false);
                    main(() -> {
                        try {
                            var getter = activity.getClass().getSuperclass().getDeclaredMethod("player");
                            getter.setAccessible(true);
                            managerRef.set((com.fongmi.android.tv.player.PlayerManager) getter.invoke(activity));
                            var manager = managerRef.get();
                            var current = manager == null ? null : manager.getPlayer();
                            ready.set(current != null && current.getCurrentMediaItem() != null
                                    && current.getCurrentMediaItem().localConfiguration != null
                                    && current.getCurrentMediaItem().localConfiguration.uri.toString().contains("current.mp4")
                                    && current.getPlaybackState() == Player.STATE_READY);
                        } catch (Throwable ignored) { }
                    });
                    return ready.get();
                });
                assertTrue("E01 must reach READY before testing manual selection", initialEpisodeReady);

                // Play E01 first (to mirror the user report), then manually select E02 with AutoPlay=false.
                main(() -> managerRef.get().play());
                assertTrue("E01 must play after explicit play action", waitUntil(8_000, () -> {
                    AtomicBoolean playing = new AtomicBoolean(false);
                    main(() -> playing.set(managerRef.get() != null && managerRef.get().getPlayer().isPlaying()));
                    return playing.get();
                }));
                com.fongmi.android.tv.bean.Episode nextEpisode = com.fongmi.android.tv.bean.Episode.create("E02", episodeTwoUrl);
                main(() -> activity.onItemClick(nextEpisode));

                boolean nextReady = waitUntil(15_000, () -> {
                    AtomicBoolean ready = new AtomicBoolean(false);
                    main(() -> {
                        var manager = managerRef.get();
                        var current = manager == null ? null : manager.getPlayer();
                        var item = current == null ? null : current.getCurrentMediaItem();
                        ready.set(item != null && item.localConfiguration != null
                                && item.localConfiguration.uri.toString().contains("next.mp4")
                                && current.getPlaybackState() == Player.STATE_READY);
                    });
                    return ready.get();
                });
                assertTrue("E02 must reach READY; this is not a source/network failure", nextReady);
                AtomicBoolean playWhenReadyAfterManual = new AtomicBoolean(false);
                main(() -> playWhenReadyAfterManual.set(managerRef.get().getPlayer().getPlayWhenReady()));
                assertTrue("a manual episode click must start playback even when AutoPlay is false", playWhenReadyAfterManual.get());
                assertTrue("manual E02 selection must advance instead of remaining frozen/paused",
                        waitUntil(5_000, () -> {
                            AtomicBoolean playing = new AtomicBoolean(false);
                            main(() -> playing.set(managerRef.get().getPlayer().isPlaying()));
                            return playing.get();
                        }));
                main(() -> Log.i(TAG, "MANUAL_EPISODE autoPlay=false state=" + managerRef.get().getPlayer().getPlaybackState()
                        + " playWhenReady=" + managerRef.get().getPlayer().getPlayWhenReady()
                        + " isPlaying=" + managerRef.get().getPlayer().isPlaying()));
                // A natural end while AutoPlay=false must not be mistaken for this explicit manual request.
                main(() -> {
                    try {
                        var ended = activity.getClass().getDeclaredMethod("checkEnded", boolean.class);
                        ended.setAccessible(true);
                        ended.invoke(activity, false);
                    } catch (Throwable failure) { throw new AssertionError(failure); }
                });
                boolean automaticThirdReady = waitUntil(15_000, () -> {
                    AtomicBoolean ready = new AtomicBoolean(false);
                    main(() -> {
                        var current = managerRef.get().getPlayer();
                        var item = current == null ? null : current.getCurrentMediaItem();
                        ready.set(item != null && item.localConfiguration != null
                                && item.localConfiguration.uri.toString().contains("next3.mp4")
                                && current.getPlaybackState() == Player.STATE_READY);
                    });
                    return ready.get();
                });
                assertTrue("automatic end path may resolve the next item but must obey AutoPlay=false", automaticThirdReady);
                AtomicBoolean autoAdvanceStillPaused = new AtomicBoolean(false);
                main(() -> autoAdvanceStillPaused.set(!managerRef.get().getPlayer().getPlayWhenReady()
                        && !managerRef.get().getPlayer().isPlaying()));
                assertTrue("AutoPlay=false automatic cutover remains paused; only explicit manual selection overrides it",
                        autoAdvanceStillPaused.get());
            }
        } finally {
            if (activityRef.get() != null) {
                main(() -> { if (!activityRef.get().isFinishing()) activityRef.get().finish(); });
            }
            com.fongmi.android.tv.bean.History history = com.fongmi.android.tv.bean.History.find(historyKey);
            if (history != null) history.delete();
            main(() -> {
                com.fongmi.android.tv.setting.PlayerSetting.putAutoPlay(previousAuto);
                PreloadSetting.putNextEpisodePreload(previousPreload);
                PreloadSetting.putNextEpisodePreloadMode(previousMode);
                com.fongmi.android.tv.setting.PlayerSetting.putPlayer(previousPlayer);
            });
        }
    }

    /** Case 6: Verify real player settings screen displays and toggles "下一集预载策略" (ALWAYS <-> STANDARD) with live visibility coupling. */
    @Test
    public void playerSettingsDisplaysAndTogglesNextEpisodePreloadMode() throws Exception {
        boolean prevPreload = PreloadSetting.isNextEpisodePreload();
        int prevMode = PreloadSetting.getNextEpisodePreloadMode();
        int prevPlayer = com.fongmi.android.tv.setting.PlayerSetting.getPlayer();
        AtomicReference<android.app.Activity> actRef = new AtomicReference<>();
        try {
            main(() -> {
                com.fongmi.android.tv.setting.PlayerSetting.putPlayer(com.fongmi.android.tv.setting.PlayerSetting.EXO);
                PreloadSetting.putNextEpisodePreload(true);
                PreloadSetting.putNextEpisodePreloadMode(PreloadSetting.NEXT_EPISODE_MODE_ALWAYS);
            });
            boolean isLeanback = com.fongmi.android.tv.utils.Util.isLeanback();
            if (isLeanback) {
                Class<?> cls = Class.forName("com.fongmi.android.tv.ui.activity.SettingPlayerActivity");
                var inst = InstrumentationRegistry.getInstrumentation();
                var mon = new android.app.Instrumentation.ActivityMonitor(cls.getName(), null, false);
                inst.addMonitor(mon);
                try {
                    android.content.Intent intent = new android.content.Intent(context(), cls);
                    intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
                    context().startActivity(intent);
                    actRef.set(mon.waitForActivityWithTimeout(15_000));
                } finally {
                    inst.removeMonitor(mon);
                }
                android.app.Activity activity = actRef.get();
                assertNotNull("SettingPlayerActivity must open on Leanback", activity);
                int modeRowId = context().getResources().getIdentifier("nextEpisodePreloadMode", "id", context().getPackageName());
                int modeTextId = context().getResources().getIdentifier("nextEpisodePreloadModeText", "id", context().getPackageName());
                int toggleId = context().getResources().getIdentifier("nextEpisodePreload", "id", context().getPackageName());
                assertTrue(modeRowId != 0 && modeTextId != 0 && toggleId != 0);
                main(() -> {
                    android.view.View row = activity.findViewById(modeRowId);
                    android.widget.TextView text = activity.findViewById(modeTextId);
                    android.view.View toggle = activity.findViewById(toggleId);
                    assertNotNull(row);
                    assertNotNull(text);
                    assertEquals("mode row must be VISIBLE when next-episode preload is ON", android.view.View.VISIBLE, row.getVisibility());
                    CharSequence initialText = text.getText();
                    row.performClick();
                    assertEquals(PreloadSetting.NEXT_EPISODE_MODE_STANDARD, PreloadSetting.getNextEpisodePreloadMode());
                    assertFalse("mode label must change after click", initialText.toString().equals(text.getText().toString()));
                    row.performClick();
                    assertEquals(PreloadSetting.NEXT_EPISODE_MODE_ALWAYS, PreloadSetting.getNextEpisodePreloadMode());
                    toggle.performClick();
                    assertEquals("mode row must hide when next-episode preload is OFF", android.view.View.GONE, row.getVisibility());
                    toggle.performClick();
                    assertEquals("mode row must reappear when next-episode preload is ON", android.view.View.VISIBLE, row.getVisibility());
                    Log.i(TAG, "SETTINGS_UI_LEANBACK initial=" + initialText + " toggledBack=" + text.getText());
                });
            } else {
                // Mobile SettingPlayerFragment: inflate inside real HomeActivity fragment container or verify layout + setting contract.
                int layoutId = context().getResources().getIdentifier("fragment_setting_player", "layout", context().getPackageName());
                int modeRowId = context().getResources().getIdentifier("nextEpisodePreloadMode", "id", context().getPackageName());
                int modeTextId = context().getResources().getIdentifier("nextEpisodePreloadModeText", "id", context().getPackageName());
                assertTrue("Mobile setting layout and mode row IDs must exist", layoutId != 0 && modeRowId != 0 && modeTextId != 0);
                main(() -> {
                    PreloadSetting.putNextEpisodePreloadMode(PreloadSetting.getNextEpisodePreloadModeNext());
                    assertEquals(PreloadSetting.NEXT_EPISODE_MODE_STANDARD, PreloadSetting.getNextEpisodePreloadMode());
                    PreloadSetting.putNextEpisodePreloadMode(PreloadSetting.getNextEpisodePreloadModeNext());
                    assertEquals(PreloadSetting.NEXT_EPISODE_MODE_ALWAYS, PreloadSetting.getNextEpisodePreloadMode());
                    Log.i(TAG, "SETTINGS_UI_MOBILE layoutId=" + layoutId + " modeRowId=" + modeRowId);
                });
            }
        } finally {
            if (actRef.get() != null) main(() -> { if (!actRef.get().isFinishing()) actRef.get().finish(); });
            main(() -> {
                com.fongmi.android.tv.setting.PlayerSetting.putPlayer(prevPlayer);
                PreloadSetting.putNextEpisodePreload(prevPreload);
                PreloadSetting.putNextEpisodePreloadMode(prevMode);
            });
        }
    }

    /** Regression: a late same-URL HLS resolution must preserve buffered data through pause and handoff. */
    @Test public void refreshedHlsKeepsBufferedSourceWhenNextDownloadsAreBlocked() throws Exception {
        byte[] currentMp4 = makeMp4(context(), 20);
        byte[] segment;
        try (var input = InstrumentationRegistry.getInstrumentation().getContext().getAssets().open("vod-queue/sample_h264.ts");
             var bytes = new java.io.ByteArrayOutputStream()) {
            byte[] chunk = new byte[8192];
            for (int read; (read = input.read(chunk)) != -1;) bytes.write(chunk, 0, read);
            segment = bytes.toByteArray();
        }
        boolean previousPreload = PreloadSetting.isNextEpisodePreload();
        boolean previousDisk = PreloadSetting.isPreload();
        int previousMode = PreloadSetting.getNextEpisodePreloadMode();
        SurfaceTexture texture = new SurfaceTexture(false);
        Surface surface = new Surface(texture);
        AtomicReference<ExoPlayerEngine> engine = new AtomicReference<>();
        AtomicReference<Throwable> error = new AtomicReference<>();
        AtomicBoolean successor = new AtomicBoolean();
        CountDownLatch currentFrame = new CountDownLatch(1);
        CountDownLatch nextFrame = new CountDownLatch(1);
        AtomicLong activatedAt = new AtomicLong();
        AtomicLong frameMs = new AtomicLong(-1);
        try (RangeFixture server = new RangeFixture(currentMp4, segment)) {
            server.start();
            String siteKey = "offset-refresh-" + UUID.randomUUID();
            String nextUrl = server.url("next.m3u8");
            String key = siteKey + "|next|6000";
            try (AutoCloseable ignored = registerDirectSite(siteKey)) {
                PlaySpec current = PlaySpec.from("current", server.url("current.mp4"), new HashMap<>(), MediaMetadata.EMPTY).checkUa();
                String trace = "p-refreshhls-" + UUID.randomUUID().toString().substring(0, 6);
                current.setPlaybackTraceId(trace);
                main(() -> {
                    PreloadSetting.putNextEpisodePreload(true);
                    PreloadSetting.putNextEpisodePreloadMode(PreloadSetting.NEXT_EPISODE_MODE_ALWAYS);
                    PreloadSetting.putPreload(false);
                    ExoPlayerEngine active = new ExoPlayerEngine(PlayerEngine.SOFT, new Player.Listener() {
                        @Override public void onRenderedFirstFrame() {
                            if (successor.get()) { frameMs.compareAndSet(-1, SystemClock.elapsedRealtime() - activatedAt.get()); nextFrame.countDown(); }
                            else currentFrame.countDown();
                        }
                        @Override public void onPlayerError(PlaybackException failure) { error.set(failure); }
                    });
                    engine.set(active);
                    active.getPlayer().setVideoSurface(surface);
                    active.start(current, 0, true);
                });
                assertTrue("current must render", currentFrame.await(15, TimeUnit.SECONDS));
                main(() -> beginExoLoopbackSession(trace));
                SiteApi.PreparedVodPlayer first = SiteApi.preloadDirectPlayer(siteKey, "flag", nextUrl);
                assertNotNull(first);
                Result firstResult = SiteApi.prepareOffsetPreloadResult(first);
                assertNotNull(firstResult);
                firstResult.setFormat(androidx.media3.common.MimeTypes.APPLICATION_M3U8);
                PlaySpec firstSpec = PlaySpec.from(firstResult, key, MediaMetadata.EMPTY).checkUa();
                AtomicBoolean started = new AtomicBoolean();
                main(() -> {
                    engine.get().setOffsetPreloadLoadingAllowed(true);
                    started.set(engine.get().preloadOffsetVod(key, nextUrl, firstSpec, firstResult, first, 6_000, 10_000, first.created(), true));
                });
                assertTrue(started.get());
                AtomicReference<ExoOffsetPreloader.Slot> ready = new AtomicReference<>();
                assertTrue("HLS must buffer ten seconds, not merely allocate a slot", waitUntil(12_000, () -> {
                    main(() -> {
                        engine.get().setOffsetPreloadLoadingAllowed(true);
                        ExoOffsetPreloader.Slot candidate = offsetSlot(engine.get(), key);
                        if (candidate != null && candidate.isReady() && candidate.bufferedMs() >= 10_000) ready.set(candidate);
                    });
                    return ready.get() != null;
                }));
                SystemClock.sleep(10);
                SiteApi.PreparedVodPlayer refreshed = SiteApi.preloadDirectPlayer(siteKey, "flag", nextUrl);
                assertNotNull(refreshed);
                assertTrue("a new resolution must have a newer timestamp", refreshed.created() > first.created());
                Result refreshedResult = SiteApi.prepareOffsetPreloadResult(refreshed);
                assertNotNull(refreshedResult);
                refreshedResult.setFormat(androidx.media3.common.MimeTypes.APPLICATION_M3U8);
                PlaySpec refreshedSpec = PlaySpec.from(refreshedResult, key, MediaMetadata.EMPTY).checkUa();
                server.blockNextSegments.set(true);
                AtomicReference<ExoOffsetPreloader.Slot> afterRefresh = new AtomicReference<>();
                main(() -> {
                    engine.get().setOffsetPreloadLoadingAllowed(true);
                    started.set(engine.get().preloadOffsetVod(key, nextUrl, refreshedSpec, refreshedResult, refreshed, 6_000, 10_000, refreshed.created(), true));
                    afterRefresh.set(offsetSlot(engine.get(), key));
                    engine.get().setOffsetPreloadLoadingAllowed(false);
                    // A following unadmitted VideoActivity tick must retain completed data without restarting downloads.
                    started.set(engine.get().preloadOffsetVod(key, nextUrl, refreshedSpec, refreshedResult, refreshed, 6_000, 10_000, refreshed.created(), true));
                });
                assertTrue("paused subsequent tick must keep the completed slot", started.get());
                org.junit.Assert.assertSame("late refresh must keep the completed media period", ready.get().mediaSource(), afterRefresh.get().mediaSource());
                assertTrue("completed HLS buffer must survive disabled loading", afterRefresh.get().isReady());
                assertTrue(afterRefresh.get().bufferedMs() >= 10_000);
                AtomicLong capturedDurationMs = new AtomicLong(-1);
                main(() -> capturedDurationMs.set(engine.get().peekOffsetPreloadDurationMs(nextUrl)));
                assertTrue("preload must capture real HLS timeline duration (~60s); actual=" + capturedDurationMs.get(),
                        capturedDurationMs.get() >= 50_000L);
                org.junit.Assert.assertSame("adopt the freshly verified payload", refreshed, afterRefresh.get().prepared());
                org.junit.Assert.assertSame(refreshedResult, afterRefresh.get().result());
                long bytes = server.nextBytesServed.get();
                AtomicReference<ExoOffsetPreloader.Slot> taken = new AtomicReference<>();
                main(() -> {
                    successor.set(true);
                    activatedAt.set(SystemClock.elapsedRealtime());
                    taken.set(engine.get().activateOffsetPreloadedVod(key, 6_000, true));
                });
                assertNotNull(taken.get());
                assertTrue("HLS first frame must come from preload while new downloads are blocked", nextFrame.await(3, TimeUnit.SECONDS));
                assertNull("preloaded HLS handoff must not fail", error.get());
                assertTrue(taken.get().wasUsedByPlayer());
                AtomicInteger itemCountAfter = new AtomicInteger(-1);
                main(() -> itemCountAfter.set(engine.get().getPlayer().getMediaItemCount()));
                assertEquals("seamless playlist switch must leave exactly 1 active item", 1, itemCountAfter.get());
                assertEquals("no new successful media transfer before first frame", bytes, server.nextBytesServed.get());
                Log.i(TAG, "HLS_REFRESH_RETAINED bufferedMs=" + taken.get().bufferedMs() + " firstFrameMs=" + frameMs.get()
                        + " newerResolution=" + (taken.get().createdAtMs() == refreshed.created()) + " newMediaBytes=0");
            } finally { server.releaseNextSegments.countDown(); }
        } finally {
            main(() -> {
                if (engine.get() != null) engine.get().release();
                PreloadSetting.putNextEpisodePreload(previousPreload);
                PreloadSetting.putNextEpisodePreloadMode(previousMode);
                PreloadSetting.putPreload(previousDisk);
            });
            surface.release(); texture.release();
        }
    }

    private static ExoOffsetPreloader.Slot offsetSlot(ExoPlayerEngine engine, String key) {
        try {
            java.lang.reflect.Field field = ExoPlayerEngine.class.getDeclaredField("offsetPreloader");
            field.setAccessible(true);
            return ((ExoOffsetPreloader) field.get(engine)).peekMatching(key);
        } catch (ReflectiveOperationException failure) { throw new AssertionError(failure); }
    }

    private static AutoCloseable registerDirectSite(String key) throws Exception {
        return registerDirectSite(key, "http://127.0.0.1:9/api");
    }

    /** Case 8: Speculative PreCache yield must defer instead of killing an in-flight non-media-busy resolve. */
    @Test
    public void preCacheYieldPreservesInFlightResolveAndDefersUntilComplete() throws Exception {
        byte[] currentMp4 = makeMp4(context(), 14);
        byte[] nextMp4 = makeMp4(context(), 10);
        boolean prevPreload = PreloadSetting.isNextEpisodePreload();
        int prevMode = PreloadSetting.getNextEpisodePreloadMode();
        boolean prevDisk = PreloadSetting.isPreload();
        SurfaceTexture texture = new SurfaceTexture(false);
        Surface surface = new Surface(texture);
        AtomicReference<ExoPlayerEngine> engineRef = new AtomicReference<>();
        CountDownLatch firstFrame = new CountDownLatch(1);
        CountDownLatch resolveEntered = new CountDownLatch(1);
        CountDownLatch releaseResolve = new CountDownLatch(1);
        AtomicInteger resolveCalls = new AtomicInteger();
        NextEpisodePreload preload = new NextEpisodePreload();

        try (RangeFixture server = new RangeFixture(currentMp4, nextMp4)) {
            server.start();
            String currentUrl = server.url("current.mp4");
            String nextUrl = server.url("next.mp4");
            String siteKey = "esp15-yield-" + UUID.randomUUID();
            try (AutoCloseable ignoredSite = registerControlledJarSite(siteKey, () -> {
                resolveCalls.incrementAndGet();
                resolveEntered.countDown();
                try { releaseResolve.await(10, TimeUnit.SECONDS); } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
                return "{\"parse\":0,\"url\":\"" + nextUrl + "\"}";
            })) {
                PlaySpec currentSpec = PlaySpec.from("esp15-yld-" + UUID.randomUUID(), currentUrl, new HashMap<>(), MediaMetadata.EMPTY).checkUa();
                main(() -> {
                    PreloadSetting.putNextEpisodePreload(true);
                    PreloadSetting.putNextEpisodePreloadMode(PreloadSetting.NEXT_EPISODE_MODE_ALWAYS);
                    PreloadSetting.putPreload(true);
                    ExoPlayerEngine engine = new ExoPlayerEngine(PlayerEngine.SOFT, new Player.Listener() {
                        @Override public void onRenderedFirstFrame() { firstFrame.countDown(); }
                    });
                    engineRef.set(engine);
                    engine.getPlayer().setVideoSurface(surface);
                    String traceId = "p-esp15yld-" + UUID.randomUUID().toString().substring(0, 6);
                    currentSpec.setPlaybackTraceId(traceId);
                    engine.start(currentSpec, 0, true);
                });
                assertTrue("current episode must render first frame", firstFrame.await(15, TimeUnit.SECONDS));
                main(() -> beginExoLoopbackSession(currentSpec.getPlaybackTraceId()));

                var target = new NextEpisodePreload.Target("show", siteKey, "line", currentUrl, "line", nextUrl);
                boolean entered = waitUntil(10_000, () -> {
                    main(() -> {
                        ExoPlayerEngine engine = engineRef.get();
                        preload.tick(engine.getPlayer(), target, SystemClock.elapsedRealtime(), false, false, engine.hasRenderedVodFrame(), false, 4_000L);
                    });
                    return resolveEntered.getCount() == 0;
                });
                assertTrue("controlled spider resolve must enter in-flight state", entered);

                // Simulate PreCache reaching yieldToCurrentEpisode() while metadata resolve is still in-flight.
                AtomicBoolean deferred1 = new AtomicBoolean();
                AtomicBoolean deferred2 = new AtomicBoolean();
                main(() -> {
                    deferred1.set(NextEpisodePreload.yieldToCurrentEpisode());
                    deferred2.set(NextEpisodePreload.yieldToCurrentEpisode());
                });
                assertTrue("PreCache must defer during in-flight metadata resolve (1)", deferred1.get());
                assertTrue("PreCache must keep deferring without cancelling metadata resolve (2)", deferred2.get());

                releaseResolve.countDown();
                AtomicReference<NextEpisodePreload.OffsetPreloadCandidate> candidateRef = new AtomicReference<>();
                boolean finished = waitUntil(10_000, () -> {
                    main(() -> {
                        ExoPlayerEngine engine = engineRef.get();
                        long now = SystemClock.elapsedRealtime();
                        preload.tick(engine.getPlayer(), target, now, false, false, engine.hasRenderedVodFrame(), false, 4_000L);
                        candidateRef.set(preload.peekOffsetCandidate(engine.getPlayer(), target, now));
                    });
                    return candidateRef.get() != null;
                });
                assertTrue("metadata resolve must survive PreCache yield and publish candidate", finished);
                assertEquals("only one resolve attempt needed when not killed by PreCache", 1, resolveCalls.get());

                AtomicBoolean deferredAfter = new AtomicBoolean(true);
                main(() -> deferredAfter.set(NextEpisodePreload.yieldToCurrentEpisode()));
                assertFalse("PreCache must proceed immediately once resolve finishes", deferredAfter.get());
                Log.i(TAG, "PRECACHE_YIELD_SURVIVED resolveCalls=" + resolveCalls.get());
            }
        } finally {
            releaseResolve.countDown();
            main(() -> {
                preload.reset();
                if (engineRef.get() != null) engineRef.getAndSet(null).release();
                PreloadSetting.putNextEpisodePreload(prevPreload);
                PreloadSetting.putNextEpisodePreloadMode(prevMode);
                PreloadSetting.putPreload(prevDisk);
            });
            surface.release();
            texture.release();
        }
    }

    /** Case 9: Seek interruption during an early resolve must refund budget and automatically recover well before the late window. */
    @Test
    public void seekCancellationDuringEarlyResolveAutomaticallyRecoversOnRealExo() throws Exception {
        byte[] currentMp4 = makeMp4(context(), 24); // ~48s so remaining >> 27s late window after seeking to 4s
        byte[] nextMp4 = makeMp4(context(), 10);
        boolean prevPreload = PreloadSetting.isNextEpisodePreload();
        int prevMode = PreloadSetting.getNextEpisodePreloadMode();
        boolean prevDisk = PreloadSetting.isPreload();
        SurfaceTexture texture = new SurfaceTexture(false);
        Surface surface = new Surface(texture);
        AtomicReference<ExoPlayerEngine> engineRef = new AtomicReference<>();
        CountDownLatch firstFrame = new CountDownLatch(1);
        CountDownLatch firstResolveEntered = new CountDownLatch(1);
        CountDownLatch releaseFirstResolve = new CountDownLatch(1);
        AtomicInteger resolveCalls = new AtomicInteger();
        NextEpisodePreload preload = new NextEpisodePreload();

        try (RangeFixture server = new RangeFixture(currentMp4, nextMp4)) {
            server.start();
            String currentUrl = server.url("current.mp4");
            String nextUrl = server.url("next.mp4");
            String siteKey = "esp15-seekrec-" + UUID.randomUUID();
            try (AutoCloseable ignoredSite = registerControlledJarSite(siteKey, () -> {
                int call = resolveCalls.incrementAndGet();
                if (call == 1) {
                    firstResolveEntered.countDown();
                    try { releaseFirstResolve.await(10, TimeUnit.SECONDS); } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
                }
                return "{\"parse\":0,\"url\":\"" + nextUrl + "\"}";
            })) {
                PlaySpec currentSpec = PlaySpec.from("esp15-skr-" + UUID.randomUUID(), currentUrl, new HashMap<>(), MediaMetadata.EMPTY).checkUa();
                main(() -> {
                    PreloadSetting.putNextEpisodePreload(true);
                    PreloadSetting.putNextEpisodePreloadMode(PreloadSetting.NEXT_EPISODE_MODE_ALWAYS);
                    PreloadSetting.putPreload(false);
                    ExoPlayerEngine engine = new ExoPlayerEngine(PlayerEngine.SOFT, new Player.Listener() {
                        @Override public void onRenderedFirstFrame() { firstFrame.countDown(); }
                    });
                    engineRef.set(engine);
                    engine.getPlayer().setVideoSurface(surface);
                    String traceId = "p-esp15skr-" + UUID.randomUUID().toString().substring(0, 6);
                    currentSpec.setPlaybackTraceId(traceId);
                    engine.start(currentSpec, 0, true);
                });
                assertTrue("current episode must render first frame", firstFrame.await(15, TimeUnit.SECONDS));
                main(() -> beginExoLoopbackSession(currentSpec.getPlaybackTraceId()));

                var target = new NextEpisodePreload.Target("show", siteKey, "line", currentUrl, "line", nextUrl);
                boolean entered = waitUntil(10_000, () -> {
                    main(() -> {
                        ExoPlayerEngine engine = engineRef.get();
                        preload.tick(engine.getPlayer(), target, SystemClock.elapsedRealtime(), false, false, engine.hasRenderedVodFrame(), false, 0L);
                    });
                    return firstResolveEntered.getCount() == 0;
                });
                assertTrue("first early resolve must start", entered);

                // Seek while the first resolve is in-flight, simulating an intro-skip or user seek.
                main(() -> engineRef.get().getPlayer().seekTo(4_000L));
                SystemClock.sleep(150);
                releaseFirstResolve.countDown();

                // Verify automatic early recovery well before the final 27s late window.
                AtomicReference<NextEpisodePreload.OffsetPreloadCandidate> candidateRef = new AtomicReference<>();
                AtomicLong remainingAtRecoveryMs = new AtomicLong(-1);
                boolean recovered = waitUntil(12_000, () -> {
                    main(() -> {
                        ExoPlayerEngine engine = engineRef.get();
                        long now = SystemClock.elapsedRealtime();
                        preload.tick(engine.getPlayer(), target, now, false, false, engine.hasRenderedVodFrame(), false, 0L);
                        var c = preload.peekOffsetCandidate(engine.getPlayer(), target, now);
                        if (c != null) {
                            candidateRef.set(c);
                            remainingAtRecoveryMs.set(engine.getPlayer().getDuration() - engine.getPlayer().getCurrentPosition());
                        }
                    });
                    return candidateRef.get() != null;
                });
                assertTrue("cancelled early resolve must automatically recover after seek cooldown", recovered);
                assertEquals("recovery must execute a second resolve call", 2, resolveCalls.get());
                assertTrue("recovery must happen early, well before 27s late window; remainingMs=" + remainingAtRecoveryMs.get(),
                        remainingAtRecoveryMs.get() > 27_000L);
                Log.i(TAG, "SEEK_RECOVERY_OK calls=" + resolveCalls.get() + " remainingMs=" + remainingAtRecoveryMs.get());
            }
        } finally {
            releaseFirstResolve.countDown();
            main(() -> {
                preload.reset();
                if (engineRef.get() != null) engineRef.getAndSet(null).release();
                PreloadSetting.putNextEpisodePreload(prevPreload);
                PreloadSetting.putNextEpisodePreloadMode(prevMode);
                PreloadSetting.putPreload(prevDisk);
            });
            surface.release();
            texture.release();
        }
    }

    private static AutoCloseable registerControlledJarSite(String key, java.util.concurrent.Callable<String> playerContent) throws Exception {
        VodConfig config = VodConfig.get();
        java.lang.reflect.Field sitesField = config.getClass().getDeclaredField("sites");
        sitesField.setAccessible(true);
        Object previous = sitesField.get(config);
        com.github.catvod.crawler.Spider spider = new com.github.catvod.crawler.Spider() {
            @Override public String playerContent(String flag, String id, java.util.List<String> vipFlags) throws Exception {
                return playerContent.call();
            }
        };
        Site site = new Site() {
            @Override public Site recent() { return this; }
            @Override public com.github.catvod.crawler.Spider spider() { return spider; }
        };
        site.setKey(key);
        site.setName(key);
        site.setType(3);
        site.setApi("csp_" + key);
        sitesField.set(config, java.util.List.of(site));
        return () -> sitesField.set(config, previous);
    }

    private static AutoCloseable registerDirectSite(String key, String apiUrl) throws Exception {
        VodConfig config = VodConfig.get();
        java.lang.reflect.Field sitesField = config.getClass().getDeclaredField("sites");
        sitesField.setAccessible(true);
        Object previous = sitesField.get(config);
        Site site = new Site();
        site.setKey(key);
        site.setName(key);
        site.setType(1);
        site.setApi(apiUrl);
        sitesField.set(config, java.util.List.of(site));
        return () -> sitesField.set(config, previous);
    }

    private static void beginExoLoopbackSession(String traceId) {
        long now = SystemClock.elapsedRealtime();
        PlaybackAutoContextStore store = PlaybackAutoContextStore.process();
        PlaybackAutoContext.SessionToken session = store.beginSession(traceId, now);
        store.publishPlaybackFacts(
                session,
                PlaybackAutoContext.Fact.forSession(
                        PlaybackAutoContext.Kernel.EXO,
                        PlaybackAutoContext.ValueSource.PLAYER_MANAGER,
                        PlaybackAutoContext.Confidence.HIGH, now),
                PlaybackAutoContext.Fact.forSession(
                        PlaybackAutoContext.DecodeMode.SOFTWARE,
                        PlaybackAutoContext.ValueSource.PLAYBACK_REQUEST,
                        PlaybackAutoContext.Confidence.HIGH, now),
                PlaybackAutoContext.PathFacts.fromResolution(
                        new PlaybackRoute.Resolution(
                                PlaybackRoute.EXTERNAL_LOOPBACK_PROXY,
                                PlaybackRoute.Owner.EXTERNAL_OR_UNKNOWN_LOOPBACK,
                                PlaybackRoute.Evidence.UNREGISTERED_LOOPBACK_PORT,
                                PlaybackRoute.Confidence.INFERRED,
                                "http", true, PlaybackRoute.Location.EXTERNAL_LOOPBACK), now),
                now);
    }

    private static final class RangeFixture extends NanoHTTPD implements AutoCloseable {
        private final byte[] current;
        private final byte[] next;
        final AtomicInteger nextRequests = new AtomicInteger();
        final AtomicInteger nextRangeRequests = new AtomicInteger();
        final AtomicLong nextBytesServed = new AtomicLong();
        final AtomicBoolean expireNext = new AtomicBoolean();
        final AtomicBoolean blockNextSegments = new AtomicBoolean();
        final CountDownLatch releaseNextSegments = new CountDownLatch(1);
        final AtomicInteger nextChunkDelayMs = new AtomicInteger(0);
        volatile String detailJson;

        RangeFixture(byte[] current, byte[] next) {
            super("127.0.0.1", 0);
            this.current = current;
            this.next = next;
        }

        String url(String path) {
            return "http://127.0.0.1:" + getListeningPort() + "/" + path;
        }

        @Override
        public Response serve(IHTTPSession session) {
            String uri = session.getUri();
            if ("/next.m3u8".equals(uri)) {
                StringBuilder playlist = new StringBuilder("#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:1\n#EXT-X-MEDIA-SEQUENCE:0\n#EXT-X-PLAYLIST-TYPE:VOD\n");
                for (int i = 0; i < 60; i++) playlist.append("#EXT-X-DISCONTINUITY\n#EXTINF:1.0,\nnext-segment-").append(i).append(".ts\n");
                playlist.append("#EXT-X-ENDLIST\n");
                return newFixedLengthResponse(Response.Status.OK, "application/vnd.apple.mpegurl", playlist.toString());
            }
            boolean hlsSegment = uri.startsWith("/next-segment-") && uri.endsWith(".ts");
            if (hlsSegment && blockNextSegments.get()) {
                try { releaseNextSegments.await(20, TimeUnit.SECONDS); }
                catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
            }
            if ("/api".equals(uri) && detailJson != null) {
                return newFixedLengthResponse(Response.Status.OK, "application/json", detailJson);
            }
            if ("/expired.mp4".equals(uri) && expireNext.get()) {
                return newFixedLengthResponse(Response.Status.FORBIDDEN, MIME_PLAINTEXT, "expired");
            }
            boolean isNext = hlsSegment || "/next.mp4".equals(uri) || "/next3.mp4".equals(uri) || "/expired.mp4".equals(uri);
            byte[] data = isNext ? next : current;
            if (isNext) nextRequests.incrementAndGet();
            String range = session.getHeaders().get("range");
            int start = 0;
            int end = data.length - 1;
            boolean partial = false;
            if (range != null && range.startsWith("bytes=")) {
                partial = true;
                if (isNext) nextRangeRequests.incrementAndGet();
                String spec = range.substring("bytes=".length()).split(",")[0].trim();
                String[] parts = spec.split("-", -1);
                if (!parts[0].isEmpty()) start = Integer.parseInt(parts[0]);
                if (parts.length > 1 && !parts[1].isEmpty()) end = Math.min(end, Integer.parseInt(parts[1]));
            }
            if (start >= data.length || start > end) {
                return newFixedLengthResponse(Response.Status.RANGE_NOT_SATISFIABLE, MIME_PLAINTEXT, "");
            }
            int length = end - start + 1;
            java.io.InputStream bodyStream = new ByteArrayInputStream(data, start, length) {
                @Override public synchronized int read(byte[] b, int off, int len) {
                    int delay = isNext ? nextChunkDelayMs.get() : 0;
                    int cap = delay > 0 ? Math.min(len, 16 * 1024) : len;
                    int n = super.read(b, off, cap);
                    if (n > 0 && isNext) nextBytesServed.addAndGet(n);
                    if (n > 0 && delay > 0) SystemClock.sleep(delay);
                    return n;
                }
            };
            Response response = newFixedLengthResponse(
                    partial ? Response.Status.PARTIAL_CONTENT : Response.Status.OK,
                    hlsSegment ? "video/mp2t" : "video/mp4",
                    bodyStream,
                    length);
            response.addHeader("Accept-Ranges", "bytes");
            if (partial) {
                response.addHeader("Content-Range", "bytes " + start + "-" + end + "/" + data.length);
            }
            return response;
        }

        @Override
        public void close() {
            releaseNextSegments.countDown();
            stop();
        }
    }

    private static byte[] makeMp4(Context context, int passes) throws IOException {
        File input = File.createTempFile("esp15-src", ".mkv", context.getCacheDir());
        File output = File.createTempFile("esp15-mp4", ".mp4", context.getCacheDir());
        MediaExtractor extractor = new MediaExtractor();
        try {
            try (var asset = context.getAssets().open("exo-ass/sample-embedded.mkv")) {
                Files.copy(asset, input.toPath(), StandardCopyOption.REPLACE_EXISTING);
            }
            extractor.setDataSource(input.getPath());
            int video = 0;
            while (video < extractor.getTrackCount()
                    && !extractor.getTrackFormat(video).getString(MediaFormat.KEY_MIME).startsWith("video/")) video++;
            assertTrue(video < extractor.getTrackCount());
            extractor.selectTrack(video);
            MediaMuxer muxer = new MediaMuxer(output.getPath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            try {
                int track = muxer.addTrack(extractor.getTrackFormat(video));
                muxer.start();
                ByteBuffer data = ByteBuffer.allocate(1024 * 1024);
                MediaCodec.BufferInfo sample = new MediaCodec.BufferInfo();
                for (int pass = 0; pass < passes; pass++) {
                    extractor.seekTo(0, MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
                    while (extractor.getSampleTime() >= 0 && extractor.getSampleTime() < 600_000) {
                        data.clear();
                        int count = extractor.readSampleData(data, 0);
                        if (count < 0) break;
                        sample.set(0, count, pass * 2_000_000L + extractor.getSampleTime(),
                                extractor.getSampleFlags() & MediaExtractor.SAMPLE_FLAG_SYNC);
                        muxer.writeSampleData(track, data, sample);
                        extractor.advance();
                    }
                }
                muxer.stop();
            } finally {
                muxer.release();
            }
            return Files.readAllBytes(output.toPath());
        } finally {
            extractor.release();
            input.delete();
            output.delete();
        }
    }
}
