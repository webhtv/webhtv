package com.fongmi.android.tv.following;

import com.fongmi.android.tv.bean.TmdbConfig;
import com.fongmi.android.tv.utils.TmdbProxy;
import com.fongmi.android.tv.following.FollowingCalendarPolicy.DiscoveryEntry;
import com.fongmi.android.tv.following.FollowingCalendarPolicy.Provider;
import com.fongmi.android.tv.service.TmdbService;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Fetches public TMDB TV airing schedules for a week using /discover/tv with air_date.gte/lte per day.
 */
public final class TmdbCalendarClient {

    public interface DayReader {
        JsonObject readDay(LocalDate date, TmdbConfig config) throws Exception;
    }

    private TmdbCalendarClient() {
    }

    public static List<DiscoveryEntry> fetchWeek(LocalDate weekStart, TmdbConfig config) throws Exception {
        TmdbService service = new TmdbService();
        return fetchWeek(weekStart, config, (date, cfg) -> service.discoverAiringDay(date.toString(), 1, cfg).body);
    }

    public static List<DiscoveryEntry> fetchWeek(LocalDate weekStart, TmdbConfig config, DayReader reader) throws Exception {
        if (config == null || !config.isReady()) {
            throw new IllegalStateException("Please configure TMDB API key");
        }
        LocalDate start = FollowingCalendarPolicy.weekStart(weekStart == null ? LocalDate.now(BangumiCalendarClient.TIME_ZONE) : weekStart);
        List<DiscoveryEntry> out = new ArrayList<>();
        Exception firstError = null;
        for (int i = 0; i < 7; i++) {
            if (Thread.currentThread().isInterrupted()) break;
            LocalDate day = start.plusDays(i);
            try {
                JsonObject body = reader.readDay(day, config);
                out.addAll(parseDay(body, day, config.getImageBase()));
            } catch (TmdbService.RateLimitException rateLimit) {
                throw rateLimit;
            } catch (Exception error) {
                if (firstError == null) firstError = error;
            }
        }
        if (out.isEmpty() && firstError != null) throw firstError;
        return out;
    }

    public static List<DiscoveryEntry> parseDay(JsonObject body, LocalDate date, String imageBase) {
        if (body == null || date == null || !body.has("results") || !body.get("results").isJsonArray()) {
            return java.util.Collections.emptyList();
        }
        JsonArray results = body.getAsJsonArray("results");
        Map<String, DiscoveryEntry> entries = new LinkedHashMap<>();
        int count = 0;
        for (JsonElement element : results) {
            if (!element.isJsonObject()) continue;
            JsonObject item = element.getAsJsonObject();
            if (isAdult(item)) continue;
            long id = integer(item, "id");
            if (id <= 0) continue;
            String title = string(item, "name");
            if (title.isEmpty()) title = string(item, "original_name");
            if (title.isEmpty()) continue;
            String posterPath = string(item, "poster_path");
            String poster = posterPath.isEmpty() ? "" : TmdbProxy.imageUrl(imageBase, posterPath);
            String rating = formatVote(item.get("vote_average"));
            String sub = rating.isEmpty() ? "" : ("★ " + rating);
            String originalTitle = string(item, "original_name");
            String firstAirDate = string(item, "first_air_date");
            String year = firstAirDate.length() >= 4 ? firstAirDate.substring(0, 4) : "";
            String key = "tmdb:tv:" + id;
            entries.putIfAbsent(key + "|" + date, new DiscoveryEntry(
                    key, title, poster, sub, 0, 0, date, Provider.TMDB, false, title,
                    originalTitle, string(item, "overview"), year));
            if (++count >= 20) break;
        }
        return new ArrayList<>(entries.values());
    }

    private static boolean isAdult(JsonObject item) {
        JsonElement el = item.get("adult");
        return el != null && el.isJsonPrimitive() && el.getAsJsonPrimitive().isBoolean() && el.getAsBoolean();
    }

    private static String formatVote(JsonElement el) {
        if (el == null || !el.isJsonPrimitive() || !el.getAsJsonPrimitive().isNumber()) return "";
        try {
            double v = el.getAsDouble();
            if (!Double.isFinite(v) || v <= 0 || v > 10) return "";
            return String.format(java.util.Locale.US, "%.1f", v);
        } catch (RuntimeException ignored) {
            return "";
        }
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
