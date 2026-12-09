package com.fongmi.android.tv.player.exo;

import static org.junit.Assert.*;

import androidx.media3.datasource.cache.NoOpCacheEvictor;
import androidx.media3.datasource.cache.SimpleCache;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.bean.Result;
import com.github.catvod.Init;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.*;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import android.util.Base64;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

import okhttp3.*;
import okhttp3.mockwebserver.*;
import okio.Buffer;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = LocalProxyPreloadTaskTest.TestApp.class)
@LooperMode(LooperMode.Mode.PAUSED)
public class LocalProxyPreloadTaskTest {
    public static class TestApp extends App { @Override public void onCreate() { Init.set(this); } }
    @Rule public TemporaryFolder temporary = new TemporaryFolder();
    private MockWebServer server;
    private OkHttpClient client;
    private SimpleCache cache;
    private String origin;
    private final List<RecordedRequest> requests = new CopyOnWriteArrayList<>();
    private final List<Call> calls = new CopyOnWriteArrayList<>();
    private final Set<String> tasks = ConcurrentHashMap.newKeySet();
    private final List<LocalProxyPreloadTask> adapters = new ArrayList<>();
    private final AtomicBoolean allowed = new AtomicBoolean(true);
    private final CountDownLatch streaming = new CountDownLatch(1);
    private final CountDownLatch deleted = new CountDownLatch(1);
    private volatile JsonObject registration;
    private volatile String signature = "catvod-video-stream-proxy";
    private volatile String statusOverride;
    private volatile String responseUrl;
    private volatile boolean slow;
    private volatile boolean redirect;
    private volatile String mediaType = "video/mp4";
    private volatile long mediaHeadersDelaySeconds;
    private volatile String versionOverride;
    private static final int LIMIT = 2 * 1024 * 1024;

    @Before public void setup() throws Exception {
        int port = -1;
        for (int candidate = 5000; candidate <= 5009; candidate++) {
            try (ServerSocket probe = new ServerSocket(candidate, 1, InetAddress.getByName("127.0.0.1"))) { port = candidate; break; }
            catch (IOException occupied) { }
        }
        assertTrue("No fixture port available", port >= 5000);
        server = new MockWebServer();
        server.start(InetAddress.getByName("127.0.0.1"), port);
        origin = "http://127.0.0.1:" + port;
        client = new OkHttpClient.Builder().addInterceptor(chain -> {
            throw new AssertionError("Application interceptor must not reach local helper");
        }).addNetworkInterceptor(chain -> {
            throw new AssertionError("Network interceptor must not reach local helper");
        }).build();
        tasks.add("current");
        server.setDispatcher(new okhttp3.mockwebserver.Dispatcher() {
            @Override public MockResponse dispatch(RecordedRequest request) {
                requests.add(request);
                String path = request.getPath();
                if (path.startsWith("/source-refresh")) return json("{\"parse\":0,\"url\":\"https://remotefixture.example/fresh.mp4\",\"format\":\"video/mp4\"}");
                if ("/version".equals(path)) return json(versionOverride != null ? versionOverride : "{\"server\":\"VideoStreamProxy\",\"signature\":\"" + signature
                        + "\",\"version\":1,\"port\":" + server.getPort() + "}");
                if ("/status".equals(path)) return json(statusOverride != null ? statusOverride :
                        "{\"current\":{\"url\":\"https://remotefixture.example/current.mp4\",\"headers\":{},"
                        + "\"concurrency\":6,\"chunkSize\":1048576,\"prefetchSegments\":3,\"segmentRetryCount\":2,"
                        + "\"passthrough\":false,\"preferredContentType\":\"video/mp4\",\"cloudDriveType\":\"fixture\"}}");
                if ("POST".equals(request.getMethod()) && "/task/additional".equals(path)) {
                    registration = JsonParser.parseString(request.getBody().readUtf8()).getAsJsonObject();
                    String id = registration.get("taskId").getAsString(); tasks.add(id);
                    return json("{\"taskId\":\"" + id + "\",\"url\":\"" + (responseUrl == null ? "/proxy/" + id : responseUrl) + "\"}");
                }
                if ("DELETE".equals(request.getMethod()) && path.startsWith("/task/")) {
                    tasks.remove(path.substring(6)); deleted.countDown(); return json("{}");
                }
                if ("GET".equals(request.getMethod()) && (path.startsWith("/proxy/") || path.startsWith("/cenc/"))) {
                    streaming.countDown();
                    if (redirect) return new MockResponse().setResponseCode(302).addHeader("Location", "https://remotefixture.example/leak");
                    String range = request.getHeader("Range");
                    if (range == null) return new MockResponse().setResponseCode(400);
                    String[] bounds = range.substring(6).split("-");
                    int start = Integer.parseInt(bounds[0]); int end = bounds.length > 1 ? Integer.parseInt(bounds[1]) : LIMIT * 4 - 1;
                    int size = end - start + 1;
                    var response = new MockResponse().setHeadersDelay(mediaHeadersDelaySeconds, TimeUnit.SECONDS)
                            .setResponseCode(206).addHeader("Content-Type", mediaType)
                            .addHeader("Content-Range", "bytes " + start + "-" + end + "/" + (LIMIT * 4))
                            .setBody(new Buffer().write(new byte[size]));
                    return slow ? response.throttleBody(1024, 1, TimeUnit.SECONDS) : response;
                }
                return new MockResponse().setResponseCode(404);
            }
        });
        cache = new SimpleCache(temporary.newFolder("cache"), new NoOpCacheEvictor());
    }

    @After public void cleanup() throws Exception {
        var idle = new CountDownLatch(1);
        client.dispatcher().setIdleCallback(idle::countDown);
        for (var task : adapters) task.close();
        if (client.dispatcher().runningCallsCount() > 0 || client.dispatcher().queuedCallsCount() > 0)
            assertTrue("Cleanup I/O did not finish", idle.await(5, TimeUnit.SECONDS));
        client.dispatcher().executorService().shutdownNow();
        assertTrue(client.dispatcher().executorService().awaitTermination(5, TimeUnit.SECONDS));
        client.connectionPool().evictAll();
        cache.release();
        server.shutdown();
    }

    private MockResponse json(String value) { return new MockResponse().addHeader("Content-Type", "application/json").setBody(value); }
    private LocalProxyPreloadTask open() throws IOException {
        var task = LocalProxyPreloadTask.open(origin + "/proxy/type/6/1024/current.iso", client, calls::add, allowed::get);
        adapters.add(task); return task;
    }
    private Result source() {
        return Result.fromJson("{\"url\":\"https://remotefixture.example/movie.mp4\",\"parse\":0,\"flag\":\"line\","
                + "\"format\":\"video/mp4\",\"header\":{\"Authorization\":\"fixture-token\",\"X-Origin\":\"result\"},"
                + "\"subs\":[{\"url\":\"https://remotefixture.example/sub.srt\",\"name\":\"English\"}],"
                + "\"danmaku\":[{\"url\":\"https://remotefixture.example/comments.xml\"}]}");
    }
    private void expectRefused(Callable<?> action) throws Exception {
        try { action.call(); fail("Expected refusal"); } catch (IOException expected) { assertFalse(expected.getMessage().contains("fixture-token")); }
    }
    private long posts() { return requests.stream().filter(r -> "POST".equals(r.getMethod())).count(); }

    private String token(String value) {
        return Base64.encodeToString(value.getBytes(StandardCharsets.UTF_8), Base64.URL_SAFE | Base64.NO_PADDING | Base64.NO_WRAP);
    }
    private LocalProxyPreloadTask openCenc() throws IOException {
        var task = LocalProxyPreloadTask.open(origin + "/cenc/" + token("current") + "/video.mp4", client, calls::add, allowed::get);
        adapters.add(task); return task;
    }

    private Object queueLease(LocalProxyPreloadTask task, String mediaId, java.util.function.BooleanSupplier permission) throws Exception {
        return LocalProxyPreloadTask.class.getMethod("queueLease", String.class, java.util.function.BooleanSupplier.class)
                .invoke(task, mediaId, permission);
    }

