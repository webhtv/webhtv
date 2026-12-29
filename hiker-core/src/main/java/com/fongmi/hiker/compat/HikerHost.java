package com.fongmi.hiker.compat;

import android.text.TextUtils;

import java.util.Map;

/**
 * JS API 里那些必须由宿主出手的动作（弹加载、复制、刷页、条目增删改、WebView 抓取）的桥。
 *
 * <p>hiker 原来靠 EventBus 往界面发事件；本模块没有界面层，所以统一收口成一个可注册的
 * {@link Sink}。宿主不注册时只写调试日志，不抛异常、不阻塞解析——规则里调了也只会"没反应"，
 * 不会把整页解析带崩。
 */
public final class HikerHost {

    /** 宿主需要实现的能力；未实现的方法留空即可。 */
    public interface Sink {
        /** showLoading / hideLoading。show=false 时 text 为 null。 */
        void loading(boolean show, String text);

        /** $.copy(text)：拷到剪贴板。 */
        void copy(String text);

        /**
         * 页面级信息回调：type = {@code title}/{@code pic}/{@code lastChapterRule}。
         * 对应 hiker 的 SetPageTitleEvent / SetPagePicEvent / SetPageLastChapterRuleEvent。
         */
        void pageMeta(String type, String value);

        /**
         * 翻页类交互：action = {@code refresh}（value=true/false）、{@code back}（value=true/false）、
         * {@code refreshWebView}（value=url）、{@code refreshX5Height}（value=desc）。
         */
        void ui(String action, String value);

        /** 用 WebView 取网页最终源码（$.fetchCodeByWebView）；不支持可返回空串。 */
        String fetchByWebView(String url, Map<String, Object> options);
    }

    /** 条目增删改查（$.addItemBefore / $.deleteItem / $._findItem …）的宿主实现。 */
    public interface ItemBridge {
        /** 返回单条条目的 JSON，找不到返回空串。 */
        String findItem(String id);

        /** 返回同类条目数组 JSON，找不到返回 "[]"。 */
        String findItemsByCls(String cls);

        /**
         * 落库。
         *
         * @param action ADD/UPDATE/DELETE
         * @param anchorId 参照条目 id（add 用）
         * @param after true=插到 anchorId 之后
         * @param cls deleteItemByCls 用
         * @param json 条目或条目数组 JSON；delete 时为 null
         */
        void modify(String action, String anchorId, boolean after, String cls, String json);
    }

    /** 规则库访问（hiker 原来走 LitePal；webhtv 的规则存在站点目录里，由宿主提供）。 */
    public interface RuleBridge {
        /** 按标题取规则 JSON（原样字符串），没有返回 null。 */
        String jsonByTitle(String title);

        /** 全部规则的 JSON 字符串列表。 */
        java.util.List<String> allJson();

        /** 回写某条规则的 storage 字段（$.setItem / $.clearItem 用）。 */
        boolean saveStorage(String title, String storage);
    }

    private static volatile Sink sink;
    private static volatile ItemBridge items;
    private static volatile RuleBridge rules;

    private HikerHost() {
    }

    public static void setSink(Sink value) {
        sink = value;
    }

    public static void setItemBridge(ItemBridge bridge) {
        items = bridge;
    }

    public static void setRuleBridge(RuleBridge bridge) {
        rules = bridge;
    }

    /**
     * 宿主 WebView 能力桥：hiker-core 在独立模块，不能反向依赖 app 里的 WebView 实现，
     * 所以 fetchCodeByWebView / executeWebRule 通过这个接口转到宿主。
     */
    public interface WebBridge {
        /** 加载页面取源码；blockRules 是加载过程中要拦截的链接片段，checkJs 非空时只有它返回非空才取源码。 */
        String html(String url, java.util.Map<String, String> headers, java.util.List<String> blockRules, long timeoutMs, String checkJs);

        /** 加载页面后反复执行 js，直到返回非空（hiker 的 executeWebRule）。 */
        String eval(String url, java.util.Map<String, String> headers, java.util.List<String> blockRules, long timeoutMs, String js, long intervalMs);
    }

    /** 宿主本地代理桥：startProxyServer 生成的地址必须由宿主真实监听，所以基地址来自宿主。 */
    /**
     * 规则要界面能力的地方：确认框、下拉选择、二维码、扫码，以及 hiker 的动作链接（toast:// 等）。
     * 都由宿主在自己线程/自己的 Activity 上实现，引擎只转交参数。
     */
    public interface UiBridge {
        /** 手册 confirm({title,content,confirm,cancel})：两个回调都是 js 字符串。 */
        void confirm(String json);

        /** 手册 showSelectOptions({title,options,col,js})。 */
        void selectOptions(String json);

        /** 手册 createQRCode(text, showInput)。 */
        void qrCode(String text, boolean showInput);

        /** 手册 startQRScanPage()。 */
        void scanPage();

        /** 执行一条动作链接（toast:// / copy:// / share:// / refreshPage …），返回是否已处理。 */
        boolean runAction(String url);
    }

