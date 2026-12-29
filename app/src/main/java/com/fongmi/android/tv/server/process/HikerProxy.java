package com.fongmi.android.tv.server.process;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONObject;
import com.fongmi.android.tv.server.Nano;
import com.fongmi.android.tv.server.impl.Process;
import com.fongmi.hiker.engine.HikerProxyRegistry;
import com.github.catvod.crawler.SpiderDebug;

import java.util.HashMap;
import java.util.Map;

import fi.iki.elonen.NanoHTTPD.IHTTPSession;
import fi.iki.elonen.NanoHTTPD.Response;

/**
 * 海阔小程序规则的本地代理（手册「启动代理服务器」）。
 *
 * <p>复用宿主已有的 HTTP 服务端口，不另开端口：路径固定在 {@code /hiker/m3u8/<token>.m3u8}，
 * 这样地址里带 m3u8 字样，播放器才会按 m3u8 处理（手册明确要求）。
 * 每次请求把 query 参数交给规则 JS（MY_PARAMS），返回值可以是纯内容，
 * 也可以是 {@code {body, headers, statusCode}} 做自定义响应。
 */
public class HikerProxy implements Process {

    private static final String PREFIX = "/hiker/m3u8/";
    private static final String M3U8_MIME = "application/vnd.apple.mpegurl";

    @Override
    public boolean isRequest(IHTTPSession session, String url) {
        return url != null && url.startsWith(PREFIX);
    }

    @Override
    public Response doResponse(IHTTPSession session, String url, Map<String, String> files) {
        try {
            String token = url.substring(PREFIX.length());
            int dot = token.indexOf('.');
            if (dot > 0) token = token.substring(0, dot);
            Map<String, String> params = new HashMap<>(session.getParms());
            String result = HikerProxyRegistry.bodyOf(HikerProxyRegistry.execute(token, params));
            return respond(result);
        } catch (Throwable e) {
            SpiderDebug.log("hiker-proxy", "request failed uri=%s error=%s", url, e.toString());
            return Nano.error(e.toString());
        }
    }

    /** 手册扩展：返回 JSON 里可带 body / headers / statusCode；否则固定按 m3u8 返回。 */
    private Response respond(String result) {
        String body = result == null ? "" : result;
        String mime = M3U8_MIME;
        int status = 200;
        Map<String, String> headers = new HashMap<>();
        String trimmed = body.trim();
        if (trimmed.startsWith("{") && trimmed.contains("\"body\"")) {
            try {
                JSONObject json = JSON.parseObject(trimmed);
                if (json != null) {
                    body = json.getString("body") == null ? "" : json.getString("body");
                    if (json.containsKey("statusCode")) status = json.getIntValue("statusCode");
                    JSONObject raw = json.getJSONObject("headers");
                    if (raw != null) {
                        for (String key : raw.keySet()) {
                            String value = raw.getString(key);
                            if ("content-type".equalsIgnoreCase(key)) mime = value;
                            else headers.put(key, value);
                        }
                    }
                }
            } catch (Throwable e) {
                SpiderDebug.log("hiker-proxy", "json response parse failed, fallback to raw: %s", e.toString());
            }
        }
        Response response = Nano.newFixedLengthResponse(statusOf(status), mime, body);
        for (Map.Entry<String, String> entry : headers.entrySet()) response.addHeader(entry.getKey(), entry.getValue());
        SpiderDebug.log("hiker-proxy", "response status=%d mime=%s len=%d", status, mime, body.length());
        return response;
    }

    private Response.IStatus statusOf(int code) {
        Response.IStatus status = Response.Status.lookup(code);
        return status == null ? Response.Status.OK : status;
    }

    /** 宿主 HTTP 服务起来后把基地址告诉 hiker-core，规则里的 startProxyServer 才能生成完整地址。 */
    public static void install() {
        com.fongmi.hiker.compat.HikerHost.setProxyBridge(() -> {
            try {
                // 规则要代理地址时宿主服务可能还没起（只在播放/局域网时才会起），这里按需拉起
                if (com.github.catvod.Proxy.getPort() <= 0) com.fongmi.android.tv.server.Server.get().start();
                String base = com.fongmi.android.tv.server.Server.get().getAddress(true);
                if (base == null || base.isEmpty()) return "";
                return base + PREFIX.substring(0, PREFIX.length() - 1);
            } catch (Throwable e) {
                SpiderDebug.log("hiker-proxy", "base url unavailable: %s", e.toString());
                return "";
            }
        });
    }
}
