package com.fongmi.android.tv.api.loader;

import com.fongmi.android.tv.setting.PreloadSetting;
import com.fongmi.chaquo.Loader;
import com.github.catvod.crawler.Spider;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public class PyLoader {

    private final BaseLoader.ScriptSpiders spiders = new BaseLoader.ScriptSpiders("py", com.fongmi.chaquo.Spider.class);
    private final Loader loader;
    private record Revision(Spider spider, String digest) {}
    private final ConcurrentHashMap<SpiderCache.Key, Revision> revisions = new ConcurrentHashMap<>();

    public PyLoader() {
        this(new Loader());
    }

    PyLoader(Loader loader) {
        this.loader = loader;
    }

    PyLoader successor() {
        return new PyLoader(loader);
    }

    Runnable retire() {
        Runnable cleanup = spiders.retire();
        revisions.clear();
        return cleanup;
    }

    Runnable clearNowAndReturnCleanup() { return retire(); }

    public void clear() { retire().run(); }

    public void setRecent(String recent) {
        spiders.setRecent(recent);
    }

    public java.util.Set<String> activeKeys() {
        return spiders.activeKeys();
    }

    private SpiderCache.Key identity(String key, String api, String ext) {
        return new SpiderCache.Key(key, api, normalizeExt(ext), null);
    }

    public Spider getSpider(String key, String api, String ext) {
        SpiderCache.Key identity = identity(key, api, ext);
        return spiders.get(identity, () -> createSpider(key, api, identity.ext()), Throwable::printStackTrace);
    }

    protected Spider createSpider(String key, String api, String ext) throws Exception {
        return loader.spider(api, PreloadSetting.isNextEpisodePreload());
    }

    byte[] verifiedPreloadScript(String key, String api, String ext) {
        SpiderCache.Key identity = identity(key, api, ext);
        Spider active = spiders.getIfPresent(identity);
        if (!(active instanceof com.fongmi.chaquo.Spider python)) return null;
        byte[] script = loader.verifiedPreloadScript(python, api);
        Revision revision = script == null ? null : new Revision(active, digest(script));
        if (!spiders.ifActive(identity, active, () -> {
            if (revision == null) revisions.remove(identity);
            else revisions.put(identity, revision);
        })) return null;
        return script;
    }

    String currentPreloadRevision(String key, String api, String ext) {
        SpiderCache.Key identity = identity(key, api, ext);
        Revision revision = revisions.get(identity);
        return revision != null && revision.spider() == spiders.getIfPresent(identity) ? revision.digest() : null;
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
        String value = ext == null ? "" : ext.trim();
        // Many live Python spiders treat ext as an option object and call .get().
        // TV-style configs commonly express an empty extension as [], which would
        // otherwise deserialize to a list and crash those spiders during init.
        return "[]".equals(value) ? "{}" : ext;
    }

    public Object[] proxy(Map<String, String> params) throws Exception {
        return spiders.proxy(params);
    }
}
