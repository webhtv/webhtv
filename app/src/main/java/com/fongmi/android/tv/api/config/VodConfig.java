package com.fongmi.android.tv.api.config;

import android.text.TextUtils;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.api.CspWarmup;
import com.fongmi.android.tv.api.Decoder;
import com.fongmi.android.tv.api.loader.BaseLoader;
import com.fongmi.android.tv.bean.Config;
import com.fongmi.android.tv.bean.Depot;
import com.fongmi.android.tv.bean.Parse;
import com.fongmi.android.tv.bean.Rule;
import com.fongmi.android.tv.bean.Site;
import com.fongmi.android.tv.event.ConfigEvent;
import com.fongmi.android.tv.event.RefreshEvent;
import com.fongmi.android.tv.impl.Callback;
import com.fongmi.android.tv.setting.CustomCspSetting;
import com.fongmi.android.tv.utils.Download;
import com.fongmi.android.tv.utils.Task;
import com.fongmi.android.tv.utils.UrlUtil;
import com.fongmi.android.tv.web.ext.WebHomeExtensionRegistry;
import com.github.catvod.bean.Doh;
import com.github.catvod.bean.Header;
import com.github.catvod.bean.Proxy;
import com.github.catvod.utils.Json;
import com.github.catvod.utils.Path;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.Strictness;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.stream.Collectors;

public class VodConfig extends BaseConfig {

    private static final String TAG = VodConfig.class.getSimpleName();
    private static final AtomicLong CACHE_TMP_SEQ = new AtomicLong();
    private static final ThreadLocal<BooleanSupplier> CACHE_COMMIT_GUARD = new ThreadLocal<>();

    private final Object cacheWriteLock = new Object();
    private final ConcurrentHashMap<String, Integer> cacheMaxPublishedTaskId = new ConcurrentHashMap<>();
    private final ThreadLocal<String> currentHttpTag = new ThreadLocal<>();

    private Site home;
    private String wall;
    private Parse parse;
    private List<Doh> doh;
    private List<Rule> rules;
    private List<Site> sites;
    private List<String> ads;
    private List<String> flags;
    private List<Parse> parses;

    private static final class PreparedVodConfig {
        final JsonObject injectedObject;
        final List<Header> headers;
        final List<Proxy> proxy;
        final List<Rule> rules;
        final List<Doh> doh;
        final List<String> flags;
        final List<String> hosts;
        final List<String> ads;
        final List<Site> sites;
        final Site home;
        final List<Parse> parses;
        final Parse parse;
        final String spider;
        final String wall;
        final String logo;
        final String notice;
        final String danmaku;
        final boolean hasLives;
        final Config liveConfig;
        final boolean hasWall;
        final Config wallConfig;
        int preparedJarEpoch;

        PreparedVodConfig(JsonObject injectedObject, List<Header> headers, List<Proxy> proxy, List<Rule> rules, List<Doh> doh, List<String> flags, List<String> hosts, List<String> ads, List<Site> sites, Site home, List<Parse> parses, Parse parse, String spider, String wall, String logo, String notice, String danmaku, boolean hasLives, Config liveConfig, boolean hasWall, Config wallConfig) {
            this.injectedObject = injectedObject;
            this.headers = headers;
            this.proxy = proxy;
            this.rules = rules;
            this.doh = doh;
            this.flags = flags;
            this.hosts = hosts;
            this.ads = ads;
            this.sites = sites;
            this.home = home;
            this.parses = parses;
            this.parse = parse;
            this.spider = spider;
            this.wall = wall;
            this.logo = logo;
            this.notice = notice;
            this.danmaku = danmaku;
            this.hasLives = hasLives;
            this.liveConfig = liveConfig;
            this.hasWall = hasWall;
            this.wallConfig = wallConfig;
        }
    }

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

    public static boolean hasParse() {
        return !get().getParses().isEmpty();
    }

    public static void load(Config config, Callback callback) {
        get().clear().config(config).load(callback);
    }

    public VodConfig init() {
        return config(Config.vod());
    }

    public VodConfig config(Config config) {
        synchronized (stateLock) {
            this.config = config;
        }
        return this;
    }

    public VodConfig clear() {
        synchronized (stateLock) {
            invalidateTasksLocked();
            ads = null;
            doh = null;
            home = null;
            wall = null;
            parse = null;
            sites = null;
            flags = null;
            rules = null;
            parses = null;
        }
        clearExternalResources();
        return this;
    }

