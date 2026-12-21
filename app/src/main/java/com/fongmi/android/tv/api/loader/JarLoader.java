package com.fongmi.android.tv.api.loader;

import android.content.Context;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.utils.Download;
import com.fongmi.android.tv.utils.UrlUtil;
import com.github.catvod.crawler.Spider;
import com.github.catvod.crawler.SpiderDebug;
import com.github.catvod.net.OkHttp;
import com.github.catvod.utils.Path;
import com.github.catvod.utils.Util;
import com.google.common.collect.Interner;
import com.google.common.collect.Interners;

import org.json.JSONObject;

import java.io.File;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ConcurrentHashMap;

import dalvik.system.DexClassLoader;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

public class JarLoader {

    private static final Interner<String> JAR_FILE_LOCKS = Interners.newWeakInterner();

    /**
     * On translated runtimes (x86 emulator executing arm64 native code) ART's
     * {@code UnloadNativeLibraries()} calls into the binary translator and can
     * SIGSEGV from {@code HeapTaskDaemon}. Dropping a replaced
     * {@code DexClassLoader} therefore crashed the app on every interface
     * reload. Retiring the loader keeps it strongly reachable for the process
     * lifetime on those devices only, which skips the unsafe unload path.
     */
    private static final List<DexClassLoader> RETAINED_ON_TRANSLATED_RUNTIME = new ArrayList<>();

    private final ConcurrentHashMap<String, DexClassLoader> loaders;
    private final ConcurrentHashMap<String, ProxyMethod> methods;
    private final SpiderRegistry spiders;
    private volatile boolean closed;
    /** 同一次请求内 init 失败再试一次（与本地老口径一致）。 */
    private static final int SPIDER_INIT_ATTEMPTS = 2;
    private final ConcurrentHashMap<String, Object> locks;
    private volatile String recent;

    public JarLoader() {
        loaders = new ConcurrentHashMap<>();
        methods = new ConcurrentHashMap<>();
        spiders = new SpiderRegistry();
        locks = new ConcurrentHashMap<>();
    }

    Runnable retire() {
        Runnable spiderCleanup;
        Map<String, ProxyMethod> oldMethods;
        List<DexClassLoader> oldLoaders;
        synchronized (this) {
            if (closed) return () -> {};
            closed = true;
            spiderCleanup = spiders.retire();
            oldMethods = new HashMap<>(methods);
            oldLoaders = new ArrayList<>(loaders.values());
            methods.clear();
            loaders.clear();
            locks.clear();
            recent = null;
        }
        return () -> {
            Throwable failure = null;
            try { spiderCleanup.run(); } catch (Throwable error) { failure = error; }
            for (ProxyMethod method : oldMethods.values()) {
                try { method.close(); } catch (Throwable error) { failure = SpiderRegistry.accumulate(failure, error); }
            }
            retainTranslatedLoaders(oldLoaders);
            if (failure instanceof RuntimeException error) throw error;
            if (failure instanceof Error error) throw error;
        };
    }

    public void clear() { retire().run(); }

    private void retainTranslatedLoaders(Collection<DexClassLoader> previous) {
        if (previous.isEmpty() || !NativeBridgeGuard.isTranslatedRuntime()) return;
        synchronized (RETAINED_ON_TRANSLATED_RUNTIME) {
            RETAINED_ON_TRANSLATED_RUNTIME.addAll(previous);
            SpiderDebug.log("jar-loader", "retained translated loaders count=%s total=%s",
                    previous.size(), RETAINED_ON_TRANSLATED_RUNTIME.size());
        }
    }

    public void setRecent(String recent) {
        synchronized (this) {
            if (closed) return;
            this.recent = recent;
        }
        SpiderDebug.log("jar-loader", "recent=%s", recent);
    }

    public java.util.Set<String> activeKeys() {
        return java.util.Set.copyOf(loaders.keySet());
    }

