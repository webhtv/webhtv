package com.fongmi.android.tv.player;

import static org.junit.Assert.*;

import android.content.Context;
import android.graphics.Bitmap;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.MediaItem;
import androidx.media3.common.Player;
import androidx.media3.common.Tracks;
import androidx.media3.common.TrackGroup;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.text.Cue;
import androidx.media3.common.text.CueGroup;
import androidx.media3.mpvplayer.MpvPlayer;
import androidx.media3.mpvplayer.MpvPlayerConfig;
import androidx.media3.ui.PlayerView;
import androidx.media3.ui.SubtitleView;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.bean.Result;
import com.fongmi.android.tv.player.engine.PlaySpec;
import com.fongmi.android.tv.player.engine.PlayerEngine;
import com.fongmi.android.tv.player.exo.subtitle.ExoSubtitleSession;
import com.fongmi.android.tv.player.subtitle.LiveSubtitleTranslation;
import com.fongmi.android.tv.player.subtitle.SubtitleSource;
import com.fongmi.android.tv.player.subtitle.SubtitleTranslation;
import com.fongmi.android.tv.setting.PlayerSetting;
import com.fongmi.android.tv.ui.custom.LiveSubtitleOverlay;
import com.fongmi.android.tv.utils.SubtitleArchive;
import com.github.catvod.Init;
import com.github.catvod.utils.Path;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.annotation.LooperMode;
import org.robolectric.shadow.api.Shadow;
import org.robolectric.shadows.ShadowLooper;
import org.robolectric.util.ReflectionHelpers;

import java.io.File;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;

@RunWith(RobolectricTestRunner.class)
@LooperMode(LooperMode.Mode.PAUSED)
@Config(sdk = 28, application = PlayerTranslationTest.TestApp.class,
        shadows = {PlayerTranslationTest.WholeEngine.class, PlayerTranslationTest.LiveEngine.class})
public class PlayerTranslationTest {
    public static class TestApp extends App {
        @Override public void onCreate() { Init.set(this); }
    }

    @Test public void overlayAttachesAfterBothSubtitleViewsAndClearsOnUnbind() throws Exception {
        PlayerView host = new PlayerView(App.get());
        SubtitleView primary = host.getSubtitleView();
        ViewGroup parent = (ViewGroup) primary.getParent();
        SubtitleView secondary = new SubtitleView(App.get());
        parent.addView(secondary, parent.indexOfChild(primary) + 1, new FrameLayout.LayoutParams(-1, -1));
        int before = parent.getChildCount();
        LiveSubtitleOverlay overlay = new LiveSubtitleOverlay();
        overlay.bind(host);
        overlay.setText("translated line");
        ShadowLooper.idleMainLooper();
        SubtitleView translated = (SubtitleView) parent.getChildAt(parent.indexOfChild(secondary) + 1);
        assertEquals(before + 1, parent.getChildCount());
        assertFalse(translated.isSaveEnabled());
        assertFalse(translated.isClickable());
        assertFalse(translated.isFocusable());
        assertEquals("translated line", cueText(translated));
        overlay.setText("updated line");
        ShadowLooper.idleMainLooper();
        assertEquals("updated line", cueText(translated));
        assertEquals(before + 1, parent.getChildCount());
        overlay.unbind(host);
        ShadowLooper.idleMainLooper();
        assertEquals(before, parent.getChildCount());
        assertEquals("", cueText(translated));
        overlay.unbind(host);
        PlayerSetting.putSubtitleTextSize(0.07f);
        PlayerSetting.putSubtitlePosition(0.15f);
        try {
            overlay.bind(host);
            overlay.setText("styled line");
            ShadowLooper.idleMainLooper();
            SubtitleView styled = (SubtitleView) parent.getChildAt(parent.indexOfChild(secondary) + 1);
            assertEquals(0.07f, styled.getTextSize(), 0.0001f);
            assertEquals(0.15f, styled.getPosition(), 0.0001f);
            overlay.clear();
            ShadowLooper.idleMainLooper();
            assertEquals(before, parent.getChildCount());
            assertEquals("", cueText(styled));
        } finally {
            PlayerSetting.putSubtitleTextSize(0f);
            PlayerSetting.putSubtitlePosition(0f);
        }
    }