    protected void clearExternalResources() {
        WebHomeExtensionRegistry.get().setGlobalSources(null, "");
        BaseLoader.get().clear();
        RuleConfig.get().invalidate();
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
        super.postEvent();
        ConfigEvent.vod();
    }

    @Override
    protected void load(int id, Config config) throws Throwable {
        loadWithGeneration(id, config, true);
    }

    @Override
    protected void load(Config config) throws Throwable {
        loadWithGeneration(0, config, false);
    }

    private void loadWithGeneration(int id, Config config, boolean enforceGeneration) throws Throwable {
        String httpTag = taskHttpTag(id);
        File cacheFile = configCacheFile(config.getUrl());
        try {
            String json = fetchRemoteJsonWithTag(config, httpTag);
            if (enforceGeneration && !isActiveTask(id, config)) return;
            JsonObject object = parseAndValidateVodObject(json);
            if (object.has("urls")) {
                parseDepot(id, config, object, enforceGeneration);
                return;
            }
            Object staged = stageValidatedConfig(id, config, object, enforceGeneration, httpTag);
            boolean committed = false;
            synchronized (stateLock) {
                if (enforceGeneration && !isActiveTask(id, config)) return;
                commitValidatedConfigLocked(config, object, staged);
                committed = true;
            }
            if (committed) {
                finishCommittedConfig(id, config, object, staged, enforceGeneration);
                publishCacheIfActive(id, config, enforceGeneration, cacheFile, json);
            }
        } catch (Throwable e) {
            if (isCanceled(e)) throw e;
            if (cacheFile != null && cacheFile.isFile() && cacheFile.length() > 0) {
                if (enforceGeneration && !isActiveTask(id, config)) return;
                try {
                    String cached = readUtf8(cacheFile);
                    JsonObject cachedObj = parseAndValidateVodObject(cached);
                    if (!cachedObj.has("urls")) {
                        Object staged = stageValidatedConfig(id, config, cachedObj, enforceGeneration, httpTag);
                        boolean committed = false;
                        synchronized (stateLock) {
                            if (enforceGeneration && !isActiveTask(id, config)) return;
                            commitValidatedConfigLocked(config, cachedObj, staged);
                            committed = true;
                        }
                        if (committed) {
                            finishCommittedConfig(id, config, cachedObj, staged, enforceGeneration);
                        }
                        return;
                    }
                } catch (Throwable ignored) {
                }
            }
            throw e;
        }
    }

    public void startupLoad(Callback callback) {
        if (isLoaded()) {
            postUi(callback::success);
            return;
        }
        Config target;
        synchronized (stateLock) {
            if (this.config == null) this.config = defaultConfig();
            target = this.config;
        }
        if (target == null || isEmptyText(target.getUrl())) {
            load(callback);
            return;
        }
        File cacheFile = configCacheFile(target.getUrl());
        if (cacheFile == null || !cacheFile.isFile() || cacheFile.length() <= 0) {
            load(callback);
            return;
        }
        beforeLoad();
        synchronized (stateLock) {
            if (this.config == null) this.config = target;
            int id = beginTaskLocked(target);
            submitManagedTaskLocked(() -> runStartupLoad(id, target, cacheFile, callback));
        }
        callback.start();
    }

