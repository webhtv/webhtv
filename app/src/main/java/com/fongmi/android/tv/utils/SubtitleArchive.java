package com.fongmi.android.tv.utils;

import androidx.annotation.Nullable;

import com.github.catvod.net.OkHttp;
import com.google.common.net.HttpHeaders;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Future;
import java.util.function.BooleanSupplier;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import okhttp3.Call;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;
import okio.ByteString;

public final class SubtitleArchive {

    private static final String ZIP = ".zip";
    private static final ByteString TRUNCATED_ASS_HEADER = ByteString.of(
            "ipt Info]\r\n; This is an Advanced Sub Station Alpha v4+ script.".getBytes(StandardCharsets.UTF_16LE));
    private static final byte[] ASS_PREFIX = "\uFEFF[Scr".getBytes(StandardCharsets.UTF_16LE);
    private static final String CACHE_DIR = "subtitle/";
    public static final int MAX_ENTRIES = 256;
    public static final long MAX_DOWNLOAD_BYTES = 32L * 1024 * 1024;
    public static final long MAX_EXTRACTED_BYTES = 128L * 1024 * 1024;
    // Soft budget: the current version and retained subtitles can exceed it.
    public static final long MAX_CACHE_BYTES = MAX_EXTRACTED_BYTES;
    private static final int MAX_CACHE_ENTRIES = 256;
    private static final int BUFFER_SIZE = 16384;

    private static final Map<Path, Integer> retained = new HashMap<>();
    private static final long SESSION_START = System.currentTimeMillis();

    private SubtitleArchive() {
    }

    public static boolean isZip(String name, String url) {
        return ZIP.equals(getFileExtension(name, url));
    }

    public static boolean isSupported(String name, String url) {
        return !getFileExtension(name, url).isEmpty();
    }

    public static BoundedDownload createDownload(String name, Request request) {
        return new BoundedDownload(request, getFile(name, request.url().toString()), MAX_DOWNLOAD_BYTES, true);
    }

    public static BoundedDownload createDownload(Request request, File target, long maxBytes) {
        return new BoundedDownload(request, target, maxBytes, false);
    }

    public static List<File> unzip(File archive, String url, BooleanSupplier canceled) throws IOException {
        Path root = cacheRoot();
        File directory = root.resolve(getKey(url)).toFile();
        if (cachePath(directory) == null) throw new IOException("Invalid subtitle cache directory");
        retain(archive);
        try {
            return unzip(archive, directory, MAX_ENTRIES, MAX_EXTRACTED_BYTES, canceled, true);
        } finally {
            release(archive);
        }
    }

    public static List<File> unzip(File archive, File directory, BooleanSupplier canceled) throws IOException {
        return unzip(archive, directory, MAX_ENTRIES, MAX_EXTRACTED_BYTES, canceled);
    }

    static List<File> unzip(File archive, File directory, int maxEntries, long maxBytes, BooleanSupplier canceled) throws IOException {
        return unzip(archive, directory, maxEntries, maxBytes, canceled, false);
    }

    private static List<File> unzip(File archive, File directory, int maxEntries, long maxBytes,
            BooleanSupplier canceled, boolean managed) throws IOException {
        checkCanceled(canceled);
        Path root = Files.createDirectories(directory.toPath());
        Path staging = Files.createTempDirectory(root, "extract-");
        List<File> subtitles;
        try {
            File snapshot = Files.copy(archive.toPath(), staging.resolve("subtitle.zip")).toFile();
            checkCanceled(canceled);
            File published = root.resolve(sha256Hex(snapshot)).toFile();
            if (managed) retain(published);
            try {
                subtitles = extractSubtitles(snapshot, published, staging, maxEntries, maxBytes, canceled);
                if (managed && !subtitles.isEmpty()) pruneCache(cacheRoot(), published.toPath(), MAX_CACHE_BYTES);
            } finally {
                if (managed) release(published);
            }
        } catch (IOException | RuntimeException error) {
            clearAfterFailure(staging, error);
            throw error;
        }
        deleteTreeQuietly(staging);
        return subtitles;
    }

    private static List<File> extractSubtitles(File snapshot, File published, Path staging,
            int maxEntries, long maxBytes, BooleanSupplier canceled) throws IOException {
        if (published.isDirectory()) return findSubtitles(published);
        File extracted = Files.createDirectory(staging.resolve("files")).toFile();
        extractZip(snapshot, extracted, maxEntries, maxBytes, canceled);
        if (findSubtitles(extracted).isEmpty()) return List.of();
        publish(extracted, published, canceled);
        return findSubtitles(published);
    }

