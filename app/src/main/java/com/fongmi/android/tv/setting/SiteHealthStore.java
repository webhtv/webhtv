package com.fongmi.android.tv.setting;

import android.graphics.Color;
import android.text.TextUtils;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.api.SiteApi;
import com.fongmi.android.tv.api.config.AdBlockStatsStore;
import com.fongmi.android.tv.api.config.VodConfig;
import com.fongmi.android.tv.bean.Site;
import com.fongmi.android.tv.bean.Vod;
import com.fongmi.android.tv.utils.Task;
import com.github.catvod.crawler.SpiderDebug;
import com.github.catvod.utils.Prefers;
import com.google.gson.reflect.TypeToken;

import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;

public class SiteHealthStore {

    private static final String KEY = "site_health";
    private static final long SAVE_DELAY = 2000;
    private static final long RETAIN_MS = TimeUnit.DAYS.toMillis(90);
    private static final int COLOR_GOOD = Color.parseColor("#0B8043");
    private static final int COLOR_WARN = Color.parseColor("#FFD54F");
    private static final int COLOR_BAD = Color.parseColor("#FF5252");
    private static final int COLOR_UNKNOWN = Color.parseColor("#80FFFFFF");
    private static final String REASON_EMPTY_RESULT = "EMPTY_RESULT";
    private static final Type TYPE = new TypeToken<Map<String, Health>>() {}.getType();
    private static final Runnable SAVE = () -> Task.execute(SiteHealthStore::saveNow);

    private static final Map<String, Health> items = new LinkedHashMap<>();
    private static boolean loaded;
    private static boolean dirty;

    public static void recordHome(Site site, boolean success, int count, long cost, String error) {
        recordProtocol(site == null ? null : site.getKey(), ProtocolStage.HOME, success, count, cost, error);
    }

    public static void recordCategory(String key, boolean success, int count, long cost, String error) {
        recordProtocol(key, ProtocolStage.CATEGORY, success, count, cost, error);
    }

    public static void recordSearch(Site site, boolean success, int count, long cost, String error) {
        if (skip(site)) return;
        Health traced;
        synchronized (SiteHealthStore.class) {
            Health health = traced = get(site.getKey());
            health.updatedAt = System.currentTimeMillis();
            health.lastSearchCost = Math.max(0, cost);
            health.lastSearchCount = Math.max(0, count);
            if (success) {
                health.searchSuccess++;
                health.lastSearchSuccessAt = health.updatedAt;
                if (count <= 0) {
                    health.searchEmpty++;
                    health.addSearchReason(REASON_EMPTY_RESULT);
                    health.lastSearchError = REASON_EMPTY_RESULT;
                }
            } else {
                health.searchFail++;
                health.lastSearchFailAt = health.updatedAt;
                health.lastSearchError = trim(error);
                health.addSearchReason(reason("SEARCH", error));
            }
            markDirty();
        }
        trace("SEARCH", site.getKey(), success, traced);
    }

    public static void recordDetail(String key, boolean success, long cost, String error) {
        if (skip(key)) return;
        Health traced;
        synchronized (SiteHealthStore.class) {
            Health health = traced = get(key);
            health.updatedAt = System.currentTimeMillis();
            health.lastDetailCost = Math.max(0, cost);
            if (success) {
                health.detailSuccess++;
                health.lastDetailSuccessAt = health.updatedAt;
            } else {
                health.detailFail++;
                health.lastDetailFailAt = health.updatedAt;
                health.lastDetailError = trim(error);
                health.addDetailReason(reason("DETAIL", error));
            }
            markDirty();
        }
        trace("DETAIL", key, success, traced);
    }

