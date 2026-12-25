package com.fongmi.android.tv.api.loader;

import com.fongmi.quickjs.crawler.Loader;
import com.fongmi.quickjs.utils.Module;
import com.github.catvod.crawler.Spider;
import com.github.catvod.crawler.SpiderDebug;

import java.util.Map;

public class JsLoader {

    private final BaseLoader.ScriptSpiders spiders = new BaseLoader.ScriptSpiders("js", com.fongmi.quickjs.crawler.Spider.class);
    private final Loader loader;
    private final Module module;
    private final JarLoader jars;

    public JsLoader() {
        this(new Loader());
    }

    JsLoader(Loader loader) {
        this(loader, null);
    }

    JsLoader(JarLoader jars, JsLoader previous) {
        this(previous == null ? new Loader() : previous.loader, jars);
    }

    private JsLoader(Loader loader, JarLoader jars) {
        this.jars = jars;
        this.loader = loader;
        module = loader == null ? null : new Module();
    }

    Runnable retire() {
        Runnable cleanup = spiders.retire();
        return () -> { try { cleanup.run(); } finally { clearModules(); } };
    }

    Runnable clearNowAndReturnCleanup() { return retire(); }

    protected void clearModules() {
        if (module != null) module.clear();
    }

    public void clear() { retire().run(); }

    public void setRecent(String recent) {
        spiders.setRecent(recent);
    }

    public java.util.Set<String> activeKeys() {
        return spiders.activeKeys();
    }

    public Spider getSpider(String key, String api, String ext, String jar) {
        SpiderCache.Key identity = new SpiderCache.Key(key, api, ext, jar);
        return spiders.get(identity, () -> createSpider(key, api, ext, jar), e -> {
            SpiderDebug.log("JsLoader", "JS spider init failed: key=%s api=%s", key, api);
            SpiderDebug.log("JsLoader", e);
            e.printStackTrace();
        });
    }

    protected Spider createSpider(String key, String api, String ext, String jar) throws Exception {
        return loader.spider(api, jars != null ? jars.dex(jar) : BaseLoader.get().dex(jar), module);
    }

    public Object[] proxy(Map<String, String> params) throws Exception {
        return spiders.proxy(params);
    }
}
