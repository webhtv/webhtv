package com.fongmi.android.tv.player.exo;

import androidx.media3.common.Format;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.Player;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.mpvplayer.VodMpvQueueTransport;

import com.fongmi.android.tv.api.SiteApi;
import com.fongmi.android.tv.bean.Result;
import com.fongmi.android.tv.bean.Drm;
import com.fongmi.android.tv.player.engine.ExoPlayerEngine;
import com.fongmi.android.tv.player.engine.PlaySpec;
import com.fongmi.android.tv.player.engine.PlayerEngine.VodAdvanceResult;

import org.junit.Before;
import org.junit.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.util.Map;

import static org.junit.Assert.*;

public class ExoPreparedVodAdvanceTest {
    private RecordingEngine engine;
    private Playlist playlist;
    private PlaySpec next;

    @Before
    public void setUp() throws Exception {
        engine = allocate(RecordingEngine.class);
        playlist = new Playlist();
        set(engine, "player", playlist.player());
        set(engine, "spec", spec("current", false, true));
        set(engine, "dolbyVisionPlaybackState", new ExoDolbyVisionPlaybackState());
        next = spec("next", false, true);
    }

    @Test public void matchingOwnedLocalSuccessorSeeksTheSamePlaylistWithoutColdStart() throws Exception {
        PlaySpec local = spec("next", false, false);
        set(local, "url", "http://127.0.0.1:5003/proxy/owned");
        var task = allocate(LocalProxyPreloadTask.class);
        var constructor = LocalProxyPreloadTask.QueueLease.class.getDeclaredConstructor(
                LocalProxyPreloadTask.class, String.class, String.class, java.util.function.BooleanSupplier.class);
        constructor.setAccessible(true);
        var lease = constructor.newInstance(task, local.getUrl(), "next", (java.util.function.BooleanSupplier) () -> true);
        queue(local, "next"); set(engine, "queuedProxyLease", lease);
        assertFalse(SiteApi.usesPreparedTransport(local.getParseResult()));
        assertEquals(VodAdvanceResult.PENDING_TRANSITION, engine.advancePreparedVod(local, "next", null));
        assertEquals(1, playlist.seekIndex); assertEquals(0, engine.starts);
    }

    @Test public void localLeaseWithoutTheExactQueuedSpecCannotTriggerColdStart() throws Exception {
        PlaySpec local = spec("next", false, false);
        set(local, "url", "http://127.0.0.1:5003/proxy/owned");
        var task = allocate(LocalProxyPreloadTask.class);
        var constructor = LocalProxyPreloadTask.QueueLease.class.getDeclaredConstructor(
                LocalProxyPreloadTask.class, String.class, String.class, java.util.function.BooleanSupplier.class);
        constructor.setAccessible(true);
        set(engine, "queuedProxyLease", constructor.newInstance(task, local.getUrl(), "next", (java.util.function.BooleanSupplier) () -> true));
        reject(local, "next", null);
    }

    @Test
    public void matchingQueuedSuccessorUsesDefaultPositionWithoutStartingAnotherSource() throws Exception {
        queue(next, "next");
        assertEquals(VodAdvanceResult.PENDING_TRANSITION, engine.advancePreparedVod(next, "next", null));
        assertEquals(1, playlist.seekIndex);
        assertEquals(0, engine.starts);
        assertSame(next, get(engine, "queuedVod"));
        assertEquals("current", ((PlaySpec) get(engine, "spec")).getKey());
    }

    @Test
    public void synchronousSeekCallbackCanClearQueueWithoutChangingAcceptance() throws Exception {
        queue(next, "next");
        playlist.onSeek = () -> {
            try { set(engine, "queuedVod", null); set(engine, "queuedVodId", null); }
            catch (Exception e) { throw new AssertionError(e); }
        };
        assertEquals(VodAdvanceResult.PENDING_TRANSITION, engine.advancePreparedVod(next, "next", null));
        assertEquals(1, playlist.seekIndex);
        assertNull(get(engine, "queuedVod"));
    }

    @Test
    public void callbackFailureAfterTransitionDoesNotReportAnUnstartedRejection() throws Exception {
        queue(next, "next");
        playlist.onSeek = () -> {
            playlist.index = 1;
            throw new IllegalStateException("listener failed after transition");
        };
        assertEquals(VodAdvanceResult.PENDING_TRANSITION, engine.advancePreparedVod(next, "next", null));
        assertEquals(1, playlist.seekIndex);
        assertEquals(0, engine.starts);
    }