    public static void recordParse(String key, boolean success, long cost, String error) {
        if (skip(key)) return;
        Health traced;
        synchronized (SiteHealthStore.class) {
            Health health = traced = get(key);
            health.updatedAt = System.currentTimeMillis();
            health.lastParseCost = Math.max(0, cost);
            if (success) {
                health.parseSuccess++;
                health.lastParseSuccessAt = health.updatedAt;
            } else {
                health.parseFail++;
                health.lastParseFailAt = health.updatedAt;
                health.lastParseError = trim(error);
                health.addParseReason(reason("PARSE", error));
            }
            markDirty();
        }
        trace("PARSE", key, success, traced);
    }

    public static void recordPlayAttempt(String key) {
        if (skip(key)) return;
        Health traced;
        synchronized (SiteHealthStore.class) {
            Health health = traced = get(key);
            health.playAttempts++;
            health.updatedAt = System.currentTimeMillis();
            markDirty();
        }
        trace("PLAY_ATTEMPT", key, false, traced);
    }

    public static void recordPlay(String key, boolean success, String error) {
        if (skip(key)) return;
        Health traced;
        synchronized (SiteHealthStore.class) {
            Health health = traced = get(key);
            health.updatedAt = System.currentTimeMillis();
            if (success) {
                health.playSuccess++;
                health.lastPlaySuccessAt = health.updatedAt;
            } else {
                health.playFail++;
                health.lastPlayFailAt = health.updatedAt;
                health.lastPlayError = trim(error);
                health.addPlayReason(reason("PLAY", error));
            }
            markDirty();
        }
        trace("PLAY", key, success, traced);
    }

    /**
     * 阅读类源「能正常阅读」也算一次可用（记成播放成功）。
     *
     * <p>这类源本身不进视频播放器：正文由阅读器接管，首帧永远不会来，playSuccess 一直是 0；
     * 而失败在打分里是 ×5 权重（{@code Health.score()}），一次播放失败就能把分数压到 -20 以下，
     * 于是「明明能读」的源在站点列表里永远是红点、且永远不会自愈。
     *
     * <p>只按站名收口：站名含「小说」或「阅读」才记，视频/漫画/图文源的颜色判定与原来完全一致。
     * 取证点在「正文真的到手」的两处入口（原生阅读预览、书架阅读器首章）。
     */
    public static void recordSiteRead(String siteKey) {
        if (skip(siteKey)) return;
        if (!isReadSite(siteKey)) return;
        recordPlay(siteKey, true, "");
    }

    /**
     * 漫画源「能浏览漫画」也算一次可用（记成播放成功）。
     *
     * <p>漫画同样不进视频播放器：内容是一串图片地址，交给看图/漫画阅读器接管，首帧永远等不到。
     * 这里**不看站名**（漫画源叫什么都有），但证据只认「漫画阅读器真把这一话渲染出来了」——
     * 「图集地址到手」不算：地址后面挂着 {@code @js=} 解密脚本，解密失败就是一堆白图。
     */
    public static void recordComicRead(String siteKey) {
        if (skip(siteKey)) return;
        SpiderDebug.log("health", "漫画可读证据 key=%s", siteKey);
        recordPlay(siteKey, true, "");
    }

    /**
     * 站名里带「小说」「阅读」就按阅读类源看待。
     *
     * <p>两个名字都看：配置里的 {@code name} 与用户重命名后的 {@code displayName}，
     * 任一命中即算——只认一个的话，用户在站点列表里改过名字的源就漏掉了。
     */
    public static boolean isReadSite(String siteKey) {
        if (TextUtils.isEmpty(siteKey)) return false;
        Site site = VodConfig.get().getSite(siteKey);
        String raw = site.getName();
        String display = site.getDisplayName();
        boolean read = raw.contains("小说") || raw.contains("阅读")
                || display.contains("小说") || display.contains("阅读");
        SpiderDebug.log("health", "阅读类源判定 key=%s name=%s 显示名=%s 阅读=%b", siteKey, raw, display, read);
        return read;
    }

