package com.fongmi.android.tv.playback.vod;

import static org.junit.Assert.*;

import android.os.SystemClock;
import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MediaMetadata;
import androidx.media3.common.PlaybackParameters;
import androidx.media3.common.Player;
import androidx.media3.common.TrackGroup;
import androidx.media3.common.Tracks;
import androidx.media3.mpvplayer.VodMpvQueueTransport;
import com.fongmi.android.tv.App;
import com.fongmi.android.tv.api.SiteApi;
import com.fongmi.android.tv.api.config.VodConfig;
import com.fongmi.android.tv.bean.Danmaku;
import com.fongmi.android.tv.bean.Result;
import com.fongmi.android.tv.bean.Site;
import com.fongmi.android.tv.player.PlaybackAutoContextStore;
import com.fongmi.android.tv.player.PlayerManager;
import com.fongmi.android.tv.player.engine.PlaySpec;
import com.fongmi.android.tv.player.engine.PlayerEngine.VodAdvanceResult;
import com.fongmi.android.tv.player.exo.NextEpisodePreload;
import com.fongmi.android.tv.setting.DanmakuSetting;
import com.fongmi.android.tv.setting.PreloadSetting;
import com.github.catvod.Init;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;
import org.robolectric.shadows.ShadowSystemClock;
import org.robolectric.util.ReflectionHelpers;
import java.lang.reflect.Proxy;
import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = VodEpisodeQueueExplicitTest.TestApp.class)
@LooperMode(LooperMode.Mode.PAUSED)
public class VodEpisodeQueueExplicitTest {
    public static class TestApp extends App { @Override public void onCreate() { Init.set(this); } }
    private final NextEpisodePreload.Target target = new NextEpisodePreload.Target("work", "queue-fixture", "line", "e1", "vod", "e2");
    private Site site;
    private Object oldSites;
    private boolean oldEnabled;
    private boolean selected;
    private int histories, commits, fallbacks;
    private long committedStartMs = -1;
    private FakeOwner owner;
    private Playback playback;
    private VodEpisodeQueue queue;

    @Before public void setup() throws Exception {
        site = new Site(); site.setKey(target.site()); site.setType(4); site.setApi("https://fixture.test/api");
        oldSites = ReflectionHelpers.getField(VodConfig.get(), "sites");
        ReflectionHelpers.setField(VodConfig.get(), "sites", List.of(site));
        oldEnabled = PreloadSetting.isNextEpisodePreload(); PreloadSetting.putNextEpisodePreload(true);
        playback = new Playback();
        Class<?> unsafe = Class.forName("sun.misc.Unsafe");
        var field = unsafe.getDeclaredField("theUnsafe"); field.setAccessible(true);
        owner = (FakeOwner) unsafe.getMethod("allocateInstance", Class.class).invoke(field.get(null), FakeOwner.class);
        owner.playback = playback; owner.outcome = VodAdvanceResult.STARTED;
        owner.danmaku = new java.util.ArrayList<>();
        selected = true;
        queue = new VodEpisodeQueue(t -> selected && target.equals(t), c -> histories++, c -> {
            assertNotNull(c.handoff()); assertSame(c.draft().prepared(), c.handoff().prepared());
            committedStartMs = c.startPositionMs(); commits++;
        }, (c, ended) -> { assertTrue(ended); fallbacks++; });
    }

    @After public void cleanup() {
        queue.cancel();
        PreloadSetting.putNextEpisodePreload(oldEnabled);
        ReflectionHelpers.setField(VodConfig.get(), "sites", oldSites);
    }

    @Test public void explicitProjectionDiagnosticsPreserveSafeHttpStatusAndDestination() throws Exception {
        var refusal = Class.forName(VodMpvQueueTransport.class.getName() + "$Refusal")
                .getDeclaredConstructor(String.class, String.class);
        refusal.setAccessible(true);
        assertEquals("reason=http_403 destination=cross_origin", VodEpisodeQueue.explicitProjectionFailure(
                (java.io.IOException) refusal.newInstance("http_403", "cross_origin")));
    }

