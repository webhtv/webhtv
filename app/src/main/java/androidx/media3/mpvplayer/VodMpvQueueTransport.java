package androidx.media3.mpvplayer;

import com.fongmi.android.tv.api.SiteApi;

import java.io.ByteArrayInputStream;
import java.io.Closeable;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.StringReader;
import java.io.Writer;
import java.util.ArrayDeque;
import java.util.IdentityHashMap;
import java.util.ArrayList;
import java.util.concurrent.ConcurrentHashMap;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;

import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.xml.sax.InputSource;
import java.net.InetAddress;
import java.net.Proxy;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import fi.iki.elonen.NanoHTTPD;
import fi.iki.elonen.NanoHTTPD.Response.Status;
import okhttp3.Call;
import okhttp3.Dns;
import okhttp3.Headers;
import okhttp3.HttpUrl;
import okhttp3.Interceptor;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/** A lease for one verified remote VOD item, independent of the shared playback proxy. */
public final class VodMpvQueueTransport implements Closeable {

    private static final String LOOPBACK = "127.0.0.1";
    private static final String PLAYLIST_MIME = "application/vnd.apple.mpegurl";
    private static final String BINARY_MIME = "application/octet-stream";
    private static final int SNIFF_BYTES = 4096;
    private static final int HLS_WARM_PREFIX_BYTES = 256 * 1024;
    private static final int HLS_WARM_OFFSET_SEGMENT_MAX_BYTES = 2 * 1024 * 1024;
    private static final int MAX_MANIFEST_DEPTH = 8;
    private static final int MAX_DASH_MATERIALIZED_NODES = 16_384;
    private static final NanoHTTPD.Response.IStatus BAD_GATEWAY = new NanoHTTPD.Response.IStatus() {
        @Override
        public String getDescription() { return "502 Bad Gateway"; }

        @Override
        public int getRequestStatus() { return 502; }
    };
    private static final int MAX_PLAYLIST_BYTES = 512 * 1024;
    private static final int MAX_DASH_MATERIALIZED_CHARS = MAX_PLAYLIST_BYTES;
    private static final int MAX_NATIVE_PROBE_BYTES = 10 * 1024 * 1024;
    private static final int MAX_SEGMENTS = 2048;
    private static final int MAX_REQUESTS = 8;
    private static final int MAX_LOCAL_CONNECTIONS = 16;
    private static final Pattern RANGE = Pattern.compile("bytes=([0-9]{0,19})-([0-9]{0,19})");
    private static final Pattern CONTENT_RANGE = Pattern.compile("(?i)bytes ([0-9]{1,19})-([0-9]{1,19})/([0-9]{1,19}|\\*)");
    private static final Pattern UNSATISFIABLE = Pattern.compile("bytes \\*/[0-9]{1,19}");
    private static final Pattern LITERAL_ADDRESS = Pattern.compile("[0-9.]+");
    private static final Set<String> TRANSPORT_HEADERS = Set.of("accept-encoding", "connection", "content-length",
            "expect", "host", "if-range", "keep-alive", "proxy-authenticate", "proxy-authorization",
            "proxy-connection", "range", "te", "trailer", "transfer-encoding", "upgrade");

    private final HttpUrl upstream;
    private com.fongmi.android.tv.player.exo.LocalProxyPreloadTask.QueueLease localProxyLease;
    private boolean hls;
    private final java.util.function.UnaryOperator<String> hlsAdFilter;
    private volatile HlsAdTimeline directAdTimeline;
    private final Map<HlsPlaylistRewriter.Variant, HlsAdTimeline> variantAdTimelines = new ConcurrentHashMap<>();
    private final Map<VariantDepth, Resource> firstHlsMediaByVariant = new ConcurrentHashMap<>();
    private final Map<VariantDepth, List<HlsPlaylistRewriter.Segment>> hlsSegmentsByVariant = new ConcurrentHashMap<>();
    private final Map<Integer, Map<HlsPlaylistRewriter.Variant, Resource>> hlsVariantPlaylists = new ConcurrentHashMap<>();
    private final Map<Integer, Set<HlsPlaylistRewriter.Variant>> ambiguousHlsVariants = new ConcurrentHashMap<>();
    private Resource firstDirectHlsMedia;
    private List<HlsPlaylistRewriter.Segment> directHlsSegments = List.of();
    private volatile int declaredVideoVariantCount;
    private final Headers headers;
    private final OkHttpClient client;
    private final String prefix = "/mpv-vod-queue/" + UUID.randomUUID() + "/";
    private String rootPath;
    private final Loopback server = new Loopback();
    private final Set<Call> active = new HashSet<>();
    private boolean closed;
    private byte[] playlist;
    private final Map<String, Resource> resources = new ConcurrentHashMap<>();
    private final Map<ResourceKey, String> resourceNames = new HashMap<>();
    private final List<Template> templates = new ArrayList<>();
    private int manifestBytes;
    private String rootMime;
    private String playbackUrl;
    private volatile boolean nativeMediaRequest;
    private volatile boolean hlsWarmMediaReplayed;
    private volatile String hlsWarmStatus = "not_attempted";
    private final MpvVodQueueEvidence queueEvidence = new MpvVodQueueEvidence();

    private VodMpvQueueTransport(HttpUrl upstream, Headers headers, Interceptor exchange,
                                 java.util.function.UnaryOperator<String> hlsAdFilter) {
        this.upstream = upstream;
        this.headers = headers;
        this.hlsAdFilter = hlsAdFilter;
        OkHttpClient.Builder builder = new OkHttpClient.Builder().proxy(Proxy.NO_PROXY)
                .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
                .connectTimeout(5, TimeUnit.SECONDS).readTimeout(10, TimeUnit.SECONDS)
                .dns(host -> requirePublicAddresses(Dns.SYSTEM.lookup(host)))
                .addNetworkInterceptor(SiteApi::checkPreparedConnection)
                .addInterceptor(SiteApi::followPreparedRedirects)
                .addInterceptor(chain -> {
                    Request request = chain.request();
                    requireTarget(request.url());
                    if (!sameOrigin(upstream, request.url())) {
                        Request.Builder sanitized = request.newBuilder();
                        for (String name : headers.names()) {
                            if (!"User-Agent".equalsIgnoreCase(name)) sanitized.removeHeader(name);
                        }
                        request = sanitized.build();
                    }
                    return chain.proceed(request);
                });
        if (exchange != null) builder.addInterceptor(exchange);
        client = builder.build();
    }

    public static VodMpvQueueTransport openLocalProxyBound(
            com.fongmi.android.tv.player.exo.LocalProxyPreloadTask.QueueLease local,
            java.util.function.Consumer<VodMpvQueueTransport> owner) throws IOException {
        if (local == null || owner == null || !local.isCurrent()) throw refused("local_lease");
        var relay = new VodMpvQueueTransport(HttpUrl.get(local.playbackUrl()), new Headers.Builder().build(), null, null);
        relay.localProxyLease = local;
        try {
            owner.accept(relay);
            relay.prepare();
            if (relay.hls || relay.playlist != null) throw refused("local_manifest");
            synchronized (relay.active) {
                if (relay.closed || !local.isCurrent()) throw refused("cancelled");
                relay.server.start(5000, true);
                relay.playbackUrl = "http://" + relay.server.authority() + relay.rootPath;
            }
            return relay;
        } catch (IOException | RuntimeException failure) { relay.close(); throw safeFailure(failure); }
    }

    public boolean isLocalProxyLease() { return localProxyLease != null; }
    public boolean beginLocalProxyTransition() { return localProxyLease == null || localProxyLease.beginTransition(); }
    public boolean activateLocalProxy() { return localProxyLease == null || localProxyLease.activate(); }

    /** Verifies the item and starts its loopback lease; call on a worker. */
    public static VodMpvQueueTransport open(String upstream, Map<String, String> headers) throws IOException {
        return open(upstream, headers, null);
    }

    // The test exchange runs after the same target, redirect, and header policy as real traffic.
    static VodMpvQueueTransport open(String upstream, Map<String, String> headers, Interceptor exchange) throws IOException {
        return open(upstream, headers, exchange, null);
    }

    static VodMpvQueueTransport open(String upstream, Map<String, String> headers, Interceptor exchange,
                                    java.util.function.UnaryOperator<String> hlsAdFilter) throws IOException {
        return open(upstream, headers, exchange, hlsAdFilter, ignored -> { });
    }

    public static VodMpvQueueTransport openBound(String upstream, Map<String, String> headers, boolean adblock,
                                                  java.util.function.Consumer<VodMpvQueueTransport> owner) throws IOException {
        return openBound(upstream, headers, adblock, 0, owner);
    }

    public static VodMpvQueueTransport openBound(String upstream, Map<String, String> headers, boolean adblock,
                                                  long selectedHlsBitrate,
                                                  java.util.function.Consumer<VodMpvQueueTransport> owner) throws IOException {
        return openBound(upstream, headers, adblock, selectedHlsBitrate, 0L, owner);
    }

    public static VodMpvQueueTransport openBound(String upstream, Map<String, String> headers, boolean adblock,
                                                  long selectedHlsBitrate, long warmStartPositionMs,
                                                  java.util.function.Consumer<VodMpvQueueTransport> owner) throws IOException {
        return open(upstream, headers, null,
                adblock ? androidx.media3.exoplayer.hls.playlist.HlsAdsParser::process : null,
                owner, selectedHlsBitrate, Math.max(0L, warmStartPositionMs), true);
    }

    private static VodMpvQueueTransport open(String upstream, Map<String, String> headers, Interceptor exchange,
                                              java.util.function.UnaryOperator<String> hlsAdFilter,
                                              java.util.function.Consumer<VodMpvQueueTransport> owner) throws IOException {
        return open(upstream, headers, exchange, hlsAdFilter, owner, 0, 0L, false);
    }

