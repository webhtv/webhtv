package com.github.catvod.net;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.github.catvod.net.interceptor.AuthInterceptor;
import com.github.catvod.net.interceptor.RequestInterceptor;
import com.github.catvod.utils.Auth;

import org.junit.Test;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.Proxy;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.regex.Pattern;

import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

public class LiveAuthTest {

    private static final String USER = "fixture-user";
    private static final String PASSWORD = "fixture-pass";
    private static final String BASIC = Auth.basic(USER + ":" + PASSWORD);
    private static final String CHALLENGE = "Digest realm=\"hls\", nonce=\"fixture-nonce\", qop=\"auth\"";
    private static final String ENTRY = "/entry.m3u8?format=hls";
    private static final String MASTER = "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=8000\nmedia.m3u8\n";
    private static final String MEDIA = "#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:4\n"
            + "#EXT-X-KEY:METHOD=AES-128,URI=\"key\"\n#EXTINF:4,\nsegment.ts\n#EXT-X-ENDLIST\n";
    private static final Pattern DIGEST_FIELD = Pattern.compile("(\\w+)=(?:\"([^\"]*)\"|([^,\\s]*))");

    @Test
    public void hlsMasterMediaSegmentAndKeyUseCapturedBasicOrQueryOverHttp() throws Exception {
        for (boolean query : new boolean[]{false, true}) {
            try (Server server = new Server(exchange -> {
                boolean allowed = query ? "fixture".equals(exchange.url().queryParameter("auth"))
                        : BASIC.equals(exchange.header("Authorization"));
                if (!allowed) return Reply.challenge("Basic realm=\"hls\"");
                if ("/channels.m3u".equals(exchange.url().encodedPath())) return Reply.ok("#EXTM3U\n");
                return hls(exchange);
            })) {
                OkHttpClient client = client().build();
                HttpUrl source = query ? server.url("/channels.m3u?auth=fixture") : server.url("/channels.m3u");
                var headers = query ? Map.<String, String>of() : Map.of("aUtHoRiZaTiOn", BASIC);
                Request.Builder list = new Request.Builder().url(source);
                headers.forEach(list::header);
                Auth.Context auth;
                try (Response response = client.newCall(list.build()).execute()) {
                    assertEquals(200, response.code());
                    auth = Auth.Context.capture(source, headers, response);
                    assertFalse(auth == Auth.Context.NONE);
                }
                playHls(server.url("/master.m3u8"), client, auth);
                assertEquals(5, server.exchanges.size());
            }
        }
    }

    @Test
    public void digestIsCalculatedForEveryChallengedTargetIncludingARedirect() throws Exception {
        try (Server server = new Server(exchange -> {
            if (!validDigest(exchange)) return Reply.challenge(CHALLENGE);
            if (ENTRY.equals(exchange.target())) return Reply.redirect("/master.m3u8");
            return hls(exchange);
        })) {
            HttpUrl url = server.url(ENTRY);
            HttpUrl configured = url.newBuilder().username(USER).password(PASSWORD).build();
            Auth.Context auth = Auth.Context.forPlayback(configured, null, null);
            playHls(url, client().build(), auth);
            List<String> digests = new ArrayList<>();
            for (Exchange exchange : server.exchanges) {
                if (isDigest(exchange.header("Authorization"))) {
                    assertTrue(validDigest(exchange));
                    digests.add(exchange.target());
                }
            }
            assertEquals(List.of(ENTRY, "/master.m3u8", "/media.m3u8", "/segment.ts", "/key"), digests);
            assertEquals(10, server.exchanges.size());
        }
    }

    @Test
    public void crossPortRedirectDoesNotForwardAuthOrLoseRange() throws Exception {
        try (Server destination = new Server(exchange -> Reply.ok("key"));
             Server source = new Server(exchange -> Reply.redirect(destination.url("/key").toString()))) {
            HttpUrl url = source.url("/segment.ts");
            for (boolean query : new boolean[]{false, true}) {
                Auth.Context auth = query
                        ? Auth.Context.forPlayback(source.url("/master.m3u8?auth=fixture"), null, null)
                        : Auth.Context.forPlayback(url, BASIC, null);
                Request request = new Request.Builder().url(url).header("Range", "bytes=0-7").build();
                try (Response response = OkHttp.withAuth(client().build(), auth).newCall(request).execute()) {
                    assertEquals(200, response.code());
                }
                Exchange origin = source.exchanges.get(source.exchanges.size() - 1);
                if (query) assertEquals("fixture", origin.url().queryParameter("auth"));
                else assertEquals(BASIC, origin.header("Authorization"));
                Exchange reached = destination.exchanges.get(destination.exchanges.size() - 1);
                assertNull(reached.header("Authorization"));
                assertNull(reached.header("Proxy-Authorization"));
                assertNull(reached.url().queryParameter("auth"));
                assertEquals("bytes=0-7", reached.header("Range"));
            }
        }
    }