    private void runStartupLoad(int id, Config target, File cacheFile, Callback callback) {
        if (!isActiveTask(id, target)) return;
        String httpTag = taskHttpTag(id);
        startServer();
        String cached;
        JsonObject cachedObj;
        try {
            cached = readUtf8(cacheFile);
            cachedObj = parseAndValidateVodObject(cached);
            if (cachedObj.has("urls")) throw new IllegalArgumentException("Depot json is not cacheable");
        } catch (Throwable ignored) {
            if (isActiveTask(id, target)) loadConfig(id, target, callback);
            return;
        }
        boolean appliedCache = false;
        Object cachedStaged = null;
        try {
            cachedStaged = stageValidatedConfig(id, target, cachedObj, true, httpTag);
            synchronized (stateLock) {
                if (!isActiveTask(id, target)) return;
                commitValidatedConfigLocked(target, cachedObj, cachedStaged);
                appliedCache = true;
            }
        } catch (Throwable ignored) {
        }
        if (!appliedCache) {
            if (isActiveTask(id, target)) loadConfig(id, target, callback);
            return;
        }
        finishCommittedConfig(id, target, cachedObj, cachedStaged, true);
        if (!isActiveTask(id, target)) return;
        updateConfigRecord(target);
        if (!isActiveTask(id, target)) return;
        onLoadSuccess();
        postUi(() -> {
            if (isActiveTask(id)) callback.success();
        });
        if (isActiveTask(id)) postEvent();

        try {
            if (!isActiveTask(id, target)) return;
            String fresh = fetchRemoteJsonWithTag(target, httpTag);
            if (!isActiveTask(id, target)) return;
            if (!isEmptyText(fresh) && !md5String(fresh).equals(md5String(cached))) {
                JsonObject freshObj = parseAndValidateVodObject(fresh);
                if (freshObj.has("urls")) {
                    parseDepot(id, target, freshObj, true);
                    Config effective = getActiveTaskConfig(id);
                    if (effective != null) {
                        updateConfigRecord(effective);
                        if (isActiveTask(id)) {
                            onLoadSuccess();
                            postEvent();
                        }
                    }
                    return;
                }
                Object freshStaged = stageValidatedConfig(id, target, freshObj, true, httpTag);
                boolean refreshed = false;
                synchronized (stateLock) {
                    if (!isActiveTask(id, target)) return;
                    commitValidatedConfigLocked(target, freshObj, freshStaged);
                    refreshed = true;
                }
                if (refreshed) {
                    finishCommittedConfig(id, target, freshObj, freshStaged, true);
                    if (isActiveTask(id, target)) {
                        publishCacheIfActive(id, target, true, cacheFile, fresh);
                        if (isActiveTask(id, target)) {
                            updateConfigRecord(target);
                            if (isActiveTask(id)) {
                                onLoadSuccess();
                                postEvent();
                            }
                        }
                    }
                }
            }
        } catch (Throwable ignored) {
        }
    }

    protected File configCacheDir() {
        return Path.files("config_cache");
    }

    private String fetchRemoteJsonWithTag(Config config, String httpTag) throws Throwable {
        currentHttpTag.set(httpTag);
        try {
            return fetchRemoteJson(config);
        } finally {
            currentHttpTag.remove();
        }
    }

    protected String fetchRemoteJson(Config config) throws Throwable {
        String tag = currentHttpTag.get();
        return Decoder.getJson(UrlUtil.convert(config.getUrl()), tag != null ? tag : TAG);
    }