    @Test
    public void firstFrameSnapshotTracksCurrentEngineEvidence() throws Exception {
        assertFalse(engine.hasRenderedVodFrame());
        set(engine, "firstFrameRendered", true);
        assertTrue(engine.hasRenderedVodFrame());
        set(engine, "firstFrameRendered", false);
        assertFalse(engine.hasRenderedVodFrame());
    }

    @Test
    public void freshUnqueuedProjectionUsesNormalStartAtZeroAndPlays() {
        assertEquals(VodAdvanceResult.STARTED, engine.advancePreparedVod(next, "next", null));
        assertSame(next, engine.startedSpec);
        assertEquals(0, engine.position);
        assertTrue(engine.play);
        assertEquals(1, engine.starts);
        assertEquals(-1, playlist.seekIndex);
    }

    @Test
    public void differentQueuedSpecRejectsWithoutCancellingSuccessor() throws Exception {
        queue(next, "next");
        PlaySpec impostor = spec("next", false, true);
        reject(impostor, "next", null);
        assertSame(next, get(engine, "queuedVod"));
    }

    @Test
    public void differentQueuedMediaIdRejects() throws Exception {
        queue(next, "other");
        reject(next, "next", null);
    }

    @Test
    public void staleSuccessorPointerRejects() throws Exception {
        queue(next, "next");
        playlist.successor = new MediaItem.Builder().setMediaId("other").build();
        reject(next, "next", null);
    }

    @Test
    public void alreadyTransitionedPointerRejectsRatherThanRestarting() throws Exception {
        queue(next, "next");
        playlist.index = 1;
        reject(next, "next", null);
    }

    @Test
    public void orphanedPlaylistOrQueuedIdRejectsRatherThanStartingPartial() throws Exception {
        playlist.count = 2;
        reject(next, "next", null);
        playlist.count = 1;
        set(engine, "queuedVodId", "orphan");
        reject(next, "next", null);
    }

    @Test
    public void mpvTransportRejectsWithoutTakingOwnership() throws Exception {
        VodMpvQueueTransport transport = allocate(VodMpvQueueTransport.class);
        reject(next, "next", transport);
        assertFalse((boolean) get(transport, "closed"));
    }

    @Test
    public void absentProjectionParseSourceAndEmptyIdentityReject() throws Exception {
        reject(spec("next", false, false), "next", null);
        reject(spec("next", true, true), "next", null);
        reject(next, "", null);
        reject(next, null, null);
        reject(next, "current", null);
        reject(null, "next", null);
    }

    @Test
    public void liveAdShuffleRepeatAndDolbyVisionRejectWithoutMutatingPlayback() {
        playlist.live = true; reject(next, "next", null); playlist.live = false;
        playlist.ad = true; reject(next, "next", null); playlist.ad = false;
        playlist.shuffle = true; reject(next, "next", null); playlist.shuffle = false;
        playlist.repeat = Player.REPEAT_MODE_ONE; reject(next, "next", null); playlist.repeat = Player.REPEAT_MODE_OFF;
        playlist.format = new Format.Builder().setSampleMimeType(MimeTypes.VIDEO_DOLBY_VISION).build();
        reject(next, "next", null);
    }

    @Test
    public void drmOnEitherSideRejects() throws Exception {
        set(next, "drm", allocate(Drm.class));
        reject(next, "next", null);
        set(next, "drm", null);
        set(get(engine, "spec"), "drm", allocate(Drm.class));
        reject(next, "next", null);
    }

    @Test
    public void missingMediaOrReleasedEngineRejects() throws Exception {
        set(next, "url", " "); reject(next, "next", null);
        set(next, "url", "https://example.com/next.mp4");
        playlist.format = null; reject(next, "next", null);
        playlist.format = new Format.Builder().setSampleMimeType(MimeTypes.VIDEO_H264).build();
        set(engine, "player", null); reject(next, "next", null);
    }

    @Test
    public void activeHdrFallbackAndP81ConversionReject() throws Exception {
        ExoDolbyVisionPlaybackState hdr = (ExoDolbyVisionPlaybackState) get(engine, "dolbyVisionPlaybackState");
        hdr.activate(playlist.format, playlist.format); reject(next, "next", null);
        hdr.reset();
        hdr.activateP81(playlist.format, playlist.format); reject(next, "next", null);
    }