    private static VodMpvQueueTransport open(String upstream, Map<String, String> headers, Interceptor exchange,
                                              java.util.function.UnaryOperator<String> hlsAdFilter,
                                              java.util.function.Consumer<VodMpvQueueTransport> owner,
                                              long selectedHlsBitrate, boolean warmHls) throws IOException {
        return open(upstream, headers, exchange, hlsAdFilter, owner, selectedHlsBitrate, 0L, warmHls);
    }

    private static VodMpvQueueTransport open(String upstream, Map<String, String> headers, Interceptor exchange,
                                              java.util.function.UnaryOperator<String> hlsAdFilter,
                                              java.util.function.Consumer<VodMpvQueueTransport> owner,
                                              long selectedHlsBitrate, long warmStartPositionMs, boolean warmHls) throws IOException {
        VodMpvQueueTransport lease = null;
        try {
            if (upstream == null || !SiteApi.isMpvPreparedHttpUrl(upstream)) throw refused("target");
            HttpUrl target = HttpUrl.get(upstream);
            requireTarget(target);
            Headers.Builder fixed = new Headers.Builder();
            if (headers != null) {
                for (Map.Entry<String, String> header : headers.entrySet()) {
                    if (!TRANSPORT_HEADERS.contains(header.getKey().toLowerCase(Locale.ROOT))) {
                        fixed.set(header.getKey(), header.getValue());
                    }
                }
            }
            lease = new VodMpvQueueTransport(target, fixed.build(), exchange, hlsAdFilter);
            owner.accept(lease);
            lease.prepare();
            if (warmHls && lease.hls) {
                try {
                    lease.prewarmFirstHlsMedia(selectedHlsBitrate, warmStartPositionMs);
                } catch (IOException | RuntimeException warmFailure) {
                    lease.hlsWarmStatus = "warmup_" + refusalReason(safeFailure(warmFailure));
                }
            }
            synchronized (lease.active) {
                if (lease.closed) throw refused();
                lease.server.start(5000, true);
                lease.playbackUrl = "http://" + lease.server.authority() + lease.rootPath;
            }
            return lease;
        } catch (IOException | RuntimeException failure) {
            if (lease != null) lease.close();
            throw safeFailure(failure);
        }
    }

    public boolean hasNativeMediaRequest() { return nativeMediaRequest; }

    public boolean hasReplayedHlsWarmMedia() { return hlsWarmMediaReplayed; }

    MpvVodQueueEvidence queueEvidence() { return queueEvidence; }

    public Boolean hlsAdblockAtPrepare() { return hls ? hlsAdFilter != null : null; }

    public String hlsWarmStatus() { return hlsWarmStatus; }

    HlsAdTimeline adTimeline() { return adTimeline(0); }

    HlsAdTimeline adTimeline(long selectedBitsPerSecond) {
        return MpvHlsProxy.resolveAdTimeline(directAdTimeline, variantAdTimelines,
                selectedBitsPerSecond, declaredVideoVariantCount);
    }

    public String manifestMimeType() { return rootMime; }

    boolean prewarmFirstHlsMedia(long selectedBitsPerSecond) throws IOException {
        return prewarmFirstHlsMedia(selectedBitsPerSecond, 0L);
    }

    boolean prewarmFirstHlsMedia(long selectedBitsPerSecond, long startPositionMs) throws IOException {
        if (!hls) return false;
        hlsWarmStatus = "selected_variant_unavailable";
        Resource media = firstDirectHlsMedia;
        List<HlsPlaylistRewriter.Segment> segments = directHlsSegments;
        if (media == null) {
            Resource selected = selectedHlsPlaylist(selectedBitsPerSecond);
            if (selected == null || selected.key.variant() == null) return false;
            if (selected.manifest == null) {
                try (Fetch manifestFetch = fetch(selected.key.url(), false, null, true)) {
                    Response response = manifestFetch.response;
                    requireIdentity(response);
                    if (response.code() != 200 || !response.headers("Content-Range").isEmpty()) throw refusedHttp(response);
                    if (classify(sniff(response, responseLength(response, false)), response.header("Content-Type")) != Kind.HLS)
                        throw refused("selected_hls_playlist");
                    selected.mime = PLAYLIST_MIME;
                    selected.manifest = prepareManifest(readManifest(response), selected.key.variant(), selected.depth, Kind.HLS);
                }
            }
            VariantDepth key = new VariantDepth(selected.depth, selected.key.variant());
            media = firstHlsMediaByVariant.get(key);
            segments = hlsSegmentsByVariant.getOrDefault(key, List.of());
            if (media == null || media.key.role() != HlsPlaylistRewriter.UriRole.MEDIA_SEGMENT) return false;
        }
        if (!warmMediaResource(media, true)) return false;
        boolean offsetWarmed = false;
        if (startPositionMs > 0 && segments != null && !segments.isEmpty()) {
            long effectiveStartMs = adTimeline(selectedBitsPerSecond).skipTargetMs(startPositionMs);
            int targetIndex = segmentIndexAtPosition(segments, effectiveStartMs);
            if (targetIndex >= 0) {
                for (int i = targetIndex; i < Math.min(segments.size(), targetIndex + 2); i++) {
                    Resource offsetMedia = resources.get(segments.get(i).uri());
                    if (offsetMedia == null || offsetMedia == media
                            || offsetMedia.key.role() != HlsPlaylistRewriter.UriRole.MEDIA_SEGMENT
                            || offsetMedia.byteRange) continue;
                    try {
                        if (warmMediaResource(offsetMedia, false)) offsetWarmed = true;
                    } catch (IOException | RuntimeException ignored) {
                        // Opportunistic offset prewarm must never break the already-warmed segment 0.
                    }
                }
            }
        }
        hlsWarmStatus = offsetWarmed ? "ready_offset" : "ready";
        return true;
    }

    private boolean warmMediaResource(Resource media, boolean primary) throws IOException {
        if (media.key.role() != HlsPlaylistRewriter.UriRole.MEDIA_SEGMENT) return false;
        if (media.byteRange) { if (primary) hlsWarmStatus = "byte_range_deferred"; return false; }
        synchronized (media.warmLock) { if (media.warmPrefix != null) return true; }
        Fetch candidate = fetch(media.key.url(), false, null, true);
        boolean stored = false;
        try {
            Response response = candidate.response;
            requireIdentity(response);
            if (response.code() != 200 || !response.headers("Content-Range").isEmpty()) throw refusedHttp(response);
            long length = responseLength(response, false);
            if (length == 0) throw refused("hls_empty_segment");
            byte[] initial = sniff(response, length);
            Kind kind = classify(initial, response.header("Content-Type"));
            if (kind != Kind.MEDIA) throw refused("hls_segment_reference");
            if (needsNativeProbe(initial, null, length)) kind = classifyNativeWindow(response, null, length);
            if (kind != Kind.MEDIA) throw refused("hls_segment_reference");
            int maxWarmBytes = primary ? HLS_WARM_PREFIX_BYTES : HLS_WARM_OFFSET_SEGMENT_MAX_BYTES;
            byte[] prefix = response.peekBody(maxWarmBytes).bytes();
            if (prefix.length == 0) throw refused("hls_empty_segment");
            boolean complete = !primary && length > 0 && prefix.length >= length;
            if (!complete) candidate.call.timeout().clearTimeout();
            synchronized (active) {
                if (closed) throw refused("cancelled");
                synchronized (media.warmLock) {
                    if (media.warmPrefix != null) throw refused("hls_segment_already_warm");
                    media.warmPrefix = prefix;
                    media.warmComplete = complete;
                    if (!complete) {
                        candidate.warmOwner = media;
                        media.warmFetch = candidate;
                    }
                    media.warmMime = response.header("Content-Type", BINARY_MIME);
                    media.warmAcceptRanges = response.header("Accept-Ranges");
                    media.warmLength = length;
                    stored = true;
                }
            }
            if (complete) candidate.close();
            if (countsAsMedia(media)) queueEvidence.noteMediaRead(prefix.length);
            return true;
        } finally {
            if (!stored) candidate.close();
        }
    }

    private static int segmentIndexAtPosition(List<HlsPlaylistRewriter.Segment> segments, long positionMs) {
        if (positionMs <= 0 || segments == null || segments.isEmpty()) return -1;
        for (int i = 0; i < segments.size(); i++) {
            HlsPlaylistRewriter.Segment segment = segments.get(i);
            long endMs = Math.round((segment.startSeconds() + segment.durationSeconds()) * 1000.0);
            if (positionMs < endMs) return i;
        }
        return -1;
    }

    /** Matches the immutable foreground projection, never merely another loopback lease. */
    public boolean matchesPreparedSource(String url, Map<String, String> sourceHeaders) {
        if (localProxyLease != null) {
            synchronized (active) {
                return !closed && playbackUrl != null && localProxyLease.playbackUrl().equals(url) && localProxyLease.isCurrent();
            }
        }
        try {
            Headers.Builder fixed = new Headers.Builder();
            if (sourceHeaders != null) {
                for (var header : sourceHeaders.entrySet()) {
                    if (!TRANSPORT_HEADERS.contains(header.getKey().toLowerCase(Locale.ROOT)))
                        fixed.set(header.getKey(), header.getValue());
                }
            }
            synchronized (active) {
                return !closed && playbackUrl != null && upstream.equals(HttpUrl.get(url))
                        && headers.toMultimap().equals(fixed.build().toMultimap());
            }
        } catch (RuntimeException refused) {
            return false;
        }
    }

    public String playbackUrl() {
        return playbackUrl;
    }

    @Override
    public void close() {
        List<Call> calls;
        synchronized (active) {
            if (closed) return;
            closed = true;
            calls = List.copyOf(active);
        }
        for (Call call : calls) call.cancel();
        server.stop();
        for (Resource resource : resources.values()) resource.discardWarm();
        client.connectionPool().evictAll();
        if (localProxyLease != null) localProxyLease.close();
    }

