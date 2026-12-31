package com.fongmi.android.tv.plugin.hiker;

import android.text.TextUtils;
import android.util.Base64;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;

import com.github.catvod.crawler.SpiderDebug;

import org.json.JSONObject;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 海阔视图的桥：页面只负责摆位，取数与点击语义全在 Java 侧的 {@link HikerPageSession}。
 *
 * <p>协议（页面里叫 {@code hikerHost}）：
 * <ul>
 *   <li>{@code invoke(requestId, method, payload)}：异步执行，跑完由 Java 回调
 *       {@code window.HikerView.onResult(requestId)}；</li>
 *   <li>{@code take(requestId)}：同步取结果，每次返回一段 Base64，取完返回 {@code #end}。
 *       整页几百条条目的 html 可能有几百 KB，直接拼进 {@code evaluateJavascript}
 *       既容易截断又要处理转义，所以走「先落盘再分块取」；</li>
 *   <li>{@code action(name, arg)}：页面主动告诉宿主一件事（toast / exit / external）。</li>
 * </ul>
 *
 * <p>播放不走页面：{@code click} 的结果里带 url/header 时由宿主直接起播放器，页面只收到
 * {@code {"playing":true}}，避免「页面拿到播放地址」这条越权通道。
 */
public class HikerViewBridge {

    public interface Host {

        void onPlay(String url, JSONObject header, String name);

        /**
         * 带整页剧集起播：{@code vodId} 是详情入口（宿主 detailContent 展开成线路+剧集），
         * {@code episodeUrl} 是点开的那一集，播放页播完这一集能自己接下一集。
         */
        void onPlayVod(String vodId, String name, String pic, String episodeUrl);

        /** 图集/正文这类「不走播放器」的内容：它带的请求头要给看图、正文里的图片用上。 */
        void onMediaHeaders(JSONObject header);

        /**
         * 正文（小说）交给宿主阅读器：{@code launch} 是页面会话组好的启动数据
         * （书籍身份、章节表、定位下标、线路名、正文），实现方拉起 reader.html 即可。
         */
        void onRead(JSONObject launch);

        void onToast(String text);

        void onExternal(String url);

        void onExit();
    }

    private static final String TAG = "hiker";
    /** 单次 take 的 Base64 字符数上限：够快，又不至于把 JS 主线程卡住。 */
    private static final int CHUNK = 48000;

    private final WebView web;
    private final HikerPageSession session;
    private final Host host;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Map<String, Slot> pending = new ConcurrentHashMap<>();

    public HikerViewBridge(WebView web, HikerPageSession session, Host host) {
        this.web = web;
        this.session = session;
        this.host = host;
    }

    /** 播放类结果统一回这一句：页面拿不到播放地址，只知道「已经交给播放器了」。 */
    private static JSONObject playing() {
        JSONObject playing = new JSONObject();
        try {
            playing.put("playing", true);
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "hikerView playing 标记写入失败 err=%s", HikerPageSession.describe(e));
        }
        return playing;
    }

    public void destroy() {
        worker.shutdownNow();
        pending.clear();
    }

    /**
     * 宿主主动把一个状态推给页面（返回键在本页内回退、播放回来刷新等）。
     * 与页面自己发起的 invoke 共用同一条回传通道。
     */
    public void deliver(String requestId, JSONObject result) {
        if (result == null) result = new JSONObject();
        pending.put(requestId, new Slot(encode(result.toString())));
        String script = "window.HikerView && window.HikerView.onResult(" + JSONObject.quote(requestId) + ")";
        web.post(() -> web.evaluateJavascript(script, null));
    }

    @JavascriptInterface
    public void invoke(String requestId, String method, String payload) {
        worker.execute(() -> {
            JSONObject result;
            try {
                result = dispatch(method, payload == null ? "" : payload);
            } catch (Throwable e) {
                SpiderDebug.log(TAG, "hikerView 调用失败 method=%s payloadLen=%d err=%s",
                        method, payload == null ? 0 : payload.length(), HikerPageSession.describe(e));
                result = error("规则执行失败：" + e.getMessage());
            }
            String vod = result.optString("vod");
            // 正文（小说）：不交给播放器、也不交给页面浮层，交给宿主阅读器（书架/目录/进度都在那里）。
            if (result.optBoolean("ok") && result.optBoolean("read")) {
                host.onRead(result);
                deliver(requestId, playing());
                return;
            }
            if (result.optBoolean("ok") && !TextUtils.isEmpty(vod)) {
                // 定位这一集用的是「条目地址」（episodeUrl），不是集名：播放页只按 episode.getUrl() 匹配。
                host.onPlayVod(vod, result.optString("name"), result.optString("pic"),
                        result.optString("episodeUrl", result.optString("episode")));
                deliver(requestId, playing());
                return;
            }
            String url = result.optString("url");
            if (result.optBoolean("ok") && !TextUtils.isEmpty(url)) {
                host.onPlay(url, result.optJSONObject("header"), result.optString("name"));
                deliver(requestId, playing());
                return;
            }
            if (result.optBoolean("back")) {
                host.onExit();
                return;
            }
            if (result.has("pics") || result.has("text")) {
                host.onMediaHeaders(result.optJSONObject("header"));
            }
            deliver(requestId, result);
        });
    }

    @JavascriptInterface
    public String take(String requestId) {
        Slot slot = pending.get(requestId);
        if (slot == null) return "#end";
        String chunk = slot.next();
        if (chunk == null) {
            pending.remove(requestId);
            return "#end";
        }
        return chunk;
    }

    /**
     * 页面自己上报的调试行（条目类型序列、简介取材这些取证）。
     *
     * <p>不能靠 WebView 的 {@code onConsoleMessage}：实测整份调试日志里 console 消息一条都没有
     * （页面 console.log 与其它 WebView 的 console 都没落地），所以取证行改走这条桥——
     * {@link #invoke} / {@link #take} / {@link #action} 都在用的同一条通道，确定会执行。
     */
    @JavascriptInterface
    public void log(String message) {
        if (message == null || message.isEmpty()) return;
        SpiderDebug.log(TAG, "hikerView js %s", message.length() > 2000 ? message.substring(0, 2000) : message);
    }

    @JavascriptInterface
    public void action(String name, String arg) {
        if (TextUtils.isEmpty(name)) return;
        web.post(() -> {
            switch (name) {
                case "toast":
                    host.onToast(arg);
                    break;
                case "external":
                    host.onExternal(arg);
                    break;
                case "exit":
                    host.onExit();
                    break;
                default:
                    break;
            }
        });
    }

    private JSONObject dispatch(String method, String payload) throws Exception {
        if (session == null) return error("源已失效，请返回重进");
        switch (method == null ? "" : method) {
            case "open":
                // 页面加载完成时的入口：会话里还有栈就恢复那一页（Activity 被回收重建），
                // 没有才跑首页。不能一律 open()，否则重建后栈被清空，返回直接退出海阔视图。
                return session.resume();
            case "more":
                return session.more();
            case "back":
                return session.back();
            case "refresh":
                return session.refresh();
            case "click": {
                JSONObject arg = TextUtils.isEmpty(payload) ? new JSONObject() : new JSONObject(payload);
                return session.click(arg.optInt("index", -1), arg.optString("value", ""));
            }
            case "change": {
                JSONObject arg = TextUtils.isEmpty(payload) ? new JSONObject() : new JSONObject(payload);
                return session.change(arg.optInt("index", -1), arg.optString("value", ""));
            }
            case "menu": {
                JSONObject arg = TextUtils.isEmpty(payload) ? new JSONObject() : new JSONObject(payload);
                return session.menu(arg.optInt("index", -1));
            }
            default:
                return error("未知操作：" + method);
        }
    }

    private static String encode(String text) {
        return Base64.encodeToString(text.getBytes(java.nio.charset.StandardCharsets.UTF_8), Base64.NO_WRAP);
    }

    private static JSONObject error(String message) {
        JSONObject object = new JSONObject();
        try {
            object.put("error", message == null ? "" : message);
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "hikerView 错误字段写入失败 msg=%s err=%s", message, HikerPageSession.describe(e));
        }
        return object;
    }

    private static final class Slot {

        private final String body;
        private int pos;

        Slot(String body) {
            this.body = body;
        }

        synchronized String next() {
            if (pos >= body.length()) return null;
            int end = Math.min(body.length(), pos + CHUNK);
            String chunk = body.substring(pos, end);
            pos = end;
            return chunk;
        }
    }
}
