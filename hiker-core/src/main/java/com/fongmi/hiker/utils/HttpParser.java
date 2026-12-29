package com.fongmi.hiker.utils;

import android.text.TextUtils;

import java.util.HashMap;
import java.util.Map;

/**
 * 照搬 hiker 的 HttpParser（首页地址还原、query 参数解析、地址末尾的头表解析）。
 *
 * <p>这两个方法是「解析规则」的一部分：`[firstPage=…]`、`fypage@-1@*2@/fyclass` 这些写法
 * 是规则里真实存在的地址运算语法，简化实现会让这一类规则取错首页/页码，所以逐行照抄原实现。
 */
public final class HttpParser {

    private HttpParser() {
    }

    public static String getFirstPageUrl(String url) {
        if (StringUtil.isEmpty(url)) {
            return url;
        }
        try {
            if (url.startsWith("x5Rule://")) {
                return url.split("@")[0].replace("x5Rule://", "");
            } else if (url.startsWith("hiker://empty#http")) {
                url = replaceOnce(url, "hiker://empty#", "");
            } else if (url.startsWith("hiker://empty##http")) {
                url = replaceOnce(url, "hiker://empty##", "");
            }
            int page = 1;
            String[] allUrl = url.split(";");
            String[] urls = allUrl[0].split("\\[firstPage=");
            if (urls.length > 1) {
                return urls[1].split("]")[0];
            } else if (urls[0].contains("fypage@")) {
                //fypage@-1@*2@/fyclass
                String[] strings = urls[0].split("fypage@");
                String[] pages = strings[1].split("@");
                for (int i = 0; i < pages.length - 1; i++) {
                    if (pages[i].startsWith("-")) {
                        page = page - Integer.parseInt(pages[i].replace("-", ""));
                    } else if (pages[i].startsWith("+")) {
                        page = page + Integer.parseInt(pages[i].replace("+", ""));
                    } else if (pages[i].startsWith("*")) {
                        page = page * Integer.parseInt(pages[i].replace("*", ""));
                    } else if (pages[i].startsWith("/")) {
                        page = page / Integer.parseInt(pages[i].replace("/", ""));
                    }
                }
                //前缀 + page + 后缀
                return strings[0] + page + pages[pages.length - 1];
            } else {
                return urls[0].replace("fypage", page + "");
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
        return url;
    }

    public static Map<String, String> getParamsByUrl(String url) {
        if (StringUtil.isEmpty(url)) {
            return new HashMap<>();
        }
        String[] d = url.split(";");
        Map<String, String> params = new HashMap<>();
        String[] ss = StringUtil.splitUrlByQuestionMark(d[0]);
        String[] sss;
        if (ss.length > 1) {
            sss = ss[1].split("&");
        } else {
            sss = new String[]{};
        }
        for (int i = 0; i < sss.length; i++) {
            if (TextUtils.isEmpty(sss[i])) {
                continue;
            }
            String[] kk = sss[i].split("=");
            if (kk.length >= 2) {
                params.put(kk[0], StringUtil.decodeConflictStr(StringUtil.arrayToString(kk, 1, "=")));
            }
        }
        return params;
    }

    public static String encodeUrl(String str, String code) {
        if (StringUtil.isEmpty(code) || "UTF-8".equals(code.toUpperCase()) || "*".equals(code)) {
            return str;
        }
        try {
            str = java.net.URLEncoder.encode(str, code);
        } catch (Exception e) {
            e.printStackTrace();
        }
        return str;
    }

    public static String encodeUrl(String str) {
        try {
            str = java.net.URLEncoder.encode(str, "UTF-8");
        } catch (Exception e) {
            e.printStackTrace();
        }
        return str;
    }

    public static String decodeUrl(String str, String code) {
        try {
            str = str.replaceAll("%(?![0-9a-fA-F]{2})", "%25");
            str = str.replaceAll("\\+", "%2B");
            str = java.net.URLDecoder.decode(str, code);
        } catch (Exception e) {
            e.printStackTrace();
        }
        return str;
    }

    /** 对应 hiker 用的 commons-lang StringUtils.replaceOnce：只替换第一个字面量出现。 */
    private static String replaceOnce(String text, String search, String replacement) {
        if (text == null || search == null || search.isEmpty()) return text;
        int index = text.indexOf(search);
        if (index < 0) return text;
        return text.substring(0, index) + replacement + text.substring(index + search.length());
    }

    /**
     * 照搬 hiker 的 {@code HttpParser.getHeaders}：hiker 把请求头挂在地址末尾，
     * 形如 {@code http://x/a.m3u8;{cookie@k=v&&referer@http://y}}，最后一段就是头表，
     * 用 {@code &&} 分隔键值、{@code @} 分隔键和值；值里可以写 {@code x.js:…} 或 {@code getTimeStamp()}。
     * 播放地址上的 cookie/referer 就靠这个，规则本身没有 cookie 字段。
     */
    public static java.util.Map<String, String> getHeaders(String sourceUrl) {
        if (TextUtils.isEmpty(sourceUrl)) return null;
        String[] d = sourceUrl.split(";");
        String header = d[d.length - 1];
        if (!header.startsWith("{") || !header.endsWith("}")) return null;
        header = StringUtil.decodeConflictStr(header);
        java.util.Map<String, String> headers = new HashMap<>();
        String h = header.substring(1);
        h = h.substring(0, h.length() - 1);
        h = parseHeadersByJs(h);
        String[] hs = h.split("&&");
        for (String h1 : hs) {
            String[] keyValue = h1.split("@");
            if (keyValue.length < 2) continue;
            if ("getTimeStamp()".equals(keyValue[1])) {
                headers.put(keyValue[0], String.valueOf(System.currentTimeMillis()));
            } else {
                if ("cookie".equalsIgnoreCase(keyValue[0]) && hitChinese(keyValue[1])) {
                    String[] ck = keyValue[1].split(";");
                    for (int i = 0; i < ck.length; i++) {
                        String[] kvs = ck[i].split("=");
                        if (hitChinese(kvs[0])) kvs[0] = encodeUrl(kvs[0]);
                        if (kvs.length > 1 && hitChinese(kvs[1])) kvs[1] = encodeUrl(kvs[1]);
                        ck[i] = StringUtil.arrayToString(kvs, 0, "=");
                    }
                    keyValue[1] = StringUtil.arrayToString(ck, 0, ";");
                }
                headers.put(keyValue[0], keyValue[1]);
            }
        }
        return headers;
    }

    /**
     * hiker 播放时取地址的方式：{@code HttpParser.getPlayData} 的非播放列表分支里，
     * 地址只取第一个 {@code ;} 之前的部分（{@code url.split(";")[0]}），头表另由
     * {@link #getHeaders(String)} 解析。
     *
     * <p>别拿 {@link #getRealUrlFilterHeaders(String)} 代替：那个只在「末段是 {@code {…}} 头表」时
     * 才截断，规则写成 {@code http://x/a.m3u8;get;UTF-8}（无头表）时会把 {@code ;get;UTF-8}
     * 留在地址里，播放器请求的就是一个不存在的地址——海阔能播、我们取不到流的分歧就在这。
     */
    public static String getPlayUrl(String sourceUrl) {
        if (TextUtils.isEmpty(sourceUrl)) return "";
        int cut = sourceUrl.indexOf(';');
        return cut < 0 ? sourceUrl : sourceUrl.substring(0, cut);
    }

    /** 地址上的请求方式段（hiker {@code getUrlAppendUA} 写入 {@code ;get} / {@code ;post}），缺省返回空。 */
    public static String getMethod(String sourceUrl) {
        String[] d = TextUtils.isEmpty(sourceUrl) ? new String[0] : sourceUrl.split(";");
        if (d.length < 2) return "";
        String m = d[1] == null ? "" : d[1].trim();
        if ("*".equals(m)) return "";
        return m;
    }

    /** 地址上的编码段（hiker {@code getCode}：第 3 段，{@code *} 视为 UTF-8），缺省返回空。 */
    public static String getCharset(String sourceUrl) {
        String[] d = TextUtils.isEmpty(sourceUrl) ? new String[0] : sourceUrl.split(";");
        if (d.length < 3) return "";
        String c = d[2] == null ? "" : d[2].trim();
        if ("*".equals(c)) return "UTF-8";
        return c;
    }

    /** 去掉末尾那段头表，拿真正可以请求/播放的地址。 */
    public static String getRealUrlFilterHeaders(String sourceUrl) {
        if (TextUtils.isEmpty(sourceUrl)) return "";
        String[] d = sourceUrl.split(";");
        String header = d[d.length - 1];
        if (!header.startsWith("{") || !header.endsWith("}")) return sourceUrl;
        return d[0];
    }

    private static String parseHeadersByJs(String url) {
        String[] ps = url.split("&&");
        for (int i = 0; i < ps.length; i++) {
            String[] kv = ps[i].split("@");
            if (kv.length > 1) {
                String[] vs = kv[1].split("\\.js:");
                if (vs.length > 1) kv[1] = com.fongmi.hiker.service.parser.JSEngine.getInstance().evalJS(vs[1], vs[0]);
                ps[i] = kv[0] + "@" + kv[1];
            }
        }
        return StringUtil.listToString(java.util.Arrays.asList(ps), "&&");
    }

    private static boolean hitChinese(String value) {
        return value != null && value.matches(".*[\\u4e00-\\u9fa5].*");
    }
}
