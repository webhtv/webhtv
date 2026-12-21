package com.fongmi.android.tv.model;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.player.Source;
import com.fongmi.android.tv.player.extractor.Thunder;
import com.google.common.util.concurrent.ListenableFuture;

import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;
import org.robolectric.shadows.ShadowLooper;

import java.lang.reflect.Field;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * 播放页销毁会清掉 ViewModel，而宿主在销毁后仍可能发起请求：
 * 播放页的 onRefresh()/自动选集、短剧队列的下一条预取、阅读器章节切换都会走到
 * {@link SiteViewModel} 的提交入口。此前这些提交会命中 shutdownNow() 后的单线程池并抛
 * {@code RejectedExecutionException: Task rejected from ThreadPoolExecutor [Terminated, ...]}，
 * 异常顺着宿主的 UI 线程冒出去直接打崩 App。
 *
 * <p>因此 onCleared() 之后的提交必须统一降级为「本次请求作废」，而不是把异常留给宿主。</p>
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = SiteViewModelSubmitAfterClearTest.TestApp.class)
@LooperMode(LooperMode.Mode.PAUSED)
public class SiteViewModelSubmitAfterClearTest {

    public static class TestApp extends App {
        @Override public void onCreate() { }
    }

    @After
    public void restoreRuntimeState() {
        Source.get().stop();
    }

    @Test
    public void foregroundEntriesAfterClearDoNotThrow() {
        SiteViewModel model = new SiteViewModel();
        model.onCleared();

        model.playerContent("key", "flag", "episode");
        model.playerContent("key", "flag", "episode", 0);
        model.homeContent();
        model.categoryContent("key", "tid", "1", false, null);
        model.detailContent("key", "id");
        model.action("key", "act");
        model.searchContent(List.<com.fongmi.android.tv.bean.Site>of(), "keyword", true);
    }

    @Test
    public void isolatedResolverAfterClearReturnsCancelledFuture() {
        SiteViewModel model = new SiteViewModel();
        model.onCleared();

        ListenableFuture<?> future = model.playerContentIsolated("key", "flag", "episode", 0, null, null);

        assertNotNull(future);
        assertTrue("清理后的隔离取流必须直接作废", future.isCancelled());

        model.playerContentIsolated("key", "flag", "episode", 0, null, null);
        model.cancelPlayerContentIsolated();
        model.stopSearch();
    }

    @Test
    public void lateForegroundRequestAfterClearIsDroppedInsteadOfDelivered() {
        SiteViewModel model = new SiteViewModel();
        model.onCleared();

        model.playerContent("key", "flag", "episode");

        assertNull("已清理的 ViewModel 不应再向播放 LiveData 投递结果", model.getPlayer().getValue());
        assertNull(model.getResult().getValue());
        assertNull(model.getAction().getValue());
    }

    @Test
    public void canceledWorkerRequestCannotStealSourceWhenMainQueueDrains() throws Exception {
        for (boolean clear : new boolean[]{false, true}) {
            SiteViewModel model = new SiteViewModel();
            Thunder.Request active = Source.get().begin();
            try {
                FutureTask<Void> submit = new FutureTask<>(() -> {
                    model.playerContent("key", "flag", "episode", 0);
                    return null;
                });
                Thread worker = new Thread(submit, "worker-submit");
                worker.start();
                submit.get(5, TimeUnit.SECONDS);
                worker.join(TimeUnit.SECONDS.toMillis(5));
                assertTrue("后台线程只应排队，不能抢占播放来源", Source.get().isCurrent(active));
                if (clear) model.onCleared();
                else model.cancelPlayerContent();
                ShadowLooper.idleMainLooper();
                assertTrue("主线程排空后仍不得执行已取消的旧请求", Source.get().isCurrent(active));
                assertNull(model.getPlayer().getValue());
            } finally {
                model.onCleared();
                Source.get().cancel(active);
            }
        }
    }

    @Test
    public void shutDownExecutorBeforeClearFlagDoesNotClobberActiveSource() throws Exception {
        SiteViewModel model = new SiteViewModel();
        Field executorField = SiteViewModel.class.getDeclaredField("playerExecutor");
        executorField.setAccessible(true);
        ((ExecutorService) executorField.get(model)).shutdownNow();

        Thunder.Request active = Source.get().begin();
        try {
            model.playerContent("key", "flag", "episode", 0);
            assertTrue("已终止的 playerExecutor 不应抢占并取消外部活跃的 Source 请求", Source.get().isCurrent(active));
            assertNull(model.getPlayer().getValue());
        } finally {
            Source.get().cancel(active);
            model.onCleared();
        }
    }

    /** 覆盖「检查通过后池才被关闭」的竞态：try/catch 兜底必须生效，异常不得逃逸。 */
    @Test
    public void concurrentSubmitDuringClearNeverPropagatesRejection() throws Exception {
        AtomicReference<Throwable> escaped = new AtomicReference<>();
        for (int round = 0; round < 200 && escaped.get() == null; round++) {
            SiteViewModel model = new SiteViewModel();
            CountDownLatch start = new CountDownLatch(1);
            Thread submitter = new Thread(() -> {
                try {
                    start.await();
                    for (int i = 0; i < 50; i++) {
                        model.playerContent("key", "flag", "episode");
                        model.playerContentIsolated("key", "flag", "episode", 0, null, null);
                    }
                } catch (Throwable e) {
                    escaped.compareAndSet(null, e);
                }
            }, "submit-during-clear");
            submitter.setDaemon(true);
            submitter.start();
            start.countDown();
            model.onCleared();
            submitter.join(TimeUnit.SECONDS.toMillis(10));
            assertFalse("提交线程必须正常退出", submitter.isAlive());
            ShadowLooper.idleMainLooper();
        }
        Throwable error = escaped.get();
        assertNull(error == null ? null : String.valueOf(error) + "\n" + firstFrame(error), error);
    }

    private static String firstFrame(Throwable error) {
        StackTraceElement[] frames = error.getStackTrace();
        return frames.length == 0 ? "" : frames[0].toString();
    }
}
