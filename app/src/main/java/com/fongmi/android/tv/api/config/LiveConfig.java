package com.fongmi.android.tv.api.config;

import android.text.TextUtils;

import com.fongmi.android.tv.api.Decoder;
import com.fongmi.android.tv.api.LiveApi;
import com.fongmi.android.tv.api.loader.BaseLoader;
import com.fongmi.android.tv.api.parser.LiveParser;
import com.fongmi.android.tv.bean.Channel;
import com.fongmi.android.tv.bean.Config;
import com.fongmi.android.tv.bean.Depot;
import com.fongmi.android.tv.bean.Group;
import com.fongmi.android.tv.bean.Keep;
import com.fongmi.android.tv.bean.Live;
import com.fongmi.android.tv.bean.Rule;
import com.fongmi.android.tv.db.AppDatabase;
import com.fongmi.android.tv.event.ConfigEvent;
import com.fongmi.android.tv.impl.Callback;
import com.fongmi.android.tv.setting.CustomCspSetting;
import com.fongmi.android.tv.setting.LiveSetting;
import com.fongmi.android.tv.utils.Task;
import com.fongmi.android.tv.utils.UrlUtil;
import com.github.catvod.bean.Header;
import com.github.catvod.bean.Proxy;
import com.github.catvod.utils.Json;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

public class LiveConfig extends BaseConfig {

    private static final String TAG = LiveConfig.class.getSimpleName();

    private Live home;
    private List<Live> lives;
    private List<Rule> rules;
    private List<String> ads;

    public static LiveConfig get() {
        return Loader.INSTANCE;
    }

    public static String getUrl() {
        return get().getConfig().getUrl();
    }

    public static String getDesc() {
        return get().getConfig().getDesc();
    }

    public static String getResp() {
        return get().getHome().getCore().getResp();
    }

    public static int getHomeIndex() {
        return get().getLives().indexOf(get().getHome());
    }

    public static boolean isOnly() {
        return get().getLives().size() == 1;
    }

    public static boolean isEmpty() {
        return get().getHome().isEmpty();
    }

    public static boolean hasLoadedLives() {
        return !get().getLives().isEmpty();
    }

    public static boolean hasUrl() {
        return !TextUtils.isEmpty(getUrl());
    }

    public static void load(Config config, Callback callback) {
        get().clear().config(config).load(callback);
    }

    public LiveConfig init() {
        return config(Config.live());
    }

    public LiveConfig config(Config config) {
        synchronized (stateLock) {
            this.config = config;
            if (config.isEmpty()) return this;
            this.sync = config.getUrl().equals(VodConfig.getUrl());
        }
        return this;
    }

    public LiveConfig clear() {
        synchronized (stateLock) {
            invalidateTasksLocked();
            ads = null;
            home = null;
            lives = null;
            rules = null;
        }
        RuleConfig.get().invalidate();
        return this;
    }

    @Override
    protected String getTag() {
        return TAG;
    }

    @Override
    protected Config defaultConfig() {
        return Config.live();
    }

    @Override
    protected void postEvent() {
        super.postEvent();
        ConfigEvent.live();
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
        if (config.isEmpty()) {
            initLive(id, config, new JsonObject(), enforceGeneration);
            return;
        }
        String httpTag = taskHttpTag(id);
        Decoder.LiveContent content = Decoder.loadLive(UrlUtil.convert(config.getUrl()), httpTag);
        String json = content.text();
        if (enforceGeneration && !isActiveTask(id, config)) return;
        if (Json.isObj(json)) checkJson(id, config, Json.parse(json).getAsJsonObject(), enforceGeneration, httpTag);
        else parseText(id, config, content, enforceGeneration);
    }

    @Override
    protected boolean isLoaded() {
        return !getLives().isEmpty() && !getHome().getGroups().isEmpty();
    }

    @Override
    public synchronized void ensureLoaded() {
        try {
            if (isLoaded()) return;
            super.ensureLoaded();
            LiveApi.parse(getHome());
            LiveApi.parseXml(getHome());
        } catch (Throwable e) {
            e.printStackTrace();
        }
    }

    public void load() {
        if (sync) return;
        load(new Callback());
    }

    private void parseText(int id, Config config, Decoder.LiveContent content, boolean enforceGeneration) {
        Live live = new Live(UrlUtil.getName(config.getUrl()), config.getUrl()).sync();
        List<Live> staged = new ArrayList<>(List.of(live));
        live.setAuth(content.auth());
        LiveParser.text(live, content.text());
        commitLiveList(id, config, staged, "", enforceGeneration);
    }

    private void checkJson(int id, Config config, JsonObject object, boolean enforceGeneration, String httpTag) throws Throwable {
        if (object.has("msg")) {
            throw new Exception(object.get("msg").getAsString());
        } else if (object.has("urls")) {
            parseDepot(id, config, object, enforceGeneration);
        } else {
            parseConfig(id, config, object, enforceGeneration, httpTag);
        }
    }

