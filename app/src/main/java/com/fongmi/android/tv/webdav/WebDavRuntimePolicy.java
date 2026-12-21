package com.fongmi.android.tv.webdav;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

final class WebDavRuntimePolicy {
    static String errorCode(Exception failure) {
        WebDavDiagnostic diagnostic = WebDavDiagnostic.from(failure);
        if (diagnostic != null) {
            switch (diagnostic.reason) {
                case HTTP:
                    if (diagnostic.httpStatus == 401 || diagnostic.httpStatus == 403) return "credentials";
                    if (diagnostic.httpStatus == 412) return "refresh";
                    return "http";
                case ETAG: return "server";
                case NETWORK: case HOST: case CONNECT: case TIMEOUT: case TLS: return "network";
                case PASSPHRASE: return "passphrase";
                case BUSY: return "busy";
                case CANCELLED: return "cancelled";
                case VERIFY_MISMATCH: return "verification";
                case FORMAT: return "format";
                case MISSING_INDEX: return "missing_index";
                case LOCAL_IO: return "local_storage";
                case INDEX_CHANGED: return "refresh";
                case MODULE_OWNERSHIP: return "module_ownership";
                default: return "unknown";
            }
        }
        String message = failure.getMessage();
        if ("Conflict versions changed. Sync again to refresh conflicts.".equals(message)) return "refresh";
        if ("Unsupported or failed WebDAV response (HTTP 401)".equals(message)
                || "Unsupported or failed WebDAV response (HTTP 403)".equals(message)) return "credentials";
        if (failure instanceof javax.crypto.AEADBadTagException || "Wrong passphrase or corrupted encrypted sync data".equals(message)) return "passphrase";
        if (failure instanceof java.io.InterruptedIOException && !(failure instanceof java.net.SocketTimeoutException)) return "cancelled";
        if ("WebDAV requires a strong ETag".equals(message)) return "server";
        if ("Unknown encrypted sync format".equals(message)) return "format";
        if (message != null && message.matches("Unsupported or failed WebDAV response \\(HTTP [0-9]{3}\\)")) return "http";
        if (failure instanceof java.net.SocketTimeoutException) return "network";
        String settings = WebDavDiagnostic.settingsErrorCode(failure);
        if (!"settings".equals(settings)) return settings;
        return "unknown";
    }
    static boolean automaticAllowed(boolean foreground, boolean automatic, boolean incognito) {
        return foreground && automatic && !incognito;
    }
    static long delay(long now, long lastRun) {
        return Math.max(3000L, 60000L - Math.max(0L, now - lastRun));
    }
    static String namespace(String url, String account, String vault) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        for (String part : new String[]{url, account, vault}) {
            byte[] bytes = part.getBytes(StandardCharsets.UTF_8);
            digest.update(java.nio.ByteBuffer.allocate(4).putInt(bytes.length).array());
            digest.update(bytes);
        }
        StringBuilder result = new StringBuilder();
        for (byte value : digest.digest()) result.append(String.format(java.util.Locale.ROOT, "%02x", value & 255));
        return result.toString();
    }
}
