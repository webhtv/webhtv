package com.fongmi.android.tv.api.config;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.assertThrows;

import com.fongmi.android.tv.bean.Config;
import com.fongmi.android.tv.impl.Callback;
import com.google.gson.JsonObject;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiConsumer;

public class VodConfigStartupCacheTest {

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

    private static Config newConfig(int id, String url) {
        Config c = new Config();
        c.setId(id);
        c.setUrl(url);
        return c;
    }

    @FunctionalInterface
    interface RemoteHandler {
        String fetch(Config config) throws Exception;
    }

    @FunctionalInterface
    interface CacheWriter {
        void write(File file, String json) throws IOException;
    }

    private class TestableVodConfig extends VodConfig {
        private final File cacheDir;
        private volatile RemoteHandler remoteHandler;
        private volatile CacheWriter cacheWriter = VodConfig::writeConfigCacheAtomically;
        private volatile Runnable stageHook;
        private volatile BiConsumer<Integer, Config> beforeCacheLockHook;
        private final AtomicReference<String> appliedSiteTag = new AtomicReference<>("");
        private final AtomicReference<Integer> appliedConfigId = new AtomicReference<>(-1);
        private final List<Integer> updatedConfigIds = new CopyOnWriteArrayList<>();
        private final List<Integer> eventConfigIds = new CopyOnWriteArrayList<>();
        private final List<CountDownLatch> taskDoneLatches = new CopyOnWriteArrayList<>();
        private volatile boolean loaded;

        TestableVodConfig(File cacheDir, RemoteHandler remoteHandler) {
            this.cacheDir = cacheDir;
            this.remoteHandler = remoteHandler;
        }

        void setRemoteHandler(RemoteHandler handler) {
            this.remoteHandler = handler;
        }

        void setCacheWriter(CacheWriter writer) {
            this.cacheWriter = writer;
        }

        void setStageHook(Runnable hook) {
            this.stageHook = hook;
        }

        void setBeforeCacheLockHook(BiConsumer<Integer, Config> hook) {
            this.beforeCacheLockHook = hook;
        }

        @Override
        protected File configCacheDir() {
            return cacheDir;
        }

        @Override
        protected boolean isLoaded() {
            return loaded;
        }

        @Override
        protected void beforeLoad() {
        }

        @Override
        protected void onLoadSuccess() {
        }

        @Override
        protected void startServer() {
        }

        @Override
        protected void cancelHttp(String tag) {
        }

        @Override
        protected void clearExternalResources() {
            loaded = false;
            appliedSiteTag.set("");
            appliedConfigId.set(-1);
        }

        @Override
        protected void notifyConfigNotice(Config target) {
        }

        @Override
        protected void reportLoadError(Config target, Throwable e, Callback callback) {
            callback.error(e.getMessage());
        }

        @Override
        protected Future<?> submitTask(Runnable task) {
            CountDownLatch done = new CountDownLatch(1);
            taskDoneLatches.add(done);
            return executor.submit(() -> {
                try {
                    task.run();
                } finally {
                    done.countDown();
                }
            });
        }

        @Override
        protected void postUi(Runnable action) {
            action.run();
        }

        @Override
        protected void updateConfigRecord(Config target) {
            updatedConfigIds.add(target.getId());
        }

        @Override
        protected void postEvent() {
            Config cur = getConfig();
            eventConfigIds.add(cur == null ? -1 : cur.getId());
        }

        @Override
        protected String fetchRemoteJson(Config config) throws Throwable {
            return remoteHandler.fetch(config);
        }

        @Override
        protected void onBeforeCacheLockAcquire(int id, Config config) {
            BiConsumer<Integer, Config> hook = beforeCacheLockHook;
            if (hook != null) hook.accept(id, config);
        }

        @Override
        protected void writeCache(File file, String json) throws IOException {
            cacheWriter.write(file, json);
        }

        @Override
        protected Object stageValidatedConfig(int id, Config config, JsonObject object, boolean enforceGeneration, String httpTag) {
            Runnable hook = stageHook;
            if (hook != null) hook.run();
            return null;
        }

        @Override
        protected void applyValidatedConfigLocked(Config config, JsonObject object) {
            String siteKey = object.getAsJsonArray("sites").get(0).getAsJsonObject().get("key").getAsString();
            appliedSiteTag.set(siteKey);
            appliedConfigId.set(config.getId());
            loaded = true;
        }
    }

