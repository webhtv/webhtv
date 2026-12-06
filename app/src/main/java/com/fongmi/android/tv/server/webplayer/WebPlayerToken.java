package com.fongmi.android.tv.server.webplayer;

import android.text.TextUtils;

import com.github.catvod.crawler.SpiderDebug;
import com.github.catvod.utils.Prefers;

import org.json.JSONArray;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 网播服务令牌：只存在本机偏好里，用来给浏览器端的入口和数据接口做鉴权。
 * <p>
 * 设计取舍：
 * 1. 不用固定密码——用户无法预知该填什么，也容易被猜；这里用 16 位随机串，
 *    拼进链接里，手机端复制给浏览器即可。
 * 2. 支持多个令牌共存：每个令牌都是一份独立身份，校验时逐个比对，任意一个通过即可。
 *    新增/删除令牌立即生效，不需要重启服务。
 * 3. 令牌改了立刻生效：每次校验都读偏好，不做进程内缓存，避免"重新生成后旧链接还能用"。
 * 4. 任何异常都不能让服务起不来：取不到就当作没有令牌，由调用方决定拒绝还是放行。
 */
public final class WebPlayerToken {

    private static final String KEY = "web_player_tokens";
    private static final String LEGACY_KEY = "web_player_token";
    private static final int DEFAULT_LENGTH = 16;
    private static final int MIN_LENGTH = 6;
    private static final int MAX_LENGTH = 64;
    private static final int MAX_TOKENS = 64;

    private WebPlayerToken() {
    }

    /** 取当前首选令牌；一个都没有就生成一个并持久化。 */
    public static synchronized String get() {
        List<String> tokens = list();
        return tokens.isEmpty() ? "" : tokens.get(0);
    }

    /** 全部令牌，按添加顺序返回；调用方可以安全修改返回的列表。 */
    public static synchronized List<String> list() {
        try {
            List<String> tokens = read();
            if (!tokens.isEmpty()) return new ArrayList<>(tokens);
            String legacy = Prefers.getString(LEGACY_KEY, "").trim();
            if (isValid(legacy)) tokens.add(legacy);
            Prefers.remove(LEGACY_KEY);
            if (tokens.isEmpty()) tokens.add(unique(tokens, DEFAULT_LENGTH));
            write(tokens);
            SpiderDebug.log("webplayer", "tokens migrated size=%s", tokens.size());
            return new ArrayList<>(tokens);
        } catch (Throwable e) {
            SpiderDebug.log("webplayer", "token list failed: %s", e.getMessage());
            return Collections.emptyList();
        }
    }

    /** 按指定长度生成并追加一个新令牌（6–64），旧令牌继续有效。 */
    public static synchronized String generate(int length) {
        try {
            List<String> tokens = list();
            if (tokens.size() >= MAX_TOKENS) return "";
            int len = Math.max(MIN_LENGTH, Math.min(MAX_LENGTH, length));
            String token = unique(tokens, len);
            tokens.add(token);
            write(tokens);
            SpiderDebug.log("webplayer", "token generated len=%s size=%s", token.length(), tokens.size());
            return token;
        } catch (Throwable e) {
            SpiderDebug.log("webplayer", "token generate failed: %s", e.getMessage());
            return "";
        }
    }

    /**
     * 手动追加一个令牌：只允许 URL 安全的字母、数字、下划线和短横线，长度 6–64。
     * 返回空串表示成功，否则返回给用户看的错误原因。
     */
    public static synchronized String add(String value) {
        String token = value == null ? "" : value.trim();
        String invalid = validate(token);
        if (!invalid.isEmpty()) return invalid;
        try {
            List<String> tokens = list();
            if (tokens.contains(token)) return "这个令牌已经存在";
            if (tokens.size() >= MAX_TOKENS) return "最多 " + MAX_TOKENS + " 个令牌";
            tokens.add(token);
            write(tokens);
            SpiderDebug.log("webplayer", "token added len=%s size=%s", token.length(), tokens.size());
            return "";
        } catch (Throwable e) {
            return "保存失败：" + e.getMessage();
        }
    }

    /**
     * 删除一个令牌；至少保留一个，避免用户把最后一个删掉后服务直接不可用。
     * 返回空串表示成功，否则返回原因。
     */
    public static synchronized String remove(String value) {
        String token = value == null ? "" : value.trim();
        if (token.isEmpty()) return "令牌为空";
        try {
            List<String> tokens = list();
            if (!tokens.contains(token)) return "令牌不存在";
            if (tokens.size() <= 1) return "至少保留一个令牌";
            tokens.remove(token);
            write(tokens);
            SpiderDebug.log("webplayer", "token removed size=%s", tokens.size());
            return "";
        } catch (Throwable e) {
            return "删除失败：" + e.getMessage();
        }
    }

    /**
     * 校验请求令牌：命中任意一个已保存令牌即通过。
     * <p>
     * 空令牌一律拒绝：不能因为"没配置"就把接口裸开。
     */
    public static boolean check(String value) {
        try {
            String provided = value == null ? "" : value.trim();
            List<String> tokens = list();
            if (tokens.isEmpty()) {
                SpiderDebug.log("webplayer", "auth rejected: no token configured");
                return false;
            }
            boolean ok = false;
            for (String token : tokens) {
                if (constantTimeEquals(token, provided)) ok = true;
            }
            if (!ok) SpiderDebug.log("webplayer", "auth rejected: provided=%s", mask(provided));
            return ok;
        } catch (Throwable e) {
            SpiderDebug.log("webplayer", "auth check failed: %s", e.getMessage());
            return false;
        }
    }

    private static List<String> read() {
        List<String> tokens = new ArrayList<>();
        String raw = Prefers.getString(KEY, "");
        if (TextUtils.isEmpty(raw)) return tokens;
        try {
            JSONArray array = new JSONArray(raw);
            for (int i = 0; i < array.length(); i++) {
                String token = array.optString(i, "").trim();
                if (!isValid(token) || tokens.contains(token)) continue;
                tokens.add(token);
                if (tokens.size() >= MAX_TOKENS) break;
            }
        } catch (Throwable e) {
            SpiderDebug.log("webplayer", "token parse failed: %s", e.getMessage());
            tokens.clear();
        }
        return tokens;
    }

    private static void write(List<String> tokens) {
        JSONArray array = new JSONArray();
        for (String token : tokens) array.put(token);
        Prefers.put(KEY, array.toString());
    }

    private static String validate(String token) {
        if (token.length() < MIN_LENGTH || token.length() > MAX_LENGTH) {
            return "长度需要 " + MIN_LENGTH + "–" + MAX_LENGTH + " 位";
        }
        for (int i = 0; i < token.length(); i++) {
            char c = token.charAt(i);
            boolean ok = (c >= '0' && c <= '9') || (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || c == '_' || c == '-';
            if (!ok) return "只能使用字母、数字、下划线和短横线";
        }
        return "";
    }

    private static boolean isValid(String token) {
        return !TextUtils.isEmpty(token) && validate(token).isEmpty();
    }

    /** 定长比较，避免按字节提前返回泄露令牌前缀。 */
    private static boolean constantTimeEquals(String a, String b) {
        if (a.length() != b.length()) return false;
        int diff = 0;
        for (int i = 0; i < a.length(); i++) diff |= a.charAt(i) ^ b.charAt(i);
        return diff == 0;
    }

    private static String unique(List<String> tokens, int length) {
        String token;
        do {
            token = random(length);
        } while (tokens.contains(token));
        return token;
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
