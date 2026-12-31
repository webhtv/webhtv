package com.fongmi.android.tv.plugin.hiker;

import android.annotation.SuppressLint;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import com.fongmi.android.tv.App;
import com.github.catvod.crawler.SpiderDebug;

import java.io.ByteArrayInputStream;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 海阔 {@code fetchCodeByWebView} / {@code executeWebRule} 的无窗口 WebView 实现。
 *
 * <p>与 {@code WebHomeHeadlessCapture} 同思路（Application Context 建不挂窗口的 WebView，
 * 主线程跑、调用线程阻塞等待），区别是本类要按海阔的选项工作：自定义 header、blockRules
 * 拦截、以及「反复执行 JS 直到返回非空」的 executeWebRule 语义。
 */
final class HikerWebCapture {

    private static final String TAG = "hiker-web";
    private static final int VIRTUAL_WIDTH = 1080;
    private static final int VIRTUAL_HEIGHT = 1920;
    /** 页面里补上的海阔宿主函数：_getUrls 取「这一趟加载里出现过的媒体地址」，fy_bridge_app.log 收日志。 */
    private static final String SESSION_HELPERS =
            "window._getUrls=function(){try{return JSON.parse(window.HikerSniff.urls());}catch(e){return [];}};"
                    + "window.fy_bridge_app=window.fy_bridge_app||{log:function(m){try{window.HikerSniff.log(String(m));}catch(e){}}};";
    /** 算「媒体地址」的口径：网页播放器的音频/视频流，不认图片脚本这些。 */
    private static final String MEDIA_PATTERN = "(?i).*\\.(m4a|mp4|m3u8|mp3|flv|ts|aac|webm)(\\?.*)?$";
    private static final String HTML_SCRIPT =
            "(function(){var d=document.documentElement;return d?d.outerHTML:'';})()";

    private HikerWebCapture() {
    }

    static String html(String url, Map<String, String> headers, List<String> blockRules, long timeoutMs, String checkJs) {
        Session session = new Session(url, headers, blockRules, timeoutMs);
        try {
            if (!session.open()) return "";
            if (!TextUtils.isEmpty(checkJs)) {
                String checked = session.eval(checkJs);
                // 手册：checkJs 返回空就表示还没就绪，继续等到超时
                long deadline = System.currentTimeMillis() + Math.max(1000L, timeoutMs);
                while (TextUtils.isEmpty(checked) && System.currentTimeMillis() < deadline) {
                    sleep(250L);
                    checked = session.eval(checkJs);
                }
                if (TextUtils.isEmpty(checked)) {
                    SpiderDebug.log(TAG, "checkJs 超时，放弃取源码 url=%s", safe(url));
                    return "";
                }
            }
            return session.eval(HTML_SCRIPT);
        } finally {
            session.close();
        }
    }

    static String eval(String url, Map<String, String> headers, List<String> blockRules, long timeoutMs, String js, long intervalMs) {
        Session session = new Session(url, headers, blockRules, timeoutMs);
        try {
            if (!session.open()) return "";
            long interval = intervalMs > 0 ? intervalMs : 250L;
            long deadline = System.currentTimeMillis() + Math.max(1000L, timeoutMs);
            while (System.currentTimeMillis() < deadline) {
                String value = session.eval(js);
                if (!TextUtils.isEmpty(value)) return value;
                sleep(interval);
            }
            SpiderDebug.log(TAG, "executeWebRule 超时 url=%s", safe(url));
            return "";
        } finally {
            session.close();
        }
    }

    /**
     * 海阔的 {@code x5Rule://地址@脚本}：在内置 WebView 里打开页面，把脚本跑在该页上下文，
     * 脚本用 {@code _getUrls()} 从「网页这一趟加载里出现过的媒体地址」里挑一个交回来。
     *
     * <p>规则里长这样（蜻蜓FM）：{@code x5Rule:///programs/123@(() => { var urls = _getUrls();
     * … return urls[i].replace('?skipl=1','') + '#isMusic=true#' })()}。
     * 页面本身没有可直接播放的地址，地址是网页播放器加载音频时才出现的，
     * 所以必须一边加载一边把媒体请求记下来，再交给脚本挑。
     *
     * <p>{@code blockRules} 仍然生效：规则自己写了 {@code qtfm.*.m4a} 这种「别让它自己播」的规则，
     * 拦截的是响应体，记地址这一步照做——被拦下的地址正是脚本要挑的那个。
     */
    static String evalWithSniff(String url, Map<String, String> headers, List<String> blockRules, long timeoutMs, String js) {
        if (TextUtils.isEmpty(js)) return "";
        Session session = new Session(url, headers, blockRules, timeoutMs);
        try {
            if (!session.open()) return "";
            // _getUrls / fy_bridge_app 是海阔 X5 页面里的宿主函数，规则脚本直接调；
            // 少了它们脚本第一句就抛错，返回空，界面只剩一句「没有可播放的地址」。
            session.evalRaw(SESSION_HELPERS);
            long deadline = System.currentTimeMillis() + Math.max(2000L, timeoutMs);
            while (System.currentTimeMillis() < deadline) {
                String value = pickUrl(session.eval(js));
                if (!TextUtils.isEmpty(value)) return value;
                sleep(250L);
            }
            SpiderDebug.log(TAG, "x5Rule 超时 url=%s 抓到媒体地址 %d 条", safe(url), session.sniffed.size());
            return "";
        } finally {
            session.close();
        }
    }

