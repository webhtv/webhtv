package com.fongmi.android.tv.player.subtitle;

import android.net.Uri;

import androidx.annotation.Nullable;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.setting.SubtitleTranslationSetting.Service;

import java.io.Closeable;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;

/** Persistent SHA-256 cache for translated subtitle files under no-backup storage. */
final class SubtitleTranslationCache {
    static final String DIR_NAME = "subtitle-translations";
    static final String CACHE_VERSION = "v1";
    static final long MAX_BYTES = 64L * 1024 * 1024;
    static final int MAX_FILES = 128;

    private static final Object LOCK = new Object();
    private static final Map<Path, Integer> RETAINED = new HashMap<>();

    private final File root;
    private final long maxBytes;
    private final int maxFiles;

    SubtitleTranslationCache() {
        this(defaultRoot(), MAX_BYTES, MAX_FILES);
    }

    SubtitleTranslationCache(File root, long maxBytes, int maxFiles) {
        this.root = root;
        this.maxBytes = maxBytes;
        this.maxFiles = maxFiles;
    }

    @Nullable
    static File defaultRoot() {
        App app = App.get();
        if (app == null) return null;
        File base = app.getNoBackupFilesDir();
        return base == null ? null : new File(base, DIR_NAME);
    }

    static String key(Service service, @Nullable String model, String language, String format, byte[] inputBytes) {
        String inputDigest = sha256Hex(inputBytes);
        String normalizedModel = model == null ? "" : model.trim();
        String raw = CACHE_VERSION + "\0" + service.name() + "\0" + normalizedModel + "\0" + language + "\0" + format + "\0" + inputDigest;
        return sha256Hex(raw.getBytes(StandardCharsets.UTF_8));
    }

    static String sha256Hex(byte[] bytes) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(bytes);
            char[] hex = new char[hash.length * 2];
            final char[] digits = "0123456789abcdef".toCharArray();
            for (int i = 0; i < hash.length; i++) {
                int value = hash[i] & 0xff;
                hex[i * 2] = digits[value >>> 4];
                hex[i * 2 + 1] = digits[value & 0x0f];
            }
            return new String(hex);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    @Nullable
    PinnedFile getPinned(String key, String extension) {
        if (root == null) return null;
        synchronized (LOCK) {
            File file = resolveSafe(key + normalizeExtension(extension));
            if (file == null || !file.isFile() || file.length() <= 0) return null;
            Path canonical = canonicalUnderRoot(file);
            if (canonical == null) return null;
            file.setLastModified(System.currentTimeMillis());
            RETAINED.merge(canonical, 1, Integer::sum);
            return new PinnedFile(file, canonical);
        }
    }