    @Test
    public void overridesAndSchemeAndSourceIsolationAreAppliedPerRequest() throws Exception {
        HttpUrl url = HttpUrl.get("HTTP://TEST.INVALID:80/master.m3u8");
        Auth.Context auth = Auth.Context.forPlayback(HttpUrl.get("http://test.invalid/master.m3u8?auth=fixture"), null, null);
        OkHttpClient client = client().addInterceptor(chain -> new Response.Builder()
                .request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(chain.request().header("Authorization") == null ? 401 : 200)
                .header("WWW-Authenticate", "Basic realm=\"hls\"").message("Fixture").body(ResponseBody.EMPTY).build()).build();
        assertEquals("fixture", sent(client, new Request.Builder().url(url), auth).url().queryParameter("auth"));
        assertEquals("explicit", sent(client, new Request.Builder().url(url + "?auth=explicit"), auth).url().queryParameter("auth"));
        Request explicit = sent(client, new Request.Builder().url(url).header("Authorization", "Bearer explicit"), auth);
        assertEquals("Bearer explicit", explicit.header("Authorization"));
        assertNull(explicit.url().queryParameter("auth"));
        Request userInfo = sent(client, new Request.Builder().url(url.newBuilder().username("other").password("fixture-value").build()), auth);
        assertEquals(Auth.basic("other:fixture-value"), userInfo.header("Authorization"));
        assertNull(userInfo.url().queryParameter("auth"));
        HttpUrl configured = url.newBuilder().username("other").password("fixture-value").addQueryParameter("auth", "explicit").build();
        Auth.Context withHeader = Auth.Context.forPlayback(configured, "Bearer explicit", auth);
        assertEquals("Bearer explicit", sent(client, new Request.Builder().url(configured), withHeader).header("Authorization"));
        assertEquals("explicit", sent(client, new Request.Builder().url(url.resolve("key?auth=explicit")), withHeader).url().queryParameter("auth"));
        assertNull(sent(client, new Request.Builder().url(url.resolve("key?auth=explicit")), withHeader).header("Authorization"));
        assertNull(sent(client, new Request.Builder().url("https://test.invalid:80/key"), auth).url().queryParameter("auth"));
        sent(client, new Request.Builder().url(url.newBuilder().username("legacy").password("fixture-value").build()), null);
        assertEquals(Auth.basic("legacy:fixture-value"), sent(client, new Request.Builder().url(url), null).header("Authorization"));
        assertNull(sent(client, new Request.Builder().url(url), Auth.Context.NONE).header("Authorization"));
        assertNull(sent(client, new Request.Builder().url(url), Auth.Context.NONE).url().queryParameter("auth"));
    }

    @Test
    public void captureRequiresSuccessAndConfiguredSameOriginCredential() {
        HttpUrl source = HttpUrl.get("http://test.invalid/channels.m3u?auth=fixture");
        assertEquals(Auth.Context.NONE, capture(source, source, 401));
        assertEquals(Auth.Context.NONE, capture(source, HttpUrl.get("http://test.invalid:81/channels.m3u?auth=fixture"), 200));
        assertEquals(Auth.Context.NONE, capture(source, HttpUrl.get("http://test.invalid/channels.m3u?auth=other"), 200));
        assertFalse(Auth.Context.NONE == capture(source, source, 200));
    }

    private static Auth.Context capture(HttpUrl source, HttpUrl resolved, int code) {
        try (Response response = new Response.Builder().request(new Request.Builder().url(resolved).build())
                .protocol(Protocol.HTTP_1_1).code(code).message("").body(ResponseBody.EMPTY).build()) {
            return Auth.Context.capture(source, Map.of(), response);
        }
    }

    private static Request sent(OkHttpClient client, Request.Builder request, Auth.Context auth) throws IOException {
        try (Response response = OkHttp.withAuth(client, auth).newCall(request.build()).execute()) {
            return response.request();
        }
    }

    private static void playHls(HttpUrl entry, OkHttpClient client, Auth.Context auth) throws IOException {
        var calls = OkHttp.withAuth(client, auth);
        HttpUrl media;
        try (Response response = calls.newCall(new Request.Builder().url(entry).build()).execute()) {
            assertEquals(200, response.code());
            String master = response.body().string();
            assertEquals(MASTER, master);
            media = response.request().url().resolve(master.lines().filter(line -> !line.startsWith("#")).findFirst().orElseThrow());
        }
        assertNotNull(media);
        HttpUrl base;
        try (Response response = calls.newCall(new Request.Builder().url(media).build()).execute()) {
            assertEquals(200, response.code());
            assertEquals(MEDIA, response.body().string());
            base = response.request().url();
        }
        for (String name : List.of("segment.ts", "key")) {
            try (Response response = calls.newCall(new Request.Builder().url(base.resolve(name)).build()).execute()) {
                assertEquals(200, response.code());
                assertEquals(name, response.body().string());
            }
        }
    }

