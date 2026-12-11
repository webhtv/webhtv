package com.fongmi.android.tv.reader;

import java.util.ArrayList;
import java.util.List;

/** 书架里的一本书。本地书用 {@code local://<id>} 做稳定身份。 */
public class ReaderBook {

    public static final String TYPE_LOCAL = "local";

    public String id;
    public String type = TYPE_LOCAL;
    public String title;
    public String author = "";
    public String path = "";
    public String entry = "";
    public String format = "";
    public String cover = "";
    public long size;
    public long updatedAt;
    public int lastChapter;
    public int lastAnchor;
    public int lastTotal;
    public List<ReaderChapter> chapters = new ArrayList<>();
    /** EPUB 每个章节对应的 zip 条目路径；其他格式为空。 */
    public List<String> epubEntries = new ArrayList<>();

    public String siteKey() {
        return "local://" + id;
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
        out.title = title;
        out.author = author;
        out.path = path;
        out.entry = entry;
        out.format = format;
        out.cover = cover;
        out.size = size;
        out.updatedAt = updatedAt;
        out.lastChapter = lastChapter;
        out.lastAnchor = lastAnchor;
        out.lastTotal = lastTotal;
        out.chapters = chapters == null ? new ArrayList<>() : new ArrayList<>(chapters);
        out.epubEntries = epubEntries == null ? new ArrayList<>() : new ArrayList<>(epubEntries);
        return out;
    }
}
