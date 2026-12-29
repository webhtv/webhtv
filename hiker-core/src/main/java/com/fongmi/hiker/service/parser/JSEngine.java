package com.fongmi.hiker.service.parser;

import android.content.pm.PackageManager;
import android.text.TextUtils;
import android.util.Base64;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONException;
import com.alibaba.fastjson.JSONObject;
import com.fongmi.hiker.cache.HikerCache;
import com.fongmi.hiker.compat.HikerEnv;
import com.fongmi.hiker.compat.HikerFiles;
import com.fongmi.hiker.compat.HikerHost;
import com.fongmi.hiker.compat.HikerLog;
import com.fongmi.hiker.constants.ArticleColTypeEnum;
import com.fongmi.hiker.constants.JSONPreFilter;
import com.fongmi.hiker.constants.UAEnum;
import com.fongmi.hiker.engine.HikerEngine;
import com.fongmi.hiker.model.MovieRule;
import com.fongmi.hiker.ui.home.model.ArticleList;
import com.fongmi.hiker.ui.home.model.ArticleListRule;
import com.fongmi.hiker.utils.FileUtil;
import com.fongmi.hiker.utils.HttpParser;
import com.fongmi.hiker.utils.M3u8Utils;
import com.fongmi.hiker.utils.RequireUtils;
import com.fongmi.hiker.utils.StringUtil;
import com.fongmi.hiker.utils.Utils;
import com.fongmi.hiker.utils.encrypt.AesUtil;
import com.fongmi.hiker.utils.encrypt.rsa.RSAEncrypt;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.select.Elements;
import org.mozilla.javascript.BaseFunction;
import org.mozilla.javascript.ConsString;
import org.mozilla.javascript.Context;
import org.mozilla.javascript.ContextFactory;
import org.mozilla.javascript.IdFunctionObject;
import org.mozilla.javascript.IdScriptableObject;
import org.mozilla.javascript.ImporterTopLevel;
import org.mozilla.javascript.JavaScriptException;
import org.mozilla.javascript.NativeArray;
import org.mozilla.javascript.NativeJavaObject;
import org.mozilla.javascript.NativeObject;
import org.mozilla.javascript.NativeJSON;
import org.mozilla.javascript.RhinoException;
import org.mozilla.javascript.Scriptable;
import org.mozilla.javascript.ScriptableObject;
import org.mozilla.javascript.Undefined;
import org.w3c.dom.NodeList;

import java.io.ByteArrayInputStream;
import dalvik.system.DexClassLoader;

import java.io.File;
import java.io.IOException;
import java.lang.annotation.Annotation;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingDeque;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.xpath.XPath;
import javax.xml.xpath.XPathConstants;
import javax.xml.xpath.XPathFactory;

/**
 * 海阔视界 JS 引擎（照搬自 hiker 的 service/parser/JSEngine）。
 *
 * <p>保留范围：脚本执行桥（Rhino 反射注入 102 个 API 的机制）、规则/预置规则解析、首页/详情解析、
 * 抓取（fetch/request/post 系列）、DOM（pdfh/pdfa/pd、xpath）、变量与结果回传。
 * 移除范围（webhtv 无对应宿主能力，或不适用电视端）：publish/ui、云剪贴板与规则导入服务、
 * 账号鉴权、下载、订阅、条目增删改这类界面操作、aes/rsa 加解密、m3u8 缓存下载、require 模块。
 */
public class JSEngine {
    static {
        ContextFactory.initGlobal(new ContextFactory() {
            @Override
            protected Context makeContext() {
                Context context = super.makeContext();
                context.setLanguageVersion(Context.VERSION_ES6);
                context.setOptimizationLevel(-1);
                return context;
            }
        });
    }

    private static final String TAG = "JSEngine";
    private Class clazz;
    private String allFunctions = "";
    private volatile static JSEngine engine;
    private Map<String, String> varMap = new HashMap<>();
    /** 「源码复用」作用域内的请求缓存（方法+地址+body+头 → 响应正文）；null 表示没开。 */
    private Map<String, String> sourceReuse;
    private int sourceReuseHits;
    private final java.util.concurrent.atomic.AtomicInteger refreshPageCount = new java.util.concurrent.atomic.AtomicInteger();
    private Map<String, OnFindCallBack<?>> callbackMap = new ConcurrentHashMap<>();
    private Map<String, String> resCodeMap = new ConcurrentHashMap<>();
    /** 规则标题 -> 规则 JSON：require('hiker://page/xx') 要按当前规则查它的 pages 表。 */
    private final Map<String, String> ruleJsonMap = new ConcurrentHashMap<>();
    private String jsPlugin;
    private String jsLazyPlugin;
    /** hiker 内置 CryptoJS 库源码（assets/aes.js），由 {@link #getCryptoJS()} 按需读一次。 */
    private String cryptoJs;
    private List<String> logs = new ArrayList<>();
    public static final String AES_DEFAULT_KEY = "1234567890kkkk";

    private boolean traceLog;
    private List<String> methodList;
    private List<ClassLoader> classloaders;

    private JSEngine() {
        this.clazz = JSEngine.class;
        methodList = new ArrayList<>();
        allFunctions = String.format(getAllFunctions(), clazz.getName()) +
                "\n var MY_UA = JSON.parse(getUaObject());" +
                "\n var MOBILE_UA =  MY_UA.mobileUa;" +
                "\n var PC_UA = MY_UA.pcUa" +
                // Hikerurl.js 就是 hiker 里 eval(getJsPlugin()) 注入的 $（$.toString/.lazyRule/.fn 都在里面）；
                // 读不到 asset 时它会是空串，规则里 $.require(...) 就整段 ReferenceError，所以这里必须兜底：
                // 先保证 $ 存在，再把 require/fetch/post 挂上去，语义与 hiker 的插件保持一致。
                "\n try { eval(getJsPlugin()); } catch (e) { __hiker_plugin_error = e + ''; }" +
                "\n if (typeof $ === 'undefined') { $ = {}; }" +
                // hiker 的 $ 上还有一个共享命名空间 exports：页面里写 $.exports.Category = function…，
                // 另一个页面 eval 完再用 $.exports.Category(...)。没有这个对象就会报
                // “无法将 undefined 的属性 Category 设置为 function”，整页解析直接失败（顺丰就是这情况）。
                "\n if (!$.exports) { $.exports = {}; }" +
                "\n try { $.require = require; $.fetch = fetch; $.post = post; } catch (e) {}" +
                // $ 的 image()/input()/confirm()/select()/x5Lazy()/webLazy()/b64() 与 $.type/$.stringify/$.hiker
                // 都在 assets/Hikerurl.js 里（见 getJsPlugin）：$ 只有一份实现，宿主不再另打补丁。
                // 手册 help_js.json 列出的域内对象：应用名、storage0（存 JSON）、window0（atob/btoa）、
                // _base64（字节编解码）、config/initConfig（规则配置）、http（ajax 风格封装）。
                "\n var MY_NAME = '海阔视界';" +
                "\n var storage0 = { putMyVar: putMyVar, getMyVar: getMyVar, putVar: putVar, getVar: getVar," +
                " setItem: setItem, getItem: getItem, setPublicItem: setPublicItem, getPublicItem: getPublicItem };" +
                "\n var window0 = { atob: atob, btoa: btoa };" +
                // 8.83 的 plugin.js 把 console 直接映射到宿主 log；规则里 console.log 用得很多，
                // 没有这个对象就是「找不到对象 console」，整页失败。
                "\n var console = { log: log, info: log, warn: log, error: log, debug: log, clear: function () {} };" +
                // 手册里的 _base64 就是 android.util.Base64 本体（v6 的 $、plugin.js、探色这类解密脚本
                // 都直接点 _base64.NO_WRAP / _base64.decode / _base64.encodeToString）。原来给的是只有几个
                // 常量的小对象，点 decode 就「找不到函数」。取不到类时才回落常量表（那时脚本只能读常量）。
                "\n var _base64; try { _base64 = Packages.android.util.Base64; } catch (__b64err) {" +
                "\n   _base64 = { DEFAULT: 0, NO_PADDING: 1, NO_WRAP: 2, CRLF: 4, URL_SAFE: 8," +
                " decode: decodeToString, decodeToString: decodeToString, encodeToString: encodeToString }; }" +
                // 8.83 的 initConfig 是「读持久化的 initConfig → 合并入参 → 写回」：config 必须跨页保留，
                // 否则规则第一页 initConfig({...})、下一页 config.x 就没了（plugin.js 里正是这套）。
                // 8.83 的规则/plugin.js 直接写 FileUtil.toBytes(input)（crypto-java.js 也用它）；
                // 宿主侧已有同名兼容类，这里把类对象挂成同名全局，脚本才点得到方法。
                // 取不到类就留 null（规则里 typeof 判断不会炸，比整个前言 eval 失败强）。
                "\n var FileUtil = null, java = Packages.java;" +
                "\n try { FileUtil = Packages.com.example.hikerview.utils.FileUtil; } catch (__fuer) {}" +
                "\n var config = {};" +
                "\n function initConfig(o) {" +
                "\n   var stored = '{}';" +
                "\n   try { stored = getMyVar('initConfig', '{}') || '{}'; } catch (e) {}" +
                "\n   try { config = JSON.parse(stored); } catch (e) { config = {}; }" +
                "\n   if (o) { for (var k in o) config[k] = o[k]; }" +
                "\n   try { putMyVar('initConfig', JSON.stringify(config)); } catch (e) {}" +
                "\n   return config;" +
                "\n }" +
                "\n function __hikerHttp(url, opt, method) {" +
                "\n   var st = { url: url, opt: opt || {}, method: method || 'GET', h: {}, ok: null, err: null };" +
                "\n   var api = {" +
                "\n     headers: function (h) { st.h = h || {}; return api; }," +
                "\n     success: function (f) { st.ok = f; return api; }," +
                "\n     error: function (f) { st.err = f; return api; }," +
                "\n     start: function () {" +
                "\n       var o = {}, k, hh = {};" +
                "\n       for (k in st.opt) o[k] = st.opt[k];" +
                "\n       for (k in (o.headers || {})) hh[k] = o.headers[k];" +
                "\n       for (k in st.h) hh[k] = st.h[k];" +
                "\n       o.headers = hh; o.method = st.method;" +
                "\n       try { var r = fetch(st.url, o); try { r = JSON.parse(r); } catch (e) {} if (st.ok) st.ok(r); }" +
                "\n       catch (e) { if (st.err) st.err(e + ''); }" +
                "\n       return { fetch: function (u, x) { return __hikerHttp(u, x, 'GET'); }," +
                "\n                post: function (u, x) { return __hikerHttp(u, x, 'POST'); }," +
                "\n                request: function (u, x) { return __hikerHttp(u, x, 'POST'); } };" +
                "\n     }" +
                "\n   };" +
                "\n   return api;" +
                "\n }" +
                "\n var http = { fetch: function (u, o) { return __hikerHttp(u, o, 'GET'); }," +
                "\n              post: function (u, o) { return __hikerHttp(u, o, 'POST'); }," +
                "\n              request: function (u, o) { return __hikerHttp(u, o, 'POST'); } };" +
                // 手册「RC4加解密」：rc4.encode(data, key, charset) / rc4.decode(...)，字符集统一按 UTF-8 处理。
                "\n var rc4 = (function () {" +
                "\n   function bytes(s) { var r = [], t = unescape(encodeURIComponent(s == null ? '' : s));" +
                "\n     for (var i = 0; i < t.length; i++) r.push(t.charCodeAt(i)); return r; }" +
                "\n   function str(b) { var t = ''; for (var i = 0; i < b.length; i++) t += String.fromCharCode(b[i]);" +
                "\n     try { return decodeURIComponent(escape(t)); } catch (e) { return t; } }" +
                "\n   function run(data, key) {" +
                "\n     var s = [], j = 0, out = [], kb = bytes(key), db = bytes(data), i, tmp;" +
                "\n     for (i = 0; i < 256; i++) s[i] = i;" +
                "\n     for (i = 0; i < 256; i++) { j = (j + s[i] + kb[i % kb.length]) & 255; tmp = s[i]; s[i] = s[j]; s[j] = tmp; }" +
                "\n     var x = 0, y = 0;" +
                "\n     for (i = 0; i < db.length; i++) { x = (x + 1) & 255; y = (y + s[x]) & 255;" +
                "\n       tmp = s[x]; s[x] = s[y]; s[y] = tmp; out.push(db[i] ^ s[(s[x] + s[y]) & 255]); }" +
                "\n     return out;" +
                "\n   }" +
                "\n   return { encode: function (d, k) { return str(run(d, k)); }," +
                "\n            decode: function (d, k) { return str(run(d, k)); } };" +
                "\n })();";
        updateTraceLog();
        classloaders = new ArrayList<>();
    }

    public boolean isTraceLog() {
        return traceLog;
    }

    public void updateTraceLog() {
        traceLog = HikerEnv.isTraceLog();
    }

    public List<String> getLogs() {
        return logs;
    }

    public static JSEngine getInstance() {
        if (engine == null) {
            synchronized (JSEngine.class) {
                if (engine == null) {
                    engine = new JSEngine();
                }
            }
        }
        return engine;
    }

    public void parseStr(String input, String js, MovieRule movieRule, OnFindCallBack<String> callBack) {
        String callbackKey = HikerEnv.uuid();
        callbackMap.put(callbackKey, callBack);
        resCodeMap.put(callbackKey, input);
        try {
            runScript(getMyCallbackKey(callbackKey) + getMyType("string") + getMyPage(1) + getMyEnv(null) + getMyRule(movieRule) + getMyJs(js), callbackKey);
        } catch (Exception e) {
            setError("运行出错：" + e.getMessage(), callbackKey, JSON.toJSON(movieRule));
            HikerLog.e(e, "parseStr: ");
        }
    }

    public void parseHome(String url, String input, ArticleListRule articleListRule, String js, Map<String, Object> injectMap, OnFindCallBack<List<ArticleList>> callBack) {
        parsePage("home", url, input, articleListRule, js, injectMap, callBack);
    }

    /**
     * 搜索页解析：与首页同一套页面规则，但 MY_TYPE 必须是 {@code search}，
     * 关键词走 {@code MY_KEYWORD}（手册：仅在搜索页面可用），页码恒为 1。
     */
    public void parseSearch(String url, String input, ArticleListRule articleListRule, String js, Map<String, Object> injectMap, OnFindCallBack<List<ArticleList>> callBack) {
        if (articleListRule != null) articleListRule.setPage(1);
        parsePage("search", url, input, articleListRule, js, injectMap, callBack);
    }

    private void parsePage(String type, String url, String input, ArticleListRule articleListRule, String js, Map<String, Object> injectMap, OnFindCallBack<List<ArticleList>> callBack) {
        String callbackKey = HikerEnv.uuid();
        callbackMap.put(callbackKey, callBack);
        resCodeMap.put(callbackKey, input);
        rememberRule(articleListRule);
        try {
            runScript("\n" + getMyRule(articleListRule)
                    + generateInjectMap(injectMap)
                    + generateMyParams(articleListRule.getParams())
                    + getMyPage(articleListRule.getPage())
                    + getMyEnv(articleListRule)
                    + getMyType(type) + getMyCallbackKey(callbackKey) + getMyUrl(url) + getMyJs(js), callbackKey);
        } catch (Exception e) {
            setError("运行出错：" + e.getMessage(), callbackKey, JSON.toJSON(articleListRule));
            HikerLog.e(e, "parsePage[" + type + "]: ");
        }
    }

    public void parsePreRule(ArticleListRule articleListRule) {
        parsePreRule(articleListRule, false);
    }

    public void parsePreRule(ArticleListRule articleListRule, boolean isCustomCatchError) {
        String callbackKey = HikerEnv.uuid();
        rememberRule(articleListRule);
        try {
            runScript(getMyCallbackKey(callbackKey) + getMyType("preHome")
                    + getMyRule(articleListRule)
                    + generateMyParams(articleListRule.getParams())
                    + articleListRule.getPreRule(), callbackKey);
        } catch (Exception e) {
            HikerLog.e(e, "parsePreRule: ");
            if (!isCustomCatchError) {
                setError("运行出错：" + e.getMessage(), callbackKey, JSON.toJSON(articleListRule));
            } else {
                throw e;
            }
        }
    }

    public String evalJS(String jsStr, String input) {
        return evalJS(jsStr, input, true);
    }

    public String evalJS(String jsStr, String input, boolean decodeConflict) {
        return evalJS(jsStr, input, decodeConflict, null);
    }

    /**
     * 带规则上下文执行一段 JS。{@code @lazyRule=} 这类「点击脚本」必须走这个入口：
     * 手册里的 LazyRuleParser 是把 {@code JSEngine.getMyRule(rule)} 拼在脚本前面跑的，
     * 脚本里的 {@code putMyVar('cls', …)} 才会落在「当前这条规则」的变量域里。
     * 宿主若按无规则跑，MY_TICKET 是空串，变量落到 {@code "@cls"} 这种无主 key 上，
     * 紧接着按规则重跑页面时读的是 {@code "规则名@cls"}，永远读不到——
     * 现象就是点了分类没反应、点换线路不出新线路（4K影视、FoFo 都是这个症状）。
     */
    public String evalJS(String jsStr, String input, ArticleListRule rule) {
        return evalJS(jsStr, input, true, rule);
    }

    public String evalJS(String jsStr, String input, boolean decodeConflict, Object rule) {
        //运行js = allFunctions + js
        String ru = jsStr.contains("const my_rule = '") ? "" : getMyRule(rule);
        String js = getMyInput(input) + ru + getMyType("eval") + getMyPage(1) + getMyEnv(null) + getMyCallbackKey(HikerEnv.uuid());
        if (decodeConflict) {
            js = js + StringUtil.decodeConflictStr(jsStr);
        } else {
            js = js + jsStr;
        }
        js = allFunctions + "\n" + getReplaceJS(js);
        org.mozilla.javascript.Context rhino = org.mozilla.javascript.Context.enter();
        initRhino(rhino);
        try {
            Scriptable scope = rhino.initStandardObjects();
            ImporterTopLevel.init(rhino, scope, false);
            
            ScriptableObject.putProperty(scope, "javaContext", org.mozilla.javascript.Context.javaToJS(this, scope));//配置属性 javaContext:当前类JSEngine的上下文
            ScriptableObject.putProperty(scope, "javaLoader", org.mozilla.javascript.Context.javaToJS(clazz.getClassLoader(), scope));//配置属性 javaLoader:当前类的JSEngine的类加载器
            Object re = rhino.evaluateString(scope, js, clazz.getSimpleName(), 1, null);
            if (re instanceof String) {
                return (String) re;
            } else if (re instanceof Undefined) {
                return "undefined";
            } else if (re instanceof Scriptable) {
                // 脚本直接 `return {urls:[…],names:[…],headers:[…]}` 时，`re + ""` 只会给出
                // "[object Object]"。海阔的末层解析就是这种写法（咸鱼影视 的集地址
                // `…/index.m3u8@lazyRule=function(u,n){return {urls:[u],names:[n],headers:[{Referer,User-Agent}]}}`），
                // 本体拿到的是这段播放数据、按 urls/names/headers 起播；转成 "[object Object]"
                // 就成了一条非法地址，播放器只能报「播放地址加载失败」（日志实证：
                // player lazyRule 解析出地址 url=[object Object]）。
                // 所以对象/数组一律序列化成 JSON 再交出去，上层的播放数据解析（PlayListParser）
                // 本来就会按 urls/names/headers 拆。
                try {
                    Object json = NativeJSON.stringify(rhino, scope, re, null, null);
                    if (json != null && !(json instanceof Undefined)) {
                        String text = String.valueOf(json);
                        if (!TextUtils.isEmpty(text) && !"null".equals(text)) return text;
                    }
                } catch (Exception ignored) {
                    // 序列化不了（含 Java 对象、循环引用等）就退回老做法，不影响别的规则
                }
                return re + "";
            } else {
                return re + "";
            }
        } catch (Exception e) {
            // 之前把 "error:xxx" 当结果返回：规则会把错误文本当数据继续用，而且日志里查不到原因。
            // 现在统一记一条带上下文的应用日志（走宿主调试日志），结果返回空串，让上层按"没取到"处理。
            HikerLog.e("JS 执行失败 input=%s js=%s err=%s", input, preview(jsStr), describeError(e));
            return "";
        } finally {
            org.mozilla.javascript.Context.exit();
        }
    }

    /** 日志里看规则/地址/代码片段用：JS 太长只留开头，异常带上位置信息。 */
    private static String preview(String js) {
        if (js == null) return "";
        String one = js.replace('\n', ' ').trim();
        return one.length() <= 160 ? one : one.substring(0, 160) + "…";
    }

    private static String describeError(Throwable e) {
        if (e instanceof org.mozilla.javascript.RhinoException) {
            org.mozilla.javascript.RhinoException re = (org.mozilla.javascript.RhinoException) e;
            return re.details() + " @" + re.lineNumber() + ":" + re.columnNumber() + " " + re.sourceName();
        }
        return e.toString();
    }

    private void initRhino(org.mozilla.javascript.Context rhino) {
        rhino.setOptimizationLevel(-1);
        rhino.setLanguageVersion(200);
    }

    private void runScript(String js, String callbackKey) {
        runScript(js, callbackKey, false);
    }

    private void runScript(String js, String callbackKey, boolean isCustomCatchError) {
        String runJSStr = allFunctions + "\n" + getReplaceJS(js);//运行js = allFunctions + js
        org.mozilla.javascript.Context rhino = org.mozilla.javascript.Context.enter();
        initRhino(rhino);
        try {
            Scriptable scope = rhino.initStandardObjects();
            ImporterTopLevel.init(rhino, scope, false);
            
            ScriptableObject.putProperty(scope, "javaContext", org.mozilla.javascript.Context.javaToJS(this, scope));//配置属性 javaContext:当前类JSEngine的上下文
            ScriptableObject.putProperty(scope, "javaLoader", org.mozilla.javascript.Context.javaToJS(clazz.getClassLoader(), scope));//配置属性 javaLoader:当前类的JSEngine的类加载器
            rhino.evaluateString(scope, runJSStr, clazz.getSimpleName(), 1, null);
        } catch (Exception e) {
            if (!isCustomCatchError) {
                setError("JS编译出错：" + e.getMessage(), callbackKey, new JSONObject());
            } else {
                throw e;
            }
        } finally {
            org.mozilla.javascript.Context.exit();
            try {
                if (!StringUtil.isEmpty(callbackKey)) {
                    resCodeMap.remove(callbackKey);
                    callbackMap.remove(callbackKey);
                }
            } catch (Exception e) {
                e.printStackTrace();
            }
        }
    }

    private String getMyJs(String js) {
        return js.replaceFirst("js:", "");
    }

    private String getMyInput(String input) {
        return "var input = '" + Utils.escapeJavaScriptString(input) + "';\n";
    }

    private String getMyCallbackKey(String callbackKey) {
        return "var CALLBACK_KEY = '" + callbackKey + "';\n";
    }

    private String getMyUrl(String url) {
        if (url == null) {
            url = "";
        }
        String url0 = Utils.escapeJavaScriptString(url);
        return "var MY_URL = '" + url0 + "';\n" + "var MY_HOME = '" + StringUtil.getHome(url0) + "';\n";
    }

    private String getMyType(String type) {
        return "var MY_TYPE = '" + type + "';\n";
    }

    /**
     * hiker 的 {@code MY_PAGE}：当前页数，第一页为 1。
     * 规则里普遍写 {@code if (MY_PAGE === 1)}（严格等于数字），所以这里必须注入数字而不是字符串，
     * 缺了它首页脚本会直接抛 ReferenceError，分类和列表全空。
     */
    private String getMyPage(int page) {
        return "var MY_PAGE = " + (page < 1 ? 1 : page) + ";\n";
    }

    /**
     * 手册「JS域内变量」一节里的环境变量：分类/排序/地区/年代与关键词。
     * 宿主还没有筛选条，排序/地区/年代固定给空串（等于海阔"未选择"时的取值），
     * 但变量本身必须存在——规则里直接读它们，缺了就是 ReferenceError。
     */
    private String getMyEnv(ArticleListRule rule) {
        return jsVar("MY_CLASS_NAME", rule == null ? "" : rule.getEnv("MY_CLASS_NAME"))
                + jsVar("MY_CLASS_URL", rule == null ? "" : rule.getEnv("MY_CLASS_URL"))
                + jsVar("MY_SORT_NAME", rule == null ? "" : rule.getEnv("MY_SORT_NAME"))
                + jsVar("MY_SORT_URL", rule == null ? "" : rule.getEnv("MY_SORT_URL"))
                + jsVar("MY_AREA_NAME", rule == null ? "" : rule.getEnv("MY_AREA_NAME"))
                + jsVar("MY_AREA_URL", rule == null ? "" : rule.getEnv("MY_AREA_URL"))
                + jsVar("MY_YEAR_NAME", rule == null ? "" : rule.getEnv("MY_YEAR_NAME"))
                + jsVar("MY_YEAR_URL", rule == null ? "" : rule.getEnv("MY_YEAR_URL"))
                + jsVar("MY_KEYWORD", rule == null ? "" : rule.getEnv("MY_KEYWORD"));
    }

    private String jsVar(String name, String value) {
        return "var " + name + " = '" + Utils.escapeJavaScriptString(value == null ? "" : value) + "';\n";
    }

    public static String getMyRule(Object rule) {
        String ruleTitle = "";
        String displayName = null;
        if (rule instanceof ArticleListRule) {
            ruleTitle = ((ArticleListRule) rule).getTitle();
            displayName = ((ArticleListRule) rule).getDisplayName();
        } else if (rule instanceof MovieRule) {
            ruleTitle = ((MovieRule) rule).getTitle();
            displayName = ((MovieRule) rule).getDisplayName();
        }
        return "const my_rule = '" + Utils.escapeJavaScriptString(JSON.toJSONString(rule, JSONPreFilter.getSimpleFilter()))
                + "';\n const MY_RULE = JSON.parse(my_rule);\n " +
                (StringUtil.isNotEmpty(displayName) ? "const _displayName = '" + Utils.escapeJavaScriptString(displayName) + "';\n" : "") +
                "const MY_TICKET = '"
                + Utils.escapeJavaScriptString(generateTicket(ruleTitle)) + "';\n"
                // 8.83 里这两个是 plugin.js 依赖的宿主全局：_globalMap 是跨页共享的 HashMap，
                // FROM_HISTORY 标记「这页是从历史进来的」。宿主没有 plugin.js，也要让写这两个名字的
                // 规则/片段拿到东西，否则直接 ReferenceError 把整页带走。
                + "if (typeof _globalMap === 'undefined') { var _globalMap = {}; }\n"
                + "if (typeof FROM_HISTORY === 'undefined') { var FROM_HISTORY = false; }\n"
                // lazyPlugin（plugin.js）只作可选增强：注入失败不能牵连整页，所以包一层并留痕
                + "try { eval(getJsLazyPlugin()); } catch (e) { log('lazyPlugin 注入失败：' + e); }\n";
    }

    private static String generateInjectMap(Map<String, Object> injectMap) {
        String js = "";
        if (injectMap == null) {
            return js;
        }
        for (Map.Entry<String, Object> entry : injectMap.entrySet()) {
            Object value = entry.getValue();
            js = js + "const " + entry.getKey() + " = ";
            if (value instanceof String) {
                js = js + "'" + Utils.escapeJavaScriptString((String) value) + "';\n";
            } else if (value == null) {
                js = js + "null;\n";
            } else if (value instanceof Integer || value instanceof Float || value instanceof Boolean) {
                js = js + value + ";\n";
            } else {
                js = js + "JSON.parse('" + Utils.escapeJavaScriptString(JSON.toJSONString(value)) + "');\n";
            }
        }
        return js;
    }

    private static String generateTicket(String ruleTitle) {
        if (StringUtil.isEmpty(ruleTitle)) {
            return ruleTitle;
        }
        String uuid = HikerEnv.uuid();
        HikerCache.put(uuid, ruleTitle);
        return uuid;
    }

    private static String getRuleTitle(String ticket) {
        if (StringUtil.isEmpty(ticket)) {
            return ticket;
        }
        String title = HikerCache.get(ticket);
        return StringUtil.isEmpty(title) ? ticket : title;
    }

    private String generateMyParams(String params) {
        if (StringUtil.isEmpty(params)) {
            return "var MY_PARAMS = {};\n";
        }
        return "var _my_params = '" + Utils.escapeJavaScriptString(params) + "';\n var MY_PARAMS = JSON.parse(_my_params);\n";
    }

    public String generateMY(String var, String value) {
        if (value == null) {
            return "var " + var + " = null;\n";
        }
        return "var " + var + " = '" + Utils.escapeJavaScriptString(value) + "';\n";
    }

    private String getDomScripts(String s) {
        if (TextUtils.isEmpty(s)) {
            return "";
        }
        if (s.startsWith("[") || s.startsWith("{")) {
            return "";
        }
        Document doc = Jsoup.parse(s);
        if (doc == null) {
            return "";
        }
        Elements elements = doc.getElementsByTag("script");
        if (elements == null || elements.size() < 1) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (Element element : elements) {
            if (sb.length() != 0)
                sb.append("\n");
            sb.append(wrapTryScript(element.html()));
        }
        return sb.toString();
    }