    @Test public void explicitProjectionDiagnosticsDistinguishRelayTimeoutFromPolicy() throws Exception {
        var refusal = Class.forName(VodMpvQueueTransport.class.getName() + "$Refusal")
                .getDeclaredConstructor(String.class, String.class);
        refusal.setAccessible(true);
        for (String reason : List.of("timeout_or_interrupted", "policy", "target", "network_io")) {
            assertEquals("reason=" + reason + " destination=unknown", VodEpisodeQueue.explicitProjectionFailure(
                    (java.io.IOException) refusal.newInstance(reason, "unknown")));
        }
    }

    @Test public void explicitProjectionDiagnosticsNeverExposeUnclassifiedExceptionMessages() {
        String secret = "https://user:password@fixture.test/private?token=secret\nbody=private";
        assertEquals("reason=other destination=unknown",
                VodEpisodeQueue.explicitProjectionFailure(new java.io.IOException(secret)));
        assertEquals("reason=runtime destination=unknown",
                VodEpisodeQueue.explicitProjectionFailure(new IllegalArgumentException(secret)));
    }

    @Test public void failedExplicitCommitDetachesTransferredLocalDraft() throws Exception {
        var draft = draft("e2", SystemClock.elapsedRealtime());
        ReflectionHelpers.setField(draft, "localProxyOwner", new NextEpisodePreload());
        ReflectionHelpers.setField(draft, "localRawTransferred", true);
        owner.outcome = VodAdvanceResult.PENDING_TRANSITION;
        owner.rejectCommit = true;
        assertTrue(queue.advanceExplicit(owner, target, draft, MediaMetadata.EMPTY));
        assertEquals(1, fallbacks); assertEquals(0, commits);
        assertFalse("failed commit must not leave its claimed local raw attached to a vanished queue",
                ReflectionHelpers.<Boolean>getField(draft, "localQueueAttached"));
        assertFalse("failed commit must release the raw ownership transferred out of the resolver",
                ReflectionHelpers.<Boolean>getField(draft, "localRawTransferred"));
    }

    @Test public void rejectedPreparedCallbackCannotCancelTheCurrentDanmakuRequest() throws Exception {
        Class<?> unsafe = Class.forName("sun.misc.Unsafe");
        var field = unsafe.getDeclaredField("theUnsafe"); field.setAccessible(true);
        var page = (StalePreparedPage) unsafe.getMethod("allocateInstance", Class.class)
                .invoke(field.get(null), StalePreparedPage.class);
        page.manager = owner;
        var stale = Result.fromJson("{\"parse\":0,\"url\":\"https://fixture.test/stale.mp4\"}");
        ReflectionHelpers.setField(queue, "applying", stale);
        ReflectionHelpers.setField(page, "mVodEpisodeQueue", queue);
        var client = new okhttp3.OkHttpClient();
        var active = client.newCall(new okhttp3.Request.Builder().url("https://fixture.test/current-danmaku.xml").build());
        var owned = ReflectionHelpers.callConstructor(com.fongmi.android.tv.api.DanmakuApi.OwnedSearch.class,
                ReflectionHelpers.ClassParameter.from(String.class, "current-episode"));
        java.util.Set<okhttp3.Call> calls = ReflectionHelpers.getField(owned, "calls");
        calls.add(active);
        ReflectionHelpers.setField(page, "mAutoDanmakuCall", owned);
        ReflectionHelpers.callInstanceMethod(page, "setPlayer", ReflectionHelpers.ClassParameter.from(Result.class, stale));
        assertFalse("a rejected old result must not cancel current episode work", active.isCanceled());
        assertTrue("the current search retains its retry rights", owned.canRetry());
        assertSame(owned, ReflectionHelpers.getField(page, "mAutoDanmakuCall"));
    }

