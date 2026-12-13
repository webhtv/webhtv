package com.fongmi.chaquo;

import android.content.Context;

import androidx.annotation.Keep;

import com.chaquo.python.PyObject;
import com.github.catvod.utils.Path;
import com.github.catvod.utils.UriUtil;
import com.github.catvod.utils.Util;
import com.google.gson.Gson;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

public class Spider extends com.github.catvod.crawler.Spider {

    private final PyObject app;
    private final PyObject obj;
    private final String api;
    private final Gson gson;
    private final Set<DanmakuSubscription> danmakuSubscriptions = ConcurrentHashMap.newKeySet();
    private final AtomicBoolean destroyed = new AtomicBoolean();

    public Spider(PyObject app, PyObject obj, String api) {
        this.gson = new Gson();
        this.app = app;
        this.obj = obj;
        this.api = api;
    }

    @Override
    public void init(Context context, String extend) {
        PyObject dependence = app.callAttr("getDependence", obj);
        if (dependence != null) for (PyObject item : dependence.asList()) download(item + ".py");
        obj.put("siteKey", siteKey);
        app.callAttr("init", obj, extend);
    }

    @Override
    public String homeContent(boolean filter) {
        return app.callAttr("homeContent", obj, filter).toString();
    }

    @Override
    public String homeVideoContent() {
        return app.callAttr("homeVideoContent", obj).toString();
    }

    @Override
    public String categoryContent(String tid, String pg, boolean filter, HashMap<String, String> extend) {
        return app.callAttr("categoryContent", obj, tid, pg, filter, gson.toJson(extend)).toString();
    }

    @Override
    public String detailContent(List<String> ids) {
        return app.callAttr("detailContent", obj, gson.toJson(ids)).toString();
    }

    @Override
    public String searchContent(String key, boolean quick) {
        return app.callAttr("searchContent", obj, key, quick).toString();
    }

    @Override
    public String searchContent(String key, boolean quick, String pg) {
        return app.callAttr("searchContent", obj, key, quick, pg).toString();
    }

    @Override
    public String playerContent(String flag, String id, List<String> vipFlags) {
        return app.callAttr("playerContent", obj, flag, id, gson.toJson(vipFlags)).toString();
    }

    public String playerContentForPreload(String flag, String id, List<String> vipFlags, boolean bypassLocalProxyRewrite) {
        if (!bypassLocalProxyRewrite) return playerContent(flag, id, vipFlags);
        return app.callAttr("playerContentForPreload", obj, flag, id, gson.toJson(vipFlags), true).toString();
    }

    @Override
    public String liveContent(String url) {
        return app.callAttr("liveContent", obj, url).toString();
    }

    @Override
    public boolean manualVideoCheck() {
        return app.callAttr("manualVideoCheck", obj).toBoolean();
    }

    @Override
    public boolean isVideoFormat(String url) {
        return app.callAttr("isVideoFormat", obj, url).toBoolean();
    }

    @Override
    public Object[] proxy(Map<String, String> params) throws Exception {
        List<PyObject> list = app.callAttr("localProxy", obj, gson.toJson(params)).asList();
        boolean base64 = list.size() > 4 && list.get(4).toInt() == 1;
        boolean header = list.size() > 3 && list.get(3) != null;
        Object[] result = new Object[4];
        result[0] = list.get(0).toInt();
        result[1] = list.get(1).toString();
        result[2] = getStream(list.get(2), base64);
        result[3] = header ? getHeader(list.get(3)) : null;
        return result;
    }

    @Override
    public String action(String action) {
        return app.callAttr("action", obj, action).toString();
    }

    @Override
    public AutoCloseable danmaku(String id, Consumer<JSONObject> emit) {
        if (id == null || id.isBlank()) throw new IllegalArgumentException("Danmaku ID is required");
        if (emit == null) throw new IllegalArgumentException("Danmaku listener is required");
        if (destroyed.get()) throw new IllegalStateException("Spider is destroyed");
        Emitter emitter = new Emitter(emit);
        DanmakuSubscription subscription = new DanmakuSubscription(emitter);
        danmakuSubscriptions.add(subscription);
        if (destroyed.get()) { subscription.close(); throw new IllegalStateException("Spider is destroyed"); }
        PyObject stop;
        try {
            stop = app.callAttr("danmaku", obj, id, emitter);
            if (stop == null) throw new IllegalStateException("Spider returned no stop function");
            subscription.install(stop);
            return subscription;
        } catch (RuntimeException | Error error) {
            subscription.close();
            throw error;
        }
    }

    private final class DanmakuSubscription implements AutoCloseable {
        private final Emitter emitter;
        private final AtomicBoolean closed = new AtomicBoolean();
        private final AtomicReference<PyObject> stop = new AtomicReference<>();
        DanmakuSubscription(Emitter emitter) { this.emitter = emitter; }
        void install(PyObject function) {
            stop.set(function);
            if (closed.get()) stopOnce();
        }
        private void stopOnce() {
            PyObject function = stop.getAndSet(null);
            if (function != null) function.call();
        }
        @Override public void close() {
            if (!closed.compareAndSet(false, true)) return;
            emitter.close();
            danmakuSubscriptions.remove(this);
            stopOnce();
        }
    }

    @Keep
    public static final class Emitter {

        private final AtomicReference<Consumer<JSONObject>> listener;

        private Emitter(Consumer<JSONObject> listener) {
            this.listener = new AtomicReference<>(listener);
        }

        public void emit(String json) throws JSONException {
            if (json == null) return;
            Consumer<JSONObject> current = listener.get();
            if (current != null) current.accept(new JSONObject(json));
        }

        private void close() {
            listener.set(null);
        }
    }

    @Override
    public void destroy() {
        if (!destroyed.compareAndSet(false, true)) return;
        DanmakuSubscription[] subscriptions = danmakuSubscriptions.toArray(new DanmakuSubscription[0]);
        for (DanmakuSubscription subscription : subscriptions) {
            try { subscription.close(); } catch (RuntimeException ignored) { }
        }
        try {
            app.callAttr("destroy", obj);
        } catch (Exception ignored) {
        }
    }

    private Map<String, String> getHeader(PyObject obj) {
        try {
            Map<String, String> header = new HashMap<>();
            for (Map.Entry<PyObject, PyObject> entry : obj.asMap().entrySet()) header.put(entry.getKey().toString(), entry.getValue().toString());
            return header;
        } catch (Exception e) {
            return null;
        }
    }

    private ByteArrayInputStream getStream(PyObject o, boolean base64) {
        if (o == null) return null;
        if (o.type().toString().contains("bytes")) return new ByteArrayInputStream(o.toJava(byte[].class));
        String content = o.toString();
        if (base64 && content.contains("base64,")) content = content.split("base64,")[1];
        return new ByteArrayInputStream(base64 ? Util.decode(content) : content.getBytes());
    }

    private void download(String name) {
        String path = Path.py(name).getAbsolutePath();
        String url = UriUtil.resolve(api, name);
        app.callAttr("download", path, url);
    }
}