    private androidx.media3.datasource.DataSource queuedSource(Object lease) throws Exception {
        var factory = (androidx.media3.datasource.DataSource.Factory) lease.getClass()
                .getMethod("dataSourceFactory", androidx.media3.datasource.cache.Cache.class).invoke(lease, cache);
        return factory.createDataSource();
    }

    @Test public void queuedMediaReadsOnlyTheExactOwnedHelperUriWithoutOriginCredentials() throws Exception {
        var task = open(); task.register(source(), Map.of()); task.warm(cache, 64 * 1024);
        var permission = new AtomicBoolean(true);
        Object lease = queueLease(task, "queue:e2", permission::get);
        var data = queuedSource(lease);
        try {
            expectRefused(() -> data.open(new androidx.media3.datasource.DataSpec.Builder()
                    .setUri(origin + "/proxy/current").setLength(1024).build()));
            data.open(new androidx.media3.datasource.DataSpec.Builder().setUri(task.playbackUrl())
                    .setPosition(64 * 1024).setLength(4096).build());
            byte[] buffer = new byte[4096]; assertEquals(4096, data.read(buffer, 0, buffer.length));
            var request = requests.get(requests.size() - 1);
            assertEquals(task.playbackUrl(), origin + request.getPath());
            assertNull(request.getHeader("Authorization")); assertNull(request.getHeader("Cookie"));
        } finally { data.close(); ((AutoCloseable) lease).close(); }
        assertEquals("queue cancellation must preserve raw fallback's task", 2, tasks.size());
    }

    @Test public void queuedCancellationStopsReadsButKeepsTheOrdinaryFallbackTask() throws Exception {
        var task = open(); task.register(source(), Map.of()); task.warm(cache, 64 * 1024);
        Object lease = queueLease(task, "queue:e2", () -> true); slow = true;
        var data = queuedSource(lease); var executor = Executors.newSingleThreadExecutor();
        var reading = new CountDownLatch(1);
        Future<?> future = executor.submit(() -> {
            try {
                data.open(new androidx.media3.datasource.DataSpec.Builder().setUri(task.playbackUrl())
                        .setPosition(64 * 1024).setLength(4096).build());
                reading.countDown(); byte[] b = new byte[4096]; while (data.read(b, 0, b.length) != -1) { }
            } catch (IOException expected) { } finally { try { data.close(); } catch (IOException ignored) { } }
        });
        try {
            assertTrue(reading.await(3, TimeUnit.SECONDS)); ((AutoCloseable) lease).close();
            future.get(2, TimeUnit.SECONDS);
            assertEquals(2, tasks.size()); assertEquals(0, requests.stream().filter(r -> "DELETE".equals(r.getMethod())).count());
        } finally { ((AutoCloseable) lease).close(); executor.shutdownNow(); }
    }

    @Test public void activatedQueueOwnsTaskBeyondPredecessorPermissionUntilPlaybackRelease() throws Exception {
        var task = open(); task.register(source(), Map.of()); task.warm(cache, 64 * 1024);
        var permission = new AtomicBoolean(true); Object lease = queueLease(task, "queue:e2", permission::get);
        var activate = lease.getClass().getMethod("activate", String.class);
        assertFalse((Boolean) activate.invoke(lease, "wrong:e3"));
        assertTrue((Boolean) activate.invoke(lease, "queue:e2"));
        permission.set(false); allowed.set(false); task.close();
        var data = queuedSource(lease);
        try {
            data.open(new androidx.media3.datasource.DataSpec.Builder().setUri(task.playbackUrl())
                    .setPosition(64 * 1024).setLength(4096).build());
            byte[] b = new byte[4096]; assertEquals(4096, data.read(b, 0, b.length));
        } finally { data.close(); ((AutoCloseable) lease).close(); }
        assertTrue(deleted.await(3, TimeUnit.SECONDS)); assertEquals(Set.of("current"), tasks);
    }

    @Test public void revokedQueuedPermissionRefusesEvenAnAlreadyCachedPrefix() throws Exception {
        var task = open(); task.register(source(), Map.of()); task.warm(cache, 64 * 1024);
        var permission = new AtomicBoolean(true); Object lease = queueLease(task, "queue:e2", permission::get);
        var data = queuedSource(lease); permission.set(false);
        try {
            expectRefused(() -> data.open(new androidx.media3.datasource.DataSpec.Builder()
                    .setUri(task.playbackUrl()).setLength(4096).build()));
        } finally { data.close(); ((AutoCloseable) lease).close(); }
        assertEquals(2, tasks.size());
    }

    @Test public void overlappingLocalPlayerRefreshPreservesTheOriginalPlaybackRestore() throws Exception {
        var site = new com.fongmi.android.tv.bean.Site(); site.setKey("local-overlap-fixture"); site.setType(4); site.setApi(origin + "/source-refresh");
        var config = com.fongmi.android.tv.api.config.VodConfig.get();
        Object oldSites = org.robolectric.util.ReflectionHelpers.getField(config, "sites");
        boolean enabled = com.fongmi.android.tv.setting.PreloadSetting.isNextEpisodePreload();
        com.fongmi.android.tv.setting.PreloadSetting.putNextEpisodePreload(true);
        org.robolectric.util.ReflectionHelpers.setField(config, "sites", List.of(site));
        Class<?> unsafeType = Class.forName("sun.misc.Unsafe");
        var unsafeField = unsafeType.getDeclaredField("theUnsafe"); unsafeField.setAccessible(true);
        var manager = (com.fongmi.android.tv.player.PlayerManager) unsafeType.getMethod("allocateInstance", Class.class)
                .invoke(unsafeField.get(null), com.fongmi.android.tv.player.PlayerManager.class);
        com.fongmi.android.tv.api.SiteApi.PreparedVodPlayer prepared = null;
        try {
            var task = open(); var original = source(); var rewritten = task.register(original, Map.of()); task.warm(cache, 64 * 1024);
            var raw = new com.fongmi.android.tv.api.SiteApi.PreparedVodPlayer(site, 4, site.getKey(), site.getApi(), site.getExt(),
                    "line", "original-episode", com.fongmi.android.tv.api.config.VodConfig.getCid(), site.getHeader(), config.getFlags(),
                    android.os.SystemClock.elapsedRealtime(), App.gson().toJson(original));
            prepared = com.fongmi.android.tv.api.SiteApi.bindLocalProxyPrepared(raw, rewritten, task, origin + "/proxy/current");
            Result queued = com.fongmi.android.tv.api.SiteApi.prepareLocalProxyQueueResult(prepared); assertNotNull(queued);
            org.robolectric.util.ReflectionHelpers.setField(manager, "spec",
                    com.fongmi.android.tv.player.engine.PlaySpec.from(queued, "work", androidx.media3.common.MediaMetadata.EMPTY));
            org.robolectric.util.ReflectionHelpers.setField(manager, "playerType", com.fongmi.android.tv.setting.PlayerSetting.MPV);
            var refresh = com.fongmi.android.tv.player.PlayerManager.class.getDeclaredMethod("refreshLocalProxyForPlayerSwitch", long.class, float.class, boolean.class);
            refresh.setAccessible(true);
            refresh.invoke(manager, 120_000L, 1.5f, true);
            assertEquals(120_000L, org.robolectric.util.ReflectionHelpers.<Long>getField(manager, "pendingSwitchPositionMs").longValue());
            org.robolectric.util.ReflectionHelpers.setField(manager, "prepareSeq", 1);
            refresh.invoke(manager, 0L, 1f, false);
            assertEquals("empty replacement player must not overwrite the original continuation position", 120_000L,
                    org.robolectric.util.ReflectionHelpers.<Long>getField(manager, "pendingSwitchPositionMs").longValue());
            assertEquals(1.5f, org.robolectric.util.ReflectionHelpers.<Float>getField(manager, "pendingSwitchSpeed"), 0f);
            assertTrue("original repeat mode must survive overlapping asynchronous switches",
                    org.robolectric.util.ReflectionHelpers.<Boolean>getField(manager, "pendingSwitchRepeat"));
        } finally {
            org.robolectric.util.ReflectionHelpers.setField(manager, "spec", null);
            org.robolectric.util.ReflectionHelpers.setField(manager, "prepareSeq", 2);
            com.fongmi.android.tv.api.SiteApi.releaseLocalProxyPrepared(prepared);
            org.robolectric.util.ReflectionHelpers.setField(config, "sites", oldSites);
            com.fongmi.android.tv.setting.PreloadSetting.putNextEpisodePreload(enabled);
        }
    }

