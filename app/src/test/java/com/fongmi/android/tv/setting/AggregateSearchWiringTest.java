package com.fongmi.android.tv.setting;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.Assert.assertTrue;

public class AggregateSearchWiringTest {

    private static final String[] STRING_KEYS = {
            "setting_aggregate_search",
            "setting_aggregate_search_summary",
            "setting_aggregate_search_scope_all",
            "setting_aggregate_search_scope_current",
            "setting_aggregate_search_mode_merge",
            "setting_aggregate_search_mode_flat",
            "setting_aggregate_search_default_all",
            "setting_aggregate_search_default_all_hint",
            "setting_aggregate_search_merge",
            "setting_aggregate_search_merge_hint",
            "setting_aggregate_search_sites",
            "setting_aggregate_search_sites_count",
            "setting_aggregate_search_sites_empty",
            "search_aggregate_on",
            "search_aggregate_off",
            "search_aggregate_toggle_desc_on",
            "search_aggregate_toggle_desc_off",
            "search_aggregate_source_count",
            "search_aggregate_sources_subtitle",
            "search_aggregate_dialog_close"
    };

    @Test
    public void settingDefaultsPreserveExistingBehavior() throws Exception {
        String setting = read("app/src/main/java/com/fongmi/android/tv/setting/Setting.java");
        assertTrue("default all-site aggregate search must default to true",
                setting.contains("Prefers.getBoolean(\"search_aggregate\", true)"));
        assertTrue("same-title merge must default to false",
                setting.contains("Prefers.getBoolean(\"search_aggregate_merge\", false)"));
    }

    @Test
    public void tvAndMobileWireSettingsScopeMergeAndSourceDialog() throws Exception {
        String tvPersonal = read("app/src/leanback/java/com/fongmi/android/tv/ui/activity/SettingPersonalActivity.java");
        String tvPersonalXml = read("app/src/leanback/res/layout/activity_setting_personal.xml");
        String tvSearch = read("app/src/leanback/java/com/fongmi/android/tv/ui/activity/SearchActivity.java");
        String tvCollect = read("app/src/leanback/java/com/fongmi/android/tv/ui/activity/CollectActivity.java");
        String tvCollectXml = read("app/src/leanback/res/layout/activity_collect.xml");
        String tvSearchAdapter = read("app/src/leanback/java/com/fongmi/android/tv/ui/adapter/SearchAdapter.java");

        assertTrue(tvPersonalXml.contains("android:id=\"@+id/aggregateSearch\""));
        assertTrue(tvPersonal.contains("AggregateSearchDialog.show(this, () -> SiteDialog.create().search().show(this), this::setText)"));
        assertTrue(tvSearch.contains("SearchScopePolicy.shouldDefaultToCurrentSite(getSiteKey(), Setting.isAggregateSearch(), getHome())"));
        assertTrue(tvCollectXml.contains("android:id=\"@+id/aggregateMerge\""));
        assertTrue(tvCollect.contains("SearchResultAggregator.aggregate("));
        assertTrue(tvCollect.contains("AggregateSourceDialog.show(this,"));
        assertTrue(tvSearchAdapter.contains("public void syncSource(List<Vod> updated, int minVisibleCount)"));

        String mbPersonal = read("app/src/mobile/java/com/fongmi/android/tv/ui/fragment/SettingPersonalFragment.java");
        String mbPersonalXml = read("app/src/mobile/res/layout/fragment_setting_personal.xml");
        String mbSearch = read("app/src/mobile/java/com/fongmi/android/tv/ui/fragment/SearchFragment.java");
        String mbCollect = read("app/src/mobile/java/com/fongmi/android/tv/ui/fragment/CollectFragment.java");
        String mbCollectMenu = read("app/src/mobile/res/menu/menu_collect.xml");

        assertTrue(mbPersonalXml.contains("android:id=\"@+id/aggregateSearch\""));
        assertTrue(mbPersonal.contains("AggregateSearchDialog.show(this, () -> SiteDialog.create().search().show(this), this::setText)"));
        assertTrue(mbSearch.contains("SearchScopePolicy.shouldDefaultToCurrentSite(getSiteKey(), Setting.isAggregateSearch(), getHome())"));
        assertTrue(mbCollectMenu.contains("android:id=\"@+id/action_aggregate\""));
        assertTrue(mbCollect.contains("SearchResultAggregator.aggregate("));
        assertTrue(mbCollect.contains("AggregateSourceDialog.show(this,"));

        String sourceRowXml = read("app/src/main/res/layout/adapter_aggregate_source.xml");
        String sourceDialog = read("app/src/main/java/com/fongmi/android/tv/ui/dialog/AggregateSourceDialog.java");
        assertTrue("aggregate source row must not hardcode focusableInTouchMode=true for mobile first-tap",
                !sourceRowXml.contains("focusableInTouchMode=\"true\""));
        assertTrue("aggregate source row must gate focusableInTouchMode by !Util.isMobile()",
                sourceDialog.contains("setFocusableInTouchMode(!Util.isMobile())"));

        String collectChipXml = read("app/src/mobile/res/layout/adapter_collect.xml");
        assertTrue("mobile collect chip must use pill drawable matching home tabs",
                collectChipXml.contains("@drawable/shape_item_round"));
        assertTrue("mobile collect chip must disable extra font padding to avoid bottom descender clipping",
                collectChipXml.contains("android:includeFontPadding=\"false\""));
        assertTrue("mobile collect chip must keep selector_text for wallpaper contrast",
                collectChipXml.contains("@color/selector_text"));

        String aggDialogXml = read("app/src/main/res/layout/dialog_aggregate_search.xml");
        assertTrue("aggregate search toggles must use checkable primary-checked state styling",
                aggDialogXml.contains("android:checkable=\"true\"") && aggDialogXml.contains("@color/dialog_toggle_button_bg"));
    }

    @Test
    public void allThreeStringLocalesDeclareEveryAggregateSearchKey() throws Exception {
        String[] files = {
                "app/src/main/res/values/strings.xml",
                "app/src/main/res/values-zh-rCN/strings.xml",
                "app/src/main/res/values-zh-rTW/strings.xml"
        };
        for (String file : files) {
            String content = read(file);
            for (String key : STRING_KEYS) {
                assertTrue(file + " missing string key " + key, content.contains("name=\"" + key + "\""));
            }
        }
    }

    private static String read(String path) throws Exception {
        Path direct = Path.of(path);
        if (Files.exists(direct)) return Files.readString(direct, StandardCharsets.UTF_8);
        return Files.readString(Path.of("..").resolve(path), StandardCharsets.UTF_8);
    }
}
