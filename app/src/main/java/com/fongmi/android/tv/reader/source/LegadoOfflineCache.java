package com.fongmi.android.tv.reader.source;

import android.text.TextUtils;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.reader.ReaderBook;
import com.fongmi.android.tv.reader.ReaderBookStore;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;

/**
 * 在线书的离线正文缓存。
 *
 * <p>放在 {@code filesDir/reader_offline}，不进 {@code cacheDir}，因此系统或应用的自动清理
 * 永远不会碰它；只有书架手动删除这本书时才删除对应目录。</p>
 */
public final class LegadoOfflineCache {

    // 缓存键只有「书 id + 章节序号」，跟 Legado 一样不掺规则指纹：规则改了不换键、不作废缓存，
    // 净化在读取时做。只有缓存内容格式变了才换根目录。
    // v4：内容是「纯文本正文，一段一行，行首无缩进」，渲染（缩进 + <p>）在读取时做；
    //     v3 的 HTML 缓存不丢，首次读到就地转成纯文本再写回 v4，不联网、不重新拉取。
    private static final String ROOT_NAME = "reader_offline_v4";
    /** 上一代缓存：只在读取时迁移，迁移完删除对应章节文件。 */
    private static final String PREV_ROOT_NAME = "reader_offline_v3";
    private static final String[] LEGACY_ROOTS = {"reader_offline_v2", "reader_offline"};
    private static boolean legacyCleared = false;

    private LegadoOfflineCache() {
    }

    public static File root() {
        File root = new File(App.get().getFilesDir(), ROOT_NAME);
        if (!root.exists()) root.mkdirs();
        clearLegacy();
        return root;
    }

    /** 旧格式缓存已经不兼容，第一次用到缓存时顺手清掉，不占用户的存储。 */
    private static void clearLegacy() {
        if (legacyCleared) return;
        legacyCleared = true;
        // 旧缓存可能很大，清理放到后台，不要卡住打开章节。
        new Thread(() -> {
            for (String name : LEGACY_ROOTS) delete(new File(App.get().getFilesDir(), name));
        }, "reader-cache-legacy").start();
    }

    public static File dir(String bookId) {
        File dir = new File(root(), safe(bookId));
        if (!dir.exists()) dir.mkdirs();
        return dir;
    }

    public static File file(String bookId, int index) {
        return new File(dir(bookId), "chapter_" + Math.max(0, index) + ".txt");
    }

    public static boolean hasChapter(String bookId, int index) {
        File file = file(bookId, index);
        if (file.isFile() && file.length() > 0) return true;
        // 上一代缓存还没迁移也算“有缓存”，否则书架会显示 0 章、缓存整本还会重复下载。
        File prev = new File(prevDir(bookId), "chapter_" + Math.max(0, index) + ".txt");
        return prev.isFile() && prev.length() > 0;
    }

    /** 上一代（v3，HTML 正文）缓存。读取方负责转成纯文本并写回 v4。 */
    public static String readPrev(String bookId, int index) {
        return read(new File(prevDir(bookId), "chapter_" + Math.max(0, index) + ".txt"));
    }

    /** 迁移完成，删掉上一代那一章，避免同一章占两份空间。 */
    public static void dropPrev(String bookId, int index) {
        File dir = prevDir(bookId);
        File file = new File(dir, "chapter_" + Math.max(0, index) + ".txt");
        if (file.isFile()) file.delete();
        File[] children = dir.listFiles();
        if (children != null && children.length == 0) dir.delete();
    }

    private static File prevDir(String bookId) {
        return new File(new File(App.get().getFilesDir(), PREV_ROOT_NAME), safe(bookId));
    }

    private static String read(File file) {
        if (!file.isFile() || file.length() <= 0) return "";
        try (FileInputStream in = new FileInputStream(file)) {
            byte[] bytes = new byte[(int) Math.min(Integer.MAX_VALUE, file.length())];
            int read = 0;
            while (read < bytes.length) {
                int n = in.read(bytes, read, bytes.length - read);
                if (n <= 0) break;
                read += n;
            }
            if (read != bytes.length) {
                byte[] shorter = new byte[read];
                System.arraycopy(bytes, 0, shorter, 0, read);
                bytes = shorter;
            }
            return new String(bytes, StandardCharsets.UTF_8);
        } catch (Throwable e) {
            return "";
        }
    }

