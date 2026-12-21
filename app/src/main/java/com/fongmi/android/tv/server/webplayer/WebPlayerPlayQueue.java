package com.fongmi.android.tv.server.webplayer;

import android.text.TextUtils;

import com.github.catvod.crawler.SpiderDebug;
import com.github.catvod.utils.Json;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 手机端 WebHome 嗅探结果 -> 网页端播放包的缓冲。
 *
 * <p>网页端不解析剧集，只按这个结构展示和播放：
 * 当前集带 mediaUrl，其他集只带 pageUrl；用户点到没有 mediaUrl 的集时，
 * 网页端再请求 /webplayer/episode 由手机端 WebView 解析。
 *
 * <p>用长轮询而不是 SSE：NanoHTTPD 的流式响应在部分浏览器/代理上会被缓冲，
 * 这里只需要“最新一包”和递增版本号，长轮询更稳，也不会长期占住响应流。
 */
public final class WebPlayerPlayQueue {

    private static final String TAG = "webplayer-queue";
    private static final long TTL_MS = 10 * 60 * 1000L;
    private static final int MAX_EPISODES = 10000;
    private static final int MAX_FLAGS = 16;

    private static final Map<String, Snapshot> LATEST = new ConcurrentHashMap<>();
    private static final AtomicLong LAST_REV = new AtomicLong();

    private WebPlayerPlayQueue() {
    }

    public static void publishVod(JsonObject payload) {
        publishVod(WebPlayerToken.get(), payload);
    }

