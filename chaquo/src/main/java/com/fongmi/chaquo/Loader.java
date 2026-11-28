package com.fongmi.chaquo;

import android.text.TextUtils;

import com.chaquo.python.PyObject;
import com.chaquo.python.Python;
import com.github.catvod.crawler.SpiderDebug;
import com.github.catvod.net.OkHttp;
import com.github.catvod.utils.Path;
import com.github.catvod.utils.Util;

import java.io.File;
import java.nio.charset.StandardCharsets;

import okhttp3.Response;

public class Loader {

    private final PyObject app;
    private final java.util.Map<Spider, String> versions = java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());

    public Loader() {
        if (!Python.isStarted()) Python.start(Platform.create());
        try {
            Python.getInstance().getModule("webhtv_logging").callAttr("install");
        } catch (RuntimeException error) {
            SpiderDebug.log("python-spider", error);
        }
        app = Python.getInstance().getModule("app");
    }

    public Spider spider(String api) {
        return spider(api, false);
    }

    public Spider spider(String api, boolean trackVersion) {
        String name = scriptName(api);
        String source = source(api, name);
        if (!trackVersion) {
            PyObject obj = app.callAttr("spider", Path.py().getAbsolutePath(), source, name);
            return new Spider(app, obj, api);
        }
        var loaded = app.callAttr("spider_with_version", Path.py().getAbsolutePath(), source, name).asList();
        Spider spider = new Spider(app, loaded.get(0), api);
        versions.put(spider, loaded.get(1).toString());
        return spider;
    }

    public byte[] verifiedPreloadScript(Spider active, String api) {
        int limit = 128 * 1024;
        String expected = versions.get(active);
        File snapshot = Path.py(scriptName(api));
        if (expected == null || !snapshot.isFile() || snapshot.length() == 0 || snapshot.length() > limit) return null;
        try (var input = new java.io.FileInputStream(snapshot);
             var output = new java.io.ByteArrayOutputStream((int) snapshot.length())) {
            byte[] buffer = new byte[8192];
            for (int count; (count = input.read(buffer)) != -1; ) {
                if (count > limit - output.size()) return null;
                output.write(buffer, 0, count);
            }
            byte[] bytes = output.toByteArray();
            return expected.equals(digest(bytes)) ? bytes : null;
        } catch (java.io.IOException unreadable) {
            return null;
        }
    }

    public Spider initSnapshot(byte[] script, String site, String extend, java.util.function.Consumer<Spider> beforeInit) {
        String name = "worker_" + java.util.UUID.randomUUID().toString().replace("-", "") + ".py";
        var obj = app.callAttr("spider_from_snapshot", Path.py().getAbsolutePath(), script, name);
        var dependency = app.callAttr("getDependence", obj);
        if (dependency != null && !dependency.asList().isEmpty()) throw new IllegalStateException("unverified worker dependency");
        var spider = new Spider(app, obj, name);
        spider.siteKey = site;
        obj.put("siteKey", site);
        beforeInit.accept(spider);
        app.callAttr("init", obj, extend);
        return spider;
    }

    private static String digest(byte[] bytes) {
        try {
            byte[] digest = java.security.MessageDigest.getInstance("SHA-256").digest(bytes);
            StringBuilder hex = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                hex.append(Character.forDigit((b >>> 4) & 15, 16));
                hex.append(Character.forDigit(b & 15, 16));
            }
            return hex.toString();
        } catch (java.security.NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private String source(String api, String name) {
        if (!api.startsWith("http")) return api;
        File cache = Path.py(name);
        try (Response response = OkHttp.newCall(OkHttp.client(15000), api).execute()) {
            if (!response.isSuccessful()) throw new IllegalStateException("HTTP " + response.code());
            String source = response.body().string();
            if (TextUtils.isEmpty(source)) throw new IllegalStateException("Empty python script");
            Path.write(cache, source.getBytes(StandardCharsets.UTF_8));
            return source;
        } catch (Exception e) {
            String cached = Path.read(cache);
            if (!TextUtils.isEmpty(cached)) return cached;
            throw new IllegalStateException("Unable to download python script: " + api, e);
        }
    }

    private String scriptName(String api) {
        String lower = api.toLowerCase();
        String suffix = lower.contains(".py") ? ".py" : ".script";
        return Util.md5(api) + suffix;
    }
}
