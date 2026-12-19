package com.fongmi.android.tv.ui.activity;

import android.app.Application;
import android.content.Intent;
import com.fongmi.android.tv.bean.Episode;
import com.fongmi.android.tv.bean.EpisodePositionCache;
import com.fongmi.android.tv.bean.Flag;
import com.fongmi.android.tv.bean.History;
import com.fongmi.android.tv.playback.vod.VodEpisodeQueue;
import com.fongmi.android.tv.service.PlaybackService;
import com.fongmi.android.tv.setting.Setting;
import com.fongmi.android.tv.ui.adapter.EpisodeAdapter;
import com.fongmi.android.tv.ui.adapter.FlagAdapter;
import com.github.catvod.Init;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;
import org.robolectric.util.ReflectionHelpers;
import java.io.File;
import java.lang.reflect.Constructor;
import java.util.List;
import java.util.function.BooleanSupplier;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = C129VodHistoryHandoffTest.TestApp.class, shadows = C129VodHistoryHandoffTest.PersistenceIsolation.class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@LooperMode(LooperMode.Mode.PAUSED)
public class C129VodHistoryHandoffTest {
    private Host host;
    private Episode current;
    private Episode next;
    private EpisodePositionCache cache;
    private EpisodePositionCache previous;
    private Class<?> singleton;

    @Before public void setup() throws Exception {
        Init.set(RuntimeEnvironment.getApplication());
        Setting.putIncognito(false);
        host = Robolectric.buildActivity(Host.class).get();
        host.setIntent(new Intent().putExtra("key", "c129-fixture").putExtra("id", "video")
                .putExtra("tmdb_play_season_number", 1));
        current = Episode.create("第1集", "https://example.test/1.mp4");
        current.setSelected(true);
        next = Episode.create("第2集", "https://example.test/2.mp4");
        Flag flag = Flag.create("line");
        flag.getEpisodes().addAll(List.of(current, next));
        FlagAdapter flags = new FlagAdapter(host);
        flags.addAll(List.of(flag));
        EpisodeAdapter episodes = new EpisodeAdapter(host);
        episodes.addAll(List.of(current, next));
        ReflectionHelpers.setField(host, "mFlagAdapter", flags);
        ReflectionHelpers.setField(host, "mEpisodeAdapter", episodes);
        History history = new History();
        history.setVodFlag("line");
        history.setVodRemarks(current.getName());
        history.setEpisodeUrl(current.getUrl());
        history.setPosition(1000);
        history.setDuration(2000);
        ReflectionHelpers.setField(host, "mHistory", history);
        ReflectionHelpers.setField(host, "mService", new PlaybackService());
        Constructor<EpisodePositionCache> ctor = EpisodePositionCache.class.getDeclaredConstructor(BooleanSupplier.class, File.class);
        ctor.setAccessible(true);
        File file = new File("build/c129-integration/run2-behavior-cache.json");
        file.delete();
        cache = ctor.newInstance((BooleanSupplier) () -> true, file);
        singleton = Class.forName(EpisodePositionCache.class.getName() + "$Loader");
        previous = ReflectionHelpers.getStaticField(singleton, "INSTANCE");
        ReflectionHelpers.setStaticField(singleton, "INSTANCE", cache);
    }

    @After public void cleanup() {
        Setting.putIncognito(false);
        if (singleton != null) ReflectionHelpers.setStaticField(singleton, "INSTANCE", previous);
    }

    @Test public void savedSuccessorFallsBackToColdResume() {
        assertNotNull(ReflectionHelpers.callInstanceMethod(host, "logicalVodQueueTarget"));
        cache.put("c129-fixture", "video", "line", cacheName(next), 90000, 300000);
        assertNull("native zero-start must not replace saved episode progress",
                ReflectionHelpers.callInstanceMethod(host, "logicalVodQueueTarget"));
    }

    @Test public void cutoverCapturesPredecessorAndHonorsIncognitoAndPendingResume() {
        VodEpisodeQueue.Cutover cutover = new VodEpisodeQueue.Cutover(null, null, 145000, 300000, null);
        save(cutover);
        EpisodePositionCache.EpisodePosition stored = cache.get("c129-fixture", "video", "line", cacheName(current));
        assertNotNull("cutover must update per-episode cache, not only History", stored);
        assertEquals(145000, stored.position);
        assertEquals(300000, stored.duration);
        Setting.putIncognito(true);
        save(new VodEpisodeQueue.Cutover(null, null, 200000, 400000, null));
        assertEquals(145000, cache.get("c129-fixture", "video", "line", cacheName(current)).position);
        Setting.putIncognito(false);
        ReflectionHelpers.setField(host, "tmdbHistoryResumePending", true);
        save(new VodEpisodeQueue.Cutover(null, null, 220000, 400000, null));
        assertEquals(145000, cache.get("c129-fixture", "video", "line", cacheName(current)).position);
    }

    private void save(VodEpisodeQueue.Cutover cutover) {
        ReflectionHelpers.callInstanceMethod(host, "saveVodQueuePredecessor",
                ReflectionHelpers.ClassParameter.from(VodEpisodeQueue.Cutover.class, cutover));
    }
    private String cacheName(Episode episode) {
        int season = ReflectionHelpers.callInstanceMethod(host, "currentSourceSeasonNumber");
        return ReflectionHelpers.callInstanceMethod(host, "episodePositionCacheName",
                ReflectionHelpers.ClassParameter.from(Episode.class, episode), ReflectionHelpers.ClassParameter.from(int.class, season));
    }
    public static class TestApp extends com.fongmi.android.tv.App { @Override public void onCreate() { Init.set(this); } }
    public static class Host extends VideoActivity { @Override protected boolean isOwner() { return true; } }
    @Implements(VideoActivity.class) public static class PersistenceIsolation extends org.robolectric.shadows.ShadowActivity {
        @Implementation protected void saveHistorySnapshot(boolean exit) { }
    }
}
