package com.fongmi.android.tv.api.config;

import android.text.TextUtils;

import androidx.appcompat.app.AlertDialog;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.api.CatSource;
import com.fongmi.android.tv.api.CspWarmup;
import com.fongmi.android.tv.api.Decoder;
import com.fongmi.android.tv.api.TmdbSourceCredentialIngress;
import com.fongmi.android.tv.api.loader.BaseLoader;
import com.fongmi.android.tv.bean.Config;
import com.fongmi.android.tv.bean.Depot;
import com.fongmi.android.tv.bean.GroupRule;
import com.fongmi.android.tv.bean.HlsAdRule;
import com.fongmi.android.tv.bean.Parse;
import com.fongmi.android.tv.bean.Rule;
import com.fongmi.android.tv.bean.Service;
import com.fongmi.android.tv.bean.Site;
import com.fongmi.android.tv.plugin.hiker.HikerSiteStore;
import com.fongmi.android.tv.plugin.idj.IdjPluginStore;
import com.fongmi.android.tv.bean.TmdbConfig;
import com.fongmi.android.tv.bean.Style;
import com.fongmi.android.tv.event.ConfigEvent;
import com.fongmi.android.tv.event.RefreshEvent;
import com.fongmi.android.tv.impl.Callback;
import com.fongmi.android.tv.server.Server;
import com.fongmi.android.tv.setting.CustomCspSetting;
import com.fongmi.android.tv.setting.InterfaceFailoverPolicy;
import com.fongmi.android.tv.setting.InterfaceFailoverState;
import com.fongmi.android.tv.setting.InterfaceOrderStore;
import com.fongmi.android.tv.setting.GroupRuleConfig;
import com.fongmi.android.tv.setting.Setting;
import com.fongmi.android.tv.theme.WebHtvAlertDialogBuilder;
import com.fongmi.android.tv.utils.Notify;
import com.fongmi.android.tv.utils.ResUtil;
import com.fongmi.android.tv.setting.Setting;
import com.fongmi.android.tv.utils.UrlUtil;
import com.fongmi.android.tv.web.ext.WebHomeExtensionRegistry;
import com.github.catvod.bean.Doh;
import com.github.catvod.bean.Header;
import com.github.catvod.bean.Proxy;
import com.github.catvod.crawler.SpiderDebug;
import com.github.catvod.utils.Json;
import com.github.catvod.utils.Path;
import com.github.catvod.utils.Util;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

public class VodConfig extends BaseConfig {

    private static final String TAG = VodConfig.class.getSimpleName();

    private Site home;
    private String wall;
    private Parse parse;
    private List<Doh> doh;
    private List<Rule> rules;
    private List<HlsAdRule> hlsRules;
    private List<Site> sites;
    private List<String> ads;
    private List<String> flags;
    private List<Parse> parses;
    private volatile FailoverRound failoverRound;
    private volatile AlertDialog failoverDialog;
    /** 上一次真正加载成功的接口，失败时用它把站点装回来。 */
    private volatile Config lastGood;
    /** 本进程内加载失败过的接口地址：投屏不再反复尝试切过去，避免每次投屏都闪一下再回滚。 */
    private static final Set<String> failedSources = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private volatile boolean restoring;

    public static VodConfig get() {
        return Loader.INSTANCE;
    }

    public static int getCid() {
        return get().getConfig().getId();
    }

    public static String getUrl() {
        return get().getConfig().getUrl();
    }

    public static String getDesc() {
        return get().getConfig().getDesc();
    }

    public static int getHomeIndex() {
        return get().getSites().indexOf(get().getHome());
    }

    public Service getService() {
        return config == null ? Service.EMPTY : config.getService();
    }

    public static boolean hasParse() {
        return !get().getParses().isEmpty();
    }

    public static void load(Config config, Callback callback) {
        get().startNewLoad(config, callback, "vod-config-load");
    }

    public static void selectConfig(Config config, Callback callback) {
        if (config == null) return;
        get().startNewLoad(config, callback, "vod-config-select");
    }

    public static void cancelFailover() {
        get().stopFailover();
    }

    private void startNewLoad(Config config, Callback callback, String reason) {
        abandonFailover();
        // 新的加载请求会取消上一次还在跑的回滚，闸门跟着复位，否则一次被取消的回滚会永久禁用回滚。
        restoring = false;
        clear(reason).config(config);
        super.load(callback);
    }

    @Override
    public void load(Callback callback) {
        abandonFailover();
        super.load(callback);
    }

    private void loadFailoverAttempt(Config config, Callback callback) {
        clear("vod-config-failover").config(config);
        super.load(callback);
    }

    public VodConfig init() {
        return clear().config(Config.vod());
    }


    public VodConfig config(Config config) {
        if (config != null) SubscriptionTmdbCredentialStore.beginSubscription(config.getId(), config.getUrl(), "vod-config");
        this.config = config;
        return this;
    }

    public VodConfig clear() {
        return clear("vod-config-clear");
    }

    public VodConfig clear(String reason) {
        if (config != null) config.setService(Service.EMPTY);
        ads = null;
        doh = null;
        home = null;
        wall = null;
        parse = null;
        sites = null;
        flags = null;
        rules = null;
        hlsRules = null;
        parses = null;
        WebHomeExtensionRegistry.get().setGlobalSources(null, "");
        BaseLoader.get().clear(reason);
        RuleConfig.get().invalidate();
        HlsRuleConfig.invalidate();
        GroupRuleConfig.setInterfaceRules(List.of());
        return this;
    }

    @Override
    protected String getTag() {
        return TAG;
    }

    @Override
    protected Config defaultConfig() {
        return Config.vod();
    }

    @Override
    protected void postEvent() {
        if (failoverRound != null) return;
        super.postEvent();
        ConfigEvent.vod();
    }

