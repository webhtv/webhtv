package com.fongmi.android.tv.server.webplayer;

import android.content.Context;
import android.graphics.PixelFormat;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.webkit.CookieManager;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;

import com.github.catvod.crawler.SpiderDebug;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.io.ByteArrayInputStream;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 站源书「需要二次解析」（{@code parse=1}）章节的兜底取内容：用离线 WebView 把页面跑一遍，
 * 再把正文 / 图片从 DOM 里捞出来。对应 App 里交给播放器宿主走二次解析的那条路径，
 * 网页端没有 Activity、也不该抢前台播放器，所以只能自己起一个不可见的 WebView。
 *
 * <p>只用于兜底：正常章节仍然走 {@link com.fongmi.android.tv.api.SiteApi#playerContent}，
 * 拿得到正文就不进这里。取不到足够正文时返回空结果，由调用方报错。
 */
final class WebPlayerBookPage {

    private static final String TAG = "webplayer-book-page";

    /** 正文少于这个长度就当作没抓到（导航条、错误页都比它短）。 */
    private static final int MIN_TEXT = 120;

    /** 页面里直接拦掉的音视频资源（阅读页用不到，省流量也避免超时）。 */
    private static final java.util.regex.Pattern MEDIA =
            java.util.regex.Pattern.compile("\\.(m3u8|mp4|flv|mp3|m4a)(\\?|$)", java.util.regex.Pattern.CASE_INSENSITIVE);

    private WebPlayerBookPage() {
    }

    /**
     * 阻塞式取页面内容（在 NanoHTTPD 线程调用）。
     *
     * @return {@code text} / {@code images} / {@code pageUrl}；取不到足够内容返回 null
     */
    static JsonObject extract(Context context, String pageUrl, Map<String, String> headers, long timeoutMs) {
        if (context == null || TextUtils.isEmpty(pageUrl)) return null;
        String page = pageUrl.trim();
        if (!page.startsWith("http")) return null;
        long start = System.currentTimeMillis();
        CountDownLatch latch = new CountDownLatch(1);
        AtomicReference<JsonObject> result = new AtomicReference<>();
        AtomicReference<WebView> viewRef = new AtomicReference<>();
        AtomicReference<OverlayHost> overlayRef = new AtomicReference<>();
        Handler main = new Handler(Looper.getMainLooper());
        main.post(() -> {
            try {
                WebView view = new WebView(context.getApplicationContext());
                viewRef.set(view);
                // WebView 不挂窗口时有的机型不执行 JS：有悬浮窗权限就挂 1px 窗口，
                // 没有权限就退化成离屏 WebView（大部分机型仍然能跑 JS）。
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M
                        || android.provider.Settings.canDrawOverlays(context.getApplicationContext())) {
                    try {
                        overlayRef.set(OverlayHost.attach(context, view));
                    } catch (Throwable e) {
                        SpiderDebug.log(TAG, "overlay attach failed: %s", e.getMessage());
                    }
                }
                WebSettings settings = view.getSettings();
                settings.setJavaScriptEnabled(true);
                settings.setDomStorageEnabled(true);
                settings.setLoadsImagesAutomatically(true);
                settings.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
                view.setWebViewClient(new WebViewClient() {
                    @Override
                    public WebResourceResponse shouldInterceptRequest(WebView webView, WebResourceRequest request) {
                        // 页面里的视频/音频广告一律不放行，省流量也省超时。
                        String url = request == null || request.getUrl() == null ? "" : request.getUrl().toString();
                        if (!MEDIA.matcher(url).find()) return null;
                        return new WebResourceResponse("text/plain", "utf-8", new ByteArrayInputStream(new byte[0]));
                    }

                    @Override
                    public void onPageFinished(WebView webView, String url) {
                        // 有的站点先渲染骨架、正文靠脚本补；等一会儿再取，别在 onPageFinished 立刻下手。
                        main.postDelayed(() -> webView.evaluateJavascript(EXTRACT_SCRIPT, value -> {
                            if (value == null) return;
                            JsonObject parsed = parseExtract(value, page);
                            if (parsed != null) result.compareAndSet(null, parsed);
                            latch.countDown();
                        }), 1200L);
                    }
                });
                if (headers != null && !headers.isEmpty()) view.loadUrl(page, headers);
                else view.loadUrl(page);
            } catch (Throwable e) {
                SpiderDebug.log(TAG, "webview init failed: %s", e.getMessage());
                latch.countDown();
            }
        });
        boolean done;
        try {
            done = latch.await(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            done = true;
        }
        WebView view = viewRef.get();
        OverlayHost overlay = overlayRef.getAndSet(null);
        if (view != null || overlay != null) {
            main.post(() -> {
                try { if (overlay != null) overlay.detach(); } catch (Throwable ignored) { }
                if (view != null) {
                    try { view.stopLoading(); } catch (Throwable ignored) { }
                    try { view.destroy(); } catch (Throwable ignored) { }
                }
            });
        }
        JsonObject out = result.get();
        SpiderDebug.log(TAG, "extract done=%s cost=%sms text=%s images=%s page=%s",
                done, System.currentTimeMillis() - start,
                out == null ? 0 : out.get("text").getAsString().length(),
                out == null ? 0 : out.getAsJsonArray("images").size(), shorten(page));
        return out;
    }

    /** evaluateJavascript 回的是「JSON 字符串的 JSON 字符串」，这里解一层再判内容够不够。 */
    private static JsonObject parseExtract(String raw, String page) {
        try {
            String json = unquote(raw);
            if (TextUtils.isEmpty(json)) return null;
            JsonElement element = com.github.catvod.utils.Json.parse(json);
            if (element == null || !element.isJsonObject()) return null;
            JsonObject o = element.getAsJsonObject();
            String text = clean(text(o, "text"));
            JsonArray images = new JsonArray();
            JsonElement list = o.get("images");
            if (list != null && list.isJsonArray()) {
                Map<String, String> cookie = new LinkedHashMap<>();
                String cookieValue = CookieManager.getInstance().getCookie(page);
                if (!TextUtils.isEmpty(cookieValue)) cookie.put("Cookie", cookieValue);
                cookie.put("Referer", page);
                for (JsonElement one : list.getAsJsonArray()) {
                    if (one == null || !one.isJsonPrimitive()) continue;
                    String url = one.getAsString().trim();
                    if (url.isEmpty() || url.startsWith("data:")) continue;
                    JsonObject item = new JsonObject();
                    item.addProperty("u", url);
                    JsonObject h = new JsonObject();
                    for (Map.Entry<String, String> entry : cookie.entrySet()) h.addProperty(entry.getKey(), entry.getValue());
                    item.add("h", h);
                    images.add(item);
                }
            }
            // 正文不够长、图片也没有时按失败处理：宁可报错也别把导航/错误页当正文塞给用户。
            if (text.length() < MIN_TEXT && images.size() == 0) return null;
            JsonObject out = new JsonObject();
            out.addProperty("pageUrl", page);
            out.addProperty("text", text);
            out.add("images", images);
            return out;
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "extract parse failed: %s", e.getMessage());
            return null;
        }
    }

    private static String text(JsonObject o, String key) {
        JsonElement element = o.get(key);
        return element != null && element.isJsonPrimitive() ? element.getAsString() : "";
    }

    /** 压掉页面里的空行与首尾空白，正文按行给前端。 */
    private static String clean(String value) {
        if (TextUtils.isEmpty(value)) return "";
        StringBuilder sb = new StringBuilder();
        int blank = 0;
        for (String line : value.replace('\u00a0', ' ').split("\\r?\\n")) {
            String trimmed = line.trim();
            if (trimmed.isEmpty()) {
                blank++;
                if (blank > 1) continue;
            } else {
                blank = 0;
            }
            if (sb.length() > 0) sb.append('\n');
            sb.append(trimmed);
        }
        return sb.toString().trim();
    }

    private static String unquote(String value) {
        String raw = value == null ? "" : value.trim();
        if (raw.length() >= 2 && raw.startsWith("\"") && raw.endsWith("\"")) {
            raw = raw.substring(1, raw.length() - 1);
        }
        return raw.replace("\\\"", "\"").replace("\\n", "\n").replace("\\r", "\r")
                .replace("\\t", "\t").replace("\\\\", "\\")
                .replace("\\u003c", "<").replace("\\u003e", ">").replace("\\u0026", "&");
    }

    private static String shorten(String url) {
        if (url == null) return "";
        int q = url.indexOf('?');
        String base = q > 0 ? url.substring(0, q) : url;
        return base.length() > 80 ? base.substring(0, 80) : base;
    }

    private static final String EXTRACT_SCRIPT = "(function(){"
            + "var sel=['#content','.content','.article','#chaptercontent','.read-content','.entry-content','.post-content','article','.text','#nr','#txtContent'];"
            + "var node=null,body=document.body||document.documentElement;"
            + "for(var i=0;i<sel.length;i++){var n=document.querySelector(sel[i]);if(n&&(n.innerText||'').trim().length>200){node=n;break;}}"
            + "var raw=node?(node.innerText||''):(body?(body.innerText||''):'');"
            + "var imgs=[],all=document.images||[];"
            + "for(var j=0;j<all.length&&imgs.length<200;j++){var im=all[j];"
            + "var s=im.currentSrc||im.src||im.getAttribute('data-src')||im.getAttribute('data-original')||im.getAttribute('data-lazy-src')||im.getAttribute('data-echo')||'';"
            + "if(!s||s.indexOf('data:')===0)continue;"
            + "var w=im.naturalWidth||im.width||0,h=im.naturalHeight||im.height||0;"
            + "if(w>0&&w<300&&h>0&&h<300)continue;"
            + "if(imgs.indexOf(s)<0)imgs.push(s);}"
            + "return JSON.stringify({title:document.title||'',text:raw,images:imgs});})()";

    /** 1px 可见的悬浮窗宿主：WebView 不挂窗口时部分机型不执行 JS。 */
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
            if (manager == null) throw new IllegalStateException("WINDOW_MANAGER_MISSING");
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
                int wSpec = View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY);
                int hSpec = View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY);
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
