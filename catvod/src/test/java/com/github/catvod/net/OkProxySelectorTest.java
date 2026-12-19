package com.github.catvod.net;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.assertThrows;

import com.github.catvod.bean.Proxy;

import org.junit.After;
import org.junit.Test;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ProtocolException;
import java.net.ProxySelector;
import java.net.SocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okio.BufferedSink;

public class OkProxySelectorTest {

    private final OkProxySelector selector = new OkProxySelector();

    @After
    public void tearDown() {
        selector.clear();
    }

    @Test
    public void redirectChainCarriesProxyAcrossIpTargets() throws Exception {
        java.net.Proxy proxy = proxy(java.net.Proxy.Type.HTTP, 8080);
        addRule("ott.example.com", proxy);
        OkProxySelector.Policy source = selector.policy(HttpUrl.get("http://ott.example.com/live"), null);
        OkProxySelector.Policy first = selector.policy(HttpUrl.get("http://233.1.2.3/stream"), source);
        OkProxySelector.Policy second = selector.policy(HttpUrl.get("http://233.1.2.4/stream"), first);

        assertEquals(List.of(proxy), first.select(new URI("http://233.1.2.3/stream")));
        assertEquals(List.of(proxy), second.select(new URI("http://233.1.2.4/stream")));
        assertSame(source.rule(), second.rule());
    }

    @Test
    public void redirectUsesTargetHostRule() throws Exception {
        java.net.Proxy sourceProxy = proxy(java.net.Proxy.Type.HTTP, 8080);
        java.net.Proxy targetProxy = proxy(java.net.Proxy.Type.SOCKS, 1080);
        addRule("ott.example.com", sourceProxy);
        addRule("cdn.example.com", targetProxy);
        OkProxySelector.Policy source = selector.policy(HttpUrl.get("http://ott.example.com/live"), null);
        OkProxySelector.Policy target = selector.policy(HttpUrl.get("http://cdn.example.com/stream"), source);
        OkProxySelector.Policy next = selector.policy(HttpUrl.get("http://233.1.2.3/stream"), target);

        assertEquals(List.of(targetProxy), target.select(new URI("http://cdn.example.com/stream")));
        assertEquals(List.of(targetProxy), next.select(new URI("http://233.1.2.3/stream")));
        assertNotEquals(source, target);
    }

    @Test
    public void sameIpWithDifferentSourceRulesUsesDifferentPoolPolicy() throws Exception {
        java.net.Proxy firstProxy = proxy(java.net.Proxy.Type.HTTP, 8080);
        java.net.Proxy secondProxy = proxy(java.net.Proxy.Type.HTTP, 8081);
        addRule("first.example.com", firstProxy);
        addRule("second.example.com", secondProxy);
        HttpUrl target = HttpUrl.get("http://233.1.2.3/stream");
        OkProxySelector.Policy first = selector.policy(target, selector.policy(HttpUrl.get("http://first.example.com/live"), null));
        OkProxySelector.Policy second = selector.policy(target, selector.policy(HttpUrl.get("http://second.example.com/live"), null));

        assertEquals(List.of(firstProxy), first.select(target.uri()));
        assertEquals(List.of(secondProxy), second.select(target.uri()));
        assertNotEquals(first, second);
    }

    @Test
    public void redirectDoesNotProxyLoopbackTarget() throws Exception {
        java.net.Proxy proxy = proxy(java.net.Proxy.Type.HTTP, 8080);
        addRule("ott.example.com", proxy);
        OkProxySelector.Policy source = selector.policy(HttpUrl.get("http://ott.example.com/live"), null);
        OkProxySelector.Policy target = selector.policy(HttpUrl.get("http://127.0.0.1/stream"), source);

        assertNull(target.rule());
        assertNotEquals(List.of(proxy), target.select(new URI("http://127.0.0.1/stream")));
    }

    @Test
    public void clearOnAnotherThreadInvalidatesInheritedRule() throws Exception {
        java.net.Proxy proxy = proxy(java.net.Proxy.Type.HTTP, 8080);
        addRule("ott.example.com", proxy);
        OkProxySelector.Policy source = selector.policy(HttpUrl.get("http://ott.example.com/live"), null);
        Thread thread = new Thread(selector::clear);
        thread.start();
        thread.join();
        addRule("other.example.com", proxy);

        assertNull(selector.policy(HttpUrl.get("http://233.1.2.3/stream"), source).rule());
    }

