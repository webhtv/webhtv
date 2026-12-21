package com.fongmi.android.tv.utils;

import com.fongmi.android.tv.bean.Site;
import com.fongmi.android.tv.bean.Vod;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public class SearchResultAggregatorTest {

    @Test
    public void mergesSameTitleAcrossSitesAndKeepsSingleSourceUntouched() {
        Vod a1 = vod("s1", "量子", "101", "庆余年", "", "更新至36集", "2019");
        Vod b1 = vod("s2", "非凡", "202", "慶餘年", "https://img/qyn.jpg", "4K 全集", "");
        Vod single = vod("s3", "暴风", "303", "三体", "https://img/st.jpg", "完结", "2023");

        SearchResultAggregator.Result result = SearchResultAggregator.aggregate(List.of(a1, single, b1), count -> count + "个源");

        assertEquals(2, result.items().size());
        Vod merged = result.items().get(0);
        assertTrue(SearchResultAggregator.isAggregatedId(merged.getId()));
        assertEquals("2个源", merged.getSiteName());
        assertEquals("https://img/qyn.jpg", merged.getPic());
        assertEquals("4K 全集", merged.getRemarks());
        assertEquals("2019", merged.getYear());
        assertEquals(List.of(a1, b1), result.sourceMap().get(merged.getId()));

        assertSame(single, result.items().get(1));
        assertNull(result.sourceMap().get(single.getId()));
    }

    @Test
    public void normalizesSeasonAliasBracketsAndQualitySuffixes() {
        Vod s1 = vod("a", "站A", "1", "庆余年 第二季 [4K]", "https://img/1.jpg", "HD", "");
        Vod s2 = vod("b", "站B", "2", "慶餘年 第2季（粤语）", "https://img/2.jpg", "粤语", "");
        Vod s3 = vod("c", "站C", "3", "庆余年 S02 国语版 1080P", "https://img/3.jpg", "1080P", "");
        Vod season1 = vod("d", "站D", "4", "庆余年 第一季", "https://img/4.jpg", "完结", "");

        SearchResultAggregator.Result result = SearchResultAggregator.aggregate(List.of(s1, s2, s3, season1), count -> count + "个源");

        assertEquals(2, result.items().size());
        assertEquals("3个源", result.items().get(0).getSiteName());
        assertEquals(3, result.sourceMap().get(result.items().get(0).getId()).size());
        assertSame(season1, result.items().get(1));
    }

    @Test
    public void stripsAliasParenthesesButPreservesEditionAndSeasonMarkers() {
        Vod alias = vod("a", "站A", "1", "庆余年，全世界都以为我是废物太子（庆余年之大凉太子爷）", "https://img/a.jpg", "HD", "");
        Vod clean = vod("b", "站B", "2", "庆余年，全世界都以为我是废物太子", "https://img/b.jpg", "HD", "");
        Vod movie = vod("c", "站C", "3", "鬼灭之刃（剧场版）", "https://img/c.jpg", "HD", "");
        Vod special = vod("d", "站D", "4", "鬼灭之刃（特别篇）", "https://img/d.jpg", "HD", "");
        Vod main = vod("e", "站E", "5", "鬼灭之刃", "https://img/e.jpg", "HD", "");

        SearchResultAggregator.Result result = SearchResultAggregator.aggregate(List.of(alias, clean, movie, special, main), count -> count + "个源");

        assertEquals(4, result.items().size());
        assertEquals("2个源", result.items().get(0).getSiteName());
        assertEquals("庆余年，全世界都以为我是废物太子", result.items().get(0).getName());
        assertSame(movie, result.items().get(1));
        assertSame(special, result.items().get(2));
        assertSame(main, result.items().get(3));
    }

    @Test
    public void separatesConflictingYearsWhileMergingUnknownYearWithSingleKnownYear() {
        Vod oldLion = vod("a", "站A", "1", "狮子王", "https://img/1994.jpg", "HD", "1994");
        Vod newLion = vod("b", "站B", "2", "狮子王", "https://img/2019.jpg", "4K", "2019");
        Vod oldLion2 = vod("c", "站C", "3", "狮子王(1994)", "https://img/1994c.jpg", "蓝光", "");
        Vod unknownLion = vod("d", "站D", "4", "狮子王", "https://img/u.jpg", "HD", "");

        SearchResultAggregator.Result result = SearchResultAggregator.aggregate(List.of(oldLion, newLion, oldLion2, unknownLion), count -> count + "个源");

        assertEquals(3, result.items().size());
        assertEquals("2个源", result.items().get(0).getSiteName());
        assertEquals("1994", result.items().get(0).getYear());
        assertSame(newLion, result.items().get(1));
        assertSame(unknownLion, result.items().get(2));
    }

    @Test
    public void extractsYearBeforeTrailingQualityNoiseAndKeepsNumericTitleIntact() {
        Vod withNoise = vod("a", "站A", "1", "唐朝诡事录 2024 4K", "https://img/1.jpg", "", "");
        Vod withField = vod("b", "站B", "2", "唐朝诡事录", "https://img/2.jpg", "全集", "2024");
        Vod movie2012a = vod("c", "站C", "3", "2012", "https://img/3.jpg", "HD", "2009");
        Vod movie2012b = vod("d", "站D", "4", "2012", "https://img/4.jpg", "4K", "2009");

        assertEquals("2024", SearchResultAggregator.extractYear(withNoise));
        assertEquals("2012", SearchResultAggregator.normalizeTitle("2012"));

        SearchResultAggregator.Result result = SearchResultAggregator.aggregate(List.of(withNoise, withField, movie2012a, movie2012b), count -> count + "个源");
        assertEquals(2, result.items().size());
        assertEquals("2个源", result.items().get(0).getSiteName());
        assertEquals("2个源", result.items().get(1).getSiteName());
    }

    @Test
    public void keepsFoldersAndActionsUnmergedAndDeduplicatesExactRepeats() {
        Vod folder1 = folderVod("s1", "云盘A", "f1", "庆余年合集");
        Vod folder2 = folderVod("s2", "云盘B", "f2", "庆余年合集");
        Vod dup1 = vod("s1", "站1", "id1", "庆余年", "https://img/1.jpg", "HD", "2019");
        Vod dup2 = vod("s1", "站1", "id1", "庆余年", "https://img/1.jpg", "HD", "2019");

        SearchResultAggregator.Result result = SearchResultAggregator.aggregate(List.of(folder1, folder2, dup1, dup2), count -> count + "个源");

        assertEquals(3, result.items().size());
        assertSame(folder1, result.items().get(0));
        assertSame(folder2, result.items().get(1));
        assertSame(dup1, result.items().get(2));
    }

    @Test
    public void streamingUpdatePreservesStableItemIdentityWhileDetectingBadgeCountChange() {
        Vod a = vod("s1", "站1", "1", "庆余年", "https://img/1.jpg", "HD", "2019");
        Vod b = vod("s2", "站2", "2", "庆余年", "https://img/2.jpg", "4K", "2019");
        Vod c = vod("s3", "站3", "3", "庆余年", "https://img/3.jpg", "蓝光", "2019");

        Vod twoSources = SearchResultAggregator.aggregate(List.of(a, b), count -> count + "个源").items().get(0);
        Vod threeSources = SearchResultAggregator.aggregate(List.of(a, b, c), count -> count + "个源").items().get(0);

        assertTrue("stable group id keeps card identity across streaming updates", twoSources.isSameItem(threeSources));
        assertFalse("source count growth must trigger in-place content rebind", twoSources.isSameContent(threeSources));
        assertNotNull(threeSources.getSite());
        assertEquals("3个源", threeSources.getSiteName());
    }

    private static Vod vod(String siteKey, String siteName, String id, String name, String pic, String remarks, String year) {
        Site site = Site.get(siteKey, siteName);
        return new Vod() {
            @Override public String getId() { return id; }
            @Override public String getName() { return name; }
            @Override public String getPic() { return pic; }
            @Override public String getRemarks() { return remarks; }
            @Override public String getYear() { return year; }
            @Override public Site getSite() { return site; }
            @Override public String getSiteKey() { return siteKey; }
            @Override public String getSiteName() { return siteName; }
            @Override public boolean isFolder() { return false; }
            @Override public boolean isAction() { return false; }
        };
    }

    private static Vod folderVod(String siteKey, String siteName, String id, String name) {
        Site site = Site.get(siteKey, siteName);
        return new Vod() {
            @Override public String getId() { return id; }
            @Override public String getName() { return name; }
            @Override public String getPic() { return ""; }
            @Override public String getRemarks() { return ""; }
            @Override public String getYear() { return ""; }
            @Override public Site getSite() { return site; }
            @Override public String getSiteKey() { return siteKey; }
            @Override public String getSiteName() { return siteName; }
            @Override public boolean isFolder() { return true; }
            @Override public boolean isAction() { return false; }
        };
    }
}