    private String wrapTryScript(String script) {
        // 页面内联脚本报错不能静默：规则靠它们拼页面变量，吞掉后只能看到"页面没数据"。
        return "try {" + script + "}catch(err){" +
                "try{log('页面脚本报错: '+err)}catch(e2){}" +
                "}";
    }

    @JSAnnotation(returnType = ReturnType.STRING, alias = "getCode")
    public String getResCode(@Parameter("callbackKey") Object callbackKey) {
        return resCodeMap.get((String) argsNativeObjectAdjust(callbackKey));
    }

    @JSAnnotation(returnType = ReturnType.STRING)
    public String getUrl(@Parameter("urlKey") Object urlKey) {
        return (String) argsNativeObjectAdjust(urlKey);
    }

    @JSAnnotation(returnType = ReturnType.STRING)
    public Object getParam(@Parameter("key") Object key, @Parameter("defaultValue") Object defaultValue, @Parameter("urlKey") Object urlKey) {
        Map<String, String> paramsMap = HttpParser.getParamsByUrl((String) argsNativeObjectAdjust(urlKey));
        String k = (String) argsNativeObjectAdjust(key);
        if (isUndefined(defaultValue)) {
            defaultValue = Undefined.instance;
        }
        return paramsMap.containsKey(k) ? StringUtil.decodeConflictStr(paramsMap.get(k)) : defaultValue;
    }

    @JSAnnotation(returnType = ReturnType.STRING)
    public String getJsPlugin() {
        if (jsPlugin == null) {
            // 优先取 assets/Hikerurl.js：$ 的实现只有这一份，改它就能同时改到所有规则页，
            // 而且能用 node --check 先验语法。取不到（极端裁剪包）再回落 Java 内置的那份 v2。
            String asset = null;
            try {
                asset = HikerEnv.assetString("Hikerurl.js", true);
            } catch (Throwable e) {
                // 资产读不到就回落内置那份，别让 $ 缺失把整页带走
                HikerLog.e("读取 assets/Hikerurl.js 失败：%s", e.getMessage());
            }
            jsPlugin = StringUtil.isEmpty(asset) ? HikerUrlJs.code() : asset;
            HikerLog.d("jsPlugin len=%d from=%s", jsPlugin == null ? 0 : jsPlugin.length(),
                    StringUtil.isEmpty(asset) ? "java" : "asset");
        }
        return jsPlugin;
    }

    @JSAnnotation(returnType = ReturnType.STRING)
    public String getVar(@Parameter("o") Object o, @Parameter("defaultVal") Object defaultVal) {
        Object res = argsNativeObjectAdjust(o);
        Object val = "";
        if (defaultVal != null) {
            val = argsNativeObjectAdjust(defaultVal);
        }
        if (val == null || isUndefined(val)) {
            val = "";
        }
        if (!(res instanceof String)) {
            return (String) val;
        }
        String name = (String) res;
        if (varMap.containsKey(name)) {
            HikerLog.d("getVar: " + name + "===" + varMap.get(name));
            return varMap.get(name);
        }
        return (String) val;
    }

    private boolean isUndefined(Object input) {
        if ("undefined".equals(input)) {
            return true;
        }
        return Undefined.isUndefined(input);
    }

    public void putVar(Object o) {
        putVar(o, null);
    }

    @JSAnnotation
    public void putVar(@Parameter("o") Object o, @Parameter("o2") Object o2) {
        Object res = argsNativeObjectAdjust(o);
        Object oo2 = argsNativeObjectAdjust(o2);
        if (oo2 != null && !isUndefined(oo2) && res instanceof String) {
            if (!(oo2 instanceof String)) {
                oo2 = JSON.toJSONString(oo2);
            }
            putVar2(res, oo2);
            return;
        }
        if (!(res instanceof JSONObject)) {
            return;
        }
        JSONObject map = (JSONObject) res;
        varMap.put(map.getString("key"), map.getString("value"));
    }

    /**
     * 规则变量表快照。详情页为了把「换线路」按钮枚举成宿主线路，会临时代跑这些按钮的点击脚本
     * （脚本里写状态变量 + refreshPage），跑完必须还原，否则用户回到这一页看到的是最后一条线路。
     */
    public Map<String, String> snapshotVars() {
        return new HashMap<>(varMap);
    }

    /**
     * 开启「源码复用」：同一次请求（方法+地址+body+头）只真正抓一次。
     * 详情页枚举线路时会拿同一张详情页反复跑脚本，规则通常每次都 getResCode 同一地址，
     * 不开复用就会对同一个页面重复请求 N 次。用完必须 {@link #endSourceReuse()} 关掉。
     */
    public void beginSourceReuse() {
        if (sourceReuse == null) {
            sourceReuse = new HashMap<>();
            sourceReuseHits = 0;
        }
    }

    public void endSourceReuse() {
        if (sourceReuse == null) return;
        HikerLog.d("源码复用结束：命中 %d 次，缓存 %d 条", sourceReuseHits, sourceReuse.size());
        sourceReuse = null;
        sourceReuseHits = 0;
    }

    /** 当前是否处在源码复用作用域里（宿主层抓页面也要走同一份缓存）。 */
    public boolean inSourceReuse() {
        return sourceReuse != null;
    }

    /** 复用作用域内取缓存：命中返回源码，未命中返回 null（调用方自己决定是否真的请求）。 */
    public String reuseGet(String key) {
        if (sourceReuse == null || key == null) return null;
        String cached = sourceReuse.get(key);
        if (cached != null) sourceReuseHits++;
        return cached;
    }

    /** 复用作用域内写缓存：空结果不写，给规则自己的兜底请求留机会。 */
    public void reusePut(String key, String value) {
        if (sourceReuse == null || key == null || StringUtil.isEmpty(value)) return;
        sourceReuse.put(key, value);
    }

    /** 请求指纹：方法 + 地址 + body + 头都参与，不同请求不会互相顶掉。 */
    private String sourceKey(String url, Map<String, Object> op) {
        if (op == null) return url;
        String method = op.get("method") == null ? "GET" : String.valueOf(op.get("method")).toUpperCase();
        Object body = op.get("body");
        String bodyText = body == null ? "" : String.valueOf(argsNativeObjectAdjust(body));
        Object headers = op.get("headers");
        String headerText = "";
        if (headers instanceof Map) {
            java.util.TreeMap<String, String> sorted = new java.util.TreeMap<>();
            for (Object entryObj : ((Map<?, ?>) headers).entrySet()) {
                Map.Entry<?, ?> entry = (Map.Entry<?, ?>) entryObj;
                if (entry.getKey() == null) continue;
                sorted.put(String.valueOf(entry.getKey()).toLowerCase(), String.valueOf(entry.getValue()));
            }
            headerText = sorted.toString();
        }
        return method + "\n" + url + "\n" + bodyText + "\n" + headerText;
    }

    public void restoreVars(Map<String, String> snapshot) {
        if (snapshot == null) return;
        varMap.clear();
        varMap.putAll(snapshot);
    }

    @JSAnnotation
    public void clearVar(@Parameter("o") Object o) {
        Object oo1 = argsNativeObjectAdjust(o);
        if (!(oo1 instanceof String)) {
            return;
        }
        String str = (String) oo1;
        varMap.remove(str);
    }

    @JSAnnotation
    public void putVar2(@Parameter("o1") Object o1, @Parameter("o2") Object o2) {
        Object oo1 = argsNativeObjectAdjust(o1);
        Object oo2 = argsNativeObjectAdjust(o2);
        if (!(oo1 instanceof String)) {
            return;
        }
        if (!(oo2 instanceof String)) {
            oo2 = JSON.toJSONString(oo2);
        }
        String str = (String) oo1;
        if (StringUtil.isEmpty(str)) {
            return;
        }
        String code = (String) oo2;
        // 变量被谁改掉要留痕：规则脚本常拿 putMyVar 当页面状态（分类 id、页码），
        // 出问题时只看到「点了分类内容没变」，无法判断是自己点错了还是别处又把它写回去了。
        // 只在值真的变化时记一条，不刷屏。
        String previous = varMap.put(str, code);
        if (!code.equals(previous)) {
            HikerLog.d("putVar change %s: %s -> %s", str,
                    previous == null ? "(未设置)" : briefVar(previous), briefVar(code));
        }
    }

    /** 变量值可能是一整段 HTML，日志只留开头，够判断是谁写的就行。 */
    private static String briefVar(String value) {
        if (value == null) return "";
        return value.length() <= 60 ? value : value.substring(0, 60) + "…(" + value.length() + ")";
    }

    @JSAnnotation(returnType = ReturnType.STRING)
    public String base64Decode(@Parameter("o1") Object o1) {
        Object oo1 = argsNativeObjectAdjust(o1);
        if (!(oo1 instanceof String)) {
            return "";
        }
        return new String(Base64.decode((String) oo1, Base64.NO_WRAP));
    }

    @JSAnnotation(returnType = ReturnType.STRING)
    public String base64Encode(@Parameter("o1") Object o1) {
        Object oo1 = argsNativeObjectAdjust(o1);
        if (!(oo1 instanceof String)) {
            return "";
        }
        return new String(Base64.encode(((String) oo1).getBytes(), Base64.NO_WRAP));
    }

    /**
     * 海阔 8.83 {@code toast(str, ruleTitleKey)}：8.83 里 toast 不带别名、另有独立的 refresh，
     * 所以这里必须让 JS 名就是 toast（第二参数 ruleTitleKey 只用于权限判定，宿主忽略）。
     * 之前误挂 alias="refresh" 会和真 refresh 抢同一个 JS 名，规则里的 toast 失效、refresh 反而弹 toast。
     */
    @JSAnnotation
    public void toast(@Parameter("str") Object str, @Parameter("ruleTitleKey") Object ruleTitleKey) throws Exception {
        if (isUndefined(str) || str == null) return;
        Object raw = argsNativeObjectAdjust(str);
        // 本体是 (String) 强转；宿主这边放宽成「能转就转」，避免数字/对象参数直接 CCE 把页面带走
        String msg = raw instanceof String ? (String) raw : String.valueOf(raw);
        try {
            HikerEnv.toast(msg);
        } catch (Throwable e) {
            // 宿主没接界面桥/非主线程时别把异常甩进规则脚本
            HikerLog.w("toast 失败 msg=%s：%s", msg, e.getMessage());
        }
    }

    @JSAnnotation
    public void setStrResult(@Parameter("o") Object o, @Parameter("callbackKey") Object callbackKey, @Parameter("ruleKey") Object ruleKey) {
        Object res = argsNativeObjectAdjust(o);
        Object rule = argsNativeObjectAdjust(ruleKey);
        String movieTitle = ((JSONObject) rule).getString("title");
        String callbackStr = (String) argsNativeObjectAdjust(callbackKey);
        OnFindCallBack onFindCallBack = callbackMap.get(callbackStr);
        if (onFindCallBack == null) {
            return;
        }
        callbackMap.remove(callbackStr);
        if (!(res instanceof String)) {
            onFindCallBack.showErr(movieTitle + "---解析失败！请检查规则");
            return;
        }
        try {
            onFindCallBack.onSuccess((String) res);
        } catch (Exception e) {
            e.printStackTrace();
            onFindCallBack.showErr(movieTitle + "---解析失败！请检查规则");
        }
    }

    /**
     * 最近一次脚本报错的流水号（任何 setError 都 +1）。
     *
     * <p>宿主需要用「这次解析到底有没有报错」来区分两种「取回 0 条」：规则真的没内容（到底了），
     * 还是脚本抛异常（顺丰那种短时间二次 login 回 data:null 再 TypeError）。两者都表现为空条目，
     * 但前者该停翻页、后者该退避重试，混在一起就会「偶发翻不动」。
     */
    private static final java.util.concurrent.atomic.AtomicLong ERROR_SERIAL =
            new java.util.concurrent.atomic.AtomicLong();

    public static long errorSerial() {
        return ERROR_SERIAL.get();
    }

    @JSAnnotation
    public void setError(@Parameter("o") Object o, @Parameter("callbackKey") Object callbackKey,
                         @Parameter("ruleKey") Object ruleKey) {
        Object res = argsNativeObjectAdjust(o);
        String re = describeError(res);
        Object rule = argsNativeObjectAdjust(ruleKey);
        ERROR_SERIAL.incrementAndGet();
        HikerLog.e("setError: %s", re);
        // error('…') 是规则主动上报错误（8.83 里 setError 的 JS 别名就是 error），
        // 这种调用没有 callbackKey，原来直接强转成 String 会崩在 Undefined 上。
        Object cb = argsNativeObjectAdjust(callbackKey);
        String callbackStr = cb instanceof String ? (String) cb : null;
        OnFindCallBack onFindCallBack = callbackMap.get(callbackStr);
        String msg = "解析失败！";
        if (rule instanceof JSONObject) {
            String ruleTitle = ((JSONObject) rule).getString("title");
            if (StringUtil.isNotEmpty(ruleTitle)) msg = ruleTitle + msg;
        }
        msg = msg + re;
        if (onFindCallBack == null) {
            HikerEnv.toast(msg);
            return;
        }
        callbackMap.remove(callbackStr);
        onFindCallBack.showErr(msg);
    }

    /** Java 侧直接报错的入口（异常兜底），与 JS 的 setError 走同一条提示链路。 */
    private void setError(String msg, String callbackKey, Object rule) {
        ERROR_SERIAL.incrementAndGet();
        HikerLog.e("%s", msg);
        OnFindCallBack onFindCallBack = callbackMap.get(callbackKey);
        if (onFindCallBack == null) return;
        callbackMap.remove(callbackKey);
        onFindCallBack.showErr(msg);
    }

    private String describeError(Object res) {
        String re;
        if (res instanceof JavaScriptException) {
            JavaScriptException e = (JavaScriptException) res;
            re = "\n来源：" + e.sourceName() + "\n代码：" + e.lineSource() + "\n行数：" + e.lineNumber() + "\n详情：" + res;
        } else if (res instanceof RhinoException) {
            RhinoException e = (RhinoException) res;
            re = "\n来源：" + e.sourceName() + "\n代码：" + e.lineSource() + "\n行数：" + e.lineNumber() + "\n详情：" + res;
        } else if (res instanceof IdScriptableObject) {
            IdScriptableObject o = (IdScriptableObject) res;
            re = "\n来源：" + o.get("fileName") + "\n代码：" + o.get("lineSource") + "\n行数：" + o.get("lineNumber") + "\n详情：" + res;
        } else if (res instanceof Exception) {
            re = ((Exception) res).getMessage();
        } else {
            re = String.valueOf(res);
        }
        if (re != null && re.length() > 2000) re = re.substring(0, 2000) + "...文本过长被截断";
        return re;
    }

    @JSAnnotation
    public void log(@Parameter("o") Object o, @Parameter("ruleKey") Object ruleKey) {
        if (!traceLog) {
            return;
        }
        Object res = argsNativeObjectAdjust(o);
        Object rule = argsNativeObjectAdjust(ruleKey);
        String log;
        String time = new java.text.SimpleDateFormat("HH:mm:ss.SSS", java.util.Locale.US).format(new java.util.Date());
        String msg;
        if (res instanceof String) {
            msg = (String) res;
        } else {
            msg = JSON.toJSONString(res);
        }
        if (rule == null || isUndefined(rule)) {
            log = String.format("%s: %s", time, msg);
        } else {
            if (rule instanceof JSONObject) {
                String movieTitle = ((JSONObject) rule).getString("title");
                if (StringUtil.isEmpty(movieTitle)) {
                    log = String.format("%s: %s", time, msg);
                } else {
                    log = String.format("%s: %s: %s", time, movieTitle, msg);
                }
            } else {
                log = String.format("%s: %s", time, msg);
            }
        }
        if (logs.size() >= 10000) {
            logs.remove(0);
        }
        logs.add(log);
    }

    @JSAnnotation
    public void setResult(@Parameter("o") Object o, @Parameter("callbackKey") Object callbackKey,
                          @Parameter("ruleKey") Object ruleKey, @Parameter("typeKey") Object typeKey) {
        // 阶段1 只接首页/分类结果；search、lastChapter 回调待阶段2补
        callbackHomeResult(o, callbackKey, ruleKey, true);
    }

    /**
     * 手册「动态多次返回数据」：先 setPreResult 返回顶部固定项，网络请求回来后用 setResult
     * 返回需要追加的部分。宿主列表是整表刷新，所以这里把预结果按 callbackKey 暂存，
     * 真正 setResult 时"预结果 + 本次结果"一次性下发；预结果那一次也要下发（页面秒开的效果），
     * 但**不能**像 setResult 那样把 callback 摘掉，否则后面的 setResult 直接丢失。
     */
    @JSAnnotation
    public void setPreResult(@Parameter("o") Object o, @Parameter("callbackKey") Object callbackKey,
                             @Parameter("ruleKey") Object ruleKey, @Parameter("typeKey") Object typeKey) {
        callbackHomePage(o, callbackKey, ruleKey, false);
    }

    @JSAnnotation
    public void setHomeResult(@Parameter("o") Object o, @Parameter("callbackKey") Object callbackKey
            , @Parameter("ruleKey") Object ruleKey, @Parameter("typeKey") Object typeKey) {
        callbackHomeResult(o, callbackKey, ruleKey, true);
    }

    private ArticleList convertToArticleList(JSONObject jsonObject) {
        ArticleList searchResult = new ArticleList();
        searchResult.setTitle(jsonObject.getString("title"));
        if (jsonObject.containsKey("img")) {
            searchResult.setPic(jsonObject.getString("img"));
        } else if (jsonObject.containsKey("pic")) {
            searchResult.setPic(jsonObject.getString("pic"));
        } else {
            searchResult.setPic(jsonObject.getString("pic_url"));
        }
        searchResult.setDesc(jsonObject.getString("desc"));
        if (jsonObject.containsKey("content")) {
            searchResult.setContent(jsonObject.getString("content"));
        }
        try {
            searchResult.setUrl(jsonObject.getString("url"));
        } catch (Exception e) {
            e.printStackTrace();
        }
        if (jsonObject.containsKey("extra")) {
            Object extra = jsonObject.get("extra");
            if (extra instanceof String) {
                searchResult.setExtra((String) extra);
            } else if (extra == null) {
                searchResult.setExtra(null);
            } else {
                searchResult.setExtra(JSON.toJSONString(extra));
            }
        }

        if (!TextUtils.isEmpty(jsonObject.getString("col_type"))) {
            searchResult.setType(jsonObject.getString("col_type"));
        }
        return searchResult;
    }

    private void callbackHomeResult(Object o, Object callbackKey, Object ruleKey, boolean reCallback) {
        callbackHomePage(o, callbackKey, ruleKey, true);
    }

    /**
     * @param terminal true=终态（setResult/setHomeResult，下发后摘掉 callback）；false=预结果（setPreResult，保留 callback 等下一条）
     */
    private void callbackHomePage(Object o, Object callbackKey, Object ruleKey, boolean terminal) {
        Object res = argsNativeObjectAdjust(o);
        String callbackStr = (String) argsNativeObjectAdjust(callbackKey);
        OnFindCallBack onFindCallBack = callbackMap.get(callbackStr);
        if (onFindCallBack == null) {
            return;
        }

        if (!(res instanceof JSONObject)) {
            if (res instanceof JSONArray) {
                JSONObject object = new JSONObject();
                object.put("data", res);
                callbackHomePage(object, callbackKey, ruleKey, terminal);
                return;
            }
            onFindCallBack.showErr("---分类结果解析失败！请检查规则：setHomeResult is not JSONObject");
            callbackMap.remove(callbackStr);
            preResultMap.remove(callbackStr);
            return;
        }
        try {
            JSONArray array = ((JSONObject) res).getJSONArray("data");
            if (array == null) array = new JSONArray();
            if (terminal) {
                // 手册要求 setPreResult 与 setResult 成对出现、pre 在前：合并成一张表一次下发
                JSONArray pre = preResultMap.remove(callbackStr);
                if (pre != null && pre.size() > 0) {
                    JSONArray merged = new JSONArray();
                    merged.addAll(pre);
                    merged.addAll(array);
                    array = merged;
                }
            } else {
                preResultMap.put(callbackStr, array);
            }
            List<ArticleList> results = new ArrayList<>();
            for (int i = 0; i < array.size(); i++) {
                try {
                    JSONObject jsonObject = array.getJSONObject(i);
                    if (jsonObject == null) {
                        continue;
                    }
                    results.add(convertToArticleList(jsonObject));
                } catch (Exception e) {
                    e.printStackTrace();
                }
            }
            onFindCallBack.onSuccess(results);
        } catch (Exception e) {
            e.printStackTrace();
            //reCallback：是否允许再次回调，避免两个callback之间循环调用
            onFindCallBack.showErr("---分类结果解析失败！请检查规则：" + e.getMessage());
        }
        if (terminal) {
            preResultMap.remove(callbackStr);
            callbackMap.remove(callbackStr);
        }
    }

    @JSAnnotation
    public void confirm(@Parameter("ev") Object o) {
        Object obj = argsNativeObjectAdjust(o);
        HikerHost.UiBridge ui = HikerHost.ui();
        if (!(obj instanceof JSONObject)) {
            HikerLog.w("confirm：参数不是对象，已忽略");
            return;
        }
        if (ui == null) {
            HikerLog.w("confirm：宿主未接界面桥，已忽略");
            return;
        }
        String payload = ((JSONObject) obj).toString();
        HikerLog.d("confirm %s", preview(payload));
        ui.confirm(payload);
    }

    public List<String> getMethodList() {
        return methodList;
    }

    @JSAnnotation(returnType = ReturnType.STRING)
    public String request(@Parameter("url") String url, @Parameter("options") Object options, @Parameter("ruleKey") Object ruleKey) {
        Object op = generateRequestOptions(options);
        return fetch(url, op, ruleKey);
    }

    private Object generateRequestOptions(Object options) {
        if (options != null && !isUndefined(options)) {
            Map op = (Map) argsNativeObjectAdjust(options);
            Map<String, String> headerMap = (Map<String, String>) op.get("headers");
            if (headerMap == null) {
                headerMap = (Map<String, String>) op.get("header");
            }
            if (headerMap == null) {
                headerMap = new HashMap<>();
                op.put("headers", headerMap);
            }
            if (!headerMap.containsKey("User-Agent")) {
                headerMap.put("User-Agent", UAEnum.MOBILE.getContent());
            }
            return op;
        } else {
            Map op = new HashMap<>();
            Map<String, String> headerMap = new HashMap<>();
            headerMap.put("User-Agent", UAEnum.MOBILE.getContent());
            op.put("headers", headerMap);
            return op;
        }
    }

    private Object generateHeadersOptions(Object options) {
        if (options != null && !isUndefined(options)) {
            Map op = (Map) argsNativeObjectAdjust(options);
            op.put("withHeaders", true);
            return op;
        } else {
            Map op = new HashMap<>();
            op.put("withHeaders", true);
            return op;
        }
    }

    public Object generateRangeHeadersOptions(Object options, int range) {
        if (options != null && !isUndefined(options)) {
            Map op = (Map) argsNativeObjectAdjust(options);
            Map<String, String> headerMap = (Map<String, String>) op.get("headers");
            if (headerMap == null) {
                headerMap = (Map<String, String>) op.get("header");
            }
            if (headerMap == null) {
                headerMap = new HashMap<>();
                headerMap.put("Range", "bytes=0-" + range);
                op.put("headers", headerMap);
            } else {
                headerMap.put("Range", "bytes=0-" + range);
            }
            return op;
        } else {
            Map op = new HashMap<>();
            Map<String, String> headerMap = new HashMap<>();
            headerMap.put("Range", "bytes=0-" + range);
            op.put("headers", headerMap);
            return op;
        }
    }

    private Object generateOnlyHeadersOptions(Object options) {
        if (options != null && !isUndefined(options)) {
            Map op = (Map) argsNativeObjectAdjust(options);
            op.put("onlyHeaders", true);
            return op;
        } else {
            Map op = new HashMap<>();
            op.put("onlyHeaders", true);
            return op;
        }
    }

    public String fetchWithHeaders(String url, Object options, Object ruleKey) {
        return fetch(url, generateHeadersOptions(options), ruleKey);
    }

    public String fetchOnlyHeaders(String url, Object options, Object ruleKey) {
        return fetch(url, generateOnlyHeadersOptions(options), ruleKey);
    }

    public String fetchWithHeadersInterceptor(String url, Object options, Object ruleKey, HttpHelper.HeadersInterceptor interceptor) {
        return fetch0(url, generateHeadersOptions(options), ruleKey, interceptor);
    }

    @JSAnnotation(returnType = ReturnType.STRING)
    public String post(String url, Object options, Object ruleKey) {
        return post0(url, options, ruleKey, false);
    }

    @JSAnnotation(returnType = ReturnType.STRING)
    public String postRequest(String url, Object options, Object ruleKey) {
        return post0(url, options, ruleKey, true);
    }

    @JSAnnotation(returnType = ReturnType.STRING)
    public String buildUrl(String url, Object options) {
        String body = HttpHelper.buildParamStr((JSONObject) argsNativeObjectAdjust(options));
        if (url == null || url.isEmpty() || isUndefined(url)) {
            return body;
        } else if (url.contains("?")) {
            return url + "&" + body;
        }
        return url + "?" + body;
    }

    private String post0(String url, Object options, Object ruleKey, boolean request) {
        options = argsNativeObjectAdjust(options);
        if (isUndefined(options)) {
            options = null;
        }
        Map<String, Object> op = null;
        if (options != null) {
            op = HttpHelper.generatePostOps((Map<String, Object>) options);
        }
        if (request) {
            return fetch(url, generateRequestOptions(op), ruleKey);
        }
        return fetch(url, op, ruleKey);
    }

    @JSAnnotation(returnType = ReturnType.STRING)
    public String fetch(@Parameter("url") String url, @Parameter("options") Object options, @Parameter("ruleKey") Object ruleKey) {
        return fetch0(url, options, ruleKey, null);
    }

    private String fetch0(@Parameter("url") String url, @Parameter("options") Object options,
                          @Parameter("ruleKey") Object ruleKey, HttpHelper.HeadersInterceptor headersInterceptor) {
        try {
            if (StringUtil.isEmpty(url)) {
                return "";
            }
            // 脚本还在动：页面等待按「静默超时」算（连续一段时间毫无动作才收手），
            // 规则串行发多次请求时不该被总时长掐断。本体对这种长脚本是完全不限时的。
            com.fongmi.hiker.engine.HikerEngine.beginScriptCall();
            Map<String, Object> op = options == null || isUndefined(options) ? new HashMap<>() : (Map<String, Object>) argsNativeObjectAdjust(options);
            // 海阔 proxyRequire：fetch(url, {proxy:"旧=>新\n旧2=>新2"}) 在抓取前按表改写地址（命中第一条即止）
            Object proxyOpt = op.get("proxy");
            String target = HikerEngine.proxyUrl(url, proxyOpt == null ? null : String.valueOf(proxyOpt));
            applyCookie(target, op);
            // 详情页枚举线路时会用同一个地址重跑多次脚本：同一次请求（方法+地址+body+头）只抓一次。
            String reuseKey = null;
            if (sourceReuse != null) {
                reuseKey = sourceKey(target, op);
                if (reuseKey != null) {
                    String cached = sourceReuse.get(reuseKey);
                    if (cached != null) {
                        sourceReuseHits++;
                        HikerLog.d("源码复用命中：%s", target);
                        return cached;
                    }
                }
            }
            String result = HttpHelper.fetch(target, op, headers -> {
                storeCookie(target, headers);
                return headersInterceptor == null || headersInterceptor.intercept(headers);
            }, (path, toHex) -> {
                Object rule = argsNativeObjectAdjust(ruleKey);
                return fetchByHiker(path, rule, toHex);
            });
            // 失败（空串）不缓存：让规则自己的兜底请求有机会真去抓一次。
            if (reuseKey != null && !StringUtil.isEmpty(result)) sourceReuse.put(reuseKey, result);
            return result;
        } catch (Throwable e) {
            HikerLog.e(e);
            return "";
        } finally {
            com.fongmi.hiker.engine.HikerEngine.endScriptCall();
        }
    }

    /**
     * 手册「禁止/覆写Cookie」：海阔默认把响应里的 Set-Cookie 存下来，同域后续请求自动携带；
     * 规则自己写了 Cookie 就以规则为准；写 {@code #noCookie#} 表示这次一个 cookie 都不带。
     */
    private void applyCookie(String url, Map<String, Object> op) {
        Map<String, String> headerMap = null;
        Object h = op.get("headers");
        if (h == null) h = op.get("header");
        if (h instanceof Map) headerMap = (Map<String, String>) h;
        String cookieKey = null;
        if (headerMap != null) {
            if (headerMap.containsKey("Cookie")) cookieKey = "Cookie";
            else if (headerMap.containsKey("cookie")) cookieKey = "cookie";
        }
        if (cookieKey != null) {
            if ("#noCookie#".equals(String.valueOf(headerMap.get(cookieKey)))) {
                headerMap.remove(cookieKey);
            }
            return;
        }
        String jar = cookieHeader(url);
        if (StringUtil.isEmpty(jar)) return;
        if (headerMap == null) {
            headerMap = new HashMap<>();
            op.put("headers", headerMap);
        }
        headerMap.put("Cookie", jar);
    }

