package com.fongmi.android.tv.player.exo;

import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.exoplayer.analytics.PlayerId;
import androidx.media3.exoplayer.trackselection.ExoTrackSelection;
import androidx.media3.exoplayer.upstream.DefaultAllocator;

import com.fongmi.android.tv.player.PlaybackAutoContext;
import com.fongmi.android.tv.player.PlaybackAutoContextStore;
import com.fongmi.android.tv.player.PlaybackMemoryCoordinator;

import org.junit.Test;

import java.lang.reflect.Proxy;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner.class)
@org.robolectric.annotation.Config(sdk = 28, application = AutoTargetLoadControlTest.TestApp.class)
public class AutoTargetLoadControlTest {
    public static class TestApp extends com.fongmi.android.tv.App {
        @Override public void onCreate() { com.github.catvod.Init.set(this); }
    }


    @Test
    public void selectedAudioAndVideoFormatsAreCombined() {
        Format video = new Format.Builder()
                .setAverageBitrate(20_000_000)
                .setPeakBitrate(30_000_000)
                .build();
        Format audio = new Format.Builder()
                .setAverageBitrate(192_000)
                .setPeakBitrate(256_000)
                .build();

        ExoTargetBufferPolicy.MediaDemand demand = AutoTargetLoadControl.resolveMediaDemand(
                new ExoTrackSelection[]{selection(video), selection(audio)},
                ObservedMediaBitrateEstimator.Estimate.unknown());

        assertEquals(20_192_000L, demand.averageBitsPerSecond());
        assertEquals(30_256_000L, demand.burstBitsPerSecond());
        assertEquals(ExoTargetBufferPolicy.DemandSource.SELECTED_TRACK, demand.averageSource());
        assertEquals(PlaybackAutoContext.Confidence.MEDIUM, demand.averageConfidence());
    }

    @Test
    public void reliableEstimatorAverageAndBurstTakePriority() {
        Format selected = new Format.Builder()
                .setAverageBitrate(8_000_000)
                .setPeakBitrate(10_000_000)
                .build();
        ObservedMediaBitrateEstimator.Estimate estimate = estimate(
                20_000_000L,
                ObservedMediaBitrateEstimator.Source.CONTENT_LENGTH,
                ObservedMediaBitrateEstimator.Confidence.HIGH,
                50_000_000L,
                ObservedMediaBitrateEstimator.Source.OBSERVED_LOAD,
                ObservedMediaBitrateEstimator.Confidence.HIGH);

        ExoTargetBufferPolicy.MediaDemand demand = AutoTargetLoadControl.resolveMediaDemand(
                new ExoTrackSelection[]{selection(selected)},
                estimate);

        assertEquals(20_000_000L, demand.averageBitsPerSecond());
        assertEquals(50_000_000L, demand.burstBitsPerSecond());
        assertEquals(ExoTargetBufferPolicy.DemandSource.CONTENT_LENGTH, demand.averageSource());
        assertEquals(ExoTargetBufferPolicy.DemandSource.OBSERVED_LOAD, demand.burstSource());
    }

    @Test
    public void lowConfidenceEstimatorCannotOverrideSelectedTrack() {
        Format selected = new Format.Builder()
                .setAverageBitrate(8_000_000)
                .setPeakBitrate(10_000_000)
                .build();
        ObservedMediaBitrateEstimator.Estimate estimate = estimate(
                200_000_000L,
                ObservedMediaBitrateEstimator.Source.OBSERVED_LOAD,
                ObservedMediaBitrateEstimator.Confidence.LOW,
                400_000_000L,
                ObservedMediaBitrateEstimator.Source.OBSERVED_LOAD,
                ObservedMediaBitrateEstimator.Confidence.LOW);

        ExoTargetBufferPolicy.MediaDemand demand = AutoTargetLoadControl.resolveMediaDemand(
                new ExoTrackSelection[]{selection(selected)},
                estimate);

        assertEquals(8_000_000L, demand.averageBitsPerSecond());
        assertEquals(10_000_000L, demand.burstBitsPerSecond());
        assertEquals(ExoTargetBufferPolicy.DemandSource.SELECTED_TRACK, demand.averageSource());
        assertEquals(ExoTargetBufferPolicy.DemandSource.SELECTED_TRACK, demand.burstSource());
    }