    @Test
    public void sameSourceSearchWaitsForFirstResultWithoutCancellingHome() throws Exception {
        Config cfg = newConfig(1, "https://example.org/first.json");
        CountDownLatch fetching = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch searchStarted = new CountDownLatch(1);
        CountDownLatch home = new CountDownLatch(1);
        AtomicInteger reads = new AtomicInteger();
        TestableVodConfig vod = new TestableVodConfig(temp.getRoot(), c -> {
            reads.incrementAndGet();
            fetching.countDown();
            assertTrue(release.await(5, TimeUnit.SECONDS));
            return "{sites:[{key:'ready'}]}";
        });
        vod.config(cfg).startupLoad(new Callback() {
            @Override public void success() { home.countDown(); }
        });
        assertTrue(fetching.await(3, TimeUnit.SECONDS));
        vod.config(newConfig(cfg.getId(), cfg.getUrl())); // Same Room row, different Java instance.
        Future<?> search = executor.submit(() -> {
            searchStarted.countDown();
            vod.ensureLoaded();
            assertEquals("ready", vod.appliedSiteTag.get());
        });
        try {
            assertTrue(searchStarted.await(3, TimeUnit.SECONDS));
            assertFalse(vod.taskDoneLatches.get(0).await(300, TimeUnit.MILLISECONDS));
        } finally {
            release.countDown();
        }
        search.get(3, TimeUnit.SECONDS);
        assertTrue(home.await(3, TimeUnit.SECONDS));
        assertTrue(vod.taskDoneLatches.get(0).await(3, TimeUnit.SECONDS));
        assertEquals(1, reads.get());
        assertEquals(List.of(1), vod.eventConfigIds);
    }

    @Test
    public void sameSourceSearchReturnsWhileStartupRefreshIsStillBlocked() throws Exception {
        Config cfg = newConfig(7, "https://example.org/cache-first.json");
        CountDownLatch staged = new CountDownLatch(1);
        CountDownLatch releaseStage = new CountDownLatch(1);
        CountDownLatch refreshing = new CountDownLatch(1);
        CountDownLatch releaseRefresh = new CountDownLatch(1);
        CountDownLatch home = new CountDownLatch(1);
        String cached = "{sites:[{key:'cached'}]}";
        TestableVodConfig vod = new TestableVodConfig(temp.getRoot(), c -> {
            refreshing.countDown();
            assertTrue(releaseRefresh.await(5, TimeUnit.SECONDS));
            return cached;
        });
        vod.setStageHook(() -> {
            staged.countDown();
            assertTrue(com.google.common.util.concurrent.Uninterruptibles.awaitUninterruptibly(
                    releaseStage, 5, TimeUnit.SECONDS));
        });
        VodConfig.writeConfigCacheAtomically(vod.configCacheFile(cfg.getUrl()), cached);
        vod.config(cfg).startupLoad(new Callback() {
            @Override public void success() { home.countDown(); }
        });
        assertTrue(staged.await(3, TimeUnit.SECONDS));
        try {
            CountDownLatch started = new CountDownLatch(1);
            Future<?> search = executor.submit(() -> {
                started.countDown();
                vod.ensureLoaded();
                assertEquals("cached", vod.appliedSiteTag.get());
            });
            assertTrue(started.await(3, TimeUnit.SECONDS));
            assertFalse(refreshing.await(200, TimeUnit.MILLISECONDS));
            releaseStage.countDown();
            assertTrue(home.await(3, TimeUnit.SECONDS));
            assertTrue(refreshing.await(3, TimeUnit.SECONDS));
            search.get(2, TimeUnit.SECONDS);
            assertEquals(1, vod.taskDoneLatches.get(0).getCount());
        } finally {
            releaseStage.countDown();
            releaseRefresh.countDown();
        }
        assertTrue(vod.taskDoneLatches.get(0).await(3, TimeUnit.SECONDS));
    }

