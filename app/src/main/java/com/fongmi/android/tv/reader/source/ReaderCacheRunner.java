package com.fongmi.android.tv.reader.source;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.reader.ReaderBook;
import com.fongmi.android.tv.reader.ReaderBookStore;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 整本缓存的执行器与同源排队调度。
 *
 * <p>为什么不放在书架 Activity 里：缓存要能在用户离开书架、甚至一直在看别的书的时候继续跑，
 * 线程池和调度必须独立于页面生命周期。界面只负责读 {@link ReaderCacheSession} 的状态画按钮。</p>
 *
 * <p>调度规则：不同书源各占一条线程同时跑；同一书源同时只跑一本，后来的排在队尾，
 * 前一本结束（成功、失败、被停止）后自动接棒。走 {@link Executors#newCachedThreadPool}
 * 是因为线程数由「书源数」自然决定，不需要也不能设上限。</p>
 */
public final class ReaderCacheRunner {

    /** 非人为中断（断网、单章失败）连续几次没有进展就收手，避免对着同一个坏章节反复刷源站。 */
    private static final int MAX_RETRY = 3;
    private static final long RETRY_DELAY = 5000L;

    private static final ExecutorService POOL = Executors.newCachedThreadPool(r -> {
        Thread thread = new Thread(r, "reader-cache");
        thread.setDaemon(true);
        return thread;
    });

    private ReaderCacheRunner() {
    }

    /**
     * 加入缓存队列：同源空闲则立刻开跑，同源在忙则排队等待（不提示、不需要用户再点一次）。
     *
     * @return {@link ReaderCacheSession#STATE_EXISTS}、{@link ReaderCacheSession#STATE_RUNNING}、
     * {@link ReaderCacheSession#STATE_WAITING}
     */
    public static int enqueue(ReaderBook book) {
        if (book == null || book.id == null) return ReaderCacheSession.STATE_EXISTS;
        int total = book.chapterCount();
        if (total <= 0) total = Math.max(1, book.cachedChapters);
        int state = ReaderCacheSession.enqueue(book.id, book.sourceId, total);
        if (state == ReaderCacheSession.STATE_RUNNING) submit(book.id);
        return state;
    }

    /** 停止：运行中的完成当前章就停，排队中的直接撤掉。 */
    public static void cancel(String bookId) {
        ReaderCacheSession.requestStop(bookId);
    }

    private static void submit(String bookId) {
        POOL.execute(() -> run(bookId));
    }

    private static void run(String bookId) {
        boolean stopped = false;
        String failure = null;
        try {
            ReaderBook book = ReaderBookStore.get().find(bookId);
            if (book == null) return;
            int total = ReaderCacheSession.total(bookId);
            if (total <= 0) total = book.chapterCount();
            int retry = 0;
            int best = -1;
            while (true) {
                int done;
                try {
                    done = LegadoOfflineCache.cacheAll(book, (finished, count) -> {
                        ReaderCacheSession.update(bookId, finished, count);
                        return true;
                    });
                } catch (Throwable e) {
                    done = LegadoOfflineCache.cachedCount(bookId);
                }
                // 用户点了停止：不再续
                if (ReaderCacheSession.stopRequested(bookId)) {
                    stopped = true;
                    return;
                }
                if (done >= total) return;
                // 没跑满说明中途断了（断网 / 某章取不到正文）。非人为中断就自己接着试，
                // 但连续几次都没有进展时收手，避免对着同一个坏章节反复刷源站。
                retry = done > best ? 1 : retry + 1;
                best = Math.max(best, done);
                if (retry > MAX_RETRY) {
                    failure = App.get().getString(R.string.reader_cache_stalled, done, total);
                    return;
                }
                if (!sleep(RETRY_DELAY * retry)) return;
            }
        } catch (Throwable e) {
            failure = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
        } finally {
            // 先取走 sourceId 和进度，finish 之后就查不到了
            String sourceId = ReaderCacheSession.sourceId(bookId);
            int done = ReaderCacheSession.done(bookId);
            int total = ReaderCacheSession.total(bookId);
            // 提示先入队再清任务：轮询发现队列空了就停，提示必须在那之前已经排好，否则会漏掉
            if (stopped) ReaderCacheSession.addNotice(App.get().getString(R.string.reader_cache_stopped, done, total));
            else if (failure != null) ReaderCacheSession.addNotice(App.get().getString(R.string.reader_cache_failed, failure));
            ReaderCacheSession.finish(bookId);
            // 同一书源排队的下一本自动接棒
            String next = ReaderCacheSession.promote(sourceId);
            if (next != null) submit(next);
        }
    }

    private static boolean sleep(long millis) {
        try {
            Thread.sleep(millis);
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }
}
