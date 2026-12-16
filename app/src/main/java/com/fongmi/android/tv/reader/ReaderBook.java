package com.fongmi.android.tv.reader;

import java.util.ArrayList;
import java.util.List;

/** 书架里的一本书。本地书用 {@code local://<id>} 做稳定身份。 */
public class ReaderBook {

    public static final String TYPE_LOCAL = "local";
    public static final String TYPE_LEGADO = "legado";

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

    public boolean isLegado() {
        return TYPE_LEGADO.equals(type);
    }

    public String siteKey() {
        return (isLegado() ? "legado://" : "local://") + id;
    }

    public String chapterScheme() {
        return (isLegado() ? "legado://" : "local://") + id + "/";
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
        return out;
    }
}