    private void parseDepot(int id, Config config, JsonObject object, boolean enforceGeneration) throws Throwable {
        List<Depot> items = Depot.arrayFrom(object.getAsJsonArray("urls").toString());
        List<Config> configs = new ArrayList<>();
        for (Depot item : items) configs.add(Config.find(item, LIVE));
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
            Config.delete(config.getUrl());
        }
    }

    private void parseConfig(int id, Config config, JsonObject object, boolean enforceGeneration, String httpTag) {
        JsonObject working = object.deepCopy();
        CustomCspSetting.inject(working);
        List<Header> stagedHeaders = Header.arrayFrom(fetchArray(working, "headers", httpTag));
        List<Proxy> stagedProxy = Proxy.arrayFrom(fetchArray(working, "proxy", httpTag));
        List<Rule> stagedRules = Rule.arrayFrom(fetchArray(working, "rules", httpTag));
        List<String> stagedHosts = Json.safeListString(working, "hosts");
        List<String> stagedAds = Json.safeListString(working, "ads");
        if (enforceGeneration && !isActiveTask(id, config)) return;
        synchronized (stateLock) {
            if (enforceGeneration && !isActiveTask(id, config)) return;
            setHeaders(stagedHeaders);
            setProxy(stagedProxy);
            setRules(stagedRules);
            setHosts(stagedHosts);
            setAds(stagedAds);
        }
        initLive(id, config, working, enforceGeneration);
    }

    public void parse(JsonObject object) {
        Config target;
        int id;
        synchronized (stateLock) {
            invalidateTasksLocked();
            if (this.config == null) this.config = defaultConfig();
            target = this.config;
            id = beginTaskLocked(target);
        }
        initLive(id, target, object, true);
    }

    private void initLive(int id, Config config, JsonObject object, boolean enforceGeneration) {
        String spider = Json.safeString(object, "spider");
        List<Live> staged = Json.safeListElement(object, "lives").stream()
                .map(e -> Live.objectFrom(e, spider))
                .distinct()
                .collect(Collectors.toCollection(ArrayList::new));
        commitLiveList(id, config, staged, spider, enforceGeneration);
    }

    private void commitLiveList(int id, Config config, List<Live> staged, String spider, boolean enforceGeneration) {
        CustomCspSetting.inject(staged, spider);
        staged.removeIf(Live::isEmpty);
        Map<String, Live> items = Live.findAll().stream().collect(Collectors.toMap(Live::getName, Function.identity()));
        staged.forEach(live -> live.sync(items.get(live.getName())));
        Live selectedHome = staged.isEmpty()
                ? new Live()
                : staged.stream().filter(item -> item.getName().equals(config.getHome())).findFirst().orElse(staged.get(0));
        synchronized (stateLock) {
            if (enforceGeneration && !isActiveTask(id, config)) return;
            setLives(staged);
            setHome(config, selectedHome, false);
        }
        if (!TextUtils.isEmpty(spider) && (!enforceGeneration || isActiveTask(id, config))) {
            int clearEpoch = BaseLoader.get().currentClearEpoch();
            Task.execute(() -> BaseLoader.get().prewarmSharedJar(clearEpoch, spider));
        }
    }

    public void setKeep(Channel channel) {
        if (home != null && !channel.getGroup().isHidden()) home.keep(channel).save();
    }

    public void applyKeepsToGroups(List<Group> items) {
        Set<String> key = Keep.getLive().stream().map(Keep::getKey).collect(Collectors.toSet());
        items.stream().filter(group -> !group.isKeep())
                .flatMap(group -> group.getChannel().stream())
                .filter(channel -> key.contains(channel.getName()))
                .forEach(channel -> items.get(0).add(channel));
    }

    public int[] findKeepPosition(List<Group> items) {
        String[] splits = getHome().getKeep().split(AppDatabase.SYMBOL);
        if (splits.length < 3) return new int[]{1, 0};
        for (int i = 0; i < items.size(); i++) {
            Group group = items.get(i);
            if (group.getName().equals(splits[0])) {
                int j = group.find(splits[1]);
                if (j != -1) {
                    group.getChannel().get(j).setIndex(splits[2]);
                    return new int[]{i, j};
                }
            }
        }
        return new int[]{1, 0};
    }

    public int[] findByChannelNumber(String number, List<Group> items) {
        int num = Integer.parseInt(number);
        for (int i = 0; i < items.size(); i++) {
            int j = items.get(i).find(num);
            if (j != -1) return new int[]{i, j};
        }
        return new int[]{-1, -1};
    }

    public List<Live> getLives() {
        return lives == null ? lives = new ArrayList<>() : lives;
    }

    private void setLives(List<Live> lives) {
        this.lives = lives;
    }

    public List<Rule> getRules() {
        return rules == null ? Collections.emptyList() : rules;
    }

    private void setRules(List<Rule> rules) {
        this.rules = rules;
        RuleConfig.get().invalidate();
    }

    public List<String> getAds() {
        return ads == null ? Collections.emptyList() : ads;
    }

    private void setAds(List<String> ads) {
        this.ads = ads;
        RuleConfig.get().invalidate();
    }

    public Live getHome() {
        return home == null ? new Live() : home;
    }

    public void setHome(Live home) {
        setHome(getConfig(), home, true);
    }

    public Live getLive(String key) {
        return getLives().stream().filter(item -> item.getName().equals(key)).findFirst().orElse(new Live());
    }

    private void setHome(Config config, Live live, boolean save) {
        home = live;
        home.setSelected(true);
        config.setHome(home.getName());
        if (save) config.save();
        getLives().forEach(item -> item.setSelected(home));
        if (!save && (home.isBoot() || LiveSetting.isBoot())) ConfigEvent.boot();
    }

    private static class Loader {
        static volatile LiveConfig INSTANCE = new LiveConfig();
    }
}
