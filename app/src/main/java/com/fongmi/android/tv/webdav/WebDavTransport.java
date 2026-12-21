package com.fongmi.android.tv.webdav;

import okhttp3.*;
import okio.BufferedSink;
import java.io.*;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.regex.Pattern;

import static com.fongmi.android.tv.webdav.WebDavDiagnostic.*;

public final class WebDavTransport {
    private static final MediaType BINARY = MediaType.get("application/octet-stream");
    private static final Pattern INVALID_PATH = Pattern.compile("%(?:2f|5c|25|[01][0-9a-f]|7f)");
    private static final String ENCRYPTED_MANIFEST = "dottyback-encrypted-v3";
    private static final String PLAIN_MANIFEST = "dottyback-plain-v3";
    private static final Pattern NUTSTORE_MISSING_PARENT = Pattern.compile(
            "<([\\w.-]+:)?exception>\\s*AncestorsNotFound\\s*</([\\w.-]+:)?exception>");
    private static final Pattern NUTSTORE_BARE_ETAG = Pattern.compile("[A-Za-z0-9._+:=-]{1,1024}");
    private final boolean encrypted;
    private int uploadedFiles, downloadedFiles;

    void resetTransferCounts() { uploadedFiles = 0; downloadedFiles = 0; }
    int uploadedFiles() { return uploadedFiles; }
    int downloadedFiles() { return downloadedFiles; }
    static final int MAX_MANIFEST = 16 * 1024 * 1024;
    static final long MAX_PACKAGE_BYTES = WebDavCrypto.maxSealed(WebDavBundleCodec.MAX_PACKAGE_BYTES);
    private final OkHttpClient client;
    private final HttpUrl base;
    private final boolean nutstore;
    private boolean needsCollection;
    private final String user;
    private final String authorization;
    private final AtomicReference<Call> active = new AtomicReference<>();
    private volatile boolean canceled;
    private volatile BooleanSupplier requestsAllowed = () -> true;

    void setRequestsAllowed(BooleanSupplier guard) { requestsAllowed = Objects.requireNonNull(guard); }

    void checkAllowed() throws InterruptedIOException {
        if (canceled || !requestsAllowed.getAsBoolean()) throw new InterruptedIOException("WebDAV sync canceled");
    }

    public WebDavTransport(String baseUrl, String username, String password) { this(baseUrl, username, password, true); }

    public WebDavTransport(String baseUrl, String username, String password, boolean encrypted) {
        this(new OkHttpClient.Builder().connectTimeout(12, TimeUnit.SECONDS)
                .readTimeout(25, TimeUnit.SECONDS).writeTimeout(25, TimeUnit.SECONDS).build(),
                baseUrl, username, password, encrypted);
    }

    boolean encrypted() { return encrypted; }

    WebDavTransport(OkHttpClient client, String baseUrl, String username, String password) { this(client, baseUrl, username, password, true); }

    WebDavTransport(OkHttpClient client, String baseUrl, String username, String password, boolean encrypted) {
        this.encrypted = encrypted;
        HttpUrl endpoint = endpoint(baseUrl);
        nutstore = endpoint.isHttps() && endpoint.host().equals("dav.jianguoyun.com")
                && endpoint.port() == 443 && endpoint.encodedPath().startsWith("/dav/");
        // Nutstore supports folders, not loose files, at its WebDAV root.
        needsCollection = nutstore && endpoint.encodedPath().equals("/dav/");
        base = needsCollection ? endpoint.newBuilder().addPathSegment("WebHTV").addPathSegment("").build() : endpoint;
        if (username == null || password == null || username.length() > 1024 || password.length() > 8192
                || username.indexOf(':') >= 0 || hasControl(username) || hasControl(password)
                || username.isEmpty() && !password.isEmpty()) throw new IllegalArgumentException("Invalid WebDAV credentials");
        user = username;
        authorization = username.isEmpty() ? null : Credentials.basic(username, password, StandardCharsets.UTF_8);
        int timeout = client.callTimeoutMillis();
        this.client = client.newBuilder().followRedirects(false).followSslRedirects(false)
                .authenticator(Authenticator.NONE).proxyAuthenticator(Authenticator.NONE)
                .retryOnConnectionFailure(false).cache(null).cookieJar(CookieJar.NO_COOKIES)
                .callTimeout(timeout == 0 ? 300_000 : Math.min(timeout, 300_000), TimeUnit.MILLISECONDS).build();
    }

