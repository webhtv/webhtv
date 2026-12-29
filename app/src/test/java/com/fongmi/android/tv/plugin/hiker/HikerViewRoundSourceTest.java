package com.fongmi.android.tv.plugin.hiker;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * 本轮对照 hiker 本体补齐的几处语义，以及一处看片现场 bug（封面是 HEIC、WebView 解不出来）：
 * <ol>
 *   <li>宿主取图这一层要把 HEIC/HEIF 转成 JPEG（本体走 Glide，能力对不上）；</li>
 *   <li>长按条目要有本体那套菜单（onLongClick），并且「复制链接」不能漏掉 img/url 的取值来源；</li>
 *   <li>翻页判据要认 {@code #autoPage#}（本体 onScrollStateChanged）；</li>
 *   <li>原生通道 {@code firstHeader} 必须随筛选一起进地址。</li>
 * </ol>
 *
 * <p>只做源码断言：这里是编译期无 APK、无设备的静态自证，守住语义不被改回去。
 */
public class HikerViewRoundSourceTest {

    @Test
    public void hostTranscodesHeicCoverForWebView() throws Exception {
        String panel = readSource(Path.of("com", "fongmi", "android", "tv", "plugin", "hiker", "HikerViewPanel.java"));
        assertTrue(panel.contains("HikerImageTranscoder.looksHeif(mime, url)"));
        assertTrue(panel.contains("HikerImageTranscoder.toJpeg(data, url)"));
        assertTrue("转好的字节要回写缓存，否则每滚一屏都重解一次",
                methodBody(panel, "private WebResourceResponse intercept(WebResourceRequest request)")
                        .contains("images.put(url, data);"));

        String api = readSource(Path.of("com", "fongmi", "android", "tv", "server", "webplayer", "WebPlayerApi.java"));
        assertTrue(api.contains("HikerImageTranscoder.looksHeif(mime, target)"));
        // 网页端原来只改写 pic，聚合听书这类把封面写在 img 上的规则会直连图床。
        assertTrue(api.contains("if (isHttp(img)) item.put(\"img\", proxiedPic(img, siteKey, token));"));
        assertTrue(readSource(Path.of("com", "fongmi", "android", "tv", "plugin", "hiker", "HikerImageTranscoder.java"))
                .contains("Bitmap.CompressFormat.JPEG"));
    }

    @Test
    public void longPressMenuFollowsOnLongClick() throws Exception {
        String session = readSession();
        String menu = methodBody(session, "public JSONObject menu(int index)");
        assertTrue(menu.contains("addMenuItem(items, \"open\", \"访问链接\")"));
        assertTrue(menu.contains("addMenuItem(items, \"external\", \"外部打开\")"));
        assertTrue(menu.contains("addMenuItem(items, \"debug\", \"调试数据\")"));
        // 本体 rich_text/long_text 只有「自由复制/调试数据」
        assertTrue(menu.contains("\"copy_text\""));

        String app = readAsset("app.js");
        assertTrue(app.contains("function openMenu(result)"));
        assertTrue(app.contains("call('menu', {index: index})"));
        assertTrue("长按抬起后的 click 必须吞掉", app.contains("Date.now() - menuSuppressAt < 600"));
        assertTrue("返回键先关菜单", methodBody(app, "function backOverlay()").contains("closeMenu();"));
        assertTrue(readAsset("index.html").contains("<div id=\"menu\" class=\"hidden\">"));
        assertTrue(readAsset("style.css").contains("#menu {"));
    }

    @Test
    public void pagingAcceptsAutoPageMarker() throws Exception {
        String load = methodBody(readSession(), "private boolean load(Page page, boolean detail)");
        assertTrue(load.contains("template.contains(\"#autoPage#\")"));
        assertTrue(load.contains("template.contains(\"fypage\")"));
    }

    @Test
    public void nativeChannelPutsFiltersAndFirstHeaderIntoUrl() throws Exception {
        String spider = readSource(Path.of("com", "fongmi", "android", "tv", "plugin", "hiker", "HikerSpider.java"));
        int filter = spider.indexOf("applyFilters(rule, extend, index);");
        int pageUrl = spider.indexOf("String url = classPageUrl(rule, index, page);", filter);
        assertTrue("筛选要在拼地址之前落到 rule 上", filter > 0 && pageUrl > filter);
        String apply = methodBody(spider, "private void applyFilters(ArticleListRule rule, HashMap<String, String> extend, int index)");
        assertTrue(apply.contains("rule.setFirstHeader(dim);"));
        assertFalse("firstHeader 不能写死成分类", apply.contains("rule.setFirstHeader(\"class\")"));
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
