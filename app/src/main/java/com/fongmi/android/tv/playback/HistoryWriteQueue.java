package com.fongmi.android.tv.playback;

import com.github.catvod.crawler.SpiderDebug;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * Dedicated single-thread FIFO executor for asynchronous history persistence.
 *
 * <p>Keeps UI threads off {@link TmdbSeasonProgressStore}'s transaction lock while preserving
 * submission order so earlier snapshots cannot overwrite newer progress.</p>
 */
public final class HistoryWriteQueue {

    private static final ExecutorService DEFAULT_EXECUTOR = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "history-writer");
        thread.setDaemon(true);
        return thread;
    });
    private static volatile Executor executor = DEFAULT_EXECUTOR;

    private HistoryWriteQueue() {
    }

    public static void execute(Runnable task) {
        if (task == null) return;
        executor.execute(() -> {
            try {
                task.run();
            } catch (Throwable error) {
                try {
                    SpiderDebug.log("history-write", error);
                } catch (Throwable ignored) {
                }
            }
        });
    }

    static Executor setExecutorForTest(Executor replacement) {
        Executor previous = executor;
        executor = replacement == null ? DEFAULT_EXECUTOR : replacement;
        return previous;
    }

    static void resetExecutorForTest() {
        executor = DEFAULT_EXECUTOR;
    }

    static boolean awaitIdleForTest(long timeoutMs) throws InterruptedException {
        CountDownLatch latch = new CountDownLatch(1);
        DEFAULT_EXECUTOR.execute(latch::countDown);
        return latch.await(timeoutMs, TimeUnit.MILLISECONDS);
    }
}
