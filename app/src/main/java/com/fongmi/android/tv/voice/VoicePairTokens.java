package com.fongmi.android.tv.voice;

import android.text.TextUtils;

import com.github.catvod.utils.Prefers;

import org.json.JSONObject;

/**
 * 本机保存的、各已配对接收端的语音令牌。
 *
 * <p>配对成功时接收端会经 TLS 响应头下发一枚只用于 {@code /voice} 的令牌，按主机名记住
 * （端口会变，换端口不用重新配对）。之后语音面板发指令直接带这枚令牌，
 * 不再触发接收端弹“允许语音控制”。令牌随配对撤销即时失效：接收端每次都会核对配对列表。</p>
 */
public final class VoicePairTokens {

    private static final String KEY = "voice_pair_tokens";

    private VoicePairTokens() {
    }

    public static void put(String url, String token) {
        String host = hostOf(url);
        if (TextUtils.isEmpty(host) || TextUtils.isEmpty(token)) return;
        try {
            JSONObject object = store();
            object.put(host, token);
            Prefers.put(KEY, object.toString());
        } catch (Exception ignored) {
        }
    }

    public static String get(String url) {
        String host = hostOf(url);
        if (TextUtils.isEmpty(host)) return "";
        return store().optString(host, "");
    }

    public static void remove(String url) {
        String host = hostOf(url);
        if (TextUtils.isEmpty(host)) return;
        try {
            JSONObject object = store();
            object.remove(host);
            Prefers.put(KEY, object.toString());
        } catch (Exception ignored) {
        }
    }

    private static JSONObject store() {
        try {
            return new JSONObject(Prefers.getString(KEY, "{}"));
        } catch (Exception e) {
            return new JSONObject();
        }
    }

    /** 只按主机名记，端口换了也复用同一枚令牌。 */
    private static String hostOf(String url) {
        String host = url == null ? "" : url.replace("http://", "").replace("https://", "");
        int index = host.indexOf(':');
        if (index >= 0) host = host.substring(0, index);
        index = host.indexOf('/');
        if (index >= 0) host = host.substring(0, index);
        return host.trim();
    }
}
