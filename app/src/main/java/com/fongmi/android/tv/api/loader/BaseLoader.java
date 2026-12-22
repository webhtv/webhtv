package com.fongmi.android.tv.api.loader;

import android.text.TextUtils;

import com.fongmi.android.tv.App;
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
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.function.Consumer;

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
        return site != null && site.getType() == 3 && isPy(site.getApi());
    }

    public boolean supportsJarPreload(Site site) {
        return site != null && site.getType() == 3 && isCsp(site.getApi());
    }

    public static String currentPreloadRevision(Site site) {
        if (site == null) return null;
        if (site.getType() == 3 && isPy(site.getApi())) {
            PyLoader py = get().owners.pyIfStarted();
            return py != null ? py.currentPreloadRevision(site.getKey(), site.getApi(), site.getExt()) : null;
        }
        if (site.getType() == 3 && isCsp(site.getApi())) {
            String jar = site.getJar() == null ? "" : site.getJar();
            return PyLoader.digest((site.getApi() + "\n" + site.getExt() + "\n" + jar).getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }
        if (site.getType() == 4 || site.getType() < 3) {
            return PyLoader.digest((site.getApi() + "\n" + site.getExt()).getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }
        return null;
    }

    public static String scriptRevision(byte[] script) { return PyLoader.digest(script); }

    public byte[] verifiedPreloadScript(Site site) {
        OwnerSet current = owners;
        if (!supportsPythonPreload(site)) return null;
        PyLoader py = current.pyIfStarted();
        return py != null ? py.verifiedPreloadScript(site.getKey(), site.getApi(), site.getExt()) : null;
    }

    public Spider getSpider(String key, String api, String ext, String jar) {
        OwnerSet current = owners;
        if (isPy(api)) return current.py().getSpider(key, api, ext);
        else if (isJs(api)) return current.js().getSpider(key, api, ext, jar);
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
        if (isJs(api)) current.js().setRecent(key);
        else if (isPy(api)) current.py().setRecent(key);
        else if (isCsp(api)) current.jarLoader.setRecent(Util.md5(jar));
    }

    public Object[] proxy(Map<String, String> params) throws Exception {
        OwnerSet current = owners;
        if (params.containsKey("siteKey") && !params.containsKey("_webhtvSpider")) {
            return getSpider(params.get("siteKey")).proxy(params);
        }
        if ("js".equals(params.get("do"))) {
            JsLoader js = current.jsIfStarted();
            return js != null ? js.proxy(params) : null;
        }
        if ("py".equals(params.get("do"))) {
            PyLoader py = current.pyIfStarted();
            return py != null ? py.proxy(params) : null;
        }
        return current.jarLoader.proxy(params);
    }

    public int currentClearEpoch() {
        return owners.jarLoader.currentClearEpoch();
    }

    public int currentJarEpoch() {
        return owners.jarLoader.currentEpoch();
    }

    public int prepareRecentJar(String jar) {
        JarLoader jarLoader = owners.jarLoader;
        if (jar == null || jar.isEmpty()) {
            return jarLoader.clearRecent();
        }
        String key = Util.md5(jar);
        return jarLoader.prepareRecent(key, jar);
    }

    public void prewarmJar(int expectedRecentEpoch, String jar) {
        if (jar == null || jar.isEmpty()) return;
        String key = Util.md5(jar);
        owners.jarLoader.parseJarRecent(expectedRecentEpoch, key, jar);
    }

    public void prewarmSharedJar(int expectedClearEpoch, String jar) {
        if (jar == null || jar.isEmpty()) return;
        String key = Util.md5(jar);
        owners.jarLoader.parseJarShared(expectedClearEpoch, key, jar);
    }

    public void setRecentJar(String jar) {
        prepareRecentJar(jar);
    }

    public void parseJar(String jar, boolean recent) {
        if (TextUtils.isEmpty(jar)) return;
        JarLoader jarLoader = owners.jarLoader;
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
        return owners.jarLoader.getRecentKey();
    }

    public DexClassLoader dex(String jar) {
        return owners.jarLoader.dex(jar);
    }

    public java.util.Set<String> activePluginKeys() {
        java.util.HashSet<String> keys = new java.util.HashSet<>();
        OwnerSet current = owners;
        keys.addAll(current.jarLoader.activeKeys());
        JsLoader js = current.jsIfStarted();
        if (js != null) keys.addAll(js.activeKeys());
        PyLoader py = current.pyIfStarted();
        if (py != null) keys.addAll(py.activeKeys());
        return java.util.Set.copyOf(keys);
    }

    public JSONObject jsonExt(String key, LinkedHashMap<String, String> jxs, String url) throws Throwable {
        return owners.jarLoader.jsonExt(key, jxs, url);
    }

    public JSONObject jsonExtMix(String flag, String key, String name, LinkedHashMap<String, HashMap<String, String>> jxs, String url) throws Throwable {
        return owners.jarLoader.jsonExtMix(flag, key, name, jxs, url);
    }

    // Registry owns initialization, cancellation, WASM and destruction. SpiderCache only
    // selects the playback instance and binds media URLs to that instance across refreshes.
    static final class ScriptSpiders {
        private final SpiderRegistry registry = new SpiderRegistry();
        private final Map<SpiderCache.Key, String> identities = new HashMap<>();
        private final SpiderCache playback;
        private final Class<? extends Spider> nativeType;
        private final ThreadLocal<String> selecting = new ThreadLocal<>();

        ScriptSpiders(String type, Class<? extends Spider> nativeType) {
            this.playback = new SpiderCache(type);
            this.nativeType = nativeType;
        }

        synchronized void setRecent(String site) {
            if (registry.isClosed()) return;
            selecting.set(site);
            playback.setRecent(site);
        }

        Spider get(SpiderCache.Key key, Callable<Spider> factory, Consumer<Throwable> log) {
            boolean selected = key.site().equals(selecting.get());
            selecting.remove();
            String id;
            synchronized (this) {
                if (registry.isClosed()) return new SpiderNull();
                id = identities.computeIfAbsent(key, ignored -> Integer.toString(identities.size()));
            }
            Spider spider = registry.get(id, factory, value -> {
                value.siteKey = key.site();
                value.init(App.get(), key.ext());
            }, log);
            if (spider instanceof SpiderNull) return spider;
            synchronized (this) {
                if (registry.isClosed()) return new SpiderNull();
                try {
                    Spider bound = playback.get(key, () -> spider);
                    // Non-playback lookups also expose native APIs, notably live danmaku.
                    return !selected && nativeType.isInstance(spider) ? spider : bound;
                } catch (Exception e) {
                    SpiderInit.report(e, log);
                    return new SpiderNull();
                }
            }
        }

        synchronized Spider getIfPresent(SpiderCache.Key key) {
            String id = identities.get(key);
            return id == null ? null : registry.getIfPresent(id);
        }

        synchronized boolean ifActive(SpiderCache.Key key, Spider expected, Runnable update) {
            String id = identities.get(key);
            return id != null && registry.ifActive(id, expected, update);
        }

        synchronized Set<String> activeKeys() {
            Set<String> keys = new HashSet<>();
            identities.forEach((key, id) -> {
                if (registry.getIfPresent(id) != null) keys.add(key.site());
            });
            return Set.copyOf(keys);
        }

        Object[] proxy(Map<String, String> params) throws Exception {
            selecting.remove();
            return playback.proxy(params);
        }

        synchronized Runnable retire() {
            Runnable cleanup = registry.retire();
            identities.clear();
            selecting.remove();
            playback.clear(); // Discard its destroy callback: the registry owns the same delegates.
            return cleanup;
        }
    }

    private static final class OwnerSet {
        private final JarLoader jarLoader;
        private volatile PyLoader pyLoader;
        private volatile JsLoader jsLoader;
        private boolean retired;

        private OwnerSet(OwnerSet previous) {
            jarLoader = new JarLoader(previous == null ? null : previous.jarLoader);
            if (previous != null) {
                PyLoader prevPy = previous.pyLoader;
                JsLoader prevJs = previous.jsLoader;
                if (prevPy != null) pyLoader = prevPy.successor();
                if (prevJs != null) jsLoader = new JsLoader(jarLoader, prevJs);
            }
        }

        private PyLoader pyIfStarted() { return pyLoader; }
        private JsLoader jsIfStarted() { return jsLoader; }

        private PyLoader py() {
            PyLoader current = pyLoader;
            if (current != null) return current;
            synchronized (this) {
                if (pyLoader == null) {
                    PyLoader created = new PyLoader();
                    if (retired) created.clear();
                    pyLoader = created;
                }
                return pyLoader;
            }
        }

        private JsLoader js() {
            JsLoader current = jsLoader;
            if (current != null) return current;
            synchronized (this) {
                if (jsLoader == null) {
                    JsLoader created = new JsLoader(jarLoader, null);
                    if (retired) created.clear();
                    jsLoader = created;
                }
                return jsLoader;
            }
        }

        private Runnable retire() {
            Runnable jar;
            Runnable py;
            Runnable js;
            synchronized (this) {
                retired = true;
                jar = jarLoader.retire();
                py = pyLoader != null ? pyLoader.retire() : null;
                js = jsLoader != null ? jsLoader.retire() : null;
            }
            return () -> {
                Throwable failure = null;
                try { jar.run(); } catch (Throwable error) { failure = SpiderRegistry.accumulate(failure, error); }
                if (py != null) try { py.run(); } catch (Throwable error) { failure = SpiderRegistry.accumulate(failure, error); }
                if (js != null) try { js.run(); } catch (Throwable error) { failure = SpiderRegistry.accumulate(failure, error); }
                if (failure != null) try { SpiderDebug.log("loader", failure); } catch (Throwable ignored) {}
            };
        }
    }

    private static class Loader {
        static volatile BaseLoader INSTANCE = new BaseLoader();
    }
}