    @Test public void rawOnlyResultSurvivesAnInapplicableMpvProjectionClaim() throws Exception {
        var raw = new SiteApi.PreparedVodPlayer(site, 4, site.getKey(), site.getApi(), site.getExt(),
                target.flag(), target.next(), VodConfig.getCid(), site.getHeader(), VodConfig.get().getFlags(),
                SystemClock.elapsedRealtime(), "{\"parse\":1,\"url\":\"https://media.example/next.mp4\"}");
        var current = new MediaItem.Builder().setUri("https://media.example/current.mp4").build();
        Player player = (Player) Proxy.newProxyInstance(Player.class.getClassLoader(), new Class<?>[]{Player.class},
                (proxy, method, args) -> method.getName().equals("getCurrentMediaItem") ? current : null);
        var preload = new NextEpisodePreload();
        var session = PlaybackAutoContextStore.process().snapshot().session();
        ReflectionHelpers.setField(preload, "player", player);
        ReflectionHelpers.setField(preload, "current", current);
        ReflectionHelpers.setField(preload, "candidate", target);
        ReflectionHelpers.setField(preload, "currentSession", session);
        var resolved = (NextEpisodeResolution<Object>) ReflectionHelpers.getField(preload, "resolved");
        var record = Class.forName(NextEpisodePreload.class.getName() + "$Resolved").getDeclaredConstructors()[0];
        record.setAccessible(true);
        resolved.publish(new NextEpisodeResolution.Key(target.content(), target.site(), target.line(), target.flag(), target.next()),
                record.newInstance(session, current, raw, null), raw.created());
        assertNull("a raw-only result must remain available for ordinary foreground handling",
                preload.takeRawPrepared(player, target, SystemClock.elapsedRealtime()));
        assertSame(raw, preload.takePrepared(player, target.content(), target.site(), target.line(), target.flag(), target.next()));
        assertNull("ordinary foreground reuse is single-use",
                preload.takePrepared(player, target.content(), target.site(), target.line(), target.flag(), target.next()));
    }

    @Test public void freshAcceptedStartCommitsHistoryAndSourceExactlyOnce() throws Exception {
        var draft = draft("e2", SystemClock.elapsedRealtime());
        assertTrue(queue.advanceExplicit(owner, target, draft, MediaMetadata.EMPTY));
        assertEquals(1, owner.starts); assertEquals(1, histories); assertEquals(1, commits);
        assertEquals(0, owner.engineCommits); assertFalse(queue.hasExplicitRequest());
        queue.onMediaItemTransition(playback.item, Player.MEDIA_ITEM_TRANSITION_REASON_AUTO);
        assertEquals(1, commits);
        ShadowSystemClock.advanceBy(Duration.ofSeconds(31));
        assertTrue("active playback must survive raw age", draft.isQueuedScopeCurrent());
    }

    @Test public void acceptedStartIsNotTruncatedByItsOldRawDeadline() throws Exception {
        owner.onStart = () -> ShadowSystemClock.advanceBy(Duration.ofSeconds(31));
        assertTrue(queue.advanceExplicit(owner, target, draft("e2", SystemClock.elapsedRealtime()), MediaMetadata.EMPTY));
        assertEquals(1, commits); assertEquals(0, fallbacks); assertEquals(0, owner.cancels);
    }

    @Test public void pendingStartDeduplicatesClickAndWaitsForRealReadyTracks() throws Exception {
        owner.outcome = VodAdvanceResult.PENDING_TRANSITION; playback.state = Player.STATE_BUFFERING;
        assertTrue(queue.advanceExplicit(owner, target, draft("e2", SystemClock.elapsedRealtime()), MediaMetadata.EMPTY));
        assertTrue(queue.advanceExplicit(owner, target, null, MediaMetadata.EMPTY));
        queue.onMediaItemTransition(playback.item, Player.MEDIA_ITEM_TRANSITION_REASON_AUTO);
        assertEquals(1, owner.starts); assertEquals(0, histories);
        playback.state = Player.STATE_READY; queue.onTracksChanged(playback.tracks);
        assertEquals(1, owner.engineCommits); assertEquals(1, histories); assertEquals(1, commits);
        queue.onPlaybackStateChanged(Player.STATE_READY); assertEquals(1, commits);
    }

    @Test public void rejectionLeavesNoReservationOrBusinessCommit() throws Exception {
        owner.outcome = VodAdvanceResult.REJECTED;
        assertFalse(queue.advanceExplicit(owner, target, draft("e2", SystemClock.elapsedRealtime()), MediaMetadata.EMPTY));
        assertFalse(queue.hasExplicitRequest()); assertEquals(1, owner.cancels);
        assertEquals(0, histories); assertEquals(0, commits); assertEquals(0, fallbacks);
    }