    public static String read(String bookId, int index) {
        return read(file(bookId, index));
    }

    public static void write(String bookId, int index, String content) {
        if (TextUtils.isEmpty(content)) return;
        File target = file(bookId, index);
        File temp = new File(target.getAbsolutePath() + ".tmp");
        try (OutputStreamWriter writer = new OutputStreamWriter(new FileOutputStream(temp), StandardCharsets.UTF_8)) {
            writer.write(content);
        } catch (Throwable e) {
            temp.delete();
            return;
        }
        if (!temp.renameTo(target)) {
            if (!target.delete() || !temp.renameTo(target)) temp.delete();
        }
    }

    /**
     * 缓存整本。已存在的章节跳过；返回已缓存章节数。
     * 回调返回 false 时中止，用于界面取消。
     */
    public static int cacheAll(ReaderBook book, Progress progress) {
        if (book == null || book.chapterCount() == 0) return 0;
        int total = book.chapterCount();
        int done = 0;
        for (int i = 0; i < total; i++) {
            // 每章开跑之前先让路：阅读侧正文请求（含用户切章、翻页预取）没落地就等着，
            // 用户点了「完成本章后停止」则直接在这里收尾，不再开下一章。
            if (!ReaderCacheSession.awaitReaderIdle(book.id)) break;
            try {
                // 缓存/迁移/联网都走 plainChapter：已有缓存（含上一代格式）不重新拉取。
                String content = LegadoBookService.plainChapter(book, i);
                if (TextUtils.isEmpty(content)) throw new IllegalStateException("第 " + (i + 1) + " 章正文为空");
                if (!hasChapter(book.id, i)) write(book.id, i, content);
            } catch (Throwable e) {
                ReaderBookStore.get().updateCache(book.id, done, bytes(book.id));
                return done;
            }
            done++;
            if (progress != null && !progress.onProgress(done, total)) break;
        }
        ReaderBookStore.get().updateCache(book.id, done, bytes(book.id));
        return done;
    }

    /** 单本清除：删掉这本书的整个缓存目录，并把书架里的缓存统计归零。 */
    public static void clear(String bookId) {
        File dir = new File(root(), safe(bookId));
        delete(dir);
        delete(prevDir(bookId));
        ReaderBookStore.get().updateCache(bookId, 0, 0);
    }

    private static void delete(File file) {
        if (file == null || !file.exists()) return;
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) for (File child : children) delete(child);
        }
        file.delete();
    }

    public static int cachedCount(String bookId) {
        int count = countChapters(new File(root(), safe(bookId)));
        // 上一代缓存还没被打开过时也计入，避免书架显示 0 章。
        if (count == 0) count = countChapters(prevDir(bookId));
        return count;
    }

    private static int countChapters(File dir) {
        if (dir == null || !dir.isDirectory()) return 0;
        File[] files = dir.listFiles((d, name) -> name.startsWith("chapter_") && name.endsWith(".txt"));
        return files == null ? 0 : files.length;
    }

    public static long bytes(String bookId) {
        return size(new File(root(), safe(bookId)));
    }

    public static long totalBytes() {
        return size(root());
    }

    public static void delete(String bookId) {
        deleteTree(new File(root(), safe(bookId)));
    }

    public static void deleteAll() {
        File[] files = root().listFiles();
        if (files == null) return;
        for (File file : files) deleteTree(file);
    }

    private static long size(File file) {
        if (file == null || !file.exists()) return 0;
        if (file.isFile()) return file.length();
        File[] files = file.listFiles();
        if (files == null) return 0;
        long total = 0;
        for (File child : files) total += size(child);
        return total;
    }

    private static void deleteTree(File file) {
        if (file == null || !file.exists()) return;
        if (file.isDirectory()) {
            File[] files = file.listFiles();
            if (files != null) for (File child : files) deleteTree(child);
        }
        file.delete();
    }

    private static String safe(String bookId) {
        if (TextUtils.isEmpty(bookId)) return "unknown";
        return bookId.replaceAll("[^A-Za-z0-9._-]", "_");
    }

    public interface Progress {
        /** @return false 表示用户取消。 */
        boolean onProgress(int done, int total);
    }
}
