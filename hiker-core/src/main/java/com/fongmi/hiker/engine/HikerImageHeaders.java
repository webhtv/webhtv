package com.fongmi.hiker.engine;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 海阔图片请求头表（进程内、按地址索引）。
 *
 * <p>规则把防盗链需求写在图片地址末尾（{@code …/a.jpg@Referer=}、{@code …/a.jpg@Referer=https://x/}、
 * {@code …/a.jpg@User-Agent=…}）。海阔取图时剥掉这段再按值补请求头，宿主也必须按同一条路走：
 * 剥后缀的地方（{@code HikerSpider.cleanPicUrl}）把值登记进来，真正发请求的地方
 * （原生 {@code ImgUtil}、视图 {@code HikerViewActivity.fetch}）按键查回来。
 *
 * <p>这里<b>区分「没登记」和「登记为空」</b>：海阔对 {@code @Referer=}（值为空）的做法是不发 Referer 头，
 * 而不是发一个别的地址。像岛这种图站只放行「无 Referer」的请求，宿主曾经自作主张补图片自身 host，
 * 结果一律被拒——所以查表必须能区分这两种情况：{@code null} 表示没登记，{@code ""} 表示明确要求空。
 *
 * <p>表只由 hiker 侧写入，别的站点/插件不会命中，天然隔离。
 */
public final class HikerImageHeaders {

    /** 表只保留最近若干张图：翻页滚动会不断产生新地址，无上限会一直涨。 */
    private static final int MAX = 1024;

    private static final Map<String, String> REFERERS = new LinkedHashMap<String, String>(64, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, String> eldest) {
            return size() > MAX;
        }
    };

    private static final Map<String, String> USER_AGENTS = new LinkedHashMap<String, String>(64, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, String> eldest) {
            return size() > MAX;
        }
    };

    private HikerImageHeaders() {
    }

    /** 登记 Referer：{@code null} 忽略；空串表示「明确要求不带 Referer」。 */
    public static void rememberReferer(String url, String referer) {
        if (url == null || url.isEmpty() || referer == null) return;
        synchronized (REFERERS) {
            REFERERS.put(url, referer.trim());
        }
    }

    public static void rememberUserAgent(String url, String userAgent) {
        if (url == null || url.isEmpty() || userAgent == null) return;
        synchronized (USER_AGENTS) {
            USER_AGENTS.put(url, userAgent.trim());
        }
    }

    /** {@code null} = 这张图没登记过 Referer；{@code ""} = 登记为不带 Referer。 */
    public static String referer(String url) {
        if (url == null || url.isEmpty()) return null;
        synchronized (REFERERS) {
            return REFERERS.get(url);
        }
    }

    public static String userAgent(String url) {
        if (url == null || url.isEmpty()) return null;
        synchronized (USER_AGENTS) {
            return USER_AGENTS.get(url);
        }
    }

    /** 表里的地址是干净地址；带后缀的原样查一次，省得调用方自己剥。 */
    public static String refererOfRaw(String raw) {
        return referer(clean(raw));
    }

    private static String clean(String raw) {
        if (raw == null) return "";
        int cut = raw.indexOf('@');
        return cut < 0 ? raw : raw.substring(0, cut);
    }
}
