package com.fongmi.android.tv.player.media;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import android.content.Context;
import android.graphics.Bitmap;
import android.net.Uri;

import androidx.annotation.NonNull;
import androidx.media3.common.util.BitmapLoader;
import androidx.media3.session.CacheBitmapLoader;

import com.fongmi.android.tv.App;
import com.google.common.util.concurrent.Futures;
import com.google.common.util.concurrent.ListenableFuture;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.io.ByteArrayOutputStream;
import java.net.Proxy;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import okhttp3.Call;
import okhttp3.Headers;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import okio.Buffer;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = ArtworkBitmapLoaderTest.TestApp.class)
public class ArtworkBitmapLoaderTest {
    public static class TestApp extends App {
        @Override public void onCreate() { }
    }

    private Context context;
    private OkHttpClient client;
    private MockWebServer server;
    private byte[] samplePng;
    private Bitmap decodedBitmap;
    private AtomicReference<Uri> delegatedUri;
    private AtomicReference<byte[]> decodedBytes;
    private BitmapLoader stubDecoder;

    @Before
    public void setUp() throws Exception {
        context = RuntimeEnvironment.getApplication();
        client = new OkHttpClient.Builder().proxy(Proxy.NO_PROXY).callTimeout(5, TimeUnit.SECONDS).build();
        server = new MockWebServer();
        server.start();
        Bitmap raw = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        raw.compress(Bitmap.CompressFormat.PNG, 100, out);
        samplePng = out.toByteArray();
        decodedBitmap = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888);
        delegatedUri = new AtomicReference<>();
        decodedBytes = new AtomicReference<>();
        stubDecoder = new BitmapLoader() {
            @Override public boolean supportsMimeType(@NonNull String mimeType) { return "image/png".equals(mimeType); }
            @NonNull @Override public ListenableFuture<Bitmap> decodeBitmap(@NonNull byte[] data) {
                decodedBytes.set(data);
                return Futures.immediateFuture(decodedBitmap);
            }
            @NonNull @Override public ListenableFuture<Bitmap> loadBitmap(@NonNull Uri uri) {
                delegatedUri.set(uri);
                return Futures.immediateFuture(decodedBitmap);
            }
        };
    }

    @After
    public void tearDown() throws Exception {
        server.shutdown();
        client.connectionPool().evictAll();
        client.dispatcher().executorService().shutdownNow();
    }

    private Call newCall(String url, Map<String, String> headers) {
        return client.newCall(new Request.Builder().url(url).headers(Headers.of(headers)).build());
    }

    @Test
    public void stripsHeaderDirectivesAndSendsRefererCookieUaAndCustomHeaders() throws Exception {
        server.enqueue(new MockResponse().setResponseCode(200).setBody(new Buffer().write(samplePng)));
        ArtworkBitmapLoader loader = new ArtworkBitmapLoader(context, stubDecoder, this::newCall, ArtworkBitmapLoader.MAX_ARTWORK_BYTES);
        String rawUri = server.url("/catalog/covers/card.png")
                + "@Referer=https://vod.test/@Cookie=sid=42@User-Agent=WebHTV-Test/1.0@Headers={\"X-Token\":\"abc\"}";
        Bitmap bitmap = loader.loadBitmap(Uri.parse(rawUri)).get(5, TimeUnit.SECONDS);
        assertSame(decodedBitmap, bitmap);
        assertEquals(samplePng.length, decodedBytes.get().length);
        RecordedRequest req = server.takeRequest(5, TimeUnit.SECONDS);
        assertNotNull(req);
        assertEquals("/catalog/covers/card.png", req.getPath());
        assertEquals("https://vod.test/", req.getHeader("Referer"));
        assertEquals("sid=42", req.getHeader("Cookie"));
        assertEquals("WebHTV-Test/1.0", req.getHeader("User-Agent"));
        assertEquals("abc", req.getHeader("X-Token"));
    }

    @Test
    public void cacheBitmapLoaderDeduplicatesNotificationAndSessionFetches() throws Exception {
        server.enqueue(new MockResponse().setResponseCode(200).setBody(new Buffer().write(samplePng)));
        CacheBitmapLoader cached = new CacheBitmapLoader(new ArtworkBitmapLoader(context, stubDecoder, this::newCall, ArtworkBitmapLoader.MAX_ARTWORK_BYTES));
        Uri uri = Uri.parse(server.url("/catalog/covers/card.png") + "@Referer=https://vod.test/");
        assertSame(decodedBitmap, cached.loadBitmap(uri).get(5, TimeUnit.SECONDS));
        assertSame(decodedBitmap, cached.loadBitmap(uri).get(5, TimeUnit.SECONDS));
        assertEquals(1, server.getRequestCount());
    }

    @Test
    public void rejectsHttp404EmptyBodyAndOversizedArtwork() throws Exception {
        ArtworkBitmapLoader loader = new ArtworkBitmapLoader(context, stubDecoder, this::newCall, 16);
        server.enqueue(new MockResponse().setResponseCode(404).setBody("not found"));
        assertLoadFails(loader, Uri.parse(server.url("/missing.png") + "@Referer=https://vod.test/"));
        server.enqueue(new MockResponse().setResponseCode(200).setBody(""));
        assertLoadFails(loader, Uri.parse(server.url("/empty.png").toString()));
        server.enqueue(new MockResponse().setResponseCode(200).setBody(new Buffer().write(new byte[32])));
        assertLoadFails(loader, Uri.parse(server.url("/huge.png").toString()));
    }

    @Test
    public void delegatesDataUriAndNonHttpUriToUnderlyingDecoder() throws Exception {
        ArtworkBitmapLoader loader = new ArtworkBitmapLoader(context, stubDecoder, this::newCall, ArtworkBitmapLoader.MAX_ARTWORK_BYTES);
        Uri dataUri = Uri.parse("data:image/png;base64," + Base64.getEncoder().encodeToString(samplePng));
        assertSame(decodedBitmap, loader.loadBitmap(dataUri).get(5, TimeUnit.SECONDS));
        assertEquals(dataUri, delegatedUri.get());
        assertEquals(0, server.getRequestCount());
    }

    @Test
    public void cancelsUnderlyingOkHttpCallWhenFutureIsCancelled() throws Exception {
        AtomicBoolean cancelled = new AtomicBoolean(false);
        ArtworkBitmapLoader loader = new ArtworkBitmapLoader(context, stubDecoder, (url, headers) -> {
            Call delegate = newCall(url, headers);
            return (Call) java.lang.reflect.Proxy.newProxyInstance(Call.class.getClassLoader(), new Class<?>[]{Call.class}, (proxy, method, args) -> {
                if ("enqueue".equals(method.getName())) return null;
                if ("cancel".equals(method.getName())) {
                    cancelled.set(true);
                    delegate.cancel();
                    return null;
                }
                if ("isCanceled".equals(method.getName())) return cancelled.get();
                return method.invoke(delegate, args);
            });
        }, ArtworkBitmapLoader.MAX_ARTWORK_BYTES);
        ListenableFuture<Bitmap> future = loader.loadBitmap(Uri.parse(server.url("/slow.png") + "@Referer=https://vod.test/"));
        assertTrue(future.cancel(true));
        assertTrue(cancelled.get());
    }

    @Test
    public void preservesAtSignInArtworkPathBeforeHeaderDirective() throws Exception {
        byte[] payload = new byte[]{1, 2, 3, 4};
        server.enqueue(new MockResponse().setResponseCode(200).setBody(new Buffer().write(payload)));
        ArtworkBitmapLoader loader = new ArtworkBitmapLoader(context, stubDecoder, this::newCall, ArtworkBitmapLoader.MAX_ARTWORK_BYTES);
        String rawUri = server.url("/covers/movie@2x.jpg") + "@Referer=https://vod.test/";
        Bitmap bitmap = loader.loadBitmap(Uri.parse(rawUri)).get(5, TimeUnit.SECONDS);
        assertSame(decodedBitmap, bitmap);
        assertArrayEquals(payload, decodedBytes.get());
        RecordedRequest req = server.takeRequest(5, TimeUnit.SECONDS);
        assertNotNull(req);
        assertEquals("/covers/movie@2x.jpg", req.getPath());
        assertEquals("https://vod.test/", req.getHeader("Referer"));
    }

    private static void assertLoadFails(ArtworkBitmapLoader loader, Uri uri) throws Exception {
        try {
            loader.loadBitmap(uri).get(5, TimeUnit.SECONDS);
            fail("Expected failure for " + uri);
        } catch (ExecutionException expected) {
            assertNotNull(expected.getCause());
        }
    }
}