    private OpenJar openDex(String key, File file) {
        if (closed || Thread.currentThread().isInterrupted()) {
            SpiderDebug.log("jar-loader", "load skip closed or interrupted key=%s", key);
            return null;
        }
        if (!Path.exists(file)) {
            SpiderDebug.log("jar-loader", "load skip missing key=%s file=%s", key, file);
            return null;
        }
        if (!file.setReadOnly()) {
            SpiderDebug.log("jar-loader", "load skip readonly failed key=%s file=%s size=%s", key, file.getAbsolutePath(), file.length());
            return null;
        }
        String cachePath = Path.jar().getAbsolutePath();
        SpiderDebug.log("jar-loader", "load start key=%s file=%s size=%s cache=%s", key, file.getAbsolutePath(), file.length(), cachePath);
        return new OpenJar(new CspDexClassLoader(file.getAbsolutePath(), cachePath, cachePath, App.get().getClassLoader()), file);
    }

    private void initializeJar(String key, DexClassLoader loader, File file) {
        if (closed) {
            retainTranslatedLoaders(List.of(loader));
            return;
        }
        long start = System.currentTimeMillis();
        invokeInit(key, loader);
        invokeNetworkCompat(key, loader);
        ProxyMethod proxy = invokeProxy(key, loader, file);
        boolean published = false;
        synchronized (this) {
            if (!closed) {
                if (proxy != null) methods.put(key, proxy);
                loaders.put(key, loader);
                proxy = null;
                published = true;
            }
        }
        if (proxy != null) proxy.close();
        if (published) {
            SpiderDebug.log("jar-loader", "load done key=%s cost=%sms", key, System.currentTimeMillis() - start);
        } else {
            retainTranslatedLoaders(List.of(loader));
        }
    }

    private void invokeNetworkCompat(String key, DexClassLoader loader) {
        try {
            Class<?> clz = loader.loadClass("com.github.catvod.parser.merge.j0.b");
            Method method = clz.getMethod("b", okhttp3.OkHttpClient.class);
            OkHttpClient client = OkHttp.client().newBuilder().addInterceptor(chain -> {
                Request request = chain.request();
                boolean iframe = request.url().host().endsWith("youtube.com") && request.url().encodedPath().contains("iframe_api");
                long start = System.currentTimeMillis();
                try {
                    Response response = chain.proceed(request);
                    if (iframe) SpiderDebug.log("youtube-iframe", "response code=%s final=%s type=%s encoding=%s length=%s cost=%sms", response.code(), response.request().url(), response.header("Content-Type"), response.header("Content-Encoding"), response.header("Content-Length"), System.currentTimeMillis() - start);
                    return response;
                } catch (Throwable e) {
                    if (iframe) SpiderDebug.log("youtube-iframe", "failed url=%s cost=%sms error=%s", request.url(), System.currentTimeMillis() - start, error(e));
                    throw e;
                }
            }).build();
            Class<?> environment = loader.loadClass("com.github.catvod.parser.merge.j0.c");
            environment.getConstructor(okhttp3.OkHttpClient.class).newInstance(client);
            SpiderDebug.log("jar-loader", "network client injected key=%s", key);
            try {
                Class<?> provider = loader.loadClass("com.github.catvod.parser.merge.P1.P");
                Object fetcher = provider.getMethod("b").invoke(null);
                Object response = clz.getMethod("a", String.class).invoke(fetcher, "https://www.youtube.com/iframe_api");
                String body = (String) response.getClass().getMethod("a").invoke(response);
                SpiderDebug.log("youtube-iframe", "probe success chars=%s", body == null ? -1 : body.length());
            } catch (Throwable e) {
                Throwable cause = e;
                while (cause.getCause() != null) cause = cause.getCause();
                SpiderDebug.log("youtube-iframe", "probe failed error=%s", cause.getClass().getName() + ":" + cause.getMessage());
                SpiderDebug.log("youtube-iframe", cause);
            }
        } catch (ClassNotFoundException | NoSuchMethodException ignored) {
            // Optional compatibility hook used only by jars which expose it.
        } catch (Throwable e) {
            SpiderDebug.log("jar-loader", "network client inject failed key=%s error=%s", key, error(e));
        }
    }

    private void invokeInit(String key, DexClassLoader loader) {
        long start = System.currentTimeMillis();
        try {
            SpiderDebug.log("jar-loader", "jar init start key=%s", key);
            Class<?> clz = loader.loadClass("com.github.catvod.spider.Init");
            Method method = clz.getMethod("init", Context.class);
            method.invoke(clz, App.get());
            SpiderDebug.log("jar-loader", "jar init done key=%s cost=%sms", key, System.currentTimeMillis() - start);
        } catch (Throwable e) {
            SpiderDebug.log("jar-loader", "jar init error key=%s cost=%sms error=%s", key, System.currentTimeMillis() - start, error(e));
            SpiderDebug.log("jar-loader", e);
            e.printStackTrace();
        }
    }

