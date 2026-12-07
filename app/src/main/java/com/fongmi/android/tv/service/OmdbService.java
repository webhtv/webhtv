package com.fongmi.android.tv.service;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

public final class OmdbService {
    private static final String BASE_URL = "https://www.omdbapi.com/";
    private static final OkHttpClient CLIENT = new OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS).readTimeout(8, TimeUnit.SECONDS)
            .callTimeout(10, TimeUnit.SECONDS).build();
    private static final ReentrantLock LOCK = new ReentrantLock();
    private record Key(String url, String id, String key) {}
    private record Cached(JsonObject value, long until) {}
    private static final Map<Key, Cached> CACHE = new LinkedHashMap<>(16, .75f, true);
    private OmdbService() {}

    public static boolean validId(String id) { return id != null && id.matches("tt[0-9]{7,10}"); }
    public static boolean validKey(String key) { return key != null && key.matches("[A-Za-z0-9]{1,64}"); }

    public static Double rating(JsonObject json) {
        try {
            var element = json.get("imdbRating");
            if (element == null || !element.isJsonPrimitive()) return null;
            String raw = element.getAsString();
            if (!raw.matches("[0-9]+(?:[.][0-9]+)?")) return null;
            double value = Double.parseDouble(raw);
            return Double.isFinite(value) && value >= 0 && value <= 10 ? value : null;
        } catch (RuntimeException e) { return null; }
    }

    public static JsonObject fetch(String imdbId, String apiKey) throws IOException { return fetch(BASE_URL, imdbId, apiKey); }

    static JsonObject fetch(String baseUrl, String imdbId, String apiKey) throws IOException {
        if (baseUrl == null || baseUrl.isBlank() || !validId(imdbId) || !validKey(apiKey)) return null;
        throwIfInterrupted();
        try { LOCK.lockInterruptibly(); }
        catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new CancellationException(); }
        try {
            Key key = new Key(baseUrl, imdbId, apiKey);
            Cached cached = CACHE.get(key);
            if (cached != null && System.currentTimeMillis() < cached.until()) return cached.value() == null ? null : cached.value().deepCopy();
            HttpUrl parsed = HttpUrl.parse(baseUrl);
            if (parsed == null) throw new IllegalArgumentException("Invalid OMDb base URL");
            HttpUrl url = parsed.newBuilder().addQueryParameter("i", imdbId).addQueryParameter("apikey", apiKey).build();
            JsonObject json = null;
            try (Response response = CLIENT.newCall(new Request.Builder().url(url).build()).execute()) {
                throwIfInterrupted();
                if (response.isSuccessful() && response.body() != null) {
                    try {
                        JsonObject body = JsonParser.parseString(response.body().string()).getAsJsonObject();
                        if (body.has("imdbID") && imdbId.equals(body.get("imdbID").getAsString())
                                && body.has("Response") && "True".equals(body.get("Response").getAsString())) json = body;
                    } catch (RuntimeException ignored) { }
                }
            }
            throwIfInterrupted();
            CACHE.put(key, new Cached(json, System.currentTimeMillis() + (json == null ? 300_000 : 86_400_000)));
            while (CACHE.size() > 128) CACHE.remove(CACHE.keySet().iterator().next());
            return json == null ? null : json.deepCopy();
        } finally { LOCK.unlock(); }
    }
    static OkHttpClient clientForTest() { return CLIENT; }
    private static void throwIfInterrupted() {
        if (Thread.currentThread().isInterrupted()) throw new CancellationException("OMDb request cancelled");
    }
}
