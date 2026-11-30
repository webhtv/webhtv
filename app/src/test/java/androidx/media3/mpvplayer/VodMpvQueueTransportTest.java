package androidx.media3.mpvplayer;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.Proxy;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import okhttp3.Call;
import okhttp3.Interceptor;
import okhttp3.MediaType;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;
import okio.Buffer;
import okio.Okio;
import okio.Source;
import okio.Timeout;

public class VodMpvQueueTransportTest {

    private static final String MP4 = "https://media.example/next.mp4?signature=private";
    private static final String HLS = "https://media.example/hls/next.m3u8?signature=private";
    private static final String LEASE = "http://127\\.0\\.0\\.1:[0-9]+/mpv-vod-queue/"
            + "[a-f0-9]{8}-[a-f0-9]{4}-4[a-f0-9]{3}-[89ab][a-f0-9]{3}-[a-f0-9]{12}/";
    private static final byte[] VIDEO = {
            0, 0, 0, 16, 'f', 't', 'y', 'p', 'i', 's', 'o', 'm', 0, 0, 0, 1,
            0, 0, 0, 8, 'm', 'd', 'a', 't'
    };
    private static final String MEDIA_PLAYLIST = "#EXTM3U\n#EXT-X-TARGETDURATION:6\n";

    @Test
    public void opaqueDownloadBecomesMp4LeaseOnlyAfterMediaProof() throws Exception {
        String opaque = "https://media.example/download?signature=fixture%7Cvalue";
        List<Request> upstream = new CopyOnWriteArrayList<>();
        try (var lease = open(opaque, Map.of("User-Agent", "item-agent"), request -> {
            upstream.add(request);
            return video(request);
        })) {
            assertTrue(lease.playbackUrl().matches(LEASE + "index\\.mp4"));
            assertFalse("prefix verification is not native prefetch", lease.hasNativeMediaRequest());
            try (var input = local(lease.playbackUrl()).getInputStream()) {
                assertArrayEquals(VIDEO, input.readAllBytes());
            }
            assertTrue(lease.hasNativeMediaRequest());
            assertEquals("fixture|value", upstream.get(0).url().queryParameter("signature"));
            assertEquals(upstream.get(0).url(), upstream.get(1).url());
        }
        assertThrows(IOException.class, () -> open(opaque, Map.of(), request -> playlist(request, MEDIA_PLAYLIST)));
    }

    @Test
    public void unknownTotalAllowsStartBasedRangesButCannotProveASuffix() throws Exception {
        try (var lease = open(MP4, Map.of(), request -> {
            Response response = video(request);
            String range = response.header("Content-Range", "");
            return response.code() != 206 ? response : response.newBuilder()
                    .header("Content-Range", range.replace("bytes ", "Bytes ").replace("/24", "/*")).build();
        })) {
            HttpURLConnection forward = local(lease.playbackUrl());
            forward.setRequestProperty("Range", "bytes=16-");
            try (var body = forward.getInputStream()) {
                assertEquals(206, forward.getResponseCode());
                assertEquals("Bytes 16-23/*", forward.getHeaderField("Content-Range"));
                assertArrayEquals(Arrays.copyOfRange(VIDEO, 16, 24), body.readAllBytes());
            }
            HttpURLConnection suffix = local(lease.playbackUrl());
            suffix.setRequestProperty("Range", "bytes=-4");
            assertEquals(502, suffix.getResponseCode());
            suffix.disconnect();
        }
        assertThrows(IOException.class, () -> open(MP4, Map.of(), request -> video(request).newBuilder()
                .header("Content-Range", "bytes 1-16/*").build()));
    }

    @Test
    public void mp4AdmissionProbeAndNativeHeadDoNotCountAsMediaRead() throws Exception {
        try (var lease = open(MP4, Map.of(), VodMpvQueueTransportTest::video)) {
            assertEquals(null, lease.queueEvidence().firstMediaRead());
            var head = local(lease.playbackUrl());
            head.setRequestMethod("HEAD");
            assertEquals(200, head.getResponseCode());
            head.disconnect();
            assertEquals(null, lease.queueEvidence().firstMediaRead());
            try (var body = local(lease.playbackUrl()).getInputStream()) {
                assertArrayEquals(VIDEO, body.readAllBytes());
            }
            assertTrue(lease.queueEvidence().firstMediaRead().bytes() > 0);
        }
    }

