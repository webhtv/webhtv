package com.fongmi.android.tv.webdav;

import java.util.Collections;
import java.util.Locale;
import java.util.Map;
import java.util.SortedMap;
import java.util.TreeMap;

final class WebDavPcSyncDocument {
    static final int VERSION = 2;
    final int version = VERSION;
    final SortedMap<String, HistoryItem> history;
    final SortedMap<String, FavoriteItem> favorites;
    final SortedMap<String, Long> historyTombstones;
    final SortedMap<String, Long> favoriteTombstones;
    final SortedMap<String, SubscriptionItem> subscriptions;
    final Preferences preferences;

    WebDavPcSyncDocument(Map<String, HistoryItem> history, Map<String, FavoriteItem> favorites,
                         Map<String, Long> historyTombstones, Map<String, Long> favoriteTombstones,
                         Map<String, SubscriptionItem> subscriptions, Preferences preferences) {
        this.history = immutableSorted(history);
        this.favorites = immutableSorted(favorites);
        this.historyTombstones = immutableSorted(historyTombstones);
        this.favoriteTombstones = immutableSorted(favoriteTombstones);
        this.subscriptions = immutableSorted(subscriptions);
        this.preferences = preferences;
    }

    static WebDavPcSyncDocument empty() {
        return new WebDavPcSyncDocument(Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), null);
    }

    private static <T> SortedMap<String, T> immutableSorted(Map<String, T> map) {
        return Collections.unmodifiableSortedMap(new TreeMap<>(map));
    }

    record HistoryItem(String sourceDigest, String siteKey, String vodId, String vodName, String vodPic,
                       String flag, String episodeName, String episodeId, long positionMs, long durationMs,
                       long updatedAt, boolean completed, String vodYear, long tmdbId, String mediaType) {
        HistoryItem {
            if (!WebDavPcSyncCodec.isDigest(sourceDigest) || episodeId == null
                    || (!episodeId.isEmpty() && !WebDavPcSyncCodec.isDigest(episodeId))
                    || missing(siteKey) || missing(vodId) || missing(vodName) || flag == null || episodeName == null
                    || positionMs < 0 || durationMs < 0 || updatedAt <= 0 || tmdbId < 0) {
                throw new IllegalArgumentException("Invalid PC history item");
            }
            vodYear = vodYear == null ? "" : WebDavPcSyncCodec.trim(vodYear);
            String type = mediaType == null ? "" : WebDavPcSyncCodec.trim(mediaType).toLowerCase(Locale.ROOT);
            mediaType = "movie".equals(type) || "tv".equals(type) ? type : "";
        }

        String matchKey() {
            return WebDavPcSyncCodec.historyKey(sourceDigest, siteKey, vodId, flag, episodeId);
        }
    }

    record FavoriteItem(String kind, String siteKey, String targetId, String title, String subtitle,
                        String vodPic, long updatedAt) {
        FavoriteItem {
            if (missing(kind) || missing(siteKey) || missing(targetId) || missing(title) || updatedAt <= 0) {
                throw new IllegalArgumentException("Invalid PC favorite item");
            }
            if (vodPic == null) vodPic = "";
        }

        String matchKey() {
            return WebDavPcSyncCodec.favoriteKey(kind, siteKey, targetId);
        }
    }

    record SubscriptionItem(String url, String name, long updatedAt) {
        SubscriptionItem {
            if (!WebDavPcSyncCodec.isSafeSubscriptionUrl(url) || name == null
                    || WebDavPcSyncCodec.trim(name).isEmpty() || updatedAt <= 0) {
                throw new IllegalArgumentException("Invalid PC subscription item");
            }
        }

        String matchKey() {
            return WebDavPcSyncCodec.sourceDigest(url);
        }
    }

    record Preferences(boolean enabled, double textScale, double opacity, long updatedAt) {
        Preferences {
            if (!(textScale >= 0.5 && textScale <= 2.5 && opacity >= 0.1 && opacity <= 1) || updatedAt <= 0) {
                throw new IllegalArgumentException("Invalid PC preferences");
            }
        }
    }

    private static boolean missing(String value) {
        return value == null || value.isEmpty();
    }
}