    /**
     * Stages network sub-fetches, Room DB lookups, and JSON parsing outside {@code stateLock}
     * so main-thread {@code clear()}/{@code config()}/{@code load()} calls never block on I/O.
     */
    protected Object stageValidatedConfig(int id, Config config, JsonObject object, boolean enforceGeneration, String httpTag) throws Throwable {
        JsonObject working = object.deepCopy();
        CustomCspSetting.inject(working);
        if (enforceGeneration && !isActiveTask(id, config)) throw new StaleConfigTaskException();
        List<Header> stagedHeaders = Header.arrayFrom(fetchArray(working, "headers", httpTag));
        if (enforceGeneration && !isActiveTask(id, config)) throw new StaleConfigTaskException();
        List<Proxy> stagedProxy = Proxy.arrayFrom(fetchArray(working, "proxy", httpTag));
        if (enforceGeneration && !isActiveTask(id, config)) throw new StaleConfigTaskException();
        List<Rule> stagedRules = Rule.arrayFrom(fetchArray(working, "rules", httpTag));
        if (enforceGeneration && !isActiveTask(id, config)) throw new StaleConfigTaskException();
        List<Doh> stagedDoh = Doh.arrayFrom(fetchArray(working, "doh", httpTag));
        if (enforceGeneration && !isActiveTask(id, config)) throw new StaleConfigTaskException();
        List<String> stagedFlags = Json.safeListString(working, "flags");
        List<String> stagedHosts = Json.safeListString(working, "hosts");
        List<String> stagedAds = Json.safeListString(working, "ads");
        String spider = Json.safeString(working, "spider");
        List<Site> stagedSites = Json.safeListElement(working, "sites").stream()
                .map(e -> Site.objectFrom(e, spider))
                .distinct()
                .collect(Collectors.toCollection(ArrayList::new));
        Map<String, Site> dbSites = Site.findAll().stream().collect(Collectors.toMap(Site::getKey, Function.identity()));
        stagedSites.forEach(site -> site.sync(dbSites.get(site.getKey())));
        CustomCspSetting.Result custom = CustomCspSetting.inject(stagedSites);
        Site stagedHome = !custom.home().isEmpty()
                ? custom.home()
                : stagedSites.stream()
                .filter(item -> item.getKey().equals(config.getHome()))
                .findFirst()
                .orElse(stagedSites.isEmpty() ? new Site() : stagedSites.get(0));
        List<Parse> stagedParses = Json.safeListElement(working, "parses").stream()
                .map(Parse::objectFrom)
                .distinct()
                .collect(Collectors.toCollection(ArrayList::new));
        if (!stagedParses.isEmpty()) stagedParses.add(0, Parse.god());
        Parse stagedParse = stagedParses.isEmpty()
                ? new Parse()
                : stagedParses.stream()
                .filter(item -> item.getName().equals(config.getParse()))
                .findFirst()
                .orElse(stagedParses.get(0));
        boolean hasLives = !Json.isEmpty(working, "lives");
        Config liveCfg = hasLives ? Config.find(config, LIVE).save() : null;
        boolean hasWall = !Json.isEmpty(working, "wallpaper");
        String stagedWall = hasWall ? Json.safeString(working, "wallpaper") : null;
        Config wallCfg = hasWall ? Config.find(stagedWall, config.getName(), WALL).save() : null;
        if (enforceGeneration && !isActiveTask(id, config)) throw new StaleConfigTaskException();
        return new PreparedVodConfig(
                working,
                stagedHeaders,
                stagedProxy,
                stagedRules,
                stagedDoh,
                stagedFlags,
                stagedHosts,
                stagedAds,
                stagedSites,
                stagedHome,
                stagedParses,
                stagedParse,
                spider,
                stagedWall,
                Json.safeString(working, "logo"),
                Json.safeString(working, "notice"),
                Json.safeString(working, "danmaku"),
                hasLives,
                liveCfg,
                hasWall,
                wallCfg
        );
    }

    protected void commitValidatedConfigLocked(Config config, JsonObject object, Object staged) throws Throwable {
        if (!(staged instanceof PreparedVodConfig p)) {
            applyValidatedConfigLocked(config, object);
            return;
        }
        setHeaders(p.headers);
        setProxy(p.proxy);
        setRules(p.rules);
        setDoh(p.doh);
        setFlags(p.flags);
        setHosts(p.hosts);
        setAds(p.ads);
        if (p.hasWall) this.wall = p.wall;
        this.sites = p.sites;
        setHome(config, p.home, false);
        this.parses = p.parses;
        setParse(config, p.parse, false);
        config.setLogo(p.logo);
        config.setNotice(p.notice);
        config.setDanmaku(p.danmaku);
        p.preparedJarEpoch = !TextUtils.isEmpty(p.spider)
                ? BaseLoader.get().prepareRecentJar(p.spider)
                : BaseLoader.get().prepareRecentJar("");
    }

    protected void finishCommittedConfig(int id, Config config, JsonObject object, Object staged, boolean enforceGeneration) {
        if (!(staged instanceof PreparedVodConfig p)) return;
        if (enforceGeneration && !isActiveTask(id, config)) return;
        if (p.hasLives && p.liveConfig != null && LiveConfig.get().needSync(config.getUrl())) {
            LiveConfig.get().config(p.liveConfig.update()).parse(p.injectedObject);
        }
        if (enforceGeneration && !isActiveTask(id, config)) return;
        if (p.hasWall && p.wallConfig != null && WallConfig.get().needSync(p.wall)) {
            WallConfig.get().config(p.wallConfig.update());
        }
        if (enforceGeneration && !isActiveTask(id, config)) return;
        WebHomeExtensionRegistry.get().setGlobalSources(p.injectedObject.get("webHomeExtensions"), config.getUrl());
        if (!TextUtils.isEmpty(p.spider)) {
            prewarmJarAsync(p.preparedJarEpoch, p.spider);
        }
    }

    protected void applyValidatedConfigLocked(Config config, JsonObject object) throws Throwable {
        checkJson(config, object);
    }

