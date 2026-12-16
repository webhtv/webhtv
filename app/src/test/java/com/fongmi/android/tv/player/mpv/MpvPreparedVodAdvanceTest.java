package com.fongmi.android.tv.player.engine;

import androidx.media3.mpvplayer.MpvPlayer;
import androidx.media3.mpvplayer.VodMpvQueueTransport;
import com.fongmi.android.tv.api.SiteApi;
import com.fongmi.android.tv.bean.Result;
import com.fongmi.android.tv.player.PlayerManager;
import com.fongmi.android.tv.player.mpv.MpvSoftwareFallbackPolicy;
import org.junit.Before;
import org.junit.Test;

import java.lang.reflect.Field;
import java.util.HashSet;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import okhttp3.Headers;
import okhttp3.HttpUrl;

import static org.junit.Assert.*;

@org.robolectric.annotation.ConscryptMode(org.robolectric.annotation.ConscryptMode.Mode.OFF)
@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner.class)
@org.robolectric.annotation.Config(sdk = 28, manifest = org.robolectric.annotation.Config.NONE,
        application = android.app.Application.class)
@SuppressWarnings("unchecked")
public class MpvPreparedVodAdvanceTest {
    private MpvPlayerEngine engine;
    private MpvPlayerEngine.VodOwnership ownership;
    private PlaySpec next;
    private AtomicInteger closes;
    private VodMpvQueueTransport transport;

    @Before
    public void setUp() throws Exception {
        com.github.catvod.Init.set(org.robolectric.RuntimeEnvironment.getApplication());
        engine = allocate(MpvPlayerEngine.class);
        closes = new AtomicInteger();
        ownership = new MpvPlayerEngine.VodOwnership(value -> closes.incrementAndGet());
        set(engine, "vodOwnership", ownership);
        set(engine, "player", allocate(MpvPlayer.class));
        next = allocate(PlaySpec.class);
        set(next, "url", "https://media.example/next.mp4");
        set(next, "headers", Map.of("User-Agent", "fixture"));
        Result result = allocate(Result.class);
        set(next, "parseResult", result);
        Field prepared = SiteApi.class.getDeclaredField("PREPARED_MEDIA");
        prepared.setAccessible(true);
        ((Map<Result, Boolean>) prepared.get(null)).put(result, true);
        transport = allocate(VodMpvQueueTransport.class);
        set(transport, "upstream", HttpUrl.get(next.getUrl()));
        set(transport, "headers", Headers.of(next.getHeaders()));
        set(transport, "active", new HashSet<>());
        set(transport, "variantAdTimelines", new java.util.concurrent.ConcurrentHashMap<>());
        set(transport, "playbackUrl", "http://127.0.0.1:12345/mpv-vod-queue/01234567-1234-1234-1234-0123456789ab/index.mp4");
    }

    @Test
    public void vulkanFallbackRejectsPreparedAdvanceWithoutCallingEngineOrConsumingLease() throws Exception {
        PlayerManager manager = allocate(PlayerManager.class);
        RecordingMpvPlayerEngine recording = allocate(RecordingMpvPlayerEngine.class);
        set(manager, "engine", recording);
        set(manager, "mpvSoftwareFallback", new MpvSoftwareFallbackPolicy());
        set(manager, "mpvVulkanOpenGlFallbackForItem", true);

        assertEquals(PlayerEngine.VodAdvanceResult.REJECTED,
                manager.advancePreparedVod(next, "next", transport));
        assertEquals("prepared MPV advance must be rejected before engine ownership transfer",
                0, recording.calls);
        assertNull("rejected queue transport must remain unclaimed", recording.receivedTransport);
        assertEquals("rejected queue transport must remain open", false, field(transport, "closed"));
        assertEquals("no prepared lease may be closed on rejection", 0, closes.get());
    }

    @Test
    public void preparedDecoderOptionsAreItemLocalAndManualSelectionClearsOwnership() throws Exception {
        var context = org.robolectric.RuntimeEnvironment.getApplication();
        var hard = new MpvPlayer(context, androidx.media3.mpvplayer.MpvPlayerConfig.builder(context).hwdec("mediacodec-copy").build());
        var soft = new MpvPlayer(context, androidx.media3.mpvplayer.MpvPlayerConfig.builder(context).hwdec("no").build());
        var options = Map.of("hwdec", "mediacodec-copy", "hwdec-software-fallback", "3",
                "vd-lavc-fast", "no", "vd-lavc-threads", "0", "vd-lavc-skiploopfilter", "default");
        try {
            set(hard, "decoderOptions", options);
            set(engine, "player", hard);
            set(engine, "decode", PlayerEngine.HARD);
            engine.beginAutomaticSoftwareRecovery();
            assertEquals(PlayerEngine.SOFT, engine.getDecode());
            assertEquals(options, field(engine, "automaticRecoveryOptions"));
            soft.setPreparedVodDecoderOptions(options);
            assertEquals("no", field(soft, "requestedHwdec"));
            assertFalse(soft.hasPreparedVodDecoderOptions());
            assertTrue(soft.usePreparedVodDecoderOptions());
            assertEquals("mediacodec-copy", field(soft, "requestedHwdec"));
            assertEquals("3", soft.decoderOptionsForNextItem().get("hwdec-software-fallback"));
            set(soft, "observedHwdecCurrent", true);
            set(soft, "cachedHwdecCurrent", "no");
            set(engine, "player", soft);
            set(engine, "decode", PlayerEngine.HARD);
            assertFalse("actual software must still deny hardware-only output", engine.isHardwareOutputEligible());
            engine.setDecode(PlayerEngine.SOFT);
            assertTrue(((Map<?, ?>) field(engine, "automaticRecoveryOptions")).isEmpty());
            assertFalse("manual SOFT has no prepared restoration", soft.usePreparedVodDecoderOptions());
        } finally { hard.release(); soft.release(); }
    }

