package com.fongmi.android.tv.api;

import android.net.Uri;
import android.os.SystemClock;
import android.text.TextUtils;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.collection.ArrayMap;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.api.config.VodConfig;
import com.fongmi.android.tv.api.loader.BaseLoader;
import com.fongmi.android.tv.api.loader.SiteContext;
import com.fongmi.android.tv.bean.Class;
import com.fongmi.android.tv.bean.Episode;
import com.fongmi.android.tv.bean.Flag;
import com.fongmi.android.tv.bean.History;
import com.fongmi.android.tv.bean.Result;
import com.fongmi.android.tv.bean.Site;
import com.fongmi.android.tv.bean.Vod;
import com.fongmi.android.tv.db.AppDatabase;
import com.fongmi.android.tv.event.CatWebEvent;
import com.fongmi.android.tv.player.Source;
import com.fongmi.android.tv.player.extractor.Thunder;
import com.fongmi.android.tv.utils.TorrentUrl;
import com.fongmi.android.tv.player.PlaybackInputDiagnostics;
import com.fongmi.android.tv.player.danmaku.DanmakuUrlPolicy;
import com.fongmi.android.tv.player.engine.PlaySpec;
import com.fongmi.android.tv.player.extractor.Thunder;
import com.fongmi.android.tv.player.exo.LocalProxyPreloadPolicy;
import com.fongmi.android.tv.player.exo.LocalProxyPreloadTask;
import com.fongmi.android.tv.player.exo.MediaSourceFactory;
import com.fongmi.android.tv.playback.vod.isolation.VodResolveClient;
import com.fongmi.android.tv.server.Server;
import com.fongmi.android.tv.setting.PlayerSetting;
import com.fongmi.android.tv.setting.SiteHealthStore;
import com.fongmi.android.tv.smb.SmbCastSource;
import com.fongmi.android.tv.smb.SmbFolder;
import com.fongmi.android.tv.smb.SmbClient;
import com.fongmi.android.tv.utils.PushParser;
import com.fongmi.android.tv.utils.ResUtil;
import com.fongmi.android.tv.utils.Sniffer;
import com.fongmi.android.tv.utils.VodDetailCache;
import com.fongmi.android.tv.web.WebHomeInlineVodStore;
import com.github.catvod.crawler.Spider;
import com.github.catvod.crawler.SpiderNull;
import com.github.catvod.crawler.SpiderDebug;
import com.github.catvod.net.OkHttp;
import com.github.catvod.utils.Prefers;
import com.github.catvod.utils.Util;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import okhttp3.Call;
import okhttp3.HttpUrl;
import okhttp3.Response;

public class SiteApi {

    public static final String PUSH = "push_agent";
    /** 进详情前等在跑的 init 落完的上限，见 {@link SiteContext#awaitQuiescent}。 */
    private static final long DETAIL_QUIET_TIMEOUT_MS = 900L;
    /**
     * 详情缓存的结构版本：详情解析语义一变就抬这个数，让老缓存整体失效。
     * v2：hiker 源不再把「详情页地址」当成唯一一集（那批脏缓存必须作废，否则站点恢复后仍是 1 集）。
     * v3：详情页选集里混进封面图/收藏按钮、一集被 $ 切碎的脏数据要作废。
     * v6：条目地址落在规则 pages 的详情页（青花瓷 erji）时改用该页规则取详情，旧的「只有 1 集原始地址」作废。
     * v7：整条条目就是一段 {@code @lazyRule} 点击脚本时按单集交付（以前被按换行拆成 8 集的脏缓存要作废）。
     */
    private static final int DETAIL_CACHE_VERSION = 7;

