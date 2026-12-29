package com.fongmi.android.tv.ui.debug;

import com.fongmi.android.tv.server.LanAccess;

import fi.iki.elonen.NanoHTTPD;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Locale;

/** Process-scoped, short-lived, explicit authorization for LAN log access. */
public final class DebugLogShareAccess {
    public static final String QUERY_PARAMETER = "share";
    public static final String COOKIE_NAME = "webhtv_diag";
    public static final long TTL_MS = 15L * 60L * 1000L;
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final char[] HEX = "0123456789abcdef".toCharArray();
    private static volatile String activeToken;
    private static volatile long expiresAtMs;

    private DebugLogShareAccess() {
    }

    public static synchronized String enable() {
        byte[] bytes = new byte[16];
        RANDOM.nextBytes(bytes);
        StringBuilder token = new StringBuilder(bytes.length * 2);
        for (byte value : bytes) {
            token.append(HEX[(value >>> 4) & 15]).append(HEX[value & 15]);
        }
        activeToken = token.toString();
        expiresAtMs = System.currentTimeMillis() + TTL_MS;
        return activeToken;
    }

    public static synchronized void disable() {
        activeToken = null;
        expiresAtMs = 0L;
    }

    public static boolean isEnabled() {
        return tokenValid(activeToken, System.currentTimeMillis());
    }

    public static String token() {
        return isEnabled() ? activeToken : "";
    }

    public static long remainingMs() {
        return isEnabled() ? Math.max(0, expiresAtMs - System.currentTimeMillis()) : 0L;
    }

    public static boolean tokenValid(String candidate, long nowMs) {
        String current = activeToken;
        long expiry = expiresAtMs;
        if (current == null || candidate == null || nowMs >= expiry || candidate.length() != current.length()) return false;
        int difference = 0;
        byte[] expected = current.getBytes(StandardCharsets.US_ASCII);
        byte[] actual = candidate.getBytes(StandardCharsets.US_ASCII);
        for (int i = 0; i < expected.length; i++) difference |= expected[i] ^ actual[i];
        return difference == 0;
    }

    public static boolean hasValidCookie(String cookieHeader) {
        if (cookieHeader == null || cookieHeader.isEmpty()) return false;
        for (String pair : cookieHeader.split(";")) {
            int equal = pair.indexOf('=');
            if (equal < 0 || !COOKIE_NAME.equals(pair.substring(0, equal).trim())) continue;
            return tokenValid(pair.substring(equal + 1).trim(), System.currentTimeMillis());
        }
        return false;
    }

    public static String setCookieHeader() {
        long maxAgeSeconds = Math.max(1, remainingMs() / 1000);
        return COOKIE_NAME + "=" + token() + "; Max-Age=" + maxAgeSeconds + "; Path=/debug/; HttpOnly; SameSite=Strict";
    }

    public static boolean isLoopbackAddress(String remoteAddress) {
        if (remoteAddress == null) return false;
        String address = remoteAddress.trim().toLowerCase(Locale.ROOT);
        return "127.0.0.1".equals(address) || "::1".equals(address)
                || "0:0:0:0:0:0:0:1".equals(address) || "::ffff:127.0.0.1".equals(address);
    }

    public static boolean authorize(NanoHTTPD.IHTTPSession session) {
        if (session == null) return false;
        // 时序：本机（回环或本机网卡地址）最先放行，15 分钟令牌判定不参与。
        if (LanAccess.isLocalOrigin(session.getRemoteIpAddress())) return true;
        String candidate = session.getParms().get(QUERY_PARAMETER);
        if (tokenValid(candidate, System.currentTimeMillis())) return true;
        return hasValidCookie(session.getHeaders().get("cookie"));
    }
}
