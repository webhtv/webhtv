package com.fongmi.android.tv.player.subtitle;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;

import androidx.annotation.Nullable;
import androidx.media3.common.MimeTypes;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Locale;

public final class SubtitleExport {
    private static final int MAX_DUPLICATE_INDEX = 1000;

    private SubtitleExport() {}

    public static void copy(ContentResolver resolver, File source, Uri destination) throws IOException {
        if (resolver == null) throw new IOException("Missing content resolver");
        if (source == null || !source.isFile()) throw new IOException("Translated subtitle file missing");
        if (destination == null) throw new IOException("Missing export destination");
        try (InputStream in = new FileInputStream(source);
             OutputStream out = resolver.openOutputStream(destination)) {
            if (out == null) throw new IOException("Cannot open export destination");
            copyStream(in, out);
        }
    }

    public static void toDownloads(ContentResolver resolver, File source, String filename) throws IOException {
        if (source == null || !source.isFile()) throw new IOException("Translated subtitle file missing");
        String safeName = sanitizeFilename(filename);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            if (resolver == null) throw new IOException("Missing content resolver");
            toMediaStoreDownloads(resolver, source, safeName);
        } else {
            File downloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
            toDirectory(source, downloads, safeName);
        }
    }

    static File toDirectory(File source, File directory, String filename) throws IOException {
        if (source == null || !source.isFile()) throw new IOException("Translated subtitle file missing");
        if (directory == null) throw new IOException("Downloads directory unavailable");
        if (!directory.exists() && !directory.mkdirs() && !directory.isDirectory()) {
            throw new IOException("Cannot create Downloads directory");
        }
        String safeName = sanitizeFilename(filename);
        File target = createUniqueFile(directory, safeName);
        try (InputStream in = new FileInputStream(source);
             OutputStream out = new FileOutputStream(target)) {
            copyStream(in, out);
            return target;
        } catch (IOException | RuntimeException e) {
            target.delete();
            throw e;
        }
    }

    private static void toMediaStoreDownloads(ContentResolver resolver, File source, String filename) throws IOException {
        ContentValues values = new ContentValues();
        values.put(MediaStore.MediaColumns.DISPLAY_NAME, filename);
        values.put(MediaStore.MediaColumns.MIME_TYPE, mimeForFilename(filename));
        values.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
        values.put(MediaStore.MediaColumns.IS_PENDING, 1);
        Uri item = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
        if (item == null) throw new IOException("Cannot create Downloads entry");
        try {
            copy(resolver, source, item);
            ContentValues ready = new ContentValues();
            ready.put(MediaStore.MediaColumns.IS_PENDING, 0);
            resolver.update(item, ready, null, null);
        } catch (IOException | RuntimeException e) {
            try { resolver.delete(item, null, null); } catch (RuntimeException ignored) {}
            throw e;
        }
    }

    public static String suggestedFileName(@Nullable String label, @Nullable String mimeType) {
        String ext = extensionForMime(mimeType);
        String base = label == null ? "" : label.trim();
        base = stripKnownExtension(base);
        base = base.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]+", " ").replaceAll("\\s+", " ").trim();
        while (base.startsWith(".")) base = base.substring(1).trim();
        while (base.endsWith(".")) base = base.substring(0, base.length() - 1).trim();
        if (base.length() > 80) base = base.substring(0, 80).trim();
        if (base.isEmpty()) base = "subtitle";
        return base + ext;
    }

    private static File createUniqueFile(File directory, String filename) throws IOException {
        int dot = filename.lastIndexOf('.');
        String stem = dot > 0 ? filename.substring(0, dot) : filename;
        String ext = dot > 0 ? filename.substring(dot) : "";
        File candidate = new File(directory, filename);
        if (candidate.createNewFile()) return candidate;
        for (int i = 1; i <= MAX_DUPLICATE_INDEX; i++) {
            candidate = new File(directory, stem + " (" + i + ")" + ext);
            if (candidate.createNewFile()) return candidate;
        }
        throw new IOException("Too many exported subtitle files with the same name");
    }

    private static String sanitizeFilename(@Nullable String filename) {
        String name = filename == null ? "" : filename.trim();
        name = name.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]+", " ").replaceAll("\\s+", " ").trim();
        while (name.startsWith(".")) name = name.substring(1).trim();
        if (name.isEmpty()) return "subtitle.vtt";
        return name;
    }

    private static String stripKnownExtension(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        for (String ext : new String[] { ".vtt", ".srt", ".ass", ".ssa", ".ttml", ".xml" }) {
            if (lower.endsWith(ext)) return name.substring(0, name.length() - ext.length()).trim();
        }
        return name;
    }

    private static String extensionForMime(@Nullable String mimeType) {
        if (MimeTypes.TEXT_SSA.equals(mimeType)) return ".ass";
        if (MimeTypes.APPLICATION_SUBRIP.equals(mimeType)) return ".srt";
        if (MimeTypes.APPLICATION_TTML.equals(mimeType)) return ".ttml";
        return ".vtt";
    }

    private static String mimeForFilename(String filename) {
        String lower = filename.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".ass") || lower.endsWith(".ssa")) return MimeTypes.TEXT_SSA;
        if (lower.endsWith(".srt")) return MimeTypes.APPLICATION_SUBRIP;
        if (lower.endsWith(".ttml")) return MimeTypes.APPLICATION_TTML;
        return MimeTypes.TEXT_VTT;
    }

    private static void copyStream(InputStream in, OutputStream out) throws IOException {
        byte[] buffer = new byte[8192];
        int count;
        while ((count = in.read(buffer)) != -1) {
            out.write(buffer, 0, count);
        }
        out.flush();
    }
}