    public static final String PREPARED_TRANSPORT = "com.fongmi.android.tv.extra.PREPARED_TRANSPORT";
    private static final Pattern PIC_HEADERS = Pattern.compile("@(?:Headers|Cookie|Referer|User-Agent)=");
    private static final Pattern URI_SCHEME = Pattern.compile("[a-zA-Z][a-zA-Z0-9+.-]*:");
    private static final Map<Result, Boolean> PREPARED_MEDIA = java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());
    private static final Map<PreparedVodPlayer, Boolean> RAW_ONLY_PREPARED = java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());
    private static final Map<PreparedVodPlayer, LocalProxyPreloadPolicy.Origin> LOCAL_PROXY_RAW = java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());
    private static final Map<PreparedVodPlayer, LocalProxyPreloadTask> LOCAL_PROXY_TASKS = java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());
    private static final Map<Result, PreparedVodPlayer> LOCAL_QUEUE_SOURCES = java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());
    private static final Map<PreparedVodPlayer, String> EXTERNAL_LOOPBACK_RAW = java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());
    private static final java.util.concurrent.atomic.AtomicBoolean JAR_PRELOAD_ACTIVE = new java.util.concurrent.atomic.AtomicBoolean();
    private static final long JAR_PRELOAD_TIMEOUT_MS = 15_000L;

    public static boolean usesPreparedTransport(@Nullable Result result) {
        return PREPARED_MEDIA.containsKey(result);
    }

    public static final class PreparedTransportRefused extends IOException {
        private final String mediaId;

        public PreparedTransportRefused() { this(null); }

        public PreparedTransportRefused(@Nullable String mediaId) {
            super("Prepared playback transport refused");
            this.mediaId = mediaId;
        }
    }

    public static boolean isPreparedTransportRefusalFor(Throwable error, String mediaId) {
        for (int i = 0; error != null && i < 12; i++, error = error.getCause()) {
            if (error instanceof PreparedTransportRefused refused && mediaId.equals(refused.mediaId)) return true;
        }
        return false;
    }

    public static boolean claimPreparedTransportRefusal(@Nullable Result result, Throwable error) {
        for (int i = 0; error != null && i < 12; i++, error = error.getCause()) {
            if (error instanceof PreparedTransportRefused) return PREPARED_MEDIA.remove(result) != null;
        }
        return false;
    }

    public static String call(@NonNull Site site, @NonNull ArrayMap<String, String> params) throws IOException {
        try (Response response = newCall(site, params).execute()) {
            return response.body().string();
        }
    }

    private static Call newCall(Site site, ArrayMap<String, String> params) {
        String extend = site.getExt();
        if (!extend.isEmpty()) params.put("extend", extend);
        return extend.length() <= 1000 ? OkHttp.newCall(site.getApi(), site.getHeader(), params) : OkHttp.newCall(site.getApi(), site.getHeader(), OkHttp.toBody(params));
    }

    private static Result callResult(Site site, ArrayMap<String, String> params, String action) throws IOException {
        try (Response response = newCall(site, params).execute()) {
            return readResult(site, response, action);
        }
    }

    private static Result readResult(Site site, Response response, String action) throws IOException {
        String body = response.body().string();
        SpiderDebug.log(action, body);
        return parseResult(site, response.request().url(), body);
    }

    static Result parseResult(Site site, HttpUrl base, String body) {
        int type = site.getType();
        Result result = Result.fromType(type, body);
        if (type == 0 || type == 1) for (Vod vod : result.getList()) resolvePic(vod, base);
        return result;
    }

    private static String requireHomeBody(Response response) throws IOException {
        if (!response.isSuccessful()) throw new IOException("HTTP " + response.code());
        return response.body() == null ? "" : response.body().string();
    }

    private static Result parseStrictHomeResult(Site site, HttpUrl base, String body) throws Exception {
        if (body == null || body.trim().isEmpty()) throw new IOException("Empty home response");
        int type = site.getType();
        Result result;
        if (type == 0) {
            var root = org.simpleframework.xml.stream.NodeBuilder.read(new java.io.StringReader(body));
            if (root == null || !"rss".equalsIgnoreCase(root.getName())) throw new IOException("Invalid home XML");
            result = new org.simpleframework.xml.core.Persister().read(Result.class, root, false);
            if (result == null) throw new IOException("Empty home XML");
            result.trans();
        } else {
            result = App.gson().fromJson(body, Result.class);
            if (result == null) throw new IOException("Empty home JSON");
            result.trans();
        }
        if (type == 0 || type == 1) for (Vod vod : result.getList()) resolvePic(vod, base);
        return result;
    }

    static Result parseSpiderHomeResult(String body) throws IOException {
        if (body == null || body.trim().isEmpty()) return Result.empty();
        try {
            Result result = App.gson().fromJson(body, Result.class);
            if (result == null) throw new IOException("Invalid spider home JSON");
            return result.trans();
        } catch (IOException e) {
            throw e;
        } catch (Exception e) {
            throw new IOException("Invalid spider home JSON", e);
        }
    }

    static void resolvePic(Vod vod, HttpUrl base) {
        if (vod == null || base == null) return;
        String pic = vod.getPic();
        if (pic.isEmpty() || URI_SCHEME.matcher(pic).lookingAt()) return;
        Matcher matcher = PIC_HEADERS.matcher(pic);
        int end = matcher.find() ? matcher.start() : pic.length();
        if (end == 0) return;
        HttpUrl resolved = base.resolve(pic.substring(0, end));
        if (resolved != null) vod.setPic(resolved + pic.substring(end));
    }

    private static boolean isSpider(@NonNull Site site) {
        return site.getType() == 3;
    }

    @NonNull
    public static AutoCloseable danmaku(@NonNull Uri uri, @NonNull Consumer<JSONObject> emit) throws Exception {
        if (emit == null) throw new IllegalArgumentException("Danmaku listener is required");
        DanmakuUrlPolicy.SpiderSource source = DanmakuUrlPolicy.parseSpider(uri);
        AutoCloseable subscription = BaseLoader.get().getSpider(source.siteKey()).danmaku(source.id(), emit);
        if (subscription == null) throw new IllegalStateException("Spider danmaku requires a subscription handle");
        return subscription;
    }

    private static String ac(int type) {
        return type == 0 ? "videolist" : "detail";
    }

    @NonNull
    public static Result homeContent(@NonNull Site site) throws Exception {
        long start = System.currentTimeMillis();
        try {
            Result result = homeContentRaw(site);
            SiteHealthStore.recordHome(site, true, result.getList().size(), System.currentTimeMillis() - start, "");
            return result;
        } catch (Exception e) {
            SiteHealthStore.recordHome(site, false, 0, System.currentTimeMillis() - start, e.getMessage());
            throw e;
        }
    }

    @NonNull
    private static Result homeContentRaw(@NonNull Site site) throws Exception {
        SiteContext.markBrowse(site);
        if (isSpider(site)) {
            Spider spider = site.recent().spider();
            boolean crash = Prefers.getBoolean("crash");
            String home = crash ? "" : spider.homeContent(true);
            String video = crash ? "" : spider.homeVideoContent();
            Prefers.put("crash", false);
            logPayload("home", "home", home);
            logPayload("homeVideo", "homeVideo", video);
            SiteContext.markWarm(site);
            List<Vod> list = Result.fromJson(video).getList();
            Result result;
            try {
                result = parseSpiderHomeResult(home);
            } catch (IOException e) {
                if (list.isEmpty()) throw e;
                result = Result.empty();
            }
            if (!list.isEmpty()) result.setList(list);
            setTypes(site, result);
            return result;
        } else if (site.getType() == 4) {
            ArrayMap<String, String> params = new ArrayMap<>();
            params.put("filter", "true");
            try (Response response = newCall(site.fetchExt(), params).execute()) {
                String homeContent = requireHomeBody(response);
                logPayload("home", "home", homeContent);
                Result result = parseStrictHomeResult(site, response.request().url(), homeContent);
                setTypes(site, result);
                return result;
            }
        } else {
            try (Response response = OkHttp.newCall(site.getApi(), site.getHeader()).execute()) {
                String homeContent = requireHomeBody(response);
                logPayload("home", "home", homeContent);
                Result result = fetchPic(site, parseStrictHomeResult(site, response.request().url(), homeContent));
                setTypes(site, result);
                return result;
            }
        }
    }

    @NonNull
    public static Result categoryContent(@NonNull String key, @NonNull String tid, @NonNull String page, boolean filter, @NonNull HashMap<String, String> extend) throws Exception {
        long start = System.currentTimeMillis();
        try {
            Result result = categoryContentRaw(key, tid, page, filter, extend);
            SiteHealthStore.recordCategory(key, true, result.getList().size(), System.currentTimeMillis() - start, "");
            return result;
        } catch (Exception e) {
            SiteHealthStore.recordCategory(key, false, 0, System.currentTimeMillis() - start, e.getMessage());
            throw e;
        }
    }

    @NonNull
    private static Result categoryContentRaw(@NonNull String key, @NonNull String tid, @NonNull String page, boolean filter, @NonNull HashMap<String, String> extend) throws Exception {
        SpiderDebug.log("category", "key=%s,tid=%s,page=%s,filter=%s %s", key, tid, page, filter, extendShape(extend));
        Site site = VodConfig.get().getSite(key);
        SiteContext.markBrowse(site);
        if (isSpider(site)) {
            Spider categorySpider = site.recent().spider();
            // 分类不拿锁、不排队，但必须确认当前环境就是这个源的：搜索会把别的源 init 上来，
            // 回来刷新分类时若直接复用"最近实例"，读到的可能是别人的环境（XBPQ 这类把状态放静态字段的 jar）。
            SiteContext.ensureOwner(site, categorySpider);
            String categoryContent = categorySpider.categoryContent(tid, page, filter, extend);
            SiteContext.markWarm(site);
            logPayload("category", "category", categoryContent);
            return Result.fromJson(categoryContent);
        } else {
            ArrayMap<String, String> params = new ArrayMap<>();
            if (site.getType() == 1 && !extend.isEmpty()) params.put("f", App.gson().toJson(extend));
            if (site.getType() == 4) params.put("ext", Util.base64(App.gson().toJson(extend), Util.URL_SAFE));
            params.put("ac", ac(site.getType()));
            params.put("t", tid);
            params.put("pg", page);
            return callResult(site, params, "category");
        }
    }

    /**
     * 进详情前的预热：只在该源"这次 init 之后还没跑过任何真实请求"时执行。
     *
     * <p>为什么需要它：XBPQ 这类源的请求头是 {@code web-sign${{sign}}#X-Client${{client}}}，
     * {@code sign}/{@code client} 不是常量，而是规则里"变量预加载"临时拉站点 JS 算出来、再
     * 写入规则的值。搜索会把环境 init 成别的源（静态实例的 jar 尤其），回到本源进详情时壳要
     * 先 init 一次，规则随之重建、写入的变量一起没了。详情是这条链上的**第一个**请求，规则
     * 来不及重算就把字面 {@code {{sign}}} 发出去，站点直接回 45x（见 3Qpc 的 458/457）。
     *
     * <p>预热先按该源自己的规则跑一次只读的首页，让它的规则链走一遍。但首页不一定够：有的源
     * {@code homeContent} 走"分类数据直出"提前返回（日志里 3Qpc 的 {@code preheat ok,size=683} 就是
     * 这一种），"变量预加载"没被执行，变量仍是空的。真正要解决的是"为什么会走到这个分支"，
     * 而不是在这里补一次搜索：见 SiteContext.initOwner 的说明。
     *
     * <p>失败不阻断详情：预热只为把变量算出来，站点不给首页就当冷启动照旧发详情，由它自己报错。
     */
    private static void preheatIfCold(@NonNull Site site, @NonNull Spider spider) {
        preheatIfCold(site, spider, false);
    }

    private static void preheatIfCold(@NonNull Site site, @NonNull Spider spider, boolean force) {
        if (!force && SiteContext.isWarm(site)) return;
        long start = System.currentTimeMillis();
        try {
            String home = spider.homeContent(true);
            SpiderDebug.log("preheat", "site=%s,mode=home,ok,cost=%dms,size=%d,body=%s" , site.getKey(), System.currentTimeMillis() - start, home == null ? 0 : home.length(), clip(home));
        } catch (Throwable e) {
            SpiderDebug.log("preheat", "site=%s,mode=home,error=%s,cost=%dms", site.getKey(), e, System.currentTimeMillis() - start);
        }
    }

    /**
     * 大块返回体只记「形状」，不记原文。
     *
     * <p>整段首页/分类 JSON 落日志会连脚本一起打出来：一条首页响应就是两万字、十几个分组，
     * 日志被切成十几段之后，真正要看的「有几组筛选、每组几个取值、列表几条」全被埋掉了。
     * 这里只留长度 + 分类名单 + 筛选组与取值数 + 条目抽样，排查时一眼能对，也不会刷屏。
     */
    private static void logPayload(String tag, String label, String json) {
        if (TextUtils.isEmpty(json)) {
            SpiderDebug.log(tag, "%s 空返回", label);
            return;
        }
        SpiderDebug.log(tag, "%s %s", label, payloadShape(json));
    }

    private static String payloadShape(String json) {
        StringBuilder sb = new StringBuilder("len=").append(json.length());
        try {
            JSONObject object = new JSONObject(json);
            org.json.JSONArray classes = object.optJSONArray("class");
            if (classes != null) {
                sb.append(" 分类=").append(classes.length()).append('[');
                for (int i = 0, n = 0; i < classes.length() && n < 8; i++, n++) {
                    JSONObject item = classes.optJSONObject(i);
                    if (item == null) continue;
                    String name = item.optString("type_name");
                    if (TextUtils.isEmpty(name)) name = item.optString("name");
                    if (n > 0) sb.append(',');
                    sb.append(clip(name));
                }
                if (classes.length() > 8) sb.append(",…");
                sb.append(']');
            }
            JSONObject filters = object.optJSONObject("filters");
            if (filters != null) {
                int groups = 0;
                StringBuilder names = new StringBuilder();
                for (java.util.Iterator<String> it = filters.keys(); it.hasNext(); ) {
                    org.json.JSONArray list = filters.optJSONArray(it.next());
                    if (list == null) continue;
                    for (int i = 0; i < list.length(); i++) {
                        JSONObject group = list.optJSONObject(i);
                        if (group == null) continue;
                        org.json.JSONArray values = group.optJSONArray("value");
                        if (values == null || values.length() == 0) continue;
                        groups++;
                        if (groups <= 8) names.append(groups > 1 ? "," : "").append(clip(group.optString("name"))).append(':').append(values.length());
                    }
                }
                sb.append(" 筛组=").append(groups).append('[').append(names).append(']');
            }
            org.json.JSONArray list = object.optJSONArray("list");
            if (list != null) {
                sb.append(" 条目=").append(list.length()).append('[');
                for (int i = 0, n = 0; i < list.length() && n < 4; i++, n++) {
                    JSONObject item = list.optJSONObject(i);
                    if (item == null) continue;
                    if (n > 0) sb.append(',');
                    sb.append(clip(item.optString("vod_name")));
                }
                if (list.length() > 4) sb.append(",…");
                sb.append(']');
                // 详情页要看的就是线路：线路名和条数比整段播放列表有用得多，也不会刷屏。
                JSONObject first = list.optJSONObject(0);
                String from = first == null ? "" : first.optString("vod_play_from");
                if (!TextUtils.isEmpty(from)) {
                    String[] flags = from.split("\\$\\$\\$");
                    sb.append(" 线路=").append(flags.length).append('[');
                    for (int i = 0; i < flags.length && i < 8; i++) {
                        if (i > 0) sb.append(',');
                        sb.append(clip(flags[i]));
                    }
                    if (flags.length > 8) sb.append(",…");
                    sb.append(']');
                }
            }
            if (classes == null && filters == null && list == null) {
                sb.append(" 键数=").append(object.length()).append(" 首段=").append(clip(json));
            }
        } catch (Throwable e) {
            sb.append(" 非 JSON 首段=").append(clip(json));
        }
        return sb.toString();
    }

    /** 筛选条上带过来的 extend 是整段点击脚本，直接打会把日志刷满：只记维度数与每维长度。 */
    private static String extendShape(HashMap<String, String> extend) {
        if (extend == null || extend.isEmpty()) return "extend=0";
        int total = 0;
        StringBuilder sb = new StringBuilder("extend=").append(extend.size()).append('[');
        for (java.util.Iterator<java.util.Map.Entry<String, String>> it = extend.entrySet().iterator(); it.hasNext(); ) {
            java.util.Map.Entry<String, String> entry = it.next();
            String value = entry.getValue() == null ? "" : entry.getValue();
            total += value.length();
            sb.append(entry.getKey()).append(':').append(value.length()).append(' ');
        }
        return sb.append("总长=").append(total).append(']').toString();
    }

    private static String clip(String text) {
        if (text == null) return "";
        String one = text.replace("\n", " ").replace("\r", " ");
        return one.length() > 60 ? one.substring(0, 60) : one;
    }

    /** spider 详情返回体 → Result，顺带打日志（凭证字段先行剥离，避免落日志）。 */
    @NonNull
    private static Result parseSpiderDetail(String detailContent) {
        TmdbSourceCredentialIngress.Ingress ingress = TmdbSourceCredentialIngress.extractRootAndStrip(detailContent);
        logPayload("detail", "detail", ingress.getSanitizedJson());
        return Result.fromJson(ingress.getSanitizedJson());
    }

    @NonNull
    public static Result detailContent(@NonNull String key, @NonNull String id) throws Exception {
        return detailContent(key, id, false);
    }

    /**
     * 懒加载线路：详情里那条线路只有名字、没有剧集时，宿主在用户切到它时来取一次。
     *
     * <p>只有声明了这条能力的源才会给出内容（目前是海阔规则：每条线路都要替用户点一次 chip 重跑页面）。
     * 取不到就返回空——调用方保持「这条线路暂时没有剧集」，不要退化成报错。
     */
    @NonNull
    public static Result lineContent(@NonNull String key, @NonNull String vodId, @NonNull String flag) throws Exception {
        Site site = VodConfig.get().getSite(key);
        if (site == null || site.isEmpty() || TextUtils.isEmpty(vodId) || TextUtils.isEmpty(flag)) return Result.empty();
        Spider spider;
        try {
            spider = site.recent().spider();
        } catch (Throwable e) {
            SpiderDebug.log("line", "spider unavailable key=%s err=%s", key, e.toString());
            return Result.empty();
        }
        String content = spider.lineContent(vodId, flag);
        SpiderDebug.log("line", "key=%s,flag=%s,len=%d", key, flag, content == null ? 0 : content.length());
        if (TextUtils.isEmpty(content)) return Result.empty();
        Result result = Result.fromJson(content);
        // 与 detailContent 同一步：Result.fromJson 只做反序列化，线路表不会从 vod_play_from/vod_play_url
        // 建出来（Vod.setFlags 才会）。少了这一步，调用方拿到 vod.getFlags() 永远是空表，
        // 于是一条取回了 50 集的懒加载线路被判成「返回空剧集」。
        if (!result.getList().isEmpty()) Source.get().parse(result.getVod().setFlags());
        return result;
    }

    @NonNull
    public static Result detailContent(@NonNull String key, @NonNull String id, boolean refresh) throws Exception {
        SpiderDebug.log("detail", "key=%s,id=%s,refresh=%s", key, id, refresh);
        if (WebHomeInlineVodStore.KEY.equals(key)) return WebHomeInlineVodStore.detail(id);
        Site site = VodConfig.get().getSite(key);
        PushParser.Parsed push = PUSH.equals(key) ? PushParser.fromId(id) : null;
        String requestId = push == null ? id : push.getUrl();
        if (push != null && (site.isEmpty() || isLocalFileUrl(requestId))) return pushDetail(id, push);

        String sourceKey = detailCacheSourceKey(key, site);
        if (refresh) VodDetailCache.invalidateContent(sourceKey, id);
        String cached = refresh ? null : VodDetailCache.getContent(sourceKey, id);
        if (!TextUtils.isEmpty(cached)) {
            Result result = Result.fromJson(cached);
            if (!result.getList().isEmpty()) {
                SpiderDebug.log("detail-cache", "hit key=%s,id=%s,size=%d", key, id, cached.length());
                return result;
            }
            VodDetailCache.invalidateContent(sourceKey, id);
        }

        Result result;
        // 取一次时刻，隔着 spider 调用；调用后若最近一次开页请求落在这之后，就是这次调用开的页。
        // 那是个副作用，缓存会吞掉它，见 cacheDetail 的说明。
        long beforeSpider = System.currentTimeMillis();
        if (isSpider(site)) {
            // 环境独占不靠锁，靠调度：进详情之前搜索已经真的停了（见 SiteViewModel.haltSearch），
            // 这段没有别的源在跑，环境只属于本源。这里只确认归属，不是本源就按它的 ext 重建一次。
            // 搜索已经停了，但在跑的 init 可能还在写环境（中断不了它）。等它们落完再重建本源环境，
            // 否则详情刚建好的环境会被它最后写一次覆盖，变量又没了。
            SiteContext.awaitQuiescent(DETAIL_QUIET_TIMEOUT_MS);
            // 环境不是本源的，就换一个新实例（不是在原实例上再 init）：原实例再 init 会把它的规则
            // 重建、把写进去的 sign/client 冲掉，而它的变量缓存不清，预加载命中缓存后不再重算。
            boolean fresh = SiteContext.needsRebuild(site);
            Spider detailSpider = fresh ? site.recreateSpider() : site.recent().spider();
            if (detailSpider instanceof SpiderNull && fresh) {
                SpiderDebug.log("detail", "fresh spider unavailable, fallback key=%s", key);
                fresh = false;
                detailSpider = site.recent().spider();
            }
            SiteContext.initOwner(site, detailSpider);
            // fresh 时即使该源之前跑成功过也要预热：新实例的变量是空的，必须有一次 home 让 jar
            // 执行 xbpqIni 把"变量预加载"线程点着。
            preheatIfCold(site, detailSpider, fresh);
            String detailContent = detailSpider.detailContent(Arrays.asList(requestId));
            result = parseSpiderDetail(detailContent);
            if (fresh && result.getList().isEmpty()) {
                // 新实例的预加载是异步的（首访实测约 1s），第一次详情发出去时 sign 可能还没写回来。
                // 第二次不再重建，等它算完的通常就是这一次请求的时间。
                SpiderDebug.log("detail", "fresh retry key=%s,id=%s", key, id);
                detailContent = detailSpider.detailContent(Arrays.asList(requestId));
                result = parseSpiderDetail(detailContent);
            }
            if (!result.getList().isEmpty()) SiteContext.markWarm(site);
        } else {
            ArrayMap<String, String> params = new ArrayMap<>();
            params.put("ac", ac(site.getType()));
            params.put("ids", requestId);
            try (Response response = newCall(site, params).execute()) {
                String detailContent = response.body() == null ? "" : response.body().string();
                TmdbSourceCredentialIngress.Ingress ingress = TmdbSourceCredentialIngress.extractRootAndStrip(detailContent);
                SpiderDebug.log("detail", ingress.getSanitizedJson());
                result = parseResult(site, response.request().url(), ingress.getSanitizedJson());
            }
        }
        Source.get().parse(result.getVod().setFlags());
        result = applyPushTitle(push, result);
        cacheDetail(key, sourceKey, id, result, beforeSpider);
        return result;
    }


    /**
     * 把详情结果写进缓存，除非这条不该缓存。
     *
     * <p>设置类入口的实际工作发生在 {@code detailContent} <b>里面</b>——弹输入框、写配置、扫码、
     * 请求宿主开网页。缓存命中时压根不调 spider，那些副作用就再也不发生：第二次点击弹窗不出、
     * 网页不开，宿主还会拿着占位结果直奔播放页。这正是「设置类入口只有第一次点击生效，
     * 第二次进播放页；过 5 分钟又能点一次」的由来。
     *
     * <p>三道挡板，各挡一种形态：
     * <ul>
     *   <li>{@link CatAction#blank}：什么都没有的条目（猫源老式动作项），缓存它也没意义
     *   <li>{@link #hasMetadata}：只有占位线路、没有元数据的条目（设置类站点的签名）
     *   <li>{@link CatWebEvent#requestedAfter}：这次调用顺带开过网页，那是副作用
     * </ul>
     * 前两道看结果形状，第三道看副作用——形状千变万化，副作用是确凿的，两类都要。
     *
     * @param beforeSpider 调 spider 之前的时刻。判定用 {@code >=}，所以同一毫秒内的陈旧开页
     *                     记录会让这条详情也躲过缓存——那个方向是安全的，代价只是下次点击
     *                     多走一次 spider。并发的另一次开页同理。
     */
    private static void cacheDetail(String key, String sourceKey, String id, Result result, long beforeSpider) {
        if (result.getList().isEmpty() || CatAction.blank(result.getVod())) return;
        if (!hasMetadata(result.getVod())) {
            SpiderDebug.log("detail-cache", "skip key=%s,id=%s reason=noMetadata", key, id);
            return;
        }
        if (result.getVod().getFlags().isEmpty()) {
            SpiderDebug.log("detail-cache", "skip key=%s,id=%s reason=noPlayableContent", key, id);
            return;
        }
        if (isWebPageFallback(result)) {
            // 网页播放是「解析失败」的退化入口，不是真数据：缓存它，站点恢复后点进来仍然只有那一集。
            SpiderDebug.log("detail-cache", "skip key=%s,id=%s reason=webPageFallback", key, id);
            return;
        }
        if (com.fongmi.android.tv.plugin.hiker.HikerSpider.isPendingOnlyDetail(id)) {
            // 海阔视图点播时递给宿主的是「那一页的剧集」，只有一条线：它不是这条内容的真实线路表。
            // 缓存住就等于把这条内容锁成「线路1」整整一个 TTL，所以按一次性数据对待。
            SpiderDebug.log("detail-cache", "skip key=%s,id=%s reason=pendingSingleLine", key, id);
            return;
        }
        if (CatWebEvent.requestedAfter(beforeSpider)) {
            SpiderDebug.log("detail-cache", "skip key=%s,id=%s reason=webOpened", key, id);
            return;
        }
        String content = result.toString();
        VodDetailCache.putContent(sourceKey, id, content);
        SpiderDebug.log("detail-cache", "store key=%s,id=%s,size=%d", key, id, content.length());
    }

    /**
     * 这份详情带没带元数据——名字、封面、简介，有一项就算。
     *
     * <p>「只有线路、没有元数据」是<b>设置类站点</b>的签名。那类站点把每个设置项做成一个条目，
     * 真正的工作发生在 {@code detailContent} 里——弹输入框、写配置、扫码；返回值只是个占位的
     * 假线路，好让宿主别报错。实测某网盘配置源返回的就是：
     * <pre>{"list":[{"vod_play_from":"Config","vod_play_url":"Config$Config"}],"parse":0,"jx":0}</pre>
     *
     * <p>缓存住这种条目就等于把那个动作阉掉：命中缓存时 {@code detailContent} 压根不被调用，
     * 弹窗再也不出现，宿主还会拿着那个叫 {@code Config} 的假地址直奔播放页——这正是
     * 「设置类入口只有第一次点击生效，第二次进播放页」的由来。
     *
     * <p>{@link CatAction#blank} 挡不住它：{@code vod_play_from}/{@code vod_play_url} 会生成一条
     * Flag，{@code getFlags()} 非空，{@code blank} 就不成立。所以这里<b>刻意不看线路</b>——线路是
     * 占位结果也能轻易凑出来的东西，而元数据不是。
     *
     * <p>代价：真把元数据全放在列表项、detail 只回线路的源，每次进详情都要重新调一次 spider。
     * 那是缓存引入之前的原有行为，不是退步；而反过来把动作缓存掉是功能损坏。
     */
    private static boolean hasMetadata(Vod vod) {
        if (vod == null) return false;
        return !vod.getName().isEmpty()
                || !TextUtils.isEmpty(vod.getPic())
                || !TextUtils.isEmpty(vod.getContent());
    }

    private static String detailCacheSourceKey(String key, Site site) {
        if (site == null) return key;
        // DETAIL_CACHE_VERSION 参与签名：解析逻辑变了就抬版本，让旧数据（比如「详情页地址被当成唯一一集」）
        // 不再命中，而不是等用户自己去清缓存。
        int signature = Objects.hash(site.getType(), site.getApi(), site.getExt(), site.getHeader(), DETAIL_CACHE_VERSION);
        return key + "#" + Integer.toHexString(signature);
    }

    /** hiker 源解析失败时的「网页播放」退化线路：唯一一集就是详情页本身。 */
    private static boolean isWebPageFallback(Result result) {
        Vod vod = result.getVod();
        if (vod == null) return false;
        for (Flag flag : vod.getFlags()) {
            if (!com.fongmi.android.tv.plugin.hiker.HikerSpider.WEB_FALLBACK_LINE.equals(flag.getFlag())) continue;
            if (flag.getEpisodes() != null && flag.getEpisodes().size() == 1) return true;
        }
        return false;
    }

    private static Result applyPushTitle(PushParser.Parsed push, Result result) {
        if (push == null || TextUtils.isEmpty(push.getTitle()) || result.getList().isEmpty()) return result;
        result.getVod().setName(push.getTitle());
        return result;
    }

    @NonNull
    public static Result playerContent(@NonNull String key, @NonNull String flag, @NonNull String id) throws Exception {
        return playerContent(key, flag, id, PlayerSetting.getActivePlayer());
    }

    @NonNull
    public static Result playerContent(@NonNull String key, @NonNull String flag, @NonNull String id, int playerType) throws Exception {
        return playerContent(key, flag, id, playerType, null);
    }

    @NonNull
    public static Result playerContent(String key, String flag, String id, int playerType,
                                       @Nullable PreparedVodPlayer prepared) throws Exception {
        Source source = Source.get();
        Thunder.Request request = source.begin();
        try {
            Result result = resolvePlayer(source, request, key, flag, id, playerType, prepared);
            source.publish(request, result);
            return result;
        } finally {
            source.cancel(request);
        }
    }

    @NonNull
    public static Result playerContentIsolated(@NonNull String key, @NonNull String flag, @NonNull String id) throws Exception {
        return playerContentIsolated(key, flag, id, PlayerSetting.getActivePlayer());
    }

    @NonNull
    public static Result playerContentIsolated(@NonNull String key, @NonNull String flag, @NonNull String id, int playerType) throws Exception {
        if (Thunder.Parser.match(id)) return Result.empty();
        Source source = new Source();
        Thunder.Request request = source.begin();
        try {
            Result result = resolvePlayer(source, request, key, flag, id, playerType, null);
            // Isolated previews and queue probes cannot own a native download after returning.
            return result.isThunderStream() ? Result.empty() : result;
        } finally {
            source.cancel(request);
        }
    }

    @NonNull
    public static Result resolvePlayer(Source source, Thunder.Request request, String key, String flag,
                                       String selection, int playerType, @Nullable PreparedVodPlayer prepared) throws Exception {
        if (source == Source.get()) source.prepareVodPlayback(request);
        String id = TorrentUrl.original(selection);
        SpiderDebug.log("player", "key=%s,flag=%s,id=%s", key, flag, id);
        if (WebHomeInlineVodStore.KEY.equals(key)) {
            Result result = WebHomeInlineVodStore.playerInput(flag, id);
            result.setUrl(source.resolve(request, result, selection, playerType, false));
            PlaybackInputDiagnostics.source(result, PlaybackInputDiagnostics.Branch.INLINE);
            return result;
        }
        Site site = VodConfig.get().getSite(key);
        String requestId = PUSH.equals(key) ? resolvePushPlayerUrl(id) : id;
        if (PUSH.equals(key) && (site.isEmpty() || isLocalFileUrl(requestId))) return pushPlayer(flag, requestId, playerType, source, request, selection);
        Result preparedResult = prepared == null ? null : Result.fromJson(prepared.raw());
        LocalProxyPreloadPolicy.Origin proxyOrigin = prepared == null ? null : LOCAL_PROXY_RAW.get(prepared);
        String externalLoopbackOrigin = prepared == null ? null : EXTERNAL_LOOPBACK_RAW.get(prepared);
        boolean usePrepared = prepared != null && !PUSH.equals(key) && !TorrentUrl.match(selection)
                && com.fongmi.android.tv.setting.PreloadSetting.isNextEpisodePreload()
                && prepared.matches(site, key, flag, id, playerType)
                && (proxyOrigin != null && isPreparedLocalProxyOrigin(prepared, proxyOrigin)
                || externalLoopbackOrigin != null && isPreparedExternalLoopbackOrigin(preparedResult, flag, externalLoopbackOrigin)
                || isSafeRawPreparedResult(preparedResult, flag));
        if (!usePrepared) releaseLocalProxyPrepared(prepared);
        if (site.getType() == 3) {
            String fallbackReason;
            try {
                Spider playerSpider = site.recent().spider();
                // 播放前不重建环境：详情阶段已经把本站点的环境准备好，并算出了 {{…}} 变量
                // 和写入字段；这里再 init 一遍会把这些打回原样，播放反而出错。
                String playerContent = usePrepared ? prepared.raw()
                        : playerSpider.playerContent(flag, requestId, VodConfig.get().getFlags());
                SpiderDebug.log("player", playerContent);
                Result result = Result.fromJson(playerContent);
                if (result != null && !result.getList().isEmpty() && result.getList().get(0) != null) result.getList().get(0).setFlags();
                if (shouldFallbackPushSiteResult(key, result)) {
                    fallbackReason = result == null ? "" : result.getMsg();
                } else {
                    if (result.getFlag().isEmpty()) result.setFlag(flag);
                    PlaybackInputDiagnostics.source(result, usePrepared ? PlaybackInputDiagnostics.Branch.PREPARED_SPIDER : PlaybackInputDiagnostics.Branch.SPIDER);
                    if (Thunder.Parser.match(result.getUrl().v())) result.setHeader(site.getHeader());
                    try { result.setUrl(source.resolve(request, result, selection, playerType, true)); }
                    catch (Exception failure) { if (usePrepared) releaseLocalProxyPrepared(prepared); throw failure; }
                    if (!result.isThunderStream()) result.setHeader(site.getHeader());
                    result.setKey(key);
                    PlaybackInputDiagnostics.processed(result);
                    if (usePrepared) {
                        adoptLocalProxyPrepared(prepared);
                        if (com.fongmi.android.tv.BuildConfig.DEBUG) android.util.Log.i("E-SP14-RESOLVE", "candidate_consumed");
                    }
                    return result;
                }
            } catch (Exception e) {
                if (PUSH.equals(key)) fallbackReason = e.getMessage();
                else throw e;
            }
            if (usePrepared) releaseLocalProxyPrepared(prepared);
            return fallbackPushPlayer(flag, requestId, playerType, fallbackReason, source, request, selection);
        } else if (site.getType() == 4) {
            String fallbackReason;
            try {
                ArrayMap<String, String> params = new ArrayMap<>();
                params.put("play", requestId);
                params.put("flag", flag);
                String playerContent = usePrepared ? prepared.raw() : call(site, params);
                SpiderDebug.log("player", playerContent);
                Result result = Result.fromJson(playerContent);
                if (result != null && !result.getList().isEmpty() && result.getList().get(0) != null) result.getList().get(0).setFlags();
                if (shouldFallbackPushSiteResult(key, result)) {
                    fallbackReason = result == null ? "" : result.getMsg();
                } else {
                    if (result.getFlag().isEmpty()) result.setFlag(flag);
                    PlaybackInputDiagnostics.source(result, usePrepared ? PlaybackInputDiagnostics.Branch.PREPARED_API : PlaybackInputDiagnostics.Branch.API);
                    if (Thunder.Parser.match(result.getUrl().v())) result.setHeader(site.getHeader());
                    try { result.setUrl(source.resolve(request, result, selection, playerType, true)); }
                    catch (Exception failure) { if (usePrepared) releaseLocalProxyPrepared(prepared); throw failure; }
                    if (!result.isThunderStream()) result.setHeader(site.getHeader());
                    result.setKey(key);
                    PlaybackInputDiagnostics.processed(result);
                    if (usePrepared) {
                        adoptLocalProxyPrepared(prepared);
                        if (com.fongmi.android.tv.BuildConfig.DEBUG) android.util.Log.i("E-SP14-RESOLVE", "candidate_consumed");
                    }
                    return result;
                }
            } catch (Exception e) {
                if (PUSH.equals(key)) fallbackReason = e.getMessage();
                else throw e;
            }
            if (usePrepared) releaseLocalProxyPrepared(prepared);
            return fallbackPushPlayer(flag, requestId, playerType, fallbackReason, source, request, selection);
        } else if (site.isEmpty() && "push_agent".equals(key)) {
            Result result = new Result();
            result.setKey(key);
            result.setUrl(id);
            result.setParse(0);
            result.setFlag(flag);
            PlaybackInputDiagnostics.source(result, PlaybackInputDiagnostics.Branch.PUSH);
            result.setUrl(source.resolve(request, result, selection, playerType, true));
            PlaybackInputDiagnostics.processed(result);
            SpiderDebug.log("player", result.toString());
            return result;
        } else {
            Result result = new Result();
            result.setUrl(requestId);
            result.setFlag(flag);
            result.setHeader(site.getHeader());
            result.setPlayUrl(site.getPlayUrl());
            result.setParse(Sniffer.isVideoFormat(requestId) && result.getPlayUrl().isEmpty() ? 0 : 1);
            result.setKey(key);
            PlaybackInputDiagnostics.source(result, PlaybackInputDiagnostics.Branch.DIRECT);
            result.setUrl(source.resolve(request, result, selection, playerType, true));
            if (Thunder.Parser.match(requestId) && !result.isThunderStream()) {
                result.setParse(Sniffer.isVideoFormat(result.getUrl().v()) && result.getPlayUrl().isEmpty() ? 0 : 1);
            }
            PlaybackInputDiagnostics.processed(result);
            SpiderDebug.log("player", result.toString());
            return result;
        }
    }

    static String resolvePushPlayerUrl(String id) {
        String pushUrl = PushParser.fromId(id).getUrl();
        // 投屏过来的本地 SMB 源：下发的是 SMB 连接要素描述符，这里由接收端自己启动代理，
        // 换成本机 127.0.0.1 直链后走和本机 SMB 完全相同的播放路径，不依赖发送端。
        try {
            String smb = SmbCastSource.toLocalUrl(pushUrl);
            if (!TextUtils.isEmpty(smb)) return smb;
        } catch (Exception e) {
            SpiderDebug.log("push-smb", "resolve failed=%s", e.getClass().getSimpleName());
        }
        return Sniffer.pushUrl(pushUrl);
    }

    /**
     * 投屏用：webhome_inline 的 VOD 只存在发送端内存里，远端拿到同一条历史必然
     * 报 "WebHome inline VOD not found"；改写成自包含的 push_agent 推送串（真实地址 + 请求头）后再发。
     */
    public static History castHistory(History history, String url, Map<String, String> headers) {
        return castHistory(history, url, headers, history == null ? "" : history.getVodName());
    }

    public static History castHistory(History history, String url, Map<String, String> headers, String name) {
        if (history == null || !WebHomeInlineVodStore.KEY.equals(history.getSiteKey())) return history;
        String base = Sniffer.gatewayTarget(url);
        if (TextUtils.isEmpty(base)) base = url;
        if (TextUtils.isEmpty(base)) return history;
        History copy = History.objectFrom(history.toString());
        if (copy == null) return history;
        // 发送端的本地截图文件在远端不存在，带过去只会让远端卡片退化成标题首字；
        // 清掉本地路径，让远端重新用自己设备上的非黑屏截图兜底。
        copy.setVodPic(clearLocalArtwork(copy.getVodPic()));
        copy.setWallPic(clearLocalArtwork(copy.getWallPic()));
        copy.setKey(PUSH + AppDatabase.SYMBOL + Sniffer.pushPayload(base, headers, name) + AppDatabase.SYMBOL + history.getCid());
        return copy;
    }

    private static String clearLocalArtwork(String pic) {
        if (TextUtils.isEmpty(pic)) return pic;
        return pic.startsWith("file://") || pic.startsWith("content://") ? "" : pic;
    }

    static boolean isLocalFileUrl(String url) {
        return url.regionMatches(true, 0, "file:", 0, 5);
    }

    static boolean shouldSniffPushUrl(String url) {
        if (!shouldSniffPushUrl(url, false)) return false;
        return !Sniffer.isVideoFormat(url);
    }

    static boolean shouldSniffPushUrl(String url, boolean videoFormat) {
        if (url == null || url.isEmpty() || isLocalFileUrl(url)) return false;
        boolean webUrl = url.regionMatches(true, 0, "http://", 0, 7) || url.regionMatches(true, 0, "https://", 0, 8);
        return webUrl && !videoFormat;
    }

    static boolean shouldFallbackPushSiteResult(String key, Result result) {
        return PUSH.equals(key) && (result == null || result.hasMsg() || result.getUrl().isEmpty());
    }

    private static Result fallbackPushPlayer(String flag, String url, int playerType, String reason, Source source,
                                             Thunder.Request request, String selection) throws Exception {
        SpiderDebug.log("player", "push site fallback reason=%s", TextUtils.isEmpty(reason) ? "empty result" : reason);
        return pushPlayer(flag, url, playerType, source, request, selection);
    }

    private static Result pushPlayer(String flag, String url, int playerType, Source source,
                                     Thunder.Request request, String selection) throws Exception {
        // 推送串可能带请求头：url@Headers=<encode(json)>，也可能只有 @Cookie= / @Referer= / @User-Agent=
        Map<String, String> pushHeaders = Sniffer.pushHeaders(url);
        String realUrl = Sniffer.pushUrl(url);
        // 详情页为防 # 被当成多集分隔符换成了 ***，这里还原成真正的地址。
        if (realUrl.contains("://") && realUrl.contains("***")) realUrl = realUrl.replace("***", "#");
        Result result = new Result();
        result.setKey(PUSH);
        result.setUrl(realUrl);
        // 线路名是玩家显式选的，优先于地址猜格式：点「直链」就不嗅探，点「嗅探/解析」一定嗅探。
        result.setParse(pushParse(flag, realUrl));
        result.setFlag(flag);
        if (!pushHeaders.isEmpty()) result.setHeader(pushHeaders);
        // 解析交给上游这套管线（来源选择、Thunder 请求都从这里过），本地的推送串预处理不能丢。
        result.setUrl(source.resolve(request, result, selection, playerType, true));
        SpiderDebug.log("player", result.toString());
        return result;
    }

    /** 推送线路名 → parse。未命中（单线路「推送」/旧历史）时按地址是否视频格式兜底。 */
    private static int pushParse(String flag, String url) {
        if ("直链".equals(flag)) return 0;
        if ("嗅探".equals(flag) || "解析".equals(flag)) return 1;
        return shouldSniffPushUrl(url) ? 1 : 0;
    }

    private static Result pushDetail(@NonNull String id, PushParser.Parsed push) throws Exception {
        // SMB 目录剧集：id 是 smb:// 描述符，历史/重进都按它重新列目录，剧集表才不会只剩点的那一集。
        if (SmbFolder.isDescriptor(push.getUrl())) return Result.vod(SmbFolder.detail(id, push.getName()));
        Vod vod = new Vod();
        vod.setId(id);
        vod.setName(push.getName());
        // 投屏过来的本地 SMB 源：描述符里带着真实文件名，片名不能显示成一整串描述符；
        // 地址保持描述符，等播放入口再换成本机代理地址（见 resolvePushPlayerUrl）。
        boolean smb = SmbCastSource.isDescriptor(push.getUrl());
        if (smb && !push.hasExplicitTitle()) vod.setName(SmbCastSource.titleOf(push.getUrl()));
        // 本地文件播放/推送到远程 app 时，把 file:/// 转成本机局域网代理地址，
        // 否则远程设备拿到 file:/// 无法访问（会崩）。与 fish 的 buildPushVod 一致。
        boolean localFile = !smb && push.getUrl().startsWith("file://");
        String url = localFile ? toLanHttpUrl(push.getUrl()) : push.getUrl();
        vod.setPic(ResUtil.getString(R.string.push_image));
        // 网页地址要给出多条线路：非直链把「嗅探」放第一位，玩家点了才能起 WebView 嗅探；
        // 直链才把「直链」放第一位。旧的实现（提交 b67881fb3）就是这么分的，后来在合基座时丢了。
        applyPushLines(vod, url, localFile || smb);
        Source.get().parse(vod.setFlags());
        if (localFile) applyLocalFolderEpisodes(vod, push.getUrl());
        return Result.vod(vod);
    }

    /**
     * 推送地址 → 线路。规则与历史内置实现一致：
     * <ul>
     *   <li>迅雷/ed2k/torrent、YouTube：各自单独一条线路；</li>
     *   <li>剧集包（集名$地址）：按第一集判断，直链给「直链」，播放页给「嗅探」；</li>
     *   <li>本地文件 / SMB 投屏描述符：只有一条「推送」（本机代理直放）；</li>
     *   <li>普通网页/直链：三条线路共用同一地址，非直链时顺序是 嗅探 → 直链 → 解析。</li>
     * </ul>
     */
    private static void applyPushLines(Vod vod, String url, boolean direct) {
        // 带 # 的网页地址（锚点/播放参数）会被 Flag.create 当成多集分隔符，先换成 ***，
        // 播放时由 pushPlayer 还原（历史实现同样这么做，合基座时一起丢了）。
        if (!direct && url.contains("://") && url.contains("#") && !url.contains("$")) url = url.replace("#", "***");
        // 本地文件 / SMB 投屏描述符都是本机代理直放，不需要嗅探，保持单线路。
        if (direct) {
            vod.setPlayUrl(url);
            vod.setPlayFrom(ResUtil.getString(R.string.push));
            return;
        }
        if (Thunder.Parser.match(url)) {
            vod.setPlayUrl(url);
            vod.setPlayFrom("迅雷");
            return;
        }
        if (url.contains("youtube.com")) {
            vod.setPlayUrl(url);
            vod.setPlayFrom("YouTube");
            return;
        }
        if (url.contains("$")) {
            // 剧集包：集名$地址，多集用换行分隔。地址往往是大纲/播放页而不是直链，
            // 线路名必须给「嗅探」，否则 pushParse 走默认分支会把 HTML 当视频播。
            String playUrl = url.contains("\n") ? TextUtils.join("#", url.split("\n")) : url;
            vod.setPlayFrom(Sniffer.isVideoFormat(firstEpisodeUrl(playUrl)) ? "直链" : "嗅探");
            vod.setPlayUrl(playUrl);
            return;
        }
        vod.setPlayUrl(TextUtils.join("$$$", Arrays.asList(url, url, url)));
        vod.setPlayFrom(Sniffer.isVideoFormat(url)
                ? TextUtils.join("$$$", Arrays.asList("直链", "嗅探", "解析"))
                : TextUtils.join("$$$", Arrays.asList("嗅探", "直链", "解析")));
    }

    /** 剧集包推送串里第一集的地址：集名$地址#集名$地址 → 地址。 */
    private static String firstEpisodeUrl(String playUrl) {
        if (TextUtils.isEmpty(playUrl)) return "";
        String first = playUrl.split("#")[0];
        int index = first.indexOf('$');
        return index >= 0 ? first.substring(index + 1).trim() : first.trim();
    }

    /**
     * 本地单文件改成“同目录剧集”：只对本地 file:// 生效，链接一律走和单文件相同的
     * {@link #toLanHttpUrl}（本机 /file/ 代理），不改代理逻辑；点中的那个文件是当前集。
     * 目录里只有一个视频时保持原样。
     */
    private static void applyLocalFolderEpisodes(Vod vod, String fileUrl) {
        try {
            String path = fileUrl.substring("file://".length());
            File current = new File(Uri.parse(fileUrl).getPath() == null ? path : Uri.parse(fileUrl).getPath());
            File dir = current.getParentFile();
            if (dir == null || !dir.isDirectory()) return;
            File[] files = dir.listFiles(f -> f.isFile() && SmbClient.isVideo(f.getName()));
            if (files == null || files.length < 2) return;
            Arrays.sort(files, (a, b) -> String.CASE_INSENSITIVE_ORDER.compare(a.getName(), b.getName()));
            String flagName = ResUtil.getString(R.string.push);
            String currentLan = toLanHttpUrl(fileUrl);
            // 点中的那个文件排第一：起播位置跟第一位走，不依赖 isSelected 在“线路重建”后
            // 还活着（这条链路里 setEpisodes 会重建条目、布尔位丢）。
            List<File> ordered = new ArrayList<>(files.length);
            ordered.add(current);
            for (File file : files) {
                if (!file.getAbsolutePath().equals(current.getAbsolutePath())) ordered.add(file);
            }
            StringBuilder urls = new StringBuilder();
            for (File file : ordered) {
                if (urls.length() > 0) urls.append('#');
                urls.append(stripFileExtension(file.getName())).append('$')
                        .append(toLanHttpUrl("file://" + file.getAbsolutePath()));
            }
            // 当前集仍然用点中的那个文件（和单文件播放同一个代理地址）
            vod.setPlayUrl(currentLan);
            Flag flag = Flag.create(flagName, urls.toString());
            for (Episode episode : flag.getEpisodes()) {
                if (currentLan.equals(episode.getUrl())) episode.setSelected(true);
            }
            vod.getFlags().add(0, flag);
        } catch (Exception ignored) {
            // 目录拿不到就退回单文件，不影响播放
        }
    }

    private static String stripFileExtension(String name) {
        int dot = name.lastIndexOf('.');
        return dot > 0 ? name.substring(0, dot) : name;
    }

    /** 把 file:///绝对路径 转成本机 NanoHTTPD 的局域网 /file/ 代理地址。 */
    static String toLanHttpUrl(String url) {
        if (TextUtils.isEmpty(url) || !url.startsWith("file://")) return url;
        String filePath = url.substring(7);
        String relative = stripStorageRoot(filePath);
        StringBuilder encodedPath = new StringBuilder();
        for (String segment : relative.split("/")) {
            if (segment.isEmpty()) {
                encodedPath.append("/");
            } else {
                encodedPath.append("/").append(URLEncoder.encode(segment, StandardCharsets.UTF_8).replace("+", "%20"));
            }
        }
        String lan = Server.get().getAddress(false);
        if (lan.contains("http://:")) lan = Server.get().getAddress(true);
        return lan + "/file" + encodedPath;
    }

    private static String stripStorageRoot(String path) {
        String extRoot = com.github.catvod.utils.Path.rootPath();
        if (path.startsWith(extRoot + "/")) return path.substring(extRoot.length() + 1);
        if (path.startsWith("/sdcard/")) return path.substring(8);
        if (path.startsWith(extRoot)) return path.substring(extRoot.length());
        if (path.startsWith("/sdcard")) return path.substring(7);
        return path;
    }

    private record HlsPreview(HttpUrl url, byte[] bytes) {}

    private record VodDetection(String format, @Nullable HlsPreview hls) {}

    private record VerifiedVodMedia(HttpUrl url, Map<String, String> headers, VodDetection detection) {}

    public record PreparedVodPlayer(Site site, int siteType, String key, String api, String ext, String flag, String id,
                                       int cid, Map<String, String> headers, List<String> vipFlags, long created,
                                       String raw, @Nullable VerifiedVodMedia verifiedMedia, @Nullable String sourceRevision) {
        public PreparedVodPlayer {
            headers = Map.copyOf(headers);
            vipFlags = List.copyOf(vipFlags);
        }

        public PreparedVodPlayer(Site site, int siteType, String key, String api, String ext, String flag, String id,
                                 int cid, Map<String, String> headers, List<String> vipFlags, long created, String raw,
                                 @Nullable VerifiedVodMedia verifiedMedia) {
            this(site, siteType, key, api, ext, flag, id, cid, headers, vipFlags, created, raw, verifiedMedia,
                    BaseLoader.currentPreloadRevision(site));
        }

        public PreparedVodPlayer(Site site, int siteType, String key, String api, String ext, String flag, String id,
                                 int cid, Map<String, String> headers, List<String> vipFlags, long created, String raw) {
            this(site, siteType, key, api, ext, flag, id, cid, headers, vipFlags, created, raw, null);
        }

        public boolean queueOnly() { return verifiedMedia != null && !isRemoteDirectUrlShape(verifiedMedia.url().toString()); }

        private boolean matches(Site live, String key, String flag, String id, int playerType) {
            long age = SystemClock.elapsedRealtime() - created;
            return age >= 0 && age <= 30_000 && matchesScope(live, key, flag, id, playerType);
        }

        private boolean matchesScope(Site live, String key, String flag, String id, int playerType) {
            return (playerType == PlayerSetting.EXO || playerType == PlayerSetting.MPV) && site == live && siteType == live.getType() && cid == VodConfig.getCid() && this.key.equals(key) && this.flag.equals(flag) && this.id.equals(id)
                    && sourceRevision != null && sourceRevision.equals(BaseLoader.currentPreloadRevision(live))
                    && api.equals(live.getApi()) && ext.equals(live.getExt()) && headers.equals(live.getHeader())
                    && vipFlags.equals(VodConfig.get().getFlags()) && live.getPlayUrl().isEmpty();
        }
    }

    public static boolean canReuseExoPlaylistResult(PreparedVodPlayer prepared) {
        return com.fongmi.android.tv.setting.PreloadSetting.isNextEpisodePreload()
                && prepared.matches(VodConfig.get().getSite(prepared.key()), prepared.key(), prepared.flag(), prepared.id(), PlayerSetting.EXO);
    }

    public static boolean matchesQueuedExoVodScope(PreparedVodPlayer prepared) {
        return com.fongmi.android.tv.setting.PreloadSetting.isNextEpisodePreload()
                && prepared.matchesScope(VodConfig.get().getSite(prepared.key()), prepared.key(), prepared.flag(), prepared.id(), PlayerSetting.EXO);
    }

    @Nullable
    public static Result prepareExoPlaylistResult(PreparedVodPlayer prepared, java.util.function.Consumer<okhttp3.Call> ownCall, boolean verifyManifest) {
        if (!canReuseExoPlaylistResult(prepared) || RAW_ONLY_PREPARED.containsKey(prepared)) return null;
        Result result = Result.fromJson(prepared.raw());
        if (!hasDirectPreparedFields(result, prepared.flag())) return null;
        if (result.hasPosition()) {
            queueProbe(PreparedResultRejection.POSITION_PRESENT);
            return null;
        }
        String value = result.getRealUrl();
        HttpUrl url = HttpUrl.parse(value);
        var verified = prepared.verifiedMedia();
        String format;
        if (verified != null) {
            if (!verifyManifest || !isRemotePreparedHttpShape(value) || !isSafePreparedTarget(url)
                    || !verified.url().equals(url)) return null;
            result.setHeader(prepared.headers());
            if (!verified.headers().equals(mediaProbeHeaders(result))) return null;
            format = verified.detection().format();
        } else {
            if (!isRemoteDirectUrl(value)) return null;
            format = legacyPlaylistFormat(url);
            if (!acceptsPlaylistFormat(result, format)) return null;
        }
        result.setKey(prepared.key());
        result.setHeader(prepared.headers());
        if (isHls(format) && verifyManifest
                && !isQueueVodPlaylist(url, verified == null ? mediaProbeHeaders(result) : verified.headers(), ownCall,
                        verified == null ? null : verified.detection().hls())) {
            if (verified != null) return null;
            var progressive = verifyVodMedia(result, prepared.flag(), prepared.headers(), ownCall);
            if (progressive == null || isHls(progressive.detection().format())) return null;
            format = progressive.detection().format();
        }
        if (verifyManifest) result.setFormat(format);
        PREPARED_MEDIA.put(result, true);
        return result;
    }

    @Nullable
    public static Result prepareMpvPlaylistResult(PreparedVodPlayer prepared) {
        if (!canReuseExoPlaylistResult(prepared) || prepared.verifiedMedia() != null || RAW_ONLY_PREPARED.containsKey(prepared)) return null;
        Result result = Result.fromJson(prepared.raw());
        if (!isMpvPreparedCandidate(result, prepared.flag())) return null;
        if (result.hasPosition()) {
            queueProbe(PreparedResultRejection.POSITION_PRESENT);
            return null;
        }
        result.setKey(prepared.key());
        result.setHeader(prepared.headers());
        PREPARED_MEDIA.put(result, true);
        return result;
    }

    private static boolean isHls(String format) {
        return androidx.media3.common.MimeTypes.APPLICATION_M3U8.equals(format);
    }

    private static String legacyPlaylistFormat(HttpUrl url) {
        return com.google.common.base.Ascii.toLowerCase(url.encodedPath()).endsWith(".m3u8")
                ? androidx.media3.common.MimeTypes.APPLICATION_M3U8 : androidx.media3.common.MimeTypes.VIDEO_MP4;
    }

    private static boolean acceptsPlaylistFormat(Result result, String expected) {
        String format = result.getFormat();
        return format == null || format.isBlank() || expected.equals(format);
    }

    private static final int VOD_PREFIX_BYTES = 65_536;
    private static final Pattern VOD_PREFIX_RANGE = Pattern.compile("(?i)bytes 0-([0-9]{1,5})/([0-9]{1,19}|\\*)");

    private static Map<String, String> mediaProbeHeaders(Result result) {
        var spec = PlaySpec.from(result, "", null);
        spec.setHeaders(new HashMap<>(spec.getHeaders()));
        return spec.checkUa().getHeaders();
    }

    @Nullable
    private static VerifiedVodMedia verifyVodMedia(Result result, String flag, Map<String, String> siteHeaders,
                                                     @Nullable Consumer<Call> ownProbe) {
        if (ownProbe == null || !hasDirectPreparedFields(result, flag)) return null;
        if (result.hasPosition()) {
            queueProbe(PreparedResultRejection.POSITION_PRESENT);
            return null;
        }
        HttpUrl url = preparedHttpUrl(result.getRealUrl());
        if (url == null) {
            queueProbe(PreparedResultRejection.DESTINATION_SHAPE);
            return null;
        }
        if (!isSafePreparedTarget(url)) {
            queueProbe(PreparedResultRejection.DESTINATION_POLICY);
            return null;
        }
        result.setHeader(siteHeaders);
        Map<String, String> headers = mediaProbeHeaders(result);
        VodDetection detection = probeVodPrefix(url, headers, ownProbe);
        if (detection == null) queueProbe(PreparedResultRejection.MEDIA_PROBE_FAILED);
        String kind = detection == null ? "unknown" : isHls(detection.format()) ? "hls" : "progressive";
        SpiderDebug.log("exo-next-episode", "actor=prepare phase=vod_prefix kind=%s outcome=%s", kind, detection == null ? "rejected" : "accepted");
        if (detection == null && isHls(result.getFormat())) detection = new VodDetection(result.getFormat(), null);
        return detection == null ? null : new VerifiedVodMedia(url, Map.copyOf(headers), detection);
    }

    @Nullable
    private static VodDetection probeVodPrefix(HttpUrl url, Map<String, String> headers, Consumer<Call> ownProbe) {
        String rangeHeader = "bytes=0-" + (VOD_PREFIX_BYTES - 1);
        try {
            var player = OkHttp.player();
            var dns = player.dns();
            var builder = new okhttp3.OkHttpClient.Builder().proxy(java.net.Proxy.NO_PROXY)
                    .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
                    .callTimeout(3, TimeUnit.SECONDS).dns(host -> preparedMediaAddresses(dns.lookup(host), null))
                    .addNetworkInterceptor(SiteApi::checkPreparedConnection);
            // Match playback's request rules without inheriting its TLS or connection pool.
            builder.interceptors().addAll(player.interceptors());
            OkHttp.withoutRedirects(builder);
            builder.networkInterceptors().addAll(player.networkInterceptors());
            isolatePreparedInterceptors(builder, url);
            var client = builder.addInterceptor(chain -> followPreparedRedirects(chain, null, true)).addNetworkInterceptor(chain -> {
                var request = chain.request();
                if (!request.headers("Range").equals(List.of(rangeHeader))
                        || !request.headers("Accept-Encoding").equals(List.of("identity")))
                    throw new PreparedTransportRefused();
                return chain.proceed(request);
            }).build();
            var request = new okhttp3.Request.Builder().url(url);
            headers.forEach(request::header);
            request.header("Range", rangeHeader).header("Accept-Encoding", "identity");
            Call call = client.newCall(request.build());
            ownProbe.accept(call);
            if (call.isCanceled()) return null;
            try (Response response = call.execute()) {
                if (response.headers("Content-Encoding").size() > 1
                        || !"identity".equalsIgnoreCase(response.header("Content-Encoding", "identity"))) return null;
                byte[] prefix;
                boolean complete;
                if (response.code() == 200) {
                    prefix = response.peekBody(VOD_PREFIX_BYTES).bytes();
                    complete = prefix.length < VOD_PREFIX_BYTES || response.body().contentLength() == prefix.length;
                } else if (response.code() == 206 && response.headers("Content-Range").size() == 1) {
                    var range = VOD_PREFIX_RANGE.matcher(response.header("Content-Range", ""));
                    if (!range.matches()) return null;
                    int size = Integer.parseInt(range.group(1)) + 1;
                    var body = response.body();
                    long contentLength = body.contentLength();
                    String total = range.group(2);
                    if (size > VOD_PREFIX_BYTES || !"*".equals(total) && Long.parseLong(total) < size
                            || contentLength >= 0 && contentLength != size) return null;
                    var source = body.source();
                    prefix = source.readByteArray(size);
                    if (contentLength < 0 && !source.exhausted()) return null;
                    complete = !"*".equals(total) && Long.parseLong(total) == size;
                } else return null;
                if (call.isCanceled()) return null;
                String format = detectVodFormat(prefix, response);
                if (format == null) return null;
                var hls = isHls(format) && complete ? new HlsPreview(response.request().url(), prefix) : null;
                return new VodDetection(format, hls);
            }
        } catch (IOException | RuntimeException refused) {
            return null;
        }
    }

    @Nullable
    private static String detectVodFormat(byte[] prefix, Response response) throws IOException {
        if (hasHlsHeader(prefix)) return androidx.media3.common.MimeTypes.APPLICATION_M3U8;
        var factory = new androidx.media3.extractor.DefaultExtractorsFactory();
        for (var extractor : factory.createExtractors(android.net.Uri.parse(response.request().url().toString()), response.headers().toMultimap())) {
            var stream = new ByteArrayInputStream(prefix);
            var input = new androidx.media3.extractor.DefaultExtractorInput(stream::read, 0, prefix.length);
            try {
                // Explicitly use the progressive source if the URL suggests an adaptive protocol.
                if (extractor.sniff(input)) return androidx.media3.common.MimeTypes.APPLICATION_OCTET_STREAM;
            } catch (IOException ignored) {
                // Another extractor may recognize the same prefix.
            }
        }
        return null;
    }

    private static boolean hasHlsHeader(byte[] prefix) throws IOException {
        try (var source = new java.io.InputStreamReader(new ByteArrayInputStream(prefix), java.nio.charset.StandardCharsets.UTF_8)) {
            int ch = source.read();
            while (ch == '\ufeff' || Character.isWhitespace(ch)) ch = source.read();
            for (int i = 0; i < "#EXTM3U".length(); i++) {
                if (ch != "#EXTM3U".charAt(i)) return false;
                ch = source.read();
            }
            while (ch == '\ufeff' || Character.isWhitespace(ch) && ch != '\n' && ch != '\r') ch = source.read();
            return ch == '\n' || ch == '\r';
        }
    }

    private static final int HLS_PREPARE_BYTES = 2 * 1024 * 1024;

    private static boolean isQueueVodPlaylist(HttpUrl url, Map<String, String> headers, Consumer<Call> ownCall,
                                              @Nullable HlsPreview first) {
        var guarded = preparedMediaClient(OkHttp.player(), url, null);
        var parser = new androidx.media3.exoplayer.hls.playlist.DefaultHlsPlaylistParserFactory();
        parser.setAdblock(com.fongmi.android.tv.setting.Setting.isAdblock());
        try {
            HlsPreview root = first == null ? readHlsPreview(guarded, url, headers, ownCall, HLS_PREPARE_BYTES) : first;
            var parsed = parser.createPlaylistParser().parse(android.net.Uri.parse(root.url().toString()),
                    new ByteArrayInputStream(root.bytes()));
            if (parsed instanceof androidx.media3.exoplayer.hls.playlist.HlsMediaPlaylist media)
                return checkHlsMedia(root.url(), media, "accepted");
            if (!(parsed instanceof androidx.media3.exoplayer.hls.playlist.HlsMultivariantPlaylist master)
                    || master.variants.isEmpty() || !master.sessionKeyDrmInitData.isEmpty())
                return hlsQueuePreview("no_usable_variant", false);
            var firstVariant = HttpUrl.parse(master.variants.get(0).url.toString());
            HlsPreview child = readHlsPreview(guarded, firstVariant, headers, ownCall, HLS_PREPARE_BYTES - root.bytes().length);
            var variant = parser.createPlaylistParser(master, null).parse(android.net.Uri.parse(child.url().toString()),
                    new ByteArrayInputStream(child.bytes()));
            return variant instanceof androidx.media3.exoplayer.hls.playlist.HlsMediaPlaylist media
                    ? checkHlsMedia(child.url(), media, master.variants.size() == 1 ? "single_variant_vod" : "multivariant_vod")
                    : hlsQueuePreview("invalid_media_playlist", false);
        } catch (PreparedTransportRefused refused) {
            return hlsQueuePreview("unsafe_destination", false);
        } catch (java.io.InterruptedIOException interrupted) {
            return hlsQueuePreview("preview_interrupted", false);
        } catch (androidx.media3.common.ParserException invalid) {
            return hlsQueuePreview("invalid_manifest", false);
        } catch (IOException | RuntimeException unavailable) {
            return hlsQueuePreview("preview_unavailable", false);
        }
    }

    private static HlsPreview readHlsPreview(okhttp3.OkHttpClient guarded, @Nullable HttpUrl url,
                                             Map<String, String> headers, Consumer<Call> ownCall, int byteLimit) throws IOException {
        if (!isSafePreparedTarget(url)) throw new PreparedTransportRefused();
        if (byteLimit <= 0) throw new IOException("Manifest budget exhausted");
        var request = new okhttp3.Request.Builder().url(url);
        headers.forEach(request::header);
        var call = guarded.newCall(request.removeHeader("Range").build());
        ownCall.accept(call);
        if (call.isCanceled()) throw new java.io.InterruptedIOException("Manifest read cancelled");
        try (Response response = call.execute()) {
            if (response.code() != 200) throw new IOException("Manifest response is not complete");
            byte[] bytes = response.peekBody(byteLimit + 1L).bytes();
            if (bytes.length > byteLimit) throw new IOException("Manifest budget exhausted");
            if (call.isCanceled()) throw new java.io.InterruptedIOException("Manifest read cancelled");
            return new HlsPreview(response.request().url(), bytes);
        }
    }

    private static boolean checkHlsMedia(HttpUrl url, androidx.media3.exoplayer.hls.playlist.HlsMediaPlaylist media, String accepted) {
        boolean eligible = com.fongmi.android.tv.player.exo.HlsQueueAdmission.isPlayableVod(media,
                child -> isSafePreparedTarget(url.resolve(child)));
        return hlsQueuePreview(eligible ? accepted : "not_preparable_vod", eligible);
    }

    private static boolean hlsQueuePreview(String outcome, boolean allowed) {
        com.github.catvod.crawler.SpiderDebug.log("exo-next-episode", "actor=hls_preview phase=%s", outcome);
        if (com.fongmi.android.tv.BuildConfig.DEBUG) android.util.Log.i("E-SP8-QUEUE", "hls_admission=" + outcome);
        return allowed;
    }

    public static void commitExoPlaylistSource(com.fongmi.android.tv.playback.vod.VodEpisodeQueue.SourceHandoff handoff) {
        PreparedVodPlayer prepared = handoff.prepared();
        if (!matchesQueuedExoVodScope(prepared)) return;
        Source.get().stop();
        if (prepared.siteType() == 3) prepared.site().recent();
        com.github.catvod.crawler.SpiderDebug.log("exo-next-episode", "actor=handoff phase=source_committed");
    }

    public static boolean supportsPythonPreload(String key) {
        Site site = VodConfig.get().getSite(key);
        return !WebHomeInlineVodStore.KEY.equals(key) && site.getType() == 3
                && site.getApi().contains(".py") && site.getPlayUrl().isEmpty();
    }

    public static boolean supportsJarPreload(String key) {
        Site site = VodConfig.get().getSite(key);
        return !WebHomeInlineVodStore.KEY.equals(key)
                && BaseLoader.get().supportsJarPreload(site)
                && site.getPlayUrl().isEmpty();
    }

    @Nullable
    public static String externalLoopbackOrigin(@Nullable String rawUrl) {
        if (rawUrl == null || rawUrl.isBlank() || MediaSourceFactory.isConcatenatingUrl(rawUrl)) return null;
        HttpUrl url = HttpUrl.parse(rawUrl);
        if (url == null || !url.username().isEmpty() || !url.password().isEmpty()) return null;
        String scheme = url.scheme();
        if (!"http".equals(scheme) && !"https".equals(scheme)) return null;
        String host = url.host();
        boolean loopback = "127.0.0.1".equals(host) || "localhost".equals(host) || "::1".equals(host);
        if (!loopback || url.port() <= 0) return null;
        return scheme + "://" + host + ":" + url.port();
    }

    public static boolean isExternalLoopbackPreparedResult(@Nullable PreparedVodPlayer prepared) {
        return prepared != null && EXTERNAL_LOOPBACK_RAW.containsKey(prepared);
    }

    @Nullable
    public static String preparedExternalLoopbackOrigin(@Nullable PreparedVodPlayer prepared) {
        return prepared == null ? null : EXTERNAL_LOOPBACK_RAW.get(prepared);
    }

    public static boolean isFileUrl(@Nullable String raw) {
        if (raw == null || raw.isBlank()) return false;
        android.net.Uri uri = android.net.Uri.parse(raw);
        return "file".equalsIgnoreCase(uri.getScheme()) || "content".equalsIgnoreCase(uri.getScheme());
    }

    private static boolean isPreparedExternalLoopbackOrigin(@Nullable Result result, String flag, @Nullable String expectedOrigin) {
        if (expectedOrigin == null || !hasMatchingPreparedResult(result, flag) || result.getUrl().getValues().isEmpty()) return false;
        String real = result.getPlayUrl() + result.getUrl().v();
        return expectedOrigin.equals(externalLoopbackOrigin(real));
    }

    private static boolean isJarPreloadCanceled(@Nullable java.util.function.BooleanSupplier canceled) {
        if (canceled == null) return false;
        try { return canceled.getAsBoolean(); } catch (RuntimeException ignored) { return true; }
    }

    @Nullable
    public static String resolveJarPlayerContentForPreload(java.util.concurrent.Callable<String> task, @Nullable java.util.function.BooleanSupplier canceled, long timeoutMs) {
        long boundedTimeoutMs = Math.min(timeoutMs, JAR_PRELOAD_TIMEOUT_MS);
        if (task == null || boundedTimeoutMs <= 0L || isJarPreloadCanceled(canceled)) return null;
        if (!JAR_PRELOAD_ACTIVE.compareAndSet(false, true)) return null;
        java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.atomic.AtomicReference<String> value = new java.util.concurrent.atomic.AtomicReference<>();
        Thread worker = new Thread(() -> {
            try {
                if (!isJarPreloadCanceled(canceled)) value.set(task.call());
            } catch (Throwable failure) {
                SpiderDebug.log("exo-next-episode", "actor=prepare phase=jar_resolve_failed error=%s", failure.getClass().getSimpleName());
            } finally {
                JAR_PRELOAD_ACTIVE.set(false);
                done.countDown();
            }
        }, "jar-preload-resolve");
        worker.setDaemon(true);
        try {
            worker.start();
        } catch (Throwable failure) {
            JAR_PRELOAD_ACTIVE.set(false);
            return null;
        }
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(boundedTimeoutMs);
        while (true) {
            if (Thread.currentThread().isInterrupted() || isJarPreloadCanceled(canceled)) {
                worker.interrupt();
                return null;
            }
            long remainingNanos = deadline - System.nanoTime();
            if (remainingNanos <= 0L) {
                worker.interrupt();
                SpiderDebug.log("exo-next-episode", "actor=prepare phase=jar_resolve_timeout timeoutMs=%d", boundedTimeoutMs);
                return null;
            }
            long waitNanos = Math.min(remainingNanos, TimeUnit.MILLISECONDS.toNanos(50));
            try {
                if (done.await(waitNanos, TimeUnit.NANOSECONDS)) {
                    if (isJarPreloadCanceled(canceled)) return null;
                    return value.get();
                }
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                worker.interrupt();
                return null;
            }
        }
    }

    @Nullable
    public static PreparedVodPlayer preloadJarPlayer(String key, String flag, String id, @Nullable String currentUri) {
        return preloadJarPlayer(key, flag, id, currentUri, () -> false);
    }

    @Nullable
    public static PreparedVodPlayer preloadJarPlayer(String key, String flag, String id, @Nullable String currentUri,
                                                     @Nullable java.util.function.BooleanSupplier canceled) {
        Site site = VodConfig.get().getSite(key);
        if (!BaseLoader.get().supportsJarPreload(site) || !site.getPlayUrl().isEmpty()) return null;
        String revision = BaseLoader.currentPreloadRevision(site);
        if (revision == null) return null;
        String api = site.getApi();
        String ext = site.getExt();
        int cid = VodConfig.getCid();
        Map<String, String> headers = Map.copyOf(site.getHeader());
        List<String> vipFlags = List.copyOf(VodConfig.get().getFlags());
        String raw = resolveJarPlayerContentForPreload(
                () -> site.recent().spider().playerContent(flag, id, vipFlags),
                canceled == null ? () -> false : canceled,
                JAR_PRELOAD_TIMEOUT_MS);
        if (Thread.currentThread().isInterrupted() || isJarPreloadCanceled(canceled) || raw == null || raw.isBlank() || raw.length() > 128 * 1024) {
            queueProbe(PreparedResultRejection.WORKER_RESULT_UNAVAILABLE);
            return null;
        }
        long created = SystemClock.elapsedRealtime();
        Result result = Result.fromJson(raw);
        if (!hasMatchingPreparedResult(result, flag) || result.getUrl().getValues().isEmpty()) return null;
        String realUrl = result.getRealUrl();
        if (realUrl == null || realUrl.isBlank()) return null;
        if (currentUri != null && !currentUri.isBlank() && realUrl.equals(currentUri)) {
            SpiderDebug.log("exo-next-episode", "actor=prepare phase=jar_rejected reason=same_url_as_current");
            return null;
        }
        String loopbackOrigin = externalLoopbackOrigin(realUrl);
        if (loopbackOrigin == null && !isSafeRawPreparedResult(result, flag)) return null;
        var prepared = new PreparedVodPlayer(site, 3, key, api, ext, flag, id, cid, headers, vipFlags, created, raw, null, revision);
        RAW_ONLY_PREPARED.put(prepared, true);
        if (loopbackOrigin != null) {
            EXTERNAL_LOOPBACK_RAW.put(prepared, loopbackOrigin);
            SpiderDebug.log("exo-next-episode", "actor=prepare phase=jar_loopback_resolved");
        } else {
            SpiderDebug.log("exo-next-episode", "actor=prepare phase=jar_remote_resolved");
        }
        return prepared.matches(VodConfig.get().getSite(key), key, flag, id, PlayerSetting.EXO) ? prepared : null;
    }

    @Nullable
    public static PreparedVodPlayer preloadDirectPlayer(String key, String flag, String id) {
        Result direct = directPlayerContentForPreload(key, flag, id);
        if (direct.getUrl().isEmpty()) return null;
        Site site = VodConfig.get().getSite(key);
        String revision = BaseLoader.currentPreloadRevision(site);
        if (revision == null) return null;
        String raw = App.gson().toJson(direct);
        var prepared = new PreparedVodPlayer(site, site.getType(), key, site.getApi(), site.getExt(),
                flag, id, VodConfig.getCid(), Map.copyOf(site.getHeader()), List.copyOf(VodConfig.get().getFlags()),
                SystemClock.elapsedRealtime(), raw, null, revision);
        String loopbackOrigin = externalLoopbackOrigin(direct.getRealUrl());
        if (loopbackOrigin != null) {
            EXTERNAL_LOOPBACK_RAW.put(prepared, loopbackOrigin);
        }
        return prepared.matches(site, key, flag, id, PlayerSetting.EXO) ? prepared : null;
    }

    /** Builds a validated Result for Exo PreloadMediaSource offset preloading (remote or verified loopback). */
    @Nullable
    public static Result prepareOffsetPreloadResult(@Nullable PreparedVodPlayer prepared) {
        if (prepared == null || !matchesQueuedExoVodScope(prepared)) return null;
        if (LOCAL_PROXY_TASKS.containsKey(prepared)) return prepareLocalProxyQueueResult(prepared);
        Result result = Result.fromJson(prepared.raw());
        if (!hasDirectPreparedFields(result, prepared.flag()) || result.hasPosition()) return null;
        String realUrl = result.getRealUrl();
        if (realUrl == null || realUrl.isBlank()) return null;
        String loopbackOrigin = EXTERNAL_LOOPBACK_RAW.get(prepared);
        if (loopbackOrigin != null) {
            if (!loopbackOrigin.equals(externalLoopbackOrigin(realUrl))) return null;
            result.setKey(prepared.key());
            result.setHeader(prepared.headers());
            return result;
        }
        HttpUrl url = preparedHttpUrl(realUrl);
        if (!isSafePreparedTarget(url)) return null;
        var verified = prepared.verifiedMedia();
        if (verified != null && verified.url().equals(url)) {
            result.setFormat(verified.detection().format());
        }
        result.setKey(prepared.key());
        result.setHeader(prepared.headers());
        PREPARED_MEDIA.put(result, true);
        return result;
    }

    @Nullable
    public static PreparedVodPlayer preloadPythonPlayer(String key, String flag, String id,
                                                            VodResolveClient client, @Nullable Consumer<Call> ownMediaProbe)
            throws InterruptedException {
        return preloadPythonPlayer(key, flag, id, client, ownMediaProbe, false, null);
    }

    @Nullable
    public static PreparedVodPlayer preloadPythonPlayer(String key, String flag, String id,
            VodResolveClient client, @Nullable Consumer<Call> ownMediaProbe, boolean mpv) throws InterruptedException {
        return preloadPythonPlayer(key, flag, id, client, ownMediaProbe, mpv, null);
    }

    @Nullable
    public static PreparedVodPlayer preloadPythonPlayer(String key, String flag, String id,
            VodResolveClient client, @Nullable Consumer<Call> ownMediaProbe, boolean mpv,
            @Nullable String localProxyOrigin) throws InterruptedException {
        if (Thunder.Parser.match(id)) return null;
        Site site = VodConfig.get().getSite(key);
        if (!BaseLoader.get().supportsPythonPreload(site) || !site.getPlayUrl().isEmpty()) return null;
        String api = site.getApi();
        String ext = site.getExt();
        int cid = VodConfig.getCid();
        Map<String, String> headers = Map.copyOf(site.getHeader());
        List<String> vipFlags = List.copyOf(VodConfig.get().getFlags());
        byte[] script = BaseLoader.get().verifiedPreloadScript(site);
        if (script == null) return null;
        String extend = "[]".equals(ext.trim()) ? "{}" : ext;
        String revision = BaseLoader.scriptRevision(script);
        if (revision == null) return null;
        String raw = client.resolve(new VodResolveClient.Request(script, key, extend, flag, id, vipFlags,
                localProxyOrigin != null));
        if (raw == null || raw.length() > 64 * 1024) { queueProbe(PreparedResultRejection.WORKER_RESULT_UNAVAILABLE); return null; }
        long created = SystemClock.elapsedRealtime();
        Result result = Result.fromJson(raw);
        if (Thread.currentThread().isInterrupted() || !isSafeRawPreparedResult(result, flag, localProxyOrigin)) return null;
        var probes = new ArrayList<Call>();
        Consumer<Call> ownProbe = ownMediaProbe == null ? null : call -> { probes.add(call); ownMediaProbe.accept(call); };
        boolean direct = mpv ? isMpvPreparedCandidate(result, flag) : isDirectPreparedResult(result, flag);
        VerifiedVodMedia verified = mpv ? null : verifyVodMedia(result, flag, headers, ownProbe);
        if (Thread.currentThread().isInterrupted() || probes.stream().anyMatch(Call::isCanceled)) return null;
        var prepared = new PreparedVodPlayer(site, 3, key, api, ext, flag, id, cid, headers, vipFlags, created, raw, verified, revision);
        LocalProxyPreloadPolicy.Origin proxyOrigin = LocalProxyPreloadPolicy.proxyOrigin(localProxyOrigin);
        if (verified == null && proxyOrigin != null
                && LocalProxyPreloadPolicy.sameProxyOrigin(proxyOrigin, result.getRealUrl())) {
            LOCAL_PROXY_RAW.put(prepared, proxyOrigin);
        }
        if (verified == null && (!direct || !mpv && ownMediaProbe != null)) {
            RAW_ONLY_PREPARED.put(prepared, true);
            logRawQueueDisposition(localProxyOrigin != null);
        }
        return prepared.matches(VodConfig.get().getSite(key), key, flag, id, PlayerSetting.EXO) ? prepared : null;
    }

    private static void logRawQueueDisposition(boolean proxySourceRetained) {
        if (proxySourceRetained) {
            SpiderDebug.log("exo-next-episode",
                    "actor=prepare phase=proxy_source_result_retained purpose=proxy_registration");
        } else {
            queueProbe(PreparedResultRejection.RAW_ONLY_QUEUE_INELIGIBLE);
        }
    }

    public static boolean supportsTypeFourPreload(String key) {
        return supportsTypeFourPreload(key, VodConfig.get().getSite(key));
    }

    private static boolean supportsTypeFourPreload(String key, Site site) {
        return !WebHomeInlineVodStore.KEY.equals(key) && site.getType() == 4 && site.getPlayUrl().isEmpty()
                && site.getExt().length() <= 1000 && isPreparedTargetShape(HttpUrl.parse(site.getApi()));
    }

    private static ArrayMap<String, String> typeFourPlayerParams(String flag, String id) {
        var params = new ArrayMap<String, String>();
        params.put("play", id);
        params.put("flag", flag);
        return params;
    }

    @Nullable
    public static PreparedVodPlayer preloadTypeFourPlayer(String key, String flag, String id,
                                                          Consumer<Call> ownCall) {
        return preloadTypeFourPlayer(key, flag, id, ownCall, null);
    }

    @Nullable
    public static PreparedVodPlayer preloadTypeFourPlayer(String key, String flag, String id,
                                                          Consumer<Call> ownCall, @Nullable Consumer<Call> ownMediaProbe) {
        return preloadTypeFourPlayer(key, flag, id, ownCall, ownMediaProbe, false);
    }

    @Nullable
    public static PreparedVodPlayer preloadTypeFourPlayer(String key, String flag, String id,
            Consumer<Call> ownCall, @Nullable Consumer<Call> ownMediaProbe, boolean mpv) {
        if (Thunder.Parser.match(id)) return null;
        Site site = VodConfig.get().getSite(key);
        if (!supportsTypeFourPreload(key, site)) return null;
        String api = site.getApi();
        String ext = site.getExt();
        if (ext.length() > 1000) return null;
        String revision = BaseLoader.currentPreloadRevision(site);
        if (revision == null) return null;
        int cid = VodConfig.getCid();
        Map<String, String> headers = Map.copyOf(site.getHeader());
        List<String> vipFlags = List.copyOf(VodConfig.get().getFlags());
        var params = typeFourPlayerParams(flag, id);
        if (!ext.isEmpty()) params.put("extend", ext);
        try {
            var request = OkHttp.newCall(api, headers, params).request();
            HttpUrl origin = request.url();
            if (!isSafePreparedTarget(origin)) return null;
            var dns = OkHttp.player().dns();
            var client = new okhttp3.OkHttpClient.Builder().proxy(java.net.Proxy.NO_PROXY)
                    .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
                    .callTimeout(8, java.util.concurrent.TimeUnit.SECONDS)
                    .dns(host -> {
                        var addresses = dns.lookup(host);
                        if (addresses.stream().anyMatch(address -> address.isLoopbackAddress() || address.isAnyLocalAddress()
                                || address.isLinkLocalAddress())) throw new java.net.UnknownHostException("Prepared API destination refused");
                        return addresses;
                    })
                    .addNetworkInterceptor(SiteApi::checkPreparedConnection)
                    .addInterceptor(chain -> followPreparedRedirects(chain, origin)).build();
            Call call = client.newCall(request);
            ownCall.accept(call);
            String raw;
            try (Response response = call.execute()) {
                if (!response.isSuccessful()) return null;
                var body = response.peekBody(65_537);
                if (body.contentLength() > 65_536) return null;
                raw = body.string();
            }
            long created = SystemClock.elapsedRealtime();
            Result result = Result.fromJson(raw);
            if (call.isCanceled() || Thread.currentThread().isInterrupted() || !isSafeRawPreparedResult(result, flag)) return null;
            var probes = new ArrayList<Call>();
            Consumer<Call> ownProbe = ownMediaProbe == null ? null : probe -> { probes.add(probe); ownMediaProbe.accept(probe); };
            boolean direct = mpv ? isMpvPreparedCandidate(result, flag) : isDirectPreparedResult(result, flag);
            VerifiedVodMedia verified = mpv ? null : verifyVodMedia(result, flag, headers, ownProbe);
            if (call.isCanceled() || Thread.currentThread().isInterrupted() || probes.stream().anyMatch(Call::isCanceled)) return null;
            var prepared = new PreparedVodPlayer(site, 4, key, api, ext, flag, id, cid, headers, vipFlags, created, raw, verified, revision);
            if (verified == null && (!direct || !mpv && ownMediaProbe != null)) {
                RAW_ONLY_PREPARED.put(prepared, true);
                queueProbe(PreparedResultRejection.RAW_ONLY_QUEUE_INELIGIBLE);
            }
            return prepared.matches(VodConfig.get().getSite(key), key, flag, id, PlayerSetting.EXO) ? prepared : null;
        } catch (IOException | RuntimeException refused) {
            return null;
        }
    }

    private enum PreparedResultRejection {
        WORKER_RESULT_UNAVAILABLE,
        RESULT_MISSING,
        RESULT_MESSAGE,
        RESULT_FLAG_MISMATCH,
        PARSE_REQUIRED,
        DRM_PRESENT,
        PLAY_URL_PRESENT,
        MULTI_URL,
        POSITION_PRESENT,
        DESTINATION_SHAPE,
        DESTINATION_POLICY,
        MEDIA_PROBE_FAILED,
        RAW_ONLY_QUEUE_INELIGIBLE,
        RESULT_INCOMPATIBLE
    }

    private static void queueProbe(PreparedResultRejection reason) {
        SpiderDebug.log("exo-next-episode", "actor=prepare phase=result_rejected reason=%s", reason.name());
        if (com.fongmi.android.tv.BuildConfig.DEBUG) android.util.Log.d("P12-MPV-QUEUE", reason.name());
    }

    private static boolean isMpvPreparedCandidate(Result result, String flag) {
        return hasDirectPreparedFields(result, flag) && isMpvPreparedHttpUrl(result.getRealUrl());
    }

    private static boolean isDirectPreparedResult(Result result, String flag) {
        return hasDirectPreparedFields(result, flag) && isRemoteDirectUrl(result.getRealUrl());
    }

    private static boolean isSafeRawPreparedResult(Result result, String flag) {
        return isSafeRawPreparedResult(result, flag, null);
    }

    private static boolean isSafeRawPreparedResult(Result result, String flag, @Nullable String localProxyOrigin) {
        if (!hasMatchingPreparedResult(result, flag) || result.getUrl().getValues().isEmpty()) return false;
        LocalProxyPreloadPolicy.Origin proxy = LocalProxyPreloadPolicy.proxyOrigin(localProxyOrigin);
        for (var value : result.getUrl().getValues()) {
            String address = value.getV();
            if (address.isEmpty() || Thunder.Parser.match(address)) return false;
            String targetAddress = result.getPlayUrl() + address;
            if (proxy != null && LocalProxyPreloadPolicy.sameProxyOrigin(proxy, targetAddress)) continue;
            HttpUrl target = preparedHttpUrl(targetAddress);
            if (target == null) {
                queueProbe(PreparedResultRejection.DESTINATION_SHAPE);
                return false;
            }
            if (!isSafePreparedTarget(target)) {
                queueProbe(PreparedResultRejection.DESTINATION_POLICY);
                return false;
            }
        }
        String real = result.getPlayUrl() + result.getUrl().v();
        return (proxy != null && LocalProxyPreloadPolicy.sameProxyOrigin(proxy, real))
                || preparedHttpUrl(result.getRealUrl()) != null;
    }

    @Nullable
    public static PreparedVodPlayer bindLocalProxyPrepared(PreparedVodPlayer source, Result rewritten,
            LocalProxyPreloadTask task, String currentProxyUri) {
        var origin = LocalProxyPreloadPolicy.proxyOrigin(currentProxyUri);
        if (origin == null || rewritten == null || !hasMatchingPreparedResult(rewritten, source.flag())) return null;
        for (var value : rewritten.getUrl().getValues())
            if (!LocalProxyPreloadPolicy.sameProxyOrigin(origin, rewritten.getPlayUrl() + value.getV())) return null;
        if (!LocalProxyPreloadPolicy.sameProxyOrigin(origin, rewritten.getRealUrl())) return null;
        var prepared = new PreparedVodPlayer(source.site(), source.siteType(), source.key(), source.api(),
                source.ext(), source.flag(), source.id(), source.cid(), source.headers(), source.vipFlags(),
                source.created(), App.gson().toJson(rewritten), null, source.sourceRevision());
        RAW_ONLY_PREPARED.put(prepared, true);
        LOCAL_PROXY_RAW.put(prepared, origin);
        LOCAL_PROXY_TASKS.put(prepared, task);
        return prepared;
    }

    @Nullable
    public static Result prepareLocalProxyQueueResult(PreparedVodPlayer prepared) {
        var task = prepared == null ? null : LOCAL_PROXY_TASKS.get(prepared);
        if (task == null || task.warmedBytes() <= 0 || !canReuseExoPlaylistResult(prepared)
                || !isPreparedLocalProxyOrigin(prepared, task.playbackUrl())) return null;
        Result result = Result.fromJson(prepared.raw());
        if (!hasDirectPreparedFields(result, prepared.flag()) || result.hasPosition()
                || !java.util.Objects.equals(task.playbackUrl(), result.getRealUrl())
                || !androidx.media3.common.MimeTypes.VIDEO_MP4.equals(result.getFormat())) return null;
        result.setKey(prepared.key());
        result.setHeader(prepared.headers());
        LOCAL_QUEUE_SOURCES.put(result, prepared);
        return result;
    }

    public static boolean isLocalProxyQueueResult(@Nullable Result result) {
        var source = result == null ? null : LOCAL_QUEUE_SOURCES.get(result);
        return source != null && result.getRealUrl().equals(Result.fromJson(source.raw()).getRealUrl());
    }

    public static Result refreshLocalProxyQueueResult(Result result, int playerType) throws Exception {
        var source = isLocalProxyQueueResult(result) ? LOCAL_QUEUE_SOURCES.get(result) : null;
        if (source == null) throw new PreparedTransportRefused();
        return playerContent(source.key(), source.flag(), source.id(), playerType);
    }

    @Nullable
    public static LocalProxyPreloadTask.QueueLease leaseLocalProxyQueue(PreparedVodPlayer prepared,
            String mediaId, java.util.function.BooleanSupplier permission) throws IOException {
        return leaseLocalProxyQueue(prepared, mediaId, permission, () -> true);
    }

    @Nullable
    public static LocalProxyPreloadTask.QueueLease leaseLocalProxyQueue(PreparedVodPlayer prepared,
            String mediaId, java.util.function.BooleanSupplier permission, java.util.function.BooleanSupplier handoffPermission) throws IOException {
        if (prepareLocalProxyQueueResult(prepared) == null) return null;
        var task = LOCAL_PROXY_TASKS.get(prepared);
        var session = com.fongmi.android.tv.player.PlaybackAutoContextStore.process().snapshot().session();
        return task == null ? null : task.queueLease(mediaId, permission,
                () -> canReuseExoPlaylistResult(prepared) && handoffPermission.getAsBoolean()
                        && session.equals(com.fongmi.android.tv.player.PlaybackAutoContextStore.process().snapshot().session()));
    }

    public static long localProxyWarmedBytes(@Nullable PreparedVodPlayer prepared) {
        var task = prepared == null ? null : LOCAL_PROXY_TASKS.get(prepared);
        return task == null ? 0 : task.warmedBytes();
    }

    private static void adoptLocalProxyPrepared(PreparedVodPlayer prepared) {
        var task = LOCAL_PROXY_TASKS.remove(prepared);
        if (task != null) task.adopt();
    }

    public static void releaseLocalProxyPrepared(@Nullable PreparedVodPlayer prepared) {
        var task = prepared == null ? null : LOCAL_PROXY_TASKS.remove(prepared);
        if (task == null) return;
        LOCAL_PROXY_RAW.remove(prepared);
        RAW_ONLY_PREPARED.remove(prepared);
        task.close();
    }

    public static boolean isLocalProxyPreparedResult(@Nullable PreparedVodPlayer prepared) {
        return prepared != null && LOCAL_PROXY_RAW.containsKey(prepared);
    }

    public static boolean isPreparedLocalProxyOrigin(PreparedVodPlayer prepared, @Nullable String localProxyUri) {
        return isPreparedLocalProxyOrigin(prepared, LocalProxyPreloadPolicy.proxyOrigin(localProxyUri));
    }

    private static boolean isPreparedLocalProxyOrigin(PreparedVodPlayer prepared,
            @Nullable LocalProxyPreloadPolicy.Origin supplied) {
        LocalProxyPreloadPolicy.Origin captured = prepared == null ? null : LOCAL_PROXY_RAW.get(prepared);
        Result raw = prepared == null ? null : Result.fromJson(prepared.raw());
        if (captured == null || !captured.equals(supplied) || raw == null
                || !isSafeRawPreparedResult(raw, prepared.flag(), raw.getRealUrl())
                || !LocalProxyPreloadPolicy.sameProxyOrigin(captured, raw.getRealUrl())) return false;
        for (var value : raw.getUrl().getValues())
            if (!LocalProxyPreloadPolicy.sameProxyOrigin(captured, raw.getPlayUrl() + value.getV())) return false;
        return true;
    }

    private static boolean hasMatchingPreparedResult(Result result, String flag) {
        if (result == null) {
            queueProbe(PreparedResultRejection.RESULT_MISSING);
            return false;
        }
        if (result.hasMsg()) {
            queueProbe(PreparedResultRejection.RESULT_MESSAGE);
            return false;
        }
        if (result.getFlag().isEmpty()) result.setFlag(flag);
        if (!flag.equals(result.getFlag())) {
            queueProbe(PreparedResultRejection.RESULT_FLAG_MISMATCH);
            return false;
        }
        return true;
    }

    private static boolean hasDirectPreparedFields(Result result, String flag) {
        if (!hasMatchingPreparedResult(result, flag)) return false;
        if (result.needParse() || result.shouldUseParse()) {
            queueProbe(PreparedResultRejection.PARSE_REQUIRED);
            return false;
        }
        if (result.getDrm() != null) {
            queueProbe(PreparedResultRejection.DRM_PRESENT);
            return false;
        }
        if (!result.getPlayUrl().isEmpty()) {
            queueProbe(PreparedResultRejection.PLAY_URL_PRESENT);
            return false;
        }
        if (result.getUrl().isMulti()) {
            queueProbe(PreparedResultRejection.MULTI_URL);
            return false;
        }
        return true;
    }

    public static boolean isRemoteDirectUrl(String value) {
        return isRemoteDirectUrlShape(value) && isConfiguredDirect(HttpUrl.parse(value));
    }

    public static boolean isRemoteDirectUrlShape(String value) {
        HttpUrl url = preparedHttpUrl(value);
        if (url == null) return false;
        String path = com.google.common.base.Ascii.toLowerCase(url.encodedPath());
        return path.endsWith(".mp4") || path.endsWith(".m3u8");
    }

    public static boolean isMpvPreparedHttpUrl(String value) {
        return isSafePreparedTarget(preparedHttpUrl(value));
    }

    public static boolean isRemotePreparedHttpShape(String value) {
        return preparedHttpUrl(value) != null;
    }

    @Nullable
    private static HttpUrl preparedHttpUrl(String value) {
        if (MediaSourceFactory.isConcatenatingUrl(value)) return null;
        HttpUrl url = HttpUrl.parse(value);
        return isPreparedTargetShape(url) ? url : null;
    }

    private static boolean isSafePreparedTarget(@Nullable HttpUrl url) {
        return isPreparedTargetShape(url) && isConfiguredDirect(url);
    }

    private static boolean isPreparedTargetShape(@Nullable HttpUrl url) {
        if (url == null || !url.username().isEmpty() || !url.password().isEmpty()) return false;
        String host = url.host();
        if (com.google.common.net.InetAddresses.isInetAddress(host)
                && unsupportedPreparedAddress(com.google.common.net.InetAddresses.forString(host))) return false;
        String path = com.google.common.base.Ascii.toLowerCase(url.pathSegments().get(0));
        return !path.startsWith("proxy") && url.queryParameter("do") == null
                && !isThisDeviceProxyEndpoint(url)
                && !host.contains("youtube.com") && !host.contains("youtu.be")
                && !host.equals("localhost") && !host.endsWith(".localhost") && !host.startsWith("127.")
                && !host.equals("0.0.0.0") && !host.equals("::1") && !host.startsWith("::ffff:");
    }

    private static boolean isThisDeviceProxyEndpoint(HttpUrl url) {
        int proxyPort = com.github.catvod.Proxy.getPort();
        if (proxyPort <= 0 || url.port() != proxyPort) return false;
        String host = url.host();
        if (!com.google.common.net.InetAddresses.isInetAddress(host)) return false;
        var addresses = cachedDeviceAddresses();
        return !addresses.known() || addresses.values().contains(com.google.common.net.InetAddresses.forString(host));
    }

    private record DeviceAddresses(java.util.Set<java.net.InetAddress> values, long sampledAt, boolean known) {}
    private static volatile DeviceAddresses deviceAddresses = new DeviceAddresses(java.util.Set.of(), -1, false);

    private static synchronized DeviceAddresses cachedDeviceAddresses() {
        long now = SystemClock.elapsedRealtime();
        var cached = deviceAddresses;
        if (cached.sampledAt() >= 0 && now >= cached.sampledAt() && now - cached.sampledAt() < 30_000) return cached;
        var values = new java.util.HashSet<java.net.InetAddress>();
        try {
            var interfaces = java.net.NetworkInterface.getNetworkInterfaces();
            if (interfaces != null) {
                while (interfaces.hasMoreElements()) {
                    values.addAll(java.util.Collections.list(interfaces.nextElement().getInetAddresses()));
                }
                return deviceAddresses = new DeviceAddresses(java.util.Set.copyOf(values), now, true);
            }
        } catch (java.net.SocketException ignored) {
        }
        return deviceAddresses = new DeviceAddresses(java.util.Set.of(), now, false);
    }

    public static Response checkPreparedConnection(okhttp3.Interceptor.Chain chain) throws IOException {
        var connection = chain.connection();
        if (connection == null) throw new PreparedTransportRefused();
        var endpoint = connection.route().socketAddress();
        if (endpoint.getPort() == com.github.catvod.Proxy.getPort()) {
            try {
                if (endpoint.getAddress() == null || java.net.NetworkInterface.getByInetAddress(endpoint.getAddress()) != null)
                    throw new PreparedTransportRefused();
            } catch (java.net.SocketException unavailable) {
                throw new PreparedTransportRefused();
            }
        }
        return chain.proceed(chain.request());
    }

    private static boolean isConfiguredDirect(HttpUrl url) {
        try {
            var client = OkHttp.player();
            var fixed = client.proxy();
            if (fixed != null) return fixed.type() == java.net.Proxy.Type.DIRECT;
            return client.proxySelector().select(url.uri()).stream().allMatch(proxy -> proxy.type() == java.net.Proxy.Type.DIRECT);
        } catch (RuntimeException unknown) {
            return false;
        }
    }

    public static androidx.media3.datasource.DataSpec checkPreparedDataSpec(androidx.media3.datasource.DataSpec spec) throws IOException {
        if (com.fongmi.android.tv.player.exo.MediaSourceFactory.isConcatenatingUrl(spec.uri.toString())
                || !isSafePreparedTarget(HttpUrl.parse(spec.uri.toString()))) throw new PreparedTransportRefused();
        return spec;
    }

    public static Response followPreparedRedirects(okhttp3.Interceptor.Chain chain) throws IOException {
        return followPreparedRedirects(chain, null);
    }

    public static okhttp3.OkHttpClient preparedMediaClient(okhttp3.OkHttpClient player, HttpUrl episode,
                                                            @Nullable String mediaId) {
        var dns = player.dns();
        var builder = OkHttp.withoutRedirects(player.newBuilder()).proxy(java.net.Proxy.NO_PROXY).connectionPool(new okhttp3.ConnectionPool())
                .dns(host -> preparedMediaAddresses(dns.lookup(host), mediaId))
                .addNetworkInterceptor(SiteApi::checkPreparedConnection);
        isolatePreparedInterceptors(builder, episode);
        builder.interceptors().add(0, chain -> chain.proceed(scopeEpisodeHeaders(chain.request(), episode)));
        return builder.addInterceptor(chain -> {
            try {
                Response response = followPreparedRedirects(chain, null, true);
                if (mediaId != null && (response.code() == 401 || response.code() == 403)) {
                    response.close();
                    throw new PreparedTransportRefused(mediaId);
                }
                return response;
            } catch (PreparedTransportRefused refused) {
                if (mediaId == null) throw refused;
                throw new PreparedTransportRefused(mediaId);
            }
        }).build();
    }

    private static void isolatePreparedInterceptors(okhttp3.OkHttpClient.Builder builder, HttpUrl episode) {
        builder.cookieJar(okhttp3.CookieJar.NO_COOKIES);
        builder.interceptors().replaceAll(interceptor -> {
            if (interceptor instanceof com.github.catvod.net.interceptor.RequestInterceptor request)
                return request.isolatedPlayback(episode);
            if (interceptor instanceof com.github.catvod.net.interceptor.AuthInterceptor)
                return new com.github.catvod.net.interceptor.AuthInterceptor();
            return interceptor;
        });
        builder.networkInterceptors().replaceAll(interceptor -> interceptor instanceof com.github.catvod.net.interceptor.ResponseInterceptor response
                ? response.isolatedPlayback() : interceptor);
    }

    private static List<java.net.InetAddress> preparedMediaAddresses(List<java.net.InetAddress> addresses,
                                                                     @Nullable String mediaId) throws java.net.UnknownHostException {
        if (addresses.stream().anyMatch(SiteApi::unsupportedPreparedAddress)) {
            var error = new java.net.UnknownHostException("Prepared media destination refused");
            error.initCause(mediaId == null ? new PreparedTransportRefused() : new PreparedTransportRefused(mediaId));
            throw error;
        }
        return addresses;
    }

    private static boolean unsupportedPreparedAddress(java.net.InetAddress address) {
        return address.isLoopbackAddress() || address.isAnyLocalAddress() || address.isLinkLocalAddress();
    }

    private static final java.util.Set<String> PUBLIC_MEDIA_HEADERS = java.util.Set.of(
            "user-agent", "accept", "accept-language", "accept-encoding", "range", "if-range",
            "if-match", "if-none-match", "if-modified-since", "if-unmodified-since", "cache-control", "origin", "referer");

    private static okhttp3.Request scopeEpisodeHeaders(okhttp3.Request request, HttpUrl episode) {
        if (sameOrigin(episode, request.url())) return request;
        var scoped = request.newBuilder();
        for (String name : request.headers().names()) {
            if (!PUBLIC_MEDIA_HEADERS.contains(com.google.common.base.Ascii.toLowerCase(name))) scoped.removeHeader(name);
        }
        String referer = request.header("Referer");
        if (referer != null) {
            HttpUrl url = HttpUrl.parse(referer);
            if (url == null) scoped.removeHeader("Referer");
            else scoped.header("Referer", url.newBuilder().username("").password("").encodedPath("/").query(null).fragment(null).build().toString());
        }
        return scoped.build();
    }

    private static boolean sameOrigin(HttpUrl first, HttpUrl second) {
        return first.host().equals(second.host()) && first.port() == second.port() && first.scheme().equals(second.scheme());
    }

    private static Response followPreparedRedirects(okhttp3.Interceptor.Chain chain, @Nullable HttpUrl origin) throws IOException {
        return followPreparedRedirects(chain, origin, false);
    }

    private static Response followPreparedRedirects(okhttp3.Interceptor.Chain chain, @Nullable HttpUrl origin, boolean scoped) throws IOException {
        okhttp3.Request request = chain.request();
        for (int hop = 0; hop < 5; hop++) {
            if (!isSafePreparedTarget(request.url()) || origin != null && !sameOrigin(origin, request.url())) throw new PreparedTransportRefused();
            Response response = chain.proceed(request);
            if (!response.isRedirect()) return response;
            HttpUrl target = response.headers("Location").size() == 1
                    ? request.url().resolve(response.header("Location", "")) : null;
            response.close();
            if (!isSafePreparedTarget(target) || origin != null && !sameOrigin(origin, target)) throw new PreparedTransportRefused();
            var redirected = request.newBuilder().url(target);
            if (scoped) request = scopeEpisodeHeaders(redirected.build(), request.url());
            else {
                if (!sameOrigin(request.url(), target))
                    redirected.removeHeader("Authorization").removeHeader("Cookie").removeHeader("Proxy-Authorization");
                request = redirected.build();
            }
        }
        throw new PreparedTransportRefused();
    }

    @NonNull
    public static Result directPlayerContentForPreload(String key, String flag, String id) {
        if (WebHomeInlineVodStore.KEY.equals(key)) return Result.empty();
        Site site = VodConfig.get().getSite(key);
        if (site.isEmpty() || site.getType() >= 3 || !site.getPlayUrl().isEmpty() || !Sniffer.isVideoFormat(id)) {
            return Result.empty();
        }
        Result result = new Result();
        result.setUrl(id);
        result.setFlag(flag);
        result.setHeader(new java.util.HashMap<>(site.getHeader()));
        result.setParse(0);
        return result;
    }

    @NonNull
    /**
     * 搜索前的必要前置：把该源的 spider 建好并按它自己的 ext 初始化。
     *
     * <p>这一步会为环境排队，属于"必不可少的逻辑"；搜索任务的时间预算从它完成之后才开始算，
     * 所以排队多久都不算超时，只有初始化本身失败才会被结算成这个源没结果。
     */
    public static void prepareSpider(@NonNull Site site) {
        if (isSpider(site)) site.recent().spider();
    }

    public static Result searchContent(@NonNull Site site, @NonNull String keyword, boolean quick, @NonNull String page) throws Exception {
        SpiderDebug.log("search", "site=%s,keyword=%s,quick=%s,page=%s", site.getName(), keyword, quick, page);
        boolean hasPage = !page.equals("1");
        if (isSpider(site)) {
            String searchContent = hasPage ? site.spider().searchContent(keyword, quick, page) : site.spider().searchContent(keyword, quick);
            SiteContext.markWarm(site);
            SpiderDebug.log("search", searchContent);
            Result result = Result.fromJson(searchContent);
            for (Vod vod : result.getList()) vod.setSite(site);
            return result;
        } else {
            ArrayMap<String, String> params = new ArrayMap<>();
            params.put("wd", keyword);
            params.put("quick", String.valueOf(quick));
            params.put("extend", "");
            if (hasPage) params.put("pg", page);
            Result result = fetchPic(site, callResult(site, params, "search"));
            for (Vod vod : result.getList()) vod.setSite(site);
            return result;
        }
    }

    @NonNull
    public static Result action(@NonNull String key, @NonNull String action) throws Exception {
        Site site = VodConfig.get().getSite(key);
        SpiderDebug.log("action", "key=%s,action=%s", key, action);
        if (site.getType() == 3) return Result.fromJson(site.recent().spider().action(action));
        if (site.getType() == 4) return Result.fromJson(OkHttp.string(action));
        return Result.empty();
    }

    @NonNull
    public static Result fetchPic(@NonNull Site site, @NonNull Result result) throws Exception {
        if (site.getType() > 2 || result.getList().isEmpty() || !result.getVod().getPic().isEmpty()) return result;
        ArrayList<String> ids = new ArrayList<>();
        boolean empty = site.getCategories().isEmpty();
        for (Vod item : result.getList()) if (empty || site.getCategories().contains(item.getTypeName())) ids.add(item.getId());
        if (ids.isEmpty()) return result.clear();
        ArrayMap<String, String> params = new ArrayMap<>();
        params.put("ac", ac(site.getType()));
        params.put("ids", TextUtils.join(",", ids));
        try (Response response = OkHttp.newCall(site.getApi(), site.getHeader(), params).execute()) {
            if (!response.isSuccessful()) return result;
            result.setList(parseResult(site, response.request().url(), response.body().string()).getList());
            return result;
        }
    }

    private static void setTypes(@NonNull Site site, @NonNull Result result) {
        result.getTypes().stream().filter(type -> result.getFilters().containsKey(type.getTypeId())).forEach(type -> type.setFilters(result.getFilters().get(type.getTypeId())));
        if (site.getCategories().isEmpty()) return;
        Map<String, Class> typeByName = new HashMap<>();
        result.getTypes().forEach(type -> typeByName.put(type.getTypeName(), type));
        List<Class> types = site.getCategories().stream().map(typeByName::get).filter(Objects::nonNull).toList();
        if (!types.isEmpty()) result.setTypes(types);
    }
}
