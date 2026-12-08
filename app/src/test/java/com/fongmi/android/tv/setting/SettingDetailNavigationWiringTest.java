package com.fongmi.android.tv.setting;

import org.junit.Test;
import org.w3c.dom.Element;

import javax.xml.parsers.DocumentBuilderFactory;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.Assert.assertEquals;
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
            assertTrue(tmdbSource.contains("MetadataPreferences.isWikidataEnabled()"));
            assertTrue(tmdbSource.contains("MetadataPreferences.setWikidataEnabled("));
            assertTrue(tmdbSource.contains("mBinding.metadataWikidata.setVisibility(enabled ? View.VISIBLE : View.GONE)"));
            assertTrue(tmdbSource.contains("mBinding.metadataFieldRules.setOnClickListener("));
            assertTrue(tmdbSource.contains("MetadataFieldRulesDialog.show("));
            assertTrue(tmdbSource.contains("mBinding.metadataTerms.setOnClickListener("));
            for (String removed : new String[]{"metadataDouban", "metadataBangumi", "metadataImdb", "setSourceEnabled(", "setImdbEnabled("})
                assertFalse("Obsolete source switch: " + removed, tmdbSource.contains(removed));
            assertFalse(tmdbSource.contains("metadataFieldRules.setVisibility"));
            assertFalse(tmdbSource.contains("metadataFieldRules.setEnabled"));
            int masterStart = tmdbSource.indexOf("private void setMetadataEnabled(View view)");
            assertTrue("Master handler is missing", masterStart >= 0);
            int masterEnd = tmdbSource.indexOf("\n    }", masterStart);
            assertTrue("Master handler must terminate", masterEnd > masterStart);
            String master = tmdbSource.substring(masterStart, masterEnd);
            assertFalse("Master must preserve saved field rules", master.contains("setFieldRules"));
            assertFalse("Master must not reset saved field rules", master.contains("resetFieldRules"));
            assertFalse("Master must preserve Wikidata preference", master.contains("setWikidataEnabled"));
            assertFalse("Master must not write legacy TMDB preferences", master.contains("Setting."));
            for (String control : new String[]{"metadataEnabled", "metadataWikidata"}) {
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
            assertTrue(layout.contains("@+id/metadataFieldRules"));
            assertTrue(layout.contains("@+id/metadataWikidata"));
            assertTrue(layout.contains("@+id/metadataTerms"));
            for (String removed : new String[]{"metadataDouban", "metadataBangumi", "metadataImdb"})
                assertFalse("Obsolete source row: " + removed, layout.contains("@+id/" + removed));
            int previous = -1;
            for (String row : new String[]{"metadataEnabled", "metadataFieldRules", "metadataWikidata", "metadataTerms", "tmdbSource"}) {
                int position = layout.indexOf("@+id/" + row + "\"");
                assertTrue("Incorrect settings order: " + row, position > previous);
                previous = position;
            }
            assertTrue(layout.contains("@+id/metadataPrivacyHint"));
            assertTrue(layout.contains("@+id/tmdbSource"));
            assertTrue(layout.contains("@+id/tmdbMatchMode"));
            assertTrue(layout.contains("@+id/historyAggregation"));
        }

        var tvDocument = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(
                root.resolve(Path.of("src", "leanback", "res", "layout", "activity_setting_tmdb.xml")).toFile());
        String[] focusOrder = {"metadataEnabled", "metadataFieldRules", "metadataWikidata", "metadataTerms", "tmdbSource", "tmdbMatchMode", "historyAggregation"};
        for (int i = 0; i < focusOrder.length; i++) {
            Element row = element(tvDocument, focusOrder[i]);
            assertEquals(focusOrder[i], "true", row.getAttribute("android:focusable"));
            assertEquals(focusOrder[i], "@id/" + focusOrder[Math.max(0, i - 1)], row.getAttribute("android:nextFocusUp"));
            assertEquals(focusOrder[i], "@id/" + focusOrder[Math.min(focusOrder.length - 1, i + 1)], row.getAttribute("android:nextFocusDown"));
        }
        assertFalse("Mobile must not force D-pad focus navigation", mobileLayout.contains("android:nextFocus"));
        String mobileSource = read(root.resolve(Path.of("src", "mobile", "java", "com", "fongmi", "android", "tv", "ui", "fragment", "SettingTmdbFragment.java")));
        assertFalse("Mobile must not force D-pad focus navigation", mobileSource.contains("setNextFocus"));

        for (String values : new String[]{"values", "values-zh-rCN"}) {
            String metaStrings = read(root.resolve(Path.of("src", "main", "res", values, "metadata_settings.xml")));
            for (String key : new String[]{
                    "setting_metadata",
                    "setting_metadata_group_online",
                    "setting_metadata_enabled",
                    "setting_metadata_group_supplemental",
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

    private static Element element(org.w3c.dom.Document document, String id) {
        var elements = document.getElementsByTagName("*");
        for (int i = 0; i < elements.getLength(); i++) {
            Element element = (Element) elements.item(i);
            if (element.getAttribute("android:id").equals("@+id/" + id)) return element;
        }
        throw new AssertionError("Missing settings row: " + id);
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
