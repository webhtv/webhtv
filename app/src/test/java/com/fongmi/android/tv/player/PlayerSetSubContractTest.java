package com.fongmi.android.tv.player;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.PlaybackParameters;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.bean.Result;
import com.fongmi.android.tv.bean.Sub;
import com.fongmi.android.tv.bean.SubtitleSearchItem;
import com.fongmi.android.tv.player.engine.PlaySpec;
import com.fongmi.android.tv.player.engine.PlayerEngine;
import com.fongmi.android.tv.player.exo.ExoUtil;
import com.github.catvod.Init;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.util.ReflectionHelpers;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = PlayerSetSubContractTest.TestApp.class)
public class PlayerSetSubContractTest {

    public static class TestApp extends App {
        @Override
        public void onCreate() {
            Init.set(this);
        }
    }

    @Test
    public void searchItemToSubProducesForcedExternalSubtitleWithInferredMime() {
        SubtitleSearchItem item = SubtitleSearchItem.from(0, "episode01.vtt", "/cache/subtitle/abc.vtt", "zh");
        Sub sub = item.toSub();
        assertEquals("episode01.vtt", sub.getName());
        assertEquals("/cache/subtitle/abc.vtt", sub.getUrl());
        assertEquals("zh", sub.getLang());
        assertEquals(MimeTypes.TEXT_VTT, sub.getFormat());
        assertTrue(sub.isForced());
        assertEquals(C.SELECTION_FLAG_FORCED, sub.getFlag());

        Result r = new Result();
        r.setUrl("https://fixture.test/v.mp4");
        r.setSubs(new ArrayList<>(List.of(sub)));
        PlaySpec spec = PlaySpec.from(r, "k", null);
        MediaItem mediaItem = ExoUtil.getMediaItem(spec, PlayerEngine.HARD);
        assertEquals(1, mediaItem.localConfiguration.subtitleConfigurations.size());
        MediaItem.SubtitleConfiguration cfg = mediaItem.localConfiguration.subtitleConfigurations.get(0);
        assertEquals(MimeTypes.TEXT_VTT, cfg.mimeType);
        assertEquals(C.SELECTION_FLAG_FORCED, cfg.selectionFlags);
        assertEquals("zh", cfg.language);
    }

    @Test
    public void reselectingAnExistingSubtitlePromotesTheLatestChoiceWithoutDuplicates() {
        Result result = new Result();
        result.setUrl("https://fixture.test/video.mp4");
        PlaySpec spec = PlaySpec.from(result, "movie", null);
        spec.setSub(Sub.from("/cache/first.srt"));
        spec.setSub(Sub.from("/cache/second.ass"));
        spec.setSub(Sub.from("first-again.srt", "/cache/first.srt", "zh", MimeTypes.APPLICATION_SUBRIP));
        assertEquals(2, spec.getSubs().size());
        assertEquals("first-again.srt", spec.getSubs().get(0).getName());
        assertEquals("/cache/second.ass", spec.getSubs().get(1).getUrl());
        assertEquals("zh", spec.getSubs().get(0).getLang());
        assertTrue(spec.getSubs().get(0).isForced());
        assertEquals(C.SELECTION_FLAG_AUTOSELECT, spec.getSubs().get(1).getFlag());
    }