    @Test public void switchedPlayerResolvesTheOriginalEpisodeNotTheDeletedProxyUri() throws Exception {
        var site = new com.fongmi.android.tv.bean.Site(); site.setKey("local-switch-fixture"); site.setType(4); site.setApi(origin + "/source-refresh");
        var config = com.fongmi.android.tv.api.config.VodConfig.get();
        Object oldSites = org.robolectric.util.ReflectionHelpers.getField(config, "sites");
        var network = com.github.catvod.net.OkHttp.get();
        Object oldPlayer = org.robolectric.util.ReflectionHelpers.getField(network, "player");
        Object oldClient = org.robolectric.util.ReflectionHelpers.getField(network, "client");
        boolean enabled = com.fongmi.android.tv.setting.PreloadSetting.isNextEpisodePreload();
        var freshClient = new OkHttpClient.Builder().proxy(java.net.Proxy.NO_PROXY).build();
        com.fongmi.android.tv.setting.PreloadSetting.putNextEpisodePreload(true);
        org.robolectric.util.ReflectionHelpers.setField(config, "sites", List.of(site));
        org.robolectric.util.ReflectionHelpers.setField(network, "player", freshClient);
        org.robolectric.util.ReflectionHelpers.setField(network, "client", freshClient);
        com.fongmi.android.tv.api.SiteApi.PreparedVodPlayer prepared = null;
        try {
            var task = open(); var original = source(); var rewritten = task.register(original, Map.of()); task.warm(cache, 64 * 1024);
            var raw = new com.fongmi.android.tv.api.SiteApi.PreparedVodPlayer(site, 4, site.getKey(), site.getApi(), site.getExt(),
                    "line", "original-episode", com.fongmi.android.tv.api.config.VodConfig.getCid(), site.getHeader(), config.getFlags(),
                    android.os.SystemClock.elapsedRealtime(), App.gson().toJson(original));
            prepared = com.fongmi.android.tv.api.SiteApi.bindLocalProxyPrepared(raw, rewritten, task, origin + "/proxy/current");
            Result queued = com.fongmi.android.tv.api.SiteApi.prepareLocalProxyQueueResult(prepared); assertNotNull(queued);
            var lease = com.fongmi.android.tv.api.SiteApi.leaseLocalProxyQueue(prepared, "queue:next", () -> true);
            assertTrue(lease.activate("queue:next")); lease.close();
            assertTrue(deleted.await(3, TimeUnit.SECONDS)); assertEquals(Set.of("current"), tasks);
            com.fongmi.android.tv.api.SiteApi.releaseLocalProxyPrepared(prepared);
            var refresh = com.fongmi.android.tv.api.SiteApi.class.getMethod("refreshLocalProxyQueueResult", Result.class, int.class);
            Result fresh = (Result) refresh.invoke(null, queued, com.fongmi.android.tv.setting.PlayerSetting.MPV);
            assertEquals("https://remotefixture.example/fresh.mp4", fresh.getRealUrl());
            assertFalse(com.fongmi.android.tv.api.SiteApi.usesPreparedTransport(fresh));
            var request = requests.stream().filter(r -> r.getPath().startsWith("/source-refresh")).findFirst().orElseThrow();
            assertEquals("original-episode", request.getRequestUrl().queryParameter("play"));
            assertEquals("line", request.getRequestUrl().queryParameter("flag"));
            assertNotEquals(task.playbackUrl(), request.getRequestUrl().queryParameter("play"));
        } finally {
            com.fongmi.android.tv.api.SiteApi.releaseLocalProxyPrepared(prepared);
            org.robolectric.util.ReflectionHelpers.setField(config, "sites", oldSites);
            org.robolectric.util.ReflectionHelpers.setField(network, "player", oldPlayer);
            org.robolectric.util.ReflectionHelpers.setField(network, "client", oldClient);
            com.fongmi.android.tv.setting.PreloadSetting.putNextEpisodePreload(enabled);
            freshClient.connectionPool().evictAll(); freshClient.dispatcher().executorService().shutdownNow();
        }
    }

    @Test public void sameMediaHardDecoderRetryRebuildsWithoutReleasingTheHelperOwner() throws Exception {
        var task = open(); task.register(source(), Map.of()); task.warm(cache, 64 * 1024);
        var lease = task.queueLease("queue:e2", () -> true); assertTrue(lease.activate("queue:e2"));
        Class<?> unsafeClass = Class.forName("sun.misc.Unsafe");
        var unsafeField = unsafeClass.getDeclaredField("theUnsafe"); unsafeField.setAccessible(true);
        Object unsafe = unsafeField.get(null);
        var allocate = unsafeClass.getMethod("allocateInstance", Class.class);
        var engine = (HardRetryRecordingEngine) allocate.invoke(unsafe, HardRetryRecordingEngine.class);
        engine.lease = lease;
        var manager = (com.fongmi.android.tv.player.PlayerManager) allocate.invoke(unsafe, com.fongmi.android.tv.player.PlayerManager.class);
        org.robolectric.util.ReflectionHelpers.setField(manager, "engine", engine);
        var retry = com.fongmi.android.tv.player.PlayerManager.class.getDeclaredMethod("rebuildHardDecodeRetryEngine");
        retry.setAccessible(true);
        try {
            retry.invoke(manager);
            assertSame("same-media hard retry must retain the existing Exo engine owner", engine,
                    org.robolectric.util.ReflectionHelpers.getField(manager, "engine"));
            assertEquals(1, engine.rebuilds); assertEquals(0, engine.releases);
            assertEquals("renderer retry must not delete the playback URI", 2, tasks.size());
            assertTrue(lease.isCurrent());
        } finally { engine.release(); }
        assertTrue(deleted.await(3, TimeUnit.SECONDS)); assertEquals(Set.of("current"), tasks);
    }

    private static class HardRetryRecordingEngine extends com.fongmi.android.tv.player.engine.ExoPlayerEngine {
        LocalProxyPreloadTask.QueueLease lease;
        int rebuilds, releases;
        private HardRetryRecordingEngine() { super(0, null); }
        @Override public androidx.media3.common.Player rebuild(androidx.media3.common.Player.Listener listener) { rebuilds++; return null; }
        @Override public void release() { releases++; if (lease != null) lease.close(); }
    }

    @Test public void nativeEofRetainsAcceptedMpvHandoffBeforeQueuedLuaConfirmation() throws Exception {
        var task = open(); task.register(source(), Map.of()); task.warm(cache, 64 * 1024);
        var allowed = new java.util.concurrent.atomic.AtomicBoolean(true);
        var lease = task.queueLease("mpv-next", allowed::get, () -> true);
        var transport = androidx.media3.mpvplayer.VodMpvQueueTransport.openLocalProxyBound(lease, value -> {});
        var player = new androidx.media3.mpvplayer.MpvPlayer(App.get(), androidx.media3.mpvplayer.MpvPlayerConfig.builder(App.get()).build());
        var slotClass = Class.forName("androidx.media3.mpvplayer.MpvPlayer$VodQueueSlot");
        var ctor = slotClass.getDeclaredConstructors()[0]; ctor.setAccessible(true);
        var item = new androidx.media3.common.MediaItem.Builder().setUri(task.playbackUrl()).setMediaId("mpv-next").build();
        var listener = new androidx.media3.mpvplayer.MpvPlayer.VodQueueListener() {
            @Override public void onTransition(String id, long position, long duration) {}
            @Override public void onRefused(String id, boolean ended) {}
        };
        var slot = ctor.newInstance(item, transport.playbackUrl(), listener, 0L, 75_278L, 75_697L,
                (java.util.function.BooleanSupplier) () -> true, null, transport);
        org.robolectric.util.ReflectionHelpers.setField(player, "vodQueue", slot);
        try {
            assertFalse(player.isProtectedVodTransitioning("mpv-next"));
            player.endFile(is.xyz.mpv.MPVLib.MpvEndFileReason.MPV_END_FILE_REASON_EOF, 0, null);
            allowed.set(false);
            assertTrue("native EOF acceptance must protect the slot before the main-thread Lua packet", player.isProtectedVodTransitioning("mpv-next"));
            assertTrue("accepted pending handoff must retain its own helper", lease.isCurrent());
            assertFalse(player.isProtectedVodTransitioning("unrelated"));
        } finally { player.cancelProtectedVod(); transport.close(); task.close(); }
    }

