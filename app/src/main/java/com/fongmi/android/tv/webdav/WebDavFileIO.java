package com.fongmi.android.tv.webdav;

import java.io.*;
import java.security.MessageDigest;

final class WebDavFileIO {
    static final long MAX_FILE = 512L * 1024 * 1024;
    private WebDavFileIO() {}

    static File resolve(File root, String relative) throws IOException {
        if (relative == null || relative.isEmpty() || relative.startsWith("/") || relative.indexOf('\\') >= 0 || relative.indexOf('\0') >= 0)
            throw new IOException("Invalid sync path");
        File base = root.getCanonicalFile();
        File current = base;
        for (String part : relative.split("/", -1)) {
            if (part.isEmpty() || part.equals(".") || part.equals("..")) throw new IOException("Invalid sync path");
            current = new File(current, part);
            if (!current.getAbsolutePath().equals(current.getCanonicalPath())) throw new IOException("Symlink sync path blocked");
        }
        if (!current.getCanonicalPath().startsWith(base.getPath() + File.separator)) throw new IOException("Sync path escapes root");
        return current;
    }

    static String fingerprint(File file) throws IOException {
        if (!file.exists()) {
            File parent = file.getParentFile();
            while (parent != null && !parent.exists()) parent = parent.getParentFile();
            if (parent == null || !parent.canRead()) throw new IOException("Sync source is inaccessible");
            return "";
        }
        if (file.length() > MAX_FILE) throw new IOException("Sync file exceeds 512 MiB; reduce selected files");
        if (!file.isFile() || !file.canRead()) throw new IOException("Sync source is not a readable regular file");
        try (InputStream in = new BufferedInputStream(new FileInputStream(file))) { return copy(in, null); }
    }

    static String stage(File source, File destination) throws IOException {
        long length = source.length(), time = source.lastModified();
        if (length > MAX_FILE) throw new IOException("Sync file exceeds 512 MiB; reduce selected files");
        if (!source.isFile() || !source.canRead()) throw new IOException("Sync source is unreadable");
        String result;
        try (InputStream in = new BufferedInputStream(new FileInputStream(source)); FileOutputStream out = new FileOutputStream(destination)) {
            result = copy(in, out);
            out.getFD().sync();
        }
        if (length != source.length() || time != source.lastModified() || !result.equals(fingerprint(source)))
            throw new IOException("Local file changed during snapshot; retry sync");
        return result;
    }

    static String copy(InputStream in, OutputStream out) throws IOException {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[128 * 1024];
            long size = 0;
            int count;
            while ((count = in.read(buffer)) != -1) {
                if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException("Sync canceled");
                if ((size += count) > MAX_FILE) throw new IOException("Sync file exceeds 512 MiB; reduce selected files");
                digest.update(buffer, 0, count);
                if (out != null) out.write(buffer, 0, count);
            }
            StringBuilder hash = new StringBuilder();
            for (byte b : digest.digest()) hash.append(String.format(java.util.Locale.ROOT, "%02x", b & 255));
            return hash.toString();
        } catch (java.security.GeneralSecurityException e) { throw new IOException("SHA-256 unavailable", e); }
    }

    static boolean matches(File target, String expected) throws IOException { return fingerprint(target).equals(expected); }

    static synchronized boolean replace(File root, String path, File payload, String expected, long modified) throws IOException {
        return replace(root, path, payload, expected, modified, () -> true);
    }

    static synchronized boolean replace(File root, String path, File payload, String expected, long modified, java.util.function.BooleanSupplier allowed) throws IOException {
        return replace(root, path, payload, expected, modified, allowed, null);
    }

    static synchronized boolean replace(File root, String path, File payload, String expected, long modified, java.util.function.BooleanSupplier allowed, File atomicDirectory) throws IOException {
        File target = resolve(root, path);
        if (!matches(target, expected)) return false;
        File parent = target.getParentFile();
        if (!parent.isDirectory() && !parent.mkdirs()) throw new IOException("Cannot create sync destination");
        resolve(root, path);
        File temporaryRoot = atomicDirectory == null ? parent : atomicDirectory;
        if (!temporaryRoot.isDirectory() && !temporaryRoot.mkdirs()) throw new IOException("Cannot create private atomic staging");
        File temp = File.createTempFile(".webdav-", ".stage", temporaryRoot);
        try {
            stage(payload, temp);
            if (modified > 0 && !temp.setLastModified(modified)) throw new IOException("Cannot preserve file timestamp");
            target = resolve(root, path);
            if (!matches(target, expected)) return false;
            if (!allowed.getAsBoolean() || Thread.currentThread().isInterrupted()) throw new InterruptedIOException("WebDAV apply canceled before atomic swap");
            if (!temp.renameTo(target)) throw new IOException("Atomic sync replacement failed");
            return true;
        } finally { if (temp.exists() && !temp.delete()) temp.deleteOnExit(); }
    }

    static synchronized boolean delete(File root, String path, String expected) throws IOException {
        return delete(root, path, expected, () -> true);
    }

    static synchronized boolean delete(File root, String path, String expected, java.util.function.BooleanSupplier allowed) throws IOException {
        File target = resolve(root, path);
        if (!matches(target, expected)) return false;
        if (!allowed.getAsBoolean() || Thread.currentThread().isInterrupted()) throw new InterruptedIOException("WebDAV deletion canceled");
        return !target.exists() || target.delete();
    }
}
