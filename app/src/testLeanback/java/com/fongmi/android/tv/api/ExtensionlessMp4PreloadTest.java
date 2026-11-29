package com.fongmi.android.tv.api;

import static org.junit.Assert.*;

import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.api.config.VodConfig;
import com.fongmi.android.tv.bean.Site;
import com.fongmi.android.tv.player.PlaybackAutoContextStore;
import com.fongmi.android.tv.player.exo.NextEpisodePreload;
import com.fongmi.android.tv.setting.PreloadSetting;
import com.github.catvod.Init;
import com.github.catvod.bean.Header;
import com.github.catvod.net.OkHttp;
import com.github.catvod.net.interceptor.RequestInterceptor;
import com.github.catvod.net.interceptor.ResponseInterceptor;
import com.google.gson.JsonParser;

import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;
import org.robolectric.shadow.api.Shadow;
import org.robolectric.shadows.ShadowConnectivityManager;
import org.robolectric.shadows.ShadowNetworkCapabilities;
import org.robolectric.util.ReflectionHelpers;

import java.net.InetAddress;
import java.net.NetworkInterface;
import java.nio.ByteBuffer;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

import okhttp3.*;
import okhttp3.mockwebserver.*;
import okio.Buffer;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = ExtensionlessMp4PreloadTest.TestApp.class)
@LooperMode(LooperMode.Mode.PAUSED)
public class ExtensionlessMp4PreloadTest {
    public static class TestApp extends App { @Override public void onCreate() { Init.set(this); } }
    private MockWebServer server;
    private OkHttpClient client;
    private OkHttpClient oldClient;
    private OkHttpClient oldPlayer;
    private Object oldSites;
    private Site site;
    private String base;
    private final AtomicInteger probes = new AtomicInteger();
    private volatile String mode = "valid";
    private volatile String redirectedUrl;
    private volatile Runnable onResolve = () -> {};
    private boolean enabled;

    @Before public void setup() throws Exception {
        var address = Collections.list(NetworkInterface.getNetworkInterfaces()).stream()
                .flatMap(n -> Collections.list(n.getInetAddresses()).stream())
                .filter(a -> a instanceof java.net.Inet4Address && !a.isLoopbackAddress()).findFirst().orElseThrow();
        server = new MockWebServer();
        server.start(address, 0);
        base = "http://" + address.getHostAddress() + ":" + server.getPort();
        client = new OkHttpClient.Builder().proxy(java.net.Proxy.NO_PROXY).build();
        oldClient = ReflectionHelpers.getField(OkHttp.get(), "client");
        oldPlayer = ReflectionHelpers.getField(OkHttp.get(), "player");
        ReflectionHelpers.setField(OkHttp.get(), "client", client);
        ReflectionHelpers.setField(OkHttp.get(), "player", client);
        site = new Site(); site.setKey("extensionless-fixture"); site.setType(4); site.setApi(base + "/api");
        oldSites = ReflectionHelpers.getField(VodConfig.get(), "sites");
        ReflectionHelpers.setField(VodConfig.get(), "sites", List.of(site));
        enabled = PreloadSetting.isNextEpisodePreload();
        PreloadSetting.putNextEpisodePreload(true);
        server.setDispatcher(new okhttp3.mockwebserver.Dispatcher() {
            @Override public MockResponse dispatch(RecordedRequest request) {
                if (request.getPath().startsWith("/api")) {
                    onResolve.run();
                    return new MockResponse().setHeader("Content-Type", "application/json")
                            .setBody("{\"parse\":0,\"url\":\"" + base + "/download?sign=a|b\",\"header\":{\"User-Agent\":\"RangeFixture\",\"Authorization\":\"fixture-only\",\"Cookie\":\"test=value\"}}");
                }
                if (request.getPath().startsWith("/seed")) return new MockResponse().setResponseCode(204);
                if (redirectedUrl != null) return new MockResponse().setResponseCode(302).setHeader("Location", redirectedUrl);
                probes.incrementAndGet();
                assertEquals("bytes=0-65535", request.getHeader("Range"));
                byte[] prefix = prefix(mode.equals("fragmented"));
                boolean wrongPolicy = mode.equals("player-policy") && (!"fixture-auth".equals(request.getRequestUrl().queryParameter("auth"))
                        || !"configured".equals(request.getHeader("X-Media-Route")));
                if (mode.equals("html") || wrongPolicy) prefix = "<html>not a video</html>".getBytes(java.nio.charset.StandardCharsets.US_ASCII);
                var response = new MockResponse().setResponseCode(mode.equals("ignored") ? 200 : 206)
                        .setHeader("Content-Type", mode.equals("mime") ? "text/html" : "video/mp4")
                        .setHeader("Content-Range", mode.equals("range") ? "bytes 10-41/100000" : "bytes 0-" + (prefix.length - 1) + "/100000")
                        .setBody(new Buffer().write(prefix));
                if (mode.equals("encoding")) response.setHeader("Content-Encoding", "gzip");
                if (mode.equals("local")) response.setResponseCode(302).setHeader("Location", "http://127.0.0.1:" + server.getPort() + "/blocked");
                return response;
            }
        });
    }