    private static HttpUrl endpoint(String value) {
        if (value == null || value.length() > 8192 || hasControl(value) || value.indexOf(0x5c) >= 0) throw urlError();
        String input = value.trim();
        URI raw;
        try { raw = URI.create(input); } catch (IllegalArgumentException e) { throw urlError(); }
        if (raw.getRawAuthority() == null || raw.getRawAuthority().contains("@") || raw.getRawQuery() != null
                || raw.getRawFragment() != null || raw.getRawPath() == null) throw urlError();
        String path = raw.getRawPath().toLowerCase(Locale.ROOT);
        if (INVALID_PATH.matcher(path).find()) throw urlError();
        for (String segment : path.split("/", -1)) {
            String name = segment.replace("%2e", ".").replace("%3b", ";").split(";", -1)[0];
            if (name.equals(".") || name.equals("..")) throw urlError();
        }
        HttpUrl url = HttpUrl.parse(input);
        if (url == null) throw urlError();
        return url.encodedPath().endsWith("/") ? url : url.newBuilder().addPathSegment("").build();
    }

    private static boolean hasControl(String value) {
        for (int i = 0; i < value.length(); i++) if (Character.isISOControl(value.charAt(i))) return true;
        return false;
    }

    private static IllegalArgumentException urlError() {
        return new IllegalArgumentException("A valid HTTP or HTTPS WebDAV collection URL is required");
    }

    byte[] namespace() throws Exception {
        return MessageDigest.getInstance("SHA-256").digest((base + "\n" + user + "\n" + (encrypted ? "encrypted-v3" : "plain-v3")).getBytes(StandardCharsets.UTF_8));
    }

    private String manifest() { return encrypted ? ENCRYPTED_MANIFEST : PLAIN_MANIFEST; }

    static final class Fetched {
        final byte[] bytes;
        final String etag;
        Fetched(byte[] bytes, String etag) { this.bytes = bytes; this.etag = etag; }
    }

    record NamedFile(String name, long maxBytes, MediaType type, boolean pc) {
        String temporaryName() {
            String uuid = UUID.randomUUID().toString();
            return pc ? "webhtv-pc-sync-upload-" + uuid.replace("-", "").substring(0, 24) + ".tmp" : uuid;
        }

        boolean conflict(int code) { return code == 412 || pc && code == 409; }
    }

    private NamedFile manifestFile() {
        return new NamedFile(manifest(), WebDavCrypto.maxSealed(MAX_MANIFEST), BINARY, false);
    }

    Fetched fetch(WebDavCrypto.Check check) throws IOException {
        return fetchNamed(manifestFile(), check);
    }

    Fetched fetchNamed(NamedFile file, WebDavCrypto.Check check) throws IOException {
        Fetched fetched = getNamed(resource(file.name), file.maxBytes, true, Stage.READ_INDEX, check);
        if (fetched.bytes != null) needsCollection = false;
        return fetched;
    }

    private Fetched getNamed(HttpUrl url, long limit, boolean allowMissing, Stage stage, WebDavCrypto.Check check) throws IOException {
        return exchange(stage, request(url).get().build(), check, response -> {
            if (allowMissing && response.code() == 404) return new Fetched(null, null);
            if (allowMissing && missingParent(response)) {
                needsCollection = true;
                return new Fetched(null, null);
            }
            if (response.code() != 200) throw http(stage, response.code());
            String tag = strongEtag(response, stage);
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            readBody(response, bytes, limit, stage, Etag.STRONG, check);
            downloadedFiles++;
            return new Fetched(bytes.toByteArray(), tag);
        });
    }

    private boolean missingParent(Response response) throws IOException {
        if (!nutstore || response.code() != 409) return false;
        try (ResponseBody error = response.peekBody(8192)) {
            return NUTSTORE_MISSING_PARENT.matcher(error.string()).find();
        }
    }