    @Test
    public void hlsByteRangeSharedWithMapIsNotConclusiveMediaEvidence() throws Exception {
        String manifest = MEDIA_PLAYLIST + "#EXT-X-MAP:URI=\"shared.mp4\",BYTERANGE=\"16@0\"\n"
                + "#EXTINF:6,\n#EXT-X-BYTERANGE:8@16\nshared.mp4\n#EXT-X-ENDLIST\n";
        try (var lease = open(HLS, Map.of(), request -> request.url().encodedPath().endsWith(".m3u8")
                ? playlist(request, manifest) : video(request))) {
            String localPath;
            try (var body = local(lease.playbackUrl()).getInputStream()) {
                localPath = new String(body.readAllBytes(), StandardCharsets.UTF_8).lines()
                        .filter(line -> !line.isBlank() && !line.startsWith("#")).findFirst().orElseThrow();
            }
            var segment = local(URI.create(lease.playbackUrl()).resolve(localPath).toString());
            segment.setRequestProperty("Range", "bytes=0-15");
            try (var body = segment.getInputStream()) { assertEquals(16, body.readAllBytes().length); }
            assertEquals(null, lease.queueEvidence().firstMediaRead());
        }
    }

    @Test
    public void failedAdmissionRetainsHttpStatusWithoutExposingCredentialsOrBody() {
        IOException refused = assertThrows(IOException.class, () -> open(MP4,
                Map.of("Authorization", "fixture-credential"), request ->
                        answer(request, 403, "text/plain", "fixture-response".getBytes(StandardCharsets.US_ASCII)).build()));
        assertEquals("Queue transport refused: http_403", refused.getMessage());
        assertEquals("same_origin", VodMpvQueueTransport.refusalDestination(refused));
        assertEquals(null, refused.getCause());
    }

    @Test
    public void mp4LeaseStreamsToEofAndPreservesSingleRangeSemantics() throws Exception {
        List<Request> upstream = new CopyOnWriteArrayList<>();
        VodMpvQueueTransport lease = open(MP4, Map.of("User-Agent", "item-agent"), request -> {
            upstream.add(request);
            return video(request);
        });
        String playback = lease.playbackUrl();
        try (lease) {
            assertTrue(playback.matches(LEASE + "index\\.mp4"));
            HttpURLConnection full = local(playback);
            full.setRequestProperty("Authorization", "must-not-forward");
            full.setRequestProperty("Cookie", "must-not-forward");
            full.setRequestProperty("User-Agent", "must-not-forward");
            assertEquals(200, full.getResponseCode());
            assertEquals(VIDEO.length, full.getContentLength());
            try (var body = full.getInputStream()) {
                assertArrayEquals(VIDEO, body.readAllBytes());
                assertEquals(-1, body.read());
            }
            assertEquals("item-agent", upstream.get(1).header("User-Agent"));
            assertEquals(null, upstream.get(1).header("Authorization"));
            assertEquals(null, upstream.get(1).header("Cookie"));

            HttpURLConnection range = local(playback);
            range.setRequestProperty("Range", "bytes=16-");
            assertEquals(206, range.getResponseCode());
            assertEquals("bytes 16-23/24", range.getHeaderField("Content-Range"));
            try (var body = range.getInputStream()) {
                assertArrayEquals(Arrays.copyOfRange(VIDEO, 16, 24), body.readAllBytes());
            }
            HttpURLConnection tail = local(playback);
            tail.setRequestProperty("Range", "bytes=-4");
            try (var body = tail.getInputStream()) {
                assertEquals(206, tail.getResponseCode());
                assertArrayEquals(Arrays.copyOfRange(VIDEO, 20, 24), body.readAllBytes());
            }
            HttpURLConnection head = local(playback);
            head.setRequestMethod("HEAD");
            assertEquals(200, head.getResponseCode());
            assertEquals(VIDEO.length, head.getContentLength());
            try (var body = head.getInputStream()) {
                assertEquals(-1, body.read());
            }
            HttpURLConnection outside = local(playback);
            outside.setRequestProperty("Range", "bytes=200-");
            assertEquals(416, outside.getResponseCode());
            assertEquals("bytes */24", outside.getHeaderField("Content-Range"));
            outside.disconnect();
            int prior = upstream.size();
            HttpURLConnection multiple = local(playback);
            multiple.setRequestProperty("Range", "bytes=0-1,4-5");
            assertEquals(416, multiple.getResponseCode());
            multiple.disconnect();
            assertEquals(prior, upstream.size());
        }
        lease.close();
        assertThrows(IOException.class, () -> local(playback).getResponseCode());
    }

