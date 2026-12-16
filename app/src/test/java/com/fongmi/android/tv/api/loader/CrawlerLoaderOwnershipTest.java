package com.fongmi.android.tv.api.loader;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.app.Application;
import android.content.Context;
import android.util.LruCache;

import com.fongmi.android.tv.bean.Site;
import com.fongmi.android.tv.utils.Task;
import com.fongmi.quickjs.utils.Module;
import com.github.catvod.Init;
import com.github.catvod.crawler.Spider;
import com.github.catvod.crawler.SpiderNull;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.util.ReflectionHelpers;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import dalvik.system.DexClassLoader;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = Application.class, shadows = {
        CrawlerLoaderOwnershipTest.PythonFactory.class, CrawlerLoaderOwnershipTest.JavaScriptFactory.class,
        CrawlerLoaderOwnershipTest.Cleanup.class})
public class CrawlerLoaderOwnershipTest {
    @Before public void setup() {
        Init.set(RuntimeEnvironment.getApplication());
        Cleanup.pending = null;
        PythonFactory.next = null;
        JavaScriptFactory.next = null;
        JavaScriptFactory.modules.clear();
    }

    @Implements(BaseLoader.class)
    public static class NoLoaderAccess {
        @Implementation protected static BaseLoader get() {
            throw new AssertionError("Type 4 revisions must not start crawler runtimes");
        }
    }

    @Test @Config(shadows = NoLoaderAccess.class)
    public void typeFourRevisionHashesApiAndExtensionWithoutStartingLoaders() {
        Site site = new Site();
        site.setType(4);
        site.setApi("fixture-api");
        site.setExt("fixture-ext");
        assertEquals("4a45a55d7158f928858e0d42186f8a81fe5d3d10f4dc4119ea0f254f064a5742",
                BaseLoader.currentPreloadRevision(site));
    }

    @Test public void baseLoaderClearAndQueryDoNotStartPythonOrQuickJsBeforeUse() {
        PythonFactory.constructions.set(0);
        JavaScriptFactory.constructions.set(0);
        BaseLoader base = BaseLoader.get();
        base.clear();
        if (Cleanup.pending != null) Cleanup.pending.run();
        assertTrue(base.activePluginKeys().isEmpty());
        assertEquals(0, PythonFactory.constructions.get());
        assertEquals(0, JavaScriptFactory.constructions.get());
    }

    @Test public void missingJarIsRetriedInsteadOfCachingFallback() {
        AtomicInteger attempts = new AtomicInteger();
        JarLoader jar = new JarLoader() {
            @Override public void parseJar(String key, String source) { attempts.incrementAndGet(); }
        };
        assertTrue(jar.getSpider("site", "csp_Fixture", "", "missing") instanceof SpiderNull);
        assertTrue(jar.getSpider("site", "csp_Fixture", "", "missing") instanceof SpiderNull);
        assertEquals(2, attempts.get());
    }