    @Test public void exoSecondaryObserverPublishesTextButNotBitmapAndRejectsOldRequest() throws Exception {
        ExoSubtitleSession session = new ExoSubtitleSession();
        AtomicReference<String> observed = new AtomicReference<>();
        session.setSecondaryCueListener(observed::set);
        Object selector = session.wrapTrackSelector(null);
        Method requestMethod = selector.getClass().getDeclaredMethod("request");
        requestMethod.setAccessible(true);
        Object request = requestMethod.invoke(selector);
        Method publish = ExoSubtitleSession.class.getDeclaredMethod("publish",
                selector.getClass(), request.getClass(), CueGroup.class);
        publish.setAccessible(true);
        publish.invoke(session, selector, request, cues(text("secondary"), bitmap()));
        ShadowLooper.idleMainLooper();
        assertEquals("secondary", observed.get());
        publish.invoke(session, selector, request, cues(bitmap()));
        ShadowLooper.idleMainLooper();
        assertEquals("", observed.get());
        publish.invoke(session, selector, request, cues(text("expired")));
        session.reset();
        ShadowLooper.idleMainLooper();
        assertEquals("", observed.get());
        session.release();
    }

    @Test public void exoPrimaryLiveTranslationReceivesPlainTextAndStopsOnEpisodeReplacement() throws Exception {
        try (Fixture fixture = new Fixture()) {
            PlayerManager manager = fixture.manager;
            assertTrue(manager.startLiveSubtitleTranslation(false, "zh-CN"));
            LiveSubtitleTranslation live = ReflectionHelpers.getField(manager, "liveSubtitleTranslation");
            LiveEngine boundary = Shadow.extract(live);
            Player.Listener listener = ReflectionHelpers.getField(manager, "listener");
            listener.onCues(cues(text("hello"), bitmap()));
            assertEquals("hello", boundary.lastInput);
            listener.onCues(cues(bitmap()));
            assertEquals("", boundary.lastInput);
            boundary.output.accept("你好");
            manager.getLiveSubtitleOverlay().bind(new PlayerView(App.get()));
            ReflectionHelpers.callInstanceMethod(manager, "beginPlaybackTrace",
                    ReflectionHelpers.ClassParameter.from(String.class, "start"),
                    ReflectionHelpers.ClassParameter.from(boolean.class, false));
            assertFalse(manager.isLiveSubtitleTranslationRunning());
            assertTrue(boundary.cancelled);
            assertFalse(boundary.current.getAsBoolean());
            assertNull(manager.getLiveSubtitleTranslationLanguage());
        }
    }

    @Test public void mpvTextObservationDeliversEachRoleAndClearsOnStopAndRelease() {
        Context context = App.get();
        MpvPlayer mpv = new MpvPlayer(context, MpvPlayerConfig.builder(context).build());
        mpv.setMediaItem(MediaItem.fromUri("https://fixture.test/v.mp4"));
        List<String> primary = new ArrayList<>();
        List<String> secondary = new ArrayList<>();
        mpv.observeSubtitleText(false, primary::add);
        mpv.observeSubtitleText(true, secondary::add);
        mpv.eventProperty("sub-text", "hello");
        mpv.eventProperty("secondary-sub-text", "hola");
        ShadowLooper.idleMainLooper();
        assertEquals("hello", mpv.getCurrentSubtitleText(false));
        assertEquals("hola", mpv.getCurrentSubtitleText(true));
        assertEquals("hello", primary.get(primary.size() - 1));
        assertEquals("hola", secondary.get(secondary.size() - 1));
        Thread late = new Thread(() -> mpv.eventProperty("sub-text", "expired"));
        try { late.start(); late.join(); } catch (InterruptedException error) { throw new AssertionError(error); }
        mpv.clearMediaItems();
        ShadowLooper.idleMainLooper();
        assertEquals("", mpv.getCurrentSubtitleText(false));
        assertEquals("", mpv.getCurrentSubtitleText(true));
        assertEquals("", primary.get(primary.size() - 1));
        assertEquals("", secondary.get(secondary.size() - 1));
        mpv.setMediaItem(MediaItem.fromUri("https://fixture.test/v2.mp4"));
        mpv.eventProperty("sub-text", "line2");
        ShadowLooper.idleMainLooper();
        assertEquals("line2", mpv.getCurrentSubtitleText(false));
        mpv.stop();
        ShadowLooper.idleMainLooper();
        assertEquals("", mpv.getCurrentSubtitleText(false));
        assertEquals("", mpv.getCurrentSubtitleText(true));
        assertEquals("", primary.get(primary.size() - 1));
        assertEquals("", secondary.get(secondary.size() - 1));
        mpv.release();
        ShadowLooper.idleMainLooper();
    }

