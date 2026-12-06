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

public final class WebDavTransport {
    private static final MediaType BINARY = MediaType.get("application/octet-stream");
    private static final Pattern INVALID_PATH = Pattern.compile("%(?:2f|5c|25|[01][0-9a-f]|7f)");
    private static final String MANIFEST = "dottyback-encrypted-v1";
    static final int MAX_MANIFEST = 16 * 1024 * 1024;
    private final OkHttpClient client;
    private final HttpUrl base;
    private final String user;
    private final String authorization;
    private final AtomicReference<Call> active = new AtomicReference<>();
    private volatile boolean canceled;
    private volatile BooleanSupplier requestsAllowed = () -> true;

    void setRequestsAllowed(BooleanSupplier guard) { requestsAllowed = Objects.requireNonNull(guard); }

    void checkAllowed() throws InterruptedIOException {
        if (canceled || !requestsAllowed.getAsBoolean()) throw new InterruptedIOException("WebDAV sync canceled");
    }

    public WebDavTransport(String baseUrl, String username, String password) {
        this(new OkHttpClient.Builder().connectTimeout(12, TimeUnit.SECONDS)
                .readTimeout(25, TimeUnit.SECONDS).writeTimeout(25, TimeUnit.SECONDS).build(),
                baseUrl, username, password, false);
    }

    WebDavTransport(OkHttpClient client, String baseUrl, String username, String password) {
        this(client, baseUrl, username, password, true);
    }

