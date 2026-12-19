package com.fongmi.android.tv.utils;

import com.fongmi.android.tv.bean.Site;

import org.junit.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class SearchScopePolicyTest {

    @Test
    public void explicitSiteKeyAlwaysDefaultsToCurrentSite() {
        Site searchable = site("home", "首页", 1, 0);
        assertTrue(SearchScopePolicy.shouldDefaultToCurrentSite("explicit", true, searchable));
        assertTrue(SearchScopePolicy.shouldDefaultToCurrentSite("explicit", false, null));
    }

    @Test
    public void aggregateSearchEnabledDefaultsToAllSites() {
        Site searchable = site("home", "首页", 1, 0);
        assertFalse(SearchScopePolicy.shouldDefaultToCurrentSite("", true, searchable));
        assertFalse(SearchScopePolicy.shouldDefaultToCurrentSite(null, true, searchable));
    }

    @Test
    public void aggregateSearchDisabledDefaultsToCurrentOnlyWhenHomeIsSearchable() {
        Site searchable = site("home", "首页", 1, 0);
        Site disabled = site("home", "首页", 0, 0);
        Site userOff = site("home", "首页", 2, 0);
        Site empty = site("", "", 1, 0);

        assertTrue(SearchScopePolicy.shouldDefaultToCurrentSite("", false, searchable));
        assertFalse(SearchScopePolicy.shouldDefaultToCurrentSite("", false, disabled));
        assertFalse(SearchScopePolicy.shouldDefaultToCurrentSite("", false, userOff));
        assertFalse(SearchScopePolicy.shouldDefaultToCurrentSite("", false, empty));
        assertFalse(SearchScopePolicy.shouldDefaultToCurrentSite("", false, null));
    }

    @Test
    public void countsOnlyVisibleAndSearchableSites() {
        List<Site> sites = Arrays.asList(
                site("a", "A", 1, 0),
                site("b", "B", 2, 0),
                site("c", "C", 0, 0),
                site("d", "D", 1, 1),
                null
        );

        assertEquals(3, SearchScopePolicy.countVisibleSites(sites));
        assertEquals(1, SearchScopePolicy.countSearchableSites(sites));
    }

    private static Site site(String key, String name, int searchable, int hide) {
        return new Site() {
            @Override public String getKey() { return key; }
            @Override public String getName() { return name; }
            @Override public boolean isEmpty() { return key.isEmpty() && name.isEmpty(); }
            @Override public boolean isSearchable() { return searchable == 1; }
            @Override public boolean isHide() { return hide == 1; }
        };
    }
}
