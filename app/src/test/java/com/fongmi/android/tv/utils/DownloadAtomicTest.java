package com.fongmi.android.tv.utils;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.InterruptedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AccessDeniedException;
import java.nio.file.Files;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okio.Buffer;

public class DownloadAtomicTest {

    @Rule
    public TemporaryFolder temp = new TemporaryFolder();

    @Test
    public void failedDownloadPreservesExistingTargetFile() throws Exception {
        File target = new File(temp.getRoot(), "spider.jar");
        Files.write(target.toPath(), "existing-good-jar".getBytes(StandardCharsets.UTF_8));

        try (MockWebServer server = new MockWebServer()) {
            server.enqueue(new MockResponse().setResponseCode(500).setBody("error"));
            server.start();

            boolean threw = false;
            try {
                Download.create(server.url("/spider.jar").toString(), target).get();
            } catch (RuntimeException expected) {
                threw = true;
            }
            assertTrue("Download failure should throw", threw);
            assertTrue("Existing cached file must survive failed refresh", target.exists());
            assertEquals("existing-good-jar", Files.readString(target.toPath(), StandardCharsets.UTF_8));
        }
    }

    @Test
    public void canceledSynchronousDownloadThrowsAndPreservesExistingFile() throws Exception {
        File target = new File(temp.getRoot(), "wall.jpg");
        Files.write(target.toPath(), "old-wallpaper".getBytes(StandardCharsets.UTF_8));

        try (MockWebServer server = new MockWebServer()) {
            // Throttle response so cancel() happens mid-download
            byte[] chunk = new byte[64 * 1024];
            Buffer body = new Buffer().write(chunk);
            server.enqueue(new MockResponse().setResponseCode(200).setBody(body).throttleBody(1024, 500, TimeUnit.MILLISECONDS));
            server.start();

            Download download = Download.create(server.url("/wall.jpg").toString(), target).tag("wall-cancel-test");
            ExecutorService pool = Executors.newSingleThreadExecutor();
            CountDownLatch started = new CountDownLatch(1);
            AtomicReference<Throwable> thrown = new AtomicReference<>();
            try {
                Future<?> f = pool.submit(() -> {
                    started.countDown();
                    try {
                        download.get();
                    } catch (Throwable t) {
                        thrown.set(t);
                    }
                });
                assertTrue(started.await(2, TimeUnit.SECONDS));
                Thread.sleep(150);
                download.cancel();
                f.get(5, TimeUnit.SECONDS);

                assertTrue("Canceled Download.get() must throw instead of silently returning old file", thrown.get() instanceof RuntimeException);
                assertTrue("Cancel cause should be InterruptedIOException", thrown.get().getCause() instanceof InterruptedIOException);
                assertEquals("Existing file must remain intact on cancel", "old-wallpaper", Files.readString(target.toPath(), StandardCharsets.UTF_8));
            } finally {
                pool.shutdownNow();
            }
        }
    }

    @Test
    public void moveAtomicallyReplacesReadOnlyTargetOnWindowsAndNeverMutatesReadOnlyOnPosixPolicy() throws Exception {
        assertTrue(Download.isWindowsOs("Windows 11"));
        assertFalse(Download.isWindowsOs("Linux"));
        assertFalse(Download.isWindowsOs("Android"));
        assertFalse(Download.isWindowsOs("Darwin"));
        assertFalse(Download.isWindowsOs(null));

        File target = new File(temp.getRoot(), "readonly.jar");
        Files.write(target.toPath(), "v1".getBytes(StandardCharsets.UTF_8));
        assertTrue(target.setReadOnly());

        File source = new File(temp.getRoot(), "readonly.jar.tmp");
        Files.write(source.toPath(), "v2".getBytes(StandardCharsets.UTF_8));

        if (Download.isWindowsOs()) {
            // When Windows read-only fallback is disabled (Linux/Android policy), AccessDeniedException is rethrown
            // without ever mutating the read-only target inode to writable.
            boolean denied = false;
            try {
                Download.moveAtomically(source, target, false);
            } catch (AccessDeniedException expected) {
                denied = true;
            }
            assertTrue("Non-Windows policy must rethrow AccessDeniedException without setWritable(true)", denied);
            assertFalse("Read-only target must stay non-writable when fallback is disabled", target.canWrite());
            assertEquals("v1", Files.readString(target.toPath(), StandardCharsets.UTF_8));
        }

        Download.moveAtomically(source, target);
        assertEquals("v2", Files.readString(target.toPath(), StandardCharsets.UTF_8));
    }

    @Test
    public void threadInterruptDuringSynchronousDownloadSingleWrapsInterruptedIOException() throws Exception {
        File target = new File(temp.getRoot(), "wall_interrupt.jpg");
        Files.write(target.toPath(), "old-wallpaper".getBytes(StandardCharsets.UTF_8));

        try (MockWebServer server = new MockWebServer()) {
            byte[] chunk = new byte[64 * 1024];
            Buffer body = new Buffer().write(chunk);
            server.enqueue(new MockResponse().setResponseCode(200).setBody(body).throttleBody(1024, 500, TimeUnit.MILLISECONDS));
            server.start();

            ExecutorService pool = Executors.newSingleThreadExecutor();
            CountDownLatch started = new CountDownLatch(1);
            CountDownLatch done = new CountDownLatch(1);
            AtomicReference<Throwable> thrown = new AtomicReference<>();
            try {
                Future<?> f = pool.submit(() -> {
                    started.countDown();
                    try {
                        // Mirror WallConfig.checkUrl: caller does not keep Download reference, cancels via Future.cancel(true).
                        Download.create(server.url("/wall.jpg").toString(), target).tag("wall-interrupt-test").get();
                    } catch (Throwable t) {
                        thrown.set(t);
                    } finally {
                        done.countDown();
                    }
                });
                assertTrue(started.await(2, TimeUnit.SECONDS));
                Thread.sleep(150);
                f.cancel(true);
                assertTrue(done.await(5, TimeUnit.SECONDS));

                assertTrue("Interrupted Download.get() must throw RuntimeException", thrown.get() instanceof RuntimeException);
                assertTrue("Direct cause must be InterruptedIOException (no double-wrap)", thrown.get().getCause() instanceof InterruptedIOException);
                assertEquals("Existing file must remain intact on interrupt", "old-wallpaper", Files.readString(target.toPath(), StandardCharsets.UTF_8));
            } finally {
                pool.shutdownNow();
            }
        }
    }
}
