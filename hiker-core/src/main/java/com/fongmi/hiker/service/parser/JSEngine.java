package com.fongmi.hiker.service.parser;

import android.content.SharedPreferences;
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
import com.fongmi.hiker.ui.home.model.ArticleListPageRule;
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
    /**
     * 页面变量（{@code putVar}/{@code getVar}）在 {@link #varMap} 里的键前缀。
     *
     * <p>本体这两套变量活在不同地方：{@code putMyVar/getMyVar} 是小程序变量（键为 {@code 规则名@名字}，
     * 进程内常驻），{@code putVar/getVar} 是**页面变量**，挂在列表窗口上，窗口一关就没了。
     * 宿主是长进程、又只有一张表，页面变量不带前缀就只能一直留在表里：上一页写的「当前展开的栏目」
     * （故事会的 {@code item}）、页码、状态全被下一页读到，重进站点还带着上次的深页状态。
     * 加前缀之后，{@link #resetPageVars()} 能按前缀一次性清干净，{@code putMyVar} 那一套完全不受影响。
     */
    private static final String PAGE_VAR_PREFIX = "pv:";

    /**
     * 小程序变量（{@code putMyVar}/{@code getMyVar}）在 {@link #varMap} 里的键前缀。
     *
     * <p>两套变量必须在表里分开命名空间：页面变量按「新窗口」清空（{@code resetPageVars}），
     * 小程序变量是站点级的、跨页常驻，一条都不能被清。之前两套共用 {@code pv:}，
     * 规则在首页 {@code putMyVar('vodhost', …)} 存下取流域名，进分类（新开一层）时被
     * 「清页面变量」一起清掉，条目/播放脚本再 {@code getMyVar('vodhost')} 就拿到 undefined，
     * 拼出来的地址是 {@code undefined/videos/…}（真机日志：探色视频 22:52 分类页 12 条全这样）。
     */
    private static final String MY_VAR_PREFIX = "mv:";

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
                // 8.83 的 storage0 不是原生函数直连，而是 plugin.js 里的一层 JSON 包装（第 280-354 行）：
                //   toJsonStr(v)：非字符串先 JSON.stringify 再交给 windows.*（存进去的永远是文本）
                //   toJsonObj(a)：取回来的文本若以 {…} 或 […] 包裹就先 JSON.parse 还原成对象/数组
                // 直连原生 getMyVar 会把存的 JSON 文本原样交回脚本：规则写
                // storage0.putMyVar('lists', [[…]]) 之后再 storage0.getMyVar('lists')[页] 取到的是
                // 字符串下标（"[")，再 .map 就报「无法调用 undefined 的方法 map」——BestJav 选集整页失败
                // 就是这条。所以这一层必须按本体在 JS 侧补齐，读写口径与 8.83 一致。
                "\n function __hkToJsonStr(v) { if (v == null) { v = ''; } if ($.type(v) !== 'string') { v = JSON.stringify(v); } return v; }" +
                "\n function __hkToJsonObj(v) {" +
                "\n   if (v == null || $.type(v) !== 'string' || v.length < 2) { return v; }" +
                "\n   var a = v.charAt(0), b = v.charAt(v.length - 1);" +
                "\n   if ((a === '{' && b === '}') || (a === '[' && b === ']')) { try { return JSON.parse(v); } catch (e) {} }" +
                "\n   return v;" +
                "\n }" +
                "\n var storage0 = {" +
                "\n   putMyVar: function (k, v) { putMyVar(k, __hkToJsonStr(v)); }," +
                "\n   getMyVar: function (k, d) { return __hkToJsonObj(getMyVar(k, __hkToJsonStr(d))); }," +
                "\n   putVar: function (k, v) { putVar(k, __hkToJsonStr(v)); }," +
                "\n   getVar: function (k, d) { return __hkToJsonObj(getVar(k, __hkToJsonStr(d))); }," +
                "\n   setItem: function (k, v) { setItem(k, __hkToJsonStr(v)); }," +
                "\n   getItem: function (k, d) { return __hkToJsonObj(getItem(k, __hkToJsonStr(d))); }," +
                "\n   setPublicItem: function (k, v) { setPublicItem(k, __hkToJsonStr(v)); }," +
                "\n   getPublicItem: function (k, d) { return __hkToJsonObj(getPublicItem(k, __hkToJsonStr(d))); }" +
                "\n };" +
                "\n var window0 = { atob: atob, btoa: btoa };" +
                // 8.83 的 plugin.js 把 console 直接映射到宿主 log；规则里 console.log 用得很多，
                // 没有这个对象就是「找不到对象 console」，整页失败。
                "\n var console = { log: log, info: log, warn: log, error: log, debug: log, clear: function () {} };" +
                // 规则上下文栈：宿主函数表里带 ruleTitleKey 的包装函数一律取 __hkTicket()。
                // 平常栈是空的，取到的就是本页 MY_TICKET；用 $.require("hiker://page/x?rule=T") 载入的
                // 子页面模块在求值/被调用期间会压入 T —— 这就是手册里「?rule= 指定这个子页面属于哪条规则」。
                // 没有这一层，模块里的 getMyVar('remoteUrl') 会读调用方那页的规则（日志实证：
                // 轻合集点开合集条目时读成了动态子规则「故事会♢」的变量，取到空串 → 数据列表为空）。
                "\n var __hkTicketStack = [];" +
                // 取 MY_TICKET 要能防住「前言阶段还没有它」：plug-in（Hikerurl.js）在页面前言里就会
                // 调 getMyVar('$:extend')，那一刻 MY_TICKET 的 const 还没求值，直接读会抛 ReferenceError，
                // 被插件自己的 try/catch 吞掉（现在仍然按空串处理，与本条改动前的外部表现一致）。
                "\n function __hkTicket() {" +
                "\n   if (__hkTicketStack.length) return __hkTicketStack[__hkTicketStack.length - 1];" +
                "\n   try { return MY_TICKET; } catch (e) { return ''; }" +
                "\n }" +
                "\n function __hkWrapTicket(v, t) {" +
                "\n   function wrap(fn) { return function () { __hkTicketStack.push(t);" +
                "\n     try { return fn.apply(this, arguments); } finally { __hkTicketStack.pop(); } }; }" +
                "\n   if (typeof v === 'function') return wrap(v);" +
                "\n   if (v && typeof v === 'object') {" +
                "\n     for (var k in v) { try { if (typeof v[k] === 'function') v[k] = wrap(v[k]); } catch (e) {} }" +
                "\n   }" +
                "\n   return v;" +
                "\n }" +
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
                // 8.83 的图片/解密脚本常直接点顶层包名：crypto-java.js 的 android.util.Base64、
                // 漫画 deimg 的 android.graphics.Bitmap/Canvas 与 java.io.*。Rhino 的隐式导入表
                // 只保证 java/javax/org/com/edu/net 这几个，android 不在里面；缺了这一句，
                // 脚本第一行取类就 ReferenceError，整段解密会被 catch 成「解不出来」。
                "\n var android = Packages.android;" +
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
        return evalJS(jsStr, input, decodeConflict, rule, null);
    }

    /**
     * 同 {@link #evalJS(String, String, boolean, Object)}，但 {@code MY_URL} 单独给值。
     *
     * <p>只在「脚本挂载地址不是真实网址」时才用得上：{@code hiker://empty#noLoading#@lazyRule=…}
     * 这类伪地址拿去当相对地址的基准（{@code CommonParser.joinUrl}）会拼出 {@code http://#noLoading#/…}
     * 这种废地址，宿主解析出来的封面/播放地址就全废了。这时 MY_URL 取规则的站内根地址，
     * 也就是这段 HTML 真正所在的那个站。伪地址本身仍作为 {@code input} 传下去（脚本可能读它）。
     */
    public String evalJS(String jsStr, String input, boolean decodeConflict, Object rule, String myUrl) {
        //运行js = allFunctions + js
        String ru = jsStr.contains("const my_rule = '") ? "" : getMyRule(rule);
        // MY_URL/MY_HOME 必须跟着脚本一起注入：宿主函数表（allFunctions）里带 urlKey 的包装函数
        // 第一句就是 {@code param = param || MY_URL}（pd/pdfa 的第三参数、getUrl、getHome、getParam），
        // 缺了它，点击脚本里任何一次 {@code pd(data, 规则)} 都会在包装函数内部抛 ReferenceError，
        // 而且报的是「行数 786」（函数表里的行），界面上只剩一个解析失败弹窗，看不出是哪条脚本。
        String js = getMyInput(input) + getMyUrl(myUrl != null ? myUrl : input) + ru + getMyType("eval") + getMyPage(1) + getMyEnv(null) + getMyCallbackKey(HikerEnv.uuid());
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
            Object re;
            try {
                re = rhino.evaluateString(scope, js, clazz.getSimpleName(), 1, null);
            } finally {
                // 点击脚本（@lazyRule）改写 MY_RULE 之后，宿主紧接着要按改写后的规则重算本页，
                // 所以回写必须在这一步之前完成（叠在求值的 finally 里，抛错也照样回写）。
                syncMyRule(scope);
            }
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
        // 这次求值要回写哪条规则：由拼脚本时的 getMyRule 登记，这里取走（取走即清，避免串到下一次）。
        org.mozilla.javascript.Context rhino = org.mozilla.javascript.Context.enter();
        initRhino(rhino);
        try {
            Scriptable scope = rhino.initStandardObjects();
            ImporterTopLevel.init(rhino, scope, false);
            
            ScriptableObject.putProperty(scope, "javaContext", org.mozilla.javascript.Context.javaToJS(this, scope));//配置属性 javaContext:当前类JSEngine的上下文
            ScriptableObject.putProperty(scope, "javaLoader", org.mozilla.javascript.Context.javaToJS(clazz.getClassLoader(), scope));//配置属性 javaLoader:当前类的JSEngine的类加载器
            try {
                rhino.evaluateString(scope, runJSStr, clazz.getSimpleName(), 1, null);
            } finally {
                // 脚本中途抛错也要回写：本体里赋值是即时生效的，前面写进去的字段照样算数。
                syncMyRule(scope);
            }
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

    /**
     * 「这段脚本要回写哪条规则」：{@link #getMyRule} 拼脚本时按一次性的 {@code __MYRULE_ID} 登记，
     * 求值结束时 {@link #syncMyRule} 按脚本里那个 id 取回并清掉。
     *
     * <p>为什么不用 ThreadLocal 记「当前这条」：拼脚本和求值不一定在同一层紧挨着
     * （脚本先拼好交给引擎、中间可能又拼了别的规则的 prelude），ThreadLocal 只带「最后一次」，
     * 会串到别的规则上。id 跟着脚本走，串不了；脚本嵌套求值（{@code require} 另一页）时
     * 每段脚本也各回各的规则。
     *
     * <p>规则对象本身也不走 JS 全局（脚本能拿到它就成了第二条写路径），只回传这份 JSON 副本。
     */
    private static final java.util.Map<String, ArticleListRule> LIVE_RULES =
            new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * 规则标题 → 进程里活着的那条规则对象（最近一次下发过的）。
     *
     * <p>给 {@code getItem/setItem/clearItem} 兜底用：合集类规则（轻合集把子规则拼出来的那种，
     * 例如「故事会♢」）只活在内存里，从来不在小程序落库清单里，
     * {@code HikerHost.rules().jsonByTitle(标题)} 永远查不到它，
     * 于是它的 preRule 写 {@code setItem('fontsize', ...)} 被静默丢掉、{@code getItem} 永远拿默认值。
     * 本体这条规则的 storage 就挂在规则对象上，这里按标题找回同一个对象，算是等价实现。
     */
    private static final java.util.Map<String, ArticleListRule> LIVE_RULE_BY_TITLE =
            new java.util.concurrent.ConcurrentHashMap<>();

    /** 规则对象「属性名 → setter」，一条规则只反射一次（每次求值都反射 40 个方法太贵）。 */
    private static final java.util.Map<String, Method> RULE_SETTERS = new java.util.concurrent.ConcurrentHashMap<>();
    private static volatile boolean RULE_SETTERS_READY;

    private static void ensureRuleSetters() {
        if (RULE_SETTERS_READY) return;
        synchronized (JSEngine.class) {
            if (RULE_SETTERS_READY) return;
            for (Method method : ArticleListRule.class.getMethods()) {
                String name = method.getName();
                if (!name.startsWith("set") || name.length() <= 3) continue;
                if (method.getParameterTypes().length != 1) continue;
                String prop = name.substring(3);
                if (prop.isEmpty()) continue;
                String field = Character.toLowerCase(prop.charAt(0)) + prop.substring(1);
                RULE_SETTERS.put(field, method);
            }
            RULE_SETTERS_READY = true;
        }
    }

    /**
     * 把脚本改写过的 {@code MY_RULE} 交回宿主规则对象（8.83：MY_RULE 就是那条规则本身）。
     *
     * <p>比对口径：以本次下发的那份 JSON 为基准，逐字段比 JSON 文本，只写回**真改过**的字段。
     * 这样脚本里常见的 {@code Object.assign({}, MY_RULE)}／{@code MY_RULE.pageList = …} 都成立，
     * 而「只是读了一遍」的字段不会被无意义地重写（写回会覆盖宿主上更完整的对象，例如 pageList 里的对象）。
     * 基准里没有、跑完也不见了的字段（脚本 {@code delete MY_RULE.xxx}）按清空处理。
     */
    private void syncMyRule(Scriptable scope) {
        if (scope == null) return;
        ArticleListRule rule = null;
        try {
            Object idObj = ScriptableObject.getProperty(scope, "__MYRULE_ID");
            String id = idObj == null || idObj == Undefined.instance ? "" : Context.toString(idObj);
            if (id.isEmpty()) return;
            rule = LIVE_RULES.remove(id);
            if (rule == null) return;
            Object obj = ScriptableObject.getProperty(scope, "__MYRULE_OBJ");
            Object seedObj = ScriptableObject.getProperty(scope, "__MYRULE_SEED");
            if (!(obj instanceof Scriptable)) return;
            String seedJson = String.valueOf(Context.toString(seedObj));
            String nowJson = stringifyScriptable(scope, obj);
            if (TextUtils.isEmpty(nowJson)) return;
            JSONObject seed = JSON.parseObject(seedJson);
            if (seed == null) {
                // 基准取不出来就不能回写：没有基准时每个字段都会被当成「改过」，
                // 整对象覆盖一遍反而会把宿主上更完整的对象（pageList/params）写坏。
                HikerLog.w("MY_RULE 回写跳过（基准解析失败） rule=%s", rule.getTitle());
                return;
            }
            JSONObject now = JSON.parseObject(nowJson);
            if (now == null) return;
            ensureRuleSetters();
            int changed = 0;
            String changedKeys = "";
            for (java.util.Map.Entry<String, Object> entry : now.entrySet()) {
                String key = entry.getKey();
                Object value = entry.getValue();
                String nowText = JSON.toJSONString(value);
                Object old = seed.get(key);
                String oldText = old == null ? null : JSON.toJSONString(old);
                if (nowText.equals(oldText)) continue;
                if (applyRuleField(rule, key, value)) {
                    changed++;
                    changedKeys = changedKeys + key + " ";
                }
            }
            for (String key : seed.keySet()) {
                if (now.containsKey(key)) continue;
                if (applyRuleField(rule, key, null)) {
                    changed++;
                    changedKeys = changedKeys + "-" + key + " ";
                }
            }
            if (changed > 0) {
                HikerLog.d("MY_RULE 回写 rule=%s 字段=%d %s url=%s", rule.getTitle(), changed,
                        changedKeys.trim(), rule.getUrl());
            }
        } catch (Throwable e) {
            // 回写失败不能牵连这一页：脚本自己的读写已经在它那次求值里生效过了。
            HikerLog.w("MY_RULE 回写失败 rule=%s err=%s", rule == null ? "" : rule.getTitle(), e.toString());
        }
    }

    /** 单个字段写回：只认宿主规则上真实存在的 setter，认不出的字段留在脚本那份对象里不管。 */
    private boolean applyRuleField(ArticleListRule rule, String key, Object value) {
        if (key == null) return false;
        if ("title".equals(key) && isPageModuleRule(rule)) {
            // 页面模块规则的 title 不回写。本体里 MY_RULE 是脚本侧那份对象，不会覆盖 Java 规则；
            // 而 title 决定下一次求值的 MY_TICKET —— 也就是 putMyVar/getMyVar 的存储作用域。
            // 合集类规则（藏书阁）的页面脚本会把 MY_RULE.title 改成子站（故事会♢）：
            // 一旦写回，下一轮本页脚本里的 getMyVar('myCollection') 就去子站名下去找，
            // 拿到空串 → require("hiker://page/dataLoad?rule=") 规则名是空 → 解析失败弹窗。
            // 页面自己的 title 由脚本在每次求值里从 MY_PARAMS.RULE 重新赋值，不靠这条回写。
            HikerLog.d("title 不回写（页面模块规则）title=%s url=%s", String.valueOf(value), rule.getUrl());
            return false;
        }
        Method setter = RULE_SETTERS.get(key);
        if (setter == null) return false;
        try {
            Class<?> type = setter.getParameterTypes()[0];
            if (value == null) {
                // 脚本 delete 掉一个字段：只有字符串字段能表达「清空」，数字/列表维持原值。
                if (type == String.class) setter.invoke(rule, (Object) null);
                else return false;
                return true;
            }
            if (type == String.class) {
                Object text = value instanceof String ? value : JSON.toJSONString(value);
                String text2 = String.valueOf(text);
                if ("url".equals(key)) text2 = urlKeepingLinkOptions(rule.getUrl(), text2);
                setter.invoke(rule, text2);
            } else if (type == int.class || type == Integer.class) {
                if (!(value instanceof Number)) return false;
                setter.invoke(rule, ((Number) value).intValue());
            } else if (type == long.class || type == Long.class) {
                if (!(value instanceof Number)) return false;
                setter.invoke(rule, ((Number) value).longValue());
            } else if (java.util.List.class.isAssignableFrom(type)) {
                setter.invoke(rule, JSON.parseArray(JSON.toJSONString(value), ArticleListPageRule.class));
            } else {
                return false;
            }
            return true;
        } catch (Throwable e) {
            HikerLog.w("MY_RULE 回写字段失败 key=%s err=%s", key, e.toString());
            return false;
        }
    }

    /**
     * 这条规则是不是「跑一个页面模块」而不是「抓一个网页」。
     *
     * <p>判据只看规则地址：{@code hiker://page/xxx} 这类模块（合集派生页、dataLoad/frameLoad）
     * 的 title 是模块身份、是 {@code putMyVar/getMyVar} 的作用域键；真网页规则
     * （http/https）的 title 是页面自己声明的展示名，写回没有副作用，保持原样。
     */
    private static boolean isPageModuleRule(ArticleListRule rule) {
        String url = rule == null || rule.getUrl() == null ? "" : rule.getUrl().trim();
        if (url.isEmpty()) return false;
        int scheme = url.indexOf("://");
        if (scheme <= 0) return false;
        return !url.regionMatches(true, 0, "http", 0, 4);
    }

    /**
     * url 回写时把「怎么抓这一页」一起带上：{@code ;GET;UTF-8;{User-Agent@…}} 这一段是请求方式/编码/头表，
     * 不是地址内容。页面脚本换地址（合集类规则每层都换）只给纯地址，后缀就丢了 ——
     * 日志实证：同一张 list.php，带后缀 84872 字节，不带后缀只有 6871 字节（站点按 UA 回不同内容）。
     * 本体里这份后缀属于「入口链接」，由页面规则在用 paramHandle 手工继承，宿主不补就只能靠规则自觉。
     */
    private static String urlKeepingLinkOptions(String currentUrl, String newUrl) {
        if (TextUtils.isEmpty(newUrl) || TextUtils.isEmpty(currentUrl)) return newUrl;
        try {
            com.fongmi.hiker.utils.LinkOptions cur = com.fongmi.hiker.utils.LinkOptions.parse(currentUrl);
            if (!cur.hasOptions || TextUtils.isEmpty(cur.tail)) return newUrl;
            com.fongmi.hiker.utils.LinkOptions next = com.fongmi.hiker.utils.LinkOptions.parse(newUrl);
            if (next.hasOptions) return newUrl;
            String lower = newUrl.toLowerCase();
            if (!lower.startsWith("http://") && !lower.startsWith("https://")) return newUrl;
            if (newUrl.indexOf(';') >= 0) return newUrl;   // 地址自带分号，别硬拼
            // 什么时候才继承：后缀里有规则显式声明的头表（{User-Agent@…} 这类「怎么抓」），
            // 或者新旧地址同一个 host。跨站又没头表的后缀可能属于别的接口，硬拼会带错 UA/编码。
            boolean declared = cur.tail.indexOf('{') >= 0;
            if (!declared && !sameHost(currentUrl, newUrl)) {
                HikerLog.d("url 回写不继承后缀（跨站且无头表）tail=%s new=%s", cur.tail, newUrl);
                return newUrl;
            }
            HikerLog.d("url 回写继承链接后缀 声明头表=%b tail=%s", declared, cur.tail);
            return newUrl + cur.tail;
        } catch (Throwable e) {
            return newUrl;
        }
    }

    /** 两个地址是不是同一个 host（协议与端口不比：站点常在 http/https、默认端口之间换）。 */
    private static boolean sameHost(String a, String b) {
        try {
            java.net.URI one = java.net.URI.create(a.trim());
            java.net.URI two = java.net.URI.create(b.trim());
            String h1 = one.getHost();
            String h2 = two.getHost();
            return h1 != null && h2 != null && h1.equalsIgnoreCase(h2);
        } catch (Throwable e) {
            return false;
        }
    }

    /** 用引擎自己的 JSON.stringify 取脚本那份对象的文本（规则对象可能是 NativeObject/NativeArray 组合）。 */
    private static String stringifyScriptable(Scriptable scope, Object obj) {
        Context cx = Context.getCurrentContext();
        if (cx == null) return "";
        Object text = NativeJSON.stringify(cx, scope, obj, null, null);
        if (text == null || text == Undefined.instance) return "";
        return Context.toString(text);
    }

    /**
     * 8.83 的 {@code MY_RULE} 是宿主里那条规则对象本身（活对象），不是副本：
     * 规则用 {@code MY_RULE.url = …}／{@code Object.assign(MY_RULE, …)} 改写它之后，
     * 宿主紧接着读 {@code rule.getUrl()/getFind_rule()} 拿到的是**改后的值**——
     * 藏书阁的 frameLoad 就是靠这一点把「这一期」换成「这一类的文章列表」，
     * 故事会的分类 chip 用 {@code Object.assign(MY_RULE, {title,url,pages,pageList})} 换一页。
     *
     * <p>宿主以前发的是 {@code JSON.parse(my_rule)} 的副本，脚本写进去的值脚本自己能读、
     * 宿主读不到，于是点完 chip 重算本页拿到的还是旧地址：页面纹丝不动，看着就是「点了没反应」。
     * 这里按本体的语义补一条回写通道：脚本跑完之后把 {@code MY_RULE} 的最终 JSON 交回 Java
     * （{@link #syncMyRule}），逐字段比对最初下发的那份副本，只把**真改过的字段**写回同一个规则对象。
     * 用「跑完回写」而不是「字段级代理」，是因为规则对 MY_RULE 用的是整对象操作
     * （{@code Object.assign}／{@code delete}／{@code JSON.stringify}），只有真对象才全部成立。
     */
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
        String ruleJson = Utils.escapeJavaScriptString(JSON.toJSONString(rule, JSONPreFilter.getSimpleFilter()));
        // 回写只在 ArticleListRule 上做：视频侧（MovieRule）的 MY_RULE 保持原样，
        // 那里没有「改写规则再重算本页」的写法，多一条通道只会多一处回归面。
        String liveBind = "";
        if (rule instanceof ArticleListRule) {
            // 交回 Java 的两样东西：最初下发的那份 JSON（比对基准）与脚本跑完时的 MY_RULE 本体。
            // 规则对象本身不走 JS 全局（脚本能改它就成了第二条写路径），由紧跟着的那次求值带着。
            String liveId = java.util.UUID.randomUUID().toString();
            if (LIVE_RULES.size() > 64) LIVE_RULES.clear();   // 漏登记的兜底，不让它无限长
            LIVE_RULES.put(liveId, (ArticleListRule) rule);
            if (StringUtil.isNotEmpty(ruleTitle)) {
                if (LIVE_RULE_BY_TITLE.size() > 128) LIVE_RULE_BY_TITLE.clear();
                LIVE_RULE_BY_TITLE.put(ruleTitle, (ArticleListRule) rule);
            }
            liveBind = "var __MYRULE_ID = '" + liveId + "';\n"
                    + "var __MYRULE_SEED = '" + ruleJson + "';\n"
                    + "var __MYRULE_OBJ = MY_RULE;\n";
        }
        return "const my_rule = '" + ruleJson
                + "';\n const MY_RULE = JSON.parse(my_rule);\n "
                + liveBind +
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
            return varText(val);
        }
        String name = (String) res;
        String key = PAGE_VAR_PREFIX + name;
        if (varMap.containsKey(key)) {
            // 变量常是整页 HTML（规则把列表源码存进变量），原文落日志就是几万字、几十段：
            // 只留开头和总长度，既能看出是谁读的、也能看出值有多大。
            HikerLog.d("getVar: %s===%s", name, briefVar(varMap.get(key)));
            return varMap.get(key);
        }
        return varText(val);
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
        if (res instanceof String) {
            putVar2(res, oo2);
            return;
        }
        if (!(res instanceof JSONObject)) {
            return;
        }
        JSONObject map = (JSONObject) res;
        String key = map.getString("key");
        if (StringUtil.isEmpty(key)) return;
        varMap.put(PAGE_VAR_PREFIX + key, map.getString("value"));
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
        varMap.remove(PAGE_VAR_PREFIX + str);
    }

    @JSAnnotation
    public void putVar2(@Parameter("o1") Object o1, @Parameter("o2") Object o2) {
        Object oo1 = argsNativeObjectAdjust(o1);
        Object oo2 = argsNativeObjectAdjust(o2);
        if (!(oo1 instanceof String)) {
            return;
        }
        String str = (String) oo1;
        if (StringUtil.isEmpty(str)) {
            return;
        }
        String code = varText(oo2);
        // 变量被谁改掉要留痕：规则脚本常拿 putMyVar 当页面状态（分类 id、页码），
        // 出问题时只看到「点了分类内容没变」，无法判断是自己点错了还是别处又把它写回去了。
        // 只在值真的变化时记一条，不刷屏。
        String previous = varMap.put(PAGE_VAR_PREFIX + str, code);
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
            // 手册：分类结果对象可以带 class / filters（本体首页就是按它们出顶部标签与筛选条的）。
            // 以前这里只取 data，两个键被丢掉，宿主只能从 chip 行倒推，倒推结果和规则给的那份对不上。
            // 把整份对象留给宿主：有声明就用，没有才回退到倒推。
            JSONObject declared = (JSONObject) res;
            if (declared.containsKey("class") || declared.containsKey("filters")) {
                com.fongmi.hiker.engine.HikerEngine.setDeclaredHome(declared);
            }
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
    public void confirm(@Parameter("ev") Object o, @Parameter("ruleTitleKey") Object r) {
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
        // 确认框的两个回调是 js 字符串，点完必须带「这条规则」的上下文再跑一次
        // （本体 ArticleListIsland.confirm 就是 evalJS(getMyRule(rule)+js)）。
        // 不带规则上下文时 MY_TICKET 是空串、shim 又把 ruleTitleKey 强制成 MY_TICKET，
        // 回调里的 setItem('up…','1') 就写不进这条规则的私有存储：对话框每次重绘都再弹一次。
        // 规则名跟 payload 一起递给宿主，宿主点按钮时按它把上下文接回去。
        JSONObject payload = (JSONObject) obj;
        String ruleTitle = getRuleTitle(getString(r));
        if (StringUtil.isNotEmpty(ruleTitle)) payload.put("_ruleTitle", ruleTitle);
        String text = payload.toString();
        HikerLog.d("confirm %s", preview(text));
        ui.confirm(text);
    }

    public List<String> getMethodList() {
        return methodList;
    }

    @JSAnnotation(returnType = ReturnType.STRING)
    public String request(@Parameter("url") String url, @Parameter("options") Object options, @Parameter("ruleKey") Object ruleKey) {
        Object op = generateRequestOptions(options);
        return text(fetch(url, op, ruleKey));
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
        return text(fetch(url, generateHeadersOptions(options), ruleKey));
    }

    public String fetchOnlyHeaders(String url, Object options, Object ruleKey) {
        return text(fetch(url, generateOnlyHeadersOptions(options), ruleKey));
    }

    public String fetchWithHeadersInterceptor(String url, Object options, Object ruleKey, HttpHelper.HeadersInterceptor interceptor) {
        return text(fetch0(url, generateHeadersOptions(options), ruleKey, interceptor));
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
        // 本体 post(url) 不带 options 时也会生成 POST 选项（generatePostOps(null) → method=POST），
        // 以前宿主这里留空，post 退化成 GET，站点只接受 POST 时直接拿不到数据。
        Map<String, Object> op = HttpHelper.generatePostOps(
                options == null ? null : (Map<String, Object>) options);
        if (request) {
            return text(fetch(url, generateRequestOptions(op), ruleKey));
        }
        return text(fetch(url, op, ruleKey));
    }

    /**
     * 手册 $.fetch：本体对 {@code options.inputStream == true} 时返回 InputStream，
     * 因此这个入口的返回类型是 Object（字符串仍是字符串）。
     * 本体 JS 包装层对 STRING 类型做了 {@code retStr instanceof java.io.InputStream} 的特判，
     * 否则流会被 {@code retStr + ''} 变成 "[object …]"——这里同样在 getFunctionStr 里补上。
     */
    @JSAnnotation(returnType = ReturnType.STRING)
    public Object fetch(@Parameter("url") String url, @Parameter("options") Object options, @Parameter("ruleKey") Object ruleKey) {
        return fetch0(url, options, ruleKey, null);
    }

    /** 文本口径：拿不到字符串（例如 inputStream 出来的流）就是空串，给 fetchWith* / post 系列用。 */
    private static String text(Object result) {
        return result instanceof String ? (String) result : "";
    }

    private Object fetch0(@Parameter("url") String url, @Parameter("options") Object options,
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
            Object result = HttpHelper.fetchObject(target, op, headers -> {
                storeCookie(target, headers);
                return headersInterceptor == null || headersInterceptor.intercept(headers);
            }, (path, toHex, inputStream) -> {
                Object rule = argsNativeObjectAdjust(ruleKey);
                return fetchByHiker(path, rule, toHex, inputStream);
            });
            // 失败（空串）不缓存：让规则自己的兜底请求有机会真去抓一次。
            // 流（inputStream）不缓存：流是一次性的，复用给第二次调用只会读到已消费的空内容。
            if (reuseKey != null && result instanceof String && !StringUtil.isEmpty((String) result)) {
                sourceReuse.put(reuseKey, (String) result);
            }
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
            String result = text(fetch(url, op, ruleKey));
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
                            paramCheck.append("param").append(i).append(" = __hkTicket();\n");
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
                        // 与本体一致：paramN = paramN != null ? paramN : defaultInt。
                        // 用 `||` 会把规则显式传的 0 顶成默认值（readFile/saveFile 的 mode=0 就是明文语义），
                        // 那样规则写 mode:0 等于没写。
                        paramCheck.append("param").append(i).append(" = param").append(i)
                                .append(" != null ? param").append(i).append(" : ").append(defaultInt).append(";\n");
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
            // 与本体一致的例外：fetch(url,{inputStream:true}) 交回来的是 InputStream，
            // 必须原样交给脚本（否则 retStr + '' 会把它变成 "[object …]"）。
            functionStr = String.format(
                    " function %s(%s){\n" +
                            paramCheck.toString() +
                            "    var retStr = method_%s.invoke(javaContext%s);\n" +
                            "    try {\n" +
                            "       if(retStr instanceof java.io.InputStream) return retStr;\n" +
                            "    } catch(e){}\n" +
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
     * 其它 hiker://files / assets / 本地文件取文件内容，http 地址直接抓取源码。
     *
     * <p>取到代码之后按本体的模块语义执行（{@link #loadModule}：函数作用域 + 同一次脚本内缓存 +
     * {@code $.exports} 借出归还），不是把模块体直接 eval 进当前作用域 —— 后者会让模块顶层的
     * {@code const} 声明在同一个作用域里出现两次，第二次 require 直接抛「重新声明了常量」。
     */
    @JSAnnotation(returnType = ReturnType.OBJECT)
    public Object require(@Parameter("c") Object c, @Parameter("options") Object options,
                          @Parameter("ruleTitleKey") Object r, @Parameter("evalKey") Object obj) throws Exception {
        String url = getString(c);
        HikerLog.d("require url=%s rule=%s", url, getString(r));
        if (StringUtil.isEmpty(url)) throw new Exception("require 地址为空");
        String code;
        boolean pageRequire = url.startsWith("hiker://page/") || url.indexOf("://") < 0;
        // 本体的缓存键是 require.resolve 之后的绝对地址：裸名一律解析成 hiker://page/名字，
        // 所以 $.require('hxc') 与 $.require('hiker://page/hxc') 是同一个模块、同一份缓存。
        String moduleId = url.indexOf("://") < 0 ? "hiker://page/" + url : url;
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
            code = HttpHelper.fetch(url, op, null, (path, toHex, stream) -> false);
        } else if (url.indexOf("://") < 0) {
            // 手册「$.require」：支持不写 hiker://page/，直接传子页面名称。
            // 规则里大量写成 $.require("gz70").home()，按地址处理会直接抛「地址不支持」，
            // 异常被规则的 try/catch 吞掉，页面就只剩「正在加载」。
            code = pageRuleSoft(getRuleTitle(getString(r)), "hiker://page/" + url);
        } else {
            throw new Exception("require 地址不支持：" + url);
        }
        if (StringUtil.isEmpty(code) && url.indexOf("://") < 0 && url.indexOf('?') < 0 && url.indexOf('#') < 0) {
            // 手册「全局模块引用」：{@code require('a')} 与 {@code requirejs('a')} 等价，加载
            // libs/a.js（「一次加载全局生效」）。所以裸名要先按子页面找，找不到再按全局模块找。
            // 日志实证：𝐉𝐌𝐂𝐨𝐦𝐢𝐜 的 csdown/deimg 里写着 {@code require('crypto')}，
            // 宿主只认子页面 → 空串 → 解密脚本拿不到 crypto，漫画图就只能是白框。
            // 只在这个名字真的有 libs 文件时才接管：没有文件仍旧走「没有这页」返回空串（本体语义不变）。
            String lib = "hiker://files/libs/" + (url.endsWith(".js") ? url : url + ".js");
            Object fetched = fetchByHiker(lib, null, false);
            String libCode = fetched instanceof String ? (String) fetched : "";
            if (StringUtil.isNotEmpty(libCode)) {
                HikerLog.d("require 子页面未命中，按全局模块加载 %s", lib);
                if (libCode.startsWith("js:")) libCode = libCode.substring(3);
                return loadModule(obj, lib, libCode);
            }
            HikerLog.w("require 子页面与全局模块都没有：%s（libs 里无同名文件）", url);
        }
        if (StringUtil.isEmpty(code)) {
            // 与本体一致：取不到就是空串，交给脚本按「没有这页」处理，宿主不抛也不塞 undefined。
            HikerLog.w("require 取不到页面内容，按空串返回 url=%s", url);
            return "";
        }
        if (code.startsWith("js:")) code = code.substring(3);
        return loadModule(obj, moduleId, code, moduleRuleTitle(moduleId));
    }

    /**
     * 子页面模块自己属于哪条规则：{@code hiker://page/xx?rule=T} 里的 T。
     *
     * <p>模块跑起来时，{@code getMyVar/putMyVar/getItem/…} 的 {@code ruleTitleKey} 一律被包装函数
     * 顶成「当前规则上下文」（{@code __hkTicket()}），默认就是**调用方那页**的规则名。
     * 于是一个「挂在 A 规则 pages 表里、被 B 规则的页面 require 过来」的模块会去读 B@变量，
     * 而不是 A@变量。日志实证（📙藏书阁的轻合集）：点开合集条目时，点击脚本 require 的是
     * {@code dataLoad?rule=📙藏书阁}，模块里的 {@code getMyVar('remoteUrl')} 却落在当前页规则
     * 「故事会♢」上 → 取到空 → md5('') 当模块名 → 列表为空 → {@code RULE.pages} 抛 TypeError。
     * 本体里子页面模块带的是它自己那条规则的环境，这里把 {@code ?rule=} 取出来单独压栈。
     */
    private static String moduleRuleTitle(String moduleId) {
        if (moduleId == null || !moduleId.startsWith("hiker://page/")) return "";
        int at = moduleId.indexOf("?rule=");
        if (at < 0) return "";
        String title = moduleId.substring(at + "?rule=".length());
        int end = title.indexOf('&');
        if (end >= 0) title = title.substring(0, end);
        try {
            title = java.net.URLDecoder.decode(title, "UTF-8");
        } catch (Throwable ignored) {
        }
        return title == null ? "" : title;
    }

    /**
     * 本体 Hikerurl.js 里 {@code $require} 的模块语义（{@code Module.prototype.load}）。
     *
     * <p>它把模块体装进一个函数里执行，所以模块顶层写的 {@code const xxx = {…}} 只是这个函数的局部绑定，
     * 重复 require 也不会「重新声明了常量」；而我们以前是拿 JS 的 {@code eval} 直接在当前脚本作用域里跑
     * 模块体，同一段脚本里第二次 {@code $.require('hxc')}（规则大量写成
     * {@code eval($.require('hxc').rely($.require('hxc').aes))}）就会把 {@code const hxc}
     * 在同一作用域里声明两遍 —— 报错行正是模块第一行，规则解析失败只剩一个红框。
     *
     * <p>本体用 {@code new Function(...)}，我们改用「函数内的 eval」：作用域同样隔离，但还能拿到 eval
     * 的完成值。规则里有不少页面的写法是「最后一个表达式就是返回值」（结尾写 {@code {...}} 或
     * {@code (()=>{...})()}），它们不写 {@code $.exports}；用 {@code new Function} 跑会把完成值丢掉，
     * 这些页面就返回一个空对象（实测表现为「某条规则所有分类都没数据」）。
     *
     * <p>同时照搬 {@code Module._cache}：同一次脚本执行里同一个 id 只跑一次模块体，导出同一份对象
     * （本体 {@code require.resolve} 把裸名解析成 {@code hiker://page/名字}，那一份地址就是缓存键）。
     * 缓存挂在脚本作用域上，脚本换个 scope（宿主每次 runScript/evalJS 都是新 scope）就是新的一份，
     * 与本体「缓存活在今回这个 JS 作用域里」一致。
     *
     * <p>导出规则也照本体：执行前把 {@code $.exports} 指向本模块的 exports，执行后若模块写了
     * {@code $.exports} 就认它，然后把 {@code $.exports} 还回去（不能把调用方的 {@code $.exports} 冲掉）。
     * 老规则没写 {@code $.exports} 时，退回取函数完成值——比本体宽松一点，不改变已有规则的用法。
     */
    private Object loadModule(Object evalObj, String id, String code) throws Exception {
        return loadModule(evalObj, id, code, "");
    }

    private Object loadModule(Object evalObj, String id, String code, String moduleRule) throws Exception {
        String ticket = StringUtil.isEmpty(moduleRule) ? "" : Utils.escapeJavaScriptString(moduleRule);
        boolean scoped = !ticket.isEmpty();
        String wrapper = "(function(){"
                + "var __key=" + JSON.toJSONString(id == null ? "" : id) + ";"
                // 模块自己的规则名（{@code ?rule=T}）。模块体「属于 T」这件事必须在求值期间压进
                // __hkTicketStack：宿主函数表的 ruleTitleKey 一律取 __hkTicket()，
                // 导出函数被调用时也在栈里，所以 getMyVar/getItem 落在这条规则上（本体的模块语义）。
                + (scoped ? "var __ticket='" + ticket + "';" : "")
                + "var __cache=(typeof _hikerModules==='undefined')?(_hikerModules={}):_hikerModules;"
                + "if(Object.prototype.hasOwnProperty.call(__cache,__key))return __cache[__key];"
                + "var __m={exports:{}};"
                + "var __ref=$.exports;"
                + "var __own=__m.exports;"
                + "$.exports=__own;"
                + "var __ret;"
                + "try{"
                + (scoped ? "__hkTicketStack.push(__ticket);" : "")
                // 模块体装进函数作用域执行（本体用 new Function），但用「函数内的 eval」跑，
                // 这样既能拿到 eval 的完成值（规则里有大量「最后一个表达式就是返回值」的写法，
                // 它们不写 $.exports，丢了完成值就是拿到一个空对象），又不会把模块顶层的
                // const/var 泄漏到本页脚本作用域去撞「重新声明了常量」。
                + "var __run=function(module,exports,__filename){"
                + "return eval(" + JSON.toJSONString(code) + ");"
                + "};"
                + "__ret=__run.call(__own,__m,__own,__key);"
                + "if($.exports!==__own&&__m.exports===__own)__m.exports=$.exports;"
                + "}finally{$.exports=__ref;" + (scoped ? "__hkTicketStack.pop();" : "") + "}"
                + "var __out=__m.exports;"
                // 「完成值就是返回值」只在模块**一个导出都没写**时成立：模块若写了
                //  {@code $.exports.X = ...}（探色、含羞草这类都这么写），最后一条语句是个赋值表达式，
                //  它的完成值就是被赋的那个值（一个函数/数组）。以前不看导出就把它顶掉，
                //  {@code $.require("Cate")} 拿到的是函数本身，规则接着写的是 {@code .Cate(...)}，
                //  于是整页脚本在那一行抛 TypeError（日志：在对象 function Cate(list, n, d, col) 中找不到函数 Cate），
                //  首页直接 0 条 → 所有分类无数据、海阔视图「规则脚本没有给出页面内容」。
                + "if(__out===__own&&!Object.keys(__own).length&&__ret!==undefined&&__ret!==null)__out=__ret;"
                // 导出函数（{@code $.exports = function(){…}} 这类模块的主体）被调用时也在栈上：
                // 包装一层，调用期间压入本模块的规则名，模块里的 getMyVar/getItem 才落在这条规则上。
                + (scoped ? "__out=__hkWrapTicket(__out,__ticket);" : "")
                + "__cache[__key]=__out;"
                + "return __out;"
                + "})()";
        try {
            Object out = evalWithEvalFunction(evalObj, wrapper);
            HikerLog.d("require 模块载入 url=%s 类型=%s", id,
                    out == null ? "none" : out.getClass().getSimpleName());
            return out;
        } catch (Exception e) {
            HikerLog.w("require 模块执行失败 url=%s err=%s", id, describeError(e));
            throw e;
        }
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
        return fetchByHiker(url, rule, toHex, false);
    }

    /**
     * 本体 {@code fetchByHiker(url, rule, toHex, inputStream)}：
     * 本地文件在 {@code inputStream} 时先返回 FileInputStream（顺序也是先流、后 hex、最后文本），
     * hiker://page 与 assets 依然给字符串（本体同样忽略 stream 旗标）。
     */
    private Object fetchByHiker(String url, Object rule, boolean toHex, boolean inputStream) {
        if (url.startsWith("hiker://page/")) {
            // 对应 hiker PageParser.parsePageRule：页面规则以 JSON 返回（{rule, name, path, col_type}），
            // 规则里普遍写 JSON.parse(fetch('hiker://page/xx')).rule，返回裸代码会直接抛 JSON 解析错误。
            return pageRuleJson(rule, url.substring("hiker://page/".length()));
        }
        if (url.startsWith("hiker://files/") || url.startsWith("file://")) {
            String filePath = getFilePath(url);
            File file = new File(filePath);
            if (!file.exists()) {
                // 规则普遍先 fetch 模块文件再 eval，文件不存在时只能拿到空串，看上去就是「页面没数据」。
                // 打印解析后的真实路径，才能区分「没下载」和「下到别的地方」。
                HikerLog.w("fetch 本地文件不存在 url=%s path=%s", url, filePath);
                return "";
            }
            if (inputStream) return FileUtil.fileToInputStream(filePath);
            if (toHex) return StringUtil.bytesToHexString(HikerFiles.bytesOf(filePath));
            // 与本体 fetchByHiker 一致：走 fileToString(file, null, true)，即「公开读」，
            // 私有目录（rules/files）里的文件对 fetch 也不可见，非 .js/.json 走编码探测。
            String text = fileToString(file, null, true);
            if (StringUtil.isEmpty(text) && file.length() > 0) {
                HikerLog.w("fetch 本地文件读成空串 path=%s size=%d（文件落在私有区或被当成二进制）",
                        filePath, file.length());
            }
            return text;
        }
        if (url.startsWith("hiker://assets/")) return HikerEnv.assetString(url.substring("hiker://assets/".length()));
        // hiker://empty 等私有协议由 JS 侧自行处理；这里返回 false 让 fetch 正常发请求
        return false;
    }

    public static String getFilePath(String filePath) {
        return HikerFiles.path(filePath);
    }

    /**
     * hiker 的「私有文件根」：本体是 {@code rootDir/rules/files/}（JSEngine.getFilesDir），
     * 对应到本宿主的虚拟路径就是 {@code hiker://files/rules/files/}。
     *
     * <p>这里以前错接成公开根 {@code HikerEnv.filesRoot()} 本身，于是 stringToFile / fileToString
     * 里那条「私有目录不许公开读写」的守卫把整片 {@code hiker://files} 都判成私有区：
     * 任何 {@code writeFile('hiker://files/…')} 都被静默丢弃（不落盘、不打日志），
     * 规则「存模块/缓存」写了等于没写，随后 require/fetch 读回空串，页面就没数据。
     * 本体能把公开区和私有区分开，靠的正是私有根是 {@code files} 下的 {@code rules/files} 子目录。
     */
    public static String getFilesDir() {
        return new File(HikerEnv.filesRoot(), "rules" + File.separator + "files").getAbsolutePath() + File.separator;
    }

    /** JS 插件根：本体 {@code rootDir/rules/js/}，本宿主 {@code hiker://files/rules/js/}。 */
    public static String getJsDir() {
        return new File(HikerEnv.filesRoot(), "rules" + File.separator + "js").getAbsolutePath() + File.separator;
    }

    /**
     * 与本体 inJsDir 一致：只拦插件目录里「带扩展名」或 {@code global} 开头的文件，
     * 不是把插件目录里所有文件都当禁写——本体允许规则写无扩展名的临时文件进去。
     */
    public static boolean inJsDir(String path) {
        if (path == null || !path.contains(getJsDir())) return false;
        String name = com.fongmi.hiker.utils.FileUtil.getName(new File(path).getName());
        return name.contains(".") || name.startsWith("global");
    }

    /**
     * 规则私有文件（saveFile/readFile/fileExist/deleteFile 的短名写法）的真实落点。
     *
     * <p>私有根修正到 {@code rules/files} 之前，这些文件落在公开根的 {@code <filesRoot>/<标题>/} 下；
     * 读取时若新位置没有、老位置有，就地把老文件搬到新位置，既保住规则已存的登录态/令牌，
     * 也不留下两条并存的路径。
     */
    private File privateFile(String rule, String name) {
        File target = new File(getFilesDir() + rule + File.separator + name);
        File legacy = new File(HikerEnv.filesRoot(), rule + File.separator + name);
        // 只在「老位置确实是规则私有文件区」时才搬：老位置若落在公开的 rules/（插件/公开数据）下，
        // 说明那是别的规则公开写的东西，不能抢过来当自己的私有文件。
        String publicRules = new File(HikerEnv.filesRoot(), "rules").getAbsolutePath() + File.separator;
        if (!target.exists() && legacy.isFile() && !legacy.getAbsolutePath().startsWith(publicRules)) {
            File parent = target.getParentFile();
            try {
                if (parent != null && !parent.exists() && !parent.mkdirs()) return target;
                if (!legacy.renameTo(target)) {
                    HikerLog.w("私有文件迁移失败 %s -> %s", legacy.getAbsolutePath(), target.getAbsolutePath());
                }
            } catch (Throwable e) {
                HikerLog.w("私有文件迁移异常 %s", e.toString());
            }
        }
        return target;
    }

    /** 本体 getIntValue(obj)：缺省 1；{@code mode} 入参语义就是「1=AES、0=明文」。 */
    private boolean modeEncrypt(Object mode) {
        Object value = argsNativeObjectAdjust(mode);
        int result = 1;
        if (value instanceof Number) {
            result = ((Number) value).intValue();
        } else if (value instanceof String) {
            try {
                result = Integer.parseInt(((String) value).trim());
            } catch (Throwable ignored) {
                result = 1;
            }
        }
        return result == 1;
    }

    private String getString(Object input) {
        Object res = argsNativeObjectAdjust(input);
        if (res instanceof String) {
            return (String) res;
        }
        return null;
    }

    /**
     * 8.83 {@code plugin.js} 的 {@code toJsonStr(obj)}：JS 值 → 文本的唯一口径。
     *
     * <p>本体的 {@code putVar/putMyVar/setItem/setPublicItem} 都在 plugin.js 里被这层包过：
     * <pre>
     * function toJsonStr(obj){ if (obj == null) { obj = ''; }
     *   if ($.type(obj) !== "string") { obj = JSON.stringify(obj); } return obj; }
     * </pre>
     * 宿主没有注入 plugin.js（规则调用的名字在宿主侧同名直连原生），所以这层语义必须在这里实现，
     * 否则走的是原生那条路：{@code JSON.toJSONString(Double 0.0)} → {@code "0.0"}。
     * 后果已经现过形：规则 {@code putMyVar("线路", 0)} 存成 {@code "0.0"}，紧接的
     * {@code lists[getMyVar("线路")]} 取到 undefined，再 {@code .map} 就报
     * 「无法调用 undefined 的方法 map」，整段选集渲染直接死掉（日志里 {@code putVar change … 0.0}）。
     *
     * <p>口径：{@code null/undefined → ""}；字符串原样；其余按 JS {@code JSON.stringify} 写
     * （整数值不带 {@code .0}，对象/数组按 JSON）。
     */
    private String varText(Object value) {
        Object raw = argsNativeObjectAdjust(value);
        if (raw == null || Undefined.isUndefined(raw)) return "";
        if (raw instanceof String) return (String) raw;
        return HttpHelper.jsonText(raw);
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
        return getMyVarValue(rule + "@" + res, defaultVal);
    }

    @JSAnnotation
    public void putMyVar(@Parameter("o") Object o, @Parameter("o2") Object o2, @Parameter("ruleTitleKey") Object r) {
        String rule = getRuleTitle(getString(r));
        Object res = argsNativeObjectAdjust(o);
        if (!(res instanceof String)) {
            return;
        }
        putMyVarValue(rule + "@" + res, o2);
    }

    @JSAnnotation
    public void clearMyVar(@Parameter("o") Object o, @Parameter("ruleTitleKey") Object r) {
        String rule = getRuleTitle(getString(r));
        Object res = argsNativeObjectAdjust(o);
        if (!(res instanceof String)) {
            return;
        }
        varMap.remove(MY_VAR_PREFIX + rule + "@" + res);
    }

    /** 小程序变量的读：与 {@link #getVar} 同语义，只换键前缀；没有就返回调用方给的默认值。 */
    private String getMyVarValue(String name, Object defaultValue) {
        Object val = defaultValue;
        if (val == null || isUndefined(val)) val = "";
        String key = MY_VAR_PREFIX + name;
        if (varMap.containsKey(key)) {
            HikerLog.d("getMyVar: %s===%s", name, briefVar(varMap.get(key)));
            return varMap.get(key);
        }
        return varText(val);
    }

    /** 小程序变量的写：与 {@link #putVar2} 同语义，只换键前缀；值变了才留一条变更日志。 */
    private void putMyVarValue(String name, Object value) {
        if (StringUtil.isEmpty(name)) return;
        String code = varText(argsNativeObjectAdjust(value));
        String key = MY_VAR_PREFIX + name;
        String previous = varMap.put(key, code);
        if (!code.equals(previous)) {
            HikerLog.d("putMyVar change %s: %s -> %s", name,
                    previous == null ? "(未设置)" : briefVar(previous), briefVar(code));
        }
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
                return privateFile(rule, path).exists() ? "true" : "false";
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
                text(fetch(url, options, ruleKey1))));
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
    public void writeFile(@Parameter("filePath") String filePath, @Parameter("content") String content,
                          @Parameter(defaultInt = 1, value = "mode") Object mode) {
        // 本体 writeFile(filePath, content, mode)：公开写，mode 只在有规则私有根时才有意义，
        // 这里照本体把 mode 传下去（公开写那段不读它），保证签名与入参位次完全一致。
        stringToFile(content, getFilePath(filePath), null, modeEncrypt(mode));
    }

    @JSAnnotation(returnType = ReturnType.STRING)
    public String getPath(@Parameter("filePath") String filePath) {
        return "file://" + getFilePath(filePath);
    }

    @JSAnnotation
    public void saveFile(@Parameter("filePath") String filePath, @Parameter("content") String content,
                         @Parameter(defaultInt = 1, value = "mode") Object mode,
                         @Parameter("ruleTitleKey") Object r) {
        String rule = getRuleTitle(getString(r));
        boolean encrypt = modeEncrypt(mode);
        if (filePath.startsWith("hiker://files/")) {
            stringToFile(content, getFilePath(filePath), null, encrypt);
            return;
        }
        String[] split = filePath.split(File.separator);
        filePath = split[split.length - 1];
        stringToFile(content, privateFile(rule, filePath).getAbsolutePath(), rule, encrypt);
    }

    @JSAnnotation(returnType = ReturnType.STRING)
    public String readFile(@Parameter("filePath") String filePath,
                           @Parameter(defaultInt = 1, value = "mode") Object mode,
                           @Parameter("ruleTitleKey") Object r) {
        String rule = getRuleTitle(getString(r));
        boolean decrypt = modeEncrypt(mode);
        if (filePath.contains(File.separator)) {
            //公开读
            return fileToString(new File(getFilePath(filePath)), null, decrypt);
        }
        //私有读
        String[] split = filePath.split(File.separator);
        return fileToString(privateFile(rule, split[split.length - 1]), rule, decrypt);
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
        File file = privateFile(rule, split[split.length - 1]);
        if (file.exists()) {
            //noinspection ResultOfMethodCallIgnored
            file.delete();
        }
    }

    /**
     * 读文件，口径与本体 {@code fileToString(File, ruleTitle, decrypt)} 对齐：
     * 二进制类扩展名直接当不可读；有规则私有根时 {@code decrypt=false} 明文读、{@code true} 走 AES；
     * 公开读时私有根下的文件返回空串（私有区不可公开读）。
     */
    private String fileToString(File file, String rule, boolean decrypt) {
        if (file == null || !file.exists()) return "";
        String path = file.getAbsolutePath();
        if (path.endsWith(".zip") || path.endsWith(".db") || path.endsWith(".apk")
                || path.endsWith(".mp4") || path.endsWith(".png") || path.endsWith(".jpg")
                || path.contains(File.separator + "backup" + File.separator)) {
            return "";
        }
        if (StringUtil.isNotEmpty(rule)) {
            if (!decrypt) return getContentByCharsetDetect(path);
            String key = getItemNow("i--", "", rule);
            if (StringUtil.isNotEmpty(key)) {
                return aesDecode(key, FileUtil.fileToString(path));
            }
        } else if (path.contains(getFilesDir())) {
            return "";
        }
        return getContentByCharsetDetect(path);
    }

    /** 本体 getContentByCharsetDetect：脚本/JSON 按 UTF-8 直读，其它文本按编码探测读。 */
    private String getContentByCharsetDetect(String path) {
        if (path.endsWith(".js") || path.endsWith(".json")) return FileUtil.fileToString(path);
        return FileUtil.getContentByCharsetDetect(path);
    }

    /**
     * 写文件，口径与本体 {@code stringToFile(content, path, ruleTitle, encrypt)} 对齐：
     * 二进制类扩展名不写；有规则私有根时 {@code encrypt=false} 明文写、{@code true} 走 AES；
     * 公开写只拦私有根与 JS 插件目录，其余路径照写。
     */
    private void stringToFile(String content, String path, String rule, boolean encrypt) {
        try {
            if (StringUtil.isEmpty(path)) {
                HikerLog.w("写文件被丢弃：路径为空");
                return;
            }
            if (path.endsWith(".zip") || path.endsWith(".db") || path.endsWith(".apk")
                    || path.endsWith(".mp4") || path.endsWith(".png") || path.endsWith(".jpg")
                    || path.contains(File.separator + "backup" + File.separator)) {
                HikerLog.w("写文件被丢弃：二进制/备份类路径不写 path=%s", path);
                return;
            }
            if (StringUtil.isNotEmpty(rule)) {
                if (!encrypt) {
                    writeAndLog(content, path, "私有明文");
                    return;
                }
                String defaultKey = String.valueOf(System.currentTimeMillis());
                String key = getItemNow("i--", defaultKey, rule);
                if (StringUtil.isNotEmpty(key)) {
                    if (defaultKey.equals(key)) {
                        setItemNow("i--", defaultKey, rule);
                    }
                    writeAndLog(aesEncode(key, content), path, "私有加密");
                    return;
                }
            } else if (path.contains(getFilesDir()) || inJsDir(path)) {
                //私有文件目录、或 JS 插件目录下带扩展名/global 的文件不允许公开写。
                // 这条守卫以前静默 return，规则「存模块/缓存」写了等于没写，排查时无从下手，所以必须留痕。
                HikerLog.w("写文件被拒：私有区/插件区不接受公开写 path=%s bytes=%d", path,
                        content == null ? 0 : content.length());
                return;
            }
            writeAndLog(content, path, "公开");
        } catch (IOException e) {
            HikerLog.w("写文件失败 %s：%s", path, e.toString());
        }
    }

    /** 真正落盘：写完回读一次大小，只认磁盘上的结果，不相信「调了就当写了」。 */
    private void writeAndLog(String content, String path, String kind) throws IOException {
        FileUtil.stringToFile(content, path);
        File file = new File(path);
        HikerLog.d("写文件 %s file=%s bytes=%d exists=%s size=%d", kind, path,
                content == null ? 0 : content.length(), String.valueOf(file.exists()), file.length());
    }

    // ---------------- 条目增删改查（手册「动态刷新界面元素」） ----------------
    // 这些接口操作的是「当前这一页的条目表」本身：id 取自条目 extra 里的 id，cls 取自 extra.cls。
    // 引擎自己持有这份表并在改动后整表回推，宿主列表照旧由回调刷新，不需要额外改 UI。

    private final java.util.List<ArticleList> pageItems = java.util.Collections.synchronizedList(new java.util.ArrayList<>());
    private Runnable pageItemsPublish;
    /**
     * 这张条目表属于哪条规则（规则名，空串表示还没登记主人）。
     *
     * <p>引擎是进程级单例，条目表也只有一份：手机上一边刷着 A 站、网播那边同时在开 B 站时，
     * 后一次解析会把表整个换掉。宿主拿「表变了」当「脚本改了本页」，就会把 A 站的条目
     * 塞进 B 站的页面里（日志实证：B 站详情页 45 条，点一话后重绘成 66 条 A 站的首页条目，
     * 且这份错位跟着页面栈留下来，两个站来回切都一样，重启才干净）。
     * 所以表必须带主人：取值方要能证明「这表就是我这一页的」。
     */
    private volatile String pageItemsOwner = "";

    /** 由解析桥在把结果交给页面前调用，登记本页条目表与回推方式。 */
    public void setPageItems(java.util.List<ArticleList> items, Runnable publish) {
        setPageItems(items, publish, "");
    }

    public void setPageItems(java.util.List<ArticleList> items, Runnable publish, String owner) {
        pageItems.clear();
        if (items != null) pageItems.addAll(items);
        pageItemsPublish = publish;
        pageItemsOwner = owner == null ? "" : owner;
    }

    /** 本页条目表的一份快照（宿主侧取结果时用同一个对象顺序）。 */
    public java.util.List<ArticleList> getPageItems() {
        synchronized (pageItems) {
            return new java.util.ArrayList<>(pageItems);
        }
    }

    /** 这张表现在归谁（规则名，未登记时为空串）。 */
    public String pageItemsOwner() {
        return pageItemsOwner;
    }

    /**
     * 只在表确实属于 {@code owner} 这条规则的时候给出快照；主人对不上返回 {@code null}。
     * 宿主判断「脚本改没改本页」必须走这个入口，否则读到的是别人的页。
     */
    public java.util.List<ArticleList> getPageItemsIfOwner(String owner) {
        String want = owner == null ? "" : owner;
        if (!want.equals(pageItemsOwner)) return null;
        return getPageItems();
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
    // 这里按页面身份再加一层作用域：详情页（有 vodId）读写先走内存作用域，键是「规则 + 影片」；
    // 列表页不加作用域，仍是原来的规则级存储，跨会话照旧保留（分类选择这类状态本来就该记住）。
    // 详情页作用域只在内存、随会话释放：UI 状态跨会话记住没有意义，还会把 storage 越堆越大。
    //
    // 读是「叠加层」语义：本页写过就用本页的，没写过回落到规则级（本体 getItem 就是规则级全局），
    // 只有本页 clearItem 过的键才按墓碑挡住回落。规则在首页 setItem('host')、详情页 getItem('host')
    // 这种写法全靠这条回落，否则详情页拼出 "null/album?id=…"，整页取不到数据。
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

    /**
     * 作用域里的「墓碑」：这个键在本页被 clearItem 过，读它必须给出调用方的默认值，
     * 也不能再去回落到规则级那份（否则 clear 等于没做）。
     */
    private static final String SCOPE_CLEARED = "\u0000cleared";

    private void logScopeMiss(String scope, String key) {
        String k = scope + "|" + key;
        boolean first;
        synchronized (SCOPE_MISS_LOGGED) {
            first = SCOPE_MISS_LOGGED.add(k);
        }
        if (first) HikerLog.d("getItem 页面作用域未命中，回落规则级 scope=%s key=%s", scope, key);
    }

    private String scopedGet(String key) {
        String scope = storageScope();
        if (StringUtil.isEmpty(scope) || StringUtil.isEmpty(key)) return null;
        synchronized (SCOPE_ITEMS) {
            java.util.HashMap<String, String> map = SCOPE_ITEMS.get(scope);
            if (map == null) return null;
            String value = map.get(key);
            return SCOPE_CLEARED.equals(value) ? null : value;
        }
    }

    /** 这个键在本页作用域里被清过（墓碑），读它要按「没存过」处理且不回落。 */
    private boolean scopedCleared(String key) {
        String scope = storageScope();
        if (StringUtil.isEmpty(scope) || StringUtil.isEmpty(key)) return false;
        synchronized (SCOPE_ITEMS) {
            java.util.HashMap<String, String> map = SCOPE_ITEMS.get(scope);
            return map != null && SCOPE_CLEARED.equals(map.get(key));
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

    /** 在作用域里清键：删本页那份、立墓碑，规则级那份一律不动（那是别的页面/别的片的）。 */
    private void scopedClear(String key) {
        String scope = storageScope();
        if (StringUtil.isEmpty(scope) || StringUtil.isEmpty(key)) return;
        synchronized (SCOPE_ITEMS) {
            java.util.HashMap<String, String> map = SCOPE_ITEMS.get(scope);
            if (map == null) {
                map = new java.util.HashMap<>();
                SCOPE_ITEMS.put(scope, map);
            }
            map.put(key, SCOPE_CLEARED);
        }
        HikerLog.d("clearItem 页面作用域 scope=%s key=%s", scope, key);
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
        // 「未命中已记过」的标记跟着作用域一起清：不然日志去重表会随浏览的影片数量一直涨，
        // 而且重新进同一部片时再也看不到这条诊断（每次只想要一条，不是永远只要一条）。
        synchronized (SCOPE_MISS_LOGGED) {
            SCOPE_MISS_LOGGED.removeIf(k -> k != null && k.startsWith(prefix));
        }
    }

    // ---------------- 规则级 storage（$.getItem / $.setItem / $.clearItem） ----------------

    private String getItemNow(String key, String defaultValue, String r) {
        String scope = storageScope();
        if (StringUtil.isNotEmpty(scope) && StringUtil.isNotEmpty(key)) {
            // 详情页作用域是「叠加层」，不是「隔离舱」：本页写过这个键就看本页的值（这一层保证
            // 同一部片内 desc 这类 UI 状态不被别的片影响）；本页没写过就回落到规则级 storage。
            //
            // 以前这里没命中直接返回默认值，等于让详情页「看不见规则自己在首页存的东西」：
            // 规则普遍先 setItem('host', 域名) / setItem('img_host', 图床)，详情页再
            // getItem('host') 拼取数地址，回落一断就拼出 "null/album?id=…"，取数必失败
            // （漫画规则 erji() 就是这么死在「详情页没有内容」上的）。本体 getItem 本来就是
            // 规则级全局，没有详情页作用域——叠加层才是与本体一致的语义。
            String scoped = scopedGet(key);
            if (scoped != null) return scoped;
            if (scopedCleared(key)) return defaultValue;
            logScopeMiss(scope, key);
        } else if (StringUtil.isNotEmpty(key) && StringUtil.isEmpty(r)) {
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
                //
                // 先看「内存里活着的那条规则」：合集拼出来的子规则不在落库清单里，
                // 它的 storage 只在内存对象上（本体也是这个语义），查到才算有存储可用。
                ArticleListRule live = liveRuleByTitle(r);
                if (live != null) return getItemFromStorage(key, defaultValue, live.getStorage());
                HikerLog.w("getItem 找不到规则「%s」，用默认值：%s", r, defaultValue);
                return defaultValue;
            }
            return getItemFromRuleJson(key, defaultValue, json);
        }
        return defaultValue;
    }

    /** 按标题取内存里活着的规则对象（只认 ArticleListRule：storage 在它上面）。 */
    private static ArticleListRule liveRuleByTitle(String title) {
        if (StringUtil.isEmpty(title)) return null;
        return LIVE_RULE_BY_TITLE.get(title);
    }

    private String getItemFromRuleJson(String key, String defaultValue, String ruleJson) {
        try {
            JSONObject rule = JSON.parseObject(ruleJson);
            String storage = rule == null ? null : rule.getString("storage");
            return getItemFromStorage(key, defaultValue, storage);
        } catch (Exception e) {
            e.printStackTrace();
        }
        return defaultValue;
    }

    private String getItemFromStorage(String key, String defaultValue, String storage) {
        if (StringUtil.isEmpty(storage)) return defaultValue;
        try {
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
        String ruleJson = bridge == null ? null : bridge.jsonByTitle(r);
        if (ruleJson == null) {
            // 内存里活着的规则（合集子规则）是唯一的存储位置：丢掉写入等于规则的状态永远存不下来
            // （故事会♢ 的 preRule 就是 setItem('fontsize', …)，丢了之后正文 textSize 只能是 NaN）。
            ArticleListRule live = liveRuleByTitle(r);
            if (live != null) {
                setItemToLiveRule(live, key, value, r);
                return;
            }
            if (bridge == null) {
                HikerLog.w("setItem 无宿主实现，已忽略 rule=%s key=%s", r, key);
                return;
            }
            HikerLog.w("setItem 找不到规则「%s」", r);
            return;
        }
        try {
            JSONObject storage;
            JSONObject rule = JSON.parseObject(ruleJson);
            String old = rule.getString("storage");
            // 本体的容量守卫（setItemNow）：storage 总内容超 1MB、或键/值单项超 512K 就抛，
            // 规则会看到明确的异常而不是「写进去了但其实被拒」。阈值与文案都照抄本体。
            if (old != null && old.getBytes().length > 1048576) {
                throw new RuntimeException("私有存储内容过大（1MB），无法继续使用setItem写入");
            }
            if ((value != null && value.getBytes().length > 524288) || key.getBytes().length > 524288) {
                throw new RuntimeException("内容过大（512K），无法使用setItem写入");
            }
            storage = StringUtil.isEmpty(old) ? new JSONObject() : JSON.parseObject(old);
            storage.put(key, value);
            if (bridge.saveStorage(r, storage.toJSONString())) {
                HikerLog.d("setItem ok rule=%s key=%s", r, key);
            }
        } catch (Exception e) {
            HikerLog.e(e, "setItem 失败 rule=%s key=%s", r, key);
        }
    }

    /**
     * 写内存里那条规则的 storage（合集子规则用）。
     *
     * <p>口径与落库那条完全一致：容量守卫照抄本体、storage 存的是 JSON 文本；
     * 区别只是落点在这个规则对象上，不出进程——与本体「storage 挂在规则对象上」一致。
     */
    private void setItemToLiveRule(ArticleListRule rule, String key, String value, String r) {
        try {
            String old = rule.getStorage();
            if (old != null && old.getBytes().length > 1048576) {
                throw new RuntimeException("私有存储内容过大（1MB），无法继续使用setItem写入");
            }
            if ((value != null && value.getBytes().length > 524288) || key.getBytes().length > 524288) {
                throw new RuntimeException("内容过大（512K），无法使用setItem写入");
            }
            JSONObject storage = StringUtil.isEmpty(old) ? new JSONObject() : JSON.parseObject(old);
            if (storage == null) storage = new JSONObject();
            storage.put(key, value);
            rule.setStorage(storage.toJSONString());
            HikerLog.d("setItem ok(内存规则) rule=%s key=%s", r, key);
        } catch (Exception e) {
            HikerLog.e(e, "setItem 失败(内存规则) rule=%s key=%s", r, key);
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
            // 详情页作用域里清键只清本页那份并立墓碑：规则级那份是别的页面（首页存 host/img_host）
            // 写的公共状态，清它会把同一个规则的其它片一起弄坏。
            scopedClear(key);
            return;
        }
        HikerHost.RuleBridge bridge = HikerHost.rules();
        String ruleJson = bridge == null ? null : bridge.jsonByTitle(r);
        if (ruleJson == null) {
            // 合集子规则只活在内存里，清键也只能清它那份（与 setItem 同一条兜底）。
            ArticleListRule live = liveRuleByTitle(r);
            if (live == null) return;
            try {
                String old = live.getStorage();
                if (StringUtil.isEmpty(old)) return;
                JSONObject storage = JSON.parseObject(old);
                if (storage == null) return;
                storage.remove(key);
                live.setStorage(storage.toJSONString());
                HikerLog.d("clearItem ok(内存规则) rule=%s key=%s", r, key);
            } catch (Exception e) {
                HikerLog.e(e, "clearItem 失败(内存规则) rule=%s key=%s", r, key);
            }
            return;
        }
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
        String value = varText(v);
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
    // 与本体同一份存储：getFilePath("hiker://files/rules/_item00.json") 这个文件，
    // 直接 FileUtil.stringToFile / fileToString 读写（本体也不经 stringToFile 的私有/公开守卫），
    // 表体就是一张 {key: value} 的 JSON。以前宿主存在 SharedPreferences（hiker_public@ 前缀），
    // 文件里还没有内容时先把老值迁过来，迁完清掉，之后一切以文件为准。

    private static final String PUBLIC_ITEM_URL = "hiker://files/rules/_item00.json";
    private static final Object PUBLIC_ITEM_LOCK = new Object();

    private JSONObject readPublicItemTable() {
        String path = getFilePath(PUBLIC_ITEM_URL);
        String content = new File(path).exists() ? FileUtil.fileToString(path) : "";
        if (StringUtil.isEmpty(content)) content = migratePublicItemToFile(path);
        if (StringUtil.isEmpty(content)) return new JSONObject();
        try {
            JSONObject table = JSON.parseObject(content);
            return table == null ? new JSONObject() : table;
        } catch (Throwable e) {
            HikerLog.w("公共条目表损坏，按空表处理 %s：%s", path, e.toString());
            return new JSONObject();
        }
    }

    private void writePublicItemTable(JSONObject table) {
        String path = getFilePath(PUBLIC_ITEM_URL);
        try {
            FileUtil.stringToFile(table.toJSONString(), path);
        } catch (Throwable e) {
            HikerLog.e(e, "公共条目表写入失败 %s", path);
        }
    }

    /** 老 prefs 里的 hiker_public@ 条目迁进 _item00.json（迁移完就把老键删掉，免得两处不一致）。 */
    private String migratePublicItemToFile(String path) {
        SharedPreferences prefs = HikerEnv.prefs();
        Map<String, ?> all;
        try {
            if (prefs == null) return "";
            all = prefs.getAll();
        } catch (Throwable e) {
            return "";
        }
        if (all == null) return "";
        JSONObject table = new JSONObject();
        List<String> old = new ArrayList<>();
        for (Map.Entry<String, ?> entry : all.entrySet()) {
            String key = entry.getKey();
            if (key == null || !key.startsWith(KEY_PUBLIC_PREFIX)) continue;
            Object value = entry.getValue();
            table.put(key.substring(KEY_PUBLIC_PREFIX.length()), value == null ? "" : String.valueOf(value));
            old.add(key);
        }
        if (table.isEmpty()) return "";
        try {
            FileUtil.stringToFile(table.toJSONString(), path);
        } catch (Throwable e) {
            HikerLog.e(e, "公共条目迁移写入失败 %s", path);
            return "";
        }
        SharedPreferences.Editor editor = HikerEnv.prefs() == null ? null : HikerEnv.prefs().edit();
        if (editor != null) {
            for (String key : old) editor.remove(key);
            editor.apply();
        }
        HikerLog.d("公共条目迁移 %d 条 → %s", old.size(), path);
        return table.toJSONString();
    }

    @JSAnnotation
    public void setPublicItem(@Parameter("key") Object k, @Parameter("value") Object v) {
        String key = getString(k);
        if (StringUtil.isEmpty(key)) return;
        String value = varText(v);
        synchronized (PUBLIC_ITEM_LOCK) {
            JSONObject table = readPublicItemTable();
            table.put(key, value == null ? "" : value);
            writePublicItemTable(table);
        }
    }

    @JSAnnotation(returnType = ReturnType.STRING)
    public String getPublicItem(@Parameter("key") Object k, @Parameter("def") Object def) {
        String key = getString(k);
        String fallback = varText(def);
        if (StringUtil.isEmpty(key)) return fallback == null ? "" : fallback;
        synchronized (PUBLIC_ITEM_LOCK) {
            String value = readPublicItemTable().getString(key);
            return value == null ? (fallback == null ? "" : fallback) : value;
        }
    }

    @JSAnnotation
    public void clearPublicItem(@Parameter("key") Object k) {
        String key = getString(k);
        if (StringUtil.isEmpty(key)) return;
        synchronized (PUBLIC_ITEM_LOCK) {
            JSONObject table = readPublicItemTable();
            table.remove(key);
            writePublicItemTable(table);
        }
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
    public void writeHexFile(@Parameter("filePath") Object p, @Parameter("content") Object h) {
        String path = getFilePath(getString(p));
        byte[] bytes = hexToByteArray(getString(h));
        // 与本体一致：私有根、JS 插件目录下的文件不允许规则用 hex 方式改写
        if (StringUtil.isEmpty(path) || bytes == null || path.contains(getFilesDir()) || inJsDir(path)) return;
        try {
            File file = new File(path);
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
            String hex = text(fetch(url, op, ruleKey));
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
            // 8.83 图片解密脚本有两种写法：
            // 1) 只要字节：{@code function(input){…}}（探色这类 CryptoUtil 解密）；
            // 2) 要规则上下文：{@code $.hiker.MY_TITLE = "规则名"; ((picUrl)=>{ … $.require("deimg?rule="+MY_TITLE)(picUrl, input) })("地址")}
            //    —— 漫画规则的逐张解密就是这样，脚本里点得到的是「裸名 MY_TITLE」。
            // 所以 $.hiker 不能是个死对象：用存取器把它接到作用域里的同名变量上，
            // 赋值 {@code $.hiker.MY_TITLE = "…"} 就等于给裸名 MY_TITLE 赋值，脚本后半段才读得到。
            String env = "var MY_TITLE = '', MY_RULE = {}, MY_URL = '', MY_HOME = '', MY_TYPE = 'image', MY_PAGE = 1;\n"
                    + "var MY_NAME = '海阔视界';\n"
                    + "var _base64; try { _base64 = Packages.android.util.Base64; } catch (e) {"
                    + "_base64 = { DEFAULT: 0, NO_PADDING: 1, NO_WRAP: 2, CRLF: 4, URL_SAFE: 8 }; }\n"
                    // 函数表（allFunctions）里的宿主函数是包装函数，函数体第一句就读页面级全局：
                    // require 读 MY_TICKET、setError/setResult 读 CALLBACK_KEY、fetch 读 MY_URL…
                    // 这份独立作用域原来只有 $ 和 _base64，包装函数一被调用就 ReferenceError。
                    // 探色封面全失败就是这条：$.require(...) 进函数体读 MY_TICKET → 抛错 →
                    // 又被 getReplaceJS 的 catch(e){setError(e)} 接管 → setError 自己读 CALLBACK_KEY
                    // 再抛一次，日志里只剩「CALLBACK_KEY 未定义」，真正的错误被彻底盖掉。
                    // 所以页面级全局必须补齐，且解密脚本不能再套 getReplaceJS（下面直接执行 js）。
                    + "var CALLBACK_KEY = '', MY_TICKET = '', my_rule = '';\n"
                    // crypto-java.js 里直接写 com.example.hikerview.utils.FileUtil 与 android.util.Base64。
                    // 这两个顶层包名在 Rhino 的隐式导入表里并不保证有，缺了第一句取类就 ReferenceError，
                    // 整段解密被 catch 掉当失败。这里显式把包对象挂上，类是 Packages 里点出来的。
                    // 漫画的逐张解密脚本还直接点 android.graphics.* 与 java.io.*（重排打乱的图），同一套取类。
                    + "var com = Packages.com, android = Packages.android, javax = Packages.javax;\n"
                    // 8.83 图片解密脚本有两种写法：
                    // 1) 只要字节：function(input){…}（探色这类 CryptoUtil 解密）；
                    // 2) 要规则上下文：$.hiker.MY_TITLE = "规则名"; ((picUrl)=>{ … $.require("deimg?rule="+MY_TITLE)(picUrl, input) })("地址")
                    //    —— 漫画规则的逐张解密就是这样，脚本里点得到的是「裸名 MY_TITLE」。
                    // 所以 $.hiker 不能是死对象：存取器接在上面的全局变量上，
                    // 赋值 $.hiker.MY_TITLE = "…" 就等于给裸名 MY_TITLE 赋值，后半段才读得到。
                    + "var $ = (function () {\n"
                    + "  var hiker = {};\n"
                    + "  Object.defineProperty(hiker, 'MY_TITLE', { enumerable: true, get: function () { return MY_TITLE; }, set: function (v) { MY_TITLE = v; } });\n"
                    + "  Object.defineProperty(hiker, 'MY_NAME', { enumerable: true, get: function () { return MY_NAME; }, set: function (v) { MY_NAME = v; } });\n"
                    + "  Object.defineProperty(hiker, 'MY_URL', { enumerable: true, get: function () { return MY_URL; }, set: function (v) { MY_URL = v; } });\n"
                    + "  Object.defineProperty(hiker, 'MY_RULE', { enumerable: true, get: function () { return MY_RULE; }, set: function (v) { MY_RULE = v; } });\n"
                    + "  var dollar = { exports: {}, hiker: hiker };\n"
                    + "  try { dollar.require = require; } catch (e) {}\n"
                    + "  return dollar;\n"
                    + "})();\n";
            Object re = rhino.evaluateString(scope, allFunctions + "\n" + env + js, "image-decode", 1, null);
            // 脚本返回的是 Java 对象（InputStream/byte[]）时，Rhino 交回来的是 NativeJavaObject 包装，
            // 不是原类型本身。原来直接 instanceof 判，包装一层就判不中，于是「解出来的图」被当失败
            // 丢掉、回落密文——探色那类 @js= 封面即使解对了也显示不出来。先拆包装再判类型。
            if (re instanceof org.mozilla.javascript.Wrapper) re = ((org.mozilla.javascript.Wrapper) re).unwrap();
            if (re instanceof java.io.InputStream) return sniffImage((java.io.InputStream) re);
            if (re instanceof byte[]) return sniffImage(new ByteArrayInputStream((byte[]) re));
            HikerLog.w("图片解密返回的不是字节流，按原图使用：%s", re == null ? "null" : re.getClass().getName());
            return new ByteArrayInputStream(raw);
        } catch (Throwable e) {
            HikerLog.e("图片解密失败 %s：%s", preview(js), describeError(e));
            return new ByteArrayInputStream(raw);
        } finally {
            org.mozilla.javascript.Context.exit();
        }
    }

    /**
     * 解密结果先预读一小段魔数再交出去：解出来仍是密文时，日志就能直接指认「这一层解的不是图片」，
     * 不必再从下游「跳过非图片数据」倒推是哪一层出的错。只预读 4 个字节，读完复位，流内容不受影响。
     */
    private static java.io.InputStream sniffImage(java.io.InputStream input) {
        if (input == null) return null;
        try {
            java.io.BufferedInputStream stream = new java.io.BufferedInputStream(input, 64);
            stream.mark(16);
            byte[] head = new byte[4];
            int read = 0;
            while (read < head.length) {
                int n = stream.read(head, read, head.length - read);
                if (n <= 0) break;
                read += n;
            }
            stream.reset();
            HikerLog.d("图片解密结果 %s", describeMagic(head, read));
            return stream;
        } catch (Throwable e) {
            HikerLog.w("图片解密结果预读失败：%s", e.toString());
            return input;
        }
    }

    private static String describeMagic(byte[] head, int length) {
        if (length <= 0) return "empty";
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < length; i++) text.append(String.format("%02x", head[i]));
        String hex = text.toString();
        if (hex.startsWith("ffd8ff")) return "jpeg " + hex;
        if (hex.startsWith("89504e47")) return "png " + hex;
        if (hex.startsWith("47494638")) return "gif " + hex;
        if (hex.startsWith("52494646")) return "riff " + hex;
        return "unknown " + hex;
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
    /**
     * 带规则上下文执行回调 js：确认框/下拉选择的 confirm、cancel、js 都是规则给的片段，
     * 点完要按「这条规则」跑（本体 ArticleListIsland.confirm 是 {@code evalJS(getMyRule(rule)+js)}）。
     *
     * <p>关键是 MY_TICKET：shim 把 {@code @Parameter("ruleTitleKey")} 一律强制成 MY_TICKET，
     * 回调里 {@code setItem('up'+version,'1')} 的规则键就是它。没有上下文时这个键是空串，
     * setItem/setItemNow 直接返回、什么都没写，于是「确定」按了等于没按，对话框每次重绘再弹。
     */
    public void runCallbackJsForRule(String code, String ruleTitle) {
        if (StringUtil.isEmpty(code)) return;
        ArticleListRule rule = null;
        HikerHost.RuleBridge bridge = HikerHost.rules();
        if (bridge != null && StringUtil.isNotEmpty(ruleTitle)) {
            String json = bridge.jsonByTitle(ruleTitle);
            if (StringUtil.isNotEmpty(json)) {
                try {
                    rule = JSON.parseObject(json, ArticleListRule.class);
                } catch (Throwable e) {
                    HikerLog.w("回调 js 解析规则失败 title=%s err=%s", ruleTitle, e.getMessage());
                }
            }
        }
        if (rule == null) {
            HikerLog.w("回调 js 没有规则上下文，按无规则执行 title=%s", ruleTitle);
            runCallbackJs(code, null);
            return;
        }
        String result;
        try {
            result = evalJS(code, "", true, rule);
        } catch (Throwable e) {
            HikerLog.w("回调 js 执行失败 title=%s err=%s", ruleTitle, describeError(e));
            return;
        }
        HikerLog.d("回调 js 完成 title=%s ret=%s", ruleTitle, preview(result));
        if (StringUtil.isEmpty(result) || "undefined".equals(result)) return;
        runAction(result);
    }

    public void runCallbackJs(String code, Object input) {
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
        return text(fetch(url, withPcUa(options), ruleKey));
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
        clearRuleVars(v == null ? "" : String.valueOf(v));
    }

    /**
     * 宿主 Java 侧的同一动作：清掉某条规则的那批变量。
     *
     * <p>本体这些变量只活在进程内（{@code varMap} 是引擎单例里的 HashMap，进程重启即丢），
     * 宿主进程一直活着，重进站点时规则还按上次翻到的深页渲染，那一页常常不带分类行。
     * 所以进站首页时按本体「刚启动」的口径把这些状态清掉，从第 1 页、默认分类开始。
     */
    public void clearRuleVars(String ruleTitle) {
        String rule = ruleTitle == null ? "" : ruleTitle.trim();
        if (rule.isEmpty()) return;
        // 键实际形如 mv:规则名@名字 / pv:规则名@名字，前缀必须带上命名空间才算数：
        // 以前只比 "规则名@"，一条都匹配不上，规则调 clearVarByRule 等于空跑。
        String myPrefix = MY_VAR_PREFIX + rule + "@";
        String pagePrefix = PAGE_VAR_PREFIX + rule + "@";
        int removed = 0;
        synchronized (varMap) {
            java.util.Iterator<String> it = varMap.keySet().iterator();
            while (it.hasNext()) {
                String key = it.next();
                if (key != null && (key.startsWith(myPrefix) || key.startsWith(pagePrefix))) {
                    it.remove();
                    removed++;
                }
            }
        }
        HikerLog.d("clearVarByRule prefix=%s 清掉=%d 剩余=%d", myPrefix, removed, varMap.size());
    }

    /**
     * 清掉页面变量（{@code putVar/getVar} 那一套，见 {@link #PAGE_VAR_PREFIX}）。
     *
     * <p>本体里这些变量挂在列表窗口上，窗口一关就失效；宿主进程一直活着、只有一张表，
     * 不清的话上一页写下的状态会跟着进下一层和下一次进站。典型症状：报刊规则用
     * {@code putVar('item', 栏目)} + {@code refreshPage()} 做「展开/收起」，上次点开的栏目留在表里，
     * 下次点进同一期时页面一进来就把那个栏目展开，条目只剩它下面的一两篇，看着像「只剩一条」。
     *
     * <p>调用时机只有「新窗口」：进站首页、视图打开一页、宿主新开一层列表（第 1 页且没有筛选中继）。
     * 翻页、筛选/栏目重跑都属于同一页，不能清。
     */
    public void resetPageVars() {
        synchronized (varMap) {
            java.util.Iterator<String> it = varMap.keySet().iterator();
            while (it.hasNext()) {
                String key = it.next();
                if (key != null && key.startsWith(PAGE_VAR_PREFIX)) it.remove();
            }
        }
        HikerLog.d("resetPageVars 剩余=%d", varMap.size());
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
