package com.fongmi.android.tv.web;

import android.text.TextUtils;

import com.fongmi.android.tv.plugin.hiker.HikerSpider;
import com.github.catvod.crawler.Spider;
import com.github.catvod.crawler.SpiderDebug;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.URLDecoder;
import java.net.URLEncoder;
import java.util.HashMap;
import java.util.List;

/**
 * 网址站的数据入口（main 源集，手机/电视共用）：api 仍是 {@code webhome://extract?url=…}，
 * 站点身份、网页/列表两态切换、回退入口都不变 —— 变的只是「原生数据从哪来」。
 *
 * <p>上一版是自研 JS 抽取（在 WebView 里跑 fm-extract.js 再翻译成原生数据），那套要把 XBPQ
 * 五段（分类/列表/详情/线路/播放列表）的过滤规则自己抄一遍，效果很难对齐。现在整站交给随包的
 * XBPQ.jar：{@link XbpqBridge} 用「主页url:<网址>」当 ext 建一个 {@code csp_XBPQ} 实例，
 * 这里只做转发，XBPQ 返回什么就是什么，宿主按标准 spider 数据渲染。
 *
 * <p>取不到数据时的退路，都与海阔源同一条线路名：
 * <ul>
 *   <li>首页/分类列表为空 —— 返回空串，宿主判「没抽成」就不切原生列表，网页留在原处；</li>
 *   <li>详情页没有剧集 —— 给一条退化线路「正片$这张页面地址」，起播时交给 WebView 开这一页、
 *       等原生嗅探交出媒体直链，用户仍然看得见网页；</li>
 *   <li>XBPQ 播放接口给不出地址 —— 同样退回网页播放。</li>
 * </ul>
 */
public class WebExtractSpider extends Spider {

    private static final String TAG = "WebExtract";
    /** 网址站/WebHome 站点用这个 api；其余 api 形态一概不接。 */
    public static final String API = "webhome://extract";

    private final String key;
    private final String homeUrl;

    public WebExtractSpider(String key, String api) {
        this.key = key;
        this.homeUrl = resolveHomeUrl(api);
    }

    public static boolean matches(String api) {
        return api != null && api.startsWith(API);
    }

    /** api 允许带首页地址：{@code webhome://extract?url=<站点首页>}。 */
    private static String resolveHomeUrl(String api) {
        if (api == null) return "";
        int at = api.indexOf("?url=");
        if (at < 0) return "";
        try {
            return URLDecoder.decode(api.substring(at + 5), "UTF-8");
        } catch (Throwable e) {
            return api.substring(at + 5);
        }
    }

    public static String apiOf(String homeUrl) {
        if (TextUtils.isEmpty(homeUrl)) return API;
        try {
            return API + "?url=" + URLEncoder.encode(homeUrl, "UTF-8");
        } catch (Throwable e) {
            return API;
        }
    }

    private String home() {
        return TextUtils.isEmpty(homeUrl) ? WebHomeExtractSession.currentUrl() : homeUrl;
    }

    @Override
    public String homeContent(boolean filter) throws Exception {
        return XbpqBridge.home(key, home(), filter);
    }