    @Test
    public void socketTimeoutUsesCacheOrReportsErrorButCancellationStaysSilent() throws Exception {
        Config cfg = newConfig(1, "https://example.org/timeout.json");
        TestableVodConfig vod = new TestableVodConfig(temp.getRoot(), c -> { throw new SocketTimeoutException("read timed out"); });
        AtomicInteger errors = new AtomicInteger();
        AtomicInteger successes = new AtomicInteger();
        Callback callback = new Callback() {
            @Override public void error(String msg) { errors.incrementAndGet(); }
            @Override public void success() { successes.incrementAndGet(); }
        };
        vod.config(cfg).load(callback);
        assertTrue(vod.taskDoneLatches.get(0).await(3, TimeUnit.SECONDS));
        assertEquals(1, errors.get());
        VodConfig.writeConfigCacheAtomically(vod.configCacheFile(cfg.getUrl()), "{sites:[{key:'fallback'}]}");
        vod.load(callback);
        assertTrue(vod.taskDoneLatches.get(1).await(3, TimeUnit.SECONDS));
        assertEquals(1, successes.get());
        assertEquals("fallback", vod.appliedSiteTag.get());
        assertFalse(vod.isCanceled(new RuntimeException(new SocketTimeoutException())));
        assertTrue(vod.isCanceled(new IOException("Canceled")));
        assertTrue(vod.isCanceled(new java.io.InterruptedIOException("interrupted")));
    }

    @Test
    public void emptyOptionalArraysNeedContentAndEveryDepotEntryNeedsAUrl() throws Exception {
        assertTrue(VodConfig.parseAndValidateVodObject("{sites:[{key:'ok'}],proxy:[],webHomeExtensions:[]}").has("sites"));
        for (String field : List.of("sites", "parses", "lives", "headers", "proxy", "rules", "doh",
                "hosts", "flags", "ads", "webHomeExtensions")) {
            assertThrows(field, Exception.class, () -> VodConfig.parseAndValidateVodObject("{" + field + ":[]}"));
        }
        assertThrows(Exception.class, () -> VodConfig.parseAndValidateVodObject("{hosts:[' '],proxy:[]}"));
        assertThrows(Exception.class, () -> VodConfig.parseAndValidateVodObject("{urls:[{url:'https://a'},{}]}"));
        assertThrows(Exception.class, () -> VodConfig.parseAndValidateVodObject("{urls:[{url:'https://a'},{url:' '}]}"));
    }

    @Test
    public void delayedBackgroundRefreshFromConfigADoesNotOverwriteSwitchedConfigB() throws Exception {
        Config configA = newConfig(1, "https://example.com/a.json");
        Config configB = newConfig(2, "https://example.com/b.json");
        String jsonA1 = "{\"sites\":[{\"key\":\"site_a_v1\"}]}";
        String jsonA2 = "{\"sites\":[{\"key\":\"site_a_v2\"}]}";
        String jsonB1 = "{\"sites\":[{\"key\":\"site_b_v1\"}]}";

        CountDownLatch cacheAApplied = new CountDownLatch(1);
        CountDownLatch fetchAEntered = new CountDownLatch(1);
        CountDownLatch releaseFetchA = new CountDownLatch(1);
        CountDownLatch fetchADone = new CountDownLatch(1);
        CountDownLatch loadBCompleted = new CountDownLatch(1);

        TestableVodConfig vod = new TestableVodConfig(temp.getRoot(), cfg -> {
            if (cfg.getId() == 1) {
                fetchAEntered.countDown();
                try {
                    // Simulate slow network for Config A even if interruption is ignored.
                    while (!releaseFetchA.await(5, TimeUnit.SECONDS)) {
                        break;
                    }
                } catch (InterruptedException ignored) {
                    // Intentionally continue after interrupt to prove generation guard alone prevents overwrite.
                    try {
                        releaseFetchA.await(5, TimeUnit.SECONDS);
                    } catch (InterruptedException ignored2) {
                    }
                }
                fetchADone.countDown();
                return jsonA2;
            }
            return jsonB1;
        });

        // Pre-seed valid cache for Config A
        VodConfig.writeConfigCacheAtomically(vod.configCacheFile(configA.getUrl()), jsonA1);

        vod.config(configA).startupLoad(new Callback() {
            @Override
            public void success() {
                cacheAApplied.countDown();
            }
        });

        assertTrue("Config A should apply cache promptly", cacheAApplied.await(3, TimeUnit.SECONDS));
        assertEquals("site_a_v1", vod.appliedSiteTag.get());
        assertTrue("Config A background refresh should be in-flight", fetchAEntered.await(3, TimeUnit.SECONDS));

        // User switches from Config A to Config B while A's background fetch is still blocked.
        vod.clear().config(configB).load(new Callback() {
            @Override
            public void success() {
                loadBCompleted.countDown();
            }
        });
        assertTrue("Config B should complete loading", loadBCompleted.await(3, TimeUnit.SECONDS));
        assertTrue("Config B runnable should exit", vod.taskDoneLatches.get(1).await(3, TimeUnit.SECONDS));
        assertEquals(Integer.valueOf(2), vod.appliedConfigId.get());
        assertEquals("site_b_v1", vod.appliedSiteTag.get());

        int updatesAfterB = vod.updatedConfigIds.size();
        int eventsAfterB = vod.eventConfigIds.size();

        // Release Config A's delayed response now that Config B is active and wait for A's worker to exit.
        releaseFetchA.countDown();
        assertTrue("Config A fetch should finish", fetchADone.await(3, TimeUnit.SECONDS));
        assertTrue("Config A runnable should exit", vod.taskDoneLatches.get(0).await(3, TimeUnit.SECONDS));

        assertEquals("Active config must remain Config B", 2, vod.getConfig().getId());
        assertEquals("Applied config id must remain Config B", Integer.valueOf(2), vod.appliedConfigId.get());
        assertEquals("Applied sites must NOT be overwritten by late Config A refresh", "site_b_v1", vod.appliedSiteTag.get());
        assertEquals("Stale Config A must not trigger extra update()", updatesAfterB, vod.updatedConfigIds.size());
        assertEquals("Stale Config A must not trigger extra postEvent()", eventsAfterB, vod.eventConfigIds.size());
        assertEquals("Config A cache file must not be mutated by invalidated task", jsonA1,
                new String(Files.readAllBytes(vod.configCacheFile(configA.getUrl()).toPath()), StandardCharsets.UTF_8));
    }

