package com.fongmi.android.tv.player;

import static org.junit.Assert.*;

import android.os.Looper;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.Player;
import androidx.media3.common.SimpleBasePlayer;
import com.fongmi.android.tv.App;
import com.fongmi.android.tv.bean.Result;
import com.fongmi.android.tv.player.engine.PlaySpec;
import com.github.catvod.Init;
import com.github.catvod.net.OkHttp;
import com.github.catvod.utils.Auth;
import com.google.common.util.concurrent.Futures;
import com.google.common.util.concurrent.ListenableFuture;
import java.io.Closeable;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import okhttp3.Call;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.mockwebserver.Dispatcher;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import okhttp3.mockwebserver.SocketPolicy;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = TimeshiftPlaybackTest.TestApp.class)
public class TimeshiftPlaybackTest {

    public static class TestApp extends App {
        @Override public void onCreate() { Init.set(this); }
    }

    @Test
    public void newestRequestWinsAndCancellationAlsoCancelsTheCall() throws Exception {
        try (Fixture f = new Fixture()) {
            ListenableFuture<?> old = f.seek(10_000);
            PendingRequest first = f.calls.awaitRequest(0);
            ListenableFuture<?> latest = f.seek(20_000);
            PendingRequest second = f.calls.awaitRequest(1);
            assertTrue(old.isCancelled());
            assertTrue(first.isCancelled());
            first.respond(200, direct("old"));
            f.flush();
            assertEquals(0, f.applied.size());
            second.respond(200, direct("new"));
            assertTrue(f.awaitDone(latest));
            assertTrue(latest.isDone());
            assertFalse(latest.isCancelled());
            assertEquals(1, f.applied.size());
            assertEquals("https://media.test/new.m3u8", f.applied.get(0).getRealUrl());
            assertTrue(f.replaying());
            assertEquals(20_000, f.position());
        }
    }

    @Test
    public void cancellingTheReturnedFutureCannotReplaceCurrentMedia() throws Exception {
        try (Fixture f = new Fixture()) {
            ListenableFuture<?> pending = f.seek(10_000);
            PendingRequest first = f.calls.awaitRequest(0);
            pending.cancel(false);
            assertTrue(first.isCancelled());
            first.respond(200, direct("cancelled"));
            f.flush();
            assertTrue(f.applied.isEmpty());
            assertFalse(f.replaying());
        }
    }

    @Test
    public void changedOwnerOrPlayerRejectsLateResponse() throws Exception {
        for (boolean changePlayer : new boolean[]{false, true}) {
            try (Fixture f = new Fixture()) {
                ListenableFuture<?> pending = f.seek(10_000);
                PendingRequest first = f.calls.awaitRequest(0);
                if (changePlayer) f.player = new TestPlayer();
                else f.owner = new Object();
                first.respond(200, direct("stale"));
                assertTrue(f.awaitDone(pending));
                assertTrue(f.applied.isEmpty());
                assertTrue(pending.isCancelled());
                assertFalse(f.replaying());
            }
        }
    }

    @Test
    public void clearAndNewSourceRetireEveryPendingIdentity() throws Exception {
        try (Fixture f = new Fixture()) {
            ListenableFuture<?> pending = f.seek(10_000);
            PendingRequest first = f.calls.awaitRequest(0);
            f.playback.clear();
            assertTrue(pending.isCancelled());
            assertTrue(first.isCancelled());
            first.respond(200, direct("late"));
            f.flush();
            assertFalse(f.active());
            assertTrue(f.applied.isEmpty());
            f.spec = spec("https://other.test/resolve?time={time}");
            f.owner = f.spec;
            f.start();
            f.seek(5_000);
            PendingRequest next = f.calls.awaitRequest(1);
            assertEquals("other.test", next.originalRequest.url().host());
        }
    }

