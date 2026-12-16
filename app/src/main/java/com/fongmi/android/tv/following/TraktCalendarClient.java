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
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import okhttp3.HttpUrl;
import okhttp3.Request;
import okhttp3.Response;

/**
 * Fetches public Trakt show schedules for a week/day window using a user-supplied Client ID.
 * Converts UTC/offset first_aired timestamps into Asia/Shanghai calendar dates.
 */
public final class TraktCalendarClient {

    public static final ZoneId TIME_ZONE = ZoneId.of("Asia/Shanghai");

    public interface Transport {
        String get(HttpUrl url, Map<String, String> headers) throws IOException;
    }

    private TraktCalendarClient() {
    }

    public static Request buildWeekRequest(LocalDate weekStart, String clientId) {
        if (clientId == null || clientId.trim().isEmpty()) {
            throw new IllegalArgumentException("Trakt Client ID unavailable");
        }
        LocalDate start = FollowingCalendarPolicy.weekStart(weekStart == null ? LocalDate.now(TIME_ZONE) : weekStart);
        HttpUrl url = new HttpUrl.Builder()
                .scheme("https")
                .host("api.trakt.tv")
                .addPathSegments("calendars/all/shows")
                .addPathSegment(start.minusDays(1).toString())
                .addPathSegment("8")
                .addQueryParameter("extended", "full")
                .build();
        return new Request.Builder()
                .url(url)
                .header("Content-Type", "application/json")
                .header("User-Agent", "WebHTV/" + BuildConfig.VERSION_NAME)
                .header("trakt-api-version", "2")
                .header("trakt-api-key", clientId.trim())
                .build();
    }

    public static List<DiscoveryEntry> fetchWeek(LocalDate weekStart, String clientId) throws IOException {
        return fetchWeek(weekStart, clientId, (url, headers) -> {
            Request.Builder builder = new Request.Builder().url(url);
            for (Map.Entry<String, String> entry : headers.entrySet()) {
                builder.header(entry.getKey(), entry.getValue());
            }
            try (Response response = OkHttp.client(15_000).newCall(builder.build()).execute()) {
                if (!response.isSuccessful() || response.body() == null) {
                    throw new IOException("Trakt HTTP " + response.code());
                }
                return response.body().string();
            }
        });
    }

    public static List<DiscoveryEntry> fetchWeek(LocalDate weekStart, String clientId, Transport transport) throws IOException {
        LocalDate start = FollowingCalendarPolicy.weekStart(weekStart == null ? LocalDate.now(TIME_ZONE) : weekStart);
        Request request = buildWeekRequest(start, clientId);
        Map<String, String> headers = new LinkedHashMap<>();
        for (String name : request.headers().names()) {
            headers.put(name, request.header(name));
        }
        String body = transport.get(request.url(), headers);
        return parseWindow(body, start, start.plusDays(6));
    }

    public static List<DiscoveryEntry> parseWindow(String body, LocalDate fromDate, LocalDate toDate) {
        if (body == null || body.trim().isEmpty()) throw new IllegalArgumentException("Empty Trakt calendar");
        JsonElement root = JsonParser.parseString(body);
        if (!root.isJsonArray()) throw new IllegalArgumentException("Invalid Trakt calendar response");
        Map<String, DiscoveryEntry> entries = new LinkedHashMap<>();
        for (JsonElement rowEl : root.getAsJsonArray()) {
            if (!rowEl.isJsonObject()) continue;
            JsonObject row = rowEl.getAsJsonObject();
            LocalDate aired = parseAiredDate(string(row, "first_aired"));
            if (aired == null) continue;
            if (fromDate != null && aired.isBefore(fromDate)) continue;
            if (toDate != null && aired.isAfter(toDate)) continue;
            JsonObject show = obj(row, "show");
            JsonObject ids = obj(show, "ids");
            JsonObject episode = obj(row, "episode");
            if (show == null || ids == null || episode == null) continue;
            long tmdb = integer(ids, "tmdb");
            long trakt = integer(ids, "trakt");
            if (tmdb <= 0 && trakt <= 0) continue;
            String id = tmdb > 0 ? "tmdb:tv:" + tmdb : "trakt:show:" + trakt;
            String title = string(show, "title");
            if (title.isEmpty()) continue;
            int season = (int) integer(episode, "season");
            int number = (int) integer(episode, "number");
            if (season < 0 || number <= 0) continue;
            String epTitle = string(episode, "title");
            String poster = extractImage(obj(show, "images"), "poster");
            String year = integer(show, "year") > 0 ? String.valueOf(integer(show, "year")) : "";
            String originalTitle = string(show, "original_title");
            String key = id + "|" + aired + "|s" + season + "e" + number;
            entries.putIfAbsent(key, new DiscoveryEntry(
                    id, title, poster, epTitle, season, number, aired,
                    Provider.TRAKT, false, title, originalTitle,
                    string(show, "overview"), year));
        }
        return new ArrayList<>(entries.values());
    }

    static LocalDate parseAiredDate(String firstAired) {
        if (firstAired == null || firstAired.isEmpty()) return null;
        try {
            return OffsetDateTime.parse(firstAired).atZoneSameInstant(TIME_ZONE).toLocalDate();
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    static String extractImage(JsonObject images, String field) {
        if (images == null || !images.has(field) || !images.get(field).isJsonArray()) return "";
        JsonArray array = images.getAsJsonArray(field);
        for (JsonElement el : array) {
            if (!el.isJsonPrimitive() || !el.getAsJsonPrimitive().isString()) continue;
            String raw = el.getAsString().trim();
            if (raw.isEmpty()) continue;
            String candidate;
            if (raw.startsWith("//")) candidate = "https:" + raw;
            else if (raw.startsWith("https://") || raw.startsWith("http://")) candidate = raw;
            else if (raw.contains(":") || raw.startsWith("/")) continue;
            else candidate = "https://" + raw;
            HttpUrl parsed = HttpUrl.parse(candidate);
            if (parsed != null && parsed.username().isEmpty() && parsed.password().isEmpty()) {
                return parsed.toString();
            }
        }
        return "";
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
}