    @Test
    public void hlsLeasePreservesOriginalSegmentsWhenPlanHasSourceTimelineCuts() throws Exception {
        String first = "#EXTINF:6,\na.ts\n";
        String last = "#EXTINF:6,\nc.ts\n#EXT-X-ENDLIST\n";
        String original = MEDIA_PLAYLIST + first + "#EXTINF:6,\nspot.ts\n" + last;
        String filtered = MEDIA_PLAYLIST + first + last;
        try (var lease = VodMpvQueueTransport.open(HLS, Map.of(), chain -> playlist(chain.request(), original), text -> text)) {
            assertEquals(Boolean.TRUE, lease.hlsAdblockAtPrepare());
            try (var stream = local(lease.playbackUrl()).getInputStream()) {
                String prepared = new String(stream.readAllBytes(), StandardCharsets.UTF_8);
                assertEquals(3L, prepared.lines().filter(line -> line.startsWith("#EXTINF:")).count());
            }
        }
        try (var lease = VodMpvQueueTransport.open(HLS, Map.of(), chain -> playlist(chain.request(), original), text -> filtered);
             var stream = local(lease.playbackUrl()).getInputStream()) {
            String prepared = new String(stream.readAllBytes(), StandardCharsets.UTF_8);
            assertEquals(3L, prepared.lines().filter(line -> line.startsWith("#EXTINF:")).count());
            assertTrue(prepared.contains("/resource/1.ts"));
            assertTrue(prepared.contains("#EXT-X-ENDLIST"));
            assertEquals(List.of(new HlsAdTimeline.Range(6000, 12000)), lease.adTimeline().ranges());
            assertEquals(12000, lease.adTimeline().skipTargetMs(7000));
            assertEquals(14000, lease.adTimeline().skipTargetMs(14000));
        }
    }

    @Test
    public void adPlanningExceptionStillRefusesTheLease() {
        IOException refusal = assertThrows(IOException.class, () -> VodMpvQueueTransport.open(HLS, Map.of(),
                chain -> playlist(chain.request(), MEDIA_PLAYLIST + "#EXTINF:6,\na.ts\n#EXT-X-ENDLIST\n"),
                ignored -> { throw new IllegalArgumentException("fixture detail"); }));
        assertEquals("hls_ad_policy_unavailable", VodMpvQueueTransport.refusalReason(refusal));
        assertFalse(refusal.getMessage().contains("fixture detail"));
    }

    @Test
    public void masterWithMultipleVariantsDoesNotFetchAnyChild() {
        List<Request> upstream = new CopyOnWriteArrayList<>();
        String master = "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=540000\na.m3u8\n"
                + "#EXT-X-STREAM-INF:BANDWIDTH=720000\nb.m3u8\n";
        assertThrows(IOException.class, () -> open(HLS, Map.of(), request -> {
            upstream.add(request);
            return playlist(request, master);
        }));
        assertEquals(1, upstream.size());
    }

    @Test
    public void deniedRedirectReportsOnlyTheDestinationClass() {
        var error = assertThrows(IOException.class, () -> open(MP4, Map.of(), request ->
                request.url().host().equals("media.example")
                        ? redirect(request, "https://cdn.example/fixture?private=fixture")
                        : answer(request, 403, "text/plain", new byte[0]).build()));
        assertEquals("http_403", VodMpvQueueTransport.refusalReason(error));
        assertEquals("cross_origin", VodMpvQueueTransport.refusalDestination(error));
        assertFalse(error.getMessage().contains("fixture"));
    }

