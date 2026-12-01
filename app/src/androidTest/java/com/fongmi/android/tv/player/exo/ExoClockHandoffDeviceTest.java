package com.fongmi.android.tv.player.exo;

import static org.junit.Assert.*;

import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.ForwardingRenderer;
import androidx.media3.exoplayer.Renderer;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.Test;

import java.io.File;
import java.io.FileOutputStream;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

public class ExoClockHandoffDeviceTest {
    @Test public void slowVideoTailDoesNotFreezeTheBufferedSuccessorClock() throws Exception {
        var context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        File media = File.createTempFile("queue-clock", ".mkv", context.getCacheDir());
        try (var input = context.getAssets().open("exo-ass/sample-embedded.mkv");
             var output = new FileOutputStream(media)) {
            byte[] buffer = new byte[8192];
            int count;
            while ((count = input.read(buffer)) != -1) output.write(buffer, 0, count);
        }
        var player = new AtomicReference<ExoPlayer>();
        var error = new AtomicReference<PlaybackException>();
        var transition = new AtomicBoolean();
        var delayed = new AtomicBoolean();
        var delayUntil = new AtomicLong();
        var firstPosition = new AtomicLong(-1);
        var surface = androidx.media3.exoplayer.video.PlaceholderSurface.newInstance(context, false);
        try {
            main(() -> {
                var factory = ExoUtil.buildRenderersFactory();
                var exo = new ExoPlayer.Builder(context).setRenderersFactory((handler, video, audio, text, metadata) -> {
                    Renderer[] renderers = factory.createRenderers(handler, video, audio, text, metadata);
                    for (int i = 0; i < renderers.length; i++) {
                        if (renderers[i].getTrackType() != C.TRACK_TYPE_VIDEO) continue;
                        renderers[i] = new ForwardingRenderer(renderers[i]) {
                            private boolean heldFirstEnd;
                            private boolean delaying(boolean ended) {
                                if (!heldFirstEnd && ended) {
                                    heldFirstEnd = true;
                                    delayed.set(true);
                                    delayUntil.set(android.os.SystemClock.elapsedRealtime() + 12_500);
                                }
                                return heldFirstEnd && android.os.SystemClock.elapsedRealtime() < delayUntil.get();
                            }
                            @Override public boolean hasReadStreamToEnd() {
                                boolean ended = super.hasReadStreamToEnd();
                                return ended && !delaying(ended);
                            }
                            @Override public boolean isEnded() {
                                boolean ended = super.isEnded();
                                return ended && !delaying(ended);
                            }
                        };
                    }
                    return renderers;
                }).build();
                player.set(exo);
                exo.setVideoSurface(surface);
                exo.setTrackSelectionParameters(exo.getTrackSelectionParameters().buildUpon()
                        .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build());
                exo.addListener(new Player.Listener() {
                    @Override public void onPlayerError(PlaybackException failure) { error.set(failure); }
                    @Override public void onMediaItemTransition(MediaItem item, int reason) {
                        if (item != null && "successor".equals(item.mediaId) && reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) {
                            firstPosition.set(exo.getCurrentPosition());
                            transition.set(true);
                        }
                    }
                });
                exo.setMediaItems(java.util.List.of(new MediaItem.Builder().setUri(android.net.Uri.fromFile(media))
                        .setMediaId("predecessor").build(), new MediaItem.Builder().setUri(android.net.Uri.fromFile(media))
                        .setMediaId("successor").build()));
                exo.prepare();
                exo.play();
            });
            await(() -> player.get().getPlaybackState() == Player.STATE_READY, 10_000, "real audio/video predecessor ready");
            main(() -> player.get().seekTo(player.get().getDuration() - 2_000));
            await(() -> delayed.get(), 8_000, "fixture must delay the outgoing video EOS");
            await(() -> transition.get() || error.get() != null, 20_000, "native successor transition");
            assertNull("outgoing renderer delay must not cause a playback error", error.get());
            assertTrue("native AUTO must occur", transition.get());
            assertTrue("successor must begin near zero rather than inherit the delayed tail: " + firstPosition.get(), firstPosition.get() < 2_000);
            long at = firstPosition.get();
            await(() -> error.get() != null || player.get().getCurrentPosition() >= at + 3_000,
                    7_000, "the successor clock must keep advancing after native transition");
            assertNull("keep the stuck detector enabled without firing", error.get());
            System.out.println("ESP8_CLOCK_HANDOFF firstPositionMs=" + at + " delayed=" + delayed.get());
        } finally {
            main(() -> { if (player.get() != null) player.get().release(); });
            surface.release();
            media.delete();
        }
    }

