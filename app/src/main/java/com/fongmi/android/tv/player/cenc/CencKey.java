package com.fongmi.android.tv.player.cenc;

import android.util.Base64;

import com.github.catvod.utils.Json;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.nio.charset.StandardCharsets;

/**
 * ClearKey 密钥解析。源脚本给的是 JWK 集合（{@code {"keys":[{"kty":"oct","kid":"...","k":"..."}]}}），
 * 也兼容直接给 32 位十六进制串的写法。
 */
public final class CencKey {

    private static final String HEX = "0123456789abcdef";

    private CencKey() {
    }

    public static byte[] parse(String raw) {
        if (raw == null) return null;
        String text = raw.trim();
        if (text.isEmpty()) return null;
        if (text.startsWith("{")) {
            try {
                JsonObject object = Json.parse(text).getAsJsonObject();
                if (object.has("keys") && object.get("keys").isJsonArray()) {
                    JsonArray keys = object.getAsJsonArray("keys");
                    if (keys.size() == 0) return null;
                    JsonElement element = keys.get(0);
                    if (!element.isJsonObject()) return null;
                    JsonObject key = element.getAsJsonObject();
                    if (!key.has("k")) return null;
                    return fromBase64Url(key.get("k").getAsString());
                }
                if (object.has("k")) return fromBase64Url(object.get("k").getAsString());
                if (object.has("key")) return parse(object.get("key").getAsString());
            } catch (Throwable ignored) {
                return null;
            }
        }
        if (text.length() == 32 && isHex(text)) return fromHex(text);
        return fromBase64Url(text);
    }

    private static boolean isHex(String text) {
        for (int i = 0; i < text.length(); i++) if (HEX.indexOf(Character.toLowerCase(text.charAt(i))) < 0 && HEX.toUpperCase().indexOf(Character.toUpperCase(text.charAt(i))) < 0) return false;
        return true;
    }

    public static byte[] fromHex(String text) {
        if (text == null || text.length() % 2 != 0) return null;
        byte[] out = new byte[text.length() / 2];
        for (int i = 0; i < out.length; i++) {
            int hi = Character.digit(text.charAt(i * 2), 16);
            int lo = Character.digit(text.charAt(i * 2 + 1), 16);
            if (hi < 0 || lo < 0) return null;
            out[i] = (byte) ((hi << 4) | lo);
        }
        return out;
    }

    private static byte[] fromBase64Url(String text) {
        try {
            return Base64.decode(text, Base64.URL_SAFE | Base64.NO_WRAP | Base64.NO_PADDING);
        } catch (Throwable ignored) {
        }
        try {
            int mod = text.length() % 4;
            String padded = mod == 0 ? text : text + "====".substring(mod);
            return Base64.decode(padded, Base64.URL_SAFE | Base64.NO_WRAP);
        } catch (Throwable ignored) {
        }
        return null;
    }

    public static String hex(byte[] bytes) {
        if (bytes == null) return "";
        StringBuilder builder = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) builder.append(HEX.charAt((b >> 4) & 0x0f)).append(HEX.charAt(b & 0x0f));
        return builder.toString();
    }

    public static String toHexOrEmpty(byte[] bytes) {
        return hex(bytes);
    }

    static String utf8(byte[] bytes) {
        return new String(bytes, StandardCharsets.UTF_8);
    }
}
