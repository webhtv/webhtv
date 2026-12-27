package com.fongmi.android.tv.api.loader;

import android.content.Context;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.server.Server;
import com.fongmi.android.tv.utils.Download;
import com.fongmi.android.tv.utils.Task;
import com.fongmi.android.tv.utils.UrlUtil;
import com.github.catvod.crawler.Spider;
import com.github.catvod.crawler.SpiderDebug;
import com.github.catvod.crawler.SpiderNull;
import com.github.catvod.net.OkHttp;
import com.github.catvod.utils.Path;

import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.security.MessageDigest;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import dalvik.system.DexClassLoader;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

public class JarLoader {

    static final long JAR_REFRESH_INTERVAL_MS = TimeUnit.HOURS.toMillis(12);
    private static final AtomicLong CANDIDATE_SEQ = new AtomicLong();

    interface JarDownloader {
        File download(String url, File target) throws Exception;
    }

    record ParsedJarSpec(String jarUrl, boolean md5Required, String expectedMd5) {
    }

    private final Object stateLock = new Object();
    private final AtomicInteger clearEpoch;
    private final AtomicInteger recentEpoch;
    private final ConcurrentHashMap<String, Object> fileLocks;
    private final ConcurrentHashMap<String, AtomicInteger> fileGenerations;
    private volatile ConcurrentHashMap<String, DexClassLoader> loaders = new ConcurrentHashMap<>();
    private volatile ConcurrentHashMap<String, ProxyMethod> methods = new ConcurrentHashMap<>();
    private final Map<SpiderCache.Key, String> identities = new HashMap<>();
    private SpiderRegistry spiders = new SpiderRegistry();
    private final Map<String, String> jarSpecs = new HashMap<>();
    private volatile String recent;
    private volatile boolean closed;

    public JarLoader() {
        this(null);
    }

    JarLoader(JarLoader previous) {
        // A new owner must reject queued work from the old one and serialize writes
        // to the same on-disk targets, without sharing any live loaders or proxies.
        clearEpoch = previous == null ? new AtomicInteger(1) : previous.clearEpoch;
        recentEpoch = previous == null ? new AtomicInteger(1) : previous.recentEpoch;
        fileLocks = previous == null ? new ConcurrentHashMap<>() : previous.fileLocks;
        fileGenerations = previous == null ? new ConcurrentHashMap<>() : previous.fileGenerations;
    }

    public void clear() {
        clearNowAndReturnCleanup().run();
    }

    Runnable retire() {
        synchronized (stateLock) {
            if (closed) return () -> {};
            closed = true;
            return detachLocked();
        }
    }

    Runnable clearNowAndReturnCleanup() {
        synchronized (stateLock) {
            if (closed) return () -> {};
            return detachLocked();
        }
    }

    private Runnable detachLocked() {
        clearEpoch.incrementAndGet();
        recentEpoch.incrementAndGet();
        int loaderCount = loaders.size();
        int spiderCount = spiders.activeKeys().size();
        Runnable spiderCleanup = spiders.retire();
        Map<String, ProxyMethod> oldMethods = methods;
        loaders = new ConcurrentHashMap<>();
        methods = new ConcurrentHashMap<>();
        if (!closed) spiders = new SpiderRegistry();
        identities.clear();
        jarSpecs.clear();
        recent = null;
        return () -> {
            logDebug("clear loaders=%s spiders=%s methods=%s", loaderCount, spiderCount, oldMethods.size());
            Throwable failure = null;
            try { spiderCleanup.run(); } catch (Throwable error) { failure = error; }
            for (ProxyMethod method : oldMethods.values()) {
                try { method.close(); } catch (Throwable error) { failure = SpiderRegistry.accumulate(failure, error); }
            }
            if (failure instanceof RuntimeException error) throw error;
            if (failure instanceof Error error) throw error;
        };
    }

    public java.util.Set<String> activeKeys() {
        return java.util.Set.copyOf(loaders.keySet());
    }

    public int currentClearEpoch() {
        return clearEpoch.get();
    }

    public int currentEpoch() {
        return recentEpoch.get();
    }