    @Override
    protected void load(Config config) throws Throwable {
        if (config.isEmpty() || Config.isDefaultUrl(config.getUrl())) {
            try {
                initSites(config, "", new JsonObject());
            } catch (Throwable ignored) {}
            return;
        }
        // 猫源填的是 bundle 地址（.js.md5），要先在本机把 Node 服务跑起来，再读它的 /config
        String url;
        String json;
        if (isOriginPrivateLoad() && !CatSource.isBundle(config.getUrl()) && isLocalConfig(config.getUrl())) {
            // 原源 worker 禁主 Server，file:// 不能经 Server 转 HTTP：直接在私有进程内只读原文件。
            java.io.File file;
            try { file = new java.io.File(java.net.URI.create(config.getUrl())); }
            catch (IllegalArgumentException legacy) { file = com.github.catvod.utils.Path.local(config.getUrl()); }
            if (!file.isFile()) throw new java.io.FileNotFoundException(config.getUrl());
            url = file.toURI().toString();
            json = com.github.catvod.utils.Path.read(file);
        } else {
            url = CatSource.isBundle(config.getUrl()) ? CatSource.serve(config.getUrl()) : UrlUtil.convert(config.getUrl());
            json = Decoder.getJson(url, TAG);
        }
        TmdbSourceCredentialIngress.Ingress ingress = TmdbSourceCredentialIngress.extractRootAndStrip(json);
        JsonElement parsed = Json.parse(ingress.getSanitizedJson());
        JsonObject raw = parsed != null && parsed.isJsonObject() ? parsed.getAsJsonObject() : new JsonObject();
        // iDuanJu 插件合集（{name, plugins[]}）不是站源配置，但可以当接口直接加载：
        // 先把清单里的包拉到 tvbox/idj/ 并安装，站点再按普通文件源生成。
        if (com.fongmi.android.tv.plugin.idj.IdjPluginCollection.isCollection(raw)) {
            com.fongmi.android.tv.plugin.idj.IdjPluginCollection.install(url, raw, null);
            initSites(config, "", new JsonObject());
            if (getSites().isEmpty()) throw new Exception("iDuanJu 插件合集没有可用插件");
            return;
        }
        JsonObject object = CatSource.normalize(url, raw);

        checkJson(config, object, Json.safeString(object, "spider"));
        if (!isLoaded()) throw new Exception("VOD sites is empty");
        acceptSubscriptionCredential(ingress.getCandidateKey(), config);
    }

    public void loadOriginConfig(Config origin) throws Throwable {
        if (!com.fongmi.android.tv.playback.origin.OriginSessionBootstrap.isWorker()
                || com.fongmi.android.tv.playback.origin.OriginSessionBootstrap.storage() == null) {
            throw new IllegalStateException("ISOLATION_ERROR: private origin context required");
        }
        setOriginPrivateLoad(true);
        config(origin);
        beforeLoad();
        load(origin);
    }

    private static boolean isLocalConfig(String value) {
        if (TextUtils.isEmpty(value)) return false;
        String trimmed = value.trim();
        if (trimmed.startsWith("file:")) return true;
        return !trimmed.contains("://");
    }

    private static void acceptSubscriptionCredential(String candidateApiKey, Config config) {
        if (candidateApiKey == null || candidateApiKey.isEmpty() || config == null) {
            SpiderDebug.log("tmdb-credential", "config-candidate skip candidate=%s config=%s", candidateApiKey != null && !candidateApiKey.isEmpty(), config != null);
            return;
        }
        boolean userReady = TmdbConfig.objectFrom(Setting.getTmdbConfig()).isReady();
        SubscriptionTmdbCredentialStore.Scope scope = SubscriptionTmdbCredentialStore.currentScope();
        boolean urlMatch = scope.isAvailable() && scope.getConfigUrl().equals(normalizeConfigUrl(config.getUrl()));
        SpiderDebug.log("tmdb-credential", "config-candidate present=true userReady=%s scopeAvailable=%s scopeId=%d configId=%d urlMatch=%s",
                userReady, scope.isAvailable(), scope.getConfigId(), config.getId(), urlMatch);
        if (userReady) {
            SubscriptionTmdbCredentialStore.discardCredential();
            return;
        }
        if (!scope.isAvailable() || scope.getConfigId() != config.getId() || !scope.getConfigUrl().equals(normalizeConfigUrl(config.getUrl()))) return;
        if (TmdbConfig.objectFrom(Setting.getTmdbConfig()).isReady()) {
            SubscriptionTmdbCredentialStore.discardCredential();
            return;
        }
        boolean accepted = SubscriptionTmdbCredentialStore.accept(candidateApiKey, scope.getConfigId(), scope.getConfigUrl(),
                scope.getEpoch(), "subscription-config", config.getUrl());
        SpiderDebug.log("tmdb-credential", "config-candidate accept=%s epoch=%d", accepted, scope.getEpoch());
    }

    private static String normalizeConfigUrl(String value) {
        String normalized = value == null ? "" : value.trim();
        while (normalized.endsWith("/")) normalized = normalized.substring(0, normalized.length() - 1);
        return normalized;
    }

    @Override
    protected boolean isLoaded() {
        return !getSites().isEmpty();
    }

    /** 原源 worker 专用：私有加载模式，禁主 Server／失败切换／主进程副作用。 */
    public static void setOriginPrivateLoad(boolean enabled) {
        BaseConfig.setOriginPrivateLoad(enabled);
    }

    public static boolean isOriginPrivateLoad() {
        return BaseConfig.isOriginPrivateLoad();
    }

    @Override
    protected void beforeLoad() {
        CspWarmup.reset();
    }

    @Override
    protected void onLoadSuccess() {
        if (isOriginPrivateLoad()) return;
        Config loaded = getConfig();
        if (loaded != null && !TextUtils.isEmpty(loaded.getUrl())) {
            lastGood = loaded;
            failedSources.remove(normalizeConfigUrl(loaded.getUrl()));
        }
        CspWarmup.schedule("vod-config-loaded");
        InterfaceAdRuleLearningService.schedule(getConfig().getDesc(), getConfig().getUrl(), getAds(), getRules());
    }

    /**
     * 新接口加载失败时把上一份已成功的接口装回来。
     *
     * <p>{@link #startNewLoad} 是「先 clear 再加载」：clear 立刻把 sites、BaseLoader 清空，
     * 只有新接口加载成功才会重新填充。所以任何一次加载失败都会把界面留在空站点状态
     * （实测：投屏触发重载、21ms 内失败、首页变成"这里什么也没有"，重启才恢复）。
     * 失败后回滚到上一份可用接口，失败提示照常给用户，但本机不再被清空。
     */
    private boolean restoreLastGood(Config failed, Runnable onRestored, Runnable onFailed) {
        Config good = lastGood;
        // restoring 本身就是防重入的闸门：回滚这一次如果也失败，不能再触发下一次回滚，否则会自激。
        if (restoring) return false;
        if (good == null || TextUtils.isEmpty(good.getUrl())) return false;
        restoring = true;
        Config target = good;
        SpiderDebug.log("config", "接口加载失败，回滚上一份可用的接口 url=%s failed=%s",
                target.getUrl(), failed == null ? "" : failed.getUrl());
        App.post(() -> {
            clear("vod-config-restore").config(target);
            load(new Callback() {
                @Override
                public void success() {
                    restoring = false;
                    if (onRestored != null) onRestored.run();
                }

                @Override
                public void error(String msg) {
                    restoring = false;
                    if (onFailed != null) onFailed.run();
                }
            });
        });
        return true;
    }

