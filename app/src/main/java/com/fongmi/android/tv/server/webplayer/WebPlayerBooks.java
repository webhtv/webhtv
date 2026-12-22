package com.fongmi.android.tv.server.webplayer;

import android.text.TextUtils;

import com.fongmi.android.tv.api.SiteApi;
import com.fongmi.android.tv.bean.Result;
import com.fongmi.android.tv.reader.LocalBookContent;
import com.fongmi.android.tv.reader.ReplacePurifier;
import com.fongmi.android.tv.reader.ReaderBook;
import com.fongmi.android.tv.reader.ReaderBookStore;
import com.fongmi.android.tv.reader.ReaderChapter;
import com.fongmi.android.tv.reader.source.LegadoBookService;
import com.github.catvod.crawler.SpiderDebug;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;

import java.util.ArrayList;
import java.util.List;

/**
 * 网播服务的书架数据源：把 App 书架（{@link ReaderBookStore}）里的书给网页端看，
 * 并按需把某一章的正文/图片解析出来。
 *
 * <p>三类书各自走 App 现成链路，网页端不重复实现解析：
 * <ul>
 *   <li>本地书（txt / zip / epub）：{@link LocalBookContent#chapter}</li>
 *   <li>书源书：{@link LegadoBookService#plainChapter}（含离线缓存与迁移）</li>
 *   <li>站源书（漫画/小说线路）：{@link SiteApi#playerContent} 现场解析，
 *       结果按 {@code novel://} / {@code pics://} / XBPQ 的 {@code content} 字段归一化</li>
 * </ul>
 *
 * <p>图片一律带出各自的请求头（{@code @Referer=} / {@code @User-Agent=}），
 * 网页端用 {@code /webplayer/stream} 代理取图，避免防盗链站点直接 403。
 */
public final class WebPlayerBooks {

    private static final String TAG = "webplayer-books";

    private WebPlayerBooks() {
    }

    /** 书架列表：只给网页端展示需要的字段，章节表单独按章取，避免一页塞整本目录。 */
    public static JsonObject list() {
        JsonObject root = new JsonObject();
        JsonArray arr = new JsonArray();
        // 全量 + 按更新时间倒序：和 App 书架同一份视图，不做数量截断。
        for (ReaderBook book : ReaderBookStore.get().all()) {
            if (book == null || TextUtils.isEmpty(book.id)) continue;
            JsonObject o = new JsonObject();
            o.addProperty("id", book.id);
            o.addProperty("title", nvl(book.title));
            o.addProperty("author", nvl(book.author));
            o.addProperty("type", nvl(book.type));
            o.addProperty("cover", nvl(book.cover));
            o.addProperty("intro", nvl(book.intro));
            o.addProperty("chapters", book.chapterCount());
            o.addProperty("chapter", Math.max(0, book.lastChapter));
            o.addProperty("latest", nvl(book.latestChapterTitle));
            arr.add(o);
        }
        root.add("list", arr);
        return root;
    }