    @Test
    public void unknownSelectionsStayUnknown() {
        ExoTargetBufferPolicy.MediaDemand demand = AutoTargetLoadControl.resolveMediaDemand(
                new ExoTrackSelection[]{null, selection(new Format.Builder().build())},
                ObservedMediaBitrateEstimator.Estimate.unknown());

        assertEquals(0, demand.averageBitsPerSecond());
        assertEquals(0, demand.burstBitsPerSecond());
        assertEquals(ExoTargetBufferPolicy.DemandSource.UNKNOWN, demand.averageSource());
    }

    @Test
    public void actualAdaptiveFormatSwitchChangesOngoingMediaDemand() {
        Format lowVideo = new Format.Builder()
                .setAverageBitrate(4_000_000)
                .setPeakBitrate(5_000_000)
                .build();
        Format highVideo = new Format.Builder()
                .setAverageBitrate(20_000_000)
                .setPeakBitrate(30_000_000)
                .build();
        Format audio = new Format.Builder()
                .setAverageBitrate(192_000)
                .setPeakBitrate(256_000)
                .build();

        ExoTargetBufferPolicy.MediaDemand low = AutoTargetLoadControl.resolveMediaDemand(
                lowVideo, audio, ObservedMediaBitrateEstimator.Estimate.unknown());
        ExoTargetBufferPolicy.MediaDemand high = AutoTargetLoadControl.resolveMediaDemand(
                highVideo, audio, ObservedMediaBitrateEstimator.Estimate.unknown());

        assertEquals(4_192_000L, low.averageBitsPerSecond());
        assertEquals(20_192_000L, high.averageBitsPerSecond());
        assertTrue(high.burstBitsPerSecond() > low.burstBitsPerSecond());
    }

    @Test
    public void memoryListenerClosesOnStopAndRebindsOnPrepare() {
        PlaybackAutoContextStore store = new PlaybackAutoContextStore();
        PlaybackMemoryCoordinator memory = new PlaybackMemoryCoordinator(store);
        ExoMemoryPressureCoordinator pressure = new ExoMemoryPressureCoordinator(store, memory);
        AutoTargetLoadControl loadControl = loadControl(store, pressure);
        PlayerId playerId = new PlayerId("main");

        loadControl.onPrepared(playerId);
        assertEquals(1, pressure.listenerCount());
        loadControl.onStopped(playerId);
        assertEquals(0, pressure.listenerCount());

        loadControl.onPrepared(playerId);
        assertEquals(1, pressure.listenerCount());
        loadControl.onReleased(playerId);
        assertEquals(0, pressure.listenerCount());
        pressure.close();
    }

    @Test
    public void pressureAtTrackSelectionDoesNotReplaceRecoveryBaseline() {
        PlaybackAutoContextStore store = new PlaybackAutoContextStore();
        PlaybackMemoryCoordinator memory = new PlaybackMemoryCoordinator(store);
        ExoMemoryPressureCoordinator pressure = new ExoMemoryPressureCoordinator(store, memory);
        AutoTargetLoadControl loadControl = loadControl(store, pressure);
        ExoTrackSelection[] selections = {
                selection(new Format.Builder()
                        .setAverageBitrate(20_000_000)
                        .setPeakBitrate(20_000_000)
                        .build())};

        ExoTargetBufferPolicy.Decision observed = loadControl.calculateDecision(
                selections,
                ObservedMediaBitrateEstimator.Estimate.unknown(),
                criticalDevice(),
                100);
        ExoTargetBufferPolicy.Decision baseline = loadControl.calculateBaselineDecision(
                selections,
                ObservedMediaBitrateEstimator.Estimate.unknown(),
                100);

        assertEquals(mib(16), observed.targetBytes());
        assertEquals(mib(96), baseline.targetBytes());
        pressure.close();
    }

    @Test
    public void shortTailContinuesBeyondDefaultWindowWithoutIncreasingBytes() {
        assertTrue(tailAllowed(true, true, true, true, true, true, true,
                PlaybackAutoContext.Protocol.PROGRESSIVE_HTTP, 120_000, 10_000, 65_000, 10, 100));
    }

