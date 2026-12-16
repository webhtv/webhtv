package com.fongmi.android.tv.metadata;

import com.fongmi.android.tv.metadata.DetailMetadata.Source;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class MetadataComments {
    public static final int PAGE_SIZE = 5;
    public enum Kind { SHORT, REVIEW }

    private static final Pattern ACTIVE_HTML = Pattern.compile("(?is)<(script|style|iframe|object)\\b[^>]*>.*?(?:</\\1\\s*>|$)");
    private static final Pattern TAGS = Pattern.compile("(?s)<!--.*?(?:-->|$)|<[^>]*>");
    private static final Pattern ENTITIES = Pattern.compile("&(#(?:[xX][0-9a-fA-F]+|[0-9]+)|[a-zA-Z]+);");
    private static final Pattern SPACING = Pattern.compile("[\\p{Z}\\s]+");
    private static final Map<String, String> NAMED = Map.ofEntries(
            Map.entry("amp", "&"), Map.entry("lt", "<"), Map.entry("gt", ">"),
            Map.entry("quot", "\""), Map.entry("apos", "'"), Map.entry("nbsp", " "),
            Map.entry("copy", "©"), Map.entry("reg", "®"), Map.entry("trade", "™"),
            Map.entry("hellip", "…"), Map.entry("mdash", "—"), Map.entry("ndash", "–"),
            Map.entry("lsquo", "‘"), Map.entry("rsquo", "’"), Map.entry("ldquo", "“"), Map.entry("rdquo", "”"),
            Map.entry("bull", "•"), Map.entry("middot", "·"), Map.entry("laquo", "«"), Map.entry("raquo", "»"),
            Map.entry("ensp", " "), Map.entry("emsp", " "), Map.entry("thinsp", " "));

    private MetadataComments() {}

    public record Entry(Source source, Kind kind, String id, String title, String text, String author,
                        double rating, int ratingScale, String date, int votes, int replies, String url) {
        public Entry {
            Objects.requireNonNull(source);
            Objects.requireNonNull(kind);
            id = DetailMetadata.text(id);
            title = plainText(title);
            text = plainText(text);
            author = plainText(author);
            date = plainText(date);
            url = url == null ? "" : url;
            if (id.isEmpty() || !Double.isFinite(rating) || rating < 0 || ratingScale < 0
                    || rating > ratingScale || votes < 0 || replies < 0) throw new IllegalArgumentException("Invalid comment");
        }

        public URI safeExternalUri() {
            if (url.indexOf('\\') >= 0 || url.chars().anyMatch(Character::isISOControl)
                    || Pattern.compile("(?i)%(?:0[0-9a-f]|1[0-9a-f]|7f|5c)").matcher(url).find()) return null;
            try {
                URI uri = new URI(url);
                String scheme = uri.getScheme();
                if (scheme == null || !(scheme.equalsIgnoreCase("http") || scheme.equalsIgnoreCase("https"))) return null;
                String host = uri.getHost();
                if (host == null || uri.getRawUserInfo() != null) return null;
                host = host.toLowerCase(Locale.ROOT);
                if (!(host.equals("douban.com") || host.endsWith(".douban.com"))) return null;
                for (String label : host.split("\\.", -1)) {
                    if (!label.matches("[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?")) return null;
                }
                int port = uri.getPort();
                if (port != -1 && port != (scheme.equalsIgnoreCase("https") ? 443 : 80)) return null;
                return uri;
            } catch (URISyntaxException e) {
                return null;
            }
        }
    }

    public record Page(Kind kind, List<Entry> entries, int total, int offset, int rawCount) {
        public Page {
            Objects.requireNonNull(kind);
            if (total < 0 || offset < 0 || rawCount < 0 || rawCount > Integer.MAX_VALUE - offset)
                throw new IllegalArgumentException("Invalid comment pagination");
            Map<EntryKey, Entry> unique = new LinkedHashMap<>();
            if (entries != null) for (Entry entry : entries) {
                if (entry != null) unique.putIfAbsent(new EntryKey(entry.source(), entry.kind(), entry.id()), entry);
            }
            entries = List.copyOf(unique.values());
        }
        public int nextOffset() { return offset + rawCount; }
        public boolean hasMore() { return rawCount > 0 && nextOffset() < total; }
    }

    private record EntryKey(Source source, Kind kind, String id) {}

    public static String plainText(String value) {
        if (value == null || value.isEmpty()) return "";
        String stripped = TAGS.matcher(ACTIVE_HTML.matcher(value).replaceAll(" ")).replaceAll(" ");
        Matcher matcher = ENTITIES.matcher(stripped);
        StringBuffer decoded = new StringBuffer();
        while (matcher.find()) {
            String entity = matcher.group(1);
            String replacement = NAMED.get(entity);
            if (entity.startsWith("#")) {
                try {
                    boolean hex = entity.length() > 2 && (entity.charAt(1) == 'x' || entity.charAt(1) == 'X');
                    int code = Integer.parseInt(entity.substring(hex ? 2 : 1), hex ? 16 : 10);
                    if (Character.isValidCodePoint(code) && !(code >= 0xD800 && code <= 0xDFFF))
                        replacement = Character.isISOControl(code) ? " " : new String(Character.toChars(code));
                } catch (IllegalArgumentException ignored) {}
            }
            matcher.appendReplacement(decoded, Matcher.quoteReplacement(replacement == null ? matcher.group() : replacement));
        }
        matcher.appendTail(decoded);
        return SPACING.matcher(decoded).replaceAll(" ").trim();
    }
}
