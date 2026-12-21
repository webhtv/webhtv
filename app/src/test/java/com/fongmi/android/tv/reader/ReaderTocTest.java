package com.fongmi.android.tv.reader;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;

public class ReaderTocTest {

    private static final String FILL = "正文内容".repeat(80);

    @Test
    public void splitsChineseChaptersAndRemovesHeading() {
        String text = "第一章 初见\n" + FILL + "\n\n第二章 再会\n" + FILL + "\n\n番外 后记\n" + FILL;
        List<ReaderChapter> chapters = ReaderToc.parse(text);
        assertEquals(3, chapters.size());
        assertEquals("第一章 初见", chapters.get(0).title());
        assertEquals("第二章 再会", chapters.get(1).title());
        assertEquals("番外 后记", chapters.get(2).title());
        String all = text.substring(chapters.get(0).start(), chapters.get(0).end())
                + text.substring(chapters.get(1).start(), chapters.get(1).end());
        assertTrue(all.contains("正文内容"));
        assertTrue(!all.contains("第一章 初见"));
    }

    @Test
    public void fallsBackToSingleChapterWithoutHeadings() {
        String text = "这是一段没有任何章节标题的长文本。" + FILL + FILL;
        List<ReaderChapter> chapters = ReaderToc.parse(text);
        assertEquals(1, chapters.size());
        assertEquals(0, chapters.get(0).start());
        assertEquals(text.length(), chapters.get(0).end());
    }

    @Test
    public void dropsTableOfContentsCluster() {
        String text = "目录\n第一章 一\n第二章 二\n第三章 三\n第一章 真正\n" + FILL
                + "\n第二章 真正\n" + FILL;
        List<ReaderChapter> chapters = ReaderToc.parse(text);
        assertTrue(chapters.size() >= 2);
        assertTrue(chapters.stream().anyMatch(c -> "第一章 真正".equals(c.title())));
        assertTrue(chapters.stream().anyMatch(c -> "第二章 真正".equals(c.title())));
    }

    @Test
    public void ignoresShortBodyLineMentioningChapter() {
        String text = "第一章 标题\n" + FILL + "\n第一章的写法很常见\n" + FILL;
        List<ReaderChapter> chapters = ReaderToc.parse(text);
        assertEquals(1, chapters.size());
    }

    @Test
    public void decodesUtf8WithBom() {
        byte[] body = "第一章".getBytes(StandardCharsets.UTF_8);
        byte[] bytes = new byte[body.length + 3];
        bytes[0] = (byte) 0xEF;
        bytes[1] = (byte) 0xBB;
        bytes[2] = (byte) 0xBF;
        System.arraycopy(body, 0, bytes, 3, body.length);
        assertEquals("第一章", ReaderText.decode(bytes));
    }
}
