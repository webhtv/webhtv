package com.fongmi.android.tv.api.loader;

import com.fongmi.android.tv.App;
import com.fongmi.quickjs.crawler.Loader;
import com.fongmi.quickjs.utils.Module;
import com.github.catvod.crawler.Spider;
import com.github.catvod.crawler.SpiderDebug;

import java.util.Map;

public class JsLoader {

    private final SpiderRegistry spiders;
    private final Loader loader;
    private final Module module;
    private final JarLoader jars;
    private volatile String recent;

    public JsLoader() {
        this(null, null);
    }

    JsLoader(JarLoader jars, JsLoader previous) {
        this.jars = jars;
        spiders = new SpiderRegistry();
        loader = previous == null ? new Loader() : previous.loader;
        module = new Module();
    }

    Runnable retire() {
        Runnable cleanup = spiders.retire();
        recent = null;
        return () -> { try { cleanup.run(); } finally { module.clear(); } };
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

    public Spider getSpider(String key, String api, String ext, String jar) {
        return spiders.get(key,
                () -> loader.spider(api, jars != null ? jars.dex(jar) : BaseLoader.get().dex(jar), module), spider -> {
                    spider.siteKey = key;
                    spider.init(App.get(), ext);
                }, e -> {
                    SpiderDebug.log("JsLoader", "JS spider init failed: key=%s api=%s", key, api);
                    SpiderDebug.log("JsLoader", e);
                    e.printStackTrace();
                });
    }

    public Object[] proxy(Map<String, String> params) throws Exception {
        if (recent == null) return null;
        Spider spider = spiders.getIfPresent(recent);
        return spider != null ? spider.proxy(params) : null;
    }
}