    private ProxyMethod invokeProxy(String key, DexClassLoader loader, File file) {
        long start = System.currentTimeMillis();
        try {
            Class<?> clz = loader.loadClass("com.github.catvod.spider.Proxy");
            Method method = clz.getMethod("proxy", Map.class);
            PanProxyCompat compat = null;
            try {
                compat = PanProxyCompat.install(file, loader, message -> SpiderDebug.log("pan-proxy", message));
                if (compat != null) {
                    SpiderDebug.log("jar-loader", "pan proxy lifecycle compat enabled key=%s sha256=%s", key, PanProxyCompat.JAR_SHA256);
                }
            } catch (Exception e) {
                SpiderDebug.log("jar-loader", "pan proxy lifecycle compat unavailable key=%s error=%s", key, error(e));
            }
            SpiderDebug.log("jar-loader", "proxy method ready key=%s cost=%sms", key, System.currentTimeMillis() - start);
            return new ProxyMethod(method, compat);
        } catch (Throwable e) {
            SpiderDebug.log("jar-loader", "proxy method missing key=%s cost=%sms error=%s", key, System.currentTimeMillis() - start, error(e));
            e.printStackTrace();
            return null;
        }
    }

    public void parseJar(String key, String jar) {
        if (closed || loaders.containsKey(key)) return;
        if (jar.startsWith("assets")) jar = UrlUtil.convert(jar);
        Object lock;
        synchronized (this) {
            if (closed) return;
            lock = locks.computeIfAbsent(key, k -> new Object());
        }
        synchronized (lock) {
            if (closed || loaders.containsKey(key)) return;
            String[] texts = jar.split(";md5;");
            String md5 = texts.length > 1 ? texts[1].trim() : "";
            if (md5.startsWith("http")) md5 = OkHttp.string(md5).trim();
            jar = texts[0];
            SpiderDebug.log("jar-loader", "parse start key=%s source=%s md5=%s", key, source(jar), !md5.isEmpty());
            OpenJar opened = openJar(key, jar, md5);
            if (opened != null) initializeJar(key, opened.loader(), opened.file());
        }
    }

    private OpenJar openJar(String key, String jar, String md5) {
        boolean remote = jar.startsWith("http");
        if (remote || !md5.isEmpty()) {
            File cache = Path.jar(jar);
            // Serialize writes to a shared archive, not plugin initialization.
            synchronized (JAR_FILE_LOCKS.intern(cache.getAbsolutePath())) {
                if (closed || Thread.currentThread().isInterrupted()) return null;
                if (!md5.isEmpty() && Util.equals(jar, md5)) return openDex(key, cache);
                if (remote) return openDex(key, Download.create(jar, cache).get());
            }
        }
        if (jar.startsWith("file")) return openDex(key, Path.local(jar));
        // 配置里 jar 写的是原始 clan:// 或绝对路径（loadXbpqSites 会原样透传 globalSpider），
        // 与 fish 一致：兜底按本地文件解析，否则 PQ 类文件源静默加载不出来。
        File local = UrlUtil.toLocalFile(jar);
        return local != null && local.exists() ? openDex(key, local) : null;
    }

    public DexClassLoader dex(String jar) {
        if (closed) return null;
        try {
            String jaKey = Util.md5(jar);
            parseJar(jaKey, jar);
            return closed ? null : loaders.get(jaKey);
        } catch (Throwable e) {
            e.printStackTrace();
            return null;
        }
    }

    public Spider getSpider(String key, String api, String ext, String jar) {
        return getSpider("", key, api, ext, jar);
    }