    @Test
    public void singleVariantMasterUsesTheFinalMediaPlaylistBase() throws Exception {
        List<Request> upstream = new CopyOnWriteArrayList<>();
        try (var lease = open(HLS, Map.of(), request -> {
            upstream.add(request);
            if (request.url().encodedPath().endsWith("/next.m3u8")) {
                return playlist(request, "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=540000,CODECS=\"avc1.64001e,mp4a.40.2\"\n"
                        + "variant/finite.m3u8\n");
            }
            return playlist(request, MEDIA_PLAYLIST + "#EXTINF:6,\nsegment.ts\n#EXT-X-ENDLIST\n");
        })) {
            assertEquals(2, upstream.size());
            assertEquals("/hls/variant/finite.m3u8", upstream.get(1).url().encodedPath());
            try (var body = local(lease.playbackUrl()).getInputStream()) {
                String text = new String(body.readAllBytes(), StandardCharsets.UTF_8);
                assertTrue(text.contains("#EXTINF:6,"));
                assertTrue(text.contains("/resource/0.ts"));
                assertFalse(text.contains("variant/finite.m3u8"));
                assertFalse(text.contains("#EXT-X-STREAM-INF"));
            }
        }
    }

    @Test
    public void crossOriginProbeUsesPublicUaWithoutSharingSourceHeaders() throws Exception {
        List<Request> upstream = new CopyOnWriteArrayList<>();
        Map<String, String> headers = Map.of("User-Agent", "KnownPlayAgent", "Authorization", "origin-credential",
                "Cookie", "origin-cookie", "X-Playback-Token", "origin-token", "Referer", "https://source.example/");
        try (var lease = open(MP4, headers, request -> {
            upstream.add(request);
            if (request.url().host().equals("media.example")) return redirect(request, "https://cdn.example/asset");
            return "KnownPlayAgent".equals(request.header("User-Agent")) ? video(request)
                    : answer(request, 403, "text/plain", new byte[0]).build();
        })) {
            try (var body = local(lease.playbackUrl()).getInputStream()) {
                assertArrayEquals(VIDEO, body.readAllBytes());
            }
        }
        var foreign = upstream.stream().filter(request -> request.url().host().equals("cdn.example")).toList();
        assertTrue(foreign.size() >= 2);
        for (Request request : foreign) {
            assertEquals("KnownPlayAgent", request.header("User-Agent"));
            for (String field : List.of("Authorization", "Cookie", "X-Playback-Token", "Referer"))
                assertEquals(null, request.header(field));
        }
    }

    @Test
    public void scopedCredentialsSurviveOnlyOnTheirOriginalOrigin() throws Exception {
        List<Request> upstream = new CopyOnWriteArrayList<>();
        try (VodMpvQueueTransport lease = open(MP4, Map.of("Authorization", "auth", "Cookie", "private",
                "X-Playback-Token", "custom", "Referer", "https://only-for-origin.example/"), request -> {
            upstream.add(request);
            if (request.url().encodedPath().equals("/next.mp4")) return redirect(request, "/same.mp4");
            if (request.url().encodedPath().equals("/same.mp4")) {
                return redirect(request, "https://cdn.example/asset");
            }
            return video(request).newBuilder().header("Set-Cookie", "secret=cdn").build();
        })) {
            HttpURLConnection playback = local(lease.playbackUrl());
            try (var body = playback.getInputStream()) {
                assertArrayEquals(VIDEO, body.readAllBytes());
            }
            assertEquals(null, playback.getHeaderField("Location"));
            assertEquals(null, playback.getHeaderField("Set-Cookie"));
        }
        assertTrue(upstream.size() >= 4);
        assertEquals("auth", upstream.get(1).header("Authorization"));
        assertEquals("private", upstream.get(1).header("Cookie"));
        assertEquals("custom", upstream.get(1).header("X-Playback-Token"));
        for (Request request : upstream) {
            if (!request.url().host().equals("cdn.example")) continue;
            for (String header : List.of("Authorization", "Cookie", "X-Playback-Token", "Referer")) {
                assertEquals(null, request.header(header));
            }
            assertEquals("identity", request.header("Accept-Encoding"));
        }
    }

