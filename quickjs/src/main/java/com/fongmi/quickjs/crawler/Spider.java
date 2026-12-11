package com.fongmi.quickjs.crawler;

import android.content.Context;

import androidx.annotation.Nullable;

import com.fongmi.quickjs.method.Console;
import com.fongmi.quickjs.method.Global;
import com.fongmi.quickjs.method.IdjHost;
import com.fongmi.quickjs.method.Local;
import com.fongmi.quickjs.utils.Async;
import com.fongmi.quickjs.utils.JSUtil;
import com.fongmi.quickjs.utils.Module;
import com.fongmi.quickjs.utils.ProxyResponse;
import com.github.catvod.Proxy;
import com.github.catvod.crawler.SpiderDebug;
import com.github.catvod.utils.Asset;
import com.github.catvod.utils.Json;
import com.github.catvod.utils.Path;
import com.github.catvod.utils.UriUtil;
import com.github.catvod.utils.Util;
import com.whl.quickjs.wrapper.JSArray;
import com.whl.quickjs.wrapper.JSObject;
import com.whl.quickjs.wrapper.QuickJSContext;

import org.json.JSONArray;

import java.io.ByteArrayInputStream;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import dalvik.system.DexClassLoader;

public class Spider extends com.github.catvod.crawler.Spider {

    private final ExecutorService executor;
    private final DexClassLoader dex;
    private final String api;
    private final Module modules;

    private QuickJSContext ctx;
    private JSObject jsObject;
    private Global global;
    private IdjHost idjHost;
    private boolean cat;

    public Spider(String api, DexClassLoader dex) {
        this(api, dex, Module.get());
    }

    Spider(String api, DexClassLoader dex, Module modules) {
        this.executor = Executors.newSingleThreadExecutor();
        this.api = api;
        this.dex = dex;
        this.modules = modules;
    }

    /** clan://idj/&lt;id&gt;/source.js 是 iDuanJu idj1 插件，走专门的宿主桥与适配器。 */
    private boolean isIdj() {
        return api != null && api.replace("clan://", "/").contains("/idj/") && api.endsWith(".js");
    }

    private java.io.File idjDir() {
        java.io.File file = Path.local(api);
        return file == null ? null : file.getParentFile();
    }

    private <T> Future<T> submit(Callable<T> callable) {
        return executor.submit(callable);
    }

    private Object call(String func, Object... args) throws Exception {
        return submit(() -> Async.run(jsObject, func, args)).get().get();
    }

    @Override
    public void init(Context context, String extend) throws Exception {
        initializeJS();
        call("init", submit(() -> getExt(extend)).get());
    }

    @Override
    public String homeContent(boolean filter) throws Exception {
        return (String) call("home", filter);
    }

    @Override
    public String homeVideoContent() throws Exception {
        return (String) call("homeVod");
    }

    @Override
    public String categoryContent(String tid, String pg, boolean filter, HashMap<String, String> extend) throws Exception {
        JSObject obj = submit(() -> JSUtil.toObject(ctx, extend)).get();
        return (String) call("category", tid, pg, filter, obj);
    }

    @Override
    public String detailContent(List<String> ids) throws Exception {
        return (String) call("detail", ids.get(0));
    }

    @Override
    public String searchContent(String key, boolean quick) throws Exception {
        return (String) call("search", key, quick);
    }

    @Override
    public String searchContent(String key, boolean quick, String pg) throws Exception {
        return (String) call("search", key, quick, pg);
    }

    @Override
    public String playerContent(String flag, String id, List<String> vipFlags) throws Exception {
        JSArray array = submit(() -> JSUtil.toArray(ctx, vipFlags)).get();
        return (String) call("play", flag, id, array);
    }

    @Override
    public String liveContent(String url) throws Exception {
        return (String) call("live", url);
    }

    @Override
    public boolean manualVideoCheck() throws Exception {
        return (Boolean) call("sniffer");
    }

    @Override
    public boolean isVideoFormat(String url) throws Exception {
        return (Boolean) call("isVideo", url);
    }

    @Override
    public Object[] proxy(Map<String, String> params) throws Exception {
        return "catvod".equals(params.get("from")) ? proxy2(params) : proxy1(params);
    }

    @Override
    public String action(String action) throws Exception {
        return (String) call("action", action);
    }

    @Override
    public void destroy() {
        if (jsObject != null) {
            // init 早期失败时 jsObject 为空，跳过 destroy 以免 Async 的 NPE 噪声盖住真正的初始化错误
            try {
                call("destroy");
            } catch (Throwable e) {
                e.printStackTrace();
            }
        }
        try {
            releaseJS();
        } catch (Throwable e) {
            e.printStackTrace();
        } finally {
            executor.shutdownNow();
        }
    }

    private void releaseJS() throws Exception {
        submit(() -> {
            if (global != null) global.destroy();
            if (jsObject != null) jsObject.release();
            if (ctx != null) ctx.destroy();
            return null;
        }).get();
    }

    private void initializeJS() throws Exception {
        submit(() -> {
            createCtx();
            createFun();
            createObj();
            return null;
        }).get();
    }

