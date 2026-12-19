package com.fongmi.android.tv.utils;

import android.view.View;

import com.fongmi.android.tv.bean.Site;
import com.fongmi.android.tv.bean.Vod;
import com.github.catvod.utils.Trans;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class SearchResultAggregator {

    public static final String AGGREGATED_ID_PREFIX = "agg:";
    private static final String AGGREGATED_SITE_PREFIX = "agg_site:";

    private static final Pattern BRACKET_SEGMENT = Pattern.compile("([(\\（\\[【〔])([^)\\）\\]】〕]+)([)\\）\\]】〕])");
    private static final Pattern KEEP_BRACKET_CONTENT = Pattern.compile(
            "(?i)(?:第\\s*[0-9零〇一二三四五六七八九十百两]+\\s*(?:季|部|辑|期|章|话|集)" +
                    "|season\\s*0*[0-9]{1,3}|\\bs\\s*0*[0-9]{1,3}\\b" +
                    "|特别篇|番外|剧场版|电影版|动画版|真人版|ova|oad|\\bsp\\b|前篇|后篇|上部|下部|上篇|下篇|完结篇|终章|年番|重制版|导演剪辑|加长版" +
                    "|\\b(?:19|20)[0-9]{2}\\b)");
    private static final Pattern SEASON_PATTERN = Pattern.compile(
            "(?i)(?:第\\s*([0-9零〇一二三四五六七八九十百两]+)\\s*(?:季|部)|season\\s*0*([0-9]{1,3})|\\bs\\s*0*([0-9]{1,3})(?=\\s*(?:e\\s*[0-9]{1,4})?\\b))");
    private static final Pattern TRAILING_NOISE = Pattern.compile(
            "(?i)(?:[\\s\\-_/·•:：|]+)?(?:国粤双语版?|国语配音|粤语配音|普通话版?|国语版?|粤语版?|英语版?|日语版?|韩语版?|台语版?|双语版?|中文字幕|中英双字|中字|无删减版?|未删减版?|完整版|修复版|蓝光|超清|高清|枪版|抢先版|预告片?|4k|2160p|1080p|720p|uhd|hdr|bd|hd|tc|ts|cam|dvd)+$");
    private static final Pattern YEAR_PATTERN = Pattern.compile("(?<!\\d)((?:19|20)[0-9]{2})(?!\\d)");
    private static final Pattern TRAILING_YEAR = Pattern.compile("(?:[\\s\\-_/·•:：|]+)?(?:19|20)[0-9]{2}$");
    private static final Pattern NON_TOKEN = Pattern.compile("[^\\p{L}\\p{N}]+");

    public interface BadgeFormatter {
        String format(int sourceCount);
    }

    public record Result(List<Vod> items, Map<String, List<Vod>> sourceMap) {
    }

    private SearchResultAggregator() {
    }

    public static boolean isAggregatedId(String vodId) {
        return vodId != null && vodId.startsWith(AGGREGATED_ID_PREFIX);
    }

    public static Result aggregate(List<Vod> items, BadgeFormatter badgeFormatter) {
        if (items == null || items.isEmpty()) return new Result(new ArrayList<>(), Collections.emptyMap());
        BadgeFormatter formatter = badgeFormatter != null ? badgeFormatter : count -> count + " sources";
        List<Group> orderedGroups = new ArrayList<>();
        Map<String, List<Group>> byTitle = new HashMap<>();
        int standaloneIndex = 0;

        for (Vod item : items) {
            if (item == null) continue;
            if (item.isFolder() || item.isAction()) {
                orderedGroups.add(Group.standalone("standalone:" + (standaloneIndex++), item));
                continue;
            }
            String rawName = safe(item.getName());
            String normalizedTitle = normalizeTitle(rawName);
            if (normalizedTitle.isEmpty()) {
                orderedGroups.add(Group.standalone("empty:" + (standaloneIndex++), item));
                continue;
            }
            String year = extractYear(item);
            List<Group> candidates = byTitle.computeIfAbsent(normalizedTitle, key -> new ArrayList<>());
            Group target = resolveTargetGroup(candidates, normalizedTitle, year);
            if (target == null) {
                target = new Group(normalizedTitle, year);
                candidates.add(target);
                orderedGroups.add(target);
            }
            target.add(item, year);
        }

        List<Vod> displayItems = new ArrayList<>(orderedGroups.size());
        Map<String, List<Vod>> sourceMap = new LinkedHashMap<>();
        for (Group group : orderedGroups) {
            if (group.sources.isEmpty()) continue;
            if (group.standalone || group.sources.size() == 1) {
                displayItems.add(group.sources.get(0));
                continue;
            }
            String groupId = AGGREGATED_ID_PREFIX + group.stableKey();
            AggregatedVod display = group.buildDisplayVod(groupId, formatter.format(group.sources.size()));
            displayItems.add(display);
            sourceMap.put(groupId, Collections.unmodifiableList(new ArrayList<>(group.sources)));
        }
        return new Result(displayItems, sourceMap);
    }

    private static Group resolveTargetGroup(List<Group> candidates, String normalizedTitle, String year) {
        if (candidates.isEmpty()) return null;
        if (!year.isEmpty()) {
            Group unknownGroup = null;
            int knownYears = 0;
            for (Group group : candidates) {
                if (year.equals(group.year)) return group;
                if (group.year.isEmpty()) unknownGroup = group;
                else knownYears++;
            }
            // 仅在尚未出现其他冲突年份时，将无年份条目归入当前年份分组，避免把同名不同年作品混在一起
            if (unknownGroup != null && knownYears == 0) return unknownGroup;
            return null;
        }
        if (candidates.size() == 1) return candidates.get(0);
        for (Group group : candidates) {
            if (group.year.isEmpty()) return group;
        }
        return null;
    }

    public static String normalizeTitle(String rawTitle) {
        String value = preprocessTitle(rawTitle);
        if (value.isEmpty()) return "";
        value = stripAliasBrackets(value);
        value = stripTrailingNoise(value);
        value = stripTrailingYearIfNotWholeTitle(value);
        value = normalizeSeason(value);
        return NON_TOKEN.matcher(value).replaceAll("").trim();
    }

    public static String extractYear(Vod item) {
        if (item == null) return "";
        String direct = findYear(item.getYear());
        if (!direct.isEmpty()) return direct;
        String preprocessed = preprocessTitle(item.getName());
        if (preprocessed.isEmpty()) return "";
        Matcher bracket = BRACKET_SEGMENT.matcher(preprocessed);
        while (bracket.find()) {
            String innerYear = findYear(bracket.group(2));
            if (!innerYear.isEmpty()) return innerYear;
        }
        String withoutNoise = stripTrailingNoise(preprocessed);
        String stripped = TRAILING_YEAR.matcher(withoutNoise).replaceFirst("").trim();
        if (!stripped.isEmpty() && !stripped.equals(withoutNoise)) {
            return findYear(withoutNoise.substring(stripped.length()));
        }
        return "";
    }

    private static String preprocessTitle(String rawTitle) {
        String value = safe(rawTitle);
        if (value.isEmpty()) return "";
        value = Normalizer.normalize(Trans.t2s(false, value), Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
        return value.replace('馀', '余').trim();
    }

    private static String stripAliasBrackets(String value) {
        Matcher matcher = BRACKET_SEGMENT.matcher(value);
        StringBuffer result = new StringBuffer();
        while (matcher.find()) {
            String content = matcher.group(2).trim();
            if (KEEP_BRACKET_CONTENT.matcher(content).find()) {
                matcher.appendReplacement(result, Matcher.quoteReplacement(" " + content + " "));
            } else {
                matcher.appendReplacement(result, " ");
            }
        }
        matcher.appendTail(result);
        String cleaned = result.toString().trim();
        return cleaned.isEmpty() ? value : cleaned;
    }

    private static String stripTrailingNoise(String value) {
        String current = value.trim();
        while (true) {
            String next = TRAILING_NOISE.matcher(current).replaceFirst("").trim();
            if (next.isEmpty() || next.equals(current)) return current;
            current = next;
        }
    }

    private static String stripTrailingYearIfNotWholeTitle(String value) {
        String next = TRAILING_YEAR.matcher(value).replaceFirst("").trim();
        String tokenCheck = NON_TOKEN.matcher(next).replaceAll("");
        return tokenCheck.isEmpty() ? value : next;
    }

    private static String normalizeSeason(String value) {
        Matcher matcher = SEASON_PATTERN.matcher(value);
        StringBuffer result = new StringBuffer();
        while (matcher.find()) {
            String raw = firstNonEmpty(matcher.group(1), matcher.group(2), matcher.group(3));
            int number = parseNumber(raw);
            matcher.appendReplacement(result, Matcher.quoteReplacement(number > 0 ? " s" + number + " " : " " + raw + " "));
        }
        matcher.appendTail(result);
        return result.toString();
    }

    private static String findYear(String text) {
        String value = safe(text);
        if (value.isEmpty()) return "";
        Matcher matcher = YEAR_PATTERN.matcher(value);
        return matcher.find() ? matcher.group(1) : "";
    }

    private static String firstNonEmpty(String... values) {
        for (String value : values) {
            if (value != null && !value.isEmpty()) return value;
        }
        return "";
    }

    private static int parseNumber(String value) {
        if (value == null || value.isEmpty()) return 0;
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException ignored) {
            int total = 0;
            int current = 0;
            for (int i = 0; i < value.length(); i++) {
                char ch = value.charAt(i);
                if (ch == '十') {
                    total += (current == 0 ? 1 : current) * 10;
                    current = 0;
                } else if (ch == '百') {
                    total += (current == 0 ? 1 : current) * 100;
                    current = 0;
                } else {
                    current = chineseDigit(ch);
                }
            }
            return total + current;
        }
    }

    private static int chineseDigit(char value) {
        return switch (value) {
            case '一' -> 1;
            case '二', '两' -> 2;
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

    private static String safe(String value) {
        return value == null ? "" : value.trim();
    }

    private static int representativeScore(Vod item) {
        int score = 0;
        if (!safe(item.getPic()).isEmpty()) score += 4;
        if (!safe(item.getRemarks()).isEmpty()) score += 2;
        if (!safe(item.getYear()).isEmpty()) score += 1;
        return score;
    }

    private static final class Group {
        final String normalizedTitle;
        final boolean standalone;
        final String standaloneKey;
        String year;
        final List<Vod> sources = new ArrayList<>();
        final Set<String> seenKeys = new LinkedHashSet<>();

        Group(String normalizedTitle, String year) {
            this.normalizedTitle = normalizedTitle;
            this.year = year == null ? "" : year;
            this.standalone = false;
            this.standaloneKey = "";
        }

        private Group(String standaloneKey, Vod item) {
            this.normalizedTitle = "";
            this.year = "";
            this.standalone = true;
            this.standaloneKey = standaloneKey;
            this.sources.add(item);
        }

        static Group standalone(String key, Vod item) {
            return new Group(key, item);
        }

        void add(Vod item, String itemYear) {
            String dedupKey = safe(item.getSiteKey()) + "\u0000" + safe(item.getId()) + "\u0000" + safe(item.getName());
            if (!seenKeys.add(dedupKey)) return;
            sources.add(item);
            if (year.isEmpty() && itemYear != null && !itemYear.isEmpty()) year = itemYear;
        }

        String stableKey() {
            if (standalone) return standaloneKey;
            return year.isEmpty() ? normalizedTitle : normalizedTitle + "|" + year;
        }

        AggregatedVod buildDisplayVod(String groupId, String badgeLabel) {
            Vod best = sources.get(0);
            int bestScore = representativeScore(best);
            for (int i = 1; i < sources.size(); i++) {
                Vod candidate = sources.get(i);
                int score = representativeScore(candidate);
                if (score > bestScore || (score == bestScore && safe(candidate.getName()).length() < safe(best.getName()).length() && !safe(candidate.getName()).isEmpty())) {
                    best = candidate;
                    bestScore = score;
                }
            }
            String displayName = safe(best.getName());
            String displayPic = firstField(best.getPic(), FieldKind.PIC);
            String displayRemarks = firstField(best.getRemarks(), FieldKind.REMARKS);
            String displayYear = !year.isEmpty() ? year : safe(best.getYear());
            Site badgeSite = Site.get(AGGREGATED_SITE_PREFIX + stableKey() + ":" + sources.size(), badgeLabel);
            return new AggregatedVod(groupId, displayName, displayPic, displayRemarks, displayYear, badgeSite, badgeLabel, sources.size());
        }

        private String firstField(String preferred, FieldKind kind) {
            if (!safe(preferred).isEmpty()) return safe(preferred);
            for (Vod source : sources) {
                String value = kind == FieldKind.PIC ? safe(source.getPic()) : safe(source.getRemarks());
                if (!value.isEmpty()) return value;
            }
            return "";
        }
    }

    private enum FieldKind {
        PIC, REMARKS
    }

    private static final class AggregatedVod extends Vod {
        private final String id;
        private final String name;
        private final String pic;
        private final String remarks;
        private final String year;
        private final Site badgeSite;
        private final String badgeLabel;
        private final int sourceCount;

        AggregatedVod(String id, String name, String pic, String remarks, String year, Site badgeSite, String badgeLabel, int sourceCount) {
            this.id = id;
            this.name = name;
            this.pic = pic;
            this.remarks = remarks;
            this.year = year;
            this.badgeSite = badgeSite;
            this.badgeLabel = badgeLabel;
            this.sourceCount = sourceCount;
            setId(id);
            setName(name);
            setPic(pic);
            setRemarks(remarks);
            setYear(year);
            setSite(badgeSite);
        }

        @Override
        public String getId() {
            return id;
        }

        @Override
        public String getName() {
            return name;
        }

        @Override
        public String getPic() {
            return pic;
        }

        @Override
        public String getRemarks() {
            return remarks;
        }

        @Override
        public String getYear() {
            return year;
        }

        @Override
        public Site getSite() {
            return badgeSite;
        }

        @Override
        public String getSiteName() {
            return badgeLabel;
        }

        @Override
        public String getSiteKey() {
            return badgeSite.getKey();
        }

        @Override
        public int getSiteVisible() {
            return View.VISIBLE;
        }

        @Override
        public int getNameVisible() {
            return name.isEmpty() ? View.GONE : View.VISIBLE;
        }

        @Override
        public int getRemarkVisible() {
            return remarks.isEmpty() ? View.GONE : View.VISIBLE;
        }

        @Override
        public boolean isFolder() {
            return false;
        }

        @Override
        public boolean isAction() {
            return false;
        }

        @Override
        public boolean isSameContent(Vod other) {
            if (!(other instanceof AggregatedVod that)) return false;
            return sourceCount == that.sourceCount
                    && Objects.equals(name, that.name)
                    && Objects.equals(pic, that.pic)
                    && Objects.equals(remarks, that.remarks)
                    && Objects.equals(badgeLabel, that.badgeLabel);
        }
    }
}
