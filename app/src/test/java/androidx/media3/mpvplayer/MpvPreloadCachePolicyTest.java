package androidx.media3.mpvplayer;

import com.fongmi.android.tv.player.PlaybackAutoContext;
import com.fongmi.android.tv.player.PlaybackResourceClassifier;

import android.app.Application;
import is.xyz.mpv.MPVLib;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, manifest = Config.NONE, application = Application.class,
        shadows = {MpvPreloadCachePolicyTest.NativeProperties.class, MpvPreloadCachePolicyTest.AutoSettings.class, MpvPreloadCachePolicyTest.TailSettings.class})
public class MpvPreloadCachePolicyTest {
    @Before public void resetNative() { NativeProperties.writes.clear(); NativeProperties.fail = null; }

    @Test public void automaticDowngradeRestoresCurrentBytesNotLatchedBytes() throws Exception {
        MpvPlayer player = overlayPlayer();
        call(player, "recordEffectiveCacheOption", new Class<?>[]{String.class, String.class},
                "demuxer-max-bytes", String.valueOf(24 * MIB));
        call(player, "restorePreloadCacheOverlay", new Class<?>[]{});
        assertEquals(24 * MIB, field(player, "effectiveDemuxerMaxBytes"));
        assertFalse(NativeProperties.writes.contains("demuxer-max-bytes=" + 64 * MIB));
    }

    @Test public void automaticDowngradeRollbackCannotResurrectHistoricalBudget() throws Exception {
        MpvPlayer player = overlayPlayer();
        call(player, "recordEffectiveCacheOption", new Class<?>[]{String.class, String.class},
                "demuxer-max-bytes", String.valueOf(24 * MIB));
        call(player, "rollbackPreloadCacheOverlay", new Class<?>[]{boolean.class, boolean.class}, true, true);
        assertEquals(24 * MIB, field(player, "effectiveDemuxerMaxBytes"));
        assertFalse(NativeProperties.writes.contains("demuxer-max-bytes=" + 64 * MIB));
    }

    @Test public void tailTargetExtendsOnlyAProgressiveVodWithFreshNormalMemoryAndPermit() {
        var fresh = PlaybackAutoContext.Fact.withTtl(PlaybackAutoContext.MemoryPressure.NORMAL,
                PlaybackAutoContext.ValueSource.SYSTEM_API, PlaybackAutoContext.Confidence.HIGH, 10, 30);
        assertEquals(120, tail(180_000, 60_000, fresh, 20, true));
        assertEquals(0, tail(180_001, 60_000, fresh, 20, true));
        assertEquals(0, tail(180_000, 60_000, fresh, 40, true));
        assertEquals(0, tail(180_000, 60_000, fresh, 9, true));
        assertEquals(0, tail(180_000, 60_000, fresh, 20, false));
        assertEquals(0, tail(180_000, 60_000, null, 20, true));
        assertEquals(0, tail(180_000, 160_000, fresh, 20, true));
        var request = PlaybackResourceClassifier.classifyRequest("http://127.0.0.1:5000/episode", "video/mp4", null);
        assertEquals(PlaybackAutoContext.StreamKind.UNKNOWN, request.streamKind());
        var observed = PlaybackResourceClassifier.observePlayer(request, false, 180_000);
        assertEquals(120, MpvPreloadCachePolicy.shortTailSeconds(30, observed.protocol(),
                observed.streamKind(), 180_000, 60_000, fresh, 20, true));
        assertEquals(0, MpvPreloadCachePolicy.shortTailSeconds(30, PlaybackAutoContext.Protocol.HLS,
                observed.streamKind(), 180_000, 60_000, fresh, 20, true));
    }

    @Test public void seekInvalidatesOldPositionEvenAfterThePendingTargetClears() {
        assertTrue(MpvPreloadCachePolicy.freshTailPosition(3, 3, 3, 0, 10, 20, false));
        assertFalse(MpvPreloadCachePolicy.freshTailPosition(3, 3, 3, 21, 10, 20, true));
        assertFalse(MpvPreloadCachePolicy.freshTailPosition(3, 3, 3, 21, 22, 20, false));
        assertTrue(MpvPreloadCachePolicy.freshTailPosition(3, 3, 3, 21, 22, 23, false));
        assertFalse(MpvPreloadCachePolicy.freshTailPosition(4, 3, 3, 21, 22, 23, false));
    }

