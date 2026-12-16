package com.fongmi.android.tv.webdav;

import okhttp3.OkHttpClient;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import org.junit.Test;
import java.io.IOException;
import static org.junit.Assert.*;

public class WebDavTransportTest {
    @Test public void exposesExplicitEncryptionModeAndKeepsLegacyEncrypted() {
        assertTrue(new WebDavTransport("https://example.test/dav/", "", "").encrypted());
        assertFalse(new WebDavTransport("https://example.test/dav/", "", "", false).encrypted());
        assertTrue(new WebDavTransport("https://example.test/dav/", "", "", true).encrypted());
    }

    @Test public void namespaceAndManifestUseAnIsolatedV3Protocol() throws Exception {
        WebDavTransport plain = new WebDavTransport("https://example.test/dav/", "user", "pass", false);
        WebDavTransport encrypted = new WebDavTransport("https://example.test/dav/", "user", "pass", true);
        assertArrayEquals(java.security.MessageDigest.getInstance("SHA-256").digest(
                "https://example.test/dav/\nuser\nplain-v3".getBytes(java.nio.charset.StandardCharsets.UTF_8)), plain.namespace());
        assertArrayEquals(java.security.MessageDigest.getInstance("SHA-256").digest(
                "https://example.test/dav/\nuser\nencrypted-v3".getBytes(java.nio.charset.StandardCharsets.UTF_8)), encrypted.namespace());
    }

    private static final String NUTSTORE = "https://dav.jianguoyun.com/dav/";
    private static final String NUTSTORE_ANCESTORS_409 = "<?xml version=\"1.0\" encoding=\"utf-8\"?>"
            + "<d:error xmlns:d=\"DAV:\" xmlns:s=\"http://ns.jianguoyun.com\">"
            + "<s:exception>AncestorsNotFound</s:exception></d:error>";

    private static OkHttpClient localClient(MockWebServer server) {
        return new OkHttpClient.Builder().addInterceptor(chain -> chain.proceed(chain.request().newBuilder()
                .url(server.url(chain.request().url().encodedPath())).build())).build();
    }

    @Test public void nutstoreRootCreatesCollectionBeforeFirstPlainObjectAndPublishesInsideIt() throws Exception {
        try (MockWebServer server = new MockWebServer()) {
            server.setDispatcher(new okhttp3.mockwebserver.Dispatcher() {
                private boolean created;

                @Override public MockResponse dispatch(RecordedRequest request) {
                    if ("MKCOL".equals(request.getMethod()) && "/dav/WebHTV/".equals(request.getPath())) {
                        created = true;
                        return new MockResponse().setResponseCode(201);
                    }
                    if (!created || !request.getPath().startsWith("/dav/WebHTV/")) return new MockResponse().setResponseCode(404);
                    if ("GET".equals(request.getMethod())) return new MockResponse().setBody("index").setHeader("ETag", "\"temp\"");
                    return new MockResponse().setResponseCode(201);
                }
            });
            WebDavTransport dav = new WebDavTransport(localClient(server), NUTSTORE, "test", "protected", false);
            assertNull(dav.fetch(() -> {}).bytes);
            String id = WebDavProtocolState.newId();
            java.io.File object = java.io.File.createTempFile("dav-plain-", ".bin");
            try {
                java.nio.file.Files.write(object.toPath(), new byte[] {1, 2, 3});
                dav.putObject(id, object, () -> {});
            } finally {
                java.nio.file.Files.deleteIfExists(object.toPath());
            }
            assertTrue(dav.publish("index".getBytes(java.nio.charset.StandardCharsets.UTF_8), null, () -> {}));
            assertEquals(6, server.getRequestCount());
            assertEquals("/dav/WebHTV/dottyback-plain-v3", server.takeRequest().getPath());
            RecordedRequest mkcol = server.takeRequest();
            assertEquals("MKCOL", mkcol.getMethod());
            assertEquals("/dav/WebHTV/", mkcol.getPath());
            assertEquals(okhttp3.Credentials.basic("test", "protected"), mkcol.getHeader("Authorization"));
            RecordedRequest put = server.takeRequest();
            assertEquals("PUT", put.getMethod());
            assertEquals("/dav/WebHTV/" + id, put.getPath());
            assertEquals("*", put.getHeader("If-None-Match"));
            assertEquals(server.takeRequest().getPath(), server.takeRequest().getPath());
            RecordedRequest move = server.takeRequest();
            assertEquals("MOVE", move.getMethod());
            assertEquals(NUTSTORE + "WebHTV/dottyback-plain-v3", move.getHeader("Destination"));
            assertEquals(2, dav.uploadedFiles());
        }
    }

