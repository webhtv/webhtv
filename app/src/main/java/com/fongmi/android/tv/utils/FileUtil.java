package com.fongmi.android.tv.utils;

import android.content.Intent;
import android.net.Uri;
import android.os.StatFs;
import android.text.TextUtils;

import androidx.core.content.FileProvider;

import com.bumptech.glide.Glide;
import com.fongmi.android.tv.App;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.api.loader.BaseLoader;
import com.fongmi.android.tv.impl.Callback;
import com.fongmi.android.tv.service.PlaybackService;
import com.github.catvod.utils.Path;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.net.URLConnection;
import java.text.DecimalFormat;
import java.util.Arrays;
import java.util.Enumeration;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

public class FileUtil {

    public static File getWall(int index) {
        return Path.files("wallpaper_" + index);
    }

    public static File getWallCache() {
        return Path.files("wallpaper_cache");
    }

    public static void openFile(File file) {
        Intent intent = new Intent(Intent.ACTION_VIEW);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        intent.setDataAndType(getShareUri(file), FileUtil.getMimeType(file.getName()));
        App.get().startActivity(intent);
    }

    public static void gzipCompress(File target) {
        byte[] buffer = new byte[16384];
        try (FileInputStream is = new FileInputStream(target); GZIPOutputStream os = new GZIPOutputStream(new FileOutputStream(target.getAbsolutePath() + ".gz"))) {
            int read;
            while ((read = is.read(buffer)) > 0) os.write(buffer, 0, read);
        } catch (IOException e) {
            e.printStackTrace();
        } finally {
            Path.clear(target);
        }
    }

