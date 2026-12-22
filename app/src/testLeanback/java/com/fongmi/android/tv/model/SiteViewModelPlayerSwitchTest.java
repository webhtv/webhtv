package com.fongmi.android.tv.model;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import android.net.Uri;

import androidx.lifecycle.Observer;
import androidx.lifecycle.MutableLiveData;

import com.fongmi.android.tv.bean.Result;
import com.fongmi.android.tv.bean.Site;
import com.fongmi.android.tv.exception.ExtractException;
import com.fongmi.android.tv.player.Source;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.Collections;
import java.util.concurrent.Callable;
import java.util.concurrent.CancellationException;
import java.util.function.Consumer;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class SiteViewModelPlayerSwitchTest {

    private static class QueuedMainSiteViewModel extends SiteViewModel {
        final Queue<Runnable> mainQueue = new ConcurrentLinkedQueue<>();
        final AtomicInteger stopSourceCalls = new AtomicInteger(0);
        volatile CountDownLatch stopSourceLatch = new CountDownLatch(0);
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
        protected boolean stopSource(long owner) {
            stopSourceCalls.incrementAndGet();
            stopSourceLatch.countDown();
            return true;
        }

        void expectStopSourceCall() {
            stopSourceLatch = new CountDownLatch(1);
        }

        boolean awaitStopSourceCall() throws InterruptedException {
            return stopSourceLatch.await(3, TimeUnit.SECONDS);
        }

        void drainMainQueue() {
            Runnable r;
            while ((r = mainQueue.poll()) != null) r.run();
        }
    }

    private static class FakeExtractor implements Source.Extractor {
        final AtomicInteger fetchCalls = new AtomicInteger(0);
        final AtomicInteger stopCalls = new AtomicInteger(0);

        @Override
        public String fetch(String url) {
            fetchCalls.incrementAndGet();
            return url;
        }

        @Override
        public boolean match(Uri uri) {
            return true;
        }

        @Override
        public void stop() {
            stopCalls.incrementAndGet();
        }

        @Override
        public void exit() {
        }
    }

    private static class BlockingExtractor extends FakeExtractor {
        final CountDownLatch fetchStarted = new CountDownLatch(1);
        final CountDownLatch releaseFetch = new CountDownLatch(1);

        @Override
        public String fetch(Result result) throws Exception {
            fetchStarted.countDown();
            boolean interrupted = false;
            while (true) {
                try {
                    releaseFetch.await(3, TimeUnit.SECONDS);
                    break;
                } catch (InterruptedException ignored) {
                    interrupted = true;
                }
            }
            if (interrupted) Thread.currentThread().interrupt();
            return result.getUrl().v();
        }
    }

    private static class OwnerAwareSiteViewModel extends SiteViewModel {
        final AtomicInteger stopSourceCalls = new AtomicInteger(0);
        volatile long stoppedOwner;
        volatile CountDownLatch stopSourceLatch = new CountDownLatch(0);

        @Override
        protected long nextSourceOwner() {
            return 41L;
        }

        @Override
        protected void bindSourceOwner(long owner) {
        }

        @Override
        protected void clearSourceOwnerBinding() {
        }

        @Override
        protected boolean stopSource(long owner) {
            stoppedOwner = owner;
            stopSourceCalls.incrementAndGet();
            stopSourceLatch.countDown();
            return true;
        }

        @Override
        protected void postToMain(Runnable action) {
        }

        @Override
        protected void execute(TaskType type, MutableLiveData<Result> liveData, Callable<Result> callable, Consumer<Result> onSuccess, Consumer<Throwable> onError) {
            if (type == TaskType.PLAYER) super.execute(type, liveData, callable, onSuccess, onError);
        }

        boolean awaitStopSourceCall() throws InterruptedException {
            return stopSourceLatch.await(3, TimeUnit.SECONDS);
        }
    }

    private static class RealSourceSiteViewModel extends SiteViewModel {
        final Source source;
        final AtomicInteger bindCalls = new AtomicInteger();
        final AtomicInteger callableCalls = new AtomicInteger();
        volatile CountDownLatch stopSignal;

        RealSourceSiteViewModel(Source source) {
            this.source = source;
        }

        @Override
        protected long nextSourceOwner() {
            return source.nextOwner();
        }

        @Override
        protected void bindSourceOwner(long owner) {
            bindCalls.incrementAndGet();
            source.bindOwner(owner);
        }

        @Override
        protected void clearSourceOwnerBinding() {
            source.clearOwnerBinding();
        }

        @Override
        protected boolean stopSource(long owner) {
            boolean stopped = source.stopIfOwner(owner);
            CountDownLatch signal = stopSignal;
            if (stopped && signal != null) signal.countDown();
            return stopped;
        }

        @Override
        protected void postToMain(Runnable action) {
        }
    }

    private static class QueuedSearchSiteViewModel extends SiteViewModel {
        Callable<Result> queuedSearch;
        Consumer<Throwable> searchError;
        final AtomicInteger healthRecords = new AtomicInteger(0);

        @Override
        protected void execute(TaskType type, MutableLiveData<Result> liveData, Callable<Result> callable, Consumer<Result> onSuccess, Consumer<Throwable> onError) {
            queuedSearch = callable;
            searchError = onError;
        }

        @Override
        protected void recordSearch(Site site, boolean success, int count, long cost, String error) {
            healthRecords.incrementAndGet();
        }
    }

    private static Source sourceWith(FakeExtractor extractor) throws Exception {
        java.lang.reflect.Constructor<Source> constructor = Source.class.getDeclaredConstructor(List.class);
        constructor.setAccessible(true);
        return constructor.newInstance(Collections.singletonList(extractor));
    }

    private static Result sourceResult() {
        return Result.fromJson("{\"url\":\"https://source-owner.example/video.m3u8\"}");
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
            vm.expectStopSourceCall();
            vm.stopPlayer();
            assertTrue("Active player owner stop should be dispatched", vm.awaitStopSourceCall());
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

    @Test
    public void delayedStopForSupersededSourceOwnerDoesNotStopCurrentExtractor() throws Exception {
        FakeExtractor extractor = new FakeExtractor();
        Source source = sourceWith(extractor);
        long oldOwner = source.nextOwner();
        source.bindOwner(oldOwner);
        source.fetch(sourceResult(), 0);

        long newOwner = source.nextOwner();
        source.bindOwner(newOwner);
        source.fetch(sourceResult(), 0);

        assertFalse(source.stopIfOwner(oldOwner));
        assertEquals(0, extractor.stopCalls.get());
        assertTrue(source.stopIfOwner(newOwner));
        assertEquals(1, extractor.stopCalls.get());
        source.clearOwnerBinding();
    }

    @Test
    public void unownedHelperFetchDoesNotOrphanActivePlayerOwner() throws Exception {
        FakeExtractor extractor = new FakeExtractor();
        Source source = sourceWith(extractor);
        long owner = source.nextOwner();
        source.bindOwner(owner);
        source.fetch(sourceResult(), 0);
        source.clearOwnerBinding();

        source.fetch(sourceResult(), 0);

        assertTrue("An unowned helper fetch must not replace the active playback owner", source.stopIfOwner(owner));
        assertEquals(1, extractor.stopCalls.get());
    }

    @Test
    public void sourceStoppedDuringFetchCannotLeaveLateExtractorState() throws Exception {
        BlockingExtractor extractor = new BlockingExtractor();
        Source source = sourceWith(extractor);
        long owner = source.nextOwner();
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            Future<String> fetch = executor.submit(() -> {
                source.bindOwner(owner);
                try {
                    return source.fetch(sourceResult(), 0);
                } finally {
                    source.clearOwnerBinding();
                }
            });
            assertTrue(extractor.fetchStarted.await(3, TimeUnit.SECONDS));
            assertTrue(source.stopIfOwner(owner));
            extractor.releaseFetch.countDown();

            try {
                fetch.get(3, TimeUnit.SECONDS);
                throw new AssertionError("Stopped source fetch should be cancelled");
            } catch (ExecutionException e) {
                assertTrue(e.getCause() instanceof CancellationException);
            }
            assertEquals("Late extractor state must be stopped again after the in-flight fetch returns", 2, extractor.stopCalls.get());
        } finally {
            extractor.releaseFetch.countDown();
            executor.shutdownNow();
        }
    }

    @Test
    public void fetchFromStoppedOwnerIsCancelledBeforeExtractorRuns() throws Exception {
        FakeExtractor extractor = new FakeExtractor();
        Source source = sourceWith(extractor);
        long owner = source.nextOwner();
        source.bindOwner(owner);
        assertTrue(source.stopIfOwner(owner));

        try {
            source.fetch(sourceResult(), 0);
            fail("Fetch from stopped owner should throw CancellationException");
        } catch (CancellationException expected) {
            assertEquals(0, extractor.fetchCalls.get());
        } finally {
            source.clearOwnerBinding();
        }
    }

    @Test
    public void stopFromSupersededBoundOwnerThrowsAndDoesNotStopCurrentExtractor() throws Exception {
        FakeExtractor extractor = new FakeExtractor();
        Source source = sourceWith(extractor);
        long owner1 = source.nextOwner();
        source.bindOwner(owner1);
        assertTrue(source.stopIfOwner(owner1));
        assertEquals(1, extractor.stopCalls.get());

        try {
            source.stop();
            fail("Bound stop from stopped owner must throw CancellationException instead of reviving owner");
        } catch (CancellationException expected) {
            assertEquals(1, extractor.stopCalls.get());
        }

        ExecutorService other = Executors.newSingleThreadExecutor();
        try {
            long owner2 = source.nextOwner();
            other.submit(() -> {
                source.bindOwner(owner2);
                try {
                    source.fetch(sourceResult(), 0);
                } catch (Exception e) {
                    throw new RuntimeException(e);
                } finally {
                    source.clearOwnerBinding();
                }
            }).get(3, TimeUnit.SECONDS);

            try {
                source.stop();
                fail("Bound stop from superseded owner must not stop the active owner");
            } catch (CancellationException expected) {
                assertEquals(1, extractor.stopCalls.get());
            }
            assertTrue("Active owner2 must remain intact after old bound stop", source.stopIfOwner(owner2));
            assertEquals(2, extractor.stopCalls.get());
        } finally {
            source.clearOwnerBinding();
            other.shutdownNow();
        }
    }

    @Test
    public void stoppedQueuedPlayerTaskCannotBindOrOverwriteAnotherActiveSourceOwner() throws Exception {
        FakeExtractor extractor = new FakeExtractor();
        Source source = sourceWith(extractor);
        RealSourceSiteViewModel vm = new RealSourceSiteViewModel(source);
        CountDownLatch firstStarted = new CountDownLatch(1);
        CountDownLatch releaseFirst = new CountDownLatch(1);
        try {
            vm.submitPlayerTaskForTest(() -> {
                firstStarted.countDown();
                boolean interrupted = false;
                while (true) {
                    try {
                        releaseFirst.await(3, TimeUnit.SECONDS);
                        break;
                    } catch (InterruptedException ignored) {
                        interrupted = true;
                    }
                }
                if (interrupted) Thread.currentThread().interrupt();
                return Result.empty();
            });
            assertTrue(firstStarted.await(3, TimeUnit.SECONDS));

            vm.submitPlayerTaskForTest(() -> {
                vm.callableCalls.incrementAndGet();
                return Result.empty();
            });
            vm.stopPlayer();

            long owner2 = source.nextOwner();
            source.bindOwner(owner2);
            source.clearOwnerBinding();

            releaseFirst.countDown();
            vm.awaitPlayerExecutorIdleForTest();

            assertEquals("Stopped queued task must not run its callable", 0, vm.callableCalls.get());
            assertEquals("Only task 1 should have bound Source", 1, vm.bindCalls.get());
            assertTrue("Active owner2 must not be overwritten by the stopped queued task", source.stopIfOwner(owner2));
            assertEquals(1, extractor.stopCalls.get());
        } finally {
            releaseFirst.countDown();
            vm.onCleared();
        }
    }

    @Test
    public void stopPlayerAfterQueuedSwitchStillStopsPreviouslyBoundOwner() throws Exception {
        BlockingExtractor extractor = new BlockingExtractor();
        Source source = sourceWith(extractor);
        RealSourceSiteViewModel vm = new RealSourceSiteViewModel(source);
        CountDownLatch stoppedOwner1 = new CountDownLatch(1);
        vm.stopSignal = stoppedOwner1;
        try {
            vm.submitPlayerTaskForTest(() -> {
                source.fetch(sourceResult(), 0);
                return Result.empty();
            });
            assertTrue(extractor.fetchStarted.await(3, TimeUnit.SECONDS));

            // Switch directly to Ep2 without calling stopPlayer(); Ep2 queues behind Ep1
            vm.submitPlayerTaskForTest(() -> {
                vm.callableCalls.incrementAndGet();
                return Result.empty();
            });
            // Exit page / stopPlayer() before Ep2 binds Source
            vm.stopPlayer();

            assertTrue("Previously bound Ep1 owner must still be stopped even after Ep2 overwrote pending owner", stoppedOwner1.await(3, TimeUnit.SECONDS));
            assertEquals(1, extractor.stopCalls.get());

            extractor.releaseFetch.countDown();
            vm.awaitPlayerExecutorIdleForTest();
            assertEquals("Queued Ep2 task must not run after stopPlayer()", 0, vm.callableCalls.get());
            assertEquals("Late Ep1 return must re-stop extractor when owner was cleared", 2, extractor.stopCalls.get());
        } finally {
            extractor.releaseFetch.countDown();
            vm.onCleared();
        }
    }

    @Test
    public void detailContentOnlyStopsTheActiveSourceWhenRequested() throws Exception {
        OwnerAwareSiteViewModel vm = new OwnerAwareSiteViewModel();
        try {
            vm.submitPlayerTaskForTest(Result::empty);
            vm.detailContent("site", "id", false);
            assertEquals(0, vm.stopSourceCalls.get());

            vm.stopSourceLatch = new CountDownLatch(1);
            vm.detailContent("site", "id", true);
            assertTrue(vm.awaitStopSourceCall());
            assertEquals(1, vm.stopSourceCalls.get());
            assertEquals(41L, vm.stoppedOwner);
        } finally {
            vm.onCleared();
        }
    }

    @Test
    public void cancelledQueuedSearchDoesNotRecordHealthOrQueueTime() throws Exception {
        QueuedSearchSiteViewModel vm = new QueuedSearchSiteViewModel();
        vm.searchContent(new Site(), "keyword", false, "1");
        SearchTask task = (SearchTask) vm.queuedSearch;
        assertFalse(task.hasStarted());

        vm.searchError.accept(new CancellationException("cancelled before execution"));

        assertEquals(0, vm.healthRecords.get());
        assertEquals(0L, task.elapsedMillis());
        vm.onCleared();
    }
}