    private void checkJson(Config config, JsonObject object, String globalSpider) throws Throwable {
        if (object.has("msg")) {
            throw new Exception(object.get("msg").getAsString());
        } else if (object.has("urls")) {
            parseDepot(config, object);
        } else {
            parseConfig(config, object, globalSpider);
        }
    }

    private void parseDepot(Config config, JsonObject object) throws Throwable {
        List<Depot> items = Depot.arrayFrom(object.getAsJsonArray("urls").toString());
        List<Config> configs = new ArrayList<>();
        for (Depot item : items) configs.add(Config.find(item, VOD));
        if (configs.isEmpty()) throw new Exception("Depot urls is empty");
        load(this.config = configs.get(0));
        Config.delete(config.getUrl());
    }

    private void parseConfig(Config config, JsonObject object, String globalSpider) {
        CustomCspSetting.inject(object);
        initList(object);
        initLive(config, object);
        initWall(config, object);
        initSite(config, object, globalSpider);
        initParse(config, object);
        WebHomeExtensionRegistry.get().setGlobalSources(object.get("webHomeExtensions"), config.getUrl());
        config.setLogo(Json.safeString(object, "logo"));
        config.setNotice(Json.safeString(object, "notice"));
        config.setDanmaku(Json.safeString(object, "danmaku"));
        config.setService(Service.objectFrom(object.get("service")));
    }

    /** 这条地址在本进程内加载失败过（成功加载过就会清掉）。 */
    public static boolean failedBefore(String url) {
        return !TextUtils.isEmpty(url) && failedSources.contains(normalizeConfigUrl(url));
    }

    void onConfigFailure(Config config, Callback callback, Throwable error) {
        if (config != null) {
            String key = normalizeConfigUrl(config.getUrl());
            if (!key.isEmpty()) failedSources.add(key);
        }
        FailoverRound current = failoverRound;
        String message = Notify.getError(R.string.error_config_get, error);
        // 原源私有加载绝不接管当前配置的失败切换：加载失败就是 CONFIG_LOAD_FAILED。
        if (isOriginPrivateLoad()) {
            App.post(() -> callback.error(message));
            return;
        }
        if (current != null && callback == current.attemptCallback) {
            current.lastError = message;
            App.post(() -> onAttemptFailure(current));
            return;
        }

        int mode = Setting.getInterfaceFailoverMode();
        if (!InterfaceFailoverPolicy.shouldFailover(mode)) {
            deliverFailure(config, callback, message);
            return;
        }

        String originUrl = config.getUrl();
        List<String> addresses = config.getUrls();
        int limit = InterfaceFailoverPolicy.fallbackLimit(addresses.size());
        List<Config> remaining = new ArrayList<>();
        for (String address : addresses) {
            if (remaining.size() >= limit || TextUtils.equals(address, originUrl)) continue;
            remaining.add(copyWithUrl(config, address));
        }
        if (remaining.isEmpty()) {
            deliverFailure(config, callback, message);
            return;
        }

        FailoverRound round = new FailoverRound(config, config.getDesc(), remaining, callback, message,
                new InterfaceFailoverState(mode, originUrl, urls(remaining)));
        failoverRound = round;
        if (InterfaceFailoverPolicy.isConfirm(mode)) {
            App.post(() -> showConfirmDialog(round));
        } else {
            App.post(this::startNextAttempt);
        }
    }

    private void onAttemptFailure(FailoverRound round) {
        if (failoverRound != round) return;
        int mode = Setting.getInterfaceFailoverMode();
        if (!InterfaceFailoverPolicy.shouldFailover(mode) || !round.state.shouldContinueAfterFailure()) {
            finishFailure(round, round.lastError);
            return;
        }
        startNextAttempt();
    }

    private void startNextAttempt() {
        FailoverRound round = failoverRound;
        if (round == null) return;
        if (!InterfaceFailoverPolicy.shouldFailover(Setting.getInterfaceFailoverMode())) {
            finishFailure(round, round.lastError);
            return;
        }
        String nextUrl = round.state.nextAutomatic();
        if (nextUrl == null) {
            finishFailure(round, round.lastError);
            return;
        }
        Config next = findCandidate(round.candidates, nextUrl);
        if (next == null) {
            finishFailure(round, round.lastError);
            return;
        }
        Notify.show(ResUtil.getString(R.string.interface_failover_next, next.getDesc()));
        round.attemptCallback = new Callback() {
            @Override
            public void success() {
                if (round.attemptCallback != this) return;
                finishSuccess(round);
            }

            @Override
            public void error(String msg) {
                if (round.attemptCallback != this) return;
                round.lastError = msg;
                App.post(() -> {
                    if (round.attemptCallback == this) onAttemptFailure(round);
                });
            }
        };
        loadFailoverAttempt(next, round.attemptCallback);
    }

    private void startSelectedAttempt(FailoverRound round, int index) {
        if (failoverRound != round || index < 0 || index >= round.candidates.size()) return;
        if (!InterfaceFailoverPolicy.shouldFailover(Setting.getInterfaceFailoverMode())) {
            finishFailure(round, round.lastError);
            return;
        }
        Config selected = round.candidates.get(index);
        String selectedUrl = round.state.select(index);
        if (selectedUrl == null) {
            finishFailure(round, round.lastError);
            return;
        }
        Notify.show(ResUtil.getString(R.string.interface_failover_next, selected.getDesc()));
        round.attemptCallback = new Callback() {
            @Override
            public void success() {
                if (round.attemptCallback != this) return;
                finishSuccess(round);
            }

            @Override
            public void error(String msg) {
                if (round.attemptCallback != this) return;
                round.lastError = msg;
                App.post(() -> {
                    if (round.attemptCallback == this) onAttemptFailure(round);
                });
            }
        };
        loadFailoverAttempt(selected, round.attemptCallback);
    }