    @Test
    public void actualRedirectChainStaysOnHttpProxy() throws Exception {
        try (ProxyServer server = new ProxyServer(
                "HTTP/1.1 302 Found\r\nLocation: http://233.1.2.3/stream\r\n",
                "HTTP/1.1 302 Found\r\nLocation: http://233.1.2.4/stream\r\n",
                "HTTP/1.1 200 OK\r\n")) {
            addRule("ott.example.com", server.proxy());
            try (Response response = client().newCall(new Request.Builder().url("http://ott.example.com/live").build()).execute()) {
                assertEquals(200, response.code());
                assertEquals(302, response.priorResponse().code());
            }
            assertEquals(List.of("GET http://ott.example.com/live HTTP/1.1", "GET http://233.1.2.3/stream HTTP/1.1", "GET http://233.1.2.4/stream HTTP/1.1"), server.requests());
        }
    }

    @Test
    public void retryAfterRedirectStaysOnHttpProxy() throws Exception {
        try (ProxyServer server = new ProxyServer(
                "HTTP/1.1 302 Found\r\nLocation: http://233.1.2.3/stream\r\n",
                "HTTP/1.1 503 Service Unavailable\r\nRetry-After: 0\r\n",
                "HTTP/1.1 200 OK\r\n")) {
            addRule("ott.example.com", server.proxy());
            try (Response response = client().newCall(new Request.Builder().url("http://ott.example.com/live").build()).execute()) {
                assertEquals(200, response.code());
                assertEquals(503, response.priorResponse().code());
                assertEquals(302, response.priorResponse().priorResponse().code());
            }
            assertEquals(List.of("GET http://ott.example.com/live HTTP/1.1", "GET http://233.1.2.3/stream HTTP/1.1", "GET http://233.1.2.3/stream HTTP/1.1"), server.requests());
        }
    }

    @Test
    public void proxyAuthenticationAfterRedirectKeepsProxyRule() throws Exception {
        try (ProxyServer server = new ProxyServer(
                "HTTP/1.1 302 Found\r\nLocation: http://233.1.2.3/stream\r\n",
                "HTTP/1.1 407 Proxy Authentication Required\r\nProxy-Authenticate: Basic realm=proxy\r\n",
                "HTTP/1.1 200 OK\r\n")) {
            addRule("ott.example.com", server.proxy(), "user:password");
            try (Response response = client().newCall(new Request.Builder().url("http://ott.example.com/live").build()).execute()) {
                assertEquals(200, response.code());
            }
            assertEquals(List.of("GET http://ott.example.com/live HTTP/1.1", "GET http://233.1.2.3/stream HTTP/1.1", "GET http://233.1.2.3/stream HTTP/1.1"), server.requests());
            assertTrue(server.headers(2).contains("Proxy-Authorization: Basic dXNlcjpwYXNzd29yZA=="));
        }
    }

    @Test
    public void httpsRedirectAuthenticatesSelectedTunnelWithoutForwardingProxyHeaderToOrigin() throws Exception {
        String challenge = "HTTP/1.1 407 Proxy Authentication Required\r\nProxy-Authenticate: Basic realm=proxy\r\n";
        try (ProxyServer server = new ProxyServer(challenge,
                "HTTP/1.1 302 Found\r\nLocation: https://cdn.example.com/stream\r\n",
                "HTTP/1.1 403 Forbidden\r\n")) {
            addRule("ott.example.com", server.proxy(), "user:password");
            List<Request> exchanges = new ArrayList<>();
            OkHttpClient client = client().newBuilder().addInterceptor(chain -> {
                exchanges.add(chain.request());
                return chain.proceed(chain.request());
            }).build();
            Request request = new Request.Builder().url("http://ott.example.com/live").build();
            IOException failure = assertThrows(IOException.class, () -> client.newCall(request).execute());
            assertEquals("Unexpected response code for CONNECT: 403", failure.getMessage());
            assertEquals(List.of("GET http://ott.example.com/live HTTP/1.1", "GET http://ott.example.com/live HTTP/1.1",
                    "CONNECT cdn.example.com:443 HTTP/1.1"), server.requests());
            assertTrue(server.headers(1).contains("Proxy-Authorization: Basic dXNlcjpwYXNzd29yZA=="));
            assertEquals("https://cdn.example.com/stream", exchanges.get(1).url().toString());
            assertNull(exchanges.get(1).header("Proxy-Authorization"));
            assertTrue(server.headers(2).contains("Proxy-Authorization: Basic dXNlcjpwYXNzd29yZA=="));
        }
    }

