package com.fongmi.android.tv.following;

import com.fongmi.android.tv.BuildConfig;
import com.fongmi.android.tv.following.FollowingCalendarPolicy.DiscoveryEntry;
import com.fongmi.android.tv.following.FollowingCalendarPolicy.Provider;
import com.github.catvod.net.OkHttp;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import okhttp3.HttpUrl;
import okhttp3.Request;
import okhttp3.Response;

/**
 * Fetches and parses Bangumi's current-week broadcast schedule.
 * Routes mirror first (api.kazumi.fyi), then official endpoints (next.bgm.tv, api.bgm.tv).
 */
public final class BangumiCalendarClient {

    public static final ZoneId TIME_ZONE = ZoneId.of("Asia/Shanghai");
    private static final String MIRROR = "https://api.kazumi.fyi/";
    private static final List<String> COVER_HOSTS = Arrays.asList("lain.bgm.tv", "lain.bangumi.tv");

    public interface Transport {
        String get(HttpUrl url, Map<String, String> headers) throws IOException;
    }

    private BangumiCalendarClient() {
    }

    public static List<HttpUrl> routes() {
        return Arrays.asList(
                HttpUrl.get(MIRROR + "p1/calendar"),
                HttpUrl.get("https://next.bgm.tv/p1/calendar"),
                HttpUrl.get("https://api.bgm.tv/calendar")
        );
    }

    public static List<DiscoveryEntry> fetchWeek(LocalDate today) throws IOException {
        return fetchWeek(today, (url, headers) -> {
            Request.Builder builder = new Request.Builder().url(url);
            for (Map.Entry<String, String> entry : headers.entrySet()) {
                builder.header(entry.getKey(), entry.getValue());
            }
            try (Response response = OkHttp.client(15_000).newCall(builder.build()).execute()) {
                if (!response.isSuccessful() || response.body() == null) {
                    throw new IOException("Bangumi HTTP " + response.code());
                }
                return response.body().string();
            }
        });
    }

    public static List<DiscoveryEntry> fetchWeek(LocalDate today, Transport transport) throws IOException {
        LocalDate anchor = today == null ? LocalDate.now(TIME_ZONE) : today;
        Map<String, String> headers = Collections.singletonMap(
                "User-Agent", "WebHTV/" + BuildConfig.VERSION_NAME + " (Android)");
        IOException lastError = null;
        for (HttpUrl url : routes()) {
            try {
                String body = transport.get(url, headers);
                return parseWeek(body, anchor);
            } catch (IOException | RuntimeException error) {
                lastError = error instanceof IOException ? (IOException) error : new IOException(error.getMessage(), error);
            }
        }
        throw lastError != null ? lastError : new IOException("Bangumi calendar unavailable");
    }

    public static List<DiscoveryEntry> parseWeek(String body, LocalDate today) {
        if (body == null || body.trim().isEmpty()) throw new IllegalArgumentException("Empty Bangumi calendar");
        LocalDate anchor = today == null ? LocalDate.now(TIME_ZONE) : today;
        LocalDate weekStart = FollowingCalendarPolicy.weekStart(anchor);
        JsonElement root = JsonParser.parseString(body);
        if (root.isJsonObject()) return parseNext(root.getAsJsonObject(), weekStart);
        if (!root.isJsonArray()) throw new IllegalArgumentException("Invalid Bangumi calendar response");
        Map<String, DiscoveryEntry> entries = new LinkedHashMap<>();
        for (JsonElement element : root.getAsJsonArray()) {
            if (!element.isJsonObject()) continue;
            JsonObject bucket = element.getAsJsonObject();
            long weekdayId = integer(obj(bucket, "weekday"), "id");
            if (weekdayId < 1 || weekdayId > 7) continue;
            LocalDate date = weekStart.plusDays(weekdayId - 1);
            JsonArray items = bucket.has("items") && bucket.get("items").isJsonArray()
                    ? bucket.getAsJsonArray("items") : null;
            if (items == null) continue;
            for (JsonElement itemEl : items) {
                if (!itemEl.isJsonObject()) continue;
                DiscoveryEntry entry = parseSubject(itemEl.getAsJsonObject(), date);
                if (entry != null) entries.putIfAbsent(entry.identityKey + "|" + date, entry);
            }
        }
        return new ArrayList<>(entries.values());
    }

