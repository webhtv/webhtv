package com.fongmi.android.tv.server.webplayer;

import android.content.Context;
import android.graphics.PixelFormat;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.webkit.CookieManager;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.WindowManager;
import android.widget.FrameLayout;

import com.fongmi.android.tv.web.MediaKeywordFilter;
import com.github.catvod.crawler.SpiderDebug;

import java.io.ByteArrayInputStream;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;

/**
 * webview:// 直播频道的后端解析：网页频道本身没法给浏览器播，
 * 这里在手机端用离线 WebView 把页面跑一遍，截住它自己请求的媒体地址（m3u8/flv/mp4），
 * 连同 Cookie/Referer/UA 一起交回前端，由 /webplayer/stream 带着请求头代理出流。
 */
final class WebPageLiveResolver {

    private static final String TAG = "WebPageLive";
    private static final String DESKTOP_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
            + "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";
    private static final Pattern PAGE_UA = Pattern.compile("^webview://", Pattern.CASE_INSENSITIVE);

    private WebPageLiveResolver() {
    }

    static boolean isWebPage(String url) {
        return url != null && PAGE_UA.matcher(url).find();
    }

    static String pageUrl(String url) {
        return PAGE_UA.matcher(url).replaceFirst("");
    }

    /** 阻塞式解析（在 NanoHTTPD 线程调用），返回 mediaUrl/headers/referer，失败抛 IOException。 */
    static Map<String, String> resolve(Context context, String target, long timeoutMs) throws Exception {
        return resolve(context, target, timeoutMs, "");
    }

    /** 网页端 /sniff：只做原生请求拦截，不依赖任何注入脚本。 */
    static Map<String, String> resolve(Context context, String target, long timeoutMs, String siteKey) throws Exception {
        return resolve(context, target, timeoutMs, siteKey, false);
    }

    /** 旧布尔入口：true 等价于 m3u8 关键词。 */
    static Map<String, String> resolve(Context context, String target, long timeoutMs, String siteKey, boolean onlyM3u8) throws Exception {
        return resolve(context, target, timeoutMs, siteKey, onlyM3u8 ? "m3u8" : "", false);
    }

    /** 关键词过滤：空值不限制，# 分隔多个关键词，! 开头为排除项，先排除再匹配。 */
    static Map<String, String> resolve(Context context, String target, long timeoutMs, String siteKey,
            String mediaFilter, boolean useOverlay) throws Exception {
        return resolve(context, target, timeoutMs, siteKey, mediaFilter, useOverlay, null, null, null);
    }

