package com.fongmi.android.tv.api.loader;

import android.text.TextUtils;

import com.fongmi.android.tv.api.config.LiveConfig;
import com.fongmi.android.tv.api.config.VodConfig;
import com.fongmi.android.tv.bean.Live;
import com.fongmi.android.tv.bean.Site;
import com.fongmi.android.tv.utils.Task;
import com.github.catvod.crawler.Spider;
import com.github.catvod.crawler.SpiderNull;
import com.github.catvod.utils.Util;

import org.json.JSONObject;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

import dalvik.system.DexClassLoader;

public class BaseLoader {

    private final JarLoader jarLoader;
    private volatile PyLoader pyLoader;
    private volatile JsLoader jsLoader;

    private BaseLoader() {
        jarLoader = new JarLoader();
    }

    private PyLoader pyLoader() {
        PyLoader local = pyLoader;
        if (local == null) {
            synchronized (this) {
                local = pyLoader;
                if (local == null) pyLoader = local = new PyLoader();
            }
        }
        return local;
    }

    private JsLoader jsLoader() {
        JsLoader local = jsLoader;
        if (local == null) {
            synchronized (this) {
                local = jsLoader;
                if (local == null) jsLoader = local = new JsLoader();
            }
        }
        return local;
    }

    public static BaseLoader get() {
        return Loader.INSTANCE;
    }

    private static boolean isJs(String api) {
        return api.contains(".js");
    }

    private static boolean isPy(String api) {
        return api.contains(".py");
    }

    private static boolean isCsp(String api) {
        return api.startsWith("csp_");
    }

    public void clear() {
        Runnable jarCleanup = jarLoader.clearNowAndReturnCleanup();
        PyLoader py;
        JsLoader js;
        synchronized (this) {
            py = pyLoader;
            js = jsLoader;
        }
        Runnable pyCleanup = py != null ? py.clearNowAndReturnCleanup() : null;
        Runnable jsCleanup = js != null ? js.clearNowAndReturnCleanup() : null;
        Task.execute(() -> {
            jarCleanup.run();
            if (pyCleanup != null) pyCleanup.run();
            if (jsCleanup != null) jsCleanup.run();
        });
    }

    public Spider getSpider(String key, String api, String ext, String jar) {
        if (isPy(api)) return pyLoader().getSpider(key, api, ext);
        else if (isJs(api)) return jsLoader().getSpider(key, api, ext, jar);
        else if (isCsp(api)) return jarLoader.getSpider(key, api, ext, jar);
        else return new SpiderNull();
    }

    public Spider getSpider(String key) {
        Site site = VodConfig.get().getSite(key);
        Live live = LiveConfig.get().getLive(key);
        if (!site.isEmpty()) return site.spider();
        if (!live.isEmpty()) return live.spider();
        return new SpiderNull();
    }

    public void setRecent(String key, String api, String jar) {
        if (isJs(api)) jsLoader().setRecent(key);
        else if (isPy(api)) pyLoader().setRecent(key);
        else if (isCsp(api)) jarLoader.setRecent(Util.md5(jar));
    }

    public Object[] proxy(Map<String, String> params) throws Exception {
        if (params.containsKey("siteKey")) return getSpider(params.get("siteKey")).proxy(params);
        if ("js".equals(params.get("do"))) return jsLoader().proxy(params);
        if ("py".equals(params.get("do"))) return pyLoader().proxy(params);
        return jarLoader.proxy(params);
    }

    public int currentClearEpoch() {
        return jarLoader.currentClearEpoch();
    }

    public int currentJarEpoch() {
        return jarLoader.currentEpoch();
    }

    public int prepareRecentJar(String jar) {
        if (jar == null || jar.isEmpty()) {
            return jarLoader.clearRecent();
        }
        String key = Util.md5(jar);
        return jarLoader.prepareRecent(key, jar);
    }

    public void prewarmJar(int expectedRecentEpoch, String jar) {
        if (jar == null || jar.isEmpty()) return;
        String key = Util.md5(jar);
        jarLoader.parseJarRecent(expectedRecentEpoch, key, jar);
    }

    public void prewarmSharedJar(int expectedClearEpoch, String jar) {
        if (jar == null || jar.isEmpty()) return;
        String key = Util.md5(jar);
        jarLoader.parseJarShared(expectedClearEpoch, key, jar);
    }

    public void setRecentJar(String jar) {
        prepareRecentJar(jar);
    }

    public void parseJar(String jar, boolean recent) {
        if (TextUtils.isEmpty(jar)) return;
        String key = Util.md5(jar);
        if (recent) {
            int epoch = jarLoader.prepareRecent(key, jar);
            jarLoader.parseJarRecent(epoch, key, jar);
        } else {
            int clearEpoch = jarLoader.currentClearEpoch();
            jarLoader.registerJar(key, jar);
            jarLoader.parseJarShared(clearEpoch, key, jar);
        }
    }

    public String getRecentJarKey() {
        return jarLoader.getRecentKey();
    }

    public DexClassLoader dex(String jar) {
        return jarLoader.dex(jar);
    }

    public JSONObject jsonExt(String key, LinkedHashMap<String, String> jxs, String url) throws Throwable {
        return jarLoader.jsonExt(key, jxs, url);
    }

    public JSONObject jsonExtMix(String flag, String key, String name, LinkedHashMap<String, HashMap<String, String>> jxs, String url) throws Throwable {
        return jarLoader.jsonExtMix(flag, key, name, jxs, url);
    }

    private static class Loader {
        static volatile BaseLoader INSTANCE = new BaseLoader();
    }
}
