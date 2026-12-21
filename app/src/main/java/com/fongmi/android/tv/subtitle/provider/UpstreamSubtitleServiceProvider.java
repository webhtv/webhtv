package com.fongmi.android.tv.subtitle.provider;

import androidx.media3.common.C;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.api.SubtitleApi;
import com.fongmi.android.tv.bean.SubtitleSearchItem;
import com.fongmi.android.tv.setting.SubtitleServiceSetting;
import com.fongmi.android.tv.setting.SubtitleServiceSetting.Option;
import com.fongmi.android.tv.setting.SubtitleServiceSetting.Service;
import com.fongmi.android.tv.subtitle.SubtitleRanker;
import com.fongmi.android.tv.subtitle.SubtitleTitleParser;
import com.fongmi.android.tv.subtitle.model.SubtitleAsset;
import com.fongmi.android.tv.subtitle.model.SubtitleCandidate;
import com.fongmi.android.tv.subtitle.model.SubtitleContext;
import com.fongmi.android.tv.subtitle.model.SubtitleMatchType;
import com.fongmi.android.tv.subtitle.model.SubtitleQuery;
import com.fongmi.android.tv.utils.SubtitleFile;
import com.google.gson.Gson;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** 自动匹配与上游 9 源字幕服务（SubtitleServiceSetting / SubtitleApi / SubtitleArchive）的统一适配层。 */
public final class UpstreamSubtitleServiceProvider implements SubtitleProvider {

    public static final String NAME = "upstream_subtitle_services";
    private static final long SEARCH_TIMEOUT_SECONDS = 12L;
    private static final long RESOLVE_TIMEOUT_SECONDS = 25L;
    private static final int MAX_QUERIES = 2;
    private static final Gson GSON = new Gson();

    interface Gateway {
        List<Option> readyOptions();

        Option option(Service service);

        List<SubtitleSearchItem> search(List<Option> options, com.fongmi.android.tv.api.SubtitleQuery query) throws Exception;

        List<SubtitleSearchItem> detail(Option option, int subtitleId) throws Exception;

        List<SubtitleSearchItem> loadSubtitle(Option option, SubtitleSearchItem item) throws Exception;
    }

    private final Gateway gateway;
    private final SubtitleTitleParser titleParser;
    private final SubtitleRanker ranker;

    public UpstreamSubtitleServiceProvider() {
        this(new DefaultGateway(), new SubtitleTitleParser(), new SubtitleRanker());
    }

    UpstreamSubtitleServiceProvider(Gateway gateway) {
        this(gateway, new SubtitleTitleParser(), new SubtitleRanker());
    }

    UpstreamSubtitleServiceProvider(Gateway gateway, SubtitleTitleParser titleParser, SubtitleRanker ranker) {
        this.gateway = gateway;
        this.titleParser = titleParser;
        this.ranker = ranker;
    }

    @Override
    public String getName() {
        return NAME;
    }

    @Override
    public boolean isEnabled() {
        return !gateway.readyOptions().isEmpty();
    }

    @Override
    public boolean isQueryIndependent() {
        return true;
    }

    @Override
    public List<SubtitleCandidate> search(SubtitleQuery query, SubtitleContext context) throws Exception {
        List<Option> ready = gateway.readyOptions();
        if (ready.isEmpty()) return List.of();
        List<com.fongmi.android.tv.api.SubtitleQuery> apiQueries = buildQueries(query, context);
        if (apiQueries.isEmpty()) return List.of();

        Map<String, SubtitleCandidate> candidates = new LinkedHashMap<>();
        String queryKey = query == null ? "" : query.getKey();
        for (com.fongmi.android.tv.api.SubtitleQuery apiQuery : apiQueries) {
            if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
            List<SubtitleSearchItem> items = gateway.search(ready, apiQuery);
            if (items == null || items.isEmpty()) continue;
            for (SubtitleSearchItem item : items) {
                SubtitleCandidate candidate = toCandidate(item, apiQuery, queryKey);
                if (candidate != null) candidates.putIfAbsent(candidate.getCandidateId(), candidate);
            }
        }
        return new ArrayList<>(candidates.values());
    }

    @Override
    public SubtitleAsset resolve(SubtitleCandidate candidate, SubtitleContext context) throws Exception {
        if (candidate == null || isEmpty(candidate.getProviderPayload())) return null;
        ItemPayload payload = parsePayload(candidate.getProviderPayload());
        if (payload == null || payload.service == null) return null;
        Option option = gateway.option(payload.service);
        if (option == null || !option.isReady()) return null;

        SubtitleSearchItem item = payload.toItem();
        if (!item.hasUrl() && payload.service == Service.ASSRT) {
            if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
            List<SubtitleSearchItem> files = gateway.detail(option, item.getId());
            SubtitleSearchItem selected = pickBestItem(files, context, payload.service);
            if (selected == null) return null;
            item = withService(selected, payload.service);
        }

        SubtitleSearchItem resolved;
        if (!item.hasUrl() || item.isRemote()) {
            if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
            List<SubtitleSearchItem> downloaded = gateway.loadSubtitle(option, item);
            resolved = pickBestItem(downloaded, context, payload.service);
        } else {
            resolved = item;
        }
        if (resolved == null || !resolved.hasUrl() || resolved.isRemote()) return null;

        String localPath = resolved.getUrl();
        String name = resolved.getName();
        String language = SubtitleRanker.normalizeLanguageTag(resolved.getLang());
        if (isEmpty(language)) language = SubtitleRanker.normalizeLanguageTag(candidate.getLanguage());
        String mimeType = SubtitleFile.getMimeType(name, localPath);
        return new SubtitleAsset(localPath, localPath, name, language, mimeType, C.SELECTION_FLAG_FORCED, false, 0L);
    }