    @Test
    public void shortTailStopsAtByteCeilingOrMemoryPressure() {
        org.junit.Assert.assertFalse(tailAllowed(true, true, true, true, true, true, true,
                PlaybackAutoContext.Protocol.PROGRESSIVE_HTTP, 120_000, 10_000, 65_000, 100, 100));
        org.junit.Assert.assertFalse(tailAllowed(true, true, true, true, true, true, false,
                PlaybackAutoContext.Protocol.PROGRESSIVE_HTTP, 120_000, 10_000, 65_000, 10, 100));
    }

    @Test
    public void shortTailRequiresAutomaticModesPermitPlayingFrameAndCurrentIdentity() {
        for (int denied = 0; denied < 6; denied++) {
            boolean[] gates = {true, true, true, true, true, true};
            gates[denied] = false;
            org.junit.Assert.assertFalse(tailAllowed(gates[0], gates[1], gates[2],
                    gates[3], gates[4], gates[5], true,
                    PlaybackAutoContext.Protocol.PROGRESSIVE_HTTP, 120_000, 10_000, 65_000, 10, 100));
        }
    }

    @Test
    public void shortTailRejectsUnknownSegmentedLongAndCompleteItems() {
        for (var protocol : new PlaybackAutoContext.Protocol[]{PlaybackAutoContext.Protocol.UNKNOWN,
                PlaybackAutoContext.Protocol.HLS, PlaybackAutoContext.Protocol.DASH}) {
            org.junit.Assert.assertFalse(tailAllowed(true, true, true, true, true, true, true,
                    protocol, 120_000, 10_000, 65_000, 10, 100));
        }
        for (long duration : new long[]{0, C.TIME_UNSET, 180_001}) {
            org.junit.Assert.assertFalse(tailAllowed(true, true, true, true, true, true, true,
                    PlaybackAutoContext.Protocol.PROGRESSIVE_HTTP, duration, 10_000, 65_000, 10, 100));
        }
        org.junit.Assert.assertFalse(tailAllowed(true, true, true, true, true, true, true,
                PlaybackAutoContext.Protocol.PROGRESSIVE_HTTP, 120_000, 10_000, 110_000, 10, 100));
    }

    @Test
    public void realAdapterExtendsDefaultTimeStopAndHonorsFeatureDisable() throws Exception {
        TailFixture f = new TailFixture();
        assertTrue(f.control.shouldContinueLoading(f.parameters(PlayerId.UNSET)));
        com.fongmi.android.tv.setting.PreloadSetting.putNextEpisodePreload(false);
        org.junit.Assert.assertFalse(f.control.shouldContinueLoading(f.parameters(PlayerId.UNSET)));
    }

    @Test
    public void realAdapterInvalidatesPauseSeekNewItemAndNewSession() throws Exception {
        TailFixture f = new TailFixture();
        f.playing = false;
        f.publish();
        org.junit.Assert.assertFalse(f.control.shouldContinueLoading(f.parameters(PlayerId.UNSET)));
        f.playing = true;
        f.publish();
        assertTrue(f.control.shouldContinueLoading(f.parameters(PlayerId.UNSET)));
        f.listener.onPositionDiscontinuity(null, null, androidx.media3.common.Player.DISCONTINUITY_REASON_SEEK);
        f.publish();
        org.junit.Assert.assertFalse(f.control.shouldContinueLoading(f.parameters(PlayerId.UNSET)));
        f.listener.onRenderedFirstFrame();
        f.publish();
        assertTrue(f.control.shouldContinueLoading(f.parameters(PlayerId.UNSET)));
        f.listener.onMediaItemTransition(null, 0);
        org.junit.Assert.assertFalse(f.control.shouldContinueLoading(f.parameters(PlayerId.UNSET)));
        f.listener.onMediaItemTransition(f.item, 0);
        f.listener.onRenderedFirstFrame();
        f.publish();
        f.store.beginSession(new com.fongmi.android.tv.player.PlaybackTrace().begin(), 0);
        org.junit.Assert.assertFalse(f.control.shouldContinueLoading(f.parameters(PlayerId.UNSET)));
    }

