package com.fongmi.android.tv.api.loader;

import android.text.TextUtils;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.setting.PreloadSetting;
import com.fongmi.chaquo.Loader;
import com.github.catvod.crawler.Spider;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public class PyLoader {

    private final ConcurrentHashMap<String, Spider> spiders;
    private final Loader loader;
    private volatile String recent;
    private record Revision(Spider spider, String api, String digest) {}
    private final ConcurrentHashMap<String, Revision> revisions = new ConcurrentHashMap<>();

    public PyLoader() {
        spiders = new ConcurrentHashMap<>();
        loader = new Loader();
    }

    public void clear() {
        spiders.values().forEach(Spider::destroy);
        spiders.clear();
        revisions.clear();
        recent = null;
    }

    public void setRecent(String recent) {
        this.recent = recent;
    }

    public java.util.Set<String> activeKeys() {
        return java.util.Set.copyOf(spiders.keySet());
    }

    public Spider getSpider(String key, String api, String ext) {
        return SpiderInit.load(spiders, key, () -> loader.spider(api, PreloadSetting.isNextEpisodePreload()), spider -> {
            spider.siteKey = key;
            spider.init(App.get(), normalizeExt(ext));
        }, Throwable::printStackTrace);
    }

    byte[] verifiedPreloadScript(String key, String api) {
        Spider active = spiders.get(key);
        if (!(active instanceof com.fongmi.chaquo.Spider python)) return null;
        byte[] script = loader.verifiedPreloadScript(python, api);
        if (script == null) { revisions.remove(key); return null; }
        revisions.put(key, new Revision(active, api, digest(script)));
        return script;
    }

    String currentPreloadRevision(String key, String api) {
        Revision revision = revisions.get(key);
        return revision != null && revision.spider() == spiders.get(key) && revision.api().equals(api)
                ? revision.digest() : null;
    }

    static String digest(byte[] bytes) {
        try {
            byte[] hash = java.security.MessageDigest.getInstance("SHA-256").digest(bytes);
            StringBuilder hex = new StringBuilder(hash.length * 2);
            for (byte value : hash) hex.append(String.format(java.util.Locale.ROOT, "%02x", value & 255));
            return hex.toString();
        } catch (java.security.NoSuchAlgorithmException unavailable) { return null; }
    }

    private String normalizeExt(String ext) {
        String value = TextUtils.isEmpty(ext) ? "" : ext.trim();
        // Many live Python spiders treat ext as an option object and call .get().
        // TV-style configs commonly express an empty extension as [], which would
        // otherwise deserialize to a list and crash those spiders during init.
        return "[]".equals(value) ? "{}" : ext;
    }

    public Object[] proxy(Map<String, String> params) throws Exception {
        if (recent == null) return null;
        Spider spider = spiders.get(recent);
        return spider != null ? spider.proxy(params) : null;
    }
}
