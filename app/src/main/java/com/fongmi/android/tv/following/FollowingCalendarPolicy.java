package com.fongmi.android.tv.following;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Set;
import java.util.TreeMap;

public final class FollowingCalendarPolicy {
    private FollowingCalendarPolicy() { }

    public enum Source { NETWORK, FRESH_CACHE, STALE_CACHE, NONE }
    public enum Provider { TMDB, BANGUMI, TRAKT }
    public enum CalendarSource {
        FOLLOWING, TMDB, BANGUMI, TRAKT, ALL;
        public static CalendarSource fromName(String value) {
            if (value == null) return FOLLOWING;
            for (CalendarSource candidate : values()) {
                if (candidate.name().equalsIgnoreCase(value.trim())) return candidate;
            }
            return FOLLOWING;
        }
        public boolean includesFollowing() { return this == FOLLOWING || this == ALL; }
        public boolean includesTmdb() { return this == TMDB || this == ALL; }
        public boolean includesBangumi() { return this == BANGUMI || this == ALL; }
        public boolean includesTrakt() { return this == TRAKT || this == ALL; }
    }
    public enum TemporalState { PAST, TODAY, FUTURE, UNKNOWN }
    public enum LocalReason { NO_IDENTITY, UNSUPPORTED, NO_CONFIG, LOADING, FAILED, EMPTY, INVALID_DATA, RATE_LIMITED }
    public enum WarningKind { SEASON_MISMATCH, INVALID_EPISODE, CONFLICTING_DATE }

    public static final class DiscoveryEntry {
        public final String identityKey, title, poster, name, searchKeyword, originalTitle, overview, year;
        public final int seasonNumber, episodeNumber;
        public final LocalDate date;
        public final Provider provider;
        public final boolean weekly;
        public DiscoveryEntry(String identityKey, String title, String poster, String name,
                              int seasonNumber, int episodeNumber, LocalDate date,
                              Provider provider, boolean weekly, String searchKeyword) {
            this(identityKey, title, poster, name, seasonNumber, episodeNumber, date, provider, weekly,
                    searchKeyword, "", "", "");
        }
        public DiscoveryEntry(String identityKey, String title, String poster, String name,
                              int seasonNumber, int episodeNumber, LocalDate date,
                              Provider provider, boolean weekly, String searchKeyword,
                              String originalTitle, String overview, String year) {
            this.identityKey = text(identityKey);
            this.title = text(title);
            this.poster = text(poster);
            this.name = text(name);
            this.seasonNumber = seasonNumber;
            this.episodeNumber = episodeNumber;
            this.date = date;
            this.provider = provider == null ? Provider.TMDB : provider;
            this.weekly = weekly;
            this.searchKeyword = text(searchKeyword).isEmpty() ? this.title : text(searchKeyword);
            this.originalTitle = text(originalTitle);
            this.overview = text(overview);
            this.year = text(year);
        }
    }

    public static final class Episode {
        public final int seasonNumber, episodeNumber;
        public final String name, airDate, overview;
        public Episode(int seasonNumber, int episodeNumber, String name, String airDate) {
            this(seasonNumber, episodeNumber, name, airDate, "");
        }
        public Episode(int seasonNumber, int episodeNumber, String name, String airDate, String overview) {
            this.seasonNumber = seasonNumber; this.episodeNumber = episodeNumber;
            this.name = text(name); this.airDate = airDate; this.overview = text(overview);
        }
    }

    public static final class SeasonSchedule {
        public final int seasonNumber;
        public final List<Episode> episodes;
        public final Source source;
        public final long cachedAtMillis, retryAtMillis;
        public final String sanitizedError;
        public final LocalReason unavailableReason;
        public SeasonSchedule(int seasonNumber, List<Episode> episodes, Source source, long cachedAtMillis,
                              String sanitizedError, long retryAtMillis, LocalReason unavailableReason) {
            this.seasonNumber = seasonNumber; this.episodes = immutable(episodes); this.source = source;
            this.cachedAtMillis = cachedAtMillis; this.sanitizedError = text(sanitizedError);
            this.retryAtMillis = retryAtMillis; this.unavailableReason = unavailableReason;
        }
    }