    @Test public void nutstoreAcceptsExistingCollectionForFirstEncryptedIndex() throws Exception {
        try (MockWebServer server = new MockWebServer()) {
            server.enqueue(new MockResponse().setResponseCode(404));
            server.enqueue(new MockResponse().setResponseCode(405));
            server.enqueue(new MockResponse().setResponseCode(201));
            server.enqueue(new MockResponse().setBody("x").setHeader("ETag", "\"temp\""));
            server.enqueue(new MockResponse().setResponseCode(201));
            WebDavTransport dav = new WebDavTransport(localClient(server), "https://dav.jianguoyun.com/dav", "", "");
            assertNull(dav.fetch(() -> {}).bytes);
            assertTrue(dav.publish(new byte[] {'x'}, null, () -> {}));
            assertEquals("/dav/WebHTV/dottyback-encrypted-v3", server.takeRequest().getPath());
            assertEquals("MKCOL", server.takeRequest().getMethod());
            assertEquals("PUT", server.takeRequest().getMethod());
            assertEquals(1, dav.uploadedFiles());
        }
    }

    @Test public void nutstoreCollectionFailureStopsBeforePut() throws Exception {
        try (MockWebServer server = new MockWebServer()) {
            server.enqueue(new MockResponse().setResponseCode(403));
            server.enqueue(new MockResponse().setResponseCode(500));
            WebDavTransport dav = new WebDavTransport(localClient(server), NUTSTORE, "", "");
            IOException error = assertThrows(IOException.class, () -> dav.publish(new byte[] {1}, null, () -> {}));
            assertEquals(403, WebDavDiagnostic.from(error).httpStatus);
            assertEquals(1, server.getRequestCount());
            assertEquals("MKCOL", server.takeRequest().getMethod());
            assertEquals(0, dav.uploadedFiles());
        }
    }

    @Test public void nutstoreExistingIndexSkipsCollectionAndOtherEndpointsKeepTheirPaths() throws Exception {
        try (MockWebServer server = new MockWebServer()) {
            server.enqueue(new MockResponse().setBody("x").setHeader("ETag", "\"old\""));
            server.enqueue(new MockResponse().setResponseCode(201));
            for (int i = 0; i < 3; i++) server.enqueue(new MockResponse().setResponseCode(404));
            server.enqueue(new MockResponse().setResponseCode(404));
            server.enqueue(new MockResponse().setResponseCode(404));
            OkHttpClient client = localClient(server);
            WebDavTransport dav = new WebDavTransport(client, NUTSTORE, "", "");
            assertNotNull(dav.fetch(() -> {}).bytes);
            java.io.File object = java.io.File.createTempFile("dav-object-", ".bin");
            try {
                dav.putObject(WebDavProtocolState.newId(), object, () -> {});
            } finally {
                java.nio.file.Files.deleteIfExists(object.toPath());
            }
            assertEquals(2, server.getRequestCount());
            assertEquals("GET", server.takeRequest().getMethod());
            assertEquals("PUT", server.takeRequest().getMethod());
            new WebDavTransport(client, NUTSTORE + "mine/", "", "").fetch(() -> {});
            new WebDavTransport(client, "https://example.test/dav/", "", "").fetch(() -> {});
            new WebDavPcTransport(client, NUTSTORE, "", "").fetch(() -> {});
            new WebDavPcTransport(client, NUTSTORE + "mine/", "", "").fetch(() -> {});
            new WebDavPcTransport(client, "https://example.test/dav/", "", "").fetch(() -> {});
            assertEquals("/dav/mine/dottyback-encrypted-v3", server.takeRequest().getPath());
            assertEquals("/dav/dottyback-encrypted-v3", server.takeRequest().getPath());
            assertEquals("/dav/WebHTV/webhtv-pc-sync-v1.json", server.takeRequest().getPath());
            assertEquals("/dav/mine/webhtv-pc-sync-v1.json", server.takeRequest().getPath());
            assertEquals("/dav/webhtv-pc-sync-v1.json", server.takeRequest().getPath());
        }
    }

