package com.fongmi.android.tv.model;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import androidx.lifecycle.Observer;

import com.fongmi.android.tv.bean.Result;
import com.fongmi.android.tv.exception.ExtractException;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class SiteViewModelPlayerSwitchTest {

    private static class QueuedMainSiteViewModel extends SiteViewModel {
        final Queue<Runnable> mainQueue = new ConcurrentLinkedQueue<>();
        final AtomicInteger stopSourceCalls = new AtomicInteger(0);
        volatile CountDownLatch enqueuedLatch;

        QueuedMainSiteViewModel(int expectedPosts) {
            this.enqueuedLatch = new CountDownLatch(expectedPosts);
        }

        void resetLatch(int expectedPosts) {
            this.enqueuedLatch = new CountDownLatch(expectedPosts);
        }

        @Override
        protected void postToMain(Runnable action) {
            mainQueue.add(action);
            CountDownLatch latch = enqueuedLatch;
            if (latch != null) latch.countDown();
        }

        @Override
        protected void stopSource() {
            stopSourceCalls.incrementAndGet();
        }

        void drainMainQueue() {
            Runnable r;
            while ((r = mainQueue.poll()) != null) r.run();
        }
    }

    @Test
    public void sameInstancePlayerSwitchDropsStaleResultDeliversNewAndStopsSourceOnlyWhenActive() throws Exception {
        QueuedMainSiteViewModel vm = new QueuedMainSiteViewModel(1);
        List<Result> observed = new ArrayList<>();
        Observer<Result> observer = observed::add;
        vm.getPlayer().observeForever(observer);

        try {
            // Calling stopPlayer before any player task was started must NOT trigger Source.get().stop() (H4).
            vm.stopPlayer();
            assertEquals("stopSource must not run before any player task was started", 0, vm.stopSourceCalls.get());

            Result resultA = Result.fromJson("{\"url\":\"https://stream-a.example/play.m3u8\"}");
            vm.submitPlayerTaskForTest(() -> resultA);
            int idA = vm.getCurrentPlayerTaskId();

            assertTrue("Source A delivery should be queued on main thread", vm.enqueuedLatch.await(3, TimeUnit.SECONDS));
            assertEquals("Nothing should be delivered before main queue drains", 0, observed.size());

            // User switches source on the SAME SiteViewModel instance before queued delivery runs.
            vm.stopPlayer();
            assertEquals("stopSource should fire once after an active player task", 1, vm.stopSourceCalls.get());

            // Second redundant stopPlayer (e.g. from detailContent right after getDetail(Vod)) must not double-stop.
            vm.stopPlayer();
            assertEquals("Redundant stopPlayer should not invoke stopSource twice", 1, vm.stopSourceCalls.get());

            // Drain queued main-thread delivery for Source A -> dropped!
            vm.drainMainQueue();
            assertEquals("Stale Source A result must NOT be delivered after stopPlayer()", 0, observed.size());
            assertNull("Active player value must remain null after stopPlayer()", vm.getActivePlayerValue());

            // Now submit Source B on the SAME SiteViewModel instance -> must advance taskId and deliver cleanly.
            vm.resetLatch(1);
            Result resultB = Result.fromJson("{\"url\":\"https://stream-b.example/play.m3u8\"}");
            vm.submitPlayerTaskForTest(() -> resultB);
            int idB = vm.getCurrentPlayerTaskId();
            assertTrue("Task id must advance across same-instance switch", idB > idA);

            assertTrue(vm.enqueuedLatch.await(3, TimeUnit.SECONDS));
            vm.drainMainQueue();
            assertEquals(1, observed.size());
            assertEquals("https://stream-b.example/play.m3u8", observed.get(0).getUrl().v());
            assertEquals(resultB, vm.getActivePlayerValue());
        } finally {
            vm.getPlayer().removeObserver(observer);
            vm.onCleared();
        }
    }

    @Test
    public void queuedOldPlayerExtractAndGenericErrorsAreDroppedAfterStopPlayer() throws Exception {
        QueuedMainSiteViewModel vm = new QueuedMainSiteViewModel(1);
        List<Result> observed = new ArrayList<>();
        Observer<Result> observer = observed::add;
        vm.getPlayer().observeForever(observer);

        try {
            vm.submitPlayerTaskForTest(() -> {
                throw new ExtractException("stale source A parse error");
            });

            assertTrue("Stale error delivery should be queued on main thread", vm.enqueuedLatch.await(3, TimeUnit.SECONDS));
            vm.stopPlayer();
            vm.drainMainQueue();
            assertEquals("Stale ExtractException error must NOT be delivered", 0, observed.size());
            assertNull(vm.getActivePlayerValue());

            vm.resetLatch(1);
            vm.submitPlayerTaskForTest(() -> {
                throw new IllegalStateException("stale generic failure");
            });
            assertTrue(vm.enqueuedLatch.await(3, TimeUnit.SECONDS));
            vm.stopPlayer();
            vm.drainMainQueue();
            assertEquals("Stale generic failure must NOT be delivered", 0, observed.size());
            assertNull(vm.getActivePlayerValue());
        } finally {
            vm.getPlayer().removeObserver(observer);
            vm.onCleared();
        }
    }

    @Test
    public void searchProgressIsMonotonicAndDroppedAfterStopSearch() {
        QueuedMainSiteViewModel vm = new QueuedMainSiteViewModel(0);
        List<SearchProgress> events = new ArrayList<>();
        Observer<SearchProgress> observer = events::add;
        vm.getSearchProgress().observeForever(observer);

        try {
            int epoch1 = vm.stopSearch();
            AtomicInteger completed = new AtomicInteger(0);
            vm.postSearchProgressStart(epoch1, 2);
            // Both worker threads increment before main queue drains: neither runnable can regress finished from true -> false.
            vm.postSearchProgress(epoch1, completed, 2);
            vm.postSearchProgress(epoch1, completed, 2);
            vm.drainMainQueue();

            assertEquals(3, events.size());
            assertEquals(0, events.get(0).current());
            assertFalse(events.get(0).finished());
            assertTrue("Progress must be monotonic", events.get(1).current() <= events.get(2).current());
            assertEquals(2, events.get(2).current());
            assertTrue("Final progress must be finished=true", events.get(2).finished());

            // Queued start/progress from an invalidated epoch must be completely dropped.
            int epoch2 = vm.stopSearch();
            vm.postSearchProgressStart(epoch2, 5);
            vm.stopSearch(); // invalidate before main queue drains
            int countBefore = events.size();
            vm.drainMainQueue();
            assertEquals("Cancelled search start must not deliver", countBefore, events.size());
        } finally {
            vm.getSearchProgress().removeObserver(observer);
            vm.onCleared();
        }
    }
}
