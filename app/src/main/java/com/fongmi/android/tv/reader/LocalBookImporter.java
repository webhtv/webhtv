package com.fongmi.android.tv.reader;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** 把本地 TXT / 内含多个 TXT 的 ZIP 导入书架。ZIP 里每个文本文件是一本独立的书。 */
public final class LocalBookImporter {

    private static final int MAX_TEXT_BYTES = 20 * 1024 * 1024;
    private static final Pattern LEADING_NUMBER = Pattern.compile("^\\s*\\d+\\s*[、.．_\\-]\\s*");
    private static final Pattern BOOK_NAME = Pattern.compile("《([^》]{1,50})》");
    private static final Pattern AUTHOR = Pattern.compile("作\\s*者\\s*[:：]\\s*([^\\n\\r]{1,30})");
    private static final Pattern TEXT_ENTRY = Pattern.compile("(?i).+\\.(txt|html?)$");

    private LocalBookImporter() {
    }

    public record Result(List<ReaderBook> books, List<String> errors) {
    }

    public interface Progress {
        void onProgress(int percent, String message);
    }

    private interface BytesProgress {
        void onBytes(long read, long total);
    }

    public static Result importFile(String path) {
        return importFile(path, null);
    }

    public static Result importFile(String path, Progress progress) {
        List<ReaderBook> books = new ArrayList<>();
        List<String> errors = new ArrayList<>();
        File file = new File(path == null ? "" : path);
        if (!file.isFile()) {
            errors.add("文件不存在：" + path);
            return new Result(books, errors);
        }
        String name = file.getName();
        String lower = name.toLowerCase(Locale.ROOT);
        try {
            if (lower.endsWith(".txt") || lower.endsWith(".html") || lower.endsWith(".htm")) {
                report(progress, 2, "正在读取 " + name);
                byte[] bytes = readFile(file, MAX_TEXT_BYTES, (read, total) ->
                        report(progress, 2 + (int) Math.min(58, read * 58 / Math.max(1, total)), "正在读取 " + name));
                if (bytes == null) {
                    errors.add(name + "：文件超过 20MB 或读取失败");
                } else {
                    report(progress, 62, "正在识别目录");
                    books.add(build(file.getAbsolutePath(), "", file.length(), stripExt(name), ReaderText.decode(bytes)));
                }
            } else if (lower.endsWith(".zip")) {
                importZip(file, books, errors, progress);
            } else if (lower.endsWith(".epub")) {
                report(progress, 10, "正在解析 EPUB");
                books.add(ReaderEpub.parse(file));
            } else {
                errors.add(name + "：暂只支持 TXT、内含 TXT 的 ZIP 或 EPUB");
            }
        } catch (Exception e) {
            errors.add(name + "：" + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()));
        }
        if (!books.isEmpty()) {
            report(progress, 92, "正在保存书架");
            ReaderBookStore store = ReaderBookStore.get();
            for (ReaderBook book : books) {
                ReaderBook old = store.find(book.id);
                if (old != null) {
                    book.lastChapter = old.lastChapter;
                    book.lastAnchor = old.lastAnchor;
                    book.lastTotal = old.lastTotal;
                }
            }
            store.upsertAll(books);
        }
        report(progress, 100, "导入完成");
        return new Result(books, errors);
    }

    private static void importZip(File file, List<ReaderBook> books, List<String> errors, Progress progress) throws Exception {
        ZipFile zip = openZip(file);
        try {
            int textCount = 0;
            long totalBytes = 0;
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                if (entry.isDirectory() || entry.getName() == null || !TEXT_ENTRY.matcher(entry.getName()).matches()) continue;
                textCount++;
                if (entry.getSize() > 0) totalBytes += entry.getSize();
            }
            if (textCount == 0) {
                errors.add(file.getName() + "：压缩包里没有 TXT 文件");
                return;
            }
            final long total = totalBytes;
            final int totalCount = textCount;
            report(progress, 2, "正在扫描压缩包，共 " + totalCount + " 本");
            entries = zip.entries();
            int done = 0;
            long processed = 0;
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                if (entry.isDirectory() || entry.getName() == null) continue;
                if (!TEXT_ENTRY.matcher(entry.getName()).matches()) continue;
                if (entry.getSize() > MAX_TEXT_BYTES) {
                    errors.add(entry.getName() + "：超过 20MB，已跳过");
                    done++;
                    continue;
                }
                final String base = stripExt(new File(entry.getName()).getName());
                report(progress, zipPercent(processed, total, done, totalCount, 5), "正在读取 " + (done + 1) + "/" + totalCount + "：" + base);
                byte[] bytes;
                try {
                    final int currentDone = done;
                    final long baseBytes = processed;
                    bytes = readEntry(zip, entry, MAX_TEXT_BYTES, (read, entryTotal) -> {
                        long bytesSoFar = baseBytes + read;
                        report(progress, zipPercent(bytesSoFar, total, currentDone, totalCount, 5), "正在读取 " + (currentDone + 1) + "/" + totalCount + "：" + base);
                    });
                } catch (Exception e) {
                    errors.add(entry.getName() + "：读取失败（可能加密或损坏），已跳过");
                    done++;
                    continue;
                }
                if (bytes == null) {
                    errors.add(entry.getName() + "：超过 20MB 或读取失败，已跳过");
                    done++;
                    continue;
                }
                if (entry.getSize() > 0) processed += entry.getSize();
                done++;
                books.add(build(file.getAbsolutePath(), entry.getName(), entry.getSize(), base, ReaderText.decode(bytes)));
            }
        } finally {
            try {
                zip.close();
            } catch (Exception ignore) {
            }
        }
    }

    /** 中文 ZIP 常见 GBK 文件名；先用 UTF-8，出现替换字符再用 GBK 重新打开。 */
    private static ZipFile openZip(File file) throws Exception {
        ZipFile utf8 = new ZipFile(file, StandardCharsets.UTF_8);
        boolean garbled = false;
        Enumeration<? extends ZipEntry> entries = utf8.entries();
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

    private static ReaderBook build(String path, String entry, long size, String rawName, String text) {
        ReaderBook book = new ReaderBook();
        book.id = sha1(path + "|" + entry);
        book.type = ReaderBook.TYPE_LOCAL;
        book.path = path;
        book.entry = entry;
        book.format = entry.isEmpty() ? "txt" : "zip";
        book.size = size;
        book.updatedAt = System.currentTimeMillis();
        String name = cleanName(rawName);
        String head = text.length() > 600 ? text.substring(0, 600) : text;
        Matcher title = BOOK_NAME.matcher(name);
        book.title = title.find() ? title.group(1).trim() : name;
        Matcher author = AUTHOR.matcher(head);
        book.author = author.find() ? author.group(1).trim() : "";
        book.chapters = ReaderToc.parse(text);
        return book;
    }

    static String cleanName(String raw) {
        String name = raw == null ? "" : raw.trim();
        name = LEADING_NUMBER.matcher(name).replaceFirst("");
        Matcher book = BOOK_NAME.matcher(name);
        if (book.find()) return book.group(1).trim();
        return name.isEmpty() ? "未命名" : name;
    }

    private static String stripExt(String name) {
        int dot = name.lastIndexOf('.');
        return dot > 0 ? name.substring(0, dot) : name;
    }

    private static int zipPercent(long bytes, long totalBytes, int done, int count, int start) {
        double progress = totalBytes > 0
                ? (double) bytes / totalBytes * 0.85
                : (double) done / Math.max(1, count) * 0.85;
        return Math.max(2, Math.min(90, start + (int) Math.round(progress * 100)));
    }

    private static void report(Progress progress, int percent, String message) {
        if (progress == null) return;
        progress.onProgress(Math.max(0, Math.min(100, percent)), message);
    }

    private static byte[] readFile(File file, int limit, BytesProgress progress) throws Exception {
        try (FileInputStream in = new FileInputStream(file)) {
            return read(in, limit, file.length(), progress);
        }
    }

    private static byte[] readEntry(ZipFile zip, ZipEntry entry, int limit, BytesProgress progress) throws Exception {
        try (InputStream in = zip.getInputStream(entry)) {
            return read(in, limit, entry.getSize(), progress);
        }
    }

    private static byte[] read(InputStream in, int limit, long totalBytes, BytesProgress progress) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int total = 0;
        long knownTotal = totalBytes > 0 ? totalBytes : Math.max(1, limit);
        int len;
        while ((len = in.read(buffer)) > 0) {
            total += len;
            if (total > limit) return null;
            out.write(buffer, 0, len);
            if (progress != null) progress.onBytes(total, knownTotal);
        }
        return out.toByteArray();
    }

    static String sha1(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-1");
            byte[] bytes = digest.digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder out = new StringBuilder(bytes.length * 2);
            for (byte b : bytes) out.append(String.format("%02x", b & 0xFF));
            return out.toString();
        } catch (Exception e) {
            return Integer.toHexString(value.hashCode());
        }
    }
}
