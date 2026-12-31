package com.fongmi.android.tv.server.webplayer;

import com.fongmi.android.tv.server.LanAccess;

import android.text.TextUtils;

import androidx.annotation.NonNull;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.plugin.hiker.HikerPicCache;
import com.fongmi.android.tv.utils.HikerImageBytes;
import com.fongmi.android.tv.utils.HikerImageLoader;
import com.fongmi.android.tv.utils.HikerImageModel;
import com.fongmi.android.tv.api.config.VodConfig;
import com.fongmi.android.tv.api.config.VodSiteCatalog;
import com.fongmi.android.tv.bean.Site;
import com.fongmi.android.tv.server.Nano;
import com.fongmi.android.tv.server.Server;
import com.fongmi.android.tv.share.SmbShareController;
import com.fongmi.android.tv.smb.SmbClient;
import com.fongmi.android.tv.smb.SmbCredentialStore;
import com.fongmi.android.tv.server.impl.Process;
import com.fongmi.android.tv.web.HeaderPolicy;
import com.fongmi.android.tv.web.MediaKeywordFilter;
import com.fongmi.android.tv.web.WebHomeHiddenResolver;
import com.fongmi.android.tv.web.WebHomeLanding;
import com.github.catvod.crawler.SpiderDebug;
import com.github.catvod.net.OkHttp;
import com.github.catvod.utils.Asset;
import com.github.catvod.utils.Json;
import com.github.catvod.utils.Prefers;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import fi.iki.elonen.NanoHTTPD;
import fi.iki.elonen.NanoHTTPD.IHTTPSession;
import fi.iki.elonen.NanoHTTPD.Response;
import okhttp3.HttpUrl;
import okhttp3.Request;
import okhttp3.ResponseBody;

/**
 * 网播服务：给局域网内的浏览器提供页面、数据接口和媒体流。
 * <p>
 * 三层结构：
 * 1. 页面与静态资源：/webplayer、/webplayer/assets/*
 * 2. 数据接口：/webplayer/api?ac=...，转发到本机 /vod/api（复用现有 T4 网关，不重复实现站点解析）
 * 3. 媒体流：/webplayer/stream?u=<url>&h=<headers json>，带 Range 透传；
 *    HLS 播放列表在这里重写所有 URI（含 EXT-X-KEY / EXT-X-MAP），保证 key 也走本机代理。
 * 4. 加密源：/webplayer/cenc?u=&h=&key=，CENC clearkey 由服务端按样本解密（见 CencStreamer）。
 * <p>
 * 鉴权：页面首次访问必须带 ?k=<令牌>，校验通过后下发 HttpOnly Cookie（Path=/webplayer），
 * 之后的页面资源、接口、媒体流都靠这枚 Cookie 自动携带——浏览器对 <video>/hls.js 的发包
 * 没法自定义请求头，用 Cookie 是唯一可靠的方式。
 * <p>
 * 为什么不用 M3u8 的重写结果：那边固定拼 http://127.0.0.1:9978/m3u8，浏览器在别的机器上
 * 访问不到 127.0.0.1，且端口不是 9978 时直接错。这里自己拼 /webplayer/stream，用相对路径，
 * 主机与端口跟随浏览器当前访问地址。
 */
public class WebPlayerApi implements Process {

    public static final String PATH = "/webplayer";
    private static final String TAG = "webplayer";
    private static final String COOKIE = "wp";
    private static final String STREAM = PATH + "/stream";
    private static final String CENC = PATH + "/cenc";
    private static final String API = PATH + "/api";
    /** 手机端 WebHome 推送过来的播放包：长轮询取最新一条。 */
    private static final String PLAY = PATH + "/play";
    /** 播放包里只有剧集页链接时，由手机端 WebView 现场解析成媒体直链。 */
    private static final String EPISODE = PATH + "/episode";
    /** WebHome 站点：手机端加载并过滤网页，返回临时 HTML 链接。 */
    private static final String HOME = PATH + "/home";
    /** WebHome 前端按钮：只对用户当前页面做一次内置嗅探，不再逐页代理。 */
    private static final String SNIFF = PATH + "/sniff";
    /** WebHome 前端“剧集”按钮：只用上一版 HTML 剧集提取，不解析媒体。 */
    /** 同一站点只探一次网关 cookie，避免每个页面都去抓根路径。 */
    private static final java.util.Set<String> GATEWAY_SEEDED = java.util.concurrent.ConcurrentHashMap.newKeySet();

    private static final String EPISODES = PATH + "/episodes";
    /** 临时 HTML 页面本身，使用随机 pageId 作为能力凭证，不依赖浏览器 Cookie。 */
    private static final String HOME_VIEW = PATH + "/home/view";
    /** 同源导航代理：用 pageId 做能力凭证，按目标同站 URL 现场抓原始 HTML 再注入桥。 */
    private static final String HOME_PAGE = PATH + "/home/page";
    private static final String ASSETS = PATH + "/assets/";
    private static final String PROBE = PATH + "/probe";
    private static final String HANDOFF = PATH + "/playlist.m3u";
    private static final String FILE = PATH + "/file";
    /** SMB 文件改由网页端自己出流，和 /file 走同一套 Range 与 MIME，不再绕独立代理端口。 */
    private static final String SMBFILE = PATH + "/smbfile";
    /** 直播转封装：http 包 RTP 的地址由手机端重封装成 TS 再给浏览器。 */
    private static final String LIVE = PATH + "/live";
    /** 直播通路选择：后端探测后直接告诉前端该用直通代理还是转封装。 */
    private static final String LIVELINK = PATH + "/livelink";
    /** 前端诊断日志：浏览器控制台用户看不到，转发到 App 日志里才拿得到。 */
    private static final String LOG = PATH + "/log";
    /** 网页端的海阔视图：手机端那套 hiker-view 页面直接跑在浏览器里。 */
    private static final String HIKER = PATH + "/hiker";
    private static final String HIKER_VIEW = PATH + "/hikerview/";
    /** 海阔视图的封面代取：浏览器直连防盗链图床一律空白，和手机端一样由本机补 UA/Referer 再给图。 */
    private static final String HIKER_PIC = PATH + "/hikerpic";
    /** 图集下发时先预取首屏这么多张（漫画图集一张就要取图+解密一次，第一眼不该是黑的）。 */
    private static final int HIKER_PIC_PREFETCH = 6;
    /** 网页端历史/收藏：存手机端，按令牌隔离，换浏览器或换访问 IP 不会丢。 */
    private static final String LIBRARY = PATH + "/library";
    /** 网页端书架：列 App 书架里的书，并按章取正文/图片（站源书现场调 playerContent）。 */
    private static final String BOOKS = PATH + "/books";
    private static final String BOOK = PATH + "/book";
    /** 网页端阅读页的「章内滚动位置」：按令牌 + 书 id 存，回到同一章时从原位置接着读。 */
    private static final String PROGRESS = PATH + "/progress";
    /** 前端入口能力位：书架空 / SMB 离线时前端把按钮藏掉，而不是让人点了报错。 */
    private static final String FEATURES = PATH + "/features";
    /** 网页端直接浏览站源时，按「站点 + 剧集地址」解析一条阅读内容（小说正文 / 漫画图片）。 */
    private static final String READ = PATH + "/read";
    /** 令牌分区偏好里存网页端阅读进度的键（不进 STORE_KEYS，避免被通用 store 接口覆盖）。 */
    private static final String READER_PROGRESS = "reader_progress";
    /** 网页端设置/站点/倍速等：同样按令牌隔离。 */
    private static final String STORE = PATH + "/store";
    private static final String STORE_PREF = "webplayer_store_";
    private static final String LEGACY_LIBRARY_PREF = "webplayer_library";
    private static final String[] STORE_KEYS = {"settings", "site", "speed", "handoff", "configKey", "configName"};
    /** 探测结果按 URL 缓存 3 分钟，避免每次起播都去读上游头部。 */
    private static final long PROBE_TTL = 3 * 60 * 1000L;
    private static final java.util.Map<String, Object[]> PROBE_CACHE = new java.util.concurrent.ConcurrentHashMap<>();
    private static final Pattern URI_ATTR = Pattern.compile("URI=\"([^\"]+)\"");
    private static final Pattern RANGE = Pattern.compile("bytes=(\\d+)-(\\d*)");
    private static final String MOBILE_UA = "Mozilla/5.0 (Linux; Android 14; Pixel 7) AppleWebKit/537.36 "
            + "(KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36";
    private static final String MIME_M3U8 = "application/vnd.apple.mpegurl; charset=utf-8";
    /** 当前请求使用的令牌；生成播放链接和写 Cookie 时都沿用它，避免多令牌时串到别的身份。 */
    private static final ThreadLocal<String> REQUEST_TOKEN = new ThreadLocal<>();

    @Override
    public boolean isRequest(IHTTPSession session, String url) {
        return PATH.equals(url) || url.startsWith(PATH + "/");
    }