    @Test
    public void metadataOnlyReplacementKeepsFrameButRequiresNewPermit() throws Exception {
        TailFixture f = new TailFixture();
        f.replaceMetadata();
        org.junit.Assert.assertFalse(f.control.shouldContinueLoading(f.parameters(PlayerId.UNSET)));
        f.renewPermit();
        assertTrue(f.control.shouldContinueLoading(f.parameters(PlayerId.UNSET)));
    }

    @Test
    public void metadataReplacementCannotCarryFrameAcrossGenerationOrSeek() throws Exception {
        TailFixture f = new TailFixture();
        PlaybackBytePositionDataSource.resetSession();
        f.replaceMetadata();
        f.renewPermit();
        org.junit.Assert.assertFalse(f.control.shouldContinueLoading(f.parameters(PlayerId.UNSET)));
        f.listener.onRenderedFirstFrame();
        f.publish();
        assertTrue(f.control.shouldContinueLoading(f.parameters(PlayerId.UNSET)));
        f.listener.onPositionDiscontinuity(null, null, androidx.media3.common.Player.DISCONTINUITY_REASON_SEEK);
        f.replaceMetadata();
        f.renewPermit();
        org.junit.Assert.assertFalse(f.control.shouldContinueLoading(f.parameters(PlayerId.UNSET)));
    }

    @Test
    public void playbackReplacementRequiresNewFrameDespiteFreshPermit() throws Exception {
        TailFixture f = new TailFixture();
        f.item = f.item.buildUpon().setUri("http://127.0.0.1:5000/play/other.mp4").build();
        f.timeline = new androidx.media3.exoplayer.source.SinglePeriodTimeline(
                120_000_000, true, false, false, null, f.item);
        f.publish();
        f.renewPermit();
        org.junit.Assert.assertFalse(f.control.shouldContinueLoading(f.parameters(PlayerId.UNSET)));
    }

    @Test
    public void realAdapterDoesNotExtendPreloadOrForeignItem() throws Exception {
        TailFixture f = new TailFixture();
        f.control.onPrepared(PlayerId.PRELOAD);
        boolean preloadWithTail = f.control.shouldContinueLoading(f.parameters(PlayerId.PRELOAD));
        f.control.enableAutomaticTailTime(false);
        assertEquals(preloadWithTail, f.control.shouldContinueLoading(f.parameters(PlayerId.PRELOAD)));
        f.control.enableAutomaticTailTime(true);
        f.control.updateShortTailSnapshot(new AutoTargetLoadControl.ShortTailSnapshot(f.owner,
                f.item.buildUpon().setMediaId("foreign").build(), f.timeline.getUidOfPeriod(0),
                f.store.snapshot().session(), PlaybackBytePositionDataSource.resourceSessionSequence(), true, true));
        org.junit.Assert.assertFalse(f.control.shouldContinueLoading(f.parameters(PlayerId.UNSET)));
    }

    @Test
    public void realAdapterKeepsNormalLoadingWhenTailIsDisabled() throws Exception {
        TailFixture f = new TailFixture();
        f.control.enableAutomaticTailTime(false);
        org.junit.Assert.assertFalse(f.control.shouldContinueLoading(f.parameters(PlayerId.UNSET)));
        var normal = new androidx.media3.exoplayer.LoadControl.Parameters(PlayerId.UNSET, f.timeline,
                new androidx.media3.exoplayer.source.MediaSource.MediaPeriodId(f.timeline.getUidOfPeriod(0)),
                10_000_000, 100_000, 1f, true, false, C.TIME_UNSET, C.TIME_UNSET);
        assertTrue(f.control.shouldContinueLoading(normal));
    }

    @Test
    public void realAdapterStopsAtEffectiveByteCeiling() throws Exception {
        TailFixture f = new TailFixture();
        assertTrue(f.control.shouldContinueLoading(f.parameters(PlayerId.UNSET)));
        var allocator = f.control.getAllocator(PlayerId.UNSET);
        for (int i = 0; i < 256; i++) allocator.allocate();
        assertEquals(mib(16), allocator.getTotalBytesAllocated());
        org.junit.Assert.assertFalse(f.control.shouldContinueLoading(f.parameters(PlayerId.UNSET)));
    }

