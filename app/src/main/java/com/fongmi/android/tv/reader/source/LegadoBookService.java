package com.fongmi.android.tv.reader.source;

import android.text.TextUtils;

import com.fongmi.android.tv.reader.ReaderBook;
import com.fongmi.android.tv.reader.ReaderBookStore;
import com.fongmi.android.tv.reader.ReaderChapter;
import com.fongmi.android.tv.reader.ReplaceRulePreference;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** 书源业务层：搜索、进源浏览、详情、目录、正文、加书架。 */
public final class LegadoBookService {

    private static final int MAX_CHAPTERS = 20000;

    private LegadoBookService() {
    }

    public static List<BookItem> search(LegadoSource source, String keyword, int page) throws Exception {
        if (source == null) throw new IllegalArgumentException("书源不存在");
        if (TextUtils.isEmpty(source.searchUrl)) throw new IllegalArgumentException("该书源没有搜索地址");
        Request request = buildRequest(source, source.searchUrl, keyword, page);
        LegadoTrace.rule("search-url", source, source.searchUrl, "page=" + page + " url=" + request.url);
        LegadoHttp.Result response = request(source, request);
        LegadoTrace.stage("search-response", source, "len=" + response.body.length() + " url=" + response.url);
        Page pageData = new Page(response.body, Jsoup.parse(response.body), response.url);
        List<BookItem> books = parseList(source, pageData, source.searchRules(), keyword, page, true, "search");
        LegadoTrace.stage("search-result", source, "books=" + books.size());
        return books;
    }

    public static List<BookItem> explore(LegadoSource source, String categoryUrl, int page) throws Exception {
        if (source == null) throw new IllegalArgumentException("书源不存在");
        if (TextUtils.isEmpty(categoryUrl)) throw new IllegalArgumentException("该书源没有浏览地址");
        String category = categoryUrl;
        if (isJsRule(category)) {
            category = LegadoJs.eval(jsBody(category), source, null, source.url, null, "", page, "");
        }
        // 和 Legado AnalyzeUrl 一致：分类地址同样可能带 POST 参数，页号由规则模板替换。
        Request request = buildRequest(source, category, "", page);
        String url = LegadoHttp.resolve(source.url, request.url);
        LegadoTrace.rule("explore-url", source, categoryUrl, "page=" + page + " url=" + url);
        LegadoHttp.Result response = request(source, request);
        LegadoTrace.stage("explore-response", source, "len=" + response.body.length() + " url=" + response.url);
        Page pageData = new Page(response.body, Jsoup.parse(response.body), response.url);
        // Legado BookList：只有浏览规则为空时才借用搜索规则；写了浏览规则但结果为空，
        // 不再自行重试搜索规则，而是按 Legado 把当前页当详情页解析。
        LegadoSource.RuleSet rules = source.exploreRules();
        boolean borrowed = TextUtils.isEmpty(rules.bookList);
        if (borrowed) {
            rules = source.searchRules();
        }
        List<BookItem> books = parseList(source, pageData, rules, "", page, false,
                borrowed ? "explore-search-rules" : "explore");
        LegadoTrace.stage("explore-result", source, "books=" + books.size());
        return books;
    }

    public static List<Category> categories(LegadoSource source) {
        List<Category> out = new ArrayList<>();
        if (source == null || TextUtils.isEmpty(source.exploreUrl)) return out;
        String raw = source.exploreUrl.replace("\r", "\n").trim();
        // Legado 的 exploreUrl 经常是 @js 表达式：JS 里拼分类数组或请求分类页。
        // 以前直接按 &&/换行切文本，会把 "function getUrl(...)" 这类代码切成“分类”，点进去自然 404。
        boolean jsRule = isJsRule(raw);
        LegadoTrace.rule("categories", source, source.exploreUrl, "type=" + (jsRule ? "js" : "text"));
        if (jsRule) {
            raw = LegadoJs.eval(jsBody(raw), source, null, source.url, null, "", 1, "").trim();
            LegadoTrace.stage("categories-js", source, "len=" + raw.length() + " out=" + raw);
            // 防御：JS 没返回值时可能拿到函数源码或 undefined/null，不能当分类列表继续切分。
            if (TextUtils.isEmpty(raw) || raw.startsWith("function ") || raw.startsWith("function(")
                    || raw.contains("=>") || "undefined".equals(raw) || "null".equals(raw)) {
                LegadoTrace.stage("categories-js-invalid", source, "out=" + raw);
                return out;
            }
        }
        // 新版 Legado 允许 exploreUrl 直接写 JSON 数组/对象；先按 JSON 解析。
        if (raw.startsWith("[") || raw.startsWith("{")) {
            try {
                collectExplore(JsonParser.parseString(raw), out, source);
                LegadoTrace.stage("categories-json", source, "count=" + out.size());
            } catch (Throwable e) {
                LegadoTrace.fail("categories-json", source, "exploreUrl", e);
            }
            return out;
        }
        for (String group : raw.split("&&|\\n")) {
            String item = group == null ? "" : group.trim();
            if (item.isEmpty()) continue;
            String name = "";
            String url = item;
            int split = item.indexOf("::");
            if (split > 0) {
                name = item.substring(0, split).trim();
                url = item.substring(split + 2).trim();
            }
            if (TextUtils.isEmpty(url)) continue;
            addCategory(out, name, url, source);
        }
        LegadoTrace.stage("categories-result", source, "count=" + out.size() + " first=" + (out.isEmpty() ? "" : out.get(0).name + " " + out.get(0).url));
        return out;
    }

    private static void collectExplore(JsonElement element, List<Category> out, LegadoSource source) {
        if (element == null || element.isJsonNull()) return;
        if (element.isJsonArray()) {
            for (JsonElement child : element.getAsJsonArray()) collectExplore(child, out, source);
        } else if (element.isJsonObject()) {
            JsonObject object = element.getAsJsonObject();
            String name = first(text(object, "name"), text(object, "title"), text(object, "group"));
            String url = first(text(object, "url"), text(object, "link"));
            if (!TextUtils.isEmpty(url)) addCategory(out, name, url, source);
            // 兼容 {group:[{name,url}]} / {data:[...]} 这类包装。
            for (String key : new String[]{"list", "data", "groups", "items", "children"}) {
                JsonElement child = object.get(key);
                if (child != null && (child.isJsonArray() || child.isJsonObject())) collectExplore(child, out, source);
            }
        }
    }

