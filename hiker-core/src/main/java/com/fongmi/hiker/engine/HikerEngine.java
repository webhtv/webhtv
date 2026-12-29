package com.fongmi.hiker.engine;

import android.content.Context;
import android.text.TextUtils;

import com.fongmi.hiker.compat.HikerEnv;
import com.fongmi.hiker.compat.HikerLog;
import com.fongmi.hiker.service.parser.HomeParser;
import com.fongmi.hiker.service.parser.JSEngine;
import com.fongmi.hiker.service.parser.HttpHelper;
import com.fongmi.hiker.service.parser.JsEngineBridge;
import com.fongmi.hiker.ui.base.BaseCallback;
import com.fongmi.hiker.ui.home.enums.HomeActionEnum;
import com.fongmi.hiker.ui.home.model.ArticleList;
import com.fongmi.hiker.ui.home.model.ArticleListPageRule;
import com.fongmi.hiker.ui.home.model.ArticleListRule;
import com.fongmi.hiker.utils.StringUtil;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * 宿主入口：把一条海阔小程序规则跑成一次结果。
 *
 * <p>阶段1 只接「首页/分类列表」：取页面 → 规则解析（DOM 走 HomeParser，js: 走 JSEngine.parseHome）→ 条目列表。
 * 详情、搜索、播放按同一套方式在阶段2扩展。
 */
public final class HikerEngine {

    /**
     * 页面脚本的等待口径：本体（8.83）对 js: 规则完全不限时——{@code JSEngine.parseHome} 只登记回调再
     * {@code runScript}，没有 latch/await/截止时间，规则什么时候 setResult 什么时候出数据，慢规则可以
     * 连发十几次请求。宿主这条链路是后台线程阻塞等回调，没有闸的话规则自己抛错被吞掉、或忘了 setResult
     * 就永远停在「加载中」。所以这里不是「总时长到点就收手」，而是<b>静默超时</b>：
     * 只要脚本还有动作（网络请求/结果下发）就一直等，连续 {@link #IDLE_TIMEOUT_MS} 没有任何动作才收手，
     * 再留 {@link #MAX_WAIT_MS} 的总上限防止死等。等价于本体的「不限时」，但不会无限挂住解析线程。
     */
    private static final long IDLE_TIMEOUT_MS = 15_000L;
    /** 单次页面解析的硬上限（不是判死规则，只在脚本长时间毫无进展时兜底）。 */
    private static final long MAX_WAIT_MS = 120_000L;
    /** 最近一次「脚本还在动」的时间戳：每次网络请求发起、每次结果下发都刷新。 */
    private static volatile long lastActivity = System.currentTimeMillis();

    /** 正在进行的脚本内请求数：单个请求本身可能跑很久（WebView 抓页面、慢站），这期间不能判静默。 */
    private static volatile int inFlight;

    /** 脚本发起了一次会阻塞的调用（网络/WebView）。调用方必须用 try-finally 配上 {@link #endScriptCall()}。 */
    public static void beginScriptCall() {
        inFlight++;
        lastActivity = System.currentTimeMillis();
    }

    public static void endScriptCall() {
        if (inFlight > 0) inFlight--;
        lastActivity = System.currentTimeMillis();
    }
    /** 规则调用 refreshPage 后最多重跑几轮页面脚本（对应海阔「重算本页」），防规则自己死循环。 */
    private static final int MAX_REFRESH_RERUN = 2;
    /** 手册：链接前缀 webview:// 表示改用 WebView 载入取源码。 */
    public static final String WEBVIEW_PREFIX = "webview://";
    /** 手册：x5:// 表示用内置浏览器打开这个页面（配 extra.newWindow 使用）。 */
    public static final String X5_PREFIX = "x5://";

    private HikerEngine() {
    }

    public static void init(Context context) {
        HikerEnv.init(context);
    }

    public static List<ArticleList> home(ArticleListRule rule, String url) {
        if (rule == null) return new ArrayList<>();
        return parse(rule, url, rule.getFind_rule(), "home");
    }

    /** 搜索页：与首页同一套页面规则，MY_TYPE=search、关键词走 MY_KEYWORD。 */
    public static List<ArticleList> search(ArticleListRule rule, String url, String js) {
        if (rule == null) return new ArrayList<>();
        return parse(rule, url, StringUtil.isNotEmpty(js) ? js : rule.getFind_rule(), "search");
    }

    /** 手册「JS 预处理」：首页解析与搜索解析之前都会先跑一遍规则自带的 preRule（通常是取 cookie）。 */
    public static void preRule(ArticleListRule rule) {
        if (rule == null || StringUtil.isEmpty(rule.getPreRule())) return;
        try {
            JSEngine.getInstance().parsePreRule(rule);
        } catch (Throwable e) {
            HikerLog.w("preRule 执行失败 %s：%s", rule.getTitle(), e.getMessage());
        }
    }

