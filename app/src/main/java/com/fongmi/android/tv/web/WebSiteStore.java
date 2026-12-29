package com.fongmi.android.tv.web;

import android.text.TextUtils;

import com.fongmi.android.tv.bean.Site;
import com.github.catvod.crawler.SpiderDebug;
import com.github.catvod.utils.Json;
import com.github.catvod.utils.Path;
import com.google.gson.JsonObject;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 「网址站」仓储层（main 源集，手机/电视共用）：用户在选站界面填一个名称 + 一个网址，
 * 就得到一条整站交给 WebHome 加载的站点。
 *
 * <p>目录约定：<pre>
 * tvbox/web-sites/&lt;id&gt;.json   一条站点，字段 key/name/url/adblock/sniffer
 * </pre>
 *
 * <p>为什么不塞进 {@code sites-json}：那个目录的每个文件都会按 XBPQ 解析（要有 jar 与
 * {@code csp_XBPQ} 接口），网址站放进去必然建不成。这里只读自己的字段，坏文件只丢它自己。
 *
 * <p>站点名对用户显示为「名称 | web」，与 {@code | PQ / | JS / | PY} 同一套后缀习惯；
 * 文件里存的是用户填的原始名称，改名不会把后缀一起存进去。
 */
public final class WebSiteStore {

    private static final String TAG = "web-site";
    private static final String DIR = "web-sites";
    private static final String KEY_PREFIX = "WEB_";
    public static final String NAME_SUFFIX = " | web";

    /** key → 该站点文件里的开关，避免每次判定都读盘；写盘时同步更新。 */
    private static final Map<String, JsonObject> RECORDS = new ConcurrentHashMap<>();

    /**
     * 当前 WebHome 正在加载的站点。广告拦截、扩展注入、原生嗅探三处都要按「这个站自己的开关」
     * 判定，而它们都拿不到站点对象，只能由加载方在这里登记一次。
     */
    private static volatile Site activeSite;

    private WebSiteStore() {
    }

    public static File root() {
        return new File(Path.root(), "tvbox/" + DIR);
    }

    /** 是不是网址站：只按 key 前缀判断，不依赖任何可被站点配置改写的字段。 */
    public static boolean isWebKey(String key) {
        return !TextUtils.isEmpty(key) && key.startsWith(KEY_PREFIX);
    }

    public static boolean isWebSite(Site site) {
        return site != null && isWebKey(site.getKey());
    }

    /**
     * 扫描目录，构建站点列表。坏文件只丢它自己（留一条日志），不让整批归零。
     * 名称重复不管：每个站点是独立文件，用户自己建两条同名也应当各自存在。
     */
    public static List<Site> sites() {
        List<Site> result = new ArrayList<>();
        File dir = root();
        if (!dir.exists() && !dir.mkdirs()) return result;
        File[] files = dir.listFiles((d, name) -> name != null && name.endsWith(".json"));
        if (files == null) return result;
        Arrays.sort(files, Comparator.comparing(File::getName));
        for (File file : files) {
            try {
                JsonObject object = read(file);
                Site site = build(file, object);
                if (site == null) continue;
                RECORDS.put(site.getKey(), object);
                result.add(site);
            } catch (Throwable e) {
                SpiderDebug.log(TAG, "skip file=%s msg=%s", file.getName(), String.valueOf(e.getMessage()));
            }
        }
        return result;
    }

    /** 建站：写盘并返回站点；名称或网址为空时不写。 */
    public static Site add(String name, String url) {
        String cleanName = TextUtils.isEmpty(name) ? "" : name.trim();
        String cleanUrl = normalizeUrl(url);
        if (TextUtils.isEmpty(cleanName) || TextUtils.isEmpty(cleanUrl)) return null;
        Site site = null;
        for (int i = 0; i < 20 && site == null; i++) {
            String id = id();
            File file = new File(root(), id + ".json");
            if (file.exists()) continue;
            JsonObject object = new JsonObject();
            object.addProperty("key", KEY_PREFIX + id);
            object.addProperty("name", cleanName);
            object.addProperty("url", cleanUrl);
            // 网址站自带一份脚本开关，默认都开；它只作用于这一个站，不动全局设置，之后可手动禁用。
            object.addProperty("adblock", true);
            object.addProperty("sniffer", true);
            if (!write(file, object)) return null;
            site = build(file, object);
            if (site != null) RECORDS.put(site.getKey(), object);
        }
        return site;
    }

    /** 改名/改网址（编辑已有站点用）。 */
    public static boolean update(String key, String name, String url) {
        JsonObject object = record(key);
        if (object == null) return false;
        String cleanName = TextUtils.isEmpty(name) ? "" : name.trim();
        String cleanUrl = normalizeUrl(url);
        if (TextUtils.isEmpty(cleanName) || TextUtils.isEmpty(cleanUrl)) return false;
        object.addProperty("name", cleanName);
        object.addProperty("url", cleanUrl);
        if (!write(fileOf(key), object)) return false;
        RECORDS.put(key, object);
        return true;
    }

