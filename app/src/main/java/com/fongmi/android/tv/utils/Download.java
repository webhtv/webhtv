package com.fongmi.android.tv.utils;

import com.fongmi.android.tv.App;
import com.github.catvod.net.OkHttp;
import com.github.catvod.utils.Path;
import com.google.common.net.HttpHeaders;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.net.SocketTimeoutException;
import java.nio.file.AccessDeniedException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.Locale;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicLong;

import okhttp3.Response;

public class Download {

    private static final AtomicLong TEMP_SEQ = new AtomicLong();

    private final File file;
    private final String url;
    private Callback callback;
    private Future<?> future;
    private String tag;
    private volatile boolean canceled;

    public static Download create(String url, File file) {
        return new Download(url, file);
    }

    public Download(String url, File file) {
        this.tag = url;
        this.url = url;
        this.file = file;
    }

    public Download tag(String tag) {
        this.tag = tag;
        return this;
    }

    public File get() {
        doInBackground();
        return file;
    }

    public void start(Callback callback) {
        this.callback = callback;
        this.canceled = false;
        future = Task.submit(this::doInBackground);
    }

    public Download cancel() {
        canceled = true;
        if (future != null) future.cancel(true);
        OkHttp.cancel(tag);
        future = null;
        return this;
    }

    private File tempFile() {
        File parent = file.getParentFile();
        String name = file.getName() + ".tmp." + Thread.currentThread().getId() + "." + TEMP_SEQ.incrementAndGet();
        return parent == null ? new File(name) : new File(parent, name);
    }

    public static void moveAtomically(File source, File target) throws IOException {
        moveAtomically(source, target, isWindowsOs());
    }

    static void moveAtomically(File source, File target, boolean allowReadOnlyTargetFallback) throws IOException {
        if (source == null || !source.exists()) throw new IOException("Source file missing: " + source);
        File parent = target.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs() && !parent.isDirectory()) {
            throw new IOException("Failed to create parent directory: " + parent);
        }
        try {
            moveOnce(source, target);
        } catch (AccessDeniedException e) {
            if (!allowReadOnlyTargetFallback) throw e;
            // Windows NTFS refuses replacing a read-only target; Android/Linux POSIX rename(2)
            // replaces the directory entry without ever mutating an open read-only DEX inode.
            if (target.exists()) target.setWritable(true);
            moveOnce(source, target);
        }
    }

    static boolean isWindowsOs() {
        return isWindowsOs(System.getProperty("os.name"));
    }

    static boolean isWindowsOs(String osName) {
        return osName != null && osName.trim().toLowerCase(Locale.ROOT).startsWith("win");
    }

    private static void moveOnce(File source, File target) throws IOException {
        try {
            Files.move(source.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(source.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private void doInBackground() {
        File temp = tempFile();
        try (Response res = OkHttp.newCall(url, tag).execute()) {
            if (!res.isSuccessful()) throw new IOException("Download failed: HTTP " + res.code());
            if (res.body() == null) throw new IOException("Download failed: empty response");
            boolean completed = download(res.body().byteStream(), getLength(res), temp);
            if (!completed || canceled || Thread.currentThread().isInterrupted()) {
                Path.clear(temp);
                if (callback == null) throw new InterruptedIOException("Download canceled");
                return;
            }
            moveAtomically(temp, file);
            if (callback != null) App.post(() -> {
                if (!canceled) callback.success(file);
            });
        } catch (Exception e) {
            Path.clear(temp);
            if (canceled || isCanceled(e)) {
                if (callback == null) throw new RuntimeException("Download canceled", new InterruptedIOException("Download canceled"));
                return;
            }
            if (callback != null) App.post(() -> callback.error(e.getMessage()));
            else throw new RuntimeException(e.getMessage(), e);
        }
    }

    private boolean download(InputStream is, long length, File target) throws IOException {
        try (BufferedInputStream input = new BufferedInputStream(is); FileOutputStream os = new FileOutputStream(Path.create(target))) {
            byte[] buffer = new byte[16384];
            int readBytes;
            int lastProgress = -1;
            long totalBytes = 0;
            long startTime = System.currentTimeMillis();
            long lastNotifyTime = startTime;
            long lastNotifyBytes = 0;
            if (callback != null) App.post(() -> callback.progress(length > 0 ? 0 : -1, 0, length, 0, 0));
            while ((readBytes = input.read(buffer)) != -1) {
                if (canceled || Thread.currentThread().isInterrupted()) return false;
                totalBytes += readBytes;
                os.write(buffer, 0, readBytes);
                if (callback == null) continue;
                long now = System.currentTimeMillis();
                int progress = length > 0 ? (int) (totalBytes * 100.0 / length) : -1;
                boolean shouldNotify = progress != lastProgress || now - lastNotifyTime >= 1000;
                if (!shouldNotify) continue;
                long deltaTime = Math.max(1, now - lastNotifyTime);
                long speed = (totalBytes - lastNotifyBytes) * 1000 / deltaTime;
                long elapsed = now - startTime;
                lastProgress = progress;
                lastNotifyTime = now;
                lastNotifyBytes = totalBytes;
                long bytes = totalBytes;
                long total = length;
                App.post(() -> callback.progress(progress, bytes, total, speed, elapsed));
            }
            if (length > 0 && totalBytes != length) throw new IOException("Download incomplete");
            return !canceled;
        }
    }

    private boolean isCanceled(Exception e) {
        if (Thread.currentThread().isInterrupted()) return true;
        if (e instanceof SocketTimeoutException || e.getCause() instanceof SocketTimeoutException) return false;
        if (e instanceof InterruptedIOException || e.getCause() instanceof InterruptedIOException) return true;
        String message = e.getMessage();
        return "Canceled".equals(message) || "Socket closed".equals(message);
    }

    private long getLength(Response res) {
        try {
            String header = res.header(HttpHeaders.CONTENT_LENGTH);
            return header != null ? Long.parseLong(header) : -1;
        } catch (Exception e) {
            return -1;
        }
    }

    public interface Callback {

        void progress(int progress);

        default void progress(int progress, long bytes, long total, long speed, long elapsed) {
            progress(progress);
        }

        void error(String msg);

        void success(File file);
    }
}
