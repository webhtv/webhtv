package com.fongmi.android.tv.reader;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** 本地书章节正文读取。整本只缓存一份，切章不必反复解压/解码同一个文件。 */
public final class LocalBookContent {

    private static String cachedId;
    private static String cachedText;
    /** 最近打开的那个压缩包：子文件夹书按章读，一次一章不能每章都重新打开并扫描一遍条目。 */
    private static String cachedZipPath;
    private static ZipFile cachedZip;

    private LocalBookContent() {
    }

    /** 单章正文上限：压缩包里的条目来自外部，可能谎报或超长，读之前先卡一道。 */
    private static final int MAX_CHAPTER_BYTES = 20 * 1024 * 1024;
    /** 整本拼接（全书搜索这类场景）时的总量上限。 */
    private static final int MAX_FULL_BYTES = 48 * 1024 * 1024;

    public static synchronized String chapter(ReaderBook book, int index) throws Exception {
        // 本地书与书源书用同一套替换净化（规则、本书开关都一致），origin 为空串，见 ReplacePurifier。
        return ReplacePurifier.apply(book, rawChapter(book, index));
    }

    private static synchronized String rawChapter(ReaderBook book, int index) throws Exception {
        if (book == null || book.chapters == null || book.chapters.isEmpty()) return "";
        int safe = Math.max(0, Math.min(index, book.chapters.size() - 1));
        if ("epub".equals(book.format)) return ReaderEpub.chapter(book, safe);
        // 子文件夹书：一章就是压缩包里的一个条目，按需解压这一个，不碰别的章。
        if (book.isZipDir()) return zipDirChapter(book, safe);
        String text = fullText(book);
        ReaderChapter chapter = book.chapters.get(safe);
        int start = Math.max(0, Math.min(chapter.start(), text.length()));
        int end = Math.max(start, Math.min(chapter.end(), text.length()));
        return text.substring(start, end);
    }

    public static synchronized String fullText(ReaderBook book) throws Exception {
        if (book == null) return "";
        if (book.id != null && book.id.equals(cachedId) && cachedText != null) return cachedText;
        if (book.isZipDir()) {
            String text = zipDirFullText(book);
            cachedId = book.id;
            cachedText = text;
            return text;
        }
        byte[] bytes;
        if (book.entry == null || book.entry.isEmpty()) {
            bytes = readFile(new File(book.path));
        } else {
            bytes = readZipEntry(new File(book.path), book.entry);
        }
        // 目录偏移是在 CRLF 规范化后的文本上算的，正文必须用同一份文本切片。
        String text = ReaderToc.normalize(ReaderText.decode(bytes));
        cachedId = book.id;
        cachedText = text;
        return text;
    }

    /** 子文件夹书的单章：按条目名单独解压，解码后按与目录偏移相同的规范化规则返回。 */
    private static String zipDirChapter(ReaderBook book, int index) throws Exception {
        ReaderChapter chapter = book.chapters.get(index);
        String entryName = chapter.variable();
        if (entryName == null || entryName.isEmpty()) return "";
        byte[] bytes = readZipEntry(new File(book.path), entryName);
        if (bytes == null) return "";
        String text = ReaderToc.normalize(ReaderText.decode(bytes));
        // 条目内被按目录拆成多章时，按 [start, end) 切片；一条目一章的（end <= start）原样返回。
        if (chapter.end() > chapter.start()) {
            int start = Math.max(0, Math.min(chapter.start(), text.length()));
            int end = Math.max(start, Math.min(chapter.end(), text.length()));
            return text.substring(start, end);
        }
        return text;
    }

    /** 子文件夹书的全本：只在需要整本正文时按章拼一次（有总量上限，防止把内存撑爆）。 */
    private static String zipDirFullText(ReaderBook book) throws Exception {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < book.chapters.size(); i++) {
            if (out.length() > MAX_FULL_BYTES) break;
            String one = zipDirChapter(book, i);
            if (one.isEmpty()) continue;
            if (out.length() > 0) out.append('\n');
            out.append(one);
        }
        return out.toString();
    }

    private static byte[] readFile(File file) throws Exception {
        if (file.length() > MAX_CHAPTER_BYTES) throw new IllegalStateException("文件超过 20MB：" + file.getName());
        try (FileInputStream in = new FileInputStream(file)) {
            return read(in, MAX_CHAPTER_BYTES);
        }
    }

    private static byte[] readZipEntry(File file, String entryName) throws Exception {
        ZipFile zip = zipFor(file);
        ZipEntry entry = zip.getEntry(entryName);
        if (entry == null) throw new IllegalStateException("压缩包内找不到：" + entryName);
        if (entry.getSize() > MAX_CHAPTER_BYTES) throw new IllegalStateException("文本超过 20MB：" + entryName);
        try (InputStream in = zip.getInputStream(entry)) {
            return read(in, MAX_CHAPTER_BYTES);
        }
    }

    /** 同一个压缩包只保持一个打开的句柄；换包时关掉上一个。 */
    private static ZipFile zipFor(File file) throws Exception {
        String path = file.getAbsolutePath();
        if (cachedZip != null && path.equals(cachedZipPath)) return cachedZip;
        closeCachedZip();
        cachedZip = openZip(file);
        cachedZipPath = path;
        return cachedZip;
    }

    private static void closeCachedZip() {
        if (cachedZip == null) return;
        try {
            cachedZip.close();
        } catch (Exception ignore) {
        }
        cachedZip = null;
        cachedZipPath = null;
    }

    private static ZipFile openZip(File file) throws Exception {
        ZipFile utf8 = new ZipFile(file, StandardCharsets.UTF_8);
        boolean garbled = false;
        var entries = utf8.entries();
        while (entries.hasMoreElements()) {
            String name = entries.nextElement().getName();
            if (name != null && name.indexOf('\uFFFD') >= 0) {
                garbled = true;
                break;
            }
        }
        if (!garbled) return utf8;
        utf8.close();
        return new ZipFile(file, Charset.forName("GBK"));
    }

    private static byte[] read(InputStream in, int limit) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int len;
        while ((len = in.read(buffer)) > 0) {
            if (out.size() + len > limit) throw new IllegalStateException("文本超过读取上限");
            out.write(buffer, 0, len);
        }
        return out.toByteArray();
    }
}