    private static String text(JsonObject object, String key) {
        JsonElement element = object == null ? null : object.get(key);
        if (element == null || element.isJsonNull()) return "";
        return element.isJsonPrimitive() ? element.getAsString() : "";
    }

    private static void addCategory(List<Category> out, String name, String url, LegadoSource source) {
        String cleanUrl = url == null ? "" : url.trim();
        if (TextUtils.isEmpty(cleanUrl)) return;
        for (Category category : out) {
            if (cleanUrl.equals(category.url)) return;
        }
        String cleanName = name == null ? "" : name.trim();
        if (TextUtils.isEmpty(cleanName)) cleanName = fallbackCategoryName(cleanUrl, out.size() + 1, source);
        // 很多源把分类名留空或都写成“浏览”，直接显示会变成一长排同名标签；同名时补序号。
        if (hasCategoryName(out, cleanName)) cleanName = cleanName + " " + (out.size() + 1);
        out.add(new Category(cleanName, cleanUrl));
    }

    private static boolean hasCategoryName(List<Category> out, String name) {
        for (Category category : out) {
            if (category != null && name.equals(category.name)) return true;
        }
        return false;
    }

    private static String fallbackCategoryName(String url, int index, LegadoSource source) {
        try {
            String absolute = LegadoHttp.resolve(source == null ? "" : source.url, url);
            android.net.Uri uri = android.net.Uri.parse(absolute);
            String host = uri.getHost();
            if (!TextUtils.isEmpty(host)) return host;
        } catch (Throwable ignore) {
        }
        return "分类 " + index;
    }

    public static ReaderBook findShelf(LegadoSource source, BookItem item) {
        if (source == null || item == null || TextUtils.isEmpty(item.bookUrl)) return null;
        return ReaderBookStore.get().find(shelfId(source, item));
    }

    private static String shelfId(LegadoSource source, BookItem item) {
        return LegadoSource.hash(source.id() + "|" + item.bookUrl);
    }

    /**
     * 只抓详情和目录，不落书架。搜索结果/浏览列表点进来先走这里；
     * 是否收藏由用户在详情页决定，阅读过不等于收藏。
     */
    public static BookDetail loadDetail(LegadoSource source, BookItem item) throws Exception {
        if (source == null || item == null || TextUtils.isEmpty(item.bookUrl)) {
            throw new IllegalArgumentException("书籍地址为空");
        }
        Page detail = page(source, item.bookUrl);
        Detail info = parseDetail(source, detail, item);
        // 详情解析出的分类/字数回填到条目上，详情页换源、再次进入都能直接显示，不用重解析。
        item.kind = info.kind;
        item.wordCount = info.wordCount;
        String tocUrl = TextUtils.isEmpty(info.tocUrl) ? item.bookUrl : info.tocUrl;
        List<ReaderChapter> chapters = toc(source, item, tocUrl, detail, info);
        if (chapters.isEmpty()) {
            // Legado BookChapterList 对空目录抛 TocEmptyException；不能把“0 章”当成正常详情页。
            throw new IllegalStateException("目录为空，书源目录规则可能不兼容");
        }
        LegadoTrace.stage("detail", source, "name=" + info.name + " toc=" + tocUrl + " chapters=" + chapters.size());

        ReaderBook book = new ReaderBook();
        book.type = ReaderBook.TYPE_LEGADO;
        book.id = shelfId(source, item);
        book.sourceId = source.id();
        book.bookUrl = item.bookUrl;
        book.tocUrl = tocUrl;
        book.title = first(info.name, item.name, "未命名");
        book.author = first(info.author, item.author);
        book.cover = first(info.coverUrl, item.coverUrl);
        book.intro = first(info.intro, item.intro);
        book.latestChapterTitle = first(info.lastChapter, item.lastChapter);
        book.variable = info.variable;
        book.format = "legado";
        book.updatedAt = System.currentTimeMillis();
        book.chapters = chapters;
        book.lastChapter = 0;
        // 书架里已有的同一本书：目录/变量/详情可能是旧版本留下的残缺数据（例如只有 1 章、
        // 正文缓存是 ""），每次详情成功都必须整本刷新，只保留阅读进度。
        ReaderBook existing = ReaderBookStore.get().find(book.id);
        if (existing != null) {
            existing.bookUrl = book.bookUrl;
            existing.tocUrl = book.tocUrl;
            existing.variable = book.variable;
            existing.title = book.title;
            existing.author = book.author;
            existing.cover = book.cover;
            existing.intro = book.intro;
            existing.latestChapterTitle = book.latestChapterTitle;
            existing.chapters = chapters;
            existing.lastChapter = Math.max(0, Math.min(existing.lastChapter, chapters.size() - 1));
            existing.updatedAt = book.updatedAt;
            ReaderBookStore.get().upsert(existing);
            return new BookDetail(existing, chapters);
        }
        return new BookDetail(book, chapters);
    }

    /** 把已经加载好的详情/目录落书架，不再重复请求源站。 */
    public static ReaderBook saveToShelf(ReaderBook book) {
        if (book == null || TextUtils.isEmpty(book.id)) throw new IllegalArgumentException("书目为空");
        if (book.chapters == null || book.chapters.isEmpty()) throw new IllegalStateException("目录为空，书源规则可能不兼容");
        ReaderBookStore.get().upsert(book);
        return book;
    }

    public static ReaderBook addToShelf(LegadoSource source, BookItem item) throws Exception {
        ReaderBook existing = findShelf(source, item);
        if (existing != null) return existing;
        return saveToShelf(loadDetail(source, item).book);
    }