    private static Reply hls(Exchange exchange) {
        return switch (exchange.url().encodedPath()) {
            case "/master.m3u8" -> Reply.ok(MASTER);
            case "/media.m3u8" -> Reply.ok(MEDIA);
            case "/segment.ts" -> Reply.ok("segment.ts");
            case "/key" -> Reply.ok("key");
            default -> new Reply(404, Map.of(), "");
        };
    }

    private static boolean isDigest(String header) {
        return header != null && header.startsWith("Digest ");
    }

    private static boolean validDigest(Exchange exchange) {
        String authorization = exchange.header("Authorization");
        if (!isDigest(authorization)) return false;
        var matcher = DIGEST_FIELD.matcher(authorization);
        Map<String, String> fields = new HashMap<>();
        while (matcher.find()) fields.put(matcher.group(1), matcher.group(2) == null ? matcher.group(3) : matcher.group(2));
        String a1 = md5(USER + ":hls:" + PASSWORD);
        String a2 = md5(exchange.method() + ":" + exchange.target());
        String expected = md5(a1 + ":fixture-nonce:" + fields.get("nc") + ":" + fields.get("cnonce") + ":auth:" + a2);
        return USER.equals(fields.get("username")) && exchange.target().equals(fields.get("uri"))
                && "fixture-nonce".equals(fields.get("nonce")) && expected.equals(fields.get("response"));
    }

    private static String md5(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("MD5").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }

    private static OkHttpClient.Builder client() {
        return OkHttp.withoutRedirects(new OkHttpClient.Builder().proxy(Proxy.NO_PROXY))
                .callTimeout(4, TimeUnit.SECONDS).retryOnConnectionFailure(false)
                .addInterceptor(new RequestInterceptor())
                .addInterceptor(new AuthInterceptor())
                .addInterceptor(new ProxyRedirectInterceptor(new OkProxySelector()));
    }

    private record Exchange(String method, String target, Map<String, String> headers) {
        String header(String name) { return headers.get(name.toLowerCase(Locale.ROOT)); }
        HttpUrl url() { return HttpUrl.get("http://127.0.0.1" + target); }
    }

    private record Reply(int code, Map<String, String> headers, String body) {
        static Reply ok(String body) { return new Reply(200, Map.of(), body); }
        static Reply challenge(String value) { return new Reply(401, Map.of("WWW-Authenticate", value), ""); }
        static Reply redirect(String location) { return new Reply(302, Map.of("Location", location), ""); }
    }

    private static final class Server implements AutoCloseable {
        private final ServerSocket listener = new ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"));
        private final ExecutorService executor = Executors.newSingleThreadExecutor();
        private final Future<?> serving;
        final List<Exchange> exchanges = new CopyOnWriteArrayList<>();

        Server(Function<Exchange, Reply> handler) throws IOException {
            serving = executor.submit(() -> {
                while (!listener.isClosed()) {
                    try (Socket socket = listener.accept()) {
                        socket.setSoTimeout(3000);
                        var in = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.US_ASCII));
                        String[] start = in.readLine().split(" ", 3);
                        Map<String, String> headers = new HashMap<>();
                        for (String line; (line = in.readLine()) != null && !line.isEmpty(); ) {
                            int colon = line.indexOf(':');
                            headers.put(line.substring(0, colon).toLowerCase(Locale.ROOT), line.substring(colon + 1).trim());
                        }
                        Exchange exchange = new Exchange(start[0], start[1], headers);
                        exchanges.add(exchange);
                        Reply response = handler.apply(exchange);
                        byte[] body = response.body().getBytes(StandardCharsets.UTF_8);
                        var head = new StringBuilder("HTTP/1.1 ").append(response.code()).append(" Fixture\r\nConnection: close\r\nContent-Length: ").append(body.length).append("\r\n");
                        response.headers().forEach((name, value) -> head.append(name).append(": ").append(value).append("\r\n"));
                        socket.getOutputStream().write(head.append("\r\n").toString().getBytes(StandardCharsets.US_ASCII));
                        socket.getOutputStream().write(body);
                    } catch (SocketException e) {
                        if (!listener.isClosed()) throw new IllegalStateException(e);
                    } catch (IOException e) {
                        throw new IllegalStateException(e);
                    }
                }
            });
        }

        HttpUrl url(String path) { return HttpUrl.get("http://127.0.0.1:" + listener.getLocalPort() + path); }

        @Override public void close() throws Exception {
            listener.close();
            executor.shutdown();
            try {
                serving.get(4, TimeUnit.SECONDS);
            } catch (ExecutionException e) {
                throw new AssertionError(e.getCause());
            }
        }
    }
}