    @Test
    @org.robolectric.annotation.LooperMode(org.robolectric.annotation.LooperMode.Mode.PAUSED)
    public void declaredSubtitleTrackPublicationCannotBeStarvedByStartupFrameRateUpdates() throws Exception {
        var context = org.robolectric.RuntimeEnvironment.getApplication();
        var player = new MpvPlayer(context, androidx.media3.mpvplayer.MpvPlayerConfig.builder(context).build());
        var subtitle = new androidx.media3.common.MediaItem.SubtitleConfiguration.Builder(android.net.Uri.parse("https://media.example/next.srt"))
                .setMimeType("application/x-subrip").build();
        var item = new androidx.media3.common.MediaItem.Builder().setUri("https://media.example/next.mp4")
                .setSubtitleConfigurations(java.util.List.of(subtitle)).build();
        var schedule = MpvPlayer.class.getDeclaredMethod("scheduleTrackRefresh", String.class); schedule.setAccessible(true);
        var looper = org.robolectric.shadows.ShadowLooper.shadowMainLooper();
        try {
            player.setMediaItem(item);
            set(player, "fileLoaded", true); set(player, "playbackRestarted", true);
            set(player, "fileLoadedAtElapsedRealtimeMs", android.os.SystemClock.elapsedRealtime());
            schedule.invoke(player, "track-list");
            looper.idleFor(java.time.Duration.ofMillis(60));
            schedule.invoke(player, "estimated-vf-fps");
            looper.idleFor(java.time.Duration.ofMillis(61));
            assertEquals("known successor subtitle must publish on the existing 120ms deadline, not be repeatedly postponed", false,
                    field(player, "trackRefreshScheduled"));
            player.setMediaItem(androidx.media3.common.MediaItem.fromUri("https://media.example/plain.mp4"));
            set(player, "fileLoaded", true); set(player, "playbackRestarted", true);
            set(player, "fileLoadedAtElapsedRealtimeMs", android.os.SystemClock.elapsedRealtime());
            schedule.invoke(player, "track-list");
            looper.idleFor(java.time.Duration.ofMillis(121));
            assertEquals("ordinary no-sidecar startup keeps its existing debounce", true, field(player, "trackRefreshScheduled"));
        } finally { player.release(); }
    }

    @Test public void declaredSubtitlesPrepareDirectOsdBeforeLoadWithoutSelectingOrPersistingIt() throws Exception {
        var context = org.robolectric.RuntimeEnvironment.getApplication();
        var player = new MpvPlayer(context, androidx.media3.mpvplayer.MpvPlayerConfig.builder(context).vo("mediacodec_embed").build());
        var subtitle = new androidx.media3.common.MediaItem.SubtitleConfiguration.Builder(android.net.Uri.parse("https://media.example/next.srt"))
                .setMimeType("application/x-subrip").build();
        var item = new androidx.media3.common.MediaItem.Builder().setUri("https://media.example/next.mp4")
                .setSubtitleConfigurations(java.util.List.of(subtitle)).build();
        var prepare = MpvPlayer.class.getDeclaredMethod("prepareDeclaredSubtitleSurface"); prepare.setAccessible(true);
        try {
            player.setMediaItem(item); prepare.invoke(player);
            assertEquals(true, field(player, "osdSurfaceRequested"));
            assertEquals(true, field(player, "osdSurfaceUsedForCurrentMedia"));
            assertEquals(false, field(player, "initialOsdSurfaceRequested"));
            assertEquals(false, field(player, "initialTrackSelectionGateActive"));
            assertNull(field(player, "initialSubtitleTrackId"));
            player.setMediaItem(item.buildUpon().setUri("https://media.example/episode3.mp4").build());
            assertEquals("a declared-subtitle replacement must not detach OSD before openCurrent", true, field(player, "osdSurfaceRequested"));
            player.setMediaItem(androidx.media3.common.MediaItem.fromUri("https://media.example/plain.mp4"));
            prepare.invoke(player);
            assertEquals("one item's declared subtitle does not create an OSD for unrelated plain media", false, field(player, "osdSurfaceRequested"));
            player.setInitialOsdSurfaceRequested(true);
            player.setMediaItem(androidx.media3.common.MediaItem.fromUri("https://media.example/saved-preference.mp4"));
            prepare.invoke(player);
            assertEquals("saved subtitle surface requests remain authoritative", true, field(player, "osdSurfaceRequested"));
        } finally { player.release(); }
        var gpu = new MpvPlayer(context, androidx.media3.mpvplayer.MpvPlayerConfig.builder(context).vo("gpu").build());
        try {
            gpu.setMediaItem(item); prepare.invoke(gpu);
            assertEquals("GPU renders subtitles without a separate direct-output OSD", false, field(gpu, "osdSurfaceRequested"));
        } finally { gpu.release(); }
    }

