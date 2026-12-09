package com.fongmi.android.tv.bean;

import androidx.annotation.NonNull;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.setting.Setting;
import com.google.gson.annotations.SerializedName;

public class SyncOptions {

    @SerializedName("config")
    private boolean config = true;
    @SerializedName("spider")
    private boolean spider = true;
    @SerializedName("search")
    private boolean search = true;
    @SerializedName("history")
    private boolean history = true;
    @SerializedName("keep")
    private boolean keep = true;
    @SerializedName("follow")
    private boolean follow;
    @SerializedName("webHome")
    private boolean webHome = true;
    @SerializedName("settings")
    private boolean settings;
    @SerializedName("loginState")
    private boolean loginState = true;
    @SerializedName("remoteRelay")
    private boolean remoteRelay;
    @SerializedName("mpvConfig")
    private boolean mpvConfig;
    @SerializedName("paths")
    private String paths = Setting.getSyncPaths();

    public static SyncOptions defaults() {
        return new SyncOptions();
    }

    public static SyncOptions objectFrom(String json) {
        try {
            SyncOptions options = App.gson().fromJson(json, SyncOptions.class);
            return options == null ? defaults() : options;
        } catch (Exception e) {
            return defaults();
        }
    }

    private transient boolean basicSync;

    public SyncOptions basicSync(boolean value) { basicSync = value; return this; }
    public boolean isBasicSync() { return basicSync; }
    public boolean hasSyncFiles() { return !basicSync && com.fongmi.android.tv.utils.SyncFiles.hasPaths(this); }

    public static SyncOptions fromSync(com.google.gson.JsonObject json) {
        return new com.google.gson.Gson().fromJson(json, SyncOptions.class);
    }

    public com.google.gson.JsonObject syncJson() {
        return com.fongmi.android.tv.server.LanSyncProtocol.options(new com.google.gson.Gson().toJson(this), false);
    }

    public boolean isConfig() {
        return config;
    }

    public SyncOptions config(boolean config) {
        this.config = config;
        return this;
    }

    public boolean isSpider() {
        return spider;
    }

    public SyncOptions spider(boolean spider) {
        this.spider = spider;
        return this;
    }

    public boolean isSearch() {
        return search;
    }

    public SyncOptions search(boolean search) {
        this.search = search;
        return this;
    }

    public boolean isHistory() {
        return history;
    }

    public SyncOptions history(boolean history) {
        this.history = history;
        return this;
    }

    public boolean isKeep() {
        return keep;
    }

    public SyncOptions keep(boolean keep) {
        this.keep = keep;
        return this;
    }

    public boolean isFollow() {
        return follow;
    }

    public SyncOptions follow(boolean follow) {
        this.follow = follow;
        return this;
    }

    public boolean isWebHome() {
        return webHome;
    }

    public SyncOptions webHome(boolean webHome) {
        this.webHome = webHome;
        return this;
    }

    public boolean isSettings() {
        return settings;
    }

    public SyncOptions settings(boolean settings) {
        this.settings = settings;
        return this;
    }

    public boolean isLoginState() {
        return loginState;
    }

    public SyncOptions loginState(boolean loginState) {
        this.loginState = loginState;
        return this;
    }

    public boolean isRemoteRelay() {
        return remoteRelay;
    }

    public SyncOptions remoteRelay(boolean remoteRelay) {
        this.remoteRelay = remoteRelay;
        return this;
    }

    public boolean isMpvConfig() {
        return mpvConfig;
    }

    public SyncOptions mpvConfig(boolean mpvConfig) {
        this.mpvConfig = mpvConfig;
        return this;
    }

    public String getPaths() {
        return paths == null ? Setting.getSyncPaths() : paths;
    }

    public SyncOptions paths(String paths) {
        this.paths = paths;
        return this;
    }

    @NonNull
    @Override
    public String toString() {
        return App.gson().toJson(this);
    }
}