    private static List<DiscoveryEntry> parseNext(JsonObject root, LocalDate weekStart) {
        Map<String, DiscoveryEntry> entries = new LinkedHashMap<>();
        for (int weekday = 1; weekday <= 7; weekday++) {
            String key = String.valueOf(weekday);
            if (!root.has(key) || !root.get(key).isJsonArray()) {
                throw new IllegalArgumentException("Invalid Bangumi next calendar response");
            }
            LocalDate date = weekStart.plusDays(weekday - 1);
            for (JsonElement rowEl : root.getAsJsonArray(key)) {
                if (!rowEl.isJsonObject()) continue;
                JsonObject subject = obj(rowEl.getAsJsonObject(), "subject");
                if (subject == null) continue;
                DiscoveryEntry entry = parseSubject(subject, date);
                if (entry != null) entries.putIfAbsent(entry.identityKey + "|" + date, entry);
            }
        }
        return new ArrayList<>(entries.values());
    }

    private static DiscoveryEntry parseSubject(JsonObject subject, LocalDate date) {
        long id = integer(subject, "id");
        if (id <= 0) return null;
        long type = integer(subject, "type");
        if (type != 2L || isAdult(subject)) return null;
        String originalName = string(subject, "name");
        String name = string(subject, "name_cn");
        if (name.isEmpty()) name = string(subject, "nameCN");
        if (name.isEmpty()) name = originalName;
        if (name.isEmpty()) return null;
        LocalDate premiere = FollowingCalendarPolicy.parseAirDate(firstNonEmpty(
                string(subject, "air_date"),
                string(subject, "date"),
                string(obj(subject, "airtime"), "date")));
        if (premiere != null && premiere.isAfter(date)) return null;
        String pic = extractPoster(subject);
        String score = extractScore(subject);
        String subTitle = score.isEmpty() ? "" : ("★ " + score);
        String year = premiere == null ? "" : String.valueOf(premiere.getYear());
        return new DiscoveryEntry(
                "bangumi:subject:" + id, name, pic, subTitle, 0, 0, date,
                Provider.BANGUMI, true, name, originalName,
                firstNonEmpty(string(subject, "summary"), string(subject, "short_summary")), year);
    }

    static String extractPoster(JsonObject subject) {
        JsonObject images = obj(subject, "images");
        if (images != null) {
            for (String key : new String[]{"large", "common", "medium", "small"}) {
                String candidate = upgradeCoverUrl(string(images, key));
                if (!candidate.isEmpty()) return candidate;
            }
        }
        return upgradeCoverUrl(string(subject, "image"));
    }

    static String upgradeCoverUrl(String raw) {
        if (raw == null) return "";
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) return "";
        HttpUrl parsed = HttpUrl.parse(trimmed.startsWith("//") ? "https:" + trimmed : trimmed);
        if (parsed == null || !parsed.username().isEmpty() || !parsed.password().isEmpty()) return "";
        String scheme = parsed.scheme();
        if (!"http".equals(scheme) && !"https".equals(scheme)) return "";
        if ("http".equals(scheme) && COVER_HOSTS.contains(parsed.host())) {
            return parsed.newBuilder().scheme("https").build().toString();
        }
        return parsed.toString();
    }

    private static String extractScore(JsonObject subject) {
        JsonObject rating = obj(subject, "rating");
        JsonElement score = rating != null && rating.has("score") ? rating.get("score") : subject.get("score");
        if (score == null || !score.isJsonPrimitive() || !score.getAsJsonPrimitive().isNumber()) return "";
        try {
            double val = score.getAsDouble();
            if (!Double.isFinite(val) || val <= 0 || val > 10) return "";
            return score.getAsBigDecimal().stripTrailingZeros().toPlainString();
        } catch (RuntimeException ignored) {
            return "";
        }
    }

    private static boolean isAdult(JsonObject subject) {
        JsonElement nsfw = subject.get("nsfw");
        return nsfw != null && nsfw.isJsonPrimitive() && nsfw.getAsJsonPrimitive().isBoolean() && nsfw.getAsBoolean();
    }

    private static JsonObject obj(JsonObject parent, String key) {
        if (parent == null || !parent.has(key)) return null;
        JsonElement el = parent.get(key);
        return el != null && el.isJsonObject() ? el.getAsJsonObject() : null;
    }

    private static String string(JsonObject parent, String key) {
        if (parent == null || !parent.has(key)) return "";
        JsonElement el = parent.get(key);
        return el != null && el.isJsonPrimitive() && el.getAsJsonPrimitive().isString() ? el.getAsString().trim() : "";
    }

    private static long integer(JsonObject parent, String key) {
        if (parent == null || !parent.has(key)) return -1;
        JsonElement el = parent.get(key);
        if (el == null || !el.isJsonPrimitive() || !el.getAsJsonPrimitive().isNumber()) return -1;
        try {
            return el.getAsBigDecimal().longValueExact();
        } catch (RuntimeException ignored) {
            return -1;
        }
    }

    private static String firstNonEmpty(String... values) {
        for (String v : values) {
            if (v != null && !v.isEmpty()) return v;
        }
        return "";
    }
}