    @Test
    public void untrustedRootsRedirectsAndLocalRoutesAreDenied() throws Exception {
        for (String input : List.of("file:///tmp/next.mp4", "http://127.0.0.1/next.mp4", "http://0.0.0.0/next.mp4",
                "https://media.example/proxy/next.mp4", "https://media.example/next.mp4?do=fetch",
                "https://member@media.example/next.mp4", "https://media.example/next.ts")) {
            assertThrows(IOException.class, () -> open(input, Map.of(), request -> {
                throw new AssertionError("An untrusted root reached the upstream exchange");
            }));
        }
        List<Request> upstream = new CopyOnWriteArrayList<>();
        assertThrows(IOException.class, () -> open(MP4, Map.of(), request -> {
            upstream.add(request);
            return redirect(request, "http://localhost/next.mp4");
        }));
        assertEquals(1, upstream.size());
        try (VodMpvQueueTransport lease = open(MP4, Map.of(), VodMpvQueueTransportTest::video)) {
            String root = lease.playbackUrl();
            assertEquals(404, local(root.replace("index.mp4", "unknown")).getResponseCode());
            assertEquals(404, local(root.replace("/mpv-vod-queue/", "/wrong-token/")).getResponseCode());
            HttpURLConnection post = local(root);
            post.setRequestMethod("POST");
            assertEquals(405, post.getResponseCode());
            post.disconnect();
        }
    }

    @Test
    public void anyLocalOrLoopbackDnsAnswerRejectsTheWholeLookup() throws Exception {
        InetAddress remote = InetAddress.getByAddress(new byte[]{8, 8, 8, 8});
        assertEquals(List.of(remote), VodMpvQueueTransport.requirePublicAddresses(List.of(remote)));
        for (String address : List.of("127.0.0.1", "0.0.0.0", "::1", "::", "169.254.1.2", "10.1.2.3")) {
            InetAddress local = InetAddress.getByName(address);
            assertThrows(IOException.class, () -> VodMpvQueueTransport.requirePublicAddresses(List.of(remote, local)));
        }
    }

    @Test
    public void vodPlaylistRewritesOnlyBoundedFixedResourcesAgainstFinalUrl() throws Exception {
        List<Request> upstream = new CopyOnWriteArrayList<>();
        String manifest = MEDIA_PLAYLIST + "#EXT-X-MAP:URI=\"init.mp4?secret=init\"\n"
                + "#EXTINF:6,\n#EXT-X-BYTERANGE:8@16\nsegment.m4s?secret=segment\n#EXT-X-ENDLIST\n";
        try (VodMpvQueueTransport lease = open(HLS, Map.of("Authorization", "origin-only"), request -> {
            upstream.add(request);
            if (request.url().host().equals("media.example")) {
                return redirect(request, "https://cdn.example/vod/episode.m3u8?secret=manifest");
            }
            if (request.url().encodedPath().endsWith(".m3u8")) return playlist(request, manifest);
            return video(request);
        })) {
            assertTrue(lease.playbackUrl().matches(LEASE + "index\\.m3u8"));
            String rewritten;
            try (var body = local(lease.playbackUrl()).getInputStream()) {
                rewritten = new String(body.readAllBytes(), StandardCharsets.UTF_8);
            }
            assertEquals(null, lease.queueEvidence().firstMediaRead());
            assertTrue(rewritten.contains("#EXT-X-BYTERANGE:8@16\n"));
            assertTrue(rewritten.contains("#EXT-X-ENDLIST"));
            assertFalse(rewritten.contains("secret="));
            assertFalse(rewritten.contains("cdn.example"));
            String[] lines = rewritten.split("\n");
            String map = Arrays.stream(lines).filter(line -> line.startsWith("#EXT-X-MAP:")).findFirst().orElseThrow();
            String init = map.split("\"")[1];
            String segment = Arrays.stream(lines).filter(line -> !line.isEmpty() && line.charAt(0) != '#')
                    .findFirst().orElseThrow();
            URI root = URI.create(lease.playbackUrl());
            String leasePath = root.getPath().replace("index.m3u8", "");
            assertTrue(root.resolve(init).getPath().startsWith(leasePath));
            assertTrue(root.resolve(segment).getPath().startsWith(leasePath));
            assertTrue(root.resolve(init).getPath().endsWith(".mp4"));
            assertTrue(root.resolve(segment).getPath().endsWith(".mp4"));
            try (var body = local(root.resolve(init).toString()).getInputStream()) {
                assertArrayEquals(VIDEO, body.readAllBytes());
            }
            assertEquals(null, lease.queueEvidence().firstMediaRead());
            HttpURLConnection ranged = local(root.resolve(segment).toString());
            ranged.setRequestProperty("Range", "bytes=16-23");
            assertEquals(206, ranged.getResponseCode());
            try (var body = ranged.getInputStream()) {
                assertArrayEquals(Arrays.copyOfRange(VIDEO, 16, 24), body.readAllBytes());
            }
            assertTrue(lease.queueEvidence().firstMediaRead().bytes() > 0);
            Request target = upstream.get(upstream.size() - 1);
            assertEquals("/vod/segment.m4s", target.url().encodedPath());
            assertEquals("segment", target.url().queryParameter("secret"));
            assertEquals(null, target.header("Authorization"));
        }
    }

