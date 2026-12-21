package com.fongmi.android.tv.utils;

import android.text.TextUtils;

import com.fongmi.android.tv.bean.Result;
import com.github.catvod.utils.Json;

import com.bumptech.glide.load.model.GlideUrl;
import com.bumptech.glide.load.model.LazyHeaders;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * 图集线路判定（对齐 {@link AudioUtil}）。
 *
 * <p>用途：识别 playerContent 返回的「一张图」结果，把这类线路从视频链路分流到图片浏览器，
 * 避免一条 3 张图的图集被当成「3 集、每集 15 秒」的剧集来播（转圈 / 进度条 / 网速 / 最后一集提示全会串味）。
 *
 * <p>只按内容判定，不看站点名：图集源与视频源常常混在同一个站点里，只有拿到真实地址才分得清。
 */
public class PictureUtil {

    private static final String[] EXTENSIONS = {".jpg", ".jpeg", ".png", ".webp", ".gif", ".bmp", ".avif", ".heic", ".heif", ".jfif"};

    private static final String[] HEADER_MARKS = {"@Headers=", "@Cookie=", "@Referer=", "@User-Agent="};

    private static final java.util.regex.Pattern HTTP_PATTERN = java.util.regex.Pattern.compile("https?://[^\\s\"'\\\\<>]+");

    private PictureUtil() {
    }

    /** playerContent 结果是否是一张图片。 */
    public static boolean isPicture(Result result) {
        if (result == null || result.getUrl().isEmpty()) return false;
        // 只认「拿到的地址就是图片」：插件给图集线路挂 parse/多线路标记也很常见，
        // 对着一个 .jpg 再嗅探一遍拿回来的还是这张图，所以这些标记不参与判定。
        String format = result.getFormat();
        if (!TextUtils.isEmpty(format) && format.toLowerCase(Locale.ROOT).contains("image")) return true;
        return isPictureUrl(result.getUrl().v()) || isPictureUrl(result.getRealUrl());
    }

    /** 地址（可带 @Headers= 之类的内联头）是否指向图片文件。 */
    public static boolean isPictureUrl(String url) {
        String text = stripHeaders(url);
        if (TextUtils.isEmpty(text)) return false;
        String lower = text.toLowerCase(Locale.ROOT);
        if (!lower.startsWith("http://") && !lower.startsWith("https://") && !lower.startsWith("file://")) return false;
        int query = lower.indexOf('?');
        if (query != -1) lower = lower.substring(0, query);
        int fragment = lower.indexOf('#');
        if (fragment != -1) lower = lower.substring(0, fragment);
        for (String extension : EXTENSIONS) if (lower.endsWith(extension)) return true;
        return false;
    }

    /** 去掉 {@code @Headers= / @Cookie= / @Referer= / @User-Agent=} 内联头，只留真正的地址。 */
    public static String stripHeaders(String url) {
        if (TextUtils.isEmpty(url)) return "";
        String text = url.trim();
        int cut = -1;
        for (String mark : HEADER_MARKS) {
            int index = text.indexOf(mark);
            if (index > 0 && (cut < 0 || index < cut)) cut = index;
        }
        return resolveBase64(cut > 0 ? text.substring(0, cut) : text);
    }

    /**
     * 解开插件下发的 {@code b64:} 地址。
     *
     * <p>idj 这类站点「一集一张图」，集的 url 是 {@code b64:} 加一串 base64 —— 解出来是
     * {@code ["g_304361","站点名","http://…/xxx.jpg"]} 这种数组。不先解开，拿到的既不是图片
     * （{@code Expected URL scheme 'http' or 'https' but was 'b64'}）、也认不出是图片集，
     * 于是小窗空白、阅读器从第一张开始、回位也回不来。
     *
     * <p>只有解出来确实是 http(s) 地址时才替换，别的 b64 载荷原样返回，不影响普通线路。
     */
    private static String resolveBase64(String text) {
        if (text == null) return "";
        String trimmed = text.trim();
        if (!trimmed.startsWith("b64:")) return trimmed;
        try {
            String decoded = new String(android.util.Base64.decode(trimmed.substring(4), android.util.Base64.DEFAULT),
                    java.nio.charset.StandardCharsets.UTF_8).trim();
            String inner = firstHttpUrl(decoded);
            if (TextUtils.isEmpty(inner)) return trimmed;
            return stripHeaders(inner);
        } catch (Throwable e) {
            return trimmed;
        }
    }

