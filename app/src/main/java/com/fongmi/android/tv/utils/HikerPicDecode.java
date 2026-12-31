package com.fongmi.android.tv.utils;

import com.fongmi.hiker.service.parser.JSEngine;
import com.github.catvod.crawler.SpiderDebug;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.util.HashMap;
import java.util.Map;

/**
 * 规则图片 {@code @js=} 解密的统一入口（source set {@code main}，双端共用）。
 *
 * <p>海阔的图片地址可以挂一段解密脚本：{@code …/1.jpg@js=(function(input){…})(…)}。封面这类
 * 加密图由 Glide 那条链自己解；但「一次要看一整组图」的通道（海阔视图拦截器、宿主漫画阅读器）
 * 不经过 Glide，必须自己把密文解成原图。
 *
 * <p>漫画规则最典型：站点把每张图按 md5(bookId+imgId) 算出的行数把图切成若干条再乱序拼接，
 * 解密脚本 {@code deimg} 里直接 new {@code android.graphics.Bitmap/Canvas} 重排——只有跑完这段
 * 脚本拿到的才是能看的图。这里就是「字节进、图字节出」，不掺任何业务判断。
 */
public final class HikerPicDecode {

    private static final String TAG = "HikerPicDecode";

    private HikerPicDecode() {
    }

    /**
     * @param js      地址上 {@code @js=} 后面的脚本（空串表示这张图没加密，直接返回 null 让调用方用原始字节）
     * @param raw     服务端返回的原始字节（可能是密文）
     * @param headers 取图时用的头（脚本里可能需要 Referer/Cookie 再取子资源）
     * @return 解出来的图片字节；解不出/脚本没给结果时返回 null，调用方应回退原始字节
     */
    public static byte[] decode(String js, byte[] raw, Map<String, String> headers, String url) {
        if (js == null || js.isEmpty() || raw == null || raw.length == 0) return null;
        try {
            Object out = JSEngine.getInstance().decodeImage(js, new ByteArrayInputStream(raw),
                    headers == null ? new HashMap<>() : headers);
            byte[] plain = null;
            if (out instanceof InputStream) {
                java.io.ByteArrayOutputStream buffer = new java.io.ByteArrayOutputStream();
                byte[] chunk = new byte[8192];
                int read;
                while ((read = ((InputStream) out).read(chunk)) != -1) buffer.write(chunk, 0, read);
                plain = buffer.size() > 0 ? buffer.toByteArray() : null;
            } else if (out instanceof byte[]) {
                plain = ((byte[]) out).length > 0 ? (byte[]) out : null;
            } else {
                SpiderDebug.critical(TAG, "图片解密返回类型不认识 type=%s url=%s",
                        out == null ? "null" : out.getClass().getSimpleName(), url);
                return null;
            }
            if (plain == null) return null;
            // 解密失败时 decodeImage 会「按原图返回」，交回来的就是密文本身。样式图随机重排后
            // 字节必然不同，所以「字节与输入完全一致」就是脚本没解成的直接证据——这里指认出来，
            // 免得又变成下游一张张空白图去倒推原因。
            if (plain.length == raw.length && java.util.Arrays.equals(plain, raw)) {
                SpiderDebug.critical(TAG, "图片解密未改变字节（脚本没解成，回落密文） len=%d url=%s", raw.length, url);
                return null;
            }
            return plain;
        } catch (Throwable e) {
            SpiderDebug.critical(TAG, "图片解密失败 url=%s err=%s", url, e.toString());
            return null;
        }
    }
}