    private enum Kind { MEDIA, HLS, DASH }

    private record ResourceKey(HttpUrl url, HlsPlaylistRewriter.UriRole role,
                               HlsPlaylistRewriter.Variant variant) {}

    private record VariantDepth(int depth, HlsPlaylistRewriter.Variant variant) {}

    private static final class Resource {
        final ResourceKey key;
        final int depth;
        final Object warmLock = new Object();
        volatile byte[] manifest;
        volatile String mime;
        volatile boolean byteRange;
        volatile byte[] warmPrefix;
        volatile boolean warmComplete;
        volatile Fetch warmFetch;
        volatile String warmMime;
        volatile String warmAcceptRanges;
        volatile long warmLength = -1;
        Resource(ResourceKey key, int depth) { this.key = key; this.depth = depth; }
        Fetch takeWarmFetch() {
            synchronized (warmLock) {
                Fetch fetch = warmFetch;
                warmFetch = null;
                return fetch;
            }
        }
        void discardWarmFetch() {
            Fetch fetch;
            synchronized (warmLock) {
                fetch = warmFetch;
                warmFetch = null;
            }
            if (fetch != null) fetch.close();
        }
        void forgetWarmFetch(Fetch fetch) {
            synchronized (warmLock) {
                if (warmFetch == fetch) warmFetch = null;
            }
        }
        void discardWarm() {
            discardWarmFetch();
            synchronized (warmLock) {
                warmPrefix = null;
                warmComplete = false;
                warmMime = null;
                warmAcceptRanges = null;
                warmLength = -1;
            }
        }
    }

    private void prepare() throws IOException {
        String probe = upstream.encodedPath().toLowerCase(Locale.ROOT).endsWith(".m3u8")
                ? null : "bytes=0-" + (SNIFF_BYTES - 1);
        try (Fetch fetch = fetch(upstream, false, probe, true)) {
            Response response = fetch.response;
            requireIdentity(response);
            if (response.code() != 200 && response.code() != 206) throw refusedHttp(response);
            CheckedRange partial = response.code() == 206 ? checkContentRange(response, probe, false) : null;
            if (partial == null) responseLength(response, false);
            byte[] bytes = response.peekBody(partial == null ? SNIFF_BYTES : partial.length() + 1).bytes();
            if (partial != null && bytes.length != partial.length()) throw refused("range_body_length");
            long length = partial == null ? responseLength(response, false) : partial.length();
            Kind kind = classify(bytes, response.header("Content-Type"));
            if (kind == Kind.MEDIA && needsNativeProbe(bytes, partial, length)) {
                kind = partial == null ? classifyNativeWindow(response, null, length) : probeNativeReferenceWindow();
            }
            if (kind != Kind.MEDIA) {
                hls = kind == Kind.HLS;
                rootMime = hls ? PLAYLIST_MIME : "application/dash+xml";
                Manifest manifest = partial == null ? readManifest(response) : readManifest(upstream);
                playlist = prepareManifest(manifest, null, 0, kind);
            }
        }
        rootPath = prefix + (hls ? "index.m3u8" : "index.media");
    }

    private static boolean needsNativeProbe(byte[] bytes, CheckedRange partial, long length) {
        if (bytes.length >= MAX_NATIVE_PROBE_BYTES || (partial == null ? length == bytes.length : partial.total() == bytes.length)) return false;
        if (bytes.length > 0 && bytes[0] == 0) return false;
        return !matroskaProbeWins(bytes) && !transportStreamProbeWins(bytes);
    }

    // Match the pinned MPEG-TS probe at its initial 2 KiB window; weaker scores still need reference inspection.
    private static boolean transportStreamProbeWins(byte[] bytes) {
        int size = Math.min(bytes.length, 2048);
        int count = size / 204;
        if (count < 10) return false;
        int pid = ((bytes[1] & 0xff) << 8 | (bytes[2] & 0xff)) & 0x1fff;
        for (int packetSize : new int[]{188, 192, 204}) {
            int[] phases = new int[packetSize];
            int total = 0;
            int best = 0;
            for (int i = 0; i < packetSize * count - 3; i++) {
                if ((bytes[i] & 0xff) != 0x47 || pid != 0x1fff && (bytes[i + 3] & 0x30) == 0) continue;
                int phase = i % packetSize;
                best = Math.max(best, ++phases[phase]);
                total++;
            }
            int score = best - Math.max(total - 10 * best, 0) / 10;
            if (score * 10 / count >= 10) return true;
        }
        return false;
    }

    // A complete EBML header with a known DocType scores MAX in pinned libavformat.
    private static boolean matroskaProbeWins(byte[] bytes) {
        if (bytes.length < 5 || bytes[0] != (byte) 0x1a || bytes[1] != 0x45
                || bytes[2] != (byte) 0xdf || bytes[3] != (byte) 0xa3) return false;
        int size = 1;
        int mask = 0x80;
        int first = bytes[4] & 0xff;
        while (mask != 0 && (first & mask) == 0) { mask >>= 1; size++; }
        if (mask == 0 || 4 + size > bytes.length) return false;
        long length = first & (mask - 1);
        for (int i = 5; i < 4 + size; i++) length = (length << 8) | (bytes[i] & 0xff);
        if (length == (1L << (7 * size)) - 1 || length > bytes.length - 4 - size) return false;
        String header = new String(bytes, 4 + size, (int) length, StandardCharsets.US_ASCII);
        return header.contains("matroska") || header.contains("webm");
    }

    private Kind probeNativeReferenceWindow() throws IOException {
        String range = "bytes=0-" + (MAX_NATIVE_PROBE_BYTES - 1);
        try (Fetch fetch = fetch(upstream, false, range, true)) {
            Response response = fetch.response;
            requireIdentity(response);
            if (response.code() != 200 && response.code() != 206) throw refusedHttp(response);
            CheckedRange partial = response.code() == 206 ? checkContentRange(response, range, false) : null;
            long length = partial == null ? responseLength(response, false) : partial.length();
            return classifyNativeWindow(response, partial, length);
        }
    }

    private static Kind classifyNativeWindow(Response response, CheckedRange partial, long length) throws IOException {
        long limit = partial != null && length < MAX_NATIVE_PROBE_BYTES ? length + 1 : MAX_NATIVE_PROBE_BYTES;
        byte[] bytes = response.peekBody(limit).bytes();
        if (partial != null && length < MAX_NATIVE_PROBE_BYTES && bytes.length != length) throw refused("probe_range_body");
        if (bytes.length < MAX_NATIVE_PROBE_BYTES && (partial != null ? partial.total() != bytes.length
                : length >= 0 && length != bytes.length)) throw refused("probe_window_incomplete");
        return classify(bytes, response.header("Content-Type"));
    }

    private record Manifest(HttpUrl url, String text, int bytes) {}

    private static String normalizedText(byte[] bytes) {
        java.nio.charset.Charset charset = StandardCharsets.UTF_8;
        if (bytes.length >= 2 && (bytes[0] & 255) == 255 && (bytes[1] & 255) == 254) charset = StandardCharsets.UTF_16LE;
        else if (bytes.length >= 2 && (bytes[0] & 255) == 254 && (bytes[1] & 255) == 255) charset = StandardCharsets.UTF_16BE;
        String text = new String(bytes, charset).stripLeading();
        if (text.startsWith("\uFEFF")) text = text.substring(1).stripLeading();
        return text;
    }

    private static Kind classify(byte[] bytes, String contentType) throws IOException {
        String text = normalizedText(bytes);
        String mime = contentType == null ? "" : contentType.toLowerCase(Locale.ROOT);
        if (text.startsWith("#EXTM3U") || mime.contains("mpegurl") || mime.contains("m3u8")) return Kind.HLS;
        String lower = text.toLowerCase(Locale.ROOT);
        if (mime.contains("dash+xml") || lower.startsWith("<mpd")
                || lower.startsWith("<?xml") && lower.contains("<mpd")) return Kind.DASH;
        boolean sdpBody = SDP_CONNECTION.matcher(text).find();
        if (mime.contains("application/sdp") || lower.startsWith("v=0") || sdpBody
                || lower.startsWith("# mpv edl") || lower.startsWith("[playlist]")
                || lower.startsWith("[reference]") || lower.startsWith("[internetshortcut]") || lower.startsWith("<asx")
                || lower.startsWith("<smil") || lower.startsWith("<playlist")
                || lower.startsWith("<!doctype") || lower.startsWith("<?xml")
                || mime.contains("scpls") || mime.contains("xspf") || mime.contains("asx")) {
            throw refused("unguarded_references");
        }
        return Kind.MEDIA;
    }

    private Manifest readManifest(HttpUrl url) throws IOException {
        requireTarget(url);
        try (Fetch fetch = fetch(url, false, null, true)) {
            Response response = fetch.response;
            requireIdentity(response);
            if (response.code() != 200) throw refusedHttp(response);
            return readManifest(response);
        }
    }

    private Manifest readManifest(Response response) throws IOException {
        long length = responseLength(response, false);
        if (length > MAX_PLAYLIST_BYTES) throw refused("manifest_length");
        var source = response.body().source();
        if (source.request(MAX_PLAYLIST_BYTES + 1L)) throw refused("manifest_length");
        byte[] bytes = source.readByteArray();
        if (length >= 0 && bytes.length != length) throw refused("manifest_body_length");
        synchronized (resources) {
            if (bytes.length > MAX_PLAYLIST_BYTES - manifestBytes) throw refused("manifest_length");
            manifestBytes += bytes.length;
        }
        return new Manifest(response.request().url(), normalizedText(bytes), bytes.length);
    }