    List<com.fongmi.android.tv.api.SubtitleQuery> buildQueries(SubtitleQuery fallbackQuery, SubtitleContext context) {
        int episode = context != null && context.getEpisodeNumber() > 0
                ? context.getEpisodeNumber()
                : (fallbackQuery == null ? -1 : fallbackQuery.getEpisodeNumber());
        int season = context != null && context.getSeasonNumber() > 0
                ? context.getSeasonNumber()
                : (fallbackQuery == null ? -1 : fallbackQuery.getSeasonNumber());
        String seasonStr = episode > 0 ? String.valueOf(season > 0 ? season : 1) : "";
        String episodeStr = episode > 0 ? String.valueOf(episode) : "";

        Set<String> seen = new LinkedHashSet<>();
        List<com.fongmi.android.tv.api.SubtitleQuery> result = new ArrayList<>();
        if (context != null) {
            addQuery(result, seen, context.getCanonicalTitle(), seasonStr, episodeStr);
            addQuery(result, seen, context.getOriginalTitle(), seasonStr, episodeStr);
        }
        if (result.isEmpty() && fallbackQuery != null) {
            addQuery(result, seen, titleParser.cleanTitle(fallbackQuery.getText()), seasonStr, episodeStr);
        }
        return result;
    }

    private void addQuery(List<com.fongmi.android.tv.api.SubtitleQuery> result, Set<String> seen, String rawTitle, String season, String episode) {
        if (result.size() >= MAX_QUERIES || isEmpty(rawTitle)) return;
        String title = rawTitle.trim();
        if (title.isEmpty()) return;
        String key = title.toLowerCase(Locale.ROOT) + "|" + season + "|" + episode;
        if (seen.add(key)) result.add(new com.fongmi.android.tv.api.SubtitleQuery(title, season, episode));
    }

    private SubtitleCandidate toCandidate(SubtitleSearchItem item, com.fongmi.android.tv.api.SubtitleQuery apiQuery, String queryKey) {
        if (item == null || item.getService() == null) return null;
        Service service = item.getService();
        String name = item.getName();
        String url = item.getUrl();
        String lang = item.getLang();
        String format = extractFormat(name, url);
        int year = titleParser.firstYear(name);
        int parsedSeason = titleParser.seasonNumber(name);
        int parsedEpisode = titleParser.episodeNumber(name);
        int season = parsedSeason;
        int episode = parsedEpisode;
        if (parsedSeason <= 0 && parsedEpisode <= 0 && !apiQuery.season().isEmpty() && isEpisodeFilteredService(service)) {
            season = parseInt(apiQuery.season(), -1);
            episode = parseInt(apiQuery.episode(), -1);
        }
        int baseScore = (!item.hasUrl() || item.isZip()) ? 0 : 10;
        String idPart = item.hasUrl() ? url : String.valueOf(item.getId());
        String candidateId = service.name() + ":" + idPart + ":" + name;
        String payload = GSON.toJson(new ItemPayload(service, item.getId(), name, url, lang));
        return new SubtitleCandidate(NAME, candidateId, name, lang, format, "", baseScore, year, season, episode, SubtitleMatchType.METADATA_FUZZY, queryKey, true, payload);
    }

    private SubtitleSearchItem pickBestItem(List<SubtitleSearchItem> items, SubtitleContext context, Service fallbackService) {
        if (items == null || items.isEmpty()) return null;
        if (items.size() == 1) return items.get(0);
        Map<String, SubtitleSearchItem> byId = new LinkedHashMap<>();
        List<SubtitleCandidate> candidates = new ArrayList<>(items.size());
        for (int i = 0; i < items.size(); i++) {
            SubtitleSearchItem item = items.get(i);
            if (item == null) continue;
            String id = "file:" + i;
            byId.put(id, item);
            String name = item.getName();
            String url = item.getUrl();
            String format = extractFormat(name, url);
            int year = titleParser.firstYear(name);
            int season = titleParser.seasonNumber(name);
            int episode = titleParser.episodeNumber(name);
            int baseScore = item.isZip() ? -5 : (SubtitleFile.isSubtitle(name) || SubtitleFile.isSubtitle(url) ? 10 : 0);
            candidates.add(new SubtitleCandidate(NAME, id, name, item.getLang(), format, "", baseScore, year, season, episode, SubtitleMatchType.METADATA_FUZZY, "", false, ""));
        }
        if (candidates.isEmpty()) return null;
        List<SubtitleCandidate> ranked = context == null ? candidates : ranker.rank(candidates, context);
        if (context != null && (context.getSeasonNumber() > 0 || context.getEpisodeNumber() > 0)) {
            for (SubtitleCandidate c : ranked) {
                if (!conflictsWithRequestedEpisode(c, context)) return byId.get(c.getCandidateId());
            }
        }
        return byId.get(ranked.get(0).getCandidateId());
    }