    @Test public void queuedMpvReadPermissionUsesFreshNativeStateRatherThanAUiTickDeadline() throws Exception {
        org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofSeconds(3));
        long now = android.os.SystemClock.elapsedRealtime();
        var context = org.robolectric.RuntimeEnvironment.getApplication();
        var player = new MpvPlayer(context, androidx.media3.mpvplayer.MpvPlayerConfig.builder(context).build());
        String uri = "http://127.0.0.1:5003/proxy/current";
        var current = androidx.media3.common.MediaItem.fromUri(uri);
        player.setMediaItem(current);
        set(player, "currentPlayableUri", uri); set(player, "fileLoaded", true);
        set(player, "cachedDurationMs", 75_697L); set(player, "cachedPositionMs", 74_100L);
        set(player, "playWhenReady", true); set(player, "loading", false);
        set(player, "playbackState", androidx.media3.common.Player.STATE_READY);
        set(player, "videoFrameSubmitted", true);
        var proof = field(player, "localProxyTailProof");
        var update = proof.getClass().getMethod("update", long.class, String.class, String.class, long.class);
        update.invoke(proof, 0L, uri, "{\"eof-cached\":true,\"seekable-ranges\":[{\"start\":0,\"end\":75.67}]}", now);
        var scheduler = new com.fongmi.android.tv.player.exo.NextEpisodePreload();
        org.robolectric.util.ReflectionHelpers.setField(scheduler, "player", player);
        org.robolectric.util.ReflectionHelpers.setField(scheduler, "current", current);
        org.robolectric.util.ReflectionHelpers.setField(scheduler, "localProxyOrigin", uri);
        org.robolectric.util.ReflectionHelpers.setField(scheduler, "sampledAt", now - 2_000);
        var gate = scheduler.getClass().getDeclaredMethod("localProxySampleCurrent", long.class); gate.setAccessible(true);
        try {
            assertEquals("fresh native EOF evidence is independent of the UI ticker", true, gate.invoke(scheduler, now));
            set(player, "firstVideoFrameReported", true);
            var handle = MpvPlayer.class.getDeclaredMethod("handleProperty", String.class, Object.class); handle.setAccessible(true);
            handle.invoke(player, "video-frame-submitted", false);
            assertEquals("same-media output epoch reset must not revoke a proved queued tail after a real first frame", true, gate.invoke(scheduler, now));
            set(player, "firstVideoFrameReported", false);
            assertEquals("an item with no first frame must still be denied", false, gate.invoke(scheduler, now));
            set(player, "firstVideoFrameReported", true);
            set(player, "playWhenReady", false); assertEquals(false, gate.invoke(scheduler, now));
            set(player, "playWhenReady", true); set(player, "cachedNativeSeeking", true); assertEquals(false, gate.invoke(scheduler, now));
            set(player, "cachedNativeSeeking", false);
            org.robolectric.util.ReflectionHelpers.setField(scheduler, "current", androidx.media3.common.MediaItem.fromUri(uri + "other"));
            assertEquals(false, gate.invoke(scheduler, now));
            org.robolectric.util.ReflectionHelpers.setField(scheduler, "current", current);
            org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofSeconds(6));
            assertEquals("native proof is still bounded, not a permanent permit", false,
                    gate.invoke(scheduler, android.os.SystemClock.elapsedRealtime()));
        } finally { player.release(); }
    }

    @Test
    @org.robolectric.annotation.LooperMode(org.robolectric.annotation.LooperMode.Mode.PAUSED)
    public void onlyCurrentTerminalVideoDecoderFailureIsReportedForImmediateRecovery() throws Exception {
        var context = org.robolectric.RuntimeEnvironment.getApplication();
        var player = new MpvPlayer(context, androidx.media3.mpvplayer.MpvPlayerConfig.builder(context).hwdec("mediacodec").build());
        var errors = new java.util.ArrayList<androidx.media3.common.PlaybackException>();
        player.addListener(new androidx.media3.common.Player.Listener() {
            @Override public void onPlayerError(androidx.media3.common.PlaybackException error) { errors.add(error); }
        });
        try {
            player.setMediaItem(androidx.media3.common.MediaItem.fromUri("http://127.0.0.1:5000/proxy/owned"));
            set(player, "recoveryVideoTrack", true);
            player.logMessage("vd", 20, "Could not open codec.\n");
            player.logMessage("vd", 30, "Decoder init failed for hevc\n");
            player.logMessage("ad", 20, "Failed to initialize a decoder for codec 'aac'.\n");
            assertTrue("individual candidates and audio failures are not terminal video errors", errors.isEmpty());
            Thread stale = new Thread(() -> player.logMessage("vd", 20, "Failed to initialize a decoder for codec 'hevc'.\n"));
            stale.start(); stale.join();
            ((java.util.concurrent.atomic.AtomicLong) field(player, "propertyGeneration")).incrementAndGet();
            org.robolectric.shadows.ShadowLooper.shadowMainLooper().idle();
            assertTrue("old generation failures never replace the new item", errors.isEmpty());
            player.setTrackSelection(androidx.media3.common.C.TRACK_TYPE_VIDEO, "no");
            player.logMessage("vd", 20, "Failed to initialize a decoder for codec 'hevc'.\n");
            assertTrue("user-disabled video is respected", errors.isEmpty());
            player.setTrackSelection(androidx.media3.common.C.TRACK_TYPE_VIDEO, "auto");
            var seekState = field(player, "seekPositionState");
            var beginSeek = seekState.getClass().getDeclaredMethod("begin", long.class, long.class);
            beginSeek.setAccessible(true);
            beginSeek.invoke(seekState, 10_000L, android.os.SystemClock.elapsedRealtime());
            player.logMessage("vd", 20, "Failed to initialize a decoder for codec 'hevc'.\n");
            assertTrue("pending seek blocks fast recovery before native seeking is observed", errors.isEmpty());
            var clearSeek = seekState.getClass().getDeclaredMethod("clear");
            clearSeek.setAccessible(true);
            clearSeek.invoke(seekState);
            player.logMessage("vd", 20, "Failed to initialize a decoder for codec 'hevc'.\n");
            assertEquals("terminal video init failure is delivered without READY or elapsed watchdog", 1, errors.size());
            assertEquals(androidx.media3.common.PlaybackException.ERROR_CODE_DECODER_INIT_FAILED, errors.get(0).errorCode);
            player.logMessage("vd", 20, "Failed to initialize a decoder for codec 'hevc'.\n");
            assertEquals(1, errors.size());
        } finally { player.release(); }
    }

    @Test
    @org.robolectric.annotation.LooperMode(org.robolectric.annotation.LooperMode.Mode.PAUSED)
    public void mediaReplacementInvalidatesTerminalLogsBeforeNativeStartFile() throws Exception {
        var context = org.robolectric.RuntimeEnvironment.getApplication();
        var player = new MpvPlayer(context, androidx.media3.mpvplayer.MpvPlayerConfig.builder(context).hwdec("mediacodec").build());
        var errors = new java.util.ArrayList<androidx.media3.common.PlaybackException>();
        player.addListener(new androidx.media3.common.Player.Listener() {
            @Override public void onPlayerError(androidx.media3.common.PlaybackException error) { errors.add(error); }
        });
        try {
            var item = androidx.media3.common.MediaItem.fromUri("http://127.0.0.1:5000/proxy/owned");
            player.setMediaItem(item);
            set(player, "recoveryVideoTrack", true);
            long generation = ((java.util.concurrent.atomic.AtomicLong) field(player, "propertyGeneration")).get();
            Thread stale = new Thread(() -> player.logMessage("vd", 20, "Failed to initialize a decoder for codec 'hevc'.\n"));
            stale.start(); stale.join();
            player.setMediaItem(item);
            set(player, "recoveryVideoTrack", true);
            assertEquals("Java replacement precedes native START_FILE", generation,
                    ((java.util.concurrent.atomic.AtomicLong) field(player, "propertyGeneration")).get());
            org.robolectric.shadows.ShadowLooper.shadowMainLooper().idle();
            assertTrue("old terminal logs must not fail the replaced media, even when reusing its item", errors.isEmpty());
            player.logMessage("vd", 20, "Failed to initialize a decoder for codec 'hevc'.\n");
            assertEquals("a current media terminal failure still recovers immediately", 1, errors.size());
        } finally { player.release(); }
    }

    @Test public void mpvRecoveryEpochObservesEventsBetweenPeriodicSamples() throws Exception {
        var context = org.robolectric.RuntimeEnvironment.getApplication();
        var player = new MpvPlayer(context, androidx.media3.mpvplayer.MpvPlayerConfig.builder(context).build());
        try {
            player.setMediaItem(androidx.media3.common.MediaItem.fromUri("https://media.example/clip.mp4"));
            long initial = player.videoRecoveryInterruption();
            var ready = MpvPlayer.class.getDeclaredMethod("handleSetPlayWhenReady", boolean.class); ready.setAccessible(true);
            ready.invoke(player, true); ready.invoke(player, false); ready.invoke(player, true);
            assertTrue(player.videoRecoveryInterruption() > initial); initial = player.videoRecoveryInterruption();
            player.setTrackSelection(androidx.media3.common.C.TRACK_TYPE_VIDEO, "no");
            player.setTrackSelection(androidx.media3.common.C.TRACK_TYPE_VIDEO, "auto");
            assertTrue(player.videoRecoveryInterruption() > initial); initial = player.videoRecoveryInterruption();
            var seek = MpvPlayer.class.getDeclaredMethod("seekToPosition", long.class, boolean.class); seek.setAccessible(true);
            seek.invoke(player, 10000L, false);
            assertTrue(player.videoRecoveryInterruption() > initial); initial = player.videoRecoveryInterruption();
            var property = MpvPlayer.class.getDeclaredMethod("handleProperty", String.class, Object.class); property.setAccessible(true);
            property.invoke(player, "seeking", true); property.invoke(player, "seeking", false);
            assertTrue(player.videoRecoveryInterruption() > initial);
        } finally { player.release(); }
    }

    @Test public void mpvReadyWithoutSubmittedVideoIsRecoverableUnlessUserDisabledIt() throws Exception {
        var context = org.robolectric.RuntimeEnvironment.getApplication();
        var player = new MpvPlayer(context, androidx.media3.mpvplayer.MpvPlayerConfig.builder(context).build());
        var video = new androidx.media3.common.Format.Builder().setSampleMimeType("video/hevc").build();
        var tracks = new androidx.media3.common.Tracks(java.util.List.of(new androidx.media3.common.Tracks.Group(
                new androidx.media3.common.TrackGroup("video", video), false,
                new int[]{androidx.media3.common.C.FORMAT_HANDLED}, new boolean[]{false})));
        var eligible = MpvPlayer.class.getMethod("hasMissingVideoOutput");
        try {
            player.setMediaItem(androidx.media3.common.MediaItem.fromUri("http://127.0.0.1:5000/proxy/owned"));
            set(player, "fileLoaded", true); set(player, "playbackRestarted", true);
            set(player, "playWhenReady", true); set(player, "loading", false);
            set(player, "playbackState", androidx.media3.common.Player.STATE_READY); set(player, "currentTracks", tracks);
            set(player, "cachedPositionMs", 10_000L);
            assertEquals("recovery samples native callbacks, not extrapolated UI progress", 10_000L, player.observedVideoRecoveryPositionMs());
            assertEquals("unselected HEVC after native vid=no must still count as video input", true, eligible.invoke(player));
            set(player, "videoFrameSubmitted", true); assertEquals(false, eligible.invoke(player));
            set(player, "videoFrameSubmitted", false); set(player, "playWhenReady", false); assertEquals(false, eligible.invoke(player));
            set(player, "playWhenReady", true); set(player, "cachedNativeSeeking", true); assertEquals(false, eligible.invoke(player));
            set(player, "cachedNativeSeeking", false); set(player, "currentTracks", androidx.media3.common.Tracks.EMPTY); assertEquals(false, eligible.invoke(player));
            set(player, "currentTracks", tracks);
            player.setTrackSelection(androidx.media3.common.C.TRACK_TYPE_VIDEO, "no");
            set(player, "currentTracks", tracks);
            assertEquals("explicit user-disabled video is not a decoder failure", false, eligible.invoke(player));
            player.setTrackSelection(androidx.media3.common.C.TRACK_TYPE_VIDEO, "auto");
            set(player, "currentTracks", tracks); assertEquals(true, eligible.invoke(player));
        } finally { player.release(); }
    }

    @Test public void wholeNativeNodeProtectsOnlyTheSameUnseekingProxyInput() throws Exception {
        var context = org.robolectric.RuntimeEnvironment.getApplication();
        var player = new MpvPlayer(context, androidx.media3.mpvplayer.MpvPlayerConfig.builder(context).build());
        String uri = "http://127.0.0.1:5000/cenc/owned/video.mp4";
        player.setMediaItem(androidx.media3.common.MediaItem.fromUri(uri));
        set(player, "currentPlayableUri", uri); set(player, "fileLoaded", true);
        set(player, "cachedDurationMs", 100_000L); set(player, "cachedPositionMs", 20_000L);
        var covers = MpvPlayer.class.getMethod("hasLocalProxyTailCoverage", String.class);
        player.eventPropertyNode("demuxer-cache-state", "{\"eof-cached\":true,\"seekable-ranges\":[{\"start\":0,\"end\":99.97}]}");
        org.robolectric.shadows.ShadowLooper.shadowMainLooper().idle();
        assertEquals(true, covers.invoke(player, uri));
        assertEquals(false, covers.invoke(player, uri + "other"));
        player.eventProperty("seeking", true);
        org.robolectric.shadows.ShadowLooper.shadowMainLooper().idle();
        assertEquals(false, covers.invoke(player, uri));
        player.eventProperty("seeking", false);
        org.robolectric.shadows.ShadowLooper.shadowMainLooper().idle();
        assertEquals("seek invalidation requires a new native range snapshot", false, covers.invoke(player, uri));
    }

    @Test
    public void rawWithoutOwnedTransportNeverStartsUnrestrictedUrl() {
        reject(next, "next", null);
    }

    @Test
    public void pendingSpecIdAndProtectedUriMustMatchExactly() throws Exception {
        var pending = new MpvPlayerEngine.ProtectedVod(next, "next", transport.playbackUrl(), transport);
        ownership.pending = pending;
        reject(allocate(PlaySpec.class), "next", null);
        reject(next, "other", null);
        ownership.pending = new MpvPlayerEngine.ProtectedVod(next, "next", "other", transport);
        reject(next, "next", null);
        assertEquals("other", ownership.pending.uri());
    }

    @Test
    public void unprojectedSourceAndEmptyIdentityRejectWithoutTakingCallerLease() throws Exception {
        reject(next, null, transport);
        reject(next, "", transport);
        reject(null, "next", transport);
        set(next, "parseResult", allocate(Result.class));
        reject(next, "next", transport);
    }

    @Test
    public void differentSourceHeadersClosedOrUnstartedLeaseCannotSubstitute() throws Exception {
        set(transport, "upstream", HttpUrl.get("https://media.example/other.mp4"));
        reject(next, "next", transport);
        set(transport, "upstream", HttpUrl.get(next.getUrl()));
        set(transport, "headers", Headers.of("User-Agent", "other"));
        reject(next, "next", transport);
        set(transport, "headers", Headers.of(next.getHeaders()));
        set(transport, "closed", true);
        reject(next, "next", transport);
        set(transport, "closed", false);
        set(transport, "playbackUrl", null);
        reject(next, "next", transport);
    }

    @Test
    public void queuedOrActiveLeaseCannotBePassedAgainAsFreshDraft() throws Exception {
        ownership.pending = new MpvPlayerEngine.ProtectedVod(next, "next", transport.playbackUrl(), transport);
        reject(next, "next", transport);
        ownership.pending = null;
        ownership.active = new MpvPlayerEngine.ProtectedVod(next, "next", transport.playbackUrl(), transport);
        reject(next, "other", transport);
    }

    @Test
    public void freshProtectedLeaseUsesRealNormalMediaResetAndActiveSlot() throws Exception {
        sourceCredentials();
        var context = org.robolectric.RuntimeEnvironment.getApplication();
        var player = new MpvPlayer(context, androidx.media3.mpvplayer.MpvPlayerConfig.builder(context).build());
        set(engine, "player", player);
        set(engine, "decode", PlayerEngine.SOFT);
        player.setPreparedVodDecoderOptions(Map.of("hwdec", "mediacodec-copy", "hwdec-software-fallback", "3"));
        assertEquals(PlayerEngine.VodAdvanceResult.REJECTED, engine.advancePreparedVod(null, "next", transport));
        assertEquals(PlayerEngine.SOFT, engine.getDecode());
        assertFalse(player.hasPreparedVodDecoderOptions());
        set(next, "key", "source-key");
        set(next, "metadata", androidx.media3.common.MediaMetadata.EMPTY);
        assertEquals(PlayerEngine.VodAdvanceResult.STARTED, engine.advancePreparedVod(next, "next", transport));
        if (!engine.hasProtectedVodLease(next)) {
            org.robolectric.shadows.ShadowLooper.shadowMainLooper().idle();
            fail("accepted start failed: " + player.getPlayerError());
        }
        assertEquals(PlayerEngine.HARD, engine.getDecode());
        assertEquals("mediacodec-copy", field(player, "requestedHwdec"));
        assertEquals("3", player.decoderOptionsForNextItem().get("hwdec-software-fallback"));
        assertEquals("next", player.getCurrentMediaItem().mediaId);
        assertProtectedMetadata(player.getCurrentMediaItem());
        assertEquals(transport.playbackUrl(), player.getCurrentMediaItem().localConfiguration.uri.toString());
        assertSame(next, field(engine, "spec"));
        assertEquals(0, closes.get());
        engine.cancelProtectedVod();
        assertEquals(0, closes.get());
        ownership.clear();
        ownership.clear();
        assertEquals(1, closes.get());
    }

    @Test
    public void matchingPendingLeaseUsesRealNormalStartWithoutClosingOnCancel() throws Exception {
        sourceCredentials();
        var context = org.robolectric.RuntimeEnvironment.getApplication();
        var player = new MpvPlayer(context, androidx.media3.mpvplayer.MpvPlayerConfig.builder(context).build());
        set(engine, "player", player);
        engine.setDecode(PlayerEngine.SOFT);
        set(next, "key", "source-key");
        set(next, "metadata", androidx.media3.common.MediaMetadata.EMPTY);
        ownership.pending = new MpvPlayerEngine.ProtectedVod(next, "next", transport.playbackUrl(), transport);
        assertEquals(PlayerEngine.VodAdvanceResult.STARTED, engine.advancePreparedVod(next, "next", null));
        assertNull(ownership.pending);
        assertEquals("manual software is not automatically restored", PlayerEngine.SOFT, engine.getDecode());
        if (!engine.hasProtectedVodLease(next)) {
            org.robolectric.shadows.ShadowLooper.shadowMainLooper().idle();
            fail("accepted start failed: " + player.getPlayerError());
        }
        assertEquals("next", player.getCurrentMediaItem().mediaId);
        assertProtectedMetadata(player.getCurrentMediaItem());
        assertEquals(0, closes.get());
        engine.cancelProtectedVod();
        assertEquals(0, closes.get());
        ownership.clear();
        assertEquals(1, closes.get());
    }

    @Test
    public void acceptedSynchronousFailurePostsErrorAndReleasesOwnedLeaseOnce() throws Exception {
        var context = org.robolectric.RuntimeEnvironment.getApplication();
        var player = new MpvPlayer(context, androidx.media3.mpvplayer.MpvPlayerConfig.builder(context).build());
        set(engine, "player", player);
        set(next, "key", "source-key");
        set(next, "metadata", androidx.media3.common.MediaMetadata.EMPTY);
        // A broken ad-plan binding fails after setMediaItem, so it is accepted, not a cold retry.
        set(transport, "variantAdTimelines", null);
        assertEquals(PlayerEngine.VodAdvanceResult.STARTED, engine.advancePreparedVod(next, "next", transport));
        assertFalse(engine.hasProtectedVodLease(next));
        assertEquals(0, closes.get());
        org.robolectric.shadows.ShadowLooper.shadowMainLooper().idle();
        assertNotNull(player.getPlayerError());
        assertEquals(1, closes.get());
        ownership.clear();
        ownership.clear();
        assertEquals(1, closes.get());
    }

    @Test
    public void sourceMatchingIgnoresOnlyTransportOwnedHeadersAndRejectsCredentialChanges() {
        assertTrue(transport.matchesPreparedSource(next.getUrl(), Map.of("User-Agent", "fixture", "Range", "bytes=0-1")));
        assertFalse(transport.matchesPreparedSource(next.getUrl(), Map.of("User-Agent", "fixture", "Authorization", "secret")));
        assertFalse(transport.matchesPreparedSource(null, next.getHeaders()));
    }

    private void sourceCredentials() throws Exception {
        set(next, "headers", Map.of("User-Agent", "fixture-agent", "Authorization", "Bearer fixture-token",
                "Cookie", "fixture-session", "Referer", "https://media.example/origin"));
        set(transport, "headers", Headers.of(next.getHeaders()));
    }

    private void assertProtectedMetadata(androidx.media3.common.MediaItem item) {
        assertEquals(transport.playbackUrl(), item.requestMetadata.mediaUri.toString());
        assertNotNull("protected startup retains internal provenance", item.requestMetadata.extras);
        assertTrue(item.requestMetadata.extras.getBoolean(SiteApi.PREPARED_TRANSPORT));
        assertEquals(java.util.Set.of(SiteApi.PREPARED_TRANSPORT), item.requestMetadata.extras.keySet());
        for (String header : next.getHeaders().keySet())
            assertFalse("origin header must not reach loopback metadata: " + header, item.requestMetadata.extras.containsKey(header));
    }

    private void reject(PlaySpec target, String id, VodMpvQueueTransport lease) {
        assertEquals(PlayerEngine.VodAdvanceResult.REJECTED, engine.advancePreparedVod(target, id, lease));
        assertEquals(0, closes.get());
    }

    private static <T> T allocate(Class<T> type) throws Exception {
        Class<?> unsafe = Class.forName("sun.misc.Unsafe");
        Field field = unsafe.getDeclaredField("theUnsafe");
        field.setAccessible(true);
        return type.cast(unsafe.getMethod("allocateInstance", Class.class).invoke(field.get(null), type));
    }

    @Test
    public void decoderLoadOptionsUseMpvUtf8LengthQuoting() throws Exception {
        var encode = MpvPlayer.class.getDeclaredMethod("encodeLoadOption", String.class, String.class);
        encode.setAccessible(true);
        assertEquals("hwdec=%26%mediacodec,mediacodec-copy", encode.invoke(null, "hwdec", "mediacodec,mediacodec-copy"));
        assertEquals("x=%5%中,%", encode.invoke(null, "x", "中,%"));
    }

    @Test
    @org.robolectric.annotation.LooperMode(org.robolectric.annotation.LooperMode.Mode.PAUSED)
    public void effectiveConfigRefusalSurvivesMediaResetBeforeFileLoaded() throws Exception {
        for (String guard : new String[]{"configuredSoftwareFallbackDisabled", "configuredVideoDisabled"}) {
            var context = org.robolectric.RuntimeEnvironment.getApplication();
            var player = new MpvPlayer(context, androidx.media3.mpvplayer.MpvPlayerConfig.builder(context).hwdec("mediacodec").build());
            try {
                set(player, guard, true);
                player.setMediaItem(androidx.media3.common.MediaItem.fromUri("https://example.invalid/video"));
                player.logMessage("vd", 20, "Failed to initialize a decoder for codec 'hevc'.\n");
                set(player, "recoveryVideoTrack", true);
                var replay = MpvPlayer.class.getDeclaredMethod("replayDeferredVideoDecoderFailure");
                replay.setAccessible(true);
                replay.invoke(player);
                player.logMessage("vd", 20, "Failed to initialize a decoder for codec 'hevc'.\n");
                org.robolectric.shadows.ShadowLooper.shadowMainLooper().idle();
                assertNull(guard, player.getPlayerError());
                assertFalse(guard, player.canRecoverVideoDecode());
            } finally { player.release(); }
        }
    }

    @Test
    @org.robolectric.annotation.LooperMode(org.robolectric.annotation.LooperMode.Mode.PAUSED)
    public void terminalFailureBeforeMotionMetadataIsRetainedUntilConfirmed() throws Exception {
        var context = org.robolectric.RuntimeEnvironment.getApplication();
        var player = new MpvPlayer(context, androidx.media3.mpvplayer.MpvPlayerConfig.builder(context).hwdec("mediacodec").build());
        try {
            player.setMediaItem(androidx.media3.common.MediaItem.fromUri("https://example.invalid/video"));
            player.logMessage("vd", 20, "Failed to initialize a decoder for codec 'hevc'.\n");
            org.robolectric.shadows.ShadowLooper.shadowMainLooper().idle();
            assertNull("unknown motion metadata cannot cause recovery", player.getPlayerError());
            assertNotNull("terminal evidence must survive metadata arrival order", field(player, "deferredVideoDecoderFailure"));
            set(player, "recoveryVideoTrack", true);
            var replay = MpvPlayer.class.getDeclaredMethod("replayDeferredVideoDecoderFailure");
            replay.setAccessible(true);
            replay.invoke(player);
            org.robolectric.shadows.ShadowLooper.shadowMainLooper().idle();
            assertNotNull("confirmed motion video replays the retained terminal evidence", player.getPlayerError());
        } finally { player.release(); }
    }

    @Test
    @org.robolectric.annotation.LooperMode(org.robolectric.annotation.LooperMode.Mode.PAUSED)
    public void terminalFailureDuringResumeSeekReplaysAfterSeekSettles() throws Exception {
        checkDeferredTerminalFailure("none", true);
    }

    @Test
    @org.robolectric.annotation.LooperMode(org.robolectric.annotation.LooperMode.Mode.PAUSED)
    public void newUserSeekInvalidatesDeferredTerminalFailure() throws Exception {
        checkDeferredTerminalFailure("seek", false);
    }

    @Test
    @org.robolectric.annotation.LooperMode(org.robolectric.annotation.LooperMode.Mode.PAUSED)
    public void mediaReplacementInvalidatesDeferredTerminalFailure() throws Exception {
        checkDeferredTerminalFailure("media", false);
    }

    @Test
    @org.robolectric.annotation.LooperMode(org.robolectric.annotation.LooperMode.Mode.PAUSED)
    public void renderedFrameInvalidatesDeferredTerminalFailure() throws Exception {
        checkDeferredTerminalFailure("frame", false);
    }

    private void checkDeferredTerminalFailure(String invalidation, boolean expected) throws Exception {
        var context = org.robolectric.RuntimeEnvironment.getApplication();
        var player = new MpvPlayer(context, androidx.media3.mpvplayer.MpvPlayerConfig.builder(context).hwdec("mediacodec").build());
        try {
            var item = androidx.media3.common.MediaItem.fromUri("http://127.0.0.1:5000/proxy/owned");
            player.setMediaItem(item, 13_200);
            set(player, "recoveryVideoTrack", true);
            player.eventProperty("seeking", false);
            org.robolectric.shadows.ShadowLooper.shadowMainLooper().idle();
            var state = field(player, "seekPositionState");
            var begin = state.getClass().getDeclaredMethod("begin", long.class, long.class);
            begin.setAccessible(true);
            begin.invoke(state, 13_200L, android.os.SystemClock.elapsedRealtime());
            set(player, "initialSeekPositionMs", androidx.media3.common.C.TIME_UNSET);
            player.logMessage("vd", 20, "Failed to initialize a decoder for codec 'hevc'.\n");
            assertNull("active seek must not recover early", player.getPlayerError());
            if ("seek".equals(invalidation)) player.seekTo(25_000);
            if ("media".equals(invalidation)) player.setMediaItem(item, 13_200);
            if ("frame".equals(invalidation)) set(player, "videoFrameSubmitted", true);
            var settle = MpvPlayer.class.getDeclaredMethod("stabilizedPositionMs", long.class);
            settle.setAccessible(true);
            settle.invoke(player, 13_200L);
            org.robolectric.shadows.ShadowLooper.shadowMainLooper().idle();
            if (expected) {
                assertNotNull("settled resume seek must retain the exhausted decoder failure", player.getPlayerError());
                assertEquals(androidx.media3.common.PlaybackException.ERROR_CODE_DECODER_INIT_FAILED, player.getPlayerError().errorCode);
            } else assertNull("stale or recovered failures must not replay", player.getPlayerError());
        } finally {
            player.release();
        }
    }

    @Test public void combinedRecoveryGuardsRespectQueueUserConfigAndActualDecoder() throws Exception {
        var context = org.robolectric.RuntimeEnvironment.getApplication();
        var player = new MpvPlayer(context, androidx.media3.mpvplayer.MpvPlayerConfig.builder(context).hwdec("mediacodec").build());
        try {
            set(player, "recoveryVideoTrack", true);
            assertTrue(player.canRecoverVideoDecode());
            for (String guard : new String[]{"videoDisabledByUser", "recoveryVideoDisabled", "recoverySoftwareFallbackDisabled", "androidFelActive", "discNavigationActive"}) {
                set(player, guard, true);
                assertFalse(guard, player.canRecoverVideoDecode());
                set(player, guard, false);
                assertTrue(guard + " must not permanently disable an eligible item", player.canRecoverVideoDecode());
            }
            Field queue = MpvPlayer.class.getDeclaredField("vodQueue");
            queue.setAccessible(true);
            queue.set(player, allocate(queue.getType()));
            assertFalse("queued media cannot be destroyed by recovery rebuild", player.canRecoverVideoDecode());
            var synthetic = MpvPlayer.class.getDeclaredMethod("maybeRecoverMissingVideoOutput");
            synthetic.setAccessible(true);
            assertEquals(false, synthetic.invoke(player));
            queue.set(player, null);
            set(player, "observedHwdecCurrent", true);
            set(player, "cachedHwdecCurrent", "no");
            assertFalse("native software decoder must not be retried", player.canRecoverVideoDecode());
            set(player, "observedHwdecCurrent", false);
            assertTrue("unobserved decoder value is not software evidence", player.canRecoverVideoDecode());
            set(player, "recoveryVideoTrack", false);
            assertFalse("non-motion video cannot trigger recovery", player.canRecoverVideoDecode());
        } finally { set(player, "vodQueue", null); player.release(); }
        var disabled = new MpvPlayer(context, androidx.media3.mpvplayer.MpvPlayerConfig.builder(context)
                .hwdec("mediacodec").option("hwdec-software-fallback", "no").build());
        try {
            set(disabled, "recoveryVideoTrack", true);
            assertFalse("explicit configuration veto survives native direct safety isolation", disabled.canRecoverVideoDecode());
        } finally { disabled.release(); }
    }

    private static final class RecordingMpvPlayerEngine extends MpvPlayerEngine {
        private int calls;
        private VodMpvQueueTransport receivedTransport;

        RecordingMpvPlayerEngine() { super(0, false, null, null); }

        @Override
        public PlayerEngine.VodAdvanceResult advancePreparedVod(PlaySpec next, String mediaId,
                VodMpvQueueTransport transport) {
            calls++;
            receivedTransport = transport;
            return PlayerEngine.VodAdvanceResult.REJECTED;
        }
    }

    private static Object field(Object target, String name) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.get(target);
    }

    private static void set(Object target, String name, Object value) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }
}