    private byte[] prepareManifest(Manifest manifest, HlsPlaylistRewriter.Variant inherited,
                                   int depth, Kind kind) throws IOException {
        if (depth > MAX_MANIFEST_DEPTH) throw refused("manifest_depth");
        String text = kind == Kind.HLS ? rewriteHls(manifest, inherited, depth) : rewriteDash(manifest, depth);
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        if (bytes.length > 2 * MAX_PLAYLIST_BYTES) throw refused("manifest_length");
        return bytes;
    }

    private static String resourceSuffix(HttpUrl url, HlsPlaylistRewriter.UriRole role) {
        if (role == HlsPlaylistRewriter.UriRole.VARIANT_PLAYLIST) return ".m3u8";
        String path = url.encodedPath().toLowerCase(Locale.ROOT);
        int slash = path.lastIndexOf('/');
        int dot = path.lastIndexOf('.');
        if (dot > slash && dot + 1 < path.length()) {
            String extension = path.substring(dot + 1);
            if (extension.length() <= 12 && extension.chars().allMatch(ch -> ch >= 'a' && ch <= 'z' || ch >= '0' && ch <= '9')) {
                return isFragmentedMp4(path) ? ".mp4" : "." + extension;
            }
        }
        return role == HlsPlaylistRewriter.UriRole.MEDIA_SEGMENT ? ".ts" : ".bin";
    }

    private String register(HttpUrl url, HlsPlaylistRewriter.UriRole role,
                            HlsPlaylistRewriter.Variant variant, int depth) throws IOException {
        requireTarget(url);
        ResourceKey key = new ResourceKey(url, role, variant);
        synchronized (resources) {
            String existing = resourceNames.get(key);
            if (existing != null) return existing;
            if (resources.size() + templates.size() >= MAX_SEGMENTS) throw refused("resource_count");
            String suffix = resourceSuffix(url, role);
            String path = prefix + "resource/" + (resources.size() + templates.size()) + suffix;
            resourceNames.put(key, path);
            resources.put(path, new Resource(key, depth));
            return path;
        }
    }

    private String rewriteHls(Manifest manifest, HlsPlaylistRewriter.Variant inherited, int depth) throws IOException {
        String text = manifest.text();
        if (!text.startsWith("#EXTM3U")) throw refused("manifest");
        boolean master = text.contains("#EXT-X-STREAM-INF:");
        if (!master && !text.contains("#EXT-X-ENDLIST")) throw refused("not_vod");
        if (master && text.contains("#EXT-X-ENDLIST")) throw refused("manifest");
        if (text.contains("#EXT-X-CONTENT-STEERING:")) throw refused("hls_external_steering");
        if (text.contains("{$")) throw refused("unresolved_hls_variable");
        for (String line : text.split("\n")) {
            if (line.length() > 8192) throw refused("manifest_line");
            validateHlsUriAttributes(line.trim());
        }
        HlsPlaylistRewriter.Result rewritten;
        try {
            rewritten = HlsPlaylistRewriter.rewrite(text, inherited, (uri, cacheable, context) -> {
                try {
                    HttpUrl target = manifest.url().resolve(uri);
                    String path = register(target, context.role(), context.variant(), depth + 1);
                    Resource mapped = resources.get(path);
                    if (context.byteRange()) mapped.byteRange = true;
                    if (context.role() == HlsPlaylistRewriter.UriRole.VARIANT_PLAYLIST
                            && context.variant() != null && context.variant().kind() == HlsPlaylistRewriter.VariantKind.STREAM) {
                        int childDepth = depth + 1;
                        Map<HlsPlaylistRewriter.Variant, Resource> children = hlsVariantPlaylists.computeIfAbsent(
                                childDepth, ignored -> new ConcurrentHashMap<>());
                        Set<HlsPlaylistRewriter.Variant> ambiguous = ambiguousHlsVariants.computeIfAbsent(
                                childDepth, ignored -> ConcurrentHashMap.newKeySet());
                        Resource previous = children.putIfAbsent(context.variant(), mapped);
                        if (previous != null && previous != mapped) ambiguous.add(context.variant());
                    }
                    return new HlsPlaylistRewriter.MappedUri(path, path);
                } catch (IOException denied) { throw new IllegalArgumentException(denied); }
            });
        } catch (IllegalArgumentException failure) { throw refused("manifest_target"); }
        if (depth == 0) declaredVideoVariantCount = (int) rewritten.variants().stream()
                .filter(entry -> entry.variant().kind() == HlsPlaylistRewriter.VariantKind.STREAM).count();
        if (!master && !rewritten.segments().isEmpty()) {
            Resource first = resources.get(rewritten.segments().get(0).uri());
            if (first != null && first.key.role() == HlsPlaylistRewriter.UriRole.MEDIA_SEGMENT) {
                if (inherited == null && depth == 0) {
                    firstDirectHlsMedia = first;
                    directHlsSegments = rewritten.segments();
                } else if (inherited != null && inherited.kind() == HlsPlaylistRewriter.VariantKind.STREAM) {
                    VariantDepth key = new VariantDepth(depth, inherited);
                    firstHlsMediaByVariant.put(key, first);
                    hlsSegmentsByVariant.put(key, rewritten.segments());
                }
            }
        }
        if (!master && hlsAdFilter != null) {
            HlsAdTimeline timeline;
            try { timeline = HlsAdTimeline.from(text, hlsAdFilter.apply(text)); }
            catch (RuntimeException unavailable) { throw refused("hls_ad_policy_unavailable"); }
            if (inherited == null) {
                if (depth == 0) directAdTimeline = timeline;
            } else if (inherited.kind() == HlsPlaylistRewriter.VariantKind.STREAM) {
                variantAdTimelines.merge(inherited, timeline,
                        (first, next) -> first.sameCuts(next) ? first : HlsAdTimeline.NONE);
            }
        }
        // URI attributes left inline by the rewriter must not carry a remote location.
        var attribute = Pattern.compile("(?:[A-Z0-9-]*URI)=\"([^\"]*)\"").matcher(rewritten.text());
        while (attribute.find()) {
            String uri = attribute.group(1);
            if (!uri.startsWith(prefix) && !uri.startsWith("data:")) throw refused("manifest_uri");
        }
        return rewritten.text();
    }

    private static void validateHlsUriAttributes(String line) throws IOException {
        if (!line.startsWith("#") || !line.regionMatches(true, 0, "#EXT", 0, 4)
                || !URI_ASSIGNMENT.matcher(line).find()) return;
        int colon = line.indexOf(':');
        if (colon < 0) throw refused("manifest_uri");
        Set<String> names = new HashSet<>();
        int cursor = colon + 1;
        while (cursor < line.length()) {
            while (cursor < line.length() && Character.isWhitespace(line.charAt(cursor))) cursor++;
            int nameStart = cursor;
            while (cursor < line.length() && isAttributeNameChar(line.charAt(cursor))) cursor++;
            if (cursor == nameStart) throw refused("manifest_uri");
            String name = line.substring(nameStart, cursor);
            if (!names.add(name)) throw refused("manifest_uri");
            boolean spacedName = cursor < line.length() && Character.isWhitespace(line.charAt(cursor));
            while (cursor < line.length() && Character.isWhitespace(line.charAt(cursor))) cursor++;
            if (name.equalsIgnoreCase("URI") && spacedName) throw refused("manifest_uri");
            if (cursor >= line.length() || line.charAt(cursor++) != '=') throw refused("manifest_uri");
            boolean spacedValue = cursor < line.length() && Character.isWhitespace(line.charAt(cursor));
            while (cursor < line.length() && Character.isWhitespace(line.charAt(cursor))) cursor++;
            boolean quoted = cursor < line.length() && line.charAt(cursor) == '"';
            if (quoted && spacedValue) throw refused("manifest_uri");
            int valueStart = quoted ? ++cursor : cursor;
            if (quoted) {
                while (cursor < line.length() && line.charAt(cursor) != '"') {
                    if (Character.isISOControl(line.charAt(cursor))) throw refused("manifest_uri");
                    cursor++;
                }
                if (cursor >= line.length()) throw refused("manifest_uri");
                String value = line.substring(valueStart, cursor++);
                while (cursor < line.length() && Character.isWhitespace(line.charAt(cursor))) cursor++;
                if (name.equalsIgnoreCase("URI")) {
                    if (!name.equals("URI") || value.isEmpty()) throw refused("manifest_uri");
                    if (value.regionMatches(true, 0, "data:", 0, 5)
                            && !line.startsWith("#EXT-X-KEY:") && !line.startsWith("#EXT-X-SESSION-KEY:")) {
                        throw refused("inline_manifest_reference");
                    }
                }
            } else {
                while (cursor < line.length() && line.charAt(cursor) != ',') {
                    char ch = line.charAt(cursor++);
                    if (ch == '"' || Character.isISOControl(ch)) throw refused("manifest_uri");
                }
                String value = line.substring(valueStart, cursor).trim();
                if (value.isEmpty() || name.equalsIgnoreCase("URI")) throw refused("manifest_uri");
            }
            if (cursor == line.length()) return;
            if (line.charAt(cursor++) != ',') throw refused("manifest_uri");
            if (cursor == line.length()) throw refused("manifest_uri");
        }
    }

    private static boolean isAttributeNameChar(char value) {
        return value >= 'A' && value <= 'Z' || value >= 'a' && value <= 'z'
                || value >= '0' && value <= '9' || value == '-';
    }

    private static final Pattern URI_ASSIGNMENT = Pattern.compile("(?i)URI\\s*=");
    private static final Pattern SDP_CONNECTION = Pattern.compile("(?m)^\r?c=IN IP");
    private static final Pattern DASH_VARIABLE = Pattern.compile("\\$\\$|\\$(RepresentationID|Number|Bandwidth|Time)(%0([1-9][0-9]?)d)?\\$");

    private record Substitution(String name, int width, Set<String> allowed) {}

