package com.fongmi.android.tv.player.danmaku;

import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.graphics.Typeface;
import android.net.Uri;
import android.provider.OpenableColumns;
import android.text.TextUtils;
import android.util.LruCache;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.github.catvod.utils.Path;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.io.InterruptedIOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.security.DigestInputStream;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class DanmakuFonts {

    public static final String MPV_PREFIX = "mpv:";
    public static final String LEGACY_PREFIX = "legacy:";
    static final long MAX_FILE_BYTES = 32L * 1024 * 1024;
    private static final int COPY_BUFFER_SIZE = 64 * 1024;
    private static final int MAX_NAME_LENGTH = 48;
    private static final int TYPEFACE_CACHE_SIZE = 12;
    private static final int SFNT_TRUETYPE = 0x00010000;
    private static final int SFNT_OTTO = 0x4F54544F;
    private static final int SFNT_TRUE = 0x74727565;
    private static final int SFNT_TYP1 = 0x74797031;
    private static final int TAG_NAME = 0x6E616D65;
    private static final Object CACHE_LOCK = new Object();
    private static final Object IMPORT_LOCK = new Object();
    private static final LruCache<String, Metadata> METADATA_CACHE = new LruCache<>(TYPEFACE_CACHE_SIZE);
    private static final LruCache<String, Typeface> TYPEFACE_CACHE = new LruCache<>(TYPEFACE_CACHE_SIZE);

    public record Entry(String storageKey, String displayName, String sourceLabel, File file, @Nullable Typeface typeface) {
    }

    private record Metadata(long length, long lastModified, String digest, String cacheKey, String displayName) {
        boolean matches(long length, long lastModified, String digest) {
            return this.length == length && this.lastModified == lastModified && this.digest.equals(digest);
        }
    }

    private DanmakuFonts() {
    }

    public static File getPrimaryDirectory() {
        File directory = new File(Path.files(), "fonts");
        ensureDirectory(directory);
        return directory;
    }

    public static File getLegacyDirectory() {
        return new File(Path.root(), "TV/fonts");
    }
    @Nullable
    public static File getMpvDirectory() {
        try {
            File dir = new File(Path.files(), "mpv/fonts");
            return dir.isDirectory() ? dir : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    public static List<Entry> listEntries() {
        List<Entry> result = listEntries(getPrimaryDirectory(), getMpvDirectory());
        File legacy = getLegacyDirectory();
        if (!sameDirectory(getPrimaryDirectory(), legacy)) scanDirectory(legacy, LEGACY_PREFIX, "TV/fonts", result);
        return result;
    }

    public static List<Entry> listEntries(@Nullable File primaryDir, @Nullable File mpvDir) {
        List<Entry> result = new ArrayList<>();
        if (primaryDir != null) scanDirectory(primaryDir, "", "", result);
        if (mpvDir != null && !sameDirectory(primaryDir, mpvDir)) {
            scanDirectory(mpvDir, MPV_PREFIX, "mpv/fonts", result);
        }
        return result;
    }

    @NonNull
    public static Typeface resolveTypeface(@Nullable String storageKey) {
        if (TextUtils.isEmpty(storageKey)) return Typeface.DEFAULT;
        if (storageKey.startsWith(LEGACY_PREFIX)) return load(getLegacyDirectory(), storageKey.substring(LEGACY_PREFIX.length()));
        if (storageKey.startsWith(MPV_PREFIX)) {
            File mpvDir = getMpvDirectory();
            return mpvDir == null ? Typeface.DEFAULT : load(mpvDir, storageKey.substring(MPV_PREFIX.length()));
        }
        Typeface primary = load(getPrimaryDirectory(), storageKey);
        return primary == Typeface.DEFAULT ? load(getLegacyDirectory(), storageKey) : primary;
    }

    @NonNull
    public static Typeface load(@Nullable File directory, @Nullable String fileName) {
        File file = resolveContainedFile(directory, fileName);
        if (file == null) return Typeface.DEFAULT;
        Typeface typeface = loadValidatedFile(file);
        return typeface != null ? typeface : Typeface.DEFAULT;
    }

    public static Entry importFromUri(@NonNull Context context, @NonNull Uri uri) throws IOException {
        return importFromUri(context, getPrimaryDirectory(), uri);
    }

    public static Entry importFromUri(@NonNull Context context, @NonNull Uri uri, ImportCancellation cancellation) throws IOException {
        String name = queryDisplayName(context, uri);
        cancellation.check();
        try (InputStream input = openUri(context, uri)) {
            cancellation.attach(input);
            Entry imported = importStream(getPrimaryDirectory(), input, name);
            cancellation.check();
            return imported;
        } finally { cancellation.detach(); }
    }

    public static final class ImportCancellation {
        private final AtomicBoolean canceled = new AtomicBoolean();
        private final AtomicReference<InputStream> source = new AtomicReference<>();
        private void check() throws InterruptedIOException {
            if (canceled.get() || Thread.currentThread().isInterrupted()) throw new InterruptedIOException("Canceled");
        }
        private void attach(InputStream stream) throws IOException {
            source.set(stream);
            if (canceled.get()) { cancel(); check(); }
        }
        private void detach() { source.set(null); }
        public void cancel() {
            canceled.set(true);
            InputStream stream = source.getAndSet(null);
            if (stream != null) try { stream.close(); } catch (IOException ignored) { }
        }
    }

    public static Entry importFromUri(@NonNull Context context, @NonNull File directory, @NonNull Uri uri) throws IOException {
        String suggestedName = queryDisplayName(context, uri);
        try (InputStream input = openUri(context, uri)) {
            return importStream(directory, input, suggestedName);
        }
    }

    public static Entry importStream(@NonNull File directory, @NonNull InputStream input, @Nullable String suggestedName) throws IOException {
        if (!ensureDirectory(directory)) throw new IOException("Unable to prepare font directory");
        File temporary = File.createTempFile(".danmaku-font-", ".tmp", directory);
        try {
            byte[] sha256 = copyBounded(input, temporary);
            int magic = readSfntMagic(temporary);
            if (!isSupportedMagic(magic) || !isValidSfntFont(temporary)) {
                throw new IOException("Unsupported font file");
            }
            Typeface typeface = createTypefaceSafe(temporary);
            if (typeface == null) throw new IOException("Unsupported font file");
            synchronized (IMPORT_LOCK) {
                Entry duplicate = findDuplicate(directory, sha256);
                if (duplicate != null) { cacheLoaded(duplicate.file(), duplicate.displayName(), typeface, hexDigest(sha256)); return duplicate; }
                if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException("Canceled");
                String defaultExt = magic == SFNT_OTTO ? ".otf" : ".ttf";
                String safeName = sanitizeFileName(suggestedName, defaultExt);
                File target = nextAvailableFile(directory, safeName);
                if (!temporary.renameTo(target)) throw new IOException("Unable to install font");
                File canonical = target.getCanonicalFile();
                String displayName = readDisplayName(canonical);
                cacheLoaded(canonical, displayName, typeface, hexDigest(sha256));
                return new Entry(canonical.getName(), displayName, "", canonical, typeface);
            }
        } finally {
            if (temporary.exists()) temporary.delete();
        }
    }

    public static boolean isSafeFileName(@Nullable String fileName) {
        if (fileName == null || fileName.isEmpty() || fileName.length() > 128) return false;
        if (fileName.startsWith(".") || fileName.contains("..")) return false;
        for (int i = 0; i < fileName.length(); i++) {
            char c = fileName.charAt(i);
            if (c == '/' || c == '\\' || c < 0x20 || c == 0x7F) return false;
        }
        return hasSupportedExtension(fileName);
    }

    public static boolean hasSupportedExtension(@Nullable String name) {
        if (name == null) return false;
        String lower = name.toLowerCase(Locale.ROOT);
        return lower.endsWith(".ttf") || lower.endsWith(".otf");
    }

    private static void scanDirectory(File directory, String keyPrefix, String sourceLabel, List<Entry> out) {
        if (!directory.isDirectory()) return;
        File[] files = directory.listFiles(file -> file.isFile() && isSafeFileName(file.getName()));
        if (files == null || files.length == 0) return;
        Arrays.sort(files, Comparator.comparing(File::getName, String.CASE_INSENSITIVE_ORDER));
        for (File file : files) {
            File contained = resolveContainedFile(directory, file.getName());
            if (contained == null) continue;
            Typeface typeface = loadValidatedFile(contained);
            if (typeface == null) continue;
            String displayName = getDisplayName(contained);
            out.add(new Entry(keyPrefix + contained.getName(), displayName, sourceLabel, contained, typeface));
        }
    }

    @Nullable
    private static File resolveContainedFile(@Nullable File directory, @Nullable String fileName) {
        if (directory == null || !isSafeFileName(fileName)) return null;
        try {
            File canonicalDir = directory.getCanonicalFile();
            File candidate = new File(canonicalDir, fileName).getCanonicalFile();
            if (!canonicalDir.equals(candidate.getParentFile())) return null;
            if (!candidate.isFile() || !candidate.canRead()) {
                invalidatePath(candidate.getPath());
                return null;
            }
            long length = candidate.length();
            if (length <= 0L || length > MAX_FILE_BYTES) {
                invalidatePath(candidate.getPath());
                return null;
            }
            return candidate;
        } catch (IOException | SecurityException e) {
            return null;
        }
    }

    @Nullable
    private static Typeface loadValidatedFile(File file) {
        String path = file.getPath();
        long length = file.length();
        long modified = file.lastModified();
        byte[] hash = sha256(file);
        if (hash == null) { invalidatePath(path); return null; }
        String digest = hexDigest(hash);
        synchronized (CACHE_LOCK) {
            Metadata cached = METADATA_CACHE.get(path);
            if (cached != null && cached.matches(length, modified, digest)) {
                Typeface face = TYPEFACE_CACHE.get(cached.cacheKey());
                if (face != null) return face;
            } else if (cached != null) {
                TYPEFACE_CACHE.remove(cached.cacheKey());
                METADATA_CACHE.remove(path);
            }
        }
        if (!isValidSfntFont(file)) {
            invalidatePath(path);
            return null;
        }
        Typeface face = createTypefaceSafe(file);
        if (face == null) {
            invalidatePath(path);
            return null;
        }
        String displayName = readDisplayName(file);
        cacheLoaded(file, displayName, face, digest);
        return face;
    }

    private static String getDisplayName(File file) {
        synchronized (CACHE_LOCK) {
            Metadata cached = METADATA_CACHE.get(file.getPath());
            if (cached != null && cached.length() == file.length() && cached.lastModified() == file.lastModified()) {
                return cached.displayName();
            }
        }
        return readDisplayName(file);
    }

    private static void cacheLoaded(File file, String displayName, Typeface face, String digest) {
        String path = file.getPath();
        long length = file.length();
        long modified = file.lastModified();
        String cacheKey = path + ":" + digest;
        synchronized (CACHE_LOCK) {
            Metadata old = METADATA_CACHE.put(path, new Metadata(length, modified, digest, cacheKey, displayName));
            if (old != null && !old.cacheKey().equals(cacheKey)) TYPEFACE_CACHE.remove(old.cacheKey());
            TYPEFACE_CACHE.put(cacheKey, face);
        }
    }

    private static void invalidatePath(String path) {
        synchronized (CACHE_LOCK) {
            Metadata old = METADATA_CACHE.remove(path);
            if (old != null) TYPEFACE_CACHE.remove(old.cacheKey());
        }
    }

    @Nullable
    private static Typeface createTypefaceSafe(File file) {
        try {
            Typeface typeface = Typeface.createFromFile(file);
            return typeface == null || typeface == Typeface.DEFAULT ? null : typeface;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static boolean isSupportedMagic(int magic) {
        return magic == SFNT_TRUETYPE || magic == SFNT_OTTO || magic == SFNT_TRUE || magic == SFNT_TYP1;
    }

    private static int readSfntMagic(File file) {
        try (RandomAccessFile raf = new RandomAccessFile(file, "r")) {
            if (raf.length() < 12) return 0;
            return raf.readInt();
        } catch (IOException e) {
            return 0;
        }
    }

    private static boolean isValidSfntFont(File file) {
        long length = file.length();
        if (length < 12 || length > MAX_FILE_BYTES) return false;
        try (RandomAccessFile raf = new RandomAccessFile(file, "r")) {
            int magic = raf.readInt();
            if (!isSupportedMagic(magic)) return false;
            int numTables = raf.readUnsignedShort();
            return numTables > 0 && numTables <= 256 && length >= 12L + (long) numTables * 16L;
        } catch (IOException e) {
            return false;
        }
    }

    private static String readDisplayName(File file) {
        String parsed = readSfntFamilyName(file);
        if (!TextUtils.isEmpty(parsed)) return parsed;
        String name = file.getName();
        int dot = name.lastIndexOf('.');
        return dot > 0 ? name.substring(0, dot) : name;
    }

    @Nullable
    private static String readSfntFamilyName(File file) {
        try (RandomAccessFile raf = new RandomAccessFile(file, "r")) {
            long fileLength = raf.length();
            if (fileLength < 12 || fileLength > MAX_FILE_BYTES) return null;
            int magic = raf.readInt();
            if (!isSupportedMagic(magic)) return null;
            int numTables = raf.readUnsignedShort();
            if (numTables <= 0 || numTables > 256 || fileLength < 12L + (long) numTables * 16L) return null;
            raf.seek(12);
            long nameOffset = -1;
            long nameLength = 0;
            for (int i = 0; i < numTables; i++) {
                int tag = raf.readInt();
                raf.readInt();
                long offset = raf.readInt() & 0xFFFFFFFFL;
                long len = raf.readInt() & 0xFFFFFFFFL;
                if (tag == TAG_NAME) {
                    nameOffset = offset;
                    nameLength = len;
                    break;
                }
            }
            if (nameOffset < 0 || nameLength < 6 || nameOffset + nameLength > fileLength) return null;
            raf.seek(nameOffset);
            raf.readUnsignedShort();
            int count = raf.readUnsignedShort();
            int stringOffset = raf.readUnsignedShort();
            if (count <= 0 || count > 2048 || 6L + (long) count * 12L > nameLength) return null;
            String family = null;
            String preferred = null;
            for (int i = 0; i < count; i++) {
                int platformId = raf.readUnsignedShort();
                raf.readUnsignedShort();
                raf.readUnsignedShort();
                int nameId = raf.readUnsignedShort();
                int len = raf.readUnsignedShort();
                int offset = raf.readUnsignedShort();
                if (nameId != 1 && nameId != 16) continue;
                if (len <= 0 || len > 512) continue;
                long pos = nameOffset + stringOffset + offset;
                if (pos < nameOffset || pos + len > nameOffset + nameLength) continue;
                long saved = raf.getFilePointer();
                raf.seek(pos);
                byte[] bytes = new byte[len];
                raf.readFully(bytes);
                raf.seek(saved);
                String value = decodeName(platformId, bytes);
                if (TextUtils.isEmpty(value)) continue;
                if (nameId == 16 && (preferred == null || platformId == 3)) preferred = value;
                else if (nameId == 1 && (family == null || platformId == 3)) family = value;
            }
            return preferred != null ? preferred : family;
        } catch (IOException e) {
            return null;
        }
    }

    @Nullable
    private static String decodeName(int platformId, byte[] bytes) {
        String raw = (platformId == 3 || platformId == 0)
                ? new String(bytes, StandardCharsets.UTF_16BE)
                : new String(bytes, StandardCharsets.ISO_8859_1);
        String trimmed = raw.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static InputStream openUri(Context context, Uri uri) throws IOException {
        if (ContentResolver.SCHEME_FILE.equalsIgnoreCase(uri.getScheme()) && uri.getPath() != null) {
            return new FileInputStream(new File(uri.getPath()));
        }
        InputStream stream = context.getContentResolver().openInputStream(uri);
        if (stream == null) throw new IOException("Unable to open selected font");
        return stream;
    }

    @Nullable
    private static String queryDisplayName(Context context, Uri uri) {
        if (ContentResolver.SCHEME_FILE.equalsIgnoreCase(uri.getScheme())) {
            return uri.getLastPathSegment();
        }
        try (Cursor cursor = context.getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                int col = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (col >= 0) return cursor.getString(col);
            }
        } catch (Throwable ignored) {
        }
        return uri.getLastPathSegment();
    }

    private static byte[] copyBounded(InputStream input, File target) throws IOException {
        MessageDigest digest = newSha256();
        try (FileOutputStream fos = new FileOutputStream(target); DigestOutputStream out = new DigestOutputStream(fos, digest)) {
            byte[] buffer = new byte[COPY_BUFFER_SIZE];
            long total = 0L;
            int read;
            while ((read = input.read(buffer)) != -1) {
                if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException("Canceled");
                total += read;
                if (total > MAX_FILE_BYTES) throw new IOException("Font file exceeds 32 MB limit");
                out.write(buffer, 0, read);
            }
            out.flush();
            fos.getFD().sync();
        }
        return digest.digest();
    }

    @Nullable
    private static Entry findDuplicate(File directory, byte[] sha256) {
        File[] files = directory.listFiles(file -> file.isFile() && isSafeFileName(file.getName()));
        if (files == null) return null;
        for (File file : files) {
            File contained = resolveContainedFile(directory, file.getName());
            if (contained == null) continue;
            if (Arrays.equals(sha256, sha256(contained))) {
                Typeface face = loadValidatedFile(contained);
                if (face != null) return new Entry(contained.getName(), getDisplayName(contained), "", contained, face);
            }
        }
        return null;
    }

    @Nullable
    private static byte[] sha256(File file) {
        MessageDigest digest = newSha256();
        try (DigestInputStream in = new DigestInputStream(new FileInputStream(file), digest)) {
            byte[] buffer = new byte[COPY_BUFFER_SIZE];
            while (in.read(buffer) != -1) {
                if (Thread.currentThread().isInterrupted()) return null;
            }
            return digest.digest();
        } catch (IOException e) {
            return null;
        }
    }

    private static String hexDigest(byte[] digest) {
        StringBuilder value = new StringBuilder(digest.length * 2);
        for (byte b : digest) value.append(Character.forDigit((b >>> 4) & 15, 16)).append(Character.forDigit(b & 15, 16));
        return value.toString();
    }

    private static MessageDigest newSha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String sanitizeFileName(@Nullable String raw, String defaultExt) {
        String base = raw == null ? "" : raw.trim();
        int slash = Math.max(base.lastIndexOf('/'), base.lastIndexOf('\\'));
        if (slash >= 0) base = base.substring(slash + 1);
        String ext = defaultExt;
        String lower = base.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".ttf")) {
            ext = ".ttf";
            base = base.substring(0, base.length() - 4);
        } else if (lower.endsWith(".otf")) {
            ext = ".otf";
            base = base.substring(0, base.length() - 4);
        }
        StringBuilder clean = new StringBuilder();
        for (int i = 0; i < base.length() && clean.length() < MAX_NAME_LENGTH; i++) {
            char c = base.charAt(i);
            if (Character.isLetterOrDigit(c) || c == '-' || c == '_' || c == ' ') clean.append(c);
            else clean.append('_');
        }
        String stem = clean.toString().trim().replaceAll("^\\.+", "");
        if (stem.isEmpty()) stem = "danmaku-font";
        return stem + ext;
    }

    private static File nextAvailableFile(File directory, String fileName) {
        File candidate = new File(directory, fileName);
        if (!candidate.exists()) return candidate;
        int dot = fileName.lastIndexOf('.');
        String stem = dot > 0 ? fileName.substring(0, dot) : fileName;
        String ext = dot > 0 ? fileName.substring(dot) : ".ttf";
        for (int index = 2; index < 1000; index++) {
            File next = new File(directory, stem + "-" + index + ext);
            if (!next.exists()) return next;
        }
        return new File(directory, stem + "-" + System.currentTimeMillis() + ext);
    }

    private static boolean ensureDirectory(File dir) {
        return dir != null && (dir.isDirectory() || dir.mkdirs());
    }

    private static boolean sameDirectory(@Nullable File a, @Nullable File b) {
        if (a == null || b == null) return false;
        try {
            return a.getCanonicalFile().equals(b.getCanonicalFile());
        } catch (IOException e) {
            return a.getAbsoluteFile().equals(b.getAbsoluteFile());
        }
    }
}