    public int prepareRecent(String key, String jar) {
        synchronized (stateLock) {
            if (closed) return recentEpoch.get();
            if (Objects.equals(key, recent) && (jar == null || Objects.equals(jar, jarSpecs.get(key)))) {
                return recentEpoch.get();
            }
            int nextRecentEpoch = recentEpoch.incrementAndGet();
            if (key != null && jar != null) jarSpecs.put(key, jar);
            recent = key;
            return nextRecentEpoch;
        }
    }

    public int clearRecent() {
        synchronized (stateLock) {
            if (closed || recent == null) return recentEpoch.get();
            int nextRecentEpoch = recentEpoch.incrementAndGet();
            recent = null;
            return nextRecentEpoch;
        }
    }

    public String getRecentKey() {
        return recent;
    }

    public boolean isLoadedKey(String key) {
        return key != null && loaders.containsKey(key);
    }

    public void registerJar(String key, String jar) {
        if (key == null || jar == null) return;
        synchronized (stateLock) {
            if (!closed) jarSpecs.put(key, jar);
        }
    }

    public void setRecent(String recent) {
        synchronized (stateLock) {
            if (closed) return;
            this.recent = recent;
        }
        try {
            SpiderDebug.log("jar-loader", "recent=%s", recent);
        } catch (Throwable ignored) {
        }
    }

    private boolean isEpochValid(int expectedClearEpoch, int expectedRecentEpoch) {
        if (closed) return false;
        if (expectedClearEpoch > 0 && clearEpoch.get() != expectedClearEpoch) return false;
        if (expectedRecentEpoch > 0 && recentEpoch.get() != expectedRecentEpoch) return false;
        return true;
    }

    private Object fileLockFor(File target) {
        String key = target == null ? "" : target.getAbsolutePath();
        return fileLocks.computeIfAbsent(key, k -> new Object());
    }

    private AtomicInteger fileGenerationFor(File target) {
        String key = target == null ? "" : target.getAbsolutePath();
        return fileGenerations.computeIfAbsent(key, k -> new AtomicInteger(0));
    }