    @Test public void wholeTranslationPublishesThroughSetSubPinsResultAndRejectsExpiredPlayback() throws Exception {
        try (Fixture fixture = new Fixture()) {
            PlayerManager manager = fixture.manager;
            File file = Path.cache("player-translation.vtt");
            Files.writeString(file.toPath(), "WEBVTT\n\n00:00:00.000 --> 00:00:01.000\nhello\n");
            SubtitleSource source = new SubtitleSource(android.net.Uri.parse("content://fixture/original.srt"),
                    MimeTypes.APPLICATION_SUBRIP, "original.srt");
            assertTrue(manager.startWholeSubtitleTranslation(source, "zh-CN"));
            SubtitleTranslation whole = ReflectionHelpers.getField(manager, "subtitleTranslation");
            WholeEngine boundary = Shadow.extract(whole);
            SubtitleTranslation.Callback old = boundary.callback;
            manager.stopSubtitleTranslation();
            old.onComplete(new SubtitleTranslation.TranslatedTrack(file, MimeTypes.TEXT_VTT, "old", "zh-CN"));
            ShadowLooper.idleMainLooper();
            assertNull(manager.getLastTranslatedSubtitle());
            assertTrue(fixture.spec.getSubs().isEmpty());

            assertTrue(manager.startWholeSubtitleTranslation(source, "zh-CN"));
            SubtitleTranslation.TranslatedTrack track = new SubtitleTranslation.TranslatedTrack(file, MimeTypes.TEXT_VTT, "new", "zh-CN");
            Thread worker = new Thread(() -> boundary.callback.onComplete(track));
            worker.start();
            worker.join();
            ShadowLooper.idleMainLooper();
            assertNotNull(fixture.addition.get());
            fixture.addition.get().accept(true);
            assertEquals(1, fixture.spec.getSubs().size());
            assertNotNull(manager.getLastTranslatedSubtitle());
            File archive = manager.getLastTranslatedSubtitle().file();
            assertEquals(archive.getAbsolutePath(), fixture.spec.getSubs().get(0).getUrl());
            assertEquals(Path.cache("subtitle/translation-player"), archive.getParentFile());
            assertEquals(Files.readString(file.toPath()), Files.readString(archive.toPath()));
            assertTrue(SubtitleTranslation.isTranslatedUri(android.net.Uri.fromFile(archive)));
            Map<java.nio.file.Path, Integer> retained = ReflectionHelpers.getStaticField(SubtitleArchive.class, "retained");
            assertEquals(Integer.valueOf(2), retained.get(archive.toPath()));
            pruneArchive();
            assertTrue(archive.isFile());
            manager.stop();
            assertNull(manager.getLastTranslatedSubtitle());
            assertFalse(retained.containsKey(archive.toPath()));
            pruneArchive();
            assertFalse(archive.exists());
            assertTrue(file.isFile());
            assertFalse(manager.hasActiveSubtitleTranslation());
        }
    }

