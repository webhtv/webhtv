package com.fongmi.android.tv.ui.helper;

import com.fongmi.android.tv.metadata.DetailMetadata.Source;
import com.fongmi.android.tv.metadata.MetadataPeople.Work;

import org.junit.Test;

import static org.junit.Assert.*;

public class MetadataWorkFiltersTest {
    @Test public void doubanUsesExplicitTypesAndAllRecognizedRoles() {
        Work both = work(Source.DOUBAN, "TV", "演员（饰 电影导演） / 导演");
        assertTrue(MetadataWorkFilters.matches(both, "tv"));
        assertTrue(MetadataWorkFilters.matches(both, "cast"));
        assertTrue(MetadataWorkFilters.matches(both, "director"));
        assertTrue(MetadataWorkFilters.matches(both, "crew"));
        assertFalse(MetadataWorkFilters.matches(both, "movie"));
        assertTrue(MetadataWorkFilters.matches(work(Source.DOUBAN, "movie", ""), "movie"));
        assertTrue(MetadataWorkFilters.matches(work(Source.DOUBAN, "tv_show", ""), "tv"));
    }

    @Test public void unfamiliarMetadataAndCharacterNamesDoNotBecomeRoles() {
        Work unknown = work(Source.DOUBAN, "documentary", "出演者（演员） / 音乐鉴赏");
        assertTrue(MetadataWorkFilters.matches(unknown, "all"));
        for (String filter : new String[]{"movie", "tv", "cast", "director", "crew", "anime"}) {
            assertFalse(filter, MetadataWorkFilters.matches(unknown, filter));
        }
        assertFalse(MetadataWorkFilters.matches(work(Source.DOUBAN, "movie", "演员（饰 导演）"), "director"));
        assertFalse(MetadataWorkFilters.matches(work(Source.DOUBAN, "movie", "副导演"), "director"));
    }

    @Test public void bangumiDoesNotTreatSubjectTypesAsMovieOrTv() {
        String[] types = {"1", "2", "3", "4", "6"};
        String[] filters = {"book", "anime", "music", "game", "live_action"};
        for (int i = 0; i < types.length; i++) {
            Work item = work(Source.BANGUMI, types[i], "");
            assertTrue(MetadataWorkFilters.matches(item, filters[i]));
            assertFalse(MetadataWorkFilters.matches(item, "movie"));
            assertFalse(MetadataWorkFilters.matches(item, "tv"));
        }
        assertFalse(MetadataWorkFilters.matches(work(Source.BANGUMI, "5", ""), "live_action"));
    }

    @Test public void bangumiUsesStaffNotDisplayTextOrEpisodeNotes() {
        Work credited = new Work(Source.BANGUMI, "7", "2", "Title", "", 0, "", "原作 / 1-3", "原作");
        assertTrue(MetadataWorkFilters.matches(credited, "crew"));
        assertTrue(MetadataWorkFilters.matches(credited, "original_creator"));
        assertFalse(MetadataWorkFilters.matches(work(Source.DOUBAN, "movie", "原作"), "original_creator"));
        Work episodeOnly = new Work(Source.BANGUMI, "8", "2", "Title", "", 0, "", "导演", "");
        assertFalse(MetadataWorkFilters.matches(episodeOnly, "director"));
        assertFalse(MetadataWorkFilters.matches(episodeOnly, "crew"));
    }

    @Test public void selectedCountAgreesWithFilteredWorksAndAllPreservesUnknown() {
        Work match = work(Source.DOUBAN, "movie", "演员");
        Work unknown = work(Source.DOUBAN, "unknown", "");
        var works = java.util.List.of(match, unknown);
        assertEquals(1, MetadataWorkFilters.count(works, "movie"));
        assertEquals(java.util.List.of(match), MetadataWorkFilters.filter(works, "movie"));
        assertEquals(2, MetadataWorkFilters.count(works, "all"));
        assertEquals(works, MetadataWorkFilters.filter(works, "all"));
    }

    private static Work work(Source source, String type, String role) {
        return new Work(source, "7", type, "Title", "", 0, "", role);
    }
}