    private void load(int expectedClearEpoch, int expectedRecentEpoch, String key, File file) {
        long start = System.currentTimeMillis();
        if (!isEpochValid(expectedClearEpoch, expectedRecentEpoch)) {
            SpiderDebug.log("jar-loader", "load skip stale epoch key=%s", key);
            return;
        }
        if (Thread.currentThread().isInterrupted()) {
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
        ProxyMethod proxyMethod = buildProxy(key, loader, file);
        synchronized (stateLock) {
            if (!isEpochValid(expectedClearEpoch, expectedRecentEpoch)) {
                if (proxyMethod != null) proxyMethod.close();
                SpiderDebug.log("jar-loader", "load discard stale epoch key=%s cost=%sms", key, System.currentTimeMillis() - start);
                return;
            }
            if (proxyMethod != null) methods.put(key, proxyMethod);
            loaders.put(key, loader);
        }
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

    private ProxyMethod buildProxy(String key, DexClassLoader loader, File file) {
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
        parseJarShared(clearEpoch.get(), key, jar);
    }

    public void parseJar(int expectedRecentEpoch, String key, String jar) {
        parseJarRecent(expectedRecentEpoch, key, jar);
    }

    public void parseJarRecent(int expectedRecentEpoch, String key, String jar) {
        int capturedClearEpoch = clearEpoch.get();
        if (expectedRecentEpoch > 0 && recentEpoch.get() != expectedRecentEpoch) return;
        parseJarInternal(capturedClearEpoch, expectedRecentEpoch, key, jar);
    }

    public void parseJarShared(int expectedClearEpoch, String key, String jar) {
        int targetClearEpoch = expectedClearEpoch > 0 ? expectedClearEpoch : clearEpoch.get();
        parseJarInternal(targetClearEpoch, 0, key, jar);
    }

    private void parseJarInternal(int expectedClearEpoch, int expectedRecentEpoch, String key, String jar) {
        if (jar == null || jar.isEmpty()) return;
        if (!isEpochValid(expectedClearEpoch, expectedRecentEpoch)) return;
        if (loaders.containsKey(key)) return;
        synchronized (stateLock) {
            if (!isEpochValid(expectedClearEpoch, expectedRecentEpoch)) return;
            if (loaders.containsKey(key)) return;
            jarSpecs.put(key, jar);
        }
        ParsedJarSpec spec = parseJarSpec(jar, this::fetchRemoteMd5);
        if (!isEpochValid(expectedClearEpoch, expectedRecentEpoch)) return;
        String jarUrl = spec.jarUrl();
        if (jarUrl.startsWith("assets")) jarUrl = UrlUtil.convert(jarUrl);
        if (jarUrl.startsWith("http")) {
            File target = resolveHttpTargetFile(jarUrl);
            Object fileLock = fileLockFor(target);
            AtomicInteger fileGen = fileGenerationFor(target);
            synchronized (fileLock) {
                if (!isEpochValid(expectedClearEpoch, expectedRecentEpoch)) return;
                if (loaders.containsKey(key)) return;
                logParseStart(key, jarUrl, spec);
                File resolved = resolveHttpJar(
                        jarUrl,
                        spec.md5Required(),
                        spec.expectedMd5(),
                        target,
                        System.currentTimeMillis(),
                        this::downloadJarFile,
                        this::scheduleBackgroundRefresh,
                        fileLock,
                        fileGen,
                        () -> isEpochValid(expectedClearEpoch, expectedRecentEpoch)
                );
                if (!isEpochValid(expectedClearEpoch, expectedRecentEpoch)) return;
                if (resolved != null) loadResolvedFile(expectedClearEpoch, expectedRecentEpoch, key, resolved);
                else logDebug("parse skip invalid or md5 mismatch key=%s md5Required=%s", key, spec.md5Required());
            }
        } else if (jarUrl.startsWith("file")) {
            File local = resolveLocalTargetFile(jarUrl);
            synchronized (fileLockFor(local)) {
                if (!isEpochValid(expectedClearEpoch, expectedRecentEpoch)) return;
                if (loaders.containsKey(key)) return;
                logParseStart(key, jarUrl, spec);
                if (spec.md5Required()) {
                    if (isValidMd5Hex(spec.expectedMd5()) && isValidJarFile(local, spec.expectedMd5())) {
                        loadResolvedFile(expectedClearEpoch, expectedRecentEpoch, key, local);
                    } else {
                        logDebug("parse skip local file md5 invalid/mismatch key=%s", key);
                    }
                } else if (isValidJarFile(local, "")) {
                    loadResolvedFile(expectedClearEpoch, expectedRecentEpoch, key, local);
                }
            }
        } else if (spec.md5Required()) {
            File target = resolveHttpTargetFile(jarUrl);
            synchronized (fileLockFor(target)) {
                if (!isEpochValid(expectedClearEpoch, expectedRecentEpoch)) return;
                if (loaders.containsKey(key)) return;
                logParseStart(key, jarUrl, spec);
                if (isValidMd5Hex(spec.expectedMd5()) && isValidJarFile(target, spec.expectedMd5())) {
                    loadResolvedFile(expectedClearEpoch, expectedRecentEpoch, key, target);
                } else {
                    logDebug("parse skip local md5 invalid/mismatch key=%s", key);
                }
            }
        }
    }

    private void logParseStart(String key, String jarUrl, ParsedJarSpec spec) {
        logDebug("parse start key=%s source=%s md5Required=%s md5Valid=%s", key, source(jarUrl), spec.md5Required(), isValidMd5Hex(spec.expectedMd5()));
    }

    private void logDebug(String format, Object... args) {
        try {
            SpiderDebug.log("jar-loader", format, args);
        } catch (Throwable ignored) {
        }
    }

    protected void scheduleBackgroundRefresh(Runnable task) {
        Task.execute(task);
    }

    protected String fetchRemoteMd5(String md5Url) {
        if (md5Url == null || !md5Url.startsWith("http")) return "";
        try (Response res = OkHttp.newCall(md5Url).execute()) {
            if (!res.isSuccessful() || res.body() == null) return "";
            return res.body().string();
        } catch (Throwable ignored) {
            return "";
        }
    }

    protected File resolveHttpTargetFile(String jarUrl) {
        return Path.jar(jarUrl);
    }

    protected File resolveLocalTargetFile(String jarUrl) {
        return Path.local(jarUrl);
    }

    protected File downloadJarFile(String url, File target) throws Exception {
        return Download.create(url, target).get();
    }

    protected void loadResolvedFile(int expectedClearEpoch, int expectedRecentEpoch, String key, File resolved) {
        load(expectedClearEpoch, expectedRecentEpoch, key, resolved);
    }

    boolean publishForTest(int expectedRecentEpoch, String key, DexClassLoader loader) {
        synchronized (stateLock) {
            if (!isEpochValid(0, expectedRecentEpoch)) return false;
            loaders.put(key, loader);
            return true;
        }
    }

    boolean publishSharedForTest(int expectedClearEpoch, String key, DexClassLoader loader) {
        synchronized (stateLock) {
            if (!isEpochValid(expectedClearEpoch, 0)) return false;
            loaders.put(key, loader);
            return true;
        }
    }

    static ParsedJarSpec parseJarSpec(String rawJar, Function<String, String> remoteMd5Fetcher) {
        if (rawJar == null) return new ParsedJarSpec("", false, "");
        int idx = rawJar.indexOf(";md5;");
        if (idx < 0) return new ParsedJarSpec(rawJar.trim(), false, "");
        String jarUrl = rawJar.substring(0, idx).trim();
        String md5Part = rawJar.substring(idx + 5).trim();
        if (md5Part.startsWith("http://") || md5Part.startsWith("https://")) {
            try {
                String fetched = remoteMd5Fetcher != null ? remoteMd5Fetcher.apply(md5Part) : "";
                md5Part = extractMd5Token(fetched);
            } catch (Throwable ignored) {
                md5Part = "";
            }
        } else {
            md5Part = extractMd5Token(md5Part);
        }
        return new ParsedJarSpec(jarUrl, true, isValidMd5Hex(md5Part) ? md5Part : "");
    }

    private static String extractMd5Token(String raw) {
        if (raw == null) return "";
        String cleaned = raw.trim();
        if (!cleaned.isEmpty() && cleaned.charAt(0) == '\uFEFF') {
            cleaned = cleaned.substring(1).trim();
        }
        if (cleaned.isEmpty()) return "";
        int ws = -1;
        for (int i = 0; i < cleaned.length(); i++) {
            if (Character.isWhitespace(cleaned.charAt(i))) {
                ws = i;
                break;
            }
        }
        return ws >= 0 ? cleaned.substring(0, ws) : cleaned;
    }

    static File parseAndResolveHttpJar(String rawJar, File cached, long nowMs, Function<String, String> remoteMd5Fetcher, JarDownloader downloader, Executor bgExecutor) {
        ParsedJarSpec spec = parseJarSpec(rawJar, remoteMd5Fetcher);
        return resolveHttpJar(spec.jarUrl(), spec.md5Required(), spec.expectedMd5(), cached, nowMs, downloader, bgExecutor);
    }

    static boolean isValidMd5Hex(String md5) {
        if (md5 == null || md5.length() != 32) return false;
        for (int i = 0; i < 32; i++) {
            char c = md5.charAt(i);
            boolean hex = (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F');
            if (!hex) return false;
        }
        return true;
    }

    static File resolveHttpJar(String jarUrl, boolean md5Required, String expectedMd5, File cached, long nowMs, JarDownloader downloader, Executor bgExecutor) {
        return resolveHttpJar(jarUrl, md5Required, expectedMd5, cached, nowMs, downloader, bgExecutor, new Object(), new AtomicInteger(), () -> true);
    }

    static File resolveHttpJar(
            String jarUrl,
            boolean md5Required,
            String expectedMd5,
            File cached,
            long nowMs,
            JarDownloader downloader,
            Executor bgExecutor,
            Object fileLock,
            AtomicInteger fileGen,
            BooleanSupplier epochGuard) {
        if (cached == null) return null;
        if (md5Required && !isValidMd5Hex(expectedMd5)) return null;
        File next = new File(cached.getAbsolutePath() + ".next");
        // Relative JARs in file:// configs resolve through our HTTP file gateway.
        // Its cached copy is only a read-only DEX target, never a substitute for the source.
        if (jarUrl.startsWith(Server.get().getAddress("/file/"))) {
            deleteQuietly(next);
            return downloadVerifiedJar(jarUrl, md5Required ? expectedMd5 : "", cached, downloader, fileGen, epochGuard);
        }
        if (md5Required) {
            if (isValidJarFile(cached, expectedMd5)) {
                if (next.exists() && !isValidJarFile(next, expectedMd5)) deleteQuietly(next);
                return cached;
            }
            if (next.exists()) {
                if (isValidJarFile(next, expectedMd5)) {
                    try {
                        fileGen.incrementAndGet();
                        Download.moveAtomically(next, cached);
                        return cached;
                    } catch (Throwable ignored) {
                        deleteQuietly(next);
                    }
                } else {
                    deleteQuietly(next);
                }
            }
            return downloadVerifiedJar(jarUrl, expectedMd5, cached, downloader, fileGen, epochGuard);
        }
        if (next.exists()) {
            if (isValidJarFile(next, "")) {
                try {
                    fileGen.incrementAndGet();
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
                int expectedFileGen = fileGen.incrementAndGet();
                bgExecutor.execute(() -> {
                    if (!epochGuard.getAsBoolean() || fileGen.get() != expectedFileGen) return;
                    File nextCandidate = candidateFile(next, ".tmp.");
                    try {
                        File downloaded = downloader.download(jarUrl, nextCandidate);
                        if (!epochGuard.getAsBoolean() || fileGen.get() != expectedFileGen) return;
                        if (isValidJarFile(downloaded, "")) {
                            synchronized (fileLock) {
                                if (epochGuard.getAsBoolean() && fileGen.get() == expectedFileGen) {
                                    Download.moveAtomically(downloaded, next);
                                }
                            }
                        }
                    } catch (Throwable ignored) {
                    } finally {
                        deleteQuietly(nextCandidate);
                    }
                });
            }
            return cached;
        }
        return downloadVerifiedJar(jarUrl, "", cached, downloader, fileGen, epochGuard);
    }

    private static File downloadVerifiedJar(String jarUrl, String expectedMd5, File cached, JarDownloader downloader,
                                            AtomicInteger fileGen, BooleanSupplier epochGuard) {
        File candidate = candidateFile(cached, ".candidate.");
        try {
            File downloaded = downloader.download(jarUrl, candidate);
            if (!epochGuard.getAsBoolean()) return null;
            if (isValidJarFile(downloaded, expectedMd5)) {
                fileGen.incrementAndGet();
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
        if (expectedMd5 != null && !expectedMd5.isEmpty()) {
            if (!md5Hex(file).equalsIgnoreCase(expectedMd5)) return false;
        }
        return hasValidJarArchive(file);
    }

    private static boolean hasValidJarArchive(File file) {
        try (ZipFile zip = new ZipFile(file)) {
            Enumeration<? extends ZipEntry> entries = zip.entries();
            boolean hasDex = false;
            byte[] buf = new byte[8192];
            CRC32 crc = new CRC32();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                if (entry == null) return false;
                long expectedSize = entry.getSize();
                long expectedCrc = entry.getCrc();
                if (expectedSize < 0 || expectedCrc < 0) return false;
                String name = entry.getName();
                if (entry.isDirectory()) {
                    if ("classes.dex".equals(name)) return false;
                    continue;
                }
                crc.reset();
                long actualSize = 0;
                try (InputStream is = zip.getInputStream(entry)) {
                    if (is == null) return false;
                    int read;
                    while ((read = is.read(buf)) != -1) {
                        crc.update(buf, 0, read);
                        actualSize += read;
                    }
                }
                if (actualSize != expectedSize) return false;
                if ((crc.getValue() & 0xFFFFFFFFL) != (expectedCrc & 0xFFFFFFFFL)) return false;
                if ("classes.dex".equals(name)) {
                    if (actualSize <= 0) return false;
                    hasDex = true;
                }
            }
            return hasDex;
        } catch (Throwable ignored) {
            return false;
        }
    }

    static String md5String(String src) {
        if (src == null || src.isEmpty()) return "";
        try {
            MessageDigest digest = MessageDigest.getInstance("MD5");
            byte[] bytes = digest.digest(src.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(32);
            for (byte b : bytes) sb.append(Integer.toString((b & 0xff) + 0x100, 16).substring(1));
            return sb.toString();
        } catch (Throwable ignored) {
            return "";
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
        String name = base.getName() + infix + Thread.currentThread().getId() + "." + CANDIDATE_SEQ.incrementAndGet();
        return parent == null ? new File(name) : new File(parent, name);
    }

    private static void deleteQuietly(File file) {
        if (file == null || !file.exists()) return;
        file.setWritable(true);
        file.delete();
    }

    public DexClassLoader dex(String jar) {
        if (closed) return null;
        try {
            int capturedClearEpoch = clearEpoch.get();
            String jaKey = md5String(jar);
            parseJarShared(capturedClearEpoch, jaKey, jar);
            synchronized (stateLock) {
                return clearEpoch.get() == capturedClearEpoch ? loaders.get(jaKey) : null;
            }
        } catch (Throwable e) {
            e.printStackTrace();
            return null;
        }
    }

    public Spider getSpider(String key, String api, String ext, String jar) {
        String jaKey = md5String(jar);
        // Superseded identities stay alive until clear for in-flight sessions.
        SpiderCache.Key identity = new SpiderCache.Key(key, api, ext, jar);
        String id;
        SpiderRegistry registry;
        int capturedClearEpoch;
        synchronized (stateLock) {
            if (closed) return new SpiderNull();
            registry = spiders;
            capturedClearEpoch = clearEpoch.get();
            id = identities.computeIfAbsent(identity, ignored -> Integer.toString(identities.size()));
        }
        long start = System.currentTimeMillis();
        return registry.get(id, () -> {
            logDebug("spider init start site=%s api=%s jar=%s ext=%s", key, api, jaKey, ext == null ? 0 : ext.length());
            if (registry.isClosed()) return new SpiderNull();
            parseJar(jaKey, jar);
            DexClassLoader loader;
            synchronized (stateLock) {
                if (!isEpochValid(capturedClearEpoch, 0)) return new SpiderNull();
                loader = loaders.get(jaKey);
            }
            if (loader == null) throw new IllegalStateException("No jar loaded for key: " + jaKey);
            return createSpiderInstance(loader, key, api, ext);
        }, spider -> {
            spider.siteKey = key;
            spider.init(App.get(), ext);
            logDebug("spider init done site=%s api=%s jar=%s class=%s cost=%sms", key, api, jaKey, spider.getClass().getName(), System.currentTimeMillis() - start);
        }, e -> {
            logDebug("spider init error site=%s api=%s jar=%s cost=%sms error=%s", key, api, jaKey, System.currentTimeMillis() - start, error(e));
            SpiderDebug.log("jar-loader", e);
            e.printStackTrace();
        });
    }

    protected Spider createSpiderInstance(DexClassLoader loader, String key, String api, String ext) throws Exception {
        return (Spider) loader.loadClass("com.github.catvod.spider." + api.split("csp_")[1]).newInstance();
    }

    private String source(String jar) {
        if (jar.startsWith("http")) return "http:" + md5String(jar);
        if (jar.startsWith("file")) return "file:" + jar.length();
        return jar;
    }

    private String error(Throwable e) {
        Throwable cause = e.getCause() == null ? e : e.getCause();
        return cause.getClass().getSimpleName() + ":" + cause.getMessage();
    }

    private void ensureRecentLoaded() {
        int capturedClearEpoch;
        String key;
        String spec;
        synchronized (stateLock) {
            capturedClearEpoch = clearEpoch.get();
            key = recent;
            spec = key != null ? jarSpecs.get(key) : null;
        }
        if (key != null && !loaders.containsKey(key) && spec != null) {
            parseJarShared(capturedClearEpoch, key, spec);
        }
    }

    private DexClassLoader requireRecentLoader() {
        ensureRecentLoaded();
        String key = recent;
        DexClassLoader loader = key != null ? loaders.get(key) : null;
        if (loader == null) throw new IllegalStateException("No jar loaded for recent key: " + key);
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
        String key = recent;
        ConcurrentHashMap<String, ProxyMethod> currentMethods = methods;
        ProxyMethod method = key != null ? currentMethods.get(key) : null;
        Object[] result = proxyInvoke(method, params);
        if (result != null) return result;
        return tryOthers(currentMethods, key, params);
    }

    private Object[] tryOthers(ConcurrentHashMap<String, ProxyMethod> currentMethods, String recentKey, Map<String, String> p) {
        return currentMethods.entrySet().stream().filter(e -> !e.getKey().equals(recentKey)).map(e -> proxyInvoke(e.getValue(), p)).filter(Objects::nonNull).findFirst().orElse(null);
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

    private record ProxyMethod(Method method, PanProxyCompat compat) {
        void close() {
            if (compat != null) compat.close();
        }
    }
}
