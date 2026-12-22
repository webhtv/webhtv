package com.fongmi.android.tv.model;

import com.fongmi.android.tv.Constant;
import com.fongmi.android.tv.api.SiteApi;
import com.fongmi.android.tv.bean.Result;
import com.fongmi.android.tv.bean.Site;
import com.fongmi.android.tv.utils.Task;
import com.github.catvod.utils.Trans;

import java.util.concurrent.Callable;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

public final class SearchTask implements Callable<Result> {

    private final Site site;
    private final String keyword;
    private final boolean quick;
    private final String page;
    private final BooleanSupplier cancelled;
    private volatile boolean started;
    private volatile long execStartMs;

    public SearchTask(Site site, String keyword, boolean quick, String page, BooleanSupplier cancelled) {
        this.keyword = Trans.t2s(false, keyword == null ? "" : keyword);
        this.quick = quick;
        this.page = page;
        this.site = site;
        this.cancelled = cancelled == null ? () -> false : cancelled;
    }

    public static SearchTask create(Site site, String keyword, boolean quick) {
        return new SearchTask(site, keyword, quick, "1", () -> false);
    }

    public static SearchTask create(Site site, String keyword, boolean quick, String page) {
        return new SearchTask(site, keyword, quick, page, () -> false);
    }

    public static SearchTask create(Site site, String keyword, boolean quick, String page, BooleanSupplier cancelled) {
        return new SearchTask(site, keyword, quick, page, cancelled);
    }

    public Site site() {
        return site;
    }

    public String keyword() {
        return keyword;
    }

    public boolean quick() {
        return quick;
    }

    public String page() {
        return page;
    }

    public BooleanSupplier cancelled() {
        return cancelled;
    }

    public boolean hasStarted() {
        return started;
    }

    public long elapsedMillis() {
        long start = execStartMs;
        return start > 0L ? Math.max(0L, System.currentTimeMillis() - start) : 0L;
    }

    @Override
    public Result call() throws Exception {
        if (cancelled.getAsBoolean()) return Result.empty();
        if (quick && !site.isQuickSearch()) return Result.empty();
        execStartMs = System.currentTimeMillis();
        started = true;
        final Object threadLock = new Object();
        final Thread[] running = new Thread[]{Thread.currentThread()};
        ScheduledFuture<?> watchdog = Task.scheduler().schedule(() -> {
            synchronized (threadLock) {
                if (running[0] != null) running[0].interrupt();
            }
        }, Constant.TIMEOUT_SEARCH_SITE, TimeUnit.MILLISECONDS);
        try {
            return SiteApi.searchContent(site, keyword, quick, page);
        } finally {
            watchdog.cancel(false);
            synchronized (threadLock) {
                running[0] = null;
                if (!cancelled.getAsBoolean()) Thread.interrupted();
            }
        }
    }
}