    public static String chapterContent(ReaderBook book, int index) throws Exception {
        if (book == null || index < 0 || index >= book.chapterCount()) throw new IllegalArgumentException("章节不存在");
        // 阅读侧请求打标记：整本缓存的循环会在这里让路，避免和读者抢同一个书源站点
        ReaderCacheSession.beginRead();
        try {
            return chapterContentLocked(book, index);
        } finally {
            ReaderCacheSession.endRead();
        }
    }

    private static String chapterContentLocked(ReaderBook book, int index) throws Exception {
        String plain = plainChapter(book, index);
        if (blankContent(plain)) throw new IllegalStateException("正文为空:chapter_" + index);
        return renderChapter(book, plain);
    }

    /**
     * 取一章的纯文本（缓存格式）。顺序：v4 缓存 → 迁移 v3 旧缓存 → 联网抓取。
     *
     * <p>缓存键只有「书 id + 章节序号」，与 Legado 一致，不带规则指纹：替换净化在读取时做，
     * 所以改规则既不换键也不作废缓存。旧格式缓存就地转换后写回新格式，不重新联网拉取。</p>
     */
    public static String plainChapter(ReaderBook book, int index) throws Exception {
        String cached = LegadoOfflineCache.read(book.id, index);
        if (!blankContent(cached)) return cached;
        // v3 存的是逐段 <p> 的 HTML：转成纯文本就等价于新格式（简繁已转换、行已 trim），可以无损迁移。
        String prev = LegadoOfflineCache.readPrev(book.id, index);
        if (!blankContent(prev)) {
            String plain = htmlToPlain(prev);
            if (!blankContent(plain)) {
                LegadoOfflineCache.write(book.id, index, plain);
                LegadoOfflineCache.dropPrev(book.id, index);
                android.util.Log.d("TV-legado", "cache-migrated index=" + index + " len=" + plain.length());
                return plain;
            }
        }
        String content = downloadChapter(book, index);
        LegadoOfflineCache.write(book.id, index, content);
        return content;
    }

    /** 旧缓存 HTML → 纯文本：<br> 变换行、去标签、还原实体，再逐行 trim、丢空行、用换行连接。 */
    private static String htmlToPlain(String html) {
        String text = legadoText(html).replace("\r\n", "\n").replace('\r', '\n');
        StringBuilder out = new StringBuilder();
        for (String line : text.split("\n")) {
            String value = trimIndent(line);
            if (value.isEmpty()) continue;
            if (out.length() > 0) out.append('\n');
            out.append(value);
        }
        return out.toString();
    }

    /** 联网抓一章正文，返回缓存格式（纯文本，一段一行）：源站取正文 → 简繁转换 → 去全角缩进。 */
    public static String downloadChapter(ReaderBook book, int index) throws Exception {
        if (book == null || index < 0 || index >= book.chapterCount()) throw new IllegalArgumentException("章节不存在");
        String base = book.bookUrl;
        String tag = ":chapter_" + index;
        ReaderChapter readerChapter = book.chapters.get(index);
        if (readerChapter == null) throw new IllegalArgumentException("章节不存在");
        String nextChapterUrl = index + 1 < book.chapterCount() ? book.chapters.get(index + 1).url() : null;
        LegadoSource source = LegadoSourceStore.get().find(book.sourceId);
        if (source == null) throw new IllegalStateException("书源已删除");
        if (TextUtils.isEmpty(readerChapter.url())) throw new IllegalArgumentException("章节地址为空");
        String absoluteChapterUrl = LegadoHttp.resolve(base, readerChapter.url());
        LegadoHttp.Result response = LegadoHttp.fetchResult(source, absoluteChapterUrl, "GET", null, null);
        LegadoTrace.stage("content-response", source, "len=" + response.body.length() + " " + tag);
        io.legado.app.data.entities.BookSource bookSource = LegadoMapper.source(source);
        io.legado.app.data.entities.Book logicBook = LegadoMapper.book(source,
                book.title == null ? "" : book.title,
                book.author == null ? "" : book.author,
                base);
        logicBook.setTocUrl(book.tocUrl == null ? "" : book.tocUrl);
        if (!TextUtils.isEmpty(book.variable)) logicBook.setVariable(book.variable);
        io.legado.app.data.entities.BookChapter chapter = buildChapter(book, readerChapter, absoluteChapterUrl, index);
        String next = TextUtils.isEmpty(nextChapterUrl) ? null : LegadoHttp.resolve(base, nextChapterUrl);
        String raw = LegadoFlowFacade.content(bookSource, logicBook, chapter, absoluteChapterUrl, response.url, response.body, next);
        LegadoTrace.stage("content-raw", source, "len=" + (raw == null ? 0 : raw.length())
                + " head=" + (raw == null ? "" : raw.substring(0, Math.min(24, raw.length()))).replace("\n", "\\n")
                + " url=" + absoluteChapterUrl);
        if (TextUtils.isEmpty(raw)) throw new IllegalStateException("正文为空" + tag);
        io.legado.app.help.book.BookContent processed = io.legado.app.help.book.ContentProcessor
                // 原版作用域匹配的是书源地址 origin（bookSourceUrl），不是内部 id。
                .get(logicBook.getName(), source.url)
                // useReplace=false：替换净化不在这里做，改到读取渲染时（renderChapter）。
                .getContent(logicBook, chapter, raw, false, false,
                        LegadoFlowFacade.chineseConverterType() != 0, false);
        // 缓存只存纯文本（一段一行，行首无缩进），渲染（缩进 + <p>）留到读取时，见 renderChapter。
        String plain = plainText(processed.getContents());
        LegadoTrace.stage("content-result", source, "len=" + plain.length() + " " + tag);
        if (blankContent(plain)) throw new IllegalStateException("正文为空" + tag);
        return plain;
    }

