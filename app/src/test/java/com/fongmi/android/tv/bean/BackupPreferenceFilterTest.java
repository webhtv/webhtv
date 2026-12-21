package com.fongmi.android.tv.bean;

import org.junit.Test;

import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class BackupPreferenceFilterTest {

    @Test
    public void subtitleServicesBelongToSettingsForBothBackupFormats() {
        SyncOptions settings = new SyncOptions().spider(false).settings(true);
        SyncOptions spider = new SyncOptions().spider(true).settings(false);
        for (String key : new String[]{"subtitle_service_xunlei_enabled", "subtitle_service_subsource_token", "subtitle_search_token", "subtitle_translation_target_language", "subtitle_translation_deepl_key", "subtitle_translation_priority"}) {
            assertTrue(key, Backup.include(key, settings));
            assertFalse(key, Backup.include(key, spider));
            assertEquals("settings", Backup.webDavPreferenceOwner(key));
        }
        assertEquals("spider", Backup.webDavPreferenceOwner("subtitle_provider_custom"));
        assertEquals("spider", Backup.webDavPreferenceOwner("translation_provider_custom"));
    }

    @Test
    public void webHomeExtensionPreferencesFollowWebHomeOption() {
        SyncOptions webHomeOnly = new SyncOptions().config(false).spider(false).webHome(true).settings(false);
        SyncOptions spiderOnly = new SyncOptions().config(false).spider(true).webHome(false).settings(false);

        assertTrue(Backup.include("web_home_extension", webHomeOnly));
        assertTrue(Backup.include("web_home_extension_user_sources", webHomeOnly));
        assertTrue(Backup.include("web_home_ext_enabled_123", webHomeOnly));

        assertFalse(Backup.include("web_home_extension", spiderOnly));
        assertFalse(Backup.include("web_home_extension_user_sources", spiderOnly));
        assertFalse(Backup.include("web_home_ext_enabled_123", spiderOnly));
    }

    @Test
    public void unrelatedWebHomeDisplaySettingRemainsAnAppSetting() {
        SyncOptions webHomeOnly = new SyncOptions().config(false).spider(false).webHome(true).settings(false);
        SyncOptions settingsOnly = new SyncOptions().config(false).spider(false).webHome(false).settings(true);

        assertFalse(Backup.include("web_home_fullscreen", webHomeOnly));
        assertFalse(Backup.include("web_home_theme_enabled", webHomeOnly));
        assertFalse(Backup.include("web_home_theme_url", webHomeOnly));
        assertTrue(Backup.include("web_home_fullscreen", settingsOnly));
        assertTrue(Backup.include("web_home_theme_enabled", settingsOnly));
        assertTrue(Backup.include("web_home_theme_url", settingsOnly));
        assertFalse(Backup.include("web_home_theme_trusted_url", settingsOnly));
    }

    @Test
    public void episodeHistoryFollowsSettingsOption() {
        SyncOptions settingsOnly = new SyncOptions().config(false).spider(false).webHome(false).settings(true);
        SyncOptions spiderOnly = new SyncOptions().config(false).spider(true).webHome(false).settings(false);

        assertTrue(Backup.include("episode_history", settingsOnly));
        assertFalse(Backup.include("episode_history", spiderOnly));
    }

    @Test
    public void touchOptimizationFollowsSettingsOption() {
        SyncOptions settingsOnly = new SyncOptions().config(false).spider(false).webHome(false).settings(true);
        SyncOptions spiderOnly = new SyncOptions().config(false).spider(true).webHome(false).settings(false);

        assertTrue(Backup.include("touch_optimized", settingsOnly));
        assertFalse(Backup.include("touch_optimized", spiderOnly));
    }

    @Test
    public void playbackOverlayFollowsSettingsOption() {
        SyncOptions settingsOnly = new SyncOptions().config(false).spider(false).webHome(false).settings(true);
        SyncOptions spiderOnly = new SyncOptions().config(false).spider(true).webHome(false).settings(false);

        assertTrue(Backup.include("playback_overlay_enabled", settingsOnly));
        assertFalse(Backup.include("playback_overlay_enabled", spiderOnly));
    }

    @Test
    public void appearanceModeAndThemeProfileFollowSettingsOption() {
        SyncOptions settingsOnly = new SyncOptions().config(false).spider(false).webHome(false).settings(true);
        SyncOptions spiderOnly = new SyncOptions().config(false).spider(true).webHome(false).settings(false);

        for (String key : new String[]{
                "theme_mode", "theme_profile_v2_json",
                "theme_profile_v2_last_good", "theme_profile_v2_schema"}) {
            assertTrue(key, Backup.include(key, settingsOnly));
            assertFalse(key, Backup.include(key, spiderOnly));
        }
    }

    @Test
    public void githubProxyPreferencesFollowSettingsOption() {
        SyncOptions settingsOnly = new SyncOptions().config(false).spider(false).webHome(false).settings(true);
        SyncOptions webHomeOnly = new SyncOptions().config(false).spider(false).webHome(true).settings(false);

        assertTrue(Backup.include("github_proxy", settingsOnly));
        assertTrue(Backup.include("github_proxy_enabled", settingsOnly));
        assertTrue(Backup.include("github_proxy_mode", settingsOnly));
        assertFalse(Backup.include("github_proxy", webHomeOnly));
        assertFalse(Backup.include("github_proxy_enabled", webHomeOnly));
        assertFalse(Backup.include("github_proxy_mode", webHomeOnly));
    }

    @Test
    public void manifestCountCoversSourcesSwitchAndPerExtensionState() {
        Backup backup = new Backup();
        backup.setPrefers(Map.of(
                "web_home_extension", true,
                "web_home_extension_user_sources", "[{\"id\":\"one\"},{\"id\":\"two\"}]",
                "web_home_ext_enabled_123", false,
                "unrelated", "value"
        ));

        assertEquals(3, backup.getWebHomeExtensionPreferenceCount());
        assertEquals(2, backup.getWebHomeExtensionSourceCount());
    }

    @Test
    public void playbackExperimentStateRemainsDeviceLocal() {
        SyncOptions everything = new SyncOptions()
                .config(true)
                .spider(true)
                .webHome(true)
                .settings(true);

        assertFalse(Backup.include("playback_experiment_schema", everything));
        assertFalse(Backup.include("playback_experiment_enabled", everything));
        assertFalse(Backup.include("playback_experiment_exo", everything));
        assertFalse(Backup.include("playback_experiment_mpv", everything));
        assertFalse(Backup.include("playback_experiment_ijk", everything));
        assertFalse(Backup.include(
                "playback_experiment_exo_frame_schema", everything));
        assertFalse(Backup.include(
                "playback_experiment_exo_frame_device", everything));
        assertFalse(Backup.include(
                "playback_experiment_exo_frame_unit", everything));
        assertFalse(Backup.include(
                "playback_experiment_profile_ab_schema", everything));
        assertFalse(Backup.include(
                "playback_experiment_profile_ab_device", everything));
        assertFalse(Backup.include(
                "playback_experiment_profile_ab_enabled", everything));
        assertFalse(Backup.include(
                "playback_experiment_profile_ab_samples_v1", everything));
        assertFalse(Backup.include(
                "playback_performance_profile_merge_schema", everything));
        assertFalse(Backup.include(
                "playback_performance_profile_merge_rolled_back",
                everything));
        assertFalse(Backup.include(
                "playback_performance_profile_merge_migrated_mask",
                everything));
        assertFalse(Backup.include(
                "playback_performance_profile_auto_light_v1",
                everything));
        assertFalse(Backup.include(
                "playback_experiment_lightweight_assessment_schema",
                everything));
        assertFalse(Backup.include(
                "playback_experiment_lightweight_assessment_device",
                everything));
        assertFalse(Backup.include(
                "playback_experiment_lightweight_assessment_enabled",
                everything));
        assertFalse(Backup.include(
                "playback_experiment_lightweight_assessment_samples_v1",
                everything));
    }

    @Test
    public void dynamicNetworkProtectionFollowsSettingsBackupButRetiredConsentDoesNot() {
        SyncOptions everything = new SyncOptions()
                .config(true)
                .spider(true)
                .webHome(true)
                .settings(true);

        assertTrue(Backup.include(
                "perf_exo_network_protection_mode", everything));
        assertFalse(Backup.include(
                "perf_exo_single_rate_rescue_enabled_v1", everything));
    }

    @Test
    public void themeProfilePreferencesFollowSettingsOption() {
        SyncOptions settingsOnly = new SyncOptions().config(false).spider(false).webHome(false).settings(true);
        SyncOptions webHomeOnly = new SyncOptions().config(false).spider(false).webHome(true).settings(false);

        // The B-safe profile is persisted under the v2 keys only: the legacy v1
        // `theme_profile_*` keys are deliberately never reused, so an old TweakCN
        // profile can never be misread as a current one.
        assertTrue(Backup.include("theme_profile_v2_json", settingsOnly));
        assertTrue(Backup.include("theme_profile_v2_last_good", settingsOnly));
        assertTrue(Backup.include("theme_profile_v2_schema", settingsOnly));
        assertTrue(Backup.include("theme_mode", settingsOnly));
        assertFalse(Backup.include("theme_profile_v2_json", webHomeOnly));
        assertFalse("the legacy v1 profile key must not come back",
                Backup.include("theme_profile_json", settingsOnly));
    }

    @Test
    public void updateDownloadSettingsFollowAppSettingsSync() {
        SyncOptions settings = new SyncOptions().config(false).spider(false).settings(true);

        assertTrue(Backup.include("interface_failover_mode", settings));
        assertTrue(Backup.include("interface_order_vod", settings));
        assertTrue(Backup.include("update_source", settings));
        // 旧键仍要备份：恢复到新版后 Setting.migrateLegacyGithubProxy() 靠它们把
        // 用户当年的代理选择迁成 github_proxy 多源列表，剔掉就等于丢弃而非迁移。
        assertTrue(Backup.include("update_github_proxy", settings));
        assertTrue(Backup.include("update_github_proxy_url", settings));
        assertTrue(Backup.include("update_github_proxy_mode", settings));
        assertTrue(Backup.include("update_oci_mirror", settings));
        assertTrue(Backup.include("update_oci_mirror_url", settings));
        assertFalse(Backup.include("update_channel", settings));
        assertFalse(Backup.include("update_fallback", settings));
    }
}