    @Test
    public void invalidResponsesAndNetworkErrorsKeepMediaAndReplayState() throws Exception {
        try (Fixture f = new Fixture()) {
            ListenableFuture<?> initial = f.seek(20_000);
            f.calls.awaitRequest(0).respond(200, direct("replay"));
            assertTrue(f.awaitDone(initial));
            assertEquals(1, f.applied.size());
            assertTrue(f.replaying());
            String[] invalid = {
                    "", "not-json", "{}", "null", "[]",
                    "{\"parse\":1,\"url\":\"https://media.test/parse\"}",
                    "{\"jx\":1,\"url\":\"https://media.test/parse\"}",
                    "{\"url\":[\"one\",\"https://media.test/one\",\"two\",\"https://media.test/two\"]}",
                    "{\"msg\":\"denied\",\"url\":\"https://media.test/error\"}"
            };
            int idx = 1;
            for (String body : invalid) {
                ListenableFuture<?> pending = f.seek(C.TIME_UNSET);
                f.calls.awaitRequest(idx++).respond(200, body);
                assertTrue(f.awaitDone(pending));
                assertTrue(pending.isDone());
                assertEquals(1, f.applied.size());
                assertTrue(f.replaying());
            }
            ListenableFuture<?> unauthorized = f.seek(0);
            f.calls.awaitRequest(idx++).respond(401, direct("denied"));
            assertTrue(f.awaitDone(unauthorized));
            ListenableFuture<?> failed = f.seek(0);
            f.calls.awaitRequest(idx++).failNetwork();
            assertTrue(f.awaitDone(failed));
            assertEquals(1, f.applied.size());
            assertTrue(f.replaying());
            assertTrue(f.errors > 0);
        }
    }

    @Test
    public void pausedEpochAndReturnedHlsStartUseTheSameSlidingWindow() throws Exception {
        try (Fixture f = new Fixture()) {
            f.player.play = false;
            f.player.refresh();
            ListenableFuture<?> pausedSeek = f.seek(20_000);
            f.calls.awaitRequest(0).respond(200, direct("paused"));
            assertTrue(f.awaitDone(pausedSeek));
            assertFalse(f.player.play);
            assertEquals(20_000, f.position());
            f.now.addAndGet(5_000);
            assertEquals(15_000, f.position());
            // Verify non-replaying live pause also anchors epochOffset and slides backward as clock moves
            f.player.windowStart = 55_000;
            f.player.position = 7_000;
            f.player.refresh();
            assertEquals(17_000, f.position());
            assertEquals(60_000, f.duration());
            ListenableFuture<?> firstReturn = f.seek(C.TIME_UNSET);
            PendingRequest req1 = f.calls.awaitRequest(1);
            assertEquals("0", req1.originalRequest.url().queryParameter("time"));
            ListenableFuture<?> live = f.seek(f.duration());
            PendingRequest req2 = f.calls.awaitRequest(2);
            assertTrue(firstReturn.isCancelled());
            assertTrue(req1.isCancelled());
            assertFalse(req2.isCancelled());
            assertEquals("0", req2.originalRequest.url().queryParameter("time"));
            req2.respond(200, direct("live"));
            assertTrue(f.awaitDone(live));
            assertTrue(live.isDone());
            assertFalse(f.replaying());
            assertFalse(f.player.play);
            assertEquals(60_000, f.position());
            f.now.addAndGet(4_000);
            assertEquals(56_000, f.position());
        }
    }

    @Test
    public void liveSlidingWindowDoesNotDriftBackwardWhilePlayingAndAnchorsOnlyWhenPaused() throws Exception {
        try (Fixture f = new Fixture()) {
            // Playing live with unknown windowStartTimeMs stays at live edge even past window length
            f.player.play = true;
            f.player.position = 12_000;
            f.player.windowStart = C.TIME_UNSET;
            f.player.refresh();
            assertEquals(60_000, f.position());
            f.now.addAndGet(90_000);
            assertEquals(60_000, f.position());

            // Live stream with known windowStartTimeMs uses it directly even when not replaying
            f.player.windowStart = 150_000;
            f.player.position = 20_000;
            f.player.refresh();
            assertEquals(40_000, f.position());

            // Pausing live without windowStartTimeMs anchors epochOffset; resuming releases anchor
            f.player.windowStart = C.TIME_UNSET;
            f.player.position = 12_000;
            f.player.play = false;
            f.player.refresh();
            f.playback.onPlaybackPlayStateChanged(false, false);
            assertEquals(60_000, f.position());
            f.now.addAndGet(8_000);
            assertEquals(52_000, f.position());
            f.player.play = true;
            f.player.refresh();
            f.playback.onPlaybackPlayStateChanged(true, true);
            assertEquals(60_000, f.position());
            f.now.addAndGet(70_000);
            assertEquals(60_000, f.position());
        }
    }