    /** 这个站的广告过滤/嗅探开关（写盘 + 更新缓存）。 */
    public static boolean setFlags(String key, boolean adblock, boolean sniffer) {
        JsonObject object = record(key);
        if (object == null) return false;
        object.addProperty("adblock", adblock);
        object.addProperty("sniffer", sniffer);
        if (!write(fileOf(key), object)) return false;
        RECORDS.put(key, object);
        return true;
    }

    public static boolean adblock(String key, boolean fallback) {
        return flag(key, "adblock", fallback);
    }

    public static boolean sniffer(String key, boolean fallback) {
        return flag(key, "sniffer", fallback);
    }

    /**
     * 该站点生效的脚本开关：网址站用它自己文件里的值（默认开），其它站点/没有站点一律用全局设置。
     *
     * <p>判据只用 key 前缀与文件内容，不看站点名、不看是否当前首页——同一份判定在选站、
     * 广告拦截、嗅探三处共用，避免出现「建站说开了、实际没开」的两套真相。
     */
    public static boolean adblockFor(Site site, boolean fallback) {
        return isWebSite(site) ? adblock(site.getKey(), fallback) : fallback;
    }

    public static boolean snifferFor(Site site, boolean fallback) {
        return isWebSite(site) ? sniffer(site.getKey(), fallback) : fallback;
    }

    /** WebHome 开始/停止加载某个站点时登记，传 null 表示回到没有站点上下文。 */
    public static void setActive(Site site) {
        activeSite = site;
    }

    /** 当前站点生效的广告过滤开关（非网址站就是用全局设置）。 */
    public static boolean activeAdblock(boolean fallback) {
        return adblockFor(activeSite, fallback);
    }

    /** 当前站点生效的嗅探开关（非网址站就是用全局设置）。 */
    public static boolean activeSniffer(boolean fallback) {
        return snifferFor(activeSite, fallback);
    }

    public static boolean delete(String key) {
        if (!isWebKey(key)) return false;
        RECORDS.remove(key);
        File file = fileOf(key);
        return !file.exists() || file.delete();
    }

    /** 站点名：文件里存原始名称，展示时补上「 | web」。 */
    public static String displayName(String name) {
        return (TextUtils.isEmpty(name) ? "" : name.trim()) + NAME_SUFFIX;
    }

    private static boolean flag(String key, String name, boolean fallback) {
        JsonObject object = record(key);
        if (object == null || !object.has(name)) return fallback;
        try {
            return object.get(name).getAsBoolean();
        } catch (Throwable e) {
            return fallback;
        }
    }

    private static JsonObject record(String key) {
        if (!isWebKey(key)) return null;
        JsonObject cached = RECORDS.get(key);
        if (cached != null) return cached;
        File file = fileOf(key);
        if (!file.exists()) return null;
        try {
            JsonObject object = read(file);
            RECORDS.put(key, object);
            return object;
        } catch (Throwable e) {
            return null;
        }
    }

    private static Site build(File file, JsonObject object) {
        String key = Json.safeString(object, "key");
        if (TextUtils.isEmpty(key)) key = KEY_PREFIX + fileName(file);
        String url = normalizeUrl(Json.safeString(object, "url"));
        if (TextUtils.isEmpty(url)) return null;
        String name = Json.safeString(object, "name");
        if (TextUtils.isEmpty(name)) name = fileName(file);
        Site site = Site.get(key, displayName(name));
        site.setType(3);
        site.setHomePage(url);
        // 同时记下抽取 api：网页与原生列表是同一个站点的两种呈现，进站先看网页，
        // 抽成就切原生列表（宿主侧 promote），抽不成留在网页 —— api 只是让 homeContent 有路可走。
        site.setApi(WebExtractSpider.apiOf(url));
        return site;
    }

    private static String fileName(File file) {
        String name = file.getName();
        return name.endsWith(".json") ? name.substring(0, name.length() - 5) : name;
    }

    private static File fileOf(String key) {
        String id = isWebKey(key) ? key.substring(KEY_PREFIX.length()) : key;
        return new File(root(), id + ".json");
    }

    private static String id() {
        return Long.toString(System.currentTimeMillis(), 36);
    }

    /** 只接受 http/https 的绝对地址：clan://、file:// 之类交给别的入口，网址站不给开。 */
    public static String normalizeUrl(String url) {
        String value = TextUtils.isEmpty(url) ? "" : url.trim();
        if (value.isEmpty()) return "";
        String lower = value.toLowerCase(java.util.Locale.ROOT);
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) return "";
        return value;
    }

    private static JsonObject read(File file) throws Exception {
        String text = new String(java.nio.file.Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
        JsonObject object = com.fongmi.android.tv.App.gson().fromJson(text, JsonObject.class);
        return object == null ? new JsonObject() : object;
    }

    private static boolean write(File file, JsonObject object) {
        try {
            File dir = root();
            if (!dir.exists() && !dir.mkdirs()) return false;
            java.nio.file.Files.write(file.toPath(), object.toString().getBytes(StandardCharsets.UTF_8));
            return true;
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "write fail file=%s msg=%s", file.getName(), String.valueOf(e.getMessage()));
            return false;
        }
    }
}