    @Test
    public void realAdapterRejectsPressureEvenBelowByteCeiling() throws Exception {
        TailFixture f = new TailFixture();
        assertTrue(f.control.shouldContinueLoading(f.parameters(PlayerId.UNSET)));
        var session = f.store.snapshot().session();
        f.store.publishDeviceFacts(session, criticalDevice(), 100);
        f.control.onTracksSelected(f.parameters(PlayerId.UNSET),
                androidx.media3.exoplayer.source.TrackGroupArray.EMPTY, new ExoTrackSelection[0]);
        org.junit.Assert.assertFalse(f.control.shouldContinueLoading(f.parameters(PlayerId.UNSET)));
    }

    @Test
    public void realAdapterRejectsLongUnknownLiveSegmentedAndMissingPermit() throws Exception {
        TailFixture f = new TailFixture();
        for (long duration : new long[]{180_001_000, C.TIME_UNSET}) {
            f.timeline = new androidx.media3.exoplayer.source.SinglePeriodTimeline(duration, true, false, false, null, f.item);
            f.publish();
            org.junit.Assert.assertFalse(f.control.shouldContinueLoading(f.parameters(PlayerId.UNSET)));
        }
        f.timeline = new androidx.media3.exoplayer.source.SinglePeriodTimeline(120_000_000, true, true, true, null, f.item);
        f.publish();
        org.junit.Assert.assertFalse(f.control.shouldContinueLoading(f.parameters(PlayerId.UNSET)));
        f.timeline = new androidx.media3.exoplayer.source.SinglePeriodTimeline(120_000_000, true, false, false, null, f.item);
        f.publish();
        for (String mime : new String[]{"application/x-mpegURL", "application/dash+xml", ""}) {
            f.store.publishResourceFacts(f.store.snapshot().session(),
                    com.fongmi.android.tv.player.PlaybackResourceClassifier.classifyRequest(
                            "http://127.0.0.1:5000/play/source", mime, mime).toResourceFacts(0), 0);
            org.junit.Assert.assertFalse(f.control.shouldContinueLoading(f.parameters(PlayerId.UNSET)));
        }
        var permit = NextEpisodePreload.class.getDeclaredField("shortVodTailPermit");
        permit.setAccessible(true);
        permit.set(null, null);
        f.store.publishResourceFacts(f.store.snapshot().session(),
                com.fongmi.android.tv.player.PlaybackResourceClassifier.classifyRequest(
                        f.item.localConfiguration.uri.toString(), "video/mp4", "video/mp4").toResourceFacts(0), 0);
        org.junit.Assert.assertFalse(f.control.shouldContinueLoading(f.parameters(PlayerId.UNSET)));
    }

    @Test
    public void realAdapterRejectsAdRebufferAndOldResourceGeneration() throws Exception {
        TailFixture f = new TailFixture();
        var id = new androidx.media3.exoplayer.source.MediaSource.MediaPeriodId(f.timeline.getUidOfPeriod(0));
        var rebuffer = new androidx.media3.exoplayer.LoadControl.Parameters(PlayerId.UNSET, f.timeline,
                id, 10_000_000, 65_000_000, 1f, true, true, C.TIME_UNSET, C.TIME_UNSET);
        org.junit.Assert.assertFalse(f.control.shouldContinueLoading(rebuffer));
        var ad = new androidx.media3.exoplayer.source.MediaSource.MediaPeriodId(f.timeline.getUidOfPeriod(0), 0, 0, 0);
        var adParameters = new androidx.media3.exoplayer.LoadControl.Parameters(PlayerId.UNSET, f.timeline,
                ad, 10_000_000, 65_000_000, 1f, true, false, C.TIME_UNSET, C.TIME_UNSET);
        org.junit.Assert.assertFalse(f.control.shouldContinueLoading(adParameters));
        PlaybackBytePositionDataSource.resetSession();
        org.junit.Assert.assertFalse(f.control.shouldContinueLoading(f.parameters(PlayerId.UNSET)));
    }