    /**
     * 带「本集请求头」与「规则嗅探条件」的入口（海阔 {@code video://} 的 extra + playerContent 算出的头）。
     *
     * <p>原生那边由 {@code ParseJob.applyPlayerRule} 把 videoRules / videoExcludeRules 交给 WebView，
     * 并把本集 header 一起带进页面请求。网页端以前这两样都没有：UA 固定成桌面 UA、Cookie 只看
     * CookieManager、规则给的包含/排除条件完全不生效，于是同一集手机端能嗅到真地址、网页端嗅不到。
     *
     * @param episodeHeaders 这一集的 UA / Referer / Cookie；页面加载与最终结果头都以它为准
     * @param include        videoRules 编译出的包含正则，null 表示不限制
     * @param exclude        videoExcludeRules 编译出的排除正则，命中的地址判为非视频
     */
    static Map<String, String> resolve(Context context, String target, long timeoutMs, String siteKey,
            String mediaFilter, boolean useOverlay, Map<String, String> episodeHeaders,
            Pattern include, Pattern exclude) throws Exception {
        if (useOverlay && !hasOverlayPermission(context)) throw new IllegalStateException("OVERLAY_PERMISSION_REQUIRED");
        String page = pageUrl(target);
        if (!page.startsWith("http")) throw new IllegalArgumentException("webview 频道地址无效");
        final Map<String, String> extra = episodeHeaders == null
                ? new LinkedHashMap<>() : new LinkedHashMap<>(episodeHeaders);
        final String ua = headerValue(extra, "User-Agent");
        final String finalUa = TextUtils.isEmpty(ua) ? DESKTOP_UA : ua;
        // loadUrl 的附加头不能带 Cookie：这条头 WebView 会忽略，还可能让主请求被判非法。
        // Cookie 一律走 CookieManager，先按本集给的值写进对应域，再加载页面。
        final Map<String, String> loadHeaders = new LinkedHashMap<>();
        CountDownLatch latch = new CountDownLatch(1);
        AtomicReference<String> media = new AtomicReference<>();
        AtomicReference<WebView> viewRef = new AtomicReference<>();
        AtomicReference<OverlayHost> overlayRef = new AtomicReference<>();
        Handler main = new Handler(Looper.getMainLooper());
        main.post(() -> {
            try {
                WebView view = new WebView(context.getApplicationContext());
                viewRef.set(view);
                if (useOverlay) {
                    OverlayHost host = OverlayHost.attach(context, view);
                    overlayRef.set(host);
                }
                WebSettings settings = view.getSettings();
                settings.setJavaScriptEnabled(true);
                settings.setDomStorageEnabled(true);
                settings.setMediaPlaybackRequiresUserGesture(false);
                settings.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
                settings.setUserAgentString(finalUa);
                // 规则给了 Cookie 就先写进 CookieManager：WebView 只在 CookieManager 里取 Cookie，
                // loadUrl 的附加头带不上它。逐条写，整串写进去会被当成一个畸形 cookie。
                String cookie = headerValue(extra, "Cookie");
                if (!TextUtils.isEmpty(cookie)) {
                    int count = 0;
                    for (String pair : cookie.split(";")) {
                        String one = pair == null ? "" : pair.trim();
                        if (one.isEmpty()) continue;
                        try {
                            CookieManager.getInstance().setCookie(page, one);
                            count++;
                        } catch (Throwable ignored) {
                        }
                    }
                    SpiderDebug.log(TAG, "cookie applied page=%s count=%d", shorten(page), count);
                }
                // 嗅探只靠请求拦截和资源时间线，不注入站点扩展脚本，避免白等脚本执行。
                view.setWebViewClient(new WebViewClient() {
                    @Override
                    public WebResourceResponse shouldInterceptRequest(WebView webView, WebResourceRequest request) {
                        String url = request == null || request.getUrl() == null ? "" : request.getUrl().toString();
                        String candidate = acceptCandidate(url, mediaFilter, include, exclude);
                        if (!candidate.isEmpty() && media.compareAndSet(null, candidate)) {
                            SpiderDebug.log(TAG, "captured %s", shorten(candidate));
                            latch.countDown();
                            // 截住媒体本体：页面只需要把地址发出来，不用真的把流灌进 WebView。
                            return new WebResourceResponse("text/plain", "utf-8",
                                    new ByteArrayInputStream(new byte[0]));
                        }
                        return null;
                    }

                    @Override
                    public void onPageFinished(WebView webView, String url) {
                        // 有些页面把播放地址放在脚本变量里、或用 fetch 拉 JSON，请求拦截不一定命中，
                        // 页面加载完再从资源时间线里捞一遍。
                        webView.evaluateJavascript(timelineScript(mediaFilter), value -> {
                                    // 时间线一律把所有候选捞回来，再按同一套规则条件逐条判：
                                    // 只认脚本里的第一条会把规则排除掉的地址当成结果交出去。
                                    for (String one : parseJsArray(value)) {
                                        String candidate = acceptCandidate(one, mediaFilter, include, exclude);
                                        if (candidate.isEmpty()) continue;
                                        if (media.compareAndSet(null, candidate)) {
                                            SpiderDebug.log(TAG, "found in timeline %s", shorten(candidate));
                                            latch.countDown();
                                            return;
                                        }
                                    }
                                });
                    }
                });
                for (Map.Entry<String, String> entry : extra.entrySet()) {
                    String name = entry.getKey() == null ? "" : entry.getKey().trim();
                    String value = entry.getValue() == null ? "" : entry.getValue().trim();
                    if (name.isEmpty() || value.isEmpty()) continue;
                    if (name.equalsIgnoreCase("Cookie")) continue;
                    loadHeaders.put(name, value);
                }
                if (loadHeaders.isEmpty()) view.loadUrl(page);
                else view.loadUrl(page, loadHeaders);
            } catch (Throwable e) {
                SpiderDebug.log(TAG, "webview init failed: %s", e.getMessage());
                latch.countDown();
            }
        });
        boolean done = latch.await(timeoutMs, TimeUnit.MILLISECONDS);
        String mediaUrl = media.get();
        WebView view = viewRef.get();
        if (view != null || overlayRef.get() != null) {
            main.post(() -> {
                OverlayHost host = overlayRef.getAndSet(null);
                try { if (host != null) host.detach(); } catch (Throwable ignored) { }
                if (view != null) {
                    try { view.stopLoading(); } catch (Throwable ignored) { }
                    try { view.destroy(); } catch (Throwable ignored) { }
                }
            });
        }
        if (mediaUrl == null || mediaUrl.isEmpty()) {
            throw new IllegalStateException(done ? "页面里没找到媒体地址" : "解析网页直播超时（" + timeoutMs / 1000 + " 秒）");
        }
        Map<String, String> result = headersFor(page, mediaUrl, extra);
        result.put("__media", mediaUrl);
        return result;
    }