    protected void onBeforeCacheLockAcquire(int id, Config config) {
    }

    protected void writeCache(File file, String json) throws IOException {
        writeConfigCacheAtomically(file, json);
    }

    File configCacheFile(String url) {
        if (isEmptyText(url)) return null;
        String key = md5String(url);
        if (isEmptyText(key)) return null;
        return new File(configCacheDir(), "vod_" + key + ".json");
    }

    private void publishCacheIfActive(int id, Config expectedConfig, boolean enforceGeneration, File file, String json) {
        if (file == null || isEmptyText(json)) return;
        if (enforceGeneration && !isActiveTask(id, expectedConfig)) return;
        onBeforeCacheLockAcquire(id, expectedConfig);
        synchronized (cacheWriteLock) {
            if (enforceGeneration && !isActiveTask(id, expectedConfig)) return;
            String cacheKey = file.getAbsolutePath();
            Integer maxPublished = cacheMaxPublishedTaskId.get(cacheKey);
            if (id > 0 && maxPublished != null && id < maxPublished) return;
            BooleanSupplier guard = () -> !enforceGeneration || isActiveTask(id, expectedConfig);
            CACHE_COMMIT_GUARD.set(guard);
            try {
                writeCache(file, json);
                if (id > 0 && guard.getAsBoolean()) {
                    cacheMaxPublishedTaskId.merge(cacheKey, id, Math::max);
                }
            } catch (Throwable ignored) {
            } finally {
                CACHE_COMMIT_GUARD.remove();
            }
        }
    }

    /**
     * Parses a VOD/TVBox config payload while preserving compatibility with existing
     * lenient TVBox sources (comments, unquoted keys, single quotes), and validates
     * complete document consumption plus required business structure before caching.
     */
    static JsonObject parseAndValidateVodObject(String rawJson) throws Exception {
        if (isEmptyText(rawJson) || rawJson.trim().isEmpty()) {
            throw new IllegalArgumentException("Empty config json");
        }
        JsonElement element;
        try (JsonReader reader = new JsonReader(new StringReader(rawJson))) {
            reader.setStrictness(Strictness.LENIENT);
            element = JsonParser.parseReader(reader);
            if (reader.peek() != JsonToken.END_DOCUMENT) {
                throw new IllegalArgumentException("Trailing content after JSON object");
            }
        }
        if (element == null || !element.isJsonObject()) {
            throw new IllegalArgumentException("Config is not a JSON object");
        }
        JsonObject object = element.getAsJsonObject();
        if (object.has("msg")) {
            JsonElement msg = object.get("msg");
            String text = msg != null && msg.isJsonPrimitive() ? msg.getAsString() : "Config error";
            throw new Exception(text.isEmpty() ? "Config error" : text);
        }
        if (object.has("urls")) {
            JsonElement urls = object.get("urls");
            if (urls == null || !urls.isJsonArray() || urls.getAsJsonArray().isEmpty()) {
                throw new Exception("Depot urls is empty");
            }
            JsonArray urlArr = urls.getAsJsonArray();
            for (JsonElement item : urlArr) {
                if (item == null || !item.isJsonObject()) {
                    throw new Exception("Invalid depot urls entry");
                }
            }
            if (!isNonBlankJsonString(urlArr.get(0).getAsJsonObject().get("url"))) {
                throw new Exception("Invalid primary depot url");
            }
            return object;
        }
        int meaningfulSections = 0;
        if (object.has("sites")) {
            validateObjectOrObjectArray(object.get("sites"), "sites");
            meaningfulSections++;
        }
        if (object.has("parses")) {
            validateObjectOrObjectArray(object.get("parses"), "parses");
            meaningfulSections++;
        }
        if (object.has("lives")) {
            JsonElement livesEl = object.get("lives");
            if (livesEl != null && !livesEl.isJsonNull()) {
                if (isJsonString(livesEl)) {
                    if (!livesEl.getAsString().trim().isEmpty()) {
                        throw new IllegalArgumentException("Invalid lives field");
                    }
                } else {
                    validateObjectArray(livesEl, "lives");
                    meaningfulSections++;
                }
            }
        }
        meaningfulSections += validateFetchableArraySection(object, "headers");
        meaningfulSections += validateFetchableArraySection(object, "proxy");
        meaningfulSections += validateFetchableArraySection(object, "rules");
        meaningfulSections += validateFetchableArraySection(object, "doh");
        if (object.has("hosts")) {
            validateStringArray(object.get("hosts"), "hosts");
            meaningfulSections++;
        }
        if (object.has("ads")) {
            validateStringArray(object.get("ads"), "ads");
            meaningfulSections++;
        }
        if (object.has("flags")) {
            validateStringArray(object.get("flags"), "flags");
            meaningfulSections++;
        }
        meaningfulSections += validateOptionalStringSection(object, "spider");
        meaningfulSections += validateOptionalStringSection(object, "wallpaper");
        if (object.has("webHomeExtensions")) {
            JsonElement extEl = object.get("webHomeExtensions");
            if (extEl != null && !extEl.isJsonNull()) {
                if (isJsonString(extEl) && extEl.getAsString().trim().isEmpty()) {
                    // Blank optional webHomeExtensions string is a no-op when paired with other valid sections.
                } else if (!isValidWebHomeExtensionsSource(extEl, 0)) {
                    throw new IllegalArgumentException("Invalid webHomeExtensions field");
                } else {
                    meaningfulSections++;
                }
            }
        }
        if (meaningfulSections == 0) {
            throw new IllegalArgumentException("Unrecognized VOD config payload");
        }
        return object;
    }

