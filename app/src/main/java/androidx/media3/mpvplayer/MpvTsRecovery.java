package androidx.media3.mpvplayer;

import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;

/** Process-local evidence for one exact TS request and its confirmed automatic edition. */
public final class MpvTsRecovery {
    private static final int MAX_CHARS = 32_768;
    private static final int MAX_HEADERS = 64;
    private static final int MAX_ENTRIES = 16;
    private static final long TTL_MS = 10 * 60_000L;
    private static final long PROGRESS_MS = 3_000;
    private static final Pattern DIGEST = Pattern.compile("[0-9a-f]{64}");
    private static final LinkedHashMap<String, Entry> confirmed = new LinkedHashMap<>();
    private static long lastClockMs = -1;

    private record Entry(String choiceDigest, long confirmedMs) {}

    public record Choice(int index, List<MpvTsPrograms.Program> programs) {
        public Choice {
            programs = valid(index, programs) ? List.copyOf(programs) : List.of();
        }

        private static boolean valid(int index, List<MpvTsPrograms.Program> programs) {
            if (programs == null || programs.size() < 2 || programs.size() > 128
                    || index < 0 || index >= programs.size()) return false;
            for (int i = 0; i < programs.size(); i++) {
                var program = programs.get(i);
                if (program == null || program.index() != i || program.title() == null
                        || program.title().length() > 512 || !validUnicode(program.title())) return false;
            }
            return true;
        }

        @Override public String toString() {
            return "Choice[index=" + index + ", count=" + programs.size() + "]";
        }
    }

    public static String source(String site, String flag, String selection) {
        if (!present(site) || !present(flag) || !present(selection)) return null;
        MessageDigest digest = sha256();
        part(digest, site);
        part(digest, flag);
        part(digest, selection);
        return hex(digest);
    }

    public static String identity(String source, String historyKey, String url,
                                  Map<String, String> headers, String config) {
        if (!isDigest(source) || !present(historyKey) || !present(config)
                || !present(url) || !http(url)) return null;
        MessageDigest digest = sha256();
        part(digest, source);
        part(digest, historyKey);
        part(digest, url); // Preserve the entire request, including the raw query and its order.
        part(digest, config);
        if (headers != null) {
            if (headers.size() > MAX_HEADERS) return null;
            TreeMap<String, String> sorted = new TreeMap<>();
            int remaining = MAX_CHARS;
            for (var entry : headers.entrySet()) {
                String name = entry.getKey(), value = entry.getValue();
                if (!present(name) || value == null || name.length() > remaining
                        || value.length() > remaining - name.length() || !validUnicode(value)
                        || sorted.size() >= MAX_HEADERS || sorted.put(name, value) != null) return null;
                remaining -= name.length() + value.length();
            }
            for (var entry : sorted.entrySet()) {
                part(digest, entry.getKey());
                part(digest, entry.getValue());
            }
        }
        return hex(digest);
    }

    private static boolean http(String url) {
        try {
            URI uri = new URI(url);
            return ("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()))
                    && uri.getHost() != null && uri.getRawUserInfo() == null
                    && uri.getPort() != 0 && uri.getPort() <= 65_535 && !uri.getRawAuthority().endsWith(":");
        } catch (URISyntaxException invalid) {
            return false;
        }
    }

    private static boolean present(String text) {
        return text != null && text.length() <= MAX_CHARS && !text.isBlank() && validUnicode(text);
    }

    private static boolean validUnicode(String text) {
        // Avoid UTF-8 replacement collapsing malformed input onto a different selection.
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (Character.isHighSurrogate(ch)) {
                if (++i == text.length() || !Character.isLowSurrogate(text.charAt(i))) return false;
            } else if (Character.isLowSurrogate(ch)) return false;
        }
        return true;
    }

    private static boolean isDigest(String value) {
        return value != null && value.length() == 64 && DIGEST.matcher(value).matches();
    }

    private static String choiceDigest(Choice choice) {
        if (choice == null || choice.programs().isEmpty()) return null;
        MessageDigest digest = sha256();
        part(digest, Integer.toString(choice.index()));
        // Choice validates that every program's index equals its position in the list.
        for (var program : choice.programs()) part(digest, program.title());
        return hex(digest);
    }

    static synchronized void remember(String identity, Choice choice, long nowMs) {
        if (!isDigest(identity) || !expire(nowMs)) return;
        String digest = choiceDigest(choice);
        if (digest == null) return;
        confirmed.remove(identity);
        confirmed.put(identity, new Entry(digest, nowMs));
        if (confirmed.size() > MAX_ENTRIES) confirmed.remove(confirmed.keySet().iterator().next());
    }

    static synchronized boolean matches(String identity, Choice choice, long nowMs) {
        if (!isDigest(identity) || !expire(nowMs)) return false;
        Entry entry = confirmed.get(identity);
        if (entry == null) return false;
        if (entry.choiceDigest().equals(choiceDigest(choice))) return true;
        confirmed.remove(identity);
        return false;
    }

    static synchronized void forget(String identity) {
        confirmed.remove(identity);
    }

    private static boolean expire(long nowMs) {
        if (nowMs < lastClockMs) confirmed.clear();
        lastClockMs = nowMs;
        if (nowMs < 0) return false;
        confirmed.values().removeIf(entry -> nowMs - entry.confirmedMs() >= TTL_MS);
        return true;
    }

    private long startMs = -1, startPositionMs, lastMs, lastPositionMs;

    boolean advanced(long positionMs, long nowMs) {
        if (positionMs < 0 || nowMs < 0) {
            reset();
            return false;
        }
        long elapsed = nowMs - lastMs, played = positionMs - lastPositionMs;
        long duration = nowMs - startMs, progress = positionMs - startPositionMs;
        // Allow 2x playback and timestamp jitter, without granting fresh jitter on every sample.
        if (startMs < 0 || elapsed < 0 || played < 0 || elapsed > 10_000
                || played > 2 * elapsed + 250 || progress > 2 * duration + 250) {
            startMs = nowMs;
            startPositionMs = positionMs;
            lastMs = nowMs;
            lastPositionMs = positionMs;
            return false;
        }
        lastMs = nowMs;
        lastPositionMs = positionMs;
        return played > 0 && duration >= PROGRESS_MS && progress >= PROGRESS_MS;
    }

    void reset() {
        startMs = -1;
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private static void part(MessageDigest digest, String text) {
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        digest.update((byte) (bytes.length >>> 24));
        digest.update((byte) (bytes.length >>> 16));
        digest.update((byte) (bytes.length >>> 8));
        digest.update((byte) bytes.length);
        digest.update(bytes);
    }

    private static String hex(MessageDigest digest) {
        StringBuilder result = new StringBuilder(64);
        for (byte b : digest.digest()) {
            result.append(Character.forDigit((b >>> 4) & 15, 16));
            result.append(Character.forDigit(b & 15, 16));
        }
        return result.toString();
    }
}
