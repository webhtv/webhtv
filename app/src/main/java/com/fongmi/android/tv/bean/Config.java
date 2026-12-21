package com.fongmi.android.tv.bean;

import android.text.TextUtils;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.room.ColumnInfo;
import androidx.room.Entity;
import androidx.room.Ignore;
import androidx.room.Index;
import androidx.room.PrimaryKey;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.db.AppDatabase;
import com.fongmi.android.tv.db.dao.ConfigDao;
import com.fongmi.android.tv.playback.PlaybackConfigIdentity;
import com.github.catvod.utils.Prefers;
import com.google.gson.annotations.SerializedName;
import com.google.gson.reflect.TypeToken;

import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.UUID;
import java.util.Locale;

@Entity(indices = {@Index(value = {"url", "type"}), @Index(value = {"interfaceKey", "type"}, unique = true)})
public class Config {

    public static final String DEFAULT_URL_ZH = "文件源放 /tvbox/ 的 sites、sites-json、sites-js、sites-py 中";
    public static final String DEFAULT_URL_ZH_TW = "檔案源放 /tvbox/ 的 sites、sites-json、sites-js、sites-py 中";
    public static final String DEFAULT_URL_EN = "File sources in /tvbox/ sites, sites-json, sites-js, sites-py";
    public static final String DEFAULT_LIVE_URL_ZH = "文件源放 /tvbox/lives/";
    public static final String DEFAULT_LIVE_URL_ZH_TW = "檔案源放 /tvbox/lives/";
    public static final String DEFAULT_LIVE_URL_EN = "File sources in /tvbox/lives/";

    @PrimaryKey(autoGenerate = true)
    @SerializedName("id")
    private int id;
    @SerializedName("type")
    private int type;
    @SerializedName("time")
    private long time;
    @SerializedName("url")
    private String url;
    @SerializedName("interfaceKey")
    private String interfaceKey;
    @SerializedName("urlsJson")
    private String urlsJson;
    @SerializedName("legacyConfigKeysJson")
    private String legacyConfigKeysJson;
    @SerializedName("addressMatchAliasesJson")
    private String addressMatchAliasesJson;
    @SerializedName("identityResolutionState")
    private String identityResolutionState;
    @SerializedName("json")
    private String json;
    @SerializedName("name")
    private String name;
    @SerializedName("logo")
    private String logo;
    @SerializedName("home")
    private String home;
    @SerializedName("parse")
    private String parse;
    @ColumnInfo(defaultValue = "''")
    @SerializedName("syncIdentity")
    private String syncIdentity = UUID.randomUUID().toString();
    @ColumnInfo(defaultValue = "'[]'")
    @SerializedName("syncAddressAliasesJson")
    private String syncAddressAliasesJson = "[]";

    @Ignore
    @SerializedName("notice")
    private String notice;
    @Ignore
    @SerializedName("danmaku")
    private String danmaku;
    @Ignore
    private transient Service service;

    public static List<Config> arrayFrom(String str) {
        Type listType = TypeToken.getParameterized(List.class, Config.class).getType();
        List<Config> items = App.gson().fromJson(str, listType);
        return items == null ? Collections.emptyList() : items;
    }

    public static Config objectFrom(String str) {
        return App.gson().fromJson(str, Config.class);
    }

    public static Config create(int type) {
        return new Config().type(type);
    }

    public static Config create(int type, String url) {
        return new Config().type(type).url(url).insert();
    }

    public static Config create(int type, String url, String name) {
        return new Config().type(type).url(url).name(name).insert();
    }

    public static List<Config> getAll(int type) {
        return AppDatabase.get().getConfigDao().findByType(type);
    }

    public static List<Config> findUrls() {
        return AppDatabase.get().getConfigDao().findUrlByType(0);
    }

    public static void delete(String url) {
        AppDatabase.get().getConfigDao().delete(url);
        PlaybackConfigIdentity.invalidateAll();
    }

    public static void delete(String url, int type) {
        AppDatabase.get().getConfigDao().delete(url, type);
        PlaybackConfigIdentity.invalidateAll();
    }