    private static boolean isJsonString(JsonElement el) {
        return el != null && el.isJsonPrimitive() && el.getAsJsonPrimitive().isString();
    }

    private static boolean isNonBlankJsonString(JsonElement el) {
        return isJsonString(el) && !el.getAsString().trim().isEmpty();
    }

    private static void validateObjectOrObjectArray(JsonElement el, String field) {
        if (el != null && el.isJsonObject() && !el.getAsJsonObject().isEmpty()) {
            return;
        }
        validateObjectArray(el, field);
    }

    private static void validateObjectArray(JsonElement el, String field) {
        if (el == null || !el.isJsonArray()) {
            throw new IllegalArgumentException("Invalid " + field + " field");
        }
        JsonArray arr = el.getAsJsonArray();
        boolean hasNonEmptyObj = false;
        for (JsonElement item : arr) {
            if (item == null || !item.isJsonObject()) {
                throw new IllegalArgumentException("Invalid " + field + " entry");
            }
            if (!item.getAsJsonObject().isEmpty()) {
                hasNonEmptyObj = true;
            }
        }
        if (!arr.isEmpty() && !hasNonEmptyObj) {
            throw new IllegalArgumentException("Invalid " + field + " entries");
        }
    }

    private static int validateFetchableArraySection(JsonObject root, String field) {
        if (!root.has(field)) return 0;
        JsonElement el = root.get(field);
        if (el == null || el.isJsonNull()) return 0;
        if (isJsonString(el)) {
            return el.getAsString().trim().isEmpty() ? 0 : 1;
        }
        if (el.isJsonArray()) {
            JsonArray arr = el.getAsJsonArray();
            boolean hasMeaningfulItem = false;
            for (JsonElement item : arr) {
                if (item != null && item.isJsonObject()) {
                    if (!item.getAsJsonObject().isEmpty()) hasMeaningfulItem = true;
                } else if (isJsonString(item)) {
                    if (!item.getAsString().trim().isEmpty()) hasMeaningfulItem = true;
                } else {
                    throw new IllegalArgumentException("Invalid " + field + " entry");
                }
            }
            if (!arr.isEmpty() && !hasMeaningfulItem) {
                throw new IllegalArgumentException("Invalid " + field + " entries");
            }
            return 1;
        }
        throw new IllegalArgumentException("Invalid " + field + " field");
    }

    private static void validateStringArray(JsonElement el, String field) {
        if (el == null || !el.isJsonArray()) {
            throw new IllegalArgumentException("Invalid " + field + " field");
        }
        for (JsonElement item : el.getAsJsonArray()) {
            if (!isJsonString(item)) {
                throw new IllegalArgumentException("Invalid " + field + " entry");
            }
        }
    }

    private static int validateOptionalStringSection(JsonObject root, String field) {
        if (!root.has(field)) return 0;
        JsonElement el = root.get(field);
        if (el == null || el.isJsonNull()) return 0;
        if (!isJsonString(el)) {
            throw new IllegalArgumentException("Invalid " + field + " field");
        }
        return el.getAsString().trim().isEmpty() ? 0 : 1;
    }