    @After public void teardown() throws Exception {
        ReflectionHelpers.setField(VodConfig.get(), "sites", oldSites);
        PreloadSetting.putNextEpisodePreload(enabled);
        ReflectionHelpers.setField(OkHttp.get(), "client", oldClient);
        ReflectionHelpers.setField(OkHttp.get(), "player", oldPlayer);
        server.shutdown();
        client.connectionPool().evictAll();
        client.dispatcher().executorService().shutdownNow();
    }

    private static byte[] prefix(boolean fragmented) {
        var b = ByteBuffer.allocate(fragmented ? 32 : 40);
        b.putInt(24).putInt(0x66747970).putInt(0x69736f6d).putInt(0).putInt(0x69736f6d).putInt(0x6d703432);
        if (fragmented) b.putInt(8).putInt(0x6d6f6f66);
        else b.putInt(100_000).putInt(0x6d646174).putLong(0);
        return b.array();
    }

    private SiteApi.PreparedVodPlayer resolve(Consumer<Call> own) {
        return SiteApi.preloadTypeFourPlayer(site.getKey(), "line", "next", call -> {}, own);
    }

    @Test public void extensionlessMp4IsVerifiedOnceAndOnlyThenBecomesQueueTransport() throws Exception {
        var prepared = resolve(call -> {});
        assertNotNull("verified extensionless MP4 must survive resolution", prepared);
        var queued = SiteApi.prepareExoPlaylistResult(prepared, call -> fail("do not re-probe a verified candidate"), true);
        assertNotNull(queued);
        assertEquals("video/mp4", queued.getFormat());
        assertEquals(base + "/download?sign=a|b", queued.getRealUrl());
        assertEquals("RangeFixture", queued.getHeader().get("User-Agent"));
        assertNull("MPV must not consume the Exo capability", SiteApi.prepareExoPlaylistResult(prepared, call -> fail(), false));
        assertTrue(SiteApi.usesPreparedTransport(queued));
        assertEquals(1, probes.get());
    }

    @Test public void rejectionMatrixNeverIssuesPreparedTransport() throws Exception {
        for (String invalid : List.of("mime", "html", "fragmented", "ignored", "range", "encoding", "local")) {
            mode = invalid;
            assertNull(invalid, resolve(call -> {}));
        }
    }

    @Test public void strictEntryAndForgedMimeCannotAcquireVerifiedCapability() throws Exception {
        assertNull(SiteApi.preloadTypeFourPlayer(site.getKey(), "line", "next", call -> {}));
        assertEquals(0, probes.get());
        var forged = new SiteApi.PreparedVodPlayer(site, 4, site.getKey(), site.getApi(), site.getExt(), "line", "next",
                VodConfig.getCid(), site.getHeader(), VodConfig.get().getFlags(), android.os.SystemClock.elapsedRealtime(),
                "{\"parse\":0,\"format\":\"video/mp4\",\"url\":\"" + base + "/download\"}");
        assertNull(SiteApi.prepareExoPlaylistResult(forged, call -> fail("unverified raw must not read media"), true));
    }

