package com.fongmi.android.tv.player.exo;

import androidx.media3.common.C;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Timeline;
import androidx.media3.exoplayer.DefaultLoadControl;
import androidx.media3.exoplayer.LoadControl;
import androidx.media3.exoplayer.analytics.PlayerId;
import androidx.media3.exoplayer.source.MediaSource;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class ExoOffsetPreloaderTest {
    @Test public void sameSubtitleUrlWithChangedConfigurationCannotReuseTheOldSource() {
        String media = "https://media/video.mp4";
        String subUrl = "https://media/subtitle";
        var originalSub = com.fongmi.android.tv.bean.Sub.from("First", subUrl, "en", "text/vtt");
        var originalResult = new com.fongmi.android.tv.bean.Result();
        originalResult.setUrl(media);
        originalResult.setSubs(new java.util.ArrayList<>(java.util.List.of(originalSub)));
        var original = com.fongmi.android.tv.player.engine.PlaySpec.from(originalResult, "show", androidx.media3.common.MediaMetadata.EMPTY);
        var slot = new ExoOffsetPreloader.Slot("target", "episode", original, null, null, null, 6_000, 10_000, 1_000, false);
        for (String[] values : new String[][]{{"First", "en", "text/vtt"}, {"First", "en", "application/x-subrip"},
                {"First", "zh", "text/vtt"}, {"Second", "en", "text/vtt"}}) {
            var sub = com.fongmi.android.tv.bean.Sub.from(values[0], subUrl, values[1], values[2]);
            var result = new com.fongmi.android.tv.bean.Result();
            result.setUrl(media);
            result.setSubs(new java.util.ArrayList<>(java.util.List.of(sub)));
            var next = com.fongmi.android.tv.player.engine.PlaySpec.from(result, "show", androidx.media3.common.MediaMetadata.EMPTY);
            boolean identical = values[0].equals("First") && values[1].equals("en") && values[2].equals("text/vtt");
            assertEquals("compare actual MIME/language/label despite identical URL", identical,
                    ExoOffsetPreloader.sameMediaInput(slot, "episode", next, 10_000, false));
            sub.setFlag(androidx.media3.common.C.SELECTION_FLAG_DEFAULT);
            assertFalse("same URL with new selection flags changes source",
                    ExoOffsetPreloader.sameMediaInput(slot, "episode", next, 10_000, false));
        }
    }

    @Test public void sameUrlRefreshRequiresIdenticalSourceInputs() {
        var first = com.fongmi.android.tv.player.engine.PlaySpec.from("show", "https://media/a",
                java.util.Map.of("Authorization", "first"), androidx.media3.common.MediaMetadata.EMPTY);
        first.setFormat("video/mp2t");
        var slot = new ExoOffsetPreloader.Slot("target", "episode", first, null, null, null, 6_000, 10_000, 1_000, false);
        var refreshed = com.fongmi.android.tv.player.engine.PlaySpec.from("show", "https://media/a",
                java.util.Map.of("Authorization", "first"), androidx.media3.common.MediaMetadata.EMPTY);
        refreshed.setFormat("video/mp2t");
        assertTrue(ExoOffsetPreloader.sameMediaInput(slot, "episode", refreshed, 10_000, false));
        assertFalse("different episode is not the same resource", ExoOffsetPreloader.sameMediaInput(slot, "other", refreshed, 10_000, false));
        assertFalse("different target must be rebuilt", ExoOffsetPreloader.sameMediaInput(slot, "episode", refreshed, 5_000, false));
        assertFalse("proxy status cannot be silently changed", ExoOffsetPreloader.sameMediaInput(slot, "episode", refreshed, 10_000, true));
        refreshed.setHeaders(java.util.Map.of("Authorization", "second"));
        assertFalse("authorization refresh may change the resource", ExoOffsetPreloader.sameMediaInput(slot, "episode", refreshed, 10_000, false));
        refreshed.setHeaders(java.util.Map.of("Authorization", "first"));
        refreshed.setFormat("application/x-mpegURL");
        assertFalse("different container requires a new source", ExoOffsetPreloader.sameMediaInput(slot, "episode", refreshed, 10_000, false));
    }

    @Test public void refreshingTheSameMediaDoesNotDiscardItsBufferedPeriod() {
        assertTrue("a newer resolution of the same URL is not a different MediaPeriod",
                ExoOffsetPreloader.shouldReuseExistingSlot("https://media/same.m3u8", "https://media/same.m3u8",
                        1_000, 31_000, 132_000, 132_000));
        assertFalse("a changed signed URL must not inherit the old buffered period",
                ExoOffsetPreloader.shouldReuseExistingSlot("https://media/a.m3u8?token=old", "https://media/a.m3u8?token=new",
                        1_000, 31_000, 132_000, 132_000));
    }

    @Test public void offsetReuseRequiresTheExactMediaPeriodStart() {
        assertTrue(ExoOffsetPreloader.shouldReuseExistingSlot("https://media/a", "https://media/a", 1000, 1000, 90000, 90000));
        assertFalse("even a 1ms offset change needs a different MediaPeriod", ExoOffsetPreloader.shouldReuseExistingSlot("https://media/a", "https://media/a", 1000, 1000, 90000, 90001));
        assertFalse(ExoOffsetPreloader.shouldReuseExistingSlot("https://media/a", "https://media/b", 1000, 1000, 90000, 90000));
    }
    @Test public void tenSecondBufferStopsLoadingOnlyAtItsTarget() {
        assertFalse(ExoOffsetPreloader.hasReachedBufferTarget(9999999, 10000000));
        assertTrue(ExoOffsetPreloader.hasReachedBufferTarget(10000000, 10000000));
        assertTrue(ExoOffsetPreloader.hasReachedBufferTarget(11200000, 10000000));
        assertFalse(ExoOffsetPreloader.hasReachedBufferTarget(10000000, 0));
    }
    @Test public void requestedPreloadCannotGrowPastTenSeconds() {
        assertEquals(10000, ExoOffsetPreloader.normalizeTargetMs(120000));
        assertEquals(10000, ExoOffsetPreloader.normalizeTargetMs(Long.MAX_VALUE));
        assertEquals(10000, ExoOffsetPreloader.normalizeTargetMs(-1));
        assertEquals(5000, ExoOffsetPreloader.normalizeTargetMs(1));
    }
    @Test public void decoderFailuresMustNotTriggerUrlRefresh() {
        assertFalse(ExoOffsetPreloader.isRecoverableOffsetPreloadError(new PlaybackException("codec", null, PlaybackException.ERROR_CODE_DECODING_FAILED)));
        assertTrue(ExoOffsetPreloader.isRecoverableOffsetPreloadError(new PlaybackException("expired URL", null, PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS)));
    }
    @Test public void openingOffsetClampsToEpisodeDurationAndTargetStopsAtTenSeconds() {
        assertEquals(0, NextEpisodePreload.offsetStartMs(0, 2_724_970));
        assertEquals(91_644, NextEpisodePreload.offsetStartMs(91_644, 2_724_970));
        assertEquals(99_999, NextEpisodePreload.offsetStartMs(150_000, 100_000));
        assertEquals(10_000, NextEpisodePreload.offsetTargetMs(2_724_970, 91_644));
        assertEquals(10_000, NextEpisodePreload.offsetTargetMs(272_000, 262_000));
        assertEquals(8_356, NextEpisodePreload.offsetTargetMs(100_000, 91_644));
        assertEquals(0, NextEpisodePreload.offsetTargetMs(100_000, 100_000));
    }
    @Test public void endingSkipCutoverBoundaryTriggersOnlyAfterEndingOffset() {
        assertFalse(NextEpisodePreload.shouldAdvanceBeforeDurationEnd(2_579_000, 2_724_970, 145_000));
        assertTrue(NextEpisodePreload.shouldAdvanceBeforeDurationEnd(2_579_970, 2_724_970, 145_000));
        assertTrue(NextEpisodePreload.shouldAdvanceBeforeDurationEnd(2_580_000, 2_724_970, 145_000));
    }
    @Test public void openingBeyondFiftySecondsAllowedByPreloadLoadControl() {
        ExoOffsetPreloader.OffsetPreloadLoadControl wrapped =
                (ExoOffsetPreloader.OffsetPreloadLoadControl) ExoOffsetPreloader.withBoundedOffsetPreloading(new DefaultLoadControl());
        wrapped.beginOffsetWindow(91_600_000L, 10_000_000L);
        wrapped.onPrepared(PlayerId.PRELOAD);
        LoadControl.Parameters atOffset = new LoadControl.Parameters(
                PlayerId.PRELOAD, Timeline.EMPTY, new MediaSource.MediaPeriodId(new Object()),
                0L, 91_600_000L, 1f, false, false, C.TIME_UNSET, C.TIME_UNSET);
        assertTrue("PRELOAD must continue loading at 91.6s opening offset (> 50s DefaultLoadControl maxBufferMs)",
                wrapped.shouldContinueLoading(atOffset));
        LoadControl.Parameters atTarget = new LoadControl.Parameters(
                PlayerId.PRELOAD, Timeline.EMPTY, new MediaSource.MediaPeriodId(new Object()),
                0L, 101_600_000L, 1f, false, false, C.TIME_UNSET, C.TIME_UNSET);
        assertFalse("PRELOAD must stop after exactly 10s relative to 91.6s offset",
                wrapped.shouldContinueLoading(atTarget));
        wrapped.endOffsetWindow();
        wrapped.onReleased(PlayerId.PRELOAD);
    }
    @Test public void preloadWindowWorksForSixtyAndNinetyOneSecondOpeningOffsets() {
        assertFalse(ExoOffsetPreloader.withinOpeningOffsetPreloadWindow(60_000, 9_999_000, 10_000_000, false));
        assertTrue(ExoOffsetPreloader.withinOpeningOffsetPreloadWindow(60_000, 10_000_000, 10_000_000, false));
        assertTrue(ExoOffsetPreloader.withinOpeningOffsetPreloadWindow(91_644, 10_000_000, 10_000_000, false));
        assertFalse(ExoOffsetPreloader.withinOpeningOffsetPreloadWindow(-1, 10_000_000, 10_000_000, false));
    }
    @Test public void completeSourceBeforeTenSecondsIsReadyWithoutClaimingTenSecondsBuffered() {
        assertTrue(ExoOffsetPreloader.isPreloadBufferTargetSatisfied(0, 10_000_000, true));
        assertFalse(ExoOffsetPreloader.isPreloadBufferTargetSatisfied(0, 10_000_000, false));
    }
    @Test public void offsetPreloadMustYieldAtSixtyFourMegabytesOrMemoryPressure() {
        assertTrue(ExoOffsetPreloader.shouldContinuePreloadBytes(63_999_999, 64_000_000, false));
        assertFalse(ExoOffsetPreloader.shouldContinuePreloadBytes(64_000_000, 64_000_000, false));
        assertFalse(ExoOffsetPreloader.shouldContinuePreloadBytes(100, 64_000_000, true));
    }
    @Test public void selectedBitrateBoundsByteBudgetNearTenSeconds() {
        assertEquals(512 * 1024, ExoOffsetPreloader.estimatedOffsetPreloadByteBudget(100_000, 10_000_000));
        assertEquals(18_750_000, ExoOffsetPreloader.estimatedOffsetPreloadByteBudget(12_000_000, 10_000_000));
        assertEquals(2 * 1024 * 1024, ExoOffsetPreloader.estimatedOffsetPreloadByteBudget(0, 10_000_000));
        assertEquals(64 * 1024 * 1024, ExoOffsetPreloader.estimatedOffsetPreloadByteBudget(1_000_000_000, 10_000_000));
    }
    @Test public void unboundedUnknownPreloadDoesNotGrowPastTwoMegabytes() {
        assertEquals(2 * 1024 * 1024, ExoOffsetPreloader.estimatedOffsetPreloadByteBudget(-1, 10_000_000));
    }

    @Test public void foregroundHeartbeatRenewsLeaseButMissingHeartbeatExpires() {
        long admitted = ExoOffsetPreloader.nextAdmissionAt(false, true, 0, 1_000);
        assertEquals(1_000, admitted);
        long heartbeat = ExoOffsetPreloader.nextAdmissionAt(true, true, admitted, 8_000);
        assertEquals("a fresh foreground heartbeat must renew the five-second lease", 8_000, heartbeat);
        assertFalse(ExoOffsetPreloader.isAdmissionFresh(true, admitted, 6_001, 5_000));
        assertTrue(ExoOffsetPreloader.isAdmissionFresh(true, heartbeat, 12_999, 5_000));
        assertFalse(ExoOffsetPreloader.isAdmissionFresh(true, heartbeat, 13_001, 5_000));
        assertEquals(0, ExoOffsetPreloader.nextAdmissionAt(true, false, heartbeat, 14_000));
        assertEquals(10_000, ExoOffsetPreloader.nextAdmissionAt(false, true, 0, 10_000));
    }

    @Test public void missingHeartbeatReleasesUnfinishedSlotTrafficAndLoadWindow() {
        var store = new com.fongmi.android.tv.player.PlaybackAutoContextStore();
        var session = ExoThroughputCoordinatorTest.beginExoSession(store, "p-offsetexpiry-1", 0);
        var traffic = new ExoPreloadTrafficCoordinator(store);
        var lease = traffic.acquire(session, ExoPreloadTrafficCoordinator.Source.MEDIA3);
        assertTrue(lease.active());
        var control = (ExoOffsetPreloader.OffsetPreloadLoadControl)
                ExoOffsetPreloader.withBoundedOffsetPreloading(new DefaultLoadControl());
        control.beginOffsetWindow(0, 10_000_000);
        var player = (androidx.media3.exoplayer.ExoPlayer) java.lang.reflect.Proxy.newProxyInstance(
                androidx.media3.exoplayer.ExoPlayer.class.getClassLoader(),
                new java.lang.Class<?>[]{androidx.media3.exoplayer.ExoPlayer.class},
                (proxy, method, args) -> {
                    if (method.getName().equals("getPlaybackLooper")) return android.os.Looper.getMainLooper();
                    throw new AssertionError(method.getName());
                });
        var preloader = new ExoOffsetPreloader(player, control, null, null);
        var slot = new ExoOffsetPreloader.Slot("target", "media", null, null, null, null, 0, 10_000, 1, false);
        org.robolectric.util.ReflectionHelpers.setField(slot, "traffic", lease);
        org.robolectric.util.ReflectionHelpers.setField(preloader, "currentSlot", slot);
        preloader.setLoadingAllowed(true);
        org.robolectric.shadows.ShadowLooper.shadowMainLooper().idleFor(java.time.Duration.ofMillis(4_000));
        preloader.setLoadingAllowed(true);
        org.robolectric.shadows.ShadowLooper.shadowMainLooper().idleFor(java.time.Duration.ofMillis(4_000));
        assertTrue("foreground heartbeats sustain an offset preload longer than five seconds", lease.active());
        assertNotNull(org.robolectric.util.ReflectionHelpers.getField(preloader, "currentSlot"));
        org.robolectric.shadows.ShadowLooper.shadowMainLooper().idleFor(java.time.Duration.ofMillis(1_001));
        assertNull(org.robolectric.util.ReflectionHelpers.getField(preloader, "currentSlot"));
        assertFalse("expiry must release the MEDIA3 traffic lease", lease.active());
        assertFalse(traffic.isActive(session));
        assertFalse((Boolean) org.robolectric.util.ReflectionHelpers.getField(control, "windowActive"));
    }

    @Test public void stuckJarResolverTimesOutAndDoesNotBlockOrOverlapPreloadWorker() throws Exception {
        java.util.concurrent.CountDownLatch entered = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch release = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch finished = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.atomic.AtomicInteger calls = new java.util.concurrent.atomic.AtomicInteger();
        java.util.concurrent.atomic.AtomicReference<Thread> resolver = new java.util.concurrent.atomic.AtomicReference<>();
        String result = com.fongmi.android.tv.api.SiteApi.resolveJarPlayerContentForPreload(() -> {
            calls.incrementAndGet();
            resolver.set(Thread.currentThread());
            entered.countDown();
            while (true) {
                try { if (release.await(1, java.util.concurrent.TimeUnit.SECONDS)) break; }
                catch (InterruptedException ignored) { }
            }
            finished.countDown();
            return "first";
        }, () -> false, 50);
        assertNull("a stuck plugin resolve must return to the serial preload worker by its deadline", result);
        assertTrue("the daemon resolver must have entered the controlled blocking plugin",
                entered.await(1, java.util.concurrent.TimeUnit.SECONDS));
        assertNull("a timed-out plugin still owns the single-flight gate until it really returns",
                com.fongmi.android.tv.api.SiteApi.resolveJarPlayerContentForPreload(() -> { calls.incrementAndGet(); return "overlap"; }, () -> false, 500));
        assertEquals("no concurrent call may enter the same plugin while the first is stuck", 1, calls.get());
        release.countDown();
        assertTrue(finished.await(1, java.util.concurrent.TimeUnit.SECONDS));
        resolver.get().join(1_000);
        assertFalse(resolver.get().isAlive());
        assertEquals("retry is allowed only after the prior plugin call exits", "retry",
                com.fongmi.android.tv.api.SiteApi.resolveJarPlayerContentForPreload(() -> "retry", () -> false, 500));
    }

    @Test public void canceledJarResolverReturnsWithoutWaitingForPlugin() throws Exception {
        java.util.concurrent.CountDownLatch entered = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch release = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch finished = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.atomic.AtomicBoolean canceled = new java.util.concurrent.atomic.AtomicBoolean();
        java.util.concurrent.atomic.AtomicReference<String> result = new java.util.concurrent.atomic.AtomicReference<>("pending");
        Thread caller = new Thread(() -> result.set(com.fongmi.android.tv.api.SiteApi.resolveJarPlayerContentForPreload(() -> {
            entered.countDown();
            while (true) {
                try { if (release.await(1, java.util.concurrent.TimeUnit.SECONDS)) break; }
                catch (InterruptedException ignored) { }
            }
            finished.countDown();
            return "late";
        }, canceled::get, 5_000)));
        caller.start();
        assertTrue(entered.await(1, java.util.concurrent.TimeUnit.SECONDS));
        canceled.set(true);
        caller.join(1_000);
        assertFalse("worker-side cancellation must not wait for uncooperative plugin code", caller.isAlive());
        assertNull(result.get());
        release.countDown();
        assertTrue(finished.await(1, java.util.concurrent.TimeUnit.SECONDS));
    }

    @Test public void fakeLowDeclaredBitrateIsRaisedByResolutionAndObservedForegroundBitrate() {
        // 1920x800 HLS declaring 800kbps must not cap 10s preload at 1.25MB (real 2.7Mbps needs ~4.2MB+).
        int effective = ExoOffsetPreloader.effectivePreloadBitrateBitsPerSecond(800_000, 1920, 800, 2_700_000L);
        assertTrue("1080p floor + observed bitrate must override fake 800kbps; actual=" + effective, effective >= 3_500_000);
        int budget = ExoOffsetPreloader.estimatedOffsetPreloadByteBudget(effective, 10_000_000L);
        assertTrue("10s byte budget must comfortably hold >= 4MB for real 1080p HLS; actual=" + budget, budget >= 4 * 1024 * 1024);
        // 4K stream gets a higher floor while never exceeding 64MB cap.
        int uhd = ExoOffsetPreloader.effectivePreloadBitrateBitsPerSecond(800_000, 3840, 2160, 0L);
        assertTrue("4K floor must be >= 10Mbps; actual=" + uhd, uhd >= 10_000_000);
        // Audio-only or tiny stream with no observed bitrate preserves the declared bitrate.
        assertEquals(128_000, ExoOffsetPreloader.effectivePreloadBitrateBitsPerSecond(128_000, 0, 0, 0L));
        // Observed bitrate higher than floor wins.
        assertEquals(8_000_000, ExoOffsetPreloader.effectivePreloadBitrateBitsPerSecond(800_000, 1920, 1080, 8_000_000L));
    }

    @Test public void handoffFastStartBypassesColdStartThresholdOnceWithoutWeakeningRebuffer() {
        // Delegate simulates AutoLoadControl requiring 8000ms start buffer and 15000ms rebuffer.
        LoadControl strictForeground = new DefaultLoadControl.Builder()
                .setBufferDurationsMs(15_000, 50_000, 8_000, 15_000).build();
        var wrapped = (ExoOffsetPreloader.OffsetPreloadLoadControl)
                ExoOffsetPreloader.withBoundedOffsetPreloading(strictForeground);
        wrapped.onPrepared(PlayerId.UNSET);
        Timeline timeline = new androidx.media3.exoplayer.source.SinglePeriodTimeline(
                60_000_000L, true, false, false, null, androidx.media3.common.MediaItem.EMPTY);
        Object uid = timeline.getUidOfPeriod(0);
        LoadControl.Parameters startupWith3s = new LoadControl.Parameters(
                PlayerId.UNSET, timeline, new MediaSource.MediaPeriodId(uid),
                0L, 3_000_000L, 1f, true, false, C.TIME_UNSET, C.TIME_UNSET);
        LoadControl.Parameters rebufferWith3s = new LoadControl.Parameters(
                PlayerId.UNSET, timeline, new MediaSource.MediaPeriodId(uid),
                0L, 3_000_000L, 1f, true, true, C.TIME_UNSET, C.TIME_UNSET);
        assertFalse("cold start without handoff fast-start obeys 8s threshold", wrapped.shouldStartPlayback(startupWith3s));
        wrapped.armHandoffFastStart(3_000L, false);
        assertTrue("preloaded handoff starts immediately with >=1.5s buffered", wrapped.shouldStartPlayback(startupWith3s));
        assertFalse("one-shot fast-start clears after releasing playback", wrapped.shouldStartPlayback(startupWith3s));
        wrapped.armHandoffFastStart(3_000L, false);
        assertFalse("mid-playback rebuffering never uses handoff fast-start", wrapped.shouldStartPlayback(rebufferWith3s));
        wrapped.onReleased(PlayerId.UNSET);
    }
}