    @Test public void nutstoreMissingCollectionGet409BareEtagAndMoveConflict() throws Exception {
        try (MockWebServer server = new MockWebServer()) {
            server.enqueue(new MockResponse().setResponseCode(409).setBody(NUTSTORE_ANCESTORS_409));
            server.enqueue(new MockResponse().setResponseCode(201));
            server.enqueue(new MockResponse().setResponseCode(201));
            server.enqueue(new MockResponse().setBody("index").setHeader("ETag", "nutstore-bare-temp-1"));
            server.enqueue(new MockResponse().setResponseCode(409));
            server.enqueue(new MockResponse().setBody("remote").setHeader("ETag", "nutstore-bare-live-2"));
            server.enqueue(new MockResponse().setResponseCode(204));
            WebDavTransport dav = new WebDavTransport(localClient(server), NUTSTORE, "test", "protected", false);
            assertNull(dav.fetch(() -> {}).bytes);
            assertFalse(dav.publish("index".getBytes(java.nio.charset.StandardCharsets.UTF_8), null, () -> {}));
            WebDavTransport.Fetched fetched = dav.fetch(() -> {});
            assertEquals("nutstore-bare-live-2", fetched.etag);
            assertTrue(dav.publish("merged".getBytes(java.nio.charset.StandardCharsets.UTF_8), fetched.etag, () -> {}));
            assertEquals("/dav/WebHTV/dottyback-plain-v3", server.takeRequest().getPath());
            RecordedRequest mkcol = server.takeRequest();
            assertEquals("MKCOL", mkcol.getMethod());
            assertEquals("/dav/WebHTV/", mkcol.getPath());
            RecordedRequest putTemp = server.takeRequest();
            assertEquals("PUT", putTemp.getMethod());
            RecordedRequest verify = server.takeRequest();
            assertEquals(putTemp.getPath(), verify.getPath());
            RecordedRequest move = server.takeRequest();
            assertEquals("MOVE", move.getMethod());
            assertEquals("nutstore-bare-temp-1", move.getHeader("If-Match"));
            assertEquals("GET", server.takeRequest().getMethod());
            RecordedRequest update = server.takeRequest();
            assertEquals("PUT", update.getMethod());
            assertEquals("/dav/WebHTV/dottyback-plain-v3", update.getPath());
            assertEquals("nutstore-bare-live-2", update.getHeader("If-Match"));
        }
    }

    @Test public void nutstoreNestedMissingSubdirectoryCreatesAncestorsInOrder() throws Exception {
        try (MockWebServer server = new MockWebServer()) {
            server.enqueue(new MockResponse().setResponseCode(409).setBody(NUTSTORE_ANCESTORS_409));
            server.enqueue(new MockResponse().setResponseCode(409).setBody(NUTSTORE_ANCESTORS_409));
            server.enqueue(new MockResponse().setResponseCode(201));
            server.enqueue(new MockResponse().setResponseCode(201));
            server.enqueue(new MockResponse().setResponseCode(201));
            server.enqueue(new MockResponse().setBody("x").setHeader("ETag", "bare-nested-1"));
            server.enqueue(new MockResponse().setResponseCode(201));
            WebDavTransport dav = new WebDavTransport(localClient(server), NUTSTORE + "nested/sync/", "u", "p", true);
            assertNull(dav.fetch(() -> {}).bytes);
            assertTrue(dav.publish(new byte[] {'x'}, null, () -> {}));
            assertEquals("/dav/nested/sync/dottyback-encrypted-v3", server.takeRequest().getPath());
            RecordedRequest mkcolLeafFirst = server.takeRequest();
            assertEquals("MKCOL", mkcolLeafFirst.getMethod());
            assertEquals("/dav/nested/sync/", mkcolLeafFirst.getPath());
            RecordedRequest mkcolParent = server.takeRequest();
            assertEquals("MKCOL", mkcolParent.getMethod());
            assertEquals("/dav/nested/", mkcolParent.getPath());
            RecordedRequest mkcolLeafRetry = server.takeRequest();
            assertEquals("MKCOL", mkcolLeafRetry.getMethod());
            assertEquals("/dav/nested/sync/", mkcolLeafRetry.getPath());
            assertEquals("PUT", server.takeRequest().getMethod());
            assertEquals("GET", server.takeRequest().getMethod());
            RecordedRequest move = server.takeRequest();
            assertEquals("MOVE", move.getMethod());
            assertEquals(NUTSTORE + "nested/sync/dottyback-encrypted-v3", move.getHeader("Destination"));
            assertEquals("bare-nested-1", move.getHeader("If-Match"));
        }
    }