    private void showConfirmDialog(FailoverRound round) {
        if (failoverRound != round) return;
        android.app.Activity activity = App.activity();
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) {
            finishFailure(round, round.lastError);
            return;
        }
        CharSequence[] labels = new CharSequence[round.candidates.size()];
        for (int i = 0; i < labels.length; i++) labels[i] = round.candidates.get(i).getDesc();
        final int[] selected = {0};
        AlertDialog dialog = new WebHtvAlertDialogBuilder(activity)
                .setTitle(R.string.interface_failover_title)
                .setMessage(ResUtil.getString(R.string.interface_failover_message, round.originDesc))
                .setSingleChoiceItems(labels, 0, (dialog1, which) -> selected[0] = which)
                .setPositiveButton(R.string.interface_failover_switch, (dialog1, which) -> startSelectedAttempt(round, selected[0]))
                .setNegativeButton(R.string.dialog_cancel, (dialog1, which) -> cancelFailover(round))
                .create();
        failoverDialog = dialog;
        dialog.setOnCancelListener(dialog1 -> cancelFailover(round));
        dialog.setOnDismissListener(dialog1 -> {
            if (failoverDialog == dialog) failoverDialog = null;
        });
        dialog.show();
    }

    private void cancelFailover(FailoverRound round) {
        if (failoverRound != round) return;
        cancelRound(round);
        Notify.show(R.string.interface_failover_cancelled);
    }

    private void stopFailover() {
        FailoverRound round = failoverRound;
        if (round == null) return;
        round.state.cancel();
        boolean loading = round.attemptCallback != null;
        if (loading) cancelLoad(true);
        failoverRound = null;
        AlertDialog dialog = failoverDialog;
        failoverDialog = null;
        if (dialog != null) dialog.dismiss();
        round.callback.error(errorMessage(round.lastError));
    }

    private void cancelRound(FailoverRound round) {
        if (failoverRound != round) return;
        round.state.cancel();
        if (round.attemptCallback != null) cancelLoad(true);
        failoverRound = null;
        AlertDialog dialog = failoverDialog;
        failoverDialog = null;
        if (dialog != null) dialog.dismiss();
        round.callback.error(errorMessage(round.lastError));
    }

    private void finishSuccess(FailoverRound round) {
        if (failoverRound != round) return;
        Config loaded = getConfig();
        if (loaded != null && round.origin != null && loaded.getId() == round.origin.getId()) {
            round.origin.url(loaded.getUrl()).update();
            config(round.origin);
        }
        failoverRound = null;
        super.postEvent();
        ConfigEvent.vod();
        round.callback.success();
    }

    private void finishFailure(FailoverRound round, String message) {
        if (failoverRound != round) return;
        failoverRound = null;
        super.postEvent();
        ConfigEvent.vod();
        String text = errorMessage(message);
        round.callback.error(restoreLastGood(round.origin, null, null) ? restored(text) : text);
    }

    /**
     * 失败提示统一出口：能回滚就先装回上一份接口，回滚成功则回调 success。
     *
     * <p>回滚成功意味着本机配置已经回到可用状态，对调用方就是“可以继续用当前接口干活”，
     * 所以给 success 而不是 error——投屏正是靠这一点在切换失败后退回原接口继续播放。
     * 回滚也失败时没有可用接口，才把错误交给调用方。
     */
    private void deliverFailure(Config config, Callback callback, String message) {
        String text = restored(message);
        boolean rolled = restoreLastGood(config,
                () -> App.post(() -> {
                    Notify.show(text);
                    callback.success();
                }),
                () -> App.post(() -> callback.error(message)));
        if (!rolled) App.post(() -> callback.error(message));
    }

    private static String restored(String message) {
        return ResUtil.getString(R.string.error_config_restored, message);
    }

    private String errorMessage(String message) {
        return TextUtils.isEmpty(message) ? Notify.getError(R.string.error_config_get, new Exception("Configuration get failed")) : message;
    }

    private void abandonFailover() {
        if (failoverRound != null) {
            failoverRound.state.cancel();
            cancelLoad(false);
        }
        failoverRound = null;
        AlertDialog dialog = failoverDialog;
        failoverDialog = null;
        if (dialog != null) App.post(dialog::dismiss);
    }

    private List<String> urls(List<Config> configs) {
        List<String> urls = new ArrayList<>();
        for (Config config : configs) urls.add(config.getUrl());
        return urls;
    }

    private Config findCandidate(List<Config> configs, String url) {
        for (Config config : configs) if (TextUtils.equals(config.getUrl(), url)) return config;
        return null;
    }

    private Config copyWithUrl(Config source, String url) {
        Config copy = Config.objectFrom(source.toString());
        copy.setUrl(url);
        return copy;
    }

    private static final class FailoverRound {

        private final String originDesc;
        private final Config origin;
        private final List<Config> candidates;
        private final Callback callback;
        private final InterfaceFailoverState state;
        private String lastError;
        private Callback attemptCallback;

        private FailoverRound(Config origin, String originDesc, List<Config> candidates, Callback callback, String lastError,
                              InterfaceFailoverState state) {
            this.originDesc = originDesc;
            this.origin = origin;
            this.candidates = candidates;
            this.callback = callback;
            this.lastError = lastError;
            this.state = state;
        }
    }

    private void initList(JsonObject object) {
        setHeaders(Header.arrayFrom(fetchArray(object, "headers")));
        setProxy(Proxy.arrayFrom(fetchArray(object, "proxy")));
        setRules(Rule.arrayFrom(fetchArray(object, "rules")));
        setHlsRules(HlsAdRule.arrayFrom(fetchArray(object, "hlsRules")));
        setGroupRules(GroupRule.arrayFrom(fetchArray(object, "groupRules")));
        setDoh(Doh.arrayFrom(fetchArray(object, "doh")));
        setFlags(Json.safeListString(object, "flags"));
        setHosts(Json.safeListString(object, "hosts"));
        setAds(Json.safeListString(object, "ads"));
    }

    private void initLive(Config config, JsonObject object) {
        if (Json.isEmpty(object, "lives")) return;
        Config temp = Config.find(config, LIVE).save();
        boolean sync = LiveConfig.get().needSync(config.getUrl());
        if (sync) LiveConfig.get().config(temp.update()).parse(object);
    }

    private void initWall(Config config, JsonObject object) {
        if (Json.isEmpty(object, "wallpaper")) return;
        this.wall = Json.safeString(object, "wallpaper");
        Config temp = Config.find(wall, config.getName(), WALL).save();
        boolean sync = WallConfig.get().needSync(wall);
        if (sync) WallConfig.get().config(temp.update());
    }

    private void initSite(Config config, JsonObject object, String globalSpider) {
        initSites(config, globalSpider, object);
    }

    private void initSites(Config config, String globalSpider, JsonObject object) {
        String spider = TextUtils.isEmpty(globalSpider) ? xbpqJar() : globalSpider;
        if (TextUtils.isEmpty(spider)) {
            SpiderDebug.log("config-sites", "site init aborted: xbpq jar url unavailable");
        } else {
            BaseLoader.get().parseJar(spider, true);
        }
        List<Site> sites = new ArrayList<>();
        if (Setting.isSourceAllowed(Setting.SOURCE_VOD_URL)) {
            sites.addAll(Json.safeListElement(object, "sites").stream().map(e -> Site.objectFrom(e, spider)).distinct().collect(Collectors.toCollection(ArrayList::new)));
        }
        List<Site> fileSites = loadFileSites(spider);
        SpiderDebug.log("config-sites", "file-sites built=%s jsonAllowed=%s mask=%s", String.valueOf(fileSites.size()), String.valueOf(Setting.isSourceAllowed(Setting.SOURCE_SITES_JSON)), String.valueOf(Setting.getSourceBlockMask()));
        sites.addAll(0, fileSites);
        setSites(sites);
        String _pq = String.valueOf(sites.stream().filter(it -> it.getName().endsWith("| PQ")).count());
        String _js = String.valueOf(sites.stream().filter(it -> it.getName().endsWith("| JS")).count());
        String _py = String.valueOf(sites.stream().filter(it -> it.getName().endsWith("| PY")).count());
        SpiderDebug.log("config-sites", "total=%s pq=%s js=%s py=%s vodUrl=%s jsonDir=%s", String.valueOf(sites.size()), _pq, _js, _py, String.valueOf(Setting.isSourceAllowed(Setting.SOURCE_VOD_URL)), String.valueOf(new File(CLAN_ROOT + "sites-json").isDirectory()));
        Map<String, Site> items = Site.findAll().stream().collect(Collectors.toMap(Site::getKey, Function.identity()));
        getSites().forEach(site -> site.sync(items.get(site.getKey())));
        CustomCspSetting.Result custom = CustomCspSetting.inject(getSites());
        String configHomeKey = config.getHome();
        Site home;
        if (!TextUtils.isEmpty(configHomeKey)) {
            home = getSites().stream().filter(item -> item.getKey().equals(configHomeKey)).findFirst().orElse(null);
        } else {
            home = !custom.home().isEmpty() ? custom.home() : null;
        }
        if (home == null) home = getSites().isEmpty() ? new Site() : getSites().get(0);
        setHome(config, home, false);
    }

    private void initParse(Config config, JsonObject object) {
        setParses(Json.safeListElement(object, "parses").stream().map(Parse::objectFrom).distinct().collect(Collectors.toCollection(ArrayList::new)));
        setParse(config, getParses().isEmpty() ? new Parse() : getParses().stream().filter(item -> item.getName().equals(config.getParse())).findFirst().orElse(getParses().get(0)), false);
    }

    public List<Site> getSites() {
        return sites == null ? Collections.emptyList() : sites;
    }

    private void setSites(List<Site> sites) {
        this.sites = sites;
    }

    public List<Parse> getParses() {
        return parses == null ? Collections.emptyList() : parses;
    }

    private void setParses(List<Parse> parses) {
        if (!parses.isEmpty()) parses.add(0, Parse.god());
        this.parses = parses;
    }

    public List<Doh> getDoh() {
        List<Doh> items = Doh.get(App.get());
        if (doh == null) return items;
        items.removeAll(doh);
        items.addAll(doh);
        return items;
    }

    private void setDoh(List<Doh> doh) {
        this.doh = doh;
    }

    public List<Rule> getRules() {
        return rules == null ? Collections.emptyList() : rules;
    }

    public List<HlsAdRule> getHlsRules() {
        return hlsRules == null ? Collections.emptyList() : hlsRules;
    }

    private void setHlsRules(List<HlsAdRule> rules) {
        this.hlsRules = rules;
        HlsRuleConfig.invalidate();
    }

    private void setGroupRules(List<GroupRule> rules) {
        GroupRuleConfig.setInterfaceRules(rules);
    }

    private void setRules(List<Rule> rules) {
        this.rules = rules;
        RuleConfig.get().invalidate();
    }

    public List<Parse> getParses(int type) {
        return getParses().stream().filter(item -> item.getType() == type).toList();
    }

    public List<Parse> getParses(int type, String flag) {
        List<Parse> items = getParses(type);
        List<Parse> filter = items.stream().filter(item -> item.getExt().getFlag().contains(flag)).toList();
        return filter.isEmpty() ? items : filter;
    }

    public List<String> getFlags() {
        return flags == null ? Collections.emptyList() : flags;
    }

    private void setFlags(List<String> flags) {
        this.flags = flags;
    }

    public List<String> getAds() {
        return ads == null ? Collections.emptyList() : ads;
    }

    private void setAds(List<String> ads) {
        this.ads = ads;
        RuleConfig.get().invalidate();
    }

    public Parse getParse() {
        return parse == null ? new Parse() : parse;
    }

    public void setParse(Parse parse) {
        setParse(getConfig(), parse, true);
    }

    public Site getHome() {
        return home == null ? new Site() : home;
    }

    /**
     * 海阔小程序导入/删除后原地刷新站点列表，不用重启 app。
     *
     * <p>只重算本地目录型站点里的「海阔小程序」这一段：目录扫描本身就是即时读盘，
     * 其它来源（远端配置、json/js/py 目录、idj、pq）原样保留，避免为了一个本地导入重新拉远端配置。
     */
    public static void refreshHikerSites() {
        refreshHikerSites(true);
    }

    /**
     * @param notifyHome 重建完是否通知首页重载。导入流程传 false：导入成功要接着问「是否跳转」，
     *                   回答之前不能重载首页——两件事落在一起时，首页一边重载、提示一边弹出，
     *                   提示会被刷新压在下面，用户只能自己去站点栏选。
     */
    public static void refreshHikerSites(boolean notifyHome) {
        get().refreshLocalSitesInternal(notifyHome);
    }

    /** 建/删网址站后原地刷新站点列表，与海阔小程序同一条路径。 */
    public static void refreshWebSites() {
        get().refreshLocalSitesInternal(true);
    }

    private void refreshLocalSitesInternal(boolean notifyHome) {
        List<Site> current = sites;
        if (current == null) return;
        Site previousHome = home;
        List<Site> merged = new ArrayList<>();
        int hikerCount = 0;
        int webCount = 0;
        try {
            List<Site> web = com.fongmi.android.tv.web.WebSiteStore.sites();
            webCount = web.size();
            merged.addAll(web);
        } catch (Throwable e) {
            SpiderDebug.log("config-sites", "refresh web sites fail: %s", String.valueOf(e.getMessage()));
        }
        if (Setting.isHikerSitesEnabled()) {
            List<Site> hiker = new ArrayList<>();
            try {
                hiker.addAll(HikerSiteStore.sites());
            } catch (Throwable e) {
                SpiderDebug.log("config-sites", "refresh hiker sites fail: %s", String.valueOf(e.getMessage()));
                return;
            }
            hikerCount = hiker.size();
            merged.addAll(hiker);
        }
        for (Site site : current) {
            String api = site == null ? null : site.getApi();
            if (api != null && api.startsWith("hiker://site/")) continue;
            if (site != null && com.fongmi.android.tv.web.WebSiteStore.isWebKey(site.getKey())) continue;
            merged.add(site);
        }
        sites = merged;
        String keptHome = previousHome == null ? null : previousHome.getKey();
        Site resolved = null;
        if (!TextUtils.isEmpty(keptHome)) {
            for (Site site : merged) if (site != null && keptHome.equals(site.getKey())) { resolved = site; break; }
        }
        if (resolved == null && previousHome != null && previousHome.getApi() != null && previousHome.getApi().startsWith("hiker://site/")) {
            resolved = merged.isEmpty() ? new Site() : merged.get(0);
        }
        if (resolved == null) resolved = previousHome;
        setHome(getConfig(), resolved, false);
        SpiderDebug.log("config-sites", "refresh local sites total=%s hiker=%s web=%s", String.valueOf(merged.size()), String.valueOf(hikerCount), String.valueOf(webCount));
        if (!notifyHome) return;
        ConfigEvent.vod();
        RefreshEvent.home();
    }

    public void setHome(Site site) {
        setHome(getConfig(), site, true);
        RefreshEvent.home();
    }

    public String getWall() {
        return TextUtils.isEmpty(wall) ? "" : wall;
    }

    public Parse getParse(String name) {
        return getParses().stream().filter(item -> item.getName().equals(name)).findFirst().orElse(new Parse());
    }

    public Site getSite(String key) {
        Site exact = getSites().stream().filter(item -> item.getKey().equals(key)).findFirst().orElse(null);
        if (exact != null) return exact;
        // Following and history identities intentionally normalize source keys to lowercase. Preserve
        // compatibility with saved routes when a current configuration changes only key case.
        return getSites().stream().filter(item -> item.getKey().equalsIgnoreCase(key)).findFirst().orElse(new Site());
    }

    private void setParse(Config config, Parse parse, boolean save) {
        this.parse = parse;
        this.parse.setSelected(true);
        config.setParse(parse.getName());
        getParses().forEach(item -> item.setSelected(parse));
        if (save) config.save();
    }

    // ==================== 文件站点加载器 ====================

    private static final String CLAN_ROOT = Path.root() + "/tvbox/";
    /** XBPQ.jar 的引用保持原始写法：**不在类初始化时**转换成 http 地址。
     * 早前写成 static final = UrlUtil.convert(...)，求值时机落在"本地服务端口还没绑上"的窗口，
     * 结果被永久固化成 http://127.0.0.1:-1/file/...，parseJar 请求时抛 Invalid URL port: "-1"，
     * json 分支整段异常、PQ 站点整批归零。现在改成每次用之前现算。 */
    private static final String XBPQ_JAR = "./jars/XBPQ.jar";

    /** 本地文件必须经本地 HTTP 服务读取（直读 /storage 会被分区存储权限挡住），
     *  所以转换前先把端口同步等到就绪，绝不允许拼出 : -1 的坏地址。 */
    private static String serveUrl(String url) {
        if (!Server.get().awaitReady(2000)) SpiderDebug.log("config-sites", "url convert without port url=%s", url);
        return UrlUtil.convert(url);
    }

    /** 内置 jar 在 assets 里的位置，以及它落到 tvbox/jars 后的相对地址。 */
    private static final String XBPQ_BUILTIN_ASSET = "jars/XBPQ.jar";
    private static final String XBPQ_BUILTIN_JAR = "./jars/XBPQ-builtin.jar";
    /** 600KB 是正常量级；小到这个数以下的多半是下载截断的半个文件。 */
    private static final long XBPQ_MIN_BYTES = 10 * 1024L;

    /**
     * 「可用」的 jar：存在、有起码的大小、而且开头确实是 zip（jar 就是 zip，512 字节里能见到 PK）。
     *
     * <p>只看 {@code exists()} 不够——上次被截断的半个文件照样存在，parseJar 一加载就整批站点归零。
     */
    private static boolean usableJar(File file) {
        if (file == null || !file.isFile() || file.length() < XBPQ_MIN_BYTES) return false;
        try (java.io.RandomAccessFile raf = new java.io.RandomAccessFile(file, "r")) {
            byte[] head = new byte[512];
            int read = raf.read(head);
            for (int i = 0; i + 1 < read; i++) if (head[i] == 'P' && head[i + 1] == 'K') return true;
        } catch (Throwable e) {
            return false;
        }
        return false;
    }

    /**
     * 内置 jar 兜底：把 assets 里那份复制到 tvbox/jars/XBPQ-builtin.jar。
     *
     * <p>为什么不用 {@code assets://} 直接加载：jar 走了本地 HTTP 服务这条唯一通路（{@link UrlUtil} 只把
     * {@code ./}、{@code file://}、{@code assets://} 换成服务地址，而 DexClassLoader 要的是落地文件），
     * 落在 tvbox/jars 下才和用户自己放的那份走同一条读法。
     *
     * <p>只在内容大小与 assets 一致时复用旧文件，升级内置 jar 后不会被旧副本顶住。
     */
    private static File builtinJar() {
        File dir = new File(CLAN_ROOT + "jars");
        File target = new File(CLAN_ROOT + "jars/XBPQ-builtin.jar");
        File temp = new File(CLAN_ROOT + "jars/XBPQ-builtin.tmp");
        try {
            if (!dir.exists() && !dir.mkdirs()) return null;
            try (java.io.InputStream in = App.get().getAssets().open(XBPQ_BUILTIN_ASSET);
                 java.io.OutputStream out = new java.io.FileOutputStream(temp)) {
                byte[] buffer = new byte[8192];
                int read;
                while ((read = in.read(buffer)) > 0) out.write(buffer, 0, read);
            }
            if (usableJar(target) && target.length() == temp.length()) {
                temp.delete();
                return target;
            }
            if (!temp.renameTo(target)) {
                target.delete();
                if (!temp.renameTo(target)) return null;
            }
            return usableJar(target) ? target : null;
        } catch (Throwable e) {
            SpiderDebug.log("config-sites", "pq builtin jar error type=%s msg=%s", e.getClass().getSimpleName(), String.valueOf(e.getMessage()));
            temp.delete();
            return null;
        }
    }

    /**
     * 网址站取数用的同一份 jar：网址站不是 PQ 文件源，但同样要跑 XBPQ，
     * 兜底链（本地 XBPQ.jar -> 随包内置）只能有一处，所以这里开一个公开入口。
     */
    public static String xbpqJarUrl() {
        return xbpqJar();
    }

    /**
     * 当前这份 XBPQ 的指纹（文件名 + 大小 + 修改时间），给「上次这个网址站没取出数据」这类记忆用：
     * 换了 jar（升级内置那份、或用户自己换了 ./jars/XBPQ.jar）旧结论就不再作数，自动重试一次。
     * 只读文件属性，不 hash，别为了记一条状态去算 500KB 的 md5。
     */
    public static String xbpqJarStamp() {
        File local = new File(CLAN_ROOT + "jars/XBPQ.jar");
        if (usableJar(local)) return stamp(local);
        File builtin = builtinJar();
        if (usableJar(builtin)) return stamp(builtin);
        return "";
    }

    private static String stamp(File file) {
        return file.getName() + "/" + file.length() + "/" + file.lastModified();
    }

    private static String xbpqJar() {
        File local = new File(CLAN_ROOT + "jars/XBPQ.jar");
        if (usableJar(local)) return serveUrl(XBPQ_JAR);
        // 站点目录里没有可用的 XBPQ.jar：用内置那份，别让 PQ 站点整批归零
        File builtin = builtinJar();
        if (usableJar(builtin)) {
            SpiderDebug.log("config-sites", "pq fallback reason=builtin-jar path=%s", builtin.getAbsolutePath());
            return serveUrl(XBPQ_BUILTIN_JAR);
        }
        SpiderDebug.log("config-sites", "pq warn reason=no-local-jar path=%s", local.getAbsolutePath());
        return null;
    }

    private List<Site> loadFileSites(String globalSpider) {
        List<Site> result = new ArrayList<>();
        if (Setting.isSourceAllowed(Setting.SOURCE_SITES_JSON)) {
            try { result.addAll(loadXbpqSites(globalSpider)); } catch (Throwable e) { logFileSites("json", e); }
        }
        if (Setting.isSourceAllowed(Setting.SOURCE_SITES_JS)) {
            try { result.addAll(loadJsSites(globalSpider)); } catch (Throwable e) { logFileSites("js", e); }
        }
        if (Setting.isSourceAllowed(Setting.SOURCE_SITES_PY)) {
            try { result.addAll(loadPySites(globalSpider)); } catch (Throwable e) { logFileSites("py", e); }
        }
        if (Setting.isHikerSitesEnabled()) {
            try { result.addAll(HikerSiteStore.sites()); } catch (Throwable e) { logFileSites("hiker", e); }
        }
        if (Setting.isIdjSitesEnabled()) {
            try { result.addAll(IdjPluginStore.sites(globalSpider)); } catch (Throwable e) { logFileSites("idj", e); }
        }
        if (Setting.isSourceAllowed(Setting.SOURCE_SITES_RAW)) {
            try { result.addAll(loadRawSites(globalSpider)); } catch (Throwable e) { logFileSites("raw", e); }
        }
        // 网址站是用户自己在选站界面建的，数量极少，且不受 sources-json/js/py/raw 开关约束：
        // 关掉那几类是为了屏蔽别人的文件源，不是为了屏蔽自己建的站。
        try {
            result.addAll(com.fongmi.android.tv.web.WebSiteStore.sites());
        } catch (Throwable e) {
            logFileSites("web", e);
        }
        return result;
    }

    /** 文件源分支以前一律静默丢弃异常，PQ 站点整批消失时无从判断；这里把来源与异常原文留痕。 */
    private static void logFileSites(String branch, Throwable e) {
        Throwable cause = e.getCause() == null ? e : e.getCause();
        SpiderDebug.log("config-sites", "file-sites error branch=%s type=%s msg=%s", branch, cause.getClass().getSimpleName(), String.valueOf(cause.getMessage()));
        SpiderDebug.log("config-sites", e);
    }

    private List<Site> loadXbpqSites(String globalSpider) {
        File dir = new File(CLAN_ROOT + "sites-json");
        List<Site> result = new ArrayList<>();
        if (!dir.exists() || !dir.isDirectory()) {
            SpiderDebug.log("config-sites", "pq skip reason=no-dir path=%s", dir.getAbsolutePath());
            return result;
        }
        List<File> files = listSorted(dir);
        if (files.isEmpty()) {
            SpiderDebug.log("config-sites", "pq skip reason=empty-dir path=%s", dir.getAbsolutePath());
            return result;
        }
        // jar 地址由调用方解析好传进来（本地文件走本地服务读，直读受分区存储限制）；
        // 万一为空就现算一次，仍然为空说明本地 jar 缺失，逐个文件照建但运行时会失败，留日志。
        boolean localJar = usableJar(new File(CLAN_ROOT + "jars/XBPQ.jar"));
        boolean builtinJar = usableJar(new File(CLAN_ROOT + "jars/XBPQ-builtin.jar"));
        String jar = !TextUtils.isEmpty(globalSpider) ? globalSpider : xbpqJar();
        if (TextUtils.isEmpty(jar)) {
            // jar 地址都拿不到（本地 jar 缺失且没有全局 spider）：建出来的站点运行时也一定失败，直接留痕退出。
            SpiderDebug.log("config-sites", "pq skip reason=no-jar files=%s dir=%s", String.valueOf(files.size()), dir.getAbsolutePath());
            return result;
        }
        SpiderDebug.log("config-sites", "pq scan files=%s dir=%s localJar=%s builtinJar=%s jar=%s", String.valueOf(files.size()), dir.getAbsolutePath(), String.valueOf(localJar), String.valueOf(builtinJar), jar);
        BaseLoader.get().parseJar(jar, true);
        for (File file : files) {
            try {
                FileMeta meta = parseFileMeta(file.getName());
                if (meta.name.isEmpty()) {
                    SpiderDebug.log("config-sites", "pq skip name-empty file=%s", file.getName());
                    continue;
                }
                Site site = Site.get("XBPQ_" + file.getName() + "_file", meta.name);
                site.setType(3);
                site.setApi("csp_XBPQ");
                site.setExt(serveUrl("clan://sites-json/" + file.getName()));
                site.setJar(jar);
                site.setName(meta.name + " | PQ");
                meta.apply(site);
                result.add(site);
            } catch (Throwable e) {
                // 单个文件坏掉只丢它自己，不能像以前那样让整批 PQ 站点归零；异常原文与堆栈都留痕。
                SpiderDebug.log("config-sites", "pq skip file=%s type=%s msg=%s", file.getName(), e.getClass().getSimpleName(), String.valueOf(e.getMessage()));
                SpiderDebug.log("config-sites", e);
            }
        }
        SpiderDebug.log("config-sites", "pq built=%s", String.valueOf(result.size()));
        if (result.isEmpty()) {
            // 目录里明明有文件却一个都没产出：说明整批走了同一处跳过/异常，这条必须能查到。
            SpiderDebug.log("config-sites", "pq zero files=%s dir=%s", String.valueOf(files.size()), dir.getAbsolutePath());
        }
        return result;
    }

    private List<Site> loadJsSites(String globalSpider) {
        File dir = new File(CLAN_ROOT + "sites-js", "api");
        List<Site> result = new ArrayList<>();
        if (!dir.exists() || !dir.isDirectory()) return result;
        List<File> files = listSorted(dir);
        for (File file : files) {
            FileMeta meta = parseFileMeta(file.getName());
            if (meta.name.isEmpty()) continue;
            Site site = Site.get("JS_" + file.getName() + "_file", meta.name);
            site.setType(3);
            site.setApi(serveUrl("clan://sites-js/api/" + file.getName()));
            site.setJar(globalSpider);
            site.setName(meta.name + " | JS");
            meta.apply(site);
            result.add(site);
        }
        return result;
    }

    private List<Site> loadPySites(String globalSpider) {
        File dir = new File(CLAN_ROOT + "sites-py");
        List<Site> result = new ArrayList<>();
        if (!dir.exists() || !dir.isDirectory()) return result;
        List<File> files = listSorted(dir);
        for (File file : files) {
            FileMeta meta = parseFileMeta(file.getName());
            if (meta.name.isEmpty()) continue;
            Site site = Site.get("PY_" + file.getName() + "_file", meta.name);
            site.setType(3);
            site.setApi(serveUrl("clan://sites-py/" + file.getName()));
            site.setJar(globalSpider);
            site.setName(meta.name + " | PY");
            meta.apply(site);
            result.add(site);
        }
        return result;
    }

    private List<Site> loadRawSites(String globalSpider) {
        File dir = new File(CLAN_ROOT + "sites");
        List<Site> result = new ArrayList<>();
        if (!dir.exists() || !dir.isDirectory()) return result;
        List<File> files = listSorted(dir);
        for (File file : files) {
            FileMeta meta = parseFileMeta(file.getName());
            String content = Path.read(file);
            if (content.isEmpty()) continue;
            try {
                JsonElement element = Json.parse(content);
                if (element.isJsonObject()) {
                    Site site = Site.objectFrom(element, globalSpider);
                    if (site.getName().isEmpty()) site.setName(meta.name);
                    site.setKey("RAW_" + file.getName() + "_file");
                    meta.apply(site);
                    result.add(site);
                }
            } catch (Throwable ignored) {}
        }
        return result;
    }

    private List<File> listSorted(File dir) {
        File[] files = dir.listFiles(f -> f.isFile() && !f.getName().startsWith("."));
        if (files == null) return Collections.emptyList();
        Arrays.sort(files, (a, b) -> {
            FileMeta ma = parseFileMeta(a.getName());
            FileMeta mb = parseFileMeta(b.getName());
            int c = Integer.compare(ma.order, mb.order);
            if (c != 0) return c;
            return ma.name.compareToIgnoreCase(mb.name);
        });
        return Arrays.asList(files);
    }

    private FileMeta parseFileMeta(String fileName) {
        FileMeta meta = new FileMeta();
        if (fileName == null) return meta;
    
        String stem = fileName;
        int lastDot = fileName.lastIndexOf('.');
        if (lastDot > 0) stem = fileName.substring(0, lastDot);
    
        if (stem.matches("^\\d+_.*")) {
            int sep = stem.indexOf('_');
            meta.order = Integer.parseInt(stem.substring(0, sep));
            stem = stem.substring(sep + 1);
        }
    
        int firstDot = stem.indexOf('.');
        if (firstDot > 0) {
            String func = stem.substring(firstDot + 1);
            String upper = func.toUpperCase();
    
            boolean isFunc = upper.startsWith("N") || upper.startsWith("S") || func.contains("-");
    
            if (isFunc) {
                stem = stem.substring(0, firstDot);
    
                if (upper.startsWith("N")) { meta.searchable = 0; meta.quickSearch = 0; }
                else if (upper.startsWith("S")) { meta.hide = 1; }
    
                int dash = func.lastIndexOf('-');
                if (dash >= 0 && dash < func.length() - 1) {
                    String tail = func.substring(dash + 1);
                    if (tail.equalsIgnoreCase("H")) meta.ratio = 1.33f;
                    else if (tail.equalsIgnoreCase("S")) meta.ratio = 1.0f;
                    else { try { meta.ratio = Float.parseFloat(tail); }
                    catch (NumberFormatException ignored) {} }
                }
            }
        }
    
        meta.name = stem.trim();
        return meta;
    }

    private static class FileMeta {
        int order = Integer.MAX_VALUE;
        String name = "";
        Integer searchable;
        Integer quickSearch;
        Integer hide;
        float ratio = 0;

        void apply(Site site) {
            if (searchable != null) {
                site.setSearchable(searchable);
                if (searchable == 0) site.setChangeable(2);
            }
            if (quickSearch != null) site.setQuickSearch(quickSearch);
            if (hide != null) site.setHide(hide);
            if (ratio > 0) site.setStyle(new Style("rect", ratio));
        }
    }

    private void setHome(Config config, Site site, boolean save) {
        home = site;
        home.setSelected(true);
        config.setHome(home.getKey());
        if (save) config.save();
        getSites().forEach(item -> item.setSelected(home));
    }

    private static class Loader {
        static volatile VodConfig INSTANCE = new VodConfig();
    }
}
