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

    public PyLoader() {
        spiders = new ConcurrentHashMap<>();
        loader = new Loader();
    }

    public void clear() {
        spiders.values().forEach(Spider::destroy);
        spiders.clear();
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
        return loader.verifiedPreloadScript(python, api);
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
