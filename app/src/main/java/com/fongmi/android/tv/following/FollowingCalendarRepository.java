package com.fongmi.android.tv.following;

import com.fongmi.android.tv.bean.TmdbConfig;
import com.fongmi.android.tv.bean.TmdbItem;
import com.fongmi.android.tv.service.TmdbService;
import com.fongmi.android.tv.setting.Setting;
import com.fongmi.android.tv.utils.TmdbLanguagePolicy;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Supplier;

import static com.fongmi.android.tv.following.FollowingCalendarPolicy.*;

public final class FollowingCalendarRepository implements AutoCloseable {
    public interface Callback { void onSnapshot(CalendarSnapshot snapshot); }
    public interface SeasonReader {
        TmdbService.CalendarSeasonResult read(TmdbItem item, int season, TmdbConfig config, boolean refresh) throws Exception;
    }
    public interface BangumiReader {
        List<DiscoveryEntry> readWeek(LocalDate today) throws Exception;
    }
    public interface TmdbDiscoveryReader {
        List<DiscoveryEntry> readWeek(LocalDate weekStart, TmdbConfig config) throws Exception;
    }
    public interface TraktReader {
        List<DiscoveryEntry> readWeek(LocalDate weekStart, String clientId) throws Exception;
    }

    public static final class CalendarSnapshot {
        public final Map<String, SeasonSchedule> schedules;
        public final List<DiscoveryEntry> discoveryEntries;
        public final CalendarSource calendarSource;
        public final String discoveryError;
        public final int totalSeasons, completedSeasons, failedSeasons;
        public final boolean loading;
        public final long retryAtMillis, generation;
        private final List<Following> items;
        private CalendarSnapshot(Batch batch) {
            items = batch.items; schedules = Collections.unmodifiableMap(new LinkedHashMap<>(batch.schedules));
            discoveryEntries = Collections.unmodifiableList(new ArrayList<>(batch.discoveryEntries));
            calendarSource = batch.calendarSource;
            discoveryError = batch.discoveryError;
            totalSeasons = batch.total; completedSeasons = batch.completed; failedSeasons = batch.failed;
            loading = batch.running > 0 || !batch.queue.isEmpty(); retryAtMillis = batch.retryAt; generation = batch.generation;
        }
        public CalendarProjection project(LocalDate today) {
            return FollowingCalendarPolicy.project(items, schedules, discoveryEntries, today);
        }
    }

    private final SeasonReader reader;
    private final TmdbDiscoveryReader tmdbDiscoveryReader;
    private final BangumiReader bangumiReader;
    private final TraktReader traktReader;
    private final Supplier<TmdbConfig> configs;
    private final Supplier<String> traktClientIds;
    private final ExecutorService executor;
    private final Clock clock;
    private long generation, retryAtMillis;
    private boolean closed;
    private String scope = "";
    private Batch current;

    public FollowingCalendarRepository() {
        this(new TmdbService()::seasonForCalendar, TmdbCalendarClient::fetchWeek,
                BangumiCalendarClient::fetchWeek, TraktCalendarClient::fetchWeek,
                () -> TmdbConfig.objectFrom(Setting.getTmdbConfig()), Setting::getTraktClientId,
                Executors.newFixedThreadPool(2), Clock.systemUTC());
    }

    public FollowingCalendarRepository(SeasonReader reader, Supplier<TmdbConfig> configs, ExecutorService executor, Clock clock) {
        this(reader, TmdbCalendarClient::fetchWeek, BangumiCalendarClient::fetchWeek, TraktCalendarClient::fetchWeek,
                configs, Setting::getTraktClientId, executor, clock);
    }

    public FollowingCalendarRepository(SeasonReader reader, BangumiReader bangumiReader, TraktReader traktReader,
                                       Supplier<TmdbConfig> configs, Supplier<String> traktClientIds,
                                       ExecutorService executor, Clock clock) {
        this(reader, TmdbCalendarClient::fetchWeek, bangumiReader, traktReader, configs, traktClientIds, executor, clock);
    }