    private WebDavTransport(OkHttpClient client, String baseUrl, String username, String password, boolean loopback) {
        base = endpoint(baseUrl, loopback);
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

    private static HttpUrl endpoint(String value, boolean loopback) {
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
        if (url == null || !url.isHttps() && !(loopback && (url.host().equals("localhost")
                || url.host().equals("127.0.0.1") || url.host().equals("::1")))) throw urlError();
        return url.encodedPath().endsWith("/") ? url : url.newBuilder().addPathSegment("").build();
    }

    private static boolean hasControl(String value) {
        for (int i = 0; i < value.length(); i++) if (Character.isISOControl(value.charAt(i))) return true;
        return false;
    }

    private static IllegalArgumentException urlError() {
        return new IllegalArgumentException("A valid HTTPS WebDAV collection URL is required");
    }

    byte[] namespace() throws Exception {
        return MessageDigest.getInstance("SHA-256").digest((base + "\n" + user).getBytes(StandardCharsets.UTF_8));
    }

    static final class Fetched {
        final byte[] bytes;
        final String etag;
        Fetched(byte[] bytes, String etag) { this.bytes = bytes; this.etag = etag; }
    }

    Fetched fetch(WebDavCrypto.Check check) throws IOException {
        return getManifest(MANIFEST, true, check);
    }

    private Fetched getManifest(String name, boolean allowMissing, WebDavCrypto.Check check) throws IOException {
        return exchange(request(name).get().build(), check, response -> {
            if (allowMissing && response.code() == 404) return new Fetched(null, null);
            if (response.code() != 200) throw http(response.code());
            String tag = strongEtag(response);
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            readBody(response, bytes, WebDavCrypto.maxSealed(MAX_MANIFEST), check);
            return new Fetched(bytes.toByteArray(), tag);
        });
    }

    boolean publish(byte[] cipher, String previous, WebDavCrypto.Check check) throws IOException {
        if (cipher.length > WebDavCrypto.maxSealed(MAX_MANIFEST)) throw new IOException("Sync index exceeds size limit");
        RequestBody payload = RequestBody.create(cipher, BINARY);
        if (previous != null) {
            if (!isStrong(previous)) throw new IOException("WebDAV requires a strong ETag");
            return exchange(request(MANIFEST).header("If-Match", previous).put(payload).build(), check, response -> {
                int code = response.code();
                if (code == 412) return false;
                if (code != 200 && code != 204) throw http(code);
                return true;
            });
        }
        String temporary = UUID.randomUUID().toString();
        boolean created = exchange(request(temporary).header("If-None-Match", "*").put(payload).build(), check, response -> {
            if (response.code() == 412) return false;
            if (response.code() != 201) throw http(response.code());
            return true;
        });
        if (!created) return false;
        Fetched verified = getManifest(temporary, false, check);
        if (!Arrays.equals(verified.bytes, cipher)) throw new IOException("Temporary sync index did not verify");
        Request move = request(temporary).method("MOVE", null).header("Destination", resource(MANIFEST).toString())
                .header("Overwrite", "F").header("If-Match", verified.etag).build();
        return exchange(move, check, response -> {
            if (response.code() == 412) return false;
            if (response.code() != 201) throw http(response.code());
            return true;
        });
    }

    void putObject(String id, File ciphertext, WebDavCrypto.Check check) throws IOException {
        checkId(id);
        final long size = ciphertext.length();
        RequestBody body = new RequestBody() {
            @Override public MediaType contentType() { return BINARY; }
            @Override public long contentLength() { return size; }
            @Override public boolean isOneShot() { return true; }
            @Override public void writeTo(BufferedSink sink) throws IOException {
                try (InputStream in = new FileInputStream(ciphertext)) {
                    copy(in, sink.outputStream(), size, check);
                }
            }
        };
        exchange(request(id).header("If-None-Match", "*").put(body).build(), check, response -> {
            if (response.code() != 201) throw http(response.code());
            return null;
        });
    }

    void getObject(String id, File ciphertext, long limit, WebDavCrypto.Check check) throws IOException {
        checkId(id);
        exchange(request(id).get().build(), check, response -> {
            if (response.code() != 200) throw http(response.code());
            try (OutputStream out = new FileOutputStream(ciphertext)) { readBody(response, out, limit, check); }
            return null;
        });
    }

    private static void readBody(Response response, OutputStream out, long limit, WebDavCrypto.Check check) throws IOException {
        ResponseBody body = response.body();
        String encoding = response.header("Content-Encoding");
        if (body == null || body.contentLength() > limit || encoding != null && !encoding.equalsIgnoreCase("identity"))
            throw new IOException("Invalid WebDAV response size or encoding");
        try (InputStream in = body.byteStream()) { copy(in, out, limit, check); }
    }

    private static void copy(InputStream in, OutputStream out, long limit, WebDavCrypto.Check check) throws IOException {
        byte[] buffer = new byte[64 * 1024];
        long size = 0;
        for (;;) {
            check.run();
            int n = in.read(buffer);
            if (n < 0) return;
            if (n == 0 || (size += n) > limit) throw new IOException("WebDAV transfer exceeds size limit");
            out.write(buffer, 0, n);
        }
    }

    private interface ResponseReader<T> { T read(Response response) throws IOException; }

    private <T> T exchange(Request request, WebDavCrypto.Check check, ResponseReader<T> reader) throws IOException {
        check.run();
        checkAllowed();
        Call call = client.newCall(request);
        if (!active.compareAndSet(null, call)) throw new IOException("Concurrent WebDAV transport use");
        try {
            checkAllowed();
            try (Response response = call.execute()) {
                check.run();
                T value = reader.read(response);
                check.run();
                return value;
            }
        } finally { active.compareAndSet(call, null); }
    }

    void cancel() {
        canceled = true;
        Call call = active.get();
        if (call != null) call.cancel();
    }

    private Request.Builder request(String name) {
        Request.Builder builder = new Request.Builder().url(resource(name)).header("Accept-Encoding", "identity")
                .header("Cache-Control", "no-cache, no-store");
        return authorization == null ? builder : builder.header("Authorization", authorization);
    }

    private HttpUrl resource(String name) { return base.newBuilder().addPathSegment(name).build(); }

    private static void checkId(String value) throws IOException {
        if (!WebDavProtocolState.isId(value)) throw new IOException("Invalid sync object identifier");
    }

    private static String strongEtag(Response response) throws IOException {
        List<String> values = response.headers("ETag");
        if (values.size() != 1 || !isStrong(values.get(0))) throw new IOException("WebDAV requires a strong ETag");
        return values.get(0);
    }

    private static boolean isStrong(String tag) {
        if (tag == null || tag.length() < 2 || tag.length() > 1024 || tag.charAt(0) != '"'
                || tag.charAt(tag.length() - 1) != '"') return false;
        for (int i = 1; i < tag.length() - 1; i++) {
            char c = tag.charAt(i);
            if (c != '!' && (c < '#' || c > '~')) return false;
        }
        return true;
    }

    private static IOException http(int code) { return new IOException("Unsupported or failed WebDAV response (HTTP " + code + ")"); }
}
