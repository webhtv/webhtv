package com.fongmi.android.tv.player.exo;

import static org.junit.Assert.*;

import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.Timeline;
import androidx.media3.common.util.Clock;
import androidx.media3.common.util.HandlerWrapper;
import androidx.media3.common.util.StuckPlayerDetector;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.ForwardingRenderer;
import androidx.media3.exoplayer.Renderer;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.Test;

import java.io.File;
import java.io.FileOutputStream;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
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
        boolean lateQueue = Boolean.parseBoolean(arguments.getString("replay_late_queue", "false"));
        boolean completedTransition = Boolean.parseBoolean(arguments.getString("replay_callback_completed_transition", "false"));
        var forceEndedVideo = new AtomicBoolean();
        long tailMs = lateQueue ? 80_000 : 25_000;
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
        var queuedSuccessorBufferMs = new AtomicLong();
        var lastProbeMs = new AtomicLong();
        var successorItem = ExoUtil.getMediaItem(next, 0).buildUpon().setMediaId("clock-next").build();
        var surface = androidx.media3.exoplayer.video.PlaceholderSurface.newInstance(
                InstrumentationRegistry.getInstrumentation().getTargetContext(), false);
        try {
            main(() -> {
                var exo = new ExoPlayer.Builder(InstrumentationRegistry.getInstrumentation().getTargetContext())
                        .setRenderersFactory((handler, video, audio, text, metadata) -> {
                            Renderer[] renderers = ExoUtil.buildRenderersFactory().createRenderers(handler, video, audio, text, metadata);
                            if (completedTransition) {
                                for (int i = 0; i < renderers.length; i++) {
                                    if (renderers[i].getTrackType() != C.TRACK_TYPE_VIDEO) continue;
                                    renderers[i] = new ForwardingRenderer(renderers[i]) {
                                        @Override public boolean isEnded() { return forceEndedVideo.get() || super.isEnded(); }
                                        @Override public boolean isCurrentStreamFinal() { return forceEndedVideo.get() || super.isCurrentStreamFinal(); }
                                    };
                                }
                            }
                            return renderers;
                        })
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
                var predecessorItem = ExoUtil.getMediaItem(current, 0).buildUpon().setMediaId("clock-current").build();
                exo.setMediaItems(lateQueue ? java.util.List.of(predecessorItem) : java.util.List.of(predecessorItem, successorItem));
                exo.prepare();
                exo.play();
            });
            await(() -> error.get() != null || player.get().getPlaybackState() == Player.STATE_READY, 35_000, "real source ready");
            assertNull(error.get());
            main(() -> {
                System.out.println("ESP8_REAL_CLOCK ready duration=" + player.get().getDuration() + " perStream=" + perStream);
                player.get().seekTo(Math.max(0, player.get().getDuration() - tailMs));
            });
            await(() -> error.get() != null || player.get().getPlaybackState() == Player.STATE_READY && player.get().getCurrentPosition() > 1_000,
                    20_000, "real source tail seek ready");
            if (lateQueue) {
                await(() -> error.get() != null || player.get().getCurrentPosition() >= player.get().getDuration() - 22_500,
                        150_000, "real source late queue window");
                assertNull(error.get());
                main(() -> {
                    var exo = player.get();
                    exo.setPreloadConfiguration(new ExoPlayer.PreloadConfiguration(5_000_000L));
                    exo.addMediaItem(successorItem);
                    System.out.println("ESP8_EOS add at=" + exo.getCurrentPosition() + " duration=" + exo.getDuration());
                });
                for (long remaining : new long[]{17_500, 12_000}) {
                    await(() -> error.get() != null || player.get().getCurrentPosition() >= player.get().getDuration() - remaining,
                            25_000, "foreground buffer yield near tail");
                    assertNull(error.get());
                    main(() -> player.get().removeMediaItem(1));
                    Thread.sleep(1_000);
                    main(() -> player.get().addMediaItem(successorItem));
                }
            }
            if (Boolean.parseBoolean(arguments.getString("replay_callback_invalidation", "false"))) {
                assertRealVideoDisableRevokesTailProgress(player.get(), completedTransition, forceEndedVideo);
                return;
            }
            await(() -> {
                var exo = player.get();
                if (error.get() != null || transitioned.get()) return true;
                long position = exo.getCurrentPosition();
                long remainingMs = exo.getDuration() - position;
                if (exo.getMediaItemCount() == 2 && remainingMs > 0) {
                    queuedSuccessorBufferMs.accumulateAndGet(exo.getTotalBufferedDuration() - remainingMs, Math::max);
                }
                long now = android.os.SystemClock.elapsedRealtime();
                if (remainingMs < 15_000 && now - lastProbeMs.get() > 4_000) {
                    lastProbeMs.set(now);
                    new android.os.Handler(exo.getPlaybackLooper()).post(() -> logEosState(exo, position, remainingMs));
                }
                return false;
            }, 120_000, "real source AUTO handoff");
            System.out.println("ESP8_EOS successorBufferedBeforeAutoMs=" + queuedSuccessorBufferMs.get());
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

    private static void logEosState(ExoPlayer exo, long position, long remaining) {
        try {
            Object internal = field(exo, "internalPlayer");
            Object queue = field(internal, "queue");
            Object playing = call(queue, "getPlayingPeriod");
            Object reading = call(queue, "getEarliestReadingPeriod");
            Object next = playing == null ? null : call(playing, "getNext");
            Object[] currentStreams = playing == null ? null : (Object[]) field(playing, "sampleStreams");
            Object[] nextStreams = next == null ? null : (Object[]) field(next, "sampleStreams");
            var row = new StringBuilder("ESP8_EOS pos=").append(position).append(" rem=").append(remaining)
                    .append(" rendererUs=").append(field(internal, "rendererPositionUs"))
                    .append(" reading=").append(reading == playing ? "current" : reading == next ? "next" : "other")
                    .append(" nextPrepared=").append(next == null ? "none" : field(next, "prepared"));
            if (next != null) row.append(" nextRendererUs=").append(call(next, "getStartPositionRendererTime"));
            Object[] holders = (Object[]) field(internal, "renderers");
            for (int i = 0; i < holders.length; i++) {
                for (String name : new String[]{"primaryRenderer", "secondaryRenderer"}) {
                    Renderer renderer = (Renderer) field(holders[i], name);
                    if (renderer == null || renderer.getState() == Renderer.STATE_DISABLED) continue;
                    var stream = renderer.getStream();
                    row.append(" | ").append(renderer.getName()).append('/').append(renderer.getTrackType())
                            .append(":stream=").append(currentStreams != null && stream == currentStreams[i] ? "current"
                                    : nextStreams != null && stream == nextStreams[i] ? "next" : "other")
                            .append(",readEnd=").append(renderer.hasReadStreamToEnd()).append(",ended=").append(renderer.isEnded())
                            .append(",final=").append(renderer.isCurrentStreamFinal()).append(",posUs=").append(renderer.getReadingPositionUs());
                }
            }
            System.out.println(row);
        } catch (ReflectiveOperationException unavailable) {
            throw new AssertionError("locked Exo EOS probe unavailable", unavailable);
        }
    }

    private static void assertRealVideoDisableRevokesTailProgress(
            ExoPlayer exo, boolean completedTransition, AtomicBoolean forceEndedVideo) throws Exception {
        Object internal = field(exo, "internalPlayer");
        await(() -> {
            try {
                Object progress = field(internal, "videoTailProgress");
                return progress != null && (Long) field(progress, "advanceMs") != C.TIME_UNSET;
            } catch (ReflectiveOperationException failure) {
                throw new AssertionError(failure);
            } catch (Throwable unavailableOnPlaybackThread) {
                System.err.println("ESP8_CALLBACK_DISABLE_ERROR=" + unavailableOnPlaybackThread);
                return false;
            }
        }, 120_000, "actual predecessor video sample progress before callback invalidation");
        Object callback = field(field(exo, "stuckPlayerDetector"), "callback");
        var callbackMethod = callback.getClass().getDeclaredMethod("getLastVideoTailAdvanceMs", Object.class);
        callbackMethod.setAccessible(true);
        Object legacyLock;
        try { legacyLock = field(internal, "videoTailProgressLock"); }
        catch (NoSuchFieldException lockFree) { legacyLock = null; }
        final Object lock = legacyLock;
        Object evidenceUid = field(field(internal, "videoTailProgress"), "periodUid");
        final boolean expectLockFree = lock == null;
        var pausedAdvanceMs = new AtomicLong(C.TIME_UNSET);
        var locked = new java.util.concurrent.CountDownLatch(1);
        var releaseLock = new java.util.concurrent.CountDownLatch(1);
        var queriedCallback = new java.util.concurrent.CountDownLatch(1);
        Runnable holdLock = () -> {
            try { pausedAdvanceMs.set((Long) field(field(internal, "videoTailProgress"), "advanceMs")); }
            catch (ReflectiveOperationException failure) { throw new AssertionError(failure); }
            locked.countDown();
            try { releaseLock.await(2, java.util.concurrent.TimeUnit.SECONDS); }
            catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
        };
        new android.os.Handler(exo.getPlaybackLooper()).post(() -> {
            if (lock instanceof java.util.concurrent.locks.ReentrantLock reentrant) {
                reentrant.lock();
                try { holdLock.run(); } finally { reentrant.unlock(); }
            } else if (lock != null) {
                synchronized (lock) { holdLock.run(); }
            } else {
                holdLock.run();
            }
        });
        try {
            assertTrue(locked.await(5, java.util.concurrent.TimeUnit.SECONDS));
            main(() -> {
                try {
                    long start = android.os.SystemClock.elapsedRealtime();
                    long evidence = (Long) callbackMethod.invoke(callback, evidenceUid);
                    long elapsed = android.os.SystemClock.elapsedRealtime() - start;
                    System.out.println("ESP8_CALLBACK_CONTENTION elapsedMs=" + elapsed + " evidence=" + evidence);
                    assertEquals("a busy but unchanged playback renderer must retain its valid progress", pausedAdvanceMs.get(), evidence);
                    if (lock != null && !completedTransition) {
                        assertTrue("application callback blocks on renderer monitor in legacy build", elapsed >= 1_000);
                    } else if (expectLockFree) {
                        assertTrue("application callback must not wait for renderer operations: " + elapsed, elapsed < 250);
                    }
                } catch (ReflectiveOperationException unavailable) {
                    throw new AssertionError(unavailable);
                } finally {
                    queriedCallback.countDown();
                }
            });
            assertTrue("application callback completed", queriedCallback.await(5, java.util.concurrent.TimeUnit.SECONDS));
        } finally {
            releaseLock.countDown();
        }
        var disabled = new java.util.concurrent.CountDownLatch(1);
        var queried = new java.util.concurrent.CountDownLatch(1);
        var periodUid = new AtomicReference<Object>();
        var failure = new AtomicReference<Throwable>();
        new android.os.Handler(exo.getPlaybackLooper()).post(() -> {
            try {
                Object playing = call(field(internal, "queue"), "getPlayingPeriod");
                Object progress = field(internal, "videoTailProgress");
                assertNotNull("real tail evidence remains active", progress);
                assertTrue((Long) field(progress, "advanceMs") != C.TIME_UNSET);
                periodUid.set(field(playing, "uid"));
                Object[] renderers = (Object[]) field(internal, "renderers");
                for (int i = 0; i < renderers.length; i++) {
                    if ((Integer) call(renderers[i], "getTrackType") != C.TRACK_TYPE_VIDEO) continue;
                    if (completedTransition) {
                        forceEndedVideo.set(true);
                        Object queue = field(internal, "queue");
                        call(queue, "advanceReadingPeriod");
                        var update = internal.getClass().getDeclaredMethod("updateRenderersForTransition");
                        update.setAccessible(true);
                        update.invoke(internal);
                        var reading = renderers[i].getClass().getDeclaredMethod("isReadingFromPeriod", playing.getClass());
                        reading.setAccessible(true);
                        assertFalse("completed ended-renderer transition must leave predecessor stream", (Boolean) reading.invoke(renderers[i], playing));
                    } else {
                        var disable = internal.getClass().getDeclaredMethod("disableRenderer", int.class);
                        disable.setAccessible(true);
                        disable.invoke(internal, i);
                    }
                    break;
                }
            } catch (Throwable unavailable) {
                failure.set(unavailable);
            } finally {
                disabled.countDown();
                try { queried.await(5, java.util.concurrent.TimeUnit.SECONDS); }
                catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
            }
        });
        try {
            assertTrue("playback-thread video disable completed", disabled.await(5, java.util.concurrent.TimeUnit.SECONDS));
            if (failure.get() != null) throw new AssertionError(failure.get());
            main(() -> {
                try {
                    long evidence = (Long) callbackMethod.invoke(callback, periodUid.get());
                    System.out.println("ESP8_CALLBACK_INVALIDATION afterVideoDisable=" + evidence);
                    assertEquals("application callback must reject progress after the real video renderer is disabled",
                            C.TIME_UNSET, evidence);
                } catch (ReflectiveOperationException unavailable) {
                    throw new AssertionError(unavailable);
                }
            });
        } finally {
            queried.countDown();
        }
    }

    private static Object field(Object object, String name) throws ReflectiveOperationException {
        var field = object.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.get(object);
    }

    private static Object call(Object object, String name) throws ReflectiveOperationException {
        var method = object.getClass().getDeclaredMethod(name);
        method.setAccessible(true);
        return method.invoke(object);
    }

    @Test public void progressingPreparedVideoTailDefersOnlyTheNotEndingWatchdog() throws Exception {
        var nowMs = new AtomicLong();
        var lastAdvanceMs = new AtomicLong(C.TIME_UNSET);
        var errorCount = new AtomicInteger();
        var detector = createStuckDetector(nowMs, lastAdvanceMs, errorCount);
        try {
            updateNotEndingDetector(detector);
            nowMs.set(59_000);
            lastAdvanceMs.set(59_000);
            updateNotEndingDetector(detector);
            assertEquals(0, errorCount.get());
            nowMs.set(118_999);
            updateNotEndingDetector(detector);
            assertEquals("real video tail progress must restart the same 60-second deadline", 0, errorCount.get());
            nowMs.set(119_000);
            updateNotEndingDetector(detector);
            assertEquals("stopping the current video stream must still trigger the watchdog", 1, errorCount.get());
        } finally {
            ((StuckPlayerDetector) detector).release();
        }
    }

    @Test public void absentVideoTailEvidenceDoesNotDelayTheNotEndingWatchdog() throws Exception {
        var nowMs = new AtomicLong();
        var lastAdvanceMs = new AtomicLong(C.TIME_UNSET);
        var errorCount = new AtomicInteger();
        var detector = createStuckDetector(nowMs, lastAdvanceMs, errorCount);
        try {
            updateNotEndingDetector(detector);
            nowMs.set(59_999);
            updateNotEndingDetector(detector);
            assertEquals(0, errorCount.get());
            nowMs.incrementAndGet();
            updateNotEndingDetector(detector);
            assertEquals("buffering/renderer wedged without video progress retains its original deadline", 1, errorCount.get());
        } finally {
            ((StuckPlayerDetector) detector).release();
        }
    }

    @Test public void cancelledSuccessorProgressCannotExtendTheActiveNotEndingWatchdog() throws Exception {
        var nowMs = new AtomicLong();
        var lastAdvanceMs = new AtomicLong(C.TIME_UNSET);
        var errorCount = new AtomicInteger();
        var detector = createStuckDetector(nowMs, lastAdvanceMs, errorCount);
        try {
            updateNotEndingDetector(detector);
            nowMs.set(59_000);
            lastAdvanceMs.set(59_000);
            updateNotEndingDetector(detector);
            nowMs.set(59_500);
            lastAdvanceMs.set(C.TIME_UNSET);
            updateNotEndingDetector(detector);
            nowMs.set(60_000);
            updateNotEndingDetector(detector);
            assertEquals("canceling the prepared successor removes its tail evidence immediately", 1, errorCount.get());
        } finally {
            detector.release();
        }
    }

    private static StuckPlayerDetector createStuckDetector(
            AtomicLong nowMs, AtomicLong lastAdvanceMs, AtomicInteger errorCount) throws Exception {
        var timeline = new SinglePeriodTimeline();
        var player = (Player) java.lang.reflect.Proxy.newProxyInstance(
                Player.class.getClassLoader(), new Class<?>[]{Player.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "addListener", "removeListener" -> null;
                    case "getApplicationLooper" -> android.os.Looper.getMainLooper();
                    case "getCurrentTimeline" -> timeline;
                    case "getCurrentPeriodIndex" -> 0;
                    case "getCurrentAdGroupIndex", "getCurrentAdIndexInAdGroup" -> C.INDEX_UNSET;
                    case "getCurrentPosition" -> 1_001L;
                    case "isPlaying" -> true;
                    case "getPlaybackParameters" -> androidx.media3.common.PlaybackParameters.DEFAULT;
                    default -> method.getReturnType() == boolean.class ? false
                            : method.getReturnType() == long.class ? 0L
                            : method.getReturnType() == int.class ? 0 : null;
                });
        var handlerSlot = new AtomicReference<HandlerWrapper>();
        var handler = new HandlerWrapper() {
            @Override public android.os.Looper getLooper() { return android.os.Looper.getMainLooper(); }
            @Override public boolean hasMessages(int what) { return false; }
            @Override public HandlerWrapper.Message obtainMessage(int what) { return message(); }
            @Override public HandlerWrapper.Message obtainMessage(int what, Object object) { return message(); }
            @Override public HandlerWrapper.Message obtainMessage(int what, int first, int second) { return message(); }
            @Override public HandlerWrapper.Message obtainMessage(int what, int first, int second, Object object) { return message(); }
            @Override public boolean sendMessageAtFrontOfQueue(HandlerWrapper.Message message) { return true; }
            @Override public boolean sendEmptyMessage(int what) { return true; }
            @Override public boolean sendEmptyMessageAtTime(int what, long uptimeMs) { return true; }
            @Override public boolean sendEmptyMessageDelayed(int what, int delayMs) { return true; }
            @Override public void removeMessages(int what) {}
            @Override public void removeCallbacks(Runnable action) {}
            @Override public void removeCallbacksAndMessages(Object token) {}
            @Override public boolean post(Runnable action) { return true; }
            @Override public boolean postDelayed(Runnable action, long delayMs) { return true; }
            @Override public boolean postAtFrontOfQueue(Runnable action) { return true; }
            private HandlerWrapper.Message message() {
                return new HandlerWrapper.Message() {
                    @Override public void sendToTarget() {}
                    @Override public HandlerWrapper getTarget() { return handlerSlot.get(); }
                };
            }
        };
        handlerSlot.set(handler);
        var clock = (Clock) java.lang.reflect.Proxy.newProxyInstance(
                Clock.class.getClassLoader(), new Class<?>[]{Clock.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "elapsedRealtime" -> nowMs.get();
                    case "uptimeMillis", "currentTimeMillis" -> nowMs.get();
                    case "createHandler" -> handler;
                    default -> method.getReturnType() == boolean.class ? false
                            : method.getReturnType() == long.class ? 0L
                            : method.getReturnType() == int.class ? 0 : null;
                });
        var callback = java.lang.reflect.Proxy.newProxyInstance(
                StuckPlayerDetector.Callback.class.getClassLoader(),
                new Class<?>[]{StuckPlayerDetector.Callback.class}, (proxy, method, args) -> {
                    if (method.getName().equals("onStuckPlayerDetected")) {
                        errorCount.incrementAndGet();
                        return null;
                    }
                    if (method.getName().equals("getLastVideoTailAdvanceMs")) return lastAdvanceMs.get();
                    return method.getReturnType() == boolean.class ? false
                            : method.getReturnType() == long.class ? C.TIME_UNSET
                            : method.getReturnType() == int.class ? 0 : null;
                });
        var detector = new StuckPlayerDetector(player, (StuckPlayerDetector.Callback) callback,
                clock, 60_000, 60_000, 60_000, 60_000);
        return detector;
    }

    private static void updateNotEndingDetector(StuckPlayerDetector detector) throws Exception {
        var field = StuckPlayerDetector.class.getDeclaredField("stuckPlayingNotEndingDetector");
        field.setAccessible(true);
        Object inner = field.get(detector);
        var update = inner.getClass().getDeclaredMethod("update");
        update.setAccessible(true);
        update.invoke(inner);
    }

    private static final class SinglePeriodTimeline extends Timeline {
        private static final Object UID = new Object();

        @Override public int getWindowCount() { return 1; }
        @Override public Window getWindow(int index, Window window, long projectionUs) { return window; }
        @Override public int getPeriodCount() { return 1; }
        @Override public Period getPeriod(int index, Period period, boolean setIds) {
            return period.set(UID, UID, 0, 1_000_000L, 0);
        }
        @Override public int getIndexOfPeriod(Object uid) { return UID.equals(uid) ? 0 : C.INDEX_UNSET; }
        @Override public Object getUidOfPeriod(int index) { return UID; }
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
