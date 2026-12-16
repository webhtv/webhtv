package com.fongmi.android.tv.web;

import android.annotation.SuppressLint;
import android.content.Context;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.ConsoleMessage;
import android.webkit.WebChromeClient;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.bean.Site;
import com.fongmi.android.tv.setting.Setting;
import com.fongmi.android.tv.web.ext.WebHomeExtension;
import com.fongmi.android.tv.web.ext.WebHomeExtensionRegistry;
import com.github.catvod.crawler.SpiderDebug;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 不依赖 Activity 的 WebHome 抓页器。
 *
 * <p>网播服务是前台 Service，手机端切到后台、App 没有任何 Activity 时仍然要能生成
 * WebHome 临时页。这里用 Application Context 创建一个不挂到窗口上的 WebView：
 * 它仍然需要主线程 Looper，但不再要求 {@code activity.addContentView()}，也不碰
 * App 的页面生命周期。页面加载完成后注入配置的扩展脚本，等 DOM 稳定再抓 outerHTML。
 *
 * <p>这是服务端临时页的专用路径；App 内正常打开 WebHome 仍走 HomeWebController，
 * 保留完整 SDK、点击、播放和扩展生命周期。
 */
public final class WebHomeHeadlessCapture {

    private static final String TAG = "webhome-headless";
    private static final long PAGE_TIMEOUT_MS = 25_000L;
    private static final long EXTENSION_TIMEOUT_MS = 6_000L;
    private static final long IDLE_AFTER_LOAD_MS = 900L;
    private static final long IDLE_AFTER_EXTENSIONS_MS = 700L;
    private static final long SCROLL_IDLE_MS = 1_200L;
    private static final int VIRTUAL_WIDTH = 1080;
    private static final int VIRTUAL_HEIGHT = 1920;
    /** 部分站点广告请求永不结束，onPageFinished 一直不来；到点先抓一次可用 DOM。 */
    private static final long FALLBACK_CAPTURE_MS = 8_000L;

    private WebHomeHeadlessCapture() {
    }

    public static WebHomeHiddenResolver.Page capture(Site site) {
        return capture(site, site == null ? null : site.getHomePage());
    }

    public static WebHomeHiddenResolver.Page capture(Site site, String targetUrl) {
        return captureInternal(site, targetUrl, 0);
    }

    private static WebHomeHiddenResolver.Page captureInternal(Site site, String targetUrl, int depth) {
        if (site == null || !site.hasHomePage()) {
            SpiderDebug.log(TAG, "capture skip site=%s", site == null ? "" : site.getKey());
            return null;
        }
        // 本方法会阻塞等待主线程加载/抓 DOM；绝不能在主线程调用，否则 WebView 回调永远等不到。
        if (Looper.myLooper() == Looper.getMainLooper()) {
            SpiderDebug.log(TAG, "capture rejected on main thread site=%s", site.getKey());
            return null;
        }
        final String pageUrl = TextUtils.isEmpty(targetUrl) ? site.getHomePage() : targetUrl;
        // prepare 可能访问网络，必须在调用线程先完成；放到主线程 await 会卡住页面加载回调。
        try {
            if (Setting.isWebHomeExtension()) {
                CountDownLatch prepared = new CountDownLatch(1);
                WebHomeExtensionRegistry.get().prepare(site, prepared::countDown);
                if (!prepared.await(EXTENSION_TIMEOUT_MS, TimeUnit.MILLISECONDS)) {
                    SpiderDebug.log(TAG, "extension prepare timeout site=%s", site.getKey());
                }
            }
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "extension prepare failed site=%s error=%s", site.getKey(), e.toString());
        }
        CountDownLatch done = new CountDownLatch(1);
        AtomicBoolean settled = new AtomicBoolean(false);
        AtomicBoolean destroyed = new AtomicBoolean(false);
        CaptureResult result = new CaptureResult();
        Handler handler = new Handler(Looper.getMainLooper());

        App.post(() -> {
            WebView webView = null;
            try {
                Context context = App.get();
                if (context == null) throw new IllegalStateException("no application context");
                // 与 WebPageLiveResolver 保持一致：Application Context 创建不挂窗口的 WebView 已被现网直播解析验证可用。
                webView = new WebView(context.getApplicationContext());
                // 不挂窗口时默认宽高可能为 0，部分站点会据此跳过首屏渲染；先 measure + layout 一个手机竖屏尺寸。
                try {
                    int widthSpec = android.view.View.MeasureSpec.makeMeasureSpec(VIRTUAL_WIDTH, android.view.View.MeasureSpec.EXACTLY);
                    int heightSpec = android.view.View.MeasureSpec.makeMeasureSpec(VIRTUAL_HEIGHT, android.view.View.MeasureSpec.EXACTLY);
                    webView.measure(widthSpec, heightSpec);
                    webView.layout(0, 0, VIRTUAL_WIDTH, VIRTUAL_HEIGHT);
                } catch (Throwable e) {
                    SpiderDebug.log(TAG, "viewport layout failed: %s", e.getMessage());
                }
                configure(webView, site, pageUrl, handler, done, settled, destroyed, result);
                SpiderDebug.log(TAG, "load site=%s url=%s", site.getKey(), safeUrl(pageUrl));
                if (site.getHeader() == null || site.getHeader().isEmpty()) {
                    webView.loadUrl(pageUrl);
                } else {
                    webView.loadUrl(pageUrl, site.getHeader());
                }
            } catch (Throwable e) {
                SpiderDebug.log(TAG, "create failed site=%s error=%s", site.getKey(), e.toString());
                result.fail(e);
                destroy(webView, destroyed);
                done.countDown();
            }
        });

