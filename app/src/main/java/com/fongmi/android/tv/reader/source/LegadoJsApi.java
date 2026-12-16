package com.fongmi.android.tv.reader.source;

import android.text.TextUtils;
import android.util.Base64;

import com.fongmi.android.tv.reader.ReaderText;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import com.google.gson.JsonElement;
import com.google.gson.JsonParser;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** 暴露给书源 JS 的最小 API，不开放文件、进程、反射等能力。 */
public class LegadoJsApi {

    // Legado 的 java.put/java.get 是书源级临时变量，搜索/浏览的 bookUrl JS 会先 put('bid')
    // 再拼详情地址，详情 init 里再用 get('bid') 取。之前只有同名的 HTTP get，导致脚本直接报错。
    private static final Map<String, Map<String, String>> VARIABLES = new ConcurrentHashMap<>();

    private final LegadoSource source;
    private final Map<String, String> book;
    private final String baseUrl;
    private final Object base;
    private final String html;

    public LegadoJsApi(LegadoSource source, Map<String, String> book, String baseUrl) {
        this(source, book, baseUrl, null, "");
    }

    public LegadoJsApi(LegadoSource source, Map<String, String> book, String baseUrl, Object base, String html) {
        this.source = source;
        this.book = book;
        this.baseUrl = baseUrl;
        this.base = base;
        this.html = html == null ? "" : html;
    }

    public String ajax(String url) {
        return ajax(url, null);
    }

    public String ajax(String url, String headers) {
        try {
            String absolute = LegadoHttp.resolve(baseUrl, url);
            LegadoSource copy = source;
            if (!TextUtils.isEmpty(headers)) {
                copy = new LegadoSource();
                copy.url = source == null ? "" : source.url;
                copy.header = headers;
            }
            return LegadoHttp.get(copy, absolute);
        } catch (Throwable e) {
            return "";
        }
    }

    public String base64Encode(String text) {
        if (text == null) return "";
        return Base64.encodeToString(text.getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP);
    }

    public String base64Decode(String text) {
        if (text == null) return "";
        try {
            return new String(Base64.decode(text, Base64.NO_WRAP), StandardCharsets.UTF_8);
        } catch (Throwable e) {
            return "";
        }
    }

    public String md5Encode(String text) {
        try {
            MessageDigest md = MessageDigest.getInstance("MD5");
            byte[] digest = md.digest((text == null ? "" : text).getBytes(StandardCharsets.UTF_8));
            StringBuilder out = new StringBuilder();
            for (byte b : digest) out.append(String.format("%02x", b & 0xff));
            return out.toString();
        } catch (Throwable e) {
            return "";
        }
    }

    public String urlEncode(String text) {
        try {
            return URLEncoder.encode(text == null ? "" : text, "UTF-8");
        } catch (Throwable e) {
            return "";
        }
    }

    public String urlDecode(String text) {
        try {
            return URLDecoder.decode(text == null ? "" : text, "UTF-8");
        } catch (Throwable e) {
            return "";
        }
    }

    public String timeFormat(String pattern) {
        try {
            return new SimpleDateFormat(TextUtils.isEmpty(pattern) ? "yyyy-MM-dd HH:mm:ss" : pattern, Locale.getDefault()).format(new Date());
        } catch (Throwable e) {
            return "";
        }
    }

    public String htmlFormat(String html) {
        if (html == null) return "";
        return html.replace("&nbsp;", " ").replace("<br>", "\n").replace("<br/>", "\n").replace("<br />", "\n");
    }

    public static String urlEncodeStatic(String text) {
        try {
            return URLEncoder.encode(text == null ? "" : text, "UTF-8");
        } catch (Throwable e) {
            return "";
        }
    }

    public static String base64Static(String text) {
        if (text == null) return "";
        return Base64.encodeToString(text.getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP);
    }

    /** java.get(key) 取书源变量；兼容旧源把 http 地址传给 java.get 当作请求。 */
    public String get(String key) {
        if (TextUtils.isEmpty(key)) return "";
        if (key.startsWith("http://") || key.startsWith("https://")) return ajax(key);
        String value = variables().get(key);
        if (TextUtils.isEmpty(value) && book != null) {
            value = sourceVariables().get(key);
        }
        return value == null ? "" : value;
    }

    public void put(String key, Object value) {
        if (TextUtils.isEmpty(key)) return;
        variables().put(key, valueText(value));
    }

    public void remove(String key) {
        if (!TextUtils.isEmpty(key)) variables().remove(key);
    }

    /** Rhino 传进来的 JS 数字是 Double，直接 toString 会把 bid 变成 7866495.0。 */
    private static String valueText(Object value) {
        if (value == null) return "";
        if (value instanceof Number) {
            double d = ((Number) value).doubleValue();
            if (d == Math.rint(d) && Math.abs(d) <= 9_007_199_254_740_991d) return String.valueOf((long) d);
            return String.valueOf(d);
        }
        return String.valueOf(value);
    }

