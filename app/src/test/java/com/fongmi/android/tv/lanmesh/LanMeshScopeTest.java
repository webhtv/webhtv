package com.fongmi.android.tv.lanmesh;

import com.fongmi.android.tv.webdav.WebDavModule;

import org.junit.Test;

import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import static org.junit.Assert.*;

public class LanMeshScopeTest {
    @Test
    public void allowsFullThirteenModulesWhileBlockingDeviceInternalsAndRevokedModules() {
        Set<WebDavModule> full = EnumSet.allOf(WebDavModule.class);
        Set<WebDavModule> restricted = EnumSet.of(WebDavModule.SETTINGS, WebDavModule.SPIDER);

        // Device-local credentials, sync internals, and path traversal are ALWAYS blocked
        for (String blocked : List.of(
                "file/login/app/no_backup/webdav-settings.enc",
                "file/login/app/no_backup/lan-mesh-settings.enc",
                "file/login/app/no_backup/sync/replica.enc",
                "file/login/app/databases/tv.db",
                "file/login/app/files/git_cloud_token.key",
                "file/shared/TV/../escape.txt",
                "file/shared/TV//double.txt")) {
            for (WebDavModule module : WebDavModule.values()) {
                assertFalse("Should block " + blocked + " under " + module, LanMeshScope.accepts(blocked, module, full));
            }
        }

        // Full 13-module portable keys (including LOGIN_STATE over E2E encrypted group) are allowed when selected
        assertTrue(LanMeshScope.accepts("db/history/old", WebDavModule.HISTORY, full));
        assertTrue(LanMeshScope.accepts("file/shared/TV/sample.txt", WebDavModule.SPIDER, full));
        assertTrue(LanMeshScope.accepts("file/login/app/shared_prefs/uc.xml", WebDavModule.LOGIN_STATE, full));
        assertTrue(LanMeshScope.accepts("secret/gitToken/YWNj", WebDavModule.LOGIN_STATE, full));
        assertTrue(LanMeshScope.accepts("pref/accounts/" + "0".repeat(64), WebDavModule.LOGIN_STATE, full));
        assertTrue(LanMeshScope.accepts("file/mpv/mpv.conf", WebDavModule.MPV_CONFIG, full));
        assertTrue(LanMeshScope.accepts("file/wallpaper/wallpaper_1", WebDavModule.WALLPAPER, full));

        // Revoked / unselected modules cannot pass
        assertFalse(LanMeshScope.accepts("db/history/old", WebDavModule.HISTORY, restricted));
        assertFalse(LanMeshScope.accepts("db/history/old", WebDavModule.SETTINGS, restricted));
        assertFalse(LanMeshScope.accepts("file/login/app/shared_prefs/uc.xml", WebDavModule.LOGIN_STATE, restricted));
        assertFalse(LanMeshScope.accepts("secret/gitToken/YWNj", WebDavModule.LOGIN_STATE, restricted));
    }
}
