package com.fongmi.android.tv.api.loader;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import com.github.catvod.crawler.Spider;
import com.github.catvod.crawler.SpiderNull;

import org.junit.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

public class SpiderCacheTest {

    @Test
    public void identityDistinguishesBoundariesAndNulls() {
        assertNotEquals(new SpiderCache.Key("a", "bc", "", ""), new SpiderCache.Key("ab", "c", "", ""));
        assertNotEquals(new SpiderCache.Key("a", "b", null, ""), new SpiderCache.Key("a", "b", "", ""));
        assertEquals(new SpiderCache.Key("site", "api", "ext", "jar"), new SpiderCache.Key("site", "api", "ext", "jar"));
    }

    @Test
    public void clearDuringScriptInitDoesNotPublishOrLeakTheOldInstance() throws Exception {
        SpiderCache cache = new SpiderCache("py");
        SpiderCache.Key key = new SpiderCache.Key("s", "a.py", "{}", null);
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch destroyed = new CountDownLatch(1);
        ExecutorService worker = Executors.newSingleThreadExecutor();
        try {
            Future<Spider> old = worker.submit(() -> cache.get(key, () -> {
                entered.countDown();
                assertTrue(release.await(3, TimeUnit.SECONDS));
                return new Spider() {
                    @Override public void destroy() { destroyed.countDown(); }
                };
            }));
            assertTrue(entered.await(3, TimeUnit.SECONDS));
            cache.clear().run();
            Spider next = cache.get(key, () -> new Spider() {});
            release.countDown();
            assertTrue(old.get(3, TimeUnit.SECONDS) instanceof SpiderNull);
            assertEquals(0, destroyed.getCount());
            assertSame(next, cache.get(key, () -> { throw new AssertionError(); }));
        } finally {
            release.countDown();
            worker.shutdownNow();
        }
    }

    @Test
    public void jsLoaderReplacesChangedSiteParamsKeepsProxyAndDestroysAllOnClear() throws Exception {
        List<Spider> created = new CopyOnWriteArrayList<>();
        List<Spider> destroyed = new CopyOnWriteArrayList<>();
        JsLoader loader = new JsLoader(null) {
            @Override
            protected Spider createSpider(String key, String api, String ext, String jar) {
                Spider spider = new Spider() {
                    @Override
                    public Object[] proxy(Map<String, String> params) {
                        return new Object[]{ext};
                    }

                    @Override
                    public void destroy() {
                        destroyed.add(this);
                    }
                };
                created.add(spider);
                return spider;
            }

            @Override
            protected void clearModules() {
            }
        };

        Spider first = loader.getSpider("s1", "a.js", "old", "jar1");
        Spider other = loader.getSpider("other", "other.js", "keep", "jar1");
        assertSame(first, loader.getSpider("s1", "a.js", "old", "jar1"));

        Spider updated = loader.getSpider("s1", "a.js", "new", "jar1");
        assertNotSame(first, updated);
        assertSame(other, loader.getSpider("other", "other.js", "keep", "jar1"));

        loader.setRecent("s1");
        assertEquals("new", loader.proxy(Map.of())[0]);
        // A search using a previous snapshot must not take over the playback proxy.
        assertSame(first, loader.getSpider("s1", "a.js", "old", "jar1"));
        assertEquals("new", loader.proxy(Map.of())[0]);
        loader.setRecent("s1");
        assertSame(first, loader.getSpider("s1", "a.js", "old", "jar1"));
        assertEquals("old", loader.proxy(Map.of())[0]);
        assertTrue(destroyed.isEmpty());

        loader.clearNowAndReturnCleanup().run();
        assertEquals(created.size(), destroyed.size());
        assertEquals(created.size(), new HashSet<>(destroyed).size());
        assertTrue(destroyed.containsAll(created));
    }

    @Test
    public void inFlightMediaProxyFollowsTheInstanceThatProducedTheUrl() throws Exception {
        int original = com.github.catvod.Proxy.getPort();
        com.github.catvod.Proxy.set(19164);
        JsLoader loader = new JsLoader(null) {
            @Override
            protected Spider createSpider(String key, String api, String ext, String jar) {
                return new Spider() {
                    @Override
                    public String playerContent(String flag, String id, List<String> vipFlags) {
                        return com.github.catvod.Proxy.getUrl(true) + "?do=" + flag + "&file=demo";
                    }

                    @Override
                    public Object[] proxy(Map<String, String> params) {
                        assertEquals(Map.of("do", "js", "file", "demo"), params);
                        return new Object[]{ext};
                    }
                };
            }

            @Override
            protected void clearModules() {
            }
        };
        try {
            loader.setRecent("s");
            Spider first = loader.getSpider("s", "a.js", "old", "");
            assertEquals(com.github.catvod.Proxy.getUrl(true) + "?do=json&file=demo",
                    first.playerContent("json", "", List.of()));
            Map<String, String> old = query(first.playerContent("js", "", List.of()));
            loader.setRecent("s");
            Spider fresh = loader.getSpider("s", "a.js", "new", "");
            Map<String, String> current = query(fresh.playerContent("js", "", List.of()));
            assertEquals("new", loader.proxy(current)[0]);
            assertEquals("old", loader.proxy(old)[0]);
            assertEquals("old", fresh.proxy(old)[0]); // BaseLoader routes requests with siteKey here.
            loader.clearNowAndReturnCleanup().run();
            assertNull(loader.proxy(old));
        } finally {
            com.github.catvod.Proxy.set(original);
        }
    }

    private static Map<String, String> query(String url) {
        Map<String, String> params = new java.util.HashMap<>();
        for (String pair : java.net.URI.create(url).getRawQuery().split("&")) {
            String[] fields = pair.split("=", 2);
            params.put(fields[0], fields[1]);
        }
        return params;
    }

    @Test
    public void pyLoaderReplacesChangedSiteParamsAndDestroysAllOnClear() throws Exception {
        List<String> normalizedExts = new CopyOnWriteArrayList<>();
        List<Spider> created = new CopyOnWriteArrayList<>();
        List<Spider> destroyed = new CopyOnWriteArrayList<>();
        PyLoader loader = new PyLoader(null) {
            @Override
            protected Spider createSpider(String key, String api, String ext) {
                normalizedExts.add(ext);
                Spider spider = new Spider() {
                    @Override
                    public Object[] proxy(Map<String, String> params) {
                        return new Object[]{ext};
                    }

                    @Override
                    public void destroy() {
                        destroyed.add(this);
                    }
                };
                created.add(spider);
                return spider;
            }
        };

        Spider first = loader.getSpider("p1", "a.py", "[]");
        assertSame(first, loader.getSpider("p1", "a.py", "[]"));
        assertSame("Effective Python ext is normalized", first, loader.getSpider("p1", "a.py", "{}"));
        Spider updated = loader.getSpider("p1", "a.py", "{\"k\":1}");
        assertNotSame(first, updated);
        assertEquals(List.of("{}", "{\"k\":1}"), normalizedExts);

        loader.setRecent("p1");
        assertEquals("{\"k\":1}", loader.proxy(Map.of())[0]);
        assertTrue(destroyed.isEmpty());

        loader.clearNowAndReturnCleanup().run();
        assertEquals(created.size(), destroyed.size());
        assertEquals(created.size(), new HashSet<>(destroyed).size());
        assertTrue(destroyed.containsAll(created));
    }
}
