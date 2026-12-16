package com.fongmi.android.tv.player.subtitle;

import android.net.Uri;
import android.util.Xml;

import androidx.annotation.WorkerThread;
import androidx.media3.common.Format;
import androidx.media3.common.MimeTypes;
import androidx.media3.extractor.text.CuesWithTiming;
import androidx.media3.extractor.text.DefaultSubtitleParserFactory;
import androidx.media3.extractor.text.SubtitleParser;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.player.subtitle.SubtitleTimeline.Cue;

import org.xmlpull.v1.XmlPullParser;
import org.xmlpull.v1.XmlPullParserException;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.StringReader;
import java.nio.ByteBuffer;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.TimeUnit;

import okhttp3.Call;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/** One worker loads the selected tracks sequentially; cancellation retires this reader. */
public final class SubtitleReader {
    private static final int MAX_BYTES = 4 * 1024 * 1024;
    private static final int MAX_CUES = 20_000;
    private static final int MAX_LINES = 100_000;
    private static final OkHttpClient CLIENT = new OkHttpClient.Builder()
            .followRedirects(false)
            .retryOnConnectionFailure(false)
            .callTimeout(15, TimeUnit.SECONDS)
            .build();

    private volatile boolean cancelled;
    private volatile Call activeCall;

    public void cancel() {
        cancelled = true;
        Call call = activeCall;
        if (call != null) call.cancel();
    }

    private void checkCancelled() throws IOException {
        if (cancelled || Thread.currentThread().isInterrupted()) throw new IOException("Subtitle load cancelled");
    }