    @Override
    public Response doResponse(IHTTPSession session, String url, Map<String, String> files) {
        try {
            // 开关关掉时整条路径都不服务：端口是全局共用的，不能为了关网播去停端口，
            // 所以在入口处拦一道，外部浏览器看到的是明确的"未开启"提示而不是白屏。
            if (!WebPlayerState.isEnabled()) {
                SpiderDebug.log(TAG, "disabled: %s", url);
                return disabled();
            }
            // 浏览器对同一地址会先发 HEAD 探活再发 GET。HEAD 只应有响应头，
            // 不能进入 /home、/sniff 这类重处理器：它们内部的抓页锁会被 HEAD 占住，
            // 紧随其后的 GET 拿到 null，前端看到的就是“加载失败”。
            if ("HEAD".equalsIgnoreCase(session.getMethod() == null ? "" : session.getMethod().name())) {
                Response head = NanoHTTPD.newFixedLengthResponse(Response.Status.OK,
                        "application/octet-stream", "");
                head.addHeader("Cache-Control", "no-store");
                return head;
            }
            // 静态资源不校验令牌：页面在带 k 的地址上打开后，浏览器若禁用 Cookie，
            // 至少前端脚本还能加载，接口与媒体流仍会 401 并给出明确提示。
            if (url.startsWith(ASSETS)) return asset(url.substring(ASSETS.length()));
            // 海阔视图的页面资源：iframe 里加载，同样不校验令牌（页面脚本靠 cookie/参数拿令牌）。
            if (url.startsWith(HIKER_VIEW)) return hikerAsset(url.substring(HIKER_VIEW.length()));
            // 临时页面用随机 pageId 做能力凭证：iframe 里跑的是站点源码，
            // 不能把令牌放进 iframe URL，也不能要求沙箱 iframe 带 Cookie。
            if (HOME_VIEW.equals(url)) return homeView(session);
            if (HOME_PAGE.equals(url)) return homePage(session);
            String token = tokenOf(session);
            // 时序：本机（回环或本机网卡地址）最先放行，网播令牌判定不参与；
            // 令牌仍优先使用链接里的，没带就回落到首选令牌，和静态资源的回落一致。
            boolean localOrigin = LanAccess.isLocalOrigin(session.getRemoteIpAddress());
            if (WebPlayerToken.check(token)) REQUEST_TOKEN.set(token);
            else if (localOrigin) REQUEST_TOKEN.set(WebPlayerToken.get());
            else return unauthorized();
            if (PATH.equals(url) || (PATH + "/").equals(url)) return page();
            if (API.equals(url)) return api(session);
            if (HOME.equals(url)) return home(session);
            if (SNIFF.equals(url)) return sniff(session);
            if (EPISODES.equals(url)) return episodes(session);
            if (PLAY.equals(url)) return play(session);
            if (EPISODE.equals(url)) return episode(session);
            if (LOG.equals(url)) return clientLog(session);
            if (HIKER.equals(url)) return hiker(session);
            if (HIKER_PIC.equals(url)) return hikerPic(session);
            if (LIBRARY.equals(url)) return library(session, files, token);
            if (FEATURES.equals(url)) return features();
            if (READ.equals(url)) return read(session);
            if (BOOKS.equals(url)) return books(token);
            if (BOOK.equals(url)) return book(session, token);
            if (PROGRESS.equals(url)) return progressSave(session, token);
            if (STORE.equals(url)) return store(session, files, token);
            if (STREAM.equals(url)) return stream(session);
            if (CENC.equals(url)) return cenc(session);
            if (PROBE.equals(url)) return probe(session);
            if (HANDOFF.equals(url)) return handoff(session);
            // /webplayer/file/<文件名>?path=... 也接受：播放器常按 URL 后缀判类型，
            // 带 .mp4 这类后缀才不会把视频当成音乐或直接拒绝。
            if (FILE.equals(url) || url.startsWith(FILE + "/")) return file(session);
            if (SMBFILE.equals(url) || url.startsWith(SMBFILE + "/")) return smbFile(session);
            if (LIVELINK.equals(url)) return liveLink(session);
            if (LIVE.equals(url)) return live(session);
            SpiderDebug.log(TAG, "not found: %s", url);
            return Nano.error(Response.Status.NOT_FOUND, "Not found");
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "doResponse error url=%s: %s", url, e.toString());
            if (HOME.equals(url)) return jsonError(Response.Status.INTERNAL_ERROR, "Web player error");
            return Nano.error(Response.Status.INTERNAL_ERROR, "Web player error");
        } finally {
            REQUEST_TOKEN.remove();
        }
    }

    /**
     * 手机端 WebHome 推送播放包。网页端带 since=上一次 rev 长轮询；
     * 没有新包就挂起最多 25 秒，超时返回 204，前端重新发起下一轮。
     */
    private Response play(IHTTPSession session) throws Exception {
        long since = parseLong(session.getParms().get("since"), 0L);
        long deadline = System.currentTimeMillis() + 25000L;
        while (System.currentTimeMillis() < deadline) {
            WebPlayerPlayQueue.Snapshot snapshot = WebPlayerPlayQueue.latest(currentToken(), since);
            if (snapshot != null) {
                Response response = json(snapshot.json);
                response.addHeader("Cache-Control", "no-store");
                return response;
            }
            Thread.sleep(500L);
        }
        Response response = NanoHTTPD.newFixedLengthResponse(Response.Status.NO_CONTENT,
                "application/json; charset=utf-8", "");
        response.addHeader("Cache-Control", "no-store");
        return response;
    }

    /**
     * 前端“嗅探”按钮：用户把当前网页地址发过来，手机端只对这一页跑一次 WebView。
     * 解析出媒体就返回播放包；页面里能找到剧集链接时，当前集带 mediaUrl，
     * 其他集只带 pageUrl，前端点其他集时再走 /episode。
     */
    private Response sniff(IHTTPSession session) {
        String page = session.getParms().get("u");
        String siteKey = session.getParms().get("site");
        String configKey = session.getParms().get("configKey");
        String mediaFilter = parseMediaFilter(session);
        if (TextUtils.isEmpty(page) || !(page.startsWith("http://") || page.startsWith("https://"))) {
            return jsonError(Response.Status.BAD_REQUEST, "页面地址无效");
        }
        // 这一集自带的请求头与嗅探规则（海阔 video:// 的 extra、playerContent 算出来的 UA/Referer/Cookie）。
        // 原生把两样都交给了 WebView：头决定页面能不能打开、规则决定哪条地址才是视频，
        // 网页端以前两样都没有，所以同一集手机端嗅得到、网页端嗅不到。
        Map<String, String> parsedHeaders = HeaderPolicy.parse(session.getParms().get("h"));
        Map<String, String> episodeHeaders = parsedHeaders == null ? new java.util.HashMap<>() : parsedHeaders;
        java.util.List<String> ruleInclude = videoRuleList(session.getParms().get("rule"), "videoRules");
        java.util.List<String> ruleExclude = videoRuleList(session.getParms().get("rule"), "videoExcludeRules");
        java.util.regex.Pattern include = com.fongmi.android.tv.ui.custom.CustomWebView.rulePattern(ruleInclude);
        java.util.regex.Pattern exclude = com.fongmi.android.tv.ui.custom.CustomWebView.rulePattern(ruleExclude);
        SpiderDebug.log(TAG, "sniff request site=%s filter=%s page=%s headers=%s include=%d exclude=%d",
                siteKey, mediaFilter, shortUrl(page), episodeHeaders.keySet(),
                ruleInclude == null ? 0 : ruleInclude.size(), ruleExclude == null ? 0 : ruleExclude.size());
        String current = page;
        String filteredHtml = "";
        Site site = null;
        try {
            if (TextUtils.isEmpty(configKey)) site = VodConfig.get().getSite(siteKey == null ? "" : siteKey);
            else {
                VodSiteCatalog.Catalog catalog = VodSiteCatalog.database().load(configKey);
                site = catalog == null ? null : catalog.find(siteKey == null ? "" : siteKey);
            }
            if (site != null && !site.isEmpty() && site.hasHomePage()) {
                String checked = sameSitePage(site, page, site.getHomePage());
                if (TextUtils.isEmpty(checked)) return jsonError(Response.Status.BAD_REQUEST, "页面地址不属于当前站点");
                current = checked;
                // 不再先 fetch 整页 HTML：网页端嗅探完全交给隐藏 WebView 里的
                // 内置脚本 items()/epPack()，与 App WebHome 走同一条链路。
            }
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "sniff capture skipped page=%s error=%s", shortUrl(page), e.toString());
        }
        try {
            JsonObject resolved = null;
            // 隐藏 WebHome 只对「网页主题站」有效：它的 run() 一旦发现站没有 homePage 就直接返回 null
            // （海阔源、直连源都没有 homePage），以前前台一律走它，海阔源需要嗅探的线路在网页端
            // 100% 报「没有嗅探到媒体地址」。这里改成：没有 homePage 就直接走 Application Context
            // 的 WebView 纯请求拦截，与 App 是否在前台无关。
            boolean webhome = site != null && !site.isEmpty() && site.hasHomePage();
            if (App.activity() == null) {
                // 后台优先用 1px 悬浮窗：窗口真正可见，播放器才会初始化。
                // 没授权时先退回无窗口 WebView；两者都不行才提示开权限。
                boolean overlay = WebPageLiveResolver.hasOverlayPermission(App.get());
                if (overlay) {
                    resolved = sniffWithApplicationContext(current, mediaFilter, true, episodeHeaders, include, exclude);
                    if (resolved != null) {
                        SpiderDebug.log(TAG, "sniff background overlay ok page=%s", shortUrl(current));
                    }
                }
                if (resolved == null) {
                    resolved = sniffWithApplicationContext(current, mediaFilter, false, episodeHeaders, include, exclude);
                }
                if (resolved == null && overlay && webhome) {
                    SpiderDebug.log(TAG, "sniff background overlay/app-context failed, retry hidden webhome page=%s", shortUrl(current));
                    resolved = resolveWithWebHome(siteKey, current, true, mediaFilter);
                }
                if (resolved == null && !overlay) {
                    // 有 homePage 的站走的是可见窗口那条链，缺的就是「显示在其他应用上层」；
                    // 海阔源这条路用的是无窗口 WebView，开不开悬浮窗未必有用，别把原因说死。
                    return jsonError(Response.Status.INTERNAL_ERROR, webhome
                            ? "App 在后台无法嗅探：请给 WebHTV 开启“显示在其他应用上层”权限后重试"
                            : "App 在后台嗅探失败：请把 App 切到前台后重试，或开启“显示在其他应用上层”权限");
                }
            } else if (webhome) {
                resolved = resolveWithWebHome(siteKey, current, true, mediaFilter);
                if (resolved != null && !acceptByRule(Json.safeString(resolved, "url"), include, exclude)) {
                    SpiderDebug.log(TAG, "sniff webhome media 不符本集规则，改用请求拦截 media=%s",
                            shortUrl(Json.safeString(resolved, "url")));
                    resolved = null;
                }
                if (resolved == null) {
                    SpiderDebug.log(TAG, "sniff webhome 没结果，改用请求拦截 page=%s", shortUrl(current));
                    resolved = sniffWithApplicationContext(current, mediaFilter, false, episodeHeaders, include, exclude);
                }
            } else {
                // 没有 homePage 的站（海阔源）：用系统 WebView 直接拦请求，
                // 带上本集的 UA/Referer/Cookie，并按规则的 include/exclude 挑地址。
                resolved = sniffWithApplicationContext(current, mediaFilter, false, episodeHeaders, include, exclude);
            }
            String resolvedPage = resolved == null ? "" : Json.safeString(resolved, "pageUrl");
            if (!TextUtils.isEmpty(resolvedPage)) current = resolvedPage;
            JsonArray episodes = new JsonArray();
            boolean sniffed = resolved != null && resolved.has("sniffed") && resolved.get("sniffed").getAsBoolean();
            if (resolved != null && resolved.has("episodes") && resolved.get("episodes").isJsonArray()) {
                episodes = resolved.getAsJsonArray("episodes");
            }
            // 内置嗅探扩展自己分的线路优先；它没分出来时，只保留当前媒体这一条，
            // 不再用 Java HTML 正则补剧集，也不再逐集调用后端解析。
            if (sniffed && episodes.size() == 0 && !TextUtils.isEmpty(Json.safeString(resolved, "url"))) {
                JsonObject ep = new JsonObject();
                ep.addProperty("flag", "线路1");
                ep.addProperty("name", "当前线路");
                ep.addProperty("pageUrl", current);
                ep.addProperty("mediaUrl", Json.safeString(resolved, "url"));
                episodes.add(ep);
            }
            String media = resolved == null ? "" : Json.safeString(resolved, "url");
            Map<String, String> headers = HeaderPolicy.parse(resolved == null ? null : resolved.get("headers"));
            if (headers == null) headers = new java.util.HashMap<>();
            // 本集规则给的头补进去（只补缺的）：隐藏 WebHome 那条链拿的是页面自己发的头，
            // 而规则专门给这一集算的 UA/Referer/Cookie 才是站点认的，缺了取流就是 403。
            for (Map.Entry<String, String> entry : episodeHeaders.entrySet()) {
                String name = entry.getKey() == null ? "" : entry.getKey().trim();
                String value = entry.getValue() == null ? "" : entry.getValue().trim();
                if (name.isEmpty() || value.isEmpty() || hasHeaderKey(headers, name)) continue;
                headers.put(name, value);
            }
            // 后端只对当前页做一次内置嗅探；没嗅到 m3u8 就直接失败，
            // 不再换剧集页重试，也不再走任何“后端兜底”。
            if (TextUtils.isEmpty(media)) return jsonError(Response.Status.INTERNAL_ERROR, "没有嗅探到媒体地址");
            String mark = currentEpisodeMark(episodes, current);
            for (int i = 0; i < episodes.size(); i++) {
                JsonObject ep = episodes.get(i).getAsJsonObject();
                if (TextUtils.equals(Json.safeString(ep, "pageUrl"), current)) {
                    ep.addProperty("mediaUrl", media);
                    break;
                }
            }
            JsonObject payload = new JsonObject();
            String siteName = site == null ? "" : site.getName();
            String title = firstNonEmpty(Json.safeString(resolved, "title"), htmlTitle(filteredHtml), siteName);
            String cover = normalizeCover(firstNonEmpty(Json.safeString(resolved, "cover"), htmlCover(filteredHtml, current)), current);
            payload.addProperty("vod_name", TextUtils.isEmpty(title) ? "网页播放" : title);
            payload.addProperty("vod_pic", cover == null ? "" : cover);
            payload.addProperty("mark", mark);
            payload.addProperty("pageUrl", current);
            payload.add("episodes", episodes);
            JsonObject map = new JsonObject();
            for (Map.Entry<String, String> entry : headers.entrySet()) map.addProperty(entry.getKey(), entry.getValue());
            payload.add("headers", map);
            JsonObject play = WebPlayerPlayQueue.build(currentToken(), payload);
            if (play == null) return jsonError(Response.Status.INTERNAL_ERROR, "播放包生成失败");
            if (resolved != null && resolved.has("mediaList") && resolved.get("mediaList").isJsonArray()) {
                play.add("mediaList", resolved.getAsJsonArray("mediaList"));
            }
            // 请求头已经放进 payload.headers，由 build 统一写入 header store。
            JsonObject result = new JsonObject();
            result.add("play", play);
            result.addProperty("pageUrl", current);
            result.addProperty("media", media);
            if (resolved != null && resolved.has("mediaList") && resolved.get("mediaList").isJsonArray()) {
                result.add("mediaList", resolved.getAsJsonArray("mediaList"));
            }
            SpiderDebug.log(TAG, "sniff ok site=%s page=%s media=%s episodes=%s",
                    siteKey, shortUrl(current), shortUrl(media), episodes.size());
            return json(result.toString());
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "sniff failed page=%s: %s", shortUrl(current), e.getMessage());
            return jsonError(Response.Status.INTERNAL_ERROR,
                    e.getMessage() == null ? "网页嗅探失败" : e.getMessage());
        }
    }

    /**
     * 列表页/首页里找同站第一个详情页入口。只用于把“当前页”落到能解析媒体的页面，
     * 不会把详情页写进播放队列。
     */
    private String firstDetailLink(String html, String pageUrl) {
        if (TextUtils.isEmpty(html)) return "";
        java.util.regex.Matcher matcher = java.util.regex.Pattern.compile(
                "(?is)<a\\s+[^>]*href\\s*=\\s*([\"'])(.*?)\\1[^>]*>(.*?)</a>").matcher(html);
        String baseHost = hostOf(pageUrl);
        while (matcher.find()) {
            String href = htmlDecode(matcher.group(2));
            if (TextUtils.isEmpty(href)) continue;
            String absolute;
            try {
                absolute = new java.net.URL(new java.net.URL(pageUrl), href).toString();
            } catch (Throwable e) {
                continue;
            }
            if (!absolute.startsWith("http")) continue;
            if (!sameHostText(baseHost, hostOf(absolute))) continue;
            String path;
            try {
                path = android.net.Uri.parse(absolute).getPath();
            } catch (Throwable e) {
                path = "";
            }
            path = path == null ? "" : path.toLowerCase(Locale.ROOT);
            if (path.contains("/view") || path.contains("/detail") || path.contains("/voddetail")
                    || path.startsWith("/vod/")) return absolute;
        }
        return "";
    }

    /** 从剧集数组里取第一个非当前页、且明确是播放页的地址。 */
    private String firstPlayLink(JsonArray episodes, String current) {
        for (int i = 0; i < episodes.size(); i++) {
            String candidate = Json.safeString(episodes.get(i).getAsJsonObject(), "pageUrl");
            if (TextUtils.equals(candidate, current)) continue;
            if (isEpisodePath(candidate)) return candidate;
        }
        return "";
    }

    /** 嗅探时补抓一层 HTML：列表页/详情页没有媒体，先拿原始 DOM 找下一跳。 */
    private String fetchPage(String url, Site site) {
        return fetchPage(url, site, "");
    }

    private String fetchPage(String url, Site site, String referer) {
        Request.Builder builder = new Request.Builder().url(url).get()
                .header("User-Agent", MOBILE_UA)
                .header("Accept-Language", "zh-CN,zh;q=0.9");
        if (!TextUtils.isEmpty(referer)) builder.header("Referer", referer);
        try {
            if (site != null && site.getHeader() != null) {
                for (Map.Entry<String, String> entry : site.getHeader().entrySet()) {
                    if (entry.getKey() != null && entry.getValue() != null) {
                        builder.header(entry.getKey(), entry.getValue());
                    }
                }
            }
            String cookie = android.webkit.CookieManager.getInstance().getCookie(url);
            if (!TextUtils.isEmpty(cookie)) builder.header("Cookie", cookie);
            try (okhttp3.Response upstream = OkHttp.client(15000).newCall(builder.build()).execute()) {
                ResponseBody body = upstream.body();
                if (!upstream.isSuccessful() || body == null) {
                    SpiderDebug.log(TAG, "fetch page %s -> %s", shortUrl(url), upstream.code());
                    return "";
                }
                String text = body.string();
                SpiderDebug.log(TAG, "fetch page ok %s bytes=%s", shortUrl(url), text.length());
                return text;
            }
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "fetch page failed %s: %s", shortUrl(url), e.getMessage());
            return "";
        }
    }

    /**
     * 从已经过滤后的页面里取同站播放页链接。
     *
     * <p>不能整页扁平扫描 &lt;a&gt;：播放页里“上一集/下一集”、线路 tab（#down1）、
     * 猜你喜欢/相关推荐都带 /play、/vodplay 路径，会被当成剧集；多线路的同一批集号
     * 也会被平铺到同一组。这里只解析真正的选集列表（ul.playlist / ul.play__list 等），
     * 按所在的 tab-pane / 标题分组，并把线路名写进每集的 flag。
     */
    private JsonArray episodeLinks(String html, String pageUrl) {
        JsonArray result = new JsonArray();
        if (TextUtils.isEmpty(html)) {
            return result;
        }
        java.util.Map<String, String> tabNames = tabNames(html);
        java.util.Map<String, JsonArray> groups = new java.util.LinkedHashMap<>();
        java.util.regex.Matcher blocks = java.util.regex.Pattern.compile(
                "(?is)<ul\\b([^>]*)>(.*?)</ul>").matcher(html);
        int groupIndex = 0;
        while (blocks.find()) {
            String attrs = blocks.group(1) == null ? "" : blocks.group(1);
            String inner = blocks.group(2) == null ? "" : blocks.group(2);
            if (!isPlaylistBlock(attrs, inner)) continue;
            String flag = groupName(html, blocks.start(), tabNames, groupIndex);
            groupIndex++;
            JsonArray episodes = new JsonArray();
            java.util.Set<String> seen = new java.util.HashSet<>();
            java.util.regex.Matcher anchors = java.util.regex.Pattern.compile(
                    "(?is)<a\\s+[^>]*href\\s*=\\s*([\"'])(.*?)\\1[^>]*>(.*?)</a>").matcher(inner);
            String baseHost = hostOf(pageUrl);
            while (anchors.find() && episodes.size() < 10000) {
                String href = htmlDecode(anchors.group(2));
                String tag = anchors.group(0);
                String title = attr(tag, "title");
                String text = htmlDecode(anchors.group(3).replaceAll("(?is)<[^>]+>", " ")).replaceAll("\\s+", " ").trim();
                String name = cleanEpisodeName(TextUtils.isEmpty(title) ? text : title);
                if (TextUtils.isEmpty(href) || TextUtils.isEmpty(name) || badEpisodeName(name)) continue;
                String absolute;
                try {
                    absolute = new java.net.URL(new java.net.URL(pageUrl), href).toString();
                } catch (Throwable e) {
                    continue;
                }
                if (!absolute.startsWith("http")) continue;
                if (!sameHostText(baseHost, hostOf(absolute))) continue;
                if (!isEpisodePath(absolute)) continue;
                if (!seen.add(absolute)) continue;
                episodes.add(episode(absolute, name, false, flag));
            }
            if (episodes.size() > 0) {
                if (groups.containsKey(flag)) flag = flag + " " + (groups.size() + 1);
                for (int i = 0; i < episodes.size(); i++) {
                    episodes.get(i).getAsJsonObject().addProperty("flag", flag);
                }
                groups.put(flag, episodes);
            }
        }
        // 有些站点的选集不是 <ul>，而是 div/a 平铺，或者链接由脚本拼出来。
        // 这里补一次“同片 ID + 播放页路径”的锚点提取；仍然按线路分组，
        // 只收同一部片的集号，避免把推荐位/上一集/下一集当剧集。
        if (groups.isEmpty()) {
            String pageKey = pageKey(pageUrl);
            java.util.regex.Matcher anchors = java.util.regex.Pattern.compile(
                    "(?is)<a\\s+[^>]*href\\s*=\\s*([\"'])(.*?)\\1[^>]*>(.*?)</a>").matcher(html);
            int anchorIndex = 0;
            String baseHost = hostOf(pageUrl);
            while (anchors.find() && anchorIndex < 10000) {
                anchorIndex++;
                String href = htmlDecode(anchors.group(2));
                String tag = anchors.group(0);
                String title = attr(tag, "title");
                String name = cleanEpisodeName(TextUtils.isEmpty(title)
                        ? htmlDecode(anchors.group(3).replaceAll("(?is)<[^>]+>", " ")).replaceAll("\\s+", " ").trim()
                        : title);
                if (TextUtils.isEmpty(href) || TextUtils.isEmpty(name) || badEpisodeName(name)) continue;
                String absolute;
                try {
                    absolute = new java.net.URL(new java.net.URL(pageUrl), href).toString();
                } catch (Throwable e) {
                    continue;
                }
                if (!absolute.startsWith("http") || !sameHostText(baseHost, hostOf(absolute))) continue;
                if (!isEpisodePath(absolute)) continue;
                if (!TextUtils.isEmpty(pageKey) && !absolute.contains(pageKey)) continue;
                String flag = groupName(html, anchors.start(), tabNames, 0);
                JsonArray episodes = groups.get(flag);
                if (episodes == null) {
                    episodes = new JsonArray();
                    groups.put(flag, episodes);
                }
                boolean duplicate = false;
                for (int i = 0; i < episodes.size(); i++) {
                    if (TextUtils.equals(Json.safeString(episodes.get(i).getAsJsonObject(), "pageUrl"), absolute)) {
                        duplicate = true;
                        break;
                    }
                }
                if (!duplicate) episodes.add(episode(absolute, name, false, flag));
            }
        }
        if (groups.isEmpty()) {
            addEpisode(result, pageUrl, "当前页", true, "WebHome");
            return result;
        }
        for (java.util.Map.Entry<String, JsonArray> entry : groups.entrySet()) {
            for (int i = 0; i < entry.getValue().size(); i++) result.add(entry.getValue().get(i));
        }
        boolean hasCurrent = false;
        for (int i = 0; i < result.size(); i++) {
            if (TextUtils.equals(Json.safeString(result.get(i).getAsJsonObject(), "pageUrl"), pageUrl)) {
                hasCurrent = true;
                break;
            }
        }
        // 从播放页进来的当前集正常会在选集列表里；个别站点用 JS 生成当前集链接，
        // 这里补一条“当前页”，flag 跟随第一组，避免当前媒体没有落点。
        if (!hasCurrent && isEpisodePath(pageUrl)) {
            String flag = groups.keySet().iterator().next();
            result.add(episode(pageUrl, "当前页", true, flag));
        }
        return result;
    }

    /** 线路 tab 的锚文本：<a ... href="#down1">播放源1</a>。 */
    private java.util.Map<String, String> tabNames(String html) {
        java.util.Map<String, String> names = new java.util.LinkedHashMap<>();
        java.util.regex.Matcher matcher = java.util.regex.Pattern.compile(
                "(?is)<a\\s+[^>]*href\\s*=\\s*[\"']#([^\"']+)[\"'][^>]*>(.*?)</a>").matcher(html);
        while (matcher.find()) {
            String name = htmlDecode(matcher.group(2).replaceAll("(?is)<[^>]+>", " ")).replaceAll("\\s+", " ").trim();
            if (!TextUtils.isEmpty(name)) names.put(matcher.group(1), name);
        }
        return names;
    }

    private boolean isPlaylistBlock(String attrs, String inner) {
        String lower = attrs.toLowerCase(Locale.ROOT);
        boolean hint = lower.contains("playlist") || lower.contains("play__list") || lower.contains("play-list")
                || lower.contains("episode") || lower.contains("选集");
        int total = 0;
        int episodeLike = 0;
        java.util.regex.Matcher matcher = java.util.regex.Pattern.compile(
                "(?is)<a\\s+[^>]*href\\s*=\\s*[\"'](.*?)[\"'][^>]*>(.*?)</a>").matcher(inner);
        while (matcher.find()) {
            String text = htmlDecode(matcher.group(2).replaceAll("(?is)<[^>]+>", " ")).replaceAll("\\s+", " ").trim();
            if (text.isEmpty()) continue;
            total++;
            if (episodeLikeName(text)) episodeLike++;
        }
        // 没有 class 提示时，只有“几乎每一条都像集号”才认作选集，避免把相关推荐当剧集。
        return total >= 2 && (hint || episodeLike == total);
    }

    private String groupName(String html, int blockStart, java.util.Map<String, String> tabNames, int index) {
        int from = Math.max(0, blockStart - 2200);
        String prefix = html.substring(from, blockStart);
        String paneId = "";
        java.util.regex.Matcher panes = java.util.regex.Pattern.compile("(?is)<div\\b[^>]*>").matcher(prefix);
        while (panes.find()) {
            String tag = panes.group(0);
            if (!tag.toLowerCase(Locale.ROOT).contains("tab-pane")) continue;
            String id = attr(tag, "id");
            if (!TextUtils.isEmpty(id)) paneId = id;
        }
        if (!TextUtils.isEmpty(paneId) && tabNames.containsKey(paneId)) return tabNames.get(paneId);
        String heading = "";
        java.util.regex.Matcher headings = java.util.regex.Pattern.compile("(?is)<h3\\b[^>]*>(.*?)</h3>").matcher(prefix);
        while (headings.find()) {
            String text = htmlDecode(headings.group(1).replaceAll("(?is)<[^>]+>", " ")).replaceAll("\\s+", " ").trim();
            if (!TextUtils.isEmpty(text) && !badEpisodeName(text)) heading = text;
        }
        if (!TextUtils.isEmpty(heading)) return heading;
        return "线路" + (index + 1);
    }

    private String attr(String tag, String name) {
        if (TextUtils.isEmpty(tag)) return "";
        java.util.regex.Matcher matcher = java.util.regex.Pattern.compile(
                "(?is)" + java.util.regex.Pattern.quote(name) + "\\s*=\\s*([\"'])(.*?)\\1").matcher(tag);
        return matcher.find() ? htmlDecode(matcher.group(2)) : "";
    }

    private String cleanEpisodeName(String text) {
        String value = text == null ? "" : text.replaceAll("\\s+", " ").trim();
        return value.length() > 80 ? value.substring(0, 80).trim() : value;
    }

    private boolean episodeLikeName(String text) {
        String value = text == null ? "" : text.trim();
        return value.matches(".*第\\s*[0-9一二三四五六七八九十百千]+\\s*[集话期].*")
                || value.matches("(?i).*\\b(?:ep|e)\\s*\\d+.*")
                || value.matches("^\\d{1,4}$");
    }

    private boolean badEpisodeName(String text) {
        String value = text == null ? "" : text.replaceAll("\\s+", "");
        return value.equals("上一集") || value.equals("下一集") || value.equals("播放选集")
                || value.equals("相关推荐") || value.equals("猜你喜欢") || value.equals("切换线路")
                || value.contains("播放源") || value.contains("线路") || value.equals("展开")
                || value.equals("收起") || value.equals("更多") || value.equals("排序");
    }

    private void addEpisode(JsonArray array, String url, String name, boolean current) {
        addEpisode(array, url, name, current, "WebHome");
    }

    private void addEpisode(JsonArray array, String url, String name, boolean current, String flag) {
        array.add(episode(url, name, current, flag));
    }

    private JsonObject episode(String url, String name, boolean current) {
        return episode(url, name, current, "WebHome");
    }

    private JsonObject episode(String url, String name, boolean current, String flag) {
        JsonObject ep = new JsonObject();
        ep.addProperty("name", TextUtils.isEmpty(name) ? "播放" : name);
        ep.addProperty("pageUrl", url);
        ep.addProperty("flag", TextUtils.isEmpty(flag) ? "WebHome" : flag);
        if (current) ep.addProperty("mediaUrl", ""); // 真正的 mediaUrl 由 build 前单独填
        return ep;
    }

    private String currentEpisodeMark(JsonArray episodes, String pageUrl) {
        for (int i = 0; i < episodes.size(); i++) {
            JsonObject ep = episodes.get(i).getAsJsonObject();
            if (TextUtils.equals(Json.safeString(ep, "pageUrl"), pageUrl)) return Json.safeString(ep, "name");
        }
        return episodes.size() == 0 ? "01" : Json.safeString(episodes.get(0).getAsJsonObject(), "name");
    }

    private boolean isEpisodePath(String url) {
        try {
            String path = android.net.Uri.parse(url).getPath();
            path = path == null ? "" : path.toLowerCase(Locale.ROOT);
            // 不同站点的播放页路径不统一：/play/、/vodplay/，也有 /voddetail/xxx-1-1.html。
            // 只认“两个数字段 + html”，避免把普通详情页当成剧集页。
            return path.contains("/play") || path.contains("/vodplay") || path.contains("/episode")
                    || path.matches(".*-\\d+-\\d+\\.html?$");
        } catch (Throwable e) {
            return false;
        }
    }

    private boolean sameHostText(String a, String b) {
        return !TextUtils.isEmpty(a) && a.equalsIgnoreCase(b);
    }

    /** 详情页/播放页链接里用来识别同一部片的数字 ID，例如 /view/50774.html。 */
    private String pageKey(String url) {
        try {
            String path = android.net.Uri.parse(url).getPath();
            java.util.regex.Matcher matcher = java.util.regex.Pattern.compile("(\\d{3,})").matcher(path == null ? "" : path);
            return matcher.find() ? matcher.group(1) : "";
        } catch (Throwable e) {
            return "";
        }
    }

    private String hostOf(String url) {
        try {
            String host = android.net.Uri.parse(url).getHost();
            return host == null ? "" : host.toLowerCase(Locale.ROOT);
        } catch (Throwable e) {
            return "";
        }
    }

    private static String firstNonEmpty(String... values) {
        for (String value : values) {
            if (!TextUtils.isEmpty(value)) return value;
        }
        return "";
    }

    /** 目标页标题：隐藏页拿不到 document.title 时，用静态 HTML 的 <title> 兜底。 */
    private String htmlTitle(String html) {
        if (TextUtils.isEmpty(html)) return "";
        try {
            Matcher matcher = Pattern.compile("(?is)<title[^>]*>(.*?)</title>").matcher(html);
            if (!matcher.find()) return "";
            return htmlDecode(matcher.group(1).replaceAll("(?is)<[^>]+>", " "))
                    .replaceAll("\\s+", " ").trim();
        } catch (Throwable e) {
            return "";
        }
    }

    /** 页面封面：og:image / twitter:image / image_src，取不到返回空串。 */
    private String htmlCover(String html, String pageUrl) {
        if (TextUtils.isEmpty(html)) return "";
        String value = "";
        try {
            Matcher meta = Pattern.compile("(?is)<meta\\s+[^>]*(?:property|name)\\s*=\\s*[\"']"
                    + "(?:og:image|og:image:url|twitter:image|image)[\"'][^>]*>").matcher(html);
            while (meta.find() && TextUtils.isEmpty(value)) {
                Matcher content = Pattern.compile("(?is)content\\s*=\\s*[\"']([^\"']+)[\"']")
                        .matcher(meta.group());
                if (content.find()) value = content.group(1);
            }
            if (TextUtils.isEmpty(value)) {
                Matcher link = Pattern.compile("(?is)<link\\s+[^>]*rel\\s*=\\s*[\"']image_src[\"'][^>]*>")
                        .matcher(html);
                if (link.find()) {
                    Matcher href = Pattern.compile("(?is)href\\s*=\\s*[\"']([^\"']+)[\"']").matcher(link.group());
                    if (href.find()) value = href.group(1);
                }
            }
        } catch (Throwable e) {
            return "";
        }
        return normalizeCover(htmlDecode(value).trim(), pageUrl);
    }

    /** 统一封面地址：协议相对、站内相对路径补成绝对地址，非 http 丢弃。 */
    private String normalizeCover(String value, String pageUrl) {
        if (TextUtils.isEmpty(value)) return "";
        try {
            if (value.startsWith("//")) return "https:" + value;
            if (value.startsWith("/") || value.startsWith("./") || value.startsWith("../")) {
                return new java.net.URL(new java.net.URL(pageUrl), value).toString();
            }
            if (!value.startsWith("http")) return "";
            return value;
        } catch (Throwable e) {
            return "";
        }
    }

    private String htmlDecode(String value) {
        if (value == null) return "";
        return value.replace("&amp;", "&").replace("&quot;", "\"").replace("&#39;", "'")
                .replace("&lt;", "<").replace("&gt;", ">").replace("&nbsp;", " ");
    }

    /** 兼容旧 only 参数：filter 优先；没有 filter 时，only=0 表示不限制，其余按默认 m3u8。 */
    private String parseMediaFilter(IHTTPSession session) {
        String filter = session == null ? null : session.getParms().get("filter");
        if (filter == null) filter = "0".equals(session.getParms().get("only")) ? "" : "m3u8";
        return MediaKeywordFilter.normalize(filter);
    }

    /**
     * App 在后台时的 /sniff 备用路径：用 Application Context 的 WebView 拦截页面自己的
     * 媒体请求。useOverlay=true 时挂 1px 悬浮窗，窗口可见后播放器才会初始化。
     */
    /** 本集规则里的一个条件数组（videoRules / videoExcludeRules）；解析不出就当没给。 */
    private static java.util.List<String> videoRuleList(String ruleJson, String field) {
        if (TextUtils.isEmpty(ruleJson) || !ruleJson.trim().startsWith("{")) return null;
        try {
            JsonObject object = JsonParser.parseString(ruleJson).getAsJsonObject();
            if (!object.has(field) || !object.get(field).isJsonArray()) return null;
            JsonArray array = object.getAsJsonArray(field);
            java.util.List<String> list = new java.util.ArrayList<>();
            for (int i = 0; i < array.size(); i++) {
                String one = array.get(i).getAsString();
                if (!TextUtils.isEmpty(one)) list.add(one);
            }
            return list.isEmpty() ? null : list;
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "videoRule 解析失败 field=%s err=%s", field, e.getMessage());
            return null;
        }
    }

    /**
     * 这条媒体地址是否符合本集规则：先看排除，再看包含；规则没给 include 时一律放行。
     * 语义与原生 {@code CustomWebView.isVideoFormat} 一致——带上 videoRules 时「是不是视频」由规则说了算。
     */
    private static boolean acceptByRule(String url, java.util.regex.Pattern include, java.util.regex.Pattern exclude) {
        if (include == null) return true;
        if (TextUtils.isEmpty(url)) return false;
        if (exclude != null && exclude.matcher(url).find()) return false;
        return include.matcher(url).find();
    }

    private static boolean hasHeaderKey(Map<String, String> headers, String name) {
        for (String key : headers.keySet()) {
            if (key != null && key.equalsIgnoreCase(name)) return true;
        }
        return false;
    }

    private JsonObject sniffWithApplicationContext(String pageUrl, String mediaFilter, boolean useOverlay) {
        return sniffWithApplicationContext(pageUrl, mediaFilter, useOverlay, null, null, null);
    }

    /**
     * 纯请求拦截式嗅探：带上本集请求头（UA/Referer/Cookie）与规则 include/exclude。
     * 海阔源没有 homePage，隐藏 WebHome 那条链对它不可用，这条路才是它真正的嗅探入口。
     */
    private JsonObject sniffWithApplicationContext(String pageUrl, String mediaFilter, boolean useOverlay,
            Map<String, String> episodeHeaders, java.util.regex.Pattern include, java.util.regex.Pattern exclude) {
        long start = System.currentTimeMillis();
        try {
            Map<String, String> resolved = WebPageLiveResolver.resolve(
                    App.get(), "webview://" + pageUrl, 20_000L, "", mediaFilter, useOverlay,
                    episodeHeaders, include, exclude);
            String media = resolved.remove("__media");
            if (TextUtils.isEmpty(media)) return null;
            JsonObject result = new JsonObject();
            result.addProperty("pageUrl", pageUrl);
            result.addProperty("url", media);
            result.addProperty("sniffed", true);
            JsonObject headers = new JsonObject();
            for (Map.Entry<String, String> entry : resolved.entrySet()) {
                if (entry.getKey() == null || entry.getValue() == null) continue;
                headers.addProperty(entry.getKey(), entry.getValue());
            }
            result.add("headers", headers);
            JsonArray mediaList = new JsonArray();
            JsonObject item = new JsonObject();
            item.addProperty("url", media);
            item.add("headers", headers);
            mediaList.add(item);
            result.add("mediaList", mediaList);
            SpiderDebug.log(TAG, "sniff app-context ok overlay=%s page=%s media=%s cost=%sms",
                    useOverlay, shortUrl(pageUrl), shortUrl(media), System.currentTimeMillis() - start);
            return result;
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "sniff app-context failed overlay=%s page=%s cost=%sms error=%s",
                    useOverlay, shortUrl(pageUrl), System.currentTimeMillis() - start, e.getMessage());
            return null;
        }
    }

    /**
     * 网页端的嗅探/剧集解析统一交给 App WebHome 的隐藏实例：
     * 同一套站点脚本、广告过滤和 JS 解析规则，不在 webplayer 里另造一套。
     */
    private JsonObject resolveWithWebHome(String siteKey, String pageUrl) {
        return resolveWithWebHome(siteKey, pageUrl, false, "m3u8");
    }

    private JsonObject resolveWithWebHome(String siteKey, String pageUrl, boolean withHtml) {
        return resolveWithWebHome(siteKey, pageUrl, withHtml, "m3u8");
    }

    /** 代理页抓取失败时，用隐藏 WebHome 的渲染结果取页面 HTML。 */
    private String fetchPageViaWebHome(String siteKey, String pageUrl) {
        if (TextUtils.isEmpty(pageUrl)) return "";
        try {
            JsonObject payload = new JsonObject();
            payload.addProperty("siteKey", siteKey == null ? "" : siteKey);
            payload.addProperty("pageUrl", pageUrl);
            payload.addProperty("url", pageUrl);
            payload.addProperty("href", pageUrl);
            JsonObject resolved = WebHomeHiddenResolver.resolveHtml(payload);
            String html = resolved == null ? "" : Json.safeString(resolved, "html");
            SpiderDebug.log(TAG, "home page fallback site=%s page=%s bytes=%s",
                    siteKey, shortUrl(pageUrl), html.length());
            return html;
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "home page fallback failed page=%s: %s", shortUrl(pageUrl), e.getMessage());
            return "";
        }
    }

    private JsonObject resolveWithWebHome(String siteKey, String pageUrl, boolean withHtml, String mediaFilter) {
        if (TextUtils.isEmpty(pageUrl)) return null;
        JsonObject payload = new JsonObject();
        payload.addProperty("mediaFilter", MediaKeywordFilter.normalize(mediaFilter));
        payload.addProperty("siteKey", siteKey == null ? "" : siteKey);
        payload.addProperty("pageUrl", pageUrl);
        payload.addProperty("url", pageUrl);
        payload.addProperty("href", pageUrl);
        JsonObject resolved = withHtml ? WebHomeHiddenResolver.resolvePage(payload) : WebHomeHiddenResolver.resolveClick(payload);
        SpiderDebug.log(TAG, "webhome inline resolve site=%s page=%s url=%s html=%s",
                siteKey, shortUrl(pageUrl),
                resolved == null ? "" : shortUrl(Json.safeString(resolved, "url")),
                resolved != null && resolved.has("html") ? resolved.get("html").getAsString().length() : 0);
        return resolved;
    }

    /**
     * 网页端“剧集”按钮：只走上一版网页端的 HTML 剧集提取，和嗅探完全分开。
     * 这里不启动隐藏 WebHome、不读内置 epPack()、不解析任何媒体；
     * 只有点具体某一集时才由前端走 /episode。
     */
    private Response episodes(IHTTPSession session) {
        String page = session.getParms().get("u");
        String siteKey = session.getParms().get("site");
        if (TextUtils.isEmpty(page) || !(page.startsWith("http://") || page.startsWith("https://"))) {
            return jsonError(Response.Status.BAD_REQUEST, "页面地址无效");
        }
        try {
            Site site = TextUtils.isEmpty(siteKey) ? VodConfig.get().getHome() : VodConfig.get().getSite(siteKey);
            seedGatewayCookie(page, site);
            String html = fetchPage(page, site);
            if (TextUtils.isEmpty(html) && site != null) {
                // 播放页同样可能校验 Referer；用站点首页再取一次。
                html = fetchPage(page, site, site.getHomePage());
            }
            if (TextUtils.isEmpty(html)) html = fetchPageViaWebHome(siteKey, page);
            if (TextUtils.isEmpty(html)) {
                SpiderDebug.log(TAG, "episodes fetch failed page=%s", shortUrl(page));
                return jsonError(Response.Status.INTERNAL_ERROR, "页面抓取失败");
            }
            JsonArray episodes = episodeLinks(html, page);
            if (episodes.size() == 0) return jsonError(Response.Status.INTERNAL_ERROR, "没有提取到剧集");
            String title = firstNonEmpty(htmlTitle(html), "网页播放");
            String cover = normalizeCover(htmlCover(html, page), page);
            JsonObject payload = new JsonObject();
            payload.addProperty("vod_name", title);
            payload.addProperty("vod_pic", cover == null ? "" : cover);
            payload.addProperty("pageUrl", page);
            payload.add("episodes", episodes);
            JsonObject play = WebPlayerPlayQueue.build(currentToken(), payload);
            if (play == null) return jsonError(Response.Status.INTERNAL_ERROR, "剧集包生成失败");
            JsonObject result = new JsonObject();
            result.add("play", play);
            result.addProperty("pageUrl", page);
            SpiderDebug.log(TAG, "episodes html site=%s page=%s count=%s", siteKey, shortUrl(page), episodes.size());
            return json(result.toString());
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "episodes failed page=%s: %s", shortUrl(page), e.getMessage());
            return jsonError(Response.Status.INTERNAL_ERROR, e.getMessage() == null ? "剧集提取失败" : e.getMessage());
        }
    }

    /**
     * 解析剧集页：网页端点没有 mediaUrl 的集时调用。
     * 解析工作全部在手机端 WebView 完成，浏览器只拿到最终媒体地址和 headerKey。
     */
    private Response episode(IHTTPSession session) {
        String page = session.getParms().get("u");
        if (TextUtils.isEmpty(page) || !(page.startsWith("http://") || page.startsWith("https://"))) {
            return Nano.error(Response.Status.BAD_REQUEST, "Bad page url");
        }
        try {
            String siteKey = session.getParms().get("site");
            String mediaFilter = parseMediaFilter(session);
            JsonObject resolved = resolveWithWebHome(siteKey, page, false, mediaFilter);
            String media = resolved == null ? "" : Json.safeString(resolved, "url");
            if (TextUtils.isEmpty(media)) {
                return Nano.error(Response.Status.INTERNAL_ERROR, "没有解析到媒体地址");
            }
            Map<String, String> headers = HeaderPolicy.parse(resolved.get("headers"));
            String headerKey = WebPlayerHeaderStore.putMap(currentToken(), headers);
            com.google.gson.JsonObject result = new com.google.gson.JsonObject();
            result.addProperty("url", media);
            if (!TextUtils.isEmpty(headerKey)) result.addProperty("headerKey", headerKey);
            SpiderDebug.log(TAG, "episode resolved page=%s media=%s headerKey=%s",
                    shortUrl(page), shortUrl(media), TextUtils.isEmpty(headerKey) ? "-" : headerKey);
            return json(result.toString());
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "episode failed page=%s: %s", shortUrl(page), e.getMessage());
            return Nano.error(Response.Status.INTERNAL_ERROR, e.getMessage() == null ? "剧集解析失败" : e.getMessage());
        }
    }

    private long parseLong(String value, long fallback) {
        try {
            return Long.parseLong(value == null ? "" : value.trim());
        } catch (Throwable ignored) {
            return fallback;
        }
    }

    private int parseInt(String value, int fallback) {
        try {
            return Integer.parseInt(value == null ? "" : value.trim());
        } catch (Throwable ignored) {
            return fallback;
        }
    }

    private double parseDouble(String value, double fallback) {
        try {
            return Double.parseDouble(value == null ? "" : value.trim());
        } catch (Throwable ignored) {
            return fallback;
        }
    }

    /**
     * WebHome 站点：在手机端隐藏 WebView 里加载并执行广告过滤，再抓 DOM 源码。
     * 返回的是临时页面链接，不是源码本身；链接里的 pageId 与当前令牌绑定。
     */
    private Response home(IHTTPSession session) {
        String siteKey = session.getParms().get("site");
        String configKey = session.getParms().get("configKey");
        String requestedPage = session.getParms().get("u");
        String requestedBase = session.getParms().get("base");
        SpiderDebug.log(TAG, "webhome request site=%s config=%s page=%s base=%s activity=%s anyActivity=%s",
                siteKey, configKey, shortUrl(requestedPage), shortUrl(requestedBase),
                App.activity() != null, App.anyActivity() != null);
        try {
            Site site;
            if (TextUtils.isEmpty(configKey)) {
                site = VodConfig.get().getSite(siteKey == null ? "" : siteKey);
            } else {
                VodSiteCatalog.Catalog catalog = VodSiteCatalog.database().load(configKey);
                site = catalog == null ? new Site() : catalog.find(siteKey == null ? "" : siteKey);
            }
            if (site == null || site.isEmpty() || !site.hasHomePage()) {
                return jsonError(Response.Status.BAD_REQUEST, "不是 WebHome 站点");
            }
            String pageUrl = "";
            if (!TextUtils.isEmpty(requestedPage)) {
                pageUrl = sameSitePage(site, requestedPage, requestedBase);
                if (TextUtils.isEmpty(pageUrl)) {
                    return jsonError(Response.Status.BAD_REQUEST, "页面地址不属于当前站点或当前页面");
                }
            }
            seedGatewayCookie(TextUtils.isEmpty(pageUrl) ? site.getHomePage() : pageUrl, site);
            WebHomeHiddenResolver.Page page = WebHomeHiddenResolver.capture(site, pageUrl);
            if (page == null || TextUtils.isEmpty(page.html)) {
                SpiderDebug.log(TAG, "webhome capture empty site=%s", site.getKey());
                return jsonError(Response.Status.INTERNAL_ERROR, "WebHome 页面加载失败，请查看手机端日志");
            }
            String html = prepareHomeHtml(page.html, page.url, site.getKey(), "");
            String homeBase = TextUtils.isEmpty(page.url) ? site.getHomePage() : page.url;
            String id = WebPlayerHomeStore.put(currentToken(), site.getKey(), html, homeBase);
            if (TextUtils.isEmpty(id)) return jsonError(Response.Status.INTERNAL_ERROR, "页面太大，无法生成临时页面");
            com.google.gson.JsonObject result = new com.google.gson.JsonObject();
            result.addProperty("siteKey", site.getKey());
            result.addProperty("title", site.getName());
            result.addProperty("pageId", id);
            result.addProperty("pageUrl", page.url == null ? "" : page.url);
            result.addProperty("homePage", site.getHomePage() == null ? "" : site.getHomePage());
            result.addProperty("url", HOME_VIEW + "?p=" + id);
            SpiderDebug.log(TAG, "webhome page site=%s pageId=%s bytes=%s page=%s",
                    site.getKey(), id, html.length(), shortUrl(pageUrl));
            return json(result.toString());
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "webhome page failed site=%s: %s", siteKey, e.toString());
            return jsonError(Response.Status.INTERNAL_ERROR,
                    e.getMessage() == null ? "WebHome 页面加载失败" : e.getMessage());
        }
    }

    /**
     * 站点会把“继续访问”网关页用 HTTP 500 返回；内容本身是有效入口，
     * 不能按普通错误丢掉，否则网页端刷新只会看到“页面抓取失败”。
     */
    private String fetchPageAllowError(String url, Site site, String referer) {
        Request.Builder builder = new Request.Builder().url(url).get()
                .header("User-Agent", MOBILE_UA)
                .header("Accept-Language", "zh-CN,zh;q=0.9");
        if (!TextUtils.isEmpty(referer)) builder.header("Referer", referer);
        try {
            if (site != null && site.getHeader() != null) {
                for (Map.Entry<String, String> entry : site.getHeader().entrySet()) {
                    if (entry.getKey() != null && entry.getValue() != null) builder.header(entry.getKey(), entry.getValue());
                }
            }
            String cookie = android.webkit.CookieManager.getInstance().getCookie(url);
            if (!TextUtils.isEmpty(cookie)) builder.header("Cookie", cookie);
            try (okhttp3.Response upstream = OkHttp.client(15000).newCall(builder.build()).execute()) {
                ResponseBody body = upstream.body();
                if (body == null) return "";
                String text = body.string();
                SpiderDebug.log(TAG, "fetch page code=%s %s bytes=%s", upstream.code(), shortUrl(url), text.length());
                return text;
            }
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "fetch page allow-error failed %s: %s", shortUrl(url), e.getMessage());
            return "";
        }
    }

    /**
     * 某些站的根路径 500 网关会种一个 cookie（如 x-index-auth），播放页没有它会一直 500。
     * 这里用允许错误码的抓页读一次根路径，把网关脚本里的 cookie 写进 WebView 的 CookieManager，
     * 后续代理页、/episodes、隐藏 WebHome 都复用这个 cookie。
     */
    private void seedGatewayCookie(String pageUrl, Site site) {
        try {
            android.net.Uri uri = android.net.Uri.parse(pageUrl);
            String host = uri.getHost();
            if (TextUtils.isEmpty(host) || !GATEWAY_SEEDED.add(host)) return;
            String origin = (uri.getScheme() == null ? "https" : uri.getScheme()) + "://" + host + "/";
            String gateway = fetchPageAllowError(origin, site, pageUrl);
            String cookie = WebHomeLanding.gatewayCookie(gateway);
            if (TextUtils.isEmpty(cookie)) {
                GATEWAY_SEEDED.remove(host);
                return;
            }
            android.webkit.CookieManager.getInstance().setCookie(origin, cookie);
            android.webkit.CookieManager.getInstance().flush();
            SpiderDebug.log(TAG, "gateway cookie seeded host=%s cookie=%s", host, cookie);
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "gateway cookie failed url=%s: %s", shortUrl(pageUrl), e.getMessage());
        }
    }

    /**
     * 同源导航代理。iframe 不直接加载远程站点，而是每次加载本站这个地址：
     * /webplayer/home/page?p=<pageId>&u=<目标URL>
     * 这样父页面始终知道当前页是哪一个 URL，刷新和嗅探都不会退回上一次点击；
     * 页面仍由 p 作为能力凭证，不把令牌暴露在 iframe 里。
     */
    private Response homePage(IHTTPSession session) {
        String id = session.getParms().get("p");
        String target = session.getParms().get("u");
        String siteKey = WebPlayerHomeStore.siteOf(id);
        String homeUrl = WebPlayerHomeStore.homeUrlOf(id);
        if (TextUtils.isEmpty(siteKey) || TextUtils.isEmpty(homeUrl)) {
            return Nano.error(Response.Status.NOT_FOUND, "页面已过期");
        }
        if (TextUtils.isEmpty(target) || !target.startsWith("http")) {
            return Nano.error(Response.Status.BAD_REQUEST, "目标页面无效");
        }
        if (!sameHost(hostOf(target), homeUrl)) {
            return Nano.error(Response.Status.BAD_REQUEST, "目标页面不属于当前站点");
        }
        Site site = VodConfig.get().getSite(siteKey);
        SpiderDebug.log(TAG, "home proxy request site=%s page=%s", siteKey, shortUrl(target));
        seedGatewayCookie(target, site);
        String html = fetchPage(target, site);
        if (TextUtils.isEmpty(html)) {
            // 播放页在部分站点会校验来源；失败时用站点首页作 Referer 再取一次。
            html = fetchPage(target, site, homeUrl);
            SpiderDebug.log(TAG, "home proxy retry referer site=%s page=%s ok=%s",
                    siteKey, shortUrl(target), !TextUtils.isEmpty(html));
        }
        if (TextUtils.isEmpty(html)) {
            // 有的站把“继续访问”网关页用 HTTP 500 返回，先拿到 500 页面里的真实入口，
            // 例如 location.href='/enter'，再抓这个 200 的页面。
            String errorPage = fetchPageAllowError(target, site, homeUrl);
            String next = WebHomeLanding.nextPage(errorPage, target);
            if (!TextUtils.isEmpty(next)) {
                String real = fetchPage(next, site);
                if (TextUtils.isEmpty(real)) real = fetchPageAllowError(next, site, homeUrl);
                if (!TextUtils.isEmpty(real)) {
                    html = real;
                    target = next;
                    SpiderDebug.log(TAG, "home proxy gateway site=%s from=%s to=%s", siteKey, shortUrl(homeUrl), shortUrl(next));
                }
            }
        }
        if (TextUtils.isEmpty(html)) html = fetchPageViaWebHome(siteKey, target);
        if (TextUtils.isEmpty(html)) {
            SpiderDebug.log(TAG, "home proxy failed site=%s page=%s", siteKey, shortUrl(target));
            return Nano.error(Response.Status.INTERNAL_ERROR, "页面抓取失败");
        }
        String prepared = injectBeforeBodyEnd(prepareHomeHtml(html, target, siteKey, id), homeImageMaterializeScript());
        SpiderDebug.log(TAG, "home proxy site=%s page=%s bytes=%s", siteKey, shortUrl(target), prepared.length());
        Response response = NanoHTTPD.newFixedLengthResponse(Response.Status.OK, "text/html; charset=utf-8", prepared);
        response.addHeader("Cache-Control", "no-store");
        response.addHeader("X-Frame-Options", "SAMEORIGIN");
        response.addHeader("Referrer-Policy", "no-referrer");
        return response;
    }

    private String injectBeforeBodyEnd(String html, String script) {
        if (TextUtils.isEmpty(script)) return html == null ? "" : html;
        String text = html == null ? "" : html;
        int at = text.toLowerCase(Locale.ROOT).lastIndexOf("</body>");
        if (at < 0) return text + script;
        return text.substring(0, at) + script + text.substring(at);
    }

    /** 代理页里补一次懒加载图片物化，避免站点自己的 lazyload 在无同源沙箱里不执行。 */
    private String homeImageMaterializeScript() {
        return "<script>(function(){function fix(){try{"
                + "var nodes=document.querySelectorAll('[data-original],[data-src],[data-lazy-src],[data-bg]');"
                + "for(var i=0;i<nodes.length;i++){var el=nodes[i],u=el.getAttribute('data-original')||el.getAttribute('data-src')||el.getAttribute('data-lazy-src')||el.getAttribute('data-bg');"
                + "if(!u)continue;if(el.tagName==='IMG'&&(!el.src||el.src.indexOf('data:')===0||el.src.indexOf('blank')>=0))el.src=u;"
                + "else if(!el.style.backgroundImage)el.style.backgroundImage='url(\"'+u+'\")';}"
                + "}catch(e){}}if(document.readyState==='loading'){document.addEventListener('DOMContentLoaded',fix);}else{fix();}setTimeout(fix,800);setTimeout(fix,2000);})();</script>";
    }

    /** 临时 HTML 本身：pageId 是能力凭证，浏览器沙箱 iframe 不带 Cookie 也能取到。 */
    private Response homeView(IHTTPSession session) {
        String id = session.getParms().get("p");
        String html = WebPlayerHomeStore.get(id);
        if (TextUtils.isEmpty(html)) return Nano.error(Response.Status.NOT_FOUND, "页面已过期");
        Response response = NanoHTTPD.newFixedLengthResponse(Response.Status.OK, "text/html; charset=utf-8", html);
        response.addHeader("Cache-Control", "no-store");
        response.addHeader("X-Frame-Options", "SAMEORIGIN");
        response.addHeader("Referrer-Policy", "no-referrer");
        return response;
    }

    /**
     * 把抓下来的 DOM 变成可独立展示的临时页面：
     * 1. 去掉原页面的 base/CSP，避免相对资源指错或被 CSP 拦掉；
     * 2. 插入 base，让图片/CSS/脚本继续按真实站点地址解析；
     * 3. 在最前面注入 window.fm / window.fongmi 的 postMessage 桥。
     *
     * 桥只负责把页面调用转给父页面，父页面持有令牌并请求后端；iframe 里没有令牌。
     */
    private String prepareHomeHtml(String html, String baseUrl, String siteKey, String pageId) {
        String clean = html == null ? "" : html;
        clean = clean.replaceAll("(?is)<base\\b[^>]*>", "");
        clean = clean.replaceAll("(?is)<meta[^>]+http-equiv\\s*=\\s*[\"']?content-security-policy[\"']?[^>]*>", "");
        String base = TextUtils.isEmpty(baseUrl) ? "" : baseUrl;
        String injection = (TextUtils.isEmpty(base) ? "" : "<base href=\"" + htmlAttr(base) + "\">")
                + homeBridgeScript(siteKey, pageId) + homeAdblockScript(siteKey);
        String lower = clean.toLowerCase(Locale.ROOT);
        int head = lower.indexOf("<head");
        int insert;
        if (head >= 0) {
            int close = clean.indexOf('>', head);
            insert = close >= 0 ? close + 1 : head;
        } else {
            int body = lower.indexOf("<body");
            insert = body >= 0 ? body : 0;
        }
        if (insert <= 0) return injection + clean;
        return clean.substring(0, insert) + injection + clean.substring(insert);
    }

    private String homeBridgeScript(String siteKey, String pageId) {
        String key = jsString(siteKey == null ? "" : siteKey);
        return "<script>(function(){" +
                "if(window.__wpHomeBridge)return;window.__wpHomeBridge=1;" +
                "var SITE=" + key + ",PAGE_ID=" + jsString(pageId == null ? "" : pageId) + ",seq=0,pending={};" +
                "var PID=PAGE_ID||(/[?&]p=([^&]+)/.exec(location.search)||[])[1]||'';" +
                "function report(level,msg,src,line,col,stack){try{parent.postMessage({__wpHome:1,type:'log',level:level,message:String(msg||''),source:String(src||''),line:line||0,column:col||0,stack:String(stack||'')},'*');}catch(e){}}" +
                "window.addEventListener('error',function(e){report('error',e.message,e.filename,e.lineno,e.colno,e.error&&e.error.stack);});" +
                "window.addEventListener('unhandledrejection',function(e){var r=e.reason;report('unhandledrejection',(r&&(r.message||r))||'','',0,0,r&&r.stack);});" +
                "function current(){try{"
                + "var raw=location.href;if(/\\/webplayer\\/home\\/page/i.test(location.pathname)){"
                + "var m=/[?&]u=([^&]+)/.exec(location.search);if(m){var d=decodeURIComponent(m[1]);if(/^https?:/i.test(d))return d;}}"
                + "var u=document.baseURI||raw;return /^https?:/i.test(u)?u:'';}catch(e){return '';}}" +
                "var lastLoad='';function loaded(){var u=current();if(!u||u===lastLoad)return;lastLoad=u;"
                + "try{parent.postMessage({__wpHome:1,type:'loaded',url:u},'*');}catch(e){}}" +
                "function pollUrl(){var u=current();if(u&&u!==lastLoad)loaded();}" +
                "window.addEventListener('load',loaded);" +
                "window.addEventListener('pageshow',loaded);" +
                "window.addEventListener('hashchange',loaded);" +
                "function unwrap(u){try{if(!u)return '';if(/\\/webplayer\\/home\\/page/i.test(u)){var q=/[?&]u=([^&]+)/.exec(u);if(q){var d=decodeURIComponent(q[1]);if(/^https?:/i.test(d))return d;}}if(/^https?:/i.test(u))return u;}catch(e){}return '';}" +
                "var lastFrame='';function frameReport(){try{var fs=document.querySelectorAll('iframe');for(var i=0;i<fs.length;i++){var u=unwrap(fs[i].src||fs[i].getAttribute('src')||'');if(u&&u!==lastFrame){lastFrame=u;parent.postMessage({__wpHome:1,type:'frame',url:u},'*');}}}catch(e){}}" +
                "window.addEventListener('popstate',loaded);" +
                "window.addEventListener('beforeunload',loaded);" +
                "window.addEventListener('unload',loaded);" +
                "setInterval(pollUrl,400);" +
                "setInterval(frameReport,700);" +
                "window.addEventListener('load',frameReport);" +
                "function hostOf(u){try{var a=document.createElement('a');a.href=u;return (a.hostname||'').toLowerCase();}catch(e){return '';}}" +
                "function grantFrameFullscreen(f){try{if(!f.getAttribute('allowfullscreen'))f.setAttribute('allowfullscreen','');if(!f.getAttribute('allow'))f.setAttribute('allow','fullscreen; autoplay; encrypted-media; picture-in-picture');}catch(e){}}" +
                // 有些站点播放器只给速度/音量/进度，不给全屏按钮。
                // 双击视频优先走浏览器全屏；API 不可用时退化为 CSS 铺满，双击再退出。
                "function pseudoFullscreen(v){try{if(v.__wpPseudo){var o=v.__wpPseudo;for(var k in o)v.style[k]=o[k];v.__wpPseudo=null;document.body.style.overflow='';return;}" +
                "v.__wpPseudo={position:v.style.position,left:v.style.left,top:v.style.top,width:v.style.width,height:v.style.height,zIndex:v.style.zIndex,background:v.style.background,objectFit:v.style.objectFit};" +
                "v.style.position='fixed';v.style.left='0';v.style.top='0';v.style.width='100vw';v.style.height='100vh';v.style.zIndex='99999';v.style.background='#000';v.style.objectFit='contain';v.controls=true;document.body.style.overflow='hidden';}catch(e){}}" +
                "function forceFullscreen(v){try{if(document.fullscreenElement===v||document.webkitFullscreenElement===v){if(document.exitFullscreen)document.exitFullscreen();else if(document.webkitExitFullscreen)document.webkitExitFullscreen();return;}" +
                "var fn=v.requestFullscreen||v.webkitRequestFullscreen||v.webkitEnterFullscreen;" +
                "if(fn){var r=fn.call(v);if(r&&r.catch)r.catch(function(){pseudoFullscreen(v);});return;}pseudoFullscreen(v);}catch(e){pseudoFullscreen(v);}}" +
                "function hookVideoFullscreen(){try{var vs=document.querySelectorAll('video');for(var i=0;i<vs.length;i++){var v=vs[i];if(v.__wpFsHook)continue;v.__wpFsHook=1;" +
                "v.addEventListener('dblclick',function(e){e.preventDefault();e.stopPropagation();forceFullscreen(this);},true);" +
                "v.addEventListener('webkitendfullscreen',function(){},true);}}catch(e){}}" +
                "setInterval(hookVideoFullscreen,800);window.addEventListener('load',hookVideoFullscreen);" +
                "document.addEventListener('keydown',function(e){if(e.key==='Escape'){var vs=document.querySelectorAll('video');for(var i=0;i<vs.length;i++)if(vs[i].__wpPseudo){pseudoFullscreen(vs[i]);break;}}},true);" +
                "function proxyFrames(){try{if(!PID)return;var base=hostOf(current());if(!base)return;var fs=document.querySelectorAll('iframe');for(var i=0;i<fs.length;i++){var f=fs[i];grantFrameFullscreen(f);if(f.getAttribute('data-wp-proxied'))continue;var u=unwrap(f.src||f.getAttribute('src')||'');if(!u||!/^https?:/i.test(u)||/\\/webplayer\\/home\\/page/i.test(u)||hostOf(u)!==base)continue;f.setAttribute('data-wp-proxied','1');f.src='/webplayer/home/page?p='+encodeURIComponent(PID)+'&u='+encodeURIComponent(u);}}catch(e){}}" +
                "setInterval(proxyFrames,700);" +
                "window.addEventListener('load',proxyFrames);" +
                // 落地页“继续访问 / Continue / 続行 / 进入主页”不自动点，父页面永远停在入口页；
                // 只在这种网关页自动点一次，普通列表/详情页不碰。
                // 网关页的“继续访问”是 <button name=continueBtn>，页面脚本自己写 location.href='/enter'；
                // 在代理域里这段脚本只会跳到本站的 /enter 并把 cookie 写错域。捕获阶段拦住它，
                // 直接把目标换算成站点真实的 /enter 地址交给父页面重新代理。
                "document.addEventListener('click',function(e){try{var n=e.target;while(n&&n.nodeName!=='BUTTON')n=n.parentNode;" +
                "if(!n||String(n.name||'')!=='continueBtn')return;e.preventDefault();e.stopPropagation();" +
                "var base=current();if(!/^https?:/i.test(base))return;var u=new URL('/enter',base).href;" +
                "parent.postMessage({__wpHome:1,type:'visited',url:u},'*');}catch(x){}},true);" +
                                "var autoEnterDone=false;function autoEnter(){try{if(autoEnterDone)return;" +
                "var txt=String((document.body&&document.body.innerText)||'');" +
                "if(!(/\\/enter/i.test(location.pathname))&&!/(继续访问|进入主页|Continue to enter|Please click|続行)/i.test(txt))return;" +
                "var es=document.querySelectorAll('a,button');" +
                "for(var i=0;i<es.length;i++){var el=es[i];var t=String(el.innerText||el.textContent||'').replace(/\\s+/g,'');" +
                "if(!/(继续访问|Continue|続行|进入主页)/i.test(t))continue;" +
                "autoEnterDone=true;" +
                "if(el.tagName==='A'&&/^https?:/i.test(el.href)){parent.postMessage({__wpHome:1,type:'visited',url:el.href},'*');}" +
                "else{try{el.click();}catch(e){}}" +
                "return;}}catch(e){}}" +
                "setTimeout(autoEnter,900);setTimeout(autoEnter,2200);" +
                "document.addEventListener('submit',function(e){var a=e.target&&e.target.action;if(!a)return;reportVisit(String(a));blockNav(e);},true);" +
                // window 捕获阶段先于页面内的 clickGuard。站点经常在 document 捕获里先
                // preventDefault/stopPropagation，再自己 location.href；不能在 click 里看
                // defaultPrevented 就放弃上报，否则父容器永远不知道点了哪个链接。
                "var lastVisit='';function reportVisit(u){if(!u||!/^https?:/i.test(u)||u===lastVisit)return;lastVisit=u;"
                + "try{parent.postMessage({__wpHome:1,type:'visited',url:u},'*');}catch(x){}}"
                + "function linkOf(e){var n=e.target;"
                + "while(n&&n.nodeType===1){"
                + "var raw='';try{raw=n.getAttribute('href')||n.getAttribute('data-href')||n.getAttribute('data-url')||n.getAttribute('formaction')||'';}catch(x){}"
                // href 本身是 javascript:void(0) / # 时，真正的地址在 onclick/onmousedown 里；
                // 必须解析 window.open('...') 和 location.href='...'，否则广告弹窗会漏拦。
                + "if(raw&&/^javascript:/i.test(raw)){var js=raw.replace(/^javascript:/i,'');var jm=js.match(/(?:window\\.open\\s*\\(\\s*|(?:location\\.href|location)\\s*[=:]\\s*)['\"]([^'\"]+)['\"]/i);raw=jm?jm[1]:'';}"
                + "if(!raw||raw==='#'){var oc='';try{oc=n.getAttribute('onclick')||n.getAttribute('onmousedown')||'';}catch(x){}"
                + "var m=oc.match(/(?:window\\.open\\s*\\(\\s*|(?:location\\.href|location)\\s*[=:]\\s*)['\"]([^'\"]+)['\"]/i);raw=m?m[1]:'';}"
                + "if(raw){var u='';try{u=new URL(raw,n.baseURI||location.href).href;}catch(x){}"
                + "if(/^https?:/i.test(u))return u;}n=n.parentNode;}"
                + "return null;}"
                // 只上报不阻断时，站点自己的 click/pointerdown 处理器仍会执行 location.href 或 window.open；
                // 这里必须在 window 捕获阶段同时阻断默认行为和事件传播，广告才真正拦得住。
                + "function blockNav(e){try{e.preventDefault();}catch(x){}try{e.stopPropagation();}catch(x){}try{if(e.stopImmediatePropagation)e.stopImmediatePropagation();}catch(x){}}"
                // 不能一按下就上报：手机上手指按到链接后滑动列表，父容器会立刻当单击切页。
                // 先记录候选链接，移动超过 8px 或超过 800ms 就取消；短按松手才上报并阻断。
                + "var navDown=null,lastNavAt=0,lastNavMoved=false;"
                + "function navStart(e){if(e.button!==0||e.metaKey||e.ctrlKey||e.shiftKey||e.altKey)return;var u=linkOf(e);if(!u)return;lastNavMoved=false;navDown={u:u,x:e.clientX,y:e.clientY,t:Date.now(),id:e.pointerId};}"
                + "function navMove(e){if(!navDown)return;if(navDown.id!==undefined&&e.pointerId!==undefined&&navDown.id!==e.pointerId)return;"
                + "if(Math.abs(e.clientX-navDown.x)>8||Math.abs(e.clientY-navDown.y)>8){navDown.moved=true;lastNavMoved=true;}}"
                + "function navEnd(e){if(!navDown)return;var d=navDown;navDown=null;"
                + "if(d.moved||Date.now()-d.t>800){lastNavMoved=true;return;}lastNavAt=Date.now();lastNavMoved=false;reportVisit(d.u);blockNav(e);}"
                + "function navCancel(){if(navDown)lastNavMoved=true;navDown=null;}"
                + "function navClick(e){if(e.button!==0||e.metaKey||e.ctrlKey||e.shiftKey||e.altKey)return;"
                + "if(Date.now()-lastNavAt<500){blockNav(e);return;}if(lastNavMoved){lastNavMoved=false;blockNav(e);return;}"
                + "var u=linkOf(e);if(!u)return;reportVisit(u);blockNav(e);}"
                + "window.addEventListener('pointerdown',navStart,true);"
                + "window.addEventListener('pointermove',navMove,true);"
                + "window.addEventListener('pointerup',navEnd,true);"
                + "window.addEventListener('pointercancel',navCancel,true);"
                + "window.addEventListener('click',navClick,true);" +
                // 站点脚本不经过点击事件、直接 window.open 外站时，事件捕获也拦不到；
                // 这里在页面脚本执行前替换 window.open，跨域目标只上报并返回 null。
                "function sameHost(u){var b=hostOf(current()),t=hostOf(u);return !b||!t||t===b||t.slice(-(b.length+1))==='.'+b;}"
                + "var __wpOpen=window.open;window.open=function(u){try{var a=new URL(u,location.href).href;"
                + "if(/^https?:/i.test(a)&&!sameHost(a)){reportVisit(a);return null;}}catch(x){}return __wpOpen.apply(window,arguments);};"
                + "function call(method,args){return new Promise(function(resolve,reject){" +
                "var id=String(++seq),timer=setTimeout(function(){delete pending[id];reject(new Error('后端没有响应'));},30000);" +
                "pending[id]={resolve:resolve,reject:reject,timer:timer};" +
                "try{parent.postMessage({__wpHome:1,type:'call',id:id,method:method,args:args||[]},'*');}" +
                "catch(e){clearTimeout(timer);delete pending[id];reject(e);}});}" +
                "window.addEventListener('message',function(e){var d=e.data;if(!d||d.__wpHome!==1)return;" +
                "if(d.type==='frame'||d.type==='visited'||d.type==='loaded'||d.type==='log'){try{parent.postMessage(d,'*');}catch(x){}}" +
                "if(d.type!=='reply')return;" +
                "var p=pending[d.id];if(!p)return;clearTimeout(p.timer);delete pending[d.id];" +
                "if(d.ok)p.resolve(d.data);else p.reject(new Error(d.error||'操作失败'));});" +
                "function noop(){return Promise.resolve({});}" +
                "var fongmi={theme:{info:function(){return Promise.resolve({});}}," +
                "vod:{home:function(o){return call('vod.home',[o||{}]);},category:function(t,p,o){return call('vod.category',[t,p||1,o||{}]);},detail:function(o){return call('vod.detail',[o||{}]);}}," +
                "player:{playVod:function(s,v,t,p,o){return call('player.playVod',[s,v,t,p,o||{}]);}}," +
                "navigation:{openDetail:function(o){return call('navigation.openDetail',[o||{}]);},openNativeDetail:function(o){return call('navigation.openDetail',[o||{}]);},back:function(){return call('navigation.back',[]);},reload:function(){return call('navigation.reload',[]);}}," +
                "app:{search:function(w,o){return call('app.search',[w,o||{}]);},openVod:noop,openSite:noop,openSetting:noop}," +
                "site:{info:function(){return Promise.resolve({key:SITE,name:SITE,homePage:document.baseURI||location.href});}},config:{info:noop}," +
                "favorite:{status:noop,set:noop},history:{item:noop},person:{open:noop},image:{preview:noop,save:noop}," +
                "recommendation:{open:noop,info:noop,feedback:noop},external:{open:noop},episode:{info:noop}," +
                "ui:{getViewport:function(){return Promise.resolve({width:innerWidth,height:innerHeight,top:0,left:0,scale:1});}}," +
                "ext:{log:noop,toast:noop},cache:{get:noop,set:noop,del:noop},device:{info:noop},pan:{check:noop,play:noop}};" +
                "window.fongmi=fongmi;" +
                "window.fm={vodHome:fongmi.vod.home,vodCategory:fongmi.vod.category,vodDetail:fongmi.vod.detail,vod:fongmi.player.playVod,vodInline:fongmi.player.playVod," +
                "themeInfo:fongmi.theme.info,openDetail:fongmi.navigation.openDetail,openNativeDetail:fongmi.navigation.openNativeDetail," +
                "back:fongmi.navigation.back,reload:fongmi.navigation.reload,search:fongmi.app.search,openVod:noop,openSite:noop," +
                "openLive:noop,openKeep:noop,openSetting:noop,history:noop,favoriteStatus:noop,favoriteSet:noop,detailHistory:noop," +
                "person:fongmi.person,image:fongmi.image,recommendation:fongmi.recommendation,external:fongmi.external,episode:fongmi.episode," +
                "ui:fongmi.ui,site:fongmi.site.info,config:fongmi.config.info,device:fongmi.device.info,ext:fongmi.ext,cache:fongmi.cache," +
                "req:function(){return Promise.reject(new Error('network bridge unavailable'));},ctrl:noop,stat:noop,preloadArtwork:noop};" +
                "try{parent.postMessage({__wpHome:1,type:'ready'},'*');}catch(e){}" +
                "})();</script>";
    }

    /**
     * 代理页里恢复站点的广告过滤扩展；启用/禁用仍由 WebHome 设置控制，
     * 这里不自己造规则，也不再额外塞一个跨域 href 隐藏脚本。
     */
    private String homeAdblockScript(String siteKey) {
        if (TextUtils.isEmpty(siteKey)) return "";
        try {
            com.fongmi.android.tv.web.ext.WebHomeExtensionRegistry registry =
                    com.fongmi.android.tv.web.ext.WebHomeExtensionRegistry.get();
            StringBuilder script = new StringBuilder();
            for (com.fongmi.android.tv.web.ext.WebHomeExtension extension : registry.get(siteKey)) {
                if (extension == null || !registry.isExtensionEnabled(extension)) continue;
                if (!extension.getId().toLowerCase(Locale.ROOT).contains("adblock")) continue;
                script.append('\n').append(extension.script(siteKey));
            }
            if (script.length() == 0) return "";
            return "<script>" + script + "</script>";
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "home adblock inject failed site=%s error=%s", siteKey, e.getMessage());
            return "";
        }
    }

    private String htmlAttr(String value) {
        return value.replace("&", "&amp;").replace("\"", "&quot;").replace("<", "&lt;").replace(">", "&gt;");
    }

    private String jsString(String value) {
        return "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"").replace("\r", "\\r").replace("\n", "\\n") + "\"";
    }

    /** 请求头既可以直接由 h 传 JSON，也可以由 hk 指向手机端暂存的头，后者不会把 Cookie 暴露给浏览器。 */
    private String headerParam(IHTTPSession session) {
        String direct = session.getParms().get("h");
        if (!TextUtils.isEmpty(direct)) return direct;
        return WebPlayerHeaderStore.get(currentToken(), session.getParms().get("hk"));
    }

    /**
     * 网页端播放历史/收藏的读写。数据存手机端偏好，局域网内任一浏览器都能读到同一份；
     * 前端仍保留 localStorage 作断网缓存，真正写入时以这里为准。
     */
    private Response library(IHTTPSession session, Map<String, String> files, String token) throws Exception {
        String kind = session.getParms().get("kind");
        if (!"history".equals(kind) && !"favorites".equals(kind)) {
            return Nano.error(Response.Status.BAD_REQUEST, "kind must be history or favorites");
        }
        android.content.SharedPreferences prefs = storePrefs(token);
        String method = session.getMethod() == null ? "" : session.getMethod().name();
        if ("GET".equals(method)) {
            String list = prefs.getString(kind, "[]");
            // 旧版把历史写在全局偏好里，只迁一次；否则用户清空后下次读取又会把旧数据带回来。
            String migratedKey = "legacy_migrated_" + kind;
            if (!prefs.getBoolean(migratedKey, false)) {
                String legacy = App.get().getSharedPreferences(LEGACY_LIBRARY_PREF, 0).getString(kind, "[]");
                if (!TextUtils.isEmpty(legacy) && !"[]".equals(legacy)) {
                    list = legacy;
                    prefs.edit().putString(kind, legacy).apply();
                }
                prefs.edit().putBoolean(migratedKey, true).apply();
            }
            return json("{\"list\":" + list + "}");
        }
        if (!"POST".equals(method)) return Nano.error(Response.Status.METHOD_NOT_ALLOWED, "Method not allowed");
        String body = files.get("postData");
        if (TextUtils.isEmpty(body) || body.length() > 2 * 1024 * 1024) {
            return Nano.error(Response.Status.BAD_REQUEST, "Invalid library body");
        }
        com.google.gson.JsonObject root = com.google.gson.JsonParser.parseString(body).getAsJsonObject();
        com.google.gson.JsonArray list = root.getAsJsonArray("list");
        if (list == null) return Nano.error(Response.Status.BAD_REQUEST, "Missing list");
        if (list.size() > 200) {
            com.google.gson.JsonArray trimmed = new com.google.gson.JsonArray();
            for (int i = 0; i < 200; i++) trimmed.add(list.get(i));
            list = trimmed;
        }
        prefs.edit().putString(kind, list.toString()).apply();
        SpiderDebug.log(TAG, "library saved kind=%s size=%s", kind, list.size());
        return json("{\"ok\":true}");
    }

    /**
     * 网页端设置/站点/倍速等键值存储。按令牌哈希分区：同一个令牌共享一份，
     * 换令牌就是另一份；令牌本身不落库，只存哈希。
     */
    private Response store(IHTTPSession session, Map<String, String> files, String token) throws Exception {
        android.content.SharedPreferences prefs = storePrefs(token);
        String method = session.getMethod() == null ? "" : session.getMethod().name();
        if ("GET".equals(method)) {
            com.google.gson.JsonObject data = new com.google.gson.JsonObject();
            for (String key : STORE_KEYS) {
                String value = prefs.getString(key, null);
                if (TextUtils.isEmpty(value)) continue;
                try {
                    data.add(key, com.google.gson.JsonParser.parseString(value));
                } catch (Throwable ignored) {
                }
            }
            com.google.gson.JsonObject root = new com.google.gson.JsonObject();
            root.add("data", data);
            return json(root.toString());
        }
        if (!"POST".equals(method)) return Nano.error(Response.Status.METHOD_NOT_ALLOWED, "Method not allowed");
        String body = files.get("postData");
        if (TextUtils.isEmpty(body) || body.length() > 512 * 1024) {
            return Nano.error(Response.Status.BAD_REQUEST, "Invalid store body");
        }
        com.google.gson.JsonObject root = com.google.gson.JsonParser.parseString(body).getAsJsonObject();
        String key = root.has("key") ? root.get("key").getAsString() : "";
        boolean allowed = false;
        for (String one : STORE_KEYS) if (one.equals(key)) allowed = true;
        if (!allowed || !root.has("value")) return Nano.error(Response.Status.BAD_REQUEST, "Invalid store key");
        String value = root.get("value").toString();
        if (value.length() > 256 * 1024) return Nano.error(Response.Status.BAD_REQUEST, "Store value too large");
        prefs.edit().putString(key, value).apply();
        SpiderDebug.log(TAG, "store saved key=%s bytes=%s", key, value.length());
        return json("{\"ok\":true}");
    }

    /** 令牌哈希只用来给偏好文件命名，不能反推出令牌。 */
    private android.content.SharedPreferences storePrefs(String token) throws Exception {
        java.security.MessageDigest digest = java.security.MessageDigest.getInstance("SHA-256");
        byte[] bytes = digest.digest(token.getBytes(StandardCharsets.UTF_8));
        StringBuilder id = new StringBuilder(32);
        for (int i = 0; i < 16; i++) id.append(String.format(Locale.US, "%02x", bytes[i]));
        return App.get().getSharedPreferences(STORE_PREF + id, 0);
    }

    /** 令牌来源：query 的 k，或上一轮下发的 Cookie。 */
    private String tokenOf(IHTTPSession session) {
        String value = session.getParms().get("k");
        if (!TextUtils.isEmpty(value)) return value.trim();
        String cookie = session.getHeaders().get("cookie");
        if (TextUtils.isEmpty(cookie)) return "";
        for (String part : cookie.split(";")) {
            String[] pair = part.trim().split("=", 2);
            if (pair.length == 2 && COOKIE.equals(pair[0])) return pair[1].trim();
        }
        return "";
    }

    /** 当前请求令牌；静态资源等早于鉴权的路径回落到首选令牌。 */
    private String currentToken() {
        String token = REQUEST_TOKEN.get();
        return TextUtils.isEmpty(token) ? WebPlayerToken.get() : token;
    }

    private Response unauthorized() {
        Response response = NanoHTTPD.newFixedLengthResponse(Response.Status.UNAUTHORIZED,
                "text/html; charset=utf-8",
                "<meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width,initial-scale=1\"><title>webhtv网页播放器</title><p>webhtv网页播放器：令牌无效或已过期。</p><p>请在手机端 更多 → 网播服务 里复制最新链接。</p>");
        response.addHeader("Cache-Control", "no-store");
        return response;
    }

    /** 服务未开启时的提示页：用纯文本 HTML，不依赖任何静态资源，保证一定能显示出来。 */
    private Response disabled() {
        Response response = NanoHTTPD.newFixedLengthResponse(Response.Status.FORBIDDEN,
                "text/html; charset=utf-8",
                "<meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">"
                        + "<title>webhtv网页播放器</title>"
                        + "<body style=\"background:#0f1216;color:#e6e9ef;font:15px/1.6 -apple-system,system-ui,sans-serif;padding:24px\">"
                        + "<p>webhtv网页播放器未开启。</p><p>请在手机端 App 里打开 更多 → 网播服务，开启服务后再访问。</p></body>");
        response.addHeader("Cache-Control", "no-store");
        return response;
    }

    private Response page() {
        return serve("webplayer/index.html", "text/html; charset=utf-8", true);
    }

    /** 静态资源名只允许字母数字与 . - _ /，避免越权读到 assets 下别的文件。 */
    private Response asset(String name) {
        if (TextUtils.isEmpty(name) || !name.matches("[A-Za-z0-9._/-]+") || name.contains("..")) {
            SpiderDebug.log(TAG, "asset rejected: %s", name);
            return Nano.error(Response.Status.FORBIDDEN, "Forbidden");
        }
        return serve("webplayer/" + name, mimeOf(name), false);
    }

    /** 海阔视图的页面资源（hiker-view 那一套），文件名规则与网页端资源一致。 */
    private Response hikerAsset(String name) {
        if (TextUtils.isEmpty(name)) name = "index.html";
        if (!name.matches("[A-Za-z0-9._/-]+") || name.contains("..")) {
            SpiderDebug.log(TAG, "hiker asset rejected: %s", name);
            return Nano.error(Response.Status.FORBIDDEN, "Forbidden");
        }
        return serve("hiker-view/" + name, mimeOf(name), false);
    }

    /** 每个（令牌 + 源）一份会话：网页端和海阔视图共用同一套页面栈，刷新页面不丢当前位置。 */
    private static final java.util.Map<String, com.fongmi.android.tv.plugin.hiker.HikerPageSession> HIKER_SESSIONS =
            new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * 网页端的海阔视图数据接口。
     *
     * <p>网页端不自己实现规则解析：这里就是手机端 {@code HikerPageSession} 的同一条通道，
     * 页面（hiker-view）在浏览器里跑，取数与点击全回到这台手机上执行，与手机端看到的内容一致。
     *
     * <p>{@code ac} 取值与页面里的调用一一对应：open / state / refresh / back / more / click / change。
     */
    private Response hiker(IHTTPSession session) {
        String ac = session.getParms().get("ac");
        String siteKey = session.getParms().get("site");
        if (TextUtils.isEmpty(siteKey)) return jsonError(Response.Status.BAD_REQUEST, "缺少源标识");
        com.fongmi.android.tv.bean.Site site = siteOf(session, siteKey);
        if (site == null || TextUtils.isEmpty(site.getApi())) {
            return jsonError(Response.Status.BAD_REQUEST, "源不存在或已被移除");
        }
        if (!com.fongmi.android.tv.plugin.hiker.HikerSpider.matches(site.getApi())) {
            return jsonError(Response.Status.BAD_REQUEST, "这个源不是海阔小程序");
        }
        String mapKey = currentToken() + "|" + siteKey;
        com.fongmi.android.tv.plugin.hiker.HikerPageSession page = HIKER_SESSIONS.get(mapKey);
        if (page == null) {
            page = com.fongmi.android.tv.plugin.hiker.HikerPageSession.attach(siteKey, site.getApi());
            HIKER_SESSIONS.put(mapKey, page);
        }
        try {
            org.json.JSONObject result;
            switch (ac == null ? "" : ac) {
                case "open": {
                    // 会话里还有栈（浏览器重新加载页面）就接着那一页，否则从首页开始。
                    result = page.resume();
                    break;
                }
                case "state":
                    result = page.state();
                    break;
                case "refresh":
                    result = page.refresh();
                    break;
                case "back":
                    result = page.back();
                    break;
                case "more":
                    result = page.more();
                    break;
                case "click":
                    result = page.click(parseInt(session.getParms().get("index"), -1), session.getParms().get("value"));
                    break;
                case "change":
                    result = page.change(parseInt(session.getParms().get("index"), -1), session.getParms().get("value"));
                    break;
                case "menu":
                    result = page.menu(parseInt(session.getParms().get("index"), -1));
                    break;
                case "drop":
                    // 浏览器关掉这一页：会话连同页面栈一起丢掉，下次进来从首页开始。
                    HIKER_SESSIONS.remove(mapKey);
                    com.fongmi.android.tv.plugin.hiker.HikerPageSession.release(siteKey);
                    result = new org.json.JSONObject();
                    result.put("ok", true);
                    break;
                default:
                    return jsonError(Response.Status.BAD_REQUEST, "未知操作：" + ac);
            }
            // 安卓侧靠 shouldInterceptRequest 给 WebView 里的图片重发请求，浏览器没有这个钩子，
            // 防盗链图床直连一律 403。把封面统一换成代取地址，前端拿到就是能显示的图。
            proxyPics(result, siteKey);
            Response response = json(result == null ? "{}" : result.toString());
            response.addHeader("Cache-Control", "no-store");
            return response;
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "hiker ac=%s site=%s failed: %s", ac, siteKey, e.toString());
            return jsonError(Response.Status.INTERNAL_ERROR, "规则执行失败：" + e.getMessage());
        }
    }

    /** 按站点 key 取源：带 configKey 时从那份站点目录里找，否则用 App 当前源。 */
    private com.fongmi.android.tv.bean.Site siteOf(IHTTPSession session, String siteKey) {
        try {
            // session 为 null 是内部调用（代取封面只需要站点的 api），此时无从取 configKey，走当前源目录。
            String configKey = session == null ? null : session.getParms().get("configKey");
            if (!TextUtils.isEmpty(configKey)) {
                com.fongmi.android.tv.api.config.VodSiteCatalog.Catalog catalog =
                        com.fongmi.android.tv.api.config.VodSiteCatalog.database().load(configKey);
                com.fongmi.android.tv.bean.Site site = catalog == null ? null : catalog.find(siteKey);
                if (site != null) return site;
            }
            return com.fongmi.android.tv.api.config.VodConfig.get().getSite(siteKey);
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "siteOf failed key=%s err=%s", siteKey, e.getMessage());
            return null;
        }
    }

    /**
     * 海阔视图封面/图集代取：{@code ?u=<图片地址>&site=<源标识>}。
     *
     * <p>规则站的图床几乎都校验 UA/Referer，浏览器拿不到规则里写的那套头，直连一律 403，
     * 网页端的海阔视图就会整屏白封面 / 黑图。手机端是 {@code WebViewClient.shouldInterceptRequest}
     * 由宿主重发请求，浏览器这层没有对应钩子，只能由服务端代取。
     *
     * <p>取图与 {@code @js=} 解密直接复用宿主那条已经跑通的链
     * （{@code HikerImageModel} → {@code HikerImageLoader}）：UA/Referer 的取值顺序、解密脚本里
     * {@code $.require("deimg?rule=…")} 需要的规则上下文、密文/明文长度与耗时取证都在那一处。
     * 以前这里自己取图、自己解密，同一个「取一张规则图」的动作在手机端和网页端各写了一份，
     * 行为与日志对不上，出问题只能靠猜。
     */
    private Response hikerPic(IHTTPSession session) {
        long started = System.currentTimeMillis();
        // 地址后面可能挂着 {@code @js=} 解密脚本：整串丢给 OkHttp 会把脚本当 URL 尾串发出去、
        // 图床直接拒；必须先拆成「净地址 + 头 + 脚本」三份。
        String raw = session.getParms().get("u");
        if (!isHttp(raw)) return Nano.error(Response.Status.BAD_REQUEST, "Bad url");
        String siteKey = session.getParms().get("site");
        String target = com.fongmi.hiker.engine.HikerEngine.urlOfLink(raw);
        // 同一张图并发只取一次、只解一次：浏览器重排/重试会把同一张图并行请求好几遍，
        // 而一张漫画图在实机上动辄几十秒，重复取图等于自己把连接配额耗光（图集一直黑着）。
        byte[] plain = HikerPicCache.get(raw, () -> hikerPicBytes(siteKey, raw));
        if (plain == null || plain.length == 0) {
            SpiderDebug.log(TAG, "hikerPic 没有取到图片 url=%s cost=%dms", shortUrl(target),
                    System.currentTimeMillis() - started);
            return Nano.error(Response.Status.NOT_FOUND, "Image unavailable");
        }
        // 解出来的字节按字节头定格式，不信服务端 mime（密文那会儿给的 mime 没有参考价值）。
        String mime = com.fongmi.android.tv.plugin.hiker.HikerImageTranscoder.sniffMime(plain);
        if (TextUtils.isEmpty(mime) || "image/heic".equals(mime) || "image/heif".equals(mime)) {
            // 浏览器不认 HEIC/HEIF（聚合听书这类字节图床的封面就是 heic），改后缀会被签名挡成 403，
            // 只能由服务端解一次、回 JPEG。手机端同一条兜底在 HikerViewPanel.intercept 里；
            // 这里连「宁可显示错图」的兜底都不要：交一张浏览器解不了的 heic，界面上就是一块黑。
            byte[] jpeg = com.fongmi.android.tv.plugin.hiker.HikerImageTranscoder.toJpeg(plain, target);
            if (jpeg != null && jpeg.length > 0) {
                SpiderDebug.log(TAG, "hikerPic HEIC 转 JPEG url=%s len=%d->%d", shortUrl(target),
                        plain.length, jpeg.length);
                plain = jpeg;
                mime = "image/jpeg";
            } else if (TextUtils.isEmpty(mime)) {
                SpiderDebug.log(TAG, "hikerPic 取到的字节不是图片 url=%s len=%d", shortUrl(target), plain.length);
                return Nano.error(Response.Status.NOT_FOUND, "Not an image");
            }
        }
        Response response = NanoHTTPD.newFixedLengthResponse(status(200), mime,
                new java.io.ByteArrayInputStream(plain), plain.length);
        response.addHeader("Cache-Control", "max-age=86400");
        SpiderDebug.log(TAG, "hikerPic 下发 mime=%s len=%d cost=%dms url=%s", mime, plain.length,
                System.currentTimeMillis() - started, shortUrl(target));
        return response;
    }

    /**
     * 取一张规则图并按它自带的 {@code @js=} 脚本解密（两步都在 {@code HikerImageLoader} 里）。
     *
     * <p>头按海阔 {@code GlideUtil.getGlideUrl} 的语义来：UA 用规则 UA，{@code @headers=} 里的头
     * 逐个带上，Referer 取 {@code HikerImageHeaders}（{@code @Referer=} 登记为空表示<b>不发</b> Referer）。
     */
    private byte[] hikerPicBytes(String siteKey, String raw) {
        String target = com.fongmi.hiker.engine.HikerEngine.urlOfLink(raw);
        if (!isHttp(target)) return null;
        String js = com.fongmi.hiker.engine.HikerEngine.jsOfLink(raw);
        Map<String, String> headers = new LinkedHashMap<>();
        String ua = hikerUa(siteKey);
        headers.put("User-Agent", TextUtils.isEmpty(ua) ? "Mozilla/5.0" : ua);
        Map<String, String> suffixHeaders = com.fongmi.hiker.engine.HikerEngine.headersOfLink(raw);
        if (suffixHeaders != null) {
            for (Map.Entry<String, String> entry : suffixHeaders.entrySet()) {
                if (TextUtils.isEmpty(entry.getKey()) || entry.getValue() == null) continue;
                if ("User-Agent".equalsIgnoreCase(entry.getKey())) continue;
                headers.put(entry.getKey(), entry.getValue());
            }
        }
        String referer = suffixHeaders == null ? "" : suffixHeaders.get("Referer");
        if (TextUtils.isEmpty(referer)) referer = com.fongmi.hiker.engine.HikerImageHeaders.referer(target);
        if (!TextUtils.isEmpty(referer)) headers.put("Referer", referer);
        return hikerPicDownload(new HikerImageModel(target, headers, js), target);
    }

    /** 复用宿主图片下载器（同一条 OkHttp 客户端 + 同一套解密）。它在取图/解密两端都自带耗时日志。 */
    private byte[] hikerPicDownload(HikerImageModel model, String target) {
        try {
            com.bumptech.glide.load.model.ModelLoader.LoadData<HikerImageBytes> data =
                    new HikerImageLoader().buildLoadData(model, -1, -1, new com.bumptech.glide.load.Options());
            if (data == null || data.fetcher == null) return null;
            final byte[][] holder = new byte[1][];
            data.fetcher.loadData(com.bumptech.glide.Priority.NORMAL,
                    new com.bumptech.glide.load.data.DataFetcher.DataCallback<HikerImageBytes>() {
                        @Override
                        public void onDataReady(HikerImageBytes bytes) {
                            holder[0] = bytes == null ? null : bytes.getBytes();
                        }

                        @Override
                        public void onLoadFailed(@NonNull Exception e) {
                            SpiderDebug.log(TAG, "hikerPic 下载失败 url=%s err=%s", shortUrl(target), e.toString());
                        }
                    });
            return holder[0];
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "hikerPic 下载异常 url=%s err=%s", shortUrl(target), e.toString());
            return null;
        }
    }

    /** 规则 UA（与手机端 {@code HikerViewPanel.ruleUa} 同一条取值顺序）：header 里的优先，其次顶层 ua。 */
    private String hikerUa(String siteKey) {
        try {
            if (TextUtils.isEmpty(siteKey)) return "";
            Site site = siteOf(null, siteKey);
            if (site == null || TextUtils.isEmpty(site.getApi())) return "";
            org.json.JSONObject rule = com.fongmi.android.tv.plugin.hiker.HikerSiteStore.rule(
                    com.fongmi.android.tv.plugin.hiker.HikerSpider.siteIdOf(site.getApi()));
            if (rule == null) return "";
            org.json.JSONObject header = rule.optJSONObject("header");
            String ua = header == null ? "" : header.optString("User-Agent", "");
            if (TextUtils.isEmpty(ua)) ua = rule.optString("ua", "");
            return ua == null ? "" : ua.trim();
        } catch (Throwable e) {
            return "";
        }
    }

    /** 把结果里条目的封面换成本机的代取地址，前端不用改动。 */
    private void proxyPics(org.json.JSONObject result, String siteKey) throws org.json.JSONException {
        if (result == null) return;
        String token = currentToken();
        org.json.JSONArray items = result.optJSONArray("items");
        if (items != null) {
            for (int i = 0; i < items.length(); i++) {
                org.json.JSONObject item = items.optJSONObject(i);
                if (item == null) continue;
                item.put("pic", proxiedPic(item.optString("pic"), siteKey, token));
                // 有的规则把封面写在 img 而不是 pic（聚合听书的书卡就是 {img: cover}），
                // 只改 pic 的话浏览器仍会直连图床：403/HEIC 一律白封面。
                String img = item.optString("img");
                if (isHttp(img)) item.put("img", proxiedPic(img, siteKey, token));
            }
        }
        // 图集（pics://）的每组图也在这里换成本机代取地址：浏览器没有 WebView 的
        // shouldInterceptRequest，拿到的又是「图床直链 + @js= 解密脚本」，直连一律防盗链 403，
        // 而 @js= 也只有走 hikerPic 才会被执行（漫画要按它切条重排）。以前只改 items[].pic，
        // 漫画页于是 54 张全白（日志实证：pics 下发后浏览器一次图床请求都没有）。
        org.json.JSONArray pics = result.optJSONArray("pics");
        if (pics != null) {
            for (int i = 0; i < pics.length(); i++) {
                String raw = pics.optString(i);
                if (!isHttp(raw)) continue;
                // 首屏几张先排上后台取图：浏览器一次只开几条连接、还要等它自己那一轮请求，
                // 这里先起跑能把「第一眼就是黑屏」压掉；浏览器随后发出的同一张请求会合并到
                // 这一份正在飞的加载上（HikerPicCache 按地址去重），不会多取一次。
                if (i < HIKER_PIC_PREFETCH) HikerPicCache.prefetch(raw, () -> hikerPicBytes(siteKey, raw));
                pics.put(i, proxiedPic(raw, siteKey, token));
            }
        }
        // 详情/播放入口也带一张封面（{ok,vod,episode,name,pic}），同样要走代取。
        String pic = result.optString("pic");
        if (isHttp(pic)) result.put("pic", proxiedPic(pic, siteKey, token));
    }

    private String proxiedPic(String pic, String siteKey, String token) {
        if (!isHttp(pic)) return pic;
        StringBuilder sb = new StringBuilder(HIKER_PIC).append("?u=").append(URLEncoder.encode(pic, StandardCharsets.UTF_8));
        if (!TextUtils.isEmpty(siteKey)) sb.append("&site=").append(URLEncoder.encode(siteKey, StandardCharsets.UTF_8));
        if (!TextUtils.isEmpty(token)) sb.append("&k=").append(URLEncoder.encode(token, StandardCharsets.UTF_8));
        return sb.toString();
    }

    private Response serve(String path, String mime, boolean withCookie) {
        try {
            InputStream input = Asset.open(path);
            if (input == null) throw new IOException("asset missing: " + path);
            Response response = NanoHTTPD.newFixedLengthResponse(Response.Status.OK, mime, input, -1);
            response.addHeader("Cache-Control", "no-store");
            if (withCookie) response.addHeader("Set-Cookie", COOKIE + "=" + currentToken() + "; Path=" + PATH + "; HttpOnly; SameSite=Lax");
            return response;
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "serve %s failed: %s", path, e.getMessage());
            return Nano.error(Response.Status.NOT_FOUND, "Not found");
        }
    }

    private String mimeOf(String name) {
        String lower = name.toLowerCase(Locale.US);
        if (lower.endsWith(".html")) return "text/html; charset=utf-8";
        if (lower.endsWith(".js")) return "application/javascript; charset=utf-8";
        if (lower.endsWith(".css")) return "text/css; charset=utf-8";
        if (lower.endsWith(".mp4") || lower.endsWith(".m4v")) return "video/mp4";
        if (lower.endsWith(".webm")) return "video/webm";
        if (lower.endsWith(".mkv")) return "video/x-matroska";
        if (lower.endsWith(".mov")) return "video/quicktime";
        if (lower.endsWith(".ts")) return "video/mp2t";
        if (lower.endsWith(".flv")) return "video/x-flv";
        if (lower.endsWith(".svg")) return "image/svg+xml";
        if (lower.endsWith(".png")) return "image/png";
        if (lower.endsWith(".ico")) return "image/x-icon";
        return "application/octet-stream";
    }

    /**
     * 数据接口：原样转发到本机 /vod/api（去掉 k 参数，避免令牌进日志）。
     * 走 loopback 而不是直接调 VodApi，是为了让两条链路完全隔离：
     * 网关逻辑只有一份，网播这边不复制任何解析代码。
     */
    private Response api(IHTTPSession session) throws IOException {
        // 直播和本地文件不走站点网关，直接由手机端出数据。
        String ac = session.getParms().get("ac");
        // 网页端自己的来源屏蔽（只作用于网播，不改手机端的来源屏蔽）：
        // 被屏蔽的站点既不出现在列表里，也不能靠手拼 URL 去调它的接口。
        String requestKey = session.getParms().get("key");
        if (WebPlayerSettings.isSiteBlocked(requestKey)) {
            return json("{\"error\":\"该站点已在网播服务里被屏蔽\"}");
        }
        // 站点记忆：网页端选站后存到手机端，换链接/换浏览器打开也能恢复上次的站点。
        if ("site".equals(ac)) {
            String site = session.getParms().get("site");
            if (!TextUtils.isEmpty(site)) Prefers.put("web_player_site", site);
            return json("{\"ok\":true}");
        }
        if ("mysite".equals(ac)) {
            com.google.gson.JsonObject body = new com.google.gson.JsonObject();
            body.addProperty("site", Prefers.getString("web_player_site", ""));
            return json(body.toString());
        }
        if ("repos".equals(ac)) return json(reposJson());
        if ("interfaces".equals(ac)) return json(interfacesJson());
        if ("depots".equals(ac)) return json(depotsJson(session.getParms().get("repo")));
        if ("live".equals(ac)) return json(liveJson(session.getParms().get("configKey")));
        if ("file".equals(ac)) return json(fileJson(session.getParms().get("path")));
        if ("smb".equals(ac)) return json(smbJson(session.getParms()));
        int port = com.github.catvod.Proxy.getPort();
        if (port <= 0) {
            SpiderDebug.log(TAG, "api rejected: port not ready");
            return json("{\"error\":\"本地服务端口未就绪\"}");
        }
        String query = cleanQuery(session.getParms());
        String target = "http://127.0.0.1:" + port + "/vod/api" + (TextUtils.isEmpty(query) ? "" : "?" + query);
        long start = System.currentTimeMillis();
        // 这里的时限必须比它代理的那一层宽：站点侧的上限是 Constant.timeoutOf(siteKey)
        // （普通站 30s、海阔源 120s）。以前写死 60s，同一个海阔源手机端能跑 120 秒、
        // 网页端第 60 秒就被掐，前端只会看到一个失败响应。留 10 秒给本地转发与序列化。
        long proxyTimeout = com.fongmi.android.tv.Constant.timeoutOf(requestKey) + 10_000L;
        SpiderDebug.log(TAG, "api proxy key=%s timeout=%dms ac=%s", requestKey, proxyTimeout, ac);
        try (okhttp3.Response upstream = OkHttp.client(proxyTimeout).newCall(new Request.Builder().url(target).get().build()).execute()) {
            ResponseBody body = upstream.body();
            String text = body == null ? "" : body.string();
            String mime = upstream.header("Content-Type", "application/json; charset=utf-8");
            if ("config".equals(ac)) text = filterWebPlayerSites(text);
            String ids = session.getParms().get("ids");
            if (!TextUtils.isEmpty(ids)) text = backfillDetailIds(text, ids);
            SpiderDebug.log(TAG, "api %s -> %s in %sms bytes=%s", shortUrl(query), upstream.code(), System.currentTimeMillis() - start, text.length());
            Response response = NanoHTTPD.newFixedLengthResponse(status(upstream.code()), mime, text);
            response.addHeader("Cache-Control", "no-store");
            return response;
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "api failed: %s", e.getMessage());
            return json("{\"error\":\"站源接口不可用\"}");
        }
    }

    /**
     * 多仓仓库列表：只读 App 已维护的仓库，不改任何全局配置。
     * 网页端选仓库/接口后，后续请求带 configKey，由 T4 网关按该配置解析站点，暂停用仍然用手机端当前源。
     */
    /** 网页端「接口」按钮：只读 App 里保存过的点播接口历史，按最近使用排序。 */
    private String interfacesJson() {
        com.google.gson.JsonObject root = new com.google.gson.JsonObject();
        com.google.gson.JsonArray list = new com.google.gson.JsonArray();
        try {
            for (com.fongmi.android.tv.bean.Config config : com.fongmi.android.tv.bean.Config.getAll(0)) {
                if (config == null || TextUtils.isEmpty(config.getUrl())) continue;
                com.google.gson.JsonObject item = new com.google.gson.JsonObject();
                item.addProperty("name", TextUtils.isEmpty(config.getName()) ? config.getUrl() : config.getName());
                // 接口标识优先用 App 的 interfaceKey：本地文件源/历史地址也能只读定位，
                // 直接拿原始 URL 当 configKey 会在 subpath 或重定向时解析不到配置行。
                item.addProperty("url", TextUtils.isEmpty(config.getInterfaceKey()) ? config.getUrl() : config.getInterfaceKey());
                item.addProperty("source", config.getUrl());
                item.addProperty("time", config.getTime());
                list.add(item);
            }
            root.add("interfaces", list);
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "interfaces failed: %s", e.getMessage());
            root.add("interfaces", list);
        }
        return root.toString();
    }

    private String reposJson() {
        com.google.gson.JsonObject body = new com.google.gson.JsonObject();
        com.google.gson.JsonArray list = new com.google.gson.JsonArray();
        for (com.fongmi.android.tv.bean.MultiRepo repo : com.fongmi.android.tv.setting.MultiRepoStore.get()) {
            if (repo == null || repo.isEmpty()) continue;
            com.google.gson.JsonObject item = new com.google.gson.JsonObject();
            item.addProperty("name", repo.getName());
            item.addProperty("url", repo.getUrl());
            list.add(item);
        }
        body.add("repos", list);
        return body.toString();
    }

    /** 某个仓库里的接口（Depot）列表：优先用本地缓存，没有缓存时同步拉一次仓库。 */
    private String depotsJson(String repoValue) {
        if (TextUtils.isEmpty(repoValue)) return "{\"error\":\"没有指定仓库\"}";
        com.fongmi.android.tv.bean.MultiRepo repo = null;
        java.util.List<com.fongmi.android.tv.bean.MultiRepo> repos = com.fongmi.android.tv.setting.MultiRepoStore.get();
        try {
            int index = Integer.parseInt(repoValue.trim());
            if (index >= 0 && index < repos.size()) repo = repos.get(index);
        } catch (Throwable ignored) {
            for (com.fongmi.android.tv.bean.MultiRepo item : repos) {
                if (item != null && repoValue.equals(item.getUrl())) {
                    repo = item;
                    break;
                }
            }
        }
        if (repo == null) return "{\"error\":\"仓库不存在\"}";
        String content = repo.getCache();
        if (TextUtils.isEmpty(content)) {
            try (okhttp3.Response upstream = OkHttp.client(10000).newCall(
                    new Request.Builder().url(repo.getUrl()).get().build()).execute()) {
                ResponseBody body = upstream.body();
                if (body != null) content = body.string();
            } catch (Throwable e) {
                SpiderDebug.log(TAG, "repo fetch failed %s: %s", shortUrl(repo.getUrl()), e.getMessage());
                return "{\"error\":\"仓库拉取失败\"}";
            }
        }
        com.google.gson.JsonObject body = new com.google.gson.JsonObject();
        com.google.gson.JsonArray list = new com.google.gson.JsonArray();
        for (com.fongmi.android.tv.bean.Depot depot : com.fongmi.android.tv.ui.dialog.MultiRepoFetcher.parseRepoContent(content)) {
            if (depot == null || TextUtils.isEmpty(depot.getUrl())) continue;
            com.google.gson.JsonObject item = new com.google.gson.JsonObject();
            item.addProperty("name", depot.getName());
            item.addProperty("url", depot.getUrl());
            list.add(item);
        }
        body.add("depots", list);
        return body.toString();
    }

    /** 用已解析的参数重建查询串：去掉令牌 k，其余原样百分比编码后转发给 /vod/api。 */
    private String cleanQuery(Map<String, String> params) {
        if (params == null || params.isEmpty()) return "";
        StringBuilder builder = new StringBuilder();
        for (Map.Entry<String, String> entry : params.entrySet()) {
            if ("k".equals(entry.getKey())) continue;
            String value = entry.getValue();
            if (value == null) continue;
            if (builder.length() > 0) builder.append('&');
            builder.append(encode(entry.getKey())).append('=').append(encode(value));
        }
        return builder.toString();
    }

    /**
     * 容器/编码探测：浏览器解不了 MKV、HEVC 这类格式，等它黑屏再报错体验很差，
     * 所以起播前先读上游头部（最多 256KB）判断容器与编码，前端据此决定是否直接交给本机播放器。
     * 任何异常都返回 supported=true，绝不因为探测失败而挡住播放。
     */
    private Response probe(IHTTPSession session) {
        String target = session.getParms().get("u");
        String headers = headerParam(session);
        // 本地文件：网页端传的是 /webplayer/file?path=...，直接读盘判容器/编码，
        // 既不用带令牌回环请求自己（那样必 403，探测永远"未知"），也不会多一层网络。
        if (!TextUtils.isEmpty(target) && target.startsWith("/file/")) {
            String path = new java.io.File(com.github.catvod.utils.Path.root(), target.substring(6)).getAbsolutePath();
            String key = "file|" + path;
            Object[] cached = PROBE_CACHE.get(key);
            if (cached != null && System.currentTimeMillis() - (Long) cached[1] < PROBE_TTL) return json((String) cached[0]);
            String body = probeLocalFile(path);
            PROBE_CACHE.put(key, new Object[]{body, System.currentTimeMillis()});
            if (PROBE_CACHE.size() > 200) PROBE_CACHE.clear();
            return json(body);
        }
        if (!TextUtils.isEmpty(target) && target.startsWith("/webplayer/file")) {
            String path = queryParamOf(target, "path");
            if (TextUtils.isEmpty(path)) return json(probeJson("unknown", "unknown", true, false, ""));
            String key = "file|" + path;
            Object[] cached = PROBE_CACHE.get(key);
            if (cached != null && System.currentTimeMillis() - (Long) cached[1] < PROBE_TTL) return json((String) cached[0]);
            String body = probeLocalFile(path);
            PROBE_CACHE.put(key, new Object[]{body, System.currentTimeMillis()});
            if (PROBE_CACHE.size() > 200) PROBE_CACHE.clear();
            return json(body);
        }
        if (!isHttp(target)) return json(probeJson("unknown", "unknown", true, true, ""));
        String key = target + "|" + (headers == null ? "" : headers);
        Object[] cached = PROBE_CACHE.get(key);
        if (cached != null && System.currentTimeMillis() - (Long) cached[1] < PROBE_TTL) return json((String) cached[0]);
        String body = probeOf(target, headers);
        PROBE_CACHE.put(key, new Object[]{body, System.currentTimeMillis()});
        if (PROBE_CACHE.size() > 200) PROBE_CACHE.clear();
        return json(body);
    }

    private String probeLocalFile(String path) {
        try {
            java.io.File root = android.os.Environment.getExternalStorageDirectory();
            java.io.File file = new java.io.File(path);
            String rootPath = root.getCanonicalPath();
            String canonical = file.getCanonicalPath();
            if (!canonical.equals(rootPath) && !canonical.startsWith(rootPath + java.io.File.separator)) {
                return probeJson("unknown", "unknown", true, false, "");
            }
            if (!file.isFile()) return probeJson("unknown", "unknown", true, false, "");
            byte[] buffer = new byte[262144];
            int read = 0;
            try (java.io.FileInputStream input = new java.io.FileInputStream(file)) {
                while (read < buffer.length) {
                    int n = input.read(buffer, read, buffer.length - read);
                    if (n <= 0) break;
                    read += n;
                }
            }
            String[] result = classify(buffer, read);
            boolean supported = !"mkv".equals(result[0]) && !"hevc".equals(result[1]);
            String hint = !supported
                    ? ("mkv".equals(result[0]) ? "这条是 MKV 容器，浏览器一般无法解码" : "这条是 HEVC(H.265) 编码，多数浏览器无法解码")
                    : "";
            SpiderDebug.log(TAG, "probe local %s container=%s codec=%s", file.getName(), result[0], result[1]);
            return probeJson(result[0], result[1], supported, false, hint);
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "probe local failed: %s", e.getMessage());
            return probeJson("unknown", "unknown", true, false, "");
        }
    }

    /** 从相对地址里取查询参数（本地文件探测只要 path）。 */
    private String queryParamOf(String url, String name) {
        try {
            int cut = url.indexOf('?');
            if (cut < 0) return "";
            for (String pair : url.substring(cut + 1).split("&")) {
                int eq = pair.indexOf('=');
                if (eq <= 0) continue;
                if (name.equals(pair.substring(0, eq))) return java.net.URLDecoder.decode(pair.substring(eq + 1), "UTF-8");
            }
        } catch (Throwable ignored) { }
        return "";
    }

    private String probeOf(String target, String headers) {
        long start = System.currentTimeMillis();
        try {
            Request.Builder builder = new Request.Builder().url(target).header("Range", "bytes=0-262143");
            applyHeaders(builder, headers);
            try (okhttp3.Response upstream = OkHttp.client(15000).newCall(builder.build()).execute()) {
                if (!upstream.isSuccessful() || upstream.body() == null) return probeJson("unknown", "unknown", true, true, "");
                byte[] buffer = new byte[262144];
                int read = 0;
                InputStream input = upstream.body().byteStream();
                while (read < buffer.length) {
                    int n = input.read(buffer, read, buffer.length - read);
                    if (n <= 0) break;
                    read += n;
                }
                String[] result = classify(buffer, read);
                // m3u8 自己的文本头看不出编码（清单里有 CODECS 的极少），真正的编码在分片里：
                // 顺着播放列表取第一个分片读头部，解 TS 的 PMT 表拿 stream_type，才知道是 h264 还是 hevc。
                // 只记录、不改 supported：master 列表的 CODECS/分片未必代表全部线路，别把能放的线路挡住。
                if ("m3u8".equals(result[0])) {
                    String codec = playlistCodec(target, headers);
                    if (!TextUtils.isEmpty(codec)) result[1] = codec;
                }
                boolean supported = !"mkv".equals(result[0])
                        && !("hevc".equals(result[1]) && !"m3u8".equals(result[0]));
                String hint = "";
                if (!supported) {
                    hint = "mkv".equals(result[0])
                            ? "这条是 MKV 容器，浏览器一般无法解码"
                            : "这条是 HEVC(H.265) 编码，多数浏览器无法解码";
                }
                // 直播流（直播 FLV/TS）没有 Content-Length 且不认 Range，flv.js 必须用直播模式打开；
                // 静态文件相反，用静态模式才能拖动。判据放在这里，前端不用再猜。
                boolean live = upstream.body().contentLength() < 0
                        && !"bytes".equalsIgnoreCase(String.valueOf(upstream.header("Accept-Ranges")));
                SpiderDebug.log(TAG, "probe %s container=%s codec=%s live=%s in %sms", shortUrl(target), result[0], result[1], live, System.currentTimeMillis() - start);
                return probeJson(result[0], result[1], supported, live, hint);
            }
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "probe failed %s: %s", shortUrl(target), e.getMessage());
            return probeJson("unknown", "unknown", true, true, "");
        }
    }

    /** 只认文件头：EBML 魔数=MKV，ftyp=MP4，0x47 同步字节=TS，FLV 头；编码靠轨道/样本里的四字符码。 */
    private String[] classify(byte[] buffer, int length) {
        if (length >= 4 && (buffer[0] & 0xFF) == 0x1A && (buffer[1] & 0xFF) == 0x45
                && (buffer[2] & 0xFF) == 0xDF && (buffer[3] & 0xFF) == 0xA3) {
            return new String[]{"mkv", codecOf(buffer, length, "V_MPEGH/ISO/HEVC", "hevc", "V_MPEG4/ISO/AVC", "h264", "V_AV1", "av1")};
        }
        if (length >= 8 && buffer[4] == 'f' && buffer[5] == 't' && buffer[6] == 'y' && buffer[7] == 'p') {
            return new String[]{"mp4", codecOf(buffer, length, "hvc1", "hevc", "hev1", "hevc", "avc1", "h264", "av01", "av1")};
        }
        if (length > 188 + 4 && (buffer[0] & 0xFF) == 0x47 && (buffer[188] & 0xFF) == 0x47) {
            return new String[]{"ts", codecOf(buffer, length, "hvc1", "hevc", "hev1", "hevc", "avc1", "h264", "av01", "av1")};
        }
        if (length >= 4 && buffer[0] == 'F' && buffer[1] == 'L' && buffer[2] == 'V') return new String[]{"flv", "h264"};
        // 无后缀地址也可能是 HLS：按文本头认，别一律当 unknown 交给原生。
        // 主播放列表里的 CODECS="hvc1..."就是编码白名单，HEVC/10bit 在浏览器里只有声音没有画面，
        // 这里认出来就让它和正常视频一样走“不支持”的分支，前端能据此提示换源或换端。
        if (length >= 7 && new String(buffer, 0, 7, java.nio.charset.StandardCharsets.ISO_8859_1).equals("#EXTM3U")) {
            return new String[]{"m3u8", hlsCodecOf(buffer, length)};
        }
        return new String[]{"unknown", "unknown"};
    }

    /**
     * HLS 主播放列表里的编码：只看 CODECS 属性。
     *
     * <p>同时给了 h264 和 hevc 的（多线路）按 h264 记，至少有一条能放；
     * 全是 HEVC（hvc1/hev1，含 10bit 的 Main 10）才判成 hevc。
     */
    private String hlsCodecOf(byte[] buffer, int length) {
        String text = new String(buffer, 0, length, java.nio.charset.StandardCharsets.ISO_8859_1).toLowerCase(Locale.US);
        if (text.contains("avc1") || text.contains("avc3")) return "h264";
        if (text.contains("hvc1") || text.contains("hev1") || text.contains("h.265") || text.contains("hevc")) return "hevc";
        return "unknown";
    }

    /**
     * 顺着 m3u8 取第一个分片的编码。
     *
     * <p>清单里带 CODECS 的很少，只能落到分片本身：master 先取第一个 variant，再取其第一个分片，
     * 只读前 64KB，TS 走 PMT 的 stream_type（0x24=HEVC、0x1B=H264），fMP4 走四字符码。
     */
    private String playlistCodec(String target, String headers) {
        try {
            String text = fetchText(target, headers, 262144);
            if (TextUtils.isEmpty(text)) return "";
            if (text.contains("#EXT-X-STREAM-INF")) {
                String variant = m3u8FirstUri(text, true);
                if (TextUtils.isEmpty(variant)) return "";
                variant = resolveUri(target, variant);
                text = fetchText(variant, headers, 262144);
                if (TextUtils.isEmpty(text)) return "";
                target = variant;
            }
            String segment = m3u8FirstUri(text, false);
            if (TextUtils.isEmpty(segment)) return "";
            byte[] data = fetchBytes(resolveUri(target, segment), headers, 65536);
            if (data == null || data.length == 0) return "";
            String ts = tsCodecOf(data, data.length);
            String nal = sampleCodecOf(data, data.length);
            // PMT 只说容器里的 stream_type（0x1B 就是 H264），10bit 要看 SPS 的 profile 与位深。
            if ("h264".equals(ts) && ("h264".equals(nal) || nal.isEmpty())) return "h264";
            if ("h264".equals(ts) && nal.startsWith("h264-")) return nal;
            if (!TextUtils.isEmpty(ts) && "hevc".equals(ts)) return "hevc";
            if (!TextUtils.isEmpty(nal)) return nal;
            if (!TextUtils.isEmpty(ts)) return ts;
            String low = new String(data, java.nio.charset.StandardCharsets.ISO_8859_1).toLowerCase(Locale.US);
            if (low.contains("hvc1") || low.contains("hev1")) return "hevc";
            if (low.contains("avc1") || low.contains("avc3")) return "h264";
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "playlist codec failed: %s", e.getMessage());
        }
        return "";
    }

    /** 播放列表里第一个 URI：variant 取 #EXT-X-STREAM-INF 的下一行，媒体列表取第一个非注释行。 */
    private String m3u8FirstUri(String text, boolean variant) {
        String[] lines = text.split("\\r?\\n");
        boolean next = false;
        for (String raw : lines) {
            String line = raw.trim();
            if (line.isEmpty()) continue;
            if (variant) {
                if (next) {
                    if (!line.startsWith("#")) return line;
                    next = false;
                }
                if (line.startsWith("#EXT-X-STREAM-INF")) next = true;
                continue;
            }
            if (line.startsWith("#")) continue;
            return line;
        }
        return "";
    }

    /** 相对地址按播放列表地址补全；绝对地址原样返回。 */
    private String resolveUri(String base, String uri) {
        if (uri.startsWith("http")) return uri;
        try {
            return new java.net.URI(base).resolve(uri).toString();
        } catch (Throwable e) {
            return uri;
        }
    }

    private String fetchText(String url, String headers, int limit) {
        byte[] data = fetchBytes(url, headers, limit);
        return data == null ? "" : new String(data, java.nio.charset.StandardCharsets.UTF_8);
    }

    /** 带请求头、带上限的读取：只取头部字节，分片不必整段下载。 */
    private byte[] fetchBytes(String url, String headers, int limit) {
        try {
            Request.Builder builder = new Request.Builder().url(url)
                    .header("Range", "bytes=0-" + (limit - 1));
            applyHeaders(builder, headers);
            try (okhttp3.Response upstream = OkHttp.client(10000).newCall(builder.build()).execute()) {
                if (!upstream.isSuccessful() || upstream.body() == null) return null;
                InputStream input = upstream.body().byteStream();
                byte[] buffer = new byte[limit];
                int read = 0;
                while (read < limit) {
                    int n = input.read(buffer, read, limit - read);
                    if (n <= 0) break;
                    read += n;
                }
                if (read <= 0) return null;
                if (read == limit) return buffer;
                byte[] shortBuf = new byte[read];
                System.arraycopy(buffer, 0, shortBuf, 0, read);
                return shortBuf;
            }
        } catch (Throwable e) {
            return null;
        }
    }

    /**
     * 从样本里的 NAL 头判编码：H.264 读 SPS 的 profile 与位深（Hi10P 也解不出来），HEVC 看 VPS/SPS 类型。
     *
     * <p>只测事实：返回 "h264"、"h264-10bit"、"hevc" 或空。不做“猜”的推断。
     */
    private String sampleCodecOf(byte[] data, int len) {
        for (int i = 0; i + 4 < len; i++) {
            if (data[i] != 0 || data[i + 1] != 0 || data[i + 2] != 1) continue;
            int b = data[i + 3] & 0xFF;
            int hevcType = (b >> 1) & 0x3F;
            if (hevcType == 32 || hevcType == 33) return "hevc";
            if ((b & 0x1F) == 7) return avcSampleProfile(data, i + 4, len);
        }
        return "";
    }

    private String avcSampleProfile(byte[] data, int start, int len) {
        if (start + 4 >= len) return "h264";
        int profile = data[start] & 0xFF;
        boolean high = profile == 100 || profile == 110 || profile == 122 || profile == 244 || profile == 44
                || profile == 83 || profile == 86 || profile == 118 || profile == 128 || profile == 138
                || profile == 139 || profile == 134 || profile == 135;
        if (!high) return "h264";
        int pos = start + 3;
        ueBits(data, pos, len);
        int chroma = ueBits(data, pos, len);
        if (chroma == 3) ueBits(data, pos, len);
        int lumaDepth = ueBits(data, pos, len);
        int chromaDepth = ueBits(data, pos, len);
        int depth = 8 + Math.max(lumaDepth, chromaDepth);
        return depth > 8 ? ("h264-" + depth + "bit") : "h264";
    }

    /** 读一个 ue(v)，pos 是位下标，读完会前移。 */
    private int ueBits(byte[] data, int pos, int len) {
        int zero = 0;
        while (pos < len * 8) {
            int bit = (data[pos >> 3] >> (7 - (pos & 7))) & 1;
            pos++;
            if (bit == 1) break;
            if (++zero > 24) return 0;
        }
        int value = 0;
        for (int i = 0; i < zero; i++) {
            if (pos >= len * 8) return 0;
            value = (value << 1) | ((data[pos >> 3] >> (7 - (pos & 7))) & 1);
            pos++;
        }
        return (1 << zero) - 1 + value;
    }

    /** TS 里真正的编码：扫 PMT 段，读 ES 循环里的 stream_type（0x24=HEVC、0x1B=H264、0x02=MPEG2）。 */
    private String tsCodecOf(byte[] buf, int len) {
        for (int off = 0; off + 188 <= len; off++) {
            if ((buf[off] & 0xFF) != 0x47) continue;
            if ((buf[off + 1] & 0x40) == 0) continue;
            int afc = (buf[off + 3] >> 4) & 0x03;
            if (afc == 2) continue;
            int p = off + 4;
            if (afc == 3) p += 1 + (buf[off + 4] & 0xFF);
            if (p + 1 >= off + 188) continue;
            int section = p + 1 + (buf[p] & 0xFF);
            int end = off + 188;
            if (section + 4 >= end) continue;
            if ((buf[section] & 0xFF) != 0x02) continue;
            int sectionLen = ((buf[section + 1] & 0x0F) << 8) | (buf[section + 2] & 0xFF);
            int limit = Math.min(end, section + 3 + sectionLen - 4);
            int es = section + 12 + (((buf[section + 10] & 0x0F) << 8) | (buf[section + 11] & 0xFF));
            while (es + 4 < limit) {
                int type = buf[es] & 0xFF;
                if (type == 0x24) return "hevc";
                if (type == 0x1B) return "h264";
                if (type == 0x02) return "mpeg2";
                int esLen = ((buf[es + 2] & 0x0F) << 8) | (buf[es + 3] & 0xFF);
                es += 5 + esLen;
            }
        }
        return "";
    }

    /** 在样本里找四字符编码标识（大小写不敏感），找不到就当未知，不阻断播放。 */
    private String codecOf(byte[] buffer, int length, String... pairs) {
        String text = new String(buffer, 0, length, java.nio.charset.StandardCharsets.ISO_8859_1).toLowerCase(Locale.US);
        for (int i = 0; i + 1 < pairs.length; i += 2) if (text.contains(pairs[i].toLowerCase(Locale.US))) return pairs[i + 1];
        return "unknown";
    }

    private String probeJson(String container, String codec, boolean supported, boolean live, String hint) {
        return "{\"container\":\"" + container + "\",\"codec\":\"" + codec
                + "\",\"supported\":" + supported + ",\"live\":" + live + ",\"hint\":\"" + hint + "\"}";
    }

    /**
     * 直播列表：沿用 App 已加载的直播配置（LiveConfig），按「线路 → 分组 → 频道」出树。
     * 频道只带首条线路地址和 ua/referer，前端据此决定是否走代理补头。
     */
    private String liveJson(String configKey) {
        try {
            com.google.gson.JsonObject root = new com.google.gson.JsonObject();
            com.google.gson.JsonArray lives = new com.google.gson.JsonArray();
            for (com.fongmi.android.tv.bean.Live live : liveSources(configKey)) {
                if (live == null || TextUtils.isEmpty(live.getName())) continue;
                com.google.gson.JsonObject item = new com.google.gson.JsonObject();
                item.addProperty("name", live.getName());
                com.google.gson.JsonArray groups = new com.google.gson.JsonArray();
                for (com.fongmi.android.tv.bean.Group group : live.getGroups()) {
                    if (group == null) continue;
                    com.google.gson.JsonArray channels = new com.google.gson.JsonArray();
                    for (com.fongmi.android.tv.bean.Channel channel : group.getChannel()) {
                        if (channel == null) continue;
                        java.util.List<String> urls = channel.getUrls();
                        if (urls.isEmpty() || TextUtils.isEmpty(urls.get(0))) continue;
                        // webview:// 是 App 内嵌网页频道：浏览器本身就是网页渲染器，
                        // 不去剥掉它，标记成网页频道交给前端直接打开（不按媒体流处理）。
                        boolean web = urls.get(0).startsWith("webview://");
                        if (!web && urls.get(0).startsWith("file://")) continue;
                        // TVBox 的线路写法是「地址$线路名」，$ 后面的名字只是给人看的，
                        // App 自己播放时也是 split("$")[0]，网页端同样只取地址部分。
                        String play = web ? urls.get(0) : urls.get(0).split("\\$")[0];
                        com.google.gson.JsonObject c = new com.google.gson.JsonObject();
                        c.addProperty("name", channel.getName());
                        c.addProperty("url", play);
                        if (web) c.addProperty("web", true);
                        // 一个频道可能挂多条线路，App 原生会在失败时自动换线；
                        // 网页端把全部线路一起下发，前端失败后按顺序重试。
                        if (!web) {
                            com.google.gson.JsonArray list = new com.google.gson.JsonArray();
                            for (String line : urls) {
                                if (TextUtils.isEmpty(line)) continue;
                                String one = line.split("\\$")[0];
                                if (TextUtils.isEmpty(one) || one.startsWith("file://") || one.startsWith("webview://")) continue;
                                boolean dup = false;
                                for (com.google.gson.JsonElement exist : list) {
                                    if (one.equals(exist.getAsString())) { dup = true; break; }
                                }
                                if (!dup) list.add(one);
                            }
                            if (list.size() > 1) c.add("urls", list);
                        }
                        if (!TextUtils.isEmpty(channel.getUa())) c.addProperty("ua", channel.getUa());
                        if (!TextUtils.isEmpty(channel.getReferer())) c.addProperty("referer", channel.getReferer());
                        channels.add(c);
                    }
                    com.google.gson.JsonObject g = new com.google.gson.JsonObject();
                    g.addProperty("name", group.getName());
                    g.add("channels", channels);
                    groups.add(g);
                }
                item.add("groups", groups);
                lives.add(item);
            }
            root.add("lives", lives);
            return root.toString();
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "live failed: %s", e.getMessage());
            return "{\"error\":\"直播配置不可用\"}";
        }
    }

    private String resolveConfigRelative(String configKey, String url) {
        if (TextUtils.isEmpty(url) || TextUtils.isEmpty(configKey) || !isHttp(configKey)) return url;
        if (isHttp(url) || url.startsWith("rtp://") || url.startsWith("udp://")) return url;
        try {
            // Live.objectFrom 已经先用 UrlUtil 把 ./ 换成了 file://tvbox/，这里要还原回相对路径。
            String rel = url;
            if (rel.startsWith("file://tvbox/")) rel = "./" + rel.substring("file://tvbox/".length());
            if (!rel.startsWith("./") && !rel.startsWith("../")) return url;
            java.net.URL base = new java.net.URL(configKey);
            String path = base.getPath() == null ? "" : base.getPath();
            int slash = path.lastIndexOf('/');
            String dir = slash >= 0 ? path.substring(0, slash + 1) : "/";
            rel = rel.startsWith("./") ? rel.substring(2) : rel;
            while (rel.startsWith("../")) {
                rel = rel.substring(3);
                int cut = dir.endsWith("/") ? dir.lastIndexOf('/', dir.length() - 2) : dir.lastIndexOf('/');
                dir = cut >= 0 ? dir.substring(0, cut + 1) : "/";
            }
            return new java.net.URL(base.getProtocol(), base.getHost(), base.getPort(), dir + rel).toString();
        } catch (Throwable e) {
            return url;
        }
    }

    /**
     * 直播源列表：没选接口时跟随手机端当前直播配置；选了接口时按同一份配置里的 lives 现场解析，
     * 和点播一样只服务网页端，不切换 App 的直播配置。
     */
    private java.util.List<com.fongmi.android.tv.bean.Live> liveSources(String configKey) {
        if (TextUtils.isEmpty(configKey)) {
            // 直播配置是懒加载的：网页端可能比 App 的直播页更早请求，这里先确保加载完成。
            com.fongmi.android.tv.api.config.LiveConfig.get().ensureLoaded();
            return com.fongmi.android.tv.api.config.LiveConfig.get().getLives();
        }
        java.util.List<com.fongmi.android.tv.bean.Live> result = new java.util.ArrayList<>();
        try {
            com.google.gson.JsonObject object = com.fongmi.android.tv.api.config.VodSiteCatalog.configObject(configKey);
            String spider = com.github.catvod.utils.Json.safeString(object, "spider");
            com.fongmi.android.tv.api.loader.BaseLoader.get().parseJar(spider, false);
            java.util.List<com.google.gson.JsonElement> elements = com.github.catvod.utils.Json.safeListElement(object, "lives");
            for (com.google.gson.JsonElement element : elements) {
                com.fongmi.android.tv.bean.Live live = com.fongmi.android.tv.bean.Live.objectFrom(element, spider);
                if (live == null || TextUtils.isEmpty(live.getName())) continue;
                // 仓库里的 ./lib/live.txt 是相对配置地址的，Live 默认按本地 tvbox 目录解析；
                // 网页端按接口地址把它还原成远程地址，避免因为本地没这份文件而整条直播为空。
                live.setUrl(resolveConfigRelative(configKey, live.getUrl()));
                try {
                    com.fongmi.android.tv.api.parser.LiveParser.start(live);
                } catch (Throwable e) {
                    SpiderDebug.log(TAG, "live parse failed %s: %s", live.getName(), e.getMessage());
                }
                result.add(live);
            }
            int channels = 0;
            for (com.fongmi.android.tv.bean.Live item : result) {
                for (com.fongmi.android.tv.bean.Group group : item.getGroups()) {
                    if (group != null) channels += group.getChannel().size();
                }
            }
            SpiderDebug.log(TAG, "live config key=%s lives=%s channels=%s", shortUrl(configKey), result.size(), channels);
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "live config failed %s: %s", shortUrl(configKey), e.getMessage());
        }
        return result;
    }

    /**
     * SMB：只列 App 里保存过的主机（SharedPreferences "smb_hosts" 的 saved），
     * 凭据用 SmbCredentialStore 解出来，不在网页端落明文。
     * step=open 时返回本机 /webplayer/smbfile 的地址（由网页端自己出流）。
     */
    private String smbJson(Map<String, String> params) {
        try {
            String host = params.get("host") == null ? "" : params.get("host").trim();
            String share = params.get("share") == null ? "" : params.get("share").trim();
            String path = params.get("path") == null ? "" : params.get("path");
            String act = params.get("act") == null ? "" : params.get("act");
            if (host.isEmpty()) return smbHosts();
            // 本机分享用的是 SmbShareController 里现设的账号口令，没有也不该落到 smb_credentials。
            boolean local = isLocalShareHost(host);
            if (local && "open".equals(act) || local && !share.isEmpty()) {
                if (!SmbShareController.isSharing(App.get())) {
                    return "{\"error\":\"本机 SMB 分享未启动：先在手机端点「SMB 服务」→ 分享\"}";
                }
            }
            String user = local ? SmbShareController.user(App.get()) : "";
            String password = local ? SmbShareController.password(App.get()) : "";
            String domain = "";
            if (!local) {
                SmbCredentialStore.Stored credential = SmbCredentialStore.load(App.get(), host);
                user = credential.username;
                password = credential.password;
                domain = credential.domain;
            }
            if ("open".equals(act)) {
                if (share.isEmpty() || path.isEmpty()) return "{\"error\":\"缺少文件路径\"}";
                com.google.gson.JsonObject body = new com.google.gson.JsonObject();
                body.addProperty("url", smbFileUrl(host, share, path));
                return body.toString();
            }
            com.google.gson.JsonArray items = new com.google.gson.JsonArray();
            if (local && share.isEmpty()) {
                // 本机分享只有一个固定共享名，而且它的服务端没有实现 DCE-RPC 枚举共享，
                // 直接给出 webhtv 这个共享，别去 listShares 绕一圈必然失败。
                items.add(smbItem(SmbShareController.share(App.get()), true, host, SmbShareController.share(App.get()), ""));
            } else if (share.isEmpty()) {
                for (String name : SmbClient.listShares(host, user, password, domain)) {
                    items.add(smbItem(name, true, host, name, ""));
                }
            } else {
                for (SmbClient.Entry entry : SmbClient.listFiles(host, share, path, user, password, domain)) {
                    String child = path == null || path.isEmpty() ? entry.name : path + "\\" + entry.name;
                    items.add(smbItem(entry.name, entry.directory, host, share, child));
                }
            }
            com.google.gson.JsonObject body = new com.google.gson.JsonObject();
            body.addProperty("host", host);
            body.addProperty("share", share);
            body.addProperty("path", path);
            body.add("items", items);
            return body.toString();
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "smb failed: %s", e.getMessage());
            return "{\"error\":\"SMB 访问失败，请确认已在手机端登录并保存该主机\"}";
        }
    }

    /** App 保存过的主机：saved 是 {host: 备注} 的 JSON。 */
    /** 本机分享的固定主机名：SMB 服务绑 127.0.0.1 高位端口，Web 端自己连自己。 */
    private String localShareHost() {
        try {
            // 分享没开就没有共享可浏览，这条也不该出现：点了只会报错，看起来像坏了。
            if (!SmbShareController.isSharing(App.get())) return "";
            return "127.0.0.1:" + SmbShareController.port(App.get());
        } catch (Throwable e) {
            return "";
        }
    }

    private boolean isLocalShareHost(String host) {
        String local = localShareHost();
        return !TextUtils.isEmpty(local) && local.equals(host);
    }

    private String smbHosts() {
        com.google.gson.JsonArray items = new com.google.gson.JsonArray();
        try {
            // 手机自己的分享不会出现在 smb_hosts 里（自己没法把自己加为远程主机），
            // 这里补一条，网页端才能直接发现「本机分享」。
            String local = localShareHost();
            if (!TextUtils.isEmpty(local)) {
                items.add(smbItem("本机分享（" + SmbShareController.share(App.get()) + "）", true, local, "", ""));
            }
            String saved = App.get().getSharedPreferences("smb_hosts", 0).getString("saved", "{}");
            com.google.gson.JsonObject object = com.google.gson.JsonParser.parseString(saved).getAsJsonObject();
            java.util.Set<String> hosts = object.keySet();
            boolean[] online = probeSmbHosts(hosts);
            int index = 0;
            for (String host : hosts) {
                // 离线主机不列出来：点了只会转圈报错，网页端也看得到却播不了。
                if (!online[index++]) continue;
                String remark = object.get(host).isJsonPrimitive() ? object.get(host).getAsString() : "";
                items.add(smbItem(remark.isEmpty() ? host : remark, true, host, "", ""));
            }
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "smb hosts failed: %s", e.getMessage());
        }
        com.google.gson.JsonObject body = new com.google.gson.JsonObject();
        body.add("items", items);
        return body.toString();
    }

    /**
     * 并发探活：已保存的 SMB 主机逐个 TCP 连接，超时直接判离线，整体最多等 1.2 秒。
     * 放在并行线程里做，避免 N 台主机串行把接口拖到几秒。
     */
    private boolean[] probeSmbHosts(java.util.Set<String> hosts) {
        boolean[] result = new boolean[hosts.size()];
        if (hosts.isEmpty()) return result;
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(
                Math.min(4, hosts.size()));
        java.util.List<java.util.concurrent.Future<?>> tasks = new java.util.ArrayList<>();
        int index = 0;
        for (String host : hosts) {
            final int slot = index++;
            tasks.add(pool.submit(() -> { result[slot] = reachableHost(host); }));
        }
        try {
            for (java.util.concurrent.Future<?> task : tasks) {
                try { task.get(1200, java.util.concurrent.TimeUnit.MILLISECONDS); } catch (Throwable ignored) { }
            }
        } finally {
            pool.shutdownNow();
        }
        return result;
    }

    /** host 可能是 "ip" 或 "ip:端口"，默认 445；连不上就当离线。 */
    private boolean reachableHost(String host) {
        String hostname = host == null ? "" : host.trim();
        int port = 445;
        int colon = hostname.lastIndexOf(':');
        if (colon > 0 && colon > hostname.lastIndexOf(']')) {
            try { port = Integer.parseInt(hostname.substring(colon + 1).trim()); } catch (Throwable ignored) { }
            hostname = hostname.substring(0, colon);
        }
        if (hostname.isEmpty()) return false;
        try (java.net.Socket socket = new java.net.Socket()) {
            socket.connect(new java.net.InetSocketAddress(hostname, port), 600);
            return true;
        } catch (Throwable e) {
            return false;
        }
    }

    private com.google.gson.JsonObject smbItem(String name, boolean dir, String host, String share, String path) {
        com.google.gson.JsonObject item = new com.google.gson.JsonObject();
        item.addProperty("name", name);
        item.addProperty("dir", dir);
        item.addProperty("host", host);
        item.addProperty("share", share);
        item.addProperty("path", path == null ? "" : path);
        item.addProperty("playable", !dir && SmbClient.isVideo(name));
        return item;
    }

    /**
     * 本地文件：只允许浏览外部存储根目录以内，防止越权读别的目录。
     * 目录项带 dir / playable 标记，前端按后缀决定能否直接播。
     */
    /**
     * 和首页「推送」选文件同一个地址格式：<局域网地址>/file/<相对共享根路径>。
     * 外部播放器认这种带文件名后缀的路径；不要把绝对路径塞进 /webplayer/file 的查询参数。
     */
    private String lanFileUrl(java.io.File file) {
        try {
            java.io.File root = com.github.catvod.utils.Path.root();
            String rootPath = root.getCanonicalPath();
            String canonical = file.getCanonicalPath();
            if (!canonical.startsWith(rootPath + java.io.File.separator)) return "";
            String relative = canonical.substring(rootPath.length());
            StringBuilder encoded = new StringBuilder();
            for (String segment : relative.split("/")) {
                if (segment.isEmpty()) continue;
                encoded.append("/").append(URLEncoder.encode(segment, StandardCharsets.UTF_8).replace("+", "%20"));
            }
            String base = Server.get().getAddress(false);
            if (TextUtils.isEmpty(base) || base.contains(":-1") || base.contains("://:")) base = Server.get().getAddress(true);
            if (TextUtils.isEmpty(base) || base.contains(":-1") || base.contains("://:")) return "";
            return base.replaceAll("/+$", "") + "/file" + encoded;
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "lan file url failed: %s", e.getMessage());
            return "";
        }
    }

    private String fileJson(String path) {
        try {
            java.io.File root = android.os.Environment.getExternalStorageDirectory();
            java.io.File dir = TextUtils.isEmpty(path) ? root : new java.io.File(path);
            String rootPath = root.getCanonicalPath();
            String canonical = dir.getCanonicalPath();
            if (!canonical.equals(rootPath) && !canonical.startsWith(rootPath + java.io.File.separator)) {
                return "{\"error\":\"路径越界\"}";
            }
            if (!dir.isDirectory()) return "{\"error\":\"目录不存在\"}";
            java.io.File[] files = dir.listFiles();
            com.google.gson.JsonArray items = new com.google.gson.JsonArray();
            if (files != null) {
                java.util.Arrays.sort(files, (a, b) -> {
                    if (a.isDirectory() != b.isDirectory()) return a.isDirectory() ? -1 : 1;
                    return String.CASE_INSENSITIVE_ORDER.compare(a.getName(), b.getName());
                });
                for (java.io.File f : files) {
                    com.google.gson.JsonObject item = new com.google.gson.JsonObject();
                    item.addProperty("name", f.getName());
                    item.addProperty("path", f.getAbsolutePath());
                    item.addProperty("dir", f.isDirectory());
                    item.addProperty("playable", !f.isDirectory() && playable(f.getName()));
                    if (!f.isDirectory()) item.addProperty("lan", lanFileUrl(f));
                    items.add(item);
                }
            }
            com.google.gson.JsonObject body = new com.google.gson.JsonObject();
            body.addProperty("path", canonical);
            body.addProperty("parent", canonical.equals(rootPath) ? "" : dir.getParent());
            body.add("items", items);
            return body.toString();
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "file list failed: %s", e.getMessage());
            return "{\"error\":\"读取目录失败\"}";
        }
    }

    /** 网页端能直接放的本地文件：mp4/m4v/webm/ts/flv/m3u8；mkv 交给探测后的交接面板。 */
    private boolean playable(String name) {
        String lower = (name == null ? "" : name).toLowerCase(Locale.US);
        return lower.endsWith(".mp4") || lower.endsWith(".m4v") || lower.endsWith(".webm")
                || lower.endsWith(".ts") || lower.endsWith(".flv") || lower.endsWith(".m3u8")
                || lower.endsWith(".mkv") || lower.endsWith(".mov")
                || lower.endsWith(".avi") || lower.endsWith(".wmv") || lower.endsWith(".mpg")
                || lower.endsWith(".mpeg") || lower.endsWith(".m2ts");
    }

    /** SMB 文件的网页端地址：路径与文件名都带上，浏览器按后缀判类型时不会当成音乐。 */
    private String smbFileUrl(String host, String share, String path) {
        String name = path == null ? "" : path.substring(path.lastIndexOf('\\') + 1);
        if (name.isEmpty()) name = "media";
        String base = Server.get().getAddress(false);
        if (TextUtils.isEmpty(base) || base.contains(":-1") || base.contains("://:")) base = Server.get().getAddress(true);
        if (TextUtils.isEmpty(base)) return "";
        return base.replaceAll("/+$", "") + SMBFILE + "/" + encodeSegment(name)
                + "?host=" + encode(host) + "&share=" + encode(share) + "&path=" + encode(path)
                + "&k=" + currentToken();
    }

    /**
     * SMB 文件流：和 {@link #file} 用同一套 Range/MIME/状态码，浏览器看到的东西与本地文件一致。
     * 之前 SMB 走 SmbPlaybackProxy 的独立端口，响应头（video/x-msvideo 等）和本地文件不一样，
     * 同一个 avi 本地能播、SMB 播不了，就是这两条链路的响应不同造成的。
     */
    private Response smbFile(IHTTPSession session) {
        String host = session.getParms().get("host");
        String share = session.getParms().get("share");
        String path = session.getParms().get("path");
        if (TextUtils.isEmpty(host) || TextUtils.isEmpty(share) || TextUtils.isEmpty(path)) {
            return Nano.error(Response.Status.BAD_REQUEST, "Missing smb path");
        }
        com.fongmi.android.tv.smb.SmbStreamBridge bridge = null;
        try {
            boolean local = isLocalShareHost(host);
            String user = local ? SmbShareController.user(App.get()) : "";
            String password = local ? SmbShareController.password(App.get()) : "";
            String domain = "";
            if (!local) {
                SmbCredentialStore.Stored credential = SmbCredentialStore.load(App.get(), host);
                user = credential.username;
                password = credential.password;
                domain = credential.domain;
            }
            bridge = com.fongmi.android.tv.smb.SmbStreamBridge.open(host, share, path, user, password, domain);
            long total = bridge.length();
            long start = 0;
            long end = Math.max(0, total - 1);
            String range = session.getHeaders().get("range");
            boolean partial = false;
            if (!TextUtils.isEmpty(range) && range.startsWith("bytes=") && total > 0) {
                String value = range.substring(6).trim();
                int dash = value.indexOf('-');
                if (dash >= 0) {
                    try {
                        String head = value.substring(0, dash).trim();
                        String tail = value.substring(dash + 1).trim();
                        if (head.isEmpty()) {
                            // AVI 索引在尾部，浏览器/解复用器会用 bytes=-N 读最后一段。
                            long suffix = Long.parseLong(tail);
                            if (suffix > 0) {
                                start = Math.max(0, total - suffix);
                                end = total - 1;
                                partial = true;
                            }
                        } else {
                            start = Long.parseLong(head);
                            if (!tail.isEmpty()) end = Math.min(total - 1, Long.parseLong(tail));
                            if (start < 0) start = 0;
                            if (start < total && end >= start) partial = true;
                            else return Nano.error(Response.Status.RANGE_NOT_SATISFIABLE, "Range not satisfiable");
                        }
                    } catch (NumberFormatException ignored) {
                        start = 0;
                        end = total - 1;
                        partial = false;
                    }
                }
            }
            long length = end - start + 1;
            java.io.InputStream input = new SmbBridgeInput(bridge, start, length);
            String name = path.substring(path.lastIndexOf('\\') + 1);
            Response response = NanoHTTPD.newFixedLengthResponse(
                    partial ? Response.Status.PARTIAL_CONTENT : Response.Status.OK, mimeOf(name), input, length);
            response.addHeader("Accept-Ranges", "bytes");
            if (partial) response.addHeader("Content-Range", "bytes " + start + "-" + end + "/" + total);
            return response;
        } catch (Throwable e) {
            if (bridge != null) bridge.close();
            SpiderDebug.log(TAG, "smb file failed %s: %s", shortUrl(path), e.getMessage());
            return Nano.error(Response.Status.INTERNAL_ERROR, "SMB file failed");
        }
    }

    /** 把 SmbStreamBridge 的随机读包成 InputStream，长度由外面的 Range 决定。 */
    private static final class SmbBridgeInput extends java.io.InputStream {
        private final com.fongmi.android.tv.smb.SmbStreamBridge bridge;
        private long position;
        private long remaining;

        SmbBridgeInput(com.fongmi.android.tv.smb.SmbStreamBridge bridge, long start, long length) {
            this.bridge = bridge;
            this.position = start;
            this.remaining = length;
        }

        @Override
        public int read() throws IOException {
            byte[] one = new byte[1];
            int n = read(one, 0, 1);
            return n <= 0 ? -1 : (one[0] & 0xFF);
        }

        @Override
        public int read(byte[] target, int offset, int length) throws IOException {
            if (remaining <= 0) return -1;
            int want = (int) Math.min((long) length, remaining);
            int n = bridge.read(position, target, offset, want);
            if (n <= 0) return -1;
            position += n;
            remaining -= n;
            return n;
        }

        @Override
        public void close() throws IOException {
            bridge.close();
        }
    }

    /** 直播地址：http 承载 RTP，或者直接 rtp/udp 源。 */
    private boolean isLiveSource(String target) {
        return !TextUtils.isEmpty(target)
                && (target.startsWith("rtp://") || target.startsWith("udp://")
                || target.contains("/rtp/") || target.contains("/rtsp/"));
    }

    /**
     * 直播通路选择接口：前端只需要拿到后端算好的可播地址，不用自己猜。
     * 网关本来就出 TS 的（rtp2httpd 这类 /rtp/ 地址常见）走 /webplayer/stream 直通，延迟最低；
     * 载荷真是 RTP 的走 /webplayer/live 由手机端重封装。
     */
    private Response liveLink(IHTTPSession session) {
        String target = session.getParms().get("u");
        if (TextUtils.isEmpty(target)) return Nano.error(Response.Status.BAD_REQUEST, "Missing url");
        return json(liveLinkJson(target.split("\\$")[0], headerParam(session)));
    }

    private String liveLinkJson(String target, String headers) {
        // webview:// 网页频道：先在手机端 WebView 里把页面跑一遍，截出它自己的媒体地址。
        if (WebPageLiveResolver.isWebPage(target)) return webPageLinkJson(target);
        // http 包 RTP 的网关（/rtp/239.x.x.x:port）十有八九直接吐 TS，先按直通试。
        // 探测要在网关上多开一条连接、还会读掉 256KB 直播数据，失败时反而误判成"必须转封装"，
        // 所以这类地址不再探测：直通失败由前端自动换转封装那条。
        boolean ts = isHttp(target) && target.contains("/rtp/");
        if (!ts) {
            try {
                String probe = probeOf(target, headers);
                ts = probe.contains("\"container\":\"ts\"");
            } catch (Throwable e) {
                SpiderDebug.log(TAG, "livelink probe failed %s: %s", shortUrl(target), e.getMessage());
            }
        }
        String query = "?u=" + URLEncoder.encode(target, StandardCharsets.UTF_8)
                + (TextUtils.isEmpty(headers) ? "" : "&h=" + URLEncoder.encode(headers, StandardCharsets.UTF_8));
        String path = ts ? STREAM + query : LIVE + query;
        SpiderDebug.log(TAG, "livelink mode=%s %s", ts ? "direct" : "remux", shortUrl(target));
        return "{\"mode\":\"" + (ts ? "direct" : "remux") + "\",\"url\":\""
                + path.replace("\\", "\\\\") + "\"}";
    }

    /**
     * 网页直播解析结果：把截到的媒体直链连同 Cookie/Referer/UA 交给前端，
     * 让 /webplayer/stream 带着请求头代理出流；失败返回 fail，前端再退回打开网页。
     */
    private String webPageLinkJson(String target) {
        long start = System.currentTimeMillis();
        try {
            Map<String, String> resolved = WebPageLiveResolver.resolve(App.get(), target, 20000);
            String media = resolved.remove("__media");
            Map<String, Object> body = new java.util.LinkedHashMap<>();
            // 直链交给浏览器会撞 CORS/防盗链，统一走本机 /stream 代理，并把页面拿到的请求头带下去。
            String proxy = STREAM + "?u=" + URLEncoder.encode(media, StandardCharsets.UTF_8)
                    + "&h=" + URLEncoder.encode(App.gson().toJson(resolved), StandardCharsets.UTF_8);
            body.put("mode", "stream");
            body.put("target", proxy);
            body.put("headers", resolved);
            body.put("engine", media.toLowerCase(Locale.ROOT).contains(".m3u8") ? "hls"
                    : media.toLowerCase(Locale.ROOT).contains(".flv") ? "flv" : "auto");
            SpiderDebug.log(TAG, "webpage live resolved %s in %sms", shortUrl(media), System.currentTimeMillis() - start);
            return App.gson().toJson(body);
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "webpage live failed %s: %s", shortUrl(target), e.getMessage());
            Map<String, Object> body = new java.util.LinkedHashMap<>();
            body.put("mode", "fail");
            body.put("error", e.getMessage() == null ? "网页直播解析失败" : e.getMessage());
            return App.gson().toJson(body);
        }
    }

    /**
     * 直播转封装入口：u=直播地址（http 承载 RTP，或 rtp://）、h=请求头 JSON。
     * 手机端用内置 ffmpeg 把 RTP 解包后重新写成 MPEG-TS，浏览器用 mpegts.js 播；
     * 只重封装不转码，同一时间只支持一路。
     */
    private Response live(IHTTPSession session) throws IOException {
        String target = session.getParms().get("u");
        if (TextUtils.isEmpty(target)) return Nano.error(Response.Status.BAD_REQUEST, "Missing url");
        target = target.split("\\$")[0];
        if (!(isHttp(target) || target.startsWith("rtp://") || target.startsWith("udp://"))) {
            return Nano.error(Response.Status.BAD_REQUEST, "Unsupported live url");
        }
        Map<String, String> map = headerMap(headerParam(session));
        java.util.List<String> lines = new java.util.ArrayList<>();
        if (!map.isEmpty()) {
            for (Map.Entry<String, String> item : map.entrySet()) lines.add(item.getKey() + ": " + item.getValue());
        }
        try {
            java.io.InputStream input = com.fongmi.android.tv.server.webplayer.LiveRemux.open(
                    App.get(), target, lines.toArray(new String[0]));
            SpiderDebug.log(TAG, "live remux start %s", shortUrl(target));
            Response response = NanoHTTPD.newChunkedResponse(Response.Status.OK, "video/mp2t", input);
            response.addHeader("Cache-Control", "no-store");
            return response;
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "live remux failed %s: %s", shortUrl(target), e.getMessage());
            return Nano.error(Response.Status.SERVICE_UNAVAILABLE,
                    "直播转封装失败：" + (e.getMessage() == null ? "未知原因" : e.getMessage()));
        }
    }

    /** 本地文件流：支持 Range，浏览器拖动和 hls/吊播都靠它。 */
    private Response file(IHTTPSession session) {
        String path = session.getParms().get("path");
        if (TextUtils.isEmpty(path)) return Nano.error(Response.Status.BAD_REQUEST, "Missing path");
        try {
            java.io.File root = android.os.Environment.getExternalStorageDirectory();
            java.io.File file = new java.io.File(path);
            String rootPath = root.getCanonicalPath();
            String canonical = file.getCanonicalPath();
            if (!canonical.equals(rootPath) && !canonical.startsWith(rootPath + java.io.File.separator)) {
                return Nano.error(Response.Status.FORBIDDEN, "Forbidden");
            }
            if (!file.isFile()) return Nano.error(Response.Status.NOT_FOUND, "Not found");
            long total = file.length();
            long start = 0;
            long end = total - 1;
            String range = session.getHeaders().get("range");
            java.util.regex.Matcher matcher = RANGE.matcher(range == null ? "" : range);
            boolean partial = matcher.find();
            if (partial) {
                start = Long.parseLong(matcher.group(1));
                if (matcher.group(2) != null) end = Long.parseLong(matcher.group(2));
                if (start < 0) start = 0;
                if (end >= total) end = total - 1;
                if (start > end) return Nano.error(Response.Status.BAD_REQUEST, "Invalid Range");
            }
            long length = end - start + 1;
            java.io.FileInputStream input = new java.io.FileInputStream(file);
            long skipped = 0;
            while (skipped < start) {
                long n = input.skip(start - skipped);
                if (n <= 0) break;
                skipped += n;
            }
            Response response = NanoHTTPD.newFixedLengthResponse(
                    partial ? Response.Status.PARTIAL_CONTENT : Response.Status.OK, mimeOf(file.getName()), input, length);
            response.addHeader("Accept-Ranges", "bytes");
            if (partial) response.addHeader("Content-Range", "bytes " + start + "-" + end + "/" + total);
            return response;
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "file stream failed: %s", e.getMessage());
            return Nano.error(Response.Status.INTERNAL_ERROR, "File failed");
        }
    }

    /**
     * 交接给本机播放器：能不用代理就不用代理。
     * 分三档：
     * 1. 无请求头、无 DRM：直接给原始直链，外部播放器怎么都能播；
     * 2. 只有 UA / Referer：直链 + #EXTVLCOPT 两行，m3u 能表达的头就这两类；
     * 3. 其它任意头（web-sign、X-Client、Cookie 等）或需要 CENC 解密：只能给代理地址，
     *    因为这些头/密钥只有手机端能补上，写不进 m3u。
     */
    private Response handoff(IHTTPSession session) {
        String target = session.getParms().get("u");
        String headers = headerParam(session);
        String key = session.getParms().get("key");
        String title = session.getParms().get("t");
        String host = session.getHeaders().get("host");
        // 本地文件线路给的是 /webplayer/file 这种站内相对地址，外部播放器解析不了，
        // 必须先补成 http://<手机地址>/... 的绝对地址，否则下载到的 m3u 打开就是空白。
        if (!TextUtils.isEmpty(target) && target.startsWith("/") && !TextUtils.isEmpty(host)) {
            target = "http://" + host + target;
        }
        if (!isHttp(target)) return Nano.error(Response.Status.BAD_REQUEST, "Bad url");
        String name = handoffName(title);
        Map<String, String> map = headerMap(headers);
        String ua = headerOf(map, "user-agent");
        String referer = headerOf(map, "referer");
        boolean viaProxy = !TextUtils.isEmpty(key) || !isSimpleHeaders(map);
        StringBuilder body = new StringBuilder("#EXTM3U\n#EXTINF:-1,").append(name).append('\n');
        String where;
        if (!viaProxy) {
            if (!TextUtils.isEmpty(ua)) body.append("#EXTVLCOPT:http-user-agent=").append(ua).append('\n');
            if (!TextUtils.isEmpty(referer)) body.append("#EXTVLCOPT:http-referrer=").append(referer).append('\n');
            body.append(target).append('\n');
            where = "direct";
        } else {
            if (TextUtils.isEmpty(host)) return Nano.error(Response.Status.BAD_REQUEST, "Missing host");
            StringBuilder url = new StringBuilder("http://").append(host);
            if (!TextUtils.isEmpty(key)) {
                url.append(CENC).append("?u=").append(encode(target)).append("&key=").append(encode(key));
            } else {
                url.append(STREAM).append("?u=").append(encode(target));
            }
            if (!TextUtils.isEmpty(headers)) url.append("&h=").append(encode(headers));
            url.append("&k=").append(currentToken());
            body.append(url).append('\n');
            where = "proxy";
        }
        Response response = NanoHTTPD.newFixedLengthResponse(Response.Status.OK, MIME_M3U8, body.toString());
        // 文件名用影片/剧集标题，避免所有 m3u 都叫 webhtv.m3u 被播放器/缓存当成同一个文件。
        response.addHeader("Content-Disposition", "attachment; filename=\"webhtv.m3u\"; filename*=UTF-8''" + encode(name + ".m3u"));
        response.addHeader("Cache-Control", "no-store");
        SpiderDebug.log(TAG, "handoff %s mode=%s title=%s", shortUrl(target), where, name);
        return response;
    }

    /** 交付给本机播放器的 m3u 文件名：保留片名，去掉路径/控制字符并限长。 */
    private String handoffName(String title) {
        String name = TextUtils.isEmpty(title) ? "webhtv" : title;
        name = name.replaceAll("[\\\\/:*?\"<>|\\r\\n\\t]", " ").replaceAll("\\s+", " ").trim();
        if (name.isEmpty()) name = "webhtv";
        return name.length() > 80 ? name.substring(0, 80).trim() : name;
    }

    /** 只取大小写不敏感的头值。 */
    private String headerOf(Map<String, String> map, String name) {
        for (Map.Entry<String, String> entry : map.entrySet()) {
            if (entry.getKey() != null && name.equalsIgnoreCase(entry.getKey().trim())) {
                String value = entry.getValue();
                return value == null ? "" : value.replace('\r', ' ').replace('\n', ' ');
            }
        }
        return "";
    }

    /**
     * m3u 只能补 UA/Referer，其它头（web-sign、X-Client、Cookie、Authorization…）写不进去，
     * 只能继续走代理代发。空头也算"简单"，直接给直链。
     */
    private boolean isSimpleHeaders(Map<String, String> map) {
        for (String name : map.keySet()) {
            if (name == null) continue;
            String lower = name.trim().toLowerCase(Locale.US);
            if (lower.isEmpty() || "user-agent".equals(lower) || "referer".equals(lower)) continue;
            return false;
        }
        return true;
    }

    /**
     * CENC 明文流：u=目标地址，h=请求头，key=站点给的 clearkey（{"keys":[...]} 或 32 位 hex）。
     * Range 与源文件一致（CTR 加解密长度不变），所以浏览器可以正常拖动。
     */
    private Response cenc(IHTTPSession session) {
        String target = session.getParms().get("u");
        String headers = headerParam(session);
        String key = session.getParms().get("key");
        if (!isHttp(target)) {
            SpiderDebug.log(TAG, "cenc rejected: bad target");
            return Nano.error(Response.Status.BAD_REQUEST, "Bad url");
        }
        if (TextUtils.isEmpty(key)) {
            SpiderDebug.log(TAG, "cenc rejected: missing key");
            return Nano.error(Response.Status.BAD_REQUEST, "Missing key");
        }
        return CencStreamer.stream(target, headerMap(headers), key, session.getHeaders().get("range"));
    }

    /** 把 h 参数里的 JSON 头转成 Map，供索引构建复用（索引请求同样需要 UA/Referer）。 */
    private Map<String, String> headerMap(String json) {
        Map<String, String> headers = new java.util.HashMap<>();
        if (TextUtils.isEmpty(json) || !json.trim().startsWith("{")) return headers;
        try {
            com.google.gson.JsonObject object = com.google.gson.JsonParser.parseString(json).getAsJsonObject();
            for (String key : object.keySet()) {
                if (object.get(key).isJsonPrimitive()) headers.put(key, object.get(key).getAsString());
            }
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "header map failed: %s", e.getMessage());
        }
        return headers;
    }

    /**
     * 媒体流：u=目标地址（百分号编码，Nano 已解码），h=请求头 JSON（同样已解码）。
     * Range 原样透传；播放列表（#EXTM3U）会把内部所有 URI 改写回本端点，
     * 因此分片、密钥、初始化段都继续走这里（key 也就自动带上了请求头）。
     */
    private Response stream(IHTTPSession session) throws IOException {
        String target = session.getParms().get("u");
        String headers = headerParam(session);
        String headerKey = session.getParms().get("hk");
        if (!isHttp(target)) {
            SpiderDebug.log(TAG, "stream rejected: bad target");
            return Nano.error(Response.Status.BAD_REQUEST, "Bad url");
        }
        // 组播网关（/rtp/、rtp://）是无限直播流，不认 Range，也不该先发 HEAD 去探：
        // Range 会被上游拒绝，HEAD 拿不到内容类型，mpegts.js 只能报 HttpStatusCodeInvalid。
        boolean liveSource = target.contains("/rtp/") || target.startsWith("rtp://") || target.startsWith("udp://");
        if (liveSource && session.getMethod() == NanoHTTPD.Method.HEAD) {
            return NanoHTTPD.newFixedLengthResponse(Response.Status.OK, "video/mp2t", "");
        }
        // 分片请求很多，只记播放列表和失败，避免把 App 日志刷满。
        boolean playlistRequest = target.toLowerCase(Locale.ROOT).contains("m3u8");
        if (playlistRequest) SpiderDebug.log(TAG, "stream start method=%s target=%s hkeys=%s",
                session.getMethod(), shortUrl(target), headerMap(headers).keySet());
        Request.Builder builder = new Request.Builder().url(target);
        applyHeaders(builder, headers);
        // 透传分片必须是原始字节。OkHttp 只要请求里带了 Range 或自己带 Accept-Encoding，
        // 就不会自动解压响应；上游 CDN 对 .ts 也常回 Content-Encoding: gzip，
        // 这样 hls.js 收到的就是 gzip 字节，demux 直接报 fragParsingError（有总时长、画面不动）。
        // 显式要 identity，下面再对仍然压缩的响应做一次兜底解压。
        builder.header("Accept-Encoding", "identity");
        String range = session.getHeaders().get("range");
        if (!liveSource && !TextUtils.isEmpty(range)) builder.header("Range", range);
        if (session.getMethod() == NanoHTTPD.Method.HEAD) builder.head();
        okhttp3.Response upstream = null;
        try {
            upstream = OkHttp.client(60000).newCall(builder.build()).execute();
            if (playlistRequest || !upstream.isSuccessful()) {
                SpiderDebug.log(TAG, "stream upstream code=%s mime=%s len=%s target=%s",
                        upstream.code(), upstream.header("Content-Type"), upstream.header("Content-Length"), shortUrl(target));
            }
            ResponseBody body = upstream.body();
            if (body == null) {
                upstream.close();
                return Nano.error(Response.Status.INTERNAL_ERROR, "Upstream empty");
            }
            String mime = upstream.header("Content-Type", "application/octet-stream");
            java.io.InputStream raw = body.byteStream();
            boolean inflated = false;
            String encoding = upstream.header("Content-Encoding", "");
            if (!TextUtils.isEmpty(encoding)) {
                String enc = encoding.toLowerCase(Locale.ROOT).trim();
                if ("gzip".equals(enc)) {
                    raw = new java.util.zip.GZIPInputStream(raw, 16384);
                    inflated = true;
                } else if ("deflate".equals(enc)) {
                    raw = new java.util.zip.InflaterInputStream(raw);
                    inflated = true;
                } else if (!"identity".equals(enc)) {
                    SpiderDebug.log(TAG, "stream unexpected encoding=%s target=%s", enc, shortUrl(target));
                }
            }
            if (inflated) SpiderDebug.log(TAG, "stream upstream compressed encoding=%s target=%s", encoding, shortUrl(target));
            // 按内容而不是 URL 判断播放列表：有些源是 /84001?auth_key=...&.m3u8 这种
            // 不带 .m3u8 后缀的地址，Content-Type 也常常是 octet-stream，
            // 只有读头部看 #EXTM3U 才靠得住。
            java.io.BufferedInputStream input = new java.io.BufferedInputStream(raw, 16384);
            byte[] head = new byte[64];
            int read = 0;
            while (read < head.length) {
                int n = input.read(head, read, head.length - read);
                if (n <= 0) break;
                read += n;
            }
            if (isPlaylistHead(head, read)) {
                return playlist(upstream, readAll(head, read, input), headers, headerKey);
            }
            if (!upstream.isSuccessful()) {
                SpiderDebug.log(TAG, "stream non-success body head=%s", new String(head, 0, read, StandardCharsets.UTF_8).replace('\n', ' '));
            }
            java.io.InputStream stream = read > 0
                    ? new java.io.SequenceInputStream(new java.io.ByteArrayInputStream(head, 0, read), input)
                    : input;
            // 分片有没有被截断，只能靠“上游给的长度”和“我们实际发出去的字节数”对比，事后看日志就能定。
            final long upLen = lengthOf(upstream);
            final long[] sent = {0};
            java.io.InputStream counted = new java.io.FilterInputStream(stream) {
                @Override
                public int read() throws IOException {
                    int one = super.read();
                    if (one >= 0) sent[0]++;
                    return one;
                }

                @Override
                public int read(byte[] b, int off, int length) throws IOException {
                    int n = super.read(b, off, length);
                    if (n > 0) sent[0] += n;
                    return n;
                }

                @Override
                public void close() throws IOException {
                    try {
                        super.close();
                    } finally {
                        SpiderDebug.log(TAG, "stream sent=%s upLen=%s mime=%s range=%s", sent[0], upLen, mime, range);
                    }
                }
            };
            // -1 走 chunked：解压后的字节数已经和上游的 Content-Length 无关，
            // 再按压缩前长度发就会永远收不满。三元里不能直接混 int 与 null，先装箱。
            Long lengthOverride = inflated ? Long.valueOf(-1L) : null;
            return passThrough(upstream, counted, mime, lengthOverride);
        } catch (Throwable e) {
            if (upstream != null) upstream.close();
            SpiderDebug.log(TAG, "stream failed url=%s: %s", shortUrl(target), e.getMessage());
            return Nano.error(Response.Status.INTERNAL_ERROR, "Stream failed");
        }
    }

    private void applyHeaders(Request.Builder builder, String encoded) {
        String ua = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Safari/537.36";
        builder.header("User-Agent", ua);
        String json = encoded;
        if (TextUtils.isEmpty(json) || !json.trim().startsWith("{")) return;
        try {
            com.google.gson.JsonObject object = com.google.gson.JsonParser.parseString(json).getAsJsonObject();
            for (String key : object.keySet()) {
                if (!object.get(key).isJsonPrimitive()) continue;
                String name = key.trim();
                // Host/Content-Length 由 OkHttp 自己管理，手改会直接抛异常。
                if (name.isEmpty() || "host".equalsIgnoreCase(name) || "content-length".equalsIgnoreCase(name)) continue;
                builder.header(name, object.get(key).getAsString());
            }
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "headers parse failed: %s", e.getMessage());
        }
    }

    /** 前端诊断日志（不含令牌）：浏览器看不到 console 时，用户在 App 日志里也能看到 HLS 失败原因。 */
    private Response clientLog(IHTTPSession session) {
        String message = session.getParms().get("m");
        if (TextUtils.isEmpty(message)) return Nano.ok("");
        message = message.replace('\r', ' ').replace('\n', ' ');
        if (message.length() > 1600) message = message.substring(0, 1600) + "…";
        SpiderDebug.log(TAG, "client %s", message);
        return NanoHTTPD.newFixedLengthResponse(Response.Status.OK, "text/plain; charset=utf-8", "ok");
    }

    private Response playlist(okhttp3.Response upstream, String text, String headers, String headerKey) throws IOException {
        try (upstream) {
            if (!upstream.isSuccessful()) {
                SpiderDebug.log(TAG, "playlist rejected code=%s target=%s", upstream.code(), shortUrl(upstream.request().url().toString()));
                return Nano.error(status(upstream.code()), "Playlist HTTP " + upstream.code());
            }
            String head = text.startsWith("\uFEFF") ? text.substring(1) : text;
            if (!head.trim().startsWith("#EXTM3U")) {
                SpiderDebug.log(TAG, "playlist invalid head=%s", head.length() > 80 ? head.substring(0, 80).replace('\n', ' ') : head.replace('\n', ' '));
                return Nano.error(Response.Status.BAD_REQUEST, "Invalid playlist");
            }
            HttpUrl base = upstream.request().url();
            String rewritten = rewrite(base, head, headers, headerKey);
            SpiderDebug.log(TAG, "playlist bytes=%s->%s base=%s", text.length(), rewritten.length(), shortUrl(base.toString()));
            Response response = NanoHTTPD.newFixedLengthResponse(Response.Status.OK, MIME_M3U8, rewritten);
            response.addHeader("Cache-Control", "no-store");
            return response;
        }
    }

    private String rewrite(HttpUrl base, String text, String headers, String headerKey) {
        String[] lines = text.replace("\r\n", "\n").replace('\r', '\n').split("\n", -1);
        StringBuilder out = new StringBuilder(text.length() + 1024);
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            String trimmed = line.trim();
            if (!trimmed.isEmpty() && !trimmed.startsWith("#")) {
                line = link(base, trimmed, headers, headerKey);
            } else if (trimmed.startsWith("#") && trimmed.contains("URI=\"")) {
                line = rewriteUriAttributes(base, line, headers, headerKey);
            }
            out.append(line);
            if (i + 1 < lines.length) out.append('\n');
        }
        return out.toString();
    }

    private String rewriteUriAttributes(HttpUrl base, String line, String headers, String headerKey) {
        Matcher matcher = URI_ATTR.matcher(line);
        StringBuffer out = new StringBuffer();
        while (matcher.find()) {
            String replacement = "URI=\"" + link(base, matcher.group(1), headers, headerKey) + "\"";
            matcher.appendReplacement(out, Matcher.quoteReplacement(replacement));
        }
        matcher.appendTail(out);
        return out.toString();
    }

    /** 相对路径按播放列表自身地址解析，再编码进本端点的 u 参数。 */
    private String link(HttpUrl base, String value, String headers, String headerKey) {
        HttpUrl resolved = base.resolve(value);
        String absolute = resolved == null ? value : resolved.toString();
        StringBuilder builder = new StringBuilder(STREAM).append("?u=").append(encode(absolute));
        if (!TextUtils.isEmpty(headers)) builder.append("&h=").append(encode(headers));
        else if (!TextUtils.isEmpty(headerKey)) builder.append("&hk=").append(encode(headerKey));
        // 改写出来的子播放列表/分片也要带令牌，否则 hls.js 拿到的全是 401，表现为黑屏。
        builder.append("&k=").append(encode(currentToken()));
        return builder.toString();
    }

    private Response passThrough(okhttp3.Response upstream, InputStream body, String mime) {
        return passThrough(upstream, body, mime, null);
    }

    /**
     * @param lengthOverride 非 null 时用它当响应长度：解压过的响应不能再沿用上游的 Content-Length，
     *                       否则浏览器按压缩前的字节数等待，永远收不满，播放器就停在「有总时长、画面不动」。
     *                       传 -1 表示走 chunked。
     */
    private Response passThrough(okhttp3.Response upstream, InputStream body, String mime, Long lengthOverride) {
        // 不用三元：Long 与 long 混在一个三元里会先对 Long 拆箱，null 就炸。
        long length = lengthOf(upstream);
        if (lengthOverride != null) length = lengthOverride;
        InputStream input = new FilterInputStream(body) {
            @Override
            public void close() throws IOException {
                try {
                    super.close();
                } finally {
                    upstream.close();
                }
            }
        };
        Response response = length >= 0
                ? NanoHTTPD.newFixedLengthResponse(status(upstream.code()), mime, input, length)
                : NanoHTTPD.newChunkedResponse(status(upstream.code()), mime, input);
        copy(upstream, response, "Accept-Ranges");
        copy(upstream, response, "Content-Range");
        return response;
    }

    private void copy(okhttp3.Response upstream, Response response, String name) {
        String value = upstream.header(name);
        if (!TextUtils.isEmpty(value)) response.addHeader(name, value);
    }

    /** 书架列表：章节表按章单独取，这里只给书的元信息与进度。 */
    /**
     * 前端入口能力位。
     *
     * <ul>
     *   <li>{@code books}：App 书架里有没有书。空书架时前端不显示「书架」按钮。</li>
     *   <li>{@code smb}：本机分享在跑，或局域网里至少有一台已保存的 SMB 主机能连上。
     *       全都不可达时不显示「SMB」按钮。</li>
     * </ul>
     */
    private Response features() {
        JsonObject body = new JsonObject();
        body.addProperty("books", WebPlayerSettings.showsBooks() && hasBooks());
        body.addProperty("smb", hasOnlineSmb());
        Response response = json(body.toString());
        response.addHeader("Cache-Control", "no-store");
        return response;
    }

    /**
     * 详情补 vod_id。
     *
     * <p>有些站源（例如 XBPQ 的金牌影视）详情里只给 vod_name/vod_pic，不回 vod_id，
     * 网页端拿这条件去写历史/收藏时找不到主键，于是“播放不进历史”“收藏点了就说已取消”。
     * vod_id 本来就是这次请求的 ids，这里直接补回去，前端和后续链路都按真实 id 走。
     */
    private String backfillDetailIds(String text, String ids) {
        try {
            String first = ids.split(",")[0].trim();
            if (TextUtils.isEmpty(first)) return text;
            com.google.gson.JsonElement element = com.google.gson.JsonParser.parseString(text);
            if (element == null || !element.isJsonObject()) return text;
            com.google.gson.JsonObject root = element.getAsJsonObject();
            JsonArray list = root.getAsJsonArray("list");
            if (list == null || list.size() != 1) return text;
            com.google.gson.JsonElement one = list.get(0);
            if (one == null || !one.isJsonObject()) return text;
            com.google.gson.JsonObject item = one.getAsJsonObject();
            String current = item.has("vod_id") && item.get("vod_id").isJsonPrimitive() ? item.get("vod_id").getAsString() : "";
            if (!TextUtils.isEmpty(current) && !"0".equals(current)) return text;
            item.addProperty("vod_id", first);
            SpiderDebug.log(TAG, "detail vod_id backfilled id=%s", first);
            return root.toString();
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "detail vod_id backfill failed: %s", e.getMessage());
            return text;
        }
    }

    /** 从 ac=config 的返回里剔掉网页端屏蔽的站点，其余字段原样保留。 */
    private String filterWebPlayerSites(String text) {
        try {
            java.util.Set<String> blocked = WebPlayerSettings.blockedSites();
            if (TextUtils.isEmpty(text)) return text;
            com.google.gson.JsonElement element = com.google.gson.JsonParser.parseString(text);
            if (element == null || !element.isJsonObject()) return text;
            com.google.gson.JsonObject root = element.getAsJsonObject();
            JsonArray sites = root.getAsJsonArray("sites");
            if (sites == null) return text;
            JsonArray kept = new JsonArray();
            int hiker = 0;
            for (int i = 0; i < sites.size(); i++) {
                com.google.gson.JsonElement one = sites.get(i);
                if (one == null || !one.isJsonObject()) {
                    kept.add(one);
                    continue;
                }
                com.google.gson.JsonObject site = one.getAsJsonObject();
                String key = site.has("key") && site.get("key").isJsonPrimitive() ? site.get("key").getAsString() : "";
                if (WebPlayerSettings.isSiteBlocked(key)) continue;
                // 海阔小程序源在网页端一律按海阔视图渲染：浏览器本来就是 WebView，
                // 整页渲染比网页端自己那套列表更贴近小程序原本的排版，也和手机端视图设置无关。
                // /vod/api 的清单里 api 已被改写成网关地址，原始 hiker://site/ 前缀在那里就没了，
                // 所以这里以清单自带的 hiker 标记为准；matches(api) 只是给直连站点镜像的配置兜底。
                boolean isHiker = site.has("hiker") && site.get("hiker").isJsonPrimitive() && site.get("hiker").getAsBoolean();
                String api = site.has("api") && site.get("api").isJsonPrimitive() ? site.get("api").getAsString() : "";
                if (isHiker || com.fongmi.android.tv.plugin.hiker.HikerSpider.matches(api)) {
                    site.addProperty("hiker", true);
                    hiker++;
                }
                kept.add(site);
            }
            root.add("sites", kept);
            // 打标结果必须留痕：网页端是不是走海阔视图只取决于这个标记，
            // 少了它网页端就静默退回自己那套列表，从界面上看不出区别。
            SpiderDebug.log(TAG, "site filter keep=%s hiker=%s hidden=%s", kept.size(), hiker, sites.size() - kept.size());
            return root.toString();
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "site filter failed: %s", e.getMessage());
            return text;
        }
    }

    /**
     * 站源阅读内容解析：网页端浏览站源时，点一条图集/小说条目先来这里问一次。
     *
     * <p>返回 {@code kind=novel|pics} 时前端进阅读页；返回空对象表示这条不是阅读内容，
     * 前端按普通播放流程继续走。书架里的站源书走 /webplayer/book，两条路共用同一套解析。
     */
    private Response read(IHTTPSession session) {
        String url = session.getParms().get("url");
        if (TextUtils.isEmpty(url)) return jsonError(Response.Status.BAD_REQUEST, "缺少章节地址");
        String key = session.getParms().get("key");
        String flag = session.getParms().get("flag");
        String title = session.getParms().get("title");
        JsonObject body;
        try {
            body = WebPlayerBooks.chapter(key, flag, url, TextUtils.isEmpty(title) ? "" : title);
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "read failed key=%s url=%s: %s", key, shortUrl(url), e.toString());
            return jsonError(Response.Status.BAD_REQUEST, "这一章解析失败：" + e.getMessage());
        }
        if (!body.has("kind")) return json("{\"video\":true}");
        Response response = json(body.toString());
        response.addHeader("Cache-Control", "no-store");
        return response;
    }

    private boolean hasBooks() {
        try {
            JsonArray list = WebPlayerBooks.list().getAsJsonArray("list");
            return list != null && list.size() > 0;
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "features books failed: %s", e.getMessage());
            return false;
        }
    }

    /** 本机分享算在线；远程主机按保存的地址逐个探活，任一可达即算局域网里有 SMB。 */
    private boolean hasOnlineSmb() {
        try {
            if (!TextUtils.isEmpty(localShareHost())) return true;
            String saved = App.get().getSharedPreferences("smb_hosts", 0).getString("saved", "{}");
            com.google.gson.JsonObject object = com.google.gson.JsonParser.parseString(saved).getAsJsonObject();
            java.util.Set<String> hosts = object.keySet();
            if (hosts.isEmpty()) return false;
            boolean[] online = probeSmbHosts(hosts);
            for (boolean one : online) if (one) return true;
            return false;
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "features smb failed: %s", e.getMessage());
            return false;
        }
    }

    /**
     * 书架列表 + 这个令牌自己的阅读进度。
     *
     * <p>网页端的阅读进度按令牌分区存（与播放历史同一套分区方式），既不进 App 书架记录，
     * 也不跨令牌共享：另一个浏览器/另一台设备拿到的令牌看到的是它自己的进度。
     */
    private Response books(String token) {
        JsonObject root = WebPlayerBooks.list();
        JsonArray list = root.getAsJsonArray("list");
        JsonObject progress = readerProgress(token);
        for (int i = 0; i < list.size(); i++) {
            JsonObject item = list.get(i).getAsJsonObject();
            String id = item.has("id") ? item.get("id").getAsString() : "";
            if (!TextUtils.isEmpty(id) && progress.has(id)) {
                try {
                    item.addProperty("resume", progressChapter(progress.get(id)));
                } catch (Throwable ignored) {
                }
            }
        }
        return json(root.toString());
    }

    /** 某一章的正文或图片；解析失败按 JSON 错误回，前端能直接显示原因。 */
    private Response book(IHTTPSession session, String token) {
        String id = session.getParms().get("id");
        if (TextUtils.isEmpty(id)) return jsonError(Response.Status.BAD_REQUEST, "缺少书 id");
        int chapter = (int) parseLong(session.getParms().get("chapter"), 0L);
        JsonObject body;
        try {
            body = WebPlayerBooks.content(id, chapter);
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "book error id=%s chapter=%d: %s", id, chapter, e.toString());
            return jsonError(Response.Status.INTERNAL_ERROR, "解析失败");
        }
        com.google.gson.JsonElement error = body.get("error");
        if (error != null && error.isJsonPrimitive()) return jsonError(Response.Status.BAD_REQUEST, error.getAsString());
        // 只记这个令牌自己的进度，不碰 App 书架里的 lastChapter。
        int current = body.has("current") ? body.get("current").getAsInt() : chapter;
        // 读的就是上次那一章时，把章内滚动位置一并带回去，长章节不用又从头翻。
        double scroll = savedScroll(token, id, current);
        body.addProperty("scroll", scroll);
        saveReaderProgress(token, id, current, scroll);
        Response response = json(body.toString());
        response.addHeader("Cache-Control", "no-store");
        return response;
    }

    /** 章内滚动位置（0~1）：回到上次那一章时从原处接着读。 */
    private Response progressSave(IHTTPSession session, String token) {
        String id = session.getParms().get("id");
        if (TextUtils.isEmpty(id)) return jsonError(Response.Status.BAD_REQUEST, "缺少书 id");
        int chapter = (int) parseLong(session.getParms().get("chapter"), 0L);
        double scroll = parseDouble(session.getParms().get("scroll"), 0d);
        saveReaderProgress(token, id, Math.max(0, chapter), Math.max(0d, Math.min(1d, scroll)));
        return json("{\"ok\":true}");
    }

    private double savedScroll(String token, String id, int chapter) {
        try {
            com.google.gson.JsonElement element = readerProgress(token).get(id);
            // 老格式是纯章节号，没有滚动位置可用
            if (element == null || !element.isJsonObject()) return 0d;
            JsonObject entry = element.getAsJsonObject();
            if (progressChapter(entry) != chapter) return 0d;
            return entry.has("p") ? entry.get("p").getAsDouble() : 0d;
        } catch (Throwable e) {
            return 0d;
        }
    }

    /** 进度条目老格式是纯章节号，新格式是 {c:章号, p:滚动比例}，两种都要能读。 */
    private int progressChapter(com.google.gson.JsonElement entry) {
        if (entry == null) return 0;
        if (entry.isJsonPrimitive()) return entry.getAsInt();
        if (!entry.isJsonObject()) return 0;
        JsonObject object = entry.getAsJsonObject();
        return object.has("c") ? object.get("c").getAsInt() : 0;
    }

    /** 令牌分区里的阅读进度：{书 id: 章节下标}。 */
    private JsonObject readerProgress(String token) {
        try {
            String raw = storePrefs(token).getString(READER_PROGRESS, "");
            if (TextUtils.isEmpty(raw)) return new JsonObject();
            com.google.gson.JsonElement element = com.google.gson.JsonParser.parseString(raw);
            return element != null && element.isJsonObject() ? element.getAsJsonObject() : new JsonObject();
        } catch (Throwable e) {
            return new JsonObject();
        }
    }

    /** 只存这个令牌自己的进度，条目超过 60 本时清空重来，避免偏好无限膨胀。 */
    private void saveReaderProgress(String token, String id, int chapter, double scroll) {
        if (TextUtils.isEmpty(token) || TextUtils.isEmpty(id)) return;
        try {
            JsonObject progress = readerProgress(token);
            if (progress.size() > 60) progress = new JsonObject();
            JsonObject entry = new JsonObject();
            entry.addProperty("c", Math.max(0, chapter));
            entry.addProperty("p", Math.max(0d, Math.min(1d, scroll)));
            progress.add(id, entry);
            storePrefs(token).edit().putString(READER_PROGRESS, progress.toString()).apply();
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "reader progress save failed id=%s: %s", id, e.toString());
        }
    }

    private Response json(String text) {
        return NanoHTTPD.newFixedLengthResponse(Response.Status.OK, "application/json; charset=utf-8", text);
    }

    /** 网页端只能请求当前 WebHome 站点同域的页面，避免本地服务被当成任意 URL 抓取器。 */
    private String sameSitePage(Site site, String raw, String baseRaw) {
        if (TextUtils.isEmpty(raw) || raw.length() > 4096) return "";
        try {
            android.net.Uri target = android.net.Uri.parse(raw.trim());
            String scheme = target.getScheme();
            if (!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme)) return "";
            String host = target.getHost();
            if (TextUtils.isEmpty(host)) return "";
            host = host.toLowerCase(java.util.Locale.ROOT);
            if (sameHost(host, site.getHomePage())) return target.toString();
            // 首页可能先落到发布页，再跳到真正地址；允许当前临时页所在主机继续抓取。
            if (!TextUtils.isEmpty(baseRaw) && sameHost(host, baseRaw)) return target.toString();
            return "";
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "webhome page invalid: %s", e.getMessage());
            return "";
        }
    }

    private boolean sameHost(String targetHost, String pageUrl) {
        try {
            android.net.Uri page = android.net.Uri.parse(pageUrl);
            String pageHost = page.getHost();
            if (TextUtils.isEmpty(pageHost)) return false;
            pageHost = pageHost.toLowerCase(java.util.Locale.ROOT);
            return targetHost.equals(pageHost) || targetHost.endsWith("." + pageHost);
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** 给网页端接口的统一错误格式：前端按 JSON 解析，不能把 500 的纯文本当成“非 JSON”。 */
    private Response jsonError(Response.Status status, String message) {
        com.google.gson.JsonObject body = new com.google.gson.JsonObject();
        body.addProperty("error", TextUtils.isEmpty(message) ? status.getDescription() : message);
        Response response = NanoHTTPD.newFixedLengthResponse(status, "application/json; charset=utf-8", body.toString());
        response.addHeader("Cache-Control", "no-store");
        return response;
    }

    private Response.Status status(int code) {
        Response.Status status = Response.Status.lookup(code);
        return status == null ? Response.Status.INTERNAL_ERROR : status;
    }

    /** 头部是否 #EXTM3U：容忍 BOM / 空白，前 64 字节足够判断。 */
    private boolean isPlaylistHead(byte[] head, int length) {
        String text = new String(head, 0, length, StandardCharsets.UTF_8).trim();
        return text.startsWith("#EXTM3U") || text.startsWith("\uFEFF#EXTM3U");
    }

    private String readAll(byte[] head, int length, InputStream input) throws IOException {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        out.write(head, 0, length);
        byte[] buffer = new byte[8192];
        int n;
        while ((n = input.read(buffer)) != -1) {
            if (n > 0) out.write(buffer, 0, n);
        }
        return out.toString("UTF-8");
    }

    /** 原始长度：OkHttp 解压后 contentLength 可能是 -1，交给 Nano 走 chunked。 */
    private long lengthOf(okhttp3.Response upstream) {
        ResponseBody body = upstream.body();
        if (body == null) return -1;
        String encoding = upstream.header("Content-Encoding");
        if (encoding != null && !encoding.equalsIgnoreCase("identity")) return -1;
        return body.contentLength();
    }

    private boolean isHttp(String url) {
        return !TextUtils.isEmpty(url) && (url.startsWith("http://") || url.startsWith("https://"));
    }

    /** 路径段编码：文件名里的中文、空格都要转义，斜杠不能转义。 */
    private String encodeSegment(String value) {
        return encode(value);
    }

    private String encode(String value) {
        return URLEncoder.encode(value == null ? "" : value, StandardCharsets.UTF_8).replace("+", "%20");
    }

    private String shortUrl(String url) {
        if (TextUtils.isEmpty(url)) return "";
        return url.length() <= 120 ? url : url.substring(0, 120) + "...";
    }
}