    @Test public void nativeOnlyPlaybackCreatesTheSharedPrefixCacheBeforeTestingItsCapacity() throws Exception {
        var oldCache = org.robolectric.util.ReflectionHelpers.getStaticField(MediaSourceFactory.class, "cache");
        org.robolectric.util.ReflectionHelpers.setStaticField(MediaSourceFactory.class, "cache", null);
        org.robolectric.shadows.ShadowStatFs.registerStats(com.github.catvod.utils.Path.exoCache().getAbsolutePath(), 2_000_000, 1_800_000, 1_800_000);
        try {
            assertEquals(ExoCacheWritePolicy.Reason.NO_ACTIVE_CAPACITY, MediaSourceFactory.getCacheWriteDecision().reason());
            var task = open(); task.register(source(), Map.of());
            var warm = NextEpisodePreload.class.getDeclaredMethod("warmLocalProxyPrefix", LocalProxyPreloadTask.class, java.util.function.BooleanSupplier.class);
            warm.setAccessible(true);
            assertTrue((long) warm.invoke(null, task, (java.util.function.BooleanSupplier) () -> true) > 0);
            assertNotNull(org.robolectric.util.ReflectionHelpers.getStaticField(MediaSourceFactory.class, "cache"));
            assertTrue(task.warmedBytes() <= 64 * 1024);
        } finally {
            var created = (androidx.media3.datasource.cache.Cache) org.robolectric.util.ReflectionHelpers.getStaticField(MediaSourceFactory.class, "cache");
            if (created != null) created.release();
            org.robolectric.util.ReflectionHelpers.setStaticField(MediaSourceFactory.class, "cache", oldCache);

        }
    }

    @Test public void explicitMpvAndRendererRebuildKeepTheHelperLogicalUriAndOwnedNativeRelay() throws Exception {
        var task = open(); var rewritten = task.register(source(), Map.of()); task.warm(cache, 64 * 1024);
        var lease = task.queueLease("mpv-next", () -> true);
        var transport = androidx.media3.mpvplayer.VodMpvQueueTransport.openLocalProxyBound(lease, value -> {});
        Class<?> unsafeType = Class.forName("sun.misc.Unsafe");
        var unsafeField = unsafeType.getDeclaredField("theUnsafe"); unsafeField.setAccessible(true);
        var engine = (com.fongmi.android.tv.player.engine.MpvPlayerEngine) unsafeType.getMethod("allocateInstance", Class.class)
                .invoke(unsafeField.get(null), com.fongmi.android.tv.player.engine.MpvPlayerEngine.class);
        var ownershipType = Class.forName("com.fongmi.android.tv.player.engine.MpvPlayerEngine$VodOwnership");
        var constructor = ownershipType.getDeclaredConstructor(java.util.function.Consumer.class); constructor.setAccessible(true);
        Object ownership = constructor.newInstance((java.util.function.Consumer<Object>) value -> transport.close());
        org.robolectric.util.ReflectionHelpers.setField(engine, "vodOwnership", ownership);
        var context = App.get();
        org.robolectric.util.ReflectionHelpers.setField(engine, "player", new androidx.media3.mpvplayer.MpvPlayer(context,
                androidx.media3.mpvplayer.MpvPlayerConfig.builder(context).build()));
        var spec = com.fongmi.android.tv.player.engine.PlaySpec.from(rewritten, "work", androidx.media3.common.MediaMetadata.EMPTY);
        try {
            assertEquals(com.fongmi.android.tv.player.engine.PlayerEngine.VodAdvanceResult.STARTED,
                    engine.advancePreparedVod(spec, "mpv-next", transport));
            assertEquals("the successor remains the original independently owned helper task", task.playbackUrl(),
                    engine.getPlayer().getCurrentMediaItem().localConfiguration.uri.toString());
            var resolve = androidx.media3.mpvplayer.MpvPlayer.class.getDeclaredMethod("nativePlayableUri", androidx.media3.common.MediaItem.class);
            resolve.setAccessible(true);
            assertEquals(transport.playbackUrl(), resolve.invoke(engine.getPlayer(), engine.getPlayer().getCurrentMediaItem()));
            engine.setDecode(com.fongmi.android.tv.player.engine.PlayerEngine.SOFT);
            engine.rebuild(new androidx.media3.common.Player.Listener() {}); engine.start(spec, 12_345, false);
            assertFalse("recovery must enter the explicit software output path", engine.isHard());
            assertEquals(12_345, engine.getPlayer().getCurrentPosition());
            assertEquals(task.playbackUrl(), engine.getPlayer().getCurrentMediaItem().localConfiguration.uri.toString());
            assertEquals(transport.playbackUrl(), resolve.invoke(engine.getPlayer(), engine.getPlayer().getCurrentMediaItem()));
            task.close(); assertEquals("same-media recovery must retain the owned helper", 2, tasks.size());
        } finally { engine.release(); transport.close(); task.close(); }
        assertTrue(deleted.await(3, TimeUnit.SECONDS)); assertEquals(Set.of("current"), tasks);
    }

    @Test public void mpvRelayReadsTheAlreadyWarmedPrefixWithoutAnotherHelperRequest() throws Exception {
        var task = open(); task.register(source(), Map.of()); task.warm(cache, 64 * 1024);
        long before = requests.stream().filter(r -> r.getPath().startsWith("/proxy/")).count();
        var lease = task.queueLease("mpv-cached", () -> true);
        try (var relay = androidx.media3.mpvplayer.VodMpvQueueTransport.openLocalProxyBound(lease, value -> {})) {
            var conn = (java.net.HttpURLConnection) new java.net.URL(relay.playbackUrl()).openConnection();
            conn.setRequestProperty("Range", "bytes=0-4095");
            assertEquals(206, conn.getResponseCode());
            assertEquals("bytes 0-4095/" + (LIMIT * 4), conn.getHeaderField("Content-Range"));
            try (var input = conn.getInputStream()) { assertEquals(4096, input.readAllBytes().length); }
            assertTrue("only replay to native counts as actual successor read", relay.hasNativeMediaRequest());
            assertEquals("MPV must consume the prefix warmed for this exact task rather than refetch it", before,
                    requests.stream().filter(r -> r.getPath().startsWith("/proxy/")).count());
        } finally { task.close(); }
    }

    @Test public void typedMpvRelayOwnsOnlyItsHelperUriAndSurvivesAcceptedCutover() throws Exception {
        var task = open(); task.register(source(), Map.of("Authorization", "origin-secret")); task.warm(cache, 64 * 1024);
        var permitted = new java.util.concurrent.atomic.AtomicBoolean(true);
        var lease = task.queueLease("mpv-next", permitted::get, () -> true);
        var opening = androidx.media3.mpvplayer.VodMpvQueueTransport.class.getMethod("openLocalProxyBound",
                LocalProxyPreloadTask.QueueLease.class, java.util.function.Consumer.class);
        var transport = (androidx.media3.mpvplayer.VodMpvQueueTransport) opening.invoke(null, lease,
                (java.util.function.Consumer<androidx.media3.mpvplayer.VodMpvQueueTransport>) value -> {});
        try {
            assertFalse(transport.hasNativeMediaRequest());
            assertTrue(transport.matchesPreparedSource(task.playbackUrl(), Map.of("Authorization", "origin-secret")));
            assertFalse(transport.matchesPreparedSource(origin + "/proxy/current", Map.of()));
            var request = new java.net.URL(transport.playbackUrl()).openConnection();
            request.setRequestProperty("Range", "bytes=65536-69631");
            try (var body = request.getInputStream()) { assertEquals(4096, body.readAllBytes().length); }
            assertTrue(transport.hasNativeMediaRequest());
            for (var item : requests) if (item.getPath().startsWith("/proxy/")) {
                assertNull("origin authorization must never reach the helper relay", item.getHeader("Authorization"));
                assertNull(item.getHeader("Cookie"));
            }
            var begin = transport.getClass().getMethod("beginLocalProxyTransition");
            assertEquals(true, begin.invoke(transport)); permitted.set(false);
            assertEquals(true, transport.getClass().getMethod("activateLocalProxy").invoke(transport));
            task.close(); assertEquals("active owner must retain playback task", 2, tasks.size());
        } finally { transport.close(); }
        assertTrue(deleted.await(3, TimeUnit.SECONDS)); assertEquals(Set.of("current"), tasks);
    }

