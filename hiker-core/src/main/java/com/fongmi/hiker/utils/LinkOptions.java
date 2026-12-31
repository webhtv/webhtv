package com.fongmi.hiker.utils;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * hiker 链接后缀（{@code ;GET;gbk;{User-Agent@…}}）的解析结果。
 *
 * <p>手册「参数/header用JS处理」里给出的写法是
 * {@code http://www.google.com?q=**;POST;gbk;{User-Agent@Windows&&Timestamp@.js:…}}，
 * 而海阔的 {@code HttpParser.parseSearchUrl} 是按 {@code ;} 分段取的：
 * 第 1 段是地址，后面依次是 <b>方法</b>（get/&#42;/post）、<b>编码</b>（gbk、UTF-8、&#42;）、
 * <b>头表</b>（{@code {k@v&&k@v}}）。检索时用编码段去编码关键词与解码页面，
 * 方法为 post 时还要把问号后面的 query 搬到 body 里。
 *
 * <p>分段要保守：地址里本来就可能出现 {@code ;}（m3u8 广告参数很常见），
 * 所以只有后续每一段都能认成「方法 / 编码名 / 头表」时才当成后缀，
 * 遇到不认识的段一律退回原文，避免把正常地址拆坏。
 */
public final class LinkOptions {

    private static final String[] CHARSETS = {
            "utf-8", "utf8", "gbk", "gb2312", "gb18030", "big5", "iso-8859-1", "latin1"
    };

    public final String url;
    public final String method;
    public final String charset;
    public final Map<String, String> headers;
    /** POST 时从 query 搬到 body 的参数串；GET 时为空串。 */
    public final String body;
    public final boolean hasOptions;
    /**
     * 后缀原文（从第一个 {@code ;} 起到末尾，含分号），没有后缀时为空串。
     *
     * <p>用来把「请求方式 / 编码 / 头表」原样搬到另一个地址上：这些是<b>怎么抓这一页</b>，
     * 不是地址自己的内容。页面脚本换地址（合集类规则每层都换）时必须继承，
     * 丢了就等于用默认 UA 抓，站点按 UA 回不同内容。
     */
    public final String tail;

    private LinkOptions(String url, String method, String charset, Map<String, String> headers, String body, boolean hasOptions) {
        this(url, method, charset, headers, body, hasOptions, "");
    }

    private LinkOptions(String url, String method, String charset, Map<String, String> headers, String body, boolean hasOptions, String tail) {
        this.url = url;
        this.method = method;
        this.charset = charset;
        this.headers = headers;
        this.body = body;
        this.hasOptions = hasOptions;
        this.tail = tail == null ? "" : tail;
    }

    private static LinkOptions plain(String url) {
        return new LinkOptions(url, "GET", null, Collections.<String, String>emptyMap(), "", false);
    }

    public boolean isPost() {
        return "POST".equalsIgnoreCase(method);
    }

    public static LinkOptions parse(String raw) {
        if (StringUtil.isEmpty(raw)) return plain("");
        String text = raw.trim();
        int cut = text.indexOf(';');
        // 只有 http(s) 地址才谈得上后缀；hiker://、webview:// 这些的 ; 有别的含义，不碰
        if (cut <= 0 || !isHttp(text)) return plain(text);

        String[] parts = text.split(";");
        String method = null;
        String charset = null;
        Map<String, String> headers = null;
        for (int i = 1; i < parts.length; i++) {
            String part = parts[i] == null ? "" : parts[i].trim();
            if (part.isEmpty()) return plain(text);
            String lower = part.toLowerCase();
            if (lower.startsWith("{")) {
                // 头表必须是最后一段，且闭合
                if (i != parts.length - 1 || !part.endsWith("}")) return plain(text);
                headers = HttpParser.getHeaders(text);
                if (headers == null) return plain(text);
                continue;
            }
            if ("get".equals(lower) || "*".equals(lower)) {
                if (method != null) return plain(text);
                method = "GET";
                continue;
            }
            if ("post".equals(lower)) {
                if (method != null) return plain(text);
                method = "POST";
                continue;
            }
            if (isCharset(lower)) {
                if (charset != null) return plain(text);
                charset = "*".equals(lower) ? "UTF-8" : part;
                continue;
            }
            // 认不出的段：不是后缀，原文返回
            return plain(text);
        }
        if (method == null && charset == null && headers == null) return plain(text);

        String url = StringUtil.decodeConflictStr(parts[0].trim()).replace(" ", "");
        String body = "";
        if ("POST".equals(method)) {
            String[] ss = StringUtil.splitUrlByQuestionMark(url);
            if (ss.length > 1) {
                url = ss[0];
                body = StringUtil.decodeConflictStr(ss[1]);
            }
        }
        if (headers == null) headers = Collections.emptyMap();
        return new LinkOptions(url, method == null ? "GET" : method, charset, new LinkedHashMap<>(headers), body, true,
                text.substring(cut));
    }

    private static boolean isHttp(String text) {
        String lower = text.toLowerCase();
        return lower.startsWith("http://") || lower.startsWith("https://") || lower.startsWith("//");
    }

    private static boolean isCharset(String lower) {
        if ("*".equals(lower)) return true;
        for (String cs : CHARSETS) if (cs.equals(lower)) return true;
        return false;
    }
}
