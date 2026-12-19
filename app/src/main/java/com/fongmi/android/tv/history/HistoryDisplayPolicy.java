package com.fongmi.android.tv.history;

import com.fongmi.android.tv.bean.History;
import com.fongmi.android.tv.bean.TmdbSeasonProgress;
import com.fongmi.android.tv.playback.TmdbSeasonProgressStore;
import com.fongmi.android.tv.playback.vod.EpisodeLabel;
import com.fongmi.android.tv.playback.vod.EpisodeLabelParser;
import com.fongmi.android.tv.title.MediaTitleParser;
import com.fongmi.android.tv.ui.helper.EpisodeSeasonPolicy;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

public final class HistoryDisplayPolicy {

    private static final MediaTitleParser TITLE_PARSER = new MediaTitleParser();
    private static final Pattern DRIVE_NUMBER = Pattern.compile(
            "(?i)^\\s*(?:[(（][0-9]+(?:[.][0-9]+)?\\s*[KMGT]i?B[)）]\\s*)?([0-9]{1,3})[.、]\\s+\\S.+$");
    private record SourceTitle(int cid, String site, String title, String poster) {}

    private HistoryDisplayPolicy() {
    }

    public static List<History> project(List<History> source, boolean aggregateByTmdb) {
        List<History> items = new ArrayList<>();
        if (source != null) for (History item : source) if (item != null) items.add(item);
        if (!aggregateByTmdb) return sort(items);

        Map<String, History> aggregated = new HashMap<>();
        List<History> result = new ArrayList<>();
        for (History sourceItem : items) {
            History item = sourceItem;
            String identity = tmdbIdentity(item);
            if (identity.isEmpty()) {
                result.add(item);
                continue;
            }
            History existing = aggregated.get(identity);
            if (existing == null || item.getCreateTime() >= existing.getCreateTime()) aggregated.put(identity, item);
        }
        result.addAll(aggregated.values());
        List<History> grouped = groupSourceEpisodes(result);
        grouped.replaceAll(HistoryDisplayPolicy::decorateKnownSeason);
        return sort(grouped);
    }

    // Only collapse display rows. Never give a title match a TMDB playback or deletion identity.
    private static List<History> groupSourceEpisodes(List<History> items) {
        Map<SourceTitle, List<History>> groups = new HashMap<>();
        List<History> result = new ArrayList<>();
        for (History item : items) {
            String title = item.getVodName(), poster = item.getVodPic();
            if (item.getCid() <= 0 || title == null || title.trim().isEmpty() || poster == null || poster.trim().isEmpty()
                    || item.getKey() == null || item.getVodId().isEmpty() || item.getSiteKey().isEmpty()
                    || "movie".equalsIgnoreCase(item.getMediaType())) {
                result.add(item);
                continue;
            }
            SourceTitle key = new SourceTitle(item.getCid(), item.getSiteKey(), title.trim(), poster.trim());
            groups.computeIfAbsent(key, ignored -> new ArrayList<>()).add(item);
        }
        for (List<History> group : groups.values()) {
            if (group.size() == 1 || !sameSeason(group)) {
                result.addAll(group);
                continue;
            }
            History latest = group.get(0);
            for (History item : group) if (item.getCreateTime() > latest.getCreateTime()) latest = item;
            result.add(latest);
        }
        return result;
    }

    private static boolean sameSeason(List<History> group) {
        int season = -1;
        String year = "";
        int id = 0;
        for (History item : group) {
            if (item.getTmdbId() > 0) {
                if (id > 0 && item.getTmdbId() != id) return false;
                id = item.getTmdbId();
            }
            if (!item.getYear().isEmpty()) {
                if (!year.isEmpty() && !year.equals(item.getYear())) return false;
                year = item.getYear();
            }
            String remarks = item.getVodRemarks();
            if (remarks.length() > 4096) return false;
            EpisodeLabel label = EpisodeLabelParser.parse(remarks);
            if (label.isPreview() || label.isSpecial() || label.isVariety() || label.isAmbiguous()) return false;
            if (!label.isApiSafe() && !DRIVE_NUMBER.matcher(remarks).matches()) return false;
            int known = item.getTmdbSeasonNumber();
            if (known == 0 && item.getTmdbEpisodeNumber() > 0) return false;
            int explicit = EpisodeSeasonPolicy.resolveExplicitSourceSeason(item.getVodName());
            for (int candidate : new int[]{known > 0 ? known : -1, explicit, label.season() == null ? -1 : label.season()}) {
                if (candidate < 0) continue;
                if (candidate == 0 || season > 0 && season != candidate) return false;
                season = candidate;
            }
        }
        return season > 0;
    }