    public FollowingCalendarRepository(SeasonReader reader, TmdbDiscoveryReader tmdbDiscoveryReader,
                                       BangumiReader bangumiReader, TraktReader traktReader,
                                       Supplier<TmdbConfig> configs, Supplier<String> traktClientIds,
                                       ExecutorService executor, Clock clock) {
        this.reader = reader;
        this.tmdbDiscoveryReader = tmdbDiscoveryReader;
        this.bangumiReader = bangumiReader;
        this.traktReader = traktReader;
        this.configs = configs;
        this.traktClientIds = traktClientIds;
        this.executor = executor;
        this.clock = clock;
    }

    /** Callbacks run on the caller/worker thread; the owner posts immutable snapshots to its UI thread. */
    public synchronized void load(List<Following> snapshot, boolean refresh, Callback callback) {
        load(snapshot, CalendarSource.FOLLOWING, LocalDate.now(clock.withZone(BangumiCalendarClient.TIME_ZONE)), refresh, callback);
    }

    public synchronized void load(List<Following> snapshot, CalendarSource calendarSource, LocalDate anchorDate,
                                  boolean refresh, Callback callback) {
        if (closed) return;
        CalendarSource source = calendarSource == null ? CalendarSource.FOLLOWING : calendarSource;
        LocalDate anchor = anchorDate == null ? LocalDate.now(clock.withZone(BangumiCalendarClient.TIME_ZONE)) : anchorDate;
        LocalDate weekStart = FollowingCalendarPolicy.weekStart(anchor);
        TmdbConfig config = configs.get().sanitize();
        String traktClientId = traktClientIds == null ? "" : text(traktClientIds.get());
        String nextScope = digest(config.getApiBase() + "|" + config.isApiAuto() + "|" + config.getApiKey() + "|" + config.getAccessToken()
                + "|" + TmdbLanguagePolicy.requestLanguage(config, Setting.getLanguage()) + "|" + config.getCredentialScopeEpoch()
                + "|" + source.name() + "|" + ((source.includesTmdb() || source.includesTrakt()) ? weekStart.toString() : "")
                + "|" + (source.includesTrakt() ? traktClientId : ""));
        List<Following> items = new ArrayList<>();
        StringBuilder signature = new StringBuilder(nextScope);
        if (source.includesFollowing()) {
            for (Following item : snapshot) {
                if (item == null || item.deletedAt > 0) continue;
                Following copy = item.copy(); items.add(copy);
                signature.append('|').append(copy.identityKey).append(':').append(copy.tmdbId).append(':').append(copy.mediaType)
                        .append(':').append(copy.trackedSeason).append(':').append(copy.watchedSeason).append(':').append(copy.watchedEpisode)
                        .append(':').append(copy.vodName).append(':').append(copy.vodPic).append(':').append(copy.seasonReleasedEpisodes).append(':').append(copy.seasonTotalEpisodes);
            }
        }
        String key = digest(signature.toString());
        if (current != null && current.key.equals(key) && (!refresh || current.running > 0 || !current.queue.isEmpty())) {
            current.callback = callback; emit(current); return;
        }
        cancel();
        if (!scope.equals(nextScope)) { scope = nextScope; retryAtMillis = 0; }
        Batch batch = new Batch(generation, key, Collections.unmodifiableList(items), config, source, weekStart, traktClientId, refresh, callback);
        current = batch;
        Map<String, Task> tasks = new LinkedHashMap<>();
        for (Following item : items) {
            if (localReason(item) != null) continue;
            if (!config.isReady()) {
                batch.schedules.put(item.identityKey, unavailable(item.trackedSeason, LocalReason.NO_CONFIG, "", 0)); continue;
            }
            String requestKey = item.tmdbId + ":" + item.trackedSeason;
            Task task = tasks.get(requestKey);
            if (task == null) { task = new Task(item); tasks.put(requestKey, task); }
            task.identities.add(item.identityKey);
            batch.schedules.put(item.identityKey, unavailable(item.trackedSeason, LocalReason.LOADING, "", 0));
        }
        batch.queue.addAll(tasks.values());
        batch.total = tasks.size();
        if (retryAtMillis > clock.millis()) stopQueue(batch, retryAtMillis);
        if (source.includesTmdb()) {
            if (!config.isReady()) {
                batch.discoveryError = "TMDB API key not configured";
            } else if (retryAtMillis <= clock.millis()) {
                batch.total++;
                batch.queue.add(Task.tmdbPublic());
            }
        }
        if (source.includesBangumi()) {
            batch.total++;
            batch.queue.add(Task.bangumi());
        }
        if (source.includesTrakt()) {
            if (traktClientId.isEmpty()) {
                batch.discoveryError = "Trakt Client ID not configured";
            } else {
                batch.total++;
                batch.queue.add(Task.trakt());
            }
        }
        pump(batch); emit(batch);
    }