    @Test public void throwingUnstartedEngineCannotStrandTheExplicitReservation() throws Exception {
        owner.throwBefore = true;
        try { assertFalse(queue.advanceExplicit(owner, target, draft("e2", SystemClock.elapsedRealtime()), MediaMetadata.EMPTY)); }
        catch (IllegalStateException expected) { }
        assertFalse("throwing start must release its reservation", queue.hasExplicitRequest());
        assertEquals(1, owner.cancels); assertEquals(0, histories); assertEquals(0, fallbacks);
    }

    @Test public void throwingAfterTargetTransitionFallsBackOnceInsteadOfStartingTwice() throws Exception {
        owner.throwAfter = true;
        try { assertTrue(queue.advanceExplicit(owner, target, draft("e2", SystemClock.elapsedRealtime()), MediaMetadata.EMPTY)); }
        catch (IllegalStateException expected) { }
        assertFalse("accepted target failure must release its reservation", queue.hasExplicitRequest());
        assertEquals(1, fallbacks); assertEquals(0, histories); assertEquals(0, commits);
    }

    @Test public void anotherEpisodeRawCannotBeClaimedAsTheAdjacentNext() throws Exception {
        assertFalse(queue.advanceExplicit(owner, target, draft("e3", SystemClock.elapsedRealtime()), MediaMetadata.EMPTY));
        assertEquals(0, owner.starts); assertEquals(0, histories); assertFalse(queue.hasExplicitRequest());
    }

    @Test public void expiredPendingStartRoutesOneFallbackWithoutHistory() throws Exception {
        owner.outcome = VodAdvanceResult.PENDING_TRANSITION; playback.state = Player.STATE_BUFFERING;
        assertTrue(queue.advanceExplicit(owner, target, draft("e2", SystemClock.elapsedRealtime()), MediaMetadata.EMPTY));
        ShadowSystemClock.advanceBy(Duration.ofSeconds(31));
        queue.offer(owner, target, null, null); queue.offer(owner, target, null, null);
        assertEquals(1, fallbacks); assertEquals(0, histories); assertFalse(queue.hasExplicitRequest());
    }

    @Test public void stopDuringAcceptedStartDoesNotCommitAReleasedReservation() throws Exception {
        owner.onStart = queue::cancel;
        assertTrue(queue.advanceExplicit(owner, target, draft("e2", SystemClock.elapsedRealtime()), MediaMetadata.EMPTY));
        assertEquals(0, histories); assertEquals(0, commits); assertEquals(0, fallbacks);
        assertFalse(queue.hasExplicitRequest()); assertTrue(playback.listeners.isEmpty());
    }

    @Test public void onlyCurrentPreparedResultCanApplyItsDanmaku() throws Exception {
        boolean load = DanmakuSetting.isLoad();
        DanmakuSetting.putLoad(true);
        try {
            var old = Result.fromJson("{\"url\":\"https://fixture.test/same.mp4\",\"danmaku\":[{\"url\":\"https://fixture.test/e1.xml\"}]}");
            var next = Result.fromJson("{\"url\":\"https://fixture.test/same.mp4\",\"danmaku\":[{\"url\":\"https://fixture.test/e2.xml\"}]}");
            ReflectionHelpers.setField(owner, "spec", PlaySpec.from(old, "work", MediaMetadata.EMPTY));
            owner.applyPreparedVodDanmaku(next);
            assertTrue("unaccepted successor must not change predecessor", owner.danmaku.isEmpty());
            ReflectionHelpers.setField(owner, "spec", PlaySpec.from(next, "work", MediaMetadata.EMPTY));
            owner.applyPreparedVodDanmaku(old);
            assertTrue("late predecessor result must not change successor", owner.danmaku.isEmpty());
            owner.applyPreparedVodDanmaku(next);
            assertEquals(List.of("https://fixture.test/e2.xml"), owner.danmaku);
            DanmakuSetting.putLoad(false);
            owner.applyPreparedVodDanmaku(next);
            assertEquals(List.of("https://fixture.test/e2.xml", ""), owner.danmaku);
        } finally { DanmakuSetting.putLoad(load); }
    }