    @Test public void queuedMediaHasAStallTimeoutWithoutAWholePlaybackDeadline() throws Exception {
        var task = open(); task.register(source(), Map.of()); task.warm(cache, 64 * 1024);
        Object lease = queueLease(task, "queue:e2", () -> true); var data = queuedSource(lease);
        try {
            data.open(new androidx.media3.datasource.DataSpec.Builder().setUri(task.playbackUrl()).setPosition(64 * 1024).setLength(4096).build());
            Set<Call> active = org.robolectric.util.ReflectionHelpers.getField(lease, "calls");
            assertFalse(active.isEmpty());
            for (Call call : active) assertEquals("normal playback must not be cut off by the speculative warm call deadline", 0, call.timeout().timeoutNanos());
        } finally { data.close(); ((AutoCloseable) lease).close(); }
    }

    @Test public void acceptedTransitionCanFinishBufferingButCannotOutliveItsFreshHandoffPermission() throws Exception {
        var task = open(); task.register(source(), Map.of()); task.warm(cache, 64 * 1024);
        var queued = new AtomicBoolean(true); var fresh = new AtomicBoolean(true);
        var factory = LocalProxyPreloadTask.class.getMethod("queueLease", String.class,
                java.util.function.BooleanSupplier.class, java.util.function.BooleanSupplier.class);
        var lease = factory.invoke(task, "queue:e2", (java.util.function.BooleanSupplier) queued::get,
                (java.util.function.BooleanSupplier) fresh::get);
        assertTrue((Boolean) lease.getClass().getMethod("beginTransition", String.class).invoke(lease, "queue:e2"));
        queued.set(false);
        assertTrue("an accepted switch must be able to buffer the successor while predecessor is no longer playing",
                (Boolean) lease.getClass().getMethod("isCurrent").invoke(lease));
        task.close();
        assertFalse("raw-owner release during pending switch must defer to the fresh handoff owner",
                org.robolectric.util.ReflectionHelpers.<Boolean>getField(task, "closed"));
        var data = queuedSource(lease);
        try {
            data.open(new androidx.media3.datasource.DataSpec.Builder().setUri(task.playbackUrl())
                    .setPosition(64 * 1024).setLength(4096).build());
            byte[] b = new byte[4096]; assertEquals(4096, data.read(b, 0, b.length));
        } finally { data.close(); }
        fresh.set(false);
        assertFalse((Boolean) lease.getClass().getMethod("isCurrent").invoke(lease));
        assertFalse("expired pending handoff must not become active", (Boolean) lease.getClass()
                .getMethod("activate", String.class).invoke(lease, "queue:e2"));
        ((AutoCloseable) lease).close();
        assertTrue(deleted.await(3, TimeUnit.SECONDS)); assertEquals(Set.of("current"), tasks);
    }

    @Test public void activeHelperSurvivesSourceRecreationUntilActualPlaybackRelease() throws Exception {
        var task = open(); task.register(source(), Map.of()); task.warm(cache, 64 * 1024);
        var lease = queueLease(task, "queue:e2", () -> true);
        assertTrue((Boolean) lease.getClass().getMethod("activate", String.class).invoke(lease, "queue:e2"));
        var oldSource = queuedSource(lease);
        oldSource.open(new androidx.media3.datasource.DataSpec.Builder().setUri(task.playbackUrl()).setLength(4096).build());
        oldSource.close();
        assertEquals("a source release is not release of the active helper owner", 2, tasks.size());
        var recreated = queuedSource(lease);
        try {
            recreated.open(new androidx.media3.datasource.DataSpec.Builder().setUri(task.playbackUrl()).setPosition(64 * 1024).setLength(4096).build());
            byte[] buffer = new byte[4096]; assertEquals(4096, recreated.read(buffer, 0, buffer.length));
        } finally { recreated.close(); ((AutoCloseable) lease).close(); }
        assertTrue(deleted.await(3, TimeUnit.SECONDS)); assertEquals(Set.of("current"), tasks);
    }

    @Test public void reservingLocalDraftTransfersRawTaskInsteadOfDeletingIt() throws Exception {
        var site = new com.fongmi.android.tv.bean.Site(); site.setKey("local-reserve-fixture"); site.setType(4); site.setApi("https://example.com/api");
        var config = com.fongmi.android.tv.api.config.VodConfig.get();
        Object oldSites = org.robolectric.util.ReflectionHelpers.getField(config, "sites");
        boolean enabled = com.fongmi.android.tv.setting.PreloadSetting.isNextEpisodePreload();
        com.fongmi.android.tv.setting.PreloadSetting.putNextEpisodePreload(true);
        org.robolectric.util.ReflectionHelpers.setField(config, "sites", List.of(site));
        var task = open(); var sourceResult = source(); var rewritten = task.register(sourceResult, Map.of());
        task.warm(cache, 64 * 1024);
        var raw = new com.fongmi.android.tv.api.SiteApi.PreparedVodPlayer(site, 4, site.getKey(), site.getApi(), site.getExt(),
                "line", "next", com.fongmi.android.tv.api.config.VodConfig.getCid(), site.getHeader(), config.getFlags(),
                android.os.SystemClock.elapsedRealtime(), App.gson().toJson(sourceResult));
        var prepared = com.fongmi.android.tv.api.SiteApi.bindLocalProxyPrepared(raw, rewritten, task, origin + "/proxy/current");
        var owner = new NextEpisodePreload();
        var target = new NextEpisodePreload.Target("work", site.getKey(), "line", "current", "line", "next");
        var session = com.fongmi.android.tv.player.PlaybackAutoContextStore.process().snapshot().session();
        var item = new androidx.media3.common.MediaItem.Builder().setUri(origin + "/proxy/current").build();
        var player = (androidx.media3.common.Player) java.lang.reflect.Proxy.newProxyInstance(
                androidx.media3.common.Player.class.getClassLoader(), new Class<?>[]{androidx.media3.common.Player.class},
                (proxy, method, args) -> method.getName().equals("getCurrentMediaItem") ? item : null);
        var ctor = NextEpisodePreload.PlaylistDraft.class.getDeclaredConstructor(Result.class,
                com.fongmi.android.tv.api.SiteApi.PreparedVodPlayer.class,
                com.fongmi.android.tv.player.PlaybackAutoContext.SessionToken.class, boolean.class, androidx.media3.mpvplayer.VodMpvQueueTransport.class);
        ctor.setAccessible(true);
        var draft = ctor.newInstance(com.fongmi.android.tv.api.SiteApi.prepareLocalProxyQueueResult(prepared), prepared, session, false, null);
        org.robolectric.util.ReflectionHelpers.setField(draft, "localProxyOwner", owner);
        org.robolectric.util.ReflectionHelpers.setField(owner, "player", player);
        org.robolectric.util.ReflectionHelpers.setField(owner, "current", item);
        org.robolectric.util.ReflectionHelpers.setField(owner, "candidate", target);
        org.robolectric.util.ReflectionHelpers.setField(owner, "currentSession", session);
        org.robolectric.util.ReflectionHelpers.setField(owner, "heldRaw", prepared);
        org.robolectric.util.ReflectionHelpers.setField(owner, "lastDraft", draft);
        var resolved = (com.fongmi.android.tv.playback.vod.NextEpisodeResolution<Object>) org.robolectric.util.ReflectionHelpers.getField(owner, "resolved");
        var record = Class.forName(NextEpisodePreload.class.getName() + "$Resolved").getDeclaredConstructors()[0]; record.setAccessible(true);
        resolved.publish(new com.fongmi.android.tv.playback.vod.NextEpisodeResolution.Key("work", site.getKey(), "line", "line", "next"),
                record.newInstance(session, item, prepared, draft), prepared.created());
        try {
            assertSame(draft, owner.takePlaylistResult(player, target, android.os.SystemClock.elapsedRealtime()));
            assertFalse("claiming a local projection transfers, not closes, its raw helper task",
                    org.robolectric.util.ReflectionHelpers.<Boolean>getField(task, "closed"));
            assertNotNull(com.fongmi.android.tv.api.SiteApi.prepareLocalProxyQueueResult(prepared));
            draft.closeUnused();
            assertTrue("unused reserved local draft must eventually clean up its own task", deleted.await(3, TimeUnit.SECONDS));
            assertEquals(Set.of("current"), tasks);
        } finally {
            owner.reset(); com.fongmi.android.tv.api.SiteApi.releaseLocalProxyPrepared(prepared);
            org.robolectric.util.ReflectionHelpers.setField(config, "sites", oldSites);
            com.fongmi.android.tv.setting.PreloadSetting.putNextEpisodePreload(enabled);
        }
    }

