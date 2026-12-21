package com.fongmi.android.tv.player.exo;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.datasource.ByteArrayDataSource;
import androidx.media3.datasource.DataSpec;
import androidx.media3.exoplayer.hls.HlsDataSourceFactory;
import androidx.media3.exoplayer.hls.HlsMediaSource;
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy;

import androidx.media3.datasource.HttpDataSource;
import androidx.media3.datasource.cache.Cache;
import androidx.media3.datasource.okhttp.OkHttpDataSource;

import org.junit.Test;
import org.junit.After;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import okhttp3.Call;
import fi.iki.elonen.NanoHTTPD;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = MediaSourceFactoryIsolationTest.TestApp.class)
public class MediaSourceFactoryIsolationTest {

    @After
    public void releasePlaybackCache() throws Exception {
        var release = MediaSourceFactory.class.getDeclaredMethod("releaseCacheLocked", String.class);
        release.setAccessible(true);
        release.invoke(null, "source-isolation-test");
    }

    @Test
    public void ordinaryHlsUsesDolbyVisionExtractionWithoutLosingManifestRetries() throws Exception {
        var factory = new MediaSourceFactory(new ExoDolbyVisionPlaybackState());
        var item = new MediaItem.Builder().setUri("https://example.test/master.m3u8").build();
        var source = (HlsMediaSource) factory.createMediaSource(item);

        assertTrue("ordinary HLS must reach the P7 extractor, not the default HLS factory",
                value(source, "extractorFactory") instanceof DolbyVisionHlsExtractorFactory);
        var policy = (LoadErrorHandlingPolicy) value(source, "loadErrorHandlingPolicy");
        assertTrue("DV HLS must preserve the live empty-manifest recovery window",
                policy.getMinimumLoadableRetryCount(C.DATA_TYPE_MANIFEST) >= 8);
    }

    @Test
    public void dolbyVisionHlsFactoryPreservesManifestRecoveryPolicy() throws Exception {
        var factory = new MediaSourceFactory(new ExoDolbyVisionPlaybackState());
        var item = new MediaItem.Builder().setUri("https://example.test/master.m3u8").build();
        var create = MediaSourceFactory.class.getDeclaredMethod("createDolbyVisionHlsMediaSource",
                androidx.media3.datasource.DataSource.Factory.class, MediaItem.class);
        create.setAccessible(true);
        var source = (HlsMediaSource) create.invoke(factory,
                (androidx.media3.datasource.DataSource.Factory) () -> new ByteArrayDataSource(new byte[0]), item);
        var policy = (LoadErrorHandlingPolicy) value(source, "loadErrorHandlingPolicy");

        assertTrue("new HLS factory must not silently use the shorter default retry policy",
                policy.getMinimumLoadableRetryCount(C.DATA_TYPE_MANIFEST) >= 8);
    }

