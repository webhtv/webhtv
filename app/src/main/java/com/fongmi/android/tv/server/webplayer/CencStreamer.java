package com.fongmi.android.tv.server.webplayer;

import android.text.TextUtils;

import com.fongmi.android.tv.player.cenc.CencCipher;
import com.fongmi.android.tv.player.cenc.CencIndex;
import com.fongmi.android.tv.player.cenc.CencRegistry;
import com.github.catvod.crawler.SpiderDebug;
import com.github.catvod.net.OkHttp;

import java.io.IOException;
import java.io.OutputStream;
import java.io.PipedInputStream;
import java.io.PipedOutputStream;
import java.util.Locale;
import java.util.Map;

import fi.iki.elonen.NanoHTTPD;
import fi.iki.elonen.NanoHTTPD.Response;
import okhttp3.Request;

/**
 * CENC（AES-CTR / clearkey）服务端解密流。
 * <p>
 * 为什么能直接按 Range 服务：CTR 加解密长度一致，且密钥流按块位置可寻址，
 * 所以浏览器请求 bytes=1000000- 时，只要找到该位置所属样本、按样本内偏移解密即可，
 * 明文文件长度、Content-Range 都与源文件完全一致。
 * <p>
 * 索引来自 {@link CencRegistry}（与播放器共用同一份缓存），这里不重复解析 moov；
 * 解密按 512KB 分块预读：块内整体拿到后，只对落在加密样本区间内的字节做原地解密，
 * moov、mdat 头等未加密部分原样透传。
 */
public final class CencStreamer {

    private static final String TAG = "webplayer-cenc";
    private static final long CHUNK = 512 * 1024;

    private CencStreamer() {
    }

