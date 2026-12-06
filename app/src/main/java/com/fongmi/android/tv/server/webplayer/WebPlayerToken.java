package com.fongmi.android.tv.server.webplayer;

import android.text.TextUtils;

import com.github.catvod.utils.Prefers;
import com.github.catvod.crawler.SpiderDebug;

import java.security.SecureRandom;
import java.util.Locale;

/**
 * 网播服务令牌：只存在本机偏好里，用来给浏览器端的入口和数据接口做鉴权。
 * <p>
 * 设计取舍：
 * 1. 不用固定密码——用户无法预知该填什么，也容易被猜；这里用 16 位十六进制随机串，
 *    拼进链接里，手机端复制给浏览器即可。
 * 2. 令牌改了立刻生效：每次校验都读偏好，不做进程内缓存，避免"重新生成后旧链接还能用"。
 * 3. 任何异常都不能让服务起不来：取不到就当作没有令牌，由调用方决定拒绝还是放行。
 */
public final class WebPlayerToken {

    private static final String KEY = "web_player_token";
    private static final int DEFAULT_LENGTH = 16;
    private static final int MIN_LENGTH = 6;
    private static final int MAX_LENGTH = 64;

    private WebPlayerToken() {
    }

    /** 取当前令牌；没有就生成一个并持久化。 */
    public static synchronized String get() {
        try {
            String token = Prefers.getString(KEY);
            if (isValid(token)) return token;
            return regenerate();
        } catch (Throwable e) {
            SpiderDebug.log("webplayer", "token get failed: %s", e.getMessage());
            return "";
        }
    }

    /** 重新生成；旧令牌立即失效。 */
    public static synchronized String regenerate() {
        try {
            return generate(DEFAULT_LENGTH);
        } catch (Throwable e) {
            SpiderDebug.log("webplayer", "token regenerate failed: %s", e.getMessage());
            return "";
        }
    }

    /** 按指定长度生成（6–64），生成后立即生效。 */
    public static synchronized String generate(int length) {
        try {
            int len = Math.max(MIN_LENGTH, Math.min(MAX_LENGTH, length));
            String token = random(len);
            Prefers.put(KEY, token);
            SpiderDebug.log("webplayer", "token generated len=%s", token.length());
            return token;
        } catch (Throwable e) {
            SpiderDebug.log("webplayer", "token generate failed: %s", e.getMessage());
            return "";
        }
    }

    /**
     * 手动设置令牌：只允许 URL 安全的字母、数字、下划线和短横线，长度 6–64。
     * 返回空串表示成功，否则返回给用户看的错误原因。
     */
    public static synchronized String set(String value) {
        String token = value == null ? "" : value.trim();
        if (token.length() < MIN_LENGTH || token.length() > MAX_LENGTH) {
            return "长度需要 " + MIN_LENGTH + "–" + MAX_LENGTH + " 位";
        }
        for (int i = 0; i < token.length(); i++) {
            char c = token.charAt(i);
            boolean ok = (c >= '0' && c <= '9') || (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || c == '_' || c == '-';
            if (!ok) return "只能使用字母、数字、下划线和短横线";
        }
        try {
            Prefers.put(KEY, token);
            SpiderDebug.log("webplayer", "token set len=%s", token.length());
            return "";
        } catch (Throwable e) {
            return "保存失败：" + e.getMessage();
        }
    }

    /**
     * 校验请求令牌。
     * <p>
     * 空令牌一律拒绝：不能因为"没配置"就把接口裸开。
     */
    public static boolean check(String value) {
        try {
            String token = Prefers.getString(KEY);
            if (!isValid(token)) {
                SpiderDebug.log("webplayer", "auth rejected: no token configured");
                return false;
            }
            boolean ok = isValid(value) && constantTimeEquals(token, value.trim());
            if (!ok) SpiderDebug.log("webplayer", "auth rejected: provided=%s", mask(value));
            return ok;
        } catch (Throwable e) {
            SpiderDebug.log("webplayer", "auth check failed: %s", e.getMessage());
            return false;
        }
    }

    private static boolean isValid(String token) {
        if (TextUtils.isEmpty(token)) return false;
        if (token.length() < MIN_LENGTH || token.length() > MAX_LENGTH) return false;
        for (int i = 0; i < token.length(); i++) {
            char c = token.charAt(i);
            boolean ok = (c >= '0' && c <= '9') || (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || c == '_' || c == '-';
            if (!ok) return false;
        }
        return true;
    }

    /** 定长比较，避免按字节提前返回泄露令牌前缀。 */
    private static boolean constantTimeEquals(String a, String b) {
        if (a.length() != b.length()) return false;
        int diff = 0;
        for (int i = 0; i < a.length(); i++) diff |= a.charAt(i) ^ b.charAt(i);
        return diff == 0;
    }

    private static String random(int length) {
        final String alphabet = "abcdefghijklmnopqrstuvwxyz0123456789";
        StringBuilder builder = new StringBuilder(length);
        SecureRandom random = new SecureRandom();
        for (int i = 0; i < length; i++) builder.append(alphabet.charAt(random.nextInt(alphabet.length())));
        return builder.toString();
    }

    /** 日志里只留前 4 位，够定位又不至于把令牌写进日志。 */
    private static String mask(String value) {
        if (TextUtils.isEmpty(value)) return "empty";
        return value.length() <= 4 ? "****" : value.substring(0, 4) + "****(" + value.length() + ")";
    }
}