    PinnedFile putPinned(String key, String extension, byte[] content) throws IOException {
        if (root == null) throw new IOException("Subtitle translation cache directory unavailable");
        if (content == null || content.length == 0) throw new IOException("Empty translated subtitle");
        if (!root.exists() && !root.mkdirs() && !root.isDirectory()) {
            throw new IOException("Cannot create subtitle translation cache directory");
        }
        if (canonicalDir(root) == null) throw new IOException("Invalid subtitle translation cache directory");
        File target = resolveSafe(key + normalizeExtension(extension));
        if (target == null || canonicalUnderRoot(target) == null) {
            throw new IOException("Invalid subtitle translation cache target");
        }
        File temp = new File(root, ".tmp-" + UUID.randomUUID() + ".part");
        try {
            Files.write(temp.toPath(), content);
            synchronized (LOCK) {
                if (canonicalUnderRoot(target) == null) {
                    throw new IOException("Invalid subtitle translation cache target");
                }
                try {
                    Files.move(temp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                } catch (AtomicMoveNotSupportedException ignored) {
                    Files.move(temp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
                }
                target.setLastModified(System.currentTimeMillis());
                Path canonical = canonicalUnderRoot(target);
                if (canonical == null) throw new IOException("Invalid subtitle translation cache file");
                RETAINED.merge(canonical, 1, Integer::sum);
                pruneLocked(canonical);
                return new PinnedFile(target, canonical);
            }
        } catch (IOException | RuntimeException e) {
            try { Files.deleteIfExists(temp.toPath()); } catch (IOException ignored) {}
            throw e;
        }
    }

    static void retain(@Nullable File file) {
        Path canonical = normalizePath(file);
        if (canonical == null) return;
        synchronized (LOCK) {
            RETAINED.merge(canonical, 1, Integer::sum);
        }
    }

    static void release(@Nullable File file) {
        Path canonical = normalizePath(file);
        if (canonical == null) return;
        releasePath(canonical);
    }

    private static void releasePath(Path canonical) {
        synchronized (LOCK) {
            RETAINED.computeIfPresent(canonical, (k, v) -> v <= 1 ? null : v - 1);
        }
    }

    private void pruneLocked(@Nullable Path keep) {
        if (root == null || !root.isDirectory()) return;
        Path rootPath = canonicalDir(root);
        if (rootPath == null || Files.isSymbolicLink(rootPath)) return;
        List<Entry> entries = new ArrayList<>();
        long totalBytes = 0;
        try (Stream<Path> stream = Files.list(rootPath)) {
            for (Path child : (Iterable<Path>) stream::iterator) {
                if (Files.isSymbolicLink(child) || !Files.isRegularFile(child, LinkOption.NOFOLLOW_LINKS)) continue;
                String name = child.getFileName().toString();
                if (name.startsWith(".tmp-")) continue;
                Path normalized = child.toAbsolutePath().normalize();
                long size = Files.size(normalized);
                long modified = Files.getLastModifiedTime(normalized).toMillis();
                entries.add(new Entry(normalized, size, modified));
                totalBytes += size;
            }
        } catch (IOException ignored) {
            return;
        }
        if (entries.size() <= maxFiles && totalBytes <= maxBytes) return;
        entries.sort(Comparator.comparingLong(Entry::modified).thenComparing(e -> e.path().toString()));
        int count = entries.size();
        for (Entry entry : entries) {
            if (count <= maxFiles && totalBytes <= maxBytes) break;
            if (entry.path().equals(keep) || RETAINED.containsKey(entry.path())) continue;
            try {
                if (Files.deleteIfExists(entry.path())) {
                    totalBytes -= entry.size();
                    count--;
                }
            } catch (IOException ignored) {
            }
        }
    }

    @Nullable
    private File resolveSafe(String fileName) {
        if (root == null || fileName.contains("/") || fileName.contains("\\") || fileName.contains("..")) return null;
        return new File(root, fileName);
    }

    @Nullable
    private Path canonicalUnderRoot(File file) {
        return isWithinCanonicalDirectory(file, root);
    }

    static boolean isWithinDirectory(@Nullable Uri uri, @Nullable File directory) {
        File file = toLocalFile(uri);
        return file != null && isWithinCanonicalDirectory(file, directory) != null;
    }

    @Nullable
    static File toLocalFile(@Nullable Uri uri) {
        if (uri == null) return null;
        String scheme = uri.getScheme();
        String raw = uri.toString();
        if (scheme == null) {
            File file = new File(raw);
            return (raw.startsWith("/") || file.isAbsolute()) ? file : null;
        }
        if (scheme.length() == 1 && raw.length() >= 3 && raw.charAt(1) == ':'
                && (raw.charAt(2) == '\\' || raw.charAt(2) == '/')) {
            File file = new File(raw);
            return file.isAbsolute() ? file : null;
        }
        if ("file".equalsIgnoreCase(scheme)) {
            String host = uri.getHost();
            if (host != null && !host.isEmpty()) return null;
            String path = uri.getPath();
            if (path == null) return null;
            File file = new File(path);
            if (path.startsWith("/") || file.isAbsolute()) return file;
        }
        return null;
    }

    @Nullable
    static Path isWithinCanonicalDirectory(@Nullable File candidate, @Nullable File directory) {
        if (candidate == null || directory == null) return null;
        Path rootPath = canonicalDir(directory);
        if (rootPath == null || Files.isSymbolicLink(rootPath)) return null;
        try {
            Path rawCandidate = candidate.toPath().toAbsolutePath().normalize();
            if (Files.isSymbolicLink(rawCandidate)) return null;
            Path resolvedCandidate = Files.exists(rawCandidate, LinkOption.NOFOLLOW_LINKS)
                    ? rawCandidate.toRealPath()
                    : resolveNonExisting(rawCandidate);
            if (resolvedCandidate == null) return null;
            if (!resolvedCandidate.startsWith(rootPath) || resolvedCandidate.equals(rootPath)) return null;
            Path rel = rootPath.relativize(resolvedCandidate);
            Path probe = rootPath;
            for (Path part : rel) {
                probe = probe.resolve(part);
                if (Files.isSymbolicLink(probe)) return null;
            }
            return resolvedCandidate;
        } catch (IOException | RuntimeException ignored) {
            return null;
        }
    }

    @Nullable
    private static Path resolveNonExisting(Path path) {
        Path parent = path.getParent();
        if (parent == null) return null;
        List<Path> suffix = new ArrayList<>();
        Path cur = path;
        while (cur != null && !Files.exists(cur, LinkOption.NOFOLLOW_LINKS)) {
            suffix.add(cur.getFileName());
            cur = cur.getParent();
        }
        if (cur == null) return path;
        try {
            Path real = cur.toRealPath();
            for (int i = suffix.size() - 1; i >= 0; i--) {
                real = real.resolve(suffix.get(i));
            }
            return real.normalize();
        } catch (IOException | RuntimeException ignored) {
            return path;
        }
    }

    @Nullable
    private static Path canonicalDir(File directory) {
        try {
            Path raw = directory.toPath().toAbsolutePath().normalize();
            if (Files.exists(raw, LinkOption.NOFOLLOW_LINKS)) {
                if (Files.isSymbolicLink(raw)) return null;
                return raw.toRealPath();
            }
            return resolveNonExisting(raw);
        } catch (IOException | RuntimeException ignored) {
            return null;
        }
    }

    @Nullable
    private static Path normalizePath(@Nullable File file) {
        if (file == null) return null;
        try {
            Path raw = file.toPath().toAbsolutePath().normalize();
            return Files.exists(raw, LinkOption.NOFOLLOW_LINKS) ? raw.toRealPath() : resolveNonExisting(raw);
        } catch (IOException | RuntimeException ignored) {
            return null;
        }
    }

    private static String normalizeExtension(String extension) {
        if (extension == null || extension.trim().isEmpty()) return ".vtt";
        String trimmed = extension.trim();
        return trimmed.startsWith(".") ? trimmed : "." + trimmed;
    }

    private record Entry(Path path, long size, long modified) {}

    static final class PinnedFile implements Closeable {
        private final File file;
        private final Path canonical;
        private boolean closed;

        PinnedFile(File file, Path canonical) {
            this.file = file;
            this.canonical = canonical;
        }

        File file() {
            return file;
        }

        @Override
        public void close() {
            if (!closed) {
                closed = true;
                releasePath(canonical);
            }
        }
    }
}