    /** setPreResult 的暂存：callbackKey -> 预结果数组，等成对的 setResult 到了再合并下发。 */
    private final Map<String, JSONArray> preResultMap = new ConcurrentHashMap<>();

    /** host -> (cookieName -> value)，进程内有效，和 hiker 的自动 cookie 行为对齐。 */
    private final Map<String, Map<String, String>> cookieJar = new ConcurrentHashMap<>();

    /**
     * 执行一段代理 JS：用一个独立 scope（不污染页面作用域），MY_PARAMS 来自请求参数。
     * 结果统一转成字符串——对象按 JSON 串返回，交给宿主判断 body/headers/statusCode。
     */
    public String evalProxy(String code, Map<String, String> params) throws Exception {
        JSONObject json = new JSONObject();
        if (params != null) {
            for (Map.Entry<String, String> entry : params.entrySet()) {
                if (entry.getKey() == null) continue;
                json.put(entry.getKey(), entry.getValue() == null ? "" : entry.getValue());
            }
        }
        String js = generateMyParams(json.toJSONString())
                + "var MY_TYPE = 'proxy';\n"
                + "var __hiker_proxy_fn = (" + code + ");\n"
                + "var __hiker_proxy_ret = (typeof __hiker_proxy_fn === 'function') ? __hiker_proxy_fn() : __hiker_proxy_fn;\n"
                + "(typeof __hiker_proxy_ret === 'string') ? __hiker_proxy_ret : JSON.stringify(__hiker_proxy_ret);";
        Object result = evalInNewScope(js);
        return result == null ? "" : String.valueOf(result);
    }

    /** 独立 scope 执行一段 JS，返回完成值（代理、后台任务这类不需要 callback 的场景用）。 */
    private Object evalInNewScope(String js) throws Exception {
        Context rhino = Context.enter();
        initRhino(rhino);
        try {
            Scriptable scope = rhino.initStandardObjects();
            ImporterTopLevel.init(rhino, scope, false);
            ScriptableObject.putProperty(scope, "javaContext", Context.javaToJS(this, scope));
            ScriptableObject.putProperty(scope, "javaLoader", Context.javaToJS(clazz.getClassLoader(), scope));
            return rhino.evaluateString(scope, allFunctions + "\n" + js, clazz.getSimpleName(), 1, null);
        } finally {
            Context.exit();
        }
    }

    private String cookieHeader(String url) {
        String host = hostOf(url);
        if (host == null) return "";
        Map<String, String> jar = cookieJar.get(host);
        if (jar == null || jar.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> e : jar.entrySet()) {
            if (sb.length() > 0) sb.append("; ");
            sb.append(e.getKey()).append('=').append(e.getValue());
        }
        return sb.toString();
    }

    private void storeCookie(String url, Map<String, List<String>> headers) {
        if (headers == null) return;
        String host = hostOf(url);
        if (host == null) return;
        List<String> setCookies = headers.get("set-cookie");
        if (setCookies == null) setCookies = headers.get("Set-Cookie");
        if (setCookies == null || setCookies.isEmpty()) return;
        Map<String, String> jar = cookieJar.get(host);
        if (jar == null) {
            jar = new HashMap<>();
            cookieJar.put(host, jar);
        }
        for (String line : setCookies) {
            if (StringUtil.isEmpty(line)) continue;
            int eq = line.indexOf('=');
            if (eq <= 0) continue;
            String name = line.substring(0, eq).trim();
            String value = line.substring(eq + 1);
            int semi = value.indexOf(';');
            if (semi >= 0) value = value.substring(0, semi);
            if (name.length() == 0) continue;
            jar.put(name, value.trim());
        }
    }

    private static String hostOf(String url) {
        if (StringUtil.isEmpty(url)) return null;
        try {
            java.net.URI uri = new java.net.URI(url);
            String host = uri.getHost();
            return StringUtil.isEmpty(host) ? null : host.toLowerCase();
        } catch (Exception e) {
            return null;
        }
    }

    @JSAnnotation(returnType = ReturnType.STRING)
    public String fetchCookie(@Parameter("url") String url, @Parameter("options") Object options, @Parameter("ruleKey") Object ruleKey) {
        try {
            Map op;
            if (options == null || isUndefined(options)) {
                op = new HashMap<>();
            } else {
                op = (Map) argsNativeObjectAdjust(options);
            }
            op.put("withHeaders", true);
            String result = fetch(url, op, ruleKey);
            JSONObject jsonObject = JSON.parseObject(result);
            if (jsonObject.containsKey("headers")) {
                JSONObject jsonObject1 = jsonObject.getJSONObject("headers");
                JSONArray cookies = jsonObject1.getJSONArray("set-cookie");
                if (cookies == null) {
                    cookies = jsonObject1.getJSONArray("set-Cookie");
                }
                if (cookies == null) {
                    cookies = jsonObject1.getJSONArray("Set-Cookie");
                }
                if (cookies == null) {
                    return "";
                } else {
                    return cookies.toJSONString();
                }
            }
            return "";
        } catch (Throwable e) {
            e.printStackTrace();
        }
        return "";
    }

    @JSAnnotation(returnType = ReturnType.STRING, alias = "pdfh")
    public String parseDomForHtml(@Parameter("o1") Object o1, @Parameter("o2") Object o2) {
        Object oo1 = argsNativeObjectAdjust(o1);
        Object oo2 = argsNativeObjectAdjust(o2);
        if (!(oo1 instanceof String) || !(oo2 instanceof String)) {
            return "";
        }
        String html = (String) oo1;
        String rule = (String) oo2;
        return CommonParser.parseDomForUrl(html, rule, "");
    }

    @JSAnnotation(returnType = ReturnType.JSON, alias = "pdfa")
    public String parseDomForArray(@Parameter("o1") Object o1, @Parameter("o2") Object o2) {
        Object oo1 = argsNativeObjectAdjust(o1);
        Object oo2 = argsNativeObjectAdjust(o2);
        if (!(oo1 instanceof String) || !(oo2 instanceof String)) {
            return "";
        }
        String html = (String) oo1;
        String rule = (String) oo2;
        return JSON.toJSONString(CommonParser.parseDomForList(html, rule));
    }

    @JSAnnotation(returnType = ReturnType.STRING, alias = "pd")
    public String parseDom(@Parameter("o1") Object o1, @Parameter("o2") Object o2, @Parameter("urlKey") Object urlKey) {
        Object oo1 = argsNativeObjectAdjust(o1);
        Object oo2 = argsNativeObjectAdjust(o2);
        if (!(oo1 instanceof String) || !(oo2 instanceof String)) {
            return "";
        }
        String html = (String) oo1;
        String rule = (String) oo2;
        return CommonParser.parseDomForUrl(html, rule, (String) argsNativeObjectAdjust(urlKey));
    }

    @JSAnnotation(returnType = ReturnType.STRING)
    public String getUaObject() {
        JSONObject jsonObject = new JSONObject();
        jsonObject.put("mobileUa", UAEnum.MOBILE.getContent());
        jsonObject.put("pcUa", UAEnum.PC.getContent());
        return jsonObject.toJSONString();
    }

    @JSAnnotation(returnType = ReturnType.Num)
    public String getAppVersion() {
        int myVersion = 0;

        try {
            PackageManager packageManager = HikerEnv.app().getPackageManager();
            String packageName = HikerEnv.app().getPackageName();
            myVersion = packageManager.getPackageInfo(packageName, 0).versionCode;
        } catch (Exception e) {
            e.printStackTrace();
        }
        return String.valueOf(myVersion);
    }

    @JSAnnotation(returnType = ReturnType.BOOL)
    public String isLogin() {
        return Boolean.TRUE.toString();
    }

    @JSAnnotation(returnType = ReturnType.STRING)
    public String getIP() {
        return HikerEnv.ip();
    }

    @JSAnnotation(returnType = ReturnType.STRING)
    public String md5(@Parameter("c") Object c) throws Exception {
        return StringUtil.md5(tryGetString(c));
    }

    @JSAnnotation(returnType = ReturnType.OBJECT)
    public Object xpath(@Parameter("html") String html, @Parameter("exp") String exp) throws Exception {
        DocumentBuilderFactory domFactory = DocumentBuilderFactory.newInstance();
        domFactory.setNamespaceAware(true); // never forget this!
        DocumentBuilder builder = domFactory.newDocumentBuilder();
        org.w3c.dom.Document doc = builder.parse(new ByteArrayInputStream(html.getBytes(StandardCharsets.UTF_8)));
        XPath xPath = XPathFactory.newInstance().newXPath();
        return xPath.evaluate(exp, doc);
    }

    @JSAnnotation(returnType = ReturnType.JSON, alias = "xpa")
    public String xpathArray(@Parameter("html") String html, @Parameter("exp") String exp) throws Exception {
        DocumentBuilderFactory domFactory = DocumentBuilderFactory.newInstance();
        domFactory.setNamespaceAware(true); // never forget this!
        DocumentBuilder builder = domFactory.newDocumentBuilder();
        org.w3c.dom.Document doc = builder.parse(new ByteArrayInputStream(html.getBytes(StandardCharsets.UTF_8)));
        XPath xPath = XPathFactory.newInstance().newXPath();
        Object result = xPath.evaluate(exp, doc, XPathConstants.NODESET);
        NodeList nodes = (NodeList) result;
        List<String> list = new ArrayList<>();
        try {
            for (int i = 0; i < nodes.getLength(); i++) {
                list.add(nodes.item(i).getNodeValue());
            }
        } catch (Throwable e) {
            e.printStackTrace();
        }
        return JSON.toJSONString(list);
    }

    /** 照搬 hiker：JS 整体套 try/catch，出错走 setError，避免一条规则报错就整页空白。 */
    private String getReplaceJS(String js) {
        if (StringUtil.isNotEmpty(js)) {
            js = js.replace("if (b != null && b.length() > 0) {", "if (b != null && b.length > 0) {");
            return "try{\n" + js + "\n}catch(e){\nsetError(e);\n}";
        }
        return js;
    }

    private String getAllFunctions() {
        String funcStr = " var ScriptAPI = java.lang.Class.forName(\"%s\", true, javaLoader);\n";
        Class cls = this.getClass();
        for (Method method : cls.getDeclaredMethods()) {
            JSAnnotation an = method.getAnnotation(JSAnnotation.class);
            if (an == null) continue;
            funcStr = getFunctionStr(funcStr, an.returnType(), an.alias(), method);
        }
        return funcStr;
    }

    private String getFunctionStr(String funcStr, ReturnType type, String alias, Method method) {
        String functionName = method.getName();
        String paramsTypeString = "";//获取function的参数类型
        String paramsNameString = "";//获取function的参数名称
        String paramsNameInvokeString = "";
        Class[] parmTypeArray = method.getParameterTypes();

        if (parmTypeArray.length > 0) {
            String[] parmStrArray = new String[parmTypeArray.length];
            String[] parmNameArray = new String[parmTypeArray.length];
            for (int i = 0; i < parmTypeArray.length; i++) {
                parmStrArray[i] = parmTypeArray[i].getName();
                parmNameArray[i] = "param" + i;
            }
            paramsTypeString = String.format(",[%s]", TextUtils.join(",", parmStrArray));
            paramsNameString = TextUtils.join(",", parmNameArray);
            paramsNameInvokeString = "," + paramsNameString;
        }

        StringBuilder paramCheck = new StringBuilder();

        Annotation[][] parameterAnnotations = method.getParameterAnnotations();
        for (int i = 0; i < parameterAnnotations.length; i++) {
            for (Annotation annotation : parameterAnnotations[i]) {
                if (Parameter.class.equals(annotation.annotationType())) {
                    Parameter parameter = (Parameter) annotation;
                    String parameterName = parameter.value();
                    switch (parameterName) {
                        case "callbackKey":
                            paramCheck.append("param").append(i).append(" = CALLBACK_KEY;\n");
                            break;
                        case "ruleKey":
                            paramCheck.append("param").append(i).append(" = MY_RULE;\n");
                            break;
                        case "urlKey":
                            paramCheck.append("param").append(i).append(" = ").append("param").append(i).append(" || MY_URL;\n");
                            break;
                        case "ruleStrKey":
                            paramCheck.append("param").append(i).append(" = my_rule;\n");
                            break;
                        case "ruleTitleKey":
                            paramCheck.append("param").append(i).append(" = MY_TICKET;\n");
                            break;
                        case "typeKey":
                            paramCheck.append("param").append(i).append(" = MY_TYPE;\n");
                            break;
                        case "evalKey":
                            paramCheck.append("param").append(i).append(" = eval;\n");
                            break;
                    }
                    String defaultValue = parameter.defaultValue();
                    if (StringUtil.isNotEmpty(defaultValue)) {
                        defaultValue = Utils.escapeJavaScriptString(defaultValue);
                        paramCheck.append("param").append(i).append(" = ").append("param").append(i).append(" || \"").append(defaultValue).append("\";\n");
                    }
                    int defaultInt = parameter.defaultInt();
                    if (defaultInt >= 0) {
                        paramCheck.append("param").append(i).append(" = ").append("param").append(i).append(" || ").append(defaultInt).append(";\n");
                    }
                }
            }
        }

        Class returnType = method.getReturnType();
        String returnStr = returnType.getSimpleName().equals("void") ? "" : "return";//是否有返回值

        String methodStr = String.format(" var method_%s = ScriptAPI.getMethod(\"%s\"%s);\n", functionName, functionName, paramsTypeString);
        String functionStr = "";
        if (type == ReturnType.STRING) {
            //返回字符串
            functionStr = String.format(
                    " function %s(%s){\n" +
                            paramCheck.toString() +
                            "    var retStr = method_%s.invoke(javaContext%s);\n" +
                            "    return retStr == null ? retStr : retStr + '';\n" +
                            " }\n", functionName, paramsNameString, functionName, paramsNameInvokeString);
        } else if (type == ReturnType.JSON) {
            //返回对象
            functionStr = String.format(
                    " function %s(%s){\n" +
                            paramCheck.toString() +
                            "    var retStr = method_%s.invoke(javaContext%s);\n" +
                            "    return JSON.parse(retStr);\n" +
                            " }\n", functionName, paramsNameString, functionName, paramsNameInvokeString);
        } else if (type == ReturnType.OBJECT) {
            //返回JS原生对象
            functionStr = String.format(
                    " function %s(%s){\n" +
                            paramCheck.toString() +
                            "    return method_%s.invoke(javaContext%s);\n" +
                            " }\n", functionName, paramsNameString, functionName, paramsNameInvokeString);
        } else if (type == ReturnType.BOOL) {
            //返回布尔类型
            functionStr = String.format(
                    " function %s(%s){\n" +
                            paramCheck.toString() +
                            "    var retStr = method_%s.invoke(javaContext%s);\n" +
                            "    return retStr + '' == 'true';\n" +
                            " }\n", functionName, paramsNameString, functionName, paramsNameInvokeString);
        } else if (type == ReturnType.Num) {
            //返回整型
            functionStr = String.format(
                    " function %s(%s){\n" +
                            paramCheck.toString() +
                            "    var retStr = method_%s.invoke(javaContext%s);\n" +
                            "    return parseInt(retStr);\n" +
                            " }\n", functionName, paramsNameString, functionName, paramsNameInvokeString);
        } else {
            //非返回对象
            functionStr = String.format(
                    " function %s(%s){\n" +
                            paramCheck.toString() +
                            "    %s method_%s.invoke(javaContext%s);\n" +
                            " }\n", functionName, paramsNameString, returnStr, functionName, paramsNameInvokeString);
        }
        String js = funcStr + methodStr + functionStr;
        methodList.add(functionName);
        if (StringUtil.isNotEmpty(alias)) {
            js = js + String.format("\nvar %s = %s;", alias, functionName);
            methodList.add(alias);
        }
        return js;
    }


    /** 记住当前规则的 pages 表，供 require('hiker://page/xx') 使用。 */
    private void rememberRule(ArticleListRule rule) {
        if (rule == null || StringUtil.isEmpty(rule.getTitle()) || StringUtil.isEmpty(rule.getPages())) return;
        ruleJsonMap.put(rule.getTitle(), JSON.toJSONString(rule));
    }

    /**
     * 照搬 hiker 的 require 语义：hiker://page/xx 取当前规则 pages 里 path 相同的那条 JS，
     * 其它 hiker://files / assets / 本地文件取文件内容，http 地址直接抓取源码，
     * 最后都用 JS 的 eval（由注解注入 evalKey）执行，返回值就是 eval 的完成值（规则常写成 $.exports = xxx）。
     */
    @JSAnnotation(returnType = ReturnType.OBJECT)
    public Object require(@Parameter("c") Object c, @Parameter("options") Object options,
                          @Parameter("ruleTitleKey") Object r, @Parameter("evalKey") Object obj) throws Exception {
        String url = getString(c);
        HikerLog.d("require url=%s rule=%s", url, getString(r));
        if (StringUtil.isEmpty(url)) throw new Exception("require 地址为空");
        String code;
        boolean pageRequire = url.startsWith("hiker://page/") || url.indexOf("://") < 0;
        if (url.startsWith("hiker://page/")) {
            // 页面不存在时本体并不抛给脚本：fetchByHiker 里 catch 住 ParseException 之后 return ""，
            // 脚本拿到的是空串（falsy），自己按「没有这页」处理。这里必须一样——抛出会让脚本
            // 走另一条分支（河豚点「精选推荐」后被写回 movie 就是差在这一层）。
            code = pageRuleSoft(getRuleTitle(getString(r)), url);
        } else if (url.startsWith("hiker://") || url.startsWith("file://")) {
            Object fetched = fetchByHiker(url, null, false);
            code = fetched instanceof String ? (String) fetched : "";
        } else if (url.startsWith("http")) {
            Map<String, Object> op = null;
            Object adjusted = argsNativeObjectAdjust(options);
            if (adjusted instanceof Map) op = (Map<String, Object>) adjusted;
            code = HttpHelper.fetch(url, op, null, (path, toHex) -> false);
        } else if (url.indexOf("://") < 0) {
            // 手册「$.require」：支持不写 hiker://page/，直接传子页面名称。
            // 规则里大量写成 $.require("gz70").home()，按地址处理会直接抛「地址不支持」，
            // 异常被规则的 try/catch 吞掉，页面就只剩「正在加载」。
            code = pageRuleSoft(getRuleTitle(getString(r)), "hiker://page/" + url);
        } else {
            throw new Exception("require 地址不支持：" + url);
        }
        if (StringUtil.isEmpty(code)) {
            // 与本体一致：取不到就是空串，交给脚本按「没有这页」处理，宿主不抛也不塞 undefined。
            HikerLog.w("require 取不到页面内容，按空串返回 url=%s", url);
            return "";
        }
        if (code.startsWith("js:")) code = code.substring(3);
        // 手册「$工具」：页面可以用 $.exports 导出模块，$.require 拿到的就是它；
        // 没导出时仍然返回 eval 完成值（老规则的写法）。
        Object result = evalWithEvalFunction(obj, code);
        Object exports = evalWithEvalFunction(obj,
                "(function(){ try { return ($ && $.exports && Object.keys($.exports).length > 0) ? $.exports : null; } catch (e) { return null; } })()");
        // 页面脚本靠 $.exports 导出模块，规则再用 $.require(...).成员(...) 点它。导出成空、
        // 或根本没走 $.exports（只留下 eval 完成值）时，点成员会抛错，而规则普遍用
        // try{…}catch(e){} 吞掉，界面上只表现为「轮播/组件降级」。留一条键名日志，
        // 才能一眼看出缺哪个成员，而不是靠猜。
        if (url.startsWith("hiker://page/")) {
            Object keys = evalWithEvalFunction(obj,
                    "(function(){ try { return ($ && $.exports) ? Object.keys($.exports).join(',') : ''; } catch (e) { return ''; } })()");
            HikerLog.d("require exports url=%s keys=%s exports=%s", url,
                    keys == null ? "" : String.valueOf(keys),
                    exports == null ? "none" : exports.getClass().getSimpleName());
        }
        return exports != null ? exports : result;
    }

    /** 在 JS 的 eval 上执行代码（拿完成值，不落全局作用域）。 */
    private Object evalWithEvalFunction(Object evalObj, String code) throws Exception {
        Context context = Context.getCurrentContext();
        Scriptable scope = ((IdFunctionObject) evalObj).getParentScope();
        return ((IdFunctionObject) evalObj).call(context, scope, scope, new Object[]{code});
    }

    /**
     * {@code require} 用的宽松版：页面不存在时返回空串（本体 fetchByHiker 就是 catch 掉 ParseException 后 return ""），
     * 不把异常抛给脚本，也不返回 undefined——两者会让规则走到不同的分支。
     */
    private String pageRuleSoft(String ruleTitle, String url) {
        try {
            return pageRule(ruleTitle, url);
        } catch (Throwable e) {
            HikerLog.w("require 取页面失败（按空串继续）url=%s err=%s", url, e.getMessage());
            return "";
        }
    }

    /** 从规则的 pages 表里按 path 取子规则体（对应 hiker 的 PageParser.parsePageRule）。 */
    private String pageRule(String ruleTitle, String url) throws Exception {
        String path = url.substring("hiker://page/".length());
        // 本体是 clearTag 之后再比 path：page 地址后面常挂 #noLoading / #noRecordHistory 这类标签，
        // 不先切掉就永远比不中（表现为「找不到这个页面」，脚本转而走默认分支）。
        int hash = path.indexOf('#');
        if (hash >= 0) path = path.substring(0, hash);
        int index = path.indexOf('?');
        if (index >= 0) {
            // 手册：子页面代码本身没有规则环境时，用 ?rule=规则名 指定它属于哪个规则。
            String query = path.substring(index + 1);
            path = path.substring(0, index);
            for (String pair : query.split("&")) {
                if (!pair.startsWith("rule=")) continue;
                try {
                    ruleTitle = java.net.URLDecoder.decode(pair.substring("rule=".length()), "UTF-8");
                } catch (Throwable ignored) {
                    ruleTitle = pair.substring("rule=".length());
                }
            }
        }
        index = path.indexOf(';');
        if (index >= 0) path = path.substring(0, index);
        String json = StringUtil.isEmpty(ruleTitle) ? null : ruleJsonMap.get(ruleTitle);
        if (StringUtil.isEmpty(json)) throw new Exception("找不到小程序「" + ruleTitle + "」，无法 require：" + url);
        com.alibaba.fastjson.JSONObject rule = JSON.parseObject(json);
        com.alibaba.fastjson.JSONArray pages = rule.getJSONArray("pages");
        if (pages == null) throw new Exception("「" + ruleTitle + "」没有 pages 表，无法 require：" + url);
        for (int i = 0; i < pages.size(); i++) {
            com.alibaba.fastjson.JSONObject page = pages.getJSONObject(i);
            if (page == null) continue;
            if (path.equals(page.getString("path"))) {
                HikerLog.d("require page hit rule=%s path=%s", ruleTitle, path);
                return page.getString("rule");
            }
        }
        // 找不到时把这份规则实际有哪些 page 打出来：脚本 catch 掉异常后界面上只表现为
        // 「点了分类内容不变」，日志里没有这份清单就只能靠猜是规则没这页还是我们没匹配到。
        try {
            StringBuilder paths = new StringBuilder();
            for (int i = 0; i < pages.size(); i++) {
                com.alibaba.fastjson.JSONObject page = pages.getJSONObject(i);
                if (page == null) continue;
                if (paths.length() > 0) paths.append(',');
                paths.append(page.getString("path"));
            }
            HikerLog.w("require 页面未命中 rule=%s path=%s 现有=%s", ruleTitle, path, paths);
        } catch (Throwable ignored) {
        }
        // 再按 name / 忽略大小写找一遍：同一份规则里 path 与 name 常写成不同大小写
        // （页面在列表里叫 Config，path 写成 config），按 path 精确匹配会漏，
        // 漏了脚本就只拿到 undefined 并走它自己的默认分支，表现为「点了分类内容不变」。
        for (int i = 0; i < pages.size(); i++) {
            com.alibaba.fastjson.JSONObject page = pages.getJSONObject(i);
            if (page == null) continue;
            String pagePath = page.getString("path");
            String pageName = page.getString("name");
            if (path.equalsIgnoreCase(pagePath) || path.equalsIgnoreCase(pageName)) {
                HikerLog.d("require page hit(忽略大小写/name) rule=%s path=%s name=%s", ruleTitle, pagePath, pageName);
                return page.getString("rule");
            }
        }
        StringBuilder exist = new StringBuilder();
        for (int i = 0; i < pages.size() && exist.length() < 400; i++) {
            com.alibaba.fastjson.JSONObject page = pages.getJSONObject(i);
            if (page == null) continue;
            exist.append(exist.length() == 0 ? "" : ",").append(page.getString("path"));
        }
        throw new Exception("「" + ruleTitle + "」里没有 page「" + path + "」，现有：" + exist);
    }

    /** 从当前规则的 pages 表按 path 取页面规则，拼成 hiker 的 ArticleListPageRule JSON。 */
    private String pageRuleJson(Object rule, String path) {
        try {
            int index = path.indexOf('?');
            if (index >= 0) path = path.substring(0, index);
            index = path.indexOf(';');
            if (index >= 0) path = path.substring(0, index);
            JSONObject object;
            if (rule instanceof JSONObject) {
                object = (JSONObject) rule;
            } else if (rule instanceof ArticleListRule) {
                object = JSON.parseObject(JSON.toJSONString(rule));
            } else if (rule instanceof String) {
                object = JSON.parseObject((String) rule);
            } else if (rule instanceof Map) {
                object = new JSONObject((Map) rule);
            } else if (rule instanceof JSONArray && !((JSONArray) rule).isEmpty()) {
                object = JSON.parseObject(JSON.toJSONString(((JSONArray) rule).get(0)));
            } else {
                HikerLog.w("hiker://page 取不到所属规则，url path=%s", path);
                return "";
            }
            JSONArray pages = object.getJSONArray("pages");
            if (pages == null) {
                HikerLog.w("规则没有 pages 表，无法取页面 path=%s", path);
                return "";
            }
            for (int i = 0; i < pages.size(); i++) {
                JSONObject page = pages.getJSONObject(i);
                if (page == null) continue;
                if (path.equals(page.getString("path"))) {
                    JSONObject result = new JSONObject();
                    result.put("rule", page.getString("rule"));
                    result.put("name", page.getString("name"));
                    result.put("path", page.getString("path"));
                    result.put("col_type", page.getString("col_type"));
                    result.put("preRule", page.getString("preRule"));
                    HikerLog.d("hiker://page 命中 path=%s len=%d", path, page.getString("rule") == null ? 0 : page.getString("rule").length());
                    return result.toJSONString();
                }
            }
            HikerLog.w("规则里没有 page：path=%s", path);
        } catch (Throwable e) {
            HikerLog.e(e, "hiker://page 解析失败 path=%s", path);
        }
        return "";
    }

    private Object fetchByHiker(String url, Object rule, boolean toHex) {
        if (url.startsWith("hiker://page/")) {
            // 对应 hiker PageParser.parsePageRule：页面规则以 JSON 返回（{rule, name, path, col_type}），
            // 规则里普遍写 JSON.parse(fetch('hiker://page/xx')).rule，返回裸代码会直接抛 JSON 解析错误。
            return pageRuleJson(rule, url.substring("hiker://page/".length()));
        }
        if (url.startsWith("hiker://files/") || url.startsWith("file://")) {
            String filePath = getFilePath(url);
            File file = new File(filePath);
            if (!file.exists()) return "";
            if (toHex) return StringUtil.bytesToHexString(HikerFiles.bytesOf(filePath));
            return HikerFiles.read(filePath);
        }
        if (url.startsWith("hiker://assets/")) return HikerEnv.assetString(url.substring("hiker://assets/".length()));
        // hiker://empty 等私有协议由 JS 侧自行处理；这里返回 false 让 fetch 正常发请求
        return false;
    }

    public static String getFilePath(String filePath) {
        return HikerFiles.path(filePath);
    }

    public static String getFilesDir() {
        return HikerEnv.filesRoot().getAbsolutePath() + File.separator;
    }

    public static String getJsDir() {
        return new File(HikerEnv.rulesRoot(), "js").getAbsolutePath() + File.separator;
    }

    public static boolean inJsDir(String path) {
        return path != null && path.contains(getJsDir());
    }

    private String getString(Object input) {
        Object res = argsNativeObjectAdjust(input);
        if (res instanceof String) {
            return (String) res;
        }
        return null;
    }

    private String tryGetString(Object input) throws Exception {
        Object res = argsNativeObjectAdjust(input);
        if (res instanceof String) {
            return (String) res;
        } else {
            throw new Exception("参数类型只能是字符串");
        }
    }

    private Object argsNativeObjectAdjust(Object input) {
        return argsNativeObjectAdjust(input, false);
    }