    private static void pruneArchive() throws Exception {
        Method prune = SubtitleArchive.class.getDeclaredMethod("pruneCache", java.nio.file.Path.class, java.nio.file.Path.class, long.class);
        prune.setAccessible(true);
        prune.invoke(null, Path.cache("subtitle").toPath(), null, 0L);
    }

    @Test public void preparedAdvanceAndCommitRejectPreviousEpisodeCallbacks() {
        try (Fixture fixture = new Fixture()) {
            PlayerManager manager = fixture.manager;
            assertTrue(manager.startLiveSubtitleTranslation(false, "en"));
            LiveEngine live = Shadow.extract(ReflectionHelpers.<LiveSubtitleTranslation>getField(manager, "liveSubtitleTranslation"));
            Result next = new Result();
            next.setUrl("https://fixture.test/second.mp4");
            PlaySpec second = PlaySpec.from(next, "second", null);
            assertEquals(PlayerEngine.VodAdvanceResult.STARTED, manager.advancePreparedVod(second, "second", null));
            assertFalse(manager.hasActiveSubtitleTranslation());
            assertFalse(live.current.getAsBoolean());
            assertTrue(live.cancelled);
            SubtitleSource source = new SubtitleSource(android.net.Uri.parse("content://fixture/original.srt"),
                    MimeTypes.APPLICATION_SUBRIP, "original.srt");
            assertTrue(manager.startWholeSubtitleTranslation(source, "zh-CN"));
            WholeEngine whole = Shadow.extract(ReflectionHelpers.<SubtitleTranslation>getField(manager, "subtitleTranslation"));
            assertTrue(manager.commitPreparedVod(fixture.spec, "first"));
            assertFalse(manager.hasActiveSubtitleTranslation());
            assertFalse(whole.running);
            whole.callback.onComplete(new SubtitleTranslation.TranslatedTrack(Path.cache("old.vtt"), MimeTypes.TEXT_VTT, "old", "zh-CN"));
            ShadowLooper.idleMainLooper();
            assertNull(manager.getLastTranslatedSubtitle());
            assertNull(fixture.addition.get());
        }
    }

    @Test public void exoSecondaryTranslationRejectsBitmapPrimaryAndDetachesOnStop() throws Exception {
        try (Fixture fixture = new Fixture(true)) {
            PlayerManager manager = fixture.manager;
            ExoSubtitleSession session = manager.getSubtitleSession();
            Object selector = session.wrapTrackSelector(null);
            Object request = ReflectionHelpers.getField(selector, "request");
            Method publish = ExoSubtitleSession.class.getDeclaredMethod("publish", selector.getClass(), request.getClass(), CueGroup.class);
            publish.setAccessible(true);
            assertFalse(manager.canLiveTranslateSubtitle(false));
            assertTrue(manager.startLiveSubtitleTranslation(true, "ja"));
            LiveEngine live = Shadow.extract(ReflectionHelpers.<LiveSubtitleTranslation>getField(manager, "liveSubtitleTranslation"));
            publish.invoke(session, selector, request, cues(text("from-secondary"), bitmap()));
            ShadowLooper.idleMainLooper();
            assertEquals("from-secondary", live.lastInput);
            assertTrue(manager.setLiveSubtitleTranslationLanguage("en"));
            assertEquals("en", manager.getLiveSubtitleTranslationLanguage());
            manager.stopSubtitleTranslation();
            assertNull(ReflectionHelpers.getField(session, "secondaryCueListener"));
        }
    }

