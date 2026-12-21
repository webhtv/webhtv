package com.fongmi.android.tv.player.exo;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMuxer;

import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MediaMetadata;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.datasource.DataSource;
import androidx.media3.datasource.DataSpec;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.datasource.TransferListener;
import androidx.media3.datasource.okhttp.OkHttpDataSource;
import androidx.media3.database.StandaloneDatabaseProvider;
import androidx.media3.datasource.cache.NoOpCacheEvictor;
import androidx.media3.datasource.cache.SimpleCache;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.analytics.AnalyticsListener;
import androidx.media3.exoplayer.source.LoadEventInfo;
import androidx.media3.exoplayer.source.MediaLoadData;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;
import androidx.media3.exoplayer.source.MediaSource;
import androidx.media3.exoplayer.source.preload.DefaultPreloadManager;
import androidx.media3.exoplayer.source.preload.PreloadException;
import androidx.media3.exoplayer.source.preload.PreloadManagerListener;
import androidx.test.platform.app.InstrumentationRegistry;

import com.fongmi.android.tv.api.SiteApi;
import com.fongmi.android.tv.api.config.VodConfig;
import com.fongmi.android.tv.bean.Site;
import com.fongmi.android.tv.bean.Sub;
import com.fongmi.android.tv.player.engine.ExoPlayerEngine;
import com.fongmi.android.tv.player.engine.PlaySpec;
import com.fongmi.android.tv.setting.DanmakuSetting;
import com.fongmi.android.tv.setting.PlayerSetting;
import com.fongmi.android.tv.setting.PreloadSetting;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import fi.iki.elonen.NanoHTTPD;

public class NextEpisodeMediaSourceDeviceTest {
    private static final int MAX_BYTES = 2 * 1024 * 1024;

    @Test public void ownedProxyLeasePreloadsNativePeriodAndAdvancesSamePlayer() throws Exception {
        var engine = new AtomicReference<ExoPlayerEngine>();
        var next = new AtomicReference<PlaySpec>();
        var committed = new CountDownLatch(1);
        var failure = new AtomicReference<Throwable>();
        boolean enabled = PreloadSetting.isNextEpisodePreload();
        boolean autoplay = PlayerSetting.isAutoPlay();
        PreloadSetting.putNextEpisodePreload(true); PlayerSetting.putAutoPlay(true);
        try (var bytes = new Fixture(makeMp4(context())); var helper = new QueueHelperFixture(bytes)) {
            bytes.currentMp4 = bytes.mp4;
            helper.start();
            var task = LocalProxyPreloadTask.open(helper.url("proxy/current"), new okhttp3.OkHttpClient(), call -> {}, () -> true);
            var source = com.fongmi.android.tv.bean.Result.fromJson("{\"parse\":0,\"format\":\"video/mp4\",\"url\":\"https://fixture.invalid/next.mp4\"}");
            var rewritten = task.register(source, Map.of()); task.warm(MediaSourceFactory.getCache(), 64 * 1024);
            var lease = task.queueLease("owned-next", () -> true, () -> true);
            try {
                main(() -> {
                    engine.set(new ExoPlayerEngine(com.fongmi.android.tv.player.engine.PlayerEngine.HARD, new Player.Listener() {
                        @Override public void onMediaItemTransition(MediaItem item, int reason) {
                            if (item != null && "owned-next".equals(item.mediaId) && next.get() != null) {
                                if (engine.get().commitVodPlaylistItem(next.get(), item.mediaId)) committed.countDown();
                            }
                        }
                        @Override public void onPlayerError(PlaybackException error) { failure.set(error); }
                    }));
                    engine.get().start(PlaySpec.from("owned-current", helper.url("current.mp4"), Map.of(), MediaMetadata.EMPTY), 0, true);
                });
                awaitPage(() -> engine.get().getPlayer().getPlaybackState() == Player.STATE_READY, 10_000, "fixture current must be ready");
                main(() -> {
                    next.set(PlaySpec.from(rewritten, "work", MediaMetadata.EMPTY));
                    assertFalse(SiteApi.usesPreparedTransport(rewritten));
                    assertTrue("typed owned lease must append without remote capability", engine.get().appendVodPlaylistItem(next.get(), "owned-next", lease));
                });
                var bufferedUs = new java.util.concurrent.atomic.AtomicLong(C.TIME_UNSET);
                var pending = new java.util.concurrent.atomic.AtomicBoolean();
                awaitPage(() -> {
                    if (failure.get() != null) throw new AssertionError("fixture queued source failed: " + lease.queueRefusalReason(), failure.get());
                    sampleNativeSuccessorPreload((ExoPlayer) engine.get().getPlayer(), bufferedUs, pending);
                    return bufferedUs.get() == C.TIME_END_OF_SOURCE || bufferedUs.get() >= 2_000_000;
                }, 6_000, "native proxy fixture must preload actual successor samples");
                main(() -> assertEquals(com.fongmi.android.tv.player.engine.PlayerEngine.VodAdvanceResult.PENDING_TRANSITION,
                        engine.get().advancePreparedVod(next.get(), "owned-next", null)));
                assertTrue("accepted transition must commit the same native player", committed.await(5, TimeUnit.SECONDS));
                main(() -> {
                    assertEquals("owned-next", engine.get().getPlayer().getCurrentMediaItem().mediaId);
                    assertEquals(1, engine.get().getPlayer().getMediaItemCount());
                });
                assertNull(failure.get());
                System.out.println("ESP14_PROXY_NATIVE_FIXTURE preloadUs=" + bufferedUs.get() + " helperRequests=" + helper.nextRequests.get());
            } catch (AssertionError error) {
                throw new AssertionError("compact proxy native queue: refusal=" + lease.queueRefusalReason()
                        + " nextRequests=" + helper.nextRequests.get() + " error=" + failure.get(), error);
            } finally {
                main(() -> { if (engine.get() != null) engine.get().release(); });
                lease.close(); task.close();
            }
        } finally { PreloadSetting.putNextEpisodePreload(enabled); PlayerSetting.putAutoPlay(autoplay); }
    }

    private static final class QueueHelperFixture extends NanoHTTPD implements AutoCloseable {
        private final Fixture media;
        private String taskId;
        final AtomicInteger nextRequests = new AtomicInteger();
        QueueHelperFixture(Fixture media) { super("127.0.0.1", 5009); this.media = media; }
        String url(String path) { return "http://127.0.0.1:" + getListeningPort() + "/" + path; }
        @Override public Response serve(IHTTPSession request) {
            String path = request.getUri();
            if ("/version".equals(path)) return newFixedLengthResponse(Response.Status.OK, "application/json",
                    "{\"server\":\"VideoStreamProxy\",\"signature\":\"catvod-video-stream-proxy\",\"version\":1,\"port\":" + getListeningPort() + "}");
            if ("/status".equals(path)) return newFixedLengthResponse(Response.Status.OK, "application/json",
                    "{\"current\":{\"concurrency\":1,\"chunkSize\":1048576,\"prefetchSegments\":1,\"segmentRetryCount\":1,\"passthrough\":false,\"cloudDriveType\":\"fixture\"}}");
            if ("/task/additional".equals(path)) {
                try {
                    var body = new java.util.HashMap<String, String>(); request.parseBody(body);
                    taskId = new org.json.JSONObject(body.get("postData")).getString("taskId");
                    return newFixedLengthResponse(Response.Status.OK, "application/json", "{\"taskId\":\"" + taskId + "\",\"url\":\"/proxy/" + taskId + "\"}");
                } catch (Exception error) { return newFixedLengthResponse(Response.Status.BAD_REQUEST, "text/plain", "invalid fixture task"); }
            }
            if (request.getMethod() == Method.DELETE) return newFixedLengthResponse(Response.Status.OK, "application/json", "{}");
            if (path.equals("/proxy/" + taskId)) nextRequests.incrementAndGet();
            return media.serve(request);
        }
        @Override public void close() { stop(); }
    }