    public static void gzipDecompress(File target, File path) {
        byte[] buffer = new byte[16384];
        try (GZIPInputStream is = new GZIPInputStream(new BufferedInputStream(new FileInputStream(target))); BufferedOutputStream os = new BufferedOutputStream(new FileOutputStream(path))) {
            int read;
            while ((read = is.read(buffer)) != -1) os.write(buffer, 0, read);
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    public static void zipDecompress(File target, File path) {
        try (ZipFile zip = new ZipFile(target)) {
            Enumeration<?> entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = (ZipEntry) entries.nextElement();
                File out = new File(path, entry.getName());
                if (entry.isDirectory()) out.mkdirs();
                else Path.copy(zip.getInputStream(entry), out);
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    private static final Set<String> SAFE_CACHE_DIRS = new LinkedHashSet<>(Arrays.asList(
            "exo", "mpv_hls", "mpv-demuxer-cache", "mpv_lut_shaders", "fontconfig",
            "image_manager_disk_cache", "epg", "lyrics", "karaoke_tracks",
            "webhome_ext", "webhome_raw", "jpa", "thunder", "login-state-learning"
    ));
    private static final Set<String> PLAYBACK_CACHE_DIRS = Set.of("exo", "mpv_hls", "mpv-demuxer-cache");
    private static final Set<String> PLUGIN_CACHE_DIRS = Set.of("jar", "js", "py");
    private static final Set<String> SAFE_TEMP_SUFFIXES = Set.of(".apk", ".zip", ".tmp", ".log");

    public static void clearCache(Callback callback) {
        clearCache(false, callback);
    }

    public static void clearCache(boolean includePlugins, Callback callback) {
        try {
            Glide.get(App.get()).clearMemory();
        } catch (Throwable ignored) {
        }
        Task.execute(() -> {
            clearSafeCache(Path.cache(), PlaybackService.isRunning(), includePlugins);
            if (includePlugins) {
                BaseLoader.get().clear();
            }
            App.post(callback::success);
        });
    }

    public static void clearSafeCache(File cacheRoot, boolean playbackRunning, boolean includePlugins) {
        if (cacheRoot == null || !cacheRoot.exists()) return;
        for (String dirName : SAFE_CACHE_DIRS) {
            if (playbackRunning && PLAYBACK_CACHE_DIRS.contains(dirName)) continue;
            if ("image_manager_disk_cache".equals(dirName)) {
                try {
                    Glide.get(App.get()).clearDiskCache();
                } catch (Throwable ignored) {
                }
            }
            Path.clear(new File(cacheRoot, dirName));
        }
        if (includePlugins) {
            for (String pluginDir : PLUGIN_CACHE_DIRS) {
                Path.clear(new File(cacheRoot, pluginDir));
            }
        }
        File[] children = cacheRoot.listFiles();
        if (children == null) return;
        for (File child : children) {
            if (child == null || !child.isFile()) continue;
            if (isSafeTempFile(child.getName())) Path.clear(child);
        }
    }

    public static void getCacheSize(Callback callback) {
        Task.execute(() -> {
            String usage = byteCountToDisplaySize(getSafeCacheSize(Path.cache()));
            App.post(() -> callback.success(usage));
        });
    }

    public static long getSafeCacheSize(File cacheRoot) {
        if (cacheRoot == null || !cacheRoot.exists()) return 0;
        long total = 0;
        for (String dirName : SAFE_CACHE_DIRS) {
            total += getDirectorySize(new File(cacheRoot, dirName));
        }
        File[] children = cacheRoot.listFiles();
        if (children == null) return total;
        for (File child : children) {
            if (child != null && child.isFile() && isSafeTempFile(child.getName())) {
                total += child.length();
            }
        }
        return total;
    }

    private static boolean isSafeTempFile(String name) {
        if (name == null || name.isEmpty()) return false;
        String lower = name.toLowerCase(Locale.ROOT);
        for (String suffix : SAFE_TEMP_SUFFIXES) {
            if (lower.endsWith(suffix)) return true;
        }
        return false;
    }

    public static long getDirectorySize(File dir) {
        long size = 0;
        if (dir == null) return 0;
        if (dir.isDirectory()) {
            for (File file : Path.list(dir)) {
                long child = getDirectorySize(file);
                if (size > Long.MAX_VALUE - child) return Long.MAX_VALUE;
                size += child;
            }
        }
        else size = dir.length();
        return size;
    }

    public static long getAvailableStorageSpace(File file) {
        return getStorageSpace(file).availableBytes();
    }

    public static StorageSpace getStorageSpace(File file) {
        try {
            File target = existingPath(file);
            if (target == null) return StorageSpace.unavailable();
            StatFs stat = new StatFs(target.getAbsolutePath());
            return StorageSpace.of(stat.getAvailableBytes(), stat.getTotalBytes());
        } catch (Exception e) {
            return StorageSpace.unavailable();
        }
    }

    private static File existingPath(File file) {
        File target = file;
        while (target != null && !target.exists()) target = target.getParentFile();
        return target;
    }

    public record StorageSpace(boolean available, long availableBytes, long totalBytes) {

        public static StorageSpace of(long availableBytes, long totalBytes) {
            boolean valid = availableBytes >= 0 && totalBytes > 0 && availableBytes <= totalBytes;
            return valid ? new StorageSpace(true, availableBytes, totalBytes) : unavailable();
        }

        public static StorageSpace unavailable() {
            return new StorageSpace(false, 0, 0);
        }
    }

    public static Uri getShareUri(String path) {
        if (path == null) return null;
        File file = com.github.catvod.utils.Path.local(path);
        return file != null ? getShareUri(file) : null;
    }

    public static Uri getShareUri(File file) {
        return FileProvider.getUriForFile(App.get(), App.get().getPackageName() + ".provider", file);
    }

    private static String getMimeType(String fileName) {
        String mimeType = URLConnection.guessContentTypeFromName(fileName);
        return TextUtils.isEmpty(mimeType) ? "*/*" : mimeType;
    }

    public static String byteCountToDisplaySize(long size) {
        if (size <= 0) return ResUtil.getString(R.string.none);
        String[] units = new String[]{"bytes", "KB", "MB", "GB", "TB"};
        int digitGroups = (int) (Math.log10(size) / Math.log10(1024));
        return new DecimalFormat("#,##0.#").format(size / Math.pow(1024, digitGroups)) + " " + units[digitGroups];
    }

    public static void deleteEpgDir() {
        synchronized (com.fongmi.android.tv.api.parser.EpgParser.SYNC_LOCK) {
            File epgDir = new File(Path.files(), "epg");
            if (!epgDir.exists()) return;
            deleteRecursive(epgDir);
        }
    }

    private static boolean deleteRecursive(File file) {
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) {
                for (File child : children) deleteRecursive(child);
            }
        }
        return file.delete();
    }
}
