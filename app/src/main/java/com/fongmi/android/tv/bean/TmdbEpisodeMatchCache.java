package com.fongmi.android.tv.bean;

import com.fongmi.android.tv.ui.helper.TmdbEpisodeManualMatch;
import com.fongmi.android.tv.ui.helper.TmdbEpisodeManualMatch.Anchor;
import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Manual matches are scoped to the source route, never to a global episode number. */
public final class TmdbEpisodeMatchCache {
    private static final Gson GSON = new Gson();
    private static final int VERSION = 1;
    private static final int MAX_ROUTES = 512;
    private final Map<String, Entry> items = new LinkedHashMap<>();

    public record Scope(int configId, String siteKey, String vodId, String sourceTitle, String flagKey) {
        public Scope {
            siteKey = safe(siteKey); vodId = safe(vodId); sourceTitle = safe(sourceTitle); flagKey = safe(flagKey);
        }
        private String key() { return GSON.toJson(List.of(configId, siteKey, vodId, sourceTitle, flagKey)); }
        private boolean valid() { return configId >= 0 && !siteKey.isEmpty() && !vodId.isEmpty() && !flagKey.isEmpty(); }
    }
    private record Entry(int tmdbId, String mediaType, List<Anchor> anchors) {}

    public List<Anchor> find(Scope scope, int tmdbId, String mediaType) {
        if (scope == null || !scope.valid() || tmdbId <= 0 || !"tv".equalsIgnoreCase(mediaType)) return List.of();
        Entry entry = items.get(scope.key());
        return entry != null && entry.tmdbId() == tmdbId && entry.mediaType().equalsIgnoreCase(mediaType)
                ? List.copyOf(entry.anchors()) : List.of();
    }

    public void put(Scope scope, int tmdbId, String mediaType, List<Anchor> anchors) {
        if (scope == null || !scope.valid() || tmdbId <= 0 || !"tv".equalsIgnoreCase(mediaType)) return;
        List<Anchor> valid = anchors == null ? List.of() : anchors.stream().filter(TmdbEpisodeManualMatch::valid).toList();
        items.remove(scope.key());
        if (valid.isEmpty()) return;
        items.put(scope.key(), new Entry(tmdbId, mediaType.toLowerCase(Locale.ROOT), List.copyOf(valid)));
        while (items.size() > MAX_ROUTES) items.remove(items.keySet().iterator().next());
    }

    public void remove(Scope scope) { if (scope != null) items.remove(scope.key()); }

    public boolean removeIfMediaChanged(Scope scope, int tmdbId, String mediaType) {
        if (scope == null || tmdbId <= 0) return false;
        Entry entry = items.get(scope.key());
        if (entry == null || entry.tmdbId() == tmdbId && entry.mediaType().equalsIgnoreCase(safe(mediaType))) return false;
        items.remove(scope.key());
        return true;
    }

    public String toJson() {
        JsonObject root = new JsonObject();
        root.addProperty("version", VERSION);
        root.add("items", GSON.toJsonTree(items));
        return GSON.toJson(root);
    }

    public static TmdbEpisodeMatchCache objectFrom(String raw) {
        TmdbEpisodeMatchCache cache = new TmdbEpisodeMatchCache();
        try {
            JsonObject root = JsonParser.parseString(raw).getAsJsonObject();
            if (!root.has("version") || root.get("version").getAsInt() != VERSION || !root.has("items")) return cache;
            JsonObject rows = root.getAsJsonObject("items");
            for (Map.Entry<String, JsonElement> row : rows.entrySet()) {
                try {
                    JsonArray key = JsonParser.parseString(row.getKey()).getAsJsonArray();
                    if (key.size() != 5) continue;
                    Scope scope = new Scope(key.get(0).getAsInt(), key.get(1).getAsString(), key.get(2).getAsString(), key.get(3).getAsString(), key.get(4).getAsString());
                    JsonObject entry = row.getValue().getAsJsonObject();
                    List<Anchor> anchors = new ArrayList<>();
                    for (JsonElement element : entry.getAsJsonArray("anchors")) {
                        try {
                            JsonObject anchor = element.getAsJsonObject();
                            anchors.add(new Anchor(anchor.get("sourceIndex").getAsInt(), anchor.get("sourceName").getAsString(),
                                    anchor.get("seasonNumber").getAsInt(), anchor.get("episodeNumber").getAsInt(),
                                    !anchor.has("spread") || anchor.get("spread").getAsBoolean()));
                        } catch (RuntimeException ignored) {}
                    }
                    cache.put(scope, entry.get("tmdbId").getAsInt(), entry.get("mediaType").getAsString(), anchors);
                } catch (RuntimeException ignored) {}
            }
        } catch (RuntimeException ignored) {}
        return cache;
    }

    private static String safe(String value) { return value == null ? "" : value; }
}
