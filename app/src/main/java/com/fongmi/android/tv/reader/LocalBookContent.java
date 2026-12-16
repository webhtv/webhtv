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

    private LocalBookContent() {
    }

    public static synchronized String chapter(ReaderBook book, int index) throws Exception {
        if (book == null || book.chapters == null || book.chapters.isEmpty()) return "";
        int safe = Math.max(0, Math.min(index, book.chapters.size() - 1));
        if ("epub".equals(book.format)) return ReaderEpub.chapter(book, safe);
        String text = fullText(book);
        ReaderChapter chapter = book.chapters.get(safe);
        int start = Math.max(0, Math.min(chapter.start(), text.length()));
        int end = Math.max(start, Math.min(chapter.end(), text.length()));
        return text.substring(start, end);
    }

    public static synchronized String fullText(ReaderBook book) throws Exception {
        if (book == null) return "";
        if (book.id != null && book.id.equals(cachedId) && cachedText != null) return cachedText;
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

    private static byte[] readFile(File file) throws Exception {
        try (FileInputStream in = new FileInputStream(file)) {
            return read(in);
        }
    }

    private static byte[] readZipEntry(File file, String entryName) throws Exception {
        ZipFile zip = openZip(file);
        try {
            ZipEntry entry = zip.getEntry(entryName);
            if (entry == null) throw new IllegalStateException("压缩包内找不到：" + entryName);
            try (InputStream in = zip.getInputStream(entry)) {
                return read(in);
            }
        } finally {
            try {
                zip.close();
            } catch (Exception ignore) {
            }
        }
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

    private static byte[] read(InputStream in) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int len;
        while ((len = in.read(buffer)) > 0) out.write(buffer, 0, len);
        return out.toByteArray();
    }
}