    /**
     * 取一章内容。
     *
     * @return 成功时 {@code kind=novel|pics}，失败时只带 {@code error}，由调用方转成 4xx。
     */
    public static JsonObject content(String id, int index) {
        ReaderBook book = ReaderBookStore.get().find(id);
        if (book == null) return error("书不存在");
        int total = book.chapterCount();
        if (total <= 0) return error("这本书没有章节");
        int current = Math.max(0, Math.min(index, total - 1));
        JsonObject out = new JsonObject();
        out.addProperty("id", book.id);
        out.addProperty("title", nvl(book.title));
        out.addProperty("author", nvl(book.author));
        out.addProperty("type", nvl(book.type));
        out.addProperty("current", current);
        out.addProperty("total", total);
        out.add("chapters", chapterNames(book));
        try {
            if (book.isSite()) {
                resolveSite(book, current, out);
            } else if (book.isLegado()) {
                // plainChapter 是原文（缓存也存原文），净化放在这一层做，开关/规则改了下一章立刻生效。
                String text = ReplacePurifier.apply(book, LegadoBookService.plainChapter(book, current));
                out.addProperty("kind", "novel");
                out.addProperty("text", nvl(text));
                out.addProperty("chapterTitle", chapterTitle(book, current));
            } else {
                // 本地书正文由 LocalBookContent.chapter 统一净化，这里不重复处理。
                String text = LocalBookContent.chapter(book, current);
                out.addProperty("kind", "novel");
                out.addProperty("text", nvl(text));
                out.addProperty("chapterTitle", chapterTitle(book, current));
            }
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "content failed id=%s chapter=%d: %s", id, current, e.toString());
            return error("这一章解析失败：" + shortMessage(e));
        }
        return out;
    }

    /** 站源书：优先用打开书时已拿到的正文，否则现场调一次 playerContent。 */
    private static void resolveSite(ReaderBook book, int index, JsonObject out) throws Exception {
        ReaderChapter chapter = book.chapters.get(index);
        if (book.textChapter == index && !TextUtils.isEmpty(book.text)) {
            applyPayload(book.text, chapterTitle(book, index), out);
            purifyNovel(book, out);
            return;
        }
        String url = chapter == null ? "" : chapter.url();
        JsonObject parsed = chapter(nvl(book.sourceId), nvl(book.variable), nvl(url), chapterTitle(book, index));
        if (!parsed.has("kind")) throw new IllegalStateException("章节不是阅读内容");
        copyInto(parsed, out);
        purifyNovel(book, out);
    }

    /** 站点小说正文同样过替换净化；图集（kind=pics）不动，避免把图片 JSON 当正文改坏。 */
    private static void purifyNovel(ReaderBook book, JsonObject out) {
        if (out == null) return;
        JsonElement kind = out.get("kind");
        if (kind == null || !kind.isJsonPrimitive() || !"novel".equals(kind.getAsString())) return;
        JsonElement body = out.get("text");
        if (body == null || !body.isJsonPrimitive()) return;
        out.addProperty("text", ReplacePurifier.apply(book, body.getAsString()));
    }

    /** {@code novel://{json}} / {@code pics://u1&&u2} → 正文或图片。 */
    private static void applyPayload(String raw, String chapterTitle, JsonObject out) {
        String body = nvl(raw).trim();
        int sep = body.indexOf("://");
        String scheme = sep > 0 ? body.substring(0, sep).toLowerCase(java.util.Locale.ROOT) : "";
        if (!scheme.isEmpty()) body = body.substring(sep + 3).trim();
        boolean pics = "pics".equals(scheme) || "manga".equals(scheme);
        if (!body.startsWith("{") && !body.startsWith("[")) {
            // 裸地址列表（pics）或纯文本（novel）
            if (pics) {
                out.addProperty("kind", "pics");
                out.addProperty("chapterTitle", chapterTitle);
                out.add("images", imagesJson(splitImages(body)));
            } else {
                out.addProperty("kind", "novel");
                out.addProperty("text", body);
                out.addProperty("chapterTitle", chapterTitle);
            }
            return;
        }
        try {
            JsonElement element = com.github.catvod.utils.Json.parse(body);
            if (element != null && element.isJsonObject()) {
                JsonObject o = element.getAsJsonObject();
                List<Image> images = objectImages(o);
                if (!images.isEmpty()) {
                    out.addProperty("kind", "pics");
                    out.addProperty("chapterTitle", firstText(o, "title", chapterTitle));
                    out.add("images", imagesJson(images));
                    return;
                }
                String text = objectText(o);
                if (!text.isEmpty()) {
                    out.addProperty("kind", "novel");
                    out.addProperty("text", text);
                    out.addProperty("chapterTitle", firstText(o, "title", chapterTitle));
                    return;
                }
            }
            if (element != null && element.isJsonArray()) {
                List<Image> images = arrayImages(element.getAsJsonArray());
                if (!images.isEmpty()) {
                    out.addProperty("kind", "pics");
                    out.addProperty("chapterTitle", chapterTitle);
                    out.add("images", imagesJson(images));
                    return;
                }
            }
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "payload parse failed: %s", e.toString());
        }
        out.addProperty("kind", pics ? "pics" : "novel");
        out.addProperty("text", body);
        out.addProperty("chapterTitle", chapterTitle);
    }

    private static JsonArray chapterNames(ReaderBook book) {
        JsonArray arr = new JsonArray();
        List<ReaderChapter> chapters = book.chapters;
        if (chapters == null) return arr;
        for (int i = 0; i < chapters.size(); i++) {
            ReaderChapter c = chapters.get(i);
            String name = c == null ? "" : nvl(c.title());
            if (name.isEmpty()) name = "第" + (i + 1) + "章";
            arr.add(name);
        }
        return arr;
    }

    private static String chapterTitle(ReaderBook book, int index) {
        List<ReaderChapter> chapters = book.chapters;
        if (chapters == null || index < 0 || index >= chapters.size()) return "";
        ReaderChapter c = chapters.get(index);
        String name = c == null ? "" : nvl(c.title());
        return name.isEmpty() ? "第" + (index + 1) + "章" : name;
    }

    /**
     * 按站源 + 剧集地址现场解析一条内容：站源书架和网页端直接浏览站源都走这里。
     *
     * <p>返回的 {@code kind} 只会是 {@code novel} / {@code pics}；没有可读内容时返回空对象，
     * 由调用方决定报错还是当视频继续走播放。
     */
    public static JsonObject chapter(String siteKey, String flag, String url, String title) throws Exception {
        JsonObject out = new JsonObject();
        String link = nvl(url).trim();
        if (link.isEmpty()) return out;
        // 剧集地址本身就是一张图（图集站点常见）：不必再问站源。
        if (com.fongmi.android.tv.utils.PictureUtil.isPictureUrl(link)) {
            out.addProperty("kind", "pics");
            out.addProperty("chapterTitle", title);
            JsonArray images = new JsonArray();
            images.add(link);
            out.add("images", images);
            return out;
        }
        Result result = SiteApi.playerContent(nvl(siteKey), nvl(flag), link);
        if (result == null) return out;
        // 文字正文走 content 字段，图片走 content 数组；两者都不在时再看 url 上的阅读协议。
        List<Image> images = contentImages(result);
        String text = contentText(result);
        String realUrl = nvl(result.getRealUrl()).trim();
        if (!images.isEmpty()) {
            out.addProperty("kind", "pics");
            out.addProperty("chapterTitle", title);
            out.add("images", imagesJson(images));
            return out;
        }
        if (!text.isEmpty()) {
            out.addProperty("kind", "novel");
            out.addProperty("text", text);
            out.addProperty("chapterTitle", title);
            return out;
        }
        if (realUrl.startsWith("novel://") || realUrl.startsWith("pics://") || realUrl.startsWith("manga://")) {
            applyPayload(realUrl, title, out);
            return out;
        }
        // 需要二次解析（parse=1 / jx=1）：App 里是交给播放器宿主跑解析链，网页端没有宿主，
        // 就用离线 WebView 自己把页面跑一遍再取正文/图片；取不到就当没有阅读内容。
        if (result.needParse() && realUrl.startsWith("http")) {
            applyPage(realUrl, result.getHeader(), title, out);
            return out;
        }
        return out;
    }

    /** 把解析结果（kind/text/images/chapterTitle）并入目标 JSON。 */
    private static void copyInto(JsonObject from, JsonObject to) {
        for (String key : new String[]{"kind", "text", "chapterTitle"}) {
            JsonElement element = from.get(key);
            if (element != null) to.add(key, element);
        }
        JsonElement images = from.get("images");
        if (images != null) to.add("images", images);
    }

    /**
     * 二次解析兜底：离线 WebView 跑一遍页面，取正文或图片。
     *
     * <p>网页端的阅读进度按令牌单独存（见 WebPlayerApi），这里只取内容，绝不回写书架记录，
     * 否则在网页里翻一章就会把 App 自己的阅读进度改掉。
     */
    private static void applyPage(String url, java.util.Map<String, String> headers, String chapterTitle, JsonObject out) throws Exception {
        JsonObject page = WebPlayerBookPage.extract(com.fongmi.android.tv.App.get(), url, headers, 20_000L);
        if (page == null) throw new IllegalStateException("该章需要二次解析，网页端没能取到内容");
        String text = nvl(oneString(page, "text")).trim();
        JsonArray images = page.getAsJsonArray("images");
        if (images != null && images.size() > 0 && text.length() < 600) {
            out.addProperty("kind", "pics");
            out.addProperty("chapterTitle", chapterTitle);
            out.add("images", images);
            return;
        }
        out.addProperty("kind", "novel");
        out.addProperty("text", text);
        out.addProperty("chapterTitle", chapterTitle);
    }

    private static String oneString(JsonObject o, String key) {
        JsonElement element = o.get(key);
        return element != null && element.isJsonPrimitive() ? element.getAsString() : "";
    }

    private static final class Image {
        final String url;
        final JsonObject headers;

        Image(String url, JsonObject headers) {
            this.url = url;
            this.headers = headers;
        }
    }

    /** {@code url@Referer=...@User-Agent=...} → 地址 + 请求头，网页端交给 /stream 代理。 */
    private static Image parseImage(String raw) {
        if (raw == null) return null;
        String value = raw.trim();
        if (value.isEmpty()) return null;
        JsonObject headers = new JsonObject();
        int ref = value.indexOf("@Referer=");
        if (ref > 0) {
            String referer = value.substring(ref + "@Referer=".length()).trim();
            int nextUa = referer.indexOf("@User-Agent=");
            if (nextUa >= 0) {
                headers.addProperty("User-Agent", referer.substring(nextUa + "@User-Agent=".length()).trim());
                referer = referer.substring(0, nextUa);
            }
            if (!referer.isEmpty()) headers.addProperty("Referer", referer);
            value = value.substring(0, ref);
        } else {
            int ua = value.indexOf("@User-Agent=");
            if (ua > 0) {
                headers.addProperty("User-Agent", value.substring(ua + "@User-Agent=".length()).trim());
                value = value.substring(0, ua);
            }
        }
        value = value.trim();
        if (value.isEmpty()) return null;
        return new Image(value, headers.size() > 0 ? headers : null);
    }

    private static List<Image> splitImages(String body) {
        List<Image> out = new ArrayList<>();
        if (TextUtils.isEmpty(body)) return out;
        for (String part : body.split("&&")) {
            Image image = parseImage(part);
            if (image != null) out.add(image);
        }
        return out;
    }

    private static List<Image> arrayImages(JsonArray array) {
        List<Image> out = new ArrayList<>();
        if (array == null) return out;
        for (JsonElement element : array) {
            if (element == null || !element.isJsonPrimitive()) continue;
            Image image = parseImage(element.getAsString());
            if (image != null) out.add(image);
        }
        return out;
    }

    /** 对象里可能把图片放在 images / pics / data / content 数组里。 */
    private static List<Image> objectImages(JsonObject o) {
        for (String key : new String[]{"images", "pics", "data", "content", "urls"}) {
            JsonElement element = o.get(key);
            if (element == null) continue;
            if (element.isJsonArray()) {
                List<Image> images = arrayImages(element.getAsJsonArray());
                if (!images.isEmpty()) return images;
            } else if (element.isJsonPrimitive() && element.getAsJsonPrimitive().isString()) {
                String value = element.getAsString().trim();
                if (value.startsWith("pics://") || value.startsWith("manga://")) {
                    int sep = value.indexOf("://");
                    List<Image> images = splitImages(value.substring(sep + 3));
                    if (!images.isEmpty()) return images;
                }
            }
        }
        return new ArrayList<>();
    }

    private static String objectText(JsonObject o) {
        for (String key : new String[]{"content", "text", "book", "body", "data", "txt", "chapter", "article"}) {
            JsonElement element = o.get(key);
            if (element == null) continue;
            if (element.isJsonPrimitive() && element.getAsJsonPrimitive().isString()) {
                String value = element.getAsString();
                if (!value.isEmpty()) return value;
            }
            if (element.isJsonArray()) {
                StringBuilder sb = new StringBuilder();
                for (JsonElement line : element.getAsJsonArray()) {
                    if (line == null || !line.isJsonPrimitive()) continue;
                    if (sb.length() > 0) sb.append('\n');
                    sb.append(line.getAsString());
                }
                if (sb.length() > 0) return sb.toString();
            }
        }
        return "";
    }

    private static List<Image> contentImages(Result result) {
        if (result == null) return new ArrayList<>();
        JsonElement content = result.getContent();
        if (content == null || !content.isJsonArray()) return new ArrayList<>();
        return arrayImages(content.getAsJsonArray());
    }

    private static String contentText(Result result) {
        if (result == null) return "";
        JsonElement content = result.getContent();
        if (content == null || !content.isJsonPrimitive()) return "";
        JsonPrimitive primitive = content.getAsJsonPrimitive();
        return primitive.isString() ? primitive.getAsString().trim() : "";
    }

    private static JsonArray imagesJson(List<Image> images) {
        JsonArray arr = new JsonArray();
        for (Image image : images) {
            if (image.headers == null) {
                arr.add(image.url);
                continue;
            }
            JsonObject o = new JsonObject();
            o.addProperty("u", image.url);
            o.add("h", image.headers);
            arr.add(o);
        }
        return arr;
    }

    private static String firstText(JsonObject o, String key, String fallback) {
        JsonElement element = o.get(key);
        if (element != null && element.isJsonPrimitive()) {
            String value = element.getAsString().trim();
            if (!value.isEmpty()) return value;
        }
        return fallback;
    }

    private static JsonObject error(String message) {
        JsonObject o = new JsonObject();
        o.addProperty("error", message);
        return o;
    }

    private static String shortMessage(Throwable e) {
        String message = e == null ? "" : nvl(e.getMessage());
        if (message.length() > 120) message = message.substring(0, 120);
        return message.isEmpty() ? "未知错误" : message;
    }

    private static String nvl(String value) {
        return value == null ? "" : value;
    }
}