    @Test public void mpvEmbeddedTextTranslationCancelsOnEpisodeAdvance() {
        MpvPlayer mpv = new MpvPlayer(App.get(), MpvPlayerConfig.builder(App.get()).build());
        try (Fixture fixture = new Fixture()) {
            PlayerManager manager = fixture.manager;
            mpv.setMediaItem(MediaItem.fromUri("https://fixture.test/mpv.mp4"));
            ReflectionHelpers.setField(manager, "player", mpv);
            ReflectionHelpers.setField(manager, "playerType", PlayerSetting.MPV);
            assertTrue(manager.startLiveSubtitleTranslation(false, "zh-CN"));
            LiveEngine live = Shadow.extract(ReflectionHelpers.<LiveSubtitleTranslation>getField(manager, "liveSubtitleTranslation"));
            mpv.eventProperty("sub-text", "mpv dialogue");
            ShadowLooper.idleMainLooper();
            assertEquals("mpv dialogue", live.lastInput);
            Result next = new Result();
            next.setUrl("https://fixture.test/next.mp4");
            assertTrue(manager.commitPreparedVod(PlaySpec.from(next, "next", null), "next"));
            assertFalse(manager.isLiveSubtitleTranslationRunning());
            assertNull(ReflectionHelpers.getField(mpv, "primarySubtitleTextListener"));
        } finally {
            mpv.release();
        }
    }

