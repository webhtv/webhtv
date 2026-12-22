package com.fongmi.android.tv.api.config;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.fongmi.android.tv.bean.Config;
import com.fongmi.android.tv.api.loader.BaseLoader;
import com.fongmi.android.tv.impl.Callback;
import com.fongmi.android.tv.setting.CustomCspSetting;
import com.github.catvod.utils.Util;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

@RunWith(RobolectricTestRunner.class)
@org.robolectric.annotation.Config(sdk = 28)
public class VodConfigAndHomeLifecycleTest {

    @Rule
    public TemporaryFolder temp = new TemporaryFolder();

    private ExecutorService executor;

    @Before
    public void setUp() {
        executor = Executors.newCachedThreadPool();
    }

    @After
    public void tearDown() {
        executor.shutdownNow();
    }

    /**
     * Exercises the REAL VodConfig checkJson -> parseDepot -> parseConfig -> initSite -> BaseLoader path
     * with only network fetch and async prewarm execution controlled for determinism.
     */
    private class RealPathVodConfig extends VodConfig {
        private final File cacheDir;
        private final Map<String, String> remoteResponses = new ConcurrentHashMap<>();
        private final AtomicInteger eventCount = new AtomicInteger(0);
        private volatile CountDownLatch lastTaskDone;
        private volatile PrewarmHook prewarmHook;

        RealPathVodConfig(File cacheDir) {
            this.cacheDir = cacheDir;
        }

        void putRemote(String url, String json) {
            remoteResponses.put(url, json);
        }

        void setPrewarmHook(PrewarmHook hook) {
            this.prewarmHook = hook;
        }

        @Override
        protected File configCacheDir() {
            return cacheDir;
        }

        @Override
        protected void startServer() {
        }

        @Override
        protected void cancelHttp(String tag) {
        }

        @Override
        protected void onLoadSuccess() {
        }

        @Override
        protected void beforeLoad() {
        }

        @Override
        protected Future<?> submitTask(Runnable task) {
            CountDownLatch done = new CountDownLatch(1);
            lastTaskDone = done;
            return executor.submit(() -> {
                try {
                    task.run();
                } finally {
                    done.countDown();
                }
            });
        }

        boolean awaitLastTaskDone() throws InterruptedException {
            CountDownLatch done = lastTaskDone;
            return done == null || done.await(5, TimeUnit.SECONDS);
        }

        @Override
        protected void postUi(Runnable action) {
            action.run();
        }

        @Override
        protected void postEvent() {
            eventCount.incrementAndGet();
        }

        @Override
        protected String fetchRemoteJson(Config config) throws Throwable {
            String resp = remoteResponses.get(config.getUrl());
            if (resp == null) throw new IllegalStateException("No mock response for " + config.getUrl());
            return resp;
        }

        @Override
        protected void prewarmJarAsync(int jarEpoch, String spider) {
            if (prewarmHook != null) prewarmHook.onPrewarm(jarEpoch, spider);
        }
    }

    @FunctionalInterface
    interface PrewarmHook {
        void onPrewarm(int jarEpoch, String spider);
    }

