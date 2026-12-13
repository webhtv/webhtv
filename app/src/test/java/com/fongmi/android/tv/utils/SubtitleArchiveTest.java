package com.fongmi.android.tv.utils;

import com.github.catvod.Init;
import com.github.catvod.utils.Path;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import mockwebserver3.MockResponse;
import mockwebserver3.MockWebServer;
import okhttp3.OkHttpClient;
import okhttp3.Request;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = SubtitleArchiveTest.TestApp.class)
public class SubtitleArchiveTest {

    public static class TestApp extends android.app.Application {
        @Override public void onCreate() { Init.set(this); }
    }

    @Test
    public void repairsTruncatedUtf16AssHeaderOnlyForManagedAssDownloads() throws Exception {
        String damaged = "ipt Info]\r\n; This is an Advanced Sub Station Alpha v4+ script.\r\n"
                + "[V4+ Styles]\r\n[Events]\r\nDialogue: 0,0:00:01.00,0:00:02.00,Default,,0,0,0,,ABC";
        String fixed = "\uFEFF[Scr" + damaged;
        assertArrayEquals(fixed.getBytes(StandardCharsets.UTF_16LE), downloadSubtitle("demo.ass", damaged));
        assertArrayEquals(damaged.getBytes(StandardCharsets.UTF_16LE), downloadSubtitle("demo.srt", damaged));
        assertArrayEquals(fixed.getBytes(StandardCharsets.UTF_16LE), downloadSubtitle("demo.ass", fixed));
        String unrelated = "ipt Info]\r\nnot an ASS subtitle";
        assertArrayEquals(unrelated.getBytes(StandardCharsets.UTF_16LE), downloadSubtitle("demo.ass", unrelated));
    }

    private byte[] downloadSubtitle(String name, String text) throws Exception {
        byte[] bytes = text.getBytes(StandardCharsets.UTF_16LE);
        OkHttpClient client = new OkHttpClient.Builder().addInterceptor(chain -> new okhttp3.Response.Builder()
                .request(chain.request()).protocol(okhttp3.Protocol.HTTP_1_1).code(200).message("OK")
                .header("Content-Length", String.valueOf(bytes.length))
                .body(okhttp3.ResponseBody.create(bytes, null)).build()).build();
        Request request = new Request.Builder().url("https://fixture.test/" + name).build();
        File file = SubtitleArchive.createDownload(name, request).executeBlocking(client);
        return Files.readAllBytes(file.toPath());
    }

    @Test
    public void customDownloadPreservesUnrelatedSiblings() throws Exception {
        File directory = Files.createTempDirectory("custom-download").toFile();
        File sibling = largeSibling(directory);
        try (MockWebServer server = new MockWebServer()) {
            server.enqueue(new MockResponse.Builder().body("captions").build());
            server.start();
            Request request = new Request.Builder().url(server.url("/caption.srt")).build();
            SubtitleArchive.createDownload(request, new File(directory, "target.srt"), 128).executeBlocking(new OkHttpClient());
            assertTrue(sibling.isFile());
        }
    }

    @Test
    public void customUnzipPreservesUnrelatedSiblings() throws Exception {
        File directory = Files.createTempDirectory("custom-zip").toFile();
        File sibling = largeSibling(directory);
        File archive = writeZip(directory, Map.of("caption.srt", "one"));
        SubtitleArchive.unzip(archive, new File(directory, "out"), () -> false);
        assertTrue(sibling.isFile());
        assertTrue(archive.isFile());
    }

    private static File largeSibling(File directory) throws IOException {
        File file = new File(directory, "unrelated.bin");
        try (var data = new java.io.RandomAccessFile(file, "rw")) {
            data.setLength(SubtitleArchive.MAX_CACHE_BYTES + 1);
        }
        return file;
    }

    @Test
    public void pruneTreatsVersionsOfTheSameUrlAsSeparateEntries() throws Exception {
        File work = Files.createTempDirectory("subtitle-versions").toFile();
        File root = new File(work, "subtitle");
        File url = new File(root, "same-url");
        File old = SubtitleArchive.unzip(writeZip(work, Map.of("a.vtt", "one")), url, null).get(0);
        File current = SubtitleArchive.unzip(writeZip(work, Map.of("a.vtt", "two")), url, null).get(0);
        SubtitleArchive.pruneCache(root.toPath(), current.toPath(), 1);
        assertTrue(current.isFile());
        assertFalse(old.getParentFile().exists());
    }