    private record Template(String pathPrefix, Pattern leaf, String remote,
                            List<Substitution> substitutions, HlsPlaylistRewriter.UriRole role, int depth) {
        HttpUrl resolve(String path) throws IOException {
            if (!path.startsWith(pathPrefix)) return null;
            Matcher match = leaf.matcher(path.substring(pathPrefix.length()));
            if (!match.matches()) return null;
            String result = remote;
            Map<String, String> values = new HashMap<>();
            for (int i = 0; i < substitutions.size(); i++) {
                Substitution substitution = substitutions.get(i);
                String value = match.group(i + 1);
                if (substitution.name().equals("RepresentationID")) {
                    if (!substitution.allowed().contains(value)) return null;
                } else {
                    if (value.length() > Math.max(19, substitution.width())) return null;
                    try { if (Long.parseLong(value) < 0) return null; }
                    catch (NumberFormatException invalid) { return null; }
                }
                String canonical = substitution.name().equals("RepresentationID") ? value : Long.toString(Long.parseLong(value));
                if (!substitution.name().equals("RepresentationID")) {
                    String expected = substitution.width() == 0 ? canonical
                            : String.format(Locale.ROOT, "%0" + substitution.width() + "d", Long.parseLong(value));
                    if (!expected.equals(value)) return null;
                }
                String previous = values.putIfAbsent(substitution.name(), canonical);
                if (previous != null && !previous.equals(canonical)) return null;
                result = result.replace("WEBHTVTEMPLATE" + i + "END", value);
            }
            HttpUrl target = HttpUrl.parse(result);
            requireTarget(target);
            return target;
        }
    }

    private String registerTemplate(HttpUrl base, String uri, Element owner, HlsPlaylistRewriter.UriRole role, int depth) throws IOException {
        Matcher matcher = DASH_VARIABLE.matcher(uri);
        StringBuilder remote = new StringBuilder();
        StringBuilder leaf = new StringBuilder("item");
        StringBuilder regex = new StringBuilder("item");
        List<Substitution> substitutions = new ArrayList<>();
        int position = 0;
        while (matcher.find()) {
            String literal = uri.substring(position, matcher.start());
            if (literal.contains("$")) throw refused("dash_template");
            remote.append(literal);
            if (matcher.group().equals("$$")) remote.append('$');
            else {
                String name = matcher.group(1);
                int width = matcher.group(3) == null ? 0 : Integer.parseInt(matcher.group(3));
                if (width > 19 || name.equals("RepresentationID") && width != 0) throw refused("dash_template");
                Set<String> allowed = name.equals("RepresentationID") ? representationIds(owner) : Set.of();
                if (name.equals("RepresentationID") && allowed.isEmpty()) throw refused("dash_template");
                int index = substitutions.size();
                remote.append("WEBHTVTEMPLATE").append(index).append("END");
                leaf.append('-').append(matcher.group());
                regex.append('-').append(name.equals("RepresentationID") ? "([A-Za-z0-9_.~-]{1,128})" : "([0-9]{1,19})");
                substitutions.add(new Substitution(name, width, allowed));
            }
            position = matcher.end();
        }
        String tail = uri.substring(position);
        if (tail.contains("$") || uri.contains("WEBHTVTEMPLATE")) throw refused("dash_template");
        remote.append(tail);
        if (substitutions.isEmpty()) return register(base.resolve(remote.toString()), role, null, depth);
        // Only URL path/query values may vary; scheme, authority and traversal cannot be substituted.
        HttpUrl checked = base.resolve(remote.toString());
        requireTarget(checked);
        if (checked.host().contains("WEBHTVTEMPLATE".toLowerCase(Locale.ROOT))
                || checked.username().contains("WEBHTVTEMPLATE") || checked.password().contains("WEBHTVTEMPLATE")) throw refused("dash_template");
        synchronized (resources) {
            if (resources.size() + templates.size() >= MAX_SEGMENTS) throw refused("resource_count");
            String path = prefix + "template/" + (resources.size() + templates.size()) + "/";
            templates.add(new Template(path, Pattern.compile(regex + "\\.m4s"), checked.toString(), List.copyOf(substitutions), role, depth));
            return path + leaf + ".m4s";
        }
    }

    private static Set<String> representationIds(Element owner) {
        Set<String> ids = new HashSet<>();
        for (Node current = owner; current instanceof Element element; current = current.getParentNode()) {
            if (localName(element).equals("Representation")) {
                String id = element.getAttribute("id");
                if (id.matches("[A-Za-z0-9_.~-]{1,128}")) ids.add(id);
                return Set.copyOf(ids);
            }
            var representations = element.getElementsByTagNameNS("*", "Representation");
            for (int i = 0; i < representations.getLength(); i++) {
                String id = ((Element) representations.item(i)).getAttribute("id");
                if (id.matches("[A-Za-z0-9_.~-]{1,128}")) ids.add(id);
            }
            if (!ids.isEmpty()) return Set.copyOf(ids);
        }
        return Set.of();
    }