    @Test public void explicitAdvanceWithOpeningSkipSucceedsWhileAutoQueueRemainsBlocked() throws Exception {
        var offsetQueue = new VodEpisodeQueue(t -> false, t -> selected && target.equals(t), c -> histories++, c -> {
            assertNotNull(c.handoff());
            committedStartMs = c.startPositionMs();
            commits++;
        }, (c, ended) -> fallbacks++);
        try {
            var draft = draft("e2", SystemClock.elapsedRealtime());
            offsetQueue.offer(owner, target, draft, MediaMetadata.EMPTY);
            assertEquals("auto-queue must remain blocked when intro/outro skip disables native queue", 0, owner.starts);
            assertTrue("explicit MPV advance with intro/outro skip must succeed when target is still selected",
                    offsetQueue.advanceExplicit(owner, target, draft, MediaMetadata.EMPTY, 102_000L));
            assertEquals(1, owner.starts);
            assertEquals(102_000L, owner.lastStartPositionMs);
            assertEquals(1, histories);
            assertEquals(1, commits);
            assertEquals(102_000L, committedStartMs);
            assertEquals(0, fallbacks);
            selected = false;
            assertFalse("stale target must still be refused by explicit predicate",
                    offsetQueue.advanceExplicit(owner, target, draft("e2", SystemClock.elapsedRealtime()), MediaMetadata.EMPTY, 102_000L));
        } finally { offsetQueue.cancel(); }
    }

    @Test public void rejectedPlaylistDraftRestoresRawPreparedForOrdinaryFallback() throws Exception {
        var draft = draft("e2", SystemClock.elapsedRealtime());
        var raw = draft.prepared();
        var current = playback.item;
        var preload = new NextEpisodePreload();
        var session = PlaybackAutoContextStore.process().snapshot().session();
        ReflectionHelpers.setField(preload, "player", playback.player);
        ReflectionHelpers.setField(preload, "current", current);
        ReflectionHelpers.setField(preload, "candidate", target);
        ReflectionHelpers.setField(preload, "currentSession", session);
        var resolved = (NextEpisodeResolution<Object>) ReflectionHelpers.getField(preload, "resolved");
        var record = Class.forName(NextEpisodePreload.class.getName() + "$Resolved").getDeclaredConstructors()[0];
        record.setAccessible(true);
        resolved.publish(new NextEpisodeResolution.Key(target.content(), target.site(), target.line(), target.flag(), target.next()),
                record.newInstance(session, current, raw, draft), raw.created());
        long now = SystemClock.elapsedRealtime();
        var taken = preload.takePlaylistResult(playback.player, target, now);
        assertSame(draft, taken);
        owner.outcome = VodAdvanceResult.REJECTED;
        assertFalse(queue.advanceExplicit(owner, target, taken, MediaMetadata.EMPTY, 102_000L));
        preload.restoreUnconsumedPrepared(playback.player, target, taken);
        taken.closeUnused();
        assertSame("fallback ordinary selection must still reuse raw prepared payload after rejected explicit advance",
                raw, preload.takePrepared(playback.player, target.content(), target.site(), target.line(), target.flag(), target.next()));
        assertNull("restored raw payload remains single-use",
                preload.takePrepared(playback.player, target.content(), target.site(), target.line(), target.flag(), target.next()));
    }

    private NextEpisodePreload.PlaylistDraft draft(String id, long created) throws Exception {
        String raw = "{\"parse\":0,\"url\":\"https://fixture.test/" + id + ".mp4\",\"flag\":\"vod\"}";
        var prepared = new SiteApi.PreparedVodPlayer(site, site.getType(), site.getKey(), site.getApi(), site.getExt(),
                "vod", id, VodConfig.getCid(), site.getHeader(), VodConfig.get().getFlags(), created, raw);
        var ctor = NextEpisodePreload.PlaylistDraft.class.getDeclaredConstructor(Result.class, SiteApi.PreparedVodPlayer.class,
                com.fongmi.android.tv.player.PlaybackAutoContext.SessionToken.class, boolean.class, VodMpvQueueTransport.class);
        ctor.setAccessible(true);
        return ctor.newInstance(Result.fromJson(raw), prepared, PlaybackAutoContextStore.process().snapshot().session(), false, null);
    }