    private static Object value(Object target, String name) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.get(target);
    }

    public static class TestApp extends com.fongmi.android.tv.App {
        @Override public void onCreate() { com.github.catvod.Init.set(this); }
    }

    @Test
    public void ordinaryHlsKeepsEachItemsHeadersAfterAnotherSourceIsCreated() throws Exception {
        var seen = new java.util.concurrent.LinkedBlockingQueue<Map<String, String>>();
        NanoHTTPD server = new NanoHTTPD("127.0.0.1", 0) {
            @Override public Response serve(IHTTPSession session) {
                seen.add(new LinkedHashMap<>(session.getHeaders()));
                return newFixedLengthResponse(Response.Status.OK, "application/vnd.apple.mpegurl",
                        "#EXTM3U\n#EXT-X-ENDLIST\n");
            }
        };
        server.start(NanoHTTPD.SOCKET_READ_TIMEOUT, true);
        try {
            String url = "http://127.0.0.1:" + server.getListeningPort() + "/master.m3u8";
            var factory = new MediaSourceFactory(new ExoDolbyVisionPlaybackState());
            var first = (HlsMediaSource) factory.createMediaSource(hlsItem(url, "first"));
            var second = (HlsMediaSource) factory.createMediaSource(hlsItem(url, "second"));
            for (var source : new HlsMediaSource[]{first, second}) {
                var data = ((HlsDataSourceFactory) value(source, "dataSourceFactory"))
                        .createDataSource(C.DATA_TYPE_MANIFEST);
                try {
                    data.open(new DataSpec.Builder().setUri(url).build());
                    while (data.read(new byte[256], 0, 256) != C.RESULT_END_OF_INPUT) {}
                } finally { data.close(); }
            }
            var firstHeaders = seen.poll(5, java.util.concurrent.TimeUnit.SECONDS);
            var secondHeaders = seen.poll(5, java.util.concurrent.TimeUnit.SECONDS);
            org.junit.Assert.assertNotNull(firstHeaders);
            org.junit.Assert.assertNotNull(secondHeaders);
            assertEquals("sid=first", firstHeaders.get("cookie"));
            assertEquals("https://first.example.test/", firstHeaders.get("referer"));
            assertEquals("First UA", firstHeaders.get("user-agent"));
            assertEquals("sid=second", secondHeaders.get("cookie"));
            assertEquals("https://second.example.test/", secondHeaders.get("referer"));
            assertEquals("Second UA", secondHeaders.get("user-agent"));
        } finally { server.stop(); }
    }

    private static MediaItem hlsItem(String url, String id) {
        var extras = new android.os.Bundle();
        extras.putString("Cookie", "sid=" + id);
        extras.putString("Referer", "https://" + id + ".example.test/");
        extras.putString("User-Agent", id.equals("first") ? "First UA" : "Second UA");
        return new MediaItem.Builder().setUri(url).setRequestMetadata(
                new MediaItem.RequestMetadata.Builder().setExtras(extras).build()).build();
    }

    @Test
    public void itemFactories_keepHeadersAndUserAgentSnapshotsWithoutReplacingClient() throws Exception {
        Call.Factory client = request -> { throw new AssertionError("No network expected"); };
        Map<String, String> firstHeaders = new LinkedHashMap<>();
        firstHeaders.put("Cookie", "sid=first");
        firstHeaders.put("Referer", "https://example.test/first");
        firstHeaders.put("Authorization", "Bearer first");
        firstHeaders.put("user-agent", " First UA ");
        OkHttpDataSource.Factory first = MediaSourceFactory.createHttpDataSourceFactory(client, firstHeaders);
        OkHttpDataSource.Factory second = MediaSourceFactory.createHttpDataSourceFactory(client,
                Map.of("Cookie", "sid=second", "Referer", "https://example.test/second",
                        "Authorization", "Bearer second", "User-Agent", "Second UA"));
        firstHeaders.put("Cookie", "sid=mutated");

        assertEquals("sid=first", headers(first).get("Cookie"));
        assertEquals("https://example.test/first", headers(first).get("Referer"));
        assertEquals("Bearer first", headers(first).get("Authorization"));
        assertEquals("First UA", field(first, "userAgent"));
        assertFalse(headers(first).containsKey("user-agent"));
        assertEquals("sid=second", headers(second).get("Cookie"));
        assertEquals("Second UA", field(second, "userAgent"));
        // Do not substitute a NO_COOKIES client, drop the proxy or alter redirect handling.
        assertSame(client, field(first, "callFactory"));
        assertSame(client, field(second, "callFactory"));
        assertEquals(" First UA ", firstHeaders.get("user-agent"));
    }

    @Test
    public void absentOrBlankUserAgent_preservesUnderlyingClientDefault() throws Exception {
        Call.Factory client = request -> { throw new AssertionError("No network expected"); };
        OkHttpDataSource.Factory factory = MediaSourceFactory.createHttpDataSourceFactory(
                client, Map.of("USER-AGENT", " "));

        assertNull(field(factory, "userAgent"));
        assertEquals(Map.of(), headers(factory));
    }

    @Test
    public void preloadAndForeground_shareIdentityAndKeepCredentialScopesDistinct() {
        AtomicReference<String> accessedKey = new AtomicReference<>();
        AtomicBoolean released = new AtomicBoolean();
        String url = "https://example.test/segment.ts";
        Map<String, String> headers = new LinkedHashMap<>(Map.of("Authorization", "Bearer first"));
        String expected = MediaSourceFactory.cacheKey(headers, url);
        Cache delegate = recordingCache(accessedKey, released, Set.of(expected, "unrelated"));
        Cache first = MediaSourceFactory.scopedCache(delegate, headers);
        Cache second = MediaSourceFactory.scopedCache(delegate, Map.of("Authorization", "Bearer second"));
        headers.put("Authorization", "Bearer mutated");

        first.isCached(url, 0, 1);
        assertEquals(expected, accessedKey.get());
        assertEquals(Set.of(url), first.getKeys());
        second.isCached(url, 0, 1);
        assertNotEquals(expected, accessedKey.get());
        first.release();
        assertFalse(released.get());
    }

    @Test
    public void preloadWithoutHeaders_keepsLegacyCacheKeysAndEnumeration() {
        AtomicReference<String> accessedKey = new AtomicReference<>();
        String url = "https://example.test/video.mp4";
        Cache delegate = recordingCache(accessedKey, new AtomicBoolean(), Set.of(url));
        Cache scoped = MediaSourceFactory.scopedCache(delegate, Map.of());

        scoped.isCached(url, 0, 1);
        assertEquals(url, accessedKey.get());
        assertEquals(Set.of(url), scoped.getKeys());
        assertEquals(MediaSourceFactory.cacheKey(Map.of(), url), accessedKey.get());
    }

    private static Cache recordingCache(
            AtomicReference<String> key, AtomicBoolean released, Set<String> keys) {
        return (Cache) Proxy.newProxyInstance(Cache.class.getClassLoader(), new Class<?>[] {Cache.class},
                (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "isCached":
                            key.set((String) args[0]);
                            return keys.contains(key.get());
                        case "getKeys":
                            return keys;
                        case "release":
                            released.set(true);
                            return null;
                        default:
                            throw new AssertionError("Unexpected cache operation: " + method.getName());
                    }
                });
    }

    private static Map<String, String> headers(OkHttpDataSource.Factory factory) throws Exception {
        return ((HttpDataSource.RequestProperties) field(factory, "defaultRequestProperties")).getSnapshot();
    }

    private static Object field(OkHttpDataSource.Factory factory, String name) throws Exception {
        Field field = OkHttpDataSource.Factory.class.getDeclaredField(name);
        field.setAccessible(true);
        return field.get(factory);
    }
}
