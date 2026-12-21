package com.fongmi.android.tv.api;

import static org.junit.Assert.*;

import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;

import androidx.media3.common.Player;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.api.config.VodConfig;
import com.fongmi.android.tv.bean.Result;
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
import org.robolectric.annotation.ConscryptMode;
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
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(sdk = 28, application = ExtensionlessMp4PreloadTest.TestApp.class)
@LooperMode(LooperMode.Mode.PAUSED)
public class ExtensionlessMp4PreloadTest {
    public static class TestApp extends App { @Override public void onCreate() { Init.set(this); } }
    private MockWebServer server;
    private OkHttpClient client;
    private OkHttpClient oldClient;
    private OkHttpClient oldPlayer;
    private Object oldSites;
    private Object oldConfig;
    private Site site;
    private String base;
    private final AtomicInteger probes = new AtomicInteger();
    private final AtomicInteger resolverCalls = new AtomicInteger();
    private volatile String sidecarFields = "";
    private volatile String urlJson;
    private volatile String mode = "valid";
    private volatile String mediaPath = "/download?sign=a|b";
    private final AtomicInteger playlistReads = new AtomicInteger();
    private volatile String redirectedUrl;
    private volatile String variantUrl;
    private volatile Runnable onResolve = () -> {};
    private boolean enabled;

    @Test public void pageBlockDiagnosticsCancelAndRetainTheirLastReason() throws Exception {
        var preload = new NextEpisodePreload();
        ReflectionHelpers.setField(preload, "candidate", new NextEpisodePreload.Target("work", "site", "line", "e1", "vod", "e2"));
        var blocked = NextEpisodePreload.class.getMethod("reportBlocked", String.class);
        blocked.invoke(preload, "disabled");
        assertNull(ReflectionHelpers.getField(preload, "candidate"));
        assertEquals("disabled", ReflectionHelpers.getField(preload, "lastPhase"));
        blocked.invoke(preload, "disabled");
        assertEquals("disabled", ReflectionHelpers.getField(preload, "lastPhase"));
        blocked.invoke(preload, "background");
        assertEquals("background", ReflectionHelpers.getField(preload, "lastPhase"));
    }