    @Test
    public void illegalSourceHeaderFailsCleanlyWithoutThrowingOrLeakingPending() throws Exception {
        try (Fixture f = new Fixture()) {
            f.playback.clear();
            Result r = Result.fromJson("{\"url\":\"https://media.test/live.m3u8\",\"timeshift\":{\"url\":\"https://provider.test/resolve?time={time}\",\"start\":10000,\"window\":60000}}");
            r.setHeader(java.util.Map.of("X-Bad", "line1\r\nline2"));
            f.spec = PlaySpec.from(r, "channel", null);
            f.owner = f.spec;
            f.start();
            int errorsBefore = f.errors;
            ListenableFuture<?> bad = f.seek(10_000);
            assertTrue(bad.isDone());
            assertFalse(bad.isCancelled());
            assertEquals(errorsBefore + 1, f.errors);
            assertEquals(0, f.calls.requests.size());
            assertTrue(f.applied.isEmpty());
            assertFalse(f.replaying());

            // Subsequent seek after valid headers works cleanly (no stale pending)
            f.spec = spec("https://provider.test/resolve?time={time}");
            f.owner = f.spec;
            f.start();
            ListenableFuture<?> good = f.seek(15_000);
            f.calls.awaitRequest(0).respond(200, direct("recovered"));
            assertTrue(f.awaitDone(good));
            assertEquals(1, f.applied.size());
            assertEquals("https://media.test/recovered.m3u8", f.applied.get(0).getRealUrl());
        }
    }

    @Test
    public void lateCancelOfSupersededFutureDoesNotCancelNewestCallAndRtspStreamApplies() throws Exception {
        try (Fixture f = new Fixture()) {
            ListenableFuture<?> first = f.seek(10_000);
            PendingRequest req0 = f.calls.awaitRequest(0);
            ListenableFuture<?> second = f.seek(20_000);
            PendingRequest req1 = f.calls.awaitRequest(1);
            assertTrue(first.isCancelled());
            assertTrue(req0.isCancelled());
            first.cancel(true);
            assertFalse(req1.isCancelled());
            req1.respond(200, "{\"url\":\"rtsp://stream.test/live/ch1\",\"format\":\"rtsp\"}");
            assertTrue(f.awaitDone(second));
            assertEquals(1, f.applied.size());
            assertEquals("rtsp://stream.test/live/ch1", f.applied.get(0).getRealUrl());
            assertNull(f.applied.get(0).getAuth());
        }
    }

    @Test
    public void resolverIsTaggedAndNeverCopiesMediaDigestOrCrossOriginCredentials() throws Exception {
        try (Fixture f = new Fixture()) {
            f.playback.clear();
            Result r = Result.fromJson("{\"url\":\"https://media.test/live.m3u8\",\"header\":{\"Authorization\":\"Digest old-media\",\"Cookie\":\"secret=1\",\"Proxy-Authorization\":\"secret-proxy\",\"X-Client\":\"webhtv\"}}");
            r.setTimeshift(spec("https://resolver.test/resolve?time={time}").getTimeshift());
            f.spec = PlaySpec.from(r, "channel", null);
            f.owner = f.spec;
            f.start();
            ListenableFuture<?> seek = f.seek(10_000);
            PendingRequest req = f.calls.awaitRequest(0);
            Request request = req.originalRequest;
            assertNotNull(request.tag(Auth.Context.class));
            assertNull(request.header("Authorization"));
            assertNull(request.header("Cookie"));
            assertNull(request.header("Proxy-Authorization"));
            assertEquals("webhtv", request.header("X-Client"));
            req.respond(200, direct("clean"));
            assertTrue(f.awaitDone(seek));
            assertSame(Auth.Context.NONE, f.applied.get(0).getAuth());
            assertNull(f.applied.get(0).getHeader().get("Authorization"));
        }
    }

    @Test
    public void actualHttpRedirectDoesNotLeakAuthAndFailureRetainsOldMedia() throws Exception {
        try (MockWebServer source = new MockWebServer(); MockWebServer target = new MockWebServer(); Fixture f = new Fixture(OkHttp.client())) {
            source.start();
            target.start();
            f.playback.clear();
            String base = source.url("/").toString();
            Result r = Result.fromJson("{\"url\":\"" + base + "live.m3u8\",\"header\":{\"Authorization\":\"Basic c291cmNlOnBhc3M=\"}}");
            r.setAuth(Auth.Context.forPlayback(source.url("/live.m3u8"), "Basic c291cmNlOnBhc3M=", null));
            r.setTimeshift(spec(base + "resolve?time={time}").getTimeshift());
            f.spec = PlaySpec.from(r, "source", null);
            f.owner = f.spec;
            f.start();
            source.enqueue(new MockResponse().setResponseCode(302).addHeader("Location", target.url("/resolved")));
            target.enqueue(new MockResponse().setResponseCode(401).setBody("{}"));
            ListenableFuture<?> seek = f.seek(10_000);
            assertTrue(f.awaitDone(seek));
            assertEquals("Basic c291cmNlOnBhc3M=", source.takeRequest(5, TimeUnit.SECONDS).getHeader("Authorization"));
            assertNull(target.takeRequest(5, TimeUnit.SECONDS).getHeader("Authorization"));
            assertTrue(f.applied.isEmpty());
            assertFalse(f.replaying());
        }
    }