    @Test
    public void httpsRedirectFailoverUsesCredentialsForSelectedProxyPort() throws Exception {
        try (ProxyServer source = new ProxyServer("HTTP/1.1 302 Found\r\nLocation: https://cdn.example.com/stream\r\n");
             ProxyServer fallback = new ProxyServer("HTTP/1.1 403 Forbidden\r\n")) {
            java.net.Proxy first = source.proxy();
            java.net.Proxy second = fallback.proxy();
            selector.getProxy().add(new Proxy() {
                @Override
                public String getName() {
                    return "failover";
                }

                @Override
                public List<String> getHosts() {
                    return List.of("ott.example.com");
                }

                @Override
                public List<java.net.Proxy> getProxies() {
                    return List.of(first, second);
                }

                @Override
                public List<String> getUrls() {
                    return List.of(proxyUrl(first, "first", "secret"), proxyUrl(second, "second", "other:secret"));
                }

                @Override
                public String getUserInfo(String proxyHost, String scheme) {
                    return "first:secret";
                }
            });
            Request request = new Request.Builder().url("http://ott.example.com/live").build();
            assertThrows(IOException.class, () -> client().newCall(request).execute());
            assertEquals(List.of("GET http://ott.example.com/live HTTP/1.1"), source.requests());
            assertEquals(List.of("CONNECT cdn.example.com:443 HTTP/1.1"), fallback.requests());
            assertEquals(List.of("Proxy-Authorization: Basic c2Vjb25kOm90aGVyOnNlY3JldA=="),
                    fallback.headers(0).stream().filter(header -> header.startsWith("Proxy-Authorization:")).toList());
        }
    }

    @Test
    public void samePolicyHttpRedirectAuthenticatesAgainInsteadOfForwardingPreviousHeader() throws Exception {
        String challenge = "HTTP/1.1 407 Proxy Authentication Required\r\nProxy-Authenticate: Basic realm=proxy\r\n";
        try (ProxyServer server = new ProxyServer(challenge,
                "HTTP/1.1 302 Found\r\nLocation: /stream\r\n", challenge, "HTTP/1.1 200 OK\r\n")) {
            addRule("ott.example.com", server.proxy(), "user:password");
            Request request = new Request.Builder().url("http://ott.example.com/live").build();
            try (Response response = client().newCall(request).execute()) {
                assertEquals(200, response.code());
            }
            assertFalse(server.headers(2).stream().anyMatch(header -> header.startsWith("Proxy-Authorization:")));
            assertTrue(server.headers(3).contains("Proxy-Authorization: Basic dXNlcjpwYXNzd29yZA=="));
        }
    }

    @Test
    public void redirectToDifferentProxyDoesNotForwardOldCredentials() throws Exception {
        try (ProxyServer source = new ProxyServer(
                "HTTP/1.1 407 Proxy Authentication Required\r\nProxy-Authenticate: Basic realm=source\r\n",
                "HTTP/1.1 302 Found\r\nLocation: http://cdn.example.com/stream\r\n");
             ProxyServer target = new ProxyServer("HTTP/1.1 200 OK\r\n")) {
            addRule("ott.example.com", source.proxy(), "source:password");
            addRule("cdn.example.com", target.proxy(), "target:password");
            try (Response response = client().newCall(new Request.Builder().url("http://ott.example.com/live").build()).execute()) {
                assertEquals(200, response.code());
            }
            assertEquals(List.of("GET http://ott.example.com/live HTTP/1.1", "GET http://ott.example.com/live HTTP/1.1"), source.requests());
            assertTrue(source.headers(1).contains("Proxy-Authorization: Basic c291cmNlOnBhc3N3b3Jk"));
            assertEquals(List.of("GET http://cdn.example.com/stream HTTP/1.1"), target.requests());
            assertFalse(target.headers(0).stream().anyMatch(header -> header.startsWith("Proxy-Authorization:")));
        }
    }