    /** 只构建播放包，不写入长轮询队列；供 /webplayer/sniff 立即返回给前端。 */
    static JsonObject build(String token, JsonObject payload) {
        try {
            return buildVod(token, payload);
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "build failed: %s", e.getMessage());
            return null;
        }
    }

    public static void publishVod(String token, JsonObject payload) {
        if (payload == null) return;
        try {
            JsonObject play = buildVod(token, payload);
            if (play != null) publish(token, play);
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "publishVod failed: %s", e.getMessage());
        }
    }

    public static void publishSingle(String url, String name, String pic, JsonElement headers) {
        publishSingle(WebPlayerToken.get(), url, name, pic, headers);
    }

    public static void publishSingle(String token, String url, String name, String pic, JsonElement headers) {
        if (TextUtils.isEmpty(url)) return;
        try {
            JsonObject play = new JsonObject();
            play.addProperty("id", "webhome-" + System.currentTimeMillis());
            play.addProperty("name", TextUtils.isEmpty(name) ? url : name);
            play.addProperty("pic", pic == null ? "" : pic);
            play.addProperty("mark", "播放");
            play.addProperty("currentFlag", 0);
            play.addProperty("currentIndex", 0);
            play.addProperty("currentUrl", url);
            String headerKey = WebPlayerHeaderStore.put(token, headers);
            if (!TextUtils.isEmpty(headerKey)) play.addProperty("headerKey", headerKey);
            JsonObject group = new JsonObject();
            group.addProperty("name", "直链");
            JsonArray episodes = new JsonArray();
            JsonObject ep = new JsonObject();
            ep.addProperty("name", "播放");
            ep.addProperty("mediaUrl", url);
            episodes.add(ep);
            group.add("episodes", episodes);
            JsonArray flags = new JsonArray();
            flags.add(group);
            play.add("flags", flags);
            publish(token, play);
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "publishSingle failed: %s", e.getMessage());
        }
    }

    /**
     * 返回该令牌下比 since 新的包；没有就返回 null。超过 TTL 的包直接丢掉，
     * 避免用户重新打开网页时把十分钟前的推送又自动播一遍。
     */
    public static Snapshot latest(String token, long since) {
        long now = System.currentTimeMillis();
        LATEST.entrySet().removeIf(entry -> now - entry.getValue().time > TTL_MS);
        Snapshot snapshot = LATEST.get(tokenKey(token));
        if (snapshot == null) return null;
        return snapshot.rev > since ? snapshot : null;
    }

    private static void publish(String token, JsonObject play) {
        long now = System.currentTimeMillis();
        LATEST.entrySet().removeIf(entry -> now - entry.getValue().time > TTL_MS);
        long rev = LAST_REV.updateAndGet(last -> Math.max(now, last + 1));
        JsonObject root = new JsonObject();
        root.addProperty("rev", rev);
        root.addProperty("ts", now);
        root.add("play", play);
        LATEST.put(tokenKey(token), new Snapshot(rev, now, root.toString()));
        SpiderDebug.log(TAG, "publish rev=%s name=%s bytes=%s", rev,
                play.has("name") ? play.get("name").getAsString() : "", root.toString().length());
    }

    private static JsonObject buildVod(String token, JsonObject payload) {
        JsonArray source = payload.has("episodes") && payload.get("episodes").isJsonArray()
                ? payload.getAsJsonArray("episodes") : null;
        if (source == null || source.size() == 0) source = fromPlayUrl(payload);
        if (source == null || source.size() == 0) {
            String url = first(Json.safeString(payload, "url"), Json.safeString(payload, "mediaUrl"));
            if (TextUtils.isEmpty(url)) return null;
            source = new JsonArray();
            JsonObject ep = new JsonObject();
            ep.addProperty("name", "播放");
            ep.addProperty("mediaUrl", url);
            source.add(ep);
        }

        String name = first(Json.safeString(payload, "vod_name"), Json.safeString(payload, "title"), "WebHome");
        String pic = first(Json.safeString(payload, "vod_pic"), Json.safeString(payload, "pic"));
        String mark = first(Json.safeString(payload, "mark"), "01");
        String headerKey = WebPlayerHeaderStore.put(token, payload.get("headers"));
        String defaultFlag = firstFlag(payload);
        if (TextUtils.isEmpty(defaultFlag)) defaultFlag = "WebHome";

        Map<String, JsonArray> groups = new LinkedHashMap<>();
        for (int i = 0; i < source.size() && i < MAX_EPISODES; i++) {
            JsonElement element = source.get(i);
            if (element == null || !element.isJsonObject()) continue;
            JsonObject object = element.getAsJsonObject();
            String flag = first(Json.safeString(object, "flag"), defaultFlag);
            String epName = first(Json.safeString(object, "name"), String.format("%02d", i + 1));
            String pageUrl = first(Json.safeString(object, "pageUrl"), Json.safeString(object, "href"));
            String mediaUrl = Json.safeString(object, "mediaUrl");
            String url = first(mediaUrl, pageUrl, Json.safeString(object, "url"));
            if (TextUtils.isEmpty(url)) continue;
            JsonArray episodes = groups.get(flag);
            if (episodes == null) {
                if (groups.size() >= MAX_FLAGS) continue;
                episodes = new JsonArray();
                groups.put(flag, episodes);
            }
            JsonObject ep = new JsonObject();
            ep.addProperty("name", epName.replace("$", " ").replace("#", " "));
            if (!TextUtils.isEmpty(mediaUrl)) ep.addProperty("mediaUrl", mediaUrl);
            if (!TextUtils.isEmpty(pageUrl)) ep.addProperty("pageUrl", pageUrl);
            if (TextUtils.isEmpty(mediaUrl) && TextUtils.isEmpty(pageUrl)) ep.addProperty("mediaUrl", url);
            String format = Json.safeString(object, "format");
            if (!TextUtils.isEmpty(format)) ep.addProperty("format", format);
            episodes.add(ep);
        }
        if (groups.isEmpty()) return null;

        int currentFlag = 0;
        int currentIndex = 0;
        String currentUrl = "";
        boolean located = false;

        // 多线路里“第01集”会重复出现，只按 mark 找会永远落在第一条线路。
        // 嗅探结果带了当前真实 pageUrl，优先按 URL 定位到当前线路和当前集。
        String currentPage = first(Json.safeString(payload, "pageUrl"), Json.safeString(payload, "currentPageUrl"));
        if (!TextUtils.isEmpty(currentPage)) {
            int flagIndex = 0;
            for (Map.Entry<String, JsonArray> entry : groups.entrySet()) {
                JsonArray episodes = entry.getValue();
                for (int i = 0; i < episodes.size(); i++) {
                    JsonObject ep = episodes.get(i).getAsJsonObject();
                    if (TextUtils.equals(currentPage, Json.safeString(ep, "pageUrl"))) {
                        currentFlag = flagIndex;
                        currentIndex = i;
                        currentUrl = Json.safeString(ep, "mediaUrl");
                        located = true;
                        break;
                    }
                }
                if (located) break;
                flagIndex++;
            }
        }

        int flagIndex = 0;
        for (Map.Entry<String, JsonArray> entry : groups.entrySet()) {
            if (located) break;
            JsonArray episodes = entry.getValue();
            int found = -1;
            for (int i = 0; i < episodes.size(); i++) {
                JsonObject ep = episodes.get(i).getAsJsonObject();
                if (ep.has("name") && mark.equals(ep.get("name").getAsString())) {
                    found = i;
                    break;
                }
            }
            if (found >= 0) {
                currentFlag = flagIndex;
                currentIndex = found;
                // 当前集只有 pageUrl 时保持 currentUrl 为空，前端会走 /episode 解析；
                // 不能把 pageUrl 当媒体地址发出去。
                currentUrl = Json.safeString(episodes.get(found).getAsJsonObject(), "mediaUrl");
                located = true;
                break;
            }
            flagIndex++;
        }
        // mark 没命中（例如多线路里同名集的首条不在第一组）时，选第一集有直链的。
        if (!located) {
            for (int f = 0; f < groups.size() && !located; f++) {
                JsonArray episodes = groupAt(groups, f);
                if (episodes == null) continue;
                for (int i = 0; i < episodes.size(); i++) {
                    JsonObject ep = episodes.get(i).getAsJsonObject();
                    if (ep.has("mediaUrl")) {
                        currentFlag = f;
                        currentIndex = i;
                        currentUrl = ep.get("mediaUrl").getAsString();
                        located = true;
                        break;
                    }
                }
            }
        }
        if (!located && groups.size() > 0) {
            JsonArray episodes = groupAt(groups, 0);
            if (episodes != null && episodes.size() > 0) {
                currentFlag = 0;
                currentIndex = 0;
            }
        }

        JsonArray flags = new JsonArray();
        for (Map.Entry<String, JsonArray> entry : groups.entrySet()) {
            JsonObject group = new JsonObject();
            group.addProperty("name", entry.getKey());
            group.add("episodes", entry.getValue());
            flags.add(group);
        }

        JsonObject play = new JsonObject();
        play.addProperty("id", first(Json.safeString(payload, "vod_id"), "webhome-" + System.currentTimeMillis()));
        play.addProperty("name", name);
        play.addProperty("pic", pic);
        play.addProperty("mark", mark);
        play.addProperty("currentFlag", currentFlag);
        play.addProperty("currentIndex", currentIndex);
        play.addProperty("currentUrl", currentUrl);
        if (!TextUtils.isEmpty(headerKey)) play.addProperty("headerKey", headerKey);
        play.add("flags", flags);
        return play;
    }

    private static JsonArray groupAt(Map<String, JsonArray> groups, int index) {
        int at = 0;
        for (JsonArray array : groups.values()) {
            if (at == index) return array;
            at++;
        }
        return null;
    }

    /** vod_play_from 可能是字符串（$$$ 分隔）或数组；只取第一条线路名。 */
    private static String firstFlag(JsonObject payload) {
        JsonElement element = payload.get("vod_play_from");
        if (element == null || element.isJsonNull()) return "";
        if (element.isJsonPrimitive()) {
            String value = element.getAsString();
            int cut = value.indexOf("$$$");
            return cut < 0 ? value : value.substring(0, cut);
        }
        if (element.isJsonArray() && element.getAsJsonArray().size() > 0) {
            JsonElement first = element.getAsJsonArray().get(0);
            return first != null && first.isJsonPrimitive() ? first.getAsString() : "";
        }
        return "";
    }

    /** 兜底：没有 episodes 数组时从 vod_play_from / vod_play_url 的 $# 串还原。 */
    private static JsonArray fromPlayUrl(JsonObject payload) {
        String from = payload.has("vod_play_from") && payload.get("vod_play_from").isJsonPrimitive()
                ? payload.get("vod_play_from").getAsString() : "";
        String urls = payload.has("vod_play_url") && payload.get("vod_play_url").isJsonPrimitive()
                ? payload.get("vod_play_url").getAsString() : "";
        if (TextUtils.isEmpty(urls)) return null;
        JsonArray out = new JsonArray();
        String[] names = from.split("\\$\\$\\$");
        String[] lines = urls.split("\\$\\$\\$");
        for (int line = 0; line < lines.length; line++) {
            String flag = line < names.length && !TextUtils.isEmpty(names[line]) ? names[line] : "WebHome";
            String[] parts = lines[line].split("#");
            for (String part : parts) {
                if (TextUtils.isEmpty(part)) continue;
                int cut = part.indexOf('$');
                JsonObject ep = new JsonObject();
                ep.addProperty("name", cut < 0 ? "播放" : part.substring(0, cut));
                ep.addProperty("mediaUrl", cut < 0 ? part : part.substring(cut + 1));
                ep.addProperty("flag", flag);
                out.add(ep);
            }
        }
        return out.size() == 0 ? null : out;
    }

    private static String first(String... values) {
        for (String value : values) if (!TextUtils.isEmpty(value)) return value;
        return "";
    }

    private static String tokenKey(String token) {
        if (TextUtils.isEmpty(token)) return "";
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

    public static final class Snapshot {
        public final long rev;
        public final long time;
        public final String json;

        Snapshot(long rev, long time, String json) {
            this.rev = rev;
            this.time = time;
            this.json = json;
        }
    }
}