    static void extractZip(File source, File directory, int maxEntries, long maxBytes, BooleanSupplier canceled) throws IOException {
        if (maxBytes < 0 || maxEntries < 0) throw new IOException("Archive limit exceeded");
        try (ZipFile zip = new ZipFile(source)) {
            checkDeclaredSizes(zip, maxBytes);
            String root = directory.getCanonicalPath() + File.separator;
            byte[] buffer = new byte[BUFFER_SIZE];
            long totalBytes = 0L;
            int totalEntries = 0;
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                checkCanceled(canceled);
                ZipEntry entry = entries.nextElement();
                if (++totalEntries > maxEntries) throw new IOException("Archive entry limit exceeded");
                File out = new File(directory, entry.getName());
                String canonical = out.getCanonicalPath();
                if (!canonical.startsWith(root)) continue;
                if (entry.isDirectory()) {
                    Files.createDirectories(out.toPath());
                    continue;
                }
                Path parent = out.toPath().getParent();
                if (parent != null) Files.createDirectories(parent);
                try (BufferedInputStream is = new BufferedInputStream(zip.getInputStream(entry));
                     OutputStream os = new BufferedOutputStream(Files.newOutputStream(out.toPath()))) {
                    int read;
                    while ((read = is.read(buffer)) != -1) {
                        checkCanceled(canceled);
                        totalBytes += read;
                        if (totalBytes > maxBytes) throw new IOException("Archive size limit exceeded");
                        os.write(buffer, 0, read);
                    }
                }
            }
        }
    }

    private static void checkDeclaredSizes(ZipFile zip, long maxBytes) throws IOException {
        long required = 0L;
        Enumeration<? extends ZipEntry> entries = zip.entries();
        while (entries.hasMoreElements()) {
            long size = entries.nextElement().getSize();
            if (size <= 0) continue;
            if (size > maxBytes - required) throw new IOException("Archive size limit exceeded");
            required += size;
        }
    }

    private static void clearAfterFailure(Path staging, Exception error) {
        try {
            deleteTree(staging);
        } catch (IOException | RuntimeException cleanup) {
            error.addSuppressed(cleanup);
        }
    }

    private static synchronized void publish(File extracted, File published, BooleanSupplier canceled) throws IOException {
        checkCanceled(canceled);
        if (published.isDirectory()) return;
        try {
            Files.move(extracted.toPath(), published.toPath(), StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException atomicUnsupported) {
            if (!published.isDirectory()) Files.move(extracted.toPath(), published.toPath(), StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static void checkCanceled(BooleanSupplier canceled) throws InterruptedIOException {
        if (Thread.currentThread().isInterrupted() || (canceled != null && canceled.getAsBoolean())) throw new InterruptedIOException("Canceled");
    }

    private static List<File> findSubtitles(File dir) throws IOException {
        try (var paths = Files.walk(dir.toPath())) {
            return paths.map(Path::toFile)
                    .filter(File::isFile)
                    .filter(file -> SubtitleFile.isSubtitle(file.getName()))
                    .sorted(Comparator.comparing(File::getName, String.CASE_INSENSITIVE_ORDER))
                    .toList();
        }
    }

    private static Path cacheRoot() {
        return com.github.catvod.utils.Path.cache(CACHE_DIR).toPath().toAbsolutePath().normalize();
    }

    private static Path cachePath(File file) {
        if (file == null) return null;
        try {
            Path root = cacheRoot();
            Path path = file.toPath().toAbsolutePath().normalize();
            if (!path.startsWith(root) || path.equals(root) || Files.isSymbolicLink(root)) return null;
            for (Path part = path; !part.equals(root); part = part.getParent()) {
                if (Files.isSymbolicLink(part)) return null;
            }
            return path;
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    public static void retain(File file) {
        Path path = cachePath(file);
        if (path == null) return;
        synchronized (retained) {
            retained.merge(path, 1, Integer::sum);
        }
    }

    public static void release(File file) {
        if (file == null) return;
        Path path = file.toPath().toAbsolutePath().normalize();
        synchronized (retained) {
            retained.computeIfPresent(path, (key, count) -> count == 1 ? null : count - 1);
        }
    }

    private record CacheEntry(Path path, long size, long modified, boolean stale) {
        static void collect(List<CacheEntry> entries, Path path, String tempPrefix) {
            if (Files.isSymbolicLink(path)) return;
            boolean temp = path.getFileName().toString().startsWith(tempPrefix);
            long modified = lastModifiedMillis(path);
            if (temp && (modified <= 0 || modified >= SESSION_START - 60_000L)) return;
            entries.add(new CacheEntry(path, temp ? 0 : computeSize(path), modified, temp));
        }
    }

    static synchronized void pruneCache(Path cacheRoot, @Nullable Path keep, long maxCacheBytes) {
        if (cacheRoot == null || maxCacheBytes < 0 || !Files.isDirectory(cacheRoot, LinkOption.NOFOLLOW_LINKS)) return;
        Path root = cacheRoot.toAbsolutePath().normalize();
        Path current = keep == null ? null : keep.toAbsolutePath().normalize();
        List<CacheEntry> entries = new ArrayList<>();
        try (var files = Files.list(root)) {
            for (Path file : files.toList()) {
                if (Files.isSymbolicLink(file)) continue;
                if (Files.isDirectory(file, LinkOption.NOFOLLOW_LINKS)) {
                    try (var versions = Files.list(file)) {
                        for (Path version : versions.toList()) {
                            CacheEntry.collect(entries, version, "extract-");
                        }
                    }
                } else {
                    CacheEntry.collect(entries, file, "sub-");
                }
            }
            long total = entries.stream().mapToLong(CacheEntry::size).sum();
            entries.sort(Comparator.comparingLong(CacheEntry::modified));
            long count = entries.stream().filter(entry -> !entry.stale()).count();
            for (CacheEntry entry : entries) {
                if (!entry.stale() && total <= maxCacheBytes && count <= MAX_CACHE_ENTRIES) continue;
                Path path = entry.path();
                if (current != null && (current.startsWith(path) || path.startsWith(current))) continue;
                Path discarded;
                synchronized (retained) {
                    if (retained.keySet().stream().anyMatch(pinned -> pinned.startsWith(path))) continue;
                    // Detach under the pin lock, then delete the tree without blocking playback.
                    if (Files.isSymbolicLink(path.getParent()) || !Files.exists(path, LinkOption.NOFOLLOW_LINKS)) continue;
                    discarded = Files.move(path, path.resolveSibling("discard-" + UUID.randomUUID()));
                }
                deleteTreeQuietly(discarded);
                total -= entry.size();
                if (!entry.stale()) count--;
            }
        } catch (IOException | RuntimeException ignored) {
        }
    }

    private static long computeSize(Path entry) {
        try (var walk = Files.walk(entry)) {
            return walk.filter(Files::isRegularFile).mapToLong(path -> {
                try {
                    return Files.size(path);
                } catch (IOException e) {
                    return 0L;
                }
            }).sum();
        } catch (IOException | RuntimeException e) {
            return 0L;
        }
    }

    private static long lastModifiedMillis(Path entry) {
        try {
            return Files.getLastModifiedTime(entry).toMillis();
        } catch (IOException | RuntimeException e) {
            return 0L;
        }
    }

    private static void deleteTreeQuietly(Path path) {
        try {
            deleteTree(path);
        } catch (IOException | RuntimeException ignored) {
        }
    }

    private static void deleteTree(Path root) throws IOException {
        if (root == null || !Files.exists(root)) return;
        try (var walk = Files.walk(root)) {
            List<Path> entries = walk.sorted(Comparator.reverseOrder()).toList();
            for (Path entry : entries) Files.deleteIfExists(entry);
        }
    }

    private static String sha256Hex(File file) throws IOException {
        MessageDigest digest = digest("SHA-256");
        byte[] buffer = new byte[BUFFER_SIZE];
        try (InputStream is = new BufferedInputStream(Files.newInputStream(file.toPath()))) {
            int read;
            while ((read = is.read(buffer)) != -1) digest.update(buffer, 0, read);
        }
        return ByteString.of(digest.digest()).hex();
    }

    private static String getKey(String url) {
        MessageDigest digest = digest("MD5");
        return ByteString.of(digest.digest(url.getBytes(StandardCharsets.UTF_8))).hex();
    }

    private static MessageDigest digest(String algorithm) {
        try {
            return MessageDigest.getInstance(algorithm);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static File getFile(String name, String url) {
        return cacheRoot().resolve(getKey(url) + getFileExtension(name, url)).toFile();
    }

    private static String getFileExtension(String name, String url) {
        String file = SubtitleFile.getExtension(name);
        String path = SubtitleFile.getExtension(url);
        if (ZIP.equals(file) || ZIP.equals(path)) return ZIP;
        if (SubtitleFile.isSubtitleExtension(file)) return file;
        return SubtitleFile.isSubtitleExtension(path) ? path : "";
    }

    public static final class BoundedDownload {

        private final Request request;
        private final File target;
        private final long maxBytes;
        private final boolean managed;
        private volatile boolean canceled;
        private volatile Call activeCall;
        private volatile Future<?> future;
        private String tag;

        BoundedDownload(Request request, File target, long maxBytes, boolean managed) {
            this.managed = managed;
            this.request = request;
            this.target = target;
            this.maxBytes = maxBytes;
        }

        public BoundedDownload tag(String tag) {
            this.tag = tag;
            return this;
        }

        public void start(@Nullable Call.Factory factory, Callback callback) {
            canceled = false;
            future = Task.submit(() -> execute(factory, callback));
        }

        public void cancel() {
            canceled = true;
            Call call = activeCall;
            activeCall = null;
            if (call != null) call.cancel();
            Future<?> running = future;
            future = null;
            if (running != null) running.cancel(true);
        }

        File executeBlocking(@Nullable Call.Factory factory) throws IOException {
            checkCanceled(() -> canceled);
            if (!managed) return download(factory);
            if (cachePath(target) == null) throw new IOException("Invalid subtitle cache file");
            retain(target);
            try {
                File file = download(factory);
                pruneCache(cacheRoot(), file.toPath(), MAX_CACHE_BYTES);
                return file;
            } finally {
                release(target);
            }
        }

        private File download(@Nullable Call.Factory factory) throws IOException {
            Path parent = target.toPath().toAbsolutePath().getParent();
            if (parent == null) throw new IOException("Target has no parent directory");
            Files.createDirectories(parent);
            Request tagged = tag == null ? request : request.newBuilder().tag(tag).build();
            Call call = (factory != null ? factory : OkHttp.client()).newCall(tagged);
            activeCall = call;
            Path temp = Files.createTempFile(parent, "sub-", ".tmp");
            try (Response response = call.execute()) {
                checkCanceled(() -> canceled);
                if (!response.isSuccessful()) throw new IOException("HTTP " + response.code() + " " + response.message());
                ResponseBody body = response.body();
                if (body == null) throw new IOException("Empty download response");
                long declared = parseContentLength(response.header(HttpHeaders.CONTENT_LENGTH));
                if (declared > maxBytes) throw new IOException("Download size limit exceeded");
                // Some UTF-16LE downloads are missing the BOM and the first four characters of [Script Info].
                boolean repairHeader = managed && target.getName().endsWith(".ass")
                        && body.source().rangeEquals(0, TRUNCATED_ASS_HEADER);
                long payloadLimit = repairHeader ? maxBytes - ASS_PREFIX.length : maxBytes;
                long total = 0L;
                byte[] buffer = new byte[BUFFER_SIZE];
                try (InputStream is = new BufferedInputStream(body.byteStream());
                     OutputStream os = new BufferedOutputStream(Files.newOutputStream(temp))) {
                    if (repairHeader) os.write(ASS_PREFIX);
                    int read;
                    while ((read = is.read(buffer)) != -1) {
                        checkCanceled(() -> canceled);
                        total += read;
                        if (total > payloadLimit) throw new IOException("Download size limit exceeded");
                        os.write(buffer, 0, read);
                    }
                    os.flush();
                }
                if (total == 0L) throw new IOException("Empty download response");
                if (declared > 0L && total != declared) throw new IOException("Download incomplete");
                checkCanceled(() -> canceled);
                try {
                    Files.move(temp, target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                } catch (IOException atomicUnsupported) {
                    Files.move(temp, target.toPath(), StandardCopyOption.REPLACE_EXISTING);
                }
                return target;
            } catch (IOException | RuntimeException e) {
                Files.deleteIfExists(temp);
                throw e;
            } finally {
                activeCall = null;
                Files.deleteIfExists(temp);
            }
        }

        private void execute(@Nullable Call.Factory factory, Callback callback) {
            try {
                File file = executeBlocking(factory);
                if (!canceled) callback.success(file);
            } catch (Exception e) {
                if (canceled) return;
                callback.error(e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
            }
        }

        private static long parseContentLength(@Nullable String header) {
            if (header == null || header.isEmpty()) return -1L;
            try {
                return Long.parseLong(header.trim());
            } catch (NumberFormatException e) {
                return -1L;
            }
        }

        public interface Callback {

            void success(File file);

            void error(String msg);
        }
    }
}