    @Test
    public void retainedSubtitleProtectsItsVersionUntilLastRelease() throws Exception {
        var root = Files.createDirectories(Path.cache("subtitle/").toPath());
        var version = Files.createDirectories(root.resolve("url/hash/nested"));
        File pinned = Files.writeString(version.resolve("pinned.vtt"), "one").toFile();
        File sibling = Files.writeString(version.resolve("sibling.srt"), "two").toFile();
        SubtitleArchive.retain(pinned);
        SubtitleArchive.retain(pinned);
        SubtitleArchive.release(pinned);
        try {
            SubtitleArchive.pruneCache(root, null, 0);
            assertTrue(pinned.isFile());
            assertTrue(sibling.isFile());
        } finally {
            SubtitleArchive.release(pinned);
        }
        SubtitleArchive.pruneCache(root, null, 0);
        assertFalse(pinned.exists());
    }


    @Test
    public void staleStagingCleanupRespectsPinsAndCurrentWork() throws IOException {
        var root = Files.createDirectories(Path.cache("subtitle/").toPath());
        var staged = Files.createDirectories(root.resolve("url/extract-old"));
        File pinned = Files.writeString(staged.resolve("a.srt"), "one").toFile();
        assertTrue(staged.toFile().setLastModified(1000));
        var live = Files.createDirectories(root.resolve("url/extract-active"));
        SubtitleArchive.retain(pinned);
        try {
            SubtitleArchive.pruneCache(root, null, 0);
            assertTrue(pinned.exists());
        } finally {
            SubtitleArchive.release(pinned);
        }
        SubtitleArchive.pruneCache(root, null, 0);
        assertFalse(Files.exists(staged));
        assertTrue(Files.exists(live));
    }

    @Test
    public void customPathCannotBePinned() throws IOException {
        var root = Files.createTempDirectory("outside-cache");
        File outside = Files.writeString(root.resolve("a.srt"), "one").toFile();
        SubtitleArchive.retain(outside);
        try {
            SubtitleArchive.pruneCache(root, null, 0);
            assertFalse(outside.exists());
        } finally {
            SubtitleArchive.release(outside);
        }
    }

    @Test
    public void managedUnzipCanEvictAnOlderVersionOfTheSameUrl() throws Exception {
        File work = Files.createTempDirectory("managed-versions").toFile();
        String url = "https://fixture.test/sub.zip";
        File old = SubtitleArchive.unzip(writeZip(work, Map.of("a.srt", "old")), url, null).get(0);
        largeSibling(old.getParentFile());
        File current = SubtitleArchive.unzip(writeZip(work, Map.of("a.srt", "current")), url, null).get(0);
        assertEquals("current", Files.readString(current.toPath()));
        assertFalse(old.exists());
    }

    @Test
    public void downloadWritesResponseToTargetFile() throws Exception {
        MockWebServer server = new MockWebServer();
        server.enqueue(new MockResponse.Builder().body("WEBVTT\n").build());
        server.start();
        OkHttpClient client = new OkHttpClient();
        File cache = Files.createTempDirectory("subtitle-cache").resolve("remote.vtt").toFile();
        try {
            File result = SubtitleArchive.createDownload(new Request.Builder().url(server.url("/remote.vtt")).build(), cache, 128)
                    .executeBlocking(client);
            assertEquals(cache, result);
            assertArrayEquals("WEBVTT\n".getBytes(StandardCharsets.UTF_8), Files.readAllBytes(cache.toPath()));
            assertEquals("/remote.vtt", server.takeRequest().getTarget());
        } finally {
            server.close();
        }
    }

    @Test
    public void failedAndOversizedDownloadsPreserveExistingCacheFile() throws Exception {
        MockWebServer server = new MockWebServer();
        server.enqueue(new MockResponse.Builder().code(503).build());
        server.enqueue(new MockResponse.Builder().body("too large").build());
        server.start();
        OkHttpClient client = new OkHttpClient();
        File directory = Files.createTempDirectory("subtitle-download").toFile();
        File cache = new File(directory, "cached.srt");
        Files.writeString(cache.toPath(), "existing");
        try {
            assertDownloadFails(server, client, cache, 32);
            assertArrayEquals("existing".getBytes(StandardCharsets.UTF_8), Files.readAllBytes(cache.toPath()));
            assertDownloadFails(server, client, cache, 3);
            assertArrayEquals("existing".getBytes(StandardCharsets.UTF_8), Files.readAllBytes(cache.toPath()));
            try (var files = Files.list(directory.toPath())) {
                assertEquals(List.of(cache.toPath()), files.toList());
            }
        } finally {
            server.close();
        }
    }

    @Test
    public void unzipExtractsMultipleSubtitlesAndReusesCachedExtraction() throws Exception {
        File work = Files.createTempDirectory("subtitle-zip").toFile();
        File archive = writeZip(work, Map.of("nested/episode.srt", "one", "second.VTT", "two", "readme.txt", "skip"));
        File destination = new File(work, "cache");
        List<File> first = SubtitleArchive.unzip(archive, destination, () -> false);
        List<File> second = SubtitleArchive.unzip(archive, destination, () -> false);
        assertEquals(List.of("episode.srt", "second.VTT"), first.stream().map(File::getName).toList());
        assertEquals(first, second);
        assertEquals("one", Files.readString(first.get(0).toPath()));
        assertEquals("two", Files.readString(first.get(1).toPath()));
    }

