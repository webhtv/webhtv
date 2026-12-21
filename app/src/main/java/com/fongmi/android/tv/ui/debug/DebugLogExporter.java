package com.fongmi.android.tv.ui.debug;

import android.content.ClipData;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;

import com.fongmi.android.tv.utils.FileUtil;
import com.github.catvod.crawler.DebugLogStore;
import com.github.catvod.crawler.diagnostics.DiagnosticLogBuffer;
import com.github.catvod.crawler.diagnostics.DiagnosticReport;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;

public final class DebugLogExporter {

    public record ClipboardResult(String text, int entryCount, boolean truncated) {}

    public static final int MAX_CLIPBOARD_CHARS = 96 * 1024;
    public static final int MAX_CACHED_EXPORTS = 6;
    public static final String MIME_TXT = "text/plain";
    public static final String MIME_ZIP = "application/zip";
    private static final String EXPORT_DIR_NAME = "debug-export";
    private static final String INTERNAL_DOWNLOADS_DIR_NAME = "debug-downloads";
    private static final String DOWNLOADS_SUBDIR = "WebHTV";
    private static final Object PUBLISH_LOCK = new Object();
    private static final AtomicLong EXPORT_SEQ = new AtomicLong(1L);

    private DebugLogExporter() {
    }

    public static File exportDir(Context context) {
        return new File(context.getCacheDir(), EXPORT_DIR_NAME);
    }