    private static void recordProtocol(String key, ProtocolStage stage, boolean success, int count, long cost, String error) {
        if (skip(key)) return;
        Health traced;
        synchronized (SiteHealthStore.class) {
            Health health = traced = get(key);
            health.updatedAt = System.currentTimeMillis();
            boolean home = stage == ProtocolStage.HOME;
            if (home) {
                health.lastHomeCost = Math.max(0, cost);
                health.lastHomeCount = Math.max(0, count);
                if (success) {
                    health.homeSuccess++;
                    health.lastHomeSuccessAt = health.updatedAt;
                    if (count <= 0) {
                        health.homeEmpty++;
                        health.lastHomeError = REASON_EMPTY_RESULT;
                        health.addHomeReason(REASON_EMPTY_RESULT);
                    }
                } else {
                    health.homeFail++;
                    health.lastHomeFailAt = health.updatedAt;
                    health.lastHomeError = trim(error);
                    health.addHomeReason(reason("HOME", error));
                }
            } else {
                health.lastCategoryCost = Math.max(0, cost);
                health.lastCategoryCount = Math.max(0, count);
                if (success) {
                    health.categorySuccess++;
                    health.lastCategorySuccessAt = health.updatedAt;
                    if (count <= 0) {
                        health.categoryEmpty++;
                        health.lastCategoryError = REASON_EMPTY_RESULT;
                        health.addCategoryReason(REASON_EMPTY_RESULT);
                    }
                } else {
                    health.categoryFail++;
                    health.lastCategoryFailAt = health.updatedAt;
                    health.lastCategoryError = trim(error);
                    health.addCategoryReason(reason("CATEGORY", error));
                }
            }
            markDirty();
        }
        trace(stage.name(), key, success, traced);
    }

    private enum ProtocolStage { HOME, CATEGORY }

    public static void sortSites(List<Site> sites) {
        if (!Setting.isSiteHealthSort()) return;
        if (sites == null || sites.size() < 2) return;
        sites.sort((a, b) -> Double.compare(score(b.getKey()), score(a.getKey())));
    }

    public static void sortVods(List<Vod> vods) {
        if (!Setting.isSiteHealthSort()) return;
        if (vods == null || vods.size() < 2) return;
        vods.sort(SiteHealthStore::compareVods);
    }

    public static int compareVods(Vod a, Vod b) {
        if (!Setting.isSiteHealthSort()) return 0;
        return Double.compare(score(b.getSiteKey()), score(a.getSiteKey()));
    }

    public static void clear() {
        synchronized (SiteHealthStore.class) {
            ensureLoaded();
            items.clear();
            dirty = false;
        }
        App.removeCallbacks(SAVE);
        Prefers.remove(KEY);
    }

    public static void clear(String siteKey) {
        if (skip(siteKey)) return;
        boolean changed;
        synchronized (SiteHealthStore.class) {
            ensureLoaded();
            changed = items.remove(key(siteKey)) != null;
            if (changed) dirty = true;
        }
        if (changed) flush();
    }

    public static Summary summary() {
        return report().summary;
    }

    public static Report report() {
        synchronized (SiteHealthStore.class) {
            ensureLoaded();
            String cid = String.valueOf(VodConfig.getCid());
            String prefix = cid + ":";
            Map<String, String> names = siteNames();
            List<Row> rows = new ArrayList<>();
            for (Map.Entry<String, Health> entry : items.entrySet()) {
                if (!entry.getKey().startsWith(prefix)) continue;
                Health health = entry.getValue();
                if (health == null || health.total() == 0) continue;
                String siteKey = entry.getKey().substring(prefix.length());
                rows.add(Row.from(siteKey, displayName(siteKey, names), health));
            }
            rows.sort((a, b) -> Long.compare(b.updatedAt, a.updatedAt));
            return new Report(cid, rows, AdBlockStatsStore.getStats());
        }
    }

