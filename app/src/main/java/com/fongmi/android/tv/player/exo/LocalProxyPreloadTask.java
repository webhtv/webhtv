package com.fongmi.android.tv.player.exo;

import android.net.Uri;
import android.util.Base64;

import androidx.media3.datasource.DataSource;
import androidx.media3.datasource.DataSpec;
import androidx.media3.datasource.TransferListener;
import androidx.media3.datasource.cache.Cache;
import androidx.media3.datasource.cache.CacheDataSource;
import androidx.media3.datasource.cache.CacheWriter;
import androidx.media3.datasource.okhttp.OkHttpDataSource;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.bean.Result;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.Proxy;
import java.nio.ByteBuffer;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

import okhttp3.Authenticator;
import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.CookieJar;
import okhttp3.ConnectionPool;
import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

/** An independently owned, bounded speculative task on the deployed local helper. */
public final class LocalProxyPreloadTask implements AutoCloseable {
    private enum Reason {
        REFUSED, INVALID_ORIGIN, INVALID_TASK_URI, HELPER_SIGNATURE, HELPER_STATUS, CURRENT_TASK_MISSING,
        CURRENT_CONFIG, PERMISSION_LOST, CLOSED, UNSUPPORTED_RESULT, UNSUPPORTED_PARSE, UNSUPPORTED_JX,
        UNSUPPORTED_DRM, UNSUPPORTED_PLAY_URL, UNSUPPORTED_MESSAGE, MULTI_URL, CENC_FRAGMENT,
        CENC_METADATA, CENC_KEY, CENC_AUDIO, REMOTE_URL, MANIFEST, RESULT_CLONE, DUPLICATE_REGISTRATION,
        CONTROL_HTTP, CONTROL_BODY, CONTROL_IO, CONTROL_RESPONSE, REGISTRATION_RESPONSE,
        REGISTRATION_TASK_ID, REGISTRATION_URL, WARM_UNAVAILABLE
    }
    private static final class Refusal extends IOException {
        private final Reason reason;
        private final int status;
        private Refusal(Reason reason) { this(reason, 0); }
        private Refusal(Reason reason, int status) { super(reason.name()); this.reason = reason; this.status = status; }
        private String code() { return reason == Reason.CONTROL_HTTP && status >= 100 && status <= 599 ? reason.name() + "_" + status : reason.name(); }
    }
    private static IOException refused(Reason reason) { return new Refusal(reason); }
    public static String refusalReason(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof Refusal refusal) return refusal.code();
            if (cause == cause.getCause()) break;
        }
        if (failure == null) return "UNKNOWN";
        String name = failure.getClass().getSimpleName();
        return name.matches("[A-Za-z][A-Za-z0-9]{0,63}") ? name : "UNKNOWN";
    }
    private static final int CONTROL_LIMIT = 64 * 1024;
    private static final long WARM_LIMIT = 2 * 1024 * 1024;
    private final LocalProxyPreloadPolicy.Origin origin;
    private final HttpUrl root;
    private final OkHttpClient client;
    private final OkHttpClient mediaClient;
    private final OkHttpClient queueClient;
    private final Consumer<Call> ownCall;
    private final BooleanSupplier allowed;
    private final String taskId = UUID.randomUUID().toString();
    private final Set<Call> activeCalls = new HashSet<>();
    private final Set<QueueLease> queueLeases = new HashSet<>();
    private QueueLease activeQueueLease;
    private QueueLease transitioningQueueLease;
    private JsonObject config;
    private Map<String, String> originHeaders = Map.of();
    private String taskUrl;
    private boolean closed;
    private boolean adopted;
    private boolean registrationStarted;
    private boolean registrationInFlight;
    private boolean deletionQueued;
    private CacheWriter writer;
    private Thread warmingThread;
    private long warmed;
    private Cache warmedCache;
    private long warmedContentLength = -1;
    private String warmedContentType = "application/octet-stream";

    private LocalProxyPreloadTask(LocalProxyPreloadPolicy.Origin origin, OkHttpClient base,
            Consumer<Call> ownCall, BooleanSupplier allowed) {
        this.origin = origin;
        this.root = new HttpUrl.Builder().scheme(origin.scheme()).host(origin.host()).port(origin.port()).build();
        var builder = base.newBuilder().proxy(Proxy.NO_PROXY).followRedirects(false).followSslRedirects(false)
                .connectionPool(new ConnectionPool(0, 1, TimeUnit.SECONDS))
                .retryOnConnectionFailure(false).callTimeout(5, TimeUnit.SECONDS)
                .connectTimeout(5, TimeUnit.SECONDS).readTimeout(5, TimeUnit.SECONDS)
                .cookieJar(CookieJar.NO_COOKIES).authenticator(Authenticator.NONE)
                .proxyAuthenticator(Authenticator.NONE).cache(null);
        builder.interceptors().clear();
        builder.networkInterceptors().clear();
        client = builder.build();
        mediaClient = client.newBuilder().callTimeout(25, TimeUnit.SECONDS)
                .readTimeout(25, TimeUnit.SECONDS).build();
        queueClient = mediaClient.newBuilder().callTimeout(0, TimeUnit.SECONDS).build();
        this.ownCall = ownCall;
        this.allowed = allowed;
    }

    public static LocalProxyPreloadTask open(String currentProxyUri, OkHttpClient base,
            Consumer<Call> ownCall, BooleanSupplier allowed) throws IOException {
        var origin = LocalProxyPreloadPolicy.proxyOrigin(currentProxyUri);
        String currentId = taskIdFor(currentProxyUri);
        var task = new LocalProxyPreloadTask(origin, base, ownCall, allowed);
        try {
            JsonObject version = task.control(new Request.Builder().url(task.endpoint("version")).build());
            if (!"VideoStreamProxy".equals(version.get("server").getAsString())
                    || !"catvod-video-stream-proxy".equals(version.get("signature").getAsString())
                    || version.get("version").getAsInt() != 1 || version.get("port").getAsInt() != origin.port()) throw refused(Reason.HELPER_SIGNATURE);
            JsonObject status = task.control(new Request.Builder().url(task.endpoint("status")).build());
            if (!status.has(currentId) || !status.get(currentId).isJsonObject()) throw refused(Reason.CURRENT_TASK_MISSING);
            JsonObject currentTask = status.getAsJsonObject(currentId);
            var config = new JsonObject();
            for (String field : List.of("concurrency", "chunkSize", "prefetchSegments", "segmentRetryCount", "passthrough", "cloudDriveType")) {
                if (!currentTask.has(field)) throw refused(Reason.CURRENT_CONFIG);
                config.add(field, currentTask.get(field).deepCopy());
            }
            if (config.get("concurrency").getAsInt() <= 0 || config.get("chunkSize").getAsInt() <= 0
                    || config.get("prefetchSegments").getAsInt() < 0 || config.get("segmentRetryCount").getAsInt() < 0) throw refused(Reason.CURRENT_CONFIG);
            if (currentTask.has("preferredContentType")) config.add("contentType", currentTask.get("preferredContentType").deepCopy());
            if (currentTask.has("fileName")) config.add("fileName", currentTask.get("fileName").deepCopy());
            task.config = config;
            return task;
        } catch (IOException | RuntimeException invalid) {
            task.close();
            if (invalid instanceof Refusal refusal) throw refusal;
            throw refused(Reason.HELPER_STATUS);
        }
    }

    public static String taskIdFor(String proxyUri) throws IOException {
        if (LocalProxyPreloadPolicy.proxyOrigin(proxyUri) == null) throw refused(Reason.INVALID_ORIGIN);
        var uri = HttpUrl.parse(proxyUri);
        List<String> segments = uri.pathSegments();
        String id;
        if (uri.encodedPath().startsWith("/proxy/")) {
            id = segments.get(segments.size() - 1);
            if (id.endsWith(".iso")) id = id.substring(0, id.length() - 4);
        } else if (segments.size() == 3 && "cenc".equals(segments.get(0)) && "video.mp4".equals(segments.get(2))
                && uri.encodedPath().equals("/cenc/" + segments.get(1) + "/video.mp4")) {
            id = decodeToken(segments.get(1), 4096);
        } else throw refused(Reason.INVALID_TASK_URI);
        if (id.isEmpty() || id.length() > 4096) throw refused(Reason.INVALID_TASK_URI);
        for (int i = 0; i < id.length(); i++) {
            char c = id.charAt(i);
            if (c == '/' || c == '\\' || Character.isISOControl(c)) throw refused(Reason.INVALID_TASK_URI);
        }
        return id;
    }

    private static String decodeToken(String token, int limit) throws IOException {
        if (token.isEmpty() || token.length() > limit || !token.matches("[A-Za-z0-9_-]+={0,2}")) throw refused(Reason.CENC_METADATA);
        try {
            byte[] bytes = Base64.decode(token, Base64.URL_SAFE | Base64.NO_PADDING | Base64.NO_WRAP);
            if (bytes.length > limit) throw refused(Reason.CENC_METADATA);
            return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString();
        } catch (IllegalArgumentException malformed) { throw refused(Reason.CENC_METADATA); }
    }

    private static String cencKey(String raw) throws IOException {
        int marker = raw.indexOf('#');
        if (marker < 0) return null;
        if (!raw.startsWith("#hg-cenc=", marker)) throw refused(Reason.CENC_FRAGMENT);
        try {
            JsonObject metadata = JsonParser.parseString(decodeToken(raw.substring(marker + 9), 16 * 1024)).getAsJsonObject();
            var key = metadata.get("spade_a");
            if (key == null || !key.isJsonPrimitive() || !key.getAsJsonPrimitive().isString()) throw refused(Reason.CENC_KEY);
            String value = key.getAsString();
            if (value.trim().isEmpty() || value.getBytes(StandardCharsets.UTF_8).length > 4096) throw refused(Reason.CENC_KEY);
            if (metadata.has("audio") && !metadata.get("audio").isJsonNull()) {
                var audio = metadata.get("audio");
                if (!audio.isJsonPrimitive() || !audio.getAsJsonPrimitive().isString() || !audio.getAsString().isEmpty()) throw refused(Reason.CENC_AUDIO);
            }
            return value;
        } catch (RuntimeException malformed) { throw refused(Reason.CENC_METADATA); }
    }

    public Result register(Result source, Map<String, String> headers) throws IOException {
        checkAllowed();
        if (source == null) throw refused(Reason.UNSUPPORTED_RESULT);
        if (source.getParse() != 0) throw refused(Reason.UNSUPPORTED_PARSE);
        if (source.getJx() != 0) throw refused(Reason.UNSUPPORTED_JX);
        if (source.getDrm() != null) throw refused(Reason.UNSUPPORTED_DRM);
        if (!source.getPlayUrl().isEmpty()) throw refused(Reason.UNSUPPORTED_PLAY_URL);
        if (source.hasMsg()) throw refused(Reason.UNSUPPORTED_MESSAGE);
        if (source.getUrl().isMulti()) throw refused(Reason.MULTI_URL);
        String raw = source.getUrl().v();
        String cencSpadeA = cencKey(raw);
        String mediaUrl = cencSpadeA == null ? raw : raw.substring(0, raw.indexOf('#'));
        HttpUrl remote = HttpUrl.parse(mediaUrl);
        if (remote == null || !remote.username().isEmpty() || !remote.password().isEmpty()
                || remote.fragment() != null || remote.host().equals("localhost") || remote.host().equals("::1")
                || remote.host().startsWith("127.") || remote.host().equals("0.0.0.0")) throw refused(Reason.REMOTE_URL);
        String path = remote.encodedPath().toLowerCase(Locale.ROOT);
        String format = source.getFormat() == null ? "" : source.getFormat().toLowerCase(Locale.ROOT);
        if (path.endsWith(".m3u8") || path.endsWith(".mpd") || path.endsWith(".ism")
                || format.contains("mpegurl") || format.contains("dash") || format.contains("smoothstreaming")) throw refused(Reason.MANIFEST);
        Result result;
        try { result = Result.fromJson(App.gson().toJson(source)); }
        catch (RuntimeException invalid) { throw refused(Reason.RESULT_CLONE); }
        var merged = new TreeMap<String, String>(String.CASE_INSENSITIVE_ORDER);
        merged.putAll(source.getHeader());
        if (headers != null) merged.putAll(headers);
        JsonObject payload = config.deepCopy();
        payload.addProperty("taskId", taskId);
        payload.addProperty("url", mediaUrl);
        if (cencSpadeA != null) {
            payload.addProperty("cencSpadeA", cencSpadeA);
            payload.addProperty("cloudDriveType", "UNKNOWN");
            payload.addProperty("concurrency", 1);
            payload.addProperty("chunkSize", 1024 * 1024);
            payload.addProperty("prefetchSegments", 1);
            payload.addProperty("segmentRetryCount", 5);
            payload.addProperty("passthrough", false);
            payload.addProperty("contentType", "video/mp4");
        }
        payload.add("headers", App.gson().toJsonTree(merged));
        synchronized (this) {
            checkAllowed();
            if (registrationStarted) throw refused(Reason.DUPLICATE_REGISTRATION);
            registrationStarted = true;
            registrationInFlight = true;
            originHeaders = Map.copyOf(merged);
        }
        boolean success = false;
        try {
            var request = new Request.Builder().url(endpoint("task", "additional"))
                    .post(RequestBody.create(MediaType.get("application/json; charset=utf-8"), App.gson().toJson(payload))).build();
            JsonObject response = control(request);
            String relative = response.get("url").getAsString();
            if (!taskId.equals(response.get("taskId").getAsString())) throw refused(Reason.REGISTRATION_TASK_ID);
            if (!("/proxy/" + taskId).equals(relative)) throw refused(Reason.REGISTRATION_URL);
            if (cencSpadeA != null) relative = "/cenc/" + Base64.encodeToString(taskId.getBytes(StandardCharsets.UTF_8),
                    Base64.URL_SAFE | Base64.NO_PADDING | Base64.NO_WRAP) + "/video.mp4";
            HttpUrl playback = root.resolve(relative);
            if (playback == null || !LocalProxyPreloadPolicy.sameProxyOrigin(origin, playback.toString())) throw refused(Reason.REGISTRATION_URL);
            synchronized (this) {
                checkAllowed();
                taskUrl = playback.toString();
                result.setUrl(taskUrl);
                if (cencSpadeA != null) result.setFormat("video/mp4");
            }
            success = true;
            return result;
        } catch (Refusal refusal) {
            throw refusal;
        } catch (RuntimeException invalid) {
            throw refused(Reason.REGISTRATION_RESPONSE);
        } catch (IOException unavailable) {
            throw refused(Reason.REGISTRATION_RESPONSE);
        } finally {
            synchronized (this) {
                registrationInFlight = false;
                if (!success) closed = true;
                if (closed) deleteOwnedTask();
            }
        }
    }

    public long warm(Cache cache) throws IOException { return warm(cache, WARM_LIMIT); }

    public long warm(Cache cache, long requestedBytes) throws IOException {
        if (requestedBytes <= 0 || requestedBytes > WARM_LIMIT) throw refused(Reason.WARM_UNAVAILABLE);
        final CacheDataSource source;
        final CacheWriter activeWriter;
        synchronized (this) {
            checkAllowed();
            if (taskUrl == null || warmingThread != null) throw refused();
            var http = new OkHttpDataSource.Factory(this::newOwnedMediaCall).setContentTypePredicate(type -> {
                if (type == null) return true;
                String mime = type.toLowerCase(Locale.ROOT);
                return !mime.contains("mpegurl") && !mime.contains("dash") && !mime.contains("smoothstreaming")
                        && !mime.startsWith("text/") && !mime.contains("json") && !mime.contains("xml");
            });
            source = new CacheDataSource.Factory().setCache(cache)
                    .setUpstreamDataSourceFactory(() -> new BoundedSource(http.createDataSource()))
                    .createDataSource();
            var spec = new DataSpec.Builder().setUri(taskUrl).setPosition(0).setLength(requestedBytes).build();
            activeWriter = new CacheWriter(source, spec, new byte[32 * 1024], (length, cached, added) -> {
                synchronized (LocalProxyPreloadTask.this) { warmed = cached; }
                synchronized (LocalProxyPreloadTask.this) {
                    if (closed || adopted || !allowed.getAsBoolean()) cancelIo();
                }
            });
            writer = activeWriter;
            warmingThread = Thread.currentThread();
        }
        try {
            activeWriter.cache();
            checkAllowed();
            synchronized (this) {
                warmed = cache.getCachedBytes(taskUrl, 0, requestedBytes);
                warmedCache = cache;
                if (warmed <= 0) throw refused(Reason.WARM_UNAVAILABLE);
                return warmed;
            }
        } catch (Refusal refusal) {
            throw refusal;
        } catch (IOException | RuntimeException failed) {
            throw refused(Reason.WARM_UNAVAILABLE);
        } finally {
            try { source.close(); } finally {
                synchronized (this) {
                    writer = null;
                    warmingThread = null;
                    notifyAll();
                }
            }
        }
    }

    public synchronized QueueLease queueLease(String mediaId, BooleanSupplier queuedPermission) throws IOException {
        return queueLease(mediaId, queuedPermission, queuedPermission);
    }

    public synchronized QueueLease queueLease(String mediaId, BooleanSupplier queuedPermission, BooleanSupplier transitionPermission) throws IOException {
        if (closed || adopted || taskUrl == null || warmed <= 0 || mediaId == null || mediaId.isBlank()
                || queuedPermission == null || transitionPermission == null || !queuedPermission.getAsBoolean()
                || activeQueueLease != null || transitioningQueueLease != null) throw refused(Reason.PERMISSION_LOST);
        var lease = new QueueLease(this, taskUrl, mediaId, queuedPermission, transitionPermission);
        queueLeases.add(lease);
        return lease;
    }

    public static final class QueueLease implements AutoCloseable {
        private final LocalProxyPreloadTask task;
        private final String url;
        private final String mediaId;
        private final BooleanSupplier queuedPermission;
        private final BooleanSupplier transitionPermission;
        private final Set<Call> calls = new HashSet<>();
        private boolean closed;
        private boolean transitioning;
        private boolean active;
        private enum QueueRefusal {
            PERMISSION_REVOKED, URL_MISMATCH, NON_GET_METHOD, HELPER_REQUEST_CANCELLED, SOURCE_OPEN_FAILED, SOURCE_READ_FAILED
        }
        private volatile QueueRefusal lastQueueRefusal;

        public String queueRefusalReason() { return lastQueueRefusal == null ? "NONE" : lastQueueRefusal.name(); }
        private void refuse(QueueRefusal reason) {
            if (lastQueueRefusal == reason) return;
            lastQueueRefusal = reason;
            com.github.catvod.crawler.SpiderDebug.log("exo-next-episode",
                    "actor=queue phase=proxy_queue_read_refused reason=%s", reason.name());
        }

        private QueueLease(LocalProxyPreloadTask task, String url, String mediaId, BooleanSupplier queuedPermission) {
            this(task, url, mediaId, queuedPermission, queuedPermission);
        }

        private QueueLease(LocalProxyPreloadTask task, String url, String mediaId, BooleanSupplier queuedPermission, BooleanSupplier transitionPermission) {
            this.task = task;
            this.url = url;
            this.mediaId = mediaId;
            this.queuedPermission = queuedPermission;
            this.transitionPermission = transitionPermission;
        }

        public String playbackUrl() { return url; }

        public long contentLength() { synchronized (task) { return task.warmedContentLength; } }
        public String contentType() { synchronized (task) { return task.warmedContentType; } }

        public DataSource cachedMediaSource() throws IOException {
            check();
            synchronized (task) {
                if (task.warmedCache == null || task.warmedContentLength <= 0) throw refused(Reason.WARM_UNAVAILABLE);
                return new QueueSource(task.warmedCache);
            }
        }

        public boolean beginTransition() { return beginTransition(mediaId); }
        public boolean activate() { return activate(mediaId); }

        public Call.Factory helperCalls() {
            return request -> {
                String range = request.header("Range");
                var clean = request.newBuilder().headers(new okhttp3.Headers.Builder().build())
                        .header("Accept-Encoding", "identity");
                if (range != null) clean.header("Range", range);
                Call call = task.queueClient.newCall(clean.build());
                synchronized (task) {
                    calls.add(call);
                    if (!url.equals(request.url().toString()) || !("GET".equals(request.method())
                            || "HEAD".equals(request.method())) || !isCurrent()) call.cancel();
                }
                return call;
            };
        }

        public boolean matches(String candidate, String id) {
            return url.equals(candidate) && mediaId.equals(id) && isCurrent();
        }

        public boolean isCurrent() {
            synchronized (task) {
                boolean permitted = !closed && !task.closed && !task.adopted
                        && (active || (transitioning ? transitionPermission.getAsBoolean() : queuedPermission.getAsBoolean()));
                if (!permitted) {
                    refuse(QueueRefusal.PERMISSION_REVOKED);
                    for (Call call : calls) call.cancel();
                }
                return permitted;
            }
        }

        public boolean beginTransition(String id) {
            synchronized (task) {
                if (!mediaId.equals(id) || !isCurrent() || !transitionPermission.getAsBoolean()
                        || task.transitioningQueueLease != null && task.transitioningQueueLease != this
                        || task.activeQueueLease != null && task.activeQueueLease != this) return false;
                if (!active) { transitioning = true; task.transitioningQueueLease = this; }
                return true;
            }
        }

        public boolean activate(String id) {
            synchronized (task) {
                if (!mediaId.equals(id) || !isCurrent()
                        || task.activeQueueLease != null && task.activeQueueLease != this) return false;
                active = true;
                transitioning = false;
                task.transitioningQueueLease = null;
                task.activeQueueLease = this;
                return true;
            }
        }

        public Call.Factory sidecarCalls(Call.Factory upstream) {
            return request -> {
                synchronized (task) {
                    Call call = upstream.newCall(request);
                    calls.add(call);
                    if (!isCurrent()) call.cancel();
                    return call;
                }
            };
        }

        public DataSource.Factory dataSourceFactory(Cache cache) {
            return () -> new QueueSource(cache);
        }

        @Override public void close() {
            synchronized (task) {
                if (closed) return;
                closed = true;
                for (Call call : calls) call.cancel();
                task.queueLeases.remove(this);
                if (task.activeQueueLease == this || task.transitioningQueueLease == this) {
                    if (task.activeQueueLease == this) task.activeQueueLease = null;
                    if (task.transitioningQueueLease == this) task.transitioningQueueLease = null;
                    task.close();
                }
            }
        }

        private void check() throws IOException {
            if (!isCurrent() || Thread.currentThread().isInterrupted()) throw refused(Reason.PERMISSION_LOST);
        }

        private final class QueueSource implements DataSource {
            private final Set<Call> owned = new HashSet<>();
            private final CacheDataSource source;

            private QueueSource(Cache cache) {
                var http = new OkHttpDataSource.Factory(request -> {
                    synchronized (task) {
                        Call call = task.queueClient.newCall(request);
                        calls.add(call);
                        owned.add(call);
                        if (!url.equals(request.url().toString())) { refuse(QueueRefusal.URL_MISMATCH); call.cancel(); }
                        else if (!"GET".equals(request.method())) { refuse(QueueRefusal.NON_GET_METHOD); call.cancel(); }
                        else if (!isCurrent()) call.cancel();
                        return call;
                    }
                }).setContentTypePredicate(type -> type == null || !type.toLowerCase(Locale.ROOT).contains("mpegurl")
                        && !type.toLowerCase(Locale.ROOT).contains("dash")
                        && !type.toLowerCase(Locale.ROOT).startsWith("text/")
                        && !type.toLowerCase(Locale.ROOT).contains("json")
                        && !type.toLowerCase(Locale.ROOT).contains("xml"));
                source = new CacheDataSource.Factory().setCache(cache).setUpstreamDataSourceFactory(http)
                        .setCacheWriteDataSinkFactory(null).createDataSource();
            }

            @Override public long open(DataSpec spec) throws IOException {
                check();
                if (!url.equals(spec.uri.toString())) { refuse(QueueRefusal.URL_MISMATCH); throw refused(Reason.INVALID_TASK_URI); }
                if (spec.position < 0 || spec.httpMethod != DataSpec.HTTP_METHOD_GET) {
                    refuse(QueueRefusal.NON_GET_METHOD); throw refused(Reason.INVALID_TASK_URI);
                }
                try { return source.open(spec.buildUpon().setKey(url).setHttpRequestHeaders(Map.of()).build()); }
                catch (IOException failure) { refuse(QueueRefusal.SOURCE_OPEN_FAILED); throw failure; }
            }
            @Override public int read(byte[] buffer, int offset, int length) throws IOException {
                check();
                try { int count = source.read(buffer, offset, length); check(); return count; }
                catch (IOException failure) { refuse(QueueRefusal.SOURCE_READ_FAILED); throw failure; }
            }
            @Override public Uri getUri() { return source.getUri(); }
            @Override public Map<String, List<String>> getResponseHeaders() { return source.getResponseHeaders(); }
            @Override public void addTransferListener(TransferListener listener) { source.addTransferListener(listener); }
            @Override public void close() throws IOException {
                try { source.close(); }
                finally { synchronized (task) { calls.removeAll(owned); owned.clear(); } }
            }
        }
    }

    public synchronized String playbackUrl() { return taskUrl; }
    public synchronized long warmedBytes() { return warmed; }

    public void adopt() {
        boolean interrupted = false;
        synchronized (this) {
            if (closed || activeQueueLease != null || transitioningQueueLease != null) return;
            adopted = true;
            cancelIo();
            for (var lease : new HashSet<>(queueLeases)) lease.close();
            while (warmingThread != null && warmingThread != Thread.currentThread()) {
                try { wait(); } catch (InterruptedException stop) { interrupted = true; }
            }
        }
        if (interrupted) Thread.currentThread().interrupt();
    }

    @Override public synchronized void close() {
        if (closed || activeQueueLease != null || transitioningQueueLease != null) return;
        closed = true;
        cancelIo();
        for (var lease : new HashSet<>(queueLeases)) lease.close();
        deleteOwnedTask();
    }

    private void cancelIo() {
        if (writer != null) writer.cancel();
        for (Call call : activeCalls) call.cancel();
    }

    private synchronized void checkAllowed() throws IOException {
        if (closed || adopted) throw refused(Reason.CLOSED);
        if (!allowed.getAsBoolean() || Thread.currentThread().isInterrupted()) throw refused(Reason.PERMISSION_LOST);
    }

    private Call newOwnedCall(Request request) { return newOwnedCall(client, request); }

    private Call newOwnedMediaCall(Request request) { return newOwnedCall(mediaClient, request); }

    private synchronized Call newOwnedCall(OkHttpClient selected, Request request) {
        Call call = selected.newCall(request);
        activeCalls.add(call);
        ownCall.accept(call);
        if (closed || adopted || !allowed.getAsBoolean()) call.cancel();
        return call;
    }

    private HttpUrl endpoint(String... segments) {
        var builder = root.newBuilder();
        for (String segment : segments) builder.addPathSegment(segment);
        return builder.build();
    }

    private JsonObject control(Request request) throws IOException {
        checkAllowed();
        Call call = newOwnedCall(request);
        try (Response response = call.execute()) {
            checkAllowed();
            if (!response.isSuccessful()) throw new Refusal(Reason.CONTROL_HTTP, response.code());
            if (response.body() == null || response.body().contentLength() > CONTROL_LIMIT) throw refused(Reason.CONTROL_BODY);
            var bytes = new ByteArrayOutputStream();
            var input = response.body().byteStream();
            byte[] buffer = new byte[4096];
            while (bytes.size() <= CONTROL_LIMIT) {
                checkAllowed();
                int count = input.read(buffer, 0, Math.min(buffer.length, CONTROL_LIMIT + 1 - bytes.size()));
                if (count == -1) break;
                bytes.write(buffer, 0, count);
            }
            checkAllowed();
            if (bytes.size() > CONTROL_LIMIT) throw refused(Reason.CONTROL_BODY);
            return JsonParser.parseString(new String(bytes.toByteArray(), StandardCharsets.UTF_8)).getAsJsonObject();
        } catch (Refusal refusal) {
            throw refusal;
        } catch (IOException failed) {
            throw refused(Reason.CONTROL_IO);
        } catch (RuntimeException malformed) {
            throw refused(Reason.CONTROL_RESPONSE);
        } finally {
            synchronized (this) { activeCalls.remove(call); }
        }
    }

    private void deleteOwnedTask() {
        if (!registrationStarted || registrationInFlight || adopted || deletionQueued) return;
        deletionQueued = true;
        client.newCall(new Request.Builder().url(endpoint("task", taskId)).delete().build()).enqueue(new Callback() {
            @Override public void onFailure(Call call, IOException failure) { }
            @Override public void onResponse(Call call, Response response) { response.close(); }
        });
    }

    private static IOException refused() { return refused(Reason.REFUSED); }

    private final class BoundedSource implements DataSource {
        private final DataSource upstream;
        private long remaining;
        private BoundedSource(DataSource upstream) { this.upstream = upstream; }
        @Override public long open(DataSpec spec) throws IOException {
            checkAllowed();
            if (spec.position < 0 || spec.position >= WARM_LIMIT) throw refused();
            remaining = Math.min(spec.length < 0 ? WARM_LIMIT : spec.length, WARM_LIMIT - spec.position);
            long opened = upstream.open(spec.buildUpon().setLength(remaining).build());
            synchronized (LocalProxyPreloadTask.this) {
                for (var header : upstream.getResponseHeaders().entrySet()) {
                    if (header.getKey() == null || header.getValue().size() != 1) continue;
                    String value = header.getValue().get(0);
                    if ("Content-Type".equalsIgnoreCase(header.getKey())) warmedContentType = value;
                    if ("Content-Range".equalsIgnoreCase(header.getKey())) {
                        var match = java.util.regex.Pattern.compile("bytes [0-9]+-[0-9]+/([0-9]+)").matcher(value);
                        if (match.matches()) try { warmedContentLength = Long.parseLong(match.group(1)); } catch (NumberFormatException ignored) { }
                    }
                }
            }
            return opened;
        }
        @Override public int read(byte[] buffer, int offset, int length) throws IOException {
            checkAllowed();
            if (remaining == 0) return -1;
            int read = upstream.read(buffer, offset, (int) Math.min(remaining, length));
            checkAllowed();
            if (read > 0) remaining -= read;
            return read;
        }
        @Override public Uri getUri() { return upstream.getUri(); }
        @Override public Map<String, List<String>> getResponseHeaders() { return upstream.getResponseHeaders(); }
        @Override public void addTransferListener(TransferListener listener) { upstream.addTransferListener(listener); }
        @Override public void close() throws IOException { upstream.close(); }
    }
}
