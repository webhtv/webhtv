package androidx.media3.mpvplayer;

import com.fongmi.android.tv.api.SiteApi;

import java.io.ByteArrayInputStream;
import java.io.Closeable;
import java.io.FilterInputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.Proxy;
import java.net.UnknownHostException;
import java.nio.ByteBuffer;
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
    private static final String MP4_MIME = "video/mp4";
    private static final String TS_MIME = "video/mp2t";
    private static final NanoHTTPD.Response.IStatus BAD_GATEWAY = new NanoHTTPD.Response.IStatus() {
        @Override
        public String getDescription() { return "502 Bad Gateway"; }

        @Override
        public int getRequestStatus() { return 502; }
    };
    private static final int MAX_PLAYLIST_BYTES = 512 * 1024;
    private static final int MAX_SEGMENTS = 2048;
    private static final int MAX_REQUESTS = 8;
    private static final int MAX_LOCAL_CONNECTIONS = 16;
    private static final Pattern RANGE = Pattern.compile("bytes=([0-9]{0,19})-([0-9]{0,19})");
    private static final Pattern CONTENT_RANGE = Pattern.compile("(?i)bytes ([0-9]{1,19})-([0-9]{1,19})/([0-9]{1,19}|\\*)");
    private static final Pattern UNSATISFIABLE = Pattern.compile("bytes \\*/[0-9]{1,19}");
    private static final Pattern TARGET_DURATION = Pattern.compile("#EXT-X-TARGETDURATION:[1-9][0-9]{0,9}");
    private static final Pattern EXTINF = Pattern.compile("(#EXTINF:[0-9]{1,10}(?:\\.[0-9]{1,9})?,).*");
    private static final String BYTE_RANGE = "[1-9][0-9]{0,18}(?:@[0-9]{1,19})?";
    private static final Pattern EXT_BYTE_RANGE = Pattern.compile("#EXT-X-BYTERANGE:" + BYTE_RANGE);
    // The shared rewriter leaves inline data URIs unchanged; this lease cannot.
    private static final Pattern EXT_MAP = Pattern.compile("#EXT-X-MAP:URI=\"(?!data:)[^\"]+\"(?:,BYTERANGE=\"" + BYTE_RANGE + "\")?");
    private static final Pattern VALUE_TAG = Pattern.compile("#EXT-X-(?:VERSION|MEDIA-SEQUENCE|DISCONTINUITY-SEQUENCE):[0-9]{1,19}");
    private static final Pattern LITERAL_ADDRESS = Pattern.compile("[0-9.]+");
    private static final Set<String> TRANSPORT_HEADERS = Set.of("accept-encoding", "connection", "content-length",
            "expect", "host", "if-range", "keep-alive", "proxy-authenticate", "proxy-authorization",
            "proxy-connection", "range", "te", "trailer", "transfer-encoding", "upgrade");

    private final HttpUrl upstream;
    private final boolean hls;
    private final java.util.function.UnaryOperator<String> hlsAdFilter;
    private HlsAdTimeline adTimeline = HlsAdTimeline.NONE;
    private final Headers headers;
    private final OkHttpClient client;
    private final String prefix = "/mpv-vod-queue/" + UUID.randomUUID() + "/";
    private final String rootPath;
    private final Loopback server = new Loopback();
    private final Set<Call> active = new HashSet<>();
    private boolean closed;
    private byte[] playlist;
    private Map<String, HttpUrl> resources = Map.of();
    private String playbackUrl;
    private volatile boolean nativeMediaRequest;
    private final MpvVodQueueEvidence queueEvidence = new MpvVodQueueEvidence();
    private java.util.Set<String> mediaResourcePaths = java.util.Set.of();

    private VodMpvQueueTransport(HttpUrl upstream, Headers headers, Interceptor exchange,
                                 java.util.function.UnaryOperator<String> hlsAdFilter) {
        this.upstream = upstream;
        this.headers = headers;
        this.hlsAdFilter = hlsAdFilter;
        hls = upstream.encodedPath().toLowerCase(Locale.ROOT).endsWith(".m3u8");
        rootPath = prefix + (hls ? "index.m3u8" : "index.mp4");
        OkHttpClient.Builder builder = new OkHttpClient.Builder().proxy(Proxy.NO_PROXY)
                .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
                .connectTimeout(5, TimeUnit.SECONDS).readTimeout(10, TimeUnit.SECONDS)
                .dns(host -> requirePublicAddresses(Dns.SYSTEM.lookup(host)))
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
        return open(upstream, headers, null,
                adblock ? androidx.media3.exoplayer.hls.playlist.HlsAdsParser::process : null, owner);
    }

    private static VodMpvQueueTransport open(String upstream, Map<String, String> headers, Interceptor exchange,
                                              java.util.function.UnaryOperator<String> hlsAdFilter,
                                              java.util.function.Consumer<VodMpvQueueTransport> owner) throws IOException {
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

    MpvVodQueueEvidence queueEvidence() { return queueEvidence; }

    public Boolean hlsAdblockAtPrepare() { return hls ? hlsAdFilter != null : null; }

    HlsAdTimeline adTimeline() { return adTimeline; }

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
        client.connectionPool().evictAll();
    }

    private void prepare() throws IOException {
        if (!hls) {
            String probe = "bytes=0-15";
            try (Fetch fetch = fetch(upstream, false, probe, true)) {
                Response response = fetch.response;
                requireIdentity(response);
                if (response.code() != 200 && response.code() != 206) throw refusedHttp(response);
                CheckedRange partial = response.code() == 206 ? checkContentRange(response, probe, false) : null;
                byte[] prefix = response.peekBody(partial == null ? 16 : partial.length() + 1).bytes();
                if (partial != null && prefix.length != partial.length()) throw refused("range_body_length");
                if (!isMp4(prefix)) throw refused("not_mp4_prefix");
            }
            return;
        }
        Manifest manifest = readManifest(upstream, MAX_PLAYLIST_BYTES);
        String child = singleVariantUri(manifest.text());
        if (child != null) {
            manifest = readManifest(manifest.url().resolve(child), MAX_PLAYLIST_BYTES - manifest.bytes());
        }
        String checked = checkedPlaylist(manifest.text());
        if (hlsAdFilter != null) {
            try {
                adTimeline = HlsAdTimeline.from(manifest.text(), hlsAdFilter.apply(manifest.text()));
            } catch (RuntimeException unavailable) {
                throw refused("hls_ad_policy_unavailable");
            }
        }
        Map<String, HttpUrl> paths = new HashMap<>();
        Map<HttpUrl, String> names = new HashMap<>();
        var mediaPaths = new java.util.HashSet<String>();
        var nonMediaPaths = new java.util.HashSet<String>();
        HttpUrl base = manifest.url();
        var result = HlsPlaylistRewriter.rewrite(checked, null, (uri, cacheable, context) -> {
            HttpUrl target = base.resolve(uri);
            try {
                requireTarget(target);
            } catch (IOException denied) {
                throw new IllegalArgumentException();
            }
            String path = target.encodedPath().toLowerCase(Locale.ROOT);
            if (path.endsWith(".m3u") || path.endsWith(".m3u8") || names.size() >= MAX_SEGMENTS) {
                throw new IllegalArgumentException();
            }
            // The locked FFmpeg HLS demuxer requires a recognized segment extension.
            String suffix = isFragmentedMp4(path) ? ".mp4" : ".ts";
            String route = names.computeIfAbsent(target, ignored -> prefix + "resource/" + names.size() + suffix);
            paths.put(route, target);
            if (context.role() == HlsPlaylistRewriter.UriRole.MEDIA_SEGMENT) mediaPaths.add(route);
            else nonMediaPaths.add(route);
            return new HlsPlaylistRewriter.MappedUri(route, route);
        });
        playlist = result.text().getBytes(StandardCharsets.UTF_8);
        if (playlist.length > 2 * MAX_PLAYLIST_BYTES) throw refused("manifest_length");
        resources = Map.copyOf(paths);
        // A shared byte-range URI cannot prove that the initialization read was media.
        mediaPaths.removeAll(nonMediaPaths);
        mediaResourcePaths = java.util.Set.copyOf(mediaPaths);
    }

    private record Manifest(HttpUrl url, String text, int bytes) {}

    private Manifest readManifest(HttpUrl url, int limit) throws IOException {
        if (limit <= 0) throw refused("manifest_length");
        requireTarget(url);
        try (Fetch fetch = fetch(url, false, null, true)) {
            Response response = fetch.response;
            requireIdentity(response);
            if (response.code() != 200) throw refusedHttp(response);
            if (response.body().contentLength() > limit) throw refused("manifest_length");
            var source = response.body().source();
            if (source.request(limit + 1L)) throw refused("manifest_length");
            byte[] bytes = source.readByteArray();
            String text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
            return new Manifest(response.request().url(), text, bytes.length);
        }
    }

    private static final Pattern VARIANT_ATTRIBUTE = Pattern.compile("([A-Z0-9-]+)=(\"[^\"\\r\\n]*\"|[^,\"\\r\\n]+)");

    private static String singleVariantUri(String manifest) {
        String[] lines = manifest.split("\\r?\\n");
        if (lines.length == 0 || !"#EXTM3U".equals(lines[0])) return null;
        boolean declared = false;
        String uri = null;
        for (int i = 1; i < lines.length; i++) {
            String line = lines[i].trim();
            if (line.isEmpty() || line.startsWith("#") && !line.startsWith("#EXT")) continue;
            if (!declared && (line.matches("#EXT-X-VERSION:[0-9]+") || line.equals("#EXT-X-INDEPENDENT-SEGMENTS"))) continue;
            if (!declared && line.startsWith("#EXT-X-STREAM-INF:")) {
                var attrs = variantAttributes(line.substring("#EXT-X-STREAM-INF:".length()));
                if (attrs == null || attrs.containsKey("AUDIO") || attrs.containsKey("VIDEO") || attrs.containsKey("SUBTITLES")
                        || !"NONE".equals(attrs.getOrDefault("CLOSED-CAPTIONS", "NONE"))) return null;
                String bandwidth = attrs.get("BANDWIDTH");
                if (bandwidth == null || !bandwidth.matches("[0-9]{1,10}")) return null;
                long bits = Long.parseLong(bandwidth);
                if (bits <= 0 || bits > Integer.MAX_VALUE) return null;
                declared = true;
            } else if (declared && uri == null && !line.startsWith("#")) {
                if (line.contains("{$") || line.chars().anyMatch(c -> c <= 32 || c == 127 || c == '\\')) return null;
                uri = line;
            } else return null;
        }
        return uri;
    }

    private static Map<String, String> variantAttributes(String line) {
        Map<String, String> out = new HashMap<>();
        var token = VARIANT_ATTRIBUTE.matcher(line);
        for (int i = 0; i < line.length();) {
            if (!token.region(i, line.length()).lookingAt() || out.putIfAbsent(token.group(1), token.group(2)) != null) return null;
            i = token.end();
            if (i == line.length()) break;
            if (line.charAt(i++) != ',' || i == line.length()) return null;
        }
        return out;
    }

    private static String checkedPlaylist(String text) throws IOException {
        String[] lines = text.split("\n", -1);
        if (!lines[0].equals("#EXTM3U") && !lines[0].equals("#EXTM3U\r")) throw refused();
        StringBuilder result = new StringBuilder("#EXTM3U\n");
        int segments = 0;
        boolean targetDuration = false;
        boolean pendingSegment = false;
        boolean byterange = false;
        boolean ended = false;
        for (int i = 1; i < lines.length; i++) {
            String line = lines[i].trim();
            if (line.isEmpty() || (line.startsWith("#") && !line.startsWith("#EXT"))) continue;
            if (ended || line.length() > 4096 || line.contains("{$") || line.chars().anyMatch(Character::isISOControl)) {
                throw refused();
            }
            if (!line.startsWith("#")) {
                if (!pendingSegment || ++segments > MAX_SEGMENTS) throw refused();
                pendingSegment = false;
                byterange = false;
            } else if (line.equals("#EXT-X-ENDLIST")) {
                ended = true;
            } else if (TARGET_DURATION.matcher(line).matches()) {
                if (targetDuration) throw refused();
                targetDuration = true;
            } else if (line.startsWith("#EXTINF:")) {
                Matcher duration = EXTINF.matcher(line);
                if (pendingSegment || !duration.matches()) throw refused();
                pendingSegment = true;
                line = duration.group(1);
            } else if (EXT_BYTE_RANGE.matcher(line).matches()) {
                if (!pendingSegment || byterange) throw refused();
                byterange = true;
            } else if (!VALUE_TAG.matcher(line).matches() && !EXT_MAP.matcher(line).matches()
                    && !line.equals("#EXT-X-PLAYLIST-TYPE:VOD") && !line.equals("#EXT-X-DISCONTINUITY")
                    && !line.equals("#EXT-X-INDEPENDENT-SEGMENTS") && !line.equals("#EXT-X-KEY:METHOD=NONE")) {
                throw refused();
            }
            result.append(line).append('\n');
        }
        if (!ended || !targetDuration || pendingSegment || segments == 0) throw refused();
        return result.toString();
    }

    private Fetch fetch(HttpUrl url, boolean head, String range, boolean probe) throws IOException {
        Request.Builder request = new Request.Builder().url(url).headers(headers).header("Accept-Encoding", "identity");
        if (head) request.head();
        if (range != null) request.header("Range", range);
        Call call = client.newCall(request.build());
        if (probe) call.timeout().timeout(12, TimeUnit.SECONDS);
        synchronized (active) {
            if (closed || active.size() >= MAX_REQUESTS) throw refused();
            active.add(call);
        }
        try {
            return new Fetch(call, call.execute());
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

    private NanoHTTPD.Response relay(HttpUrl target, boolean ts, boolean head, String range, boolean media) throws IOException {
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
            if (!head) {
                if (hls) {
                    byte[] bytes = response.peekBody(ts ? 189 : 16).bytes();
                    if (!(ts ? isTs(bytes) : isFragment(bytes))) throw refused();
                } else if (checked == null || checked.start() == 0 && length >= 16) {
                    if (!isMp4(response.peekBody(16).bytes())) throw refused("not_mp4_prefix");
                }
            }
            Status status = partial ? Status.PARTIAL_CONTENT : Status.OK;
            String mime = ts ? TS_MIME : MP4_MIME;
            var body = head ? new ByteArrayInputStream(new byte[0]) : fetch.stream(media);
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

    private record CheckedRange(long start, long length) {}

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
            return new CheckedRange(start, length);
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

    private static boolean isMp4(byte[] prefix) {
        if (prefix.length < 16 || !hasBox(prefix, "ftyp")) return false;
        long size = ByteBuffer.wrap(prefix).getInt() & 0xffffffffL;
        return size >= 16 && (size % 4) == 0;
    }

    private static boolean isFragment(byte[] prefix) {
        return isMp4(prefix) || hasBox(prefix, "styp") || hasBox(prefix, "sidx")
                || hasBox(prefix, "moof") || hasBox(prefix, "mdat") || hasBox(prefix, "emsg");
    }

    private static boolean isTs(byte[] prefix) {
        return prefix.length != 0 && prefix[0] == 0x47 && (prefix.length < 189 || prefix[188] == 0x47);
    }

    private static boolean hasBox(byte[] prefix, String type) {
        return prefix.length >= 8 && prefix[4] == type.charAt(0) && prefix[5] == type.charAt(1)
                && prefix[6] == type.charAt(2) && prefix[7] == type.charAt(3);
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
            int second = bytes[1] & 0xff;
            if (address.isAnyLocalAddress() || address.isLoopbackAddress() || address.isLinkLocalAddress()
                    || address.isSiteLocalAddress() || address.isMulticastAddress()
                    || (bytes.length == 4 && (first == 0 || first >= 224 || (first == 100 && second >= 64 && second <= 127)))
                    || (bytes.length == 16 && (first & 0xe0) != 0x20)) {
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
            HttpUrl target = root ? upstream : resources.get(path);
            if (target == null) return empty(Status.NOT_FOUND);
            boolean head = request.getMethod() == Method.HEAD;
            if (!head && request.getMethod() != Method.GET) {
                var result = empty(Status.METHOD_NOT_ALLOWED);
                result.addHeader("Allow", "GET, HEAD");
                return result;
            }
            String range = request.getHeaders().get("range");
            if (range != null && !validRange(range)) return empty(Status.RANGE_NOT_SATISFIABLE);
            if (root && hls) {
                return newFixedLengthResponse(Status.OK, PLAYLIST_MIME, new ByteArrayInputStream(playlist), playlist.length);
            }
            try {
                if (!head) nativeMediaRequest = true;
                return relay(target, hls && path.endsWith(".ts"), head, range, !hls || mediaResourcePaths.contains(path));
            } catch (IOException | RuntimeException ignored) {
                return empty(BAD_GATEWAY);
            }
        }
    }

    private final class Fetch implements Closeable {
        private final Call call;
        private final Response response;
        private final AtomicBoolean released = new AtomicBoolean();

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
                    int value = super.read();
                    if (value >= 0) noteRead(1);
                    return value;
                }

                @Override
                public int read(byte[] bytes, int offset, int length) throws IOException {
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
                release(call);
            }
        }
    }
}
