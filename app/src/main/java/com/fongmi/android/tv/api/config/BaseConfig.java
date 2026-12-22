package com.fongmi.android.tv.api.config;

import android.text.TextUtils;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.Constant;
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
import java.net.SocketTimeoutException;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import okhttp3.Response;

abstract class BaseConfig {

    public static final int VOD = 0;
    public static final int LIVE = 1;
    public static final int WALL = 2;

    protected final Object stateLock = new Object();
    private final Object recordWriteLock = new Object();
    private final AtomicInteger taskId = new AtomicInteger(0);

    protected boolean sync;
    protected volatile Config config;
    private Config activeTaskConfig;
    private CountDownLatch firstResult;
    private String activeHttpTag;
    private volatile Future<?> future;

    protected static final class StaleConfigTaskException extends RuntimeException {
    }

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
        // Media browse/search runs on Task.executor() and may join this load.
        return Task.submitLarge(task);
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

    protected String taskHttpTag(int id) {
        return id > 0 ? getTag() + ":" + id : getTag();
    }

    protected void updateConfigRecord(Config target) {
        if (target != null) target.update();
    }

    // Separate from stateLock: Room/SharedPreferences writes can finish after cancellation.
    protected final boolean publishConfigRecord(int id, Config target) {
        synchronized (recordWriteLock) {
            if (!isActiveTask(id, target)) return false;
            updateConfigRecord(target);
            return isActiveTask(id, target);
        }
    }

    protected void notifyConfigNotice(Config target) {
        if (target != null) Notify.show(target.getNotice());
    }

    protected void reportLoadError(Config target, Throwable e, Callback callback) {
        if (target == null || isEmptyText(target.getUrl())) callback.error("");
        else callback.error(Notify.getError(R.string.error_config_get, e));
    }

    protected static boolean isEmptyText(CharSequence s) {
        return s == null || s.length() == 0;
    }

    protected int nextTaskIdLocked() {
        int id = taskId.incrementAndGet();
        if (firstResult != null) {
            firstResult.countDown();
            firstResult = null;
        }
        if (future != null && !future.isDone()) future.cancel(true);
        if (activeHttpTag != null) {
            cancelHttp(activeHttpTag);
            activeHttpTag = null;
        }
        return id;
    }

    protected int beginTaskLocked(Config initial) {
        int id = nextTaskIdLocked();
        activeTaskConfig = initial;
        activeHttpTag = taskHttpTag(id);
        return id;
    }

    protected void invalidateTasksLocked() {
        nextTaskIdLocked();
        activeTaskConfig = null;
        cancelHttp(getTag());
    }

    protected void submitManagedTaskLocked(Runnable task) {
        CountDownLatch ready = new CountDownLatch(1);
        firstResult = ready;
        future = submitTask(() -> {
            try {
                task.run();
            } finally {
                ready.countDown();
            }
        });
    }

    protected final void signalFirstResult(int id) {
        synchronized (stateLock) {
            if (id == taskId.get() && firstResult != null) firstResult.countDown();
        }
    }

    protected Config getActiveTaskConfig(int id) {
        synchronized (stateLock) {
            if (taskId.get() == id && activeTaskConfig != null && activeTaskConfig.equals(this.config)) {
                return activeTaskConfig;
            }
            return null;
        }
    }

    protected boolean isActiveTask(int id) {
        return getActiveTaskConfig(id) != null;
    }

    protected boolean isActiveTask(int id, Config expected) {
        synchronized (stateLock) {
            return taskId.get() == id && expected != null && expected.equals(this.config) && expected.equals(this.activeTaskConfig);
        }
    }

    protected void handoffTaskConfigLocked(int id, Config expectedCurrent, Config nextConfig) {
        synchronized (stateLock) {
            if (taskId.get() != id || expectedCurrent == null || !expectedCurrent.equals(this.config) || !expectedCurrent.equals(this.activeTaskConfig)) {
                throw new StaleConfigTaskException();
            }
            this.config = nextConfig;
            this.activeTaskConfig = nextConfig;
        }
    }

