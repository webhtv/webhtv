package com.fongmi.android.tv.api.loader;

import android.text.TextUtils;

import com.fongmi.android.tv.api.config.LiveConfig;
import com.fongmi.android.tv.api.config.VodConfig;
import com.fongmi.android.tv.api.config.VodSiteCatalog;
import com.fongmi.android.tv.bean.Live;
import com.fongmi.android.tv.bean.Site;
import com.fongmi.android.tv.plugin.hiker.HikerSpider;
import com.fongmi.android.tv.utils.Task;
import com.github.catvod.crawler.Spider;
import com.github.catvod.crawler.SpiderDebug;
import com.github.catvod.crawler.SpiderNull;
import com.github.catvod.utils.Util;

import org.json.JSONObject;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;

import dalvik.system.DexClassLoader;

public class BaseLoader {

    private volatile OwnerSet owners;
    private final java.util.concurrent.ConcurrentHashMap<String, Spider> catSpiders;
    private final java.util.concurrent.ConcurrentHashMap<String, Spider> hikerSpiders = new java.util.concurrent.ConcurrentHashMap<>();
    /** 网址站/WebHome 站点的网页抽取 spider：进程内一个实例就够了，它只是在 WebView 上读数。 */
    private final java.util.concurrent.ConcurrentHashMap<String, Spider> extractSpiders = new java.util.concurrent.ConcurrentHashMap<>();
    private final java.util.List<java.util.Set<String>> retiringKeys;
    private final java.util.ArrayDeque<Runnable> pendingClears;
    private boolean clearRunning;
    private final ThreadLocal<Boolean> clearing;
    private volatile Future<?> lastClear;

    private BaseLoader() {
        owners = new OwnerSet(null);
        catSpiders = new java.util.concurrent.ConcurrentHashMap<>();
        retiringKeys = new java.util.ArrayList<>();
        pendingClears = new java.util.ArrayDeque<>();
        clearing = new ThreadLocal<>();
    }

    public static BaseLoader get() {
        return Loader.INSTANCE;
    }

    /** 缓存槽键：空命名空间必须与原键逐字节相同——激活配置走的正是空命名空间。 */
    public static String slot(String namespace, String key) {
        return TextUtils.isEmpty(namespace) ? key : namespace + "@@@" + key;
    }

