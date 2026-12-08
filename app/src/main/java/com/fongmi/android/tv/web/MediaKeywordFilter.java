package com.fongmi.android.tv.web;

import android.text.TextUtils;

import java.util.Locale;

/** 网页端嗅探关键词：空值不限制，# 分隔多个关键词，普通词任一命中即可，! 开头为排除项。 */
public final class MediaKeywordFilter {

    private MediaKeywordFilter() {
    }

    public static String normalize(String filter) {
        return filter == null ? "" : filter.trim();
    }

    /**
     * 关键词规则：用 # 分隔多个条件；普通词命中任意一个即通过；
     * 以 ! 开头的词是排除项，地址包含任意排除词就失败，所有排除项都必须满足。
     */
    public static boolean matches(String url, String filter) {
        if (TextUtils.isEmpty(url)) return false;
        String normalized = normalize(filter);
        if (normalized.isEmpty()) return true;
        String target = url.toLowerCase(Locale.ROOT);
        String[] parts = normalized.split("#");
        // 先跑完所有排除项，任何一条命中就直接失败；再做普通关键词的任一匹配。
        for (String part : parts) {
            String keyword = part == null ? "" : part.trim().toLowerCase(Locale.ROOT);
            if (!keyword.startsWith("!")) continue;
            String excluded = keyword.substring(1).trim();
            if (!excluded.isEmpty() && target.contains(excluded)) return false;
        }
        boolean hasPositive = false;
        for (String part : parts) {
            String keyword = part == null ? "" : part.trim().toLowerCase(Locale.ROOT);
            if (keyword.isEmpty() || keyword.startsWith("!")) continue;
            hasPositive = true;
            if (target.contains(keyword)) return true;
        }
        return !hasPositive;
    }
}