    public static int getColor(Site site) {
        Status status = getStatus(site);
        // 只在「不是绿的」时候出诊断：站点列表逐项绑定会刷屏，绿点没有可查的东西。
        if (status != Status.GOOD && SpiderDebug.isEnabled()) {
            String key = site == null ? "" : site.getKey();
            Health health = TextUtils.isEmpty(key) ? null : find(key);
            SpiderDebug.log("health", "取色 site=%s status=%s %s", key, status, health == null ? "样本=无" : describe(key, health));
        }
        if (status == Status.GOOD) return COLOR_GOOD;
        if (status == Status.WARN) return COLOR_WARN;
        if (status == Status.BAD) return COLOR_BAD;
        return COLOR_UNKNOWN;
    }

    /** 每条健康记录落一条快照，用来回答「这个源为什么红/黄」——计数、分数、判据都摊开写。 */
    private static void trace(String stage, String key, boolean ok, Health health) {
        if (health == null || !SpiderDebug.isEnabled()) return;
        SpiderDebug.log("health", "记录 stage=%s key=%s ok=%b %s", stage, key, ok, describe(key, health));
    }

    private static String describe(String siteKey, Health health) {
        double adPenalty = calculateAdPenalty(siteKey);
        int success = health.homeSuccess + health.categorySuccess + health.searchSuccess + health.detailSuccess * 2 + health.playSuccess * 5;
        int fail = health.homeFail + health.categoryFail + health.searchFail + health.detailFail * 2 + health.playFail * 5;
        return String.format(Locale.ROOT,
                "score=%.2f adPenalty=%.2f status=%s 权重(成功=%d 失败=%d) home=%d/%d空%d 耗时%dms cat=%d/%d空%d 耗时%dms search=%d/%d(末次条数%d 耗时%dms) detail=%d/%d 耗时%dms parse=%d/%d 耗时%dms play=%d/%d 尝试%d homeErr=%s catErr=%s searchErr=%s detailErr=%s parseErr=%s playErr=%s",
                health.score() - adPenalty, adPenalty, health.status(adPenalty), success, fail,
                health.homeSuccess, health.homeFail, health.homeEmpty, health.lastHomeCost,
                health.categorySuccess, health.categoryFail, health.categoryEmpty, health.lastCategoryCost,
                health.searchSuccess, health.searchFail, health.lastSearchCount, health.lastSearchCost,
                health.detailSuccess, health.detailFail, health.lastDetailCost,
                health.parseSuccess, health.parseFail, health.lastParseCost,
                health.playSuccess, health.playFail, health.playAttempts,
                health.lastHomeError, health.lastCategoryError, health.lastSearchError,
                health.lastDetailError, health.lastParseError, health.lastPlayError);
    }

    public static void flush() {
        App.removeCallbacks(SAVE);
        Task.execute(SiteHealthStore::saveNow);
    }

    private static Status getStatus(Site site) {
        if (skip(site)) return Status.UNKNOWN;
        synchronized (SiteHealthStore.class) {
            Health health = find(site.getKey());
            return health == null ? Status.UNKNOWN : health.status(calculateAdPenalty(site.getKey()));
        }
    }

    private static double score(String key) {
        if (skip(key)) return 0;
        synchronized (SiteHealthStore.class) {
            Health health = find(key);
            if (health == null) return 0;
            double baseScore = health.score();
            return baseScore - calculateAdPenalty(key);
        }
    }

    private static double calculateAdPenalty(String siteKey) {
        long adBlocked = AdBlockStatsStore.getSiteBlockedCount(siteKey);
        if (adBlocked > 5) {
            // 广告多：扣 8-15 分（对数衰减）
            return 8 + Math.min(7, Math.log1p(adBlocked - 5) * 2);
        } else if (adBlocked > 0) {
            // 广告少：扣 2-8 分（线性）
            return 2 + adBlocked * 1.2;
        }
        return 0;
    }