    @Test
    public void liveMasterNestedUnknownAndOversizedContentFailClosed() throws Exception {
        for (String manifest : List.of(
                MEDIA_PLAYLIST + "#EXTINF:6,\nsegment.ts\n",
                "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=1000\nvariant.m3u8\n#EXT-X-ENDLIST\n",
                MEDIA_PLAYLIST + "#EXT-X-CONTENT-STEERING:SERVER-URI=\"https://other.example/steer\"\n"
                        + "#EXTINF:6,\nsegment.ts\n#EXT-X-ENDLIST\n",
                MEDIA_PLAYLIST + "#EXTINF:6,\nhttp://127.0.0.1/segment.ts\n#EXT-X-ENDLIST\n",
                MEDIA_PLAYLIST + "#EXT-X-MAP:URI=\"data:,inline\"\n#EXTINF:6,\nsegment.ts\n#EXT-X-ENDLIST\n",
                MEDIA_PLAYLIST + "#EXTINF:6,\nnested.m3u8\n#EXT-X-ENDLIST\n",
                MEDIA_PLAYLIST + "#" + "x".repeat(1024 * 1024) + "\n#EXTINF:6,\nsegment.ts\n#EXT-X-ENDLIST\n")) {
            assertThrows(IOException.class, () -> open(HLS, Map.of(), request -> playlist(request, manifest)));
        }
        assertThrows(IOException.class,
                () -> open(MP4, Map.of(), request -> playlist(request, MEDIA_PLAYLIST)));
        try (VodMpvQueueTransport lease = open(HLS, Map.of(), VodMpvQueueTransportTest::playlistForPath)) {
            String root = lease.playbackUrl();
            try (var body = local(root).getInputStream()) {
                String playlist = new String(body.readAllBytes(), StandardCharsets.UTF_8);
                String segment = Arrays.stream(playlist.split("\n")).filter(line -> !line.startsWith("#"))
                        .findFirst().orElseThrow();
                assertEquals(502, local(URI.create(root).resolve(segment).toString()).getResponseCode());
            }
        }
    }

    @Test
    public void closeCancelsInFlightAndReleasesItsBody() throws Exception {
        AtomicReference<Call> streamingCall = new AtomicReference<>();
        CountDownLatch reading = new CountDownLatch(1);
        CountDownLatch unblock = new CountDownLatch(1);
        CountDownLatch bodyClosed = new CountDownLatch(1);
        var executor = Executors.newSingleThreadExecutor();
        try (VodMpvQueueTransport lease = VodMpvQueueTransport.open(MP4, Map.of(), chain -> {
            Request request = chain.request();
            if (request.header("Range") != null) return video(request);
            streamingCall.set(chain.call());
            Source stream = new Source() {
                private boolean first = true;

                @Override
                public long read(Buffer sink, long byteCount) throws IOException {
                    if (first) {
                        first = false;
                        sink.write(VIDEO);
                        return VIDEO.length;
                    }
                    reading.countDown();
                    try {
                        if (!unblock.await(5, TimeUnit.SECONDS)) throw new IOException("Fixture timed out");
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                    }
                    return -1;
                }

                @Override
                public Timeout timeout() { return Timeout.NONE; }

                @Override
                public void close() { bodyClosed.countDown(); }
            };
            return answer(request, 200, "video/mp4", VIDEO).removeHeader("Content-Length")
                    .body(ResponseBody.create(Okio.buffer(stream), MediaType.get("video/mp4"), -1)).build();
        })) {
            var downstream = executor.submit(() -> {
                HttpURLConnection connection = local(lease.playbackUrl());
                try (var body = connection.getInputStream()) {
                    body.readAllBytes();
                    return false;
                } catch (IOException closed) {
                    return true;
                } finally {
                    connection.disconnect();
                }
            });
            assertTrue(reading.await(2, TimeUnit.SECONDS));
            lease.close();
            assertTrue(streamingCall.get().isCanceled());
            unblock.countDown();
            assertTrue(bodyClosed.await(2, TimeUnit.SECONDS));
            assertTrue(downstream.get(3, TimeUnit.SECONDS));
        } finally {
            unblock.countDown();
            executor.shutdownNow();
        }
    }