    /**
     * 返回可用的 Response：成功时是 206/200 的明文流，失败时是明确的错误状态。
     * 调用方（WebPlayerApi）已经校验过令牌。
     */
    public static Response stream(String url, Map<String, String> headers, String keyText, String rangeHeader) {
        long start = System.currentTimeMillis();
        CencRegistry.prepare(url, headers, keyText);
        CencRegistry.Item item = CencRegistry.find(url);
        if (item == null) {
            SpiderDebug.log(TAG, "prepare failed url=%s cost=%dms", shortUrl(url), System.currentTimeMillis() - start);
            return NanoHTTPD.newFixedLengthResponse(Response.Status.INTERNAL_ERROR, "text/plain; charset=utf-8",
                    "该加密源无法在服务端解密（索引或密钥不匹配）");
        }
        CencIndex index = item.index();
        byte[] key = item.key();
        long total = index.totalSize();
        long[] range = parseRange(rangeHeader, total);
        long from = range[0];
        long to = range[1];
        if (from < 0 || to < 0 || from > to) {
            Response response = NanoHTTPD.newFixedLengthResponse(Response.Status.RANGE_NOT_SATISFIABLE, "text/plain; charset=utf-8", "");
            response.addHeader("Content-Range", "bytes */" + total);
            return response;
        }
        long length = to - from + 1;
        boolean partial = from != 0 || to != total - 1;
        try {
            PipedInputStream input = new PipedInputStream((int) Math.min(CHUNK * 2, Math.max(64 * 1024, length)));
            PipedOutputStream output = new PipedOutputStream(input);
            Thread worker = new Thread(() -> produce(url, headers, key, index, from, to, output), "webplayer-cenc");
            worker.setDaemon(true);
            worker.start();
            Response response = NanoHTTPD.newFixedLengthResponse(
                    partial ? Response.Status.PARTIAL_CONTENT : Response.Status.OK,
                    "video/mp4",
                    input,
                    length);
            response.addHeader("Accept-Ranges", "bytes");
            response.addHeader("Content-Length", String.valueOf(length));
            if (partial) response.addHeader("Content-Range", "bytes " + from + "-" + to + "/" + total);
            response.addHeader("Cache-Control", "no-store");
            SpiderDebug.log(TAG, "range %d-%d/%d samples=%d cost=%dms", from, to, total, index.sampleCount(), System.currentTimeMillis() - start);
            return response;
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "stream failed: %s", e.getMessage());
            return NanoHTTPD.newFixedLengthResponse(Response.Status.INTERNAL_ERROR, "text/plain; charset=utf-8", "解密流启动失败");
        }
    }

    private static void produce(String url, Map<String, String> headers, byte[] key, CencIndex index, long from, long to, PipedOutputStream out) {
        try {
            CencCipher cipher = new CencCipher(key);
            long pos = from;
            while (pos <= to) {
                long chunkEnd = Math.min(to + 1, pos + CHUNK);
                byte[] buffer;
                try {
                    buffer = fetch(url, headers, pos, chunkEnd - 1);
                } catch (Throwable e) {
                    SpiderDebug.log(TAG, "upstream fetch failed at %d: %s", pos, e.getMessage());
                    break;
                }
                decryptOverlap(cipher, index, buffer, pos, chunkEnd);
                out.write(buffer);
                out.flush();
                pos = chunkEnd;
            }
            out.close();
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "produce failed at %d: %s", from, e.getMessage());
            try {
                out.close();
            } catch (IOException ignored) {
            }
        }
    }

    /** 只解密与 [pos, chunkEnd) 有交集的样本；样本可能跨块，按样本内偏移算密钥流位置。 */
    private static void decryptOverlap(CencCipher cipher, CencIndex index, byte[] buffer, long pos, long chunkEnd) {
        int count = index.sampleCount();
        int i = sampleAt(index, pos);
        while (i < count) {
            long offset = index.offset(i);
            if (offset >= chunkEnd) break;
            int size = index.size(i);
            long sampleEnd = offset + size;
            long overlapStart = Math.max(offset, pos);
            long overlapEnd = Math.min(sampleEnd, chunkEnd);
            if (overlapStart < overlapEnd) {
                try {
                    cipher.decrypt(index.iv(i), index.ivSize(i), overlapStart - offset, buffer,
                            (int) (overlapStart - pos), (int) (overlapEnd - overlapStart));
                } catch (Throwable e) {
                    SpiderDebug.log(TAG, "decrypt sample %d failed: %s", i, e.getMessage());
                }
            }
            i++;
        }
    }

    /** 返回包含 position 的样本下标；落在样本间隙时返回其后第一个样本。 */
    private static int sampleAt(CencIndex index, long position) {
        int i = index.lowerBound(position);
        if (i > 0) {
            int prev = i - 1;
            long prevEnd = index.offset(prev) + index.size(prev);
            if (position < prevEnd && position >= index.offset(prev)) return prev;
        }
        return i;
    }

    private static byte[] fetch(String url, Map<String, String> headers, long start, long end) throws IOException {
        Request.Builder builder = new Request.Builder().url(url).get().header("Range", "bytes=" + start + "-" + end);
        if (headers != null) {
            for (Map.Entry<String, String> entry : headers.entrySet()) {
                if (TextUtils.isEmpty(entry.getKey()) || TextUtils.isEmpty(entry.getValue())) continue;
                if ("host".equalsIgnoreCase(entry.getKey()) || "content-length".equalsIgnoreCase(entry.getKey())) continue;
                builder.header(entry.getKey(), entry.getValue());
            }
        }
        try (okhttp3.Response response = OkHttp.client(30000).newCall(builder.build()).execute()) {
            if (!response.isSuccessful()) throw new IOException("HTTP " + response.code());
            okhttp3.ResponseBody body = response.body();
            if (body == null) throw new IOException("empty body");
            byte[] bytes = body.bytes();
            if (bytes.length == 0) throw new IOException("empty range");
            return bytes;
        }
    }

    /** 解析 Range；缺省按整段处理。返回 [start, end]（含）。 */
    private static long[] parseRange(String header, long total) {
        if (TextUtils.isEmpty(header) || total <= 0) return new long[]{0, Math.max(0, total - 1)};
        try {
            String text = header.toLowerCase(Locale.US).replace("bytes=", "").trim();
            int dash = text.indexOf('-');
            if (dash < 0) return new long[]{0, total - 1};
            long start = dash == 0 ? 0 : Long.parseLong(text.substring(0, dash).trim());
            long end = dash == text.length() - 1 ? total - 1 : Long.parseLong(text.substring(dash + 1).trim());
            if (start < 0) start = 0;
            if (end >= total) end = total - 1;
            if (start >= total) return new long[]{-1, -1};
            if (end < start) return new long[]{-1, -1};
            return new long[]{start, end};
        } catch (Throwable e) {
            return new long[]{0, Math.max(0, total - 1)};
        }
    }

    private static String shortUrl(String url) {
        if (TextUtils.isEmpty(url)) return "";
        return url.length() <= 100 ? url : url.substring(0, 100) + "...";
    }
}