    private static Health get(String siteKey) {
        ensureLoaded();
        String key = key(siteKey);
        Health health = items.get(key);
        if (health == null) items.put(key, health = new Health());
        return health;
    }

    private static Health find(String siteKey) {
        ensureLoaded();
        return items.get(key(siteKey));
    }

    private static String key(String siteKey) {
        return VodConfig.getCid() + ":" + siteKey;
    }

    private static Map<String, String> siteNames() {
        Map<String, String> names = new LinkedHashMap<>();
        for (Site site : VodConfig.get().getSites()) {
            if (site == null || TextUtils.isEmpty(site.getKey())) continue;
            names.put(site.getKey(), site.getDisplayName());
        }
        return names;
    }

    private static String displayName(String siteKey, Map<String, String> names) {
        String name = names.get(siteKey);
        return TextUtils.isEmpty(name) ? siteKey : name;
    }

    private static boolean skip(Site site) {
        return site == null || skip(site.getKey());
    }

    private static boolean skip(String key) {
        return TextUtils.isEmpty(key) || SiteApi.PUSH.equals(key);
    }

    private static void ensureLoaded() {
        if (loaded) return;
        loaded = true;
        try {
            Map<String, Health> restored = App.gson().fromJson(Prefers.getString(KEY), TYPE);
            if (restored != null) items.putAll(restored);
        } catch (Throwable ignored) {
        }
    }

    private static void markDirty() {
        dirty = true;
        App.post(SAVE, SAVE_DELAY);
    }

    private static void saveNow() {
        Map<String, Health> copy;
        synchronized (SiteHealthStore.class) {
            ensureLoaded();
            if (!dirty) return;
            prune();
            copy = new LinkedHashMap<>(items);
            dirty = false;
        }
        Prefers.put(KEY, App.gson().toJson(copy));
    }

    private static void prune() {
        long expire = System.currentTimeMillis() - RETAIN_MS;
        items.entrySet().removeIf(entry -> entry.getValue().updatedAt > 0 && entry.getValue().updatedAt < expire);
    }

    private static String trim(String text) {
        if (TextUtils.isEmpty(text)) return "";
        return text.length() <= 120 ? text : text.substring(0, 120);
    }

    private static String reason(String stage, String error) {
        if (TextUtils.isEmpty(error)) return stage + "_FAILED";
        String text = error.toLowerCase(Locale.ROOT);
        if (text.contains("empty") || text.contains("no result") || text.contains("not found") || text.contains("空")) return REASON_EMPTY_RESULT;
        if (text.contains("timeout") || text.contains("timed out") || text.contains("超时")) return "TIMEOUT";
        if (text.contains("403")) return "HTTP_403";
        if (text.contains("404")) return "HTTP_404";
        if (text.contains("429")) return "HTTP_429";
        if (text.contains("500") || text.contains("502") || text.contains("503") || text.contains("504")) return "HTTP_5XX";
        if (text.contains("connect") || text.contains("network") || text.contains("socket") || text.contains("refused") || text.contains("reset")) return "NETWORK";
        if (text.contains("parse") || text.contains("解析")) return "PARSE_FAILED";
        if (text.contains("vip") || text.contains("会员")) return "VIP_REQUIRED";
        if (text.contains("geo") || text.contains("region") || text.contains("地区")) return "GEO_BLOCKED";
        if (text.contains("drm") || text.contains("encrypted") || text.contains("加密")) return "DRM_OR_ENCRYPTED";
        if (text.contains("m3u8") || text.contains("manifest")) return "MANIFEST_FAILED";
        if (text.contains("codec") || text.contains("decoder") || text.contains("解码")) return "CODEC_UNSUPPORTED";
        if (text.contains("cors")) return "CORS_BLOCKED";
        return stage + "_FAILED";
    }

    public enum Status {GOOD, WARN, BAD, UNKNOWN}

    public static class Report {

