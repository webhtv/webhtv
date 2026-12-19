package com.fongmi.android.tv.ui.helper;

import androidx.annotation.Nullable;

import com.fongmi.android.tv.bean.Episode;
import com.fongmi.android.tv.bean.Flag;
import com.fongmi.android.tv.bean.TmdbItem;
import com.fongmi.android.tv.bean.Vod;
import com.fongmi.android.tv.utils.Util;
import com.github.catvod.utils.Trans;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class TmdbMatchPolicy {

    public static final int TMDB_GENRE_ANIMATION = 16;

    private static final int SPLIT_SEASON_PENALTY = -240;
    private static final int NON_SPLIT_BONUS = 140;
    private static final int EXPLICIT_SPLIT_BONUS = 160;
    private static final int ANIMATION_MATCH_BONUS = 90;
    private static final int ANIMATION_MISMATCH_PENALTY = -90;
    private static final int LIVE_ACTION_MATCH_BONUS = 70;
    private static final int LIVE_ACTION_MISMATCH_PENALTY = -70;
    private static final int MULTI_EPISODE_MOVIE_PENALTY = -60;
    private static final int MIN_EPISODE_PROXIMITY_COUNT = 6;
    private static final int MIN_ONGOING_PROXIMITY_COUNT = 12;
    private static final int MAX_VALID_EPISODE_NUMBER = 2500;

    private static final Pattern PUSH_URL = Pattern.compile("(?i)^(?:https?|rtsp|rtmp|mms|magnet|ed2k|thunder|video|file):\\S+$");
    private static final Pattern PUSH_GENERIC_TITLE = Pattern.compile("(?i)^(?:online\\s*video|network\\s*video|web\\s*video|video|push|cast|\u5728\u7ebf\u89c6\u9891|\u7f51\u7edc\u89c6\u9891|\u7f51\u9875\u89c6\u9891|\u63a8\u9001|\u6295\u5c4f|\u89c6\u9891)(?:\\s*(?:[-_#.]?\\s*\\d{1,4}))?$");
    private static final Pattern ASCII_ANIMATION_TOKEN = Pattern.compile("(?i)(?<![a-z0-9])(anime|animation|ova|oad|ona)(?![a-z0-9])");
    private static final Pattern COMPLETED_EPISODE_COUNT = Pattern.compile("(?:[全共]\\s*(\\d{1,4})\\s*[集話期]|(\\d{1,4})\\s*[集話期]\\s*(?:全|完結))");
    private static final Pattern ONGOING_EPISODE_COUNT = Pattern.compile("(?:更新至|更至|連載至|更新到|更到)\\s*(?:第\\s*)?(\\d{1,4})\\s*[集話期]?");
    private static final Pattern EXPLICIT_SEASON = Pattern.compile("(?i)(?:第\\s*([零〇一二三四五六七八九十兩0-9]+)\\s*[季部]|season\\s*([0-9]{1,2})|s([0-9]{1,2})(?:[-._\\s]*e[0-9]{1,3})?)");
    private static final Pattern YEAR_PATTERN = Pattern.compile("(19\\d{2}|20\\d{2})");
    private static final Pattern LEADING_EPISODE_INDEX = Pattern.compile("^\\s*(\\d{1,4})\\s*[.、:：\\-]");

    private static final String[] EXPLICIT_LIVE_ACTION_TOKENS = {
            "真人版", "真人劇", "真人"
    };
    private static final String[] ANIMATION_TOKENS = {
            "動漫", "動畫片", "動畫", "國漫", "日漫", "美漫", "韓漫", "番劇", "新番", "裏番", "年番", "劇場版", "卡通"
    };
    private static final String[] LIVE_ACTION_DRAMA_TOKENS = {
            "電視劇", "國產劇", "大陸劇", "內地劇", "陸劇", "港劇", "台劇", "韓劇", "日劇", "美劇", "英劇", "泰劇",
            "短劇", "網劇", "連續劇", "古裝劇", "偶像劇", "懸疑劇", "都市劇", "年代劇", "武俠劇", "仙俠劇"
    };
    private static final Pattern ANNUAL_SUFFIX = Pattern.compile("年番[ ]*[0-9]{0,2}$");
    private static final String[] EXTRA_FLAG_TOKENS = {
            "花絮", "預告", "特輯", "彩蛋", "論道", "解說", "幕後", "採訪", "周邊", "pv", "cm", "trailer"
    };

    public enum SourceKind {
        ANIMATION,
        LIVE_ACTION,
        UNKNOWN
    }

    public static final class SourceEpisodeEvidence {

        public static final SourceEpisodeEvidence EMPTY = new SourceEpisodeEvidence(0, 0, 0, -1, false, false);

        private final int observedCount;
        private final int maxEpisodeNumber;
        private final int capacityRequired;
        private final int explicitSeason;
        private final boolean ongoing;
        private final boolean completed;

        private SourceEpisodeEvidence(int observedCount, int maxEpisodeNumber, int capacityRequired,
                                      int explicitSeason, boolean ongoing, boolean completed) {
            this.observedCount = Math.max(0, observedCount);
            this.maxEpisodeNumber = Math.max(0, maxEpisodeNumber);
            this.capacityRequired = Math.max(this.observedCount, capacityRequired);
            this.explicitSeason = explicitSeason > 0 ? explicitSeason : -1;
            this.ongoing = ongoing && !completed;
            this.completed = completed;
        }

        public static SourceEpisodeEvidence of(int observedCount, int maxEpisodeNumber, int capacityRequired,
                                               int explicitSeason, boolean ongoing, boolean completed) {
            return new SourceEpisodeEvidence(observedCount, maxEpisodeNumber, capacityRequired, explicitSeason, ongoing, completed);
        }

        public int getObservedCount() {
            return observedCount;
        }

        public int getMaxEpisodeNumber() {
            return maxEpisodeNumber;
        }

        public int getCapacityRequired() {
            return capacityRequired;
        }

        public int getExplicitSeason() {
            return explicitSeason;
        }

        public boolean isOngoing() {
            return ongoing;
        }

        public boolean isCompleted() {
            return completed;
        }

        public boolean hasSignal() {
            return observedCount >= 2 || capacityRequired >= 2;
        }
    }

    private TmdbMatchPolicy() {
    }

    public static int splitSeasonDetailScore(String sourceText, JsonObject detail) {
        boolean split = isSplitSeasonVariant(detailTitle(detail));
        if (!split) return allowsSplitSeasonVariant(sourceText) ? 0 : NON_SPLIT_BONUS;
        if (mentionsSplitSeason(sourceText)) return EXPLICIT_SPLIT_BONUS;
        return allowsSplitSeasonVariant(sourceText) ? 0 : SPLIT_SEASON_PENALTY;
    }

    public static boolean shouldAutoMatchPushTitle(String title) {
        String value = Objects.toString(title, "").trim();
        if (value.isEmpty() || PUSH_URL.matcher(value).matches() || PUSH_GENERIC_TITLE.matcher(value).matches()) return false;
        if (!value.matches(".*[\u4e00-\u9fffA-Za-z].*")) return false;
        String normalized = normalize(value);
        return normalized.length() >= 2 && !normalized.matches("(?:0*\\d{1,4})");
    }

    public static boolean isUnwantedSplitSeasonVariant(String sourceText, JsonObject detail) {
        return isSplitSeasonVariant(detailTitle(detail)) && !allowsSplitSeasonVariant(sourceText);
    }

    public static SourceKind detectSourceKind(@Nullable String keyword, @Nullable Vod vod) {
        if (vod == null) return detectSourceKind("", "", "", keyword);
        return detectSourceKind(safeVodTypeName(vod), safeVodName(vod), safeVodRemarks(vod), keyword);
    }

    public static SourceKind detectSourceKind(@Nullable String typeName, @Nullable String title,
                                              @Nullable String remarks, @Nullable String keyword) {
        String raw = Objects.toString(typeName, "") + " " + Objects.toString(title, "")
                + " " + Objects.toString(remarks, "") + " " + Objects.toString(keyword, "");
        String canonical = normalizeCanonical(raw);
        if (canonical.isEmpty()) return SourceKind.UNKNOWN;
        for (String token : EXPLICIT_LIVE_ACTION_TOKENS) {
            if (canonical.contains(token)) return SourceKind.LIVE_ACTION;
        }
        for (String token : ANIMATION_TOKENS) {
            if (canonical.contains(token)) return SourceKind.ANIMATION;
        }
        if (ASCII_ANIMATION_TOKEN.matcher(raw).find()) return SourceKind.ANIMATION;
        for (String token : LIVE_ACTION_DRAMA_TOKENS) {
            if (canonical.contains(token)) return SourceKind.LIVE_ACTION;
        }
        return SourceKind.UNKNOWN;
    }

    @Nullable
    public static Boolean isTmdbAnimation(@Nullable TmdbItem item, @Nullable JsonObject detail) {
        boolean hasGenreInfo = false;
        if (item != null) {
            List<Integer> genreIds = item.getGenreIds();
            if (!genreIds.isEmpty()) {
                hasGenreInfo = true;
                if (genreIds.contains(TMDB_GENRE_ANIMATION)) return Boolean.TRUE;
            }
        }
        if (detail != null && detail.has("genres") && detail.get("genres").isJsonArray()) {
            JsonArray genres = detail.getAsJsonArray("genres");
            if (genres.size() > 0) hasGenreInfo = true;
            for (JsonElement element : genres) {
                if (!element.isJsonObject()) continue;
                JsonObject genre = element.getAsJsonObject();
                if (intValue(genre, "id") == TMDB_GENRE_ANIMATION) return Boolean.TRUE;
                String name = normalizeCanonical(string(genre, "name"));
                if (name.contains("動畫") || name.contains("animation")) return Boolean.TRUE;
            }
        }
        return hasGenreInfo ? Boolean.FALSE : null;
    }

    public static boolean hasAnimationVsLiveActionConflict(@Nullable TmdbItem first, @Nullable TmdbItem second) {
        Boolean a = isTmdbAnimation(first, null);
        Boolean b = isTmdbAnimation(second, null);
        return a != null && b != null && !a.equals(b);
    }

    public static boolean hasAnimationVsLiveActionConflict(@Nullable List<TmdbItem> items, @Nullable JsonObject[] details) {
        if (items == null || items.size() < 2) return false;
        boolean hasAnimation = false;
        boolean hasLiveAction = false;
        for (int i = 0; i < items.size(); i++) {
            JsonObject detail = details != null && i < details.length ? details[i] : null;
            Boolean animation = isTmdbAnimation(items.get(i), detail);
            if (Boolean.TRUE.equals(animation)) hasAnimation = true;
            else if (Boolean.FALSE.equals(animation)) hasLiveAction = true;
            if (hasAnimation && hasLiveAction) return true;
        }
        return false;
    }

    public static boolean shouldDeferPreVodExactTie(@Nullable TmdbItem first, @Nullable TmdbItem second) {
        if (first == null || second == null) return false;
        if (hasAnimationVsLiveActionConflict(first, second)) return true;
        String firstType = Objects.toString(first.getMediaType(), "").trim().toLowerCase(Locale.ROOT);
        String secondType = Objects.toString(second.getMediaType(), "").trim().toLowerCase(Locale.ROOT);
        if (!firstType.equals(secondType)) return true;
        return "tv".equals(firstType);
    }

    public static int animationKindScore(SourceKind sourceKind, @Nullable Boolean candidateIsAnimation) {
        if (sourceKind == null || sourceKind == SourceKind.UNKNOWN || candidateIsAnimation == null) return 0;
        if (sourceKind == SourceKind.ANIMATION) {
            return candidateIsAnimation ? ANIMATION_MATCH_BONUS : ANIMATION_MISMATCH_PENALTY;
        }
        return candidateIsAnimation ? LIVE_ACTION_MISMATCH_PENALTY : LIVE_ACTION_MATCH_BONUS;
    }

    public static SourceEpisodeEvidence extractSourceEpisodeEvidence(@Nullable String keyword, @Nullable Vod vod) {
        if (vod == null) return extractSourceEpisodeEvidence(keyword, "", "", -1, null, null);
        String vodName = safeVodName(vod);
        String remarks = safeVodRemarks(vod);
        int explicitSeason = parseExplicitSeason(vodName);
        if (explicitSeason <= 0) explicitSeason = parseExplicitSeason(keyword);
        List<Flag> flags = safeVodFlags(vod);
        int bestFlagCount = 0;
        int bestFlagMaxNum = 0;
        int bestFlagCapacity = 0;
        boolean hasMainFeature = false;
        for (Flag flag : flags) {
            if (flag != null && "正片".equals(flag.getFlag().trim()) && flag.getEpisodes() != null && !flag.getEpisodes().isEmpty()) {
                hasMainFeature = true;
                break;
            }
        }
        for (Flag flag : flags) {
            if (flag == null) continue;
            List<Episode> episodes = flag.getEpisodes();
            if (episodes == null || episodes.isEmpty()) continue;
            // 自定义栏目可能比正片长得多，不能把栏目长度当成剧集总数。
            if (hasMainFeature ? !"正片".equals(flag.getFlag().trim()) : isExtraOnlyFlag(flag.getFlag())) continue;
            int rawCount = episodes.size();
            Set<Integer> distinctNumbers = new HashSet<>();
            int numberedItems = 0;
            int minNum = Integer.MAX_VALUE;
            int maxNum = 0;
            for (Episode episode : episodes) {
                if (episode == null) continue;
                int num = extractEpisodeNumber(episode);
                if (num > 0 && num <= MAX_VALID_EPISODE_NUMBER) {
                    numberedItems++;
                    distinctNumbers.add(num);
                    if (num < minNum) minNum = num;
                    if (num > maxNum) maxNum = num;
                }
            }
            int flagCount = (distinctNumbers.size() >= 2 && numberedItems * 2 >= rawCount) ? distinctNumbers.size() : rawCount;
            boolean contiguous = distinctNumbers.size() >= 2 && maxNum >= minNum
                    && (maxNum - minNum + 1) <= distinctNumbers.size() * 2;
            int flagCapacity = contiguous ? Math.max(flagCount, maxNum) : flagCount;
            if (flagCount > bestFlagCount || (flagCount == bestFlagCount && flagCapacity > bestFlagCapacity)) {
                bestFlagCount = flagCount;
                bestFlagMaxNum = contiguous ? maxNum : flagCount;
                bestFlagCapacity = flagCapacity;
            }
        }
        return combineEpisodeEvidence(remarks, explicitSeason, bestFlagCount, bestFlagMaxNum, bestFlagCapacity);
    }

    public static SourceEpisodeEvidence extractSourceEpisodeEvidence(
            @Nullable String keyword, @Nullable String title, @Nullable String remarks,
            int explicitSeasonOverride, @Nullable List<List<Integer>> flagEpisodeNumbers, @Nullable List<Integer> flagRawCounts) {
        int explicitSeason = explicitSeasonOverride > 0 ? explicitSeasonOverride : parseExplicitSeason(title);
        if (explicitSeason <= 0) explicitSeason = parseExplicitSeason(keyword);
        int bestFlagCount = 0;
        int bestFlagMaxNum = 0;
        int bestFlagCapacity = 0;
        int flagTotal = Math.max(flagEpisodeNumbers == null ? 0 : flagEpisodeNumbers.size(),
                flagRawCounts == null ? 0 : flagRawCounts.size());
        for (int i = 0; i < flagTotal; i++) {
            List<Integer> numbers = flagEpisodeNumbers != null && i < flagEpisodeNumbers.size() ? flagEpisodeNumbers.get(i) : null;
            int rawCount = flagRawCounts != null && i < flagRawCounts.size() && flagRawCounts.get(i) != null
                    ? flagRawCounts.get(i) : (numbers == null ? 0 : numbers.size());
            if (rawCount <= 0) continue;
            Set<Integer> distinctNumbers = new HashSet<>();
            int numberedItems = 0;
            int minNum = Integer.MAX_VALUE;
            int maxNum = 0;
            if (numbers != null) {
                for (Integer value : numbers) {
                    if (value == null || value <= 0 || value > MAX_VALID_EPISODE_NUMBER) continue;
                    numberedItems++;
                    distinctNumbers.add(value);
                    if (value < minNum) minNum = value;
                    if (value > maxNum) maxNum = value;
                }
            }
            int flagCount = (distinctNumbers.size() >= 2 && numberedItems * 2 >= rawCount) ? distinctNumbers.size() : rawCount;
            boolean contiguous = distinctNumbers.size() >= 2 && maxNum >= minNum
                    && (maxNum - minNum + 1) <= distinctNumbers.size() * 2;
            int flagCapacity = contiguous ? Math.max(flagCount, maxNum) : flagCount;
            if (flagCount > bestFlagCount || (flagCount == bestFlagCount && flagCapacity > bestFlagCapacity)) {
                bestFlagCount = flagCount;
                bestFlagMaxNum = contiguous ? maxNum : flagCount;
                bestFlagCapacity = flagCapacity;
            }
        }
        return combineEpisodeEvidence(remarks, explicitSeason, bestFlagCount, bestFlagMaxNum, bestFlagCapacity);
    }

    private static SourceEpisodeEvidence combineEpisodeEvidence(@Nullable String remarks, int explicitSeason,
                                                                int bestFlagCount, int bestFlagMaxNum, int bestFlagCapacity) {
        String canonicalRemarks = Trans.s2t(false, Objects.toString(remarks, ""));
        boolean completed = false;
        boolean ongoing = false;
        int remarkCount = 0;

        Matcher completedMatcher = COMPLETED_EPISODE_COUNT.matcher(canonicalRemarks);
        if (completedMatcher.find()) {
            String group = completedMatcher.group(1) != null ? completedMatcher.group(1) : completedMatcher.group(2);
            remarkCount = parsePositiveInt(group);
            if (remarkCount > 0) completed = true;
        }
        Matcher ongoingMatcher = ONGOING_EPISODE_COUNT.matcher(canonicalRemarks);
        if (!completed && ongoingMatcher.find()) {
            remarkCount = Math.max(remarkCount, parsePositiveInt(ongoingMatcher.group(1)));
            ongoing = true;
        }
        String normalizedRemarks = normalizeCanonical(remarks);
        if (normalizedRemarks.contains("完結") || normalizedRemarks.contains("全集")) {
            completed = true;
            ongoing = false;
        } else if (!completed && (normalizedRemarks.contains("更新至") || normalizedRemarks.contains("更至")
                || normalizedRemarks.contains("連載") || normalizedRemarks.contains("更新到"))) {
            ongoing = true;
        }
        if (remarkCount > MAX_VALID_EPISODE_NUMBER) remarkCount = 0;

        int observed = Math.max(bestFlagCount, remarkCount);
        int maxNum = Math.max(bestFlagMaxNum, remarkCount);
        int capacity = Math.max(bestFlagCapacity, remarkCount);
        return new SourceEpisodeEvidence(observed, maxNum, capacity, explicitSeason, ongoing, completed);
    }

    public static int episodeCountScore(@Nullable SourceEpisodeEvidence source, @Nullable TmdbItem item, @Nullable JsonObject detail) {
        if (source == null || !source.hasSignal() || item == null) return 0;
        String mediaType = Objects.toString(item.getMediaType(), "").trim();
        if ("movie".equalsIgnoreCase(mediaType)) {
            return (source.getObservedCount() >= 3 || source.getCapacityRequired() >= 3) ? MULTI_EPISODE_MOVIE_PENALTY : 0;
        }
        if (!"tv".equalsIgnoreCase(mediaType) || detail == null) return 0;

        Map<Integer, Integer> seasonCounts = new HashMap<>();
        int maxSeasonNumber = 0;
        int seasonSum = 0;
        if (detail.has("seasons") && detail.get("seasons").isJsonArray()) {
            for (JsonElement element : detail.getAsJsonArray("seasons")) {
                if (!element.isJsonObject()) continue;
                JsonObject season = element.getAsJsonObject();
                int seasonNumber = intValue(season, "season_number");
                int epCount = intValue(season, "episode_count");
                if (seasonNumber <= 0) continue;
                if (seasonNumber > maxSeasonNumber) maxSeasonNumber = seasonNumber;
                if (epCount > 0) {
                    seasonCounts.put(seasonNumber, epCount);
                    seasonSum += epCount;
                }
            }
        }
        int totalEpisodes = intValue(detail, "number_of_episodes");
        if (totalEpisodes <= 0) totalEpisodes = seasonSum;
        if (totalEpisodes <= 0 && seasonCounts.isEmpty()) return 0;

        String status = string(detail, "status");
        boolean returning = "Returning Series".equalsIgnoreCase(status)
                || "In Production".equalsIgnoreCase(status)
                || "Planned".equalsIgnoreCase(status)
                || booleanValue(detail, "in_production", false);
        boolean ended = "Ended".equalsIgnoreCase(status)
                || "Canceled".equalsIgnoreCase(status)
                || (!returning && detail.has("in_production") && !booleanValue(detail, "in_production", true));

        if (source.getExplicitSeason() > 0) {
            int explicitSeason = source.getExplicitSeason();
            if (!seasonCounts.isEmpty() && !seasonCounts.containsKey(explicitSeason)) {
                if (ended && maxSeasonNumber > 0 && maxSeasonNumber < explicitSeason) return -70;
                if (maxSeasonNumber > 0 && maxSeasonNumber < explicitSeason) return -35;
                return 0;
            }
            Integer seasonTarget = seasonCounts.get(explicitSeason);
            if (seasonTarget != null && seasonTarget > 0) {
                if (source.getObservedCount() > seasonTarget && source.getCapacityRequired() > totalEpisodes) {
                    return overflowPenalty(source.getCapacityRequired(), totalEpisodes, ended);
                }
                return proximityBonus(source, seasonTarget, totalEpisodes, ended, returning, true);
            }
        }

        if (totalEpisodes > 0 && source.getCapacityRequired() > totalEpisodes) {
            int penalty = overflowPenalty(source.getCapacityRequired(), totalEpisodes, ended);
            if (penalty < 0) return penalty;
        }

        int bestScore = totalEpisodes > 0 ? proximityBonus(source, totalEpisodes, totalEpisodes, ended, returning, false) : 0;
        if (seasonCounts.size() >= 2 && !source.isOngoing() && source.getObservedCount() >= MIN_EPISODE_PROXIMITY_COUNT) {
            for (int seasonEps : seasonCounts.values()) {
                if (seasonEps < MIN_EPISODE_PROXIMITY_COUNT) continue;
                int seasonScore = singleSeasonProximityBonus(source.getObservedCount(), seasonEps, source.isCompleted());
                if (seasonScore > bestScore) bestScore = seasonScore;
            }
        }
        return bestScore;
    }

    private static int overflowPenalty(int capacityRequired, int totalEpisodes, boolean ended) {
        if (totalEpisodes <= 0 || capacityRequired <= totalEpisodes) return 0;
        int overflow = capacityRequired - totalEpisodes;
        double ratio = (double) capacityRequired / totalEpisodes;
        if (ended) {
            if (overflow >= 5 && ratio >= 1.5) return -90;
            if (overflow >= 3 && ratio >= 1.2) return -55;
            if (overflow >= 2) return -20;
            return 0;
        }
        if (overflow >= 15 && ratio >= 1.8) return -70;
        if (overflow >= 8 && ratio >= 1.4) return -35;
        return 0;
    }

    private static int proximityBonus(SourceEpisodeEvidence source, int targetEpisodes, int totalEpisodes,
                                      boolean ended, boolean returning, boolean explicitSeason) {
        int observed = source.getObservedCount();
        if (targetEpisodes <= 0 || observed < MIN_EPISODE_PROXIMITY_COUNT) return 0;
        if (source.isOngoing()) {
            if (observed < MIN_ONGOING_PROXIMITY_COUNT || (ended && !returning)) return 0;
            int compareValue = explicitSeason ? observed : Math.max(observed, source.getCapacityRequired());
            int diff = Math.abs(compareValue - targetEpisodes);
            double relDiff = (double) diff / Math.max(compareValue, targetEpisodes);
            if (diff <= 3 || relDiff <= 0.08) return 30;
            if (relDiff <= 0.20) return 15;
            return 0;
        }
        int diff = Math.abs(observed - targetEpisodes);
        double relDiff = (double) diff / Math.max(observed, targetEpisodes);
        if (diff == 0) return source.isCompleted() ? 55 : 45;
        if (diff <= 2 || relDiff <= 0.08) return 35;
        if (relDiff <= 0.20) return 15;
        return 0;
    }

    private static int singleSeasonProximityBonus(int observed, int seasonEpisodes, boolean completed) {
        int diff = Math.abs(observed - seasonEpisodes);
        double relDiff = (double) diff / Math.max(observed, seasonEpisodes);
        if (diff == 0) return completed ? 35 : 30;
        if (diff <= 2 || relDiff <= 0.08) return 20;
        return 0;
    }

    public static boolean shouldSuppressFreshness(boolean hasAnimationConflict, int sourceYear) {
        return hasAnimationConflict && sourceYear <= 0;
    }

    public static String cleanAnnualSuffix(String title) {
        String series = ANNUAL_SUFFIX.matcher(title).replaceFirst("").trim();
        return series.isEmpty() ? title : series;
    }

    public static boolean isAutoMatchIncompatible(@Nullable String keyword, @Nullable Vod vod,
                                                  @Nullable TmdbItem item, @Nullable JsonObject detail) {
        if (item == null || detail == null) return false;
        SourceKind sourceKind = detectSourceKind(keyword, vod);
        if (animationKindScore(sourceKind, isTmdbAnimation(item, detail)) < 0) return true;
        SourceEpisodeEvidence evidence = extractSourceEpisodeEvidence(keyword, vod);
        return episodeCountScore(evidence, item, detail) <= -55;
    }

    public static int activeBroadcastYearBonus(int sourceYear, @Nullable TmdbItem item, @Nullable JsonObject detail) {
        if (sourceYear <= 0 || item == null || detail == null || !"tv".equalsIgnoreCase(item.getMediaType())) return 0;
        int firstYear = firstYear(string(detail, "first_air_date"));
        if (firstYear <= 0) firstYear = firstYear(item.getSubtitle());
        if (firstYear <= 0 || firstYear >= sourceYear) return 0;
        if (detail.has("seasons") && detail.get("seasons").isJsonArray()) {
            for (JsonElement element : detail.getAsJsonArray("seasons")) {
                if (!element.isJsonObject()) continue;
                JsonObject season = element.getAsJsonObject();
                if (intValue(season, "season_number") <= 0) continue;
                if (firstYear(string(season, "air_date")) == sourceYear) return 120;
            }
        }
        return firstYear(string(detail, "last_air_date")) >= sourceYear ? 80 : 0;
    }

    public static boolean shouldRetainOlderTvCandidate(int sourceYear, int itemYear, @Nullable TmdbItem item,
                                                       @Nullable String keyword, @Nullable Vod vod,
                                                       boolean hasAnimationConflict) {
        if (sourceYear <= 0 || itemYear <= 0 || itemYear >= sourceYear || vod == null || item == null) return false;
        if (!"tv".equalsIgnoreCase(item.getMediaType())) return false;
        if (hasAnimationConflict) return true;
        if (detectSourceKind(keyword, vod) == SourceKind.ANIMATION) return true;
        return extractSourceEpisodeEvidence(keyword, vod).getCapacityRequired() >= 20;
    }

    private static int firstYear(@Nullable String text) {
        Matcher matcher = YEAR_PATTERN.matcher(Objects.toString(text, ""));
        while (matcher.find()) {
            int year = parsePositiveInt(matcher.group(1));
            if (year >= 1900 && year <= 2099) return year;
        }
        return 0;
    }

    static int extractEpisodeNumber(@Nullable Episode episode) {
        if (episode == null) return -1;
        int num = episode.getNumber();
        if (num > 0 && num <= MAX_VALID_EPISODE_NUMBER) return num;
        return extractEpisodeNumber(episode.getName());
    }

    static int extractEpisodeNumber(@Nullable String name) {
        if (name == null || name.trim().isEmpty()) return -1;
        int num = Util.getEpisodeNumber(name);
        if (num > 0 && num <= MAX_VALID_EPISODE_NUMBER) return num;
        Matcher leading = LEADING_EPISODE_INDEX.matcher(name);
        if (leading.find()) {
            int index = parsePositiveInt(leading.group(1));
            if (index > 0 && index <= MAX_VALID_EPISODE_NUMBER && (index < 1900 || index > 2099)) return index;
        }
        return -1;
    }

    private static boolean isExtraOnlyFlag(@Nullable String flagName) {
        String canonical = normalizeCanonical(flagName);
        if (canonical.isEmpty()) return false;
        for (String token : EXTRA_FLAG_TOKENS) {
            if (canonical.contains(token)) return true;
        }
        return false;
    }

    static boolean isSplitSeasonVariant(String text) {
        String value = normalize(text);
        return value.contains("分季");
    }

    static boolean allowsSplitSeasonVariant(String sourceText) {
        return mentionsSplitSeason(sourceText) || mentionsExplicitSeason(sourceText);
    }

    private static boolean mentionsSplitSeason(String sourceText) {
        return normalize(sourceText).contains("分季");
    }

    private static boolean mentionsExplicitSeason(String sourceText) {
        String value = Objects.toString(sourceText, "");
        return value.matches("(?is).*(第\\s*[零〇一二三四五六七八九十两兩0-9]+\\s*[季部]|season\\s*[0-9]{1,2}|s[0-9]{1,2}(?:[-._\\s]*e[0-9]{1,3})?).*");
    }

    private static int parseExplicitSeason(@Nullable String text) {
        String canonical = Trans.s2t(false, Objects.toString(text, ""));
        if (canonical.isEmpty()) return -1;
        Matcher matcher = EXPLICIT_SEASON.matcher(canonical);
        while (matcher.find()) {
            String token = matcher.group(1) != null ? matcher.group(1)
                    : matcher.group(2) != null ? matcher.group(2) : matcher.group(3);
            int season = parseSmallSeasonNumber(token);
            if (season > 0) return season;
        }
        return -1;
    }

    private static int parseSmallSeasonNumber(@Nullable String value) {
        if (value == null || value.trim().isEmpty()) return -1;
        String trimmed = value.trim();
        int numeric = parsePositiveInt(trimmed);
        if (numeric > 0) return numeric;
        trimmed = trimmed.replace("兩", "二").replace("零", "").replace("〇", "");
        if (trimmed.matches("[一二三四五六七八九]")) return chineseDigit(trimmed.charAt(0));
        int tenIndex = trimmed.indexOf("十");
        if (tenIndex >= 0) {
            int tens = tenIndex == 0 ? 1 : chineseDigit(trimmed.charAt(tenIndex - 1));
            int ones = tenIndex == trimmed.length() - 1 ? 0 : chineseDigit(trimmed.charAt(tenIndex + 1));
            return tens * 10 + ones;
        }
        return -1;
    }

    private static int chineseDigit(char value) {
        return switch (value) {
            case '一' -> 1;
            case '二' -> 2;
            case '三' -> 3;
            case '四' -> 4;
            case '五' -> 5;
            case '六' -> 6;
            case '七' -> 7;
            case '八' -> 8;
            case '九' -> 9;
            default -> 0;
        };
    }

    private static int parsePositiveInt(@Nullable String text) {
        if (text == null || !text.matches("\\d+")) return 0;
        try {
            return Integer.parseInt(text.replaceFirst("^0+(?!$)", ""));
        } catch (NumberFormatException ignored) {
            return 0;
        }
    }

    private static String safeVodName(Vod vod) {
        try {
            return Objects.toString(vod.getName(), "");
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static String safeVodTypeName(Vod vod) {
        try {
            return Objects.toString(vod.getTypeName(), "");
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static String safeVodRemarks(Vod vod) {
        try {
            return Objects.toString(vod.getRemarks(), "");
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static List<Flag> safeVodFlags(Vod vod) {
        try {
            List<Flag> flags = vod.getFlags();
            return flags == null ? List.of() : flags;
        } catch (Throwable ignored) {
            return List.of();
        }
    }

    private static String detailTitle(JsonObject detail) {
        return string(detail, "name") + " " + string(detail, "original_name") + " " + string(detail, "title") + " " + string(detail, "original_title");
    }

    private static String string(JsonObject object, String key) {
        if (object == null || !object.has(key) || object.get(key).isJsonNull()) return "";
        try {
            return object.get(key).getAsString();
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static int intValue(JsonObject object, String key) {
        if (object == null || !object.has(key) || object.get(key).isJsonNull()) return 0;
        try {
            return object.get(key).getAsInt();
        } catch (Throwable ignored) {
            return 0;
        }
    }

    private static boolean booleanValue(JsonObject object, String key, boolean fallback) {
        if (object == null || !object.has(key) || object.get(key).isJsonNull()) return fallback;
        try {
            return object.get(key).getAsBoolean();
        } catch (Throwable ignored) {
            return fallback;
        }
    }

    private static String normalizeCanonical(@Nullable String text) {
        return normalize(Trans.s2t(false, Objects.toString(text, "")));
    }

    private static String normalize(String text) {
        return Objects.toString(text, "").replaceAll("[\\s·•:：\\-_/\\\\|()（）\\[\\]【】]+", "").trim().toLowerCase(Locale.ROOT);
    }
}