    @Test public void swapRejectsLatePythonBeforeAsyncCleanup() throws Exception {
        BaseLoader base = BaseLoader.get();
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger destroyed = new AtomicInteger();
        PythonFactory.next = new com.fongmi.chaquo.Spider(null, null, "fixture.py") {
            @Override public void init(Context context, String ext) {
                entered.countDown();
                awaitRelease(release);
            }
            @Override public void destroy() { destroyed.incrementAndGet(); }
        };
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            Future<Spider> late = executor.submit(() -> base.getSpider("site", "fixture.py", "[]", ""));
            assertTrue(entered.await(5, TimeUnit.SECONDS));
            base.clear();
            release.countDown();
            assertTrue("late result escaped retired owner", late.get(5, TimeUnit.SECONDS) instanceof SpiderNull);
            assertEquals(1, destroyed.get());
            assertTrue(base.activePluginKeys().isEmpty());
        } finally {
            release.countDown();
            executor.shutdownNow();
            if (Cleanup.pending != null) Cleanup.pending.run();
        }
        assertEquals(1, destroyed.get());
    }

    private static void awaitRelease(CountDownLatch release) {
        boolean interrupted = false;
        try {
            while (true) {
                try {
                    if (!release.await(10, TimeUnit.SECONDS)) throw new AssertionError("release timed out");
                    return;
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
        } finally {
            if (interrupted) Thread.currentThread().interrupt();
        }
    }

    @Implements(Task.class)
    public static class Cleanup {
        static Runnable pending;
        @Implementation protected static void execute(Runnable task) { pending = task; }
    }

    @Implements(com.fongmi.chaquo.Loader.class)
    public static class PythonFactory {
        static com.fongmi.chaquo.Spider next;
        static final AtomicInteger constructions = new AtomicInteger();
        @Implementation protected void __constructor__() { constructions.incrementAndGet(); }
        @Implementation protected com.fongmi.chaquo.Spider spider(String api, boolean trackVersion) { return next; }
    }

    @Implements(com.fongmi.quickjs.crawler.Loader.class)
    public static class JavaScriptFactory {
        static com.fongmi.quickjs.crawler.Spider next;
        static final ArrayDeque<Module> modules = new ArrayDeque<>();
        static final AtomicInteger constructions = new AtomicInteger();
        @Implementation protected void __constructor__() { constructions.incrementAndGet(); }
        @Implementation protected com.fongmi.quickjs.crawler.Spider spider(String api, DexClassLoader dex, Module module) {
            modules.add(module);
            return next;
        }
    }

    @Implements(BaseLoader.class)
    public static class BaseDex {
        static final List<String> requests = new ArrayList<>();

        @Implementation protected DexClassLoader dex(String jar) {
            requests.add(jar);
            return null;
        }
    }

    @Test @Config(shadows = BaseDex.class)
    public void standaloneJavascriptResolvesDexViaBaseAfterSwap() {
        BaseDex.requests.clear();
        JsLoader standalone = new JsLoader();
        BaseLoader.get().clear();
        Cleanup.pending.run();
        JavaScriptFactory.next = new FakeJavaScriptSpider();
        try {
            assertSame(JavaScriptFactory.next, standalone.getSpider("site", "fixture.js", "{}", "new.jar"));
            assertEquals(List.of("new.jar"), BaseDex.requests);
        } finally {
            standalone.clear();
        }
    }

    @Test public void nullModuleUsesTheLegacyGlobalCache() {
        com.fongmi.quickjs.crawler.Spider spider = new com.fongmi.quickjs.crawler.Spider("fixture.js", null, null);
        assertSame(Module.get(), ReflectionHelpers.getField(spider, "module"));
    }

    @Test public void javascriptKeepsItsCapturedJarAfterBaseSwap() {
        AtomicInteger lookups = new AtomicInteger();
        JarLoader captured = new JarLoader() {
            @Override public DexClassLoader dex(String source) {
                lookups.incrementAndGet();
                return null;
            }
        };
        JsLoader js = new JsLoader(captured, null);
        BaseLoader.get().clear();
        Cleanup.pending.run();
        JavaScriptFactory.next = new FakeJavaScriptSpider();
        assertSame(JavaScriptFactory.next, js.getSpider("first", "fixture.js", "{}", "jar"));
        assertEquals(1, lookups.get());
        js.clear();
    }

    @Test public void cleanupEvictsOnlyTheRetiredJavaScriptModuleCache() {
        BaseLoader base = BaseLoader.get();
        JavaScriptFactory.next = new FakeJavaScriptSpider();
        assertSame(JavaScriptFactory.next, base.getSpider("js", "fixture.js", "{}", "jar"));
        Module old = JavaScriptFactory.modules.removeFirst();
        base.clear();
        Runnable cleanup = Cleanup.pending;
        JavaScriptFactory.next = new FakeJavaScriptSpider();
        assertSame(JavaScriptFactory.next, base.getSpider("js", "fixture.js", "{}", "jar"));
        Module current = JavaScriptFactory.modules.removeFirst();
        try {
            seed(old, "retired");
            seed(current, "current");
            seed(Module.get(), "legacy");
            assertEquals("retired", old.fetch("fixture"));
            cleanup.run();
            assertNull(old.fetch("fixture"));
            assertEquals("current", current.fetch("fixture"));
            assertEquals("legacy", Module.get().fetch("fixture"));
            assertEquals(Set.of("js"), base.activePluginKeys());
        } finally {
            Module.get().clear();
            base.clear();
            Cleanup.pending.run();
        }
    }

    private static void seed(Module module, String value) {
        LruCache<String, String> cache = ReflectionHelpers.getField(module, "cache");
        cache.put("fixture", value);
    }

    @Test public void interruptedWaiterLeavesTheSharedPythonFlightIntact() throws Exception {
        PyLoader loader = new PyLoader();
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger initializations = new AtomicInteger();
        AtomicInteger destroys = new AtomicInteger();
        PythonFactory.next = new com.fongmi.chaquo.Spider(null, null, "fixture.py") {
            @Override public void init(Context context, String ext) {
                initializations.incrementAndGet();
                entered.countDown();
                awaitRelease(release);
            }
            @Override public void destroy() { destroys.incrementAndGet(); }
        };
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<Spider> first = executor.submit(() -> loader.getSpider("one", "fixture.py", "[]"));
            assertTrue(entered.await(5, TimeUnit.SECONDS));
            Future<Boolean> waiter = executor.submit(() -> {
                Thread.currentThread().interrupt();
                Spider result = loader.getSpider("one", "fixture.py", "[]");
                return result instanceof SpiderNull && Thread.currentThread().isInterrupted();
            });
            assertTrue(waiter.get(5, TimeUnit.SECONDS));
            release.countDown();
            assertSame(PythonFactory.next, first.get(5, TimeUnit.SECONDS));
            assertSame(PythonFactory.next, loader.getSpider("one", "fixture.py", "[]"));
            assertEquals(1, initializations.get());
        } finally {
            release.countDown();
            executor.shutdownNow();
            loader.clear();
        }
        assertEquals(1, destroys.get());
    }

    @Test public void sameKeySharesOneInitializationAndCachedInstance() throws Exception {
        SpiderRegistry registry = new SpiderRegistry();
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger creations = new AtomicInteger();
        FakeSpider spider = new FakeSpider(null);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<Spider> first = executor.submit(() -> registry.get("site", () -> { creations.incrementAndGet(); entered.countDown(); release.await(); return spider; }, value -> value.init(null), ignored -> {}));
            assertTrue(entered.await(5, TimeUnit.SECONDS));
            Future<Spider> second = executor.submit(() -> registry.get("site", () -> { creations.incrementAndGet(); return new FakeSpider(null); }, value -> value.init(null), ignored -> {}));
            release.countDown();
            assertSame(spider, first.get(5, TimeUnit.SECONDS));
            assertSame(spider, second.get(5, TimeUnit.SECONDS));
            assertSame(spider, registry.get("site", () -> new FakeSpider(null), value -> value.init(null), ignored -> {}));
            assertEquals(1, creations.get());
            assertEquals(1, spider.initialized);
        } finally { executor.shutdownNow(); registry.clear(); }
    }

    @Test public void sameThreadRecursiveLookupFailsFastInsteadOfWaitingOnItsOwnFlight() throws Exception {
        SpiderRegistry registry = new SpiderRegistry();
        List<Throwable> errors = new ArrayList<>();
        FakeSpider spider = new FakeSpider(null);
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            Future<Spider> result = executor.submit(() -> registry.get("recursive", () -> spider,
                    value -> registry.get("recursive", () -> new FakeSpider(null), ignored -> {}, errors::add), errors::add));

            assertTrue("recursive lookup must not wait for its own unfinished task",
                    result.get(2, TimeUnit.SECONDS) instanceof SpiderNull);
            assertEquals(1, errors.size());
            assertTrue(errors.get(0) instanceof IllegalStateException);
            assertEquals(1, spider.destroyed);
            assertTrue(registry.activeKeys().isEmpty());

            FakeSpider recovered = new FakeSpider(null);
            assertSame(recovered, registry.get("recursive", () -> recovered, ignored -> {}, errors::add));
        } finally {
            registry.clear();
            executor.shutdownNow();
            assertTrue(executor.awaitTermination(5, TimeUnit.SECONDS));
        }
    }

    @Test public void differentKeysInitializeWithoutHoldingGlobalMetadataLock() throws Exception {
        SpiderRegistry registry = new SpiderRegistry();
        CountDownLatch bothEntered = new CountDownLatch(2);
        CountDownLatch release = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<Spider> first = executor.submit(() -> registry.get("Aa", () -> { bothEntered.countDown(); release.await(); return new FakeSpider(null); }, value -> value.init(null), ignored -> {}));
            Future<Spider> second = executor.submit(() -> registry.get("BB", () -> { bothEntered.countDown(); release.await(); return new FakeSpider(null); }, value -> value.init(null), ignored -> {}));
            assertTrue("different keys should initialize concurrently", bothEntered.await(5, TimeUnit.SECONDS));
            release.countDown();
            assertTrue(first.get(5, TimeUnit.SECONDS) instanceof FakeSpider);
            assertTrue(second.get(5, TimeUnit.SECONDS) instanceof FakeSpider);
        } finally { executor.shutdownNow(); registry.clear(); }
    }

    @Test public void retirementDuringFactoryDestroysWithoutInitOrLoadError() throws Exception {
        SpiderRegistry registry = new SpiderRegistry();
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ExecutorService executor = Executors.newSingleThreadExecutor();
        FakeSpider late = new FakeSpider(null);
        List<Throwable> errors = new ArrayList<>();
        try {
            Future<Spider> result = executor.submit(() -> registry.get("late", () -> {
                entered.countDown();
                awaitRelease(release);
                return late;
            }, value -> value.init(null), errors::add));
            assertTrue(entered.await(5, TimeUnit.SECONDS));
            registry.clear();
            release.countDown();
            assertTrue(result.get(5, TimeUnit.SECONDS) instanceof SpiderNull);
            assertEquals(0, late.initialized);
            assertTrue(errors.isEmpty());
            assertEquals(1, late.destroyed);
            assertTrue(registry.get("late", () -> new FakeSpider(null), value -> value.init(null), ignored -> {}) instanceof SpiderNull);
        } finally { release.countDown(); executor.shutdownNow(); }
    }

    @Test public void destroyFailureDoesNotPreventCleanupOfOtherInstances() {
        SpiderRegistry registry = new SpiderRegistry();
        FakeSpider failed = new FakeSpider(new IllegalStateException("destroy failed"));
        FakeSpider alsoFailed = new FakeSpider(new IllegalStateException("second destroy failed"));
        FakeSpider ready = new FakeSpider(null);
        registry.get("failed", () -> failed, value -> value.init(null), ignored -> {});
        registry.get("alsoFailed", () -> alsoFailed, value -> value.init(null), ignored -> {});
        registry.get("ready", () -> ready, value -> value.init(null), ignored -> {});
        RuntimeException failure = null;
        try { registry.clear(); } catch (RuntimeException error) { failure = error; }
        assertTrue(failure != null);
        assertTrue(failure == failed.destroyFailure || failure == alsoFailed.destroyFailure);
        assertEquals(1, failure.getSuppressed().length);
        assertSame(failure == failed.destroyFailure ? alsoFailed.destroyFailure : failed.destroyFailure, failure.getSuppressed()[0]);
        assertEquals(1, failed.destroyed);
        assertEquals(1, alsoFailed.destroyed);
        assertEquals(1, ready.destroyed);
    }

    @Test public void failedInitializationIsNotCachedAndCanRetry() {
        SpiderRegistry registry = new SpiderRegistry();
        List<Throwable> errors = new ArrayList<>();
        FakeSpider failed = new FakeSpider(null);
        FakeSpider ready = new FakeSpider(null);
        Spider first = registry.get("retry", () -> failed, value -> { value.init(null); throw new IllegalStateException("init failed"); }, errors::add);
        assertTrue(first instanceof SpiderNull);
        assertEquals(1, failed.destroyed);
        assertTrue(registry.get("retry", () -> ready, value -> value.init(null), errors::add) == ready);
        assertEquals(1, errors.size());
        registry.clear();
    }

    private static final class FakeJavaScriptSpider extends com.fongmi.quickjs.crawler.Spider {
        FakeJavaScriptSpider() { super("fixture.js", null); }
        @Override public void init(Context context, String ext) {}
        @Override public void destroy() {}
    }

    private static final class FakeSpider extends Spider {
        private final RuntimeException destroyFailure;
        int initialized;
        int destroyed;
        FakeSpider(RuntimeException destroyFailure) { this.destroyFailure = destroyFailure; }
        @Override public void init(Context context) { initialized++; }
        @Override public void destroy() { destroyed++; if (destroyFailure != null) throw destroyFailure; }
    }
}
