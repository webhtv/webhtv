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
