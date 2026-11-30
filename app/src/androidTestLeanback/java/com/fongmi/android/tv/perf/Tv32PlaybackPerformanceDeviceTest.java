package com.fongmi.android.tv.perf;

import android.app.Instrumentation;
import android.content.Intent;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.os.Process;
import android.os.SystemClock;

import androidx.media3.common.Format;
import androidx.media3.common.Player;
import androidx.media3.exoplayer.DecoderCounters;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.fongmi.android.tv.player.exo.ass.AssPrototypeActivity;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.IOException;
import java.io.InputStream;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

@RunWith(AndroidJUnit4.class)
public class Tv32PlaybackPerformanceDeviceTest {
    private static final long DEADLINE_MS = 12_000;
    private final Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();

    @Test
    public void measureOfflineFirstFrameAndBidirectionalSeek() throws IOException {
        assertFalse("measurement must run in a 32-bit process", Process.is64Bit());
        for (int run = 1; run <= 3; run++) measure(run);
    }

    private void measure(int run) throws IOException {
        AssPrototypeActivity activity = open(false);
        State startup;
        State forward;
        State backward;
        State sustained;
        try {
            startup = await(activity, "startup", value -> value.startupMs >= 0
                    && value.playing && value.durationMs >= 8000
                    && value.width > 0 && value.height > 0 && value.rendered >= 3);
            assertEquals("fixed test asset must decode as AVC", "video/avc", startup.mime);
            forward = seek(activity, "forward", 6000, startup.rendered);
            backward = seek(activity, "backward", 2000, forward.rendered);
            sustained = await(activity, "progress_after_both_seeks", value -> value.playing
                    && value.positionMs >= backward.positionMs + 900 && value.rendered >= backward.rendered + 8);
        } finally {
            instrumentation.runOnMainSync(activity::finish);
            assertReleased(activity);
        }
        var result = new Bundle(1);
        result.putString("stream", String.format(Locale.ROOT,
                "tv32-playback-v1 run=%d startup_ms=%d seek_forward_ms=%d seek_backward_ms=%d width=%d height=%d rendered=%d dropped=%d underruns=%d released=1 abi_bits=32%n",
                run, startup.startupMs, forward.seekMs, backward.seekMs, startup.width, startup.height,
                sustained.rendered, sustained.dropped, sustained.underruns));
        instrumentation.sendStatus(0, result);
    }

    @Test
    public void measureOfflineColdAndWarmFirstFrame() throws IOException {
        assertFalse("measurement must run in a 32-bit process", Process.is64Bit());
        int pair = Integer.parseInt(InstrumentationRegistry.getArguments().getString("coldPair", "1"));
        assertTrue("pair number outside fixture bounds", pair >= 1 && pair <= 5);
        measureStart(pair, "first");
        measureStart(pair, "repeat");
    }

    private void measureStart(int pair, String session) throws IOException {
        AssPrototypeActivity activity = open(true);
        State state;
        var result = new AtomicReference<AssPrototypeActivity.StartTiming>();
        try {
            state = await(activity, session, value -> value.startupMs >= 0 && value.playing
                    && value.durationMs >= 8000 && value.rendered >= 3);
            assertEquals("fixed test asset must decode as AVC", "video/avc", state.mime);
            assertEquals("fixed fixture width", 960, state.width);
            assertEquals("fixed fixture height", 540, state.height);
            instrumentation.runOnMainSync(() -> result.set(activity.startTiming()));
        } finally {
            instrumentation.runOnMainSync(activity::finish);
            assertReleased(activity);
        }
        var frame = result.get();
        assertNotNull("startup profile not enabled", frame);
        assertTrue("incomplete startup checkpoints", frame.engineUs() >= 0 && frame.setupUs() >= 0
                && frame.decoderInitMs() >= 0 && frame.firstUs() > 0
                && frame.submitUs() >= 0 && frame.submitUs() <= frame.firstUs()
                && frame.tracksUs() >= 0 && frame.tracksUs() <= frame.firstUs()
                && frame.decoderUs() >= 0 && frame.decoderUs() <= frame.firstUs());
        assertTrue("unexpected decoder label", frame.decoder().matches("[A-Za-z0-9._-]+"));
        var output = new Bundle(1);
        output.putString("stream", String.format(Locale.ROOT,
                "tv32-first-frame-v1 pair=%d session=%s pid=%d engine_us=%d setup_us=%d submit_us=%d tracks_us=%d "
                        + "decoder_us=%d decoder_init_ms=%d first_us=%d total_us=%d decoder=%s rendered=%d released=1 abi_bits=32%n",
                pair, session, Process.myPid(), frame.engineUs(), frame.setupUs(), frame.submitUs(), frame.tracksUs(),
                frame.decoderUs(), frame.decoderInitMs(), frame.firstUs(), frame.totalUs(), frame.decoder(), state.rendered));
        instrumentation.sendStatus(0, output);
    }