    public static final class Entry {
        public final String identityKey, title, poster, name, searchKeyword, originalTitle, overview, year;
        public final int seasonNumber, episodeNumber;
        public final LocalDate date;
        public final Source source;
        public final Provider provider;
        public final boolean weekly;
        public final boolean discovery;
        public final TemporalState temporalState;
        public final boolean watched;
        public final long cachedAtMillis;
        public final String sanitizedError;
        private Entry(Following item, Episode episode, LocalDate date, SeasonSchedule schedule, LocalDate today) {
            identityKey = text(item.identityKey); title = text(item.vodName); poster = text(item.vodPic);
            searchKeyword = title; originalTitle = ""; overview = episode.overview; year = "";
            name = episode.name; seasonNumber = episode.seasonNumber; episodeNumber = episode.episodeNumber;
            this.date = date; source = schedule.source; provider = Provider.TMDB; weekly = false; discovery = false;
            cachedAtMillis = schedule.cachedAtMillis;
            sanitizedError = schedule.sanitizedError;
            watched = item.watchedSeason == seasonNumber && episodeNumber <= item.watchedEpisode;
            temporalState = date == null ? TemporalState.UNKNOWN : date.isBefore(today) ? TemporalState.PAST
                    : date.isAfter(today) ? TemporalState.FUTURE : TemporalState.TODAY;
        }
        private Entry(DiscoveryEntry discovery, LocalDate today) {
            identityKey = discovery.identityKey; title = discovery.title; poster = discovery.poster;
            searchKeyword = discovery.searchKeyword; originalTitle = discovery.originalTitle; overview = discovery.overview; year = discovery.year;
            name = discovery.name; seasonNumber = discovery.seasonNumber; episodeNumber = discovery.episodeNumber;
            this.date = discovery.date; source = Source.NETWORK; provider = discovery.provider;
            weekly = discovery.weekly; this.discovery = true; cachedAtMillis = 0; sanitizedError = "";
            watched = false;
            temporalState = date == null ? TemporalState.UNKNOWN : date.isBefore(today) ? TemporalState.PAST
                    : date.isAfter(today) ? TemporalState.FUTURE : TemporalState.TODAY;
        }
    }

    public static final class LocalRecord {
        public final String identityKey, title, poster, sanitizedError;
        public final int seasonNumber, watchedSeason, watchedEpisode, releasedEpisodes, totalEpisodes;
        public final LocalReason reason;
        private LocalRecord(Following item, LocalReason reason, String error) {
            identityKey = text(item.identityKey); title = text(item.vodName); poster = text(item.vodPic);
            seasonNumber = item.trackedSeason; watchedSeason = item.watchedSeason; watchedEpisode = item.watchedEpisode;
            releasedEpisodes = item.seasonReleasedEpisodes; totalEpisodes = item.seasonTotalEpisodes;
            this.reason = reason; sanitizedError = text(error);
        }
    }

    public static final class Warning {
        public final String identityKey;
        public final int seasonNumber, episodeNumber;
        public final WarningKind kind;
        private Warning(Following item, int episode, WarningKind kind) {
            identityKey = text(item.identityKey); seasonNumber = item.trackedSeason; episodeNumber = episode; this.kind = kind;
        }
    }

    public static final class CalendarProjection {
        public final NavigableMap<LocalDate, List<Entry>> days;
        public final List<Entry> undated;
        public final List<LocalRecord> localRecords;
        public final List<Warning> warnings;
        private CalendarProjection(NavigableMap<LocalDate, List<Entry>> days, List<Entry> undated,
                                   List<LocalRecord> localRecords, List<Warning> warnings) {
            NavigableMap<LocalDate, List<Entry>> copy = new TreeMap<>();
            for (Map.Entry<LocalDate, List<Entry>> day : days.entrySet()) copy.put(day.getKey(), immutable(day.getValue()));
            this.days = Collections.unmodifiableNavigableMap(copy); this.undated = immutable(undated);
            this.localRecords = immutable(localRecords); this.warnings = immutable(warnings);
        }
    }

    public static LocalDate parseAirDate(String isoDate) {
        if (isoDate == null || !isoDate.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}")) return null;
        try { return LocalDate.parse(isoDate); } catch (DateTimeParseException e) { return null; }
    }

    public static LocalDate weekStart(LocalDate selected) {
        return selected.minusDays(selected.getDayOfWeek().getValue() - 1);
    }

    public static CalendarProjection project(List<Following> items, Map<String, SeasonSchedule> schedules, LocalDate today) {
        return project(items, schedules, Collections.emptyList(), today);
    }