    @Test public void decisionDiagnosticsIncludeWallTimeAndAttemptEvidenceWithoutUrls() {
        boolean logging = com.github.catvod.crawler.DebugLogStore.isEnabled();
        try {
            com.github.catvod.crawler.DebugLogStore.setEnabled(true);
            new NextEpisodePreload().reportBlocked("test-diagnostic-disabled");
            String log = com.github.catvod.crawler.DebugLogStore.text();
            int marker = log.lastIndexOf("actor=prepare phase=test-diagnostic-disabled");
            assertTrue(marker >= 0);
            String record = log.substring(marker).split("\n", 2)[0];
            assertTrue(record.contains("actualPlayMs=0"));
            assertTrue(record.contains("runwayWallMs="));
            assertTrue(record.contains("remainingWallMs="));
            assertTrue(record.contains("rawAgeMs="));
            assertTrue(record.contains("attempts=0"));
            assertFalse(record.contains("http"));
        } finally { com.github.catvod.crawler.DebugLogStore.setEnabled(logging); }
    }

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
        oldConfig = ReflectionHelpers.getField(VodConfig.get(), "config");
        ReflectionHelpers.setField(VodConfig.get(), "config", new com.fongmi.android.tv.bean.Config());
        ReflectionHelpers.setField(VodConfig.get(), "sites", List.of(site));
        enabled = PreloadSetting.isNextEpisodePreload();
        PreloadSetting.putNextEpisodePreload(true);
        server.setDispatcher(new okhttp3.mockwebserver.Dispatcher() {
            @Override public MockResponse dispatch(RecordedRequest request) {
                if (request.getPath().startsWith("/api")) {
                    resolverCalls.incrementAndGet();
                    onResolve.run();
                    String encodedUrl = urlJson == null ? "\"" + base + mediaPath + "\"" : urlJson;
                    return new MockResponse().setHeader("Content-Type", "application/json")
                            .setBody("{\"url\":" + encodedUrl + ",\"header\":{\"User-Agent\":\"RangeFixture\",\"Authorization\":\"fixture-only\",\"Cookie\":\"test=value\"}" + sidecarFields + "}");
                }
                if (request.getPath().startsWith("/seed")) return new MockResponse().setResponseCode(204);
                if (request.getPath().equals("/denied")) return new MockResponse().setResponseCode(403);
                if (redirectedUrl != null) return new MockResponse().setResponseCode(302).setHeader("Location", redirectedUrl);
                if (request.getHeader("Range") == null) {
                    playlistReads.incrementAndGet();
                    var body = mode.startsWith("playlist") ? new Buffer().writeUtf8(playlist()) : new Buffer().write(prefix(false));
                    return new MockResponse().setHeader("Content-Type", "text/plain").setBody(body);
                }
                probes.incrementAndGet();
                assertEquals(mode.equals("mpv-sniff") ? "bytes=0-4095" : "bytes=0-65535", request.getHeader("Range"));
                byte[] prefix = prefix(mode.equals("fragmented"));
                if (mode.equals("ts")) {
                    prefix = new byte[188 * 32];
                    for (int i = 0; i < prefix.length; i += 188) {
                        prefix[i] = 0x47;
                        prefix[i + 1] = 0x1f;
                        prefix[i + 2] = (byte) 0xff;
                        prefix[i + 3] = 0x10;
                    }
                }
                if (mode.startsWith("playlist")) prefix = playlist().getBytes(java.nio.charset.StandardCharsets.US_ASCII);
                boolean wrongPolicy = mode.equals("player-policy") && (!"fixture-auth".equals(request.getRequestUrl().queryParameter("auth"))
                        || !"configured".equals(request.getHeader("X-Media-Route")));
                if (mode.equals("html") || wrongPolicy) prefix = "<html>not a video</html>".getBytes(java.nio.charset.StandardCharsets.US_ASCII);
                var response = new MockResponse().setResponseCode(mode.equals("ignored") ? 200 : 206)
                        .setHeader("Content-Type", mode.equals("mime") ? "text/html" : "video/mp4")
                        .setHeader("Content-Range", mode.equals("range") ? "bytes 10-41/100000" : "bytes 0-" + (prefix.length - 1) + "/100000")
                        .setBody(new Buffer().write(prefix));
                if (mode.startsWith("playlist") || mode.equals("ignored")) {
                    response.setResponseCode(200).removeHeader("Content-Range");
                }
                if (mode.equals("unknown-total")) response.setHeader("Content-Range", "bytes 0-" + (prefix.length - 1) + "/*");
                if (mode.equals("chunked-extra")) response.setChunkedBody(new Buffer().write(prefix).writeByte(0), 8);
                if (mode.equals("ts") || mode.startsWith("playlist")) response.setHeader("Content-Type", "application/octet-stream");
                if (mode.equals("encoding")) response.setHeader("Content-Encoding", "gzip");
                if (mode.equals("local")) response.setResponseCode(302).setHeader("Location", "http://127.0.0.1:" + server.getPort() + "/blocked");
                return response;
            }
        });
    }

    @After public void teardown() throws Exception {
        ReflectionHelpers.setField(VodConfig.get(), "sites", oldSites);
        ReflectionHelpers.setField(VodConfig.get(), "config", oldConfig);
        PreloadSetting.putNextEpisodePreload(enabled);
        ReflectionHelpers.setField(OkHttp.get(), "client", oldClient);
        ReflectionHelpers.setField(OkHttp.get(), "player", oldPlayer);
        server.shutdown();
        client.connectionPool().evictAll();
        client.dispatcher().executorService().shutdownNow();
    }

    @Test public void mpvSkipPreloadUsesEffectiveEndingWithoutRequiringNativeQueue() throws Exception {
        boolean auto = com.fongmi.android.tv.setting.PlayerSetting.isAutoPlay();
        var preload = new NextEpisodePreload();
        try {
            com.fongmi.android.tv.setting.PlayerSetting.putAutoPlay(true);
            var item = androidx.media3.common.MediaItem.fromUri(base + "/current.mp4");
            Player player = (Player) java.lang.reflect.Proxy.newProxyInstance(Player.class.getClassLoader(),
                    new Class<?>[]{Player.class}, (proxy, method, args) -> switch (method.getName()) {
                        case "getCurrentMediaItem" -> item;
                        case "getDuration", "getBufferedPosition" -> 300_000L;
                        case "getCurrentPosition" -> 190_000L;
                        case "getTotalBufferedDuration" -> 110_000L;
                        case "getPlaybackParameters" -> androidx.media3.common.PlaybackParameters.DEFAULT;
                        case "getCurrentTracks" -> androidx.media3.common.Tracks.EMPTY;
                        case "getPlaybackState" -> Player.STATE_READY;
                        case "isPlaying" -> true;
                        case "isPlayingAd", "isCurrentMediaItemLive", "isLoading" -> false;
                        case "removeListener" -> null;
                        default -> throw new AssertionError("Unexpected player call: " + method.getName());
                    });
            var tick = NextEpisodePreload.class.getMethod("tick", Player.class, NextEpisodePreload.Target.class,
                    long.class, boolean.class, boolean.class, boolean.class, boolean.class, long.class);
            var target = new NextEpisodePreload.Target("work", site.getKey(), "line", "e1", "vod", "e2");
            for (long[] sample : new long[][]{{90_000, 210_000}, {0, 300_000}, {-1, 300_000}, {400_000, 0}}) {
                tick.invoke(preload, player, target, android.os.SystemClock.elapsedRealtime(), false, true,
                        false, false, sample[0]);
                com.fongmi.android.tv.playback.vod.NextEpisodePolicy.Sample actual =
                        ReflectionHelpers.getField(preload, "diagnosticSample");
                assertNotNull("MPV must reach resolve-only policy with a skip configured", actual);
                assertEquals("timing is relative to the actual episode cutover", sample[1], actual.duration());
                assertEquals(190_000, actual.position());
                assertFalse("first-frame protection remains active", actual.firstFrame());
            }
        } finally {
            preload.reset();
            com.fongmi.android.tv.setting.PlayerSetting.putAutoPlay(auto);
        }
    }

    private String playlist() {
        if (mode.equals("playlist-master")) {
            return "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=180000\n" + variantUrl
                    + "\n#EXT-X-STREAM-INF:BANDWIDTH=640000\nother.m3u8\n";
        }
        if (mode.equals("playlist-hint")) return "#EXTM3U\n#EXT-X-VERSION:9\n#EXT-X-TARGETDURATION:5\n"
                + "#EXT-X-PART-INF:PART-TARGET=1\n#EXT-X-PRELOAD-HINT:TYPE=PART,URI=\"clip.ts\"\n#EXT-X-ENDLIST\n";
        String clip = mode.equals("playlist-unsafe") ? "file:///fixture/clip.ts" : "clip.ts";
        String leading = mode.equals("playlist-aes") ? " \n" : "";
        String key = mode.equals("playlist-aes") ? "#EXT-X-KEY:METHOD=AES-128,URI=\"fixture.key\"\n" : "";
        return leading + "#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:5\n" + key + "#EXTINF:5,\n" + clip + "\n"
                + (mode.equals("playlist-live") ? "" : "#EXT-X-ENDLIST\n");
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
        assertEquals(androidx.media3.common.C.CONTENT_TYPE_OTHER, androidx.media3.common.util.Util
                .inferContentTypeForUriAndMimeType(android.net.Uri.parse(queued.getRealUrl()), queued.getFormat()));
        assertEquals(base + "/download?sign=a|b", queued.getRealUrl());
        assertEquals("RangeFixture", queued.getHeader().get("User-Agent"));
        assertNull("MPV must not consume the Exo capability", SiteApi.prepareExoPlaylistResult(prepared, call -> fail(), false));
        assertTrue(SiteApi.usesPreparedTransport(queued));
        assertEquals(1, probes.get());
    }

    private void assertPreparedSidecars(Result result, boolean subtitles, boolean danmaku) {
        assertEquals(subtitles ? 1 : 0, result.getSubs().size());
        if (subtitles) {
            var sub = result.getSubs().get(0);
            assertEquals("External EN", sub.getName());
            assertEquals("https://subs.example.invalid/episode.vtt", sub.getUrl());
            assertEquals("en", sub.getLang());
            assertEquals("text/vtt", sub.getFormat());
        }
        assertEquals(danmaku ? 1 : 0, result.getDanmaku().size());
        if (danmaku) {
            var item = result.getDanmaku().get(0);
            assertEquals("External comments", item.getName());
            assertEquals("https://danmaku.example.invalid/episode.xml", item.getUrl());
            assertEquals("Fixture", item.getSourceName());
        }
        assertEquals(base + mediaPath, result.getRealUrl());
        assertEquals("RangeFixture", result.getHeader().get("User-Agent"));
        assertEquals("fixture-only", result.getHeader().get("Authorization"));
        assertEquals("test=value", result.getHeader().get("Cookie"));
    }

    @Test public void externalSidecarsSurviveExoMpvAndForegroundPreparedPaths() throws Exception {
        boolean wasDanmakuEnabled = com.fongmi.android.tv.setting.DanmakuSetting.isLoad();
        String previousMediaPath = mediaPath;
        com.fongmi.android.tv.setting.DanmakuSetting.putLoad(true);
        mediaPath = "/download.mp4?sign=a|b";
        try {
            String subs = "\"subs\":[{\"name\":\"External EN\",\"url\":\"https://subs.example.invalid/episode.vtt\",\"lang\":\"en\",\"format\":\"text/vtt\"}]";
            String danmaku = "\"danmaku\":[{\"name\":\"External comments\",\"url\":\"https://danmaku.example.invalid/episode.xml\",\"source\":\"Fixture\"}]";
            for (int fixture = 0; fixture < 3; fixture++) {
                boolean hasSubs = fixture != 1;
                boolean hasDanmaku = fixture != 0;
                sidecarFields = "," + (hasSubs ? subs : "") + (hasSubs && hasDanmaku ? "," : "") + (hasDanmaku ? danmaku : "");
                String label = fixture == 0 ? "subtitles only" : fixture == 1 ? "danmaku only" : "combined sidecars";

                var exoPrepared = resolve(call -> {});
                assertNotNull(label + ": Exo candidate", exoPrepared);
                var exo = SiteApi.prepareExoPlaylistResult(exoPrepared, call -> fail("verified media must not be probed twice"), true);
                assertNotNull(label + ": Exo protected projection", exo);
                assertTrue(label + ": protected transport", SiteApi.usesPreparedTransport(exo));
                assertPreparedSidecars(exo, hasSubs, hasDanmaku);

                var mpvPrepared = SiteApi.preloadTypeFourPlayer(site.getKey(), "line", "next", call -> {}, null, true);
                assertNotNull(label + ": MPV candidate", mpvPrepared);
                var mpv = SiteApi.prepareMpvPlaylistResult(mpvPrepared);
                assertNotNull(label + ": MPV raw projection", mpv);
                assertTrue(label + ": protected transport", SiteApi.usesPreparedTransport(mpv));
                assertPreparedSidecars(mpv, hasSubs, hasDanmaku);

                var foregroundPrepared = resolve(call -> {});
                assertNotNull(label + ": foreground candidate", foregroundPrepared);
                assertTrue(label + ": candidate still matches scope", SiteApi.canReuseExoPlaylistResult(foregroundPrepared));
                var fieldCheck = SiteApi.class.getDeclaredMethod("hasDirectPreparedFields", Result.class, String.class);
                fieldCheck.setAccessible(true);
                assertTrue(label + ": direct result fields", (Boolean) fieldCheck.invoke(null,
                        Result.fromJson(foregroundPrepared.raw()), "line"));
                int producersBeforeConsume = resolverCalls.get();
                var foreground = SiteApi.playerContent(site.getKey(), "line", "next",
                        com.fongmi.android.tv.setting.PlayerSetting.EXO, foregroundPrepared);
                assertEquals(label + ": consume prepared result without another producer call",
                        producersBeforeConsume, resolverCalls.get());
                assertFalse(label + ": ordinary foreground transport", SiteApi.usesPreparedTransport(foreground));
                assertPreparedSidecars(foreground, hasSubs, hasDanmaku);
            }
        } finally {
            sidecarFields = "";
            mediaPath = previousMediaPath;
            com.fongmi.android.tv.setting.DanmakuSetting.putLoad(wasDanmakuEnabled);
        }
    }

    @Test public void safeRawResultsKeepMixedFieldsForExactlyOnceExoAndMpvForeground() throws Exception {
        String previousFields = sidecarFields;
        String previousUrlJson = urlJson;
        String previousMediaPath = mediaPath;
        boolean wasDanmakuEnabled = com.fongmi.android.tv.setting.DanmakuSetting.isLoad();
        com.fongmi.android.tv.setting.DanmakuSetting.putLoad(true);
        mediaPath = "/download?sign=a|b";
        String sidecars = ",\"subs\":[{\"name\":\"External EN\",\"url\":\"https://subs.example.invalid/episode.vtt\",\"lang\":\"en\",\"format\":\"text/vtt\"}],\"danmaku\":[{\"name\":\"External comments\",\"url\":\"https://danmaku.example.invalid/episode.xml\",\"source\":\"Fixture\"}]";
        var source = com.fongmi.android.tv.player.Source.get();
        Object originalExtractors = ReflectionHelpers.getField(source, "extractors");
        var fetches = new AtomicInteger();
        var extractor = new com.fongmi.android.tv.player.Source.Extractor() {
            @Override public String fetch(String url) { fetches.incrementAndGet(); return url; }
            @Override public boolean match(android.net.Uri uri) { return true; }
            @Override public void stop() {}
            @Override public void exit() {}
        };
        ReflectionHelpers.setField(source, "extractors", List.of(extractor));
        try {
            for (String fixture : List.of("parse", "drm", "playUrl", "multi", "position", "opaque")) {
                String extra;
                if (fixture.equals("parse")) extra = ",\"parse\":1";
                else if (fixture.equals("drm")) extra = ",\"drm\":{\"type\":\"widevine\"}";
                else if (fixture.equals("playUrl")) extra = ",\"playUrl\":\"" + base + "\"";
                else if (fixture.equals("position")) extra = ",\"position\":1234";
                else extra = "";
                sidecarFields = sidecars + extra;
                urlJson = fixture.equals("playUrl") ? "\"/download?sign=a|b\"" : null;
                if (fixture.equals("multi")) urlJson = "{\"values\":[{\"n\":\"main\",\"v\":\"" + base + mediaPath + "\"},{\"n\":\"alt\",\"v\":\"" + base + "/alternate.mp4\"}]}";

                for (int playerType : new int[]{com.fongmi.android.tv.setting.PlayerSetting.EXO,
                        com.fongmi.android.tv.setting.PlayerSetting.MPV}) {
                    var prepared = SiteApi.preloadTypeFourPlayer(site.getKey(), "line", "next", call -> {});
                    assertNotNull(fixture + ": safely addressable raw candidate", prepared);
                    var raw = Result.fromJson(prepared.raw());
                    assertPreparedSidecars(raw, true, true);
                    if (fixture.equals("parse")) assertEquals(Integer.valueOf(1), raw.getParse());
                    if (fixture.equals("drm")) assertNotNull(raw.getDrm());
                    if (fixture.equals("playUrl")) assertEquals(base, raw.getPlayUrl());
                    if (fixture.equals("multi")) assertEquals(2, raw.getUrl().getValues().size());
                    if (fixture.equals("position")) assertEquals(Long.valueOf(1234), raw.getPosition());
                    assertNull(fixture + ": Exo queue remains strict",
                            SiteApi.prepareExoPlaylistResult(prepared, call -> fail("raw-only candidate must not probe"), true));
                    assertNull(fixture + ": MPV queue remains strict", SiteApi.prepareMpvPlaylistResult(prepared));

                    int producersBefore = resolverCalls.get();
                    int fetchesBefore = fetches.get();
                    var consumed = SiteApi.playerContent(site.getKey(), "line", "next", playerType, prepared);
                    assertEquals(fixture + ": no second producer call", producersBefore, resolverCalls.get());
                    assertEquals(fixture + ": exactly one Source.fetch", fetchesBefore + 1, fetches.get());
                    assertFalse(fixture + ": ordinary playback does not receive protected transport",
                            SiteApi.usesPreparedTransport(consumed));
                    assertPreparedSidecars(consumed, true, true);
                    if (fixture.equals("parse")) assertEquals("ordinary Source.fetch extractor normalization", Integer.valueOf(0), consumed.getParse());
                    if (fixture.equals("drm")) assertNotNull(consumed.getDrm());
                    if (fixture.equals("playUrl")) assertEquals(base, consumed.getPlayUrl());
                    if (fixture.equals("multi")) assertEquals(2, consumed.getUrl().getValues().size());
                    if (fixture.equals("position")) assertEquals(Long.valueOf(1234), consumed.getPosition());
                }
            }
            assertEquals("opaque extensionless raw is retained without a probe", 0, probes.get());
        } finally {
            ReflectionHelpers.setField(source, "extractors", originalExtractors);
            com.fongmi.android.tv.setting.DanmakuSetting.putLoad(wasDanmakuEnabled);
            sidecarFields = previousFields;
            urlJson = previousUrlJson;
            mediaPath = previousMediaPath;
        }
    }

    @Test public void rawCandidateRejectsUnsafeSelectableUrlsAndErrors() {
        String previousFields = sidecarFields;
        String previousUrlJson = urlJson;
        try {
            sidecarFields = "";
            String host = HttpUrl.get(base).host();
            String port = Integer.toString(HttpUrl.get(base).port());
            for (String rejected : List.of("\"\"", "\"file:///fixture/stream\"",
                    "\"http://127.0.0.1/episode.mp4\"",
                    "\"http://user:pass@" + host + ":" + port + "/episode.mp4\"",
                    "\"" + base + "/proxy/episode.mp4\"",
                    "{\"values\":[{\"n\":\"safe\",\"v\":\"" + base + "/episode.mp4\"},{\"n\":\"unsafe\",\"v\":\"http://127.0.0.1/evil.mp4\"}]}")) {
                urlJson = rejected;
                assertNull("unsafe selectable URL must not be retained: " + rejected,
                        SiteApi.preloadTypeFourPlayer(site.getKey(), "line", "next", call -> {}));
            }
            urlJson = "\"" + base + "/episode.mp4\"";
            sidecarFields = ",\"msg\":\"fixture error\"";
            assertNull(SiteApi.preloadTypeFourPlayer(site.getKey(), "line", "next", call -> {}));
            assertEquals("raw URL validation must not issue media probes", 0, probes.get());
        } finally {
            sidecarFields = previousFields;
            urlJson = previousUrlJson;
        }
    }

    @Test public void localProxyRawResultIsSameOriginForegroundOnlyAndSingleUse() throws Exception {
        String proxyOrigin = "http://127.0.0.1:5003";
        String currentProxy = proxyOrigin + "/p/task-current/index.m3u8";
        String nextProxy = proxyOrigin + "/p/task-next/index.m3u8";
        var origin = com.fongmi.android.tv.player.exo.LocalProxyPreloadPolicy.proxyOrigin(currentProxy);
        assertNotNull(origin);
        long created = android.os.SystemClock.elapsedRealtime();
        String json = "{\"parse\":0,\"flag\":\"line\",\"url\":\"" + nextProxy + "\"}";
        var prepared = new SiteApi.PreparedVodPlayer(site, 4, site.getKey(), site.getApi(), site.getExt(),
                "line", "next", VodConfig.getCid(), site.getHeader(), VodConfig.get().getFlags(), created, json);
        var markers = SiteApi.class.getDeclaredField("LOCAL_PROXY_RAW");
        markers.setAccessible(true);
        @SuppressWarnings("unchecked") var byCandidate = (java.util.Map<SiteApi.PreparedVodPlayer, com.fongmi.android.tv.player.exo.LocalProxyPreloadPolicy.Origin>) markers.get(null);
        byCandidate.put(prepared, origin);
        var rawOnly = SiteApi.class.getDeclaredField("RAW_ONLY_PREPARED");
        rawOnly.setAccessible(true);
        @SuppressWarnings("unchecked") var rawOnlyCandidates = (java.util.Map<SiteApi.PreparedVodPlayer, Boolean>) rawOnly.get(null);
        rawOnlyCandidates.put(prepared, true);
        int producersBeforeConsume = resolverCalls.get();
        boolean logging = com.github.catvod.crawler.DebugLogStore.isEnabled();
        try {
            var candidateResult = Result.fromJson(prepared.raw());
            assertTrue("direct raw and supplied origin agree: " + candidateResult.getRealUrl(),
                    com.fongmi.android.tv.player.exo.LocalProxyPreloadPolicy.sameProxyOrigin(origin, candidateResult.getRealUrl()));
            var safeRaw = SiteApi.class.getDeclaredMethod("isSafeRawPreparedResult", Result.class, String.class, String.class);
            safeRaw.setAccessible(true);
            assertTrue("same-origin candidate has safe foreground raw",
                    (Boolean) safeRaw.invoke(null, candidateResult, "line", currentProxy));
            assertEquals(byCandidate.get(prepared),
                    com.fongmi.android.tv.player.exo.LocalProxyPreloadPolicy.proxyOrigin(currentProxy));
            assertTrue("selectable local URL matches captured origin", com.fongmi.android.tv.player.exo.LocalProxyPreloadPolicy.sameProxyOrigin(origin, candidateResult.getPlayUrl() + candidateResult.getUrl().getValues().get(0).getV()));
            assertTrue("candidate is tied to the current proxy origin",
                    SiteApi.isPreparedLocalProxyOrigin(prepared, currentProxy));
            assertFalse("candidate cannot migrate to another helper port", SiteApi.isPreparedLocalProxyOrigin(prepared, "http://127.0.0.1:5004/p/task-current/index.m3u8"));
            assertNull("proxy raw must not become protected Exo queue media",
                    SiteApi.prepareExoPlaylistResult(prepared, call -> fail("proxy raw must not probe media"), true));
            assertNull("proxy raw must not become MPV queue media", SiteApi.prepareMpvPlaylistResult(prepared));
            assertTrue("candidate remains eligible for normal same-scope reuse", SiteApi.canReuseExoPlaylistResult(prepared));
            assertEquals(0, probes.get());
            com.github.catvod.crawler.DebugLogStore.setEnabled(true);
            String marker = "local-proxy-foreground-log-check";
            com.github.catvod.crawler.SpiderDebug.log("exo-next-episode", marker);
            var foreground = SiteApi.playerContent(site.getKey(), "line", "next",
                    com.fongmi.android.tv.setting.PlayerSetting.EXO, prepared);
            assertEquals("raw proxy result is consumed without a second producer call", producersBeforeConsume, resolverCalls.get());
            assertEquals(nextProxy, foreground.getRealUrl());
            assertFalse(SiteApi.usesPreparedTransport(foreground));
            String log = com.github.catvod.crawler.DebugLogStore.text();
            int start = log.lastIndexOf(marker);
            assertTrue("foreground evidence marker must be retained", start >= 0);
            assertFalse("accepted local proxy raw must not report a rejected result",
                    log.substring(start).contains("phase=result_rejected"));
        } finally {
            com.github.catvod.crawler.DebugLogStore.setEnabled(logging);
            byCandidate.remove(prepared);
            rawOnlyCandidates.remove(prepared);
        }
    }

    @Test public void localProxyRawOnlyCompletionCannotReduceTheNativePreparationLead() throws Exception {
        var timing = NextEpisodePreload.class.getDeclaredMethod("recordJobResolutionTiming",
                com.fongmi.android.tv.playback.vod.NextEpisodePolicy.class, String.class, boolean.class, long.class, long.class, long.class);
        timing.setAccessible(true);
        var policy = new com.fongmi.android.tv.playback.vod.NextEpisodePolicy();
        timing.invoke(null, policy, "http://127.0.0.1:5000/proxy/current", false, 9764L, 1278L, 25_000L);
        assertTrue(policy.startedResolve(false));
        com.fongmi.android.tv.playback.vod.NextEpisodePolicy.Decision decision = null;
        for (long now = 0; now <= 3_000; now += 1_000) {
            var sample = new com.fongmi.android.tv.playback.vod.NextEpisodePolicy.Sample(now, 135_651, 114_651,
                    1f, 21_000, true, true, true, true, false, true);
            decision = policy.evaluate(sample, false, -1, true, true);
        }
        assertEquals("raw-only prefix timing must not shrink the conservative27s native lead to17s",
                com.fongmi.android.tv.playback.vod.NextEpisodePolicy.Action.REFRESH, decision.action());
    }

    @Test public void resolverOnlyTimingsMustNotShrinkTheNativeProxyQueueWarmupWindow() throws Exception {
        var recorder = NextEpisodePreload.class.getDeclaredMethod("recordResolutionTiming",
                com.fongmi.android.tv.playback.vod.NextEpisodePolicy.class, boolean.class, long.class, long.class, long.class);
        recorder.setAccessible(true);
        var nativePolicy = new com.fongmi.android.tv.playback.vod.NextEpisodePolicy();
        var directPolicy = new com.fongmi.android.tv.playback.vod.NextEpisodePolicy();
        recorder.invoke(null, nativePolicy, true, 10_000L, 1_500L, 25_000L);
        recorder.invoke(null, directPolicy, false, 10_000L, 1_500L, 25_000L);
        assertTrue(nativePolicy.startedResolve(false)); assertTrue(directPolicy.startedResolve(false));
        com.fongmi.android.tv.playback.vod.NextEpisodePolicy.Decision nativeDecision = null, directDecision = null;
        for (long now = 0; now <= 3_000; now += 1_000) {
            var sample = new com.fongmi.android.tv.playback.vod.NextEpisodePolicy.Sample(now, 100_000, 80_000,
                    1f, 20_000, true, true, true, true, false, true);
            nativeDecision = nativePolicy.evaluate(sample, false, -1, true, false);
            directDecision = directPolicy.evaluate(sample, false, -1, true, false);
        }
        assertEquals("native period preparation has not been measured by prefix warming",
                com.fongmi.android.tv.playback.vod.NextEpisodePolicy.Action.REFRESH, nativeDecision.action());
        assertEquals("ordinary direct preparation keeps its measured adaptive lead",
                com.fongmi.android.tv.playback.vod.NextEpisodePolicy.Action.WAIT, directDecision.action());
    }

    @Test public void proxyProjectionPermissionSurvivesResolutionEnteringTheFreshWindow() throws Exception {
        var gate = NextEpisodePreload.class.getDeclaredMethod("canAttemptQueueProjection", boolean.class, boolean.class,
                boolean.class, long.class, long.class, double.class);
        gate.setAccessible(true);
        long launched = 100_000;
        long deadlineAtLaunch = com.fongmi.android.tv.playback.vod.NextEpisodeResolution.startBy(launched);
        assertFalse(com.fongmi.android.tv.playback.vod.NextEpisodeResolution.canStartBy(deadlineAtLaunch, launched, 27_534));
        assertEquals("typed proxy eligibility is not frozen by an as-yet-unreceived raw result", true,
                gate.invoke(null, true, true, true, deadlineAtLaunch, launched, 27_534d));
        assertEquals("ordinary MPV projection timing remains unchanged", false,
                gate.invoke(null, true, true, false, deadlineAtLaunch, launched, 27_534d));
        assertEquals(false, gate.invoke(null, false, true, true, deadlineAtLaunch, launched, 27_534d));
        long rawReceived = launched + 10_071, warmed = rawReceived + 1_585;
        assertTrue("the actual raw deadline is checked before opening the relay",
                com.fongmi.android.tv.playback.vod.NextEpisodeResolution.canStartBy(
                        com.fongmi.android.tv.playback.vod.NextEpisodeResolution.startBy(rawReceived), warmed, 16_533));
        assertFalse("a truly early 70-second runway still cannot open the relay",
                com.fongmi.android.tv.playback.vod.NextEpisodeResolution.canStartBy(deadlineAtLaunch, launched, 70_000));
    }

    @Test public void mpvNativeTerminalRangeCanAdmitTheSameProxyPredecessor() throws Exception {
        site.setType(3); site.setApi("https://fixture.test/site.py");
        var store = PlaybackAutoContextStore.process();
        long now = android.os.SystemClock.elapsedRealtime();
        var session = store.beginSession("p-mpv-proxyproof-1", now);
        store.publishPlaybackFacts(session,
                com.fongmi.android.tv.player.PlaybackAutoContext.Fact.forSession(
                        com.fongmi.android.tv.player.PlaybackAutoContext.Kernel.MPV,
                        com.fongmi.android.tv.player.PlaybackAutoContext.ValueSource.PLAYER_MANAGER,
                        com.fongmi.android.tv.player.PlaybackAutoContext.Confidence.HIGH, now),
                com.fongmi.android.tv.player.PlaybackAutoContext.Fact.forSession(
                        com.fongmi.android.tv.player.PlaybackAutoContext.DecodeMode.SOFTWARE,
                        com.fongmi.android.tv.player.PlaybackAutoContext.ValueSource.PLAYBACK_REQUEST,
                        com.fongmi.android.tv.player.PlaybackAutoContext.Confidence.HIGH, now), store.snapshot().path(), now);
        var connectivity = App.get().getSystemService(ConnectivityManager.class);
        var caps = ShadowNetworkCapabilities.newInstance();
        var capShadow = Shadow.<ShadowNetworkCapabilities>extract(caps);
        capShadow.addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED);
        capShadow.addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED);
        Shadow.<ShadowConnectivityManager>extract(connectivity).setNetworkCapabilities(connectivity.getActiveNetwork(), caps);
        var player = new androidx.media3.mpvplayer.MpvPlayer(App.get(), androidx.media3.mpvplayer.MpvPlayerConfig.builder(App.get()).build());
        String uri = "http://127.0.0.1:5003/proxy/current";
        player.setMediaItem(androidx.media3.common.MediaItem.fromUri(uri));
        for (var entry : Map.<String,Object>of("currentPlayableUri", uri, "fileLoaded", true, "playWhenReady", true,
                "loading", false, "cachedDurationMs", 75_000L, "cachedPositionMs", 40_000L,
                "playbackState", Player.STATE_READY).entrySet()) ReflectionHelpers.setField(player, entry.getKey(), entry.getValue());
        player.eventPropertyNode("demuxer-cache-state", "{\"eof-cached\":true,\"seekable-ranges\":[{\"start\":0,\"end\":74.96}]}");
        org.robolectric.shadows.ShadowLooper.shadowMainLooper().idle();
        ReflectionHelpers.callInstanceMethod(player, "invalidateState");
        assertTrue(player.hasLocalProxyTailCoverage(uri));
        var preload = new NextEpisodePreload();
        try {
            preload.tick(player, new NextEpisodePreload.Target("work", site.getKey(), "line", "current", "line", "next"),
                    now, true, true, true, false);
            assertTrue("a protected native terminal range must not be permanently blocked waiting for Exo disk bytes",
                    ReflectionHelpers.<Boolean>getField(preload, "foregroundAdmitted"));
            ReflectionHelpers.setField(player, "firstVideoFrameReported", true);
            ReflectionHelpers.setField(player, "videoFrameSubmitted", false);
            preload.tick(player, new NextEpisodePreload.Target("work", site.getKey(), "line", "current", "line", "next"),
                    now + 1, true, true, false, false);
            assertTrue("same-media frame epoch reset must not erase admitted native tail", ReflectionHelpers.<Boolean>getField(preload, "foregroundAdmitted"));
        } finally { preload.reset(); }
    }

    @Test public void queuedMedia3TrafficDoesNotRevokeTheHealthyProxyPredecessor() throws Exception {
        site.setType(3); site.setApi("https://fixture.test/site.py");
        var store = PlaybackAutoContextStore.process();
        long now = android.os.SystemClock.elapsedRealtime();
        var session = store.beginSession("p-proxyqueue-1", now);
        store.publishPlaybackFacts(session,
                com.fongmi.android.tv.player.PlaybackAutoContext.Fact.forSession(
                        com.fongmi.android.tv.player.PlaybackAutoContext.Kernel.EXO,
                        com.fongmi.android.tv.player.PlaybackAutoContext.ValueSource.PLAYER_MANAGER,
                        com.fongmi.android.tv.player.PlaybackAutoContext.Confidence.HIGH, now),
                com.fongmi.android.tv.player.PlaybackAutoContext.Fact.forSession(
                        com.fongmi.android.tv.player.PlaybackAutoContext.DecodeMode.SOFTWARE,
                        com.fongmi.android.tv.player.PlaybackAutoContext.ValueSource.PLAYBACK_REQUEST,
                        com.fongmi.android.tv.player.PlaybackAutoContext.Confidence.HIGH, now),
                store.snapshot().path(), now);
        var connectivity = App.get().getSystemService(ConnectivityManager.class);
        var caps = ShadowNetworkCapabilities.newInstance();
        var capShadow = Shadow.<ShadowNetworkCapabilities>extract(caps);
        capShadow.addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED);
        capShadow.addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED);
        Shadow.<ShadowConnectivityManager>extract(connectivity).setNetworkCapabilities(connectivity.getActiveNetwork(), caps);
        var item = new androidx.media3.common.MediaItem.Builder().setUri("http://127.0.0.1:5003/proxy/current").build();
        Player player = (Player) java.lang.reflect.Proxy.newProxyInstance(Player.class.getClassLoader(),
                new Class<?>[]{Player.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "getCurrentMediaItem" -> item;
                    case "getDuration", "getBufferedPosition" -> 75_000L;
                    case "getCurrentPosition" -> 68_000L;
                    case "getTotalBufferedDuration" -> 7_000L;
                    case "getPlaybackState" -> Player.STATE_READY;
                    case "getPlaybackParameters" -> androidx.media3.common.PlaybackParameters.DEFAULT;
                    case "isPlaying" -> true;
                    case "isCurrentMediaItemLive", "isPlayingAd", "isLoading" -> false;
                    default -> method.getReturnType() == boolean.class ? false : null;
                });
        var preload = new NextEpisodePreload();
        Class<?> trafficType = Class.forName("com.fongmi.android.tv.player.exo.ExoPreloadTrafficCoordinator");
        Class<?> sourceType = Class.forName(trafficType.getName() + "$Source");
        Object coordinator = ReflectionHelpers.callStaticMethod(trafficType, "process");
        Object media3 = java.util.Arrays.stream(sourceType.getEnumConstants()).filter(value -> value.toString().equals("MEDIA3")).findFirst().orElseThrow();
        var acquire = trafficType.getDeclaredMethod("acquire", com.fongmi.android.tv.player.PlaybackAutoContext.SessionToken.class, sourceType);
        acquire.setAccessible(true);
        var traffic = (AutoCloseable) acquire.invoke(coordinator, session, media3);
        try {
            assertTrue("regression must contain a real Media3 queue traffic reservation",
                    ReflectionHelpers.<Boolean>callInstanceMethod(traffic, "active"));
            preload.tick(player, new NextEpisodePreload.Target("work", site.getKey(), "line", "current", "line", "next"),
                    now, true, false, true, false);
            assertTrue("queue traffic is not a reason to revoke a fully buffered foreground predecessor",
                    ReflectionHelpers.<Boolean>getField(preload, "foregroundAdmitted"));
            assertEquals("traffic arbitration must still prevent a competing background resolve", 0, resolverCalls.get());
        } finally { traffic.close(); preload.reset(); }
    }

    @Test public void ownedProxyQueueProjectionKeepsTheRemotePreparedGuardClosed() throws Exception {
        String current = "http://127.0.0.1:5003/proxy/current";
        var rewritten = Result.fromJson("{\"parse\":0,\"flag\":\"line\",\"format\":\"video/mp4\",\"url\":\"http://127.0.0.1:5003/proxy/owned\"}");
        var source = new SiteApi.PreparedVodPlayer(site, 4, site.getKey(), site.getApi(), site.getExt(), "line", "next",
                VodConfig.getCid(), site.getHeader(), VodConfig.get().getFlags(), android.os.SystemClock.elapsedRealtime(),
                "{\"parse\":0,\"flag\":\"line\",\"url\":\"https://example.com/next.mp4\"}");
        var prepared = SiteApi.bindLocalProxyPrepared(source, rewritten, null, current);
        assertNotNull(prepared);
        var method = SiteApi.class.getMethod("prepareLocalProxyQueueResult", SiteApi.PreparedVodPlayer.class);
        assertNull("an unowned local result cannot gain queue transport", method.invoke(null, prepared));
        assertNull("ordinary prepared transport still rejects local raw", SiteApi.prepareExoPlaylistResult(prepared, call -> fail("no probe"), true));
        assertFalse(SiteApi.usesPreparedTransport(rewritten));
    }

    @Test public void proxySourceResultIsRetainedForRegistrationNotRejectedAsPlaybackCandidate() throws Exception {
        boolean logging = com.github.catvod.crawler.DebugLogStore.isEnabled();
        try {
            com.github.catvod.crawler.DebugLogStore.setEnabled(true);
            var disposition = SiteApi.class.getDeclaredMethod("logRawQueueDisposition", boolean.class);
            disposition.setAccessible(true);
            String proxyMarker = "proxy-source-disposition";
            com.github.catvod.crawler.SpiderDebug.log("exo-next-episode", proxyMarker);
            disposition.invoke(null, true);
            String log = com.github.catvod.crawler.DebugLogStore.text();
            int proxyStart = log.lastIndexOf(proxyMarker);
            assertTrue(proxyStart >= 0);
            String proxyEvidence = log.substring(proxyStart);
            assertTrue("proxy result is retained only for independent helper registration",
                    proxyEvidence.contains("phase=proxy_source_result_retained purpose=proxy_registration"));
            assertFalse("retained proxy source must not be logged as a rejected result",
                    proxyEvidence.contains("phase=result_rejected"));

            String regularMarker = "ordinary-raw-disposition";
            com.github.catvod.crawler.SpiderDebug.log("exo-next-episode", regularMarker);
            disposition.invoke(null, false);
            log = com.github.catvod.crawler.DebugLogStore.text();
            int regularStart = log.lastIndexOf(regularMarker);
            assertTrue(regularStart >= 0);
            assertTrue("ordinary non-queueable results keep the actionable rejection reason",
                    log.substring(regularStart).contains("phase=result_rejected reason=RAW_ONLY_QUEUE_INELIGIBLE"));
        } finally {
            com.github.catvod.crawler.DebugLogStore.setEnabled(logging);
        }
    }

    @Test public void safeOpaqueRawFromStrictEntryCannotGainExoProjectionWithoutProbe() {
        mediaPath = "/download?sign=a|b";
        var prepared = SiteApi.preloadTypeFourPlayer(site.getKey(), "line", "next", call -> {});
        assertNotNull("safe extensionless raw remains available", prepared);
        assertNull("no probe means no Exo protected projection", prepared.verifiedMedia());
        assertNull(SiteApi.prepareExoPlaylistResult(prepared, call -> fail("unprobed raw must not issue media I/O"), true));
    }

    @Test public void otherProgressiveContainerIsDetectedWithoutUsingItsSuffix() {
        mode = "ts";
        for (String path : List.of("/download?sign=a|b", "/download.mpd?sign=a|b")) {
            mediaPath = path;
            var prepared = resolve(call -> {});
            assertNotNull("MPEG-TS must be recognized from its content: " + path, prepared);
            var queued = SiteApi.prepareExoPlaylistResult(prepared, call -> fail("progressive preview must not be repeated"), true);
            assertNotNull(queued);
            assertEquals(base + path, queued.getRealUrl());
            assertEquals(androidx.media3.common.C.CONTENT_TYPE_OTHER, androidx.media3.common.util.Util
                    .inferContentTypeForUriAndMimeType(android.net.Uri.parse(queued.getRealUrl()), queued.getFormat()));
        }
        assertEquals(2, probes.get());
    }

    @Test public void validProgressiveResponsesAreNotRestrictedToMp4MimeOr206() {
        for (String valid : List.of("mime", "ignored", "fragmented")) {
            mode = valid;
            var prepared = resolve(call -> {});
            assertNotNull(valid, prepared);
            assertNotNull(valid, SiteApi.prepareExoPlaylistResult(prepared, call -> fail(), true));
        }
    }

    @Test public void fullHlsPrefixIsReusedRegardlessOfSuffix() {
        mode = "playlist-vod";
        for (String path : List.of("/download?sign=a|b", "/download.mp4?sign=a|b", "/download.m3u8?sign=a|b")) {
            mediaPath = path;
            var prepared = resolve(call -> {});
            assertNotNull(path, prepared);
            var queued = SiteApi.prepareExoPlaylistResult(prepared, call -> fail("do not request a complete playlist twice"), true);
            assertNotNull("eligible HLS: " + path, queued);
            assertEquals("application/x-mpegURL", queued.getFormat());
            assertEquals(base + path, queued.getRealUrl());
        }
        assertEquals(0, playlistReads.get());
    }

    @Test public void multipleVariantsCanQueueWithoutForwardingTheEpisodeCredentials() throws Exception {
        try (var cdn = new MockWebServer()) {
            var address = InetAddress.getByName(HttpUrl.get(base).host());
            cdn.start(address, 0);
            variantUrl = "http://" + address.getHostAddress() + ":" + cdn.getPort() + "/variant.m3u8";
            cdn.enqueue(new MockResponse().setHeader("Content-Type", "application/x-mpegURL").setBody(
                    "#EXTM3U\n#EXT-X-TARGETDURATION:5\n#EXTINF:5,\nclip.ts\n#EXT-X-ENDLIST\n"));
            mode = "playlist-master";
            var prepared = resolve(call -> {});
            assertNotNull(SiteApi.prepareExoPlaylistResult(prepared, call -> {}, true));
            var request = cdn.takeRequest(1, java.util.concurrent.TimeUnit.SECONDS);
            assertNotNull(request);
            assertNull(request.getHeader("Authorization"));
            assertNull(request.getHeader("Cookie"));
            assertEquals("RangeFixture", request.getHeader("User-Agent"));
            assertEquals(1, cdn.getRequestCount());
            assertEquals(0, playlistReads.get());
        }
    }

    @Test public void opaqueAesPlaylistUsesOrdinaryWhitespaceTolerantParsing() {
        mode = "playlist-aes";
        var prepared = resolve(call -> {});
        assertNotNull("ordinary HLS accepts leading whitespace and AES-128", prepared);
        assertNotNull(SiteApi.prepareExoPlaylistResult(prepared, call -> fail("complete manifest needs no more requests"), true));
        assertEquals(0, playlistReads.get());
        assertEquals(2, server.getRequestCount());
    }

    @Test public void confirmedLiveHlsDoesNotEnterTheVodQueue() {
        mode = "playlist-live";
        var prepared = resolve(call -> {});
        assertNotNull(prepared);
        assertNull(SiteApi.prepareExoPlaylistResult(prepared, call -> {}, true));
    }

    @Test public void playlistWithNonMediaTransportDoesNotQueue() {
        mode = "playlist-unsafe";
        var prepared = resolve(call -> {});
        assertNotNull(prepared);
        assertNull(SiteApi.prepareExoPlaylistResult(prepared, call -> fail("validate the complete playlist in memory"), true));
    }

    @Test public void preparedMediaClientScopesCredentialsForIndependentRequests() throws Exception {
        try (var cdn = new MockWebServer()) {
            cdn.start(InetAddress.getByName(HttpUrl.get(base).host()), 0);
            cdn.enqueue(new MockResponse().setBody("segment"));
            var guarded = SiteApi.preparedMediaClient(client, HttpUrl.get(base), "fixture");
            var initial = new Request.Builder().url(base + "/seed").header("Authorization", "episode-auth")
                    .header("Cookie", "episode=value").header("X-Episode-Token", "episode-only")
                    .header("User-Agent", "RangeFixture");
            try (Response response = guarded.newCall(initial.build()).execute()) { assertEquals(204, response.code()); }
            var origin = server.takeRequest(1, java.util.concurrent.TimeUnit.SECONDS);
            assertNotNull(origin);
            assertEquals("episode-auth", origin.getHeader("Authorization"));
            assertNotNull(origin.getHeader("Cookie"));
            var media = initial.url(cdn.url("/clip.ts")).build();
            try (Response response = guarded.newCall(media).execute()) { assertEquals(200, response.code()); }
            var foreign = cdn.takeRequest(1, java.util.concurrent.TimeUnit.SECONDS);
            assertNotNull(foreign);
            assertNull(foreign.getHeader("Authorization"));
            assertNull(foreign.getHeader("Cookie"));
            assertEquals("RangeFixture", foreign.getHeader("User-Agent"));
            assertNull(foreign.getHeader("X-Episode-Token"));
            assertFalse(SiteApi.isRemotePreparedHttpShape("http://169.254.0.1/media"));
        }
    }

    @Test public void preparedRequestDoesNotReplaceForegroundAuthentication() throws Exception {
        var ordinary = client.newBuilder().addInterceptor(new RequestInterceptor()).build();
        var seed = new Request.Builder().url(base + "/seed?auth=foreground").build();
        try (var response = ordinary.newCall(seed).execute()) { assertEquals(204, response.code()); }
        assertNotNull(server.takeRequest(1, java.util.concurrent.TimeUnit.SECONDS));
        var prepared = SiteApi.preparedMediaClient(ordinary, HttpUrl.get(base + "/stream?auth=successor"), "fixture");
        var candidate = new Request.Builder().url(base + "/seed?auth=successor").build();
        try (var response = prepared.newCall(candidate).execute()) { assertEquals(204, response.code()); }
        assertNotNull(server.takeRequest(1, java.util.concurrent.TimeUnit.SECONDS));
        var later = new Request.Builder().url(base + "/seed").build();
        try (var response = ordinary.newCall(later).execute()) { assertEquals(204, response.code()); }
        assertEquals("foreground", server.takeRequest(1, java.util.concurrent.TimeUnit.SECONDS).getRequestUrl().queryParameter("auth"));
    }

    @Test public void failedNativeAdmissionStillReusesTheResultWithOrdinaryTransport() throws Exception {
        mode = "playlist-live";
        mediaPath = "/download.m3u8";
        var prepared = resolve(call -> {});
        assertNotNull(prepared);
        assertNull(SiteApi.prepareExoPlaylistResult(prepared, call -> {}, true));
        int before = server.getRequestCount();
        var result = SiteApi.playerContent(site.getKey(), "line", "next", com.fongmi.android.tv.setting.PlayerSetting.EXO, prepared);
        assertEquals("no second resolution", before, server.getRequestCount());
        assertEquals(base + mediaPath, result.getRealUrl());
        assertFalse("ordinary fallback must not inherit the prepared transport", SiteApi.usesPreparedTransport(result));
    }

    @Test public void forbiddenPreparedResponseKeepsTheCandidateIdentity() throws Exception {
        var prepared = SiteApi.preparedMediaClient(client, HttpUrl.get(base), "next-fixture");
        var request = new Request.Builder().url(base + "/denied").build();
        try (var response = prepared.newCall(request).execute()) {
            fail("a guarded authorization refusal needs typed fallback, not a generic HTTP error");
        } catch (java.io.IOException failure) {
            assertTrue(SiteApi.isPreparedTransportRefusalFor(failure, "next-fixture"));
            assertFalse(SiteApi.isPreparedTransportRefusalFor(failure, "current-fixture"));
        }
    }

    @Test public void aPreloadHintAloneIsNotPlayableVod() {
        mode = "playlist-hint";
        var prepared = resolve(call -> {});
        assertNotNull(prepared);
        assertNull(SiteApi.prepareExoPlaylistResult(prepared, call -> fail(), true));
    }

    @Test public void progressiveContentBehindM3u8StillUsesItsExtractor() {
        mediaPath = "/download.m3u8";
        var prepared = resolve(call -> {});
        assertNotNull(prepared);
        var queued = SiteApi.prepareExoPlaylistResult(prepared, call -> {}, true);
        assertNotNull("a misleading m3u8 suffix must not block progressive media", queued);
        assertEquals(androidx.media3.common.C.CONTENT_TYPE_OTHER, androidx.media3.common.util.Util
                .inferContentTypeForUriAndMimeType(android.net.Uri.parse(queued.getRealUrl()), queued.getFormat()));
    }

    @Test public void hlsBehindMp4CannotEnterAsProgressive() {
        mediaPath = "/download.mp4";
        mode = "playlist-live";
        var prepared = resolve(call -> {});
        assertNotNull(prepared);
        assertNull("an MP4 suffix is not proof of a progressive stream", SiteApi.prepareExoPlaylistResult(prepared, call -> {}, true));
    }

    @Test public void mpvKeepsTypeFourScopeForALaterBufferedTail() {
        var preload = new com.fongmi.android.tv.player.exo.NextEpisodePreload();
        var target = new com.fongmi.android.tv.player.exo.NextEpisodePreload.Target(
                "history", site.getKey(), "line", "current", "line", "next");
        var item = new androidx.media3.common.MediaItem.Builder().setUri("https://media.example/download").build();
        var player = (androidx.media3.common.Player) java.lang.reflect.Proxy.newProxyInstance(
                androidx.media3.common.Player.class.getClassLoader(), new Class<?>[]{androidx.media3.common.Player.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getCurrentMediaItem" -> item;
                    case "getDuration" -> 120_000L;
                    case "getPlaybackParameters" -> androidx.media3.common.PlaybackParameters.DEFAULT;
                    case "getCurrentTracks" -> androidx.media3.common.Tracks.EMPTY;
                    case "isLoading", "isCurrentMediaItemLive" -> false;
                    case "getCurrentPosition", "getBufferedPosition", "getTotalBufferedDuration" -> 3_000L;
                    case "getPlaybackState" -> androidx.media3.common.Player.STATE_READY;
                    case "isPlaying", "isPlayingAd" -> false;
                    default -> null;
                });
        preload.tick(player, target, android.os.SystemClock.elapsedRealtime(), true, true);
        assertEquals("supported Type4 must not fail the MPV resolver gate", target,
                ReflectionHelpers.getField(preload, "candidate"));
        assertEquals(0, server.getRequestCount());
    }

    @Test public void mpvTypeFourPassesOpaqueResultToTheProtectedLeaseWithoutExoProbing() throws Exception {
        var prepared = SiteApi.preloadTypeFourPlayer(site.getKey(), "line", "next", call -> {}, null, true);
        assertNotNull(prepared);
        var result = SiteApi.prepareMpvPlaylistResult(prepared);
        assertNotNull(result);
        assertEquals(base + "/download?sign=a|b", result.getRealUrl());
        assertEquals("RangeFixture", result.getHeader().get("User-Agent"));
        assertTrue(SiteApi.usesPreparedTransport(result));
        var request = server.takeRequest(1, java.util.concurrent.TimeUnit.SECONDS);
        assertNotNull(request);
        assertEquals("GET", request.getMethod());
        assertEquals("next", request.getRequestUrl().queryParameter("play"));
        assertEquals("line", request.getRequestUrl().queryParameter("flag"));
        assertEquals(1, server.getRequestCount());
        assertEquals(0, probes.get());
    }

    @Test public void adblockRoundTripNeverReusesTheOldMpvHlsDraftOrQueuedScope() throws Exception {
        boolean saved = com.fongmi.android.tv.setting.Setting.isAdblock();
        com.fongmi.android.tv.setting.Setting.putAdblock(false);
        try {
            mediaPath = "/single.m3u8";
            var prepared = SiteApi.preloadTypeFourPlayer(site.getKey(), "line", "next", call -> {}, null, true);
            assertNotNull(prepared);
            var result = SiteApi.prepareMpvPlaylistResult(prepared);
            assertNotNull(result);
            var transportType = androidx.media3.mpvplayer.VodMpvQueueTransport.class;
            var openLease = transportType.getDeclaredMethod("open", String.class, Map.class, Interceptor.class);
            openLease.setAccessible(true);
            Interceptor exchange = chain -> new Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                    .code(200).message("OK").body(ResponseBody.create(MediaType.parse("application/vnd.apple.mpegurl"),
                            "#EXTM3U\n#EXT-X-TARGETDURATION:6\n#EXTINF:6,\na.ts\n#EXT-X-ENDLIST\n")).build();
            try (var lease = (androidx.media3.mpvplayer.VodMpvQueueTransport) openLease.invoke(null,
                    "https://media.example/next.m3u8", Map.of(), exchange)) {
                var session = PlaybackAutoContextStore.process().snapshot().session();
                var ctor = com.fongmi.android.tv.player.exo.NextEpisodePreload.PlaylistDraft.class.getDeclaredConstructor(
                        Result.class, SiteApi.PreparedVodPlayer.class, session.getClass(), boolean.class, transportType);
                ctor.setAccessible(true);
                var draft = ctor.newInstance(result, prepared, session, true, lease);
                assertTrue(draft.isCurrent());
                assertSame(lease, draft.takeTransport());
                assertTrue(draft.isQueuedScopeCurrent());
                com.fongmi.android.tv.setting.Setting.putAdblock(true);
                assertFalse(draft.isQueuedScopeCurrent());
                com.fongmi.android.tv.setting.Setting.putAdblock(false);
                assertFalse("past HLS policy must not revive for admission", draft.isCurrent());
                assertFalse("a queued lease may not be promoted under a prior policy", draft.isQueuedScopeCurrent());
            }
        } finally {
            com.fongmi.android.tv.setting.Setting.putAdblock(saved);
        }
    }

    @Test public void capturedPlaybackWindowSubtractsElapsedAndFailsClosedWhenStale() throws Exception {
        var type = Class.forName(NextEpisodePreload.class.getName() + "$PlaybackWindow");
        var constructor = type.getDeclaredConstructor(long.class, double.class); constructor.setAccessible(true);
        var remaining = type.getDeclaredMethod("remainingAt", long.class); remaining.setAccessible(true);
        var window = constructor.newInstance(1_000L, 6_000d);
        assertEquals(5_500d, (Double) remaining.invoke(window, 1_500L), 0d);
        assertEquals(4_500d, (Double) remaining.invoke(window, 2_500L), 0d);
        assertTrue(Double.isNaN((Double) remaining.invoke(window, 2_501L)));
        assertTrue(Double.isNaN((Double) remaining.invoke(window, 999L)));
    }

    @Test public void backgroundProjectionNeverReadsApplicationThreadPlayerGetters() throws Exception {
        mode = "mpv-sniff";
        var raw = SiteApi.preloadTypeFourPlayer(site.getKey(), "line", "next", call -> {}, null, true);
        assertNotNull(raw);
        var owner = new NextEpisodePreload();
        ReflectionHelpers.setField(owner, "foregroundAdmitted", true);
        ReflectionHelpers.setField(owner, "sampledAt", android.os.SystemClock.elapsedRealtime());
        var connectivity = App.get().getSystemService(ConnectivityManager.class);
        var caps = ShadowNetworkCapabilities.newInstance();
        var capShadow = Shadow.<ShadowNetworkCapabilities>extract(caps);
        capShadow.addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED);
        capShadow.addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED);
        Shadow.<ShadowConnectivityManager>extract(connectivity).setNetworkCapabilities(connectivity.getActiveNetwork(), caps);
        Thread applicationThread = Thread.currentThread();
        var wrongThreadCalls = new AtomicInteger();
        var item = new androidx.media3.common.MediaItem.Builder().setUri("https://media.example/current.mp4").build();
        Player player = (Player) java.lang.reflect.Proxy.newProxyInstance(Player.class.getClassLoader(),
                new Class<?>[]{Player.class}, (proxy, method, args) -> {
                    if (Thread.currentThread() != applicationThread) {
                        wrongThreadCalls.incrementAndGet();
                        throw new IllegalStateException("locked SimpleBasePlayer application-thread contract");
                    }
                    return switch(method.getName()) {
                        case "getCurrentMediaItem" -> item;
                        case "getDuration" -> 12_000L;
                        case "getCurrentPosition" -> 6_000L;
                        case "getPlaybackParameters" -> androidx.media3.common.PlaybackParameters.DEFAULT;
                        default -> null;
                    };
                });
        var target = new NextEpisodePreload.Target("show", site.getKey(), "line", "current", "line", "next");
        var constructor = Class.forName(NextEpisodePreload.class.getName() + "$Job").getDeclaredConstructors()[0];
        constructor.setAccessible(true);
        Runnable job = (Runnable) constructor.newInstance(owner, player, target,
                PlaybackAutoContextStore.process().snapshot().session(), null, false, true, true, true, raw);
        assertTrue("regression must enter real projection", ReflectionHelpers.<Boolean>callInstanceMethod(job, "available"));
        var worker = new Thread(job, "preload-regression-worker");
        try {
            worker.start(); worker.join(5_000);
            assertFalse("bounded worker completed", worker.isAlive());
            assertEquals("worker must use captured app-thread playback evidence", 0, wrongThreadCalls.get());
        } finally {
            ReflectionHelpers.callInstanceMethod(job, "cancel");
            org.robolectric.shadows.ShadowLooper.idleMainLooper();
            owner.reset();
        }
    }

    @Test public void manualRawAndDraftClaimsAreAtomicAndTargetBound() throws Exception {
        var raw = SiteApi.preloadTypeFourPlayer(site.getKey(), "line", "next", call -> {}, null, true);
        assertNotNull(raw);
        var session = PlaybackAutoContextStore.process().snapshot().session();
        var target = new NextEpisodePreload.Target("show", site.getKey(), "line", "current", "line", "next");
        var item = new androidx.media3.common.MediaItem.Builder().setUri("https://media.example/current.mp4").build();
        Player player = (Player) java.lang.reflect.Proxy.newProxyInstance(Player.class.getClassLoader(),
                new Class<?>[]{Player.class}, (proxy, method, args) -> method.getName().equals("getCurrentMediaItem") ? item : null);
        var owner = new NextEpisodePreload();
        ReflectionHelpers.setField(owner, "player", player); ReflectionHelpers.setField(owner, "current", item);
        ReflectionHelpers.setField(owner, "candidate", target); ReflectionHelpers.setField(owner, "currentSession", session);
        var resolved = (com.fongmi.android.tv.playback.vod.NextEpisodeResolution<Object>) ReflectionHelpers.getField(owner, "resolved");
        var recordType = Class.forName(NextEpisodePreload.class.getName() + "$Resolved");
        var constructor = recordType.getDeclaredConstructors()[0]; constructor.setAccessible(true);
        var key = new com.fongmi.android.tv.playback.vod.NextEpisodeResolution.Key("show", site.getKey(), "line", "line", "next");
        resolved.publish(key, constructor.newInstance(session, item, raw, null), raw.created());
        long now = android.os.SystemClock.elapsedRealtime();
        assertNull(owner.takePlaylistResult(player, target, now));
        assertNull(owner.takeRawPrepared(player, new NextEpisodePreload.Target("show", site.getKey(), "line", "different", "line", "next"), now));
        assertSame(raw, owner.takeRawPrepared(player, target, now));
        assertNull(owner.takeRawPrepared(player, target, now));
        var dc = NextEpisodePreload.PlaylistDraft.class.getDeclaredConstructors()[0]; dc.setAccessible(true);
        var draft = (NextEpisodePreload.PlaylistDraft) dc.newInstance(SiteApi.prepareMpvPlaylistResult(raw), raw, session, true, null);
        ReflectionHelpers.setField(owner, "lastDraft", draft);
        resolved.publish(key, constructor.newInstance(session, item, raw, draft), raw.created());
        assertNull("raw claim cannot discard a protected draft", owner.takeRawPrepared(player, target, now));
        assertSame(draft, owner.takePlaylistResult(player, target, now));
        assertNull(ReflectionHelpers.getField(owner, "lastDraft"));
        assertNull(owner.takePlaylistResult(player, target, now));
    }

    @Test public void fullTailDerivedPolicyBufferKeepsSystemMemoryAndRebufferDenials() throws Exception {
        Class<?> policyClass = Class.forName("com.fongmi.android.tv.player.exo.AutoPreloadPolicy");
        Class<?> inputsClass = Class.forName(policyClass.getName() + "$Inputs");
        var pc = policyClass.getDeclaredConstructor(); pc.setAccessible(true);
        var ic = inputsClass.getDeclaredConstructors()[0]; ic.setAccessible(true);
        var evaluate = policyClass.getDeclaredMethod("evaluate", inputsClass); evaluate.setAccessible(true);
        java.util.function.BiFunction<Long, Integer, Object> sample = (now, rebuffer) -> {
            try { return ic.newInstance(PlaybackAutoContextStore.process().snapshot().session(), true,
                    com.fongmi.android.tv.player.PlaybackRoute.DIRECT_REMOTE_HTTP, Long.MAX_VALUE, 0L,
                    rebuffer, false, null, null, null, false, false, Long.MAX_VALUE, now); }
            catch (Exception failure) { throw new AssertionError(failure); }
        };
        var policy = pc.newInstance();
        java.util.function.Function<Object, Boolean> enabled = decision -> ReflectionHelpers.callInstanceMethod(decision, "enabled");
        assertTrue("5s/12s@2x complete tail has no buffer starvation gate", enabled.apply(evaluate.invoke(policy, sample.apply(0L,0))));
        assertFalse("full tail must not bypass observed rebuffer", enabled.apply(evaluate.invoke(policy, sample.apply(1_000L,1))));
        assertFalse("15s rebuffer timer still holds", enabled.apply(evaluate.invoke(policy, sample.apply(15_999L,1))));
        assertTrue(enabled.apply(evaluate.invoke(policy, sample.apply(16_000L,1))));
        var denied = ic.newInstance(PlaybackAutoContextStore.process().snapshot().session(), true,
                com.fongmi.android.tv.player.PlaybackRoute.DIRECT_REMOTE_HTTP, Long.MAX_VALUE, 0L,
                1, false, null, null, null, true, false, Long.MAX_VALUE, 20_000L);
        assertFalse("known memory denial defeats full-tail exception", enabled.apply(evaluate.invoke(policy, denied)));
        var mismatch = ic.newInstance(PlaybackAutoContextStore.process().snapshot().session(), false,
                com.fongmi.android.tv.player.PlaybackRoute.DIRECT_REMOTE_HTTP, Long.MAX_VALUE, 0L,
                1, false, null, null, null, false, false, Long.MAX_VALUE, 40_000L);
        assertFalse("foreign session is never normalized into admission", enabled.apply(evaluate.invoke(policy, mismatch)));
        Class<?> systemClass = Class.forName(policyClass.getName() + "$SystemEvidence");
        var sc = systemClass.getDeclaredConstructors()[0]; sc.setAccessible(true);
        Object system = sc.newInstance(false,null,null,null,null,null,null,false,null,true,
                com.fongmi.android.tv.player.PlaybackAutoContext.PowerState.POWER_SAVE,false,null);
        var powerDenied = ic.newInstance(PlaybackAutoContextStore.process().snapshot().session(), true,
                com.fongmi.android.tv.player.PlaybackRoute.DIRECT_REMOTE_HTTP, Long.MAX_VALUE, 0L,
                1, false, null, null, system, false, false, Long.MAX_VALUE, 60_000L);
        assertFalse("known power system denial defeats full tail", enabled.apply(evaluate.invoke(policy, powerDenied)));
    }

    @Test public void explicitProjectionRejectsNullAndExpiredRawWithoutIo() throws Exception {
        var session = PlaybackAutoContextStore.process().snapshot().session();
        assertNull(NextEpisodePreload.projectExplicitMpv(null, session, 0, lease -> fail("invalid raw must not open transport")));
        var raw = SiteApi.preloadTypeFourPlayer(site.getKey(), "line", "next", call -> {}, null, true);
        assertNotNull(raw);
        org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofSeconds(31));
        assertNull(NextEpisodePreload.projectExplicitMpv(raw, session, 0, lease -> fail("expired raw must not open transport")));
    }

    @Test public void preparedSnapshotOwnsHeadersFlagsAndSourceRevision() {
        var headers = new HashMap<String, String>(); headers.put("User-Agent", "first");
        var flags = new ArrayList<String>(); flags.add("line");
        var prepared = new SiteApi.PreparedVodPlayer(site, 4, site.getKey(), site.getApi(), site.getExt(),
                "line", "next", VodConfig.getCid(), headers, flags, android.os.SystemClock.elapsedRealtime(), "{}");
        headers.put("User-Agent", "changed"); flags.add("other");
        assertEquals("first", prepared.headers().get("User-Agent"));
        assertEquals(List.of("line"), prepared.vipFlags());
        assertNotNull(prepared.sourceRevision());
        assertEquals(64, prepared.sourceRevision().length());
    }

    @Test public void pendingMpvLeaseExpiresButAcceptedPlaybackKeepsScope() throws Exception {
        boolean adblock = com.fongmi.android.tv.setting.Setting.isAdblock();
        com.fongmi.android.tv.setting.Setting.putAdblock(false);
        try {
            mediaPath = "/single.m3u8";
            var prepared = SiteApi.preloadTypeFourPlayer(site.getKey(), "line", "next", call -> {}, null, true);
            assertNotNull(prepared);
            var result = SiteApi.prepareMpvPlaylistResult(prepared);
            assertNotNull(result);
            var transportType = androidx.media3.mpvplayer.VodMpvQueueTransport.class;
            var open = transportType.getDeclaredMethod("open", String.class, Map.class, Interceptor.class);
            open.setAccessible(true);
            Interceptor exchange = chain -> new Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                    .code(200).message("OK").body(ResponseBody.create(MediaType.parse("application/vnd.apple.mpegurl"),
                            "#EXTM3U\n#EXT-X-TARGETDURATION:6\n#EXTINF:6,\na.ts\n#EXT-X-ENDLIST\n")).build();
            try (var lease = (androidx.media3.mpvplayer.VodMpvQueueTransport) open.invoke(null,
                    "https://media.example/next.m3u8", Map.of(), exchange)) {
                var session = PlaybackAutoContextStore.process().snapshot().session();
                var ctor = NextEpisodePreload.PlaylistDraft.class.getDeclaredConstructor(Result.class,
                        SiteApi.PreparedVodPlayer.class, session.getClass(), boolean.class, transportType);
                ctor.setAccessible(true);
                var draft = ctor.newInstance(result, prepared, session, true, lease);
                assertTrue(draft.isCurrent());
                assertSame(lease, draft.takeTransport());
                assertTrue(draft.isQueuedScopeCurrent());
                org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofSeconds(31));
                assertFalse("expired resolution must not admit a new candidate", draft.isCurrent());
                assertNull("expired resolution must not create another protected projection", SiteApi.prepareMpvPlaylistResult(prepared));
                assertFalse("pending successor expires at raw deadline", draft.isQueuedScopeCurrent());
                draft.markActive();
                assertTrue("accepted current playback is not stopped by raw TTL", draft.isQueuedScopeCurrent());
                String api = site.getApi();
                site.setApi(base + "/different-api");
                assertFalse("site changes must still invalidate the queue", draft.isQueuedScopeCurrent());
                site.setApi(api);
                assertTrue(draft.isQueuedScopeCurrent());
                PreloadSetting.putNextEpisodePreload(false);
                assertFalse("turning preload off must still invalidate the queue", draft.isQueuedScopeCurrent());
                PreloadSetting.putNextEpisodePreload(true);
                assertTrue(draft.isQueuedScopeCurrent());
                com.fongmi.android.tv.setting.Setting.putAdblock(true);
                com.fongmi.android.tv.setting.Setting.putAdblock(false);
                assertFalse("changing ad policy and back must not revive old HLS", draft.isQueuedScopeCurrent());
            }
        } finally {
            com.fongmi.android.tv.setting.Setting.putAdblock(adblock);
        }
    }

    @Test public void committedMpvSourceIgnoresResolverAgeButStillRequiresLiveScope() throws Exception {
        var prepared = SiteApi.preloadTypeFourPlayer(site.getKey(), "line", "next", call -> {}, null, true);
        assertNotNull(prepared);
        var ctor = com.fongmi.android.tv.playback.vod.VodEpisodeQueue.SourceHandoff.class
                .getDeclaredConstructor(SiteApi.PreparedVodPlayer.class, boolean.class);
        ctor.setAccessible(true);
        var handoff = ctor.newInstance(prepared, true);
        var source = com.fongmi.android.tv.player.Source.get();
        Object originalExtractors = ReflectionHelpers.getField(source, "extractors");
        var stopped = new AtomicInteger();
        var extractorType = com.fongmi.android.tv.player.Source.Extractor.class;
        var extractor = java.lang.reflect.Proxy.newProxyInstance(extractorType.getClassLoader(),
                new Class<?>[]{extractorType}, (proxy, method, args) -> {
                    if (method.getName().equals("stop")) stopped.incrementAndGet();
                    return method.getReturnType() == boolean.class ? false : null;
                });
        ReflectionHelpers.setField(source, "extractors", List.of(extractor));
        try {
            org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofSeconds(31));
            assertFalse(SiteApi.canReuseExoPlaylistResult(prepared));
            SiteApi.commitExoPlaylistSource(handoff);
            assertEquals("verified native handoff must retire the old Source after 30s", 1, stopped.get());
            String api = site.getApi();
            site.setApi(base + "/different-api");
            SiteApi.commitExoPlaylistSource(handoff);
            assertEquals("foreign site must not retire the current Source", 1, stopped.get());
            site.setApi(api);
            PreloadSetting.putNextEpisodePreload(false);
            SiteApi.commitExoPlaylistSource(handoff);
            assertEquals("disabled preload must not apply the handoff", 1, stopped.get());
        } finally {
            ReflectionHelpers.setField(source, "extractors", originalExtractors);
        }
    }

    @Test public void cancelledMpvDraftCanRebuildOnlyOnceAfterForegroundIsSafeAgain() throws Exception {
        var prepared = SiteApi.preloadTypeFourPlayer(site.getKey(), "line", "next", call -> {}, null, true);
        assertNotNull(prepared);
        var result = SiteApi.prepareMpvPlaylistResult(prepared);
        assertNotNull(result);
        var session = PlaybackAutoContextStore.process().snapshot().session();
        var ctor = NextEpisodePreload.PlaylistDraft.class.getDeclaredConstructor(Result.class,
                SiteApi.PreparedVodPlayer.class, session.getClass(), boolean.class,
                androidx.media3.mpvplayer.VodMpvQueueTransport.class);
        ctor.setAccessible(true);
        var mpv = ctor.newInstance(result, prepared, session, true, null);
        var exo = ctor.newInstance(result, prepared, session, false, null);
        var preload = new NextEpisodePreload();
        ReflectionHelpers.setField(preload, "attempted", true);
        java.util.function.BiFunction<NextEpisodePreload.PlaylistDraft, Boolean, Boolean> claim = (draft, ready) ->
                ReflectionHelpers.callInstanceMethod(preload, "claimMpvForegroundRetry",
                        ReflectionHelpers.ClassParameter.from(NextEpisodePreload.PlaylistDraft.class, draft),
                        ReflectionHelpers.ClassParameter.from(boolean.class, ready));
        assertFalse(claim.apply(mpv, true));
        exo.markForegroundYielded();
        assertFalse(claim.apply(exo, true));
        mpv.markForegroundYielded();
        assertFalse(claim.apply(mpv, false));
        assertTrue(claim.apply(mpv, true));
        assertFalse(claim.apply(mpv, true));
    }

    @Test public void mpvForegroundDiagnosticPreservesThePrepareAndQueuedTailRules() {
        var gap = new androidx.media3.mpvplayer.MpvPlayer.VodForegroundSample(Player.STATE_READY,
                true, false, 744155, 766933, 22720, 766875, false, false, true);
        var nearEnd = new androidx.media3.mpvplayer.MpvPlayer.VodForegroundSample(Player.STATE_READY,
                true, false, 747172, 766933, 19750, 766922, false, false, false);
        var buffering = new androidx.media3.mpvplayer.MpvPlayer.VodForegroundSample(Player.STATE_BUFFERING,
                false, false, 747172, 766933, 19761, 766933, true, true, false);
        java.util.function.Function<androidx.media3.mpvplayer.MpvPlayer.VodForegroundSample, String> reason =
                sample -> ReflectionHelpers.callStaticMethod(NextEpisodePreload.class, "mpvBufferBlockReason",
                        ReflectionHelpers.ClassParameter.from(androidx.media3.mpvplayer.MpvPlayer.VodForegroundSample.class, sample));
        assertEquals("seek_pending", reason.apply(gap));
        assertNull(reason.apply(nearEnd));
        assertEquals("player_not_ready", reason.apply(buffering));
    }

    @Test public void mpvPrepareUsesExistingFiftyMillisecondTailToleranceWithoutBypassingPlaybackState() {
        java.util.function.Function<androidx.media3.mpvplayer.MpvPlayer.VodForegroundSample, String> reason =
                sample -> ReflectionHelpers.callStaticMethod(NextEpisodePreload.class, "mpvBufferBlockReason",
                        ReflectionHelpers.ClassParameter.from(androidx.media3.mpvplayer.MpvPlayer.VodForegroundSample.class, sample));
        var captured = new androidx.media3.mpvplayer.MpvPlayer.VodForegroundSample(Player.STATE_READY,
                true, false, 741643, 765419, 23755, 765397, false, false, false);
        assertNull("22ms tail gap from the real prepare cancellation", reason.apply(captured));
        for (long gap : new long[]{0, 1, 22, 49, 50, 51, 58, 219}) {
            var sample = new androidx.media3.mpvplayer.MpvPlayer.VodForegroundSample(Player.STATE_READY,
                    true, false, 741643, 765419, 23776 - gap, 765419 - gap, false, false, false);
            assertEquals("tail gap " + gap, gap <= 50 ? null : "tail_not_confirmed", reason.apply(sample));
        }
        assertEquals("not_playing", reason.apply(new androidx.media3.mpvplayer.MpvPlayer.VodForegroundSample(
                Player.STATE_READY, false, false, 741643, 765419, 23755, 765397, false, false, false)));
        assertEquals("player_not_ready", reason.apply(new androidx.media3.mpvplayer.MpvPlayer.VodForegroundSample(
                Player.STATE_BUFFERING, true, false, 741643, 765419, 23755, 765397, false, false, false)));
        assertEquals("playing_ad", reason.apply(new androidx.media3.mpvplayer.MpvPlayer.VodForegroundSample(
                Player.STATE_READY, true, true, 741643, 765419, 23755, 765397, false, false, false)));
        assertEquals("duration_unavailable", reason.apply(new androidx.media3.mpvplayer.MpvPlayer.VodForegroundSample(
                Player.STATE_READY, true, false, 741643, 0, 23755, 765397, false, false, false)));
        assertEquals("tail_not_confirmed", reason.apply(new androidx.media3.mpvplayer.MpvPlayer.VodForegroundSample(
                Player.STATE_READY, true, false, 741643, 765419, 23755, -1, false, false, false)));
    }

    @Test public void queuedMpvSuccessorSurvivesOnlyAValidTransientTailGap() {
        var gap = new androidx.media3.mpvplayer.MpvPlayer.VodForegroundSample(Player.STATE_READY,
                true, false, 820778, 836181, 15280, 835962, false, false, false);
        var pause = new androidx.media3.mpvplayer.MpvPlayer.VodForegroundSample(Player.STATE_READY,
                false, false, 820778, 836181, 15280, 835962, false, false, false);
        var seek = new androidx.media3.mpvplayer.MpvPlayer.VodForegroundSample(Player.STATE_READY,
                true, false, 820778, 836181, 15280, 835962, false, false, true);
        var retain = new NextEpisodePreload.MpvForegroundBlock("tail_not_confirmed", gap);
        assertTrue(retain.retainQueuedSuccessor());
        var eofPending = new androidx.media3.mpvplayer.MpvPlayer.VodForegroundSample(Player.STATE_READY,
                true, false, 836181, 836181, 0, 835962, false, false, false);
        assertTrue(new NextEpisodePreload.MpvForegroundBlock("at_end_without_full_tail", eofPending).retainQueuedSuccessor());
        assertFalse(new NextEpisodePreload.MpvForegroundBlock("tail_not_confirmed", pause).retainQueuedSuccessor());
        assertFalse(new NextEpisodePreload.MpvForegroundBlock("tail_not_confirmed", seek).retainQueuedSuccessor());
        assertFalse(new NextEpisodePreload.MpvForegroundBlock("not_playing", gap).retainQueuedSuccessor());
        assertFalse(new NextEpisodePreload.MpvForegroundBlock("player_not_ready", new androidx.media3.mpvplayer.MpvPlayer.VodForegroundSample(
                Player.STATE_BUFFERING, false, false, 820778, 836181, 15280, 835962, false, false, false)).retainQueuedSuccessor());
        assertFalse(new NextEpisodePreload.MpvForegroundBlock("playing_ad", new androidx.media3.mpvplayer.MpvPlayer.VodForegroundSample(
                Player.STATE_READY, true, true, 820778, 836181, 15280, 835962, false, false, false)).retainQueuedSuccessor());
        assertFalse(new NextEpisodePreload.MpvForegroundBlock("memory_policy_paused", gap).retainQueuedSuccessor());
        var unknownBuffer = new androidx.media3.mpvplayer.MpvPlayer.VodForegroundSample(Player.STATE_READY,
                true, false, 820778, 836181, 15280, -1, false, false, false);
        assertFalse(new NextEpisodePreload.MpvForegroundBlock("tail_not_confirmed", unknownBuffer).retainQueuedSuccessor());
        var full = new androidx.media3.mpvplayer.MpvPlayer.VodForegroundSample(Player.STATE_READY,
                true, false, 820778, 836181, 15403, 836181, true, false, false);
        assertFalse(new NextEpisodePreload.MpvForegroundBlock("tail_not_confirmed", full).retainQueuedSuccessor());
    }

    @Test public void acceptsUnknownRangeTotalWithMatchingPrefix() {
        mode = "unknown-total";
        assertNotNull(resolve(call -> {}));
    }

    @Test public void rejectsChunkedRangeWithExtraBodyBytes() {
        mode = "chunked-extra";
        var prepared = resolve(call -> {});
        assertNotNull("safe raw survives a media probe refusal", prepared);
        assertNull("the actual body must match the declared range", prepared.verifiedMedia());
        assertNull(SiteApi.prepareExoPlaylistResult(prepared, call -> fail("failed prefix must not re-probe"), true));
        assertNull(SiteApi.prepareMpvPlaylistResult(prepared));
    }

    @Test public void rejectionMatrixNeverIssuesPreparedTransport() throws Exception {
        for (String invalid : List.of("html", "range", "encoding", "local")) {
            mode = invalid;
            var prepared = resolve(call -> {});
            assertNotNull(invalid + ": safe raw remains available", prepared);
            assertNull(invalid + ": failed probe must not grant capability", prepared.verifiedMedia());
            assertNull(invalid, SiteApi.prepareExoPlaylistResult(prepared, call -> fail("probe rejection stays ineligible"), true));
            assertNull(invalid, SiteApi.prepareMpvPlaylistResult(prepared));
        }
    }

    @Test public void strictEntryAndForgedMimeCannotAcquireVerifiedCapability() throws Exception {
        var raw = SiteApi.preloadTypeFourPlayer(site.getKey(), "line", "next", call -> {});
        assertNotNull("strict entry retains safe raw", raw);
        assertNull("strict entry without a probe grants no Exo capability",
                SiteApi.prepareExoPlaylistResult(raw, call -> fail("unprobed raw must not read media"), true));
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

    @Test public void committedMpvAdTimelineReadsTheActiveLeaseAfterManifestSelection() throws Exception {
        var type = androidx.media3.mpvplayer.VodMpvQueueTransport.class;
        var open = type.getDeclaredMethod("open", String.class, Map.class, Interceptor.class);
        open.setAccessible(true);
        String original = "#EXTM3U\n#EXT-X-TARGETDURATION:6\n#EXTINF:6,\na.ts\n#EXTINF:6,\nb.ts\n#EXTINF:6,\nc.ts\n#EXT-X-ENDLIST\n";
        Interceptor exchange = chain -> new Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").body(ResponseBody.create(MediaType.parse("application/vnd.apple.mpegurl"), original)).build();
        try (var lease = (androidx.media3.mpvplayer.VodMpvQueueTransport) open.invoke(null,
                "https://media.example/next.m3u8", Map.of(), exchange)) {
            var player = new androidx.media3.mpvplayer.MpvPlayer(App.get(),
                    androidx.media3.mpvplayer.MpvPlayerConfig.builder(App.get()).build());
            boolean adblock = com.fongmi.android.tv.setting.Setting.isAdblock();
            try {
                com.fongmi.android.tv.setting.Setting.putAdblock(true);
                player.bindCommittedVodAdTimeline(lease);
                ReflectionHelpers.setField(player, "currentPlayableUri", lease.playbackUrl());
                Object before = ReflectionHelpers.callInstanceMethod(player, "currentHlsAdTimeline");
                Class<?> timelineType = Class.forName("androidx.media3.mpvplayer.HlsAdTimeline");
                var from = timelineType.getDeclaredMethod("from", String.class, String.class);
                from.setAccessible(true);
                Object selected = from.invoke(null, original, original.replace("#EXTINF:6,\nb.ts\n", ""));
                assertNotSame(before, selected);
                ReflectionHelpers.setField(lease, "directAdTimeline", selected);
                assertSame("the selected variant can finish preparing after commit", selected,
                        ReflectionHelpers.callInstanceMethod(player, "currentHlsAdTimeline"));
                ReflectionHelpers.setField(player, "currentPlayableUri", "https://media.example/different.m3u8");
                assertNotSame("never apply candidate cuts to another source", selected,
                        ReflectionHelpers.callInstanceMethod(player, "currentHlsAdTimeline"));
            } finally {
                player.bindCommittedVodAdTimeline(null);
                com.fongmi.android.tv.setting.Setting.putAdblock(adblock);
                player.release();
            }
        }
    }

    @Test public void mpvProjectionPreservesTheFormatUsedByOrdinaryPlayback() {
        for (String format : List.of("video/x-matroska", "video/webm", "video/mp2t", "application/octet-stream")) {
            var prepared = new SiteApi.PreparedVodPlayer(site, 4, site.getKey(), site.getApi(), site.getExt(), "line", "next",
                    VodConfig.getCid(), site.getHeader(), VodConfig.get().getFlags(), android.os.SystemClock.elapsedRealtime(),
                    "{\"parse\":0,\"format\":\"" + format + "\",\"url\":\"" + base + "/download.mp4\"}");
            var projected = SiteApi.prepareMpvPlaylistResult(prepared);
            assertNotNull("ordinary playback MIME must not be refused: " + format, projected);
            assertEquals(format, projected.getFormat());
        }
    }

    @Test public void mpvResolutionDoesNotMaintainASeparateContainerSuffixWhitelist() {
        for (String suffix : List.of("mkv", "webm", "ts", "flv", "avi", "custom")) {
            mediaPath = "/download." + suffix + "?sign=a|b";
            var prepared = SiteApi.preloadTypeFourPlayer(site.getKey(), "line", "next", call -> {},
                    call -> fail("MPV must use its own media parser, not EXO format probing"), true);
            assertNotNull("MPV candidate must not be rejected by suffix: " + suffix, prepared);
            assertEquals(base + mediaPath, SiteApi.prepareMpvPlaylistResult(prepared).getRealUrl());
        }
        assertEquals(0, probes.get());
        assertFalse(SiteApi.isMpvPreparedHttpUrl("http://127.0.0.1/episode.mkv"));
        assertFalse(SiteApi.isMpvPreparedHttpUrl("https://media.example/proxy/episode.mkv"));
    }

    @Test public void exoHttpRouteIgnoresSuffixButStillExcludesLocalResources() {
        assertTrue(SiteApi.isRemotePreparedHttpShape("https://example.invalid/media/stream?sign=a|b"));
        assertFalse(SiteApi.isRemoteDirectUrlShape("https://example.invalid/media/stream?sign=a|b"));
        assertTrue(SiteApi.isRemotePreparedHttpShape("https://example.invalid/media/stream.mkv"));
        assertFalse(SiteApi.isRemotePreparedHttpShape("http://127.0.0.1/media/stream"));
        assertFalse(SiteApi.isRemotePreparedHttpShape("https://example.invalid/proxy/stream"));
    }

    @Test public void remoteHostSharingLocalProxyPortIsAllowedWhileLocalDeviceProxyIsRejected() throws Exception {
        int previousPort = com.github.catvod.Proxy.getPort();
        String remoteHost = List.of("192.168.50.50", "10.23.45.67", "198.51.100.50", "203.0.113.17").stream()
                .filter(host -> {
                    try { return NetworkInterface.getByInetAddress(InetAddress.getByName(host)) == null; }
                    catch (java.io.IOException unavailable) { throw new AssertionError(unavailable); }
                }).findFirst().orElseThrow();
        try {
            com.github.catvod.Proxy.set(9979);
            String remote = "http://" + remoteHost + ":9979/play?vid=1";
            assertTrue(SiteApi.isRemotePreparedHttpShape(remote));
            assertTrue(SiteApi.isMpvPreparedHttpUrl(remote));
            assertTrue(SiteApi.isRemotePreparedHttpShape("https://media.example:9979/episode.mp4"));
            assertFalse(SiteApi.isRemotePreparedHttpShape("http://127.0.0.1:9979/play?vid=1"));
            assertFalse(SiteApi.isRemotePreparedHttpShape("http://" + remoteHost + ":9979/proxy?do=test"));
            assertFalse(SiteApi.isRemotePreparedHttpShape("http://" + HttpUrl.get(base).host() + ":9979/play?vid=1"));
        } finally { com.github.catvod.Proxy.set(previousPort); }
    }

    @Test public void mpvTypeFourWrappedByMultiThreadProxyAdmitsNextEpisodeOnUnmeteredWifiWithDataSaver() throws Exception {
        int previousPort = com.github.catvod.Proxy.getPort();
        var store = PlaybackAutoContextStore.process();
        long now = android.os.SystemClock.elapsedRealtime();
        var session = store.beginSession("p-mtpln-1", now);
        assertTrue("fixture must own a valid playback session", session.active());
        store.publishDeviceFacts(session, new com.fongmi.android.tv.player.PlaybackAutoContext.DeviceFacts(
                com.fongmi.android.tv.player.PlaybackAutoContext.Fact.withTtl(
                        com.fongmi.android.tv.player.PlaybackAutoContext.MemoryPressure.NORMAL,
                        com.fongmi.android.tv.player.PlaybackAutoContext.ValueSource.SYSTEM_API,
                        com.fongmi.android.tv.player.PlaybackAutoContext.Confidence.HIGH, now, 30_000L),
                com.fongmi.android.tv.player.PlaybackAutoContext.Fact.unknown(com.fongmi.android.tv.player.PlaybackAutoContext.MemorySnapshot.unknown()),
                com.fongmi.android.tv.player.PlaybackAutoContext.Fact.unknown(-1L),
                com.fongmi.android.tv.player.PlaybackAutoContext.Fact.withTtl(
                        com.fongmi.android.tv.player.PlaybackAutoContext.ThermalState.NOMINAL,
                        com.fongmi.android.tv.player.PlaybackAutoContext.ValueSource.SYSTEM_API,
                        com.fongmi.android.tv.player.PlaybackAutoContext.Confidence.HIGH, now, 30_000L),
                com.fongmi.android.tv.player.PlaybackAutoContext.Fact.withTtl(
                        com.fongmi.android.tv.player.PlaybackAutoContext.PowerState.NORMAL,
                        com.fongmi.android.tv.player.PlaybackAutoContext.ValueSource.SYSTEM_API,
                        com.fongmi.android.tv.player.PlaybackAutoContext.Confidence.HIGH, now, 30_000L),
                com.fongmi.android.tv.player.PlaybackAutoContext.Fact.withTtl(
                        com.fongmi.android.tv.player.PlaybackAutoContext.NetworkCost.UNMETERED,
                        com.fongmi.android.tv.player.PlaybackAutoContext.ValueSource.SYSTEM_CALLBACK,
                        com.fongmi.android.tv.player.PlaybackAutoContext.Confidence.HIGH, now, 30_000L),
                com.fongmi.android.tv.player.PlaybackAutoContext.Fact.withTtl(
                        new com.fongmi.android.tv.player.PlaybackAutoContext.NetworkSnapshot(
                                true, true, false, false,
                                com.fongmi.android.tv.player.PlaybackAutoContext.NetworkTransport.WIFI,
                                com.fongmi.android.tv.player.PlaybackAutoContext.DataSaverState.ENABLED),
                        com.fongmi.android.tv.player.PlaybackAutoContext.ValueSource.SYSTEM_CALLBACK,
                        com.fongmi.android.tv.player.PlaybackAutoContext.Confidence.HIGH, now, 30_000L)), now);
        var connectivity = App.get().getSystemService(ConnectivityManager.class);
        var caps = ShadowNetworkCapabilities.newInstance();
        var capShadow = Shadow.<ShadowNetworkCapabilities>extract(caps);
        capShadow.addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED);
        capShadow.addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED);
        Shadow.<ShadowConnectivityManager>extract(connectivity).setNetworkCapabilities(connectivity.getActiveNetwork(), caps);
        var defaults = com.fongmi.android.tv.server.proxy.ProxyRuntimeConfig.defaults();
        var config = new com.fongmi.android.tv.server.proxy.ProxyRuntimeConfig(
                defaults.schemaVersion(), true, com.fongmi.android.tv.server.proxy.ProxyRuntimeConfig.PortMode.AUTO, 0,
                defaults.serverWorkers(), defaults.connectionQueueCapacity(), defaults.rangeWorkers(),
                defaults.rangeConcurrency(), defaults.shardMode(), defaults.shardCount(), defaults.chunkSizeBytes(),
                defaults.maxSessions(), defaults.reorderWindowBlocks(), defaults.bufferBudgetBytes(),
                defaults.retryCount(), defaults.connectTimeoutMillis(), defaults.readTimeoutMillis(), defaults.fileThresholdBytes());
        var preload = new NextEpisodePreload();
        try {
            com.github.catvod.Proxy.set(9979);
            var running = com.fongmi.android.tv.server.proxy.MultiThreadProxy.apply(config);
            try (var reg = com.fongmi.android.tv.server.proxy.MultiThreadProxy.register(
                    "http://192.168.50.50:9979/play?vid=7671977923926051864", Map.of())) {
                var player = new androidx.media3.mpvplayer.MpvPlayer(App.get(), androidx.media3.mpvplayer.MpvPlayerConfig.builder(App.get()).build());
                player.setMediaItem(androidx.media3.common.MediaItem.fromUri(reg.url()));
                for (var entry : Map.<String, Object>of("currentPlayableUri", reg.url(), "fileLoaded", true,
                        "playWhenReady", true, "loading", false, "cachedDurationMs", 132_679L,
                        "cachedPositionMs", 114_091L,
                        "cachedCacheDurationMs", 18_588L, "cachedCacheEndMs", 132_679L,
                        "playbackState", Player.STATE_READY).entrySet()) {
                    ReflectionHelpers.setField(player, entry.getKey(), entry.getValue());
                }
                player.eventPropertyNode("demuxer-cache-state", "{\"eof-cached\":true,\"seekable-ranges\":[{\"start\":0,\"end\":132.679}]}");
                org.robolectric.shadows.ShadowLooper.shadowMainLooper().idle();
                ReflectionHelpers.callInstanceMethod(player, "invalidateState");
                assertEquals("fixture must reproduce the observed full buffer", 132_679L, player.getBufferedPosition());
                preload.tick(player, new NextEpisodePreload.Target("work", site.getKey(), "line", "current", "line", "next"),
                        now, true, true, true, false);
                assertTrue("MultiThreadProxy-wrapped LAN type_four must be admitted on unmetered Wi-Fi, lastPhase="
                        + ReflectionHelpers.getField(preload, "lastPhase"),
                        ReflectionHelpers.<Boolean>getField(preload, "foregroundAdmitted"));
                assertNotEquals("unsupported_current_route", ReflectionHelpers.getField(preload, "lastPhase"));
                assertNotEquals("auto_data-saver", ReflectionHelpers.getField(preload, "lastPhase"));

                String unregistered = "http://127.0.0.1:" + running.actualPort() + "/v1/stream/not-registered";
                player.setMediaItem(androidx.media3.common.MediaItem.fromUri(unregistered));
                ReflectionHelpers.setField(player, "currentPlayableUri", unregistered);
                ReflectionHelpers.callInstanceMethod(player, "invalidateState");
                preload.tick(player, new NextEpisodePreload.Target("work", site.getKey(), "line", "current", "line", "next"),
                        now + 100, true, true, true, false);
                assertFalse("unregistered loopback URL must remain rejected",
                        ReflectionHelpers.<Boolean>getField(preload, "foregroundAdmitted"));
                assertEquals("unsupported_current_route", ReflectionHelpers.getField(preload, "lastPhase"));
            }
        } finally {
            preload.reset();
            org.robolectric.shadows.ShadowLooper.shadowMainLooper().idle();
            com.fongmi.android.tv.server.proxy.MultiThreadProxy.stop();
            com.github.catvod.Proxy.set(previousPort);
        }
    }

    @Test public void pythonRegisteredStreamCannotFallBackToLegacyHelper() throws Exception {
        try (var fixture = new RegisteredPreloadFixture(true)) {
            fixture.tick(fixture.registration.url());
            assertTrue("active registration is admitted", ReflectionHelpers.<Boolean>getField(fixture.owner, "foregroundAdmitted"));
            String stream = fixture.registration.url();
            fixture.tick(stream + "?extra=1");
            assertFalse("modified active stream must not inherit helper trust", ReflectionHelpers.<Boolean>getField(fixture.owner, "foregroundAdmitted"));
            fixture.revoke(true);
            fixture.tick(stream);
            assertFalse("expired stream must not inherit helper trust", ReflectionHelpers.<Boolean>getField(fixture.owner, "foregroundAdmitted"));
            fixture.registration.close();
            for (String uri : List.of(stream, stream + "?extra=1", stream.replaceFirst("/v1/stream/.*", "/v1/stream/unknown"))) {
                fixture.tick(uri);
                assertFalse("reserved stream must not inherit legacy helper trust: " + uri,
                        ReflectionHelpers.<Boolean>getField(fixture.owner, "foregroundAdmitted"));
                assertNull(ReflectionHelpers.getField(fixture.owner, "localProxyOrigin"));
            }
            fixture.tick("http://127.0.0.1:" + fixture.port + "/proxy/current");
            assertTrue("real legacy helper still admits a complete tail after reset",
                    ReflectionHelpers.<Boolean>getField(fixture.owner, "foregroundAdmitted"));
        }
    }

    @Test public void registeredStreamRevocationBlocksWorkerWithoutAnotherTick() throws Exception {
        for (boolean expired : List.of(false, true)) {
        try (var fixture = new RegisteredPreloadFixture(false)) {
            fixture.tick(fixture.registration.url());
            Object job = fixture.job();
            assertTrue("registered job starts available", ReflectionHelpers.<Boolean>callInstanceMethod(job, "available"));
            fixture.revoke(expired);
            int before = resolverCalls.get();
            var available = new java.util.concurrent.atomic.AtomicReference<Boolean>();
            Thread worker = new Thread(() -> {
                available.set(ReflectionHelpers.callInstanceMethod(job, "available"));
                ((Runnable) job).run();
            });
            worker.start(); worker.join(5_000);
            assertFalse("bounded background validity check completed", worker.isAlive());
            assertEquals("revoked registration must block background work without a tick", Boolean.FALSE, available.get());
            org.robolectric.shadows.ShadowLooper.idleMainLooper();
            assertEquals("revoked worker must not contact next-episode resolver", before, resolverCalls.get());
        }
        }
    }

    @Test public void registeredStreamRevocationBlocksPublicationWithoutAnotherTick() throws Exception {
        for (boolean expired : List.of(false, true)) {
        try (var fixture = new RegisteredPreloadFixture(false)) {
            mode = "mpv-sniff";
            var raw = SiteApi.preloadTypeFourPlayer(site.getKey(), "line", "next", call -> {}, null, true);
            assertNotNull(raw);
            fixture.tick(fixture.registration.url());
            Object job = fixture.job();
            var publish = job.getClass().getDeclaredMethod("publishPrepared", SiteApi.PreparedVodPlayer.class, NextEpisodePreload.PlaylistDraft.class);
            publish.setAccessible(true);
            publish.invoke(job, raw, null);
            assertSame("active registration permits publication", raw, ReflectionHelpers.getField(fixture.owner, "heldRaw"));
            ReflectionHelpers.callInstanceMethod(fixture.owner, "clearResolved");
            fixture.revoke(expired);
            publish.invoke(job, raw, null);
            assertNull("revoked registration must reject publication without a tick", ReflectionHelpers.getField(fixture.owner, "heldRaw"));
        }
        }
    }

    private final class RegisteredPreloadFixture implements AutoCloseable {
        final NextEpisodePreload owner = new NextEpisodePreload();
        final NextEpisodePreload.Target target = new NextEpisodePreload.Target("work", site.getKey(), "line", "current", "line", "next");
        final com.fongmi.android.tv.server.proxy.ProxyStreamRegistration registration;
        final Player player;
        final int port;
        androidx.media3.common.MediaItem item;
        Object job;

        RegisteredPreloadFixture(boolean python) throws Exception {
            if (python) { site.setType(3); site.setApi("https://fixture.test/site.py"); }
            var store = PlaybackAutoContextStore.process();
            long now = android.os.SystemClock.elapsedRealtime();
            var session = store.beginSession("p-regscope-1", now);
        store.publishDeviceFacts(session, new com.fongmi.android.tv.player.PlaybackAutoContext.DeviceFacts(
                com.fongmi.android.tv.player.PlaybackAutoContext.Fact.withTtl(
                        com.fongmi.android.tv.player.PlaybackAutoContext.MemoryPressure.NORMAL,
                        com.fongmi.android.tv.player.PlaybackAutoContext.ValueSource.SYSTEM_API,
                        com.fongmi.android.tv.player.PlaybackAutoContext.Confidence.HIGH, now, 30_000L),
                com.fongmi.android.tv.player.PlaybackAutoContext.Fact.unknown(com.fongmi.android.tv.player.PlaybackAutoContext.MemorySnapshot.unknown()),
                com.fongmi.android.tv.player.PlaybackAutoContext.Fact.unknown(-1L),
                com.fongmi.android.tv.player.PlaybackAutoContext.Fact.withTtl(
                        com.fongmi.android.tv.player.PlaybackAutoContext.ThermalState.NOMINAL,
                        com.fongmi.android.tv.player.PlaybackAutoContext.ValueSource.SYSTEM_API,
                        com.fongmi.android.tv.player.PlaybackAutoContext.Confidence.HIGH, now, 30_000L),
                com.fongmi.android.tv.player.PlaybackAutoContext.Fact.withTtl(
                        com.fongmi.android.tv.player.PlaybackAutoContext.PowerState.NORMAL,
                        com.fongmi.android.tv.player.PlaybackAutoContext.ValueSource.SYSTEM_API,
                        com.fongmi.android.tv.player.PlaybackAutoContext.Confidence.HIGH, now, 30_000L),
                com.fongmi.android.tv.player.PlaybackAutoContext.Fact.withTtl(
                        com.fongmi.android.tv.player.PlaybackAutoContext.NetworkCost.UNMETERED,
                        com.fongmi.android.tv.player.PlaybackAutoContext.ValueSource.SYSTEM_CALLBACK,
                        com.fongmi.android.tv.player.PlaybackAutoContext.Confidence.HIGH, now, 30_000L),
                com.fongmi.android.tv.player.PlaybackAutoContext.Fact.withTtl(
                        new com.fongmi.android.tv.player.PlaybackAutoContext.NetworkSnapshot(
                                true, true, false, false,
                                com.fongmi.android.tv.player.PlaybackAutoContext.NetworkTransport.WIFI,
                                com.fongmi.android.tv.player.PlaybackAutoContext.DataSaverState.ENABLED),
                        com.fongmi.android.tv.player.PlaybackAutoContext.ValueSource.SYSTEM_CALLBACK,
                        com.fongmi.android.tv.player.PlaybackAutoContext.Confidence.HIGH, now, 30_000L)), now);
        var connectivity = App.get().getSystemService(ConnectivityManager.class);
        var caps = ShadowNetworkCapabilities.newInstance();
        var capShadow = Shadow.<ShadowNetworkCapabilities>extract(caps);
        capShadow.addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED);
        capShadow.addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED);
        Shadow.<ShadowConnectivityManager>extract(connectivity).setNetworkCapabilities(connectivity.getActiveNetwork(), caps);
            var defaults = com.fongmi.android.tv.server.proxy.ProxyRuntimeConfig.defaults();
            int bound = -1;
            for (int candidate = 5000; candidate <= 5009; candidate++) {
                var config = new com.fongmi.android.tv.server.proxy.ProxyRuntimeConfig(
                        defaults.schemaVersion(), true, com.fongmi.android.tv.server.proxy.ProxyRuntimeConfig.PortMode.FIXED, candidate,
                        defaults.serverWorkers(), defaults.connectionQueueCapacity(), defaults.rangeWorkers(),
                        defaults.rangeConcurrency(), defaults.shardMode(), defaults.shardCount(), defaults.chunkSizeBytes(),
                        defaults.maxSessions(), defaults.reorderWindowBlocks(), defaults.bufferBudgetBytes(),
                        defaults.retryCount(), defaults.connectTimeoutMillis(), defaults.readTimeoutMillis(), defaults.fileThresholdBytes());
                try { bound = com.fongmi.android.tv.server.proxy.MultiThreadProxy.apply(config).actualPort(); break; }
                catch (java.io.IOException occupied) { if (candidate == 5009) throw occupied; }
            }
            port = bound;
            registration = com.fongmi.android.tv.server.proxy.MultiThreadProxy.register("https://media.example/current.mp4", Map.of());
            Thread applicationThread = Thread.currentThread();
            player = (Player) java.lang.reflect.Proxy.newProxyInstance(Player.class.getClassLoader(), new Class<?>[]{Player.class},
                    (proxy, method, args) -> {
                        if (Thread.currentThread() != applicationThread) throw new AssertionError("background Player access: " + method.getName());
                        return switch (method.getName()) {
                            case "getCurrentMediaItem" -> item;
                            case "getDuration", "getBufferedPosition" -> 75_000L;
                            case "getCurrentPosition" -> 68_000L;
                            case "getTotalBufferedDuration" -> 7_000L;
                            case "getPlaybackState" -> Player.STATE_READY;
                            case "getPlaybackParameters" -> androidx.media3.common.PlaybackParameters.DEFAULT;
                            case "isPlaying" -> true;
                            default -> method.getReturnType() == boolean.class ? false : null;
                        };
                    });
        }

        void tick(String uri) {
            item = androidx.media3.common.MediaItem.fromUri(uri);
            owner.tick(player, target, android.os.SystemClock.elapsedRealtime(), true, true, true, false);
        }

        Object job() throws Exception {
            var constructor = Class.forName(NextEpisodePreload.class.getName() + "$Job").getDeclaredConstructors()[0];
            constructor.setAccessible(true);
            job = constructor.newInstance(owner, player, target, PlaybackAutoContextStore.process().snapshot().session(),
                    null, false, true, true, true, null);
            ReflectionHelpers.setStaticField(NextEpisodePreload.class, "active", job);
            return job;
        }

        void revoke(boolean expired) {
            if (!expired) { registration.close(); return; }
            var controller = ReflectionHelpers.getStaticField(com.fongmi.android.tv.server.proxy.MultiThreadProxy.class, "CONTROLLER");
            var server = ReflectionHelpers.getField(controller, "server");
            var registry = ReflectionHelpers.getField(server, "targets");
            Map<String, Object> targets = ReflectionHelpers.getField(registry, "targets");
            String id = HttpUrl.get(registration.url()).pathSegments().get(2);
            synchronized (ReflectionHelpers.getField(registry, "lock")) {
                ReflectionHelpers.setField(targets.get(id), "expiresAtMillis", System.currentTimeMillis() - 1);
            }
        }

        @Override public void close() {
            owner.reset();
            if (job != null) ReflectionHelpers.setStaticField(NextEpisodePreload.class, "active", null);
            registration.close();
            com.fongmi.android.tv.server.proxy.MultiThreadProxy.stop();
        }
    }

    @Test public void preparedMediaRefusesDnsAliasesToTheDeviceServiceBeforeHttp() throws Exception {
        int previousPort = com.github.catvod.Proxy.getPort();
        var local = InetAddress.getByName(HttpUrl.get(base).host());
        var alias = HttpUrl.get(base).newBuilder().host("device-service.example.test").encodedPath("/seed").build();
        var aliasClient = client.newBuilder().dns(host -> List.of(local)).build();
        try {
            com.github.catvod.Proxy.set(server.getPort() == 65535 ? 65534 : server.getPort() + 1);
            try (var response = SiteApi.preparedMediaClient(aliasClient, alias, null)
                    .newCall(new Request.Builder().url(alias).build()).execute()) {
                assertEquals("same-device media on a different service port stays playable", 204, response.code());
            }
            int before = server.getRequestCount();
            com.github.catvod.Proxy.set(server.getPort());
            assertThrows(java.io.IOException.class, () -> {
                try (var ignored = SiteApi.preparedMediaClient(aliasClient, alias, null)
                        .newCall(new Request.Builder().url(alias).build()).execute()) {
                    fail("prepared request must not reach the device service via DNS");
                }
            });
            assertEquals("no HTTP request may reach the protected listener", before, server.getRequestCount());
        } finally { com.github.catvod.Proxy.set(previousPort); }
    }

    @Test public void typeFourResolverRefusesDnsAliasesToTheDeviceServiceBeforeHttp() throws Exception {
        int previousPort = com.github.catvod.Proxy.getPort();
        var local = InetAddress.getByName(HttpUrl.get(base).host());
        site.setApi(HttpUrl.get(base).newBuilder().host("device-service.example.test").encodedPath("/api").build().toString());
        ReflectionHelpers.setField(OkHttp.get(), "player", client.newBuilder().dns(host -> List.of(local)).build());
        try {
            com.github.catvod.Proxy.set(server.getPort());
            int before = server.getRequestCount();
            assertNull("type-four speculative resolve must not contact the device service",
                    SiteApi.preloadTypeFourPlayer(site.getKey(), "line", "next", call -> {}, null, true));
            assertEquals(before, server.getRequestCount());
        } finally { com.github.catvod.Proxy.set(previousPort); }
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
        var prepared = resolve(call -> {});
        assertNotNull("header conflict does not discard safe raw", prepared);
        assertNull(prepared.verifiedMedia());
        assertNull(SiteApi.prepareExoPlaylistResult(prepared, call -> fail("conflicting headers stay ineligible"), true));
        assertNull(SiteApi.prepareMpvPlaylistResult(prepared));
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
        var owner = new NextEpisodePreload();
        ReflectionHelpers.setField(owner, "foregroundAdmitted", true);
        ReflectionHelpers.setField(owner, "sampledAt", android.os.SystemClock.elapsedRealtime());
        Runnable job = (Runnable) constructor.newInstance(owner, null, target,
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
