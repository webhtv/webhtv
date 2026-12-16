package com.fongmi.android.tv.webdav;

import java.util.Set;

public enum WebDavModule {
    CONFIG("config"), HISTORY("history"), KEEP("keep"), TRACKS("tracks"), DEVICES("devices"),
    SEARCH("search"), WEB_HOME("webHome"), SETTINGS("settings"), SPIDER("spider"),
    LOGIN_STATE("loginState"), REMOTE_RELAY("remoteRelay"), MPV_CONFIG("mpvConfig"), WALLPAPER("wallpaper");

    private final String id;

    WebDavModule(String id) { this.id = id; }
    public String id() { return id; }
    public boolean recordLike() { return this == HISTORY || this == KEEP; }

    public static boolean enables(String key, WebDavModule owner, Set<WebDavModule> modules) {
        if (!canonical(key, owner)) return false;
        if (modules.contains(owner)) return true;
        if (sharedCsp(key)) return modules.contains(WEB_HOME) || modules.contains(SPIDER);
        if (key.startsWith("pref/cache/")) return modules.contains(SPIDER);
        if (key.startsWith("pref/accounts/")) return modules.contains(SPIDER) || modules.contains(SETTINGS);
        return false;
    }

    public static boolean canonical(String key, WebDavModule owner) {
        if (key == null || owner == null) return false;
        if (sharedCsp(key)) return owner == CONFIG;
        if (key.equals("pref/cache") || key.startsWith("pref/cache/"))
            return owner == WEB_HOME && digestKey(key, "pref/cache/");
        if (key.equals("pref/accounts") || key.startsWith("pref/accounts/"))
            return owner == LOGIN_STATE && digestKey(key, "pref/accounts/");
        return true;
    }

    private static boolean sharedCsp(String key) {
        return key.equals("file/shared/TV/CustomCsp") || key.startsWith("file/shared/TV/CustomCsp/");
    }

    private static boolean digestKey(String key, String prefix) {
        if (!key.startsWith(prefix) || key.length() != prefix.length() + 64) return false;
        for (int i = prefix.length(); i < key.length(); i++) {
            char c = key.charAt(i);
            if (!(c >= '0' && c <= '9') && !(c >= 'a' && c <= 'f')) return false;
        }
        return true;
    }
}
