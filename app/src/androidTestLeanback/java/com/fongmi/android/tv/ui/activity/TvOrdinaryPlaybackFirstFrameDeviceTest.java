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
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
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
            for (int i = 1; i <= 5; i++) measure(context, server, i);
        } finally {
            server.stop();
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

    private static final class Run {
        final String id, title, selected, lineA, lineB;
        final AtomicInteger detailCount = new AtomicInteger(), playCount = new AtomicInteger();
        final CountDownLatch ready = new CountDownLatch(1), play = new CountDownLatch(1), media = new CountDownLatch(1);
        volatile long requestAt, replyAt, readyAt, okAt, playAt, mediaAt;

        Run(String id, String distinctName) {
            this.id = id;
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
                if (run != null && path.equals("/selected-" + run.id + ".mkv") && run.mediaAt == 0) {
                    run.mediaAt = SystemClock.elapsedRealtimeNanos();
                    run.media.countDown();
                }
                // Payload is used only to prove that the resolved media was opened.
                return newFixedLengthResponse(Response.Status.OK, "video/x-matroska",
                        new ByteArrayInputStream(mediaBytes), mediaBytes.length);
            }
            return newFixedLengthResponse(Response.Status.NOT_FOUND, "text/plain", "unknown fixture route");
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
