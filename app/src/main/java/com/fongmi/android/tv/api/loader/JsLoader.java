package com.fongmi.android.tv.api.loader;

import com.fongmi.android.tv.App;
import com.fongmi.quickjs.crawler.Loader;
import com.fongmi.quickjs.utils.Module;
import com.github.catvod.crawler.Spider;
import com.github.catvod.crawler.SpiderDebug;
import com.github.catvod.crawler.SpiderNull;

import java.util.Map;

public class JsLoader {

    private final SpiderCache spiders = new SpiderCache("js");
    private final Loader loader;

    public JsLoader() {
        this(new Loader());
    }

    JsLoader(Loader loader) {
        this.loader = loader;
    }

    public void clear() {
        clearNowAndReturnCleanup().run();
    }

    Runnable clearNowAndReturnCleanup() {
        Runnable cleanup = spiders.clear();
        clearModules();
        return cleanup;
    }

    protected void clearModules() {
        Module.get().clear();
    }

    public void setRecent(String recent) {
        spiders.setRecent(recent);
    }

    public Spider getSpider(String key, String api, String ext, String jar) {
        try {
            return spiders.get(new SpiderCache.Key(key, api, ext, jar), () -> createSpider(key, api, ext, jar));
        } catch (Throwable e) {
            SpiderDebug.log("JsLoader", "JS spider init failed: key=%s api=%s", key, api);
            SpiderDebug.log("JsLoader", e);
            e.printStackTrace();
            return new SpiderNull();
        }
    }

    protected Spider createSpider(String key, String api, String ext, String jar) throws Exception {
        Spider spider = loader.spider(api, BaseLoader.get().dex(jar));
        spider.siteKey = key;
        spider.init(App.get(), ext);
        return spider;
    }

    public Object[] proxy(Map<String, String> params) throws Exception {
        return spiders.proxy(params);
    }
}
