package com.fongmi.android.tv.api.loader;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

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

    private File writeBytes(File file, byte[] bytes) throws Exception {
        try (FileOutputStream fos = new FileOutputStream(file)) {
            fos.write(bytes);
        }
        return file;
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

        File resolved = JarLoader.resolveHttpJar(
                "https://example.com/spider.jar",
                newMd5,
                cached,
                now,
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
        // Even if older than 12h, explicit matching MD5 means version matches exactly.
        cached.setLastModified(now - JarLoader.JAR_REFRESH_INTERVAL_MS - 60_000L);

        AtomicInteger downloads = new AtomicInteger(0);
        AtomicInteger bgRuns = new AtomicInteger(0);

        File resolved = JarLoader.resolveHttpJar(
                "https://example.com/spider.jar",
                v1Md5,
                cached,
                now,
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
    public void mismatchedCandidateDownloadIsRejectedAndPreservesPreviousFile() throws Exception {
        byte[] oldJar = makeJarBytes("spider-v1");
        byte[] wrongJar = makeJarBytes("spider-corrupted-or-wrong");
        byte[] expectedJar = makeJarBytes("spider-v2");
        File cached = writeBytes(new File(temp.getRoot(), "spider.jar"), oldJar);
        String expectedMd5 = JarLoader.md5Hex(writeBytes(new File(temp.getRoot(), "ref_v2.jar"), expectedJar));

        File resolved = JarLoader.resolveHttpJar(
                "https://example.com/spider.jar",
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

        // Now verify matching .next is promoted directly without network download.
        byte[] v4 = makeJarBytes("spider-v4");
        writeBytes(next, v4);
        String v4Md5 = JarLoader.md5Hex(next);
        File promoted = JarLoader.resolveHttpJar(
                "https://example.com/spider.jar",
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
}