    /**
     * 脚本的返回值可能是一条地址，也可能是一组地址（{@code _getUrls()} 原样返回）。
     * 取第一条 http 地址；不是地址就当没取到，继续等页面加载出播放器。
     */
    private static String pickUrl(String value) {
        if (TextUtils.isEmpty(value)) return "";
        String text = value.trim();
        if (text.startsWith("[")) {
            try {
                org.json.JSONArray array = new org.json.JSONArray(text);
                for (int i = 0; i < array.length(); i++) {
                    String item = pickUrl(array.optString(i, ""));
                    if (!TextUtils.isEmpty(item)) return item;
                }
            } catch (Throwable ignored) {
            }
            return "";
        }
        return text.startsWith("http") ? text : "";
    }

    private static String safe(String url) {
        return url == null ? "" : (url.length() > 120 ? url.substring(0, 120) : url);
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** 一次页面会话：建 WebView、加载、执行 JS、销毁。 */
    private static final class Session {

        private final String url;
        private final Map<String, String> headers;
        private final List<String> blockRules;
        private final long timeoutMs;
        private final Handler handler = new Handler(Looper.getMainLooper());
        private final CountDownLatch loaded = new CountDownLatch(1);
        private final AtomicBoolean closed = new AtomicBoolean(false);
        /** 这一趟加载里出现过的媒体地址（x5Rule 的脚本从里面挑）。 */
        final java.util.List<String> sniffed = java.util.Collections.synchronizedList(new java.util.ArrayList<>());
        private WebView webView;

        Session(String url, Map<String, String> headers, List<String> blockRules, long timeoutMs) {
            this.url = url;
            this.headers = headers;
            this.blockRules = blockRules;
            this.timeoutMs = timeoutMs > 0 ? timeoutMs : 30000L;
        }

        boolean open() {
            if (Looper.myLooper() == Looper.getMainLooper()) {
                SpiderDebug.log(TAG, "拒绝在主线程加载 url=%s", safe(url));
                return false;
            }
            App.post(() -> {
                try {
                    Context context = App.get();
                    if (context == null) throw new IllegalStateException("no application context");
                    webView = new WebView(context.getApplicationContext());
                    webView.measure(android.view.View.MeasureSpec.makeMeasureSpec(VIRTUAL_WIDTH, android.view.View.MeasureSpec.EXACTLY),
                            android.view.View.MeasureSpec.makeMeasureSpec(VIRTUAL_HEIGHT, android.view.View.MeasureSpec.EXACTLY));
                    webView.layout(0, 0, VIRTUAL_WIDTH, VIRTUAL_HEIGHT);
                    configure(webView);
                    if (headers == null || headers.isEmpty()) webView.loadUrl(url);
                    else webView.loadUrl(url, headers);
                    SpiderDebug.log(TAG, "load url=%s headers=%d blocks=%d", safe(url),
                            headers == null ? 0 : headers.size(), blockRules == null ? 0 : blockRules.size());
                } catch (Throwable e) {
                    SpiderDebug.log(TAG, "create failed url=%s error=%s", safe(url), e.toString());
                    loaded.countDown();
                }
            });
            try {
                if (!loaded.await(timeoutMs, TimeUnit.MILLISECONDS)) {
                    SpiderDebug.log(TAG, "加载超时 url=%s", safe(url));
                    return false;
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
            return true;
        }

        @SuppressLint("SetJavaScriptEnabled")
        private void configure(WebView view) {
            WebSettings settings = view.getSettings();
            settings.setJavaScriptEnabled(true);
            settings.setDomStorageEnabled(true);
            settings.setDatabaseEnabled(true);
            settings.setLoadWithOverviewMode(true);
            settings.setUseWideViewPort(true);
            settings.setBlockNetworkImage(true);
            settings.setMediaPlaybackRequiresUserGesture(false);
            // 页面里的脚本要能把「抓到的媒体地址」取回去（_getUrls），只能走 JS 桥
            view.addJavascriptInterface(new Bridge(), "HikerSniff");
            view.setWebViewClient(new WebViewClient() {
                @Override
                public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest request) {
                    return false;
                }

                @Override
                public void onPageFinished(WebView v, String loadedUrl) {
                    // 手册默认等页面 DOM 稳定再取，这里留一点渲染时间
                    handler.postDelayed(loaded::countDown, 900L);
                }

                @Override
                public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest request) {
                    String asked = request == null || request.getUrl() == null ? null : request.getUrl().toString();
                    recordMedia(asked);
                    if (blocked(asked)) {
                        return new WebResourceResponse("text/plain", "utf-8", new ByteArrayInputStream(new byte[0]));
                    }
                    return null;
                }
            });
        }

        /** 记一条媒体地址：只记不拦，同一地址只留一条（页面会用 range 反复请求同一个流）。 */
        private void recordMedia(String target) {
            if (TextUtils.isEmpty(target)) return;
            if (!target.matches(MEDIA_PATTERN)) return;
            if (sniffed.contains(target)) return;
            sniffed.add(target);
            SpiderDebug.log(TAG, "抓到媒体地址 %s", target.length() > 160 ? target.substring(0, 160) + "…" : target);
        }

        /** 页面脚本取媒体地址 / 打日志的桥。方法名与 SESSION_HELPERS 里的调用一一对应。 */
        private final class Bridge {

            @android.webkit.JavascriptInterface
            public String urls() {
                synchronized (sniffed) {
                    return new org.json.JSONArray(new java.util.ArrayList<>(sniffed)).toString();
                }
            }

            @android.webkit.JavascriptInterface
            public void log(String message) {
                if (TextUtils.isEmpty(message)) return;
                SpiderDebug.log(TAG, "页面 log %s", message.length() > 500 ? message.substring(0, 500) : message);
            }
        }

        private boolean blocked(String target) {
            if (TextUtils.isEmpty(target) || blockRules == null || blockRules.isEmpty()) return false;
            for (String rule : blockRules) {
                if (!TextUtils.isEmpty(rule) && target.contains(rule)) return true;
            }
            return false;
        }

        /** 在页面里同步求值（调用线程阻塞，主线程回调）。 */
        String eval(String script) {
            if (TextUtils.isEmpty(script)) return "";
            final AtomicReference<String> holder = new AtomicReference<>("");
            final CountDownLatch done = new CountDownLatch(1);
            final String wrapped = "(function(){try{var r=(" + script + ");"
                    + "return (typeof r==='string')?r:JSON.stringify(r);}catch(e){return '';}})()";
            handler.post(() -> {
                WebView view = webView;
                if (view == null || closed.get()) {
                    done.countDown();
                    return;
                }
                try {
                    view.evaluateJavascript(wrapped, value -> {
                        holder.set(decode(value));
                        done.countDown();
                    });
                } catch (Throwable e) {
                    SpiderDebug.log(TAG, "eval failed: %s", e.toString());
                    done.countDown();
                }
            });
            try {
                done.await(Math.min(timeoutMs, 15000L), TimeUnit.MILLISECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return holder.get();
        }

        /** evaluateJavascript 回调给的是 JSON 字面量："abc" / null / 数字。 */
        /** 直接求值一段脚本（不是表达式）：用来先把 SESSION_HELPERS 这类「定义函数」的脚本补进页面。 */
        void evalRaw(String script) {
            if (TextUtils.isEmpty(script)) return;
            handler.post(() -> {
                WebView view = webView;
                if (view == null || closed.get()) return;
                try {
                    view.evaluateJavascript(script, null);
                } catch (Throwable e) {
                    SpiderDebug.log(TAG, "evalRaw failed: %s", e.toString());
                }
            });
        }

        private String decode(String raw) {
            if (raw == null) return "";
            String value = raw.trim();
            if (value.isEmpty() || "null".equals(value) || "undefined".equals(value)) return "";
            if (value.length() >= 2 && value.startsWith("\"") && value.endsWith("\"")) {
                try {
                    return new org.json.JSONArray("[" + value + "]").getString(0);
                } catch (Throwable e) {
                    return value.substring(1, value.length() - 1);
                }
            }
            return value;
        }

        void close() {
            if (!closed.compareAndSet(false, true)) return;
            handler.post(() -> {
                WebView view = webView;
                webView = null;
                if (view == null) return;
                try {
                    view.stopLoading();
                    view.loadUrl("about:blank");
                    view.destroy();
                } catch (Throwable e) {
                    SpiderDebug.log(TAG, "destroy failed: %s", e.toString());
                }
            });
        }
    }
}