    private static List<ArticleList> parse(ArticleListRule rule, String url, String findRule, String type) {
        boolean search = "search".equals(type);
        List<ArticleList> empty = new ArrayList<>();
        if (rule == null) return empty;
        String target = StringUtil.isNotEmpty(url) ? url : rule.getUrl();
        if (TextUtils.isEmpty(target)) return empty;
        // 海阔 ArticleListModel 是在取分类地址时就把 proxy 替换做掉的（proxyUrl(p2, rule.getProxy())），
        // 替换后的地址继续传下去，页面脚本里的 MY_URL / MY_HOME 拿到的也是替换后地址。
        // 这里照此处理；fetch() 里那次替换对已替换过的地址不会再命中（old 已不在串里），是幂等的兜底。
        if (StringUtil.isNotEmpty(rule.getProxy())) target = proxyUrl(target, rule.getProxy());
        // hiker 里「首页由子规则拼出来」的规则（url=hiker://empty##…）根本不需要网络：
        // 它们靠 find_rule 里的 request('hiker://page/xx') 读 pages 表，抓不到 html 也必须继续解析。
        // 新页面开始解析：上一页绑定的定时任务全部作废（手册：任务绑定当前显示页面）
        JSEngine.getInstance().clearPageTasks();
        boolean localOnly = target.startsWith("hiker://") && !target.startsWith("hiker://files/");
        if (isPseudoPageUrl(target)) {
            // 站内根 + @lazyRule= 的伪地址（https://x.com/@lazyRule=.js:(…)()）：页面内容由脚本自己取，
            // 请求它只会拿到站点首页/404 残页（FoFo 实测 2740 字节），白等一次网络。
            localOnly = true;
            HikerLog.d("伪地址不请求网络，页面内容交给脚本自取：%s", target);
        }
        String html = localOnly ? "" : fetch(rule, target);
        boolean jsRule = StringUtil.isNotEmpty(findRule) && findRule.startsWith("js:");
        if (TextUtils.isEmpty(html) && !jsRule) return empty;
        // 抓取失败（超时、被取消、站点无响应）时 fetch 按本体语义返回空串，脚本却照样会被执行：
        // 页面里的 pdfa/pdfh 分段选择在中间节点取不到之后会对 null 调 select(String)，直接 NPE，
        // 报错看起来像规则写错，真正原因只是没抓到页面。这里按「抓取失败」明确抛出，
        // 让宿主提示站点的真实状态，而不是一串 NPE 噪音。
        // localOnly（hiker://empty 这类本地页）不在此列：内容本来就由脚本自己取。
        // 翻页（page>1）也不抛：抓不到就当这一页没有内容，交给上层按「到底」处理，
        // 别把「已经翻完了」显示成解析失败。
        if (TextUtils.isEmpty(html) && jsRule && !localOnly && rule.getPage() <= 1) {
            // 海阔本体对 js: 规则从不因为首页抓不到就放弃：脚本自己用 $.fetch 取数，
            // html 只是传进脚本的一个参数。像 url=http://fyclass（fypage 的占位域名）这种
            // 本来就不该真去请求，以前在这里抛错，「直播盒子」这类纯 API 规则永远进不去。
            // 保留严格化的初衷（页面没抓到时的诊断）：继续执行，但把原因记下来，
            // 脚本若因为空 html 报错，日志里能立刻分清是抓取失败还是规则写错。
            HikerLog.w("%s 页面没抓到，仍按 js 规则继续执行（脚本自取）url=%s", type, target);
        }
        HikerLog.d("%s html len=%d localOnly=%s url=%s", type, html.length(), String.valueOf(localOnly), target);
        HikerLog.d("%s start id=%s jsRule=%s page=%d paramsLen=%d htmlLen=%d", type, rule.getTitle(),
                StringUtil.isEmpty(findRule) ? "" : findRule.substring(0, Math.min(24, findRule.length())),
                rule.getPage(), rule.getParams() == null ? 0 : rule.getParams().length(), html.length());
        if (jsRule) return runPageJs(search, target, rule, findRule, html);

        final CountDownLatch latch = new CountDownLatch(1);
        final List<ArticleList> holder = new ArrayList<>();
        HomeParser.findList(target, rule, findRule, html, true, new BaseCallback<ArticleList>() {
            @Override
            public void bindArrayToView(String action, List<ArticleList> data) {
                if (data != null) holder.addAll(data);
                latch.countDown();
            }

            @Override
            public void bindObjectToView(String action, Object data) {
            }

            @Override
            public void error(String title, String msg, String code, Exception e) {
                HikerLog.e("%s列表解析失败 %s：%s %s", search ? "搜索" : "首页", title, msg, code);
                latch.countDown();
            }
        });
        boolean finished = awaitQuiet(latch);
        if (!finished) {
            HikerLog.w("%s等待收手（连续 %ds 没有动作）rule=%s url=%s 已拿到=%d 条",
                    search ? "搜索" : "首页", IDLE_TIMEOUT_MS / 1000, rule.getTitle(), target, holder.size());
        } else if (holder.isEmpty()) {
            HikerLog.w("%s解析结果为空 rule=%s url=%s（规则没返回条目或返回空数组）",
                    search ? "搜索" : "首页", rule.getTitle(), target);
        }
        return holder;
    }

    /** 页面 JS 解析（首页/搜索共用一个回调；两者的差别只在 MY_TYPE 与 MY_KEYWORD 注入）。 */
    private static List<ArticleList> runPageJs(boolean search, String target, ArticleListRule rule, String findRule, String html) {
        List<ArticleList> result = new ArrayList<>();
        // 手册里 refreshPage 就是「重算本页」：宿主没有那个界面可以重刷，等价做法是把这次页面脚本
        // 立即再跑一遍（规则常在第一轮取 cookie / 打时间戳，第二轮才出列表）。最多补两轮，防死循环。
        for (int round = 0; round <= MAX_REFRESH_RERUN; round++) {
            result = runPageJsOnce(search, target, rule, findRule, html, round);
            if (!result.isEmpty()) return result;
            if (!lastRunRefreshed) return result;
            HikerLog.d("%s页面脚本调用 refreshPage，重跑第 %d 次 rule=%s", search ? "搜索" : "首页", round + 1, rule.getTitle());
        }
        return result;
    }

    /** 上一轮页面脚本是不是靠 refreshPage 提前结束的（而不是正常回调了空列表）。 */
    private static volatile boolean lastRunRefreshed;