    /**
     * 按 (命名空间, jar, siteKey) 取 spider：桥接解析非激活配置时不能写进激活配置的槽位。
     * 空命名空间等于原来的行为（jar md5 + siteKey），loaders 仍只按 jar md5 建键。
     */
    public Spider getSpider(String namespace, String key, String api, String ext, String jar) {
        String jaKey = Util.md5(jar);
        String spKey = jaKey + BaseLoader.slot(namespace, key);
        long start = System.currentTimeMillis();
        return spiders.get(spKey, () -> {
            // 单飞由 SpiderRegistry 保证（同键并发只跑一次 init）。但"瞬时失败"仍按本地老口径在
            // 同一次请求里再试一次：jar 刚落盘还没打开、init 被打断后又续上这类情况，以前靠这一次
            // 重试就能救回来；只靠下一次请求重建，等于把第一次的空白结果直接交给用户。
            Throwable last = null;
            for (int attempt = 1; attempt <= SPIDER_INIT_ATTEMPTS; attempt++) {
                try {
                    return createSpiderOnce(key, api, ext, jar, jaKey, start);
                } catch (CancellationException cancelled) {
                    throw cancelled;
                } catch (Throwable e) {
                    last = e;
                    if (closed || Thread.currentThread().isInterrupted()) break;
                    if (attempt < SPIDER_INIT_ATTEMPTS)
                        SpiderDebug.log("jar-loader", "spider init retry site=%s api=%s jar=%s attempt=%s error=%s", key, api, jaKey, attempt + 1, error(e));
                }
            }
            throw last instanceof RuntimeException re ? re : new IllegalStateException(last == null ? "spider init failed" : error(last));
        }, spider -> {}, e -> {
            if (isInterrupted(e)) {
                Thread.currentThread().interrupt();
                // 取消/跳过是正常路径（停搜、切源、退役），不写进错误日志。
                SpiderDebug.log("jar-loader", "spider init cancelled site=%s api=%s jar=%s", key, api, jaKey);
                return;
            }
            SpiderDebug.log("jar-loader", "spider init error site=%s api=%s jar=%s cost=%sms error=%s", key, api, jaKey, System.currentTimeMillis() - start, error(e));
            SpiderDebug.log("jar-loader", e);
        });
    }

    /**
     * 建一个实例并把 init 做完。init 必须在这里、在调用线程里同步做完：
     * 进详情前 {@code SiteContext.awaitQuiescent} 等的是"正在写的 init 落完"，
     * 谁派发就谁等，不能挪到别的线程去异步做。
     */
    private Spider createSpiderOnce(String key, String api, String ext, String jar, String jaKey, long start) throws Exception {
        if (closed || Thread.currentThread().isInterrupted()) {
            SpiderDebug.log("jar-loader", "spider init skip interrupted site=%s api=%s jar=%s", key, api, jaKey);
            throw new CancellationException("spider init skipped");
        }
        SpiderDebug.log("jar-loader", "spider init start site=%s api=%s jar=%s ext=%s", key, api, jaKey, ext == null ? 0 : ext.length());
        parseJar(jaKey, jar);
        DexClassLoader loader = loaders.get(jaKey);
        if (loader == null) throw new IllegalStateException("No jar loaded for key: " + jaKey);
        Spider spider = (Spider) loader.loadClass("com.github.catvod.spider." + api.split("csp_")[1]).newInstance();
        spider.siteKey = key;
        // 一次 init 会改写该 jar 内部的共享状态。正常并发 init 不排队；
        // 只是进详情前会等"正在写的 init"落完（SiteContext.awaitQuiescent）。
        // 唯一不进的条件是任务已被取消（线程被中断）：被打断的派发不该再写一遍环境。
        boolean envFree = SiteContext.enterInit(key);
        if (!envFree || Thread.currentThread().isInterrupted()) {
            SpiderDebug.log("jar-loader", "spider init skipped site=%s api=%s jar=%s interrupted=true envFree=%s", key, api, jaKey, envFree);
            throw new CancellationException("spider init skipped");
        }
        try {
            spider.init(App.get(), ext);
        } finally {
            SiteContext.exitInit(key);
        }
        SpiderDebug.log("jar-loader", "spider init done site=%s api=%s jar=%s class=%s cost=%sms", key, api, jaKey, spider.getClass().getName(), System.currentTimeMillis() - start);
        return spider;
    }

    private static boolean isInterrupted(Throwable e) {
        for (Throwable cause = e; cause != null; cause = cause.getCause()) {
            if (cause instanceof InterruptedException || cause instanceof CancellationException) return true;
        }
        return false;
    }