    private static Map<String, String> headersFor(String page, String mediaUrl, Map<String, String> extra) {
        Map<String, String> headers = new LinkedHashMap<>();
        // 规则给的头优先：这一集的 Referer/Cookie/UA 是站点针对它专门算出来的，
        // 缺了直接 403，而 WL 的 Cookie 是页面自己发的、与规则口径可能不一致。
        if (extra != null && !extra.isEmpty()) {
            for (Map.Entry<String, String> entry : extra.entrySet()) {
                String key = entry.getKey() == null ? "" : entry.getKey().trim();
                String value = entry.getValue() == null ? "" : entry.getValue().trim();
                if (key.isEmpty() || value.isEmpty()) continue;
                headers.put(key, value);
            }
        }
        String cookie = null;
        if (!hasHeader(headers, "Cookie")) {
            try { cookie = CookieManager.getInstance().getCookie(mediaUrl); } catch (Throwable ignored) { }
            if (cookie == null || cookie.isEmpty()) {
                try { cookie = CookieManager.getInstance().getCookie(page); } catch (Throwable ignored) { }
            }
            if (cookie != null && !cookie.isEmpty()) headers.put("Cookie", cookie);
        }
        if (!hasHeader(headers, "Referer")) headers.put("Referer", page);
        if (!hasHeader(headers, "User-Agent")) headers.put("User-Agent", DESKTOP_UA);
        // 部分 CDN 会同时校验 Origin/Accept；WebView 原请求带的这几个头一并补上。
        if (!hasHeader(headers, "Origin")) {
            try {
                android.net.Uri uri = android.net.Uri.parse(page);
                String host = uri.getHost();
                if (host != null && !host.isEmpty()) headers.put("Origin", uri.getScheme() + "://" + host);
            } catch (Throwable ignored) { }
        }
        if (!hasHeader(headers, "Accept")) headers.put("Accept", "*/*");
        if (!hasHeader(headers, "Accept-Language")) headers.put("Accept-Language", "zh-CN,zh;q=0.9");
        SpiderDebug.log(TAG, "headers page=%s media=%s keys=%s cookieLen=%s",
                shorten(page), shorten(mediaUrl), headers.keySet(), cookie == null ? 0 : cookie.length());
        return headers;
    }

    private static boolean hasHeader(Map<String, String> headers, String name) {
        for (String key : headers.keySet()) {
            if (key != null && key.equalsIgnoreCase(name)) return true;
        }
        return false;
    }

    private static String headerValue(Map<String, String> headers, String name) {
        if (headers == null || headers.isEmpty() || name == null) return "";
        for (Map.Entry<String, String> entry : headers.entrySet()) {
            if (entry.getKey() == null || entry.getValue() == null) continue;
            if (entry.getKey().trim().equalsIgnoreCase(name)) return entry.getValue().trim();
        }
        return "";
    }

    /**
     * 这条地址能不能当媒体交出去：规则排除 → 规则包含 → 网页端关键词，三层都过才认。
     *
     * <p>顺序对齐原生 {@code CustomWebView.isVideoFormat}：带上 videoRules 时，
     * 「是否视频」由规则说了算，宿主那套扩展名判定不再参与，否则规则明确要的地址会被判非视频。
     */
    private static String acceptCandidate(String url, String mediaFilter, Pattern include, Pattern exclude) {
        if (url == null || url.isEmpty()) return "";
        if (exclude != null && exclude.matcher(url).find()) return "";
        String candidate = mediaCandidate(url);
        if (candidate.isEmpty()) return "";
        if (include != null) return include.matcher(url).find() ? candidate : "";
        return MediaKeywordFilter.matches(candidate, mediaFilter) ? candidate : "";
    }

    /** evaluateJavascript 取回来的是 JSON 字符串字面量，里面才是数组文本，解两层。 */
    private static java.util.List<String> parseJsArray(String value) {
        java.util.List<String> out = new java.util.ArrayList<>();
        if (value == null) return out;
        String text = value.trim();
        if (text.isEmpty() || "null".equals(text) || "[]".equals(text)) return out;
        if (text.startsWith("\"")) {
            try {
                text = com.google.gson.JsonParser.parseString(text).getAsString();
            } catch (Throwable e) {
                return out;
            }
        }
        try {
            com.google.gson.JsonArray array = com.google.gson.JsonParser.parseString(text).getAsJsonArray();
            for (int i = 0; i < array.size(); i++) {
                String one = array.get(i).getAsString();
                if (one != null && !one.isEmpty()) out.add(one);
            }
        } catch (Throwable ignored) {
        }
        return out;
    }

    private static String mediaCandidate(String url) {
        if (url == null || url.isEmpty()) return "";
        try {
            android.net.Uri uri = android.net.Uri.parse(url);
            String path = uri.getPath() == null ? "" : uri.getPath().toLowerCase(Locale.ROOT);
            if (path.endsWith(".m3u8") || path.endsWith(".flv") || path.endsWith(".mp4")
                    || path.endsWith(".ts") || path.endsWith(".m4s")) return url;
            String embedded = embeddedMedia(url);
            if (!embedded.isEmpty()) return embedded;
        } catch (Throwable ignored) {
        }
        return "";
    }

