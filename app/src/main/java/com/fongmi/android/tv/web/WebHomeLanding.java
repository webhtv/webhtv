package com.fongmi.android.tv.web;

import android.text.TextUtils;

import java.net.URL;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 识别"发布页/永久地址页"并取出真正的首页入口。 */
public final class WebHomeLanding {

    private static final Pattern META = Pattern.compile(
            "<meta[^>]+http-equiv\\s*=\\s*[\"']?refresh[\"']?[^>]+content\\s*=\\s*[\"']([^\"']+)[\"']",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern LOCATION = Pattern.compile(
            "location\\.href\\s*=\\s*[\"']([^\"']+)[\"']",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern GATEWAY_COOKIE = Pattern.compile(
            "document\\.cookie\\s*=\\s*[\"']([^\"']+)[\"']",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern ANCHOR = Pattern.compile(
            "<a\\b[^>]*href\\s*=\\s*[\"']([^\"']+)[\"'][^>]*>(.*?)</a>",
            Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final Pattern TAG = Pattern.compile("<[^>]+>");
    private static final Pattern MARKER = Pattern.compile(
            "发布页|發布頁|永久发布|永久地址|最新地址|最新网址|网址发布|域名发布|获取最新地址|防止失联|失联|本站永久|正在跳转|即将跳转|页面跳转|安全跳转",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern LINK_TEXT = Pattern.compile(
            "发布|永久|最新|地址|网址|入口|进入|访问|主页|首页|跳转|继续|点击",
            Pattern.CASE_INSENSITIVE);

    private WebHomeLanding() {
    }

    public static String nextPage(String html, String pageUrl) {
        if (TextUtils.isEmpty(html) || TextUtils.isEmpty(pageUrl)) return "";

        Matcher meta = META.matcher(html);
        if (meta.find()) {
            String content = meta.group(1);
            int at = content.toLowerCase(Locale.ROOT).indexOf("url=");
            if (at >= 0) {
                String target = resolve(pageUrl, content.substring(at + 4).trim().replace("\"", "").replace("'", ""));
                if (!TextUtils.isEmpty(target)) return target;
            }
        }

        // 正常内容页的页脚也会挂“最新地址/入口”广告链接。旧逻辑只要看到这些
        // 文案就把整页当发布页，结果把首页跳到另一个域名。只对小型网关/发布页
        // 做链接解析；几百 KB 的正常首页不跟随它自己的页脚广告。
        if (html.length() > 60_000 && !html.contains("continueBtn")) return "";

        // 这类“继续访问”不是 <a>，而是按钮脚本里 location.href='/enter'；
        // 只认带 continueBtn/继续访问标记的页面，避免误抓普通页面里的跳转脚本。
        String text = plain(html);
        if (html.contains("continueBtn") || MARKER.matcher(text).find()) {
            Matcher location = LOCATION.matcher(html);
            if (location.find()) {
                String target = resolve(pageUrl, decode(location.group(1)));
                if (!TextUtils.isEmpty(target) && !samePage(target, pageUrl)) return target;
            }
        }
        if (!MARKER.matcher(text).find()) return "";
        Matcher anchor = ANCHOR.matcher(html);
        while (anchor.find()) {
            String href = decode(anchor.group(1));
            String label = plain(anchor.group(2));
            if (TextUtils.isEmpty(href) || !LINK_TEXT.matcher(label).find()) continue;
            String target = resolve(pageUrl, href);
            if (!TextUtils.isEmpty(target) && !samePage(target, pageUrl)) return target;
        }
        return "";
    }

    /** 网关页 <script> 里种下的 cookie，例如 x-index-auth=authed; path=/。 */
    public static String gatewayCookie(String html) {
        if (TextUtils.isEmpty(html)) return "";
        Matcher matcher = GATEWAY_COOKIE.matcher(html);
        return matcher.find() ? matcher.group(1).trim() : "";
    }

    private static String resolve(String base, String href) {
        if (TextUtils.isEmpty(href)) return "";
        String value = href.trim();
        if (value.startsWith("#") || value.startsWith("javascript:") || value.startsWith("mailto:")) return "";
        try {
            URL url = new URL(new URL(base), value);
            String protocol = url.getProtocol();
            if (!"http".equalsIgnoreCase(protocol) && !"https".equalsIgnoreCase(protocol)) return "";
            return url.toString();
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static String plain(String html) {
        return TAG.matcher(html == null ? "" : html).replaceAll(" ")
                .replace("&nbsp;", " ").replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">");
    }

    private static String decode(String value) {
        return value.replace("&amp;", "&").replace("&#38;", "&");
    }

    private static boolean samePage(String a, String b) {
        try {
            URL ua = new URL(a);
            URL ub = new URL(b);
            String pa = ua.getPath() == null ? "/" : ua.getPath();
            String pb = ub.getPath() == null ? "/" : ub.getPath();
            return ua.getHost().equalsIgnoreCase(ub.getHost()) && pa.equals(pb);
        } catch (Throwable ignored) {
            return false;
        }
    }
}
