package com.fongmi.android.tv.api.loader;

import android.text.TextUtils;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.utils.Task;
import com.fongmi.chaquo.Loader;
import com.github.catvod.crawler.Spider;
import com.github.catvod.crawler.SpiderNull;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

public class PyLoader {

    private final Object stateLock = new Object();
    private final AtomicInteger clearEpoch = new AtomicInteger(1);
    private final ConcurrentHashMap<String, Object> spiderLocks = new ConcurrentHashMap<>();
    private final Loader loader;
    private volatile ConcurrentHashMap<String, Spider> spiders;
    private volatile String recent;

    public PyLoader() {
        spiders = new ConcurrentHashMap<>();
        loader = new Loader();
    }

    public void clear() {
        clearNowAndReturnCleanup().run();
    }

    Runnable clearNowAndReturnCleanup() {
        List<Spider> oldSpiders;
        synchronized (stateLock) {
            clearEpoch.incrementAndGet();
            oldSpiders = new ArrayList<>(spiders.values());
            spiders = new ConcurrentHashMap<>();
            recent = null;
        }
        return () -> oldSpiders.forEach(Spider::destroy);
    }

    public void setRecent(String recent) {
        synchronized (stateLock) {
            this.recent = recent;
        }
    }

    public Spider getSpider(String key, String api, String ext) {
        ConcurrentHashMap<String, Spider> fastMap = spiders;
        Spider fast = fastMap.get(key);
        if (fast != null) return fast;
        Object lock = spiderLocks.computeIfAbsent(key, k -> new Object());
        synchronized (lock) {
            int capturedEpoch = clearEpoch.get();
            ConcurrentHashMap<String, Spider> mapRef = spiders;
            Spider existing = mapRef.get(key);
            if (existing != null) return existing;
            try {
                Spider spider = loader.spider(api);
                spider.siteKey = key;
                spider.init(App.get(), normalizeExt(ext));
                synchronized (stateLock) {
                    if (clearEpoch.get() != capturedEpoch || spiders != mapRef) {
                        Task.execute(spider::destroy);
                        return new SpiderNull();
                    }
                    Spider prev = mapRef.putIfAbsent(key, spider);
                    if (prev != null) {
                        Task.execute(spider::destroy);
                        return prev;
                    }
                    return spider;
                }
            } catch (Throwable e) {
                e.printStackTrace();
                return new SpiderNull();
            }
        }
    }

    private String normalizeExt(String ext) {
        String value = TextUtils.isEmpty(ext) ? "" : ext.trim();
        // Many live Python spiders treat ext as an option object and call .get().
        // TV-style configs commonly express an empty extension as [], which would
        // otherwise deserialize to a list and crash those spiders during init.
        return "[]".equals(value) ? "{}" : ext;
    }

    public Object[] proxy(Map<String, String> params) throws Exception {
        String key = recent;
        if (key == null) return null;
        Spider spider = spiders.get(key);
        return spider != null ? spider.proxy(params) : null;
    }
}