    @Test public void nutstorePcSharingUsesWebHtvCollectionCreatesItAndSupportsBareEtag() throws Exception {
        try (MockWebServer server = new MockWebServer()) {
            byte[] payload = WebDavPcSyncCodec.encode(WebDavPcSyncDocument.empty());
            server.enqueue(new MockResponse().setResponseCode(409).setBody(NUTSTORE_ANCESTORS_409));
            server.enqueue(new MockResponse().setResponseCode(201));
            server.enqueue(new MockResponse().setResponseCode(201));
            server.enqueue(new MockResponse().setBody(new okio.Buffer().write(payload)).setHeader("ETag", "pc-bare-temp"));
            server.enqueue(new MockResponse().setResponseCode(201));
            WebDavPcTransport pc = new WebDavPcTransport(localClient(server), NUTSTORE, "u", "p");
            assertNull(pc.fetch(() -> {}).bytes);
            assertTrue(pc.publish(payload, null, () -> {}));
            assertEquals("/dav/WebHTV/webhtv-pc-sync-v1.json", server.takeRequest().getPath());
            RecordedRequest mkcol = server.takeRequest();
            assertEquals("MKCOL", mkcol.getMethod());
            assertEquals("/dav/WebHTV/", mkcol.getPath());
            RecordedRequest put = server.takeRequest();
            assertTrue(put.getPath().startsWith("/dav/WebHTV/webhtv-pc-sync-upload-"));
            assertEquals(put.getPath(), server.takeRequest().getPath());
            RecordedRequest move = server.takeRequest();
            assertEquals("MOVE", move.getMethod());
            assertEquals(NUTSTORE + "WebHTV/webhtv-pc-sync-v1.json", move.getHeader("Destination"));
            assertEquals("pc-bare-temp", move.getHeader("If-Match"));
        }
    }

    @Test public void nutstoreNonAncestor409AndUnsafeEtagsStillFailClosed() throws Exception {
        try (MockWebServer server = new MockWebServer()) {
            server.enqueue(new MockResponse().setResponseCode(409).setBody("other conflict"));
            server.enqueue(new MockResponse().setBody("x").setHeader("ETag", "W/bare-weak"));
            server.enqueue(new MockResponse().setBody("x").setHeader("ETag", "W/\"quoted-weak\""));
            server.enqueue(new MockResponse().setBody("x").setHeader("ETag", "*"));
            server.enqueue(new MockResponse().setBody("x").setHeader("ETag", "bad etag,value"));
            server.enqueue(new MockResponse().setResponseCode(409).setBody(NUTSTORE_ANCESTORS_409));
            WebDavTransport dav = new WebDavTransport(localClient(server), NUTSTORE, "", "");
            IOException conflict = assertThrows(IOException.class, () -> dav.fetch(() -> {}));
            assertEquals(409, WebDavDiagnostic.from(conflict).httpStatus);
            assertEquals(WebDavDiagnostic.Stage.READ_INDEX, WebDavDiagnostic.from(conflict).stage);
            WebDavDiagnostic.Etag[] expected = {WebDavDiagnostic.Etag.WEAK, WebDavDiagnostic.Etag.WEAK,
                    WebDavDiagnostic.Etag.INVALID, WebDavDiagnostic.Etag.INVALID};
            for (WebDavDiagnostic.Etag category : expected) {
                IOException error = assertThrows(IOException.class, () -> dav.fetch(() -> {}));
                WebDavDiagnostic diagnostic = WebDavDiagnostic.from(error);
                assertEquals(WebDavDiagnostic.Reason.ETAG, diagnostic.reason);
                assertEquals(category, diagnostic.etag);
            }
            WebDavTransport other = new WebDavTransport(localClient(server), "https://example.test/dav/", "", "");
            IOException other409 = assertThrows(IOException.class, () -> other.fetch(() -> {}));
            assertEquals(409, WebDavDiagnostic.from(other409).httpStatus);
        }
    }

