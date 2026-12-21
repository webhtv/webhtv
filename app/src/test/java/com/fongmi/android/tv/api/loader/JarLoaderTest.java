package com.fongmi.android.tv.api.loader;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import com.github.catvod.crawler.Spider;
import com.github.catvod.crawler.SpiderNull;

import org.junit.Test;

import java.io.IOException;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

public class JarLoaderTest {

    @Test
    public void clearContinuesAfterSpiderDestroyFailure() {
        SpiderRegistry registry = new SpiderRegistry();
        AtomicInteger destroyed = new AtomicInteger();
        registry.get("broken", () -> spiderDestroying(destroyed, true), spider -> {}, error -> {});
        registry.get("healthy", () -> spiderDestroying(destroyed, false), spider -> {}, error -> {});

        try {
            registry.clear();
        } catch (NullPointerException expected) {
            assertEquals(2, destroyed.get());
            assertTrue(registry.activeKeys().isEmpty());
            return;
        }
        throw new AssertionError("Expected aggregated destroy failure");
    }

    @Test
    public void factoryFailureIsNotCachedAndCanBeRetried() {
        SpiderRegistry registry = new SpiderRegistry();
        AtomicInteger attempts = new AtomicInteger();
        Spider expected = new Spider() {};

        Spider failed = get(registry, "site", () -> {
            attempts.incrementAndGet();
            throw new IOException("temporary initialization failure");
        });
        assertTrue(failed instanceof SpiderNull);
        assertNull(registry.getIfPresent("site"));
        assertSame(expected, get(registry, "site", () -> {
            attempts.incrementAndGet();
            return expected;
        }));
        assertEquals(2, attempts.get());
    }

    @Test
    public void concurrentFactoryRunsOnlyOnceAndSharesPublishedSpider() throws Exception {
        SpiderRegistry registry = new SpiderRegistry();
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger attempts = new AtomicInteger();
        Spider expected = new Spider() {};
        ExecutorService workers = Executors.newFixedThreadPool(2);
        try {
            Callable<Spider> factory = () -> {
                attempts.incrementAndGet();
                started.countDown();
                if (!release.await(3, TimeUnit.SECONDS)) throw new AssertionError("test did not release factory");
                return expected;
            };
            Future<Spider> first = workers.submit(() -> get(registry, "site", factory));
            assertTrue(started.await(2, TimeUnit.SECONDS));
            Future<Spider> second = workers.submit(() -> get(registry, "site", factory));
            release.countDown();
            assertSame(expected, first.get(3, TimeUnit.SECONDS));
            assertSame(expected, second.get(3, TimeUnit.SECONDS));
            assertEquals(1, attempts.get());
            assertEquals(java.util.Set.of("site"), registry.activeKeys());
        } finally {
            release.countDown();
            workers.shutdownNow();
        }
    }

    @Test
    public void retirementDestroysLateInitializationAndRejectsFurtherUse() throws Exception {
        SpiderRegistry oldOwner = new SpiderRegistry();
        SpiderRegistry newOwner = new SpiderRegistry();
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch finishInit = new CountDownLatch(1);
        AtomicInteger destroyed = new AtomicInteger();
        Spider lateSpider = spiderDestroying(destroyed, false);
        ExecutorService worker = Executors.newSingleThreadExecutor();
        try {
            Future<Spider> late = worker.submit(() -> get(oldOwner, "site", () -> {
                started.countDown();
                try {
                    finishInit.await();
                } catch (InterruptedException error) {
                    Thread.currentThread().interrupt();
                }
                return lateSpider;
            }));
            assertTrue(started.await(2, TimeUnit.SECONDS));
            Runnable cleanup = oldOwner.retire();
            Spider fresh = new Spider() {};
            assertSame(fresh, get(newOwner, "site", () -> fresh));
            finishInit.countDown();
            assertTrue(late.get(3, TimeUnit.SECONDS) instanceof SpiderNull);
            assertEquals(1, destroyed.get());
            assertTrue(oldOwner.activeKeys().isEmpty());
            assertTrue(get(oldOwner, "site", () -> { throw new AssertionError("retired owner started initialization"); }) instanceof SpiderNull);
            assertSame(fresh, get(newOwner, "site", SpiderNull::new));
            cleanup.run();
            assertEquals(1, destroyed.get());
        } finally {
            finishInit.countDown();
            worker.shutdownNow();
        }
    }

    @Test
    public void callerInterruptedWhileWaitingDoesNotReturnCachedResult() throws Exception {
        SpiderRegistry registry = new SpiderRegistry();
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger secondAttempts = new AtomicInteger();
        AtomicReference<Spider> firstResult = new AtomicReference<>();
        AtomicReference<Spider> secondResult = new AtomicReference<>();
        Spider expected = new Spider() {};
        Thread first = new Thread(() -> firstResult.set(get(registry, "site", () -> {
            started.countDown();
            release.await();
            return expected;
        })));
        Thread second = new Thread(() -> secondResult.set(get(registry, "site", () -> {
            secondAttempts.incrementAndGet();
            return new SpiderNull();
        })));
        first.start();
        try {
            assertTrue(started.await(2, TimeUnit.SECONDS));
            second.start();
            long deadline = System.currentTimeMillis() + 2000;
            while (second.getState() != Thread.State.WAITING && System.currentTimeMillis() < deadline) Thread.sleep(10);
            assertEquals(Thread.State.WAITING, second.getState());
            second.interrupt();
            release.countDown();
            first.join(2000);
            second.join(2000);
            assertFalse(first.isAlive());
            assertFalse(second.isAlive());
            assertSame(expected, firstResult.get());
            assertTrue(secondResult.get() instanceof SpiderNull);
            assertEquals(0, secondAttempts.get());
            assertSame(expected, registry.getIfPresent("site"));
        } finally {
            release.countDown();
            first.interrupt();
            second.interrupt();
            first.join(2000);
            second.join(2000);
        }
    }

    private static Spider get(SpiderRegistry registry, String key, Callable<Spider> factory) {
        return registry.get(key, factory, spider -> {}, error -> {});
    }

    private static Spider spiderDestroying(AtomicInteger destroyed, boolean fail) {
        return new Spider() {
            @Override
            public void destroy() {
                destroyed.incrementAndGet();
                if (fail) throw new NullPointerException("broken spider");
            }
        };
    }
}