    private static int tail(long duration, long position,
            PlaybackAutoContext.Fact<PlaybackAutoContext.MemoryPressure> memory, long now, boolean permit) {
        return MpvPreloadCachePolicy.shortTailSeconds(30, PlaybackAutoContext.Protocol.PROGRESSIVE_HTTP,
                PlaybackAutoContext.StreamKind.VOD, duration, position, memory, now, permit);
    }

    @Test public void rejectedTimeRestoreRetriesWithoutTouchingCurrentBudget() throws Exception {
        MpvPlayer player = overlayPlayer();
        call(player, "recordEffectiveCacheOption", new Class<?>[]{String.class, String.class},
                "demuxer-max-bytes", String.valueOf(24 * MIB));
        NativeProperties.fail = "cache-secs";
        call(player, "restorePreloadCacheOverlay", new Class<?>[]{});
        assertEquals(true, field(player, "preloadCacheOverlayApplied"));
        NativeProperties.fail = null;
        call(player, "restorePreloadCacheOverlay", new Class<?>[]{});
        assertEquals(false, field(player, "preloadCacheOverlayApplied"));
        assertEquals(List.of("cache-secs=30", "cache-secs=30"), NativeProperties.writes);
        assertEquals(24 * MIB, field(player, "effectiveDemuxerMaxBytes"));
    }

    @Test public void timeOnlyOverlayAppliesAndWithdrawsThroughTheNativeWriter() throws Exception {
        MpvPlayer player = overlayPlayer();
        set(player, "fileLoaded", true);
        call(player, "clearPreloadCacheOverlay", new Class<?>[]{});
        var genericDisabled = MpvPreloadCachePolicy.resolve(null);
        ((MpvCacheTimeState) field(player, "cacheTimeState")).recordAccepted("cache-secs", "30");
        applyOverlay(player, genericDisabled, 120);
        assertTrue((Boolean) field(player, "shortTailCacheApplied"));
        assertEquals(List.of("cache-secs=120"), NativeProperties.writes);
        applyOverlay(player, genericDisabled, 0);
        assertFalse((Boolean) field(player, "shortTailCacheApplied"));
        assertEquals(List.of("cache-secs=120", "cache-secs=30"), NativeProperties.writes);
        assertEquals(64 * MIB, field(player, "effectiveDemuxerMaxBytes"));
    }

    private static void applyOverlay(MpvPlayer player, MpvPreloadCachePolicy.Decision generic,
            int shortTailSeconds) throws Exception {
        call(player, "applyPreloadCacheOverlay",
                new Class<?>[]{MpvPreloadCachePolicy.Decision.class, int.class, long.class, int.class},
                generic, 30, 64 * MIB, shortTailSeconds);
    }

    @Implements(com.fongmi.android.tv.setting.PlaybackPerformanceSetting.class)
    public static class AutoSettings {
        @Implementation protected static boolean isAuto(int kernel, String option) { return true; }
    }

    @Implements(com.fongmi.android.tv.setting.PreloadSetting.class)
    public static class TailSettings {
        @Implementation protected static boolean isNextEpisodePreload() { return true; }
    }