    private String rewriteDash(Manifest manifest, int depth) throws IOException {
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setNamespaceAware(true);
            String upper = manifest.text().toUpperCase(Locale.ROOT);
            if (upper.contains("<!DOCTYPE") || upper.contains("<!ENTITY")) throw refused("dash_entity");
            factory.setExpandEntityReferences(false);
            var builder = factory.newDocumentBuilder();
            builder.setEntityResolver((publicId, systemId) -> { throw new org.xml.sax.SAXException("External entity refused"); });
            var document = builder.parse(new InputSource(new StringReader(manifest.text())));
            Element root = document.getDocumentElement();
            if (!localName(root).equals("MPD") || "dynamic".equals(root.getAttribute("type"))) throw refused("dash_manifest");
            materializeDashSegments(root);
            rewriteDashElement(root, manifest.url(), depth + 1, 0);
            TransformerFactory transforms = TransformerFactory.newInstance();
            var output = new BoundedStringWriter(2 * MAX_PLAYLIST_BYTES);
            transforms.newTransformer().transform(new DOMSource(document), new StreamResult(output));
            return output.toString();
        } catch (IOException failure) { throw failure; }
        catch (Exception invalid) { throw refused("dash_manifest"); }
    }

    private record DashCost(long nodes, long chars) {}

    private static final class BoundedStringWriter extends Writer {
        private final StringBuilder value = new StringBuilder();
        private final int limit;
        BoundedStringWriter(int limit) { this.limit = limit; }
        private void reserve(int length) throws IOException {
            if (length < 0 || length > limit - value.length()) throw new IOException("Manifest output bound");
        }
        @Override public void write(char[] data, int offset, int length) throws IOException {
            reserve(length);
            value.append(data, offset, length);
        }
        @Override public void write(String data, int offset, int length) throws IOException {
            reserve(length);
            value.append(data, offset, offset + length);
        }
        @Override public void write(int character) throws IOException {
            reserve(1);
            value.append((char) character);
        }
        @Override public void flush() { }
        @Override public void close() { }
        @Override public String toString() { return value.toString(); }
    }

    private static DashCost dashCost(Element root, IdentityHashMap<Element, DashCost> cache) throws IOException {
        DashCost known = cache.get(root);
        if (known != null) return known;
        long nodes = 0;
        long chars = 0;
        ArrayDeque<Node> pending = new ArrayDeque<>();
        pending.push(root);
        while (!pending.isEmpty()) {
            Node node = pending.pop();
            nodes++;
            if (nodes > MAX_DASH_MATERIALIZED_NODES || chars > MAX_DASH_MATERIALIZED_CHARS) {
                throw refused("dash_expansion");
            }
            String name = node.getNodeName();
            if (name != null) chars += name.length();
            String text = node.getNodeValue();
            if (text != null) chars += text.length();
            if (node instanceof Element element) {
                var attributes = element.getAttributes();
                for (int i = 0; i < attributes.getLength(); i++) {
                    Node attribute = attributes.item(i);
                    nodes++;
                    chars += attribute.getNodeName().length();
                    if (attribute.getNodeValue() != null) chars += attribute.getNodeValue().length();
                }
            }
            for (Node child = node.getFirstChild(); child != null; child = child.getNextSibling()) pending.push(child);
        }
        DashCost cost = new DashCost(nodes, chars);
        cache.put(root, cost);
        return cost;
    }

    private static void preflightDashMaterialization(Element root, org.w3c.dom.NodeList representations) throws IOException {
        if (representations.getLength() > MAX_SEGMENTS) throw refused("resource_count");
        IdentityHashMap<Element, DashCost> costs = new IdentityHashMap<>();
        long expandedNodes = 0;
        long expandedChars = 0;
        for (int i = 0; i < representations.getLength(); i++) {
            Node representation = representations.item(i);
            for (Node scope = representation; scope instanceof Element owner; scope = scope.getParentNode()) {
                for (Node node = owner.getFirstChild(); node != null; node = node.getNextSibling()) {
                    if (!(node instanceof Element descriptor) || !segmentDescriptor(descriptor)) continue;
                    DashCost cost = dashCost(descriptor, costs);
                    expandedNodes += cost.nodes();
                    expandedChars += cost.chars();
                    if (expandedNodes > MAX_DASH_MATERIALIZED_NODES
                            || expandedChars > MAX_DASH_MATERIALIZED_CHARS) throw refused("dash_expansion");
                }
            }
        }
    }

    private static boolean segmentDescriptor(Element element) {
        return List.of("SegmentTemplate", "SegmentList", "SegmentBase").contains(localName(element));
    }

    private static void materializeDashSegments(Element root) throws IOException {
        var representations = root.getElementsByTagNameNS("*", "Representation");
        preflightDashMaterialization(root, representations);
        for (int i = 0; i < representations.getLength(); i++) {
            Element representation = (Element) representations.item(i);
            Element combined = null;
            for (Node scope = representation; scope instanceof Element owner; scope = scope.getParentNode()) {
                for (Node node = owner.getFirstChild(); node != null; node = node.getNextSibling()) {
                    if (!(node instanceof Element descriptor) || !segmentDescriptor(descriptor)) continue;
                    if (combined == null) combined = (Element) descriptor.cloneNode(true);
                    else if (localName(combined).equals(localName(descriptor))) {
                        var attributes = descriptor.getAttributes();
                        for (int j = 0; j < attributes.getLength(); j++) {
                            Node attribute = attributes.item(j);
                            if (!combined.hasAttribute(attribute.getNodeName())) combined.setAttributeNS(
                                    attribute.getNamespaceURI(), attribute.getNodeName(), attribute.getNodeValue());
                        }
                        Set<String> present = new HashSet<>();
                        for (Node next = combined.getFirstChild(); next != null; next = next.getNextSibling()) {
                            if (next instanceof Element existing) present.add(localName(existing));
                        }
                        for (Node child = descriptor.getFirstChild(); child != null; child = child.getNextSibling()) {
                            if (child instanceof Element inherited && !present.contains(localName(inherited))) combined.appendChild(inherited.cloneNode(true));
                        }
                    }
                    break;
                }
            }
            if (combined != null) {
                List<Node> old = new ArrayList<>();
                for (Node child = representation.getFirstChild(); child != null; child = child.getNextSibling()) {
                    if (child instanceof Element descriptor && segmentDescriptor(descriptor)) old.add(child);
                }
                for (Node child : old) representation.removeChild(child);
                representation.appendChild(combined);
            }
        }
        // All effective descriptors now live under the representation whose BaseURL applies.
        var all = root.getElementsByTagNameNS("*", "*");
        List<Node> obsolete = new ArrayList<>();
        for (int i = 0; i < all.getLength(); i++) {
            Element element = (Element) all.item(i);
            if (segmentDescriptor(element) && element.getParentNode() instanceof Element parent
                    && !localName(parent).equals("Representation")) obsolete.add(element);
        }
        for (Node node : obsolete) node.getParentNode().removeChild(node);
    }

    private static String localName(Element element) {
        return element.getLocalName() == null ? element.getTagName() : element.getLocalName();
    }

    private static HttpUrl resolveDashBase(HttpUrl inherited, Element element) throws IOException {
        String xmlBase = element.getAttributeNS(XMLConstants.XML_NS_URI, "base");
        HttpUrl base = xmlBase.isEmpty() ? inherited : inherited.resolve(xmlBase);
        requireTarget(base);
        HttpUrl target = base.resolve(element.getTextContent().strip());
        requireTarget(target);
        return target;
    }

    private void rewriteDashElement(Element element, HttpUrl inheritedBase, int depth, int xmlDepth) throws IOException {
        if (xmlDepth > 128) throw refused("manifest_depth");
        HttpUrl base = inheritedBase;
        String xmlBase = element.getAttributeNS(XMLConstants.XML_NS_URI, "base");
        if (!xmlBase.isEmpty()) {
            base = base.resolve(xmlBase);
            requireTarget(base);
            element.removeAttributeNS(XMLConstants.XML_NS_URI, "base");
        }
        List<Element> children = new ArrayList<>();
        List<Element> bases = new ArrayList<>();
        for (Node node = element.getFirstChild(); node != null; node = node.getNextSibling()) {
            if (node instanceof Element child) {
                children.add(child);
                if (localName(child).equals("BaseURL")) bases.add(child);
            }
        }
        HttpUrl childBase = base;
        if (!bases.isEmpty()) {
            childBase = resolveDashBase(base, bases.get(0));
            requireTarget(childBase);
            for (Element item : bases) {
                HttpUrl target = resolveDashBase(base, item);
                item.removeAttributeNS(XMLConstants.XML_NS_URI, "base");
                item.setTextContent(register(target, element.getElementsByTagNameNS("*", "SegmentBase").getLength() > 0
                        ? HlsPlaylistRewriter.UriRole.OTHER : HlsPlaylistRewriter.UriRole.MEDIA_SEGMENT, null, depth));
            }
        }
        String name = localName(element);
        if (name.equals("SegmentTemplate")) {
            for (String attribute : List.of("media", "initialization", "index")) {
                if (element.hasAttribute(attribute)) element.setAttribute(attribute,
                        registerTemplate(childBase, element.getAttribute(attribute), element,
                                attribute.equals("media") ? HlsPlaylistRewriter.UriRole.MEDIA_SEGMENT : HlsPlaylistRewriter.UriRole.OTHER, depth));
            }
        } else if (name.equals("SegmentURL") || name.equals("Initialization") || name.equals("RepresentationIndex")) {
            for (String attribute : List.of("media", "index", "sourceURL")) {
                if (element.hasAttribute(attribute)) element.setAttribute(attribute,
                        register(childBase.resolve(element.getAttribute(attribute)),
                                name.equals("SegmentURL") ? HlsPlaylistRewriter.UriRole.MEDIA_SEGMENT : HlsPlaylistRewriter.UriRole.OTHER,
                                null, depth));
            }
        }
        if (name.equals("UTCTiming") && element.hasAttribute("value")
                && !element.getAttribute("schemeIdUri").contains("direct")) {
            element.setAttribute("value", register(childBase.resolve(element.getAttribute("value")),
                    HlsPlaylistRewriter.UriRole.OTHER, null, depth));
        }
        if (name.equals("Location") || name.equals("PatchLocation")) throw refused("dash_reference");
        var attributes = element.getAttributes();
        for (int i = 0; i < attributes.getLength(); i++) {
            Node attribute = attributes.item(i);
            String attributeName = attribute.getNodeName();
            if ("href".equals(attribute.getLocalName()) || "href".equals(attributeName)) throw refused("dash_reference");
            String value = attribute.getNodeValue();
            if (!attributeName.startsWith("xmlns") && !attributeName.equals("schemeIdUri")
                    && !attributeName.endsWith("schemaLocation") && (value.startsWith("http:") || value.startsWith("https:")
                    || value.startsWith("file:") || value.startsWith("//"))) throw refused("dash_reference");
        }
        for (Element child : children) if (!localName(child).equals("BaseURL")) rewriteDashElement(child, childBase, depth, xmlDepth + 1);
    }

    private Resource resource(String path) throws IOException {
        Resource fixed = resources.get(path);
        if (fixed != null) return fixed;
        synchronized (resources) {
            for (Template template : templates) {
                HttpUrl url = template.resolve(path);
                if (url != null) return new Resource(new ResourceKey(url, template.role(), null), template.depth());
            }
        }
        return null;
    }

    private Response cachedLocalFetch(HttpUrl url, boolean head, String range) throws IOException {
        if (!upstream.equals(url) || !localProxyLease.isCurrent()) throw refused("local_target");
        long total = localProxyLease.contentLength();
        if (total <= 0) return null;
        long start = 0, end = total - 1;
        if (range != null) {
            var match = RANGE.matcher(range);
            if (!match.matches() || match.group(1).isEmpty()) return null;
            try {
                start = Long.parseLong(match.group(1));
                if (!match.group(2).isEmpty()) end = Math.min(end, Long.parseLong(match.group(2)));
            } catch (NumberFormatException invalid) { return null; }
            if (start >= total || end < start) return null;
        }
        long length = end - start + 1;
        var request = new Request.Builder().url(url).build();
        var builder = new Response.Builder().request(request).protocol(okhttp3.Protocol.HTTP_1_1)
                .code(range == null ? 200 : 206).message(range == null ? "OK" : "Partial Content")
                .header("Content-Type", localProxyLease.contentType()).header("Content-Length", Long.toString(length))
                .header("Accept-Ranges", "bytes");
        if (range != null) builder.header("Content-Range", "bytes " + start + "-" + end + "/" + total);
        if (head) return builder.body(okhttp3.ResponseBody.create(null, new byte[0])).build();
        var source = localProxyLease.cachedMediaSource();
        try {
            source.open(new androidx.media3.datasource.DataSpec.Builder().setUri(url.toString())
                    .setPosition(start).setLength(length).build());
            var stream = new InputStream() {
                @Override public int read() throws IOException { byte[] one = new byte[1]; return read(one, 0, 1) < 0 ? -1 : one[0] & 255; }
                @Override public int read(byte[] data, int offset, int count) throws IOException { return source.read(data, offset, count); }
                @Override public void close() throws IOException { source.close(); }
            };
            return builder.body(okhttp3.ResponseBody.create(okhttp3.MediaType.parse(localProxyLease.contentType()),
                    length, okio.Okio.buffer(okio.Okio.source(stream)))).build();
        } catch (IOException | RuntimeException failure) { source.close(); throw failure; }
    }

    private Fetch fetch(HttpUrl url, boolean head, String range, boolean probe) throws IOException {
        Request.Builder request = new Request.Builder().url(url).headers(headers).header("Accept-Encoding", "identity");
        if (head) request.head();
        if (range != null) request.header("Range", range);
        if (localProxyLease != null && (!upstream.equals(url) || !localProxyLease.isCurrent())) throw refused("local_target");
        Call call = localProxyLease == null ? client.newCall(request.build()) : localProxyLease.helperCalls().newCall(request.build());
        if (probe) call.timeout().timeout(12, TimeUnit.SECONDS);
        synchronized (active) {
            if (closed || active.size() >= MAX_REQUESTS) throw refused();
            active.add(call);
        }
        try {
            Response cached = localProxyLease == null ? null : cachedLocalFetch(url, head, range);
            return new Fetch(call, cached == null ? call.execute() : cached);
        } catch (IOException | RuntimeException failure) {
            release(call);
            throw call.isCanceled() ? refused("cancelled") : safeFailure(failure);
        }
    }

    private void release(Call call) {
        synchronized (active) {
            active.remove(call);
        }
    }

    private Resource selectedHlsPlaylist(long bitsPerSecond) {
        Map<HlsPlaylistRewriter.Variant, Resource> variants = hlsVariantPlaylists.get(1);
        if (variants == null || variants.isEmpty()) return null;
        Set<HlsPlaylistRewriter.Variant> ambiguous = ambiguousHlsVariants.getOrDefault(1, Set.of());
        Resource selected = null;
        int matches = 0;
        for (Map.Entry<HlsPlaylistRewriter.Variant, Resource> entry : variants.entrySet()) {
            HlsPlaylistRewriter.Variant variant = entry.getKey();
            if (bitsPerSecond > 0 && bitsPerSecond != variant.bandwidth()
                    && bitsPerSecond != variant.averageBandwidth()) continue;
            if (ambiguous.contains(variant)) continue;
            selected = entry.getValue();
            matches++;
        }
        if (matches == 1) return selected;
        if (bitsPerSecond <= 0 && matches == 0 && variants.size() == 1 && ambiguous.isEmpty())
            return variants.values().iterator().next();
        return null;
    }

    private NanoHTTPD.Response manifestResponse(byte[] bytes, String mime, boolean head) {
        return NanoHTTPD.newFixedLengthResponse(Status.OK, mime,
                new ByteArrayInputStream(head ? new byte[0] : bytes), bytes.length);
    }

    private static byte[] sniff(Response response, long length) throws IOException {
        return response.peekBody(length >= 0 ? Math.min(length, SNIFF_BYTES) : SNIFF_BYTES).bytes();
    }

    private boolean countsAsMedia(Resource resource) {
        if (resource == null) return true;
        if (resource.key.role() != HlsPlaylistRewriter.UriRole.MEDIA_SEGMENT) return false;
        for (Resource other : resources.values()) {
            if (other.key.url().equals(resource.key.url())
                    && other.key.role() != HlsPlaylistRewriter.UriRole.MEDIA_SEGMENT) return false;
        }
        return true;
    }

    private NanoHTTPD.Response relayWarm(Resource resource, String range) throws IOException {
        byte[] prefix = resource.warmPrefix;
        if (prefix == null || prefix.length == 0) return null;
        String mime = resource.warmMime == null ? BINARY_MIME : resource.warmMime;
        long total = resource.warmLength;
        if (range != null) {
            Matcher match = RANGE.matcher(range);
            if (!match.matches()) return null;
            long start;
            long end;
            try {
                String first = match.group(1);
                String last = match.group(2);
                if (first.isEmpty()) {
                    if (total < 0 || last.isEmpty()) { resource.discardWarmFetch(); return null; }
                    long suffix = Long.parseLong(last);
                    start = Math.max(0, total - suffix);
                    end = total - 1;
                } else {
                    start = Long.parseLong(first);
                    if (last.isEmpty()) {
                        if (total < 0) { resource.discardWarmFetch(); return null; }
                        end = total - 1;
                    } else end = Long.parseLong(last);
                }
                if (total >= 0) {
                    if (start >= total) {
                        var unsatisfied = empty(Status.RANGE_NOT_SATISFIABLE);
                        unsatisfied.addHeader("Content-Range", "bytes */" + total);
                        return unsatisfied;
                    }
                    end = Math.min(end, total - 1);
                }
                if (end < start) { resource.discardWarmFetch(); return null; }
            } catch (NumberFormatException malformed) {
                resource.discardWarmFetch();
                return null;
            }
            if (end < prefix.length) {
                byte[] bytes = java.util.Arrays.copyOfRange(prefix, (int) start, (int) end + 1);
                var partial = NanoHTTPD.newFixedLengthResponse(Status.PARTIAL_CONTENT, mime,
                        new ByteArrayInputStream(bytes), bytes.length);
                partial.addHeader("Content-Range", "bytes " + start + "-" + end + "/" + (total < 0 ? "*" : total));
                if ("bytes".equalsIgnoreCase(resource.warmAcceptRanges) || total >= 0 && total <= prefix.length) {
                    partial.addHeader("Accept-Ranges", "bytes");
                }
                hlsWarmMediaReplayed = true;
                return partial;
            }
            if (total < 0 || start > HLS_WARM_PREFIX_BYTES * 4L) { resource.discardWarmFetch(); return null; }
            Fetch ranged = resource.takeWarmFetch();
            if (ranged == null) return null;
            long wanted = end - start + 1;
            try {
                InputStream source = ranged.stream(countsAsMedia(resource));
                InputStream body;
                if (start < prefix.length) {
                    skipFully(source, prefix.length);
                    byte[] cached = java.util.Arrays.copyOfRange(prefix, (int) start, prefix.length);
                    body = new java.io.SequenceInputStream(new ByteArrayInputStream(cached), limit(source, wanted - cached.length));
                } else {
                    skipFully(source, start);
                    body = limit(source, wanted);
                }
                var response = NanoHTTPD.newFixedLengthResponse(Status.PARTIAL_CONTENT, mime, body, wanted);
                response.addHeader("Content-Range", "bytes " + start + "-" + end + "/" + (total < 0 ? "*" : total));
                response.addHeader("Accept-Ranges", "bytes");
                hlsWarmMediaReplayed = true;
                return response;
            } catch (IOException | RuntimeException failure) {
                ranged.close();
                throw failure;
            }
        }
        if (resource.warmComplete) {
            var full = NanoHTTPD.newFixedLengthResponse(Status.OK, mime,
                    new ByteArrayInputStream(prefix), prefix.length);
            if ("bytes".equalsIgnoreCase(resource.warmAcceptRanges) || prefix.length > 0) {
                full.addHeader("Accept-Ranges", "bytes");
            }
            hlsWarmMediaReplayed = true;
            return full;
        }
        Fetch warmed = resource.takeWarmFetch();
        if (warmed == null) return null;
        try {
            InputStream source = warmed.stream(countsAsMedia(resource));
            skipFully(source, prefix.length);
            InputStream body = new java.io.SequenceInputStream(new ByteArrayInputStream(prefix), source);
            NanoHTTPD.Response response = total >= 0
                    ? NanoHTTPD.newFixedLengthResponse(Status.OK, mime, body, total)
                    : NanoHTTPD.newChunkedResponse(Status.OK, mime, body);
            if ("bytes".equalsIgnoreCase(resource.warmAcceptRanges)) response.addHeader("Accept-Ranges", "bytes");
            hlsWarmMediaReplayed = true;
            return response;
        } catch (IOException | RuntimeException failure) {
            warmed.close();
            throw failure;
        }
    }

    private static void skipFully(InputStream input, long count) throws IOException {
        byte[] buffer = new byte[8192];
        long remaining = count;
        while (remaining > 0) {
            int read = input.read(buffer, 0, (int) Math.min(buffer.length, remaining));
            if (read < 0) throw refused("warm_range_body");
            remaining -= read;
        }
    }

    private static InputStream limit(InputStream input, long length) {
        return new FilterInputStream(input) {
            private long remaining = length;
            @Override public int read() throws IOException {
                if (remaining <= 0) return -1;
                int value = super.read();
                if (value >= 0) remaining--;
                return value;
            }
            @Override public int read(byte[] bytes, int offset, int count) throws IOException {
                if (remaining <= 0) return -1;
                int read = super.read(bytes, offset, (int) Math.min(count, remaining));
                if (read > 0) remaining -= read;
                return read;
            }
        };
    }

    private NanoHTTPD.Response relay(HttpUrl target, Resource resource, boolean head, String range) throws IOException {
        if (resource != null && resource.manifest != null) return manifestResponse(resource.manifest, resource.mime, head);
        if (!head && resource != null) {
            NanoHTTPD.Response warm = relayWarm(resource, range);
            if (warm != null) return warm;
        }
        Fetch fetch = fetch(target, head, range, false);
        boolean streaming = false;
        try {
            Response response = fetch.response;
            requireIdentity(response);
            if (response.code() == 416 && range != null) {
                var result = empty(Status.RANGE_NOT_SATISFIABLE);
                String contentRange = response.header("Content-Range", "");
                if (UNSATISFIABLE.matcher(contentRange).matches()) result.addHeader("Content-Range", contentRange);
                return result;
            }
            boolean partial = response.code() == 206;
            if (!partial && response.code() != 200) throw refusedHttp(response);
            CheckedRange checked = partial ? checkContentRange(response, range, head) : null;
            long length = checked == null ? responseLength(response, head) : checked.length();
            if (!head && (checked == null || checked.start() == 0)) {
                byte[] initial = sniff(response, length);
                Kind kind = classify(initial, response.header("Content-Type"));
                if (kind == Kind.MEDIA && needsNativeProbe(initial, checked, length)) {
                    kind = classifyNativeWindow(response, checked, length);
                }
                if (kind != Kind.MEDIA) {
                    if (partial) throw refused("manifest_range");
                    int depth = resource == null ? 0 : resource.depth;
                    byte[] bytes = prepareManifest(readManifest(response), resource == null ? null : resource.key.variant(), depth, kind);
                    String mime = kind == Kind.HLS ? PLAYLIST_MIME : "application/dash+xml";
                    if (resource != null) {
                        resource.mime = mime;
                        resource.manifest = bytes;
                    }
                    return manifestResponse(bytes, mime, false);
                }
            }
            Status status = partial ? Status.PARTIAL_CONTENT : Status.OK;
            String mime = response.header("Content-Type", BINARY_MIME);
            var body = head ? new ByteArrayInputStream(new byte[0]) : fetch.stream(countsAsMedia(resource));
            NanoHTTPD.Response result = length >= 0
                    ? NanoHTTPD.newFixedLengthResponse(status, mime, body, length)
                    : NanoHTTPD.newChunkedResponse(status, mime, body);
            if (partial) result.addHeader("Content-Range", response.header("Content-Range"));
            if (partial || "bytes".equalsIgnoreCase(response.header("Accept-Ranges"))) result.addHeader("Accept-Ranges", "bytes");
            streaming = !head;
            return result;
        } finally {
            if (!streaming) fetch.close();
        }
    }

    private static void requireIdentity(Response response) throws IOException {
        List<String> encodings = response.headers("Content-Encoding");
        if (!encodings.isEmpty() && (encodings.size() != 1 || !encodings.get(0).equalsIgnoreCase("identity")))
            throw refused("content_encoding");
    }

    private static long responseLength(Response response, boolean head) throws IOException {
        List<String> lengths = response.headers("Content-Length");
        if (lengths.isEmpty()) return head ? -1 : response.body().contentLength();
        if (lengths.size() != 1) throw refused("content_length");
        long length;
        try {
            length = Long.parseLong(lengths.get(0));
        } catch (NumberFormatException malformed) {
            throw refused("content_length");
        }
        if (length < 0 || (!head && response.body().contentLength() >= 0 && response.body().contentLength() != length))
            throw refused("content_length");
        return length;
    }

    private record CheckedRange(long start, long length, long total) {}

    private static CheckedRange checkContentRange(Response response, String range, boolean head) throws IOException {
        if (range == null || response.headers("Content-Range").size() != 1) throw refused("content_range");
        Matcher requested = RANGE.matcher(range);
        Matcher returned = CONTENT_RANGE.matcher(response.header("Content-Range", ""));
        if (!requested.matches() || !returned.matches()) throw refused("content_range");
        try {
            long start = Long.parseLong(returned.group(1));
            long end = Long.parseLong(returned.group(2));
            long total = "*".equals(returned.group(3)) ? -1 : Long.parseLong(returned.group(3));
            if (end < start || total >= 0 && end >= total) throw refused("content_range");
            long length = Math.addExact(end - start, 1);
            long declared = responseLength(response, head);
            if (declared >= 0 && length != declared) throw refused("range_body_length");
            String first = requested.group(1);
            String last = requested.group(2);
            if (first.isEmpty()) {
                if (total < 0 || start != Math.max(0, total - Long.parseLong(last)) || end != total - 1)
                    throw refused("content_range");
            } else if (start != Long.parseLong(first) || (!last.isEmpty() && end > Long.parseLong(last))) {
                throw refused("content_range");
            }
            return new CheckedRange(start, length, total);
        } catch (ArithmeticException | NumberFormatException malformed) {
            throw refused("content_range");
        }
    }

    private static boolean validRange(String value) {
        Matcher match = RANGE.matcher(value);
        if (!match.matches()) return false;
        String start = match.group(1);
        String end = match.group(2);
        try {
            if (start.isEmpty()) return !end.isEmpty() && Long.parseLong(end) > 0;
            return end.isEmpty() ? Long.parseLong(start) >= 0 : Long.parseLong(start) <= Long.parseLong(end);
        } catch (NumberFormatException malformed) {
            return false;
        }
    }

    private static boolean isFragmentedMp4(String path) {
        return path.endsWith(".mp4") || path.endsWith(".m4s") || path.endsWith(".m4a")
                || path.endsWith(".cmfv") || path.endsWith(".cmfa") || path.endsWith(".mov");
    }

    private static boolean sameOrigin(HttpUrl first, HttpUrl second) {
        return first.host().equals(second.host()) && first.port() == second.port() && first.scheme().equals(second.scheme());
    }

    private static void requireTarget(HttpUrl target) throws IOException {
        if (target == null || target.fragment() != null || !target.username().isEmpty() || !target.password().isEmpty()) {
            throw refused("target");
        }
        String host = target.host();
        if (host.equals("localhost") || host.endsWith(".localhost") || host.endsWith(".")) throw refused("target");
        if (host.indexOf(':') >= 0 || LITERAL_ADDRESS.matcher(host).matches()) {
            requirePublicAddresses(List.of(InetAddress.getByName(host)));
        }
    }

    static List<InetAddress> requirePublicAddresses(List<InetAddress> addresses) throws UnknownHostException {
        if (addresses.isEmpty()) throw new UnknownHostException("Queue transport destination refused");
        for (InetAddress address : addresses) {
            byte[] bytes = address.getAddress();
            int first = bytes[0] & 0xff;
            if (address.isAnyLocalAddress() || address.isLoopbackAddress() || address.isLinkLocalAddress()
                    || address.isMulticastAddress()
                    || (bytes.length == 4 && (first == 0 || first >= 224))
                    || (bytes.length == 16 && (first & 0xe0) != 0x20 && (first & 0xfe) != 0xfc)) {
                throw new UnknownHostException("Queue transport destination refused");
            }
        }
        return addresses;
    }

    private static final class Refusal extends IOException {
        final String reason;
        final String destination;
        Refusal(String reason, String destination) {
            super("Queue transport refused: " + reason);
            this.reason = reason;
            this.destination = destination;
        }
    }

    public static String refusalReason(IOException error) {
        return error instanceof Refusal refusal ? refusal.reason : "other";
    }

    private static Refusal safeFailure(Throwable error) {
        if (error instanceof Refusal refusal) return refusal;
        if (error instanceof SiteApi.PreparedTransportRefused) return refused("target");
        if (error instanceof UnknownHostException) return refused("dns_or_address");
        if (error instanceof javax.net.ssl.SSLException) return refused("tls");
        if (error instanceof java.io.InterruptedIOException) return refused("timeout_or_interrupted");
        return refused(error instanceof IOException ? "network_io" : "invalid_response");
    }

    public static String refusalDestination(IOException error) {
        return error instanceof Refusal refusal ? refusal.destination : "unknown";
    }

    private Refusal refusedHttp(Response response) {
        int status = response.code();
        return new Refusal(status >= 100 && status <= 599 ? "http_" + status : "http_status",
                sameOrigin(upstream, response.request().url()) ? "same_origin" : "cross_origin");
    }

    private static Refusal refused(String reason) {
        return new Refusal(reason, "unknown");
    }

    private static Refusal refused() {
        return refused("policy");
    }

    private static NanoHTTPD.Response empty(NanoHTTPD.Response.IStatus status) {
        return NanoHTTPD.newFixedLengthResponse(status, "text/plain", "");
    }

    private final class Loopback extends NanoHTTPD {
        Loopback() {
            super(LOOPBACK, 0);
            setAsyncRunner(new DefaultAsyncRunner() {
                @Override
                public void exec(ClientHandler handler) {
                    synchronized (active) {
                        if (closed || getRunning().size() >= MAX_LOCAL_CONNECTIONS) handler.close();
                        else super.exec(handler);
                    }
                }
            });
        }

        String authority() {
            return LOOPBACK + ":" + getListeningPort();
        }

        @Override
        protected boolean useGzipWhenAccepted(NanoHTTPD.Response response) {
            return false;
        }

        @Override
        public NanoHTTPD.Response serve(IHTTPSession request) {
            NanoHTTPD.Response result = serveLease(request);
            result.closeConnection(true);
            result.addHeader("Cache-Control", "no-store");
            return result;
        }

        private NanoHTTPD.Response serveLease(IHTTPSession request) {
            if (!authority().equals(request.getHeaders().get("host"))) return empty(Status.NOT_FOUND);
            String query = request.getQueryParameterString();
            if (query != null && !query.isEmpty()) return empty(Status.NOT_FOUND);
            String path = request.getUri();
            boolean root = rootPath.equals(path);
            Resource resource;
            try { resource = root ? null : resource(path); }
            catch (IOException denied) { return empty(Status.NOT_FOUND); }
            HttpUrl target = root ? upstream : resource == null ? null : resource.key.url();
            if (target == null) return empty(Status.NOT_FOUND);
            boolean head = request.getMethod() == Method.HEAD;
            if (!head && request.getMethod() != Method.GET) {
                var result = empty(Status.METHOD_NOT_ALLOWED);
                result.addHeader("Allow", "GET, HEAD");
                return result;
            }
            String range = request.getHeaders().get("range");
            if (range != null && !validRange(range)) return empty(Status.RANGE_NOT_SATISFIABLE);
            if (root && playlist != null) return manifestResponse(playlist, rootMime, head);
            try {
                if (!head) nativeMediaRequest = true;
                return relay(target, resource, head, range);
            } catch (IOException | RuntimeException ignored) {
                return empty(BAD_GATEWAY);
            }
        }
    }

    private final class Fetch implements Closeable {
        private final Call call;
        private final Response response;
        private final AtomicBoolean released = new AtomicBoolean();
        private volatile Resource warmOwner;

        Fetch(Call call, Response response) {
            this.call = call;
            this.response = response;
        }

        FilterInputStream stream(boolean media) {
            return new FilterInputStream(response.body().byteStream()) {
                private void noteRead(int count) {
                    if (media) queueEvidence.noteMediaRead(count);
                }

                @Override
                public int read() throws IOException {
                    if (localProxyLease != null && !localProxyLease.isCurrent()) throw refused("cancelled");
                    int value = super.read();
                    if (value >= 0) noteRead(1);
                    return value;
                }

                @Override
                public int read(byte[] bytes, int offset, int length) throws IOException {
                    if (localProxyLease != null && !localProxyLease.isCurrent()) throw refused("cancelled");
                    try {
                        int count = super.read(bytes, offset, length);
                        noteRead(count);
                        return count;
                    } catch (IOException ignored) {
                        throw refused();
                    }
                }

                @Override
                public void close() {
                    Fetch.this.close();
                }
            };
        }

        @Override
        public void close() {
            if (!released.compareAndSet(false, true)) return;
            try {
                response.close();
            } finally {
                Resource owner = warmOwner;
                if (owner != null) owner.forgetWarmFetch(this);
                release(call);
            }
        }
    }
}