    @Test
    public void setSubPreservesPausedVodPositionSpeedAndRetiresPinsOnSwitch() {
        AtomicLong startedPosition = new AtomicLong(-999L);
        AtomicReference<Boolean> startedPlaying = new AtomicReference<>();
        AtomicReference<PlaybackParameters> speed = new AtomicReference<>(PlaybackParameters.DEFAULT);
        PlayerManager manager = new PlayerManager(null);
        Object originalEngine = ReflectionHelpers.getField(manager, "engine");
        Object originalPlayer = ReflectionHelpers.getField(manager, "player");
        try {
            Result r = new Result();
            r.setUrl("https://fixture.test/movie.mp4");
            PlaySpec spec = PlaySpec.from(r, "vod-key", null);
            ReflectionHelpers.setField(manager, "spec", spec);
            ReflectionHelpers.setField(manager, "callback", Proxy.newProxyInstance(
                    PlayerManager.Callback.class.getClassLoader(),
                    new Class<?>[]{PlayerManager.Callback.class},
                    (p, m, a) -> null));
            PlayerEngine engine = (PlayerEngine) Proxy.newProxyInstance(
                    PlayerEngine.class.getClassLoader(),
                    new Class<?>[]{PlayerEngine.class},
                    (p, m, a) -> {
                        if ("start".equals(m.getName()) && a != null && a.length == 3) {
                            startedPosition.set((Long) a[1]);
                            startedPlaying.set((Boolean) a[2]);
                            speed.set(PlaybackParameters.DEFAULT);
                            return null;
                        }
                        if ("addSubtitle".equals(m.getName())) return PlayerEngine.SubtitleAddition.MEDIA_ITEM_CONFIGURATION;
                        if ("getDecode".equals(m.getName())) return PlayerEngine.HARD;
                        if ("isVod".equals(m.getName())) return true;
                        if (m.getReturnType() == boolean.class) return false;
                        if (m.getReturnType() == int.class) return 0;
                        if (m.getReturnType() == long.class) return 0L;
                        return null;
                    });
            androidx.media3.common.Player fakePlayer = (androidx.media3.common.Player) Proxy.newProxyInstance(
                    androidx.media3.common.Player.class.getClassLoader(),
                    new Class<?>[]{androidx.media3.common.Player.class},
                    (p, m, a) -> {
                        if ("getCurrentPosition".equals(m.getName())) return 123_456L;
                        if ("getDuration".equals(m.getName())) return 600_000L;
                        if ("getPlayWhenReady".equals(m.getName())) return false;
                        if ("isCommandAvailable".equals(m.getName())) return (int) a[0] == androidx.media3.common.Player.COMMAND_SET_SPEED_AND_PITCH;
                        if ("getPlaybackParameters".equals(m.getName())) return speed.get();
                        if ("setPlaybackParameters".equals(m.getName())) speed.set((PlaybackParameters) a[0]);
                        if (m.getReturnType() == boolean.class) return false;
                        if (m.getReturnType() == int.class) return 0;
                        if (m.getReturnType() == long.class) return 0L;
                        if (m.getReturnType() == float.class) return 1f;
                        return null;
                    });
            ReflectionHelpers.setField(manager, "engine", engine);
            ReflectionHelpers.setField(manager, "player", fakePlayer);
            ReflectionHelpers.setField(manager, "userPlaybackSpeed", 1.5f);

            manager.setSub(SubtitleSearchItem.from(0, "movie.srt", "/tmp/movie.srt", "zh").toSub());
            assertEquals(123_456L, startedPosition.get());
            assertEquals(Boolean.FALSE, startedPlaying.get());
            assertEquals(1.5f, speed.get().speed, 0f);
            assertEquals(1, spec.getSubs().size());
            assertEquals("/tmp/movie.srt", spec.getSubs().get(0).getUrl());

            java.io.File local = com.github.catvod.utils.Path.cache("subtitle/session.srt");
            manager.setSub(Sub.from(local.getAbsolutePath()));
            manager.setSub(Sub.from(local.getAbsolutePath()));
            assertEquals(2, spec.getSubs().size());
            java.util.Map<java.nio.file.Path, Integer> retained = ReflectionHelpers.getStaticField(
                    com.fongmi.android.tv.utils.SubtitleArchive.class, "retained");
            var path = local.toPath().toAbsolutePath().normalize();
            assertEquals(Integer.valueOf(1), retained.get(path));
            AtomicInteger traceEvents = new AtomicInteger();
            Runnable listener = traceEvents::incrementAndGet;
            manager.addPlaybackTraceListener(listener);
            ReflectionHelpers.callInstanceMethod(manager, "beginPlaybackTrace",
                    ReflectionHelpers.ClassParameter.from(String.class, "start"),
                    ReflectionHelpers.ClassParameter.from(boolean.class, false));
            org.robolectric.shadows.ShadowLooper.idleMainLooper();
            assertEquals(1, traceEvents.get());
            assertTrue(!retained.containsKey(path));
            manager.removePlaybackTraceListener(listener);
            manager.stop();
            assertEquals(1, traceEvents.get());
        } finally {
            ReflectionHelpers.setField(manager, "engine", originalEngine);
            ReflectionHelpers.setField(manager, "player", originalPlayer);
            manager.release();
            org.robolectric.shadows.ShadowLooper.idleMainLooper();
        }
    }