    /**
     * 启动时取"上次实际使用"的配置，而不是数据库里 time 最新的一行。
     *
     * <p>{@link #update()} 每次加载成功都会同时写 time 和 {@code config_<type>} 偏好。旧行为只按
     * {@code ORDER BY time DESC} 取最新行：一旦某行（典型是猫源）成功加载过一次，它的 time 就是最新的；
     * 之后每次冷启动都会优先再拉它——猫源要重启 :node 子进程，慢机器上就绪探测超时，启动就显示
     * "配置取得失败"，而用户实际在用的 http 接口根本没被加载。切换一次接口（bump 另一行）或重装
     * （清空表）才能逃出来，与用户反馈完全一致。
     *
     * <p>这里先按持久化的 {@code config_<type>} 偏好精确找行；偏好缺失或对应行已被删掉时，回退旧行为。
     */
    private static Config lastActive(int type) {
        String url = Prefers.getString("config_" + type);
        if (!TextUtils.isEmpty(url)) {
            Config item = AppDatabase.get().getConfigDao().find(url, type);
            // PC 订阅候选只在源列表里可见，用户选中前不当作活动行。
            boolean pcCandidate = type == 0 && item != null && item.getTime() == ConfigDao.PC_CANDIDATE_TIME;
            if (item != null && !pcCandidate) return item;
            // 恢复备份时同一接口会把地址并进 urls 列表、主 url 换成备份里的第一条，
            // 精确匹配落空，这里按地址别名再认一次，避免又退回到"固定那一条"。
            for (Config candidate : AppDatabase.get().getConfigDao().findByType(type)) {
                if (type == 0 && candidate.getTime() == ConfigDao.PC_CANDIDATE_TIME) continue;
                if (candidate.matchesAddress(url)) return candidate;
            }
        }
        return AppDatabase.get().getConfigDao().findOne(type);
    }

    public boolean matchesAddress(String value) {
        if (TextUtils.isEmpty(value)) return false;
        return getUrls().contains(value) || getAddressMatchAliases().contains(value);
    }

    public static String defaultUrl() {
        return defaultUrl(false);
    }

    public static String defaultUrl(boolean live) {
        String lang = Locale.getDefault().getLanguage();
        if ("zh".equals(lang)) {
            String country = Locale.getDefault().getCountry();
            boolean tw = "TW".equals(country) || "HK".equals(country) || "MO".equals(country);
            return live ? (tw ? DEFAULT_LIVE_URL_ZH_TW : DEFAULT_LIVE_URL_ZH) : (tw ? DEFAULT_URL_ZH_TW : DEFAULT_URL_ZH);
        }
        return live ? DEFAULT_LIVE_URL_EN : DEFAULT_URL_EN;
    }

    public static boolean isDefaultUrl(String url) {
        return DEFAULT_URL_ZH.equals(url) || DEFAULT_URL_ZH_TW.equals(url) || DEFAULT_URL_EN.equals(url)
                || DEFAULT_LIVE_URL_ZH.equals(url) || DEFAULT_LIVE_URL_ZH_TW.equals(url) || DEFAULT_LIVE_URL_EN.equals(url);
    }

    public static Config vod() {
        Config item = lastActive(0);
        return item == null ? create(0, defaultUrl(false)) : item;
    }

    public static Config live() {
        Config item = lastActive(1);
        return item == null ? create(1, defaultUrl(true)) : item;
    }

    public static Config wall() {
        Config item = lastActive(2);
        return item == null ? create(2) : item;
    }

    public static Config find(int id) {
        return AppDatabase.get().getConfigDao().findById(id);
    }

    public static Config find(String url, int type) {
        Config item = AppDatabase.get().getConfigDao().find(url, type);
        return item == null ? create(type, url) : item.type(type);
    }

    public static Config find(String url, String name, int type) {
        Config item = AppDatabase.get().getConfigDao().find(url, type);
        return item == null ? create(type, url, name) : item.type(type).name(name);
    }

