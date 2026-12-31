package com.fongmi.android.tv.plugin.hiker;

import android.text.TextUtils;

import com.fongmi.hiker.engine.HikerEngine;
import com.fongmi.hiker.service.parser.CommonParser;
import com.fongmi.hiker.ui.home.model.ArticleList;
import com.fongmi.hiker.ui.home.model.ArticleListRule;
import com.github.catvod.crawler.SpiderDebug;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;

/**
 * 海阔视图的页面控制器：宿主不再把规则拆成原生列表，而是「跑脚本 → 把条目原样交给页面渲染」。
 *
 * <p>它与 {@link HikerSpider} 是两条并行通道：
 * <ul>
 *   <li>{@link HikerSpider} 把规则翻译成宿主认的 {class, list, vod_play_url}，用于原生列表/详情；</li>
 *   <li>本类保留 hiker 的「一页 items」形态（含 col_type、richtext 的 html、chip 的 url），
 *       由 {@code assets/hiker-view} 那套前端按 col_type 摆位——排版件、筛选、分页提示这些
 *       在原生通道里必须过滤/猜测的东西，在这里全是页面自己的内容，不需要判断。</li>
 * </ul>
 *
 * <p>分工：本类只负责「取数 + 点击路由」，一行 HTML/CSS 都不产生；前端只负责渲染与焦点，
 * 不碰规则语义。点击语义照 hiker 的 {@code ArticleListFragment.clickItem}：先把
 * {@code @lazyRule=} 跑出结果，再把结果当地址继续路由（脚本常靠这一步写变量再
 * {@code refreshPage} 重算本页），所以判断顺序与 hiker 一致：脚本 → 页面/规则 → 目录 → 详情 → 播放。
 */
public class HikerPageSession {

    private static final String TAG = "hiker";
    /** {@code @lazyRule=} 套 {@code @lazyRule=} 的极端写法兜一个上限，别递归到栈溢出。 */
    private static final int MAX_REDIRECTS = 4;
    /** 单次「下一页」最多接受多少条，防止规则忽略页码时把内存吃满。 */
    private static final int MAX_PAGES = 200;
    /** 同一页的「下一页」连续装载失败多少次才真的关掉翻页（一次抖动不该把整页锁死）。 */
    private static final int MAX_NEXT_FAILS = 3;

    /** 一层页面：列表（含分类/推荐）或详情；详情层点条目就是播放。 */
    /** 四个筛选维度，顺序就是本体 initHeaders 的 class → area → year → sort。 */
    private static final String[] HEADER_DIMS = {"class", "area", "year", "sort"};

    private static class Page {

        String kind;
        String title;
        ArticleListRule rule;
        String url;
        int page = 1;
        boolean canPage;
        /** 下一页连续装载失败的次数：网络抖一下就永久翻不动是 bug，攒够上限才真的关掉翻页。 */
        int pageFails;
        /**
         * 上一次装载是不是「出错」（请求挂了 / 脚本抛异常）。
         *
         * <p>与「这一页本来就空」必须分开：规则里 {@code if(MY_PAGE>1){return []}} 是常见写法，
         * 第 2 页返回空数组是**到底**，不是失败。两者以前都走 {@code load} 返回 false，
         * 于是「只要一页没铺满就续下一页」的前端在收尾页收到 retry，弹「下一页没加载出来，稍后再试」。
         */
        boolean loadError;
        /** 这一层是搜索结果页：取数走 search 通道（MY_TYPE=search、关键词进 MY_KEYWORD）。 */
        boolean search;
        /** 这一层「这一部片」在宿主里的 vod_id：进详情时按原生列表同一算法算好，播放/历史都用它。 */
        String vodId;
        final List<ArticleList> raw = new ArrayList<>();
        final List<String> signatures = new ArrayList<>();
        /**
         * 页面顶部的分类/地区/年代/排序 chip（hiker 的 {@code initHeaders}）。
         * 它们是页面内容的一部分、跟着列表一起滚，不是宿主顶栏，也不参与翻页追加。
         */
        final List<ArticleList> headers = new ArrayList<>();
        /**
         * 四个维度（class/area/year/sort）的原始名字串与地址串，按 {@code &} 未切开地整份留着。
         *
         * <p>规则对象上的 {@code class_url} 等字段只放「当前生效的那一个取值」——fyclass / fyAll
         * 占位要替换成一个地址，塞不进整串。以前 chip 行就是从这个被覆盖过的字段里读的，于是切过一次
         * 分类之后剩下的 chip 全变成刚切的那一个：点「直播②」「直播③」都进同一个地址，还都被标成选中。
         */
        final String[] headerNames = new String[HEADER_DIMS.length];
        final String[] headerUrls = new String[HEADER_DIMS.length];
        /** 四个维度各自的当前取值，chip 的选中态与写回规则都用它。 */
        final String[] headerCurrent = new String[HEADER_DIMS.length];
        /** 当前替换 fyAll 的维度，与 {@link #headerCurrent} 一起写回规则。 */
        String headerDim;
    }

    private final String siteKey;
    private final String siteId;
    /** 建会话时的源配置：源被改过（api 变了）就不能复用旧会话，得按新配置重建。 */
    private String api;
    private final Deque<Page> stack = new ArrayDeque<>();

    public HikerPageSession(String siteKey, String api) {
        this.siteKey = siteKey;
        this.siteId = HikerSpider.siteIdOf(api);
    }

    public String getSiteKey() {
        return siteKey;
    }

    // ---------------------------------------------------------------- 打开与翻页

    /**
     * 同一个源的会话按 siteKey 常驻：海阔视图是 WebView，占内存大，播放 1080p 时
     * 系统很容易把这个后台 Activity 回收掉。Activity 重建时如果会话重新 new 一个，
     * 页面栈就只剩首页，「详情 → 返回」直接变成「退出海阔视图」。
     *
     * <p>所以会话跟着源走、不跟着 Activity 实例走：Activity 重建时拿回同一个会话
     * （栈和已抓到的条目都还在），只有用户真的离开（finish）时才释放。
     */
    private static final java.util.Map<String, HikerPageSession> POOL = new java.util.HashMap<>();

    public static synchronized HikerPageSession attach(String siteKey, String api) {
        String key = siteKey == null ? "" : siteKey;
        HikerPageSession cached = POOL.get(key);
        if (cached != null && TextUtils.equals(cached.api, api)) return cached;
        HikerPageSession created = new HikerPageSession(key, api);
        created.api = api;
        POOL.put(key, created);
        return created;
    }

    /** 用户真的离开海阔视图（Activity finish）时释放，下次进来重新从首页开始。 */
    public static synchronized void release(String siteKey) {
        HikerPageSession cached = POOL.remove(siteKey == null ? "" : siteKey);
        // 详情页那份按影片隔离的 storage 只在内存里，离开这个源就一起丢掉：
        // 它只是「这一页的 UI 状态」，跨会话记着没有意义，留着只会越攒越多。
        if (cached != null) {
            com.fongmi.hiker.service.parser.JSEngine.releaseStorageScope("D|" + cached.siteId + "|");
        }
        com.fongmi.hiker.service.parser.JSEngine.getInstance().setStorageScope("");
    }

    /**
     * 当前页面的地址。宿主取图时要按它补默认 Referer（本体 {@code GlideUtil.getGlideUrl}
     * 就是拿当前页 url 的域名当 Referer），分类页/详情页/搜索页都在栈里，栈空时给空串。
     */
    public String currentUrl() {
        Page page = stack.peek();
        return page == null || page.url == null ? "" : page.url;
    }

    /**
     * 页面加载完要的入口状态：会话里还有栈（说明是 Activity 重建）就回到栈顶那一页，
     * 否则从首页开始。重建后直接给 state，页面不用重新跑一遍规则，返回也能逐级退回去。
     */
    public JSONObject resume() {
        if (stack.isEmpty()) return open();
        SpiderDebug.log(TAG, "hikerView 恢复会话 site=%s 栈深=%d 当前页=%s kind=%s 条数=%d",
                siteId, stack.size(), brief(stack.peek().title), stack.peek().kind, stack.peek().raw.size());
        return state();
    }

    /**
     * 长按一条条目要弹的菜单（hiker 的 {@code ArticleListFragment#onLongClick}）。
     *
     * <p>本体按 col_type 分两套：普通条目给「访问链接/下载资源/批量下载/批量投屏/外部打开/
     * 网站首页/调试数据/复制链接」，{@code rich_text}/{@code long_text} 只给「自由复制/调试数据」。
     * 本地没有下载器、没有投屏队列，硬摆上去点了只会什么都不发生，所以这两项不带；
     * 其余每项都能真的落到宿主能力上（访问=click、外部打开=浏览器、网站首页=hiker://home）。
     *
     * <p>地址不放进 itemJson（列表渲染用不着它），长按要复制/外部打开时才在这里按需取。
     */
    public JSONObject menu(int index) {
        Page page = stack.peek();
        if (page == null) return error("没有打开的页面");
        int at = index;
        if (at >= page.raw.size() || at < 0) {
            // 负下标在本会话里表示「分类行」，那些条目没有链接菜单。
            if (index < 0 && page.headers != null && -index - 1 < page.headers.size()) {
                return error("分类行没有长按菜单");
            }
            return error("条目已失效，请刷新");
        }
        ArticleList item = page.raw.get(at);
        String type = item.getType() == null ? "" : item.getType();
        String url = item.getUrl() == null ? "" : item.getUrl();
        boolean text = "rich_text".equals(type) || "long_text".equals(type);
        JSONArray items = new JSONArray();
        if (text) {
            addMenuItem(items, "copy_text", "自由复制");
        } else {
            addMenuItem(items, "open", "访问链接");
            addMenuItem(items, "copy", "复制链接");
            addMenuItem(items, "external", "外部打开");
            addMenuItem(items, "home", "网站首页");
        }
        addMenuItem(items, "debug", "调试数据");
        JSONObject root = new JSONObject();
        put(root, "ok", true);
        put(root, "index", at);
        put(root, "title", item.getTitle() == null ? "" : item.getTitle());
        put(root, "type", type);
        put(root, "url", text ? "" : url);
        put(root, "text", text ? (item.getContent() == null ? item.getTitle() : item.getContent()) : "");
        put(root, "debug", debugOf(item));
        put(root, "items", items);
        SpiderDebug.log(TAG, "hikerView 长按菜单 site=%s index=%d type=%s 项=%d url=%s",
                siteId, at, type, items.length(), brief(url));
        return root;
    }

    /** 调试数据：本体菜单「调试数据」弹的就是这一条的完整字段，排查规则时全靠它。 */
    private static String debugOf(ArticleList item) {
        if (item == null) return "";
        try {
            return com.alibaba.fastjson.JSON.toJSONString(item, true);
        } catch (Throwable e) {
            return String.valueOf(item);
        }
    }

