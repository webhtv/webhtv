package com.fongmi.android.tv.api.config;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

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
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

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
        protected void writeCache(File file, String json) throws IOException {
            cacheWriter.write(file, json);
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
}