    /**
     * Expands shared-source quarterly snapshots before the normal TMDB
     * aggregation.  A History row remains the route record; each snapshot is
     * only a display/playback projection and never gets persisted as a second
     * Room row.
     */
    public static List<History> project(List<History> source, List<TmdbSeasonProgress> progress,
                                        boolean aggregateByTmdb) {
        if (!aggregateByTmdb || progress == null || progress.isEmpty()) {
            return project(source, aggregateByTmdb);
        }
        List<History> base = new ArrayList<>();
        Map<String, History> routes = new HashMap<>();
        if (source != null) {
            for (History item : source) {
                if (item == null) continue;
                // 季号未知的路由行若已派生出季度快照，就由快照代表这部剧，否则同剧占两格
                if (!supersededByOwnSeasonSnapshot(item, progress)) base.add(item);
                routes.put(routeKey(item), item);
            }
        }
        for (TmdbSeasonProgress snapshot : progress) {
            if (snapshot == null || snapshot.episodeNumber <= 0 || snapshot.seasonNumber < 0
                    || snapshot.sourceHistoryKey.isEmpty()) continue;
            History route = routes.get(routeKey(snapshot.cid, snapshot.mediaType, snapshot.tmdbId, snapshot.sourceHistoryKey));
            if (route == null) continue;
            History item = route.copy();
            TmdbSeasonProgressStore.apply(item, snapshot);
            item.setDisplayIdentity(tmdbIdentity(item));
            item.setVodName(seasonDisplayName(item.getVodName(), snapshot.seasonNumber));
            base.add(item);
        }
        return project(base, true);
    }

    private static String routeKey(History item) {
        return routeKey(item.getCid(), item.getMediaType(), item.getTmdbId(), item.getKey());
    }

    private static String routeKey(int cid, String mediaType, int tmdbId, String historyKey) {
        return cid + ":" + (mediaType == null ? "" : mediaType.trim().toLowerCase(Locale.ROOT))
                + ":" + tmdbId + ":" + (historyKey == null ? "" : historyKey);
    }

    private static String seasonDisplayName(String title, int season) {
        String value = title == null ? "" : title.trim();
        int parsedSeason = EpisodeSeasonPolicy.resolveSourceSeason(value);
        if (parsedSeason == season) return value;
        if (parsedSeason >= 0) {
            value = TITLE_PARSER.cleanTitle(value);
            if (parsedSeason == 0) {
                value = value.replaceAll("(?i)(特别篇|特別篇|\\bspecials\\b)", " ")
                        .replaceAll("\\s+", " ").trim();
            }
        }
        return value + (season == 0 ? " 特别篇" : " 第" + season + "季");
    }

    private static History decorateKnownSeason(History source) {
        if (source == null || !"tv".equalsIgnoreCase(source.getMediaType())) return source;
        int season = source.getTmdbSeasonNumber();
        boolean known = season > 0 || season == 0 && source.getTmdbEpisodeNumber() > 0;
        if (!known) return source;
        History item = source.copy();
        item.setVodName(seasonDisplayName(item.getVodName(), season));
        return item;
    }

    public static String tmdbIdentity(History item) {
        if (item == null || item.getTmdbId() <= 0) return "";
        String mediaType = item.getMediaType() == null ? "" : item.getMediaType().trim().toLowerCase(Locale.ROOT);
        if (!mediaType.equals("movie") && !mediaType.equals("tv")) return "";
        String identity = mediaType + ":" + item.getTmdbId();
        if (!mediaType.equals("tv")) return identity;
        int season = item.getTmdbSeasonNumber();
        boolean knownSeason = season > 0 || (season == 0 && item.getTmdbEpisodeNumber() > 0);
        if (knownSeason) return identity + ":season:" + season;
        String key = item.getKey();
        return key == null || key.isEmpty() ? "" : "source:" + key;
    }

    /**
     * 季号未知的路由行（{@code tmdbSeasonNumber == -1}）是否应让位给它自己的季度快照。
     *
     * <p>源站条目解析不出季号时 History 存 -1，而它先前写出的 {@code TmdbSeasonProgress}
     * 里存的是 TMDB 刮到的真实季号。{@link #tmdbIdentity} 对前者退化成 {@code source:key}、
     * 对后者算出 {@code tv:<id>:season:<n>}，两个身份不相等，同一部剧就在列表里占了两格：
     * 一格是季号未知的旧进度，一格是快照里的新进度。
     *
     * <p>这里让路由行让位：快照由它自己派生（{@code sourceHistoryKey} 指回该行），承载的是
     * 更完整的季集身份与更新的进度，足以代表这部剧。仅在确有同源快照时让位，否则季号未知的
     * 记录会整条从列表消失。
     */
    private static boolean supersededByOwnSeasonSnapshot(History item, List<TmdbSeasonProgress> progress) {
        if (item == null || progress == null || progress.isEmpty()) return false;
        if (!"tv".equalsIgnoreCase(item.getMediaType()) || item.getTmdbId() <= 0) return false;
        if (item.getTmdbSeasonNumber() >= 0) return false;
        for (TmdbSeasonProgress snapshot : progress) {
            if (snapshot == null || snapshot.episodeNumber <= 0 || snapshot.seasonNumber < 0) continue;
            if (snapshot.cid != item.getCid() || snapshot.tmdbId != item.getTmdbId()) continue;
            if (!"tv".equals(TmdbSeasonProgress.normalizeMediaType(snapshot.mediaType))) continue;
            if (snapshot.sourceHistoryKey.equals(item.getKey())
                    && snapshot.updatedAt >= item.getCreateTime()) return true;
        }
        return false;
    }

    private static List<History> sort(List<History> items) {
        items.sort((first, second) -> Long.compare(second.getCreateTime(), first.getCreateTime()));
        return items;
    }
}