    @Test public void nativeTransitionDiscardsOnlyFallbackClockTailDebt() throws Exception {
        Class<?> type = Class.forName("androidx.media3.exoplayer.DefaultMediaClock");
        Class<?> listenerType = Class.forName("androidx.media3.exoplayer.DefaultMediaClock$PlaybackParametersListener");
        var now = new AtomicLong(1_000);
        Object listener = java.lang.reflect.Proxy.newProxyInstance(listenerType.getClassLoader(), new Class<?>[]{listenerType}, (proxy, method, args) -> null);
        var clock = (androidx.media3.common.util.Clock) java.lang.reflect.Proxy.newProxyInstance(
                androidx.media3.common.util.Clock.class.getClassLoader(), new Class<?>[]{androidx.media3.common.util.Clock.class},
                (proxy, method, args) -> method.getReturnType() == long.class ? now.get() : null);
        var constructor = type.getDeclaredConstructor(listenerType, androidx.media3.common.util.Clock.class);
        constructor.setAccessible(true);
        Object mediaClock = constructor.newInstance(listener, clock);
        long boundary = 1_000_010_000_000L;
        var ready = new AtomicBoolean(true);
        var rendererTime = new AtomicLong(boundary - 1_000_000);
        var rendererClock = new androidx.media3.exoplayer.MediaClock() {
            @Override public long getPositionUs() { return rendererTime.get(); }
            @Override public androidx.media3.common.PlaybackParameters getPlaybackParameters() { return androidx.media3.common.PlaybackParameters.DEFAULT; }
            @Override public void setPlaybackParameters(androidx.media3.common.PlaybackParameters parameters) {}
        };
        var renderer = (Renderer) java.lang.reflect.Proxy.newProxyInstance(Renderer.class.getClassLoader(), new Class<?>[]{Renderer.class},
                (proxy, method, args) -> {
                    if (method.getName().equals("getMediaClock")) return rendererClock;
                    if (method.getName().equals("isReady")) return ready.get();
                    if (method.getName().equals("hasReadStreamToEnd")) return true;
                    if (method.getName().equals("getState")) return Renderer.STATE_STARTED;
                    if (method.getReturnType() == boolean.class) return false;
                    return null;
                });
        invokeClock(type, mediaClock, "resetPosition", new Class<?>[]{long.class}, boundary - 1_000_000);
        invokeClock(type, mediaClock, "start", new Class<?>[0]);
        invokeClock(type, mediaClock, "onRendererEnabled", new Class<?>[]{Renderer.class}, renderer);
        assertEquals(boundary - 1_000_000, syncClock(type, mediaClock));
        ready.set(false);
        syncClock(type, mediaClock);
        now.addAndGet(13_309);
        assertEquals("the outgoing stream remains free to finish its non-strict tail", boundary + 12_309_000,
                syncClock(type, mediaClock));
        try {
            invokeClock(type, mediaClock, "onMediaItemTransition", new Class<?>[]{long.class}, boundary);
        } catch (NoSuchMethodException baseline) {
            // The baseline has no native-boundary clock notification.
        }
        assertEquals("the fallback clock must start on the successor timeline", boundary,
                syncClock(type, mediaClock));
        rendererTime.set(boundary + 250_000);
        ready.set(true);
        assertEquals("the real audio clock must take over without waiting for tail debt", boundary + 250_000,
                syncClock(type, mediaClock));
        rendererTime.addAndGet(1_000_000);
        assertEquals(boundary + 1_250_000, syncClock(type, mediaClock));
        invokeClock(type, mediaClock, "onMediaItemTransition", new Class<?>[]{long.class}, boundary);
        assertEquals("native transition must not change an active renderer clock", boundary + 1_250_000,
                syncClock(type, mediaClock));
        ready.set(false);
        syncClock(type, mediaClock);
        now.addAndGet(5_000);
        long ahead = syncClock(type, mediaClock);
        rendererTime.addAndGet(100_000);
        ready.set(true);
        assertEquals("without a native transition retain ordinary monotonic catch-up", ahead,
                syncClock(type, mediaClock));
    }

    private static Object invokeClock(Class<?> type, Object clock, String name, Class<?>[] parameters, Object... values) throws Exception {
        var method = type.getDeclaredMethod(name, parameters);
        method.setAccessible(true);
        return method.invoke(clock, values);
    }

