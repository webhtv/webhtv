package com.fongmi.android.tv.plugin.hiker;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * 海阔视图的「分类/筛选行」照 hiker 的 ArticleListFragment 落地：
 * initHeaders 在列表页最前面给几行 chip（class / area / year / sort），点哪一项就是
 * onClassClick——换当前维度的取值后重载同一页，不往页面栈里压新页。
 *
 * <p>这里只做源码断言：编译环境没有 JDK 工具链时，靠它守住几处语义不被改回去。
 */
public class HikerViewHeaderSourceTest {

    @Test
    public void openCapturesFullHeaderListsBeforeCollapsingRuleFields() throws Exception {
        String body = methodBody(readSession(), "public JSONObject open()");
        // 本体 instance()：class -> area -> year -> sort 取第一个非空的维度去占 fyAll
        assertTrue(body.contains("captureHeaders(page, rule);"));
        assertTrue(body.contains("page.headerDim = firstHeaderOf(page);"));
        assertTrue(body.contains("applyHeaders(page, rule);"));
        // 先把整份列表抄进页面，再把规则字段改成当前取值：顺序反了 chip 行就只剩一项
        assertTrue(body.indexOf("captureHeaders(page, rule);") < body.indexOf("applyHeaders(page, rule);"));
        String dims = readSource(Path.of("com", "fongmi", "android", "tv", "plugin", "hiker", "HikerPageSession.java"));
        assertTrue(dims.contains("private static final String[] HEADER_DIMS = {\"class\", \"area\", \"year\", \"sort\"};"));
        assertTrue(methodBody(readSession(), "private static String firstHeaderOf(Page page)")
                .contains("HEADER_DIMS"));
    }

    @Test
    public void loadBuildsHeaderRowsForListPagesOnly() throws Exception {
        String body = methodBody(readSession(), "private boolean load(Page page, boolean detail)");
        assertTrue(body.contains("if (detail) page.headers.clear();"));
        assertTrue(body.contains("else fillHeaders(page);"));
        // 装载前把这一页的当前取值写回规则（共用一份规则对象，翻页/刷新会复用它）
        assertTrue(body.contains("if (!detail) applyHeaders(page, page.rule);"));
        String fill = methodBody(readSession(), "private void fillHeaders(Page page)");
        // chip 行用页面里留下的整份列表，不用被覆盖过的规则字段
        assertTrue(fill.contains("page.headerNames[i], page.headerUrls[i], page.headerCurrent[i]"));
        assertFalse("fillHeaders 不许再读规则上的 *_url 字段",
                fill.contains("rule.getClass_url()") || fill.contains("rule.getClass_name()"));
        // 选中态按这一页该维度的当前取值判，不另记状态
        assertTrue(methodBody(readSession(), "private void addHeaderChips(").contains("link.equals(current)"));
    }

    @Test
    public void classSwitchKeepsEveryChipPointingAtItsOwnValue() throws Exception {
        String body = methodBody(readSession(), "private JSONObject openClass(");
        // 切分类只改这一页的当前取值，不再把单值写进规则字段（写进去 chip 行就只剩一项）
        assertTrue(body.contains("inheritHeaders(current, next);"));
        assertTrue(body.contains("next.headerCurrent[dimIndexOf(dim)] = value;"));
        assertTrue(body.contains("applyHeaders(next, rule);"));
        for (String setter : new String[]{"rule.setClass_url(", "rule.setArea_url(",
                "rule.setYear_url(", "rule.setSort_url(", "rule.setFirstHeader("}) {
            assertFalse("openClass 里不许直接把取值写进规则字段：" + setter, body.contains(setter));
        }
        // 缺项不再拿第一项顶：那样三项会指向同一个地址
        String chips = methodBody(readSession(), "private void addHeaderChips(");
        assertTrue(chips.contains("String link = i < us.length ? us[i].trim() : \"\";"));
    }