    private static void addMenuItem(JSONArray items, String id, String label) {
        JSONObject one = new JSONObject();
        put(one, "id", id);
        put(one, "label", label);
        try {
            items.put(one);
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "hikerView 菜单项写入失败 id=%s err=%s", id, describe(e));
        }
    }

    /**
     * 打开这个源的首页。返回可直接交给页面的状态。 */

    public JSONObject open() {
        ArticleListRule rule = rule();
        if (rule == null) return error("规则不存在或无法解析");
        stack.clear();
        Page page = new Page();
        page.kind = "list";
        page.title = rule.getTitle();
        page.rule = rule;
        // 四个维度的名字串/地址串先整份抄进页面，之后才允许把规则上的字段改成「当前取值」：
        // 规则对象的 class_url 只能放一个地址（fyclass / fyAll 要替换成一个真地址），
        // 但 chip 行要的是整份列表，两者必须分开存。
        captureHeaders(page, rule);
        // 进站时各维度的「当前取值」只留第一段（hiker 的 ArticleListFragment.setText 就是这么做的）：
        // 不留的话规则里的 fyclass 占位会被整串「a&b&c」替换进去，地址直接是坏的。
        // 规则里有的站用 {@code fyAll} 一个占位塞四种维度，到底替换成哪个由 firstHeader 决定
        // （hiker 的 ArticleListFragment#instance 按 class → area → year → sort 挑第一个非空的）。
        page.headerDim = firstHeaderOf(page);
        applyHeaders(page, rule);
        page.url = firstPageUrl(rule);
        // 进站初始化：规则把页码/当前分类写在变量表里（putMyVar），本体这些变量只在内存、进程重启即丢，
        // 每次打开都从第 1 页开始。视图这里直接跑规则、不走宿主的 homeContent，所以必须自己清一次，
        // 否则重进站点会直接落到上次翻到的深页，那一页不带分类行，分类栏在视图里整条消失。
        HikerEngine.resetRuleVars(page.rule);
        // 视图打开一页＝本体新开一个列表窗口：页面变量（putVar/getVar）也跟着从空开始，
        // 否则上一个窗口写的「当前展开的栏目」会带进这一页。
        HikerEngine.resetPageVars();
        SpiderDebug.log(TAG, "hikerView open 进站初始化：清规则运行期变量 title=%s", rule.getTitle());
        // 脚本里的 MY_PAGE 取的是规则对象上的页码（HikerEngine.parse → rule.getPage()），
        // 不写回这里，首页之后翻页读到的还是上一次留下的页码。
        page.rule.setPage(page.page);
        if (!load(page, false)) return error("规则脚本没有给出页面内容");
        stack.push(page);
        return state();
    }

    /** 当前页的下一页（hiker 的 onLoadMore：地址里没有 fypage 就没有下一页）。 */
    public JSONObject more() {
        Page page = stack.peek();
        if (page == null) return error("没有打开的页面");
        if (!page.canPage) return json("canPage", false);
        if (page.page >= MAX_PAGES) return json("canPage", false);
        int before = page.raw.size();
        int pageNo = page.page + 1;
        String url = CommonParser.parsePageClassUrl(page.rule.getUrl(), pageNo, page.rule);
        // 关键：页码必须写回规则对象。HikerEngine 注入的 MY_PAGE 来自 rule.getPage()，
        // 只记在 Page 上脚本读不到——那就是每翻一页都重新返回第一页。
        page.rule.setPage(pageNo);
        Page next = new Page();
        next.kind = page.kind;
        next.title = page.title;
        next.rule = page.rule;
        next.url = url;
        next.page = pageNo;
        inheritHeaders(page, next);
        if (!load(next, false)) {
            // 规则对象的页取值先回滚，别让这一页的取值留在规则上。
            page.rule.setPage(page.page);
            applyHeaders(page, page.rule);
            if (!next.loadError) {
                // 脚本正常跑完、只是这一页什么都没有（规则里 `MY_PAGE>1 return []` 就是这种收尾页）：
                // 这是「到底」，不是失败 —— 关掉翻页、安静收尾，不给用户弹重试提示。
                page.pageFails = 0;
                page.canPage = false;
                SpiderDebug.log(TAG, "hikerView more 本页无内容（规则到底），停止翻页 site=%s page=%d url=%s",
                        siteId, pageNo, brief(url));
                return json("canPage", false);
            }
            // 装载失败（请求挂了、脚本报错）跟「已经到底」是两件事：以前这里直接回 canPage=false，
            // 前端把翻页一关就再也翻不动，用户只能退出重进。这里保留翻页，把这次失败记次数，
            // 连续 MAX_NEXT_FAILS 次才真的关。
            page.pageFails++;
            if (page.pageFails >= MAX_NEXT_FAILS) {
                page.canPage = false;
                SpiderDebug.log(TAG, "hikerView more 下一页连续装载失败 %d 次，停止翻页 site=%s page=%d",
                        page.pageFails, siteId, pageNo);
                return json("canPage", false);
            }
            SpiderDebug.log(TAG, "hikerView more 下一页装载失败（第 %d 次，保留翻页可重试）site=%s page=%d url=%s",
                    page.pageFails, siteId, pageNo, brief(url));
            JSONObject retry = json("canPage", true);
            put(retry, "retry", true);
            return retry;
        }
        page.pageFails = 0;
        // 规则不认页码时，第 N 页和上一页完全一样：比对内容签名，一样就不再追加（对齐 hiker 的 dataStr 比较）。
        String signature = signatureOf(next.raw);
        if (page.signatures.contains(signature)) {
            SpiderDebug.log(TAG, "hikerView more 与已加载页重复，停止翻页 site=%s page=%d", siteId, pageNo);
            page.canPage = false;
            return json("canPage", false);
        }
        page.page = pageNo;
        page.signatures.add(signature);
        page.canPage = next.canPage;
        page.raw.addAll(next.raw);
        // 追加完这一页后，引擎里的表只有刚 load 的那一页，要并回整页，否则点击比对基准是错的。
        syncEngineItems(page);
        JSONArray items = new JSONArray();
        int chrome = 0;
        for (int i = before; i < page.raw.size(); i++) {
            ArticleList item = page.raw.get(i);
            if (isPageChrome(item)) {
                chrome++;
                continue;
            }
            items.put(itemJson(item, i));
        }
        if (chrome > 0) {
            SpiderDebug.log(TAG, "hikerView more 追加时跳过页面骨架 %d 条 site=%s page=%d", chrome, siteId, pageNo);
        }
        // 这一页没有新增任何内容（全是骨架，或规则又把第一页回了一遍）：直接关掉翻页，
        // 否则前端「一屏没铺满就续下一页」会对着同一个地址连续请求。
        if (items.length() == 0) {
            SpiderDebug.log(TAG, "hikerView more 本页没有新增内容，停止翻页 site=%s page=%d", siteId, pageNo);
            page.canPage = false;
        }
        JSONObject result = state();
        put(result, "append", items);
        return result;
    }

    /** 地址自带页码模板（hiker 的 fypage / #autoPage#）：这一层能继续翻页。只看 @ 之前的地址主体。 */
    private static boolean isPagedListUrl(String url) {
        if (TextUtils.isEmpty(url)) return false;
        String head = url.split("@")[0];
        return head.contains("fypage") || head.contains("#autoPage#");
    }

    /**
     * 翻页追加时要跳过的「页面骨架」条目。
     *
     * <p>规则每页都会重新 push 一遍横幅、搜索框、分类/筛选 chip —— 它们是页面的装饰，不是这一页新增的内容。
     * 全量追加的结果就是翻到第二页时，横幅和搜索框在列表中间又出现一次。
     *
     * <p>只影响「下发」：{@code page.raw} 保持原样，条目下标不变，点击仍然按 raw 的下标定位。
     */
    private static boolean isPageChrome(ArticleList item) {
        if (item == null) return true;
        String col = item.getType() == null ? "" : item.getType().trim();
        String lower = col.toLowerCase();
        if ("scroll_button".equals(lower) || "input".equals(lower)
                || "blank_block".equals(lower) || "line".equals(lower)) return true;
        if (lower.contains("carousel")) return true;
        if (lower.startsWith("pic_1_card") || lower.startsWith("pic_1_full")) return true;
        return false;
    }

    /** 返回上一页；栈空了返回 {@code back=true}，由界面决定退出。 */
    public JSONObject back() {
        if (stack.size() <= 1) {
            stack.clear();
            return json("back", true);
        }
        stack.pop();
        Page page = stack.peek();
        syncEngineItems(page);
        return state();
    }

    /**
     * 引擎条目表的主人：规则名（与解析桥写入时同一口径）。
     *
     * <p>只用规则名，不带页面地址：同一页的两边拿到的地址写法并不完全一样
     * （解析桥拿到的是规则给的 {@code …/##1}，页面对象里是 {@code …/}），带上就会把
     * 本页自己的改动判成「别人的表」，chip 展开/简介展开这些靠 {@code updateItem} 的动作全失效。
     * 要挡的是「另一个站/另一条规则」的解析把表换掉，规则名足够区分。
     */
    private static String engineOwner(Page page) {
        if (page == null || page.rule == null) return "";
        String title = page.rule.getTitle();
        return title == null ? "" : title;
    }

    /**
     * 让引擎里的「本页条目表」与当前显示的页一致。
     *
     * <p>引擎那份表是每次 {@code load} 重建的，所以翻页（more）追加、回退（back）换页之后，
     * 它指向的其实是别的页。{@link #republishIfChanged} 用这份表判断「脚本改没改本页」，
     * 基准不一致就会误判：例如从详情返回列表后点分类，表里还是详情页的条目，
     * 一比就「变了」，界面会被换成上一页的内容。
     */
    private void syncEngineItems(Page page) {
        try {
            com.fongmi.hiker.service.parser.JSEngine.getInstance()
                    .setPageItems(page == null ? null : page.raw, null, engineOwner(page));
            SpiderDebug.log(TAG, "hikerView 引擎条目表与本页对齐 size=%d", page == null ? 0 : page.raw.size());
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "hikerView 对齐引擎条目表失败 page=%s err=%s",
                    page == null ? "null" : brief(page.title), describe(e));
        }
    }

    /** 重算当前页（脚本里 refreshPage / refreshX5WebView 的等价动作）。 */
    public JSONObject refresh() {
        Page page = stack.peek();
        if (page == null) return open();
        Page again = new Page();
        again.kind = page.kind;
        again.title = page.title;
        again.rule = page.rule;
        again.url = page.url;
        again.page = page.page;
        inheritHeaders(page, again);
        // 搜索结果页重算还是搜索结果：漏掉这个标记就会按首页脚本重跑，把结果页换成首页。
        again.search = page.search;
        // 「这一部片」的身份必须跟着页面走：详情页里换线路/换筛选都会 refreshPage，
        // 重建页面对象时漏掉 vodId，之后点选集就算不出整页剧集，只能退化成单条推送
        // （播放页只有一集、没有选集、播完即停）。这是页面身份，不是数据，重算不会改变它。
        again.vodId = page.vodId;
        // 重算的是「当前这一页」，MY_PAGE 必须还是它，否则翻到第 3 页再刷新会退回第 1 页。
        again.rule.setPage(again.page);
        if (!load(again, false)) return error("规则脚本没有给出页面内容");
        stack.pop();
        stack.push(again);
        return state();
    }

    // ---------------------------------------------------------------- 点击

    /**
     * 点第 {@code index} 条。
     *
     * @param value {@code input} 类型条目里用户输入的文本，其余条目传空
     */
    public JSONObject click(int index, String value) {
        Page page = stack.peek();
        if (page == null) return error("没有打开的页面");
        applyStorageScope(page);
        // 负下标是页面顶部那几行分类/筛选 chip（见 {@link #state()}）：点它等于本体的
        // {@code onClassClick}——换当前维度的取值后重载**同一页**，不往栈上压新页。
        if (index < 0) {
            int at = -index - 1;
            if (at >= page.headers.size()) return error("条目已变化，请刷新");
            return openClass(page, page.headers.get(at));
        }
        if (index >= page.raw.size()) return error("条目已变化，请刷新");
        ArticleList item = page.raw.get(index);
        String url = item.getUrl() == null ? "" : item.getUrl().trim();
        String col = item.getType() == null ? "" : item.getType();
        // 「点了没反应」只能靠这条定位：是这一条根本没有地址（脚本挂了别的字段），
        // 还是地址跑完脚本什么也没改（refreshPage 没被调用、条目也没变）。
        SpiderDebug.log(TAG, "hikerView 点击 index=%d col=%s title=%s url=%s extra=%s", index, col,
                brief(item.getTitle()), brief(url), brief(item.getExtra()));
        String before = signatureOf(page.raw);
        // 脚本里 refreshPage() 的语义是「重算本页」：它只把状态写进变量，本条目的数据一个字都没改，
        // 光比对条目表永远看不出变化。海阔收到这个调用就重跑页面脚本，宿主也必须跟着重跑 —
        // 否则表现就是「点了没反应，点右上角刷新才有新页面」。
        int refreshBefore = com.fongmi.hiker.service.parser.JSEngine.getInstance().refreshPageCount();
        JSONObject result;
        if ("input".equals(col) || "icon_1_search".equals(col)) {
            // input 的 url 是「拿到输入后要执行的脚本」，输入值就是脚本里 input 变量的值。
            String js = url;
            if (js.startsWith("js:")) js = js.substring("js:".length());
            String resolved = HikerEngine.lazyRule(js, value == null ? "" : value, page.rule);
            // 输入框的脚本返回的地址同样是「脚本解析出来的」，直链判定要带着这个事实走。
            result = route(resolved, page, item, 1, index, true);
        } else if (!TextUtils.isEmpty(value)) {
            // 富文本里点的是某个 <a>：海阔本体拿 href 当地址处理，条目自己的 url 只是 javascript:;。
            // 页面的「展开简介」正是这种写法，只认 item.url 就永远展开不了。
            SpiderDebug.log(TAG, "hikerView 点击富文本链接 index=%d href=%s", index, brief(value));
            result = route(value, page, item, 0, index);
        } else {
            result = route(url, page, item, 0, index);
        }
        // 这一次点击要展示的东西（图集/正文/起播/外跳/提示）直接交给页面，不再参与「本页条目变了没有」的判断：
        // 图集是规则算出来的成品（54 张图 + 每张的解密脚本），拿它去比条目、再换成本页列表等于把它扔掉。
        // 日志实证：pics 54 张刚下发，紧接着「点击后条目变化，按 refreshPage 重绘 count=66」把它换成了列表。
        if (isPresentationResult(result)) {
            // 例外的组合是「只弹一句提示 + refreshPage」：规则常用它做本页状态的开关
            // （{@code putVar('item', …)；；refreshPage(false)；；return 'toast://已展开 …'}）。
            // 以前一律直接返回，refreshPage 就被这一次 return 吞掉：界面只弹「已展开」，
            // 状态变量却在翻转，于是再点一次变成「已收起」，页面始终不动。
            // 只认「纯 toast」：带 pics/text/playing/external/back/error 的结果照旧直接交给页面。
            if (isToastOnly(result) && stack.peek() == page
                    && com.fongmi.hiker.service.parser.JSEngine.getInstance().refreshPageCount() != refreshBefore) {
                String toast = result.optString("toast", "");
                JSONObject repainted = republishIfChanged(page, before, null);
                if (repainted == null) {
                    SpiderDebug.log(TAG, "hikerView 点击脚本 toast+refreshPage，条目未变，重跑本页 site=%s index=%d", siteId, index);
                    repainted = refresh();
                } else {
                    SpiderDebug.log(TAG, "hikerView 点击脚本 toast+refreshPage，按内存条目重绘 site=%s index=%d", siteId, index);
                }
                if (repainted != null && !repainted.has("error")) {
                    // 重绘后的整页状态里带上提示：页面先转 toast 再照常渲染这一页（见 hiker-view 的 renderState）。
                    put(repainted, "toast", toast);
                    return repainted;
                }
            }
            SpiderDebug.log(TAG, "hikerView 点击结果是展示内容，直接交给页面 site=%s index=%d", siteId, index);
            return result;
        }
        // 页面已经被这次点击推到新一层（进了详情/目录）就不该再重算旧页。
        if (stack.peek() == page
                && com.fongmi.hiker.service.parser.JSEngine.getInstance().refreshPageCount() != refreshBefore) {
            // refreshPage 的语义是「按内存里已经改好的条目重绘本页」，不是重新抓一遍页面：
            // 脚本常把新内容直接写进条目（简介展开、分类切换都是这么画的），
            // 这里要是重跑规则，脚本刚写进去的状态会被重新执行一遍覆盖掉——
            // 表现为「点展开，右上角闪一下刷新提示，简介还是折叠的」。
            JSONObject republished = republishIfChanged(page, before, null);
            if (republished != null) {
                SpiderDebug.log(TAG, "hikerView 点击脚本调用 refreshPage，按内存条目重绘 site=%s index=%d", siteId, index);
                return republished;
            }
            SpiderDebug.log(TAG, "hikerView 点击脚本调用 refreshPage 但条目未变，重跑本页 site=%s index=%d", siteId, index);
            return refresh();
        }
        return republishIfChanged(page, before, result);
    }

    /** 这次点击的结果是不是「要直接展示/执行的东西」，而不是「本页条目重绘」。 */
    private static boolean isPresentationResult(JSONObject result) {
        if (result == null) return false;
        return result.has("pics") || result.has("text") || result.has("playing")
                || result.has("external") || result.has("toast") || result.has("error") || result.has("back");
    }

    /** 结果只有一句提示，没有再要展示别的东西（可以和 refreshPage 叠加的那种）。 */
    private static boolean isToastOnly(JSONObject result) {
        if (result == null || !result.has("toast")) return false;
        return !result.has("pics") && !result.has("text") && !result.has("playing")
                && !result.has("external") && !result.has("back") && !result.has("error");
    }

    /**
     * 点击脚本常常不返回新地址，而是用 {@code setResult / addItemAfter / deleteItemByCls} 直接改本页条目
     * （分类切换、局部重绘都是这么写的），最后返回 {@code hiker://empty}。海阔收到这些调用会立刻重绘，
     * 宿主之前把 {@code hiker://empty} 一律当「什么都不做」，结果就是点分类、点 chip 只有焦点没有反应。
     *
     * <p>所以点完比对一次引擎里的条目表：变了就是脚本要求重绘，把新状态推给页面。
     * 用引擎条目表（{@code JSEngine#getPageItems}）而不是重跑规则：hiker 的 refreshPage 是重绘内存里的
     * 条目，不会重新请求网络，重跑会多打一次站点、还可能丢掉脚本刚写进去的状态。
     *
     * @return 重绘后的整页状态；条目没变（或已经跳到别的页）时返回 {@code null}，由调用方决定后续动作
     */
    private JSONObject republishIfChanged(Page page, String before, JSONObject unchanged) {
        if (stack.peek() != page) return unchanged;
        List<ArticleList> latest;
        try {
            // 必须按主人取：引擎是进程级单例，一份条目表会被「另一个站/另一页」的解析整个换掉，
            // 读到别人的表就会把它的条目当成「本页被脚本改了」推上去（串站）。
            latest = com.fongmi.hiker.service.parser.JSEngine.getInstance().getPageItemsIfOwner(engineOwner(page));
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "hikerView 点击后取本页条目失败 site=%s err=%s", siteId, describe(e));
            return unchanged;
        }
        if (latest == null) {
            SpiderDebug.log(TAG, "hikerView 引擎条目表已属别的页，不按它重绘本页 site=%s 本页=%s", siteId, brief(engineOwner(page)));
            return unchanged;
        }
        if (latest.isEmpty()) return unchanged;
        String after = signatureOf(latest);
        if (after.equals(before)) return unchanged;
        SpiderDebug.log(TAG, "hikerView 点击后条目变化，按 refreshPage 重绘 site=%s before=%s after=%s count=%d",
                siteId, before, after, latest.size());
        page.raw.clear();
        page.raw.addAll(latest);
        return state();
    }

    /**
     * 输入框内容变化：hiker 的 {@code extra.onChange} 是一段脚本，作用是「边输入边把值存进变量」，
     * 用户回车时 url 里那段脚本才有变量可读。这里照跑一遍，不产出页面变化。
     */
    public JSONObject change(int index, String value) {
        Page page = stack.peek();
        if (page == null || index < 0 || index >= page.raw.size()) return json("noop", true);
        ArticleList item = page.raw.get(index);
        String extra = item.getExtra();
        if (TextUtils.isEmpty(extra)) return json("noop", true);
        try {
            String js = new JSONObject(extra).optString("onChange", "");
            if (TextUtils.isEmpty(js)) return json("noop", true);
            if (js.startsWith("js:")) js = js.substring(3);
            HikerEngine.lazyRule(js, value == null ? "" : value, page.rule);
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "hikerView onChange 执行失败 index=%d err=%s", index, describe(e));
        }
        return json("noop", true);
    }

    private JSONObject route(String url, Page page, ArticleList item, int depth, int index) {
        return route(url, page, item, depth, index, false);
    }

    /**
     * @param fromScript 这条地址是规则脚本（{@code @lazyRule}）解析出来的。
     *                   海阔本体把「脚本给的 http(s)」当最终取流地址直接播，不再按扩展名判嗅探；
     *                   视图这边已经替规则跑完脚本，同样的事实必须一路带到播放那一步，
     *                   否则 {@code /stream/xxx?ts=&sign=} 这种没有后缀的音频流会被判成网页去嗅探。
     */
    private JSONObject route(String url, Page page, ArticleList item, int depth, int index, boolean fromScript) {
        if (depth > MAX_REDIRECTS) {
            SpiderDebug.log(TAG, "hikerView 跳转层数过多，停止 url=%s", brief(url));
            return error("规则跳转层数过多");
        }
        if (TextUtils.isEmpty(url) || "javascript:;".equals(url)) {
            // 纯展示条目（rich_text / 图片行）：点了什么都不做。
            return json("noop", true);
        }
        if (url.startsWith("toast://")) return json("toast", url.substring("toast://".length()).trim());
        if (url.startsWith("hiker://home")) return open();
        if (url.startsWith("hiker://search")) return openSearch(url);
        if (url.startsWith("javascript:")) {
            // 海阔把这类点击当「在内置网页里执行这段脚本」：脚本几乎都是
            // document.write('<meta…><article>…</article>')，写出来就是文章本体
            // （网易新闻的每条、每日一文的正文都是这个形态）。正文里的视频也必须在
            // 真网页上下文里才能播，所以不按富文本渲染，直接交给内置网页。
            boolean opened = HikerUi.openWebScript(url, item == null ? "" : HikerSpider.stripHtml(item.getTitle()));
            return opened ? json("noop", true) : error("这条网页脚本无法执行");
        }
        // 网页块（x5_webview_single 等）：这一条本身就是一张网页（全网热搜 就是它）。
        // 海阔本体把网页直接铺在这一层；宿主没有内嵌网页块，以前按普通 http 去抓，
        // 抓回来的页面没有可解析的内容，于是整页空白。这里直接交内置浏览器。
        String itemCol = item == null || item.getType() == null ? "" : item.getType().trim();
        if (itemCol.startsWith("x5_webview") && (url.startsWith("http://") || url.startsWith("https://"))) {
            boolean opened = HikerUi.openWebPage(url, item == null ? "" : HikerSpider.stripHtml(item.getTitle()));
            return opened ? json("noop", true) : error("网页无法打开");
        }
        if (url.startsWith("x5Rule://") || url.startsWith("x5WebView://")) {
            JSONObject sniffed = x5Rule(url, page, item, index, fromScript);
            if (sniffed != null) return sniffed;
        }
        if (url.startsWith("x5://") || url.startsWith("webview://")) {
            String target = url.replaceFirst("^[a-zA-Z0-9]+://", "");
            if (target.startsWith("http")) return json("external", target);
        }
        if (url.contains("@lazyRule=") && isOwnSuffix(url, "@lazyRule=")) {
            int at = url.indexOf("@lazyRule=");
            String base = url.substring(0, at);
            String js = url.substring(at + "@lazyRule=".length());
            String resolved = HikerEngine.lazyRule(js, base, page.rule);
            SpiderDebug.log(TAG, "hikerView click lazyRule base=%s ret=%s", brief(base), brief(resolved));
            if (TextUtils.isEmpty(resolved)) {
                // 脚本什么都没给（常见于「点了只为了写变量」），照 hiker 的做法把本页重算一次。
                return refresh();
            }
            return route(resolved, page, item, depth + 1, index, true);
        }
        if (url.contains("@rule=") && HikerEngine.isDirUrl(url)) {
            ArticleListRule next = HikerEngine.ruleFromItem(page.rule, url, item.getExtra());
            if (next != null) return openList(next, next.getUrl(), item.getTitle(), item);
        }
        // hiker://page/<path> 只是「打开规则里的这一页」，它是详情还是列表由页规则自己决定。
        // 青花瓷影视 每张海报的地址就是 hiker://page/erji?…&vid=…，而 erji 页是详情页
        // （详情头 + 选集 + 播放解析）。以前 isDirUrl 一律当目录，点海报就建出一层 list 页：
        // 选集拿不到、线路名落成兜底、地址原样送出去就是「播放地址加载失败」。
        // 判据只看规则事实（该页规则里有没有取流写法），见 HikerSpider.isDetailPageItem。
        if (HikerSpider.isDetailPageItem(url, HikerSpider.pageRulesOf(page.rule))) {
            SpiderDebug.log(TAG, "hikerView 点击的 hiker://page 是详情页，按详情打开 url=%s", brief(url));
            return openDetail(url, item.getTitle(), item.getExtra(), item, fromScript);
        }
        if (HikerEngine.isDirUrl(url)) {
            ArticleListRule next = HikerEngine.nextPage(page.rule, url, item.getExtra());
            if (next != null) return openList(next, next.getUrl(), item.getTitle(), item);
            return error("找不到这条目录对应的页面规则");
        }
        if (url.startsWith("hiker://empty")) {
            // 只有「没有 @rule=、也没有载荷」的 hiker://empty 才是真正的什么都不做
            // （选中态 chip、占位按钮：脚本已经把本页条目改完，republishIfChanged 会重绘）。
            // 带 @rule= 的 `hiker://empty?vod_id=…@rule=js:…detail()` 是海报卡最常用的「用参数进详情」写法，
            // 之前一律在这里吃掉，表现就是「点海报只有焦点、什么都不发生」。
            // 带载荷的 `hiker://empty##<id>`（没有 @rule=）同样是详情入口：detail 脚本从 MY_URL 的
            // ## 后面取 id（17K小说 的书卡就是这个形态）。以前这条也被当空操作，日志是
            // 「hikerView 点击 hiker://empty 无 @rule=，按空操作返回」，表现就是「点书没反应」。
            if (!url.contains("@rule=")) {
                if (HikerEngine.isEmptyUrlPayload(url)) {
                    SpiderDebug.log(TAG, "hikerView 点击 hiker://empty 带载荷，按详情路由 index=%d url=%s",
                            index, brief(url));
                    return openDetail(url, item.getTitle(), item.getExtra(), item, fromScript);
                }
                SpiderDebug.log(TAG, "hikerView 点击 hiker://empty 无载荷无 @rule=，按空操作返回 index=%d", index);
                return json("noop", true);
            }
            SpiderDebug.log(TAG, "hikerView 点击 hiker://empty 带 @rule=，按详情路由 index=%d url=%s", index, brief(url));
        }
        // 播放包：脚本 return 的是 {"urls":[…],"names":[…],"headers":[…]}，不是页面地址。
        // 本体 UrlDetector 判它是视频、HttpParser.getPlayData 把它解析成 PlayData 再播；
        // 以前这里没有这个分支，JSON 被当成详情页地址往下走，解析必然为空，
        // 表现就是「点了没反应」（汽水音乐点歌、点播列表里带播包源的剧集）。
        if (looksLikePlayData(url)) {
            SpiderDebug.log(TAG, "hikerView 点击返回播放包，直接交给播放器 len=%d", url.length());
            return play(url, HikerSpider.stripHtml(item.getTitle()), index, fromScript);
        }
        // 详情页上的每一条就是这一集：地址本身已经是末层（@lazyRule 已在上文跑过，播放列表文本、
        // `url;header` 这种写法都由 playerContent 统一处理），直接交给播放器。
        if ("detail".equals(page.kind)) return play(url, HikerSpider.stripHtml(item.getTitle()), index, fromScript);
        // 列表页反过来永远不是「播这一条」：海阔的列表点击只会进下一层（目录 / 详情），
        // 只有图集 pics://、磁力 magnet: 和本身就是视频直链的条目才当场打开。
        // 之前这里用「地址里同时有 $ 和 http 就当播放列表」的粗判据，把
        // `hiker://empty?vod_id=…&p=https%3A%2F%2F…@rule=js:$.require(…).detail()` 这种海报卡
        // （p= 带 http、脚本里带 $）判成了播放，表现就是「大部分海报点不进详情、只弹一句没有可播地址」。
        if (isDirectMedia(url)) return play(url, HikerSpider.stripHtml(item.getTitle()), index, fromScript);
        // 入口地址自带页码模板（hiker 的 fypage / #autoPage#）：这一层本身是**能继续翻页的列表**，
        // 即使规则配了 detail_find_rule 也必须按 list 打开，不能按详情。
        // YTB视频 就是这种写法：首页 find_rule 给每条分类拼 `…/api/videosort/<id>?orderby=new&page=fypage`，
        // 规则同时配了 detail_find_rule。以前这里一律 openDetail → page.kind="detail" →
        // load() 里 canPage 恒为 false（判据是 !detail && 地址含 fypage），视图里点开分类看得见第一页、
        // 底部再怎么拉也翻不出第二页；原生列表走 HikerSpider 另一套（NEXT_URL_CACHE + 页码），所以正常。
        if (!url.contains("@rule=") && isPagedListUrl(url) && !TextUtils.isEmpty(page.rule.getDetail_find_rule())) {
            ArticleListRule paged = HikerEngine.ruleFromDetail(page.rule, url, item.getExtra());
            if (paged != null) {
                SpiderDebug.log(TAG, "hikerView 入口地址自带页码，按可翻页列表打开 url=%s", brief(url));
                return openList(paged, url, item.getTitle(), item);
            }
        }
        // 自带详情脚本 / 规则配了详情层 / 普通网页地址：进详情。
        if (url.contains("@rule=") || !TextUtils.isEmpty(page.rule.getDetail_find_rule()) || url.startsWith("http")) {
            return openDetail(url, item.getTitle(), item.getExtra(), item, fromScript);
        }
        // 没有详情层可用、地址又是播放列表文本（`第1集$http…`）：这份列表本身就是这一页的内容，
        // 只能当场交给播放器。
        if (url.contains("$") && url.contains("http")) return play(url, HikerSpider.stripHtml(item.getTitle()), index, fromScript);
        return error("这条地址无法识别");
    }

    /**
     * 这个后缀是不是「这条地址自己的」后缀。
     *
     * <p>{@code @rule=} 之后整段都是这一条的详情/取值脚本，脚本里出现的
     * {@code @lazyRule=} 只是脚本文本（规则会用 {@code $('').lazyRule(...)} 拼链接，或者像
     * 藏书阁·故事会那样直接把它拼进一段 HTML 的 {@code href} 里），不是地址的后缀。
     *
     * <p>踩过的坑（日志实证）：故事会 展开出来的故事条目，其 {@code @rule=js:((title,href)=>…)}
     * 脚本里给「字号+」拼了 {@code href="hiker://empty@lazyRule=.js:setItem(`fontsize`…)"}。
     * 宿主在整串（脚本也在内）里 indexOf 到内层的 {@code @lazyRule=}，把脚本从中间截断去跑，
     * 结果 {@code JS 执行失败 … 在语句前面缺少 ";"}，返回空 → 按 refresh 处理 →
     * 用户看到的就是「点展开条目没反应」。
     */
    private static boolean isOwnSuffix(String url, String key) {
        int at = url.indexOf(key);
        if (at < 0) return false;
        int script = url.indexOf("@rule=");
        return script < 0 || at < script;
    }

    /**
     * 海阔的 {@code x5Rule://} / {@code x5WebView://}：「在内置网页里执行这段脚本，拿它的返回值」。
     *
     * <p>两种写法都要认：
     * <ul>
     *   <li>{@code x5Rule:///programs/123@(()=>{…_getUrls()…})()} —— 规则手工拼的（蜻蜓FM），
     *       前半段是页面地址、后半段是脚本；</li>
     *   <li>{@code x5WebView://javascript:var input="http…";(function(){…})()} —— {@code $().x5Rule(fn)}
     *       生成的写法，地址在脚本自己的 {@code var input} 里。</li>
     * </ul>
     *
     * <p>为什么不能像 {@code x5://} 那样只把网页交给浏览器：脚本要的地址是网页播放器加载音频时
     * 才出现的（页面上没有直链），必须一边加载一边把媒体请求记下来再让脚本挑。
     * 以前这里没认这两个前缀，蜻蜓FM 的广播点开就是「当前没有播放列表」。
     *
     * @return 播放/错误结果；不是这两种写法时返回 null，交回原流程
     */
    private JSONObject x5Rule(String url, Page page, ArticleList item, int index, boolean fromScript) {
        boolean webViewScheme = url.startsWith("x5WebView://");
        String body = url.substring(webViewScheme ? "x5WebView://".length() : "x5Rule://".length());
        String pageUrl = "";
        String js = "";
        if (body.startsWith("javascript:")) {
            // $().x5Rule(fn) 形态：地址在脚本自己的 var input 里
            String code = body.substring("javascript:".length());
            java.util.regex.Matcher m = java.util.regex.Pattern
                    .compile("var\\s+input\\s*=\\s*(\"(?:[^\"\\\\]|\\\\.)*\"|'(?:[^'\\\\]|\\\\.)*')").matcher(code);
            if (m.find()) {
                String raw = m.group(1);
                pageUrl = raw.substring(1, raw.length() - 1).replace("\\\"", "\"").replace("\\/", "/");
                js = (code.substring(0, m.start()) + code.substring(m.end())).trim();
            }
        } else {
            int at = body.indexOf("@");
            if (at > 0) {
                pageUrl = body.substring(0, at).trim();
                js = body.substring(at + 1).trim();
            }
        }
        if (TextUtils.isEmpty(js)) {
            SpiderDebug.log(TAG, "x5Rule 没有可执行脚本，按外跳处理 url=%s", brief(url));
            return TextUtils.isEmpty(pageUrl) ? null : json("external", pageUrl);
        }
        if (!pageUrl.startsWith("http")) {
            // 相对地址按这一页自己的站点拼：蜻蜓FM 给的是 /programs/123
            String home = page == null || page.rule == null ? "" : page.rule.getUrl();
            pageUrl = com.fongmi.hiker.service.parser.CommonParser.joinUrl(home, pageUrl);
        }
        // 请求头按规则来（UA/Cookie 常常决定这个页面能不能出播放器）
        java.util.Map<String, String> headers = new java.util.HashMap<>();
        String ua = page == null || page.rule == null ? "" : page.rule.getUa();
        if (!TextUtils.isEmpty(ua)) {
            try {
                headers.put("User-Agent", com.fongmi.hiker.constants.UAEnum.getByCode(ua).getContent());
            } catch (Throwable ignored) {
            }
        }
        java.util.List<String> blockRules = new java.util.ArrayList<>();
        String extra = item == null ? "" : item.getExtra();
        if (!TextUtils.isEmpty(extra)) {
            try {
                JSONArray blocks = new JSONObject(extra).optJSONArray("blockRules");
                for (int i = 0; blocks != null && i < blocks.length(); i++) blockRules.add(blocks.optString(i, ""));
            } catch (Throwable ignored) {
            }
        }
        if (js.startsWith(".js:")) js = js.substring(4);
        String sniffed = HikerWebCapture.evalWithSniff(pageUrl, headers, blockRules, 20000L, js);
        SpiderDebug.log(TAG, "x5Rule 执行 page=%s ret=%s", brief(pageUrl), brief(sniffed));
        if (TextUtils.isEmpty(sniffed)) return error("网页里没有取到可播放的地址");
        return play(sniffed, HikerSpider.stripHtml(item == null ? "" : item.getTitle()), index, true);
    }

    // ---------------------------------------------------------------- 页面装载

    /**
     * 切换分类/地区/年代/排序（hiker 的 {@code onClassClick}）。
     *
     * <p>本体换的是<strong>同一个页面</strong>：把这一维度的取值写回规则、{@code firstHeader}
     * 指向它、页码回到 1，再把列表重载一遍；历史里不留一条「上一个分类」，返回键还是回到进这条
     * 列表之前的地方。所以这里替换栈顶，不压新页。
     */
    private JSONObject openClass(Page current, ArticleList chip) {
        if (current == null || chip == null) return error("没有打开的页面");
        ArticleListRule rule = current.rule;
        if (rule == null) return error("规则不存在或无法解析");
        String dim = TextUtils.isEmpty(chip.getDesc()) ? "class" : chip.getDesc();
        String value = chip.getUrl() == null ? "" : chip.getUrl();
        rule.setPage(1);
        Page next = new Page();
        next.kind = "list";
        next.title = current.title;
        next.rule = rule;
        // chip 行始终是完整的那几行：切分类只改这一页的「当前取值」，规则对象上的字段由 applyHeaders
        // 按当前取值写一遍（写进去的就是这一个值，不能反过来拿它当 chip 行的数据源）。
        inheritHeaders(current, next);
        next.headerDim = dim;
        next.headerCurrent[dimIndexOf(dim)] = value;
        applyHeaders(next, rule);
        next.url = firstPageUrl(rule);
        if (!load(next, false)) return error("这个分类没有内容");
        stack.pop();
        stack.push(next);
        SpiderDebug.log(TAG, "hikerView 切换分类 site=%s dim=%s name=%s url=%s 条数=%d",
                siteId, dim, brief(chip.getTitle()), brief(next.url), next.raw.size());
        return state();
    }

    private JSONObject openList(ArticleListRule rule, String url, String title, ArticleList item) {
        Page page = new Page();
        page.kind = "list";
        page.title = TextUtils.isEmpty(title) ? rule.getTitle() : title;
        page.rule = rule;
        // 第 1 页真地址：条目 url 里带的是规则模板原文（…##fypage），必须换成页码 1 再交给脚本，
        // 否则规则拿到 pageNo=fypage，服务端回空 body，页面就是「这一页没有内容」。
        page.url = listFirstPageUrl(TextUtils.isEmpty(url) ? rule.getUrl() : url, rule);
        // 同一份规则、同一套分类：子列表页的 chip 行要跟父页一致（整份列表 + 当前取值）。
        inheritHeaders(stack.peek(), page);
        // 这一页是「点某一条进来的」，就按那条算宿主的 vod_id——与 openDetail 用同一个函数，
        // 同一部片从原生列表进、从海阔视图进才会落在同一个 id 上（历史、续播一致）。
        // 必须在这里算：规则把书/片详情写成页面模板（@rule 脚本里带 hiker://page/…）时，
        // isDirUrl 判它是目录地址，宿主建出来的是 list 页，没有 vod_id 就点选集只能推单条、
        // 播完停在片尾（聚合听书这类音频书源就是这样）。
        page.vodId = vodIdOfEntry(stack.peek(), item, page.url, page.title,
                item == null || item.getExtra() == null ? "" : item.getExtra());
        if (!load(page, false)) return error("这一页没有内容");
        // 这一层其实是「一页到底的正文」（小说章节页/文章页）：交书架阅读器，不再当一层网页渲染。
        JSONObject readPage = readPageLaunch(page);
        if (readPage != null) return readPage;
        stack.push(page);
        return state();
    }

    /**
     * 搜索结果页：{@code hiker://search?rule=…&s=关键词} 是海阔的搜索入口地址
     * （规则的输入框条目就是这么拼出来的），它是一层**列表页**，不是详情页。
     *
     * <p>之前它落到 openDetail：detail 脚本拿搜索地址当 vod 去解析，必然「解析ID失败」→
     * 页面为空 → 弹「详情页没有内容」，搜索根本进不去。
     *
     * <p>取数走 {@link HikerEngine#search}：与首页同一套页面脚本，差别只有 MY_TYPE=search、
     * MY_KEYWORD=关键词，解析规则用 searchFind（写 * 时复用首页 find_rule）。
     * 规则名参数忽略 —— 海阔视图只跑当前这一条规则。
     */
    private JSONObject openSearch(String url) {
        // 搜索用「源自己的那条规则」：详情页可能是条目 @rule 派生的子规则，未必带 search_url。
        ArticleListRule rule = rule();
        if (rule == null || TextUtils.isEmpty(rule.getSearch_url())) {
            Page root = stack.peekLast();
            if (root != null && root.rule != null && !TextUtils.isEmpty(root.rule.getSearch_url())) rule = root.rule;
        }
        if (rule == null) return error("规则不存在或无法解析");
        String key = queryParam(url, "s");
        if (TextUtils.isEmpty(key)) return error("搜索关键词为空");
        if (TextUtils.isEmpty(rule.getSearch_url())) return error("这个源没有配置搜索");
        Page page = new Page();
        page.kind = "list";
        page.search = true;
        page.title = key;
        page.rule = rule;
        page.url = HikerSpider.searchUrl(rule.getSearch_url(), key);
        inheritHeaders(stack.peek(), page);
        if (!load(page, false)) return error("没有搜到内容");
        stack.push(page);
        SpiderDebug.log(TAG, "hikerView 搜索 site=%s key=%s url=%s 条数=%d",
                siteId, key, brief(page.url), page.raw.size());
        return state();
    }

    /**
     * 这一条在当前页条目里的下标（按对象同一性找）。
     *
     * <p>视图的点击是先跑 {@code @lazyRule} 再把结果当地址播，所以走到播放时手里只有地址与条目对象；
     * 播放队列要用下标认出「点的是哪一集」，找不到就退化成只推这一集。
     */
    private static int indexOfItem(List<ArticleList> items, ArticleList item) {
        if (items == null || item == null) return -1;
        for (int i = 0; i < items.size(); i++) if (items.get(i) == item) return i;
        return -1;
    }

    /** 取地址里 {@code ?a=1&b=2} 的某个参数（已 URL 解码），顺手忽略 # 片段。 */
    private static String queryParam(String url, String name) {
        if (TextUtils.isEmpty(url)) return "";
        int hash = url.indexOf('#');
        if (hash >= 0) url = url.substring(0, hash);
        int q = url.indexOf('?');
        if (q < 0) return "";
        for (String part : url.substring(q + 1).split("&")) {
            int eq = part.indexOf('=');
            if (eq <= 0 || !name.equals(part.substring(0, eq))) continue;
            String value = part.substring(eq + 1);
            try {
                return java.net.URLDecoder.decode(value, "UTF-8");
            } catch (Throwable e) {
                return value;
            }
        }
        return "";
    }

    private JSONObject openDetail(String url, String title, String extra, ArticleList item) {
        return openDetail(url, title, extra, item, false);
    }

    private JSONObject openDetail(String url, String title, String extra, ArticleList item, boolean fromScript) {
        Page page = stack.peek();
        ArticleListRule current = page == null ? rule() : page.rule;
        // 地址自带的 @rule= 是这一条的详情脚本，优先用它（规则级 detail_find_rule 是兜底）。
        ArticleListRule detail = HikerEngine.ruleFromItem(current, url, extra);
        if (detail != null) {
            SpiderDebug.log(TAG, "hikerView 详情用条目自带 @rule 脚本 url=%s", brief(url));
        } else {
            detail = HikerEngine.ruleFromDetail(current, url, extra);
            if (detail == null) {
                // hiker://page/<path> 这一类：规则自己的子页就是这一层。
                // 青花瓷影视 没有配 detail_find_rule，海报地址指向 pages 里的 erji 详情页，
                // 子页规则自带选集与播放解析，直接拿它当详情规则跑即可。
                detail = HikerEngine.nextPage(current, url, extra);
                if (detail != null) {
                    SpiderDebug.log(TAG, "hikerView 详情用规则自带子页 ruleLen=%d url=%s",
                            detail.getFind_rule() == null ? 0 : detail.getFind_rule().length(), brief(url));
                }
            }
        }
        if (detail == null) {
            SpiderDebug.log(TAG, "hikerView 没有可用的详情规则，按末层播放处理 url=%s", brief(url));
            // 下标必须交下去：queueRequest 靠它认「点的是这一页的哪一集」，传 -1 就认不出来，
            // 整页剧集与线路全部作废、退化成只推这一集（播放页于是没有选集、没有线路）。
            return play(url, title, indexOfItem(page == null ? null : page.raw, item), fromScript);
        }
        Page next = new Page();
        next.kind = "detail";
        next.title = title;
        next.rule = detail;
        next.url = url;
        // 详情页自己不画分类行，但从详情里点进下一层列表时还要用：整份列表跟着页面往下传。
        inheritHeaders(page, next);
        // 详情页的 vod_id 取「进入它的那条列表条目」，与原生列表点开是同一个 id：
        // 同一部片在原生列表和海阔视图里必须落在同一条播放历史上，不能各记一条。
        next.vodId = vodIdOfEntry(page, item, url, title, extra);
        if (!load(next, true)) return error("详情页没有内容");
        // 详情层本身就是一篇正文（公告/文章/单章小说）：交书架阅读器，别渲染成一张网页。
        JSONObject readPage = readPageLaunch(next);
        if (readPage != null) return readPage;
        stack.push(next);
        return state();
    }

    /**
     * 当前页对应的 storage 作用域。
     *
     * <p>详情页按「规则 + 这部片」隔离，进不同影片互不影响（河豚「展开简介」用的 key 就叫 desc，
     * 不分影片的话上一部片展开过，下一部片第一次点击会被当成「收起」，看起来只闪一下）；
     * 列表页返回空串，走原来的规则级存储，跨会话照旧保留。
     */
    private String storageScopeOf(Page page) {
        if (page == null || !"detail".equals(page.kind)) return "";
        if (TextUtils.isEmpty(page.vodId)) return "";
        return "D|" + siteId + "|" + page.vodId;
    }

    private void applyStorageScope(Page page) {
        com.fongmi.hiker.service.parser.JSEngine.getInstance().setStorageScope(storageScopeOf(page));
    }

    private boolean load(Page page, boolean detail) {
        page.raw.clear();
        page.loadError = false;
        // 规则对象在会话里是共用的，翻页 / 刷新 / 换分类都会复用它：装载前按这一页自己的
        // 「当前取值」写一遍，fyclass / fyAll 才是这一页要的那个地址。
        if (!detail) applyHeaders(page, page.rule);
        applyStorageScope(page);
        try {
            List<ArticleList> items;
            if (page.search) {
                // 搜索通道：与首页同一套页面脚本，差别只有 MY_TYPE=search / MY_KEYWORD=关键词，
                // 解析规则用 searchFind，写 * 时复用首页 find_rule（hiker 的手册语义）。
                ArticleListRule rule = page.rule;
                String js = rule.getSearchFind();
                if (TextUtils.isEmpty(js) || "*".equals(js.trim())) js = rule.getFind_rule();
                rule.setEnv("MY_KEYWORD", page.title == null ? "" : page.title);
                HikerEngine.preRule(rule);
                items = HikerEngine.search(rule, page.url, js);
            } else {
                // 会话里的规则对象是常驻的，MY_KEYWORD 会跟着它留下来：不主动清空的话，
                // 搜索完再回首页/目录，脚本读到的还是上一次的关键词。海阔里这不是同一个页面，不该串。
                page.rule.setEnv("MY_KEYWORD", "");
                // 非搜索分支以前漏了 preRule：规则靠 preRule 写进去的变量（藏书阁的 myCollection /
                // remoteUrl）一个都没写，页面脚本里 require 到的地址就成了空串，整页只剩
                // 「规则脚本没有给出页面内容」。本体首页解析前照样先跑 preRule，这里对齐。
                HikerEngine.preRule(page.rule);
                items = HikerEngine.home(page.rule, page.url);
            }
            if (items != null) page.raw.addAll(items);
        } catch (Throwable e) {
            // 出错与「这一页本来就没内容」是两件事，交给调用方区分（翻页是否该提示重试就看这个）。
            page.loadError = true;
            SpiderDebug.log(TAG, "hikerView 页面装载失败 site=%s kind=%s url=%s err=%s", siteId, page.kind, brief(page.url), describe(e));
        }
        if (page.raw.isEmpty()) {
            SpiderDebug.log(TAG, "hikerView 页面为空 site=%s kind=%s url=%s", siteId, page.kind, brief(page.url));
            return false;
        }
        // 翻页判据照本体 onScrollStateChanged 来：地址里有 fypage 就按页码翻；没有 fypage 但写了
        // #autoPage# 的，本体允许继续往下取（它靠首页聚合的分页数据，视图里没有那一层，就按页码
        // 重跑同一个脚本，靠 load() 末尾的内容签名比对兜底——规则不认页码时第 N 页与上一页一模一样，
        // 直接关掉 canPage，不会对着同一地址死翻）。
        String template = page.rule.getUrl() == null ? "" : page.rule.getUrl();
        page.canPage = !detail && !page.search
                && (template.contains("fypage") || template.contains("#autoPage#"));
        page.signatures.add(signatureOf(page.raw));
        // 分类/筛选项是列表页的一部分（本体 initHeaders）；详情页没有这一行。
        if (detail) page.headers.clear();
        else fillHeaders(page);
        SpiderDebug.log(TAG, "hikerView 装载 site=%s kind=%s 条数=%d canPage=%s url=%s",
                siteId, page.kind, page.raw.size(), String.valueOf(page.canPage), brief(page.url));
        return true;
    }

    /** 多段取值（{@code a&b&c}）只留第一段；空值原样返回。 */
    private static String firstOf(String value) {
        if (TextUtils.isEmpty(value)) return value;
        int amp = value.indexOf('&');
        return amp < 0 ? value : value.substring(0, amp);
    }

    /**
     * 进站时哪个维度先占 {@code fyAll}。
     *
     * <p>照 hiker 的 {@code ArticleListFragment#instance}：分类 → 地区 → 年代 → 排序，
     * 取第一个非空的；四者都空时按分类。
     */
    private static String firstHeaderOf(Page page) {
        if (page == null) return "class";
        for (int i = 0; i < HEADER_DIMS.length; i++) {
            if (!TextUtils.isEmpty(page.headerNames[i])) return HEADER_DIMS[i];
        }
        return "class";
    }

    private static boolean hasAnyHeader(String[] names) {
        for (String name : names) {
            if (!TextUtils.isEmpty(name)) return true;
        }
        return false;
    }

    /** 维度名 → 下标；认不出来返回 0（分类）。 */
    private static int dimIndexOf(String dim) {
        for (int i = 0; i < HEADER_DIMS.length; i++) {
            if (HEADER_DIMS[i].equals(dim)) return i;
        }
        return 0;
    }

    /** 把规则上的四个维度整份抄进页面（名字串与地址串都按 {@code &} 不切开地留着）。 */
    private static void captureHeaders(Page page, ArticleListRule rule) {
        if (page == null || rule == null) return;
        page.headerNames[0] = rule.getClass_name();
        page.headerNames[1] = rule.getArea_name();
        page.headerNames[2] = rule.getYear_name();
        page.headerNames[3] = rule.getSort_name();
        page.headerUrls[0] = rule.getClass_url();
        page.headerUrls[1] = rule.getArea_url();
        page.headerUrls[2] = rule.getYear_url();
        page.headerUrls[3] = rule.getSort_url();
        for (int i = 0; i < HEADER_DIMS.length; i++) page.headerCurrent[i] = firstOf(page.headerUrls[i]);
    }

    /**
     * 把页面的「当前取值」写回规则，让 fyclass / fyAll 替换成真正要请求的那个地址。
     *
     * <p>规则对象只有一份，翻页、刷新、切分类都复用它，所以每次装载前都按这一页自己的取值写一遍，
     * 别让上一页留下的取值串到这一页上。
     */
    private static void applyHeaders(Page page, ArticleListRule rule) {
        if (page == null || rule == null) return;
        rule.setClass_url(page.headerCurrent[0] == null ? "" : page.headerCurrent[0]);
        rule.setArea_url(page.headerCurrent[1] == null ? "" : page.headerCurrent[1]);
        rule.setYear_url(page.headerCurrent[2] == null ? "" : page.headerCurrent[2]);
        rule.setSort_url(page.headerCurrent[3] == null ? "" : page.headerCurrent[3]);
        rule.setFirstHeader(TextUtils.isEmpty(page.headerDim) ? "class" : page.headerDim);
    }

    /** 子页面继承父页面的四个维度整串与当前取值（同一规则对象，chip 行必须还是完整的那几行）。 */
    private static void inheritHeaders(Page from, Page to) {
        if (to == null) return;
        if (from == null) return;
        System.arraycopy(from.headerNames, 0, to.headerNames, 0, HEADER_DIMS.length);
        System.arraycopy(from.headerUrls, 0, to.headerUrls, 0, HEADER_DIMS.length);
        System.arraycopy(from.headerCurrent, 0, to.headerCurrent, 0, HEADER_DIMS.length);
        to.headerDim = from.headerDim;
    }

    /**
     * 页面顶部的分类与筛选项（hiker 的 {@code ArticleListFragment#initHeaders}）。
     *
     * <p>本体的列表页最前面永远跟着几行 chip：分类（class）、地区（area）、年代（year）、
     * 排序（sort）。名字取规则对应字段、地址也取对应字段，两边都按 {@code &} 切开配对。
     * 「哪一项算选中」不用另记状态：规则上该字段现在的值就是当前项（进站时已经只留第一段，
     * 切换分类时把那一段写回去），所以直接拿它比。
     *
     * <p>每一条 chip 在这里是独立的一条条目，不是「一条含整串的分隔串」——点击按下标定位，
     * 和页面其它条目走同一条路（{@link #click}），前端按下标把它交回来。
     */
    private void fillHeaders(Page page) {
        if (page == null) return;
        page.headers.clear();
        if (page.rule == null || !hasAnyHeader(page.headerNames)) return;
        // 名字串/地址串用页面里留下的整份，不用规则对象上的字段：那一份已经被「当前取值」覆盖了。
        for (int i = 0; i < HEADER_DIMS.length; i++) {
            addHeaderChips(page.headers, HEADER_DIMS[i], page.headerNames[i], page.headerUrls[i], page.headerCurrent[i]);
        }
        SpiderDebug.log(TAG, "hikerView 分类行 site=%s chips=%d firstHeader=%s class=%s area=%s year=%s sort=%s",
                siteId, page.headers.size(), page.headerDim,
                brief(page.headerCurrent[0]), brief(page.headerCurrent[1]),
                brief(page.headerCurrent[2]), brief(page.headerCurrent[3]));
    }

    /** 一个维度的整行 chip：名字段与地址段按 {@code &} 一一对应，缺的段留空地址。 */
    private void addHeaderChips(List<ArticleList> out, String dim, String names, String urls, String current) {
        if (TextUtils.isEmpty(names)) return;
        String[] ns = names.split("&");
        String[] us = TextUtils.isEmpty(urls) ? new String[0] : urls.split("&");
        for (int i = 0; i < ns.length; i++) {
            String name = ns[i].trim();
            if (TextUtils.isEmpty(name)) continue;
            // 缺项就留空地址：拿第一段顶上会让这一项点和第一项同一个地址（看着是三项、其实只有一处能去）。
            String link = i < us.length ? us[i].trim() : "";
            ArticleList chip = new ArticleList();
            chip.setType("header");
            // desc 存维度名：hiker 的 onClassClick(url, urltype) 里那个 urltype 就是它
            chip.setDesc(dim);
            chip.setTitle(name);
            chip.setUrl(link);
            if (!TextUtils.isEmpty(link) && link.equals(current)) chip.setExtra("{\"selected\":true}");
            out.add(chip);
        }
    }

    /**
     * 首页地址：按 hiker 的 MY_URL 语义落定。
     *
     * <p>规则里的 {@code http://fyclass}、{@code …/fyAll} 都是占位符，进首页要用第一个分类的
     * 地址段替换（hiker 的 ArticleListFragment 进站时 class_url 就取第一段，见 {@link #open()}）。
     * 以前这里直接拿规则原文去请求，"http://fyclass" 连主机名都解析不了——直播盒子这类纯 API
     * 规则的首页永远空着（日志：{@code fetch 连接失败 Unable to resolve host "fyclass"}）。
     */
    private String firstPageUrl(ArticleListRule rule) {
        return listFirstPageUrl(rule == null ? null : rule.getUrl(), rule);
    }

    /**
     * 一个列表地址的**第 1 页真地址**：本体每次取列表都走
     * {@code CommonParser.parsePageClassUrl(url, page, rule)}（{@code hiker://} 伪页走
     * {@code HttpParser.getFirstPageUrl}），把 {@code fypage} / {@code fyclass} / {@code fyAll}
     * 这些占位换成真值。
     *
     * <p>点条目进子列表时，条目 url 里带的是规则模板原文（顺丰这条是
     * {@code hiker://empty##fypage@rule=js:$.require("hiker://page/video")}），不换就把整串
     * {@code fypage} 原样塞给脚本：规则里 {@code MY_URL.replace('hiker://empty#','')} 得到的是
     * "fypage" 而不是页码，服务端对 pageNo=fypage 返回空 body，{@code JSON.parse(decrypt(""))}
     * 直接报 "Empty JSON string"，页面就空着（日志 16:17:18 行数：74 就是这句）。
     * 原生通道能进是因为它一直走 classPageUrl/parsePageClassUrl，页码是 1。
     */
    private String listFirstPageUrl(String url, ArticleListRule rule) {
        if (TextUtils.isEmpty(url)) return url;
        // hiker://empty#http… / hiker://empty##http… 是「伪协议里塞真地址」：先按 hiker 的
        // HttpParser 把那层壳剥掉，再当普通网址做占位替换（fyclass / fyAll 也要换，
        // 直播盒子这类纯 API 规则的首页地址就带着 fyclass）。
        String shell = url.startsWith("hiker://empty##http") ? "hiker://empty##"
                : url.startsWith("hiker://empty#http") ? "hiker://empty#" : null;
        if (shell != null) return CommonParser.parsePageClassUrl(url.substring(shell.length()), 1, rule);
        if (url.startsWith("hiker://") && !url.startsWith("hiker://files/")) {
            // hiker://empty##fypage 这类本地伪页：地址交给脚本自取，只做页码运算（与 HttpParser 一致）。
            return com.fongmi.hiker.utils.HttpParser.getFirstPageUrl(url);
        }
        return CommonParser.parsePageClassUrl(url, 1, rule);
    }

    private ArticleListRule rule() {
        JSONObject raw = HikerSiteStore.rule(siteId);
        if (raw == null || raw.length() == 0) return null;
        try {
            ArticleListRule parsed = com.alibaba.fastjson.JSON.parseObject(raw.toString(), ArticleListRule.class);
            // 规则文件的骨架字段全空（典型是只剩 lastUseTime）：文件要么被写坏、要么内容不是规则。
            // 这种要明确报「规则为空」，别让页面只显示一张空白、让人以为站点本身坏了。
            if (parsed != null && TextUtils.isEmpty(parsed.getUrl()) && TextUtils.isEmpty(parsed.getFind_rule())
                    && TextUtils.isEmpty(parsed.getClass_name()) && TextUtils.isEmpty(parsed.getClass_url())) {
                SpiderDebug.log(TAG, "hikerView 规则内容为空 id=%s keys=%d", siteId, raw.length());
                return null;
            }
            HikerSiteStore.touch(siteId);
            return parsed;
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "hikerView 规则解析失败 id=%s err=%s", siteId, describe(e));
            return null;
        }
    }

    // ---------------------------------------------------------------- 播放

    /**
     * 交给宿主播放器。
     *
     * <p>先把这一集解析出来（图集/正文要留在页面里渲染，只有真播放地址才交给播放器），
     * 解析成功后若这一页承载一部片的剧集，就把「这一页的全部剧集」一起递过去：播放页拿到完整队列，
     * 播完自动接下一集，选集/换线路/续播也都是宿主原生行为。以前这里只 push 单条地址，
     * 播放页里只有一个 Episode，播完就停在片尾。
     *
     * <p>阅读正文与图集（{@code pics://}）不进播放器：海阔自己就是用正文页/多图模式渲染它们，
     * 这一层留在页面里渲染。
     */
    private JSONObject play(String url, String name, int index) {
        return play(url, name, index, false);
    }

    /**
     * @param fromScript 这条地址来自规则脚本（已由视图代跑 {@code @lazyRule}）：按手册语义
     *                   附上 {@code #isVideo=true#}，明确「这是取流直链，不要嗅探」，
     *                   playerContent 按它直接交给播放器。
     */
    private JSONObject play(String url, String name, int index, boolean fromScript) {
        try {
            // 播放解析整条复用 HikerSpider.playerContent：@lazyRule、播放列表拆分、$ / # 标记、
            // 请求头、直链/嗅探判定、取流代理回退都在那边，海阔视图没有理由再写一份。
            HikerSpider spider = new HikerSpider(siteKey, "hiker://site/" + siteId);
            String target = url == null ? "" : url.trim();
            // 脚本解析出来的取流地址：带上手册里的直链标记。只对「看着就是取流地址」的 http(s)
            // 生效（播放包 / 播放列表文本 / 网页地址各有自己的分支，不能一律标直链）。
            if (fromScript && target.startsWith("http") && !target.startsWith("{")
                    && !target.toLowerCase().contains(".html") && !target.toLowerCase().contains(".htm")) {
                target = target + "#isVideo=true#";
                SpiderDebug.log(TAG, "hikerView 播放地址来自脚本，按直链交付 len=%d", target.length());
            }
            String content = spider.playerContent(name == null ? "线路1" : name, target, null);
            if (TextUtils.isEmpty(content)) return error("这一集没有解析出可播放的地址");
            JSONObject root = new JSONObject(content);
            String playUrl = root.optString("url");
            JSONObject header = root.optJSONObject("header");
            if (TextUtils.isEmpty(playUrl) && root.has("content")) {
                // 图片数组（pics://）与阅读正文不走播放器：海阔自己就是用「多图模式 / 正文页」渲染它们，
                // 海阔视图照这个来——图集交给页面自带的图集浮层、正文交给页面自带的阅读浮层。
                // 不能像原生通道那样踢回宿主看图/进阅读器：那是原生视图的形态，两套混着做就是两套 UI。
                Object body = root.opt("content");
                JSONObject view = new JSONObject();
                if (body instanceof JSONArray) {
                    put(view, "pics", body);
                    SpiderDebug.log(TAG, "hikerView 多图模式 name=%s count=%d", name, ((JSONArray) body).length());
                } else {
                    String textBody = String.valueOf(body);
                    // 正文（小说）交给宿主阅读器：与原生视图同一套 UI —— 书籍身份、目录、进度、收藏、书架
                    // 都在那边。以前这里只在页面浮层里渲染，海阔视图读书等于另一套东西（没有书架、没有目录）。
                    JSONObject launch = readerLaunch(index, textBody, name);
                    if (launch != null) return launch;
                    // 这一页立不起书（条目不够 / 点的不是本页的章）：保持原来的页面浮层渲染。
                    put(view, "text", textBody);
                    SpiderDebug.log(TAG, "hikerView 正文模式 name=%s len=%d", name, textBody.length());
                }
                put(view, "name", name == null ? "" : name);
                // 条目下标也带上：多图模式在最后一张继续下滑就是「下一集」（hiker 的行为），
                // 页面要知道自己是从哪一条进来的，才能把下标 +1 交回去。
                put(view, "index", index);
                put(view, "header", header == null ? new JSONObject() : header);
                return view;
            }
            if (TextUtils.isEmpty(playUrl)) return error("这一集没有解析出可播放的地址");
            JSONObject queued = queueRequest(index, content, playUrl, header, root.optInt("parse", 0));
            if (queued != null) return queued;
            JSONObject result = new JSONObject();
            put(result, "ok", true);
            put(result, "url", playUrl);
            put(result, "name", TextUtils.isEmpty(name) ? "" : name);
            put(result, "parse", root.optInt("parse", 0));
            put(result, "header", header == null ? new JSONObject() : header);
            // 本集自带的嗅探规则（video:// 的 extra：videoRules / videoExcludeRules）必须跟着这一集走。
            // 原生由 ParseJob.applyPlayerRule 交给 WebView，网页端这条路以前没拷这个字段，
            // 等于拿宿主固定正则去猜，规则明确要的/排除的地址都无从生效。
            String playerRule = root.optString("playerRule", "");
            if (!TextUtils.isEmpty(playerRule)) {
                put(result, "playerRule", playerRule);
                SpiderDebug.log(TAG, "hikerView 播放带上本集嗅探规则 len=%d", playerRule.length());
            }
            SpiderDebug.log(TAG, "hikerView 播放 url=%s headerCount=%d", brief(playUrl), header == null ? 0 : header.length());
            return result;
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "hikerView 播放解析失败 name=%s url=%s err=%s", brief(name), brief(url), describe(e));
            return error("播放解析失败：" + e.getMessage());
        }
    }

    /**
     * 进入详情页的那条列表条目 → 宿主 vod_id，编码参数与 {@code HikerSpider.toVodList} 完全一致。
     *
     * <p>播放历史与续播都以 {@code key + vod_id} 为准：同一部片从原生列表进、从海阔视图进，
     * 必须算成同一个 id，否则会各记一条历史、续播也接不上。
     */
    private static String vodIdOfEntry(Page parent, ArticleList item, String url, String title, String extra) {
        ArticleListRule rule = parent == null ? null : parent.rule;
        String detailRule = rule == null ? "" : rule.getDetail_find_rule();
        String detailCol = rule == null ? "" : rule.getDetail_col_type();
        String name = item != null && item.getTitle() != null
                ? HikerSpider.stripHtml(item.getTitle()) : HikerSpider.stripHtml(title);
        String pic = item == null ? "" : HikerSpider.cleanPicUrl(item.getPic());
        // 用条目自己的地址（原生列表用的也是它）：route 里可能已经跑过 @lazyRule 把它换掉了，
        // 换成执行结果会让同一个条目算不出同一个 id。
        String link = item != null && item.getUrl() != null ? item.getUrl().trim() : url;
        return HikerSpider.vodIdOf(name, link, extra == null ? "" : extra, detailRule, detailCol, pic);
    }

    /**
     * 承载剧集的页面 → 宿主播放页的「整页剧集」请求。
     *
     * <p>海阔的详情页里，一页条目就是一部片的剧集；这里把它们按 {@link HikerSpider#isEpisodeItem}
     * （原生详情同一套判据）筛出来交给宿主，播放页于是有完整队列：播完自动下一集。
     * 「这一页是不是承载剧集」按条目与数量认，不看 {@code kind}：书/片详情用页面模板渲染时
     * 宿主建出来的是 list 页，按 kind 判会把整页剧集丢掉。
     * 只有一集时不算剧集，仍按单条地址推送。
     *
     * <p>当前这一集的解析结果一并暂存，播放页起播时直接复用，不会为同一集再跑一遍脚本。
     */
    /**
     * 这一页的「剧集」条目：去掉别的片的推荐卡、本页自己的影片卡、图集条目与重复地址，保持页面顺序。
     *
     * <p>播放（{@link #queueRequest}）和阅读器（{@link #readerLaunch}）都按这一份算：
     * 两处各写一份过滤，迟早出现「播放页 50 集、阅读器目录 51 章」这种对不上的情况。
     */
    private List<ArticleList> collectEpisodeItems(Page page, boolean readPage) {
        List<ArticleList> kept = new ArrayList<>();
        if (page == null) return kept;
        java.util.LinkedHashSet<String> seen = new java.util.LinkedHashSet<>();
        // 详情页底部的「相关推荐 / 猜你喜欢」和选集用同一种海报卡片，isEpisodeItem 分不出：
        // 青花瓷影视 6 集的详情页后面跟了 12 条推荐，交给播放页就成了 18 集（集名全是别的片）。
        // 按片 id 认：地址指向另一部片的详情页（hiker://page/…?vid=<别的>）的条目不属于这一页的集。
        String pageVid = HikerSpider.vidOfDetailUrl(page.url);
        // 详情页顶部那张「影片卡」的地址就是本页自己的地址（{@code …/voddetail/171139.html@rule=…}）：
        // 它和选集同一种 col_type、也带脚本，按 isEpisodeItem 一定会被当成一集，而且排在最前面 → 成了「第 1 集」。
        // 点它就是「回到这一页」，任何播放器都取不到流。日志实证（麦田影院）：
        // 网页端起播 {@code groups[0].episodes[0]} 拿到的正是这条详情页地址，于是每条线路都播不了。
        // 只在「地址归一化后等于本页地址」时排除；排掉会一条不剩的话仍旧保留（绝不出现空选集）。
        String selfUrl = HikerSpider.urlWithoutScript(page.url);
        int skippedOther = 0;
        List<ArticleList> selfCards = new ArrayList<>();
        for (ArticleList item : page.raw) {
            if (!HikerSpider.isEpisodeItem(item, readPage)) continue;
            String link = item.getUrl() == null ? "" : item.getUrl().trim();
            String otherVid = HikerSpider.otherVodVid(link, pageVid);
            if (!TextUtils.isEmpty(otherVid)) {
                skippedOther++;
                continue;
            }
            // 图集条目（pics://）不是一集：海阔视图自己出图集浮层，塞进播放器只会是一集播不出来的空白。
            if (link.isEmpty() || link.startsWith("pics://") || !seen.add(link)) continue;
            if (!selfUrl.isEmpty() && selfUrl.equalsIgnoreCase(HikerSpider.urlWithoutScript(link))) {
                selfCards.add(item);
                continue;
            }
            kept.add(item);
        }
        if (!selfCards.isEmpty()) {
            if (kept.isEmpty()) {
                // 这一页除了自己那张卡没有别的条目：排掉就空了，宁可保留也不让选集变空。
                for (ArticleList item : selfCards) {
                    String link = item.getUrl() == null ? "" : item.getUrl().trim();
                    if (link.isEmpty() || !seen.add(link)) continue;
                    kept.add(item);
                }
                SpiderDebug.log(TAG, "hikerView 本页卡片与本页同址，但排掉后无选集，保留 %d 条 本页=%s",
                        selfCards.size(), brief(selfUrl));
            } else {
                SpiderDebug.log(TAG, "hikerView 选集排除本页卡片 %d 条（地址=本页）本页=%s 余=%d",
                        selfCards.size(), brief(selfUrl), kept.size());
            }
        }
        if (skippedOther > 0) {
            SpiderDebug.log(TAG, "hikerView 选集跳过别的片的推荐条目 %d 条 本页vid=%s 片名=%s",
                    skippedOther, pageVid, brief(page.title));
        }
        return kept;
    }

    /**
     * 正文（小说）交给宿主阅读器的启动数据。
     *
     * <p>以前正文只在页面自带的阅读浮层里渲染：海阔视图读书既没有目录、也没有进度、不进书架，
     * 与原生视图完全是两套东西。这里按「这一页就是这本书的章节表」组一份启动数据，
     * 交给 {@code WebReaderActivity}（reader.html）——书籍身份、书架、历史、翻章都与原生路径一致。
     *
     * @return 立不起书（这一页条目不够、点的不是这一页的章）时返回 null，调用方退回页面浮层
     */
    public JSONObject readerLaunch(int index, String text, String name) {
        Page page = stack.peek();
        if (page == null || TextUtils.isEmpty(page.vodId) || TextUtils.isEmpty(text)) return null;
        if (index < 0 || index >= page.raw.size()) return null;
        boolean readPage = HikerSpider.isReadRule(page.rule);
        if (!HikerSpider.isEpisodeItem(page.raw.get(index), readPage)) return null;
        List<ArticleList> items = collectEpisodeItems(page, readPage);
        if (items.size() < 2) return null;
        String clicked = page.raw.get(index).getUrl() == null ? "" : page.raw.get(index).getUrl().trim();
        int at = -1;
        for (int i = 0; i < items.size(); i++) {
            String link = items.get(i).getUrl() == null ? "" : items.get(i).getUrl().trim();
            if (link.equals(clicked)) {
                at = i;
                break;
            }
        }
        // 点的不是这一页的章（本页影片卡 / 推荐卡）：别把它的地址当成章节注进阅读器。
        if (at < 0) return null;
        JSONArray chapters = new JSONArray();
        for (ArticleList item : items) {
            JSONObject one = new JSONObject();
            put(one, "n", HikerSpider.stripHtml(item.getTitle()));
            put(one, "u", item.getUrl() == null ? "" : item.getUrl().trim());
            chapters.put(one);
        }
        String flag = HikerSpider.lineNameAt(page.raw, index);
        if (TextUtils.isEmpty(flag)) flag = HikerSpider.rangeSegmentName(page.raw);
        // 封面：章节行本身通常没有图，退回这一页的影片卡（详情页第一条带图的条目）。
        String pic = HikerSpider.cleanPicUrl(page.raw.get(index).getPic());
        if (TextUtils.isEmpty(pic)) {
            for (ArticleList item : page.raw) {
                String candidate = HikerSpider.cleanPicUrl(item.getPic());
                if (!TextUtils.isEmpty(candidate)) {
                    pic = candidate;
                    break;
                }
            }
        }
        JSONObject launch = new JSONObject();
        put(launch, "ok", true);
        put(launch, "read", true);
        put(launch, "text", text);
        put(launch, "name", name == null ? "" : name);
        put(launch, "vod", page.vodId);
        put(launch, "title", page.title == null ? "" : HikerSpider.stripHtml(page.title));
        put(launch, "pic", pic);
        put(launch, "siteKey", siteKey);
        put(launch, "flag", flag == null ? "" : flag);
        put(launch, "index", at);
        put(launch, "chapters", chapters);
        SpiderDebug.log(TAG, "hikerView 正文交给宿主阅读器 章节=%d 定位=%d 线路=%s 长度=%d",
                chapters.length(), at, flag, text.length());
        return launch;
    }

    /**
     * 这一页本身就是正文（没有章节表）时，组一份「一本书 = 这一页」的启动数据交给宿主阅读器。
     *
     * <p>与 {@link #readerLaunch} 的分工：那个是「点了一章」，章节表来自这一页的章节行；
     * 这个是「点进来的就是那一篇」——整页只有版头和一段正文，没有章节行可枚举，
     * 所以书里只有这一章（上一章/下一章自然不可用），但书身份、进度、书架照样落到同一个 vod_id 上。
     *
     * @return 不是正文页（或拿不到书身份）时返回 null，调用方照常渲染这一页
     */
    private JSONObject readPageLaunch(Page page) {
        if (page == null || page.rule == null || TextUtils.isEmpty(page.vodId)) return null;
        // 判据用纯文本（readBodyHtmlOfPage 内部同一份口径），递进阅读器的是 HTML：
        // 正文里的插图要能在书架阅读器里显示，不能在这里被剥成「[图片] 地址」一行。
        String body = HikerSpider.readBodyHtmlOfPage(page.raw, page.rule, page.url);
        if (TextUtils.isEmpty(body)) return null;
        JSONArray chapters = new JSONArray();
        JSONObject one = new JSONObject();
        put(one, "n", TextUtils.isEmpty(page.title) ? "正文" : HikerSpider.stripHtml(page.title));
        put(one, "u", page.url == null ? "" : page.url);
        chapters.put(one);
        // 封面：正文页一般没有图，逐条找一次，有就带上（书架卡片要显示）。
        String pic = "";
        for (ArticleList item : page.raw) {
            String candidate = HikerSpider.cleanPicUrl(item.getPic());
            if (!TextUtils.isEmpty(candidate)) {
                pic = candidate;
                break;
            }
        }
        JSONObject launch = new JSONObject();
        put(launch, "ok", true);
        put(launch, "read", true);
        put(launch, "text", body);
        put(launch, "name", TextUtils.isEmpty(page.title) ? "正文" : HikerSpider.stripHtml(page.title));
        put(launch, "vod", page.vodId);
        put(launch, "title", TextUtils.isEmpty(page.title) ? "" : HikerSpider.stripHtml(page.title));
        put(launch, "pic", pic);
        put(launch, "siteKey", siteKey);
        put(launch, "flag", "");
        put(launch, "index", 0);
        put(launch, "chapters", chapters);
        SpiderDebug.log(TAG, "hikerView 正文页交宿主阅读器 site=%s 片名=%s 条目=%d 长度=%d",
                siteId, brief(page.title), page.raw.size(), body.length());
        return launch;
    }

    private JSONObject queueRequest(int index, String content, String playUrl, JSONObject header, int parse) {
        Page page = stack.peek();
        if (page == null || page.rule == null) return null;
        if (TextUtils.isEmpty(page.vodId)) return null;
        // 判据不看 page.kind。规则把书/片详情写成页面模板（@rule 脚本里带 hiker://page/…）时，
        // isDirUrl 把它判成目录地址、走 openList 建出 list 页——那种页上点选集照样是「播这一集」，
        // 要求 kind=detail 就会把整页剧集丢掉，只剩单条（聚合听书就是这一条）。
        // 换成两个更硬的证据：进去的那条就是这一页的一集，且这一页确实有 ≥2 条剧集（见下）。
        // 没有入口条目的页（首页/搜索/翻页）算不出 vod_id，上面的判据已经把它们挡住了。
        if (index < 0 || index >= page.raw.size()) return null;
        // 阅读类详情页的章节行（地址#@rule=…）在这一页上就是「读这一章」，判据要带上这个身份。
        boolean readPage = HikerSpider.isReadRule(page.rule);
        if (!HikerSpider.isEpisodeItem(page.raw.get(index), readPage)) return null;
        // 只递「当前这一页」的剧集，不再逐条去点线路 chip 枚举全部线路：
        // 点一条 chip 就要重跑一次整页脚本（实测 1.1~1.3 秒），8 条线路 = 11 秒才回到用户手里，
        // 网页端早就以为点空了；而且 chip 行里混着「收藏」这类会改状态的按钮，
        // 枚举时点一次就把收藏翻一次（道具/账号状态被凭空改掉，不能接受）。
        // 换线路在海阔视图里本来就有点头：那排线路 chip 就在页面上，点了页面自己重画。
        String pic = index >= 0 && index < page.raw.size()
                ? HikerSpider.cleanPicUrl(page.raw.get(index).getPic()) : "";
        // 暂存键必须是这一集的地址（playerContent 按地址取），展示用集名——两者不能混。
        String episodeUrl = index >= 0 && index < page.raw.size() && page.raw.get(index).getUrl() != null
                ? page.raw.get(index).getUrl().trim() : "";
        String episode = index >= 0 && index < page.raw.size() && page.raw.get(index).getTitle() != null
                ? HikerSpider.stripHtml(page.raw.get(index).getTitle()) : "";
        List<ArticleList> episodeItems = collectEpisodeItems(page, readPage);
        JSONArray episodes = new JSONArray();
        java.util.List<com.fongmi.hiker.engine.PlayListParser.Episode> episodeList = new java.util.ArrayList<>();
        for (ArticleList item : episodeItems) {
            String link = item.getUrl() == null ? "" : item.getUrl().trim();
            String itemName = HikerSpider.stripHtml(item.getTitle());
            JSONObject ep = new JSONObject();
            put(ep, "n", itemName);
            put(ep, "u", link);
            episodes.put(ep);
            episodeList.add(com.fongmi.hiker.engine.PlayListParser.newEpisode(itemName, link));
        }
        if (episodes.length() < 2) {
            // 为什么会退化成「只推一集」：这一页能被认成剧集的条目不足两条。
            // 常见原因是详情页的选集 col_type 不在剧集判定里，或者条目的地址被判成了动作/控件。
            // 这里把页面的原始条目形态记下来，下一次直接看得到是哪一条没被算成剧集。
            SpiderDebug.log(TAG, "hikerView 整页剧集不足 2 条（%d），按单条 push 播这一集 片名=%s 条目=%d",
                    episodes.length(), brief(page.title), page.raw.size());
            return null;
        }
        // 「当前音质/画质」这类档位选择组（无损/高品/标准/流畅）在海阔里是线路，不是剧集：
        // chip 只 putMyVar 写档位、updateItem 改自己底色，取流脚本播放时才读它。
        // 交给播放页时必须按「线路 + 同页剧集」交付，每条剧集都裹上这条线路的 chip 脚本，
        // 播放时先置档位再解析——否则档位线路只换个名字，音质一个档都不会变。
        java.util.List<ArticleList> chipRow = HikerSpider.firstStateChipRow(page.raw);
        if (chipRow != null) {
            java.util.List<ArticleList> contentItems = new java.util.ArrayList<>();
            for (ArticleList item : page.raw) if (!HikerSpider.isStateChipOf(item)) contentItems.add(item);
            java.util.List<com.fongmi.hiker.engine.PlayListParser.Line> chipLines =
                    HikerSpider.stateChipLines(chipRow, contentItems);
            if (!chipLines.isEmpty()) {
                ArticleList selected = HikerSpider.selectedStateChip(chipRow);
                String chipUrl = selected == null || selected.getUrl() == null ? "" : selected.getUrl().trim();
                // 用户点的这一集要定位在「当前档位」那条线路上：定位不上播放页会从第 1 集开始播。
                String scoped = HikerSpider.lineScopedUrl(chipUrl, episodeUrl);
                HikerSpider.putPendingDetail(page.vodId, page.title, pic, chipLines);
                SpiderDebug.log(TAG, "hikerView 档位选择组按线路交付 档位=%d 当前=%s 集数=%d",
                        chipLines.size(), HikerSpider.stripHtml(selected == null ? "" : selected.getTitle()),
                        chipLines.get(0).episodes.size());
                return queueResult(page, scoped, episode, pic, playUrl, header, parse,
                        chipLines.get(0).episodes.size(), content);
            }
        }
        // 同一页里自带多条线路：详情页用一行分组标题（「▶ 云播资源 [共 10 集]」「▶ z360m3u8 共11集」）
        // 把各线路的集隔开。这些标题和集就在 page.raw 里，一次就能全给——不必让用户在播放页点 chip
        // 重跑脚本（那是「线路在另一张页面」才要付的代价）。
        // 以前这里只按「这一集上面最近的标题」认一条线路，其余线路的集就被并进同一条线路：
        // 播放页只有一条线路、选集里同一批集重复多轮（咸鱼影视的 z360/wsym/modum/ikm 四组就是这样）。
        java.util.List<com.fongmi.hiker.engine.PlayListParser.Line> pageLines = HikerSpider.groupedLines(page.raw);
        if (pageLines.size() >= 2) {
            int at = -1;
            for (int i = 0; i < pageLines.size(); i++) {
                if (lineHasEpisode(pageLines.get(i), episodeUrl)) {
                    at = i;
                    break;
                }
            }
            int count = (at < 0 ? pageLines.get(0) : pageLines.get(at)).episodes.size();
            SpiderDebug.log(TAG, "hikerView 详情页自带 %d 条线路（分组标题），一次全给 当前集落在线路=%s 集数=%d 片名=%s",
                    pageLines.size(), at < 0 ? "未匹配(按第1条起播)" : pageLines.get(at).name, count, brief(page.title));
            HikerSpider.putPendingDetail(page.vodId, page.title, pic, pageLines);
            return queueResult(page, episodeUrl, episode, pic, playUrl, header, parse, count, content);
        }
        // 章节分段页（听书/长篇小说的 1-50 / 51-100 …）：这一页只画当前那一段。
        // 必须排在「档位选择组」和「分组标题线路」之后：同页既有分段行、又有「无损/高品/标准」这类
        // 音质档位时，先按分段取会把档位线路整个吞掉（音质一个档都切不了）。
        // 这三条互不影响时，分段是唯一能把其余段登记成懒加载线路的路子：当前段（用户点的那一集所在段）
        // = 有剧集的线路，其余段 = 只有名字的懒加载线路，播放页切到哪段才取哪段
        // （{@link HikerSpider#lineContent} 按 chip 脚本重跑这一页）。
        java.util.List<String> lazyNames = new java.util.ArrayList<>();
        String segmentHint = HikerSpider.rangeSegmentOfEpisode(page.raw, episode);
        java.util.List<com.fongmi.hiker.engine.PlayListParser.Line> segLines =
                HikerSpider.rangeLinesOfPage(siteId, page.rule, page.url, page.raw, page.vodId, page.title, pic,
                        segmentHint, episodeUrl, lazyNames);
        if (!segLines.isEmpty()) {
            HikerSpider.putPendingDetail(page.vodId, page.title, pic, segLines, lazyNames);
            return queueResult(page, episodeUrl, episode, pic, playUrl, header, parse,
                    segLines.get(0).episodes.size(), content);
        }
        // 线路名取这一集上面最近的分组标题（「▶ 云播资源 [共 10 集]」→「云播资源」）。
        // 拿不到才退回老的单线路路径：播放页那边的线路名会显示成默认的「线路1」。
        String lineName = HikerSpider.lineNameAt(page.raw, index);
        if (TextUtils.isEmpty(lineName)) {
            // 长篇听书/评书把整本切成「1-50 / 51-100…」若干段，每段就是一条线路：
            // 点的那一集属于哪一段，播放页的线路名就该是那一段（否则只会显示「线路1」，
            // 与页面上的分段对不上）。其余段不在这里枚举——每段都要重跑一次整页脚本，
            // 用户在海阔视图里直接点那排分段 chip 就能切过去。
            lineName = HikerSpider.rangeSegmentName(page.raw);
            if (!TextUtils.isEmpty(lineName)) {
                SpiderDebug.log(TAG, "hikerView 详情报文按区间段定线路名 name=%s 集数=%d", lineName, episodeList.size());
            }
        }
        if (!TextUtils.isEmpty(lineName)) {
            SpiderDebug.log(TAG, "hikerView 详情报文按分组标题定线路名 name=%s 集数=%d", lineName, episodeList.size());
            java.util.List<com.fongmi.hiker.engine.PlayListParser.Line> oneLine = new java.util.ArrayList<>();
            oneLine.add(com.fongmi.hiker.engine.PlayListParser.newLine(lineName, episodeList));
            HikerSpider.putPendingDetail(page.vodId, page.title, pic, oneLine);
        } else {
            HikerSpider.putPendingDetail(page.vodId, page.title, pic, episodes);
        }
        return queueResult(page, episodeUrl, episode, pic, playUrl, header, parse, episodes.length(), content);
    }

    /**
     * 起播报文：{@code episodeUrl} 必须是「播放列表里那一条剧集地址」（档位线路时是裹了 chip 脚本的
     * 线路作用域地址），播放页才能按它定位到这一集。
     */
    private JSONObject queueResult(Page page, String episodeUrl, String episode, String pic,
                                   String playUrl, JSONObject header, int parse, int episodeCount,
                                   String content) {
        // 暂存的必须是 playerContent 的完整报文（content），不是 playUrl 这个裸直链：
        // 播放页起播时 playerContent 会把这份东西原样当返回值交出去，裸地址交回去宿主解析不出 url，
        // 界面就只剩「播放地址加载失败」。
        HikerSpider.putPendingPlay(HikerSpider.episodeUrlOfScoped(episodeUrl), content);
        JSONObject result = new JSONObject();
        put(result, "ok", true);
        put(result, "vod", page.vodId);
        put(result, "episode", episode);
        // 这一集的条目地址，与暂存剧集进播放列表后得到的是同一个值（含 $/# 的会被裹成 hiker://raw?…）：
        // 播放页按它定位到这一集（VideoActivity 只拿 episode.getUrl() 比）。集名、原始条目地址
        // 和解析出来的直链都定位不上——定位不上播放页就从第 1 集开始，点第 20 集也会变成播第 1 集。
        put(result, "episodeUrl", HikerSpider.playListUrl(episodeUrl));
        // 片子名用详情页标题（片名），不是集名：历史卡片、播放页标题显示的是这部片。
        put(result, "name", TextUtils.isEmpty(page.title) ? "" : page.title);
        put(result, "pic", pic);
        // 这一集已经解析好的地址一并带上：网页端万一取不到详情（多一次请求就多一个失败点），
        // 还能照这条直接起播，不至于点了完全没反应。
        put(result, "url", playUrl == null ? "" : playUrl);
        put(result, "parse", parse);
        put(result, "header", header == null ? new JSONObject() : header);
        SpiderDebug.log(TAG, "hikerView 整页剧集交给宿主 片名=%s 集数=%d 定位集=%s",
                brief(page.title), episodeCount, brief(episode));
        return result;
    }

    // ---------------------------------------------------------------- 状态与工具

    /** 当前页状态：{title, kind, items, canPage, canBack}。 */
    public JSONObject state() {
        Page page = stack.peek();
        JSONObject root = new JSONObject();
        if (page == null) {
            put(root, "kind", "empty");
            put(root, "items", new JSONArray());
            return root;
        }
        put(root, "title", page.title == null ? "" : page.title);
        put(root, "kind", page.kind);
        put(root, "canPage", page.canPage);
        put(root, "canBack", stack.size() > 1);
        JSONArray items = new JSONArray();
        // 分类/筛选行排在内容前面，下标取负数（-1 是第一条）：raw 的下标一点都不能动，
        // 它同时是引擎条目表、点击定位、翻页追加的基准；负下标只表示「这是页面顶部那几行」。
        for (int i = 0; i < page.headers.size(); i++) items.put(itemJson(page.headers.get(i), -i - 1));
        for (int i = 0; i < page.raw.size(); i++) items.put(itemJson(page.raw.get(i), i));
        put(root, "items", items);
        return root;
    }

    /**
     * 一条条目的原始形状。字段名与 hiker 的 ArticleList 对齐，
     * 渲染层只按 col_type + 这几个字段摆位，不再做任何「这是海报还是按钮」的判断。
     */
    private JSONObject itemJson(ArticleList item, int index) {
        JSONObject o = new JSONObject();
        put(o, "index", index);
        put(o, "title", item.getTitle() == null ? "" : item.getTitle());
        put(o, "desc", item.getDesc() == null ? "" : item.getDesc());
        put(o, "pic", HikerSpider.cleanPicUrl(item.getPic()));
        put(o, "img", item.getImg() == null ? "" : item.getImg());
        String type = item.getType() == null ? "" : item.getType();
        put(o, "type", type);
        // 网页块（x5_webview_single）整块内容就是这个地址：渲染层拿不到 url 就只能画一句
        // 「该网页块没有可直接打开的地址」（藏书阁的「全网热搜」就是一张 x5 块，规则给的地址完全正常）。
        // 只给网页块补，其余条目照旧不给：渲染层会把「像图片的 url」当封面用，多给会改变已有排版。
        if (type.trim().startsWith("x5_webview")) put(o, "url", item.getUrl() == null ? "" : item.getUrl());
        put(o, "extra", item.getExtra() == null ? "" : item.getExtra());
        put(o, "content", item.getContent() == null ? "" : item.getContent());
        return o;
    }

    /**
     * 列表页里「点开就是多媒体内容」的地址：图集与磁力。
     *
     * <p>其余判据（`$` + `http` 拼成的播放列表文本、`@lazyRule=`）都是**详情页剧集**的形态，
     * 在列表页上它们只会出现在详情入口的地址里（海报卡的 p= 参数、detail() 脚本），
     * 拿它们判「这条可播」等于把详情入口吃成播放。海阔列表页也从不在这类地址上直接起播。
     */
    /**
     * 点击结果是不是一份「播放包」。
     *
     * <p>海阔的播放数据是一段 JSON：{@code {"urls":[…],"names":[…],"headers":[…]}}，键也可能不带引号。
     * 它不是页面地址，任何 URL 判定对它都没意义，必须直接进播放器。
     */
    /** 这条线路里有没有这一集（播放页按条目地址定位到用户点的那一集）。 */
    private static boolean lineHasEpisode(com.fongmi.hiker.engine.PlayListParser.Line line, String url) {
        if (line == null || line.episodes == null || TextUtils.isEmpty(url)) return false;
        for (com.fongmi.hiker.engine.PlayListParser.Episode episode : line.episodes) {
            if (episode != null && url.equals(episode.url)) return true;
        }
        return false;
    }

    private static boolean looksLikePlayData(String url) {
        if (TextUtils.isEmpty(url)) return false;
        String value = url.trim();
        if (!value.startsWith("{")) return false;
        return value.contains("\"urls\"") || value.contains("urls:");
    }

    private static boolean isDirectMedia(String url) {
        if (TextUtils.isEmpty(url)) return false;
        String lower = url.toLowerCase();
        if (lower.startsWith("pics://") || lower.startsWith("magnet:")) return true;
        return lower.startsWith("http") && com.fongmi.android.tv.utils.Sniffer.isVideoFormat(lower);
    }

    /**
     * 一页内容的指纹，用来判断「第 N 页和已加载的某一页是不是同一批东西」。
     *
     * <p>只比标题：条目 url 里常带页码、时间戳、签名参数，拿 url 一起比会让同一批内容
     * 在每页都算出不同指纹，重复页就被当成新页追加进来——表现就是「翻页翻出来的还是这一页」。
     */
    private static String signatureOf(List<ArticleList> items) {
        StringBuilder sb = new StringBuilder();
        for (ArticleList item : items) {
            if (item == null) continue;
            sb.append(item.getTitle()).append('\n');
        }
        return items.size() + ":" + Integer.toHexString(sb.toString().hashCode());
    }

    private static void put(JSONObject object, String key, Object value) {
        try {
            object.put(key, value);
        } catch (Throwable e) {
            // 写不进去只可能是 value 是 JSON 不支持的类型：留一条日志，别让字段静默消失。
            SpiderDebug.log(TAG, "hikerView 状态字段写入失败 key=%s value=%s err=%s", key,
                    value == null ? "null" : value.getClass().getSimpleName(), describe(e));
        }
    }

    private static JSONObject json(String key, Object value) {
        JSONObject object = new JSONObject();
        put(object, key, value);
        return object;
    }

    private static JSONObject error(String message) {
        JSONObject object = new JSONObject();
        put(object, "error", message == null ? "" : message);
        return object;
    }

    /**
     * 异常原文。规则脚本抛的错常常 message 为空或只有一句「null」，
     * 只记 {@code e.toString()} 等于什么都没记，所以把类名、message、cause 和栈顶几帧一起带上。
     */
    static String describe(Throwable e) {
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

    private static String brief(String text) {
        if (text == null) return "";
        return text.length() <= 120 ? text : text.substring(0, 120) + "…";
    }
}
