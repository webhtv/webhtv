package com.fongmi.android.tv.player.cenc;

import android.text.TextUtils;

import com.github.catvod.Proxy;
import com.github.catvod.crawler.SpiderDebug;

import java.io.IOException;
import java.security.GeneralSecurityException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * 本地 CENC 解密会话：源给"直链 + 内联 ClearKey"时，起播前先把样本索引建好，
 * 播放地址换成 127.0.0.1 的解密端点，播放层拿到的就是普通明文 MP4，不需要任何 DRM 支持。
 * <p>
 * 索引解析失败（不是这套结构、cbcs、subsample 加密等）就返回 null，调用方保持原地址不变。
 */
public final class CencSession {

    private static final String TAG = "cenc";
    private static final int MAX_SESSIONS = 4;
    private static final int MAX_SEGMENT = 1024 * 1024;

    private static final Map<String, CencSession> SESSIONS = new LinkedHashMap<>(8, 0.75f, true) {

        @Override
        protected boolean removeEldestEntry(Map.Entry<String, CencSession> eldest) {
            return size() > MAX_SESSIONS;
        }
    };

    private final Map<String, String> headers;
    private final CencIndex index;
    private final byte[] key;
    private final String id;
    private final String source;
    private final long createdAt = System.currentTimeMillis();

    private CencSession(String source, Map<String, String> headers, CencIndex index, byte[] key, String id) {
        this.source = source;
        this.headers = headers;
        this.index = index;
        this.key = key;
        this.id = id;
    }

    public String id() {
        return id;
    }

    public String source() {
        return source;
    }

    public CencIndex index() {
        return index;
    }

    public byte[] key() {
        return key;
    }

    public Map<String, String> headers() {
        return headers;
    }

    /**
     * 为一次播放建立会话。成功返回本机解密地址，失败返回 null（调用方按原地址继续）。
     */
    public static String prepare(String url, Map<String, String> headers, String keyText) {
        if (TextUtils.isEmpty(url)) return null;
        byte[] key = CencKey.parse(keyText);
        if (key == null || key.length != 16) {
            SpiderDebug.log(TAG, "prepare skip: bad key length=%d", key == null ? -1 : key.length);
            return null;
        }
        String cacheKey = url + "|" + CencKey.hex(key);
        CencSession cached = lookup(cacheKey);
        if (cached != null) return localUrl(cached);
        long start = System.currentTimeMillis();
        try {
            CencIndex index = CencIndex.build(url, headers);
            if (index.cipherSuite() != 1) {
                SpiderDebug.log(TAG, "prepare skip: cipher suite=%d not supported", index.cipherSuite());
                return null;
            }
            String id = UUID.randomUUID().toString().replace("-", "").substring(0, 12);
            CencSession session = new CencSession(url, copy(headers), index, key, id);
            synchronized (SESSIONS) {
                SESSIONS.put(cacheKey, session);
            }
            SpiderDebug.log(TAG, "prepare ok samples=%d total=%d cost=%dms", index.sampleCount(), index.totalSize(), System.currentTimeMillis() - start);
            return localUrl(session);
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "prepare failed cost=%dms error=%s", System.currentTimeMillis() - start, e.toString());
            return null;
        }
    }

    private static CencSession lookup(String cacheKey) {
        synchronized (SESSIONS) {
            return SESSIONS.get(cacheKey);
        }
    }

    private static String localUrl(CencSession session) {
        int port = Proxy.getPort();
        return "http://127.0.0.1:" + port + "/cenc?id=" + session.id();
    }

    public static CencSession get(String id) {
        if (TextUtils.isEmpty(id)) return null;
        synchronized (SESSIONS) {
            for (CencSession session : SESSIONS.values()) if (id.equals(session.id)) return session;
        }
        return null;
    }

    private static Map<String, String> copy(Map<String, String> headers) {
        Map<String, String> result = new LinkedHashMap<>();
        if (headers != null) result.putAll(headers);
        return result;
    }

    /** 取一段明文字节；{@code start}/{@code end} 为文件绝对偏移（含端点）。 */
    public Segment read(long start, long end) throws IOException {
        long began = System.currentTimeMillis();
        long total = index.totalSize();
        long from = Math.max(0, Math.min(start, total - 1));
        long to = Math.max(from, Math.min(end, total - 1));
        if (to - from + 1 > MAX_SEGMENT) to = from + MAX_SEGMENT - 1;
        byte[] data = CencIndex.fetch(source, from, to, headers, null);
        long fetched = System.currentTimeMillis();
        if (data.length == 0) throw new IOException("empty body");
        to = from + data.length - 1;
        CencCipher cipher;
        try {
            cipher = new CencCipher(key);
        } catch (GeneralSecurityException e) {
            throw new IOException("aes init failed", e);
        }
        int sample = index.lowerBound(from);
        if (sample > 0 && index.offset(sample - 1) + index.size(sample - 1) > from) sample--;
        long cursor = from;
        while (sample < index.sampleCount() && cursor <= to) {
            long sampleStart = index.offset(sample);
            long sampleEnd = sampleStart + index.size(sample) - 1;
            int sampleSize = index.size(sample);
            if (sampleEnd < cursor) {
                sample++;
                continue;
            }
            long overlapStart = Math.max(cursor, sampleStart);
            long overlapEnd = Math.min(to, sampleEnd);
            if (overlapEnd < overlapStart) break;
            int offset = (int) (overlapStart - from);
            int length = (int) (overlapEnd - overlapStart + 1);
            byte[] iv = index.iv(sample);
            if (iv == null) throw new IOException("missing iv at sample " + sample);
            try {
                cipher.decrypt(iv, index.ivSize(sample), overlapStart - sampleStart, data, offset, length);
            } catch (Throwable e) {
                throw new IOException("decrypt failed at sample " + sample + " size=" + sampleSize, e);
            }
            cursor = overlapEnd + 1;
            sample++;
        }
        long decrypted = System.currentTimeMillis();
        SpiderDebug.log(TAG, "segment bytes=%d fetch=%dms decrypt=%dms total=%dms", data.length, fetched - began, decrypted - fetched, decrypted - began);
        return new Segment(data, from, to, total);
    }

    public static final class Segment {

        public final byte[] data;
        public final long start;
        public final long end;
        public final long total;

        Segment(byte[] data, long start, long end, long total) {
            this.data = data;
            this.start = start;
            this.end = end;
            this.total = total;
        }

        public int length() {
            return data.length;
        }
    }
}
