package com.fongmi.android.tv.api.loader;

import android.content.Context;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.utils.Download;
import com.fongmi.android.tv.utils.UrlUtil;
import com.github.catvod.crawler.Spider;
import com.github.catvod.crawler.SpiderDebug;
import com.github.catvod.crawler.SpiderNull;
import com.github.catvod.net.OkHttp;
import com.github.catvod.utils.Path;
import com.github.catvod.utils.Util;

import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.lang.reflect.Method;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;

import dalvik.system.DexClassLoader;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

public class JarLoader {

    static final long JAR_REFRESH_INTERVAL_MS = TimeUnit.HOURS.toMillis(12);

    interface JarDownloader {
        File download(String url, File target) throws Exception;
    }

    private final ConcurrentHashMap<String, DexClassLoader> loaders;
    private final ConcurrentHashMap<String, ProxyMethod> methods;
    private final ConcurrentHashMap<String, Spider> spiders;
    private final ConcurrentHashMap<String, Object> locks;
    private final ConcurrentHashMap<String, String> jarSpecs;
    private volatile String recent;

    public JarLoader() {
        loaders = new ConcurrentHashMap<>();
        methods = new ConcurrentHashMap<>();
        spiders = new ConcurrentHashMap<>();
        locks = new ConcurrentHashMap<>();
        jarSpecs = new ConcurrentHashMap<>();
    }

    public void clear() {
        SpiderDebug.log("jar-loader", "clear loaders=%s spiders=%s methods=%s", loaders.size(), spiders.size(), methods.size());
        spiders.values().forEach(Spider::destroy);
        methods.values().forEach(ProxyMethod::close);
        loaders.clear();
        methods.clear();
        spiders.clear();
        locks.clear();
        jarSpecs.clear();
        recent = null;
    }

    public void registerJar(String key, String jar) {
        if (key != null && jar != null) jarSpecs.put(key, jar);
    }

    public void setRecent(String recent) {
        this.recent = recent;
        SpiderDebug.log("jar-loader", "recent=%s", recent);
    }

    private void load(String key, File file) {
        long start = System.currentTimeMillis();
        if (Thread.interrupted()) {
            SpiderDebug.log("jar-loader", "load skip interrupted key=%s", key);
            return;
        }
        if (!Path.exists(file)) {
            SpiderDebug.log("jar-loader", "load skip missing key=%s file=%s", key, file);
            return;
        }
        if (!file.setReadOnly()) {
            SpiderDebug.log("jar-loader", "load skip readonly failed key=%s file=%s size=%s", key, file.getAbsolutePath(), file.length());
            return;
        }
        String cachePath = Path.jar().getAbsolutePath();
        SpiderDebug.log("jar-loader", "load start key=%s file=%s size=%s cache=%s", key, file.getAbsolutePath(), file.length(), cachePath);
        DexClassLoader loader = new CspDexClassLoader(file.getAbsolutePath(), cachePath, cachePath, App.get().getClassLoader());
        invokeInit(key, loader);
        invokeNetworkCompat(key, loader);
        invokeProxy(key, loader, file);
        loaders.put(key, loader);
        SpiderDebug.log("jar-loader", "load done key=%s cost=%sms", key, System.currentTimeMillis() - start);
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

    private void invokeProxy(String key, DexClassLoader loader, File file) {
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
            methods.put(key, new ProxyMethod(method, compat));
            SpiderDebug.log("jar-loader", "proxy method ready key=%s cost=%sms", key, System.currentTimeMillis() - start);
        } catch (Throwable e) {
            SpiderDebug.log("jar-loader", "proxy method missing key=%s cost=%sms error=%s", key, System.currentTimeMillis() - start, error(e));
            e.printStackTrace();
        }
    }