    private static boolean isValidWebHomeExtensionsSource(JsonElement el, int depth) {
        if (el == null || el.isJsonNull() || depth > 8) return false;
        if (isNonBlankJsonString(el)) return true;
        if (el.isJsonArray()) {
            JsonArray arr = el.getAsJsonArray();
            for (JsonElement item : arr) {
                if (!isValidWebHomeExtensionEntry(item, depth + 1)) return false;
            }
            return true;
        }
        if (el.isJsonObject()) {
            return isValidWebHomeExtensionObject(el.getAsJsonObject(), depth + 1);
        }
        return false;
    }

    private static boolean isValidWebHomeExtensionEntry(JsonElement item, int depth) {
        if (item == null || item.isJsonNull() || depth > 8) return false;
        if (isNonBlankJsonString(item)) return true;
        if (item.isJsonObject()) return isValidWebHomeExtensionObject(item.getAsJsonObject(), depth + 1);
        return false;
    }

    private static boolean isValidWebHomeExtensionObject(JsonObject obj, int depth) {
        if (obj == null || obj.isEmpty() || depth > 8) return false;
        if (obj.has("extensions")) {
            return isValidWebHomeExtensionsSource(obj.get("extensions"), depth + 1);
        }
        if (obj.has("code") && !obj.get("code").isJsonNull() && !isJsonString(obj.get("code"))) return false;
        boolean hasValidJs = false;
        if (obj.has("js") && !obj.get("js").isJsonNull()) {
            JsonElement jsEl = obj.get("js");
            if (isNonBlankJsonString(jsEl)) {
                hasValidJs = true;
            } else if (jsEl != null && jsEl.isJsonArray()) {
                for (JsonElement j : jsEl.getAsJsonArray()) {
                    if (!isNonBlankJsonString(j)) return false;
                }
                hasValidJs = !jsEl.getAsJsonArray().isEmpty();
            } else {
                return false;
            }
        }
        boolean hasCode = isNonBlankJsonString(obj.get("code"));
        boolean hasRemoteUrl = isNonBlankJsonString(obj.get("manifestUrl"))
                || isNonBlankJsonString(obj.get("manifest"))
                || isNonBlankJsonString(obj.get("sourceUrl"))
                || isNonBlankJsonString(obj.get("url"));
        return hasValidJs || hasCode || hasRemoteUrl;
    }