    @Test
    public void stateSendsHeadersWithNegativeIndexAndKeepsRawIndexes() throws Exception {
        String body = methodBody(readSession(), "public JSONObject state()");
        assertTrue(body.contains("itemJson(page.headers.get(i), -i - 1)"));
        assertTrue(body.contains("itemJson(page.raw.get(i), i)"));
        // 分类行必须在内容之前（本体 headers 排在 dataList 前面）
        assertTrue(body.indexOf("page.headers.get(i)") < body.indexOf("page.raw.get(i)"));
    }

    @Test
    public void clickRoutesNegativeIndexToClassSwitch() throws Exception {
        String body = methodBody(readSession(), "public JSONObject click(int index, String value)");
        int negative = body.indexOf("if (index < 0)");
        assertTrue(negative >= 0);
        assertTrue(body.contains("return openClass(page, page.headers.get(at));"));
        // 负数分支必须在 raw 取条目之前
        assertTrue(negative < body.indexOf("page.raw.get(index)"));
    }

    @Test
    public void openClassReloadsSamePageInsteadOfPushing() throws Exception {
        String body = methodBody(readSession(), "private JSONObject openClass(");
        assertTrue(body.contains("rule.setPage(1);"));
        assertTrue(body.contains("next.url = firstPageUrl(rule);"));
        // 本体换的是同一页：替换栈顶，返回键不留「上一个分类」
        assertTrue(body.contains("stack.pop();"));
        assertTrue(body.contains("stack.push(next);"));
        assertFalse("分类切换不能压新页", body.contains("stack.push(page);"));
    }

    @Test
    public void rendererDrawsHeaderRowWithSelectedChip() throws Exception {
        String render = readAsset("render.js");
        assertTrue(render.contains("if (type === 'header')"));
        assertTrue(render.contains("function renderHeaders(items)"));
        assertTrue(render.contains("var on = extra.selected === true || extra.selected === 'true';"));
        assertTrue(render.contains("' on'"));
        String css = readAsset("style.css");
        assertTrue(css.contains(".chip.on"));
        // 本体 tab_item_selected：浅绿底 + 主色字，不是主色实底白字（实底会让一行看着全选中）
        assertTrue(css.contains("background: var(--chip-on-bg);"));
        assertTrue(css.contains("color: var(--chip-on-fg);"));
        // 分类行左右留白跟海报卡同一档，chip 不能顶到屏幕边
        assertTrue(render.contains("header: [60, 12, 60]"));
    }

    @Test
    public void listPagesGetTheirFirstPageUrlLikeTheHost() throws Exception {
        String source = readSession();
        // 本体取列表一律 parsePageClassUrl(url, page, rule)（hiker:// 伪页走 HttpParser.getFirstPageUrl），
        // fypage 必须换成页码，否则规则拿到的 MY_URL 里还是字面量 "fypage"。
        String open = methodBody(source, "private JSONObject openList(");
        assertTrue(open.contains("listFirstPageUrl("));
        assertTrue(methodBody(source, "private String listFirstPageUrl(String url, ArticleListRule rule)")
                .contains("HttpParser.getFirstPageUrl(url)"));
        assertTrue(methodBody(source, "private String listFirstPageUrl(String url, ArticleListRule rule)")
                .contains("CommonParser.parsePageClassUrl(url, 1, rule)"));
        assertTrue("首页也走同一个函数", methodBody(source, "private String firstPageUrl(ArticleListRule rule)")
                .contains("listFirstPageUrl("));
    }

    @Test
    public void nextPageFailureKeepsPagingInsteadOfLatchingOff() throws Exception {
        String source = readSession();
        // 下一页装载失败（网络挂了 / 脚本报错）和「已经到底」不是一回事：一次抖动就回 canPage=false，
        // 前端把翻页一关就再也翻不动。这里要求保留翻页能力，攒够次数才关。
        String more = methodBody(source, "public JSONObject more()");
        assertTrue(more.contains("page.pageFails++"));
        assertTrue(more.contains("if (page.pageFails >= MAX_NEXT_FAILS)"));
        assertTrue(more.contains("put(retry, \"retry\", true)"));
        assertTrue("失败的下一页不能把规则停在错误页码上", more.contains("page.rule.setPage(page.page);"));
        // 但「脚本跑完、这一页本来就空」（规则常写 `if(MY_PAGE>1){return []}`）是到底，不是失败：
        // 混在一起时收尾页会走 retry，前端弹「下一页没加载出来，稍后再试」，用户点站内切换器就吃一记误报。
        assertTrue("空页要按到底收尾", more.contains("if (!next.loadError)"));
        assertTrue("出错标记由 load 维护", source.contains("page.loadError = true;"));
        assertTrue("空页收尾要清零失败计数并关翻页", more.contains("page.canPage = false;\n                SpiderDebug.log(TAG, \"hikerView more 本页无内容"));
        String js = readAsset("app.js");
        assertTrue(js.contains("result.retry"));
        assertFalse("catch 里不许再把 canPage 打死", methodBody(js, "function more()").contains("state.canPage = false"));
    }

