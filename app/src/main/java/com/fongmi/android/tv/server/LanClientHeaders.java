package com.fongmi.android.tv.server;

import com.fongmi.android.tv.bean.Device;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/** Headers a first-party client must send so a paired target can identify it. */
public final class LanClientHeaders {

    private LanClientHeaders() {
    }

    /**
     * Always sends the device id (so a refusal can say "not paired" instead of "unknown"), and the
     * credential only when this device holds one for that target. The display name rides along as a
     * percent-encoded field so the receiver can list paired devices by name instead of by digest.
     */
    public static Map<String, String> of(String deviceUuid, String credential) {
        Map<String, String> headers = new LinkedHashMap<>();
        String device = trim(deviceUuid);
        if (device.isEmpty()) return headers;
        headers.put(LanActionGate.HEADER_DEVICE, device);
        String secret = trim(credential);
        if (!secret.isEmpty()) headers.put(LanActionGate.HEADER_CREDENTIAL, secret);
        String name = deviceName();
        if (!name.isEmpty()) headers.put(LanActionGate.HEADER_DEVICE_NAME, encodeName(name));
        return headers;
    }

    /** 设备名拿不到（纯 JVM 单元测试、极端机型）就当成没有这个名字，不影响授权请求本身。 */
    private static String deviceName() {
        try {
            return trim(Device.identityName());
        } catch (Throwable ignored) {
            return "";
        }
    }

    /** Percent-encode the name for an HTTP field: non-ASCII is rejected by OkHttp's header checks. */
    static String encodeName(String name) {
        try {
            return URLEncoder.encode(name.length() > MAX_NAME_CHARS ? name.substring(0, MAX_NAME_CHARS) : name,
                    StandardCharsets.UTF_8.name()).replace("+", "%20");
        } catch (Exception e) {
            return "";
        }
    }

    private static final int MAX_NAME_CHARS = 48;

    private static String trim(String value) {
        return value == null ? "" : value.trim();
    }
}