    @Test
    public void rejectedSeekDoesNotFallThroughToStartOrCancelQueue() throws Exception {
        queue(next, "next");
        playlist.rejectSeek = true;
        assertEquals(VodAdvanceResult.REJECTED, engine.advancePreparedVod(next, "next", null));
        assertSame(next, get(engine, "queuedVod"));
        assertEquals(0, engine.starts);
    }

    private void reject(PlaySpec spec, String id, VodMpvQueueTransport transport) {
        assertEquals(VodAdvanceResult.REJECTED, engine.advancePreparedVod(spec, id, transport));
        assertEquals(0, engine.starts);
        assertEquals(-1, playlist.seekIndex);
        assertEquals(0, playlist.mutations);
    }

    private void queue(PlaySpec spec, String id) throws Exception {
        set(engine, "queuedVod", spec);
        set(engine, "queuedVodId", id);
        playlist.count = 2;
    }

    @SuppressWarnings("unchecked")
    private static PlaySpec spec(String key, boolean parse, boolean prepared) throws Exception {
        PlaySpec spec = allocate(PlaySpec.class);
        set(spec, "key", key);
        set(spec, "url", "https://example.com/" + key + ".mp4");
        set(spec, "parseSource", parse);
        Result result = allocate(Result.class);
        set(spec, "parseResult", result);
        if (prepared) {
            Field field = SiteApi.class.getDeclaredField("PREPARED_MEDIA");
            field.setAccessible(true);
            ((Map<Result, Boolean>) field.get(null)).put(result, true);
        }
        return spec;
    }

    private static <T> T allocate(Class<T> type) throws Exception {
        Class<?> unsafe = Class.forName("sun.misc.Unsafe");
        Field field = unsafe.getDeclaredField("theUnsafe");
        field.setAccessible(true);
        return type.cast(unsafe.getMethod("allocateInstance", Class.class).invoke(field.get(null), type));
    }

    private static Field field(Object target, String name) throws Exception {
        Class<?> type = target.getClass();
        while (type != null) {
            try { Field field = type.getDeclaredField(name); field.setAccessible(true); return field; }
            catch (NoSuchFieldException ignored) { type = type.getSuperclass(); }
        }
        throw new NoSuchFieldException(name);
    }

    private static void set(Object target, String name, Object value) throws Exception { field(target, name).set(target, value); }
    private static Object get(Object target, String name) throws Exception { return field(target, name).get(target); }

    public static class RecordingEngine extends ExoPlayerEngine {
        int starts;
        PlaySpec startedSpec;
        long position;
        boolean play;
        public RecordingEngine() { super(0, new Player.Listener() {}); }
        @Override public void start(PlaySpec spec, long position, boolean play) {
            starts++;
            startedSpec = spec;
            this.position = position;
            this.play = play;
        }
    }

    private static class Playlist {
        final MediaItem current = new MediaItem.Builder().setMediaId("current").build();
        MediaItem successor = new MediaItem.Builder().setMediaId("next").build();
        Format format = new Format.Builder().setSampleMimeType(MimeTypes.VIDEO_H264).build();
        int count = 1, index, repeat = Player.REPEAT_MODE_OFF, seekIndex = -1, mutations;
        boolean live, ad, shuffle, rejectSeek;
        Runnable onSeek;
        ExoPlayer player() {
            return (ExoPlayer) Proxy.newProxyInstance(ExoPlayer.class.getClassLoader(), new Class<?>[] {ExoPlayer.class}, (proxy, method, args) -> {
                switch (method.getName()) {
                    case "getMediaItemCount": return count;
                    case "getCurrentMediaItemIndex": return index;
                    case "getCurrentMediaItem": return index == 0 ? current : successor;
                    case "getMediaItemAt": return (int) args[0] == 0 ? current : successor;
                    case "isCurrentMediaItemLive": return live;
                    case "isPlayingAd": return ad;
                    case "getShuffleModeEnabled": return shuffle;
                    case "getRepeatMode": return repeat;
                    case "getVideoFormat": return format;
                    case "seekToDefaultPosition":
                        if (rejectSeek) throw new IllegalStateException("seek refused");
                        seekIndex = (int) args[0];
                        if (onSeek != null) onSeek.run();
                        return null;
                    case "toString": return "test playlist";
                    default: mutations++; throw new AssertionError("Unexpected player mutation: " + method.getName());
                }
            });
        }
    }
}
