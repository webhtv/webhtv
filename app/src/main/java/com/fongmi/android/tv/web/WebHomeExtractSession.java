package com.fongmi.android.tv.web;

import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.webkit.ValueCallback;

import com.fongmi.android.tv.App;
import com.github.catvod.crawler.SpiderDebug;

import org.json.JSONArray;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * WebHome 网页抽取的宿主侧会话：把「读取当前网页结构」这件事变成一次可等待的请求。
 *
 * <p>抽取脚本（{@code assets/webhome/fm-extract.js}）跑在真实的 WebHome WebView 里，
 * 因此：
 * <ul>
 *   <li>只认当前挂着的那个实例（{@link #attach}），换站/销毁时置空；</li>
 *   <li>取数据一律走 {@code evaluateJavascript}，不新建 WebView、不重载页面 ——
 *       网页与原生列表互切时页面还停在原处，回退才能停在同一页；</li>
 *   <li>调用方通常是 spider 的后台线程，所以这里给出阻塞式 {@link #request}，
 *       内部把每一步都 post 到主线程，主线程空闲时也不会卡住它。</li>
 * </ul>
 *
 * <p>预算：单次请求默认 10 秒（{@link #DEFAULT_BUDGET_MS}），到点就带着当前结果收工，
 * 抽不成由调用方决定回退网页，这里不替它决定。
 */
public final class WebHomeExtractSession {

    private static final String TAG = "webhome-extract";
    private static final String ASSET = "webhome/fm-extract.js";
    private static final long DEFAULT_BUDGET_MS = 10000;
    /** 列表抽取最多滚几屏：不够 6 条就再滚一次，够就停，别把整站翻到底。 */
    private static final int MAX_SCROLLS = 4;
    /** 每次滚动后等懒加载把图换上来。 */
    private static final long SCROLL_WAIT_MS = 600;
    /** POST 搜索提交后轮询「文档换页了没有」的间隔。 */
    private static final long SUBMIT_POLL_MS = 600;
    /** 等目标页 onPageFinished 的上限；超时也照抽，页面常常已经能用。 */
    private static final long NAV_TIMEOUT_MS = 8000;

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static volatile HomeWebController controller;
    private static String script;
    private static String version;
    /**
     * 最近一次列表抽取真正停在的地址。详情抽取会把这同一个实例导到详情页，
     * 抽完要导回来 —— 用户按「切换成网页」时要看到列表那一页，不能变成刚才那张详情或站点首页。
     */
    private static volatile String listUrl = "";

    private WebHomeExtractSession() {
    }

    public static void attach(HomeWebController value) {
        controller = value;
    }

    public static void detach(HomeWebController value) {
        if (controller == value) controller = null;
    }

    public static boolean available() {
        HomeWebController value = controller;
        return value != null && value.isReady();
    }

    /** 当前实例停在的地址；摘要在用（站点没有带 url 的 api 时靠它兜底）。 */
    public static String currentUrl() {
        HomeWebController value = controller;
        if (value == null) return "";
        String url = value.getCurrentUrl();
        return url == null ? "" : url;
    }

    /**
     * 在当前实例上执行一次抽取，返回脚本给的原始 JSON；失败或超时返回空串。
     *
     * @param action {@code list} / {@code detail} / {@code search}
     * @param url    要抽取的页面地址；空表示就用当前页（切换按钮/首屏都走这条）
     */
    public static String request(String action, String url) {
        return request(action, url, DEFAULT_BUDGET_MS);
    }

    public static String request(String action, String url, long budgetMs) {
        HomeWebController value = controller;
        if (value == null) {
            SpiderDebug.log(TAG, "no webhome instance, action=%s", action);
            return "";
        }
        Task task = new Task(value, action, url, budgetMs);
        task.start();
        return task.await(budgetMs);
    }

    /**
     * 取当前这一页「渲染完成后」的整页源码（{@code outerHTML}）。
     *
     * <p>给内置 XBPQ 预置源码缓存用：这张首页 WebView 已经取过一遍、也渲染好了，
     * XBPQ 拿这份源码就能直接解析，不必再对同一个地址发第二次请求。
     * 页面还没到目标地址、或没渲染出东西时返回空串 —— 这时 XBPQ 自己请求，不影响能力。
     */
    public static String captureHtml(String url, long budgetMs) {
        HomeWebController value = controller;
        if (value == null || TextUtils.isEmpty(url)) return "";
        HtmlTask task = new HtmlTask(value, url);
        task.start();
        return task.await(budgetMs);
    }

    /**
     * 起播：把页面导到这一集的地址，等页面自己把媒体地址交出来（原生嗅探那一路），
     * 返回 {@code {"url":…,"header":{…}}}；预算内没等到就空串。
     *
     * <p>剧集地址是网页地址、不是直链，所以「播放」在这里等于「打开这一页，让嗅探拿媒体」。
     * 蜗页面自带的播放按钮不归宿主点：能直接命中就命中，命中不了由上层报失败。
     */
    public static String resolveMedia(String url, long budgetMs) {
        HomeWebController value = controller;
        if (value == null || TextUtils.isEmpty(url)) return "";
        MediaTask task = new MediaTask(value, url, budgetMs);
        task.start();
        return task.await(budgetMs);
    }

    /** 列表结果是否算「抽成了」——判据只认脚本自己给的 stats.usable。 */
    public static boolean usable(String json) {
        if (TextUtils.isEmpty(json)) return false;
        try {
            org.json.JSONObject object = new org.json.JSONObject(json);
            org.json.JSONObject stats = object.optJSONObject("stats");
            return stats != null && stats.optBoolean("usable");
        } catch (Throwable e) {
            return false;
        }
    }

    /** 注入抽取脚本：先问页面里有没有，没有才灌，避免每次请求都塞一遍 60KB。 */
    private static String script() {
        if (script != null) return script;
        try (InputStream in = App.get().getAssets().open(ASSET)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) > 0) out.write(buffer, 0, read);
            script = new String(out.toByteArray(), StandardCharsets.UTF_8);
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "read extract script failed: %s", e.getMessage());
            script = "";
        }
        return script;
    }

    /** 抽取脚本自己的版本号（脚本里那个 VERSION 常量），宿主用它判断「失败记忆还作不作数」。 */
    public static String version() {
        if (version != null) return version;
        String code = script();
        version = "";
        int at = code.indexOf("var VERSION = '");
        if (at >= 0) {
            int from = at + "var VERSION = '".length();
            int to = code.indexOf('\'', from);
            if (to > from) version = code.substring(from, to);
        }
        return version;
    }

    /** evaluateJavascript 的回调是一段 JS 字符串字面量，用一层 JSON 数组借 JSON 解转义。 */
    private static String unquote(String value) {
        if (value == null) return "";
        String raw = value.trim();
        if (raw.isEmpty() || "null".equals(raw)) return "";
        try {
            return new JSONArray("[" + raw + "]").getString(0);
        } catch (Throwable e) {
            return raw;
        }
    }

    /** 一次请求的主线程状态机：确保页面 → 注入脚本 → 抽取（列表多滚几次）。 */
    private static final class Task {

        private final HomeWebController web;
        private final String action;
        private final String url;
        private final long deadline;
        private final CountDownLatch latch = new CountDownLatch(1);
        private volatile String result = "";
        private int scrolls;
        /** ensureScript 只放行一次：导航回调与固定延时都会走到它。 */
        private boolean scripting;
        /** POST 搜索：提交前那一页的地址，用来判断文档有没有真的换成搜索结果页。 */
        private String submittedFrom;

        Task(HomeWebController web, String action, String url, long budgetMs) {
            this.web = web;
            this.action = action;
            this.url = url == null ? "" : url;
            this.deadline = System.currentTimeMillis() + Math.max(1000, budgetMs);
        }

        void start() {
            if ("submit".equals(action)) {
                MAIN.post(this::submitForm);
                return;
            }
            MAIN.post(this::ensurePage);
        }

        /**
         * POST 搜索：站点把搜索做成表单提交（地址里拼不出搜索词，奇优这类 maccms 站用 GET 会被
         * 302 弹回首页），所以照页面自己的表单语义发出去，再等文档换页后注入脚本抽结果。
         *
         * <p>{@code url} 位此时是一段 JSON：{@code {"action":…,"field":…,"key":…}}。
         */
        private void submitForm() {
            org.json.JSONObject spec;
            try {
                spec = new org.json.JSONObject(url);
            } catch (Throwable e) {
                finish("");
                return;
            }
            String actionUrl = spec.optString("action");
            String field = spec.optString("field");
            String key = spec.optString("key");
            if (TextUtils.isEmpty(actionUrl) || TextUtils.isEmpty(field)) {
                finish("");
                return;
            }
            String code = "(function(){var f=document.createElement('form');"
                    + "f.method='post';f.action=" + JSONValue.quote(actionUrl) + ";f.style.display='none';"
                    + "var i=document.createElement('input');i.type='hidden';i.name=" + JSONValue.quote(field)
                    + ";i.value=" + JSONValue.quote(key) + ";f.appendChild(i);"
                    + "(document.body||document.documentElement).appendChild(f);f.submit();return '1';})()";
            web.evaluate("location.href", value -> {
                submittedFrom = unquote(value);
                web.evaluate(code, ignored -> MAIN.postDelayed(this::afterSubmit, SUBMIT_POLL_MS));
            });
        }

        /** 提交后文档会换页：地址真的变了再注入脚本，否则抽到的还是原来那一页。 */
        private void afterSubmit() {
            if (outOfTime()) {
                finish("");
                return;
            }
            web.evaluate("location.href", value -> {
                String now = unquote(value);
                if (TextUtils.isEmpty(now) || TextUtils.equals(now, submittedFrom)) {
                    MAIN.postDelayed(this::afterSubmit, SUBMIT_POLL_MS);
                    return;
                }
                ensureScript();
            });
        }

        String await(long timeoutMs) {
            try {
                latch.await(timeoutMs + 2000L, TimeUnit.MILLISECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return result;
        }

        private void finish(String value) {
            result = value == null ? "" : value;
            if ("list".equals(action) || "click".equals(action) || "submit".equals(action)) rememberListUrl(result);
            // 详情把页面导走了：抽完导回列表那一页，网页与列表才是同一页
            if ("detail".equals(action)) restoreListPage();
            latch.countDown();
        }

        /** 记下列表页地址（脚本自己报的 url）；没报就空着，不猜。 */
        private void rememberListUrl(String json) {
            if (TextUtils.isEmpty(json)) return;
            try {
                String url = new org.json.JSONObject(json).optString("url");
                if (!TextUtils.isEmpty(url)) listUrl = url;
            } catch (Throwable ignored) {
            }
        }

        private void restoreListPage() {
            String target = listUrl;
            if (TextUtils.isEmpty(target)) return;
            if (TextUtils.equals(target, web.getCurrentUrl())) return;
            web.evaluate("location.href=" + JSONValue.quote(target), null);
        }

        private boolean outOfTime() {
            return System.currentTimeMillis() > deadline;
        }

        /** 目标页已在当前实例上就算过，否则用 location.href 导航（不重载、不新建 WebView）。 */
        private void ensurePage() {
            if (TextUtils.isEmpty(url) || TextUtils.equals(url, web.getCurrentUrl()) && web.isPageFinished(url)) {
                ensureScript();
                return;
            }
            if (web.isPageFinished(url) || outOfTime()) {
                ensureScript();
                return;
            }
            if (!TextUtils.equals(url, web.getCurrentUrl())) {
                web.evaluate("location.href=" + JSONValue.quote(url), value -> MAIN.post(this::ensureScript));
                MAIN.postDelayed(this::ensureScript, 400);
            } else {
                ensureScript();
            }
        }

        private void ensureScript() {
            // 导航回调和那条固定延时都会走到这里：只放第一份进去，免得同一个请求抽两遍
            if (scripting) return;
            scripting = true;
            String code = script();
            if (TextUtils.isEmpty(code)) {
                finish("");
                return;
            }
            web.evaluate("(typeof FmExtract==='object')", value -> {
                String answered = unquote(value);
                if ("true".equals(answered)) {
                    if ("click".equals(action)) MAIN.post(this::click);
                    else MAIN.post(this::run);
                } else {
                    web.evaluate(code + "\n;'ok';", ignored -> {
                        if ("click".equals(action)) MAIN.post(this::click);
                        else MAIN.post(this::run);
                    });
                }
            });
        }

        /**
         * 没有地址的 chip（页面把筛选做成 JS 切换）：按文字点它一下，语义与用户在网页上点完全一致。
         * 文字先 URL 编码再进 JS 字面量，免得中文与引号把脚本拼坏。
         */
        private void click() {
            String label;
            try {
                label = java.net.URLDecoder.decode(url, "UTF-8");
            } catch (Throwable e) {
                label = url;
            }
            String encoded;
            try {
                encoded = java.net.URLEncoder.encode(label, "UTF-8");
            } catch (Throwable e) {
                encoded = label;
            }
            String code = "(function(){var t=decodeURIComponent('" + encoded + "').replace(/\\s+/g,'');"
                    + "var n=document.querySelectorAll('a,button,[role=button]');"
                    + "for(var i=0;i<n.length;i++){var s=(n[i].textContent||'').replace(/\\s+/g,'').trim();"
                    + "if(s===t){n[i].click();return '1';}}return '0';})()";
            web.evaluate(code, value -> MAIN.postDelayed(this::run, 900));
        }

        private void run() {
            if (outOfTime()) {
                finish("");
                return;
            }
            String call = "detail".equals(action) ? "FmExtract.detail()"
                    : "search".equals(action) ? "FmExtract.search()"
                    : "FmExtract.list(60)";
            String code = "(function(){try{return JSON.stringify(" + call + ");}catch(e){return JSON.stringify({error:String(e)});}})()";
            web.evaluate(code, value -> {
                String json = unquote(value);
                if ("detail".equals(action) || "search".equals(action)) {
                    finish(json);
                    return;
                }
                if (usable(json) || scrolls >= MAX_SCROLLS || outOfTime()) {
                    finish(json);
                    return;
                }
                // 不够用：往下滚一屏再抽，懒加载的海报这时候才换上来
                scrolls++;
                web.evaluate("window.scrollBy(0, Math.max(200, window.innerHeight*0.85));'ok';", ignored ->
                        MAIN.postDelayed(this::run, SCROLL_WAIT_MS));
            });
        }

        /** 只读脚本自己给的判据，宿主不另立标准。 */
        private boolean usable(String json) {
            return WebHomeExtractSession.usable(json);
        }
    }

    /** 起播等待：导航 → 每 800ms 看一次嗅探结果，命中视频/音频直链就收工。 */
    /** 读整页源码：主线程求值，调用方（后台线程）等回调。 */
    private static final class HtmlTask {

        private final HomeWebController web;
        private final String url;
        private final CountDownLatch latch = new CountDownLatch(1);
        private volatile String result = "";

        HtmlTask(HomeWebController web, String url) {
            this.web = web;
            this.url = url;
        }

        void start() {
            MAIN.post(() -> {
                try {
                    // 页面没停在目标地址就别抓：抓到的会是上一页，塞给 XBPQ 等于喂错源码
                    if (!samePage(url, web.getCurrentUrl())) {
                        SpiderDebug.log(TAG, "capture skip reason=not-current url=%s current=%s", url, web.getCurrentUrl());
                        latch.countDown();
                        return;
                    }
                    web.evaluate("document.documentElement.outerHTML", this::finish);
                } catch (Throwable e) {
                    SpiderDebug.log(TAG, "capture error url=%s msg=%s", url, String.valueOf(e.getMessage()));
                    latch.countDown();
                }
            });
        }

        private void finish(String raw) {
            result = unwrap(raw);
            latch.countDown();
        }

        String await(long timeoutMs) {
            try {
                latch.await(Math.max(500, timeoutMs) + 500L, TimeUnit.MILLISECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return result;
        }

        /** evaluateJavascript 回的是 JSON 字符串（带引号与 \u003c 转义），这里解回来。 */
        /** 同一页的判定不看尾斜杠与 #片段：站点首页常写成 http://x.com，WebView 停在 http://x.com/。 */
        private static boolean samePage(String want, String current) {
            String a = trim(want);
            String b = trim(current);
            return !a.isEmpty() && a.equals(b);
        }

        private static String trim(String value) {
            String result = value == null ? "" : value.trim();
            int hash = result.indexOf('#');
            if (hash > 0) result = result.substring(0, hash);
            while (result.endsWith("/")) result = result.substring(0, result.length() - 1);
            return result;
        }

        private static String unwrap(String raw) {
            if (raw == null) return "";
            String value = raw;
            if (value.startsWith("\"")) {
                try {
                    Object parsed = new org.json.JSONTokener(value).nextValue();
                    if (parsed instanceof String) value = (String) parsed;
                } catch (Throwable e) {
                    return "";
                }
            }
            if (value.length() < 200) return "";
            // 回调通道传不了超大字符串，宁可让 XBPQ 自己请求，也不要塞半截源码进去
            if (value.length() > 4 * 1024 * 1024) {
                SpiderDebug.log(TAG, "capture skip reason=too-large bytes=%s", String.valueOf(value.length()));
                return "";
            }
            return value;
        }
    }

    private static final class MediaTask {

        private final HomeWebController web;
        private final String url;
        private final long deadline;
        private final CountDownLatch latch = new CountDownLatch(1);
        private volatile String result = "";

        MediaTask(HomeWebController web, String url, long budgetMs) {
            this.web = web;
            this.url = url;
            this.deadline = System.currentTimeMillis() + Math.max(2000, budgetMs);
        }

        void start() {
            MAIN.post(() -> {
                String current = web.getCurrentUrl();
                if (!TextUtils.equals(url, current)) {
                    web.evaluate("location.href=" + JSONValue.quote(url), null);
                }
                MAIN.postDelayed(this::poll, 800);
            });
        }

        String await(long timeoutMs) {
            try {
                latch.await(timeoutMs + 2000L, TimeUnit.MILLISECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return result;
        }

        private void poll() {
            String found = pick();
            if (!TextUtils.isEmpty(found)) {
                result = found;
                latch.countDown();
                return;
            }
            if (System.currentTimeMillis() > deadline) {
                latch.countDown();
                return;
            }
            MAIN.postDelayed(this::poll, 800);
        }

        /** 只挑像媒体的：m3u8/mp4/m4a 这类；页面里命中的图片、脚本一概不认。 */
        private String pick() {
            java.util.List<HomeWebController.SniffedMedia> list = web.getSniffedMedia();
            if (list == null || list.isEmpty()) return "";
            for (HomeWebController.SniffedMedia media : list) {
                if (media == null || TextUtils.isEmpty(media.url)) continue;
                if (!looksLikeMedia(media.url)) continue;
                try {
                    org.json.JSONObject payload = new org.json.JSONObject();
                    payload.put("url", media.url);
                    if (media.headers != null && !media.headers.isEmpty()) {
                        payload.put("header", new org.json.JSONObject(media.headers));
                    }
                    return payload.toString();
                } catch (Throwable ignored) {
                }
            }
            return "";
        }

        private boolean looksLikeMedia(String url) {
            String lower = url.toLowerCase();
            if (lower.startsWith("blob:") || lower.startsWith("data:")) return false;
            return lower.contains(".m3u8") || lower.contains(".mp4") || lower.contains(".m4a")
                    || lower.contains(".mp3") || lower.contains(".flac") || lower.contains(".ts?")
                    || lower.contains("mime=video") || lower.contains("audio/mpeg");
        }
    }

    /** 极简 JSON 字符串转义：只处理地址里真会出现的引号与反斜杠。 */
    static final class JSONValue {
        static String quote(String value) {
            String text = value == null ? "" : value;
            StringBuilder sb = new StringBuilder(text.length() + 2);
            sb.append('"');
            for (int i = 0; i < text.length(); i++) {
                char c = text.charAt(i);
                if (c == '"' || c == '\\') sb.append('\\');
                sb.append(c);
            }
            sb.append('"');
            return sb.toString();
        }
    }
}
