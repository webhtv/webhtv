package androidx.media3.mpvplayer;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.fail;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.experimental.runners.Enclosed;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.ConscryptMode;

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

@RunWith(Enclosed.class)
public class VodMpvQueueTransportTest {

    public static class HostTransport {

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
    public void opaqueDownloadBecomesGenericLeaseWithoutFormatProof() throws Exception {
        String opaque = "https://media.example/download?signature=fixture%7Cvalue";
        List<Request> upstream = new CopyOnWriteArrayList<>();
        try (var lease = open(opaque, Map.of("User-Agent", "item-agent"), request -> {
            upstream.add(request);
            return video(request);
        })) {
            assertTrue(lease.playbackUrl().matches(LEASE + "index\\.media"));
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
    public void progressiveMediaIsNotRestrictedToMp4HeadersSuffixesOrMimeTypes() throws Exception {
        byte[] bytes = {(byte) 0x1a, 0x45, (byte) 0xdf, (byte) 0xa3, (byte) 0x93, 0x42, (byte) 0x82, (byte) 0x88,
                'm', 'a', 't', 'r', 'o', 's', 'k', 'a', 0, 1, 2, 3, 4, 5, 6, 7};
        List<String> paths = List.of("download", "episode.mkv", "episode.webm", "episode.ts", "episode.flv", "episode.custom");
        for (String path : paths) {
            List<Request> requests = new CopyOnWriteArrayList<>();
            try (var lease = open("https://media.example/" + path + "?signature=fixture%7Cvalue", Map.of(), request -> {
                requests.add(request);
                return progressive(request, bytes, "application/octet-stream");
            })) {
                assertTrue(path, lease.playbackUrl().matches(LEASE + "index\\.media"));
                assertEquals("bytes=0-4095", requests.get(0).header("Range"));
                assertEquals(null, lease.queueEvidence().firstMediaRead());
                assertFalse(lease.hasNativeMediaRequest());
                var full = local(lease.playbackUrl());
                try (var body = full.getInputStream()) {
                    assertEquals(200, full.getResponseCode());
                    assertTrue(full.getContentType().startsWith("application/octet-stream"));
                    assertArrayEquals(bytes, body.readAllBytes());
                }
                assertTrue(lease.queueEvidence().firstMediaRead().bytes() > 0);
                var range = local(lease.playbackUrl());
                range.setRequestProperty("Range", "bytes=16-");
                try (var body = range.getInputStream()) {
                    assertEquals(206, range.getResponseCode());
                    assertEquals("bytes 16-23/24", range.getHeaderField("Content-Range"));
                    assertArrayEquals(Arrays.copyOfRange(bytes, 16, 24), body.readAllBytes());
                }
                assertEquals("fixture|value", requests.get(0).url().queryParameter("signature"));
            }
        }
    }

    @Test
    public void progressiveContentTypeIsPreservedInsteadOfInventingMp4() throws Exception {
        for (String mime : List.of("video/x-matroska", "video/webm", "video/mp2t", "text/plain")) {
            byte[] payload = {(byte) 0x47, 1, 2, 3, 4, 5, 6, 7};
            try (var lease = open("https://media.example/stream", Map.of(), request -> progressive(request, payload, mime))) {
                var full = local(lease.playbackUrl());
                try (var body = full.getInputStream()) {
                    assertTrue(mime, full.getContentType().startsWith(mime));
                    assertArrayEquals(payload, body.readAllBytes());
                }
            }
        }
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
        try (var lease = open(MP4, Map.of(), HostTransport::video)) {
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
            assertTrue(playback.matches(LEASE + "index\\.media"));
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
    public void masterWithMultipleVariantsDoesNotEagerlyFetchAnyChild() throws Exception {
        List<Request> upstream = new CopyOnWriteArrayList<>();
        String master = "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=540000\na.m3u8\n"
                + "#EXT-X-STREAM-INF:BANDWIDTH=720000\nb.m3u8\n";
        try (var lease = open(HLS, Map.of(), request -> {
            upstream.add(request);
            return playlist(request, master);
        })) {
            assertEquals(1, upstream.size());
            assertEquals(2L, localText(lease.playbackUrl()).lines().filter(line -> line.startsWith("#EXT-X-STREAM-INF")).count());
            assertEquals(1, upstream.size());
        }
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
            assertEquals(1, upstream.size());
            String master = localText(lease.playbackUrl());
            String child = master.lines().filter(line -> !line.isBlank() && !line.startsWith("#")).findFirst().orElseThrow();
            String media = localText(URI.create(lease.playbackUrl()).resolve(child).toString());
            assertEquals(2, upstream.size());
            assertEquals("/hls/variant/finite.m3u8", upstream.get(1).url().encodedPath());
            assertTrue(media.contains("#EXTINF:6,"));
            assertFalse(media.contains("variant/finite.m3u8"));
            assertFalse(media.contains("#EXT-X-STREAM-INF"));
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
                "https://member@media.example/next.mp4")) {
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
        try (VodMpvQueueTransport lease = open(MP4, Map.of(), HostTransport::video)) {
            String root = lease.playbackUrl();
            assertEquals(404, local(root.replace("index.media", "unknown")).getResponseCode());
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
        for (String lan : List.of("10.1.2.3", "192.168.50.50", "100.64.0.1", "fd00::1")) {
            InetAddress allowed = InetAddress.getByName(lan);
            assertEquals(List.of(allowed), VodMpvQueueTransport.requirePublicAddresses(List.of(allowed)));
        }
        for (String address : List.of("127.0.0.1", "0.0.0.0", "::1", "::", "169.254.1.2", "224.0.0.1", "255.255.255.255", "fe80::1", "ff02::1")) {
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
                MEDIA_PLAYLIST + "#" + "x".repeat(1024 * 1024) + "\n#EXTINF:6,\nsegment.ts\n#EXT-X-ENDLIST\n")) {
            assertThrows(IOException.class, () -> open(HLS, Map.of(), request -> playlist(request, manifest)));
        }
        assertThrows(IOException.class,
                () -> open(MP4, Map.of(), request -> playlist(request, MEDIA_PLAYLIST)));
        try (VodMpvQueueTransport lease = open(HLS, Map.of(), HostTransport::playlistForPath)) {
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


    @Test
    public void selectedHlsFirstSegmentIsWarmBeforeNativeReadAndSameResponseIsReplayed() throws Exception {
        String master = "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=540000\nlow/playlist.m3u8\n"
                + "#EXT-X-STREAM-INF:BANDWIDTH=720000\nhigh/playlist.m3u8\n";
        String media = MEDIA_PLAYLIST + "#EXTINF:6,\nsegment.ts\n#EXTINF:6,\nsecond.ts\n#EXT-X-ENDLIST\n";
        byte[] segment = new byte[300 * 1024];
        Arrays.fill(segment, (byte) 0x47);
        List<Request> requests = new CopyOnWriteArrayList<>();
        var lowGets = new java.util.concurrent.atomic.AtomicInteger();
        var highGets = new java.util.concurrent.atomic.AtomicInteger();
        try (var lease = openBoundForTest("https://media.example/hls/master.m3u8?signature=fixture%7Cvalue",
                Map.of(), request -> {
                    requests.add(request);
                    String path = request.url().encodedPath();
                    if (path.endsWith("/master.m3u8")) return answer(request, 200, "application/vnd.apple.mpegurl",
                            master.getBytes(StandardCharsets.UTF_8)).build();
                    if (path.endsWith("/low/playlist.m3u8") || path.endsWith("/high/playlist.m3u8")) return playlist(request, media);
                    if (path.endsWith("/low/segment.ts")) {
                        lowGets.incrementAndGet();
                        return answer(request, 200, "video/mp2t", segment).build();
                    }
                    if (path.endsWith("/high/segment.ts")) {
                        highGets.incrementAndGet();
                        return answer(request, 200, "video/mp2t", segment).build();
                    }
                    throw new IOException("Unexpected selected HLS target");
                }, 540000L)) {
            assertEquals("ready", lease.hlsWarmStatus());
            assertFalse("preparing candidate must not say MPV has replayed it", lease.hasReplayedHlsWarmMedia());
            var firstRead = lease.queueEvidence().firstMediaRead();
            assertNotNull("bound lease warms real media before native HLS opens", firstRead);
            assertTrue(firstRead.bytes() > 0 && firstRead.bytes() <= 256 * 1024);
            assertFalse("warm-up is not an MPV loopback request", lease.hasNativeMediaRequest());
            assertEquals(1, lowGets.get());
            assertEquals(0, highGets.get());
            assertEquals("fixture|value", requests.get(0).url().queryParameter("signature"));
            String rewritten = localText(lease.playbackUrl());
            String selected = rewritten.lines().filter(line -> !line.isBlank() && !line.startsWith("#")).findFirst().orElseThrow();
            String selectedPlaylistUrl = URI.create(lease.playbackUrl()).resolve(selected).toString();
            String selectedPlaylist = localText(selectedPlaylistUrl);
            String firstSegment = selectedPlaylist.lines().filter(line -> !line.isBlank() && !line.startsWith("#")).findFirst().orElseThrow();
            String segmentUrl = URI.create(selectedPlaylistUrl).resolve(firstSegment).toString();
            var cachedRange = local(segmentUrl);
            cachedRange.setRequestProperty("Range", "bytes=100-200");
            try (var body = cachedRange.getInputStream()) {
                assertEquals(206, cachedRange.getResponseCode());
                assertEquals("bytes 100-200/" + segment.length, cachedRange.getHeaderField("Content-Range"));
                assertArrayEquals(Arrays.copyOfRange(segment, 100, 201), body.readAllBytes());
            }
            try (var body = local(segmentUrl).getInputStream()) { assertArrayEquals(segment, body.readAllBytes()); }
            assertEquals("native HLS replays the warmed response without a second origin GET", 1, lowGets.get());
            assertEquals(0, highGets.get());
            assertTrue(lease.hasNativeMediaRequest());
            assertTrue("the protected loopback actually replayed the warm response", lease.hasReplayedHlsWarmMedia());
            assertEquals(firstRead, lease.queueEvidence().firstMediaRead());
        }
    }

    @Test
    public void warmingSharedMapAndMediaDoesNotInventConclusiveMediaEvidence() throws Exception {
        String media = MEDIA_PLAYLIST + "#EXT-X-MAP:URI=\"shared.ts\"\n"
                + "#EXTINF:6,\nshared.ts\n#EXTINF:6,\nnext.ts\n#EXT-X-ENDLIST\n";
        byte[] shared = new byte[]{0, 0, 0, 16, 102, 116, 121, 112, 105, 115, 111, 109, 0, 0, 0, 1};
        try (var lease = openBoundForTest("https://media.example/hls/media.m3u8", Map.of(), request ->
                request.url().encodedPath().endsWith(".m3u8") ? playlist(request, media)
                        : answer(request, 200, "video/mp4", shared).build(), 0L)) {
            assertEquals("ready", lease.hlsWarmStatus());
            assertNull("shared MAP bytes cannot prove an actual media-only read", lease.queueEvidence().firstMediaRead());
            String localPlaylist = localText(lease.playbackUrl());
            String first = localPlaylist.lines().filter(line -> !line.isBlank() && !line.startsWith("#")).findFirst().orElseThrow();
            try (var body = local(URI.create(lease.playbackUrl()).resolve(first).toString()).getInputStream()) {
                assertArrayEquals(shared, body.readAllBytes());
            }
            assertNull("replay of the same shared input is still not positive media evidence", lease.queueEvidence().firstMediaRead());
        }
    }

    @Test
    public void warmupDoesNotMistakePackedHlsByteZeroForADistantMediaRange() throws Exception {
        String manifest = MEDIA_PLAYLIST + "#EXTINF:6,\n#EXT-X-BYTERANGE:188@2097152\npacked.ts\n#EXT-X-ENDLIST\n";
        byte[] packed = new byte[2097152 + 188];
        for (int i = 2097152; i < packed.length; i++) packed[i] = (byte) 0x47;
        var mediaRequests = new CopyOnWriteArrayList<Request>();
        try (var lease = openBoundForTest(HLS, Map.of(), request -> {
            if (request.url().encodedPath().endsWith(".m3u8")) return playlist(request, manifest);
            mediaRequests.add(request);
            return progressive(request, packed, "video/mp2t");
        }, 0)) {
            assertNull("a prefix from byte zero is not the declared HLS range", lease.queueEvidence().firstMediaRead());
            assertEquals("warmup must not download outside the declared media range", 0, mediaRequests.size());
            String localPath = localText(lease.playbackUrl()).lines()
                    .filter(line -> !line.isBlank() && !line.startsWith("#")).findFirst().orElseThrow();
            var segment = local(URI.create(lease.playbackUrl()).resolve(localPath).toString());
            segment.setRequestProperty("Range", "bytes=2097152-2097339");
            try (var body = segment.getInputStream()) {
                assertEquals(206, segment.getResponseCode());
                assertArrayEquals(Arrays.copyOfRange(packed, 2097152, 2097340), body.readAllBytes());
            }
            assertEquals(1, mediaRequests.size());
            assertEquals("bytes=2097152-2097339", mediaRequests.get(0).header("Range"));
            assertNotNull("the real native range read can establish media evidence", lease.queueEvidence().firstMediaRead());
        }
    }

    @Test
    public void unknownLengthWarmResponseCannotInventAnUnverifiedRangeEnd() throws Exception {
        String manifest = MEDIA_PLAYLIST + "#EXTINF:6,\nsegment.ts\n#EXT-X-ENDLIST\n";
        byte[] segment = new byte[300 * 1024];
        for (int i = 0; i < segment.length; i++) segment[i] = (byte) (i * 17);
        var requests = new CopyOnWriteArrayList<Request>();
        try (var lease = openBoundForTest(HLS, Map.of(), request -> {
            if (request.url().encodedPath().endsWith(".m3u8")) return playlist(request, manifest);
            requests.add(request);
            if (request.header("Range") != null) return progressive(request, segment, "video/mp2t");
            return new Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("chunked")
                    .header("Content-Type", "video/mp2t")
                    .body(ResponseBody.create(MediaType.get("video/mp2t"), -1, new Buffer().write(segment))).build();
        }, 0)) {
            assertEquals("ready", lease.hlsWarmStatus());
            String path = localText(lease.playbackUrl()).lines()
                    .filter(line -> !line.isBlank() && !line.startsWith("#")).findFirst().orElseThrow();
            var range = local(URI.create(lease.playbackUrl()).resolve(path).toString());
            range.setRequestProperty("Range", "bytes=200000-400000");
            try (var body = range.getInputStream()) {
                assertEquals(206, range.getResponseCode());
                assertEquals("bytes 200000-307199/307200", range.getHeaderField("Content-Range"));
                assertEquals(107200, range.getContentLengthLong());
                assertArrayEquals(Arrays.copyOfRange(segment, 200000, segment.length), body.readAllBytes());
            }
            assertEquals("unknown totals require the origin's checked Range reply", 2, requests.size());
            assertEquals("bytes=200000-400000", requests.get(1).header("Range"));
        }
    }

    @Test
    public void selectedHlsWarmupUsesTheFirstFullSegmentInsteadOfAnEarlierPartHint() throws Exception {
        String master = "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=540000\nvideo/playlist.m3u8\n";
        String media = MEDIA_PLAYLIST + "#EXT-X-PART:DURATION=0.5,URI=\"part.ts\"\n"
                + "#EXT-X-PRELOAD-HINT:TYPE=PART,URI=\"hint.ts\"\n"
                + "#EXTINF:6,\nfull.ts\n#EXT-X-ENDLIST\n";
        var paths = new CopyOnWriteArrayList<String>();
        try (var lease = openBoundForTest("https://media.example/hls/master.m3u8", Map.of(), request -> {
            String path = request.url().encodedPath(); paths.add(path);
            if (path.endsWith("master.m3u8")) return playlist(request, master);
            if (path.endsWith("playlist.m3u8")) return playlist(request, media);
            if (path.endsWith("full.ts")) return answer(request, 200, "video/mp2t", VIDEO).build();
            throw new IOException("the pinned native HLS demuxer does not request PART hints");
        }, 540000L)) {
            assertEquals("ready", lease.hlsWarmStatus());
            assertFalse(paths.stream().anyMatch(path -> path.endsWith("part.ts") || path.endsWith("hint.ts")));
            assertEquals(1, paths.stream().filter(path -> path.endsWith("full.ts")).count());
            String variant = localText(lease.playbackUrl()).lines()
                    .filter(line -> !line.isBlank() && !line.startsWith("#")).findFirst().orElseThrow();
            String variantUrl = URI.create(lease.playbackUrl()).resolve(variant).toString();
            String segment = localText(variantUrl).lines()
                    .filter(line -> !line.isBlank() && !line.startsWith("#")).findFirst().orElseThrow();
            try (var body = local(URI.create(variantUrl).resolve(segment).toString()).getInputStream()) {
                assertArrayEquals(VIDEO, body.readAllBytes());
            }
            assertTrue(lease.hasReplayedHlsWarmMedia());
            assertEquals(1, paths.stream().filter(path -> path.endsWith("full.ts")).count());
        }
    }

    @Test
    public void closingHlsLeaseReleasesTheRetainedWarmResponse() throws Exception {
        String media = MEDIA_PLAYLIST + "#EXTINF:6,\nsegment.ts\n#EXT-X-ENDLIST\n";
        byte[] segment = new byte[300 * 1024];
        Arrays.fill(segment, (byte) 0x47);
        var mediaGets = new java.util.concurrent.atomic.AtomicInteger();
        var closed = new CountDownLatch(1);
        Interceptor exchange = chain -> {
            if (chain.request().url().encodedPath().endsWith(".m3u8")) return playlist(chain.request(), media);
            mediaGets.incrementAndGet();
            ResponseBody body = new ResponseBody() {
                private final Buffer data = new Buffer().write(segment);
                private final okio.BufferedSource source = Okio.buffer(new Source() {
                    @Override public long read(Buffer sink, long count) throws IOException {
                        if (data.size() == 0) return -1;
                        return data.read(sink, Math.min(count, data.size()));
                    }
                    @Override public Timeout timeout() { return Timeout.NONE; }
                    @Override public void close() { closed.countDown(); }
                });
                @Override public MediaType contentType() { return MediaType.get("video/mp2t"); }
                @Override public long contentLength() { return segment.length; }
                @Override public okio.BufferedSource source() { return source; }
            };
            return new Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                    .code(200).message("warm fixture").header("Content-Type", "video/mp2t")
                    .header("Content-Length", Integer.toString(segment.length)).body(body).build();
        };
        var lease = openWarmHls("https://media.example/hls/media.m3u8", Map.of(), exchange, 0L);
        try {
            assertEquals("ready", lease.hlsWarmStatus());
            assertEquals(1, mediaGets.get());
            assertTrue(lease.queueEvidence().firstMediaRead().bytes() > 0);
        } finally { lease.close(); }
        assertTrue("closing the candidate lease releases its still-warm network response",
                closed.await(2, TimeUnit.SECONDS));
        assertEquals(1, mediaGets.get());
    }

    @Test
    public void mismatchedSelectedHlsBitrateDoesNotProbeAnotherVariant() throws Exception {
        String master = "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=540000\nlow.m3u8\n"
                + "#EXT-X-STREAM-INF:BANDWIDTH=720000\nhigh.m3u8\n";
        var requests = new CopyOnWriteArrayList<Request>();
        try (var lease = open("https://media.example/hls/master.m3u8", Map.of(), request -> {
            requests.add(request);
            if (request.url().encodedPath().endsWith("/master.m3u8")) return answer(request, 200,
                    "application/vnd.apple.mpegurl", master.getBytes(StandardCharsets.UTF_8)).build();
            return playlist(request, MEDIA_PLAYLIST + "#EXTINF:6,\na.ts\n#EXT-X-ENDLIST\n");
        })) {
            var warm = VodMpvQueueTransport.class.getDeclaredMethod("prewarmFirstHlsMedia", long.class);
            warm.setAccessible(true);
            assertFalse((Boolean) warm.invoke(lease, 999000L));
            assertNull(lease.queueEvidence().firstMediaRead());
            assertEquals("unknown bandwidth must not probe a neighbouring variant", 1, requests.size());
        }
    }

    @Test
    public void cachedHlsWarmPrefixServesExactRangesWithoutASecondRequest() throws Exception {
        String media = MEDIA_PLAYLIST + "#EXTINF:6,\nsegment.ts\n#EXT-X-ENDLIST\n";
        byte[] segment = new byte[300 * 1024];
        for (int i = 0; i < segment.length; i++) segment[i] = (byte) (i * 31);
        var segmentGets = new java.util.concurrent.atomic.AtomicInteger();
        try (var lease = open("https://media.example/hls/media.m3u8", Map.of(), request -> {
            if (request.url().encodedPath().endsWith(".m3u8")) return playlist(request, media);
            segmentGets.incrementAndGet();
            return answer(request, 200, "video/mp2t", segment).header("Accept-Ranges", "bytes").build();
        })) {
            var warm = VodMpvQueueTransport.class.getDeclaredMethod("prewarmFirstHlsMedia", long.class);
            warm.setAccessible(true);
            assertTrue((Boolean) warm.invoke(lease, 0L));
            String root = lease.playbackUrl();
            String mediaPlaylist = localText(root);
            String first = mediaPlaylist.lines().filter(line -> !line.isBlank() && !line.startsWith("#")).findFirst().orElseThrow();
            String segmentUrl = URI.create(root).resolve(first).toString();
            var range = local(segmentUrl);
            range.setRequestProperty("Range", "bytes=100-200");
            try (var body = range.getInputStream()) {
                assertEquals(206, range.getResponseCode());
                assertEquals("bytes 100-200/" + segment.length, range.getHeaderField("Content-Range"));
                assertArrayEquals(Arrays.copyOfRange(segment, 100, 201), body.readAllBytes());
            }
            var playback = local(segmentUrl);
            try (var body = playback.getInputStream()) { assertArrayEquals(segment, body.readAllBytes()); }
            assertEquals("the remaining prefix plus response body reuses one guarded GET", 1, segmentGets.get());
        }
    }

    @Test
    public void offsetStartPrewarmsSegmentZeroAndTargetOffsetAndReplaysBothWithoutExtraGets() throws Exception {
        StringBuilder media = new StringBuilder(MEDIA_PLAYLIST);
        for (int i = 0; i < 30; i++) media.append("#EXTINF:4.0,\nseg").append(i).append(".ts\n");
        media.append("#EXT-X-ENDLIST\n");
        byte[] seg0 = new byte[300 * 1024];
        byte[] seg25 = new byte[300 * 1024];
        byte[] seg26 = new byte[300 * 1024];
        for (int i = 0; i < seg0.length; i++) { seg0[i] = (byte) (i * 17 + 1); seg25[i] = (byte) (i * 29 + 3); seg26[i] = (byte) (i * 31 + 5); }
        var gets = new java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.atomic.AtomicInteger>();
        var method = VodMpvQueueTransport.class.getDeclaredMethod("open", String.class, Map.class, Interceptor.class,
                java.util.function.UnaryOperator.class, java.util.function.Consumer.class, long.class, long.class, boolean.class);
        method.setAccessible(true);
        try (var lease = (VodMpvQueueTransport) method.invoke(null, "https://media.example/hls/media.m3u8", Map.of(),
                (Interceptor) chain -> {
                    Request request = chain.request();
                    String path = request.url().encodedPath();
                    if (path.endsWith(".m3u8")) return playlist(request, media.toString());
                    gets.computeIfAbsent(path, k -> new java.util.concurrent.atomic.AtomicInteger()).incrementAndGet();
                    byte[] payload = path.endsWith("/seg25.ts") ? seg25 : path.endsWith("/seg26.ts") ? seg26 : seg0;
                    return answer(request, 200, "video/mp2t", payload).header("Accept-Ranges", "bytes").build();
                }, null, (java.util.function.Consumer<VodMpvQueueTransport>) ignored -> { }, 0L, 102_000L, true)) {
            assertEquals("ready_offset", lease.hlsWarmStatus());
            assertEquals(1, gets.get("/hls/seg0.ts").get());
            assertEquals(1, gets.get("/hls/seg25.ts").get());
            assertEquals(1, gets.get("/hls/seg26.ts").get());
            assertEquals(3, gets.size());
            String root = lease.playbackUrl();
            List<String> segUrls = localText(root).lines().filter(l -> !l.isBlank() && !l.startsWith("#")).toList();
            assertEquals(30, segUrls.size());
            try (var body0 = local(URI.create(root).resolve(segUrls.get(0)).toString()).getInputStream()) {
                assertArrayEquals(seg0, body0.readAllBytes());
            }
            try (var body25 = local(URI.create(root).resolve(segUrls.get(25)).toString()).getInputStream()) {
                assertArrayEquals(seg25, body25.readAllBytes());
            }
            try (var body26 = local(URI.create(root).resolve(segUrls.get(26)).toString()).getInputStream()) {
                assertArrayEquals(seg26, body26.readAllBytes());
            }
            assertTrue(lease.hasReplayedHlsWarmMedia());
            assertEquals("segment 0 must replay from warm cache", 1, gets.get("/hls/seg0.ts").get());
            assertEquals("offset segment 25 (100s..104s) must replay from warm cache", 1, gets.get("/hls/seg25.ts").get());
            assertEquals("follow-up offset segment 26 (104s..108s) must replay from warm cache", 1, gets.get("/hls/seg26.ts").get());
        }
    }

    @Test
    public void offsetStartInsideAdRangePrewarmsPostAdSegment() throws Exception {
        StringBuilder media = new StringBuilder(MEDIA_PLAYLIST);
        StringBuilder cleaned = new StringBuilder(MEDIA_PLAYLIST);
        for (int i = 0; i < 6; i++) {
            String seg = "#EXTINF:4.0,\n" + (i == 2 || i == 3 ? "ad" + i : "main" + i) + ".ts\n";
            media.append(seg);
            if (i != 2 && i != 3) cleaned.append(seg);
        }
        media.append("#EXT-X-ENDLIST\n");
        cleaned.append("#EXT-X-ENDLIST\n");
        byte[] bytes = new byte[16 * 1024];
        java.util.Arrays.fill(bytes, (byte) 0x47);
        var warmedPaths = new CopyOnWriteArrayList<String>();
        var method = VodMpvQueueTransport.class.getDeclaredMethod("open", String.class, Map.class, Interceptor.class,
                java.util.function.UnaryOperator.class, java.util.function.Consumer.class, long.class, long.class, boolean.class);
        method.setAccessible(true);
        java.util.function.UnaryOperator<String> adFilter = raw -> cleaned.toString();
        try (var lease = (VodMpvQueueTransport) method.invoke(null, "https://media.example/hls/media.m3u8", Map.of(),
                (Interceptor) chain -> {
                    Request request = chain.request();
                    String path = request.url().encodedPath();
                    if (path.endsWith(".m3u8")) return playlist(request, media.toString());
                    warmedPaths.add(path);
                    return answer(request, 200, "video/mp2t", bytes).header("Accept-Ranges", "bytes").build();
        }, adFilter, (java.util.function.Consumer<VodMpvQueueTransport>) ignored -> { }, 0L, 10_000L, true)) {
            assertEquals("ready_offset", lease.hlsWarmStatus());
            assertEquals(List.of("/hls/main0.ts", "/hls/main4.ts", "/hls/main5.ts"), warmedPaths);
        }
    }

    @Test
    public void opaqueMultivariantAesHlsKeepsAllReferencesOnTheLease() throws Exception {
        String master = "\uFEFF \t\n#EXTM3U\n#EXT-X-UNKNOWN:harmless\n"
                + "#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID=\"audio\",NAME=\"main\",URI=\"audio\"\n"
                + "#EXT-X-STREAM-INF:BANDWIDTH=540000,AUDIO=\"audio\"\nlow\n"
                + "#EXT-X-STREAM-INF:BANDWIDTH=720000,AUDIO=\"audio\"\nhigh\n";
        String child = MEDIA_PLAYLIST + "#EXT-X-KEY:METHOD=AES-128,X-UNKNOWN=\"safe,comma\",URI=\"https://cdn.example/key.key?token=private\",IV=0x00000000000000000000000000000001\n"
                + "#EXT-X-MAP:URI=\"init\"\n#EXT-X-UNKNOWN:harmless\n#EXTINF:6,\nencrypted.mkv\n#EXT-X-ENDLIST\n";
        List<Request> requests = new CopyOnWriteArrayList<>();
        byte[] encrypted = new byte[]{1, 2, 3, 4, 5, 6, 7, 8};
        try (var lease = open("https://media.example/download?signature=fixture%7Cvalue",
                Map.of("Authorization", "only-origin"), request -> {
                    requests.add(request);
                    String path = request.url().encodedPath();
                    if (path.equals("/download")) return answer(request, 200, "application/octet-stream", master.getBytes(StandardCharsets.UTF_8)).build();
                    if (List.of("/low", "/high", "/audio").contains(path)) return playlist(request, child);
                    return answer(request, 200, "application/octet-stream", encrypted).build();
                })) {
            assertTrue(lease.playbackUrl().matches(LEASE + "index\\.m3u8"));
            String rewritten = localText(lease.playbackUrl());
            assertEquals(2L, rewritten.lines().filter(line -> line.startsWith("#EXT-X-STREAM-INF")).count());
            assertTrue(rewritten.contains("#EXT-X-UNKNOWN:harmless"));
            String variant = rewritten.lines().filter(line -> !line.isBlank() && !line.startsWith("#")).findFirst().orElseThrow();
            String media = localText(URI.create(lease.playbackUrl()).resolve(variant).toString());
            assertTrue(media.contains("METHOD=AES-128"));
            assertTrue(media.contains("X-UNKNOWN=\"safe,comma\""));
            assertTrue(media.contains("IV=0x00000000000000000000000000000001"));
            assertFalse(media.contains("cdn.example"));
            assertFalse(media.contains("token=private"));
            assertEquals(null, lease.queueEvidence().firstMediaRead());
            var keyMatch = java.util.regex.Pattern.compile("(?:^|,)URI=\"([^\"]+)\"").matcher(media.lines()
                    .filter(line -> line.startsWith("#EXT-X-KEY")).findFirst().orElseThrow());
            assertTrue(keyMatch.find());
            String key = keyMatch.group(1);
            assertTrue(key.endsWith(".key"));
            try (var body = local(URI.create(lease.playbackUrl()).resolve(key).toString()).getInputStream()) {
                assertArrayEquals(encrypted, body.readAllBytes());
            }
            assertEquals(null, lease.queueEvidence().firstMediaRead());
            Request keyRequest = requests.get(requests.size() - 1);
            assertEquals("cdn.example", keyRequest.url().host());
            assertEquals(null, keyRequest.header("Authorization"));
            String segment = media.lines().filter(line -> !line.isBlank() && !line.startsWith("#")).findFirst().orElseThrow();
            assertTrue(segment.endsWith(".mkv"));
            try (var body = local(URI.create(lease.playbackUrl()).resolve(segment).toString()).getInputStream()) {
                assertArrayEquals(encrypted, body.readAllBytes());
            }
            assertTrue(lease.queueEvidence().firstMediaRead().bytes() > 0);
        }
    }

    @Test
    public void dashReferencesAndDeclaredTemplateSubstitutionsStayOnTheLease() throws Exception {
        String manifest = "<MPD xmlns=\"urn:mpeg:dash:schema:mpd:2011\" type=\"static\"><BaseURL>https://cdn.example/vod/</BaseURL>"
                + "<Period><AdaptationSet><Representation id=\"video.1\" bandwidth=\"1000\">"
                + "<SegmentTemplate initialization=\"init-$RepresentationID$.mp4?secret=init\" media=\"chunk-$RepresentationID$-$Number%05d$.m4s?secret=media\"/>"
                + "</Representation></AdaptationSet></Period></MPD>";
        List<Request> requests = new CopyOnWriteArrayList<>();
        try (var lease = open("https://media.example/download", Map.of("Authorization", "origin-only"), request -> {
            requests.add(request);
            return request.url().host().equals("media.example")
                    ? answer(request, 200, "application/dash+xml", manifest.getBytes(StandardCharsets.UTF_8)).build()
                    : video(request);
        })) {
            assertTrue(lease.playbackUrl().matches(LEASE + "index\\.media"));
            String xml = localText(lease.playbackUrl());
            var initMatch = java.util.regex.Pattern.compile("initialization=\"([^\"]+)\"").matcher(xml);
            assertTrue(initMatch.find());
            String initRoute = initMatch.group(1).replace("$RepresentationID$", "video.1");
            try (var body = local(URI.create(lease.playbackUrl()).resolve(initRoute).toString()).getInputStream()) {
                assertArrayEquals(VIDEO, body.readAllBytes());
            }
            assertEquals(null, lease.queueEvidence().firstMediaRead());
            assertFalse(xml.contains("cdn.example"));
            assertFalse(xml.contains("secret="));
            var match = java.util.regex.Pattern.compile("media=\"([^\"]+)\"").matcher(xml);
            assertTrue(match.find());
            String route = match.group(1).replace("$RepresentationID$", "video.1").replace("$Number%05d$", "00007");
            String nativeUrl = URI.create(lease.playbackUrl()).resolve(route).toString();
            try (var body = local(nativeUrl).getInputStream()) { assertArrayEquals(VIDEO, body.readAllBytes()); }
            Request target = requests.get(requests.size() - 1);
            assertEquals("https://cdn.example/vod/chunk-video.1-00007.m4s?secret=media", target.url().toString());
            assertEquals(null, target.header("Authorization"));
            int before = requests.size();
            assertEquals(404, local(nativeUrl.replace("video.1", "foreign")).getResponseCode());
            assertEquals(before, requests.size());
        }
    }

    @Test
    public void unguardedReferenceDocumentsAndXmlEntitiesAreNeverForwardedRaw() {
        for (String document : List.of(
                "<MPD><BaseURL>http://127.0.0.1/media</BaseURL></MPD>",
                "<!DOCTYPE MPD [<!ENTITY ex SYSTEM 'http://127.0.0.1/private'>]><MPD><BaseURL>&ex;</BaseURL></MPD>",
                "# mpv EDL v0\nhttp://127.0.0.1/media\n",
                "[playlist]\nFile1=http://127.0.0.1/media\nNumberOfEntries=1\n",
                "[InternetShortcut]\nURL=http://127.0.0.1/media\n",
                "#EXTM3U\nhttp://127.0.0.1/media\n")) {
            assertThrows(IOException.class, () -> open("https://media.example/download", Map.of(), request ->
                    answer(request, 200, "application/octet-stream", document.getBytes(StandardCharsets.UTF_8)).build()));
        }
    }


    @Test
    public void recursiveVariantsResolveAdTimelineUsingTheSelectedBitrate() throws Exception {
        String master = "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=540000\nlow\n#EXT-X-STREAM-INF:BANDWIDTH=720000\nhigh\n";
        String low = MEDIA_PLAYLIST + "#EXTINF:6,\na.ts\n#EXTINF:6,\nspot.ts\n#EXTINF:6,\nz.ts\n#EXT-X-ENDLIST\n";
        String filtered = MEDIA_PLAYLIST + "#EXTINF:6,\na.ts\n#EXTINF:6,\nz.ts\n#EXT-X-ENDLIST\n";
        try (var lease = VodMpvQueueTransport.open(HLS, Map.of(), chain -> {
            String path = chain.request().url().encodedPath();
            return playlist(chain.request(), path.endsWith(".m3u8") ? master : path.endsWith("low") ? low : filtered);
        }, text -> text.replace("#EXTINF:6,\nspot.ts\n", ""))) {
            List<String> variants = localText(lease.playbackUrl()).lines().filter(line -> !line.isBlank() && !line.startsWith("#")).toList();
            localText(URI.create(lease.playbackUrl()).resolve(variants.get(0)).toString());
            assertEquals(List.of(new HlsAdTimeline.Range(6000, 12000)), lease.adTimeline(540000).ranges());
            assertTrue(lease.adTimeline().ranges().isEmpty());
            localText(URI.create(lease.playbackUrl()).resolve(variants.get(1)).toString());
            assertTrue(lease.adTimeline(720000).ranges().isEmpty());
            assertTrue(lease.adTimeline().ranges().isEmpty());
        }
    }

    @Test
    public void dashHierarchicalBaseAndInitializationRangesRemainGuarded() throws Exception {
        String xml = "<MPD xmlns=\"urn:mpeg:dash:schema:mpd:2011\" xml:base=\"https://cdn.example/root/\"><Period>"
                + "<BaseURL>child/</BaseURL><AdaptationSet><Representation id=\"v\"><BaseURL>video/</BaseURL>"
                + "<SegmentList><Initialization sourceURL=\"init.mp4?sig=i\" range=\"0-15\"/>"
                + "<SegmentURL media=\"part.m4s?sig=p\" mediaRange=\"16-23\" index=\"idx\" indexRange=\"0-7\"/>"
                + "</SegmentList></Representation></AdaptationSet></Period></MPD>";
        List<Request> requests = new CopyOnWriteArrayList<>();
        try (var lease = open("https://media.example/download", Map.of(), request -> {
            requests.add(request);
            return request.url().host().equals("media.example")
                    ? answer(request, 200, "application/dash+xml", xml.getBytes(StandardCharsets.UTF_8)).build() : video(request);
        })) {
            String prepared = localText(lease.playbackUrl());
            assertFalse(prepared.contains("cdn.example"));
            assertFalse(prepared.contains("xml:base="));
            assertTrue(prepared.contains("mediaRange=\"16-23\""));
            var match = java.util.regex.Pattern.compile("sourceURL=\"([^\"]+)\"").matcher(prepared);
            assertTrue(match.find());
            var init = local(URI.create(lease.playbackUrl()).resolve(match.group(1)).toString());
            init.setRequestProperty("Range", "bytes=0-15");
            try (var body = init.getInputStream()) {
                assertEquals(206, init.getResponseCode());
                assertArrayEquals(Arrays.copyOfRange(VIDEO, 0, 16), body.readAllBytes());
            }
            assertEquals(null, lease.queueEvidence().firstMediaRead());
            Request target = requests.get(requests.size() - 1);
            assertEquals("https://cdn.example/root/child/video/init.mp4?sig=i", target.url().toString());
            assertEquals("bytes=0-15", target.header("Range"));
        }
    }

    @Test
    public void absentMimeDoesNotInventAContainerAndHeadRemainsBodyless() throws Exception {
        try (var lease = open(MP4, Map.of(), request -> video(request).newBuilder().removeHeader("Content-Type").build())) {
            var get = local(lease.playbackUrl());
            try (var body = get.getInputStream()) {
                assertTrue(get.getContentType().startsWith("application/octet-stream"));
                assertArrayEquals(VIDEO, body.readAllBytes());
            }
            var head = local(lease.playbackUrl());
            head.setRequestMethod("HEAD");
            try (var body = head.getInputStream()) {
                assertEquals(VIDEO.length, head.getContentLength());
                assertEquals(-1, body.read());
            }
        }
    }


    @Test
    public void utf16ReferenceDocumentsCannotBypassTheNativePlaylistGuard() {
        for (String text : List.of("[InternetShortcut]\nURL=http://127.0.0.1/private\n",
                "[playlist]\nFile1=http://127.0.0.1/private\n", "#EXTM3U\nhttp://127.0.0.1/private\n")) {
            byte[] bytes = ("\uFEFF" + text).getBytes(StandardCharsets.UTF_16LE);
            assertThrows(IOException.class, () -> open("https://media.example/download", Map.of(), request ->
                    answer(request, 200, "application/octet-stream", bytes).build()));
        }
    }


    @Test
    public void duplicateOrUnquotedHlsUriAttributesCannotEscapeTheRewriter() {
        for (String tag : List.of(
                "#EXT-X-KEY:METHOD=AES-128,URI=\"key\",URI=http://127.0.0.1/private",
                "#EXT-X-KEY:METHOD=AES-128,URI=\"key\",URI=\"http://127.0.0.1/private\"",
                "#EXT-X-MAP:URI=\"init\",URI=http://127.0.0.1/private",
                "#EXT-X-MEDIA:TYPE=AUDIO,URI=\"audio\",URI=http://127.0.0.1/private",
                "#EXT-X-KEY:METHOD=AES-128,URI =\"http://127.0.0.1/private\"",
                "#EXT-X-KEY:METHOD=AES-128,X=x\"abc,URI=http://127.0.0.1/private,Y=\"abc,URI=\"safe\"",
                "#EXT-X-KEY:METHOD=AES-128,X= \"a,URI=http://127.0.0.1/private\"")) {
            String manifest = MEDIA_PLAYLIST + tag + "\n#EXTINF:6,\npart.ts\n#EXT-X-ENDLIST\n";
            assertThrows(IOException.class, () -> open(HLS, Map.of(), request -> playlist(request, manifest)));
        }
    }


    @Test
    public void inheritedDashTemplateUsesEachRepresentationsEffectiveBase() throws Exception {
        String xml = "<MPD xmlns=\"urn:mpeg:dash:schema:mpd:2011\"><Period><AdaptationSet>"
                + "<SegmentTemplate media=\"$Number$.m4s\" initialization=\"init.mp4\"/>"
                + "<Representation id=\"low\" bandwidth=\"100\"><BaseURL>video-low/</BaseURL></Representation>"
                + "<Representation id=\"high\" bandwidth=\"200\" xml:base=\"nested/\"><BaseURL>video-high/</BaseURL></Representation>"
                + "</AdaptationSet></Period></MPD>";
        List<Request> requests = new CopyOnWriteArrayList<>();
        try (var lease = open("https://media.example/root/manifest", Map.of(), request -> {
            requests.add(request);
            return request.url().encodedPath().endsWith("/manifest")
                    ? answer(request, 200, "application/dash+xml", xml.getBytes(StandardCharsets.UTF_8)).build() : video(request);
        })) {
            String prepared = localText(lease.playbackUrl());
            var matcher = java.util.regex.Pattern.compile("media=\"([^\"]+)\"").matcher(prepared);
            List<String> media = new java.util.ArrayList<>();
            while (matcher.find()) media.add(matcher.group(1));
            assertEquals(2, media.size());
            for (String route : media) {
                try (var body = local(URI.create(lease.playbackUrl()).resolve(route.replace("$Number$", "7")).toString()).getInputStream()) {
                    assertArrayEquals(VIDEO, body.readAllBytes());
                }
            }
            assertEquals("/root/video-low/7.m4s", requests.get(requests.size() - 2).url().encodedPath());
            assertEquals("/root/nested/video-high/7.m4s", requests.get(requests.size() - 1).url().encodedPath());
        }
    }


    @Test
    public void sdpMimetypeAndLoopbackRtpReferencesNeverReachNativeAsMedia() {
        for (String mime : List.of("application/sdp", "application/octet-stream")) {
            String sdp = "v=0\r\no=- 1 1 IN IP4 0.0.0.0\r\ns=fixture\r\nt=0 0\r\n"
                    + "c=IN IP4 127.0.0.1\r\nm=audio 40000 RTP/AVP 0\r\n";
            List<Request> requests = new CopyOnWriteArrayList<>();
            assertThrows(IOException.class, () -> open("https://media.example/download", Map.of(), request -> {
                requests.add(request);
                return answer(request, 200, mime, sdp.getBytes(StandardCharsets.UTF_8)).build();
            }));
            assertEquals(1, requests.size());
        }
    }

    @Test
    public void inheritedDashDescriptorExpansionIsBoundedBeforeCloning() {
        StringBuilder timeline = new StringBuilder();
        for (int i = 0; i < 100; i++) timeline.append("<S t=\"").append(i * 2L).append("\" d=\"2\"/>\n");
        StringBuilder representations = new StringBuilder();
        for (int i = 0; i < 800; i++) representations.append("<Representation id=\"v").append(i)
                .append("\" bandwidth=\"1000\"><BaseURL>video/").append(i).append("/</BaseURL></Representation>");
        String xml = "<MPD xmlns=\"urn:mpeg:dash:schema:mpd:2011\"><Period><AdaptationSet>"
                + "<SegmentTemplate media=\"$Number$.m4s\"><SegmentTimeline>" + timeline + "</SegmentTimeline></SegmentTemplate>"
                + representations + "</AdaptationSet></Period></MPD>";
        assertTrue(xml.getBytes(StandardCharsets.UTF_8).length < 512 * 1024);
        List<Request> requests = new CopyOnWriteArrayList<>();
        assertThrows(IOException.class, () -> open("https://media.example/download", Map.of(), request -> {
            requests.add(request);
            return answer(request, 200, "application/dash+xml", xml.getBytes(StandardCharsets.UTF_8)).build();
        }));
        assertEquals(1, requests.size());
    }



    @Test
    public void largeTransportStreamStartsWithoutBufferingTheSegment() throws Exception {
        byte[] ts = new byte[188 * 512];
        for (int i = 0; i < ts.length; i += 188) {
            ts[i] = 0x47;
            ts[i + 1] = 0x1f;
            ts[i + 2] = (byte) 0xff;
            ts[i + 3] = 0x10;
        }
        var unblock = new CountDownLatch(1);
        var executor = Executors.newSingleThreadExecutor();
        try (var lease = open("https://media.example/episode.ts", Map.of(), request -> {
            if (request.header("Range") != null) return progressive(request, ts, "video/mp2t");
            var data = new Source() {
                int position;
                @Override public long read(Buffer sink, long count) throws IOException {
                    if (position >= 4096) {
                        try { if (!unblock.await(6, TimeUnit.SECONDS)) throw new IOException("blocked fixture tail"); }
                        catch (InterruptedException interrupted) { throw new IOException(interrupted); }
                    }
                    if (position >= ts.length) return -1;
                    int read = (int) Math.min(count, position < 4096 ? 4096 - position : ts.length - position);
                    sink.write(ts, position, read);
                    position += read;
                    return read;
                }
                @Override public Timeout timeout() { return Timeout.NONE; }
                @Override public void close() { unblock.countDown(); }
            };
            return answer(request, 200, "video/mp2t", ts)
                    .body(ResponseBody.create(Okio.buffer(data), MediaType.get("video/mp2t"), ts.length)).build();
        })) {
            var first = executor.submit(() -> {
                var connection = local(lease.playbackUrl());
                try (var body = connection.getInputStream()) { return body.read(); }
                finally { connection.disconnect(); }
            });
            try { assertEquals(Integer.valueOf(0x47), first.get(3, TimeUnit.SECONDS)); }
            finally { unblock.countDown(); }
        } finally {
            unblock.countDown();
            executor.shutdownNow();
        }
    }

    @Test
    public void sdpConnectionLineIsDetectedEvenWithoutVersionLine() {
        for (String sdp : List.of("x=ignored\r\nc=IN IP4 127.0.0.1\r\nm=audio 40000 RTP/AVP 0\r\n",
                "x=" + (char) 1 + "ignored\r\nc=IN IP4 127.0.0.1\r\nm=audio 40000 RTP/AVP 0\r\n")) {
            List<Request> requests = new CopyOnWriteArrayList<>();
            assertThrows(IOException.class, () -> open("https://media.example/download", Map.of(), request -> {
                requests.add(request);
                return answer(request, 200, "application/octet-stream", sdp.getBytes(StandardCharsets.UTF_8)).build();
            }));
            assertEquals(1, requests.size());
        }
    }


    @Test
    public void nativeProbeWindowFindsSdpReferencesBeyondTheAdmissionPrefix() {
        for (String padding : List.of("a".repeat(4092), String.valueOf((char) 1).repeat(4092))) {
            byte[] bytes = ("x=" + padding + "\r\nc=IN IP4 127.0.0.1\r\nm=audio 40000 RTP/AVP 0\r\n")
                    .getBytes(StandardCharsets.UTF_8);
            List<Request> requests = new CopyOnWriteArrayList<>();
            assertThrows(IOException.class, () -> open("https://media.example/download", Map.of(), request -> {
                requests.add(request);
                return progressive(request, bytes, "application/octet-stream");
            }));
            assertEquals(2, requests.size());
            assertEquals("bytes=0-10485759", requests.get(1).header("Range"));
        }
    }



    @Test
    public void ambiguousTextNeedsTheCompleteNativeProbeWindow() {
        byte[] prefix = "x=".concat("a".repeat(4094)).getBytes(StandardCharsets.US_ASCII);
        List<Request> requests = new CopyOnWriteArrayList<>();
        assertThrows(IOException.class, () -> open("https://media.example/download", Map.of(), request -> {
            requests.add(request);
            return answer(request, 206, "application/octet-stream", prefix)
                    .header("Content-Range", "bytes 0-4095/*").build();
        }));
        assertEquals(2, requests.size());
        assertEquals("bytes=0-10485759", requests.get(1).header("Range"));
    }


    @Test
    public void actualNativeRootAndLazyChildCannotChangeIntoHiddenSdp() throws Exception {
        byte[] sdp = ("x=" + "a".repeat(4092) + "\r\nc=IN IP4 127.0.0.1\r\nm=audio 40000 RTP/AVP 0\r\n")
                .getBytes(StandardCharsets.UTF_8);
        java.util.concurrent.atomic.AtomicInteger calls = new java.util.concurrent.atomic.AtomicInteger();
        try (var lease = open(MP4, Map.of(), request -> calls.incrementAndGet() == 1
                ? video(request) : answer(request, 200, "application/octet-stream", sdp).build())) {
            assertEquals(502, local(lease.playbackUrl()).getResponseCode());
            assertEquals(null, lease.queueEvidence().firstMediaRead());
        }
        String manifest = MEDIA_PLAYLIST + "#EXTINF:6,\npart.ts\n#EXT-X-ENDLIST\n";
        try (var lease = open(HLS, Map.of(), request -> request.url().encodedPath().endsWith(".m3u8")
                ? playlist(request, manifest) : answer(request, 200, "application/octet-stream", sdp).build())) {
            String route = localText(lease.playbackUrl()).lines().filter(line -> !line.isBlank() && !line.startsWith("#")).findFirst().orElseThrow();
            assertEquals(502, local(URI.create(lease.playbackUrl()).resolve(route).toString()).getResponseCode());
            assertEquals(null, lease.queueEvidence().firstMediaRead());
        }
    }

    private static String localText(String url) throws IOException {
        try (var body = local(url).getInputStream()) { return new String(body.readAllBytes(), StandardCharsets.UTF_8); }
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

    private static VodMpvQueueTransport openWarmHls(String url, Map<String, String> headers, Interceptor exchange,
                                                     long bitrate) throws Exception {
        var method = VodMpvQueueTransport.class.getDeclaredMethod("open", String.class, Map.class,
                Interceptor.class, java.util.function.UnaryOperator.class, java.util.function.Consumer.class,
                long.class, boolean.class);
        method.setAccessible(true);
        return (VodMpvQueueTransport) method.invoke(null, url, headers, exchange, null,
                (java.util.function.Consumer<VodMpvQueueTransport>) ignored -> { }, bitrate, true);
    }

    private static VodMpvQueueTransport openBoundForTest(String url, Map<String, String> headers,
                                                           Fixture fixture, long bitrate) throws Exception {
        return openWarmHls(url, headers, chain -> fixture.reply(chain.request()), bitrate);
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

    private static Response progressive(Request request, byte[] bytes, String mime) {
        String range = request.header("Range");
        if (range == null) return answer(request, 200, mime, bytes).build();
        String[] bounds = range.substring("bytes=".length()).split("-", -1);
        int first = bounds[0].isEmpty() ? Math.max(0, bytes.length - Integer.parseInt(bounds[1])) : Integer.parseInt(bounds[0]);
        int last = bounds[0].isEmpty() || bounds[1].isEmpty() ? bytes.length - 1
                : Math.min(bytes.length - 1, Integer.parseInt(bounds[1]));
        if (first > last) return answer(request, 416, mime, new byte[0])
                .header("Content-Range", "bytes */" + bytes.length).build();
        return answer(request, 206, mime, Arrays.copyOfRange(bytes, first, last + 1))
                .header("Content-Range", "bytes " + first + "-" + last + "/" + bytes.length).build();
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

    @RunWith(RobolectricTestRunner.class)
    @ConscryptMode(ConscryptMode.Mode.OFF)
    @Config(sdk = 28, manifest = Config.NONE, application = android.app.Application.class)
    public static class AndroidXmlParser {
        @Test public void androidDomParsesSafeDashAndRejectsExternalEntities() throws Exception {
            String property = "javax.xml.parsers.DocumentBuilderFactory";
            String previous = System.getProperty(property);
            try {
                System.setProperty(property, "org.apache.harmony.xml.parsers.DocumentBuilderFactoryImpl");
                assertEquals("org.apache.harmony.xml.parsers.DocumentBuilderFactoryImpl",
                        javax.xml.parsers.DocumentBuilderFactory.newInstance().getClass().getName());
                String safe = "<MPD><Period><AdaptationSet><Representation id=\"v.1\"><BaseURL>https://cdn.example/video.mp4</BaseURL>"
                        + "<SegmentBase indexRange=\"16-23\"><Initialization range=\"0-15\"/></SegmentBase>"
                        + "</Representation></AdaptationSet></Period></MPD>";
                try (var lease = HostTransport.open("https://media.example/download", Map.of(), request ->
                        HostTransport.answer(request, 200, "application/dash+xml", safe.getBytes(StandardCharsets.UTF_8)).build())) {
                    String rewritten = HostTransport.localText(lease.playbackUrl());
                    assertFalse(rewritten.contains("cdn.example"));
                    assertTrue(rewritten.contains("indexRange=\"16-23\""));
                }
                String unsafe = "<!DOCTYPE MPD [<!ENTITY ex SYSTEM 'http://127.0.0.1/private'>]><MPD><BaseURL>&ex;</BaseURL></MPD>";
                assertThrows(IOException.class, () -> HostTransport.open("https://media.example/download", Map.of(), request ->
                        HostTransport.answer(request, 200, "application/dash+xml", unsafe.getBytes(StandardCharsets.UTF_8)).build()));
            } finally {
                if (previous == null) System.clearProperty(property); else System.setProperty(property, previous);
            }
        }
    }
}