    @Test
    public void warmDirectConnectionDoesNotBypassRedirectProxy() throws Exception {
        try (DirectServer direct = new DirectServer(); ProxyServer server = new ProxyServer(
                "HTTP/1.1 302 Found\r\nLocation: " + direct.url() + "\r\n",
                "HTTP/1.1 200 OK\r\n")) {
            OkHttpClient client = client().newBuilder().dns(host -> List.of(InetAddress.getLoopbackAddress())).build();
            try (Response response = client.newCall(new Request.Builder().url(direct.url()).build()).execute()) {
                assertEquals(200, response.code());
            }
            addRule("ott.example.com", server.proxy());
            try (Response response = client.newCall(new Request.Builder().url("http://ott.example.com/live").build()).execute()) {
                assertEquals(200, response.code());
            }
            assertEquals(List.of("GET http://ott.example.com/live HTTP/1.1", "GET " + direct.url() + " HTTP/1.1"), server.requests());
            assertEquals(List.of("GET /stream HTTP/1.1"), direct.requests());
        }
    }

    @Test
    public void noRedirectClientReturnsRedirectResponse() throws Exception {
        try (ProxyServer server = new ProxyServer("HTTP/1.1 302 Found\r\nLocation: http://233.1.2.3/stream\r\n")) {
            addRule("ott.example.com", server.proxy());
            OkHttpClient.Builder builder = OkHttp.withoutRedirects(client().newBuilder());
            try (Response response = builder.build().newCall(new Request.Builder().url("http://ott.example.com/live").build()).execute()) {
                assertEquals(302, response.code());
            }
            assertEquals(List.of("GET http://ott.example.com/live HTTP/1.1"), server.requests());
        }
    }

    @Test
    public void crossSchemeRedirectRespectsClientSetting() throws Exception {
        try (ProxyServer server = new ProxyServer("HTTP/1.1 302 Found\r\nLocation: https://233.1.2.3/stream\r\n")) {
            addRule("ott.example.com", server.proxy());
            OkHttpClient client = client().newBuilder().followSslRedirects(false).build();
            try (Response response = client.newCall(new Request.Builder().url("http://ott.example.com/live").build()).execute()) {
                assertEquals(302, response.code());
            }
            assertEquals(List.of("GET http://ott.example.com/live HTTP/1.1"), server.requests());
        }
    }

    @Test
    public void redirect302ChangesPostToGetAndDropsCrossHostAuthorization() throws Exception {
        try (ProxyServer server = new ProxyServer("HTTP/1.1 302 Found\r\nLocation: http://233.1.2.3/stream\r\n", "HTTP/1.1 200 OK\r\n")) {
            addRule("ott.example.com", server.proxy());
            Request request = new Request.Builder().url("http://ott.example.com/live").header("Authorization", "Bearer secret").post(RequestBody.create("", null)).build();
            try (Response response = client().newCall(request).execute()) {
                assertEquals(200, response.code());
            }
            assertEquals(List.of("POST http://ott.example.com/live HTTP/1.1", "GET http://233.1.2.3/stream HTTP/1.1"), server.requests());
            assertTrue(server.headers(0).contains("Authorization: Bearer secret"));
            assertFalse(server.headers(1).stream().anyMatch(header -> header.startsWith("Authorization:")));
        }
    }

    @Test
    public void redirect307PreservesPostMethod() throws Exception {
        try (ProxyServer server = new ProxyServer("HTTP/1.1 307 Temporary Redirect\r\nLocation: http://233.1.2.3/stream\r\n", "HTTP/1.1 200 OK\r\n")) {
            addRule("ott.example.com", server.proxy());
            Request request = new Request.Builder().url("http://ott.example.com/live").post(RequestBody.create("", null)).build();
            try (Response response = client().newCall(request).execute()) {
                assertEquals(200, response.code());
            }
            assertEquals(List.of("POST http://ott.example.com/live HTTP/1.1", "POST http://233.1.2.3/stream HTTP/1.1"), server.requests());
        }
    }

