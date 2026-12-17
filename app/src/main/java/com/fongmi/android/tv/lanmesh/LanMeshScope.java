package com.fongmi.android.tv.lanmesh;

import com.fongmi.android.tv.webdav.WebDavModule;
import com.fongmi.android.tv.webdav.WebDavProtocolState;

import java.util.Locale;
import java.util.Set;

public final class LanMeshScope {
    private static final String[] BLOCKED_SEGMENTS = {
            "webdav-settings.enc", "lan-mesh-settings.enc", "lan-mesh-peers.json",
            "replica.enc", ".sync-lock", "git_cloud_token.key",
            "/no_backup/", "/databases/", "/code_cache/", "/cache/"
    };

    private LanMeshScope() {}

    public static boolean cacheAllowed(String key, WebDavModule owner) {
        try {
            LanMeshSettings.Options current = LanMeshSettings.get();
            return current.enabled && current.hasGroup() && !com.fongmi.android.tv.setting.Setting.isIncognito()
                    && (owner != WebDavModule.HISTORY || com.fongmi.android.tv.playback.ViewingRecordSyncStore.isEnabled())
                    && accepts(key, owner, current.modules);
        } catch (RuntimeException unavailable) { return false; }
    }

    public static boolean accepts(String key, WebDavModule owner, Set<WebDavModule> selection) {
        if (selection == null || !WebDavProtocolState.validKey(key) || !WebDavModule.enables(key, owner, selection)) return false;
        if (key.startsWith("file/")) {
            String lower = key.toLowerCase(Locale.ROOT);
            if (key.contains("\\") || lower.contains("..") || lower.contains("//") || lower.endsWith("/")) return false;
            for (String blocked : BLOCKED_SEGMENTS) {
                if (lower.contains(blocked)) return false;
            }
            return switch (owner) {
                case SPIDER -> key.startsWith("file/shared/") && !key.startsWith("file/shared/TV/CustomCsp/");
                case CONFIG -> key.startsWith("file/shared/TV/CustomCsp/");
                case LOGIN_STATE -> key.startsWith("file/login/");
                case MPV_CONFIG -> key.startsWith("file/mpv/");
                case WALLPAPER -> key.startsWith("file/wallpaper/");
                default -> false;
            };
        }
        if (key.startsWith("secret/gitToken/")) return owner == WebDavModule.LOGIN_STATE;
        if (key.startsWith("pref/")) return true;
        if (key.startsWith("relay/")) return owner == WebDavModule.REMOTE_RELAY;
        return switch (owner) {
            case CONFIG -> key.startsWith("db/config/") || key.startsWith("db/site/") || key.startsWith("db/live/");
            case HISTORY -> key.startsWith("db/history/");
            case KEEP -> key.startsWith("db/keep/");
            case TRACKS -> key.startsWith("db/track/");
            case DEVICES -> key.startsWith("db/device/");
            default -> false;
        };
    }
}
