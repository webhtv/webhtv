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
import com.fongmi.android.tv.bean.Result;
import com.fongmi.android.tv.bean.Site;
import com.fongmi.android.tv.player.PlaybackAutoContextStore;
import com.fongmi.android.tv.player.PlayerManager;
import com.fongmi.android.tv.player.engine.PlaySpec;
import com.fongmi.android.tv.player.engine.PlayerEngine.VodAdvanceResult;
import com.fongmi.android.tv.player.exo.NextEpisodePreload;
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
        selected = true;
        queue = new VodEpisodeQueue(t -> selected && target.equals(t), c -> histories++, c -> {
            assertNotNull(c.handoff()); assertSame(c.draft().prepared(), c.handoff().prepared()); commits++;
        }, (c, ended) -> { assertTrue(ended); fallbacks++; });
    }

    @After public void cleanup() {
        queue.cancel();
        PreloadSetting.putNextEpisodePreload(oldEnabled);
        ReflectionHelpers.setField(VodConfig.get(), "sites", oldSites);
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

    private NextEpisodePreload.PlaylistDraft draft(String id, long created) throws Exception {
        String raw = "{\"parse\":0,\"url\":\"https://fixture.test/" + id + ".mp4\",\"flag\":\"vod\"}";
        var prepared = new SiteApi.PreparedVodPlayer(site, site.getType(), site.getKey(), site.getApi(), site.getExt(),
                "vod", id, VodConfig.getCid(), site.getHeader(), VodConfig.get().getFlags(), created, raw);
        var ctor = NextEpisodePreload.PlaylistDraft.class.getDeclaredConstructor(Result.class, SiteApi.PreparedVodPlayer.class,
                com.fongmi.android.tv.player.PlaybackAutoContext.SessionToken.class, boolean.class, VodMpvQueueTransport.class);
        ctor.setAccessible(true);
        return ctor.newInstance(Result.fromJson(raw), prepared, PlaybackAutoContextStore.process().snapshot().session(), false, null);
    }

    public static class FakeOwner extends PlayerManager {
        Playback playback;
        VodAdvanceResult outcome;
        int starts, cancels, engineCommits;
        boolean throwBefore, throwAfter;
        Runnable onStart;
        private FakeOwner() { super(null); }
        @Override public Player getPlayer() { return playback.player; }
        @Override public PlaySpec createPreparedVodSpec(Result result, MediaMetadata metadata) { return PlaySpec.from(result, "work", metadata); }
        @Override public VodAdvanceResult advancePreparedVod(PlaySpec next, String id, VodMpvQueueTransport transport) {
            starts++;
            if (throwBefore) throw new IllegalStateException("start refused");
            if (outcome != VodAdvanceResult.REJECTED) playback.item = new MediaItem.Builder().setUri(next.getUrl()).setMediaId(id).build();
            if (onStart != null) onStart.run();
            if (throwAfter) throw new IllegalStateException("target start failed");
            return outcome;
        }
        @Override public boolean commitPreparedVod(PlaySpec next, String id) { engineCommits++; return true; }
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
