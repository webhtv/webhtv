package com.github.catvod.crawler;

import android.content.Context;
import android.net.Uri;

import com.github.catvod.net.OkHttp;
import com.github.catvod.wasm.WasmRuntime;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import okhttp3.Dns;
import okhttp3.OkHttpClient;
import org.json.JSONObject;

public abstract class Spider {

    public String siteKey;
    private WasmRuntime wasm;
    private boolean wasmClosed;

    public final synchronized WasmRuntime wasm() {
        if (wasmClosed) throw new IllegalStateException("Spider WASM owner is closed");
        if (wasm == null) wasm = new WasmRuntime();
        return wasm;
    }

    public final void closeWasm() {
        WasmRuntime owned;
        synchronized (this) {
            if (wasmClosed) return;
            wasmClosed = true;
            owned = wasm;
            wasm = null;
        }
        if (owned != null) { owned.cancel(); owned.close(); }
    }

    public static Dns safeDns() {
        return OkHttp.dns();
    }

    public static OkHttpClient client() {
        return OkHttp.client();
    }

    public void init(Context context) throws Exception {
    }

    public void init(Context context, String extend) throws Exception {
        init(context);
    }

    public String homeContent(boolean filter) throws Exception {
        return "";
    }

    public String homeVideoContent() throws Exception {
        return "";
    }

    public String categoryContent(String tid, String pg, boolean filter, HashMap<String, String> extend) throws Exception {
        return "";
    }

    /**
     * 某一条线路的剧集：详情里只给线路名、剧集按需取时用（海阔这类每条线路都要再点一次 chip 重跑页面的规则）。
     * 默认没有这个能力，返回空串；宿主只在详情里那条线路没有任何剧集时才会调它。
     */
    public String lineContent(String vodId, String flag) throws Exception {
        return "";
    }

    public String detailContent(List<String> ids) throws Exception {
        return "";
    }

    public String searchContent(String key, boolean quick) throws Exception {
        return "";
    }

    public String searchContent(String key, boolean quick, String pg) throws Exception {
        return "";
    }

    public String playerContent(String flag, String id, List<String> vipFlags) throws Exception {
        return "";
    }

    public String liveContent(String url) throws Exception {
        return "";
    }

    public String danmakuUrl(String id) {
        return danmakuUrl(siteKey, id);
    }

    public static String danmakuUrl(String siteKey, String id) {
        if (siteKey == null || siteKey.isBlank() || id == null || id.isBlank()) throw new IllegalArgumentException("Danmaku requires a site key and ID");
        return new Uri.Builder().scheme("spider").encodedAuthority(Uri.encode(siteKey)).appendPath(id).build().toString();
    }

    public String getDanmakuUrl(String id) {
        return danmakuUrl(id);
    }

    public static String getDanmakuUrl(String siteKey, String id) {
        return danmakuUrl(siteKey, id);
    }

    public AutoCloseable danmaku(String id, Consumer<JSONObject> emit) throws Exception {
        throw new UnsupportedOperationException("Spider does not support live danmaku");
    }

    public boolean manualVideoCheck() throws Exception {
        return false;
    }

    public boolean isVideoFormat(String url) throws Exception {
        return false;
    }

    public Object[] proxy(Map<String, String> params) throws Exception {
        return null;
    }

    public String action(String action) throws Exception {
        return null;
    }

    public void destroy() {
        closeWasm();
    }
}
