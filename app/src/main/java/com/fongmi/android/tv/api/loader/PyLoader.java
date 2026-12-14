package com.fongmi.android.tv.api.loader;

import android.text.TextUtils;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.setting.PreloadSetting;
import com.fongmi.chaquo.Loader;
import com.github.catvod.crawler.Spider;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public class PyLoader {

    private final SpiderRegistry spiders;
    private final Loader loader;
    private volatile String recent;
    private record Revision(Spider spider, String api, String digest) {}
    private final ConcurrentHashMap<String, Revision> revisions = new ConcurrentHashMap<>();

    public PyLoader() {
        this(new Loader());
    }

    PyLoader(PyLoader previous) {
        this(previous.loader);
    }

    private PyLoader(Loader loader) {
        spiders = new SpiderRegistry();
        this.loader = loader;
    }

    Runnable retire() {
        Runnable cleanup = spiders.retire();
        revisions.clear();
        recent = null;
        return cleanup;
    }

    public void clear() { retire().run(); }

    public void setRecent(String recent) {
        synchronized (spiders) {
            if (!spiders.isClosed()) this.recent = recent;
        }
    }

    public java.util.Set<String> activeKeys() {
        return spiders.activeKeys();
    }

    public Spider getSpider(String key, String api, String ext) {
        return spiders.get(key, () -> loader.spider(api, PreloadSetting.isNextEpisodePreload()), spider -> {
            spider.siteKey = key;
            spider.init(App.get(), normalizeExt(ext));
        }, Throwable::printStackTrace);
    }

    byte[] verifiedPreloadScript(String key, String api) {
        Spider active = spiders.getIfPresent(key);
        if (!(active instanceof com.fongmi.chaquo.Spider python)) return null;
        byte[] script = loader.verifiedPreloadScript(python, api);
        Revision revision = script == null ? null : new Revision(active, api, digest(script));
        if (!spiders.ifActive(key, active, () -> {
            if (revision == null) revisions.remove(key);
            else revisions.put(key, revision);
        })) return null;
        return script;
    }

    String currentPreloadRevision(String key, String api) {
        Revision revision = revisions.get(key);
        return revision != null && revision.spider() == spiders.getIfPresent(key) && revision.api().equals(api)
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
        Spider spider = spiders.getIfPresent(recent);
        return spider != null ? spider.proxy(params) : null;
    }
}
