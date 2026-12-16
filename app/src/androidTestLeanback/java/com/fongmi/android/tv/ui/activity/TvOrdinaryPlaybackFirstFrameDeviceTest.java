package com.fongmi.android.tv.ui.activity;

import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.os.SystemClock;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewTreeObserver;

import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.MediaItem;
import androidx.media3.common.Timeline;
import androidx.media3.exoplayer.DecoderCounters;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.analytics.AnalyticsListener;
import androidx.recyclerview.widget.RecyclerView;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.api.config.VodConfig;
import com.fongmi.android.tv.bean.Config;
import com.fongmi.android.tv.setting.PlayerSetting;
import com.fongmi.android.tv.setting.Setting;
import com.fongmi.android.tv.impl.Callback;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import fi.iki.elonen.NanoHTTPD;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assume.assumeTrue;

@RunWith(AndroidJUnit4.class)
public class TvOrdinaryPlaybackFirstFrameDeviceTest {
    private static final String SITE = "tv32_detail_fixture";
    private static final int EPISODES = 80;
    private static final Pattern SINGLE_RANGE = Pattern.compile("(?i)^bytes=([0-9]*)-([0-9]*)$");
    private static final int HTTP_DELAY_MS = 240;
    private final Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();

    @Test
    public void measureRemoteOkToActualAvOutput() throws Exception {
        assumeTrue("local detail fixture must be explicitly enabled",
                "true".equals(InstrumentationRegistry.getArguments().getString("tvOrdinaryFirstFrame")));
        Context context = instrumentation.getTargetContext();
        assertEquals("fixture may not change the original app configuration",
                "com.silent.android.webhtv.tv32lab", context.getPackageName());
        assertFalse("fixture must run in a 32-bit process", Process.is64Bit());
        Fixture server = new Fixture(readMedia(context));
        server.start(NanoHTTPD.SOCKET_READ_TIMEOUT, true);
        try {
            PlayerSetting.putPlayer(PlayerSetting.EXO);
            Setting.putTmdbConfig("");
            Setting.putDetailOpenMode(Setting.DETAIL_OPEN_DIRECT);
            loadSite(server.base() + "/config.json");
            if ("true".equals(InstrumentationRegistry.getArguments().getString("tvRangeFixture"))) {
                Bundle arguments = InstrumentationRegistry.getArguments();
                int pair = Integer.parseInt(arguments.getString("tvRangePair", "0"));
                String arm = arguments.getString("tvRangeArm", "");
                assertTrue("pair must be 1..6", pair >= 1 && pair <= 6);
                assertTrue("arm must be explicit", "ignore".equals(arm) || "honor".equals(arm));
                measureRangeArm(context, server, pair, "ignore".equals(arm));
            } else {
                for (int i = 1; i <= 5; i++) measure(context, server, i);
            }
        } finally {
            server.stop();
        }
    }

