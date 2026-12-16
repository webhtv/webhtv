package com.fongmi.android.tv.webdav;

import com.google.common.net.InetAddresses;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.google.gson.Strictness;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;

import java.io.IOException;
import java.io.StringReader;
import java.net.InetAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.regex.Pattern;

import okhttp3.HttpUrl;

import com.fongmi.android.tv.webdav.WebDavPcSyncDocument.FavoriteItem;
import com.fongmi.android.tv.webdav.WebDavPcSyncDocument.HistoryItem;
import com.fongmi.android.tv.webdav.WebDavPcSyncDocument.Preferences;
import com.fongmi.android.tv.webdav.WebDavPcSyncDocument.SubscriptionItem;

final class WebDavPcSyncCodec {
    static final int MAX_DOCUMENT_BYTES = 4 * 1024 * 1024;
    private static final String FORMAT = "webhtv-pc-sync";
    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().serializeNulls().create();
    private static final Set<String> ROOT_V1 = Set.of("format", "version", "history", "favorites",
            "historyTombstones", "favoriteTombstones");
    private static final Set<String> ROOT_V2 = Set.of("format", "version", "history", "favorites",
            "historyTombstones", "favoriteTombstones", "subscriptions", "preferences");
    private static final Set<String> HISTORY = Set.of("sourceDigest", "siteKey", "vodId", "vodName", "vodPic",
            "flag", "episodeName", "episodeId", "positionMs", "durationMs", "updatedAt", "completed",
            "vodYear", "tmdbId", "mediaType");
    private static final Set<String> FAVORITE = Set.of("kind", "siteKey", "targetId", "title", "subtitle", "vodPic", "updatedAt");
    private static final Set<String> SUBSCRIPTION = Set.of("url", "name", "updatedAt");
    private static final Set<String> PREFERENCES = Set.of("enabled", "textScale", "opacity", "updatedAt");
    private static final Set<String> FORBIDDEN_KEYS = Set.of("username", "password", "passphrase", "secret",
            "authorization", "authtoken", "token", "accesstoken", "apikey", "accesskey", "webdav", "sites",
            "spider", "config");
    private static final Pattern NON_KEY_CHARACTER = Pattern.compile("[^a-z0-9]");
    private static final Pattern INTEGER = Pattern.compile("-?(?:0|[1-9][0-9]*)");
    private static final Pattern DIGEST = Pattern.compile("[0-9a-f]{64}");
    private static final Pattern HEX_DIGEST = Pattern.compile("[0-9a-fA-F]{64}");
    private static final Pattern BAD_URL_CHARACTER = Pattern.compile("[\\x00-\\x20\\x7f\\\\]");
    private static final Pattern NUMERIC_HOST = Pattern.compile(
            "[0-9.]+|(?:[0-9]+|0x[0-9a-f]+)(?:\\.(?:[0-9]+|0x[0-9a-f]+))+");
    private static final Pattern SENSITIVE_QUERY = Pattern.compile(
            "cookie|authorization|token|sign|auth|username|password|passwd|passphrase|secret|session|api[-_]?key|access[-_]?key",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern INLINE_CREDENTIAL = Pattern.compile(
            "\\b(?:(?:cookie|set-cookie|authorization|proxy-authorization|x-api-key|x-auth-token|api[-_]?key)\\s*[:=]"
            + "|(?:token|sign|signature|secret|password|passwd|session|access[-_]?key|username|passphrase)\\s*=)",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern PROXY_CREDENTIAL = Pattern.compile(
            "(?:/|\\b)(?:s|p|%70)/[A-Za-z0-9_%~-]{16,}"
            + "|(?:%(?:25){0,3}2f|\\b)(?:s|p|%(?:25){0,3}70)%(?:25){0,3}2f[A-Za-z0-9_.%~=-]{16,}",
            Pattern.CASE_INSENSITIVE);

    private WebDavPcSyncCodec() {
    }

    static WebDavPcSyncDocument decode(byte[] bytes) throws IOException {
        JsonObject root = parse(bytes);
        if (!FORMAT.equals(string(root, "format"))) throw invalid("format");
        long version = integer(root.get("version"));
        if (version != 1 && version != WebDavPcSyncDocument.VERSION) throw invalid("version");
        fields(root, version == 1 ? ROOT_V1 : ROOT_V2);
        try {
            Map<String, SubscriptionItem> subscriptions = Map.of();
            Preferences preferences = null;
            if (version == 2) {
                subscriptions = decodeItems(root.get("subscriptions"), WebDavPcSyncCodec::decodeSubscription, SubscriptionItem::matchKey);
                if (!root.has("preferences")) throw invalid("preferences");
                if (!root.get("preferences").isJsonNull()) preferences = decodePreferences(object(root.get("preferences")));
            }
            return new WebDavPcSyncDocument(
                    decodeItems(root.get("history"), WebDavPcSyncCodec::decodeHistory, HistoryItem::matchKey),
                    decodeItems(root.get("favorites"), WebDavPcSyncCodec::decodeFavorite, FavoriteItem::matchKey),
                    decodeTombstones(root.get("historyTombstones")),
                    decodeTombstones(root.get("favoriteTombstones")), subscriptions, preferences);
        } catch (IllegalArgumentException e) {
            throw invalid("item");
        }
    }

    static byte[] encode(WebDavPcSyncDocument document) throws IOException {
        JsonObject root = new JsonObject();
        root.addProperty("format", FORMAT);
        root.addProperty("version", document.version);
        root.add("subscriptions", encodeItems(document.subscriptions, SubscriptionItem::matchKey, WebDavPcSyncCodec::encodeSubscription));
        root.add("preferences", document.preferences == null ? JsonNull.INSTANCE : encodePreferences(document.preferences));
        root.add("history", encodeItems(document.history, HistoryItem::matchKey, WebDavPcSyncCodec::encodeHistory));
        root.add("favorites", encodeItems(document.favorites, FavoriteItem::matchKey, WebDavPcSyncCodec::encodeFavorite));
        root.add("historyTombstones", encodeTombstones(document.historyTombstones));
        root.add("favoriteTombstones", encodeTombstones(document.favoriteTombstones));
        byte[] bytes = GSON.toJson(root).getBytes(StandardCharsets.UTF_8);
        if (bytes.length > MAX_DOCUMENT_BYTES) throw invalid("size");
        return bytes;
    }

    static String sourceDigest(String url) {
        String origin = trim(url);
        int end = origin.length();
        while (end > 1 && origin.charAt(end - 1) == '/') end--;
        return sha256("local|" + origin.substring(0, end));
    }

    static String episodeDigest(String input) {
        String episode = trim(input);
        if (episode.isEmpty()) return "";
        return HEX_DIGEST.matcher(episode).matches() ? episode.toLowerCase(Locale.ROOT) : sha256(episode);
    }

    static String historyKey(String sourceDigest, String siteKey, String vodId, String flag, String episodeId) {
        return String.join(":", part(sourceDigest), part(siteKey), part(vodId), part(flag), part(episodeDigest(episodeId)));
    }

    static String favoriteKey(String kind, String siteKey, String targetId) {
        return String.join(":", part(kind), part(siteKey), part(targetId));
    }

    static boolean isDigest(String value) {
        return value != null && DIGEST.matcher(value).matches();
    }

    static boolean isSafeSubscriptionUrl(String value) {
        if (value == null || value.isEmpty() || !trim(value).equals(value) || BAD_URL_CHARACTER.matcher(value).find()) return false;
        try {
            URI uri = new URI(value);
            String authority = uri.getRawAuthority();
            if (authority == null || authority.indexOf('@') >= 0 || uri.getRawFragment() != null) return false;
            HttpUrl url = HttpUrl.parse(value);
            if (url == null) return false;
            String host = url.host();
            while (host.endsWith(".")) host = host.substring(0, host.length() - 1);
            if (!portableHost(host) || PROXY_CREDENTIAL.matcher(value).find() || INLINE_CREDENTIAL.matcher(value).find()) return false;
            for (String key : url.queryParameterNames()) {
                if (SENSITIVE_QUERY.matcher(key).find()) return false;
            }
            return true;
        } catch (URISyntaxException | IllegalArgumentException e) {
            return false;
        }
    }

    private static boolean portableHost(String host) {
        if (host.endsWith(".local") || host.endsWith(".internal") || host.endsWith(".localhost")
                || host.equals("localhost.localdomain") || host.equals("metadata.goog") || host.startsWith("0x")) return false;
        if (host.indexOf(':') < 0 && host.indexOf('.') < 0) return false;
        if (host.indexOf(':') < 0 && !NUMERIC_HOST.matcher(host).matches()) return true;
        if (!InetAddresses.isInetAddress(host)) return false;
        InetAddress ip = InetAddresses.forString(host);
        if (ip.isAnyLocalAddress() || ip.isLoopbackAddress() || ip.isLinkLocalAddress()
                || ip.isSiteLocalAddress() || ip.isMulticastAddress()) return false;
        byte[] address = ip.getAddress();
        if (address.length == 4) {
            int first = address[0] & 0xff, second = address[1] & 0xff;
            return first != 0 && !(first == 100 && second >= 64 && second <= 127);
        }
        return (address[0] & 0xfe) != 0xfc;
    }

    private static JsonObject parse(byte[] bytes) throws IOException {
        if (bytes == null || bytes.length > MAX_DOCUMENT_BYTES) throw invalid("size");
        try (JsonReader reader = new JsonReader(new StringReader(utf8(bytes)))) {
            reader.setStrictness(Strictness.STRICT);
            JsonObject root = readObject(reader, 0);
            if (reader.peek() != JsonToken.END_DOCUMENT) throw invalid("JSON");
            return root;
        } catch (IOException | IllegalStateException | NumberFormatException e) {
            // Do not expose parser paths or input values, even for malformed documents.
            throw invalid("JSON");
        }
    }

    private static JsonObject readObject(JsonReader reader, int depth) throws IOException {
        if (depth > 2) throw invalid("JSON");
        reader.beginObject();
        JsonObject object = new JsonObject();
        while (reader.hasNext()) {
            String key = reader.nextName();
            if (object.has(key) || isForbiddenKey(key)) throw invalid("field");
            object.add(key, switch (reader.peek()) {
                case BEGIN_OBJECT -> readObject(reader, depth + 1);
                case STRING -> new JsonPrimitive(reader.nextString());
                case NUMBER -> number(reader.nextString());
                case BOOLEAN -> new JsonPrimitive(reader.nextBoolean());
                case NULL -> {
                    reader.nextNull();
                    yield JsonNull.INSTANCE;
                }
                default -> throw invalid("JSON");
            });
        }
        reader.endObject();
        return object;
    }

    private static JsonPrimitive number(String text) {
        // Keep lexical integers distinct from 1.0 and 1e0, as in Dart's JSON decoder.
        if (INTEGER.matcher(text).matches()) return new JsonPrimitive(Long.valueOf(text));
        return new JsonPrimitive(Double.valueOf(text));
    }

    private interface Decoder<T> {
        T decode(JsonObject object) throws IOException;
    }

    private static <T> Map<String, T> decodeItems(JsonElement value, Decoder<T> decoder, Function<T, String> matchKey) throws IOException {
        Map<String, T> result = new TreeMap<>();
        for (Map.Entry<String, JsonElement> entry : object(value).entrySet()) {
            T item = decoder.decode(object(entry.getValue()));
            if (!entry.getKey().equals(matchKey.apply(item))) throw invalid("match key");
            result.put(entry.getKey(), item);
        }
        return result;
    }

    private static <T> JsonObject encodeItems(Map<String, T> items, Function<T, String> matchKey,
                                              Function<T, JsonObject> encode) throws IOException {
        JsonObject result = new JsonObject();
        for (Map.Entry<String, T> entry : items.entrySet()) {
            T item = entry.getValue();
            if (item == null || !entry.getKey().equals(matchKey.apply(item))) throw invalid("match key");
            result.add(entry.getKey(), encode.apply(item));
        }
        return result;
    }

    private static HistoryItem decodeHistory(JsonObject raw) throws IOException {
        fields(raw, HISTORY);
        long position = integer(raw.get("positionMs"));
        long duration = integer(raw.get("durationMs"));
        JsonElement completed = raw.get("completed");
        JsonElement tmdbId = raw.get("tmdbId");
        return new HistoryItem(string(raw, "sourceDigest"), string(raw, "siteKey"), string(raw, "vodId"),
                string(raw, "vodName"), optionalString(raw, "vodPic"), string(raw, "flag"),
                string(raw, "episodeName"), string(raw, "episodeId"), position, duration, integer(raw.get("updatedAt")),
                absent(completed) ? duration > 0 && position >= duration - 5000 : bool(completed),
                optionalString(raw, "vodYear"), absent(tmdbId) ? 0 : integer(tmdbId), optionalString(raw, "mediaType"));
    }

    private static JsonObject encodeHistory(HistoryItem item) {
        JsonObject out = new JsonObject();
        out.addProperty("sourceDigest", item.sourceDigest());
        out.addProperty("siteKey", item.siteKey());
        out.addProperty("vodId", item.vodId());
        out.addProperty("vodName", item.vodName());
        out.addProperty("flag", item.flag());
        out.addProperty("episodeName", item.episodeName());
        out.addProperty("episodeId", item.episodeId());
        out.addProperty("positionMs", item.positionMs());
        out.addProperty("durationMs", item.durationMs());
        out.addProperty("updatedAt", item.updatedAt());
        out.addProperty("completed", item.completed());
        if (item.vodPic() != null && !item.vodPic().isEmpty()) out.addProperty("vodPic", item.vodPic());
        if (!item.vodYear().isEmpty()) out.addProperty("vodYear", item.vodYear());
        if (item.tmdbId() > 0) out.addProperty("tmdbId", item.tmdbId());
        if (!item.mediaType().isEmpty()) out.addProperty("mediaType", item.mediaType());
        return out;
    }

    private static FavoriteItem decodeFavorite(JsonObject raw) throws IOException {
        fields(raw, FAVORITE);
        return new FavoriteItem(string(raw, "kind"), string(raw, "siteKey"), string(raw, "targetId"),
                string(raw, "title"), optionalString(raw, "subtitle"), optionalString(raw, "vodPic"), integer(raw.get("updatedAt")));
    }

    private static JsonObject encodeFavorite(FavoriteItem item) {
        JsonObject out = new JsonObject();
        out.addProperty("kind", item.kind());
        out.addProperty("siteKey", item.siteKey());
        out.addProperty("targetId", item.targetId());
        out.addProperty("title", item.title());
        if (item.subtitle() != null) out.addProperty("subtitle", item.subtitle());
        if (!item.vodPic().isEmpty()) out.addProperty("vodPic", item.vodPic());
        out.addProperty("updatedAt", item.updatedAt());
        return out;
    }

    private static SubscriptionItem decodeSubscription(JsonObject raw) throws IOException {
        fields(raw, SUBSCRIPTION);
        return new SubscriptionItem(string(raw, "url"), string(raw, "name"), integer(raw.get("updatedAt")));
    }

    private static JsonObject encodeSubscription(SubscriptionItem item) {
        JsonObject out = new JsonObject();
        out.addProperty("url", item.url());
        out.addProperty("name", item.name());
        out.addProperty("updatedAt", item.updatedAt());
        return out;
    }

    private static Preferences decodePreferences(JsonObject raw) throws IOException {
        fields(raw, PREFERENCES);
        return new Preferences(bool(raw.get("enabled")), decimal(raw.get("textScale")), decimal(raw.get("opacity")),
                integer(raw.get("updatedAt")));
    }

    private static JsonObject encodePreferences(Preferences preferences) {
        JsonObject out = new JsonObject();
        out.addProperty("enabled", preferences.enabled());
        out.addProperty("textScale", preferences.textScale());
        out.addProperty("opacity", preferences.opacity());
        out.addProperty("updatedAt", preferences.updatedAt());
        return out;
    }

    private static Map<String, Long> decodeTombstones(JsonElement value) throws IOException {
        Map<String, Long> result = new TreeMap<>();
        for (Map.Entry<String, JsonElement> entry : object(value).entrySet()) {
            long timestamp = integer(entry.getValue());
            validateTombstone(entry.getKey(), timestamp);
            result.put(entry.getKey(), timestamp);
        }
        return result;
    }

    private static JsonObject encodeTombstones(Map<String, Long> tombstones) throws IOException {
        JsonObject result = new JsonObject();
        for (Map.Entry<String, Long> entry : tombstones.entrySet()) {
            validateTombstone(entry.getKey(), entry.getValue());
            result.addProperty(entry.getKey(), entry.getValue());
        }
        return result;
    }

    private static void validateTombstone(String key, Long timestamp) throws IOException {
        if (key.isEmpty() || isForbiddenKey(key)) throw invalid("tombstone key");
        if (timestamp == null || timestamp <= 0) throw invalid("tombstone timestamp");
    }

    private static boolean isForbiddenKey(String key) {
        return FORBIDDEN_KEYS.contains(NON_KEY_CHARACTER.matcher(key.toLowerCase(Locale.ROOT)).replaceAll(""));
    }

    private static JsonObject object(JsonElement value) throws IOException {
        if (value == null || !value.isJsonObject()) throw invalid("object");
        return value.getAsJsonObject();
    }

    private static void fields(JsonObject object, Set<String> allowed) throws IOException {
        if (!allowed.containsAll(object.keySet())) throw invalid("field");
    }

    private static boolean absent(JsonElement value) {
        return value == null || value.isJsonNull();
    }

    private static String string(JsonObject object, String key) throws IOException {
        JsonElement value = object.get(key);
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) throw invalid("string");
        return value.getAsString();
    }

    private static String optionalString(JsonObject object, String key) throws IOException {
        return absent(object.get(key)) ? null : string(object, key);
    }

    private static long integer(JsonElement value) throws IOException {
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()
                || !(value.getAsNumber() instanceof Long)) throw invalid("integer");
        return value.getAsLong();
    }