    @Test public void invalidatedQueuedLeaseCannotActivateOrReenableItsCancelledIo() throws Exception {
        var task = open(); task.register(source(), Map.of()); task.warm(cache, 64 * 1024);
        var permission = new AtomicBoolean(true); Object lease = queueLease(task, "queue:e2", permission::get);
        permission.set(false);
        assertFalse((Boolean) lease.getClass().getMethod("isCurrent").invoke(lease));
        assertFalse("invalidated precommit permission must not become an active lease",
                (Boolean) lease.getClass().getMethod("activate", String.class).invoke(lease, "queue:e2"));
        assertFalse((Boolean) lease.getClass().getMethod("isCurrent").invoke(lease));
        assertNull(org.robolectric.util.ReflectionHelpers.getField(task, "activeQueueLease"));
        ((AutoCloseable) lease).close();
        assertEquals("ordinary foreground fallback still owns the task", 2, tasks.size());
    }

    @Test public void cancelledQueueAlsoCancelsItsDeclaredSubtitleIo() throws Exception {
        var task = open(); task.register(source(), Map.of()); task.warm(cache, 64 * 1024);
        Object lease = queueLease(task, "queue:e2", () -> true);
        var sidecars = (okhttp3.Call.Factory) lease.getClass().getMethod("sidecarCalls", okhttp3.Call.Factory.class)
                .invoke(lease, new OkHttpClient());
        slow = true;
        Call call = sidecars.newCall(new Request.Builder().url(task.playbackUrl()).header("Range", "bytes=65536-69631").build());
        var reading = new CountDownLatch(1); var executor = Executors.newSingleThreadExecutor();
        Future<?> future = executor.submit(() -> {
            try (Response response = call.execute()) {
                reading.countDown(); response.body().bytes();
            } catch (IOException expected) { }
        });
        try {
            assertTrue(reading.await(3, TimeUnit.SECONDS));
            ((AutoCloseable) lease).close();
            future.get(2, TimeUnit.SECONDS);
            assertTrue("lease cancellation must interrupt a blocked sidecar read", call.isCanceled());
            assertEquals("ordinary fallback's helper must remain registered", 2, tasks.size());
        } finally { ((AutoCloseable) lease).close(); executor.shutdownNow(); }
    }

    @Test public void ownedLocalCandidateProjectsThroughTypedLeaseButNeverRemotePreparedTransport() throws Exception {
        var site = new com.fongmi.android.tv.bean.Site(); site.setKey("local-queue-fixture"); site.setType(4); site.setApi("https://example.com/api");
        var config = com.fongmi.android.tv.api.config.VodConfig.get();
        Object previousSites = org.robolectric.util.ReflectionHelpers.getField(config, "sites");
        boolean enabled = com.fongmi.android.tv.setting.PreloadSetting.isNextEpisodePreload();
        com.fongmi.android.tv.setting.PreloadSetting.putNextEpisodePreload(true);
        org.robolectric.util.ReflectionHelpers.setField(config, "sites", List.of(site));
        com.fongmi.android.tv.api.SiteApi.PreparedVodPlayer prepared = null;
        Object lease = null;
        try {
            var task = open(); var sourceResult = source(); var rewritten = task.register(sourceResult, Map.of());
            task.warm(cache, 64 * 1024);
            var raw = new com.fongmi.android.tv.api.SiteApi.PreparedVodPlayer(site, 4, site.getKey(), site.getApi(), site.getExt(),
                    "line", "next", com.fongmi.android.tv.api.config.VodConfig.getCid(), site.getHeader(), config.getFlags(),
                    android.os.SystemClock.elapsedRealtime(), App.gson().toJson(sourceResult));
            prepared = com.fongmi.android.tv.api.SiteApi.bindLocalProxyPrepared(raw, rewritten, task, origin + "/proxy/current");
            assertNotNull(prepared);
            var queued = com.fongmi.android.tv.api.SiteApi.prepareLocalProxyQueueResult(prepared);
            assertNotNull("verified own helper candidate can enter the typed Exo queue path", queued);
            assertFalse(com.fongmi.android.tv.api.SiteApi.usesPreparedTransport(queued));
            assertNull(com.fongmi.android.tv.api.SiteApi.prepareExoPlaylistResult(prepared, call -> fail("must not probe"), true));
            assertNull(com.fongmi.android.tv.api.SiteApi.prepareMpvPlaylistResult(prepared));
            lease = com.fongmi.android.tv.api.SiteApi.leaseLocalProxyQueue(prepared, "queue:next", () -> true);
            assertNotNull(lease);
            ((AutoCloseable) lease).close(); lease = null;
            assertTrue("raw candidate remains available after cancelled Exo queue", com.fongmi.android.tv.api.SiteApi.canReuseExoPlaylistResult(prepared));
            assertEquals(2, tasks.size());
        } finally {
            if (lease != null) ((AutoCloseable) lease).close();
            com.fongmi.android.tv.api.SiteApi.releaseLocalProxyPrepared(prepared);
            org.robolectric.util.ReflectionHelpers.setField(config, "sites", previousSites);
            com.fongmi.android.tv.setting.PreloadSetting.putNextEpisodePreload(enabled);
        }
    }

    @Test public void queuedLeaseRejectsRedirectsAndIgnoresAnUnrelatedCacheKey() throws Exception {
        var task = open(); task.register(source(), Map.of()); task.warm(cache, 64 * 1024);
        Object lease = queueLease(task, "queue:e2", () -> true);
        var data = queuedSource(lease);
        try {
            data.open(new androidx.media3.datasource.DataSpec.Builder().setUri(task.playbackUrl()).setKey("unrelated-cache")
                    .setPosition(64 * 1024).setLength(4096).build());
            byte[] b = new byte[4096]; assertEquals(4096, data.read(b, 0, b.length)); data.close();
            redirect = true;
            expectRefused(() -> data.open(new androidx.media3.datasource.DataSpec.Builder().setUri(task.playbackUrl())
                    .setPosition(128 * 1024).setLength(4096).build()));
            assertTrue("redirect must never contact a foreign origin", requests.stream().allMatch(r -> r.getRequestUrl().host().equals("127.0.0.1")));
        } finally { data.close(); ((AutoCloseable) lease).close(); }
    }