    @Test public void fallbackEngineSwapsCancelTranslationAndClearOverlayBeforeRebind() throws Exception {
        try (Fixture fixture = new Fixture(true)) {
            PlayerManager manager = fixture.manager;
            PlayerView host = new PlayerView(App.get());
            manager.getLiveSubtitleOverlay().bind(host);
            assertTrue(manager.startLiveSubtitleTranslation(true, "zh-CN"));
            LiveEngine live = Shadow.extract(ReflectionHelpers.<LiveSubtitleTranslation>getField(manager, "liveSubtitleTranslation"));
            live.output.accept("你好");
            ShadowLooper.idleMainLooper();
            assertNotNull(ReflectionHelpers.getField(fixture.secondarySession, "secondaryCueListener"));
            assertEquals("你好", ReflectionHelpers.getField(manager.getLiveSubtitleOverlay(), "text"));
            assertNotNull(ReflectionHelpers.getField(manager.getLiveSubtitleOverlay(), "view"));

            AtomicReference<Boolean> releaseSawStopped = new AtomicReference<>();
            AtomicReference<Boolean> rebuildSawStopped = new AtomicReference<>();
            PlayerEngine baseEngine = ReflectionHelpers.getField(manager, "engine");
            PlayerEngine trackingEngine = (PlayerEngine) Proxy.newProxyInstance(PlayerEngine.class.getClassLoader(),
                    new Class<?>[]{PlayerEngine.class}, (proxy, method, args) -> {
                        if ("release".equals(method.getName())) {
                            releaseSawStopped.set(!manager.hasActiveSubtitleTranslation()
                                    && live.cancelled
                                    && ReflectionHelpers.getField(fixture.secondarySession, "secondaryCueListener") == null
                                    && "".equals(ReflectionHelpers.getField(manager.getLiveSubtitleOverlay(), "text"))
                                    && ReflectionHelpers.getField(manager.getLiveSubtitleOverlay(), "view") == null);
                            return null;
                        }
                        return method.invoke(baseEngine, args);
                    });
            ReflectionHelpers.setField(manager, "engine", trackingEngine);
            ReflectionHelpers.setField(manager, "callback", Proxy.newProxyInstance(PlayerManager.Callback.class.getClassLoader(),
                    new Class<?>[]{PlayerManager.Callback.class}, (proxy, method, args) -> {
                        if ("onPlayerRebuild".equals(method.getName())) {
                            rebuildSawStopped.set(!manager.hasActiveSubtitleTranslation()
                                    && live.cancelled
                                    && ReflectionHelpers.getField(fixture.secondarySession, "secondaryCueListener") == null
                                    && "".equals(ReflectionHelpers.getField(manager.getLiveSubtitleOverlay(), "text"))
                                    && ReflectionHelpers.getField(manager.getLiveSubtitleOverlay(), "view") == null);
                            ReflectionHelpers.setField(manager, "spec", null);
                        }
                        return defaultValue(method.getReturnType());
                    }));
            try {
                Method switchEngine = PlayerManager.class.getDeclaredMethod("switchEngine",
                        int.class, boolean.class, boolean.class, int.class, long.class, float.class, boolean.class, boolean.class, String.class);
                switchEngine.setAccessible(true);
                switchEngine.invoke(manager, PlayerSetting.EXO, false, false, PlayerEngine.HARD, 0L, 1f, false, false, "fallback-decode:timeout");
                assertEquals(Boolean.TRUE, releaseSawStopped.get());
                assertEquals(Boolean.TRUE, rebuildSawStopped.get());
                assertFalse(manager.hasActiveSubtitleTranslation());
            } finally {
                PlayerEngine rebuilt = ReflectionHelpers.getField(manager, "engine");
                if (rebuilt != null && rebuilt != trackingEngine && rebuilt != fixture.originalEngine) rebuilt.release();
            }
        }

        try (Fixture fixture = new Fixture()) {
            PlayerManager manager = fixture.manager;
            PlayerView host = new PlayerView(App.get());
            manager.getLiveSubtitleOverlay().bind(host);
            assertTrue(manager.startLiveSubtitleTranslation(false, "zh-CN"));
            LiveEngine live = Shadow.extract(ReflectionHelpers.<LiveSubtitleTranslation>getField(manager, "liveSubtitleTranslation"));
            live.output.accept("重试前");
            ShadowLooper.idleMainLooper();
            assertNotNull(ReflectionHelpers.getField(manager.getLiveSubtitleOverlay(), "view"));

            AtomicReference<Boolean> releaseSawStopped = new AtomicReference<>();
            PlayerEngine baseEngine = ReflectionHelpers.getField(manager, "engine");
            PlayerEngine trackingEngine = (PlayerEngine) Proxy.newProxyInstance(PlayerEngine.class.getClassLoader(),
                    new Class<?>[]{PlayerEngine.class}, (proxy, method, args) -> {
                        if ("release".equals(method.getName())) {
                            releaseSawStopped.set(!manager.hasActiveSubtitleTranslation()
                                    && live.cancelled
                                    && "".equals(ReflectionHelpers.getField(manager.getLiveSubtitleOverlay(), "text"))
                                    && ReflectionHelpers.getField(manager.getLiveSubtitleOverlay(), "view") == null);
                            return null;
                        }
                        return method.invoke(baseEngine, args);
                    });
            ReflectionHelpers.setField(manager, "engine", trackingEngine);
            try {
                Method rebuildRetry = PlayerManager.class.getDeclaredMethod("rebuildHardDecodeRetryEngine");
                rebuildRetry.setAccessible(true);
                rebuildRetry.invoke(manager);
                assertEquals(Boolean.TRUE, releaseSawStopped.get());
                assertFalse(manager.hasActiveSubtitleTranslation());
                assertTrue(live.cancelled);
            } finally {
                PlayerEngine rebuilt = ReflectionHelpers.getField(manager, "engine");
                if (rebuilt != null && rebuilt != trackingEngine && rebuilt != fixture.originalEngine) rebuilt.release();
            }
        }
    }