        try {
            if (!done.await(PAGE_TIMEOUT_MS + 2_000L, TimeUnit.MILLISECONDS)) {
                SpiderDebug.log(TAG, "timeout site=%s", site.getKey());
                result.fail(new IllegalStateException("capture timeout"));
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            result.fail(e);
        }
        if (result.html.isEmpty()) return null;
        WebHomeHiddenResolver.Page page = new WebHomeHiddenResolver.Page(
                result.html, TextUtils.isEmpty(result.url) ? pageUrl : result.url);
        if (depth < 2) {
            String next = WebHomeLanding.nextPage(page.html, page.url);
            if (!TextUtils.isEmpty(next) && !next.equals(page.url)) {
                SpiderDebug.log(TAG, "landing resolved site=%s from=%s to=%s",
                        site.getKey(), safeUrl(page.url), safeUrl(next));
                WebHomeHiddenResolver.Page resolved = captureInternal(site, next, depth + 1);
                if (resolved != null) return resolved;
            }
        }
        return page;
    }

    @SuppressLint("SetJavaScriptEnabled")
    private static void configure(WebView webView, Site site, String pageUrl, Handler handler,
            CountDownLatch done, AtomicBoolean settled, AtomicBoolean destroyed,
            CaptureResult result) {
        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setDatabaseEnabled(true);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE);
        settings.setLoadWithOverviewMode(true);
        settings.setUseWideViewPort(true);
        String ua = header(site.getHeader(), "User-Agent");
        if (!TextUtils.isEmpty(ua)) settings.setUserAgentString(ua);

        WebHomeAdBlocker blocker = WebHomeAdBlocker.get();
        blocker.setSiteHost(hostOf(pageUrl));
        java.util.concurrent.atomic.AtomicInteger pageVersion = new java.util.concurrent.atomic.AtomicInteger();
        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onConsoleMessage(ConsoleMessage message) {
                if (message == null) return false;
                SpiderDebug.log(TAG, "console level=%s line=%s source=%s msg=%s",
                        message.messageLevel(), message.lineNumber(), safeUrl(message.sourceId()), safeText(message.message()));
                return true;
            }