    /** 参数里塞着 streamUrl=... 的页面（CCTV 的统计请求就是这样带出真实地址的）。 */
    private static String embeddedMedia(String url) {
        try {
            String query = android.net.Uri.parse(url).getQuery();
            if (query == null) return "";
            String decoded = android.net.Uri.decode(query);
            int at = decoded.indexOf("streamUrl=");
            if (at < 0) return "";
            String value = decoded.substring(at + "streamUrl=".length());
            int end = value.indexOf('&');
            if (end >= 0) value = value.substring(0, end);
            value = android.net.Uri.decode(value);
            String lower = value.toLowerCase(Locale.ROOT);
            String path = android.net.Uri.parse(value).getPath();
            path = path == null ? "" : path.toLowerCase(Locale.ROOT);
            if (lower.startsWith("http") && (path.endsWith(".m3u8") || path.endsWith(".flv")
                    || path.endsWith(".mp4") || path.endsWith(".ts"))) return value;
        } catch (Throwable ignored) {
        }
        return "";
    }

    private static String shorten(String url) {
        return url.length() <= 80 ? url : url.substring(0, 80) + "…";
    }

    /**
     * 资源时间线里捞媒体地址：一次交回全部候选（JSON 数组），由 Java 侧按同一套规则挑。
     * 只交第一条会让「规则排除掉的那条」占住结果位，规则给 include 时尤其明显。
     */
    private static String timelineScript(String mediaFilter) {
        String filter = new com.google.gson.JsonPrimitive(MediaKeywordFilter.normalize(mediaFilter)).toString();
        return "(function(){var r=performance.getEntriesByType('resource')||[];var f=" + filter + ";"
                + "var parts=f?f.split('#').map(function(x){return x.trim().toLowerCase()}).filter(Boolean):[];"
                + "var u=r.map(function(e){return e.name}).filter(function(n){"
                + "if(!/\\.(m3u8|flv|mp4|ts)(\\?|$)/i.test(n))return false;"
                + "if(!parts.length)return true;var l=n.toLowerCase(),i,p,x,has=false;"
                + "for(i=0;i<parts.length;i++){p=parts[i];if(p.charAt(0)==='!'){x=p.slice(1).trim();if(x&&l.indexOf(x)>=0)return false;}}"
                + "for(i=0;i<parts.length;i++){p=parts[i];if(p.charAt(0)==='!')continue;has=true;if(l.indexOf(p)>=0)return true;}"
                + "return !has;});return JSON.stringify(u)})()";
    }

    static boolean hasOverlayPermission(Context context) {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(context);
    }

    /** 1px 可见的悬浮窗宿主；WebView 内部仍按真实屏幕尺寸 layout。 */
    private static final class OverlayHost {
        private final WindowManager manager;
        private final FrameLayout root;

        private OverlayHost(WindowManager manager, FrameLayout root) {
            this.manager = manager;
            this.root = root;
        }

        static OverlayHost attach(Context context, WebView view) {
            Context app = context.getApplicationContext();
            android.util.DisplayMetrics dm = app.getResources().getDisplayMetrics();
            int width = Math.max(720, dm.widthPixels > 0 ? dm.widthPixels : 720);
            int height = Math.max(960, dm.heightPixels > 0 ? dm.heightPixels : 960);
            FrameLayout root = new FrameLayout(app);
            root.addView(view, new FrameLayout.LayoutParams(width, height));
            WindowManager manager = (WindowManager) app.getSystemService(Context.WINDOW_SERVICE);
            if (manager == null) throw new IllegalStateException("OVERLAY_WINDOW_MANAGER_MISSING");
            WindowManager.LayoutParams params = new WindowManager.LayoutParams(
                    1, 1,
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                            ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                            : WindowManager.LayoutParams.TYPE_PHONE,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                            | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    PixelFormat.TRANSLUCENT);
            params.gravity = Gravity.TOP | Gravity.START;
            params.x = 0;
            params.y = 0;
            manager.addView(root, params);
            try {
                int wSpec = android.view.View.MeasureSpec.makeMeasureSpec(width, android.view.View.MeasureSpec.EXACTLY);
                int hSpec = android.view.View.MeasureSpec.makeMeasureSpec(height, android.view.View.MeasureSpec.EXACTLY);
                view.measure(wSpec, hSpec);
                view.layout(0, 0, width, height);
            } catch (Throwable ignored) {
            }
            return new OverlayHost(manager, root);
        }

        void detach() {
            try { manager.removeView(root); } catch (Throwable ignored) { }
        }
    }
}
