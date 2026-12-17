package com.fongmi.android.tv.webdav;

import com.google.gson.JsonObject;

import java.util.HashSet;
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
        if (modules.contains(syncOwner(key, owner))) return true;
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

    public static boolean wireEnables(String key, WebDavModule owner, Set<WebDavModule> modules) {
        return enables(key, owner, modules)
                || canonical(key, owner) && owner == SPIDER && syncOwner(key, owner) == SETTINGS && modules.contains(SPIDER);
    }

    public static WebDavModule syncOwner(String key, WebDavModule owner) {
        return owner == SPIDER && legacySettings(key) ? SETTINGS : owner;
    }

    static WebDavModule newEntryOwner(String key, WebDavModule owner) {
        return owner == SETTINGS && legacySettings(key) ? SPIDER : owner;
    }

    private static boolean legacySettings(String key) {
        return key.startsWith("pref/") && LegacySettings.KEYS.contains(key);
    }

    private static final class LegacySettings {
        // The dd60007 WebDAV client labeled these fork settings as SPIDER.
        private static final Set<String> KEYS = keys();

        private static Set<String> keys() {
            Set<String> keys = new HashSet<>();
            for (String name : new String[]{
                    "ai_ad_detection", "ai_config", "ai_recommendation", "ai_title_extraction",
                    "audio_config", "auto_skip_intro_outro", "builtin_hls_rule_overrides", "custom_aspect_height",
                    "custom_aspect_width", "detail_interaction_mode", "detail_open_mode", "detail_theme_mode",
                    "disabled_default_rule_ids", "disabled_group_rule_ids", "display_mini", "display_progress",
                    "display_size", "display_time", "display_title", "display_traffic",
                    "episode_history", "following_enabled", "following_notifications", "following_server_import",
                    "following_source_probe", "github_proxy", "github_proxy_enabled", "github_proxy_mode",
                    "global_history_mode", "history_aggregation_by_tmdb", "interface_failover_mode", "interface_order_vod",
                    "personal_recommendation", "playback_overlay_enabled", "player_failure_fallback", "player_osd_media_badge_position",
                    "player_osd_media_badges", "player_osd_media_badges_persist", "short_drama_config", "site_names",
                    "subtitle_ai_chunk_count", "subtitle_ai_max_concurrency", "theme_mode", "theme_profile_v2_json",
                    "theme_profile_v2_last_good", "theme_profile_v2_schema", "tmdb_config", "tmdb_detail_backdrop_slide",
                    "tmdb_detail_theme", "tmdb_enabled", "tmdb_model", "touch_optimized",
                    "user_ad_rules", "user_group_rules", "web_home_theme_enabled", "web_home_theme_url"
            }) {
                JsonObject row = new JsonObject();
                row.addProperty("name", name);
                keys.add(WebDavDataCodec.identity("pref", row, null));
            }
            return keys;
        }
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