    static String direct(String item) {
        return "{\"url\":\"https://media.test/" + item + ".m3u8\",\"format\":\"hls\"}";
    }

    static PlaySpec spec(String resolver) {
        Result r = Result.fromJson("{\"url\":\"https://media.test/live.m3u8\",\"timeshift\":{\"url\":\"" + resolver + "\",\"start\":10000,\"window\":60000}}");
        return PlaySpec.from(r, "channel", null);
    }

    static final class Fixture implements Closeable {
        final AtomicLong now = new AtomicLong(100_000);
        final ControlledCalls calls;
        final ConcurrentLinkedQueue<Runnable> dispatch = new ConcurrentLinkedQueue<>();
        final AtomicInteger dispatchCount = new AtomicInteger();
        final Object dispatchMonitor = new Object();
        final List<Result> applied = new ArrayList<>();
        int errors;
        TestPlayer player = new TestPlayer();
        PlaySpec spec = spec("https://provider.test/resolve?time={time}");
        Object owner = spec;
        final TimeshiftPlayback playback;

        Fixture() throws IOException { this(null); }

        Fixture(Call.Factory external) throws IOException {
            this.calls = external == null ? new ControlledCalls() : null;
            TimeshiftPlayback.Host host = new TimeshiftPlayback.Host() {
                @Override public Player getPlayer() { return player; }
                @Override public Object getPlaybackOwner() { return owner; }
                @Override public void applyTimeshift(Result result) {
                    applied.add(result);
                    player.position = 0;
                    player.windowStart = C.TIME_UNSET;
                    player.item = MediaItem.fromUri(result.getRealUrl());
                    player.refresh();
                    owner = new Object();
                }
                @Override public void onTimeshiftError() { errors++; }
            };
            Executor executor = action -> {
                dispatch.add(action);
                synchronized (dispatchMonitor) {
                    dispatchCount.incrementAndGet();
                    dispatchMonitor.notifyAll();
                }
            };
            this.playback = new TimeshiftPlayback(host, external == null ? calls : external, now::get, executor);
            start();
        }

