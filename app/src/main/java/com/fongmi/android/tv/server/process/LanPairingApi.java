package com.fongmi.android.tv.server.process;

import com.fongmi.android.tv.server.LanActionGate;
import com.fongmi.android.tv.server.LanPairingEndpoint;
import com.fongmi.android.tv.server.LanPeerStore;
import com.fongmi.android.tv.server.LanPeers;
import com.fongmi.android.tv.server.Nano;
import com.fongmi.android.tv.server.VoiceDeviceTokens;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import fi.iki.elonen.NanoHTTPD.IHTTPSession;
import fi.iki.elonen.NanoHTTPD.Method;
import fi.iki.elonen.NanoHTTPD.Response;

public final class LanPairingApi {
    public Response handle(IHTTPSession session) throws IOException {
        if (session.getMethod() != Method.POST) return Nano.error(Response.Status.METHOD_NOT_ALLOWED, "POST required");
        if (!LanPeers.get().isEnabled()) return Nano.error(Response.Status.FORBIDDEN, "LAN access disabled");
        if (!session.getParameters().isEmpty()) return Nano.error(Response.Status.BAD_REQUEST, "Query not allowed");
        String contentType = session.getHeaders().get("content-type");
        if (contentType == null || !contentType.toLowerCase(java.util.Locale.ROOT).startsWith("text/plain")) {
            return Nano.error(Response.Status.UNSUPPORTED_MEDIA_TYPE, "text/plain required");
        }
        if (!"8".equals(session.getHeaders().get("content-length"))) {
            return Nano.error(Response.Status.BAD_REQUEST, "Invalid pairing request");
        }
        String device = LanActionGate.header(session.getHeaders(), LanActionGate.HEADER_DEVICE);
        if (device.isEmpty()) return Nano.error(Response.Status.BAD_REQUEST, "Invalid pairing request");
        InputStream input = session.getInputStream();
        byte[] digits = new byte[8];
        for (int i = 0; i < digits.length; i++) {
            int digit = input.read();
            if (digit < '0' || digit > '9') return Nano.error(Response.Status.BAD_REQUEST, "Invalid pairing request");
            digits[i] = (byte) digit;
        }
        LanPairingEndpoint.Result result = LanPairingEndpoint.handle(LanPeers.get(), device, new String(digits, StandardCharsets.US_ASCII));
        Response.Status status = Response.Status.lookup(result.status());
        Response response = Nano.error(status == null ? Response.Status.INTERNAL_ERROR : status, result.body());
        response.addHeader("Cache-Control", "no-store");
        // 配对成功时经这条 TLS 通道一次性下发语音令牌：之后手机端发 /voice 直接带上它，
        // 不必再在电视上弹一次语音授权（整机只有“局域网控制授权”这一套授权）。
        if (result.allowed()) {
            // 配对成功就把发送端名字记下来：设备之后不在线时，「管理已配对设备」也能显示名字。
            LanPeerStore.putName(device, LanActionGate.deviceName(session.getHeaders()));
            // 配对成功的这一刻就记下来源地址：之后这台设备用浏览器打开本机网页时，
            // 明文端凭这个地址认出「它是已配对的那台设备」，不再因为浏览器不带凭据被拒。
            LanPeerStore.putAddress(device, session.getRemoteIpAddress());
            String voice = VoiceDeviceTokens.issue(device);
            if (!voice.isEmpty()) response.addHeader(VoiceDeviceTokens.HEADER, voice);
        }
        return response;
    }
}
