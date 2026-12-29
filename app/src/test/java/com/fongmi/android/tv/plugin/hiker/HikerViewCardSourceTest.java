package com.fongmi.android.tv.plugin.hiker;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * 海阔视图的卡片与横幅照本体的 ArticleColTypeEnum 语义落地：
 *
 * <p>本体 {@code getByCode} 认不出某个 col_type 时一律返回 {@code MOVIE_3}——图在上、标题在图下面，
 * 没有整卡高斯模糊、也没有标题压在图上。以前渲染层自己发明了 {@code card_pic_*} 的样式（封面当底色模糊、
 * 标题压图），屏幕上看就是「图糊得看不出内容、字还盖着图」。
 *
 * <p>横幅是规则用 {@code $require("hiker://page/BannerCarousel6")} 塞进来的原生轮播，
 * 渲染层按整宽圆角海报画，不能落到文本兜底里变成一条空白。
 *
 * <p>只做源码断言：编译环境没有 JDK 工具链时，靠它守住这几处语义不被改回去。
 */
public class HikerViewCardSourceTest {

    @Test
    public void unknownColTypeFallsBackToMovie3LikeTheHost() throws Exception {
        String render = readAsset("render.js");
        // 本体 getByCode 兜底：认不出就按 movie_3 画，而且要在取 span 之前换，否则整行占满 60 格。
        assertTrue(render.contains("if (!COLTYPE[t]) t = 'movie_3';"));
        String body = methodBody(render, "function renderOne(item, index, tv)");
        assertTrue(body.indexOf("if (!COLTYPE[t]) t = 'movie_3';") < body.indexOf("var off = offsets(t);"));
    }

    @Test
    public void rendererHasNoInventedBlurOrOverlayCard() throws Exception {
        String render = readAsset("render.js");
        String css = readAsset("style.css");
        // 本体没有 card_pic_* 这套样式，渲染层不许再自己造一套（模糊底图 + 标题压图）。
        assertFalse("render.js 里不该再有 card_pic 的渲染分支", render.contains("card_pic_1"));
        assertFalse("render.js 里不该再有 card_pic 的渲染分支", render.contains("card_pic_3"));
        assertFalse(render.contains("function cardPic("));
        assertFalse(render.contains("renderStack("));
        assertFalse("封面不许做高斯模糊", css.contains("filter: blur"));
        assertFalse(css.contains(".cardpic"));
    }

    @Test
    public void bannerRowsRenderAsFullWidthPoster() throws Exception {
        String render = readAsset("render.js");
        assertTrue(render.contains("if (isBannerRow(item))"));
        // 本体横幅是 $require("hiker://page/BannerCarousel6") → NativeCarousel50.row() 产出的条目：
        // col_type 是 text_center_1（枚举里有的普通类型），轮播数据在 extra.nativeCarousel 里，
        // 所以判横幅必须认这个字段，不能只看 col_type。
        String body = methodBody(render, "function isBannerRow(item)");
        assertTrue(body.contains("if (carouselOf(item)) return true;"));
        assertTrue(body.contains("type.indexOf('carousel') >= 0"));
        assertTrue(body.contains("!COLTYPE[type] && !!imageOf(item) && !titleOf(item)"));
        assertTrue(methodBody(render, "function carouselOf(item)").contains("extra.nativeCarousel"));
        assertTrue(render.contains("out.push(renderBanner(slides))"));
        // 横幅整行独占，图从 spec 的 items 里取（条目自己没有 img），圆角/高度/留白按 spec 落地
        String banner = methodBody(render, "function renderBanner(items)");
        assertTrue(banner.contains("c.items.forEach"));
        assertTrue(banner.contains("offsets('pic_1_full')"));
        assertTrue(banner.contains("spec.fixedHeight"));
        assertTrue(banner.contains("spec.cornerRadius"));
        assertTrue(banner.contains("spec.inset"));
        assertTrue(banner.contains("class=\"banner-card"));
        // 每张自带的 url 交给宿主（本体点轮播就是打开那一张的链接）
        assertTrue(banner.contains("data-url="));
        String css = readAsset("style.css");
        assertTrue(css.contains(".banner-card img {"));
        assertTrue(css.contains("height: var(--bh, auto);"));
        assertTrue(css.contains("border-radius: var(--br, 12px);"));
        assertTrue(css.contains(".banners {"));
    }

    @Test
    public void chipRowKeepsTheLeftRightInsetFromGetItemOffsets() throws Exception {
        String css = readAsset("style.css");
        String wrap = css.substring(css.indexOf(".chipswrap {"), css.indexOf("}", css.indexOf(".chipswrap {")));
        // 本体的左右留白来自 getItemOffsets（header 是 12），chip 行自己写 0 就会顶到屏幕左边
        assertTrue(wrap.contains("var(--ol, 0px)"));
        assertTrue(wrap.contains("var(--or, 0px)"));
        assertFalse("chipswrap 不许把左右留白写死成 0", wrap.contains("6px 0 10px"));
    }

