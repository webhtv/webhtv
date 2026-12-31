package com.fongmi.android.tv.plugin.hiker;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Color;
import android.text.TextUtils;
import android.util.LruCache;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.ConsoleMessage;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;

import com.fongmi.hiker.engine.HikerEngine;
import com.fongmi.hiker.engine.HikerImageHeaders;
import com.github.catvod.crawler.SpiderDebug;

import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * 海阔视图本体：可以放进任何容器的一块 View，而不是一整页 Activity。
 *
 * <p>以前它只有一个「整页 Activity」形态，于是首页碰到海阔源只能留一张占位卡再把用户推去另一个页面，
 * 来回跳的割裂感就是这么来的。这里把「页面 + 会话 + 桥」抽成 View：首页列表区域直接放它，
 * 顶栏、工具条与返回都沿用首页那一套，没有独立的整页界面。
 *
 * <p>返回语义按页面的真实结构分层，由宿主决定最后一步：
 * 页面里开着的浮层 → 页面栈上一层 → 栈到底了交给 {@link Listener#onExitRequested()}，
 * 由宿主接回首页那条既有的返回流程。面板本身不碰窗口状态。
 */
public class HikerViewPanel extends FrameLayout implements HikerViewBridge.Host {

    public interface Listener {

        /** 起播、外部跳转、吐司这些动作交给宿主：面板不持有 Activity 身份。 */
        HikerViewBridge.Host host();

        /** 页面栈已经退到底（页面里的浮层也没有了）：接下来的返回交给宿主处理。 */
        void onExitRequested();

        /** 宿主外观当前是不是深色：海阔视图跟着宿主的深浅色走。 */
        boolean isNight();
    }

    private static final String TAG = "hiker";
    private static final String PAGE = "file:///android_asset/hiker-view/index.html";
    /** 取图并发上限（本体用 Glide 也是小并发），用信号量而不是自建线程池。 */
    private static final Semaphore IMAGE_SLOTS = new Semaphore(4);
    /**
     * 同一张图（不是同一个站）短时间内的失败记忆时长。
     *
     * <p>这一层只记「这张图刚才没取到」，避免同一屏里反复重试同一张；过了这段时间（或整页重载）
     * 照常再试。它不决定站点能否显示，真正的取舍由下面的站级熔断负责。
     */
    private static final long IMAGE_FAIL_TTL_MS = 45_000L;
    /** 同一张图最多试几轮（每轮内部还有一次重试）：挡住死链把并发槽占住。 */
    private static final int IMAGE_MAX_TRY = 2;
    /**
     * 站级熔断：同一个站连续这么多次「连都连不上」，判定为「从当前网络根本连不通这个站」。
     *
     * <p>此后这个站的图不再由宿主代取（代取意味着每张图先白等一整个 connect 超时，再交回
     * WebView 重新请求一次，一屏 30 张图排队下来就是一分钟起步），直接交回 WebView 用浏览器
     * 自己的连接栈取。它只决定「这一张要不要宿主代取」，不决定能不能显示——图仍然照常显示。
     * 与 {@link #IMAGE_FAIL_TTL_MS} 的区别：那一条按图记，这一条按站记且有时限。
     */
    private static final int HOST_FAIL_TRIGGER = 2;
    /** 站级熔断冷却时长：到期后重新给这个站一次代取机会（换网络、站点恢复都可能发生）。 */
    private static final long HOST_COOLDOWN_MS = 60_000L;
    /** 站级连续超时计数（host → {次数}）与冷却截止时刻（host → 解冻时间戳）。 */
    private static final Map<String, int[]> HOST_TIMEOUTS = new java.util.concurrent.ConcurrentHashMap<>();
    private static final Map<String, Long> HOST_COOLDOWN = new java.util.concurrent.ConcurrentHashMap<>();
    /** 图片代取的连接超时。只覆盖连接阶段：连不上就该立刻交回 WebView，不在这里等网络。 */
    private static final int CONNECT_TIMEOUT_SEC = 6;
    private static volatile OkHttpClient http;

    /**
     * 取图用的 OkHttp，**派生自宿主统一客户端**（{@code catvod OkHttp.client()}），只改超时和重定向。
     *
     * <p>不能自己 {@code new OkHttpClient()}：宿主那一份带着 OkDns（hosts 映射 / DoH）、
     * OkProxySelector（按规则的代理选择）、trust-all 的 SSLSocketFactory 和 Brotli。
     * 自己 new 的只走系统 DNS、系统代理，直连那些解析地址被运营商挡住的 CDN（顺丰图标所在的
     * mogua.co 就是这类：手机侧 connect 12s 全部超时，而宿主其它通道用同一套网络栈能取到）。
     * 取图跟原生通道、其它图片入口用同一套 DNS/代理/证书，才不会出现「同一个地址别处能出、这里出不来」。
     */
    private static OkHttpClient http() {
        OkHttpClient cached = http;
        if (cached != null) return cached;
        synchronized (HikerViewPanel.class) {
            if (http == null) {
                http = com.github.catvod.net.OkHttp.client().newBuilder()
                        // 图片这一层只是「顺手替 WebView 补个 UA/Referer 并缓存一份」，连不上时
                        // WebView 自己还能取；所以连接阶段不留 12 秒：等这么久等于替浏览器把首屏拖死。
                        .connectTimeout(CONNECT_TIMEOUT_SEC, TimeUnit.SECONDS)
                        .readTimeout(20, TimeUnit.SECONDS)
                        // 图片站常见 302 换主机，宿主那份默认关着重定向，这里要放开
                        .followRedirects(true)
                        .followSslRedirects(true)
                        .build();
            }
            return http;
        }
    }

    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final LruCache<String, byte[]> images = new LruCache<String, byte[]>(24 * 1024 * 1024) {
        @Override
        protected int sizeOf(String key, byte[] value) {
            return value == null ? 0 : value.length;
        }
    };
    /** 图片的真实 MIME（按字节头嗅出来）：交给 WebView 时按它回，别拿 URL 后缀或服务端 Content-Type 猜。 */
    private final LruCache<String, String> imageMimes = new LruCache<String, String>(2048);
    /** 单张图的失败记忆（url → {失败时间, 已试轮数}）：不涉及站点，不做整站封禁。 */
    private final Map<String, long[]> imageFails = new java.util.concurrent.ConcurrentHashMap<>();

    private final Listener listener;
    private final String siteKey;
    private final String api;

    private WebView web;
    /** 首屏加载提示：与首页那条进度一样，居中一个转圈，不出文字。 */
    private HikerPageSession session;
    private HikerViewBridge bridge;
    private String ruleUa = "";
    /** 图集/正文自带的请求头（规则给的 Referer/Cookie）：页面里的图片要按它去取，否则多半 403。 */
    private volatile Map<String, String> mediaHeaders = new LinkedHashMap<>();
    private int delivered;
    /** 焦点注入日志只打前几次：一直打会把日志刷满，注入本身每次都要做。 */
    private int focusInjected;
    /** 最近一次应用到页面的深浅色：回到前台时拿它和当前值比，变了才重设。 */
    private boolean appliedNight;
    private boolean destroyed;

    public HikerViewPanel(Context context, String siteKey, String api, Listener listener) {
        super(context);
        // 必须赶在会话装载之前初始化：直接进海阔视图时，宿主原生通道的 Spider.init 还没跑过，
        // HikerEnv 是空的，规则里 eval(getCryptoJS())、getHikerUrl() 读 assets 全部失败——
        // 顺丰点二级目录就是这么报的「assets/aes.js 不可用」，页面直接空。
        com.fongmi.hiker.engine.HikerEngine.init(context.getApplicationContext());
        this.listener = listener;
        this.siteKey = siteKey;
        this.api = api;
        this.session = HikerPageSession.attach(siteKey, api);
        this.ruleUa = ruleUa();
        this.appliedNight = isNight();
        build();
        setupWeb();
    }

    public String getSiteKey() {
        return siteKey;
    }

    public WebView webView() {
        return web;
    }

    private boolean isNight() {
        return listener != null && listener.isNight();
    }

    private int background() {
        return Color.parseColor(isNight() ? "#121212" : "#FFFFFF");
    }

    private void build() {
        // 容器底色跟着主题：页面还没画出来、或者表层滚动回弹时露的是它，写死深色在浅色模式下会闪黑。
        setBackgroundColor(background());
        // 用宿主 context 直接建 WebView。以前这里是「派生一个强制 uiMode 的 context」，
        // 想靠它把内核的 prefers-color-scheme 掰到与宿主一致；实测无效：
        // 加了之后日志里 night=true 时页面仍报 dark:0，说明 WebView 不从这里取偏好。
        // 内核「别暗化」这件事只由页面 head 里的 color-scheme 声明负责，见 index.html。
        // 加载提示只留页面自己那个居中转圈（hiker-view 的 #loading）：宿主不再叠一个 ProgressBar，
        // 否则首屏加载时两个圈同时转。页面那边的时机覆盖打开页面、翻页、返回与回首页。
        web = new WebView(getContext());
        addView(web, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    /**
     * 关掉这个 WebView 的强制深色，只留一层。
     *
     * <p>以前这里是三层叠加（WebSettingsCompat 的 ALGORITHMIC_DARKENING / FORCE_DARK、
     * Framework 的 setForceDark、View 的 setForceDarkAllowed），外加主题属性和整棵视图树递归设置。
     * 层数多并不等于稳：日志里三层全开时页面照样被反色，说明真正起作用的不是它们。
     *
     * <p>现在只留 API 29 起的 {@code WebView.setForceDarkAllowed(false)}：View 级硬开关，
     * 与「内核把页面当浅色页」的判断无关，作为页面 color-scheme 声明之外的兜底。
     */
    private void applyNoForceDark() {
        try {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q && web != null) {
                web.setForceDarkAllowed(false);
            }
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "关闭 WebView 强制深色失败 err=%s", HikerPageSession.describe(e));
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private void setupWeb() {
        WebSettings settings = web.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setDatabaseEnabled(true);
        settings.setAllowFileAccess(true);
        settings.setAllowContentAccess(true);
        settings.setLoadsImagesAutomatically(true);
        settings.setMediaPlaybackRequiresUserGesture(false);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
        settings.setCacheMode(WebSettings.LOAD_DEFAULT);
        settings.setUseWideViewPort(true);
        settings.setLoadWithOverviewMode(false);
        settings.setSupportZoom(false);
        settings.setBuiltInZoomControls(false);
        settings.setTextZoom(100);
        applyNoForceDark();
        if (!TextUtils.isEmpty(ruleUa)) settings.setUserAgentString(ruleUa);
        web.setBackgroundColor(background());
        web.setFocusable(true);
        web.setFocusableInTouchMode(true);
        web.setVerticalScrollBarEnabled(false);
        web.setOverScrollMode(View.OVER_SCROLL_NEVER);
        // 长按条目由页面自己出菜单（本体 onLongClick）：WebView 自带的「保存图片 / 打开链接」长按面板
        // 会同时弹出来抢这一手，这里在 View 层把长按吃掉，触摸事件照样进网页。
        web.setOnLongClickListener(v -> true);
        bridge = new HikerViewBridge(web, session, this);
        web.addJavascriptInterface(bridge, "hikerHost");
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onConsoleMessage(ConsoleMessage message) {
                SpiderDebug.log(TAG, "hikerView console %s:%d %s",
                        message.sourceId(), message.lineNumber(), message.message());
                return true;
            }
        });
        web.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView view, String url) {
                // 电视上不给 WebView 焦点，方向键就落不到网页里
                view.requestFocus();
                boolean tv = com.fongmi.android.tv.utils.Util.isLeanback();
                // 深色/浅色与宿主保持一致：页面里的 CSS 变量整套切换，不是只改个背景色。
                String script = "window.HikerView && window.HikerView.start({tv:" + tv
                        + ",ua:" + JSONObject.quote(ruleUa)
                        + ",theme:" + JSONObject.quote(isNight() ? "dark" : "light") + "})";
                view.evaluateJavascript(script, null);
                probeTheme(view);
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest request, android.webkit.WebResourceError error) {
                if (request == null || !request.isForMainFrame()) return;
                // 电视上 WebView 是系统自带的旧内核（Android 8 常见 Chromium 60 左右），
                // 页面资源加载失败时表现为「整屏空白、一条数据都没有」，不记日志就无从判断。
                SpiderDebug.log(TAG, "hikerView 页面加载失败 code=%d desc=%s url=%s",
                        String.valueOf(error == null ? -1 : error.getErrorCode()),
                        error == null ? "" : String.valueOf(error.getDescription()),
                        request.getUrl() == null ? "" : request.getUrl().toString());
            }

            @Override
            public void onReceivedError(WebView view, int errorCode, String description, String failingUrl) {
                SpiderDebug.log(TAG, "hikerView 页面加载失败(旧回调) code=%d desc=%s url=%s", errorCode, description, failingUrl);
            }

            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                return intercept(request);
            }
        });
        web.loadUrl(PAGE);
    }

    /**
     * 图片走宿主网络层重发一次。
     *
     * <p>规则站的图片大多校验 UA/Referer，WebView 自己的请求头由不得我们改，
     * 但 {@code shouldInterceptRequest} 里可以拿规则 UA 重新请求并把字节流还给 WebView；
     * 顺带做了内存缓存，翻页来回滚动不会重下。只拦图片，别的资源一律放行。
     */
    private WebResourceResponse intercept(WebResourceRequest request) {
        try {
            if (request == null || !"GET".equalsIgnoreCase(request.getMethod())) return null;
            // 主框架是 assets 里的页面本体，放行。
            if (request.isForMainFrame()) return null;
            String url = request.getUrl() == null ? "" : request.getUrl().toString();
            if (!url.startsWith("http")) return null;
            // 页面里走 http 的子资源只有站点图片（脚本与样式都在 assets 本地）。
            // 不能再死盯 Accept 含 image/：部分 WebView 不把 Accept 透到这个回调里，
            // accept 为 null 就整批放行给 WebView 自己请求，没有 Referer，防盗链站点一律空白。
            String accept = request.getRequestHeaders() == null ? null : request.getRequestHeaders().get("Accept");
            if (accept != null && !accept.isEmpty() && !accept.contains("image/") && !accept.contains("*/*")) return null;
            byte[] data = images.get(url);
            String mime = imageMimes.get(url);
            if (data == null) {
                // 规则把「这张图是加密的」写在地址后缀上：{@code …/1.jpg@js=(…)(.}（手册「图片解密」）。
                // WebView 请求的是带后缀的整串，宿主这边按净地址取原始字节，再拿脚本解一次；
                // 以前 cleanPicUrl 把 {@code @js=} 连根切掉，加密图只能拿到密文，
                // 探色视频、胖大这类站点的封面就整屏糊成乱码/空白。
                String picUrl = decodedSuffixUrl(url);
                String js = HikerEngine.jsOfLink(picUrl);
                String cleanUrl = HikerEngine.urlOfLink(picUrl);
                if (TextUtils.isEmpty(js)) cleanUrl = picUrl;
                Map<String, String> suffixHeaders = HikerEngine.headersOfLink(picUrl);
                String[] serverType = new String[1];
                // 带 @js= 的图拿回来的本来就是密文，按「是不是图片」去挡会在解密之前就把整批图判死
                // （探色视频那种 ALE 图床：字节 50~300KB、code=200，字节头既不是 PNG 也不是 JPEG）。
                // 所以密文跳过取图阶段的格式判定，解完再判。
                boolean cipher = !TextUtils.isEmpty(js);
                data = fetch(cleanUrl, serverType, suffixHeaders, cipher);
                if (data == null || data.length == 0) return null;
                if (cipher) data = decodeImage(js, data, suffixHeaders, url);
                if (data == null || data.length == 0) return null;
                // 按字节头定格式，不看服务端 Content-Type：顺丰视频站对真图回 text/base64.jpg、
                // text/plain，按 Content-Type 判就把整屏海报当成「不是图片」全丢回 WebView，
                // 而 WebView 用同一份响应也解不出来，于是整页空白。本体 Glide 就是读字节头定格式的。
                String sniffed = HikerImageTranscoder.sniffMime(data);
                if (sniffed.isEmpty()) {
                    // 真的是非图片（登录页/错误页 HTML）：交回 WebView 再试一次，别喂错 MIME。
                    SpiderDebug.log(TAG, "hikerView 图片拦截跳过非图片数据 serverType=%s len=%d url=%s",
                            serverType[0], data.length, url);
                    return null;
                }
                mime = sniffed;
                images.put(url, data);
                imageMimes.put(url, mime);
            }
            // HEIC/HEIF 的封面（聚合听书这类字节图床）WebView 解不出来，不转就是一片空白。
            // 本体用 Glide 走系统解码器，能显示；这里没有那层，只能在宿主取图这一层先转成 JPEG，
            // 并把转好的字节进缓存——否则每滚一屏都要把同一张 HEIC 重新解一遍。
            if (HikerImageTranscoder.looksHeif(mime, url)) {
                byte[] jpeg = HikerImageTranscoder.toJpeg(data, url);
                if (jpeg != null) {
                    SpiderDebug.log(TAG, "hikerView HEIC 转 JPEG url=%s len=%d->%d", url, data.length, jpeg.length);
                    data = jpeg;
                    mime = "image/jpeg";
                    images.put(url, data);
                    // MIME 也要跟着改：留在 image/heic 上的话，下面每次命中缓存都会重新解一遍。
                    imageMimes.put(url, mime);
                }
            }
            WebResourceResponse response = new WebResourceResponse(
                    TextUtils.isEmpty(mime) ? mimeOf(url) : mime, null, new ByteArrayInputStream(data));
            Map<String, String> headers = new LinkedHashMap<>();
            headers.put("Cache-Control", "max-age=86400");
            response.setResponseHeaders(headers);
            return response;
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "hikerView 图片拦截失败 err=%s", e.toString());
            return null;
        }
    }

    /**
     * 代取图片：补规则 UA 与 Referer。
     *
     * <p>Referer 按海阔 {@code GlideUtil.getGlideUrl} 的语义来：规则在图片地址后缀里写
     * {@code @Referer=<值>} 就发这个值，写成 {@code @Referer=}（空）就不发 Referer 头。
     * 以前这里按图片自身 host 自造一个 Referer，把「明确要求空 Referer」的站点（岛那类图床）
     * 全挡了——它们只放行无 Referer 的请求。
     *
     * @param mimeOut 出参，回填服务端给的 Content-Type（已去掉 charset 后缀、转小写）
     */
    /**
     * 带 {@code @js=} / {@code @headers=} 后缀的图片地址，WebView 会把它当普通 URL 编码一遍
     * （空格变 %20、引号变 %22…），到宿主这边脚本已经没法 eval 了。
     *
     * <p>所以只把「后缀那一段」解回来，净地址（含它自己的 query，可能本来就有 %xx）一个字不动：
     * 整串解码会把 {@code ?u=%2F} 这种正常转义也解坏。
     */
    private static String decodedSuffixUrl(String url) {
        if (url == null || url.isEmpty()) return url;
        if (!url.contains("@js=") && !url.contains("@headers=")) return url;
        int cut = HikerEngine.suffixStart(url);
        if (cut <= 0 || cut >= url.length()) return url;
        String head = url.substring(0, cut);
        String tail = url.substring(cut);
        if (tail.indexOf('%') < 0) return url;
        try {
            return head + java.net.URLDecoder.decode(tail, "UTF-8");
        } catch (Throwable e) {
            return url;
        }
    }

    /**
     * 规则图片解密：把原始字节交给 {@code @js=} 里的脚本跑一遍（脚本拿到的 input 是 InputStream，
     * 返回也应是 InputStream / byte[]）。脚本失败就按原图显示并记日志——宁可糊一张，
     * 也不能把整条列表的图位变空白而无从判断。
     */
    private byte[] decodeImage(String js, byte[] raw, Map<String, String> headers, String url) {
        byte[] plain = decodePicBytes(js, raw, headers, url);
        if (plain == null || plain.length == 0) {
            SpiderDebug.log(TAG, "hikerView 图片解密失败，按原图使用 url=%s len=%d", url, raw.length);
            return raw;
        }
        if (plain != raw) SpiderDebug.log(TAG, "hikerView 图片解密 url=%s len=%d->%d", url, raw.length, plain.length);
        return plain;
    }

    /**
     * 按规则自带的 {@code @js=} 脚本把加密图片字节解成原图。视图拦截、浏览器代取（{@code hikerPic}）
     * 两条取图路径都走这里，免得同一套解密在两处各写一遍。解不出来返回 {@code null}，调用方回退密文。
     */
    public static byte[] decodePicBytes(String js, byte[] raw, Map<String, String> headers, String url) {
        return com.fongmi.android.tv.utils.HikerPicDecode.decode(js, raw, headers, url);
    }

    private byte[] fetch(String url, String[] mimeOut, Map<String, String> extraHeaders) {
        return fetch(url, mimeOut, extraHeaders, false);
    }

    /**
     * @param allowCipher {@code true} 表示这一次拿回来的字节还要过 {@code @js=} 解密，
     *                    拿到的不是图片属正常状态，不做「是不是图片」的直接判定。
     */
    private byte[] fetch(String url, String[] mimeOut, Map<String, String> extraHeaders, boolean allowCipher) {
        String host = hostOf(url);
        // 站级熔断：这个站刚被判定为「连不通」，并且还在冷却期 —— 不再代取，直接交回 WebView。
        // 这里返回 null 的语义是「这一张宿主不给字节」，WebView 会用自己的连接栈去请求，图照样显示。
        if (hostInCooldown(host)) {
            SpiderDebug.log(TAG, "hikerView 图片站在冷却中，本张直接交回 WebView host=%s url=%s", host, url);
            return null;
        }
        // 只记这一张图：短时间内别重试同一张（避免一屏里反复撞同一张死链）。
        // 这一层永远只针对单张图，不做任何站级判断；站不通由上面的限时熔断处理，两者互不替代。
        long[] fail = imageFails.get(url);
        if (fail != null) {
            long age = System.currentTimeMillis() - fail[0];
            if (age < IMAGE_FAIL_TTL_MS && fail[1] >= IMAGE_MAX_TRY) {
                SpiderDebug.log(TAG, "hikerView 图片刚失败过，本次跳过 host=%s age=%dms url=%s", host, age, url);
                return null;
            }
            if (age >= IMAGE_FAIL_TTL_MS) imageFails.remove(url);
        }
        Request request = imageRequest(url, extraHeaders);
        // 一屏 30+ 张图同时各开一条连接，移动网络下等于自己把连接配额用光（顺丰那次 34 张
        // 全部 connect timeout）。本体用 Glide，天然按小并发排队；这里同样限个上限。
        boolean acquired = false;
        try {
            acquired = IMAGE_SLOTS.tryAcquire(60, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        try {
            // 对齐本体 OkGo 的 setRetryCount(1)：失败重试一次。移动网络上偶发握手失败，
            // 一次就放弃的代价是整屏空白。
            Throwable last = null;
            boolean deadHost = false;
            // 拿回了响应但字节不是图（死链 4xx/5xx、空体、HTML 页）：这是站点数据问题，不是连不通。
            boolean badBytes = false;
            for (int attempt = 0; attempt < 2 && !deadHost; attempt++) {
                try (Response response = http().newCall(request).execute()) {
                    if (mimeOut != null && mimeOut.length > 0) {
                        String type = response.header("Content-Type", "");
                        int semi = type.indexOf(';');
                        if (semi > 0) type = type.substring(0, semi);
                        mimeOut[0] = type.trim().toLowerCase();
                    }
                    ResponseBody body = response.body();
                    byte[] bytes = body == null ? null : body.bytes();
                    // 「拿回了响应」不等于「拿到了图」：这个站的死链会 502 回 150 字节、
                    // 4xx 回 5 字节「404-1」、或直接回一段 HTML 登录页。以前只要字节非空就当成功，
                    // 于是这些死链既不算失败（不触发拉黑也从不清零），又要在 downstream 被嗅探挡掉，
                    // 一张图白跑两轮。这里就地按「是不是图」判：不是图只丢这一张，不动站级计数——
                    // 单图死链是站点数据的问题，把整站拉黑会连累这个站上其它正常的图。
                    if (bytes == null || bytes.length == 0) {
                        last = new java.io.IOException("空响应体 code=" + response.code());
                        badBytes = true;
                        continue;
                    }
                    // 密文（带 @js= 解密脚本）这里不做格式判定：解完再在调用方按字节头判。
                    if (!allowCipher && HikerImageTranscoder.sniffMime(bytes).isEmpty()) {
                        last = new java.io.IOException("非图片字节 code=" + response.code() + " len=" + bytes.length);
                        badBytes = true;
                        continue;
                    }
                    imageFails.remove(url);
                    hostRecovered(host);
                    return bytes;
                } catch (Throwable e) {
                    last = e;
                    // 连都连不上（connect/read 超时）说明是整站连不通，不是单张图的问题：
                    // 这张不再重试，并把站级连续超时次数加一；连续几次都这样就把这个站熔断一段时间，
                    // 剩下的图全部直接交回 WebView —— 不再一张一张地白等一整个 connect 超时。
                    if (e instanceof java.net.SocketTimeoutException) {
                        deadHost = true;
                        hostTimedOut(host);
                    }
                }
            }
            long[] prev = imageFails.get(url);
            long tries = prev == null || System.currentTimeMillis() - prev[0] >= IMAGE_FAIL_TTL_MS ? 1 : prev[1] + 1;
            imageFails.put(url, new long[]{System.currentTimeMillis(), tries});
            if (badBytes) {
                // 站点回了响应但不是图（502 的 150 字节、4xx 的「404-1」、登录页 HTML）：
                // 这是这一条数据坏了，跟网络和整站都无关，只丢这一张。
                SpiderDebug.log(TAG, "hikerView 单张图丢弃（站点回了非图片数据）host=%s urls=%s len信息=%s",
                        host, url, String.valueOf(last));
                return null;
            }
            SpiderDebug.log(TAG, "hikerView 图片取不到 host=%s 第%d轮%s url=%s err=%s",
                    host, tries, deadHost ? "（连接超时，本次直接交回 WebView）" : "", url, String.valueOf(last));
            return null;
        } finally {
            if (acquired) IMAGE_SLOTS.release();
        }
    }

    /** 这个站是否处在熔断冷却期（冷却到期后就自动失效，不需要谁去清理）。 */
    private static boolean hostInCooldown(String host) {
        if (host.isEmpty()) return false;
        Long until = HOST_COOLDOWN.get(host);
        if (until == null) return false;
        if (System.currentTimeMillis() < until) return true;
        HOST_COOLDOWN.remove(host);
        HOST_TIMEOUTS.remove(host);
        return false;
    }

    /** 记一次站级连接超时；连续到阈値就把这个站熔断一段时间。 */
    private static void hostTimedOut(String host) {
        if (host.isEmpty()) return;
        int[] box = HOST_TIMEOUTS.computeIfAbsent(host, key -> new int[1]);
        int count;
        synchronized (box) {
            count = ++box[0];
        }
        if (count < HOST_FAIL_TRIGGER) return;
        long until = System.currentTimeMillis() + HOST_COOLDOWN_MS;
        HOST_COOLDOWN.put(host, until);
        SpiderDebug.log(TAG, "hikerView 图片站熔断 host=%s 连续超时=%d 冷却=%dms 期间全部交回 WebView",
                host, count, HOST_COOLDOWN_MS);
    }

    /** 这个站取到图了：把连续超时计数清零，并从熔断名单里移除。 */
    private static void hostRecovered(String host) {
        if (host.isEmpty()) return;
        HOST_TIMEOUTS.remove(host);
        if (HOST_COOLDOWN.remove(host) != null) {
            SpiderDebug.log(TAG, "hikerView 图片站恢复 host=%s 恢复正常代取", host);
        }
    }

    private static String hostOf(String url) {
        try {
            String host = okhttp3.HttpUrl.parse(url) == null ? "" : okhttp3.HttpUrl.parse(url).host();
            return host == null ? "" : host;
        } catch (Throwable e) {
            return "";
        }
    }

    /**
     * 图片请求头，按本体 {@code GlideUtil.getGlideUrl} 的语义拼：
     * UA 取登记过的（规则后缀 {@code @User-Agent=}），否则规则自己的 ua；
     * Referer 优先页面级（图集/正文自带的），其次规则登记值（{@code ""} 表示明确不带），
     * 最后才是默认「当前页面域名」——本体就是这么给列表图和正文图补 Referer 的，
     * 缺了它，规规矩矩做防盗链的图站会直接拒。
     */
    private Request imageRequest(String url, Map<String, String> extraHeaders) {
        String ua = HikerImageHeaders.userAgent(url);
        if (TextUtils.isEmpty(ua)) ua = TextUtils.isEmpty(ruleUa) ? "Mozilla/5.0" : ruleUa;
        Request.Builder builder = new Request.Builder().url(url).header("User-Agent", ua);
        for (Map.Entry<String, String> entry : mediaHeaders.entrySet()) {
            String key = entry.getKey();
            String value = entry.getValue();
            if (TextUtils.isEmpty(key) || TextUtils.isEmpty(value)) continue;
            if ("User-Agent".equalsIgnoreCase(key) || "Referer".equalsIgnoreCase(key)) continue;
            builder.header(key, value);
        }
        // 地址后缀 {@code @headers={…}} 里的头（$(url,headers).image(…) 这种写法带出来的）
        if (extraHeaders != null) {
            for (Map.Entry<String, String> entry : extraHeaders.entrySet()) {
                String key = entry.getKey();
                String value = entry.getValue();
                if (TextUtils.isEmpty(key) || value == null) continue;
                if ("User-Agent".equalsIgnoreCase(key) || "Referer".equalsIgnoreCase(key)) continue;
                builder.header(key, value);
            }
        }
        String referer = mediaHeaders.get("Referer");
        if (TextUtils.isEmpty(referer) && extraHeaders != null) referer = extraHeaders.get("Referer");
        if (TextUtils.isEmpty(referer)) {
            String registered = HikerImageHeaders.referer(url);
            if (registered != null && !registered.isEmpty()) referer = registered;
            else if (registered == null) referer = pageReferer();
            else referer = "";
        }
        if (!TextUtils.isEmpty(referer)) builder.header("Referer", referer);
        return builder.build();
    }

    /** 当前页面的「协议://域名/」；本体 GlideUtil 默认就用它当图片 Referer。 */
    private String pageReferer() {
        try {
            String url = session == null ? "" : session.currentUrl();
            if (TextUtils.isEmpty(url) || url.startsWith("hiker://")) return "";
            java.net.URI uri = java.net.URI.create(url);
            String host = uri.getHost();
            if (TextUtils.isEmpty(host)) return "";
            String scheme = TextUtils.isEmpty(uri.getScheme()) ? "https" : uri.getScheme();
            return scheme + "://" + host + "/";
        } catch (Throwable e) {
            return "";
        }
    }

    private static String mimeOf(String url) {
        String lower = url.toLowerCase();
        int ask = lower.indexOf('?');
        if (ask > 0) lower = lower.substring(0, ask);
        if (lower.endsWith(".png")) return "image/png";
        if (lower.endsWith(".webp")) return "image/webp";
        if (lower.endsWith(".gif")) return "image/gif";
        if (lower.endsWith(".svg")) return "image/svg+xml";
        if (lower.endsWith(".bmp")) return "image/bmp";
        return "image/jpeg";
    }

    /** 规则里写了自己的 UA 就用规则的：取图和页面内请求得跟脚本一致。 */
    private String ruleUa() {
        try {
            JSONObject rule = HikerSiteStore.rule(HikerSpider.siteIdOf(api));
            if (rule == null) return "";
            JSONObject header = rule.optJSONObject("header");
            String ua = header == null ? "" : header.optString("User-Agent", "");
            if (TextUtils.isEmpty(ua)) ua = rule.optString("ua", "");
            return ua;
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "hikerView 取规则 UA 失败 site=%s err=%s", siteKey, HikerPageSession.describe(e));
            return "";
        }
    }

    // ------------------------------------------------------------------ 焦点注入

    /**
     * 遥控方向键的兜底注入。
     *
     * <p>页面里的焦点导航（assets/hiker-view/focus.js）只在 WebView 自己持有 Android 焦点时才收得到按键。
     * 有的盒子上焦点会停在根布局（WebView 加载完、或者从播放页回来之后），这时按方向键整页毫无反应，
     * 看着像「页面卡死」。宿主在 dispatchKeyEvent 里把按键转进来，方向/确定键到达而 WebView 没焦点时，
     * 先注入焦点再让它自己处理。
     *
     * @return 始终 false：按键继续按宿主原有路径分发
     */
    public boolean injectFocusKey(KeyEvent event) {
        if (event != null && event.getAction() == KeyEvent.ACTION_DOWN && web != null && !web.hasFocus()) {
            switch (event.getKeyCode()) {
                case KeyEvent.KEYCODE_DPAD_UP:
                case KeyEvent.KEYCODE_DPAD_DOWN:
                case KeyEvent.KEYCODE_DPAD_LEFT:
                case KeyEvent.KEYCODE_DPAD_RIGHT:
                case KeyEvent.KEYCODE_DPAD_CENTER:
                case KeyEvent.KEYCODE_ENTER:
                    if (focusInjected++ < 3) {
                        SpiderDebug.log(TAG, "hikerView 焦点注入 WebView keyCode=%d", event.getKeyCode());
                    }
                    web.requestFocus();
                    break;
                default:
                    break;
            }
        }
        return false;
    }

    // ------------------------------------------------------------------ 返回

    /**
     * 返回动作：先问页面有没有开着的浮层（线路「请选择」弹层、图集、正文），有就让页面自己收起，
     * 这一次返回到此为止；页面说没有浮层，才退页面栈。
     *
     * <p>海阔本体里弹层是 Dialog，返回键先被 Dialog 吃掉；海阔视图把弹层画在网页里，
     * 宿主若直接退栈，就成了「点›弹出对话框后按返回，对话框还在、下面的页面先退了一层」。
     */
    public void back() {
        if (web != null) {
            try {
                web.evaluateJavascript(
                        "(window.HikerView&&window.HikerView.backOverlay)?(window.HikerView.backOverlay()?'1':'0'):'0'",
                        value -> {
                            if (value != null && value.contains("1")) {
                                SpiderDebug.log(TAG, "hikerView 返回：已先收起页面浮层");
                                return;
                            }
                            stepBack();
                        });
                return;
            } catch (Throwable e) {
                SpiderDebug.log(TAG, "hikerView 返回时询问浮层失败 err=%s", HikerPageSession.describe(e));
            }
        }
        stepBack();
    }

    /** 返回动作本体：让页面栈退一层，栈空了交给宿主（全屏就退全屏，否则才退出）。 */
    private void stepBack() {
        if (session == null) {
            notifyExit();
            return;
        }
        worker.execute(() -> {
            JSONObject result;
            try {
                result = session.back();
            } catch (Throwable e) {
                SpiderDebug.log(TAG, "hikerView 返回上一页失败 err=%s", HikerPageSession.describe(e));
                result = null;
            }
            JSONObject finalResult = result;
            post(() -> {
                if (finalResult == null || finalResult.optBoolean("back")) {
                    notifyExit();
                } else if (bridge != null) {
                    bridge.deliver("host-" + (++delivered), finalResult);
                }
            });
        });
    }

    private void notifyExit() {
        post(() -> {
            if (listener != null) listener.onExitRequested();
        });
    }

    // ------------------------------------------------------------------ 主题

    /**
     * 配色自证：把「页面自己算出来的颜色」和「内核的暗色偏好」记进日志。
     *
     * <p>「深色模式下简介/线路/选集变黑」只有两种可能：页面里的颜色本来就算错了，
     * 或者页面颜色是对的、被内核自动暗化又翻了一次。这两种在日志上完全不同：
     * 前者 {@code varFg} 与 {@code txtFg} 一起是深色值；后者 {@code varFg} 仍是 {@code #f5f5f5}
     * 而 {@code txtFg} 被压成 {@code rgb(0,0,0)}。已观测到的是后者，所以修复点在
     * 「让内核别接管配色」——页面 head 里的 {@code color-scheme} 声明。
     */
    private void probeTheme(WebView view) {
        try {
            String js = "(function(){var b=getComputedStyle(document.body);"
                    + "var r=document.querySelector('.rich');"
                    + "var t=document.querySelector('.txt')||document.querySelector('.celltext');"
                    + "var cell=document.querySelector('.cell');"
                    + "var font=document.querySelector('.rich font,.rich span');"
                    + "var root=getComputedStyle(document.documentElement);"
                    + "return JSON.stringify({cls:document.documentElement.className,"
                    + "bg:b.backgroundColor,fg:b.color,"
                    + "richFg:r?getComputedStyle(r).color:'-',"
                    + "txtFg:t?getComputedStyle(t).color:'-',"
                    + "cellFg:cell?getComputedStyle(cell).color:'-',"
                    + "fontFg:font?getComputedStyle(font).color:'-',"
                    + "varFg:root.getPropertyValue('--fg').trim(),"
                    + "varCellFg:root.getPropertyValue('--cell-fg').trim(),"
                    + "scheme:document.documentElement.style.colorScheme||'-',"
                    + "csGot:root.getPropertyValue('color-scheme').trim()||'-',"
                    + "sheets:document.styleSheets.length,"
                    + "dark:window.matchMedia('(prefers-color-scheme: dark)').matches?1:0,"
                    + "ua:navigator.userAgent});})()";
            view.evaluateJavascript(js, value -> SpiderDebug.log(TAG, "hikerView 配色自证 night=%s %s",
                    String.valueOf(isNight()), value));
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "hikerView 配色自证失败 err=%s", HikerPageSession.describe(e));
        }
    }

    /**
     * 宿主外观切了深浅色：不重建 WebView，只把容器底色和页面里的 CSS 变量一起换掉。
     *
     * <p>重建会丢掉脚本状态、当前所在页面和滚动位置（用户只是切一下外观，不该被弹回首页）。
     * 海阔视图的页面栈在会话里，页面本身就地换色即可。
     */
    public void refreshTheme() {
        boolean night = isNight();
        if (web == null || night == appliedNight) return;
        appliedNight = night;
        setBackgroundColor(background());
        web.setBackgroundColor(background());
        web.evaluateJavascript("window.HikerView && window.HikerView.setTheme("
                + JSONObject.quote(night ? "dark" : "light") + ")", null);
        SpiderDebug.log(TAG, "hikerView 按当前深浅色重设页面主题 night=%s", String.valueOf(night));
    }

    // ------------------------------------------------------------------ 桥回调

    @Override
    public void onPlay(String url, JSONObject header, String name) {
        HikerViewBridge.Host host = listener == null ? null : listener.host();
        if (host != null) host.onPlay(url, header, name);
    }

    @Override
    public void onPlayVod(String vodId, String name, String pic, String episodeUrl) {
        HikerViewBridge.Host host = listener == null ? null : listener.host();
        if (host != null) host.onPlayVod(vodId, name, pic, episodeUrl);
    }

    @Override
    public void onRead(JSONObject launch) {
        HikerViewBridge.Host host = listener == null ? null : listener.host();
        if (host != null) host.onRead(launch);
    }

    @Override
    public void onMediaHeaders(JSONObject header) {        Map<String, String> headers = new LinkedHashMap<>();
        if (header != null) {
            java.util.Iterator<String> it = header.keys();
            while (it.hasNext()) {
                String key = it.next();
                headers.put(key, header.optString(key));
            }
        }
        mediaHeaders = headers;
    }

    @Override
    public void onToast(String text) {
        HikerViewBridge.Host host = listener == null ? null : listener.host();
        if (host != null) host.onToast(text);
    }

    @Override
    public void onExternal(String url) {
        HikerViewBridge.Host host = listener == null ? null : listener.host();
        if (host != null) host.onExternal(url);
    }

    @Override
    public void onExit() {
        notifyExit();
    }

    // ------------------------------------------------------------------ 释放

    /**
     * 拆掉面板。
     *
     * @param releaseSession 只在用户真的离开这个源时传 true；被系统回收重建的情况下会话要留着，
     *                       否则页面栈丢了，返回就退不回上一层
     */
    public void destroy(boolean releaseSession) {
        if (destroyed) return;
        destroyed = true;
        if (web != null) {
            web.removeJavascriptInterface("hikerHost");
            web.stopLoading();
            web.destroy();
            web = null;
        }
        if (releaseSession) HikerPageSession.release(siteKey);
        bridge = null;
        session = null;
        worker.shutdownNow();
    }
}