    /** 原版段落列表 → 纯文本：去掉 ContentProcessor 加的全角缩进，一段一行。 */
    private static String plainText(java.util.List<String> paragraphs) {
        if (paragraphs == null || paragraphs.isEmpty()) return "";
        StringBuilder out = new StringBuilder();
        for (String value : paragraphs) {
            String paragraph = trimIndent(value == null ? "" : value.replace("\r\n", "\n").replace('\r', '\n'));
            if (paragraph.isEmpty()) continue;
            if (out.length() > 0) out.append('\n');
            out.append(paragraph);
        }
        return out.toString();
    }

    /**
     * 读取时渲染：先按 Legado 的顺序做替换净化（作用在纯文本整串上，逐行 trim 后再替换），
     * 再切段、给统一缩进、逐段包 <p>。
     */
    private static String renderChapter(ReaderBook book, String plain) {
        String text = plain;
        if (ReplaceRulePreference.isEnabled(book.siteKey())) {
            LegadoSource source = LegadoSourceStore.get().find(book.sourceId);
            if (source != null) {
                String applied = LegadoFlowFacade.applyContentReplaceRules(text,
                        book.title == null ? "" : book.title, source.url);
                LegadoTrace.stage("content-replace", source, "in=" + text.length()
                        + " out=" + (applied == null ? 0 : applied.length()));
                if (applied != null) text = applied;
            }
        }
        return legadoContentHtml(splitParagraphs(text));
    }

    /** 净化后可能增删换行，所以切段放在净化之后，与 Legado「先整串替换、再逐行成段」一致。 */
    private static java.util.List<String> splitParagraphs(String text) {
        java.util.List<String> out = new java.util.ArrayList<>();
        if (text == null) return out;
        for (String line : text.replace("\r\n", "\n").replace('\r', '\n').split("\n")) {
            String value = trimIndent(line);
            if (!value.isEmpty()) out.add(value);
        }
        return out;
    }

    private static io.legado.app.data.entities.BookChapter buildChapter(ReaderBook readerBook,
            ReaderChapter readerChapter, String absoluteChapterUrl, int index) {
        io.legado.app.data.entities.BookChapter chapter = new io.legado.app.data.entities.BookChapter();
        chapter.setUrl(absoluteChapterUrl);
        chapter.setTitle(readerChapter.title() == null ? "" : readerChapter.title());
        chapter.setBookUrl(readerBook.bookUrl == null ? "" : readerBook.bookUrl);
        chapter.setBaseUrl(absoluteChapterUrl);
        chapter.setIndex(index);
        // 章节变量（目录规则 put 的）原版 BookContent 要用。
        if (!TextUtils.isEmpty(readerChapter.variable())) chapter.setVariable(readerChapter.variable());
        return chapter;
    }

    private static final java.util.regex.Pattern LEGADO_IMG = java.util.regex.Pattern.compile("<img[^>]*>", java.util.regex.Pattern.CASE_INSENSITIVE);

    /** 段落统一缩进（两个全角空格），与 Legado `ReadBookConfig.paragraphIndent` 同值。 */
    private static final String PARAGRAPH_INDENT = "\u3000\u3000";

    /** 去掉首尾空白：普通空白、全角空格 U+3000、不换行空格 U+00A0、BOM。段内换行保留。 */
    private static String trimIndent(String value) {
        int start = 0;
        int end = value.length();
        while (start < end && isBlankChar(value.charAt(start))) start++;
        while (end > start && isBlankChar(value.charAt(end - 1))) end--;
        return value.substring(start, end);
    }

    private static boolean isBlankChar(char c) {
        return c <= 0x20 || c == '\u3000' || c == '\u00A0' || c == '\uFEFF';
    }

    /**
     * 原版 BookContent 给的是逐段文本（HtmlFormatter.formatKeepImg 只保留 <img>）。
     * 一段对应阅读页的一段：逐段包 <p>，段内换行（少数站点正文带 <br> 归一后留下的 \n）转成 <br/>。
     */
    private static String legadoContentHtml(java.util.List<String> paragraphs) {
        if (paragraphs == null || paragraphs.isEmpty()) return "";
        StringBuilder out = new StringBuilder();
        for (String value : paragraphs) {
            if (TextUtils.isEmpty(value)) continue;
            String paragraph = value.replace("\r\n", "\n").replace('\r', '\n');
            // 缩进统一由这里给，不依赖原文有没有缩进：先去干净首尾空白（含全角空格 U+3000、
            // 不换行空格 U+00A0），再统一前缀两个全角空格，与 Legado 逐行 trim 后统一缩进的效果一致。
            paragraph = trimIndent(paragraph);
            if (TextUtils.isEmpty(paragraph)) continue;
            out.append("<p>");
            out.append(PARAGRAPH_INDENT);
            java.util.regex.Matcher matcher = LEGADO_IMG.matcher(paragraph);
            int last = 0;
            while (matcher.find()) {
                out.append(escapeHtml(paragraph.substring(last, matcher.start())));
                out.append(matcher.group());
                last = matcher.end();
            }
            out.append(escapeHtml(paragraph.substring(last)).replace("\n", "<br/>"));
            out.append("</p>");
        }
        return out.toString();
    }