    /** 从解码后的载荷里取一个 http(s) 地址：优先图片扩展名，其次第一个 http 地址。 */
    private static String firstHttpUrl(String decoded) {
        if (TextUtils.isEmpty(decoded)) return "";
        String lower = decoded.toLowerCase(Locale.ROOT);
        if (lower.startsWith("http://") || lower.startsWith("https://")) {
            int space = decoded.indexOf(' ');
            return space > 0 ? decoded.substring(0, space) : decoded;
        }
        java.util.regex.Matcher matcher = HTTP_PATTERN.matcher(decoded);
        String first = "";
        String image = "";
        while (matcher.find()) {
            String value = matcher.group();
            if (first.isEmpty()) first = value;
            if (isImageExt(value)) {
                image = value;
                break;
            }
        }
        return image.isEmpty() ? first : image;
    }

    private static boolean isImageExt(String url) {
        String lower = url.toLowerCase(Locale.ROOT);
        int query = lower.indexOf('?');
        if (query != -1) lower = lower.substring(0, query);
        for (String extension : EXTENSIONS) if (lower.endsWith(extension)) return true;
        return false;
    }

    /** 用于图片加载/保存的地址：去掉内联头（头信息另由 Result.header 提供）。 */
    public static String pictureUrl(Result result) {
        return result == null ? "" : stripHeaders(result.getUrl().v());
    }

    /**
     * 解析地址里的 {@code @Headers=/@Cookie=/@Referer=/@User-Agent=} 内联头。
     * 图集图片常靠 Referer/UA 才返回真图，加载与保存都要带上，否则拿到的是 403 页面。
     */
    public static Map<String, String> inlineHeaders(String url) {
        Map<String, String> headers = new LinkedHashMap<>();
        if (TextUtils.isEmpty(url)) return headers;
        // b64 载荷里的内联头是藏在 base64 里的，先解开再解析
        if (url.trim().startsWith("b64:")) {
            try {
                url = new String(android.util.Base64.decode(url.trim().substring(4), android.util.Base64.DEFAULT),
                        java.nio.charset.StandardCharsets.UTF_8);
            } catch (Throwable ignored) {
            }
        }
        try {
            if (url.contains("@Headers=")) {
                Map<String, String> map = Json.toMap(Json.parse(value(url, "@Headers=")));
                if (map != null) for (Map.Entry<String, String> entry : map.entrySet()) {
                    if (!TextUtils.isEmpty(entry.getKey()) && entry.getValue() != null) headers.put(entry.getKey(), entry.getValue());
                }
            }
        } catch (Throwable ignored) {
        }
        put(headers, url, "@Cookie=", "Cookie");
        put(headers, url, "@Referer=", "Referer");
        put(headers, url, "@User-Agent=", "User-Agent");
        return headers;
    }

    private static void put(Map<String, String> headers, String url, String mark, String name) {
        String value = value(url, mark);
        if (!TextUtils.isEmpty(value) && !headers.containsKey(name)) headers.put(name, value);
    }

    private static String value(String url, String mark) {
        int start = url.indexOf(mark);
        if (start < 0) return "";
        start += mark.length();
        int end = url.indexOf('@', start);
        return end < 0 ? url.substring(start) : url.substring(start, end);
    }

    /**
     * 交给 Glide 的 model：地址里的内联头 + 调用方给的请求头合并成一个 GlideUrl。
     * 没有头时退回纯字符串，省掉一次 GlideUrl 构造。
     */
    public static Object glideModel(String url, Map<String, String> headers) {
        String clean = stripHeaders(url);
        if (TextUtils.isEmpty(clean)) return "";
        Map<String, String> merged = inlineHeaders(url);
        if (headers != null) for (Map.Entry<String, String> entry : headers.entrySet()) {
            if (TextUtils.isEmpty(entry.getKey()) || entry.getValue() == null) continue;
            merged.put(entry.getKey(), entry.getValue());
        }
        if (merged.isEmpty()) return clean;
        LazyHeaders.Builder builder = new LazyHeaders.Builder();
        for (Map.Entry<String, String> entry : merged.entrySet()) builder.addHeader(entry.getKey(), entry.getValue());
        return new GlideUrl(clean, builder.build());
    }
}