    public static Config find(Config config) {
        return find(config, config.getType());
    }

    public static Config find(Config config, int type) {
        Config item = AppDatabase.get().getConfigDao().find(config.getUrl(), type);
        if (item == null) return create(type, config.getUrl(), config.getName());
        item.type(type);
        // 发送端的 name 可能是空串（它对这份接口没有本地命名）。已存在的本机接口必须保留自己的
        // 名字：load 成功后会 update() → save()，用空名字覆盖会把库里那行的接口名抹掉，
        // 首页标题和接口列表都会变成地址。只有本机没名字时才接受发送端的名字。
        if (TextUtils.isEmpty(item.getName()) && !TextUtils.isEmpty(config.getName())) item.name(config.getName());
        return item;
    }

    public static Config find(Depot depot, int type) {
        Config item = AppDatabase.get().getConfigDao().find(depot.getUrl(), type);
        return item == null ? create(type, depot.getUrl(), depot.getName()) : item.type(type).name(depot.getName());
    }

    public int getId() {
        return id;
    }

    public void setId(int id) {
        this.id = id;
    }

    public int getType() {
        return type;
    }

    public void setType(int type) {
        this.type = type;
    }

    public String getUrl() {
        return url;
    }

    public void setUrl(String url) {
        if (!TextUtils.isEmpty(this.url) && !this.url.equals(url)) addSyncAddressAlias(this.url);
        this.url = url;
        ensureSyncIdentity();
    }

    public String getSyncIdentity() {
        ensureSyncIdentity();
        return syncIdentity;
    }

    public void setSyncIdentity(String value) {
        syncIdentity = TextUtils.isEmpty(value) ? UUID.randomUUID().toString() : value;
    }

    public List<String> getSyncAddressAliases() {
        LinkedHashSet<String> aliases = new LinkedHashSet<>();
        try {
            java.lang.reflect.Type type = TypeToken.getParameterized(List.class, String.class).getType();
            List<String> stored = App.gson().fromJson(syncAddressAliasesJson, type);
            if (stored != null) for (String alias : stored) if (!TextUtils.isEmpty(alias)) aliases.add(alias);
        } catch (Exception ignored) { }
        return new ArrayList<>(aliases);
    }

    public String getSyncAddressAliasesJson() {
        return syncAddressAliasesJson;
    }

    public void setSyncAddressAliasesJson(String value) {
        syncAddressAliasesJson = value;
    }

    public Config addSyncAddressAliases(List<String> values) {
        LinkedHashSet<String> aliases = new LinkedHashSet<>(getSyncAddressAliases());
        if (values != null) for (String value : values) if (!TextUtils.isEmpty(value)) aliases.add(value);
        syncAddressAliasesJson = App.gson().toJson(aliases);
        return this;
    }

    private void addSyncAddressAlias(String value) {
        if (!TextUtils.isEmpty(value)) addSyncAddressAliases(Collections.singletonList(value));
    }

    private void ensureSyncIdentity() {
        if (TextUtils.isEmpty(syncIdentity)) syncIdentity = UUID.randomUUID().toString();
    }

    public List<String> getUrls() {
        List<String> urls;
        try {
            Type listType = TypeToken.getParameterized(List.class, String.class).getType();
            urls = App.gson().fromJson(urlsJson, listType);
        } catch (Exception e) {
            urls = null;
        }
        if (urls == null) urls = new ArrayList<>();
        List<String> result = new ArrayList<>();
        addUrl(result, url);
        for (String item : urls) addUrl(result, item);
        return result;
    }

    public Config urls(List<String> urls) {
        rememberAddressAliases(getUrls());
        List<String> result = new ArrayList<>();
        if (urls != null) for (String item : urls) addUrl(result, item);
        setUrl(result.isEmpty() ? "" : result.get(0));
        setUrlsJson(App.gson().toJson(result));
        return this;
    }

    public Config mergeUrls(List<String> urls) {
        List<String> result = getUrls();
        if (urls != null) for (String item : urls) addUrl(result, item);
        return urls(result);
    }

