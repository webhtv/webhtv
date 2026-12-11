package com.fongmi.android.tv.reader;

/** 本地书的一章：标题 + 正文在规范化全文中的字符区间 [start, end)。 */
public record ReaderChapter(String title, int start, int end) {
}
