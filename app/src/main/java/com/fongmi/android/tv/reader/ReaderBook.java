package com.fongmi.android.tv.reader;

import java.util.ArrayList;
import java.util.List;

/** 书架里的一本书。本地书用 {@code local://<id>} 做稳定身份。 */
public class ReaderBook {

    public static final String TYPE_LOCAL = "local";
    public static final String TYPE_LEGADO = "legado";
    /** 站点小说：章节就是该线路的集，正文按章向站点解析。 */
    public static final String TYPE_SITE = "site";

    public String id;
    public String type = TYPE_LOCAL;
    public String sourceId = "";
    public String bookUrl = "";
    public String tocUrl = "";
    /** 书源搜索/详情规则 put 出来的变量，重开书后目录与正文模板仍需要它。 */
    public String variable = "";
    public String intro = "";
    public String title;
    public String author = "";
    /** 书源详情/搜索给出的最新章节标题，不是阅读进度 lastChapter。 */
    public String latestChapterTitle = "";
    public String path = "";
    public String entry = "";
    public String format = "";
    /** {@link #format} 取值之一：正文按章分散在 zip 条目里（见 {@link #isZipDir()}）。 */
    public static final String FORMAT_ZIPDIR = "zipdir";
    public String cover = "";
    public long size;
    public long updatedAt;
    public int lastChapter;
    public int lastAnchor;
    public int lastTotal;
    public int cachedChapters;
    public long cachedAt;
    public long cacheBytes;
    public List<ReaderChapter> chapters = new ArrayList<>();
    /** EPUB 每个章节对应的 zip 条目路径；其他格式为空。 */
    public List<String> epubEntries = new ArrayList<>();
    /** 站点小说：打开这本书时已经拿到的那一章正文（一章即全本的站点常见）。 */
    public String text = "";
    /** {@link #text} 属于第几章（-1 表示没有）。 */
    public int textChapter = -1;

    public boolean isLegado() {
        return TYPE_LEGADO.equals(type);
    }

    public boolean isSite() {
        return TYPE_SITE.equals(type);
    }

    /**
     * ZIP 里的子文件夹导入成的书：一本小说的正文分散在压缩包内的多个条目里，
     * 每一章对应一个条目（条目名存在 {@link ReaderChapter#variable()}）。
     */
    public boolean isZipDir() {
        return FORMAT_ZIPDIR.equals(format);
    }

    public String siteKey() {
        return prefix() + id;
    }

    public String chapterScheme() {
        return prefix() + id + "/";
    }

    private String prefix() {
        return isLegado() ? "legado://" : (isSite() ? "site://" : "local://");
    }

    public int chapterIndex(String chapterUrl) {
        if (chapterUrl == null) return -1;
        if (chapterUrl.startsWith(chapterScheme())) {
            try {
                return Integer.parseInt(chapterUrl.substring(chapterScheme().length()));
            } catch (Throwable ignore) {
            }
        }
        return -1;
    }

    public String vodId() {
        return id;
    }

    public int chapterCount() {
        return chapters == null ? 0 : chapters.size();
    }

    /** 落盘前在锁内做的轻量快照，避免后台 Gson 序列化期间还占着书架锁。 */
    public ReaderBook copy() {
        ReaderBook out = new ReaderBook();
        out.id = id;
        out.type = type;
        out.sourceId = sourceId;
        out.bookUrl = bookUrl;
        out.tocUrl = tocUrl;
        out.variable = variable;
        out.intro = intro;
        out.title = title;
        out.author = author;
        out.latestChapterTitle = latestChapterTitle;
        out.path = path;
        out.entry = entry;
        out.format = format;
        out.cover = cover;
        out.size = size;
        out.updatedAt = updatedAt;
        out.lastChapter = lastChapter;
        out.lastAnchor = lastAnchor;
        out.lastTotal = lastTotal;
        out.cachedChapters = cachedChapters;
        out.cachedAt = cachedAt;
        out.cacheBytes = cacheBytes;
        out.chapters = chapters == null ? new ArrayList<>() : new ArrayList<>(chapters);
        out.epubEntries = epubEntries == null ? new ArrayList<>() : new ArrayList<>(epubEntries);
        out.text = text == null ? "" : text;
        out.textChapter = textChapter;
        return out;
    }
}