    @Test
    public void realAdapterRejectsDrmDespiteOtherwiseValidPermit() throws Exception {
        TailFixture f = new TailFixture(new androidx.media3.common.MediaItem.Builder()
                .setUri("http://127.0.0.1:5000/play/current.mp4")
                .setDrmConfiguration(new androidx.media3.common.MediaItem.DrmConfiguration.Builder(C.WIDEVINE_UUID).build())
                .build());
        org.junit.Assert.assertFalse(f.control.shouldContinueLoading(f.parameters(PlayerId.UNSET)));
    }

    @Test
    public void realAdapterRejectsUnknownMemoryPressure() throws Exception {
        assertMemoryPressureBlocksTail(PlaybackAutoContext.Fact.unknown(PlaybackAutoContext.MemoryPressure.UNKNOWN));
    }

    @Test
    public void realAdapterRejectsExpiredNormalMemoryPressure() throws Exception {
        var stale = PlaybackAutoContext.Fact.withTtl(PlaybackAutoContext.MemoryPressure.NORMAL,
                PlaybackAutoContext.ValueSource.SYSTEM_CALLBACK, PlaybackAutoContext.Confidence.HIGH,
                android.os.SystemClock.elapsedRealtime(), 1);
        org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMillis(2));
        assertMemoryPressureBlocksTail(stale);
    }

    @Test
    public void realAdapterRejectsModerateMemoryPressure() throws Exception {
        assertMemoryPressureBlocksTail(freshPressure(PlaybackAutoContext.MemoryPressure.MODERATE));
    }

    @Test
    public void realAdapterRejectsCriticalMemoryPressure() throws Exception {
        assertMemoryPressureBlocksTail(freshPressure(PlaybackAutoContext.MemoryPressure.CRITICAL));
    }

    private static void assertMemoryPressureBlocksTail(
            PlaybackAutoContext.Fact<PlaybackAutoContext.MemoryPressure> pressure) throws Exception {
        TailFixture f = new TailFixture();
        assertTrue(f.control.shouldContinueLoading(f.parameters(PlayerId.UNSET)));
        f.store.publishDeviceFacts(f.store.snapshot().session(), deviceWithPressure(pressure),
                android.os.SystemClock.elapsedRealtime());
        org.junit.Assert.assertFalse(f.control.shouldContinueLoading(f.parameters(PlayerId.UNSET)));
    }

    private static PlaybackAutoContext.Fact<PlaybackAutoContext.MemoryPressure> freshPressure(
            PlaybackAutoContext.MemoryPressure pressure) {
        return PlaybackAutoContext.Fact.withTtl(pressure, PlaybackAutoContext.ValueSource.SYSTEM_CALLBACK,
                PlaybackAutoContext.Confidence.HIGH, android.os.SystemClock.elapsedRealtime(), 1_000);
    }

    private static PlaybackAutoContext.DeviceFacts deviceWithPressure(
            PlaybackAutoContext.Fact<PlaybackAutoContext.MemoryPressure> pressure) {
        return new PlaybackAutoContext.DeviceFacts(pressure,
                PlaybackAutoContext.Fact.unknown(PlaybackAutoContext.ThermalState.UNKNOWN),
                PlaybackAutoContext.Fact.unknown(PlaybackAutoContext.PowerState.UNKNOWN),
                PlaybackAutoContext.Fact.unknown(PlaybackAutoContext.NetworkCost.UNKNOWN));
    }

    private static final class TailFixture {
        final PlaybackAutoContextStore store = PlaybackAutoContextStore.process();
        androidx.media3.common.MediaItem item;
        androidx.media3.common.Timeline timeline;
        final AutoTargetLoadControl control;
        final ExoUtil.ShortTailListener listener = new ExoUtil.ShortTailListener();
        final androidx.media3.common.Player owner;
        boolean playing = true;

        TailFixture() throws Exception {
            this(new androidx.media3.common.MediaItem.Builder()
                    .setUri("http://127.0.0.1:5000/play/current.mp4").build());
        }

        TailFixture(androidx.media3.common.MediaItem item) throws Exception {
            this.item = item;
            timeline = new androidx.media3.exoplayer.source.SinglePeriodTimeline(
                    120_000_000, true, false, false, null, item);
            String trace = new com.fongmi.android.tv.player.PlaybackTrace().begin();
            PlaybackAnalyticsListener.beginSession(trace);
            var session = store.beginSession(trace, 0);
            store.publishPlaybackFacts(session,
                    PlaybackAutoContext.Fact.forSession(PlaybackAutoContext.Kernel.EXO,
                            PlaybackAutoContext.ValueSource.PLAYER_MANAGER, PlaybackAutoContext.Confidence.HIGH, 0),
                    PlaybackAutoContext.Fact.unknown(PlaybackAutoContext.DecodeMode.UNKNOWN),
                    com.fongmi.android.tv.player.PlaybackResourceClassifier.classifyRequest(
                            item.localConfiguration.uri.toString(), "video/mp4", "video/mp4").toResourceFacts(0),
                    PlaybackAutoContext.PathFacts.unknown(), 0);
            store.publishDeviceFacts(session,
                    deviceWithPressure(freshPressure(PlaybackAutoContext.MemoryPressure.NORMAL)),
                    android.os.SystemClock.elapsedRealtime());
            control = loadControl(store, new ExoMemoryPressureCoordinator(store, new PlaybackMemoryCoordinator(store)));
            control.enableAutomaticTailTime(true);
            control.onPrepared(PlayerId.UNSET);
            control.onTracksSelected(parameters(PlayerId.UNSET),
                    androidx.media3.exoplayer.source.TrackGroupArray.EMPTY, new ExoTrackSelection[0]);
            owner = (androidx.media3.common.Player) Proxy.newProxyInstance(
                    androidx.media3.common.Player.class.getClassLoader(),
                    new Class[]{androidx.media3.common.Player.class}, (proxy, method, args) -> switch (method.getName()) {
                        case "getCurrentMediaItem" -> this.item;
                        case "getCurrentTimeline" -> timeline;
                        case "getCurrentPeriodIndex" -> 0;
                        case "isPlaying" -> playing;
                        case "getPlaybackState" -> androidx.media3.common.Player.STATE_READY;
                        default -> defaultValue(method.getReturnType());
                    });
            com.fongmi.android.tv.setting.PreloadSetting.putNextEpisodePreload(true);
            var permit = NextEpisodePreload.class.getDeclaredField("shortVodTailPermit");
            permit.setAccessible(true);
            permit.set(null, new com.fongmi.android.tv.playback.vod.ShortVodTailBufferPolicy.Permit(
                    owner, item, session, android.os.SystemClock.elapsedRealtime()));
            listener.loadControl = control;
            listener.onMediaItemTransition(item, 0);
            listener.onRenderedFirstFrame();
            publish();
        }

        void publish() { listener.onEvents(owner, null); }

        void replaceMetadata() {
            item = item.buildUpon().setMediaMetadata(new androidx.media3.common.MediaMetadata.Builder()
                    .setTitle("updated title").build()).build();
            timeline = new androidx.media3.exoplayer.source.SinglePeriodTimeline(
                    120_000_000, true, false, false, null, item);
            publish();
        }

        void renewPermit() throws Exception {
            var permit = NextEpisodePreload.class.getDeclaredField("shortVodTailPermit");
            permit.setAccessible(true);
            permit.set(null, new com.fongmi.android.tv.playback.vod.ShortVodTailBufferPolicy.Permit(
                    owner, item, store.snapshot().session(), android.os.SystemClock.elapsedRealtime()));
        }

        androidx.media3.exoplayer.LoadControl.Parameters parameters(PlayerId id) {
            return new androidx.media3.exoplayer.LoadControl.Parameters(id, timeline,
                    new androidx.media3.exoplayer.source.MediaSource.MediaPeriodId(timeline.getUidOfPeriod(0)),
                    10_000_000, 65_000_000, 1f, true, false, C.TIME_UNSET, C.TIME_UNSET);
        }
    }

    private static boolean tailAllowed(boolean automaticTime, boolean automaticBytes,
            boolean permit, boolean playing, boolean firstFrame, boolean identity,
            boolean memoryAllowed, PlaybackAutoContext.Protocol protocol,
            long duration, long position, long buffered, int allocated, int ceiling) {
        return AutoTargetLoadControl.shouldExtendShortTail(automaticTime, automaticBytes,
                permit, playing, firstFrame, identity, protocol, duration, position,
                buffered, allocated, ceiling, memoryAllowed);
    }

    private static ObservedMediaBitrateEstimator.Estimate estimate(
            long average,
            ObservedMediaBitrateEstimator.Source averageSource,
            ObservedMediaBitrateEstimator.Confidence averageConfidence,
            long burst,
            ObservedMediaBitrateEstimator.Source burstSource,
            ObservedMediaBitrateEstimator.Confidence burstConfidence) {
        return new ObservedMediaBitrateEstimator.Estimate(
                Math.max(average, burst),
                burstSource,
                lower(averageConfidence, burstConfidence),
                average,
                averageSource,
                averageConfidence,
                burst,
                burstSource,
                burstConfidence,
                average,
                burst,
                3,
                30_000,
                30_000,
                0,
                C.TIME_UNSET);
    }

    private static AutoTargetLoadControl loadControl(
            PlaybackAutoContextStore store,
            ExoMemoryPressureCoordinator pressure) {
        return new AutoTargetLoadControl(
                new DefaultAllocator(true, C.DEFAULT_BUFFER_SEGMENT_SIZE),
                ExoLoadControlPolicy.automatic(1_000),
                0,
                0,
                ExoBufferBudget.calculate(
                        ExoBufferBudget.MAX_TARGET_BYTES,
                        1024L * 1024L * 1024L,
                        false),
                new ExoTargetBufferCoordinator(store),
                pressure);
    }

    private static PlaybackAutoContext.DeviceFacts criticalDevice() {
        PlaybackAutoContext.Fact<PlaybackAutoContext.MemoryPressure> pressure =
                PlaybackAutoContext.Fact.withTtl(
                        PlaybackAutoContext.MemoryPressure.CRITICAL,
                        PlaybackAutoContext.ValueSource.SYSTEM_CALLBACK,
                        PlaybackAutoContext.Confidence.HIGH,
                        0,
                        1_000);
        return new PlaybackAutoContext.DeviceFacts(
                pressure,
                PlaybackAutoContext.Fact.unknown(
                        PlaybackAutoContext.MemorySnapshot.unknown()),
                PlaybackAutoContext.Fact.unknown(-1L),
                PlaybackAutoContext.Fact.unknown(
                        PlaybackAutoContext.ThermalState.UNKNOWN),
                PlaybackAutoContext.Fact.unknown(
                        PlaybackAutoContext.PowerState.UNKNOWN),
                PlaybackAutoContext.Fact.unknown(
                        PlaybackAutoContext.NetworkCost.UNKNOWN),
                PlaybackAutoContext.Fact.unknown(
                        PlaybackAutoContext.NetworkSnapshot.unknown()));
    }

    private static int mib(int value) {
        return value * 1024 * 1024;
    }

    private static ObservedMediaBitrateEstimator.Confidence lower(
            ObservedMediaBitrateEstimator.Confidence first,
            ObservedMediaBitrateEstimator.Confidence second) {
        return first.ordinal() >= second.ordinal() ? first : second;
    }

    private static ExoTrackSelection selection(Format format) {
        return (ExoTrackSelection) Proxy.newProxyInstance(
                ExoTrackSelection.class.getClassLoader(),
                new Class<?>[]{ExoTrackSelection.class},
                (proxy, method, args) -> {
                    if ("getSelectedFormat".equals(method.getName())) return format;
                    if ("toString".equals(method.getName())) return "selection";
                    return defaultValue(method.getReturnType());
                });
    }

    private static Object defaultValue(Class<?> type) {
        if (!type.isPrimitive()) return null;
        if (type == boolean.class) return false;
        if (type == byte.class) return (byte) 0;
        if (type == short.class) return (short) 0;
        if (type == int.class) return 0;
        if (type == long.class) return 0L;
        if (type == float.class) return 0f;
        if (type == double.class) return 0d;
        if (type == char.class) return '\0';
        return null;
    }
}