        public final Summary summary;
        public final List<Row> rows;
        public final String cid;
        public final long adBlockedTotal;
        public final Map<String, Long> adBlockedBySite;
        public final Map<String, Long> adBlockedByRule;
        public final Map<String, Long> adBlockedByPipeline;

        private Report(String cid, List<Row> rows, com.fongmi.android.tv.bean.AdBlockStats adStats) {
            this.cid = cid;
            this.rows = Collections.unmodifiableList(rows);
            this.summary = Summary.from(rows);
            this.adBlockedTotal = adStats.getTotalBlocked();
            this.adBlockedBySite = Collections.unmodifiableMap(new LinkedHashMap<>(adStats.getSiteBlocked()));
            this.adBlockedByRule = Collections.unmodifiableMap(new LinkedHashMap<>(adStats.getRuleCounts()));
            this.adBlockedByPipeline = Collections.unmodifiableMap(new LinkedHashMap<>(adStats.getPipelineCounts()));
        }

        public boolean isEmpty() {
            return rows.isEmpty();
        }
    }

    public static class Summary {

        public final int siteCount;
        public final int sampleCount;
        public final int failureCount;
        public final int degradedCount;
        public final String topFailureReason;
        public final int topFailureCount;

        private Summary(int siteCount, int sampleCount, int failureCount, int degradedCount, String topFailureReason, int topFailureCount) {
            this.siteCount = siteCount;
            this.sampleCount = sampleCount;
            this.failureCount = failureCount;
            this.degradedCount = degradedCount;
            this.topFailureReason = topFailureReason;
            this.topFailureCount = topFailureCount;
        }

        private static Summary from(List<Row> rows) {
            int samples = 0;
            int failures = 0;
            int degraded = 0;
            Map<String, Integer> reasons = new LinkedHashMap<>();
            for (Row row : rows) {
                samples += row.sampleCount();
                failures += row.failureCount();
                if (row.status == Status.WARN || row.status == Status.BAD) degraded++;
                row.addReasonsTo(reasons);
            }
            String reason = topReason(reasons);
            return new Summary(rows.size(), samples, failures, degraded, reason, reasonCount(reasons, reason));
        }
    }

    public static class Row {

        public final String siteKey;
        public final String siteName;
        public final Status status;
        public final Stage home;
        public final Stage category;
        public final Stage search;
        public final Stage detail;
        public final Stage parse;
        public final Stage play;
        public final int playAttempts;
        public final long updatedAt;

        private Row(String siteKey, String siteName, Status status, Stage home, Stage category, Stage search, Stage detail, Stage parse, Stage play, int playAttempts, long updatedAt) {
            this.siteKey = siteKey;
            this.siteName = siteName;
            this.status = status;
            this.home = home;
            this.category = category;
            this.search = search;
            this.detail = detail;
            this.parse = parse;
            this.play = play;
            this.playAttempts = playAttempts;
            this.updatedAt = updatedAt;
        }

        private static Row from(String siteKey, String siteName, Health health) {
            double adPenalty = calculateAdPenalty(siteKey);
            return new Row(siteKey, siteName, health.status(adPenalty),
                    new Stage("HOME", Math.max(0, health.homeSuccess - health.homeEmpty), health.homeFail + health.homeEmpty, health.homeEmpty, health.lastHomeCost, health.lastHomeFailAt, health.lastHomeError, health.homeReasons),
                    new Stage("CATEGORY", Math.max(0, health.categorySuccess - health.categoryEmpty), health.categoryFail + health.categoryEmpty, health.categoryEmpty, health.lastCategoryCost, health.lastCategoryFailAt, health.lastCategoryError, health.categoryReasons),
                    new Stage("SEARCH", Math.max(0, health.searchSuccess - health.searchEmpty), health.searchFail + health.searchEmpty, health.searchEmpty, health.lastSearchCost, health.lastSearchFailAt, health.lastSearchError, health.searchReasons),
                    new Stage("DETAIL", health.detailSuccess, health.detailFail, 0, health.lastDetailCost, health.lastDetailFailAt, health.lastDetailError, health.detailReasons),
                    new Stage("PARSE", health.parseSuccess, health.parseFail, 0, health.lastParseCost, health.lastParseFailAt, health.lastParseError, health.parseReasons),
                    new Stage("PLAY", health.playSuccess, health.playFail, 0, 0, health.lastPlayFailAt, health.lastPlayError, health.playReasons),
                    health.playAttempts,
                    health.updatedAt);
        }

