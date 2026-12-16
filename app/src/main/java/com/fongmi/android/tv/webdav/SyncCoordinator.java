package com.fongmi.android.tv.webdav;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.util.HashMap;
import java.util.Map;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class SyncCoordinator {
    public static final String CHANNEL_WEBDAV = "webdav";
    public static final String CHANNEL_LAN_MESH = "lanmesh";
    public static final ExecutorService SERIAL = Executors.newSingleThreadExecutor();
    private static final Map<String, Integer> APPLYING = new HashMap<>();

    private SyncCoordinator() {}

    public interface Operation<T> { T run() throws Exception; }

    public static boolean isApplying(String channel) {
        synchronized (APPLYING) {
            return APPLYING.getOrDefault(channel, 0) > 0;
        }
    }

    public static <T> T applying(String channel, Operation<T> operation) throws Exception {
        synchronized (APPLYING) {
            APPLYING.put(channel, APPLYING.getOrDefault(channel, 0) + 1);
        }
        try {
            return operation.run();
        } finally {
            synchronized (APPLYING) {
                int remaining = APPLYING.getOrDefault(channel, 0) - 1;
                if (remaining <= 0) APPLYING.remove(channel);
                else APPLYING.put(channel, remaining);
            }
        }
    }

    public static <T> T exclusive(File directory, Operation<T> operation) throws Exception {
        if (!directory.isDirectory() && !directory.mkdirs() && !directory.isDirectory())
            throw new IOException("Cannot create private sync state directory");
        try (RandomAccessFile guard = new RandomAccessFile(new File(directory, ".sync-lock"), "rw");
             FileLock lock = guard.getChannel().tryLock()) {
            if (lock == null) throw new IOException("Another sync run is active");
            return operation.run();
        } catch (OverlappingFileLockException busy) {
            throw new IOException("Another sync run is active", busy);
        }
    }

    public static boolean replaceFile(File source, File target) {
        if (source.renameTo(target)) return true;
        if (!System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win") || !target.isFile()) return false;
        try {
            java.nio.file.Files.move(source.toPath(), target.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            return true;
        } catch (IOException | UnsupportedOperationException | SecurityException ignored) {
            return false;
        }
    }
}