    @Test
    public void realMultiRepoDepotHandoffCompletesCallbackAndHandlesChildFailure() throws Exception {
        String depotUrl = "https://example.com/depot.json";
        String childUrl = "https://example.com/child1.json";
        String depotJson = "{\"urls\":[{\"url\":\"" + childUrl + "\",\"name\":\"ChildOne\"}]}";
        String childJson = "{\"spider\":\"https://example.com/child1.jar\",\"sites\":[{\"key\":\"s1\",\"name\":\"SiteOne\",\"type\":3,\"api\":\"csp_Demo\"}]}";

        RealPathVodConfig vod = new RealPathVodConfig(temp.getRoot());
        vod.putRemote(depotUrl, depotJson);
        vod.putRemote(childUrl, childJson);

        Config depotConfig = Config.find(depotUrl, BaseConfig.VOD);
        CountDownLatch successLatch = new CountDownLatch(1);
        AtomicReference<String> errorRef = new AtomicReference<>();

        vod.config(depotConfig).load(new Callback() {
            @Override
            public void success() {
                successLatch.countDown();
            }

            @Override
            public void error(String msg) {
                errorRef.set(msg);
            }
        });

        assertTrue("Depot handoff must invoke Callback.success()", successLatch.await(5, TimeUnit.SECONDS));
        assertTrue("Depot load task must finish finally block", vod.awaitLastTaskDone());
        assertNull("Depot handoff should not invoke error()", errorRef.get());
        assertEquals("Active config must hand off to child URL", childUrl, vod.getConfig().getUrl());
        assertEquals("Child sites must be loaded via real parseConfig()", 1, vod.getSites().size());
        assertEquals("s1", vod.getSites().get(0).getKey());
        assertTrue("ConfigEvent must be posted after depot handoff", vod.eventCount.get() >= 1);
        assertNull("Parent depot URL should be deleted from Room DB", com.fongmi.android.tv.db.AppDatabase.get().getConfigDao().find(depotUrl, BaseConfig.VOD));

        // Now verify child failure inside multi-repo depot still terminates loading via Callback.error()
        String badDepotUrl = "https://example.com/bad_depot.json";
        String badChildUrl = "https://example.com/bad_child.json";
        vod.putRemote(badDepotUrl, "{\"urls\":[{\"url\":\"" + badChildUrl + "\",\"name\":\"BadChild\"}]}");
        vod.putRemote(badChildUrl, "{\"msg\":\"child repo offline\"}");

        Config badDepotConfig = Config.find(badDepotUrl, BaseConfig.VOD);
        CountDownLatch errorLatch = new CountDownLatch(1);
        int eventsBeforeError = vod.eventCount.get();
        vod.clear().config(badDepotConfig).load(new Callback() {
            @Override
            public void error(String msg) {
                errorRef.set(msg);
                errorLatch.countDown();
            }
        });

        assertTrue("Child repo failure must invoke Callback.error() to finish loading state", errorLatch.await(5, TimeUnit.SECONDS));
        assertTrue("Child error task must finish finally block", vod.awaitLastTaskDone());
        assertNotNull(errorRef.get());
        assertTrue("Event must still post in finally on child error", vod.eventCount.get() > eventsBeforeError);
        assertNotNull("Parent depot URL must be preserved in Room DB when child fails (H4)",
                com.fongmi.android.tv.db.AppDatabase.get().getConfigDao().find(badDepotUrl, BaseConfig.VOD));
        assertEquals("Active config should roll back to parent depot on child failure", badDepotUrl, vod.getConfig().getUrl());
    }

    @Test
    public void startupLoadBackgroundDepotFailureRollsBackCleanlyWithoutSplitBrain() throws Exception {
        String parentUrl = "https://example.com/cached_parent.json";
        String badChildUrl = "https://example.com/offline_child.json";
        String cachedJson = "{\"sites\":[{\"key\":\"cached_s1\",\"name\":\"Cached\",\"type\":3,\"api\":\"csp_Cached\"}]}";
        String depotJson = "{\"urls\":[{\"url\":\"" + badChildUrl + "\",\"name\":\"OfflineChild\"}]}";

        RealPathVodConfig vod = new RealPathVodConfig(temp.getRoot());
        vod.putRemote(parentUrl, depotJson);
        vod.putRemote(badChildUrl, "{\"msg\":\"child offline\"}");

        Config parentConfig = Config.find(parentUrl, BaseConfig.VOD);
        VodConfig.writeConfigCacheAtomically(vod.configCacheFile(parentUrl), cachedJson);

        CountDownLatch cacheLoaded = new CountDownLatch(1);
        vod.clear().config(parentConfig).startupLoad(new Callback() {
            @Override
            public void success() {
                cacheLoaded.countDown();
            }
        });
        assertTrue(cacheLoaded.await(5, TimeUnit.SECONDS));
        assertTrue("Background depot refresh task should finish cleanly", vod.awaitLastTaskDone());

        assertEquals("Active config URL must stay on parentUrl after failed background depot child (H4)",
                parentUrl, vod.getConfig().getUrl());
        assertNotNull("Parent config must remain in Room DB after failed background depot child",
                com.fongmi.android.tv.db.AppDatabase.get().getConfigDao().find(parentUrl, BaseConfig.VOD));
        assertEquals("Cached sites must remain intact", 1, vod.getSites().size());
        assertEquals("cached_s1", vod.getSites().get(0).getKey());
    }

    @Test
    public void vodConfigWithLivesAndSpiderDoesNotAbortLiveJarClearEpoch() throws Exception {
        String url = "https://example.com/vod_with_lives.json";
        String vodSpider = "https://example.com/vod_main.jar";
        String json = "{\"spider\":\"" + vodSpider + "\",\"sites\":[{\"key\":\"s1\",\"name\":\"S1\",\"type\":3,\"api\":\"csp_S1\"}],\"lives\":[{\"name\":\"L1\",\"url\":\"https://example.com/live.txt\"}]}";

        RealPathVodConfig vod = new RealPathVodConfig(temp.getRoot());
        vod.putRemote(url, json);
        vod.setPrewarmHook((jarEpoch, spider) -> {});

        Config cfg = Config.find(url, BaseConfig.VOD);
        vod.clear().config(cfg);
        int clearEpochBefore = BaseLoader.get().currentClearEpoch();

        CountDownLatch loaded = new CountDownLatch(1);
        vod.load(new Callback() {
            @Override
            public void success() {
                loaded.countDown();
            }
        });
        assertTrue(loaded.await(5, TimeUnit.SECONDS));
        assertEquals("Loading VOD with lives + spider must not bump clearEpoch (H1)",
                clearEpochBefore, BaseLoader.get().currentClearEpoch());
        assertEquals(Util.md5(vodSpider), BaseLoader.get().getRecentJarKey());
    }