    private void measureRangeArm(Context context, Fixture server, int pair, boolean legacy) throws Exception {
        String mode = legacy ? "200" : "206";
        Run run = new Run("range-" + pair + "-" + mode,
                List.of("Aurora", "Cobalt", "Jasper", "Marlin", "Timber", "Beryl").get(pair - 1)
                        + (legacy ? " Pine" : " Willow"), !legacy);
        server.active.set(run);
        Intent intent = new Intent(context, VideoActivity.class)
                .putExtra("detail_mode", Setting.DETAIL_OPEN_DIRECT).putExtra("fusion", false)
                .putExtra("auto_play", false).putExtra("key", SITE).putExtra("id", run.id)
                .putExtra("name", run.title).putExtra("pic", "").putExtra("mark", "");
        long start = SystemClock.elapsedRealtimeNanos();
        AvProbe output = new AvProbe(Uri.parse(server.base() + "/selected-" + run.id + ".mkv"));
        long position;
        try (ActivityScenario<VideoActivity> scenario = ActivityScenario.launch(intent)) {
            AtomicReference<View> target = new AtomicReference<>();
            scenario.onActivity(activity -> observeEpisode(activity, run, target));
            assertTrue("Range fixture did not reach second episode", run.ready.await(20, TimeUnit.SECONDS));
            AtomicReference<ExoPlayer> selected = new AtomicReference<>();
            scenario.onActivity(activity -> {
                assertTrue("second episode lost focus", target.get() != null && target.get().isFocused());
                RecyclerView flags = activity.findViewById(R.id.flag);
                assertEquals("fixture must retain both episode lines", 2, flags.getAdapter().getItemCount());
                assertTrue("expected real Exo engine", activity.player().getPlayer() instanceof ExoPlayer);
                ExoPlayer exo = (ExoPlayer) activity.player().getPlayer();
                exo.addAnalyticsListener(output);
                selected.set(exo);
            });
            try {
                assertEquals("did not wait for explicit OK", 0, run.playCount.get());
                run.okAt = SystemClock.elapsedRealtimeNanos();
                instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_CENTER);
                assertTrue("selected episode was not requested", run.play.await(15, TimeUnit.SECONDS));
                assertTrue("selected media not opened", run.media.await(15, TimeUnit.SECONDS));
                assertTrue("selected media did not produce frame and audio", output.ready.await(18, TimeUnit.SECONDS));
                var done = new CountDownLatch(1);
                var result = new AtomicReference<PlaybackProof>();
                assertTrue(new Handler(Looper.getMainLooper()).postDelayed(() -> {
                    try { result.set(PlaybackProof.capture(selected.get())); }
                    finally { done.countDown(); }
                }, 900));
                assertTrue("selected media did not keep progressing", done.await(10, TimeUnit.SECONDS));
                PlaybackProof playback = result.get();
                assertNotNull(playback);
                assertEquals(output.expected, playback.uri());
                assertEquals("video/avc", playback.mime());
                assertEquals(960, playback.width());
                assertEquals(540, playback.height());
                assertTrue(playback.playing() && playback.video() && playback.audio()
                        && playback.rendered() >= 3 && playback.positionMs() >= 450);
                position = playback.positionMs();
            } finally {
                scenario.onActivity(activity -> selected.get().removeAnalyticsListener(output));
            }
        } finally {
            server.active.compareAndSet(run, null);
        }
        assertEquals(1, run.detailCount.get());
        assertEquals(1, run.playCount.get());
        int requests = run.rangeRequests.get();
        assertTrue("selected playback must request a byte range", requests > 0);
        assertEquals("no malformed selected Range requests", 0, run.invalidRanges.get());
        assertTrue("both arms must exercise seeking", run.nonzeroOffsets.get() > 0);
        if (legacy) {
            assertEquals("legacy mode must ignore each requested Range", requests, run.ignoredRangeResponses.get());
            assertEquals("legacy mode must not return 206", 0, run.partialResponses.get());
            assertEquals("legacy full response byte count", (long) requests * server.mediaBytes.length, run.ignoredRangeBodyBytes.get());
        } else {
            assertEquals("every requested range must receive 206", requests, run.partialResponses.get());
            assertEquals("partial mode ignored Range", 0, run.ignoredRangeResponses.get());
            assertEquals("invalid range syntax or boundary", 0, run.invalidRanges.get());
            assertTrue("partial mode must request a non-zero seek offset", run.nonzeroOffsets.get() > 0);
            assertTrue("partial response bodies not counted", run.rangeBodyBytes.get() > 0);
            assertEquals(run.requestedRangeBytes.get(), run.rangeBodyBytes.get());
        }
        for (RangeReply reply : run.rangeReplies()) {
            assertTrue(reply.status() == (legacy ? 200 : 206));
            Bundle trace = new Bundle(1);
            trace.putString("stream", String.format(Locale.ROOT,
                    "tv32-range-http-v1 block=%d arm=%s pid=%d range=%s status=%d offset=%d length=%d total=%d%n",
                    pair, legacy ? "ignore" : "honor", Process.myPid(), reply.range(), reply.status(),
                    reply.offset(), reply.length(), server.mediaBytes.length));
            instrumentation.sendStatus(0, trace);
        }
        Bundle row = new Bundle(1);
        row.putString("stream", String.format(Locale.ROOT,
                "tv32-range-ab-v1 block=%d arm=%s pid=%d focus_us=%d ok_us=%d play_us=%d media_us=%d frame_us=%d audio_us=%d position_ms=%d range_requests=%d partial=%d ignored=%d invalid=%d nonzero=%d request_bytes=%d partial_body_bytes=%d ignored_full_bytes=%d full_responses=%d detail=1 play=1 lines=2 abi_bits=32%n",
                pair, legacy ? "ignore" : "honor", Process.myPid(), us(start, run.readyAt), us(start, run.okAt),
                us(start, run.playAt), us(start, run.mediaAt), us(start, output.frameAt), us(start, output.audioAt),
                position, requests, run.partialResponses.get(), run.ignoredRangeResponses.get(), run.invalidRanges.get(),
                run.nonzeroOffsets.get(), run.requestedRangeBytes.get(), run.rangeBodyBytes.get(),
                run.ignoredRangeBodyBytes.get(), run.fullResponses.get()));
        instrumentation.sendStatus(0, row);
    }

    @Test
    public void verifyFixtureByteRangeResponses() throws Exception {
        byte[] body = new byte[32];
        for (int i = 0; i < body.length; i++) body[i] = (byte) i;
        Fixture server = new Fixture(body);
        server.start(NanoHTTPD.SOCKET_READ_TIMEOUT, true);
        try {
            Run run = new Run("http-contract", "Protocol-only fixture", true);
            server.active.set(run);
            String url = server.base() + "/selected-" + run.id + ".mkv";
            assertHttp(url, null, 200, null, body);
            assertHttp(url, "bytes=2-5", 206, "bytes 2-5/32", Arrays.copyOfRange(body, 2, 6));
            assertHttp(url, "bytes=28-", 206, "bytes 28-31/32", Arrays.copyOfRange(body, 28, 32));
            assertHttp(url, "bytes=-4", 206, "bytes 28-31/32", Arrays.copyOfRange(body, 28, 32));
            assertHttp(url, "bytes=30-1000", 206, "bytes 30-31/32", Arrays.copyOfRange(body, 30, 32));
            assertHttp(url, "bytes=32-", 416, "bytes */32", null);
            assertHttp(url, "bytes=9-3", 416, "bytes */32", null);
            assertHttp(url, "bytes=9999999999999999999999-", 416, "bytes */32", null);
            assertHttp(url, "bytes=-", 416, "bytes */32", null);
            Run legacy = new Run("http-control", "Protocol-only control", false);
            server.active.set(legacy);
            assertHttp(server.base() + "/selected-" + legacy.id + ".mkv",
                    "bytes=3-7", 200, null, body);
        } finally {
            server.stop();
        }
    }

    private static void assertHttp(String url, String range, int status, String contentRange, byte[] expected) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
        connection.setConnectTimeout(3000);
        connection.setReadTimeout(3000);
        connection.setRequestProperty("Accept-Encoding", "identity");
        if (range != null) connection.setRequestProperty("Range", range);
        try {
            assertEquals("HTTP status for " + range, status, connection.getResponseCode());
            assertEquals("HTTP content range for " + range, contentRange, connection.getHeaderField("Content-Range"));
            if (expected != null) {
                assertEquals(expected.length, connection.getContentLength());
                try (var input = connection.getInputStream(); var output = new ByteArrayOutputStream()) {
                    byte[] chunk = new byte[64];
                    for (int size; (size = input.read(chunk)) != -1; ) output.write(chunk, 0, size);
                    assertTrue("wrong byte slice for " + range, Arrays.equals(expected, output.toByteArray()));
                }
            }
        } finally {
            connection.disconnect();
        }
    }

    private static byte[] readMedia(Context context) throws IOException {
        try (var input = context.getAssets().open("exo-ass/sample-fonts.mkv");
             var output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            for (int n; (n = input.read(buffer)) != -1; ) output.write(buffer, 0, n);
            return output.toByteArray();
        }
    }

    private static void loadSite(String url) throws InterruptedException {
        var completed = new CountDownLatch(1);
        var success = new AtomicBoolean();
        Config fixture = Config.find(url, 0).url(url).name("TV detail local fixture");
        VodConfig.selectConfig(fixture.save(), new Callback() {
            @Override public void success() { success.set(true); completed.countDown(); }
            @Override public void error(String msg) { completed.countDown(); }
        });
        assertTrue("local fixture configuration not loaded", completed.await(15, TimeUnit.SECONDS) && success.get());
        assertFalse("fixture site missing", VodConfig.get().getSite(SITE).isEmpty());
    }

    private void measure(Context context, Fixture server, int i) throws Exception {
        Run run = new Run("fixture-" + i, List.of("Aurora", "Cobalt", "Jasper", "Marlin", "Timber").get(i - 1));
        server.active.set(run);
        Intent intent = new Intent(context, VideoActivity.class)
                .putExtra("detail_mode", Setting.DETAIL_OPEN_DIRECT)
                .putExtra("fusion", false)
                .putExtra("auto_play", false)
                .putExtra("key", SITE)
                .putExtra("id", run.id)
                .putExtra("name", run.title)
                .putExtra("pic", "")
                .putExtra("mark", "");
        long start = SystemClock.elapsedRealtimeNanos();
        var output = new AvProbe(Uri.parse(server.base() + "/selected-" + run.id + ".mkv"));
        long position;
        try (ActivityScenario<VideoActivity> scenario = ActivityScenario.launch(intent)) {
            var target = new AtomicReference<View>();
            scenario.onActivity(activity -> observeEpisode(activity, run, target));
            if (!run.ready.await(20, TimeUnit.SECONDS)) {
                scenario.onActivity(activity -> {
                    throw new AssertionError("second episode not focusable: req=" + run.detailCount.get()
                            + " reply=" + (run.replyAt != 0) + " window=" + activity.hasWindowFocus()
                            + " strip=" + episodeStatus(activity.findViewById(R.id.episode))
                            + " grid=" + episodeStatus(activity.findViewById(R.id.episodeGrid)));
                });
            }
            var player = new AtomicReference<ExoPlayer>();
            scenario.onActivity(activity -> {
                assertTrue("focus left the second episode before OK", target.get() != null && target.get().isFocused());
                RecyclerView lines = activity.findViewById(R.id.flag);
                assertEquals("fixture must have two lines", 2, lines.getAdapter().getItemCount());
                assertNotNull("production playback service missing", activity.player());
                assertTrue("fixture must use the real activity's Exo engine", activity.player().getPlayer() instanceof ExoPlayer);
                ExoPlayer exo = (ExoPlayer) activity.player().getPlayer();
                exo.addAnalyticsListener(output);
                player.set(exo);
            });
            try {
                assertEquals("fixture selected episode was played before remote OK", 0, run.playCount.get());
                run.okAt = SystemClock.elapsedRealtimeNanos();
                instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_CENTER);
                assertTrue("remote OK did not select the episode at the provider", run.play.await(15, TimeUnit.SECONDS));
                assertTrue("selected episode did not begin a media request", run.media.await(15, TimeUnit.SECONDS));
                assertTrue("selected media missing frame or audio event; frame=" + (output.frameAt != 0)
                        + " audio=" + (output.audioAt != 0), output.ready.await(18, TimeUnit.SECONDS));
                // Delay a single snapshot after the two events; do not poll the app's main thread.
                var proof = new AtomicReference<PlaybackProof>();
                var observed = new CountDownLatch(1);
                assertTrue("progress proof could not be scheduled", new Handler(Looper.getMainLooper()).postDelayed(() -> {
                    try { proof.set(PlaybackProof.capture(player.get())); }
                    finally { observed.countDown(); }
                }, 900));
                assertTrue("progress proof was not observed", observed.await(10, TimeUnit.SECONDS));
                PlaybackProof snapshot = proof.get();
                assertNotNull("missing playback snapshot", snapshot);
                assertEquals("snapshot is another media item", output.expected, snapshot.uri());
                assertTrue("selected video or audio is not playing", snapshot.playing() && snapshot.video() && snapshot.audio());
                assertEquals("unexpected selected clip encoding", "video/avc", snapshot.mime());
                assertEquals(960, snapshot.width());
                assertEquals(540, snapshot.height());
                assertTrue("rendered frames or playback position did not advance",
                        snapshot.rendered() >= 3 && snapshot.positionMs() >= 450);
                position = snapshot.positionMs();
            } finally {
                scenario.onActivity(activity -> player.get().removeAnalyticsListener(output));
            }
            assertEquals("detail request repeated", 1, run.detailCount.get());
            assertEquals("selected play request repeated", 1, run.playCount.get());
            assertTrue("event ordering invalid", start < run.requestAt && run.requestAt <= run.replyAt
                    && run.replyAt <= run.readyAt && run.readyAt <= run.okAt && run.okAt <= run.playAt
                    && run.playAt <= run.mediaAt && run.mediaAt <= output.frameAt && run.mediaAt <= output.audioAt);
        } finally {
            server.active.compareAndSet(run, null);
        }
        var status = new Bundle(1);
        status.putString("stream", String.format(Locale.ROOT,
                "tv32-ordinary-av-v1 run=%d focus_us=%d ok_us=%d play_us=%d media_us=%d frame_us=%d audio_us=%d position_ms=%d detail=1 play=1 lines=2 abi_bits=32%n",
                i, us(start, run.readyAt), us(start, run.okAt), us(start, run.playAt), us(start, run.mediaAt),
                us(start, output.frameAt), us(start, output.audioAt), position));
        instrumentation.sendStatus(0, status);
    }

    private static Uri uri(MediaItem media) {
        return media == null || media.localConfiguration == null ? null : media.localConfiguration.uri;
    }

    private static final class AvProbe implements AnalyticsListener {
        final Uri expected;
        final CountDownLatch ready = new CountDownLatch(2);
        volatile long frameAt, audioAt;

        AvProbe(Uri expected) { this.expected = expected; }

        private boolean matches(EventTime time) {
            return time.windowIndex >= 0 && time.windowIndex < time.timeline.getWindowCount()
                    && expected.equals(uri(time.timeline.getWindow(time.windowIndex, new Timeline.Window()).mediaItem));
        }

        @Override public void onRenderedFirstFrame(EventTime time, Object output, long renderTimeMs) {
            if (frameAt == 0 && matches(time)) {
                frameAt = SystemClock.elapsedRealtimeNanos();
                ready.countDown();
            }
        }

        @Override public void onAudioPositionAdvancing(EventTime time, long playoutStartSystemTimeMs) {
            if (audioAt == 0 && matches(time)) {
                audioAt = SystemClock.elapsedRealtimeNanos();
                ready.countDown();
            }
        }
    }

    private record PlaybackProof(Uri uri, boolean playing, boolean video, boolean audio, String mime,
                                 int width, int height, int rendered, long positionMs) {
        static PlaybackProof capture(ExoPlayer player) {
            Format format = player.getVideoFormat();
            DecoderCounters counters = player.getVideoDecoderCounters();
            if (counters != null) counters.ensureUpdated();
            return new PlaybackProof(TvOrdinaryPlaybackFirstFrameDeviceTest.uri(player.getCurrentMediaItem()),
                    player.isPlaying() && player.getPlayerError() == null,
                    player.getCurrentTracks().isTypeSelected(C.TRACK_TYPE_VIDEO),
                    player.getCurrentTracks().isTypeSelected(C.TRACK_TYPE_AUDIO),
                    format == null ? "" : format.sampleMimeType,
                    format == null ? 0 : format.width, format == null ? 0 : format.height,
                    counters == null ? 0 : counters.renderedOutputBufferCount, player.getCurrentPosition());
        }
    }

    private static long us(long start, long end) { return (end - start) / 1000; }

    private static void observeEpisode(VideoActivity activity, Run run, AtomicReference<View> target) {
        View root = activity.findViewById(android.R.id.content);
        RecyclerView strip = activity.findViewById(R.id.episode);
        RecyclerView grid = activity.findViewById(R.id.episodeGrid);
        assertTrue("ordinary episode containers missing", strip != null && grid != null);
        root.getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
            @Override public boolean onPreDraw() {
                if (!root.hasWindowFocus() || run.replyAt == 0) return true;
                RecyclerView episodes = grid.isShown() ? grid : strip.isShown() ? strip : null;
                if (episodes == null) return true;
                var holder = episodes.findViewHolderForAdapterPosition(1);
                if (holder == null || !holder.itemView.isShown()) return true;
                for (View view : holder.itemView.getFocusables(View.FOCUS_FORWARD)) {
                    if (view.isShown() && view.isEnabled() && view.isClickable() && view.requestFocus() && view.isFocused()) {
                        root.getViewTreeObserver().removeOnPreDrawListener(this);
                        target.set(view);
                        run.readyAt = SystemClock.elapsedRealtimeNanos();
                        run.ready.countDown();
                        break;
                    }
                }
                return true;
            }
        });
        root.invalidate();
    }

    private static String episodeStatus(RecyclerView view) {
        return view == null ? "missing" : view.isShown() + ":"
                + (view.getAdapter() == null ? -1 : view.getAdapter().getItemCount()) + ":" + view.getChildCount();
    }

    private record RangeReply(String range, int status, int offset, int length) { }

    private static final class Run {
        final String id, title, selected, lineA, lineB;
        final AtomicInteger detailCount = new AtomicInteger(), playCount = new AtomicInteger();
        final AtomicInteger rangeRequests = new AtomicInteger(), partialResponses = new AtomicInteger();
        final AtomicInteger ignoredRangeResponses = new AtomicInteger(), invalidRanges = new AtomicInteger();
        final AtomicInteger nonzeroOffsets = new AtomicInteger(), fullResponses = new AtomicInteger();
        final AtomicLong requestedRangeBytes = new AtomicLong(), rangeBodyBytes = new AtomicLong(), ignoredRangeBodyBytes = new AtomicLong();
        final boolean honorRange;
        final List<RangeReply> replies = new ArrayList<>();

        synchronized void record(RangeReply response) {
            assertTrue("unbounded media request count", replies.size() < 32);
            replies.add(response);
        }

        synchronized List<RangeReply> rangeReplies() { return List.copyOf(replies); }
        final CountDownLatch ready = new CountDownLatch(1), play = new CountDownLatch(1), media = new CountDownLatch(1);
        volatile long requestAt, replyAt, readyAt, okAt, playAt, mediaAt;

        Run(String id, String distinctName) {
            this(id, distinctName, true);
        }

        Run(String id, String distinctName, boolean honorRange) {
            this.id = id;
            this.honorRange = honorRange;
            this.title = "TV Detail Fixture " + distinctName;
            this.selected = "a002-" + id;
            this.lineA = Fixture.episodes("a", id);
            this.lineB = Fixture.episodes("b", id);
        }
    }

    private static final class Fixture extends NanoHTTPD {
        final AtomicReference<Run> active = new AtomicReference<>();
        final byte[] mediaBytes;

        Fixture(byte[] mediaBytes) {
            super("127.0.0.1", 0);
            this.mediaBytes = mediaBytes;
        }

        String base() { return "http://127.0.0.1:" + getListeningPort(); }

        @Override public Response serve(IHTTPSession request) {
            String path = request.getUri();
            Run run = active.get();
            if ("/config.json".equals(path)) {
                return json(Map.of("sites", List.of(Map.of("key", SITE, "name", "Local TV fixture",
                        "type", 4, "api", base() + "/provider", "searchable", 0,
                        "quickSearch", 0, "filterable", 0))));
            }
            if ("/provider".equals(path)) {
                Map<String, String> args = request.getParms();
                if (run != null && run.id.equals(args.get("ids"))) {
                    if (run.detailCount.incrementAndGet() == 1) run.requestAt = SystemClock.elapsedRealtimeNanos();
                    SystemClock.sleep(HTTP_DELAY_MS);
                    run.replyAt = SystemClock.elapsedRealtimeNanos();
                    return json(Map.of("list", List.of(Map.of("vod_id", run.id, "vod_name", run.title,
                            "vod_play_from", "line-a$$$line-b", "vod_play_url", run.lineA + "$$$" + run.lineB))));
                }
                if (args.containsKey("play")) {
                    boolean selected = run != null && run.selected.equals(args.get("play")) && "line-a".equals(args.get("flag"));
                    if (selected && run.playCount.incrementAndGet() == 1) {
                        run.playAt = SystemClock.elapsedRealtimeNanos();
                        run.play.countDown();
                    }
                    String media = selected ? "/selected-" + run.id + ".mkv" : "/other.mkv";
                    return json(Map.of("parse", 0, "url", base() + media));
                }
                return json(Map.of("list", List.of()));
            }
            if (path.endsWith(".mkv")) {
                if (run == null || !path.equals("/selected-" + run.id + ".mkv")) return fullBody(mediaBytes, null);
                if (run.mediaAt == 0) {
                    run.mediaAt = SystemClock.elapsedRealtimeNanos();
                    run.media.countDown();
                }
                return serveMedia(request, run);
            }
            return newFixedLengthResponse(Response.Status.NOT_FOUND, "text/plain", "unknown fixture route");
        }

        private Response serveMedia(IHTTPSession request, Run run) {
            String range = header(request.getHeaders(), "Range");
            if (range == null) return fullBody(mediaBytes, run);
            range = range.trim();
            run.rangeRequests.incrementAndGet();
            Matcher match = SINGLE_RANGE.matcher(range);
            if (!match.matches()) return invalidRange(run);
            long first, last;
            try {
                if (match.group(1).isEmpty()) {
                    long tail = Long.parseLong(match.group(2));
                    if (tail <= 0) return invalidRange(run);
                    first = Math.max(0L, mediaBytes.length - tail);
                    last = mediaBytes.length - 1L;
                } else {
                    first = Long.parseLong(match.group(1));
                    last = match.group(2).isEmpty() ? mediaBytes.length - 1L : Long.parseLong(match.group(2));
                }
            } catch (NumberFormatException invalid) {
                return invalidRange(run);
            }
            if (first >= mediaBytes.length || last < first) return invalidRange(run);
            last = Math.min(last, mediaBytes.length - 1L);
            int length = Math.toIntExact(last - first + 1);
            run.requestedRangeBytes.addAndGet(length);
            if (first > 0) run.nonzeroOffsets.incrementAndGet();
            if (!run.honorRange) {
                run.ignoredRangeResponses.incrementAndGet();
                run.ignoredRangeBodyBytes.addAndGet(mediaBytes.length);
                run.record(new RangeReply(range, 200, 0, mediaBytes.length));
                return fullBody(mediaBytes, run);
            }
            run.partialResponses.incrementAndGet();
            run.rangeBodyBytes.addAndGet(length);
            run.record(new RangeReply(range, 206, Math.toIntExact(first), length));
            Response response = newFixedLengthResponse(Response.Status.PARTIAL_CONTENT, "video/x-matroska",
                    new ByteArrayInputStream(mediaBytes, Math.toIntExact(first), length), length);
            response.addHeader("Accept-Ranges", "bytes");
            response.addHeader("Content-Range", "bytes " + first + "-" + last + "/" + mediaBytes.length);
            return response;
        }

        private Response invalidRange(Run run) {
            run.invalidRanges.incrementAndGet();
            Response response = newFixedLengthResponse(Response.Status.RANGE_NOT_SATISFIABLE,
                    "text/plain", "invalid range");
            response.addHeader("Content-Range", "bytes */" + mediaBytes.length);
            return response;
        }

        private static String header(Map<String, String> headers, String name) {
            for (Map.Entry<String, String> entry : headers.entrySet())
                if (name.equalsIgnoreCase(entry.getKey())) return entry.getValue();
            return null;
        }

        private Response fullBody(byte[] body, Run run) {
            if (run != null) run.fullResponses.incrementAndGet();
            Response response = newFixedLengthResponse(Response.Status.OK, "video/x-matroska",
                    new ByteArrayInputStream(body), body.length);
            if (run != null && run.honorRange) response.addHeader("Accept-Ranges", "bytes");
            return response;
        }

        private static String episodes(String prefix, String runId) {
            StringBuilder episodes = new StringBuilder();
            for (int i = 1; i <= EPISODES; i++) {
                if (i != 1) episodes.append('#');
                episodes.append(String.format(Locale.ROOT, "Episode %03d$%s%03d-%s", i, prefix, i, runId));
            }
            return episodes.toString();
        }

        private static Response json(Object content) {
            return newFixedLengthResponse(Response.Status.OK, "application/json", App.gson().toJson(content));
        }
    }
}