    @Test public void cencCurrentTaskAndSuccessorKeyUseOnlyHelperDecryptRoute() throws Exception {
        var task = openCenc(); assertEquals(2, requests.size()); assertEquals(0, posts());
        assertEquals("current", LocalProxyPreloadTask.taskIdFor(origin + "/cenc/" + token("current") + "/video.mp4"));
        assertEquals("current", LocalProxyPreloadTask.taskIdFor(origin + "/proxy/type/6/1024/current.iso"));
        var successor = source();
        String originalUrl = successor.getUrl().v();
        successor.setUrl(originalUrl + "#hg-cenc=" + token("{\"spade_a\":\"successor-fixture\",\"audio\":\"\",\"audio_spade_a\":\"unused-fixture\"}"));
        var prepared = task.register(successor, Map.of("X-Origin", "site"));
        assertEquals(originalUrl, registration.get("url").getAsString());
        assertEquals("successor-fixture", registration.get("cencSpadeA").getAsString());
        assertEquals(1, registration.get("concurrency").getAsInt());
        assertEquals(1048576, registration.get("chunkSize").getAsInt());
        assertEquals(1, registration.get("prefetchSegments").getAsInt());
        assertEquals(5, registration.get("segmentRetryCount").getAsInt());
        assertEquals("UNKNOWN", registration.get("cloudDriveType").getAsString());
        String id = registration.get("taskId").getAsString(); UUID.fromString(id);
        assertEquals(origin + "/cenc/" + token(id) + "/video.mp4", task.playbackUrl());
        assertEquals("video/mp4", prepared.getFormat());
        var before = JsonParser.parseString(App.gson().toJson(successor)).getAsJsonObject();
        var after = JsonParser.parseString(App.gson().toJson(prepared)).getAsJsonObject();
        before.remove("url"); after.remove("url"); assertEquals(before, after);
        assertEquals(LIMIT, task.warm(cache)); assertTrue(cache.isCached(task.playbackUrl(), 0, LIMIT));
        assertTrue(tasks.contains("current")); assertEquals(2, tasks.size());
        assertTrue(requests.stream().filter(r -> r.getPath().startsWith("/cenc/")).allMatch(r -> r.getHeader("Authorization") == null));
        task.close(); assertTrue(deleted.await(3, TimeUnit.SECONDS)); assertEquals(Set.of("current"), tasks);
    }

    @Test public void malformedCencMetadataAndDualAudioFailBeforeMutation() throws Exception {
        var task = openCenc();
        for (String metadata : List.of("{}", "{\"spade_a\":\"\"}", "{\"spade_a\":42}", "{\"spade_a\":\"fixture\",\"audio\":\"https://remotefixture.example/audio\"}",
                "{\"spade_a\":\"" + "a".repeat(4097) + "\"}")) {
            var result = source(); result.setUrl(result.getUrl().v() + "#hg-cenc=" + token(metadata));
            expectRefused(() -> task.register(result, Map.of()));
        }
        for (String fragment : List.of("#other=fixture", "#hg-cenc=???", "#hg-cenc=", "#hg-cenc=" + "a".repeat(17000))) {
            var result = source(); result.setUrl(result.getUrl().v() + fragment);
            expectRefused(() -> task.register(result, Map.of()));
        }
        assertEquals(0, posts()); assertEquals(Set.of("current"), tasks);
    }

    @Test public void refusalReasonIsStableAndNeverIncludesCencCredentials() throws Exception {
        var task = openCenc(); var result = source();
        result.setUrl(result.getUrl().v() + "#hg-cenc=" + token("{\"spade_a\":\"secret-fixture-key\",\"audio\":\"https://private.example/secret\"}"));
        try { task.register(result, Map.of("Authorization", "secret-header")); fail("Expected CENC audio refusal"); }
        catch (IOException refusal) {
            String reason = LocalProxyPreloadTask.refusalReason(refusal);
            assertEquals("CENC_AUDIO", reason);
            assertFalse(reason.contains("secret"));
            assertFalse(reason.contains("private.example"));
        }
        assertEquals(0, posts());
    }

    @Test public void strictCencTaskPathsRejectInvalidTokensWithoutControlIo() throws Exception {
        for (String path : List.of("/cenc/???/video.mp4", "/cenc/" + token("current/other") + "/video.mp4", "/cenc/" + token("current\n") + "/video.mp4",
                "/cenc/" + token("current") + "/audio.mp4", "/cenc/" + "a".repeat(4097) + "/video.mp4"))
            expectRefused(() -> LocalProxyPreloadTask.open(origin + path, client, calls::add, allowed::get));
        assertEquals(0, requests.size());
    }

    @Test public void cencForegroundContinuesBeyondWarmedDecryptedPrefix() throws Exception {
        var task = openCenc(); var result = source();
        result.setUrl(result.getUrl().v() + "#hg-cenc=" + token("{\"spade_a\":\"successor-fixture\"}"));
        task.register(result, Map.of()); task.warm(cache);
        var foregroundClient = client.newBuilder(); foregroundClient.interceptors().clear(); foregroundClient.networkInterceptors().clear();
        var foreground = new androidx.media3.datasource.cache.CacheDataSource.Factory().setCache(cache)
                .setUpstreamDataSourceFactory(new androidx.media3.datasource.okhttp.OkHttpDataSource.Factory(foregroundClient.build())).createDataSource();
        long bytes = 0;
        try {
            foreground.open(new androidx.media3.datasource.DataSpec.Builder().setUri(task.playbackUrl()).build());
            byte[] buffer = new byte[32768]; int count;
            while ((count = foreground.read(buffer, 0, buffer.length)) != -1) bytes += count;
        } finally { foreground.close(); }
        assertEquals(LIMIT * 4L, bytes);
        assertEquals(2, requests.stream().filter(r -> r.getPath().startsWith("/cenc/")).count());
    }

    @Test public void boundedStartupPrefixLeavesTheForegroundResourceLengthIntact() throws Exception {
        var task = openCenc();
        var result = source();
        result.setUrl(result.getUrl().v() + "#hg-cenc=" + token("{\"spade_a\":\"successor-fixture\"}"));
        task.register(result, Map.of());
        assertEquals(64 * 1024, task.warm(cache, 64 * 1024));
        assertTrue(cache.isCached(task.playbackUrl(), 0, 64 * 1024));
        assertFalse(cache.isCached(task.playbackUrl(), 64 * 1024, 1));
        var foregroundClient = client.newBuilder(); foregroundClient.interceptors().clear(); foregroundClient.networkInterceptors().clear();
        var foreground = new androidx.media3.datasource.cache.CacheDataSource.Factory().setCache(cache)
                .setUpstreamDataSourceFactory(new androidx.media3.datasource.okhttp.OkHttpDataSource.Factory(foregroundClient.build())).createDataSource();
        long read = 0;
        try {
            foreground.open(new androidx.media3.datasource.DataSpec.Builder().setUri(task.playbackUrl()).build());
            byte[] buffer = new byte[32768]; int count;
            while ((count = foreground.read(buffer, 0, buffer.length)) != -1) read += count;
        } finally { foreground.close(); }
        assertEquals("startup byte extent is not the whole movie length", LIMIT * 4L, read);
        assertEquals(2, requests.stream().filter(request -> request.getPath().startsWith("/cenc/")).count());
    }

    @Test public void coldMediaIndexMayExceedTheControlRequestDeadlineWithoutRetrying() throws Exception {
        var task = openCenc();
        var result = source();
        result.setUrl(result.getUrl().v() + "#hg-cenc=" + token("{\"spade_a\":\"successor-fixture\"}"));
        task.register(result, Map.of());
        mediaHeadersDelaySeconds = 6;
        assertEquals(LIMIT, task.warm(cache));
        assertEquals("a slow index must not cause duplicate proxy-task mutations", 1, posts());
        assertEquals("media reads are not retried to mask the cold index", 1,
                requests.stream().filter(request -> request.getPath().startsWith("/cenc/")).count());
    }

    @Test public void controlAndMediaUseFreshConnectionsRatherThanIdleHelperSockets() throws Exception {
        var task = open();
        task.register(source(), Map.of());
        task.warm(cache);
        assertTrue("the local helper can close idle sockets during Python resolution",
                requests.stream().allMatch(request -> request.getSequenceNumber() == 0));
        assertEquals("registration is never retried", 1, posts());
    }

    @Test public void openIsReadOnlyAndRequiresExactCurrentTask() throws Exception {
        var task = open();
        assertEquals(2, requests.size()); assertEquals("/version", requests.get(0).getPath());
        assertEquals("/status", requests.get(1).getPath()); assertEquals(0, posts());
        assertEquals(Set.of("current"), tasks); assertNull(task.playbackUrl());
        statusOverride = "{\"another-current\":{}}";
        expectRefused(this::open); assertEquals(0, posts());
    }

