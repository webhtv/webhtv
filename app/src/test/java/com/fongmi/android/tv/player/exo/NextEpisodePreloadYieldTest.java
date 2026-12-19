package com.fongmi.android.tv.player.exo;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.os.SystemClock;

import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackParameters;
import androidx.media3.common.Player;
import androidx.media3.mpvplayer.MpvPlayer;
import androidx.media3.mpvplayer.MpvPlayerConfig;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.player.PlaybackAutoContext;
import com.fongmi.android.tv.player.PlaybackAutoContextStore;
import com.fongmi.android.tv.setting.PreloadSetting;

import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.util.ReflectionHelpers;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = NextEpisodePreloadYieldTest.TestApp.class)
public class NextEpisodePreloadYieldTest {

    public static class TestApp extends App {
        @Override public void onCreate() { }
    }

    @After
    public void tearDown() throws Exception {
        setStaticField("active", null);
        NextEpisodePreload.clearPendingResolveForTest();
        PlaybackAutoContextStore.process().clear(PlaybackAutoContextStore.process().snapshot().session());
    }

    @Test
    public void mpvQueueAndWorkerUsePlaybackSpeedWithoutRequiringWholeTail() throws Exception {
        var player = new MpvPlayer(App.get(), MpvPlayerConfig.builder(App.get()).build());
        player.setMediaItem(MediaItem.fromUri("https://fixture.test/current.m3u8"));
        ReflectionHelpers.setField(player, "fileLoaded", true);
        ReflectionHelpers.setField(player, "playWhenReady", true);
        ReflectionHelpers.setField(player, "playbackState", Player.STATE_READY);
        ReflectionHelpers.setField(player, "playbackParameters", new PlaybackParameters(2f));
        ReflectionHelpers.setField(player, "cachedDurationMs", 120_000L);
        ReflectionHelpers.setField(player, "cachedPositionMs", 20_000L);
        var job = createFakeJob(false, false);
        var argument = ReflectionHelpers.ClassParameter.from(Player.class, player);
        for (long ms : new long[]{12_000, 11_999, 6_000, 5_999}) {
            ReflectionHelpers.setField(player, "cachedCacheDurationMs", ms);
            ReflectionHelpers.setField(player, "cachedCacheEndMs", 20_000 + ms);
            ReflectionHelpers.callInstanceMethod(player, "invalidateState");
            assertEquals(ms, player.vodForegroundSample().bufferedMs());
            assertFalse(player.vodForegroundSample().nativeFullyBuffered());
            assertEquals("queue at " + ms, ms >= 12_000,
                    (boolean) ReflectionHelpers.callStaticMethod(NextEpisodePreload.class, "safeBuffer", argument));
            assertEquals("in-flight at " + ms, ms >= 6_000,
                    (boolean) ReflectionHelpers.callInstanceMethod(job, "runtimeRunway", argument));
        }
    }

    @Test
    public void yieldToCurrentEpisodeDefersPreCacheWithoutKillingMetadataResolve() throws Exception {
        Object job = createFakeJob(false, false);
        setStaticField("active", job);

        assertTrue("PreCache must defer while metadata resolve is in-flight", NextEpisodePreload.yieldToCurrentEpisode());
        assertFalse("Metadata resolve must NOT be cancelled by speculative PreCache", getBooleanField(job, "cancelled"));
    }

    @Test
    public void yieldToCurrentEpisodeStillPreemptsMediaBusyPrefetch() throws Exception {
        Object job = createFakeJob(true, false);
        setStaticField("active", job);

        assertTrue("PreCache must wait for media-busy next-episode prefetch to stop", NextEpisodePreload.yieldToCurrentEpisode());
        assertTrue("Media-busy next-episode prefetch must yield to current-episode PreCache", getBooleanField(job, "cancelled"));
    }

    @Test
    public void yieldToCurrentEpisodeDoesNotBlockWhenMetadataJobAlreadyCancelled() throws Exception {
        Object job = createFakeJob(false, true);
        setStaticField("active", job);

        assertFalse("Already cancelled non-media job must not block PreCache", NextEpisodePreload.yieldToCurrentEpisode());
    }

    @Test
    public void yieldToCurrentEpisodeHonorsBoundedPendingResolveForActiveSessionOnly() {
        PreloadSetting.putNextEpisodePreload(true);
        long now = SystemClock.elapsedRealtime();
        PlaybackAutoContext.SessionToken session = ExoThroughputCoordinatorTest.beginExoSession(
                PlaybackAutoContextStore.process(), "p-yield-1", now);

        NextEpisodePreload.armPendingResolveForTest(session, now + 3_500L);
        assertTrue("PreCache should yield one gap when next-episode resolve is waiting on traffic",
                NextEpisodePreload.yieldToCurrentEpisode());

        // Session switch immediately clears stale pending resolve.
        ExoThroughputCoordinatorTest.beginExoSession(PlaybackAutoContextStore.process(), "p-yield-2", now + 100);
        assertFalse("New playback session must not inherit old pending resolve",
                NextEpisodePreload.yieldToCurrentEpisode());

        // Expired pending resolve never stalls PreCache.
        PlaybackAutoContext.SessionToken current = PlaybackAutoContextStore.process().snapshot().session();
        NextEpisodePreload.armPendingResolveForTest(current, now - 1);
        assertFalse("Expired pending resolve must not stall PreCache",
                NextEpisodePreload.yieldToCurrentEpisode());
    }

    private static Object createFakeJob(boolean mediaBusy, boolean cancelled) throws Exception {
        Class<?> jobClass = Class.forName("com.fongmi.android.tv.player.exo.NextEpisodePreload$Job");
        Constructor<?> ctor = jobClass.getDeclaredConstructors()[0];
        ctor.setAccessible(true);
        NextEpisodePreload owner = new NextEpisodePreload();
        NextEpisodePreload.Target target = new NextEpisodePreload.Target("show", "site", "line", "ep1", "flag", "ep2");
        Object job = ctor.newInstance(owner, null, target, PlaybackAutoContext.SessionToken.none(),
                null, false, false, false, false, null);
        setField(job, "mediaBusy", mediaBusy);
        setField(job, "cancelled", cancelled);
        setField(job, "detached", true);
        return job;
    }

    private static void setStaticField(String name, Object value) throws Exception {
        Field f = NextEpisodePreload.class.getDeclaredField(name);
        f.setAccessible(true);
        f.set(null, value);
    }

    private static void setField(Object target, String name, Object value) throws Exception {
        Field f = target.getClass().getDeclaredField(name);
        f.setAccessible(true);
        f.set(target, value);
    }

    private static boolean getBooleanField(Object target, String name) throws Exception {
        Field f = target.getClass().getDeclaredField(name);
        f.setAccessible(true);
        return f.getBoolean(target);
    }
}
