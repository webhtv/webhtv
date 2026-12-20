package com.fongmi.android.tv.utils;

import com.fongmi.android.tv.bean.Result;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonPrimitive;

import java.util.ArrayList;
import java.util.List;

/**
 * XBPQ（ad 仓库的 XBPQ spider）阅读内容兼容。
 *
 * <p>XBPQ 的 playerContent 不返回 url，而是把阅读内容放在 {@code content}：
 * 漫画是「图片地址数组」，小说是「已排版的正文文本」。原生 Result 只认 url/playUrl，
 * 不接住这个字段，两类内容都会当成空地址丢掉——所以这里做一次归一化。
 */
public class XbpqContentUtil {

    private XbpqContentUtil() {
    }

    /** 漫画：content 为图片地址数组，返回按顺序的地址列表（无内容时返回空表）。 */
    public static List<String> comicImages(Result result) {
        List<String> images = new ArrayList<>();
        if (result == null) return images;
        JsonElement content = result.getContent();
        if (content == null || !content.isJsonArray()) return images;
        JsonArray array = content.getAsJsonArray();
        for (JsonElement element : array) {
            if (element == null || !element.isJsonPrimitive()) continue;
            JsonPrimitive primitive = element.getAsJsonPrimitive();
            if (!primitive.isString()) continue;
            String url = PictureUtil.stripHeaders(primitive.getAsString());
            if (url.isEmpty()) continue;
            if (!url.startsWith("http://") && !url.startsWith("https://") && !url.startsWith("file://")) continue;
            images.add(url);
        }
        return images;
    }

    /** 小说：content 为正文文本（无内容时返回空串）。 */
    public static String novelText(Result result) {
        if (result == null) return "";
        JsonElement content = result.getContent();
        if (content == null || !content.isJsonPrimitive()) return "";
        JsonPrimitive primitive = content.getAsJsonPrimitive();
        return primitive.isString() ? primitive.getAsString() : "";
    }
}
