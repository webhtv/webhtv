package com.fongmi.android.tv.server.process;

import com.fongmi.android.tv.player.cenc.CencSession;
import com.fongmi.android.tv.server.impl.Process;
import com.github.catvod.crawler.SpiderDebug;

import java.io.ByteArrayInputStream;
import java.util.Map;

import fi.iki.elonen.NanoHTTPD;
import fi.iki.elonen.NanoHTTPD.IHTTPSession;
import fi.iki.elonen.NanoHTTPD.Response;
import fi.iki.elonen.NanoHTTPD.Response.Status;

/**
 * 本机 CENC 解密端点：按播放器的 Range 请求取密文、按样本解密后回明文。
 * <p>
 * 播放器看到的是普通 MP4（可 Range、总长来自源站），跟 DRM 没有关系，
 * Exo 的采样表解析路径、MPV、以及不支持 DRM 的老机器走的都是同一条路径。
 */
public class Cenc implements Process {

    private static final String TAG = "cenc";
    private static final String MIME = "video/mp4";

    @Override
    public boolean isRequest(IHTTPSession session, String url) {
        return url.startsWith("/cenc");
    }

    @Override
    public Response doResponse(IHTTPSession session, String url, Map<String, String> files) {
        Map<String, String> params = session.getParms();
        params.putAll(session.getHeaders());
        String id = params.get("id");
        CencSession sessionData = CencSession.get(id);
        if (sessionData == null) {
            SpiderDebug.log(TAG, "request miss id=%s", id);
            return NanoHTTPD.newFixedLengthResponse(Status.NOT_FOUND, "text/plain", "session expired");
        }
        long total = sessionData.index().totalSize();
        long[] range = parseRange(first(params.get("range"), params.get("Range")), total);
        long start = range[0];
        long end = range[1];
        try {
            long began = System.currentTimeMillis();
            CencSession.Segment segment = sessionData.read(start, end);
            SpiderDebug.log(TAG, "serve id=%s range=%d-%d bytes=%d total=%d cost=%dms", id, segment.start, segment.end, segment.length(), segment.total, System.currentTimeMillis() - began);
            Response response = NanoHTTPD.newFixedLengthResponse(Status.PARTIAL_CONTENT, MIME, new ByteArrayInputStream(segment.data), segment.data.length);
            response.addHeader("Content-Range", "bytes " + segment.start + "-" + segment.end + "/" + segment.total);
            response.addHeader("Accept-Ranges", "bytes");
            return response;
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "serve failed id=%s range=%d-%d error=%s", id, start, end, e.toString());
            return NanoHTTPD.newFixedLengthResponse(Status.INTERNAL_ERROR, "text/plain", "decrypt failed");
        }
    }

    private long[] parseRange(String header, long total) {
        if (header == null) return new long[]{0, total - 1};
        String value = header.trim();
        if (value.startsWith("bytes=")) value = value.substring(6);
        int dash = value.indexOf('-');
        if (dash < 0) return new long[]{0, total - 1};
        try {
            long start = dash == 0 ? -1 : Long.parseLong(value.substring(0, dash).trim());
            long end = value.substring(dash + 1).trim().isEmpty() ? total - 1 : Long.parseLong(value.substring(dash + 1).trim());
            if (start < 0) {
                long suffix = Math.max(1, end);
                return new long[]{Math.max(0, total - suffix), total - 1};
            }
            return new long[]{Math.max(0, Math.min(start, total - 1)), Math.min(end, total - 1)};
        } catch (NumberFormatException e) {
            return new long[]{0, total - 1};
        }
    }

    private static String first(String a, String b) {
        return a != null && !a.isEmpty() ? a : b;
    }
}