    /** 去掉缓存槽的命名空间前缀：插件脚本文件名只认脚本自己的 key。 */
    public static java.util.Set<String> baseKeys(java.util.Collection<String> slots) {
        java.util.HashSet<String> keys = new java.util.HashSet<>();
        for (String slot : slots) {
            if (TextUtils.isEmpty(slot)) continue;
            int mark = slot.indexOf("@@@");
            keys.add(mark < 0 ? slot : slot.substring(mark + 3));
        }
        return java.util.Set.copyOf(keys);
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

    public Future<?> clear() {
        return clear("unknown");
    }

    public Future<?> clear(String reason) {
        String source = reason == null || reason.isEmpty() ? "unknown" : reason;
        SpiderDebug.log("base-loader", "clear requested reason=%s", source);
        Runnable cleanup;
        java.util.Set<String> retiredSnapshot;
        FutureTask<Void> future;
        boolean dispatchNow;
        synchronized (this) {
            retiredSnapshot = owners.activeKeys();
            if (!retiredSnapshot.isEmpty()) retiringKeys.add(retiredSnapshot);
            OwnerSet next = new OwnerSet(owners);
            cleanup = owners.retire();
            owners = next;
            future = new FutureTask<>(() -> runClearTask(source, cleanup, retiredSnapshot), null);
            lastClear = future;
            if (clearRunning) {
                pendingClears.addLast(future);
                dispatchNow = false;
            } else {
                clearRunning = true;
                dispatchNow = true;
            }
        }
        catSpiders.clear();
        hikerSpiders.clear();
        extractSpiders.clear();
        if (dispatchNow) Task.execute(future);
        return future;
    }

    private void runClearTask(String source, Runnable cleanup, java.util.Set<String> retiredSnapshot) {
        clearing.set(true);
        SpiderDebug.log("base-loader", "clear start reason=%s", source);
        Runnable nextTask = null;
        try {
            cleanup.run();
        } finally {
            synchronized (this) {
                if (!retiredSnapshot.isEmpty()) retiringKeys.remove(retiredSnapshot);
                nextTask = pendingClears.pollFirst();
                if (nextTask == null) clearRunning = false;
            }
            clearing.remove();
            SpiderDebug.log("base-loader", "clear done reason=%s", source);
            if (nextTask != null) Task.execute(nextTask);
        }
    }

    public void awaitClear() throws InterruptedException {
        if (Boolean.TRUE.equals(clearing.get())) return;
        Future<?> future = lastClear;
        if (future == null) return;
        boolean waiting = !future.isDone();
        long start = System.nanoTime();
        if (waiting) SpiderDebug.log("base-loader", "clear wait start");
        try {
            future.get();
        } catch (ExecutionException e) {
            Throwable cause = e.getCause() == null ? e : e.getCause();
            SpiderDebug.log("base-loader", "clear wait failed error=%s:%s", cause.getClass().getSimpleName(), cause.getMessage());
            SpiderDebug.log("base-loader", cause);
        } finally {
            if (waiting) SpiderDebug.log("base-loader", "clear wait done elapsedMs=%d", (System.nanoTime() - start) / 1_000_000L);
        }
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
            return py != null ? py.currentPreloadRevision(site.getKey(), site.getApi()) : null;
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
        return py != null ? py.verifiedPreloadScript(site.getKey(), site.getApi()) : null;
    }

    public Spider getSpider(String key, String api, String ext, String jar) {
        return getSpider("", key, api, ext, jar);
    }

    /**
     * 同上，但把 spider 落进 {@code namespace} 的独立缓存槽。
     *
     * <p>四种 loader 的缓存原本只按 siteKey 建键：A、B 两个配置都有 siteKey=豆瓣 时，
     * 先解析 B 的豆瓣会把 B 的实例写进 A 的槽位，之后激活配置 A 的豆瓣一直被喂 B 的
     * spider，直到下一次 VodConfig.clear()。桥接路径因此按 (命名空间, siteKey) 建键，
     * 激活配置路径（空命名空间）的键保持原样。
     */
    public Spider getSpider(String namespace, String key, String api, String ext, String jar) {
        String slot = slot(namespace, key);
        // 猫源站点 type 也是 3，但 api 指向本机 bundle 的 HTTP 路由，得走协议适配而非本地引擎
        if (CatSpider.matches(api)) return catSpiders.computeIfAbsent(slot, k -> new CatSpider(api));
        // 海阔小程序站点：api 是 hiker://site/<id>，由 hiker-core 跑规则，沿用同一套缓存槽。
        // 必须和 js/py/jar 一样在创建时跑 init()：hiker 的宿主桥（规则级 storage、界面回调、
        // 网页兜底、本地代理、播放回写）都挂在 init 里，缺了它们规则里的 getItem/setItem 会静默失效
        // （期刊杂志这类靠 storage0 记分类的规则直接取不到列表）。
        if (HikerSpider.matches(api)) return SpiderInit.load(hikerSpiders, slot, () -> new HikerSpider(key, api),
                spider -> spider.init(com.fongmi.android.tv.App.get()),
                error -> {
                    SpiderDebug.log("HikerSpider", "hiker spider init failed: key=%s api=%s", key, api);
                    SpiderDebug.log("HikerSpider", error);
                });
        // 网址站 / WebHome 站点：api 是 webhome://extract[?url=…]，由页面抽取还原成原生列表。
        // 它不需要 init：会话（WebView）由 HomeWebController 在进站时挂上，抽不到就由宿主回退网页。
        if (com.fongmi.android.tv.web.WebExtractSpider.matches(api))
            return extractSpiders.computeIfAbsent(slot, k -> new com.fongmi.android.tv.web.WebExtractSpider(key, api));
        OwnerSet current = owners;
        if (isPy(api)) return current.py().getSpider(namespace, key, api, ext);
        else if (isJs(api)) return current.js().getSpider(namespace, key, api, ext, jar);
        else if (isCsp(api)) return current.jarLoader.getSpider(namespace, key, api, ext, jar);
        else return new SpiderNull();
    }

    /** 丢掉该站的 spider 实例并按同一份 ext 重新创建（见 {@link JarLoader#recreateSpider}）。 */
    public Spider recreateSpider(String namespace, String key, String api, String ext, String jar) {
        // 只有 jar 源按实例缓存 spider，py/js 由各自的 loader 管，这里保持原路径。
        if (isCsp(api)) return owners.jarLoader.recreateSpider(namespace, key, api, ext, jar);
        return getSpider(namespace, key, api, ext, jar);
    }

    public Spider getSpider(String key) {
        Site site = VodConfig.get().getSite(key);
        Live live = LiveConfig.get().getLive(key);
        if (!site.isEmpty()) return site.spider();
        if (!live.isEmpty()) return live.spider();
        return new SpiderNull();
    }

    /** 激活配置（不含命名空间）的 recent：与改动前的裸 siteKey / jar md5 完全一致。 */
    public void setRecent(String key, String api, String jar) {
        setRecent("", key, api, jar);
    }

    /**
     * 桥接配置的 recent 必须与槽位键同形，否则 {@code ?do=js} / {@code ?do=py} 子路由会串源。
     *
     * <p>js/py 的 {@code spiders} 表按 {@link #slot(String, String)} 建键，而
     * {@code JsLoader.proxy}/{@code PyLoader.proxy} 又拿 recent 去查同一张表；而这两条子路由的
     * 请求由站源脚本自己生成（quickjs 的 {@code ?do=js}、chaquo 的 {@code ?do=py} 都不带
     * siteKey/configKey），消费端只能靠 recent 定位。recent 若仍是裸 siteKey，桥接配置的请求
     * 要么查不到自己（proxy 返回 null → HTTP INVALID_RESPONSE），要么命中激活配置里同名站源的
     * 实例（与 B2 同类的串源）。jar 的 recent 是 jar md5，{@code loaders}/{@code methods} 也只按
     * md5 建键，本来就与 siteKey 无关，因此这里保持裸 md5。
     */
    public void setRecent(String namespace, String key, String api, String jar) {
        OwnerSet current = owners;
        if (isJs(api)) current.js().setRecent(namespace, key);
        else if (isPy(api)) current.py().setRecent(namespace, key);
        else if (isCsp(api)) current.jarLoader.setRecent(Util.md5(jar));
    }

    public Object[] proxy(Map<String, String> params) throws Exception {
        OwnerSet current = owners;
        if (params.containsKey("siteKey")) {
            // 显式带了 configKey 就必须解析到那条配置：解析不出来时抛错，绝不回落到激活配置，
            // 否则请求写的是 B、响应却来自 A。未带 configKey 时保持原有的激活配置语义。
            if (!TextUtils.isEmpty(params.get("configKey"))) return catalogSpider(params.get("configKey"), params.get("siteKey")).proxy(params);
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

    /**
     * 非激活配置的代理站源。/proxy 带着 configKey 时用它定位站点。
     *
     * <p>解析失败一律向外抛：Proxy.doResponse 的 catch 会把它转成带原文的 500 响应，
     * 客户端因此能看到「未知的配置标识」这类可区分的信息，而不是一个静默的空结果。
     */
    private Spider catalogSpider(String configKey, String siteKey) throws Exception {
        if (TextUtils.isEmpty(siteKey)) throw new IllegalArgumentException("缺少站点 key");
        Site site = VodSiteCatalog.database().load(configKey).find(siteKey);
        if (site.isEmpty()) throw new IllegalArgumentException("配置 " + configKey + " 里没有站点: " + siteKey);
        SpiderDebug.log("base-loader", "catalog proxy configKey=%s siteKey=%s", configKey, siteKey);
        return getSpider(VodSiteCatalog.namespace(configKey), site.getKey(), site.getApi(), site.getExt(), site.getJar());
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
        synchronized (this) {
            keys.addAll(owners.activeKeys());
            for (java.util.Set<String> retired : retiringKeys) keys.addAll(retired);
        }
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
        private volatile PyLoader pyLoader;
        private volatile JsLoader jsLoader;
        private boolean retired;

        private OwnerSet(OwnerSet previous) {
            if (previous != null) {
                PyLoader prevPy = previous.pyLoader;
                JsLoader prevJs = previous.jsLoader;
                if (prevPy != null) pyLoader = new PyLoader(prevPy);
                if (prevJs != null) jsLoader = new JsLoader(jarLoader, prevJs);
            }
        }

        private PyLoader pyIfStarted() { return pyLoader; }
        private JsLoader jsIfStarted() { return jsLoader; }

        private java.util.Set<String> activeKeys() {
            java.util.HashSet<String> keys = new java.util.HashSet<>();
            keys.addAll(jarLoader.activeKeys());
            JsLoader js = jsIfStarted();
            if (js != null) keys.addAll(js.activeKeys());
            PyLoader py = pyIfStarted();
            if (py != null) keys.addAll(py.activeKeys());
            return java.util.Set.copyOf(keys);
        }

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