    @Test
    public void releasedPlayerRejectsSubtitleEvenWhenSpecStillExists() {
        PlayerManager manager = new PlayerManager(null);
        Result source = new Result();
        source.setUrl("https://fixture.test/v.mp4");
        PlaySpec spec = PlaySpec.from(source, "key", null);
        ReflectionHelpers.setField(manager, "spec", spec);
        AtomicInteger notifications = new AtomicInteger();
        manager.addPlaybackTraceListener(notifications::incrementAndGet);
        manager.release();
        manager.setSub(Sub.from("/tmp/stale.srt"));
        assertTrue(spec.getSubs().isEmpty());
        assertEquals(1, notifications.get());
    }

    @Test
    public void filterOutTextTracksDropsPersistedDisabledSubtitleButKeepsAudio() {
        com.fongmi.android.tv.bean.Track disabledText = com.fongmi.android.tv.bean.Track.disabled(C.TRACK_TYPE_TEXT, "关闭字幕");
        com.fongmi.android.tv.bean.Track audio = new com.fongmi.android.tv.bean.Track(C.TRACK_TYPE_AUDIO, "Audio 2", "aac");
        List<com.fongmi.android.tv.bean.Track> filtered = PlayerManager.filterOutTextTracks(List.of(disabledText, audio));
        assertEquals(1, filtered.size());
        assertEquals(C.TRACK_TYPE_AUDIO, filtered.get(0).getType());
    }

