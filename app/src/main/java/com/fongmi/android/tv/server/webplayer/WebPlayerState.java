package com.fongmi.android.tv.server.webplayer;

import android.text.TextUtils;

import com.fongmi.android.tv.server.Server;
import com.github.catvod.crawler.SpiderDebug;
import com.github.catvod.utils.Prefers;

import java.util.ArrayList;
import java.util.List;

/**
 * 网播服务的开关状态与对外链接。
 * <p>
 * 说明：本地 HTTP 服务（Nano）是由 App 主进程统一托管的，代理、管理页、投屏都在用它，
 * 所以「关闭网播服务」不是真的把端口停掉，而是让 /webplayer 整条路径拒绝服务——
 * 这样既不会连带打断别的功能，关掉之后外部也真的打不开网播页面。
 */
public final class WebPlayerState {

    private static final String KEY = "web_player_enabled";
    private static final String TAG = "webplayer";

    private WebPlayerState() {
    }

    /** 默认关闭：用户必须显式开启，避免装完就对外裸开一个播放页面。 */
    public static boolean isEnabled() {
        try {
            return Prefers.getBoolean(KEY, false);
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "state read failed: %s", e.getMessage());
            return false;
        }
    }

    public static void setEnabled(boolean enabled) {
        try {
            Prefers.put(KEY, enabled);
            SpiderDebug.log(TAG, "service %s", enabled ? "enabled" : "disabled");
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "state write failed: %s", e.getMessage());
        }
    }

    /**
     * 给浏览器用的完整链接：http://<局域网IP>:<端口>/webplayer?k=<令牌>。
     * 端口没就绪时 Server.getAddress 会先等一小会儿；仍拿不到就返回空串，
     * 由调用方提示，绝不拼出 : -1 这种坏地址。
     */
    public static String link() {
        List<String> links = links();
        return links.isEmpty() ? "" : links.get(0);
    }

    /** 全部令牌对应的访问链接，顺序与令牌列表一致；地址没就绪时返回空列表。 */
    public static List<String> links() {
        List<String> links = new ArrayList<>();
        try {
            String base = base();
            if (base.isEmpty()) return links;
            for (String token : WebPlayerToken.list()) {
                if (!TextUtils.isEmpty(token)) links.add(link(base, token));
            }
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "links failed: %s", e.getMessage());
        }
        return links;
    }

    /** 指定令牌的访问链接；地址没就绪时返回空串。 */
    public static String link(String token) {
        try {
            if (TextUtils.isEmpty(token)) return "";
            String base = base();
            return base.isEmpty() ? "" : link(base, token);
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "link failed: %s", e.getMessage());
            return "";
        }
    }

    private static String base() {
        String base = Server.get().getAddress(false);
        if (isBadAddress(base)) base = Server.get().getAddress(true);
        return isBadAddress(base) ? "" : base.replaceAll("/+$", "");
    }

    private static String link(String base, String token) {
        return base + WebPlayerApi.PATH + "?k=" + token;
    }

    private static boolean isBadAddress(String value) {
        return TextUtils.isEmpty(value) || value.contains(":-1") || value.contains("://:");
    }
}