    private static List<ArticleList> runPageJsOnce(boolean search, String target, ArticleListRule rule, String findRule, String html, int round) {
        final CountDownLatch latch = new CountDownLatch(1);
        final List<ArticleList> holder = new ArrayList<>();
        final int refreshBefore = JSEngine.getInstance().refreshPageCount();
        // 页面脚本可以多次下发：setResult 先交框架，之后每次 addItemAfter/deleteItem 都会把
        // <b>整张条目表</b>再回推一次（id 语义是「改当前这一页」，不是「往列表尾部追加一条」）。
        // 以前这里无条件 addAll，把「框架」和「每次改动后的整表」叠在一起：青花瓷影视 首页
        // 302 条原始条目里有 110 条是同一批影片的拷贝，筛选条上两排一模一样的分类，
        // 详情页「播放列表 6」显示两遍，规则用来占位的 LOADING 大图删了还在。
        // 海阔本体对整表下发是替换：这里按 action 区分——整页新表（ARTICLE_LIST_NEW）替换，
        // 其余（翻页 ARTICLE_LIST 追加）仍按累加。
        final long[] lastCallbackAt = {0L};
        lastRunRefreshed = false;
        BaseCallback<ArticleList> callback = new BaseCallback<ArticleList>() {
            @Override
            public void bindArrayToView(String action, List<ArticleList> data) {
                if (HomeActionEnum.ARTICLE_LIST_NEW.equals(action)) holder.clear();
                if (data != null) holder.addAll(data);
                lastCallbackAt[0] = System.currentTimeMillis();
                latch.countDown();
            }

            @Override
            public void bindObjectToView(String action, Object data) {
                // onUpdate 单条刷新，首页/搜索链路不需要
            }

            @Override
            public void error(String title, String msg, String code, Exception e) {
                HikerLog.e("%s解析失败 %s：%s %s", search ? "搜索" : "首页", title, msg, code);
                latch.countDown();
            }
        };
        if (search) {
            JsEngineBridge.parseSearchCallBack(target, rule.getCol_type(), rule, findRule, html, true, callback);
        } else {
            JsEngineBridge.parseHomeCallBack(target, rule.getCol_type(), rule, findRule, html, true, callback);
        }
        // 不干等整个超时：规则一旦调 refreshPage，本轮就不会再有回调，立刻收手去重跑。
        // 收到一次结果也不能马上收手：整表还会在后续 addItem/deleteItem 里继续刷新，
        // 收到后要静一小会儿（SETTLE_MS）确认没有新下发，才把最后那份整表交出去。
        long startedAt = System.currentTimeMillis();
        while (true) {
            try {
                long now = System.currentTimeMillis();
                if (latch.getCount() == 0 && now - lastCallbackAt[0] >= SETTLE_MS) break;
                // 静默超时：脚本最后一次动作（请求/下发）之后连续 IDLE 没动静才收手；
                // 还有 MAX_WAIT 的硬上限防死等。
                long last = Math.max(lastActivity, Math.max(lastCallbackAt[0], startedAt));
                if (inFlight == 0 && now - last >= IDLE_TIMEOUT_MS) {
                    HikerLog.w("%s页面脚本连续 %dms 没有动作，收手 rule=%s 已拿到=%d 条",
                            search ? "搜索" : "首页", now - last, rule.getTitle(), holder.size());
                    break;
                }
                if (now - startedAt >= MAX_WAIT_MS) {
                    HikerLog.w("%s页面脚本超过上限 %dms，收手 rule=%s 已拿到=%d 条",
                            search ? "搜索" : "首页", MAX_WAIT_MS, rule.getTitle(), holder.size());
                    break;
                }
                latch.await(100, TimeUnit.MILLISECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
            if (JSEngine.getInstance().refreshPageCount() != refreshBefore) {
                lastRunRefreshed = true;
                HikerLog.d("%s页面脚本调用 refreshPage，本轮不等结果 rule=%s", search ? "搜索" : "首页", rule.getTitle());
                break;
            }
        }
        return holder;
    }

    /** 页面结果下发后，等这么久没有新下发就认为这张页已经给完了（整表刷新是同步连续的）。 */
    private static final long SETTLE_MS = 200L;

    /**
     * 等回调：与页面脚本同一套「静默超时」口径。
     *
     * @return {@code true} 表示在静默窗口内等到了回调
     */
    private static boolean awaitQuiet(CountDownLatch latch) {
        long startedAt = System.currentTimeMillis();
        while (true) {
            try {
                if (latch.getCount() == 0) return true;
                long now = System.currentTimeMillis();
                long last = Math.max(lastActivity, startedAt);
                if ((inFlight == 0 && now - last >= IDLE_TIMEOUT_MS) || now - startedAt >= MAX_WAIT_MS) return false;
                latch.await(100, TimeUnit.MILLISECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
    }

    /**
     * 取页面源码。hiker 的 ua 字段是枚举（pc / mobile / auto），不是真 UA 串，
     * 这里按 {@link com.fongmi.hiker.constants.UAEnum} 换成正真的 UA，auto 不带头。
     */
    public static String fetch(ArticleListRule rule, String url) {
        String ua = com.fongmi.hiker.constants.UAEnum.getByCode(rule.getUa()).getContent();
        // 海阔 ArticleListModel/SearchModel：抓取前先按规则 proxy 表改写地址（镜像域名替换）
        if (rule != null && StringUtil.isNotEmpty(rule.getProxy())) {
            url = proxyUrl(url, rule.getProxy());
        }
        // 详情页枚举线路时，同一个页面地址会被重跑多次脚本：这一层的抓取也要走复用缓存，
        // 否则「源码复用」只包住了规则脚本里的 request/getResCode，整页请求照样抓 N 次
        // （实测开一部片抓了 4 次同一张 41951 字节的详情页，对一个会按 IP 风控的站点很致命）。
        com.fongmi.hiker.service.parser.JSEngine engine = com.fongmi.hiker.service.parser.JSEngine.getInstance();
        String reuseKey = null;
        if (engine.inSourceReuse()) {
            reuseKey = "host\nGET\n" + url + "\n" + ua;
            String cached = engine.reuseGet(reuseKey);
            if (cached != null) {
                HikerLog.d("页面源码复用命中：%s", url);
                return cached;
            }
        }
        String html = fetchOnce(rule, url, ua);
        engine.reusePut(reuseKey, html);
        return html;
    }

    /**
     * 抓一段页面正文给 {@code Text.js:} 这类 DOM 规则用：地址可以带 {@code ;get;UTF-8;{头表}} 后缀，
     * 后缀里的请求头要真的带上（这些站点常靠 UA/Referer 放行），取回来的是纯文本。
     */
    private static String fetchText(String url, ArticleListRule rule) {
        if (TextUtils.isEmpty(url)) return "";
        String target = url;
        Map<String, Object> op = new HashMap<>();
        try {
            Map<String, String> headers = new HashMap<>();
            if (rule != null) {
                String ua = com.fongmi.hiker.constants.UAEnum.getByCode(rule.getUa()).getContent();
                if (!TextUtils.isEmpty(ua)) headers.put("User-Agent", ua);
            }
            Map<String, String> suffix = com.fongmi.hiker.utils.HttpParser.getHeaders(url);
            if (suffix != null && !suffix.isEmpty()) headers.putAll(suffix);
            target = com.fongmi.hiker.utils.HttpParser.getRealUrlFilterHeaders(url);
            if (!headers.isEmpty()) op.put("headers", headers);
        } catch (Throwable e) {
            HikerLog.e("fetchText 解析头表失败：%s", e.getMessage());
        }
        long start = System.currentTimeMillis();
        try {
            String text = HttpHelper.fetch(target, op, null, (path, toHex) -> false);
            HikerLog.d("fetchText url=%s len=%d cost=%dms", target, text == null ? 0 : text.length(), System.currentTimeMillis() - start);
            return text == null ? "" : text;
        } catch (Throwable e) {
            HikerLog.e("fetchText 失败 url=%s err=%s", target, e.getMessage());
            return "";
        }
    }

    private static String fetchOnce(ArticleListRule rule, String url, String ua) {
        // 手册「使用WebView获取源码」：链接前面加 webview:// 即表示这个地址不走 HTTP，
        // 改用 WebView 载入后取最终源码，后缀（;get;UTF-8;{}）与普通链接格式一致。
        // 剥掉前缀后照常进后面的解析链路，DOM 规则 / js: 规则都不用改。
        if (url != null && url.startsWith(WEBVIEW_PREFIX)) {
            return fetchByWebView(rule, url.substring(WEBVIEW_PREFIX.length()));
        }
        Map<String, Object> op = new HashMap<>();
        if (StringUtil.isNotEmpty(ua)) {
            Map<String, String> headers = new HashMap<>();
            headers.put("User-Agent", ua);
            op.put("headers", headers);
        }
        long start = System.currentTimeMillis();
        HikerLog.d("fetch start url=%s ua=%s", url, StringUtil.isEmpty(ua) ? "auto" : rule.getUa());
        String html = HttpHelper.fetch(url, op, null, (path, toHex) -> false);
        HikerLog.d("fetch done url=%s len=%d cost=%dms", url, html == null ? 0 : html.length(), System.currentTimeMillis() - start);
        return html;
    }

    /** 页面按 WebView 载入取源码（webview:// 前缀），失败不抛异常，返回空串交给调用方按“没抓到页面”处理。 */
    private static String fetchByWebView(ArticleListRule rule, String raw) {
        String target = stripLinkOptions(raw);
        Map<String, String> headers = new HashMap<>();
        String ua = com.fongmi.hiker.constants.UAEnum.getByCode(rule.getUa()).getContent();
        if (StringUtil.isNotEmpty(ua)) headers.put("User-Agent", ua);
        Map<String, Object> op = new HashMap<>();
        if (!headers.isEmpty()) op.put("headers", headers);
        long start = System.currentTimeMillis();
        HikerLog.d("fetch-webview start url=%s ua=%s", target, StringUtil.isEmpty(ua) ? "auto" : rule.getUa());
        com.fongmi.hiker.compat.HikerHost.WebBridge web = com.fongmi.hiker.compat.HikerHost.web();
        String html = web != null
                ? web.html(target, headers, new ArrayList<String>(), 30000L, "")
                : com.fongmi.hiker.compat.HikerHost.fetchByWebView(target, op);
        HikerLog.d("fetch-webview done url=%s len=%d cost=%dms", target, html == null ? 0 : html.length(),
                System.currentTimeMillis() - start);
        return html == null ? "" : html;
    }

    /**
     * hiker 链接可以带 {@code ;get;UTF-8;{}} 这类后缀。WebView 只有 GET 导航语义，
     * 方法/编码/参数后缀在这里剥掉（真要走 POST 得由规则改用 fetch），只记日志不静默吞掉。
     */
    private static String stripLinkOptions(String raw) {
        if (StringUtil.isEmpty(raw)) return "";
        int cut = raw.indexOf(';');
        if (cut <= 0) return raw;
        String tail = raw.substring(cut + 1).trim().toLowerCase();
        if (tail.startsWith("get;") || tail.startsWith("post;")) {
            HikerLog.d("webview 链接带方法/编码后缀，WebView 只支持 GET，已忽略后缀：%s", raw);
            return raw.substring(0, cut).trim();
        }
        return raw;
    }

    /**
     * 取一条规则里的页面表。hiker 存库时把 {@code pages} 解析成 {@code pageList}，
     * 我们是从 rule.json 直接反序列化的，{@code pages} 还是原始 JSON 串，所以这里兜一层。
     */
    private static List<ArticleListPageRule> pageRules(ArticleListRule rule) {
        List<ArticleListPageRule> list = new ArrayList<>();
        if (rule == null) return list;
        List<ArticleListPageRule> parsed = rule.getPageList();
        if (parsed != null && !parsed.isEmpty()) return parsed;
        String pages = rule.getPages();
        if (TextUtils.isEmpty(pages)) return list;
        try {
            list.addAll(com.alibaba.fastjson.JSON.parseArray(pages, ArticleListPageRule.class));
        } catch (Throwable e) {
            HikerLog.e("pages 解析失败：%s", e.getMessage());
        }
        return list;
    }

    /** hiker 的 {@code UrlDetector.clearTag} 认的页面标签（照抄它的表，别多别少）。 */
    private static final String[] PATH_TAGS = {
            "#ignoreVideo=true#", "#isVideo=true#", "#ignoreImg=true#",
            "#immersiveTheme#", "#noRecordHistory#", "#noHistory#", "#noLoading#",
            "#isMusic=true#", "#ignoreMusic=true#", "#autoPage#", "#pre#", "#noPre#",
            "#fullTheme#", "#readTheme#", "#gameTheme#", "#noRefresh#", "#background#",
            "#autoCache#", "#cacheOnly#"
    };

    /**
     * hiker 的 {@code UrlDetector.clearTag}：页面 path 上的已知标签逐个去掉再比对。
     *
     * <p>必须按「已知标签表逐个删」来实现，不能用 {@code #...#} 通配：期刊的正文页地址是
     * {@code hiker://page/text#fullTheme#readTheme#}，通配只吃掉第一对（{@code #fullTheme#}），
     * 剩下 {@code textreadTheme#}，页面表里就再也找不到 {@code text} 这一页了。
     */
    private static String clearPathTag(String path) {
        if (TextUtils.isEmpty(path)) return path;
        String out = path;
        for (String tag : PATH_TAGS) {
            int at = out.indexOf(tag);
            if (at >= 0) out = out.substring(0, at) + out.substring(at + tag.length());
        }
        return out.trim();
    }

    /**
     * 照搬 hiker 的 {@code PageParser.getNextPage}：把一个「目录条目」的 url 解析成该页面的规则。
     *
     * <p>hiker 点列表条目时先判断 {@code PageParser.isPageUrl(url)}（{@code hiker://page/}），
     * 命中就把 {@code pages} 表里同 path 的页面规则拎出来，继承父规则的 ua/preRule/pages/title，
     * 带着条目自己的 params（也就是 item 的 extra）开一个新的列表页（FilmListActivity），
     * 所以目录可以一层一层套下去，返回时逐层退回。
     *
     * @param parent 当前层所在的规则
     * @param url    条目 url
     * @param params 条目 extra 的 JSON 串，hiker 里就是 {@code ArticleList.getExtra()}，会成为 MY_PARAMS
     */
    public static ArticleListRule nextPage(ArticleListRule parent, String url, String params) {
        if (parent == null || TextUtils.isEmpty(url) || !url.startsWith("hiker://page/")) return null;
        String extraRuleName = null;
        com.alibaba.fastjson.JSONObject extra = null;
        if (!TextUtils.isEmpty(params) && params.startsWith("{") && params.endsWith("}")) {
            try {
                extra = com.alibaba.fastjson.JSON.parseObject(params);
                if (extra != null && extra.containsKey("rule")) extraRuleName = extra.getString("rule");
            } catch (Throwable ignored) {
            }
        }
        Map<String, String> paramsMap = com.fongmi.hiker.utils.HttpParser.getParamsByUrl(url);
        if (!TextUtils.isEmpty(extraRuleName) && !paramsMap.containsKey("rule")) paramsMap.put("rule", extraRuleName);

        ArticleListRule rule = new ArticleListRule();
        String parentTitle = parent.getTitle();
        ArticleListRule parentRule = parent;
        if (paramsMap.containsKey("rule")) {
            String name = paramsMap.get("rule");
            if (!TextUtils.isEmpty(name)) {
                // hiker 这里会去数据库里按 title 换一条规则（跨小程序跳转）
                ArticleListRule found = RuleLookup.find(name);
                if (found == null) {
                    // 同站子页（条目 url 里的 rule 就是当前这层规则自己）不需要跨小程序查表：
                    // 父规则本身就是那条小程序，查不到就直接用它。宿主的规则表是磁盘目录，
                    // 冷启动首屏时按标题查可能还查不到（实测：首个 click 报「找不到这个小程序」，
                    // 详情子页因此拿不到规则 → 「这一集没有解析出可播放的地址」，进一次原生列表再回来才好）。
                    String parentName = parent == null ? null : parent.getTitle();
                    if (parentName != null && name.trim().equals(parentName.trim())) {
                        HikerLog.w("同站子页按父规则兜底 rule=%s（按标题查不到，但不是跨小程序跳转）", name);
                        parentRule = parent;
                        parentTitle = parentName;
                    } else {
                        HikerLog.e("找不到“%s”这个小程序", name);
                        return null;
                    }
                } else {
                    parentRule = found;
                    parentTitle = name;
                }
            }
        }

        String[] d = url.split(";");
        String[] urls = StringUtil.splitUrlByQuestionMark(d[0]);
        String path = urls[0].replaceFirst("hiker://page/", "");
        path = clearPathTag(path);

        ArticleListPageRule pageRule = null;
        for (ArticleListPageRule item : pageRules(parentRule)) {
            if (path.equals(item.getPath())) {
                pageRule = item;
                break;
            }
        }
        if (pageRule == null) {
            HikerLog.e("找不到“%s”这个页面", path);
            return null;
        }

        rule.setFind_rule(pageRule.getRule());
        rule.setPreRule(parentRule.getPreRule());
        rule.setGroup(parentRule.getGroup());
        rule.setUa(parentRule.getUa());
        rule.setTitle(parentRule.getTitle());
        rule.setLast_chapter_rule(parentRule.getLast_chapter_rule());
        rule.setCol_type(pageRule.getCol_type());
        rule.setPages(parentRule.getPages());
        // 同 ruleFromDetail：子页面也是同一条小程序，type 必须继承（阅读通道靠它判定）
        rule.setType(parentRule.getType());
        if (TextUtils.isEmpty(rule.getCol_type()) || "*".equals(rule.getCol_type())) rule.setCol_type(parentRule.getCol_type());
        // hiker：页面规则自己带 url 参数就用它，其次条目 extra 里的 url，最后才用条目 url 本身
        String pageUrl = paramsMap.get("url");
        if (TextUtils.isEmpty(pageUrl) && extra != null) pageUrl = extra.getString("url");
        if (!TextUtils.isEmpty(pageUrl)) rule.setUrl(pageUrl);
        else rule.setUrl(url);
        if (!TextUtils.isEmpty(params) && params.startsWith("{") && params.endsWith("}")) rule.setParams(params);
        HikerLog.d("nextPage path=%s url=%s col_type=%s ruleLen=%d", path, url, rule.getCol_type(),
                rule.getFind_rule() == null ? 0 : rule.getFind_rule().length());
        return rule;
    }

    /**
     * 条目 url 里带 {@code @rule=} 的形态（顺丰这类：{@code hiker://empty##fypage@rule=js:$.require("hiker://page/video")}）。
     * hiker 在 {@code ArticleListFragment.clickItem} 里按 {@code "@rule="} 切开，前半段当页面地址、
     * 后半段当这一层的 find_rule，再开一个新的列表页；这里照同样语义造出那条规则。
     */
    public static ArticleListRule ruleFromItem(ArticleListRule parent, String url, String params) {
        if (parent == null || TextUtils.isEmpty(url)) return null;
        String[] urlRule = url.split("@rule=");
        if (urlRule.length < 2) return null;
        String r = StringUtil.arrayToString(urlRule, 1, "@rule=");
        String nextRule = r.split("==>")[0];
        String colType = parent.getCol_type();
        String[] rules = nextRule.split(";");
        if (rules.length == 6 && !r.startsWith("js:")) {
            colType = rules[5];
            nextRule = StringUtil.arrayToString(rules, 0, 5, ";");
        }
        String s1 = StringUtil.arrayToString(r.split("==>"), 1, "==>");
        nextRule = nextRule + (TextUtils.isEmpty(s1) ? "" : "==>" + s1);
        ArticleListRule rule = new ArticleListRule();
        rule.setUrl(urlRule[0]);
        rule.setFind_rule(nextRule);
        rule.setCol_type(colType);
        rule.setUa(parent.getUa());
        rule.setGroup(parent.getGroup());
        rule.setPreRule(parent.getPreRule());
        rule.setTitle(parent.getTitle());
        rule.setLast_chapter_rule(parent.getLast_chapter_rule());
        rule.setPages(parent.getPages());
        // hiker 的 dealRule 不带 params；顺丰这类规则靠 extra 里的 hostKey/token，缺了必挂，
        // 这里把条目 extra 顶上，等同于 hiker 的 toNextPage 分支（那边是 PageParser.getNextPage 传 extra）
        if (!TextUtils.isEmpty(params)) rule.setParams(params);
        HikerLog.d("ruleFromItem url=%s ruleLen=%d paramsLen=%d", urlRule[0],
                nextRule == null ? 0 : nextRule.length(), params == null ? 0 : params.length());
        return rule;
    }

    /**
     * 条目 url 是普通网页、而规则里配了 {@code detail_find_rule} 的情况（直播盒子这类）。
     *
     * <p>hiker 的 {@code ArticleListFragment.clickItem}：url 既不是 {@code hiker://page/} 也不带
     * {@code @rule=}，但规则有 {@code detail_find_rule} 时，用 detail_find_rule 当这一层的
     * find_rule 再开一层列表页，地址就是条目 url；新页面规则没有 detail_find_rule，
     * 所以只会多出这一层，再点就是播放了。
     */
    public static ArticleListRule ruleFromDetail(ArticleListRule parent, String url, String params) {
        if (parent == null || TextUtils.isEmpty(url) || TextUtils.isEmpty(parent.getDetail_find_rule())) return null;
        ArticleListRule rule = new ArticleListRule();
        rule.setUrl(url);
        rule.setFind_rule(parent.getDetail_find_rule());
        rule.setCol_type(parent.getDetail_col_type());
        // 派生层要继承 parent 的 type：阅读类（read/cartoon）的正文通道按 type 判，
        // 派生出来的页面规则丢了 type，宿主就认不出这一层是正文页。
        rule.setType(parent.getType());
        rule.setUa(parent.getUa());
        rule.setGroup(parent.getGroup());
        rule.setPreRule(parent.getPreRule());
        rule.setTitle(parent.getTitle());
        rule.setLast_chapter_rule(parent.getLast_chapter_rule());
        rule.setPages(parent.getPages());
        if (!TextUtils.isEmpty(params)) rule.setParams(params);
        HikerLog.d("ruleFromDetail url=%s col_type=%s ruleLen=%d", url, rule.getCol_type(),
                rule.getFind_rule() == null ? 0 : rule.getFind_rule().length());
        return rule;
    }

    /**
     * 地址尾巴上能挂的后缀。海阔在 {@code GlideUtil.getGlideUrl} 里就是挨个
     * {@code split("@Referer=")}、{@code split("@User-Agent=")}、{@code split("@Cookie=")}、
     * {@code split("@headers=")} 把它们从地址上剥下来当请求头；播放端同样认这几种写法。
     * {@code @Headers=} 是历史上大写过的写法（宿主老代码里有），一起认。
     */
    /** 值以「下一个后缀」为界的后缀（请求头/解密脚本）。{@link #suffixValue} 只在这里找边界。 */
    private static final String[] VALUE_SUFFIXES = {
            "@headers=", "@Headers=", "@Cookie=", "@User-Agent=", "@Referer=", "@js="
    };

    /**
     * 8.83 的 {@code Hikerurl.js} v6 里 {@code $} 能产出的后缀全集（其余形态是 {@code xxx://} 前缀）。
     *
     * <p>{@code @rule=}/{@code @lazyRule=} 只参与「地址到哪儿结束」的切分：封面偶尔直接写成
     * {@code url@lazyRule=.js:…}，播放地址也可能带，只认请求头那 6 个的话整串会被当 URL 发出去。
     * 它们**不参与**取值边界——{@code @js=} 的脚本体里常常内嵌 {@code $('').lazyRule(...)} 字面量，
     * 拿它当边界会把脚本截断（这条是踩过的坑，别再合并回去）。
     */
    private static final String[] VALUE_SCRIPT_SUFFIXES = {"@lazyRule=", "@rule="};

    /** 第一个后缀的起点；没有后缀就是整串长度。 */
    public static int suffixStart(String link) {
        if (TextUtils.isEmpty(link)) return 0;
        int start = link.length();
        for (String key : VALUE_SUFFIXES) {
            int cut = link.indexOf(key);
            if (cut >= 0 && cut < start) start = cut;
        }
        for (String key : VALUE_SCRIPT_SUFFIXES) {
            int cut = link.indexOf(key);
            if (cut >= 0 && cut < start) start = cut;
        }
        return start;
    }

    /**
     * 手册「$工具」里 {@code $(url,headers).image(fn)} 生成的链接形如
     * {@code url@headers={}@js=(...)()}，播放地址还会带 {@code @Referer=}/{@code @User-Agent=}/
     * {@code @Cookie=}。这里只负责把净地址切出来，头由 {@link #headersOfLink(String)} 取。
     */
    public static String urlOfLink(String link) {
        if (TextUtils.isEmpty(link)) return "";
        // 8.83 的 GlideUtil 在拆 @js=/@headers=… 之前会先去掉 #originalSize# 标记；
        // 它不是请求头也不参与地址切分，留着会被当成 URL 的一部分发出去（封面/详情图整条失败）。
        link = stripImageFlags(link);
        return link.substring(0, suffixStart(link));
    }

    /**
     * 8.83 图片地址里的「显示标记」——{@code #originalSize#}：剥掉标记本身，图照常按地址取。
     * 这里只剥这一个 token，不做通配 replace（{@code #} 在 URL 里还可能是合法片段）。
     */
    public static String stripImageFlags(String link) {
        if (TextUtils.isEmpty(link) || !link.contains("#originalSize#")) return link;
        return link.replace("#originalSize#", "");
    }

    /**
     * 8.83 的 GlideUtil：{@code hiker://files/…} 是本机文件，要被转成 {@code file://<rootDir>/…}
     * 才交给图片加载器；宿主这边统一给真实绝对路径（file:// + 路径）。
     */
    public static String localImageUrl(String link) {
        if (TextUtils.isEmpty(link) || !link.startsWith("hiker://files/")) return link;
        try {
            String path = com.fongmi.hiker.compat.HikerFiles.path(link);
            return TextUtils.isEmpty(path) ? link : "file://" + path;
        } catch (Throwable e) {
            com.fongmi.hiker.compat.HikerLog.w("本机图片地址转换失败 %s：%s", link, e.getMessage());
            return link;
        }
    }

    /**
     * 取链接上的请求头：{@code @headers={…}} 整块，加上 {@code @Cookie=} / {@code @User-Agent=} /
     * {@code @Referer=} 三种单值后缀（海阔的写法）。
     *
     * <p>单值后缀的值为空时也放进表里（映射到空串）：{@code @Referer=} 的语义是「明确不带 Referer」，
     * 与「没写这个后缀」不是一回事，调用方要靠「表里有这个键但值为空」区分。
     */
    public static Map<String, String> headersOfLink(String link) {
        Map<String, String> headers = new HashMap<>();
        if (TextUtils.isEmpty(link)) return headers;
        int cut = link.indexOf("@headers=");
        if (cut < 0) cut = link.indexOf("@Headers=");
        if (cut >= 0) {
            String rest = link.substring(cut + "@headers=".length());
            int end = rest.indexOf('}');
            if (end >= 0) {
                String json = rest.substring(0, end + 1);
                try {
                    com.alibaba.fastjson.JSONObject object = com.alibaba.fastjson.JSON.parseObject(json);
                    for (String key : object.keySet()) {
                        Object value = object.get(key);
                        if (key != null && value != null) headers.put(key, String.valueOf(value));
                    }
                } catch (Throwable e) {
                    HikerLog.w("@headers 解析失败：%s 片段=%s", e.getMessage(), json);
                }
            }
        }
        putSuffix(headers, link, "@Cookie=", "Cookie");
        putSuffix(headers, link, "@User-Agent=", "User-Agent");
        putSuffix(headers, link, "@Referer=", "Referer");
        return headers;
    }

    private static void putSuffix(Map<String, String> headers, String link, String key, String header) {
        String value = suffixValue(link, key);
        if (value == null) return;
        headers.put(header, value);
    }

    /**
     * 取某个后缀的值：从后缀末尾到「下一个后缀」的起点。
     *
     * <p>不用「下一个 @」作边界，是因为 Referer/UA 的值里本身可能带 @；
     * 也不按海阔那样两两头对头 split，那种写法只对「后缀恰好都在最外层」成立。
     */
    private static String suffixValue(String link, String key) {
        int at = link.indexOf(key);
        if (at < 0) return null;
        int from = at + key.length();
        int to = link.length();
        for (String other : VALUE_SUFFIXES) {
            int cut = link.indexOf(other, from);
            if (cut >= 0 && cut < to) to = cut;
        }
        return link.substring(from, to).trim();
    }

    /**
     * 取 {@code @js=} 后面的解密代码（可能为空）。
     *
     * <p>只取到下一个后缀为止：{@code url@js=…@Referer=…} 这种写法里，
     * 把 {@code @Referer=…} 一起塞进脚本会让 {@code eval} 语法出错。
     */
    public static String jsOfLink(String link) {
        if (TextUtils.isEmpty(link)) return "";
        String js = suffixValue(link, "@js=");
        return js == null ? "" : js;
    }

    /**
     * 规则字段 {@code proxy} / {@code fetch(url, {proxy:"…"})} 的地址改写（海阔 {@code JSEngine.proxyUrl}）。
     *
     * <p>语义照原版：按行 {@code 旧=>新}，取 {@code old = parts[0].trim()}，
     * 地址里含 old 就把 old 全部替换成 {@code parts[1].trim()} 并<b>立即返回</b>（命中第一条即止，不继续匹配后续行）；
     * 没有命中返回原地址。仅 {@code parts.length < 2} 的行跳过。
     *
     * <p>唯一加固：old 为空串时不替换。海阔这里 {@code contains("")} 恒真、
     * {@code replace("", new)} 会在每个字符间隙插入新值，属于病态输入下的破坏性行为，不跟随。
     */
    public static String proxyUrl(String url, String proxy) {
        if (TextUtils.isEmpty(url) || TextUtils.isEmpty(proxy)) return url;
        for (String line : proxy.split("\n")) {
            String[] parts = line.split("=>");
            if (parts.length < 2) continue;
            String old = parts[0].trim();
            if (old.isEmpty() || !url.contains(old)) continue;
            String now = url.replace(old, parts[1].trim());
            HikerLog.d("proxyRequire: old: %s, new: %s", old, now);
            return now;
        }
        return url;
    }

    /** hiker 的 {@code @lazyRule=}：把规则跑一次，返回的字符串就是真实播放地址。 */
    public static String lazyRule(String js, String url) {
        return lazyRule(js, url, null);
    }

    /**
     * 带规则上下文的 {@code @lazyRule=}：手册里点击脚本是在「当前规则」的变量域里跑的
     * （LazyRuleParser 会拼上 {@code JSEngine.getMyRule(rule)}），脚本里 putMyVar 写的状态
     * 后续页面重算才读得到。{@code rule} 传 null 时退回旧行为（无规则变量域）。
     */
    public static String lazyRule(String js, String url, ArticleListRule rule) {
        if (TextUtils.isEmpty(js)) return "";
        // 海阔的 $.lazyRule / URL 里的 @lazyRule= 生成的写法固定是 ".js:" + IIFE，
        // 手册里的 LazyRuleParser 也是先判 ".js:" 再判 "js:"，两处都要剥；
        // 只剥 "js:" 会把前面的点留下，变成 ".js:(function(){…})()" → 语法错误（落到嗅探）。
        String code = js;
        if (code.startsWith(".js:")) {
            code = code.substring(4);
        } else if (code.startsWith("js:")) {
            code = code.substring(3);
        } else if (code.startsWith("Text.js:")) {
            // 手册里的 DOM 规则前缀：{@code Text.js:<表达式>} = 取 base 页面的正文当输入，
            // 再把 <表达式> 当 JS 跑一遍（CommonParser.getUrl 的 Text 分支）。
            // 站点用它把详情页 JSON 拼成播放地址，例如
            // …/videoplay/123@lazyRule=Text.js:"http://x/index.m3u8?m3u8="+JSON.parse(input).rescont.videopath
            // 只认 js:/.js: 的话这类地址一律解析成空 → 落到嗅探 → 播不了。
            String expr = js.substring("Text.js:".length());
            String text = fetchText(url, rule);
            if (TextUtils.isEmpty(text)) {
                HikerLog.e("lazyRule Text.js 取不到页面正文：%s", url);
                return "";
            }
            try {
                String result = JSEngine.getInstance().evalJS(expr, text, rule);
                if (TextUtils.isEmpty(result) || "undefined".equalsIgnoreCase(result)) return "";
                String out = result.trim();
                // 规则里的写法常是 @lazyRule=Text.js:"…"+JSON.parse(input).x+";get;UTF-8;{…}"
                // 末尾那个引号属于 JS 字符串的结尾，会跟着结果一起出来，不剥掉的话
                // 地址末尾的 ;{头表} 解析不出来（getHeaders 要求以 } 结尾），播放器也认不出直链。
                while (out.endsWith("\"") || out.endsWith("'")) out = out.substring(0, out.length() - 1).trim();
                return out;
            } catch (Throwable e) {
                HikerLog.e("lazyRule Text.js 表达式执行失败：%s", e.getMessage());
                return "";
            }
        } else if (code.startsWith("Text.") || code.startsWith("Html.") || code.contains(".js:")) {
            // Text.xxx / Attr… 是 DOM 选择器规则，作用在网页节点上；宿主这里没有节点树，
            // 只能记日志说明不支持，不要静默返回空让人以为站点坏了。
            HikerLog.e("lazyRule 暂不支持这种规则前缀，已忽略：%s", js.length() > 60 ? js.substring(0, 60) : js);
            return "";
        }
        long started = System.currentTimeMillis();
        try {
            String result = JSEngine.getInstance().evalJS(code, url == null ? "" : url, rule);
            long cost = System.currentTimeMillis() - started;
            if (cost >= 3000L) {
                // 慢脚本是「点开转圈很久」的唯一线索：规则自己的网络请求都写在这段脚本里，
                // 它慢多久宿主就等多久，必须留下耗时。
                HikerLog.w("lazyRule 耗时 %dms script=%s", cost, briefScript(code));
            } else {
                HikerLog.d("lazyRule 耗时 %dms script=%s", cost, briefScript(code));
            }
            if (TextUtils.isEmpty(result) || "undefined".equalsIgnoreCase(result)) return "";
            return result.trim();
        } catch (Throwable e) {
            HikerLog.e("lazyRule 执行失败（耗时 %dms，脚本 %s）：%s",
                    System.currentTimeMillis() - started, briefScript(code), describeError(e));
            return "";
        }
    }

    /** 脚本开头一小段，日志里用来认「是哪一条规则在跑」。 */
    private static String briefScript(String code) {
        if (code == null) return "";
        String one = code.replaceAll("\\s+", " ").trim();
        return one.length() <= 120 ? one : one.substring(0, 120) + "…";
    }

    /**
     * 异常原文：规则脚本的错误 message 经常是 null 或只有一句废话，
     * 只打 {@code e.getMessage()} 等于没打，所以带类名、cause 和栈顶几帧。
     */
    public static String describeError(Throwable e) {
        if (e == null) return "null";
        StringBuilder sb = new StringBuilder();
        sb.append(e.getClass().getSimpleName()).append(": ").append(String.valueOf(e.getMessage()));
        Throwable cause = e.getCause();
        if (cause != null && cause != e) {
            sb.append(" <- ").append(cause.getClass().getSimpleName()).append(": ")
                    .append(String.valueOf(cause.getMessage()));
        }
        StackTraceElement[] frames = e.getStackTrace();
        for (int i = 0; i < frames.length && i < 4; i++) sb.append(" @").append(frames[i]);
        return sb.toString();
    }

    /** 条目 url 是不是「目录」（下一层列表），而不是「一部片」。 */
    public static boolean isDirUrl(String url) {
        if (TextUtils.isEmpty(url)) return false;
        if (url.startsWith("hiker://page/")) return true;
        int at = url.indexOf("@rule=");
        if (at < 0) return false;
        String base = url.substring(0, at);
        String ruleJs = url.substring(at + "@rule=".length());
        // @rule= 这条脚本自己指向「一个页面」时，它渲染出来的就是一层列表（顺丰 的分类入口就是这样：
        // hiker://empty##fypage@rule=js:$.require("hiker://page/video")），按目录处理。
        if (ruleJs.contains("hiker://page/") || ruleJs.contains("fypage")) return true;
        // 只有一种写法能确定是「用参数进详情」：hiker://empty?<参数>@rule=…
        // 它没有页面地址，参数就是详情入参（4K影视 的 vod_id / bt 都是），@rule 是详情脚本。
        if (base.startsWith("hiker://empty?")) {
            int q = base.indexOf('?');
            boolean hasQuery = q >= 0 && q + 1 < base.length() && !base.substring(q + 1).trim().isEmpty();
            if (hasQuery) return false;
        }
        // 普通网页地址 + @rule=：这条脚本就是这个页面的渲染逻辑，不是「一层目录」。
        // 全能影视的详情就这么写：https://站点/voddetail/127713.html#noHistory#@rule=js:require('common').renderDetail(MY_URL)。
        // 按目录处理会把它渲染成一层二级列表，选集点进去是 hiker:// 脚本地址，播放时报「这条地址无法识别」。
        // 真正带分页语义的目录写法（fypage / hiker://page/）在上面已经返回 true。
        if (base.startsWith("http://") || base.startsWith("https://")) return false;
        // 其余带 @rule= 的仍是目录：hiker://empty##http…（去抓这个地址的列表）这类没有真实页面的壳。
        return true;
    }

    /**
     * 伪页面地址：{@code https://x.com/@lazyRule=…} 这种「域名根 + 点击脚本」的写法。
     *
     * <p>它不是一个真页面，脚本本身负责取内容（规则常靠 putVar 写状态、由详情规则渲染），
     * 所以既不能当普通地址去请求，也不能把它当可播放地址。
     */
    public static boolean isPseudoPageUrl(String url) {
        if (TextUtils.isEmpty(url)) return false;
        int cut = url.indexOf("@lazyRule=");
        if (cut < 0) return false;
        String base = url.substring(0, cut).trim();
        String path = base.replaceFirst("^[a-zA-Z][a-zA-Z0-9+.\\-]*://[^/]+", "");
        return TextUtils.isEmpty(path) || "/".equals(path);
    }

}