    @Test public void adapterRequiresPostSeekSubmittedFrameDespiteAnOldValidPermit() throws Exception {
        var context = org.robolectric.RuntimeEnvironment.getApplication();
        com.github.catvod.Init.set(context);
        MpvPlayer player = new MpvPlayer(context, MpvPlayerConfig.builder(context).automaticCacheTime(true).build());
        var owner = MpvPlayer.class.getDeclaredField("nativeContextOwner");
        owner.setAccessible(true);
        Object oldOwner = owner.get(null);
        var permitField = com.fongmi.android.tv.player.exo.NextEpisodePreload.class.getDeclaredField("shortVodTailPermit");
        permitField.setAccessible(true);
        Object oldPermit = permitField.get(null);
        var store = com.fongmi.android.tv.player.PlaybackAutoContextStore.process();
        long now = android.os.SystemClock.elapsedRealtime();
        var session = store.beginSession(new com.fongmi.android.tv.player.PlaybackTrace().begin(), now);
        var item = androidx.media3.common.MediaItem.fromUri("http://127.0.0.1:5000/play/current.mp4");
        try {
            owner.set(null, player);
            set(player, "initialized", true);
            set(player, "fileLoaded", true);
            set(player, "playbackRestarted", true);
            set(player, "playbackState", androidx.media3.common.Player.STATE_READY);
            set(player, "mediaItem", item);
            set(player, "currentPlayableUri", item.localConfiguration.uri.toString());
            set(player, "playbackTraceId", session.traceId());
            set(player, "cachedDurationMs", 180_000L);
            set(player, "shortTailFileGeneration", 0L);
            set(player, "shortTailPositionGeneration", 0L);
            set(player, "shortTailPositionMs", 60_000L);
            set(player, "shortTailPositionAdvancing", true);
            set(player, "shortTailRestartAtNanos", 10L);
            set(player, "shortTailPositionObservedAtNanos", 20L);
            var surface = new android.view.Surface(new android.graphics.SurfaceTexture(0));
            var view = new android.view.View(context) {
                @Override public boolean isShown() { return true; }
                @Override public int getWindowVisibility() { return VISIBLE; }
            };
            set(player, "surface", surface);
            set(player, "attachedSurface", surface);
            set(player, "surfaceAttached", true);
            set(player, "videoOutput", view);
            store.publishMemoryFacts(session, PlaybackAutoContext.Fact.withTtl(PlaybackAutoContext.MemoryPressure.NORMAL,
                    PlaybackAutoContext.ValueSource.SYSTEM_API, PlaybackAutoContext.Confidence.HIGH, now, 10_000), null, null, now);
            permitField.set(null, new com.fongmi.android.tv.playback.vod.ShortVodTailBufferPolicy.Permit(player, item, session, now));
            frame(player, 0, 25, true);
            assertEquals("initial frame allows tail", 120, adapterTail(player));
            set(player, "shortTailSeekAtNanos", 30L);
            set(player, "shortTailRestartAtNanos", 40L);
            set(player, "shortTailPositionObservedAtNanos", 50L);
            assertEquals("same permit cannot bypass post-seek frame", 0, adapterTail(player));
            frame(player, 0, 29, true);
            assertEquals("queued pre-seek frame", 0, adapterTail(player));
            frame(player, -1, 60, true);
            assertEquals("old generation frame", 0, adapterTail(player));
            frame(player, 0, 60, true);
            assertEquals("fresh submitted frame permits", 120, adapterTail(player));
        } finally {
            owner.set(null, oldOwner);
            permitField.set(null, oldPermit);
            store.clear(session);
        }
    }

    private static int adapterTail(MpvPlayer player) throws Exception {
        return (Integer) call(player, "shortTailCacheSeconds", new Class<?>[]{int.class, PlaybackResourceClassifier.Classification.class},
                30, PlaybackResourceClassifier.classifyRequest("http://127.0.0.1:5000/play/current.mp4", "video/mp4", null));
    }

    private static void frame(MpvPlayer player, long generation, long receivedNanos, boolean submitted) throws Exception {
        var updateType = Class.forName("androidx.media3.mpvplayer.MpvPlayer$PropertyUpdate");
        var constructor = updateType.getDeclaredConstructor(long.class, Object.class, long.class);
        constructor.setAccessible(true);
        call(player, "applyPropertyUpdate", new Class<?>[]{String.class, updateType}, "video-frame-submitted",
                constructor.newInstance(generation, submitted, receivedNanos));
    }

    private static MpvPlayer overlayPlayer() throws Exception {
        Class<?> unsafe = Class.forName("sun.misc.Unsafe");
        Field singleton = unsafe.getDeclaredField("theUnsafe"); singleton.setAccessible(true);
        MpvPlayer player = (MpvPlayer) unsafe.getMethod("allocateInstance", Class.class)
                .invoke(singleton.get(null), MpvPlayer.class);
        set(player, "initialized", true);
        set(player, "preloadCacheOverlayApplied", true);
        set(player, "shortTailCacheApplied", true);
        set(player, "preloadCacheBaselineSeconds", 30);
        set(player, "preloadCacheBaselineBytes", 64 * MIB);
        set(player, "preloadCacheTargetSeconds", 120);
        set(player, "preloadCacheTargetBytes", 64 * MIB);
        set(player, "effectiveDemuxerMaxBytes", 64 * MIB);
        set(player, "cacheTimeState", new MpvCacheTimeState(null, 120, 1, 1));
        var snapshot = new MpvPropertySnapshot();
        set(player, "propertySnapshot", snapshot);
        set(player, "diagnostics", new MpvDiagnosticCollector(snapshot));
        return player;
    }