    @Test public void optInSameSourceNativeQueueProbe() throws Exception {
        org.junit.Assume.assumeTrue("same-source network probe requires opt-in",
                "true".equals(InstrumentationRegistry.getArguments().getString("esp14LocalProxyLive")));
        var instrumentation = InstrumentationRegistry.getInstrumentation();
        instrumentation.startActivitySync(new android.content.Intent(context(), com.fongmi.android.tv.ui.activity.HomeActivity.class)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK));
        awaitPage(() -> !VodConfig.get().getSites().isEmpty(), 20_000, "saved source configuration");
        var history = com.fongmi.android.tv.bean.History.get().get(0);
        com.fongmi.android.tv.api.loader.BaseLoader.get().getSpider(history.getSiteKey()).homeContent(false);
        var result = SiteApi.playerContent(history.getSiteKey(), history.getVodFlag(), history.getEpisodeUrl(), PlayerSetting.EXO);
        var task = LocalProxyPreloadTask.open(result.getRealUrl(), com.github.catvod.net.OkHttp.player(), call -> {}, () -> true);
        var engine = new AtomicReference<ExoPlayerEngine>();
        var failure = new AtomicReference<Throwable>();
        var lease = new AtomicReference<LocalProxyPreloadTask.QueueLease>();
        var diagnostic = new AtomicReference<>("not-sampled");
        boolean enabled = PreloadSetting.isNextEpisodePreload(), autoplay = PlayerSetting.isAutoPlay();
        PreloadSetting.putNextEpisodePreload(true); PlayerSetting.putAutoPlay(true);
        try (var bytes = new Fixture(makeMp4(context(), 53))) {
            bytes.currentMp4 = bytes.mp4; bytes.start();
            SiteApi.PreparedVodPlayer raw;
            try (var resolver = new com.fongmi.android.tv.playback.vod.isolation.VodResolveClient(context())) {
                raw = SiteApi.preloadPythonPlayer(history.getSiteKey(), history.getVodFlag(), history.getEpisodeUrl(), resolver, null, false, result.getRealUrl());
            }
            assertNotNull(raw);
            var rewritten = task.register(com.fongmi.android.tv.bean.Result.fromJson(raw.raw()), raw.headers());
            task.warm(MediaSourceFactory.getCache(), 64 * 1024); lease.set(task.queueLease("source-probe-next", () -> true, () -> true));
            main(() -> {
                engine.set(new ExoPlayerEngine(com.fongmi.android.tv.player.engine.PlayerEngine.HARD, new Player.Listener() {
                    @Override public void onPlayerError(PlaybackException error) { failure.set(error); }
                }));
                engine.get().start(PlaySpec.from("probe-current", bytes.url("current.mp4"), Map.of(), MediaMetadata.EMPTY), 0, true);
            });
            awaitPage(() -> engine.get().getPlayer().getPlaybackState() == Player.STATE_READY, 10_000, "controlled current reaches READY");
            main(() -> assertTrue(engine.get().appendVodPlaylistItem(PlaySpec.from(rewritten, "work", MediaMetadata.EMPTY), "source-probe-next", lease.get())));
            var bufferUs = new java.util.concurrent.atomic.AtomicLong(C.TIME_UNSET);
            var pending = new java.util.concurrent.atomic.AtomicBoolean();
            awaitPage(() -> {
                if (failure.get() != null) throw new AssertionError("same-source native queue error", failure.get());
                sampleNativeSuccessorPreload((ExoPlayer) engine.get().getPlayer(), bufferUs, pending, diagnostic);
                return bufferUs.get() == C.TIME_END_OF_SOURCE || bufferUs.get() >= 2_000_000;
            }, 20_000, "same-source native successor must preload two seconds of samples");
        } catch (AssertionError error) {
            throw new AssertionError("same-source native snapshot=" + diagnostic.get() + " refusal="
                    + (lease.get() == null ? "no-lease" : lease.get().queueRefusalReason()), error);
        } finally {
            main(() -> { if (engine.get() != null) engine.get().release(); });
            if (lease.get() != null) lease.get().close(); task.close();
            PreloadSetting.putNextEpisodePreload(enabled); PlayerSetting.putAutoPlay(autoplay);
            var status = new android.os.Bundle(); status.putString("stream", "ESP14_SAME_SOURCE_NATIVE " + diagnostic.get() + "\n");
            instrumentation.sendStatus(2, status);
        }
    }

    @Test public void sharedBuilderHandsOffSeekableMp4WithoutOpeningItsStartupAgain() throws Exception {
        handoff(false);
    }

    @Test public void sharedBuilderHandsOffVodHlsWithoutOpeningItsStartupAgain() throws Exception {
        handoff(true);
    }

    @Test public void removalClosesAnInFlightSourceAndDiscardsItsCandidate() throws Exception {
        var io = new TransferEvents();
        try (var upstream = new Fixture(null); var session = new Session(io)) {
            upstream.start();
            var slow = MediaItem.fromUri(upstream.url("slow.mp4"));
            main(() -> session.preload(slow));
            assertTrue("HTTP must actually open before removal", io.started.await(10, TimeUnit.SECONDS));
            main(() -> {
                assertTrue(session.manager.remove(slow));
                assertNull(session.manager.getMediaSource(slow));
            });
            assertTrue("removal must close the active HTTP transfer", io.ended.await(5, TimeUnit.SECONDS));
        }
    }

    @Test public void mp4WithoutAValidatorUsesTheOrdinaryPath() throws Exception {
        checkDiskHandoff(false);
    }

    @Test public void boundedFallbackWarmsVodHlsForTheSameParentOnly() throws Exception {
        checkDiskHandoff(true);
    }

    @Test public void cancellationClosesTheStreamingCallBeforeItsConfiguredTimeout() throws Exception {
        var io = new TransferEvents();
        var cancellation = new NextEpisodeRequest.TransferCancellation();
        var client = new okhttp3.OkHttpClient.Builder().eventListener(cancellation)
                .readTimeout(15, TimeUnit.SECONDS).build();
        var factory = new OkHttpDataSource.Factory(client).setTransferListener(io);
        var executor = java.util.concurrent.Executors.newSingleThreadExecutor();
        try (var server = new Fixture(null)) {
            server.start();
            var ds = factory.createDataSource();
            var reading = executor.submit(() -> {
                try {
                    ds.open(new DataSpec.Builder().setUri(server.url("slow.mp4")).build());
                    byte[] buffer = new byte[4096];
                    while (ds.read(buffer, 0, buffer.length) != -1) { }
                    return false;
                } catch (IOException expected) {
                    return true;
                } finally {
                    ds.close();
                }
            });
            assertTrue(io.started.await(3, TimeUnit.SECONDS));
            cancellation.cancel();
            assertTrue(reading.get(3, TimeUnit.SECONDS));
            assertTrue(io.ended.await(1, TimeUnit.SECONDS));
        } finally {
            cancellation.cancel();
            executor.shutdownNow();
        }
    }

    @Test public void truncatedSpeculativeResourceIsNotReopenedAtItsSuffix() throws Exception {
        var dir = new File(context().getCacheDir(), "esp14-eof-" + UUID.randomUUID());
        var db = new StandaloneDatabaseProvider(context());
        var cache = new SimpleCache(dir, new NoOpCacheEvictor(), db);
        try (var server = new Fixture(null)) {
            server.truncateFirst = true;
            server.start();
            var client = new okhttp3.OkHttpClient.Builder().readTimeout(3, TimeUnit.SECONDS).build();
            var http = MediaSourceFactory.createNextEpisodeUpstream(client, Map.of());
            var task = new NextEpisodeCache(cache, http, Map.of(), () -> true, UUID.randomUUID().toString());
            org.junit.Assert.assertThrows(IOException.class,
                    () -> task.prefetch(MediaItem.fromUri(server.url("vod.m3u8")), true));
            assertEquals("a failed speculative response must not open a suffix", 1, server.startRequests.get());
        } finally {
            cache.release();
            SimpleCache.delete(dir, db);
        }
    }

    @Test public void refusesDifferentRangesOfTheSameSpeculativeResource() throws Exception {
        var dir = new File(context().getCacheDir(), "esp14-ranges-" + UUID.randomUUID());
        var db = new StandaloneDatabaseProvider(context());
        var cache = new SimpleCache(dir, new NoOpCacheEvictor(), db);
        try (var server = new Fixture(null)) {
            server.splitRanges = true;
            server.start();
            var task = new NextEpisodeCache(cache, new DefaultHttpDataSource.Factory(), Map.of());
            task.prefetch(MediaItem.fromUri(server.url("vod.m3u8")), true);
            assertEquals("no media request before all VOD ranges are checked", 0, server.startRequests.get());
            org.junit.Assert.assertFalse(task.hasWrittenData());
        } finally {
            cache.release();
            SimpleCache.delete(dir, db);
        }
    }

    @Test public void honorsForegroundRevalidationInstructions() {
        String url = "https://episode.invalid/media.mp4";
        org.junit.Assert.assertFalse(NextEpisodeRequest.unchanged(url, Map.of("Cache-Control", "no-cache")));
        org.junit.Assert.assertFalse(NextEpisodeRequest.unchanged(url, Map.of("If-None-Match", "version")));
        org.junit.Assert.assertFalse(NextEpisodeRequest.unchanged(url, Map.of("Pragma", "no-cache")));
    }

    @Test public void oversizedVodNeverReadsMoreThanThePayloadBudget() throws Exception {
        var io = new TransferEvents();
        var dir = new File(context().getCacheDir(), "esp14-budget-" + UUID.randomUUID());
        var db = new StandaloneDatabaseProvider(context());
        var cache = new SimpleCache(dir, new NoOpCacheEvictor(), db);
        try (var server = new Fixture(null)) {
            server.large = true;
            server.start();
            var http = new DefaultHttpDataSource.Factory().setTransferListener(io);
            var task = new NextEpisodeCache(cache, http, Map.of(), () -> true, UUID.randomUUID().toString());
            org.junit.Assert.assertThrows(IOException.class,
                    () -> task.prefetch(MediaItem.fromUri(server.url("vod.m3u8")), true));
            assertEquals(MAX_BYTES, io.bytes.get());
        } finally {
            cache.release();
            SimpleCache.delete(dir, db);
        }
    }

    @Test public void rejectsAmbiguousOrUnsendableResponseValidators() throws Exception {
        org.junit.Assert.assertFalse(NextEpisodeRequest.isStrongEtag("\"café\""));
        org.junit.Assert.assertFalse(NextEpisodeRequest.isStrongEtag("W/\"weak\""));
        try (var server = new Fixture(makeMp4(context()))) {
            server.etag = "\"strong\"";
            server.start();
            String url = server.url("episode.mp4");
            var policy = new NextEpisodeRequest(url);
            var ambiguousTag = new okhttp3.OkHttpClient.Builder().addNetworkInterceptor(policy::intercept)
                    .addNetworkInterceptor(chain -> chain.proceed(chain.request()).newBuilder()
                            .addHeader("ETag", "\"another-version\"").build()).build();
            var bounded = new okhttp3.Request.Builder().url(url).header("Range", "bytes=0-255").build();
            try (var response = ambiguousTag.newCall(bounded).execute()) {
                assertEquals(206, response.code());
                assertNull(policy.version());
            }
            var ambiguousRange = new okhttp3.OkHttpClient.Builder()
                    .addNetworkInterceptor(new NextEpisodeRequest(url)::intercept)
                    .addNetworkInterceptor(chain -> {
                        var response = chain.proceed(chain.request());
                        return response.newBuilder().addHeader("Content-Range", response.header("Content-Range")).build();
                    }).build();
            org.junit.Assert.assertThrows(IOException.class, () -> {
                try (var ignored = ambiguousRange.newCall(bounded).execute()) { }
            });
        }
    }

    @Test public void openEndedMp4ReusesThePrefixWhenTheServerProvesItsVersion() throws Exception {
        checkVersionedMp4(false);
    }

    @Test public void replacedMp4FallsBackBeforeEmittingAnyOldBytes() throws Exception {
        checkVersionedMp4(true);
    }

    @Test public void realVodPageWarmsAndThenSwitchesToTheNextMp4() throws Exception {
        checkRealVodPage(false, false);
    }

    @Test public void realVodPageAlsoReusesThePrefixOnNaturalTransition() throws Exception {
        checkRealVodPage(true, false);
    }

    @Test public void backgroundPlaybackDoesNotStartAnotherEpisodePreload() throws Exception {
        checkRealVodPage(false, true);
    }

    @Test public void preparedTransportRefusesLocalRedirectBeforeRequest() throws Exception {
        var manager = context().getSystemService(android.net.ConnectivityManager.class);
        var addresses = manager.getLinkProperties(manager.getActiveNetwork()).getLinkAddresses();
        String host = addresses.stream().map(android.net.LinkAddress::getAddress)
                .filter(java.net.Inet4Address.class::isInstance).findFirst().orElseThrow().getHostAddress();
        var unwanted = new AtomicInteger();
        var server = new NanoHTTPD(host, 0) {
            @Override public Response serve(IHTTPSession request) {
                if (request.getUri().equals("/final.mp4")) return newFixedLengthResponse(Response.Status.OK, MIME_PLAINTEXT, "safe");
                if (request.getUri().startsWith("/proxy")) {
                    unwanted.incrementAndGet();
                    return newFixedLengthResponse(Response.Status.OK, MIME_PLAINTEXT, "unsafe");
                }
                var response = newFixedLengthResponse(Response.Status.REDIRECT, MIME_PLAINTEXT, "");
                response.addHeader("Location", request.getUri().equals("/good.mp4") ? "/final.mp4" : "/proxy.mp4");
                return response;
            }
        };
        try {
            server.start();
            var client = new okhttp3.OkHttpClient.Builder().followRedirects(false)
                    .addInterceptor(com.fongmi.android.tv.api.SiteApi::followPreparedRedirects).build();
            String base = "http://" + host + ":" + server.getListeningPort();
            try (var response = client.newCall(new okhttp3.Request.Builder().url(base + "/good.mp4").build()).execute()) {
                assertEquals("safe", response.body().string());
            }
            org.junit.Assert.assertThrows(java.io.IOException.class,
                    () -> client.newCall(new okhttp3.Request.Builder().url(base + "/bad.mp4").build()).execute().close());
            assertEquals("proxy must never receive a request", 0, unwanted.get());
        } finally {
            server.stop();
        }
    }

    @Test public void pythonPreparedResultsDoNotAcceptExtractorOriginsWithMediaSuffixes() {
        assertTrue(com.fongmi.android.tv.api.SiteApi.isRemoteDirectUrl("https://cdn.example/video.mp4"));
        org.junit.Assert.assertFalse(com.fongmi.android.tv.api.SiteApi.isRemoteDirectUrl("https://www.youtube.com/video.mp4"));
        org.junit.Assert.assertFalse(com.fongmi.android.tv.api.SiteApi.isRemoteDirectUrl("https://youtu.be/playlist.m3u8"));
        org.junit.Assert.assertFalse(com.fongmi.android.tv.api.SiteApi.isRemoteDirectUrl("https://cdn.example/indirect.strm"));
    }

    @Test public void realPythonPagePreResolvesAndDoesNotRepeatTheSlowNextEpisodeRequest() throws Exception {
        checkRealVodPage(true, false, true);
    }

    private void checkRealVodPage(boolean automatic, boolean background) throws Exception {
        checkRealVodPage(automatic, background, false);
    }

    @Test public void refusedPreparedRedirectTriggersOneNormalResolveOnTheSameCutover() throws Exception {
        checkRealVodPage(true, false, true, true);
    }

    private void checkRealVodPage(boolean automatic, boolean background, boolean python) throws Exception {
        checkRealVodPage(automatic, background, python, false);
    }

    @Test public void protectedMpvQueueUsesNativeEntryAndSameContextWithLocalPredecessor() throws Exception {
        checkProtectedMpvQueue(null);
    }

    @Test public void protectedMpvQueueWarmsAndReusesItsSelectedHlsSegment() throws Exception {
        byte[] segment;
        try (var input = InstrumentationRegistry.getInstrumentation().getContext().getAssets().open("vod-queue/sample_h264.ts")) {
            segment = readFixtureBytes(input);
        }
        final byte[] media = segment;
        var requests = new java.util.concurrent.CopyOnWriteArrayList<String>();
        okhttp3.Interceptor exchange = chain -> {
            var request = chain.request();
            assertEquals("fixture|value", request.url().queryParameter("signature"));
            String path = request.url().encodedPath();
            requests.add(path);
            if (path.endsWith("/next.m3u8")) {
                String manifest = "#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:8\n"
                        + "#EXTINF:8,\nhttps://media.example/cdn/segment.ts?signature=fixture%7Cvalue\n"
                        + "#EXT-X-ENDLIST\n";
                return new okhttp3.Response.Builder().request(request).protocol(okhttp3.Protocol.HTTP_1_1)
                        .code(200).message("master fixture").header("Content-Type", "application/vnd.apple.mpegurl")
                        .body(okhttp3.ResponseBody.create(manifest, okhttp3.MediaType.get("application/vnd.apple.mpegurl"))).build();
            }
            if (path.endsWith("/segment.ts")) {
                String range = request.header("Range");
                int start = 0;
                int end = media.length - 1;
                if (range != null) {
                    String[] values = range.substring("bytes=".length()).split("-", -1);
                    start = values[0].isEmpty() ? Math.max(0, media.length - Integer.parseInt(values[1])) : Integer.parseInt(values[0]);
                    end = values[0].isEmpty() || values[1].isEmpty() ? media.length - 1 : Math.min(end, Integer.parseInt(values[1]));
                }
                byte[] body = request.method().equals("HEAD") ? new byte[0] : java.util.Arrays.copyOfRange(media, start, end + 1);
                var response = new okhttp3.Response.Builder().request(request).protocol(okhttp3.Protocol.HTTP_1_1)
                        .code(range == null ? 200 : 206).message("HLS segment fixture").header("Content-Type", "video/mp2t")
                        .header("Accept-Ranges", "bytes").header("Content-Length", Integer.toString(body.length))
                        .body(okhttp3.ResponseBody.create(body, okhttp3.MediaType.get("video/mp2t")));
                if (range != null) response.header("Content-Range", "bytes " + start + "-" + end + "/" + media.length);
                return response.build();
            }
            throw new java.io.IOException("Unexpected fixture request");
        };
        var open = androidx.media3.mpvplayer.VodMpvQueueTransport.class.getDeclaredMethod("open",
                String.class, Map.class, okhttp3.Interceptor.class, java.util.function.UnaryOperator.class,
                java.util.function.Consumer.class, long.class, boolean.class);
        open.setAccessible(true);
        boolean wasEnabled = com.fongmi.android.tv.setting.PreloadSetting.isNextEpisodePreload();
        var transport = (androidx.media3.mpvplayer.VodMpvQueueTransport) open.invoke(null,
                "https://media.example/hls/next.m3u8?signature=fixture%7Cvalue", Map.of(), exchange, null,
                (java.util.function.Consumer<androidx.media3.mpvplayer.VodMpvQueueTransport>) ignored -> { }, 0L, true);
        assertEquals("ready", transport.hlsWarmStatus());
        assertTrue(hasActualProtectedMpvMediaRead(transport));
        var c = context();
        var local = File.createTempFile("p12-hls-predecessor", ".mp4", c.getCacheDir());
        Files.write(local.toPath(), makeMp4(c, 8));
        var texture = new android.graphics.SurfaceTexture(false);
        texture.setDefaultBufferSize(960, 540);
        var surface = new android.view.Surface(texture);
        var playerRef = new java.util.concurrent.atomic.AtomicReference<androidx.media3.mpvplayer.MpvPlayer>();
        var transitioned = new java.util.concurrent.atomic.AtomicBoolean();
        try {
            main(() -> {
                com.fongmi.android.tv.setting.PreloadSetting.putNextEpisodePreload(true);
                var player = new androidx.media3.mpvplayer.MpvPlayer(c, androidx.media3.mpvplayer.MpvPlayerConfig.builder(c).build());
                playerRef.set(player); player.setVideoSurface(surface);
                player.setMediaItem(new MediaItem.Builder().setMediaId("hls-base").setUri(android.net.Uri.fromFile(local)).build());
                player.prepare(); player.play();
            });
            awaitPage(() -> playerRef.get().isPlaying() && playerRef.get().getDuration() > 10_000, 20_000,
                    "predecessor must play before arming the protected HLS candidate");
            main(() -> assertTrue(playerRef.get().appendProtectedVod(
                    new MediaItem.Builder().setMediaId("selected-hls").setUri(transport.playbackUrl())
                            .setMimeType(MimeTypes.APPLICATION_M3U8).build(), transport,
                    new androidx.media3.mpvplayer.MpvPlayer.VodQueueListener() {
                        @Override public void onTransition(String id, long position, long duration) {
                            assertEquals("selected-hls", id); transitioned.set(true); playerRef.get().completeProtectedVod(id, transport);
                        }
                        @Override public void onRefused(String id, boolean predecessorEnded) { transitioned.set(true); }
                    })));
            awaitPage(() -> transport.hasNativeMediaRequest() && playerRef.get().getCurrentMediaItem().mediaId.equals("hls-base"),
                    8_000, "native must fetch the armed HLS media lease while predecessor remains current");
            awaitPage(() -> transitioned.get(), 20_000, "native MPV loads the HLS successor");
            assertTrue(transport.hasReplayedHlsWarmMedia());
            assertEquals("one origin GET warmed the exact selected segment; MPV reuses its response", 1,
                    requests.stream().filter(path -> path.endsWith("/segment.ts")).count());
            awaitPage(() -> "selected-hls".equals(playerRef.get().getCurrentMediaItem().mediaId)
                            && playerRef.get().isPlaying() && playerRef.get().getCurrentPosition() > 0,
                    10_000, "the same native instance plays the prewarmed HLS segment");
        } finally {
            main(() -> { if (playerRef.get() != null) playerRef.get().release();
                com.fongmi.android.tv.setting.PreloadSetting.putNextEpisodePreload(wasEnabled); });
            transport.close(); surface.release(); texture.release(); local.delete();
        }
    }

    @Test public void protectedMpvQueuePrefetchesAndAdoptsMkvThroughTheSameNativePlayer() throws Exception {
        try (var asset = context().getAssets().open("exo-ass/sample-embedded.mkv")) {
            checkProtectedMpvQueue(readFixtureBytes(asset));
        }
    }

    private void checkProtectedMpvQueue(byte[] mkv) throws Exception {
        Context c = context();
        var file = File.createTempFile("p12-owned-predecessor", ".mp4", c.getCacheDir());
        Files.write(file.toPath(), makeMp4(c, 8));
        var first = android.net.Uri.fromFile(file);
        String url = mkv == null
                ? "https://storage.googleapis.com/exoplayer-test-media-0/BigBuckBunny_320x180.mp4"
                : "https://media.example/next.mkv?signature=fixture%7Cvalue";
        boolean wasEnabled = com.fongmi.android.tv.setting.PreloadSetting.isNextEpisodePreload();
        var mpvRef = new java.util.concurrent.atomic.AtomicReference<androidx.media3.mpvplayer.MpvPlayer>();
        var cutover = new java.util.concurrent.atomic.AtomicReference<String>();
        var stopDuration = new java.util.concurrent.atomic.AtomicLong();
        var texture = new android.graphics.SurfaceTexture(false);
        texture.setDefaultBufferSize(960, 540);
        var surface = new android.view.Surface(texture);
        try (var transport = protectedMpvFixture(url, mkv)) {
            main(() -> {
                com.fongmi.android.tv.setting.PreloadSetting.putNextEpisodePreload(true);
                var mpv = new androidx.media3.mpvplayer.MpvPlayer(c, androidx.media3.mpvplayer.MpvPlayerConfig.builder(c).build());
                mpvRef.set(mpv);
                mpv.setVideoSurface(surface);
                mpv.setMediaItem(new MediaItem.Builder().setMediaId("base-local").setUri(first).build());
                mpv.prepare();
                mpv.play();
            });
            awaitPage(() -> mpvRef.get().isPlaying() && mpvRef.get().getDuration() > 10_000, 20_000,
                    "the owned local predecessor must actually play in libmpv");
            main(() -> {
                var mpv = mpvRef.get();
                var next = new MediaItem.Builder().setMediaId("protected-next").setUri(url).build();
                assertTrue("protected native successor must be submitted", mpv.appendProtectedVod(next, transport,
                        new androidx.media3.mpvplayer.MpvPlayer.VodQueueListener() {
                            @Override public void onTransition(String id, long position, long duration) {
                                assertTrue(mpv.isProtectedVodCurrent(id));
                                stopDuration.set(duration);
                                cutover.set(id);
                                mpv.completeProtectedVod(id, transport);
                            }
                            @Override public void onRefused(String id, boolean predecessorEnded) { cutover.set("refused"); }
                        }));
            });
            awaitPage(() -> mpvRef.get().hasPrefetchedProtectedVod() && hasActualProtectedMpvMediaRead(transport)
                    && "base-local".equals(mpvRef.get().getCurrentMediaItem().mediaId), 10_000,
                    "libmpv must read real protected media bytes while predecessor is current");
            awaitPage(() -> cutover.get() != null, 25_000, "native matching LOADED must arrive");
            assertEquals("protected-next", cutover.get());
            assertTrue("the saved duration belongs to the old local item", stopDuration.get() > 10_000 && stopDuration.get() < 20_000);
            awaitPage(() -> "protected-next".equals(mpvRef.get().getCurrentMediaItem().mediaId)
                    && mpvRef.get().isPlaying() && mpvRef.get().getCurrentPosition() > 0, 10_000,
                    "the same native player must actually play the adopted media, not merely append it");
        } finally {
            main(() -> {
                if (mpvRef.get() != null) mpvRef.get().release();
                com.fongmi.android.tv.setting.PreloadSetting.putNextEpisodePreload(wasEnabled);
            });
            surface.release();
            texture.release();
            file.delete();
        }
    }

    private static byte[] readFixtureBytes(java.io.InputStream input) throws IOException {
        var output = new java.io.ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int count;
        while ((count = input.read(buffer)) >= 0) output.write(buffer, 0, count);
        return output.toByteArray();
    }

    private static boolean hasActualProtectedMpvMediaRead(androidx.media3.mpvplayer.VodMpvQueueTransport transport) {
        try {
            var evidenceMethod = transport.getClass().getDeclaredMethod("queueEvidence");
            evidenceMethod.setAccessible(true);
            Object evidence = evidenceMethod.invoke(transport);
            var readMethod = evidence.getClass().getDeclaredMethod("firstMediaRead");
            readMethod.setAccessible(true);
            return readMethod.invoke(evidence) != null;
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError("actual native media byte-read evidence must be observable", failure);
        }
    }

    private static androidx.media3.mpvplayer.VodMpvQueueTransport protectedMpvFixture(String url, byte[] mkv) throws Exception {
        if (mkv == null) return androidx.media3.mpvplayer.VodMpvQueueTransport.open(url, Map.of());
        var open = androidx.media3.mpvplayer.VodMpvQueueTransport.class.getDeclaredMethod(
                "open", String.class, Map.class, okhttp3.Interceptor.class);
        open.setAccessible(true);
        okhttp3.Interceptor exchange = chain -> {
            var request = chain.request();
            assertEquals("fixture|value", request.url().queryParameter("signature"));
            String range = request.header("Range");
            int first = 0;
            int last = mkv.length - 1;
            if (range != null) {
                String[] bounds = range.substring("bytes=".length()).split("-", -1);
                first = bounds[0].isEmpty() ? Math.max(0, mkv.length - Integer.parseInt(bounds[1])) : Integer.parseInt(bounds[0]);
                last = bounds[0].isEmpty() || bounds[1].isEmpty() ? mkv.length - 1
                        : Math.min(last, Integer.parseInt(bounds[1]));
            }
            var response = new okhttp3.Response.Builder().request(request).protocol(okhttp3.Protocol.HTTP_1_1)
                    .message("fixture").header("Content-Type", "video/x-matroska");
            if (first > last) return response.code(416).header("Content-Range", "bytes */" + mkv.length)
                    .body(okhttp3.ResponseBody.create(new byte[0], null)).build();
            byte[] bytes = request.method().equals("HEAD") ? new byte[0] : java.util.Arrays.copyOfRange(mkv, first, last + 1);
            response.code(range == null ? 200 : 206).header("Content-Length", Integer.toString(last - first + 1))
                    .header("Accept-Ranges", "bytes")
                    .body(okhttp3.ResponseBody.create(bytes, okhttp3.MediaType.get("video/x-matroska")));
            if (range != null) response.header("Content-Range", "bytes " + first + "-" + last + "/" + mkv.length);
            return response.build();
        };
        return (androidx.media3.mpvplayer.VodMpvQueueTransport) open.invoke(null, url, Map.of(), exchange);
    }

    @Test public void realMpvPagePreloadsAndAdoptsItsProtectedNativeSuccessor() throws Exception {
        checkRealVodPage(true, false, true, false, com.fongmi.android.tv.setting.PlayerSetting.MPV);
    }

    @Test public void realMpvTypeFourPageQueuesWithCurrentEpisodeDiskPreloadEnabled() throws Exception {
        checkRealVodPage(true, false, true, false, com.fongmi.android.tv.setting.PlayerSetting.MPV,
                false, false, false, DiagnosticCase.MPV_TYPE_FOUR);
    }

    private void checkRealVodPage(boolean automatic, boolean background, boolean python, boolean rejected) throws Exception {
        checkRealVodPage(automatic, background, python, rejected, com.fongmi.android.tv.setting.PlayerSetting.EXO);
    }

    @Test public void lastFullscreenEpisodeKeepsExistingPlaybackControls() throws Exception {
        checkRealVodPage(true, false, true, false, com.fongmi.android.tv.setting.PlayerSetting.EXO, false, false, true);
    }

    @Test public void realTimeBarRetainsDispatchProvenance() throws Exception {
        checkRealVodPage(true, false, true, false, com.fongmi.android.tv.setting.PlayerSetting.EXO, false, false, false, DiagnosticCase.SEEK);
    }

    @Test public void realExoPagePrefetchesAes128HlsKeyAndSegmentsAndKeepsNativePlayer() throws Exception {
        checkRealVodPage(true, false, true, false, com.fongmi.android.tv.setting.PlayerSetting.EXO, false, true, false, DiagnosticCase.QUEUE);
    }

    @Test public void realExoPreloadsExtensionlessMp4AndPreservesSignedQuery() throws Exception {
        checkRealVodPage(true, false, true, false, com.fongmi.android.tv.setting.PlayerSetting.EXO,
                false, false, false, DiagnosticCase.EXTENSIONLESS);
    }

    @Test public void realExoPreloadsTransportStreamDespiteMisleadingSuffix() throws Exception {
        checkRealVodPage(true, false, true, false, com.fongmi.android.tv.setting.PlayerSetting.EXO,
                false, false, false, DiagnosticCase.PROGRESSIVE_TS);
    }

    @Test public void realExoKeepsDelayedResolutionThroughFullyBufferedTail() throws Exception {
        checkRealVodPage(true, false, true, false, com.fongmi.android.tv.setting.PlayerSetting.EXO, false, true, false, DiagnosticCase.TAIL);
    }

    @Test public void realExoQueuesSameOriginSingleVariantHlsVod() throws Exception {
        checkRealVodPage(true, false, true, false, com.fongmi.android.tv.setting.PlayerSetting.EXO, false, true, false, DiagnosticCase.SINGLE_VARIANT);
    }

    @Test public void realExoPreloadsEncryptedHlsFromOpaqueMultivariantPlaylist() throws Exception {
        checkRealVodPage(true, false, true, false, com.fongmi.android.tv.setting.PlayerSetting.EXO,
                false, true, false, DiagnosticCase.OPAQUE_MULTI_HLS);
    }

    @Test public void preparedHlsChildCanRedirectWithoutForwardingEpisodeCredentials() throws Exception {
        var network = context().getSystemService(android.net.ConnectivityManager.class);
        var properties = network.getLinkProperties(network.getActiveNetwork());
        String host = properties.getLinkAddresses().stream().map(android.net.LinkAddress::getAddress)
                .filter(java.net.Inet4Address.class::isInstance).findFirst().orElseThrow().getHostAddress();
        var offOriginReads = new AtomicInteger();
        var originAuth = new AtomicReference<String>();
        var foreignAuth = new AtomicReference<String>();
        var offOrigin = new NanoHTTPD(host, 0) {
            @Override public Response serve(IHTTPSession request) {
                offOriginReads.incrementAndGet();
                foreignAuth.set(request.getHeaders().get("authorization"));
                return newFixedLengthResponse(Response.Status.OK, "application/vnd.apple.mpegurl",
                        "#EXTM3U\n#EXT-X-TARGETDURATION:5\n#EXTINF:5,\nclip.ts\n#EXT-X-ENDLIST\n");
            }
        };
        var root = new NanoHTTPD(host, 0) {
            @Override public Response serve(IHTTPSession request) {
                originAuth.set(request.getHeaders().get("authorization"));
                var response = newFixedLengthResponse(Response.Status.REDIRECT, MIME_PLAINTEXT, "");
                response.addHeader("Location", "http://" + host + ":" + offOrigin.getListeningPort() + "/vod.m3u8");
                return response;
            }
        };
        try {
            offOrigin.start();
            root.start();
            var input = okhttp3.HttpUrl.get("http://" + host + ":" + root.getListeningPort() + "/one.m3u8");
            var guarded = com.fongmi.android.tv.api.SiteApi.preparedMediaClient(com.github.catvod.net.OkHttp.player(), input, "fixture");
            var request = new okhttp3.Request.Builder().url(input.resolve("child.m3u8"))
                    .header("Authorization", "episode-fixture").build();
            try (var response = guarded.newCall(request).execute()) { assertEquals(200, response.code()); }
            assertEquals("episode-fixture", originAuth.get());
            assertEquals(1, offOriginReads.get());
            assertNull(foreignAuth.get());
        } finally {
            root.stop();
            offOrigin.stop();
        }
    }

    @Test public void realExoQueuesTypeFourGetFromOpaqueIds() throws Exception {
        checkRealVodPage(true, false, true, false, com.fongmi.android.tv.setting.PlayerSetting.EXO, false, true, false, DiagnosticCase.TYPE_FOUR);
    }

    @Test public void typeFourSpeculativeGetNeverFollowsOffOriginOrUsesPost() throws Exception {
        var network = context().getSystemService(android.net.ConnectivityManager.class);
        var properties = network.getLinkProperties(network.getActiveNetwork());
        String host = properties.getLinkAddresses().stream().map(android.net.LinkAddress::getAddress)
                .filter(java.net.Inet4Address.class::isInstance).findFirst().orElseThrow().getHostAddress();
        var otherOrigin = new AtomicInteger();
        var apiReads = new AtomicInteger();
        var matchingGet = new AtomicInteger();
        var trap = new NanoHTTPD(host, 0) {
            @Override public Response serve(IHTTPSession request) {
                otherOrigin.incrementAndGet();
                return newFixedLengthResponse(Response.Status.OK, "application/json", "{}");
            }
        };
        var api = new NanoHTTPD(host, 0) {
            @Override public Response serve(IHTTPSession request) {
                apiReads.incrementAndGet();
                if (request.getMethod() == Method.GET && "opaque next &?".equals(request.getParms().get("play"))
                        && "line-a".equals(request.getParms().get("flag"))) matchingGet.incrementAndGet();
                var response = newFixedLengthResponse(Response.Status.REDIRECT, MIME_PLAINTEXT, "");
                response.addHeader("Location", "http://" + host + ":" + trap.getListeningPort() + "/elsewhere");
                return response;
            }
        };
        var config = com.fongmi.android.tv.api.config.VodConfig.get();
        var sites = config.getClass().getDeclaredField("sites");
        sites.setAccessible(true);
        var original = sites.get(config);
        try {
            trap.start();
            api.start();
            var site = new com.fongmi.android.tv.bean.Site();
            site.setKey("type4-redirect-fixture");
            site.setType(4);
            site.setApi("http://" + host + ":" + api.getListeningPort() + "/player-api");
            sites.set(config, java.util.List.of(site));
            assertNull(com.fongmi.android.tv.api.SiteApi.preloadTypeFourPlayer(site.getKey(), "line-a", "opaque next &?", call -> {}));
            assertEquals("one ordinary-shaped GET", 1, matchingGet.get());
            assertEquals("the other origin must not see any request", 0, otherOrigin.get());
            char[] oversized = new char[1001];
            java.util.Arrays.fill(oversized, 'a');
            site.setExt(new String(oversized));
            assertNull(com.fongmi.android.tv.api.SiteApi.preloadTypeFourPlayer(site.getKey(), "line-a", "opaque next &?", call -> {}));
            assertEquals("never speculate the ordinary POST branch", 1, apiReads.get());
        } finally {
            sites.set(config, original);
            api.stop();
            trap.stop();
        }
    }

    @Test public void realExoExpiredSuccessorIsDetachedBeforeNaturalRefresh() throws Exception {
        checkRealVodPage(true, false, true, false, com.fongmi.android.tv.setting.PlayerSetting.EXO, false, true, false, DiagnosticCase.QUEUE_LIFETIME);
    }

    @Test public void realExoShortEpisodeButtonReusesPreparedNextBeforeFifteenSeconds() throws Exception {
        checkRealVodPage(false, false, true, false, PlayerSetting.EXO, false, false, false, DiagnosticCase.EXPLICIT_NEXT);
    }

    @Test public void realExoNaturalNextKeepsExternalSubtitleAndDanmaku() throws Exception {
        checkRealVodPage(true, false, true, false, PlayerSetting.EXO, false, false, false, DiagnosticCase.SIDECARS);
    }

    @Test public void realExoExplicitNextKeepsExternalSubtitleAndDanmaku() throws Exception {
        checkRealVodPage(false, false, true, false, PlayerSetting.EXO, false, false, false, DiagnosticCase.EXPLICIT_SIDECARS);
    }

    @Test public void mpvDirectExternalSubtitleSelectionKeepsRendering() throws Exception {
        var instrumentation = InstrumentationRegistry.getInstrumentation();
        var home = instrumentation.startActivitySync(new android.content.Intent(context(), com.fongmi.android.tv.ui.activity.HomeActivity.class)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK));
        var player = new AtomicReference<androidx.media3.mpvplayer.MpvPlayer>();
        var surface = new AtomicReference<android.view.SurfaceView>();
        var failure = new AtomicReference<PlaybackException>();
        File local = File.createTempFile("mpv-subtitle-local", ".mp4", context().getCacheDir());
        Files.write(local.toPath(), makeMp4(context(), 24));
        try (var source = new Fixture(null)) {
            source.start();
            main(() -> {
                var view = new android.view.SurfaceView(home); surface.set(view);
                ((android.view.ViewGroup) home.getWindow().getDecorView()).addView(view,
                        new android.view.ViewGroup.LayoutParams(960, 540));
                var config = androidx.media3.mpvplayer.MpvPlayerConfig.builder(context()).vo("mediacodec_embed")
                        .hwdec("mediacodec").build();
                var mpv = new androidx.media3.mpvplayer.MpvPlayer(context(), config); player.set(mpv);
                mpv.addListener(new Player.Listener() { @Override public void onPlayerError(PlaybackException error) { failure.set(error); } });
                mpv.setInitialOsdSurfaceRequested("true".equals(InstrumentationRegistry.getArguments().getString("esp14PrewarmOsd")));
                mpv.setVideoSurfaceView(view);
                mpv.setMediaItem(new MediaItem.Builder().setUri(android.net.Uri.fromFile(local))
                        .setSubtitleConfigurations(java.util.List.of(new MediaItem.SubtitleConfiguration.Builder(android.net.Uri.parse(source.url("successor.srt")))
                                .setMimeType(MimeTypes.APPLICATION_SUBRIP).setLabel("successor").build())).build());
                mpv.prepare(); mpv.play();
            });
            awaitPage(() -> {
                if (failure.get() != null) throw new AssertionError(failure.get());
                return player.get().isPlaying() && player.get().getCurrentPosition() > 0
                        && player.get().getCurrentTracks().getGroups().stream().anyMatch(g -> g.getType() == C.TRACK_TYPE_TEXT);
            }, 15_000, "local media and external subtitle must load");
            var before = new java.util.concurrent.atomic.AtomicLong();
            main(() -> {
                var mpv = player.get(); before.set(mpv.getCurrentPosition());
                String id = mpv.getCurrentTracks().getGroups().stream().filter(g -> g.getType() == C.TRACK_TYPE_TEXT)
                        .findFirst().orElseThrow().getTrackFormat(0).id;
                mpv.setTrackSelection(C.TRACK_TYPE_TEXT, id.substring(id.lastIndexOf(':') + 1));
            });
            var observed = new AtomicReference<String>();
            awaitPage(() -> {
                String text = is.xyz.mpv.MPVLib.getPropertyString("sub-text");
                double position = is.xyz.mpv.MPVLib.getPropertyDouble("time-pos");
                observed.set("position=" + position + " before=" + before.get() + " text=" + text
                        + " seeking=" + is.xyz.mpv.MPVLib.getPropertyBoolean("seeking")
                        + " pause=" + is.xyz.mpv.MPVLib.getPropertyBoolean("pause")
                        + " cachePause=" + is.xyz.mpv.MPVLib.getPropertyBoolean("paused-for-cache"));
                return text != null && text.contains("successor subtitle") && position * 1000 > before.get() + 2_000;
            }, 8_000, "subtitle must remain rendered while local playback advances");
            var status = new android.os.Bundle(); status.putString("stream", "ESP14_LOCAL_SUB " + observed.get() + "\n");
            instrumentation.sendStatus(2, status);
        } finally {
            main(() -> { if (player.get() != null) player.get().release();
                if (surface.get() != null && surface.get().getParent() instanceof android.view.ViewGroup parent) parent.removeView(surface.get()); });
            local.delete();
        }
    }

    @Test public void localProxyManualMpvHandoffKeepsExternalSubtitleRendering() throws Exception {
        var instrumentation = InstrumentationRegistry.getInstrumentation();
        var home = instrumentation.startActivitySync(new android.content.Intent(context(), com.fongmi.android.tv.ui.activity.HomeActivity.class)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK));
        var engine = new AtomicReference<com.fongmi.android.tv.player.engine.MpvPlayerEngine>();
        var view = new AtomicReference<android.view.SurfaceView>();
        var error = new AtomicReference<PlaybackException>();
        File local = File.createTempFile("mpv-owned-subtitle", ".mp4", context().getCacheDir());
        Files.write(local.toPath(), makeMp4(context(), 24));
        try (var bytes = new Fixture(Files.readAllBytes(local.toPath())); var helper = new QueueHelperFixture(bytes)) {
            bytes.currentMp4 = bytes.mp4; bytes.start(); helper.start();
            var task = LocalProxyPreloadTask.open(helper.url("proxy/current"), new okhttp3.OkHttpClient(), call -> {}, () -> true);
            var source = com.fongmi.android.tv.bean.Result.fromJson("{\"parse\":0,\"format\":\"video/mp4\",\"url\":\"https://fixture.invalid/next.mp4\",\"subs\":[{\"name\":\"English\",\"lang\":\"en\",\"format\":\"application/x-subrip\",\"url\":"
                    + org.json.JSONObject.quote(bytes.url("successor.srt")) + "}]}");
            var rewritten = task.register(source, Map.of());
            task.warm(MediaSourceFactory.getCache(), 64 * 1024);
            var lease = task.queueLease("local-sidecar-next", () -> true, () -> true);
            try (var transport = androidx.media3.mpvplayer.VodMpvQueueTransport.openLocalProxyBound(lease, value -> {})) {
                main(() -> {
                    var surface = new android.view.SurfaceView(home); view.set(surface);
                    ((android.view.ViewGroup) home.getWindow().getDecorView()).addView(surface,
                            new android.view.ViewGroup.LayoutParams(960, 540));
                    var instance = new com.fongmi.android.tv.player.engine.MpvPlayerEngine(
                            com.fongmi.android.tv.player.engine.PlayerEngine.HARD, new Player.Listener() {
                        @Override public void onPlayerError(PlaybackException failure) { error.set(failure); }
                    }, (width, height) -> {});
                    engine.set(instance); instance.getPlayer().setVideoSurfaceView(surface);
                    instance.start(PlaySpec.from("local-sidecar-base", android.net.Uri.fromFile(local).toString(), Map.of(), MediaMetadata.EMPTY), 0, true);
                });
                awaitPage(() -> {
                    if (error.get() != null) throw new AssertionError(error.get());
                    return engine.get().getPlayer().isPlaying() && engine.get().getPlayer().getCurrentPosition() > 0;
                }, 15_000, "controlled predecessor must play before explicit handoff");
                var originalPlayer = engine.get().getPlayer();
                assertTrue("handoff requires a typed local proxy lease", transport.isLocalProxyLease());
                var next = PlaySpec.from(rewritten, "local-sidecar-next", MediaMetadata.EMPTY);
                main(() -> assertEquals(com.fongmi.android.tv.player.engine.PlayerEngine.VodAdvanceResult.STARTED,
                        engine.get().advancePreparedVod(next, "local-sidecar-next", transport)));
                awaitPage(() -> {
                    if (error.get() != null) throw new AssertionError(error.get());
                    var nativePlayer = engine.get().getPlayer();
                    return nativePlayer.isPlaying() && nativePlayer.getCurrentPosition() > 0
                            && "local-sidecar-next".equals(nativePlayer.getCurrentMediaItem().mediaId)
                            && nativePlayer.getCurrentTracks().getGroups().stream().anyMatch(group -> group.getType() == C.TRACK_TYPE_TEXT);
                }, 15_000, "same native player must adopt the leased media and expose its subtitle");
                var selectedAt = new java.util.concurrent.atomic.AtomicLong();
                main(() -> {
                    var nativePlayer = engine.get().getPlayer();
                    var format = nativePlayer.getCurrentTracks().getGroups().stream().filter(group -> group.getType() == C.TRACK_TYPE_TEXT)
                            .findFirst().orElseThrow().getTrackFormat(0);
                    String id = format.id.substring(format.id.lastIndexOf(':') + 1);
                    selectedAt.set(nativePlayer.getCurrentPosition());
                    ((androidx.media3.mpvplayer.MpvPlayer) nativePlayer).setTrackSelection(C.TRACK_TYPE_TEXT, id);
                });
                var sustainedAt = new java.util.concurrent.atomic.AtomicLong();
                awaitPage(() -> {
                    String text = is.xyz.mpv.MPVLib.getPropertyString("sub-text");
                    long position = engine.get().getPlayer().getCurrentPosition();
                    if (text == null || !text.contains("successor subtitle") || position <= selectedAt.get() + 2_000) return false;
                    sustainedAt.set(position);
                    return true;
                }, 6_000, "loaded successor subtitle must render while playback advances");
                main(() -> {
                    org.junit.Assert.assertSame("manual handoff must retain the native player", originalPlayer, engine.get().getPlayer());
                    assertTrue("successor must retain the typed lease", engine.get().hasProtectedVodLease(next));
                    var item = engine.get().getPlayer().getCurrentMediaItem();
                    assertEquals(1, item.localConfiguration.subtitleConfigurations.size());
                    var subtitle = item.localConfiguration.subtitleConfigurations.get(0);
                    assertEquals(bytes.url("successor.srt"), subtitle.uri.toString());
                    assertEquals(MimeTypes.APPLICATION_SUBRIP, subtitle.mimeType);
                    assertEquals(task.playbackUrl(), item.localConfiguration.uri.toString());
                    assertFalse(engine.get().getPlayer().getCurrentMediaItem().requestMetadata.extras.getBoolean(SiteApi.PREPARED_TRANSPORT));
                });
                assertTrue("only native replay, not warmup, counts as real successor media", transport.hasNativeMediaRequest());
                assertTrue("successor subtitle must be fetched from its declared URI", bytes.successorSubRequests.get() > 0);
                var status = new android.os.Bundle();
                status.putString("stream", "ESP14_LOCAL_MANUAL_SIDECAR samePlayer=true typedLease=true realMediaRead=true sustainedCue=true selectedAtMs="
                        + selectedAt.get() + " positionMs=" + sustainedAt.get()
                        + " subtitleRequests=" + bytes.successorSubRequests.get() + "\n");
                instrumentation.sendStatus(2, status);
            } finally {
                main(() -> { if (engine.get() != null) engine.get().release(); });
                lease.close(); task.close();
            }
        } finally {
            main(() -> { if (view.get() != null && view.get().getParent() instanceof android.view.ViewGroup parent) parent.removeView(view.get()); });
            local.delete();
        }
    }

    @Test public void realMpvNaturalNextKeepsExternalSubtitleAndDanmaku() throws Exception {
        checkRealVodPage(true, false, true, false, PlayerSetting.MPV, false, false, false, DiagnosticCase.MPV_SIDECARS);
    }

    @Test public void realMpvExplicitNextKeepsExternalSubtitleAndDanmaku() throws Exception {
        checkRealVodPage(false, false, true, false, PlayerSetting.MPV, false, false, false, DiagnosticCase.MPV_EXPLICIT_SIDECARS);
    }

    @Test public void realMpvShortEpisodeButtonStartsItsProtectedPreparedSuccessor() throws Exception {
        checkRealVodPage(false, false, true, false, PlayerSetting.MPV, false, false, false, DiagnosticCase.MPV_EXPLICIT_NEXT);
    }

    @Test public void adaptiveSlowResolveManualNextEnabledThreeSamples() throws Exception {
        for (int sample = 0; sample < 3; sample++)
            checkRealVodPage(false, false, true, false, PlayerSetting.EXO, false, false, false, DiagnosticCase.PERF_MANUAL_ENABLED);
    }

    @Test public void adaptiveSlowResolveManualNextDisabledThreeSamples() throws Exception {
        for (int sample = 0; sample < 3; sample++)
            checkRealVodPage(false, false, true, false, PlayerSetting.EXO, false, false, false, DiagnosticCase.PERF_MANUAL_DISABLED);
    }

    @Test public void adaptiveSlowResolveNaturalEofRefreshesAtMostOnce() throws Exception {
        checkRealVodPage(true, false, true, false, PlayerSetting.EXO, false, false, false, DiagnosticCase.PERF_NATURAL);
    }

    @Test public void expiredRawResolutionCannotBeAdmitted() throws Exception {
        var config = com.fongmi.android.tv.api.config.VodConfig.get();
        var sites = config.getClass().getDeclaredField("sites");
        sites.setAccessible(true);
        Object original = sites.get(config);
        boolean enabled = com.fongmi.android.tv.setting.PreloadSetting.isNextEpisodePreload();
        try {
            var site = new com.fongmi.android.tv.bean.Site();
            site.setKey("raw-age-fixture");
            site.setApi("https://example.invalid/player-api");
            site.setType(4);
            sites.set(config, java.util.List.of(site));
            com.fongmi.android.tv.setting.PreloadSetting.putNextEpisodePreload(true);
            long now = android.os.SystemClock.elapsedRealtime();
            String raw = "{\"parse\":0,\"url\":\"https://example.invalid/episode.mp4\"}";
            var fresh = new com.fongmi.android.tv.api.SiteApi.PreparedVodPlayer(site, 4, site.getKey(), site.getApi(), site.getExt(),
                    "direct", "opaque-next", config.getCid(), site.getHeader(), config.getFlags(), now, raw);
            var stale = new com.fongmi.android.tv.api.SiteApi.PreparedVodPlayer(site, 4, site.getKey(), site.getApi(), site.getExt(),
                    "direct", "opaque-next", config.getCid(), site.getHeader(), config.getFlags(), now - 31_000, raw);
            assertNotNull(com.fongmi.android.tv.api.SiteApi.prepareExoPlaylistResult(fresh, call -> {}, false));
            assertNull(com.fongmi.android.tv.api.SiteApi.prepareExoPlaylistResult(stale, call -> {}, false));
        } finally {
            com.fongmi.android.tv.setting.PreloadSetting.putNextEpisodePreload(enabled);
            sites.set(config, original);
        }
    }

    @Test public void realExoStartsPreloadInFullyBufferedTail() throws Exception {
        checkRealVodPage(true, false, true, false, com.fongmi.android.tv.setting.PlayerSetting.EXO, false, true, false, DiagnosticCase.TAIL_START);
    }


    @Test public void unsupportedCurrentRouteIsNotReportedAsOutsideWindow() throws Exception {
        var config = com.fongmi.android.tv.api.config.VodConfig.get();
        var sites = config.getClass().getDeclaredField("sites");
        sites.setAccessible(true);
        Object previousSites = sites.get(config);
        boolean enabled = com.fongmi.android.tv.setting.PreloadSetting.isNextEpisodePreload();
        boolean logging = com.github.catvod.crawler.DebugLogStore.isEnabled();
        var preload = new NextEpisodePreload();
        String marker = "route-fixture-" + UUID.randomUUID();
        var site = new com.fongmi.android.tv.bean.Site();
        site.setKey("route-fixture");
        site.setType(4);
        site.setApi("https://example.invalid/player-api");
        try {
            sites.set(config, java.util.List.of(site));
            com.fongmi.android.tv.setting.PreloadSetting.putNextEpisodePreload(true);
            com.github.catvod.crawler.DebugLogStore.setEnabled(true);
            com.github.catvod.crawler.SpiderDebug.log("exo-next-episode", "%s", marker);
            var item = new androidx.media3.common.MediaItem.Builder().setUri("http://127.0.0.1:9876/proxy/episode.mp4").build();
            var player = (androidx.media3.common.Player) java.lang.reflect.Proxy.newProxyInstance(
                    androidx.media3.common.Player.class.getClassLoader(), new Class[]{androidx.media3.common.Player.class},
                    (proxy, method, args) -> switch (method.getName()) {
                        case "getCurrentMediaItem" -> item;
                        case "isPlaying" -> true;
                        case "isPlayingAd", "isCurrentMediaItemLive" -> false;
                        case "getPlaybackState" -> androidx.media3.common.Player.STATE_READY;
                        case "getDuration", "getBufferedPosition" -> 100_000L;
                        case "getCurrentPosition" -> 80_000L;
                        case "getTotalBufferedDuration" -> 20_000L;
                        case "getPlaybackParameters" -> androidx.media3.common.PlaybackParameters.DEFAULT;
                        default -> throw new AssertionError("unexpected player call " + method.getName());
                    });
            long now = android.os.SystemClock.elapsedRealtime();
            main(() -> {
                for (int seconds = 0; seconds <= 20; seconds++) {
                    preload.tick(player, new NextEpisodePreload.Target("show", site.getKey(), "line", "one", "line", "two"),
                            now + seconds * 1_000L, true, false);
                }
            });
            String log = debugAfter(marker);
            assertTrue("local route must have its own diagnostic", log.contains("phase=unsupported_current_route"));
            assertFalse("route rejection is not a time-window failure", log.contains("phase=outside_preload_window"));
            assertFalse("diagnostic fix must not start a disallowed request", log.contains("phase=resolving"));
        } finally {
            main(preload::reset);
            sites.set(config, previousSites);
            com.fongmi.android.tv.setting.PreloadSetting.putNextEpisodePreload(enabled);
            com.github.catvod.crawler.DebugLogStore.setEnabled(logging);
        }
    }

    @Test public void realExoPageAdoptsEmbeddedSubtitlesWithoutOrdinaryRestart() throws Exception {
        checkRealVodPage(true, false, true, false, PlayerSetting.EXO, false, false, false, DiagnosticCase.SUBTITLE_HANDOFF);
    }

    @Test public void realExoPageResumesPreloadAfterErrorRecovery() throws Exception {
        checkRealVodPage(true, false, true, false, PlayerSetting.EXO, false, false, false, DiagnosticCase.RECOVERY_HANDOFF);
    }

    @Test public void optInSameSourceProxyRegistrationProbe() throws Exception {
        org.junit.Assume.assumeTrue("live source probe requires explicit opt-in",
                "true".equals(InstrumentationRegistry.getArguments().getString("esp14LocalProxyLive")));
        var instrumentation = InstrumentationRegistry.getInstrumentation();
        instrumentation.startActivitySync(new android.content.Intent(context(),
                com.fongmi.android.tv.ui.activity.HomeActivity.class).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK));
        awaitPage(() -> !VodConfig.get().getSites().isEmpty(), 20_000, "saved source configuration must load");
        var histories = com.fongmi.android.tv.bean.History.get();
        assertFalse(histories.isEmpty());
        var history = histories.get(0);
        assertTrue(SiteApi.supportsPythonPreload(history.getSiteKey()));
        String stage = "foreground_result";
        String shape = "unobserved";
        LocalProxyPreloadTask task = null;
        try {
            var current = SiteApi.playerContent(history.getSiteKey(), history.getVodFlag(), history.getEpisodeUrl(), PlayerSetting.EXO);
            String currentUri = current.getRealUrl();
            assertNotNull("the same configured helper must be active", LocalProxyPreloadPolicy.proxyOrigin(currentUri));
            stage = "verify_helper";
            task = LocalProxyPreloadTask.open(currentUri, com.github.catvod.net.OkHttp.player(), call -> {}, () -> true);
            stage = "isolated_source";
            SiteApi.PreparedVodPlayer prepared;
            try (var client = new com.fongmi.android.tv.playback.vod.isolation.VodResolveClient(context())) {
                prepared = SiteApi.preloadPythonPlayer(history.getSiteKey(), history.getVodFlag(), history.getEpisodeUrl(),
                        client, null, false, currentUri);
            }
            assertNotNull("isolated resolution must preserve a usable result", prepared);
            var source = com.fongmi.android.tv.bean.Result.fromJson(prepared.raw());
            shape = "parse=" + source.getParse() + " jx=" + source.getJx()
                    + " drm=" + (source.getDrm() != null) + " multi=" + source.getUrl().isMulti()
                    + " playUrl=" + !source.getPlayUrl().isEmpty()
                    + " cencMarker=" + source.getUrl().v().contains("#hg-cenc=")
                    + " sourceLoopback=" + (LocalProxyPreloadPolicy.proxyOrigin(source.getRealUrl()) != null);
            stage = "register_task";
            var rewritten = task.register(source, prepared.headers());
            assertNotNull(rewritten);
            assertFalse("probe must use an independent owned task", LocalProxyPreloadTask.taskIdFor(currentUri)
                    .equals(LocalProxyPreloadTask.taskIdFor(rewritten.getRealUrl())));
            stage = "warm_media";
            long warmed = task.warm(MediaSourceFactory.getCache());
            assertTrue("same-source media must actually enter disk cache", warmed > 0 && warmed <= 2 * 1024 * 1024);
            var tasks = localProxyStatus(currentUri);
            assertTrue("the existing current task must survive real media warming",
                    tasks.has(LocalProxyPreloadTask.taskIdFor(currentUri)));
            assertTrue("the owned next task must survive warm completion",
                    tasks.has(LocalProxyPreloadTask.taskIdFor(rewritten.getRealUrl())));
            shape += " warmedBytes=" + warmed;
            stage = "warmed";
        } catch (Exception failure) {
            throw new AssertionError("proxy registration probe stage=" + stage + " reason="
                    + LocalProxyPreloadTask.refusalReason(failure) + " shape=" + shape);
        } finally {
            if (task != null) task.close();
            var status = new android.os.Bundle();
            status.putString("stream", "ESP14_PROXY_REGISTRATION stage=" + stage + " shape=" + shape + "\n");
            instrumentation.sendStatus(2, status);
        }
    }

    @Test public void optInSameSourceLocalProxySerialPreload() throws Exception {
        org.junit.Assume.assumeTrue("live source replay requires explicit opt-in",
                "true".equals(InstrumentationRegistry.getArguments().getString("esp14LocalProxyLive")));
        var instrumentation = InstrumentationRegistry.getInstrumentation();
        var home = instrumentation.startActivitySync(new android.content.Intent(context(),
                com.fongmi.android.tv.ui.activity.HomeActivity.class).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK));
        awaitPage(() -> !VodConfig.get().getSites().isEmpty(), 20_000, "saved source configuration must load");
        var histories = com.fongmi.android.tv.bean.History.get();
        assertFalse("live replay uses the existing user history", histories.isEmpty());
        String replaySiteKey = InstrumentationRegistry.getArguments().getString("esp14HistorySiteKey");
        var history = replaySiteKey == null ? histories.get(0) : histories.stream()
                .filter(value -> replaySiteKey.equals(value.getSiteKey())).findFirst()
                .orElseThrow(() -> new AssertionError("requested saved source history must exist"));
        var bootstrap = new java.util.concurrent.CountDownLatch(1);
        com.fongmi.android.tv.utils.Task.execute(() -> {
            try {
                var loaded = com.fongmi.android.tv.api.loader.BaseLoader.get().getSpider(history.getSiteKey());
                loaded.homeContent(false);
            } catch (Exception failure) {
                throw new AssertionError("same-source helper initialization failed", failure);
            } finally { bootstrap.countDown(); }
        });
        assertTrue("configured helper bootstrap must finish", bootstrap.await(15, TimeUnit.SECONDS));
        assertTrue("current source must support isolated Python resolution", SiteApi.supportsPythonPreload(history.getSiteKey()));
        assertTrue("existing user setting must permit next preload", PreloadSetting.isNextEpisodePreload());
        boolean expectQueue = "true".equals(InstrumentationRegistry.getArguments().getString("esp14ProxyQueue"));
        boolean expectMpv = "true".equals(InstrumentationRegistry.getArguments().getString("esp14MpvProxy"));
        boolean verifyAutoDecode = "true".equals(InstrumentationRegistry.getArguments().getString("esp14AutoDecodeRecovery"));
        if (expectMpv) {
            assertTrue(expectQueue);
            PlayerSetting.putPlayer(PlayerSetting.MPV);
        }
        String marker = "esp14-local-proxy-live-" + UUID.randomUUID();
        var journal = new ProxyLiveJournal();
        com.github.catvod.crawler.SpiderDebug.log("exo-next-episode", marker);
        var page = new AtomicReference<com.fongmi.android.tv.ui.activity.VideoActivity>();
        var monitor = new android.app.Instrumentation.ActivityMonitor(
                com.fongmi.android.tv.ui.activity.VideoActivity.class.getName(), null, false);
        instrumentation.addMonitor(monitor);
        try {
            main(() -> com.fongmi.android.tv.ui.activity.VideoActivity.start(home, history.getSiteKey(),
                    history.getVodId(), history.getVodName(), history.getVodPic(),
                    InstrumentationRegistry.getArguments().getString("esp14Episode", history.getVodRemarks())));
            page.set((com.fongmi.android.tv.ui.activity.VideoActivity) monitor.waitForActivityWithTimeout(15_000));
        } finally { instrumentation.removeMonitor(monitor); }
        assertNotNull(page.get());
        var player = new AtomicReference<Player>();
        var lastState = new AtomicReference<String>();
        var currentProxy = new AtomicReference<String>();
        var predecessorRebuffers = new AtomicInteger();
        var advancing = new java.util.concurrent.atomic.AtomicBoolean();
        var requestedPlay = new java.util.concurrent.atomic.AtomicBoolean();
        var matchedSoftMpv = new java.util.concurrent.atomic.AtomicBoolean();
        var terminalEvidence = new java.util.ArrayDeque<String>();
        is.xyz.mpv.MPVLib.EventObserver terminalObserver = new is.xyz.mpv.MPVLib.EventObserver() {
            @Override public void eventPropertyNode(String property, String json) {
                if (!expectMpv || !"demuxer-cache-state".equals(property) || json == null || player.get() == null) return;
                try {
                    long position = (long) diagnosticField(player.get(), "cachedPositionMs");
                    long duration = (long) diagnosticField(player.get(), "cachedDurationMs");
                    if (duration <= 0 || duration - position > 2_000 || duration < position) return;
                    var node = new org.json.JSONObject(json);
                    String evidence = android.os.SystemClock.elapsedRealtime() + " pos=" + position + " dur=" + duration
                            + " eof=" + node.opt("eof") + " cached=" + node.opt("eof-cached")
                            + " underrun=" + node.opt("underrun") + " reader=" + node.opt("reader-pts")
                            + " end=" + node.opt("cache-end") + " forward=" + node.opt("cache-duration")
                            + " ranges=" + node.opt("seekable-ranges");
                    synchronized (terminalEvidence) {
                        if (terminalEvidence.size() == 24) terminalEvidence.removeFirst();
                        terminalEvidence.addLast(evidence);
                    }
                } catch (ReflectiveOperationException | org.json.JSONException ignored) { }
            }
            @Override public void eventProperty(String property) {}
            @Override public void eventProperty(String property, long value) {}
            @Override public void eventProperty(String property, boolean value) {}
            @Override public void eventProperty(String property, String value) {}
            @Override public void eventProperty(String property, double value) {}
            @Override public void event(int event) {}
        };
        var decoderFailedAt = new java.util.concurrent.atomic.AtomicLong(-1);
        var decoderMainAt = new java.util.concurrent.atomic.AtomicLong(-1);
        var softwareAt = new java.util.concurrent.atomic.AtomicLong(-1);
        var softwareSampleAt = new java.util.concurrent.atomic.AtomicLong(-1);
        var recoveryReadyAt = new java.util.concurrent.atomic.AtomicLong(-1);
        is.xyz.mpv.MPVLib.LogObserver decoderFailureObserver = (prefix, level, text) -> {
            if (verifyAutoDecode && "vd".equals(prefix) && level <= 20 && text != null
                    && text.startsWith("Failed to initialize a decoder for codec")
                    && decoderFailedAt.compareAndSet(-1, android.os.SystemClock.elapsedRealtime()))
                com.fongmi.android.tv.App.post(() -> decoderMainAt.compareAndSet(-1, android.os.SystemClock.elapsedRealtime()));
        };
        if (expectMpv) is.xyz.mpv.MPVLib.addObserver(terminalObserver);
        if (verifyAutoDecode) is.xyz.mpv.MPVLib.addLogObserver(decoderFailureObserver);
        try {
            if (verifyAutoDecode && "true".equals(InstrumentationRegistry.getArguments().getString("esp14FastInitRecovery"))) {
                var originalEngine = new AtomicReference<Object>();
                var originalSpec = new AtomicReference<Object>();
                var originalPlayer = new AtomicReference<Player>();
                var originalUri = new AtomicReference<String>();
                awaitPage(() -> {
                    journal.capture();
                    var owner = localProxyOwnerManager(page.get());
                    var active = owner == null ? null : owner.getPlayer();
                    if (active == null || active.getCurrentMediaItem() == null) return false;
                    player.set(active);
                    try {
                        if (originalEngine.get() == null) {
                            assertTrue("observe the real default hard mode before any recovery", owner.isHardDecode());
                            originalEngine.set(diagnosticField(owner, "engine"));
                            originalSpec.set(diagnosticField(owner, "spec"));
                            originalPlayer.set(active);
                            originalUri.set(active.getCurrentMediaItem().localConfiguration.uri.toString());
                        }
                        if (!active.getPlayWhenReady()) active.play();
                        return true;
                    } catch (ReflectiveOperationException error) { throw new AssertionError(error); }
                }, 60_000, "site resolution must first deliver the actual hard-mode media");
                awaitPage(() -> {
                    var owner = localProxyOwnerManager(page.get());
                    if (!owner.isHardDecode()) softwareSampleAt.compareAndSet(-1, android.os.SystemClock.elapsedRealtime());
                    journal.capture();
                    var active = owner.getPlayer();
                    player.set(active);
                    if (!owner.isHardDecode()) softwareAt.compareAndSet(-1, android.os.SystemClock.elapsedRealtime());
                    lastState.set("fastInit hard=" + owner.isHardDecode() + " frame=" + owner.hasRenderedVodFrame()
                            + " state=" + active.getPlaybackState());
                    boolean ready = !owner.isHardDecode() && owner.hasRenderedVodFrame() && active.isPlaying();
                    if (ready) recoveryReadyAt.compareAndSet(-1, android.os.SystemClock.elapsedRealtime());
                    return ready;
                }, 30_000, "explicit terminal decoder failure must recover without the telemetry confirmation delay");
                assertTrue("native decoder exhaustion must actually be observed", decoderFailedAt.get() >= 0);
                journal.capture();
                assertTrue("automatic software recovery event must be observed", journal.softwareRecoveryAt >= 0);
                long reactionMs = journal.softwareRecoveryAt - decoderFailedAt.get();
                assertTrue("terminal decoder failure must trigger within3seconds, not the prior10second polling wait: " + reactionMs,
                        reactionMs >= 0 && reactionMs <= 3_000);
                main(() -> {
                    var owner = localProxyOwnerManager(page.get());
                    try {
                        org.junit.Assert.assertSame(originalEngine.get(), diagnosticField(owner, "engine"));
                        org.junit.Assert.assertSame(originalSpec.get(), diagnosticField(owner, "spec"));
                    } catch (ReflectiveOperationException error) { throw new AssertionError(error); }
                    assertFalse(originalPlayer.get() == player.get());
                    assertEquals(originalUri.get(), player.get().getCurrentMediaItem().localConfiguration.uri.toString());
                });
                var from = new java.util.concurrent.atomic.AtomicLong(); main(() -> from.set(player.get().getCurrentPosition()));
                awaitPage(() -> player.get().isPlaying() && player.get().getCurrentPosition() >= from.get() + 3_000,
                        7_000, "recovered software playback must sustain frames");
                assertTrue(localProxyStatus(originalUri.get()).has(LocalProxyPreloadTask.taskIdFor(originalUri.get())));
                var status = new android.os.Bundle();
                status.putString("stream", "ESP14_FAST_INIT_RECOVERY sameEngine=true sameSpec=true sameHelper=true realFrame=true sustained=true reactionMs=" + reactionMs + "\n");
                instrumentation.sendStatus(2, status);
                if (!"true".equals(InstrumentationRegistry.getArguments().getString("esp14NaturalNext"))) return;
            }
            awaitPage(() -> {
                var view = (androidx.media3.ui.PlayerView) page.get().findViewById(com.fongmi.android.tv.R.id.exo);
                var playing = view.getPlayer();
                var nativeOwner = localProxyOwnerPlayer(page.get());
                lastState.set("startup viewState=" + (playing == null ? -1 : playing.getPlaybackState())
                        + " viewItem=" + (playing != null && playing.getCurrentMediaItem() != null)
                        + " ownerState=" + (nativeOwner == null ? -1 : nativeOwner.getPlaybackState())
                        + " ownerItem=" + (nativeOwner != null && nativeOwner.getCurrentMediaItem() != null)
                        + " samePlayer=" + (playing == nativeOwner));
                if (nativeOwner == null || nativeOwner.getCurrentMediaItem() == null) return false;
                if (expectMpv && !verifyAutoDecode && nativeOwner.getPlaybackState() == Player.STATE_READY
                        && matchedSoftMpv.compareAndSet(false, true)) {
                    localProxyOwnerManager(page.get()).toggleDecode();
                    requestedPlay.set(false);
                    return false;
                }
                player.set(nativeOwner);
                if (requestedPlay.compareAndSet(false, true)) nativeOwner.play();
                return nativeOwner.getPlaybackState() == Player.STATE_READY;
            }, 60_000, "same source must finish foreground resolution and reach READY");
            if (verifyAutoDecode && !"true".equals(InstrumentationRegistry.getArguments().getString("esp14FastInitRecovery"))) {
                var originalPlayer = player.get();
                var owner = localProxyOwnerManager(page.get());
                Object originalEngine = diagnosticField(owner, "engine");
                Object originalSpec = diagnosticField(owner, "spec");
                var originalUri = new AtomicReference<String>();
                main(() -> {
                    originalUri.set(originalPlayer.getCurrentMediaItem().localConfiguration.uri.toString());
                    assertTrue("test must reproduce hard mode, not switch manually", owner.isHardDecode());
                    assertFalse("the failing input must not already have a video frame", ((androidx.media3.mpvplayer.MpvPlayer) originalPlayer).hasSubmittedVideoFrame());
                    owner.setSpeed(1.25f); owner.setRepeatOne(true);
                    originalPlayer.seekTo(10_000); originalPlayer.play();
                });
                awaitTransitionRecorder(instrumentation, journal);
                awaitPage(() -> {
                    journal.capture();
                    var active = localProxyOwnerPlayer(page.get());
                    lastState.set("autoDecode hard=" + owner.isHardDecode() + " playerChanged=" + (active != originalPlayer)
                            + " state=" + (active == null ? -1 : active.getPlaybackState())
                            + " frame=" + owner.hasRenderedVodFrame());
                    if (active != null) player.set(active);
                    return !owner.isHardDecode() && active != originalPlayer && owner.hasRenderedVodFrame() && active.isPlaying();
                }, 30_000, "READY without video must automatically recover and submit a real software frame");
                org.junit.Assert.assertSame("recovery retains the engine owning protected proxy tasks", originalEngine, diagnosticField(owner, "engine"));
                org.junit.Assert.assertSame(originalSpec, diagnosticField(owner, "spec"));
                main(() -> {
                    assertEquals(originalUri.get(), player.get().getCurrentMediaItem().localConfiguration.uri.toString());
                    assertTrue("recovery must preserve the resumed position", player.get().getCurrentPosition() >= 10_000);
                    assertEquals(1.25f, owner.getSpeed(), 0.001f);
                    assertTrue(owner.isRepeatOne()); assertTrue(player.get().getPlayWhenReady());
                });
                var resumed = new java.util.concurrent.atomic.AtomicLong();
                main(() -> resumed.set(player.get().getCurrentPosition()));
                awaitPage(() -> player.get().isPlaying() && player.get().getCurrentPosition() >= resumed.get() + 3_000,
                        8_000, "the software successor must keep producing playback after recovery");
                assertTrue("same helper task must survive the renderer rebuild", localProxyStatus(originalUri.get()).has(LocalProxyPreloadTask.taskIdFor(originalUri.get())));
                var report = new android.os.Bundle();
                report.putString("stream", "ESP14_AUTO_DECODE_OK sameEngine=true sameSpec=true sameHelper=true preservedPosition=true speed=1.25 repeat=true realFrame=true\n");
                instrumentation.sendStatus(2, report);
                return;
            }
            main(() -> {
                assertTrue(expectMpv ? player.get() instanceof androidx.media3.mpvplayer.MpvPlayer : player.get() instanceof ExoPlayer);
                currentProxy.set(player.get().getCurrentMediaItem().localConfiguration.uri.toString());
                assertNotNull(LocalProxyPreloadPolicy.proxyOrigin(currentProxy.get()));
                player.get().seekTo(0);
                player.get().play();
            });
            awaitPage(() -> player.get().isPlaying() && player.get().getCurrentPosition() < 4_000,
                    8_000, "controlled same-source replay must start at the episode beginning");
            if (expectMpv && "true".equals(InstrumentationRegistry.getArguments().getString("esp14TailProbeOnly"))) {
                awaitPage(() -> {
                    lastState.set(localProxyLiveState(page.get(), player.get()));
                    return lastState.get().contains("proofEof=true");
                }, 20_000, "native EOF range must be observed");
                for (int i = 0; i < 10; i++) {
                    final int index = i;
                    main(() -> {
                        var status = new android.os.Bundle();
                        status.putString("stream", "ESP14_TAIL_PROBE " + index + " " + localProxyLiveState(page.get(), player.get()) + "\n");
                        instrumentation.sendStatus(2, status);
                    });
                    android.os.SystemClock.sleep(300);
                }
                return;
            }
            main(() -> player.get().addListener(new Player.Listener() {
                @Override public void onPlaybackStateChanged(int state) {
                    var item = player.get().getCurrentMediaItem();
                    if (!advancing.get() && state == Player.STATE_BUFFERING && item != null && item.localConfiguration != null
                            && currentProxy.get().equals(item.localConfiguration.uri.toString())) predecessorRebuffers.incrementAndGet();
                }
            }));
            awaitPage(() -> {
                journal.capture();
                lastState.set(localProxyLiveState(page.get(), player.get()));
                boolean ready = localProxyPrepared(page.get()) != null
                        && (!expectQueue || expectMpv ? !expectQueue
                        || ((androidx.media3.mpvplayer.MpvPlayer) player.get()).hasArmedProtectedVod()
                        : player.get().getMediaItemCount() == 2);
                if (!ready && "true".equals(InstrumentationRegistry.getArguments().getString("esp14StopOnProxyRefusal"))) {
                    String refusal = java.util.Arrays.stream(journal.text().split("\n"))
                            .filter(line -> line.contains("phase=proxy_preparation_declined"))
                            .findFirst().orElse(null);
                    if (refusal != null) throw new AssertionError("first actual proxy refusal: " + refusal);
                }
                return ready;
            }, 140_000, "current media must become independently playable and retain the next proxy result");
            var candidate = new AtomicReference<SiteApi.PreparedVodPlayer>();
            main(() -> candidate.set(localProxyPrepared(page.get())));
            var prepared = candidate.get();
            assertNotNull(prepared);
            if (expectQueue) main(() -> {
                if (expectMpv) assertTrue(((androidx.media3.mpvplayer.MpvPlayer) player.get()).hasArmedProtectedVod());
                else assertEquals("same player must prepare its successor before cutover", 2, player.get().getMediaItemCount());
                assertEquals(0, player.get().getCurrentMediaItemIndex());
            });
            assertTrue("actual next-episode bytes must be cached, not just a registered URL",
                    SiteApi.localProxyWarmedBytes(prepared) > 0
                            && SiteApi.localProxyWarmedBytes(prepared) <= 2 * 1024 * 1024);
            String currentTask = LocalProxyPreloadTask.taskIdFor(currentProxy.get());
            String nextTask = LocalProxyPreloadTask.taskIdFor(resultUrl(prepared));
            assertNotNull(currentTask);
            assertNotNull(nextTask);
            assertFalse("preloading must allocate an independent task", currentTask.equals(nextTask));
            var tasks = localProxyStatus(currentProxy.get());
            assertTrue("registration must retain the current task for seek/recovery", tasks.has(currentTask));
            assertTrue("the separately owned successor task must exist", tasks.has(nextTask));
            assertEquals("serial warming must not rebuffer the predecessor", 0, predecessorRebuffers.get());
            main(() -> {
                assertTrue("only the current helper may own this raw candidate", SiteApi.isPreparedLocalProxyOrigin(prepared,
                        player.get().getCurrentMediaItem().localConfiguration.uri.toString()));
                assertTrue("candidate preparation must not pause the predecessor", player.get().isPlaying());
            });
            boolean natural = "true".equals(InstrumentationRegistry.getArguments().getString("esp14NaturalNext"));
            if (!natural) {
                if (expectQueue && expectMpv) {
                    awaitPage(() -> {
                        journal.capture();
                        return ((androidx.media3.mpvplayer.MpvPlayer) player.get()).hasReadProtectedVodMedia();
                    }, 15_000, "MPV must read positive successor media bytes before the manual transition");
                }
                if (expectQueue && !expectMpv) {
                    var preloadBufferUs = new java.util.concurrent.atomic.AtomicLong(C.TIME_UNSET);
                    var nativeState = new java.util.concurrent.atomic.AtomicReference<>("not-sampled");
                    var samplePending = new java.util.concurrent.atomic.AtomicBoolean();
                    var observationBudget = new java.util.concurrent.atomic.AtomicLong();
                    main(() -> observationBudget.set(Math.min(20_000, Math.max(1_000, player.get().getDuration()
                            - player.get().getCurrentPosition() - 1_000))));
                    long observeMs = observationBudget.get();
                    try {
                        awaitPage(() -> {
                            journal.capture();
                            if (player.get().getCurrentMediaItemIndex() != 0)
                                throw new AssertionError("manual preload must be ready before automatic cutover");
                            sampleNativeSuccessorPreload((ExoPlayer) player.get(), preloadBufferUs, samplePending, nativeState);
                            return preloadBufferUs.get() == C.TIME_END_OF_SOURCE || preloadBufferUs.get() >= 2_000_000;
                        }, observeMs, "successor native preload period must actually contain two seconds of samples");
                    } catch (AssertionError failure) {
                        throw new AssertionError("native successor " + nativeState.get(), failure);
                    }
                    com.github.catvod.crawler.SpiderDebug.log("exo-next-episode",
                            "actor=queue phase=successor_prebuffer_verified bufferedUs=%d", preloadBufferUs.get());
                }
                awaitTransitionRecorder(instrumentation, journal);
                var advance = page.get().getClass().getDeclaredMethod("checkNext");
                advance.setAccessible(true);
                main(() -> {
                    advancing.set(true);
                    com.github.catvod.crawler.SpiderDebug.log("exo-next-episode", "actor=queue phase=manual_transition_requested");
                    try { advance.invoke(page.get()); }
                    catch (ReflectiveOperationException failure) { throw new AssertionError(failure); }
                });
            }
            if (natural && InstrumentationRegistry.getArguments().getString("esp14RecordingAck") != null) {
                awaitPage(() -> {
                    journal.capture();
                    return player.get().getCurrentMediaItemIndex() == 0
                            && player.get().getDuration() - player.get().getCurrentPosition() <= 12_000;
                }, 120_000, "natural transition recording must begin in the actual final runway");
                awaitTransitionRecorder(instrumentation, journal);
            }
            journal.capture();
            long commandsBeforeHandoff = journal.loadOrSeekCommands;
            var retainedPlayer = player.get();
            var retainedEngine = diagnosticField(localProxyOwnerManager(page.get()), "engine");
            Object retainedTransport = null;
            if (natural && expectMpv && expectQueue) {
                var slot = diagnosticField(retainedPlayer, "vodQueue");
                assertNotNull("natural successor retains an armed queue slot", slot);
                retainedTransport = diagnosticField(slot, "localProxyTransport");
            }
            awaitPage(() -> {
                journal.capture();
                var item = player.get().getCurrentMediaItem();
                return player.get().isPlaying() && player.get().getCurrentPosition() >= (expectQueue ? 3_000 : 1) && item != null
                        && item.localConfiguration != null
                        && (natural ? prepared.id().equals(localProxyHistoryEpisode(page.get()))
                        && !currentProxy.get().equals(item.localConfiguration.uri.toString())
                        : item.localConfiguration.uri.toString().equals(resultUrl(prepared)));
            }, natural ? 120_000 : 25_000, "ordinary next must play through its retained proxy result");
            journal.capture();
            journal.close();
            assertFalse("incremental evidence must not lose events before one-use checks", journal.incomplete);
            if (natural && expectMpv && expectQueue) {
                org.junit.Assert.assertSame("natural handoff keeps the recovered player", retainedPlayer, localProxyOwnerPlayer(page.get()));
                org.junit.Assert.assertSame("natural handoff keeps the engine", retainedEngine,
                        diagnosticField(localProxyOwnerManager(page.get()), "engine"));
                var ownership = diagnosticField(retainedEngine, "vodOwnership");
                var active = diagnosticField(ownership, "active");
                assertNotNull("native handoff adopts the typed lease", active);
                org.junit.Assert.assertSame("native handoff retains its prepared transport", retainedTransport, diagnosticField(active, "lease"));
                assertEquals("native handoff must not issue extra Java loadfile or seek commands", commandsBeforeHandoff, journal.loadOrSeekCommands);
                if (verifyAutoDecode) assertTrue("next item restores requested HARD before its native load", localProxyOwnerManager(page.get()).isHardDecode());
                var continuity = new android.os.Bundle();
                continuity.putString("stream", "ESP14_RECOVERED_NATIVE_NEXT sameEngine=true samePlayer=true sameTransport=true extraLoadSeek=0 requestedHard="
                        + localProxyOwnerManager(page.get()).isHardDecode() + "\n");
                instrumentation.sendStatus(2, continuity);
            }
            String events = journal.text();
            assertTrue(events.contains("phase=proxy_serial_resolving"));
            if (expectQueue) {
                assertTrue("successor must enter the native playlist before EOF", events.contains("actor=queue phase=queued"));
                assertTrue("native or explicit queue transition must replace ordinary startup",
                        events.contains("actor=queue phase=native_transition") || events.contains("actor=queue phase=explicit_next_accepted"));
                assertFalse("accepted queue must not use the cold raw-result path", events.contains("phase=fallback_reuse_result"));
                main(() -> org.junit.Assert.assertSame("queue handoff must retain the same underlying player", player.get(), localProxyOwnerPlayer(page.get())));
            } else assertTrue(events.contains("phase=fallback_reuse_result"));
            long resolves = java.util.Arrays.stream(events.split("\n")).filter(line -> line.contains("actor=resolver")
                    && line.contains("phase=finished") && line.contains("outcome=resolved")).count();
            if (natural) assertTrue("natural next permits at most the early resolve and one fresh late result", resolves >= 1 && resolves <= 2);
            else if (expectMpv) assertTrue("MPV manual next must not exceed the early+fresh resolver budget", resolves >= 1 && resolves <= 2);
            else assertEquals("manual next must not resolve another candidate", 1, resolves);
            assertEquals("neither early warming nor refresh may rebuffer the predecessor", 0, predecessorRebuffers.get());
        } catch (AssertionError failure) {
            throw new AssertionError("live proxy state: " + lastState.get(), failure);
        } finally {
            if (verifyAutoDecode && decoderFailedAt.get() >= 0) {
                var timing = new android.os.Bundle();
                timing.putString("stream", "ESP14_RECOVERY_TIMING nativeAt=" + decoderFailedAt.get()
                        + " mainAt=" + decoderMainAt.get() + " sampleAt=" + softwareSampleAt.get()
                        + " softwareAt=" + softwareAt.get() + " readyAt=" + recoveryReadyAt.get() + "\n");
                instrumentation.sendStatus(2, timing);
            }
            var status = new android.os.Bundle();
            journal.capture();
            String[] decisions = java.util.Arrays.stream(journal.text().split("\n"))
                    .filter(line -> line.contains("actor=prepare") || line.contains("actor=resolver") || line.contains("actor=queue"))
                    .toArray(String[]::new);
            status.putString("stream", "ESP14_PROXY_LIVE " + lastState.get() + "\n"
                    + String.join("\n", java.util.Arrays.copyOfRange(decisions, Math.max(0, decisions.length - 32), decisions.length))
                    + "\n");
            instrumentation.sendStatus(2, status);
            journal.close();
            if (verifyAutoDecode) is.xyz.mpv.MPVLib.removeLogObserver(decoderFailureObserver);
            if (expectMpv) {
                is.xyz.mpv.MPVLib.removeObserver(terminalObserver);
                var terminal = new android.os.Bundle();
                synchronized (terminalEvidence) { terminal.putString("stream", "ESP14_NATIVE_TERMINAL\n" + String.join("\n", terminalEvidence) + "\n"); }
                instrumentation.sendStatus(2, terminal);
            }
            main(() -> { if (player.get() != null) player.get().pause(); });
        }
    }

    private static void awaitTransitionRecorder(android.app.Instrumentation instrumentation, ProxyLiveJournal journal) {
        String ackPath = InstrumentationRegistry.getArguments().getString("esp14RecordingAck");
        if (ackPath == null) return;
        assertTrue("recording synchronization path must be test-owned",
                ackPath.matches("/sdcard/esp14-queue-record-[a-z0-9-]+\\.ack"));
        var ready = new android.os.Bundle();
        ready.putString("stream", "ESP14_QUEUE_RECORD_READY\n");
        instrumentation.sendStatus(2, ready);
        awaitPage(() -> { journal.capture(); return new File(ackPath).isFile(); }, 5_000,
                "host must start the transition recording before advancing");
    }

    private static final class ProxyLiveJournal implements AutoCloseable {
        private final java.util.Set<String> events = new java.util.LinkedHashSet<>();
        private final String run;
        private final long generation;
        private long sequence;
        private volatile boolean incomplete;
        private volatile long softwareRecoveryAt = -1;
        private volatile long loadOrSeekCommands;
        private final java.util.concurrent.ScheduledExecutorService collector = java.util.concurrent.Executors.newSingleThreadScheduledExecutor(r -> {
            Thread thread = new Thread(r, "esp14-log-evidence");
            thread.setDaemon(true);
            return thread;
        });

        private ProxyLiveJournal() {
            var snapshot = com.github.catvod.crawler.DebugLogStore.incremental(-1, "", -1);
            assertNotNull("live replay requires the enabled diagnostic journal", snapshot);
            run = snapshot.runId();
            generation = snapshot.generation();
            sequence = snapshot.newestSeq();
            collector.scheduleWithFixedDelay(this::capture, 0, 30, TimeUnit.MILLISECONDS);
        }

        private synchronized void capture() {
            var snapshot = com.github.catvod.crawler.DebugLogStore.incremental(sequence, run, generation);
            if (snapshot == null) { incomplete = true; return; }
            incomplete |= snapshot.reset() || snapshot.gap();
            sequence = snapshot.newestSeq();
            for (String line : snapshot.lines()) {
                if (softwareRecoveryAt < 0 && (line.contains("switch-decode:")
                        && line.contains("auto software mode: reason=terminal-video-decoder-init")
                        || line.contains("mpv-video-recovery:") && line.contains("action=software-once")))
                    softwareRecoveryAt = android.os.SystemClock.elapsedRealtime();
                if (line.contains("\"event\":\"mpv.command.result\"")) {
                    try {
                        var event = new org.json.JSONObject(line.substring(line.indexOf('{'), line.lastIndexOf('}') + 1));
                        String operation = event.getJSONObject("observed").getJSONObject("operation").getString("value");
                        if ("loadfile".equals(operation) || "seek".equals(operation)) loadOrSeekCommands++;
                    } catch (org.json.JSONException error) { incomplete = true; }
                }
                if (!line.contains("exo-next-episode:") || !line.contains("actor=")) continue;
                if (events.size() >= 128 || line.length() > 1024) { incomplete = true; continue; }
                events.add(line);
            }
        }

        private synchronized String text() { return String.join("\n", events); }

        @Override public void close() { collector.shutdownNow(); capture(); }
    }

    private static void sampleNativeSuccessorPreload(ExoPlayer player,
            java.util.concurrent.atomic.AtomicLong bufferedUs, java.util.concurrent.atomic.AtomicBoolean pending) {
        sampleNativeSuccessorPreload(player, bufferedUs, pending, null);
    }

    private static void sampleNativeSuccessorPreload(ExoPlayer player,
            java.util.concurrent.atomic.AtomicLong bufferedUs, java.util.concurrent.atomic.AtomicBoolean pending,
            java.util.concurrent.atomic.AtomicReference<String> diagnostic) {
        if (player.getMediaItemCount() != 2 || player.getCurrentMediaItemIndex() != 0
                || !pending.compareAndSet(false, true)) return;
        var timeline = player.getCurrentTimeline();
        var window = timeline.getWindow(1, new androidx.media3.common.Timeline.Window());
        Object expectedUid = timeline.getUidOfPeriod(window.firstPeriodIndex);
        try {
            Object internal = diagnosticField(player, "internalPlayer");
            player.createMessage((type, payload) -> {
                try {
                    Object queue = diagnosticField(internal, "queue");
                    var holders = new java.util.ArrayList<Object>((java.util.List<?>) diagnosticField(queue, "preloadPriorityList"));
                    var loading = queue.getClass().getDeclaredMethod("getLoadingPeriod");
                    loading.setAccessible(true);
                    Object connected = loading.invoke(queue);
                    if (connected != null) holders.add(connected);
                    for (Object holder : holders) {
                        if (!Boolean.TRUE.equals(diagnosticField(holder, "prepared"))) continue;
                        var id = (MediaSource.MediaPeriodId) diagnosticField(diagnosticField(holder, "info"), "id");
                        if (!expectedUid.equals(id.periodUid)) continue;
                        var period = (androidx.media3.exoplayer.source.MediaPeriod) diagnosticField(holder, "mediaPeriod");
                        bufferedUs.set(period.getBufferedPositionUs());
                        if (diagnostic != null) {
                            var tracks = new java.util.ArrayList<String>();
                            String loaderState = "unknown";
                            Object concrete = period;
                            while (!concrete.getClass().getSimpleName().equals("ProgressiveMediaPeriod")) {
                                try { concrete = diagnosticField(concrete, "mediaPeriod"); }
                                catch (NoSuchFieldException absent) { break; }
                            }
                            if (concrete.getClass().getSimpleName().equals("ProgressiveMediaPeriod")) {
                                var condition = (androidx.media3.common.util.ConditionVariable) diagnosticField(concrete, "loadCondition");
                                var loader = (androidx.media3.exoplayer.upstream.Loader) diagnosticField(concrete, "loader");
                                loaderState = "conditionOpen=" + condition.isOpen() + " loaderLoading=" + loader.isLoading()
                                        + " fatal=" + loader.hasFatalError() + " finished=" + diagnosticField(concrete, "loadingFinished");
                                var samples = (androidx.media3.exoplayer.source.SampleQueue[]) diagnosticField(concrete, "sampleQueues");
                                for (var sample : samples) {
                                    var format = sample.getUpstreamFormat();
                                    tracks.add((format == null ? "unknown" : format.sampleMimeType) + ":"
                                            + sample.getLargestQueuedTimestampUs() + ":" + sample.getWriteIndex());
                                }
                            }
                            diagnostic.set("bufferedUs=" + bufferedUs.get() + " nextLoadUs=" + period.getNextLoadPositionUs()
                                    + " loading=" + period.isLoading() + " " + loaderState + " tracks=" + tracks);
                        }
                        break;
                    }
                } catch (ReflectiveOperationException failure) { throw new AssertionError("pinned native preload snapshot unavailable", failure); }
                finally { pending.set(false); }
            }).send();
        } catch (ReflectiveOperationException failure) {
            pending.set(false); throw new AssertionError("pinned player preload snapshot unavailable", failure);
        }
    }

    private static Object diagnosticField(Object owner, String name) throws ReflectiveOperationException {
        for (Class<?> type = owner.getClass(); type != null; type = type.getSuperclass()) {
            try {
                var field = type.getDeclaredField(name); field.setAccessible(true); return field.get(owner);
            } catch (NoSuchFieldException absent) { }
        }
        throw new NoSuchFieldException(name);
    }

    private static String localProxyHistoryEpisode(com.fongmi.android.tv.ui.activity.VideoActivity page) {
        try {
            var field = page.getClass().getDeclaredField("mHistory");
            field.setAccessible(true);
            var history = (com.fongmi.android.tv.bean.History) field.get(page);
            return history == null ? "" : history.getEpisodeUrl();
        } catch (ReflectiveOperationException failure) { throw new AssertionError(failure); }
    }

    private static Player localProxyOwnerPlayer(com.fongmi.android.tv.ui.activity.VideoActivity page) {
        var owner = localProxyOwnerManager(page);
        return owner == null ? null : owner.getPlayer();
    }

    private static com.fongmi.android.tv.player.PlayerManager localProxyOwnerManager(com.fongmi.android.tv.ui.activity.VideoActivity page) {
        try {
            var service = com.fongmi.android.tv.ui.activity.PlaybackActivity.class.getDeclaredMethod("service");
            service.setAccessible(true);
            if (service.invoke(page) == null) return null;
            var method = com.fongmi.android.tv.ui.activity.PlaybackActivity.class.getDeclaredMethod("player");
            method.setAccessible(true);
            var owner = (com.fongmi.android.tv.player.PlayerManager) method.invoke(page);
            return owner;
        } catch (ReflectiveOperationException failure) { throw new AssertionError(failure); }
    }

    private static org.json.JSONObject localProxyStatus(String currentProxyUri) throws Exception {
        var source = okhttp3.HttpUrl.get(currentProxyUri);
        var client = new okhttp3.OkHttpClient.Builder().proxy(java.net.Proxy.NO_PROXY)
                .followRedirects(false).callTimeout(3, TimeUnit.SECONDS).build();
        var request = new okhttp3.Request.Builder().url(source.newBuilder().encodedPath("/status").query(null).build()).build();
        try (var response = client.newCall(request).execute()) {
            assertEquals(200, response.code());
            var body = response.peekBody(65_537);
            assertTrue("proxy status is bounded", body.contentLength() <= 65_536);
            return new org.json.JSONObject(body.string());
        }
    }

    private static String resultUrl(SiteApi.PreparedVodPlayer prepared) {
        return com.fongmi.android.tv.bean.Result.fromJson(prepared.raw()).getRealUrl();
    }

    private static SiteApi.PreparedVodPlayer localProxyPrepared(com.fongmi.android.tv.ui.activity.VideoActivity page) {
        try {
            var field = page.getClass().getDeclaredField("mNextEpisodePreload"); field.setAccessible(true);
            var preload = (NextEpisodePreload) field.get(page);
            var targetMethod = page.getClass().getDeclaredMethod("nextEpisodePreloadTarget"); targetMethod.setAccessible(true);
            var target = (NextEpisodePreload.Target) targetMethod.invoke(page);
            if (target == null) return null;
            var resolvedField = NextEpisodePreload.class.getDeclaredField("resolved"); resolvedField.setAccessible(true);
            var resolved = (com.fongmi.android.tv.playback.vod.NextEpisodeResolution<?>) resolvedField.get(preload);
            var entry = resolved.peek(new com.fongmi.android.tv.playback.vod.NextEpisodeResolution.Key(target.content(),
                    target.site(), target.line(), target.flag(), target.next()), android.os.SystemClock.elapsedRealtime());
            if (entry == null) return null;
            var payload = entry.getClass().getDeclaredMethod("payload"); payload.setAccessible(true);
            return (SiteApi.PreparedVodPlayer) payload.invoke(entry);
        } catch (ReflectiveOperationException failure) { throw new AssertionError(failure); }
    }

    private static String mpvCacheNodeSummary(androidx.media3.mpvplayer.MpvPlayer player) {
        try {
            Object snapshot = diagnosticField(player, "propertySnapshot");
            var getter = snapshot.getClass().getDeclaredMethod("string", String.class); getter.setAccessible(true);
            String json = (String) getter.invoke(snapshot, "demuxer-cache-state");
            if (json == null) return "none";
            var node = new org.json.JSONObject(json);
            return "reader=" + node.opt("reader-pts") + ",duration=" + node.opt("cache-duration")
                    + ",end=" + node.opt("cache-end") + ",eof=" + node.opt("eof-cached")
                    + ",ranges=" + node.opt("seekable-ranges");
        } catch (ReflectiveOperationException | org.json.JSONException failure) { throw new AssertionError(failure); }
    }

    private static String localProxyLiveState(com.fongmi.android.tv.ui.activity.VideoActivity page, Player player) {
        if (player instanceof androidx.media3.mpvplayer.MpvPlayer mpv) {
            try {
                Object proof = diagnosticField(mpv, "localProxyTailProof");
                return "mpv positionMs=" + mpv.getCurrentPosition() + " durationMs=" + mpv.getDuration()
                        + " playing=" + mpv.isPlaying() + " submitted=" + mpv.hasSubmittedVideoFrame()
                        + " nativeSeeking=" + diagnosticField(mpv, "cachedNativeSeeking")
                        + " proofGeneration=" + diagnosticField(proof, "generation")
                        + " proofObservedAt=" + diagnosticField(proof, "observedAt")
                        + " proofEof=" + diagnosticField(proof, "eof")
                        + " proofRanges=" + diagnosticField(proof, "ranges")
                        + " proofCurrent=" + mpv.hasLocalProxyTailCoverage(player.getCurrentMediaItem().localConfiguration.uri.toString())
                        + " nativePositionMs=" + diagnosticField(mpv, "cachedPositionMs")
                        + " nativeReaderMs=" + diagnosticField(mpv, "cachedCacheReaderPositionMs")
                        + " rawNode=" + mpvCacheNodeSummary(mpv);
            } catch (ReflectiveOperationException failure) { throw new AssertionError(failure); }
        }
        var bytes = PlaybackBytePositionDataSource.snapshot();
        var item = player.getCurrentMediaItem();
        var uri = item == null || item.localConfiguration == null ? null : item.localConfiguration.uri.toString();
        var key = item == null || item.localConfiguration == null ? "" : item.localConfiguration.customCacheKey == null
                ? uri : item.localConfiguration.customCacheKey;
        var cache = MediaSourceFactory.getCache();
        long total = key == null ? -1 : androidx.media3.datasource.cache.ContentMetadata.getContentLength(cache.getContentMetadata(key));
        long remaining = key == null || total <= 0 ? -1
                : cache.getCachedLength(key, Math.max(0, bytes.positionBytes()), Math.max(0, total - Math.max(0, bytes.positionBytes())));
        return "positionMs=" + player.getCurrentPosition() + " durationMs=" + player.getDuration()
                + " bufferedMs=" + player.getBufferedPosition() + " playing=" + player.isPlaying()
                + " bytePrefix=" + bytes.positionBytes() + " totalBytes=" + total
                + " suffixCachedLength=" + remaining + " byteContinuous=" + bytes.byteSlopeEligible();
    }

    private enum DiagnosticCase { NONE, SEEK, QUEUE, TAIL, SINGLE_VARIANT, TYPE_FOUR, QUEUE_LIFETIME, TAIL_START, EXTENSIONLESS, PROGRESSIVE_TS, OPAQUE_MULTI_HLS, MPV_TYPE_FOUR, SUBTITLE_HANDOFF, RECOVERY_HANDOFF, EXPLICIT_NEXT, MPV_EXPLICIT_NEXT, SIDECARS, EXPLICIT_SIDECARS, MPV_SIDECARS, MPV_EXPLICIT_SIDECARS, PERF_MANUAL_ENABLED, PERF_MANUAL_DISABLED, PERF_NATURAL }

    @Test public void realPythonPageRequeuesAfterSameEpisodeSeekWithoutResolvingAgain() throws Exception {
        checkRealVodPage(true, false, true, false, com.fongmi.android.tv.setting.PlayerSetting.EXO, true);
    }

    private void checkRealVodPage(boolean automatic, boolean background, boolean python, boolean rejected, int kernel) throws Exception {
        checkRealVodPage(automatic, background, python, rejected, kernel, false);
    }

    private void checkRealVodPage(boolean automatic, boolean background, boolean python, boolean rejected, int kernel,
                                  boolean seekAfterReady) throws Exception {
        checkRealVodPage(automatic, background, python, rejected, kernel, seekAfterReady, false);
    }

    private void checkRealVodPage(boolean automatic, boolean background, boolean python, boolean rejected, int kernel,
                                  boolean seekAfterReady, boolean encryptedHls) throws Exception {
        checkRealVodPage(automatic, background, python, rejected, kernel, seekAfterReady, encryptedHls, false);
    }

    private void checkRealVodPage(boolean automatic, boolean background, boolean python, boolean rejected, int kernel,
                                  boolean seekAfterReady, boolean encryptedHls, boolean terminal) throws Exception {
        checkRealVodPage(automatic, background, python, rejected, kernel, seekAfterReady, encryptedHls, terminal, DiagnosticCase.NONE);
    }

    private void checkRealVodPage(boolean automatic, boolean background, boolean python, boolean rejected, int kernel,
                                  boolean seekAfterReady, boolean encryptedHls, boolean terminal, DiagnosticCase diagnostic) throws Exception {
        boolean previousLogging = com.github.catvod.crawler.DebugLogStore.isEnabled();
        String commandMarker = "vod-actor-fixture-" + UUID.randomUUID();
        String handoffMarker = diagnostic == DiagnosticCase.RECOVERY_HANDOFF ? "recovered-" + UUID.randomUUID() : commandMarker;
        boolean mpv = kernel == com.fongmi.android.tv.setting.PlayerSetting.MPV;
        boolean performance = diagnostic == DiagnosticCase.PERF_MANUAL_ENABLED
                || diagnostic == DiagnosticCase.PERF_MANUAL_DISABLED || diagnostic == DiagnosticCase.PERF_NATURAL;
        boolean sidecars = diagnostic == DiagnosticCase.SIDECARS || diagnostic == DiagnosticCase.EXPLICIT_SIDECARS
                || diagnostic == DiagnosticCase.MPV_SIDECARS || diagnostic == DiagnosticCase.MPV_EXPLICIT_SIDECARS;
        boolean explicitNext = diagnostic == DiagnosticCase.EXPLICIT_NEXT || diagnostic == DiagnosticCase.MPV_EXPLICIT_NEXT
                || diagnostic == DiagnosticCase.EXPLICIT_SIDECARS || diagnostic == DiagnosticCase.MPV_EXPLICIT_SIDECARS;
        var instrumentation = InstrumentationRegistry.getInstrumentation();
        var network = context().getSystemService(android.net.ConnectivityManager.class);
        var active = network.getActiveNetwork();
        var properties = network.getLinkProperties(active);
        String host = properties.getLinkAddresses().stream().map(android.net.LinkAddress::getAddress)
                .filter(java.net.Inet4Address.class::isInstance).findFirst().orElseThrow().getHostAddress();
        var config = com.fongmi.android.tv.api.config.VodConfig.get();
        var sites = config.getClass().getDeclaredField("sites");
        sites.setAccessible(true);
        Object previousSites = sites.get(config);
        var page = new AtomicReference<com.fongmi.android.tv.ui.activity.VideoActivity>();
        boolean previous = com.fongmi.android.tv.setting.PreloadSetting.isNextEpisodePreload();
        boolean disk = com.fongmi.android.tv.setting.PreloadSetting.isPreload(kernel);
        int playerType = com.fongmi.android.tv.setting.PlayerSetting.getPlayer();
        int previousBackground = com.fongmi.android.tv.setting.PlayerSetting.getBackground();
        boolean previousAutoPlay = com.fongmi.android.tv.setting.PlayerSetting.isAutoPlay();
        boolean previousAutoChange = PlayerSetting.isAutoChange();
        boolean previousDanmakuLoad = DanmakuSetting.isLoad();
        boolean previousDanmakuAuto = DanmakuSetting.isAuto();
        try (var server = new Fixture(host, makeMp4(context()))) {
            server.currentMp4 = makeMp4(context(), performance ? 53 : terminal ? 7
                    : diagnostic == DiagnosticCase.TAIL ? 17 : diagnostic == DiagnosticCase.TAIL_START ? 9
                    : explicitNext || sidecars || diagnostic == DiagnosticCase.QUEUE_LIFETIME ? 12 : 24);
            if (performance) server.resolveDelayMs = 13_000;
            if (diagnostic == DiagnosticCase.SUBTITLE_HANDOFF || diagnostic == DiagnosticCase.RECOVERY_HANDOFF) {
                try (var input = context().getAssets().open("exo-ass/sample-embedded.mkv")) {
                    var bytes = new java.io.ByteArrayOutputStream();
                    byte[] buffer = new byte[8192];
                    int count;
                    while ((count = input.read(buffer)) != -1) bytes.write(buffer, 0, count);
                    server.mp4 = server.currentMp4 = bytes.toByteArray();
                }
            }
            if (diagnostic == DiagnosticCase.TAIL) server.tailResolveGate = new java.util.concurrent.CountDownLatch(1);
            server.etag = "\"page-fixture\"";
            server.start();
            String siteKey = "esp14-fixture-" + UUID.randomUUID();
            String id = "controlled-show-" + UUID.randomUUID();
            var site = new com.fongmi.android.tv.bean.Site();
            site.setKey(siteKey);
            site.setName("E-SP14 fixture");
            boolean transportStream = diagnostic == DiagnosticCase.PROGRESSIVE_TS;
            boolean opaqueHls = diagnostic == DiagnosticCase.OPAQUE_MULTI_HLS;
            boolean sniffedProgressive = diagnostic == DiagnosticCase.EXTENSIONLESS || transportStream;
            boolean typeFour = diagnostic == DiagnosticCase.TYPE_FOUR || diagnostic == DiagnosticCase.MPV_TYPE_FOUR
                    || diagnostic == DiagnosticCase.QUEUE_LIFETIME || diagnostic == DiagnosticCase.MPV_EXPLICIT_NEXT
                    || sidecars || sniffedProgressive || opaqueHls;
            server.sidecars = sidecars;
            server.extensionless = sniffedProgressive;
            if (sniffedProgressive) server.publicNext = server.url((transportStream ? "download-next.mpd" : "download-next") + "?sign=a|b");
            if (transportStream) {
                try (var source = new java.io.DataInputStream(instrumentation.getContext().getAssets().open("vod-queue/sample_h264.ts"))) {
                    server.nextTransportStream = new byte[48_880];
                    source.readFully(server.nextTransportStream);
                }
            }
            site.setType(typeFour ? 4 : python ? 3 : 1);
            site.setApi(server.url(typeFour ? "player-api" : python ? "fixture.py" : "catalog"));
            server.typeFourFixture = typeFour;
            if (python && !typeFour) server.pythonFixture = true;
            server.rejectFirstPythonResult = rejected;
            if (mpv) server.publicNext = "https://storage.googleapis.com/exoplayer-test-media-0/BigBuckBunny_320x180.mp4";
            else if (sidecars) server.publicNext = server.url("episode.mp4");
            if (encryptedHls) {
                try (var source = instrumentation.getContext().getAssets().open("vod-queue/sample_h264.ts")) {
                    var cipher = javax.crypto.Cipher.getInstance("AES/CBC/PKCS5Padding");
                    cipher.init(javax.crypto.Cipher.ENCRYPT_MODE, new javax.crypto.spec.SecretKeySpec(Fixture.AES_KEY, "AES"),
                            new javax.crypto.spec.IvParameterSpec(new byte[16]));
                    byte[] fixture = new byte[48_880];
                    new java.io.DataInputStream(source).readFully(fixture);
                    assertEquals("fixture length must match the pinned TS sample", -1, source.read());
                    server.encryptedSegment = cipher.doFinal(fixture);
                }
                server.publicNext = server.url(opaqueHls ? "download-list?sign=a|b"
                        : diagnostic == DiagnosticCase.SINGLE_VARIANT || typeFour ? "single-variant.m3u8" : "encrypted.m3u8");
            }
            server.catalog = new org.json.JSONObject().put("list", new org.json.JSONArray().put(new org.json.JSONObject()
                    .put("vod_id", id).put("vod_name", "Controlled next episode").put("vod_play_from", "direct")
                    .put("vod_play_url", typeFour ? "Episode 1$opaque-current#Episode 2$opaque-next"
                            : "Episode 1$" + server.currentPlaybackUrl() + (terminal ? "" : "#Episode 2$" + server.url("episode.mp4"))))).toString();
            sites.set(config, new java.util.ArrayList<>(java.util.List.of(site)));
            main(() -> {
                com.fongmi.android.tv.setting.PlayerSetting.putPlayer(kernel);
                if (python && !background) com.fongmi.android.tv.setting.PlayerSetting.putAutoPlay(false);
                com.fongmi.android.tv.setting.PlayerSetting.putBackground(1);
                com.fongmi.android.tv.setting.KernelPerformanceSetting.putPreload(kernel, mpv);
                com.fongmi.android.tv.setting.PreloadSetting.putNextEpisodePreload(diagnostic != DiagnosticCase.PERF_MANUAL_DISABLED);
                if (sidecars) { DanmakuSetting.putLoad(true); DanmakuSetting.putAuto(false); }
            });
            var intent = new android.content.Intent(context(), com.fongmi.android.tv.ui.activity.VideoActivity.class)
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("key", siteKey)
                    .putExtra("id", id).putExtra("name", "Controlled next episode").putExtra("mark", "Episode 1");
            if (diagnostic == DiagnosticCase.SUBTITLE_HANDOFF || diagnostic == DiagnosticCase.RECOVERY_HANDOFF) {
                var monitor = instrumentation.addMonitor(com.fongmi.android.tv.ui.activity.VideoActivity.class.getName(), null, false);
                try {
                    main(() -> context().startActivity(intent));
                    page.set((com.fongmi.android.tv.ui.activity.VideoActivity) monitor.waitForActivityWithTimeout(12_000));
                    assertNotNull("actual VideoActivity must be created without waiting for continuous playback to become idle", page.get());
                } finally { instrumentation.removeMonitor(monitor); }
            } else page.set((com.fongmi.android.tv.ui.activity.VideoActivity) instrumentation.startActivitySync(intent));
            try {
                if (python && !background) {
                    awaitPage(() -> {
                        var view = (androidx.media3.ui.PlayerView) page.get().findViewById(com.fongmi.android.tv.R.id.exo);
                        var player = view.getPlayer();
                        var item = player == null ? null : player.getCurrentMediaItem();
                        return item != null && item.localConfiguration != null
                                && server.currentPlaybackUrl().equals(item.localConfiguration.uri.toString());
                    }, 20_000, "fixture must bind the predecessor before starting playback");
                    main(() -> {
                        var fixture = ((androidx.media3.ui.PlayerView) page.get().findViewById(com.fongmi.android.tv.R.id.exo)).getPlayer();
                        if (mpv) {
                            is.xyz.mpv.MPVLib.setPropertyString("options/cache-secs", "60");
                            is.xyz.mpv.MPVLib.setPropertyString("options/demuxer-readahead-secs", "60");
                        }
                        fixture.setPlaybackSpeed(mpv && explicitNext ? 0.5f : 1f);
                        fixture.seekTo(0);
                        com.fongmi.android.tv.setting.PlayerSetting.putAutoPlay(true);
                        fixture.play();
                    });
                }
                awaitPage(() -> isPlayingPageUri(page.get(), server.currentPlaybackUrl()), 28_000, "real episode 1 playing");
            } catch (AssertionError failure) {
                main(() -> {
                    var view = (androidx.media3.ui.PlayerView) page.get().findViewById(com.fongmi.android.tv.R.id.exo);
                    var player = view == null ? null : view.getPlayer();
                    var item = player == null ? null : player.getCurrentMediaItem();
                    System.out.println("ESP14_PAGE_FAIL currentRequests=" + server.currentRequests.get()
                            + " nextStarts=" + server.startRequests.get() + " actualPath="
                            + (item == null || item.localConfiguration == null ? "none" : item.localConfiguration.uri.getPath())
                            + " position=" + (player == null ? -1 : player.getCurrentPosition())
                            + " duration=" + (player == null ? -1 : player.getDuration())
                            + " playing=" + (player != null && player.isPlaying()));
                });
                throw failure;
            }
            if (python && !background) {
                main(() -> {
                    var view = (androidx.media3.ui.PlayerView) page.get().findViewById(com.fongmi.android.tv.R.id.exo);
                    var fixturePlayer = view.getPlayer();
                    assertEquals("test must use the requested engine", mpv, fixturePlayer instanceof androidx.media3.mpvplayer.MpvPlayer);
                    System.out.println("P12_QTEST initialPos=" + fixturePlayer.getCurrentPosition()
                            + " dur=" + fixturePlayer.getDuration() + " rate=" + fixturePlayer.getPlaybackParameters().speed
                            + " buffer=" + fixturePlayer.getTotalBufferedDuration());
                    if (!explicitNext && !performance && !sidecars) {
                        fixturePlayer.setPlaybackSpeed(1f);
                        fixturePlayer.seekTo(0);
                    }
                });
                awaitPage(() -> {
                    var view = (androidx.media3.ui.PlayerView) page.get().findViewById(com.fongmi.android.tv.R.id.exo);
                    return isPlayingPageUri(page.get(), server.currentPlaybackUrl()) && view.getPlayer().getCurrentPosition() < 4_000;
                }, 7_000, "queue fixture must restart the predecessor from the beginning");
            }
            if (background) {
                var playing = new AtomicReference<Player>();
                main(() -> {
                    var view = (androidx.media3.ui.PlayerView) page.get().findViewById(com.fongmi.android.tv.R.id.exo);
                    playing.set(view.getPlayer());
                    assertTrue("fixture moves the actual task to background", page.get().moveTaskToBack(true));
                });
                awaitPage(() -> playing.get().isPlaying() && playing.get().getCurrentPosition() >= 17_000,
                        24_000, "the first episode must continue playing in background");
                assertEquals("background playback must not resolve or fetch its neighbor", 0, server.startRequests.get());
                return;
            }
            String content = siteKey + com.fongmi.android.tv.db.AppDatabase.SYMBOL + id
                    + com.fongmi.android.tv.db.AppDatabase.SYMBOL + com.fongmi.android.tv.api.config.VodConfig.getCid();
            String identity = NextEpisodeCache.identity(content, server.url("episode.mp4"), "");
            if (performance) {
                checkAdaptivePerformance(page.get(), server, diagnostic != DiagnosticCase.PERF_MANUAL_DISABLED, automatic);
                return;
            }
            if (terminal) {
                main(() -> {
                    try {
                        for (String method : new String[]{"enterFullscreen", "hideControl"}) {
                            var action = page.get().getClass().getDeclaredMethod(method);
                            action.setAccessible(true);
                            action.invoke(page.get());
                        }
                    } catch (ReflectiveOperationException e) { throw new AssertionError("Enter full screen and hide controls", e); }
                });
                awaitPage(() -> {
                    var ac = page.get();
                    var view = (androidx.media3.ui.PlayerView) ac.findViewById(com.fongmi.android.tv.R.id.exo);
                    return view.getWidth() >= ac.getWindow().getDecorView().getWidth() * .85
                            && view.getPlayer() != null && view.getPlayer().getPlaybackState() == Player.STATE_ENDED;
                }, 22_000, "the sole episode must naturally end in full screen");
                var drawn = new java.util.concurrent.CountDownLatch(1);
                main(() -> {
                    var controls = page.get().findViewById(com.fongmi.android.tv.R.id.control);
                    assertTrue("terminal playback must reveal controls rather than leave a blank full-screen page", controls.isShown());
                    controls.postOnAnimation(() -> controls.postOnAnimation(drawn::countDown));
                });
                assertTrue("the controls must reach a rendered frame", drawn.await(2, java.util.concurrent.TimeUnit.SECONDS));
                var frame = instrumentation.getUiAutomation().takeScreenshot();
                assertNotNull(frame);
                try (var output = new java.io.FileOutputStream(new File(context().getCacheDir(), "esp8-terminal-controls.png"))) {
                    assertTrue(frame.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, output));
                }
                assertEquals("the last episode does not trigger a new source request", 0, server.nextResolutions.get());
                return;
            }
            if (diagnostic != DiagnosticCase.NONE) main(() -> {
                if (!previousLogging) com.github.catvod.crawler.DebugLogStore.setEnabled(true);
                com.github.catvod.crawler.SpiderDebug.log("exo-seek", "fixture=%s", commandMarker);
            });
            if (diagnostic == DiagnosticCase.SEEK) {
                main(() -> {
                    try {
                        var get = page.get().getClass().getDeclaredMethod("getSeekView");
                        get.setAccessible(true);
                        var seek = (com.fongmi.android.tv.ui.custom.CustomSeekView) get.invoke(page.get());
                        var bar = (androidx.media3.ui.TimeBar) seek.findViewById(com.fongmi.android.tv.R.id.timeBar);
                        assertNotNull(bar);
                        seek.onScrubStop(bar, 8_000, false);
                    } catch (ReflectiveOperationException e) { throw new AssertionError("real time bar", e); }
                });
                awaitPage(() -> {
                    var v = (androidx.media3.ui.PlayerView) page.get().findViewById(com.fongmi.android.tv.R.id.exo);
                    long pos = v.getPlayer().getCurrentPosition();
                    return pos >= 7800 && pos <= 13_000 && isPlayingPageUri(page.get(), server.currentPlaybackUrl());
                }, 8_000, "real seek must land in the same media item");
                String since = debugAfter(commandMarker);
                assertTrue("real time bar must persist the originating seek dispatch", since.contains("phase=command_dispatch source=time_bar")
                        && since.contains("targetMs=8000"));
                assertTrue("the owned MediaSession must persist the delivered command", since.contains("phase=command_dispatch source=app_controller"));
                return;
            }
            var queuePlayer = new java.util.concurrent.atomic.AtomicReference<androidx.media3.common.Player>();
            var nativeTransition = new java.util.concurrent.atomic.AtomicBoolean();
            var queueSeen = new java.util.concurrent.atomic.AtomicBoolean();
            var nextPageFrame = new java.util.concurrent.atomic.AtomicBoolean();
            var seekInProgress = new java.util.concurrent.atomic.AtomicBoolean();
            var sameItemSeek = new java.util.concurrent.atomic.AtomicBoolean();
            var queueDetached = new java.util.concurrent.atomic.AtomicBoolean();
            if (python) {
                Runnable attachQueueObservers = () -> {
                    var view = (androidx.media3.ui.PlayerView) page.get().findViewById(com.fongmi.android.tv.R.id.exo);
                    var nativePlayer = view.getPlayer();
                    queuePlayer.set(nativePlayer);
                    if (diagnostic == DiagnosticCase.SUBTITLE_HANDOFF || diagnostic == DiagnosticCase.RECOVERY_HANDOFF) {
                        ((ExoPlayer) nativePlayer).addAnalyticsListener(new AnalyticsListener() {
                            @Override public void onRenderedFirstFrame(EventTime time, Object output, long renderTimeMs) {
                                if (time.timeline.isEmpty() || time.windowIndex >= time.timeline.getWindowCount()) return;
                                var item = time.timeline.getWindow(time.windowIndex, new androidx.media3.common.Timeline.Window()).mediaItem;
                                if (item.requestMetadata.mediaUri != null
                                        && server.nextPlaybackUrl().equals(item.requestMetadata.mediaUri.toString())) nextPageFrame.set(true);
                            }
                        });
                    }
                    nativePlayer.addListener(new androidx.media3.common.Player.Listener() {
                        @Override public void onTimelineChanged(androidx.media3.common.Timeline timeline, int reason) {
                            if (timeline.getWindowCount() == 2) queueSeen.set(true);
                            else if (seekInProgress.get() && timeline.getWindowCount() == 1) queueDetached.set(true);
                        }
                        @Override public void onPositionDiscontinuity(Player.PositionInfo from, Player.PositionInfo to, int reason) {
                            if (seekInProgress.get() && reason == Player.DISCONTINUITY_REASON_SEEK
                                    && from.mediaItem != null && java.util.Objects.equals(from.mediaItem, to.mediaItem)) sameItemSeek.set(true);
                        }
                        @Override public void onMediaItemTransition(androidx.media3.common.MediaItem item, int reason) {
                            if (item != null && reason == androidx.media3.common.Player.MEDIA_ITEM_TRANSITION_REASON_AUTO &&
                                    item.requestMetadata.mediaUri != null && item.requestMetadata.mediaUri.toString().equals(server.nextPlaybackUrl())) {
                                nativeTransition.set(true);
                            }
                        }
                    });
                };
                if (diagnostic != DiagnosticCase.RECOVERY_HANDOFF) main(attachQueueObservers);
                if (diagnostic == DiagnosticCase.TAIL_START) {
                    awaitPage(() -> queuePlayer.get() != null && queuePlayer.get().getDuration() > 0, 8_000,
                            "fixture clip must report its duration");
                    main(() -> {
                        long duration = queuePlayer.get().getDuration();
                        assertTrue("fixture must leave under 12s of runway at the 15s preload mark, duration=" + duration,
                                duration >= 18_000 && duration <= 26_500);
                    });
                }
                if (diagnostic == DiagnosticCase.RECOVERY_HANDOFF) {
                    var failedPlayer = new AtomicReference<Player>();
                    main(() -> {
                        try {
                            PlayerSetting.putAutoChange(false);
                            var view = (androidx.media3.ui.PlayerView) page.get().findViewById(com.fongmi.android.tv.R.id.exo);
                            failedPlayer.set(view.getPlayer());
                            var error = page.get().getClass().getDeclaredMethod("onError", String.class);
                            error.setAccessible(true);
                            error.invoke(page.get(), "controlled playback timeout");
                            var retry = page.get().findViewById(com.fongmi.android.tv.R.id.errorRetry);
                            assertTrue("local error recovery must expose its supported retry button", retry.isShown());
                            com.github.catvod.crawler.SpiderDebug.log("exo-seek", "fixture=retry_click");
                            assertTrue("the visible retry button must dispatch its click", retry.performClick());
                            assertEquals(0, server.nextResolutions.get());
                        } catch (ReflectiveOperationException failure) { throw new AssertionError(failure); }
                    });
                    awaitPage(() -> isPlayingPageUri(page.get(), server.currentPlaybackUrl()), 28_000,
                            "the supported retry must restore the same episode on its replacement player");
                    main(() -> {
                        var view = (androidx.media3.ui.PlayerView) page.get().findViewById(com.fongmi.android.tv.R.id.exo);
                        assertTrue("local error recovery must replace the failed native player", failedPlayer.get() != view.getPlayer());
                        com.github.catvod.crawler.SpiderDebug.log("exo-seek", "fixture=%s", handoffMarker);
                        reportRecoveryPhases(debugAfter(commandMarker));
                        assertEquals("retry must finish before successor resolution", 0, server.nextResolutions.get());
                        attachQueueObservers.run();
                    });
                    checkRecoveredReadyClock(page.get(), queuePlayer.get(), server.currentPlaybackUrl());
                }
                if (diagnostic == DiagnosticCase.SUBTITLE_HANDOFF) {
                    awaitPage(() -> !queuePlayer.get().getCurrentCues().cues.isEmpty(), 6_000,
                            "actual page predecessor must show embedded subtitles");
                    main(() -> {
                        assertTrue(queuePlayer.get().getCurrentTracks().containsType(C.TRACK_TYPE_TEXT));
                        queuePlayer.get().seekTo(Math.max(0, queuePlayer.get().getDuration() - 27_000));
                    });
                }
                try {
                    awaitPage(() -> server.nextResolutions.get() != 0, 39_000,
                            diagnostic == DiagnosticCase.TAIL_START
                                    ? "preload must start when the fully buffered tail is shorter than 12s"
                                    : "Python should request the next result before the current episode ends");
                } catch (AssertionError failure) {
                    main(() -> {
                        var fixturePlayer = queuePlayer.get();
                        System.out.println("P12_QTEST noResolve pos=" + fixturePlayer.getCurrentPosition()
                                + " dur=" + fixturePlayer.getDuration() + " state=" + fixturePlayer.getPlaybackState()
                                + " playing=" + fixturePlayer.isPlaying() + " buffered=" + fixturePlayer.getTotalBufferedDuration()
                                + " oldPreload=" + com.fongmi.android.tv.setting.PreloadSetting.isPreload(kernel));
                    });
                    throw failure;
                }
                main(() -> assertTrue("the current episode is still playing", isPlayingPageUri(page.get(), server.currentPlaybackUrl())));
                if (sidecars) main(() -> assertEquals("preload must not take over the predecessor danmaku",
                        server.sidecarDanmaku(false), currentPageDanmaku(page.get())));
                if (diagnostic == DiagnosticCase.TAIL) {
                    try {
                        awaitPage(() -> {
                            var fixturePlayer = queuePlayer.get();
                            long duration = fixturePlayer.getDuration();
                            long remaining = duration - fixturePlayer.getCurrentPosition();
                            return isPlayingPageUri(page.get(), server.currentPlaybackUrl())
                                    && remaining >= 4500 && remaining <= 10_000
                                    && fixturePlayer.getTotalBufferedDuration() < 12_000
                                    && fixturePlayer.getBufferedPosition() >= duration - 50;
                        }, 16_000, "release the already started resolver only after the old Exo buffer is a confirmed sub-12s tail");
                    } finally { server.tailResolveGate.countDown(); }
                }
                if (mpv && !explicitNext) {
                    awaitPage(() -> queuePlayer.get() instanceof androidx.media3.mpvplayer.MpvPlayer nativeMpv
                            && nativeMpv.hasPrefetchedProtectedVod()
                            && isPlayingPageUri(page.get(), server.currentPlaybackUrl()), 45_000,
                            "libmpv must fetch a protected successor once fresh raw covers the native start deadline");
                } else if (!mpv && !rejected) {
                    if (explicitNext) awaitPage(() -> preparedPageDraftReady(page.get()), 10_000,
                            "explicit next requires a completed protected draft, not a natural-start queue slot");
                    else awaitPage(() -> queuePlayer.get().getMediaItemCount() == 2, 45_000,
                            "native successor must be appended once its fresh address covers natural start");
                }
                if (diagnostic == DiagnosticCase.SUBTITLE_HANDOFF || diagnostic == DiagnosticCase.RECOVERY_HANDOFF) {
                    awaitPage(() -> server.nextMediaBytes.get() > 0 && isPlayingPageUri(page.get(), server.currentPlaybackUrl())
                                    && queuePlayer.get().getTotalBufferedDuration() > queuePlayer.get().getDuration()
                                    - queuePlayer.get().getCurrentPosition() + 250,
                            9_000, "actual page must buffer successor media samples before predecessor ends");
                }
                if (sniffedProgressive) awaitPage(() -> server.extensionlessMediaStarts.get() > 0
                                && isPlayingPageUri(page.get(), server.currentPlaybackUrl()), 6_000,
                        "native Exo must request media beyond the verification probe before the predecessor ends");
                if (encryptedHls) awaitPage(() -> server.aesKeyGets.get() > 0 && server.aesSegmentGets.get() > 0
                                && isPlayingPageUri(page.get(), server.currentPlaybackUrl()), 13_000,
                        "Exo must GET both the AES key and ciphertext before predecessor end");
                if (diagnostic == DiagnosticCase.QUEUE_LIFETIME) {
                    main(() -> {
                        var nativePlayer = queuePlayer.get();
                        assertTrue("slow playback must leave over 34 wall seconds to cross the clock boundary",
                                (nativePlayer.getDuration() - nativePlayer.getCurrentPosition()) / 0.4 > 34_000);
                        nativePlayer.setPlaybackSpeed(0.4f);
                    });
                    long admittedBy = android.os.SystemClock.elapsedRealtime();
                    awaitPage(() -> android.os.SystemClock.elapsedRealtime() - admittedBy >= 31_000,
                            36_000, "unstarted successor must age beyond the raw address limit");
                    main(() -> {
                        assertTrue("predecessor must still be playing", isPlayingPageUri(page.get(), server.currentPlaybackUrl()));
                        assertEquals("expired unstarted successor must be detached", 1, queuePlayer.get().getMediaItemCount());
                    });
                }
                if (seekAfterReady) {
                    final long targetMs = 25_000;
                    main(() -> { seekInProgress.set(true); queuePlayer.get().seekTo(targetMs); });
                    awaitPage(() -> sameItemSeek.get() && isPlayingPageUri(page.get(), server.currentPlaybackUrl())
                            && Math.abs(queuePlayer.get().getCurrentPosition() - targetMs) < 9_000
                            && queueDetached.get() && queuePlayer.get().getMediaItemCount() == 2,
                            11_000, "native successor must be ready again after a real same-item seek");
                    assertEquals("seek must not repeat the completed Python resolution", 1, server.nextResolutions.get());
                }
            } else {
                awaitPage(() -> NextEpisodeCache.readyKey(identity, android.os.SystemClock.elapsedRealtime()) != null,
                        34_000, "real VOD clock should warm its adjacent episode");
            }
            int starts = server.startRequests.get();
            if (!python) assertTrue(starts > 0);
            if (explicitNext) {
                if (mpv) awaitPage(() -> debugAfter(commandMarker).contains("actor=prepare phase=prepared_result_ready"),
                        6_000, "early MPV raw must complete before the explicit foreground projection");
                if (mpv) main(() -> {
                    assertFalse("manual fixture exercises raw-only foreground projection", preparedPageDraftReady(page.get()));
                    if (sidecars && "true".equals(InstrumentationRegistry.getArguments().getString("esp14PrewarmOsd")))
                        ((androidx.media3.mpvplayer.MpvPlayer) queuePlayer.get()).setInitialOsdSurfaceRequested(true);
                });
                var next = com.fongmi.android.tv.ui.activity.VideoActivity.class.getDeclaredMethod("checkNext");
                next.setAccessible(true);
                main(() -> {
                    assertTrue("explicit next must use a ready candidate in the first 15 media seconds",
                            queuePlayer.get().getCurrentPosition() < 15_000);
                    assertTrue(isPlayingPageUri(page.get(), server.currentPlaybackUrl()));
                    try { next.invoke(page.get()); }
                    catch (ReflectiveOperationException failure) { throw new AssertionError(failure); }
                });
            } else if (!automatic) {
                var activityClass = com.fongmi.android.tv.ui.activity.VideoActivity.class;
                var getFlag = activityClass.getDeclaredMethod("getFlag");
                getFlag.setAccessible(true);
                main(() -> {
                    try {
                        var flag = (com.fongmi.android.tv.bean.Flag) getFlag.invoke(page.get());
                        page.get().onItemClick(flag.getEpisodes().get(1));
                    } catch (ReflectiveOperationException error) {
                        throw new AssertionError(error);
                    }
                });
            }
            if (mpv && explicitNext) {
                try {
                    awaitPage(() -> preparedMpvPageIsPlaying(page.get(), "opaque-next", queuePlayer.get()), 20_000,
                            "manual next must render through the adopted protected MPV lease");
                } catch (AssertionError failure) {
                    main(() -> {
                        var view = (androidx.media3.ui.PlayerView) page.get().findViewById(com.fongmi.android.tv.R.id.exo);
                        var item = view.getPlayer().getCurrentMediaItem();
                        var status = new android.os.Bundle();
                        status.putString("stream", "ESP14_MPV_EXPLICIT playing=" + view.getPlayer().isPlaying()
                                + " pos=" + view.getPlayer().getCurrentPosition() + " id=" + (item == null ? "null" : item.mediaId)
                                + " uri=" + (item == null || item.localConfiguration == null ? "null" : item.localConfiguration.uri.getHost())
                                + " protected=" + (item != null && item.requestMetadata.extras != null
                                && item.requestMetadata.extras.getBoolean(SiteApi.PREPARED_TRANSPORT))
                                + " nextResolutions=" + server.nextResolutions.get() + "\n");
                        instrumentation.sendStatus(2, status);
                    });
                    var traceStatus = new android.os.Bundle();
                    traceStatus.putString("stream", "ESP14_MPV_PHASES\n" + java.util.Arrays.stream(debugAfter(commandMarker).split("\n"))
                            .filter(line -> line.contains("actor=prepare") || line.contains("actor=queue") || line.contains("actor=handoff"))
                            .limit(40).collect(java.util.stream.Collectors.joining("\n")) + "\n");
                    instrumentation.sendStatus(2, traceStatus);
                    throw failure;
                }
                assertEquals("manual MPV reuses the completed raw rather than resolving again", 1, server.nextResolutions.get());
                String since = debugAfter(commandMarker);
                assertTrue(since.contains("phase=manual_raw_result_reserved"));
                assertTrue(since.contains("phase=explicit_next_projecting"));
                assertTrue(since.contains("phase=explicit_next_accepted"));
                assertTrue(since.contains("actor=handoff phase=source_committed"));
                if (sidecars) checkSidecarHandoff(page.get(), queuePlayer.get(), server, true);
                return;
            }
            awaitPage(() -> isPlayingPageUri(page.get(), server.nextPlaybackUrl()), automatic ? 55_000 : 20_000,
                    "real episode 2 playing");
            if (sidecars) checkSidecarHandoff(page.get(), queuePlayer.get(), server, mpv);
            if (python) {
                if (rejected || diagnostic == DiagnosticCase.QUEUE_LIFETIME)
                    assertEquals("a refusal or expired draft requires one fresh resolve", 2, server.nextResolutions.get());
                else if (automatic) assertTrue("natural start permits only the early resolve and one measured late refresh",
                        server.nextResolutions.get() >= 1 && server.nextResolutions.get() <= 2);
                else assertEquals("manual next consumes the completed candidate once", 1, server.nextResolutions.get());
                assertEquals("blocked proxy must not be opened", 0, server.refusedProxyRequests.get());
                if (!explicitNext && (diagnostic == DiagnosticCase.QUEUE || diagnostic == DiagnosticCase.TAIL || diagnostic == DiagnosticCase.SINGLE_VARIANT || typeFour
                        || diagnostic == DiagnosticCase.TAIL_START || diagnostic == DiagnosticCase.SUBTITLE_HANDOFF || diagnostic == DiagnosticCase.RECOVERY_HANDOFF)) {
                    String since = debugAfter(commandMarker);
                    if (diagnostic == DiagnosticCase.TAIL_START) assertTrue(
                            "the shorter-than-12s runway must be admitted by a fully buffered tail",
                            since.contains("actor=prepare phase=resolving_on_buffered_tail"));
                    if (encryptedHls && (diagnostic == DiagnosticCase.SINGLE_VARIANT || typeFour && !sniffedProgressive && !opaqueHls)) {
                        assertTrue("persist the validated one-variant preview", since.contains("actor=hls_preview phase=single_variant_vod"));
                        assertTrue("both preview and actual playback read the original master", server.masterGets.get() >= 2);
                    }
                    if (diagnostic == DiagnosticCase.TAIL) assertTrue("the delayed producer must really stay alive in the buffered tail",
                            since.contains("actor=prepare phase=continuing_buffered_tail"));
                    if (opaqueHls) {
                        assertTrue(since.contains("actor=hls_preview phase=multivariant_vod"));
                        assertTrue("actual HLS reads the signed root", server.masterGets.get() >= 2);
                    }
                    if (sniffedProgressive) {
                        assertEquals("one bounded prefix probe", 1, server.extensionlessProbes.get());
                        assertTrue(since.contains("phase=vod_prefix kind=progressive outcome=accepted"));
                    }
                    assertTrue("actual candidate must survive logcat rotation", since.contains("actor=prepare phase=queue_draft_ready")
                            && since.contains("actor=queue phase=queued"));
                    assertTrue("actual native commit must survive logcat rotation", since.contains("actor=queue phase=native_transition"));
                }
                if (diagnostic == DiagnosticCase.SUBTITLE_HANDOFF || diagnostic == DiagnosticCase.RECOVERY_HANDOFF) {
                    awaitPage(() -> nextPageFrame.get() && !queuePlayer.get().getCurrentCues().cues.isEmpty(), 6_000,
                            "actual page successor must render a frame and embedded subtitle");
                    String since = debugAfter(handoffMarker);
                    assertTrue("business handoff must commit without ordinary source replacement",
                            since.contains("actor=handoff phase=source_committed"));
                    assertFalse(since.contains("phase=fallback_scope_or_disabled"));
                    if (diagnostic == DiagnosticCase.RECOVERY_HANDOFF) main(() -> {
                        reportRecoveryPhases(since);
                        int draft = since.indexOf("actor=prepare phase=queue_draft_ready");
                        int queued = since.indexOf("actor=queue phase=queued");
                        int transition = since.indexOf("actor=queue phase=native_transition");
                        assertTrue("recovered queue must progress from draft to admission to AUTO",
                                draft >= 0 && queued > draft && transition > queued);
                        var view = (androidx.media3.ui.PlayerView) page.get().findViewById(com.fongmi.android.tv.R.id.exo);
                        assertTrue("recovered preload and native AUTO handoff must retain one actual player", queuePlayer.get() == view.getPlayer());
                        assertTrue("recovered successor must arrive by native AUTO transition", nativeTransition.get());
                    });
                    System.out.println("ESP8_PAGE_HANDOFF case=" + diagnostic + " resolutions=" + server.nextResolutions.get()
                            + " successorBytes=" + server.nextMediaBytes.get() + " nativeTransition=" + nativeTransition.get()
                            + " firstFrame=" + nextPageFrame.get());
                    main(() -> {
                        try {
                            var field = page.get().getClass().getDeclaredField("mHistory");
                            field.setAccessible(true);
                            var history = (com.fongmi.android.tv.bean.History) field.get(page.get());
                            assertEquals("Episode 2", history.getVodRemarks());
                            assertEquals(server.nextPlaybackUrl(), history.getEpisodeUrl());
                        } catch (ReflectiveOperationException failure) { throw new AssertionError(failure); }
                    });
                }
                if (!mpv && !explicitNext) assertTrue("natural and rejected cases must exercise the native queue", queueSeen.get());
                main(() -> {
                    var view = (androidx.media3.ui.PlayerView) page.get().findViewById(com.fongmi.android.tv.R.id.exo);
                    if (mpv) {
                        org.junit.Assert.assertSame("libmpv instance must be retained", queuePlayer.get(), view.getPlayer());
                        var nativeMpv = (androidx.media3.mpvplayer.MpvPlayer) view.getPlayer();
                        assertEquals("the native LOADED packet must be committed, not a normal replace", nativeMpv.getCurrentMediaItem().mediaId,
                                nativeMpv.getLastProtectedVodMediaId());
                    } else if (!rejected) {
                        org.junit.Assert.assertSame("switch must keep the same native player", queuePlayer.get(), view.getPlayer());
                        if (!explicitNext)
                            assertTrue("Player reported AUTO without a fresh setMediaItem", nativeTransition.get());
                        assertEquals("one predecessor was removed at commit", 1, view.getPlayer().getMediaItemCount());
                    }
                    var extras = view.getPlayer().getCurrentMediaItem().requestMetadata.extras;
                    assertEquals("only the accepted prepared cutover keeps guarded transport", !rejected,
                            extras != null && extras.getBoolean(com.fongmi.android.tv.api.SiteApi.PREPARED_TRANSPORT));
                });
                return;
            }
            if (server.conditionalRequests.get() == 0) {
                main(() -> {
                    var view = (androidx.media3.ui.PlayerView) page.get().findViewById(com.fongmi.android.tv.R.id.exo);
                    var selected = view.getPlayer().getCurrentMediaItem();
                    try {
                        var f = com.fongmi.android.tv.ui.activity.VideoActivity.class.getDeclaredField("mHistory");
                        f.setAccessible(true);
                        var history = (com.fongmi.android.tv.bean.History) f.get(page.get());
                        var extras = selected.requestMetadata.extras;
                        System.out.println("ESP14_NATURAL memo=" + (NextEpisodeCache.readyKey(identity,
                                android.os.SystemClock.elapsedRealtime()) != null) + " marker="
                                + (extras != null && extras.getBoolean(NextEpisodePreload.STARTUP_CACHE_EXTRA))
                                + " historyPosition=" + history.getPosition() + " opening=" + history.getOpening()
                                + " currentPosition=" + view.getPlayer().getCurrentPosition()
                                + " mime=" + selected.localConfiguration.mimeType + " sameId=" + content.equals(selected.mediaId));
                    } catch (ReflectiveOperationException failure) {
                        throw new AssertionError(failure);
                    }
                });
            }
            assertEquals("episode switch did not reload the prefix (validated suffix requests="
                    + server.conditionalRequests.get() + ")", starts, server.startRequests.get());
            assertTrue("episode switch negotiated the versioned suffix", server.conditionalRequests.get() > 0);
        } finally {
            main(() -> {
                if (page.get() != null) page.get().finish();
                com.fongmi.android.tv.setting.PlayerSetting.putPlayer(playerType);
                com.fongmi.android.tv.setting.PlayerSetting.putAutoPlay(previousAutoPlay);
                PlayerSetting.putAutoChange(previousAutoChange);
                com.fongmi.android.tv.setting.PlayerSetting.putBackground(previousBackground);
                com.fongmi.android.tv.setting.KernelPerformanceSetting.putPreload(kernel, disk);
                com.fongmi.android.tv.setting.PreloadSetting.putNextEpisodePreload(previous);
                if (sidecars) { DanmakuSetting.putLoad(previousDanmakuLoad); DanmakuSetting.putAuto(previousDanmakuAuto); }
                if (diagnostic != DiagnosticCase.NONE && !previousLogging) com.github.catvod.crawler.DebugLogStore.setEnabled(false);
            });
            NextEpisodeCache.discardReady();
            sites.set(config, previousSites);
        }
    }

    private static void checkRecoveredReadyClock(com.fongmi.android.tv.ui.activity.VideoActivity page,
                                                 Player recovered, String uri) throws Exception {
        var ownerMethod = com.fongmi.android.tv.ui.activity.PlaybackActivity.class.getDeclaredMethod("player");
        ownerMethod.setAccessible(true);
        var owner = (com.fongmi.android.tv.player.PlayerManager) ownerMethod.invoke(page);
        var initialized = owner.getClass().getDeclaredField("initTrack");
        initialized.setAccessible(true);
        var callbackField = owner.getClass().getDeclaredField("callback");
        callbackField.setAccessible(true);
        var callback = callbackField.get(owner);
        var prepares = new java.util.concurrent.atomic.AtomicInteger();
        var trackDeliveries = new java.util.concurrent.atomic.AtomicInteger();
        var ready = new java.util.concurrent.atomic.AtomicBoolean();
        var clockField = page.getClass().getDeclaredField("mClock");
        clockField.setAccessible(true);
        var clock = (com.fongmi.android.tv.utils.Clock) clockField.get(page);
        var clockCallback = clock.getClass().getDeclaredField("callback");
        clockCallback.setAccessible(true);
        var historyField = page.getClass().getDeclaredField("mHistory");
        historyField.setAccessible(true);
        var history = (com.fongmi.android.tv.bean.History) historyField.get(page);
        var controllerMethod = com.fongmi.android.tv.ui.activity.PlaybackActivity.class.getDeclaredMethod("controller");
        controllerMethod.setAccessible(true);
        var controller = (androidx.media3.session.MediaController) controllerMethod.invoke(page);
        var ownerCheck = com.fongmi.android.tv.ui.activity.PlaybackActivity.class.getDeclaredMethod("isOwner");
        ownerCheck.setAccessible(true);
        var observer = java.lang.reflect.Proxy.newProxyInstance(callback.getClass().getClassLoader(),
                new Class<?>[]{com.fongmi.android.tv.player.PlayerManager.Callback.class}, (proxy, method, arguments) -> {
                    if (method.getName().equals("onPrepare")) prepares.incrementAndGet();
                    if (method.getName().equals("onTracksChanged")) trackDeliveries.incrementAndGet();
                    try { return method.invoke(callback, arguments); }
                    catch (java.lang.reflect.InvocationTargetException failure) { throw failure.getCause(); }
                });
        try {
            main(() -> {
                try {
                    assertTrue("same-item recovery starts after initial tracks", initialized.getBoolean(owner));
                    assertTrue("recovery retains page ownership", (boolean) ownerCheck.invoke(page));
                    assertTrue("clock test uses the actual recovered player", recovered == owner.getPlayer());
                    callbackField.set(owner, observer);
                    recovered.addListener(new Player.Listener() {
                        @Override public void onPlaybackStateChanged(int state) {
                            if (state == Player.STATE_READY) ready.set(true);
                        }
                    });
                    clock.setCallback(null);
                    owner.stop();
                } catch (ReflectiveOperationException failure) { throw new AssertionError(failure); }
            });
            awaitPage(() -> recovered.getPlaybackState() == Player.STATE_IDLE
                            && controller.getPlaybackState() == Player.STATE_IDLE, 4_000,
                    "recovered native player must really enter IDLE");
            main(() -> {
                try {
                    assertNull("clock remains cleared before same-item prepare", clockCallback.get(clock));
                    assertTrue("native stop retains initial track delivery", initialized.getBoolean(owner));
                    assertTrue("native stop retains page ownership", (boolean) ownerCheck.invoke(page));
                    controller.prepare();
                    controller.play();
                } catch (ReflectiveOperationException failure) { throw new AssertionError(failure); }
            });
            awaitPage(() -> ready.get() && isPlayingPageUri(page, uri), 10_000,
                    "real same-item READY must recover before testing its automatic clock");
            awaitPage(() -> !recovered.getCurrentCues().cues.isEmpty(), 6_000,
                    "actual recovered predecessor must show embedded subtitles");
            var beforeTick = new java.util.concurrent.atomic.AtomicLong();
            main(() -> {
                beforeTick.set(history.getCreateTime());
                assertTrue(recovered.getCurrentTracks().containsType(C.TRACK_TYPE_TEXT));
                recovered.seekTo(Math.max(0, recovered.getDuration() - 27_000));
            });
            awaitPage(() -> history.getCreateTime() > beforeTick.get() && history.getPosition() >= 30_000
                            && isPlayingPageUri(page, uri), 6_000,
                    "recovered playback must resume scheduled history/preload ticks without a new track callback");
            main(() -> {
                try {
                    assertTrue("READY restores the actual page clock callback", clockCallback.get(clock) == page);
                    assertTrue("same-item recovery retains track initialization", initialized.getBoolean(owner));
                    assertEquals("onPrepare must not mask READY clock recovery", 0, prepares.get());
                    assertEquals("one-shot tracks must not mask READY clock recovery", 0, trackDeliveries.get());
                    reportRecoveryPhases("C130_READY_CLOCK ready=" + ready.get() + " prepares=" + prepares.get()
                            + " trackDeliveries=" + trackDeliveries.get() + " history=" + history.getPosition());
                } catch (ReflectiveOperationException failure) { throw new AssertionError(failure); }
            });
        } finally {
            main(() -> {
                try { callbackField.set(owner, callback); }
                catch (IllegalAccessException failure) { throw new AssertionError(failure); }
            });
        }
    }

    private static void reportRecoveryPhases(String log) {
        StringBuilder phases = new StringBuilder();
        for (String line : log.split("\n")) {
            if (line.contains("fixture=") || line.contains("phase=fallback_scope_or_disabled")
                    || line.contains("actor=queue phase=queued") || line.contains("actor=prepare phase=queue_draft_ready")
                    || line.contains("actor=handoff phase=source_committed") || line.contains("actor=queue phase=native_transition")
                    || line.contains("C130_READY_CLOCK")) phases.append(line).append('\n');
        }
        var status = new android.os.Bundle();
        status.putString("recoveryPhases", phases.toString());
        InstrumentationRegistry.getInstrumentation().sendStatus(2, status);
    }

    private static String debugAfter(String marker) {
        String log = com.github.catvod.crawler.DebugLogStore.text();
        int where = log.indexOf(marker);
        assertTrue("diagnostic snapshot must retain test boundary", where >= 0);
        return log.substring(where);
    }

    private static Object mpvField(Player player, String name) {
        try {
            var field = androidx.media3.mpvplayer.MpvPlayer.class.getDeclaredField(name);
            field.setAccessible(true);
            return field.get(player);
        } catch (ReflectiveOperationException failure) { throw new AssertionError(failure); }
    }

    private static String currentPageDanmaku(com.fongmi.android.tv.ui.activity.VideoActivity page) {
        try {
            var owner = com.fongmi.android.tv.ui.activity.PlaybackActivity.class.getDeclaredMethod("player");
            owner.setAccessible(true);
            var selected = com.fongmi.android.tv.player.PlayerManager.class.getDeclaredField("currentDanmakuUrl");
            selected.setAccessible(true);
            return (String) selected.get(owner.invoke(page));
        } catch (ReflectiveOperationException failure) { throw new AssertionError(failure); }
    }

    private static void checkSidecarHandoff(com.fongmi.android.tv.ui.activity.VideoActivity page, Player player,
                                           Fixture server, boolean mpv) {
        awaitPage(() -> server.sidecarDanmaku(true).equals(currentPageDanmaku(page)), 6_000,
                "the accepted episode must select its own provided danmaku");
        main(() -> assertEquals(server.url("successor.srt"),
                player.getCurrentMediaItem().localConfiguration.subtitleConfigurations.get(0).uri.toString()));
        if (mpv) {
            var subtitleId = new AtomicReference<String>();
            awaitPage(() -> {
                Integer count = is.xyz.mpv.MPVLib.getPropertyInt("track-list/count");
                if (count == null) return false;
                for (int index = 0; index < count; index++) {
                    String prefix = "track-list/" + index + "/";
                    if ("sub".equals(is.xyz.mpv.MPVLib.getPropertyString(prefix + "type"))
                            && server.url("successor.srt").equals(is.xyz.mpv.MPVLib.getPropertyString(prefix + "external-filename"))) {
                        subtitleId.set(is.xyz.mpv.MPVLib.getPropertyString(prefix + "id"));
                        return subtitleId.get() != null;
                    }
                }
                return false;
            }, 6_000, "native MPV must fetch and register the exact external successor subtitle");
            awaitPage(() -> player.getCurrentTracks().getGroups().stream().anyMatch(group -> group.getType() == C.TRACK_TYPE_TEXT),
                    6_000, "successor subtitle must appear in the App track list before selection");
            var selectedAt = new java.util.concurrent.atomic.AtomicLong();
            main(() -> {
                selectedAt.set(player.getCurrentPosition());
                String appId = player.getCurrentTracks().getGroups().stream()
                        .filter(group -> group.getType() == C.TRACK_TYPE_TEXT).findFirst().orElseThrow()
                        .getTrackFormat(0).id;
                assertNotNull(appId);
                String selectedId = appId.substring(appId.lastIndexOf(':') + 1);
                assertEquals("App selection must address the loaded successor subtitle", subtitleId.get(), selectedId);
                ((androidx.media3.mpvplayer.MpvPlayer) player).setTrackSelection(C.TRACK_TYPE_TEXT, selectedId);
            });
            var nativeState = new AtomicReference<String>();
            try {
                awaitPage(() -> {
                String text = is.xyz.mpv.MPVLib.getPropertyString("sub-text");
                nativeState.set("sid=" + is.xyz.mpv.MPVLib.getPropertyString("sid")
                        + " text=" + text
                        + " time=" + is.xyz.mpv.MPVLib.getPropertyDouble("time-pos")
                        + " subDelay=" + is.xyz.mpv.MPVLib.getPropertyDouble("sub-delay")
                        + " visibility=" + is.xyz.mpv.MPVLib.getPropertyBoolean("sub-visibility")
                        + " subStart=" + is.xyz.mpv.MPVLib.getPropertyDouble("sub-start")
                        + " subEnd=" + is.xyz.mpv.MPVLib.getPropertyDouble("sub-end")
                        + " videoPts=" + is.xyz.mpv.MPVLib.getPropertyDouble("video-pts")
                        + " playbackTime=" + is.xyz.mpv.MPVLib.getPropertyDouble("playback-time")
                        + " osdRequested=" + mpvField(player, "osdSurfaceRequested")
                        + " osdAttached=" + mpvField(player, "osdSurfaceAttached")
                        + " osdPending=" + mpvField(player, "pendingOsdSurfaceRequestId"));
                return text != null && text.contains("successor subtitle")
                        && player.getCurrentPosition() > selectedAt.get() + 2_000;
                }, 6_000, "selecting the loaded successor subtitle must render its text");
            } catch (AssertionError failure) {
                throw new AssertionError("successor subtitle selection failed: " + nativeState.get(), failure);
            }
            main(() -> {
                var status = new android.os.Bundle();
                status.putString("stream", "ESP14_NATIVE_SUB " + nativeState.get() + "\n");
                InstrumentationRegistry.getInstrumentation().sendStatus(2, status);
            });
            awaitPage(() -> player.getCurrentTracks().getGroups().stream().anyMatch(group -> group.getType() == C.TRACK_TYPE_TEXT),
                    6_000, "the loaded native subtitle must be selectable in the App track snapshot");
            main(() -> System.out.println("ESP14_SIDECAR nativeSubRequests=" + server.successorSubRequests.get()
                    + " predecessorSubRequests=" + server.predecessorSubRequests.get()
                    + " nativeTracks=" + is.xyz.mpv.MPVLib.getPropertyInt("track-list/count")
                    + " nativeSid=" + is.xyz.mpv.MPVLib.getPropertyString("sid")
                    + " nativeSubText=" + is.xyz.mpv.MPVLib.getPropertyString("sub-text")
                    + " tracks=" + player.getCurrentTracks().getGroups().size()));
        } else {
            awaitPage(() -> player.getCurrentCues().cues.stream().anyMatch(cue -> "successor subtitle".contentEquals(cue.text)),
                    6_000, "Exo must render the external successor subtitle");
        }
        main(() -> assertEquals(server.url("successor.srt"),
                player.getCurrentMediaItem().localConfiguration.subtitleConfigurations.get(0).uri.toString()));
    }

    private static boolean preparedPageDraftReady(com.fongmi.android.tv.ui.activity.VideoActivity page) {
        try {
            var field = page.getClass().getDeclaredField("mNextEpisodePreload"); field.setAccessible(true);
            var target = page.getClass().getDeclaredMethod("nextEpisodePreloadTarget"); target.setAccessible(true);
            var player = ((androidx.media3.ui.PlayerView) page.findViewById(com.fongmi.android.tv.R.id.exo)).getPlayer();
            return ((NextEpisodePreload) field.get(page)).peekPlaylistResult(player, (NextEpisodePreload.Target) target.invoke(page),
                    android.os.SystemClock.elapsedRealtime()) != null;
        } catch (ReflectiveOperationException failure) { throw new AssertionError(failure); }
    }

    private static boolean preparedMpvPageIsPlaying(com.fongmi.android.tv.ui.activity.VideoActivity page, String episodeId, Player expected) {
        try {
            var view = (androidx.media3.ui.PlayerView) page.findViewById(com.fongmi.android.tv.R.id.exo);
            var player = view.getPlayer();
            var item = player == null ? null : player.getCurrentMediaItem();
            var historyField = page.getClass().getDeclaredField("mHistory"); historyField.setAccessible(true);
            var history = (com.fongmi.android.tv.bean.History) historyField.get(page);
            var ownerMethod = com.fongmi.android.tv.ui.activity.PlaybackActivity.class.getDeclaredMethod("player");
            ownerMethod.setAccessible(true);
            var owner = (com.fongmi.android.tv.player.PlayerManager) ownerMethod.invoke(page);
            return player == expected && player instanceof androidx.media3.mpvplayer.MpvPlayer && player.isPlaying()
                    && player.getCurrentPosition() > 0 && owner.hasRenderedVodFrame() && item != null
                    && item.localConfiguration != null && "127.0.0.1".equals(item.localConfiguration.uri.getHost())
                    && item.requestMetadata.extras != null && item.requestMetadata.extras.getBoolean(SiteApi.PREPARED_TRANSPORT)
                    && history != null && "Episode 2".equals(history.getVodRemarks()) && episodeId.equals(history.getEpisodeUrl());
        } catch (ReflectiveOperationException failure) { throw new AssertionError(failure); }
    }

    private static void checkAdaptivePerformance(com.fongmi.android.tv.ui.activity.VideoActivity page, Fixture server,
            boolean enabled, boolean automatic) throws Exception {
        var player = new AtomicReference<ExoPlayer>();
        var frame = new java.util.concurrent.atomic.AtomicLong();
        var requestAt = new java.util.concurrent.atomic.AtomicLong();
        var rebuffer = new AtomicInteger();
        var dropped = new AtomicInteger();
        long cpuStart = android.os.Process.getElapsedCpuTime();
        main(() -> {
            var nativePlayer = (ExoPlayer) ((androidx.media3.ui.PlayerView) page.findViewById(com.fongmi.android.tv.R.id.exo)).getPlayer();
            player.set(nativePlayer);
            assertTrue("controlled short-drama fixture must be about 105 seconds", nativePlayer.getDuration() >= 104_000
                    && nativePlayer.getDuration() <= 106_500);
            nativePlayer.addListener(new Player.Listener() {
                @Override public void onPlaybackStateChanged(int state) {
                    if (state == Player.STATE_BUFFERING && requestAt.get() == 0 && isPlayingPredecessor()) rebuffer.incrementAndGet();
                }
                private boolean isPlayingPredecessor() {
                    var item = nativePlayer.getCurrentMediaItem();
                    return item != null && item.localConfiguration != null
                            && server.currentPlaybackUrl().equals(item.localConfiguration.uri.toString());
                }
                @Override public void onMediaItemTransition(MediaItem item, int reason) {
                    if (automatic && item != null && item.requestMetadata.mediaUri != null
                            && server.nextPlaybackUrl().equals(item.requestMetadata.mediaUri.toString()))
                        requestAt.compareAndSet(0, android.os.SystemClock.elapsedRealtime());
                }
            });
            nativePlayer.addAnalyticsListener(new AnalyticsListener() {
                @Override public void onRenderedFirstFrame(EventTime time, Object output, long renderTimeMs) {
                    if (time.timeline.isEmpty()) return;
                    var item = time.timeline.getWindow(time.windowIndex, new androidx.media3.common.Timeline.Window()).mediaItem;
                    if (item.requestMetadata.mediaUri != null && server.nextPlaybackUrl().equals(item.requestMetadata.mediaUri.toString()))
                        frame.compareAndSet(0, android.os.SystemClock.elapsedRealtime());
                }
                @Override public void onDroppedVideoFrames(EventTime time, int count, long elapsedMs) {
                    if (requestAt.get() == 0) dropped.addAndGet(count);
                }
            });
        });
        long earlyBytes;
        if (!automatic) {
            awaitPage(() -> isPlayingPageUri(page, server.currentPlaybackUrl()) && player.get().getCurrentPosition() >= 30_000,
                    36_000, "manual next must be issued at actual playback 30 seconds");
            assertEquals("early raw should complete despite the 13-second resolver", enabled ? 1 : 0, server.nextResolutions.get());
            earlyBytes = server.nextMediaBytes.get();
            assertTrue("early Exo media remains inside the 2 MiB branch budget", earlyBytes <= 2L * 1024 * 1024);
            var next = page.getClass().getDeclaredMethod("checkNext"); next.setAccessible(true);
            main(() -> {
                requestAt.set(android.os.SystemClock.elapsedRealtime());
                try { next.invoke(page); } catch (ReflectiveOperationException failure) { throw new AssertionError(failure); }
            });
        } else earlyBytes = 0;
        awaitPage(() -> frame.get() > 0 && isPlayingPageUri(page, server.nextPlaybackUrl()), automatic ? 120_000 : 23_000,
                "the accepted successor must actually render its first frame");
        assertEquals("no foreground rebuffer is allowed", 0, rebuffer.get());
        assertEquals("manual uses one resolve; natural uses at most one late refresh", automatic ? 2 : 1, server.nextResolutions.get());
        System.out.println("E_SP14_PERF enabled=" + enabled + " automatic=" + automatic
                + " latencyMs=" + (frame.get() - requestAt.get()) + " rebuffer=" + rebuffer.get()
                + " dropped=" + dropped.get() + " processCpuMs=" + (android.os.Process.getElapsedCpuTime() - cpuStart)
                + " resolves=" + server.nextResolutions.get() + " earlyBytes=" + earlyBytes);
    }

    private static boolean isPlayingPageUri(android.app.Activity activity, String uri) {
        var view = (androidx.media3.ui.PlayerView) activity.findViewById(com.fongmi.android.tv.R.id.exo);
        var player = view == null ? null : view.getPlayer();
        var item = player == null ? null : player.getCurrentMediaItem();
        return item != null && item.localConfiguration != null && uri.equals(item.localConfiguration.uri.toString())
                && player.isPlaying() && player.getCurrentPosition() > 0;
    }

    private static void awaitPage(java.util.function.BooleanSupplier condition, long timeout, String description) {
        long deadline = android.os.SystemClock.elapsedRealtime() + timeout;
        var ready = new java.util.concurrent.atomic.AtomicBoolean();
        while (android.os.SystemClock.elapsedRealtime() < deadline) {
            main(() -> ready.set(condition.getAsBoolean()));
            if (ready.get()) return;
            android.os.SystemClock.sleep(60);
        }
        assertTrue(description, ready.get());
    }

    @Test public void subtitleTracksAllowNativePreloadAndKeepCuesWithTheirEpisode() throws Exception {
        checkProductionSubtitleQueue(false, false);
    }

    @Test public void disabledSubtitleTracksStillAllowNativePreload() throws Exception {
        checkProductionSubtitleQueue(true, false);
    }

    @Test public void embeddedAssAndAttachmentsSurviveNativePreloadHandoff() throws Exception {
        checkProductionSubtitleQueue(false, true);
    }

    @Test public void cancelledSubtitleCandidateCanRequeueWithCorrectCues() throws Exception {
        checkProductionSubtitleQueue(false, false, true);
    }

    private void checkProductionSubtitleQueue(boolean disableText, boolean embeddedAss) throws Exception {
        checkProductionSubtitleQueue(disableText, embeddedAss, false);
    }

    private void checkProductionSubtitleQueue(boolean disableText, boolean embeddedAss, boolean cancelCandidate) throws Exception {
        var config = VodConfig.get();
        var sites = config.getClass().getDeclaredField("sites");
        sites.setAccessible(true);
        Object previousSites = sites.get(config);
        boolean preload = PreloadSetting.isNextEpisodePreload();
        boolean disk = PreloadSetting.isPreload();
        boolean autoplay = PlayerSetting.isAutoPlay();
        var engine = new AtomicReference<ExoPlayerEngine>();
        var player = new AtomicReference<ExoPlayer>();
        var failure = new AtomicReference<PlaybackException>();
        var successorBytes = new java.util.concurrent.atomic.AtomicLong();
        var committed = new java.util.concurrent.atomic.AtomicBoolean();
        var nextFrame = new java.util.concurrent.atomic.AtomicBoolean();
        var wrongCue = new java.util.concurrent.atomic.AtomicBoolean();
        var cueEvents = new java.util.concurrent.CopyOnWriteArrayList<String>();
        var texture = new android.graphics.SurfaceTexture(false);
        var surface = new android.view.Surface(texture);
        var network = context().getSystemService(android.net.ConnectivityManager.class);
        String host = network.getLinkProperties(network.getActiveNetwork()).getLinkAddresses().stream()
                .map(android.net.LinkAddress::getAddress).filter(java.net.Inet4Address.class::isInstance)
                .findFirst().orElseThrow().getHostAddress();
        try (var server = new Fixture(host, makeMp4(context(), 3))) {
            server.currentMp4 = makeMp4(context(), 6);
            if (embeddedAss) {
                try (var input = context().getAssets().open("exo-ass/sample-embedded.mkv")) {
                    var bytes = new java.io.ByteArrayOutputStream();
                    byte[] buffer = new byte[8192];
                    int count;
                    while ((count = input.read(buffer)) != -1) bytes.write(buffer, 0, count);
                    server.mp4 = server.currentMp4 = bytes.toByteArray();
                }
            }
            server.start();
            var site = new Site();
            site.setKey("subtitle-queue-" + UUID.randomUUID());
            site.setType(4);
            site.setApi(server.url("player-api"));
            sites.set(config, java.util.List.of(site));
            PreloadSetting.putNextEpisodePreload(true);
            PreloadSetting.putPreload(false);
            PlayerSetting.putAutoPlay(true);
            var current = PlaySpec.from(site.getKey(), server.currentPlaybackUrl(), new java.util.HashMap<>(), MediaMetadata.EMPTY);
            if (!embeddedAss) current.setSub(Sub.from(server.url("predecessor.srt")));
            String nextId = "subtitle-next-" + UUID.randomUUID();
            String raw = "{\"parse\":0,\"url\":" + org.json.JSONObject.quote(server.nextPlaybackUrl()) + "}";
            var prepared = new SiteApi.PreparedVodPlayer(site, 4, site.getKey(), site.getApi(), site.getExt(),
                    "direct", nextId, config.getCid(), site.getHeader(), config.getFlags(), android.os.SystemClock.elapsedRealtime(), raw);
            var result = SiteApi.prepareExoPlaylistResult(prepared, call -> {}, false);
            assertNotNull("fixture must have a verified transport candidate", result);
            var next = PlaySpec.from(result, nextId, MediaMetadata.EMPTY);
            if (!embeddedAss) next.setSub(Sub.from(server.url("successor.srt")));
            main(() -> {
                var instance = new ExoPlayerEngine(0, new Player.Listener() {
                    @Override public void onPlayerError(PlaybackException error) { failure.set(error); }
                    @Override public void onMediaItemTransition(MediaItem item, int reason) {
                        if (item != null && nextId.equals(item.mediaId) && reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) {
                            committed.set(engine.get().commitVodPlaylistItem(next, nextId));
                        }
                    }
                    @Override public void onCues(androidx.media3.common.text.CueGroup cues) {
                        cueEvents.add(currentId(player.get()) + ":" + cues.cues.stream().map(cue -> String.valueOf(cue.text)).toList());
                        System.out.println("ESP8_QUEUE_CUE " + cueEvents.get(cueEvents.size() - 1));
                        if (nextId.equals(currentId(player.get())) && cues.cues.stream().anyMatch(cue ->
                                "predecessor subtitle".contentEquals(cue.text == null ? "" : cue.text))) wrongCue.set(true);
                    }
                });
                engine.set(instance);
                var exo = (ExoPlayer) instance.getPlayer();
                player.set(exo);
                exo.setVideoSurface(surface);
                if (disableText) exo.setTrackSelectionParameters(exo.getTrackSelectionParameters().buildUpon()
                        .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build());
                exo.addAnalyticsListener(new AnalyticsListener() {
                    @Override public void onRenderedFirstFrame(EventTime time, Object output, long renderTimeMs) {
                        if (!time.timeline.isEmpty() && time.windowIndex < time.timeline.getWindowCount()
                                && nextId.equals(time.timeline.getWindow(time.windowIndex, new androidx.media3.common.Timeline.Window()).mediaItem.mediaId)) {
                            nextFrame.set(true);
                        }
                    }
                    @Override public void onLoadCompleted(EventTime time, LoadEventInfo load, MediaLoadData data) {
                        if (current.getKey().equals(currentId(exo)) && "/episode.mp4".equals(load.uri.getPath())) {
                            successorBytes.addAndGet(load.bytesLoaded);
                        }
                    }
                });
                instance.start(current, 0, true);
            });
            if (disableText) awaitPage(() -> player.get().getPlaybackState() == Player.STATE_READY, 8_000, "predecessor media must become ready with subtitles disabled");
            else awaitPage(() -> embeddedAss ? !player.get().getCurrentCues().cues.isEmpty()
                    : hasSubtitle(player.get(), "predecessor subtitle"), 8_000, "predecessor subtitle must actually display");
            if (embeddedAss) main(() -> {
                assertEquals("the current embedded ASS must own its attachment", 1, engine.get().getAssSession().diagnostics().fontCount());
                assertTrue(player.get().getCurrentMediaItem().localConfiguration.subtitleConfigurations.isEmpty());
            });
            if (disableText) {
                main(() -> player.get().setTrackSelectionParameters(player.get().getTrackSelectionParameters().buildUpon()
                        .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build()));
                awaitPage(() -> !player.get().getCurrentTracks().isTypeSelected(C.TRACK_TYPE_TEXT), 3_000, "text must be disabled");
            }
            main(() -> {
                player.get().pause();
                if (embeddedAss) player.get().seekTo(Math.max(0, player.get().getDuration() - 5_000));
            });
            if (embeddedAss) awaitPage(() -> player.get().getPlaybackState() == Player.STATE_READY, 5_000, "embedded predecessor seek must be ready");
            var eligible = new java.util.concurrent.atomic.AtomicBoolean();
            var queued = new java.util.concurrent.atomic.AtomicBoolean();
            main(() -> {
                eligible.set(player.get().getCurrentTracks().containsType(C.TRACK_TYPE_TEXT)
                        && player.get().getCurrentTracks().isTypeSelected(C.TRACK_TYPE_TEXT) != disableText);
                queued.set(engine.get().appendVodPlaylistItem(next, nextId));
            });
            assertTrue("current item must still advertise the subtitle track in this selection state", eligible.get());
            assertTrue("subtitle tracks must not reject the native successor", queued.get());
            awaitPage(() -> successorBytes.get() > 0 || embeddedAss && server.nextMediaBytes.get() > 0
                    && current.getKey().equals(currentId(player.get()))
                    && player.get().getTotalBufferedDuration() > player.get().getDuration() - player.get().getCurrentPosition() + 250,
                    8_000, "successor video samples must be buffered while the predecessor is still current");
            if (!disableText && !embeddedAss) {
                main(() -> {
                    assertTrue("preloading must not clear the predecessor subtitle", hasSubtitle(player.get(), "predecessor subtitle"));
                    if (!cancelCandidate) return;
                    engine.get().cancelVodPlaylistItem();
                    assertEquals(1, player.get().getMediaItemCount());
                    assertEquals(current.getKey(), currentId(player.get()));
                    assertTrue("cancelling the successor must preserve current cues", hasSubtitle(player.get(), "predecessor subtitle"));
                    assertTrue("a cancelled subtitle candidate can be queued again", engine.get().appendVodPlaylistItem(next, nextId));
                });
            }
            main(() -> {
                if (embeddedAss) {
                    assertEquals("preparing a successor cannot replace current attachment ownership", 1,
                            engine.get().getAssSession().diagnostics().fontCount());
                    player.get().seekTo(Math.max(0, player.get().getDuration() - 1_500));
                }
                player.get().play();
            });
            awaitPage(() -> committed.get() && nextFrame.get(), 16_000, "native AUTO handoff must render a successor frame");
            main(() -> {
                assertEquals(nextId, currentId(player.get()));
                assertEquals(1, player.get().getMediaItemCount());
                if (disableText) {
                    assertTrue(player.get().getCurrentCues().cues.isEmpty());
                    player.get().setTrackSelectionParameters(player.get().getTrackSelectionParameters().buildUpon()
                            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false).build());
                }
            });
            awaitPage(() -> embeddedAss ? !player.get().getCurrentCues().cues.isEmpty()
                    : hasSubtitle(player.get(), "successor subtitle"), 4_000, "successor subtitle must be available after handoff: " + cueEvents);
            if (embeddedAss) main(() -> {
                assertEquals("queued embedded ASS must receive its own fonts", 1, engine.get().getAssSession().diagnostics().fontCount());
                assertTrue("queued ASS samples must reach the same session", engine.get().getAssSession().diagnostics().packetCount() > 0);
            });
            assertFalse("the successor must not display predecessor cues", wrongCue.get());
            assertNull(failure.get());
            System.out.println("ESP8_SUBTITLE_HANDOFF disabled=" + disableText + " embeddedAss=" + embeddedAss + " mediaBytesBeforeAuto=" + successorBytes.get());
        } finally {
            main(() -> {
                if (engine.get() != null) engine.get().release();
                PreloadSetting.putNextEpisodePreload(preload);
                PreloadSetting.putPreload(disk);
                PlayerSetting.putAutoPlay(autoplay);
            });
            sites.set(config, previousSites);
            surface.release();
            texture.release();
        }
    }

    private static String currentId(Player player) {
        MediaItem item = player.getCurrentMediaItem();
        return item == null ? "" : item.mediaId;
    }

    private static boolean hasSubtitle(Player player, String expected) {
        return player.getCurrentCues().cues.stream().anyMatch(cue -> cue.text != null && expected.contentEquals(cue.text));
    }

    @Test public void productionExoEngineRendersMp4FirstFrameFromVerifiedStartup() throws Exception {
        var capturedEngine = new AtomicReference<com.fongmi.android.tv.player.engine.ExoPlayerEngine>();
        var failure = new AtomicReference<Throwable>();
        var firstFrame = new CountDownLatch(1);
        var texture = new android.graphics.SurfaceTexture(false);
        var surface = new android.view.Surface(texture);
        boolean previous = com.fongmi.android.tv.setting.PreloadSetting.isNextEpisodePreload();
        boolean disk = com.fongmi.android.tv.setting.PreloadSetting.isPreload();
        String writeKey = UUID.randomUUID().toString();
        try (var server = new Fixture(makeMp4(context()))) {
            server.etag = "\"production-exo-fixture\"";
            server.start();
            String url = server.url("episode.mp4");
            var spec = com.fongmi.android.tv.player.engine.PlaySpec.from("production-" + UUID.randomUUID(), url,
                    new java.util.HashMap<>(), androidx.media3.common.MediaMetadata.EMPTY).checkUa();
            main(() -> {
                com.fongmi.android.tv.setting.PreloadSetting.putNextEpisodePreload(true);
                com.fongmi.android.tv.setting.PreloadSetting.putPreload(false);
                var engine = new com.fongmi.android.tv.player.engine.ExoPlayerEngine(0, new Player.Listener() {
                    @Override public void onRenderedFirstFrame() { firstFrame.countDown(); }
                    @Override public void onPlayerError(PlaybackException error) {
                        failure.set(error);
                        firstFrame.countDown();
                    }
                });
                capturedEngine.set(engine);
                engine.getPlayer().setVideoSurface(surface);
            });
            MediaItem item = ExoUtil.getMediaItem(spec, 0);
            var cache = MediaSourceFactory.getCache();
            var request = new NextEpisodeRequest(url);
            var client = new okhttp3.OkHttpClient.Builder().addNetworkInterceptor(request::intercept).build();
            Map<String, String> headers = ExoUtil.extractHeaders(item);
            try {
                new NextEpisodeCache(cache, MediaSourceFactory.createNextEpisodeUpstream(client, headers), headers,
                        () -> true, writeKey).prefetch(item, false);
                int startupRequests = server.startRequests.get();
                assertTrue("startup was actually warmed", startupRequests > 0);
                assertNotNull(request.version());
                NextEpisodeCache.publishReady(NextEpisodeCache.identity(item.mediaId, url,
                        item.localConfiguration.mimeType), writeKey, request.deadline(), request.version());
                main(() -> capturedEngine.get().start(spec, 0, true));
                assertTrue("production Exo must render a first frame", firstFrame.await(15, TimeUnit.SECONDS));
                assertNull(failure.get());
                main(() -> {
                    var player = capturedEngine.get().getPlayer();
                    assertEquals(item.mediaId, player.getCurrentMediaItem().mediaId);
                    assertNotNull("production diagnostic context must still be attached",
                            player.getCurrentMediaItem().localConfiguration.tag);
                });
                assertEquals("the real launch did not reopen the cached start", startupRequests, server.startRequests.get());
                assertTrue("the real launch negotiated its suffix", server.conditionalRequests.get() > 0);
            } finally {
                main(() -> {
                    if (capturedEngine.get() != null) capturedEngine.getAndSet(null).release();
                    com.fongmi.android.tv.setting.PreloadSetting.putNextEpisodePreload(previous);
                    com.fongmi.android.tv.setting.PreloadSetting.putPreload(disk);
                });
                NextEpisodeCache.discardReady();
                for (String key : cache.getKeys()) {
                    if (key.startsWith("next-episode|" + writeKey + "|")) cache.removeResource(key);
                }
            }
        } finally {
            surface.release();
            texture.release();
        }
    }

    private void checkVersionedMp4(boolean replace) throws Exception {
        var dir = new File(context().getCacheDir(), "esp14-version-" + UUID.randomUUID());
        var db = new StandaloneDatabaseProvider(context());
        var cache = new SimpleCache(dir, new NoOpCacheEvictor(), db);
        byte[] original = makeMp4(context());
        try (var server = new Fixture(original)) {
            server.etag = "\"first\"";
            server.start();
            String url = server.url("episode.mp4");
            var item = new MediaItem.Builder().setUri(url).setMimeType(MimeTypes.VIDEO_MP4).setMediaId("versioned").build();
            var policy = new NextEpisodeRequest(url);
            var client = new okhttp3.OkHttpClient.Builder().addNetworkInterceptor(policy::intercept).build();
            String key = UUID.randomUUID().toString();
            new NextEpisodeCache(cache, MediaSourceFactory.createNextEpisodeUpstream(client, Map.of()),
                    Map.of(), () -> true, key).prefetch(item, false);
            NextEpisodeCache.publishReady(NextEpisodeCache.identity(item.mediaId, url, MimeTypes.VIDEO_MP4), key, policy.deadline(), policy.version());
            int startupRequests = server.startRequests.get();
            byte[] expected = original;
            if (replace) {
                expected = original.clone();
                expected[20] ^= 1;
                server.mp4 = expected;
                server.etag = "\"replacement\"";
            }
            var upstream = new OkHttpDataSource.Factory(new okhttp3.OkHttpClient());
            var source = MediaSourceFactory.createPlaybackCacheDataSource(cache, upstream, Map.of(), item).createDataSource();
            try {
                source.open(new DataSpec.Builder().setUri(url).build());
                var body = new java.io.ByteArrayOutputStream();
                byte[] buffer = new byte[8192];
                int count;
                while ((count = source.read(buffer, 0, buffer.length)) != -1) body.write(buffer, 0, count);
                org.junit.Assert.assertArrayEquals(expected, body.toByteArray());
            } finally {
                source.close();
            }
            assertEquals("one version-checked suffix request", 1, server.conditionalRequests.get());
            assertEquals("only mismatched media reopens at zero", startupRequests + (replace ? 1 : 0), server.startRequests.get());
            assertEquals("exact version sent in If-Range", "\"first\"", server.lastIfRange.get());
            long prefixLength = cache.getCachedLength(NextEpisodeCache.scopedKey(Map.of(), key)
                    .buildCacheKey(new DataSpec.Builder().setUri(url).build()), 0, MAX_BYTES);
            assertEquals("exact suffix bounds", "bytes=" + prefixLength + "-" + (original.length - 1),
                    server.lastConditionalRange.get());
            if (!replace) {
                try {
                    assertEquals(0, source.open(new DataSpec.Builder().setUri(url).setPosition(original.length).build()));
                    assertEquals(-1, source.read(new byte[1], 0, 1));
                } finally {
                    source.close();
                }
                org.junit.Assert.assertThrows(androidx.media3.datasource.DataSourceException.class,
                        () -> source.open(new DataSpec.Builder().setUri(url).setPosition(original.length + 1).build()));
                assertEquals("exact end does not contact the origin", 1, server.conditionalRequests.get());
                server.etag = "\"changed-after-open\"";
                try {
                    org.junit.Assert.assertThrows(IOException.class, () -> source.open(
                            new DataSpec.Builder().setUri(url).setPosition(512).build()));
                } finally {
                    source.close();
                }
                assertEquals("a later range cannot switch versions", startupRequests, server.startRequests.get());
            }
        } finally {
            cache.release();
            SimpleCache.delete(dir, db);
        }
    }

    private void checkDiskHandoff(boolean hls) throws Exception {
        var dir = new File(context().getCacheDir(), "esp14-disk-" + UUID.randomUUID());
        var db = new StandaloneDatabaseProvider(context());
        var cache = new SimpleCache(dir, new NoOpCacheEvictor(), db);
        try (var server = new Fixture(hls ? null : makeMp4(context()))) {
            server.start();
            String url = server.url(hls ? "vod.m3u8" : "episode.mp4");
            String resource = server.url(hls ? "start.aac" : "episode.mp4");
            String format = hls ? MimeTypes.APPLICATION_M3U8 : MimeTypes.VIDEO_MP4;
            Map<String, String> headers = Map.of("X-Episode", "one");
            var item = new MediaItem.Builder().setUri(url).setMimeType(format).setMediaId("series").build();
            var policy = new NextEpisodeRequest();
            var client = new okhttp3.OkHttpClient.Builder().addNetworkInterceptor(policy::intercept).build();
            String writeKey = UUID.randomUUID().toString();
            new NextEpisodeCache(cache, MediaSourceFactory.createNextEpisodeUpstream(client, headers),
                    headers, () -> true, writeKey).prefetch(item, hls);
            NextEpisodeCache.publishReady(NextEpisodeCache.identity(item.mediaId, url, format), writeKey, policy.deadline());
            int requests = server.startRequests.get();
            assertTrue("prefetch actually fetched the startup", requests > 0);
            assertEquals(256, readStartup(cache, headers, item, resource).length);
            assertEquals("HLS complete segment reuses data but MP4 needs a version", requests + (hls ? 0 : 1), server.startRequests.get());
            readStartup(cache, Map.of("X-Episode", "two"), item, resource);
            readStartup(cache, headers, item.buildUpon().setUri(url + "?new=parent").build(), resource);
            assertEquals("different headers or parent must fetch upstream", requests + (hls ? 2 : 3), server.startRequests.get());
            if (!hls) {
                readStartup(cache, headers, item, resource, androidx.media3.common.C.LENGTH_UNSET);
                assertEquals("an unversioned MP4 request must not splice a partial prefix", requests + 4, server.startRequests.get());
            } else {
                readStartup(cache, headers, item, resource, androidx.media3.common.C.LENGTH_UNSET);
                assertEquals("a complete HLS segment can be read without opening upstream", requests + 2, server.startRequests.get());
            }
        } finally {
            cache.release();
            SimpleCache.delete(dir, db);
        }
    }

    private byte[] readStartup(SimpleCache cache, Map<String, String> headers, MediaItem item, String url) throws IOException {
        return readStartup(cache, headers, item, url, 256);
    }

    private byte[] readStartup(SimpleCache cache, Map<String, String> headers, MediaItem item, String url, long length) throws IOException {
        var upstream = new OkHttpDataSource.Factory(new okhttp3.OkHttpClient()).setDefaultRequestProperties(headers);
        DataSource source = MediaSourceFactory.createPlaybackCacheDataSource(cache, upstream, headers, item).createDataSource();
        try {
            source.open(new DataSpec.Builder().setUri(url).setLength(length).build());
            byte[] bytes = new byte[256];
            int offset = 0;
            while (offset < bytes.length) {
                int read = source.read(bytes, offset, bytes.length - offset);
                if (read == -1) break;
                offset += read;
            }
            return java.util.Arrays.copyOf(bytes, offset);
        } finally {
            source.close();
        }
    }

    private void handoff(boolean hls) throws Exception {
        var io = new TransferEvents();
        try (var upstream = new Fixture(hls ? null : makeMp4(context())); var session = new Session(io)) {
            upstream.start();
            var item = new MediaItem.Builder().setUri(upstream.url(hls ? "vod.m3u8" : "episode.mp4"))
                    .setMimeType(hls ? MimeTypes.APPLICATION_M3U8 : MimeTypes.VIDEO_MP4).build();
            main(() -> session.preload(item));
            assertTrue("preload completion", session.prepared.await(15, TimeUnit.SECONDS));
            assertNull(session.error.get());
            int bytes = io.bytes.get();
            assertTrue("actual startup bytes must have arrived", bytes > 0 && bytes <= MAX_BYTES);
            int initialRequests = upstream.startRequests.get();
            assertTrue("startup resource must have been requested during preload", initialRequests > 0);
            main(() -> {
                MediaSource cached = session.manager.getMediaSource(item);
                assertNotNull(cached);
                assertNull(session.manager.getMediaSource(item.buildUpon().setMediaId("different").build()));
                session.player.setMediaSource(cached, 0);
                session.player.prepare();
            });
            assertTrue("the actual ExoPlayer must become ready", session.ready.await(10, TimeUnit.SECONDS));
            assertNull(session.error.get());
            assertEquals("no second startup HTTP request during handoff", initialRequests, upstream.startRequests.get());
            System.out.println("ESP14_HANDOFF " + (hls ? "HLS" : "MP4") + " bytes=" + bytes + " startupRequests=" + initialRequests);
        }
    }

    private static Context context() {
        return InstrumentationRegistry.getInstrumentation().getTargetContext();
    }

    private static void main(Runnable action) {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(action);
    }

    private static final class Session implements AutoCloseable {
        final CountDownLatch prepared = new CountDownLatch(1);
        final CountDownLatch ready = new CountDownLatch(1);
        final AtomicReference<Throwable> error = new AtomicReference<>();
        DefaultPreloadManager manager;
        ExoPlayer player;

        Session(TransferEvents io) {
            main(() -> {
                var http = new DefaultHttpDataSource.Factory().setTransferListener(io)
                        .setConnectTimeoutMs(2_000).setReadTimeoutMs(2_000);
                var builder = new DefaultPreloadManager.Builder(context(), ignored ->
                        DefaultPreloadManager.PreloadStatus.specifiedRangeLoaded(0, 5_000))
                        .setMediaSourceFactory(new DefaultMediaSourceFactory(http));
                manager = builder.build();
                manager.addListener(new PreloadManagerListener() {
                    @Override public void onCompleted(MediaItem item) { prepared.countDown(); }
                    @Override public void onError(PreloadException failure) {
                        error.set(failure);
                        prepared.countDown();
                    }
                });
                player = builder.buildExoPlayer();
                player.addListener(new Player.Listener() {
                    @Override public void onPlaybackStateChanged(int state) {
                        if (state == Player.STATE_READY) ready.countDown();
                    }
                    @Override public void onPlayerError(PlaybackException failure) {
                        error.set(failure);
                        ready.countDown();
                    }
                });
            });
        }

        void preload(MediaItem item) {
            manager.add(item, 0);
            manager.invalidate();
        }

        @Override public void close() {
            main(() -> {
                manager.release();
                player.release();
            });
        }
    }

    private static final class TransferEvents implements TransferListener {
        final AtomicInteger bytes = new AtomicInteger();
        final CountDownLatch started = new CountDownLatch(1);
        final CountDownLatch ended = new CountDownLatch(1);

        @Override public void onTransferInitializing(DataSource source, DataSpec spec, boolean network) { }
        @Override public void onTransferStart(DataSource source, DataSpec spec, boolean network) { started.countDown(); }
        @Override public void onBytesTransferred(DataSource source, DataSpec spec, boolean network, int count) { bytes.addAndGet(count); }
        @Override public void onTransferEnd(DataSource source, DataSpec spec, boolean network) { ended.countDown(); }
    }

    private static final class Fixture extends NanoHTTPD implements AutoCloseable {
        private static final String VOD = "#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:3\n#EXT-X-PLAYLIST-TYPE:VOD\n#EXTINF:3,\nstart.aac\n#EXTINF:3,\nlast.aac\n#EXT-X-ENDLIST\n";
        private final String host;
        volatile byte[] mp4;
        volatile byte[] currentMp4;
        volatile byte[] nextTransportStream;
        volatile String catalog;
        volatile boolean pythonFixture;
        volatile boolean typeFourFixture;
        volatile boolean sidecars;
        volatile boolean extensionless;
        final AtomicInteger extensionlessProbes = new AtomicInteger();
        final AtomicInteger extensionlessMediaStarts = new AtomicInteger();
        volatile boolean rejectFirstPythonResult;
        final AtomicInteger refusedProxyRequests = new AtomicInteger();
        final AtomicInteger nextResolutions = new AtomicInteger();
        volatile java.util.concurrent.CountDownLatch tailResolveGate;
        volatile long resolveDelayMs = 1_250;
        static final byte[] AES_KEY = "queue-test-key!!".getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        final AtomicInteger masterGets = new AtomicInteger();
        final AtomicInteger aesKeyGets = new AtomicInteger();
        final AtomicInteger aesSegmentGets = new AtomicInteger();
        volatile byte[] encryptedSegment;
        volatile String etag;
        final AtomicInteger conditionalRequests = new AtomicInteger();
        final AtomicReference<String> lastConditionalRange = new AtomicReference<>();
        final AtomicReference<String> lastIfRange = new AtomicReference<>();
        private final byte[] aac = makeAac();
        final AtomicInteger startRequests = new AtomicInteger();
        volatile String publicNext;

        String currentPlaybackUrl() { return url(extensionless ? "download-current?sign=c|d" : "current.mp4"); }

        String nextPlaybackUrl() { return publicNext != null ? publicNext : url("episode.mp4"); }
        String sidecarDanmaku(boolean next) { return url(next ? "next-danmaku.xml" : "current-danmaku.xml"); }
        final AtomicInteger currentRequests = new AtomicInteger();
        final AtomicInteger predecessorSubRequests = new AtomicInteger();
        final AtomicInteger successorSubRequests = new AtomicInteger();
        final java.util.concurrent.atomic.AtomicLong nextMediaBytes = new java.util.concurrent.atomic.AtomicLong();
        boolean large;
        boolean truncateFirst;
        boolean splitRanges;

        Fixture(byte[] mp4) { this("127.0.0.1", mp4); }

        Fixture(String host, byte[] mp4) { super(host, 0); this.host = host; this.mp4 = mp4; }

        String url(String name) { return "http://" + host + ":" + getListeningPort() + "/" + name; }

        @Override public Response serve(IHTTPSession request) {
            String uri = request.getUri();
            if (typeFourFixture && uri.equals("/player-api")) {
                String play = request.getParms().get("play");
                if (play == null) return newFixedLengthResponse(Response.Status.OK, "application/json", catalog);
                if ("opaque-next".equals(play)) nextResolutions.incrementAndGet();
                boolean next = "opaque-next".equals(play);
                String media = next ? publicNext : currentPlaybackUrl();
                String sidecar = !sidecars ? "" : ",\"subs\":[{\"name\":\"English\",\"lang\":\"en\",\"format\":\"application/x-subrip\",\"url\":"
                        + org.json.JSONObject.quote(url(next ? "successor.srt" : "predecessor.srt")) + "}],\"danmaku\":[{\"url\":"
                        + org.json.JSONObject.quote(sidecarDanmaku(next)) + "}]";
                return newFixedLengthResponse(Response.Status.OK, "application/json",
                        "{\"parse\":0,\"url\":" + org.json.JSONObject.quote(media) + sidecar + "}");
            }
            if (uri.equals("/predecessor.srt") || uri.equals("/successor.srt")) {
                (uri.equals("/predecessor.srt") ? predecessorSubRequests : successorSubRequests).incrementAndGet();
                String text = uri.equals("/predecessor.srt") ? "predecessor" : "successor";
                StringBuilder subtitles = new StringBuilder();
                for (int cue = 0; cue < 10; cue++) {
                    int start = cue * 2;
                    subtitles.append(cue + 1).append("\n").append(String.format(java.util.Locale.US,
                            "00:00:%02d,000 --> 00:00:%02d,900\n", start, start + 1))
                            .append(text).append(" subtitle\n\n");
                }
                return newFixedLengthResponse(Response.Status.OK, "application/x-subrip", subtitles.toString());
            }
            if (uri.equals("/current-danmaku.xml") || uri.equals("/next-danmaku.xml"))
                return newFixedLengthResponse(Response.Status.OK, "text/xml", "<i><d p=\"0.2,1,25,16777215,0,0,fixture,1\">episode test</d></i>");
            boolean isCurrent = uri.equals("/current.mp4") || uri.equals("/download-current");
            if (isCurrent) currentRequests.incrementAndGet();
            if (encryptedSegment != null && uri.equals("/download-list")) {
                if (!"a|b".equals(request.getParms().get("sign"))) return newFixedLengthResponse(Response.Status.FORBIDDEN, MIME_PLAINTEXT, "");
                masterGets.incrementAndGet();
                return newFixedLengthResponse(Response.Status.OK, "application/octet-stream",
                        "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=700000\nencrypted.m3u8\n#EXT-X-STREAM-INF:BANDWIDTH=900000\nencrypted-high.m3u8\n");
            }
            if (encryptedSegment != null && uri.equals("/single-variant.m3u8")) {
                if (request.getMethod() == Method.GET) masterGets.incrementAndGet();
                return newFixedLengthResponse(Response.Status.OK, "application/vnd.apple.mpegurl",
                        "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=700000\nencrypted.m3u8\n");
            }
            if (encryptedSegment != null && (uri.equals("/encrypted.m3u8") || uri.equals("/encrypted-high.m3u8"))) {
                String playlist = "#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:5\n#EXT-X-PLAYLIST-TYPE:VOD\n"
                        + "#EXT-X-KEY:METHOD=AES-128,URI=\"" + url("cipher.key") + "\",IV=0x00000000000000000000000000000000\n"
                        + "#EXTINF:5.0,\nmedia0.ts\n#EXT-X-DISCONTINUITY\n#EXTINF:5.0,\nmedia1.ts\n#EXT-X-ENDLIST\n";
                return newFixedLengthResponse(Response.Status.OK, "application/vnd.apple.mpegurl", playlist);
            }
            if (encryptedSegment != null && uri.equals("/cipher.key")) {
                if (request.getMethod() == Method.GET) aesKeyGets.incrementAndGet();
                return newFixedLengthResponse(Response.Status.OK, "application/octet-stream", new ByteArrayInputStream(AES_KEY), AES_KEY.length);
            }
            if (encryptedSegment != null && (uri.equals("/media0.ts") || uri.equals("/media1.ts"))) {
                if (request.getMethod() == Method.GET) aesSegmentGets.incrementAndGet();
                return newFixedLengthResponse(Response.Status.OK, "video/mp2t", new ByteArrayInputStream(encryptedSegment), encryptedSegment.length);
            }
            if (uri.equals("/catalog") && catalog != null) return newFixedLengthResponse(Response.Status.OK, "application/json", catalog);
            if (pythonFixture && uri.equals("/fixture.py")) {
                return newFixedLengthResponse(Response.Status.OK, "text/plain", "import json\nimport urllib.request\n"
                        + "class Spider:\n"
                        + "    def getDependence(self): return []\n"
                        + "    def init(self, extend): pass\n"
                        + "    def detailContent(self, ids):\n"
                        + "        with urllib.request.urlopen('" + url("catalog") + "') as r: return json.load(r)\n"
                        + "    def playerContent(self, flag, episode, vip):\n"
                        + "        if episode.endswith('/episode.mp4'):\n"
                        + "            with urllib.request.urlopen('" + url("resolve-python") + "') as r: episode = r.read().decode()\n"
                        + "        return {'url': episode, 'parse': 0}\n");
            }
            if (pythonFixture && uri.equals("/resolve-python")) {
                int count = nextResolutions.incrementAndGet();
                if (tailResolveGate == null) android.os.SystemClock.sleep(resolveDelayMs);
                else {
                    try { tailResolveGate.await(20, java.util.concurrent.TimeUnit.SECONDS); }
                    catch (InterruptedException e) { Thread.currentThread().interrupt(); }
                }
                return newFixedLengthResponse(Response.Status.OK, "text/plain",
                        publicNext != null ? publicNext : url(rejectFirstPythonResult && count == 1 ? "refused.mp4" : "episode.mp4"));
            }
            if (rejectFirstPythonResult && uri.equals("/refused.mp4")) {
                var redirect = newFixedLengthResponse(Response.Status.REDIRECT, MIME_PLAINTEXT, "");
                redirect.addHeader("Location", "/proxy.mp4");
                return redirect;
            }
            if (rejectFirstPythonResult && uri.equals("/proxy.mp4")) refusedProxyRequests.incrementAndGet();
            if (uri.equals("/vod.m3u8")) {
                String playlist = splitRanges ? "#EXTM3U\n#EXT-X-VERSION:4\n#EXT-X-TARGETDURATION:3\n"
                        + "#EXT-X-PLAYLIST-TYPE:VOD\n#EXTINF:3,\n#EXT-X-BYTERANGE:512@0\nstart.aac\n"
                        + "#EXTINF:3,\n#EXT-X-BYTERANGE:512@256\nstart.aac\n#EXT-X-ENDLIST\n" : VOD;
                var manifest = newFixedLengthResponse(Response.Status.OK, "application/vnd.apple.mpegurl", playlist);
                manifest.addHeader("Cache-Control", "public, max-age=120");
                return manifest;
            }
            if (uri.equals("/slow.mp4")) {
                return newFixedLengthResponse(Response.Status.OK, "video/mp4", new ByteArrayInputStream(new byte[64 * 1024]) {
                    @Override public synchronized int read(byte[] bytes, int offset, int count) {
                        android.os.SystemClock.sleep(80);
                        return super.read(bytes, offset, Math.min(256, count));
                    }
                }, 64 * 1024);
            }
            boolean signedNext = uri.equals("/download-next") || uri.equals("/download-next.mpd");
            byte[] bytes = large && uri.equals("/start.aac") ? new byte[MAX_BYTES + 8000]
                    : uri.endsWith(".aac") ? aac : isCurrent ? currentMp4
                    : signedNext && nextTransportStream != null ? nextTransportStream : mp4;
            if (bytes == null) return newFixedLengthResponse(Response.Status.NOT_FOUND, MIME_PLAINTEXT, "");
            String ifMatch = request.getHeaders().get("if-match");
            if (ifMatch != null) {
                conditionalRequests.incrementAndGet();
                lastConditionalRange.set(request.getHeaders().get("range"));
                lastIfRange.set(request.getHeaders().get("if-range"));
                if (!ifMatch.equals(etag)) return newFixedLengthResponse(Response.Status.PRECONDITION_FAILED, MIME_PLAINTEXT, "changed");
            }
            String range = request.getHeaders().get("range");
            if (signedNext) {
                if (!"a|b".equals(request.getParms().get("sign"))) return newFixedLengthResponse(Response.Status.FORBIDDEN, MIME_PLAINTEXT, "");
                if ("bytes=0-65535".equals(range)) extensionlessProbes.incrementAndGet();
                else extensionlessMediaStarts.incrementAndGet();
            }
            int first = 0;
            int last = bytes.length - 1;
            if (range != null) {
                String[] bounds = range.substring(6).split("-", -1);
                first = Integer.parseInt(bounds[0]);
                if (!bounds[1].isEmpty()) last = Math.min(last, Integer.parseInt(bounds[1]));
            }
            if (first > last) return newFixedLengthResponse(Response.Status.RANGE_NOT_SATISFIABLE, MIME_PLAINTEXT, "");
            if (uri.equals("/start.aac") || uri.equals("/episode.mp4") && first == 0) startRequests.incrementAndGet();
            int length = last - first + 1;
            if (truncateFirst && uri.equals("/start.aac") && first == 0) {
                Response partial = newFixedLengthResponse(Response.Status.OK, "audio/aac",
                        new ByteArrayInputStream(bytes, 0, 256), length);
                partial.closeConnection(true);
                return partial;
            }
            var body = new ByteArrayInputStream(bytes, first, length) {
                @Override public synchronized int read(byte[] target, int offset, int count) {
                    int read = super.read(target, offset, count);
                    if (read > 0 && uri.equals("/episode.mp4")) nextMediaBytes.addAndGet(read);
                    return read;
                }
            };
            Response response = newFixedLengthResponse(range == null ? Response.Status.OK : Response.Status.PARTIAL_CONTENT,
                    bytes == aac ? "audio/aac" : "video/mp4", body, length);
            if (range != null) response.addHeader("Content-Range", "bytes " + first + "-" + last + "/" + bytes.length);
            if (etag != null) response.addHeader("ETag", etag);
            response.addHeader("Accept-Ranges", "bytes");
            response.addHeader("Cache-Control", "public, max-age=120");
            return response;
        }

        @Override public void close() { stop(); }

        private static byte[] makeAac() {
            byte[] frame = {(byte) 0xff, (byte) 0xf1, 0x50, (byte) 0x80, 0x01, (byte) 0xbf, (byte) 0xfc, 0x21, 0x10, 0x04, 0x60, (byte) 0x8c, 0x1c};
            byte[] data = new byte[130 * frame.length];
            for (int offset = 0; offset < data.length; offset += frame.length) System.arraycopy(frame, 0, data, offset, frame.length);
            return data;
        }
    }

    private static byte[] makeMp4(Context context) throws IOException {
        return makeMp4(context, 4);
    }

    private static byte[] makeMp4(Context context, int passes) throws IOException {
        File input = File.createTempFile("esp14-source", ".mkv", context.getCacheDir());
        File output = File.createTempFile("esp14-sample", ".mp4", context.getCacheDir());
        var extractor = new MediaExtractor();
        try {
            try (var asset = context.getAssets().open("exo-ass/sample-embedded.mkv")) {
                Files.copy(asset, input.toPath(), StandardCopyOption.REPLACE_EXISTING);
            }
            extractor.setDataSource(input.getPath());
            int video = 0;
            while (video < extractor.getTrackCount()
                    && !extractor.getTrackFormat(video).getString(MediaFormat.KEY_MIME).startsWith("video/")) video++;
            assertTrue(video < extractor.getTrackCount());
            extractor.selectTrack(video);
            var muxer = new MediaMuxer(output.getPath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            try {
                int track = muxer.addTrack(extractor.getTrackFormat(video));
                muxer.start();
                var data = ByteBuffer.allocate(1024 * 1024);
                var sample = new MediaCodec.BufferInfo();
                for (int pass = 0; pass < passes; pass++) {
                    extractor.seekTo(0, MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
                    while (extractor.getSampleTime() >= 0 && extractor.getSampleTime() < 600_000) {
                        data.clear();
                        int count = extractor.readSampleData(data, 0);
                        if (count < 0) break;
                        sample.set(0, count, pass * 2_000_000L + extractor.getSampleTime(),
                                extractor.getSampleFlags() & MediaExtractor.SAMPLE_FLAG_SYNC);
                        muxer.writeSampleData(track, data, sample);
                        extractor.advance();
                    }
                }
                muxer.stop();
            } finally {
                muxer.release();
            }
            return Files.readAllBytes(output.toPath());
        } finally {
            extractor.release();
            input.delete();
            output.delete();
        }
    }
}