    protected void restoreTaskConfigIfCurrentLocked(int id, Config expectedCurrent, Config restoreTo) {
        synchronized (stateLock) {
            if (taskId.get() == id && expectedCurrent != null && expectedCurrent.equals(this.config) && expectedCurrent.equals(this.activeTaskConfig)) {
                this.config = restoreTo;
                this.activeTaskConfig = restoreTo;
            }
        }
    }

    public synchronized void ensureLoaded() {
        try {
            Config target;
            int id;
            CountDownLatch pending;
            synchronized (stateLock) {
                if (isLoaded()) return;
                if (this.config == null) this.config = defaultConfig();
                target = this.config;
                boolean joining = firstResult != null && firstResult.getCount() > 0
                        && target != null && target.equals(activeTaskConfig)
                        && Objects.equals(target.getUrl(), activeTaskConfig.getUrl());
                pending = joining ? firstResult : null;
                id = pending == null ? beginTaskLocked(target) : 0;
            }
            if (pending != null) {
                // Keep the original callback owner; never wait for a cached load's network refresh.
                pending.await(Constant.TIMEOUT_SEARCH, TimeUnit.MILLISECONDS);
                return;
            }
            beforeLoad();
            startServer();
            load(id, target);
            if (isActiveTask(id)) onLoadSuccess();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Throwable e) {
            if (!isCanceled(e)) e.printStackTrace();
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
            if (this.config == null) this.config = defaultConfig();
            Config target = this.config;
            int id = beginTaskLocked(target);
            submitManagedTaskLocked(() -> loadConfig(id, target, callback));
        }
        callback.start();
    }

    protected void loadConfig(int id, Config config, Callback callback) {
        try {
            if (!isActiveTask(id, config)) return;
            startServer();
            if (!isActiveTask(id, config)) return;
            load(id, config);
            Config effective = getActiveTaskConfig(id);
            if (effective == null || !publishConfigRecord(id, effective)) return;
            onLoadSuccess();
            final Config noticeTarget = effective;
            postUi(() -> {
                if (isActiveTask(id)) notifyConfigNotice(noticeTarget);
            });
            postUi(() -> {
                if (isActiveTask(id)) callback.success();
            });
        } catch (Throwable e) {
            if (isCanceled(e)) return;
            e.printStackTrace();
            Config effective = getActiveTaskConfig(id);
            if (effective == null) return;
            final Config errorTarget = effective;
            postUi(() -> {
                if (isActiveTask(id)) reportLoadError(errorTarget, e, callback);
            });
        } finally {
            if (isActiveTask(id)) postEvent();
        }
    }

    protected boolean isCanceled(Throwable e) {
        if (e instanceof StaleConfigTaskException) return true;
        if ("Canceled".equals(e.getMessage())) return true;
        if (e instanceof InterruptedException) return true;
        if (e instanceof SocketTimeoutException || e.getCause() instanceof SocketTimeoutException) return false;
        if (e instanceof InterruptedIOException) return true;
        return e.getCause() instanceof InterruptedIOException;
    }

    protected JsonArray fetchArray(JsonObject object, String key) {
        return fetchArray(object, key, getTag());
    }

    protected JsonArray fetchArray(JsonObject object, String key, String httpTag) {
        if (!object.has(key)) return new JsonArray();
        JsonElement element = object.get(key);
        if (element.isJsonObject()) return new JsonArray();
        if (element.isJsonPrimitive()) element = fetch(element.getAsString(), httpTag);
        if (!element.isJsonArray()) return new JsonArray();
        JsonArray result = new JsonArray();
        for (JsonElement item : element.getAsJsonArray()) {
            if (item.isJsonPrimitive()) result.addAll(fetch(item.getAsString(), httpTag));
            else if (item.isJsonObject()) result.add(item);
        }
        return result;
    }

    private JsonArray fetch(String url, String httpTag) {
        String converted = UrlUtil.convert(url);
        if (!converted.startsWith("http")) return new JsonArray();
        try (Response res = OkHttp.newCall(converted, httpTag).execute()) {
            if (res.body() == null) return new JsonArray();
            JsonElement parsed = Json.parse(res.body().string());
            return parsed.isJsonArray() ? parsed.getAsJsonArray() : new JsonArray();
        } catch (Exception e) {
            return new JsonArray();
        }
    }
}
