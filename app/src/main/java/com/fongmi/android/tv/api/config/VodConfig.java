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
import com.github.catvod.net.OkHttp;
import com.github.catvod.utils.Json;
import com.github.catvod.utils.Path;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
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
import java.util.function.Function;
import java.util.stream.Collectors;

public class VodConfig extends BaseConfig {

    private static final String TAG = VodConfig.class.getSimpleName();

    private Site home;
    private String wall;
    private Parse parse;
    private List<Doh> doh;
    private List<Rule> rules;
    private List<Site> sites;
    private List<String> ads;
    private List<String> flags;
    private List<Parse> parses;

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
        File cacheFile = configCacheFile(config.getUrl());
        try {
            String json = fetchRemoteJson(config);
            if (enforceGeneration && !isActiveTask(id, config)) return;
            JsonObject object = parseAndValidateVodObject(json);
            boolean isDepot = object.has("urls");
            synchronized (stateLock) {
                if (enforceGeneration && !isActiveTask(id, config)) return;
                applyValidatedConfigLocked(config, object);
                if (!isDepot) writeCacheQuietly(cacheFile, json);
            }
        } catch (Throwable e) {
            if (!isCanceled(e) && cacheFile != null && cacheFile.isFile() && cacheFile.length() > 0) {
                if (enforceGeneration && !isActiveTask(id, config)) return;
                try {
                    String cached = readUtf8(cacheFile);
                    JsonObject cachedObj = parseAndValidateVodObject(cached);
                    if (!cachedObj.has("urls")) {
                        synchronized (stateLock) {
                            if (enforceGeneration && !isActiveTask(id, config)) return;
                            applyValidatedConfigLocked(config, cachedObj);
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
        Config target = getConfig();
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
            int id = nextTaskIdLocked();
            submitManagedTaskLocked(() -> runStartupLoad(id, target, cacheFile, callback));
        }
        callback.start();
    }

    private void runStartupLoad(int id, Config target, File cacheFile, Callback callback) {
        if (!isActiveTask(id, target)) return;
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
        try {
            synchronized (stateLock) {
                if (!isActiveTask(id, target)) return;
                applyValidatedConfigLocked(target, cachedObj);
                updateConfigRecord(target);
                onLoadSuccess();
                appliedCache = true;
            }
        } catch (Throwable ignored) {
        }
        if (!appliedCache) {
            if (isActiveTask(id, target)) loadConfig(id, target, callback);
            return;
        }
        postUi(() -> {
            if (isActiveTask(id, target)) callback.success();
        });
        if (isActiveTask(id, target)) postEvent();

        try {
            if (!isActiveTask(id, target)) return;
            String fresh = fetchRemoteJson(target);
            if (!isActiveTask(id, target)) return;
            if (!isEmptyText(fresh) && !md5String(fresh).equals(md5String(cached))) {
                JsonObject freshObj = parseAndValidateVodObject(fresh);
                if (freshObj.has("urls")) return;
                boolean refreshed = false;
                synchronized (stateLock) {
                    if (!isActiveTask(id, target)) return;
                    applyValidatedConfigLocked(target, freshObj);
                    writeCacheQuietly(cacheFile, fresh);
                    updateConfigRecord(target);
                    onLoadSuccess();
                    refreshed = true;
                }
                if (refreshed && isActiveTask(id, target)) postEvent();
            }
        } catch (Throwable ignored) {
        }
    }

    protected File configCacheDir() {
        return Path.files("config_cache");
    }

    protected String fetchRemoteJson(Config config) throws Throwable {
        return Decoder.getJson(UrlUtil.convert(config.getUrl()), TAG);
    }

    protected void applyValidatedConfigLocked(Config config, JsonObject object) throws Throwable {
        checkJson(config, object);
    }

    protected void writeCache(File file, String json) throws IOException {
        writeConfigCacheAtomically(file, json);
    }

    File configCacheFile(String url) {
        String key = isEmptyText(url) ? "empty" : md5String(url);
        return new File(configCacheDir(), "vod_" + key + ".json");
    }

    private void writeCacheQuietly(File file, String json) {
        if (file == null || isEmptyText(json)) return;
        try {
            writeCache(file, json);
        } catch (Throwable ignored) {
        }
    }

    static JsonObject parseAndValidateVodObject(String rawJson) throws Exception {
        if (isEmptyText(rawJson) || rawJson.trim().isEmpty()) {
            throw new IllegalArgumentException("Empty config json");
        }
        JsonElement element;
        try (JsonReader reader = new JsonReader(new StringReader(rawJson))) {
            reader.setLenient(false);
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
            throw new Exception(msg != null && !msg.isJsonNull() ? msg.getAsString() : "Config error");
        }
        if (object.has("urls")) {
            JsonElement urls = object.get("urls");
            if (urls == null || !urls.isJsonArray() || urls.getAsJsonArray().isEmpty()) {
                throw new Exception("Depot urls is empty");
            }
            return object;
        }
        boolean hasKnownSection = object.has("sites")
                || object.has("lives")
                || object.has("parses")
                || object.has("spider")
                || object.has("wallpaper")
                || object.has("rules")
                || object.has("doh")
                || object.has("hosts")
                || object.has("headers")
                || object.has("ads")
                || object.has("flags");
        if (!hasKnownSection) {
            throw new IllegalArgumentException("Unrecognized VOD config payload");
        }
        if (object.has("sites")) {
            JsonElement sitesEl = object.get("sites");
            if (sitesEl == null || (!sitesEl.isJsonArray() && !sitesEl.isJsonObject())) {
                throw new IllegalArgumentException("Invalid sites field");
            }
        }
        return object;
    }

    static void writeConfigCacheAtomically(File cacheFile, String validatedJson) throws IOException {
        if (cacheFile == null || isEmptyText(validatedJson)) return;
        File parent = cacheFile.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs() && !parent.isDirectory()) {
            throw new IOException("Failed to create cache dir: " + parent);
        }
        byte[] bytes = validatedJson.getBytes(StandardCharsets.UTF_8);
        File tmp = new File(parent, cacheFile.getName() + ".tmp." + Thread.currentThread().getId());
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

    private void parseDepot(Config config, JsonObject object) throws Throwable {
        List<Depot> items = Depot.arrayFrom(object.getAsJsonArray("urls").toString());
        List<Config> configs = new ArrayList<>();
        for (Depot item : items) configs.add(Config.find(item, VOD));
        if (configs.isEmpty()) throw new Exception("Depot urls is empty");
        load(this.config = configs.get(0));
        Config.delete(config.getUrl());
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
            BaseLoader.get().setRecentJar(spider);
            Task.execute(() -> BaseLoader.get().parseJar(spider, true));
        }
        setSites(Json.safeListElement(object, "sites").stream().map(e -> Site.objectFrom(e, spider)).distinct().collect(Collectors.toCollection(ArrayList::new)));
        Map<String, Site> items = Site.findAll().stream().collect(Collectors.toMap(Site::getKey, Function.identity()));
        getSites().forEach(site -> site.sync(items.get(site.getKey())));
        CustomCspSetting.Result custom = CustomCspSetting.inject(getSites());
        Site home = !custom.home().isEmpty() ? custom.home() : getSites().stream().filter(item -> item.getKey().equals(config.getHome())).findFirst().orElse(getSites().isEmpty() ? new Site() : getSites().get(0));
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