    private static String escapeHtml(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    private static String legadoText(String value) {
        if (TextUtils.isEmpty(value)) return "";
        if (value.indexOf('<') < 0 && value.indexOf('&') < 0) return value.trim();
        Document doc = Jsoup.parseBodyFragment(value);
        doc.select("script,style,iframe,noscript,object,embed").remove();
        for (Element br : doc.select("br")) br.replaceWith(new org.jsoup.nodes.TextNode("\n"));
        for (Element block : doc.select("p,div,section,article,blockquote,h1,h2,h3,h4,h5,h6,li,tr")) {
            block.appendText("\n");
        }
        String text = doc.body() == null ? "" : doc.body().wholeText();
        text = org.jsoup.parser.Parser.unescapeEntities(text, false)
                .replace('\u00A0', ' ')
                .replace('\u3000', ' ');
        text = text.replaceAll("[\\t ]+", " ").replaceAll(" *\\n *", "\n").replaceAll("\\n{3,}", "\n\n");
        return text.trim();
    }

    private static String trimContent(String value) {
        return value == null ? "" : value.trim();
    }

    private static boolean blankContent(String value) {
        if (TextUtils.isEmpty(value)) return true;
        String plain = value.replaceAll("<[^>]+>", "")
                .replace("&nbsp;", " ")
                .replace("\u00A0", " ")
                .replace("\u3000", " ")
                .trim();
        // 旧版本会把只剩引号的“正文”（两个引号）写进缓存，这种必须当成空白重拉。
        plain = plain.replace("&quot;", "")
                .replaceAll("[\\s\"'`\u2018\u2019\u201C\u201D\u300C\u300D\u300E\u300F\uFF02]", "");
        if (plain.isEmpty()) return !value.toLowerCase(java.util.Locale.ROOT).contains("<img");
        return false;
    }

    private static List<ReaderChapter> toc(LegadoSource source, BookItem item, String tocUrl, Page detail, Detail info) throws Exception {
        Page page;
        if (tocUrl.equals(item.bookUrl)) {
            page = detail;
        } else {
            page = page(source, tocUrl);
        }
        // 原版 BookChapterList：目录列表、nextTocUrl、多卷、倒序、去重、formatJs 全部由它处理。
        io.legado.app.data.entities.BookSource bookSource = LegadoMapper.source(source);
        io.legado.app.data.entities.Book book = LegadoMapper.book(source, item.name, item.author, item.bookUrl);
        book.setTocUrl(tocUrl);
        if (!TextUtils.isEmpty(info.variable)) book.setVariable(info.variable);
        List<io.legado.app.data.entities.BookChapter> chapters =
                LegadoFlowFacade.chapters(bookSource, book, tocUrl, page.url, page.raw);
        // 目录标题也过一遍替换净化：规则勾了"作用于标题"才进 titleReplaceRules（原版 ContentProcessor 同一套筛选）。
        java.util.List<io.legado.app.data.entities.ReplaceRule> titleRules =
                io.legado.app.help.book.ContentProcessor.get(book.getName(), source.url).getTitleReplaceRules();
        boolean useReplace = ReplaceRulePreference.isEnabled("legado://" + shelfId(source, item));
        List<ReaderChapter> out = new ArrayList<>();
        for (io.legado.app.data.entities.BookChapter chapter : chapters) {
            if (chapter == null || TextUtils.isEmpty(chapter.getTitle())) continue;
            String url = LegadoHttp.resolve(page.url, chapter.getUrl());
            // 原版章节名净化：去换行 + 简繁转换 + 标题替换（chineseConvert 与原版一样默认开）。
            String displayTitle = chapter.getDisplayTitle(titleRules, useReplace, true).trim();
            if (TextUtils.isEmpty(displayTitle)) displayTitle = chapter.getTitle().trim();
            // BookChapterList 会把章节级变量、baseUrl、index 都算好，原样带走，正文规则要用。
            out.add(new ReaderChapter(displayTitle, 0, 0, url,
                    chapter.getVariable() == null ? "" : chapter.getVariable()));
            if (out.size() >= MAX_CHAPTERS) break;
        }
        LegadoTrace.stage("toc", source, "chapters=" + out.size() + " toc=" + tocUrl);
        return out;
    }

    private static Detail parseDetail(LegadoSource source, Page page, BookItem item) {
        io.legado.app.data.entities.BookSource bookSource = LegadoMapper.source(source);
        io.legado.app.data.entities.Book book = LegadoMapper.book(source,
                item == null ? "" : item.name,
                item == null ? "" : item.author,
                item == null ? page.url : item.bookUrl);
        // 原版从搜索进入详情时，Book 自带搜索结果的最新章节；BookInfo 只有 ruleBookInfo.lastChapter 非空才覆盖。
        book.setLatestChapterTitle(item == null ? "" : item.lastChapter);
        // 原版从搜索/发现进入详情时，Book 已带列表规则解析出的分类和字数，BookInfo 只在规则非空时覆盖。
        if (item != null) {
            if (!TextUtils.isEmpty(item.kind)) book.setKind(item.kind);
            if (!TextUtils.isEmpty(item.wordCount)) book.setWordCount(item.wordCount);
        }
        if (item != null && !TextUtils.isEmpty(item.variable)) book.setVariable(item.variable);
        book = LegadoFlowFacade.detail(bookSource, book, page.url, page.url, page.raw, true);
        Detail detail = new Detail();
        detail.name = first(book.getName(), item == null ? "" : item.name);
        detail.author = first(book.getAuthor(), item == null ? "" : item.author);
        detail.coverUrl = first(book.getCoverUrl(), item == null ? "" : item.coverUrl);
        detail.intro = first(book.getIntro(), item == null ? "" : item.intro);
        // Legado BookInfo：kind 由 analyzeRule.getStringList(kind) 拼逗号，wordCount 原样 trim；
        // 详情规则没配这两项时沿用列表规则解析出来的值。
        detail.kind = first(book.getKind(), item == null ? "" : item.kind);
        detail.wordCount = first(book.getWordCount(), item == null ? "" : item.wordCount);
        detail.lastChapter = first(book.getLatestChapterTitle(), item == null ? "" : item.lastChapter);
        detail.tocUrl = TextUtils.isEmpty(book.getTocUrl()) ? page.url : book.getTocUrl();
        // BookInfo 规则里 put 的变量（签名、时间戳等）也要带给目录请求，否则目录地址会缺参。
        detail.variable = book.getVariable();
        LegadoTrace.rule("detail-info", source, source.bookInfoRules().name, "name=" + detail.name + " toc=" + detail.tocUrl);
        return detail;
    }

    private static String shortValue(Object value) {
        if (value == null) return "null";
        String text = String.valueOf(value).replace('\n', ' ').trim();
        return text.length() > 160 ? text.substring(0, 160) + "..." : text;
    }

    private static List<BookItem> parseList(LegadoSource source, Page page, LegadoSource.RuleSet rules,
                                           String keyword, int pageNo, boolean search, String stage) {
        // Legado BookList：先看 bookUrlPattern，命中说明当前地址已经是详情页，只产出一条。
        if (search && source != null && !TextUtils.isEmpty(source.bookUrlPattern)) {
            try {
                if (page.url.matches(source.bookUrlPattern)) {
                    LegadoTrace.rule(stage + "-detail-page", source, source.bookUrlPattern, "url=" + page.url);
                    BookItem one = detailAsItem(source, page, keyword, pageNo, stage);
                    if (one != null) return java.util.Collections.singletonList(one);
                }
            } catch (Throwable ignore) {
            }
        }
        LegadoRule.Context ctx = page.ctx(source, page.url, keyword, pageNo);
        // 关键：Legado AnalyzeRule.setContent(body) 收到的是原始响应。JSON 源必须让
        // AnalyzeByJSonPath 读原文；先 Jsoup.parse 会把 JSON 包成 HTML，$.data 必然为空。
        LegadoRule.Session session = new LegadoRule.Session(page.raw, ctx);
        String listRule = rules.bookList == null ? "" : rules.bookList;
        boolean reverse = false;
        if (listRule.startsWith("-")) {
            reverse = true;
            listRule = listRule.substring(1);
        }
        if (listRule.startsWith("+")) listRule = listRule.substring(1);
        List<Object> nodes = session.nodes(listRule);
        LegadoTrace.rule(stage + "-bookList", source, listRule, "nodes=" + nodes.size());
        if (nodes.isEmpty()) {
            // Legado BookList：只有没配置 bookUrlPattern 时才把当前页当详情页解析；
            // 配置了详情页匹配却仍为空，说明这个地址不是详情页，不能硬造一条结果。
            if (!TextUtils.isEmpty(source.bookUrlPattern)) {
                LegadoTrace.rule(stage + "-bookList-empty", source, listRule, "pattern set, no fallback");
                return new ArrayList<>();
            }
            LegadoTrace.rule(stage + "-bookList-empty", source, listRule, "no node, parse as detail");
            BookItem one = detailAsItem(source, page, keyword, pageNo, stage);
            return one == null ? new ArrayList<>() : java.util.Collections.singletonList(one);
        }
        // 与 Legado BookList 一致：规则在整页内容上拆分一次，再对每个列表项求值。
        java.util.List<io.legado.app.model.analyzeRule.AnalyzeRule.SourceRule> nameRules = session.split(rules.name);
        java.util.List<io.legado.app.model.analyzeRule.AnalyzeRule.SourceRule> bookUrlRules = session.split(rules.bookUrl);
        java.util.List<io.legado.app.model.analyzeRule.AnalyzeRule.SourceRule> authorRules = session.split(rules.author);
        java.util.List<io.legado.app.model.analyzeRule.AnalyzeRule.SourceRule> coverRules = session.split(rules.coverUrl);
        java.util.List<io.legado.app.model.analyzeRule.AnalyzeRule.SourceRule> introRules = session.split(rules.intro);
        java.util.List<io.legado.app.model.analyzeRule.AnalyzeRule.SourceRule> kindRules = session.split(rules.kind);
        java.util.List<io.legado.app.model.analyzeRule.AnalyzeRule.SourceRule> wordCountRules = session.split(rules.wordCount);
        java.util.List<io.legado.app.model.analyzeRule.AnalyzeRule.SourceRule> lastRules = session.split(rules.lastChapter);
        java.util.List<io.legado.app.model.analyzeRule.AnalyzeRule.SourceRule> timeRules = session.split(rules.updateTime);
        List<BookItem> out = new ArrayList<>();
        for (Object node : nodes) {
            // 同一列表内复用同一个规则会话，bookList 规则里的 @put 变量对子规则继续有效。
            session.setContent(node);
            String name = session.string(nameRules);
            if (TextUtils.isEmpty(name)) {
                LegadoTrace.rule(stage + "-name-empty", source, rules.name, "node=" + nodePreview(node));
                continue;
            }
            String bookUrl = session.string(bookUrlRules);
            // Legado：bookUrl 为空时回退列表页地址，由详情页规则继续解析。
            if (TextUtils.isEmpty(bookUrl)) bookUrl = page.url;
            BookItem item = new BookItem();
            item.name = name.trim();
            item.bookUrl = LegadoHttp.resolve(page.url, bookUrl);
            item.author = session.string(authorRules);
            item.coverUrl = session.string(coverRules);
            item.coverUrl = LegadoHttp.resolve(page.url, item.coverUrl);
            item.intro = legadoText(session.string(introRules));
            List<String> kinds = session.strings(kindRules);
            item.kind = TextUtils.join(",", kinds);
            item.wordCount = session.string(wordCountRules);
            item.lastChapter = session.string(lastRules);
            item.updateTime = session.string(timeRules);
            item.sourceId = source.id();
            item.sourceName = source.displayName();
            item.variable = session.variables();
            out.add(item);
            if (out.size() <= 3) LegadoTrace.rule(stage + "-item", source, rules.name, "name=" + item.name + " url=" + item.bookUrl);
            if (out.size() <= 3) LegadoTrace.rule(stage + "-bookUrl", source, rules.bookUrl, "url=" + item.bookUrl);
            if (out.size() >= 1000) break;
        }
        if (reverse) java.util.Collections.reverse(out);
        // Legado BookList 用 LinkedHashSet 去重；同一本书在推荐位重复出现时不能重复出卡。
        java.util.LinkedHashMap<String, BookItem> unique = new java.util.LinkedHashMap<>();
        for (BookItem item : out) {
            String key = TextUtils.isEmpty(item.bookUrl) ? item.name : item.bookUrl;
            if (!unique.containsKey(key)) unique.put(key, item);
        }
        return new ArrayList<>(unique.values());
    }

    /** 列表规则为空时按详情页解析；这是 Legado BookList 的兜底，不是 webhtv 自造。 */
    private static BookItem detailAsItem(LegadoSource source, Page page, String keyword, int pageNo, String stage) {
        BookItem seed = new BookItem();
        seed.bookUrl = page.url;
        seed.sourceId = source.id();
        seed.sourceName = source.displayName();
        Detail info = parseDetail(source, page, seed);
        if (TextUtils.isEmpty(info.name)) {
            LegadoTrace.rule(stage + "-detail-empty", source, source.bookInfoRules().name, "url=" + page.url);
            return null;
        }
        BookItem item = new BookItem();
        item.name = info.name;
        item.author = info.author;
        item.bookUrl = page.url;
        item.coverUrl = info.coverUrl;
        item.intro = info.intro;
        item.kind = info.kind;
        item.wordCount = info.wordCount;
        item.lastChapter = info.lastChapter;
        item.sourceId = source.id();
        item.sourceName = source.displayName();
        return item;
    }

    private static String nodePreview(Object node) {
        if (node == null) return "null";
        if (node instanceof Element) return shorten(((Element) node).outerHtml(), 240);
        return shorten(String.valueOf(node), 240);
    }

    private static Page page(LegadoSource source, String url) throws Exception {
        LegadoHttp.Result response = LegadoHttp.fetchResult(source, url, "GET", null, null);
        LegadoTrace.stage("page", source, "len=" + response.body.length() + " url=" + response.url);
        return new Page(response.body, Jsoup.parse(response.body), response.url);
    }

    private static LegadoHttp.Result request(LegadoSource source, Request request) throws Exception {
        String url = LegadoHttp.resolve(source == null ? "" : source.url, request.url);
        return LegadoHttp.fetchResult(source, url, request.method, request.body, request.contentType);
    }

    /** 解析 searchUrl 里可选的 POST 参数：url,{"method":"POST","body":"..."}。 */
    private static Request buildRequest(LegadoSource source, String template, String keyword, int page) {
        String url = template == null ? "" : template.trim();
        if (isJsRule(url)) {
            url = LegadoJs.eval(jsBody(url), source, null,
                    source == null ? "" : source.url, null, keyword, page, "").trim();
        }
        String options = "";
        int at = url.indexOf(",{");
        if (at < 0) at = url.indexOf(", {");
        if (at > 0) {
            options = url.substring(at + 1).trim();
            url = url.substring(0, at).trim();
        }
        Request request = new Request();
        request.method = "GET";
        request.url = templateUrl(url, keyword, page, source == null ? "" : source.url);
        if (!TextUtils.isEmpty(options)) {
            try {
                com.google.gson.JsonObject object = com.google.gson.JsonParser.parseString(options).getAsJsonObject();
                if (object.has("method")) request.method = object.get("method").getAsString();
                if (object.has("body")) request.body = templateUrl(object.get("body").getAsString(), keyword, page, source == null ? "" : source.url);
                if (object.has("headers") && object.get("headers").isJsonObject()) {
                    com.google.gson.JsonObject headers = object.getAsJsonObject("headers");
                    if (headers.has("Content-Type")) request.contentType = headers.get("Content-Type").getAsString();
                }
            } catch (Throwable ignore) {
            }
        }
        return request;
    }

    private static String templateUrl(String value, String keyword, int page, String baseUrl) {
        String key = keyword == null ? "" : keyword;
        String encoded = LegadoJsApi.urlEncodeStatic(key);
        String url = replacePageList(value == null ? "" : value, page);
        url = url.replace("{{key}}", encoded)
                .replace("{{searchKey}}", encoded)
                .replace("{{page}}", String.valueOf(Math.max(1, page)))
                .replace("{page}", String.valueOf(Math.max(1, page)))
                .replace("{{key64}}", LegadoJsApi.base64Static(key))
                .replace("{{baseUrl}}", baseUrl == null ? "" : baseUrl);
        return url.trim();
    }

    /**
     * Legado AnalyzeUrl 的 <a,b,c> 是“按页取 URL 片段”，不是 URL 字面量。
     * 腐小说等源的分类地址写成 /xiandai/<,list_{{page}}.html>：
     * 第 1 页取空串 -> /xiandai/，第 2 页才取 list_2.html。
     * webhtv 以前把尖括号原样发出去，服务器直接 404。
     */
    private static String replacePageList(String value, int page) {
        String url = value == null ? "" : value;
        java.util.regex.Matcher matcher = java.util.regex.Pattern.compile("<(.*?)>").matcher(url);
        StringBuffer out = new StringBuffer();
        while (matcher.find()) {
            String[] pages = matcher.group(1).split(",", -1);
            String picked = pages[Math.min(Math.max(1, page), pages.length) - 1].trim();
            matcher.appendReplacement(out, java.util.regex.Matcher.quoteReplacement(picked));
        }
        matcher.appendTail(out);
        return out.toString();
    }

    private static String replacePage(String url, int page) {
        return (url == null ? "" : url)
                .replace("{{page}}", String.valueOf(Math.max(1, page)))
                .replace("{page}", String.valueOf(Math.max(1, page)));
    }

    private static boolean isJsRule(String rule) {
        if (rule == null) return false;
        String value = rule.trim();
        return value.startsWith("@js:") || value.startsWith("@JS:") || value.startsWith("<js>");
    }

    private static String jsBody(String rule) {
        String value = rule == null ? "" : rule.trim();
        if (value.startsWith("@js:") || value.startsWith("@JS:")) return value.substring(4);
        if (value.startsWith("<js>") && value.endsWith("</js>")) return value.substring(4, value.length() - 5);
        return value;
    }

    private static String shorten(String value, int max) {
        if (value == null) return "";
        String text = value.replaceAll("\\s+", " ").trim();
        return text.length() <= max ? text : text.substring(0, max);
    }

    private static String first(String... values) {
        for (String value : values) if (!TextUtils.isEmpty(value)) return value.trim();
        return "";
    }

    /**
     * 字数统一成带单位的中文：站点给的纯数字按 1 万换“万字”保留一位小数，不足一万按“字”；
     * 已经带单位（万/千/字）的原样保留，不去猜原文含义。
     */
    public static String formatWordCount(String raw) {
        if (TextUtils.isEmpty(raw)) return "";
        String value = raw.trim();
        // 站点自带单位（“45万字”“12千字”等）原样沿用，不重复换算
        if (value.matches(".*[万千字亿].*")) return value;
        String digits = value.replaceAll("[^0-9]", "");
        if (digits.isEmpty() || digits.length() > 12) return value;
        long count;
        try {
            count = Long.parseLong(digits);
        } catch (Throwable e) {
            return value;
        }
        if (count >= 10000L) {
            double wan = count / 10000d;
            String text = String.format(java.util.Locale.US, wan >= 100 ? "%.0f" : "%.1f", wan);
            if (text.endsWith(".0")) text = text.substring(0, text.length() - 2);
            return text + "万字";
        }
        return count + "字";
    }

    /** 列表/详情统一的信息行：字数在前、类型在后，和 Legado 的信息顺序一致。 */
    public static String metaLine(String wordCount, String kind) {
        String words = formatWordCount(wordCount);
        String kinds = kind == null ? "" : kind.replaceAll("[,\\s]+", " · ").trim();
        if (TextUtils.isEmpty(words)) return kinds;
        if (TextUtils.isEmpty(kinds)) return words;
        return words + " · " + kinds;
    }

    /**
     * 类型排序：连载/完结状态提到最前，紧跟在字数后面，其余分类按站点原顺序。
     * 站点常把状态混在分类里（如“都市,玄幻,连载”），直接照排会把状态甩到末尾。
     */
    public static String formatKind(String kind) {
        if (TextUtils.isEmpty(kind)) return "";
        java.util.List<String> parts = new java.util.ArrayList<>();
        for (String part : kind.split("[,\\s]+")) {
            String value = part.trim();
            if (!value.isEmpty() && !parts.contains(value)) parts.add(value);
        }
        java.util.List<String> state = new java.util.ArrayList<>();
        java.util.List<String> others = new java.util.ArrayList<>();
        for (String part : parts) {
            if (part.contains("连载") || part.contains("完结") || part.contains("完本")) state.add(part);
            else others.add(part);
        }
        java.util.List<String> ordered = new java.util.ArrayList<>(state);
        ordered.addAll(others);
        return TextUtils.join(" · ", ordered);
    }

    private static java.util.Map<String, String> bookMap(BookItem item, String title, String url) {
        java.util.Map<String, String> map = new java.util.LinkedHashMap<>();
        map.put("name", title == null ? "" : title);
        map.put("bookUrl", url == null ? "" : url);
        if (item != null) {
            map.put("author", item.author == null ? "" : item.author);
            map.put("intro", item.intro == null ? "" : item.intro);
            map.put("kind", item.kind == null ? "" : item.kind);
        }
        putUrlVars(map, url);
        return map;
    }

    /**
     * 很多源在列表的 bookUrl 规则里 java.put('bid', ...)，详情 init 再 java.get('bid')。
     * webhtv 的列表与详情不是同一次脚本调用，必须从 bookUrl 把常用 id 还原到书籍上下文，
     * 否则详情会拿到上一本书的 bid，目录接口就返回别的书/空目录。
     */
    private static void putUrlVars(java.util.Map<String, String> map, String url) {
        if (TextUtils.isEmpty(url)) return;
        java.util.regex.Matcher path = java.util.regex.Pattern.compile("/bid/([^/?#]+)").matcher(url);
        if (path.find()) map.put("bid", path.group(1));
        java.util.regex.Matcher query = java.util.regex.Pattern.compile(
                "(?:^|[?&])(bookId|bid|novelId|bookid|id)=([^&#]+)",
                java.util.regex.Pattern.CASE_INSENSITIVE).matcher(url);
        while (query.find()) {
            String key = query.group(1);
            if (TextUtils.isEmpty(map.get(key))) map.put(key, query.group(2));
        }
    }

    public static final class Category {
        public final String name;
        public final String url;

        public Category(String name, String url) {
            this.name = name;
            this.url = url;
        }

        @Override
        public String toString() {
            return name;
        }
    }

    public static final class BookItem {
        public String name = "";
        public String author = "";
        public String bookUrl = "";
        public String coverUrl = "";
        public String intro = "";
        public String kind = "";
        /** 书籍字数：Legado BookList/BookInfo 的 wordCount 规则原样字符串（站点常带“万字”）。 */
        public String wordCount = "";
        public String lastChapter = "";
        public String updateTime = "";
        public String sourceId = "";
        public String sourceName = "";
        /** 列表规则里 put 出来的变量，详情/目录/正文的模板要用它。 */
        public String variable = "";
    }

    public static final class BookDetail {
        public final ReaderBook book;
        public final List<ReaderChapter> chapters;

        BookDetail(ReaderBook book, List<ReaderChapter> chapters) {
            this.book = book;
            this.chapters = chapters == null ? new ArrayList<>() : chapters;
        }
    }

    private static final class Detail {
        String name = "";
        String author = "";
        String coverUrl = "";
        String intro = "";
        String kind = "";
        String wordCount = "";
        String tocUrl = "";
        String lastChapter = "";
        String variable = "";
    }

    private static final class Request {
        String url = "";
        String method = "GET";
        String body = "";
        String contentType = "";
    }

    private static final class Page {
        final String raw;
        final Document doc;
        final String url;

        Page(String raw, Document doc, String url) {
            this.raw = raw == null ? "" : raw;
            this.doc = doc == null ? Jsoup.parse("") : doc;
            this.url = url == null ? "" : url;
        }

        LegadoRule.Context ctx(LegadoSource source, String bookUrl) {
            return ctx(source, bookUrl, "", 1);
        }

        LegadoRule.Context ctx(LegadoSource source, String bookUrl, String keyword, int pageNo) {
            java.util.Map<String, String> book = new java.util.LinkedHashMap<>();
            book.put("bookUrl", bookUrl == null ? "" : bookUrl);
            putUrlVars(book, bookUrl);
            return new LegadoRule.Context(source, raw, url, book, keyword, pageNo);
        }
    }
}