    public void parseJar(String key, String jar) {
        if (loaders.containsKey(key)) return;
        jarSpecs.put(key, jar);
        if (jar.startsWith("assets")) jar = UrlUtil.convert(jar);
        Object lock = locks.computeIfAbsent(key, k -> new Object());
        synchronized (lock) {
            if (loaders.containsKey(key)) return;
            String[] texts = jar.split(";md5;");
            String md5 = texts.length > 1 ? texts[1].trim() : "";
            if (md5.startsWith("http")) md5 = OkHttp.string(md5).trim();
            jar = texts[0];
            SpiderDebug.log("jar-loader", "parse start key=%s source=%s md5=%s", key, source(jar), !md5.isEmpty());
            if (jar.startsWith("http")) {
                File resolved = resolveHttpJar(jar, md5, Path.jar(jar), System.currentTimeMillis(), (u, t) -> Download.create(u, t).get(), com.fongmi.android.tv.utils.Task::execute);
                if (resolved != null) load(key, resolved);
                else SpiderDebug.log("jar-loader", "parse skip invalid or md5 mismatch key=%s md5=%s", key, !md5.isEmpty());
            } else if (!md5.isEmpty() && Util.equals(jar, md5)) {
                load(key, Path.jar(jar));
            } else if (jar.startsWith("file")) {
                load(key, Path.local(jar));
            }
        }
    }

    static File resolveHttpJar(String jarUrl, String expectedMd5, File cached, long nowMs, JarDownloader downloader, Executor bgExecutor) {
        if (cached == null) return null;
        File next = new File(cached.getAbsolutePath() + ".next");
        boolean hasMd5 = expectedMd5 != null && !expectedMd5.isEmpty();
        if (hasMd5) {
            if (isValidJarFile(cached, expectedMd5)) {
                if (next.exists() && !isValidJarFile(next, expectedMd5)) deleteQuietly(next);
                return cached;
            }
            if (next.exists()) {
                if (isValidJarFile(next, expectedMd5)) {
                    try {
                        Download.moveAtomically(next, cached);
                        return cached;
                    } catch (Throwable ignored) {
                        deleteQuietly(next);
                    }
                } else {
                    deleteQuietly(next);
                }
            }
            File candidate = candidateFile(cached, ".candidate.");
            try {
                File downloaded = downloader.download(jarUrl, candidate);
                if (isValidJarFile(downloaded, expectedMd5)) {
                    Download.moveAtomically(downloaded, cached);
                    return cached;
                }
            } catch (Throwable ignored) {
            } finally {
                deleteQuietly(candidate);
            }
            return null;
        }
        if (next.exists()) {
            if (isValidJarFile(next, "")) {
                try {
                    Download.moveAtomically(next, cached);
                } catch (Throwable ignored) {
                    deleteQuietly(next);
                }
            } else {
                deleteQuietly(next);
            }
        }
        if (isValidJarFile(cached, "")) {
            if (bgExecutor != null && nowMs - cached.lastModified() > JAR_REFRESH_INTERVAL_MS) {
                bgExecutor.execute(() -> {
                    File nextCandidate = candidateFile(next, ".tmp.");
                    try {
                        File downloaded = downloader.download(jarUrl, nextCandidate);
                        if (isValidJarFile(downloaded, "")) {
                            Download.moveAtomically(downloaded, next);
                        }
                    } catch (Throwable ignored) {
                    } finally {
                        deleteQuietly(nextCandidate);
                    }
                });
            }
            return cached;
        }
        File candidate = candidateFile(cached, ".candidate.");
        try {
            File downloaded = downloader.download(jarUrl, candidate);
            if (isValidJarFile(downloaded, "")) {
                Download.moveAtomically(downloaded, cached);
                return cached;
            }
        } catch (Throwable ignored) {
        } finally {
            deleteQuietly(candidate);
        }
        return null;
    }

    static boolean isValidJarFile(File file, String expectedMd5) {
        if (file == null || !file.isFile() || file.length() <= 4) return false;
        if (!hasZipMagic(file)) return false;
        if (expectedMd5 != null && !expectedMd5.isEmpty()) {
            return md5Hex(file).equalsIgnoreCase(expectedMd5);
        }
        return true;
    }

    private static boolean hasZipMagic(File file) {
        byte[] header = new byte[4];
        try (FileInputStream fis = new FileInputStream(file)) {
            int read = fis.read(header);
            return read == 4 && header[0] == 0x50 && header[1] == 0x4B && header[2] == 0x03 && header[3] == 0x04;
        } catch (Throwable ignored) {
            return false;
        }
    }

