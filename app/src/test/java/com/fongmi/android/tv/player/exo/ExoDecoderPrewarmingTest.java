package com.fongmi.android.tv.player.exo;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.os.Handler;
import android.os.Looper;

import androidx.media3.common.C;
import androidx.media3.common.Player;
import androidx.media3.exoplayer.Renderer;
import androidx.media3.exoplayer.RenderersFactory;
import androidx.media3.exoplayer.audio.AudioRendererEventListener;
import androidx.media3.exoplayer.metadata.MetadataOutput;
import androidx.media3.exoplayer.text.TextOutput;
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector;
import androidx.media3.exoplayer.video.MediaCodecVideoRenderer;
import androidx.media3.exoplayer.video.VideoRendererEventListener;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.player.PlayerManager;
import com.fongmi.android.tv.player.engine.ExoPlayerEngine;
import com.fongmi.android.tv.player.engine.PlayerEngine;
import com.fongmi.android.tv.player.exo.ass.ExoAssSession;
import com.fongmi.android.tv.player.exo.subtitle.ExoSubtitleSession;
import com.fongmi.android.tv.setting.PlayerSetting;
import com.fongmi.android.tv.setting.PreloadSetting;
import com.github.catvod.Init;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.util.ReflectionHelpers;

import java.util.ArrayList;
import java.util.List;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = ExoDecoderPrewarmingTest.TestApp.class)
public class ExoDecoderPrewarmingTest {

    private final List<ExoPlayerEngine> engines = new ArrayList<>();
    private final List<PlayerManager> managers = new ArrayList<>();

    @Before
    public void setUp() {
        PlayerSetting.putPlayer(PlayerSetting.EXO);
        PreloadSetting.putNextEpisodePreload(false);
        PreloadSetting.putDecoderPrewarmingEnabled(false);
    }

    @After
    public void tearDown() {
        for (ExoPlayerEngine engine : engines) engine.release();
        for (PlayerManager manager : managers) manager.release();
        PreloadSetting.putNextEpisodePreload(false);
        PreloadSetting.putDecoderPrewarmingEnabled(false);
    }

    @Test
    public void decoderPrewarmingDefaultsOffAndRequiresNextEpisodePreload() {
        assertFalse(PreloadSetting.isNextEpisodePreload());
        assertFalse(PreloadSetting.isDecoderPrewarmingEnabled());
        assertFalse(PreloadSetting.shouldPrewarmDecoder());

        PreloadSetting.putDecoderPrewarmingEnabled(true);
        assertTrue(PreloadSetting.isDecoderPrewarmingEnabled());
        assertFalse(PreloadSetting.shouldPrewarmDecoder());

        PreloadSetting.putNextEpisodePreload(true);
        assertTrue(PreloadSetting.shouldPrewarmDecoder());

        PreloadSetting.putNextEpisodePreload(false);
        assertTrue(PreloadSetting.isDecoderPrewarmingEnabled());
        assertFalse(PreloadSetting.shouldPrewarmDecoder());
    }

    @Test
    public void wrappedFactoryForwardsMatchingSecondaryVideoRendererWhenEnabled() {
        Handler handler = new Handler(Looper.getMainLooper());
        VideoRendererEventListener videoListener = new VideoRendererEventListener() {};
        AudioRendererEventListener audioListener = new AudioRendererEventListener() {};
        TextOutput textOutput = cueGroup -> {};
        MetadataOutput metadataOutput = metadata -> {};

        ExoRuntimeAwareVideoRenderer runtimePrimary = assertWrappedSecondary(
                ExoDecoderRuntimeProfiles.process().newSession(), true,
                handler, videoListener, audioListener, textOutput, metadataOutput,
                ExoRuntimeAwareVideoRenderer.class);
        assertNotNull(runtimePrimary);

        MediaCodecVideoRenderer plainPrimary = assertWrappedSecondary(
                null, true,
                handler, videoListener, audioListener, textOutput, metadataOutput,
                MediaCodecVideoRenderer.class);
        assertNotNull(plainPrimary);
        assertEquals(MediaCodecVideoRenderer.class, plainPrimary.getClass());

        assertNull(assertWrappedSecondary(
                ExoDecoderRuntimeProfiles.process().newSession(), false,
                handler, videoListener, audioListener, textOutput, metadataOutput,
                ExoRuntimeAwareVideoRenderer.class));
        assertNull(assertWrappedSecondary(
                null, false,
                handler, videoListener, audioListener, textOutput, metadataOutput,
                MediaCodecVideoRenderer.class));
    }

    @Test
    public void exoPlayerEngineDetectsPrewarmingToggleAndResetsAfterRebuild() {
        Player.Listener listener = new Player.Listener() {};
        ExoPlayerEngine engine = new ExoPlayerEngine(PlayerEngine.HARD, listener);
        engines.add(engine);

        assertFalse(engine.requiresDecoderPrewarmingRebuild());

        PreloadSetting.putNextEpisodePreload(true);
        assertFalse(engine.requiresDecoderPrewarmingRebuild());

        PreloadSetting.putDecoderPrewarmingEnabled(true);
        assertTrue(engine.requiresDecoderPrewarmingRebuild());

        engine.rebuild(listener);
        assertFalse(engine.requiresDecoderPrewarmingRebuild());

        PreloadSetting.putNextEpisodePreload(false);
        assertTrue(engine.requiresDecoderPrewarmingRebuild());
    }