        void start() { playback.start(spec); }
        void flush() { for (Runnable r; (r = dispatch.poll()) != null;) r.run(); }
        boolean awaitDone(ListenableFuture<?> future) throws InterruptedException {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            while (!future.isDone()) {
                flush();
                if (future.isDone()) return true;
                synchronized (dispatchMonitor) {
                    if (dispatch.isEmpty() && !future.isDone()) {
                        long remMs = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime());
                        if (remMs <= 0) return false;
                        dispatchMonitor.wait(Math.min(remMs, 50));
                    }
                }
            }
            flush();
            return true;
        }
        boolean awaitDispatches(int minimum) throws InterruptedException {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            synchronized (dispatchMonitor) {
                while (dispatchCount.get() < minimum) {
                    long remMs = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime());
                    if (remMs <= 0) return false;
                    dispatchMonitor.wait(remMs);
                }
                return true;
            }
        }
        ListenableFuture<?> seek(long position) { return playback.seekTo(position); }
        boolean active() { return playback.isActive(); }
        boolean replaying() { return playback.isReplaying(); }
        long position() { return playback.getPosition(); }
        long duration() { return playback.getDuration(); }
        @Override public void close() throws IOException {
            playback.clear();
            if (calls != null) calls.close();
        }
    }

    static final class ControlledCalls implements Call.Factory, Closeable {
        final MockWebServer server;
        final OkHttpClient client;
        final CopyOnWriteArrayList<PendingRequest> requests = new CopyOnWriteArrayList<>();
        final ConcurrentHashMap<Integer, PendingRequest> byId = new ConcurrentHashMap<>();
        final AtomicInteger nextId = new AtomicInteger();
        final Object monitor = new Object();

        ControlledCalls() throws IOException {
            server = new MockWebServer();
            server.setDispatcher(new Dispatcher() {
                @Override
                public MockResponse dispatch(RecordedRequest req) throws InterruptedException {
                    String idHeader = req.getHeader("X-Test-Req-Id");
                    int id = idHeader == null ? -1 : Integer.parseInt(idHeader);
                    PendingRequest pending = byId.get(id);
                    if (pending == null) return new MockResponse().setResponseCode(500);
                    return pending.awaitResponse();
                }
            });
            server.start();
            client = new OkHttpClient.Builder()
                    .connectTimeout(5, TimeUnit.SECONDS)
                    .readTimeout(10, TimeUnit.SECONDS)
                    .build();
        }

        @Override
        public Call newCall(Request request) {
            int id = nextId.getAndIncrement();
            HttpUrl orig = request.url();
            String pathAndQuery = orig.encodedPath() + (orig.encodedQuery() == null ? "" : "?" + orig.encodedQuery());
            Request routed = request.newBuilder()
                    .url(server.url(pathAndQuery))
                    .header("X-Test-Req-Id", String.valueOf(id))
                    .build();
            Call call = client.newCall(routed);
            PendingRequest pending = new PendingRequest(request, call);
            byId.put(id, pending);
            requests.add(pending);
            synchronized (monitor) { monitor.notifyAll(); }
            return call;
        }

        PendingRequest awaitRequest(int index) throws InterruptedException {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            synchronized (monitor) {
                while (requests.size() <= index) {
                    long remMs = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime());
                    if (remMs <= 0) throw new AssertionError("Timed out waiting for request #" + index);
                    monitor.wait(remMs);
                }
                return requests.get(index);
            }
        }

        @Override
        public void close() throws IOException {
            for (PendingRequest r : requests) r.releaseIfBlocked();
            client.dispatcher().cancelAll();
            server.shutdown();
        }
    }

    static final class PendingRequest {
        final Request originalRequest;
        final Call call;
        final CountDownLatch ready = new CountDownLatch(1);
        volatile MockResponse response;

        PendingRequest(Request originalRequest, Call call) {
            this.originalRequest = originalRequest;
            this.call = call;
        }

        boolean isCancelled() { return call.isCanceled(); }

        void respond(int code, String body) {
            response = new MockResponse().setResponseCode(code).setHeader("Content-Type", "application/json").setBody(body);
            ready.countDown();
        }

        void failNetwork() {
            response = new MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_START);
            ready.countDown();
        }

        void releaseIfBlocked() {
            if (response == null) {
                response = new MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_START);
                ready.countDown();
            }
        }

        MockResponse awaitResponse() throws InterruptedException {
            if (!ready.await(10, TimeUnit.SECONDS)) return new MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_START);
            return response;
        }
    }

    static class TestPlayer extends SimpleBasePlayer {
        long position = 3_000;
        long buffered = 4_000;
        long windowStart = C.TIME_UNSET;
        boolean play = true;
        boolean live = true;
        long seeked = C.TIME_UNSET;
        MediaItem item = MediaItem.fromUri("https://media.test/live.m3u8");

        TestPlayer() { super(Looper.getMainLooper()); }

        @Override
        protected State getState() {
            MediaItemData data = new MediaItemData.Builder(item).setMediaItem(item).setIsSeekable(true).setIsDynamic(live)
                    .setLiveConfiguration(live ? MediaItem.LiveConfiguration.UNSET : null).setWindowStartTimeMs(windowStart)
                    .setDurationUs(30_000_000).build();
            return new State.Builder().setAvailableCommands(new Player.Commands.Builder().addAllCommands().build())
                    .setPlaylist(List.of(data)).setPlaybackState(Player.STATE_READY)
                    .setPlayWhenReady(play, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
                    .setContentPositionMs(PositionSupplier.getConstant(position))
                    .setContentBufferedPositionMs(PositionSupplier.getConstant(buffered)).build();
        }

        void refresh() { invalidateState(); }

        @Override
        protected ListenableFuture<?> handleSeek(int index, long position, int command) {
            seeked = position;
            this.position = position;
            return Futures.immediateVoidFuture();
        }

        @Override
        protected ListenableFuture<?> handleSetPlayWhenReady(boolean play) {
            this.play = play;
            return Futures.immediateVoidFuture();
        }
    }
}