    /**
     * 丢掉该站当前实例，重新创建一份（新实例 = 一次新的 init）。
     *
     * <p>为什么要换实例而不是在原实例上再 init 一次：jar 里有两份状态跟着 init 走——
     * 实例自己的 {@code rule}（原实例上再 init 会把它从站点配置重建，运行中算出来并写进去的
     * 变量一起没了）、实例自己的变量缓存（{@code variableCache} 这类字段，init 不重置它，
     * 下一次预加载命中旧缓存直接返回）；换一个新实例两者都是全新的，那次 init 也会把 jar 里的
     * "当前规则"切到本站。旧实例直接丢弃，不在进详情这条路径上 destroy（搜索已停，这里没有别的
     * 线程在用它）。
     */
    public Spider recreateSpider(String namespace, String key, String api, String ext, String jar) {
        try {
            String spKey = Util.md5(jar) + BaseLoader.slot(namespace, key);
            Spider removed = spiders.remove(spKey);
            SpiderDebug.log("jar-loader", "spider recreate site=%s api=%s was=%s", key, api, removed == null ? "none" : removed.getClass().getName());
        } catch (Throwable e) {
            SpiderDebug.log("jar-loader", "spider recreate error site=%s api=%s error=%s", key, api, error(e));
        }
        return getSpider(namespace, key, api, ext, jar);
    }

    private String source(String jar) {
        if (jar == null) return null;
        jar = jar.replace("clan://", "file://tvbox/");
        if (jar.startsWith("http")) return "http:" + Util.md5(jar);
        if (jar.startsWith("file")) return "file:" + jar.length();
        if (jar.startsWith("/")) return "local:" + jar;
        return jar;
    }

    private String error(Throwable e) {
        Throwable cause = e.getCause() == null ? e : e.getCause();
        return cause.getClass().getSimpleName() + ":" + cause.getMessage();
    }

    private DexClassLoader requireRecentLoader() {
        String key = recent;
        DexClassLoader loader = key == null ? null : loaders.get(key);
        if (loader == null) throw new IllegalStateException("No jar loaded for recent key: " + recent);
        return loader;
    }

    public JSONObject jsonExt(String key, LinkedHashMap<String, String> jxs, String url) throws Throwable {
        Class<?> clz = requireRecentLoader().loadClass("com.github.catvod.parser.Json" + key);
        Method method = clz.getMethod("parse", LinkedHashMap.class, String.class);
        return (JSONObject) method.invoke(null, jxs, url);
    }

    public JSONObject jsonExtMix(String flag, String key, String name, LinkedHashMap<String, HashMap<String, String>> jxs, String url) throws Throwable {
        Class<?> clz = requireRecentLoader().loadClass("com.github.catvod.parser.Mix" + key);
        Method method = clz.getMethod("parse", LinkedHashMap.class, String.class, String.class, String.class);
        return (JSONObject) method.invoke(null, jxs, name, flag, url);
    }

    public Object[] proxy(Map<String, String> params) throws Exception {
        if (closed) return null;
        String key = recent;
        ProxyMethod method = key != null ? methods.get(key) : null;
        Object[] result = proxyInvoke(method, params);
        if (result != null) return result;
        return tryOthers(params);
    }

    private Object[] tryOthers(Map<String, String> p) {
        return methods.entrySet().stream().filter(e -> !e.getKey().equals(recent)).map(e -> proxyInvoke(e.getValue(), p)).filter(Objects::nonNull).findFirst().orElse(null);
    }

    private Object[] proxyInvoke(ProxyMethod proxy, Map<String, String> params) {
        try {
            if (closed || proxy == null) return null;
            if (proxy.compat != null && "pan".equals(params.get("do"))) {
                return proxy.compat.invoke(() -> (Object[]) proxy.method.invoke(null, params));
            }
            return (Object[]) proxy.method.invoke(null, params);
        } catch (Throwable e) {
            e.printStackTrace();
            return null;
        }
    }

    private record OpenJar(DexClassLoader loader, File file) {}

    private record ProxyMethod(Method method, PanProxyCompat compat) {
        void close() {
            if (compat != null) compat.close();
        }
    }
}