    private void ensureCollection(Stage stage, WebDavCrypto.Check check) throws IOException {
        if (!needsCollection) return;
        Deque<HttpUrl> pending = new ArrayDeque<>();
        HttpUrl folder = base;
        // Walk up only for missing parents, never create /dav/ or retry a failed child twice.
        while (!makeCollection(folder, stage, check)) {
            if (folder.pathSize() <= 3 || pending.size() >= 32) throw http(stage, 409);
            pending.push(folder);
            folder = folder.resolve("../");
        }
        while (!pending.isEmpty()) {
            if (!makeCollection(pending.pop(), stage, check)) throw http(stage, 409);
        }
        needsCollection = false;
    }

    private boolean makeCollection(HttpUrl folder, Stage stage, WebDavCrypto.Check check) throws IOException {
        return exchange(stage, request(folder).method("MKCOL", null).build(), check, response -> {
            if (response.code() == 201 || response.code() == 405) return true;
            if (missingParent(response)) return false;
            throw http(stage, response.code());
        });
    }

    boolean publish(byte[] cipher, String previous, WebDavCrypto.Check check) throws IOException {
        return publishNamed(manifestFile(), cipher, previous, check);
    }

    boolean publishNamed(NamedFile file, byte[] bytes, String previous, WebDavCrypto.Check check) throws IOException {
        if (bytes.length > file.maxBytes) throw failure(Stage.PUBLISH_INDEX, Reason.FORMAT, 0, Etag.NOT_CHECKED);
        HttpUrl target = resource(file.name);
        if (previous != null) {
            if (!isStrong(previous)) throw failure(Stage.PUBLISH_INDEX, Reason.ETAG, 0, etag(previous));
            RequestBody payload = namedPayload(file, bytes, Stage.PUBLISH_INDEX, check);
            return exchange(Stage.PUBLISH_INDEX, request(target).header("If-Match", previous).put(payload).build(), check, response -> {
                int code = response.code();
                if (file.conflict(code)) return false;
                if (!writeSucceeded(code)) throw http(Stage.PUBLISH_INDEX, code);
                uploadedFiles++;
                return true;
            });
        }
        ensureCollection(Stage.WRITE_TEMP_INDEX, check);
        HttpUrl temporary = resource(file.temporaryName());
        RequestBody payload = namedPayload(file, bytes, Stage.WRITE_TEMP_INDEX, check);
        boolean created = exchange(Stage.WRITE_TEMP_INDEX, request(temporary).header("If-None-Match", "*").put(payload).build(), check, response -> {
            int code = response.code();
            if (file.conflict(code)) return false;
            if (file.pc ? !writeSucceeded(code) : code != 201) throw http(Stage.WRITE_TEMP_INDEX, code);
            uploadedFiles++;
            return true;
        });
        if (!created) return false;
        Fetched verified = getNamed(temporary, file.maxBytes, false, Stage.VERIFY_TEMP_INDEX, check);
        if (!Arrays.equals(verified.bytes, bytes)) throw failure(Stage.VERIFY_TEMP_INDEX, Reason.VERIFY_MISMATCH, 200, Etag.STRONG);
        Request move = request(temporary).method("MOVE", null).header("Destination", target.toString())
                .header("Overwrite", "F").header("If-Match", verified.etag).build();
        boolean moved = false;
        try {
            moved = exchange(Stage.PUBLISH_INDEX, move, check, response -> {
                int code = response.code();
                if (file.conflict(code) || nutstore && code == 409) return false;
                if (file.pc ? !writeSucceeded(code) : code != 201) throw http(Stage.PUBLISH_INDEX, code);
                return true;
            });
            return moved;
        } finally {
            if (file.pc && !moved) {
                // Proven-owned temporary resource only; never mask the MOVE result.
                try {
                    exchange(Stage.PUBLISH_INDEX, request(temporary).header("If-Match", verified.etag).delete().build(),
                            check, response -> null);
                } catch (IOException ignored) { }
            }
        }
    }

    private static RequestBody namedPayload(NamedFile file, byte[] bytes, Stage stage, WebDavCrypto.Check check) {
        if (!file.pc) return RequestBody.create(bytes, file.type);
        return new RequestBody() {
            @Override public MediaType contentType() { return file.type; }
            @Override public long contentLength() { return bytes.length; }
            @Override public boolean isOneShot() { return true; }
            @Override public void writeTo(BufferedSink sink) throws IOException {
                for (int offset = 0; offset < bytes.length;) {
                    checked(stage, 0, Etag.NOT_CHECKED, check);
                    int size = Math.min(64 * 1024, bytes.length - offset);
                    sink.write(bytes, offset, size);
                    offset += size;
                }
                checked(stage, 0, Etag.NOT_CHECKED, check);
            }
        };
    }

