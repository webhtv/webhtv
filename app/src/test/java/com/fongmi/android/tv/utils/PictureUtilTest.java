package com.fongmi.android.tv.utils;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Map;

/**
 * 图集判定与内联请求头解析（纯 JVM 逻辑，避免「图片被当成 15 秒一集」这类回归）。
 */
public class PictureUtilTest {

    @Test
    public void detectsPlainImageUrl() {
        assertTrue(PictureUtil.isPictureUrl("https://a.com/x.jpg"));
        assertTrue(PictureUtil.isPictureUrl("https://a.com/x.JPEG"));
        assertTrue(PictureUtil.isPictureUrl("https://a.com/x.webp?token=1"));
        assertTrue(PictureUtil.isPictureUrl("http://a.com/x.png#from=web"));
        assertTrue(PictureUtil.isPictureUrl("file:///sdcard/x.jpg"));
    }

    @Test
    public void ignoresVideoAndUnsupportedSchemes() {
        assertFalse(PictureUtil.isPictureUrl("https://a.com/x.m3u8"));
        assertFalse(PictureUtil.isPictureUrl("https://a.com/x.mp4"));
        assertFalse(PictureUtil.isPictureUrl("pics://123"));
        assertFalse(PictureUtil.isPictureUrl("https://a.com/ximage"));
        assertFalse(PictureUtil.isPictureUrl(""));
        assertFalse(PictureUtil.isPictureUrl(null));
    }

    @Test
    public void stripsInlineHeaders() {
        String url = "https://a.com/x.jpg@Referer=https://a.com/@User-Agent=test/1.0";
        assertEquals("https://a.com/x.jpg", PictureUtil.stripHeaders(url));
        assertEquals("https://a.com/x.jpg", PictureUtil.stripHeaders("https://a.com/x.jpg"));
        assertEquals("", PictureUtil.stripHeaders(null));
    }

    @Test
    public void parsesInlineHeaders() {
        Map<String, String> headers = PictureUtil.inlineHeaders("https://a.com/x.jpg@Referer=https://a.com/@User-Agent=test/1.0");
        assertEquals("https://a.com/", headers.get("Referer"));
        assertEquals("test/1.0", headers.get("User-Agent"));
        assertTrue(PictureUtil.inlineHeaders("https://a.com/x.jpg").isEmpty());
    }

}