        public int sampleCount() {
            return home.sampleCount() + category.sampleCount() + search.sampleCount() + detail.sampleCount() + parse.sampleCount() + play.sampleCount();
        }

        public int failureCount() {
            return home.failureCount() + category.failureCount() + search.failureCount() + detail.failureCount() + parse.failureCount() + play.failureCount();
        }

        public String topFailureReason() {
            Map<String, Integer> reasons = new LinkedHashMap<>();
            addReasonsTo(reasons);
            return topReason(reasons);
        }

        public int topFailureCount() {
            Map<String, Integer> reasons = new LinkedHashMap<>();
            addReasonsTo(reasons);
            return reasonCount(reasons, topReason(reasons));
        }

        private void addReasonsTo(Map<String, Integer> reasons) {
            home.addReasonsTo(reasons);
            category.addReasonsTo(reasons);
            search.addReasonsTo(reasons);
            detail.addReasonsTo(reasons);
            parse.addReasonsTo(reasons);
            play.addReasonsTo(reasons);
        }
    }

    public static class Stage {

        public final String name;
        public final int success;
        public final int fail;
        public final int empty;
        public final long lastCost;
        public final long lastFailAt;
        public final String lastError;
        public final Map<String, Integer> reasons;

        private Stage(String name, int success, int fail, int empty, long lastCost, long lastFailAt, String lastError, Map<String, Integer> reasons) {
            this.name = name;
            this.success = success;
            this.fail = fail;
            this.empty = empty;
            this.lastCost = lastCost;
            this.lastFailAt = lastFailAt;
            this.lastError = TextUtils.isEmpty(lastError) ? "" : lastError;
            this.reasons = copyReasons(reasons);
        }

        public int sampleCount() {
            return success + fail;
        }

        public int failureCount() {
            return fail;
        }

        public int successRate() {
            int total = sampleCount();
            return total == 0 ? -1 : Math.round(success * 100f / total);
        }

        public String topReason() {
            return SiteHealthStore.topReason(reasons);
        }

        public int topReasonCount() {
            return reasonCount(reasons, topReason());
        }

        private void addReasonsTo(Map<String, Integer> target) {
            for (Map.Entry<String, Integer> entry : reasons.entrySet()) {
                target.merge(entry.getKey(), entry.getValue(), Integer::sum);
            }
        }
    }

    private static Map<String, Integer> copyReasons(Map<String, Integer> reasons) {
        if (reasons == null || reasons.isEmpty()) return Collections.emptyMap();
        return Collections.unmodifiableMap(new LinkedHashMap<>(reasons));
    }

    private static String topReason(Map<String, Integer> reasons) {
        String top = "";
        int count = 0;
        if (reasons == null) return top;
        for (Map.Entry<String, Integer> entry : reasons.entrySet()) {
            int value = entry.getValue() == null ? 0 : entry.getValue();
            if (value <= count) continue;
            top = entry.getKey();
            count = value;
        }
        return top;
    }

    private static int reasonCount(Map<String, Integer> reasons, String reason) {
        if (TextUtils.isEmpty(reason) || reasons == null) return 0;
        Integer count = reasons.get(reason);
        return count == null ? 0 : count;
    }

    public static class Health {

