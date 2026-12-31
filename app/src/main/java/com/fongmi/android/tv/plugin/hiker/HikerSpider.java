package com.fongmi.android.tv.plugin.hiker;

import android.text.TextUtils;

import com.fongmi.hiker.engine.HikerEngine;
import com.fongmi.hiker.engine.HikerImageHeaders;
import com.fongmi.hiker.engine.PlayListParser;
import com.fongmi.hiker.ui.home.model.ArticleList;
import com.fongmi.hiker.ui.home.model.ArticleListRule;
import com.github.catvod.crawler.Spider;
import com.github.catvod.crawler.SpiderDebug;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 海阔小程序站点 → catvod Spider 适配（main 源集，双端共用）。
 *
 * <p>主机侧只做「格式翻译」：把 hiker 的 ArticleList 翻成 TVBox 的 {class, list} 结构，
 * 解析本身全部在 hiker-core 里照搬 hiker 的实现完成，不在这里重写规则语义。
 *
 * <p>分类语义照 hiker 原样：`class_name` / `class_url` 用 `&` 分隔，
 * 规则 url 里的 `fyclass`、`fypage` 是占位符（hiker 的 MY_URL 语义）。
 * 阶段1：首页 + 分类列表可出图，详情/播放留阶段2。
 */
public class HikerSpider extends Spider {

    private static final String TAG = "hiker";
    private static final String PREFIX = "hiker://site/";
    /**
     * 图标大类卡 / 折叠开关的脚本里写了哪个变量、取什么值。
     *
     * <p>大类卡是 {@code putMyVar('ak_module','film')}；折叠开关（聚合大全V2 的 ➥）名字以 fold 结尾，
     * 但它是把名字当参数传给自己的 helper（{@code putMyVar(k,v)}、实参 "sd_fold"），
     * 所以折叠只认「脚本里出现一个以 fold 结尾的变量名字面量」，不看它出现在 putMyVar 的哪个位置。
     *
     * <p>两处判据都只看脚本结构（写了什么变量），不看站点名，也不看具体变量名，换一个小程序照样能认出来。
     */
    private static final java.util.regex.Pattern MODULE_VAR = java.util.regex.Pattern.compile(
            "putMyVar\\(\\s*['\"]([A-Za-z0-9_$]+)['\"]\\s*,\\s*['\"]([^'\"]*)['\"]");
    private static final java.util.regex.Pattern FOLD_VAR = java.util.regex.Pattern.compile(
            "['\"][A-Za-z0-9_$]*[Ff]old['\"]");

    /**
     * 已经执行过的「站点切换器」值（{@code site|组|值}）。
     *
     * <p>切换器脚本是自读自写的取反，跟着筛选值长期重放就会每次刷新翻一次源；
     * 同一次进站里它只执行一次，之后按引擎里已留下的状态取页面。
     */
    private static final java.util.Set<String> SWITCH_ONCE = java.util.Collections.synchronizedSet(new java.util.HashSet<>());

    /** 目录条目（还有下一层列表）的 vod_id 前缀，解码后是 {n:标题,u:条目url,p:extra}。 */
    private static final String DIR_ID = "hiker://dir?";
    /** 末层条目（可播放/进详情）的 vod_id 前缀，解码后是 {n:标题,u:地址}。 */
    private static final String VOD_ID = "hiker://vod?";
    /**
     * 阅读条目（正文页）的 vod_id 前缀，解码后是 {n:标题,u:页面地址,p:extra}。
     *
     * <p>海阔的阅读类规则末层不是播放地址而是正文（rich_text），正文又只在「跑那一页脚本」之后才有，
     * 所以条目里只带页面地址与 extra，等真正「播放」时再跑一次取正文（见 {@link #readText}）。
     */
    private static final String TEXT_ID = "hiker://text?";
    /**
     * 「原样地址」壳：剧集地址里常带 {@code $} / {@code #}（海阔的标记段、内嵌脚本都这么写），
     * 而宿主播放列表的格式是 {@code 名$地址#名$地址}——不包一层，一条地址会被切成七八条假剧集。
     * 播放时解回原地址再走 @lazyRule/window 标记那套处理。
     */
    private static final String RAW_ID = "hiker://raw?";
    /**
     * 「线路作用域」壳：{@code hiker://line?<chip脚本b64>|<剧集地址b64>}。
     *
     * <p>「当前音质」这类状态选择组行（无损/高品/标准/流畅）在海阔里就是线路：chip 只 putMyVar 写档位变量
     * （{@code zy_br}），真正的取流脚本（{@code zyPlayInner}）在播放时才读它。所以每条线路的同一个剧集
     * 必须带着「这条线路的 chip 脚本」一起走：播放页选哪条线路，就先跑那条 chip 置档位，再跑剧集自己的脚本。
     * 不这么做，线路切换只是改了个名字，音质一个档都不会变。
     */
    private static final String LINE_ID = "hiker://line?";
    /**
     * 海阔视图刚点开的那一页剧集：按 vod_id 暂存，detailContent 直接取用。
     *
     * <p>海阔视图点一集时手上已经有整页条目（标题 + 地址），这就是「播放列表」。把它交给宿主
     * 播放页，播放页才有完整剧集队列，播完才会自动接下一集；同时不必为了拿剧集再把详情页重抓一次
     * ——重抓既多一次请求，脚本状态也可能和海阔视图里看到的不是同一页。
     *
     * <p>一次性消费（取走即删）＋容量上限：这是「刚从视图递过来的手」，不是缓存，
     * 过期或被挤出就直接走常规解析，不会拿旧队列骗播放页。
     *
     * <p>除了容量上限，还按时间过期（见 {@link #PENDING_TTL_MS}）：点播是一种「此刻」的行为，
     * 过了这一刻它就不再代表用户想看的页面。没有这道闸门时，一份几分钟前的暂存会在任意一次
     * 详情请求里被取用（例如播放页切线路重取详情），把正常的多线路详情顶成一条「线路1」。
     */
    private static final java.util.Map<String, JSONObject> PENDING_DETAIL =
            java.util.Collections.synchronizedMap(new java.util.LinkedHashMap<String, JSONObject>(8, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(java.util.Map.Entry<String, JSONObject> eldest) {
                    return size() > MAX_PENDING;
                }
            });
    /**
     * 当前这一集已经解析好的报文：播放页起播时直接复用，别把同一集解析两遍。
     *
     * <p>存进来的必须是 {@link #playerContent} 的**完整报文**（{@code {"parse":…,"url":…,"header":…}}），
     * 不是那个裸直链：{@code playerContent} 命中暂存时是把它整个当返回值交给宿主的，裸地址交回去，
     * 宿主解析报文失败就是「url 为空」，界面上直接报「播放地址加载失败」。
     */
    private static final java.util.Map<String, PendingPlay> PENDING_PLAY =
            java.util.Collections.synchronizedMap(new java.util.LinkedHashMap<String, PendingPlay>(8, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(java.util.Map.Entry<String, PendingPlay> eldest) {
                    return size() > MAX_PENDING;
                }
            });

    /** 一次播放暂存：写入时刻 + 报文正文。时刻用来过期，和暂存剧集同一道闸门。 */
    private static final class PendingPlay {
        final long at;
        final String content;

        PendingPlay(long at, String content) {
            this.at = at;
            this.content = content;
        }
    }
    private static final int MAX_PENDING = 8;
    /**
     * 暂存剧集的有效期。点播后播放页取详情是立刻发生的，几秒内就消费掉了；超过这个时长还留在表里的
     * 那一份，只可能是那次点播没走到播放页（中途返回、详情已由别处给出），此时再拿它顶替详情就是
     * 用一条过期的一页剧集冒充线路表。20 秒足够覆盖正常链路，又能把跨场景的陈旧项挡在外面。
     */
    private static final long PENDING_TTL_MS = 20 * 1000L;
    /** 暂存项写入时刻在报文里的键名。放在报文内部，不必为此另立一张并行表。 */
    private static final String PENDING_AT = "at";
    /** 取用时的年龄（毫秒），仅供日志与缓存闸门判断，不参与详情字段。 */
    private static final String PENDING_AGE = "age";
    /**
     * 用「单线路暂存剧集」拼出来的详情：它只有一个页面上的那一排剧集，不是这条内容的真实线路表。
     *
     * <p>这种详情不能写进详情缓存（见 {@code SiteApi.cacheDetail}）：缓存 TTL 是 5 分钟，一旦写进去，
     * 这段时间里怎么进都只有「线路1」，直到缓存过期才重新解析——正是「一会儿好一会儿坏」的来源。
     * 这里登记 id，由详情缓存那道闸门消费掉；只在拼装成功后登记，且很快失效。
     */
    private static final java.util.Map<String, Long> PENDING_ONLY_DETAIL =
            java.util.Collections.synchronizedMap(new java.util.LinkedHashMap<String, Long>(8, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(java.util.Map.Entry<String, Long> eldest) {
                    return size() > MAX_PENDING;
                }
            });
    /** 登记的有效期：详情刚返回就会被缓存闸门问一次，10 秒足够，过期即不复用。 */
    private static final long PENDING_ONLY_TTL_MS = 10 * 1000L;
    /** 「这一页和上一页一模一样」的判据：hiker 自己也是拿 dataStr 与首页/上一页比较后不再追加。 */
    private static final java.util.Map<String, java.util.Set<String>> PAGE_SIG = new java.util.HashMap<>();
    /**
     * 这个分类已经翻到底（key 同 PAGE_SIG 的 key）。
     *
     * <p>为什么必须单独记：列表滚到底会一直要下一页，规则却不认页码。只靠「本页与上一页比」挡，
     * 一旦某一页碰巧和上一页不一样（比如首页推荐第 2 页去了 banner），就会再放一页进来，
     * 之后才判到底——用户看到的就是「内容重复追加」；而最后一页只剩少量海报时，
     * 列表一屏铺不满会连着要下一页，等于对服务器连发同页请求。
     */
    private static final java.util.Set<String> PAGE_NO_MORE = java.util.concurrent.ConcurrentHashMap.newKeySet();
    /** 同一个 key+页码正在请求中：并发的「加载更多」只放一个进去，其余直接按到底回。 */
    private static final java.util.Map<String, Long> PAGE_INFLIGHT = new java.util.concurrent.ConcurrentHashMap<>();
    /** 阅读线路名：一篇文章就是这一条线，不叫「线路1」这种技术名。 */
    private static final String READ_LINE = "阅读";
    /**
     * 正文最短长度。目录页上也有 rich_text（期刊用 {@code '目录'.big().bold()} 做标题），
     * 只按 col_type 判会把「目录」两个字当正文；正文一律按长度门槛认，短的都是排版标题。
     */
    private static final int READ_MIN_CHARS = 200;
    /** 脚本生成的分类（动态分类）条目：解码后是 {n:标题,u:点击脚本}，点它=跑脚本再重算首页。 */
    private static final String CATE_ID = "hiker://cate?";
    /** 动态筛选的 extend key 前缀（后面接脚本里的 json.type）。 */
    private static final String FILTER_KEY = "dyn:";
    /** 详情页线路名兜底（规则没写「最快线路：X」这类行时）；不用技术名，免得用户看到 hiker 这种词。 */
    private static final String DEFAULT_LINE = "线路1";
    /** 懒加载线路登记上限：一个源里同时记着的「待取线路」条数。 */
    private static final int MAX_LAZY_LINE = 96;
    /** vodId + 线路名 → 这条线路「怎么点出来的」：规则、页面地址、chip 地址。 */
    private static final java.util.Map<String, JSONObject> LAZY_LINE =
            new java.util.LinkedHashMap<String, JSONObject>(16, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(java.util.Map.Entry<String, JSONObject> eldest) {
                    return size() > MAX_LAZY_LINE;
                }
            };

    /**
     * 脚本是不是「只会弹提示」：出现过 toast(…)，且正文里没有任何取流/跳播的痕迹。
     *
     * <p>只看 toast( 字样是不够的：海阔规则的取流脚本普遍写成「取到了就返回地址，取不到才 toast」，
     * 例如 {@code play(t) → 命中 http 就补 #isVideo，否则 toast('解析失败，请换线')}。这种脚本
     * 一旦被当成按钮，整条线路的选集就全没了。所以只要脚本自己还提到播放地址（{@code http}）、
     * 播放标记（{@code #isVideo}）、取流调用（{@code play(}）或动态载入取流模块（{@code $.require}），
     * 就按剧集算，不按动作算。
     */
    private static boolean scriptOnlyToasts(String url) {
        if (url == null || !url.contains("toast(")) return false;
        return !url.contains("http") && !url.contains("#isVideo")
                && !url.contains("play(") && !url.contains("$.require");
    }

    /**
     * 这条 chip 点完是不是要去「另一张页面」：脚本里出现 {@code hiker://page/}（换一层页面）
     * 或显式换地址，才需要再抓一次源码；只改状态变量再 refreshPage 的，同一页复用源码就能跑。
     */
    private static boolean chipNeedsOwnPage(String chipUrl) {
        if (TextUtils.isEmpty(chipUrl)) return false;
        return chipUrl.contains("hiker://page/");
    }

    private String lazyKey(String vodId, String flag) {
        return siteId + "|" + vodId + "|" + flag;
    }

    private void recordLazyLine(String vodId, String name, ArticleListRule rule, String pageUrl,
            String chipUrl, String vodName, String vodPic) {
        recordLazyLineAt(siteId, vodId, name, rule, pageUrl, chipUrl, vodName, vodPic);
    }

    /**
     * 登记一条待取线路（静态版）：海阔视图点集那条路没有 {@code HikerSpider} 实例，
     * 但登记的键必须与宿主回调 {@link #lineContent} 用的键一致，所以站点标识从调用方传进来
     * （视图里的 {@code siteId} 与宿主建 {@code HikerSpider} 时解析出的 siteId 同源）。
     */
    static void recordLazyLineAt(String siteId, String vodId, String name, ArticleListRule rule, String pageUrl,
            String chipUrl, String vodName, String vodPic) {
        try {
            JSONObject data = new JSONObject();
            data.put("rule", com.alibaba.fastjson.JSON.toJSONString(rule));
            data.put("url", pageUrl == null ? "" : pageUrl);
            data.put("chip", chipUrl == null ? "" : chipUrl);
            data.put("name", name == null ? "" : name);
            data.put("vod", vodName == null ? "" : vodName);
            data.put("pic", vodPic == null ? "" : vodPic);
            data.put("at", System.currentTimeMillis());
            // 键与 lineContent 的读取键同一形态：站点 + 片 + 线路名（静态版不能用实例 siteId）。
            LAZY_LINE.put((siteId == null ? "" : siteId) + "|" + vodId + "|" + name, data);
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "懒加载线路登记失败 err=%s", e.toString());
        }
    }

    /**
     * 懒加载线路取剧集：宿主在用户切到这条线路时才调。
     *
     * <p>先把这一页按原规则跑一遍（恢复脚本状态变量），再替用户点一次那条 chip，然后重跑取剧集——
     * 与详情里枚举线路走的是同一条链路，差别只是「晚一点取」。取回的形状和详情一致
     * （{@code vod_play_from}/{@code vod_play_url}），宿主可以直接并进那份详情。
     */
    @Override
    public String lineContent(String vodId, String flag) throws Exception {
        JSONObject rec = LAZY_LINE.get(lazyKey(vodId, flag));
        if (rec == null) {
            SpiderDebug.log(TAG, "lineContent 没有这条线路的登记 vod=%s flag=%s", briefUrl(vodId), flag);
            return "";
        }
        long age = System.currentTimeMillis() - rec.optLong("at");
        if (age > LAZY_TTL_MS) {
            SpiderDebug.log(TAG, "lineContent 登记已过期 age=%dms flag=%s", age, flag);
            return "";
        }
        ArticleListRule rule = null;
        try {
            rule = com.alibaba.fastjson.JSON.parseObject(rec.optString("rule"), ArticleListRule.class);
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "lineContent 还原规则失败 flag=%s err=%s", flag, e.toString());
        }
        if (rule == null) return "";
        String pageUrl = rec.optString("url");
        String chipUrl = rec.optString("chip");
        com.fongmi.hiker.service.parser.JSEngine engine =
                com.fongmi.hiker.service.parser.JSEngine.getInstance();
        // 这一页是怎么建的，这里就怎么再建一遍：preRule（cookie/变量）与「这条片自己的存储作用域」
        // 两样都不能少。少 scope 时，规则用 setItem 记的分段/展开态写的是另一个桶，
        // 点完 chip 重跑读不到，取回来还是原来那一段；少 preRule 时，页面脚本要的 cookie 是空的，
        // 整页直接取空、线路看着像取不到。原生详情（detailContent）与海阔视图装载页时都是这么做的。
        String prevScope = engine.getStorageScope();
        engine.setStorageScope("D|" + siteId + "|" + vodId);
        engine.beginSourceReuse();
        java.util.Map<String, String> snapshot = engine.snapshotVars();
        try {
            HikerEngine.preRule(rule);
            // ① 先按原规则把这一页跑一遍：脚本里选的线路、音质这些状态变量都在这一次跑出来，
            //    不先恢复状态直接点 chip，脚本会按默认值跑，取回来的可能是另一条线路的剧集。
            run(rule, pageUrl);
            clickRule(chipUrl, rule);
            List<ArticleList> items = run(rule, pageUrl);
            // 与详情里排「当前线路/当前段」时同一个调法（toggleIsChrome=true、preferCarriers=true）：
            // 两边参数不一致时，切过去取回来的剧集集合与详情里那条线路不等价
            // （有播放主图的页会多出整排按钮当剧集，阅读类分段则可能一条都认不出）。
            // readPage 也要一致：阅读类规则的「章节地址#@rule=…」只有带上阅读身份才认成一集。
            PlayListParser.Line line = toLine(flag, items, pageUrl, true, true, null, isReadRule(rule));
            if (line == null || line.episodes == null || line.episodes.isEmpty()) {
                SpiderDebug.log(TAG, "lineContent 线路「%s」取不到剧集", flag);
                return "";
            }
            List<String> rows = new ArrayList<>();
            for (PlayListParser.Episode episode : line.episodes) {
                if (episode == null || TextUtils.isEmpty(episode.url)) continue;
                rows.add(playListName(stripHtml(episode.name == null ? "" : episode.name)) + "$" + playListUrl(episode.url));
            }
            if (rows.isEmpty()) return "";
            JSONObject vod = new JSONObject();
            vod.put("vod_id", vodId);
            vod.put("vod_name", rec.optString("vod"));
            vod.put("vod_pic", cleanPicUrl(rec.optString("pic")));
            vod.put("vod_play_from", flag);
            vod.put("vod_play_url", TextUtils.join("#", rows));
            JSONObject root = new JSONObject();
            JSONArray list = new JSONArray();
            list.put(vod);
            root.put("list", list);
            SpiderDebug.log(TAG, "lineContent 取到线路「%s」剧集=%d age=%dms", flag, rows.size(), age);
            return root.toString();
        } finally {
            engine.restoreVars(snapshot);
            engine.endSourceReuse();
            engine.setStorageScope(prevScope);
        }
    }
    /**
     * 懒加载登记的有效期：用户可能过一会儿才切线路。
     *
     * <p>听书/长篇小说的分段线路是「边听边切」的：先听 1-50，几十分钟后才想起切 51-100。
     * 登记内容（规则 + 页面地址 + chip 地址）与运行期状态无关，取数时整页重跑一遍就能复原，
     * 所以有效期不能只有十分钟——那等于「切线路只在刚进详情时可用」，正是用户报的「其他段没做成线路」。
     * 内存仍有 {@link #MAX_LAZY_LINE} 条的上限，长期挂着也不会涨。
     */
    private static final long LAZY_TTL_MS = 6 * 60 * 60 * 1000L;
    /**
     * 详情解析不出剧集时的退化线路名：唯一一集就是详情页本身，交给宿主网页/嗅探播放。
     * 宿主 {@code SiteApi.cacheDetail} 见到这条线路就不写详情缓存（它不是真数据）。
     */
    public static final String WEB_FALLBACK_LINE = "网页播放";
    /** 换线路枚举里连续几条取不到剧集就收手（站点被拦时别继续灌请求）。 */
    private static final int MAX_CONSECUTIVE_EMPTY = 2;
    /** 找「展开筛选」控件时最多试几个：页面里带 refreshPage 的 chip 一般就一两个。 */
    private static final int MAX_EXPAND_TRIES = 3;
    /** 分类页算出来的筛选（站点 → {分类 type_id: 分组}）：规则更新后 type_id 会变，旧键自然失效。 */
    private static final java.util.Map<String, JSONObject> FILTER_WARM_CACHE = new java.util.concurrent.ConcurrentHashMap<>();
    /**
     * 分类名 → 它最近一次出现过的真实点击地址（键 = {@code 站点|分类名}）。
     *
     * <p>为什么要缓存：海阔把「当前选中」那一项的地址置成 hiker://empty（{@code UI.chip}
     * 的选中态），本体每页重绘分类栏，选中项永远是当前页，所以从来看不到这种空地址；
     * 宿主原生列表不重绘，这个空项就一直摆在那，点它没法切回那个分类。
     * 缓存只收**真实地址**（空的不收，否则缓存会被选中项的空值污染，
     * 点「精选推荐」跑出来的还是上一页分类的脚本）。
     */
    private static final java.util.Map<String, String> CATE_URL_CACHE = new java.util.concurrent.ConcurrentHashMap<>();
    /**
     * 脚本式翻页：规则把「下一页」做成一个 chip，点它就是脚本里 {@code qn.page+1} 再 refreshPage。
     *
     * <p>这类规则的地址里没有 {@code fypage}，宿主的 {@code categoryContent(page)} 无从下手——
     * 以前直接当「没有下一页」返回空，页面上就是翻不动。
     * 这里在每一页解析完后把「下一页」那条的地址记下来，宿主翻页时执行它，语义与本体点一下完全一致。
     */
    private static final java.util.Map<String, String> NEXT_URL_CACHE = new java.util.concurrent.ConcurrentHashMap<>();
    /**
     * 每一层页面自己的 {@code MY_PARAMS}（就是地址里 {@code ####{…}} 那一段，装着 QING_TITLE、
     * pageNum、轻合集载荷这些页面状态）。
     *
     * <p>海阔本体里 {@code MY_PARAMS} 活在「这一页的 JS 作用域」里：点本页的 chip（年份、栏目这类
     * {@code @lazyRule}）只是脚本改 {@code MY_VAR}/{@code MY_RULE} 后 {@code refreshPage}，
     * 页面还是那一页，{@code MY_PARAMS} 一个字节都不变。宿主没有活作用域，入口是
     * {@code categoryContent(tid=CATE_ID)}：chip 的 payload 里只有名字和点击地址（
     * {@code encode("", title, url, null, null, null)}），params 是空的 —— 重跑这一页时
     * {@code MY_PARAMS} 就成了 {@code {}}。
     *
     * <p>日志实证（藏书阁 故事会 点「2021」）：chip 脚本跑完后 {@code run … url=list.php} 不带
     * {@code ####} 段，紧接着 {@code home start id=故事会♢ paramsLen=0}，页面脚本第一句
     * {@code const QING_TITLE = …} 拿到空串，于是 {@code $.require("hiker://page/dataLoad?rule=")}
     * 成了「找不到小程序「」」，随后 {@code NativeJavaObject … 不是函数}，整页 0 条 ——
     * 用户看到的就是「点年份标签什么也没有」。
     *
     * <p>所以每层页面解析完就把它的 params 存下来，chip 重跑这一页时补回去（只补空的情况：
     * 规则自己给了 params 就不动）。
     */
    private static final java.util.Map<String, String> PAGE_PARAMS_CACHE = new java.util.concurrent.ConcurrentHashMap<>();

    private final String siteId;

    public HikerSpider(String key, String api) {
        this.siteKey = key;
        this.siteId = api != null && api.startsWith(PREFIX) ? api.substring(PREFIX.length()) : "";
    }

    public static boolean matches(String api) {
        return !TextUtils.isEmpty(api) && api.startsWith(PREFIX);
    }

    /** 站点 api 里的规则 id；海阔视图建页面栈、读规则都要用它。 */
    public static String siteIdOf(String api) {
        return api != null && api.startsWith(PREFIX) ? api.substring(PREFIX.length()) : "";
    }

    @Override
    public void init(android.content.Context context) throws Exception {
        HikerEngine.init(context);
        // 引擎日志接到 app 调试日志（同一条链路），排查时不用再翻 logcat
        com.fongmi.hiker.compat.HikerLog.setSink((level, message) -> {
            if (message == null) return;
            SpiderDebug.log(TAG, "%s %s", level, message);
        });
        HikerSiteStore.installHost(context);
        // 跨小程序跳转（hiker://page/xx?rule=另一个标题）按标题查已导入规则
        com.fongmi.hiker.engine.RuleLookup.setFinder(title -> {
            JSONObject raw = HikerSiteStore.ruleByTitle(title);
            if (raw == null) return null;
            try {
                return com.alibaba.fastjson.JSON.parseObject(raw.toString(), ArticleListRule.class);
            } catch (Throwable e) {
                SpiderDebug.log(TAG, "ruleByTitle parse fail title=%s msg=%s", title, e.getMessage());
                return null;
            }
        });
    }

    @Override
    public String homeContent(boolean filter) throws Exception {
        return homeContent(filter, null);
    }

    /**
     * 首页 + 二级筛选状态。
     *
     * <p>首页形态（规则没声明 class_name）的子类是页面里自己 push 的 chips 行，宿主把它们挂成
     * 「分类」筛选组；选中项要真的生效，必须在这一页上执行那个 chip —— 与分类页同一个入口
     * {@link #applyDynChips}。以前首页没有这条腿，筛选条上有选项、点了一点反应都没有。
     */
    public String homeContent(boolean filter, HashMap<String, String> extend) throws Exception {
        try {
            ArticleListRule rule = rule();
            if (rule == null) {
                SpiderDebug.log(TAG, "homeContent abort reason=no-rule id=%s", siteId);
                return "";
            }
            // 首页这一层自己的 params：首页上的 chip 重跑时也要沿用它（见 PAGE_PARAMS_CACHE）。
            if (!TextUtils.isEmpty(rule.getParams())) PAGE_PARAMS_CACHE.put(siteId, rule.getParams());
            // 先清掉上一次请求留下的「规则声明」，免得把上一页的分类/筛选带进来。
            com.fongmi.hiker.engine.HikerEngine.takeDeclaredHome();
            // 进站初始化：规则把页码/当前分类写在变量表里（putMyVar），而本体这些变量只在内存、
            // 进程重启即丢，所以每次打开小程序都从第 1 页开始。宿主进程一直活着，不清的话重进站点
            // 会直接落到上次翻到的深页，那一页一般不带分类行 —— 顶部标签连海阔视图一起整条消失。
            com.fongmi.hiker.engine.HikerEngine.resetRuleVars(rule);
            // 进站＝本体「刚启动」：页面变量（putVar/getVar）也一起清掉，别带着上一次点开的
            // 栏目/页码进这一页（故事会「一进来就只剩展开的那一篇」就是这么来的）。
            com.fongmi.hiker.engine.HikerEngine.resetPageVars();
            SpiderDebug.log(TAG, "homeContent 进站初始化：清规则运行期变量 id=%s title=%s", siteId, rule.getTitle());
            // 手册「JS 预处理」：首页解析前先跑 preRule（规则通常用它取 cookie）
            HikerEngine.preRule(rule);
            JSONArray classes;
            JSONArray list = new JSONArray();
            JSONObject filters = new JSONObject();
            if (TextUtils.isEmpty(rule.getClass_name())) {
                applyEnv(rule, 0);
                // 首页永远是第 1 页：选中项每次都按「当前状态」重放（与分类页 page<=1 一致）。
                rule = applyDynChips(rule, rule, extend, "");
                String url = firstPageUrl(rule);
                long start = System.currentTimeMillis();
                List<ArticleList> items = run(rule, url);
                // 首页也可能落在「只有 ⇄ 按钮」的收起态（聚合大全V2 的短剧模块就是这样）：
                // 先把平台枚举摊开，站点组才有可选平台；detail 见 expandSiteSwitcher。
                List<ArticleList> siteExpanded = expandSiteSwitcher(rule, url, items);
                if (siteExpanded != null) items = siteExpanded;
                // 规则没配 class_name 时，分类/筛选往往是页面脚本自己 push 进来的控件条目：
                // col_type=scroll_button、url 是 @lazyRule= 的点击脚本，点一下写 MY_VAR 再 refreshPage，
                // 列表数据在同一张页面里重算（海阔的「动态分类」就是这个模型）。
                // 这类控件以前跟正片一起塞进列表，页面上就成了「分类名 / 筛选词当视频」。
                // 分类/筛选都从原始条目里按行切：分组靠 blank_block，组名靠行首的不可点项，
                // 所以这里必须把未过滤的 items 交进去（控件、组名、选中项都在里面）。
                List<ArticleList> contents = contents(items);
                // 子类 chips 行的真实地址顺手记进 CATE_URL_CACHE（选中项地址被置空时补地址要用），
                // 大类模式下它虽然只当筛选，这份缓存同样成立。所以这一步要在大类判断之前跑。
                // 规则返回体里自己声明的 class/filters（海阔手册的分类结果对象）。
                // 本体就是按这份出顶部标签与筛选条；宿主以前只取 data、把这两个键丢了再靠 chip 行倒推，
                // 倒推出来的跟规则写好的那份必然对不上（每个分类的筛选项是规则按分类写死的）。
                // 有声明就先用声明，没有才回退到下面的倒推——这是兜底，不是主路径。
                JSONObject declaredHome = parseDeclaredHome(com.fongmi.hiker.engine.HikerEngine.takeDeclaredHome());
                // 声明里的 type_id 是规则自己的地址；点它要走「动态分类」重放，所以建一份
                // 「规则 type_id → 宿主 type_id」的映射，声明的 filters 键要跟着换。
                java.util.Map<String, String> declaredIdMap = new java.util.HashMap<>();
                JSONArray declaredClasses = declaredClasses(declaredHome, declaredIdMap);
                JSONObject declaredFilters = declaredFilters(declaredHome, declaredIdMap);
                if (declaredClasses.length() > 0 || declaredFilters.length() > 0) {
                    SpiderDebug.log(TAG, "首页规则声明了分类/筛选 classes=%d filters=%d",
                            declaredClasses.length(), declaredFilters.length());
                }
                JSONArray cateClasses = cateClasses(items);
                // 有图标大类卡时：大类行是分类栏（整页模块切换＝站点级），本页的子类 chips 行是它的筛选条。
                JSONArray moduleClasses = moduleClasses(items);
                if (moduleClasses.length() > 0) {
                    classes = moduleClasses;
                    filters = moduleFilters(items);
                    if (!hasFilterGroups(filters) && hasFilterGroups(declaredFilters)) {
                        filters = new JSONObject(declaredFilters.toString());
                        SpiderDebug.log(TAG, "module-classes 本页没算出筛选，用规则声明的那份 filters=%d", filters.length());
                    }
                    mergeCachedFilters(filters);
                    list = toVodList(rule, contents, true);
                    SpiderDebug.log(TAG, "homeContent id=%s url=%s mode=module-classes classes=%d filters=%d items=%d cost=%dms",
                            siteId, url, classes.length(), filters.length(), list.length(), System.currentTimeMillis() - start);
                } else if (cateClasses.length() > 0 || declaredClasses.length() > 0) {
                    // 规则自己声明了分类就先用它：type_name 是规则定的，type_id 是规则自己的地址，
                    // 点了按动态分类重放（与本体的「换分类重算本页」同一条路）。声明在、就用声明，
                    // 倒推只在规则没给 class 时兜底。
                    if (declaredClasses.length() > 0) {
                        classes = declaredClasses;
                        filters = new JSONObject(declaredFilters.toString());
                        SpiderDebug.log(TAG, "dyn-classes 用规则声明的分类 classes=%d filters=%d",
                                classes.length(), filters.length());
                    } else {
                        classes = cateClasses;
                        filters = dynFilters(items, cateClasses);
                    }
                    // 分类页里算出来的筛选（dynContent 落进缓存）也并进来：
                    // 海阔的筛选行只在分类页渲染时 push，首页这一层本来就没有，
                    // 不合并的话「电影/剧集」进去永远是空筛选条。
                    mergeCachedFilters(filters);
                    list = toVodList(rule, contents, true);
                    SpiderDebug.log(TAG, "homeContent id=%s url=%s mode=dyn-classes classes=%d filters=%d items=%d cost=%dms",
                            siteId, url, classes.length(), filters.length(), list.length(), System.currentTimeMillis() - start);
                } else {
                    JSONArray dirClasses = dirClasses(rule, contents);
                    if (dirClasses != null) {
                        classes = dirClasses;
                        // 目录分类的筛选是「进这一页才 push 出来」的（子类图标行在分类页里），
                        // 首页这一层本来没有。分类页把算出来的组记进了缓存，这里并进去，
                        // 重进站点时这个分类的筛选条就已经在，不用再等一次分类页回来。
                        mergeCachedFilters(filters);
                        SpiderDebug.log(TAG, "homeContent id=%s url=%s mode=dir-classes classes=%d filters=%d items=%d cost=%dms",
                                siteId, url, classes.length(), filters.length(), items.size(), System.currentTimeMillis() - start);
                    } else {
                        // 整页一条正片都没有、全是「可点但形似控件」的条目（顺丰首页就是这种：
                        // 34 条全是二级目录入口）。它们不是被混进来的零散按钮，而是这一屏的分类本身，
                        // 所以交付成分类栏，点一条就是进它自己的二级目录；塞进海报墙就成了一墙
                        // 点开是空页的卡，干脆不排（页面上会只剩「这里什么都没有」那句）。
                        JSONArray entryClasses = contents.isEmpty() ? entryClassesOf(items) : null;
                        if (entryClasses != null) {
                            classes = entryClasses;
                            filters = new JSONObject();
                            mergeCachedFilters(filters);
                            SpiderDebug.log(TAG, "homeContent id=%s url=%s mode=entry-classes classes=%d（整页都是可点目录条目，按分类栏交付） cost=%dms",
                                    siteId, url, classes.length(), System.currentTimeMillis() - start);
                        } else {
                            classes = singleClass(rule);
                            list = toVodList(rule, contents, true);
                            // 这一页连一条分类行都没有（规则把状态存在 setItem/storage 里时，清变量也回不到
                            // 第 1 页）。本体的顶部分类栏是首页面自带的数组，不会因为翻页消失；宿主每次重建，
                            // 只能把这条规则上一次给出的那份沿用回来，点一下分类就回到它自己的分类页。
                            JSONArray remembered = rememberedHomeClasses();
                            if (remembered.length() >= 2) {
                                classes = remembered;
                                JSONObject rememberedFilters = rememberedHomeFilters();
                                if (rememberedFilters != null && !hasFilterGroups(filters)) {
                                    filters = new JSONObject(rememberedFilters.toString());
                                }
                                SpiderDebug.log(TAG, "homeContent id=%s url=%s mode=remembered-classes classes=%d filters=%d（本页没有分类行，沿用上次那份） items=%d cost=%dms",
                                        siteId, url, classes.length(), filters.length(), list.length(), System.currentTimeMillis() - start);
                            } else {
                                SpiderDebug.log(TAG, "homeContent id=%s url=%s mode=list classes=%d items=%d cost=%dms",
                                        siteId, url, classes.length(), list.length(), System.currentTimeMillis() - start);
                            }
                        }
                    }
                }
            } else {
                classes = classes(rule);
                filters = filters(rule);
                SpiderDebug.log(TAG, "homeContent id=%s recommend=none classes=%d（规则分了类，首页列表留空）", siteId, classes.length());
            }
            JSONObject root = new JSONObject();
            root.put("class", classes);
            if (filters.length() > 0) root.put("filters", filters);
            root.put("list", list);
            // 真分类栏（≥2 项）留一份给下一次：规则把状态存在 storage 里、重进站点仍落在不带分类行的
            // 深页时，这份就是顶上用的那份。单项兜底（singleClass）不记，免得把「本来就没分类」也缓存成分类。
            if (classes.length() >= 2) rememberHomeClasses(classes, filters);
            return root.toString();
    
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "homeContent 失败 id=%s err=%s\n%s", siteId, e.toString(),
                    android.util.Log.getStackTraceString(e));
            if (e instanceof Exception) throw (Exception) e;
            throw new RuntimeException(e);
        }
    }

    @Override
    public String categoryContent(String tid, String pg, boolean filter, HashMap<String, String> extend) throws Exception {
        // 分类/列表页永远是规则级存储：详情页的按影片作用域不能顺着线程池线程漏过来。
        com.fongmi.hiker.service.parser.JSEngine.getInstance().setStorageScope("");
        try {
            ArticleListRule rule = rule();
            if (rule == null) return "";
            if (tid != null && tid.startsWith(DIR_ID)) {
                return dirContent(rule, tid.substring(DIR_ID.length()), parsePage(pg), extend);
            }
            if (tid != null && tid.startsWith(CATE_ID)) {
                return dynContent(rule, tid.substring(CATE_ID.length()), parsePage(pg), extend);
            }
            int page = parsePage(pg);
            int index = parseIndex(tid);
            String nextKey = "cat|" + siteId + "|" + index;
            // 翻页脚本里可能读 MY_CLASS_NAME / MY_CLASS_URL，先把环境铺好再执行它。
            applyEnv(rule, index);
            if (page > 1) {
                if (isPageEnd(nextKey)) {
                    SpiderDebug.log(TAG, "category 该分类已到底，忽略下一页请求 key=%s page=%d", nextKey, page);
                    return "";
                }
                String nextUrl = NEXT_URL_CACHE.get(nextKey);
                if (!TextUtils.isEmpty(nextUrl)) {
                    // 规则不是用 fypage 翻页，而是页面里一个「下一页 ▶ [第 N 页]」按钮：
                    // 执行它（脚本自己 putMyVar('qn.page') 并 refreshPage），再按当前分类重跑。
                    SpiderDebug.log(TAG, "category 按脚本翻页 key=%s page=%d url=%s", nextKey, page, briefUrl(nextUrl));
                    clickRule(nextUrl, rule);
                } else if (!canPage(rule.getUrl())) {
                    // 地址里没有 fypage、页面里也没有「下一页」按钮：不直接判死。
                    // 有些源的翻页按钮文案是「加载更多/查看更多」，还有的什么提示都没有、只能往下翻，
                    // 拿回来只要和已加载过的某一页一致就会被判到底，因此这里放行一次让内容说话。
                    SpiderDebug.log(TAG, "category 没有 fypage 也没有下一页脚本，按页码尝试一次 tid=%s page=%d", tid, page);
                }
                if (!enterFetch(nextKey, page)) {
                    SpiderDebug.log(TAG, "category 同页已有请求在跑，忽略 key=%s page=%d", nextKey, page);
                    return "";
                }
            }
            // hiker 的 MY_PAGE：规则里写 `if (MY_PAGE === 1)` 决定首屏要不要出筛选条，页码必须带下去。
            // 页码与筛选都必须先写回 rule 再拼地址：classPageUrl 是深拷一份 rule 再去替换
            // fyclass/fyarea/…，晚于拼地址设置的话，筛选项根本进不了地址，fyAll 也就永远是分类。
            rule.setPage(page);
            // 筛选条上「分类/热门/评书/榜单/我的」这类本页 chip：以前这一支只认 area/year/sort，
            // dyn: 的值被直接丢掉，于是筛选条上有选项、点下去列表一条不变。执行逻辑只有一份
            // （applyDynChips），与目录页、动态分类页、首页共用。
            // 顺序：先执行 chip（它可能整页换掉规则），再在**最终**那份规则上写 area/year/sort 与页码，
            // 否则换页之后筛选项落在被丢掉的那份规则上，等于没选。
            // 第 2 页起只重放 @rule 这一类（纯解析、无副作用）：不重放它会退回没被换过的原分类地址，
            // 翻出来就成了另一份列表；@lazyRule 的仍只在第 1 页执行（脚本头常 clearMyVar，
            // 重放会把页码/状态打回第一页），第 2 页起沿用同一份引擎状态把页面脚本再跑一遍。
            rule = applyDynChips(rule, rule, extend, "", page <= 1);
            if (page <= 1) applyEnv(rule, index);
            rule.setPage(page);
            applyFilters(rule, extend, index);
            String url = classPageUrl(rule, index, page);
            long start = System.currentTimeMillis();
            List<ArticleList> items = run(rule, url);
            try {
                rememberNextPage(items, nextKey);
            } catch (Throwable e) {
                SpiderDebug.log(TAG, "category 记录下一页失败 err=%s", e.toString());
            }
            // 分类页里规则常把「搜索框」这类控件和正片一起 push（col_type=input / 纯脚本 url），
            // 之前分类分支没做过滤，页面上就多出一张「搜索」卡片。这里和首页/目录走同一套过滤。
            JSONArray list = toVodList(rule, contents(items), true);
            SpiderDebug.log(TAG, "category id=%s tid=%s page=%d url=%s items=%d cost=%dms",
                    siteId, tid, page, url, list.length(), System.currentTimeMillis() - start);
            if (list.length() == 0) {
                if (page > 1) markPageEnd(nextKey, "第 " + page + " 页没有内容");
                return "";
            }
            if (page > 1 && sameAsLastPage(siteId + "|cat|" + tid + "|" + index, list)) {
                SpiderDebug.log(TAG, "category 第 %d 页与上一页内容相同，按到底处理 tid=%s", page, tid);
                markPageEnd(nextKey, "第 " + page + " 页与上一页相同");
                return "";
            }
            list = applyReverse(rule.getTitle(), list);
            JSONObject root = new JSONObject();
            root.put("page", page);
            // hiker 规则不给总页数：结果非空就允许再翻一页，翻空即止
            root.put("pagecount", page + 1);
            root.put("limit", list.length());
            root.put("total", list.length());
            root.put("list", list);
            if (page > 1) exitFetch(nextKey, page);
            return root.toString();
    
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "categoryContent 失败 id=%s err=%s\n%s", siteId, e.toString(),
                    android.util.Log.getStackTraceString(e));
            if (e instanceof Exception) throw (Exception) e;
            throw new RuntimeException(e);
        }
    }

    /**
     * 条目 → 详情。海阔的详情页是一张「播放列表」，不是单个地址：
     * ① 有 {@code detail_find_rule} 的（直播盒子这种平台→主播），先跑那一层，条目即剧集；
     * ② 首集地址本身就是播放列表文本（{@code 剧集名$地址}、多行、{@code $$$} 线路，或
     *    {@code {"names":[],"urls":[]}}），交给 {@link PlayListParser} 拆成线路 + 剧集，
     *    不再整段当地址丢给播放器。
     */
    @Override
    public String detailContent(List<String> ids) throws Exception {
        // 原生详情页也按「规则 + 这部片」隔离 $.setItem：规则里用固定 key 记的展开态、选中态
        // 不能跟着跑到别的影片上（否则第一次点击会被当成相反动作，看着像没反应）。
        boolean scopeSet = false;
        try {
            if (ids == null || ids.isEmpty()) return "";
            String id = ids.get(0);
            com.fongmi.hiker.service.parser.JSEngine.getInstance()
                    .setStorageScope("D|" + siteId + "|" + id);
            scopeSet = true;
            JSONObject pending = takePendingDetail(id);
            if (pending != null) return detailFromPending(id, pending);
            JSONObject payload = decode(id);
            String name = payload == null ? "" : payload.optString("n");
            String url = payload == null ? id : payload.optString("u");
            String extra = payload == null ? "" : payload.optString("p");
            String detailRule = payload == null ? "" : payload.optString("r");
            String detailCol = payload == null ? "" : payload.optString("c");
            // 条目 url 自带的 @rule= 就是「这条内容用哪条规则解析」：剥出来交给详情链路跑，
            // 地址只留真实页面给规则取 MY_URL（全能影视的详情就长这样：
            // https://站点/voddetail/127713.html#noHistory#@rule=js:require('common').renderDetail(MY_URL)）。
            // 判定目录的活由 HikerEngine.isDirUrl 干，能走到这里的都不是目录，所以这里对所有形态一视同仁。
            // url 里的这一段无论如何都要剥掉：带着 @rule= 去请求只会抓回一段垃圾，
            // 而脚本已经是「详情规则」时（条目带 r=）也不能让它留在地址里。
            if (url != null && url.contains("@rule=")) {
                int at = url.indexOf("@rule=");
                String js = url.substring(at + "@rule=".length()).trim();
                String base = url.substring(0, at);
                // base 里第一个 # 之后都是宿主/规则标记（#noHistory# / #immersiveTheme# / #noLoading#…），
                // 参数里的 # 都是 encodeURIComponent 过的，不会被误切。
                int hash = base.indexOf('#');
                if (hash > 0) base = base.substring(0, hash);
                // "@rule=" 后面那一整段就是要交给引擎的 find_rule，原样保留：引擎按
                // find_rule 是否以 "js:" 开头来区分「脚本」和「HTML 选择器」，
                // 这里把 js: 前缀剥掉，详情脚本就会被当成 CSS 选择器去解析
                // （日志里就是 q70: Could not parse query '(function () {...}'，结果 items=0，
                // 原生列表的详情永远取不到数据）。
                if (js.startsWith(".js:")) js = "js:" + js.substring(4);
                url = base;
                // 条目 url 自带的 @rule 是「这条内容自己的解析方式」，条目 r 字段是列表规则上的
                // detail_find_rule（作者给整站兜底的那条）。两者不能颠倒：聚合大全V2 的影视海报
                // url 是 @rule=…require("gz").detail()，而 r 里是给短剧用的兜底脚本（读 myVar 里的
                // djcode80），拿 r 优先就会去跑一个与本片无关的脚本 → 详情 0 线路、播放报
                // 「播放地址加载失败」。所以 url 自带 @rule 时一律以它为准，r 只在 url 没写时兜底。
                if (!TextUtils.isEmpty(js)) {
                    if (!TextUtils.isEmpty(detailRule) && !js.equals(detailRule)) {
                        SpiderDebug.log(TAG, "详情以条目 url 自带 @rule 为准（覆盖 r 字段）name=%s rLen=%d urlLen=%d",
                                name, detailRule.length(), js.length());
                    }
                    detailRule = js;
                }
                SpiderDebug.log(TAG, "详情条目自带 @rule，按详情规则处理 name=%s url=%s", name, url);
            }
            // 条目 url 可能是「伪地址」：https://站点/@lazyRule=.js:(…)()。海阔点这种条目时先执行脚本
            // （常是 putVar 写状态变量），返回值多数只是 toast 提示，真正的详情页由详情规则按状态变量
            // 自己决定（FoFo 这类规则就是 if(tgt)path=tgt）。宿主若不先执行，脚本状态是空的，
            // 详情规则拿到的是那个伪地址本身，抓回来的是站点首页残页 → 0 线路、0 剧集。
            // 「条目本身就是播放地址」：地址里带 @lazyRule 动态解析，且不是伪页面（域名根）——
            // 例如 YTB视频 的 /api/videoplay/123@lazyRule=Text.js:… ，一条就是一部片的唯一一集。
            // 这种不能当伪页面先执行脚本（会白抓一次，还把地址换成 m3u8 让详情无从下手），
            // 也不能退化成「网页播放」，直接按单集交给播放链路，解析交给 playerContent。
            boolean directPlay = url != null && url.contains("@lazyRule=")
                    && !com.fongmi.hiker.engine.HikerEngine.isPseudoPageUrl(url);
            if (url != null && url.contains("@lazyRule=") && !directPlay) {
                String js = url.substring(url.indexOf("@lazyRule=") + "@lazyRule=".length());
                String ret = HikerEngine.lazyRule(js, url, rule());
                if (ret.startsWith("http://") || ret.startsWith("https://") || ret.startsWith("hiker://")) {
                    SpiderDebug.log(TAG, "详情入口伪地址解析出真实地址 name=%s ret=%s", name, ret);
                    url = ret;
                } else {
                    SpiderDebug.log(TAG, "详情入口伪地址已执行 @lazyRule（返回「%s」），详情页由规则按状态变量自取 name=%s",
                            ret, name);
                }
            }
            // 整条地址就是一段点击脚本（@lazyRule= 后面全是脚本，前面没有真实页面）。
            // 这种条目语义上只对应「一部片的一个流」，绝不是「集1$集2$…」的多集拼串：
            // 脚本正文本来就有换行和 { }，按换行 / $ / # 拆一次就碎了。
            // 日志实证（胖大AV）：lines=1 episodes=8，vod_play_url 被拼成
            // 「第1集$@lazyRule=.js:((…)=>{\n#第2集$var domain = …」，播放时 lazyRule 只拿到半截脚本，
            // Rhino 报「不允许的字符：#」@1044:24，结果长度 0 → 判定这一集取流失败 → 「播放地址加载失败」。
            boolean clickScript = url != null && url.contains("@lazyRule=");
            // 音乐规则的「榜单/合集」条目：这一条点开的那一页本身就是整张榜单（汽水音乐 的
            // {@code hiker://page/hs?id=collection:…}）。它不满足 isPagesDetailEntry 那套
            // 「页规则里有没有交回取流地址」的判据（那一页是首页页规则，曲目卡片各自带播放脚本），
            // 但语义上它就是这部「合集」的详情：这里显式跑这一页，把页内曲目全摊成剧集。
            // 只在 type=music 上生效，视频规则的二级目录一根汗毛都不动。
            boolean musicCollection = isMusicCollectionItem(rule(), url) && TextUtils.isEmpty(detailRule);
            List<PlayListParser.Line> lines = new ArrayList<>();
            // 剧集要按需取的线路名（只在海阔详情里出现，见 lineContent）
            List<String> lazyNames = new ArrayList<>();
            // 详情页的「年份 / 地区 / 备注 / 导演 / 主演 / 简介」在规则里全是排版文字（封面卡的 desc、
            // 简介 rich_text），不捞出来宿主详情页就只剩片名和一排数字选集。
            JSONObject meta = new JSONObject();
            if (id.startsWith(TEXT_ID)) {
                // 阅读条目：正文要等「播放」时再跑那一页脚本取（这里只给一条「阅读」线路、一集）。
                PlayListParser.Line readLine = PlayListParser.newLine(READ_LINE,
                        java.util.Collections.singletonList(PlayListParser.newEpisode(
                                TextUtils.isEmpty(name) ? "正文" : name, id)));
                if (readLine != null) lines.add(readLine);
            } else if (!TextUtils.isEmpty(detailRule) || musicCollection || isPagesDetailEntry(url, detailRule)) {
                ArticleListRule parent = rule();
                // 详情规则真正要抓的是「页面」，不是条目那一整串宿主指令：
                // 岛的选集条目是 https://…/nid/1/#immersiveTheme#@lazyRule=.js:(…)，#标记# 是宿主指令、
                // @lazyRule= 之后是播放解析脚本。整串丢给 fetch 抓回来的是 14738 字节的残页，
                // 规则再按整页解析 → 一部只有 1 集的片子变出几十条「剧集」，且第 1 条才是真地址。
                String detailPage = detailPageUrl(url);
                if (!detailPage.equals(url)) {
                    SpiderDebug.log(TAG, "detail 抓详情用页面地址 name=%s url=%s", name, briefUrl(detailPage));
                }
                // 条目显式带了详情规则（海阔视图点进来的详情页、或条目 url 自带 @rule）时以它为准：
                // 这条内容真正跑的就是这条规则，主规则里的 detail_find_rule 只是默认值，
                // 两者不同还按主规则跑，重取回来的就是另一张页面（剧集也因此对不上）。
                ArticleListRule next = null;
                if (TextUtils.isEmpty(detailRule)) {
                    // 青花瓷影视 这类：海报地址是 hiker://page/erji?rule=…&vid=…，规则自己 pages 表里的
                    // erji 页就是详情页（详情头 + 选集 + 播放解析），而规则级 detail_find_rule 是空的。
                    // 不跑这一页，详情只能把条目地址原样当一集交出去（日志实证 lines=1 episodes=1，
                    // 播放地址还是 hiker://page/erji…），页面上就是「只有第1集、播放地址加载失败」。
                    // pages 的页规则本身就是这条内容的详情规则，直接用它跑。
                    next = HikerEngine.nextPage(parent, url, extra);
                    if (next != null) {
                        SpiderDebug.log(TAG, "detail 用 pages 里的详情页规则 name=%s url=%s ruleLen=%d", name,
                                briefUrl(url), next.getFind_rule() == null ? 0 : next.getFind_rule().length());
                    }
                }
                if (next == null && parent != null && !TextUtils.isEmpty(detailRule)
                        && !detailRule.equals(parent.getDetail_find_rule())) {
                    ArticleListRule explicit = com.alibaba.fastjson.JSON.parseObject(
                            com.alibaba.fastjson.JSON.toJSONString(parent), ArticleListRule.class);
                    if (explicit != null) {
                        explicit.setDetail_find_rule(detailRule);
                        if (!TextUtils.isEmpty(detailCol)) explicit.setDetail_col_type(detailCol);
                        next = HikerEngine.ruleFromDetail(explicit, detailPage, extra);
                        SpiderDebug.log(TAG, "detail 使用条目自带的详情规则 name=%s ruleLen=%d", name, detailRule.length());
                    }
                }
                if (next == null) next = HikerEngine.ruleFromDetail(parent, detailPage, extra);
                if (next == null) {
                    // 深层目录里 parent 可能是临时拼出来的规则（没有 detail_find_rule），
                    // 用条目自带的那条 detail 规则补一个父规则再还原，别因为缺字段直接丢掉这一层。
                    ArticleListRule fake = parent == null ? new ArticleListRule()
                            : com.alibaba.fastjson.JSON.parseObject(com.alibaba.fastjson.JSON.toJSONString(parent), ArticleListRule.class);
                    if (fake != null) {
                        fake.setDetail_find_rule(detailRule);
                        next = HikerEngine.ruleFromDetail(fake, detailPage, extra);
                    }
                }
                if (musicCollection && next == null) {
                    // 这一条本该跑 pages 里的那一页，却连规则都建不出来：别静默退化成「详情为空」，
                    // 日志里留一句，能直接对着 url 查 nextPage 为什么没命中。
                    SpiderDebug.log(TAG, "detail 音乐榜单/合集建不出这一页规则，退回原路 url=%s", briefUrl(url));
                }
                if (next != null) {
                    // 走 pages 详情页那条路时 detailRule 本来就是空的，规则由 nextPage 带过来，不能覆盖成空串
                    if (!TextUtils.isEmpty(detailRule)) next.setFind_rule(detailRule);
                    if (!TextUtils.isEmpty(detailCol)) next.setCol_type(detailCol);
                    String pageUrl = firstPageUrl(next);
                    long start = System.currentTimeMillis();
                    // 详情页的剧集往往是同一张页面里取的：枚举换线路时要拿同一个地址重跑脚本，
                    // 这里开「源码复用」，同一次请求只真抓一次，别把一张详情页反复请求。
                    com.fongmi.hiker.service.parser.JSEngine engine =
                            com.fongmi.hiker.service.parser.JSEngine.getInstance();
                    if (musicCollection) {
                        // 与 dirContent 新开一层同口径：这一页是「新窗口」，页面变量从空开始，
                        // 否则上一页留下的 putVar 会把这一页算成别的榜单/别的标签页。
                        com.fongmi.hiker.engine.HikerEngine.resetPageVars();
                        SpiderDebug.log(TAG, "detail 音乐榜单/合集：跑这一页并把页内曲目全部当剧集 name=%s url=%s",
                                name, briefUrl(pageUrl));
                    }
                    List<ArticleList> items;
                    engine.beginSourceReuse();
                    try {
                        items = run(next, pageUrl);
                        harvestDetailMeta(meta, items);
                        // 阅读类：详情层直接就是正文（小说这种一页到底）时，别再去找剧集/网页兜底，
                        // 给一条「阅读」线路，点它就是这篇正文。
                        //
                        // 漫画（type=cartoon）要留个心眼：它的详情页里也有 rich_text，但那是标签和简介，
                        // 不是正文。只要这一页切得出章节行（「第1话…」这种可点文本行），就必须按章节走，
                        // 否则一整部漫画被当成一篇「正文」，选集只剩一条（用户看到的就是「只有一集」）。
                        boolean readType = isReadRule(next);
                        // 音乐榜单/合集这一页就是一张曲目列表，永远不是「一页到底的正文」：
                        // 不认正文，免得整张榜单被拼成一条「阅读」线路只出一集。
                        String article = (readType && !musicCollection) ? articleText(items) : "";
                        // 规则 type 不是 read 时也要按结构认一次正文页：轻合集的子规则（type=read）
                        // 经 hiker://page/frameLoad 派生出来的页，type 继承的是合集主规则（type=tool），
                        // 只看 type 就会把正文页当目录过滤成 0 条（故事会点条目「无法解析」就是这么来的）。
                        // 结构判据只认「一条长正文 + 一个指向正文网页的版头行」，视频详情页总有选集/线路行，不会被改判。
                        if (TextUtils.isEmpty(article) && !musicCollection) article = articleBodyOf(items, bodyMinChars(next));
                        if (!TextUtils.isEmpty(article) && readType && hasChapterRows(items, pageUrl)) {
                            SpiderDebug.log(TAG, "detail 阅读类页面带章节行，按章节交付（不按正文）textLen=%d", article.length());
                            article = "";
                        }
                        if (!TextUtils.isEmpty(article)) {
                            PlayListParser.Line readLine = PlayListParser.newLine(READ_LINE,
                                    java.util.Collections.singletonList(PlayListParser.newEpisode(name,
                                            textIdOf(name, pageUrl, extra, payload == null ? "" : payload.optString("pic")))));
                            if (readLine != null) lines.add(readLine);
                            SpiderDebug.log(TAG, "detail 正文页 name=%s len=%d，按阅读线路交付", name, article.length());
                        } else {
                            lines.addAll(linesOfDetailPage(next, pageUrl, items, id, name,
                                    payload == null ? "" : payload.optString("pic"), lazyNames));
                        }
                    } finally {
                        engine.endSourceReuse();
                    }
                    SpiderDebug.log(TAG, "detail sub id=%s url=%s items=%d lines=%d cost=%dms", siteId, pageUrl,
                            items == null ? 0 : items.size(), lines.size(), System.currentTimeMillis() - start);
                }
            }
            // 「条目本身就是播放地址」的分流：先看这条点击脚本到底产出什么。
            // 资讯类规则（藏书阁的 网易新闻 就是这样）的条目脚本本身就是一段网页动作：
            // {@code javascript:document.write('<style…><article …>')}，产出的不是播放地址。
            // 播放器拿到它只能整屏白（日志实证：player lazyRule 结果长度=437，之后没有任何可播流），
            // 而本体是把这段脚本交给网页容器执行、正文就出来了。
            // 判据用脚本原文（含 document.write / javascript:），不靠先跑一遍猜：
            // 正常播放条目（YTB视频、胖大AV）的脚本里没有这两个词，不会被多跑一次。
            boolean webClick = lines.isEmpty() && (directPlay || clickScript) && url.contains("@lazyRule=")
                    && isWebClickScript(url.substring(url.indexOf("@lazyRule=") + "@lazyRule=".length()));
            if (webClick) {
                String script = url.substring(url.indexOf("@lazyRule=") + "@lazyRule=".length());
                String clickRet = com.fongmi.hiker.engine.HikerEngine.lazyRule(script, url, rule());
                if (clickRet != null && clickRet.startsWith("javascript:")) {
                    SpiderDebug.log(TAG, "detail 条目点击脚本产出网页动作，交内置网页执行 name=%s len=%d", name,
                            clickRet.length());
                    com.fongmi.android.tv.plugin.hiker.HikerUi.openWebScript(clickRet, name);
                    return "";
                }
                SpiderDebug.log(TAG, "detail 网页动作脚本没有产出 javascript: 动作，继续按原路走 name=%s ret=%s",
                        name, clickRet == null ? "(null)" : clickRet.substring(0, Math.min(48, clickRet.length())));
            }
            // 条目本身就是一条播放地址（@lazyRule 动态解析、地址里带 #标记#）时必须先按单集交付，
            // 绝不能交给 PlayListParser：它按 $ 和 # 切线路/剧集，一条带脚本的地址会被切成一串假剧集。
            // Av大聚合 就是这样：真正只有 1 集的片子被切成「第1集…第N集」，脚本正文被 #第N集$ 劈开
            // （日志 js=(() => {#第2集$ var url = JSON.parse(fetch(input, {#第3集$ …），lazyRule 拿到半截
            // 脚本必然语法错误 → 退化成嗅探 → 接口返回的是 JSON 不是页面 → 也播不出来。
            if (lines.isEmpty() && (directPlay || clickScript)) {
                PlayListParser.Line line = PlayListParser.newLine(DEFAULT_LINE,
                        java.util.Collections.singletonList(PlayListParser.newEpisode(name, url)));
                if (line != null) {
                    lines.add(line);
                    SpiderDebug.log(TAG, "detail 条目本身就是播放地址，按单集交付 name=%s url=%s", name,
                            url.substring(0, Math.min(96, url.length())));
                }
            }
            if (lines.isEmpty()) lines.addAll(PlayListParser.parse(url));
            if (lines.isEmpty() && isOpenablePage(url)) {
                // 详情解析不出剧集（页面被拦、规则改版、风控返回残页）时，别再拉倒：
                // 给一条「网页播放」入口，就是这张详情页本身，交给宿主嗅探/网页播放。
                // 它不是真数据，SiteApi.cacheDetail 按这条线路名跳过缓存，
                // 免得站点恢复后还一直只有这一集（历史坏缓存靠缓存版本号失效）。
                PlayListParser.Line line = PlayListParser.newLine(WEB_FALLBACK_LINE,
                        java.util.Collections.singletonList(PlayListParser.newEpisode(name, url)));
                if (line != null) {
                    lines.add(line);
                    SpiderDebug.log(TAG, "detail 解析不出剧集，退化为网页播放 name=%s url=%s", name, url);
                }
            }
            SpiderDebug.log(TAG, "detail id=%s name=%s url=%s lines=%s episodes=%s", siteId, name,
                    url == null ? "" : url.substring(0, Math.min(96, url.length())), lines.size(), totalEpisodes(lines));
            if (lines.isEmpty()) return "";
            if (TextUtils.isEmpty(name)) name = meta.optString("vod_name");
            String poster = payload == null ? "" : payload.optString("pic");
            if (TextUtils.isEmpty(poster)) poster = meta.optString("vod_pic");
            JSONObject vod = new JSONObject();
            vod.put("vod_id", id);
            vod.put("vod_name", name);
            vod.put("vod_remarks", meta.optString("vod_remarks"));
            vod.put("vod_pic", cleanPicUrl(poster));
            vod.put("vod_content", meta.optString("vod_content"));
            vod.put("vod_year", meta.optString("vod_year"));
            vod.put("vod_area", meta.optString("vod_area"));
            vod.put("vod_director", meta.optString("vod_director"));
            vod.put("vod_actor", meta.optString("vod_actor"));
            if (!TextUtils.isEmpty(meta.optString("type_name"))) vod.put("type_name", meta.optString("type_name"));
            vod.put("vod_play_from", TextUtils.join("$$$", lineNames(lines)));
            vod.put("vod_play_url", playUrl(lines));
            // 剧集还没取的线路：只给名字。宿主 Vod.setFlags 只认这个字段，
            // 其他源的详情里根本不出现它，行为与以前一致。
            if (!lazyNames.isEmpty()) {
                JSONArray lazy = new JSONArray();
                for (String lazyName : lazyNames) lazy.put(lazyName);
                vod.put("lazy_lines", lazy);
            }
            JSONObject root = new JSONObject();
            JSONArray list = new JSONArray();
            list.put(vod);
            root.put("list", list);
            return root.toString();
    
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "detailContent 失败 id=%s err=%s\n%s", siteId, e.toString(),
                    android.util.Log.getStackTraceString(e));
            if (e instanceof Exception) throw (Exception) e;
            throw new RuntimeException(e);
        } finally {
            if (scopeSet) com.fongmi.hiker.service.parser.JSEngine.getInstance().setStorageScope("");
        }
    }

    /**
     * 详情页里的一条到底是不是「一集」。
     *
     * <p>原生详情（{@link #toLine}）和海阔视图递过来的播放列表共用这一个判据：
     * 两边各筛一套的话，点开播放页看到的选集和视图里点的那一条就会对不上。
     */
    public static boolean isEpisodeItem(ArticleList item) {
        return isEpisodeItem(item, false);
    }

    /**
     * @param readPage 这一页是阅读类规则（type=read/cartoon）的详情页：章节行 {@code 地址#@rule=…}
     *                 是这一章的正文条目（见 {@link #readChapterRow}），不是「点开下一层」。
     */
    public static boolean isEpisodeItem(ArticleList item, boolean readPage) {
        if (item == null) return false;
        String url = item.getUrl() == null ? "" : item.getUrl().trim();
        if (isStateChip(url)) return false;
        if (isDetailChrome(item.getType(), url)) return false;
        // 阅读类章节行：地址是这一章的页面本身（或挂着 @rule= 打开正文），落地就是「读这一章」。
        if (readPage) {
            String col = item.getType() == null ? "" : item.getType().trim().toLowerCase();
            if (isRealUrl(readChapterRow(col, url) ? url.substring(0, url.indexOf("@rule=")) : url)) return true;
        }
        if (isNonContentItem(item.getTitle(), url)) return false;
        // 规则的「收藏」按钮和剧集同一种 col_type、同样带脚本地址，只能靠文案认，
        // 不收起来就会在播放页的选集里多出一集「收藏」。
        if (isDeadAction(item.getTitle())) return false;
        if (isActionUrl(url)) return false;
        return true;
    }

    /** 阅读类详情页的这条条目是不是「这一章的正文」（交给正文通道取字）。 */
    static boolean isReadChapterItem(ArticleList item, ArticleListRule pageRule) {
        if (item == null) return false;
        String url = item.getUrl() == null ? "" : item.getUrl().trim();
        String col = item.getType() == null ? "" : item.getType().trim().toLowerCase();
        return readChapterRow(col, url) && isReadRule(pageRule);
    }

    /**
     * 「当前音质/画质」这类状态选择组 chip 的地址判据。
     *
     * <p>它们和线路 chip 长得像，但语义完全不同：点它不换页面、不给播放地址，只
     * {@code putMyVar('zy_br',…)} 写个档位变量、{@code updateItem('zyq'+j,…)} 把自己换个底色，
     * 然后 {@code return "hiker://empty"}；取流的脚本（{@code zyPlayInner}）播放时才读这个变量。
     *
     * <p>两条特征同时成立才算：脚本里有 {@code updateItem(}（改自己样式的选择组专有），
     * 返回 {@code hiker://empty}（不跳页）。只凭「返回 empty」会把「收藏」这类动作钮也算进来。
     */
    static boolean isStateChip(String url) {
        if (TextUtils.isEmpty(url)) return false;
        if (!url.contains("updateItem(")) return false;
        // 真取流的脚本也可能 updateItem，但它一定带 playedUrl/urls 这类播放包，不能当选择组排掉。
        if (url.contains("urls:") || url.contains("urls=[") || url.contains("playedUrl")) return false;
        return url.contains("hiker://empty");
    }

    /** 连续的一整排状态选择组 chip（≥2 项才算一组；单项只是普通按钮）。没有返回 null。 */
    static List<ArticleList> stateChipRowAt(List<ArticleList> items, int index) {
        if (items == null || index < 0 || index >= items.size()) return null;
        if (!isStateChipOf(items.get(index))) return null;
        int from = index;
        while (from > 0 && isStateChipOf(items.get(from - 1))) from--;
        int to = index;
        while (to + 1 < items.size() && isStateChipOf(items.get(to + 1))) to++;
        if (to - from + 1 < 2) return null;
        return new ArrayList<>(items.subList(from, to + 1));
    }

    /** 这一页里第一排状态选择组 chip；没有返回 null。 */
    public static List<ArticleList> firstStateChipRow(List<ArticleList> items) {
        if (items == null) return null;
        for (int i = 0; i < items.size(); i++) {
            List<ArticleList> row = stateChipRowAt(items, i);
            if (row != null) return row;
        }
        return qualityTagRow(items);
    }

    /**
     * 「当前音质：」这类档位行的兜底识别：组名就是规则自己写的「当前音质/当前画质/清晰度」，
     * 组内每个选项只把档位写进变量（{@code putMyVar/setItem}）再 refreshPage，脚本里没有 updateItem。
     *
     * <p>只按组名认，不能放宽 {@link #isStateChip}：区间行（1-50/51-100…）的脚本同样是「写变量 + refreshPage」，
     * 放宽会把整排区间也当成档位组，听书那 27 段线路就会走错分支。
     */
    static List<ArticleList> qualityTagRow(List<ArticleList> items) {
        if (items == null) return null;
        for (int i = 0; i < items.size(); i++) {
            ArticleList tag = items.get(i);
            String name = chipName(tag.getTitle());
            if (TextUtils.isEmpty(name)) continue;
            if (!(name.startsWith("当前") || name.contains("音质") || name.contains("画质") || name.contains("清晰度"))) continue;
            String tagUrl = tag.getUrl() == null ? "" : tag.getUrl().trim();
            if (tagUrl.contains("@lazyRule=")) continue;
            List<ArticleList> row = new ArrayList<>();
            for (int j = i + 1; j < items.size(); j++) {
                ArticleList item = items.get(j);
                String col = item == null || item.getType() == null ? "" : item.getType().trim().toLowerCase();
                String url = item == null || item.getUrl() == null ? "" : item.getUrl().trim();
                if (!isChipColType(col) || !url.contains("@lazyRule=")) break;
                if (isDeadAction(item.getTitle())) continue;
                row.add(item);
            }
            if (row.size() >= 2) {
                SpiderDebug.log(TAG, "detail 档位行按组名识别 tag=%s 档位=%d", name, row.size());
                return row;
            }
        }
        return null;
    }

    /** 这一页里属于档位行（或状态选择组）的条目，从内容里剔掉用。 */
    static boolean belongsTo(List<ArticleList> row, ArticleList item) {
        if (row == null || item == null) return false;
        for (ArticleList chip : row) if (chip == item) return true;
        return false;
    }

    static boolean isStateChipOf(ArticleList item) {
        return item != null && isStateChip(item.getUrl() == null ? "" : item.getUrl().trim());
    }

    /** 状态选择组当前生效的那一条（规则一般用 font color 或引号标它）。 */
    static ArticleList selectedStateChip(List<ArticleList> chips) {
        if (chips == null || chips.isEmpty()) return null;
        for (ArticleList chip : chips) {
            String title = chip.getTitle() == null ? "" : chip.getTitle();
            if (title.contains("font color") || isChipSelected(chip)) return chip;
        }
        return chips.get(0);
    }

    /**
     * 把一整排状态选择组 chip 变成线路：chip 名 → 线路名，同页内容条目 → 剧集。
     *
     * <p>每条线路的剧集地址都裹上 {@link #LINE_ID}，播放时先跑这条线路的 chip 置档位变量，
     * 再跑剧集自己的脚本。{@code content} 是这一页除 chip 行以外的内容条目（调用方已过滤）。
     */
    public static List<PlayListParser.Line> stateChipLines(List<ArticleList> chips, List<ArticleList> content) {
        List<PlayListParser.Line> lines = new ArrayList<>();
        if (chips == null || chips.isEmpty() || content == null || content.isEmpty()) return lines;
        java.util.LinkedHashSet<String> seen = new java.util.LinkedHashSet<>();
        for (ArticleList chip : chips) {
            String chipUrl = chip.getUrl() == null ? "" : chip.getUrl().trim();
            String chipName = stripHtml(chip.getTitle());
            if (TextUtils.isEmpty(chipUrl) || TextUtils.isEmpty(chipName)) continue;
            List<PlayListParser.Episode> episodes = new ArrayList<>();
            seen.clear();
            for (ArticleList item : content) {
                if (!isEpisodeItem(item)) continue;
                String link = item.getUrl() == null ? "" : item.getUrl().trim();
                if (link.isEmpty() || link.startsWith("pics://") || !seen.add(link)) continue;
                episodes.add(PlayListParser.newEpisode(stripHtml(item.getTitle()), lineScopedUrl(chipUrl, link)));
            }
            if (episodes.isEmpty()) continue;
            lines.add(PlayListParser.newLine(chipName, episodes));
        }
        return lines;
    }

    /** 剧集地址裹上「线路 chip 脚本」：{@code hiker://line?<chip b64>|<剧集 b64>}。 */
    public static String lineScopedUrl(String chipUrl, String epUrl) {
        if (TextUtils.isEmpty(chipUrl) || TextUtils.isEmpty(epUrl)) return epUrl;
        return LINE_ID + b64(chipUrl) + "|" + b64(epUrl);
    }

    /** 线路作用域里取回剧集原始地址（播放包只认原始地址，查看/定位都用它）。 */
    static String episodeUrlOfScoped(String url) {
        if (url == null || !url.startsWith(LINE_ID)) return url;
        int bar = url.indexOf('|', LINE_ID.length());
        if (bar < 0) return url;
        String ep = unB64(url.substring(bar + 1));
        return ep == null ? url : ep;
    }

    /** 线路作用域里取回 chip 脚本地址（播放前先跑它把档位变量写进去）。 */
    static String chipUrlOfScoped(String url) {
        if (url == null || !url.startsWith(LINE_ID)) return "";
        int bar = url.indexOf('|', LINE_ID.length());
        if (bar < 0) return "";
        String chip = unB64(url.substring(LINE_ID.length(), bar));
        return chip == null ? "" : chip;
    }

    /** URL 安全的 base64（去掉填充）：线路壳里要拼 {@code |} 分隔，标准表里的 {@code +}{@code /} 会碍事。 */
    static String b64(String text) {
        if (text == null) return "";
        return android.util.Base64.encodeToString(text.getBytes(java.nio.charset.StandardCharsets.UTF_8),
                android.util.Base64.NO_WRAP | android.util.Base64.URL_SAFE | android.util.Base64.NO_PADDING);
    }

    static String unB64(String text) {
        if (TextUtils.isEmpty(text)) return null;
        try {
            return new String(android.util.Base64.decode(text, android.util.Base64.URL_SAFE | android.util.Base64.NO_WRAP),
                    java.nio.charset.StandardCharsets.UTF_8);
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "线路壳解码失败 len=%d err=%s", text.length(), e.toString());
            return null;
        }
    }


    /**
     * 海阔视图把「这一页的剧集」递给宿主：{@code episodes} 每项 {@code {n: 标题, u: 条目地址}}。
     * 播放页按同一个 vod_id 取详情时直接用它，因此不必再抓一次详情页。
     */
    public static void putPendingDetail(String vodId, String name, String pic, JSONArray episodes) {
        if (TextUtils.isEmpty(vodId) || episodes == null || episodes.length() == 0) return;
        JSONObject data = new JSONObject();
        try {
            data.put("n", name == null ? "" : name);
            data.put("pic", pic == null ? "" : pic);
            data.put("eps", episodes);
            data.put(PENDING_AT, System.currentTimeMillis());
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "暂存整页剧集失败 err=%s", e.toString());
            return;
        }
        PENDING_DETAIL.put(vodId, data);
        SpiderDebug.log(TAG, "暂存整页剧集 vodLen=%d 集数=%d", vodId.length(), episodes.length());
    }

    /**
     * 视图详情页的多线路版本：海阔详情页的线路就是这个页面自己的一排 chip，
     * 播放页要的是「线路 + 各自的剧集」。只递当前那一页的剧集会退化成一条「线路1」，
     * 用户在海阔视图里看到的 6 条线路到播放页只剩 1 条——所以按线路分组一起递。
     */
    public static void putPendingDetail(String vodId, String name, String pic, List<PlayListParser.Line> lines) {
        putPendingDetail(vodId, name, pic, lines, null);
    }

    /**
     * 同上，另带「按需取的线路名」：目录层直接给出的详情形态（听书/小说的分段 chip）里，
     * 只有当前那一段有剧集，其余各段点开时才取。这些名字必须跟着暂存一起递给播放页，
     * 否则点开详情就只剩当前一段，用户在页面上的那排 1-50/51-100 全丢。
     */
    public static void putPendingDetail(String vodId, String name, String pic, List<PlayListParser.Line> lines,
            List<String> lazyNames) {
        if (TextUtils.isEmpty(vodId) || lines == null || lines.isEmpty()) return;
        JSONArray arr = new JSONArray();
        int total = 0;
        try {
            for (PlayListParser.Line line : lines) {
                if (line == null || line.episodes == null || line.episodes.isEmpty()) continue;
                JSONArray eps = new JSONArray();
                for (PlayListParser.Episode episode : line.episodes) {
                    if (episode == null || TextUtils.isEmpty(episode.url)) continue;
                    JSONObject ep = new JSONObject();
                    ep.put("n", episode.name == null ? "" : episode.name);
                    ep.put("u", episode.url);
                    eps.put(ep);
                }
                if (eps.length() == 0) continue;
                JSONObject item = new JSONObject();
                item.put("n", line.name == null ? "" : line.name);
                item.put("eps", eps);
                arr.put(item);
                total += eps.length();
            }
            if (arr.length() == 0) return;
            JSONObject data = new JSONObject();
            data.put("n", name == null ? "" : name);
            data.put("pic", pic == null ? "" : pic);
            data.put("lines", arr);
            if (lazyNames != null && !lazyNames.isEmpty()) {
                JSONArray lazy = new JSONArray();
                for (String lazyName : lazyNames) if (!TextUtils.isEmpty(lazyName)) lazy.put(lazyName);
                if (lazy.length() > 0) data.put("lazy", lazy);
            }
            data.put(PENDING_AT, System.currentTimeMillis());
            PENDING_DETAIL.put(vodId, data);
            SpiderDebug.log(TAG, "暂存整页剧集 vodLen=%d 线路=%d 集数=%d 按需=%d", vodId.length(), arr.length(), total,
                    lazyNames == null ? 0 : lazyNames.size());
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "暂存整页剧集失败 err=%s", e.toString());
        }
    }

    /**
     * 这一集刚才已经解析过（海阔视图点击时），播放页起播直接复用。
     *
     * <p>{@code content} 必须是 {@code playerContent} 的完整报文；只传直链一律不存，
     * 否则播放页拿到的是一个解析不了的「报文」，结果就是空地址 + 播放地址加载失败。
     */
    public static void putPendingPlay(String url, String content) {
        if (TextUtils.isEmpty(url) || TextUtils.isEmpty(content)) return;
        String body = content.trim();
        if (!body.startsWith("{")) {
            SpiderDebug.log(TAG, "暂存播放报文不是报文，忽略 len=%d 前缀=%s",
                    body.length(), body.length() > 40 ? body.substring(0, 40) : body);
            return;
        }
        PENDING_PLAY.put(url.trim(), new PendingPlay(System.currentTimeMillis(), body));
    }

    /**
     * 取走暂存剧集，同时把年龄写进报文（{@link #PENDING_AGE}）供详情日志打印。
     *
     * <p>超过 {@link #PENDING_TTL_MS} 的直接丢弃并返回 null，让调用方走常规解析：宁可多跑一次脚本，
     * 也不能拿几分钟前的一页剧集冒充线路表。
     */
    private static JSONObject takePendingDetail(String vodId) {
        if (TextUtils.isEmpty(vodId)) return null;
        JSONObject data = PENDING_DETAIL.remove(vodId);
        if (data == null) return null;
        long age = System.currentTimeMillis() - data.optLong(PENDING_AT);
        if (data.optLong(PENDING_AT) <= 0 || age > PENDING_TTL_MS) {
            SpiderDebug.log(TAG, "暂存剧集已过期 age=%dms 上限=%dms，弃用改走常规解析", age, PENDING_TTL_MS);
            return null;
        }
        try {
            data.put(PENDING_AGE, age);
        } catch (Throwable ignored) {
            // 只是日志用的年龄，写不进去不影响详情内容
        }
        SpiderDebug.log(TAG, "取用暂存剧集 age=%dms", age);
        return data;
    }

    /**
     * 这份详情是不是刚用「单线路暂存剧集」拼出来的。详情缓存用它挡掉不该缓存的形状。
     *
     * <p>消耗式：问一次就把登记取走，同一个 id 的后续请求不会再被认成暂存详情。
     */
    public static boolean isPendingOnlyDetail(String vodId) {
        if (TextUtils.isEmpty(vodId)) return false;
        Long at = PENDING_ONLY_DETAIL.remove(vodId);
        return at != null && System.currentTimeMillis() - at <= PENDING_ONLY_TTL_MS;
    }

    /**
     * 取走暂存报文（一次性消费）。过期的直接丢掉、返回 null，让调用方照常规解析再跑一遍：
     * 宁可多跑一次脚本，也不能拿二十秒前解析出来的地址去起播（地址可能已经失效）。
     */
    private static String takePendingPlay(String url) {
        if (TextUtils.isEmpty(url)) return null;
        PendingPlay pending = PENDING_PLAY.remove(url.trim());
        if (pending == null) return null;
        long age = System.currentTimeMillis() - pending.at;
        if (pending.at <= 0 || age > PENDING_TTL_MS) {
            SpiderDebug.log(TAG, "暂存报文已过期 age=%dms 上限=%dms，弃用改走常规解析", age, PENDING_TTL_MS);
            return null;
        }
        SpiderDebug.log(TAG, "取用暂存报文 age=%dms len=%d", age, pending.content.length());
        return pending.content;
    }

    /**
     * 用视图递来的整页剧集拼出详情：一条线路、每集一条，地址仍交给 playerContent 逐集解析。
     *
     * <p>视图这次递来的是多线路（{@code lines}）时按线路逐条拼：线路名原样用页面上的名字，
     * 播放页的「线路」一栏就是海阔视图里那排 chip，数量与名字都对得上。
     */
    private String detailFromPending(String id, JSONObject pending) throws Exception {
        JSONArray lineArray = pending.optJSONArray("lines");
        if (lineArray != null && lineArray.length() > 0) return detailFromPendingLines(id, pending, lineArray);
        JSONArray eps = pending.optJSONArray("eps");
        List<String> rows = new ArrayList<>();
        for (int i = 0; eps != null && i < eps.length(); i++) {
            JSONObject ep = eps.optJSONObject(i);
            if (ep == null) continue;
            String u = ep.optString("u").trim();
            if (TextUtils.isEmpty(u)) continue;
            rows.add(playListName(stripHtml(ep.optString("n"))) + "$" + playListUrl(u));
        }
        if (rows.isEmpty()) {
            SpiderDebug.log(TAG, "视图递来的剧集为空，退回常规详情解析");
            return "";
        }
        JSONObject vod = new JSONObject();
        vod.put("vod_id", id);
        vod.put("vod_name", pending.optString("n"));
        vod.put("vod_pic", cleanPicUrl(pending.optString("pic")));
        vod.put("vod_play_from", DEFAULT_LINE);
        vod.put("vod_play_url", TextUtils.join("#", rows));
        JSONObject root = new JSONObject();
        JSONArray list = new JSONArray();
        list.put(vod);
        root.put("list", list);
        SpiderDebug.log(TAG, "详情用视图递来的整页剧集 集数=%d 线路=%s age=%dms", rows.size(), DEFAULT_LINE,
                pending.optLong(PENDING_AGE));
        // 只有一页剧集，不是这条内容的真实线路表：登记一次，别让详情缓存把它固化 5 分钟。
        PENDING_ONLY_DETAIL.put(id, System.currentTimeMillis());
        return root.toString();
    }

    /** 视图递来的多线路详情：线路名就是海阔视图里那排 chip 的文案，顺序也照页面来。 */
    private String detailFromPendingLines(String id, JSONObject pending, JSONArray lineArray) throws org.json.JSONException {
        List<String> froms = new ArrayList<>();
        List<String> blocks = new ArrayList<>();
        int total = 0;
        for (int i = 0; i < lineArray.length(); i++) {
            JSONObject line = lineArray.optJSONObject(i);
            if (line == null) continue;
            JSONArray eps = line.optJSONArray("eps");
            List<String> rows = new ArrayList<>();
            for (int j = 0; eps != null && j < eps.length(); j++) {
                JSONObject ep = eps.optJSONObject(j);
                if (ep == null) continue;
                String u = ep.optString("u").trim();
                if (TextUtils.isEmpty(u)) continue;
                rows.add(playListName(stripHtml(ep.optString("n"))) + "$" + playListUrl(u));
            }
            if (rows.isEmpty()) continue;
            String name = stripHtml(line.optString("n"));
            froms.add(TextUtils.isEmpty(name) ? DEFAULT_LINE : name);
            blocks.add(TextUtils.join("#", rows));
            total += rows.size();
        }
        if (froms.isEmpty()) {
            SpiderDebug.log(TAG, "视图递来的多线路全是空集，退回常规详情解析");
            return "";
        }
        JSONObject vod = new JSONObject();
        vod.put("vod_id", id);
        vod.put("vod_name", pending.optString("n"));
        vod.put("vod_pic", cleanPicUrl(pending.optString("pic")));
        vod.put("vod_play_from", TextUtils.join("$$$", froms));
        vod.put("vod_play_url", TextUtils.join("$$$", blocks));
        JSONArray lazy = pending.optJSONArray("lazy");
        if (lazy != null && lazy.length() > 0) vod.put("lazy_lines", lazy);
        JSONObject root = new JSONObject();
        JSONArray list = new JSONArray();
        list.put(vod);
        root.put("list", list);
        SpiderDebug.log(TAG, "详情用视图递来的整页剧集 线路=%d 集数=%d 线路名=%s 按需=%d age=%dms", froms.size(), total,
                TextUtils.join("/", froms), lazy == null ? 0 : lazy.length(), pending.optLong(PENDING_AGE));
        return root.toString();
    }

    /**
     * 海阔视图的详情页 → 宿主线路：与原生详情共用同一套枚举（{@link #detailLines}）。
     *
     * <p>视图点播时先按这条把页面上的线路逐条取回来，再一起递给播放页；只在播放页用当前那一页的
     * 剧集，就会出现「视图里 6 条线路、播放页只有线路1」。
     */
    public List<PlayListParser.Line> linesOfDetail(ArticleListRule rule, String pageUrl, List<ArticleList> items) {
        if (rule == null || items == null || items.isEmpty()) return new ArrayList<>();
        com.fongmi.hiker.service.parser.JSEngine engine =
                com.fongmi.hiker.service.parser.JSEngine.getInstance();
        engine.beginSourceReuse();
        try {
            return detailLines(rule, pageUrl, items);
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "视图详情枚举线路失败 err=%s", e.toString());
            return new ArrayList<>();
        } finally {
            engine.endSourceReuse();
        }
    }

    /**
     * 详情页 → 宿主线路。
     *
     * <p>海阔的详情页把所有线路摊在一个列表里：当前线路的剧集，加上「🔁 其它线路（N 集）」这种
     * 点了只写状态变量再 refreshPage 的按钮。宿主要的是「线路 + 剧集」，所以：
     * <ol>
     *   <li>当前线路：列表里真正的剧集，线路名取规则自己写的「最快线路：X」/「▶ X」那行；</li>
     *   <li>换线路按钮：按按钮名各开一条线路，做法就是替用户点一下（脚本写状态变量）后
     *       重跑一次详情脚本，把它那一线路的剧集取回来；</li>
     *   <li>全程在变量快照上做，跑完还原，用户回到这一页仍是原来那条线路。</li>
     * </ol>
     * 取不到剧集的按钮（脚本跑失败/和已有线路完全一样）不占线路位，只记日志。
     */
    private List<PlayListParser.Line> detailLines(ArticleListRule rule, String pageUrl, List<ArticleList> items) throws Exception {
        return detailLines(rule, pageUrl, items, null, null, null, null);
    }

    /**
     * 详情 → 线路。{@code lazyVodId} 非空时，需要另取一张页面的线路不在详情里枚举：
     * 只登记线路名与「怎么点」，用户切到它时由 {@link #lineContent} 再取（见那边注释）。
     */
    /**
     * 一页「详情形态」（详情页、或目录层直接给出的作品页）里的线路。
     *
     * <p>一条链路一个来源：详情页（{@code detailContent}）和目录层详情形态（{@code detailShapeOf}）
     * 都走这里，否则两处各写一套，档位组在一处按线路交付、在另一处又被逐条点 chip 枚举去重成 1 条。
     *
     * <p>顺序就是海阔页面上的语义顺序：先认「当前音质/画质」档位选择组（它本身就是线路，chip 只写
     * 档位变量，取流脚本播放时才读），再按规则自己写的分组标题切线路，最后才是逐个点 chip 枚举。
     */
    private List<PlayListParser.Line> linesOfDetailPage(ArticleListRule rule, String pageUrl, List<ArticleList> items,
            String lazyVodId, String vodName, String vodPic, List<String> lazyNames) throws Exception {
        // 控件结构只扫一次，后面的分段行/档位行/线路行都读这一份。
        // 以前 rangeLines 自己再扫一遍、detailLines 又扫一遍，同一个条目在三次扫描里的身份可以不同
        // （一次算分段 chip、一次算换线路 chip），结构关系就散成了三份各自写的 if。
        DetailChips chips = scanChips(items, pageUrl, isReadRule(rule));
        // 先认「章节分段行」：长篇的分段（1-50/51-100…）在海阔里就是那一排 chip，点哪段看哪段。
        // 它们既不是档位（换音质），也不是线路（同一批集的另一个源），所以走单独一条路径：
        // 当前段直接给剧集，其余段只给线路名、等用户切过去再取。
        List<PlayListParser.Line> ranges = rangeLines(rule, pageUrl, items, chips, lazyVodId, vodName, lazyNames);
        if (!ranges.isEmpty()) return ranges;
        List<ArticleList> chipRow = firstStateChipRow(items);
        List<ArticleList> content = items;
        if (chipRow != null) {
            content = new ArrayList<>();
            for (ArticleList item : items) {
                if (isStateChipOf(item) || belongsTo(chipRow, item)) continue;
                content.add(item);
            }
        }
        List<PlayListParser.Line> chipLines = chipRow == null
                ? new ArrayList<>() : stateChipLines(chipRow, content);
        if (!chipLines.isEmpty()) {
            SpiderDebug.log(TAG, "detail 档位选择组按线路交付 线路=%d names=%s",
                    chipLines.size(), TextUtils.join("/", lineNames(chipLines)));
            return chipLines;
        }
        // 详情页自己带线路分组标题时，按标题切线路：名字是规则给的真名
        // （全能影视的「云播资源 [共 10 集]」），不是宿主编的「线路1」。
        List<PlayListParser.Line> grouped = groupedLines(content);
        if (!grouped.isEmpty()) {
            SpiderDebug.log(TAG, "detail 按分组标题切线路 %d 条 names=%s",
                    grouped.size(), TextUtils.join("/", lineNames(grouped)));
            return grouped;
        }
        // 扣掉档位行之后内容是另一批条目时，控件结构得重扫：档位行本身就是那一片的 tag/chip，
        // 带着它扫出来的分组会把档位选项再来一遍（档位已经在上面按线路交付过了）。
        DetailChips contentChips = content == items ? chips : scanChips(content, pageUrl, isReadRule(rule));
        return detailLines(rule, pageUrl, content, contentChips, lazyVodId, vodName, vodPic, lazyNames);
    }

    /**
     * 找「章节分段行」：控件行里整行都是可点 chip、名字全是区间形状（{@code 1-50} / {@code 51-100}）。
     * 只认整行，不认个别项——选集里偶尔混着一条「共 908 章」的提示，那一条不是分段。
     */
    private static List<ArticleList> rangeChipRow(List<ArticleList> items) {
        for (List<ArticleList> row : controlRows(items)) {
            if (row == null || row.size() < 2) continue;
            boolean all = true;
            for (ArticleList item : row) {
                String name = chipName(item == null ? "" : item.getTitle());
                String url = item == null || item.getUrl() == null ? "" : item.getUrl().trim();
                boolean clickable = url.contains("@lazyRule=") || url.contains("@rule=");
                if (!clickable || !RANGE_LINE.matcher(name).matches()) {
                    all = false;
                    break;
                }
            }
            if (all) return row;
        }
        return null;
    }

    /**
     * 这一页的「章节分段行」：一排可点 chip，名字全是 {@code 1-50}/{@code 51-100} 这种区间。
     *
     * <p>长篇（听书/小说）的分段在 8.83 里就是详情页上那排 {@code scroll_button}：点一段，
     * 脚本只写档位变量 + refreshPage，本页重算就换成那一段的章节。以前宿主把这排 chip 当
     * 「换线路候选」逐条去点重跑（19 段 = 19 次整页脚本，慢到没法用），或者干脆当排版件丢掉，
     * 表现就是「选集只有第一段、后面全没了」。这里按「段」交付：当前段给剧集，
     * 其余段只给线路名，用户切到哪段才取哪段（{@link #lineContent} 按 chip 脚本重跑）。
     */
    private List<PlayListParser.Line> rangeLines(ArticleListRule rule, String pageUrl, List<ArticleList> items,
            DetailChips chips, String lazyVodId, String vodName, List<String> lazyNames) {
        RangePlan plan = planRangeLines(rule, pageUrl, items, chips, vodName, null);
        if (plan == null) return new ArrayList<>();
        int lazy = 0;
        if (lazyVodId != null && lazyNames != null) {
            for (int i = 0; i < plan.names.size(); i++) {
                recordLazyLine(lazyVodId, plan.names.get(i), rule, pageUrl, plan.chips.get(i), vodName, "");
                lazyNames.add(plan.names.get(i));
                lazy++;
            }
        }
        SpiderDebug.log(TAG, "detail 章节分段行按线路交付 当前=%s 分段=%d 懒=%d 集数=%d",
                plan.head.name, plan.names.size() + 1, lazy, plan.head.episodes.size());
        List<PlayListParser.Line> lines = new ArrayList<>();
        lines.add(plan.head);
        return lines;
    }

    /**
     * 章节分段页（{@code 1-50 / 51-100 …}）的公共规划：当前这一段排成一条「有剧集」的线路，
     * 其余各段只留名字 + 各自的 chip 地址，等用户切过去再取。
     *
     * <p>原生详情（{@link #rangeLines}）和海阔视图点集（{@link #rangeLinesOfPage}）走同一份规划：
     * 两处各写一套的话，同一本书在视图里点进去和在原生详情里点进去，线路名、段数、懒加载登记会对不上。
     *
     * @param currentHint 已知「用户点的这一集属于哪一段」时传那个段的 chip 名（视图点集用），
     *                    原生详情没有这个信息，传 null
     * @return 分段行不存在、或当前段排不出剧集时返回 null（调用方按原路走）
     */
    private static RangePlan planRangeLines(ArticleListRule rule, String pageUrl, List<ArticleList> items,
            DetailChips chips, String vodName, String currentHint) {
        // 主来源是判据中心认出的「分段行」身份（与线路行互斥，一个 role 只判一次）；
        // 只有它没认出来时才退到按「整行都是区间名」的形态扫描兜底。
        List<ArticleList> row = chips != null && chips.rangeLine && chips.lineGroup != null
                ? new ArrayList<>(chips.lineGroup.candidates()) : rangeChipRow(items);
        if (row == null || row.isEmpty()) return null;
        // 只认「第一段从第 1 集起」的真分段行：形状对得上的还有分类页的年代筛选
        // （1990-1999 / 2000-2009 也是整行区间 chip），把它当章节分段会整排章节都丢掉。
        if (!rangeRowStartsAtFirst(row)) return null;
        java.util.Set<ArticleList> inRow = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        for (ArticleList item : row) inRow.add(item);
        List<ArticleList> content = new ArrayList<>();
        for (ArticleList item : items) {
            if (item == null || inRow.contains(item) || isStateChipOf(item)) continue;
            content.add(item);
        }
        // 当前段优先取判据中心已经认出的当前取值（它按段判底色，比这里「一律信底色」可靠）；
        // 没有底色/选中态时用调用方给的 hint（用户点的那一集落在哪个区间）；再退到底色、第一条。
        ArticleList current = null;
        String knownCurrent = chips != null && chips.lineGroup != null && chips.rangeLine
                ? chips.lineGroup.selected : "";
        for (ArticleList item : row) {
            if (!TextUtils.isEmpty(knownCurrent) && knownCurrent.equals(chipName(item.getTitle()))) {
                current = item;
                break;
            }
        }
        if (current == null && !TextUtils.isEmpty(currentHint)) {
            for (ArticleList item : row) {
                if (currentHint.equals(chipName(item.getTitle()))) {
                    current = item;
                    break;
                }
            }
        }
        if (current == null) {
            for (ArticleList item : row) {
                if (isChipSelected(item, true)) {
                    current = item;
                    break;
                }
            }
        }
        if (current == null) current = row.get(0);
        String currentName = chipName(current.getTitle());
        PlayListParser.Line head = toLine(currentName, content, pageUrl, true, true, vodName, isReadRule(rule));
        if (head == null || head.episodes == null || head.episodes.isEmpty()) {
            // 当前段排不出剧集：别把这排 chip 当线路交出去（会得到一排空线路），
            // 交回原有的线路枚举路径，行为与以前一致。
            SpiderDebug.log(TAG, "章节分段行排不出当前段剧集，交回线路枚举分段=%d 当前=%s", row.size(), currentName);
            return null;
        }
        RangePlan plan = new RangePlan(head);
        for (ArticleList item : row) {
            if (item == current) continue;
            String name = chipName(item.getTitle());
            String chipUrl = item.getUrl() == null ? "" : item.getUrl().trim();
            if (TextUtils.isEmpty(name) || TextUtils.isEmpty(chipUrl)) continue;
            plan.names.add(name);
            plan.chips.add(chipUrl);
        }
        return plan;
    }

    /**
     * 分段行的规划结果：当前段那条线路（带剧集）+ 其余各段的 {@code names/chips}（一一对应）。
     */
    private static final class RangePlan {

        final PlayListParser.Line head;
        final List<String> names = new ArrayList<>();
        final List<String> chips = new ArrayList<>();

        RangePlan(PlayListParser.Line head) {
            this.head = head;
        }
    }

    /**
     * 海阔视图里点了一集：这一页是「章节分段页」时，把当前段当线路交给播放页，其余各段登记成懒加载线路。
     *
     * <p>以前视图这条路只递「当前页的那一批集」，其余分段一笔都不登记——播放页的线路切换里
     * 就只有这一段（用户看到的就是「听书只能听 1-50，其他段没做成懒加载线路」，只能退回视图里点 chip）。
     * 现在与原生详情同一份规划：线路切换里列出所有分段，切到哪段才取哪段。
     *
     * @param currentHint 用户点的那一集所属分段的 chip 名（{@link #rangeSegmentOfEpisode} 算出来的），
     *                    认不出时传空
     * @param episodeUrl  用户点的这一集的条目地址：当前段那条线路里必须含它，否则说明认错了段
     *                    （宁可交回原路，也不能把用户点的那一集弄丢）
     * @return 空表表示这不是分段页（或当前段排不出剧集），调用方按原路走
     */
    public static List<PlayListParser.Line> rangeLinesOfPage(String siteId, ArticleListRule rule, String pageUrl,
            List<ArticleList> items, String vodId, String vodName, String vodPic, String currentHint,
            String episodeUrl, List<String> lazyNames) {
        if (items == null || items.isEmpty()) return new ArrayList<>();
        DetailChips chips = scanChips(items, pageUrl, isReadRule(rule));
        RangePlan plan = planRangeLines(rule, pageUrl, items, chips, vodName, currentHint);
        if (plan == null) return new ArrayList<>();
        if (!TextUtils.isEmpty(episodeUrl) && !lineHasUrl(plan.head, episodeUrl)) {
            SpiderDebug.log(TAG, "hikerView 分段行认出的当前段不含点的那一集，交回原路 当前=%s", plan.head.name);
            return new ArrayList<>();
        }
        int lazy = 0;
        if (!TextUtils.isEmpty(vodId) && lazyNames != null) {
            for (int i = 0; i < plan.names.size(); i++) {
                recordLazyLineAt(siteId, vodId, plan.names.get(i), rule, pageUrl, plan.chips.get(i), vodName,
                        vodPic);
                lazyNames.add(plan.names.get(i));
                lazy++;
            }
        }
        SpiderDebug.log(TAG, "hikerView 章节分段按线路交付 当前=%s 分段=%d 懒=%d 集数=%d",
                plan.head.name, plan.names.size() + 1, lazy, plan.head.episodes.size());
        List<PlayListParser.Line> lines = new ArrayList<>();
        lines.add(plan.head);
        return lines;
    }

    /** 这条线路里有没有这一集（按条目地址比）。 */
    private static boolean lineHasUrl(PlayListParser.Line line, String url) {
        if (line == null || line.episodes == null || TextUtils.isEmpty(url)) return false;
        String want = url.trim();
        for (PlayListParser.Episode episode : line.episodes) {
            if (episode != null && want.equals(episode.url)) return true;
        }
        return false;
    }

    /** 分段行的第一段是不是从第 1 集起（{@code 1-50}）—— 章节分段的硬特征。 */
    private static boolean rangeRowStartsAtFirst(List<ArticleList> row) {
        if (row == null || row.isEmpty()) return false;
        String name = chipName(row.get(0) == null ? "" : row.get(0).getTitle());
        int[] bounds = rangeBounds(name);
        return bounds != null && bounds[0] == 1;
    }

    /**
     * 用户点的这一集属于分段行里的哪一段：按集名里的集号落在哪个区间认（{@code 第12集} → {@code 1-50}）。
     *
     * <p>分段 chip 在海阔里常没有底色（{@code text} 型的 chip 行，本会话日志里就是 {@code 选中=}），
     * 单看 chip 认不出「当前是哪一段」；而用户点的那一集自带集号，是最硬的证据。
     *
     * @return 命中的 chip 名；认不出返回空串
     */
    public static String rangeSegmentOfEpisode(List<ArticleList> items, String episodeTitle) {
        if (items == null || items.isEmpty() || TextUtils.isEmpty(episodeTitle)) return "";
        int number = firstNumber(episodeTitle);
        if (number <= 0) return "";
        DetailChips chips = scanChips(items);
        List<ArticleList> row = chips.rangeLine && chips.lineGroup != null
                ? new ArrayList<>(chips.lineGroup.candidates()) : rangeChipRow(items);
        if (row == null || row.isEmpty()) return "";
        for (ArticleList item : row) {
            String name = chipName(item.getTitle());
            if (TextUtils.isEmpty(name)) continue;
            int[] bounds = rangeBounds(name);
            if (bounds == null) continue;
            if (number >= bounds[0] && number <= bounds[1]) return name;
        }
        return "";
    }

    /** 取第一段阿拉伯数字（{@code 第12集} → 12，{@code 12、标题} → 12）。 */
    private static int firstNumber(String text) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\\d+").matcher(text);
        if (!m.find()) return -1;
        try {
            return Integer.parseInt(m.group());
        } catch (Throwable e) {
            return -1;
        }
    }

    /** 区间名 {@code 1-50} → {1,50}；不是区间名返回 null。 */
    private static int[] rangeBounds(String name) {
        if (TextUtils.isEmpty(name)) return null;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(\\d+)\\s*[-~－—]\\s*(\\d+)").matcher(name);
        if (!m.find()) return null;
        try {
            return new int[]{Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2))};
        } catch (Throwable e) {
            return null;
        }
    }

    /**
     * 某条线路重跑后一条剧集都排不出来时的取证：把这一页前 10 条的「类型 + 地址开头 + 有无底色」落一行日志。
     *
     * <p>只打总量不够：`全是按钮/文本，丢弃 57 条` 分不清是这些条目地址为空、还是地址被脚本改写成了
     * {@code hiker://empty}、还是文案命中了动作词。类型和地址开头一眼就能对上规则的写法。
     */
    private static void briefItems(List<ArticleList> items, String lineName) {
        if (items == null || items.isEmpty()) {
            SpiderDebug.log(TAG, "detailLines 线路「%s」重跑后是空页", lineName);
            return;
        }
        StringBuilder sb = new StringBuilder();
        int n = Math.min(items.size(), 10);
        for (int i = 0; i < n; i++) {
            ArticleList one = items.get(i);
            if (one == null) continue;
            if (sb.length() > 0) sb.append(" | ");
            sb.append('#').append(i).append(' ').append(one.getType()).append(" \"")
                    .append(chipName(one.getTitle())).append("\" ")
                    .append(briefUrl(one.getUrl() == null ? "" : one.getUrl().trim()));
        }
        SpiderDebug.log(TAG, "detailLines 线路「%s」重跑后条目=%d 前%d条=%s", lineName, items.size(), n, sb);
    }

    private List<PlayListParser.Line> detailLines(ArticleListRule rule, String pageUrl, List<ArticleList> items,
            String lazyVodId, String vodName, String vodPic, List<String> lazyNames) throws Exception {
        return detailLines(rule, pageUrl, items, scanChips(items, pageUrl, isReadRule(rule)),
                lazyVodId, vodName, vodPic, lazyNames);
    }

    private List<PlayListParser.Line> detailLines(ArticleListRule rule, String pageUrl, List<ArticleList> items,
            DetailChips chips, String lazyVodId, String vodName, String vodPic, List<String> lazyNames) throws Exception {
        List<PlayListParser.Line> lines = new ArrayList<>();
        // 阅读类详情页的「章节行」就是可读正文条目，判据要带上这个身份（见 readChapterRow）。
        boolean readPage = isReadRule(rule);
        if (chips == null) chips = new DetailChips();
        // 「当前音质：无损/高品/标准/流畅」这种档位组：每条线路的剧集就是同一批歌，
        // 差别只在取流档位。它们必须留下来当 4 条线路，并且每条线路的剧集都裹上该档位的脚本，
        // 播放前先置档位再解析——否则「高品」只是换个名字，音质一个档都不会变。
        boolean qualityLine = isQualityGroup(chips);
        String currentName = TextUtils.isEmpty(chips.selected) ? DEFAULT_LINE : chips.selected;
        // 档位组没有选中态时（规则只用 updateItem 改样式，没给底色/标记），当前线路就是第一档：
        // 以前直接落 DEFAULT_LINE，详情上就多一条跟自己无关的「线路1」，四个档位反倒成了另外四条。
        if (TextUtils.isEmpty(chips.selected) && qualityLine) {
            String first = firstChipName(chips.clickable);
            if (!TextUtils.isEmpty(first)) currentName = first;
        }
        PlayListParser.Line current = toLine(currentName, items, pageUrl, chips.hasSwitchers, true, vodName, readPage);
        if (current != null) lines.add(current);
        List<ArticleList> switches = chips.clickable;
        if (switches.isEmpty()) return lines;
        // 不设条数上限：详情整段在 beginSourceReuse 里跑，点同一张页面的 chip 不会重复抓源码，
        // 真正的成本是脚本重跑。只有「点完要去另一张页面」的线路才转懒加载（下面 per-item 判断）。
        Map<String, String> snapshot = com.fongmi.hiker.service.parser.JSEngine.getInstance().snapshotVars();
        long start = System.currentTimeMillis();
        int added = 0;
        int consecutiveEmpty = 0;
        try {
            for (int i = 0; i < switches.size(); i++) {
                ArticleList item = switches.get(i);
                String name = chipName(item.getTitle());
                if (TextUtils.isEmpty(name)) continue;
                // 收藏按钮这类动作件在 DetailGroup.candidates() 里已经按身份过滤掉了，
                // 这里不再复判一次（同一语义两处判，改一处忘一处就是「收藏按钮有时算线路」）。
                if (name.equals(currentName) || name.equals(chips.selected)) {
                    // 当前线路本身也在候选里（规则把选中项也写成可点 chip 时）：点它等于原地重绘，
                    // 再开一条同名的线路只会多出一条重复的「默认线路」。
                    SpiderDebug.log(TAG, "detailLines 「%s」就是当前线路，跳过", name);
                    continue;
                }
                if (lazyVodId != null && chipNeedsOwnPage(item.getUrl())) {
                    // 点这一条要去另一张页面取：详情里不抓，只登记下来，等用户真的切到它再取。
                    recordLazyLine(lazyVodId, name, rule, pageUrl, item.getUrl(), vodName, vodPic);
                    // 线路名照样交出去（剧集留空，宿主按 lazy_lines 挂成空线路）：用户切到它时才取。
                    if (lazyNames != null) lazyNames.add(name);
                    SpiderDebug.log(TAG, "detailLines 「%s」需要另取一页，按懒加载登记（切到该线路时才取）", name);
                    continue;
                }
                try {
                    clickRule(item.getUrl(), rule);
                } catch (Throwable e) {
                    SpiderDebug.log(TAG, "detailLines 线路「%s」点击脚本失败 err=%s", name, e.toString());
                    if (++consecutiveEmpty >= MAX_CONSECUTIVE_EMPTY) break;
                    continue;
                }
                List<ArticleList> lineItems = run(rule, pageUrl);
                PlayListParser.Line line = toLine(name, lineItems, pageUrl, chips.hasSwitchers, true, vodName, readPage);
                if (line == null) {
                    SpiderDebug.log(TAG, "detailLines 线路「%s」重跑后没有剧集，跳过", name);
                    briefItems(lineItems, name);
                    // 站点被拦/风控时每条线路都会抓空。连续空说明不是这一条的问题，
                    // 继续枚举只会继续往站点灌请求，直接收手（已经拿到的线路照常返回）。
                    if (++consecutiveEmpty >= MAX_CONSECUTIVE_EMPTY) {
                        SpiderDebug.log(TAG, "detailLines 连续 %d 条线路取不到剧集，停止枚举（多半是页面抓不到）", consecutiveEmpty);
                        break;
                    }
                    continue;
                }
                if (qualityLine) {
                    line = scopeLine(line, item.getUrl());
                } else if (chips.kindOf(item) != GRP_LINE && sameEpisodes(lines, line)) {
                    // 只有「分组不明」的候选才按剧集集合去重：这种位置常常是正序/倒序这类排序按钮。
                    // 分组名明确写着「线路」的，就是海阔详情页那排线路 chip——它们的剧集地址往往一模一样
                    // （地址里是同一段 lazyRule，真正换的是脚本里的线路变量），按地址去重会把 6 条线路
                    // 并成 1 条，播放页就只剩一条。
                    SpiderDebug.log(TAG, "detailLines 线路「%s」与已有线路剧集相同，跳过", name);
                    continue;
                }
                lines.add(line);
                added++;
                consecutiveEmpty = 0;
            }
        } finally {
            com.fongmi.hiker.service.parser.JSEngine.getInstance().restoreVars(snapshot);
        }
        SpiderDebug.log(TAG, "detailLines 控件 tag=%s 选中线路=%s 可点chip=%d 新增=%d 合计=%d cost=%dms",
                chips.tagName, chips.selected, switches.size(), added, lines.size(), System.currentTimeMillis() - start);
        return lines;
    }

    /** 一排 chip 里第一个有名字的（档位组没有选中态时用它当当前线路）。 */
    private static String firstChipName(java.util.List<ArticleList> chips) {
        if (chips == null) return "";
        for (ArticleList item : chips) {
            String name = chipName(item.getTitle());
            if (!TextUtils.isEmpty(name)) return name;
        }
        return "";
    }

    /** 音质/画质档位词表：整排都是这些词，就是「当前音质：」这类档位组。 */
    private static final java.util.Set<String> QUALITY_NAMES = new java.util.HashSet<>(java.util.Arrays.asList(
            "无损", "高品", "标准", "流畅", "超清", "高清", "标清", "蓝光", "杜比", "母带",
            "4K", "1080P", "720P", "540P", "SQ", "HQ", "FLAC"));

    /**
     * 这一页产线路的那一组是不是「档位组」（当前音质/画质/清晰度…）。
     *
     * <p>档位线路的剧集本来就完全相同（同一批歌，只是取流档位不同），按剧集集合去重会把
     * 4 条并成 1 条——用户看到的就是「线路不全」。判据两种：组名写着音质/画质/清晰度，
     * 或组内候选全是档位词（规则常把组名省掉，只写一排「无损/高品/标准/流畅」）。
     */
    private static boolean isQualityGroup(DetailChips chips) {
        if (chips == null) return false;
        String tag = chips.tagName == null ? "" : chips.tagName.replace(" ", "");
        if (tag.contains("音质") || tag.contains("音質") || tag.contains("画质") || tag.contains("畫質")
                || tag.contains("清晰度") || tag.contains("品质")) return true;
        java.util.List<ArticleList> candidates = chips.lineGroup == null ? null : chips.lineGroup.candidates();
        if (candidates == null || candidates.isEmpty()) return false;
        int hit = 0;
        for (ArticleList item : candidates) {
            String name = chipName(item.getTitle()).replace(" ", "").toUpperCase();
            if (name.startsWith("当前")) continue;
            if (QUALITY_NAMES.contains(name)) hit++;
        }
        return hit >= 2 && hit == candidates.size();
    }

    /**
     * 把一条线路的剧集裹上「这条档位的脚本」：播放前先点一次它（写进档位变量），再解析剧集自己的地址。
     *
     * <p>线路作用域的编码与 {@link #lineScopedUrl} 一致，{@code playerContent} 用
     * {@link #chipUrlOfScoped} 取脚本、{@link #episodeUrlOfScoped} 取回剧集地址。
     */
    private static PlayListParser.Line scopeLine(PlayListParser.Line line, String chipUrl) {
        if (line == null || line.episodes == null || line.episodes.isEmpty()) return line;
        if (TextUtils.isEmpty(chipUrl)) return line;
        java.util.List<PlayListParser.Episode> scoped = new ArrayList<>();
        for (PlayListParser.Episode episode : line.episodes) {
            if (episode == null || TextUtils.isEmpty(episode.url)) continue;
            scoped.add(PlayListParser.newEpisode(episode.name, lineScopedUrl(chipUrl, episode.url)));
        }
        return scoped.isEmpty() ? line : PlayListParser.newLine(line.name, scoped);
    }

    // ---------------- 详情页控件结构（align ArticleListAdapter 的 scroll_button 绑定逻辑） ----------------

    /** 线路分组：tag 名里带「线路/源」。 */
    private static final int GRP_LINE = 1;
    /** 选集/排序分组：tag 名里带「选集/排序/集数/顺序」。 */
    private static final int GRP_SORT = 2;
    /** 没有 tag、或 tag 名认不出来：仍当候选，靠「跑出来的剧集集合是否相同」判定是不是真线路。 */
    private static final int GRP_OTHER = 3;

    /**
     * 详情页条目自带的 extra（海阔 {@code video://} 的 videoRules / videoExcludeRules 等）。
     *
     * <p>宿主播放时只拿得到「一集的 url」，条目对象到这里就断了，所以按 url 记一份。
     * 只服务紧随其后的播放请求，超过 200 条就整体丢弃，不留无用状态。
     */
    private static final java.util.Map<String, String> VIDEO_EXTRA = new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * 详情页里的一组 chip（＝海阔页面上的一行）：组名（tag）、组内当前取值、组内可点选项。
     *
     * <p>为什么必须按行分开：一页里通常不止一行——「线路」一行、「选集/排序」一行（正序/倒序）。
     * 以前把所有 chip 拍平成一组，只有一个 tagName 和一个 selected，后一行的选中项会把前一行的
     * 覆盖掉（聚合大全V2 的「选集」盖掉「默认线路」），基线线路名就错成了「选集」，
     * 而真正被选中的「默认线路」因为不可点又从没进过候选，第一条线路凭空消失。
     */
    private static final class DetailGroup {
        String tagName = "";
        int kind = GRP_OTHER;
        String selected = "";
        /** 点了重绘本页的 chip（换线路/换分类/换排序）。 */
        final List<ArticleList> switchers = new ArrayList<>();
        /** 点了出播放地址的普通 chip（剧集按钮）。 */
        final List<ArticleList> plain = new ArrayList<>();

        /**
         * 候选：有切换类就只枚举切换类，一条都没有才退回普通 chip。
         *
         * <p>「收藏/订阅」这类动作钮也算切换类（脚本里 refreshPage 改自己的样式），但它不是线路。
         * 详情页把收藏放在剧集行上面时，以前它会把整行剧集挤掉：那一组只剩「♡ 收藏」一个候选，
         * 页面被当成普通目录，短剧点开就落成二级目录（海报 + 共 N 集 + 第1集…）。
         */
        List<ArticleList> candidates() {
            List<ArticleList> live = new ArrayList<>();
            for (ArticleList item : switchers) {
                if (!isDeadAction(item.getTitle()) && !isOrderChip(item)) live.add(item);
            }
            if (!live.isEmpty()) return live;
            // 排序 chip 不是线路：正序/倒序 只改这一页的顺序（本体没有「线路」这个维度）。
            // 一条判据放在这里，所有按组取候选的地方（线路枚举、筛选、控件结构日志）都受益，
            // 不用每处各写一条排除。
            for (ArticleList item : plain) if (!isOrderChip(item)) live.add(item);
            return live;
        }
    }

    /** 详情页控件结构：按行分好的各组，以及由哪一组产线路。 */
    private static final class DetailChips {
        final List<DetailGroup> groups = new ArrayList<>();
        /** 这一页里存在「点了重绘本页」的切换类 chip。 */
        boolean hasSwitchers;
        /** 用来产线路的那一组（找不到线路组时退回选项最多的那一组）。 */
        DetailGroup lineGroup;
        /** 线路来自区间行（1-50/51-100…）：这种行每条选项都是一段剧集，条数可能很多。 */
        boolean rangeLine;
        String tagName = "";
        String selected = "";
        /** 组名之前单独成行的「当前线路」名（『⚡ 最快线路：光速(20)…』），下一个组建立时直接当 selected。 */
        String pendingLine = "";
        final List<ArticleList> clickable = new ArrayList<>();
        private final java.util.Map<ArticleList, Integer> kinds = new java.util.IdentityHashMap<>();

        int kindOf(ArticleList item) {
            Integer kind = kinds.get(item);
            return kind == null ? GRP_OTHER : kind;
        }
    }

    /**
     * 按海阔自己的渲染规则读详情页控件：{@code ArticleListAdapter} 绑定 scroll_button 时
     * 只看 {@code extra} 里有没有 {@code backgroundColor} —— 有就画底色（这就是「选中」），
     * 没有就是普通按钮。而 {@code UI.chip} 会把选中项的 url 改写成 {@code hiker://empty}、
     * {@code UI.tag} 的分组标题本身就是 {@code hiker://empty}，两者靠这个字段分开。
     */
    /** 详情页/播放页里一个条目的身份：只有一个，线路、选集、排版件、其它作品互斥。 */
    enum DetailRole {
        CARRIER,     // 播放主图：这一部片的那张卡，点它就取流
        LINE_NAME,   // 线路名/分组标题：「云播资源 [共 10 集]」「⚡ 最快线路：光速(20)」
        LINE_SWITCH, // 换线路 chip：点它重绘本页换一条线路
        TIER,        // 档位选择：无损/高品/标准…，是线路但不是集
        SORT,        // 排序控件：正序/倒序/升序/降序（本体没有线路维度，它只改这一页的顺序）
        ACTION,      // 动作按钮：收藏、展开、翻译、投屏、复制、换线路文字按钮…
        OTHER_WORK,  // 其它作品的卡：相关推荐、热播、同类
        CHROME,      // 排版件：简介富文本、空白块、分割线、封面同页卡
        EPISODE      // 一集
    }

    /** 条目判定结果：角色、分数、最强依据。 */
    static final class DetailJudge {
        DetailRole role = DetailRole.EPISODE;
        int score;
        String why = "";
    }

    /**
     * 阅读类详情页里的一条「章节行」：{@code 章节地址 + #标记#@rule=<打开正文页的规则>}。
     *
     * <p>判据三条同时成立：文本型条目（规则用 text_1/text_2 排章节）；地址里有 {@code @rule=}；
     * {@code @rule= 之前}是一张真网页。第三条是关键 —— 视频站「点开下一层」的载荷地址是
     * {@code hiker://empty##id} 这种伪地址，而章节行的前半段是这一章的页面本身。
     */
    private static boolean readChapterRow(String col, String url) {
        if (col == null || !col.startsWith("text")) return false;
        int at = url.indexOf("@rule=");
        if (at <= 0) return false;
        return isRealUrl(url.substring(0, at));
    }

    /**
     * 详情页一个条目的角色判定：唯一的判据入口，评分制，最高分胜出。
     *
     * <p>分值不是凭空定的，每一条都对应一次实际踩到的偏差（括号里是形态与来源）：
     * <ul>
     *   <li>{@code pic_*} + 取流脚本 = 播放主图（带推荐位的源把 pic 主图当线路、把 movie 推荐卡当播放主图，
     *       选集里就混进别的片）；</li>
     *   <li>带「共 N 集」的分组标题 = 线路名（全能影视「云播资源 [共 10 集]」、咸鱼「▶ z360m3u8 共11集」，
     *       不认它线路名就全落成「线路1」）；</li>
     *   <li>{@code refreshPage} / 自读自写的 ⇄ 或「🔁 线路」= 换线路 chip；</li>
     *   <li>{@code updateItem} 只写变量 = 档位（听书的 无损/高品/标准，混进选集就是 4 个假集）；</li>
     *   <li>收藏/动作协议/「—— 换线路 ——」这类文字按钮 = 动作（同一种 col_type，只能靠语义认）；</li>
     *   <li>{@code #noHistory#@rule=} 且地址是另一部片 = 其它作品卡（Best 尾部 12 条推荐）；</li>
     *   <li>rich_text/blank_block/图片地址/地址就是本页无脚本 = 排版件；</li>
     *   <li>剩下能播的（http、m3u8、{@code #concat#} 分段、{@code $$} 播放列表）= 集。</li>
     * </ul>
     */
    /**
     * 并列时的固定优先级：分相同就看谁在这张表里靠前。
     *
     * <p>语义顺序是「本体自己说它是播放主图」→「本体说它是分区/线路标题」→「本体说是排版件」→
     *  换线路/排序/档位 → 「其它作品的卡」→ 动作 → 最后才是「一集」。
     * 一集排最后是有意的：分相同的时候，宿主宁可少认一集，也不要把控件塞进选集
     * （以前 enum 顺序让 EPISODE 与 CHROME 在 60 分并列时靠声明顺序取，谁都说不清为什么）。
     */
    private static final DetailRole[] ROLE_TIE_ORDER = {
            DetailRole.CARRIER, DetailRole.LINE_NAME, DetailRole.CHROME, DetailRole.LINE_SWITCH,
            DetailRole.SORT, DetailRole.TIER, DetailRole.OTHER_WORK, DetailRole.ACTION, DetailRole.EPISODE
    };

    /** 否决项的直接结论（不进评分）。 */
    private static DetailJudge veto(DetailRole role, int score, String why) {
        DetailJudge judge = new DetailJudge();
        judge.role = role;
        judge.score = score;
        judge.why = why;
        return judge;
    }

    private static DetailJudge judgeDetail(ArticleList item, String pageUrl) {
        return judgeDetail(item, pageUrl, true, false);
    }

    private static DetailJudge judgeDetail(ArticleList item, String pageUrl, boolean trustBg) {
        return judgeDetail(item, pageUrl, trustBg, false);
    }

    /**
     * @param trustBg 是否相信 {@code extra.backgroundColor} 就是「选中」（与 {@link #isChipSelected} 同一口径：
     *                整页带底色的条数过多时那是规则上的配色，不能当选中）。
     * @param readPage 这一页是不是阅读类规则（{@code type=read/cartoon}）的详情页。阅读类的「章节行」
     *                在规则里是 {@code 章节地址 + #标记#@rule=js:…}：<b>点它就是这一章的正文</b>，
     *                与视频站「@rule= 是点开下一层」是两回事（17K小说 的 908 章全部栽在这一条上）。
     */
    private static DetailJudge judgeDetail(ArticleList item, String pageUrl, boolean trustBg, boolean readPage) {
        DetailJudge judge = new DetailJudge();
        if (item == null) {
            judge.role = DetailRole.CHROME;
            judge.why = "空条目";
            return judge;
        }
        String col = item.getType() == null ? "" : item.getType().trim().toLowerCase();
        String url = item.getUrl() == null ? "" : item.getUrl().trim();
        String title = stripHtml(item.getTitle() == null ? "" : item.getTitle()).trim();
        String name = chipName(item.getTitle());
        boolean clickable = url.contains("@lazyRule=") || url.contains("@rule=");
        boolean samePage = !TextUtils.isEmpty(pageUrl) && isSamePage(url, pageUrl);
        // 地址自带播放特征的条目（直链 / m3u8 / #concat# 分段）无论什么 col_type 都是「能播的东西」，
        // 下面「点开另一页」「只弹提示」「图标按钮」三条排除都要拿它做对冲，不能把真集一起排掉。
        boolean playingUrl = url.startsWith("http://") || url.startsWith("https://")
                || url.contains(".m3u8") || url.contains("#concat#");
        // ── 否决项（本体口径）：先判、命中即定论，不参与后面的比大小 ──
        // 这几类在 8.83 的 getChapters 里是「不进选集」的硬条件，不是「分数比别人低」。
        // 分开判之后，兜底方向才和本体一致：没认出来的形态不会再被兜底成「一集」，
        // 以前每接一个新站都先冒一批假集、再一条条加排除，根子就在「兜底是加分」。
        if (TextUtils.isEmpty(url)) {
            // 空地址在本体只说明「它不能当一集」，不等于「它是排版件」：
            // UI.tag 的组名、UI.chip 的选中项（地址都被规则改写成 hiker://empty）、
            // 当前线路横幅『⚡ 最快线路：光速(24)（点即播）』、『—— 换线路 ——』这类装饰线标签，
            // 全都没有地址。一刀切当 CHROME，这一页的当前线路就跟着消失，播放页只能退回
            // 宿主兜底的「线路1」——FoFo影院的线路行正是这么丢的（日志：不进线路候选
            // #最快线路：光速(24)（点即播） 角色=CHROME 依据=本体：空地址不是一集）。
            boolean label = !TextUtils.isEmpty(name) && (isLineLabel(name) || isPlainLineTag(name)
                    || !lineBannerName(name).isEmpty() || groupKind(name) != GRP_OTHER);
            if (label) return veto(DetailRole.LINE_NAME, 120, "本体：空地址→线路名/组名(不是排版件)");
            return veto(DetailRole.CHROME, 120, "本体：空地址不是一集");
        }
        if (url.contains("ignoreVideo") || url.contains("ignoreMusic"))
            return veto(DetailRole.CHROME, 110, "本体：ignoreVideo/ignoreMusic 不进选集");
        // 播放主图豁免：它是 pic_* + 取流脚本，地址本身可能就是一张封面图（isDetailChrome 会按
        // 「图片不是一集」判成排版件），也可能带 @rule=。
        boolean carrier = isPlayCarrier(item);
        if (!carrier && isDetailChrome(col, url))
            return veto(DetailRole.CHROME, 100, "本体：渲染层不是可点内容(rich_text/blank/line/图片)");
        if (!carrier) {
            if (url.contains("@rule=")) {
                if (readPage && readChapterRow(col, url))
                    return veto(DetailRole.EPISODE, 135, "本体：阅读类章节行(@rule= 打开的是本章正文)");
                return veto(DetailRole.OTHER_WORK, 125, "本体：@rule= 不进选集(进下一层)");
            }
            if (url.startsWith("hiker://page/") && !playingUrl)
                return veto(DetailRole.OTHER_WORK, 90, "点开另一个页面(hiker://page/)");
        }
        int[] score = new int[DetailRole.values().length];
        String[] basis = new String[DetailRole.values().length];
        int[] top = new int[DetailRole.values().length];

        // 播放主图：本体里「点中的那一项」就是当前要播的集，脚本挂在它自己身上（@lazyRule=）。
        // 本体档分最高：点击项是本体给选集定锚的地方，任何适配层判据都不能盖过它。
        if (carrier && url.contains("@lazyRule="))
            credit(score, basis, top, DetailRole.CARRIER, 130, "本体：点击项即当前集(pic_* + @lazyRule=)");
        if (col.startsWith("pic_") && url.contains("@lazyRule="))
            credit(score, basis, top, DetailRole.CARRIER, 95, "适配：播放主图 col=pic_*");

        // 线路名/分组标题。
        if (!TextUtils.isEmpty(title) && GROUP_TITLE.matcher(title).matches())
            credit(score, basis, top, DetailRole.LINE_NAME, 95, "分组标题(共 N 集)");
        if (!clickable && isLineLabel(name)) credit(score, basis, top, DetailRole.LINE_NAME, 70, "不可点的线路名");
        if (col.startsWith("text") && !clickable) credit(score, basis, top, DetailRole.LINE_NAME, 30, "文本型不可点");
        if (isPlainLineTag(name)) credit(score, basis, top, DetailRole.LINE_NAME, 25, "行内线路标签");
        // 本体渲染契约（规则用 UI.tag / UI.chip 产控件时就是这么写的）：
        // UI.tag 的分区标题——不可点、地址被改写成 hiker://empty、extra 只有 textSize；
        // UI.chip 的选中项——同样不可点，但 extra 带 backgroundColor。
        // 少了这两条，两者都会被「同 col_type 段内的内容项」这一档当成一集丢掉：
        // 分区标题丢了，紧跟它的排序 chip 就落进上一行（线路行里多出一条「正序」）；
        // 选中的线路 chip 丢了，这一页当前线路是谁就认不出来，线路名退化成宿主兜底的「线路1」。
        boolean shortName = !TextUtils.isEmpty(name) && name.length() <= 8;
        if (!clickable && shortName && (groupKind(name) != GRP_OTHER || isPlainLineTag(name)))
            credit(score, basis, top, DetailRole.LINE_NAME, 120, "本体：UI.tag 分区标题(线路/选集/排序)");
        // 选中项这条不卡字数：`shortName` 本来是为了挡住「正文段落被当 chip」，而控件型 col（scroll/flex/button）
        // 本身已经是按钮，不存在这个风险。河豚的当前线路写成『Z蓝光 (bytedance)』（17 字），
        // 被字数挡掉后整条落成「同段内容项」，当前线路随之消失 —— 线路名退化成「线路1」，
        // 那一排 6 条线路里也永远少一条当前线路。
        boolean controlCol = isControlCol(col);
        if (!clickable && (shortName || controlCol) && trustBg && hasSelectionBg(item))
            credit(score, basis, top, DetailRole.LINE_NAME, 130, "本体：UI.chip 选中项(地址改写成 hiker://empty+底色)");

        // 换线路 chip。
        if (clickable && url.contains("refreshPage")) credit(score, basis, top, DetailRole.LINE_SWITCH, 80, "重绘本页");
        if (isToggleChip(url)) credit(score, basis, top, DetailRole.LINE_SWITCH, 40, "只写变量 + 重绘本页");
        if (clickable && isLineLabel(name)) credit(score, basis, top, DetailRole.LINE_SWITCH, 25, "文案是线路");
        if (clickable && (col.startsWith("scroll") || col.startsWith("flex")))
            credit(score, basis, top, DetailRole.LINE_SWITCH, 15, "控件型可点");

        // 排序控件：正序/倒序 只改这一页的顺序，不是线路 —— 本体没有「线路」这个维度，
        // 页面上的排序 chip 只属于渲染层。分值压在换线路之上：一个 chip 既是 refreshPage
        // 又叫「正序」，那是排序不是线路（青花瓷、4K影视的线路行都栽在这里）。
        if (!TextUtils.isEmpty(name) && isOrderName(name))
            credit(score, basis, top, DetailRole.SORT, 115, "排序 chip(正序/倒序)");

        // 档位选择：是线路，但点它没有取流地址。
        if (isStateChip(url)) credit(score, basis, top, DetailRole.TIER, 95, "updateItem 改档位");
        if (url.contains("updateItem")) credit(score, basis, top, DetailRole.TIER, 30, "含 updateItem");
        if (!TextUtils.isEmpty(name) && isQualityName(name)) credit(score, basis, top, DetailRole.TIER, 20, "文案是音质/画质档位");
        if (col.startsWith("flex") || col.startsWith("scroll")) credit(score, basis, top, DetailRole.TIER, 10, "控件型");

        // 动作按钮。
        if (isDeadAction(title)) credit(score, basis, top, DetailRole.ACTION, 90, "收藏类动作");
        if (isActionUrl(url)) credit(score, basis, top, DetailRole.ACTION, 80, "动作协议(toast/copy/share/x5)");
        if (isNonContentItem(title, url)) credit(score, basis, top, DetailRole.ACTION, 45, "混在集里的按钮文案");
        if (!TextUtils.isEmpty(name) && isActionName(name)) credit(score, basis, top, DetailRole.ACTION, 35, "动作文案");
        // 脚本正文里只有 toast(…)：点它只弹一句提示（复制车牌、提示下载…），永远拿不到播放地址。
        // 这类条目的地址形态与选集完全一样（#noLoading#@lazyRule=.js:…），只能从脚本语义上认。
        // 判据不能只看「出现过 toast(」：取流脚本普遍是「能取到就返回地址，取不到才 toast 一句」，
        // 例如备用线路那套写成 play() → 命中 http 就加 #isVideo，失败才 toast('解析失败，请换线')。
        // 只按字样排除，会把整条线路的剧集全判成按钮（河豚的两条备用 4K 线就是这么整条丢掉的）。
        if (scriptOnlyToasts(url) && !playingUrl) credit(score, basis, top, DetailRole.ACTION, 90, "脚本只 toast 提示");

        // 图标按钮（icon_2_round 这类）：本体渲染层是图标/圆角按钮，点它是页面动作（作者、评论、复制…），
        // 不承载选集。之前它拿 EPISODE 基线 60 分混进选集，还排在第一位，自动播放就执行它的脚本，
        // 得到 select:// 选择器（或空地址）→ 播放失败；手动点真正的分集/章节才正常。
        // 对冲：图标卡若自带真播放特征（http 直链 / m3u8 / #concat# 分段），那它确实是集，按集算。
        if (col.startsWith("icon")) {
            if (playingUrl) credit(score, basis, top, DetailRole.EPISODE, 110, "适配：图标卡带播放特征仍按集");
            else credit(score, basis, top, DetailRole.CHROME, 100, "本体：图标按钮不是一集");
        }

        if (!TextUtils.isEmpty(pageUrl) && opensAnotherWork(url, pageUrl))
            credit(score, basis, top, DetailRole.OTHER_WORK, 70, "适配：点开是另一部片");
        if (url.contains("#noHistory#")) credit(score, basis, top, DetailRole.OTHER_WORK, 20, "#noHistory#");

        // 排版件的兜底档（硬否决已在前面判过）：地址指向本页的卡、长正文段落。
        if (samePage && !url.contains("@lazyRule=")) credit(score, basis, top, DetailRole.CHROME, 60, "适配：地址就是本页且无脚本");
        if (col.startsWith("text") && !clickable && title.length() > 40)
            credit(score, basis, top, DetailRole.CHROME, 30, "适配：长文本正文");

        // 一集：本体 getChapters 的口径是「点击项所在同 col_type 连续段里的内容项」——
        // 非空地址、不含 ignoreVideo/ignoreMusic、不含 @rule=。前三条已被本体档判据吃掉，
        // 剩下的内容项在这一档得基线分 60；宿主适配的排除（档位/换线路/动作）分都比它高，
        // 所以「控件当集」不会因为它有个 http 地址就翻身。
        credit(score, basis, top, DetailRole.EPISODE, 60, "本体：同 col_type 段内的内容项");
        if (url.startsWith("http://") || url.startsWith("https://")) credit(score, basis, top, DetailRole.EPISODE, 20, "http 地址");
        if (url.contains(".m3u8")) credit(score, basis, top, DetailRole.EPISODE, 15, "m3u8");
        if (url.contains("#concat#")) credit(score, basis, top, DetailRole.EPISODE, 20, "#concat# 分段");
        if (url.contains("$$$") || url.contains("$")) credit(score, basis, top, DetailRole.EPISODE, 15, "$$$ 播放列表");

        // 并列时不能靠 enum 的声明顺序（以前就是 `value > bestScore` + enum 顺序，等于隐形的第二判据）：
        // 同一个分数给到两个角色时，按这张固定优先级表取。
        DetailRole best = DetailRole.EPISODE;
        int bestScore = 0;
        for (DetailRole role : ROLE_TIE_ORDER) {
            int value = score[role.ordinal()];
            if (value > bestScore) {
                bestScore = value;
                best = role;
            }
        }
        judge.role = best;
        judge.score = bestScore;
        judge.why = basis[best.ordinal()] == null ? "-" : basis[best.ordinal()];
        return judge;
    }

    /**
     * 控件型 col：渲染出来是按钮/圆角块/图标，不可能是「正文段落」。
     *
     * <p>「文案长短」只能用来区分正文与标题，用在控件型条目上就会误伤：河豚的当前线路写成
     * {@code Z蓝光 (bytedance)}（17 字），按长度一刀切就当排版件丢了，线路名退化成「线路1」。
     */
    private static boolean isControlCol(String col) {
        if (col == null) return false;
        return col.startsWith("scroll") || col.startsWith("flex")
                || col.startsWith("button") || col.startsWith("icon");
    }

    /** 音质/画质档位文案（听书、影音类的「无损/高品/标准/流畅/高清/超清/蓝光」）。 */
    private static boolean isQualityName(String name) {
        if (TextUtils.isEmpty(name)) return false;
        // 只认「音质」这一类词。高清/超清/蓝光/标清这些是**画质**词，而它们同时是线路名里最常见的词
        // （河豚的 Z蓝光/M蓝光/YK超清/B超高清、辉煌影视的「高清云播」）——按档位判会把整条线路名判成
        // 「一个档位」。画质档位本来有自己的结构判据：updateItem 改样式的状态 chip（isStateChip）、
        // 组名写着音质/画质/清晰度的档位行（qualityTagRow/isQualityGroup），都不依赖这张词表。
        return name.contains("无损") || name.contains("高品") || name.contains("标准") || name.contains("流畅")
                || name.contains("高解析") || name.contains("母带");
    }

    /** 动作类文案：收藏、展开、收起、翻译、简介、搜索、投屏、复制、分享。 */
    private static boolean isActionName(String name) {
        if (TextUtils.isEmpty(name)) return false;
        return name.contains("收藏") || name.contains("展开") || name.contains("收起")
                || name.contains("翻译") || name.contains("简介") || name.contains("搜索")
                || name.contains("投屏") || name.contains("复制") || name.contains("分享")
                || name.contains("原网页");
    }

    private static DetailChips scanChips(List<ArticleList> items) {
        return scanChips(items, null);
    }

    private static DetailChips scanChips(List<ArticleList> items, String pageUrl) {
        return scanChips(items, pageUrl, false);
    }

    private static DetailChips scanChips(List<ArticleList> items, String pageUrl, boolean readPage) {
        DetailChips chips = new DetailChips();
        if (items == null) return chips;
        // 底色能不能当选中态，按「同 col_type 的一段」判，不按整页判。
        // 整页判会被无关的配色污染：一页里十二个集按钮（flex_button）全带 backgroundColor，
        // 整页计数一超就把同页线路选中态一起否掉，线路名于是退回宿主兜底的「线路1」。
        boolean[] runTrust = trustBgByRun(items);
        DetailGroup group = null;
        boolean tagged = false;
        for (int idx = 0; idx < items.size(); idx++) {
            ArticleList item = items.get(idx);
            if (item == null) continue;
            String col = item.getType() == null ? "" : item.getType().trim().toLowerCase();
            if (!isChipColType(col)) continue;
            // 身份由判据中心一次定下：播放主图、排版件、其它作品卡、一集、动作按钮都不是线路 chip。
            // 以前这里是四五条各自写的 skip（pic_*、text/movie_/banner 前缀、@lazyRule…），
            // 和 toLine 那边一套排除各判各的，同一个条目能在一处算线路、在另一处算控件。
            DetailJudge judge = judgeDetail(item, pageUrl, runTrust[idx], readPage);
            if (judge.role == DetailRole.CARRIER || judge.role == DetailRole.CHROME
                    || judge.role == DetailRole.OTHER_WORK || judge.role == DetailRole.EPISODE
                    || judge.role == DetailRole.ACTION) {
                if (SpiderDebug.isEnabled() && judge.score > 0) {
                    SpiderDebug.log(TAG, "detail 不进线路候选 #%s 角色=%s 分=%d 依据=%s",
                            chipName(item.getTitle()), judge.role, judge.score, judge.why);
                }
                continue;
            }
            String url = item.getUrl() == null ? "" : item.getUrl().trim();
            boolean clickable = url.contains("@lazyRule=");
            boolean selected = isChipSelected(item, runTrust[idx]);
            // 这里不再按 col 前缀一刀切。身份已经由判据中心定过：走到这一步的可点条目只剩
            // LINE_SWITCH（换线路/换档位）和 TIER/SORT；正文卡上的动作是 ACTION、其它作品卡是
            // OTHER_WORK、一集是 EPISODE，都已经在前面被挡掉。以前多一条
            // 「可点 + text/movie_/banner ⇒ 一定是正文卡上的动作」，把规则写成文本行的整排换线路
            // chip 一起丢了（FoFo影院），只能再补一个 lineChip 例外——集中化只做了一半。
            // 标记判定一律看剥掉 HTML、还没剥符号的原标题（chipName 会把标记去掉，之后就没得判了）。
            String raw = stripHtml(item.getTitle()).trim();
            String name = chipName(item.getTitle());
            if (judge.role == DetailRole.SORT) {
                // 排序 chip 单独一组：混在线路那一组里，线路条数会多出「正序」一条，
                // 而且它会跟着当成可点线路被点，点完只是改了顺序。
                // 它属于「选集/排序」那一行，当前组已经是排序组就归当前组，不再另开一个无名组。
                DetailGroup sort = (group != null && group.kind == GRP_SORT) ? group : sortGroupOf(chips);
                sort.plain.add(item);
                if (sort.selected.isEmpty() && selected) sort.selected = name;
                continue;
            }
            // 「当前线路」单独成行：『⚡ 最快线路：光速(20)（20 集）』『● 云播资源』这类，
            // 不带点击脚本，却是后面那排换线路 chip 的当前取值。它不是组名，先记进 pendingLine，
            // 等那一组建立时落到 selected。标记清单与 isChipSelected / chipName 共用同一份。
            if (!clickable && isLineLabel(name) && !isPlainLineTag(name)
                    && (startsWithCurrentMark(raw) || !lineBannerName(name).isEmpty())) {
                String banner = lineBannerName(name);
                chips.pendingLine = banner.isEmpty() ? name : banner;
                SpiderDebug.log(TAG, "detail 行 当前线路候选=%s（原文=%s）", chips.pendingLine, name);
                continue;
            }
            if (!clickable) {
                // 不可点条目剩下的身份只有 LINE_NAME（组名 / 当前取值；当前线路横幅已在上面处理掉）。
                // 正文段落（剧情简介、演职人员）在本体是 rich_text 排版件：判据不能是「col 是不是 text」，
                // 而是「既不是装饰线线路标签、也不是规则写的分组标题、文案又长」——这三种之外的长文本
                // 一律不进分组。这样 `高清云播 [全12集]` 这类真组标题不再被当成正文丢掉。
                boolean plainTag = isPlainLineTag(name);
                boolean groupTitleRow = groupTitleOf(item) != null;
                if (!isControlCol(col) && !plainTag && !groupTitleRow && name.length() > 12) {
                    if (SpiderDebug.isEnabled()) {
                        SpiderDebug.log(TAG, "detail 不进线路候选 #%s 角色=CHROME 依据=长文本(正文段落)", name);
                    }
                    continue;
                }
                if (plainTag) {
                    group = newGroup(chips, name, GRP_LINE);
                    tagged = true;
                    continue;
                }
            }
            if (clickable) {
                if (url.startsWith("hiker://home") || url.startsWith("hiker://search")) continue;
                if (TextUtils.isEmpty(name)) continue;
                if (group == null) {
                    group = newGroup(chips, "", GRP_OTHER);
                    tagged = false;
                }
                if (url.contains("refreshPage")) {
                    group.switchers.add(item);
                    chips.hasSwitchers = true;
                } else {
                    group.plain.add(item);
                }
                if (group.selected.isEmpty() && selected) group.selected = name;
                continue;
            }
            // 不可点：要么是这一行的组名（UI.tag），要么是这一行的当前取值（UI.chip 把选中项地址
            // 改写成 hiker://empty，不带脚本）。一行里第一个不可点的是组名，紧跟着的那一个是当前取值。
            // 区分这两者的唯一可靠依据是底色：UI.tag 的 extra 只有 textSize，UI.chip 的选中项才写
            // backgroundColor。所以「这一组已经有候选了，又来了一个带底色的不可点项」＝这一组的当前
            // 取值，不是下一行的组名——把它当组名就新开一个同名组，当前线路也随之丢掉（线路名成「线路1」）。
            if (TextUtils.isEmpty(name)) continue;
            // 组名取规则写的「[全12集] / 共 10 集」前面那段（groupTitleOf），拿不到才用整条文案。
            String tagName = groupTitleOf(item);
            if (TextUtils.isEmpty(tagName)) tagName = name;
            if (group == null) {
                group = newGroup(chips, tagName, groupKind(tagName));
                tagged = true;
                continue;
            }
            boolean groupStarted = !group.selected.isEmpty() || !group.switchers.isEmpty() || !group.plain.isEmpty();
            if (groupStarted && group.selected.isEmpty() && runTrust[idx] && hasSelectionBg(item)) {
                group.selected = name;
                SpiderDebug.log(TAG, "detail 行 tag=%s 当前取值=%s 依据=不可点+底色(本体 UI.chip 选中项)", group.tagName, name);
                continue;
            }
            if ((tagged || groupStarted) && groupStarted) {
                group = newGroup(chips, tagName, groupKind(tagName));
                tagged = true;
                continue;
            }
            if (group.selected.isEmpty()) {
                group.selected = name;
            } else {
                // 这个组已经有取值了，再来一个不可点项只能是下一行的组名。
                group = newGroup(chips, tagName, groupKind(tagName));
                tagged = true;
            }
        }
        // 没有 tag 组名、整排又都是排序词（正序/倒序）的那一行，按排序组处理：
        // 它只能改这一页的顺序，不是线路；不这么认，青花瓷影视的线路名就成了「正序」。
        for (DetailGroup one : chips.groups) {
            if (one.kind == GRP_OTHER && TextUtils.isEmpty(one.tagName) && isOrderGroup(one)) {
                one.kind = GRP_SORT;
                SpiderDebug.log(TAG, "detail 行 tag= 全是排序词，按排序组处理 选项=%d 选中=%s",
                        one.candidates().size(), one.selected);
            }
        }
        pickLineGroup(chips, hasPlayCarrier(items));
        // 规则把当前线路写在组名之前、又比组名先被读过时，pendingLine 到这一刻才用得上：
        // 线路组自己的取值是空的，用它补上，线路名才不会退化成宿主兜底的「线路1」。
        if (chips.lineGroup != null && chips.lineGroup.selected.isEmpty() && !TextUtils.isEmpty(chips.pendingLine)) {
            chips.lineGroup.selected = chips.pendingLine;
            // chips.selected 是 pickLineGroup 那一刻定下来的（那时还是空），
            // 详情页读的是它——只补 lineGroup 的话，线路名照样退化成「线路1」。
            chips.selected = chips.pendingLine;
            SpiderDebug.log(TAG, "detail 当前线路用横幅补齐 selected=%s", chips.pendingLine);
            chips.pendingLine = "";
        }
        // 把读到的控件结构整体记一条（按行记）：线路名/当前线路不对时，先看这里跟海阔页面上显示的差在哪。
        for (DetailGroup one : chips.groups) {
            StringBuilder line = new StringBuilder();
            for (ArticleList item : one.candidates()) {
                line.append('[').append(chipName(item.getTitle())).append(']');
            }
            SpiderDebug.log(TAG, "detail 行 tag=%s kind=%d 选中=%s 选项=%d %s", one.tagName, one.kind,
                    one.selected, one.candidates().size(), line);
        }
        SpiderDebug.log(TAG, "detail 控件结构 行数=%d 线路行=%s 选中=%s 可点=%d",
                chips.groups.size(), chips.lineGroup == null ? "" : chips.lineGroup.tagName,
                chips.selected, chips.clickable.size());
        return chips;
    }

    /** 取（或建）这一页的排序组：没有组名、kind=GRP_SORT，下游只把它当排序功能，不产线路。 */
    private static DetailGroup sortGroupOf(DetailChips chips) {
        for (DetailGroup one : chips.groups) {
            if (one.kind == GRP_SORT && TextUtils.isEmpty(one.tagName)) return one;
        }
        return newGroup(chips, "", GRP_SORT);
    }

    private static DetailGroup newGroup(DetailChips chips, String tag, int kind) {
        DetailGroup group = new DetailGroup();
        group.tagName = tag;
        group.kind = kind;
        chips.groups.add(group);
        // 上一段记下的「当前线路」落到这个新组上：规则把当前线路写在组名之前
        // （FoFo 影院就是『⚡ 最快线路：光速(20)』→ 第N集 →『—— 换线路 ——』→ 🔁 各线路）。
        if (!TextUtils.isEmpty(chips.pendingLine)) {
            group.selected = chips.pendingLine;
            chips.pendingLine = "";
        }
        return group;
    }

    /**
     * 挑出用来产线路的那一组：组名写着「线路/源」的优先；没有就退回选项最多的那一组。
     *
     * <p>退回时不能再把别的行并进来（那是上一版的错）：选集/排序行只改顺序，不能当线路枚举。
     */
    private static void pickLineGroup(DetailChips chips, boolean hasCarrier) {
        DetailGroup best = null;
        // ① 组名写着线路/源的，就是线路行。
        for (DetailGroup group : chips.groups) {
            if (group.kind == GRP_LINE && (!group.candidates().isEmpty() || !group.selected.isEmpty())) {
                best = group;
                break;
            }
        }
        // ② 区间行（1-50 / 51-100…）也是线路：长篇听书、评书这类规则把整本书切成若干段，
        //    每一段就是一条线路，选中哪段就播哪 50 集。不能因为组名叫「选集」就当排序丢掉。
        if (best == null) {
            best = rangeGroup(chips);
            chips.rangeLine = best != null;
        }
        // ③ 剩下的非排序行里挑选项最多的（「类型/年份」这类筛选行本来就不该进详情，走到这里只是兜底）。
        if (best == null) {
            for (DetailGroup group : chips.groups) {
                // 排序行（正序/倒序/最新）只改顺序，不产线路。
                if (group.kind == GRP_SORT) continue;
                // 这一页已经有播放主图、而这一组又是「点了不重绘本页」的普通 chip 时，它不是线路行：
                // 详情页尾部的片商/演员/标签/推荐卡这类跳转都会落进这种组（Best 的「片商 : E-BODY」
                // 就这样成了一条线路，点进去是另一张页面）。本体没有「线路」这个维度，这种卡片
                // 也不换页内线路，所以只认带 refreshPage 的换线路行；页面没有播放主图时才走这个兜底。
                if (hasCarrier && group.switchers.isEmpty()) continue;
                int size = group.candidates().size() + (group.selected.isEmpty() ? 0 : 1);
                if (size == 0) continue;
                if (best == null || size > best.candidates().size() + (best.selected.isEmpty() ? 0 : 1)) best = group;
            }
        }
        chips.lineGroup = best;
        if (best == null) {
            // 整页只剩排序行：这一页没有「线路」这个维度，线路名就交给宿主用默认名（线路1）。
            // 以前借用排序行的当前取值（正序/倒序）当线路名，用户看到的是「线路 正序」——
            // 排序不是线路，名字也不该从它那儿来。
            for (DetailGroup group : chips.groups) {
                if (group.kind == GRP_SORT && !group.selected.isEmpty()) {
                    SpiderDebug.log(TAG, "detail 本页只有排序行，线路名用默认（排序取值=%s 不作线路名）",
                            group.selected);
                    break;
                }
            }
            return;
        }
        chips.tagName = best.tagName;
        chips.selected = best.selected;
        int kind = best.kind == GRP_SORT ? GRP_LINE : best.kind;
        for (ArticleList item : best.candidates()) {
            chips.clickable.add(item);
            chips.kinds.put(item, kind);
        }
    }

    /** 找选项里带区间（1-50、101-150）的那一行：区间行每条选项本身就是一条线路。 */
    private static DetailGroup rangeGroup(DetailChips chips) {
        DetailGroup best = null;
        int bestCount = 0;
        for (DetailGroup group : chips.groups) {
            int ranges = 0;
            for (ArticleList item : group.candidates()) {
                if (RANGE_CHIP.matcher(chipName(item.getTitle())).matches()) ranges++;
            }
            if (ranges == 0) continue;
            if (ranges > bestCount) {
                bestCount = ranges;
                best = group;
            }
        }
        return best;
    }

    /**
     * 视图侧队列用：这一页区间行（1-50 / 51-100…）的当前段落名；不是区间页返回空串。
     *
     * <p>长篇听书/评书把整本书切成若干段，每段是一行 chip。视图里点一集播放时，
     * 这一集属于哪一段就是播放页该显示的线路名；取不到就退回「线路1」，用户看到的线路
     * 与页面上的分段对不上（以前就是这样）。
     */
    public static String rangeSegmentName(List<ArticleList> items) {
        DetailChips chips = scanChips(items);
        return chips.rangeLine && !TextUtils.isEmpty(chips.selected) ? chips.selected : "";
    }

    /** 哪些 col_type 会被海阔画成 chip（可点小方块）。 */
    private static boolean isChipColType(String col) {
        if (TextUtils.isEmpty(col)) return false;
        return col.startsWith("scroll_button") || col.startsWith("flex_button") || col.startsWith("text");
    }

    /**
     * 详情页的「播放主图」：{@code pic_*}（大图/海报）且地址上挂着取流脚本。
     *
     * <p>判据只认 pic_*：movie_* 是海报墙/列表的卡片类型，详情页尾部的相关推荐就是它
     * （带 {@code #noHistory#@rule=}），当成播放主图会让选集塞进十几条别的片子。
     */
    static boolean isPlayCarrier(ArticleList item) {
        if (item == null) return false;
        String t = item.getType() == null ? "" : item.getType().trim();
        String u = item.getUrl() == null ? "" : item.getUrl();
        if (!t.startsWith("pic_")) return false;
        return u.contains("@lazyRule=") || u.contains("@rule=");
    }

    /** 这一页有没有播放主图（详情页点它取流的那张卡）。 */
    private static boolean hasPlayCarrier(List<ArticleList> items) {
        if (items == null) return false;
        for (ArticleList item : items) {
            if (isPlayCarrier(item)) return true;
        }
        return false;
    }

    /**
     * 排序词表：正序/倒序/升序/降序这类「只改顺序」的取值。
     *
     * <p>青花瓷影视的详情页把「播放列表」下面这排写成 {@code scroll_button}，没有 tag 组名，
     * 整排只有一个选中项「正序」。以前没有 tag 就按 OTHER 兜底产线路，于是线路名落成了「正序」，
     * 用户看到的就是「线路 正序」——它其实是排序控件，不是线路。
     */
    private static final java.util.Set<String> ORDER_NAMES = new java.util.HashSet<>(java.util.Arrays.asList(
            "正序", "倒序", "正叙", "倒叙", "順序", "顺序", "逆序", "升序", "降序", "倒序排列", "正序排列"));

    private static boolean isOrderName(String name) {
        if (TextUtils.isEmpty(name)) return false;
        return ORDER_NAMES.contains(name.replace(" ", "").trim());
    }

    /** 这一条 chip 的文案是不是排序词（正序/倒序…）：排序不是线路，不进线路候选。 */
    private static boolean isOrderChip(ArticleList item) {
        return item != null && isOrderName(chipName(item.getTitle()));
    }

    /**
     * 这一组是不是纯排序组：组内候选（和当前取值）全是排序词。
     *
     * <p>只在「没有 tag 组名」时用：tag 自己写着「线路/源」的，即使用了个怪名字也按线路算。
     */
    private static boolean isOrderGroup(DetailGroup group) {
        if (group == null) return false;
        if (!TextUtils.isEmpty(group.selected) && !isOrderName(group.selected)) return false;
        java.util.List<ArticleList> candidates = group.candidates();
        if (candidates.isEmpty()) return !TextUtils.isEmpty(group.selected);
        for (ArticleList item : candidates) {
            if (!isOrderName(chipName(item.getTitle()))) return false;
        }
        return true;
    }

    /**
     * 规则贴在标题上的「状态标记」——<b>全宿主唯一一份清单</b>，判定与剥离都只读它。
     *
     * <p>每项两位：{@code 符号, 是否表示「当前选中」}。引号是 {@code UI.chip}/{@code UI.tag} 的选中标记；
     * {@code ✓ ✔} 是规则自己写的当前项（麦田影院 {@code ✓ NB源}）；{@code ●} 是南瓜影视那种「当前线路圆点」；
     * {@code ⚡} 是 FoFo 影院的「⚡ 最快线路：光速(20)」。{@code ○ • · ▶ ►} 只出现规则的未选中/装饰用法，
     * 所以只剥不判选中；{@code ” ’} 是引号成对写法的后半，只剥不判。
     *
     * <p>以前这里是 {@code CURRENT_MARK_PREFIXES}（判选中用，6 个符号）＋ {@link #chipName} 里另一条正则
     * （剥离用，另一套符号），两份清单各自维护：● ○ • · ▶ ► 剥了却不判、✓ ✔ 判了但只在行首剥、
     * 调用方走 {@link #cleanTitle} 时一个都不剥。结果同一个「●」在不同入口里有三种表现，
     * 用户看到的就是「圆圈小点、对勾还在名字里」。现在只有这一张表，
     * {@link #isChipSelected}（判状态）、{@link #cleanTitle}／{@link #chipName}（剥名字）共用它。
     */
    private static final String[][] TITLE_MARKS = {
            {"“", "1"}, {"‘", "1"},
            {"”", "0"}, {"’", "0"},
            {"✓", "1"}, {"✔", "1"},
            {"●", "1"}, {"⚡", "1"},
            {"○", "0"}, {"•", "0"}, {"·", "0"},
            {"🔁", "0"}, {"🔀", "0"},
            {"▶", "0"}, {"►", "0"},
    };

    /** 标题是否以「表示当前选中」的标记开头（传入的必须是剥掉 HTML、还没剥符号的原文）。 */
    private static boolean startsWithCurrentMark(String title) {
        if (TextUtils.isEmpty(title)) return false;
        String t = title.trim();
        for (String[] mark : TITLE_MARKS) {
            if (!"1".equals(mark[1])) continue;
            if (t.startsWith(mark[0])) return true;
        }
        return false;
    }

    /**
     * 把标题两端的状态标记全部剥掉（循环剥，成对引号、标记叠标记都能剥干净）。
     *
     * <p>只剥两端、不动正文中间，所以「A·B」这类正常间隔号不受影响。
     */
    private static String stripTitleMarks(String text) {
        if (TextUtils.isEmpty(text)) return "";
        String s = text;
        boolean changed = true;
        while (changed) {
            changed = false;
            for (String[] mark : TITLE_MARKS) {
                String sym = mark[0];
                if (s.startsWith(sym)) {
                    s = s.substring(sym.length());
                    changed = true;
                }
                if (s.endsWith(sym)) {
                    s = s.substring(0, s.length() - sym.length());
                    changed = true;
                }
            }
            String t = s.trim();
            if (!t.equals(s)) {
                s = t;
                changed = true;
            }
        }
        return s;
    }

    /** 文案是不是「线路/源」这类选线语义（用来把单独一行的当前线路和组名、正文分开）。 */
    private static boolean isLineLabel(String name) {
        if (TextUtils.isEmpty(name)) return false;
        String t = name.replace(" ", "");
        return t.contains("线路") || t.contains("線路") || t.contains("源");
    }

    /**
     * 「当前线路」横幅 → 线路名：『⚡ 最快线路：光速(24)（点即播）』取「光速(24)」。
     *
     * <p>规则把当前线路写成一句话横幅（前缀「最快线路：」、后缀「（点即播）」），
     * 整句直接当线路名，选集标题栏上就是一句广告词。只认「：」前带线路/源的横幅；
     * 不是横幅返回空串，交回原来的判定。
     */
    private static String lineBannerName(String name) {
        if (TextUtils.isEmpty(name)) return "";
        int colon = name.indexOf('：');
        if (colon < 0) colon = name.indexOf(':');
        if (colon <= 0) return "";
        String head = name.substring(0, colon).replace(" ", "");
        if (!head.contains("线路") && !head.contains("線路") && !head.contains("源")) return "";
        String rest = name.substring(colon + 1).trim();
        int cut = rest.indexOf('（');
        if (cut < 0) cut = rest.indexOf('(');
        if (cut > 0) rest = rest.substring(0, cut).trim();
        return rest;
    }

    /**
     * 纯文本写法的线路组名：『—— 换线路 ——』『--- 线路 ---』这类去掉装饰线后只剩「线路」的短标签。
     *
     * <p>限长是因为正文段落（剧情简介、演职人员）里也会出现「线路」两个字，长句不能当组名。
     */
    private static boolean isPlainLineTag(String name) {
        if (TextUtils.isEmpty(name)) return false;
        String t = name.replaceAll("^[—\\-－~·\\s]+", "").replaceAll("[—\\-－~·\\s]+$", "");
        if (t.length() > 8) return false;
        return t.contains("线路") || t.contains("線路");
    }

    /** 分组的含义只看 tag 文案：线路组、选集/排序组，其余归 OTHER 交给去重判定。 */
    private static int groupKind(String tag) {
        if (TextUtils.isEmpty(tag)) return GRP_OTHER;
        String t = tag.replace(" ", "");
        if (t.contains("线路") || t.contains("線路") || t.contains("源")) return GRP_LINE;
        if (t.contains("选集") || t.contains("選集") || t.contains("排序") || t.contains("集数") || t.contains("顺序"))
            return GRP_SORT;
        return GRP_OTHER;
    }

    /**
     * 这个 chip 是不是当前选中项。
     *
     * <p>两条路：{@code UI.chip} 推出来的带 {@code extra.backgroundColor}；规则直接手写 layout 的
     * 没有 extra，靠标题前缀表态 ——{@code ““””名称} 和 {@code ‘‘名称’’} 都是规则在说「我是选中项」
     * （Av大聚合的站点行用前者、分类行用后者，「岛」的 dynamicClass 封装全都用前者）。
     * 只认 backgroundColor 时，这些规则的选中项一律认不出来：分类栏靠「第一行」侥幸对上，
     * 动态分类那些子类行则完全进不了筛选。
     */
    private static boolean isChipSelected(ArticleList item) {
        return isChipSelected(item, true);
    }

    /**
     * @param trustBg 是否相信 {@code extra.backgroundColor} 就是「选中」。
     *                海阔的 {@code UI.chip} 只用它标选中项，但规则自己手写 layout 时经常拿它上随机底色
     *                （麦田影院 42 个按钮全带随机 backgroundColor），那样每个都算选中，最后一条兜底按钮
     *                就成了「当前线路」。同组带底色的一多，就说明这批颜色是配色，不是选中态。
     */
    private static boolean isChipSelected(ArticleList item, boolean trustBg) {
        if (item == null) return false;
        if (trustBg) {
            String extra = item.getExtra();
            if (extra != null && extra.length() > 0 && extra.contains("backgroundColor")) return true;
        }
        String title = item.getTitle();
        if (TextUtils.isEmpty(title)) return false;
        // 标记清单见 TITLE_MARKS（全宿主唯一一份）：引号（UI.chip/UI.tag 的选中）、✓/✔（麦田影院 ✓ NB源）、
        // ●（南瓜影视 `(i === line ? '● ' + 名字 : 名字)`，它给每个 chip 都上随机底色 → trustBg 被关掉，
        // 只剩标题能判选中）、⚡（FoFo 影院『⚡ 最快线路：光速(20)』）。
        return startsWithCurrentMark(stripHtml(title).trim());
    }

    /** 展示名：与 {@link #cleanTitle} 同一套剥离（判定与剥离读同一份 {@link #TITLE_MARKS}）。 */
    private static String chipName(String title) {
        return cleanTitle(title);
    }

    /**
     * 规则自带的「收藏」按钮（♡ 收藏 / 加入收藏 / ♥ 已收藏）。
     *
     * <p>这类按钮是脚本用 {@code UI.button} 推出来的，和线路 chip 同一个 col_type、同样带
     * {@code @lazyRule=}，只能靠文案认。宿主不该渲染它（App 自己的详情页有收藏），
     * 更不该在枚举筛选/线路时顺手点它——点一次就把用户的收藏状态凭空翻一次，这是改用户数据。
     */
    static boolean isDeadAction(String title) {
        String name = chipName(title);
        if (TextUtils.isEmpty(name)) return false;
        name = name.replaceAll("[^\\u4e00-\\u9fa5]", "");
        // 「打开原网页」也是脚本推出来的跳转按钮：地址是站点自己的 http 页面，
        // 既不是一集也不是一条线路，收进选集就会凭空多出一集点不动的「打开原网页」。
        if (name.contains("打开原网页") || name.contains("原网页")) return true;
        return name.matches("^(加入|取消|已)?收藏$");
    }

    /**
     * 两条线路是不是同一批剧集。
     *
     * <p>按「地址集合」比，不比顺序：海阔的选集排序（正序/倒序）也是同一批 {@code scroll_button} chip，
     * 点一下只是把同一批剧集按另一种顺序重排。用序列比会把倒序当成一条新线路，
     * 用集合比则自然判定为同一批——这就是识别排序控件的依据，不需要维护「正序/倒序」这种字样表。
     */
    private boolean sameEpisodes(List<PlayListParser.Line> lines, PlayListParser.Line candidate) {
        if (candidate == null || candidate.episodes.isEmpty()) return true;
        java.util.Set<String> candidateSet = episodeUrls(candidate);
        for (PlayListParser.Line line : lines) {
            if (episodeUrls(line).equals(candidateSet)) return true;
        }
        return false;
    }

    private java.util.Set<String> episodeUrls(PlayListParser.Line line) {
        java.util.Set<String> urls = new java.util.TreeSet<>();
        for (PlayListParser.Episode episode : line.episodes) urls.add(episode.url == null ? "" : episode.url);
        return urls;
    }

    /** 列表条目 → 一条线路；条目 url 里如果再带播放列表文本（含 $ / 换行 / $$$），继续展开成多集。 */
    static PlayListParser.Line toLine(String lineName, List<ArticleList> items) {
        return toLine(lineName, items, null);
    }

    /**
     * @param pageUrl 当前详情页地址；传了它才能把「这张页子自己的封面大卡」认出来。
     *                麦田影院的详情第一位就是 movie_1 大卡（url 指回本页），以前它被当成一集，
     *                选集里于是多出一条「庆余年第二季」。
     */
    static PlayListParser.Line toLine(String lineName, List<ArticleList> items, String pageUrl) {
        return toLine(lineName, items, pageUrl, false);
    }

    /**
     * @param toggleIsChrome 这一页已经认出了「点了重绘本页」的切换类 chip（换线路/换分类）。
     *                       此时这类 chip 是排版件，不能当一集：麦田影院的 5 个线路按钮
     *                       和 40 个剧集按钮同是 flex_button + @lazyRule，不按下这个判据，
     *                       选集里会先冒出 NB源/XG源/YZ源/FF源/LZ源 这 5 个点不动的「集」。
     */
    static PlayListParser.Line toLine(String lineName, List<ArticleList> items, String pageUrl,
                                       boolean toggleIsChrome) {
        return toLine(lineName, items, pageUrl, toggleIsChrome, false);
    }

    /**
     * @param preferCarriers 详情页用 true：这一页存在「带脚本的封面/海报条目」时，选集只保留它们。
     */
    static PlayListParser.Line toLine(String lineName, List<ArticleList> items, String pageUrl,
                                       boolean toggleIsChrome, boolean preferCarriers) {
        return toLine(lineName, items, pageUrl, toggleIsChrome, preferCarriers, null);
    }

    /**
     * @param episodeFallback 选集条目没有标题时用的兜底名（详情页的主图条目通常不写 title，
     *                        本体那边这一集的标题就是「资源名 + 空标题」，宿主用影片名补一位，
     *                        否则选集里是一个没有文字的空白按钮）。
     */
    static PlayListParser.Line toLine(String lineName, List<ArticleList> items, String pageUrl,
                                       boolean toggleIsChrome, boolean preferCarriers, String episodeFallback) {
        return toLine(lineName, items, pageUrl, toggleIsChrome, preferCarriers, episodeFallback, false);
    }

    /**
     * @param readPage 这一页是阅读类规则的详情页：{@code 章节地址#@rule=…} 的条目就是这一章的正文（算一集），
     *                 见 {@link #readChapterRow}。视频详情页始终传 false。
     */
    static PlayListParser.Line toLine(String lineName, List<ArticleList> items, String pageUrl,
                                       boolean toggleIsChrome, boolean preferCarriers, String episodeFallback,
                                       boolean readPage) {
        if (items == null || items.isEmpty()) return null;
        // 详情页里「带脚本的封面/海报条目」（col_type pic_*）就是这一部片的播放主图：
        // 本体点它取流，同一页的文本行、按钮行都是页面控件。既然主图在，选集就只保留主图，
        // 否则那些「点一下只是 updateItem 再返回 hiker://empty」的文本行会被当成第 1 集，
        // 播放地址解析出来是 hiker://empty（日志：player 取到的不是 http(s) 地址）。
        //
        // 只认 pic_*，不再认 movie_*：movie_* 是「列表/海报墙」的卡片类型，规则在详情页尾部
        // 推相关推荐（Best 就是 movie_2 + #noHistory#@rule= 的推荐卡），把它们当播放主图会让
        // 选集塞进十几条别的片（日志：13 条「播放主图」，其中 12 条是推荐）。本体
        // ArticleListFragment.getChapters 也只在「点中的那一张卡」所在的那一段同类条目里选集，
        // 推荐卡（带 @rule=）一律排除。
        List<ArticleList> carriers = new ArrayList<>();
        if (preferCarriers) for (ArticleList one : items) {
            if (isPlayCarrier(one)) carriers.add(one);
        }
        if (carriers.size() > 1) {
            // 本体 getChapters 是按「点击项所在的同 col_type 连续段」取选集的：
            // 一页里有好几种 col_type 的播放卡时，只取锚点（第一条主图）那一种，
            // 否则段边界就被跨 col_type 的卡抹掉了（推荐位、横幅卡混进来）。
            String anchorCol = carriers.get(0).getType();
            List<ArticleList> sameCol = new ArrayList<>();
            for (ArticleList one : carriers) {
                if (anchorCol == null || anchorCol.equals(one.getType())) sameCol.add(one);
            }
            carriers = sameCol;
        }
        List<ArticleList> source = carriers.isEmpty() ? items : carriers;
        if (!carriers.isEmpty() && carriers.size() != items.size()) {
            SpiderDebug.log(TAG, "toLine 详情页有 %d 条播放主图，选集只取主图（原条目 %d）",
                    carriers.size(), items.size());
        }
        List<PlayListParser.Episode> episodes = new ArrayList<>();
        List<PlayListParser.Episode> toastEpisodes = new ArrayList<>();
        int skipped = 0;
        int otherWork = 0;
        for (ArticleList item : source) {
            if (item == null) continue;
            String title = stripHtml(item.getTitle());
            String itemUrl = item.getUrl() == null ? "" : item.getUrl().trim();
            // 选集只收两个角色：本体给的「点击项」（CARRIER）和同段内容项（EPISODE）。
            // 线路名/换线路/档位/动作/其它作品/排版件一条都进不来 —— 以前这里是七八条独立排除，
            // 现在身份只由 judgeDetail 判一次，排除集天然和线路侧一致（不会这边算线路、那边算集）。
            DetailJudge judge = judgeDetail(item, pageUrl, true, readPage);
            if (judge.role != DetailRole.EPISODE && judge.role != DetailRole.CARRIER) {
                if (itemUrl.startsWith("toast://") && !TextUtils.isEmpty(title)) {
                    // 规则没片源时 push 一条 toast 当「线路」，海阔里那条线路是看得见的，先记着。
                    toastEpisodes.add(PlayListParser.newEpisode(title, itemUrl));
                }
                if (!TextUtils.isEmpty(title)) skipped++;
                continue;
            }
            if (isSamePage(itemUrl, pageUrl)) {
                // 详情页自己的封面卡：地址就是这张页子，它不是一集。
                // 例外：这一页地址后面挂着 @lazyRule 时，它就是「播放主图」——本体详情页点封面触发取流，
                // 脚本挂在封面条目上（BestJav 的 pic_1_full 就是这样：url=$(页面地址).lazyRule(取 m3u8)）。
                // 按「同页即封面卡」一刀切会让整页一条可播的集都没有，播放时抓到的是别的按钮地址。
                if (!itemUrl.contains("@lazyRule=")) {
                    if (!TextUtils.isEmpty(title)) skipped++;
                    continue;
                }
            }
            if (opensAnotherWork(itemUrl, pageUrl)) {
                // 相关推荐 / 热播 / 同类作品卡：点它去的是另一个作品的详情页，不是这一页的一集。
                otherWork++;
                continue;
            }
            if (isStateChip(itemUrl)) {
                // 「当前音质：无损/高品/标准/流畅」这类档位选择 chip：只 putMyVar 写档位、updateItem
                // 改自己底色，最后 return hiker://empty，根本没有取流地址。以前它们和剧集同一种
                // col_type（scroll_button/flex_button），toLine 不认，就整排混进选集：
                // 播放页多出 4 个假集，点它执行一遍档位脚本拿 hiker://empty → 「播放地址加载失败」。
                if (!TextUtils.isEmpty(title)) skipped++;
                continue;
            }
            if (isDetailChrome(item.getType(), itemUrl)) {
                // 封面卡、说明富文本、收藏/线路/排序这类按钮：海阔详情页的排版件，不是一集。
                // 它们和剧集挤在同一个 items 里，只按「地址像不像播放地址」筛不掉（收藏就是 hiker://empty + 脚本）。
                if (!TextUtils.isEmpty(title)) skipped++;
                continue;
            }
            if (isNonContentItem(title, itemUrl)) {
                // 详情页常把「—— 换线路 ——」「🔁 金鹰(1)」这类按钮和剧集混在一个列表里，
                // 它们不是可播的一集，进播放列表会变成截图里那种假剧集。
                if (!TextUtils.isEmpty(title)) skipped++;
                continue;
            }
            if (isDeadAction(title)) {
                // 规则自带的「收藏」按钮和选集同一个 col_type（flex_button），只能靠文案认。
                if (!TextUtils.isEmpty(title)) skipped++;
                continue;
            }
            if (toggleIsChrome && isToggleChip(itemUrl)) {
                // 点它只是 putMyVar + refreshPage，把这一页换成另一条线路/另一个分类，不产生播放地址。
                if (!TextUtils.isEmpty(title)) skipped++;
                continue;
            }
            if (isActionUrl(itemUrl)) {
                // toast:// / copy:// / share:// / x5:// 这些是动作，点一下只提示或开网页，
                // 列表里走动作卡没问题，但绝不能当成一集塞进播放列表。
                // 唯一的例外是 toast 占位：规则没片源时会 push 一条 {@code toast://暂无播放线路} 当「线路」，
                // 海阔详情页上这条线路是看得见的（点了才提示）。先收着，等确认整条线路没有真剧集时再保留它，
                // 这样线路表不会凭空少一条，正常线路也不会混进假集。
                if (itemUrl.startsWith("toast://") && !TextUtils.isEmpty(title)) {
                    toastEpisodes.add(PlayListParser.newEpisode(title, itemUrl));
                }
                if (!TextUtils.isEmpty(title)) skipped++;
                continue;
            }
            // 带 @lazyRule= / @rule= 的地址是「一条地址 + 一段脚本」，脚本正文里本来就满是 $
            // （$.require(...)），绝不能拿去按播放列表拆——4K影视 的一集就是这么被切成 7 条的。
            boolean singleScriptUrl = itemUrl.contains("@lazyRule=") || itemUrl.contains("@rule=");
            if (!singleScriptUrl && (itemUrl.contains("$") || itemUrl.contains("\n") || itemUrl.contains("$$$")
                    || itemUrl.trim().startsWith("{"))) {
                List<PlayListParser.Episode> parsed = PlayListParser.episodesOf(itemUrl);
                if (!parsed.isEmpty()) {
                    episodes.addAll(parsed);
                    continue;
                }
            }
            // video:// 的自定义嗅探规则放在条目 extra 里，播放时就拿不到条目了，按 url 记一份。
            if (itemUrl.startsWith("video://") && !TextUtils.isEmpty(item.getExtra())) {
                if (VIDEO_EXTRA.size() > 200) VIDEO_EXTRA.clear();
                VIDEO_EXTRA.put(itemUrl, item.getExtra());
            }
            // 手册 #concat#：一条地址里用 #concat# 连多个分段视频，海阔播放器顺序连播。
            // 宿主没有「一个条目里放多段」的播放入口，就在详情阶段把它摊成同一线路下的多集：
            // 选集显示「01-1 / 01-2」，第一段播完自动下一集，效果等于连播。
            if (!singleScriptUrl && itemUrl.contains("#concat#")) {
                String[] parts = itemUrl.split("#concat#");
                int total = parts.length;
                int kept = 0;
                for (int pi = 0; pi < total; pi++) {
                    String seg = parts[pi].trim();
                    if (TextUtils.isEmpty(seg)) continue;
                    String segName = total > 1 ? episodeName(title, episodeFallback) + "-" + (pi + 1)
                            : episodeName(title, episodeFallback);
                    episodes.add(PlayListParser.newEpisode(segName, seg));
                    kept++;
                }
                if (kept > 1) {
                    SpiderDebug.log(TAG, "toLine 剧集「%s」含 #concat# 分段 %d 段，摊成同线路多集", title, kept);
                    continue;
                }
            }
            episodes.add(PlayListParser.newEpisode(episodeName(title, episodeFallback), itemUrl));
        }
        if (episodes.isEmpty()) {
            if (!toastEpisodes.isEmpty()) {
                // 整条线路只有 toast 占位：海阔里这条线路确实存在（页面上是一条可点的线路，
                // 点下去才提示「暂无片源」），照着保留，别让线路表比海阔少一条。
                SpiderDebug.log(TAG, "toLine 线路「%s」没有真剧集，保留 %d 条 toast 占位", lineName, toastEpisodes.size());
                return PlayListParser.newLine(TextUtils.isEmpty(lineName) ? DEFAULT_LINE : lineName, toastEpisodes);
            }
            if (skipped > 0) SpiderDebug.log(TAG, "toLine 线路「%s」全是按钮/文本，丢弃 %d 条", lineName, skipped);
            return null;
        }
        if (skipped > 0 || otherWork > 0) {
            SpiderDebug.log(TAG, "toLine 线路「%s」丢弃排版件 %d 条、其它作品卡 %d 条，留剧集 %d 条",
                    lineName, skipped, otherWork, episodes.size());
        }
        return PlayListParser.newLine(TextUtils.isEmpty(lineName) ? DEFAULT_LINE : lineName, episodes);
    }

    /** 选集名：条目自带 title 优先，没有再落到兜底名（详情页主图条目一般没有 title）。 */
    private static String episodeName(String title, String fallback) {
        if (!TextUtils.isEmpty(title)) return title;
        return TextUtils.isEmpty(fallback) ? "" : fallback;
    }

    private List<String> lineNames(List<PlayListParser.Line> lines) {
        List<String> names = new ArrayList<>();
        for (PlayListParser.Line line : lines) names.add(line.name);
        return names;
    }

    private String playUrl(List<PlayListParser.Line> lines) {
        List<String> blocks = new ArrayList<>();
        for (PlayListParser.Line line : lines) {
            List<String> rows = new ArrayList<>();
            for (PlayListParser.Episode episode : line.episodes) {
                rows.add(playListName(episode.name) + "$" + playListUrl(episode.url));
            }
            blocks.add(TextUtils.join("#", rows));
        }
        return TextUtils.join("$$$", blocks);
    }

    /**
     * 条目地址 → 真正要抓的「页面地址」。
     *
     * <p>海阔的条目地址可以是一段宿主指令加脚本：{@code 页面#noHistory##immersiveTheme#@lazyRule=.js:(…)}。
     * 其中 {@code #…#} 是宿主标记、{@code @rule=}/{@code @lazyRule=} 之后是脚本。抓详情页时这两段都不能带上，
     * 否则 fetch 到的是一张残页（岛的选集条目就是这样：整串抓回 14738 字节，规则按整页解析，
     * 一部只有 1 集的片子解析出几十条「剧集」）。
     *
     * <p>没有这两个指令时原样返回——地址里带 {@code #} 的 SPA 路由不能被误伤。
     */
    private static String detailPageUrl(String url) {
        if (TextUtils.isEmpty(url)) return "";
        int cut = -1;
        int lazy = url.indexOf("@lazyRule=");
        int rule = url.indexOf("@rule=");
        if (lazy >= 0) cut = lazy;
        if (rule >= 0 && (cut < 0 || rule < cut)) cut = rule;
        if (cut < 0) return url;
        String page = url.substring(0, cut);
        int hash = page.indexOf('#');
        if (hash > 0) page = page.substring(0, hash);
        return TextUtils.isEmpty(page) ? url : page;
    }

    /**
     * 剧集地址进 {@code vod_play_url} 前先裹一层：地址里带 {@code $} 或 {@code #} 就换成
     * {@code hiker://raw?<base64>}。宿主按 {@code $}/{@code #} 切播放列表，裸地址会被切碎
     * （4K影视 的集地址是 {@code #noLoading#@lazyRule=.js:(...)}，一条被切成 7 条）。
     * 不带这两个字符的地址原样保留，别让普通地址也变成一串 base64。
     *
     * <p>公开成 static 是为了让海阔视图在交给播放页时算出「同一个」值：播放页定位这一集
     * 比的是 {@code episode.getUrl()}，也就是这里包过之后的结果，视图递原始地址会定位不上。
     */
    /**
     * 地址去掉「脚本后缀 / 页面标签」之后的页面身份。
     *
     * <p>{@code …/voddetail/171139.html@rule=js:(function () { … })()} 与 {@code …/voddetail/171139.html}
     * 是同一页，{@code …/xx.html#immersiveTheme#} 也是同一页。判断「这条条目是不是本页自己」
     * 只能比这个形态，比原串永远不等（脚本和后缀一改就变）。
     */
    public static String urlWithoutScript(String url) {
        if (TextUtils.isEmpty(url)) return "";
        String out = url.trim();
        int at = out.indexOf("@lazyRule=");
        if (at < 0) at = out.indexOf("@rule=");
        if (at > 0) out = out.substring(0, at);
        int hash = out.indexOf('#');
        if (hash > 0) out = out.substring(0, hash);
        return out.trim();
    }

    /**
     * 这条地址看起来是不是一个「网页」而不是媒体流。
     *
     * <p>只认路径部分的扩展名（{@code .html/.htm/.shtml/.php/.asp/.aspx/.jsp}），不碰查询串：
     * 规则里 {@code …/api.php?m3u8=xxx} 这类播放接口是带 {@code .php} 的真取流地址，
     * 一刀切会把它当网页丢去嗅探。判的是「路径末段」有没有这些扩展名。
     */
    public static boolean isPageLikeUrl(String url) {
        if (TextUtils.isEmpty(url)) return false;
        String path = url.trim();
        int q = path.indexOf('?');
        if (q > 0) path = path.substring(0, q);
        int h = path.indexOf('#');
        if (h > 0) path = path.substring(0, h);
        String lower = path.toLowerCase();
        int slash = lower.lastIndexOf('/');
        String tail = slash >= 0 ? lower.substring(slash + 1) : lower;
        return tail.endsWith(".html") || tail.endsWith(".htm") || tail.endsWith(".shtml");
    }

    public static String playListUrl(String url) {
        String u = url == null ? "" : url;
        if (TextUtils.isEmpty(u)) return "";
        if (u.indexOf('$') < 0 && u.indexOf('#') < 0) return u;
        return RAW_ID + android.util.Base64.encodeToString(u.getBytes(java.nio.charset.StandardCharsets.UTF_8),
                android.util.Base64.NO_WRAP | android.util.Base64.URL_SAFE | android.util.Base64.NO_PADDING);
    }

    /** 解回 {@link #playListUrl} 裹过的原地址；解不开就当空串（宁可报错，也不把一坨 base64 丢给播放器）。 */
    private String rawUrlOf(String url) {
        try {
            String body = url.substring(RAW_ID.length());
            return new String(android.util.Base64.decode(body,
                    android.util.Base64.NO_WRAP | android.util.Base64.URL_SAFE | android.util.Base64.NO_PADDING),
                    java.nio.charset.StandardCharsets.UTF_8);
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "原地址解码失败 len=%d", url.length());
            return "";
        }
    }

    /** 剧集名同样不能带分隔符：播放列表里名和地址是同一个字符串里的两段。 */
    private String playListName(String name) {
        String n = name == null ? "" : name.replace('$', ' ').replace('#', ' ').trim();
        return TextUtils.isEmpty(n) ? "正片" : n;
    }

    /**
     * 图片地址尾部可能挂着 hiker 的请求头后缀：{@code …/a.jpg@Referer=}、{@code …/a.jpg@Referer=http://x/}、
     * {@code …/a.jpg@User-Agent=…}。
     *
     * <p>这是规则 {@code parseRule} 里 {@code ref: '@Referer='} 的产物，海阔取图时会剥掉它再按值补 Referer
     * （{@code GlideUtil.getGlideUrl}）。
     * 宿主不剥就等于拿 {@code a.jpg@Referer=} 这么一个不存在的路径去请求，封面必然空白（岛这个站点就是这样）。
     * 剥掉之后头信息不能丢：值登记进 {@link HikerImageHeaders}，由真正发请求的两条路径
     * （原生 {@code ImgUtil}、视图 {@code HikerViewPanel} 代取）查回来。
     */
    static String cleanPicUrl(String pic) {
        if (TextUtils.isEmpty(pic)) return "";
        String p = pic.trim();
        int cut = picHeaderIndex(p);
        if (cut <= 0) {
            rememberGiteeReferer(p);
            return p;
        }
        String clean = p.substring(0, cut).trim();
        String referer = picHeaderValue(p, cut, "@Referer=");
        if (referer == null) referer = picHeaderValue(p, cut, "@referer=");
        if (referer != null) HikerImageHeaders.rememberReferer(clean, referer);
        String ua = picHeaderValue(p, cut, "@User-Agent=");
        if (ua == null) ua = picHeaderValue(p, cut, "@user-agent=");
        if (ua != null) HikerImageHeaders.rememberUserAgent(clean, ua);
        if (referer == null) rememberGiteeReferer(clean);
        // {@code @js=} 不能一起剥掉：它不是请求头，而是「这张图是加密的，收到字节后再用它解一次」
        // （手册「图片解密」）。以前和请求头一起被切掉，加密图就只剩原始字节，整屏封面糊成乱码/空白，
        // 探色视频、胖大这类站点都是这样。这里把它原样拼回净地址，交给取图的两条路径：
        // 原生 ImgUtil 见 {@code @js=} 就构造 HikerImageModel，海阔视图由 HikerViewPanel 代取时先解再喂 WebView。
        String js = HikerEngine.jsOfLink(p);
        if (TextUtils.isEmpty(js)) return clean;
        return clean + "@js=" + js;
    }

    /**
     * 海阔 {@code GlideUtil.getGlideUrl}：地址含 {@code gitee.com} 又没有 {@code @Referer=} 时，
     * 自动补 {@code Referer: https://gitee.com}（gitee 图床外链必须带它）。
     */
    private static void rememberGiteeReferer(String url) {
        if (!TextUtils.isEmpty(url) && url.contains("gitee.com") && HikerImageHeaders.referer(url) == null) {
            HikerImageHeaders.rememberReferer(url, "https://gitee.com");
        }
    }

    /**
     * 取某个头后缀的值：截到下一个已知后缀之前。
     *
     * <p>没有该后缀返回 {@code null}，有后缀但值为空返回空串——这两者海阔的处理不同
     * （{@code @Referer=} 空值等于「不发 Referer 头」）。
     */
    private static String picHeaderValue(String p, int from, String marker) {
        int start = p.indexOf(marker, from);
        if (start < 0) return null;
        start += marker.length();
        int end = p.length();
        for (String other : PIC_HEAD_MARKS) {
            int i = p.indexOf(other, start);
            if (i >= 0 && i < end) end = i;
        }
        return p.substring(start, end).trim();
    }

    /** 日志里只露地址开头：分类/线路的点击脚本动辄几百字符，整段打出来没法看。 */
    static String briefUrl(String url) {
        if (TextUtils.isEmpty(url)) return "";
        String u = url.replace("\r", "").replace("\n", "\\n");
        return u.length() > 80 ? u.substring(0, 80) + "…(" + u.length() + ")" : u;
    }

    /** 图片地址上可能出现的头后缀。大小写都列：规则写 {@code ref} 时大小写由规则决定。 */
    private static final String[] PIC_HEAD_MARKS = {"@Referer=", "@referer=", "@User-Agent=", "@user-agent=", "@Cookie=", "@cookie="};

    /** 图片地址里第一个「@头名=」出现的位置；没有返回 -1。只认头后缀，不碰 URL 里的其它 @。 */
    private static int picHeaderIndex(String p) {
        int best = -1;
        for (String mark : PIC_HEAD_MARKS) {
            int i = p.indexOf(mark);
            if (i >= 0 && (best < 0 || i < best)) best = i;
        }
        return best;
    }

    /**
     * 从详情页条目里捞元信息。
     *
     * <p>规则没有结构化的字段可读：海阔详情页是「把 vod_year / vod_area / vod_remarks / 导演 / 主演
     * 拼成一行字塞进封面卡的 desc」，简介则是一块 {@code rich_text}（截断后挂「展开:」链接）。
     * 宿主详情页要的是 {@code vod_year / vod_area / vod_remarks / vod_director / vod_actor / vod_content}，
     * 所以这里按规则自己写出来的「键：值」和「年份 · 地区 · 备注」两种形态还原：
     * <ul>
     *   <li>封面卡：{@code url}/{@code pic} 是图片地址那条，标题即片名，desc 里带资料行；</li>
     *   <li>资料行：{@code 导演：孙傲谦}、{@code 主演：宋佳·文淇}、{@code 类型：剧情}、{@code 地区：内地}；</li>
     *   <li>简介：{@code rich_text} / {@code javascript:;} 那条，长度最长的一条当正文，截断文本能从
     *       「展开:」链接的参数里还原就还原。</li>
     * </ul>
     * 只填还没填的字段：真规则里同一个 key 可能出现在多处（封面卡 desc、meta 行），先到先得。
     */
    private void harvestDetailMeta(JSONObject meta, List<ArticleList> items) throws Exception {
        if (items == null || items.isEmpty()) return;
        String bestIntro = "";
        String bestFrom = "";
        int logged = 0;
        for (ArticleList item : items) {
            if (item == null) continue;
            String rawTitle = item.getTitle() == null ? "" : item.getTitle();
            String title = stripHtml(rawTitle);
            String desc = stripHtml(item.getDesc() == null ? "" : item.getDesc());
            String url = item.getUrl() == null ? "" : item.getUrl().trim();
            String type = item.getType() == null ? "" : item.getType().trim().toLowerCase();
            String pic = item.getPic() == null ? "" : item.getPic().trim();
            boolean poster = !TextUtils.isEmpty(pic) || isImageUrl(url);
            // 键值型资料：任意条目的标题/描述里都可能带（导演/主演/类型/地区/年份/备注）。
            // 以前标题只从封面卡里取，导演/主演单独成条的页面就整行丢了（详情页上没有导演/主演）。
            collectMetaPairs(meta, title);
            collectMetaPairs(meta, desc);
            // 「2026 · 内地 · 4K」这种一行字只在封面卡上是资料，别处的「01 · 正片」不是，所以只认封面卡
            if (poster) {
                collectMetaLine(meta, desc);
                collectMetaLine(meta, title);
                if (TextUtils.isEmpty(meta.optString("vod_name")) && !TextUtils.isEmpty(title)) {
                    meta.put("vod_name", title);
                }
                if (TextUtils.isEmpty(meta.optString("vod_pic"))) {
                    String p = TextUtils.isEmpty(pic) ? url : pic;
                    int hash = p.indexOf('#');
                    if (hash > 0) p = p.substring(0, hash);
                    if (isImageUrl(cleanPicUrl(p))) meta.put("vod_pic", cleanPicUrl(p));
                }
            }
            // 取证：一条一行，把「类型 + 文字开头 + 有没有图 + 地址开头 + extra 的键名」都落下来。
            // 只打长度不够：详情页顶部整块空白时，光看 44/1/49 这种数字分不清是规则没下发、
            // 还是内容藏在 extra 里我们没读，也分不清那条 1 字条目到底是分隔符还是占位。
            if (logged++ < 30) {
                SpiderDebug.log(TAG, "detail 项 #%d type=%s pic=%s text=%s desc=%s url=%s extra=[%s] len=%d/%d/%d/%d",
                        logged, type,
                        TextUtils.isEmpty(item.getPic()) && TextUtils.isEmpty(item.getImg()) ? "-" : "y",
                        briefOf(title, 24), briefOf(desc, 24), briefOf(url, 48), extraKeysOf(item.getExtra()),
                        rawTitle.length(), desc.length(),
                        item.getContent() == null ? 0 : item.getContent().length(),
                        item.getDescMore() == null ? 0 : item.getDescMore().length());
            }
            // 简介候选：rich_text/javascript 的 title（正文 HTML）、content（本体把长正文单独放这）、desc、descMore
            boolean introItem = type.startsWith("rich_text") || url.startsWith("javascript:") || !TextUtils.isEmpty(item.getContent());
            if (!introItem) continue;
            String[] from = {"title", "content", "desc", "descMore"};
            String[] raw = {rawTitle, item.getContent(), item.getDesc(), item.getDescMore()};
            for (int i = 0; i < raw.length; i++) {
                String text = introTextOf(raw[i], i == 0);
                if (text.isEmpty()) continue;
                if (isSectionHeading(text)) {
                    // 页面里的小节标题（播放列表（6）、相关推荐、剧情简介）也是 rich_text，
                    // 取成简介就会在详情页「简介」下面写着「播放列表（8）」。按标题认，不当正文。
                    SpiderDebug.log(TAG, "detail 简介候选是小节标题，跳过 from=%s text=%s", from[i],
                            text.length() > 24 ? text.substring(0, 24) : text);
                    continue;
                }
                if (text.length() < 8) continue;
                if (text.length() > bestIntro.length()) {
                    bestIntro = text;
                    bestFrom = from[i];
                }
            }
        }
        if (!TextUtils.isEmpty(bestIntro)) {
            meta.put("vod_content", bestIntro);
            SpiderDebug.log(TAG, "detail 简介 len=%d from=%s", bestIntro.length(), bestFrom);
        } else {
            SpiderDebug.log(TAG, "detail 简介没找到（items=%d）", items.size());
        }
    }

    /**
     * 把一条原始文本变成可当简介用的纯文本。
     *
     * <p>title 走 {@link #expandText}（rich_text 里的 HTML 正文能被解开就优先用完整态），
     * content/desc 只是纯文本或短 HTML，直接剥标签。任何抓出来还带 {@code @lazyRule}
     * 或 {@code javascript:} 残片的都当脚本丢弃——那是规则的点击脚本，不是正文。
     */
    private String introTextOf(String raw, boolean expand) {
        if (TextUtils.isEmpty(raw)) return "";
        String text = expand ? expandText(raw) : stripHtml(raw);
        if (TextUtils.isEmpty(text)) {
            // 解不出完整简介就退回收缩态：先砍掉 <a href="…@lazyRule=…"> 那一段再剥标签，
            // 否则脚本正文里的 > 会干扰标签剥离，整段脚本被当成简介摆到详情页上。
            String cut = raw;
            int anchor = cut.toLowerCase().indexOf("<a ");
            if (anchor > 0) cut = cut.substring(0, anchor);
            text = cleanIntro(cut);
        }
        if (TextUtils.isEmpty(text)) return "";
        text = text.trim();
        if (text.contains("@lazyRule") || text.contains("javascript:")) return "";
        return text;
    }

    /** 「××（12）」这种带条数的短标题：没有任何句读，括号里是纯数字。 */
    private static final java.util.regex.Pattern SECTION_COUNT =
            java.util.regex.Pattern.compile("^[^，。！？、,.!?：:；;（）()]{2,14}[（(]\\s*\\d+\\s*[）)]$");

    /** 详情页里的小节标题词表：它们是页面的分区名，不是正文简介。 */
    private static final java.util.Set<String> SECTION_WORDS = new java.util.HashSet<>(java.util.Arrays.asList(
            "剧情简介", "简介", "播放列表", "选集", "剧集", "章节目录", "目录", "播放地址", "线路",
            "相关推荐", "推荐", "猜你喜欢", "同类型推荐", "同类推荐", "演员表", "演职员表", "演职员",
            "评论", "短评", "下载", "网盘", "资源"));

    /**
     * 这一段文本是不是页面的「小节标题」而不是简介。
     *
     * <p>青花瓷影视的详情页用 {@code rich_text} 画「剧情简介」「播放列表（6）」「相关推荐」这些分区名，
     * 和真正的简介同一个 col_type。简介按「最长的那条正文」挑，分区名一旦混进来就会被当成简介，
     * 详情页上就成了「简介：播放列表（8）」。
     *
     * <p>两条判据：只有分区名本身（或带条数/数量后缀），或者「短、无句读、括号里就是条数」。
     * 真简介几乎一定带句读或长度超过这个门槛，所以不会误伤。
     */
    private static boolean isSectionHeading(String text) {
        if (TextUtils.isEmpty(text)) return false;
        String t = text.replaceAll("^[\\s　“”‘’]+|[\\s　“”‘’]+$", "");
        if (t.contains("：") || t.contains(":")) return false;
        boolean counted = SECTION_COUNT.matcher(t).matches();
        String base = t.replaceAll("[（(]\\s*\\d+\\s*[）)]", "").replaceAll("[\\s　]", "");
        if (SECTION_WORDS.contains(base)) return true;
        // 「剧情简介」这类后面跟了极短修饰（「简介」+「·」）仍按标题算
        for (String word : SECTION_WORDS) {
            if (base.length() <= word.length() + 2 && base.contains(word)) return true;
        }
        return counted;
    }

    /** 资料行：{@code 导演：xxx 主演：yyy} 这种一行里塞多个键值的写法，按键切开分别取值。 */
    private void collectMetaPairs(JSONObject meta, String text) throws Exception {
        if (TextUtils.isEmpty(text)) return;
        for (String line : text.split("[\n\r]+")) {
            String rest = line.trim();
            if (rest.isEmpty()) continue;
            String[] keys = {"导演", "主演", "演员", "类型", "分类", "地区", "国家", "年份", "上映", "语言", "片长", "时长", "备注", "更新", "状态"};
            // 一行里可能有多个「键：值」，按键出现的位置切成段（TreeMap 免排序，也不用 List.sort 这种 API 24 才有的默认方法）
            java.util.TreeMap<Integer, String> marks = new java.util.TreeMap<>();
            for (String key : keys) {
                int at = rest.indexOf(key + "：");
                if (at < 0) at = rest.indexOf(key + ":");
                if (at >= 0 && !marks.containsKey(at)) marks.put(at, key);
            }
            if (marks.isEmpty()) continue;
            java.util.List<Integer> starts = new java.util.ArrayList<>(marks.keySet());
            for (int i = 0; i < starts.size(); i++) {
                int start = starts.get(i);
                String key = marks.get(start);
                int valueStart = start + key.length() + 1;
                int end = i + 1 < starts.size() ? starts.get(i + 1) : rest.length();
                if (end <= valueStart) continue;
                String value = rest.substring(valueStart, end).trim();
                if (value.isEmpty()) continue;
                putMeta(meta, key, value);
            }
        }
    }

    /**
     * 一行「2026 · 内地 · 4K」/「(05集) · 日本 · ★6.4」：年份给年份、集数标记给备注、
     * 评分丢掉，剩下的按顺序给地区和备注。
     *
     * <p>旧写法是「第一个剩下的字段当地区」，青花瓷这类规则把「(05集)」排在地区前面
     * （{@code vod_remarks="(05集) · 日本 · ★6.4"}），于是详情页上就出现「地区：(05集)」，
     * 真地区日本反被顶到备注。集数/进度是「备注」，不是地区，必须先按形状认出来。
     */
    private void collectMetaLine(JSONObject meta, String text) throws Exception {
        if (TextUtils.isEmpty(text)) return;
        for (String line : text.split("[\n\r]+")) {
            // 带「键：值」的行交给 collectMetaPairs，别让「导演：x 主演：y」里的 · 被当成分隔符
            if (line.contains("：") || line.contains(":")) continue;
            String[] parts = line.split("[·|｜/]");
            if (parts.length < 2) continue;
            java.util.List<String> names = new java.util.ArrayList<>();
            String status = "";
            for (String part : parts) {
                String t = part.trim();
                if (t.isEmpty()) continue;
                if (t.matches("(19|20)\\d{2}")) {
                    if (TextUtils.isEmpty(meta.optString("vod_year"))) meta.put("vod_year", t);
                } else if (isRatingMark(t)) {
                    // ★6.4 这种评分在宿主详情页没有对应字段，不当地区/备注，直接丢
                    continue;
                } else if (isEpisodeMark(t)) {
                    if (status.isEmpty()) status = t;
                } else {
                    names.add(t);
                }
            }
            if (!names.isEmpty() && TextUtils.isEmpty(meta.optString("vod_area"))) meta.put("vod_area", names.get(0));
            String remarks = status;
            if (remarks.isEmpty() && names.size() > 1) remarks = names.get(1);
            if (!remarks.isEmpty() && TextUtils.isEmpty(meta.optString("vod_remarks"))) meta.put("vod_remarks", remarks);
        }
    }

    /**
     * 「(05集)」「(06全)」「(4/34)」「(1223期)」「全24集」「更新至12集」这类集数/进度标记。
     *
     * <p>它排在资料行的中间位置，长得就像一个短词，不按形状认出来就会被当成地区。
     */
    private static final java.util.regex.Pattern EPISODE_MARK = java.util.regex.Pattern.compile(
            // 括号形式：(05集) (06全) (1223期) (4/34) (更新至12集) (全24集) (12)
            "^[（(]\\s*(?:更新至?\\s*)?(?:全\\s*)?\\d+\\s*(?:集|话|話|期|回|全)?\\s*" +
            "(?:[/／~～~-]\\s*\\d+\\s*(?:集|话|話|期|回|全)?)?\\s*[）)]$" +
            // 不带括号的形式：全24集 / 更新至12集 / 24集全 / 第5集 / 05集
            "|^(?:全\\s*\\d+\\s*[集话話期回]|更新至?\\s*\\d+\\s*[集话話期回]?|\\d+\\s*[集话話期回]\\s*全|第\\s*\\d+\\s*[集话話期回]|\\d+\\s*[集话話期])$");

    private static boolean isEpisodeMark(String text) {
        if (TextUtils.isEmpty(text)) return false;
        String t = text.replaceAll("[\\s　]", "");
        return EPISODE_MARK.matcher(t).matches();
    }

    /** 「★6.4」「9.2分」这种评分。 */
    private static boolean isRatingMark(String text) {
        if (TextUtils.isEmpty(text)) return false;
        String t = text.trim();
        if (t.startsWith("★") || t.startsWith("☆")) return true;
        if (t.contains("评分")) return true;
        return t.matches("\\d{1,2}(\\.\\d{1,2})?\\s*分");
    }

    private void putMeta(JSONObject meta, String key, String value) throws Exception {
        String field;
        switch (key) {
            case "导演": field = "vod_director"; break;
            case "主演": case "演员": field = "vod_actor"; break;
            case "类型": case "分类": field = "type_name"; break;
            case "地区": case "国家": field = "vod_area"; break;
            case "年份": case "上映": field = "vod_year"; break;
            case "备注": case "更新": case "状态": field = "vod_remarks"; break;
            default: return; // 语言/片长不是宿主详情页字段，丢掉而不是硬塞进备注
        }
        String value2 = value.replace('．', '·').trim();
        if (TextUtils.isEmpty(value2)) return;
        String old = meta.optString(field);
        if (TextUtils.isEmpty(old)) {
            meta.put(field, value2);
        } else if (("vod_actor".equals(field) || "vod_director".equals(field)) && !old.contains(value2)) {
            meta.put(field, old + " " + value2);
        }
    }

    /**
     * 规则把完整简介塞在「展开:」链接里（{@code @lazyRule=…("完整文本","截断文本",…)})，
     * 页面上只有截断后的几十个字。这里把链接里第一个字符串参数当完整文本解出来，
     * 解不出就返回空，由调用方退回截断文本。
     */
    private String expandText(String html) {
        if (TextUtils.isEmpty(html) || !html.contains("@lazyRule=")) return "";
        int at = html.indexOf(")(\"");
        if (at < 0) return "";
        int i = at + 2; // 指向第一个引号
        if (i >= html.length() || html.charAt(i) != '"') return "";
        StringBuilder out = new StringBuilder();
        for (int j = i + 1; j < html.length(); j++) {
            char c = html.charAt(j);
            if (c == '\\' && j + 1 < html.length()) {
                char n = html.charAt(++j);
                switch (n) {
                    case 'n': out.append('\n'); break;
                    case 't': out.append('\t'); break;
                    case 'r': break;
                    case 'u':
                        if (j + 4 < html.length()) {
                            try {
                                out.append((char) Integer.parseInt(html.substring(j + 1, j + 5), 16));
                                j += 4;
                            } catch (Throwable ignored) {
                            }
                        }
                        break;
                    default: out.append(n);
                }
            } else if (c == '"') {
                String text = out.toString().trim();
                // 正常是整段简介；万一抓到了 JS 片段就别用
                return text.length() >= 20 && !text.contains("function") ? text : "";
            } else {
                out.append(c);
            }
        }
        return "";
    }

    /** 简介文本清洗：去掉规则自己的小标题、「展开:/收起:」和富文本残留。 */
    private String cleanIntro(String text) {
        if (TextUtils.isEmpty(text)) return "";
        String s = stripHtml(text);
        s = s.replace("剧情简介", " ").replace("内容简介", " ").replace("简介", " ")
                .replace("展开:", " ").replace("收起:", " ").replace("展开：", " ").replace("收起：", " ");
        s = s.replaceAll("[\\s\u00a0\u3000]+", " ").trim();
        return s.length() > 800 ? s.substring(0, 800) : s;
    }

    private boolean isHttpUrl(String url) {
        if (TextUtils.isEmpty(url)) return false;
        String u = url.toLowerCase();
        return u.startsWith("http://") || u.startsWith("https://");
    }

    /**
     * 规则给出的本地取流地址（file:// / content:// / asset / android.resource / data:）。
     *
     * <p>海阔本体拿到这类地址同样直接交给播放器；只有 http(s) 才需要嗅探兜底。
     * 与 {@code PlaybackRoute} 的本地 scheme 判定保持同一套口径，避免两处说法不一致。
     */
    private static boolean isLocalPlayUrl(String url) {
        String scheme = schemeOf(url);
        if (scheme == null) return false;
        switch (scheme) {
            case "file":
            case "content":
            case "asset":
            case "android.resource":
            case "data":
                return true;
            default:
                return false;
        }
    }

    private static String schemeOf(String url) {
        if (TextUtils.isEmpty(url)) return null;
        int idx = url.indexOf(':');
        if (idx <= 0 || idx > 15) return null;
        String scheme = url.substring(0, idx).toLowerCase();
        for (int i = 0; i < scheme.length(); i++) {
            char c = scheme.charAt(i);
            boolean ok = (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '+' || c == '.' || c == '-';
            if (!ok) return null;
        }
        return scheme;
    }

    /** file:// 取真实路径；host 段要用 file:// 的写法才认（file:///... 时 host 为空）。 */
    private static String localPathOf(String url) {
        String rest = url.substring("file:".length());
        if (rest.startsWith("//")) {
            rest = rest.substring(2);
            int hostEnd = rest.indexOf('/');
            String host = hostEnd < 0 ? rest : rest.substring(0, hostEnd);
            rest = hostEnd < 0 ? "/" : rest.substring(hostEnd);
            if (!"".equals(host) && !"localhost".equalsIgnoreCase(host)) return null;
        }
        int cut = rest.indexOf('#');
        if (cut >= 0) rest = rest.substring(0, cut);
        try {
            return java.net.URLDecoder.decode(rest, "UTF-8");
        } catch (Exception e) {
            return rest;
        }
    }

    /** 日志里截一段看：规则脚本可能几 KB，整条打进日志会把后面的行全淹掉。 */
    private static String briefForLog(String text) {
        if (text == null) return "";
        String one = text.replaceAll("\\s+", " ").trim();
        return one.length() <= 160 ? one : one.substring(0, 160) + "…";
    }

    /** 取证用短摘：去掉标签、压掉空白，超过 len 截断加省略号。日志里要能看出「这条到底写的什么」。 */
    private static String briefOf(String text, int len) {
        if (text == null || text.isEmpty()) return "-";
        String one = stripHtml(text).replaceAll("\\s+", " ").trim();
        if (one.isEmpty()) return "-";
        return one.length() <= len ? one : one.substring(0, len) + "…";
    }

    /** 取证用：条目 extra 的键名列表（值一律不落，避免把整段 HTML/长串打进日志）。 */
    private static String extraKeysOf(String extra) {
        if (TextUtils.isEmpty(extra)) return "-";
        try {
            org.json.JSONObject object = new org.json.JSONObject(extra);
            StringBuilder out = new StringBuilder();
            java.util.Iterator<String> keys = object.keys();
            while (keys.hasNext()) {
                if (out.length() > 0) out.append('/');
                out.append(keys.next());
            }
            return out.length() == 0 ? "-" : out.toString();
        } catch (Throwable e) {
            // 不是对象（数组/裸字符串）：只标形态，不展开内容。
            return extra.trim().startsWith("[") ? "array" : "text";
        }
    }

    private static boolean isImageUrl(String url) {
        if (TextUtils.isEmpty(url)) return false;
        // 封面卡把图片地址当 url（pic#.jpg# / pic?x=1），图片不是一集、也不是线路
        return url.toLowerCase().matches(".*\\.(jpg|jpeg|png|webp|gif|bmp)([?#].*)?$");
    }

    /**
     * 详情页排版件：封面卡（movie_1_vertical_pic_blur 这类）、说明富文本、收藏/线路/排序按钮（flex_button/chip）。
     * 判据只用「col_type 是不是剧集类型 + 地址是不是图片」，不猜脚本内容。
     */
    private static boolean isDetailChrome(String col, String url) {
        String c = col == null ? "" : col.trim().toLowerCase();
        // 只认「纯控件」的 col_type。movie_* / banner 之类不在这里排除：直播盒子这类站点的剧集
        // 本身就是图片卡，按 col_type 一刀切会把整页剧集丢光。
        // scroll_button 也不能排：海阔详情页的线路、选集全是它（规则用 UI.chip 画）。
        // flex_button 更不能排：海阔详情页的「彩色选集」（第01集…第10集 三列换行）就是 flex_button，
        // 本体按 item_button(FlowLayout) 渲染，点了就是播这一集。以前把它当控件一律排掉，
        // 全能影视这种用 flex_button 画选集的源在宿主里就只剩 1 集——「原生列表取不到详情数据」、
        // 「点集只推 1 集」都是这一条造成的。真正的动作按钮（收藏、换线路、打开原网页）
        // 由 isNonContentItem（refreshPage/toast/x5 地址）和 isDeadAction（收藏文案）判，不按 col_type 判。
        if ("button".equals(c) || "rich_text".equals(c) || "blank_block".equals(c)
                || "input".equals(c) || "line".equals(c) || c.startsWith("line_")) return true;
        String u = url == null ? "" : url.trim().toLowerCase();
        if (u.startsWith("javascript:")) return true;
        // 封面卡直接拿图片地址当 url，形态是 pic#.jpg#、pic?Referer=…，图片不是一集
        return isImageUrl(u);
    }

    private int totalEpisodes(List<PlayListParser.Line> lines) {
        int count = 0;
        for (PlayListParser.Line line : lines) count += line.episodes.size();
        return count;
    }

    /**
     * 搜索：hiker 用 {@code search_url} 里的 {@code **}（或 {@code %%}）当关键词占位符，
     * 解析规则用 {@code searchFind}（写 {@code *} 表示复用首页的 find_rule）。
     * 页面里 MY_TYPE=search、MY_KEYWORD=关键词，页码恒为 1。
     */
    @Override
    public String searchContent(String key, boolean quick) throws Exception {
        try {
            ArticleListRule rule = rule();
            if (rule == null) return "";
            if (TextUtils.isEmpty(rule.getSearch_url())) {
                SpiderDebug.log(TAG, "search skip id=%s reason=no-search_url", siteId);
                return "";
            }
            HikerEngine.preRule(rule);
            String js = rule.getSearchFind();
            if (TextUtils.isEmpty(js) || "*".equals(js.trim())) js = rule.getFind_rule();
            if (TextUtils.isEmpty(js)) {
                SpiderDebug.log(TAG, "search skip id=%s reason=no-find_rule", siteId);
                return "";
            }
            String url = searchUrl(rule.getSearch_url(), key);
            rule.setEnv("MY_KEYWORD", key);
            long start = System.currentTimeMillis();
            List<ArticleList> items = HikerEngine.search(rule, url, js);
            JSONArray list = toVodList(rule, contents(items), true);
            JSONObject root = new JSONObject();
            root.put("list", list);
            root.put("header", playHeader());
            SpiderDebug.log(TAG, "search id=%s key=%s url=%s items=%d cost=%dms",
                    siteId, key, url, list.length(), System.currentTimeMillis() - start);
            return root.toString();
    
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "searchContent 失败 id=%s err=%s\n%s", siteId, e.toString(),
                    android.util.Log.getStackTraceString(e));
            if (e instanceof Exception) throw (Exception) e;
            throw new RuntimeException(e);
        }
    }

    /**
     * 关键词占位符替换：** / %% → 编码后的关键词，fypage 固定第一页。
     *
     * <p>编码方式按海阔 {@code HttpParser.parseSearchUrl} 的取法：链接后缀里的编码段（{@code ;get;gbk}、
     * {@code ;POST;gbk}）决定关键词用什么编码。GET 时用该编码百分号转义（GBK 站点按 UTF-8 编码会搜不到东西）；
     * POST 时关键词进 body，由请求层按同一编码做表单编码，这里保持原样。
     */
    static String searchUrl(String template, String key) {
        String text = template == null ? "" : template;
        com.fongmi.hiker.utils.LinkOptions options = com.fongmi.hiker.utils.LinkOptions.parse(text);
        String charset = options.charset;
        String enc;
        boolean utf8 = TextUtils.isEmpty(charset) || "*".equals(charset) || "utf-8".equalsIgnoreCase(charset);
        if (options.isPost()) {
            enc = key == null ? "" : key;
        } else if (utf8) {
            try {
                enc = java.net.URLEncoder.encode(key == null ? "" : key, "UTF-8").replace("+", "%20");
            } catch (Throwable e) {
                enc = key == null ? "" : key;
            }
        } else {
            enc = com.fongmi.hiker.utils.HttpParser.encodeUrl(key == null ? "" : key, charset);
        }
        String url = text.replace("**", enc).replace("%%", enc);
        url = url.replace("fypage", "1");
        SpiderDebug.log(TAG, "search url method=%s charset=%s url=%s",
                options.isPost() ? "POST" : "GET", String.valueOf(charset), url);
        return url;
    }

    @Override
    public String playerContent(String flag, String id, List<String> vipFlags) throws Exception {
        com.fongmi.hiker.service.parser.JSEngine.getInstance().setStorageScope("");
        try {
            String url = id == null ? "" : id.trim();
            // 「音质/画质」这类档位线路：先跑这条线路的 chip 脚本把档位变量写进规则变量域
            // （zy_br 之类），再按剧集自己的地址照常解析。线路一换只改名字不改档位，
            // 用户听到的还是同一档，所以这一步必须在解析之前。
            String chipUrl = chipUrlOfScoped(url);
            if (!TextUtils.isEmpty(chipUrl)) {
                url = episodeUrlOfScoped(url);
                // 这次重跑不是用户点了 chip，只是宿主为了还原档位变量把脚本再执行一遍：
                // 脚本自带的 toast（规则里写的「音质：无损」这类）不能让用户每换一集就看到一次，
                // 所以整段静默，只留日志。用户自己点 chip 的那次不受影响，提示照常弹。
                com.fongmi.hiker.compat.HikerEnv.muteToast(true);
                try {
                    clickRule(chipUrl, rule());
                } catch (Throwable e) {
                    SpiderDebug.log(TAG, "线路档位脚本执行失败 err=%s", e.toString());
                } finally {
                    com.fongmi.hiker.compat.HikerEnv.muteToast(false);
                }
                SpiderDebug.log(TAG, "player 线路档位已置 flag=%s chipLen=%d", flag, chipUrl.length());
            }
            if (url.startsWith(RAW_ID)) {
                // 播放列表里裹过的原地址：先解回 @lazyRule / #标记 还在的原始写法，再走下面的常规链路。
                url = rawUrlOf(url);
                SpiderDebug.log(TAG, "player 原地址还原 len=%d", url.length());
            }
            String pendingPlay = takePendingPlay(url);
            if (pendingPlay != null && !pendingPlay.trim().startsWith("{")) {
                // 旧版本往暂存里塞过裸直链：那不是报文，交回去宿主解析不出 url。
                SpiderDebug.log(TAG, "暂存报文不是报文，忽略 len=%d", pendingPlay.length());
                pendingPlay = null;
            }
            if (pendingPlay != null) {
                // 海阔视图点这一集时已经解析过一遍（要先判断它是视频还是图集/正文），
                // 播放页起播别再解析一次，避免同一集跑两遍脚本、发两次请求。
                SpiderDebug.log(TAG, "player 复用海阔视图已解析的这一集 len=%d", pendingPlay.length());
                return pendingPlay;
            }
            // 阅读条目：这一「集」不是播放地址，而是「跑这一页拿正文」。正文进 Result.content，
            // 宿主按现有 XBPQ 小说那条通道（XbpqContentUtil.novelText → NovelRouter）进阅读器。
            if (url.startsWith(TEXT_ID)) {
                String article = readText(url);
                if (!TextUtils.isEmpty(article)) {
                    JSONObject root = new JSONObject();
                    root.put("parse", 0);
                    root.put("url", "");
                    root.put("content", article);
                    root.put("header", playHeader());
                    SpiderDebug.log(TAG, "player 阅读正文 len=%d", article.length());
                    return root.toString();
                }
                SpiderDebug.log(TAG, "player 阅读条目没取到正文 id=%s", url.substring(0, Math.min(64, url.length())));
                return "";
            }
            // 阅读类章节：选集里的一条就是「这一章的正文」。规则把它写成
            // {@code 章节地址#标记#@rule=<打开正文页的规则>}（17K小说 的 lazy 页），本体点它就是读这一章。
            // 播放时按这条 @rule= 跑一次（页面地址取 @rule= 之前那一段），把正文交给阅读器；
            // 不认这一条，章节会被当成播放地址去解析，结果就是「播放地址加载失败」。
            if (isReadRule(rule()) && url.contains("@rule=")
                    && isRealUrl(url.substring(0, url.indexOf("@rule=")))) {
                String article = readChapterText(url);
                if (!TextUtils.isEmpty(article)) {
                    JSONObject root = new JSONObject();
                    root.put("parse", 0);
                    root.put("url", "");
                    root.put("content", article);
                    root.put("header", playHeader());
                    SpiderDebug.log(TAG, "player 阅读章节正文 len=%d", article.length());
                    return root.toString();
                }
                SpiderDebug.log(TAG, "player 阅读章节没取到正文 url=%s", briefUrl(url));
            }
            // 地址是不是规则脚本解析出来的（@lazyRule 返回的结果）。对齐本体：
            // 脚本给的 http(s) 就是最终取流地址，直接播，不再按扩展名判「要不要嗅探」。
            boolean fromRule = false;
            if (url.contains("@lazyRule=")) {
                // 用 indexOf 切，不用 split：脚本正文里也可能出现 "@lazyRule="（拼二次解析地址），
                // split 会把它拆断，只有第一段是地址、其余全部是脚本。
                int at = url.indexOf("@lazyRule=");
                String base = url.substring(0, at);
                String script = url.substring(at + "@lazyRule=".length());
                // 末层解析慢是「点了转圈几十秒」的唯一线索：规则脚本里的网络请求（站点接口）
                // 全都跑在 lazyRule 里，宿主只能等。开始/结束各留一条，配上脚本长度与耗时，
                // 才能区分「脚本慢」和「嗅探慢」。
                SpiderDebug.log(TAG, "player lazyRule 开始 flag=%s base=%s scriptLen=%d script=%s",
                        flag, briefForLog(base), script.length(), briefForLog(script));
                long started = System.currentTimeMillis();
                String resolved;
                try {
                    resolved = com.fongmi.hiker.engine.HikerEngine.lazyRule(script, base, rule());
                } catch (Throwable e) {
                    // lazyRule 内部已经兜了一层并返回空；能漏到这里的都是它自己没挡住的运行时错误，
                    // 一定要把原文记下来，不能再让异常变一句无内容的 toast。
                    SpiderDebug.log(TAG, "player lazyRule 抛错 耗时=%dms base=%s err=%s",
                            System.currentTimeMillis() - started, briefForLog(base),
                            com.fongmi.hiker.engine.HikerEngine.describeError(e));
                    resolved = "";
                }
                long cost = System.currentTimeMillis() - started;
                SpiderDebug.log(TAG, "player lazyRule 结束 耗时=%dms base=%s 结果长度=%d",
                        cost, briefForLog(base), resolved == null ? 0 : resolved.length());
                if (resolved == null) resolved = "";
                if (TextUtils.isEmpty(resolved)) {
                    // 脚本什么都没给。base 若是 #noLoading# 这种纯标记（规则常把整条地址放在脚本里算），
                    // 拿它去嗅探只会白等一次超时，直接按解析失败收场并留下原因。
                    if (TextUtils.isEmpty(stripMarks(base))) {
                        SpiderDebug.log(TAG, "player lazyRule 没解析出地址且无可嗅探的 base，判定这一集取流失败 script=%s",
                                url.substring(at, Math.min(url.length(), at + 120)));
                        return "";
                    }
                    // 动态解析没给出结果（规则报错/返回 undefined）时不放弃：拿 @lazyRule= 前面的地址走嗅探兜底
                    SpiderDebug.log(TAG, "player lazyRule empty, fallback to sniff base=%s", base);
                    url = base;
                } else if (resolved.startsWith("toast://")) {
                    // 规则自己判定这一集解析不出来（例如站点换了接口），它给的是给人看的提示，
                    // 不是可播地址：记下来再退回嗅探，别把 toast:// 丢给播放器。
                    SpiderDebug.log(TAG, "player lazyRule 返回提示「%s」，仍按原地址嗅探 base=%s",
                            resolved.substring("toast://".length()), base);
                    url = base;
                } else if (resolved.trim().startsWith("{")) {
                    // 规则末层直接给整段播放数据（`{urls:[…],names:[…],headers:[…]}`，咸鱼影视的集地址就是这种）。
                    // 这段不是地址：里面的 urls 值可能自带 # 片段、names 里也可能有 #，
                    // 按地址标记去剥会把它割断，所以原样交给下面的播放数据解析（它自己取 urls[0] 并带走 headers）。
                    url = resolved.trim();
                    fromRule = true;
                    SpiderDebug.log(TAG, "player lazyRule 解析出播放数据 json len=%d head=%s",
                            url.length(), url.substring(0, Math.min(160, url.length())));
                } else {
                    url = stripMarks(resolved);
                    fromRule = true;
                    SpiderDebug.log(TAG, "player lazyRule 解析出地址 url=%s", url);
                }
                // x5Play:// 是「播放包」前缀（本体 clearTag 先剥它，再由 getPlayData 解析 {urls:[…]}）。
                // 不剥，下面「地址是不是 {…} 播放数据」的判断不成立，整包会被当地址交给播放器。
                if (url != null && url.startsWith("x5Play://")) {
                    url = HikerPlay.stripPlayScheme(url);
                    SpiderDebug.log(TAG, "player 地址是 x5Play 播放包，剥前缀后按播放数据解析 len=%d",
                            url.length());
                }
            }
            // 手册「从二级页面跳转多图模式」：pics://图1&&图2&&…，海阔自己识别成多图/漫画模式，下拉走下一集。
            // 必须在下面「按 $ 拆播放列表」之前处理：图片地址后面挂着 @js= 解密脚本，脚本里有 $ 也有换行，
            // PlayListParser 会把整串当成「集名$地址」从第一个 $ 切开、再按行只取第一行 —— 一批图只剩一张、
            // 脚本也被截在第一个换行上（日志实证：picked=pics://…00001.webp@js=$.hiker…，count=1，
            // 紧接着「在函数体后面缺少 }」）。这条通道交付的是 Result.content 一组图，不是播放地址。
            if (url.toLowerCase().startsWith("pics://")) {
                JSONArray pics = picsOf(url);
                if (pics.length() > 0) {
                    JSONObject root = new JSONObject();
                    root.put("parse", 0);
                    root.put("url", "");
                    root.put("content", pics);
                    root.put("header", playHeader());
                    SpiderDebug.log(TAG, "player pics 多图模式 count=%d first=%s", pics.length(),
                            String.valueOf(pics.optString(0)));
                    return root.toString();
                }
                SpiderDebug.log(TAG, "player pics 地址里没有可用图片：%s", url);
                return "";
            }
            // 海阔末层也可能是一整段播放列表文本（剧集名$地址 / 多行 / $$$ 线路 / {"names":[],"urls":[]}）。
            // 这种先按 hiker 的 getPosUrl 取第一条线路的第一集，绝不能把整段当成一个地址丢给播放器。
            // x5Play:// 是「播放包」前缀，必须先剥再判：本体 UrlDetector.clearTag 第一件事就是
            // replaceOnce("x5Play://", "")，剩下的 {urls:[…],names:[…],headers:[…]} 才交给 getPlayData。
            // 以前这段剥离写在下面（stripMarks 之后），带前缀的播放包因此漏过了「是不是播放数据」这一步，
            // 被当成一个普通地址送进 isHttpUrl 判定后丢掉——手机端播放页走 HikerPlay.resolve() 先剥后解，
            // 所以同一个源「app 能播、网页端/海阔视图一条都播不了」（麦田影院 XG源 实测）。
            if (url.startsWith("x5Play://")) {
                url = HikerPlay.stripPlayScheme(url);
                SpiderDebug.log(TAG, "player 地址是 x5Play 播放包，剥前缀后按播放数据解析 len=%d", url.length());
            }
            String playDataRaw = "";
            if (url.contains("$") || url.trim().startsWith("{")) {
                String picked = PlayListParser.firstUrl(url);
                if (!TextUtils.equals(picked, url)) {
                    SpiderDebug.log(TAG, "player pick url lines=%d picked=%s", PlayListParser.parse(url).size(),
                            picked == null ? "" : picked.substring(0, Math.min(96, picked.length())));
                    // JSON 播放数据里的 headers 要跟着这一集一起带走：规则把 Referer/UA 写在这段里，
                    // 少带一个头站点就直接 403（全能影视就是这种返回）。
                    if (url.trim().startsWith("{")) playDataRaw = url;
                    url = picked;
                }
            }
            if (TextUtils.isEmpty(url)) return "";
            // 海阔用 #xxx=true# 这种后缀标记地址属性（isVideo=true 直链、noLoading 不显示加载等），
            // 它们是给海阔自己的 UI 看的，不能带进播放器地址，否则播放器会把 #后面整段当 fragment。
            // 但 isVideo=true 的语义是「这一条就是取流直链，不要嗅探」：剥之前先记下来，
            // 参与下面的直链判定。以前只剥不用，标了这个标记的取流地址照样被判成网页去嗅探。
            // isVideo=true 的语义是「这一条就是取流直链，不要嗅探」，但它常被规则拿来兜底：
            // 取流脚本失败时 return playPath + '#isVideo=true#'，交出来的其实是一个网页地址。
            // 以前照标记当直链交付 parse=0，播放器和浏览器都只会失败（麦田影院 vodplay/…-4-1.html 就是这样）。
            // 判据只认地址事实：路径是 .html/.htm 的一律不当直链，改按「需要解析」交付，让动态解析接。
            boolean hadVideoTag = url.contains("#isVideo=true#");
            url = stripMarks(url);
            boolean taggedDirect = hadVideoTag && !isPageLikeUrl(url);
            if (hadVideoTag && !taggedDirect) {
                SpiderDebug.log(TAG, "player 忽略 isVideo 标记：地址是网页，改走动态解析 url=%s", url);
            }
            // x5Play:// 的前缀已在上面「取第一条线路第一集」之前剥掉了，这里不再重复剥。
            // 手册「自动提取视频（视频提取）」：video://https://xxx.html 表示「直接进播放器并对这个网页
            // 做嗅探」，和悬浮嗅探同原理。规则常把它当解析失败时的兜底按钮（麦田：🕸 网页嗅探播放 =
            // video:// + 播放页地址）。宿主以前把 video://… 当普通地址，isHttpUrl 判否直接返回空，
            // 兜底按钮点了等于没反应。
            if (url.toLowerCase().startsWith("video://")) {
                String page = url.substring("video://".length()).trim();
                if (isHttpUrl(page)) {
                    JSONObject root = new JSONObject();
                    root.put("parse", 1);
                    root.put("url", page);
                    root.put("header", playHeader());
                    String extra = VIDEO_EXTRA.get(url);
                    if (!TextUtils.isEmpty(extra)) {
                        // 规则自带的嗅探规则（videoRules/videoExcludeRules）跟着这一集走，
                        // 播放页起播时交给 WebView，按本次会话判定，不进全局状态。
                        root.put("playerRule", extra);
                        SpiderDebug.log(TAG, "player video:// 带上本集嗅探规则 len=%d", extra.length());
                    }
                    SpiderDebug.log(TAG, "player video:// 转网页嗅探 page=%s", page);
                    return root.toString();
                }
                SpiderDebug.log(TAG, "player video:// 后面不是网页地址，忽略：%s", page);
            }
            // 海阔对末层有三种处理：直链直接播、网页嗅探、调解析。webhtv 里对应 parse=0 / parse=1。
            // 但嗅探只对 http(s) 有意义：把 hiker:// / #标记 / magnet: 这类地址丢给嗅探，
            // 结果必然是白等一次超时再报「媒体解析失败」，看不出到底是规则没解析出地址还是网络问题。
            // 所以非 http(s) 一律不兜底，直接判这一集取不到可播地址。
            String playUrl = unwrapHikerUrl(url);
        // 手册「$工具」：链接可以带 @headers={...}，里面的头必须带给播放器（Referer/Cookie 这类）。
        java.util.Map<String, String> linkHeaders = HikerEngine.headersOfLink(playUrl);
        playUrl = HikerEngine.urlOfLink(playUrl);
            // hiker 把请求头挂在地址末尾：http://x/a.m3u8;{cookie@k=v&&referer@http://y}
            java.util.Map<String, String> suffixHeaders = com.fongmi.hiker.utils.HttpParser.getHeaders(playUrl);
            String sniffUrl = com.fongmi.hiker.utils.HttpParser.getPlayUrl(playUrl);
            // 对齐 hiker HttpParser.getPlayData：播放用的地址只取第一个 ; 之前那段（不是「末段是 {…} 才截」），
            // 否则 http://x/a.m3u8;get;UTF-8 这种写法会把 ;get;UTF-8 一起交给播放器，请求必然取不到流。
            if (!TextUtils.equals(sniffUrl, com.fongmi.hiker.utils.HttpParser.getRealUrlFilterHeaders(playUrl))) {
                SpiderDebug.log(TAG, "player 地址按 hiker 语义取第一段 raw=%s real=%s",
                        briefForLog(playUrl), briefForLog(sniffUrl));
            }
            String meth = com.fongmi.hiker.utils.HttpParser.getMethod(playUrl);
            String charset = com.fongmi.hiker.utils.HttpParser.getCharset(playUrl);
            if (!TextUtils.isEmpty(meth) || !TextUtils.isEmpty(charset)) {
                // 方法/编码段只对「抓取」有意义：宿主播放器只发 GET，也不改编码，
                // 所以这里只记事实，不据此改播放行为（改行为属于功能变更，要单独确认）。
                SpiderDebug.log(TAG, "player 地址带请求段 method=%s charset=%s flag=%s", meth, charset, flag);
            }
            // 手册里 magnet/thunder/ed2k 不是网页地址，而是「交给下载器边下边播」：
            // 宿主 Thunder extractor 正好认 scheme ∈ {magnet, thunder, ed2k}（含种子内选文件）。
            // 以前被 isHttpUrl 一刀切掉，规则给的磁力/电驴链接点了没反应。
            String lower = url == null ? "" : url.toLowerCase();
            if (lower.startsWith("magnet:") || lower.startsWith("thunder:") || lower.startsWith("ed2k:")) {
                JSONObject torrent = new JSONObject();
                torrent.put("parse", 0);
                torrent.put("url", url);
                torrent.put("header", playHeader());
                SpiderDebug.log(TAG, "player 磁力/电驴地址交给宿主边下边播：%s", briefForLog(url));
                return torrent.toString();
            }
            if (lower.startsWith("ftp://")) {
                // 宿主其实有 ftp 能力：JianPian extractor 的 match 已含 "ftp"，它把地址交给
                // P2Pdox（P2PClass），由本机 http://127.0.0.1:port/ 代理出流 —— 边下边播、可拖进度。
                // Source.resolve 命中 extractor 后会把 parse 归 0，这里直接交出去。
                JSONObject ftp = new JSONObject();
                ftp.put("parse", 0);
                ftp.put("url", url);
                ftp.put("header", playHeader());
                SpiderDebug.log(TAG, "player ftp 地址交给宿主 P2Pdox 边下边播：%s", briefForLog(url));
                return ftp.toString();
            }
            if (lower.startsWith("ftps://")) {
                // FTPS 由宿主 Ftps extractor 接管：本机 FtpPlaybackProxy 用 FTPSClient 连服务器，
                // 暴露成 127.0.0.1 的 HTTP 直链，播放器按 Range 请求，服务器支持 REST 就能拖进度。
                JSONObject ftps = new JSONObject();
                ftps.put("parse", 0);
                ftps.put("url", url);
                ftps.put("header", playHeader());
                SpiderDebug.log(TAG, "player ftps 交宿主 FTP 代理播放：%s", briefForLog(url));
                return ftps.toString();
            }
            // 本地文件也是直链：规则可以把整段视频先落到本机再播。红果剧场这类规则在自己的
            // JS 里用 Packages.java.net.URL 下整段 mp4、内存解密、File.createTempFile 写盘，
            // 最后 `return 'file://' + path`。海阔本体对本地 scheme 一律当取流地址直接播，
            // 这里以前被 isHttpUrl 一刀切成「播放地址加载失败」——点了没反应，也看不出是规则给了本地文件。
            // 归为直链后地址原样交播放器（parse=0），不嗅探、不剥标记、不加头。
            if (isLocalPlayUrl(sniffUrl)) {
                if ("file".equalsIgnoreCase(schemeOf(sniffUrl))) {
                    String path = localPathOf(sniffUrl);
                    if (path != null && !new java.io.File(path).isFile()) {
                        // 规则写盘失败/文件被系统清掉：直说，别让播放器报一句无关的解析失败。
                        SpiderDebug.log(TAG, "player 本地文件不存在 path=%s", path);
                        return "";
                    }
                }
                JSONObject local = new JSONObject();
                local.put("parse", 0);
                local.put("url", sniffUrl);
                local.put("header", playHeader());
                SpiderDebug.log(TAG, "player 本地 %s 直接播：%s", schemeOf(sniffUrl), briefForLog(sniffUrl));
                return local.toString();
            }
            if (!isHttpUrl(sniffUrl)) {
                SpiderDebug.log(TAG, "player 取到的不是 http(s) 地址，不做嗅探兜底 flag=%s url=%s", flag,
                        sniffUrl == null ? "" : sniffUrl.substring(0, Math.min(120, sniffUrl.length())));
                return "";
            }
            // 音频文件也是「直链」：Host 的 SNIFFER 正则只列了 m3u8/mp4/mp3/m4a/aac 那几种，
            // flac/wav/ogg/opus/ape 一律不算视频，于是 .flac 被判成 parse=1 丢给 WebView 嗅探，
            // 30 秒后什么也拿不到。音乐模块的取流地址正是这类文件（解析：kuwo 的 .flac）。
            // 脚本解析出来的 http(s) 地址就是这一集的取流地址：本体拿到它直接播，
            // 不看扩展名。按扩展名判会把「/stream/xxx?ts=&sign=」这种没有后缀的音频/视频流
            // 判成网页丢去嗅探，30 秒后什么也拿不到（听书、部分短剧都是这种地址）。
            boolean direct = !sniffUrl.startsWith("hiker://")
                    && (com.fongmi.android.tv.utils.Sniffer.isVideoFormat(sniffUrl)
                    || com.fongmi.android.tv.utils.AudioUtil.isAudioUrl(sniffUrl)
                    || fromRule
                    || taggedDirect);
            JSONObject header = playHeader();
            // JSON 播放数据自带的请求头（{"headers":{…}} / {"headers":[{…}]}）优先级最高：
            // 这是规则针对这一集专门算出来的头，缺了站点直接拒。
            if (!TextUtils.isEmpty(playDataRaw)) {
                java.util.Map<String, String> playHeaders = PlayListParser.headersOf(playDataRaw);
                if (playHeaders != null) {
                    for (java.util.Map.Entry<String, String> entry : playHeaders.entrySet()) {
                        String key = entry.getKey();
                        String value = entry.getValue();
                        if (TextUtils.isEmpty(value)) continue;
                        try {
                            header.put(key, value);
                        } catch (Throwable e) {
                            SpiderDebug.log(TAG, "播放数据头写进播放头失败 key=%s msg=%s", key, e.getMessage());
                        }
                    }
                    SpiderDebug.log(TAG, "player 播放数据头 %s", playHeaders.keySet().toString());
                }
            }
            // 两种头来源命中与否要记下来：规则作者常把 Referer/Cookie 写在地址上，
            // 一旦取不到流，先看这里就能分出「规则没给头」还是「给了没解析出来」。
            SpiderDebug.log(TAG, "player 头来源 @headers=%d 个 %s；地址尾段头表=%d 个 %s", linkHeaders.size(),
                    linkHeaders.keySet().toString(),
                    suffixHeaders == null ? 0 : suffixHeaders.size(),
                    suffixHeaders == null ? "" : suffixHeaders.keySet().toString());
            for (java.util.Map.Entry<String, String> entry : linkHeaders.entrySet()) {
                // 空值 = 规则明确写了 `@Referer=`，语义是「不带这个头」，不能真发一个空 Referer
                if (TextUtils.isEmpty(entry.getValue())) {
                    SpiderDebug.log(TAG, "播放头 %s 为空，按规则语义不发", entry.getKey());
                    continue;
                }
                try {
                    header.put(entry.getKey(), entry.getValue());
                } catch (Throwable e) {
                    SpiderDebug.log(TAG, "@headers 写进播放头失败 key=%s msg=%s", entry.getKey(), e.getMessage());
                }
            }
            if (suffixHeaders != null && !suffixHeaders.isEmpty()) {
                for (java.util.Map.Entry<String, String> entry : suffixHeaders.entrySet()) {
                    if (TextUtils.isEmpty(entry.getValue())) {
                        SpiderDebug.log(TAG, "地址尾段头 %s 为空，按规则语义不发", entry.getKey());
                        continue;
                    }
                    try {
                        header.put(entry.getKey(), entry.getValue());
                    } catch (Throwable e) {
                        SpiderDebug.log(TAG, "header put fail key=%s msg=%s", entry.getKey(), e.getMessage());
                    }
                }
            }
            // 站点常把自己的取流代理包在外层：…/api/index.m3u8?m3u8=<真实直链>。
            // 代理端点挂着但没内容时，它照样回 200、content-length: 0，播放器只会报
            // 「Input does not start with the #EXTM3U header」——看起来像我们解析错了，其实是空响应体。
            // 所以先探一次：确认外层拿不到播放列表，才退到参数里的直链（不做无条件替换）。
            if (direct && sniffUrl.toLowerCase().contains("m3u8")) {
                String inner = innerMediaOf(sniffUrl);
                if (!TextUtils.isEmpty(inner) && !inner.equals(sniffUrl) && !isPlaylistAlive(sniffUrl, header)) {
                    SpiderDebug.log(TAG, "取流代理返回空内容，改用内层直链 inner=%s", inner);
                    sniffUrl = inner;
                    direct = com.fongmi.android.tv.utils.Sniffer.isVideoFormat(inner);
                }
            }
            SpiderDebug.log(TAG, "player flag=%s direct=%s headerCount=%d ua=%s url=%s", flag, String.valueOf(direct),
                    header.length(), header.optString("User-Agent"), sniffUrl);
            // 把真正交给播放器的头逐项记下来：取不到流时能一眼看出是缺 Referer/Cookie，
            // 还是地址本身被判成了「需要嗅探」（parse=1）却拿不到播放列表。
            StringBuilder hdr = new StringBuilder();
            java.util.Iterator<String> keys = header.keys();
            while (keys.hasNext()) {
                String k = keys.next();
                hdr.append(k).append('=').append(header.optString(k)).append("; ");
            }
            SpiderDebug.log(TAG, "player 交付 parse=%d url=%s headers=[%s]", direct ? 0 : 1, sniffUrl, hdr);
            JSONObject root = new JSONObject();
            root.put("parse", direct ? 0 : 1);
            root.put("url", sniffUrl);
            root.put("header", header);
            return root.toString();
    
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "playerContent 失败 id=%s err=%s\n%s", siteId, e.toString(),
                    android.util.Log.getStackTraceString(e));
            if (e instanceof Exception) throw (Exception) e;
            throw new RuntimeException(e);
        }
    }

    /**
     * 解析 {@code pics://图1&&图2&&…}：按 {@code &&} 拆成一组图片地址。
     *
     * <p>手册只规定「多张图片地址用 && 连接」，实测规则里还会出现 {@code //} 开头的协议相对地址，
     * 以及个别站点在单张图上挂 {@code ;{cookie@…}} 后缀的情况；这些都要还原成能直接加载的地址。
     * 非 http(s) 的项跳过（占位空串、脚本残留都会在这里被滤掉）。
     */
    private JSONArray picsOf(String picsUrl) {
        JSONArray list = new JSONArray();
        if (TextUtils.isEmpty(picsUrl)) return list;
        String body = picsUrl.substring("pics://".length());
        for (String part : body.split("&&")) {
            String item = part == null ? "" : part.trim();
            if (item.isEmpty()) continue;
            if (item.startsWith("//")) item = "https:" + item;
            // 尾部 {@code ;{cookie@…}} 这种头表要剥（它不是地址的一部分），但 @js= / @headers= /
            // @Referer= 这些 hiker 后缀必须原样带下去：漫画图是按行打乱的密文，地址上挂着解密脚本，
            // 这里把地址切干净就等于把「怎么解」丢了，阅读器只能显示错位的图。
            String head = com.fongmi.hiker.utils.HttpParser.getRealUrlFilterHeaders(HikerEngine.urlOfLink(item));
            String lower = head.trim().toLowerCase();
            if (!lower.startsWith("http://") && !lower.startsWith("https://") && !lower.startsWith("file://")) continue;
            int semi = item.indexOf(";{");
            list.put(semi > 0 ? item.substring(0, semi) : item);
        }
        return list;
    }

    // ---------------- 阅读（read/cartoon）通道 ----------------

    /**
     * 是不是阅读类规则。只有 {@code type=read/cartoon} 才启用正文通道：
     * 视频站（4K影视、FoFo、YTB）也走同一套 contents/detailLines，没有这个闸门就会被改判。
     */
    static boolean isReadRule(ArticleListRule rule) {
        if (rule == null) return false;
        String type = rule.getType() == null ? "" : rule.getType().trim().toLowerCase();
        return "read".equals(type) || "cartoon".equals(type);
    }

    /** 文本行（text_1 / text_center_1 …）：阅读类规则用它排目录的章节行。 */
    private static boolean isTextCol(String col) {
        return col != null && col.startsWith("text");
    }

    /**
     * 这一层有没有「下一页」。对齐 hiker {@code ArticleListFragment.onLoadMore}：
     * {@code if (!articleListRuleDTO.getUrl().contains("fypage")) { toast("没有下一页了哦！"); return; }}
     * ——规则地址里没有 {@code fypage} 占位符，就根本不存在第二页。
     */
    private boolean canPage(String ruleUrl) {
        return ruleUrl != null && ruleUrl.contains("fypage");
    }

    /**
     * 这一页和上一页是不是同一批内容。hiker 在追加前会拿 {@code dataStr} 跟首页/上一页比对，
     * 一样就不追加；宿主没有这层比对，规则不认页码时就会无限「翻」出同一页。
     * 签名只取本条目的 vod_id（其中已含标题与地址），一批条目的 hash + 数量足够判同。
     */
    private boolean sameAsLastPage(String key, JSONArray list) {
        if (list == null) return false;
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < list.length(); i++) {
            JSONObject vod = list.optJSONObject(i);
            sb.append(vod == null ? "" : vod.optString("vod_id")).append('\n');
        }
        String sig = list.length() + ":" + Integer.toHexString(sb.toString().hashCode());
        synchronized (PAGE_SIG) {
            java.util.Set<String> seen = PAGE_SIG.get(key);
            if (seen == null) {
                seen = new java.util.HashSet<>();
                PAGE_SIG.put(key, seen);
            }
            // 与「已经下发过的任意一页」比，不只比上一页：第 3 页退回第 1 页的内容同样要判到底。
            if (seen.contains(sig)) return true;
            seen.add(sig);
            return false;
        }
    }

    /** 这个 key 已经翻到底：后续要下一页直接按到底回，不再发请求。 */
    private boolean isPageEnd(String key) {
        return PAGE_NO_MORE.contains(key);
    }

    private void markPageEnd(String key, String why) {
        if (TextUtils.isEmpty(key)) return;
        PAGE_NO_MORE.add(key);
        SpiderDebug.log(TAG, "标记到底 key=%s 原因=%s", key, why);
    }

    /**
     * 同 key+页码 只放一个请求进去；返回 false 表示已有同页在跑，调用方按「没有更多」回。
     * 用时间戳而不是纯集合：异常路径漏了释放也不会把这个分类永久锁死。
     */
    private boolean enterFetch(String key, int page) {
        String k = key + "|" + page;
        long now = System.currentTimeMillis();
        Long prev = PAGE_INFLIGHT.putIfAbsent(k, now);
        if (prev == null) return true;
        if (now - prev < 60000L) return false;
        PAGE_INFLIGHT.put(k, now);
        return true;
    }

    private void exitFetch(String key, int page) {
        PAGE_INFLIGHT.remove(key + "|" + page);
    }

    /**
     * 阅读类（小说/期刊）目录层：只留章节行。
     *
     * <p>期刊的目录页里章节和排版件是挤在一起的：封面卡（{@code movie_1_vertical_pic_blur}，
     * 标题是刊名、desc 写「点我查看往期期刊」）、{@code rich_text} 的「目录」标题、
     * {@code ▶分区名} 分区标题（{@code text_1} + {@code hiker://empty}）。这些都不是章节，
     * 进列表就是一张张点不开的假条目。判据：
     * <ul>
     *   <li>排版件（按钮/富文本/空占位/图片地址）一律丢；</li>
     *   <li>页面上本来就有章节行（text_* 有地址）时，海报型条目也是装饰，丢掉——
     *       漫画这类整页都是图片章节的目录没有 text 行，就一个都不丢。</li>
     * </ul>
     */
    private List<ArticleList> readDirItems(List<ArticleList> items) {
        List<ArticleList> out = new ArrayList<>();
        if (items == null) return out;
        boolean hasText = false;
        for (ArticleList item : items) {
            if (item == null) continue;
            String url = item.getUrl() == null ? "" : item.getUrl().trim();
            if (isTextCol(item.getType()) && !isBlankUrl(url)) {
                hasText = true;
                break;
            }
        }
        int dropped = 0;
        for (ArticleList item : items) {
            if (item == null) continue;
            String url = item.getUrl() == null ? "" : item.getUrl().trim();
            String type = item.getType() == null ? "" : item.getType().trim();
            // 阅读目录里的 scroll_button 是「上一章/目录/换源」这类导航按钮，不是章节：
            // isDetailChrome 为了详情页的选集已经不再按 scroll_button 一刀切，这里补回来。
            boolean chrome = isDetailChrome(type, url) || type.toLowerCase().startsWith("scroll_button");
            // 本页可展开栏目 / 带 @rule= 的正文行：地址都是 hiker://empty，但都是内容，别按排版件丢掉。
            boolean keep = isExpandableSection(item) || isScriptedTextLeaf(item);
            if (chrome || (isBlankUrl(url) && !keep) || (hasText && isGridColType(type))) {
                dropped++;
                continue;
            }
            out.add(item);
        }
        if (dropped > 0) {
            SpiderDebug.log(TAG, "readDirItems 丢弃排版件/封面卡 %d 条，保留章节 %d 条", dropped, out.size());
        }
        return out;
    }

    /** 搜索入口卡片：规则的搜索框在列表里是一张大卡，标题就是「搜索」「搜」「请输入内容」这类。 */
    private boolean isSearchEntry(String title, String type) {
        if (TextUtils.isEmpty(title)) return false;
        // 片名叫「搜索」的真片子是剧集行（text_*），那种不能丢
        if (isTextCol(type)) return false;
        String t = title.replaceAll("[\\s·・:：]+", "");
        return "搜索".equals(t) || "搜".equals(t) || "搜索影片".equals(t) || "搜索内容".equals(t)
                || "请输入内容".equals(t) || "请输入关键字".equals(t) || "搜片".equals(t);
    }

    /**
     * 一页 items 里的正文文本；没有正文返回空串。
     *
     * <p>只看 {@code rich_text}：海阔把正文放在这个 col_type 里（HTML），标题/分区/按钮不带这个类型。
     * 再加长度门槛，避免把 {@code '目录'.big().bold()} 这种排版标题当正文。
     */
    private static String articleText(List<ArticleList> items) {
        if (items == null) return "";
        StringBuilder sb = new StringBuilder();
        for (ArticleList item : items) {
            if (item == null) continue;
            if (!"rich_text".equals(item.getType())) continue;
            String text = htmlToText(item.getTitle());
            if (TextUtils.isEmpty(text)) continue;
            if (sb.length() > 0) sb.append("\n\n");
            sb.append(text);
        }
        String out = sb.toString().trim();
        return out.length() >= READ_MIN_CHARS ? out : "";
    }

    /**
     * {@link #articleText} 的 HTML 形态：同样的选面（只看 {@code rich_text}）、同样的字数门槛，
     * 但交给阅读器的是「段落 + 插图」的 HTML，而不是把标签剥掉后的纯文本。
     *
     * <p>门槛必须继续用 {@link #htmlToText} 的字数判：它考的是「这一页像不像正文」，
     * 拿 HTML 长度去量，{@code '目录'.big().bold()} 这种排版标题带上标签也能过门槛。
     */
    private static String articleHtmlOf(List<ArticleList> items, String pageUrl) {
        if (items == null) return "";
        StringBuilder text = new StringBuilder();
        StringBuilder html = new StringBuilder();
        for (ArticleList item : items) {
            if (item == null) continue;
            if (!"rich_text".equals(item.getType())) continue;
            String plain = htmlToText(item.getTitle());
            if (TextUtils.isEmpty(plain)) continue;
            if (text.length() > 0) text.append("\n\n");
            text.append(plain);
            html.append(readerHtmlOf(item.getTitle(), pageUrl));
        }
        return text.toString().trim().length() >= READ_MIN_CHARS ? html.toString() : "";
    }

    /**
     * 章节页的正文：页里最长的那段富文本就是这一章的正文，**不设字数门槛**。
     *
     * <p>{@link #articleText} 的 {@link #READ_MIN_CHARS} 门槛是「这一页是不是正文页」的形态判据
     * （靠长度把 {@code '目录'.big().bold()} 这类排版标题排除掉），不能用它判「这一章有没有正文」：
     * 17K 修罗武神 目录里 17 条「通知/更新通知」是作者公告，正文只有十来个字
     * （日志实证 {@code readChapterText … items=4 textLen=0}），过了门槛就被当「没取到正文」，
     * 阅读器一片空白、翻页停在上一篇有字的章节上；本体照样显示这些公告（「今日更新，延迟到明日。」）。
     *
     * <p>取「最长的一段」而不是全部拼起来：章节页里字号 ± 这类控件也是 {@code rich_text}，
     * 拼进去会把 {@code (字号+)（字号-)} 塞到正文里。
     */
    private static ArticleList chapterItem(List<ArticleList> items) {
        if (items == null) return null;
        ArticleList best = null;
        int bestLen = -1;
        for (ArticleList item : items) {
            if (item == null) continue;
            String type = item.getType() == null ? "" : item.getType().trim();
            if (!"rich_text".equals(type) && !"long_text".equals(type)) continue;
            int len = htmlToText(item.getTitle()).length();
            if (len > bestLen) {
                bestLen = len;
                best = item;
            }
        }
        return best;
    }

    /** 章节正文的 HTML 形态（段落 + 插图），交给宿主阅读器。 */
    private static String chapterHtml(List<ArticleList> items, String pageUrl) {
        ArticleList item = chapterItem(items);
        return item == null ? "" : readerHtmlOf(item.getTitle(), pageUrl);
    }

    /**
     * 按页面结构认「一页到底的正文」，不依赖规则声明的 type。
     *
     * <p>为什么不只看 type：轻合集把每个子规则（type=read/cartoon）都经
     * {@code hiker://page/frameLoad?rule=<合集>} 派生出来，派生页的 type 继承的是合集主规则
     * （{@code type:tool}），于是正文页在宿主里既不是「阅读类」也不是「有内容」，会被
     * {@link #contents} 当控件列整页滤掉，界面上就是「解析失败」。规则本身的行为是清楚的：
     * 正文页只推「版头一行文本 + 字号行 + 一长段 rich_text」，没有海报、没有选集、没有线路。
     *
     * <p>判据（四条同时成立才算正文页，任何一条不成立就交回原来的目录判定）：
     * <ul>
     *   <li>页里最长的那段 {@code rich_text} 去掉标签后够长（≥ {@code minChars}：阅读类规则传 1，
     *       其余照旧 {@link #READ_MIN_CHARS}）；</li>
     *   <li>整页没有任何封面/海报（正文页没有图，详情页和目录页一定带图）；</li>
     *   <li>除富文本外，页面上最多只有**一个**可点条目；</li>
     *   <li>那一个可点条目是文本行、地址是一条真网页——本体就是拿它当版头、并在阅读时请求它取正文。</li>
     * </ul>
     * 视频详情页有封面和选集/线路，漫画详情页有整排章节行，都不会被改判成正文。
     */
    private static String articleBodyOf(List<ArticleList> items, int minChars) {
        ArticleList body = articleBodyItem(items, minChars);
        return body == null ? "" : htmlToText(body.getTitle());
    }

    /** {@link #articleBodyOf} 的 HTML 形态（段落 + 插图），选条与结构判据完全同一份。 */
    private static String articleBodyHtmlOf(List<ArticleList> items, String pageUrl, int minChars) {
        ArticleList body = articleBodyItem(items, minChars);
        return body == null ? "" : readerHtmlOf(body.getTitle(), pageUrl);
    }

    /** 「一页到底的正文」里那一段富文本条目；这一页不是正文页时返回 null（判据见 {@link #articleBodyOf}）。 */
    private static ArticleList articleBodyItem(List<ArticleList> items, int minChars) {
        if (items == null || items.isEmpty()) return null;
        ArticleList best = null;
        int bestLen = -1;
        for (ArticleList item : items) {
            if (item == null) continue;
            String type = item.getType() == null ? "" : item.getType().trim();
            if (!"rich_text".equals(type) && !"long_text".equals(type)) continue;
            int len = htmlToText(item.getTitle()).length();
            if (len > bestLen) {
                bestLen = len;
                best = item;
            }
        }
        if (bestLen < minChars) return null;
        int heads = 0;
        int plainHeads = 0;
        for (ArticleList item : items) {
            if (item == null) continue;
            String type = item.getType() == null ? "" : item.getType().trim();
            if ("rich_text".equals(type) || "long_text".equals(type)) continue;
            // 有封面的一页不是正文页：正文页整页没有图（海报/封面是详情页和目录页才有的东西）
            if (!TextUtils.isEmpty(cleanPicUrl(item.getPic()))) return null;
            String url = item.getUrl() == null ? "" : item.getUrl().trim();
            // 空地址的排版行（字号 ± 那种 chip 行）点了不跳转，不算可点条目。
            // 但「版头」可以就是一行没有地址的文本：胖大AV 的正文页写成
            // {@code '““””<font color=#FFA500>标题</font>'} + 一整段 rich_text，版头地址是
            // {@code hiker://empty}（正文已经在富文本里给全，不需要再回网页取一遍）。
            // 以前把这一行当排版件跳过，整页就只剩富文本 → heads=0 → 不认正文页 → 原生按目录出卡，
            // 页里两条全被判排版件，用户看到的就是「点进去什么也没有」。
            // 仍然只认一行、且必须是文本行：多出第二行就不是正文页，是列表页。
            if (isBlankChipUrl(url)) {
                if (isTextCol(type) && !TextUtils.isEmpty(htmlToText(item.getTitle()))) plainHeads++;
                continue;
            }
            if (heads == 0 && isTextCol(type) && isRealUrl(detailPageUrl(url))) {
                heads++;
                continue;
            }
            return null;
        }
        // 一条版头都没有时不敢认：那样的页多半是纯富文本的详情页（广告/公告），交回目录判定
        if (heads + plainHeads == 0) return null;
        // 版头只允许一条（有网页地址的那条 + 纯文本那条不会同时算进来，这里是兜底）
        if (heads + plainHeads > 1) return null;
        return best;
    }

    /**
     * 这一页是不是「一页到底的正文」：是就返回「段落 + 插图」的 HTML，不是返回空串。
     *
     * <p>给海阔视图用：点开一条文章/小说条目后，那一页只有「版头 + 一整段正文」，
     * 宿主要把正文交书架阅读器（{@code WebReaderActivity}），不能再渲染成一张网页——
     * 用户口径是「要用书架里的阅读器打开」，页面浮层里的一段字没有目录、不进书架、不留进度。
     *
     * <p>判据与原生详情（{@code detailContent}／{@code dirContent} 的正文分支）共用
     * {@link #articleBodyOf}：两处必须一个口径，否则同一页在原生是正文、在视图是目录。
     * 有可点章节行的页一律不算正文页 —— 那是目录（小说/漫画的详情）。
     *
     * <p>「这一页是不是正文」照旧用纯文本判（{@link #articleText}／{@link #articleBodyOf} 的字数门槛），
     * 只是真正递进阅读器的正文换成 HTML：阅读器本来就按 {@code looksLikeHtml} 走
     * {@code sanitizeHtml + innerHTML} 那条渲染路，插图（{@code <img>}）在白名单里。
     */
    public static String readBodyHtmlOfPage(List<ArticleList> items, ArticleListRule rule, String pageUrl) {
        if (items == null || items.isEmpty()) return "";
        String article = isReadRule(rule) ? articleText(items) : "";
        String html = isReadRule(rule) ? articleHtmlOf(items, pageUrl) : "";
        int minChars = bodyMinChars(rule);
        if (TextUtils.isEmpty(article) || TextUtils.isEmpty(html)) {
            String body = articleBodyOf(items, minChars);
            if (!TextUtils.isEmpty(body)) {
                article = body;
                html = articleBodyHtmlOf(items, pageUrl, minChars);
            }
        }
        if (TextUtils.isEmpty(article) || TextUtils.isEmpty(html)) return "";
        if (hasChapterRows(items, pageUrl)) return "";
        return html;
    }

    /**
     * 正文交给阅读器的最终形态：HTML（段落 + 插图）。
     *
     * <p>选面顺序与文字版（{@code chapterItem → articleText → articleBodyOf}）逐条对齐，
     * 差别只在输出：文字版用来判「这一页有没有正文」，HTML 版拿去渲染。
     * 插图不再降级成「[图片] 地址」一行 —— 用户口径是要在阅读器里直接看到正文里的图。
     */
    private static String bodyHtmlOf(List<ArticleList> items, String pageUrl) {
        String html = chapterHtml(items, pageUrl);
        if (!TextUtils.isEmpty(html)) return html;
        html = articleHtmlOf(items, pageUrl);
        if (!TextUtils.isEmpty(html)) return html;
        return articleBodyHtmlOf(items, pageUrl, READ_MIN_CHARS);
    }

    /**
     * 「一页到底的正文」的字数门槛：阅读类规则传 1（只看结构），其余照旧 {@link #READ_MIN_CHARS}。
     *
     * <p>{@link #READ_MIN_CHARS} 是「这一页像不像正文页」的**形态**判据（靠长度把
     * {@code '目录'.big().bold()} 这类排版标题排除掉），它不该拦「阅读类源的短章节」：
     * 17K 修罗武神 的作者公告章只有十来个字，卡在 200 字上就是「能读的源读不到、页里一片空」。
     * 阅读类规则本身已经声明了「这一页是正文」，形态判据只需排除「有封面/多个可点条目」那种页
     * （{@link #articleBodyItem} 里照旧要求无封面、可点条目 ≤1）。
     */
    private static int bodyMinChars(ArticleListRule rule) {
        return isReadRule(rule) ? 1 : READ_MIN_CHARS;
    }

    /**
     * 这一页有没有「能点开的一集/一话」。
     *
     * <p>用来区分「一页到底的正文」和「详情页里塞着正文样富文本的目录页」：漫画规则的详情页
     * 一定先推封面、标签、简介（都是 rich_text），再推章节行；只按「有没有长富文本」判，
     * 整部漫画就会被当成一篇正文，选集只剩一条。判据直接用 {@link #judgeDetail} 定一次身份，
     * 不另立一套「像不像章节」的正则，免得跟选集那边口径不一致。
     */
    private static boolean hasChapterRows(List<ArticleList> items, String pageUrl) {
        if (items == null || items.isEmpty()) return false;
        for (ArticleList item : items) {
            if (item == null) continue;
            String url = item.getUrl() == null ? "" : item.getUrl().trim();
            if (TextUtils.isEmpty(url) || url.startsWith("hiker://empty")) continue;
            if (!url.contains("@lazyRule=") && !url.contains("@rule=")
                    && !url.startsWith("http") && !url.startsWith("pics://")) continue;
            if (judgeDetail(item, pageUrl).role == DetailRole.EPISODE) return true;
        }
        return false;
    }

    /** 正文页的大标题（规则普遍写成 {@code '““””<h2>标题</h2>'}），取不到返回空串。 */
    private static String articleTitle(List<ArticleList> items) {
        if (items == null) return "";
        for (ArticleList item : items) {
            if (item == null) continue;
            String title = item.getTitle();
            if (TextUtils.isEmpty(title)) continue;
            String lower = title.toLowerCase();
            if (!lower.contains("<h1") && !lower.contains("<h2")) continue;
            String text = htmlToText(title);
            if (!TextUtils.isEmpty(text)) return text.split("\n")[0].trim();
        }
        return "";
    }

    /**
     * 正文 HTML → 阅读器能排版的纯文本。
     *
     * <p>换行按块级标签切；图片保留成「[图片] 地址」一行（阅读器是文本窗，图不会被拉下来，
     * 但至少要让人知道这里原本有插图、以及它的地址，不要凭空吞掉一整段）。
     */
    private static String htmlToText(String html) {
        if (TextUtils.isEmpty(html)) return "";
        String s = html.replaceAll("(?i)<br\\s*/?>", "\n")
                .replaceAll("(?i)</p\\s*>", "\n")
                .replaceAll("(?i)</div\\s*>", "\n")
                .replaceAll("(?i)</h[1-6]\\s*>", "\n")
                .replaceAll("(?i)<img[^>]*?src\\s*=\\s*[\"']([^\"']+)[\"'][^>]*>", "\n[图片] $1\n")
                .replaceAll("<[^>]+>", "");
        s = decodeEntities(s).replace('\u00a0', ' ');
        return s.replaceAll("[ \\t]+\\n", "\n")
                .replaceAll("\\n[ \\t]+", "\n")
                .replaceAll("\\n{3,}", "\n\n")
                .trim();
    }

    private static final java.util.regex.Pattern BODY_IMG_TAG =
            java.util.regex.Pattern.compile("(?i)<img\\b[^>]*>");

    /**
     * 正文 HTML → 交给阅读器的 HTML：**每行一段的 {@code <p>}，插图单独一段 {@code <p><img src="…"></p>}**。
     *
     * <p>为什么不是原样把富文本直接塞过去：规则的富文本里混着 {@code <font color>}、
     * {@code <a>}、内联样式这些阅读器一律不认的东西（{@code sanitizeHtml} 会把它们剥掉或拍平），
     * 原样递过去排版会散架；而且插图必须在这一步就转成「带请求头的地址」，见 {@link #readerImgLink}。
     *
     * <p>给出的 {@code <p>} 结构对两端都有用：滚动模式按 {@code .novel-html > *} 认段落；
     * 分页模式按 {@code div.children} 逐段量高（图单独一段，才能按页高缩放、不被裁掉）。
     */
    private static String readerHtmlOf(String html, String pageUrl) {
        if (TextUtils.isEmpty(html)) return "";
        StringBuilder out = new StringBuilder();
        java.util.regex.Matcher m = BODY_IMG_TAG.matcher(html);
        int last = 0;
        while (m.find()) {
            appendReaderText(out, html.substring(last, m.start()));
            String link = readerImgLink(imgSrcOf(m.group()), pageUrl);
            if (!TextUtils.isEmpty(link)) {
                out.append("<p><img src=\"").append(escapeAttr(link)).append("\"></p>");
            }
            last = m.end();
        }
        appendReaderText(out, html.substring(last));
        return out.toString();
    }

    /**
     * 一段富文本（不含 img）→ 一行一个 {@code <p>}；标签全剥掉，只留文字。
     *
     * <p>每段前面补两个全角空格：阅读器渲染 {@code .novel-html} 时不加 CSS 首行缩进
     * （{@code .novel-html p { text-indent:0 }}，因为 Legado 正文自带「　　」前缀，再叠 CSS 会变四格），
     * 我们这里不补，海阔小说就会整篇顶格，和同一台设备上的书源书版式不一致。
     * 先剥掉行首已有的空白/全角空格再加，避免规则自己写了缩进时变成四格。
     */
    private static void appendReaderText(StringBuilder out, String chunk) {
        if (TextUtils.isEmpty(chunk)) return;
        String s = chunk.replaceAll("(?i)<br\\s*/?>", "\n")
                .replaceAll("(?i)</?(p|div|h[1-6]|li|ul|ol|dl|dt|dd|blockquote|section|article|pre|"
                        + "table|thead|tbody|tr|td|th|figure|figcaption|center)\\b[^>]*>", "\n")
                .replaceAll("(?i)<hr\\b[^>]*>", "\n")
                .replaceAll("<[^>]+>", "");
        s = decodeEntities(s).replace('\u00a0', ' ');
        for (String line : s.split("\n")) {
            line = line.replaceAll("^[ \\t\\u3000]+", "").trim();
            if (line.isEmpty()) continue;
            out.append("<p>").append('\u3000').append('\u3000')
                    .append(escapeHtml(line)).append("</p>");
        }
    }

    /** 取 img 标签里的地址：先认 {@code src}，再认懒加载的 {@code data-src/data-original/data-lazy-src}。 */
    private static String imgSrcOf(String tag) {
        String[] order = {"(?i)\\bsrc\\s*=\\s*\"([^\"]*)\"", "(?i)\\bsrc\\s*=\\s*'([^']*)'",
                "(?i)\\bdata-src\\s*=\\s*\"([^\"]*)\"", "(?i)\\bdata-src\\s*=\\s*'([^']*)'",
                "(?i)\\bdata-original\\s*=\\s*\"([^\"]*)\"", "(?i)\\bdata-original\\s*=\\s*'([^']*)'",
                "(?i)\\bdata-lazy-src\\s*=\\s*\"([^\"]*)\"", "(?i)\\bdata-lazy-src\\s*=\\s*'([^']*)'",
                "(?i)\\bdata-url\\s*=\\s*\"([^\"]*)\"", "(?i)\\bdata-url\\s*=\\s*'([^']*)'"};
        for (String one : order) {
            java.util.regex.Matcher m = java.util.regex.Pattern.compile(one).matcher(tag);
            if (m.find() && !TextUtils.isEmpty(m.group(1))) return m.group(1).trim();
        }
        return "";
    }

    /**
     * 插图地址 → 阅读器能取到的地址。
     *
     * <p>三件事缺一不可：
     * <ol>
     *   <li>相对地址按这一页的网址补成绝对地址（规则里常见 {@code <img src="/up/1.jpg">}）；</li>
     *   <li>补 {@code @Referer=}（必要时连 {@code @User-Agent=}）：规则的图多半校验 Referer，
     *       WebView 里的 {@code <img>} 带不了头，只能靠宿主 {@code readerpic://} 那条带头的取图通道；</li>
     *   <li>规则自己写在地址上的 {@code @js=}/{@code @headers=}/{@code @Referer=} 一律保留，不重复追加。</li>
     * </ol>
     */
    private static String readerImgLink(String src, String pageUrl) {
        if (TextUtils.isEmpty(src)) return "";
        String u = src.trim().replaceAll("[\\r\\n\\t]", "");
        if (u.isEmpty()) return "";
        // data: 内联图阅读器白名单不放行（也不该放），直接丢掉
        if (u.regionMatches(true, 0, "data:", 0, 5)) return "";
        if (u.startsWith("//")) u = "https:" + u;
        String lower = u.toLowerCase();
        boolean hasScheme = lower.startsWith("http://") || lower.startsWith("https://")
                || lower.startsWith("file:") || lower.startsWith("hiker://") || lower.startsWith("readerpic:");
        String page = pageUrl == null ? "" : pageUrl.trim();
        if (!hasScheme && !TextUtils.isEmpty(page)) {
            String pageLower = page.toLowerCase();
            if (pageLower.startsWith("http://") || pageLower.startsWith("https://")) {
                try {
                    u = new java.net.URL(new java.net.URL(page), u).toString();
                    hasScheme = true;
                } catch (Throwable ignore) {
                    // 补不成绝对地址就原样交出去：宿主会按「取不到」处理，不能瞎拼一个假地址
                }
            }
        }
        if (!hasScheme) return "";
        // 规则自己带了任何一套头/脚本就不再补，免得把它的语义覆盖掉
        if (u.contains("@js=") || u.contains("@headers=") || u.contains("@Headers=")
                || u.contains("@Referer=") || u.contains("@User-Agent=")) return u;
        if (!TextUtils.isEmpty(page) && (page.startsWith("http://") || page.startsWith("https://"))) {
            u = u + "@Referer=" + page;
        }
        return u;
    }

    /** HTML 文本转义：正文里的 {@code <}、{@code >}、{@code &} 是字面字符，直接塞进 innerHTML 会被当标签。 */
    private static String escapeHtml(String text) {
        if (TextUtils.isEmpty(text)) return "";
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    /**
     * 属性值转义：只去掉会破坏 {@code src="…"} 的字符。
     *
     * <p>**不能把 {@code &} 转成 {@code &amp;}**：宿主在把这串正文交给阅读器之前，
     * 还要按原文字符串把 {@code <img src>} 换成 {@code readerpic://} 令牌（带 Referer/UA/@js），
     * 那里读的是字面量。转义了 {@code &}，Referer 里的 {@code ?a=1&amp;b=2} 会把 {@code &amp;}
     * 当成地址的一部分发出去。地址来自正则分组 {@code [^"]*}，本身不含引号，去掉引号就够安全。
     */
    private static String escapeAttr(String value) {
        if (TextUtils.isEmpty(value)) return "";
        return value.replace("\"", "%22").replaceAll("[\\r\\n\\t]", "");
    }

    /** 正文页条目：把「跑这一页拿正文」所需的地址与 extra 编进 vod_id。 */
    private String textIdOf(String title, String pageUrl, String extra, String pic) {
        return encode(TEXT_ID, title, pageUrl, extra, null, null, pic);
    }

    /**
     * 阅读类章节的正文：按条目自己的 {@code @rule=} 跑那一页（页面地址取 {@code @rule=} 之前一段）。
     *
     * <p>规则把「读这一章」写成一个页面模块（17K小说 的 {@code hiker://page/lazy}），
     * 模块里读 {@code MY_PARAMS.url} / {@code MY_URL} 去抓这一章的网页、push 出正文 rich_text。
     * 这里就是照它的原样跑一次，正文交给宿主阅读器。
     */
    private String readChapterText(String url) {
        int at = url.indexOf("@rule=");
        if (at <= 0) return "";
        String base = url.substring(0, at);
        ArticleListRule next = com.fongmi.hiker.engine.HikerEngine.ruleFromItem(rule(), url, null);
        if (next == null) {
            SpiderDebug.log(TAG, "readChapterText 构造章节页规则失败 url=%s", briefUrl(url));
            return "";
        }
        List<ArticleList> items = run(next, base);
        // 章节正文不设字数门槛：作者公告这类短章节（十来个字）也是正文，见 {@link #chapterItem}。
        // 交出去的是 HTML（段落 + 插图），阅读器按 looksLikeHtml 走 sanitizeHtml 那条渲染路。
        String text = bodyHtmlOf(items, base);
        SpiderDebug.log(TAG, "readChapterText url=%s items=%d len=%d textLen=%d", briefUrl(base),
                items == null ? 0 : items.size(), text.length(), htmlToText(text).length());
        return text;
    }

    /**
     * 跑正文页取正文：{@code hiker://page/xx} 走 pages 表，普通网址走该规则的 {@code detail_find_rule}。
     * 两者都取不到正文时返回空串（调用方按「没有正文」处理，不会静默给出空阅读页）。
     */
    private String readText(String id) {
        JSONObject payload = decode(id.substring(TEXT_ID.length()));
        if (payload == null) return "";
        String pageUrl = payload.optString("u");
        String extra = payload.optString("p");
        ArticleListRule base = rule();
        ArticleListRule next = HikerEngine.nextPage(base, pageUrl, extra);
        if (next == null) next = HikerEngine.ruleFromDetail(base, pageUrl, extra);
        if (next == null && pageUrl.contains("@rule=")) {
            // 条目写法是 {@code hiker://empty#…#@rule=<脚本>}：本体里它点开就是「跑这条脚本出一页正文」
            // （故事会一期展开后 push 出来的那 17 篇都是这样）。这类地址没有可抓的页面，
            // nextPage/ruleFromDetail 都建不出规则，必须按条目自己的 @rule 建，
            // 页面地址取 @rule= 之前那一段（localOnly，脚本自己 request 取正文）。
            next = HikerEngine.ruleFromItem(base, pageUrl, extra);
            if (next != null) pageUrl = pageUrl.substring(0, pageUrl.indexOf("@rule="));
        }
        if (next == null) {
            SpiderDebug.log(TAG, "readText 找不到正文页规则 url=%s", pageUrl);
            return "";
        }
        List<ArticleList> items = run(next, pageUrl);
        // 这一条已经是「目录里认定能读的正文行」，正文不设字数门槛：短篇/段子/作者公告都是正文。
        // 选面（章节 → 多段拼成一篇 → 结构判出来的正文页）与文字版逐条一致；
        // 递出去的是 HTML（段落 + 插图），阅读器与 dirContent 的兜底口径不受影响。
        String text = bodyHtmlOf(items, pageUrl);
        SpiderDebug.log(TAG, "readText url=%s items=%d len=%d textLen=%d", pageUrl,
                items == null ? 0 : items.size(), text.length(), htmlToText(text).length());
        return text;
    }

    /**
     * 取出「取流代理」地址里包着的真实直链：{@code ?m3u8=<地址>} / {@code ?url=<地址>} / {@code ?vid=<地址>}，
     * 且值本身看起来就是媒体地址。取不到返回空串。
     */
    private String innerMediaOf(String url) {
        if (TextUtils.isEmpty(url)) return "";
        int q = url.indexOf('?');
        if (q < 0) return "";
        for (String pair : url.substring(q + 1).split("&")) {
            int eq = pair.indexOf('=');
            if (eq <= 0) continue;
            String key = pair.substring(0, eq).trim().toLowerCase();
            if (!("m3u8".equals(key) || "url".equals(key) || "vid".equals(key) || "play".equals(key))) continue;
            String value = pair.substring(eq + 1).trim();
            try {
                value = java.net.URLDecoder.decode(value, "UTF-8");
            } catch (Throwable ignored) {
            }
            String lower = value.toLowerCase();
            if ((lower.startsWith("http://") || lower.startsWith("https://"))
                    && (lower.contains(".m3u8") || lower.contains(".mp4") || lower.contains(".flv"))) {
                return value;
            }
        }
        return "";
    }

    /**
     * 探一下播放列表地址是不是真给了内容：只读前 1KB，能读到 {@code #EXTM3U}/{@code #EXTINF} 才算活着。
     * 探测本身失败（超时、断网）时返回 true —— 探不出来就别擅自改地址，按原样交给播放器。
     */
    private boolean isPlaylistAlive(String url, JSONObject header) {
        try {
            java.util.Map<String, String> h = new java.util.HashMap<>();
            if (header != null) {
                java.util.Iterator<String> it = header.keys();
                while (it.hasNext()) {
                    String k = it.next();
                    String v = header.optString(k);
                    if (!TextUtils.isEmpty(v)) h.put(k, v);
                }
            }
            h.put("Range", "bytes=0-1023");
            java.util.Map<String, Object> op = new java.util.HashMap<>();
            op.put("headers", h);
            // 毫秒。以前这里写的是 8（按「秒」理解），HttpHelper 改成毫秒口径后这行会变成
            // 8ms 的连接超时，等于把播放列表探测直接废掉（永远超时 → 永远按「探不出来」原样播放）。
            op.put("timeout", 8000);
            String body = com.fongmi.hiker.service.parser.HttpHelper.fetch(url, op, null, (path, toHex, stream) -> false);
            String text = body == null ? "" : body.trim();
            boolean alive = text.startsWith("#EXTM3U") || text.startsWith("#EXT-X") || text.contains("#EXTINF");
            SpiderDebug.log(TAG, "播放列表探测 len=%d alive=%s url=%s", text.length(), String.valueOf(alive), url);
            return alive;
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "播放列表探测失败，按原样播放 url=%s err=%s", url, e.toString());
            return true;
        }
    }

    private ArticleListRule rule() {
        JSONObject raw = HikerSiteStore.rule(siteId);
        if (raw == null || raw.length() == 0) return null;
        try {
            ArticleListRule parsed = com.alibaba.fastjson.JSON.parseObject(raw.toString(), ArticleListRule.class);
            // 骨架字段全空 = 规则文件已经不可用（典型是只剩 lastUseTime 的空壳），
            // 这时按「没有规则」处理并留一条能看懂的日志，别让它表现成「站点正常但 0 条」。
            if (parsed != null && TextUtils.isEmpty(parsed.getUrl()) && TextUtils.isEmpty(parsed.getFind_rule())
                    && TextUtils.isEmpty(parsed.getClass_name()) && TextUtils.isEmpty(parsed.getClass_url())) {
                SpiderDebug.log(TAG, "rule 内容为空 id=%s keys=%d，需要重新导入这条规则", siteId, raw.length());
                return null;
            }
            // 记一次使用时间：$.getLastRules 靠它排序
            HikerSiteStore.touch(siteId);
            return parsed;
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "rule parse fail id=%s msg=%s", siteId, e.getMessage());
            return null;
        }
    }

    /** 分类列表：class_name/class_url 以 & 分隔；都没配时只给一个「首页」。 */
    private JSONArray classes(ArticleListRule rule) throws Exception {
        JSONArray result = new JSONArray();
        String names = rule.getClass_name();
        if (TextUtils.isEmpty(names)) return singleClass(rule);
        String[] split = names.split("&");
        for (int i = 0; i < split.length; i++) {
            JSONObject item = new JSONObject();
            item.put("type_id", String.valueOf(i));
            item.put("type_name", split[i]);
            result.put(item);
        }
        return result;
    }

    /** 规则没分分类时的唯一分类：用规则名，首页/推荐内容都挂它下面。 */
    private JSONArray singleClass(ArticleListRule rule) throws Exception {
        JSONArray result = new JSONArray();
        JSONObject home = new JSONObject();
        home.put("type_id", "0");
        home.put("type_name", TextUtils.isEmpty(rule.getTitle()) ? "首页" : rule.getTitle());
        result.put(home);
        return result;
    }

    /** 这条规则上一次给出的分类栏（与 rule.json 同目录的 home.json）。没有就返回空数组。 */
    private JSONArray rememberedHomeClasses() {
        try {
            JSONObject cached = HikerSiteStore.homeCache(siteId);
            JSONArray classes = cached == null ? null : cached.optJSONArray("class");
            return classes == null ? new JSONArray() : classes;
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "rememberedHomeClasses 读取失败 id=%s err=%s", siteId, e.toString());
            return new JSONArray();
        }
    }

    private JSONObject rememberedHomeFilters() {
        try {
            JSONObject cached = HikerSiteStore.homeCache(siteId);
            return cached == null ? null : cached.optJSONObject("filters");
        } catch (Throwable e) {
            return null;
        }
    }

    /** 记下这次真的算出来的分类栏与筛选；分类栏少于 2 项时不动缓存（那只是兜底，不是规则给的分类）。 */
    private void rememberHomeClasses(JSONArray classes, JSONObject filters) {
        try {
            JSONObject cached = new JSONObject();
            cached.put("class", new JSONArray(classes.toString()));
            if (filters != null && filters.length() > 0) cached.put("filters", new JSONObject(filters.toString()));
            // 内容没变就不落盘：首页每次进站都会走到这里，没必要反复覆写同一个文件。
            JSONObject previous = HikerSiteStore.homeCache(siteId);
            if (previous != null && previous.length() > 0 && previous.toString().equals(cached.toString())) return;
            HikerSiteStore.saveHomeCache(siteId, cached);
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "rememberHomeClasses 写入失败 id=%s err=%s", siteId, e.toString());
        }
    }

    /**
     * 把控件按 {@code blank_block} 切成视觉上的行。
     *
     * <p>规则就是用它分行的（每组控件后面 push 一个 blank_block），所以行是规则自己给的边界，
     * 不需要猜。分行的意义在于：同一行里才存在「组名 + 选项」的关系，
     * 跨行套用会把上一行的组名安到下一行的分类头上。
     */
    private static List<List<ArticleList>> controlRows(List<ArticleList> items) {
        List<List<ArticleList>> rows = new ArrayList<>();
        if (items == null) return rows;
        List<ArticleList> row = new ArrayList<>();
        for (ArticleList item : items) {
            if (item == null) continue;
            String col = item.getType() == null ? "" : item.getType();
            if ("blank_block".equals(col)) {
                if (!row.isEmpty()) {
                    rows.add(row);
                    row = new ArrayList<>();
                }
                continue;
            }
            // flex_button 也是 chip：麦田影院的分类行是 7 个 flex_button（前面一个 input 搜索框、
            // 后面一个 blank_block），只认 scroll_button 时这一整行认不出来，7 个分类按钮
            // 既进不了分类栏，又当普通卡片渲染成一排彩色方块。
            if (!"scroll_button".equals(col) && !"flex_button".equals(col)) {
                // 内容条目也是行边界：导航行后面紧跟的是一排海报，中间没有 blank_block，
                // 不断开就会把「导航 + 第一组筛选」并成一行，组名和分类全部错位。
                if (!row.isEmpty()) {
                    rows.add(row);
                    row = new ArrayList<>();
                }
                continue;
            }
            // 空地址的 chip 不能一律丢：筛选组的名字（UI.tag）与当前取值（UI.chip 选中态）
            // 都是空地址，有的源写 hiker://empty，有的源直接写空串。把空串也丢掉，这一行就没有组名了，
            // 于是类型/地区/年份/排序四行一起被当成站点层（日志 `筛选 组=2 站点:21`，两排选项混在一个组、
            // 同一组里出现两个「全部」）。只丢既没地址又没标题的真空项。
            if (TextUtils.isEmpty(item.getUrl()) && TextUtils.isEmpty(cleanTitle(item.getTitle()))) continue;
            row.add(item);
        }
        if (!row.isEmpty()) rows.add(row);
        return rows;
    }

    // ================================================================================================
    // 控件行判据中心：一行是什么「角色」只在这里判一次，别处只读结果。
    //
    // 以前「这一行是站点/分类/筛选/状态」分散在 pickClassRow、chipFilterGroups 第②段、
    // stateChipRowReject、siteLayerRows/subChipRows 四处各判一份，同一页能给出相反的答案
    // （Av大聚合：一处判「站点行是站点层，不进筛选」，另一处照样把它做成「站点：」筛选组，
    // 大类又落到分类行上）。判据只留一份 + 一个固定的优先级，冲突就没有了。
    // ================================================================================================

    /** 控件行的角色：渲染、筛选、大类三处都只读这一份判定。 */
    enum RowRole {
        MODULE,   // 整行 icon 大类切换卡：切整页模块，层级在站点之上
        SITE,     // 站点/平台层：行首组名是站点类词、整行写同一个字面量变量键、或含 ⇄ 切换器
        CLASS,    // 分类栏/子类：行首组名是「分类」，或无组名的并列 chip 行
        DIM,      // 带组名的筛选维度组（类型/地区/年份/排序…，或组名夹在行中间的真筛选组）
        STATE,    // 无组名、同基址、点哪项都在本页重算的状态 chip 行（本页 tab / 榜单档位）
        SWITCHER, // 单按钮 ⇄：站点层的展开入口，本身不构成大类
        IGNORE    // 认不出、也不该收的行
    }

    /** 一行的判定结果：角色、组名、选中项下标、依据（日志只报这一处）。 */
    static final class CtrlRow {
        final int index;
        final List<ArticleList> items;
        RowRole role = RowRole.IGNORE;
        String label = "";
        int selected = -1;
        String why = "";

        CtrlRow(int index, List<ArticleList> items) {
            this.index = index;
            this.items = items;
        }
    }

    /** 一页的控件行判定结果，以及按固定优先级定下来的「大类」那一行。 */
    static final class CtrlPlan {
        final List<CtrlRow> rows = new ArrayList<>();
        CtrlRow bar;
        /** 页首那一条并列 chip 行的下标（本体里分类栏就在列表最上面）。 */
        int firstNav = -1;
        /** 这一页有没有 ⇄ 切换器（有的页面，整行同一变量键的那一行是平台枚举，不是分类栏）。 */
        boolean switcherPage;

        CtrlRow rowOf(List<ArticleList> items) {
            for (CtrlRow row : rows) if (row.items == items) return row;
            return null;
        }
    }

    /** 一页只算一次：同一份 items 的后续调用直接复用（行不会在两次调用之间换角色）。 */
    private List<ArticleList> planItems;
    private CtrlPlan planCache;

    private CtrlPlan plan(List<ArticleList> items) {
        if (items != null && items == planItems && planCache != null) return planCache;
        CtrlPlan result = new CtrlPlan();
        List<List<ArticleList>> rows = controlRows(items);
        // 先定位页首那条并列 chip 行：本体把分类栏放在列表最上方，这是结构事实，
        // 不是「谁分高谁当大类」的猜测，所以先算出来再交给行判定用。
        int nav = -1;
        for (int i = 0; i < rows.size(); i++) {
            List<ArticleList> row = rows.get(i);
            if (row == null || row.size() < 3) continue;
            if (pageEntryCount(row) < 3) continue;
            nav = i;
            break;
        }
        result.firstNav = nav;
        for (List<ArticleList> row : rows) {
            if (row == null) continue;
            if (hasSwitcher(row) || (row.size() == 1 && isSwitcherChip(row.get(0)))) {
                result.switcherPage = true;
                break;
            }
        }
        int index = 0;
        for (List<ArticleList> row : rows) result.rows.add(classifyRow(index++, row, nav, result.switcherPage));
        result.bar = pickBar(result);
        planItems = items;
        planCache = result;
        if (SpiderDebug.isEnabled()) {
            for (CtrlRow row : result.rows) {
                SpiderDebug.log(TAG, "控件行 #%d 项=%d 角色=%s 组名=%s 选中=%d 依据=%s%s",
                        row.index, row.items.size(), row.role,
                        TextUtils.isEmpty(row.label) ? "-" : row.label,
                        row.selected, row.why, result.bar == row ? " ← 大类" : "");
            }
        }
        return result;
    }

    /**
     * 一行的角色判定：唯一的判据入口，只读这一行的结构，不看站点名。
     *
     * <p>评分制：每条判据给某个角色加分，得票最高的角色就是这一行的身份；同分按 {@link RowRole}
     * 的声明顺序（前面的层级更高）。这样「多条判据同时说得通」不会再由 if/else 的书写先后偶然决定，
     * 强弱关系全写在分值上，一处可核对。
     *
     * <p>分值都来自实际修过的冲突（括号里是对应的形态）：
     * 组名是站点类词（「站点：蕾丝/YTB」）、整行写同一个字面量变量键（短剧 ⇄ 展开的平台枚举）、
     * 含 ⇄ 切换器（聚合类小程序）、组名是分类（同一页站点下面的子类）、组名夹在行中间（真筛选组）、
     * 同基址重算本页（听书/音乐的 tab、榜单档位）、updateItem 改状态（排序类按钮）。
     */
    private CtrlRow classifyRow(int index, List<ArticleList> row) {
        return classifyRow(index, row, -1, false);
    }

    private CtrlRow classifyRow(int index, List<ArticleList> row, int firstNav, boolean pageSwitch) {
        CtrlRow cr = new CtrlRow(index, row);
        if (row == null || row.isEmpty()) return cr;
        cr.selected = selectedIndexOf(row);
        int tagAt = filterTagIndex(row);
        if (tagAt == 0) cr.label = cleanTitle(row.get(0).getTitle());
        boolean single = row.size() == 1;
        boolean switcher = single && isSwitcherChip(row.get(0));
        boolean classLabel = cr.label.contains("分类") || cr.label.contains("分類");
        int[] score = new int[RowRole.values().length];
        String[] basis = new String[RowRole.values().length];
        int[] top = new int[RowRole.values().length];

        // 模块行：整行 icon 切模块（聚合类小程序的 影视/音乐/听书/短剧/直播），层级在站点之上。
        if (isModuleRow(row)) credit(score, basis, top, RowRole.MODULE, 200, "整行 icon 大类切换卡");

        // 站点/平台层：三种写法都出自规则。
        if (tagAt == 0 && isSiteLayerLabel(cr.label)) credit(score, basis, top, RowRole.SITE, 180, "行首组名=站点层");
        // 整行写同一个变量键有两种：短剧那种「⇄ 展开平台枚举」（站点层），和分类栏本身。
        // 页面里另有 ⇄ 才算平台枚举 —— 分类栏点哪项都只是换大类，不会带 ⇄ 展开。
        // 单按钮不算一层：规则里「展开/收起」这类折叠按钮也写变量、也只有一个，
        // 以前它靠这条判据拿了 160 分当上大类，翻过页回来时整页只剩它 + 分类栏两行，
        // 大类就成了「展开」，分类和筛选一起消失。
        if (tagAt < 0 && !single && !TextUtils.isEmpty(rowVarKey(row)))
            credit(score, basis, top, RowRole.SITE, pageSwitch ? 165 : 100,
                    pageSwitch ? "整行同一变量键(同页有⇄，平台枚举)" : "整行同一变量键(同页无⇄)");
        if (!single && hasSwitcher(row)) credit(score, basis, top, RowRole.SITE, 150, "含 ⇄ 平台切换器");
        if (switcher) credit(score, basis, top, RowRole.SITE, 60, "单按钮 ⇄（站点层入口）");

        // 分类层：组名写着「分类」，或无组名的并列 chip 行（动态分类封装就是这个形状）。
        if (tagAt == 0 && classLabel) credit(score, basis, top, RowRole.CLASS, 175, "行首组名=分类");
        if (tagAt < 0 && !single) credit(score, basis, top, RowRole.CLASS, 90, "无组名的并列 chip 行");
        // 页首那条并列 chip 行就是分类栏：本体把分类栏渲染在列表最上方，这一行点哪项都在本页重算
        // 也照样是「换大类」，不是页内状态切换（4K影视的 精选推荐/电影/剧集/综艺/动漫 曾被判成状态行，
        // 结果它既没当分类、也没挂上筛选）。
        if (index == firstNav && index >= 0 && tagAt < 0 && !single)
            credit(score, basis, top, RowRole.CLASS, 70, "页首导航行(分类栏在最上面)");

        // 维度组：组名夹在行中间的是真筛选组；行首是维度词的也是。
        if (tagAt > 0) credit(score, basis, top, RowRole.DIM, 170, "组名夹在行中间(真筛选组)");
        if (tagAt == 0 && !isSiteLayerLabel(cr.label) && !classLabel)
            credit(score, basis, top, RowRole.DIM, 165, "行首组名=筛选维度");

        // 本页状态行：无组名、同基址、点哪项都在本页重算。
        if (tagAt < 0 && !single && pageEntryCount(row) >= 2 && sameBaseRow(row))
            credit(score, basis, top, RowRole.STATE, 120, "同基址、点哪项都在本页重算");

        // 单按钮 ⇄：站点层的展开入口，本身不当大类。
        if (switcher) credit(score, basis, top, RowRole.SWITCHER, 130, "单按钮 ⇄ 站点层入口");

        // 排不进任何一层的行：分照算，日志里能看出为什么被扔。
        if (hasStateChip(row)) credit(score, basis, top, RowRole.IGNORE, 190, "状态选择行(updateItem 改状态)");
        if (single && !switcher) credit(score, basis, top, RowRole.IGNORE, 120, "单条控件不成行");
        if (tagAt < 0 && !single && pageEntryCount(row) < 2) credit(score, basis, top, RowRole.IGNORE, 110, "可点项不足");

        // 有选中项的行更像分类栏那一层（规则用选中态标「这一行是当前层」）。
        if (cr.selected >= 0) {
            score[RowRole.SITE.ordinal()] += 8;
            score[RowRole.CLASS.ordinal()] += 8;
            score[RowRole.STATE.ordinal()] += 8;
        }

        RowRole best = RowRole.IGNORE;
        int bestScore = 0;
        for (RowRole role : RowRole.values()) {
            int value = score[role.ordinal()];
            if (value > bestScore) {
                bestScore = value;
                best = role;
            }
        }
        cr.role = best;
        cr.why = bestScore <= 0 ? "无判据命中"
                : (basis[best.ordinal()] == null ? "-" : basis[best.ordinal()]) + "(分=" + bestScore + ")";
        return cr;
    }

    /** 给某个角色加分，并记下这一票的依据（只留分值最高的那一票 → 日志里是「最强依据(分)」）。 */
    private static void credit(int[] score, String[] basis, int[] top, RowRole role, int points, String why) {
        int i = role.ordinal();
        score[i] += points;
        if (points > top[i]) {
            top[i] = points;
            basis[i] = why;
        }
    }

    /** 同一套计分，索引换成详情条目角色（两套角色各自一份 score 数组，互不干扰）。 */
    private static void credit(int[] score, String[] basis, int[] top, DetailRole role, int points, String why) {
        int i = role.ordinal();
        score[i] += points;
        if (points > top[i]) {
            top[i] = points;
            basis[i] = why;
        }
    }

    /**
     * 大类那一行也走评分：站点 100 > 分类 80 > 本页状态行 60，带选中项的各加 10。
     *
     * <p>层级就是规则自己写的：站点是这一层的名字（「站点：蕾丝/YTB」），它下面的分类才是子类；
     * 没有站点行时，分类行才顶上来当大类。模块/维度组/单按钮 0 分，永远不当大类
     * （否则分类栏会变成一个「⇄」按钮或一排「类型/地区」）。
     */
    private CtrlRow pickBar(CtrlPlan plan) {
        CtrlRow pick = null;
        int pickScore = 0;
        for (CtrlRow row : plan.rows) {
            int value = barScore(row);
            if (value > pickScore) {
                pickScore = value;
                pick = row;
            }
        }
        if (pick == null || pick.items.isEmpty()) return null;
        if (pick.role == RowRole.STATE) {
            // 「展开/收起/筛选」这类动作按钮长得和分类 chip 一样，不能兜底成大类。
            String only = chipName(pick.items.get(0).getTitle());
            if (only.contains("展开") || only.contains("收起") || only.contains("筛选")) return null;
        }
        return pick;
    }

    private static int barScore(CtrlRow row) {
        // 大类是一层导航，至少得有两个选项并列；单按钮（展开/收起/换仓）不是一层。
        if (row.items == null || row.items.size() < 2) return 0;
        int base;
        switch (row.role) {
            case SITE: base = 100; break;
            case CLASS: base = 80; break;
            case STATE: base = 60; break;
            default: return 0;
        }
        return row.selected >= 0 ? base + 10 : base;
    }

    /** 行内当前选中项的下标：底色/引号标记/标题符号三条路，都是规则自己的表态。 */
    private static int selectedIndexOf(List<ArticleList> row) {
        if (row == null) return -1;
        boolean trustBg = rowTrustBg(row);
        for (int i = 0; i < row.size(); i++) {
            ArticleList item = row.get(i);
            if (isChipSelected(item, trustBg) || hasTitleMark(item)) return i;
        }
        return -1;
    }

    /** 标题两端带状态标记（““””/‘‘’’/✓ 这类，含规则自己拼的公共前缀）：剥掉标记后与原文不同就是。 */
    private static boolean hasTitleMark(ArticleList item) {
        if (item == null) return false;
        String raw = stripHtml(item.getTitle() == null ? "" : item.getTitle()).trim();
        if (TextUtils.isEmpty(raw)) return false;
        return !stripTitleMarks(raw).trim().equals(raw);
    }

    /** 一行在本次判定里的角色（拿不到缓存就用同一个 classifyRow 再算，答案不会分叉）。 */
    private CtrlRow roleOfRow(List<ArticleList> row) {
        CtrlPlan cached = planCache;
        if (cached != null) {
            CtrlRow found = cached.rowOf(row);
            if (found != null) return found;
        }
        return classifyRow(-1, row);
    }


    /**
     * 详情页的线路分组标题：{@code {title:'▶ 云播资源 [共 10 集]', url:'hiker://empty', col_type:'text_1'}}
     * 或 {@code {title:'▶ z360m3u8 共11集', …}}。
     *
     * <p>海阔详情页的线路不是一条线路 chip，而是一个纯文本标题，后面跟着这一条线路的剧集按钮。
     * 以前宿主把标题当排版本丢掉，线路名只能用默认值，播放页就变成「线路1」。
     * 判据全部来自规则本身：文本类 col_type + 空地址 + 标题尾部「共 N 集」。
     *
     * <p>括号可有可无：规则写分组标题的两种写法都真实存在——全能影视是
     * {@code 「云播资源 [共 10 集]」}，咸鱼影视是 {@code 「▶ z360m3u8 共11集」}（不带括号）。
     * 只认带括号的那种，咸鱼这类站的多条线路就全被塞进第一条，播放页只剩「线路1」
     * 且各线路的集混在一起（日志实证：detail 只出一行线路、集数等于所有线路之和）。
     * 尾部必须是 {@code 共 N 集}（不在中间），避免把简介里的「全剧共 40 集」当线路名。
     */
    private static final java.util.regex.Pattern GROUP_TITLE = java.util.regex.Pattern.compile(
            "^[\\s▶▷►▪•·\\-—]*([^\\[〔(（]+?)\\s*(?:"
                    + "[\\[〔(（]\\s*(?:共|全)?\\s*\\d+\\s*[集話话](?:全|完)?\\s*[\\]〕)）]"
                    + "|(?:共|全)\\s*\\d+\\s*[集話话](?:全|完)?)\\s*$");

    /**
     * 从 {@code index} 往前找最近的一条线路分组标题，返回组名；没有就返回 null。
     *
     * <p>海阔视图点某一集时，宿主拿到的只是一整页条目，线路名要靠「这一集上面最近的那个分组标题」
     * 反推——这正是海阔详情页的排版结构（标题 + 该组剧集）。没有这层，播放页永远只显示「线路1」。
     */
    public static String lineNameAt(List<ArticleList> items, int index) {
        if (items == null || items.isEmpty()) return null;
        int from = Math.min(index, items.size() - 1);
        for (int i = from; i >= 0; i--) {
            String name = groupTitleOf(items.get(i));
            if (name != null) return name;
        }
        return null;
    }

    /** 这一项是线路分组标题时返回组名，否则返回 null。 */
    static String groupTitleOf(ArticleList item) {
        if (item == null) return null;
        String type = item.getType() == null ? "" : item.getType().toLowerCase();
        if (!type.contains("text")) return null;
        // long_text 是详情页的正文块（剧情简介/演员表），不是线路标题：简介里也常写
        // 「全剧共 40 集」这种句子，只按尾部格式认就会把正文块当成一条线路名。
        if (type.contains("long_text")) return null;
        String url = item.getUrl() == null ? "" : item.getUrl().trim();
        if (!TextUtils.isEmpty(url) && !url.startsWith("hiker://empty")) return null;
        String title = stripHtml(item.getTitle()).trim();
        if (TextUtils.isEmpty(title)) return null;
        // 只在短标题上认：正文块（剧情简介、演职人员）里也常写「全剧共 40 集」，
        // 尾部格式一匹配就会把一整段简介变成一条线路名。
        if (title.length() > 24) return null;
        java.util.regex.Matcher m = GROUP_TITLE.matcher(title);
        if (!m.matches()) return null;
        String name = m.group(1).trim();
        return TextUtils.isEmpty(name) ? DEFAULT_LINE : name;
    }

    /**
     * 按线路分组标题把详情页切段，每段一条线路，线路名取标题里的真名。
     *
     * <p>规则多线路时是一串「标题 + 剧集」重复出现；只有一条线路时同样有这个标题（本体也照样显示它），
     * 所以这里不区分单/多线路，有标题就用标题。某个分组一段剧集都没跑出来时，它不出现，
     * 但日志会记一条，方便对着本体核。
     */
    public static List<PlayListParser.Line> groupedLines(List<ArticleList> items) {
        List<PlayListParser.Line> lines = new ArrayList<>();
        if (items == null || items.isEmpty()) return lines;
        String name = null;
        List<ArticleList> bucket = new ArrayList<>();
        for (ArticleList item : items) {
            String group = groupTitleOf(item);
            if (group != null) {
                flushGroup(lines, name, bucket);
                name = group;
                bucket = new ArrayList<>();
                continue;
            }
            if (name != null) bucket.add(item);
        }
        flushGroup(lines, name, bucket);
        return lines;
    }

    private static void flushGroup(List<PlayListParser.Line> lines, String name, List<ArticleList> bucket) {
        if (name == null || bucket.isEmpty()) return;
        PlayListParser.Line line = toLine(name, bucket);
        if (line == null) {
            SpiderDebug.log(TAG, "分组标题「%s」下没有剧集，跳过", name);
            return;
        }
        lines.add(line);
    }

    /**
     * 记住这一页里的「下一页」按钮。
     *
     * <p>判据是文案：海阔的规则里翻页就是一个 {@code UI.flex_button('下一页', '...')} 或
     * {@code UI.chip}，没有统一的 col_type 可以用。只认「下一页 / 下页 / 下一頁 / 下一页 ›」这类完整文案，
     * 不做模糊匹配，避免把「下一页第2集」这类剧集误认成翻页。
     */
    private void rememberNextPage(List<ArticleList> items, String key) {
        if (items == null || TextUtils.isEmpty(key)) return;
        for (ArticleList item : items) {
            if (item == null) continue;
            String title = chipName(item.getTitle());
            if (TextUtils.isEmpty(title)) continue;
            // 文案不只有「下一页」三个字：全能影视这种是「下一页 ▶ [第 2 页 / 共 389 页]」，
            // 规则会在后面拼页码与总数，所以只能按前缀认，不能整串相等。
            String name = title.replaceAll("[\\s›»>→]", "");
            // 翻页按钮的文案不止「下一页」：常见还有「加载更多」「查看更多」，也有只写「更多」或什么都不写、
            // 靠往下翻的。只认这几类短文案，长标题（「下一页第2集」这种剧集名）不命中。
            String lower = name.toLowerCase();
            boolean next = name.startsWith("下一页") || name.startsWith("下页") || name.startsWith("下一頁")
                    || lower.startsWith("next")
                    || name.startsWith("加载更多") || name.startsWith("載入更多")
                    || name.startsWith("查看更多") || name.startsWith("上拉加载") || name.startsWith("点击加载")
                    || name.equals("更多") || name.equals("加载")
                    || lower.startsWith("loadmore") || lower.startsWith("load more");
            if (!next) continue;
            String url = item.getUrl() == null ? "" : item.getUrl().trim();
            if (TextUtils.isEmpty(url) || !isClickableControl(item)) continue;
            NEXT_URL_CACHE.put(key, url);
            // 又看到下一个「下一页」按钮，说明这个分类确实还能往下翻：解除之前记的到底标记。
            PAGE_NO_MORE.remove(key);
            SpiderDebug.log(TAG, "记录下一页按钮 key=%s url=%s", key, briefUrl(url));
            return;
        }
        NEXT_URL_CACHE.remove(key);
    }

    /** 这个控件点下去会不会真的执行脚本。选中态 chip 与组名都是 {@code hiker://empty}，点了不办事。 */
    private boolean isClickableControl(ArticleList item) {
        if (item == null) return false;
        String url = item.getUrl() == null ? "" : item.getUrl();
        return url.contains("@lazyRule=") || url.contains("@rule=");
    }

    /**
     * 空控件地址：{@code hiker://empty} 及其带 #标签 的变体，等于「点了不跳转」。
     *
     * <p>带脚本的不算空。规则常拿 {@code hiker://empty#noLoading#@lazyRule=…} 当壳，
     * 点下去由脚本改 MyVar 再 refreshPage——全能影视、河豚的分类和翻页都是这种写法。
     * 以前把带脚本的也判成空，等于「点分类」这一步整个不执行，
     * 表现就是每个分类的内容都和当前页一模一样、也翻不动页。
     */
    private static boolean isBlankChipUrl(String url) {
        if (TextUtils.isEmpty(url)) return true;
        String u = url.trim();
        if (u.contains("@lazyRule=") || u.contains("@rule=")) return false;
        return "hiker://empty".equals(u) || u.startsWith("hiker://empty#") || u.startsWith("hiker://empty?");
    }

    /**
     * 这一项是不是海阔的「筛选组名」。
     *
     * <p>判据来自海阔 UI 库本身，不靠位置也不靠字样：规则里的组名是 {@code UI.tag(label)} 生成的，
     * 它恒为 {@code {url:'hiker://empty', col_type:'scroll_button', extra:{textSize:14}}}；
     * 而选项是 {@code UI.chip(...)} 生成的，extra 除了 textSize 还会带选中态 {@code backgroundColor}
     * 或规则自定义键（如 {@code cls:'jj_nav'}），地址也是点击脚本。
     *
     * <p>以前靠「行首不可点 + 后面有可点」判组名，海阔把**当前选中分类**的 url 也置成 hiker://empty，
     * 于是选中项排在行首时整行被当成筛选组：分类栏消失，同时导航行被当成一组筛选（组名「精选推荐」，
     * 选项是电影/剧集/…）。按 extra 判就没有这个歧义。
     */
    private boolean isFilterTag(ArticleList item) {
        if (item == null || isClickableControl(item)) return false;
        if (!isBlankChipUrl(item.getUrl())) return false;
        // 「展开/筛选」这类整行动作按钮和规则自带的「收藏」也是不可点的空地址 chip，
        // 但它们不是筛选组的名字。不排除掉的话，分类行里混进一个就会被判成「筛选组」，
        // 反过来把整行分类挤出分类栏。
        String title = item.getTitle();
        String url = item.getUrl() == null ? "" : item.getUrl().trim();
        if (isFoldClick(url) || isFilterClick(url) || isDeadAction(title)) return false;
        // 选中项（UI.chip 的当前取值）也是「不可点的空地址」，结构上和组名一模一样，只能看标记：
        // ①选中底色（extra 里有 backgroundColor 这个键）；②手写 layout 规则才有的标题前缀引号/✓。
        // 不看色值也不看字形颜色：选中底色是各规则自己配的（白字、彩字、五彩底色都有），
        // 按某个具体颜色写死，换个源就翻车——聚合大全V2 那种 W = ““”” 给每个 chip 都套引号，
        // 组名与选项同前缀，一按前缀判就把组名全判成选中项（类型/地区/年份/排序四行丢掉组名，
        // 整行并进站点组，筛选里只剩一个混杂组，选中的分类也跟着消失）。
        if (hasSelectionBg(item) || hasPlainSelectionMark(item)) return false;
        String extra = item.getExtra();
        if (TextUtils.isEmpty(extra)) {
            // 规则自己手写的行标签（「站点：」「分类：」）：它们就是 UI.tag 推的组名，
            // 只是规则没走 UI.tag、没带 extra。以前这里直接 return false，
            // 于是「站点：」被当成一个分类，「分类：」后面那串真分类反而进不了筛选。
            return isRowLabelTitle(title);
        }
        try {
            org.json.JSONObject ex = new org.json.JSONObject(extra);
            // 组名是 UI.tag 推出来的：不可点、地址置空、没有选中底色。
            // 以前还要求 extra 里「只有 textSize」一个键，河豚给筛选组名多挂了一个 cls
            // （{"textSize":14.0,"cls":"jj_list"}），整行就被判成「没有组名」→ 筛选组恒为 0。
            // 规则往 extra 里塞自定义字段（cls 之类）是常态，唯一能用来区分选中态的是 backgroundColor。
            return !ex.has("backgroundColor");
        } catch (Throwable ignored) {
            return false;
        }
    }

    /**
     * 同一组里同名选项只留一项：规则自己就会造出重复。
     *
     * <p>4K影视 的年份组是 {@code ['全部'].concat(f.years)}，服务端 {@code f.years} 本身也带「全部」，
     * 于是这一组天生是两个「全部」。宿主照原样铺出来就是重复项，点下去还分不清点的是哪一个，
     * 只能按名字去重；带 {@code sel} 的那一项优先保留。
     */
    private static void putValueOnce(JSONArray values, JSONObject value) {
        if (values == null || value == null) return;
        // org.json 的 put 会抛 JSONException，而这个方法不在调用方的 try 里，自己兜住。
        try {
            String name = value.optString("n");
            for (int i = 0; i < values.length(); i++) {
                JSONObject old = values.optJSONObject(i);
                if (old == null || !name.equals(old.optString("n"))) continue;
                boolean oldSel = old.optBoolean("sel");
                boolean newSel = value.optBoolean("sel");
                if (newSel && !oldSel) values.put(i, value);
                return;
            }
            values.put(value);
        } catch (Throwable ignored) {
        }
    }

    /** 筛选组的选项：不是组名，且要么可点、要么是选中态 chip。 */
    private boolean isFilterOption(ArticleList item) {
        if (item == null || isFilterTag(item)) return false;
        return isClickableControl(item) || isChipSelected(item);
    }

    /** 行标签的写法：短、以冒号结尾（「站点：」「分类：」「类型:」）。 */
    private boolean isRowLabelTitle(String title) {
        String t = cleanTitle(title);
        if (TextUtils.isEmpty(t) || t.length() > 12) return false;
        return t.endsWith("：") || t.endsWith(":");
    }

    /**
     * 分类行：整行都是并列 chip，或者行首是一个行标签（「分类：」这种），标签之后才是 chip。
     *
     * <p>「站点：蕾丝 YTB 小蝌蚪」「分类：全部 吃瓜爆料 国产」在海阔里就是两行普通 chip，
     * 标签是规则手写进行首的；组名夹在行**中间**才是真正的筛选组（「组名：选项…」），
     * 那种行不能当分类行。
     */
    private boolean isClassRow(List<ArticleList> row) {
        if (row == null || row.size() < 2) return false;
        int tagAt = filterTagIndex(row);
        return tagAt < 0 || tagAt == 0;
    }

    /** 行标签的文字（行首是组名时），用来分辨这一行是「站点」还是「分类」。 */
    private String rowLabel(List<ArticleList> row) {
        if (row == null || row.isEmpty()) return "";
        if (!isGroupNameAt(row, 0)) return "";
        return cleanTitle(row.get(0).getTitle());
    }

    /**
     * 行内第 {@code index} 项是不是「这一组筛选的名字」。
     *
     * <p>判据只看结构，不看具体字样：它自己不可点（组名从不带点击脚本），标题短，
     * 且**它后面还有可点的选项** —— 组名之后必然跟着若干 chip。这样既不会把当前选中的分类
     * 误当组名（分类后面跟着的是别的分类，但它们前面没有这样一个孤立项），
     * 也不需要维护「类型/地区/年份」这类字样白名单。
     */
    private boolean isGroupNameAt(List<ArticleList> row, int index) {
        if (row == null || index < 0 || index >= row.size()) return false;
        if (!isFilterTag(row.get(index))) return false;
        for (int i = index + 1; i < row.size(); i++) {
            if (isFilterOption(row.get(i))) return true;
        }
        return false;
    }

    /**
     * 「本页 tab 行」：一行同基址、每项都带点击脚本、点下去是重算本页（写变量后重跑这一页），
     * 没有翻页、不是站点卡片那种各自一页的入口。
     *
     * <p>音乐的 首页/分类/榜单（{@code putMyVar('zy_tindex')} + home()）、听书的
     * 热门榜/推荐榜/最新榜/连载榜/评书榜 都是这种形状。它们既不该留在海报列表里
     * （没有封面、点开是一张只有 chip 的页），也不该只当分类栏 —— 它们是这一页的子类层。
     */
    /**
     * 本页页签行：一排图标型 chip、同基址、点哪项都是「写变量 + 按这份页面重算」，**且行内有一项是当前项**。
     *
     * <p>「当前项」是规则自己给出的身份：它把当前那一项的地址换成「点一下只弹已在本页」的死脚本
     * （音乐 首页/分类/榜单）。只有含这一项的行才是页签行 —— 普通的子类行没有当前项替身，
     * 选中态用的是空地址或底色，不能混进来。
     *
     * <p>单独取出来是因为层级：页签换整页状态，子类是它的下级。混进同一个「分类」组
     * （音乐分类页会变成 3 页签 + 18 子类挤在一个下拉里），用户就分不清哪个是页签、哪个是子类。
     */
    private List<ArticleList> pageTabRow(List<ArticleList> items) {
        if (items == null) return null;
        for (List<ArticleList> row : chipSegments(items)) {
            if (row == null || row.size() < 2) continue;
            if (tabChipRow(row) == null) continue;
            boolean placeholder = false;
            boolean iconsOnly = true;
            for (ArticleList item : row) {
                if (isCurrentPagePlaceholder(item)) placeholder = true;
                String col = item == null || item.getType() == null ? "" : item.getType().trim().toLowerCase();
                if (!col.startsWith("icon")) iconsOnly = false;
            }
            if (!placeholder || !iconsOnly) continue;
            return row;
        }
        return null;
    }

    private static List<ArticleList> tabChipRow(List<ArticleList> row) {
        if (row == null || row.size() < 2) return null;
        String base = null;
        for (ArticleList item : row) {
            if (item == null) return null;
            String col = item.getType() == null ? "" : item.getType().trim().toLowerCase();
            // 小节/榜档也可以是文字 chip（听书把榜档做成 UI.text），一并按 tab 行处理。
            if (!col.startsWith("icon") && !col.startsWith("scroll") && !col.startsWith("flex")
                    && !col.startsWith("text")) return null;
            String url = item.getUrl() == null ? "" : item.getUrl().trim();
            if (!url.contains("@rule=") && !url.contains("@lazyRule=")) return null;
            if (url.contains("fypage")) return null;
            // 当前项占位（点它只弹一句已在当前页）的地址头是 #noLoading# 之类，基址跟同排不同：
            // 它跟着这一行走，不参与比基址，否则整行被判「基址不一致」作废，页签掉进海报列表。
            if (isCurrentPagePlaceholder(item)) continue;
            String b = chipBaseOf(url);
            if (TextUtils.isEmpty(b)) return null;
            if (base == null) base = b;
            else if (!base.equals(b)) return null;
        }
        return row;
    }

    /**
     * 地址的「协议头」：剥掉 {@code @lazyRule=}/{@code @rule=}/{@code @js=}/{@code @headers=} 这些后缀段之后再判。
     *
     * <p>规则把「点一下做什么」写成地址后面挂的一段脚本，脚本正文里自然会带上别的协议字样
     * （如 toast://）。判断一条地址是不是动作（toast/copy/web…）只能看它的头，不能搜整串。
     */
    private static String actionHead(String rawUrl) {
        if (rawUrl == null) return "";
        String url = rawUrl.trim();
        int cut = url.length();
        for (String mark : LAZY_MARKS) {
            int at = url.indexOf(mark);
            if (at > 0 && at < cut) cut = at;
        }
        return url.substring(0, cut).trim();
    }

    private static final String[] LAZY_MARKS = {"@lazyRule=", "@rule=", "@js=", "@headers=", "@originalSize#"};

    /** 内容条目：去掉控件和排版占位（分隔块/分隔线/加载中/分页提示/搜索框），剩下的才可能是正片或目录。 */
    private List<ArticleList> contents(List<ArticleList> items) {
        List<ArticleList> out = new ArrayList<>();
        List<ArticleList> banners = new ArrayList<>();
        if (items == null) return out;
        // 状态 chip 行（分类/热门/评书/榜单/我的、推荐榜/完结榜/真人榜）已经进了筛选条，
        // 不能再当海报排进列表：它们没有封面，排出去就是几张点不开的空卡。
        List<List<ArticleList>> navRows = subChipRows(items);
        // 分类栏那一行也可能是「本页 tab 行」（音乐的 首页/分类/榜单、听书的 热门榜/推荐榜/最新榜…）：
        // 它们同基址、点一下只是写变量再重算本页，属于子类入口而不是影片。以前它们既没进筛选条、
        // 又被排成三张无封面卡（绿色的「分类」卡就是这样），点它就是进到一张只有 chip 的页，
        // 海报一条都点不开。tab 行一律按导航处理：进筛选条，不出海报。
        List<ArticleList> tabRow = tabChipRow(pickClassRow(items));
        // 页签行未必是分类栏那一行：音乐分类页的分类栏是 18 个子类，页签行（首页/分类/榜单）
        // 另起一排。只按「分类栏是不是 tab 行」判，这一排就既不在筛选条、又被排成三张卡
        // （用户看到的就是「首页/分类/榜单 全变成二级目录」）。两行都要按导航处理。
        List<ArticleList> pageTabs = pageTabRow(items);
        int skipped = 0;
        for (int index = 0; index < items.size(); index++) {
            ArticleList item = items.get(index);
            if (item == null) continue;
            String col = item.getType() == null ? "" : item.getType();
            // 搜索卡（icon_1_search）也是导航：点它只弹输入框，不是影片。以前只靠标题字样认，
            // 标题是一个「？」或图标符时认不出来，就成了列表首张点不开的绿卡。
            // 地址也认一次：海阔的搜索入口协议是 hiker://search?rule=…&s=（日志实证）。
            String rawUrl = item.getUrl() == null ? "" : item.getUrl().trim();
            // 每个跳过原因都留一条日志：整页被过滤成 0 条时，只有「保留 0 条」这一行是没法定位的
            // （含羞草首页 42 条全没、真正该进列表的 movie_2 也被丢了，就是差这一行）。
            String skip = null;
            if (inNavRow(navRows, item)) skip = "导航 chip 行";
            else if (containsSame(tabRow, item) || containsSame(pageTabs, item)) skip = "本页 tab 行";
            // 「你已经在当前页」的占位卡（地址是 toast://已在当前页）：它是当前子类，不是影片。
            // 音乐首页/分类页那张绿色「分类」卡就是它，留在列表里点它只会弹一句 toast。
            // 判据必须是「地址头就是 toast://」——只看整串里有没有 toast:// 会把正片全删掉：
            // 含羞草本地的详情脚本合法地写成 @lazyRule=.js:(()=>{…; return 'toast://未获取到链接'})，
            // 脚本正文里带 toast:// 的是「详情页拿不到链接时提示一句」，跟这条地址是不是动作无关。
            else if (isCurrentPagePlaceholder(item)) skip = "本页当前项占位";
            else if (rawUrl.startsWith("hiker://search")
                    || (col.startsWith("icon") && col.contains("search"))) skip = "搜索入口";
            // flex_button 是海阔的按钮控件（UI.flex_button），本身没有封面：分类、线路、翻页都是它。
            // 不排掉，麦田影院首页那 7 个彩色分类按钮就会当海报进海报墙（截图里那排彩色方块）。
            else if ("scroll_button".equals(col) || "flex_button".equals(col)
                    || "input".equals(col) || "blank_block".equals(col)
                    || "line".equals(col) || col.startsWith("text_center_")
                    || col.startsWith("text_left_") || col.startsWith("text_right_")
                    // rich_text 是详情页的「剧情简介」富文本行：它把展开/收起做成标题里的 <a href='…@lazyRule=…'>，
                    // 列表层没有这种排版，剥标签只会把 href 里的脚本源码当文字露出来（截图那张整块 JS）。
                    || "rich_text".equals(col)) skip = "控件列 " + col;
            else if (isListNoiseItem(item.getTitle(), item.getUrl())) skip = "非内容地址";
            // 有的站把搜索框做成列表首位的「搜索」大卡片：它不是影片，点开只是弹输入框。
            else if (isSearchEntry(cleanTitle(item.getTitle()), col)) skip = "搜索卡";
            // 纯文本行（text_1/text_icon…）本来就不是海报位：规则常用它做「分区标题」，
            // 形如 “电影·热门 ➜” 或 “▐ 必听推荐”，地址是 hiker://empty 或者只做一次 refreshPage。
            // 宿主列表没有文本行这种形态，硬塞进去就成了「把标签当视频」的大卡片，
            // 分区标题下面的正片反而被挤掉。判据是「文本行 + 没有封面 + 地址不是真内容」，
            // 阅读类靠 hiker://page/text 取正文的章节行有真地址，不会被误删。
            else if (col.startsWith("text") && TextUtils.isEmpty(item.getPic())) {
                String textUrl = item.getUrl() == null ? "" : item.getUrl().trim();
                // 「本页可展开栏目」也是 text_1 + @lazyRule + refreshPage 的形状，但它是内容不是分区标题：
                // 故事会一期整页就是这 16 个栏目，按纯文本行剔掉整页就空了（用户看到「这里什么都没有」）。
                if (!isExpandableSection(item) && (TextUtils.isEmpty(textUrl) || "hiker://empty".equals(textUrl)
                        || (textUrl.contains("@lazyRule=") && textUrl.contains("refreshPage")))) {
                    skip = "纯文本行";
                }
            }
            // 图标型「大类切换」卡（聚合大全V2 的影视/音乐/听书/短剧/直播）：脚本只写一个模块变量再
            // refreshPage，语义是切整页模块 —— 它是导航，不是影片。留着就成了一张「分类名当海报」的大卡片。
            if (skip == null && isModuleSwitch(item)) skip = "大类切换卡";
            if (skip != null) {
                skipped++;
                SpiderDebug.log(TAG, "contents 跳过 #%d col=%s 名=%s 原因=%s 地址=%s", index, col,
                        chipName(item.getTitle()), skip, briefUrl(item.getUrl()));
                continue;
            }
            // 横幅/轮播在规则里通常是一整行的单图卡（col_type=pic_1 / pic_1_card / pic_1_full / pic_1_center，
            // 海阔按 span=60 整行渲染）。宿主列表是固定比例的海报墙，塞一张整行大图就成了
            // 「比例失真的巨幅海报」；而且分类点击是重跑首页脚本、banner 每次都会重新 push，
            // 于是每个分类第一张都是同一部片（河豚：extra.id=jjBanner34、url 是 bannerGo 脚本）。
            // 这类横幅位不进海报墙，列表里只要还剩别的正片就略过；全是横幅位时按原样保留。
            if (isBannerSlot(item)) {
                banners.add(item);
                continue;
            }
            out.add(item);
        }
        if (out.isEmpty() && !banners.isEmpty()) {
            SpiderDebug.log(TAG, "contents 只有整行单图卡（横幅位）%d 条，没有可用的正片，按原样保留", banners.size());
            out.addAll(banners);
        } else if (!banners.isEmpty()) {
            SpiderDebug.log(TAG, "contents 略过横幅位 %d 条 col=%s title=%s extra=%s", banners.size(),
                    banners.get(0).getType(), cleanTitle(banners.get(0).getTitle()), banners.get(0).getExtra());
        }
        if (out.isEmpty() && banners.isEmpty() && skipped > 0 && !items.isEmpty()) {
            // 整页被过滤为空：把原始条目的形态打出来，省得再靠猜（顺丰首页 34 条全被当控件就是这样）。
            // 这类页不是「没内容」，而是内容本身就是目录入口——由 homeContent 的 entryClassesOf 兜住。
            SpiderDebug.log(TAG, "contents 整页被过滤为空 原始=%s", lenientSample(items));
        }
        if (skipped > 0) SpiderDebug.log(TAG, "contents 过滤控件/占位/纯文本 %d 条，保留 %d 条", skipped, out.size());
        return out;
    }

    /**
     * 海阔里「跨整行的单图卡」：pic_1 / pic_1_card / pic_1_full / pic_1_center。
     *
     * <p>规则用它画顶部横幅/推荐位（河豚的 {@code $.require('gz46').bannerGo} 就是），海阔按整行一张大图渲染；
     * 宿主没有这种形态，只能按海报墙的比例硬塞，看起来就是一张比例失真、还每个分类都重复的巨幅海报。
     * 判据只看 col_type，不看标题、不看 extra 里的组件 id（那是规则自己起的名字，不同小程序不一样）。
     */
    private boolean isBannerSlot(ArticleList item) {
        if (item == null) return false;
        String col = item.getType() == null ? "" : item.getType().trim().toLowerCase();
        return col.startsWith("pic_1");
    }

    /**
     * 列表层（首页/分类/搜索）里的非内容条目。
     *
     * <p>和详情层（{@link #isNonContentItem}）的区别在 {@code @lazyRule=} 带 {@code refreshPage} 的条目：
     * 在列表层那是「站内跳转去某部片」的正经入口（FoFo 的搜索结果就是这个形态，脚本写状态变量、
     * 详情规则据此渲染），只有详情层才是换线路/翻页按钮。所以这里不能按 {@code refreshPage} 一刀切，
     * 否则搜索结果会被整片丢光。
     */
    private boolean isListNoiseItem(String title, String url) {
        String u = url == null ? "" : url.trim();
        if (TextUtils.isEmpty(u)) return true;
        // 规则常把搜索框 / 首页入口写成字符串字面量：'hiker://search?rule=xx&s='+input
        // （uir46 的 UI.searchBox 就是这个形态）。首字符是引号，直接 startsWith("hiker://…") 永远不命中，
        // 这张「搜索」大卡片就被当正片塞进列表。剥掉前导引号再按协议判，尾部 '+input' 只影响参数、
        // 不影响协议前缀。
        String probe = u.replaceAll("^[\\s'\"`]+", "");
        if (probe.startsWith("hiker://home") || probe.startsWith("hiker://search")
                || probe.startsWith("hiker://find")) return true;
        // hiker://empty 有三种用法，要按「有没有载荷」分开：
        // ① 光壳 + 标记（hiker://empty#noLoading##noHistory#）= 占位行，不是内容；
        // ② hiker://empty?vod_id=…#@rule=js:… = 拿空地址当壳承载详情规则，正片条目的正经写法
        //    （4K影视 首页海报全用这个形态，误判会把整页正片当占位丢光，只剩 4 个分区标题）；
        // ③ hiker://empty##<载荷>（没有 @rule=）= 伪地址承载详情参数，detail 脚本从 MY_URL 的
        //    ## 后面取 id（17K小说 的书卡就是这样）。以前只认「有 @rule= 才算内容」，这类书卡
        //    整页被当占位丢光，表现就是「分类下无数据」（日志实证：37 条全跳过，保留 0 条）。
        if (u.startsWith("hiker://empty") && !u.contains("@lazyRule=") && !u.contains("@rule=")
                && !HikerEngine.isEmptyUrlPayload(u)) return true;
        if (u.startsWith("javascript:") || u.startsWith("js:")) return true;
        // url 不是地址而是一段脚本（搜索框常见写法：url 写成 (function(){…})() 提交时才求值），
        // 它不是可点的片子，点是提交输入框，不该进列表。
        if ((u.startsWith("(") || u.startsWith("function")) && u.endsWith("()")) return true;
        return false;
    }

    /**
     * 这个地址能不能当网页打开（退化线路用）：只认 http(s) 页面，直链媒体和 hiker:// 内部协议不算——
     * 直链本来就该走 {@link PlayListParser#parse}，内部协议的「网页播放」没有意义。
     */
    private boolean isOpenablePage(String url) {
        if (TextUtils.isEmpty(url)) return false;
        String u = url.trim().toLowerCase();
        if (!u.startsWith("http://") && !u.startsWith("https://")) return false;
        String path = u.replaceAll("[?#].*$", "");
        return !(path.endsWith(".m3u8") || path.endsWith(".mp4") || path.endsWith(".flv") || path.endsWith(".mkv"));
    }

    /** 动作型地址（提示/复制/分享/开网页），不能当剧集或播放地址。 */
    /**
     * 两个地址是不是「同一张页面」。
     *
     * <p>只比 {@code #} 之前的部分：海阔的地址后面常挂 {@code #noHistory#}、{@code #isVideo=true#}
     * 这类宿主标记，同一张页面加上标记还是同一张页面。
     */
    /**
     * 这个地址是不是「点完只是重绘本页」的切换控件（换线路/换分类/换排序）。
     *
     * <p>海阔里换线路就是 {@code putMyVar} + {@code refreshPage(true)}，脚本正文里必然出现 refreshPage；
     * 剧集按钮点完是出播放地址，不会重绘。两者 col_type、@lazyRule 形态完全一样，只有脚本正文能分开。
     */
    private static boolean isToggleChip(String url) {
        if (TextUtils.isEmpty(url)) return false;
        if (!url.contains("@lazyRule=") && !url.contains("@rule=")) return false;
        return url.contains("refreshPage");
    }

    private static boolean isSamePage(String url, String pageUrl) {
        if (TextUtils.isEmpty(url) || TextUtils.isEmpty(pageUrl)) return false;
        String a = url.trim();
        String b = pageUrl.trim();
        int ha = a.indexOf('#');
        if (ha > 0) a = a.substring(0, ha);
        int hb = b.indexOf('#');
        if (hb > 0) b = b.substring(0, hb);
        return !TextUtils.isEmpty(a) && a.equals(b);
    }

    /**
     * 「点它会打开另一个作品的详情页」的条目（相关推荐、热播、同类作品的海报卡），不是这一页的一集。
     *
     * <p>只认结构、不看文案：条目地址和当前页都是 {@code hiker://page/…}，且两段地址里的作品 id
     * （优先 {@code vid}，退 {@code id}）不同。剧集只会给播放地址或本条脚本，不会「跳去另一个作品」。
     * 以青花瓷影视为例，详情页把「相关推荐」12 张 {@code col_type=movie_3} 的相邻作品卡
     * 和 8 条剧集摊进同一个条目列表，宿主按 col_type 不敢一刀切（有些源的剧集本身就是图片卡），
     * 结果选集里多出「美顺与长生」「奥勒谋杀案 第二季」这类根本不是人家剧集的条目。
     */
    private static boolean opensAnotherWork(String itemUrl, String pageUrl) {
        if (TextUtils.isEmpty(itemUrl) || TextUtils.isEmpty(pageUrl)) return false;
        String a = itemUrl.trim();
        String b = pageUrl.trim();
        if (!a.startsWith("hiker://page/") || !b.startsWith("hiker://page/")) return false;
        String idA = workIdOf(a);
        String idB = workIdOf(b);
        return !TextUtils.isEmpty(idA) && !TextUtils.isEmpty(idB) && !idA.equals(idB);
    }

    /** hiker 页面地址里的作品 id：优先 {@code vid}，没有就 {@code id}；找不到返回空。 */
    private static String workIdOf(String hikerPageUrl) {
        String u = hikerPageUrl;
        int hash = u.indexOf('#');
        if (hash > 0) u = u.substring(0, hash);
        int query = u.indexOf('?');
        if (query < 0) return "";
        String qs = u.substring(query + 1);
        String[] keys = {"vid", "id"};
        for (String key : keys) {
            // 手工切 &：vid 可能带 %2F 这类编码，交给 URLDecoder 会把参数解错位
            for (String pair : qs.split("&")) {
                int eq = pair.indexOf('=');
                if (eq <= 0) continue;
                if (key.equals(pair.substring(0, eq).trim())) return pair.substring(eq + 1).trim();
            }
        }
        return "";
    }

    private static boolean isActionUrl(String url) {
        String u = url == null ? "" : url.trim();
        if (TextUtils.isEmpty(u)) return false;
        // web:// 是本体里的「内置浏览器打开」（IArticleWebHolder: goWeb），是动作，不是一集。
        // video:// 相反：UrlDetector 把 url.contains("video://") 直接判成视频地址，
        // 它是「这条已经能播（或交给嗅探）」，必须留在选集里，不能当动作排掉。
        // editFile:// / openFile:// 手册里是「进入编辑文件界面」「用第三方软件打开文件」，同样是动作。
        String[] prefixes = {"toast://", "copy://", "share://", "func://", "x5://", "x5Rule://",
                "web://", "editFile://", "openFile://"};
        for (String prefix : prefixes) {
            if (u.startsWith(prefix)) return true;
        }
        return false;
    }

    /**
     * 不是「片子/目录」的条目：没地址的纯文本行、站内导航、以及「点了只是写变量重刷本页」的按钮。
     *
     * <p>这些在海阔里由 {@code col_type} 和后缀标记区分（{@code scroll_button} / {@code input} /
     * {@code #noLoading#} 等），但规则作者经常一律写成 {@code text_1}，只能按语义认：
     * <ul>
     *   <li>无地址：标题行、分隔行、说明行；</li>
     *   <li>{@code hiker://home…} / {@code hiker://search…}：返回首页、搜索入口；</li>
     *   <li>脚本里带 {@code refreshPage(} 的 {@code @lazyRule=}：换线路、换分类、翻页这类控件，
     *       点了只重算当前页面，不是可以直接播的一集；</li>
     *   <li>{@code javascript:} 伪协议：网页端脚本。</li>
     * </ul>
     */
    private static boolean isNonContentItem(String title, String url) {
        String u = url == null ? "" : url.trim();
        if (TextUtils.isEmpty(u)) return true;
        if (u.startsWith("hiker://home") || u.startsWith("hiker://search")) return true;
        // hiker://empty 是「什么都不打开」的占位（封面、说明行）；带 @lazyRule= 的例外，
        // 那是拿空地址当壳去跑脚本，脚本返回值才是真地址。
        if (u.startsWith("hiker://empty") && !u.contains("@lazyRule=")) return true;
        if (u.startsWith("javascript:")) return true;
        // url 写成脚本（如搜索框的 (function(){…})()）：点了是提交输入框，不是一集。
        if ((u.startsWith("(") || u.startsWith("function")) && u.endsWith("()")) return true;
        // 换线路 / 换分类 / 翻页这类按钮：脚本里会重刷当前页。写成 refreshPage( 或 refreshPage ( 都要认。
        if (u.contains("@lazyRule=")
                && (u.matches("(?s).*refreshPage\\s*\\(.*") || u.contains("refreshX5WebView"))) return true;
        return false;
    }

    /**
     * 这一行里「组名」在哪个下标，没有就是 -1。
     *
     * <p>不能只看行首：规则常把「筛选」「展开」这类整行开关摆在行首，组名从第二项才开始
     * （河豚的 「筛选 / 类型 / 全部 / 动作 / …」 就是一条行）。行首的开关项由
     * {@link #isFilterTag} 里的 {@code isFilterClick/isFoldClick} 排除，这里按顺序找到第一个真组名。
     */
    private int filterTagIndex(List<ArticleList> row) {
        if (row == null) return -1;
        for (int i = 0; i < row.size(); i++) {
            if (isGroupNameAt(row, i)) return i;
        }
        return -1;
    }

    /** 导航行：整行都是 chip，没有任何组名（组名一旦出现就说明这是筛选组，不是导航）。 */
    private boolean isNavRow(List<ArticleList> row) {
        if (row == null || row.isEmpty()) return false;
        if (filterTagIndex(row) >= 0) return false;
        return true;
    }

    /**
     * 挑出要放进分类栏的那一行。
     *
     * <p>海阔的分类栏就是「带选中项的那一行」：选中态由脚本标（UI.chip 在 on 时补 backgroundColor），
     * 宿主据此定位，比「第一行合格行」稳——筛选组、频道分组都可能排在它前面。
     *
     * <p>一页里可能有好几行都带选中项：「站点：蕾丝/YTB…」和「分类：全部/吃瓜…」。
     * 站点的分类栏是**站点**，某个站点的分类只是它的子集，属于筛选，所以优先取「站点」这一行。
     */
    private List<ArticleList> pickClassRow(List<ArticleList> items) {
        CtrlRow bar = plan(items).bar;
        return bar == null ? null : bar.items;
    }

    /**
     * 「这一层的名字」用词：海阔规则里站点/源这一层就写作「站点：」「平台：」。
     *
     * <p>这是规则自己的词汇，不是某个小程序的站点名 —— 站点名（蕾丝/YTB/七猫）从来不出现在判据里。
     */
    private static final String[] SITE_LAYER_WORDS = {"站点", "來源", "来源", "平台", "线路源"};

    /** 站点下面那一层的用词（规则里筛选组的组名）：类型/地区/年份/排序… 与海阔自带的筛选维度同名。 */
    private static final String[] FILTER_DIM_WORDS = {"类型", "分類", "分类", "地区", "區域", "区域", "年份", "年代",
            "语言", "語言", "题材", "題材", "排序", "时间", "時間", "演员", "演員", "导演", "導演",
            "字母", "评分", "評分", "频道", "欄目", "栏目", "状态", "狀態", "清晰度", "画质", "畫質"};

    private static boolean isSiteLayerLabel(String label) {
        if (TextUtils.isEmpty(label)) return false;
        for (String word : SITE_LAYER_WORDS) if (label.contains(word)) return true;
        return false;
    }

    private static boolean isFilterDimLabel(String label) {
        if (TextUtils.isEmpty(label)) return false;
        for (String word : FILTER_DIM_WORDS) if (label.contains(word)) return true;
        return false;
    }

    /** 这一行是不是分类栏那一行（按行首元素认，两次 controlRows 出来的元素是同一批对象）。 */
    private boolean isSameRow(List<ArticleList> row, List<ArticleList> other) {
        if (row == null || other == null || row.isEmpty() || other.isEmpty()) return false;
        return row.get(0) == other.get(0);
    }

    /** 这一排是否已经在 {@code rows} 里（同一批 item 对象，按首项身份比，判据仍只有 {@link #isSameRow} 一处）。 */
    private boolean rowAmong(List<ArticleList> row, List<List<ArticleList>> rows) {
        if (rows == null) return false;
        for (List<ArticleList> other : rows) if (isSameRow(row, other)) return true;
        return false;
    }

    /**
     * 图标型「大类切换」卡：col_type 是 icon*，点击是纯脚本（{@code @lazyRule=} + {@code refreshPage}），
     * 且 URL 里没有 {@code @rule=} 的目录载荷。
     *
     * <p>聚合类小程序（聚合大全V2）把「影视/音乐/听书/短剧/直播」做成 5 张 icon_5 大卡，脚本只做
     * {@code putMyVar('ak_module','film')} + {@code refreshPage} —— 语义是切整页模块（站点级），
     * 和「站点：A/B/C」那一行同一层级，不是一部影片。顺丰那种 icon_4_card 是目录入口
     * （URL 带 {@code @rule=js:…fypage}），不满足这里的判据，仍按目录处理。
     */
    private boolean isModuleSwitch(ArticleList item) {
        if (item == null) return false;
        String col = item.getType() == null ? "" : item.getType().trim().toLowerCase();
        if (!col.startsWith("icon")) return false;
        String url = item.getUrl() == null ? "" : item.getUrl().trim();
        if (TextUtils.isEmpty(url)) return false;
        if (!url.contains("@lazyRule=") || !url.contains("refreshPage")) return false;
        return !url.contains("@rule=");
    }

    /**
     * 本页的「大类行」：连续一段 icon* 切换卡（中间允许 blank_block/line 这类排版占位），至少两项。
     *
     * <p>只取第一段：一页里若有多段图标切换（如上排模块 + 下排频道），先出现的那段是整页模块切换，
     * 后面的通常已经是内容区的入口。
     */
    private List<ArticleList> moduleRow(List<ArticleList> items) {
        if (items == null) return null;
        List<ArticleList> row = new ArrayList<>();
        boolean labeled = false;
        for (int i = 0; i < items.size(); i++) {
            ArticleList item = items.get(i);
            if (item == null) continue;
            // 行首组名（「站点：」「类型：」）说明这一行是**某一层里的一个维度**，
            // 它的 chip 就算长得跟大类卡一模一样，也不能当整页模块切换 ——
            // 否则「类型」会被当成大类，站点反而落到下面去，层级正好倒过来。
            if (isGroupNameAt(items, i)) {
                labeled = true;
                row.clear();
                continue;
            }
            if (isModuleSwitch(item)) {
                row.add(item);
                continue;
            }
            String col = item.getType() == null ? "" : item.getType().trim();
            // blank_block / line 是排版占位，夹在两张图标卡之间不该把这一行切断
            if ("blank_block".equals(col) || "line".equals(col)) continue;
            if (row.size() >= 2 && !labeled) return row;
            row.clear();
            labeled = false;
        }
        return !labeled && row.size() >= 2 ? row : null;
    }

    /** 大类项的 type_id（与分类栏同一套编码，categoryContent 走 CATE_ID → dynContent 执行它的脚本）。 */
    private String moduleClassId(ArticleList item) throws Exception {
        if (item == null) return "";
        String url = item.getUrl() == null ? "" : item.getUrl().trim();
        String title = chipName(item.getTitle());
        if (TextUtils.isEmpty(title) || TextUtils.isEmpty(url)) return "";
        return CATE_ID + encode("", title, url, null, null, null);
    }

    /** 大类行 → 分类栏。 */
    private JSONArray moduleClasses(List<ArticleList> items) throws Exception {
        JSONArray result = new JSONArray();
        List<ArticleList> row = moduleRow(items);
        if (row == null) return result;
        for (ArticleList item : row) {
            String id = moduleClassId(item);
            if (TextUtils.isEmpty(id)) continue;
            JSONObject c = new JSONObject();
            c.put("type_id", id);
            c.put("type_name", chipName(item.getTitle()));
            result.put(c);
        }
        return result;
    }

    /** 本页大类脚本里写的是哪个变量（每项都写同一个 key 才算，取不到返回空）。 */
    private String moduleVarKey(List<ArticleList> row) {
        if (row == null || row.isEmpty()) return "";
        String key = null;
        for (ArticleList item : row) {
            java.util.regex.Matcher m = MODULE_VAR.matcher(item.getUrl() == null ? "" : item.getUrl());
            if (!m.find()) return "";
            String k = m.group(1);
            if (key == null) key = k;
            else if (!key.equals(k)) return "";
        }
        return key == null ? "" : key;
    }

    /** 这一项的大类脚本给 {@code key} 写的取值。 */
    private String moduleVarValue(ArticleList item, String key) {
        if (item == null || TextUtils.isEmpty(key)) return "";
        java.util.regex.Matcher m = MODULE_VAR.matcher(item.getUrl() == null ? "" : item.getUrl());
        while (m.find()) {
            if (key.equals(m.group(1))) return m.group(2);
        }
        return "";
    }

    /** 标题上被标了颜色/字号样式 —— 本体用它标「当前大类」。 */
    private boolean moduleTitleMarked(ArticleList item) {
        String title = item == null || item.getTitle() == null ? "" : item.getTitle();
        String lower = title.toLowerCase();
        return lower.contains("<font") || lower.contains("color=");
    }

    /**
     * 本页当前是哪一个大类（返回它的 type_id，认不出返回空）。
     *
     * <p>只靠「唯一一项被标色」太脆（不同规则说不定全给上色），所以优先读规则自己的状态变量：
     * 大类脚本写的是同一个 key（聚合大全就是 {@code ak_module}），用 {@code getMyVar} 读当前值，
     * 对上哪一项的取值就是哪一类。读不到再退到标色判断，两者都认不出就返回空 —— 宁可不挂筛选，
     * 也不要把别的模块的子类挂上来（挂错了点一下就取回空页面）。
     */
    private String selectedModuleId(List<ArticleList> items) throws Exception {
        List<ArticleList> row = moduleRow(items);
        if (row == null || row.isEmpty()) return "";
        String key = moduleVarKey(row);
        if (!TextUtils.isEmpty(key)) {
            String now = "";
            try {
                now = HikerEngine.lazyRule("js:getMyVar('" + key + "','')", "", rule());
            } catch (Throwable e) {
                SpiderDebug.log(TAG, "读大类变量失败 key=%s msg=%s", key, e.getMessage());
            }
            if (!TextUtils.isEmpty(now)) {
                for (ArticleList item : row) {
                    if (!now.equals(moduleVarValue(item, key))) continue;
                    SpiderDebug.log(TAG, "首页当前大类 key=%s value=%s name=%s", key, now, chipName(item.getTitle()));
                    return moduleClassId(item);
                }
                SpiderDebug.log(TAG, "首页大类变量 %s=%s 与任何一项的脚本取值都对不上，改按标色判断", key, now);
            }
        }
        int marked = -1;
        int markedCount = 0;
        for (int i = 0; i < row.size(); i++) {
            if (!moduleTitleMarked(row.get(i))) continue;
            marked = i;
            markedCount++;
        }
        if (markedCount == 1) {
            SpiderDebug.log(TAG, "首页当前大类按标色认定 name=%s", chipName(row.get(marked).getTitle()));
            return moduleClassId(row.get(marked));
        }
        return "";
    }

    /** 子类 chips 行整行做成一个「分类」筛选组（模块模式下它不再是分类栏）。 */
    private JSONArray chipsGroupValues(List<ArticleList> chips) throws Exception {
        JSONArray values = new JSONArray();
        if (chips == null) return values;
        // 这一行里带底色的多了，就说明这批颜色是配色不是选中态（聚合大全V2 影视的
        // ➦/精选推荐/电影/剧集/综艺/动漫 六项全都带底色）—— 全当选中，筛选条上就是「全都选中」，
        // 点哪一项都像是点已选中项，看着就是「筛选无效」。同 detail 的判法：一两个才算选中。
        boolean trustBg = rowTrustBg(chips);
        String label = isGroupNameAt(chips, 0) ? cleanTitle(chips.get(0).getTitle()) : "";
        for (int i = 0; i < chips.size(); i++) {
            ArticleList item = chips.get(i);
            if (isGroupNameAt(chips, i)) continue;
            // 「平台切换器」（标题带 ⇄、脚本自读自写同一个变量）是开关，不是这一层的一个取值：
            // 点它不是「筛到某个平台」，而是「把平台列表摊开/收起」。以前把它当站点值，
            // 选它以后原生列表拿到的是那张只有平台文字行的页面，一条海报都没有 → 空页。
            if (isSwitcherChip(item)) continue;
            String raw = item.getUrl() == null ? "" : item.getUrl().trim();
            if (isFoldClick(raw) || isFilterClick(raw)) continue;
            if (isDeadAction(item.getTitle())) continue;
            String title = chipName(item.getTitle());
            if (TextUtils.isEmpty(title)) continue;
            // 当前选中那一项的地址被规则置空（UI.chip 选中态）：这一项必须留在组里并标成选中 ——
            // 它代表「就停在这一页」，丢掉它筛选里就少了一个选项，宿主也再没有能对上 mExtends 的值。
            // 真实脚本按「组名|标题」从缓存补回来（补不到就留空，点它等于重抓当前页）。
            String url = chipScriptFor(label, title, raw);
            JSONObject value = new JSONObject();
            value.put("n", title);
            value.put("v", url);
            // 规则自己标了底色的那一项（海阔的 chip 常共用同一基址，光按 v 比会给整排都标上选中）。
            value.put("sel", isRowSelectedChip(item, trustBg));
            values.put(value);
        }
        return values;
    }

    /**
     * 一行筛选/子类 chip 里「哪一项是当前值」—— 全链路只留这一处判据。
     *
     * <p>海阔的 {@code UI.chip} 把当前取值渲染成三种样子：①地址被置空（{@code hiker://empty}，
     * 点它等于重抓本页，规则里最常见）；②标题带引号/✓ 标记；③带唯一的 {@code backgroundColor}。
     * 第①种以前两头都栽：按「空地址 = 组名」被判成组名从取值里剔掉（选中项在筛选里消失）；
     * 留下的空地址又与宿主 mExtends 里记的脚本对不上，{@code Filter.markSelected} 只能落到第一项 ——
     * 选中态闪一下回到「全部」。空地址在这一行里只能解释成「当前值」。
     */
    private static boolean isRowSelectedChip(ArticleList item, boolean trustBg) {
        if (item == null) return false;
        String url = item.getUrl() == null ? "" : item.getUrl().trim();
        // 组名与当前值都是空地址，区分交给「同一行」的组名判据（isFilterTag/isGroupNameAt）：
        // 调用方在取值前已经按行把组名排掉了，剩下的空地址项就是这一组当前的取值。
        // 不在这里再按颜色/字形猜一次：猜错就整组标不上选中，选中态又落回第一个。
        if (isBlankChipUrl(url)) return true;
        // 本页当前项（点它只弹「已在当前页」）：这就是这一组此刻的取值，必须标成选中，
        // 否则筛选条上这一组永远没有当前项，看着就是「选中项消失了」。
        if (isCurrentPagePlaceholder(item)) return true;
        return isChipSelected(item, trustBg);
    }

    /**
     * 手写 layout 规则的「当前项」表态：标题前缀引号/✓（Av大聚合、岛那种写法）。
     *
     * <p>只看没有颜色标记的标题：{@code UI.chip}/{@code UI.tag} 推出来的标题一律带 {@code <font color>}，
     * 而它们的公共前缀（聚合大全V2 是 {@code W = ““””}）组名和选项都有，前缀在那里没有区分意义，
     * 只能交给底色的有无来判断。手写规则没有这层包装，前缀才是真表态。
     */
    private static boolean hasPlainSelectionMark(ArticleList item) {
        if (item == null) return false;
        String title = item.getTitle();
        if (TextUtils.isEmpty(title)) return false;
        if (title.contains("<font") || title.contains("<b>")) return false;
        String t = title.trim();
        return t.startsWith("“") || t.startsWith("‘") || t.startsWith("✓");
    }

    /** 选中项自带底色：{@code UI.chip} 的 on 分支写的 {@code backgroundColor}，组名（UI.tag）没有。 */
    private static boolean hasSelectionBg(ArticleList item) {
        if (item == null) return false;
        String extra = item.getExtra();
        return extra != null && extra.contains("backgroundColor");
    }

    /**
     * 逐条的「底色能不能当选中态」：按同 col_type 的连续段统计，段内带底色的条数 ≤ 2 才算选中色。
     *
     * <p>整页统计的毛病是「一有噪声就整页失效」：一页里有十二个集按钮带配色底色，
     * 同页线路选中项的真底色会被一起否掉（线路名退回「线路1」）。按段之后，
     * 剧集那一段自己不信底色，线路 chip 那一段照样信。
     */
    private static boolean[] trustBgByRun(List<ArticleList> items) {
        boolean[] trust = new boolean[items == null ? 0 : items.size()];
        if (items == null) return trust;
        int i = 0;
        while (i < items.size()) {
            String col = normColOf(items.get(i));
            int j = i;
            int withBg = 0;
            while (j < items.size() && col.equals(normColOf(items.get(j)))) {
                if (hasSelectionBg(items.get(j))) withBg++;
                j++;
            }
            boolean ok = withBg <= 2;
            for (int k = i; k < j; k++) trust[k] = ok;
            if (!ok && SpiderDebug.isEnabled()) {
                SpiderDebug.log(TAG, "detail 段 %s 有 %d 条带底色，这一段按配色处理，不用底色判选中", col, withBg);
            }
            i = j;
        }
        return trust;
    }

    /** col_type 归一：去掉尾部数字（{@code text_1} 与 {@code text_4} 是同一段）。 */
    private static String normColOf(ArticleList item) {
        String col = item == null || item.getType() == null ? "" : item.getType().trim().toLowerCase();
        return col.replaceAll("_?\\d+$", "");
    }

    /** 这一行里带底色的项多不多：多了是规则给整排上的配色，不是选中态。 */
    private static boolean rowTrustBg(List<ArticleList> row) {
        if (row == null) return false;
        int withBg = 0;
        for (ArticleList chip : row) {
            if (chip == null) continue;
            String extra = chip.getExtra();
            if (extra != null && extra.contains("backgroundColor")) withBg++;
        }
        if (withBg > 2) SpiderDebug.log(TAG, "子类 chips 行有 %d 项带底色，按配色处理，不用底色判选中", withBg);
        return withBg <= 2;
    }

    /** 空地址（规则把选中项置空）按「组名|标题」取回真实点击脚本；拿到脚本的一并记下来。 */
    private String chipScriptFor(String label, String title, String raw) {
        boolean blank = isBlankChipUrl(raw);
        if (!blank && !TextUtils.isEmpty(raw)) {
            CATE_URL_CACHE.put(chipScriptKey(label, title), raw);
            return raw;
        }
        String cached = CATE_URL_CACHE.get(chipScriptKey(label, title));
        // 分类栏那一排（没有组名）的选中项被规则置空时，真实脚本按「站点|类名」也缓存过一份
        // （{@link #cateClasses} 写的就是这个键）。补上它，这一项在筛选条里既是当前选中，
        // 又点得动（点它等于重抓当前这一页），不会变成一个点了没反应的死项。
        if (TextUtils.isEmpty(cached) && TextUtils.isEmpty(label)) {
            cached = CATE_URL_CACHE.get(siteId + "|" + title);
        }
        return TextUtils.isEmpty(cached) ? raw : cached;
    }

    private String chipScriptKey(String label, String title) {
        return siteId + "|" + (label == null ? "" : label) + "|" + (title == null ? "" : title);
    }

    /**
     * 大类模式下的筛选组：本页子类 chips 行 → 一个「分类」组，再并上其它带组名的筛选行（chipFilterGroups 的产物）。
     *
     * <p>为什么不能直接用 chipFilterGroups：它只在「行首有组名」或「多行各带选中项」时才产出分组，
     * 聚合大全V2 的子类行是「➥ + 精选推荐/电影/剧集/综艺/动漫」这样一整行并列 chip、没有组名，
     * 于是 filters 恒为 0（日志 filters=0），子类在宿主里就无处可放。
     */
    private JSONArray moduleFilterGroups(List<ArticleList> items) throws Exception {
        return moduleFilterGroups(items, null);
    }

    private JSONArray moduleFilterGroups(List<ArticleList> items, List<ArticleList> classRow) throws Exception {
        dumpControlRows(items);
        // 组的分层已经统一在 chipFilterGroups 里做（站点组 → 维度组 → 分类组）：
        // 这里不再自己补一份。以前这里用 chipsGroupValues(classRow) 兜底，把分类栏那一行（站点）
        // 搬进「分类」组，层级就倒了 —— 类型成了大类、站点成了子类。
        return chipFilterGroups(items, classRow);
    }

    /**
     * 大类模式的控件行结构，一行一条：项数 / 有没有行首组名 / 有没有选中项 / 每一项的「名字|col_type|基址(选中标记)」。
     *
     * <p>「站点行（七猫短剧 ⇄/河马短剧 ⇄）该当筛选」「类别行（强爽男频/女频虐恋…）该当二级筛选条」
     * 这两行常常长得一模一样，只能按日志里的真实形状认，不靠猜。只在调试日志开着时打。
     */
    private void dumpControlRows(List<ArticleList> items) {
        if (!SpiderDebug.isEnabled()) return;
        for (List<ArticleList> row : controlRows(items)) {
            StringBuilder sb = new StringBuilder();
            boolean selected = false;
            for (ArticleList item : row) {
                String url = item.getUrl() == null ? "" : item.getUrl().trim();
                boolean on = isChipSelected(item);
                if (on) selected = true;
                sb.append('[').append(chipName(item.getTitle())).append('|').append(item.getType())
                        .append('|').append(chipBaseOf(url)).append(on ? "|on" : "").append(']');
            }
            SpiderDebug.log(TAG, "控件行 项=%d 有组名=%s 选中=%s %s", row.size(), filterTagIndex(row) >= 0, selected, sb.toString());
        }
    }

    /** 这一项是不是某一行的成员（行里的元素就是同一批对象，按对象同一性比）。 */
    private static boolean inNavRow(List<List<ArticleList>> rows, ArticleList item) {
        if (rows == null || item == null) return false;
        for (List<ArticleList> row : rows) if (containsSame(row, item)) return true;
        return false;
    }

    /** 同一个条目（按对象同一性比：条目表里的对象就是同一份，不去比标题字符串）。 */
    private static boolean containsSame(List<ArticleList> list, ArticleList item) {
        if (list == null) return false;
        for (ArticleList it : list) if (it == item) return true;
        return false;
    }

    /** 图标行（{@code col_type icon_*}）本身就是「子类行」：聚合听书的 分类/热门/评书/榜单/我的 就在这里。 */
    private static boolean isIconItem(ArticleList item) {
        if (item == null) return false;
        String col = item.getType() == null ? "" : item.getType();
        if (!col.startsWith("icon")) return false;
        // icon_1_search 是搜索入口，不是子类
        return !col.contains("search");
    }

    /** 这一项是不是「点进去换一页」的页面项（脚本页 / 规则页 / 当前选中项的占位地址）。 */
    private static boolean isPageEntry(ArticleList item) {
        String url = item.getUrl() == null ? "" : item.getUrl().trim();
        if (TextUtils.isEmpty(url)) return false;
        return url.contains("@rule=") || url.contains("@lazyRule=") || isBlankChipUrl(url);
    }

    /**
     * 找出这一页里所有的「状态 chip 行」：连续 ≥2 个 chip 条目，点下去都停在同一个基址上。
     *
     * <p>一条链路一个来源：海阔里「点一下就重算本页」的导航有两套形状（日志实证，聚合听书）：
     * <ul>
     *   <li>分类/热门/评书/榜单/我的：{@code icon_5} + {@code hiker://empty#page=fypage#@rule=js:…}；</li>
     *   <li>推荐榜/完结榜/真人榜：{@code scroll_button} + {@code #noLoading#@lazyRule=…putMyVar()…refreshPage()}。</li>
     * </ul>
     * 形状不同、语义相同：点它不离开这一页，只是换本页的状态。所以不能按 col_type 只认其中一种，
     * 否则另一种既进不了筛选条，又被当海报排进列表（截图里那几张「图标当影片」的大卡）。
     *
     * <p>排除的不是「哪种形状」，而是「哪一行」：
     * <ul>
     *   <li>大类切换行（{@link #isModuleSwitch}：icon* + 只写模块变量再 refreshPage，属于分类栏那一层）；</li>
     *   <li>「当前音质」这类状态选择组（只改自己底色，是详情页的线路，不是列表的子类）；</li>
     *   <li>已经当分类栏的那一行（{@code 站点}，同一行既分类又筛选，点哪边都别扭）；</li>
     *   <li>带组名的筛选组行（组名 + 选项，由 {@link #chipFilterGroups} 按组名收）；</li>
     *   <li>各带各的地址的卡片行（顺丰 icon_4 的 12 个站点、封面各异，那是下一层的唯一入口）。</li>
     * </ul>
     */
    private List<List<ArticleList>> subChipRows(List<ArticleList> items) {
        return subChipRows(items, pickClassRow(items));
    }

    /**
     * @param classRow 这一页的分类栏那一行（分类栏由调用方给：首页/动态分类页才有）。
     *                 目录页/分类页根本没有分类栏，传 null —— 否则「本页唯一那行子类、选中项恰好是它自己」
     *                 会被{@link #pickClassRow}认成分类栏再被{@link #isSameRow}排除掉，
     *                 整行子类（聚合听书热门页的 推荐榜/完结榜/真人榜）既进不了筛选条、也不进列表。
     */
    private List<List<ArticleList>> subChipRows(List<ArticleList> items, List<ArticleList> classRow) {
        List<List<ArticleList>> out = new ArrayList<>();
        for (List<ArticleList> seg : chipSegments(items)) addChipRow(out, seg, classRow);
        return out;
    }

    /**
     * 页面上所有「同一层」的 chip 段，**不经过**「这一行能不能进筛选条」的角色过滤。
     *
     * <p>站点/平台那一层要的是原始分段：它的角色是 SITE，{@code addChipRow} 会以
     * 「是站点层那一行」把它拒收，所以只扫 {@link #subChipRows} 的产物永远看不到平台枚举。
     */
    private List<List<ArticleList>> chipSegments(List<ArticleList> items) {
        List<List<ArticleList>> out = new ArrayList<>();
        if (items == null) return out;
        int i = 0;
        while (i < items.size()) {
            if (!isLayerChipItem(items.get(i))) {
                i++;
                continue;
            }
            // 连续的一段 chip 里可能并着两层：规则常把「站点」和「类型」挨着 push 出来，中间没有分隔块。
            // 「一层」的边界是**点它去哪一份页面**（{@code base@rule=}/{@code base@lazyRule=} 的 base，
            // 且 base 必须真的是份页面/链接，见 {@link #chipLayerKey}）：基址一换就是另一层了。
            // 以前整段一起比基址，两行一并就「基址不一致」整段作废，
            // 站点行和类型行一起掉出筛选条（只剩被 pickClassRow 认成分类栏的那一行）。
            List<ArticleList> seg = new ArrayList<>();
            String base = null;
            int j = i;
            while (j < items.size() && isLayerChipItem(items.get(j))) {
                ArticleList item = items.get(j);
                j++;
                // 「已在当前页」这类占位是这一层的**当前取值**：必须留在行里（踢出去就少一项，
                // 整排只剩一两项时还会被判「不成层」而整行作废），只是不参与比基址 ——
                // 它的地址头是 #noLoading# 这类渲染前缀，拿去比基址会把同一排劈成两段。
                if (isCurrentPagePlaceholder(item)) {
                    seg.add(item);
                    continue;
                }
                // 空地址的选中项没有点击脚本，也就没有基址 —— 它只跟着当前这一段走，
                // 不参与比基址（拿空基址去比会把同一层劈成两段）。
                String b = isSubChipItem(item) ? chipLayerKey(item) : "";
                if (!TextUtils.isEmpty(b)) {
                    if (!seg.isEmpty() && !TextUtils.isEmpty(base) && !base.equals(b)) {
                        out.add(seg);
                        seg = new ArrayList<>();
                        base = b;
                    }
                    if (TextUtils.isEmpty(base)) base = b;
                }
                seg.add(item);
            }
            if (!seg.isEmpty()) out.add(seg);
            i = Math.max(j, i + 1);
        }
        return out;
    }

    /** 一段同基址的 chip 行够不够成「一层」：够、且认得出，就进筛选条；认不出留下断在哪条判据上。 */
    private void addChipRow(List<List<ArticleList>> out, List<ArticleList> row, List<ArticleList> classRow) {
        if (row == null || row.isEmpty()) return;
        if (row.size() == 1) {
            // 单项行只有一种合法身份：**平台/源切换器**。
            // 规则把它渲染成一个按钮（标题里带 ⇄，脚本先读同一个变量再写回它，例如
            // {@code 'dj_showplat',getMyVar('dj_showplat','0')==='1'?'0':'1'}）。
            // 它是「站点」这一层的入口：挂在筛选条最前，类型行排在它后面 —— 层级顺序按规则渲染顺序走。
            if (isSwitcherChip(row.get(0))) {
                out.add(row);
                SpiderDebug.log(TAG, "筛选 站点切换器 → 分类组首项 name=%s", chipName(row.get(0).getTitle()));
            }
            return;
        }
        if (isStateChipRow(row, classRow)) {
            out.add(row);
        } else if (SpiderDebug.isEnabled()) {
            // 这一行看着是「一排并列 chip」却不进筛选条：把断在哪一条判据上记下来，
            // 下次对日志就能直接看出是形状不认识、还是被当成分类栏排掉了。
            SpiderDebug.log(TAG, "筛选 跳过 chip 行 原因=%s 项=%d %s", stateChipRowReject(row, classRow), row.size(), chipRowNames(row));
        }
    }

    /**
     * 「你已经在当前页」这种占位 chip：脚本只返回一句 {@code toast://已在当前页}。
     *
     * <p>它是选中态的替身（规则把当前页那一项的地址换成了死 toast），既不是一层里的选项，
     * 也不该参与「同基址」比较 —— 拿它比基址，整行（首页+分类+榜单）会被判「基址不一致」而作废，
     * 表现就是那一排子类既不进筛选条、又在列表里排成几张无图卡。
     */
    private static boolean isCurrentPagePlaceholder(ArticleList item) {
        if (item == null) return false;
        String url = item.getUrl() == null ? "" : item.getUrl().trim();
        if (TextUtils.isEmpty(url)) return false;
        if (actionHead(url).startsWith("toast://")) return true;
        // 规则把当前项写成「点一下只弹一句已在当前页」的脚本时，地址头是 #noLoading# 这类渲染前缀，
        // 只看头就认不出来 —— 于是这一项按「基址不同」把同一排 chip 劈成两段或整个作废
        // （音乐首页 首页/分类/榜单 三项只进两项、分类页整排掉进列表就是这么来的）。
        // 判据落在脚本载荷上：吐出来的地址就是 toast://，且文案是「已在当前…」。
        if (!url.startsWith("#noLoading#")) return false;
        String script = scriptPayload(url);
        return script.contains("toast://") && script.contains("已在当前");
    }

    /** 一项地址里的脚本载荷（{@code @rule=}/{@code @lazyRule=} 之后那段），没有脚本返回空串。 */
    private static String scriptPayload(String rawUrl) {
        if (rawUrl == null) return "";
        int at = -1;
        for (String mark : LAZY_MARKS) {
            int one = rawUrl.indexOf(mark);
            if (one >= 0 && (at < 0 || one < at)) at = one;
        }
        return at < 0 ? "" : rawUrl.substring(at);
    }

    /**
     * 「停在本页、只换状态」的 chip 行的全部判据 —— 分类/筛选这条链路只留这一处。
     *
     * <p>这条链路改过很多轮：判据一旦在多处各写一份，就会有地方按行收、有地方按类型排，
     * 同一页两个渲染通道互相打架。所以只留这一个方法，{@link #subChipRows} 用它，
     * 原生列表顶部那条二级筛选条也只用它的产物。
     */
    private boolean isStateChipRow(List<ArticleList> row, List<ArticleList> classRow) {
        return stateChipRowReject(row, classRow).isEmpty();
    }

    /** {@link #isStateChipRow} 认不出来的原因（空串 = 认出来了）。判据只有这一处，日志也只报这一处。 */
    private String stateChipRowReject(List<ArticleList> row, List<ArticleList> classRow) {
        // 判据不在方法里重复一遍：角色由 {@link #classifyRow} 判一次，这里只把角色翻译成
        // 「能不能进筛选条 / 为什么不能」。任何一处改动都只会改到同一个答案。
        CtrlRow cr = roleOfRow(row);
        switch (cr.role) {
            case MODULE:
                return "大类切换行";
            case SITE:
                // 站点是分类栏那一层（一级），它的子集（分类）才是筛选；反过来就是层级倒置。
                return "是站点层那一行";
            case CLASS:
                return isSameRow(row, classRow) ? "是分类栏那一行" : "";
            case DIM:
                // 「类型/地区/年份/排序」这类行，组名就是这一组筛选的名字，本来就是筛选条的内容。
                // 以前这里一票否决，4K影视 分类页的四个真筛选组全被跳过，筛选条就没了。
                return "";
            case STATE:
                return "";
            case SWITCHER:
                return "";
            default:
                return TextUtils.isEmpty(cr.why) ? "认不出的 chip 行" : cr.why;
        }
    }

    private static String chipRowNames(List<ArticleList> row) {
        StringBuilder sb = new StringBuilder();
        for (ArticleList item : row) sb.append('[').append(chipName(item.getTitle())).append(']');
        return sb.toString();
    }

    /**
     * 本页内可展开的栏目行：脚本自己带 {@code toast://已展开} 与 {@code toast://已收起} 两条返回，
     * 也就是「点一下在本页展开这一节、再点一下收起」。
     *
     * <p>判据只看脚本自己写了什么，不看站名、不看标题里的 △▽：
     * 故事会♢ 的 detail_find_rule 就是 {@code putVar('item', …) + refreshPage(false) + 'toast://已展开' + item}。
     */
    private static boolean isExpandableSection(ArticleList item) {
        if (item == null) return false;
        String url = item.getUrl() == null ? "" : item.getUrl();
        return url.contains("已展开") && url.contains("已收起");
    }

    /**
     * 阅读类里「地址是 {@code hiker://empty} 但挂着 {@code @rule=}」的正文行。
     *
     * <p>本体里这种条目点开就是「跑这条脚本出一页正文」（故事会一期展开后 push 出来的那 17 篇、
     * 期刊目录里 {@code $('hiker://empty#noHistory#').rule((title,href)=>…)} 的写法都是它）。
     * 它没有可抓的页面地址，但它是**内容**，不能按「分区标题/无地址文本行」丢掉。
     */
    private static boolean isScriptedTextLeaf(ArticleList item) {
        if (item == null) return false;
        String type = item.getType() == null ? "" : item.getType().trim();
        if (!type.startsWith("text")) return false;
        String url = item.getUrl() == null ? "" : item.getUrl().trim();
        return url.startsWith("hiker://empty") && url.contains("@rule=");
    }

    /**
     * 「某一层」里的一项：正常 chip，或规则把**当前取值**写成空地址的那种 chip。
     *
     * <p>{@code UI.chip} 选中态的地址是 {@code hiker://empty}（不带脚本），按 {@link #isSubChipItem}
     * 它不算 chip —— 于是它在分段时成了行边界：它前面那段、后面那段各算一段，它自己谁都不收。
     * 表现就是这一层「少一项，而且缺的正好是当前选中那一项」：4K影视的分类栏 5 个大类里，
     * 当前大类那一项消失，筛选条上这一组永远没有选中态（{@code 筛选 组=5 站点:4}）。
     *
     * <p>所以分段的判据放宽到「控件型 + 有标题 + 地址是空控件地址」，基址仍只由带脚本的项给
     * （见 {@link #subChipRows}），空地址项跟着它所在的那一段走。
     */
    private static boolean isLayerChipItem(ArticleList item) {
        if (item == null) return false;
        // 本页内「展开/收起这一栏」的条目是内容，不是导航：它不改基址、不换页，
        // 只是写一个本页变量后 refreshPage（故事会一期的那 16 个栏目）。
        if (isExpandableSection(item)) return false;
        // 本页当前项（toast 占位）也是这一行的一员：它是当前取值，不是行边界。
        if (isCurrentPagePlaceholder(item)) {
            String col = item.getType() == null ? "" : item.getType().trim().toLowerCase();
            return col.startsWith("scroll") || col.startsWith("flex") || col.startsWith("icon")
                    || col.startsWith("text");
        }
        if (isSubChipItem(item)) return true;
        if (isPagingChip(item)) return false;
        String col = item.getType() == null ? "" : item.getType().trim().toLowerCase();
        if (!col.startsWith("scroll_button") && !col.startsWith("flex_button")) return false;
        String url = item.getUrl() == null ? "" : item.getUrl().trim();
        if (!isBlankChipUrl(url)) return false;
        return !TextUtils.isEmpty(chipName(item.getTitle()));
    }

    /** 状态 chip 行的一员：图标/按钮型，且点它带脚本（换页或重算本页），不是纯占位。 */
    private static boolean isSubChipItem(ArticleList item) {
        if (item == null) return false;
        // 翻页按钮（下一页/加载更多/上一页）不是本页的子类：它们的地址同样停在同一个基址，
        // 混进「分类」组，筛选条上就会出现一个「点下一页」的选项。
        if (isPagingChip(item)) return false;
        if (isIconItem(item)) return isPageEntry(item);
        String col = item.getType() == null ? "" : item.getType().trim().toLowerCase();
        String url = item.getUrl() == null ? "" : item.getUrl().trim();
        boolean scripted = url.contains("@rule=") || url.contains("@lazyRule=");
        // text_*/rich_text 通常是说明行/分区标题（地址是 hiker://empty），不该收；
        // 但规则把「站点/平台」这一层的枚举做成竖排文字项时（UI.text 推出来的 10 个平台），
        // 它们每一项都带点击脚本，那就是真正的取值来源，必须收，否则站点这一层只能靠一个 ⇄ 按钮翻，
        // 永远拿不到「七猫/河马/星芽…」这些可选项。
        if (col.startsWith("text")) return scripted;
        if (!col.startsWith("scroll_button") && !col.startsWith("flex_button")) return false;
        return scripted;
    }

    /** 翻页/加载更多的按钮（与 {@link #rememberNextPage} 同一套文案判据，另加「上一页」）。 */
    private static boolean isPagingChip(ArticleList item) {
        String title = chipName(item.getTitle());
        if (TextUtils.isEmpty(title)) return false;
        String name = title.replaceAll("[\\s›»>→]", "");
        String lower = name.toLowerCase();
        return name.startsWith("下一页") || name.startsWith("下页") || name.startsWith("下一頁")
                || name.startsWith("上一页") || name.startsWith("上一頁")
                || lower.startsWith("next") || lower.startsWith("prev")
                || name.startsWith("加载更多") || name.startsWith("載入更多")
                || name.startsWith("查看更多") || name.startsWith("上拉加载") || name.startsWith("点击加载")
                || name.equals("更多") || name.equals("加载")
                || lower.startsWith("loadmore") || lower.startsWith("load more");
    }

    private static boolean hasStateChip(List<ArticleList> row) {
        for (ArticleList item : row) if (isStateChipOf(item)) return true;
        return false;
    }

    /**
     * 这一行是不是「停在同一页、只换状态」的 chip 行：每一项点下去重新渲染的都是同一个基址。
     *
     * <p>必须加这条，否则「子目录卡片行」会被当成子类行：icon_4 的站点卡片（顺丰的 12 个站点、
     * 封面各异、点下去各去各的一页）和聚合听书的 分类/热门/评书/榜单/我的 一样是「一大排 icon」，
     * 只按数量与长短去挑，最长的那行常常正是站点卡片行 —— 那行一旦被当成子类搬进筛选条，
     * 列表里就再没有进入下一层的入口了。子类 chip 的地址去掉 {@code @rule=}/{@code @lazyRule=}
     * 之后是同一个覆盖页（{@code hiker://empty#page=fypage#} / {@code #noLoading#}），
     * 站点卡片各带各的地址。
     *
     * <p>选中项被规则置空（{@code hiker://empty}）时不参与比较：它只是当前态占位。
     */
    private static boolean sameBaseRow(List<ArticleList> row) {
        String base = null;
        int n = 0;
        for (ArticleList item : row) {
            String url = item.getUrl() == null ? "" : item.getUrl().trim();
            if (isBlankChipUrl(url)) continue;
            String b = chipBaseOf(url);
            if (TextUtils.isEmpty(b)) return false;
            if (base == null) base = b;
            else if (!base.equals(b)) return false;
            n++;
        }
        return n >= 2;
    }

    /**
     * 平台/源切换器：规则把它渲染成一个按钮（标题里带 ⇄/↔），点一下换到下一个源。
     *
     * <p>判据来自规则的脚本本身，不看站点名：脚本**先读同一个变量、再把它写回翻转值**
     * （{@code ('dj_showplat',getMyVar('dj_showplat','0')==='1'?'0':'1')}）。
     * 写固定取值的档位 chip（{@code ('dj_area_hema','10@强爽男频')}）没有这种自读自写，
     * 所以不会被误当成切换器。
     */
    private static boolean isSwitcherChip(ArticleList item) {
        if (item == null) return false;
        String title = chipName(item.getTitle());
        if (!TextUtils.isEmpty(title)
                && (title.contains("⇄") || title.contains("⇋") || title.contains("⇆") || title.contains("↔"))) return true;
        String url = item.getUrl() == null ? "" : item.getUrl().trim();
        return isSwitcherUrl(url);
    }

    /** 只看脚本的切换器判据（{@link #isSwitcherChip} 与筛选重放共用这一处）。 */
    private static boolean isSwitcherUrl(String url) {
        if (TextUtils.isEmpty(url)) return false;
        if (!url.contains("@lazyRule=") || url.contains("@rule=")) return false;
        java.util.regex.Matcher m = SWITCH_KEY.matcher(url);
        while (m.find()) {
            String key = m.group(1);
            if (TextUtils.isEmpty(key)) continue;
            // 同一个键既被 getMyVar 读、又作为 putMyVar 的参数出现：这是自读自写的翻转按钮
            if (url.contains("putMyVar('" + key + "'") || url.contains("putMyVar(\"" + key + "\"")
                    || url.contains("('" + key + "',") || url.contains("(\"" + key + "\",")) return true;
        }
        return false;
    }

    private static final java.util.regex.Pattern SWITCH_KEY = java.util.regex.Pattern.compile(
            "getMyVar\\(\\s*['\"]([^'\"]+)['\"]");

    /**
     * chip 点击脚本里被写入的**字面量**变量键：{@code putMyVar('k', v)} 或 {@code ('k', v)}。
     *
     * <p>只认「引号包住的整键 + 紧跟逗号」：{@code putMyVar('dj_area_'+plat, v)} 这种拼出来的键匹配不到，
     * 正是靠这一点把「站点（同一个键）」和它的子类（键随上层取值变）分开。
     */
    private static final java.util.regex.Pattern CHIP_VAR = java.util.regex.Pattern.compile(
            "(?:putMyVar\\(\\s*|\\()['\"]([A-Za-z0-9_$]+)['\"]\\s*,");

    /** 同一件事的宽口径版本：键允许任意非引号字符（规则常写中文键），只用来给筛选组取名。 */
    private static final java.util.regex.Pattern CHIP_VAR_ANY = java.util.regex.Pattern.compile(
            "(?:putMyVar\\(\\s*|\\()['\"]([^'\"\\s]{1,24})['\"]\\s*,");

    /** 「站点/平台」这一层的筛选组名（通用词，不是站点名）。 */
    private static final String SITE_LAYER_GROUP = "站点";

    /** 本页页签行（首页/分类/榜单这类）的筛选组名：**换这一页的状态**，层级在子类之上。 */
    private static final String PAGE_TAB_GROUP = "页签";

    /** 这一段 chip 里有没有切换器（用于把「站点」那一层排到类型行前面）。 */
    /**
     * 目录层的兜底：本页只剩一排「站点层形状」的 chip，而这一页**没有站点层**（整页没有 ⇄）。
     *
     * <p>形状是「整行写同一个字面量键 + 点哪项都在本页重算」，8.83 里这有两种语义：
     * 有 ⇄ 的页面那是「⇄ 展开的平台枚举」（站点层），没有 ⇄ 的页面那是**本页的子类**
     * ——期刊/书籍点开一期之后，正文就是这一期的栏目（开卷故事/笑话/新传说…），
     * 规则用 {@code putMyVar}+{@code refreshPage} 换栏目，页面上根本没有「站点」这一层。
     * 判据只有「整页有没有 ⇄」这一条结构事实，不猜站点名。
     *
     * <p>只对目录层开放（首页/分类页仍按站点组→维度组→分类组的分层走），
     * 因为目录层没有站点组的出口：这里若不收，这一排 chip 既进不了筛选、也排不出海报，
     * 整页就只剩一句「这里什么都没有」（故事会书籍页就是这样）。
     */
    private boolean rescueSiteOnlyRow(List<List<ArticleList>> rows, List<ArticleList> items) {
        if (rows == null || rows.isEmpty()) return false;
        if (hasSwitcher(items)) return false;
        for (List<ArticleList> row : rows) if (!isSiteLayerRow(row)) return false;
        SpiderDebug.log(TAG, "筛选 目录层只剩一排同键 chip 且本页无 ⇄ → 按本页子类收 项=%d %s",
                rows.get(0).size(), chipRowNames(rows.get(0)));
        return true;
    }

    private static boolean hasSwitcher(List<ArticleList> row) {
        if (row == null) return false;
        for (ArticleList item : row) if (isSwitcherChip(item)) return true;
        return false;
    }

    /**
     * 一项 chip 属于哪一层：{@code 基址|控件族}。
     *
     * <p>基址（{@code base@rule=}/{@code base@lazyRule=} 的 base）说明「点它去哪一份页面」；
     * 控件族（icon / scroll_button / flex_button）说明「它在页面上是哪一排」。
     * 两个都相同才算同一层 —— 规则常把两排不同层的 chip 挨着 push 出来（站点那排是 flex_button，
     * 类型那排是 scroll_button），基址却都是 {@code #noLoading#}：只看基址会把两层并成一行，
     * 站点那一个切换按钮就混进类型那一排，跟着筛选条每次刷新都翻一次。
     */
    private static String chipLayerKey(ArticleList item) {
        if (item == null) return "";
        String url = item.getUrl() == null ? "" : item.getUrl().trim();
        String base = chipBaseOf(url);
        // 层边界只认「一份页面」：@lazyRule 前面那截是链接（有 scheme，或以 / 开头的站内路径），
        // 才说明「点它去哪一份页面」。不是链接时它是脚本的入参取值本身
        // （规则写 $(id).lazyRule((n,title,id)=>{…}, '首页视频', '国产', '4')，基址就是 "4"），
        // 按取值比基址会把一整排枚举切成 N 个单项段；每段又因「单条不成行」被整段丢掉，
        // 结果就是整排筛选在宿主里凭空消失（含羞草：5 个类型 + 4 个排序全没了）。
        // 控件族仍然照切：规则把「站点」和「类型」两排挨着 push、基址都是 #noLoading# 时，
        // 那两排的分别只剩 flex_button / scroll_button，不能并成一行。
        String key = isLinkBase(base) ? base : "";
        return key + "|" + chipColFamily(item.getType());
    }

    /** 基址是不是「一份页面/链接」。纯取值（"2"、"4"、空串）不算，不作层边界。 */
    private static boolean isLinkBase(String base) {
        if (TextUtils.isEmpty(base)) return false;
        if (base.contains("://")) return true;
        return base.startsWith("/") || base.startsWith("hiker:") || base.startsWith("file:")
                || base.startsWith("absolute-path");
    }

    private static String chipColFamily(String colType) {
        String col = colType == null ? "" : colType.trim().toLowerCase();
        if (col.startsWith("icon")) return "icon";
        if (col.startsWith("scroll")) return "scroll";
        if (col.startsWith("flex")) return "flex";
        return col;
    }

    /** chip 地址去掉点击脚本后的那部分（{@code base@rule=…} / {@code base@lazyRule=…}）。 */
    /**
     * chip 地址去掉点击脚本、再去掉已知宿主标记后的那部分（{@code base@rule=…} / {@code base@lazyRule=…}）。
     *
     * <p>标记（{@code #noLoading#}{@code #noRecordHistory#}…）不进基址：同一条规则渲染同一排 chip 时，
     * 选中项与其它项的标记本来就不一样（聚合大全V2 影视那一排是 {@code #noLoading#} 对
     * {@code #noLoading##noRecordHistory#}）。按带标记的原文比，一整排会被劈成两层，
     * 第一段被当分类栏排掉、第二段被当站点层收走，「精选推荐/电影/剧集/综艺/动漫」就只剩一个。
     * 真正决定层次的是「点它去哪一份页面」，也就是去掉标记后的地址。
     */
    private static String chipBaseOf(String url) {
        if (TextUtils.isEmpty(url)) return "";
        int at = url.indexOf("@rule=");
        if (at < 0) at = url.indexOf("@lazyRule=");
        if (at < 0) return "";
        return com.fongmi.hiker.engine.HikerEngine.stripPathTags(url.substring(0, at)).trim();
    }

    private static int pageEntryCount(List<ArticleList> row) {
        int n = 0;
        for (ArticleList item : row) if (isPageEntry(item)) n++;
        return n;
    }

    /**
     * 大类切换行：行内每一项都是 {@link #isModuleSwitch}。
     *
     * <p>不能写成「每项都含 refreshPage」：子类 chip 正常就是 {@code putMyVar + refreshPage} 重算本页，
     * 那样判会把「推荐榜/完结榜/真人榜」这种本页档位行误判成大类行，子类又回不到筛选条。
     */
    private boolean isModuleRow(List<ArticleList> row) {
        if (row == null || row.isEmpty()) return false;
        for (ArticleList item : row) {
            if (!isModuleSwitch(item)) return false;
        }
        return true;
    }

    /**
     * 状态 chip 行 → 「分类」筛选组的取值。
     *
     * <p>一行是导航（分类/热门/评书/榜单/我的），另一行是这一页的榜单档位（推荐榜/完结榜/真人榜），
     * 点哪一项都是「本页按新状态重算」，所以并成一组：分开挂宿主筛选条只有一行，第二行就没地方摆了。
     * 清洗复用 {@link #chipsGroupValues}：去组名、去折叠/展开口、空地址回填缓存。
     */
    private JSONArray subChipValues(List<ArticleList> items) throws Exception {
        return subChipValues(items, pickClassRow(items));
    }

    private JSONArray subChipValues(List<ArticleList> items, List<ArticleList> classRow) throws Exception {
        return subChipValues(items, classRow, false);
    }

    /**
     * @param rescueOnSiteOnly 目录层传 true：本页只有一排「站点层形状」的 chip 且没有 ⇄ 时，
     *                         把它们按本页子类收下（见 {@link #rescueSiteOnlyRow}）。
     */
    private JSONArray subChipValues(List<ArticleList> items, List<ArticleList> classRow,
                                    boolean rescueOnSiteOnly) throws Exception {
        return chipLayerValues(items, classRow, false, rescueOnSiteOnly);
    }

    /** 筛选组的名字与选项数，一行日志看完（哪一组空/少项一眼就能对出来）。 */
    private static String chipGroupSummary(JSONArray filters) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < filters.length(); i++) {
            JSONObject g = filters.optJSONObject(i);
            if (g == null) continue;
            if (sb.length() > 0) sb.append(' ');
            sb.append(g.optString("name")).append(':').append(g.optJSONArray("value") == null ? 0 : g.optJSONArray("value").length());
        }
        return sb.toString();
    }

    /** 站点/平台那一层（一级筛选）：行内每一项都写同一个字面量变量键，或这一行是平台切换器。 */
    private JSONArray subSiteValues(List<ArticleList> items, List<ArticleList> classRow) throws Exception {
        return chipLayerValues(items, classRow, true);
    }

    /**
     * 按「层」取值：{@code site=true} 只取站点那一层，{@code false} 只取它的下级（类型/档位）。
     *
     * <p>判据来自规则自己的脚本，不看站点名也不看形状：一项 chip 的点击脚本若把**同一个字面量键**
     * 写成不同取值（{@code putMyVar('dj_plat','hema')}），这一行是「单选一层」= 站点/平台；
     * 若键是拼出来的（{@code putMyVar('dj_area_'+plat, v)}）、或每项各开自己的页面，那就是上层取值下面的子类。
     * 以前两层并成一组，条上只能选一个，选了站点就把类型位占了 —— 层级和切换一起坏掉。
     */
    private JSONArray chipLayerValues(List<ArticleList> items, List<ArticleList> classRow, boolean site) throws Exception {
        return chipLayerValues(items, classRow, site, false);
    }

    /**
     * @param rescueOnSiteOnly 本页只剩「站点层形状」的那一排 chip 时，是否照样收成子类。
     *                         只有目录层会传 true，见 {@link #rescueSiteOnlyRow}。
     */
    private JSONArray chipLayerValues(List<ArticleList> items, List<ArticleList> classRow, boolean site,
                                      boolean rescueOnSiteOnly) throws Exception {
        JSONArray values = new JSONArray();
        Set<String> seen = new HashSet<>();
        List<List<ArticleList>> rows = site ? siteLayerRows(items, classRow) : subChipRows(items, classRow);
        boolean rescue = !site && rescueOnSiteOnly && rescueSiteOnlyRow(rows, items);
        // 站点行排在最前（上层在上），其余按规则渲染顺序 —— 顺序不靠条目碰巧的先后。
        List<List<ArticleList>> ordered = new ArrayList<>();
        for (List<ArticleList> row : rows) if (isSiteLayerRow(row)) ordered.add(row);
        for (List<ArticleList> row : rows) if (!isSiteLayerRow(row)) ordered.add(row);
        for (List<ArticleList> row : ordered) {
            if (isSiteLayerRow(row) != site && !rescue) continue;
            // 含 ⇄ 的那一行是「站点层入口」：⇆ + 收藏/搜索/上新页 tab 这些按钮挨着排。
            // 它除 ⇆ 之外的成员都不是平台（日志实证：短剧页 站点:1 的唯一一项就是「短剧上新」，
            // 本体那一排站点是 七猫短剧/河马短剧/…）。只有整行都写同一个字面量键、真的在枚举时才收。
            if (site && hasSwitcher(row) && TextUtils.isEmpty(uniformChipKeys(row))) {
                if (SpiderDebug.isEnabled()) {
                    SpiderDebug.log(TAG, "筛选 跳过站点入口行（含 ⇄、非枚举） 项=%d %s", row.size(), chipRowNames(row));
                }
                continue;
            }
            JSONArray chips = chipsGroupValues(row);
            for (int i = 0; i < chips.length(); i++) {
                JSONObject chip = chips.optJSONObject(i);
                if (chip == null) continue;
                String key = chip.optString("n") + "|" + chip.optString("v");
                if (!seen.add(key)) continue;
                values.put(chip);
            }
        }
        return values;
    }

    /**
     * 「站点/平台」那一层的 chip 行：带自己组名的行（类型/地区/年份/排序…）是**它自己的维度组**，不是站点层。
     *
     * <p>{@link #subChipRows} 会先把组名剔除 —— 组名是不可点的空地址 chip，不算 chip 段的一员，于是
     * 「类型」「地区」「年份」这三行在段里都变成「没有组名、每项都写同一个字面量键（sd_path）」的行，
     * 一模一样地符合 {@link #isSiteLayerRow} 的第二条判据：三行全被并进一级筛选的「站点」组
     * （日志里 站点:63 = 类型28 + 地区16 + 年份18 + …），同一排选项既在「类型」组又出现在「站点」组，
     * 而一个组里同时出现好几个「当前值」（每行一个空地址），宿主只认「唯一 sel」的那一套就整排失效，
     * 选中态只能落回第一个。判据要回到 {@link #controlRows}（组名还在行里）上看：行里有组名 → 跳过。
     *
     * <p>「站点：」「来源：」这种行标签本身是站点层的名字，仍然算站点层（不跳过）。
     */
    private List<List<ArticleList>> siteLayerRows(List<ArticleList> items, List<ArticleList> classRow) {
        List<List<ArticleList>> out = new ArrayList<>();
        if (items == null) return out;
        // 站点层从这里直接按角色取：subChipRows 那条路会把整行判成「是站点层那一行」再拒收，
        // 于是站点组只能靠 chipFilterGroups 第②段捡漏（Av大聚合的「站点：」组就是这么来的，
        // 而同一页另一处判据又说它不该进筛选）。现在角色是唯一的答案，站点层只在这里取一次。
        CtrlPlan plan = plan(items);
        java.util.Set<ArticleList> taken = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        for (CtrlRow cr : plan.rows) {
            if (cr.role == RowRole.SWITCHER) {
                if (isSwitcherChip(cr.items.get(0))) {
                    out.add(cr.items);
                    taken.add(cr.items.get(0));
                }
                continue;
            }
            if (cr.role != RowRole.SITE) continue;
            // 一行里站点和类型挨着 push（中间没有分隔块）时，按「点它去哪一份页面」再切一层，
            // 只留站点那一层 —— 类型/地区这些是站点下面的维度组，不能混进站点组。
            for (List<ArticleList> seg : splitLayerSegments(cr.items)) {
                if (isSiteLayerRow(seg) || hasSwitcher(seg)) {
                    out.add(seg);
                    for (ArticleList it : seg) taken.add(it);
                }
            }
        }
        // 竖排文字枚举（text_*）进不了 plan.rows —— controlRows 只认 scroll_button/flex_button ——
        // 但规则确实用它在「站点/平台」这一层取值：聚合大全V2 短剧点 ⇄ 之后 push 的十个平台是
        // text_1，每条都 putMyVar('dj_plat',…)+refreshPage。只按控件行取，站点这一层永远空着。
        // 这里必须扫「原始分段」而不是 subChipRows 的产物：那一行角色是 SITE，addChipRow 会以
        // 「是站点层那一行」把它拒收（日志实证：扫产物时这一行根本看不见，站点组仍只有一项）。
        java.util.Set<ArticleList> labelled = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        for (CtrlRow cr : plan.rows) {
            if (filterTagIndex(cr.items) < 0) continue;
            for (ArticleList it : cr.items) labelled.add(it);
        }
        for (List<ArticleList> row : chipSegments(items)) {
            if (!isEnumerationRow(row)) continue;
            if (taken.contains(row.get(0))) continue;
            if (labelled.contains(row.get(0))) continue;
            out.add(row);
            for (ArticleList it : row) taken.add(it);
            if (SpiderDebug.isEnabled()) {
                SpiderDebug.log(TAG, "筛选 站点枚举行 项=%d 写入口径=%s %s",
                        row.size(), uniformChipKeys(row), chipRowNames(row));
            }
        }
        return out;
    }

    /**
     * 这一行是不是「站点/平台」这一层的枚举：≥2 项、不含 ⇄（⇄ 是入口不是取值）、
     * 每项写的变量一口径相同且不含拼接键、且都盯在本页重算（{@code @lazyRule}+{@code refreshPage}）。
     *
     * <p>「一口径相同」才是枚举的形状：平台的每一项都是同一组键
     * （{@code dj_plat}/{@code dj_flt}/{@code dj_showplat}）写的；
     * 而 {@code [七猫短剧 ⇄][收藏][短剧上新][搜索]} 那种入口行里，⇄ 只写 {@code dj_showplat}、
     * 短剧上新写的是 {@code 'dj_area_'+平台} 这种由上层拼出来的键 —— 口径不同，不是枚举。
     * 拼接键本身就是「子类」的标志（键随上层取值变），带它的行一律不当站点层。
     */
    private boolean isEnumerationRow(List<ArticleList> row) {
        if (row == null || row.size() < 2) return false;
        // 整行 icon* 切换卡是「大类」那一层（影视/音乐/听书/短剧），不是站点/平台枚举：
        // 它们同写一个键（ak_module）也是同键，但那换的是大类，跟站点层的平台没有任何关系。
        // 把大类行算成平台枚举，站点层就永远只会取到大类的名字，⇄ 也永远不会被代点摊开。
        if (isModuleRow(row)) return false;
        if (hasSwitcher(row)) return false;
        if (TextUtils.isEmpty(uniformChipKeys(row))) return false;
        return stateOnSamePage(row);
    }

    /** 行内每项「写了哪些字面量键」完全一样时返回那份口径；含拼接键（子类）或有一项不写键就返回空。 */
    private static String uniformChipKeys(List<ArticleList> row) {
        String sig = null;
        for (ArticleList item : row) {
            String one = chipKeySignature(item);
            if (TextUtils.isEmpty(one) || one.startsWith(CONCAT_MARK)) return "";
            if (sig == null) sig = one;
            else if (!sig.equals(one)) return "";
        }
        return sig == null ? "" : sig;
    }

    /** 拼接键标志：{@code putMyVar('dj_area_'+plat, v)} / {@code ('dj_area_'+p, a)} —— 键由上层拼出来 = 子类。 */
    private static final String CONCAT_MARK = "+";

    private static final java.util.regex.Pattern CHIP_KEY_CONCAT = java.util.regex.Pattern.compile(
            "(?:putMyVar\\(\\s*|\\()['\"][^'\"]+['\"]\\s*\\+");

    /** 一项 chip 点击脚本的「写入口径」：写了哪些字面量键（排序后拼接）；含拼接键时前面加 {@link #CONCAT_MARK}。 */
    private static String chipKeySignature(ArticleList item) {
        if (item == null) return "";
        String url = item.getUrl() == null ? "" : item.getUrl().trim();
        if (TextUtils.isEmpty(url)) return "";
        java.util.Set<String> keys = new java.util.TreeSet<>();
        java.util.regex.Matcher m = CHIP_VAR.matcher(url);
        while (m.find()) keys.add(m.group(1));
        boolean concat = CHIP_KEY_CONCAT.matcher(url).find();
        if (keys.isEmpty() && !concat) return "";
        StringBuilder sb = new StringBuilder();
        if (concat) sb.append(CONCAT_MARK);
        for (String key : keys) sb.append(key).append(',');
        return sb.toString();
    }

    /** 把一行控件按「点它去哪一份页面」的基址切段：基址一换就是另一层。 */
    private static List<List<ArticleList>> splitLayerSegments(List<ArticleList> row) {
        List<List<ArticleList>> out = new ArrayList<>();
        if (row == null) return out;
        List<ArticleList> seg = new ArrayList<>();
        String base = null;
        for (ArticleList item : row) {
            if (!isLayerChipItem(item)) continue;
            if (isCurrentPagePlaceholder(item)) {
                seg.add(item);
                continue;
            }
            String b = isSubChipItem(item) ? chipLayerKey(item) : "";
            if (!TextUtils.isEmpty(b)) {
                if (!seg.isEmpty() && !TextUtils.isEmpty(base) && !base.equals(b)) {
                    out.add(seg);
                    seg = new ArrayList<>();
                    base = b;
                }
                if (TextUtils.isEmpty(base)) base = b;
            }
            seg.add(item);
        }
        if (!seg.isEmpty()) out.add(seg);
        return out;
    }

    /**
     * 这一行是不是「站点/平台」那一层。
     *
     * <p>两条判据都出自规则写法：①行内有平台切换器（自读自写的 ⇄）；②行内每一项都写同一个字面量变量键。
     * 第二条覆盖「切换器展开后推出来的平台枚举」（{@code UI.text('河马短剧')} + {@code putMyVar('dj_plat','hema')}），
     * 那种行没有 ⇄ 标记，但确实是站点层，不能掉进子类里。
     */
    private static boolean isSiteLayerRow(List<ArticleList> row) {
        if (row == null || row.isEmpty()) return false;
        if (hasSwitcher(row)) return true;
        // 站点/平台枚举是「同页换源」：点它写同一个变量再重算这一页，人不离开本页。
        // 另一排长得一模一样的 chip 是「换一份页面」（聚合大全V2 音乐的 首页/分类/榜单，
        // 脚本里没有 refreshPage，返回的是另一个 hiker://page）—— 那属于本页的子类，不是站点层。
        // 只按「写同一个字面量键」收，这两种就被并成一层：站点组里混进 tab 页、tab 页又进不了
        // 「分类」组，音乐那一页筛选整条是空的。
        if (!stateOnSamePage(row)) return false;
        return !TextUtils.isEmpty(rowVarKey(row));
    }

    /**
     * 行内每一项都是「盯在本页重算状态」：点击走 {@code @lazyRule=} 并 {@code refreshPage}。
     *
     * <p>换页（{@code @rule=}）且不重算本页的那一项，说明点它是打开另一份页面 —— 那不是站点枚举。
     * 判据只用规则脚本里的这两个事实，不看站点名、不看类名。
     */
    private static boolean stateOnSamePage(List<ArticleList> row) {
        if (row == null || row.isEmpty()) return false;
        for (ArticleList item : row) {
            if (item == null) return false;
            String url = item.getUrl() == null ? "" : item.getUrl().trim();
            if (TextUtils.isEmpty(url)) return false;
            if (url.contains("@rule=") && !url.contains("refreshPage")) return false;
        }
        return true;
    }

    /** 行内所有 chip 都写同一个字面量键时返回该键；有一项不是（键是表达式/没有点击脚本）就返回 null。 */
    private static String rowVarKey(List<ArticleList> row) {
        String key = null;
        for (ArticleList item : row) {
            String k = chipVarKey(item);
            if (TextUtils.isEmpty(k)) return null;
            if (key == null) key = k;
            else if (!key.equals(k)) return null;
        }
        return key;
    }

    /** 一项 chip 的点击脚本里被写入的字面量变量键（{@code putMyVar('k', …)} / {@code ('k', …)}）。 */
    private static String chipVarKey(ArticleList item) {
        if (item == null) return null;
        String url = item.getUrl() == null ? "" : item.getUrl().trim();
        if (TextUtils.isEmpty(url)) return null;
        java.util.regex.Matcher m = CHIP_VAR.matcher(url);
        if (m.find()) return m.group(1);
        return null;
    }

    /**
     * 无名 chip 行的组名：取这行每一项脚本里**都出现的同一个**「被写入的键」字面量。
     *
     * <p>与 {@link #chipVarKey} 的区别只在「认不认非 ASCII 的键」：那里限制成
     * {@code [A-Za-z0-9_$]+}，因为它的结论要参与站点层/维度的角色判定，宁严勿宽；
     * 这里只用来给筛选组起名字，规则常把键写成中文（{@code putMyVar("首页视频分类", v)}），
     * 收紧就会退化成「分类/筛选2」这种没有信息量的名字。一处取不到、或者各项不一致，就返回空串让调用方兜底。
     */
    private static String uniformChipKeyAny(List<ArticleList> row) {
        if (row == null || row.isEmpty()) return "";
        String key = null;
        for (ArticleList item : row) {
            String url = item == null || item.getUrl() == null ? "" : item.getUrl().trim();
            java.util.regex.Matcher m = CHIP_VAR_ANY.matcher(url);
            if (!m.find()) return "";
            String k = m.group(1);
            if (TextUtils.isEmpty(k)) return "";
            if (key == null) key = k;
            else if (!key.equals(k)) return "";
        }
        return key == null ? "" : key;
    }

    /**
     * 规则声明（hiker-core 交接的是 JSON 文本）→ 宿主的 {@code org.json} 对象。
     * 不是合法对象就当没有声明，让下面回退到倒推。
     */
    private static JSONObject parseDeclaredHome(String json) {
        if (TextUtils.isEmpty(json)) return null;
        try {
            return new JSONObject(json);
        } catch (Exception e) {
            SpiderDebug.log(TAG, "首页规则声明解析失败 len=%d msg=%s", json.length(), e.getMessage());
            return null;
        }
    }

    /**
     * 规则返回体里声明的 {@code class}（海阔分类结果对象）→ 宿主分类栏。
     *
     * <p>{@code type_id} 是规则自己的东西：可能是页面地址，也可能是 {@code @lazyRule=} 脚本。
     * 宿主点分类要走「动态分类重放」（{@link #dynContent}），所以不是宿主编码的一律包成 {@link #CATE_ID}，
     * 并把「规则 type_id → 宿主 type_id」记进 {@code idMap}——声明的 {@code filters} 是按规则 type_id 做键的。
     */
    private JSONArray declaredClasses(JSONObject declared, java.util.Map<String, String> idMap) throws Exception {
        JSONArray out = new JSONArray();
        JSONArray list = declared == null ? null : declared.optJSONArray("class");
        if (list == null) return out;
        for (int i = 0; i < list.length(); i++) {
            JSONObject item = list.optJSONObject(i);
            if (item == null) continue;
            String name = cleanTitle(item.optString("type_name"));
            if (TextUtils.isEmpty(name)) name = cleanTitle(item.optString("name"));
            String raw = item.optString("type_id");
            if (TextUtils.isEmpty(raw)) raw = item.optString("url");
            if (TextUtils.isEmpty(name) || TextUtils.isEmpty(raw)) continue;
            String tid;
            if (raw.startsWith(CATE_ID) || raw.startsWith(DIR_ID) || raw.startsWith(VOD_ID) || raw.startsWith(TEXT_ID)) {
                tid = raw;
            } else {
                tid = CATE_ID + encode("", name, raw, null, null, null);
            }
            idMap.put(raw, tid);
            JSONObject c = new JSONObject();
            c.put("type_id", tid);
            c.put("type_name", name);
            out.put(c);
        }
        return out;
    }

    /**
     * 规则返回体里声明的 {@code filters}（海阔分类结果对象）→ 宿主筛选条。
     *
     * <p>格式与宿主自己造的一致：{@code {宿主type_id: [{key,name,value:[{n,v,sel}]}]}}。
     * 键按 {@code idMap} 换成宿主 type_id；名字统一过 {@link #cleanTitle}（规则可能带 ●/✓ 这类状态标记），
     * {@code v} 原样保留——那是规则写的点击地址/脚本，宿主点它按动态分类重放。
     * 什么都不改写法，不改规则给的选项与顺序。
     */
    private JSONObject declaredFilters(JSONObject declared, java.util.Map<String, String> idMap) throws Exception {
        JSONObject out = new JSONObject();
        JSONObject src = declared == null ? null : declared.optJSONObject("filters");
        if (src == null) return out;
        java.util.Iterator<String> keys = src.keys();
        while (keys.hasNext()) {
            String key = keys.next();
            JSONArray groups = src.optJSONArray(key);
            if (groups == null || groups.length() == 0) continue;
            String mapped = idMap.get(key);
            if (TextUtils.isEmpty(mapped)) {
                // 声明里的分类和筛选是两份，键必须完全一致才对得上；对不上就按原键保留并留证据，
                // 免得「筛选条空着」又要靠猜是映射丢了还是规则本来没给。
                SpiderDebug.log(TAG, "声明筛选的键没对上任何分类，按原键保留 key=%s", briefUrl(key));
            }
            String tid = TextUtils.isEmpty(mapped) ? key : mapped;
            JSONArray cleanGroups = new JSONArray();
            for (int i = 0; i < groups.length(); i++) {
                JSONObject group = groups.optJSONObject(i);
                if (group == null) continue;
                JSONArray values = group.optJSONArray("value");
                if (values == null || values.length() == 0) continue;
                JSONArray cleanValues = new JSONArray();
                for (int j = 0; j < values.length(); j++) {
                    JSONObject value = values.optJSONObject(j);
                    if (value == null) continue;
                    String n = cleanTitle(value.optString("n"));
                    if (TextUtils.isEmpty(n)) n = cleanTitle(value.optString("name"));
                    if (TextUtils.isEmpty(n)) continue;
                    JSONObject chip = new JSONObject();
                    chip.put("n", n);
                    chip.put("v", value.optString("v"));
                    if (value.has("sel")) chip.put("sel", value.optBoolean("sel"));
                    cleanValues.put(chip);
                }
                if (cleanValues.length() == 0) continue;
                JSONObject cleanGroup = new JSONObject();
                String groupName = cleanTitle(group.optString("name"));
                if (TextUtils.isEmpty(groupName)) groupName = cleanTitle(group.optString("key"));
                cleanGroup.put("name", groupName);
                cleanGroup.put("key", group.optString("key"));
                cleanGroup.put("value", cleanValues);
                cleanGroups.put(cleanGroup);
            }
            if (cleanGroups.length() == 0) continue;
            out.put(tid, cleanGroups);
        }
        return out;
    }

    /** filters 里有没有真组（{@code {tid: [组…]}} 这种形态）。 */
    private static boolean hasFilterGroups(JSONObject filters) {
        if (filters == null || filters.length() == 0) return false;
        java.util.Iterator<String> keys = filters.keys();
        while (keys.hasNext()) {
            JSONArray groups = filters.optJSONArray(keys.next());
            if (groups != null && groups.length() > 0) return true;
        }
        return false;
    }

    /** 大类模式首页的筛选：本页渲染的是哪一类，就只给那一类挂（脚本里的状态属于它自己）。 */
    private JSONObject moduleFilters(List<ArticleList> items) throws Exception {
        JSONObject root = new JSONObject();
        JSONArray groups = moduleFilterGroups(items);
        if (groups.length() == 0) return root;
        String tid = selectedModuleId(items);
        if (TextUtils.isEmpty(tid)) {
            SpiderDebug.log(TAG, "首页认不出当前是哪个大类，子类筛选先不挂（进分类页时再由该分类带回） key=%s", siteId);
            return root;
        }
        root.put(tid, groups);
        return root;
    }

    private JSONArray cateClasses(List<ArticleList> items) throws Exception {
        JSONArray result = new JSONArray();
        List<ArticleList> pick = pickClassRow(items);
        if (pick == null) return result;
        for (int i = 0; i < pick.size(); i++) {
            ArticleList item = pick.get(i);
            // 行首的「分类：」「站点：」是这一行的标题，不是可选项：收进分类栏就是一个点了没反应的死分类。
            if (isGroupNameAt(pick, i)) continue;
            String url = item.getUrl() == null ? "" : item.getUrl().trim();
            if (isFoldClick(url) || isFilterClick(url)) continue;
            // 规则用 UI.button 推出来的「♡收藏」也是不可点的 chip 形状，会混进分类栏；
            // App 自己的详情页有收藏，这里不重复渲染。
            if (isDeadAction(item.getTitle())) continue;
            // 用 chipName 而不是 cleanTitle：分类行里当前分类是「✓ 电影」，标记属于控件状态，不是分类名。
            String title = chipName(item.getTitle());
            if (TextUtils.isEmpty(title)) continue;
            // 选中项的地址被海阔置空（UI.chip: on && !keepUrl → hiker://empty），这是规则的真实语义：
            // 它表示「这就是当前这一页」。本体每页重绘分类栏，用户点它时它已经不是选中项、
            // 地址也恢复成真脚本了；宿主原生列表不重绘，所以这里用同名缓存把真实地址补回来。
            // 只收非空地址：把空值也写进去，下次用到的就是空，点了等于没点。
            String cacheKey = siteId + "|" + title;
            if (!isBlankChipUrl(url)) {
                CATE_URL_CACHE.put(cacheKey, url);
            } else {
                String cached = CATE_URL_CACHE.get(cacheKey);
                if (!TextUtils.isEmpty(cached)) url = cached;
            }
            JSONObject c = new JSONObject();
            c.put("type_id", CATE_ID + encode("", title, url, null, null, null));
            c.put("type_name", title);
            result.put(c);
        }
        return result;
    }

    /**
     * 这一页有没有「真筛选」组（类型/地区/年份/排序…）。
     *
     * <p>只有「分类」一组（子类状态 chip 行挂出来的那组）时不算：那只是本页的子类开关，
     * 真正的筛选行不少站点要手点「展开」才 push 出来，不能因为已经有子类组就不去点了。
     */
    private static boolean hasRealFilterGroup(JSONArray groups) {
        if (groups == null) return false;
        for (int i = 0; i < groups.length(); i++) {
            JSONObject group = groups.optJSONObject(i);
            if (group == null) continue;
            String name = group.optString("name");
            // 「分类」= 本页子类（二级筛选），「站点」= 平台那一层（一级筛选）：这两组都只是本页已经能看见的
            // 层级入口，不代表真筛选维度（类型/地区/年份/排序）已经 push 出来，仍要点一次「展开」去取。
            if (!"分类".equals(name) && !SITE_LAYER_GROUP.equals(name)) return true;
        }
        return false;
    }

    private JSONObject dynFilters(List<ArticleList> items, JSONArray cateClasses) throws Exception {
        JSONObject root = new JSONObject();
        JSONArray filters = chipFilterGroups(items);
        if (filters.length() == 0) return root;
        // 首页这一层的控件条目只属于「当前渲染的这个分类」：chip 的点击脚本里写死了它自己的状态
        // （河豚就是 {"cls":"movie",…}）。以前把同一份 chips 复制给所有分类，用户切到「剧集」
        // 再点筛选，脚本把状态写回 cls:movie，和当前分类的 series 打架，规则按无效处理，
        // 列表一条不变。所以这里只给首页当前选中的那一个分类挂，其余分类等它自己的分类页把筛选 push 出来
        // （categoryContent 返回时由界面写回该分类，等价于海阔「进分类页现拉」）。
        String tid = selectedClassId(items, cateClasses);
        if (!TextUtils.isEmpty(tid)) root.put(tid, new JSONArray(filters.toString()));
        return root;
    }

    /** 分类栏里当前选中项对应的 type_id：首页这份 chips 就是它这一页的筛选。 */
    private String selectedClassId(List<ArticleList> items, JSONArray cateClasses) throws Exception {
        if (cateClasses.length() == 0) return "";
        // 选中项也由判据中心给：以前只扫「没有组名的导航行」，而「站点：」「分类：」这两行
        // 天生带组名，于是它们的选中项一律认不出来（Av大聚合日志 `选中项=-`），
        // 筛选条只能整条不挂。现在按角色扫，带组名的分类/站点行照样认。
        CtrlPlan plan = plan(items);
        String selectedName = "";
        CtrlRow bar = plan.bar;
        if (bar != null && bar.selected >= 0) selectedName = cleanTitle(bar.items.get(bar.selected).getTitle());
        if (TextUtils.isEmpty(selectedName)) {
            for (CtrlRow cr : plan.rows) {
                if (cr.role != RowRole.CLASS && cr.role != RowRole.SITE && cr.role != RowRole.STATE) continue;
                if (cr.selected < 0) continue;
                selectedName = cleanTitle(cr.items.get(cr.selected).getTitle());
                if (!TextUtils.isEmpty(selectedName)) break;
            }
        }
        for (int i = 0; i < cateClasses.length(); i++) {
            JSONObject cate = cateClasses.getJSONObject(i);
            if (!TextUtils.isEmpty(selectedName) && selectedName.equals(cate.optString("type_name"))) {
                return cate.optString("type_id");
            }
        }
        // 匹配不上就不挂。筛选组的点击脚本里写死了它所属分类的状态（河豚是 {"cls":"movie",…}），
        // 挂错分类等于让「精选推荐」页去执行电影的筛选：用户一点筛选，脚本把 cls 写成 movie，
        // 整页内容就变成电影——和「点精选推荐出来的是电影」是同一类错误，都源于「拿第一个当默认」。
        // 只有一个分类时，第一项才是确定的；其余一律不猜，宁可这一页没有筛选条。
        if (cateClasses.length() == 1) return cateClasses.getJSONObject(0).optString("type_id");
        SpiderDebug.log(TAG, "首页筛选没有认出的所属分类（选中项=%s，分类数=%d），本次不挂筛选",
                TextUtils.isEmpty(selectedName) ? "-" : selectedName, cateClasses.length());
        return "";
    }


    /** 把缓存里按分类记下的筛选组补进这份 filters（已有的不覆盖）。 */
    private void mergeCachedFilters(JSONObject filters) {
        JSONObject cached = FILTER_WARM_CACHE.get(siteId);
        if (cached == null) return;
        try {
            java.util.Iterator<String> keys = cached.keys();
            while (keys.hasNext()) {
                String tid = keys.next();
                if (filters.has(tid)) continue;
                JSONArray groups = cached.optJSONArray(tid);
                if (groups == null || groups.length() == 0) continue;
                filters.put(tid, new JSONArray(groups.toString()));
            }
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "合并缓存筛选失败 site=%s err=%s", siteId, e.toString());
        }
    }

    /** 把 {type_id: 分组} 并进缓存：按分类覆盖，不整份替换（各分类页各自摸到的都要留下）。 */
    private void cacheFilters(JSONObject filters) {
        if (filters == null || filters.length() == 0) return;
        JSONObject cached = FILTER_WARM_CACHE.get(siteId);
        if (cached == null) cached = new JSONObject();
        try {
            java.util.Iterator<String> keys = filters.keys();
            while (keys.hasNext()) {
                String tid = keys.next();
                JSONArray groups = filters.optJSONArray(tid);
                if (groups == null || groups.length() == 0) continue;
                cached.put(tid, new JSONArray(groups.toString()));
            }
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "写入缓存筛选失败 site=%s err=%s", siteId, e.toString());
        }
        FILTER_WARM_CACHE.put(siteId, cached);
    }

    /**
     * 筛选识别为 0 时，把页面上的控件条目原样打进日志。
     *
     * <p>规则把分类/筛选画成控件行，判据（组名是不是 {@code UI.tag}、chip 的状态 JSON 长什么样、
     * 行是不是靠 {@code blank_block} 切的）只能从真实条目里读出来。以前只报 {@code filters=0}，
     * 控件是哪个 col_type、地址有没有脚本、extra 带什么键全都看不到，只能靠猜形态改判据。
     */
    private void dumpControlShape(List<ArticleList> items) {
        if (items == null || items.isEmpty()) return;
        // 不经过 controlRows 过滤：连「被当成内容条目丢掉的那些行」也要看得见，
        // 否则一行 scroll_button 因为 url 为空被 controlRows 剔掉时，日志里根本不会出现。
        SpiderDebug.log(TAG, "筛选取证 site=%s 条目=%d", siteId, items.size());
        int printed = 0;
        for (ArticleList item : items) {
            if (item == null) continue;
            if (printed++ >= 80) {
                SpiderDebug.log(TAG, "筛选取证 已达 80 条上限，其余省略");
                return;
            }
            SpiderDebug.log(TAG, "筛选取证 #%d col=%s title=%s url=%s extra=%s",
                    printed - 1, trimForLog(item.getType(), 24), trimForLog(item.getTitle(), 40),
                    trimForLog(item.getUrl(), 160), trimForLog(item.getExtra(), 160));
        }
    }

    private static String trimForLog(String s, int max) {
        if (s == null) return "";
        String t = s.replace("\n", "\\n");
        return t.length() <= max ? t : t.substring(0, max) + "…";
    }

    /**
     * 筛选控件 → 宿主筛选条（两种写法合并）。
     *
     * <p>海阔里筛选有两种写法，都要认：
     * <ol>
     *   <li>TVBox 味的老写法：点击参数是 {@code json:{type,value}}（分类项是 {@code json:"分类地址"}），
     *       效果是写 {@code dt_<type>} 后重算当前页；</li>
     *   <li>脚本自己管的写法（河豚这类）：一行 {@code scroll_button} 当分组名（筛选/类型/地区/年份/排序），
     *       后面跟一串选项 chip，每个 chip 的 {@code @lazyRule} 只做一件事——把整份状态 JSON
     *       （{@code {"type":"全部","area":"内地","year":"全部","sort":"最新"}}）写进自己的变量再 refreshPage。</li>
     * </ol>
     * 两种都按「分组名 + 选项（选项值就是它自己的点击脚本）」交给宿主：选中后先跑脚本、再重抓这一页，
     * 等价于在海阔里点这一下，宿主不需要知道规则内部用的是哪个变量。
     */
    private JSONArray chipFilterGroups(List<ArticleList> items) throws Exception {
        return chipFilterGroups(items, pickClassRow(items));
    }

    /** @param classRow 这一页的分类栏那一行；没有分类栏的页（目录页/分类页/动态分类页）传 null，理由见 {@link #subChipRows}。 */
    private JSONArray chipFilterGroups(List<ArticleList> items, List<ArticleList> classRow) throws Exception {
        java.util.LinkedHashMap<String, JSONArray> groups = new java.util.LinkedHashMap<>();
        if (items == null) return new JSONArray();
        // ① TVBox 味的老写法：点击参数 json:{type,value}
        for (ArticleList item : items) {
            String url = item.getUrl();
            if (!isFilterClick(url)) continue;
            String type = filterTypeOf(url);
            String title = cleanTitle(item.getTitle());
            if (TextUtils.isEmpty(type) || TextUtils.isEmpty(title)) continue;
            JSONArray values = groups.get(type);
            if (values == null) {
                values = new JSONArray();
                JSONObject all = new JSONObject();
                all.put("n", "全部");
                all.put("v", "");
                values.put(all);
                groups.put(type, values);
            }
            JSONObject value = new JSONObject();
            value.put("n", title);
            value.put("v", url);
            values.put(value);
        }
        // ② 脚本自己管的筛选：按 blank_block 分行，行首那个不可点的短标题就是这一组的组名。
        //    以前靠「没有点击地址的短标题」顺手记一个 label，但那要求 chip 先被 controls() 收进来，
        //    而 controls() 当时只认 @lazyRule=，组名（hiker://empty）和选中态全被扔掉，于是 filters 恒为 0。
        CtrlPlan plan = plan(items);
        // ② 吃掉的排（带行首组名的维度行/分类行）：④ 的兜底扫描不得再把同一排收一遍。
        List<List<ArticleList>> labeledRows = new ArrayList<>();
        for (CtrlRow cr : plan.rows) {
            List<ArticleList> row = cr.items;
            int tagAt = filterTagIndex(row);
            if (tagAt < 0) continue;
            // 角色由 {@link #classifyRow} 判一次，这里只按角色决定收不收：
            //   站点层/大类切换行 —— 层级在分类栏那一层或更高，不进筛选条（站点组由尾部单独挂）；
            //   分类行 —— 收成「分类」组（它本来就是分类栏那一层的下一层）；
            //   维度组 —— 用行首组名做组名。
            // 以前这里没有角色概念：站点行照样被做成「站点：」筛选组，和 stateChipRowReject 里
            // 「站点层不进筛选」的结论正好相反（Av大聚合的层级倒置就是这么来的）。
            if (cr.role == RowRole.MODULE || cr.role == RowRole.SITE) {
                if (SpiderDebug.isEnabled()) {
                    SpiderDebug.log(TAG, "筛选 站点/模块行不进筛选 角色=%s 组名=%s", cr.role, cr.label);
                }
                continue;
            }
            if (isSameRow(row, classRow)) continue;
            String label = cleanTitle(row.get(tagAt).getTitle());
            // 档位行（「当前音质：无损/高品/标准/流畅」、「当前画质：」）是详情页的线路，
            // 不是列表筛选：收进筛选条，列表上就多一组永远改不了内容的「当前音质：」，
            // 还会随筛选缓存串到别的页（首页筛组里冒出「当前音质：4」就是这么来的）。
            if (isTierLabel(label)) {
                SpiderDebug.log(TAG, "筛选 档位行不进筛选 组名=%s", label);
                continue;
            }
            if (TextUtils.isEmpty(label)) continue;
            boolean trustBg = rowTrustBg(row);
            int produced = 0;
            for (int i = tagAt + 1; i < row.size(); i++) {
                ArticleList item = row.get(i);
                String url = item.getUrl() == null ? "" : item.getUrl().trim();
                if (isFoldClick(url)) continue;
                String title = cleanTitle(item.getTitle());
                if (TextUtils.isEmpty(title)) continue;
                JSONObject state = chipStateOf(url);
                String name = chipDimension(state, title, label);
                // 「分类：全部/吃瓜…」这一行统一叫「分类」：宿主筛选条最后一段就是子类，
                // 名字带冒号会让它排到维度组里，和「分类」组规则也对不上。
                if (TextUtils.isEmpty(name)) name = cr.role == RowRole.CLASS ? "分类" : label;
                if (cr.role == RowRole.CLASS) name = "分类";
                JSONArray values = groups.get(name);
                if (values == null) {
                    values = new JSONArray();
                    groups.put(name, values);
                }
                // 选中项（url 是 hiker://empty）也要留下来：宿主筛选条靠它显示当前值，
                // 少了这一项，进页面时每个分组都是空的，看着像「筛选没了」。
                // 而且这一项必须带 sel：光靠 v 比不出来 —— 规则把选中项的地址置空以后，
                // 它的 v 是 hiker://empty，宿主 mExtends 里记的是整段点击脚本，永远对不上，
                // Filter.markSelected 只能落到第一项（选中态闪一下回到「全部」）。
                // 真实脚本按「组名|标题」从缓存补回来，补到了 v 也就对得上了。
                JSONObject value = new JSONObject();
                value.put("n", title);
                value.put("v", chipScriptFor(label, title, url));
                value.put("sel", isRowSelectedChip(item, trustBg));
                putValueOnce(values, value);
                produced++;
            }
            // 这一排确实交出了选项，就记成「已被 ② 收过」；一个选项都没交出的排不记，
            // 让 ④ 还有机会按无名行兜底，不至于两边都不收而丢掉入口。
            if (produced > 0) labeledRows.add(row);
        }
        // ③ 动态分类封装（yi/dynamicClass 这类）：先一组「大类」chip，然后每个大类各跟一组子类 chip，
        //    子类行既没有组名也没有标签，只能靠排布对应 —— 第 N 组子类属于第 N 个分类。
        //    海阔里这些行都能直接点；宿主只有一行分类栏，所以分类栏放大类，筛选条放**当前大类**的子类。
        List<List<ArticleList>> noLabelRows = new ArrayList<>();
        for (List<ArticleList> row : controlRows(items)) {
            if (!isClassRow(row) || filterTagIndex(row) >= 0) continue;
            boolean selected = false;
            for (ArticleList item : row) if (isChipSelected(item)) selected = true;
            if (selected) noLabelRows.add(row);
        }
        if (noLabelRows.size() > 1) {
            List<ArticleList> major = noLabelRows.get(0);
            int active = -1;
            for (int i = 0; i < major.size(); i++) if (isChipSelected(major.get(i))) { active = i; break; }
            int target = 1 + Math.max(0, active);
            if (target < noLabelRows.size() && !groups.containsKey("分类")) {
                JSONArray values = new JSONArray();
                boolean trustBg = rowTrustBg(noLabelRows.get(target));
                for (ArticleList item : noLabelRows.get(target)) {
                    String url = item.getUrl() == null ? "" : item.getUrl().trim();
                    if (isFoldClick(url)) continue;
                    String title = cleanTitle(item.getTitle());
                    if (TextUtils.isEmpty(title)) continue;
                    JSONObject value = new JSONObject();
                    value.put("n", title);
                    value.put("v", chipScriptFor("", title, url));
                    value.put("sel", isRowSelectedChip(item, trustBg));
                    values.put(value);
                }
                if (values.length() > 0) groups.put("分类", values);
            }
        }
        // ④-0 分类栏本身就是「本页 tab 行」（音乐的 首页/分类/榜单、听书的榜单行）：
        // 这一行刚才被当分类栏排除了，subChipValues/subSiteValues 都收不到它，
        // 结果它既不在列表里也不在筛选条里 —— 用户就没法切子类了（19:42 反馈「有个子类没进筛选」）。
        // tab 行的每一项都是本页子类，直接作「分类」组交上去。
        List<ArticleList> tabRow = tabChipRow(classRow);
        if (tabRow != null && !groups.containsKey("分类")) {
            JSONArray chips = chipsGroupValues(tabRow);
            if (chips.length() > 0) {
                // 分类栏那一行常常与某一组筛选是同一排 chip（Av大聚合：分类栏 蕾丝/YTB/… 与
                // 「站点：」组一模一样）。再挂一组「分类」就是同一排选项在筛选里出现两次，
                // 用户看到「分类跑到筛选里、而且是两个重复的」。已被整排覆盖时不再挂。
                if (chipsCoveredByGroups(chips, groups)) {
                    SpiderDebug.log(TAG, "筛选 分类栏与已有组重复，不重复挂 选项=%d", chips.length());
                } else {
                    groups.put("分类", chips);
                    SpiderDebug.log(TAG, "筛选 分类栏是 tab 行 → 分类组 选项=%d", chips.length());
                }
            }
        }
        // ④-1 本页页签行（首页/分类/榜单这类）：单独一组，排在「分类」之前。
        // 它的层级在子类之上（先选页签，再选子类），混进「分类」组就是一个下拉里塞两层的取值。
        List<ArticleList> pageTabs = pageTabRow(items);
        java.util.Set<String> pageTabNames = new java.util.HashSet<>();
        if (pageTabs != null && !isSameRow(pageTabs, classRow) && !groups.containsKey(PAGE_TAB_GROUP)) {
            JSONArray chips = chipsGroupValues(pageTabs);
            if (chips.length() >= 2) {
                for (int i = 0; i < chips.length(); i++) {
                    JSONObject one = chips.optJSONObject(i);
                    if (one != null) pageTabNames.add(one.optString("n"));
                }
                groups.put(PAGE_TAB_GROUP, chips);
                SpiderDebug.log(TAG, "筛选 本页页签行 → 页签组 选项=%d", chips.length());
            }
        }
        // ④ 没有组名的「状态 chip 行」（聚合听书：分类/热门/评书/榜单/我的、推荐榜/完结榜/真人榜）：
        //    它们没有组名可认，②③ 都收不到；但点哪一项都是「本页按新状态重算」，等价于筛选。
        //    不挂成筛选，这一页的子类在宿主原生列表里就既没了入口、又被当海报（老问题）。
        //    已有同名组（② 的组名或 ③ 的「分类」）时不重复挂。
        if (!groups.containsKey("分类")) {
            // 一页上可以有好几排这种无名行，动作都很简单：把**自己那一排**的变量写成新值再重算本页。
            // 所以「哪一排」就是规则的维度身份，必须按行分开挂组：
            // 合成一组，两个维度就挤在一排里，而且组名/取值全都混了（点类型值会把排序维度也覆盖掉）。
            // 含羞草本地就是这样两排：首页视频（今日上新/国产/…）+ 首页视频分类（发布时间/点赞数量/…）。
            List<List<ArticleList>> unnamedRows = new ArrayList<>();
            List<JSONArray> unnamedChips = new ArrayList<>();
            // 直接扫分段（不经过 addChipRow，避免同一条「跳过 chip 行」日志打两遍），
            // 收的仍是「能进筛选条的那种行」，判据一个字不另写：IS 状态判断 + 不是站点层 + 不是分类栏。
            for (List<ArticleList> row : chipSegments(items)) {
                if (row == null || row.size() < 2) continue;
                if (isSameRow(row, classRow)) continue;
                if (isSiteLayerRow(row)) continue;
                if (!isStateChipRow(row, classRow)) continue;
                JSONArray chips = chipsGroupValues(row);
                if (chips.length() == 0) continue;
                // 这一排可能已经被 ② 收成「有组名的那一组」了（聚合大全V2：类型/地区/年份/排序 四行
                // 都带行首组名，② 收过一遍，这里又原样收一遍，筛选条上每一项就出现两组，
                // 日志实证「组=9 类型:10 地区:11 年份:23 排序:3 筛选2:10 筛选3:11 筛选4:23 筛选5:3」）。
                // ④ 只是「连组名都没有、②③ 确实收不到」的兜底，所以同一排只要已经被收过，
                // 就不再挂第二份。判据两条：先按行身份（同一批 item 对象）比，再按选项取值比。
                if (pageTabs != null && isSameRow(row, pageTabs)) continue;
                if (rowAmong(row, labeledRows) || chipsCoveredByGroups(chips, groups)) {
                    SpiderDebug.log(TAG, "筛选 无名 chip 行已进过其它组，不重复挂 选项=%d", chips.length());
                    continue;
                }
                unnamedRows.add(row);
                unnamedChips.add(chips);
            }
            if (unnamedRows.size() > 1) {
                int idx = 0;
                for (int i = 0; i < unnamedRows.size(); i++) {
                    JSONArray chips = unnamedChips.get(i);
                    String key = uniformChipKeyAny(unnamedRows.get(i));
                    String name = TextUtils.isEmpty(key) ? (idx == 0 ? "分类" : "筛选" + (idx + 1)) : key;
                    // 组名是 map 的键：同名会互相覆盖，遇到重名加序号，保证每组各有一份。
                    String head = name;
                    for (int n = 2; groups.containsKey(name); n++) name = head + n;
                    groups.put(name, chips);
                    SpiderDebug.log(TAG, "筛选 无名 chip 行按行挂组 组名=%s 选项=%d", name, chips.length());
                    idx++;
                }
            } else {
                JSONArray chips = withoutNames(subChipValues(items, classRow), pageTabNames);
                if (chips.length() > 0 && !chipsCoveredByGroups(chips, groups)) {
                    groups.put("分类", chips);
                    SpiderDebug.log(TAG, "筛选 状态 chip 行 → 分类组 选项=%d（本页子类/榜单档位）", chips.length());
                }
            }
        }
        // 顶部分类栏那一排就是「这一页的大类」。任何一组的选项全都落在它里面，就是它的另一份拷贝：
        // 4K影视 顶部分类是 精选推荐/电影/剧集/综艺/动漫，规则又把同一批类做成一组「类型」（这份拷贝
        // 由常量表拼出来，天生没有「精选推荐」），两行内容一模一样、还各自缺项。这类组不再单独挂。
        // 判据只用「名字是否被分类栏那一排覆盖」，不看具体类名 —— 聚合大全V2 的 影视/音乐/听书/短剧
        // 才是大类，电影/剧集/综艺/动漫 是「影视」下面的子类，不在这排里，所以照旧保留。
        java.util.Set<String> barNames = classBarNames(classRow);
        // 大类模式（module-classes）走的是 moduleFilters(items) → chipFilterGroups(items, null)，
        // 这里的 classRow 是 null，barNames 就是空集 —— 于是下面两条「与顶部分类栏同集的组不重复挂」
        // 在这种站上从来没生效过：咸鱼影视 顶部一排 电影/连续剧/综艺/动漫/电影解说 已经在分类栏，
        // 筛选条上又挂了一份一模一样的（截图实证）。大类模式下顶部那一排由 moduleRow 给出，
        // 用它兜底取名：判据仍然是「组里所有选项名都被这一排覆盖」，不按类名写死，
        // 子类（聚合大全V2 电影/剧集… 在「影视」之下）不在这排里，照旧保留。
        if (barNames.isEmpty()) barNames = classBarNames(moduleRow(items));
        // 第三种来源：本页既没有大类行、调用方也没给分类栏（动态分类页 / 分类页传的就是 null）。
        // 这时候仍然用 pickClassRow 取出顶部那一排的名字兜底，**不再要求「本页没有维度行」**：
        // 分类页（青花瓷影视 的「电视剧」这类，页面自带「类型：/地区：/年份：/状态：」）顶部
        // 同样有一排分类栏，站点层照样是它的拷贝 —— 日志与截图实证：电视剧分类多出一排与顶部
        // 重名的筛选，其余分类没有（因为那些页没有维度行，走了旧判据）。
        // 判据本体没变，仍是「整组选项名全被这一排覆盖」：短剧的 七猫/河马/星芽 不在顶部这排里，
        // 不会被误删；只有名字完全同集才算重复。有维度行的事实只记进日志，便于核对。
        if (barNames.isEmpty() && classRow == null) {
            barNames = classBarNames(pickClassRow(items));
            if (!barNames.isEmpty()) {
                SpiderDebug.log(TAG, "筛选 站点层按顶部分类栏取名 项=%d 本页有维度行=%s（同集不再重复挂）",
                        barNames.size(), hasLabeledDimRow(items));
            }
        }
        for (java.util.Iterator<java.util.Map.Entry<String, JSONArray>> it = groups.entrySet().iterator(); it.hasNext(); ) {
            java.util.Map.Entry<String, JSONArray> entry = it.next();
            if (!coveredByNames(entry.getValue(), barNames)) continue;
            // 「分类」组以前在这里被无条件 continue 跳过（不做同集检查），所以同一排 chip
            // 在顶部出现一次、筛选条上又出现一次：4K影视、全能影视、河豚、聚合大全V2 影视
            // 都是这样（日志实证「状态 chip 行 → 分类组」与「分类栏是 tab 行 → 分类组」，
            // 组里的选项名与顶部那一排完全相同）。
            // 现在按同一条判据处理：「组里所有选项名都被顶部那一排覆盖」才算重复。顶部同一排
            // 本来就可点，删掉筛选条上的拷贝不丢任何入口；聚合大全V2 的分类组是「精选推荐/
            // 电影/剧集/综艺/动漫」这类子类，顶部那排是大类 影视/音乐/听书/短剧/直播
            // （moduleRow），覆盖不到，照旧保留。
            if ("分类".equals(entry.getKey())) {
                SpiderDebug.log(TAG, "筛选 分类组与顶部分类栏同集，不再重复挂 选项=%d", entry.getValue().length());
                it.remove();
                continue;
            }
            SpiderDebug.log(TAG, "筛选 跳过与顶部分类栏同集的组 组名=%s 选项=%d", entry.getKey(), entry.getValue().length());
            it.remove();
        }
        // ⑤ 层：宿主原生列表是「分类栏 > 筛选 > 二级筛选」三级，规则的写法也正好是三级——
        //    站点/平台（写同一个字面量变量，例如 {@code putMyVar('dj_plat', v)}）是**一级筛选**，
        //    类型/档位（键由上层取值拼出来，例如 {@code putMyVar('dj_area_'+plat, v)}）是它的**下级**，
        //    也是条上第二段（二级筛选）。两级都挂在条上、中间一条分隔线，切换站点后下段随本页重算刷新。
        //    站点组排在最前（上层在上），「分类」组排最后（下层在下），维度组居中。
        JSONArray site = subSiteValues(items, classRow);
        // 分类栏那一行本身就是站点层（短剧展开的 七猫/河马/星芽… 文字枚举、或只有 ⇄ 的行）时，
        // subSiteValues 因为「是分类栏那一行」把它排掉了 —— 站点这一层就空了，筛选条上没有站点可切。
        if (tabChipRow(classRow) == null && isSiteLayerRow(classRow)) {
            JSONArray own = chipsGroupValues(classRow);
            if (own.length() > 0) {
                JSONArray merged = new JSONArray();
                java.util.Set<String> seen = new java.util.HashSet<>();
                for (int i = 0; i < own.length(); i++) {
                    JSONObject chip = own.optJSONObject(i);
                    if (chip != null && seen.add(chip.optString("n") + "|" + chip.optString("v"))) merged.put(chip);
                }
                for (int i = 0; i < site.length(); i++) {
                    JSONObject chip = site.optJSONObject(i);
                    if (chip != null && seen.add(chip.optString("n") + "|" + chip.optString("v"))) merged.put(chip);
                }
                site = merged;
                SpiderDebug.log(TAG, "筛选 站点层取分类栏那一行 选项=%d", site.length());
            }
        }
        // 站点层这一组的选项全在顶部那一排里，说明分类栏就是它 —— 顶部已经有同一排可点，
        // 筛选条上再放一份就是同一层出现两次（4K影视：分类栏 精选推荐/电影/剧集/综艺/动漫
        // 与「站点」组完全同集）。真正在分类栏之下的站点层（短剧的 七猫/河马/星芽…）不在这排里，照旧保留。
        if (site.length() > 0 && coveredByNames(site, barNames)) {
            SpiderDebug.log(TAG, "筛选 站点层与顶部分类栏同集，不再重复挂 选项=%d", site.length());
            site = new JSONArray();
        }
        if (site.length() > 0) {
            SpiderDebug.log(TAG, "筛选 站点层 → 一级筛选组 选项=%d", site.length());
        }
        JSONArray filters = new JSONArray();
        if (site.length() > 0) filters.put(chipGroup(SITE_LAYER_GROUP, site));
        for (java.util.Map.Entry<String, JSONArray> entry : groups.entrySet()) {
            if (entry.getValue().length() == 0 || "分类".equals(entry.getKey())) continue;
            filters.put(chipGroup(entry.getKey(), entry.getValue()));
        }
        boolean hasSub = groups.get("分类") != null && groups.get("分类").length() > 0;
        SpiderDebug.log(TAG, "筛选 组=%d%s %s", filters.length() + (hasSub ? 1 : 0), hasSub ? "(含分类)" : "", chipGroupSummary(filters));
        JSONArray sub = groups.get("分类");
        if (hasSub) filters.put(chipGroup("分类", sub));
        return filters;
    }

    /**
     * 顶部分类栏那一排的名字（这一页的「大类」）。
     *
     * <p>分类栏由 {@link #pickClassRow} 挑，是规则自己渲染的那一排 chip：名字就是类名本身，
     * 不含组名、翻页/展开按钮、收藏这类动作钮。
     */
    private java.util.Set<String> classBarNames(List<ArticleList> classRow) {
        java.util.Set<String> names = new java.util.HashSet<>();
        if (classRow == null) return names;
        for (ArticleList item : classRow) {
            if (item == null) continue;
            String url = item.getUrl() == null ? "" : item.getUrl().trim();
            if (isFoldClick(url) || isFilterClick(url)) continue;
            if (isStateChip(url)) continue;
            if (isDeadAction(item.getTitle())) continue;
            String name = chipName(item.getTitle());
            if (!TextUtils.isEmpty(name)) names.add(name);
        }
        return names;
    }

    /**
     * 本页有没有「带组名的筛选维度行」（「类型：」「地区：」「年份：」「排序：」这类）。
     *
     * <p>用来区分「这排 chip 就是分类栏」和「这排 chip 是分类栏之下的站点/档位层」：
     * 有维度行的站点（短剧的 七猫/河马 ⇄ 之下还挂着「类型：」）属于后者，分类栏与站点层是两层，
     * 筛选条上的站点组必须留着；整页只有这一排 chip 的站点（咸鱼影视 这种 renderHome 只 push
     * 一排 flex_button + 搜索框）属于前者，那排就是分类栏本身，条上再来一份就是重复。
     *
     * <p>站点层自己的组名（「站点：」「平台：」）不算维度行 —— 那是分类栏这一层的名字。
     */
    private boolean hasLabeledDimRow(List<ArticleList> items) {
        if (items == null) return false;
        for (List<ArticleList> row : controlRows(items)) {
            if (filterTagIndex(row) < 0) continue;
            if (isSiteLayerLabel(rowLabel(row))) continue;
            return true;
        }
        return false;
    }

    /** 这一组的选项名字是否全在给定集合里（即「跟顶部分类栏是同一批」）。单项组不算同集（那只是普通按钮）。 */
    private static boolean coveredByNames(JSONArray values, java.util.Set<String> names) {
        if (values == null || values.length() < 2 || names == null || names.isEmpty()) return false;
        for (int i = 0; i < values.length(); i++) {
            JSONObject value = values.optJSONObject(i);
            String n = value == null ? "" : value.optString("n").trim();
            if (TextUtils.isEmpty(n) || !names.contains(n)) return false;
        }
        return true;
    }

    /** 这排 chip 的取值是否已经被某一组筛选整排覆盖（同一排选项挂两组，筛选里就是重复项）。 */
    private static boolean chipsCoveredByGroups(JSONArray chips, java.util.Map<String, JSONArray> groups) throws Exception {
        java.util.Set<String> mine = chipValueSet(chips);
        if (mine.isEmpty()) return false;
        for (JSONArray group : groups.values()) {
            java.util.Set<String> theirs = chipValueSet(group);
            if (!theirs.isEmpty() && theirs.containsAll(mine)) return true;
        }
        return false;
    }

    private static java.util.Set<String> chipValueSet(JSONArray chips) {
        java.util.Set<String> set = new java.util.HashSet<>();
        if (chips == null) return set;
        for (int i = 0; i < chips.length(); i++) {
            JSONObject chip = chips.optJSONObject(i);
            String v = chip == null ? "" : chip.optString("v").trim();
            if (!TextUtils.isEmpty(v)) set.add(v);
        }
        return set;
    }

    /** 档位行的组名（详情页的「当前音质：」「当前画质：」）：这一类不是列表筛选。 */
    private static boolean isTierLabel(String label) {
        if (TextUtils.isEmpty(label)) return false;
        return label.contains("音质") || label.contains("音質") || label.contains("画质")
                || label.contains("畫質") || label.contains("清晰度") || label.contains("品质");
    }

    /** 去掉一组取值里名字属于 {@code names} 的那些（页签行已经单独成组，不能在「分类」里再来一份）。 */
    private static JSONArray withoutNames(JSONArray chips, java.util.Set<String> names) throws Exception {
        if (chips == null || names == null || names.isEmpty()) return chips;
        JSONArray out = new JSONArray();
        for (int i = 0; i < chips.length(); i++) {
            JSONObject one = chips.optJSONObject(i);
            if (one == null) continue;
            if (names.contains(one.optString("n"))) continue;
            out.put(one);
        }
        return out;
    }

    private static JSONObject chipGroup(String name, JSONArray values) throws Exception {
        JSONObject group = new JSONObject();
        group.put("key", FILTER_KEY + name);
        group.put("name", name);
        group.put("value", values);
        return group;
    }

    /** 这一条虽然长得像控件，但是不是「有真地址、有标题、点下去有去处」的条目（整页兜底时用它判）。 */
    private boolean isClickableItem(ArticleList item) {
        if (item == null) return false;
        String url = item.getUrl() == null ? "" : item.getUrl().trim();
        if (TextUtils.isEmpty(url)) return false;
        if (actionHead(url).startsWith("toast://") || url.startsWith("hiker://search")) return false;
        if (isFoldClick(url)) return false;
        return !TextUtils.isEmpty(cleanTitle(item.getTitle()));
    }

    private String lenientSample(List<ArticleList> items) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < items.size() && i < 4; i++) {
            ArticleList item = items.get(i);
            if (i > 0) sb.append(" | ");
            sb.append(item.getType()).append("/").append(cleanTitle(item.getTitle()))
                    .append("/").append(briefUrl(item.getUrl()));
        }
        return sb.toString();
    }

    /**
     * 这一项是不是「分类导航行」里的一员。
     *
     * <p>分类 chip 与「展开/筛选」按钮在页面上长得一样（都是 scroll_button + 脚本地址），
     * 区别只在所在行：分类是一整行并列的 chips（点一下换分类），展开按钮单独一行
     * （河豚的 {@code UI.foldBtn} 前后各有一个 blank_block，切行后自成一行）。
     * 判据直接用宿主已有的 {@link #controlRows} 与 {@link #isNavRow}，再加「行内至少两项」——
     * 单个 chip 占一行的是独立按钮，不是分类。
     */
    private boolean isCategoryNavItem(List<ArticleList> items, ArticleList target) {
        if (target == null || items == null) return false;
        for (List<ArticleList> row : controlRows(items)) {
            if (row == null || row.size() < 2 || !isNavRow(row)) continue;
            for (ArticleList item : row) if (item == target) return true;
        }
        return false;
    }

    /**
     * 筛选行收在「展开」后面的站，替用户点一次把它取回来。
     *
     * <p>海阔本体里这一步是用户手点的（页面第一行是「展开」，点完才 push 出类型/地区/年份/排序）。
     * 宿主原生列表没有地方摆这个按钮，所以默认态永远拿不到筛选行、筛选条恒为空。
     *
     * <p>认哪个控件：只认「点它会重算本页」的（地址里带 {@code @lazyRule=} 且脚本里调 {@code refreshPage}），
     * 这是海阔里展开/收起唯一的实现方式；点完重跑页面，看筛选组有没有变多来确认。
     * 一个都没摊开就把变量还原，别把状态弄脏。
     */
    /**
     * 站点层只有一个「平台切换器」（⇄）时，替用户把平台列表摊开一次，读成站点组的值。
     *
     * <p>规则里这类页面分两态：收起态只渲染一个 ⇄ 按钮，点一下把 {@code dj_showplat} 翻成 1 再
     * {@code refreshPage()}，页面换成一排 {@code UI.text('七猫短剧')} + {@code putMyVar('dj_plat','qimao')}
     * 的平台枚举；再点一下翻回来，海报列表就回来了。海阔本体靠用户手点这两下，
     * 宿主原生列表没有地方放那个按钮，也不认「纯文字条目」的页面 —— 不代点的话，
     * 站点组里就只剩这个开关，用户点它等于让原生列表去显示一张只有平台名的页面（空页）。
     *
     * <p>做法：快照变量 → 点一次 ⇄ → 按同一地址重跑本页 → 把摊开那次的条目与原页条目并起来交回去
     * （平台行会被识别成站点层，海报行仍是这一页的列表）→ {@code restoreVars} 把状态收回收起态。
     * 代点属于宿主自己的动作，加不加这一次请求由调用方按「站点层是不是只有切换器」判定。
     */
    private List<ArticleList> expandSiteSwitcher(ArticleListRule rule, String url, List<ArticleList> items) {
        if (items == null || items.isEmpty()) return null;
        ArticleList switcher = null;
        try {
            List<List<ArticleList>> rows = chipSegments(items);
            // 页面上已经能看到平台枚举（规则的 ⇄ 处于展开态）就不用再点：点它只会把枚举收回。
            boolean enumerated = false;
            for (List<ArticleList> row : rows) {
                if (!isEnumerationRow(row)) continue;
                enumerated = true;
                SpiderDebug.log(TAG, "站点层展开 跳过代点：页面已有平台枚举 项=%d 写入口径=%s %s",
                        row.size(), uniformChipKeys(row), chipRowNames(row));
                break;
            }
            if (!enumerated) {
                // 收起态就是「⇄ + 收藏/上新/搜索」那一行，⇄ 可能不是整行唯一一项（聚合大全V2 短剧是 4 项），
                // 所以判据不能要求「站点层是一行一项」，要看这一行里有没有 ⇄。
                for (List<ArticleList> row : rows) {
                    for (ArticleList item : row) {
                        if (isSwitcherChip(item)) {
                            switcher = item;
                            break;
                        }
                    }
                    if (switcher != null) break;
                }
            }
            if (switcher == null) {
                SpiderDebug.log(TAG, "站点层展开 没找到 ⇄ 平台切换器，本页不做代点");
                return null;
            }
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "站点层展开 判定失败 err=%s", e.toString());
            return null;
        }
        String swUrl = switcher.getUrl() == null ? "" : switcher.getUrl().trim();
        if (TextUtils.isEmpty(swUrl)) return null;
        com.fongmi.hiker.service.parser.JSEngine engine = com.fongmi.hiker.service.parser.JSEngine.getInstance();
        java.util.Map<String, String> snapshot = engine.snapshotVars();
        // run() 会把引擎当前那页条目 clear 再填回去（通常就是 items 这个实例），先拷一份原始页。
        List<ArticleList> original = new ArrayList<>(items);
        try {
            clickRule(swUrl, rule);
            List<ArticleList> expanded = run(rule, url);
            if (expanded == null || expanded.isEmpty()) {
                SpiderDebug.log(TAG, "站点层展开 点开后页面为空，按原页继续 name=%s", chipName(switcher.getTitle()));
                // run() 已经把引擎那页条目换成摊开后的那份（通常就是调用方手里同一个实例），
                // 这里必须把原页那份拷贝交回去，否则调用方拿到的是「空的摊开页」。
                return original;
            }
            List<ArticleList> merged = new ArrayList<>(original);
            merged.addAll(expanded);
            // 摊开页到底长什么样必须留证：平台那十项若渲染成 text/card（不是 scroll/flex），
            // 控件行里根本不会出现，只按 controlRows 取站点值就永远是 0。日志里要有每一条的 col/title/url。
            if (SpiderDebug.isEnabled()) {
                SpiderDebug.log(TAG, "站点层展开 摊开页条目=%d，逐条：", expanded.size());
                for (int i = 0; i < expanded.size() && i < 40; i++) {
                    ArticleList it = expanded.get(i);
                    if (it == null) {
                        SpiderDebug.log(TAG, "站点层展开 摊开页 #%d null", i);
                        continue;
                    }
                    SpiderDebug.log(TAG, "站点层展开 摊开页 #%d col=%s title=%s url=%s", i,
                            it.getType(), chipName(it.getTitle()), briefUrl(it.getUrl()));
                }
            }
            int platforms = 0;
            try {
                platforms = chipLayerValues(merged, pickClassRow(merged), true).length();
            } catch (Throwable ignored) {
            }
            SpiderDebug.log(TAG, "站点层展开 name=%s 原页条目=%d 摊开后条目=%d 平台数=%d",
                    chipName(switcher.getTitle()), original.size(), expanded.size(), platforms);
            // 读不出平台值也交回原页拷贝：不能让调用方继续用被 run() 换掉的那个列表实例。
            return platforms > 0 ? merged : original;
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "站点层展开失败 err=%s", e.toString());
            return null;
        } finally {
            // 一律还原到收起态：代点写进去的 dj_showplat=1 不能留在引擎里，
            // 否则下一次取页拿到的是平台枚举页，列表又会是空的。
            engine.restoreVars(snapshot);
        }
    }

    private List<ArticleList> expandFilterArea(ArticleListRule rule, String url, List<ArticleList> items) {
        if (items == null || items.isEmpty()) return null;
        com.fongmi.hiker.service.parser.JSEngine engine = com.fongmi.hiker.service.parser.JSEngine.getInstance();
        java.util.Map<String, String> snapshot = engine.snapshotVars();
        int tried = 0;
        // items 往往就是引擎当前那页条目的同一个 List（getPageItems 返回的实例）：
        // 循环里 run() 重跑页面会把它 clear 再填回去，直接迭代必抛 ConcurrentModificationException，
        // 一整轮展开就此中断 → 筛选组恒为 0。先拷一份再迭代。
        List<ArticleList> candidates = new ArrayList<>(items);
        // 「展开 / 筛选」这类按钮才是要点的：河豚首页的筛选行默认收起，点分类不会把它摊开
        // （日志：点「电影」「精选推荐」「剧集」「综艺」后重跑页面，筛选组恒为 0）。
        // 所以先按文案把展开按钮挑到前面，找不到再按页面顺序退着试。
        List<ArticleList> ordered = new ArrayList<>();
        List<ArticleList> rest = new ArrayList<>();
        for (ArticleList item : candidates) {
            if (item == null) continue;
            String name = chipName(item.getTitle());
            if (name.contains("展开") || name.contains("筛选")) ordered.add(item);
            else rest.add(item);
        }
        ordered.addAll(rest);
        try {
            for (ArticleList item : ordered) {
                if (item == null) continue;
                // 分类导航行整行都是「切换分类」的 chip，点它不是把筛选摊开。
                // 以前这里对整页 chip 盲点，河豚首页点「精选推荐」时实际执行了下一项「电影」的脚本：
                // 日志里一次写入 jj_cls46=movie 等 5 个变量，整页内容随之变成电影分类——
                // 表现就是「点精选推荐，出来的是电影」。展开按钮永远不在分类行里，按行排除。
                if (isCategoryNavItem(candidates, item)) {
                    SpiderDebug.log(TAG, "展开筛选 跳过分类 chip「%s」", chipName(item.getTitle()));
                    continue;
                }
                String u = item.getUrl() == null ? "" : item.getUrl().trim();
                if (!u.contains("@lazyRule=") || !u.contains("refreshPage")) continue;
                String col = item.getType() == null ? "" : item.getType().trim().toLowerCase();
                if (!col.startsWith("scroll_button") && !col.startsWith("flex_button") && !"text".equals(col)) continue;
                if (isDeadAction(item.getTitle())) {
                    // 首页分类行里的「♡收藏」和类型 chip 长得一模一样，点下去会把整页换成收藏列表。
                    SpiderDebug.log(TAG, "展开筛选 跳过收藏按钮「%s」", chipName(item.getTitle()));
                    continue;
                }
                if (++tried > MAX_EXPAND_TRIES) break;
                String name = chipName(item.getTitle());
                try {
                    clickRule(u, rule);
                } catch (Throwable e) {
                    SpiderDebug.log(TAG, "展开筛选 点「%s」失败 err=%s", name, e.toString());
                    continue;
                }
                List<ArticleList> next;
                try {
                    next = run(rule, url);
                } catch (Throwable e) {
                    SpiderDebug.log(TAG, "展开筛选 点「%s」后重跑失败 err=%s", name, e.toString());
                    continue;
                }
                if (next == null || next.isEmpty()) continue;
                int groups = chipFilterGroups(next, null).length();
                SpiderDebug.log(TAG, "展开筛选 点「%s」后 条目=%d 筛选组=%d", name, next.size(), groups);
                if (groups > 0) return next;
            }
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "展开筛选失败 err=%s", e.toString());
        } finally {
            // 一律还原：以前只有「一个都没摊开」才还原，展开成功时直接 return，
            // 代点写进去的状态就永久留下了（河豚 jj_cls46 被写成 movie 后一直没回来，
            // 用户再点「精选推荐」看到的还是电影）。代点属于宿主自己的动作，不能改规则的页面状态。
            engine.restoreVars(snapshot);
        }
        return null;
    }

    /**
     * 这个 chip 改的是哪个维度（类型/地区/年份/排序…）。
     *
     * <p>先看状态 JSON 里有哪些键的值等于这个 chip 的标题；「全部」这种值会同时出现在好几个键上，
     * 这时用页面上那一行的标签来定维度（标签是规则自己写的「类型/地区/年份/排序」）。
     */
    private String chipDimension(JSONObject state, String title, String label) {
        if (state == null) return TextUtils.isEmpty(label) ? "" : label;
        java.util.List<String> hits = new java.util.ArrayList<>();
        java.util.Iterator<String> keys = state.keys();
        while (keys.hasNext()) {
            String key = keys.next();
            if (!TextUtils.isEmpty(title) && title.equals(String.valueOf(state.opt(key)).trim())) hits.add(key);
        }
        // 维度以状态 JSON 的键名为准（type / area / year / sort …）：这是规则自己的字段名，
        // 页面上那行标签只是给人看的文案，规则改文案、少写标签时不能被它带偏。
        String labelKey = dimensionKeyOfName(label);
        if (!TextUtils.isEmpty(labelKey) && hits.contains(labelKey)) return label;
        if (hits.size() == 1) {
            String key = hits.get(0);
            String name = dimensionName(key);
            // 认不出的维度就用状态里的原始键名，别丢组，也别退回页面文案。
            return TextUtils.isEmpty(name) ? key : name;
        }
        if (hits.size() > 1) {
            // "全部"这类值会同时命中多个键：先按维度名消歧（一个维度一条），
            // 仍分不出来就用第一个键——宁可名字不漂亮，也不要把两组混成一组。
            for (String key : hits) {
                String name = dimensionName(key);
                if (!TextUtils.isEmpty(name)) return name;
            }
            return hits.get(0);
        }
        return TextUtils.isEmpty(label) ? "" : label;
    }

    /** 分组名 → 状态键（用来和状态 JSON 对齐，判断页面标签是不是说的同一维度）。 */
    private String dimensionKeyOfName(String name) {
        if (TextUtils.isEmpty(name)) return "";
        switch (name.trim()) {
            case "类型":
            case "分类":
            case "剧情":
                return "type";
            case "地区":
            case "国家":
                return "area";
            case "年份":
            case "年代":
                return "year";
            case "排序":
                return "sort";
            case "语言":
                return "lang";
            default:
                return "";
        }
    }

    /** 状态键 → 宿主筛选条的分组名；认不出来的键返回空串，由调用方退回页面上的标签条。 */
    private String dimensionName(String key) {
        if (TextUtils.isEmpty(key)) return "";
        switch (key.toLowerCase()) {
            case "type":
            case "class":
            case "cate":
            case "genre":
                return "类型";
            case "area":
            case "region":
            case "country":
                return "地区";
            case "year":
                return "年份";
            case "sort":
            case "order":
            case "by":
                return "排序";
            case "lang":
            case "language":
                return "语言";
            case "category":
            case "tid":
            case "typeid":
                return "类型";
            case "letter":
                return "字母";
            case "duration":
                return "时长";
            case "level":
                return "级别";
            default:
                return "";
        }
    }

    /**
     * chip 的点击脚本末尾那一段参数是不是「整份筛选状态」。
     *
     * <p>河豚的 chip 长这样：
     * {@code #noLoading#@lazyRule=.js:(function(p){putMyVar('jj_path46',p);…refreshPage(true);})("{\"type\":\"全部\",…}")}。
     * 取最后一个字符串参数，能解成「至少两个键、值全是标量」的对象才算筛选状态；
     * 「收藏」那种多参数脚本最后一个参数是普通文本、「电影」这种分类 chip 是单个字符串，都不会被误认。
     */
    private JSONObject chipStateOf(String url) {
        if (TextUtils.isEmpty(url) || !url.contains("@lazyRule=")) return null;
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("\\)\\(\\s*\"((?:[^\"\\\\]|\\\\.)*)\"\\s*\\)\\s*$").matcher(url.trim());
        if (!m.find()) return null;
        String text = m.group(1).replace("\\\"", "\"").replace("\\\\", "\\").trim();
        if (!text.startsWith("{") || text.length() > 512) return null;
        try {
            JSONObject obj = new JSONObject(text);
            if (obj.length() < 2) return null;
            java.util.Iterator<String> keys = obj.keys();
            while (keys.hasNext()) {
                Object value = obj.opt(keys.next());
                if (value == null || value instanceof JSONObject || value instanceof JSONArray) return null;
            }
            return obj;
        } catch (Throwable e) {
            return null;
        }
    }


    /** 点击脚本里 {@code "json":} 后面是对象的是筛选，是字符串（分类地址）的是分类。 */
    private boolean isFilterClick(String url) {
        if (TextUtils.isEmpty(url)) return false;
        int i = url.indexOf("\"json\":");
        if (i < 0) return false;
        return url.substring(i + "\"json\":".length()).trim().startsWith("{");
    }

    /** 折叠/展开按钮：脚本里操作的是 {@code MY_RULE.group}，与分类无关。 */
    private boolean isFoldClick(String url) {
        if (TextUtils.isEmpty(url)) return false;
        if (url.contains("MY_RULE.group")) return true;
        // 脚本自己管的折叠开关：聚合大全V2 的 ➥ 是 putMyVar('sd_fold','0'/'1') + refreshPage，
        // 只切「筛选行显不显示」，既不换分类也不带筛选值。以前只认 MY_RULE.group，它就被收进了分类栏
        // （日志 homeContent classes=6，而真分类只有 5 个），点了没反应。
        return FOLD_VAR.matcher(url).find();
    }

    private String filterTypeOf(String url) {
        if (TextUtils.isEmpty(url)) return "";
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\"type\"\\s*:\\s*\"([^\"]*)\"").matcher(url);
        return m.find() ? m.group(1) : "";
    }

    /** 能不能当取值的基准地址：只有带 http(s) 的才算，其余（hiker://、#noLoading#、裸串）都不能拿去拼相对地址。 */
    private static boolean isRealUrl(String url) {
        if (TextUtils.isEmpty(url)) return false;
        String lower = url.toLowerCase();
        return lower.startsWith("http://") || lower.startsWith("https://");
    }

    /** 执行可点条目（分类/筛选/折叠按钮）的点击脚本：写 MY_VAR，页面下次重算时生效。 */
    private void clickRule(String url, ArticleListRule rule) {
        if (TextUtils.isEmpty(url)) return;
        int at = url.indexOf("@lazyRule=");
        if (at < 0) return;
        String base = url.substring(0, at);
        String js = url.substring(at + "@lazyRule=".length()).trim();
        // 前缀一个字都不能剥：HikerEngine.lazyRule 就是靠它区分「脚本」和「动态解析」
        // （.js:/js: 走引擎，其余走「取 base 页面再按选择器走」）。
        // 以前这里先剥掉再交下去，引擎看到的是 "((n,title,id)=>{…})('c1','专题','2')"，
        // 就按动态解析去抓 base="2" 这个地址 —— fetchText url=2 必然失败，
        // 脚本一次都没跑过（日志里没有 putVar change），点击只完成了一次空转：
        // 规则的 putMyVar('c1',…) 没写进去，本页重算读到的还是默认值，
        // 表现就是「所有大类点进去内容都一样」。
        // 写成 .js: 的统一归一成 js:（与详情条目自带 @rule 的处理同一口径）。
        if (js.startsWith(".js:")) js = "js:" + js.substring(4);
        // 必须带上规则上下文：脚本里的 putMyVar 要写进「这条规则」的变量域，
        // 否则后续按规则重算页面时读不到它写的分类/线路状态（点了没反应）。
        // 脚本里的 pd(data, 规则) 要按 MY_URL 拼相对地址：base 是 hiker://empty#noLoading# 这类伪地址时
        // 拼出来的是 http://#noLoading#/… 这种废地址（封面全灭）。伪地址时把 MY_URL 换成规则的站内根，
        // 也就是这段 HTML 真正所在的站；真实 http(s) 地址一律照用，不干预规则自己的取值基准。
        String myUrl = isRealUrl(base) ? base : (rule == null ? "" : rule.getUrl());
        String ret = com.fongmi.hiker.engine.HikerEngine.lazyRule(js, base, rule, isRealUrl(myUrl) ? myUrl : null);
        SpiderDebug.log(TAG, "click rule base=%s my=%s ret=%s", base, myUrl, ret);
    }

    /**
     * 标题去掉 html 标签与两端的「状态标记」——<b>全宿主唯一的取名字入口</b>。
     *
     * <p>以前这里只清 {@code “”‘’} 四个引号，规则用 {@code ● ✓ ✔ ⚡ ○ • · ▶ ►} 表态的完全不管，
     * 而 {@link #chipName} 自己另写了一条正则再剥一遍：调用方只要走 cleanTitle（筛选组名、分类名、
     * 目录条目、extras 里的名字）就会漏标——同一张筛选条上，有的项带「●」有的不带，看着像两套逻辑。
     * 现在标记剥离只在这里做一次，{@link #chipName} 直接复用，谁取名字都不会漏。
     *
     * <p>引号成对写法（{@code ‘‘全部’’}、河豚 {@code ““””标题}）由 {@link #stripTitleMarks} 循环剥两端，
     * 不再依赖 remove 成对子串。
     */
    private static String cleanTitle(String text) {
        if (TextUtils.isEmpty(text)) return "";
        String s = text.replaceAll("<[^>]+>", "");
        // 规则拿 &nbsp; 当缩进（期刊目录的「&nbsp;&nbsp;&nbsp;&nbsp;· 篇名」），
        // 不还原实体，原生列表上显示的就是字面量 &nbsp; —— 用户看到的「杂乱字母」。
        return decodeEntities(stripTitleMarks(s)).replace('\u00a0', ' ').trim();
    }

    /**
     * 规则没写 class_name 时，判断首页那一层是不是「目录」（hiker 里就是二级列表入口）。
     *
     * <p>判据取保守的一侧：至少 2 条、每条都有标题、每条 url 都是目录地址（{@code hiker://page/…}
     * 或带 {@code @rule=}）、且不是动作卡。只要有一条是正片地址就返回 null，仍按推荐列表输出——
     * 宁可把混合内容留在列表里，也不要把正片错当分类藏起来。
     *
     * <p>分类 id 复用目录条目的 payload，点开时 categoryContent 会按 {@link #DIR_ID} 前缀走
     * {@link #dirContent}，也就是海阔里点一下站点卡片进二级列表的那一步。
     */
    private JSONArray dirClasses(ArticleListRule rule, List<ArticleList> items) throws Exception {
        if (items == null) return null;
        // 只拿「有标题也有地址」的条目判断：纯图占位（banner、分隔图）既不是分类也不是正片。
        List<ArticleList> usable = new ArrayList<>();
        for (ArticleList item : items) {
            if (item == null || TextUtils.isEmpty(item.getTitle())) continue;
            if (TextUtils.isEmpty(item.getUrl()) || TextUtils.isEmpty(item.getUrl().trim())) continue;
            usable.add(item);
        }
        if (usable.size() < 2) return null;
        for (ArticleList item : usable) {
            String url = item.getUrl().trim();
            if (!isDirEntry(rule, url)) return null;
            if (actionCardOf(rule, stripHtml(item.getTitle()), url, item.getExtra()) != null) return null;
        }
        JSONArray result = new JSONArray();
        for (ArticleList item : usable) {
            String title = stripHtml(item.getTitle());
            String url = item.getUrl().trim();
            JSONObject c = new JSONObject();
            c.put("type_id", encode(DIR_ID, title, url, item.getExtra(), null, null));
            c.put("type_name", title);
            result.put(c);
        }
        return result;
    }

    /**
     * 整页条目都是「可点、有标题、但没有封面/控件形态」时，把它们当分类栏交付。
     *
     * <p>这类页（顺丰首页）在规则里是「一屏入口」：每条点开就是它自己的二级目录，
     * 规则并不会给它们 pin 海报位。{@link #dirClasses} 认它们需要「地址是 hiker://page /
     * 带 @rule，或详情是海报墙」这些判据，认不出时会退回 singleClass + 空列表，
     * 页面就只剩一句「这里什么都没有」。这里按可点条目兜底，语义仍是「分类」：点一条进它的下一层。
     */
    private JSONArray entryClassesOf(List<ArticleList> items) throws Exception {
        if (items == null) return null;
        List<ArticleList> entries = new ArrayList<>();
        for (ArticleList item : items) {
            if (!isClickableItem(item)) continue;
            // 光秃秃的 hiker://empty 是分区标题/占位，不是目录入口：它进分类栏就是个点了没反应的死分类。
            String url = item.getUrl() == null ? "" : item.getUrl().trim();
            if (isListNoiseItem(item.getTitle(), url)) continue;
            entries.add(item);
        }
        if (entries.size() < 2) return null;
        JSONArray result = new JSONArray();
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (ArticleList item : entries) {
            String title = stripHtml(item.getTitle());
            String url = item.getUrl().trim();
            if (!seen.add(title + "|" + url)) continue;
            JSONObject c = new JSONObject();
            c.put("type_id", encode(DIR_ID, title, url, item.getExtra(), null, null));
            c.put("type_name", title);
            result.put(c);
        }
        return result.length() >= 2 ? result : null;
    }

    /**
     * 这一条是不是「下一层列表的入口」。
     *
     * <p>两种形态都算：
     * <ol>
     *   <li>{@code hiker://page/…} / 带 {@code @rule=} 的复合地址（常规目录）；</li>
     *   <li>普通 http 页面，但规则的 {@code detail_find_rule} 把它解析成<b>海报墙</b>
     *       （{@code detail_col_type} 是 movie_/icon_/pic_ 这类）——这在海阔里点一下就是
     *       「进这个分类的影片列表」，YTB视频 就是这种：首页 25 条全是
     *       {@code /api/videosort/58?page=fypage} 这样的分类页地址。</li>
     * </ol>
     * 反过来，{@code detail_col_type} 是 {@code text_*} 时这一层是剧集行（正片），不能当分类。
     */
    private boolean isDirEntry(ArticleListRule rule, String url) {
        if (com.fongmi.hiker.engine.HikerEngine.isDirUrl(url)) return true;
        if (rule == null) return false;
        String detailRule = rule.getDetail_find_rule();
        if (TextUtils.isEmpty(detailRule)) return false;
        if (!(url.startsWith("http://") || url.startsWith("https://"))) return false;
        String path = url.toLowerCase().replaceAll("[?#].*$", "");
        if (path.endsWith(".m3u8") || path.endsWith(".mp4") || path.endsWith(".flv") || path.endsWith(".mkv")) return false;
        return isGridColType(rule.getDetail_col_type());
    }

    /** 详情/下级列表的形态是不是「海报墙」：movie_3 / icon_5 / pic_2 / banner … */
    private boolean isGridColType(String colType) {
        if (TextUtils.isEmpty(colType)) return false;
        String c = colType.trim().toLowerCase();
        return c.startsWith("movie") || c.startsWith("icon") || c.startsWith("pic")
                || c.startsWith("banner") || c.startsWith("img") || c.startsWith("card");
    }

    /**
     * 分类页第 N 页的地址：{@code fypage} 填成页码。
     *
     * <p>{@link #firstPageUrl} 只给第一页（{@code fypage} 恒为 1）。以前动态分类翻页也用它，
     * 于是 page=2/3 请求的还是第 1 页地址，抓回来的 html 与第一页逐字节相同（日志里
     * 「home start page=2 htmlLen=23686」和第一页一模一样），列表自然翻不动、还会被判成「与上一页重复」。
     * 地址里没有 {@code fypage} 的规则（靠页面上的「下一页」chip 翻页）保持原样。
     */
    private String pagedUrl(ArticleListRule rule, int page) {
        String raw = rule.getUrl() == null ? "" : rule.getUrl();
        if (page <= 1 || !raw.contains("fypage")) return firstPageUrl(rule);
        String u = raw;
        if (u.startsWith("hiker://empty##")) u = u.substring("hiker://empty##".length());
        else if (u.startsWith("hiker://empty#")) u = u.substring("hiker://empty#".length());
        return com.fongmi.hiker.service.parser.CommonParser.parsePageClassUrl(u, page, rule);
    }

    /**
     * 首页地址：照搬 hiker 的 {@code HttpParser.getFirstPageUrl}（处理 {@code hiker://empty#http…}、
     * {@code [firstPage=…]}、{@code fypage@-1@*2@/fyclass} 这类写法）。
     */
    private String firstPageUrl(ArticleListRule rule) {
        return com.fongmi.hiker.utils.HttpParser.getFirstPageUrl(rule.getUrl());
    }

    /**
     * 分类地址：照搬 hiker 的 {@code CommonParser.parsePageClassUrl}——把该分类的 url 填进
     * {@code fyclass}/{@code fyAll}，页码填进 {@code fypage}，并保留 {@code ;} 后面的附加段。
     */
    private String classPageUrl(ArticleListRule rule, int index, int page) {
        ArticleListRule copy = com.alibaba.fastjson.JSON.parseObject(com.alibaba.fastjson.JSON.toJSONString(rule), ArticleListRule.class);
        if (copy == null) copy = rule;
        copy.setClass_url(classOf(rule, index));
        return com.fongmi.hiker.service.parser.CommonParser.parsePageClassUrl(rule.getUrl(), page, copy);
    }

    private String classOf(ArticleListRule rule, int index) {
        String urls = rule.getClass_url();
        if (TextUtils.isEmpty(urls)) return "";
        String[] split = urls.split("&");
        return index >= 0 && index < split.length ? split[index] : split[0];
    }

    /**
     * 分类名 → 它在规则 {@code class_name} 里的下标。
     *
     * <p>分类页重算时 {@code MY_CLASS_NAME}/{@code MY_CLASS_URL} 必须是这一页的分类：
     * 以前一律 {@code applyEnv(rule, 0)}，在「剧集」页上跑脚本看到的分类名还是第一个，
     * 规则按名字分派的逻辑就全走偏了。名字对不上时退回 0（与旧行为一致）。
     */
    private int classIndexByName(ArticleListRule rule, String name) {
        if (TextUtils.isEmpty(rule.getClass_name()) || TextUtils.isEmpty(name)) return 0;
        String[] names = rule.getClass_name().split("&");
        for (int i = 0; i < names.length; i++) {
            if (name.equals(names[i].trim())) return i;
        }
        return 0;
    }

    private int parseIndex(String tid) {
        try {
            return Integer.parseInt(tid);
        } catch (Throwable e) {
            return 0;
        }
    }

    private int parsePage(String pg) {
        try {
            return Math.max(1, Integer.parseInt(pg));
        } catch (Throwable e) {
            return 1;
        }
    }

    /**
     * 规则自带的筛选条：hiker 用 {@code area_name/area_url}、{@code year_name/year_url}、
     * {@code sort_name/sort_url} 这六对字段声明「地区/年代/排序」的名称与替换词（都用 & 分隔），
     * 这里翻成宿主认的 filters 结构，每个分类一份。
     */
    private JSONObject filters(ArticleListRule rule) throws Exception {
        JSONObject root = new JSONObject();
        int count = Math.max(1, rule.getClass_name() == null ? 1 : rule.getClass_name().split("&").length);
        JSONArray groups = filterGroups(rule);
        if (groups.length() == 0) return root;
        for (int i = 0; i < count; i++) root.put(String.valueOf(i), new JSONArray(groups.toString()));
        SpiderDebug.log(TAG, "filters id=%s groups=%d classes=%d", siteId, groups.length(), count);
        return root;
    }

    private JSONArray filterGroups(ArticleListRule rule) throws Exception {
        JSONArray groups = new JSONArray();
        addFilter(groups, "area", "地区", rule.getArea_name(), rule.getArea_url());
        addFilter(groups, "year", "年代", rule.getYear_name(), rule.getYear_url());
        addFilter(groups, "sort", "排序", rule.getSort_name(), rule.getSort_url());
        return groups;
    }

    private void addFilter(JSONArray groups, String key, String label, String names, String urls) throws Exception {
        if (TextUtils.isEmpty(names) || TextUtils.isEmpty(urls)) return;
        String[] nameArr = names.split("&");
        String[] urlArr = urls.split("&");
        if (nameArr.length == 0) return;
        JSONArray values = new JSONArray();
        JSONObject all = new JSONObject();
        all.put("n", "全部");
        all.put("v", "");
        values.put(all);
        for (int i = 0; i < nameArr.length; i++) {
            if (TextUtils.isEmpty(nameArr[i])) continue;
            JSONObject item = new JSONObject();
            item.put("n", cleanTitle(nameArr[i]));
            item.put("v", i < urlArr.length ? urlArr[i] : "");
            values.put(item);
        }
        if (values.length() <= 1) return;
        JSONObject group = new JSONObject();
        group.put("key", key);
        group.put("name", label);
        group.put("value", values);
        groups.put(group);
    }

    /**
     * 每个分类「上一轮请求时的分类与筛选选择」。
     *
     * <p>本体 {@code ArticleListFragment#onClassClick} 每次点 chip 都 {@code setFirstHeader(urltype)}，
     * 之后 {@code parsePageClassUrl} 遇到 {@code fyAll}（四维共用一个占位）就按那一维替换。
     * 宿主的分类页是一次请求把「分类 + 已选筛选」一起带过来，没有点击事件可挂，只能靠比较：
     * 分类变了 → class；分类没变而某一维筛选变了 → 那一维；两者都没变（翻页、重进）→ 沿用上次的。
     */
    private static final java.util.Map<String, String> LAST_FILTER_DIM = new java.util.concurrent.ConcurrentHashMap<>();

    /** 同一 key 上一次看到的「分类 + 筛选」取值快照，用来判断这一次到底改了什么。 */
    private static final java.util.Map<String, String> LAST_FILTER_STATE = new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * 把用户选的筛选值写回规则（fyarea/fyyear/fysort 与 MY_AREA 系列环境变量），
     * 并把 {@code firstHeader} 定成这一次真正被改动的维度。
     */
    private void applyFilters(ArticleListRule rule, HashMap<String, String> extend, int index) {
        if (rule == null) return;
        String key = siteId + "|" + index;
        String area = extend == null ? null : extend.get("area");
        String year = extend == null ? null : extend.get("year");
        String sort = extend == null ? null : extend.get("sort");
        String state = index + "|" + (area == null ? "" : area) + "|" + (year == null ? "" : year) + "|" + (sort == null ? "" : sort);
        String dim = resolveFirstHeader(key, state, rule);
        if (area != null) {
            rule.setArea_url(area);
            rule.setEnv("MY_AREA_NAME", filterLabel(rule.getArea_name(), rule.getArea_url(), area));
            rule.setEnv("MY_AREA_URL", area);
        }
        if (year != null) {
            rule.setYear_url(year);
            rule.setEnv("MY_YEAR_NAME", filterLabel(rule.getYear_name(), rule.getYear_url(), year));
            rule.setEnv("MY_YEAR_URL", year);
        }
        if (sort != null) {
            rule.setSort_url(sort);
            rule.setEnv("MY_SORT_NAME", filterLabel(rule.getSort_name(), rule.getSort_url(), sort));
            rule.setEnv("MY_SORT_URL", sort);
        }
        rule.setFirstHeader(dim);
        SpiderDebug.log(TAG, "filter id=%s index=%d firstHeader=%s area=%s year=%s sort=%s", siteId, index, dim,
                String.valueOf(area), String.valueOf(year), String.valueOf(sort));
    }

    /**
     * 这一次该按哪一维替换 {@code fyAll}。
     *
     * @param state {@code 分类下标|area|year|sort} 快照
     */
    private String resolveFirstHeader(String key, String state, ArticleListRule rule) {
        String previous = LAST_FILTER_STATE.get(key);
        String dim = LAST_FILTER_DIM.get(key);
        LAST_FILTER_STATE.put(key, state);
        String next;
        if (previous == null || TextUtils.isEmpty(dim)) {
            // 第一次进这个分类：本体 instance() 的优先级（分类先占）
            next = firstHeaderOf(rule);
        } else if (previous.equals(state)) {
            // 分类、筛选都没动（翻页、重进同一页）：沿用上一次的维度，别把选了地区又翻页的规则打回分类
            next = dim;
        } else {
            int bar = previous.indexOf('|');
            String prevIndex = bar < 0 ? previous : previous.substring(0, bar);
            String prevFilters = bar < 0 ? "" : previous.substring(bar + 1);
            int bar2 = state.indexOf('|');
            String filters = bar2 < 0 ? "" : state.substring(bar2 + 1);
            if (!prevIndex.equals(bar2 < 0 ? state : state.substring(0, bar2))) {
                next = "class";
            } else if (!prevFilters.equals(filters)) {
                // area|year|sort 三段里取最后变动的那一段，和用户「最后点的那一项」等价
                String[] before = prevFilters.split("\\|", -1);
                String[] after = filters.split("\\|", -1);
                String[] names = {"area", "year", "sort"};
                next = dim;
                for (int i = 0; i < names.length && i < before.length && i < after.length; i++) {
                    if (!before[i].equals(after[i])) next = names[i];
                }
            } else {
                next = "class";
            }
        }
        LAST_FILTER_DIM.put(key, next);
        return next;
    }

    /** 本体 {@code instance()}：分类 → 地区 → 年代 → 排序，取第一个声明的维度。 */
    private static String firstHeaderOf(ArticleListRule rule) {
        if (rule == null) return "class";
        if (!TextUtils.isEmpty(rule.getClass_name())) return "class";
        if (!TextUtils.isEmpty(rule.getArea_name())) return "area";
        if (!TextUtils.isEmpty(rule.getYear_name())) return "year";
        if (!TextUtils.isEmpty(rule.getSort_name())) return "sort";
        return "class";
    }

    /** 取筛选项的显示名（规则里 name/url 一一对应，没对上就原样用替换词）。 */
    private String filterLabel(String names, String urls, String value) {
        if (TextUtils.isEmpty(names) || TextUtils.isEmpty(urls)) return value;
        String[] nameArr = names.split("&");
        String[] urlArr = urls.split("&");
        for (int i = 0; i < urlArr.length && i < nameArr.length; i++) {
            if (urlArr[i].equals(value)) return nameArr[i];
        }
        return value;
    }

    /**
     * 规则上下文里的分类信息（手册「JS域内变量」：MY_CLASS_NAME / MY_CLASS_URL 仅在首页且规则写了替换词时可用）。
     * 排序/地区/年代宿主还没有筛选条，保持空串等于海阔"未选择"时的取值。
     */
    private void applyEnv(ArticleListRule rule, int index) {
        if (rule == null) return;
        String[] names = TextUtils.isEmpty(rule.getClass_name()) ? new String[0] : rule.getClass_name().split("&");
        String name = index >= 0 && index < names.length ? names[index] : "";
        rule.setEnv("MY_CLASS_NAME", name);
        rule.setEnv("MY_CLASS_URL", classOf(rule, index));
    }

    /** 选集/章节倒序（手册 setPageReverse/isPageReversed）：输出前按规则的上次设置反转。 */
    private JSONArray applyReverse(String ruleTitle, JSONArray list) {
        if (list == null || list.length() < 2) return list;
        // 倒序 key 是规则标题（JS 侧 setPageReverse 写的就是它），不是站点 id
        if (!com.fongmi.hiker.service.parser.JSEngine.isPageReversedFor(ruleTitle)) return list;
        JSONArray reversed = new JSONArray();
        try {
            for (int i = list.length() - 1; i >= 0; i--) reversed.put(list.get(i));
        } catch (org.json.JSONException e) {
            SpiderDebug.log(TAG, "applyReverse 失败，按原顺序输出 key=%s err=%s", ruleTitle, e.getMessage());
            return list;
        }
        return reversed;
    }

    private List<ArticleList> run(ArticleListRule rule, String url) {
        SpiderDebug.log(TAG, "run id=%s ua=%s url=%s", siteId, rule.getUa(), url);
        return HikerEngine.home(rule, url);
    }

    /**
     * 无标题的网页型条目用什么名字：取地址的域名（{@code x5_webview_single} 这类整页网页卡
     * 规则只给地址不给名字）。只有地址是真实 http(s) 页面时才兜底——纯控件/占位没有可兜的名字。
     */
    private static String webEntryTitle(String url) {
        if (TextUtils.isEmpty(url) || !isRealUrl(url)) return "";
        try {
            java.net.URI uri = new java.net.URI(url);
            String host = uri.getHost();
            if (TextUtils.isEmpty(host)) return "";
            return host.startsWith("www.") ? host.substring(4) : host;
        } catch (Throwable e) {
            return "";
        }
    }

    private JSONArray toVodList(ArticleListRule rule, List<ArticleList> items, boolean allowDetail) throws Exception {
        return toVodList(rule, items, allowDetail, null, null);
    }

    /**
     * @param enterAddr   进入这一层时用的地址（目录层的 payload {@code u}）。{@code rule.getUrl()} 不能用：
     *                    本页脚本一旦改写 MY_RULE，rule 上的 url 就变成子规则那一张真实网页
     *                    （藏书阁 → 故事会 的 {@code intro.php?url=…;GET;UTF-8;{User-Agent@…}}），
     *                    拿它当「本页」再开一层，任何页规则都建不出来（日志：dirContent no-page，
     *                    一次请求都没发）。空时退回 rule.getUrl()。
     * @param enterParams 同上，进入这一层时带的参数（目录层 payload {@code p}）。
     */
    private JSONArray toVodList(ArticleListRule rule, List<ArticleList> items, boolean allowDetail,
                                String enterAddr, String enterParams) throws Exception {
        logItemShapes(rule, items);
        JSONArray list = new JSONArray();
        if (items == null) return list;
        // 本规则 pages 表里每个子页的规则体（path → js 规则）。用来判断「hiker://page/xx」这一条
        // 点开是详情页还是一层列表 —— 见 isDetailPageItem。
        java.util.Map<String, String> pageRules = pageRulesOf(rule);
        // 解析出来的条目有多少因为「没标题 / 空对象」被丢掉，必须留痕：
        // 之前这类条目静默消失，页面上只表现为「少了几条」，查不出是规则给空了还是我们丢了。
        int emptyItems = 0;
        int skippedNoUrl = 0;
        int skippedClickCard = 0;
        for (ArticleList item : items) {
            if (item == null) {
                emptyItems++;
                continue;
            }
            String title = stripHtml(item.getTitle());
            // 网页型条目（整页网页卡 x5_webview_single / 地址就是 http 页面）规则常常不给标题：
            // 本体照样把它渲染成一个入口，宿主按「没标题就当空条目」丢掉，整页就成空白
            // （日志实证：藏书阁「全网热搜」只剩 1 条 x5_webview_single，标题空 → 判第 1 页为空）。
            // 名字用站点名兜底，点开仍是那张网页，语义没变。
            String url = item.getUrl() == null ? "" : item.getUrl().trim();
            if (TextUtils.isEmpty(title)) {
                String guess = webEntryTitle(url);
                if (TextUtils.isEmpty(guess)) {
                    emptyItems++;
                    continue;
                }
                title = guess;
                SpiderDebug.log(TAG, "toVodList 无标题网页条目按站点名兜底 name=%s url=%s", title, briefUrl(url));
            }
            JSONObject vod = new JSONObject();
            vod.put("vod_name", title);
            vod.put("vod_pic", cleanPicUrl(item.getPic()));
            vod.put("vod_remarks", TextUtils.isEmpty(item.getDesc()) ? "" : stripHtml(item.getDesc()));
            // 页面型 / 功能型条目（x5:// 开网页、func://background 收窗口）不是可播放的片子，
            // 走宿主的动作卡协议，别让它们变成一条“点了进播放器却是网页”的死条目。
            String card = actionCardOf(rule, title, url, item.getExtra(), item.getType());
            if (card != null) {
                vod.put("vod_id", card);
                vod.put("vod_tag", "action");
                list.put(vod);
                continue;
            }
            // 纯点击卡（河豚首页的「热门电影/热门剧集/热门动漫」这类快捷入口）：
            // 地址只有宿主标记 #noLoading##noHistory# + 一段 @lazyRule 脚本，脚本干的事就是
            // putMyVar('jj_cls46','movie') 再 refreshPage()，也就是「点一下把首页切到这个分类」。
            // 它没有可抓的页面地址（detailPageUrl 剥完只剩空标记，fetch 直接报 no scheme），
            // 以前被当成普通条目走详情，于是首页第一格出现一张点了播不了的「热门电影」卡片。
            // 分类栏里本来就有同名分类，这里整条剔掉；播放脚本不会 refreshPage，不会误伤。
            if (isClickOnlyCard(url)) {
                skippedClickCard++;
                SpiderDebug.log(TAG, "toVodList 剔除纯点击卡（点了只是切分类/刷新，无可抓地址） name=%s url=%s", title, url);
                continue;
            }
            // 阅读类里的「可展开栏目」（故事会一期 push 的 开卷故事△/笑话△/新传说△…）：
            // 点它是在这一页把这一节的故事展开/收起，既不是导航 chip 也不是正文。
            // 本体里点一下就是「这一页重算一遍」，宿主原生列表没有原地重绘，
            // 于是把它编成一个「把这一下点击执行掉、再用本页地址与本页参数重算」的目录层。
            if (isExpandableSection(item)) {
                // 「本页」取进入这一层时的地址/参数，不取 rule：脚本改写 MY_RULE 后
                // rule.getUrl() 已经是子规则那张网页（还带 hiker 链接后缀），
                // 用它当新层地址解析不出页规则 = 点栏目「没内容」。
                String layerUrl = !TextUtils.isEmpty(enterAddr) ? enterAddr
                        : (rule == null || rule.getUrl() == null ? "" : rule.getUrl());
                String layerParams = !TextUtils.isEmpty(enterParams) ? enterParams
                        : (rule == null ? "" : rule.getParams());
                vod.put("vod_id", expandDirId(title, layerUrl, layerParams, url, item.getPic()));
                vod.put("vod_tag", "folder");
                SpiderDebug.log(TAG, "toVodList 可展开栏目按内容条目出卡 name=%s 本页=%s",
                        title, briefUrl(layerUrl));
                list.put(vod);
                continue;
            }
            // 阅读规则的「章节」也是 hiker://page/xx，但它点开是正文、不是又一层列表：
            // 直接当正文条目（text_id）走详情→阅读，别把它变成目录再多套一层。
            // 地址是 hiker://empty 但带 @rule= 的行同样是正文：本体里它点开就是「跑这条脚本出一页正文」
            // （故事会一期展开后 push 出来的那 17 篇就是这样），不能当「分区标题」丢掉。
            boolean scriptedLeaf = isReadRule(rule) && isScriptedTextLeaf(item);
            boolean readLeaf = (isReadRule(rule) && isTextCol(item.getType()) && !isBlankUrl(url)) || scriptedLeaf;
            if (isReadRule(rule) && !readLeaf && isTextCol(item.getType()) && isBlankUrl(url)) {
                // 阅读类的分区标题（期刊目录的「▶开卷故事」）与排版行：没有地址，是给人看的标题，
                // 不是能点开的内容。以前它们会变成一张点了没反应的卡片。
                skippedNoUrl++;
                continue;
            }
            // 音乐规则里的「榜单/合集」：地址是规则自己的页（汽水音乐 的
            // {@code hiker://page/hs?id=collection:…}，点开那一页得到的就是这张榜单里的所有歌）。
            // 海阔本体把它当目录——再开一层列表，点一首播一首；但音乐没有「剧集」概念，
            // 那一层列表里只有歌，用户要的是「点榜单直接进详情，整张榜单就是选集网格，
            // 播完一首自然接下一首」。所以这一条不进 folder 分支，落到底部按详情编码，
            // 由 detailContent 把那一页的条目全摊成同一线路的剧集。
            boolean musicCollection = isMusicCollectionItem(rule, url);
            if (musicCollection) {
                SpiderDebug.log(TAG, "toVodList 音乐榜单/合集按详情出卡 name=%s url=%s", title, briefUrl(url));
            }
            if (com.fongmi.hiker.engine.HikerEngine.isDirUrl(url) && !readLeaf && !musicCollection && !isDetailPageItem(url, pageRules)) {
                // 目录条目：点开是下一层列表（hiker 的 FilmListActivity / 二级列表），
                // webhtv 里用 vod_tag=folder 走现有的 openFolder 逐层下潜，返回键自然退回上一层。
                vod.put("vod_id", encode(DIR_ID, title, url, item.getExtra(), null, null));
                vod.put("vod_tag", "folder");
            } else if (readLeaf) {
                // 期刊这类：目录页的章节行是 text_1 + hiker://page/text，正文在那一页脚本里。
                vod.put("vod_id", textIdOf(title, url, item.getExtra(), item.getPic()));
            } else if (!musicCollection && allowDetail && rule != null && !TextUtils.isEmpty(rule.getDetail_find_rule())) {
                // 直播盒子这类：条目 url 是普通网页，规则用 detail_find_rule 再出一层列表（平台→主播）。
                // 海阔里这一层就是「详情页的剧集列表」，所以这里不再当目录多套一层，直接把
                // detail_find_rule 塞进条目，点开即由 detailContent 展开成剧集。
                vod.put("vod_id", encode(VOD_ID, title, url, item.getExtra(), rule.getDetail_find_rule(), rule.getDetail_col_type(), item.getPic()));
            } else {
                // 地址原样带进详情：可能是 {urls:[…]}（多线路）或含 $ / 换行的播放列表，
                // 统一在 detailContent 里按海阔语义拆，别在这里提前只取第一条。
                // extra 必须带上：条目点开是「带 @rule= 自带详情脚本」时（hiker://empty?#…@rule=js:…），
                // 脚本读的是 MY_PARAMS —— 也就是这里的 extra。以前这一支把 extra 写成 null，
                // 规则 `${MY_PARAMS.id}` 拿到空值就转去 getMyVar('keyword')，一路 NPE，
                // 表现为「点开只有一集、播放地址加载失败」。
                vod.put("vod_id", encode(VOD_ID, title, url, item.getExtra(), null, null, item.getPic()));
            }
            list.put(vod);
        }
        if (emptyItems > 0) {
            SpiderDebug.log(TAG, "toVodList 跳过无标题/空条目 %d 条，入列表 %d 条（原始 %d）",
                    emptyItems, list.length(), items.size());
        }
        if (skippedNoUrl > 0) {
            SpiderDebug.log(TAG, "toVodList 跳过阅读类分区标题/无地址文本行 %d 条，入列表 %d 条", skippedNoUrl, list.length());
        }
        if (skippedClickCard > 0) {
            SpiderDebug.log(TAG, "toVodList 剔除纯点击卡 %d 条（首页快捷分类入口），入列表 %d 条", skippedClickCard, list.length());
        }
        return list;
    }

    /** 没有可点地址的行（分区标题、纯排版行）。hiker://empty 是海阔的占位页。 */
    private boolean isBlankUrl(String url) {
        return TextUtils.isEmpty(url) || url.startsWith("hiker://empty");
    }

    /**
     * 剥掉 {@code @lazyRule=}/{@code @rule=} 脚本与 {@code #noLoading#} 这类宿主标记后，
     * 还剩下的页面地址。纯点击卡（{@code #noLoading##noHistory#@lazyRule=…}）返回空串。
     */
    private String clickCardPage(String url) {
        int cut = url.indexOf("@lazyRule=");
        int rule = url.indexOf("@rule=");
        if (rule >= 0 && (cut < 0 || rule < cut)) cut = rule;
        String page = cut < 0 ? url : url.substring(0, cut);
        page = page.replaceAll("#[^#]*#", "").replaceAll("#[^#]*$", "");
        return page.trim();
    }

    /**
     * 详情页地址里的片 id（{@code vid=…}）。规则没把片 id 放在 query 上时返回空串。
     */
    public static String vidOfDetailUrl(String url) {
        if (TextUtils.isEmpty(url)) return "";
        int at = url.indexOf("vid=");
        if (at < 0) return "";
        String rest = url.substring(at + 4);
        int end = rest.length();
        for (int i = 0; i < rest.length(); i++) {
            char c = rest.charAt(i);
            if (c == '&' || c == '#' || c == '?' || c == '/' || c == '@') {
                end = i;
                break;
            }
        }
        return rest.substring(0, end).trim();
    }

    /**
     * 音乐规则里的「榜单/合集」条目：点开的那一页本身就是这张榜单的全部曲目。
     *
     * <p>判据只用规则事实，三条同时成立：① 规则 {@code type=music}；② 条目地址是规则自己的页
     * （{@code hiker://page/<path>}）；③ 这一页带着具体的资源 {@code id} 参数
     * （汽水音乐 的「汽水热歌榜」就是 {@code hiker://page/hs?id=collection:…}）。
     *
     * <p>第 ③ 条是「不越界」的护栏：带 {@code id} 的页指向的是<b>一个具体合集</b>（整张榜单、
     * 一张歌单），页内条目就是曲目；而只有 {@code url=…}/{@code type=…} 的页多半是<b>目录列表</b>
     * （一堆专辑/榜单的索引），把它当详情会把「目录」摊成一堆点开播不了的假剧集。
     * 判别不了的继续走原来的目录层，行为不变。
     *
     * <p>为什么这类条目不能按目录处理：海阔本体把它当二级列表（进一层列表，点一首播一首），
     * 但音乐没有「一集一集」的概念，那一层列表里每一行都是歌，用户要的是「点榜单直接进详情，
     * 整张榜单就是详情页的选集网格，播完一首自动接下一首」。所以这一类落到底部按详情编码，
     * 由 detailContent 跑那一页、把页内条目全摊成同一线路的剧集（`detail` 里已是
     * {@code 条目=1[汽水热歌榜] 线路=1[线路1]} + 51 集）。
     *
     * <p>视频规则（{@code type} 不是 music）一条都不进这里，二级目录原样保留。
     */
    private static boolean isMusicCollectionItem(ArticleListRule rule, String url) {
        if (rule == null) return false;
        if (!"music".equalsIgnoreCase(String.valueOf(rule.getType()).trim())) return false;
        if (TextUtils.isEmpty(url)) return false;
        String u = url.trim();
        if (!u.startsWith("hiker://page/")) return false;
        return hasQueryParam(u, "id");
    }

    /** 地址的查询段里有没有这个参数名（{@code ?a=1&b=2} 里查 {@code a}）。 */
    private static boolean hasQueryParam(String url, String key) {
        int q = url.indexOf('?');
        if (q < 0) return false;
        int end = url.indexOf('#', q);
        String query = end < 0 ? url.substring(q + 1) : url.substring(q + 1, end);
        for (String seg : query.split("&")) {
            int eq = seg.indexOf('=');
            String k = eq < 0 ? seg : seg.substring(0, eq);
            if (key.equals(k.trim())) return true;
        }
        return false;
    }

    /**
     * 这个条目是不是「别的片」——详情页底部的相关推荐 / 猜你喜欢。
     *
     * <p>它们和选集用同一种海报卡片，{@link #isEpisodeItem} 分不出来：青花瓷影视 6 集的详情页后面
     * 跟了 12 条推荐，一起交给播放页就成 18 集，集名全是别的片。
     * 两条同时成立才认定：① 条目地址是 {@code hiker://page/} 页面地址（点开能进另一页）；
     * ② 该地址的 {@code vid} 与本页 {@code vid} 不同。本页取不到 vid 时不判，维持原样。
     *
     * @return 别的片的 vid；是这一页自己的条目时返回空串
     */
    public static String otherVodVid(String itemUrl, String pageVid) {
        if (TextUtils.isEmpty(itemUrl) || TextUtils.isEmpty(pageVid)) return "";
        if (!itemUrl.startsWith("hiker://page/")) return "";
        String vid = vidOfDetailUrl(itemUrl);
        if (TextUtils.isEmpty(vid) || vid.equals(pageVid)) return "";
        return vid;
    }

    /**
     * 条目地址就是本规则 pages 表里的详情页（{@link #isDetailPageItem} 判真）时返回 true。
     *
     * <p>原生详情入口用它决定「要不要跑 pages 那一页」，判据全部来自规则事实，不看站名：
     * 只有当条目自己没带详情规则（{@code detailRule} 为空）、地址是 {@code hiker://page/<path>}、
     * 且该页规则里确有「把取流地址交回播放器」的写法时才成立；判不出来仍按原来的退化路径走。
     */
    private boolean isPagesDetailEntry(String url, String detailRule) {
        if (!TextUtils.isEmpty(detailRule)) return false;
        if (url == null || !url.startsWith("hiker://page/")) return false;
        return isDetailPageItem(url, pageRulesOf(rule()));
    }

    /**
     * 这条 {@code hiker://page/<path>?…} 打开的是不是「详情页」。
     *
     * <p>{@link com.fongmi.hiker.engine.HikerEngine#isDirUrl} 把 {@code hiker://page/} 一律当目录，
     * 那是按「点开是下一层列表」的常见写法定的。但海阔的 page 只是「打开规则里的这一页」，
     * 页面是详情还是列表由页规则自己决定 —— 青花瓷影视 的每张海报地址是
     * {@code hiker://page/erji?rule=青花瓷影视&vid=149063#…}，而 pages 表里的 erji 页是**详情页**
     * （详情头 + 选集 + 播放解析 + 相关推荐）。按目录处理时点海报会去跑这一页再把它渲染成一层列表，
     * 页面上就是「点海报只是刷新列表、列表变来变去」（日志实证：dirContent 跑出的是该页的 12 条相关推荐）。
     *
     * <p>判据只用规则事实：该页规则里有没有「点了这一条就直接交回取流地址」的写法 ——
     * 选集项的 {@code hiker://empty$}（本体点一条就执行脚本）、直链标记 {@code isVideo=true}。
     *
     * <p><b>不能用「页面里出现播放数据包 {@code {urls:…}}」来判详情页</b>：列表页的影片卡片
     * 恰恰就是这种写法。玉米资源 的 {@code liebiao1} 页是**列表页**（
     * {@code url:{urls:us}} 是每张封面的取流地址），旧判据因为它含 {@code urls:} 把 43 条
     * 分类目录（{@code hiker://page/liebiao1} + {@code extra.url}）全判成详情，
     * 于是二级目录被当影片点开、报「播放地址加载失败」（debug12292227 日志里
     * 「条目地址指向详情页（pages[liebiao1] 自带取流解析）」×43 就是这条误判）。
     * 判不出来的照旧按目录走，不猜。
     */
    public static boolean isDetailPageItem(String url, java.util.Map<String, String> pageRules) {
        if (pageRules == null || pageRules.isEmpty() || TextUtils.isEmpty(url)) return false;
        if (!url.startsWith("hiker://page/")) return false;
        String rest = url.substring("hiker://page/".length());
        int cut = rest.length();
        for (int i = 0; i < rest.length(); i++) {
            char c = rest.charAt(i);
            if (c == '?' || c == '#' || c == '@') {
                cut = i;
                break;
            }
        }
        String path = rest.substring(0, cut);
        if (TextUtils.isEmpty(path)) return false;
        String pageRule = pageRules.get(path);
        if (TextUtils.isEmpty(pageRule)) return false;
        boolean detail = pageRule.contains("hiker://empty$") || pageRule.contains("isVideo=true");
        if (detail) {
            SpiderDebug.log(TAG, "条目地址指向详情页（pages[%s] 自带取流解析），按详情交付 url=%s",
                    path, briefUrl(url));
        }
        return detail;
    }

    /** 本规则 pages 表：path → 该页规则体。解析失败返回空表（判定退化为原来的目录语义）。 */
    public static java.util.Map<String, String> pageRulesOf(ArticleListRule rule) {
        java.util.Map<String, String> out = new java.util.HashMap<>();
        if (rule == null) return out;
        String pages = rule.getPages();
        if (TextUtils.isEmpty(pages)) return out;
        try {
            JSONArray array = new JSONArray(pages);
            for (int i = 0; i < array.length(); i++) {
                JSONObject one = array.optJSONObject(i);
                if (one == null) continue;
                String path = one.optString("path");
                if (!TextUtils.isEmpty(path)) out.put(path, one.optString("rule"));
            }
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "pages 表解析失败，按目录语义处理 err=%s", e.toString());
        }
        return out;
    }

    /**
     * 纯点击卡：没有页面地址、点一下只是刷新页面。
     *
     * <p>河豚 首页的「热门电影 / 热门剧集 / 热门动漫」这类快捷入口就是它：地址只有宿主标记，
     * 脚本是 {@code putMyVar('jj_cls46','movie') + refreshPage()}，等于「点击分类栏切到该分类」。
     * 判据必须两条同时满足：① 剥完没有页面地址；② 脚本里有 {@code refreshPage}——
     * 播放解析脚本不会刷新页面，所以真正的条目不会被这条规则吃掉。
     */
    private boolean isClickOnlyCard(String url) {
        if (TextUtils.isEmpty(url) || url.indexOf("@lazyRule=") < 0) return false;
        if (!TextUtils.isEmpty(clickCardPage(url))) return false;
        return url.contains("refreshPage");
    }

    /**
     * 页面型 / 功能型条目 → 宿主「动作卡」JSON（vod_tag=action）。
     *
     * <p>海阔手册「页面单独窗口显示」一节：条目 {@code url} 用 {@code x5://http://…} 表示用内置浏览器
     * 打开这个页面，通常与 {@code extra:{newWindow:true, windowId:…}} 搭配；{@code func://background}
     * 表示把这个窗口收进后台。宿主没有多窗口模型（点击就是同一窗口下潜/打开），所以：
     * <ul>
     *   <li>{@code x5://} → browser 动作卡，用宿主内置 WebView 打开，等价于“在窗口里看这个网页”；</li>
     *   <li>其余 {@code func://…}（含 background）→ 交给 {@link #action(String)} 回一条提示，
     *       不静默变成死条目。</li>
     * </ul>
     * {@code newWindow / windowId} 记日志：同一 windowId 再点会重新打开一层，这是单窗口的必然差别。
     */
    private String actionCardOf(ArticleListRule rule, String title, String url, String extra) throws Exception {
        return actionCardOf(rule, title, url, extra, "");
    }

    /**
     * 同 {@link #actionCardOf(ArticleListRule, String, String, String)}，再带上条目的 col_type。
     *
     * <p>{@code x5_webview_single} 这类「整页网页块」在海阔里是把这个网页嵌进列表页显示，
     * 地址本身是普通 http 页面、没有 {@code x5://} 前缀，旧的判据只认前缀，于是它被当成一张
     * 「点了进详情」的片子卡：详情页抓一个落地页、没有条目，点开就是「无法解析」
     * （藏书阁「全网热搜」的原生列表就是这样）。网页块的语义是「打开这个网页」，
     * 这里就按宿主内置 WebView 的 browser 动作卡交付。
     */
    private String actionCardOf(ArticleListRule rule, String title, String url, String extra, String col) throws Exception {
        if (TextUtils.isEmpty(url)) return null;
        logWindowExtra(title, url, extra);
        String colType = col == null ? "" : col.trim();
        if (colType.startsWith("x5_webview") && (url.startsWith("http://") || url.startsWith("https://"))) {
            JSONObject card = new JSONObject();
            card.put("title", title);
            card.put("type", "browser");
            card.put("url", url);
            String ua = rule == null ? "" : com.fongmi.hiker.constants.UAEnum.getByCode(rule.getUa()).getContent();
            if (!TextUtils.isEmpty(ua)) {
                org.json.JSONObject header = new org.json.JSONObject();
                header.put("User-Agent", ua);
                card.put("header", header);
            }
            SpiderDebug.log(TAG, "x5 block 网页块按浏览器打开 col=%s title=%s url=%s", colType, title, url);
            return card.toString();
        }
        if (url.startsWith(HikerEngine.X5_PREFIX)) {
            String target = url.substring(HikerEngine.X5_PREFIX.length()).trim();
            JSONObject card = new JSONObject();
            card.put("title", title);
            if (target.startsWith("http://") || target.startsWith("https://")) {
                card.put("type", "browser");
                card.put("url", target);
                // 规则自带 ua 时一并对齐：海阔打开这类页面用的就是规则 UA，浏览器默认 UA 常被挡。
                String ua = rule == null ? "" : com.fongmi.hiker.constants.UAEnum.getByCode(rule.getUa()).getContent();
                if (!TextUtils.isEmpty(ua)) {
                    org.json.JSONObject header = new org.json.JSONObject();
                    header.put("User-Agent", ua);
                    card.put("header", header);
                }
                SpiderDebug.log(TAG, "x5 page title=%s url=%s", title, target);
            } else {
                card.put("type", "hiker-func");
                card.put("func", "x5");
                card.put("url", target);
                SpiderDebug.log(TAG, "x5 unsupported title=%s url=%s", title, target);
            }
            return card.toString();
        }
        // 手册里的动作型条目：点一下就要有反应，不能当播放项。
        // x5WebView:// 是 $().x5Rule() 生成的「在网页里执行这段 js」，需要网页上下文，先按动作卡记下来。
        String[] actionPrefixes = {"toast://", "copy://", "share://", "func://", "refreshPage", "refreshX5WebView", "x5WebView://", "javascript:"};
        for (String prefix : actionPrefixes) {
            if (!url.startsWith(prefix)) continue;
            JSONObject card = new JSONObject();
            card.put("title", title);
            card.put("type", "hiker-action");
            card.put("url", url);
            SpiderDebug.log(TAG, "action entry title=%s url=%s", title, url);
            return card.toString();
        }
        return null;
    }

    /** extra 里的多窗口字段：宿主是单窗口，明确记一笔，出问题时能一眼看到是这类条目。 */
    private void logWindowExtra(String title, String url, String extra) {
        if (TextUtils.isEmpty(extra) || extra.indexOf("window") < 0) return;
        try {
            JSONObject json = new JSONObject(extra);
            boolean newWindow = json.optBoolean("newWindow", false);
            String windowId = json.optString("windowId", "");
            if (!newWindow && TextUtils.isEmpty(windowId)) return;
            SpiderDebug.log(TAG, "newWindow ignored title=%s windowId=%s url=%s", title, windowId, url);
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "extra 解析失败 title=%s extra=%s", title, extra);
        }
    }

    /**
     * 动作卡回调（宿主 ActionCardHelper → {@code spider.action(json)}）。
     * 只处理自己的 {@code hiker-func} 卡：这些是海阔里“操作窗口”的动作，宿主没有多窗口，
     * 明确回一条提示，绝不装作执行成功。
     */
    @Override
    public String action(String action) throws Exception {
        if (TextUtils.isEmpty(action) || !action.trim().startsWith("{")) return null;
        JSONObject card;
        try {
            card = new JSONObject(action);
        } catch (Throwable e) {
            return null;
        }
        String type = card.optString("type");
        String title = card.optString("title");
        String url = card.optString("url");
        JSONObject resp = new JSONObject();
        if ("hiker-action".equals(type)) {
            // toast:// / copy:// / share:// / refreshPage / javascript: 这些交给宿主的动作分发
            boolean handled = com.fongmi.hiker.service.parser.JSEngine.getInstance().runAction(url);
            SpiderDebug.log(TAG, "action title=%s url=%s handled=%s", title, url, String.valueOf(handled));
            resp.put("msg", handled ? "" : "这个动作还没有对应的宿主实现：" + url);
            return handled ? null : resp.toString();
        }
        if (!"hiker-func".equals(type)) return null;
        String func = card.optString("func");
        String msg;
        if ("background".equalsIgnoreCase(func)) {
            msg = "已忽略：宿主为单窗口模式，func://background（页面收到后台）无对应行为";
        } else if ("x5".equalsIgnoreCase(func)) {
            msg = "这个按钮指向的地址不是网页，暂不支持打开：" + url;
        } else {
            msg = "宿主暂不支持的动作：" + func;
        }
        SpiderDebug.log(TAG, "action func=%s title=%s url=%s", func, title, url);
        resp.put("msg", msg);
        return resp.toString();
    }


    /**
     * 目录条目被点开（webhtv 的 openFolder 会把条目 id 当 typeId 再调一次 categoryContent）。
     * 这里按 hiker 的两条路径还原出「下一层」的规则，然后照常跑一次列表：
     * ① {@code hiker://page/xx} → PageParser.getNextPage；② 带 {@code @rule=} 的 → clickItem 的拆分逻辑。
     */
    /**
     * 目录页筛选条上的选择 → 这一页该按哪个规则/状态取。
     *
     * <p>目录页的筛选组来自本页自己的子类行，选项值就是那一项条目的地址，海阔里点它有两种语义：
     * <ul>
     *   <li>{@code @lazyRule=}：脚本写自己的变量后 {@code refreshPage}，页面按新状态重算，
     *       地址还是同一页 —— 直接执行脚本、原样跑这一页；</li>
     *   <li>{@code @rule=}：脚本返回「点这一下要去的那一页」（听书的分类/热门/评书就是
     *       {@code hiker://empty#page=fypage#} 这种由规则自己渲染的空页）—— 按它重建一条规则，
     *       这一页的内容改由它取。</li>
     * </ul>
     * 以前目录页根本不读 extend（{@code categoryContent} 的 DIR 分支直接把 extend 丢了），
     * 筛选条即使挂出来，点了也只是把同一页再取一遍，看着像没反应。
     */
    /**
     * 宿主筛选条上「本页 chip」选项的执行 —— 分类/筛选这条链路**只有这一份实现**。
     *
     * <p>海阔里点一下 chip 只有两种语义，都落在这里：
     * <ul>
     *   <li>{@code @lazyRule}：写本页状态（putMyVar）再 refreshPage，重算同一页；</li>
     *   <li>{@code @rule}：脚本自己渲染出一页（聚合听书的 分类/热门/评书/榜单/我的 就是
     *       {@code hiker://empty#page=fypage#@rule=js:…}）。</li>
     * </ul>
     * 两趟顺序固定：先本页状态、后换页。反过来先换页时，被换出来的那一页会拿旧页的 state
     * 再叠一次点击，容易自相矛盾。
     *
     * <p>此前这套两趟逻辑在三处各写了一份（目录页 {@code applyDirFilter}、动态分类页
     * {@code dynContent}），普通分类页和首页根本没有——于是「筛选条上有选项，点了一点反应都没有」：
     * 选项挂上了，执行这一步缺了两条腿。这里收成一份，四个入口（首页/普通分类页/目录页/动态分类页）
     * 都调它，谁都不会再漏。
     *
     * @param rule  当前这一页的规则（本页 chip 相对它执行）
     * @param base  换页 chip 相对哪份规则渲染（目录页传它上一层的规则，其余传 rule 自己）
     * @param params 目录页带下来的参数串，其余传空串
     * @return 执行完这些 chip 之后该用哪份规则取页面
     */
    private ArticleListRule applyDynChips(ArticleListRule rule, ArticleListRule base,
                                          HashMap<String, String> extend, String params) {
        return applyDynChips(rule, base, extend, params, true);
    }

    /**
     * 执行 chip，翻页时按 {@code replayClick} 区分两类。
     *
     * <p>翻页（第 2 页起）只重放 {@code @rule} 那一类：它由 {@code ruleFromItem} 纯解析出「选中的那份页面」，
     * 不产生副作用；不重放它会退回到没被换过的原页地址，翻出来的就不是同一份列表了——分类页、目录页、
     * 动态分类页以前都缺这一下，表现为「选了子类，第二页回到默认列表」。
     * {@code @lazyRule} 那一类是「写变量后重算本页」，脚本头常是 clearMyVar，重放会把状态与页码打回第一页，
     * 所以只允许在第 1 页执行（与 {@link #dynContent} 的既有做法一致）。
     */
    private ArticleListRule applyDynChips(ArticleListRule rule, ArticleListRule base,
                                          HashMap<String, String> extend, String params, boolean replayClick) {
        return applyDynChips(rule, base, extend, params, replayClick, true);
    }

    /**
     * @param allowPageChips 换页型筛选（{@code @rule}）要不要重放。点海报推出来的目录层必须传 false：
     *                       那一层的页址是「这张海报自己的脚本」，把换页 chip 重放上去会把用户点的目标页
     *                       整个替换掉（日志实证：点歌单海报，结果取的是 chip 的页 hiker://empty#noHistory#，
     *                       回来的还是那一排子类 + 歌单墙，于是「点海报进不去详情、顶部又冒出一排标签」）。
     *                       海阔本体点海报就是新开一页，变量状态留在引擎里由页面脚本自己读，不重放 chip。
     */
    private ArticleListRule applyDynChips(ArticleListRule rule, ArticleListRule base,
                                          HashMap<String, String> extend, String params, boolean replayClick,
                                          boolean allowPageChips) {
        if (rule == null || extend == null || extend.isEmpty()) return rule;
        java.util.Map<String, String> lazy = new java.util.LinkedHashMap<>();
        java.util.Map<String, String> pages = new java.util.LinkedHashMap<>();
        for (java.util.Map.Entry<String, String> entry : extend.entrySet()) {
            String key = entry.getKey();
            if (key == null || !key.startsWith(FILTER_KEY)) continue;
            String chip = entry.getValue() == null ? "" : entry.getValue().trim();
            if (TextUtils.isEmpty(chip)) continue;
            if (chip.contains("@lazyRule=")) lazy.put(key, chip);
            else if (chip.contains("@rule=")) pages.put(key, chip);
            // 既不是本页 chip 也不是换页脚本（TVBox 味的 json:{type,value} 那种）：
            // 它们本来就到不了页面，这里只留一条证据，不硬塞。
            else SpiderDebug.log(TAG, "filter key=%s 没有可执行的脚本，未执行 chip=%s", key, briefUrl(chip));
        }
        // 同一页上多次点筛选时，只重放「这次真改了值」的那一个维度。
        //
        // 规则里每个维度写的是**整条路径**（点「类型=古装」= putMyVar('sd_path','/show/juji---古装…')，
        // 点「地区=香港」= putMyVar('sd_path','/show/juji-中国香港--古装…')）。宿主 extends 里这些维度
        // 是一直累积的，全量重放的话后一个会把前一个的路径覆盖掉 —— 日志实证：地区从韩国改成中国香港、
        // 两次回来的列表完全一样（都还是那 80 条），也就是「筛选无效」。海阔本体只执行玩家刚点的那一项，
        // 其余维度由页面自己按新路径重画，这里按同一语义办。
        if (replayClick && !lazy.isEmpty()) {
            String memKey = siteId + "|" + (rule.getUrl() == null ? "" : rule.getUrl()) + "|" + (params == null ? "" : params);
            java.util.Map<String, String> prev = LAST_DYN_CHIPS.get(memKey);
            java.util.Map<String, String> snap = new java.util.LinkedHashMap<>(lazy);
            LAST_DYN_CHIPS.put(memKey, snap);
            if (prev != null) {
                java.util.Map<String, String> keep = new java.util.LinkedHashMap<>();
                for (java.util.Map.Entry<String, String> entry : lazy.entrySet()) {
                    if (!entry.getValue().equals(prev.get(entry.getKey()))) keep.put(entry.getKey(), entry.getValue());
                }
                if (keep.size() < lazy.size() || lazy.size() == 1) {
                    SpiderDebug.log(TAG, "filter 只重放本次改动的维度 %d/%d %s", keep.size(), lazy.size(), keep.keySet());
                }
                lazy = keep;
            }
        }
        // 本层自己的 chip 登记按「进来的这一层」取，不能在循环里改用 out.getUrl()：
        // 重放第一个换页 chip 后 out 已经变成别的页，第二个维度再按新页址查就查不到、会被误挡。
        String layerChipKeyOfThisLayer = layerChipKey(siteId, rule.getUrl());
        ArticleListRule out = rule;
        for (java.util.Map.Entry<String, String> entry : lazy.entrySet()) {
            if (!replayClick) {
                // 翻页：本页重算的那一类只在第 1 页执行过，状态留在引擎里，这里不能再点一次。
                SpiderDebug.log(TAG, "filter key=%s 翻页不重放本页 chip value=%s", entry.getKey(), briefUrl(entry.getValue()));
                continue;
            }
            if (isSwitcherUrl(entry.getValue())) {
                // 切换器的语义是「取反」：同一个值跟着筛选长期重放，平台就会每次刷新翻一次。
                // 所以它在同一次进站里只执行一次，后面照旧用引擎里留下的状态取页面。
                String once = siteId + "|" + entry.getKey() + "|" + entry.getValue();
                if (!SWITCH_ONCE.add(once)) {
                    SpiderDebug.log(TAG, "filter key=%s 站点切换器已执行过，本次不重放（否则每次刷新都翻一次）", entry.getKey());
                    continue;
                }
            }
            clickRule(entry.getValue(), out);
            // 传进来的到底是哪一项：只打组名看不出「点年份=2025 却按全部去取」这种错位，
            // 宿主筛这一条链路上唯一能自证的就是这份脚本载荷。
            SpiderDebug.log(TAG, "filter key=%s value=%s（本页重算）", entry.getKey(), briefUrl(entry.getValue()));
        }
        for (java.util.Map.Entry<String, String> entry : pages.entrySet()) {
            if (!allowPageChips) {
                // 目录层只重放「属于这一层」的换页 chip：这一层交付筛选组时把那一排子类项登记在
                // LAYER_OWN_CHIPS 里，只有登记过的一项才换这一页（正是筛选该有的作用）。
                // 没登记的一律不碰 —— 那是上一层漏进来的 chip，重放会把用户点海报要去的
                // 那一页整个替换成上一层的样子（点歌单海报 → 回来还是那排子类 + 歌单墙，进不去详情）。
                String chip = entry.getValue() == null ? "" : entry.getValue().trim();
                java.util.Set<String> own = LAYER_OWN_CHIPS.get(layerChipKeyOfThisLayer);
                if (own == null || !own.contains(chip)) {
                    SpiderDebug.log(TAG, "filter key=%s 跳过换页 chip（不属于本层，会替换掉点进来的这一页）chip=%s page=%s",
                            entry.getKey(), chipBaseOf(chip), chipBaseOf(rule.getUrl() == null ? "" : rule.getUrl().trim()));
                    continue;
                }
            }
            ArticleListRule sub = com.fongmi.hiker.engine.HikerEngine.ruleFromItem(base == null ? out : base, entry.getValue(), params == null ? "" : params);
            if (sub == null) {
                SpiderDebug.log(TAG, "filter key=%s 认不出 @rule 脚本，按本页重算 chip=%s", entry.getKey(), briefUrl(entry.getValue()));
                continue;
            }
            out = sub;
            SpiderDebug.log(TAG, "filter key=%s 换到脚本渲染的那一页 page=%s", entry.getKey(), briefUrl(sub.getUrl()));
        }
        return out;
    }

    /** 各页「上一次执行过的筛选维度」，用来只重放本次改动的那个维度（同页 key=站点|页址|参数）。 */
    private static final java.util.Map<String, java.util.Map<String, String>> LAST_DYN_CHIPS = new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * 各层「自己那一排子类 chip」的值集合，按站点 + 页址登记。
     *
     * <p>换页型 chip（{@code @rule}）重放时唯一要回答的问题是「这一项是不是这一层的子类项」：
     * 是，就换这一页（正是筛选该有的作用）；不是，就是上一层的 chip 漏进来，重放会把用户点进来的目标页
     * 整个替换掉。判据不能用「chip 页址与本页同基」——听书/音乐的换页 chip 页址是
     * {@code hiker://empty#page=fypage#}，与本页 {@code hiker://page/e4_home} 不同基，
     * 那样会把本层自己的筛选也一并挡掉（日志实证：聚合听书点分类筛选，每次回来的还是同样的 16 条）。
     * 唯一可信依据是「这一项当初就是从本层这一排子类行里收出来的」，所以在交付筛选组时登记。
     */
    private static final java.util.Map<String, java.util.Set<String>> LAYER_OWN_CHIPS = new java.util.concurrent.ConcurrentHashMap<>();

    private static String layerChipKey(String site, String pageUrl) {
        return (site == null ? "" : site) + "|" + (pageUrl == null ? "" : pageUrl.trim());
    }

    /** 把这一层交给宿主的筛选组里的所有选项值登记为「本层自己的 chip」。 */
    private static void registerLayerChips(String key, JSONArray groups) {
        if (key == null || groups == null || groups.length() == 0) return;
        java.util.Set<String> own = java.util.Collections.newSetFromMap(new java.util.concurrent.ConcurrentHashMap<String, Boolean>());
        for (int i = 0; i < groups.length(); i++) {
            JSONObject group = groups.optJSONObject(i);
            if (group == null) continue;
            JSONArray values = group.optJSONArray("value");
            if (values == null) continue;
            for (int j = 0; j < values.length(); j++) {
                JSONObject value = values.optJSONObject(j);
                String v = value == null ? "" : value.optString("v");
                if (!TextUtils.isEmpty(v)) own.add(v.trim());
            }
        }
        if (own.isEmpty()) return;
        LAYER_OWN_CHIPS.put(key, own);
    }

    /** 目录页的筛选执行：本页 chip 相对目录页那一层规则，换页 chip 相对它上一层规则。 */
    private ArticleListRule applyDirFilter(ArticleListRule parent, ArticleListRule next,
                                           HashMap<String, String> extend, String params, boolean replayClick) {
        if (extend == null || extend.isEmpty()) return next;
        return applyDynChips(next, parent, extend, params, replayClick, false);
    }

    /**
     * 这一层是不是「就一张网页」：只有一个 {@code x5_webview_single} 且地址是 http(s)。
     *
     * <p>判据收得很紧（只有一条、类型是网页块、地址是网页）：正文页、海报墙、chip 行都不算，
     * 免得把正常目录层也弹进浏览器。藏书阁的 全网热搜 正是这个形态。
     */
    private static String singleWebBlockUrl(List<ArticleList> items) {
        if (items == null || items.size() != 1) return "";
        ArticleList only = items.get(0);
        if (only == null) return "";
        String type = only.getType() == null ? "" : only.getType().trim();
        String url = only.getUrl() == null ? "" : only.getUrl().trim();
        if (!type.startsWith("x5_webview")) return "";
        if (!url.startsWith("http://") && !url.startsWith("https://")) return "";
        return url;
    }

    /**
     * 条目点击脚本是不是「一段网页动作」：规则把正文 HTML 用 {@code document.write} 写进网页
     * （网易新闻、每日一文这类资讯/正文规则），产出的必然是 {@code javascript:…}，不是播放地址。
     *
     * <p>只看脚本原文，不执行：正常播放条目的解析脚本（YTB视频、胖大AV）里没有这两个特征，
     * 这样就不会为了判类型白跑一遍脚本（那会多一次网络请求）。
     */
    private static boolean isWebClickScript(String script) {
        if (TextUtils.isEmpty(script)) return false;
        return script.contains("document.write") || script.contains("javascript:");
    }

    /**
     * 用条目自带的解析脚本（目录层 payload 的 {@code r}）现建一层规则：地址就是条目地址，
     * 父规则的 type / ua / preRule / pages 一律继承（阅读通道靠 type 判，丢了就把正文页当目录过滤）。
     *
     * <p>只在 {@code HikerEngine.ruleFromDetail} 建不出来时用：那条路要求父规则自己有
     * {@code detail_find_rule}，而合集类规则（藏书阁）把每一层的解析脚本放在条目上，
     * 主规则是没有兜底脚本的。
     */
    private static ArticleListRule layerRuleOf(ArticleListRule parent, String url, String params, String findRule) {
        if (TextUtils.isEmpty(url) || TextUtils.isEmpty(findRule)) return null;
        ArticleListRule rule = new ArticleListRule();
        rule.setUrl(url);
        rule.setFind_rule(findRule);
        if (parent != null) {
            rule.setType(parent.getType());
            rule.setUa(parent.getUa());
            rule.setGroup(parent.getGroup());
            rule.setPreRule(parent.getPreRule());
            rule.setTitle(parent.getTitle());
            rule.setLast_chapter_rule(parent.getLast_chapter_rule());
            rule.setPages(parent.getPages());
            rule.setCol_type(parent.getCol_type());
        }
        if (!TextUtils.isEmpty(params)) rule.setParams(params);
        return rule;
    }

    private String dirContent(ArticleListRule parent, String payload, int page, HashMap<String, String> extend) throws Exception {
        JSONObject data = decode(payload);
        if (data == null) return "";
        String url = data.optString("u");
        String params = data.optString("p");
        long start = System.currentTimeMillis();
        String detailRule = data.optString("r");
        String detailCol = data.optString("c");
        if (TextUtils.isEmpty(detailRule) && parent != null && !TextUtils.isEmpty(parent.getDetail_find_rule())
                && !url.startsWith("hiker://") && isGridColType(parent.getDetail_col_type())) {
            // 分类条目自己没带解析脚本时，用站点规则的 detail_find_rule：这类站点（YTB视频）
            // 的「详情页」其实是影片列表，规则把解析脚本写在 detail_find_rule 里。
            detailRule = parent.getDetail_find_rule();
            if (TextUtils.isEmpty(detailCol)) detailCol = parent.getDetail_col_type();
        }
        ArticleListRule next = null;
        if (!TextUtils.isEmpty(detailRule)) {
            // 直播盒子这类：本条就是 detail_find_rule 那一层
            next = com.fongmi.hiker.engine.HikerEngine.ruleFromDetail(parent, url, params);
            if (next != null) next.setFind_rule(detailRule);
            if (!TextUtils.isEmpty(detailCol)) next.setCol_type(detailCol);
        }
        if (next == null) next = com.fongmi.hiker.engine.HikerEngine.nextPage(parent, url, params);
        if (next == null) next = com.fongmi.hiker.engine.HikerEngine.ruleFromItem(parent, url, params);
        if (next == null && !TextUtils.isEmpty(detailRule)) {
            // 条目自带解析脚本（r 字段），但父规则自己没有 detail_find_rule —— 例如藏书阁这类合集：
            // 栏目/期刊卡片把「这一层怎么解析」写在自己的 r 里，父规则（合集主规则）没有兜底脚本。
            // ruleFromDetail 一上来就要求 parent.getDetail_find_rule() 非空，于是 next 只能是 null，
            // 明明带着可用的脚本却判「没有这一页」（日志 dirContent no-page，脚本一次都没跑）。
            // 按脚本自己建一层：地址就是条目地址，规则就是 r 那一段。
            next = layerRuleOf(parent, url, params, detailRule);
            if (next != null) {
                if (!TextUtils.isEmpty(detailCol)) next.setCol_type(detailCol);
                SpiderDebug.log(TAG, "dirContent 用条目自带解析脚本自建一层 url=%s ruleLen=%d", briefUrl(url), detailRule.length());
            }
        }
        if (next == null) {
            SpiderDebug.log(TAG, "dirContent no-page url=%s", url);
            return "";
        }
        // 新开一层列表＝本体新开一个窗口：页面变量（putVar/getVar）从空开始。
        // 必须在「重放筛选/栏目点击」之前清：栏目的展开/收起就是 putVar + refreshPage，
        // 清在它后面会把刚写进去的状态一并抹掉。翻页（page>1）是同一页，一律不清。
        if (page <= 1) {
            com.fongmi.hiker.engine.HikerEngine.resetPageVars();
            SpiderDebug.log(TAG, "dirContent 新开一层：清页面变量 url=%s", url);
        }
        // 「本页可展开栏目」那一类卡片（{@link #expandDirId}）：先把这一下点击按本体语义执行掉，
        // 再照原样重算这一页 —— 脚本里是 putVar('item', …) + refreshPage(false)，
        // 重算出来的页面就会把这一节的条目一起 push 出来。
        String expandClick = data.optString("x");
        if (!TextUtils.isEmpty(expandClick)) {
            if (page > 1) {
                SpiderDebug.log(TAG, "dirContent 栏目已展开，翻页不再重放点击 page=%d", page);
            } else {
                // 和 dynContent 同一口径：栏目的脚本会把 MY_RULE 改写成子站那条，
                // 本页发一份副本，别让改写落到站点共享的规则对象上。
                next = pageScopedCopy(next);
                SpiderDebug.log(TAG, "dirContent 重放栏目点击 name=%s click=%s", data.optString("n"), briefUrl(expandClick));
                clickRule(expandClick, next);
            }
        }
        // 宿主带着筛选条上的选择回到这一页时，先按海阔语义把这一下「点」执行掉：
        // @lazyRule 的 chip 是写变量后重算本页，@rule 的 chip 是开一层由它自己渲染的新页
        // （听书的 分类/热门/评书/榜单/我的 就是后者）。
        // 第 2 页起只重放 @rule：翻页要接着选中那份页面往下取，退回原目录项地址就成了另一份列表；
        // @lazyRule 的不重放（脚本头常把状态重置成首页）。
        ArticleListRule filtered = applyDirFilter(parent, next, extend, params, page <= 1);
        if (filtered != null) next = filtered;
        // 「有没有下一页」要按换过之后的最终地址判：@rule chip 那份页面通常带 fypage，
        // 原目录项地址未必带，先按旧地址判会把选中项之后的翻页直接挡死。
        // 对齐 hiker onLoadMore：最终地址里没有 fypage 就没有下一页（期刊目录这类页面服务端只有一页）。
        if (page > 1 && !canPage(next.getUrl())) {
            SpiderDebug.log(TAG, "dirContent 最终地址里没有 fypage，没有下一页 url=%s page=%d", url, page);
            return "";
        }
        // hiker 的 FilmListActivity 是先出第一页、往下滚再取下一页：这里把宿主要的那一页
        // 用 fypage 替换进地址，页码与 MY_PAGE 一起带下去，翻页语义与首页/分类一致。
        next.setPage(page);
        if (!TextUtils.isEmpty(next.getParams())) PAGE_PARAMS_CACHE.put(siteId, next.getParams());
        String pageUrl = next.getUrl() == null ? "" : next.getUrl().replace("fypage", String.valueOf(page));
        SpiderDebug.log(TAG, "dirContent enter id=%s path=%s ruleLen=%d paramsLen=%d pageUrl=%s", siteId,
                detailRule.isEmpty() ? (url.startsWith("hiker://page/") ? url : "item-rule") : "detail",
                next.getFind_rule() == null ? 0 : next.getFind_rule().length(),
                params == null ? 0 : params.length(), pageUrl);
        List<ArticleList> items = fetchPage(next, pageUrl);
        // 「进二级目录前先看这一层到底是不是网页」：全网热搜 这类条目点开只出一张
        // x5_webview_single 网页块（规则 find_rule 里就是一条网页），海阔本体是把网页
        // 嵌在这一层显示的。宿主没有内嵌网页块，以前就落成一张「网址卡片」，
        // 用户还要再点一次才进网页。这里按用户的规矩直接交给内置浏览器，
        // 不再为一张网页多盖一层空目录。
        String webOnly = singleWebBlockUrl(items);
        if (!TextUtils.isEmpty(webOnly)) {
            SpiderDebug.log(TAG, "dirContent 这一层就是一张网页，直接开内置浏览器 url=%s", briefUrl(webOnly));
            com.fongmi.android.tv.plugin.hiker.HikerUi.openWebPage(webOnly, data.optString("n"));
            return "";
        }
        // 阅读类：这一页本身就是正文（期刊的「章节页」就是这样），没必要再当一层列表——
        // 直接返回一条可点的阅读条目，点开由详情给「阅读」线路、播放时取正文。
        String article = isReadRule(next) ? articleText(items) : "";
        // 同上：type 不等于 read 时按结构再认一次（轻合集子规则经 frameLoad 派生出来的正文页）。
        if (TextUtils.isEmpty(article)) article = articleBodyOf(items, bodyMinChars(next));
        JSONArray list;
        JSONObject dirFilters = new JSONObject();
        // 这一层的子类标签（{tid:[{type_id,type_name}]}）：只有推出来的目录层才有，
        // 首页/分类页不下发 —— 第一页的组全部进原生筛选。
        JSONObject subdirs = new JSONObject();
        if (!TextUtils.isEmpty(article)) {
            String title = articleTitle(items);
            if (TextUtils.isEmpty(title)) title = data.optString("n");
            if (TextUtils.isEmpty(title)) title = "正文";
            JSONObject vod = new JSONObject();
            vod.put("vod_id", textIdOf(title, url, params, data.optString("pic")));
            vod.put("vod_name", title);
            vod.put("vod_pic", cleanPicUrl(data.optString("pic")));
            vod.put("vod_remarks", "");
            list = new JSONArray();
            list.put(vod);
            SpiderDebug.log(TAG, "dirContent 正文页 url=%s title=%s len=%d", url, title, article.length());
        } else {
            // 阅读类（小说/期刊）的目录层只留「章节行」：封面卡（点我查看往期期刊）、
            // 「目录」这种排版标题、分区标题都不是章节，混进来就是一张张点不开的假条目。
            List<ArticleList> usable = isReadRule(next) ? readDirItems(items) : items;
            // 只在第 1 页判形态：详情形态的页没有下一页，若第 2 页也回一张卡，
            // 宿主会把那张卡当「这一页的第 2 条」追加到同一个列表里。
            String asDetail = isReadRule(next) || page > 1 ? "" : detailShapeOf(next, usable, pageUrl, data);
            if (!TextUtils.isEmpty(asDetail)) return asDetail;
            // 这一页自己的子类图标行（分类/热门/评书/榜单/我的）做成「分类」筛选组，
            // 随本页响应一起交给宿主（TypeFragment 会把它挂成筛选条），同时记进缓存供首页再装配一次；
            // 做成筛选后就不能再当海报排进列表，否则就是几张没有封面、点了没反应的空卡。
            // 本页子类/榜档那一行：在「点开之后的目录层」按顶部 chip 标签交付（点一项再推一层，
            // 层层嵌套、逐层返回）；它不再同时进「分类」筛选组 —— 同一条行既当标签又当筛选项，
            // 用户点哪边都别扭。first page（首页/分类页）由 chipFilterGroups 收进原生筛选。
            // 目录层的这一排 chip 允许「只有一排同键 chip 且本页没有 ⇄」的兜底：
            // 那一层没有站点组出口，不收就整页空白（故事会点开一期只剩栏目 chip 就是这样）。
            JSONArray subDirs = isReadRule(next) || page > 1 ? new JSONArray() : subDirsOf(items, true);
            // 这一层能出的筛选组（宿主在同一页上算的那一套）已经把这条行收进去了 ——
            // 典型：音乐/听书的 18 个「抖音/经典/情歌…」既是站点组的一部分，又被当成顶部标签，
            // 用户点标签只是把同一页再推一层，等于没反应。这种情况只留筛选，不挂标签。
            JSONArray layerGroups = isReadRule(next) || page > 1 ? new JSONArray() : chipFilterGroups(items, null);
            if (subDirs.length() > 0 && rowAlreadyFiltered(layerGroups, subDirs)) {
                SpiderDebug.log(TAG, "dirContent 子类行已在筛选组里可切换，不重复挂顶部标签 url=%s 项=%d 组=%d",
                        url, subDirs.length(), layerGroups.length());
                subDirs = new JSONArray();
            }
            // 这一层排完只剩 0 张海报（典型：点错了进到一张只有 chip 的页），顶部标签就是唯一出口：
            // 那样用户必须先点标签才能看到内容，等于把「点海报」变成了「先点标签」。
            // 这种层不出标签，把这一排 chip 交回筛选条，用户直接用漏斗换值。
            List<ArticleList> contentList = isReadRule(next) ? usable : contents(usable);
            // 「本页参数」取进这一层时那一份（8943 行落的 PAGE_PARAMS_CACHE）：payload 里的 p
            // 可能已经是空 {} —— 本页脚本会把 MY_RULE.params 换成子站的空对象并被回写进来。
            // 可展开栏目的卡片要靠它把 MY_PARAMS 原样带回去重算本页，丢了就只剩
            // {RULE, isIndex, pageTitle} 里的 RULE undefined。
            String layerParams = !TextUtils.isEmpty(params) ? params : PAGE_PARAMS_CACHE.get(siteId);
            if (subDirs.length() > 0 && toVodList(next, contentList, false, url, layerParams).length() == 0) {
                SpiderDebug.log(TAG, "dirContent 只有 chip 没有海报，改按筛选组交付（不挂顶部标签） url=%s", url);
                subDirs = new JSONArray();
            }
            if (subDirs.length() == 0) {
                // 没标签时这一排 chip 走筛选组：优先交「宿主在同一页上会算出的那套组」，
                // 只换 tid 把它挂到这一层上；算不出来才退回单一的「分类」组。
                String tid = encode(DIR_ID, data.optString("n"), url, params, null, null);
                if (layerGroups.length() > 0 && !TextUtils.isEmpty(tid)) {
                    JSONObject filters = new JSONObject();
                    filters.put(tid, layerGroups);
                    // 这一排子类项是「本层自己的 chip」：之后在本层点筛选，换页型项的换页重放才被允许。
                    registerLayerChips(layerChipKey(siteId, url), layerGroups);
                    cacheFilters(filters);
                    dirFilters = filters;
                    SpiderDebug.log(TAG, "dirContent 子类行走筛选组 组=%d tid=%s", layerGroups.length(), briefUrl(tid));
                } else {
                    dirFilters = isReadRule(next) ? new JSONObject() : dirSubFilters(data.optString("n"), url, params, items, true);
                }
            } else {
                // tid 与 dirClasses 给这一层算的必须完全一致：宿主按当前的 type_id 取这条标签行。
                String tid = encode(DIR_ID, data.optString("n"), url, params, null, null);
                if (!TextUtils.isEmpty(tid)) {
                    subdirs.put(tid, subDirs);
                    dirFilters = new JSONObject();
                    SpiderDebug.log(TAG, "dirContent 子类行 → 顶部目录标签 tid=%s 项=%d", briefUrl(tid), subDirs.length());
                } else {
                    dirFilters = isReadRule(next) ? new JSONObject() : dirSubFilters(data.optString("n"), url, params, items, true);
                }
            }
            // 列表只排内容条目：这一页的子类图标行（分类/热门/评书/榜单/我的）、分区标题行
            // （「▐ 必听推荐」这种 text_1）、搜索输入框、按钮控件都不是海报，跟首页/分类页同一套过滤。
            // 以前目录页把原始条目整份当海报排出去，页面上就先是几张「图标当海报」的空卡，
            // 后面才轮到正片。
            list = toVodList(next, isReadRule(next) ? usable : contents(usable), false, url, layerParams);
        }
        SpiderDebug.log(TAG, "dirContent id=%s url=%s items=%d cost=%dms", siteId, url, list.length(), System.currentTimeMillis() - start);
        if (list.length() > 0 && page > 1 && sameAsLastPage(siteId + "|dir|" + url + "|" + params, list)) {
            SpiderDebug.log(TAG, "dirContent 第 %d 页与上一页内容完全相同，按到底处理 url=%s", page, url);
            return "";
        }
        if (list.length() == 0) {
            // 「取回 0 条」有两种来源，不能一律当到底：规则真的没更多内容（该停），
            // 还是脚本这次跑失败了（顺丰短时间二次 login 回 data:null → TypeError token，
            // 被当「第 2 页为空」直接停翻页，用户看到的就是「偶发翻不动」）。
            // 报错的情况已经由 fetchPage 退避重试过一次；重试仍报错就记下来，不当成页面到底。
            long errors = com.fongmi.hiker.service.parser.JSEngine.errorSerial();
            SpiderDebug.log(TAG, "dirContent 第 %d 页为空 url=%s 脚本累计报错=%d%s", page, url, errors,
                    errors > 0 ? "（本页脚本报错，不是没有内容）" : "");
            // 例外：这一页本身只有 chip（点开一期/一个栏目的页，全文就是那一排栏目），
            // 排不出海报是正常的 —— 排出来的「分类」筛选组就是这一页的全部内容。
            // 整页报空会让用户看不到那排栏目（故事会点开一期就是「这里什么都没有」）。
            if (dirFilters.length() == 0) return "";
            SpiderDebug.log(TAG, "dirContent 这一页只有 chip 没有海报，按筛选组交付 url=%s 组=%d %s",
                    url, dirFilters.length(), chipGroupSummary(dirFilters.optJSONArray(dirFilters.keys().next())));
            list = applyReverse(parent.getTitle(), list);
            JSONObject onlyChips = new JSONObject();
            onlyChips.put("page", page);
            // 只有 chip 的页没有「下一页」：pagecount 不能给 page+1，否则宿主一直往下翻。
            onlyChips.put("pagecount", page);
            onlyChips.put("limit", 0);
            onlyChips.put("total", 0);
            onlyChips.put("list", list);
            onlyChips.put("filters", dirFilters);
            return onlyChips.toString();
        }
        list = applyReverse(parent.getTitle(), list);
        JSONObject root = new JSONObject();
        root.put("page", page);
        root.put("pagecount", page + 1);
        root.put("limit", list.length());
        root.put("total", list.length());
        root.put("list", list);
        if (dirFilters.length() > 0) root.put("filters", dirFilters);
        if (subdirs.length() > 0) root.put("subdirs", subdirs);
        return root.toString();
    }

    /**
     * 把这一页每个条目的真实形状记一条（col_type / 标题 / 地址带不带脚本 / 有没有图）。
     *
     * <p>规则里图标行、子类行、切换卡靠 col_type 区分，光看渲染出来什么样认不出来
     * （聚合听书的 分类/热门/评书/榜单/我的 就是既没进筛选、也不是 icon 行）。这条日志是给
     * 「这一页的条目到底是什么」留证据的，按页打，最多 30 条。
     */
    private void logItemShapes(ArticleListRule rule, List<ArticleList> items) {
        try {
            if (items == null || items.isEmpty()) return;
            SpiderDebug.log(TAG, "页条目 数=%d 规则col=%s findLen=%d", items.size(),
                    rule == null ? "" : rule.getCol_type(),
                    rule == null || rule.getFind_rule() == null ? 0 : rule.getFind_rule().length());
            int shown = 0;
            for (ArticleList item : items) {
                if (shown++ >= 30) break;
                if (item == null) continue;
                String url = item.getUrl() == null ? "" : item.getUrl();
                SpiderDebug.log(TAG, "页条目 #%d col=%s 名=%s 脚本=%b 换页=%b 图=%b 地址=%s",
                        shown, item.getType() == null ? "" : item.getType().trim(),
                        chipName(item.getTitle()), url.contains("@lazyRule=") || url.contains("@rule="),
                        url.contains("refreshPage"), item.getPic() != null && !item.getPic().isEmpty(),
                        briefUrl(url));
            }
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "页条目日志失败 err=%s", e.toString());
        }
    }

    /**
     * 这一「目录」其实是详情形态时，当场取线路与剧集，只回一张详情卡。
     *
     * <p>海阔的作品页（歌单、专辑、听书、短剧）点开就是「封面 + 简介 + 一排选集/音质 chip + 剧集网格」，
     * 作者在规则里也把它当详情写（{@code e4_pvview}、{@code dj_detail80}、{@code hiker://empty#歌单#immersiveTheme}），
     * 宿主一律按目录海报墙渲染：歌单变成 98 张海报、「当前音质：」也被当成一张卡，
     * 听书的 1-50/51-100 区间 chip 变成两张点不开的卡。这里先认形态，命中就交给详情链路。
     *
     * <p>判据只用「这一行是不是选集/音质这类内容行」，不看条目长什么样：分类目录页也会带 chip 行，
     * 但那几行的组名是「类型/年份/排序」，按组名排除即可（排序行只改顺序，不改内容）。
     */
    private String detailShapeOf(ArticleListRule rule, List<ArticleList> items, String pageUrl, JSONObject data) throws Exception {
        if (items == null || items.isEmpty()) return "";
        DetailChips chips = scanChips(items, pageUrl);
        DetailGroup hit = null;
        for (DetailGroup group : chips.groups) {
            if (looksLikeContentRow(group, items)) {
                hit = group;
                break;
            }
        }
        if (hit == null) return "";
        String name = data == null ? "" : data.optString("n");
        String pic = cleanPicUrl(data == null ? "" : data.optString("pic"));
        if (TextUtils.isEmpty(pic)) {
            for (ArticleList item : items) {
                String one = cleanPicUrl(item == null ? "" : item.getPic());
                if (!TextUtils.isEmpty(one)) {
                    pic = one;
                    break;
                }
            }
        }
        if (TextUtils.isEmpty(name)) name = hit.selected;
        if (TextUtils.isEmpty(name)) return "";
        // 详情页要的 vod_id 必须能把「这一页」带回去：暂存剧集本身按 vod_id 存，
        // 点开时详情直接取暂存，不再重抓（重抓要再跑一遍登录/换 token 的脚本）。
        // 它必须在取线路之前算出来：按需取的线路（听书/小说的 1-50、51-100 分段）要拿这个 id 登记，
        // 拿不到 id 就只能交当前一段，点开详情时那排分段全部消失（用户看到的就是「只剩第一段」）。
        String vodId = encode(VOD_ID, name, pageUrl, data == null ? null : data.optString("p"), null, null, pic);
        if (TextUtils.isEmpty(vodId)) return "";
        List<String> lazyNames = new ArrayList<>();
        // 这一页的线路都是「点同一张页面的 chip」出来的：开源码复用，枚举十几段也只真抓一次。
        com.fongmi.hiker.service.parser.JSEngine engine = com.fongmi.hiker.service.parser.JSEngine.getInstance();
        List<PlayListParser.Line> lines;
        engine.beginSourceReuse();
        try {
            lines = linesOfDetailPage(rule, pageUrl, items, vodId, name, pic, lazyNames);
        } finally {
            engine.endSourceReuse();
        }
        if (lines == null || lines.isEmpty()) {
            SpiderDebug.log(TAG, "dirContent 详情形态但没有取到剧集 name=%s 行=%s", name, hit.tagName);
            return "";
        }
        putPendingDetail(vodId, name, pic, lines, lazyNames);
        int total = 0;
        for (PlayListParser.Line line : lines) total += line == null || line.episodes == null ? 0 : line.episodes.size();
        JSONObject vod = new JSONObject();
        vod.put("vod_id", vodId);
        vod.put("vod_name", name);
        vod.put("vod_pic", pic);
        vod.put("vod_remarks", total > 0 ? "共" + total + "集" : "");
        JSONArray list = new JSONArray();
        list.put(vod);
        SpiderDebug.log(TAG, "dirContent 详情形态 → 详情 name=%s 行=%s 线路=%d 集数=%d url=%s",
                name, hit.tagName, lines.size(), total, briefUrl(pageUrl));
        JSONObject root = new JSONObject();
        root.put("page", 1);
        root.put("pagecount", 1);
        root.put("limit", 1);
        root.put("total", 1);
        root.put("list", list);
        // 这一页是详情形态：把入口一并带上，界面上收到就直接打开详情页，
        // 用户看到的是「点海报 → 详情」，中间不会多出一层只有一张卡的列表。
        root.put("open_detail", vodId);
        return root.toString();
    }

    /** 这一行是不是「内容行」（选集/剧集/音质/画质）：分类目录页的 类型/年份/排序 行都不算。 */
    private static boolean looksLikeContentRow(DetailGroup group, List<ArticleList> items) {
        if (group == null) return false;
        boolean empty = group.candidates().isEmpty() && group.selected.isEmpty();
        if (empty) return false;
        // 歌单/专辑/榜单合集：档位行经常不带组名 —— 规则把「当前音质：」单独写成一行，
        // 音质档位另起一行承接，组名传不到这里（日志实证 tag 为空）。歌单页本身没有
        // 「点进去换一页」的卡（整页都是脚本直达播放的曲子），把它认成详情形态。
        if (qualityTierRow(group) && !hasPageEntryCards(items)) return true;
        String tag = group.tagName == null ? "" : group.tagName;
        for (String key : CONTENT_ROW_KEYS) {
            if (tag.contains(key)) return true;
        }
        // 没有组名时只能看选项长相：区间 chip（1-50、51-100）与「第N集」就是选集行。
        for (ArticleList item : group.candidates()) {
            String name = chipName(item.getTitle());
            if (RANGE_CHIP.matcher(name).matches()) return true;
        }
        return false;
    }

    /** 候选全是音质档位词（无损/高品/标准/流畅）：这一行是「音质当线路」的档位行。 */
    private static boolean qualityTierRow(DetailGroup group) {
        if (group == null) return false;
        List<ArticleList> candidates = group.candidates();
        if (candidates == null || candidates.isEmpty() || candidates.size() > 12) return false;
        for (ArticleList item : candidates) {
            if (!isQualityName(chipName(item.getTitle()))) return false;
        }
        return true;
    }

    /**
     * 这一页有没有「点进去是另一页」的卡：有就是目录/分类页，没有才是可播页（歌单、榜单、专辑）。
     *
     * <p>拿它给「档位行 → 详情形态」加一道闸：影视分类页也可能带一排音质/画质筛选，
     * 但那一页的卡都是换页的页面项，不是一整页可播内容。
     */
    private static boolean hasPageEntryCards(List<ArticleList> items) {
        if (items == null) return false;
        for (ArticleList item : items) {
            if (item == null) continue;
            String url = item.getUrl() == null ? "" : item.getUrl().trim();
            if (!url.contains("@rule=")) continue;
            if (isCurrentPagePlaceholder(item)) continue;
            if (isPagingChip(item)) continue;
            return true;
        }
        return false;
    }

    private static final String[] CONTENT_ROW_KEYS = {"选集", "選集", "剧集", "劇集", "集数", "集數", "全集",
            "播放列表", "音质", "音質", "画质", "畫質", "曲目", "章节", "章節"};
    private static final java.util.regex.Pattern RANGE_CHIP =
            java.util.regex.Pattern.compile("^\\d+\\s*[-~—]\\s*\\d+$|^第.{1,6}[集话話]$|^共\\s*\\d+\\s*[集话話]$");
    /**
     * 只要「区间段」那一种（{@code 1-50} / {@code 51-100}）：分段行按线路交付时用这一条，
     * 不能拿 {@link #RANGE_CHIP} 一起认 —— {@code 第1集…第20集} 也是整行可点 chip，
     * 但它们本身就是选集，认成「分段」会把整排剧集从选集里剔掉。
     */
    private static final java.util.regex.Pattern RANGE_LINE =
            java.util.regex.Pattern.compile("^\\d+\\s*[-~—]\\s*\\d+$");

    /** 同一个站点两次取页的最小间隔：规则里有的站每页都重登一次，1 秒内连点两次会拿到 data:null。 */
    private static final long MIN_FETCH_GAP_MS = 1200L;
    /** 站点 → 上一次取页结束的时间（只用于节流，不参与缓存判断）。 */
    private static final java.util.Map<String, Long> LAST_FETCH_AT = new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * 目录页的子类图标行（分类/热门/评书/榜单/我的…）→ 「分类」筛选组，按该目录分类的 tid 记名。
     *
     * <p>两件事一起做：<b>本次响应里就带上</b>（宿主 {@code TypeFragment.applyFiltersFromResult}
     * 会读 {@code categoryContent} 响应里的 {@code filters[当前tid]}，进分类页第一页回来时把筛选条刷出来），
     * 同时写进 {@code FILTER_WARM_CACHE}，供这个站点的首页再装配一次时并进类型筛选。
     *
     * <p>以前只写缓存不随响应返回，表现就是「进这个分类永远没有筛选条」——首页那一次装配发生在这条
     * 筛选组被算出来之前，下次进站才会并进去，等于第一次和之后每一次都不生效。
     */
    /**
     * 本页子类/榜档那一行 → **目录标签**条目（点一项 openFolder 再推一层）。
     *
     * <p>取值口径与筛选那一组同源（{@link #chipsGroupValues}：去组名、去折叠、去平台切换器、
     * 选中项空地址用同名缓存回填），只是交付形态换成可点开的目录 type_id。
     * 只在推出来的目录层调用；首页/分类页的组一律进原生筛选。
     */
    /**
     * @param rescueOnSiteOnly 目录层传 true：本页只有一排「站点层形状」的 chip 且没有 ⇄ 时，
     *                         照样把它们当这一层的子类（见 {@link #rescueSiteOnlyRow}）。
     */
    private JSONArray subDirsOf(List<ArticleList> items, boolean rescueOnSiteOnly) throws Exception {
        JSONArray dirs = new JSONArray();
        if (items == null) return dirs;
        List<ArticleList> classRow = pickClassRow(items);
        JSONArray chips = classRow == null ? new JSONArray() : chipsGroupValues(classRow);
        if (chips.length() == 0) chips = subChipValues(items, null, rescueOnSiteOnly);
        for (int i = 0; i < chips.length(); i++) {
            JSONObject chip = chips.optJSONObject(i);
            if (chip == null) continue;
            String title = chip.optString("n");
            String url = chip.optString("v");
            if (TextUtils.isEmpty(title) || TextUtils.isEmpty(url)) continue;
            JSONObject dir = new JSONObject();
            dir.put("type_id", CATE_ID + encode("", title, url, null, null, null));
            dir.put("type_name", title);
            dirs.put(dir);
        }
        return dirs;
    }

    /**
     * 这一层的子类行是不是已经被筛选组完整覆盖（同一条行既在筛选里可切换、又当顶部标签挂着，
     * 两处都显得没作用：点标签等于把同一页再推一层）。覆盖就只留筛选，别重复挂标签。
     */
    private boolean rowAlreadyFiltered(JSONArray groups, JSONArray row) {
        if (groups == null || row == null || row.length() == 0) return false;
        java.util.List<String> names = new java.util.ArrayList<>();
        for (int i = 0; i < row.length(); i++) {
            JSONObject item = row.optJSONObject(i);
            String name = item == null ? "" : item.optString("type_name");
            if (!TextUtils.isEmpty(name)) names.add(name);
        }
        if (names.isEmpty()) return false;
        for (int g = 0; g < groups.length(); g++) {
            JSONObject group = groups.optJSONObject(g);
            JSONArray values = group == null ? null : group.optJSONArray("value");
            if (values == null) continue;
            java.util.Set<String> groupNames = new java.util.HashSet<>();
            for (int i = 0; i < values.length(); i++) {
                JSONObject value = values.optJSONObject(i);
                if (value != null) groupNames.add(value.optString("n"));
            }
            if (groupNames.containsAll(names)) return true;
        }
        return false;
    }

    /**
     * @param rescueOnSiteOnly 目录层传 true：本页只有一排「站点层形状」的 chip 且没有 ⇄ 时，
     *                         把它们收成「分类」组（见 {@link #rescueSiteOnlyRow}）。
     */
    private JSONObject dirSubFilters(String name, String url, String params, List<ArticleList> items,
                                     boolean rescueOnSiteOnly) {
        JSONObject filters = new JSONObject();
        try {
            JSONArray chips = subChipValues(items, null, rescueOnSiteOnly);
            if (chips.length() == 0) return filters;
            JSONObject group = new JSONObject();
            group.put("key", FILTER_KEY + "分类");
            group.put("name", "分类");
            group.put("value", chips);
            // tid 必须和 dirClasses 给目录条目算的完全一致（encode(DIR_ID, 名, 地址, extra)），
            // 差一个字段宿主点开时就是另一个分类，筛选条永远对不上这一页。
            String tid = encode(DIR_ID, name, url, params, null, null);
            if (TextUtils.isEmpty(tid)) return filters;
            filters.put(tid, new JSONArray().put(group));
            cacheFilters(filters);
            SpiderDebug.log(TAG, "dirContent 子类图标行 → 筛选组 选项=%d tid=%s（随本页响应附带）", chips.length(), briefUrl(tid));
            return filters;
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "dirContent 子类筛选失败 err=%s", e.toString());
            return filters;
        }
    }

    /**
     * 取一页，并把「脚本报错」和「页面没内容」分开。
     *
     * <p>顺丰的每条视频页脚本开头都要重新 {@code fetch(.../mac/login)} 换 token，再拿 token 去查列表；
     * 宿主连点两下（1.3 秒）时第二次 login 站点回 {@code data:null}，脚本随即
     * {@code TypeError: 无法读取 null 的属性"token"}，条目 0 条，被上层当「页到底了」。
     * 这不是数据源没有内容，是脚本这次没跑成。所以：
     * <ol>
     *   <li>进页前按站点节流（间隔不到就等足），把这类竞态挡在源头；</li>
     *   <li>真报错又没条目时退避后重跑一次；</li>
     *   <li>重跑还报错就留着日志，上层不能把它当「没有更多内容」。</li>
     * </ol>
     */
    private List<ArticleList> fetchPage(ArticleListRule rule, String url) throws Exception {
        throttleFetch();
        long before = com.fongmi.hiker.service.parser.JSEngine.errorSerial();
        List<ArticleList> items = run(rule, url);
        if (items != null && !items.isEmpty()) return items;
        if (com.fongmi.hiker.service.parser.JSEngine.errorSerial() <= before) return items;
        SpiderDebug.log(TAG, "取页脚本报错且 0 条，退避后重试 url=%s", url);
        try {
            Thread.sleep(2500L);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        long retryBefore = com.fongmi.hiker.service.parser.JSEngine.errorSerial();
        items = run(rule, url);
        SpiderDebug.log(TAG, "取页重试结果 url=%s 条数=%d 仍报错=%s", url,
                items == null ? 0 : items.size(),
                com.fongmi.hiker.service.parser.JSEngine.errorSerial() > retryBefore);
        return items;
    }

    /** 同一站点取页节流：间隔不足就补足，避免规则里「每页重登」的逻辑被连点打成失败。 */
    private void throttleFetch() {
        Long last = LAST_FETCH_AT.get(siteId);
        long now = System.currentTimeMillis();
        if (last != null) {
            long wait = MIN_FETCH_GAP_MS - (now - last);
            if (wait > 0) {
                try {
                    SpiderDebug.log(TAG, "取页节流 site=%s 等待=%dms", siteId, wait);
                    Thread.sleep(wait);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        }
        LAST_FETCH_AT.put(siteId, System.currentTimeMillis());
    }

    /**
     * 动态分类：脚本生成的分类/筛选没有独立地址，点一下只写 MY_VAR，靠同一张页面重算来换内容。
     * 所以这里按海阔点击的顺序来——先跑分类脚本（换当前分类地址），再跑筛选脚本（写 dt_ 变量），
     * 然后把首页脚本重跑一遍，取其中的内容条目当这一分类的列表。
     */
    /**
     * 本页专用的规则副本：点 chip 时脚本改的是 {@code MY_RULE}，那是「这一页的规则」，
     * 不能落到站点共享的那一份上（否则退回站点首页会跑子站规则）。
     *
     * <p>深拷贝失败就退回 {@link ArticleListRule#clone()}（浅拷贝已含 pageList），
     * 再失败就沿用原对象 —— 行为与改动前一致，不会因为拷贝失败把整页带塌。
     */
    private static ArticleListRule pageScopedCopy(ArticleListRule rule) {
        if (rule == null) return null;
        try {
            ArticleListRule copy = com.alibaba.fastjson.JSON.parseObject(
                    com.alibaba.fastjson.JSON.toJSONString(rule), ArticleListRule.class);
            if (copy != null) {
                // env 不进序列化，显式带过去（否则副本里 MY_CLASS_NAME 这类上下文全空）。
                copy.copyEnvFrom(rule);
                return copy;
            }
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "规则副本深拷贝失败，改用浅拷贝 err=%s", e.toString());
        }
        try {
            return rule.clone();
        } catch (Throwable e) {
            return rule;
        }
    }

    private String dynContent(ArticleListRule rule, String payload, int page, HashMap<String, String> extend) throws Exception {
        com.fongmi.hiker.service.parser.JSEngine.getInstance().setStorageScope("");
        // 点 chip 就是「在这一页上点一下」：脚本会 Object.assign(MY_RULE, …) 把它换成子站那条
        // （标题/地址/find_rule/pages 全变）。本体里这份 MY_RULE 属于这一页；宿主每个站点只有
        // 一条规则对象，脚本的改写会落到它身上 —— 日志实证：点完年份，站点规则被写成
        // rule=故事会♢，再退回站点首页跑的就是子站的规则。这里给本页发一份副本。
        rule = pageScopedCopy(rule);
        // 本页 chip 的重跑：MY_PARAMS 必须还是本页那一份（见 PAGE_PARAMS_CACHE）。
        // 只补空，规则自己给了就不动。
        if (rule != null && TextUtils.isEmpty(rule.getParams())) {
            String storedParams = PAGE_PARAMS_CACHE.get(siteId);
            if (!TextUtils.isEmpty(storedParams)) {
                rule.setParams(storedParams);
                SpiderDebug.log(TAG, "dynContent 沿用本页参数 paramsLen=%d（chip 重跑本页，MY_PARAMS 不能丢）",
                        storedParams.length());
            }
        }
        JSONObject data = decode(payload);
        String clickUrl = data == null ? "" : data.optString("u");
        String clickName = data == null ? "" : data.optString("n");
        // 取证明细：分类名叫什么、带的地址是什么样、有没有真的执行脚本。
        // 以前只记 click=yes/none，看不出「点了这一项到底做了什么」，排查全靠猜。
        SpiderDebug.log(TAG, "dynContent 点击 id=%s name=%s page=%d url=%s",
                siteId, clickName, page, briefUrl(clickUrl));
        // 分类栏里「当前选中」的那一项，规则按 UI.chip 的语义把自己的地址置成了 hiker://empty。
        // 正常路径上 cateClasses 已经用缓存把真实地址补回来了，走到这里的空地址只剩两种可能：
        //   1) 这个分类从来没以「未选中」的样子出现过（缓存里没有）；
        //   2) 分类栏是旧数据（规则这一页没重算分类）。
        // 两种都不能猜地址，也不能带着上一页的页码重跑（那会把「精选推荐」翻成电影的第 N 页，
        // 就是「不能翻页的也能翻页」）。这里按海阔语义处理：这一项等于当前这一页，page 归 1。
        boolean homeClick = isBlankChipUrl(clickUrl);
        if (homeClick) {
            String cached = CATE_URL_CACHE.get(siteId + "|" + clickName);
            if (!TextUtils.isEmpty(cached)) {
                clickUrl = cached;
                homeClick = false;
                SpiderDebug.log(TAG, "dynContent 分类地址为空，用缓存的真实地址 name=%s url=%s",
                        clickName, briefUrl(cached));
            }
        }
        if (homeClick) {
            SpiderDebug.log(TAG, "dynContent 分类地址为空且无缓存，按重载当前分类处理 name=%s", clickName);
            page = 1;
        }
        // 先切分类、再落筛选：分类点击可能会清掉规则自己声明的状态变量（clears），
        // 顺序反过来会把刚设好的筛选一起清掉。
        //
        // 但翻页（page > 1）时不能再重放这两组点击：这类脚本头一句就是 clearMyVar/putMyVar 重置状态，
        // 而「岛（AV岛）」的下一页地址就藏在脚本自己的变量里——首页脚本 autoPage 已经把它从
        // …/page/1/ 推进到 …/page/2/（日志里 putVar change …page/2/ 就是这一步），
        // 翻页时重新点一次分类会把变量清回 …/vod/show/id/1.html，抓回的必然是第 1 页，
        // 接着被判「与上一页相同」到底，表现就是「翻不动」和「翻页内容重复」。
        // 海阔本体翻页同样不重放点击，只按当前状态把页面脚本再跑一遍。
        if (!homeClick && page <= 1) clickRule(clickUrl, rule);
        // 宿主另外接进来的「声明分类」可能就是一个页面地址（规则没写 @lazyRule= 脚本）。
        // 海阔本体对这种分类就是「换 MY_URL 重算本页」，而 clickRule 只认 @lazyRule=，
        // 不走这一步的话点它等于没点，列表一条不变。判据只看「有地址、没点击脚本」，不猜类别。
        boolean plainClassUrl = !homeClick
                && !clickUrl.contains("@lazyRule=") && !clickUrl.contains("@rule=")
                && (clickUrl.startsWith("http://") || clickUrl.startsWith("https://"));
        if (plainClassUrl && page <= 1) {
            rule.setUrl(clickUrl);
            SpiderDebug.log(TAG, "dynContent 分类是纯地址，按本体语义换地址重算 name=%s url=%s",
                    clickName, briefUrl(clickUrl));
        }
        if (page > 1) SpiderDebug.log(TAG, "dynContent 翻页不重放分类点击 key=%s|%s page=%d", siteId, clickName, page);
        // 筛选的执行只有一份实现（applyDynChips），四类页面共用，别在这里再写一遍。
        // 第 2 页起仍要重放 @rule 那一类：它代表「选中项换过去的那份页面」，不重放就退回本分类地址，
        // 翻出来的是另一份列表；@lazyRule 的仍在第 1 页执行过、状态留在引擎里，翻页不再点。
        rule = applyDynChips(rule, rule, extend, "", page <= 1);
        String nextKey = siteId + "|" + clickName;
        if (page <= 1) {
            // 重新进这个分类等于从头再来：上一次判「到底」的结论和上一版的页签名都要清掉，
            // 否则修好了翻页、旧标记还在内存里，照样一翻就回「已到底」。
            PAGE_NO_MORE.remove(nextKey);
            synchronized (PAGE_SIG) {
                PAGE_SIG.remove(nextKey);
            }
        }
        if (page > 1) {
            // 已经确认过到底的分类，一律不再请求：列表滚到底会持续要下一页，
            // 而规则不认页码时每要一次都是同一个请求，最后一屏铺不满就会连着发。
            if (isPageEnd(nextKey)) {
                SpiderDebug.log(TAG, "dynContent 该分类已到底，忽略下一页请求 key=%s page=%d", nextKey, page);
                return "";
            }
            String nextUrl = NEXT_URL_CACHE.get(nextKey);
            if (TextUtils.isEmpty(nextUrl)) {
                // 没有「下一页」按钮不等于没有下一页：不少规则只靠页码变量往下取，页面上什么提示都没有。
                // 所以这里放行一次，让内容自己说话——拿回来和已加载过的某一页完全一样就判到底。
                SpiderDebug.log(TAG, "dynContent 分类页没有下一页按钮，按页码继续尝试一次 key=%s page=%d", nextKey, page);
            }
            if (!TextUtils.isEmpty(nextUrl)) {
                // 脚本式翻页：执行上一页里「下一页」那条 chip，脚本自己 +1 并 refreshPage。
                SpiderDebug.log(TAG, "dynContent 按脚本翻页 key=%s page=%d url=%s", nextKey, page, briefUrl(nextUrl));
                clickRule(nextUrl, rule);
            }
            if (!enterFetch(nextKey, page)) {
                SpiderDebug.log(TAG, "dynContent 同页已有请求在跑，忽略 key=%s page=%d", nextKey, page);
                return "";
            }
        }
        rule.setPage(page);
        applyEnv(rule, classIndexByName(rule, clickName));
        String url = page > 1 ? pagedUrl(rule, page) : firstPageUrl(rule);
        long start = System.currentTimeMillis();
        List<ArticleList> items = run(rule, url);
        // 这一页的分类栏里，除了「当前选中项」之外的分类都带着真实地址：趁这时候记下来，
        // 下次点到被置空的那一项才有地址可用（宿主原生列表不重绘分类栏）。
        try {
            cateClasses(items);
            rememberNextPage(items, nextKey);
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "dynContent 记录分类地址失败 err=%s", e.toString());
        }
        // 大类模式下（聚合大全V2 这类），子类 chips 行是这一类的筛选条而不是分类栏：
        // 走 moduleFilterGroups 才能把它变成一个「分类」组带回去，否则进大类后筛选条永远是空的
        // （chipFilterGroups 只认「行首有组名」或「多行各带选中项」，一整行并列且无组名的 chips 认不出来）。
        // 站点层只有一个 ⇄ 时先把平台枚举摊开（宿主代点一次再收回），站点组才有真正的平台可选。
        // 只在第 1 页代点：翻页时页面状态本来就该是收起态，再摊开一次既多一次请求，也打乱页码路径。
        List<ArticleList> siteExpanded = page <= 1 ? expandSiteSwitcher(rule, url, items) : null;
        if (siteExpanded != null) items = siteExpanded;
        boolean moduleMode = moduleRow(items) != null;
        // 非大类模式（聚合听书这类动态分类页）这一页没有分类栏：分类栏的行是上一页给的，
        // 本页只有「本页状态 chip 行」；再按 pickClassRow 去认分类栏，那行（选中项就是它自己）会被当分类栏排掉。
        JSONArray groups = moduleMode ? moduleFilterGroups(items) : chipFilterGroups(items, null);
        // 有的站把筛选行放在「展开」后面：默认收起时页面只 push 一个「展开」chip，
        // 点了它（脚本置位后 refreshPage）才把类型/地区/年份/排序几行 push 出来。
        // 海阔本体里这一步是用户手点的，宿主原生列表没有地方放这个按钮，
        // 于是在「这一页没有筛选组」时替用户点一次，把筛选行取回来。
        // 谓词写「没有真筛选」而不是「一组都没有」：新一轮把「子类状态 chip 行」也挂成「分类」组之后，
        // 这类页面一进来就有 1 组，若还按「0 组」判，就永远不会替用户点那一下展开，
        // 类型/地区/年份/排序这些藏在「展开」后面的组也永远取不回来（河豚那类站点的老问题）。
        if (!hasRealFilterGroup(groups)) {
            List<ArticleList> expanded = expandFilterArea(rule, url, items);
            if (expanded != null) {
                items = expanded;
                moduleMode = moduleRow(items) != null;
                groups = moduleMode ? moduleFilterGroups(items) : chipFilterGroups(items, null);
            }
        }
        JSONArray list = toVodList(rule, contents(items), true);
        // 分类页 push 出来的筛选行按这个分类的 type_id 落进缓存：宿主下次回列表（homeContent）
        // 就能直接带上它，不必等再把这个分类翻一遍。
        if (groups.length() > 0 && !TextUtils.isEmpty(clickUrl)) {
            String tid = CATE_ID + encode("", clickName, clickUrl, null, null, null);
            JSONObject one = new JSONObject();
            one.put(tid, groups);
            cacheFilters(one);
        }
        SpiderDebug.log(TAG, "dynContent id=%s page=%d click=%s items=%d filters=%d cost=%dms", siteId, page,
                TextUtils.isEmpty(clickUrl) ? "none" : "yes", list.length(), groups.length(), System.currentTimeMillis() - start);
        // 筛选识别不出来时，页面里的条目长什么样必须能从日志里看出来：
        // 以前只报 filters=0，控件是哪个 col_type、组名长什么样、chip 的 url 有没有脚本，
        // 全都看不到，只能靠猜形态改判据。这里把控件条目原样打出来，一次就能定位。
        if (groups.length() == 0) dumpControlShape(items);
        if (list.length() == 0) {
            if (page > 1) markPageEnd(nextKey, "第 " + page + " 页没有内容");
            return "";
        }
        if (page > 1 && sameAsLastPage(siteId + "|dyn|" + clickUrl, list)) {
            SpiderDebug.log(TAG, "dynContent 第 %d 页与上一页内容相同，按到底处理", page);
            markPageEnd(nextKey, "第 " + page + " 页与上一页相同");
            return "";
        }
        list = applyReverse(rule.getTitle(), list);
        JSONObject root = new JSONObject();
        root.put("page", page);
        root.put("pagecount", page + 1);
        root.put("limit", list.length());
        root.put("total", list.length());
        root.put("list", list);
        if (page > 1) exitFetch(nextKey, page);
        if (groups.length() > 0) {
            JSONObject filters = new JSONObject();
            filters.put(CATE_ID + payload, groups);
            root.put("filters", filters);
        }
        return root.toString();
    }

    /**
     * 播放请求头：hiker 的 ua 是枚举（pc/mobile/auto），换算成真 UA 带给播放器。
     * 这类源（如 api.hclyz.com）对 UA 敏感，缺了容易 403 或直接断开。
     * 目前只带 User-Agent，Referer 是否要按规则 host 补，等实测有需要再加。
     */
    private JSONObject playHeader() {
        JSONObject header = new JSONObject();
        ArticleListRule rule = rule();
        if (rule == null) return header;
        try {
            String ua = com.fongmi.hiker.constants.UAEnum.getByCode(rule.getUa()).getContent();
            if (!TextUtils.isEmpty(ua)) header.put("User-Agent", ua);
            // 站点对 UA 敏感时（api.hclyz 这类）这是唯一的线索：规则 ua 是 pc/mobile/auto 哪一个、
            // 换算出来是否为空。只记事实，不改取值。
            SpiderDebug.log(TAG, "playHeader uaCode=%s ua=%s", rule.getUa(), TextUtils.isEmpty(ua) ? "(空)" : ua);
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "playHeader ua fail msg=%s", e.getMessage());
        }
        return header;
    }

    /**
     * 私有协议里塞着真地址的写法（{@code hiker://empty#noRecordHistory#http://…}、
     * {@code hiker://empty##http://…}）：把 http(s) 那一段挑出来再交给播放器。
     * 挑不出来就原样返回，走嗅探分支。
     */
    /** 去掉海阔的 {@code #isVideo=true#} / {@code #noLoading#} 这类地址标记（只认已知标记，别动正常 fragment）。 */
    /** 剥掉地址上的海阔标记（手册 help_tag 全表），细则见 {@link HikerPlay#stripTags(String)}。 */
    private String stripMarks(String url) {
        return HikerPlay.stripTags(url);
    }

    private String unwrapHikerUrl(String url) {
        if (TextUtils.isEmpty(url)) return url;
        // webview:// 在宿主里已经是「网页频道/网页播放」的既有协议（WebViewResolver / WebPageLiveResolver）。
        // 海阔的 webview:// 只在取源码时生效，播放入口原样交给宿主：既不剥前缀也不拦截，
        // 免得把两套语义混在一起（剥了会让网页频道解析不出来）。
        if (url.startsWith(HikerEngine.WEBVIEW_PREFIX)) {
            SpiderDebug.log(TAG, "play url 带 webview://，按宿主网页频道链路处理：%s", url);
            return url;
        }
        if (!url.startsWith("hiker://")) return url;
        int http = url.indexOf("http://");
        if (http < 0) http = url.indexOf("https://");
        return http >= 0 ? url.substring(http) : url;
    }

    /** 条目 url 本身可能是 {@code {urls:[…]}} 这种对象写法（玉米这类采集源规则），取第一条可用地址。 */
    private String normalizeUrl(String url) {
        if (TextUtils.isEmpty(url) || !url.startsWith("{")) return url;
        try {
            JSONObject json = new JSONObject(url);
            JSONArray urls = json.optJSONArray("urls");
            if (urls != null && urls.length() > 0) return urls.optString(0, url);
            String single = json.optString("url");
            return TextUtils.isEmpty(single) ? url : single;
        } catch (Throwable e) {
            return url;
        }
    }

    private String encode(String prefix, String name, String url, String extra, String findRule, String colType) {
        return encode(prefix, name, url, extra, findRule, colType, "");
    }

    /**
     * 「本页可展开栏目」的目录编码：地址/参数都取**当前这一页**那一份，
     * 另外带一条 {@code x}＝这一条自己的点击脚本。
     *
     * <p>点开它时 {@link #dirContent} 先按原样重建同一页（同一个页面地址、同一份 MY_PARAMS），
     * 再把这一下点击执行掉，最后重算这一页 —— 就是本体里 {@code putVar + refreshPage} 的顺序。
     * 少了 {@code x}，重算出来的还是那排栏目；少了本页参数，栏目页根本跑不起来。
     */
    private static String expandDirId(String name, String layerUrl, String layerParams, String clickUrl, String pic) {
        JSONObject json = new JSONObject();
        try {
            json.put("n", name == null ? "" : name);
            json.put("u", layerUrl == null ? "" : layerUrl);
            if (!TextUtils.isEmpty(layerParams)) json.put("p", layerParams);
            json.put("x", clickUrl == null ? "" : clickUrl);
            if (!TextUtils.isEmpty(pic)) json.put("pic", pic);
        } catch (Throwable ignored) {
        }
        String b64 = android.util.Base64.encodeToString(json.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8),
                android.util.Base64.NO_WRAP | android.util.Base64.URL_SAFE | android.util.Base64.NO_PADDING);
        return DIR_ID + b64;
    }

    /**
     * 海阔视图里点开一条时交给宿主播放页的 vod_id。
     *
     * <p>与原生列表用的是同一套 {@link #VOD_ID} 编码：播放页拿到它就走 {@link #detailContent}，
     * 由宿主自己展开「线路 + 整页剧集」——于是自动下一集、选集、换线路、续播全部是宿主原生行为，
     * 海阔视图不必自己维护播放队列，也不会因为两边各写一套队列而节奏不一致。
     */
    public static String vodIdOf(String name, String url, String extra, String detailRule, String detailCol, String pic) {
        return encodeStatic(VOD_ID, name, url, extra, detailRule, detailCol, pic);
    }

    private String encode(String prefix, String name, String url, String extra, String findRule, String colType, String pic) {
        return encodeStatic(prefix, name, url, extra, findRule, colType, pic);
    }

    private static String encodeStatic(String prefix, String name, String url, String extra, String findRule, String colType, String pic) {
        JSONObject json = new JSONObject();
        try {
            json.put("n", name == null ? "" : name);
            json.put("u", url == null ? "" : url);
            if (!TextUtils.isEmpty(extra)) json.put("p", extra);
            if (!TextUtils.isEmpty(findRule)) json.put("r", findRule);
            if (!TextUtils.isEmpty(colType)) json.put("c", colType);
            if (!TextUtils.isEmpty(pic)) json.put("pic", pic);
        } catch (Throwable ignored) {
        }
        String b64 = android.util.Base64.encodeToString(json.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8),
                android.util.Base64.NO_WRAP | android.util.Base64.URL_SAFE | android.util.Base64.NO_PADDING);
        return prefix + b64;
    }

    private JSONObject decode(String id) {
        if (TextUtils.isEmpty(id)) return null;
        String body = id.startsWith(DIR_ID) ? id.substring(DIR_ID.length())
                : id.startsWith(VOD_ID) ? id.substring(VOD_ID.length()) : id;
        try {
            String text = new String(android.util.Base64.decode(body,
                    android.util.Base64.NO_WRAP | android.util.Base64.URL_SAFE | android.util.Base64.NO_PADDING),
                    java.nio.charset.StandardCharsets.UTF_8);
            return new JSONObject(text);
        } catch (Throwable e) {
            return null;
        }
    }

    /** hiker 标题里常带列表高亮标记（''""<strong>…），这里只留纯文本。 */
    public static String stripHtml(String text) {
        if (TextUtils.isEmpty(text)) return "";
        String s = text.replace("““””", "").replace("‘‘’’", "").replaceAll("<[^>]+>", "");
        // 阅读类规则的标题几乎都用 &nbsp; 做缩进（目录里的「· 章节名」），不还原会带上实体串
        return decodeEntities(s).replace('\u00a0', ' ').trim();
    }

    /**
     * 还原常见的 HTML 实体。只做「字符引用」这一层，不碰标签结构：
     * {@code &amp;} 必须最后还原，否则 {@code &amp;lt;} 会被解成 {@code <}。
     */
    private static String decodeEntities(String text) {
        if (TextUtils.isEmpty(text)) return "";
        return text.replace("&nbsp;", " ").replace("&ensp;", " ").replace("&emsp;", " ")
                .replace("&quot;", "\"").replace("&#39;", "'").replace("&apos;", "'")
                .replace("&lt;", "<").replace("&gt;", ">")
                .replace("&ldquo;", "“").replace("&rdquo;", "”")
                .replace("&hellip;", "…").replace("&mdash;", "—")
                .replace("&amp;", "&");
    }
}