    public static String timestampFileName(String prefix, String extension) {
        String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date());
        long seq = EXPORT_SEQ.getAndIncrement();
        return prefix + "-" + stamp + "-" + seq + "." + extension;
    }

    public static File exportTxt(Context context) throws IOException {
        return exportTxtToFile(exportDir(context), timestampFileName("webhtv-debug-log", "txt"), DebugLogStore::export);
    }

    public static File exportZip(Context context) throws IOException {
        return exportZipToFile(exportDir(context), timestampFileName("webhtv-av-report", "zip"), DebugLogStore::export);
    }

    public static File exportTxtToFile(File dir, String fileName, Supplier<DiagnosticLogBuffer.Export> supplier) throws IOException {
        ensureDirectory(dir);
        File temp = File.createTempFile("export-", ".tmp", dir);
        try {
            try (DiagnosticLogBuffer.Export report = DiagnosticReport.text(supplier.get());
                 OutputStream out = new FileOutputStream(temp)) {
                copyStream(report.input, out);
            }
            return publishAtomically(dir, temp, fileName);
        } catch (IOException | RuntimeException error) {
            temp.delete();
            throw error;
        }
    }

    public static File exportZipToFile(File dir, String fileName, Supplier<DiagnosticLogBuffer.Export> supplier) throws IOException {
        ensureDirectory(dir);
        File temp = File.createTempFile("export-", ".tmp", dir);
        try {
            try (DiagnosticLogBuffer.Export source = supplier.get();
                 OutputStream out = new FileOutputStream(temp)) {
                DiagnosticReport.archive(source, out);
            }
            return publishAtomically(dir, temp, fileName);
        } catch (IOException | RuntimeException error) {
            temp.delete();
            throw error;
        }
    }

    private static File publishAtomically(File dir, File temp, String fileName) throws IOException {
        synchronized (PUBLISH_LOCK) {
            File target = uniqueTarget(dir, fileName);
            if (!temp.renameTo(target)) {
                try (InputStream in = new FileInputStream(temp);
                     OutputStream out = new FileOutputStream(target)) {
                    copyStream(in, out);
                }
                temp.delete();
            }
            pruneExportDirectory(dir, MAX_CACHED_EXPORTS);
            return target;
        }
    }

    private static File uniqueTarget(File dir, String fileName) {
        File target = new File(dir, fileName);
        if (!target.exists()) return target;
        int dot = fileName.lastIndexOf('.');
        String base = dot > 0 ? fileName.substring(0, dot) : fileName;
        String ext = dot > 0 ? fileName.substring(dot) : "";
        return new File(dir, base + "-" + EXPORT_SEQ.getAndIncrement() + ext);
    }

    public static ClipboardResult formatForClipboard(List<DebugLogEntry> entries, int maxChars) {
        if (entries == null || entries.isEmpty() || maxChars <= 0) return new ClipboardResult("", 0, false);
        ArrayDeque<String> selected = new ArrayDeque<>();
        int used = 0;
        boolean truncated = false;
        String notice = "# 已截取最近部分日志（超出剪贴板安全上限），完整日志请导出 TXT 或 ZIP\n";
        int budget = Math.max(0, maxChars - notice.length());
        for (int i = entries.size() - 1; i >= 0; i--) {
            String line = entries.get(i).raw;
            if (line == null || line.isEmpty()) continue;
            int cost = line.length() + 1;
            if (used + cost > budget) {
                if (selected.isEmpty() && budget > 0) {
                    selected.addFirst(line.substring(0, Math.min(line.length(), budget)));
                }
                truncated = true;
                break;
            }
            selected.addFirst(line);
            used += cost;
        }
        StringBuilder sb = new StringBuilder(used + (truncated ? notice.length() : 0));
        if (truncated && maxChars > notice.length()) sb.append(notice);
        for (String line : selected) {
            if (sb.length() > 0 && sb.charAt(sb.length() - 1) != '\n') sb.append('\n');
            sb.append(line);
        }
        return new ClipboardResult(sb.toString(), selected.size(), truncated);
    }

    public static String saveToDownloads(Context context, File source, String mimeType, String displayName) throws IOException {
        if (source == null || !source.isFile()) throw new IOException("Export source unavailable");
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ContentResolver resolver = context.getContentResolver();
            ContentValues values = new ContentValues();
            values.put(MediaStore.Downloads.DISPLAY_NAME, displayName);
            values.put(MediaStore.Downloads.MIME_TYPE, mimeType);
            values.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/" + DOWNLOADS_SUBDIR);
            values.put(MediaStore.Downloads.IS_PENDING, 1);
            Uri uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
            if (uri != null) {
                try {
                    try (InputStream in = new FileInputStream(source);
                         OutputStream out = resolver.openOutputStream(uri)) {
                        if (out == null) throw new IOException("Unable to open destination stream");
                        copyStream(in, out);
                    }
                    ContentValues ready = new ContentValues();
                    ready.put(MediaStore.Downloads.IS_PENDING, 0);
                    if (resolver.update(uri, ready, null, null) <= 0) {
                        throw new IOException("Unable to publish download entry");
                    }
                    return "Download/" + DOWNLOADS_SUBDIR + "/" + displayName;
                } catch (IOException | RuntimeException error) {
                    try { resolver.delete(uri, null, null); } catch (RuntimeException ignored) {}
                    throw error;
                }
            }
        }
        File fallbackDir = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
        if (fallbackDir == null) fallbackDir = new File(context.getFilesDir(), INTERNAL_DOWNLOADS_DIR_NAME);
        return copyToFallbackDirectory(source, fallbackDir, displayName);
    }

    static String copyToFallbackDirectory(File source, File fallbackDir, String displayName) throws IOException {
        ensureDirectory(fallbackDir);
        File target = new File(fallbackDir, displayName);
        if (source.getCanonicalFile().equals(target.getCanonicalFile())) {
            throw new IOException("Destination overlaps export source");
        }
        File temp = File.createTempFile("save-", ".tmp", fallbackDir);
        try {
            try (InputStream in = new FileInputStream(source);
                 OutputStream out = new FileOutputStream(temp)) {
                copyStream(in, out);
            }
            if (!temp.renameTo(target)) {
                try (InputStream in = new FileInputStream(temp);
                     OutputStream out = new FileOutputStream(target)) {
                    copyStream(in, out);
                }
                temp.delete();
            }
            return target.getAbsolutePath();
        } catch (IOException | RuntimeException error) {
            temp.delete();
            throw error;
        }
    }

    public static Intent buildShareIntent(Context context, File file, String mimeType, String chooserTitle) {
        Uri uri = FileUtil.getShareUri(file);
        Intent send = new Intent(Intent.ACTION_SEND);
        send.setType(mimeType);
        send.putExtra(Intent.EXTRA_STREAM, uri);
        send.putExtra(Intent.EXTRA_SUBJECT, file.getName());
        send.setClipData(ClipData.newRawUri(file.getName(), uri));
        send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        return Intent.createChooser(send, chooserTitle);
    }

    static void pruneExportDirectory(File dir, int maxKeep) {
        if (dir == null || !dir.isDirectory()) return;
        File[] all = dir.listFiles();
        if (all == null) return;
        List<File> published = new ArrayList<>();
        for (File f : all) {
            if (f.isFile() && !f.getName().endsWith(".tmp")) published.add(f);
        }
        if (published.size() <= maxKeep) return;
        published.sort(Comparator.comparingLong(File::lastModified).reversed());
        for (int i = Math.max(0, maxKeep); i < published.size(); i++) {
            published.get(i).delete();
        }
    }

    private static void ensureDirectory(File dir) throws IOException {
        if (dir == null || (!dir.isDirectory() && !dir.mkdirs())) {
            throw new IOException("Export directory unavailable");
        }
    }

    private static void copyStream(InputStream in, OutputStream out) throws IOException {
        byte[] buffer = new byte[16 * 1024];
        int read;
        while ((read = in.read(buffer)) > 0) out.write(buffer, 0, read);
        out.flush();
    }
}
