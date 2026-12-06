package com.fongmi.android.tv.server.webplayer;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.webkit.CookieManager;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import com.github.catvod.crawler.SpiderDebug;

import java.io.ByteArrayInputStream;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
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
    private static final Pattern MEDIA = Pattern.compile(
            "https?://[^\\s\"']+\\.(?:m3u8|flv|mp4|ts)(?:\\?[^\\s\"']*)?", Pattern.CASE_INSENSITIVE);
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
        String page = pageUrl(target);
        if (!page.startsWith("http")) throw new IllegalArgumentException("webview 频道地址无效");
        CountDownLatch latch = new CountDownLatch(1);
        AtomicReference<String> media = new AtomicReference<>();
        AtomicReference<WebView> viewRef = new AtomicReference<>();
        Handler main = new Handler(Looper.getMainLooper());
        main.post(() -> {
            try {
                WebView view = new WebView(context.getApplicationContext());
                viewRef.set(view);
                WebSettings settings = view.getSettings();
                settings.setJavaScriptEnabled(true);
                settings.setDomStorageEnabled(true);
                settings.setMediaPlaybackRequiresUserGesture(false);
                settings.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
                settings.setUserAgentString(DESKTOP_UA);
                view.setWebViewClient(new WebViewClient() {
                    @Override
                    public WebResourceResponse shouldInterceptRequest(WebView webView, WebResourceRequest request) {
                        String url = request == null || request.getUrl() == null ? "" : request.getUrl().toString();
                        String candidate = mediaCandidate(url);
                        if (!candidate.isEmpty() && media.compareAndSet(null, candidate)) {
                            url = candidate;
                            SpiderDebug.log(TAG, "captured %s", shorten(url));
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
                        webView.evaluateJavascript(
                                "(function(){var r=performance.getEntriesByType('resource')||[];"
                                        + "var u=r.map(function(e){return e.name}).filter(function(n){"
                                        + "return /\\.(m3u8|flv|mp4|ts)(\\?|$)/i.test(n)});"
                                        + "return u.length?u[0]:''})()",
                                value -> {
                                    String found = unquote(value);
                                    if (!found.isEmpty() && media.compareAndSet(null, found)) {
                                        SpiderDebug.log(TAG, "found in timeline %s", shorten(found));
                                        latch.countDown();
                                    }
                                });
                    }
                });
                view.loadUrl(page);
            } catch (Throwable e) {
                SpiderDebug.log(TAG, "webview init failed: %s", e.getMessage());
                latch.countDown();
            }
        });
        boolean done = latch.await(timeoutMs, TimeUnit.MILLISECONDS);
        String mediaUrl = media.get();
        WebView view = viewRef.get();
        if (view != null) {
            main.post(() -> {
                try { view.stopLoading(); } catch (Throwable ignored) { }
                try { view.destroy(); } catch (Throwable ignored) { }
            });
        }
        if (mediaUrl == null || mediaUrl.isEmpty()) {
            throw new IllegalStateException(done ? "页面里没找到媒体地址" : "解析网页直播超时（" + timeoutMs / 1000 + " 秒）");
        }
        Map<String, String> result = headersFor(page, mediaUrl);
        result.put("__media", mediaUrl);
        return result;
    }

    private static Map<String, String> headersFor(String page, String mediaUrl) {
        Map<String, String> headers = new LinkedHashMap<>();
        String cookie = null;
        try { cookie = CookieManager.getInstance().getCookie(mediaUrl); } catch (Throwable ignored) { }
        if (cookie == null || cookie.isEmpty()) {
            try { cookie = CookieManager.getInstance().getCookie(page); } catch (Throwable ignored) { }
        }
        if (cookie != null && !cookie.isEmpty()) headers.put("Cookie", cookie);
        headers.put("Referer", page);
        headers.put("User-Agent", DESKTOP_UA);
        // 部分 CDN 会同时校验 Origin/Accept；WebView 原请求带的这几个头一并补上。
        try {
            android.net.Uri uri = android.net.Uri.parse(page);
            String host = uri.getHost();
            if (host != null && !host.isEmpty()) headers.put("Origin", uri.getScheme() + "://" + host);
        } catch (Throwable ignored) { }
        headers.put("Accept", "*/*");
        headers.put("Accept-Language", "zh-CN,zh;q=0.9");
        SpiderDebug.log(TAG, "headers page=%s media=%s keys=%s cookieLen=%s",
                shorten(page), shorten(mediaUrl), headers.keySet(), cookie == null ? 0 : cookie.length());
        return headers;
    }

    /**
     * 从一次页面请求里取真正的媒体地址。
     *
     * <p>不能只看整条 URL 里有没有 .m3u8：CCTV 会先发一条播放统计
     * {@code p.data.cctv.com/play.1.3?...gokey=...streamUrl%3D...index.m3u8...}，
     * 媒体地址是参数值而不是请求路径，整串匹配会把统计接口当成直播源截走。
     * 这里只看路径后缀；路径不是媒体时，再从查询参数里的 streamUrl 取真实地址。
     */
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

    private static String unquote(String value) {
        if (value == null || value.equals("null") || value.isEmpty()) return "";
        String text = value;
        if (text.startsWith("\"") && text.endsWith("\"") && text.length() > 2) text = text.substring(1, text.length() - 1);
        Matcher matcher = MEDIA.matcher(text.replace("\\u0026", "&").replace("\\/", "/"));
        return matcher.find() ? matcher.group(0) : "";
    }

    private static String shorten(String url) {
        return url.length() <= 80 ? url : url.substring(0, 80) + "…";
    }
}