        private int homeSuccess;
        private int homeFail;
        private int homeEmpty;
        private int categorySuccess;
        private int categoryFail;
        private int categoryEmpty;
        private int searchSuccess;
        private int searchFail;
        private int searchEmpty;
        private int detailSuccess;
        private int detailFail;
        private int parseSuccess;
        private int parseFail;
        private int playSuccess;
        private int playFail;
        private int playAttempts;
        private int lastHomeCount;
        private int lastCategoryCount;
        private int lastSearchCount;
        private long lastHomeCost;
        private long lastCategoryCost;
        private long lastSearchCost;
        private long lastDetailCost;
        private long lastParseCost;
        private long lastHomeSuccessAt;
        private long lastHomeFailAt;
        private long lastCategorySuccessAt;
        private long lastCategoryFailAt;
        private long lastSearchSuccessAt;
        private long lastSearchFailAt;
        private long lastDetailSuccessAt;
        private long lastDetailFailAt;
        private long lastParseSuccessAt;
        private long lastParseFailAt;
        private long lastPlaySuccessAt;
        private long lastPlayFailAt;
        private long updatedAt;
        private String lastHomeError;
        private String lastCategoryError;
        private String lastSearchError;
        private String lastDetailError;
        private String lastParseError;
        private String lastPlayError;
        private Map<String, Integer> homeReasons;
        private Map<String, Integer> categoryReasons;
        private Map<String, Integer> searchReasons;
        private Map<String, Integer> detailReasons;
        private Map<String, Integer> parseReasons;
        private Map<String, Integer> playReasons;

        private int total() {
            return homeSuccess + homeFail + categorySuccess + categoryFail + searchSuccess + searchFail + detailSuccess + detailFail + parseSuccess + parseFail + playSuccess + playFail;
        }

        private Status status() {
            return status(0);
        }

        private Status status(double adPenalty) {
            if (total() == 0) return Status.UNKNOWN;
            double score = score() - adPenalty;
            if (lastPlayFailAt > lastPlaySuccessAt && playFail >= 3 && score < 0) return Status.BAD;
            if (score >= 20 || lastPlaySuccessAt >= lastPlayFailAt && playSuccess > 0) return Status.GOOD;
            if (score <= -20) return Status.BAD;
            return Status.WARN;
        }

        private double score() {
            int success = homeSuccess + categorySuccess + searchSuccess + detailSuccess * 2 + playSuccess * 5;
            int fail = homeFail + categoryFail + searchFail + detailFail * 2 + playFail * 5;
            if (success + fail == 0) return 0;
            double score = 60.0 * (success - fail) / (success + fail + 4.0);
            score += Math.min(lastSearchCount, 20) * 1.2;
            score -= Math.min(lastSearchCost, TimeUnit.SECONDS.toMillis(8)) / 1000.0;
            score -= Math.min(lastDetailCost, TimeUnit.SECONDS.toMillis(8)) / 1500.0;
            if (lastPlaySuccessAt > lastPlayFailAt) score += 18;
            if (lastPlayFailAt > lastPlaySuccessAt) score -= 18;
            return score;
        }

        private void addHomeReason(String reason) {
            homeReasons = addReason(homeReasons, reason);
        }

        private void addCategoryReason(String reason) {
            categoryReasons = addReason(categoryReasons, reason);
        }

        private void addSearchReason(String reason) {
            searchReasons = addReason(searchReasons, reason);
        }

        private void addDetailReason(String reason) {
            detailReasons = addReason(detailReasons, reason);
        }

        private void addParseReason(String reason) {
            parseReasons = addReason(parseReasons, reason);
        }

        private void addPlayReason(String reason) {
            playReasons = addReason(playReasons, reason);
        }

        private Map<String, Integer> addReason(Map<String, Integer> reasons, String reason) {
            if (TextUtils.isEmpty(reason)) return reasons;
            if (reasons == null) reasons = new LinkedHashMap<>();
            reasons.merge(reason, 1, Integer::sum);
            return reasons;
        }
    }
}
