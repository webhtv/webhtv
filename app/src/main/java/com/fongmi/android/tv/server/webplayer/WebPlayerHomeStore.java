package com.fongmi.android.tv.server.webplayer;

import android.text.TextUtils;

import com.github.catvod.crawler.SpiderDebug;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Iterator;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * WebHome 临时页面存储。
 *
 * <p>网页端选择 WebHome 站点后，手机端把广告过滤后的 DOM 抓下来，不直接塞进 JSON，
 * 而是生成一个随机 pageId，浏览器通过 /webplayer/home/view?p=pageId 取 HTML。
 * pageId 与令牌绑定：同一令牌能看到自己生成的页面，其他令牌即使猜到 id 也取不到。
 *
 * <p>页面只在内存里保留 30 分钟，每个令牌最多 4 个，避免大页面长期占内存。
 */
public final class WebPlayerHomeStore {

    private static final String TAG = "webplayer-home";
    private static final long TTL_MS = 30 * 60 * 1000L;
    private static final int MAX_PAGES_PER_TOKEN = 4;
    private static final int MAX_TOTAL_PAGES = 64;
    private static final int MAX_HTML_BYTES = 12 * 1024 * 1024;
    private static final int MAX_TOTAL_BYTES = 48 * 1024 * 1024;

    private static final Map<String, Map<String, Entry>> BY_TOKEN = new ConcurrentHashMap<>();
    private static final Map<String, Entry> BY_ID = new ConcurrentHashMap<>();
    private static final SecureRandom RANDOM = new SecureRandom();

    private WebPlayerHomeStore() {
    }

    /** 保存一个页面；成功返回随机 pageId，失败返回空串。 */
    public static String put(String token, String siteKey, String html) {
        return put(token, siteKey, html, "");
    }

    /** 保存一个页面，并记录它属于哪个站点/首页，供同源导航代理做能力校验和同域限制。 */
    public static String put(String token, String siteKey, String html, String homeUrl) {
        if (TextUtils.isEmpty(token) || TextUtils.isEmpty(html)) return "";
        if (html.length() > MAX_HTML_BYTES) {
            SpiderDebug.log(TAG, "page rejected bytes=%s site=%s", html.length(), siteKey);
            return "";
        }
        cleanup();
        String tokenKey = tokenKey(token);
        String id = randomId();
        Map<String, Entry> pages = BY_TOKEN.computeIfAbsent(tokenKey, key -> new ConcurrentHashMap<>());
        Entry entry = new Entry(html, System.currentTimeMillis(), tokenKey, siteKey, homeUrl);
        pages.put(id, entry);
        BY_ID.put(id, entry);
        trimToken(pages);
        trimTotal();
        SpiderDebug.log(TAG, "put id=%s site=%s bytes=%s tokenPages=%s total=%s",
                id, siteKey, html.length(), pages.size(), count());
        return id;
    }

    /** 按 pageId 取页面；调用方是临时页面请求，pageId 本身就是能力凭证。 */
    public static String get(String id) {
        if (TextUtils.isEmpty(id)) return "";
        Entry entry = BY_ID.get(id);
        if (entry == null) return "";
        if (System.currentTimeMillis() - entry.time > TTL_MS) {
            remove(id, entry);
            return "";
        }
        entry.time = System.currentTimeMillis();
        return entry.html;
    }

    /** pageId 对应的站点 key；不存在或过期返回空串。 */
    public static String siteOf(String id) {
        Entry entry = live(id);
        return entry == null ? "" : entry.siteKey;
    }

    /** pageId 对应的站点首页地址，用于把代理目标限制在同站。 */
    public static String homeUrlOf(String id) {
        Entry entry = live(id);
        return entry == null ? "" : entry.homeUrl;
    }

    private static Entry live(String id) {
        if (TextUtils.isEmpty(id)) return null;
        Entry entry = BY_ID.get(id);
        if (entry == null) return null;
        if (System.currentTimeMillis() - entry.time > TTL_MS) {
            remove(id, entry);
            return null;
        }
        return entry;
    }