    public interface ProxyBridge {
        /** 返回代理服务基地址，形如 http://127.0.0.1:9978/hiker/m3u8（宿主服务未起来时返回空串）。 */
        String base();
    }

    /**
     * 文件类 JS API 的宿主能力：{@code createQRCodeToFile}、{@code shareDirectory}、{@code getEpub*}。
     *
     * <p>这几件事都要 Android 侧的位图编码、系统分享、epub 解包，hiker-core 里没有这些，
     * 所以按手册语义在宿主实现，引擎只做参数转换。返回值约定与海阔一致：
     * 成功给结果（路径/JSON/正文），失败给 {@code toast://} 说明。
     */
    public interface FileBridge {
        /** 手册 createQRCodeToFile(text)：生成二维码图片，返回 {@code file://} 绝对路径。 */
        String qrCodeToFile(String text);

        /** 手册 shareDirectory(path, name)：把目录打包成 zip 并交给系统分享。 */
        void shareDirectory(String path, String name);

        /** 手册 getEpubChapters(path)：章节列表 JSON（字段对齐 BookChapter：title/url/index）。 */
        String epubChapters(String path);

        /** 手册 getEpubContent0(path, chapter)：章节正文。 */
        String epubContent(String path, String chapter);

        /** 手册 getEpubMetadata(path)：元信息 JSON。 */
        String epubMetadata(String path);
    }

    private static volatile FileBridge files;

    public static void setFileBridge(FileBridge bridge) {
        files = bridge;
    }

    public static FileBridge files() {
        return files;
    }

    private static volatile WebBridge web;
    private static volatile ProxyBridge proxy;

    public static void setWebBridge(WebBridge bridge) {
        web = bridge;
    }

    public static void setProxyBridge(ProxyBridge bridge) {
        proxy = bridge;
    }

    private static volatile UiBridge ui;
    private static volatile PlayBridge play;

    /**
     * 播放桥：手册 {@code refreshVideoUrl(url, reset)} —— 规则自己算出新地址后，
     * 让宿主把「当前这一集」换成新地址继续播，而不是重新解析整页。
     *
     * <p>宿主实现见 app 侧 {@code HikerPlay}：两端播放页复用已有的「换 Result 保进度」链路，
     * {@code reset=false} 时保持播放位置。
     */
    public interface PlayBridge {
        /**
         * @param url     新的播放地址（已剥掉 {@code @headers=} 等后缀）
         * @param headers 地址自带的请求头（规则写 {@code @headers={…}} 时非空）
         * @param reset   手册语义：{@code true} 从 0 重播，{@code false} 保持当前进度
         * @return 是否已接管；false 表示当前没有可接管的播放
         */
        boolean refresh(String url, java.util.Map<String, String> headers, boolean reset);
    }

    public static void setPlayBridge(PlayBridge bridge) {
        play = bridge;
    }

    public static PlayBridge play() {
        return play;
    }

    public static void setUiBridge(UiBridge bridge) {
        ui = bridge;
    }

    public static UiBridge ui() {
        return ui;
    }

    public static WebBridge web() {
        return web;
    }

    public static ProxyBridge proxy() {
        return proxy;
    }

    public static ItemBridge items() {
        return items;
    }

    public static RuleBridge rules() {
        return rules;
    }

    public static void loading(boolean show, String text) {
        if (sink == null) {
            log("loading", "show=%s text=%s", show, text);
            return;
        }
        sink.loading(show, text);
    }

    public static void copy(String text) {
        if (TextUtils.isEmpty(text)) return;
        if (sink == null) {
            log("copy", "len=%d", text.length());
            return;
        }
        sink.copy(text);
    }

    public static void pageMeta(String type, String value) {
        if (sink == null) {
            log("pageMeta", "%s=%s", type, value);
            return;
        }
        sink.pageMeta(type, value);
    }

    public static void ui(String action, String value) {
        if (sink == null) {
            log("ui", "%s=%s", action, value);
            return;
        }
        sink.ui(action, value);
    }

    public static String fetchByWebView(String url, Map<String, Object> options) {
        if (sink == null) {
            HikerLog.w("fetchCodeByWebView 无宿主实现，返回空：%s", url);
            return "";
        }
        String result = sink.fetchByWebView(url, options);
        return result == null ? "" : result;
    }

    private static void log(String method, String format, Object... args) {
        // 先把明细格式化掉再套外层模板：直接把 args 数组当参数传进去会因为占位符数量不符
        // 触发 MissingFormatArgumentException，整行只剩 "HikerHost.%s 无宿主实现…"，查不出是哪个方法。
        String detail;
        try {
            detail = format == null ? "" : (args == null || args.length == 0 ? format : String.format(format, args));
        } catch (Throwable e) {
            detail = format == null ? "" : format;
        }
        HikerLog.w("HikerHost.%s 无宿主实现，已忽略：%s", method, detail);
    }
}