    public Config replaceUrl(String oldUrl, String newUrl) {
        List<String> result = getUrls();
        result.remove(oldUrl);
        result.remove(newUrl);
        if (!TextUtils.isEmpty(newUrl)) result.add(0, newUrl.trim());
        return urls(result);
    }

    private static void addUrl(List<String> urls, String value) {
        value = value == null ? "" : value.trim();
        if (!TextUtils.isEmpty(value) && !urls.contains(value)) urls.add(value);
    }

    public String getInterfaceKey() {
        return interfaceKey;
    }

    public void setInterfaceKey(String interfaceKey) {
        this.interfaceKey = interfaceKey;
    }

    public String getUrlsJson() {
        return urlsJson;
    }

    public void setUrlsJson(String urlsJson) {
        this.urlsJson = urlsJson;
    }

    public String getLegacyConfigKeysJson() {
        return legacyConfigKeysJson;
    }

    public List<String> getLegacyConfigKeys() {
        return readStringList(legacyConfigKeysJson);
    }

    public void setLegacyConfigKeysJson(String value) {
        legacyConfigKeysJson = value;
    }

    public Config addLegacyConfigKey(String value) {
        List<String> values = getLegacyConfigKeys();
        addUnique(values, value);
        legacyConfigKeysJson = App.gson().toJson(values);
        return this;
    }

    public Config addLegacyConfigKeys(List<String> values) {
        List<String> current = getLegacyConfigKeys();
        if (values != null) for (String value : values) addUnique(current, value);
        legacyConfigKeysJson = App.gson().toJson(current);
        return this;
    }

    public String getAddressMatchAliasesJson() {
        return addressMatchAliasesJson;
    }

    public List<String> getAddressMatchAliases() {
        return readStringList(addressMatchAliasesJson);
    }

    public void setAddressMatchAliasesJson(String value) {
        addressMatchAliasesJson = value;
    }

    public Config addAddressMatchAliases(List<String> values) {
        List<String> aliases = getAddressMatchAliases();
        if (values != null) for (String value : values) addUnique(aliases, value);
        addressMatchAliasesJson = App.gson().toJson(aliases);
        return this;
    }

    public String getIdentityResolutionState() {
        return TextUtils.isEmpty(identityResolutionState) ? "unresolved" : identityResolutionState;
    }

    public void setIdentityResolutionState(String value) {
        identityResolutionState = value;
    }

    public Config identityResolutionState(String value) {
        setIdentityResolutionState(value);
        return this;
    }

    private void rememberAddressAliases(List<String> values) {
        if (values == null || values.isEmpty()) return;
        List<String> aliases = new ArrayList<>();
        aliases.addAll(com.fongmi.android.tv.playback.PlaybackConfigIdentity.strictAddressKeys(getType(), values));
        aliases.addAll(com.fongmi.android.tv.playback.PlaybackConfigIdentity.endpointMatchKeys(getType(), values));
        aliases.addAll(com.fongmi.android.tv.playback.PlaybackConfigIdentity.hostMatchKeys(getType(), values));
        addAddressMatchAliases(aliases);
        for (String value : values) addLegacyConfigKey(com.fongmi.android.tv.playback.PlaybackConfigIdentity.keyForUrl(value));
    }

    private List<String> readStringList(String json) {
        try {
            Type listType = TypeToken.getParameterized(List.class, String.class).getType();
            List<String> values = App.gson().fromJson(json, listType);
            return values == null ? new ArrayList<>() : new ArrayList<>(values);
        } catch (Exception e) {
            return new ArrayList<>();
        }
    }

    private static void addUnique(List<String> values, String value) {
        value = value == null ? "" : value.trim();
        if (!TextUtils.isEmpty(value) && !values.contains(value)) values.add(value);
    }

    public String ensureInterfaceKey() {
        if (TextUtils.isEmpty(interfaceKey)) interfaceKey = UUID.randomUUID().toString();
        return interfaceKey;
    }