    private Map<String, String> sourceVariables() {
        String id = source == null || TextUtils.isEmpty(source.id()) ? "_" : source.id();
        return VARIABLES.computeIfAbsent(id, key -> new ConcurrentHashMap<>());
    }

    private Map<String, String> variables() {
        // Legado 的 java.put/java.get 以当前书籍上下文为作用域。以前按书源共享一张全局表，
        // 并发搜索/浏览时后一本的 bid 会覆盖前一本，详情 init 就会用错 bookId。
        return book != null ? book : sourceVariables();
    }

    /**
     * Legado 的 java.getString(rule) 是在当前 result/html 上执行规则，不是发请求。
     * 书源正文、目录 JS 里大量使用这种写法；照 URL 处理会把整页 HTML 当正文。
     */
    public String getString(String rule) {
        // 兼容少数把 java.getString 当取网页用的源；Legado 标准仍是规则求值。
        String value = rule == null ? "" : rule.trim();
        if (value.startsWith("http://") || value.startsWith("https://")) return ajax(value);
        return getString(rule, null);
    }

    public String getString(String rule, String sourceHtml) {
        try {
            String raw;
            Object baseValue;
            if (!TextUtils.isEmpty(sourceHtml)) {
                raw = sourceHtml;
                baseValue = sourceHtml;
            } else if (base instanceof org.jsoup.nodes.Element || base instanceof org.jsoup.nodes.Document) {
                // Legado 的 java.getString 以当前 AnalyzeRule 内容为基准；目录/正文 JS 在章节节点上
                // 求值时必须读当前节点，不能读整页，否则章节名/地址会串到页面其他位置。
                raw = String.valueOf(base);
                baseValue = base;
            } else if (base instanceof String) {
                raw = (String) base;
                baseValue = base;
            } else {
                // 列表 JS 的 result 是数组，但 java.getString('$.data.xxx') 要读原始响应。
                raw = html;
                baseValue = base;
            }
            LegadoRule.Context ctx = new LegadoRule.Context(source, raw, baseUrl, book);
            String valueOnBase = LegadoRule.string(rule, baseValue, ctx).trim();
            if (!valueOnBase.isEmpty()) return valueOnBase;
            // chapterList 的 JS 会拿当前章节节点当 result，但 java.getString('$.data.xxx')
            // 取的是整页 JSON；当前节点取不到时再对整页 JSON 求一次。
            JsonElement pageJson = null;
            String trimmed = raw == null ? "" : raw.trim();
            if (trimmed.startsWith("{") || trimmed.startsWith("[")) {
                try { pageJson = JsonParser.parseString(trimmed); } catch (Throwable ignore) { }
            }
            if (pageJson != null) return LegadoRule.string(rule, pageJson, ctx).trim();
            return "";
        } catch (Throwable e) {
            return "";
        }
    }

    /** Legado 的 java.getElements(rule)：正文/目录 JS 里常用 size()/get(i) 遍历。 */
    public org.jsoup.select.Elements getElements(String rule) {
        org.jsoup.select.Elements out = new org.jsoup.select.Elements();
        try {
            LegadoRule.Context ctx = new LegadoRule.Context(source, html, baseUrl, book);
            java.util.List<Object> nodes = LegadoRule.nodes(rule, base, ctx);
            for (Object node : nodes) {
                if (node instanceof org.jsoup.nodes.Element) {
                    out.add((org.jsoup.nodes.Element) node);
                } else if (node != null) {
                    org.jsoup.nodes.Element parsed = org.jsoup.Jsoup.parse(String.valueOf(node)).body();
                    if (parsed != null) out.add(parsed);
                }
            }
        } catch (Throwable ignore) {
        }
        return out;
    }

    public java.util.List<String> getStringList(String rule) {
        try {
            LegadoRule.Context ctx = new LegadoRule.Context(source, html, baseUrl, book);
            java.util.List<Object> nodes = LegadoRule.nodes(rule, base, ctx);
            java.util.List<String> out = new java.util.ArrayList<>();
            for (Object node : nodes) {
                String text = LegadoRule.string("", node, ctx);
                if (!TextUtils.isEmpty(text)) out.add(text.trim());
            }
            return out;
        } catch (Throwable e) {
            return new java.util.ArrayList<>();
        }
    }

    /** Legado 的 source.getKey()，部分源用它拼请求地址或缓存键。 */
    public String getKey() {
        return source == null ? "" : source.id();
    }

    public String get(String url, String headers) {
        return ajax(url, headers);
    }

    public String post(String url, String body) {
        try {
            return LegadoHttp.post(source, LegadoHttp.resolve(baseUrl, url), body, null);
        } catch (Throwable e) {
            return "";
        }
    }
}