    public static CalendarProjection project(List<Following> items, Map<String, SeasonSchedule> schedules,
                                             List<DiscoveryEntry> discoveryEntries, LocalDate today) {
        NavigableMap<LocalDate, List<Entry>> days = new TreeMap<>();
        List<Entry> undated = new ArrayList<>();
        List<LocalRecord> localRecords = new ArrayList<>();
        List<Warning> warnings = new ArrayList<>();
        Set<String> identities = new HashSet<>();
        for (Following item : items) {
            if (item == null || item.deletedAt > 0) continue;
            if (!text(item.identityKey).isEmpty() && !identities.add(item.identityKey + ":s" + item.trackedSeason)) continue;
            LocalReason reason = localReason(item);
            SeasonSchedule schedule = schedules.get(item.identityKey);
            if (reason == null && schedule == null) reason = LocalReason.LOADING;
            if (reason == null && schedule.seasonNumber != item.trackedSeason) {
                reason = LocalReason.INVALID_DATA; warnings.add(new Warning(item, 0, WarningKind.SEASON_MISMATCH));
            }
            if (reason == null) reason = schedule.unavailableReason;
            if (reason == LocalReason.LOADING) continue;
            if (reason != null) {
                localRecords.add(new LocalRecord(item, reason, schedule == null ? "" : schedule.sanitizedError)); continue;
            }
            Map<Integer, Entry> episodes = new LinkedHashMap<>();
            for (Episode episode : schedule.episodes) {
                if (episode.seasonNumber != item.trackedSeason) { warnings.add(new Warning(item, episode.episodeNumber, WarningKind.SEASON_MISMATCH)); continue; }
                if (episode.episodeNumber <= 0) { warnings.add(new Warning(item, episode.episodeNumber, WarningKind.INVALID_EPISODE)); continue; }
                LocalDate date = parseAirDate(episode.airDate);
                Entry previous = episodes.get(episode.episodeNumber);
                if (previous != null) {
                    if (previous.date != null && date != null && !previous.date.equals(date)) warnings.add(new Warning(item, episode.episodeNumber, WarningKind.CONFLICTING_DATE));
                    if (previous.date != null || date == null) continue;
                }
                episodes.put(episode.episodeNumber, new Entry(item, episode, date, schedule, today));
            }
            if (episodes.isEmpty()) localRecords.add(new LocalRecord(item, schedule.episodes.isEmpty() ? LocalReason.EMPTY : LocalReason.INVALID_DATA, schedule.sanitizedError));
            for (Entry entry : episodes.values()) {
                if (entry.date == null) undated.add(entry);
                else days.computeIfAbsent(entry.date, key -> new ArrayList<>()).add(entry);
            }
        }
        Set<String> followingKeys = new HashSet<>();
        for (Map.Entry<LocalDate, List<Entry>> day : days.entrySet()) {
            for (Entry existing : day.getValue()) {
                followingKeys.add(existing.identityKey + "|" + day.getKey());
            }
        }
        Set<String> seenDiscovery = new HashSet<>();
        if (discoveryEntries != null) {
            for (DiscoveryEntry discovery : discoveryEntries) {
                if (discovery == null || discovery.date == null) continue;
                if (followingKeys.contains(discovery.identityKey + "|" + discovery.date)) continue;
                String dedupKey = discovery.identityKey + "|" + discovery.date + "|" + discovery.seasonNumber + "|" + discovery.episodeNumber;
                if (!seenDiscovery.add(dedupKey)) continue;
                days.computeIfAbsent(discovery.date, key -> new ArrayList<>()).add(new Entry(discovery, today));
            }
        }
        Comparator<Entry> order = Comparator.comparing((Entry e) -> e.title).thenComparing(e -> e.identityKey)
                .thenComparingInt(e -> e.seasonNumber).thenComparingInt(e -> e.episodeNumber);
        for (List<Entry> entries : days.values()) entries.sort(order);
        undated.sort(order);
        localRecords.sort(Comparator.comparing((LocalRecord r) -> r.title).thenComparing(r -> r.identityKey).thenComparingInt(r -> r.seasonNumber));
        return new CalendarProjection(days, undated, localRecords, warnings);
    }

    static LocalReason localReason(Following item) {
        if (text(item.identityKey).isEmpty() || item.tmdbId <= 0) return LocalReason.NO_IDENTITY;
        if (!"tv".equalsIgnoreCase(text(item.mediaType).trim()) || item.trackedSeason < 0) return LocalReason.UNSUPPORTED;
        return null;
    }

    private static String text(String value) { return value == null ? "" : value; }
    private static <T> List<T> immutable(List<T> values) { return Collections.unmodifiableList(new ArrayList<>(values)); }
}