    @Test
    @SuppressWarnings("unchecked")
    public void dynamicAddSubtitleUpdatesSpecWithoutReloadAndHandlesFailureOrStaleCallback() throws Exception {
        PlayerManager manager = new PlayerManager(null);
        Object originalEngine = ReflectionHelpers.getField(manager, "engine");
        Object originalPlayer = ReflectionHelpers.getField(manager, "player");
        AtomicInteger startCalls = new AtomicInteger();
        AtomicInteger tracksChangedCalls = new AtomicInteger();
        AtomicInteger cancelCalls = new AtomicInteger();
        AtomicReference<PlayerEngine.SubtitleAddition> nextMode = new AtomicReference<>(PlayerEngine.SubtitleAddition.SUBMITTED);
        AtomicReference<java.util.function.Consumer<Boolean>> pendingCallback = new AtomicReference<>();
        java.io.File cacheRoot = com.github.catvod.utils.Path.cache("subtitle");
        cacheRoot.mkdirs();
        java.io.File subA = new java.io.File(cacheRoot, "dynamic-a.srt");
        java.io.File subB = new java.io.File(cacheRoot, "dynamic-b.ass");
        java.io.File subC = new java.io.File(cacheRoot, "dynamic-c.srt");
        java.nio.file.Files.writeString(subA.toPath(), "1\n00:00:01,000 --> 00:00:02,000\nA\n");
        java.nio.file.Files.writeString(subB.toPath(), "bad");
        java.nio.file.Files.writeString(subC.toPath(), "1\n00:00:01,000 --> 00:00:02,000\nC\n");
        try {
            Result r = new Result();
            r.setUrl("https://fixture.test/hls.m3u8");
            PlaySpec spec = PlaySpec.from(r, "vod-dyn", null);
            ReflectionHelpers.setField(manager, "spec", spec);
            ReflectionHelpers.setField(manager, "callback", Proxy.newProxyInstance(
                    PlayerManager.Callback.class.getClassLoader(),
                    new Class<?>[]{PlayerManager.Callback.class},
                    (p, m, a) -> {
                        if ("onTracksChanged".equals(m.getName())) tracksChangedCalls.incrementAndGet();
                        return null;
                    }));
            PlayerEngine engine = (PlayerEngine) Proxy.newProxyInstance(
                    PlayerEngine.class.getClassLoader(),
                    new Class<?>[]{PlayerEngine.class},
                    (p, m, a) -> {
                        if ("start".equals(m.getName())) { startCalls.incrementAndGet(); return null; }
                        if ("addSubtitle".equals(m.getName())) {
                            pendingCallback.set((java.util.function.Consumer<Boolean>) a[1]);
                            return nextMode.get();
                        }
                        if ("cancelPendingSubtitleSelection".equals(m.getName())) { cancelCalls.incrementAndGet(); return null; }
                        if ("getDecode".equals(m.getName())) return PlayerEngine.HARD;
                        if ("isVod".equals(m.getName())) return true;
                        if (m.getReturnType() == boolean.class) return false;
                        if (m.getReturnType() == int.class) return 0;
                        if (m.getReturnType() == long.class) return 0L;
                        return null;
                    });
            ReflectionHelpers.setField(manager, "engine", engine);
            java.util.Map<java.nio.file.Path, Integer> retained = ReflectionHelpers.getStaticField(
                    com.fongmi.android.tv.utils.SubtitleArchive.class, "retained");
            java.nio.file.Path pathA = subA.toPath().toAbsolutePath().normalize();
            java.nio.file.Path pathB = subB.toPath().toAbsolutePath().normalize();
            java.nio.file.Path pathC = subC.toPath().toAbsolutePath().normalize();

            manager.setSub(Sub.from(subA.getAbsolutePath()));
            assertEquals(0, startCalls.get());
            assertTrue(spec.getSubs().isEmpty());
            pendingCallback.get().accept(true);
            assertEquals(0, startCalls.get());
            assertEquals(1, spec.getSubs().size());
            assertEquals(subA.getAbsolutePath(), spec.getSubs().get(0).getUrl());
            assertEquals(1, tracksChangedCalls.get());
            assertEquals(Integer.valueOf(1), retained.get(pathA));

            manager.setSub(Sub.from(subB.getAbsolutePath()));
            assertEquals(Integer.valueOf(1), retained.get(pathB));
            pendingCallback.get().accept(false);
            assertEquals(0, startCalls.get());
            assertEquals(1, spec.getSubs().size());
            assertEquals(null, retained.get(pathB));

            manager.setSub(Sub.from(subB.getAbsolutePath()));
            var staleCb = pendingCallback.get();
            manager.setSub(Sub.from(subC.getAbsolutePath()));
            var freshCb = pendingCallback.get();
            staleCb.accept(true);
            assertEquals(1, spec.getSubs().size());
            assertEquals(null, retained.get(pathB));
            freshCb.accept(true);
            assertEquals(2, spec.getSubs().size());
            assertEquals(subC.getAbsolutePath(), spec.getSubs().get(0).getUrl());
            assertTrue(spec.getSubs().get(0).isForced());
            assertEquals(C.SELECTION_FLAG_AUTOSELECT, spec.getSubs().get(1).getFlag());
            assertEquals(Integer.valueOf(1), retained.get(pathC));
            assertTrue(cancelCalls.get() >= 3);

            nextMode.set(PlayerEngine.SubtitleAddition.REJECTED);
            manager.setSub(Sub.from(subB.getAbsolutePath()));
            assertEquals(0, startCalls.get());
            assertEquals(2, spec.getSubs().size());
            assertEquals(null, retained.get(pathB));
        } finally {
            ReflectionHelpers.setField(manager, "engine", originalEngine);
            ReflectionHelpers.setField(manager, "player", originalPlayer);
            manager.release();
            org.robolectric.shadows.ShadowLooper.idleMainLooper();
            java.nio.file.Files.deleteIfExists(subA.toPath());
            java.nio.file.Files.deleteIfExists(subB.toPath());
            java.nio.file.Files.deleteIfExists(subC.toPath());
        }
    }
}