    @Test
    public void startupBackgroundRefreshMsgErrorPreservesDiskCache() throws Exception {
        Config configA = newConfig(1, "https://example.com/a.json");
        String validJson = "{\"sites\":[{\"key\":\"site_good\"}]}";
        String msgErrorJson = "{\"msg\":\"temporary server error\"}";
        CountDownLatch cacheApplied = new CountDownLatch(1);
        CountDownLatch bgFetched = new CountDownLatch(1);

        TestableVodConfig vod = new TestableVodConfig(temp.getRoot(), cfg -> {
            bgFetched.countDown();
            return msgErrorJson;
        });
        File cacheFile = vod.configCacheFile(configA.getUrl());
        VodConfig.writeConfigCacheAtomically(cacheFile, validJson);

        vod.config(configA).startupLoad(new Callback() {
            @Override
            public void success() {
                cacheApplied.countDown();
            }
        });

        assertTrue(cacheApplied.await(3, TimeUnit.SECONDS));
        assertTrue(bgFetched.await(3, TimeUnit.SECONDS));
        assertTrue(vod.taskDoneLatches.get(0).await(3, TimeUnit.SECONDS));

        assertEquals("site_good", vod.appliedSiteTag.get());
        assertEquals("Background refresh msg error must not overwrite valid disk cache",
                validJson, new String(Files.readAllBytes(cacheFile.toPath()), StandardCharsets.UTF_8));
    }

    @Test
    public void serverMsgErrorResponsePreservesLastKnownGoodCacheAndFallsBackCleanly() throws Exception {
        Config configA = newConfig(1, "https://example.com/a.json");
        String validJson = "{\"sites\":[{\"key\":\"site_good\"}]}";
        String msgErrorJson = "{\"msg\":\"server maintenance\"}";

        TestableVodConfig vod = new TestableVodConfig(temp.getRoot(), cfg -> msgErrorJson);
        File cacheFile = vod.configCacheFile(configA.getUrl());
        VodConfig.writeConfigCacheAtomically(cacheFile, validJson);

        CountDownLatch loaded = new CountDownLatch(1);
        vod.config(configA).load(new Callback() {
            @Override
            public void success() {
                loaded.countDown();
            }
        });

        assertTrue("load() should fall back to preserved good cache on msg error", loaded.await(3, TimeUnit.SECONDS));
        assertEquals("site_good", vod.appliedSiteTag.get());
        assertEquals("Disk cache must remain the last validated JSON, not msg error",
                validJson, new String(Files.readAllBytes(cacheFile.toPath()), StandardCharsets.UTF_8));
    }

