package com.fongmi.android.tv.model;

import com.fongmi.android.tv.api.SiteApi;
import com.fongmi.android.tv.bean.Result;
import com.fongmi.android.tv.bean.Site;
import com.github.catvod.utils.Trans;

import java.util.concurrent.Callable;
import java.util.function.BooleanSupplier;

public record SearchTask(Site site, String keyword, boolean quick, String page, BooleanSupplier cancelled) implements Callable<Result> {

    public SearchTask(Site site, String keyword, boolean quick, String page, BooleanSupplier cancelled) {
        this.keyword = Trans.t2s(keyword);
        this.quick = quick;
        this.page = page;
        this.site = site;
        this.cancelled = cancelled;
    }

    public static SearchTask create(Site site, String keyword, boolean quick) {
        return new SearchTask(site, keyword, quick, "1", () -> false);
    }

    public static SearchTask create(Site site, String keyword, boolean quick, String page) {
        return new SearchTask(site, keyword, quick, page, () -> false);
    }

    public static SearchTask create(Site site, String keyword, boolean quick, String page, BooleanSupplier cancelled) {
        return new SearchTask(site, keyword, quick, page, cancelled == null ? () -> false : cancelled);
    }

    @Override
    public Result call() throws Exception {
        if (cancelled.getAsBoolean()) return Result.empty();
        if (quick && !site.isQuickSearch()) return Result.empty();
        return SiteApi.searchContent(site, keyword, quick, page);
    }
}
