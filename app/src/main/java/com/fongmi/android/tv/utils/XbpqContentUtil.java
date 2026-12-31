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
            String raw = primitive.getAsString() == null ? "" : primitive.getAsString().trim();
            if (raw.isEmpty()) continue;
            // stripHeaders 只用来「判定这一项是不是图片地址」（它会顺手解开 b64: 载荷），
            // 但交出去的必须是原始那一串：漫画图的地址后面挂着 @js= 解密脚本（图是按行打乱的密文），
            // 按 stripHeaders 的结果交出去，脚本就丢了，阅读器只能显示错位的乱码图。
            String head = PictureUtil.stripHeaders(raw);
            if (head.isEmpty()) continue;
            if (!head.startsWith("http://") && !head.startsWith("https://") && !head.startsWith("file://")) continue;
            boolean rawIsUrl = raw.startsWith("http://") || raw.startsWith("https://") || raw.startsWith("file://");
            images.add(rawIsUrl ? raw : head);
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