            @Override
            public boolean onCreateWindow(WebView view, boolean isDialog, boolean isUserGesture, android.os.Message resultMsg) {
                return false;
            }
        });
        webView.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                return shouldBlock(view, request == null ? null : request.getUrl().toString());
            }

            @SuppressWarnings("deprecation")
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, String url) {
                return shouldBlock(view, url);
            }

            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                try {
                    WebResourceResponse blocked = blocker.intercept(request);
                    return blocked != null ? blocked : super.shouldInterceptRequest(view, request);
                } catch (Throwable e) {
                    SpiderDebug.log(TAG, "intercept failed url=%s error=%s", safeUrl(request == null ? "" : request.getUrl().toString()), e.getMessage());
                    return super.shouldInterceptRequest(view, request);
                }
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                // 初始 about:blank 也会回调；不能把它当成真实页面。
                if (TextUtils.isEmpty(url) || !url.startsWith("http")) return;
                // 页面可能 302、meta refresh 或 JS 跳到真正主页；每次 finish 都递增版本，旧页面延迟任务自动作废。
                int version = pageVersion.incrementAndGet();
                settled.set(true);
                SpiderDebug.log(TAG, "finished site=%s url=%s version=%s", site.getKey(), safeUrl(url), version);
                handler.postDelayed(() -> injectExtensions(webView, site, handler, done, destroyed, result, pageVersion, version), IDLE_AFTER_LOAD_MS);
            }

            @SuppressWarnings("deprecation")
            @Override
            public void onReceivedError(WebView view, int errorCode, String description, String failingUrl) {
                SpiderDebug.log(TAG, "page error site=%s code=%s url=%s desc=%s",
                        site.getKey(), errorCode, safeUrl(failingUrl), description);
                // 子资源失败也会走到这里；只要主页面还能 finish，就继续抓 DOM，
                // 只有超时才判失败，避免广告/统计资源失败把整页误判为不可用。
            }
        });

        // 不依赖 onPageFinished：广告站会一直有请求，页面可能永远不“加载完成”。
        // 先给页面 8 秒，有 DOM 就按当前版本抓，之后 onPageFinished 再抓到完整页也不会丢。
        handler.postDelayed(() -> {
            if (done.getCount() > 0) {
                int version = pageVersion.get();
                SpiderDebug.log(TAG, "fallback capture site=%s version=%s url=%s",
                        site.getKey(), version, safeUrl(webView == null ? pageUrl : webView.getUrl()));
                injectExtensions(webView, site, handler, done, destroyed, result, pageVersion, version);
            }
        }, FALLBACK_CAPTURE_MS);
        handler.postDelayed(() -> {
            if (done.getCount() > 0) {
                SpiderDebug.log(TAG, "hard timeout site=%s settled=%s url=%s",
                        site.getKey(), settled.get(), safeUrl(pageUrl));
                result.fail(new IllegalStateException("capture timeout"));
                destroy(webView, destroyed);
                done.countDown();
            }
        }, PAGE_TIMEOUT_MS + IDLE_AFTER_LOAD_MS + IDLE_AFTER_EXTENSIONS_MS);
    }

    private static void injectExtensions(WebView webView, Site site, Handler handler,
            CountDownLatch done, AtomicBoolean destroyed, CaptureResult result,
            java.util.concurrent.atomic.AtomicInteger pageVersion, int version) {
        if (destroyed.get() || version != pageVersion.get()) return;
        try {
            WebHomeExtensionRegistry registry = WebHomeExtensionRegistry.get();
            // 即使扩展没准备好，也要注入最小 fm 空实现，避免广告脚本访问 window.fm 时报错。
            webView.evaluateJavascript(fmNoopScript(site), null);
            List<WebHomeExtension> extensions = registry.get(site.getKey());
            int injected = 0;
            for (WebHomeExtension extension : extensions) {
                if (extension == null || !registry.isExtensionEnabled(extension)) continue;
                String script = extension.script(site.getKey());
                if (TextUtils.isEmpty(script)) continue;
                SpiderDebug.log(TAG, "inject extension site=%s id=%s runAt=%s",
                        site.getKey(), extension.getId(), extension.getRunAt());
                webView.evaluateJavascript(script, null);
                injected++;
            }
            if (injected == 0) {
                // 没有需要注入的业务脚本就不空等扩展执行窗口，直接滚动抓 DOM。
                scrollThenCapture(webView, site, handler, done, destroyed, result, pageVersion, version);
                return;
            }
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "inject extensions failed site=%s error=%s", site.getKey(), e.toString());
        }
        handler.postDelayed(() -> scrollThenCapture(webView, site, handler, done, destroyed, result, pageVersion, version), IDLE_AFTER_EXTENSIONS_MS);
    }

    /** 懒加载图片只有进入视口才会赋值；先滚到底触发一轮，再抓 DOM。 */
    private static void scrollThenCapture(WebView webView, Site site, Handler handler,
            CountDownLatch done, AtomicBoolean destroyed, CaptureResult result,
            java.util.concurrent.atomic.AtomicInteger pageVersion, int version) {
        if (destroyed.get() || version != pageVersion.get()) return;
        webView.evaluateJavascript(scrollScript(), null);
        handler.postDelayed(() -> captureHtml(webView, site, done, destroyed, result, pageVersion, version), SCROLL_IDLE_MS);
    }

    private static void captureHtml(WebView webView, Site site, CountDownLatch done,
            AtomicBoolean destroyed, CaptureResult result,
            java.util.concurrent.atomic.AtomicInteger pageVersion, int version) {
        if (destroyed.get() || version != pageVersion.get()) return;
        // 注意：这里必须保留原始 URL 给临时页做 <base>，不能把脱敏/截断后的 safeUrl 当 base。
        String current = webView.getUrl();
        webView.evaluateJavascript(outerHtmlScript(),
                value -> {
                    try {
                        if (destroyed.get() || version != pageVersion.get()) return;
                        String html = value == null || "null".equals(value) ? "" : value;
                        if (html.length() >= 2 && html.startsWith("\"") && html.endsWith("\"")) {
                            html = new com.google.gson.Gson().fromJson(html, String.class);
                        }
                        if (TextUtils.isEmpty(html)) {
                            result.fail(new IllegalStateException("empty html"));
                        } else {
                            result.html = html;
                            result.url = TextUtils.isEmpty(current) ? site.getHomePage() : current;
                            SpiderDebug.log(TAG, "capture ok site=%s bytes=%s url=%s",
                                    site.getKey(), html.length(), safeUrl(result.url));
                        }
                    } catch (Throwable e) {
                        result.fail(e);
                    } finally {
                        destroy(webView, destroyed);
                        done.countDown();
                    }
                });
    }

    static String scrollScript() {
        return "(function(){try{var h=Math.max(document.body?document.body.scrollHeight:0,"
                + "document.documentElement?document.documentElement.scrollHeight:0);"
                + "window.scrollTo(0,h);}catch(e){}})()";
    }

    /** 把站点懒加载属性还原成真实 src/background，避免临时页缺少站点 JS 时整页占位图。 */
    static String outerHtmlScript() {
        return "(function(){try{"
                + "var nodes=document.querySelectorAll('[data-original],[data-src],[data-lazy-src],[data-bg]');"
                + "for(var i=0;i<nodes.length;i++){var el=nodes[i];"
                + "var u=el.getAttribute('data-original')||el.getAttribute('data-src')||"
                + "el.getAttribute('data-lazy-src')||el.getAttribute('data-bg')||'';"
                + "if(!u)continue;"
                + "if(el.tagName==='IMG'){el.setAttribute('src',u);el.setAttribute('loading','eager');}"
                + "else if(el.tagName==='A'||el.tagName==='DIV'||el.tagName==='LI'||el.tagName==='SPAN'){"
                + "el.style.backgroundImage='url(\"'+u.replace(/\"/g,'%22')+'\")';"
                + "el.style.backgroundSize='cover';el.style.backgroundPosition='50% 50%';"
                + "el.style.backgroundRepeat='no-repeat';}}"
                + "var imgs=document.images||[];for(var j=0;j<imgs.length;j++){imgs[j].setAttribute('loading','eager');}"
                + "return document.documentElement?document.documentElement.outerHTML:'';"
                + "}catch(e){return '';}})()";
    }

    private static boolean shouldBlock(WebView view, String target) {
        if (TextUtils.isEmpty(target)) return false;
        try {
            String page = view == null ? "" : view.getUrl();
            boolean blocked = WebHomeAdBlocker.get().shouldBlockNavigation(page, target);
            if (blocked) SpiderDebug.log(TAG, "blocked navigation url=%s", safeUrl(target));
            return blocked;
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "navigation check failed url=%s error=%s", safeUrl(target), e.getMessage());
            return false;
        }
    }

    private static String fmNoopScript(Site site) {
        String key = jsString(site.getKey());
        return "(function(){if(window.fm){window.fongmi=window.fm;return;}" +
                "var noop=function(){return Promise.resolve({});};" +
                "window.fm={ext:{log:function(){},toast:function(){}}," +
                "cache:{get:noop,set:noop,del:noop},theme:{info:noop}," +
                "site:{info:function(){return Promise.resolve({key:" + key + ",name:" + key +
                ",homePage:location.href});}},ui:{getViewport:function(){return Promise.resolve({width:innerWidth,height:innerHeight,top:0,left:0,scale:1});}}};" +
                "window.fongmi=window.fm;" +
                "})();";
    }

    private static String header(Map<String, String> headers, String name) {
        if (headers == null) return "";
        for (Map.Entry<String, String> entry : headers.entrySet()) {
            if (entry.getKey() != null && entry.getKey().equalsIgnoreCase(name)) return entry.getValue();
        }
        return "";
    }

    private static String hostOf(String url) {
        try {
            return Uri.parse(url).getHost();
        } catch (Throwable e) {
            return "";
        }
    }

    private static void destroy(WebView webView, AtomicBoolean destroyed) {
        if (webView == null) return;
        if (destroyed.getAndSet(true)) return;
        App.post(() -> {
            try {
                webView.stopLoading();
                webView.loadUrl("about:blank");
                webView.destroy();
            } catch (Throwable e) {
                SpiderDebug.log(TAG, "destroy failed: %s", e.getMessage());
            }
        });
    }

    private static String safeUrl(String url) {
        if (TextUtils.isEmpty(url)) return "";
        String clean = url.replaceAll("(?i)(\\b(?:k|token|session|auth)=\\S+)", "$1***")
                .replaceAll("(?i)([?&](?:k|token|session|auth)=)[^&]*", "$1***");
        return clean.substring(0, Math.min(clean.length(), 160));
    }

    private static String safeText(String value) {
        if (value == null) return "";
        String text = value.replace('\r', ' ').replace('\n', ' ');
        return text.substring(0, Math.min(text.length(), 300));
    }

    private static String jsString(String value) {
        String text = value == null ? "" : value;
        return "\"" + text.replace("\\", "\\\\").replace("\"", "\\\"").replace("\r", "\\r").replace("\n", "\\n") + "\"";
    }

    private static final class CaptureResult {
        volatile String html = "";
        volatile String url = "";

        void fail(Throwable error) {
            SpiderDebug.log(TAG, "capture failed: %s", error == null ? "unknown" : error.toString());
        }
    }
}