    @Test
    public void realInitSiteAndBaseLoaderOutOfOrderPrewarmKeepsConfigBRecent() throws Exception {
        String urlA = "https://example.com/cfg_a.json";
        String urlB = "https://example.com/cfg_b.json";
        String jarA = "https://example.com/spider_a.jar";
        String jarB = "https://example.com/spider_b.jar";

        RealPathVodConfig vod = new RealPathVodConfig(temp.getRoot());
        vod.putRemote(urlA, "{\"spider\":\"" + jarA + "\",\"sites\":[{\"key\":\"siteA\",\"name\":\"A\",\"type\":3,\"api\":\"csp_A\"}]}");
        vod.putRemote(urlB, "{\"spider\":\"" + jarB + "\",\"sites\":[{\"key\":\"siteB\",\"name\":\"B\",\"type\":3,\"api\":\"csp_B\"}]}");

        CountDownLatch prewarmAStarted = new CountDownLatch(1);
        CountDownLatch releasePrewarmA = new CountDownLatch(1);
        CountDownLatch prewarmADone = new CountDownLatch(1);

        vod.setPrewarmHook((jarEpoch, spider) -> {
            if (jarA.equals(spider)) {
                executor.submit(() -> {
                    prewarmAStarted.countDown();
                    try {
                        releasePrewarmA.await(5, TimeUnit.SECONDS);
                    } catch (InterruptedException ignored) {
                    }
                    // Late prewarm for A runs AFTER B already became active
                    BaseLoader.get().prewarmJar(jarEpoch, spider);
                    prewarmADone.countDown();
                });
            }
        });

        Config cfgA = Config.find(urlA, BaseConfig.VOD);
        CountDownLatch aLoaded = new CountDownLatch(1);
        vod.clear().config(cfgA).load(new Callback() {
            @Override
            public void success() {
                aLoaded.countDown();
            }
        });
        assertTrue(aLoaded.await(5, TimeUnit.SECONDS));
        assertTrue(prewarmAStarted.await(5, TimeUnit.SECONDS));
        assertEquals(Util.md5(jarA), BaseLoader.get().getRecentJarKey());

        // Switch to Config B while A's JAR prewarm is still delayed
        Config cfgB = Config.find(urlB, BaseConfig.VOD);
        CountDownLatch bLoaded = new CountDownLatch(1);
        vod.clear().config(cfgB).load(new Callback() {
            @Override
            public void success() {
                bLoaded.countDown();
            }
        });
        assertTrue(bLoaded.await(5, TimeUnit.SECONDS));
        assertEquals(Util.md5(jarB), BaseLoader.get().getRecentJarKey());

        // Release delayed A prewarm -> must NOT overwrite recent key B
        releasePrewarmA.countDown();
        assertTrue(prewarmADone.await(5, TimeUnit.SECONDS));

        assertEquals("Active config URL must remain B", urlB, vod.getConfig().getUrl());
        assertEquals("Global BaseLoader recent JAR must still belong to B", Util.md5(jarB), BaseLoader.get().getRecentJarKey());
    }