    private Object argsNativeObjectAdjust(Object input, boolean forParam) {
        if (isUndefined(input)) {
            return input;
        }
        if (input instanceof NativeObject) {
            JSONObject bodyJson = new JSONObject();
            NativeObject nativeBody = (NativeObject) input;
            for (Object key : nativeBody.keySet()) {
                Object value = nativeBody.get(key);
                if (!forParam || !"param".equals(key)) {
                    value = argsNativeObjectAdjust(value, forParam);
                }
                try {
                    bodyJson.put((String) key, value);
                } catch (JSONException e) {
                    e.printStackTrace();
                }
            }
            return bodyJson;
        }
        if (input instanceof NativeArray) {
            JSONArray jsonArray = new JSONArray();
            NativeArray nativeArray = (NativeArray) input;
            for (int i = 0; i < nativeArray.size(); i++) {
                Object value = nativeArray.get(i);
                value = argsNativeObjectAdjust(value, forParam);
                jsonArray.add(value);
            }

            return jsonArray;
        }

        if (input instanceof ConsString) {
            return input.toString();
        }

        if (input instanceof NativeJavaObject) {
            // 本体在这里是 unwrap 取回真正的 Java 对象（Map/List/数字…），不是 toString。
            // 拿字符串去当对象用，规则把 Java 集合塞进 body/head 时会拼出 "{a=1}" 这种废 JSON。
            Object unwrapped = ((NativeJavaObject) input).unwrap();
            return unwrapped == null ? input.toString() : unwrapped;
        }
        return input;
    }

    // ======================= 补齐的 JS API（照搬 hiker JSEngine 的 66 个方法） =======================

    /** 规则级变量：key 前拼规则标题，和 hiker 一致（同名 key 在不同规则里互不干扰）。 */
    @JSAnnotation(returnType = ReturnType.STRING)
    public String getMyVar(@Parameter("o") Object o, @Parameter("defaultVal") Object defaultVal, @Parameter("ruleTitleKey") Object r) {
        String rule = getRuleTitle(getString(r));
        Object res = argsNativeObjectAdjust(o);
        if (!(res instanceof String)) {
            return "";
        }
        return getVar(rule + "@" + res, defaultVal);
    }

    @JSAnnotation
    public void putMyVar(@Parameter("o") Object o, @Parameter("o2") Object o2, @Parameter("ruleTitleKey") Object r) {
        String rule = getRuleTitle(getString(r));
        Object res = argsNativeObjectAdjust(o);
        if (!(res instanceof String)) {
            return;
        }
        putVar2(rule + "@" + res, o2);
    }

    @JSAnnotation
    public void clearMyVar(@Parameter("o") Object o, @Parameter("ruleTitleKey") Object r) {
        String rule = getRuleTitle(getString(r));
        Object res = argsNativeObjectAdjust(o);
        if (!(res instanceof String)) {
            return;
        }
        varMap.remove(rule + "@" + res);
    }

    @JSAnnotation
    public void showLoading(@Parameter("o") Object o) {
        Object oo1 = argsNativeObjectAdjust(o);
        if (!(oo1 instanceof String)) {
            return;
        }
        HikerHost.loading(true, (String) oo1);
    }

    @JSAnnotation
    public void hideLoading() {
        HikerHost.loading(false, null);
    }

    @JSAnnotation(returnType = ReturnType.STRING)
    public String decodeStr(@Parameter("o1") Object o1, @Parameter("o2") Object o2) {
        Object oo1 = argsNativeObjectAdjust(o1);
        Object oo2 = argsNativeObjectAdjust(o2);
        if (!(oo1 instanceof String) || !(oo2 instanceof String)) {
            return "";
        }
        return HttpParser.decodeUrl((String) oo1, (String) oo2);
    }

    @JSAnnotation(returnType = ReturnType.STRING)
    public String encodeStr(@Parameter("o1") Object o1, @Parameter("o2") Object o2) {
        Object oo1 = argsNativeObjectAdjust(o1);
        Object oo2 = argsNativeObjectAdjust(o2);
        if (!(oo1 instanceof String) || !(oo2 instanceof String)) {
            return "";
        }
        return HttpParser.encodeUrl((String) oo1, (String) oo2);
    }

    @JSAnnotation(returnType = ReturnType.STRING)
    public String aesDecode(@Parameter("o1") Object o1, @Parameter("o2") Object o2) {
        Object oo1 = argsNativeObjectAdjust(o1);
        Object oo2 = argsNativeObjectAdjust(o2);
        if (!(oo1 instanceof String) || !(oo2 instanceof String)) {
            return "";
        }
        try {
            return AesUtil.decrypt((String) oo1, (String) oo2);
        } catch (Exception e) {
            return "";
        }
    }

    @JSAnnotation(returnType = ReturnType.STRING)
    public String aesEncode(@Parameter("o1") Object o1, @Parameter("o2") Object o2) {
        Object oo1 = argsNativeObjectAdjust(o1);
        Object oo2 = argsNativeObjectAdjust(o2);
        if (!(oo1 instanceof String) || !(oo2 instanceof String)) {
            return "";
        }
        try {
            return AesUtil.encrypt((String) oo1, (String) oo2);
        } catch (Exception e) {
            return "";
        }
    }

    /**
     * 规则里常写的 {@code eval(getCryptoJS())}：返回打包进 assets 的 CryptoJS 库源码，
     * eval 之后 {@code CryptoJS.enc.Utf8} / {@code CryptoJS.AES} 才可用（顺丰的 aes 页面第一行就是它）。
     * 库本身在 {@code app/src/main/assets/aes.js}（与海阔本体同位置：app 的 assets 一定会进包，
     * 放在 library 模块的 assets 里能不能进包要看打包链路，本体那套库当年就是直接放 app 的）。
     * 按需读一次后缓存。
     *
     * <p>读不到时**抛错**，不再返回空串：空串会让 {@code eval(getCryptoJS())} 静悄悄成功，
     * CryptoJS 仍是未定义，真正爆炸的地方落在规则自己的业务行（顺丰 aes 页第 18 行
     * {@code CryptoJS.enc.Utf8.parse}），报出来的 ReferenceError 看不出是库没读到。
     */
    @JSAnnotation(returnType = ReturnType.STRING)
    public String getCryptoJS() throws Exception {
        if (cryptoJs == null) {
            String js = HikerEnv.assetString("aes.js");
            if (StringUtil.isEmpty(js)) {
                HikerLog.e("getCryptoJS 读不到 assets/aes.js，规则无法使用 CryptoJS");
                throw new Exception("CryptoJS 库读取失败：assets/aes.js 不可用");
            }
            cryptoJs = js;
            HikerLog.i("getCryptoJS len=" + cryptoJs.length());
        }
        return cryptoJs;
    }

    /** RSA 加密；options 语义与 hiker 一致：config / type(1 公钥加 2 私钥加) / long / block。 */
    @JSAnnotation(returnType = ReturnType.STRING)
    public String rsaEncrypt(@Parameter("data") Object data, @Parameter("key") Object key, @Parameter("options") Object options) throws Exception {
        Object oData = argsNativeObjectAdjust(data);
        Object oKey = argsNativeObjectAdjust(key);
        if (!(oData instanceof String) || !(oKey instanceof String)) {
            return "";
        }
        int mLong = 1;
        int mType = 1;
        boolean mBlock = true;
        String mConfig = null;
        if (options != null && !isUndefined(options)) {
            Map op = (Map) argsNativeObjectAdjust(options);
            if (op.containsKey("config")) {
                try {
                    mConfig = (String) op.get("config");
                } catch (Exception e) {
                    e.printStackTrace();
                }
            }
            if (op.containsKey("type")) {
                try {
                    mType = ((Double) op.get("type")).intValue();
                } catch (Exception e) {
                    e.printStackTrace();
                }
            }
            if (op.containsKey("long")) {
                try {
                    mLong = ((Double) op.get("long")).intValue();
                } catch (Exception e) {
                    e.printStackTrace();
                }
            }
            if (op.containsKey("block")) {
                try {
                    mBlock = (Boolean) op.get("block");
                } catch (Exception e) {
                    e.printStackTrace();
                }
            }
        }
        String mData = (String) oData;
        String mKey = (String) oKey;
        try {
            switch (mType) {
                case 1:
                    return mConfig != null
                            ? RSAEncrypt.encryptByPublicKey(mData, mKey, mConfig, mLong, mBlock)
                            : RSAEncrypt.encryptByPublicKey(mData, mKey, mLong, mBlock);
                case 2:
                    return mConfig != null
                            ? RSAEncrypt.encryptByPrivateKey(mData, mKey, mConfig, mLong, mBlock)
                            : RSAEncrypt.encryptByPrivateKey(mData, mKey, mLong, mBlock);
                default:
                    return "";
            }
        } catch (Exception e) {
            return "";
        }
    }

    @JSAnnotation(returnType = ReturnType.STRING)
    public String rsaDecrypt(@Parameter("encryptBase64Data") Object encryptBase64Data, @Parameter("key") Object key, @Parameter("options") Object options) throws Exception {
        Object oData = argsNativeObjectAdjust(encryptBase64Data);
        Object oKey = argsNativeObjectAdjust(key);
        if (!(oData instanceof String) || !(oKey instanceof String)) {
            return "";
        }
        int mLong = 1;
        int mType = 1;
        boolean mBlock = true;
        String mConfig = null;
        if (options != null && !isUndefined(options)) {
            Map op = (Map) argsNativeObjectAdjust(options);
            if (op.containsKey("config")) {
                try {
                    mConfig = (String) op.get("config");
                } catch (Exception e) {
                    e.printStackTrace();
                }
            }
            if (op.containsKey("type")) {
                try {
                    mType = ((Double) op.get("type")).intValue();
                } catch (Exception e) {
                    e.printStackTrace();
                }
            }
            if (op.containsKey("long")) {
                try {
                    mLong = ((Double) op.get("long")).intValue();
                } catch (Exception e) {
                    e.printStackTrace();
                }
            }
            if (op.containsKey("block")) {
                try {
                    mBlock = (Boolean) op.get("block");
                } catch (Exception e) {
                    e.printStackTrace();
                }
            }
        }
        String mData = (String) oData;
        String mKey = (String) oKey;
        try {
            switch (mType) {
                case 1:
                    return mConfig != null
                            ? RSAEncrypt.decryptByPrivateKey(mData, mKey, mConfig, mLong, mBlock)
                            : RSAEncrypt.decryptByPrivateKey(mData, mKey, mLong, mBlock);
                case 2:
                    return mConfig != null
                            ? RSAEncrypt.decryptByPublicKey(mData, mKey, mConfig, mLong, mBlock)
                            : RSAEncrypt.decryptByPublicKey(mData, mKey, mLong, mBlock);
                default:
                    return "";
            }
        } catch (Exception e) {
            return "";
        }
    }

    @JSAnnotation(returnType = ReturnType.STRING)
    public String getRule(@Parameter("ruleStrKey") Object ruleStrKey) {
        return (String) argsNativeObjectAdjust(ruleStrKey);
    }

    @JSAnnotation
    public void refreshX5WebView(@Parameter("url") Object url) {
        HikerHost.ui("refreshWebView", (String) argsNativeObjectAdjust(url));
    }

    @JSAnnotation
    public void refreshX5Desc(@Parameter("desc") Object desc) {
        HikerHost.ui("refreshX5Height", (String) argsNativeObjectAdjust(desc));
    }

    @JSAnnotation(alias = "refresh")
    public void refreshPage(@Parameter("scrollTop") Object scrollTop) {
        Object top = argsNativeObjectAdjust(scrollTop);
        boolean toTop = top != null && !isUndefined(top) && top instanceof Boolean ? (Boolean) top : true;
        refreshPageCount.incrementAndGet();
        HikerHost.ui("refresh", String.valueOf(toTop));
    }

    /** 规则在本次解析里调用过几次 refreshPage（宿主无线程界面，用这个计数决定要不要重跑本页）。 */
    public int refreshPageCount() {
        return refreshPageCount.get();
    }

    @JSAnnotation
    public void back(@Parameter("refreshPage") Object refreshPage) {
        Object refresh = argsNativeObjectAdjust(refreshPage);
        boolean toRefresh = refresh != null && !isUndefined(refresh) && refresh instanceof Boolean ? (Boolean) refresh : true;
        HikerHost.ui("back", String.valueOf(toRefresh));
    }

    @JSAnnotation
    public void setLastChapterResult(@Parameter("o") Object o, @Parameter("callbackKey") Object callbackKey, @Parameter("ruleKey") Object ruleKey) {
        setStrResult(o, callbackKey, ruleKey);
    }

    @JSAnnotation(alias = "listen")
    public void addListener(@Parameter("event") Object event, @Parameter("listener") Object listener, @Parameter("callbackKey") Object callbackKey) {
        String callbackStr = (String) argsNativeObjectAdjust(callbackKey);
        OnFindCallBack onFindCallBack = callbackMap.get(callbackStr);
        if (onFindCallBack == null) {
            return;
        }
        Object event1 = argsNativeObjectAdjust(event);
        Object listener1 = argsNativeObjectAdjust(listener);
        if (event1 instanceof String && listener1 instanceof String) {
            onFindCallBack.onUpdate((String) event1, (String) listener1);
        }
    }

    /**
     * 搜索结果回调。手册原文：「setHomeResult 和 setSearchResult 支持混用，两者效果和 setResult 一致，
     * 软件会自动识别回调类型」。所以这里不再按 typeKey 分流，直接走同一条终态回调，
     * search 回调与 home 回调在 callbackMap 里是同一种对象，谁注册就给谁。
     */
    @JSAnnotation
    public void setSearchResult(@Parameter("o") Object o, @Parameter("callbackKey") Object callbackKey,
                                @Parameter("ruleKey") Object ruleKey, @Parameter("typeKey") Object typeKey) {
        callbackHomeResult(o, callbackKey, ruleKey, true);
    }

    @JSAnnotation
    public void setPageTitle(@Parameter("title") String o) {
        HikerEnv.kvPut(KEY_PAGE_TITLE, o == null ? "" : o);
        HikerHost.pageMeta("title", o);
    }

    @JSAnnotation
    public void setPagePicUrl(@Parameter("title") String o) {
        HikerHost.pageMeta("pic", o);
    }

    @JSAnnotation
    public void setLastChapterRule(@Parameter("rule") String o) {
        HikerHost.pageMeta("lastChapterRule", o);
    }

    @JSAnnotation
    public void copy(@Parameter("o") Object o) {
        String text = (String) argsNativeObjectAdjust(o);
        if (StringUtil.isNotEmpty(text) && !"undefined".equalsIgnoreCase(text)) {
            HikerHost.copy(text);
        }
    }

    @JSAnnotation
    public void saveImage(@Parameter("url") String o2, @Parameter("path") Object o1) {
        String path = (String) argsNativeObjectAdjust(o1);
        String urls = (String) argsNativeObjectAdjust(o2);
        if (StringUtil.isNotEmpty(path) && !"undefined".equalsIgnoreCase(path)
                && StringUtil.isNotEmpty(urls) && !"undefined".equalsIgnoreCase(urls)) {
            path = getFilePath(path);
            try {
                M3u8Utils.downloadSync(urls, path, null);
            } catch (Throwable e) {
                HikerLog.e(e, "saveImage 失败 %s", urls);
            }
        }
    }

    @JSAnnotation(returnType = ReturnType.BOOL, alias = "exist")
    public String fileExist(@Parameter("path") Object o1, @Parameter("ruleTitleKey") Object r) {
        String path = (String) argsNativeObjectAdjust(o1);
        if (StringUtil.isNotEmpty(path) && !"undefined".equalsIgnoreCase(path)) {
            String rule = getRuleTitle(getString(r));
            if (StringUtil.isNotEmpty(rule) && !path.contains(File.separator)) {
                path = getFilesDir() + rule + File.separator + path;
                return new File(path).exists() ? "true" : "false";
            }
            path = FileUtil.getExistFilePath(path);
            if (path != null) {
                return "true";
            }
        }
        return "false";
    }

    @JSAnnotation(returnType = ReturnType.JSON, alias = "bf")
    public String batchFetch(@Parameter("params") Object params, @Parameter("threadNum") Object threadNum, @Parameter("ruleKey") Object ruleKey) {
        Object res = argsNativeObjectAdjust(params);
        if (!(res instanceof JSONArray)) {
            return "[]";
        }
        JSONArray jsonArray = (JSONArray) res;
        return JSON.toJSONString(batchExecute(jsonArray, ruleKey, (index, url, options, ruleKey1) ->
                fetch(url, options, ruleKey1)));
    }