    public synchronized void cancel() {
        generation++;
        if (current == null) return;
        current.callback = null; current.queue.clear();
        for (Future<?> future : current.futures) future.cancel(true);
        current = null;
    }

    @Override public synchronized void close() {
        if (closed) return;
        cancel(); closed = true; executor.shutdownNow();
    }

    private void pump(Batch batch) {
        while (current == batch && batch.running < 2 && !batch.queue.isEmpty() && batch.retryAt <= clock.millis()) {
            Task task = batch.queue.remove(); batch.running++;
            batch.futures.add(executor.submit(() -> fetch(batch, task)));
        }
    }

    private void fetch(Batch batch, Task task) {
        if (task.kind != Task.Kind.TMDB) {
            List<DiscoveryEntry> fetched = Collections.emptyList();
            String errorMessage = "";
            long rateLimitRetry = 0;
            try {
                if (task.kind == Task.Kind.TMDB_PUBLIC) fetched = tmdbDiscoveryReader.readWeek(batch.weekStart, batch.config);
                else if (task.kind == Task.Kind.BANGUMI) fetched = bangumiReader.readWeek(LocalDate.now(clock.withZone(BangumiCalendarClient.TIME_ZONE)));
                else fetched = traktReader.readWeek(batch.weekStart, batch.traktClientId);
            } catch (Exception error) {
                if (error instanceof TmdbService.RateLimitException) rateLimitRetry = ((TmdbService.RateLimitException) error).retryAtMillis;
                errorMessage = safeError(error.getMessage(), batch.config, batch.traktClientId);
            }
            synchronized (this) {
                if (closed || current != batch || batch.generation != generation) return;
                batch.running--; batch.completed++;
                if (!errorMessage.isEmpty()) {
                    batch.failed++;
                    batch.discoveryError = batch.discoveryError.isEmpty() ? errorMessage : batch.discoveryError + " · " + errorMessage;
                } else if (fetched != null) {
                    batch.discoveryEntries.addAll(fetched);
                }
                if (rateLimitRetry > clock.millis()) {
                    retryAtMillis = Math.max(retryAtMillis, rateLimitRetry);
                    stopQueue(batch, retryAtMillis);
                }
                pump(batch); emit(batch);
            }
            return;
        }
        SeasonSchedule schedule;
        try {
            TmdbService.CalendarSeasonResult response = reader.read(FollowingMetadataClient.tmdbItem(task.item), task.item.trackedSeason, batch.config, batch.refresh);
            schedule = parse(response, task.item.trackedSeason);
        } catch (Exception error) {
            long retry = error instanceof TmdbService.RateLimitException ? ((TmdbService.RateLimitException) error).retryAtMillis : 0;
            schedule = unavailable(task.item.trackedSeason, retry > 0 ? LocalReason.RATE_LIMITED : LocalReason.FAILED,
                    safeError(error.getMessage(), batch.config, batch.traktClientId), retry);
        }
        synchronized (this) {
            if (closed || current != batch || batch.generation != generation) return;
            batch.running--; batch.completed++;
            if (schedule.unavailableReason != null || !schedule.sanitizedError.isEmpty()) batch.failed++;
            for (String identity : task.identities) batch.schedules.put(identity, schedule);
            if (schedule.retryAtMillis > clock.millis()) {
                retryAtMillis = Math.max(retryAtMillis, schedule.retryAtMillis); stopQueue(batch, retryAtMillis);
            }
            pump(batch); emit(batch);
        }
    }

    private void stopQueue(Batch batch, long retry) {
        batch.retryAt = Math.max(batch.retryAt, retry);
        List<Task> kept = new ArrayList<>();
        while (!batch.queue.isEmpty()) {
            Task task = batch.queue.remove();
            if (task.kind != Task.Kind.TMDB) {
                kept.add(task);
                continue;
            }
            for (String identity : task.identities) batch.schedules.put(identity, unavailable(task.item.trackedSeason, LocalReason.RATE_LIMITED, "HTTP 429", retry));
        }
        batch.queue.addAll(kept);
    }