    @Test
    public void unzipSkipsEntriesOutsideExtractionRoot() throws Exception {
        File work = Files.createTempDirectory("subtitle-zip-safe").toFile();
        File archive = writeZip(work, Map.of("../escape.srt", "outside", "safe.srt", "inside"));
        File destination = new File(work, "cache");
        List<File> extracted = SubtitleArchive.unzip(archive, destination, () -> false);
        assertEquals(1, extracted.size());
        assertEquals("safe.srt", extracted.get(0).getName());
        assertFalse(new File(work, "escape.srt").exists());
    }

    @Test
    public void unzipEnforcesEntryAndExpandedByteLimitsAndCleansStaging() throws Exception {
        File work = Files.createTempDirectory("subtitle-zip-limits").toFile();
        File entryArchive = writeZip(work, Map.of("one.srt", "1", "two.srt", "2"));
        File entryDestination = new File(work, "entry-cache");
        assertUnzipFails(entryArchive, entryDestination, 1, 100, () -> false);
        assertDirectoryEmpty(entryDestination);
        File sizeArchive = writeZip(work, Map.of("one.srt", "1234"));
        File sizeDestination = new File(work, "size-cache");
        assertUnzipFails(sizeArchive, sizeDestination, 10, 3, () -> false);
        assertDirectoryEmpty(sizeDestination);
    }

    @Test
    public void unzipCancellationLeavesNoStagingFiles() throws Exception {
        File work = Files.createTempDirectory("subtitle-zip-cancel").toFile();
        File archive = writeZip(work, Map.of("one.srt", "subtitle"));
        File destination = new File(work, "cache");
        AtomicInteger checks = new AtomicInteger();
        try {
            SubtitleArchive.unzip(archive, destination, 10, 100, () -> checks.incrementAndGet() > 1);
            fail("Expected cancellation");
        } catch (InterruptedIOException expected) {
            assertEquals("Canceled", expected.getMessage());
        }
        assertTrue(checks.get() > 1);
        assertDirectoryEmpty(destination);
    }

    private static void assertDownloadFails(MockWebServer server, OkHttpClient client, File target, long maxBytes) throws Exception {
        try {
            SubtitleArchive.createDownload(new Request.Builder().url(server.url("/file.srt")).build(), target, maxBytes)
                    .executeBlocking(client);
            fail("Expected download failure");
        } catch (IOException expected) {
            assertTrue(expected.getMessage() != null);
        }
    }

    private static void assertUnzipFails(File archive, File destination, int maxEntries, long maxBytes, java.util.function.BooleanSupplier canceled) throws Exception {
        try {
            SubtitleArchive.unzip(archive, destination, maxEntries, maxBytes, canceled);
            fail("Expected archive rejection");
        } catch (IOException expected) {
            assertTrue(expected.getMessage() != null);
        }
    }

    private static void assertDirectoryEmpty(File directory) throws IOException {
        assertTrue(directory.isDirectory());
        try (var files = Files.list(directory.toPath())) {
            assertEquals(0, files.count());
        }
    }

    private static File writeZip(File directory, Map<String, String> entries) throws IOException {
        File archive = new File(directory, "fixture-" + System.nanoTime() + ".zip");
        try (ZipOutputStream output = new ZipOutputStream(Files.newOutputStream(archive.toPath()))) {
            for (Map.Entry<String, String> entry : entries.entrySet()) {
                output.putNextEntry(new ZipEntry(entry.getKey()));
                output.write(entry.getValue().getBytes(StandardCharsets.UTF_8));
                output.closeEntry();
            }
        }
        return archive;
    }

    @Test
    public void pruneCacheEvictsOldestEntriesAndPreservesActiveTarget() throws Exception {
        File cacheRoot = Files.createTempDirectory("subtitle-prune").toFile();
        File oldest = new File(cacheRoot, "oldest.srt");
        File middle = new File(cacheRoot, "middle.srt");
        File keep = new File(cacheRoot, "keep.srt");
        java.nio.file.Files.write(oldest.toPath(), new byte[4096]);
        java.nio.file.Files.write(middle.toPath(), new byte[4096]);
        java.nio.file.Files.write(keep.toPath(), new byte[4096]);
        oldest.setLastModified(1_000L);
        middle.setLastModified(2_000L);
        keep.setLastModified(3_000L);
        SubtitleArchive.pruneCache(cacheRoot.toPath(), keep.toPath(), 8192L);
        org.junit.Assert.assertFalse(oldest.exists());
        org.junit.Assert.assertTrue(middle.exists());
        org.junit.Assert.assertTrue(keep.exists());
    }
}