    @JSAnnotation(returnType = ReturnType.VOID, alias = "be")
    public void batchExecute(@Parameter("tasks") Object task, @Parameter("listener0") Object listener0,
                             @Parameter(value = "success", defaultInt = 0) Object success,
                             @Parameter("ruleKey") Object ruleKey) {
        JSONArray tasks = (JSONArray) argsNativeObjectAdjust(task, true);
        JSONObject listener = listener0 == null || isUndefined(listener0) ? null : (JSONObject) argsNativeObjectAdjust(listener0, true);

        BaseFunction listenerFunc = listener != null && listener.containsKey("func") ? (BaseFunction) listener.get("func") : null;
        Object listenerParam = listener == null ? null : listener.get("param");

        Context context = Context.getCurrentContext();
        int maxThread = Math.min(tasks.size(), 16);
        int successCount = tasks.size();
        Object oo1 = argsNativeObjectAdjust(success);
        if (oo1 instanceof Integer) {
            successCount = (Integer) oo1;
        } else if (oo1 instanceof Double) {
            successCount = ((Double) oo1).intValue();
        }
        if (successCount <= 0 || successCount > tasks.size()) {
            successCount = tasks.size();
        }
        ExecutorService jsExecutorService = new ThreadPoolExecutor(maxThread, maxThread,
                1L, TimeUnit.SECONDS, new LinkedBlockingDeque<>(4096));
        CountDownLatch countDownLatch = new CountDownLatch(tasks.size());
        AtomicInteger counter = new AtomicInteger(0);
        String tag = HikerEnv.uuid();
        for (int i = 0; i < tasks.size(); i++) {
            JSONObject jsonObject = (JSONObject) (tasks.get(i));
            int finalSuccessCount = successCount;
            jsExecutorService.execute(() -> {
                if (countDownLatch.getCount() > 0 && counter.get() >= finalSuccessCount) {
                    countDownLatch.countDown();
                    return;
                }
                HttpHelper.addTagForThread(tag);
                Context ctx = context.getFactory().enterContext();
                initRhino(ctx);
                long start = System.currentTimeMillis();
                String id = jsonObject.getString("id");
                String error = null;
                Object result = null;
                try {
                    BaseFunction func = (BaseFunction) jsonObject.get("func");
                    Object param = jsonObject.get("param");
                    Scriptable scope = func.getParentScope();
                    result = func.call(ctx, scope, scope, new Object[]{param});
                    counter.incrementAndGet();
                } catch (Exception e) {
                    e.printStackTrace();
                    error = e.getMessage();
                } finally {
                    synchronized (countDownLatch) {
                        try {
                            if (listenerFunc != null && counter.get() <= finalSuccessCount) {
                                Scriptable listenerScope = listenerFunc.getParentScope();
                                Object res = listenerFunc.call(ctx, listenerScope, listenerFunc, new Object[]{listenerParam, id, error, result});
                                if (res != null && !isUndefined(res)) {
                                    Object oo2 = argsNativeObjectAdjust(res);
                                    //用户主动返回了break表示已经获取到想要的结果了
                                    if ("break".equals(oo2)) {
                                        counter.getAndSet(finalSuccessCount);
                                    }
                                }
                            }
                        } catch (Exception e) {
                            e.printStackTrace();
                        }
                        try {
                            if (countDownLatch.getCount() > 0) {
                                countDownLatch.countDown();
                            }
                        } catch (Exception e) {
                            e.printStackTrace();
                        }
                        HikerLog.d("js task end, used %dms", System.currentTimeMillis() - start);
                        try {
                            if (Context.getCurrentContext() != null) {
                                Context.exit();
                            }
                        } catch (Throwable e) {
                            e.printStackTrace();
                        }

                        try {
                            if (countDownLatch.getCount() > 0 && counter.get() >= finalSuccessCount) {
                                for (long l = 0; l < countDownLatch.getCount(); l++) {
                                    countDownLatch.countDown();
                                }
                            }
                        } catch (Exception e) {
                            e.printStackTrace();
                        }
                    }
                }
            });
        }
        try {
            countDownLatch.await(tasks.size() / 16 * 30 + 30, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            e.printStackTrace();
        }
        HttpHelper.cancelByTag(tag);
        try {
            if (!jsExecutorService.isShutdown() && !jsExecutorService.isTerminated()) {
                jsExecutorService.shutdownNow();
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    @JSAnnotation(returnType = ReturnType.STRING)
    public String cacheM3u8(@Parameter("url") String url, @Parameter("options") Object options,
                            @Parameter(value = "fileName", defaultValue = "video.m3u8") String fileName,
                            @Parameter("ruleKey") Object ruleKey) {
        fileName = StringUtil.isEmpty(fileName) ? "video.m3u8" : fileName;
        String file = M3u8Utils.downloadM3u8(url, fileName, options, ruleKey);
        return file.equals(url) ? url : file + "##" + url;
    }

    @JSAnnotation(returnType = ReturnType.STRING)
    public String fixM3u8(@Parameter("url") String url, @Parameter("content") String content) {
        return M3u8Utils.fixPath(content, url);
    }

    @JSAnnotation(returnType = ReturnType.JSON, alias = "bcm")
    public String batchCacheM3u8(@Parameter("params") Object params, @Parameter("ruleKey") Object ruleKey) {
        Object res = argsNativeObjectAdjust(params);
        if (!(res instanceof JSONArray)) {
            return "[]";
        }
        JSONArray jsonArray = (JSONArray) res;
        return JSON.toJSONString(batchExecute(jsonArray, ruleKey, (index, url, options, ruleKey1) -> {
            String file = M3u8Utils.downloadM3u8(url, "video" + index + ".m3u8", options, ruleKey1);
            return file.equals(url) ? url : file + "##" + url;
        }));
    }

    /** 走 WebView 取网页最终源码；宿主不实现时返回空串（规则里通常还会回退到 fetch）。 */
    @JSAnnotation(returnType = ReturnType.STRING, alias = "fcbw")
    public String fetchCodeByWebView(@Parameter("url") String url, @Parameter("options") Object options) {
        Map<String, Object> op = options == null || isUndefined(options) ? null : (Map<String, Object>) argsNativeObjectAdjust(options);
        HikerHost.WebBridge web = HikerHost.web();
        if (web == null) {
            HikerLog.w("fetchCodeByWebView：宿主未接 WebView 桥，url=%s", url);
            return HikerHost.fetchByWebView(url, op);
        }
        long start = System.currentTimeMillis();
        // WebView 抓页面可能跑十几秒，这期间页面等待不能按「静默」判死。
        com.fongmi.hiker.engine.HikerEngine.beginScriptCall();
        String html;
        try {
            html = web.html(url, webHeaders(op), webBlockRules(op), webTimeout(op), webString(op, "checkJs"));
        } finally {
            com.fongmi.hiker.engine.HikerEngine.endScriptCall();
        }
        HikerLog.d("fetchCodeByWebView url=%s len=%d cost=%dms", url, html == null ? 0 : html.length(), System.currentTimeMillis() - start);
        return html == null ? "" : html;
    }

    @SuppressWarnings("unchecked")
    private Map<String, String> webHeaders(Map<String, Object> op) {
        Map<String, String> headers = new HashMap<>();
        if (op == null) return headers;
        Object raw = op.get("headers");
        if (raw == null) raw = op.get("header");
        if (!(raw instanceof Map)) return headers;
        for (Map.Entry<Object, Object> entry : ((Map<Object, Object>) raw).entrySet()) {
            if (entry.getKey() == null) continue;
            headers.put(String.valueOf(entry.getKey()), entry.getValue() == null ? "" : String.valueOf(entry.getValue()));
        }
        return headers;
    }

    private List<String> webBlockRules(Map<String, Object> op) {
        List<String> rules = new ArrayList<>();
        if (op == null) return rules;
        Object raw = op.get("blockRules");
        if (!(raw instanceof List)) return rules;
        for (Object item : (List<?>) raw) {
            if (item != null) rules.add(String.valueOf(item));
        }
        return rules;
    }

    /**
     * 选项里的毫秒数（{@code timeout} / {@code checkTime} / {@code registerTask.time}）。
     *
     * <p>这些值在 JS 里是 {@code Number}：解释模式下数字字面量到手就是 {@code Double}，
     * 先 {@code String.valueOf} 再 {@code Long.parseLong} 会拿到 {@code "30000.0"} 直接抛异常，
     * 选项被静默换成默认值（设了 timeout 等于没设）。所以按数字读，字符串才走解析。
     */
    private long millisOf(Object raw, long def) {
        if (raw == null) return def;
        Object value = argsNativeObjectAdjust(raw);
        long result = -1;
        if (value instanceof Number) {
            result = (long) Math.round(((Number) value).doubleValue());
        } else if (value instanceof CharSequence) {
            try {
                result = (long) Math.round(Double.parseDouble(value.toString().trim()));
            } catch (Throwable ignored) {
            }
        }
        return result > 0 ? result : def;
    }

    /**
     * {@code fetchCodeByWebView}/{@code executeWebRule} 的等待时限，毫秒。
     *
     * <p>本体（8.83 {@code JSEngine.fetchCodeByWebView}）的判定是
     * {@code if (parseInt < 1000 && parseInt <= 30000) await(parseInt, MILLISECONDS) else await(30, SECONDS)}
     * —— 也就是说规则写 {@code timeout: 10000} 在本体里同样只会等 30 秒，只有 {@code < 1000} 的值才真的被当成毫秒用。
     * 这里按同一口径来：小值照用、其余一律 30 秒。曾经这里是「写了多少就等多少」，规则写 10000 的慢页面
     * 在宿主 10 秒就收手，本体却等到 30 秒才收手，同一份规则在两边抓到的内容不一样。
     */
    private long webTimeout(Map<String, Object> op) {
        if (op == null) return 30000L;
        long value = millisOf(op.get("timeout"), 30000L);
        if (value >= 1000L) {
            if (value != 30000L) {
                HikerLog.d("webView timeout 选项 %dms 超出本体口径，按 30000ms 等待", value);
            }
            return 30000L;
        }
        return value;
    }

    /** extra.ua 的枚举名换成真 UA 串；认不出就当它是 UA 本身。 */
    private String uaContent(String ua) {
        if (StringUtil.isEmpty(ua)) return "";
        String value = ua.trim();
        String lower = value.toLowerCase();
        try {
            if ("windows".equals(lower) || "pc".equals(lower) || "auto".equals(lower)) {
                return com.fongmi.hiker.constants.UAEnum.getByCode("pc").getContent();
            }
            if ("mobile".equals(lower) || "android".equals(lower) || "iphone".equals(lower)) {
                return com.fongmi.hiker.constants.UAEnum.getByCode("mobile").getContent();
            }
        } catch (Throwable e) {
            HikerLog.w("executeWebRule ua 枚举解析失败：%s", ua);
        }
        return value;
    }

    private String webString(Map<String, Object> op, String key) {
        if (op == null) return "";
        Object raw = op.get(key);
        if (raw == null) return "";
        Object value = argsNativeObjectAdjust(raw);
        return value == null ? "" : String.valueOf(value);
    }

    @JSAnnotation
    public void writeFile(@Parameter("filePath") String filePath, @Parameter("content") String content) {
        stringToFile(content, getFilePath(filePath), null);
    }

    @JSAnnotation(returnType = ReturnType.STRING)
    public String getPath(@Parameter("filePath") String filePath) {
        return "file://" + getFilePath(filePath);
    }

    @JSAnnotation
    public void saveFile(@Parameter("filePath") String filePath, @Parameter("content") String content, @Parameter("ruleTitleKey") Object r) {
        String rule = getRuleTitle(getString(r));
        if (filePath.startsWith("hiker://files/")) {
            stringToFile(content, getFilePath(filePath), null);
            return;
        }
        String[] split = filePath.split(File.separator);
        filePath = split[split.length - 1];
        filePath = getFilesDir() + rule + File.separator + filePath;
        stringToFile(content, filePath, rule);
    }

    @JSAnnotation(returnType = ReturnType.STRING)
    public String readFile(@Parameter("filePath") String filePath, @Parameter("ruleTitleKey") Object r) {
        String rule = getRuleTitle(getString(r));
        if (filePath.contains(File.separator)) {
            //公开读
            return fileToString(new File(getFilePath(filePath)), null);
        }
        //私有读
        String[] split = filePath.split(File.separator);
        filePath = split[split.length - 1];
        filePath = getFilesDir() + rule + File.separator + filePath;
        return fileToString(new File(filePath), rule);
    }

    @JSAnnotation
    public void deleteFile(@Parameter("filePath") String filePath, @Parameter("ruleTitleKey") Object r) {
        String rule = getRuleTitle(getString(r));
        if (filePath.contains(File.separator)) {
            File file = new File(getFilePath(filePath));
            if (file.exists()) {
                //noinspection ResultOfMethodCallIgnored
                file.delete();
            }
        }
        String[] split = filePath.split(File.separator);
        filePath = split[split.length - 1];
        filePath = getFilesDir() + rule + File.separator + filePath;
        File file = new File(filePath);
        if (file.exists()) {
            //noinspection ResultOfMethodCallIgnored
            file.delete();
        }
    }

    private String fileToString(File file, String rule) {
        if (!file.exists()) return "";
        String path = file.getAbsolutePath();
        if (path.endsWith(".zip") || path.endsWith(".db") || path.endsWith(".apk")
                || path.endsWith(".mp4") || path.endsWith(".png") || path.endsWith(".jpg")
                || path.contains(File.separator + "backup" + File.separator)) {
            return "";
        }
        if (StringUtil.isNotEmpty(rule)) {
            String key = getItemNow("i--", "", rule);
            if (StringUtil.isNotEmpty(key)) {
                return aesDecode(key, FileUtil.fileToString(path));
            }
        } else {
            String filesDir = getFilesDir();
            if (path.contains(filesDir)) {
                return "";
            }
        }
        return FileUtil.fileToString(path);
    }

    private void stringToFile(String content, String path, String rule) {
        try {
            if (path.endsWith(".zip") || path.endsWith(".db") || path.endsWith(".apk")
                    || path.endsWith(".mp4") || path.endsWith(".png") || path.endsWith(".jpg")
                    || path.contains(File.separator + "backup" + File.separator)) {
                return;
            }
            if (StringUtil.isNotEmpty(rule)) {
                String defaultKey = String.valueOf(System.currentTimeMillis());
                String key = getItemNow("i--", defaultKey, rule);
                if (StringUtil.isNotEmpty(key)) {
                    if (defaultKey.equals(key)) {
                        setItemNow("i--", defaultKey, rule);
                    }
                    FileUtil.stringToFile(aesEncode(key, content), path);
                    return;
                }
            } else {
                String filesDir = getFilesDir();
                if (path.contains(filesDir) || inJsDir(path)) {
                    //私有文件目录或者JS插件目录且文件名包含点的不允许写入
                    return;
                }
            }
            FileUtil.stringToFile(content, path);
        } catch (IOException e) {
            e.printStackTrace();
        }
    }

    // ---------------- 条目增删改查（手册「动态刷新界面元素」） ----------------
    // 这些接口操作的是「当前这一页的条目表」本身：id 取自条目 extra 里的 id，cls 取自 extra.cls。
    // 引擎自己持有这份表并在改动后整表回推，宿主列表照旧由回调刷新，不需要额外改 UI。

    private final java.util.List<ArticleList> pageItems = java.util.Collections.synchronizedList(new java.util.ArrayList<>());
    private Runnable pageItemsPublish;

    /** 由解析桥在把结果交给页面前调用，登记本页条目表与回推方式。 */
    public void setPageItems(java.util.List<ArticleList> items, Runnable publish) {
        pageItems.clear();
        if (items != null) pageItems.addAll(items);
        pageItemsPublish = publish;
    }

    /** 本页条目表的一份快照（宿主侧取结果时用同一个对象顺序）。 */
    public java.util.List<ArticleList> getPageItems() {
        synchronized (pageItems) {
            return new java.util.ArrayList<>(pageItems);
        }
    }

    private void publishPageItems() {
        Runnable publish = pageItemsPublish;
        if (publish == null) return;
        try {
            publish.run();
        } catch (Throwable e) {
            HikerLog.w("条目刷新回推失败：%s", e.getMessage());
        }
    }

    private static String extraOf(ArticleList item) {
        return item == null ? "" : item.getExtra();
    }

    private static JSONObject extraJson(ArticleList item) {
        String extra = extraOf(item);
        if (StringUtil.isEmpty(extra) || !extra.trim().startsWith("{")) return null;
        try {
            return JSON.parseObject(extra);
        } catch (Throwable e) {
            return null;
        }
    }

    /** 条目 id 在 extra.id 上（手册：extra 中的 id 必须全局唯一）。 */
    private static String idOf(ArticleList item) {
        JSONObject extra = extraJson(item);
        return extra == null ? "" : extra.getString("id");
    }

    private static boolean clsMatch(ArticleList item, String cls) {
        JSONObject extra = extraJson(item);
        String value = extra == null ? "" : extra.getString("cls");
        if (StringUtil.isEmpty(value)) return false;
        for (String one : value.split("\\s+")) {
            if (one.equals(cls)) return true;
        }
        return false;
    }

    private static ArticleList fromJson(JSONObject json) {
        ArticleList item = new ArticleList();
        item.setTitle(json.getString("title"));
        item.setUrl(json.getString("url"));
        if (json.containsKey("img")) item.setPic(json.getString("img"));
        else if (json.containsKey("pic_url")) item.setPic(json.getString("pic_url"));
        else item.setPic(json.getString("pic"));
        item.setDesc(json.getString("desc"));
        item.setContent(json.getString("content"));
        item.setType(json.getString("col_type"));
        Object extra = json.get("extra");
        item.setExtra(extra == null ? "" : JSON.toJSONString(extra));
        return item;
    }

    private static JSONObject toJson(ArticleList item) {
        JSONObject json = new JSONObject();
        json.put("title", item.getTitle());
        json.put("url", item.getUrl());
        json.put("pic_url", item.getPic());
        json.put("desc", item.getDesc());
        json.put("content", item.getContent());
        json.put("col_type", item.getType());
        String extra = extraOf(item);
        if (StringUtil.isNotEmpty(extra) && extra.trim().startsWith("{")) json.put("extra", JSON.parseObject(extra));
        return json;
    }

    /** json 自带条目标识：{@code extra.id}（海阔的 ArticleList 基类字段）。 */
    private String idOfJson(JSONObject json) {
        if (json == null) return null;
        Object extra = json.get("extra");
        if (extra == null) return null;
        try {
            JSONObject object = extra instanceof JSONObject ? (JSONObject) extra : JSON.parseObject(String.valueOf(extra));
            if (object == null) return null;
            Object id = object.get("id");
            return id == null ? null : String.valueOf(id);
        } catch (Throwable e) {
            return null;
        }
    }

    private int indexOfId(String id) {
        synchronized (pageItems) {
            for (int i = 0; i < pageItems.size(); i++) {
                if (id != null && id.equals(idOf(pageItems.get(i)))) return i;
            }
        }
        return -1;
    }

    /** 只覆盖传进来的字段（手册：支持刷新所有属性，也可以只刷新某一项）。 */
    private void mergeItem(ArticleList item, JSONObject json) {
        if (json.containsKey("title")) item.setTitle(json.getString("title"));
        if (json.containsKey("url")) item.setUrl(json.getString("url"));
        if (json.containsKey("img")) item.setPic(json.getString("img"));
        else if (json.containsKey("pic_url")) item.setPic(json.getString("pic_url"));
        else if (json.containsKey("pic")) item.setPic(json.getString("pic"));
        if (json.containsKey("desc")) item.setDesc(json.getString("desc"));
        if (json.containsKey("content")) item.setContent(json.getString("content"));
        if (json.containsKey("col_type")) item.setType(json.getString("col_type"));
        if (json.containsKey("extra")) item.setExtra(JSON.toJSONString(json.get("extra")));
    }

    @JSAnnotation
    public void updateItem(@Parameter("id") Object o1, @Parameter("o") Object o) throws Exception {
        Object res = argsNativeObjectAdjust(o);
        Object res1 = argsNativeObjectAdjust(o1);
        JSONObject target;
        String id = null;
        if (res1 instanceof JSONObject) {
            target = (JSONObject) res1;
        } else if (res1 instanceof String) {
            id = (String) res1;
            if (!(res instanceof JSONObject)) throw new Exception("updateItem：格式有误，只支持json");
            target = (JSONObject) res;
        } else {
            throw new Exception("updateItem：格式有误，请传入ID字符串或json");
        }
        int index = indexOfId(id);
        if (index < 0) {
            // 脚本常写成 updateItem(item) 只给一个 json（展开简介、收藏态翻转都是这样），
            // 这时定位靠 json 自带的 extra.id（海阔原版就是这么取的：
            // anchorId = articleList.getBaseExtra().getId()）。少了这一步，id 恒为 null，
            // 条目永远定位不到，界面表现就是「点了只闪一下，什么都没变」。
            String own = idOfJson(target);
            if (!TextUtils.isEmpty(own)) index = indexOfId(own);
            if (index >= 0) id = own;
        }
        if (index < 0) {
            HikerLog.w("updateItem：本页没有 id=%s 的条目，已忽略", id);
            return;
        }
        synchronized (pageItems) {
            mergeItem(pageItems.get(index), target);
        }
        publishPageItems();
    }

    @JSAnnotation
    public void addItemAfter(@Parameter("id") Object id, @Parameter("o") Object o) throws Exception {
        addItem0(id, o, true);
    }

    @JSAnnotation
    public void addItemBefore(@Parameter("id") Object id, @Parameter("o") Object o) throws Exception {
        addItem0(id, o, false);
    }

    private void addItem0(Object id, Object o, boolean after) throws Exception {
        Object res1 = argsNativeObjectAdjust(id);
        if (!(res1 instanceof String)) throw new Exception("addItem：格式有误，请传入ID字符串");
        Object res = argsNativeObjectAdjust(o);
        java.util.List<ArticleList> add = new java.util.ArrayList<>();
        if (res instanceof JSONObject) {
            add.add(fromJson((JSONObject) res));
        } else if (res instanceof JSONArray) {
            JSONArray array = (JSONArray) res;
            for (int i = 0; i < array.size(); i++) {
                Object one = argsNativeObjectAdjust(array.get(i));
                if (one instanceof JSONObject) add.add(fromJson((JSONObject) one));
            }
        } else {
            throw new Exception("addItem：格式有误，只支持json");
        }
        int index = indexOfId((String) res1);
        if (index < 0) {
            HikerLog.w("addItem：本页没有 id=%s 的锚点，追加到末尾", res1);
            index = pageItems.size() - 1;
            after = true;
        }
        synchronized (pageItems) {
            pageItems.addAll(after ? index + 1 : index, add);
        }
        HikerLog.d("addItem id=%s after=%s count=%d", res1, String.valueOf(after), add.size());
        publishPageItems();
    }

    @JSAnnotation
    public void deleteItem(@Parameter("o") Object o, @Parameter("ruleKey") Object ruleKey) throws Exception {
        Object res = argsNativeObjectAdjust(o);
        java.util.List<String> ids = new java.util.ArrayList<>();
        if (res instanceof String) {
            ids.add((String) res);
        } else if (res instanceof JSONArray) {
            JSONArray array = (JSONArray) res;
            for (int i = 0; i < array.size(); i++) ids.add(String.valueOf(argsNativeObjectAdjust(array.get(i))));
        } else {
            throw new Exception("deleteItem：格式有误，请传入ID字符串");
        }
        int removed = 0;
        synchronized (pageItems) {
            for (String id : ids) {
                int index = indexOfId(id);
                if (index >= 0) {
                    pageItems.remove(index);
                    removed++;
                }
            }
        }
        HikerLog.d("deleteItem ids=%s removed=%d", ids, removed);
        publishPageItems();
    }

    @JSAnnotation
    public void deleteItemByCls(@Parameter("o") Object o) throws Exception {
        Object res = argsNativeObjectAdjust(o);
        if (!(res instanceof String)) throw new Exception("deleteItemByCls：格式有误，请传入cls字符串");
        String cls = (String) res;
        int removed = 0;
        synchronized (pageItems) {
            for (int i = pageItems.size() - 1; i >= 0; i--) {
                if (clsMatch(pageItems.get(i), cls)) {
                    pageItems.remove(i);
                    removed++;
                }
            }
        }
        HikerLog.d("deleteItemByCls cls=%s removed=%d", cls, removed);
        publishPageItems();
    }

    @JSAnnotation(returnType = ReturnType.JSON, alias = "findItem")
    public Object _findItem(@Parameter("o") Object o) throws Exception {
        Object res = argsNativeObjectAdjust(o);
        if (!(res instanceof String)) throw new Exception("findItem：格式有误，请传入ID字符串");
        int index = indexOfId((String) res);
        if (index < 0) return "null";
        synchronized (pageItems) {
            return toJson(pageItems.get(index)).toJSONString();
        }
    }

    @JSAnnotation(returnType = ReturnType.JSON, alias = "findItemsByCls")
    public Object _findItemsByCls(@Parameter("o") Object o) throws Exception {
        Object res = argsNativeObjectAdjust(o);
        if (!(res instanceof String)) throw new Exception("findItemsByCls：格式有误，请传入cls字符串");
        JSONArray out = new JSONArray();
        synchronized (pageItems) {
            for (ArticleList item : pageItems) {
                if (clsMatch(item, (String) res)) out.add(toJson(item));
            }
        }
        return out.toJSONString();
    }

    // ---------------- 页面级 storage 作用域（详情页按影片隔离，只在内存，不落盘） ----------------
    //
    // hiker 的 getItem/setItem 是「规则级」存储：整个小程序共用一份、还写盘。规则作者写详情页的
    // 展开态这类 UI 状态时用的都是固定 key（河豚就是 desc），于是上一部片展开过，下一部片的
    // 第一次点击会按存储认为「已经是展开态」而去执行收起——表现就是点一下只闪一下、第二次才好。
    //
    // 这里按页面身份再加一层作用域：详情页（有 vodId）读写走内存作用域，键是「规则 + 影片」；
    // 列表页不加作用域，仍是原来的规则级存储，跨会话照旧保留（分类选择这类状态本来就该记住）。
    // 详情页作用域只在内存、随会话释放：UI 状态跨会话记住没有意义，还会把 storage 越堆越大。
    private static final ThreadLocal<String> STORAGE_SCOPE = new ThreadLocal<>();

    private static final java.util.Map<String, java.util.HashMap<String, String>> SCOPE_ITEMS = new java.util.HashMap<>();

    /**
     * 设置当前脚本执行时所属的页面作用域；空串代表「规则级」，即原来的行为。
     *
     * <p>用 ThreadLocal 而不是实例字段：JSEngine 是单例，网页端和海阔视图都可能并发跑脚本，
     * 一个全局字段会被相邻请求串掉（详情页的作用域漏到分类页请求上，分类页的状态就写不落盘了）。
     */
    public void setStorageScope(String scope) {
        if (scope == null || scope.isEmpty()) STORAGE_SCOPE.remove();
        else STORAGE_SCOPE.set(scope);
    }

    public String getStorageScope() {
        String scope = STORAGE_SCOPE.get();
        return scope == null ? "" : scope;
    }

    private String storageScope() {
        return getStorageScope();
    }

    private static final java.util.Set<String> SCOPE_MISS_LOGGED = new java.util.HashSet<>();

    private void logScopeMiss(String scope, String key) {
        String k = scope + "|" + key;
        boolean first;
        synchronized (SCOPE_MISS_LOGGED) {
            first = SCOPE_MISS_LOGGED.add(k);
        }
        if (first) HikerLog.d("getItem 页面作用域未命中，按默认值 scope=%s key=%s", scope, key);
    }

    private String scopedGet(String key) {
        String scope = storageScope();
        if (StringUtil.isEmpty(scope) || StringUtil.isEmpty(key)) return null;
        synchronized (SCOPE_ITEMS) {
            java.util.HashMap<String, String> map = SCOPE_ITEMS.get(scope);
            return map == null ? null : map.get(key);
        }
    }

    private void scopedPut(String key, String value) {
        String scope = storageScope();
        if (StringUtil.isEmpty(scope) || StringUtil.isEmpty(key)) return;
        synchronized (SCOPE_ITEMS) {
            java.util.HashMap<String, String> map = SCOPE_ITEMS.get(scope);
            if (map == null) {
                map = new java.util.HashMap<>();
                SCOPE_ITEMS.put(scope, map);
            }
            map.put(key, value == null ? "" : value);
        }
        HikerLog.d("setItem 页面作用域 scope=%s key=%s", scope, key);
    }

    /** 释放某个前缀下的全部页面作用域（离开这个源/这部片时调用，避免内存里越攒越多）。 */
    public static void releaseStorageScope(String prefix) {
        if (StringUtil.isEmpty(prefix)) return;
        synchronized (SCOPE_ITEMS) {
            java.util.Iterator<String> it = SCOPE_ITEMS.keySet().iterator();
            while (it.hasNext()) {
                String k = it.next();
                if (k != null && k.startsWith(prefix)) it.remove();
            }
        }
    }

    // ---------------- 规则级 storage（$.getItem / $.setItem / $.clearItem） ----------------

    private String getItemNow(String key, String defaultValue, String r) {
        String scope = storageScope();
        if (StringUtil.isNotEmpty(scope)) {
            // 详情页是一个独立作用域：命中就看这部片自己的值，没命中就是「这部片还没存过」，
            // 直接返回调用方给的默认值。这里不能回落到规则级——规则级里可能还留着上一步
            // 写进去的页面状态（desc=1 这种），一回落第一次点击又按「已展开」去执行收起。
            String scoped = scopedGet(key);
            if (scoped != null) return scoped;
            if (StringUtil.isNotEmpty(key)) logScopeMiss(scope, key);
            return defaultValue;
        }
        if (StringUtil.isNotEmpty(key) && StringUtil.isNotEmpty(r)) {
            HikerHost.RuleBridge bridge = HikerHost.rules();
            String json = bridge == null ? null : bridge.jsonByTitle(r);
            if (json == null) {
                // 取不到规则（还没落库 / 宿主没接桥）也要按手册语义返回调用方给的默认值：
                // getItem 的第二个参数就是「没存过时的值」。这里以前返回空串，规则里
                // `let now = getItem('now','推荐期刊')` 会拿到 ''，后面的分类分支全不成立，
                // 列表就只剩控件条目（期刊杂志这类规则的空列表就是这个原因）。
                HikerLog.w("getItem 找不到规则「%s」，用默认值：%s", r, defaultValue);
                return defaultValue;
            }
            return getItemFromRuleJson(key, defaultValue, json);
        }
        return defaultValue;
    }

    private String getItemFromRuleJson(String key, String defaultValue, String ruleJson) {
        try {
            JSONObject rule = JSON.parseObject(ruleJson);
            String storage = rule == null ? null : rule.getString("storage");
            if (StringUtil.isEmpty(storage)) return defaultValue;
            JSONObject jsonObject = JSON.parseObject(storage);
            if (jsonObject != null && jsonObject.containsKey(key)) {
                return jsonObject.getString(key);
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
        return defaultValue;
    }

    private void setItemNow(String key, String value, String r) {
        if (StringUtil.isEmpty(key) || StringUtil.isEmpty(r)) return;
        if (StringUtil.isNotEmpty(storageScope())) {
            scopedPut(key, value);
            return;
        }
        HikerHost.RuleBridge bridge = HikerHost.rules();
        if (bridge == null) {
            HikerLog.w("setItem 无宿主实现，已忽略 rule=%s key=%s", r, key);
            return;
        }
        String ruleJson = bridge.jsonByTitle(r);
        if (ruleJson == null) {
            HikerLog.w("setItem 找不到规则「%s」", r);
            return;
        }
        try {
            JSONObject storage;
            JSONObject rule = JSON.parseObject(ruleJson);
            String old = rule.getString("storage");
            storage = StringUtil.isEmpty(old) ? new JSONObject() : JSON.parseObject(old);
            storage.put(key, value);
            if (bridge.saveStorage(r, storage.toJSONString())) {
                HikerLog.d("setItem ok rule=%s key=%s", r, key);
            }
        } catch (Exception e) {
            HikerLog.e(e, "setItem 失败 rule=%s key=%s", r, key);
        }
    }

    @JSAnnotation(returnType = ReturnType.STRING)
    public String getItem(@Parameter("key") Object k1, @Parameter("def") Object def, @Parameter("ruleTitleKey") Object rule) {
        String key = getString(k1);
        String defaultValue = getString(def);
        String r = getRuleTitle(getString(rule));
        return getItemNow(key, defaultValue, r);
    }

    @JSAnnotation
    public void clearItem(@Parameter("key") Object k1, @Parameter("ruleTitleKey") Object rule) {
        String key = getString(k1);
        String r = getRuleTitle(getString(rule));
        if (StringUtil.isEmpty(key) || StringUtil.isEmpty(r)) return;
        if (StringUtil.isNotEmpty(storageScope())) {
            // 详情页作用域里的键只在内存里，清它不能顺带去动规则级那份。
            String scope = storageScope();
            synchronized (SCOPE_ITEMS) {
                java.util.HashMap<String, String> map = SCOPE_ITEMS.get(scope);
                if (map != null) map.remove(key);
            }
            HikerLog.d("clearItem 页面作用域 scope=%s key=%s", scope, key);
            return;
        }
        HikerHost.RuleBridge bridge = HikerHost.rules();
        if (bridge == null) {
            HikerLog.w("clearItem 无宿主实现，已忽略");
            return;
        }
        String ruleJson = bridge.jsonByTitle(r);
        if (ruleJson == null) return;
        try {
            JSONObject rule1 = JSON.parseObject(ruleJson);
            String old = rule1.getString("storage");
            if (StringUtil.isEmpty(old)) return;
            JSONObject storage = JSON.parseObject(old);
            storage.remove(key);
            bridge.saveStorage(r, storage.toJSONString());
        } catch (Exception e) {
            HikerLog.e(e, "clearItem 失败 rule=%s key=%s", r, key);
        }
    }

    @JSAnnotation
    public void setItem(@Parameter("key") Object k1, @Parameter("v") Object v, @Parameter("ruleTitleKey") Object rule) throws Exception {
        String key = tryGetString(k1);
        String value = tryGetString(v);
        String r = getRuleTitle(getString(rule));
        setItemNow(key, value, r);
    }

    @JSAnnotation(returnType = ReturnType.JSON)
    public String getColTypes() {
        return JSON.toJSONString(ArticleColTypeEnum.getCodeArray());
    }

    @JSAnnotation(returnType = ReturnType.JSON)
    public String getLastRules(@Parameter("c") Object c) {
        int count;
        if (c == null || isUndefined(c)) {
            count = 12;
        } else {
            Object oo1 = argsNativeObjectAdjust(c);
            if (oo1 instanceof Integer) {
                count = (Integer) oo1;
            } else if (oo1 instanceof Double) {
                count = ((Double) oo1).intValue();
            } else {
                return "[]";
            }
            if (count == -1) count = Integer.MAX_VALUE;
        }
        HikerHost.RuleBridge bridge = HikerHost.rules();
        if (bridge == null) return "[]";
        List<ArticleListRule> rules = new ArrayList<>();
        for (String json : bridge.allJson()) {
            try {
                ArticleListRule rule = JSON.parseObject(json, ArticleListRule.class);
                if (rule != null) rules.add(rule);
            } catch (Exception e) {
                e.printStackTrace();
            }
        }
        List<ArticleListRule> result = new ArrayList<>();
        Collections.sort(rules, (o1, o2) -> Long.compare(o2.getLastUseTime(), o1.getLastUseTime()));
        for (int i = 0; i < rules.size() && i < count; i++) {
            if (rules.get(i).getLastUseTime() <= 0) continue;
            result.add(rules.get(i));
        }
        return JSON.toJSONString(result, JSONPreFilter.getShareFilter());
    }

    @JSAnnotation(returnType = ReturnType.STRING)
    public String getRuleCount() {
        HikerHost.RuleBridge bridge = HikerHost.rules();
        return String.valueOf(bridge == null ? 0 : bridge.allJson().size());
    }

    // ---------------- 订阅 / 云剪贴板 / require 缓存 ----------------

    @JSAnnotation(returnType = ReturnType.BOOL)
    public String hasHomeSub(@Parameter("url") Object url) {
        Object oo1 = argsNativeObjectAdjust(url);
        if (!(oo1 instanceof String) || StringUtil.isEmpty((String) oo1)) {
            return Boolean.FALSE.toString();
        }
        String urls = (String) oo1;
        for (String record : HikerEnv.kvGet("homeSubRecords", "[]").split("\\$\\$")) {
            if (record.contains("\"url\":\"" + urls + "\"")) return Boolean.TRUE.toString();
        }
        return Boolean.FALSE.toString();
    }

    @JSAnnotation(returnType = ReturnType.JSON)
    public String getHomeSub() {
        return HikerEnv.kvGet("homeSubRecords", "[]");
    }

    /** 海阔的云剪贴板服务没开源（RuleImporterManager 在公开源码里整类缺失），同步渠道列表给空。 */
    @JSAnnotation(returnType = ReturnType.JSON)
    public String getPastes() {
        HikerLog.w("getPastes：海阔云剪贴板服务端未开源，返回空列表");
        return "[]";
    }

    /** 没有修饰的粘贴服务，按普通链接抓取处理；规则里通常还会自己 fetch。 */
    @JSAnnotation(returnType = ReturnType.STRING)
    public String parsePaste(@Parameter("url") Object url) {
        String link = getString(url);
        if (StringUtil.isEmpty(link)) return "";
        HikerLog.d("parsePaste 按 http 直取 %s", link);
        return M3u8Utils.getSync(link, null);
    }

    @JSAnnotation(returnType = ReturnType.STRING)
    public String sharePaste(@Parameter("content") Object c, @Parameter("paste") Object p) {
        HikerLog.w("sharePaste：海阔云剪贴板服务端未开源，无法生成短码");
        return "";
    }

    @JSAnnotation(returnType = ReturnType.STRING)
    public String getPrivateJS(@Parameter("c") Object c) throws Exception {
        return AesUtil.encrypt(AES_DEFAULT_KEY, tryGetString(c));
    }

    @JSAnnotation(returnType = ReturnType.OBJECT)
    public Object evalPrivateJS(@Parameter("c") Object c, @Parameter("evalKey") Object obj) throws Exception {
        String code = tryGetString(c);
        code = AesUtil.decrypt(AES_DEFAULT_KEY, code);
        return evalWithEvalFunction(obj, code);
    }

    @JSAnnotation(returnType = ReturnType.OBJECT)
    public Object hexToBytes(@Parameter("c") Object c, @Parameter("evalKey") Object obj) throws Exception {
        String code = tryGetString(c);
        code = "let hexString = \"" + code + "\";\n" +
                "let MAP_HEX = {\n" +
                "    0: 0,\n    1: 1,\n    2: 2,\n    3: 3,\n    4: 4,\n    5: 5,\n    6: 6,\n    7: 7,\n" +
                "    8: 8,\n    9: 9,\n    a: 10,\n    b: 11,\n    c: 12,\n    d: 13,\n    e: 14,\n    f: 15,\n" +
                "    A: 10,\n    B: 11,\n    C: 12,\n    D: 13,\n    E: 14,\n    F: 15\n" +
                "};\n" +
                "    let bytes = new Uint8Array(Math.floor((hexString || \"\").length / 2));\n" +
                "    let i;\n" +
                "    for (i = 0; i < bytes.length; i++) {\n" +
                "        let a = MAP_HEX[hexString[i * 2]];\n" +
                "        let b = MAP_HEX[hexString[i * 2 + 1]];\n" +
                "        if (a === undefined || b === undefined) {\n            break;\n        }\n" +
                "        bytes[i] = (a << 4) | b;\n    }\n" +
                "    i === bytes.length ? bytes : bytes.slice(0, i)";
        return evalWithEvalFunction(obj, code);
    }

    @JSAnnotation
    public void deleteCache(@Parameter(value = "c", defaultValue = "-1") Object c, @Parameter("ruleTitleKey") Object r) throws Exception {
        String url = tryGetString(c);
        if ("-1".equals(url)) {
            RequireUtils.deleteCacheByRule(getRuleTitle(getString(r)));
        } else {
            RequireUtils.deleteCache(url);
        }
    }

    @JSAnnotation(returnType = ReturnType.OBJECT, alias = "rc")
    public Object requireCache(@Parameter("c") Object c, @Parameter("h") Object h, @Parameter("options") Object options,
                               @Parameter(value = "v", defaultInt = 0) Object version,
                               @Parameter("ruleTitleKey") Object r, @Parameter("evalKey") Object obj) throws Exception {
        int hour = 24;
        String rule = getRuleTitle(getString(r));
        Object oo1 = argsNativeObjectAdjust(h);
        if (oo1 instanceof Integer) {
            hour = (Integer) oo1;
        } else if (oo1 instanceof Double) {
            hour = ((Double) oo1).intValue();
        }
        return require0(c, hour, options, obj, true, rule, getRequireVersion(version));
    }

    private int getRequireVersion(Object version) {
        if (version == null || isUndefined(version)) return 0;
        Object oo1 = argsNativeObjectAdjust(version);
        if (oo1 instanceof Integer) {
            return (Integer) oo1;
        } else if (oo1 instanceof Double) {
            return ((Double) oo1).intValue();
        } else if (oo1 instanceof String) {
            try {
                return Integer.parseInt((String) oo1);
            } catch (Exception e) {
                return 0;
            }
        }
        return 0;
    }

    @JSAnnotation(returnType = ReturnType.STRING, alias = "fc")
    public String fetchCache(@Parameter("c") Object c, @Parameter("h") Object h, @Parameter("options") Object options,
                             @Parameter(value = "v", defaultInt = 0) Object version,
                             @Parameter("ruleTitleKey") Object r, @Parameter("evalKey") Object obj) throws Exception {
        int hour = 24;
        String rule = getRuleTitle(getString(r));
        Object oo1 = argsNativeObjectAdjust(h);
        if (oo1 instanceof Integer) {
            hour = (Integer) oo1;
        } else if (oo1 instanceof Double) {
            hour = ((Double) oo1).intValue();
        }
        return (String) require0(c, hour, options, obj, false, rule, getRequireVersion(version));
    }

    /** 照搬 hiker：http 依赖带缓存下载（24h/版本号判定），hiker://files 与 hiker://page 直接读本地。 */
    private Object require0(Object c, int hour, Object options, Object obj, boolean eval, String rule, int version) throws Exception {
        String url = tryGetString(c);
        if (StringUtil.isNotEmpty(url) && (url.startsWith("file://") || url.startsWith("hiker://"))) {
            String cd;
            if (url.startsWith("hiker://page/")) {
                cd = pageRule(rule, url);
                if (eval && StringUtil.isNotEmpty(cd) && cd.startsWith("js:")) cd = cd.substring(3);
            } else {
                Object fetched = fetchByHiker(url, null, false);
                cd = fetched instanceof String ? (String) fetched : "";
            }
            if (eval) return evalWithEvalFunction(obj, cd);
            return cd;
        }
        if (StringUtil.isEmpty(url) || !url.startsWith("http")) {
            throw new Exception("require地址必须为http地址：" + url);
        }
        String md5 = StringUtil.md5(url);
        String fileName = md5 + ".js";
        String descName = md5 + ".json";
        File dir = new File(HikerEnv.rulesRoot(), "libs");
        if (!dir.exists() && !dir.mkdirs()) throw new Exception("建目录失败：" + dir);
        String filePath = dir.getAbsolutePath() + File.separator + fileName;
        String descPath = dir.getAbsolutePath() + File.separator + descName;
        File file = new File(filePath);
        String code;
        int existVersion = RequireUtils.getRequireVersion(descPath, version);
        if (file.exists()) {
            req:
            if (hour >= 0 || existVersion < version) {
                long now = System.currentTimeMillis();
                if (existVersion < version || hour == 0 || now - file.lastModified() > 3600L * 1000 * hour) {
                    code = requestForCode(url, options);
                    if (eval && !isJsCode(code)) {
                        log("url: " + url + "获取的内容被判定为非JS代码", null);
                        break req;
                    }
                    //fetchCache：道长仓库炸了
                    if (!eval && url.contains("hiker.nokia.press")
                            && (StringUtil.isEmpty(code) || code.length() < 3 || code.contains("非法猥亵"))) {
                        break req;
                    }
                    //fetchCache：gitee炸了
                    if (!eval && url.contains("gitee.com/")
                            && (StringUtil.isEmpty(code) || code.length() < 3)) {
                        break req;
                    }
                    if (StringUtil.isEmpty(code)) {
                        throw new Exception("获取远程依赖失败：" + url);
                    }
                    FileUtil.stringToFile(code, filePath);
                    RequireUtils.updateDescription(descPath, url, version);
                    RequireUtils.generateRequireMap(rule, url, filePath);
                    if (eval) return evalWithEvalFunction(obj, code);
                    return code;
                }
            }
            code = FileUtil.fileToString(filePath);
        } else {
            code = requestForCode(url, options);
            if (StringUtil.isEmpty(code)) {
                throw new Exception("获取远程依赖失败：" + url);
            }
            FileUtil.stringToFile(code, filePath);
            RequireUtils.updateDescription(descPath, url, version);
        }
        RequireUtils.generateRequireMap(rule, url, filePath);
        if (eval) return evalWithEvalFunction(obj, code);
        return code;
    }

    private String requestForCode(String url, Object options) {
        try {
            options = generateHeadersOptions(options);
            String response = request(url, options, null);
            JSONObject jsonObject = JSON.parseObject(response);
            if (jsonObject != null) {
                String error = jsonObject.getString("error");
                if (StringUtil.isNotEmpty(error) && !"null".equals(error)) return null;
                String statusCode = String.valueOf(jsonObject.getIntValue("statusCode"));
                if (!statusCode.startsWith("2")) return null;
                return jsonObject.getString("body");
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
        return null;
    }

    // ---------------- 下载 / 动态加载 ----------------

    @JSAnnotation(returnType = ReturnType.VOID)
    public void requireDownload(@Parameter("u") String url, @Parameter("p") String path, @Parameter("headers") Object headers) throws Exception {
        File file = new File(getFilePath(path));
        if (file.exists()) return;
        downloadFile(url, path, headers);
    }

    @JSAnnotation(returnType = ReturnType.VOID)
    public void downloadFile(@Parameter("u") String url, @Parameter("p") String path, @Parameter("headers") Object headers) throws Exception {
        path = getFilePath(path);
        Map<String, String> op = headers == null || isUndefined(headers) ? null : (Map<String, String>) argsNativeObjectAdjust(headers);
        try {
            M3u8Utils.downloadSync(url, path, op);
        } catch (Exception e) {
            e.printStackTrace();
            throw new Exception("下载文件失败：" + e.getMessage());
        }
    }

    /**
     * 动态加载规则自带的 dex。hiker 走 DexClassLoader + 用户授权弹窗；
     * 这里保留 DexClassLoader（同一套语义），授权改由宿主 UI 桥询问，未注册桥时按「不加载」处理。
     */
    @JSAnnotation(returnType = ReturnType.OBJECT)
    public Object loadJavaClass(@Parameter("p") String path, @Parameter("c") String className, @Parameter("so") String so,
                                @Parameter("ruleTitleKey") Object r) throws Exception {
        if (StringUtil.isEmpty(path) || path.startsWith("http")) return null;
        try {
            Class<?> cls1 = Class.forName(className);
            return cls1.newInstance();
        } catch (ClassNotFoundException ignored) {
        }
        if (!classloaders.isEmpty()) {
            for (ClassLoader loader : classloaders) {
                try {
                    return Class.forName(className, true, loader).newInstance();
                } catch (Throwable ignored) {
                }
            }
        }
        File dexFile = new File(getFilePath(path));
        if (!dexFile.exists()) {
            HikerLog.w("loadJavaClass 文件不存在 %s", path);
            return null;
        }
        String[] holder = new String[1];
        CountDownLatch lock = new CountDownLatch(1);
        HikerEnv.confirm("加载脚本", "该规则想动态加载外部 Java 代码（" + path + "），是否允许？", ok -> {
            holder[0] = ok ? "yes" : "no";
            lock.countDown();
        });
        lock.await(30, TimeUnit.SECONDS);
        if (!"yes".equals(holder[0])) {
            HikerLog.w("loadJavaClass 被拒绝或宿主未实现确认：%s", path);
            return null;
        }
        File outDir = new File(HikerFiles.path("hiker://files/cache/java"));
        if (!outDir.exists() && !outDir.mkdirs()) return null;
        DexClassLoader classLoader = new DexClassLoader(dexFile.getAbsolutePath(), outDir.getAbsolutePath(), null, clazz.getClassLoader());
        try {
            Class<?> cls = classLoader.loadClass(className);
            classloaders.add(classLoader);
            return cls.newInstance();
        } catch (Throwable e) {
            HikerLog.e(e, "loadJavaClass 失败 %s", className);
        }
        return null;
    }

    @JSAnnotation(returnType = ReturnType.STRING)
    public String getHome(@Parameter(value = "url") String url, @Parameter("urlKey") Object urlKey) {
        if (StringUtil.isNotEmpty(url)) {
            return StringUtil.getHome(url);
        }
        String myUrl = (String) argsNativeObjectAdjust(urlKey);
        if (StringUtil.isNotEmpty(myUrl)) {
            return StringUtil.getHome(myUrl);
        }
        return "";
    }

    @JSAnnotation(returnType = ReturnType.STRING)
    public String getJsLazyPlugin() {
        if (jsLazyPlugin == null) {
            // 海阔本体的 assets 里也没有 plugin.js（只有 Hikerurl.js 那份 $ 插件），
            // FilesInAppUtil.getAssetsString 取不到时返回空串，规则前言里就是 eval("")。
            // 所以这里按「可选 asset」读：行为与本体一致（空串），只是不再每次启动刷 ERROR。
            try {
                jsLazyPlugin = HikerEnv.assetString("plugin.js", true);
            } catch (Throwable e) {
                HikerLog.w("读取 assets/plugin.js 失败（按无插件继续）：%s", e.getMessage());
                jsLazyPlugin = "";
            }
        }
        return jsLazyPlugin == null ? "" : jsLazyPlugin;
    }

    /** batchExecute 的回调抽象（hiker 用 lambda，这里用同名接口）。 */
    private interface BatchCall {
        String call(int index, String url, Object options, Object ruleKey);
    }

    private List<String> batchExecute(JSONArray tasks, Object ruleKey, BatchCall call) {
        List<String> results = new ArrayList<>();
        if (tasks == null) return results;
        for (int i = 0; i < tasks.size(); i++) {
            JSONObject json = tasks.getJSONObject(i);
            if (json == null) continue;
            String url = json.getString("url");
            try {
                results.add(call.call(i, url, json.getJSONObject("options"), ruleKey));
            } catch (Exception e) {
                HikerLog.e(e, "batch 第 %d 项失败 %s", i, url);
                results.add("");
            }
        }
        return results;
    }

    private boolean isJsCode(String code) {
        if (StringUtil.isEmpty(code)) {
            return false;
        }
        code = code.trim();
        String[] notJsCode1 = new String[]{"<!DOCTYPE", "<html", "<?xml"};
        for (String s : notJsCode1) {
            if (code.startsWith(s)) {
                return false;
            }
        }
        String[] notJsCode2 = new String[]{"</html>", "</rss>"};
        for (String s : notJsCode2) {
            if (code.endsWith(s)) {
                return false;
            }
        }
        String[] jsKey = new String[]{"var ", "let ", "function", "eval(", "call(", "eval (", "call (", " => ", ")=>"};
        for (String s : jsKey) {
            if (code.contains(s)) {
                return true;
            }
        }
        if (methodList != null) {
            for (String s : methodList) {
                if (code.contains(s)) {
                    return true;
                }
            }
        }
        return false;
    }
    public interface OnFindCallBack<T> {
        void onSuccess(T data);

        void onUpdate(String action, String data);

        void showErr(String msg);
    }

    @Target(value = ElementType.METHOD)
    @Retention(value = RetentionPolicy.RUNTIME)
    public @interface JSAnnotation {
        ReturnType returnType() default ReturnType.VOID;

        String alias() default "";
    }

    @Retention(RetentionPolicy.RUNTIME)
    @Target(ElementType.PARAMETER)
    public @interface Parameter {
        String value() default "";

        String defaultValue() default "";

        int defaultInt() default -1;
    }

    // ================= 契约补齐（2026-12-23，对照海阔开发手册 help_js.json） =================
    // 说明：手册里每个方法都在这里落地；宿主没有对应能力的（WebView/代理/定时任务/二维码等）
    // 提供带 WARN 的空实现——规则拿到的不是 ReferenceError 把整页带崩，而是明确的"不支持"日志。

    private static final String KEY_SEARCH_MODE = "hiker_search_mode";
    private static final String KEY_PAGE_TITLE = "hiker_page_title";
    private static final String KEY_PUBLIC_PREFIX = "hiker_public@";
    private static final String KEY_REVERSE_PREFIX = "hiker_page_reverse@";

    /** 精准搜索模式：0 默认 / 1 精准。 */
    @JSAnnotation(returnType = ReturnType.STRING)
    public String getSearchMode() {
        return "1".equals(HikerEnv.kvGet(KEY_SEARCH_MODE, "0")) ? "1" : "0";
    }

    @JSAnnotation
    public void setSearchMode(@Parameter("m") Object m) {
        String v = getString(m);
        HikerEnv.kvPut(KEY_SEARCH_MODE, "1".equals(v == null ? "" : v.trim()) ? "1" : "0");
    }

    /** 精准匹配：空格分词，全部命中即 true（手册：文本“2022梦醒了”能匹配“22 梦醒”）。 */
    @JSAnnotation(returnType = ReturnType.BOOL)
    public String searchContains(@Parameter("text") Object t, @Parameter("key") Object k, @Parameter("ignoreCase") Object ic) {
        String text = getString(t);
        String key = getString(k);
        if (StringUtil.isEmpty(text) || StringUtil.isEmpty(key)) return "false";
        if ("true".equalsIgnoreCase(getString(ic))) {
            text = text.toLowerCase();
            key = key.toLowerCase();
        }
        for (String word : key.split("\\s+")) {
            if (word.length() == 0) continue;
            if (!text.contains(word)) return "false";
        }
        return "true";
    }

    // —— 公开存储：对所有规则可见，删规则也不清（手册「公开存储和读取」）——

    @JSAnnotation
    public void setPublicItem(@Parameter("key") Object k, @Parameter("value") Object v) {
        String key = getString(k);
        if (StringUtil.isEmpty(key)) return;
        String value = getString(v);
        HikerEnv.kvPut(KEY_PUBLIC_PREFIX + key, value == null ? "" : value);
    }

    @JSAnnotation(returnType = ReturnType.STRING)
    public String getPublicItem(@Parameter("key") Object k, @Parameter("def") Object def) {
        String key = getString(k);
        String fallback = getString(def);
        if (StringUtil.isEmpty(key)) return fallback == null ? "" : fallback;
        return HikerEnv.kvGet(KEY_PUBLIC_PREFIX + key, fallback == null ? "" : fallback);
    }

    @JSAnnotation
    public void clearPublicItem(@Parameter("key") Object k) {
        String key = getString(k);
        if (StringUtil.isEmpty(key)) return;
        HikerEnv.kvPut(KEY_PUBLIC_PREFIX + key, "");
    }

    /** 修改页面附加参数（手册「修改页面附加参数」）。 */
    @JSAnnotation
    public void setPageParams(@Parameter("params") Object p) {
        Object v = argsNativeObjectAdjust(p);
        String text = v == null ? "" : (v instanceof String ? (String) v : JSON.toJSONString(v));
        HikerHost.pageMeta("params", text);
    }

    /** 列出当前规则的变量 key（手册 listMyVarKeys）。 */
    @JSAnnotation(returnType = ReturnType.JSON)
    public String listMyVarKeys(@Parameter("ruleTitleKey") Object r) {
        String rule = getRuleTitle(getString(r));
        JSONArray array = new JSONArray();
        if (StringUtil.isEmpty(rule)) return "[]";
        String prefix = rule + "@";
        for (String key : varMap.keySet()) {
            if (key != null && key.startsWith(prefix)) array.add(key.substring(prefix.length()));
        }
        return array.toJSONString();
    }

    /** 当前页面标题（setPageTitle 写入、getPageTitle 读回）。 */
    @JSAnnotation(returnType = ReturnType.STRING)
    public String getPageTitle() {
        return HikerEnv.kvGet(KEY_PAGE_TITLE, "");
    }

    /** 选集/章节倒序显示。宿主在输出列表前读这个标记（JSEngine.isPageReversed）。 */
    @JSAnnotation
    public void setPageReverse(@Parameter("b") Object b, @Parameter("ruleTitleKey") Object r) {
        Object v = argsNativeObjectAdjust(b);
        boolean reverse = "true".equalsIgnoreCase(String.valueOf(v)) || Boolean.TRUE.equals(v);
        HikerEnv.kvPut(KEY_REVERSE_PREFIX + getRuleTitle(getString(r)), reverse ? "1" : "0");
    }

    @JSAnnotation(returnType = ReturnType.BOOL)
    public String isPageReversed(@Parameter("ruleTitleKey") Object r) {
        return isPageReversedFor(getRuleTitle(getString(r))) ? "true" : "false";
    }

    /** 宿主用：当前规则是否要求倒序输出列表。 */
    public static boolean isPageReversedFor(String ruleTitle) {
        return "1".equals(HikerEnv.kvGet(KEY_REVERSE_PREFIX + (ruleTitle == null ? "" : ruleTitle), "0"));
    }

    // —— base64 / 字节工具（手册「base64、atob、btoa」「base64 byte数组」）——

    @JSAnnotation(returnType = ReturnType.STRING)
    public String atob(@Parameter("s") Object s) {
        String str = getString(s);
        if (StringUtil.isEmpty(str)) return "";
        try {
            return new String(Base64.decode(str, Base64.DEFAULT), "UTF-8");
        } catch (Throwable e) {
            HikerLog.w("atob 失败：%s", e.getMessage());
            return "";
        }
    }

    @JSAnnotation(returnType = ReturnType.STRING)
    public String btoa(@Parameter("s") Object s) {
        String str = getString(s);
        if (str == null) str = "";
        return Base64.encodeToString(str.getBytes(), Base64.NO_WRAP);
    }

    @JSAnnotation(returnType = ReturnType.STRING)
    public String hexToBase64(@Parameter("hex") Object h) {
        byte[] bytes = hexToByteArray(getString(h));
        return bytes == null ? "" : Base64.encodeToString(bytes, Base64.NO_WRAP);
    }

    /** 配合 fetch(url, {toHex:true}) 把 16 进制落成二进制文件。 */
    @JSAnnotation
    public void writeHexFile(@Parameter("path") Object p, @Parameter("hex") Object h) {
        String path = getString(p);
        byte[] bytes = hexToByteArray(getString(h));
        if (StringUtil.isEmpty(path) || bytes == null) return;
        try {
            File file = new File(getFilePath(path));
            File parent = file.getParentFile();
            if (parent != null && !parent.exists()) parent.mkdirs();
            java.io.FileOutputStream out = new java.io.FileOutputStream(file);
            out.write(bytes);
            out.close();
        } catch (Throwable e) {
            HikerLog.e(e, "writeHexFile 失败 %s", path);
        }
    }

    private byte[] hexToByteArray(String hex) {
        if (StringUtil.isEmpty(hex)) return null;
        String value = hex.trim().replaceAll("[^0-9a-fA-F]", "");
        if (value.length() % 2 == 1) value = value.substring(0, value.length() - 1);
        byte[] bytes = new byte[value.length() / 2];
        for (int i = 0; i < bytes.length; i++) {
            bytes[i] = (byte) Integer.parseInt(value.substring(i * 2, i * 2 + 2), 16);
        }
        return bytes;
    }

    @JSAnnotation(returnType = ReturnType.STRING)
    public String decodeToString(@Parameter("str") Object s, @Parameter("flags") Object f) {
        String str = getString(s);
        if (StringUtil.isEmpty(str)) return "";
        try {
            return new String(Base64.decode(str, Base64.DEFAULT), "UTF-8");
        } catch (Throwable e) {
            return "";
        }
    }

    @JSAnnotation(returnType = ReturnType.STRING)
    public String encodeToString(@Parameter("bytes") Object bytes, @Parameter("flags") Object f) {
        byte[] data = null;
        Object raw = argsNativeObjectAdjust(bytes);
        if (raw instanceof String) {
            data = ((String) raw).getBytes();
        } else if (raw instanceof JSONArray) {
            JSONArray array = (JSONArray) raw;
            data = new byte[array.size()];
            for (int i = 0; i < data.length; i++) data[i] = (byte) array.getIntValue(i);
        }
        return data == null ? "" : Base64.encodeToString(data, Base64.NO_WRAP);
    }

    /** 图片转 data:image/xxx;base64, （手册「图片转base64编码格式」）。 */
    @JSAnnotation(returnType = ReturnType.STRING)
    public String convertBase64Image(@Parameter("url") Object u, @Parameter("ruleKey") Object ruleKey) {
        String url = getString(u);
        if (StringUtil.isEmpty(url)) return "";
        try {
            java.util.Map<String, Object> op = new java.util.HashMap<>();
            op.put("toHex", true);
            String hex = fetch(url, op, ruleKey);
            String base64 = hexToBase64(hex);
            if (StringUtil.isEmpty(base64)) return "";
            String lower = url.toLowerCase();
            String mime = lower.contains(".png") ? "image/png"
                    : lower.contains(".gif") ? "image/gif"
                    : lower.contains(".webp") ? "image/webp" : "image/jpeg";
            return "data:" + mime + ";base64," + base64;
        } catch (Throwable e) {
            HikerLog.w("convertBase64Image 失败 %s：%s", url, e.getMessage());
            return "";
        }
    }

    // —— 同步执行（手册「同步锁定任务」）——

    @JSAnnotation(returnType = ReturnType.OBJECT)
    public Object syncExecute(@Parameter("o") Object o) {
        if (!(o instanceof NativeObject)) return null;
        NativeObject obj = (NativeObject) o;
        Object func = obj.get("func");
        if (!(func instanceof org.mozilla.javascript.Function)) return null;
        Object param = obj.get("param");
        synchronized (JSEngine.class) {
            Context cx = Context.getCurrentContext();
            org.mozilla.javascript.Function fn = (org.mozilla.javascript.Function) func;
            return fn.call(cx, fn.getParentScope(), fn.getParentScope(), new Object[]{param});
        }
    }

    /** 关闭 fetch(url, {inputStream:true}) 拿到的流（手册 closeMe）。 */
    @JSAnnotation
    public void closeMe(@Parameter("o") Object o) {
        Object raw = argsNativeObjectAdjust(o);
        try {
            if (raw instanceof java.io.Closeable) ((java.io.Closeable) raw).close();
        } catch (Throwable e) {
            HikerLog.w("closeMe 失败：%s", e.getMessage());
        }
    }

    @JSAnnotation(returnType = ReturnType.STRING)
    public String getCpuAbi() {
        try {
            String[] abis = android.os.Build.SUPPORTED_ABIS;
            return abis != null && abis.length > 0 ? abis[0] : "";
        } catch (Throwable e) {
            return "";
        }
    }

    // —— 网络探测（手册「自定义DNS」「ipping」）——

    @JSAnnotation(returnType = ReturnType.BOOL)
    public String ipping(@Parameter("ip") Object ip, @Parameter("timeout") Object timeout) {
        String host = getString(ip);
        if (StringUtil.isEmpty(host)) return "false";
        int ms = 3000;
        Object t = argsNativeObjectAdjust(timeout);
        if (t instanceof Number) ms = ((Number) t).intValue();
        return ping(host, ms) ? "true" : "false";
    }

    @JSAnnotation(returnType = ReturnType.STRING)
    public String findReachableIP(@Parameter("ips") Object ips, @Parameter("timeout") Object timeout) {
        Object raw = argsNativeObjectAdjust(ips);
        if (!(raw instanceof JSONArray)) return "";
        final JSONArray array = (JSONArray) raw;
        int ms = 2000;
        Object t = argsNativeObjectAdjust(timeout);
        if (t instanceof Number) ms = ((Number) t).intValue();
        final int timeoutMs = ms;
        final String[] found = {""};
        final java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(1);
        for (int i = 0; i < array.size(); i++) {
            final String host = array.getString(i);
            new Thread(() -> {
                if (StringUtil.isEmpty(host) || found[0].length() > 0) return;
                if (ping(host, timeoutMs)) {
                    found[0] = host;
                    latch.countDown();
                }
            }).start();
        }
        try {
            latch.await(timeoutMs + 500L, java.util.concurrent.TimeUnit.MILLISECONDS);
        } catch (InterruptedException ignored) {
        }
        return found[0];
    }

    private boolean ping(String host, int timeoutMs) {
        try (java.net.Socket socket = new java.net.Socket()) {
            socket.connect(new java.net.InetSocketAddress(host, 80), Math.max(200, timeoutMs));
            return true;
        } catch (Throwable e) {
            return false;
        }
    }

    /** 注册自定义 DNS：宿主用 OkHttp 自带 Dns，暂不能按域名覆写，记日志不静默。 */
    @JSAnnotation
    public void registerDNS(@Parameter("map") Object map) {
        HikerLog.w("registerDNS 当前宿主不支持域名级 DNS 覆写，已忽略：%s", getString(map));
    }

    // —— CommonJS 模块（手册「全局模块引用」）——
    // 简化版：远程/本地代码包成函数作用域执行，module.exports 有值就返回它，否则返回 eval 值。

    @JSAnnotation(returnType = ReturnType.OBJECT)
    public Object requirejs(@Parameter("path") Object p, @Parameter("options") Object o,
                           @Parameter("version") Object v, @Parameter("evalKey") Object evalKey) throws Exception {
        String path = getString(p);
        if (StringUtil.isEmpty(path)) return null;
        String target = path;
        if (!path.startsWith("http") && !path.startsWith("hiker://") && !path.startsWith("file://") && !path.startsWith("/")) {
            target = "hiker://files/libs/" + (path.endsWith(".js") ? path : path + ".js");
        }
        String code = request(target, o, null);
        if (StringUtil.isEmpty(code)) {
            HikerLog.w("requirejs 取不到模块：%s", target);
            return null;
        }
        // requirejs 必须把 module.exports 的**对象本体**交给规则（规则会接着点它的方法），
        // 所以走 eval 注入而不是 evalJS（后者只能返回字符串，点方法就炸）。
        String script = "var module = { exports: {} }; var exports = module.exports;"
                + "try { (function (module, exports) {\n" + code + "\n}).call(module.exports, module, module.exports); }"
                + " catch (e) { setError('requirejs 执行失败 ' + e); }"
                + "module.exports;";
        return evalWithEvalFunction(evalKey, script);
    }

    // —— 需要宿主 UI/播放器/代理能力：本期提供带 WARN 的空实现 ——

    // ---------------- 页面级定时任务（手册「执行定时周期性任务」） ----------------
    // time 单位毫秒、最小 500；任务绑定当前页面，换页/关闭页面时自动清掉。

    private final java.util.Map<String, java.util.concurrent.ScheduledFuture<?>> pageTasks =
            new java.util.concurrent.ConcurrentHashMap<>();
    private java.util.concurrent.ScheduledExecutorService taskPool;

    private java.util.concurrent.ScheduledExecutorService taskPool() {
        if (taskPool == null || taskPool.isShutdown()) {
            taskPool = java.util.concurrent.Executors.newSingleThreadScheduledExecutor(r -> {
                Thread t = new Thread(r, "hiker-task");
                t.setDaemon(true);
                return t;
            });
        }
        return taskPool;
    }

    @JSAnnotation(returnType = ReturnType.STRING)
    public String registerTask(@Parameter("id") Object id, @Parameter("time") Object time, @Parameter("code") Object code) {
        String taskId = getString(id);
        if (StringUtil.isEmpty(taskId) || "undefined".equals(taskId) || "null".equals(taskId)) {
            taskId = HikerEnv.uuid();
        }
        String js = getString(code);
        if (StringUtil.isEmpty(js)) {
            HikerLog.w("registerTask：执行代码为空，已忽略 id=%s", taskId);
            return taskId;
        }
        // 本体：time 缺省 10000ms、最小 500ms，Integer/Double 都直接取整（不做字符串解析）。
        // 旧实现用 getString(time) 再 parse：JS 传数字时 getString 返回 null，间隔被静默降到 500ms。
        long interval = Math.max(500L, millisOf(time, 10000L));
        if (interval == 500L && time != null) {
            HikerLog.d("registerTask：间隔取不到或小于 500ms，按 500ms 处理 id=%s", taskId);
        }
        final String runId = taskId;
        final String runJs = js;
        java.util.concurrent.ScheduledFuture<?> old = pageTasks.remove(taskId);
        if (old != null) old.cancel(false);
        java.util.concurrent.ScheduledFuture<?> future = taskPool().scheduleWithFixedDelay(() -> {
            try {
                runScript(runJs, HikerEnv.uuid(), true);
            } catch (Throwable e) {
                HikerLog.w("定时任务执行失败 id=%s err=%s", runId, describeError(e));
            }
        }, interval, interval, java.util.concurrent.TimeUnit.MILLISECONDS);
        pageTasks.put(taskId, future);
        HikerLog.d("registerTask id=%s interval=%dms", taskId, interval);
        return taskId;
    }

    @JSAnnotation(returnType = ReturnType.VOID)
    public void unRegisterTask(@Parameter("id") Object id) {
        String taskId = getString(id);
        java.util.concurrent.ScheduledFuture<?> future = taskId == null ? null : pageTasks.remove(taskId);
        if (future != null) {
            future.cancel(false);
            HikerLog.d("unRegisterTask id=%s", taskId);
        } else {
            HikerLog.w("unRegisterTask：没有这个任务 id=%s", taskId);
        }
    }

    /** 换页面时把上一页的定时任务全部取消（手册：任务自动绑定当前显示页面）。 */
    public void clearPageTasks() {
        if (pageTasks.isEmpty()) return;
        for (java.util.concurrent.ScheduledFuture<?> future : pageTasks.values()) {
            try {
                future.cancel(false);
            } catch (Throwable ignored) {
                // 取消失败没有补救动作，下一轮清空时自然会丢
            }
        }
        HikerLog.d("clearPageTasks count=%d", pageTasks.size());
        pageTasks.clear();
    }

    @JSAnnotation(returnType = ReturnType.VOID)
    public void refreshVideoUrl(@Parameter("url") Object url, @Parameter("reset") Object reset) {
        String link = getString(url);
        if (StringUtil.isEmpty(link)) {
            HikerLog.w("refreshVideoUrl：地址为空，已忽略");
            return;
        }
        boolean fromStart = "true".equalsIgnoreCase(getString(reset));
        // 手册：链接后缀与普通地址一致，@headers= 里的头要带给播放器
        String target = com.fongmi.hiker.engine.HikerEngine.urlOfLink(link);
        Map<String, String> headers = com.fongmi.hiker.engine.HikerEngine.headersOfLink(link);
        HikerHost.PlayBridge bridge = HikerHost.play();
        if (bridge == null) {
            HikerLog.w("refreshVideoUrl：宿主未接播放桥，已忽略 url=%s", target);
            return;
        }
        boolean handled;
        try {
            handled = bridge.refresh(target, headers, fromStart);
        } catch (Throwable e) {
            HikerLog.e("refreshVideoUrl 交给宿主失败 url=%s err=%s", target, e.toString());
            return;
        }
        HikerLog.d("refreshVideoUrl url=%s headers=%d reset=%s handled=%s", target, headers.size(), String.valueOf(fromStart), String.valueOf(handled));
    }

    @JSAnnotation(returnType = ReturnType.STRING)
    public String executeWebRule(@Parameter("url") Object url, @Parameter("code") Object code, @Parameter("extra") Object extra) {
        String target = getString(url);
        String script = getString(code);
        HikerHost.WebBridge web = HikerHost.web();
        if (web == null) {
            HikerLog.w("executeWebRule：宿主未接 WebView 桥，url=%s", target);
            return "";
        }
        if (StringUtil.isEmpty(script)) return "";
        Map<String, Object> op = new HashMap<>();
        Object rawExtra = argsNativeObjectAdjust(extra);
        if (rawExtra instanceof Map) {
            for (Map.Entry<Object, Object> entry : ((Map<Object, Object>) rawExtra).entrySet()) {
                op.put(String.valueOf(entry.getKey()), entry.getValue());
            }
        }
        // 手册：额外选项里可定制 ua / blockRules / timeout / checkTime
        long timeout = webTimeout(op);
        long interval = 250L;
        // 本体（8.83 WebkitExecutor）也是毫秒，默认 250ms，直接喂给页面的 setTimeout。
        // 差别只在解析：本体走 JSON.toJSONString + parseInt，JS 的 250 到 Java 是 Double，
        // 转成 "250.0" 就解析失败退回 250；宿主按数字读，规则真写了别的值也能生效。
        Object checkTime = op.get("checkTime");
        if (checkTime != null) {
            long value = millisOf(checkTime, 0L);
            if (value > 0) interval = value;
        }
        // 手册：extra 里可用 ua 指定 UA（windows/pc、mobile/android 是枚举名，其它按原字符串用）
        Map<String, String> headers = webHeaders(op);
        String ua = webString(op, "ua");
        if (StringUtil.isNotEmpty(ua)) {
            String content = uaContent(ua);
            if (StringUtil.isNotEmpty(content) && !headers.containsKey("User-Agent")) headers.put("User-Agent", content);
        }
        long start = System.currentTimeMillis();
        com.fongmi.hiker.engine.HikerEngine.beginScriptCall();
        String result;
        try {
            result = web.eval(target, headers, webBlockRules(op), timeout, script, interval);
        } finally {
            com.fongmi.hiker.engine.HikerEngine.endScriptCall();
        }
        HikerLog.d("executeWebRule url=%s resultLen=%d cost=%dms", target,
                result == null ? 0 : result.length(), System.currentTimeMillis() - start);
        return result == null ? "" : result;
    }

    @JSAnnotation(returnType = ReturnType.STRING)
    public String startProxyServer(@Parameter("code") Object code) {
        String js = getString(code);
        if (StringUtil.isEmpty(js)) return "";
        String url = com.fongmi.hiker.engine.HikerProxyRegistry.register(js);
        HikerLog.d("startProxyServer url=%s codeLen=%d", url, js.length());
        return url;
    }

    /**
     * 手册「移除M3U8广告片段」：立刻缓存到本地并清掉 #EXT-X-DISCONTINUITY 夹着的疑似广告片段，
     * 返回可播放的本地地址。
     */
    @JSAnnotation(returnType = ReturnType.STRING)
    public String clearM3u8Ad(@Parameter("url") Object url, @Parameter("options") Object options) {
        String target = getString(url);
        if (StringUtil.isEmpty(target)) return "";
        String local = M3u8Utils.clearAd(target, options, HikerEnv.uuid() + ".m3u8");
        HikerLog.d("clearM3u8Ad url=%s local=%s", target, local);
        return local;
    }

    /**
     * 手册：clearM3u8AdLazy 生成一个 lazyRule 动态解析字符串，播放时才缓存并清理；
     * 所以这里只拼链接，不做下载。
     */
    @JSAnnotation(returnType = ReturnType.STRING)
    public String clearM3u8AdLazy(@Parameter("url") Object url, @Parameter("options") Object options) {
        String target = getString(url);
        if (StringUtil.isEmpty(target)) return "";
        String optionJson = options == null || isUndefined(options) ? "{}" : JSON.toJSONString(argsNativeObjectAdjust(options));
        String lazy = "@lazyRule=.js:$.clearM3u8Ad(input, " + optionJson + ")";
        HikerLog.d("clearM3u8AdLazy url=%s", target);
        return target + lazy;
    }

    @JSAnnotation(returnType = ReturnType.STRING)
    public String cacheM3u8WithPngProxy(@Parameter("url") Object url, @Parameter("options") Object options, @Parameter("name") Object name) {
        HikerLog.w("cacheM3u8WithPngProxy 当前宿主不支持 png 分段代理，原样返回地址");
        return getString(url);
    }

    @JSAnnotation(returnType = ReturnType.STRING)
    public String convertM3u8WithPngProxy(@Parameter("content") Object content, @Parameter("options") Object options) {
        HikerLog.w("convertM3u8WithPngProxy 当前宿主不支持 png 分段代理，原样返回内容");
        return getString(content);
    }

    @JSAnnotation(returnType = ReturnType.VOID)
    public void createQRCode(@Parameter("text") Object text, @Parameter("showInput") Object showInput) {
        HikerHost.UiBridge ui = HikerHost.ui();
        if (ui == null) {
            HikerLog.w("createQRCode：宿主未接界面桥，已忽略");
            return;
        }
        String value = getString(text);
        boolean input = true;
        Object raw = argsNativeObjectAdjust(showInput);
        if (raw instanceof Boolean) input = (Boolean) raw;
        else if (raw != null && !isUndefined(raw)) input = !"false".equalsIgnoreCase(String.valueOf(raw));
        HikerLog.d("createQRCode len=%d showInput=%s", value == null ? 0 : value.length(), String.valueOf(input));
        ui.qrCode(value == null ? "" : value, input);
    }

    @JSAnnotation(returnType = ReturnType.VOID)
    public void startQRScanPage() {
        HikerHost.UiBridge ui = HikerHost.ui();
        if (ui == null) {
            HikerLog.w("startQRScanPage：宿主未接界面桥，已忽略");
            return;
        }
        HikerLog.d("startQRScanPage");
        ui.scanPage();
    }

    /**
     * 手册「图片解密/失败处理」：pic_url 末尾 {@code @js=} 的代码拿到的是 InputStream（input），
     * 返回也应该是 InputStream；js 里可用 MY_HEADERS 取请求头。这里在独立作用域执行，
     * 由宿主的图片加载器把结果当字节流读走。
     */
    public Object decodeImage(String code, java.io.InputStream input, java.util.Map<String, String> headers) {
        if (StringUtil.isEmpty(code)) return input;
        String js = code.startsWith("js:") ? code.substring(3) : code;
        // 先自己留一份原始字节：脚本会把 input 读空，解密失败时再还回「已经读空的那个流」等于
        // 把调用方的数据凭空弄丢（图片加载器拿到的就是空流，只能当下载失败）。
        byte[] raw;
        try {
            raw = com.example.hikerview.utils.FileUtil.toBytes(input);
        } catch (Throwable e) {
            HikerLog.e("图片解密前读取原始字节失败：%s", e.toString());
            return input;
        }
        org.mozilla.javascript.Context rhino = org.mozilla.javascript.Context.enter();
        initRhino(rhino);
        try {
            Scriptable scope = rhino.initStandardObjects();
            ImporterTopLevel.init(rhino, scope, false);
            ScriptableObject.putProperty(scope, "javaContext", org.mozilla.javascript.Context.javaToJS(this, scope));
            ScriptableObject.putProperty(scope, "javaLoader", org.mozilla.javascript.Context.javaToJS(clazz.getClassLoader(), scope));
            JSONObject header = new JSONObject();
            if (headers != null) header.putAll(headers);
            ScriptableObject.putProperty(scope, "MY_HEADERS", org.mozilla.javascript.Context.javaToJS(header, scope));
            ScriptableObject.putProperty(scope, "input",
                    org.mozilla.javascript.Context.javaToJS(new ByteArrayInputStream(raw), scope));
            // 解密脚本里普遍写 $.require("hiker://assets/crypto-java.js")、_base64.NO_WRAP 这类
            // 页面域内对象。原来这段独立作用域只有函数表，$ 与 _base64 都不存在，
            // 探色视频那种 @js= 脚本第一句就抛「$ 未定义」，捕获后按原图返回 → 封面全是加密字节。
            // 这里按页面前言里同名的两个对象补上（$ 只需要 require/exports，够资产用）。
            String env = "var $ = { exports: {}, hiker: { MY_TITLE: undefined, MY_RULE: undefined } };\n"
                    + "try { $.require = require; } catch (e) {}\n"
                    + "var _base64; try { _base64 = Packages.android.util.Base64; } catch (e) {"
                    + "_base64 = { DEFAULT: 0, NO_PADDING: 1, NO_WRAP: 2, CRLF: 4, URL_SAFE: 8 }; }\n"
                    + "var MY_NAME = '海阔视界';\n"
                    // crypto-java.js 里直接写 com.example.hikerview.utils.FileUtil 与 android.util.Base64。
                    // 这两个顶层包名在 Rhino 的隐式导入表里并不保证有，缺了第一句取类就 ReferenceError，
                    // 整段解密被 catch 掉当失败。这里显式把包对象挂上，类是 Packages 里点出来的。
                    + "var com = Packages.com, android = Packages.android, javax = Packages.javax;\n";
            Object re = rhino.evaluateString(scope, allFunctions + "\n" + env + getReplaceJS(js), "image-decode", 1, null);
            // 脚本返回的是 Java 对象（InputStream/byte[]）时，Rhino 交回来的是 NativeJavaObject 包装，
            // 不是原类型本身。原来直接 instanceof 判，包装一层就判不中，于是「解出来的图」被当失败
            // 丢掉、回落密文——探色那类 @js= 封面即使解对了也显示不出来。先拆包装再判类型。
            if (re instanceof org.mozilla.javascript.Wrapper) re = ((org.mozilla.javascript.Wrapper) re).unwrap();
            if (re instanceof java.io.InputStream) return re;
            if (re instanceof byte[]) return new ByteArrayInputStream((byte[]) re);
            HikerLog.w("图片解密返回的不是字节流，按原图使用：%s", re == null ? "null" : re.getClass().getName());
            return new ByteArrayInputStream(raw);
        } catch (Throwable e) {
            HikerLog.e("图片解密失败 %s：%s", preview(js), describeError(e));
            return new ByteArrayInputStream(raw);
        } finally {
            org.mozilla.javascript.Context.exit();
        }
    }

    @JSAnnotation(returnType = ReturnType.VOID)
    public void openAppIntent(@Parameter("pkg") Object pkg, @Parameter("cls") Object cls, @Parameter("extra") Object extra) {
        HikerLog.w("openAppIntent 当前宿主不开放外部应用跳转，已忽略 pkg=%s", getString(pkg));
    }

    @JSAnnotation(returnType = ReturnType.VOID)
    public void publishRule(@Parameter("rule") Object rule) {
        HikerLog.w("publishRule 当前宿主没有云仓库，已忽略");
    }

    @JSAnnotation(returnType = ReturnType.VOID)
    public void showSelectOptions(@Parameter("json") Object json) {
        HikerHost.UiBridge ui = HikerHost.ui();
        if (ui == null) {
            HikerLog.w("showSelectOptions：宿主未接界面桥，已忽略");
            return;
        }
        String value = getString(json);
        if (StringUtil.isEmpty(value)) {
            HikerLog.w("showSelectOptions：参数为空，已忽略");
            return;
        }
        HikerLog.d("showSelectOptions %s", preview(value));
        ui.selectOptions(value);
    }

    /**
     * 手册：确认框/选择框里的回调代码「无法直接引用当前 js 内的变量和方法」，要用新作用域跑；
     * 跑出来的字符串通常是 hiker 动作链接（如 toast://），交给宿主执行。
     */
    public void runCallbackJs(String code, Object input) {
        if (StringUtil.isEmpty(code)) return;
        String js = input == null ? code : "var input = " + JSON.toJSONString(input) + ";\n" + code;
        String result;
        try {
            result = evalJS(js, "");
        } catch (Throwable e) {
            HikerLog.w("回调 js 执行失败：%s", describeError(e));
            return;
        }
        if (StringUtil.isEmpty(result) || "undefined".equals(result)) return;
        runAction(result);
    }

    /** 执行 hiker 动作链接（toast:// / copy:// / share:// / refreshPage 等），由宿主分发。 */
    public boolean runAction(String url) {
        HikerHost.UiBridge ui = HikerHost.ui();
        if (ui == null || StringUtil.isEmpty(url)) return false;
        HikerLog.d("runAction url=%s", url);
        return ui.runAction(url);
    }

    // ================= 海阔 JSEngine 暴露给 JS、宿主原先缺的方法 =================
    // 下面这些在海阔 8.83 的 JSEngine 里都带 @JSAnnotation，也就是规则脚本能直接调到。
    // Java 侧内部不调用它们，不代表 JS 不调用，缺一个规则就报 ReferenceError、整段脚本失败。

    /** 海阔 {@code CookieJarUtil.getCookie(url)}：取该地址已存的 cookie 串。 */
    @JSAnnotation(returnType = ReturnType.STRING)
    public String getCookie(@Parameter("o") Object o) {
        Object v = argsNativeObjectAdjust(o);
        if (!(v instanceof String)) return "";
        return cookieHeader((String) v);
    }

    /** 海阔 {@code HtmlParser.joinUrl(parent, child)}：相对地址拼绝对地址。 */
    @JSAnnotation(returnType = ReturnType.STRING)
    public String joinUrl(@Parameter("o1") Object o1, @Parameter("o2") Object o2) {
        Object a = argsNativeObjectAdjust(o1);
        Object b = argsNativeObjectAdjust(o2);
        if (!(a instanceof String) || !(b instanceof String)) return "";
        return CommonParser.joinUrl((String) a, (String) b);
    }

    /**
     * 海阔 {@code toCorrectJSONString}：把「格式不太规范」的 JSON 串规整成标准 JSON。
     *
     * <p>海阔的做法是交给 fastjson2 解析一遍再序列化；宿主同一套语义（解析失败给 {@code "null"}，
     * 空串给空串），用的是仓库里现有的 fastjson。
     */
    @JSAnnotation(returnType = ReturnType.STRING)
    public String toCorrectJSONString(@Parameter("o") Object o) {
        Object v = argsNativeObjectAdjust(o);
        if (v == null) return "null";
        String text;
        try {
            text = tryGetString(v);
        } catch (Throwable e) {
            return "null";
        }
        if (text == null || text.isEmpty()) return "";
        try {
            JSONObject object = JSON.parseObject(text);
            return object == null ? "null" : object.toJSONString();
        } catch (Throwable e) {
            return "null";
        }
    }

    /** 海阔 {@code UrlDetector.isVideoOrMusic(url)}：地址是不是音视频直链，返回 {@code "true"/"false"}。 */
    @JSAnnotation(returnType = ReturnType.BOOL)
    public String isVideoOrMusic(@Parameter("u") Object u) {
        Object v = argsNativeObjectAdjust(u);
        if (v == null) return "false";
        return String.valueOf(isMediaUrl(String.valueOf(v)));
    }

    /**
     * 海阔 {@code JSFunction.isShorthand()}：判断传进来的是不是箭头/简写函数。
     *
     * <p>Rhino 的 {@code BaseFunction.isShorthand()} 在部分版本里没有，反射调用；拿不到就按 false，
     * 不给规则抛异常。
     */
    @JSAnnotation(returnType = ReturnType.BOOL)
    public String isShorthand(@Parameter("u") Object u) {
        Object v = argsNativeObjectAdjust(u);
        if (!(v instanceof BaseFunction)) return "false";
        try {
            java.lang.reflect.Method m = BaseFunction.class.getMethod("isShorthand");
            Object r = m.invoke(v);
            return String.valueOf(Boolean.TRUE.equals(r));
        } catch (Throwable e) {
            return "false";
        }
    }

    /** 海阔 {@code fetchPC}：和 {@code fetch} 一样，只是没指定 UA 时按 PC UA 发。 */
    @JSAnnotation(returnType = ReturnType.STRING)
    public String fetchPC(@Parameter("url") String url, @Parameter("options") Object options, @Parameter("ruleKey") Object ruleKey) {
        return fetch(url, withPcUa(options), ruleKey);
    }

    /** 海阔 {@code postPC}：POST 版 {@link #fetchPC}。 */
    @JSAnnotation(returnType = ReturnType.STRING)
    public String postPC(@Parameter("url") String url, @Parameter("options") Object options, @Parameter("ruleKey") Object ruleKey) {
        return post(url, withPcUa(options), ruleKey);
    }

    /** 海阔内部别名：{@code _pdfh} 与 {@code pdfh} 同义（规则里两种写法都出现过）。 */
    @JSAnnotation(returnType = ReturnType.STRING, alias = "_pdfh")
    public String parseDomForHtmlAlias(@Parameter("o1") Object o1, @Parameter("o2") Object o2) {
        return parseDomForHtml(o1, o2);
    }

    /** 海阔内部别名：{@code _pdfa} 与 {@code pdfa} 同义。 */
    @JSAnnotation(returnType = ReturnType.JSON, alias = "_pdfa")
    public String parseDomForArrayAlias(@Parameter("o1") Object o1, @Parameter("o2") Object o2) {
        return parseDomForArray(o1, o2);
    }

    /** 海阔内部别名：{@code _pd} 与 {@code pd} 同义。 */
    @JSAnnotation(returnType = ReturnType.STRING, alias = "_pd")
    public String parseDomAlias(@Parameter("o1") Object o1, @Parameter("o2") Object o2, @Parameter("urlKey") Object urlKey) {
        return parseDom(o1, o2, urlKey);
    }

    /**
     * 海阔 {@code _pdfl}：列表规则 + 每条规则，先按列表选择器取元素，再对每个元素跑第二条规则。
     * 后两个参数是「每条取地址用的规则」和保留位，宿主按同一语义只用到第三条规则。
     */
    @JSAnnotation(returnType = ReturnType.JSON, alias = "pdfl")
    public String parseDomForListRule(@Parameter("o1") Object o1, @Parameter("o2") Object o2,
                                      @Parameter("o3") Object o3, @Parameter("o4") Object o4,
                                      @Parameter("o5") Object o5) {
        Object html = argsNativeObjectAdjust(o1);
        Object listRule = argsNativeObjectAdjust(o2);
        Object htmlRule = argsNativeObjectAdjust(o3);
        if (!(html instanceof String) || !(listRule instanceof String)) return "";
        String inner = htmlRule instanceof String && !((String) htmlRule).isEmpty()
                ? (String) htmlRule : "Text";
        return JSON.toJSONString(CommonParser.parseDomForHtmlList((String) html, (String) listRule, inner));
    }

    /**
     * 海阔 {@code getMyUrl(url)}：返回一段预先定义 {@code MY_URL / MY_HOME} 的脚本片段。
     * 规则把它拼到自己的代码前面用，等于宿主替它算好这两个变量。
     */
    @JSAnnotation(returnType = ReturnType.STRING)
    public String getMyUrl(@Parameter("u") Object u) {
        Object v = argsNativeObjectAdjust(u);
        String url = v == null ? "" : String.valueOf(v);
        return "var MY_URL = '" + escapeJsSingleQuote(url) + "';\n"
                + "var MY_HOME = '" + escapeJsSingleQuote(homeOf(url)) + "';\n";
    }

    /**
     * 海阔 {@code clearVarByRule(ruleTitle)}：清掉某条规则写过的那批变量（键前缀 {@code 规则名@}）。
     * 规则靠它做「换分类/换线路时重置状态」。
     */
    @JSAnnotation(returnType = ReturnType.VOID)
    public void clearVarByRule(@Parameter("ruleTitle") Object o) {
        Object v = argsNativeObjectAdjust(o);
        String rule = v == null ? "" : String.valueOf(v).trim();
        if (rule.isEmpty()) return;
        String prefix = rule + "@";
        synchronized (varMap) {
            java.util.Iterator<String> it = varMap.keySet().iterator();
            while (it.hasNext()) {
                String key = it.next();
                if (key != null && key.startsWith(prefix)) it.remove();
            }
        }
        HikerLog.d("clearVarByRule prefix=%s 剩余=%d", prefix, varMap.size());
    }

    /**
     * 海阔 {@code cacheCode0(code)}：海阔把它发成 EventBus 事件，用来预编译/缓存页面脚本。
     * 宿主的脚本执行不走那条事件总线，这里不需要动作；方法保留是为了规则调用不抛 ReferenceError。
     */
    @JSAnnotation(returnType = ReturnType.VOID)
    public void cacheCode0(@Parameter("code") Object o) {
        HikerLog.d("cacheCode0 忽略（宿主无脚本缓存事件总线，语义上等于无操作）");
    }

    /**
     * 海阔 {@code evalLazyRule(rule, url, key)}：在「某条规则」的上下文里执行点击脚本。
     * 宿主内部本来就有这条路径（{@code evalJS(js, input, rule)}），这里只是把它暴露给 JS。
     */
    @JSAnnotation(returnType = ReturnType.STRING)
    public String evalLazyRule(@Parameter("o") Object rule, @Parameter("url") Object url, @Parameter("key") Object key) {
        Object r = argsNativeObjectAdjust(rule);
        Object u = argsNativeObjectAdjust(url);
        if (!(u instanceof String) || ((String) u).isEmpty()) return "";
        try {
            return evalJS((String) u, "", r instanceof ArticleListRule ? (ArticleListRule) r : null);
        } catch (Throwable e) {
            HikerLog.w("evalLazyRule 执行失败：%s", describeError(e));
            return "";
        }
    }

    /** 海阔 {@code loadJavaInstance(className)}：按类名反射造对象交给规则。 */
    @JSAnnotation(returnType = ReturnType.OBJECT)
    public Object loadJavaInstance(@Parameter("className") Object o) {
        Object v = argsNativeObjectAdjust(o);
        if (!(v instanceof String) || ((String) v).isEmpty()) return null;
        try {
            return Class.forName((String) v).newInstance();
        } catch (Throwable e) {
            HikerLog.w("loadJavaInstance 失败 class=%s err=%s", v, e.toString());
            return null;
        }
    }

    /** 海阔 {@code clearModuleCache()}：清掉 require 的模块表，下一次 require 重新取。 */
    @JSAnnotation(returnType = ReturnType.VOID)
    public void clearModuleCache() {
        try {
            synchronized (ruleJsonMap) {
                int before = ruleJsonMap.size();
                ruleJsonMap.clear();
                HikerLog.d("clearModuleCache 清空内存模块表 %d 条", before);
            }
        } catch (Throwable e) {
            HikerLog.w("clearModuleCache 失败：%s", e.toString());
        }
    }

    /** 海阔 {@code clearSchedulePool(activity)}：清掉 {@code registerTask} 排下的定时任务。 */
    @JSAnnotation(returnType = ReturnType.VOID)
    public void clearSchedulePool(@Parameter("activity") Object o) {
        java.util.concurrent.ScheduledExecutorService pool = taskPool;
        if (pool == null) return;
        taskPool = null;
        try {
            pool.shutdownNow();
            HikerLog.d("clearSchedulePool 已清空定时任务");
        } catch (Throwable e) {
            HikerLog.w("clearSchedulePool 失败：%s", e.toString());
        }
    }

    /** 海阔 {@code backToHome()}：回到规则首页。 */
    @JSAnnotation(returnType = ReturnType.VOID)
    public void backToHome() {
        runAction("hiker://home");
    }

    /** 海阔 {@code createQRCodeToFile(text)}：生成二维码图并返回 {@code file://} 路径。 */
    @JSAnnotation(returnType = ReturnType.STRING)
    public String createQRCodeToFile(@Parameter("text") Object o) {
        String text = getString(argsNativeObjectAdjust(o));
        if (StringUtil.isEmpty(text) || "null".equals(text)) return "toast://二维码内容不能为空";
        HikerHost.FileBridge bridge = HikerHost.files();
        if (bridge == null) {
            HikerLog.w("createQRCodeToFile：宿主没有注册文件桥");
            return "toast://生成二维码失败";
        }
        return bridge.qrCodeToFile(text);
    }

    /** 海阔 {@code shareDirectory(p, p2)}：把目录打包成 zip 交给系统分享；p2 为空时用「目录名.hk合集.zip」。 */
    @JSAnnotation(returnType = ReturnType.VOID)
    public void shareDirectory(@Parameter("p") Object p, @Parameter("p2") Object p2) {
        String path = getString(argsNativeObjectAdjust(p));
        String name = getString(argsNativeObjectAdjust(p2));
        if (StringUtil.isEmpty(path)) {
            runAction("toast://文件夹路径不能为空");
            return;
        }
        HikerHost.FileBridge bridge = HikerHost.files();
        if (bridge == null) {
            HikerLog.w("shareDirectory：宿主没有注册文件桥");
            return;
        }
        bridge.shareDirectory(path, name);
    }

    /** 海阔 {@code getEpubChapters(path)}：epub 章节列表（title/url/index）。 */
    @JSAnnotation(returnType = ReturnType.JSON)
    public String getEpubChapters(@Parameter("path") Object o) {
        String path = getString(argsNativeObjectAdjust(o));
        HikerHost.FileBridge bridge = HikerHost.files();
        if (bridge == null || StringUtil.isEmpty(path)) {
            HikerLog.w("getEpubChapters：缺文件桥或路径为空");
            return "[]";
        }
        String json = bridge.epubChapters(path);
        return StringUtil.isEmpty(json) ? "[]" : json;
    }

    /** 海阔 {@code getEpubContent0(path, url)}：取一章正文。 */
    @JSAnnotation(returnType = ReturnType.STRING)
    public String getEpubContent0(@Parameter("path") Object p, @Parameter("url") Object u) {
        String path = getString(argsNativeObjectAdjust(p));
        String chapter = getString(argsNativeObjectAdjust(u));
        HikerHost.FileBridge bridge = HikerHost.files();
        if (bridge == null || StringUtil.isEmpty(path)) {
            HikerLog.w("getEpubContent0：缺文件桥或路径为空");
            return "";
        }
        return bridge.epubContent(path, chapter);
    }

    /** 海阔 {@code getEpubMetadata(path)}：epub 元信息。 */
    @JSAnnotation(returnType = ReturnType.JSON)
    public String getEpubMetadata(@Parameter("path") Object o) {
        String path = getString(argsNativeObjectAdjust(o));
        HikerHost.FileBridge bridge = HikerHost.files();
        if (bridge == null || StringUtil.isEmpty(path)) {
            HikerLog.w("getEpubMetadata：缺文件桥或路径为空");
            return "{}";
        }
        String json = bridge.epubMetadata(path);
        return StringUtil.isEmpty(json) ? "{}" : json;
    }

    /**
     * 海阔 {@code copyFiles(p, p2, dirKey)}：把 {@code dirKey/p} 复制到 {@code p2}，返回复制的文件数。
     *
     * <p>按 hiker 的语义：{@code dirKey} 是源所在的根目录（hiker 里是 {@code hiker://files}、
     * 缓存目录这类 key），源可以是文件也可以是目录；目标是文件或目录，写目录时把源的名字接在后面。
     */
    @JSAnnotation(returnType = ReturnType.Num)
    public String copyFiles(@Parameter("p") Object p, @Parameter("p2") Object p2, @Parameter("dirKey") Object dirKey) {
        String from = getString(argsNativeObjectAdjust(p));
        String to = getString(argsNativeObjectAdjust(p2));
        String root = getString(argsNativeObjectAdjust(dirKey));
        if (StringUtil.isEmpty(from) || StringUtil.isEmpty(to) || StringUtil.isEmpty(root)) {
            HikerLog.w("copyFiles：文件路径不能为空");
            return "0";
        }
        try {
            File source = new File(HikerFiles.path(root), from);
            if (!source.exists()) {
                HikerLog.w("copyFiles 源不存在 %s", source.getAbsolutePath());
                return "0";
            }
            File target = new File(HikerFiles.path(to));
            if (source.isFile()) {
                File dest = (to.endsWith("/") || target.isDirectory())
                        ? new File(target, source.getName()) : target;
                return copyFile(source, dest) ? "1" : "0";
            }
            File dest = new File(target, source.getName());
            return String.valueOf(copyDir(source, dest));
        } catch (Throwable e) {
            HikerLog.w("copyFiles 失败：%s", e.toString());
            return "0";
        }
    }

    private static boolean copyFile(File source, File target) throws Exception {
        File parent = target.getParentFile();
        if (parent != null && !parent.exists()) parent.mkdirs();
        try (java.io.InputStream in = new java.io.FileInputStream(source);
             java.io.OutputStream out = new java.io.FileOutputStream(target)) {
            byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) > 0) out.write(buffer, 0, read);
        }
        return target.exists() && target.length() == source.length();
    }

    private static int copyDir(File source, File target) {
        File[] children = source.listFiles();
        if (children == null) return 0;
        int count = 0;
        for (File child : children) {
            try {
                if (child.isDirectory()) {
                    count += copyDir(child, new File(target, child.getName()));
                } else if (copyFile(child, new File(target, child.getName()))) {
                    count++;
                }
            } catch (Throwable e) {
                HikerLog.w("copyFiles 复制 %s 失败：%s", child.getName(), e.toString());
            }
        }
        return count;
    }

    /**
     * 海阔 {@code checkPrivacyPassword(pwd)}：宿主没有「隐私密码」这一层设置，
     * 只有海阔那个万能串成立，其余一律不通过。
     */
    @JSAnnotation(returnType = ReturnType.STRING)
    public String checkPrivacyPassword(@Parameter("pwd") Object o) {
        Object v = argsNativeObjectAdjust(o);
        return String.valueOf(v != null && "88888888088888888".equals(String.valueOf(v)));
    }

    /** 海阔 {@code getPrivacyPasswordLen()}：宿主没设隐私密码，长度恒为 0。 */
    @JSAnnotation(returnType = ReturnType.Num)
    public String getPrivacyPasswordLen() {
        return "0";
    }

    /** 海阔 {@code getCurrentActivity()}：宿主不给规则塞 Activity 引用，返回 null。 */
    @JSAnnotation(returnType = ReturnType.OBJECT)
    public Object getCurrentActivity(@Parameter("o") Object o) {
        return null;
    }

    /** 海阔 {@code onDestroy()}：宿主由页面生命周期统一回收，规则调用时无动作。 */
    @JSAnnotation(returnType = ReturnType.VOID)
    public void onDestroy() {
    }

    /**
     * 海阔 {@code convertArticleLists(json)}：把条目 JSON 数组转成条目对象列表。
     * 用的是宿主 {@link #setResult} 同一条转换路径（字段映射一致）。
     */
    @JSAnnotation(returnType = ReturnType.JSON)
    public String convertArticleLists(@Parameter("o") Object o) {
        Object v = argsNativeObjectAdjust(o);
        String text;
        try {
            text = v == null ? "" : tryGetString(v);
        } catch (Throwable e) {
            return "[]";
        }
        if (StringUtil.isEmpty(text)) return "[]";
        JSONArray out = new JSONArray();
        try {
            JSONArray array = JSON.parseArray(text);
            if (array == null) return "[]";
            for (int i = 0; i < array.size(); i++) {
                JSONObject json = array.getJSONObject(i);
                if (json == null) continue;
                out.add(JSON.toJSON(convertToArticleList(json)));
            }
        } catch (Throwable e) {
            HikerLog.w("convertArticleLists 解析失败：%s", e.toString());
            return "[]";
        }
        return out.toJSONString();
    }

    /** 给 options 补 PC UA：已显式写 UA 的不覆盖（对齐海阔 generateRequestOptions(options, true)）。 */
    private Object withPcUa(Object options) {
        try {
            JSONObject object;
            if (options instanceof JSONObject) {
                object = (JSONObject) options;
            } else if (options instanceof String && !((String) options).isEmpty()) {
                object = JSON.parseObject((String) options);
            } else {
                object = new JSONObject();
            }
            if (object == null) object = new JSONObject();
            JSONObject headers = object.getJSONObject("headers");
            if (headers == null) headers = new JSONObject();
            boolean hasUa = false;
            for (String key : headers.keySet()) {
                if ("user-agent".equalsIgnoreCase(key)) {
                    hasUa = true;
                    break;
                }
            }
            if (!hasUa) headers.put("User-Agent", UAEnum.PC.getContent());
            object.put("headers", headers);
            return object;
        } catch (Throwable e) {
            return options;
        }
    }

    /** 音视频直链判断：与海阔 UrlDetector 的扩展名集合一致（大小写都认）。 */
    private static boolean isMediaUrl(String url) {
        if (StringUtil.isEmpty(url)) return false;
        String lower = url.toLowerCase();
        int q = lower.indexOf('?');
        String path = q > 0 ? lower.substring(0, q) : lower;
        for (String ext : MEDIA_EXTENSIONS) {
            if (path.endsWith(ext)) return true;
        }
        return false;
    }

    private static String homeOf(String url) {
        if (StringUtil.isEmpty(url)) return "";
        try {
            int scheme = url.indexOf("://");
            if (scheme < 0) return "";
            int start = scheme + 3;
            int end = url.length();
            for (int i = start; i < url.length(); i++) {
                char c = url.charAt(i);
                if (c == '/' || c == '?' || c == '#') {
                    end = i;
                    break;
                }
            }
            return url.substring(0, end) + "/";
        } catch (Throwable e) {
            return "";
        }
    }

    private static String escapeJsSingleQuote(String text) {
        if (text == null) return "";
        return text.replace("\\", "\\\\").replace("'", "\\'").replace("\n", "\\n").replace("\r", "");
    }

    private static final String[] MEDIA_EXTENSIONS = {
            ".mp4", ".m3u8", ".mkv", ".mov", ".avi", ".flv", ".wmv", ".ts", ".3gp", ".webm", ".m4v",
            ".mp3", ".m4a", ".flac", ".wav", ".ogg", ".aac", ".wma",
            ".mp4.jp", ".mp4.png"
    };

    // ==================== plugin.js 改道：宿主侧同名实现 ====================
    //
    // 8.83 的 plugin.js 对外提供 30 个名字，规则里直接调用它们（如 findItem / requirejs / getReadContentData）。
    // 宿主不注入 plugin.js（它会把 require 改道、破坏 $.require("Cate")），改为「同名同语义」地在这里实现，
    // 规则调用落到宿主实现上，看起来就跟有 plugin.js 一样。

    /** 8.83 plugin.js 的 {@code cacheCode(p)}：包装 cacheCode0，非字符串先转字符串。 */
    @JSAnnotation(returnType = ReturnType.VOID)
    public void cacheCode(@Parameter("param0") Object param0) {
        Object raw = argsNativeObjectAdjust(param0);
        cacheCode0(raw instanceof String ? raw : JSON.toJSONString(raw));
    }

    /** 8.83 plugin.js 的 {@code isFromHistoryPage()}：当前页是不是从历史/书架进来的。 */
    @JSAnnotation(returnType = ReturnType.BOOL)
    public boolean isFromHistoryPage() {
        return FROM_HISTORY_FLAG;
    }

    /** 宿主打开页面时若确实来自历史，置这个标记（默认 false，与 plugin.js 的兜底一致）。 */
    public static void markFromHistory(boolean fromHistory) {
        FROM_HISTORY_FLAG = fromHistory;
    }

    private static volatile boolean FROM_HISTORY_FLAG = false;

    /**
     * 8.83 plugin.js 的 {@code getEpubContent(path, c)}：取 epub 章节正文后做三件事——
     * 去掉零散的 {@code <div>} 包裹、把每个 {@code <p>} 变成「两个全角空格 + 正文 + <br>」、
     * 给 {@code src=} 补 {@code ?pid=<md5(path)@@base64(c)>}（图片按章节隔离缓存）。
     */
    @JSAnnotation(returnType = ReturnType.STRING)
    public String getEpubContent(@Parameter("path") Object path, @Parameter("c") Object c) {
        String chapter = getString(argsNativeObjectAdjust(c));
        String content;
        try {
            content = getEpubContent0(path, c);
        } catch (Throwable e) {
            HikerLog.e("getEpubContent 取章节失败 %s：%s", getString(argsNativeObjectAdjust(path)), e.getMessage());
            return "";
        }
        if (StringUtil.isEmpty(content)) return content;
        String key = StringUtil.md5(getString(argsNativeObjectAdjust(path))) + "@@"
                + android.util.Base64.encodeToString(chapter.getBytes(), android.util.Base64.NO_WRAP);
        return content
                .replaceAll("\\s*?(<div.*?>|</div>)\\s*?", "")
                .replaceAll("\\s*?<p.*?>(.*)</p>\\s*?", "\u3000\u3000$1<br>")
                .replaceAll("src=\"(.*?)\"", "src=\"$1?pid=" + key + "\"");
    }

    /**
     * 8.83 plugin.js 的 {@code getReadContentData(url, options)}：抓网页正文，返回
     * {@code {data:[段落…], next, nextPage, title}}。
     *
     * <p>本体是在 WebView 里跑 Readability.js 再二次清洗；宿主没有那条 WebView 管线，
     * 等价做法是 Jsoup 取「文字最密」的容器，取其中的 {@code <p>} 段落并按同一张噪声词表过滤，
     * 网页没有 {@code </p>} 时退化成整页文本按行切。
     */
    @JSAnnotation(returnType = ReturnType.JSON)
    public String getReadContentData(@Parameter("url") Object url, @Parameter("options") Object options) {
        String target = getString(argsNativeObjectAdjust(url));
        JSONObject out = readOnePage(target, options);
        HikerLog.d("getReadContentData url=%s paragraphs=%d next=%s", target,
                out.getJSONArray("data") == null ? 0 : out.getJSONArray("data").size(), out.getString("next"));
        return out.toJSONString();
    }

    /**
     * 抓一页正文：{@code {data:[段落], next, nextPage, title}}。
     *
     * <p>next/nextPage 由页面里的「下一页/下一章」链接得出（8.83 是从 WebView 脚本里取的，
     * 宿主改成 Jsoup 找链接：优先 {@code rel=next}，其次文字命中「下一页/下一章/下一节」，
     * 且排除「上一页/上一章/目录/首页」这类回退链接），relative 地址按当前页解析成绝对地址。
     */
    private JSONObject readOnePage(String target, Object options) {
        JSONObject out = new JSONObject();
        JSONArray data = new JSONArray();
        out.put("data", data);
        out.put("next", "");
        out.put("nextPage", "");
        out.put("title", "");
        if (StringUtil.isEmpty(target)) return out;
        String html;
        String finalUrl = target;
        try {
            String resp = fetchWithHeaders(target, options, null);
            JSONObject obj = JSON.parseObject(resp);
            html = obj == null ? "" : obj.getString("body");
            if (obj != null && StringUtil.isNotEmpty(obj.getString("url"))) finalUrl = obj.getString("url");
        } catch (Throwable e) {
            HikerLog.w("getReadContentData 抓取失败 %s：%s", target, e.getMessage());
            return out;
        }
        if (StringUtil.isEmpty(html)) return out;
        Document doc;
        try {
            doc = Jsoup.parse(html, finalUrl);
        } catch (Throwable e) {
            HikerLog.e("getReadContentData 解析 HTML 失败 %s：%s", finalUrl, e.getMessage());
            return out;
        }
        String title = doc.title();
        out.put("title", title == null ? "" : title);
        if (html.contains("</p>")) {
            Element best = null;
            long bestLen = 0;
            Elements candidates = doc.body() == null ? new Elements() : doc.body().select("div, article, section, main");
            for (Element el : candidates) {
                long len = el.text().length();
                if (len > bestLen) {
                    bestLen = len;
                    best = el;
                }
            }
            if (best == null) best = doc.body();
            if (best != null) {
                for (Element p : best.select("p")) {
                    String text = p.html();
                    if (StringUtil.isEmpty(text) || isReaderNoise(text)) continue;
                    // 8.83 这里给的是 <p> 的内部 HTML，不加缩进；缩进是阅读端渲染的事
                    data.add(text);
                }
            }
        }
        if (data.isEmpty()) {
            String text = doc.text();
            for (String line : text.split("\n")) {
                String trim = line.trim();
                if (StringUtil.isEmpty(trim) || isReaderNoise(trim)) continue;
                data.add(trim);
            }
        }
        try {
            String next = nextPageUrl(doc, finalUrl);
            out.put("next", next);
            out.put("nextPage", next);
        } catch (Throwable e) {
            // 找「下一页」失败不影响正文，next 留空即可
            HikerLog.w("getReadContentData 解析下一页失败 %s：%s", finalUrl, e.getMessage());
        }
        return out;
    }

    /** 页面里的「下一页」地址（绝对地址，没有就是空串）。 */
    private static String nextPageUrl(Document doc, String baseUrl) {
        if (doc == null) return "";
        for (Element link : doc.select("link[rel=next], a[rel=next]")) {
            String href = StringUtil.isNotEmpty(link.absUrl("href")) ? link.absUrl("href") : link.attr("href");
            if (isUsableNext(href)) return absUrl(baseUrl, href);
        }
        String[] words = {"下一页", "下一章", "下一節", "下一节", "下頁", "下页", "下一頁", "下章"};
        String[] bad = {"上一页", "上一章", "上一頁", "上一節", "上一节", "目录", "目錄", "首页", "首頁", "返回", "书签"};
        for (Element a : doc.select("a[href]")) {
            String text = a.text().replace("\u00a0", " ").trim();
            if (StringUtil.isEmpty(text) || text.length() > 12) continue;
            boolean hit = false;
            for (String w : words) {
                if (text.contains(w)) {
                    hit = true;
                    break;
                }
            }
            if (!hit) continue;
            boolean blocked = false;
            for (String w : bad) {
                if (text.contains(w)) {
                    blocked = true;
                    break;
                }
            }
            if (blocked) continue;
            String href = StringUtil.isNotEmpty(a.absUrl("href")) ? a.absUrl("href") : a.attr("href");
            if (!isUsableNext(href)) continue;
            return absUrl(baseUrl, href);
        }
        return "";
    }

    private static boolean isUsableNext(String href) {
        if (StringUtil.isEmpty(href)) return false;
        String lower = href.toLowerCase();
        return !(lower.startsWith("javascript:") || lower.equals("#") || lower.startsWith("#"));
    }

    private static String absUrl(String base, String href) {
        if (StringUtil.isEmpty(href)) return "";
        if (href.startsWith("http")) return href;
        try {
            return new java.net.URL(new java.net.URL(base), href).toString();
        } catch (Throwable e) {
            return href;
        }
    }

    /** 8.83 plugin.js 的正文噪声词表（逐字对齐，别自行精简）。 */
    private static int intOption(Object options, String key, int fallback) {
        Object raw = options;
        if (raw instanceof String) {
            try {
                raw = JSON.parseObject((String) raw);
            } catch (Throwable ignored) {
            }
        }
        if (raw instanceof JSONObject) {
            try {
                int value = ((JSONObject) raw).getIntValue(key);
                if (value > 0) return value;
            } catch (Throwable ignored) {
            }
        }
        return fallback;
    }

    private static boolean isReaderNoise(String text) {
        if (StringUtil.isEmpty(text) || StringUtil.isEmpty(text.trim())) return true;
        String[] words = {"网址", "小说网", "本章未完", "下一页", "章节错误", "下一章", "正在加载...",
                "更新章节", "上一章", "立即下载", "<span> </span>", "<span></span>", "onclick=",
                "javascript:", "域名", "www.", ".org", ".com", ".top", ".cn"};
        for (String w : words) {
            if (text.contains(w)) return true;
        }
        String[] exact = {"关灯", "开灯", "字体", "大", "小", "中", "."};
        for (String w : exact) {
            if (text.equals(w)) return true;
        }
        return false;
    }

    /**
     * 8.83 plugin.js 的 {@code loadReadContentPage(url, options)}：把章节正文铺成 rich_text 条目下发，
     * 并从阅读器回来时用 refreshReadData 通知翻页。
     *
     * <p>宿主这边的「阅读器」是书架/网页阅读（WebReaderActivity），页面本体仍是海阔视图，
     * 所以等价实现 = 用同一套抽正文逻辑生成 rich_text 条目，替换当前页条目并刷新。
     */
    @JSAnnotation(returnType = ReturnType.VOID)
    public void loadReadContentPage(@Parameter("url") Object url, @Parameter("options") Object options) {
        String target = getString(argsNativeObjectAdjust(url));
        if (StringUtil.isEmpty(target)) {
            HikerLog.w("loadReadContentPage 未给地址，保持原页");
            return;
        }
        // 连续翻页：本体是「阅读模式下由 refreshReadData 通知阅读器拉下一页」，宿主没有那条 WebView
        // 阅读管线，所以改成在同一页里顺着 next 预载正文——默认只预载 1 页（1+1），
        // 够「滑到底接着看」，不必一次抓很多页（多了只是多打请求、还可能把下一章带进来）。
        // 需要更多时规则可用 options.nextPages 显式指定。
        int maxPages = 1 + intOption(options, "nextPages", 1);
        JSONObject data = null;
        List<String> allParagraphs = new ArrayList<>();
        String pageUrl = target;
        String lastNext = "";
        String title = "";
        java.util.LinkedHashSet<String> visited = new java.util.LinkedHashSet<>();
        visited.add(target);
        for (int page = 0; page < maxPages; page++) {
            try {
                data = readOnePage(pageUrl, options);
            } catch (Throwable e) {
                HikerLog.e("loadReadContentPage 取正文失败（已跳过该页）%s：%s", pageUrl, e.getMessage());
                break;
            }
            JSONArray paragraphs = data.getJSONArray("data");
            if (paragraphs != null) {
                for (int i = 0; i < paragraphs.size(); i++) {
                    String paragraph = paragraphs.getString(i);
                    if (StringUtil.isNotEmpty(paragraph)) allParagraphs.add(paragraph);
                }
            }
            if (StringUtil.isEmpty(title)) title = data.getString("title");
            String next = data.getString("next");
            // 同一地址、或绕回已抓过的页（站点把「下一页」写成当前页/上一页）就停，别原地打转
            if (StringUtil.isEmpty(next) || !visited.add(next)) {
                lastNext = "";
                break;
            }
            lastNext = next;
            pageUrl = next;
            HikerLog.d("loadReadContentPage 续页 page=%d url=%s", page + 1, pageUrl);
        }
        int count = allParagraphs.size();
        if (count == 0) {
            HikerLog.w("loadReadContentPage 正文为空，保持原页：%s", target);
            return;
        }
        List<ArticleList> items = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            try {
                JSONObject item = new JSONObject();
                item.put("title", allParagraphs.get(i));
                item.put("col_type", "rich_text");
                if (i == count - 1 && StringUtil.isNotEmpty(target)) {
                    JSONObject extra = new JSONObject();
                    extra.put("id", target);
                    item.put("extra", extra);
                }
                items.add(convertToArticleList(item));
            } catch (Throwable e) {
                HikerLog.w("loadReadContentPage 条目构建失败 i=%d：%s", i, e.getMessage());
            }
        }
        synchronized (pageItems) {
            pageItems.clear();
            pageItems.addAll(items);
        }
        publishPageItems();
        // 还有下一页时通知阅读器（宿主阅读器自己按 nextPage 拉，规则侧只做通知）；
        // 页面本体已经把续页铺完了，这条主要给「浏览器阅读模式」用。
        if (StringUtil.isNotEmpty(lastNext)) {
            JSONObject read = new JSONObject();
            read.put("title", title);
            read.put("currentUrl", target);
            read.put("nextPage", lastNext);
            refreshReadData(read);
        }
        HikerLog.d("loadReadContentPage url=%s items=%d next=%s", target, items.size(), lastNext);
    }

    // ==================== 海阔 8.83 本体 API 对齐（基准：海阔视界_8.83.apk 的 dex） ====================
    //
    // 以 8.83 反编译出的 JSEngine 为唯一基准做的 diff：8.83 有、宿主缺的那几项在这里补齐。
    // 口径按用户要求分两档：
    //   ① 宿主能真做的，按 8.83 语义真做（toast/setError/_findItem/_findItemsByCls/_pdfl/ewr/png2Ts/proxyClearM3u8）；
    //   ② 宿主没有对应子系统的（浏览器代理规则、webdav、python、事件总线、签名机），
    //      给「同类实现」而不是让它抛「找不到函数」——能返回合理值的返回合理值，纯通知的打日志，
    //      这样小程序规则在这一步不会因为宿主缺 API 直接崩掉整页。

    /** 8.83 {@code error(...)}：与 setError 同义（8.83 里 setError 本身无别名，两者都留）。 */
    @JSAnnotation(alias = "error")
    public void errorAlias(@Parameter("o") Object o, @Parameter("callbackKey") Object callbackKey,
                           @Parameter("ruleKey") Object ruleKey) {
        setError(o, callbackKey, ruleKey);
    }

    /** 8.83 {@code _pdfl(o1..o5)}：与 pdfl 同一实现（8.83 里两种名字并存）。 */
    @JSAnnotation(returnType = ReturnType.JSON, alias = "_pdfl")
    public String pdfListRaw(@Parameter("o1") Object o1, @Parameter("o2") Object o2,
                             @Parameter("o3") Object o3, @Parameter("o4") Object o4,
                             @Parameter("o5") Object o5) {
        return parseDomForListRule(o1, o2, o3, o4, o5);
    }

    /** 8.83 {@code ewr(url, rule, options)}：executeWebRule 的别名。 */
    @JSAnnotation(returnType = ReturnType.STRING, alias = "ewr")
    public String executeWebRuleAlias(@Parameter("url") Object url, @Parameter("rule") Object rule,
                                      @Parameter("options") Object options) {
        return executeWebRule(url, rule, options);
    }

    /**
     * 8.83 {@code png2Ts(c, headers)}：图床把 ts 切片伪装成 png/bmp 时，把伪装头剥掉落成真 .ts，
     * 返回落地文件路径（不是 png/bmp 就原样返回入参）。
     *
     * <p>与 8.83 一致：先清缓存目录、http 入参按 md5 命名下到 {@code hiker://files/_cache/}，
     * 再交给 FileUtil.png2Ts 按图片格式跳头（png 跳 8 字节、bmp 跳 14 字节）重写为 .ts。
     */
    @JSAnnotation(returnType = ReturnType.STRING)
    public String png2Ts(@Parameter("c") Object c, @Parameter("headers") Object headers) throws Exception {
        String src = getString(c);
        if (StringUtil.isEmpty(src)) throw new Exception("参数不能为空");
        if (src.startsWith("http")) {
            String ext = "";
            int q = src.indexOf('?');
            int end = q >= 0 ? q : src.length();
            int dot = src.lastIndexOf('.', end - 1);
            if (dot > 0 && dot < end) {
                ext = src.substring(dot + 1, Math.min(end, dot + 5));
            }
            if (StringUtil.isEmpty(ext)) ext = "png";
            String target = "hiker://files/_cache/" + StringUtil.md5(src) + "." + ext;
            String path = getFilePath(target);
            File file = new File(path);
            if (file.exists()) file.delete();
            downloadFile(src, target, headers);
            try {
                return file.exists() ? com.example.hikerview.utils.FileUtil.png2Ts(path) : src;
            } catch (Throwable e) {
                HikerLog.e("png2Ts 转换失败，返回原地址 %s：%s", src, e.getMessage());
                return src;
            }
        }
        String path = getFilePath(src);
        try {
            return new File(path).exists() ? com.example.hikerview.utils.FileUtil.png2Ts(path) : src;
        } catch (Throwable e) {
            HikerLog.e("png2Ts 转换失败，返回原地址 %s：%s", src, e.getMessage());
            return src;
        }
    }

    /**
     * 8.83 {@code proxyClearM3u8(u, h, r)}：按清理规则把远端 m3u8 清一遍并落成本地文件，返回可播地址。
     *
     * <p>8.83 走 M3u8ClearUtil.getProxyContent + 写 _cache，宿主这边等价走 M3u8Utils.clearAd
     * （下载 → 去掉 discontinuity 夹着的广告段 → 写回本地），返回同样的可播放本地地址。
     */
    @JSAnnotation(returnType = ReturnType.STRING)
    public String proxyClearM3u8(@Parameter("u") Object u, @Parameter("h") Object h, @Parameter("r") Object r) {
        if (u == null || isUndefined(u)) return "";
        String target = getString(u);
        if (StringUtil.isEmpty(target)) return "";
        // 8.83 的 h 是「请求头表」；宿主 fetch 的 options 要 {"headers":{…}} 才认，
        // 直接把表当 options 传会把 Referer/Cookie 丢成未知选项，下载必 403。
        Object adjusted = argsNativeObjectAdjust(h);
        Object fetchOptions = null;
        if (adjusted instanceof Map) {
            Map<?, ?> map = (Map<?, ?>) adjusted;
            if (map.containsKey("headers") || map.containsKey("header")) {
                fetchOptions = map;
            } else {
                Map<String, Object> op = new HashMap<>();
                op.put("headers", map);
                fetchOptions = op;
            }
        }
        String local;
        try {
            local = M3u8Utils.clearAd(target, fetchOptions, HikerEnv.uuid() + ".m3u8");
        } catch (Throwable e) {
            // 清广告失败不该让整页报错：退回原地址，播放器自己还能播
            HikerLog.e("proxyClearM3u8 失败，退回原地址 %s：%s", target, e.getMessage());
            return target;
        }
        HikerLog.d("proxyClearM3u8 url=%s ruleCount=%s local=%s", target,
                r == null || isUndefined(r) ? "0" : String.valueOf(r), local);
        return local == null ? target : local;
    }

    /** 8.83 {@code refreshReadData(p)}：把阅读页数据丢给小说阅读器刷新（宿主没有该界面，只记录）。 */
    @JSAnnotation(returnType = ReturnType.VOID)
    public void refreshReadData(@Parameter("p") Object p) {
        if (p == null || isUndefined(p)) return;
        String data = String.valueOf(p);
        if (data.length() > 200) data = data.substring(0, 200) + "…";
        HikerLog.d("refreshReadData 宿主无阅读器界面，已忽略 data=%s", data);
    }

    /** 8.83 {@code refreshVideoSource(url, headers)}：通知播放器换源（宿主播放器走自己的换源链路，只记录）。 */
    @JSAnnotation(returnType = ReturnType.VOID)
    public void refreshVideoSource(@Parameter("url") Object url, @Parameter("headers") Object headers) {
        String target = getString(url);
        HikerLog.d("refreshVideoSource 宿主播放器走自身换源，已忽略 url=%s", target);
    }

    /** 8.83 {@code addWebProxyRule(c)}：给内置浏览器加一条代理改写规则。宿主代理规则是内置表，这里只登记不生效。 */
    @JSAnnotation(returnType = ReturnType.VOID)
    public void addWebProxyRule(@Parameter("c") Object c) {
        Object raw = argsNativeObjectAdjust(c);
        String name = "";
        if (raw instanceof JSONObject) name = ((JSONObject) raw).getString("name");
        else name = getString(raw);
        synchronized (WEB_PROXY_RULES) {
            if (StringUtil.isNotEmpty(name)) WEB_PROXY_RULES.put(name, raw);
        }
        HikerLog.d("addWebProxyRule name=%s（宿主内置代理规则表，规则只登记不参与改写）", name);
    }

    /** 8.83 {@code removeWebProxyRule(name)}。 */
    @JSAnnotation(returnType = ReturnType.VOID)
    public void removeWebProxyRule(@Parameter("c") Object c) {
        String name = getString(argsNativeObjectAdjust(c));
        if (StringUtil.isEmpty(name)) throw new RuntimeException("参数不能为空");
        synchronized (WEB_PROXY_RULES) {
            WEB_PROXY_RULES.remove(name);
        }
        HikerLog.d("removeWebProxyRule name=%s", name);
    }

    /** 8.83 {@code refreshWebProxyRule()}：重载代理规则表。宿主无需重载，只记录。 */
    @JSAnnotation(returnType = ReturnType.VOID)
    public void refreshWebProxyRule() {
        HikerLog.d("refreshWebProxyRule 宿主代理规则为内置表，无需重载");
    }

    private static final Map<String, Object> WEB_PROXY_RULES = new ConcurrentHashMap<>();

    /**
     * 8.83 {@code buildWebDav(url, user, pwd)}：返回 WebDavHolder，供脚本存取网盘。
     * 宿主未接 webdav 客户端，返回 null 并记录——脚本拿 null 时通常会自己判空，比抛异常友好。
     */
    @JSAnnotation(returnType = ReturnType.OBJECT)
    public Object buildWebDav(@Parameter("url") String url, @Parameter("user") String user, @Parameter("pwd") String pwd) {
        HikerLog.w("buildWebDav 宿主未接 webdav 客户端，返回 null：url=%s user=%s", url, user);
        return null;
    }

    /**
     * 8.83 {@code findJavaClass(p, c, so, ruleTitleKey)}：加载规则自带的 jar/so 并实例化。
     * 宿主无规则级 jar 装载器，退化为按全类名反射实例化（能加载系统/宿主已带的类）。
     */
    @JSAnnotation(returnType = ReturnType.OBJECT)
    public Object findJavaClass(@Parameter("p") String p, @Parameter("c") String c,
                                @Parameter("so") String so, @Parameter("ruleTitleKey") Object ruleTitleKey) {
        String cls = StringUtil.isNotEmpty(c) ? c : p;
        if (StringUtil.isEmpty(cls)) return null;
        try {
            Class<?> clazz2 = Class.forName(cls);
            Object instance = clazz2.getDeclaredConstructor().newInstance();
            HikerLog.d("findJavaClass 反射加载成功 %s", cls);
            return instance;
        } catch (Throwable e) {
            HikerLog.w("findJavaClass 宿主未装载规则级 jar/so，无法加载 %s：%s", cls, e.getMessage());
            return null;
        }
    }

    /** 8.83 {@code initChaquopy(u)}：把 python 环境文件投放到 chaquopy 目录。宿主不含 chaquopy，只记录。 */
    @JSAnnotation(returnType = ReturnType.VOID)
    public void initChaquopy(@Parameter("u") Object u) {
        if (u == null || isUndefined(u)) return;
        HikerLog.w("initChaquopy 宿主不含 chaquopy python 运行时，已忽略 u=%s", getString(u));
    }

    /** 8.83 {@code justTestSign(appId, devId, userId)}：返回签名机对「a:d:u:0」的签名结果。宿主无签名机，返回空串。 */
    @JSAnnotation(returnType = ReturnType.STRING)
    public String justTestSign(@Parameter("appId") Object appId, @Parameter("devId") Object devId,
                               @Parameter("userId") Object userId) {
        HikerLog.w("justTestSign 宿主未接签名机，返回空串");
        return "";
    }

    public enum ReturnType {
        VOID, STRING, JSON, BOOL, Num, OBJECT
    }
}