    private static boolean conflictsWithRequestedEpisode(SubtitleCandidate candidate, SubtitleContext context) {
        int season = context.getSeasonNumber();
        int episode = context.getEpisodeNumber();
        if (season > 0 && candidate.getSeasonNumber() > 0 && candidate.getSeasonNumber() != season) return true;
        return episode > 0 && candidate.getEpisodeNumber() > 0 && candidate.getEpisodeNumber() != episode;
    }

    private static boolean isEpisodeFilteredService(Service service) {
        return switch (service) {
            case SUBDL, OPENSUBTITLES, GESTDOWN, SUBSOURCE -> true;
            default -> false;
        };
    }

    private static SubtitleSearchItem withService(SubtitleSearchItem item, Service service) {
        return item.getService() != null ? item : SubtitleSearchItem.result(service, item.getId(), item.getName(), item.getUrl(), item.getLang());
    }

    private static String extractFormat(String name, String url) {
        String ext = extensionOf(name);
        if (ext.isEmpty()) ext = extensionOf(url);
        return switch (ext) {
            case "ass", "ssa", "srt", "vtt", "ttml", "dfxp" -> ext;
            default -> "";
        };
    }

    private static String extensionOf(String value) {
        if (isEmpty(value)) return "";
        String stripped = SubtitleFile.stripQueryAndFragment(value.trim());
        int slash = Math.max(stripped.lastIndexOf('/'), stripped.lastIndexOf('\\'));
        int dot = stripped.lastIndexOf('.');
        if (dot <= slash || dot + 1 >= stripped.length()) return "";
        return stripped.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    private static int parseInt(String text, int fallback) {
        if (isEmpty(text)) return fallback;
        try {
            return Integer.parseInt(text);
        } catch (RuntimeException ignored) {
            return fallback;
        }
    }

    private static boolean isEmpty(String value) {
        return value == null || value.isEmpty();
    }

    private static ItemPayload parsePayload(String json) {
        try {
            return GSON.fromJson(json, ItemPayload.class);
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    private static final class ItemPayload {
        Service service;
        int id;
        String name;
        String url;
        String lang;

        ItemPayload(Service service, int id, String name, String url, String lang) {
            this.service = service;
            this.id = id;
            this.name = name;
            this.url = url;
            this.lang = lang;
        }

        SubtitleSearchItem toItem() {
            return SubtitleSearchItem.result(service, id, name, url, lang);
        }
    }

    private static final class DefaultGateway implements Gateway {

        @Override
        public List<Option> readyOptions() {
            if (App.get() == null) return List.of();
            return SubtitleServiceSetting.getReadyOptions();
        }

        @Override
        public Option option(Service service) {
            if (App.get() == null || service == null) return null;
            return SubtitleServiceSetting.getOption(service);
        }

        @Override
        public List<SubtitleSearchItem> search(List<Option> options, com.fongmi.android.tv.api.SubtitleQuery query) throws Exception {
            SubtitleApi api = new SubtitleApi();
            CompletableFuture<SubtitleApi.SearchResult> future = new CompletableFuture<>();
            api.search(options, query, Map.of(), future::complete);
            SubtitleApi.SearchResult result = await(api, future, SEARCH_TIMEOUT_SECONDS);
            return result == null ? List.of() : result.items();
        }

        @Override
        public List<SubtitleSearchItem> detail(Option option, int subtitleId) throws Exception {
            SubtitleApi api = new SubtitleApi();
            CompletableFuture<List<SubtitleSearchItem>> future = new CompletableFuture<>();
            api.detail(option, subtitleId, future::complete, future::completeExceptionally);
            return await(api, future, SEARCH_TIMEOUT_SECONDS);
        }

        @Override
        public List<SubtitleSearchItem> loadSubtitle(Option option, SubtitleSearchItem item) throws Exception {
            SubtitleApi api = new SubtitleApi();
            CompletableFuture<List<SubtitleSearchItem>> future = new CompletableFuture<>();
            api.loadSubtitle(option, item, future::complete, future::completeExceptionally);
            return await(api, future, RESOLVE_TIMEOUT_SECONDS);
        }

        private static <T> T await(SubtitleApi api, CompletableFuture<T> future, long timeoutSeconds) throws Exception {
            try {
                return future.get(timeoutSeconds, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                api.cancel();
                Thread.currentThread().interrupt();
                throw e;
            } catch (TimeoutException e) {
                api.cancel();
                throw new IOException("Subtitle request timed out", e);
            } catch (ExecutionException e) {
                api.cancel();
                Throwable cause = e.getCause();
                if (cause instanceof Exception ex) throw ex;
                throw new IOException(cause == null ? "Subtitle request failed" : cause.getMessage(), cause);
            } finally {
                if (!future.isDone()) api.cancel();
            }
        }
    }
}
