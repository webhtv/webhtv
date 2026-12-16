package com.fongmi.android.tv.utils;

import com.fongmi.android.tv.bean.Site;

import java.util.List;

public final class SearchScopePolicy {

    private SearchScopePolicy() {
    }

    /**
     * 解析搜索输入页的初始范围：
     * 1. 调用方显式传入 siteKey 时始终限定该站；
     * 2. 默认全站聚合搜索开启时，默认范围为「全部」；
     * 3. 关闭时若当前首页站点存在且允许搜索，则默认范围为「当前站」，否则安全回退「全部」。
     */
    public static boolean shouldDefaultToCurrentSite(String explicitSiteKey, boolean aggregateSearchEnabled, Site homeSite) {
        if (explicitSiteKey != null && !explicitSiteKey.trim().isEmpty()) return true;
        if (aggregateSearchEnabled) return false;
        return homeSite != null && !homeSite.isEmpty() && homeSite.isSearchable();
    }

    public static int countSearchableSites(List<Site> sites) {
        if (sites == null || sites.isEmpty()) return 0;
        int count = 0;
        for (Site site : sites) {
            if (site != null && !site.isHide() && site.isSearchable()) count++;
        }
        return count;
    }

    public static int countVisibleSites(List<Site> sites) {
        if (sites == null || sites.isEmpty()) return 0;
        int count = 0;
        for (Site site : sites) {
            if (site != null && !site.isHide()) count++;
        }
        return count;
    }
}
