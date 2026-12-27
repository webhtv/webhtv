package com.fongmi.android.tv.api.loader;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import com.github.catvod.Proxy;
import com.github.catvod.crawler.Spider;
import com.github.catvod.crawler.SpiderNull;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

import dalvik.system.DexClassLoader;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;

public class JarLoaderCacheTest {

    @Rule
    public TemporaryFolder temp = new TemporaryFolder();

    private static byte[] makeJarBytes(String payload) throws Exception {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (ZipOutputStream zos = new ZipOutputStream(baos)) {
            zos.putNextEntry(new ZipEntry("classes.dex"));
            zos.write(payload.getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
        }
        return baos.toByteArray();
    }

    private static byte[] makeStoredJarBytes(String payload) throws Exception {
        byte[] raw = payload.getBytes(StandardCharsets.UTF_8);
        CRC32 crc = new CRC32();
        crc.update(raw);
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (ZipOutputStream zos = new ZipOutputStream(baos)) {
            ZipEntry entry = new ZipEntry("classes.dex");
            entry.setMethod(ZipEntry.STORED);
            entry.setSize(raw.length);
            entry.setCompressedSize(raw.length);
            entry.setCrc(crc.getValue());
            zos.putNextEntry(entry);
            zos.write(raw);
            zos.closeEntry();
        }
        return baos.toByteArray();
    }

    private static byte[] corruptPayloadKeepCentralCrc(byte[] storedZip, String originalPayload) {
        byte[] needle = originalPayload.getBytes(StandardCharsets.UTF_8);
        byte[] mutated = Arrays.copyOf(storedZip, storedZip.length);
        for (int i = 0; i <= mutated.length - needle.length; i++) {
            boolean match = true;
            for (int j = 0; j < needle.length; j++) {
                if (mutated[i + j] != needle[j]) {
                    match = false;
                    break;
                }
            }
            if (match) {
                mutated[i] = (byte) (mutated[i] ^ 0x5A);
                return mutated;
            }
        }
        throw new IllegalStateException("Payload bytes not found in STORED zip");
    }

    private File writeBytes(File file, byte[] bytes) throws Exception {
        try (FileOutputStream fos = new FileOutputStream(file)) {
            fos.write(bytes);
        }
        return file;
    }

    private static final String LOCAL_JAR = "http://127.0.0.1:9979/file/Download/custom_spider.jar";

    private File resolveWithGateway(String spec, File cached, JarLoader.JarDownloader downloader) {
        int originalPort = Proxy.getPort();
        try {
            Proxy.set(9979);
            return JarLoader.parseAndResolveHttpJar(spec, cached, System.currentTimeMillis(),
                    u -> "", downloader, Runnable::run);
        } finally {
            Proxy.set(originalPort);
        }
    }

    @Test
    public void localGatewayDeletionDoesNotLoadFreshCache() throws Exception {
        File cached = writeBytes(temp.newFile("spider.jar"), makeJarBytes("old"));

        File resolved = resolveWithGateway(LOCAL_JAR, cached, (url, target) -> { throw new IOException("HTTP 404"); });

        assertNull("Deleted local JAR must not resolve to the cached copy", resolved);
    }

    @Test
    public void localGatewayReplacementLoadsNewBytesOnFirstReload() throws Exception {
        File cached = writeBytes(temp.newFile("spider.jar"), makeStoredJarBytes("v1"));
        assertTrue(cached.setReadOnly());
        byte[] updated = makeStoredJarBytes("v2");

        File resolved = resolveWithGateway(LOCAL_JAR, cached, (url, target) -> writeBytes(target, updated));

        assertNotNull(resolved);
        assertArrayEquals(updated, Files.readAllBytes(resolved.toPath()));
    }

    @Test
    public void localGatewayCorruptReplacementCannotFallBackToStagedJar() throws Exception {
        byte[] old = makeJarBytes("old");
        File cached = writeBytes(temp.newFile("spider.jar"), old);
        writeBytes(temp.newFile("spider.jar.next"), makeJarBytes("staged"));

        File resolved = resolveWithGateway(LOCAL_JAR, cached, (url, target) -> writeBytes(target, new byte[8]));

        assertNull(resolved);
        assertArrayEquals(old, Files.readAllBytes(cached.toPath()));
    }

    @Test
    public void localGatewayMustCheckPinAgainstSourceEvenWhenCacheMatches() throws Exception {
        byte[] old = makeJarBytes("old");
        File cached = writeBytes(temp.newFile("spider.jar"), old);
        String pinned = LOCAL_JAR + ";md5;" + JarLoader.md5Hex(cached);

        File resolved = resolveWithGateway(pinned, cached, (url, target) -> writeBytes(target, makeJarBytes("new")));

        assertNull(resolved);
        assertArrayEquals(old, Files.readAllBytes(cached.toPath()));
    }

    @Test
    public void onlyActiveFileGatewayBypassesFreshHttpCache() throws Exception {
        File cached = writeBytes(temp.newFile("spider.jar"), makeJarBytes("cached"));
        for (String url : List.of("http://127.0.0.1:9978/file/spider.jar", "http://127.0.0.1:9979/assets/spider.jar",
                "https://example.com/file/spider.jar")) {
            assertEquals(url, cached, resolveWithGateway(url, cached, (u, target) -> { throw new IOException(); }));
        }
    }

    @Test
    public void freshCacheUnder12hWithChangedExplicitMd5DownloadsAndReplaces() throws Exception {
        byte[] oldJar = makeJarBytes("spider-v1");
        byte[] newJar = makeJarBytes("spider-v2");
        File cached = writeBytes(new File(temp.getRoot(), "spider.jar"), oldJar);
        assertTrue(cached.setReadOnly());
        long now = System.currentTimeMillis();
        cached.setLastModified(now - 1_000L); // < 12h old

        File refNew = writeBytes(new File(temp.getRoot(), "ref_v2.jar"), newJar);
        String newMd5 = JarLoader.md5Hex(refNew);
        AtomicInteger downloads = new AtomicInteger(0);
        AtomicInteger bgRuns = new AtomicInteger(0);

        File resolved = JarLoader.parseAndResolveHttpJar(
                "https://example.com/spider.jar;md5;" + newMd5,
                cached,
                now,
                u -> "",
                (url, target) -> {
                    downloads.incrementAndGet();
                    return writeBytes(target, newJar);
                },
                r -> {
                    bgRuns.incrementAndGet();
                    r.run();
                }
        );

        assertNotNull(resolved);
        assertEquals(1, downloads.get());
        assertEquals(0, bgRuns.get());
        assertEquals(newMd5, JarLoader.md5Hex(resolved));
        assertArrayEquals(newJar, Files.readAllBytes(cached.toPath()));
    }

    @Test
    public void matchingExplicitMd5UsesCacheWithoutDownloadOrBackgroundRefresh() throws Exception {
        byte[] v1 = makeJarBytes("spider-v1");
        File cached = writeBytes(new File(temp.getRoot(), "spider.jar"), v1);
        String v1Md5 = JarLoader.md5Hex(cached);
        long now = System.currentTimeMillis();
        cached.setLastModified(now - JarLoader.JAR_REFRESH_INTERVAL_MS - 60_000L);

        AtomicInteger downloads = new AtomicInteger(0);
        AtomicInteger bgRuns = new AtomicInteger(0);

        File resolved = JarLoader.parseAndResolveHttpJar(
                "https://example.com/spider.jar;md5;" + v1Md5,
                cached,
                now,
                u -> "",
                (url, target) -> {
                    downloads.incrementAndGet();
                    return target;
                },
                r -> {
                    bgRuns.incrementAndGet();
                    r.run();
                }
        );

        assertEquals(cached, resolved);
        assertEquals(0, downloads.get());
        assertEquals(0, bgRuns.get());
    }

    @Test
    public void explicitMd5UrlFailureEmptyOrInvalidNeverDegradesToUnverifiedAndPreservesCache() throws Exception {
        byte[] existingJar = makeJarBytes("spider-good-existing");
        File cached = writeBytes(new File(temp.getRoot(), "spider.jar"), existingJar);
        AtomicInteger downloads = new AtomicInteger(0);

        // 1. Remote MD5 URL throws network error
        File r1 = JarLoader.parseAndResolveHttpJar(
                "https://example.com/spider.jar;md5;https://example.com/spider.md5",
                cached,
                System.currentTimeMillis(),
                u -> { throw new RuntimeException("timeout"); },
                (u, t) -> { downloads.incrementAndGet(); return t; },
                Runnable::run
        );
        assertNull("MD5 URL failure must not silently fall back to unverified load", r1);

        // 2. Remote MD5 URL returns empty string
        File r2 = JarLoader.parseAndResolveHttpJar(
                "https://example.com/spider.jar;md5;https://example.com/spider.md5",
                cached,
                System.currentTimeMillis(),
                u -> "   ",
                (u, t) -> { downloads.incrementAndGet(); return t; },
                Runnable::run
        );
        assertNull("Empty remote MD5 must not silently fall back to unverified load", r2);

        // 3. Remote MD5 URL returns HTML / invalid digest
        File r3 = JarLoader.parseAndResolveHttpJar(
                "https://example.com/spider.jar;md5;https://example.com/spider.md5",
                cached,
                System.currentTimeMillis(),
                u -> "<html>502 Bad Gateway</html>",
                (u, t) -> { downloads.incrementAndGet(); return t; },
                Runnable::run
        );
        assertNull("Malformed remote MD5 must be rejected", r3);

        // 4. Inline trailing empty ";md5;"
        File r4 = JarLoader.parseAndResolveHttpJar(
                "https://example.com/spider.jar;md5;",
                cached,
                System.currentTimeMillis(),
                u -> "",
                (u, t) -> { downloads.incrementAndGet(); return t; },
                Runnable::run
        );
        assertNull("Trailing empty ;md5; must not downgrade to unpinned path", r4);

        assertEquals("Zero unverified JAR downloads should occur", 0, downloads.get());
        assertArrayEquals("Existing cache must remain untouched", existingJar, Files.readAllBytes(cached.toPath()));
    }

    @Test
    public void mismatchedCandidateDownloadIsRejectedAndPreservesPreviousFile() throws Exception {
        byte[] oldJar = makeJarBytes("spider-v1");
        byte[] wrongJar = makeJarBytes("spider-corrupted-or-wrong");
        byte[] expectedJar = makeJarBytes("spider-v2");
        File cached = writeBytes(new File(temp.getRoot(), "spider.jar"), oldJar);
        String expectedMd5 = JarLoader.md5Hex(writeBytes(new File(temp.getRoot(), "ref_v2.jar"), expectedJar));

        File resolved = JarLoader.resolveHttpJar(
                "https://example.com/spider.jar",
                true,
                expectedMd5,
                cached,
                System.currentTimeMillis(),
                (url, target) -> writeBytes(target, wrongJar),
                Runnable::run
        );

        assertNull("Mismatched candidate must not be loaded", resolved);
        assertArrayEquals("Existing cache must not be overwritten by bad candidate", oldJar, Files.readAllBytes(cached.toPath()));
    }

    @Test
    public void nextFileValidatedAgainstExplicitMd5BeforeAdopting() throws Exception {
        byte[] oldJar = makeJarBytes("spider-v1");
        byte[] wrongNext = makeJarBytes("spider-stale-next");
        byte[] targetJar = makeJarBytes("spider-v3");
        File cached = writeBytes(new File(temp.getRoot(), "spider.jar"), oldJar);
        File next = writeBytes(new File(cached.getAbsolutePath() + ".next"), wrongNext);
        String targetMd5 = JarLoader.md5Hex(writeBytes(new File(temp.getRoot(), "ref_v3.jar"), targetJar));

        AtomicInteger downloads = new AtomicInteger(0);
        File resolved = JarLoader.resolveHttpJar(
                "https://example.com/spider.jar",
                true,
                targetMd5,
                cached,
                System.currentTimeMillis(),
                (url, target) -> {
                    downloads.incrementAndGet();
                    return writeBytes(target, targetJar);
                },
                Runnable::run
        );

        assertNotNull(resolved);
        assertEquals(1, downloads.get());
        assertFalse("Stale mismatched .next must be deleted", next.exists());
        assertEquals(targetMd5, JarLoader.md5Hex(cached));

        byte[] v4 = makeJarBytes("spider-v4");
        writeBytes(next, v4);
        String v4Md5 = JarLoader.md5Hex(next);
        File promoted = JarLoader.resolveHttpJar(
                "https://example.com/spider.jar",
                true,
                v4Md5,
                cached,
                System.currentTimeMillis(),
                (url, target) -> {
                    downloads.incrementAndGet();
                    return target;
                },
                Runnable::run
        );
        assertNotNull(promoted);
        assertEquals(1, downloads.get());
        assertFalse(next.exists());
        assertEquals(v4Md5, JarLoader.md5Hex(cached));
    }

    @Test
    public void truncatedZipWithValidHeaderIsRejectedForBothNextAndCandidateAndPreservesCache() throws Exception {
        byte[] goodJar = makeJarBytes("spider-good-valid-dex-content");
        byte[] fiveByteHeader = new byte[]{0x50, 0x4B, 0x03, 0x04, 0x58}; // 504b030458
        byte[] halfTruncated = Arrays.copyOf(goodJar, goodJar.length / 2);

        File cached = writeBytes(new File(temp.getRoot(), "spider.jar"), goodJar);
        File next = new File(cached.getAbsolutePath() + ".next");

        // 1. 5-byte PK header in .next must be rejected and old cache preserved
        writeBytes(next, fiveByteHeader);
        File r1 = JarLoader.resolveHttpJar("https://example.com/spider.jar", false, "", cached, System.currentTimeMillis(), (u, t) -> t, null);
        assertEquals(cached, r1);
        assertFalse("5-byte truncated .next must be deleted", next.exists());
        assertArrayEquals(goodJar, Files.readAllBytes(cached.toPath()));

        // 2. Half-truncated ZIP in .next must be rejected and old cache preserved
        writeBytes(next, halfTruncated);
        File r2 = JarLoader.resolveHttpJar("https://example.com/spider.jar", false, "", cached, System.currentTimeMillis(), (u, t) -> t, null);
        assertEquals(cached, r2);
        assertFalse("Half-truncated .next must be deleted", next.exists());
        assertArrayEquals(goodJar, Files.readAllBytes(cached.toPath()));

        // 3. Background refresh downloading 5-byte or half-truncated candidate must NOT create .next
        long staleNow = cached.lastModified() + JarLoader.JAR_REFRESH_INTERVAL_MS + 10_000L;
        JarLoader.resolveHttpJar("https://example.com/spider.jar", false, "", cached, staleNow, (u, t) -> writeBytes(t, fiveByteHeader), Runnable::run);
        assertFalse("Background refresh must reject 5-byte truncated candidate", next.exists());
        JarLoader.resolveHttpJar("https://example.com/spider.jar", false, "", cached, staleNow, (u, t) -> writeBytes(t, halfTruncated), Runnable::run);
        assertFalse("Background refresh must reject half-truncated candidate", next.exists());

        // 4. Cold download returning truncated ZIP must return null without overwriting anything
        File missing = new File(temp.getRoot(), "cold.jar");
        File r3 = JarLoader.resolveHttpJar("https://example.com/cold.jar", false, "", missing, System.currentTimeMillis(), (u, t) -> writeBytes(t, fiveByteHeader), null);
        assertNull(r3);
        assertFalse(missing.exists());
    }

    @Test
    public void unpinnedCorruptNextIsDiscardedAndStaleCacheTriggersVerifiedBackgroundRefresh() throws Exception {
        byte[] oldJar = makeJarBytes("spider-v1");
        byte[] freshJar = makeJarBytes("spider-v2");
        File cached = writeBytes(new File(temp.getRoot(), "spider.jar"), oldJar);
        long now = System.currentTimeMillis();
        cached.setLastModified(now - JarLoader.JAR_REFRESH_INTERVAL_MS - 10_000L);

        File next = writeBytes(new File(cached.getAbsolutePath() + ".next"), "<html>502 Bad Gateway</html>".getBytes(StandardCharsets.UTF_8));
        AtomicInteger downloads = new AtomicInteger(0);

        File resolved = JarLoader.resolveHttpJar(
                "https://example.com/spider.jar",
                false,
                "",
                cached,
                now,
                (url, target) -> {
                    downloads.incrementAndGet();
                    return writeBytes(target, freshJar);
                },
                Runnable::run
        );

        assertEquals(cached, resolved);
        assertArrayEquals("Corrupt .next must not overwrite valid cached jar", oldJar, Files.readAllBytes(cached.toPath()));
        assertEquals(1, downloads.get());
        assertTrue("Background refresh should stage valid .next", next.exists());
        assertArrayEquals(freshJar, Files.readAllBytes(next.toPath()));
    }

    @Test
    public void outOfOrderJarPrewarmDoesNotOverwriteRecentOrPublishStaleLoader() throws Exception {
        JarLoader loader = new JarLoader();
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            CountDownLatch aEntered = new CountDownLatch(1);
            CountDownLatch releaseA = new CountDownLatch(1);
            AtomicBoolean aPublished = new AtomicBoolean(true);

            int epochA = loader.prepareRecent("keyA", "https://example.com/a.jar");
            assertEquals("keyA", loader.getRecentKey());

            // Start slow prewarm for A on background thread
            var futureA = pool.submit(() -> {
                aEntered.countDown();
                try {
                    releaseA.await(3, TimeUnit.SECONDS);
                } catch (InterruptedException ignored) {
                }
                // Attempt to publish A with its captured epochA after B took over
                aPublished.set(loader.publishForTest(epochA, "keyA", null));
            });

            assertTrue(aEntered.await(3, TimeUnit.SECONDS));

            // Switch to Config B: clear + prepareRecent(B) + complete fast
            loader.clearNowAndReturnCleanup().run();
            int epochB = loader.prepareRecent("keyB", "https://example.com/b.jar");
            assertEquals("keyB", loader.getRecentKey());
            assertTrue("Current epochB must publish cleanly", loader.publishForTest(epochB, "keyB", new dalvik.system.DexClassLoader("", "", null, null) {}));

            // Release delayed A
            releaseA.countDown();
            futureA.get(3, TimeUnit.SECONDS);

            assertFalse("Stale epochA must not publish after epochB took over", aPublished.get());
            assertEquals("Recent key must still belong to B", "keyB", loader.getRecentKey());
            assertFalse("Stale keyA must not exist in loaders", loader.isLoadedKey("keyA"));
            assertTrue("Active keyB must remain in loaders", loader.isLoadedKey("keyB"));

            // Switch to config without spider -> clearRecent invalidates B
            loader.clearRecent();
            assertNull(loader.getRecentKey());
            assertFalse(loader.publishForTest(epochB, "keyB", new dalvik.system.DexClassLoader("", "", null, null) {}));
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    public void clearEpochAllowsLiveSharedPrewarmAcrossVodPrepareRecentAndInvalidatesBothOnClear() {
        JarLoader loader = new JarLoader();
        int liveClearEpoch = loader.currentClearEpoch();

        // VOD prepareRecent changes recentEpoch, NOT clearEpoch -> Live prewarm stays valid (H1).
        int vodRecentEpoch = loader.prepareRecent("vodKey", "https://example.com/vod.jar");
        assertEquals("prepareRecent must not bump clearEpoch", liveClearEpoch, loader.currentClearEpoch());

        // Calling prepareRecent again with identical spider (e.g. startupLoad refresh) keeps recentEpoch stable.
        assertEquals("Identical spider prepareRecent must keep recentEpoch unchanged",
                vodRecentEpoch, loader.prepareRecent("vodKey", "https://example.com/vod.jar"));

        DexClassLoader dummy = new DexClassLoader("", "", null, null) {};
        assertTrue("Live shared JAR prewarm must succeed after VOD prepareRecent",
                loader.publishSharedForTest(liveClearEpoch, "liveKey", dummy));
        assertTrue(loader.isLoadedKey("liveKey"));

        // Clear invalidates BOTH clearEpoch and recentEpoch.
        loader.clearNowAndReturnCleanup().run();
        assertFalse("Old clearEpoch must fail after clear", loader.publishSharedForTest(liveClearEpoch, "liveKey2", dummy));
        assertFalse("Old recentEpoch must fail after clear", loader.publishForTest(vodRecentEpoch, "vodKey", dummy));
    }

    @Test
    public void localFileJarWithMd5AndBomMd5SumSpecAreValidatedCorrectly() throws Exception {
        byte[] goodJar = makeJarBytes("local-file-spider");
        File localJar = writeBytes(new File(temp.getRoot(), "local_spider.jar"), goodJar);
        String goodMd5 = JarLoader.md5Hex(localJar);
        String wrongMd5 = "0123456789abcdef0123456789abcdef";

        List<File> loadedFiles = new CopyOnWriteArrayList<>();
        JarLoader loader = new JarLoader() {
            @Override
            protected File resolveLocalTargetFile(String jarUrl) {
                return localJar;
            }

            @Override
            protected void loadResolvedFile(int expectedClearEpoch, int expectedRecentEpoch, String key, File resolved) {
                loadedFiles.add(resolved);
            }
        };

        // 1. Mismatched MD5 on file:// must be rejected (C3)
        loader.parseJar("local_bad", "file://" + localJar.getAbsolutePath() + ";md5;" + wrongMd5);
        assertEquals("Mismatched file://;md5; must not load", 0, loadedFiles.size());

        // 2. Matching MD5 on file:// must load the actual local file (C3)
        loader.parseJar("local_ok", "file://" + localJar.getAbsolutePath() + ";md5;" + goodMd5);
        assertEquals("Matching file://;md5; must load local file", 1, loadedFiles.size());
        assertEquals(localJar, loadedFiles.get(0));

        // 3. Remote .md5 in md5sum format with UTF-8 BOM + trailing filename must parse cleanly (L1)
        JarLoader.ParsedJarSpec spec = JarLoader.parseJarSpec(
                "https://example.com/spider.jar;md5;https://example.com/spider.md5",
                u -> "\uFEFF" + goodMd5 + "  spider.jar\n"
        );
        assertTrue(spec.md5Required());
        assertEquals(goodMd5, spec.expectedMd5());
    }

    @Test
    public void concurrentClearDuringSlowGetSpiderDoesNotDeadlockOrPublishStaleSpider() throws Exception {
        CountDownLatch inDownload = new CountDownLatch(1);
        CountDownLatch releaseDownload = new CountDownLatch(1);
        AtomicBoolean destroyed = new AtomicBoolean(false);
        byte[] jarBytes = makeJarBytes("slow-spider");
        File cachedFile = new File(temp.getRoot(), "slow.jar");

        JarLoader loader = new JarLoader() {
            @Override
            protected File resolveHttpTargetFile(String jarUrl) {
                return cachedFile;
            }

            @Override
            protected File downloadJarFile(String url, File target) throws Exception {
                inDownload.countDown();
                releaseDownload.await(5, TimeUnit.SECONDS);
                return writeBytes(target, jarBytes);
            }

            @Override
            protected void loadResolvedFile(int expectedClearEpoch, int expectedRecentEpoch, String key, File resolved) {
                publishSharedForTest(expectedClearEpoch, key, new DexClassLoader("", "", null, null) {});
            }

            @Override
            protected Spider createSpiderInstance(DexClassLoader cl, String key, String api, String ext) {
                return new Spider() {
                    @Override
                    public void destroy() {
                        destroyed.set(true);
                    }
                };
            }
        };

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            AtomicReference<Spider> spiderRef = new AtomicReference<>();
            Future<?> getFuture = pool.submit(() -> spiderRef.set(loader.getSpider("site1", "csp_Slow", "", "https://example.com/slow.jar")));
            assertTrue("getSpider should enter slow download", inDownload.await(3, TimeUnit.SECONDS));

            // Calling clearNowAndReturnCleanup() while getSpider is blocked in HTTP download must NOT deadlock or block (C1).
            long startMs = System.currentTimeMillis();
            Runnable cleanup = loader.clearNowAndReturnCleanup();
            long elapsedMs = System.currentTimeMillis() - startMs;
            assertTrue("clearNowAndReturnCleanup must not block on slow getSpider (took " + elapsedMs + "ms)", elapsedMs < 500);
            cleanup.run();

            // Release slow download -> getSpider finishes cleanly and must NOT publish stale loader or spider.
            releaseDownload.countDown();
            getFuture.get(3, TimeUnit.SECONDS);
            assertTrue("Cleared in-flight getSpider should return SpiderNull", spiderRef.get() instanceof SpiderNull);
            assertFalse("Stale loader must not be published after clear", loader.isLoadedKey(JarLoader.md5String("https://example.com/slow.jar")));
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    public void changedSpiderParamsNeverReuseOldInstanceWhileSameParamsStayCachedUntilClear() {
        String jar = "https://example.org/demo.jar";
        String nextJar = "https://example.org/demo-v2.jar";
        List<String> inits = new CopyOnWriteArrayList<>();
        List<Spider> created = new CopyOnWriteArrayList<>();
        List<Spider> destroyed = new CopyOnWriteArrayList<>();
        JarLoader loader = new JarLoader() {
            @Override
            protected Spider createSpiderInstance(DexClassLoader cl, String key, String api, String ext) {
                inits.add(key + ":" + api + ":" + ext);
                Spider spider = new Spider() {
                    @Override
                    public void destroy() {
                        destroyed.add(this);
                    }
                };
                created.add(spider);
                return spider;
            }
        };
        int clearEpoch = loader.currentClearEpoch();
        assertTrue(loader.publishSharedForTest(clearEpoch, JarLoader.md5String(jar), new DexClassLoader("", "", null, null) {}));
        assertTrue(loader.publishSharedForTest(clearEpoch, JarLoader.md5String(nextJar), new DexClassLoader("", "", null, null) {}));

        Spider first = loader.getSpider("demo", "csp_Demo", "old", jar);
        Spider other = loader.getSpider("other", "csp_Other", "keep", jar);
        assertSame("Identical parameters must reuse the cached spider", first, loader.getSpider("demo", "csp_Demo", "old", jar));

        Spider newExt = loader.getSpider("demo", "csp_Demo", "new", jar);
        assertNotSame("Changed ext must not return the spider initialized with the old ext", first, newExt);
        Spider newApi = loader.getSpider("demo", "csp_Demo2", "new", jar);
        assertNotSame("Changed api must not return the previous spider", newExt, newApi);
        Spider newJar = loader.getSpider("demo", "csp_Demo2", "new", nextJar);
        assertNotSame("Changed jar must not return the previous spider", newApi, newJar);
        assertEquals(List.of("demo:csp_Demo:old", "other:csp_Other:keep", "demo:csp_Demo:new", "demo:csp_Demo2:new", "demo:csp_Demo2:new"), inits);
        assertSame("Changed parameters must be cached under their own identity", newJar, loader.getSpider("demo", "csp_Demo2", "new", nextJar));
        assertSame("Other sites must keep their spider", other, loader.getSpider("other", "csp_Other", "keep", jar));
        assertTrue("Parameter changes must not drop shared jar loaders", loader.isLoadedKey(JarLoader.md5String(jar)));
        assertEquals("Parameter changes must not bump the clear generation", clearEpoch, loader.currentClearEpoch());
        assertTrue("Superseded spiders stay alive for sessions still using them until clear", destroyed.isEmpty());

        loader.clearNowAndReturnCleanup().run();
        assertEquals("Clear must destroy every cached spider exactly once", created.size(), destroyed.size());
        assertEquals(created.size(), new HashSet<>(destroyed).size());
        assertTrue(destroyed.containsAll(created));

        assertTrue(loader.publishSharedForTest(loader.currentClearEpoch(), JarLoader.md5String(jar), new DexClassLoader("", "", null, null) {}));
        assertNotSame("A cleared spider must never be handed out again", first, loader.getSpider("demo", "csp_Demo", "old", jar));
    }

    @Test
    public void localFileJarWithoutMd5StillRequiresValidArchiveBeforeLoading() throws Exception {
        String payload = "local-stored-dex-payload";
        File notJar = writeBytes(new File(temp.getRoot(), "not_a_jar.jar"), "Not a JAR".getBytes(StandardCharsets.UTF_8));
        File crcCorrupted = writeBytes(new File(temp.getRoot(), "crc_corrupted.jar"), corruptPayloadKeepCentralCrc(makeStoredJarBytes(payload), payload));
        File good = writeBytes(new File(temp.getRoot(), "good_local.jar"), makeJarBytes("local-good-spider"));
        AtomicReference<File> target = new AtomicReference<>();
        List<File> loaded = new CopyOnWriteArrayList<>();
        JarLoader loader = new JarLoader() {
            @Override
            protected File resolveLocalTargetFile(String jarUrl) {
                return target.get();
            }

            @Override
            protected void loadResolvedFile(int expectedClearEpoch, int expectedRecentEpoch, String key, File resolved) {
                loaded.add(resolved);
            }
        };

        target.set(notJar);
        loader.parseJar("local_not_jar", "file:///not_a_jar.jar");
        target.set(crcCorrupted);
        loader.parseJar("local_crc", "file:///crc_corrupted.jar");
        assertEquals("Unpinned file:// jars must still pass archive validation", List.of(), loaded);

        target.set(good);
        loader.parseJar("local_good", "file:///good_local.jar");
        assertEquals(List.of(good), loaded);
    }

    @Test
    public void storedDexCrcMismatchWithReadableStreamIsRejectedForCandidateAndNext() throws Exception {
        String payload = "stored-dex-payload-bytes-12345";
        byte[] goodStored = makeStoredJarBytes(payload);
        byte[] crcCorrupted = corruptPayloadKeepCentralCrc(goodStored, payload);

        File probeFile = writeBytes(new File(temp.getRoot(), "probe_corrupt.jar"), crcCorrupted);
        assertTrue("Unmutated STORED jar must pass validation", JarLoader.isValidJarFile(writeBytes(new File(temp.getRoot(), "probe_good.jar"), goodStored), ""));
        try (ZipFile zip = new ZipFile(probeFile)) {
            ZipEntry dex = zip.getEntry("classes.dex");
            assertNotNull(dex);
            byte[] readBack = zip.getInputStream(dex).readAllBytes();
            assertEquals("ZipFile stream still reads full STORED bytes without throwing on CRC mismatch", payload.length(), readBack.length);
        }
        assertFalse("CRC-mismatched STORED jar must be rejected by JarLoader validation", JarLoader.isValidJarFile(probeFile, ""));

        File cached = writeBytes(new File(temp.getRoot(), "spider.jar"), goodStored);
        File next = new File(cached.getAbsolutePath() + ".next");

        // 1. Corrupt STORED .next must be rejected & deleted without overwriting valid cached JAR
        writeBytes(next, crcCorrupted);
        File r1 = JarLoader.resolveHttpJar("https://example.com/spider.jar", false, "", cached, System.currentTimeMillis(), (u, t) -> t, null);
        assertEquals(cached, r1);
        assertFalse("CRC-corrupted .next must be deleted", next.exists());
        assertArrayEquals("Cached JAR bytes must remain untouched", goodStored, Files.readAllBytes(cached.toPath()));

        // 2. Background refresh downloading CRC-corrupted STORED candidate must NOT stage .next
        long staleNow = cached.lastModified() + JarLoader.JAR_REFRESH_INTERVAL_MS + 10_000L;
        JarLoader.resolveHttpJar("https://example.com/spider.jar", false, "", cached, staleNow, (u, t) -> writeBytes(t, crcCorrupted), Runnable::run);
        assertFalse("CRC-corrupted background candidate must not create .next", next.exists());
        assertArrayEquals(goodStored, Files.readAllBytes(cached.toPath()));

        // 3. Cold candidate download with CRC-corrupted STORED entry must be rejected and cleaned up
        File cold = new File(temp.getRoot(), "cold_corrupt.jar");
        File r2 = JarLoader.resolveHttpJar("https://example.com/cold.jar", false, "", cold, System.currentTimeMillis(), (u, t) -> writeBytes(t, crcCorrupted), null);
        assertNull("CRC-corrupted cold candidate must return null", r2);
        assertFalse("CRC-corrupted cold target must not exist", cold.exists());
    }

    @Test
    public void staleBackgroundNextRefreshFromPreviousGenerationDoesNotOverwriteNewerNext() throws Exception {
        byte[] initialCached = makeJarBytes("spider-initial-v0");
        byte[] staleNextBytes = makeJarBytes("spider-stale-gen-a");
        byte[] freshNextBytes = makeJarBytes("spider-fresh-gen-b");
        File targetJar = writeBytes(new File(temp.getRoot(), "shared_spider.jar"), initialCached);
        targetJar.setLastModified(System.currentTimeMillis() - JarLoader.JAR_REFRESH_INTERVAL_MS - 60_000L);
        File nextFile = new File(targetJar.getAbsolutePath() + ".next");

        CountDownLatch aDownloadEntered = new CountDownLatch(1);
        CountDownLatch releaseADownload = new CountDownLatch(1);
        CountDownLatch aBgFinished = new CountDownLatch(1);
        CountDownLatch bBgFinished = new CountDownLatch(1);
        AtomicInteger callSeq = new AtomicInteger(0);

        ExecutorService bgPool = Executors.newFixedThreadPool(2);
        try {
            JarLoader loader = new JarLoader() {
                @Override
                protected File resolveHttpTargetFile(String jarUrl) {
                    return targetJar;
                }

                @Override
                protected void scheduleBackgroundRefresh(Runnable task) {
                    int which = callSeq.incrementAndGet();
                    bgPool.execute(() -> {
                        try {
                            task.run();
                        } finally {
                            if (which == 1) aBgFinished.countDown();
                            else if (which == 2) bBgFinished.countDown();
                        }
                    });
                }

                @Override
                protected File downloadJarFile(String url, File target) throws Exception {
                    if (target.getName().contains(".tmp.")) {
                        // First background refresh (Gen A) pauses during download; second (Gen B) completes immediately.
                        if (aDownloadEntered.getCount() > 0) {
                            aDownloadEntered.countDown();
                            assertTrue(releaseADownload.await(5, TimeUnit.SECONDS));
                            return writeBytes(target, staleNextBytes);
                        }
                        return writeBytes(target, freshNextBytes);
                    }
                    return target;
                }

                @Override
                protected void loadResolvedFile(int expectedClearEpoch, int expectedRecentEpoch, String key, File resolved) {
                    publishSharedForTest(expectedClearEpoch, key, new DexClassLoader("", "", null, null) {});
                }
            };

            // Generation A loads >12h cached JAR and triggers background .next refresh A (which pauses in download)
            loader.parseJar("key_gen_a", "https://example.com/shared_spider.jar");
            assertTrue("Gen A background .next download should start", aDownloadEntered.await(3, TimeUnit.SECONDS));

            // Clear switches generation (simulating config switch / reload)
            loader.clearNowAndReturnCleanup().run();

            // Generation B loads the same >12h cached JAR and completes its background .next refresh first
            loader.parseJar("key_gen_b", "https://example.com/shared_spider.jar");
            assertTrue("Gen B background .next refresh should finish", bBgFinished.await(3, TimeUnit.SECONDS));
            assertTrue("Gen B should publish valid .next", nextFile.exists());
            assertArrayEquals("Gen B .next bytes must be on disk", freshNextBytes, Files.readAllBytes(nextFile.toPath()));

            // Now release stale Gen A's download -> must NOT overwrite Gen B's .next
            releaseADownload.countDown();
            assertTrue("Gen A background runnable should exit cleanly", aBgFinished.await(3, TimeUnit.SECONDS));

            assertTrue(".next file must still exist", nextFile.exists());
            assertArrayEquals("Stale Gen A background refresh must NOT overwrite Gen B .next",
                    freshNextBytes, Files.readAllBytes(nextFile.toPath()));
        } finally {
            bgPool.shutdownNow();
        }
    }

    @Test
    public void remoteMd5HttpNon2xxResponseIsRejectedEvenWhenBodyLooksLikeHexMd5() throws Exception {
        byte[] oldCached = makeJarBytes("spider-cached-v1");
        byte[] serverJar = makeJarBytes("spider-server-v2");
        File cached = writeBytes(new File(temp.getRoot(), "http_md5_spider.jar"), oldCached);
        String serverJarMd5 = JarLoader.md5Hex(writeBytes(new File(temp.getRoot(), "ref_server.jar"), serverJar));
        List<File> loaded = new CopyOnWriteArrayList<>();

        try (MockWebServer server = new MockWebServer()) {
            // Return HTTP 500 whose body happens to start with a valid 32-char hex token
            server.enqueue(new MockResponse().setResponseCode(500).setBody(serverJarMd5 + "  error_trace"));
            server.start();

            JarLoader loader = new JarLoader() {
                @Override
                protected File resolveHttpTargetFile(String jarUrl) {
                    return cached;
                }

                @Override
                protected File downloadJarFile(String url, File target) throws Exception {
                    return writeBytes(target, serverJar);
                }

                @Override
                protected void loadResolvedFile(int expectedClearEpoch, int expectedRecentEpoch, String key, File resolved) {
                    loaded.add(resolved);
                }
            };

            String spec = server.url("/spider.jar") + ";md5;" + server.url("/spider.md5");
            loader.parseJar("non2xx_md5", spec);

            assertEquals("HTTP 500 on remote .md5 URL must be rejected", 0, loaded.size());
            assertArrayEquals("Existing cached JAR must remain untouched on HTTP 500 .md5 failure",
                    oldCached, Files.readAllBytes(cached.toPath()));
        }
    }
}