    private static boolean writeSucceeded(int code) { return code == 200 || code == 201 || code == 204; }

    void putObject(String id, File ciphertext, WebDavCrypto.Check check) throws IOException {
        checkId(id, Stage.UPLOAD_DATA);
        ensureCollection(Stage.UPLOAD_DATA, check);
        final long size = ciphertext.length();
        RequestBody body = new RequestBody() {
            @Override public MediaType contentType() { return BINARY; }
            @Override public long contentLength() { return size; }
            @Override public boolean isOneShot() { return true; }
            @Override public void writeTo(BufferedSink sink) throws IOException {
                try (InputStream in = new FileInputStream(ciphertext)) {
                    copy(in, sink.outputStream(), size, Stage.UPLOAD_DATA, 0, Etag.NOT_CHECKED, check);
                }
            }
        };
        exchange(Stage.UPLOAD_DATA, request(id).header("If-None-Match", "*").put(body).build(), check, response -> {
            if (response.code() != 201) throw http(Stage.UPLOAD_DATA, response.code());
            uploadedFiles++;
            return null;
        });
    }

    void getObject(String id, File ciphertext, long limit, WebDavCrypto.Check check) throws IOException {
        checkId(id, Stage.DOWNLOAD_DATA);
        exchange(Stage.DOWNLOAD_DATA, request(id).get().build(), check, response -> {
            if (response.code() != 200) throw http(Stage.DOWNLOAD_DATA, response.code());
            try (OutputStream out = new FileOutputStream(ciphertext)) { readBody(response, out, limit, Stage.DOWNLOAD_DATA, Etag.NOT_CHECKED, check); }
            downloadedFiles++;
            return null;
        });
    }

    void putPackage(String id, File ciphertext, WebDavCrypto.Check check) throws IOException { putObject(id, ciphertext, check); }

    void getPackage(String id, File ciphertext, WebDavCrypto.Check check) throws IOException { getObject(id, ciphertext, MAX_PACKAGE_BYTES, check); }

    void deletePackage(String id, WebDavCrypto.Check check) throws IOException {
        checkId(id, Stage.UPLOAD_DATA);
        exchange(Stage.UPLOAD_DATA, request(id).delete().build(), check, response -> {
            if (response.code() != 204 && response.code() != 200 && response.code() != 404) throw http(Stage.UPLOAD_DATA, response.code());
            return null;
        });
    }

    private void readBody(Response response, OutputStream out, long limit, Stage stage, Etag etag, WebDavCrypto.Check check) throws IOException {
        ResponseBody body = response.body();
        String encoding = response.header("Content-Encoding");
        if (body == null || body.contentLength() > limit || encoding != null && !encoding.equalsIgnoreCase("identity"))
            throw failure(stage, Reason.FORMAT, response.code(), etag);
        try (InputStream in = body.byteStream()) {
            copy(in, out, limit, stage, response.code(), etag, check);
        } catch (Failure e) {
            throw e;
        } catch (IOException e) {
            Reason reason = cancellationRequested() ? Reason.CANCELLED : Reason.NETWORK;
            if (reason == Reason.NETWORK) logNetwork(stage, e);
            throw failure(stage, reason, response.code(), etag);
        }
    }

    private static void copy(InputStream in, OutputStream out, long limit, Stage stage, int status, Etag etag, WebDavCrypto.Check check) throws IOException {
        byte[] buffer = new byte[64 * 1024];
        long size = 0;
        for (;;) {
            checked(stage, status, etag, check);
            int n = in.read(buffer);
            if (n < 0) return;
            if (n == 0 || (size += n) > limit) throw failure(stage, Reason.FORMAT, status, etag);
            out.write(buffer, 0, n);
        }
    }

    private interface ResponseReader<T> { T read(Response response) throws IOException; }