    @Test
    public void wildcardUsesCanonicalHostAndDoesNotReplaceSystemFallbackForLocalTargets() {
        java.net.Proxy systemProxy = proxy(java.net.Proxy.Type.HTTP, 8042);
        ProxySelector defaultSelector = ProxySelector.getDefault();
        ProxySelector.setDefault(new ProxySelector() {
            @Override
            public List<java.net.Proxy> select(URI uri) {
                return List.of(systemProxy);
            }

            @Override
            public void connectFailed(URI uri, SocketAddress address, java.io.IOException error) { }
        });
        try {
            OkProxySelector configured = new OkProxySelector();
            java.net.Proxy customProxy = proxy(java.net.Proxy.Type.HTTP, 8043);
            configured.getProxy().add(rule("*", customProxy, null));
            URI unicode = URI.create("http://例子.测试/media");
            assertNull(unicode.getHost());
            assertEquals(List.of(systemProxy), configured.select(unicode));
            HttpUrl canonical = HttpUrl.get(unicode.toString());
            OkProxySelector.Policy policy = configured.policy(canonical, null);
            assertEquals(List.of(customProxy), policy.select(canonical.uri()));
            HttpUrl local = HttpUrl.get("http://localhost/hls");
            assertEquals(List.of(systemProxy), configured.policy(local, policy).select(local.uri()));
        } finally {
            ProxySelector.setDefault(defaultSelector);
        }
    }

    @Test
    public void unmatchedLoopbackAndLocalhostSubdomainsDoNotInheritRemoteProxy() {
        addRule("ott.example.com", proxy(java.net.Proxy.Type.HTTP, 8044));
        OkProxySelector.Policy previous = selector.policy(HttpUrl.get("http://ott.example.com/live"), null);
        for (String host : List.of("[::1]", "127.0.0.2", "relay.localhost")) {
            HttpUrl local = HttpUrl.get("http://" + host + "/stream");
            OkProxySelector.Policy target = selector.policy(local, previous);
            assertNull(target.rule());
            assertEquals(selector.select(local.uri()), target.select(local.uri()));
        }
        HttpUrl cdn = HttpUrl.get("http://127.cdn.example.com/stream");
        assertSame(previous.rule(), selector.policy(cdn, previous).rule());
    }

    @Test
    public void reAddingRemovedRuleDoesNotReviveOldInheritedPolicy() {
        Proxy original = rule("ott.example.com", proxy(java.net.Proxy.Type.HTTP, 8044), null);
        selector.getProxy().add(original);
        OkProxySelector.Policy previous = selector.policy(HttpUrl.get("http://ott.example.com/live"), null);
        selector.remove("ott.example.com");
        selector.getProxy().add(original);
        assertNull(selector.policy(HttpUrl.get("http://cdn.example.com/media"), previous).rule());
    }

    @Test
    public void redirectToAnotherPortKeepsRangeAndDropsOriginAuthorization() throws Exception {
        try (ProxyServer server = new ProxyServer(
                "HTTP/1.1 302 Found\r\nLocation: http://ott.example.com:8080/live.m3u8\r\n",
                "HTTP/1.1 206 Partial Content\r\nContent-Type: application/vnd.apple.mpegurl\r\n")) {
            addRule("ott.example.com", server.proxy());
            Request request = new Request.Builder().url("http://ott.example.com/live.m3u8")
                    .header("Range", "bytes=100-").header("Authorization", "Bearer local-test").build();
            try (Response response = client().newCall(request).execute()) {
                assertEquals(206, response.code());
                assertEquals(302, response.priorResponse().code());
                assertEquals("application/vnd.apple.mpegurl", response.header("Content-Type"));
            }
            assertEquals("GET http://ott.example.com:8080/live.m3u8 HTTP/1.1", server.requests().get(1));
            assertTrue(server.headers(1).contains("Range: bytes=100-"));
            assertFalse(server.headers(1).stream().anyMatch(header -> header.startsWith("Authorization:")));
        }
    }

    @Test
    public void oneShotBodyIsNotReplayedOn308() throws Exception {
        try (ProxyServer server = new ProxyServer(
                "HTTP/1.1 308 Permanent Redirect\r\nLocation: http://cdn.example.com/stream\r\n")) {
            addRule("ott.example.com", server.proxy());
            RequestBody body = new RequestBody() {
                @Override public MediaType contentType() { return null; }
                @Override public long contentLength() { return 0; }
                @Override public void writeTo(BufferedSink sink) { }
                @Override public boolean isOneShot() { return true; }
            };
            Request request = new Request.Builder().url("http://ott.example.com/live").post(body).build();
            try (Response response = client().newCall(request).execute()) {
                assertEquals(308, response.code());
            }
            assertEquals(List.of("POST http://ott.example.com/live HTTP/1.1"), server.requests());
        }
    }