    @Test public void allFallbackEngineTransitionsStopSubtitleTranslationBeforeReleaseAndRebind() throws Exception {
        java.nio.file.Path root = java.nio.file.Path.of("").toAbsolutePath();
        java.nio.file.Path sourcePath = root.resolve(java.nio.file.Path.of(
                "app", "src", "main", "java", "com", "fongmi", "android", "tv", "player", "PlayerManager.java"));
        if (!Files.exists(sourcePath)) {
            sourcePath = root.resolve(java.nio.file.Path.of(
                    "src", "main", "java", "com", "fongmi", "android", "tv", "player", "PlayerManager.java"));
        }
        String source = Files.readString(sourcePath).replace("\r\n", "\n");

        assertStopPrecedes(source, "private void switchEngine(int type, boolean chosen, boolean notifyPrepare, int decode, long position, float speed, boolean repeat, boolean wasPlayWhenReady, String cause)",
                "private void rebuildPlayer()", "engine.release();", "callback.onPlayerRebuild(");
        assertStopPrecedes(source, "private boolean switchIjkRuntimeFallback(",
                "private long ijkRuntimeVodResumePosition(", "engine.release();", "callback.onPlayerRebuild(");
        assertStopPrecedes(source, "private void prepareIjkRuntimeForUserPlayback()",
                "private void beginIjkRuntimeManualOverride()", "engine.release();", "callback.onPlayerRebuild(");
        assertStopPrecedes(source, "private void rebuildHardDecodeRetryEngine()",
                "private boolean retryHardDecodeSwitch(", "engine.rebuild(listener);", "engine.release();");
        String retry = methodSlice(source, "private boolean retryHardDecodeSwitch(", "private boolean retryExoTunnelingFailure(");
        int retryRebuild = retry.indexOf("rebuildHardDecodeRetryEngine();");
        int retryCallback = retry.indexOf("callback.onPlayerRebuild(");
        assertTrue(retryRebuild >= 0 && retryCallback > retryRebuild);
    }

    private static void assertStopPrecedes(String source, String startToken, String endToken, String first, String second) {
        String body = methodSlice(source, startToken, endToken);
        int stop = body.indexOf("stopSubtitleTranslation();");
        int firstIndex = body.indexOf(first);
        int secondIndex = body.indexOf(second);
        assertTrue("stopSubtitleTranslation missing in " + startToken, stop >= 0);
        assertTrue("missing " + first + " in " + startToken, firstIndex > stop);
        assertTrue("missing " + second + " in " + startToken, secondIndex > stop);
    }

    private static String methodSlice(String source, String startToken, String endToken) {
        int start = source.indexOf(startToken);
        assertTrue("missing start token: " + startToken, start >= 0);
        int end = source.indexOf(endToken, start);
        assertTrue("missing end token: " + endToken, end > start);
        return source.substring(start, end);
    }