    private void emit(Batch batch) {
        if (current == batch && batch.callback != null && batch.generation == generation) batch.callback.onSnapshot(new CalendarSnapshot(batch));
    }

    private static SeasonSchedule parse(TmdbService.CalendarSeasonResult result, int requestedSeason) {
        JsonObject body = result.body;
        if (body == null || !body.has("episodes") || !body.get("episodes").isJsonArray())
            return unavailable(requestedSeason, LocalReason.INVALID_DATA, result.sanitizedError, result.retryAtMillis);
        List<Episode> episodes = new ArrayList<>();
        JsonArray array = body.getAsJsonArray("episodes");
        for (JsonElement value : array) {
            if (!value.isJsonObject()) { episodes.add(new Episode(requestedSeason, 0, "", null)); continue; }
            JsonObject episode = value.getAsJsonObject();
            episodes.add(new Episode(integer(episode, "season_number"), integer(episode, "episode_number"),
                    string(episode,"name"), string(episode,"air_date"), string(episode,"overview")));
        }
        return new SeasonSchedule(integer(body,"season_number"), episodes, Source.valueOf(result.origin.name()),
                result.cachedAtMillis, result.sanitizedError, result.retryAtMillis, null);
    }

    private static int integer(JsonObject object, String key) {
        try { return object.get(key).getAsBigDecimal().intValueExact(); } catch (RuntimeException e) { return -1; }
    }
    private static String string(JsonObject object, String key) {
        try { return object.get(key).getAsString(); } catch (RuntimeException e) { return null; }
    }
    private static SeasonSchedule unavailable(int season, LocalReason reason, String error, long retry) {
        return new SeasonSchedule(season, Collections.emptyList(), Source.NONE, 0, error, retry, reason);
    }
    private static String safeError(String error, TmdbConfig config, String traktClientId) {
        String safe = TmdbService.redactMessage(error);
        for (String secret : new String[]{config.getApiKey(), config.getAccessToken(), traktClientId}) {
            if (secret != null && !secret.isEmpty()) safe = safe.replace(secret, "<redacted>");
        }
        return safe;
    }
    private static String text(String value) { return value == null ? "" : value.trim(); }
    private static String digest(String value) {
        try {
            byte[] bytes = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder out = new StringBuilder(); for (byte b : bytes) out.append(String.format(java.util.Locale.ROOT, "%02x", b & 255)); return out.toString();
        } catch (Exception e) { throw new IllegalStateException("Calendar scope unavailable"); }
    }

    private static final class Task {
        enum Kind { TMDB, TMDB_PUBLIC, BANGUMI, TRAKT }
        final Kind kind;
        final Following item;
        final List<String> identities = new ArrayList<>();
        Task(Following item) { this.kind = Kind.TMDB; this.item = item; }
        private Task(Kind kind) { this.kind = kind; this.item = null; }
        static Task tmdbPublic() { return new Task(Kind.TMDB_PUBLIC); }
        static Task bangumi() { return new Task(Kind.BANGUMI); }
        static Task trakt() { return new Task(Kind.TRAKT); }
    }
    private static final class Batch {
        final long generation;
        final String key;
        final List<Following> items;
        final TmdbConfig config;
        final CalendarSource calendarSource;
        final LocalDate weekStart;
        final String traktClientId;
        final boolean refresh;
        final Map<String, SeasonSchedule> schedules = new LinkedHashMap<>();
        final List<DiscoveryEntry> discoveryEntries = new ArrayList<>();
        final Queue<Task> queue = new ArrayDeque<>();
        final List<Future<?>> futures = new ArrayList<>();
        Callback callback;
        String discoveryError = "";
        int total, running, completed, failed;
        long retryAt;
        Batch(long generation, String key, List<Following> items, TmdbConfig config,
              CalendarSource calendarSource, LocalDate weekStart, String traktClientId,
              boolean refresh, Callback callback) {
            this.generation = generation; this.key = key; this.items = items; this.config = config;
            this.calendarSource = calendarSource; this.weekStart = weekStart; this.traktClientId = traktClientId;
            this.refresh = refresh; this.callback = callback;
        }
    }
}
