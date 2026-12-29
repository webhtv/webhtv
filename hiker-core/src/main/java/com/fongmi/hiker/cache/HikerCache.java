package com.fongmi.hiker.cache;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** 替代原实现里的 guava Cache：同一 key 带过期时间的小缓存（票根 MY_TICKET 用）。 */
public final class HikerCache {

    private static final Map<String, Entry> MAP = new ConcurrentHashMap<>();
    private static final long TTL_MILLIS = 3 * 60 * 1000L;

    private HikerCache() {
    }

    public static void put(String key, String value) {
        if (key == null || value == null) return;
        MAP.put(key, new Entry(value, System.currentTimeMillis() + TTL_MILLIS));
    }

    public static String get(String key) {
        return get(key, "");
    }

    /** 未命中时用 defaultValue 兜底（对应原 guava 的 get(key, loader)）。 */
    public static String get(String key, String defaultValue) {
        if (key == null) return defaultValue;
        Entry entry = MAP.get(key);
        if (entry == null) return defaultValue;
        if (entry.expireAt <= System.currentTimeMillis()) {
            MAP.remove(key);
            return defaultValue;
        }
        return entry.value;
    }

    public static void remove(String key) {
        if (key != null) MAP.remove(key);
    }

    public static void clear() {
        MAP.clear();
    }

    private static final class Entry {
        final String value;
        final long expireAt;

        Entry(String value, long expireAt) {
            this.value = value;
            this.expireAt = expireAt;
        }
    }
}