    private static Cue text(String value) { return new Cue.Builder().setText(value).build(); }
    private static Cue bitmap() { return new Cue.Builder().setBitmap(Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)).build(); }
    private static CueGroup cues(Cue... value) { return new CueGroup(List.of(value), 0); }
    private static String cueText(SubtitleView view) throws Exception {
        var field = SubtitleView.class.getDeclaredField("cues");
        field.setAccessible(true);
        @SuppressWarnings("unchecked") List<Cue> cues = (List<Cue>) field.get(view);
        return cues.stream().filter(cue -> cue.text != null).map(cue -> cue.text.toString()).findFirst().orElse("");
    }

    private static final class Fixture implements AutoCloseable {
        final ExoSubtitleSession secondarySession = new ExoSubtitleSession();
        final PlayerManager manager = new PlayerManager(null) {
            @Override public ExoSubtitleSession getSubtitleSession() { return secondarySession; }
        };
        final Object originalEngine = ReflectionHelpers.getField(manager, "engine");
        final Object originalPlayer = ReflectionHelpers.getField(manager, "player");
        final AtomicReference<Consumer<Boolean>> addition = new AtomicReference<>();
        final PlaySpec spec;
        Fixture() {
            this(false);
        }
        @SuppressWarnings("unchecked")
        Fixture(boolean secondary) {
            Result result = new Result();
            result.setUrl("https://fixture.test/video.mp4");
            spec = PlaySpec.from(result, "translation", null);
            Format format = new Format.Builder().setId("subtitle").setSampleMimeType(MimeTypes.APPLICATION_SUBRIP).build();
            Format pgs = new Format.Builder().setId("bitmap").setSampleMimeType(MimeTypes.APPLICATION_PGS).build();
            List<Tracks.Group> groups = new ArrayList<>();
            if (secondary) groups.add(new Tracks.Group(new TrackGroup(pgs), false, new int[]{C.FORMAT_HANDLED}, new boolean[]{true}));
            groups.add(new Tracks.Group(new TrackGroup(format), false, new int[]{C.FORMAT_HANDLED}, new boolean[]{true}));
            Tracks tracks = new Tracks(groups);
            PlayerEngine engine = (PlayerEngine) Proxy.newProxyInstance(PlayerEngine.class.getClassLoader(),
                    new Class<?>[]{PlayerEngine.class}, (proxy, method, args) -> {
                        switch (method.getName()) {
                            case "advancePreparedVod" -> { return PlayerEngine.VodAdvanceResult.STARTED; }
                            case "commitVodPlaylistItem" -> { return true; }
                            case "addSubtitle" -> { addition.set((Consumer<Boolean>) args[1]); return PlayerEngine.SubtitleAddition.SUBMITTED; }
                            case "getCurrentTracks" -> { return tracks; }
                            case "supportsSecondarySubtitle" -> { return secondary; }
                            case "isPrimarySubtitleSelected" -> { return (secondary ? pgs : format).equals(args[0]); }
                            case "isSecondarySubtitleSelected" -> { return secondary && format.equals(args[0]); }
                        }
                        return defaultValue(method.getReturnType());
                    });
            Player player = (Player) Proxy.newProxyInstance(Player.class.getClassLoader(),
                    new Class<?>[]{Player.class}, (proxy, method, args) -> {
                        if (method.getName().equals("getCurrentCues")) return CueGroup.EMPTY_TIME_ZERO;
                        if (method.getName().equals("getCurrentTracks")) return tracks;
                        return defaultValue(method.getReturnType());
                    });
            ReflectionHelpers.setField(manager, "engine", engine);
            ReflectionHelpers.setField(manager, "player", player);
            ReflectionHelpers.setField(manager, "playerType", PlayerSetting.EXO);
            ReflectionHelpers.setField(manager, "spec", spec);
            ReflectionHelpers.setField(manager, "callback", Proxy.newProxyInstance(PlayerManager.Callback.class.getClassLoader(),
                    new Class<?>[]{PlayerManager.Callback.class}, (proxy, method, args) -> defaultValue(method.getReturnType())));
        }
        @Override public void close() {
            manager.stopSubtitleTranslation();
            secondarySession.release();
            ReflectionHelpers.setField(manager, "engine", originalEngine);
            ReflectionHelpers.setField(manager, "player", originalPlayer);
            manager.release();
            ShadowLooper.idleMainLooper();
        }
    }

    private static Object defaultValue(Class<?> type) {
        if (type == boolean.class) return false;
        if (type == int.class) return 0;
        if (type == long.class) return 0L;
        if (type == float.class) return 1f;
        return null;
    }

    @Implements(SubtitleTranslation.class)
    public static class WholeEngine {
        SubtitleTranslation.Callback callback;
        boolean running;
        @Implementation protected boolean start(SubtitleSource source, String language, String label, BooleanSupplier current, SubtitleTranslation.Callback callback) {
            this.callback = callback; running = true; return true;
        }
        @Implementation protected boolean isRunning() { return running; }
        @Implementation protected void cancel() { running = false; }
    }

    @Implements(LiveSubtitleTranslation.class)
    public static class LiveEngine {
        BooleanSupplier current;
        Supplier<String> input;
        Consumer<String> output;
        String lastInput;
        String language;
        boolean running;
        boolean cancelled;
        @Implementation protected boolean start(String language, BooleanSupplier current, Supplier<String> input, Consumer<String> output, Runnable changed, Consumer<String> error) {
            this.language = language; this.current = current; this.input = input; this.output = output; running = true; changed.run(); return true;
        }
        @Implementation protected void onInputChanged() { lastInput = input.get(); }
        @Implementation protected boolean isRunning() { return running; }
        @Implementation protected String getLanguage() { return running ? language : null; }
        @Implementation protected boolean setLanguage(String next) {
            if (!running || next == null || next.isBlank()) return false;
            this.language = next; return true;
        }
        @Implementation protected void cancel() { running = false; cancelled = true; }
    }
}
