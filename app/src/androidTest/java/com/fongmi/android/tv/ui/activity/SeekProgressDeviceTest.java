package com.fongmi.android.tv.ui.activity;

import static org.junit.Assert.*;

import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.os.SystemClock;
import android.view.View;

import androidx.media3.common.Player;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.fongmi.android.tv.R;
import com.fongmi.android.tv.api.SiteApi;
import com.fongmi.android.tv.setting.PlayerSetting;
import com.fongmi.android.tv.ui.custom.CustomSeekView;
import com.fongmi.android.tv.utils.PushParser;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.Rule;
import org.junit.rules.TestName;
import org.junit.runner.RunWith;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import fi.iki.elonen.NanoHTTPD;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

@RunWith(AndroidJUnit4.class)
public class SeekProgressDeviceTest {
    private final Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
    @Rule public final TestName testName = new TestName();
    private GatedMediaServer server;
    private VideoActivity activity;
    private CustomSeekView seek;
    private View progress;
    private boolean settingsSaved;
    private int originalPlayer;
    private int originalBackground;
    private boolean originalAutoPlay;

    @Before public void launchLocalVideo() throws Exception {
        Context context = instrumentation.getTargetContext();
        String pkg = context.getPackageName();
        assertTrue("Refusing non-isolated target: " + pkg,
                pkg.equals("com.silent.android.webhtv.c47phone")
                        || pkg.equals("com.silent.android.webhtv.c47tv"));
        File file = new File(context.getCacheDir(), "c47-seek.mp4");
        assertTrue("Push a seekable >=30s MP4 to " + file, file.isFile() && file.length() > 0);
        originalPlayer = PlayerSetting.getPlayer();
        originalBackground = PlayerSetting.getBackground();
        originalAutoPlay = PlayerSetting.isAutoPlay();
        settingsSaved = true;
        main(() -> {
            PlayerSetting.putPlayer(PlayerSetting.EXO);
            PlayerSetting.putAutoPlay(true);
            PlayerSetting.putBackground(0);
        });
        boolean slowSeek = testName.getMethodName().equals("slowSeekShowsAfterDelayAndHidesImmediatelyAtReady");
        String source = "file://" + file.getAbsolutePath();
        if (slowSeek) {
            server = new GatedMediaServer(file);
            server.start(NanoHTTPD.SOCKET_READ_TIMEOUT, true);
            source = "http://127.0.0.1:" + server.getListeningPort() + "/c47-seek.mp4";
        }
        PushParser.Parsed push = PushParser.of(source, "C47 seek fixture");
        Intent intent = new Intent(context, VideoActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra("key", SiteApi.PUSH).putExtra("id", push.getId())
                .putExtra("name", push.getName());
        Instrumentation.ActivityMonitor monitor = instrumentation.addMonitor(
                VideoActivity.class.getName(), null, false);
        try {
            main(() -> context.startActivity(intent));
            activity = (VideoActivity) monitor.waitForActivityWithTimeout(15_000);
            assertNotNull("Real VideoActivity did not launch for " + pkg, activity);
        } finally {
            instrumentation.removeMonitor(monitor);
        }
        main(() -> {
            seek = activity.getSeekView();
            progress = activity.findViewById(R.id.progress);
            assertNotNull("VideoActivity seek view", seek);
            assertNotNull("VideoActivity progress ROOT", progress);
        });
        await("local fixture READY and playing", 30_000, () -> activity.controller() != null
                && activity.controller().getPlaybackState() == Player.STATE_READY
                && activity.controller().isPlaying()
                && activity.controller().getDuration() >= 30_000);
        if (!slowSeek) await("buffer contains all test targets", 20_000,
                () -> activity.controller().getBufferedPosition() >= 20_000);
        await("startup overlay hidden", 5_000, () -> progress.getVisibility() != View.VISIBLE);
    }

    @After public void cleanup() {
        if (server != null) { server.release.countDown(); server.stop(); }
        if (activity != null) {
            main(() -> { if (!activity.isDestroyed()) activity.finish(); });
            await("activity destroyed during cleanup", 10_000, () -> activity.isDestroyed());
        }
        if (settingsSaved) main(() -> {
            PlayerSetting.putPlayer(originalPlayer);
            PlayerSetting.putBackground(originalBackground);
            PlayerSetting.putAutoPlay(originalAutoPlay);
        });
    }

    @Test public void fastBufferedScrubDoesNotFlashSpinner() {
        scrub(5_000);
        assertHiddenFor(600);
        awaitSettledAt(5_000);
    }

    @Test public void rapidScrubsSettleAtLatestTarget() {
        main(() -> {
            seek.onScrubStop(null, 5_000, false);
            seek.onScrubStop(null, 10_000, false);
            seek.onScrubStop(null, 15_000, false);
        });
        awaitSettledAt(15_000);
        assertHiddenFor(600);
    }

    @Test public void pauseAfterScrubDoesNotLeavePendingSpinner() {
        main(() -> {
            seek.onScrubStop(null, 10_000, false);
            activity.controller().pause();
        });
        await("paused seek settled", 5_000, () -> !activity.controller().getPlayWhenReady()
                && activity.controller().getPlaybackState() == Player.STATE_READY
                && activity.canHideSeekProgress()
                && progress.getVisibility() != View.VISIBLE);
        long pausedPosition = onMain(() -> activity.controller().getCurrentPosition());
        assertHiddenFor(600);
        main(() -> {
            assertFalse("scrub completion must not resume after explicit pause", activity.controller().getPlayWhenReady());
            assertTrue("paused position moved: " + diagnostics(),
                    Math.abs(activity.controller().getCurrentPosition() - pausedPosition) < 250);
        });
    }

    @Test public void pageExitCancelsPendingSeekAndDelayedShow() {
        main(() -> {
            seek.onScrubStop(null, 15_000, false);
            activity.finish();
        });
        await("page destroyed", 10_000, () -> activity.isDestroyed());
        assertHiddenFor(600);
        main(() -> assertTrue("destroy must cancel pending seek", activity.canHideSeekProgress()));
    }

    @Test public void slowSeekShowsAfterDelayAndHidesImmediatelyAtReady() throws Exception {
        assertNotNull("gated HTTP fixture", server);
        Player controller = onMain(() -> activity.controller());
        long target = onMain(() -> controller.getDuration() - 5_000);
        main(() -> assertTrue("target must be beyond real buffered data: " + diagnostics(),
                controller.getBufferedPosition() + 2_000 < target));
        AtomicLong readyAt = new AtomicLong();
        Player.Listener listener = new Player.Listener() {
            @Override public void onPlaybackStateChanged(int state) {
                if (state == Player.STATE_READY) readyAt.compareAndSet(0, SystemClock.elapsedRealtime());
            }
        };
        main(() -> controller.addListener(listener));
        try {
            long[] dispatchedAt = {0};
            main(() -> {
                dispatchedAt[0] = SystemClock.elapsedRealtime();
                seek.onScrubStop(null, target, false);
                assertNotEquals("slow seek must not show synchronously", View.VISIBLE, progress.getVisibility());
            });
            long started = dispatchedAt[0];
            assertHiddenFor(150);
            await("same controller enters real BUFFERING", 3_000,
                    () -> activity.controller() == controller && controller.getPlaybackState() == Player.STATE_BUFFERING);
            assertTrue("HTTP body must actually block at gate", server.blocked.await(3, TimeUnit.SECONDS));
            long[] shownAt = {0};
            await("delayed spinner visible while body gated", 3_000, () -> {
                assertSame("controller identity changed", controller, activity.controller());
                assertEquals("must remain BUFFERING until release", Player.STATE_BUFFERING, controller.getPlaybackState());
                if (progress.getVisibility() != View.VISIBLE) return false;
                shownAt[0] = SystemClock.elapsedRealtime();
                return true;
            });
            assertTrue("spinner appeared before 200ms delay: " + (shownAt[0] - started), shownAt[0] - started >= 190);
            main(() -> assertFalse("buffering seek remains pending", activity.canHideSeekProgress()));
            server.release.countDown();
            await("same controller READY after gate release", 10_000,
                    () -> activity.controller() == controller && readyAt.get() > 0
                            && controller.getPlaybackState() == Player.STATE_READY);
            await("READY hides spinner without minimum-visible hold", 300,
                    () -> progress.getVisibility() != View.VISIBLE && activity.canHideSeekProgress());
            long hiddenAt = SystemClock.elapsedRealtime();
            assertTrue("READY-to-hidden took " + (hiddenAt - readyAt.get()) + "ms: " + onMain(this::diagnostics),
                    hiddenAt - readyAt.get() < 300);
            assertTrue("test did not distinguish a 1200ms minimum-visible hold; show-to-hide="
                    + (hiddenAt - shownAt[0]), hiddenAt - shownAt[0] < 1_000);
        } finally {
            server.release.countDown();
            main(() -> controller.removeListener(listener));
        }
    }

    private static final class GatedMediaServer extends NanoHTTPD {
        final CountDownLatch release = new CountDownLatch(1);
        final CountDownLatch blocked = new CountDownLatch(1);
        private final File file;
        private final long gateOffset;

        GatedMediaServer(File file) {
            super("127.0.0.1", 0);
            this.file = file;
            gateOffset = file.length() / 3;
        }

        @Override public Response serve(IHTTPSession request) {
            try {
                long length = file.length();
                long first = 0;
                long last = length - 1;
                String range = request.getHeaders().get("range");
                if (range != null) {
                    if (!range.startsWith("bytes=") || range.contains(",")) throw new IOException("unsupported range " + range);
                    String[] bounds = range.substring(6).split("-", -1);
                    first = bounds[0].isEmpty() ? Math.max(0, length - Long.parseLong(bounds[1])) : Long.parseLong(bounds[0]);
                    if (!bounds[0].isEmpty() && !bounds[1].isEmpty()) last = Math.min(last, Long.parseLong(bounds[1]));
                }
                if (first < 0 || first > last) return newFixedLengthResponse(Response.Status.RANGE_NOT_SATISFIABLE, MIME_PLAINTEXT, "invalid range");
                final RandomAccessFile input = new RandomAccessFile(file, "r");
                input.seek(first);
                final long end = last + 1;
                InputStream body = new InputStream() {
                    @Override public int read() throws IOException {
                        byte[] single = new byte[1];
                        return read(single, 0, 1) < 0 ? -1 : single[0] & 255;
                    }
                    @Override public int read(byte[] bytes, int offset, int count) throws IOException {
                        if (count == 0) return 0;
                        long position = input.getFilePointer();
                        if (position >= end) return -1;
                        if (position >= gateOffset && release.getCount() > 0) {
                            blocked.countDown();
                            try {
                                if (!release.await(40, TimeUnit.SECONDS)) throw new IOException("media gate timeout");
                            } catch (InterruptedException e) {
                                Thread.currentThread().interrupt();
                                throw new IOException("media gate interrupted", e);
                            }
                        }
                        long available = end - position;
                        if (release.getCount() > 0 && position < gateOffset) available = Math.min(available, gateOffset - position);
                        return input.read(bytes, offset, (int) Math.min(count, available));
                    }
                    @Override public void close() throws IOException { input.close(); }
                };
                Response response = newFixedLengthResponse(range == null ? Response.Status.OK : Response.Status.PARTIAL_CONTENT,
                        "video/mp4", body, last - first + 1);
                response.addHeader("Accept-Ranges", "bytes");
                response.addHeader("Cache-Control", "no-store");
                if (range != null) response.addHeader("Content-Range", "bytes " + first + "-" + last + "/" + length);
                return response;
            } catch (IOException | RuntimeException error) {
                return newFixedLengthResponse(Response.Status.INTERNAL_ERROR, MIME_PLAINTEXT, error.toString());
            }
        }
    }

    private void scrub(long position) {
        main(() -> {
            seek.onScrubStop(null, position, false);
            assertNotEquals("spinner must not show synchronously", View.VISIBLE, progress.getVisibility());
        });
    }

    private void awaitSettledAt(long position) {
        await("seek settled near " + position, 5_000, () -> activity.canHideSeekProgress()
                && activity.controller().getPlaybackState() == Player.STATE_READY
                && Math.abs(activity.controller().getCurrentPosition() - position) < 2_000
                && progress.getVisibility() != View.VISIBLE);
    }

    private void assertHiddenFor(long durationMs) {
        long end = SystemClock.elapsedRealtime() + durationMs;
        do {
            main(() -> assertNotEquals("unexpected progress root visibility: " + diagnostics(),
                    View.VISIBLE, progress.getVisibility()));
            SystemClock.sleep(16);
        } while (SystemClock.elapsedRealtime() < end);
    }

    private void await(String label, long timeoutMs, BooleanSupplier condition) {
        long deadline = SystemClock.elapsedRealtime() + timeoutMs;
        do {
            if (onMain(condition::getAsBoolean)) return;
            SystemClock.sleep(20);
        } while (SystemClock.elapsedRealtime() < deadline);
        fail(label + ": " + onMain(this::diagnostics));
    }

    private String diagnostics() {
        if (activity == null) return "activity=null";
        Player player = activity.controller();
        return "destroyed=" + activity.isDestroyed() + " pending=" + !activity.canHideSeekProgress()
                + " progress=" + (progress == null ? "null" : progress.getVisibility())
                + (player == null ? " controller=null" : " state=" + player.getPlaybackState()
                + " position=" + player.getCurrentPosition() + " buffered=" + player.getBufferedPosition()
                + " duration=" + player.getDuration() + " playWhenReady=" + player.getPlayWhenReady()
                + " error=" + player.getPlayerError());
    }

    private void main(Runnable action) { instrumentation.runOnMainSync(action); }

    private <T> T onMain(Supplier<T> action) {
        AtomicReference<T> result = new AtomicReference<>();
        main(() -> result.set(action.get()));
        return result.get();
    }
}