    /** 按 pageId + 令牌取页面；需要确认页面归属时使用。 */
    public static String get(String token, String id) {
        if (TextUtils.isEmpty(token) || TextUtils.isEmpty(id)) return "";
        Entry entry = BY_ID.get(id);
        if (entry == null || !entry.tokenKey.equals(tokenKey(token))) return "";
        if (System.currentTimeMillis() - entry.time > TTL_MS) {
            remove(id, entry);
            return "";
        }
        entry.time = System.currentTimeMillis();
        return entry.html;
    }

    private static void trimToken(Map<String, Entry> pages) {
        while (pages.size() > MAX_PAGES_PER_TOKEN) {
            String oldest = oldest(pages);
            if (oldest == null) break;
            Entry entry = pages.remove(oldest);
            if (entry != null) BY_ID.remove(oldest);
        }
    }

    private static void trimTotal() {
        int bytes = 0;
        for (Map<String, Entry> pages : BY_TOKEN.values()) {
            for (Entry entry : pages.values()) bytes += entry.html.length();
        }
        while (bytes > MAX_TOTAL_BYTES || count() > MAX_TOTAL_PAGES) {
            String tokenKey = null;
            String id = null;
            long time = Long.MAX_VALUE;
            for (Map.Entry<String, Map<String, Entry>> group : BY_TOKEN.entrySet()) {
                for (Map.Entry<String, Entry> page : group.getValue().entrySet()) {
                    if (page.getValue().time < time) {
                        time = page.getValue().time;
                        tokenKey = group.getKey();
                        id = page.getKey();
                    }
                }
            }
            if (tokenKey == null) break;
            Map<String, Entry> pages = BY_TOKEN.get(tokenKey);
            Entry removed = pages == null ? null : pages.remove(id);
            if (removed == null) break;
            BY_ID.remove(id);
            bytes -= removed.html.length();
        }
    }

    private static String oldest(Map<String, Entry> pages) {
        String id = null;
        long time = Long.MAX_VALUE;
        for (Map.Entry<String, Entry> entry : pages.entrySet()) {
            if (entry.getValue().time < time) {
                time = entry.getValue().time;
                id = entry.getKey();
            }
        }
        return id;
    }

    private static int count() {
        int count = 0;
        for (Map<String, Entry> pages : BY_TOKEN.values()) count += pages.size();
        return count;
    }

    private static void cleanup() {
        long now = System.currentTimeMillis();
        Iterator<Map.Entry<String, Entry>> pages = BY_ID.entrySet().iterator();
        while (pages.hasNext()) {
            Map.Entry<String, Entry> page = pages.next();
            if (now - page.getValue().time > TTL_MS) {
                pages.remove();
                Map<String, Entry> owner = BY_TOKEN.get(page.getValue().tokenKey);
                if (owner != null) {
                    owner.remove(page.getKey());
                    if (owner.isEmpty()) BY_TOKEN.remove(page.getValue().tokenKey);
                }
            }
        }
    }

    private static void remove(String id, Entry entry) {
        BY_ID.remove(id);
        Map<String, Entry> pages = BY_TOKEN.get(entry.tokenKey);
        if (pages != null) {
            pages.remove(id);
            if (pages.isEmpty()) BY_TOKEN.remove(entry.tokenKey);
        }
    }

    private static String randomId() {
        byte[] bytes = new byte[16];
        RANDOM.nextBytes(bytes);
        StringBuilder id = new StringBuilder(32);
        for (byte value : bytes) id.append(String.format(Locale.US, "%02x", value));
        return id.toString();
    }

    private static String tokenKey(String token) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] bytes = digest.digest(token.getBytes(StandardCharsets.UTF_8));
            StringBuilder id = new StringBuilder(32);
            for (int i = 0; i < 16; i++) id.append(String.format(Locale.US, "%02x", bytes[i]));
            return id.toString();
        } catch (Throwable e) {
            return Integer.toHexString(token.hashCode());
        }
    }

    private static final class Entry {
        final String html;
        final String tokenKey;
        final String siteKey;
        final String homeUrl;
        long time;

        Entry(String html, long time, String tokenKey, String siteKey, String homeUrl) {
            this.html = html;
            this.time = time;
            this.tokenKey = tokenKey;
            this.siteKey = siteKey;
            this.homeUrl = homeUrl;
        }
    }
}