    static String md5Hex(File file) {
        try (FileInputStream fis = new FileInputStream(file)) {
            MessageDigest digest = MessageDigest.getInstance("MD5");
            byte[] buf = new byte[16384];
            int count;
            while ((count = fis.read(buf)) != -1) digest.update(buf, 0, count);
            StringBuilder sb = new StringBuilder(32);
            for (byte b : digest.digest()) sb.append(Integer.toString((b & 0xff) + 0x100, 16).substring(1));
            return sb.toString();
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static File candidateFile(File base, String infix) {
        File parent = base.getParentFile();
        String name = base.getName() + infix + Thread.currentThread().getId();
        return parent == null ? new File(name) : new File(parent, name);
    }

    private static void deleteQuietly(File file) {
        if (file == null || !file.exists()) return;
        file.setWritable(true);
        file.delete();
    }

    public DexClassLoader dex(String jar) {
        try {
            String jaKey = Util.md5(jar);
            parseJar(jaKey, jar);
            return loaders.get(jaKey);
        } catch (Throwable e) {
            e.printStackTrace();
            return null;
        }
    }

    public Spider getSpider(String key, String api, String ext, String jar) {
        String jaKey = Util.md5(jar);
        String spKey = jaKey + key;
        return spiders.computeIfAbsent(spKey, k -> {
            long start = System.currentTimeMillis();
            try {
                SpiderDebug.log("jar-loader", "spider init start site=%s api=%s jar=%s ext=%s", key, api, jaKey, ext == null ? 0 : ext.length());
                parseJar(jaKey, jar);
                DexClassLoader loader = loaders.get(jaKey);
                if (loader == null) {
                    SpiderDebug.log("jar-loader", "spider init skip loader missing site=%s api=%s jar=%s cost=%sms", key, api, jaKey, System.currentTimeMillis() - start);
                    return new SpiderNull();
                }
                Spider spider = (Spider) loader.loadClass("com.github.catvod.spider." + api.split("csp_")[1]).newInstance();
                spider.siteKey = key;
                spider.init(App.get(), ext);
                SpiderDebug.log("jar-loader", "spider init done site=%s api=%s jar=%s class=%s cost=%sms", key, api, jaKey, spider.getClass().getName(), System.currentTimeMillis() - start);
                return spider;
            } catch (Throwable e) {
                SpiderDebug.log("jar-loader", "spider init error site=%s api=%s jar=%s cost=%sms error=%s", key, api, jaKey, System.currentTimeMillis() - start, error(e));
                SpiderDebug.log("jar-loader", e);
                e.printStackTrace();
                return new SpiderNull();
            }
        });
    }

    private String source(String jar) {
        if (jar.startsWith("http")) return "http:" + Util.md5(jar);
        if (jar.startsWith("file")) return "file:" + jar.length();
        return jar;
    }

    private String error(Throwable e) {
        Throwable cause = e.getCause() == null ? e : e.getCause();
        return cause.getClass().getSimpleName() + ":" + cause.getMessage();
    }

    private void ensureRecentLoaded() {
        String key = recent;
        if (key != null && !loaders.containsKey(key)) {
            String spec = jarSpecs.get(key);
            if (spec != null) parseJar(key, spec);
        }
    }

    private DexClassLoader requireRecentLoader() {
        ensureRecentLoaded();
        DexClassLoader loader = loaders.get(recent);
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
        ensureRecentLoaded();
        ProxyMethod method = recent != null ? methods.get(recent) : null;
        Object[] result = proxyInvoke(method, params);
        if (result != null) return result;
        return tryOthers(params);
    }

    private Object[] tryOthers(Map<String, String> p) {
        return methods.entrySet().stream().filter(e -> !e.getKey().equals(recent)).map(e -> proxyInvoke(e.getValue(), p)).filter(Objects::nonNull).findFirst().orElse(null);
    }

    private Object[] proxyInvoke(ProxyMethod proxy, Map<String, String> params) {
        try {
            if (proxy == null) return null;
            if (proxy.compat != null && "pan".equals(params.get("do"))) {
                return proxy.compat.invoke(() -> (Object[]) proxy.method.invoke(null, params));
            }
            return (Object[]) proxy.method.invoke(null, params);
        } catch (Throwable e) {
            e.printStackTrace();
            return null;
        }
    }

    private record ProxyMethod(Method method, PanProxyCompat compat) {
        void close() {
            if (compat != null) compat.close();
        }
    }
}