    public static class StalePreparedPage extends com.fongmi.android.tv.ui.activity.VideoActivity {
        PlayerManager manager;
        @Override protected PlayerManager player() { return manager; }
        @Override public boolean isFinishing() { return false; }
        @Override public boolean isDestroyed() { return false; }
    }

    public static class FakeOwner extends PlayerManager {
        Playback playback;
        VodAdvanceResult outcome;
        int starts, cancels, engineCommits;
        long lastStartPositionMs;
        boolean throwBefore, throwAfter, rejectCommit;
        Runnable onStart;
        List<String> danmaku;
        private FakeOwner() { super(null); }
        @Override public void setDanmaku(Danmaku item) { danmaku.add(item.getUrl()); }
        @Override public Player getPlayer() { return playback.player; }
        @Override public PlaySpec createPreparedVodSpec(Result result, MediaMetadata metadata) { return PlaySpec.from(result, "work", metadata); }
        @Override public VodAdvanceResult advancePreparedVod(PlaySpec next, String id, VodMpvQueueTransport transport) {
            return advancePreparedVod(next, id, transport, 0L);
        }
        @Override public VodAdvanceResult advancePreparedVod(PlaySpec next, String id, VodMpvQueueTransport transport, long startPositionMs) {
            starts++;
            lastStartPositionMs = startPositionMs;
            if (throwBefore) throw new IllegalStateException("start refused");
            if (outcome != VodAdvanceResult.REJECTED) playback.item = new MediaItem.Builder().setUri(next.getUrl()).setMediaId(id).build();
            if (onStart != null) onStart.run();
            if (throwAfter) throw new IllegalStateException("target start failed");
            return outcome;
        }
        @Override public PlaySpec appendLocalProxyPreparedVod(Result result, String id, MediaMetadata metadata,
                com.fongmi.android.tv.player.exo.LocalProxyPreloadTask.QueueLease lease) { return createPreparedVodSpec(result, metadata); }
        @Override public boolean commitPreparedVod(PlaySpec next, String id) { engineCommits++; return !rejectCommit; }
        @Override public void cancelPreparedVod(Player expected) { assertSame(playback.player, expected); cancels++; }
    }

    private static class Playback {
        MediaItem item = new MediaItem.Builder().setUri("https://fixture.test/e1.mp4").setMediaId("e1").build();
        int state = Player.STATE_READY;
        final Set<Player.Listener> listeners = new HashSet<>();
        final Tracks tracks = new Tracks(List.of(new Tracks.Group(new TrackGroup(new Format.Builder().setSampleMimeType("video/avc").build()),
                false, new int[]{C.FORMAT_HANDLED}, new boolean[]{true})));
        final Player player = (Player) Proxy.newProxyInstance(Player.class.getClassLoader(), new Class<?>[]{Player.class}, (p, m, a) -> {
            return switch (m.getName()) {
                case "getCurrentMediaItem" -> item;
                case "getDuration", "getBufferedPosition" -> 105_000L;
                case "getCurrentPosition", "getContentPosition" -> 30_000L;
                case "getTotalBufferedDuration" -> 75_000L;
                case "getPlaybackState" -> state;
                case "getPlaybackParameters" -> PlaybackParameters.DEFAULT;
                case "getCurrentTracks" -> tracks;
                case "isPlaying" -> true;
                case "isCurrentMediaItemLive", "isPlayingAd" -> false;
                case "addListener" -> { listeners.add((Player.Listener) a[0]); yield null; }
                case "removeListener" -> { listeners.remove(a[0]); yield null; }
                default -> m.getReturnType() == boolean.class ? false : m.getReturnType() == int.class ? 0
                        : m.getReturnType() == long.class ? 0L : null;
            };
        });
    }
}