    private AssPrototypeActivity open(boolean profileStartup) throws IOException {
        String className = AssPrototypeActivity.class.getName();
        var monitor = instrumentation.addMonitor(className, null, false);
        String component = instrumentation.getTargetContext().getPackageName() + "/" + className;
        try {
            String command = "timeout -k 2 15 am start -W --user 0 -f 0x10008000 -n " + component
                    + " --ez enabled false --ez no_subtitle true"
                    + (profileStartup ? " --ez profile_startup true" : "");
            try (InputStream reply = new ParcelFileDescriptor.AutoCloseInputStream(
                    instrumentation.getUiAutomation().executeShellCommand(command))) {
                byte[] buffer = new byte[4096];
                int size = 0;
                while (size < buffer.length) {
                    int count = reply.read(buffer, size, buffer.length - size);
                    if (count <= 0) break;
                    size += count;
                }
                String output = new String(buffer, 0, size, java.nio.charset.StandardCharsets.UTF_8);
                assertTrue("debug playback fixture launch did not report success", output.contains("Status: ok"));
            }
            AssPrototypeActivity activity = (AssPrototypeActivity) monitor.waitForActivityWithTimeout(DEADLINE_MS);
            assertNotNull("debug playback fixture must be owned by the target process", activity);
            return activity;
        } finally {
            instrumentation.removeMonitor(monitor);
        }
    }

    private State seek(AssPrototypeActivity activity, String label, long target, int previousFrames) {
        instrumentation.runOnMainSync(() -> {
            activity.seekMs = -1;
            activity.command("seek", new Intent().putExtra("position", target));
        });
        return await(activity, label, value -> value.seekMs >= 0 && value.playing
                && value.positionMs >= target + 100 && value.positionMs < target + 1500
                && value.rendered >= previousFrames + 3);
    }

    private State await(AssPrototypeActivity activity, String phase, Predicate<State> accepted) {
        long deadline = SystemClock.uptimeMillis() + DEADLINE_MS;
        var snap = new AtomicReference<State>();
        do {
            instrumentation.runOnMainSync(() -> snap.set(State.take(activity)));
            State step = snap.get();
            assertEquals(phase + " player error code", 0, step.error);
            if (accepted.test(step)) return step;
            SystemClock.sleep(25);
        } while (SystemClock.uptimeMillis() < deadline);
        State tail = snap.get();
        fail(phase + " did not reach playback proof: state=" + tail.state + " position_ms=" + tail.positionMs
                + " first_frame_ms=" + tail.startupMs + " seek_frame_ms=" + tail.seekMs + " rendered=" + tail.rendered);
        return tail;
    }

    private void assertReleased(AssPrototypeActivity activity) {
        long deadline = SystemClock.uptimeMillis() + 5000;
        var closed = new AtomicBoolean();
        do {
            instrumentation.runOnMainSync(() -> closed.set(activity.isDestroyed()
                    && activity.view != null && activity.view.getPlayer() == null));
            if (closed.get()) return;
            SystemClock.sleep(25);
        } while (SystemClock.uptimeMillis() < deadline);
        fail("fixture destroy did not detach the player");
    }

    private record State(long startupMs, long seekMs, long positionMs, long durationMs, boolean playing,
                         int state, int error, String mime, int width, int height, int rendered, int dropped, int underruns) {
        static State take(AssPrototypeActivity activity) {
            var player = activity.player;
            if (player == null) return new State(-1, -1, 0, 0, false, Player.STATE_IDLE, 0, "", 0, 0, 0, 0, 0);
            Format format = player.getVideoFormat();
            DecoderCounters counts = player.getVideoDecoderCounters();
            if (counts != null) counts.ensureUpdated();
            return new State(activity.startupMs, activity.seekMs, player.getCurrentPosition(), player.getDuration(),
                    player.isPlaying(), player.getPlaybackState(), player.getPlayerError() == null ? 0 : player.getPlayerError().errorCode,
                    format == null ? "" : format.sampleMimeType, format == null ? 0 : format.width, format == null ? 0 : format.height,
                    counts == null ? 0 : counts.renderedOutputBufferCount, counts == null ? 0 : counts.droppedBufferCount, activity.underruns);
        }
    }
}