    @Test
    public void playerManagerRebuildsExoBeforeNewPlaybackWhenPrewarmingChanges() {
        RecordingCallback callback = new RecordingCallback();
        PlayerManager manager = new PlayerManager(callback);
        managers.add(manager);
        Player before = manager.getPlayer();
        assertNotNull(before);
        assertTrue(manager.isExo());

        ReflectionHelpers.callInstanceMethod(manager, "prepareExoFrameSchedulingForNewPlayback");
        assertSame(before, manager.getPlayer());
        assertEquals(0, callback.rebuildCount);

        PreloadSetting.putNextEpisodePreload(true);
        PreloadSetting.putDecoderPrewarmingEnabled(true);

        ReflectionHelpers.callInstanceMethod(manager, "prepareExoFrameSchedulingForNewPlayback");

        Player after = manager.getPlayer();
        assertNotNull(after);
        assertNotSame(before, after);
        assertEquals(1, callback.rebuildCount);
        assertSame(after, callback.lastRebuiltPlayer);
        ExoPlayerEngine engine = ReflectionHelpers.getField(manager, "engine");
        assertFalse(engine.requiresDecoderPrewarmingRebuild());
    }

    @SuppressWarnings("unchecked")
    private <T extends Renderer> T assertWrappedSecondary(
            ExoDecoderRuntimeSession runtimeSession,
            boolean prewarmingEnabled,
            Handler handler,
            VideoRendererEventListener videoListener,
            AudioRendererEventListener audioListener,
            TextOutput textOutput,
            MetadataOutput metadataOutput,
            Class<T> expectedPrimaryClass) {
        ExoAssSession assSession = ExoAssSession.createIfEnabled(App.get(), false);
        ExoSubtitleSession subtitleSession = new ExoSubtitleSession();
        try {
            subtitleSession.wrapTrackSelector(new DefaultTrackSelector(App.get()));
            RenderersFactory base = ExoUtil.buildPlaybackRenderersFactory(
                    PlayerEngine.HARD,
                    runtimeSession,
                    ExoDecoderRuntimeSession.OutputConfig.unknown(),
                    ExoFrameSchedulingPlayerSettings.capture(PlayerEngine.HARD),
                    new ExoDolbyVisionPlaybackState(),
                    new ExoCompressedAudioDirectPolicy(App.get()),
                    new ExoDiagnosticCollector(),
                    null,
                    null,
                    prewarmingEnabled);
            RenderersFactory wrapped = subtitleSession.wrapRenderersFactory(
                    ExoUtil.withAssObserver(base, assSession));
            Renderer[] renderers = wrapped.createRenderers(
                    handler, videoListener, audioListener, textOutput, metadataOutput);
            T secondaryFound = null;
            boolean matchedPrimary = false;
            for (Renderer renderer : renderers) {
                Renderer secondary = wrapped.createSecondaryRenderer(
                        renderer, handler, videoListener, audioListener, textOutput, metadataOutput);
                if (renderer.getClass() == expectedPrimaryClass) {
                    matchedPrimary = true;
                    if (prewarmingEnabled) {
                        assertNotNull("Expected secondary renderer for " + expectedPrimaryClass.getSimpleName(), secondary);
                        assertNotSame(renderer, secondary);
                        assertEquals(expectedPrimaryClass, secondary.getClass());
                        secondaryFound = (T) secondary;
                    } else {
                        assertNull(secondary);
                    }
                } else if (renderer.getTrackType() == C.TRACK_TYPE_VIDEO
                        || renderer.getTrackType() == C.TRACK_TYPE_AUDIO
                        || renderer.getTrackType() == C.TRACK_TYPE_TEXT) {
                    assertNull("Non-primary renderer should not create secondary: " + renderer.getName(), secondary);
                }
            }
            assertTrue("Primary video renderer not found: " + expectedPrimaryClass.getSimpleName(), matchedPrimary);
            return secondaryFound;
        } finally {
            if (assSession != null) assSession.release();
            subtitleSession.release();
        }
    }

    private static final class RecordingCallback implements PlayerManager.Callback {
        int rebuildCount;
        Player lastRebuiltPlayer;

        @Override public void onPrepare() {}
        @Override public void onTracksChanged() {}
        @Override public void onTitlesChanged() {}
        @Override public void onError(String msg) {}
        @Override public void onReload(String msg) {}
        @Override public void onPlayerRebuild(Player newPlayer, boolean resetVideoSurface) {
            rebuildCount++;
            lastRebuiltPlayer = newPlayer;
        }
    }

    public static class TestApp extends App {
        @Override
        public void onCreate() {
            Init.set(this);
        }
    }
}