    @Test public void productionRejectsUnsafeAndCredentialUrls() {
        assertThrows(IllegalArgumentException.class, () -> new WebDavTransport("ftp://host/dav", "", ""));
        assertThrows(IllegalArgumentException.class, () -> new WebDavTransport("https://user:secret@host/dav", "", ""));
        assertThrows(IllegalArgumentException.class, () -> new WebDavTransport("https://host/%2e%2e/dav", "", ""));
        assertThrows(IllegalArgumentException.class, () -> new WebDavTransport("https://host/dav?q=x", "", ""));
    }

    @Test public void productionUsesExplicitHttpWithoutFollowingRedirects() throws Exception {
        try (MockWebServer server = new MockWebServer(); MockWebServer redirect = new MockWebServer()) {
            server.enqueue(new MockResponse().setBody("opaque").setHeader("ETag", "\"v1\""));
            server.enqueue(new MockResponse().setResponseCode(302).setHeader("Location", redirect.url("/other/").toString()));
            WebDavTransport dav = new WebDavTransport(server.url("/dav/").toString(), "test", "protected");
            dav.fetch(() -> {});
            assertEquals(okhttp3.Credentials.basic("test", "protected"), server.takeRequest().getHeader("Authorization"));
            assertThrows(IOException.class, () -> dav.fetch(() -> {}));
            assertEquals(2, server.getRequestCount());
            assertEquals(0, redirect.getRequestCount());
        }
    }

    @Test public void rejectsRedirectAndWeakEtag() throws Exception {
        try (MockWebServer server = new MockWebServer()) {
            server.enqueue(new MockResponse().setResponseCode(302).setHeader("Location", "http://wrong.invalid/"));
            server.enqueue(new MockResponse().setBody("opaque").setHeader("ETag", "W/\"x\""));
            WebDavTransport dav = transport(server);
            assertThrows(IOException.class, () -> dav.fetch(() -> {}));
            assertEquals(1, server.getRequestCount());
            assertThrows(IOException.class, () -> dav.fetch(() -> {}));
            assertEquals(2, server.getRequestCount());
        }
    }

    @Test public void creationVerifiesTemporaryAndUsesNonOverwriteMove() throws Exception {
        try (MockWebServer server = new MockWebServer()) {
            server.enqueue(new MockResponse().setResponseCode(201));
            server.enqueue(new MockResponse().setBody("opaque").setHeader("ETag", "\"temp\""));
            server.enqueue(new MockResponse().setResponseCode(412));
            assertFalse(transport(server).publish(new byte[] {'o','p','a','q','u','e'}, null, () -> {}));
            RecordedRequest put = server.takeRequest();
            RecordedRequest get = server.takeRequest();
            RecordedRequest move = server.takeRequest();
            assertEquals("*", put.getHeader("If-None-Match"));
            assertEquals(put.getPath(), get.getPath());
            assertEquals(put.getPath(), move.getPath());
            assertEquals("MOVE", move.getMethod());
            assertEquals("F", move.getHeader("Overwrite"));
            assertEquals("\"temp\"", move.getHeader("If-Match"));
            assertTrue(move.getHeader("Destination").startsWith(server.url("/dav/你好/").toString()));
        }
    }

    @Test public void updateAcceptsOnlyCompletedPutStatusesWithExactConditionalRequest() throws Exception {
        byte[] cipher = {0, 1, (byte) 255};
        for (int code : new int[] {200, 201, 204}) {
            try (MockWebServer server = new MockWebServer()) {
                server.enqueue(new MockResponse().setResponseCode(code));
                assertTrue("HTTP " + code, transport(server).publish(cipher, "\"before\"", () -> {}));
                RecordedRequest put = server.takeRequest();
                assertEquals("PUT", put.getMethod());
                assertEquals("/dav/%E4%BD%A0%E5%A5%BD/dottyback-encrypted-v3", put.getPath());
                assertEquals("\"before\"", put.getHeader("If-Match"));
                assertNull(put.getHeader("If-None-Match"));
                assertArrayEquals(cipher, put.getBody().readByteArray());
                assertEquals(1, server.getRequestCount());
            }
        }
    }