    @Test
    public void scriptResolvedAddressIsDirectAndKeepsEpisodeIndex() throws Exception {
        String source = readSession();
        // ① 视图已经替规则跑完 @lazyRule，拿到的就是取流地址：这个事实要一路带到播放，
        //    否则 /stream/xxx?ts=&sign= 这种没有后缀的音频流会被判成网页（parse=1）去嗅探。
        String play = methodBody(source, "private JSONObject play(String url, String name, int index, boolean fromScript)");
        assertTrue("脚本解析出的 http 地址要按手册语义标直链", play.contains("#isVideo=true#"));
        assertTrue(play.contains("fromScript"));
        String spider = readSource(Path.of("com", "fongmi", "android", "tv", "plugin", "hiker", "HikerSpider.java"));
        String content = methodBody(spider, "public String playerContent(String flag, String id, List<String> vipFlags)");
        assertTrue("isVideo=true 剥之前要先读出来", content.contains("boolean taggedDirect = url.contains(\"#isVideo=true#\");"));
        assertTrue("直链判定要纳入这个标记", content.contains("|| taggedDirect"));
        // ② 没有详情规则时不能把下标写成 -1：queueRequest 靠它认「点的是这一页的哪一集」，
        //    丢了整页剧集与线路就一起丢，播放页只剩一集。
        String detail = methodBody(source, "private JSONObject openDetail(String url, String title, String extra, ArticleList item, boolean fromScript)");
        assertTrue("末层播放必须带上真实下标", detail.contains("indexOfItem(page == null ? null : page.raw, item)"));
        assertFalse("不许再传 -1", detail.contains("return play(url, title, -1);"));
        // ③ 区间行（1-50/51-100…）的当前段名要当线路名
        assertTrue(source.contains("HikerSpider.rangeSegmentName(page.raw)"));
        assertTrue(spider.contains("public static String rangeSegmentName(List<ArticleList> items)"));
    }

    private static String readSession() throws Exception {
        return readSource(Path.of("com", "fongmi", "android", "tv", "plugin", "hiker", "HikerPageSession.java"));
    }

    private static String readSource(Path relative) throws Exception {
        Path moduleRelative = Path.of("src", "main", "java").resolve(relative);
        Path path = Files.exists(moduleRelative) ? moduleRelative : Path.of("app").resolve(moduleRelative);
        return Files.readString(path, StandardCharsets.UTF_8).replace("\r\n", "\n");
    }

    private static String readAsset(String name) throws Exception {
        Path moduleRelative = Path.of("src", "main", "assets", "hiker-view", name);
        Path path = Files.exists(moduleRelative) ? moduleRelative : Path.of("app").resolve(moduleRelative);
        return Files.readString(path, StandardCharsets.UTF_8).replace("\r\n", "\n");
    }

    private static String methodBody(String source, String signature) {
        int start = source.indexOf(signature);
        assertTrue("source is missing " + signature, start >= 0);
        int open = source.indexOf('{', start + signature.length());
        assertTrue("source is missing the body of " + signature, open > start);
        int depth = 0;
        for (int i = open; i < source.length(); i++) {
            char current = source.charAt(i);
            if (current == '{') depth++;
            else if (current == '}' && --depth == 0) return source.substring(start, i + 1);
        }
        throw new AssertionError("unclosed body for " + signature);
    }
}
