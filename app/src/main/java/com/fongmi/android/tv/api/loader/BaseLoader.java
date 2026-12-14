package com.fongmi.android.tv.api.loader;

import android.text.TextUtils;

import com.fongmi.android.tv.api.config.LiveConfig;
import com.fongmi.android.tv.api.config.VodConfig;
import com.fongmi.android.tv.bean.Live;
import com.fongmi.android.tv.bean.Site;
import com.fongmi.android.tv.utils.Task;
import com.github.catvod.crawler.Spider;
import com.github.catvod.crawler.SpiderNull;
import com.github.catvod.crawler.SpiderDebug;
import com.github.catvod.utils.Util;

import org.json.JSONObject;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

import dalvik.system.DexClassLoader;

public class BaseLoader {

    private volatile OwnerSet owners;

    private BaseLoader() {
        owners = new OwnerSet(null);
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
        Runnable cleanup;
        synchronized (this) {
            OwnerSet next = new OwnerSet(owners);
            cleanup = owners.retire();
            owners = next;
        }
        Task.execute(cleanup);
    }

    public boolean supportsPythonPreload(Site site) {
        return site.getType() == 3 && isPy(site.getApi());
    }

    public static String currentPreloadRevision(Site site) {
        if (site.getType() == 3 && isPy(site.getApi())) return get().owners.pyLoader.currentPreloadRevision(site.getKey(), site.getApi());
        if (site.getType() == 4) return PyLoader.digest((site.getApi() + "\n" + site.getExt()).getBytes(java.nio.charset.StandardCharsets.UTF_8));
        return null;
    }

    public static String scriptRevision(byte[] script) { return PyLoader.digest(script); }

    public byte[] verifiedPreloadScript(Site site) {
        OwnerSet current = owners;
        return supportsPythonPreload(site) ? current.pyLoader.verifiedPreloadScript(site.getKey(), site.getApi()) : null;
    }

    public Spider getSpider(String key, String api, String ext, String jar) {
        OwnerSet current = owners;
        if (isPy(api)) return current.pyLoader.getSpider(key, api, ext);
        else if (isJs(api)) return current.jsLoader.getSpider(key, api, ext, jar);
        else if (isCsp(api)) return current.jarLoader.getSpider(key, api, ext, jar);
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
        OwnerSet current = owners;
        if (isJs(api)) current.jsLoader.setRecent(key);
        else if (isPy(api)) current.pyLoader.setRecent(key);
        else if (isCsp(api)) current.jarLoader.setRecent(Util.md5(jar));
    }

    public Object[] proxy(Map<String, String> params) throws Exception {
        OwnerSet current = owners;
        if (params.containsKey("siteKey")) return getSpider(params.get("siteKey")).proxy(params);
        if ("js".equals(params.get("do"))) return current.jsLoader.proxy(params);
        if ("py".equals(params.get("do"))) return current.pyLoader.proxy(params);
        return current.jarLoader.proxy(params);
    }

    public void parseJar(String jar, boolean recent) {
        if (TextUtils.isEmpty(jar)) return;
        String key = Util.md5(jar);
        JarLoader loader = owners.jarLoader;
        loader.parseJar(key, jar);
        if (recent) loader.setRecent(key);
    }

    public DexClassLoader dex(String jar) {
        return owners.jarLoader.dex(jar);
    }

    public java.util.Set<String> activePluginKeys() {
        java.util.HashSet<String> keys = new java.util.HashSet<>();
        OwnerSet current = owners;
        keys.addAll(current.jarLoader.activeKeys());
        keys.addAll(current.jsLoader.activeKeys());
        keys.addAll(current.pyLoader.activeKeys());
        return java.util.Set.copyOf(keys);
    }

    public JSONObject jsonExt(String key, LinkedHashMap<String, String> jxs, String url) throws Throwable {
        return owners.jarLoader.jsonExt(key, jxs, url);
    }

    public JSONObject jsonExtMix(String flag, String key, String name, LinkedHashMap<String, HashMap<String, String>> jxs, String url) throws Throwable {
        return owners.jarLoader.jsonExtMix(flag, key, name, jxs, url);
    }

    private static final class OwnerSet {
        private final JarLoader jarLoader = new JarLoader();
        private final PyLoader pyLoader;
        private final JsLoader jsLoader;

        private OwnerSet(OwnerSet previous) {
            pyLoader = previous == null ? new PyLoader() : new PyLoader(previous.pyLoader);
            jsLoader = new JsLoader(jarLoader, previous == null ? null : previous.jsLoader);
        }

        private Runnable retire() {
            Runnable jar = jarLoader.retire();
            Runnable py = pyLoader.retire();
            Runnable js = jsLoader.retire();
            return () -> {
                Throwable failure = null;
                try { jar.run(); } catch (Throwable error) { failure = SpiderRegistry.accumulate(failure, error); }
                try { py.run(); } catch (Throwable error) { failure = SpiderRegistry.accumulate(failure, error); }
                try { js.run(); } catch (Throwable error) { failure = SpiderRegistry.accumulate(failure, error); }
                if (failure != null) try { SpiderDebug.log("loader", failure); } catch (Throwable ignored) {}
            };
        }
    }

    private static class Loader {
        static volatile BaseLoader INSTANCE = new BaseLoader();
    }
}