    @Test public void updateRejectsOtherStatusesWithoutRetry() throws Exception {
        for (int code : new int[] {202, 207, 301, 302, 307, 308, 401, 403, 500, 503}) {
            try (MockWebServer server = new MockWebServer()) {
                server.enqueue(new MockResponse().setResponseCode(code).setHeader("Location", server.url("/redirect")));
                IOException error = assertThrows(IOException.class, () -> transport(server).publish(new byte[] {1}, "\"before\"", () -> {}));
                WebDavDiagnostic diagnostic = WebDavDiagnostic.from(error);
                assertNotNull(diagnostic);
                assertEquals(WebDavDiagnostic.Stage.PUBLISH_INDEX, diagnostic.stage);
                assertEquals(WebDavDiagnostic.Reason.HTTP, diagnostic.reason);
                assertEquals(code, diagnostic.httpStatus);
                assertEquals(WebDavDiagnostic.Etag.NOT_CHECKED, diagnostic.etag);
                RecordedRequest put = server.takeRequest();
                assertEquals("PUT", put.getMethod());
                assertEquals("\"before\"", put.getHeader("If-Match"));
                assertArrayEquals(new byte[] {1}, put.getBody().readByteArray());
                assertEquals(1, server.getRequestCount());
            }
        }
    }

    @Test public void updateDoesNotRetryOrLoseConditionalHeader() throws Exception {
        try (MockWebServer server = new MockWebServer()) {
            server.enqueue(new MockResponse().setResponseCode(412));
            WebDavTransport dav = transport(server);
            assertFalse(dav.publish(new byte[] {1}, "\"before\"", () -> {}));
            RecordedRequest put = server.takeRequest();
            assertEquals("PUT", put.getMethod());
            assertEquals("\"before\"", put.getHeader("If-Match"));
            assertEquals(1, server.getRequestCount());
        }
    }

    @Test public void requestGuardAndCancellationPreventNetworkCalls() throws Exception {
        try (MockWebServer server = new MockWebServer()) {
            WebDavTransport blocked = transport(server);
            blocked.setRequestsAllowed(() -> false);
            assertThrows(IOException.class, () -> blocked.fetch(() -> {}));
            assertEquals(0, server.getRequestCount());
            WebDavTransport canceled = transport(server);
            canceled.cancel();
            assertThrows(IOException.class, () -> canceled.fetch(() -> {}));
            assertEquals(0, server.getRequestCount());
        }
    }

    @Test public void mismatchedCreateReadbackNeverPublishesOrMoves() throws Exception {
        try (MockWebServer server = new MockWebServer()) {
            server.enqueue(new MockResponse().setResponseCode(201));
            server.enqueue(new MockResponse().setBody("different").setHeader("ETag", Character.toString((char) 34) + "tag" + (char) 34));
            assertThrows(IOException.class, () -> transport(server).publish(new byte[] {1}, null, () -> {}));
            assertEquals(2, server.getRequestCount());
            assertEquals("PUT", server.takeRequest().getMethod());
            assertEquals("GET", server.takeRequest().getMethod());
        }
    }


    @Test public void objectUploadThenIndexPublicationFailureReportsSafePublishDiagnostic() throws Exception {
        try (MockWebServer server = new MockWebServer()) {
            server.enqueue(new MockResponse().setResponseCode(201).setHeader("X-Fixture-Secret", "header-private-value"));
            server.enqueue(new MockResponse().setResponseCode(503).setHeader("X-Fixture-Secret", "header-private-value"));
            WebDavTransport dav = transport(server);
            java.io.File object = java.io.File.createTempFile("dav-cipher-", ".bin");
            try {
                java.nio.file.Files.write(object.toPath(), new byte[] {1, 2, 3});
                String id = WebDavProtocolState.newId();
                dav.putObject(id, object, () -> {});
                IOException error = assertThrows(IOException.class, () -> dav.publish(new byte[] {4, 5}, "\"etag-private-value\"", () -> {}));
                WebDavDiagnostic diagnostic = WebDavDiagnostic.from(error);
                assertNotNull(diagnostic);
                assertEquals(WebDavDiagnostic.Stage.PUBLISH_INDEX, diagnostic.stage);
                assertEquals(WebDavDiagnostic.Reason.HTTP, diagnostic.reason);
                assertEquals(503, diagnostic.httpStatus);
                assertEquals(WebDavDiagnostic.Etag.NOT_CHECKED, diagnostic.etag);
                RecordedRequest put = server.takeRequest();
                RecordedRequest publish = server.takeRequest();
                assertEquals("PUT", put.getMethod());
                assertEquals("*", put.getHeader("If-None-Match"));
                assertEquals("PUT", publish.getMethod());
                assertEquals("\"etag-private-value\"", publish.getHeader("If-Match"));
                String rendered = error.toString() + " " + error.getMessage();
                assertFalse(rendered.contains(server.url("/dav/").toString()));
                assertFalse(rendered.contains("header-private-value"));
                assertFalse(rendered.contains("etag-private-value"));
            } finally { object.delete(); }
        }
    }

