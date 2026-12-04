package com.fongmi.android.tv.setting;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class SettingDetailNavigationWiringTest {

    @Test
    public void detailSettingsNavigationIsWiredOnBothFlavors() throws Exception {
        Path root = moduleRoot();
        String mobileHome = read(root.resolve(Path.of("src", "mobile", "java", "com", "fongmi", "android", "tv", "ui", "activity", "HomeActivity.java")));
        String mobileSetting = read(root.resolve(Path.of("src", "mobile", "java", "com", "fongmi", "android", "tv", "ui", "fragment", "SettingFragment.java")));
        String leanbackSetting = read(root.resolve(Path.of("src", "leanback", "java", "com", "fongmi", "android", "tv", "ui", "activity", "SettingActivity.java")));
        String leanbackManifest = read(root.resolve(Path.of("src", "leanback", "AndroidManifest.xml")));

        assertTrue(mobileHome.contains("case 10 -> SettingDetailFragment.newInstance()"));
        assertTrue(mobileHome.contains("mManager.isVisible(10)"));
        assertTrue(mobileSetting.contains("mBinding.detail.setOnClickListener(this::onDetail)"));
        assertTrue(mobileSetting.contains("getRoot().change(10)"));
        assertTrue(leanbackSetting.contains("mBinding.detail.setOnClickListener(this::onDetail)"));
        assertTrue(leanbackSetting.contains("SettingDetailActivity.start(this)"));
        assertTrue(leanbackManifest.contains(".ui.activity.SettingDetailActivity"));
    }

    @Test
    public void detailAndTmdbPagesAreDistinctlySplitAcrossBothFlavors() throws Exception {
        Path root = moduleRoot();
        String mobileDetail = read(root.resolve(Path.of("src", "mobile", "java", "com", "fongmi", "android", "tv", "ui", "fragment", "SettingDetailFragment.java")));
        String leanbackDetail = read(root.resolve(Path.of("src", "leanback", "java", "com", "fongmi", "android", "tv", "ui", "activity", "SettingDetailActivity.java")));
        String mobileTmdb = read(root.resolve(Path.of("src", "mobile", "java", "com", "fongmi", "android", "tv", "ui", "fragment", "SettingTmdbFragment.java")));
        String leanbackTmdb = read(root.resolve(Path.of("src", "leanback", "java", "com", "fongmi", "android", "tv", "ui", "activity", "SettingTmdbActivity.java")));

        for (String detailSource : new String[]{mobileDetail, leanbackDetail}) {
            assertTrue(detailSource.contains("Setting.getDetailOpenMode()"));
            assertTrue(detailSource.contains("Setting.putDetailOpenMode(mode)"));
            assertTrue(detailSource.contains("Setting.getTmdbDetailStyle()") || detailSource.contains("Setting.getDetailThemeMode()"));
            assertTrue(detailSource.contains("Setting.putTmdbDetailStyle(") || detailSource.contains("Setting.putDetailThemeMode("));
            assertTrue(detailSource.contains("Setting.isTmdbDetailBackdropSlide()"));
            assertTrue(detailSource.contains("Setting.putTmdbDetailBackdropSlide("));
            assertTrue(detailSource.contains("Setting.isTmdbEpisodeFileSize()"));
            assertTrue(detailSource.contains("Setting.putTmdbEpisodeFileSize("));
            assertFalse(detailSource.contains("TmdbSourceDialog"));
            assertFalse(detailSource.contains("isHistoryAggregationByTmdb"));
            assertFalse(detailSource.contains("getTmdbMatchMode"));
        }

        assertTrue(leanbackDetail.contains("mBinding.detailInteractionMode.requestFocus()"));
        assertTrue(leanbackTmdb.contains("mBinding.metadataEnabled.requestFocus()"));

        for (String tmdbSource : new String[]{mobileTmdb, leanbackTmdb}) {
            assertTrue(tmdbSource.contains("TmdbSourceDialog"));
            assertTrue(tmdbSource.contains("getTmdbMatchMode"));
            assertTrue(tmdbSource.contains("isHistoryAggregationByTmdb"));
            assertTrue(tmdbSource.contains("MetadataPreferences.isEnabled()"));
            assertTrue(tmdbSource.contains("MetadataPreferences.setEnabled("));
            assertTrue(tmdbSource.contains("MetadataPreferences.isSourceEnabled(DetailMetadata.Source.DOUBAN)"));
            assertTrue(tmdbSource.contains("MetadataPreferences.setSourceEnabled(DetailMetadata.Source.DOUBAN"));
            assertTrue(tmdbSource.contains("MetadataPreferences.isSourceEnabled(DetailMetadata.Source.BANGUMI)"));
            assertTrue(tmdbSource.contains("MetadataPreferences.setSourceEnabled(DetailMetadata.Source.BANGUMI"));
            assertTrue(tmdbSource.contains("mBinding.metadataDouban.setVisibility(enabled ? View.VISIBLE : View.GONE)"));
            assertTrue(tmdbSource.contains("mBinding.metadataBangumi.setVisibility(enabled ? View.VISIBLE : View.GONE)"));
            assertTrue(tmdbSource.contains("if (!MetadataPreferences.isEnabled()) return;"));
            int masterStart = tmdbSource.indexOf("private void setMetadataEnabled(View view)");
            int masterEnd = tmdbSource.indexOf("private void setMetadataDouban(View view)", masterStart);
            String master = tmdbSource.substring(masterStart, masterEnd);
            assertFalse("Master must preserve saved source choices", master.contains("setSourceEnabled"));
            assertFalse("Master must not write legacy TMDB preferences", master.contains("Setting."));
            for (String control : new String[]{"metadataEnabled", "metadataDouban", "metadataBangumi"}) {
                assertTrue(tmdbSource.contains("mBinding." + control + ".setOnClickListener("));
                assertTrue(tmdbSource.contains("mBinding." + control + ".setContentDescription("));
            }
            assertFalse(tmdbSource.contains("tmdb_enabled"));
            assertFalse(tmdbSource.contains("putDetailOpenMode"));
            assertFalse(tmdbSource.contains("putTmdbDetailStyle"));
            assertFalse(tmdbSource.contains("putDetailThemeMode"));
            assertFalse(tmdbSource.contains("putTmdbDetailBackdropSlide"));
            assertFalse(tmdbSource.contains("putTmdbEpisodeFileSize"));
        }
    }

    @Test
    public void metadataSettingsReframeEntryAndPreserveTmdbGroupAndDpadChain() throws Exception {
        Path root = moduleRoot();
        String mobileHome = read(root.resolve(Path.of("src", "mobile", "res", "layout", "fragment_setting.xml")));
        String leanbackHome = read(root.resolve(Path.of("src", "leanback", "res", "layout", "activity_setting.xml")));
        String mobileLayout = read(root.resolve(Path.of("src", "mobile", "res", "layout", "fragment_setting_tmdb.xml")));
        String leanbackLayout = read(root.resolve(Path.of("src", "leanback", "res", "layout", "activity_setting_tmdb.xml")));

        assertTrue(mobileHome.contains("@+id/tmdb"));
        assertTrue(mobileHome.contains("@string/setting_metadata"));
        assertTrue(leanbackHome.contains("@+id/tmdb"));
        assertTrue(leanbackHome.contains("@string/setting_metadata"));

        for (String layout : new String[]{mobileLayout, leanbackLayout}) {
            assertTrue(layout.contains("@string/setting_metadata"));
            assertTrue(layout.contains("@string/setting_metadata_group_online"));
            assertTrue(layout.contains("@string/setting_metadata_group_tmdb"));
            assertTrue(layout.contains("@string/setting_metadata_tmdb_hint"));
            assertTrue(layout.contains("@+id/metadataEnabled"));
            assertTrue(layout.contains("@+id/metadataDouban"));
            assertTrue(layout.contains("@+id/metadataBangumi"));
            assertTrue(layout.contains("@+id/metadataPrivacyHint"));
            assertTrue(layout.contains("@+id/tmdbSource"));
            assertTrue(layout.contains("@+id/tmdbMatchMode"));
            assertTrue(layout.contains("@+id/historyAggregation"));
        }

        assertTrue(leanbackLayout.contains("android:nextFocusDown=\"@id/metadataDouban\""));
        assertTrue(leanbackLayout.contains("android:nextFocusUp=\"@id/metadataEnabled\""));
        assertTrue(leanbackLayout.contains("android:nextFocusDown=\"@id/metadataBangumi\""));
        assertTrue(leanbackLayout.contains("android:nextFocusUp=\"@id/metadataDouban\""));
        assertTrue(leanbackLayout.contains("android:nextFocusDown=\"@id/tmdbSource\""));
        assertTrue(leanbackLayout.contains("android:nextFocusUp=\"@id/metadataBangumi\""));
        assertTrue(leanbackLayout.contains("android:nextFocusDown=\"@id/tmdbMatchMode\""));
        assertTrue(leanbackLayout.contains("android:nextFocusUp=\"@id/tmdbSource\""));
        assertTrue(leanbackLayout.contains("android:nextFocusDown=\"@id/historyAggregation\""));
        assertTrue(leanbackLayout.contains("android:nextFocusUp=\"@id/tmdbMatchMode\""));

        for (String values : new String[]{"values", "values-zh-rCN"}) {
            String metaStrings = read(root.resolve(Path.of("src", "main", "res", values, "metadata_settings.xml")));
            for (String key : new String[]{
                    "setting_metadata",
                    "setting_metadata_group_online",
                    "setting_metadata_enabled",
                    "setting_metadata_douban",
                    "setting_metadata_bangumi",
                    "setting_metadata_privacy_hint",
                    "setting_metadata_group_tmdb",
                    "setting_metadata_tmdb_hint"
            }) {
                assertTrue(values + " missing " + key, metaStrings.contains("name=\"" + key + "\""));
            }
        }
    }

    @Test
    public void detailSettingsLabelsExistInDefaultAndChineseStrings() throws Exception {
        Path root = moduleRoot();
        for (String values : new String[]{"values", "values-zh-rCN"}) {
            String strings = read(root.resolve(Path.of("src", "main", "res", values, "strings.xml")));
            assertTrue(values + " missing setting_detail_page", strings.contains("name=\"setting_detail_page\""));
            assertTrue(values + " missing setting_detail_backdrop_slide", strings.contains("name=\"setting_detail_backdrop_slide\""));
            assertTrue(values + " missing setting_detail_episode_file_size", strings.contains("name=\"setting_detail_episode_file_size\""));
        }
    }

    private static String read(Path path) throws Exception {
        return new String(Files.readAllBytes(path), StandardCharsets.UTF_8);
    }

    private static Path moduleRoot() {
        Path moduleRelative = Path.of("src", "main", "java");
        if (Files.exists(moduleRelative)) return Path.of(".");
        return Path.of("app");
    }
}