    private static long syncClock(Class<?> type, Object clock) throws Exception {
        return (Long) invokeClock(type, clock, "syncAndGetPositionUs", new Class<?>[]{boolean.class}, false);
    }

    @Test public void realSiteBufferedSuccessorDoesNotInheritTailClock() throws Exception {
        var arguments = InstrumentationRegistry.getArguments();
        String siteKey = arguments.getString("replay_site");
        String vodId = arguments.getString("replay_vod");
        org.junit.Assume.assumeTrue("opt-in real-source replay", siteKey != null && vodId != null);
        boolean perStream = Boolean.parseBoolean(arguments.getString("replay_per_stream", "false"));
        String replayFlag = arguments.getString("replay_flag", "a115");
        var config = com.fongmi.android.tv.api.config.VodConfig.get();
        config.ensureLoaded();
        var vod = com.fongmi.android.tv.api.SiteApi.detailContent(siteKey, vodId).getVod();
        var flag = vod.getFlags().stream().filter(value -> replayFlag.equals(value.getFlag())).findFirst().orElseThrow();
        assertTrue(flag.getEpisodes().size() > 1);
        var current = com.fongmi.android.tv.player.engine.PlaySpec.from(
                com.fongmi.android.tv.api.SiteApi.playerContent(siteKey, flag.getFlag(), flag.getEpisodes().get(0).getUrl()),
                "clock-current", androidx.media3.common.MediaMetadata.EMPTY);
        var next = com.fongmi.android.tv.player.engine.PlaySpec.from(
                com.fongmi.android.tv.api.SiteApi.playerContent(siteKey, flag.getFlag(), flag.getEpisodes().get(1).getUrl()),
                "clock-next", androidx.media3.common.MediaMetadata.EMPTY);
        var player = new AtomicReference<ExoPlayer>();
        var error = new AtomicReference<PlaybackException>();
        var transitioned = new AtomicBoolean();
        var firstPosition = new AtomicLong(-1);
        var renderedAtTransition = new AtomicLong(-1);
        var lastFrameBeforeTransitionUs = new AtomicLong(-1);
        var transitionFrameBoundaryUs = new AtomicLong(-1);
        var successorFrames = new AtomicLong();
        var firstSuccessorFrameUs = new AtomicLong(-1);
        var lastSuccessorFrameUs = new AtomicLong(-1);
        var surface = androidx.media3.exoplayer.video.PlaceholderSurface.newInstance(
                InstrumentationRegistry.getInstrumentation().getTargetContext(), false);
        try {
            main(() -> {
                var exo = new ExoPlayer.Builder(InstrumentationRegistry.getInstrumentation().getTargetContext())
                        .setRenderersFactory(ExoUtil.buildRenderersFactory())
                        .enablePerStreamMediaProgression(perStream).build();
                player.set(exo);
                exo.setVideoSurface(surface);
                exo.addListener(new Player.Listener() {
                    @Override public void onPlayerError(PlaybackException failure) { error.set(failure); }
                    @Override public void onMediaItemTransition(MediaItem item, int reason) {
                        if (item != null && "clock-next".equals(item.mediaId) && reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) {
                            firstPosition.set(exo.getCurrentPosition());
                            var counters = exo.getVideoDecoderCounters();
                            if (counters != null) renderedAtTransition.set(counters.renderedOutputBufferCount);
                            transitionFrameBoundaryUs.set(lastFrameBeforeTransitionUs.get());
                            transitioned.set(true);
                        }
                    }
                });
                exo.setVideoFrameMetadataListener((presentationTimeUs, releaseTimeNs, format, mediaFormat) -> {
                    if (!transitioned.get()) {
                        lastFrameBeforeTransitionUs.set(presentationTimeUs);
                        return;
                    }
                    long previousWindowEndUs = transitionFrameBoundaryUs.get();
                    if (previousWindowEndUs > presentationTimeUs + 1_000_000) {
                        firstSuccessorFrameUs.compareAndSet(-1, presentationTimeUs);
                        lastSuccessorFrameUs.set(presentationTimeUs);
                        successorFrames.incrementAndGet();
                    }
                });
                exo.setMediaItems(java.util.List.of(ExoUtil.getMediaItem(current, 0).buildUpon().setMediaId("clock-current").build(),
                        ExoUtil.getMediaItem(next, 0).buildUpon().setMediaId("clock-next").build()));
                exo.prepare();
                exo.play();
            });
            await(() -> error.get() != null || player.get().getPlaybackState() == Player.STATE_READY, 35_000, "real source ready");
            assertNull(error.get());
            main(() -> {
                System.out.println("ESP8_REAL_CLOCK ready duration=" + player.get().getDuration() + " perStream=" + perStream);
                player.get().seekTo(Math.max(0, player.get().getDuration() - 25_000));
            });
            await(() -> error.get() != null || player.get().getPlaybackState() == Player.STATE_READY && player.get().getCurrentPosition() > 1_000,
                    20_000, "real source tail seek ready");
            await(() -> error.get() != null || transitioned.get(), 75_000, "real source AUTO handoff");
            System.out.println("ESP8_REAL_CLOCK auto=" + transitioned.get() + " initial=" + firstPosition.get() + " error=" + error.get());
            assertNull("real source handoff error", error.get());
            assertTrue(transitioned.get());
            assertTrue("native successor starts at its own timeline, actual=" + firstPosition.get(), firstPosition.get() < 2_000);
            long start = firstPosition.get();
            await(() -> error.get() != null
                            || player.get().getCurrentPosition() > start + 5_000
                            && lastSuccessorFrameUs.get() > firstSuccessorFrameUs.get() + 5_000_000,
                    25_000, "real successor clock and decoded video frames advance");
            assertNull("do not suppress stuck detection", error.get());
            var observationStartMs = new AtomicLong();
            var renderedAtObservationStart = new AtomicLong();
            main(() -> {
                var exo = player.get();
                var counters = exo.getVideoDecoderCounters();
                assertNotNull(counters);
                counters.ensureUpdated();
                renderedAtObservationStart.set(counters.renderedOutputBufferCount);
                observationStartMs.set(exo.getCurrentPosition());
                assertTrue("successor video must reach the consuming output after transition",
                        renderedAtTransition.get() >= 0 && renderedAtObservationStart.get() > renderedAtTransition.get());
            });
            long observationStartPtsUs = lastSuccessorFrameUs.get();
            long observationEnd = android.os.SystemClock.elapsedRealtime() + 12_000;
            var previousPosition = new AtomicLong(observationStartMs.get());
            do {
                main(() -> {
                    assertNull("successor must survive the original ten-second stuck window", error.get());
                    long position = player.get().getCurrentPosition();
                    assertTrue("successor clock remains monotonic", position >= previousPosition.get());
                    previousPosition.set(position);
                });
                Thread.sleep(250);
            } while (android.os.SystemClock.elapsedRealtime() < observationEnd);
            main(() -> {
                var exo = player.get();
                assertNull(error.get());
                assertEquals(Player.STATE_READY, exo.getPlaybackState());
                assertEquals("clock-next", exo.getCurrentMediaItem().mediaId);
                var counters = exo.getVideoDecoderCounters();
                assertNotNull(counters);
                counters.ensureUpdated();
                long outputDelta = counters.renderedOutputBufferCount - renderedAtObservationStart.get();
                long clockMs = exo.getCurrentPosition();
                long ptsUs = lastSuccessorFrameUs.get();
                System.out.println("ESP8_REAL_CLOCK observed initial=" + start + " final=" + clockMs
                        + " buffered=" + exo.getBufferedPosition() + " ptsUs=" + firstSuccessorFrameUs.get() + ".." + ptsUs
                        + " successorAboutToRenderFrames=" + successorFrames.get() + " surfaceOutputDelta=" + outputDelta);
                assertTrue("successor clock must progress beyond the original stuck point",
                        clockMs > start + 10_000 && clockMs > observationStartMs.get() + 5_000);
                assertTrue("successor-local video PTS must keep advancing", ptsUs > observationStartPtsUs + 3_000_000);
                assertTrue("successor frames must continue to complete on the output surface", outputDelta >= 20);
            });
        } finally {
            main(() -> { if (player.get() != null) player.get().release(); });
            surface.release();
        }
    }

    private static void main(Runnable action) {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(action);
    }

    private static void await(java.util.function.BooleanSupplier condition, long timeoutMs, String description) throws Exception {
        long end = android.os.SystemClock.elapsedRealtime() + timeoutMs;
        var passed = new AtomicBoolean();
        do {
            main(() -> passed.set(condition.getAsBoolean()));
            if (passed.get()) return;
            Thread.sleep(50);
        } while (android.os.SystemClock.elapsedRealtime() < end);
        fail(description);
    }
}
