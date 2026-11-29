package com.fongmi.android.tv.player.exo;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.regex.Pattern;

public final class HlsQueueAdmission {
    public enum Decision { ACCEPTED, NOT_FINITE_VOD, UNSUPPORTED_LAYOUT, UNSUPPORTED_ENCRYPTION, INVALID_KEY, UNSAFE_KEY_TARGET }

    private static final Pattern ATTRIBUTE = Pattern.compile("([A-Z0-9-]+)=(\"[^\"\\r\\n]*\"|[^,\"\\r\\n]+)");
    private static final Set<String> KEY_ATTRIBUTES = Set.of("METHOD", "URI", "KEYFORMAT", "KEYFORMATVERSIONS", "IV");

    private HlsQueueAdmission() {}

    public static Decision check(String manifest, Predicate<String> safeKey) {
        String[] lines = manifest.split("\\r?\\n");
        if (lines.length == 0 || !"#EXTM3U".equals(lines[0])) return Decision.NOT_FINITE_VOD;
        boolean ended = false;
        for (String raw : lines) {
            String line = raw.trim();
            if (line.startsWith("#EXT-X-STREAM-INF:") || line.startsWith("#EXT-X-I-FRAME-STREAM-INF:")
                    || line.startsWith("#EXT-X-MEDIA:") || line.startsWith("#EXT-X-SESSION-KEY:")) return Decision.UNSUPPORTED_LAYOUT;
            if (line.equals("#EXT-X-ENDLIST")) ended = true;
            if (line.equals("#EXT-X-KEY")) return Decision.INVALID_KEY;
            if (line.startsWith("#EXT-X-KEY:")) {
                Decision key = checkKey(line.substring("#EXT-X-KEY:".length()), safeKey);
                if (key != Decision.ACCEPTED) return key;
            }
        }
        return ended ? Decision.ACCEPTED : Decision.NOT_FINITE_VOD;
    }

    private static Decision checkKey(String source, Predicate<String> safeKey) {
        Map<String, String> values = new HashMap<>();
        var cursor = ATTRIBUTE.matcher(source);
        for (int i = 0; i < source.length(); ) {
            if (!cursor.region(i, source.length()).lookingAt() || values.putIfAbsent(cursor.group(1), cursor.group(2)) != null)
                return Decision.INVALID_KEY;
            i = cursor.end();
            if (i == source.length()) break;
            if (source.charAt(i++) != ',' || i == source.length()) return Decision.INVALID_KEY;
        }
        String method = values.get("METHOD");
        if (method == null) return Decision.INVALID_KEY;
        if ("NONE".equals(method)) return values.size() == 1 ? Decision.ACCEPTED : Decision.INVALID_KEY;
        if (!"AES-128".equals(method) || !"\"identity\"".equals(values.getOrDefault("KEYFORMAT", "\"identity\""))
                || !"\"1\"".equals(values.getOrDefault("KEYFORMATVERSIONS", "\"1\""))) return Decision.UNSUPPORTED_ENCRYPTION;
        if (!KEY_ATTRIBUTES.containsAll(values.keySet())) return Decision.INVALID_KEY;
        String uri = values.get("URI");
        if (uri == null || uri.length() <= 2 || !uri.startsWith("\"") || !uri.endsWith("\"")) return Decision.INVALID_KEY;
        uri = uri.substring(1, uri.length() - 1);
        String iv = values.get("IV");
        if (uri.contains("{$") || uri.chars().anyMatch(c -> c <= 32 || c == 127 || c == '\\')
                || iv != null && !iv.matches("0[xX][0-9A-Fa-f]{1,32}")) return Decision.INVALID_KEY;
        return safeKey.test(uri) ? Decision.ACCEPTED : Decision.UNSAFE_KEY_TARGET;
    }
}
