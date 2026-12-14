package com.fongmi.android.tv.api.loader;

import android.text.TextUtils;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.setting.PreloadSetting;
import com.fongmi.chaquo.Loader;
import com.github.catvod.crawler.Spider;
import com.github.catvod.crawler.SpiderDebug;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public class PyLoader {

    private static final String PY_TAG = "python-spider";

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
        setRecent("", recent);
    }

    /**
     * 与 {@link JsLoader#setRecent(String, String)} 同构：spiders 按
     * {@link BaseLoader#slot(String, String)} 建键，proxy() 又用 recent 查同一张表，
     * 所以 recent 也必须是槽位键，否则桥接配置的 ?do=py 查不到自己或命中激活配置的同名站源。
     */
    public void setRecent(String namespace, String key) {
        synchronized (spiders) {
            if (!spiders.isClosed()) this.recent = BaseLoader.slot(namespace, key);
        }
    }

    /** 缓存键可能带命名空间前缀；对外的"活动插件"仍按脚本自己的 key 报告。 */
    public java.util.Set<String> activeKeys() {
        return BaseLoader.baseKeys(spiders.activeKeys());
    }

    public Spider getSpider(String key, String api, String ext) {
        return getSpider("", key, api, ext);
    }

    /**
     * 按 (命名空间, siteKey) 取 spider：桥接解析非激活配置时不能写进激活配置的槽位，
     * 否则 A、B 两个配置的同名站点会互相串源。空命名空间等于原来的行为。
     */
    public Spider getSpider(String namespace, String key, String api, String ext) {
        String slot = BaseLoader.slot(namespace, key);
        return spiders.get(slot, () -> loader.spider(api, PreloadSetting.isNextEpisodePreload()), spider -> {
            spider.siteKey = key;
            spider.init(App.get(), normalizeExt(ext));
        }, e -> {
            SpiderDebug.log(PY_TAG, "init failed key=%s api=%s error=%s:%s", key, api, e.getClass().getName(), e.getMessage());
            SpiderDebug.log(PY_TAG, e);
            // Structured diagnostics are opt-in; always preserve the Logcat failure.
            e.printStackTrace();
        });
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
        String key = recent;
        if (key == null) return null;
        Spider spider = spiders.getIfPresent(key);
        return spider != null ? spider.proxy(params) : null;
    }
}
