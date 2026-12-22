package com.fongmi.android.tv.api.loader;

import com.fongmi.android.tv.App;
import com.fongmi.chaquo.Loader;
import com.github.catvod.crawler.Spider;
import com.github.catvod.crawler.SpiderNull;

import java.util.Map;

public class PyLoader {

    private final SpiderCache spiders = new SpiderCache("py");
    private final Loader loader;

    public PyLoader() {
        this(new Loader());
    }

    PyLoader(Loader loader) {
        this.loader = loader;
    }

    public void clear() {
        clearNowAndReturnCleanup().run();
    }

    Runnable clearNowAndReturnCleanup() {
        return spiders.clear();
    }

    public void setRecent(String recent) {
        spiders.setRecent(recent);
    }

    public Spider getSpider(String key, String api, String ext) {
        String normalized = normalizeExt(ext);
        try {
            return spiders.get(new SpiderCache.Key(key, api, normalized, null), () -> createSpider(key, api, normalized));
        } catch (Throwable e) {
            e.printStackTrace();
            return new SpiderNull();
        }
    }

    protected Spider createSpider(String key, String api, String ext) throws Exception {
        Spider spider = loader.spider(api);
        spider.siteKey = key;
        spider.init(App.get(), ext);
        return spider;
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
