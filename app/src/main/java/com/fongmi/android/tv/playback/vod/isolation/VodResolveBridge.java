package com.fongmi.android.tv.playback.vod.isolation;

import com.github.catvod.crawler.Spider;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.HashMap;
import java.util.Map;

import fi.iki.elonen.NanoHTTPD;

final class VodResolveBridge extends NanoHTTPD {
    private static final int MAX_PAYLOAD = 64 * 1024;
    private static final int MAX_ENTRIES = 16;
    private final Map<String, String> cache = new HashMap<>();
    private volatile Spider spider;
    private final String lease;

    VodResolveBridge(String lease) {
        super("127.0.0.1", 0);
        this.lease = lease;
    }

    void use(Spider value) { spider = value; }

    @Override public Response serve(IHTTPSession request) {
        try {
            if (!lease.equals(request.getParms().get("lease"))) return text(Response.Status.FORBIDDEN, "");
            if ("/cache".equals(request.getUri())) return cacheResponse(request);
            if ("/proxy".equals(request.getUri()) && "py".equals(request.getParms().get("do"))
                    && request.getMethod() == Method.GET) return proxyResponse(request.getParms());
            return text(Response.Status.NOT_FOUND, "");
        } catch (Exception rejected) {
            return text(Response.Status.BAD_REQUEST, "");
        }
    }

    private Response cacheResponse(IHTTPSession request) throws Exception {
        Map<String, String> params = request.getParms();
        String key = params.get("key");
        if (key == null || key.length() > 256) return text(Response.Status.BAD_REQUEST, "");
        String op = params.get("do");
        if (request.getMethod() == Method.POST && "set".equals(op)) {
            int length = Integer.parseInt(request.getHeaders().get("content-length"));
            if (length < 0 || length > MAX_PAYLOAD) return text(Response.Status.BAD_REQUEST, "");
            request.parseBody(new HashMap<>());
            synchronized (cache) {
                if (cache.size() >= MAX_ENTRIES && !cache.containsKey(key)) return text(Response.Status.BAD_REQUEST, "");
                cache.put(key, request.getParms().getOrDefault("value", ""));
            }
        } else if (request.getMethod() == Method.GET) {
            synchronized (cache) {
                if ("get".equals(op)) return text(Response.Status.OK, cache.getOrDefault(key, ""));
                if ("del".equals(op)) cache.remove(key);
                else return text(Response.Status.BAD_REQUEST, "");
            }
        } else return text(Response.Status.BAD_REQUEST, "");
        return text(Response.Status.OK, "");
    }

    private Response proxyResponse(Map<String, String> params) throws Exception {
        Spider selected = spider;
        if (selected == null) return text(Response.Status.NOT_FOUND, "");
        var privateParams = new HashMap<>(params);
        privateParams.remove("lease");
        Object[] response = selected.proxy(privateParams);
        if (response == null || response.length < 3 || !(response[0] instanceof Integer status)
                || !(response[1] instanceof String contentType) || !(response[2] instanceof InputStream input)) {
            return text(Response.Status.BAD_REQUEST, "");
        }
        try (input; var output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            for (int count; (count = input.read(buffer)) != -1; ) {
                if (count > MAX_PAYLOAD - output.size()) return text(Response.Status.BAD_REQUEST, "");
                output.write(buffer, 0, count);
            }
            var mapped = Response.Status.lookup(status);
            if (mapped == null) return text(Response.Status.BAD_REQUEST, "");
            byte[] bytes = output.toByteArray();
            return newFixedLengthResponse(mapped, contentType, new java.io.ByteArrayInputStream(bytes), bytes.length);
        }
    }

    private static Response text(Response.Status status, String value) {
        return newFixedLengthResponse(status, MIME_PLAINTEXT, value);
    }
}