    @Test
    public void invalidJsonAndGatewayErrorJsonPreserveExistingCache() throws Exception {
        Config configA = newConfig(1, "https://example.com/a.json");
        String validJson = "{\"sites\":[{\"key\":\"site_good\"}]}";
        String[] badPayloads = new String[]{
                "{\"sites\":[",
                "<html>502 Bad Gateway</html>",
                "{\"code\":502,\"error\":\"bad gateway\"}",
                "plain-unquoted-text"
        };

        for (String bad : badPayloads) {
            TestableVodConfig vod = new TestableVodConfig(temp.getRoot(), cfg -> bad);
            File cacheFile = vod.configCacheFile(configA.getUrl());
            VodConfig.writeConfigCacheAtomically(cacheFile, validJson);

            CountDownLatch loaded = new CountDownLatch(1);
            vod.config(configA).load(new Callback() {
                @Override
                public void success() {
                    loaded.countDown();
                }
            });

            assertTrue("Should fall back to valid cache for payload: " + bad, loaded.await(3, TimeUnit.SECONDS));
            assertEquals("site_good", vod.appliedSiteTag.get());
            assertEquals("Disk cache must stay untouched for payload: " + bad,
                    validJson, new String(Files.readAllBytes(cacheFile.toPath()), StandardCharsets.UTF_8));
        }
    }

    @Test
    public void cacheWriteFailurePreservesPreviousValidCacheWithNoTempLeak() throws Exception {
        Config configA = newConfig(1, "https://example.com/a.json");
        String oldValidJson = "{\"sites\":[{\"key\":\"site_v1\"}]}";
        String newValidJson = "{\"sites\":[{\"key\":\"site_v2\"}]}";

        TestableVodConfig vod = new TestableVodConfig(temp.getRoot(), cfg -> newValidJson);
        File cacheFile = vod.configCacheFile(configA.getUrl());
        VodConfig.writeConfigCacheAtomically(cacheFile, oldValidJson);

        // Simulate disk-full IOException when writing new cache
        vod.setCacheWriter((file, json) -> {
            throw new IOException("No space left on device");
        });

        CountDownLatch loaded = new CountDownLatch(1);
        vod.config(configA).load(new Callback() {
            @Override
            public void success() {
                loaded.countDown();
            }
        });

        assertTrue("Valid remote config should still load in-memory even if cache write fails", loaded.await(3, TimeUnit.SECONDS));
        assertEquals("site_v2", vod.appliedSiteTag.get());
        assertEquals("Previous valid cache file must remain intact on write failure",
                oldValidJson, new String(Files.readAllBytes(cacheFile.toPath()), StandardCharsets.UTF_8));

        File[] files = temp.getRoot().listFiles();
        assertTrue(files != null);
        for (File f : files) {
            assertFalse("No leftover .tmp files should remain: " + f.getName(), f.getName().contains(".tmp."));
        }
    }

    @Test
    public void emptyLivePlaceholdersDoNotBlockVodOrTriggerLiveSync() throws Exception {
        JsonObject vod = VodConfig.parseAndValidateVodObject("{sites:[{key:'ok'}],lives:[{}]}");
        assertTrue(vod.has("sites"));
        assertTrue(vod.getAsJsonArray("lives").isEmpty());

        JsonObject mixed = VodConfig.parseAndValidateVodObject("{lives:[{},{name:'TV',url:'live.txt'}]}");
        assertEquals(1, mixed.getAsJsonArray("lives").size());
        assertEquals("TV", mixed.getAsJsonArray("lives").get(0).getAsJsonObject().get("name").getAsString());
        assertThrows(IllegalArgumentException.class, () -> VodConfig.parseAndValidateVodObject("{lives:[{},{}]}"));
        assertThrows(IllegalArgumentException.class, () -> VodConfig.parseAndValidateVodObject("{sites:[{key:'ok'}],lives:[{},1]}"));
        assertThrows(IllegalArgumentException.class, () -> VodConfig.parseAndValidateVodObject("{sites:[{key:'ok'}],lives:{}}"));
    }

