package com.fongmi.android.tv.player;

import static org.junit.Assert.*;

import android.os.Looper;
import androidx.media3.common.AdPlaybackState;
import androidx.media3.common.C;
import androidx.media3.common.ForwardingPlayer;
import androidx.media3.common.MediaItem;
import androidx.media3.common.Player;
import androidx.media3.common.SimpleBasePlayer;
import androidx.media3.common.Timeline;
import androidx.media3.session.MediaController;
import androidx.media3.session.MediaSession;
import com.fongmi.android.tv.App;
import com.fongmi.android.tv.bean.Result;
import com.fongmi.android.tv.player.engine.PlaySpec;
import com.github.catvod.Init;
import com.google.common.util.concurrent.ListenableFuture;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowLooper;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = TimeshiftPlayerTest.TestApp.class)
public class TimeshiftPlayerTest {

    public static class TestApp extends App {
        @Override public void onCreate() { Init.set(this); }
    }

    @Test
    public void activeTimeshiftPublishesMatchingWindowAndRoutesControllerSeek() throws Exception {
        AtomicLong now = new AtomicLong(100_000);
        TimeshiftPlaybackTest.TestPlayer raw = new TimeshiftPlaybackTest.TestPlayer();
        raw.position = 1_000;
        raw.buffered = 4_000;
        raw.refresh();
        AtomicReference<Result> applied = new AtomicReference<>();
        PlaySpec spec = TimeshiftPlaybackTest.spec("https://provider.test/resolve?time={time}");
        AtomicReference<Object> owner = new AtomicReference<>(spec);
        AtomicReference<TimeshiftPlayer> wrapperRef = new AtomicReference<>();
        try (TimeshiftPlaybackTest.ControlledCalls calls = new TimeshiftPlaybackTest.ControlledCalls()) {
            TimeshiftPlayback playback = new TimeshiftPlayback(new TimeshiftPlayback.Host() {
                @Override public Player getPlayer() { return raw; }
                @Override public Object getPlaybackOwner() { return owner.get(); }
                @Override public void applyTimeshift(Result result) {
                    applied.set(result);
                    raw.position = 0;
                    raw.windowStart = C.TIME_UNSET;
                    raw.item = MediaItem.fromUri(result.getRealUrl());
                    raw.refresh();
                }
                @Override public void onTimeshiftChanged() {
                    TimeshiftPlayer tp = wrapperRef.get();
                    if (tp != null) tp.refresh();
                }
            }, calls, now::get, r -> App.post(r));

            AtomicInteger prevCount = new AtomicInteger();
            AtomicInteger nextCount = new AtomicInteger();
            AtomicInteger stopCount = new AtomicInteger();
            ForwardingPlayer serviceNav = new ForwardingPlayer(raw) {
                @Override public void seekToPrevious() { prevCount.incrementAndGet(); }
                @Override public void seekToPreviousMediaItem() { prevCount.incrementAndGet(); }
                @Override public void seekToNext() { nextCount.incrementAndGet(); }
                @Override public void seekToNextMediaItem() { nextCount.incrementAndGet(); }
                @Override public void stop() { stopCount.incrementAndGet(); }
                @Override public Commands getAvailableCommands() {
                    return super.getAvailableCommands().buildUpon()
                            .add(COMMAND_SEEK_TO_PREVIOUS)
                            .add(COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
                            .add(COMMAND_SEEK_TO_NEXT)
                            .add(COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
                            .add(COMMAND_STOP)
                            .add(COMMAND_SET_REPEAT_MODE)
                            .build();
                }
            };

            TimeshiftPlayer sessionPlayer = new TimeshiftPlayer(serviceNav, playback);
            wrapperRef.set(sessionPlayer);
            playback.start(spec);
            ShadowLooper.shadowMainLooper().idle();

            MediaSession session = new MediaSession.Builder(RuntimeEnvironment.getApplication(), sessionPlayer)
                    .setId("timeshift-test-session-" + System.nanoTime())
                    .build();
            MediaController controller = null;
            try {
                ListenableFuture<MediaController> future = new MediaController.Builder(
                        RuntimeEnvironment.getApplication(), session.getToken()).buildAsync();
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
                while (!future.isDone() && System.nanoTime() < deadline) {
                    ShadowLooper.shadowMainLooper().idle();
                    Thread.yield();
                }
                controller = future.get(2, TimeUnit.SECONDS);
                ShadowLooper.shadowMainLooper().idle();

                // Controller timeline/position/duration/commands match TimeshiftPlayback sliding window
                assertEquals(60_000L, sessionPlayer.getDuration());
                assertEquals(60_000L, controller.getDuration());
                assertEquals(60_000L, controller.getCurrentPosition());
                assertTrue(controller.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM));
                assertTrue(controller.isCommandAvailable(Player.COMMAND_SEEK_TO_DEFAULT_POSITION));
                assertTrue(controller.isCommandAvailable(Player.COMMAND_SEEK_TO_MEDIA_ITEM));
                assertTrue(controller.isCommandAvailable(Player.COMMAND_STOP));
                assertTrue(controller.isCommandAvailable(Player.COMMAND_SET_REPEAT_MODE));
                Timeline.Window w = controller.getCurrentTimeline().getWindow(0, new Timeline.Window());
                assertEquals(40_000L, w.windowStartTimeMs);
                assertEquals(60_000L, w.getDurationMs());
                assertTrue(w.isSeekable);
                assertTrue(w.isDynamic);

                // Controller seekTo routes through TimeshiftPlayback resolver rather than raw engine seek
                controller.seekTo(20_000L);
                ShadowLooper.shadowMainLooper().idle();
                TimeshiftPlaybackTest.PendingRequest req = calls.awaitRequest(0);
                assertEquals("60000", req.originalRequest.url().queryParameter("time"));
                assertEquals(C.TIME_UNSET, raw.seeked);
                req.respond(200, TimeshiftPlaybackTest.direct("replay-ctrl"));
                long applyDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
                while (applied.get() == null && System.nanoTime() < applyDeadline) {
                    ShadowLooper.shadowMainLooper().idle();
                    Thread.yield();
                }
                ShadowLooper.shadowMainLooper().idle();
                assertNotNull(applied.get());
                assertEquals("https://media.test/replay-ctrl.m3u8", applied.get().getRealUrl());
                assertTrue(playback.isReplaying());
                assertEquals(20_000L, controller.getCurrentPosition());

                // Moving clock updates controller windowStartTimeMs and replay position consistently
                now.addAndGet(5_000L);
                sessionPlayer.refresh();
                ShadowLooper.shadowMainLooper().idle();
                assertEquals(15_000L, playback.getPosition());
                assertEquals(15_000L, controller.getCurrentPosition());
                Timeline.Window moved = controller.getCurrentTimeline().getWindow(0, new Timeline.Window());
                assertEquals(45_000L, moved.windowStartTimeMs);

                // Controller seekToDefaultPosition resolves time=0 to return to live
                applied.set(null);
                controller.seekToDefaultPosition();
                ShadowLooper.shadowMainLooper().idle();
                TimeshiftPlaybackTest.PendingRequest liveReq = calls.awaitRequest(1);
                assertEquals("0", liveReq.originalRequest.url().queryParameter("time"));
                liveReq.respond(200, TimeshiftPlaybackTest.direct("live-back"));
                long liveDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
                while (applied.get() == null && System.nanoTime() < liveDeadline) {
                    ShadowLooper.shadowMainLooper().idle();
                    Thread.yield();
                }
                ShadowLooper.shadowMainLooper().idle();
                assertFalse(playback.isReplaying());
                assertEquals(60_000L, controller.getCurrentPosition());

                // Controller seekTo(0, pos) via COMMAND_SEEK_TO_MEDIA_ITEM routes through TimeshiftPlayback
                applied.set(null);
                controller.seekTo(0, 35_000L);
                ShadowLooper.shadowMainLooper().idle();
                TimeshiftPlaybackTest.PendingRequest idxReq = calls.awaitRequest(2);
                assertEquals("80000", idxReq.originalRequest.url().queryParameter("time"));
                assertEquals(C.TIME_UNSET, raw.seeked);
                idxReq.respond(200, TimeshiftPlaybackTest.direct("replay-idx0"));
                long idxDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
                while (applied.get() == null && System.nanoTime() < idxDeadline) {
                    ShadowLooper.shadowMainLooper().idle();
                    Thread.yield();
                }
                ShadowLooper.shadowMainLooper().idle();
                assertNotNull(applied.get());
                assertEquals("https://media.test/replay-idx0.m3u8", applied.get().getRealUrl());
                assertTrue(playback.isReplaying());

                // Navigation and stop paths remain intact on session controller
                controller.seekToNext();
                controller.seekToPrevious();
                controller.stop();
                ShadowLooper.shadowMainLooper().idle();
                assertEquals(1, nextCount.get());
                assertEquals(1, prevCount.get());
                assertEquals(1, stopCount.get());

                // Clearing timeshift restores raw player state transparently
                playback.clear();
                ShadowLooper.shadowMainLooper().idle();
                assertEquals(30_000L, controller.getDuration());
                controller.seekTo(12_000L);
                ShadowLooper.shadowMainLooper().idle();
                assertEquals(12_000L, raw.seeked);
            } finally {
                if (controller != null) controller.release();
                session.release();
                playback.clear();
            }
        }
    }

    @Test
    public void activeTimeshiftClearsUnderlyingAdGroupWithoutCrashingAndForwardsServiceCallback() throws Exception {
        AtomicLong now = new AtomicLong(100_000);
        SimpleBasePlayer adPlayer = new SimpleBasePlayer(Looper.getMainLooper()) {
            @Override
            protected State getState() {
                MediaItem item = MediaItem.fromUri("https://media.test/ad-live.m3u8");
                AdPlaybackState adState = new AdPlaybackState("ad-1", 0L).withAdCount(0, 1);
                PeriodData period = new PeriodData.Builder("p0")
                        .setDurationUs(30_000_000L)
                        .setAdPlaybackState(adState)
                        .build();
                MediaItemData data = new MediaItemData.Builder("uid-ad")
                        .setMediaItem(item)
                        .setPeriods(List.of(period))
                        .setIsSeekable(true)
                        .setIsDynamic(true)
                        .setLiveConfiguration(MediaItem.LiveConfiguration.UNSET)
                        .build();
                return new State.Builder()
                        .setAvailableCommands(new Player.Commands.Builder().addAllCommands().build())
                        .setPlaylist(List.of(data))
                        .setCurrentMediaItemIndex(0)
                        .setCurrentAd(0, 0)
                        .setPlaybackState(Player.STATE_READY)
                        .setPlayWhenReady(true, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
                        .setContentPositionMs(PositionSupplier.getConstant(5_000L))
                        .setAdPositionMs(PositionSupplier.getConstant(1_000L))
                        .build();
            }
        };
        PlaySpec spec = TimeshiftPlaybackTest.spec("https://provider.test/resolve?time={time}");
        try (TimeshiftPlaybackTest.ControlledCalls calls = new TimeshiftPlaybackTest.ControlledCalls()) {
            TimeshiftPlayback playback = new TimeshiftPlayback(new TimeshiftPlayback.Host() {
                @Override public Player getPlayer() { return adPlayer; }
                @Override public Object getPlaybackOwner() { return spec; }
                @Override public void applyTimeshift(Result result) { }
            }, calls, now::get, App::post);
            TimeshiftPlayer wrapper = new TimeshiftPlayer(adPlayer, playback);
            assertTrue(adPlayer.isPlayingAd());
            playback.start(spec);
            wrapper.refresh();
            ShadowLooper.shadowMainLooper().idle();
            assertFalse(wrapper.isPlayingAd());
            assertEquals(C.INDEX_UNSET, wrapper.getCurrentAdGroupIndex());
            assertEquals(60_000L, wrapper.getDuration());
            assertEquals(60_000L, wrapper.getCurrentPosition());

            // PlaybackService.PlayerCallback.onTimeshiftChanged forwarding
            com.fongmi.android.tv.service.PlaybackService service = new com.fongmi.android.tv.service.PlaybackService();
            AtomicInteger callbackHits = new AtomicInteger();
            com.fongmi.android.tv.service.PlaybackService.PlayerCallback listener =
                    new com.fongmi.android.tv.service.PlaybackService.PlayerCallback() {
                        @Override public void onTimeshiftChanged() { callbackHits.incrementAndGet(); }
                    };
            org.robolectric.util.ReflectionHelpers.<List<com.fongmi.android.tv.service.PlaybackService.PlayerCallback>>getField(service, "playerCallbacks").add(listener);
            org.robolectric.util.ReflectionHelpers.setField(service, "timeshiftPlayer", wrapper);
            service.onTimeshiftChanged();
            assertEquals(1, callbackHits.get());
            playback.clear();
        }
    }

    @Test
    public void finishedReplayWithProgramDateTimeTimelineDoesNotCrashGetState() throws Exception {
        AtomicLong now = new AtomicLong(100_000L);
        MediaItem replayItem = MediaItem.fromUri("https://media.test/replay.m3u8");
        // Mirrors ExoPlayer HlsMediaSource for a VOD replay playlist containing both
        // #EXT-X-PROGRAM-DATE-TIME (windowStartTimeMs != TIME_UNSET) and #EXT-X-ENDLIST (liveConfiguration == null).
        Timeline vodWithPdtTimeline = new androidx.media3.exoplayer.source.SinglePeriodTimeline(
                /* presentationStartTimeMs= */ 50_000L,
                /* windowStartTimeMs= */ 50_000L,
                /* elapsedRealtimeEpochOffsetMs= */ C.TIME_UNSET,
                /* periodDurationUs= */ 6_000_000L,
                /* windowDurationUs= */ 6_000_000L,
                /* windowPositionInPeriodUs= */ 0L,
                /* windowDefaultStartPositionUs= */ 0L,
                /* isSeekable= */ true,
                /* isDynamic= */ false,
                /* suppressPositionProjection= */ false,
                /* manifest= */ null,
                /* mediaItem= */ replayItem,
                /* liveConfiguration= */ null);
        TimeshiftPlaybackTest.TestPlayer raw = new TimeshiftPlaybackTest.TestPlayer();
        raw.position = 2_000L;
        raw.buffered = 4_000L;
        raw.item = replayItem;
        raw.refresh();
        Player pdtPlayer = new ForwardingPlayer(raw) {
            @Override public Timeline getCurrentTimeline() { return vodWithPdtTimeline; }
            @Override public MediaItem getCurrentMediaItem() { return replayItem; }
        };
        PlaySpec spec = TimeshiftPlaybackTest.spec("https://provider.test/resolve?time={time}");
        try (TimeshiftPlaybackTest.ControlledCalls calls = new TimeshiftPlaybackTest.ControlledCalls()) {
            TimeshiftPlayback playback = new TimeshiftPlayback(new TimeshiftPlayback.Host() {
                @Override public Player getPlayer() { return pdtPlayer; }
                @Override public Object getPlaybackOwner() { return spec; }
                @Override public void applyTimeshift(Result result) { }
            }, calls, now::get, App::post);
            TimeshiftPlayer wrapper = new TimeshiftPlayer(pdtPlayer, playback);
            playback.start(spec);
            wrapper.refresh();
            ShadowLooper.shadowMainLooper().idle();
            assertEquals(60_000L, wrapper.getDuration());
            assertEquals(12_000L, wrapper.getCurrentPosition());
            assertEquals(replayItem, wrapper.getCurrentMediaItem());
            playback.clear();
        }
    }
}