    public String getJson() {
        return json;
    }

    public void setJson(String json) {
        this.json = json;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getLogo() {
        return logo;
    }

    public void setLogo(String logo) {
        this.logo = logo;
    }

    public String getHome() {
        return home;
    }

    public void setHome(String home) {
        this.home = home;
    }

    public String getParse() {
        return parse;
    }

    public void setParse(String parse) {
        this.parse = parse;
    }

    public long getTime() {
        return time;
    }

    public void setTime(long time) {
        this.time = time;
    }

    public String getNotice() {
        return notice;
    }

    public void setNotice(String notice) {
        this.notice = notice;
    }

    public String getDanmaku() {
        return danmaku;
    }

    public void setDanmaku(String danmaku) {
        this.danmaku = danmaku;
    }

    public Service getService() {
        return service == null ? Service.EMPTY : service;
    }

    public void setService(Service service) {
        this.service = service;
    }

    public Config type(int type) {
        setType(type);
        return this;
    }

    public Config url(String url) {
        String oldUrl = getUrl();
        if (!TextUtils.isEmpty(oldUrl) && !TextUtils.equals(oldUrl, url)) return replaceUrl(oldUrl, url);
        setUrl(url);
        if (!TextUtils.isEmpty(url) && TextUtils.isEmpty(urlsJson)) urlsJson = App.gson().toJson(Collections.singletonList(url));
        return this;
    }

    public Config interfaceKey(String interfaceKey) {
        if (!TextUtils.isEmpty(interfaceKey)) setInterfaceKey(interfaceKey.trim());
        return this;
    }

    public Config urlsJson(String urlsJson) {
        setUrlsJson(urlsJson);
        return this;
    }

    public Config json(String json) {
        setJson(json);
        return this;
    }

    public Config name(String name) {
        setName(name);
        return this;
    }

    public boolean isEmpty() {
        return TextUtils.isEmpty(getUrl());
    }

    public String getDesc() {
        if (!TextUtils.isEmpty(getName())) return getName();
        if (!TextUtils.isEmpty(getUrl())) return getUrl();
        return "";
    }

    /** 配置行变动后必须让桥接解析缓存失效，否则网关最多 60 秒仍在按旧站源服务。 */
    private static void invalidateCatalog() {
        com.fongmi.android.tv.api.config.VodSiteCatalog.invalidate();
    }

    public Config insert() {
        if (isEmpty()) return this;
        ensureInterfaceKey();
        rememberAddressAliases(getUrls());
        ensureSyncIdentity();
        if (TextUtils.isEmpty(identityResolutionState)) identityResolutionState = "unresolved";
        setId(Math.toIntExact(AppDatabase.get().getConfigDao().insert(this)));
        PlaybackConfigIdentity.invalidateAll();
        invalidateCatalog();
        return this;
    }

    public Config save() {
        if (isEmpty()) return this;
        ensureInterfaceKey();
        rememberAddressAliases(getUrls());
        ensureSyncIdentity();
        if (TextUtils.isEmpty(identityResolutionState)) identityResolutionState = "unresolved";
        AppDatabase.get().getConfigDao().insertOrUpdate(this);
        PlaybackConfigIdentity.invalidateAll();
        invalidateCatalog();
        return this;
    }

    public static void deleteEmpty() {
        AppDatabase.get().getConfigDao().deleteEmpty();
    }

    public Config update() {
        if (isEmpty()) return this;
        setTime(System.currentTimeMillis());
        Prefers.put("config_" + getType(), getUrl());
        return save();
    }

    public void delete() {
        AppDatabase.get().getConfigDao().delete(getUrl(), getType());
        PlaybackConfigIdentity.invalidateAll();
        invalidateCatalog();
    }

    @NonNull
    @Override
    public String toString() {
        return App.gson().toJson(this);
    }

    @Override
    public boolean equals(@Nullable Object obj) {
        if (this == obj) return true;
        if (!(obj instanceof Config it)) return false;
        return getId() == it.getId();
    }
}
