package com.fongmi.android.tv.player.cenc;

import com.github.catvod.crawler.SpiderDebug;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 已准备好的 CENC 索引登记表。
 * <p>
 * 源给"直链 + 内联 ClearKey"时，起播前先把样本索引建好按 URL 登记；解密发生在
 * {@link CencDataSource} 里，播放地址保持源给的直链不变，播放层与代理服务都不参与。
 * 解析失败（不是这套结构、cbcs、subsample 加密等）返回 false，调用方保持原有路径。
 */
public final class CencRegistry {

    private static final String TAG = "cenc";
    private static final int MAX_ENTRIES = 8;

    private static final Map<String, Entry> ENTRIES = new LinkedHashMap<>(8, 0.75f, true) {

        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Entry> eldest) {
            return size() > MAX_ENTRIES;
        }
    };

    private CencRegistry() {
    }

    public static final class Entry {

        final CencIndex index;
        final byte[] key;

        Entry(CencIndex index, byte[] key) {
            this.index = index;
            this.key = key;
        }

        public CencIndex index() {
            return index;
        }

        public byte[] key() {
            return key;
        }
    }

    /**
     * 为一次播放建立索引。成功返回 true，失败返回 false（调用方按原地址继续，不改变失败路径）。
     */
    public static boolean prepare(String url, Map<String, String> headers, String keyText) {
        if (url == null || url.isEmpty()) return false;
        byte[] key = CencKey.parse(keyText);
        if (key == null || key.length != 16) {
            SpiderDebug.log(TAG, "prepare skip: bad key length=%d", key == null ? -1 : key.length);
            return false;
        }
        if (find(url) != null) return true;
        long start = System.currentTimeMillis();
        try {
            CencIndex index = CencIndex.build(url, headers);
            if (index.cipherSuite() != 1) {
                SpiderDebug.log(TAG, "prepare skip: cipher suite=%d not supported", index.cipherSuite());
                return false;
            }
            synchronized (ENTRIES) {
                ENTRIES.put(url, new Entry(index, key));
            }
            SpiderDebug.log(TAG, "prepare ok samples=%d total=%d cost=%dms", index.sampleCount(), index.totalSize(), System.currentTimeMillis() - start);
            return true;
        } catch (Throwable e) {
            SpiderDebug.log(TAG, "prepare failed cost=%dms error=%s", System.currentTimeMillis() - start, e.toString());
            return false;
        }
    }

    public static Entry find(String url) {
        if (url == null) return null;
        synchronized (ENTRIES) {
            return ENTRIES.get(url);
        }
    }
}