    private static double decimal(JsonElement value) throws IOException {
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()) throw invalid("number");
        return value.getAsDouble();
    }

    private static boolean bool(JsonElement value) throws IOException {
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isBoolean()) throw invalid("boolean");
        return value.getAsBoolean();
    }

    private static String utf8(byte[] bytes) throws CharacterCodingException {
        return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
    }

    static String trim(String value) {
        int start = 0, end = value.length();
        while (start < end && trimSpace(value.charAt(start))) start++;
        while (end > start && trimSpace(value.charAt(end - 1))) end--;
        return value.substring(start, end);
    }

    // Dart String.trim uses Unicode White_Space plus the BOM.
    private static boolean trimSpace(char c) {
        return (c >= 0x09 && c <= 0x0d) || c == 0x20 || c == 0x85 || c == 0xa0 || c == 0x1680
                || (c >= 0x2000 && c <= 0x200a) || c == 0x2028 || c == 0x2029 || c == 0x202f
                || c == 0x205f || c == 0x3000 || c == 0xfeff;
    }

    private static String part(String text) {
        return Base64.getUrlEncoder().encodeToString(text.getBytes(StandardCharsets.UTF_8));
    }

    private static String sha256(String text) {
        byte[] digest;
        try {
            digest = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new AssertionError(e);
        }
        StringBuilder hex = new StringBuilder(64);
        for (byte b : digest) hex.append(Character.forDigit((b & 0xff) >>> 4, 16)).append(Character.forDigit(b & 0xf, 16));
        return hex.toString();
    }

    private static IOException invalid(String detail) {
        return new IOException("Invalid PC WebDAV " + detail);
    }
}