    /**
     * 试一次这个站的首页：取到至少一条就算抽成。
     *
     * <p>判据只认「有没有 list」——XBPQ 自己已经按五段规则过滤过一轮，宿主再叠一层条目数/带图率
     * 只会把能用的站误杀成网页态。取不到（空串或异常）就是没抽成，宿主把网页留在原处。
     */
    public static boolean probe(com.fongmi.android.tv.bean.Site site) {
        if (site == null || !matches(site.getApi())) return false;
        try {
            Spider spider = com.fongmi.android.tv.api.loader.BaseLoader.get().getSpider(site.getKey(), site.getApi(), site.getExt(), site.getJar());
            if (!(spider instanceof WebExtractSpider)) return false;
            WebExtractSpider self = (WebExtractSpider) spider;
            // 这张首页 WebView 已经取过、也渲染好了：把源码预置进 XBPQ 的源码缓存，
            // 它解析时直接命中，不再对同一地址发第二次请求。抓不到（页面没就绪）就让 XBPQ 自己去请求。
            String page = WebHomeExtractSession.captureHtml(self.home(), 3000);
            if (TextUtils.isEmpty(page)) {
                SpiderDebug.log(TAG, "probe html=none key=%s（XBPQ 自己请求首页）", self.key);
            } else {
                XbpqBridge.cache(self.key, self.home(), page);
            }
            return hasList(self.homeContent(false));
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "probe fail key=%s err=%s:%s", site.getKey(), e.getClass().getSimpleName(), String.valueOf(e.getMessage()));
            return false;
        }
    }

    private static boolean hasList(String json) {
        if (TextUtils.isEmpty(json)) return false;
        try {
            JSONObject object = new JSONObject(json);
            JSONArray list = object.optJSONArray("list");
            return list != null && list.length() > 0;
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "probe json bad: %s", e.getMessage());
            return false;
        }
    }

    @Override
    public String categoryContent(String tid, String pg, boolean filter, HashMap<String, String> extend) throws Exception {
        return XbpqBridge.category(key, home(), tid, pg, filter, extend);
    }

    @Override
    public String detailContent(List<String> ids) throws Exception {
        if (ids == null || ids.isEmpty()) return "";
        String url = ids.get(0);
        if (TextUtils.isEmpty(url)) return "";
        String json = XbpqBridge.detail(key, home(), ids);
        // 有剧集才算取到：XBPQ 有时能给出这部剧的标题海报、但线路列表是空的，那种半成品
        // 交上去就是一张点不动的详情页，不如直接退回网页播
        if (hasLines(json)) return json;
        // XBPQ 没给出这一页：这张详情页本身就是唯一一集，交给网页播放，用户不至于被堵在死路上
        SpiderDebug.log(TAG, "详情退回网页播 url=%s", url);
        return fallbackDetail(url);
    }

    private static boolean hasLines(String json) {
        if (TextUtils.isEmpty(json)) return false;
        try {
            JSONObject object = new JSONObject(json);
            JSONArray list = object.optJSONArray("list");
            if (list == null || list.length() == 0) return false;
            JSONObject vod = list.optJSONObject(0);
            String urls = vod == null ? "" : vod.optString("vod_play_url");
            return !TextUtils.isEmpty(urls.trim());
        } catch (Throwable e) {
            return false;
        }
    }

    private static String fallbackDetail(String url) throws Exception {
        JSONObject vod = new JSONObject();
        vod.put("vod_id", url);
        vod.put("vod_name", url);
        vod.put("vod_pic", "");
        vod.put("vod_content", "");
        vod.put("vod_play_from", HikerSpider.WEB_FALLBACK_LINE);
        vod.put("vod_play_url", "正片$" + url.replace("#", "%23"));
        JSONArray list = new JSONArray();
        list.put(vod);
        JSONObject result = new JSONObject();
        result.put("list", list);
        return result.toString();
    }

    /**
     * 起播：先按 XBPQ 给的剧集 id 取地址；XBPQ 给不出（或这条就是退化线路）就开 WebView
     * 打开这一页、等原生嗅探交出媒体直链。两条路都取不到才返回空，界面按失败处理。
     */
    @Override
    public String playerContent(String flag, String id, List<String> vipFlags) throws Exception {
        if (TextUtils.isEmpty(id)) return "";
        if (!HikerSpider.WEB_FALLBACK_LINE.equals(flag)) {
            String json = XbpqBridge.player(key, home(), flag, id, vipFlags);
            if (!TextUtils.isEmpty(json)) return json;
        }
        return webMedia(id);
    }

    private static String webMedia(String url) throws Exception {
        String media = WebHomeExtractSession.resolveMedia(url, 20000);
        if (TextUtils.isEmpty(media)) {
            SpiderDebug.log(TAG, "起播没等到媒体 id=%s", url);
            return "";
        }
        JSONObject payload = new JSONObject(media);
        JSONObject result = new JSONObject();
        result.put("parse", 0);
        result.put("url", payload.optString("url"));
        JSONObject header = payload.optJSONObject("header");
        result.put("header", header == null ? new JSONObject() : header);
        return result.toString();
    }

    @Override
    public String searchContent(String key, boolean quick) throws Exception {
        return XbpqBridge.search(this.key, home(), key, quick);
    }
}