    @Test
    public void lenientTvBoxConfigWithCommentsRemainsCompatibleWhileInvalidPayloadsStillFail() throws Exception {
        String tvBoxWithComments = "// TVBox comment\n{\n  sites: [{'key': 's1', 'name': 'Site1'}]\n}\n";
        JsonObject parsed = VodConfig.parseAndValidateVodObject(tvBoxWithComments);
        assertEquals("s1", parsed.getAsJsonArray("sites").get(0).getAsJsonObject().get("key").getAsString());

        // Trailing non-comment garbage after JSON object is still rejected
        boolean failed = false;
        try {
            VodConfig.parseAndValidateVodObject("{\"sites\":[]} trailing-garbage");
        } catch (Throwable expected) {
            failed = true;
        }
        assertTrue("Trailing garbage must be rejected", failed);

        // Proxy-only or webHomeExtensions-only payloads with valid business structure remain accepted (M5)
        assertTrue(VodConfig.parseAndValidateVodObject("{\"proxy\":[\"http://127.0.0.1:8080\"]}").has("proxy"));
        assertThrows(Exception.class, () -> VodConfig.parseAndValidateVodObject("{\"webHomeExtensions\":[]}"));
        assertTrue(VodConfig.parseAndValidateVodObject("{\"webHomeExtensions\":{\"code\":\"console.log(1)\",\"js\":null}}").has("webHomeExtensions"));
        assertTrue(VodConfig.parseAndValidateVodObject("{\"spider\":\"\",\"wallpaper\":null,\"proxy\":\"\",\"lives\":\"\",\"webHomeExtensions\":\"\",\"sites\":[{\"key\":\"s1\"},{}]}").has("sites"));

        // Malformed section types / empty placeholder objects must be rejected instead of poisoning cache
        String[] malformedPayloads = new String[]{
                "{\"proxy\":{}}",
                "{\"proxy\":123}",
                "{\"proxy\":\"\"}",
                "{\"proxy\":[{}]}",
                "{\"headers\":{}}",
                "{\"rules\":false}",
                "{\"doh\":123}",
                "{\"webHomeExtensions\":{}}",
                "{\"webHomeExtensions\":{\"id\":\"no_script_or_url\"}}",
                "{\"webHomeExtensions\":123}",
                "{\"webHomeExtensions\":[{}]}",
                "{\"lives\":{}}",
                "{\"lives\":\"https://example.com/live.txt\"}",
                "{\"parses\":{}}",
                "{\"sites\":{}}",
                "{\"hosts\":{}}",
                "{\"ads\":123}",
                "{\"flags\":[{}]}",
                "{\"spider\":{}}",
                "{\"spider\":\"\"}",
                "{\"wallpaper\":[]}",
                "{\"urls\":[{}]}"
        };
        for (String bad : malformedPayloads) {
            boolean rejected = false;
            try {
                VodConfig.parseAndValidateVodObject(bad);
            } catch (Throwable expected) {
                rejected = true;
            }
            assertTrue("Malformed config section must be rejected: " + bad, rejected);
        }

        // Empty URL produces null cache file instead of vod_empty.json (L3)
        TestableVodConfig vod = new TestableVodConfig(temp.getRoot(), cfg -> "{}");
        assertNull("Empty URL must not produce a shared vod_empty.json cache file", vod.configCacheFile(""));
    }

    @Test
    public void clearDoesNotBlockWhileConfigStagingIsInFlight() throws Exception {
        Config configA = newConfig(1, "https://example.com/slow_stage.json");
        CountDownLatch inStage = new CountDownLatch(1);
        CountDownLatch releaseStage = new CountDownLatch(1);

        TestableVodConfig vod = new TestableVodConfig(temp.getRoot(), cfg -> "{\"sites\":[{\"key\":\"slow_site\"}]}");
        vod.setStageHook(() -> {
            inStage.countDown();
            try {
                releaseStage.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException ignored) {
            }
        });

        vod.config(configA).load(new Callback());
        assertTrue("Staging should begin outside stateLock", inStage.await(3, TimeUnit.SECONDS));

        // Main-thread clear() must NOT block on staging I/O (C2)
        long start = System.currentTimeMillis();
        vod.clear();
        long elapsed = System.currentTimeMillis() - start;
        assertTrue("clear() must return promptly while staging is blocked (took " + elapsed + "ms)", elapsed < 300);

        releaseStage.countDown();
        assertTrue(vod.taskDoneLatches.get(0).await(3, TimeUnit.SECONDS));
        assertEquals("Cleared stale task must not commit staged site", "", vod.appliedSiteTag.get());
    }

