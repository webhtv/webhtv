package com.fongmi.android.tv.api.config;

import android.text.TextUtils;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.bean.Config;
import com.fongmi.android.tv.event.ConfigEvent;
import com.fongmi.android.tv.impl.Callback;
import com.fongmi.android.tv.server.Server;
import com.fongmi.android.tv.utils.Notify;
import com.fongmi.android.tv.utils.Task;
import com.fongmi.android.tv.utils.UrlUtil;
import com.github.catvod.bean.Header;
import com.github.catvod.bean.Proxy;
import com.github.catvod.net.OkHttp;
import com.github.catvod.utils.Json;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.io.InterruptedIOException;
import java.util.List;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

abstract class BaseConfig {

    public static final int VOD = 0;
    public static final int LIVE = 1;
    public static final int WALL = 2;

    protected final Object stateLock = new Object();
    private final AtomicInteger taskId = new AtomicInteger(0);

    protected boolean sync;
    protected volatile Config config;
    private volatile Future<?> future;

    protected abstract String getTag();

    protected abstract Config defaultConfig();

    protected abstract void load(Config config) throws Throwable;

    protected void load(int id, Config config) throws Throwable {
        load(config);
    }

    protected abstract boolean isLoaded();

    protected void beforeLoad() {
    }

    protected void onLoadSuccess() {
    }

    protected Future<?> submitTask(Runnable task) {
        return Task.submit(task);
    }

    protected void postUi(Runnable action) {
        App.post(action);
    }

    protected void startServer() {
        Server.get().start();
    }

    protected void cancelHttp(String tag) {
        OkHttp.cancel(tag);
    }

    protected void updateConfigRecord(Config target) {
        if (target != null) target.update();
    }

    protected void notifyConfigNotice(Config target) {
        if (target != null) postUi(() -> Notify.show(target.getNotice()));
    }

    protected void reportLoadError(Config target, Throwable e, Callback callback) {
        if (target == null || isEmptyText(target.getUrl())) postUi(() -> callback.error(""));
        else postUi(() -> callback.error(Notify.getError(R.string.error_config_get, e)));
    }

    protected static boolean isEmptyText(CharSequence s) {
        return s == null || s.length() == 0;
    }

    protected int nextTaskIdLocked() {
        int id = taskId.incrementAndGet();
        if (future != null && !future.isDone()) future.cancel(true);
        return id;
    }

    protected void invalidateTasksLocked() {
        nextTaskIdLocked();
        cancelHttp(getTag());
    }

    protected void submitManagedTaskLocked(Runnable task) {
        future = submitTask(task);
    }

    protected boolean isActiveTask(int id, Config expected) {
        return taskId.get() == id && expected != null && expected.equals(this.config);
    }

    public synchronized void ensureLoaded() {
        try {
            if (isLoaded()) return;
            beforeLoad();
            if (config == null) config = defaultConfig();
            Server.get().start();
            load(config);
            onLoadSuccess();
        } catch (Throwable e) {
            e.printStackTrace();
        }
    }

    protected void postEvent() {
        ConfigEvent.common();
    }

    public boolean needSync(String url) {
        return sync || config == null || TextUtils.isEmpty(config.getUrl()) || url.equals(config.getUrl());
    }

    public Config getConfig() {
        return config == null ? defaultConfig() : config;
    }

    protected void setHeaders(List<Header> headers) {
        OkHttp.responseInterceptor().addAll(headers);
    }

    protected void setProxy(List<Proxy> proxy) {
        OkHttp.selector().addAll(proxy);
    }

    protected void setHosts(List<String> hosts) {
        OkHttp.dns().addAll(hosts);
    }

    public void load(Callback callback) {
        beforeLoad();
        synchronized (stateLock) {
            int id = nextTaskIdLocked();
            Config target = config;
            submitManagedTaskLocked(() -> loadConfig(id, target, callback));
        }
        callback.start();
    }

    protected void loadConfig(int id, Config config, Callback callback) {
        try {
            if (!isActiveTask(id, config)) return;
            startServer();
            cancelHttp(getTag());
            load(id, config);
            synchronized (stateLock) {
                if (!isActiveTask(id, config)) return;
                updateConfigRecord(config);
                onLoadSuccess();
            }
            notifyConfigNotice(config);
            postUi(() -> {
                if (isActiveTask(id, config)) callback.success();
            });
        } catch (Throwable e) {
            e.printStackTrace();
            if (isCanceled(e)) return;
            if (!isActiveTask(id, config)) return;
            reportLoadError(config, e, callback);
        } finally {
            if (isActiveTask(id, config)) postEvent();
        }
    }

    protected boolean isCanceled(Throwable e) {
        if ("Canceled".equals(e.getMessage())) return true;
        if (e instanceof InterruptedException) return true;
        if (e instanceof InterruptedIOException) return true;
        return e.getCause() instanceof InterruptedIOException;
    }

    protected JsonArray fetchArray(JsonObject object, String key) {
        if (!object.has(key)) return new JsonArray();
        JsonElement element = object.get(key);
        if (element.isJsonObject()) return new JsonArray();
        if (element.isJsonPrimitive()) element = fetch(element.getAsString());
        JsonArray result = new JsonArray();
        for (JsonElement item : element.getAsJsonArray()) {
            if (item.isJsonPrimitive()) result.addAll(fetch(item.getAsString()));
            else if (item.isJsonObject()) result.add(item);
        }
        return result;
    }

    private JsonArray fetch(String url) {
        try {
            JsonElement parsed = Json.parse(OkHttp.string(UrlUtil.convert(url)));
            return parsed.isJsonArray() ? parsed.getAsJsonArray() : new JsonArray();
        } catch (Exception e) {
            return new JsonArray();
        }
    }
}