    @Test public void fetchDiagnosesMissingWeakAndMalformedEtagsWithoutEchoingValues() throws Exception {
        try (MockWebServer server = new MockWebServer()) {
            server.enqueue(new MockResponse().setBody("opaque").addHeader("X-Fixture-Secret", "fixture-secret"));
            server.enqueue(new MockResponse().setBody("opaque").setHeader("ETag", "W/\"weak-private\"").addHeader("X-Fixture-Secret", "fixture-secret"));
            server.enqueue(new MockResponse().setBody("opaque").setHeader("ETag", "malformed-private-value").addHeader("X-Fixture-Secret", "fixture-secret"));
            WebDavTransport dav = transport(server);
            WebDavDiagnostic.Etag[] expected = {WebDavDiagnostic.Etag.MISSING, WebDavDiagnostic.Etag.WEAK, WebDavDiagnostic.Etag.INVALID};
            for (WebDavDiagnostic.Etag category : expected) {
                IOException error = assertThrows(IOException.class, () -> dav.fetch(() -> {}));
                WebDavDiagnostic diagnostic = WebDavDiagnostic.from(error);
                assertNotNull(diagnostic);
                assertEquals(WebDavDiagnostic.Stage.READ_INDEX, diagnostic.stage);
                assertEquals(WebDavDiagnostic.Reason.ETAG, diagnostic.reason);
                assertEquals(200, diagnostic.httpStatus);
                assertEquals(category, diagnostic.etag);
                assertFalse(error.toString().contains(server.url("/dav/").toString()));
                assertFalse(error.toString().contains("fixture-secret"));
                assertFalse(error.toString().contains("weak-private"));
                assertFalse(error.toString().contains("malformed-private-value"));
            }
        }
    }

    @Test public void transportIoFailureReportsNetworkWithoutExceptionText() throws Exception {
        try (MockWebServer server = new MockWebServer()) {
            server.enqueue(new MockResponse().setSocketPolicy(okhttp3.mockwebserver.SocketPolicy.DISCONNECT_AT_START));
            server.enqueue(new MockResponse().setSocketPolicy(okhttp3.mockwebserver.SocketPolicy.DISCONNECT_AT_START));
            WebDavTransport dav = transport(server);
            IOException error = assertThrows(IOException.class, () -> dav.fetch(() -> {}));
            WebDavDiagnostic diagnostic = WebDavDiagnostic.from(error);
            assertNotNull(diagnostic);
            assertEquals(WebDavDiagnostic.Stage.READ_INDEX, diagnostic.stage);
            assertEquals(WebDavDiagnostic.Reason.NETWORK, diagnostic.reason);
            assertEquals(0, diagnostic.httpStatus);
            assertFalse(error.toString().contains(server.url("/dav/").toString()));
        }
    }

    @Test public void readIndexRetriesOnceOnTransientDisconnect() throws Exception {
        try (MockWebServer server = new MockWebServer()) {
            server.enqueue(new MockResponse().setSocketPolicy(okhttp3.mockwebserver.SocketPolicy.DISCONNECT_AT_START));
            server.enqueue(new MockResponse().setResponseCode(200).addHeader("ETag", "\"v1\"").setBody("ok"));
            WebDavTransport dav = transport(server);
            WebDavTransport.Fetched fetched = dav.fetch(() -> {});
            assertEquals("\"v1\"", fetched.etag);
            assertArrayEquals("ok".getBytes(java.nio.charset.StandardCharsets.UTF_8), fetched.bytes);
            assertEquals(2, server.getRequestCount());
        }
    }

    private static WebDavTransport transport(MockWebServer server) {
        return new WebDavTransport(new OkHttpClient(), server.url("/dav/你好/").toString(), "test", "protected");
    }
}