    private <T> T exchange(Stage stage, Request request, WebDavCrypto.Check check, ResponseReader<T> reader) throws IOException {
        int maxAttempts = stage == Stage.READ_INDEX && "GET".equals(request.method()) ? 2 : 1;
        for (int attempt = 0; ; attempt++) {
        Call call = null;
        int status = 0;
        try {
            checked(stage, status, Etag.NOT_CHECKED, check);
            checkAllowed();
            call = client.newCall(request);
            if (!active.compareAndSet(null, call)) throw failure(stage, Reason.UNKNOWN, 0, Etag.NOT_CHECKED);
            checkAllowed();
            try (Response response = call.execute()) {
                status = response.code();
                checked(stage, status, Etag.NOT_CHECKED, check);
                T value = reader.read(response);
                checked(stage, status, Etag.NOT_CHECKED, check);
                return value;
            }
        } catch (Failure e) {
            throw e;
        } catch (IOException e) {
            Reason reason = cancellationRequested() ? Reason.CANCELLED : WebDavDiagnostic.networkReason(e);
            if (attempt + 1 < maxAttempts && reason == Reason.NETWORK && status == 0 && !cancellationRequested()) {
                logNetwork(stage, e);
                continue;
            }
            if (reason == Reason.NETWORK) logNetwork(stage, e);
            throw failure(stage, reason, status, Etag.NOT_CHECKED);
        } finally {
            if (call != null) active.compareAndSet(call, null);
        }
        }
    }

    private boolean cancellationRequested() { return canceled || !requestsAllowed.getAsBoolean(); }

    private static void checked(Stage stage, int status, Etag etag, WebDavCrypto.Check check) throws IOException {
        try { check.run(); }
        catch (Failure e) { throw e; }
        catch (IOException e) { throw failure(stage, Reason.CANCELLED, status, etag); }
    }

    void cancel() {
        canceled = true;
        Call call = active.get();
        if (call != null) call.cancel();
    }

    private Request.Builder request(String name) {
        return request(resource(name));
    }

    private Request.Builder request(HttpUrl url) {
        Request.Builder builder = new Request.Builder().url(url).header("Accept-Encoding", "identity")
                .header("Cache-Control", "no-cache, no-store");
        return authorization == null ? builder : builder.header("Authorization", authorization);
    }

    private HttpUrl resource(String name) {
        return base.newBuilder().addPathSegment(name).build();
    }

    private static void checkId(String value, Stage stage) throws IOException {
        if (!WebDavProtocolState.isId(value)) throw failure(stage, Reason.FORMAT, 0, Etag.NOT_CHECKED);
    }

    private String strongEtag(Response response, Stage stage) throws IOException {
        List<String> values = response.headers("ETag");
        Etag category = values.isEmpty() ? Etag.MISSING : values.size() != 1 ? Etag.INVALID : etag(values.get(0));
        if (category != Etag.STRONG) throw failure(stage, Reason.ETAG, response.code(), category);
        return values.get(0);
    }

    private Etag etag(String tag) {
        if (tag == null) return Etag.MISSING;
        if (isStrong(tag)) return Etag.STRONG;
        if (tag.startsWith("W/") && isStrong(tag.substring(2))) return Etag.WEAK;
        return Etag.INVALID;
    }

    private boolean isStrong(String tag) {
        if (nutstore && tag != null && NUTSTORE_BARE_ETAG.matcher(tag).matches()) return true;
        if (tag == null || tag.length() < 2 || tag.length() > 1024 || tag.charAt(0) != '"'
                || tag.charAt(tag.length() - 1) != '"') return false;
        for (int i = 1; i < tag.length() - 1; i++) {
            char c = tag.charAt(i);
            if (c != '!' && (c < '#' || c > '~')) return false;
        }
        return true;
    }

    private static Failure http(Stage stage, int code) { return failure(stage, Reason.HTTP, code, Etag.NOT_CHECKED); }

    private static Failure failure(Stage stage, Reason reason, int status, Etag etag) {
        return new Failure(new WebDavDiagnostic(stage, reason, status, etag));
    }
    private static void logNetwork(Stage stage, IOException e) {
        try { android.util.Log.w("WebDAV", "stage=" + stage + " reason=NETWORK io=" + e.getClass().getSimpleName()); } catch (Throwable ignored) { }
    }
}