    @Test
    public void redirectLoopStopsAtOkHttpFollowUpLimit() throws Exception {
        String redirect = "HTTP/1.1 302 Found\r\nLocation: /live\r\n";
        try (ProxyServer server = new ProxyServer(Collections.nCopies(21, redirect).toArray(String[]::new))) {
            addRule("ott.example.com", server.proxy());
            Request request = new Request.Builder().url("http://ott.example.com/live").build();
            ProtocolException error = assertThrows(ProtocolException.class, () -> client().newCall(request).execute());
            assertEquals("Too many follow-up requests: 21", error.getMessage());
            assertEquals(21, server.requests().size());
        }
    }

    @Test
    public void actualSharedClientsAndNoRedirectClonesKeepSingleRedirectOwner() {
        OkHttpClient shared = OkHttp.client();
        OkHttpClient player = OkHttp.player();
        assertFalse(shared.followRedirects());
        assertFalse(player.followRedirects());
        assertEquals(1, shared.interceptors().stream().filter(item -> item instanceof ProxyRedirectInterceptor).count());
        assertTrue(player.interceptors().get(player.interceptors().size() - 2) instanceof KuaishouMediaFallbackInterceptor);
        assertTrue(player.interceptors().get(player.interceptors().size() - 1) instanceof ProxyRedirectInterceptor);
        OkHttpClient noRedirect = OkHttp.noRedirect(1234);
        assertEquals(1234, noRedirect.connectTimeoutMillis());
        assertFalse(noRedirect.followRedirects());
        assertFalse(noRedirect.followSslRedirects());
        assertFalse(noRedirect.interceptors().stream().anyMatch(item -> item instanceof ProxyRedirectInterceptor));
        assertTrue(noRedirect.interceptors().contains(OkHttp.authInterceptor()));
        assertTrue(noRedirect.interceptors().contains(OkHttp.requestInterceptor()));
        OkHttpClient clonedPlayer = OkHttp.withoutRedirects(player.newBuilder()).build();
        assertFalse(clonedPlayer.interceptors().stream().anyMatch(item -> item instanceof ProxyRedirectInterceptor));
        assertSame(player.connectionPool(), clonedPlayer.connectionPool());
    }

    @Test
    public void nativeRedirectOverrideDoesNotDoubleFollow() throws Exception {
        try (ProxyServer server = new ProxyServer(
                "HTTP/1.1 302 Found\r\nLocation: /stream\r\n", "HTTP/1.1 200 OK\r\n")) {
            addRule("ott.example.com", server.proxy());
            OkHttpClient nativeRedirects = client().newBuilder().followRedirects(true).build();
            try (Response response = nativeRedirects.newCall(new Request.Builder().url("http://ott.example.com/live").build()).execute()) {
                assertEquals(200, response.code());
                assertEquals(302, response.priorResponse().code());
                assertNull(response.priorResponse().priorResponse());
            }
            assertEquals(2, server.requests().size());
        }
    }

    @Test
    public void redirectAndTerminalResponseStillUseHttpCache() throws Exception {
        java.io.File directory = java.nio.file.Files.createTempDirectory("redirect-proxy-cache").toFile();
        String cacheable = "Cache-Control: max-age=60\r\n";
        try (okhttp3.Cache cache = new okhttp3.Cache(directory, 1024 * 1024);
             ProxyServer server = new ProxyServer("HTTP/1.1 301 Moved Permanently\r\nLocation: /stream\r\n" + cacheable,
                     "HTTP/1.1 200 OK\r\n" + cacheable)) {
            addRule("ott.example.com", server.proxy());
            OkHttpClient cached = client().newBuilder().cache(cache).build();
            Request request = new Request.Builder().url("http://ott.example.com/live").build();
            try (Response response = cached.newCall(request).execute()) {
                assertEquals(200, response.code());
            }
            try (Response response = cached.newCall(request).execute()) {
                assertEquals(200, response.code());
                assertTrue(response.cacheResponse() != null);
                assertTrue(response.priorResponse().cacheResponse() != null);
            }
            assertEquals(2, server.requests().size());
        } finally {
            try (var files = java.nio.file.Files.walk(directory.toPath())) {
                for (java.nio.file.Path file : files.sorted(java.util.Comparator.reverseOrder()).toList()) java.nio.file.Files.delete(file);
            }
        }
    }

    private OkHttpClient client() {
        return new OkHttpClient.Builder().proxySelector(selector).proxyAuthenticator(new OkAuthenticator(selector)).addInterceptor(new ProxyRedirectInterceptor(selector)).followRedirects(false).connectTimeout(1, TimeUnit.SECONDS).build();
    }