    @Test
    public void transcoderSkipsBytesThatAreAlreadyJpeg() throws Exception {
        String source = readSource(Path.of("com", "fongmi", "android", "tv", "plugin", "hiker", "HikerImageTranscoder.java"));
        String body = methodBody(source, "public static byte[] toJpeg(byte[] data, String url)");
        // 地址后缀像 heic 不代表字节还是 heic：转码结果会回写缓存，再看后缀就会二次解码 + 二次压缩。
        assertTrue(body.contains("if (isJpeg(data)) return null;"));
        assertTrue(body.indexOf("if (isJpeg(data)) return null;") < body.indexOf("inJustDecodeBounds"));
        assertTrue(source.contains("public static boolean isJpeg(byte[] data)"));
    }

    @Test
    public void imageClientUsesTheHostNetworkStack() throws Exception {
        String source = readSource(Path.of("com", "fongmi", "android", "tv", "plugin", "hiker", "HikerViewPanel.java"));
        // 取图必须派生自宿主统一客户端：它带着宿主的 DNS（hosts 映射 / DoH）、代理选择、trust-all 证书。
        // 自己 new 一个裸 OkHttpClient 只走系统 DNS + 系统代理，会跟原生通道、其它图片入口跑出两套结果。
        String body = methodBody(source, "private static OkHttpClient http()");
        assertTrue(body.contains("com.github.catvod.net.OkHttp.client().newBuilder()"));
        assertTrue(body.contains("followRedirects(true)"));
        assertTrue(source.contains("http().newCall(request)"));
    }

    @Test
    public void imageFormatIsSniffedFromBytesNotContentType() throws Exception {
        String source = readSource(Path.of("com", "fongmi", "android", "tv", "plugin", "hiker", "HikerImageTranscoder.java"));
        String panel = readSource(Path.of("com", "fongmi", "android", "tv", "plugin", "hiker", "HikerViewPanel.java"));
        String body = methodBody(panel, "private WebResourceResponse intercept(WebResourceRequest request)");
        // 顺丰视频站（hzlld56）对真图回 text/base64.jpg、text/plain、text/html：
        // 按服务端 Content-Type 判图片就等于把整屏海报判成非图片。本体 Glide 是读字节头定格式的。
        assertTrue(body.contains("HikerImageTranscoder.sniffMime(data)"));
        assertFalse("不许再拿服务端 Content-Type 决定要不要这张图", body.contains("!mime.startsWith(\"image/\")"));
        String sniff = methodBody(source, "public static String sniffMime(byte[] data)");
        assertTrue(sniff.contains("\"image/jpeg\""));
        assertTrue(sniff.contains("\"image/png\""));
        assertTrue(sniff.contains("\"image/webp\""));
        assertTrue(sniff.contains("\"image/heic\""));
    }

    @Test
    public void oneBadImageDoesNotBlacklistTheWholeHost() throws Exception {
        String panel = readSource(Path.of("com", "fongmi", "android", "tv", "plugin", "hiker", "HikerViewPanel.java"));
        String body = methodBody(panel, "private byte[] fetch(String url, String[] mimeOut)");
        // 只有服务端封客户端的份，客户端不该把服务端拉黑：连不上可能就是网络抖动，
        // 同一站别的图（甚至这张图过一会儿）都还能出。
        assertFalse("不许按站点记失败次数/封禁站点", body.contains("hostFails") || body.contains("HOST_FAIL_LIMIT"));
        assertTrue("失败只记这一张图，并且带有效期", body.contains("imageFails"));
        assertTrue(body.contains("IMAGE_FAIL_TTL_MS"));
        assertTrue("站点回了响应但不是图片：只丢这一张", body.contains("badBytes"));
        assertTrue("连接超时不再为同一张图硬等第二轮到超时", body.contains("deadHost = true"));
    }

    @Test
    public void hikerEnvIsInitialisedWhenTheViewOpens() throws Exception {
        String panel = readSource(Path.of("com", "fongmi", "android", "tv", "plugin", "hiker", "HikerViewPanel.java"));
        int init = panel.indexOf("HikerEngine.init(context.getApplicationContext())");
        int attach = panel.indexOf("HikerPageSession.attach(");
        // 直接进海阔视图时原生通道的 Spider.init 还没跑过：不先初始化，规则读 assets/aes.js 就是 404，
        // 顺丰点二级目录直接空页（日志实证 assetString app 未初始化）。
        assertTrue(init >= 0);
        assertTrue("初始化必须赶在会话装载之前", init < attach);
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