    static void writeConfigCacheAtomically(File cacheFile, String validatedJson) throws IOException {
        if (cacheFile == null || isEmptyText(validatedJson)) return;
        BooleanSupplier guard = CACHE_COMMIT_GUARD.get();
        if (guard != null && !guard.getAsBoolean()) return;
        File parent = cacheFile.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs() && !parent.isDirectory()) {
            throw new IOException("Failed to create cache dir: " + parent);
        }
        byte[] bytes = validatedJson.getBytes(StandardCharsets.UTF_8);
        File tmp = new File(parent, cacheFile.getName() + ".tmp." + Thread.currentThread().getId() + "." + CACHE_TMP_SEQ.incrementAndGet());
        try (FileOutputStream fos = new FileOutputStream(tmp)) {
            fos.write(bytes);
            fos.flush();
            fos.getFD().sync();
        } catch (Throwable t) {
            tmp.delete();
            if (t instanceof IOException ioe) throw ioe;
            throw new IOException("Failed writing temp cache", t);
        }
        try {
            if (tmp.length() != bytes.length) {
                throw new IOException("Temp cache size mismatch");
            }
            if (guard != null && !guard.getAsBoolean()) {
                tmp.delete();
                return;
            }
            Download.moveAtomically(tmp, cacheFile);
        } catch (Throwable t) {
            tmp.delete();
            if (t instanceof IOException ioe) throw ioe;
            throw new IOException("Failed swapping config cache", t);
        }
    }

    private static String readUtf8(File file) throws IOException {
        return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
    }

    static String md5String(String src) {
        if (isEmptyText(src)) return "";
        try {
            MessageDigest digest = MessageDigest.getInstance("MD5");
            byte[] bytes = digest.digest(src.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(32);
            for (byte b : bytes) sb.append(Integer.toString((b & 0xff) + 0x100, 16).substring(1));
            return sb.toString();
        } catch (Throwable ignored) {
            return "";
        }
    }

    @Override
    protected boolean isLoaded() {
        return !getSites().isEmpty();
    }

    @Override
    protected void beforeLoad() {
        CspWarmup.reset();
    }

    @Override
    protected void onLoadSuccess() {
        CspWarmup.schedule("vod-config-loaded");
    }

    private void checkJson(Config config, JsonObject object) throws Throwable {
        if (object.has("msg")) {
            throw new Exception(object.get("msg").getAsString());
        } else if (object.has("urls")) {
            parseDepot(config, object);
        } else {
            parseConfig(config, object);
        }
    }

    private void parseDepot(int id, Config config, JsonObject object, boolean enforceGeneration) throws Throwable {
        List<Depot> items = Depot.arrayFrom(object.getAsJsonArray("urls").toString());
        List<Config> configs = new ArrayList<>();
        for (Depot item : items) configs.add(Config.find(item, VOD));
        if (configs.isEmpty()) throw new Exception("Depot urls is empty");
        Config child = configs.get(0);
        if (enforceGeneration) handoffTaskConfigLocked(id, config, child);
        else synchronized (stateLock) { this.config = child; }
        try {
            loadWithGeneration(id, child, enforceGeneration);
        } catch (Throwable t) {
            if (enforceGeneration) {
                restoreTaskConfigIfCurrentLocked(id, child, config);
            } else {
                synchronized (stateLock) {
                    if (child.equals(this.config)) this.config = config;
                }
            }
            throw t;
        }
        if (!enforceGeneration || isActiveTask(id, child)) {
            deleteDepotWrapper(config);
        }
    }

    private void parseDepot(Config config, JsonObject object) throws Throwable {
        parseDepot(0, config, object, false);
    }

    protected void deleteDepotWrapper(Config parentDepot) {
        Config.delete(parentDepot.getUrl());
    }

    private void parseConfig(Config config, JsonObject object) {
        CustomCspSetting.inject(object);
        initList(object);
        initLive(config, object);
        initWall(config, object);
        initSite(config, object);
        initParse(config, object);
        WebHomeExtensionRegistry.get().setGlobalSources(object.get("webHomeExtensions"), config.getUrl());
        config.setLogo(Json.safeString(object, "logo"));
        config.setNotice(Json.safeString(object, "notice"));
        config.setDanmaku(Json.safeString(object, "danmaku"));
    }

    private void initList(JsonObject object) {
        setHeaders(Header.arrayFrom(fetchArray(object, "headers")));
        setProxy(Proxy.arrayFrom(fetchArray(object, "proxy")));
        setRules(Rule.arrayFrom(fetchArray(object, "rules")));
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

    private void initSite(Config config, JsonObject object) {
        String spider = Json.safeString(object, "spider");
        if (!TextUtils.isEmpty(spider)) {
            int jarEpoch = BaseLoader.get().prepareRecentJar(spider);
            prewarmJarAsync(jarEpoch, spider);
        } else {
            BaseLoader.get().prepareRecentJar("");
        }
        setSites(Json.safeListElement(object, "sites").stream().map(e -> Site.objectFrom(e, spider)).distinct().collect(Collectors.toCollection(ArrayList::new)));
        Map<String, Site> items = Site.findAll().stream().collect(Collectors.toMap(Site::getKey, Function.identity()));
        getSites().forEach(site -> site.sync(items.get(site.getKey())));
        CustomCspSetting.Result custom = CustomCspSetting.inject(getSites());
        Site home = !custom.home().isEmpty() ? custom.home() : getSites().stream().filter(item -> item.getKey().equals(config.getHome())).findFirst().orElse(getSites().isEmpty() ? new Site() : getSites().get(0));
        setHome(config, home, false);
    }

    protected void prewarmJarAsync(int jarEpoch, String spider) {
        Task.execute(() -> BaseLoader.get().prewarmJar(jarEpoch, spider));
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
        return getSites().stream().filter(item -> item.getKey().equals(key)).findFirst().orElse(new Site());
    }

    private void setParse(Config config, Parse parse, boolean save) {
        this.parse = parse;
        this.parse.setSelected(true);
        config.setParse(parse.getName());
        getParses().forEach(item -> item.setSelected(parse));
        if (save) config.save();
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