    @Test
    public void realAtomicCacheWriteFailureCleansUpTempFile() throws Exception {
        // Point cacheFile at an existing non-empty directory so Download.moveAtomically fails
        File blockingDir = new File(temp.getRoot(), "vod_blocked.json");
        assertTrue(blockingDir.mkdir());
        Files.write(new File(blockingDir, "keep").toPath(), "x".getBytes(StandardCharsets.UTF_8));

        boolean threw = false;
        try {
            VodConfig.writeConfigCacheAtomically(blockingDir, "{\"sites\":[]}");
        } catch (IOException expected) {
            threw = true;
        }
        assertTrue("Swapping over non-empty directory must throw IOException", threw);
        File[] files = temp.getRoot().listFiles();
        assertTrue(files != null);
        for (File f : files) {
            assertFalse("Real atomic writer must clean up .tmp file on failure: " + f.getName(), f.getName().contains(".tmp."));
        }
    }

    @Test
    public void staleSameUrlTaskPausedBeforeCacheLockDoesNotOverwriteNewerSameUrlCache() throws Exception {
        String sameUrl = "https://example.com/same_source.json";
        Config cfgRun1 = newConfig(1, sameUrl);
        Config cfgRun2 = newConfig(1, sameUrl);
        String jsonV1 = "{\"sites\":[{\"key\":\"site_v1\"}]}";
        String jsonV2 = "{\"sites\":[{\"key\":\"site_v2\"}]}";

        CountDownLatch taskAPausedBeforeLock = new CountDownLatch(1);
        CountDownLatch releaseTaskACacheWrite = new CountDownLatch(1);
        CountDownLatch taskBLoaded = new CountDownLatch(1);
        AtomicReference<String> currentRemote = new AtomicReference<>(jsonV1);

        TestableVodConfig vod = new TestableVodConfig(temp.getRoot(), cfg -> currentRemote.get());
        vod.setBeforeCacheLockHook((id, cfg) -> {
            if (id == 1) {
                taskAPausedBeforeLock.countDown();
                try {
                    releaseTaskACacheWrite.await(5, TimeUnit.SECONDS);
                } catch (InterruptedException ignored) {
                }
            }
        });

        // Start Task A (id=1) for sameUrl; it commits v1 in-memory, passes outer check, and pauses right before cacheWriteLock.
        vod.config(cfgRun1).load(new Callback());
        assertTrue("Task A should pause right before acquiring cacheWriteLock", taskAPausedBeforeLock.await(3, TimeUnit.SECONDS));

        // Now remote updates to v2, and Task B (id=2) reloads the EXACT SAME URL and writes v2 to vod_<md5(sameUrl)>.json.
        currentRemote.set(jsonV2);
        vod.clear().config(cfgRun2).load(new Callback() {
            @Override
            public void success() {
                taskBLoaded.countDown();
            }
        });
        assertTrue("Task B for same URL should finish and write v2 cache", taskBLoaded.await(3, TimeUnit.SECONDS));
        assertTrue(vod.taskDoneLatches.get(1).await(3, TimeUnit.SECONDS));

        File sharedCacheFile = vod.configCacheFile(sameUrl);
        assertEquals(jsonV2, new String(Files.readAllBytes(sharedCacheFile.toPath()), StandardCharsets.UTF_8));

        // Release Task A into cacheWriteLock -> generation & monotonic taskId re-check inside lock must reject stale v1 write.
        releaseTaskACacheWrite.countDown();
        assertTrue("Task A worker should exit cleanly", vod.taskDoneLatches.get(0).await(3, TimeUnit.SECONDS));

        assertEquals("In-memory active site must remain v2", "site_v2", vod.appliedSiteTag.get());
        assertEquals("Same-URL disk cache must retain newer v2 JSON and NOT be overwritten by stale Task A",
                jsonV2, new String(Files.readAllBytes(sharedCacheFile.toPath()), StandardCharsets.UTF_8));
    }
}