    private static Object call(MpvPlayer player, String name, Class<?>[] types, Object... args) throws Exception {
        var method = MpvPlayer.class.getDeclaredMethod(name, types); method.setAccessible(true);
        return method.invoke(player, args);
    }
    private static Object field(MpvPlayer player, String name) throws Exception {
        Field field = MpvPlayer.class.getDeclaredField(name); field.setAccessible(true); return field.get(player);
    }
    private static void set(MpvPlayer player, String name, Object value) throws Exception {
        Field field = MpvPlayer.class.getDeclaredField(name); field.setAccessible(true); field.set(player, value);
    }
    @Implements(MPVLib.class) public static class NativeProperties {
        static final List<String> writes = new ArrayList<>();
        static String fail;
        @Implementation protected static int setPropertyString(String key, String value) {
            writes.add(key + "=" + value);
            return key.equals(fail) ? -1 : 0;
        }
    }


    private static final long MIB = 1024L * 1024L;

    @Test
    public void playingProgressiveVodExtendsTimeAndCapacity() {
        MpvPreloadCachePolicy.Decision decision = resolve(
                false, true, 30, 64 * MIB, 300, 256 * MIB,
                60_000, 3_600_000,
                PlaybackAutoContext.Protocol.PROGRESSIVE_HTTP,
                PlaybackAutoContext.StreamKind.VOD,
                PlaybackAutoContext.PathKind.REMOTE);

        assertTrue(decision.apply());
        assertEquals(300, decision.targetSeconds());
        assertEquals(256 * MIB, decision.targetBytes());
    }

    @Test
    public void pausedProgressiveVodUsesTheSameForwardTargetWhenAllowed() {
        MpvPreloadCachePolicy.Decision decision = resolve(
                true, true, 30, 64 * MIB, 300, 128 * MIB,
                60_000, 3_600_000,
                PlaybackAutoContext.Protocol.PROGRESSIVE_HTTP,
                PlaybackAutoContext.StreamKind.VOD,
                PlaybackAutoContext.PathKind.REMOTE);

        assertTrue(decision.apply());
        assertEquals(300, decision.targetSeconds());
        assertEquals(128 * MIB, decision.targetBytes());
    }

    @Test
    public void pausePolicyOnlyBlocksPausedPreload() {
        assertFalse(resolve(
                true, false, 30, 64 * MIB, 300, 128 * MIB,
                0, 3_600_000,
                PlaybackAutoContext.Protocol.PROGRESSIVE_HTTP,
                PlaybackAutoContext.StreamKind.VOD,
                PlaybackAutoContext.PathKind.REMOTE).apply());
        assertTrue(resolve(
                false, false, 30, 64 * MIB, 300, 128 * MIB,
                0, 3_600_000,
                PlaybackAutoContext.Protocol.PROGRESSIVE_HTTP,
                PlaybackAutoContext.StreamKind.VOD,
                PlaybackAutoContext.PathKind.REMOTE).apply());
    }

    @Test
    public void knownDurationExternalLoopbackIsEligibleVod() {
        MpvPreloadCachePolicy.Decision decision = resolve(
                false, true, 30, 64 * MIB, 600, 256 * MIB,
                0, 1_440_000,
                PlaybackAutoContext.Protocol.UNKNOWN,
                PlaybackAutoContext.StreamKind.UNKNOWN,
                PlaybackAutoContext.PathKind.EXTERNAL_LOOPBACK);

        assertTrue(decision.apply());
        assertEquals(600, decision.targetSeconds());
    }

    @Test
    public void knownDurationOpaqueRemoteHttpIsEligibleVod() {
        MpvPreloadCachePolicy.Decision decision = resolve(
                true, true, 30, 64 * MIB, 600, 256 * MIB,
                0, 1_440_000,
                PlaybackAutoContext.Protocol.UNKNOWN,
                PlaybackAutoContext.StreamKind.UNKNOWN,
                PlaybackAutoContext.PathKind.REMOTE);

        assertTrue(decision.apply());
        assertEquals(600, decision.targetSeconds());
        assertEquals(256 * MIB, decision.targetBytes());
    }