    @WorkerThread
    public byte[] read(SubtitleSource source) throws IOException {
        checkCancelled();
        String mime = source.mimeType();
        if (!MimeTypes.APPLICATION_SUBRIP.equals(mime) && !MimeTypes.TEXT_SSA.equals(mime)
                && !MimeTypes.TEXT_VTT.equals(mime) && !MimeTypes.APPLICATION_TTML.equals(mime)) {
            throw new IOException("Unsupported subtitle type");
        }
        Uri uri = source.uri();
        String scheme = uri.getScheme();
        try {
            if ("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme)) return fetch(uri);
            try (InputStream input = openLocal(uri)) {
                return readBytes(input);
            }
        } catch (IOException | RuntimeException ignored) {
            throw new IOException("Cannot read subtitle");
        }
    }

    private InputStream openLocal(Uri uri) throws IOException {
        String scheme = uri.getScheme();
        if ("content".equals(scheme)) return App.get().getContentResolver().openInputStream(uri);
        String raw = uri.toString();
        boolean windowsDrive = scheme != null && scheme.length() == 1 && raw.length() >= 3
                && raw.charAt(1) == ':' && (raw.charAt(2) == '\\' || raw.charAt(2) == '/');
        if (!windowsDrive && scheme != null && (!"file".equalsIgnoreCase(scheme) || uri.getHost() != null && !uri.getHost().isEmpty())) {
            throw new IOException();
        }
        String path = (scheme == null || windowsDrive) ? raw : uri.getPath();
        if (path == null) throw new IOException();
        File file = new File(path);
        if (!file.isAbsolute() || !file.isFile() || file.length() > MAX_BYTES) throw new IOException();
        return new FileInputStream(file);
    }

    private byte[] fetch(Uri uri) throws IOException {
        Call call = CLIENT.newCall(new Request.Builder().url(uri.toString()).build());
        activeCall = call;
        try {
            checkCancelled();
            try (Response response = call.execute()) {
                if (!response.isSuccessful() || response.body().contentLength() > MAX_BYTES) throw new IOException();
                return readBytes(response.body().byteStream());
            }
        } finally {
            activeCall = null;
        }
    }

    private byte[] readBytes(InputStream input) throws IOException {
        if (input == null) throw new IOException();
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int count;
        while ((count = input.read(buffer)) != -1) {
            checkCancelled();
            if (bytes.size() + count > MAX_BYTES) throw new IOException();
            bytes.write(buffer, 0, count);
        }
        checkCancelled();
        if (bytes.size() == 0) throw new IOException();
        return bytes.toByteArray();
    }

    @WorkerThread
    public List<Cue> load(SubtitleSource source) throws IOException {
        byte[] bytes = read(source);
        try {
            byte[] utf8 = normalize(bytes, source.mimeType());
            checkCancelled();
            Format format = new Format.Builder().setSampleMimeType(source.mimeType()).build();
            SubtitleParser parser = new DefaultSubtitleParserFactory().create(format);
            Output output = new Output();
            parser.parse(utf8, SubtitleParser.OutputOptions.allCues(), output::append);
            checkCancelled();
            if (output.cues.isEmpty()) throw new IOException();
            output.cues.sort(Comparator.comparingLong(Cue::startMs));
            return output.cues;
        } catch (IOException | XmlPullParserException | RuntimeException ignored) {
            throw new IOException("Cannot parse subtitle");
        }
    }

    private byte[] normalize(byte[] bytes, String mime) throws IOException, XmlPullParserException {
        boolean utf16 = bytes.length >= 2 && (bytes[0] == (byte) 0xfe && bytes[1] == (byte) 0xff
                || bytes[0] == (byte) 0xff && bytes[1] == (byte) 0xfe);
        Charset charset = utf16 ? StandardCharsets.UTF_16 : StandardCharsets.UTF_8;
        String text = charset.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
        if (text.startsWith("\ufeff")) text = text.substring(1);
        if (text.indexOf(0) >= 0 || text.trim().isEmpty()) throw new IOException();
        int lines = 1;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\n' || c == '\r' && (i + 1 == text.length() || text.charAt(i + 1) != '\n')) {
                if (++lines > MAX_LINES) throw new IOException();
            }
        }
        if (MimeTypes.APPLICATION_TTML.equals(mime)) {
            validateTtml(text);
            // The XML declaration describes the source encoding, not the normalized UTF-8.
            if (text.startsWith("<?xml ")) text = text.substring(text.indexOf("?>") + 2);
        } else {
            String marker = MimeTypes.TEXT_SSA.equals(mime) ? "Dialogue:" : "-->";
            int count = 0;
            for (int i = text.indexOf(marker); i >= 0; i = text.indexOf(marker, i + marker.length())) {
                if (++count > MAX_CUES) throw new IOException();
            }
            if (count == 0) throw new IOException();
        }
        return text.getBytes(StandardCharsets.UTF_8);
    }

    private void validateTtml(String text) throws IOException, XmlPullParserException {
        if (text.contains("<!DOCTYPE")) throw new IOException();
        XmlPullParser xml = Xml.newPullParser();
        xml.setInput(new StringReader(text));
        int paragraphs = 0;
        while (xml.nextToken() != XmlPullParser.END_DOCUMENT) {
            if (xml.getEventType() != XmlPullParser.START_TAG) continue;
            checkCancelled();
            if (xml.getDepth() > 64 || "image".equals(xml.getName())) throw new IOException();
            if ("p".equals(xml.getName()) && ++paragraphs > MAX_CUES) throw new IOException();
        }
        if (paragraphs == 0) throw new IOException();
    }

    private final class Output {
        private final List<Cue> cues = new ArrayList<>();
        private int characters;

        private void append(CuesWithTiming group) {
            if (cancelled || Thread.currentThread().isInterrupted()) throw new IllegalStateException();
            long startMs = group.startTimeUs / 1000;
            long endMs = group.endTimeUs / 1000;
            if (group.startTimeUs < 0 || endMs <= startMs) return;
            StringBuilder text = new StringBuilder();
            for (androidx.media3.common.text.Cue cue : group.cues) {
                if (cue.bitmap != null) throw new IllegalArgumentException();
                if (cue.text == null) continue;
                String line = cue.text.toString().trim();
                if (line.isEmpty()) continue;
                characters += line.length();
                if (characters > MAX_BYTES) throw new IllegalArgumentException();
                if (text.length() > 0) text.append('\n');
                text.append(line);
            }
            if (text.length() == 0) return;
            if (cues.size() >= MAX_CUES) throw new IllegalArgumentException();
            cues.add(new Cue(startMs, endMs, text.toString()));
        }
    }
}