    private void createCtx() {
        ctx = QuickJSContext.create();
        ctx.setConsole(new Console());
        ctx.evaluate(Asset.read("js/lib/http.js"));
        ctx.getGlobalObject().setProperty("local", Local.class);
        if (isIdj()) {
            java.io.File dir = idjDir();
            if (dir != null && dir.isDirectory()) {
                idjHost = IdjHost.create(dir);
                ctx.getGlobalObject().setProperty("__host", args -> idjHost.call(String.valueOf(args[0]), args.length > 1 && args[1] != null ? String.valueOf(args[1]) : "null"));
            }
        }
        ctx.setModuleLoader(new QuickJSContext.BytecodeModuleLoader() {
            @Override
            public String moduleNormalizeName(String baseModuleName, String moduleName) {
                return UriUtil.resolve(baseModuleName, moduleName);
            }

            @Override
            public byte[] getModuleBytecode(String moduleName) {
                return ctx.compileModule(modules.fetch(moduleName), moduleName);
            }
        });
    }

    private void createFun() {
        try {
            global = Global.create(ctx, executor);
            Class<?> clz = dex.loadClass("com.github.catvod.js.Function");
            clz.getDeclaredConstructor(QuickJSContext.class).newInstance(ctx);
        } catch (Throwable ignored) {
        }
        declareHostProxy();
    }

    /**
     * 部分源脚本用 __localhost/__sourceKey 判断宿主有没有本地代理，据此决定给直链还是自己拼代理地址。
     * 本机确实有本地代理，且现在能自己解 CENC（/cenc 端点），所以如实声明；
     * 不伪造 netStreamBody 这类需要宿主直接写响应体的通道。
     */
    private void declareHostProxy() {
        try {
            String key = siteKey == null || siteKey.isEmpty() ? "webhtv" : siteKey;
            String url = Proxy.getUrl(true);
            if (url == null || url.isEmpty()) url = "http://127.0.0.1:" + Proxy.getPort();
            ctx.evaluate("globalThis.__localhost=" + jsString(url) + ";globalThis.__sourceKey=" + jsString(key) + ";");
        } catch (Throwable ignored) {
        }
    }

    private static String jsString(@Nullable String value) {
        return "\"" + (value == null ? "" : value.replace("\\", "\\\\").replace("\"", "\\\"")) + "\"";
    }

    private void createObj() {
        String spider = "__JS_SPIDER__";
        String global = "globalThis." + spider;
        String content = modules.fetch(api);
        if (content == null) throw new IllegalStateException("JS source not found: " + api);
        if (isIdj()) {
            ctx.evaluate(Asset.read("js/lib/idj-prelude.js"));
            ctx.evaluate(content.replaceFirst("export\\s+default\\s*", "globalThis.__IDJ__ = "));
            ctx.evaluate(Asset.read("js/lib/idj-spider.js"));
            jsObject = (JSObject) ctx.getProperty(ctx.getGlobalObject(), spider);
            return;
        }
        cat = content.contains("__jsEvalReturn");
        ctx.evaluateModule(content.replace(spider, global), api);
        ctx.evaluateModule(String.format(Asset.read("js/lib/spider.js"), api));
        jsObject = (JSObject) ctx.getProperty(ctx.getGlobalObject(), spider);
    }

    private Object getExt(String ext) {
        if (!cat) return Json.isObj(ext) ? ctx.parse(ext) : ext;
        JSObject obj = ctx.createNewJSObject();
        obj.setProperty("stype", 3);
        obj.setProperty("skey", siteKey);
        if (!Json.isObj(ext)) obj.setProperty("ext", ext);
        else obj.setProperty("ext", (JSObject) ctx.parse(ext));
        return obj;
    }

    private Object[] proxy1(Map<String, String> params) throws Exception {
        JSObject obj = submit(() -> JSUtil.toObject(ctx, params)).get();
        JSArray proxy = (JSArray) call("proxy", obj);
        String json = submit(proxy::stringify).get();
        JSONArray array = new JSONArray(json);
        Map<String, String> headers = array.length() > 3 ? Json.toMap(array.optString(3)) : null;
        boolean base64 = array.length() > 4 && array.optInt(4) == 1;
        Object[] result = new Object[4];
        result[0] = array.optInt(0);
        result[1] = array.optString(1);
        result[2] = getStream(array.opt(2), base64);
        result[3] = headers;
        return result;
    }

    private Object[] proxy2(Map<String, String> params) throws Exception {
        return ProxyResponse.fromJson(callProxy2(params));
    }

    protected String callProxy2(Map<String, String> params) throws Exception {
        String url = params.get("url");
        String header = params.get("header");
        JSArray array = submit(() -> JSUtil.toArray(ctx, Arrays.asList(url.split("/")))).get();
        Object object = submit(() -> ctx.parse(header)).get();
        return (String) call("proxy", array, object);
    }

    private ByteArrayInputStream getStream(Object o, boolean base64) {
        if (o instanceof byte[]) {
            return new ByteArrayInputStream((byte[]) o);
        } else {
            String content = o.toString();
            if (base64 && content.contains("base64,")) content = content.split("base64,")[1];
            return new ByteArrayInputStream(base64 ? Util.decode(content) : content.getBytes());
        }
    }
}