    @Test
    public void staleCacheHitCannotPersistAfterNewerSourceSelection() throws Exception {
        Config a = Config.find("https://example.org/a.json", BaseConfig.VOD);
        Config b = Config.find("https://example.org/b.json", BaseConfig.VOD);
        CountDownLatch writingA = new CountDownLatch(1);
        CountDownLatch releaseA = new CountDownLatch(1);
        CountDownLatch savedA = new CountDownLatch(1);
        CountDownLatch stagedB = new CountDownLatch(1);
        CountDownLatch savedB = new CountDownLatch(1);
        RealPathVodConfig vod = new RealPathVodConfig(temp.getRoot()) {
            @Override
            protected void onBeforeCacheLockAcquire(int id, Config target) {
                if (target.equals(b)) stagedB.countDown();
            }

            @Override
            protected void updateConfigRecord(Config target) {
                if (target.equals(a)) {
                    writingA.countDown();
                    // A Room write already started is not cancelled by Future.cancel(true).
                    assertTrue(com.google.common.util.concurrent.Uninterruptibles.awaitUninterruptibly(
                            releaseA, 5, TimeUnit.SECONDS));
                }
                org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMillis(20));
                super.updateConfigRecord(target);
                (target.equals(a) ? savedA : savedB).countDown();
            }
        };
        String json = "{sites:[{key:'demo',type:3,api:'csp_Demo'}]}";
        VodConfig.writeConfigCacheAtomically(vod.configCacheFile(a.getUrl()), json);
        vod.putRemote(a.getUrl(), json);
        vod.putRemote(b.getUrl(), json);
        vod.config(a).startupLoad(new Callback());
        assertTrue(writingA.await(3, TimeUnit.SECONDS));
        try {
            vod.clear().config(b).load(new Callback());
            assertTrue("clear must not wait on record I/O", stagedB.await(3, TimeUnit.SECONDS));
            assertFalse("B cannot publish ahead of an in-progress A write", savedB.await(300, TimeUnit.MILLISECONDS));
        } finally {
            releaseA.countDown();
        }
        assertTrue(savedA.await(3, TimeUnit.SECONDS));
        assertTrue(savedB.await(3, TimeUnit.SECONDS));
        assertTrue(vod.awaitLastTaskDone());
        assertEquals(b.getUrl(), vod.getConfig().getUrl());
        assertEquals(b.getUrl(), Config.vod().getUrl());
        assertEquals(b.getUrl(), com.github.catvod.utils.Prefers.getString("config_0"));
    }

    @Test
    public void realStagingRejectsInvalidSectionStructuresAndPreservesCachedSitesAndDiskCache() throws Exception {
        assertTrue("Custom CSP registry should have no injected sites in clean test env",
                CustomCspSetting.load().getItems().isEmpty());

        String url = "https://example.com/real_schema_guard.json";
        String validCachedJson = "{\"sites\":[{\"key\":\"cached_real_site\",\"name\":\"CachedReal\",\"type\":3,\"api\":\"csp_CachedReal\"}]}";
        String[] badRemotePayloads = new String[]{
                "{\"sites\":[]}",
                "{\"proxy\":[]}",
                "{\"webHomeExtensions\":[]}",
                "{\"proxy\":{}}",
                "{\"proxy\":123}",
                "{\"webHomeExtensions\":{}}",
                "{\"webHomeExtensions\":123}",
                "{\"lives\":{}}",
                "{\"headers\":{}}"
        };

        RealPathVodConfig vod = new RealPathVodConfig(temp.getRoot());
        File cacheFile = vod.configCacheFile(url);

        for (String bad : badRemotePayloads) {
            VodConfig.writeConfigCacheAtomically(cacheFile, validCachedJson);
            vod.putRemote(url, bad);

            // 1. Direct load() with real production stageValidatedConfig must reject bad payload, fall back to cache, and keep disk cache intact.
            Config cfg = Config.find(url, BaseConfig.VOD);
            CountDownLatch loaded = new CountDownLatch(1);
            vod.clear().config(cfg).load(new Callback() {
                @Override
                public void success() {
                    loaded.countDown();
                }
            });
            assertTrue("load() should fall back to cached config for payload: " + bad, loaded.await(5, TimeUnit.SECONDS));
            assertTrue(vod.awaitLastTaskDone());
            assertEquals("Cached site must remain loaded via real staging for: " + bad, 1, vod.getSites().size());
            assertEquals("cached_real_site", vod.getSites().get(0).getKey());
            assertEquals("Disk cache must not be poisoned by: " + bad,
                    validCachedJson, new String(Files.readAllBytes(cacheFile.toPath()), StandardCharsets.UTF_8));

            // 2. startupLoad() background refresh with real production stageValidatedConfig must also reject bad payload and preserve active sites & disk cache.
            CountDownLatch startupLoaded = new CountDownLatch(1);
            vod.clear().config(cfg).startupLoad(new Callback() {
                @Override
                public void success() {
                    startupLoaded.countDown();
                }
            });
            assertTrue("startupLoad() should apply cached config for payload: " + bad, startupLoaded.await(5, TimeUnit.SECONDS));
            assertTrue(vod.awaitLastTaskDone());
            assertEquals("Active sites must not be wiped by invalid background refresh: " + bad, 1, vod.getSites().size());
            assertEquals("cached_real_site", vod.getSites().get(0).getKey());
            assertEquals("Disk cache must survive invalid background refresh: " + bad,
                    validCachedJson, new String(Files.readAllBytes(cacheFile.toPath()), StandardCharsets.UTF_8));
        }
    }
}