    @Test
    public void malformedUpstreamRangeDoesNotBecomeALocalPartialResponse() throws Exception {
        try (VodMpvQueueTransport lease = open(MP4, Map.of(), request -> {
            Response original = video(request);
            return "bytes=16-".equals(request.header("Range"))
                    ? original.newBuilder().header("Content-Range", "bytes 15-22/24").build() : original;
        })) {
            HttpURLConnection range = local(lease.playbackUrl());
            range.setRequestProperty("Range", "bytes=16-");
            try {
                assertEquals(502, range.getResponseCode());
                assertEquals(null, range.getHeaderField("Content-Range"));
            } finally {
                range.disconnect();
            }
        }
    }

    private static Response playlistForPath(Request request) {
        if (request.url().encodedPath().endsWith(".m3u8")) {
            return playlist(request, MEDIA_PLAYLIST + "#EXTINF:6,\nopaque\n#EXT-X-ENDLIST\n");
        }
        return answer(request, 200, "application/octet-stream", MEDIA_PLAYLIST.getBytes(StandardCharsets.UTF_8)).build();
    }

    private static VodMpvQueueTransport open(String url, Map<String, String> headers, Fixture fixture) throws IOException {
        Interceptor exchange = chain -> fixture.reply(chain.request());
        return VodMpvQueueTransport.open(url, headers, exchange);
    }

    private static HttpURLConnection local(String url) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) URI.create(url).toURL().openConnection(Proxy.NO_PROXY);
        connection.setConnectTimeout(2000);
        connection.setReadTimeout(2000);
        connection.setInstanceFollowRedirects(false);
        return connection;
    }

    private static Response video(Request request) {
        String range = request.header("Range");
        if (range == null) return answer(request, 200, "video/mp4", VIDEO).build();
        String[] span = range.substring("bytes=".length()).split("-", -1);
        int start = span[0].isEmpty() ? Math.max(0, VIDEO.length - Integer.parseInt(span[1])) : Integer.parseInt(span[0]);
        int end = span[0].isEmpty() || span[1].isEmpty() ? VIDEO.length - 1
                : Math.min(VIDEO.length - 1, Integer.parseInt(span[1]));
        if (start > end) {
            return answer(request, 416, "video/mp4", new byte[0]).header("Content-Range", "bytes */24").build();
        }
        return answer(request, 206, "video/mp4", Arrays.copyOfRange(VIDEO, start, end + 1))
                .header("Content-Range", "bytes " + start + "-" + end + "/24").build();
    }

    private static Response playlist(Request request, String body) {
        return answer(request, 200, "application/vnd.apple.mpegurl", body.getBytes(StandardCharsets.UTF_8)).build();
    }

    private static Response redirect(Request request, String target) {
        return answer(request, 302, "text/plain", new byte[0]).header("Location", target).build();
    }

    private static Response.Builder answer(Request request, int code, String mime, byte[] body) {
        var builder = new Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(code).message("fixture")
                .header("Content-Type", mime).header("Content-Length", Integer.toString(body.length));
        return builder.body(ResponseBody.create(request.method().equals("HEAD") ? new byte[0] : body, MediaType.get(mime)));
    }

    private interface Fixture {
        Response reply(Request request) throws IOException;
    }
}
