package com.fongmi.android.tv.server.webplayer;

import android.text.TextUtils;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.server.Nano;
import com.fongmi.android.tv.server.Server;
import com.fongmi.android.tv.share.SmbShareController;
import com.fongmi.android.tv.smb.SmbClient;
import com.fongmi.android.tv.smb.SmbCredentialStore;
import com.fongmi.android.tv.server.impl.Process;
import com.github.catvod.crawler.SpiderDebug;
import com.github.catvod.net.OkHttp;
import com.github.catvod.utils.Asset;
import com.github.catvod.utils.Prefers;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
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
    /** 网页端历史/收藏：存手机端，按令牌隔离，换浏览器或换访问 IP 不会丢。 */
    private static final String LIBRARY = PATH + "/library";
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
            // 静态资源不校验令牌：页面在带 k 的地址上打开后，浏览器若禁用 Cookie，
            // 至少前端脚本还能加载，接口与媒体流仍会 401 并给出明确提示。
            if (url.startsWith(ASSETS)) return asset(url.substring(ASSETS.length()));
            String token = tokenOf(session);
            if (!WebPlayerToken.check(token)) return unauthorized();
            REQUEST_TOKEN.set(token);
            if (PATH.equals(url) || (PATH + "/").equals(url)) return page();
            if (API.equals(url)) return api(session);
            if (LOG.equals(url)) return clientLog(session);
            if (LIBRARY.equals(url)) return library(session, files, token);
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
            SpiderDebug.log(TAG, "doResponse error url=%s: %s", url, e.getMessage());
            return Nano.error(Response.Status.INTERNAL_ERROR, "Web player error");
        } finally {
            REQUEST_TOKEN.remove();
        }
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
        try (okhttp3.Response upstream = OkHttp.client(60000).newCall(new Request.Builder().url(target).get().build()).execute()) {
            ResponseBody body = upstream.body();
            String text = body == null ? "" : body.string();
            String mime = upstream.header("Content-Type", "application/json; charset=utf-8");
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
        String headers = session.getParms().get("h");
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
                boolean supported = !"mkv".equals(result[0]) && !"hevc".equals(result[1]);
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
        if (length >= 7 && new String(buffer, 0, 7, java.nio.charset.StandardCharsets.ISO_8859_1).equals("#EXTM3U")) {
            return new String[]{"m3u8", "unknown"};
        }
        return new String[]{"unknown", "unknown"};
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
        return json(liveLinkJson(target.split("\\$")[0], session.getParms().get("h")));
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
        Map<String, String> map = headerMap(session.getParms().get("h"));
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
        String headers = session.getParms().get("h");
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
        String headers = session.getParms().get("h");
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
        String headers = session.getParms().get("h");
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
            // 按内容而不是 URL 判断播放列表：有些源是 /84001?auth_key=...&.m3u8 这种
            // 不带 .m3u8 后缀的地址，Content-Type 也常常是 octet-stream，
            // 只有读头部看 #EXTM3U 才靠得住。
            java.io.BufferedInputStream input = new java.io.BufferedInputStream(body.byteStream(), 16384);
            byte[] head = new byte[64];
            int read = 0;
            while (read < head.length) {
                int n = input.read(head, read, head.length - read);
                if (n <= 0) break;
                read += n;
            }
            if (isPlaylistHead(head, read)) {
                return playlist(upstream, readAll(head, read, input), headers);
            }
            if (!upstream.isSuccessful()) {
                SpiderDebug.log(TAG, "stream non-success body head=%s", new String(head, 0, read, StandardCharsets.UTF_8).replace('\n', ' '));
            }
            java.io.InputStream stream = read > 0
                    ? new java.io.SequenceInputStream(new java.io.ByteArrayInputStream(head, 0, read), input)
                    : input;
            return passThrough(upstream, stream, mime);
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

    private Response playlist(okhttp3.Response upstream, String text, String headers) throws IOException {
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
            String rewritten = rewrite(base, head, headers);
            SpiderDebug.log(TAG, "playlist bytes=%s->%s base=%s", text.length(), rewritten.length(), shortUrl(base.toString()));
            Response response = NanoHTTPD.newFixedLengthResponse(Response.Status.OK, MIME_M3U8, rewritten);
            response.addHeader("Cache-Control", "no-store");
            return response;
        }
    }

    private String rewrite(HttpUrl base, String text, String headers) {
        String[] lines = text.replace("\r\n", "\n").replace('\r', '\n').split("\n", -1);
        StringBuilder out = new StringBuilder(text.length() + 1024);
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            String trimmed = line.trim();
            if (!trimmed.isEmpty() && !trimmed.startsWith("#")) {
                line = link(base, trimmed, headers);
            } else if (trimmed.startsWith("#") && trimmed.contains("URI=\"")) {
                line = rewriteUriAttributes(base, line, headers);
            }
            out.append(line);
            if (i + 1 < lines.length) out.append('\n');
        }
        return out.toString();
    }

    private String rewriteUriAttributes(HttpUrl base, String line, String headers) {
        Matcher matcher = URI_ATTR.matcher(line);
        StringBuffer out = new StringBuffer();
        while (matcher.find()) {
            String replacement = "URI=\"" + link(base, matcher.group(1), headers) + "\"";
            matcher.appendReplacement(out, Matcher.quoteReplacement(replacement));
        }
        matcher.appendTail(out);
        return out.toString();
    }

    /** 相对路径按播放列表自身地址解析，再编码进本端点的 u 参数。 */
    private String link(HttpUrl base, String value, String headers) {
        HttpUrl resolved = base.resolve(value);
        String absolute = resolved == null ? value : resolved.toString();
        StringBuilder builder = new StringBuilder(STREAM).append("?u=").append(encode(absolute));
        if (!TextUtils.isEmpty(headers)) builder.append("&h=").append(encode(headers));
        // 改写出来的子播放列表/分片也要带令牌，否则 hls.js 拿到的全是 401，表现为黑屏。
        builder.append("&k=").append(encode(currentToken()));
        return builder.toString();
    }

    private Response passThrough(okhttp3.Response upstream, InputStream body, String mime) {
        long length = lengthOf(upstream);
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

    private Response json(String text) {
        return NanoHTTPD.newFixedLengthResponse(Response.Status.OK, "application/json; charset=utf-8", text);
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
