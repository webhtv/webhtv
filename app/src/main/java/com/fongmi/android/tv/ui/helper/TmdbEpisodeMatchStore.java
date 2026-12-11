package com.fongmi.android.tv.ui.helper;

import com.fongmi.android.tv.bean.TmdbEpisodeMatchCache;
import com.fongmi.android.tv.bean.TmdbEpisodeMatchCache.Scope;
import com.fongmi.android.tv.ui.helper.TmdbEpisodeManualMatch.Anchor;
import com.fongmi.android.tv.utils.AppCache;

import java.util.List;

/** Serialized read-modify-write access shared by detail and playback screens. */
public final class TmdbEpisodeMatchStore {
    private static final String CACHE_KEY = "tmdb_episode_manual_matches_v1";

    private TmdbEpisodeMatchStore() {}

    public static synchronized List<Anchor> load(Scope scope, int tmdbId, String mediaType) {
        TmdbEpisodeMatchCache cache = read();
        if (cache.removeIfMediaChanged(scope, tmdbId, mediaType)) AppCache.put(CACHE_KEY, cache.toJson());
        return cache.find(scope, tmdbId, mediaType);
    }

    public static synchronized void save(Scope scope, int tmdbId, String mediaType, List<Anchor> anchors) {
        TmdbEpisodeMatchCache cache = read();
        cache.removeIfMediaChanged(scope, tmdbId, mediaType);
        cache.put(scope, tmdbId, mediaType, anchors);
        AppCache.put(CACHE_KEY, cache.toJson());
    }

    public static synchronized void clear(Scope scope) {
        TmdbEpisodeMatchCache cache = read();
        cache.remove(scope);
        AppCache.put(CACHE_KEY, cache.toJson());
    }

    private static TmdbEpisodeMatchCache read() { return TmdbEpisodeMatchCache.objectFrom(AppCache.get(CACHE_KEY)); }
}
