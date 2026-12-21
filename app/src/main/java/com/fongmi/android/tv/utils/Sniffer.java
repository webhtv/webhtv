package com.fongmi.android.tv.utils;

import android.net.Uri;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.ClickableSpan;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.api.config.RuleConfig;
import com.fongmi.android.tv.bean.Result;
import com.fongmi.android.tv.bean.Rule;
import com.github.catvod.utils.Json;
import com.github.catvod.utils.Trans;
import com.github.catvod.utils.Util;
import com.google.common.net.HttpHeaders;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class Sniffer {

    // 单条 [a=cr:{...}/]名[/a] 与多条 [a=cr:[{...},{...}]/]名1/名2[/a] 都算点击标记：
    // 后者是站源（如 XBPQ）按人逐个下发时用的写法，每条名字对应列表里的一项。
    public static final Pattern CLICKER = Pattern.compile("\\[a=cr:((?:\\{.*?\\}|\\[.*?\\]))\\/](.*?)\\[\\/a]");
    public static final Pattern AI_PUSH = Pattern.compile("(?i)(https?|thunder|magnet|video):\\S+|ed2k://\\|file\\|.*?\\|\\d+\\|[0-9a-f]{32}\\|(?:[^\\s|/][^\\s|]*\\|)*/?(?:\\|sources,[^\\s|]+\\|/)?");
    public static final Pattern SNIFFER = Pattern.compile("https?://[^\\s]{12,}\\.(?:m3u8|mp4|mkv|flv|mp3|m4a|aac|mpd)(?:\\?.*)?|https?://.*?video/tos[^\\s]*|rtmp:[^\\s]+");
    // /file 是 WebHTV 本机文件代理，必须按真实后缀判直链；否则 avi/wmv 等会被当成网页，
    // 走 WebView 嗅探 30 秒后报“播放地址解析失败”。
    public static final Pattern LOCAL_FILE_VIDEO = Pattern.compile("\\.(?:avi|wmv|asf|rmvb|rm|vob|mpg|mpeg|divx|xvid|f4v|ts|m2ts|3gp|webm|mov)(?:\\?.*)?$", Pattern.CASE_INSENSITIVE);
    /** 光盘数据区的大写 .DAT（MPEG-PS 正片）。小写 .dat 多为纯数据，不当视频直链。 */
    public static final Pattern LOCAL_FILE_DISC_DAT = Pattern.compile("\\.DAT(?:\\?.*)?$");

    public static String getUrl(String text) {
        // 携带请求头的推送串：不能走 AI_PUSH 正则，否则 json 里的空格会把地址截断
        if (text.contains(HEADERS_TAG)) return text;
        if (Json.isObj(text) || text.contains("$")) return text;
        Matcher m = AI_PUSH.matcher(text);
        if (m.find()) return m.group(0);
        return text;
    }

    /**
     * 推送串携带请求头的约定：<code>url@Headers=&lt;encode(json)&gt;</code>，
     * 另外兼容 @Cookie= / @Referer= / @User-Agent=。
     * json 用 Uri.encode 编码，避免空格、#、$、& 等字符干扰后续的正则/线路/快捷键解析。
     */
    public static final String HEADERS_TAG = "@Headers=";
    private static final String[] HEADER_TAGS = {"@Headers=", "@Cookie=", "@Referer=", "@User-Agent="};

    /** 取推送串里的真实地址；不含请求头段时原样返回。 */
    public static String pushUrl(String text) {
        if (TextUtils.isEmpty(text)) return "";
        for (String tag : HEADER_TAGS) {
            int idx = text.indexOf(tag);
            if (idx > 0) return text.substring(0, idx);
        }
        return text;
    }

    /** 生成携带请求头的推送串。 */
    public static String pushPayload(String url, Map<String, String> headers) {
        if (TextUtils.isEmpty(url) || headers == null || headers.isEmpty()) return url;
        return url + HEADERS_TAG + Uri.encode(App.gson().toJson(headers));
    }

    /**
     * 投屏历史用的推送串：在地址和请求头之后附带片名，远端拆出标题后可直接显示，
     * 不需要再按裸地址做 TMDB/搜索匹配。
     */
    public static String pushPayload(String url, Map<String, String> headers, String name) {
        String payload = pushPayload(url, headers);
        if (TextUtils.isEmpty(name)) return payload;
        String safeName = name.replace('|', ' ').replace('$', ' ').replace('\n', ' ').replace('\r', ' ').trim();
        return TextUtils.isEmpty(safeName) ? payload : payload + "|" + safeName;
    }

    /** 取推送串里的请求头（含 @Headers=<json> 与单独的头段）。 */
    public static Map<String, String> pushHeaders(String text) {
        Map<String, String> headers = new LinkedHashMap<>();
        if (TextUtils.isEmpty(text)) return headers;
        String raw = segment(text, HEADERS_TAG);
        if (!TextUtils.isEmpty(raw)) {
            try {
                headers.putAll(Json.toMap(Json.parse(Uri.decode(raw))));
            } catch (Throwable ignored) {
            }
        }
        addPushHeader(headers, text, "@Cookie=", HttpHeaders.COOKIE);
        addPushHeader(headers, text, "@Referer=", HttpHeaders.REFERER);
        addPushHeader(headers, text, "@User-Agent=", HttpHeaders.USER_AGENT);
        return headers;
    }

    private static String segment(String text, String tag) {
        int idx = text.indexOf(tag);
        if (idx < 0) return "";
        String raw = text.substring(idx + tag.length());
        int end = raw.indexOf('@');
        String value = end < 0 ? raw : raw.substring(0, end);
        // 投屏推送串会在请求头之后追加 |标题，标题不是 header 内容，解析 header 前先去掉。
        int title = value.lastIndexOf('|');
        return title < 0 ? value : value.substring(0, title);
    }

    private static void addPushHeader(Map<String, String> headers, String text, String tag, String name) {
        String raw = segment(text, tag);
        if (!TextUtils.isEmpty(raw)) headers.put(UrlUtil.fixHeader(name), Uri.decode(raw));
    }

    /** 取资源网关地址里被编码的真实地址；非网关地址返回空。 */
    public static String gatewayTarget(String url) {
        if (TextUtils.isEmpty(url) || !url.contains("/webResource")) return "";
        try {
            int idx = url.indexOf('?');
            if (idx < 0) return "";
            String query = url.substring(idx + 1);
            for (String pair : query.split("&")) {
                int eq = pair.indexOf('=');
                if (eq <= 0) continue;
                if (!"url".equals(pair.substring(0, eq))) continue;
                String value = pair.substring(eq + 1);
                try {
                    value = java.net.URLDecoder.decode(value, "UTF-8");
                } catch (Throwable ignored) {
                }
                return value.startsWith("http") ? value : "";
            }
        } catch (Throwable ignored) {
        }
        return "";
    }

    public static boolean isVideoFormat(String url) {
        // 资源网关地址形如 /webResource?url=<encoded>&headers=...，真实地址藏在被编码的 url 参数里
        String inner = gatewayTarget(url);
        if (!TextUtils.isEmpty(inner)) url = inner;
        // 本地 SMB 代理显式带 smb=1：URL 保留 AVI/WMV 等真实后缀，不再靠补 .mp4 绕过嗅探。
        if (url.startsWith("http://127.0.0.1:") && url.contains("smb=1")) return true;
        // 推送串带 @Headers= 时同样要剥掉，否则 .m3u8@Headers= 匹配不上
        url = pushUrl(url);
        if (url.contains("/file/")
                && (LOCAL_FILE_VIDEO.matcher(url).find() || LOCAL_FILE_DISC_DAT.matcher(url).find())) return true;
        Rule rule = getRule(UrlUtil.uri(url));
        for (String exclude : rule.getExclude()) if (url.contains(exclude)) return false;
        for (String exclude : rule.getExclude()) if (Pattern.compile(exclude).matcher(url).find()) return false;
        for (String regex : rule.getRegex()) if (url.contains(regex)) return true;
        for (String regex : rule.getRegex()) if (Pattern.compile(regex).matcher(url).find()) return true;
        if (url.contains("url=http") || url.contains("v=http") || url.contains(".html")) return false;
        return SNIFFER.matcher(url).find();
    }

    public static List<String> getScript(Uri uri) {
        return getRule(uri).getScript();
    }

    private static Rule getRule(Uri uri) {
        if (uri.getHost() == null) return Rule.empty();
        String hosts = TextUtils.join(",", Arrays.asList(UrlUtil.host(uri), UrlUtil.host(uri.getQueryParameter("url"))));
        for (Rule rule : RuleConfig.get().getRules()) for (String host : rule.getHosts()) if (Util.containOrMatch(hosts, host)) return rule;
        return Rule.empty();
    }

    public static SpannableStringBuilder buildClickable(String text, Function<Result, ClickableSpan> factory) {
        SpannableStringBuilder span = new SpannableStringBuilder();
        Matcher matcher = CLICKER.matcher(text);
        int last = 0;
        while (matcher.find()) {
            span.append(text, last, matcher.start());
            appendClickable(span, matcher.group(1), matcher.group(2), factory);
            last = matcher.end();
        }
        span.append(text, last, text.length());
        return span;
    }

    private static void appendClickable(SpannableStringBuilder span, String json, String label, Function<Result, ClickableSpan> factory) {
        List<String> types = clickItems(json);
        String value = Trans.s2t(label.trim());
        int start = span.length();
        span.append(value);
        if (types.isEmpty()) return;
        if (types.size() == 1) {
            span.setSpan(factory.apply(Result.type(types.get(0))), start, span.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            return;
        }
        // 多个名字与多个链接按顺序一一对应；分隔符只认 / 、 , ，（站源三种写法都常见，
        // 原来只认 "/"，用逗号写的名字会被当成一整段，结果只有第一个名字能点）。
        List<int[]> ranges = nameRanges(value);
        if (ranges.size() != types.size()) {
            span.setSpan(factory.apply(Result.type(types.get(0))), start, span.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            return;
        }
        for (int i = 0; i < ranges.size(); i++) {
            int[] range = ranges.get(i);
            int begin = start + range[0];
            int end = start + range[1];
            span.setSpan(factory.apply(Result.type(types.get(i))), begin, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
    }

    /** 按 / 、 , ， 切出每个名字的起止下标（相对入参），两端空白不计入范围。 */
    private static List<int[]> nameRanges(String value) {
        List<int[]> ranges = new ArrayList<>();
        int length = value.length();
        int from = -1;
        for (int index = 0; index <= length; index++) {
            boolean separator = index == length || isNameSeparator(value.charAt(index));
            if (!separator) {
                if (from < 0 && !Character.isWhitespace(value.charAt(index))) from = index;
                continue;
            }
            if (from >= 0) {
                int to = index;
                while (to > from && Character.isWhitespace(value.charAt(to - 1))) to--;
                if (to > from) ranges.add(new int[]{from, to});
                from = -1;
            }
        }
        return ranges;
    }

    private static boolean isNameSeparator(char value) {
        return value == '/' || value == '、' || value == ',' || value == '，';
    }

    // {…} 原样返回；[…] 按顶层大括号拆成多条，供逐个名字挂点击
    public static List<String> clickItems(String json) {
        List<String> list = new ArrayList<>();
        if (json == null) return list;
        String body = json.trim();
        if (body.isEmpty()) return list;
        if (!body.startsWith("[")) {
            list.add(body);
            return list;
        }
        int depth = 0;
        int start = -1;
        for (int i = 1; i < body.length(); i++) {
            char c = body.charAt(i);
            if (c == '{') {
                if (depth == 0) start = i;
                depth++;
            } else if (c == '}' && depth > 0) {
                depth--;
                if (depth == 0 && start >= 0) {
                    list.add(body.substring(start, i + 1));
                    start = -1;
                }
            }
        }
        return list;
    }
}
