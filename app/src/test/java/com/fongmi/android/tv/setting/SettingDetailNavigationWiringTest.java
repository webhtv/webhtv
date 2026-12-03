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
        assertTrue(leanbackTmdb.contains("mBinding.tmdbSource.requestFocus()"));

        for (String tmdbSource : new String[]{mobileTmdb, leanbackTmdb}) {
            assertTrue(tmdbSource.contains("TmdbSourceDialog"));
            assertTrue(tmdbSource.contains("getTmdbMatchMode"));
            assertTrue(tmdbSource.contains("isHistoryAggregationByTmdb"));
            assertFalse(tmdbSource.contains("putDetailOpenMode"));
            assertFalse(tmdbSource.contains("putTmdbDetailStyle"));
            assertFalse(tmdbSource.contains("putDetailThemeMode"));
            assertFalse(tmdbSource.contains("putTmdbDetailBackdropSlide"));
            assertFalse(tmdbSource.contains("putTmdbEpisodeFileSize"));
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