    @Test
    public void knownDurationOpaqueLanHttpIsEligibleVod() {
        assertTrue(resolve(
                false, true, 30, 64 * MIB, 600, 256 * MIB,
                0, 1_440_000,
                PlaybackAutoContext.Protocol.UNKNOWN,
                PlaybackAutoContext.StreamKind.UNKNOWN,
                PlaybackAutoContext.PathKind.LAN_PRIVATE).apply());
    }

    @Test
    public void unknownPathResourceRemainsConservative() {
        assertFalse(resolve(
                false, true, 30, 64 * MIB, 600, 256 * MIB,
                0, 1_440_000,
                PlaybackAutoContext.Protocol.UNKNOWN,
                PlaybackAutoContext.StreamKind.UNKNOWN,
                PlaybackAutoContext.PathKind.UNKNOWN).apply());
    }

    @Test
    public void wholeMediaUsesRemainingDuration() {
        MpvPreloadCachePolicy.Decision decision = resolve(
                false, true, 30, 64 * MIB, 0, 128 * MIB,
                600_000, 3_600_000,
                PlaybackAutoContext.Protocol.PROGRESSIVE_HTTP,
                PlaybackAutoContext.StreamKind.VOD,
                PlaybackAutoContext.PathKind.REMOTE);

        assertTrue(decision.apply());
        assertEquals(3_000, decision.targetSeconds());
    }

    @Test
    public void knownDurationAtEndDoesNotExtendCache() {
        MpvPreloadCachePolicy.Decision decision = resolve(
                false, true, 30, 64 * MIB, 60, 128 * MIB,
                3_600_000, 3_600_000,
                PlaybackAutoContext.Protocol.PROGRESSIVE_HTTP,
                PlaybackAutoContext.StreamKind.VOD,
                PlaybackAutoContext.PathKind.REMOTE);

        assertFalse(decision.apply());
        assertEquals(MpvPreloadCachePolicy.Reason.ALREADY_AHEAD,
                decision.reason());
    }

    @Test
    public void segmentedAndLiveResourcesKeepTheirNormalCacheTarget() {
        assertFalse(resolve(
                false, true, 30, 64 * MIB, 300, 128 * MIB,
                0, 3_600_000,
                PlaybackAutoContext.Protocol.HLS,
                PlaybackAutoContext.StreamKind.VOD,
                PlaybackAutoContext.PathKind.REMOTE).apply());
        assertFalse(resolve(
                false, true, 30, 64 * MIB, 300, 128 * MIB,
                0, 3_600_000,
                PlaybackAutoContext.Protocol.PROGRESSIVE_HTTP,
                PlaybackAutoContext.StreamKind.LIVE,
                PlaybackAutoContext.PathKind.REMOTE).apply());
    }

    @Test
    public void targetNeverShrinksTheNormalCache() {
        MpvPreloadCachePolicy.Decision decision = resolve(
                false, true, 300, 256 * MIB, 60, 128 * MIB,
                0, 3_600_000,
                PlaybackAutoContext.Protocol.PROGRESSIVE_HTTP,
                PlaybackAutoContext.StreamKind.VOD,
                PlaybackAutoContext.PathKind.REMOTE);

        assertFalse(decision.apply());
        assertEquals(300, decision.targetSeconds());
        assertEquals(256 * MIB, decision.targetBytes());
    }

    private static MpvPreloadCachePolicy.Decision resolve(
            boolean paused,
            boolean pauseAllowed,
            int baselineSeconds,
            long baselineBytes,
            int aheadSeconds,
            long preloadCapacityBytes,
            long positionMs,
            long durationMs,
            PlaybackAutoContext.Protocol protocol,
            PlaybackAutoContext.StreamKind streamKind,
            PlaybackAutoContext.PathKind playerPath) {
        return MpvPreloadCachePolicy.resolve(
                new MpvPreloadCachePolicy.Request(
                        paused, true, pauseAllowed, true, true,
                        protocol, streamKind, playerPath,
                        baselineSeconds, baselineBytes,
                        aheadSeconds, preloadCapacityBytes,
                        positionMs, durationMs));
    }
}