    @Test public void safeMediaRedirectKeepsRangeButStripsOriginCredentials() throws Exception {
        try (var cdn = new MockWebServer()) {
            var address = InetAddress.getByName(HttpUrl.get(base).host());
            cdn.start(address, 0);
            redirectedUrl = "http://" + address.getHostAddress() + ":" + cdn.getPort() + "/cdn";
            var prefix = prefix(false);
            cdn.enqueue(new MockResponse().setResponseCode(206).setHeader("Content-Type", "video/mp4")
                    .setHeader("Content-Range", "bytes 0-" + (prefix.length - 1) + "/100000")
                    .setBody(new Buffer().write(prefix)));
            assertNotNull(resolve(call -> {}));
            var received = cdn.takeRequest(1, java.util.concurrent.TimeUnit.SECONDS);
            assertNotNull(received);
            assertEquals("bytes=0-65535", received.getHeader("Range"));
            assertEquals("RangeFixture", received.getHeader("User-Agent"));
            assertNull(received.getHeader("Authorization"));
            assertNull(received.getHeader("Cookie"));
        }
    }

    @Test public void suffixlessExoRouteDoesNotIncludeOtherFormatsOrLocalResources() {
        assertTrue(SiteApi.isExtensionlessExoPreloadRoute("https://example.invalid/media/stream?sign=a|b"));
        assertFalse(SiteApi.isRemoteDirectUrlShape("https://example.invalid/media/stream?sign=a|b"));
        assertFalse(SiteApi.isExtensionlessExoPreloadRoute("https://example.invalid/media/stream.mkv"));
        assertFalse(SiteApi.isExtensionlessExoPreloadRoute("http://127.0.0.1/media/stream"));
        assertFalse(SiteApi.isExtensionlessExoPreloadRoute("https://example.invalid/proxy/stream"));
    }

    private void usePlayerPolicy(String headers) {
        var overrides = new ResponseInterceptor();
        overrides.addAll(Header.arrayFrom(JsonParser.parseString("[{\"host\":\"" + HttpUrl.get(base).host()
                + "\",\"header\":" + headers + "}]")));
        var player = client.newBuilder().addInterceptor(new RequestInterceptor()).addNetworkInterceptor(overrides).build();
        ReflectionHelpers.setField(OkHttp.get(), "player", player);
    }

    @Test public void prefixProbeUsesThePlayerRequestRules() throws Exception {
        mode = "player-policy";
        usePlayerPolicy("{\"X-Media-Route\":\"configured\"}");
        try (Response response = OkHttp.player().newCall(new Request.Builder().url(base + "/seed?auth=fixture-auth").build()).execute()) {
            assertEquals(204, response.code());
        }
        var prepared = resolve(call -> {});
        assertNotNull("the probe must see the same MP4 as the configured playback request", prepared);
        assertEquals(1, probes.get());
        assertEquals(base + "/download?sign=a|b", SiteApi.prepareExoPlaylistResult(prepared, call -> fail(), true).getRealUrl());
    }

    @Test public void configuredHeadersCannotOverrideTheBoundedRange() {
        usePlayerPolicy("{\"Range\":\"bytes=0-\"}");
        assertNull(resolve(call -> {}));
        assertEquals("no media request was sent", 0, probes.get());
    }

    @Test public void meteredNetworkAfterResolutionStopsTheMediaProbe() throws Exception {
        var connectivity = App.get().getSystemService(ConnectivityManager.class);
        var network = connectivity.getActiveNetwork();
        assertNotNull(network);
        var unmetered = ShadowNetworkCapabilities.newInstance();
        ShadowNetworkCapabilities unmeteredState = Shadow.extract(unmetered);
        unmeteredState.addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED);
        unmeteredState.addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED);
        ShadowConnectivityManager connectivityState = Shadow.extract(connectivity);
        connectivityState.setNetworkCapabilities(network, unmetered);
        var metered = ShadowNetworkCapabilities.newInstance();
        Shadow.<ShadowNetworkCapabilities>extract(metered).addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED);
        onResolve = () -> connectivityState.setNetworkCapabilities(network, metered);
        var constructor = Class.forName(NextEpisodePreload.class.getName() + "$Job").getDeclaredConstructors()[0];
        constructor.setAccessible(true);
        var target = new NextEpisodePreload.Target("show", site.getKey(), "line", "episode-1", "line", "episode-2");
        Runnable job = (Runnable) constructor.newInstance(new NextEpisodePreload(), null, target,
                PlaybackAutoContextStore.process().snapshot().session(), null, false, true, true, false, null);
        job.run();
        assertEquals("the episode address was requested, but not the media", 1, server.getRequestCount());
        assertEquals(0, probes.get());
    }

    @Test public void cancelledProbeCannotPublishCandidate() throws Exception {
        assertNull(resolve(Call::cancel));
        assertEquals(0, probes.get());
    }
}
