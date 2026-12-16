package com.fongmi.android.tv.server;

import android.text.TextUtils;

import com.github.catvod.utils.Prefers;
import com.fongmi.android.tv.bean.Device;

import org.json.JSONObject;

import java.security.SecureRandom;
import java.util.Locale;

/**
 * 局域网已配对设备的语音令牌。
 *
 * <p>本机（回环）语音不需要令牌；同一局域网里已被“局域网控制授权”配对过的设备，
 * 在配对成功时经 TLS 通道一次性下发一枚仅用于 {@code /voice} 的令牌，之后发语音指令
 * 带上 {@code device} 与 {@code token} 即可，不必再在电视上弹一次“允许语音控制”。
 * 这样整机只有一套授权：局域网接收开关 + 配对列表。</p>
 *
 * <p>令牌只在应用私有 SharedPreferences 里保存，每个设备一枚 32 位十六进制随机串；
 * 设备从配对列表里被移除后，令牌立刻失效（{@link #matches} 每次都核对配对列表）。</p>
 */
public final class VoiceDeviceTokens {

    /** 配对响应里携带语音令牌的响应头。 */
    public static final String HEADER = "X-WebHtv-Voice";

    private static final String KEY = "voice_device_tokens";
    private static final int TOKEN_CHARS = 32;
    private static final SecureRandom RANDOM = new SecureRandom();

    private VoiceDeviceTokens() {
    }

    /** 为一台已配对设备签发语音令牌；重复签发会覆盖旧值。 */
    public static synchronized String issue(String device) {
        if (TextUtils.isEmpty(device)) return "";
        String token = randomToken();
        try {
            JSONObject object = tokens();
            object.put(device, token);
            Prefers.put(KEY, object.toString());
        } catch (Exception e) {
            return "";
        }
        return token;
    }

    public static synchronized void revoke(String device) {
        if (TextUtils.isEmpty(device)) return;
        try {
            JSONObject object = tokens();
            object.remove(device);
            Prefers.put(KEY, object.toString());
        } catch (Exception ignored) {
        }
    }

    /**
     * 校验令牌：设备必须仍在配对列表里，令牌必须与签发的一致。
     * 配对被撤销后这里直接返回 false，不需要在撤销路径上再挂清理代码。
     */
    public static boolean matches(String device, String token) {
        if (TextUtils.isEmpty(device) || TextUtils.isEmpty(token)) return false;
        if (!LanPeers.get().partners().containsKey(device)) {
            revoke(device);
            return false;
        }
        String expected = tokens().optString(device, "");
        return !expected.isEmpty() && constantTimeEquals(expected, token);
    }

    /** 已配对设备如果是本机自己（一般不会发生），不要签发，避免自我授权。 */
    public static boolean isSelf(String device) {
        return !TextUtils.isEmpty(device) && device.equals(Device.identityUuid());
    }

    private static JSONObject tokens() {
        try {
            return new JSONObject(Prefers.getString(KEY, "{}"));
        } catch (Exception e) {
            return new JSONObject();
        }
    }

    private static boolean constantTimeEquals(String expected, String actual) {
        if (expected.length() != actual.length()) return false;
        int diff = 0;
        for (int i = 0; i < expected.length(); i++) diff |= expected.charAt(i) ^ actual.charAt(i);
        return diff == 0;
    }

    private static String randomToken() {
        StringBuilder builder = new StringBuilder(TOKEN_CHARS);
        for (int i = 0; i < TOKEN_CHARS; i++) builder.append(Integer.toHexString(RANDOM.nextInt(16)));
        return builder.toString().toLowerCase(Locale.ROOT);
    }
}