    private void addRule(String host, java.net.Proxy javaProxy) {
        addRule(host, javaProxy, null);
    }

    private void addRule(String host, java.net.Proxy javaProxy, String userInfo) {
        selector.getProxy().add(rule(host, javaProxy, userInfo));
    }

    private Proxy rule(String host, java.net.Proxy javaProxy, String userInfo) {
        return new Proxy() {
            @Override
            public String getName() {
                return host;
            }

            @Override
            public List<String> getHosts() {
                return List.of(host);
            }

            @Override
            public List<java.net.Proxy> getProxies() {
                return List.of(javaProxy);
            }

            @Override
            public String getUserInfo(String proxyHost, String scheme) {
                return userInfo;
            }
        };
    }

    private String proxyUrl(java.net.Proxy proxy, String username, String password) {
        InetSocketAddress address = (InetSocketAddress) proxy.address();
        return new HttpUrl.Builder().scheme("http").host(address.getHostString()).port(address.getPort()).username(username).password(password).build().toString();
    }

    private java.net.Proxy proxy(java.net.Proxy.Type type, int port) {
        return new java.net.Proxy(type, InetSocketAddress.createUnresolved("proxy.example.com", port));
    }

    private static String readRequest(Socket socket) throws Exception {
        BufferedReader reader = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.US_ASCII));
        String request = reader.readLine();
        String line;
        while ((line = reader.readLine()) != null && !line.isEmpty()) { }
        return request;
    }

    private static final class ProxyServer implements AutoCloseable {

        private final ServerSocket server;
        private final InetSocketAddress address;
        private final ExecutorService executor;
        private final Future<List<String>> requests;
        private final List<List<String>> headers;

        private ProxyServer(String... replies) throws Exception {
            server = new ServerSocket(0, 2, InetAddress.getLoopbackAddress());
            address = (InetSocketAddress) server.getLocalSocketAddress();
            server.setSoTimeout(3000);
            executor = Executors.newSingleThreadExecutor();
            headers = new ArrayList<>();
            requests = executor.submit(() -> {
                List<String> lines = new ArrayList<>();
                for (String reply : replies) {
                    try (Socket socket = server.accept()) {
                        socket.setSoTimeout(3000);
                        BufferedReader reader = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.US_ASCII));
                        lines.add(reader.readLine());
                        List<String> requestHeaders = new ArrayList<>();
                        String header;
                        while ((header = reader.readLine()) != null && !header.isEmpty()) requestHeaders.add(header);
                        headers.add(requestHeaders);
                        if (lines.size() == replies.length) server.close();
                        socket.getOutputStream().write((reply + "Content-Length: 0\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                        socket.getOutputStream().flush();
                    }
                }
                return lines;
            });
        }

        private java.net.Proxy proxy() {
            return new java.net.Proxy(java.net.Proxy.Type.HTTP, address);
        }

        private List<String> requests() throws Exception {
            return requests.get(5, TimeUnit.SECONDS);
        }

        private List<String> headers(int index) throws Exception {
            requests();
            return headers.get(index);
        }

        @Override
        public void close() throws Exception {
            server.close();
            executor.shutdownNow();
        }
    }

    private static final class DirectServer implements AutoCloseable {

        private final ServerSocket server;
        private final ExecutorService executor;
        private final Future<List<String>> requests;

        private DirectServer() throws Exception {
            server = new ServerSocket(0, 2, InetAddress.getLoopbackAddress());
            executor = Executors.newSingleThreadExecutor();
            requests = executor.submit(() -> {
                List<String> lines = new ArrayList<>();
                try (Socket socket = server.accept()) {
                    socket.setSoTimeout(3000);
                    lines.add(readRequest(socket));
                    socket.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: 0\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
                    socket.getOutputStream().flush();
                    socket.setSoTimeout(1000);
                    try {
                        String request = readRequest(socket);
                        if (request != null) {
                            lines.add(request);
                            socket.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
                        }
                    } catch (SocketTimeoutException ignored) { }
                }
                return lines;
            });
        }

        private String url() {
            return "http://cdn.example.com:" + server.getLocalPort() + "/stream";
        }

        private List<String> requests() throws Exception {
            return requests.get(5, TimeUnit.SECONDS);
        }

        @Override
        public void close() throws Exception {
            server.close();
            executor.shutdownNow();
        }
    }
}
