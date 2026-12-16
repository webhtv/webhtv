package com.fongmi.android.tv.player;

import com.fongmi.android.tv.bean.Result;
import com.fongmi.android.tv.player.engine.PlaySpec;
import com.github.catvod.crawler.DebugLogStore;
import com.github.catvod.crawler.diagnostics.DiagnosticEvent;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.*;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import static com.github.catvod.crawler.diagnostics.DiagnosticEvent.Status.*;

/** Capture-local request equality evidence, never media identity or request contents. */
public final class PlaybackInputDiagnostics {
    public enum Branch { SPIDER, PREPARED_SPIDER, API, PREPARED_API, PUSH, DIRECT, INLINE }
    public record Metadata(long captureGeneration, long operationId, Branch branch) {}
    interface Sink {
        boolean enabled();
        long generation();
        void emit(DiagnosticEvent event);
    }
    private static final PlaybackInputDiagnostics LIVE = new PlaybackInputDiagnostics(new Sink() {
        public boolean enabled() { return DebugLogStore.isEnabled(); }
        public long generation() { return DebugLogStore.captureGeneration(); }
        public void emit(DiagnosticEvent event) { DebugLogStore.event(event); }
    });
    private static final int MAX_CHARS = 32768, MAX_HEADERS = 64;
    private final Sink sink;
    private long generation = -1, operation;
    private byte[] secret;

    PlaybackInputDiagnostics(Sink sink) { this.sink = sink; }
    public static void source(Result result, Branch branch) { LIVE.recordSource(result, branch); }
    public static void processed(Result result) { LIVE.recordProcessed(result); }
    public static void finalInput(PlaySpec spec, long position) { LIVE.recordFinal(spec, position); }

    synchronized void recordSource(Result result, Branch branch) {
        try {
            if (!active() || result == null) return;
            Metadata metadata = new Metadata(generation, ++operation, branch);
            result.setInputDiagnostics(metadata);
            observe(metadata, sourceStage("source-result", branch), "none", result.getUrl().v(), result.getHeader(), null);
        } catch (Throwable ignored) { }
    }
    synchronized void recordProcessed(Result result) {
        try {
            if (!active() || result == null) return;
            Metadata metadata = result.getInputDiagnostics();
            observe(metadata, metadata == null ? "post-source-unknown" : sourceStage("post-source", metadata.branch()), "none", result.getUrl().v(), result.getHeader(), null);
        } catch (Throwable ignored) { }
    }
    synchronized void recordFinal(PlaySpec spec, long position) {
        try {
            if (!active() || spec == null) return;
            Result result = spec.getParseResult();
            observe(result == null ? null : result.getInputDiagnostics(), "mpv-input", spec.getPlaybackTraceId(),
                    spec.getUrl(), spec.getHeaders(), position);
        } catch (Throwable ignored) { }
    }
    private boolean active() {
        if (!sink.enabled()) return false;
        long current = sink.generation();
        if (secret == null || generation != current) {
            if (secret != null) Arrays.fill(secret, (byte) 0);
            byte[] fresh = new byte[32]; new SecureRandom().nextBytes(fresh);
            secret = fresh; generation = current; operation = 0;
        }
        return true;
    }
    private void observe(Metadata metadata, String stage, String trace, String url, Map<String, String> headers, Long position) throws Exception {
        boolean stale = metadata != null && metadata.captureGeneration() != generation;
        String urlDigest = stale ? null : urlDigest(url);
        String headerDigest = stale ? null : headerDigest(headers);
        for (String phase : new String[]{"url", "headers"}) {
            if (!sink.enabled() || sink.generation() != generation) return;
            DiagnosticEvent event = new DiagnosticEvent("input.route", trace, "input", 0, 0)
                    .observed("domain", "request-input").observed("sourceStage", stage).observed("phase", phase)
                    .observed("captureGeneration", generation).observed("association", "request-equality-only");
            if (metadata != null && !stale) event.observed("operationId", metadata.operationId());
            else event.unknown("operationId", stale ? STALE : UNKNOWN);
            String digest = "url".equals(phase) ? urlDigest : headerDigest;
            if (digest == null) event.unknown("fingerprintDigest", stale ? STALE : UNKNOWN);
            else event.observed("fingerprintDigest", digest);
            if (headers != null && headers.size() <= MAX_HEADERS) event.observed("headersCount", headers.size());
            else event.unknown("headersCount", UNKNOWN);
            if (url != null && !url.isEmpty() && url.length() <= MAX_CHARS) event.observed("inputRoute", PlaybackRoute.classify(url).name());
            else event.unknown("inputRoute", UNKNOWN);
            if (position != null) event.observed("positionMs", position);
            sink.emit(event);
        }
    }
    private static String sourceStage(String prefix, Branch branch) {
        return prefix + "-" + branch.name().toLowerCase(Locale.ROOT).replace('_', '-');
    }
    private String urlDigest(String url) throws Exception {
        if (url == null || url.isEmpty() || url.length() > MAX_CHARS || !validUnicode(url)) return null;
        Mac mac = mac(); part(mac, "url"); part(mac, url); return hex(mac.doFinal());
    }
    private String headerDigest(Map<String, String> headers) throws Exception {
        if (headers == null || headers.size() > MAX_HEADERS) return null;
        TreeMap<String, String> sorted = new TreeMap<>();
        int chars = 0;
        for (Map.Entry<String, String> entry : headers.entrySet()) {
            String key = entry.getKey(), value = entry.getValue();
            if (key == null || value == null || key.length() > MAX_CHARS || value.length() > MAX_CHARS) return null;
            chars += key.length() + value.length();
            if (chars > MAX_CHARS || sorted.size() >= MAX_HEADERS) return null;
            if (!validUnicode(key) || !validUnicode(value)) return null;
            sorted.put(key, value);
        }
        Mac mac = mac(); part(mac, "headers");
        for (Map.Entry<String, String> entry : sorted.entrySet()) { part(mac, entry.getKey()); part(mac, entry.getValue()); }
        return hex(mac.doFinal());
    }
    private Mac mac() throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256"); mac.init(new SecretKeySpec(secret, "HmacSHA256")); return mac;
    }
    private static boolean validUnicode(String value) {
        for (int i = 0; i < value.length(); i++) {
            char current = value.charAt(i);
            if (Character.isHighSurrogate(current)) {
                if (++i >= value.length() || !Character.isLowSurrogate(value.charAt(i))) return false;
            } else if (Character.isLowSurrogate(current)) return false;
        }
        return true;
    }
    private static void part(Mac mac, String value) {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        mac.update((byte) (bytes.length >>> 24)); mac.update((byte) (bytes.length >>> 16));
        mac.update((byte) (bytes.length >>> 8)); mac.update((byte) bytes.length); mac.update(bytes);
    }
    private static String hex(byte[] bytes) {
        char[] text = new char[bytes.length * 2];
        char[] alphabet = "0123456789abcdef".toCharArray();
        for (int i = 0; i < bytes.length; i++) { text[i * 2] = alphabet[(bytes[i] & 255) >>> 4]; text[i * 2 + 1] = alphabet[bytes[i] & 15]; }
        return new String(text);
    }
}