    @Test public void registrationPreservesAccelerationSidecarsAndOnlyRewritesMainUrl() throws Exception {
        var task = open(); Result original = source();
        var prepared = task.register(original, Map.of("X-Origin", "site", "Cookie", "fixture-cookie"));
        assertNotSame(original, prepared);
        assertEquals("https://remotefixture.example/movie.mp4", original.getUrl().v());
        assertEquals(task.playbackUrl(), prepared.getUrl().v());
        var before = JsonParser.parseString(App.gson().toJson(original)).getAsJsonObject();
        var after = JsonParser.parseString(App.gson().toJson(prepared)).getAsJsonObject();
        before.remove("url"); after.remove("url"); assertEquals(before, after);
        assertEquals(6, registration.get("concurrency").getAsInt());
        assertEquals(1048576, registration.get("chunkSize").getAsInt());
        assertEquals(3, registration.get("prefetchSegments").getAsInt());
        assertEquals(2, registration.get("segmentRetryCount").getAsInt());
        assertFalse(registration.get("passthrough").getAsBoolean());
        assertEquals("video/mp4", registration.get("contentType").getAsString());
        assertEquals("fixture", registration.get("cloudDriveType").getAsString());
        assertEquals("site", registration.getAsJsonObject("headers").get("X-Origin").getAsString());
        assertEquals("fixture-token", registration.getAsJsonObject("headers").get("Authorization").getAsString());
        String id = registration.get("taskId").getAsString(); assertNotEquals("current", id); UUID.fromString(id);
        var other = open(); other.register(source(), Map.of());
        assertNotEquals(id, registration.get("taskId").getAsString());
        assertTrue(tasks.contains("current")); assertEquals(2, posts());
        assertTrue(requests.stream().filter(r -> "POST".equals(r.getMethod())).allMatch(r -> "/task/additional".equals(r.getPath())));
    }

    @Test public void warmsRealCacheWithFiniteMediaRangeAndDefaultForegroundKey() throws Exception {
        var task = open(); task.register(source(), Map.of());
        assertEquals(LIMIT, task.warm(cache)); assertEquals(LIMIT, task.warmedBytes());
        assertTrue(cache.isCached(task.playbackUrl(), 0, LIMIT));
        var media = requests.stream().filter(r -> r.getPath().startsWith("/proxy/")).findFirst().get();
        assertEquals("bytes=0-2097151", media.getHeader("Range"));
        assertNull(media.getHeader("Authorization")); assertNull(media.getHeader("Cookie"));
        assertEquals(1, requests.stream().filter(r -> r.getPath().startsWith("/proxy/")).count());
        assertTrue(requests.stream().allMatch(r -> !"HEAD".equals(r.getMethod())));
        task.close(); task.close(); assertTrue(deleted.await(3, TimeUnit.SECONDS));
        assertEquals(Set.of("current"), tasks);
    }

    @Test public void foregroundReadsCachedPrefixAndFullUncachedSuffix() throws Exception {
        var task = open(); task.register(source(), Map.of()); task.warm(cache);
        var foregroundClient = client.newBuilder(); foregroundClient.interceptors().clear(); foregroundClient.networkInterceptors().clear();
        var foreground = new androidx.media3.datasource.cache.CacheDataSource.Factory().setCache(cache)
                .setUpstreamDataSourceFactory(new androidx.media3.datasource.okhttp.OkHttpDataSource.Factory(foregroundClient.build()))
                .createDataSource();
        long bytes = 0;
        try {
            foreground.open(new androidx.media3.datasource.DataSpec.Builder().setUri(task.playbackUrl()).build());
            byte[] buffer = new byte[32768]; int count;
            while ((count = foreground.read(buffer, 0, buffer.length)) != -1) bytes += count;
        } finally { foreground.close(); }
        assertEquals(LIMIT * 4L, bytes);
        assertEquals(2, requests.stream().filter(r -> r.getPath().startsWith("/proxy/")).count());
        assertTrue(requests.stream().anyMatch(r -> ("bytes=" + LIMIT + "-").equals(r.getHeader("Range"))));
    }

    @Test public void closeCancelsActiveStreamBeforeDeletingOnlyOwnedTask() throws Exception {
        var task = open(); task.register(source(), Map.of()); slow = true;
        var executor = Executors.newSingleThreadExecutor();
        Future<?> warming = executor.submit(() -> { try { task.warm(cache); } catch (IOException expected) { } });
        try {
            assertTrue(streaming.await(3, TimeUnit.SECONDS)); long start = System.nanoTime(); task.close();
            warming.get(2, TimeUnit.SECONDS); assertTrue(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start) < 2000);
            assertTrue(deleted.await(3, TimeUnit.SECONDS)); assertEquals(Set.of("current"), tasks);
            assertTrue(calls.stream().anyMatch(Call::isCanceled));
        } finally { executor.shutdownNow(); assertTrue(executor.awaitTermination(3, TimeUnit.SECONDS)); }
    }

    @Test public void adoptionCancelsWarmButKeepsTaskForForeground() throws Exception {
        var task = open(); task.register(source(), Map.of()); slow = true;
        var executor = Executors.newSingleThreadExecutor();
        Future<?> warming = executor.submit(() -> { try { task.warm(cache); } catch (IOException expected) { } });
        try {
            assertTrue(streaming.await(3, TimeUnit.SECONDS)); task.adopt(); warming.get(2, TimeUnit.SECONDS); task.close();
            assertEquals(2, tasks.size()); assertEquals(0, requests.stream().filter(r -> "DELETE".equals(r.getMethod())).count());
        } finally { executor.shutdownNow(); assertTrue(executor.awaitTermination(3, TimeUnit.SECONDS)); }
    }

    @Test public void refusesUnrecognizedOriginsSignaturesAndOversizedStatusWithoutMutation() throws Exception {
        signature = "unknown"; expectRefused(this::open); assertEquals(1, requests.size());
        expectRefused(() -> LocalProxyPreloadTask.open(origin + "/status", client, calls::add, () -> true));
        expectRefused(() -> LocalProxyPreloadTask.open("https://remotefixture.example/proxy/current", client, calls::add, () -> true));
        signature = "catvod-video-stream-proxy";
        versionOverride = "{\"server\":\"VideoStreamProxy\",\"signature\":\"catvod-video-stream-proxy\",\"version\":1,\"port\":1}";
        expectRefused(this::open); versionOverride = null;
        statusOverride = "not-json"; expectRefused(this::open);
        statusOverride = " ".repeat(65537); expectRefused(this::open);
        assertEquals(0, posts());
    }

    @Test public void rejectsUnsafeResultsAndPermissionLossBeforeRegistration() throws Exception {
        var task = open();
        for (String field : List.of("\"parse\":1", "\"jx\":1", "\"playUrl\":\"prefix\"", "\"drm\":{}", "\"msg\":\"blocked\",\"code\":0")) {
            var object = JsonParser.parseString("{" + field + "}").getAsJsonObject(); object.addProperty("url", "https://remotefixture.example/movie.mp4");
            expectRefused(() -> task.register(Result.fromJson(object.toString()), Map.of()));
        }
        expectRefused(() -> task.register(Result.fromJson("{\"url\":\"https://remotefixture.example/list.m3u8\"}"), Map.of()));
        expectRefused(() -> task.register(Result.fromJson("{\"url\":[\"a\",\"https://remotefixture.example/a.mp4\",\"b\",\"https://remotefixture.example/b.mp4\"]}"), Map.of()));
        allowed.set(false); expectRefused(() -> task.register(source(), Map.of())); assertEquals(0, posts());
    }

    @Test public void extensionlessManifestResponseDoesNotBecomeWarmedProgressive() throws Exception {
        var task = open(); task.register(Result.fromJson("{\"url\":\"https://remotefixture.example/download\"}"), Map.of());
        mediaType = "application/vnd.apple.mpegurl";
        expectRefused(() -> task.warm(cache));
        assertEquals(0, task.warmedBytes()); assertEquals(0, cache.getCacheSpace());
    }

    @Test public void refusesForeignRegistrationUrlAndMediaRedirect() throws Exception {
        var task = open(); responseUrl = "https://remotefixture.example/stolen";
        expectRefused(() -> task.register(source(), Map.of())); task.close(); assertTrue(deleted.await(3, TimeUnit.SECONDS));
        responseUrl = null; var second = open(); second.register(source(), Map.of()); redirect = true;
        expectRefused(() -> second.warm(cache)); assertEquals(0, second.warmedBytes());
    }
}
