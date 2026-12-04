package com.fongmi.android.tv.api.config;

import android.text.TextUtils;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.api.loader.BaseLoader;
import com.fongmi.android.tv.bean.Config;
import com.fongmi.android.tv.event.ConfigEvent;
import com.fongmi.android.tv.impl.Callback;
import com.fongmi.android.tv.server.Server;
import com.fongmi.android.tv.utils.AppExitGuard;
import com.fongmi.android.tv.utils.Notify;
import com.fongmi.android.tv.utils.Task;
import com.fongmi.android.tv.utils.UrlUtil;
import com.github.catvod.bean.Header;
import com.github.catvod.bean.Proxy;
import com.github.catvod.crawler.SpiderDebug;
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

    private final AtomicInteger taskId = new AtomicInteger(0);

    protected boolean sync;
    protected volatile Config config;
    private volatile Future<?> future;

    protected abstract String getTag();

    protected abstract Config defaultConfig();

    protected abstract void load(Config config) throws Throwable;

    protected abstract boolean isLoaded();

    protected void beforeLoad() {
    }

    protected void onLoadSuccess() {
    }

    private static volatile boolean originPrivateLoad;

    /** 仅原源 worker：禁主 Server、禁失败切换、禁主进程事件。 */
    public static void setOriginPrivateLoad(boolean enabled) {
        originPrivateLoad = enabled;
    }

    public static boolean isOriginPrivateLoad() {
        return originPrivateLoad;
    }

    public void ensureLoaded() {
        try {
            if (isLoaded()) return;
            BaseLoader.get().awaitClear();
            synchronized (this) {
                if (isLoaded()) return;
                beforeLoad();
                if (config == null) config = defaultConfig();
                // 配置必须在本地服务端口定下来之后再加载：端口还是 -1 时，convert 出来的
                // http://127.0.0.1:-1/... 会让 PQ 的 jar/ext 整批加载失败。这里同步等到就绪。
                if (!originPrivateLoad && !Server.get().awaitReady(2000) && AppExitGuard.pending()) {
                    SpiderDebug.log("server", "config load deferred: server not ready guard=true");
                    return;
                }
                load(config);
                onLoadSuccess();
            }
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
        Config loadingConfig = getConfig();
        int id = taskId.incrementAndGet();
        if (future != null && !future.isDone()) future.cancel(true);
        future = Task.submit(() -> loadConfig(id, loadingConfig, callback));
        callback.start();
    }

    protected void cancelLoad(boolean interrupt) {
        taskId.incrementAndGet();
        if (interrupt) {
            if (future != null && !future.isDone()) future.cancel(true);
            OkHttp.cancel(getTag());
        }
    }

    protected void loadConfig(int id, Config config, Callback callback) {
        try {
            BaseLoader.get().awaitClear();
            if (!originPrivateLoad && !Server.get().awaitReady(2000) && AppExitGuard.pending()) {
                // 用户已退出后由服务拉起的进程：不起服务、不加载配置，界面起来时会重新触发。
                SpiderDebug.log("server", "config load deferred: server not ready guard=true");
                return;
            }
            OkHttp.cancel(getTag());
            load(config);
            if (taskId.get() != id) return;
            if (config.equals(this.config)) config.update();
            onLoadSuccess();
            if (!originPrivateLoad) App.post(() -> Notify.show(config.getNotice()));
            App.post(callback::success);
        } catch (Throwable e) {
            e.printStackTrace();
            if (isCanceled(e)) return;
            if (taskId.get() != id) return;
            // 失败原因过去只有 printStackTrace，调试日志里是空白，只能靠"少了哪些步骤"倒推。
            // 这里直接把接口地址和异常打进日志，下一轮排查不用再猜。
            SpiderDebug.log(getTag(), "config load failed url=%s error=%s", config.getUrl(), e.toString());
            // 没有配置地址不是"加载失败"：没有地址可请求，也没有失败原因，重试永远不会成功。
            // 改动前这里发 error("")，错误态便渲染成「内容源加载失败 + 重试」——重置应用、
            // 重装或恢复出厂后首次启动就是这个状态，用户被一个不存在的故障卡住。宿主应把
            // noConfig 渲染成空态并给出「添加接口」这种可执行的主动作。
            if (TextUtils.isEmpty(config.getUrl())) App.post(callback::noConfig);
            else if (this instanceof VodConfig) ((VodConfig) this).onConfigFailure(config, callback, e);
            else App.post(() -> callback.error(Notify.getError(R.string.error_config_get, e)));
        } finally {
            if (taskId.get() == id && !originPrivateLoad) postEvent();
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
