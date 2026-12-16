package com.fongmi.android.tv.server.webplayer;

import android.text.TextUtils;

import com.github.catvod.crawler.SpiderDebug;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 网页端播放包的请求头暂存。
 *
 * <p>WebHome 嗅探出来的直链经常依赖 Cookie/Referer/UA。浏览器侧不需要也不能看到这些头，
 * 播放包只下发一个 headerKey，真正的请求头留在手机端，/stream、/probe 按 key 取用。
 * 这样既避免把 Cookie 写进浏览器 DOM/日志，也避免播放包体积被长 Cookie 撑大。
 */
public final class WebPlayerHeaderStore {

    private static final String TAG = "webplayer-headers";
    private static final long TTL_MS = 6 * 60 * 60 * 1000L;
    private static final int MAX_ITEMS = 200;

    private static final Map<String, Entry> ITEMS = new ConcurrentHashMap<>();

    private WebPlayerHeaderStore() {
    }

    public static String put(JsonElement element) {
        return put(WebPlayerToken.get(), element);
    }

    public static String put(String token, JsonElement element) {
        if (element == null || !element.isJsonObject()) return "";
        JsonObject object = element.getAsJsonObject();
        if (object.size() == 0) return "";
        return putJson(token, object.toString());
    }

    public static String putMap(Map<String, String> headers) {
        return putMap(WebPlayerToken.get(), headers);
    }

    public static String putMap(String token, Map<String, String> headers) {
        if (headers == null || headers.isEmpty()) return "";
        JsonObject object = new JsonObject();
        for (Map.Entry<String, String> entry : headers.entrySet()) {
            if (TextUtils.isEmpty(entry.getKey()) || entry.getValue() == null) continue;
            object.addProperty(entry.getKey(), entry.getValue());
        }
        if (object.size() == 0) return "";
        return putJson(token, object.toString());
    }

    private static String putJson(String token, String json) {
        cleanup();
        String key = UUID.randomUUID().toString().replace("-", "");
        ITEMS.put(key, new Entry(json, System.currentTimeMillis(), tokenKey(token)));
        SpiderDebug.log(TAG, "put key=%s bytes=%s items=%s", key, json.length(), ITEMS.size());
        return key;
    }

    public static String get(String token, String key) {
        if (TextUtils.isEmpty(token) || TextUtils.isEmpty(key)) return "";
        Entry entry = ITEMS.get(key);
        if (entry == null || !entry.tokenKey.equals(tokenKey(token))) return "";
        if (System.currentTimeMillis() - entry.time > TTL_MS) {
            ITEMS.remove(key);
            return "";
        }
        // 播放中的分片/子清单会持续命中同一个 key，续期避免长视频播到一半头过期。
        entry.time = System.currentTimeMillis();
        return entry.json;
    }

    private static void cleanup() {
        long now = System.currentTimeMillis();
        for (Map.Entry<String, Entry> entry : ITEMS.entrySet()) {
            if (now - entry.getValue().time > TTL_MS) ITEMS.remove(entry.getKey());
        }
        if (ITEMS.size() <= MAX_ITEMS) return;
        // 极端情况下清掉最旧的一半，避免长期运行时 Map 无界增长。
        while (ITEMS.size() > MAX_ITEMS / 2) {
            String oldestKey = null;
            long oldestTime = Long.MAX_VALUE;
            for (Map.Entry<String, Entry> entry : ITEMS.entrySet()) {
                if (entry.getValue().time < oldestTime) {
                    oldestTime = entry.getValue().time;
                    oldestKey = entry.getKey();
                }
            }
            if (oldestKey == null) break;
            ITEMS.remove(oldestKey);
        }
    }

    private static final class Entry {
        final String json;
        final String tokenKey;
        long time;

        Entry(String json, long time, String tokenKey) {
            this.json = json;
            this.time = time;
            this.tokenKey = tokenKey;
        }
    }

    private static String tokenKey(String token) {
        if (TextUtils.isEmpty(token)) return "";
        try {
            java.security.MessageDigest digest = java.security.MessageDigest.getInstance("SHA-256");
            byte[] bytes = digest.digest(token.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            StringBuilder id = new StringBuilder(32);
            for (int i = 0; i < 16; i++) id.append(String.format(java.util.Locale.US, "%02x", bytes[i]));
            return id.toString();
        } catch (Throwable e) {
            return Integer.toHexString(token.hashCode());
        }
    }
}
