package com.fongmi.android.tv.webdav;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.RequestBody;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import okhttp3.mockwebserver.SocketPolicy;
import okio.Buffer;
import okio.BufferedSink;
import okio.ForwardingSink;
import okio.Okio;
import org.junit.Test;

import java.io.IOException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.Assert.*;

public class WebDavPcTransportTest {
    private static final String PATH = "/dav/webhtv-pc-sync-v1.json";
    private static final WebDavCrypto.Check ALLOWED = () -> {};

    @Test public void createsAnIndependentJsonFileUsingAVerifiedPcTemporaryObject() throws Exception {
        try (MockWebServer server = new MockWebServer()) {
            byte[] bytes = WebDavPcSyncCodec.encode(WebDavPcSyncDocument.empty());
            server.enqueue(new MockResponse().setResponseCode(404));
            server.enqueue(new MockResponse().setResponseCode(204));
            server.enqueue(new MockResponse().setBody(new okio.Buffer().write(bytes)).setHeader("ETag", "\"temp\""));
            server.enqueue(new MockResponse().setResponseCode(201));
            WebDavPcTransport transport = transport(server);
            assertNull(transport.fetch(ALLOWED).bytes);
            assertTrue(transport.publish(bytes, null, ALLOWED));

            assertEquals(PATH, take(server).getPath());
            RecordedRequest put = take(server);
            assertEquals("PUT", put.getMethod());
            assertTrue(put.getPath().matches("/dav/webhtv-pc-sync-upload-[0-9a-f]{24}\\.tmp"));
            assertEquals("*", put.getHeader("If-None-Match"));
            assertEquals("application/json; charset=utf-8", put.getHeader("Content-Type"));
            assertArrayEquals(bytes, put.getBody().readByteArray());
            RecordedRequest verify = take(server);
            assertEquals("GET", verify.getMethod());
            assertEquals(put.getPath(), verify.getPath());
            RecordedRequest move = take(server);
            assertEquals("MOVE", move.getMethod());
            assertEquals(put.getPath(), move.getPath());
            assertEquals(server.url(PATH).toString(), move.getHeader("Destination"));
            assertEquals("F", move.getHeader("Overwrite"));
            assertEquals("\"temp\"", move.getHeader("If-Match"));
            assertEquals(4, server.getRequestCount());
        }
    }

    @Test public void acceptsConflictStatusesAndCleansUpOnlyVerifiedTemporaryObjects() throws Exception {
        try (MockWebServer server = new MockWebServer()) {
            byte[] bytes = WebDavPcSyncCodec.encode(WebDavPcSyncDocument.empty());
            WebDavPcTransport transport = transport(server);
            server.enqueue(new MockResponse().setResponseCode(409));
            assertFalse(transport.publish(bytes, "\"old\"", ALLOWED));
            RecordedRequest overwrite = take(server);
            assertEquals(PATH, overwrite.getPath());
            assertEquals("\"old\"", overwrite.getHeader("If-Match"));

            server.enqueue(new MockResponse().setResponseCode(201));
            server.enqueue(new MockResponse().setBody(new okio.Buffer().write(bytes)).setHeader("ETag", "\"ours\""));
            server.enqueue(new MockResponse().setResponseCode(412));
            server.enqueue(new MockResponse().setResponseCode(204));
            assertFalse(transport.publish(bytes, null, ALLOWED));
            String temporary = take(server).getPath();
            assertEquals(temporary, take(server).getPath());
            assertEquals("MOVE", take(server).getMethod());
            RecordedRequest deleted = take(server);
            assertEquals("DELETE", deleted.getMethod());
            assertEquals(temporary, deleted.getPath());
            assertEquals("\"ours\"", deleted.getHeader("If-Match"));

            server.enqueue(new MockResponse().setResponseCode(201));
            server.enqueue(new MockResponse().setBody("not ours").setHeader("ETag", "\"other\""));
            assertThrows(IOException.class, () -> transport.publish(bytes, null, ALLOWED));
            assertEquals(7, server.getRequestCount());
        }
    }

    @Test public void rejectsUnboundedReadOversizedWriteRedirectAndWeakTag() throws Exception {
        try (MockWebServer server = new MockWebServer(); MockWebServer redirect = new MockWebServer()) {
            WebDavPcTransport transport = transport(server);
            byte[] oversized = new byte[WebDavPcSyncCodec.MAX_DOCUMENT_BYTES + 1];
            assertThrows(IOException.class, () -> transport.publish(oversized, "\"old\"", ALLOWED));
            assertEquals(0, server.getRequestCount());
            server.enqueue(new MockResponse().setChunkedBody(new okio.Buffer().write(oversized), 16 * 1024).setHeader("ETag", "\"new\""));
            assertThrows(IOException.class, () -> transport.fetch(ALLOWED));
            server.enqueue(new MockResponse().setBody("body").setHeader("ETag", "W/\"weak\""));
            assertThrows(IOException.class, () -> transport.fetch(ALLOWED));
            server.enqueue(new MockResponse().setResponseCode(302).setHeader("Location", redirect.url("/other").toString()));
            assertThrows(IOException.class, () -> transport.fetch(ALLOWED));
            assertEquals(3, server.getRequestCount());
            assertEquals(0, redirect.getRequestCount());
        }
    }

    @Test public void stopsBeforeTheNextRequestWhenPrivacyChanges() throws Exception {
        try (MockWebServer server = new MockWebServer()) {
            byte[] bytes = WebDavPcSyncCodec.encode(WebDavPcSyncDocument.empty());
            AtomicBoolean allowed = new AtomicBoolean(true);
            WebDavPcTransport transport = transport(server);
            transport.setRequestsAllowed(allowed::get);
            server.enqueue(new MockResponse().setResponseCode(201));
            IOException stopped = assertThrows(IOException.class, () -> transport.publish(bytes, null, () -> {
                if (server.getRequestCount() != 0) allowed.set(false);
            }));
            assertEquals(WebDavDiagnostic.Reason.CANCELLED, WebDavDiagnostic.from(stopped).reason);
            assertEquals(1, server.getRequestCount());
            transport.cancel();
            allowed.set(true);
            assertThrows(IOException.class, () -> transport.fetch(ALLOWED));
            assertEquals(1, server.getRequestCount());
        }
    }

    @Test public void privacyRevokedInsidePutStopsBeforeWritingUnsentBodyBlocks() throws Exception {
        for (String previous : new String[]{"\"old\"", null}) {
            try (MockWebServer server = new MockWebServer()) {
                server.enqueue(new MockResponse().setResponseCode(201));
                byte[] bytes = new byte[256 * 1024];
                AtomicBoolean allowed = new AtomicBoolean(true);
                AtomicLong forwarded = new AtomicLong();
                OkHttpClient client = new OkHttpClient.Builder().callTimeout(3, TimeUnit.SECONDS)
                        .addNetworkInterceptor(chain -> {
                            RequestBody original = chain.request().body();
                            assertNotNull(original);
                            RequestBody observed = new RequestBody() {
                                @Override public MediaType contentType() { return original.contentType(); }
                                @Override public long contentLength() throws IOException { return original.contentLength(); }
                                @Override public void writeTo(BufferedSink network) throws IOException {
                                    BufferedSink wired = Okio.buffer(new ForwardingSink(network) {
                                        @Override public void write(Buffer source, long byteCount) throws IOException {
                                            super.write(source, byteCount);
                                            forwarded.addAndGet(byteCount);
                                            allowed.set(false);
                                        }
                                    });
                                    original.writeTo(wired);
                                    wired.emit();
                                }
                            };
                            return chain.proceed(chain.request().newBuilder().put(observed).build());
                        }).build();
                WebDavPcTransport transport = new WebDavPcTransport(client, server.url("/dav/").toString(), "", "");
                transport.setRequestsAllowed(allowed::get);
                IOException aborted = assertThrows(IOException.class, () -> transport.publish(bytes, previous, ALLOWED));
                assertEquals(WebDavDiagnostic.Reason.CANCELLED, WebDavDiagnostic.from(aborted).reason);
                assertTrue(forwarded.toString(), forwarded.get() > 0 && forwarded.get() < bytes.length);
            }
        }
    }

    @Test public void cancelAbortsAnInFlightReadOnTheLoopbackConnection() throws Exception {
        var worker = Executors.newSingleThreadExecutor();
        try (MockWebServer server = new MockWebServer()) {
            server.enqueue(new MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE));
            WebDavPcTransport transport = transport(server);
            var fetch = worker.submit(() -> transport.fetch(ALLOWED));
            assertEquals(PATH, take(server).getPath());
            transport.cancel();
            ExecutionException cancelled = assertThrows(ExecutionException.class, () -> fetch.get(1, TimeUnit.SECONDS));
            assertEquals(WebDavDiagnostic.Reason.CANCELLED, WebDavDiagnostic.from(cancelled.getCause()).reason);
            assertEquals(1, server.getRequestCount());
        } finally {
            worker.shutdownNow();
        }
    }

    @Test public void v3StillTreats409AsAnHttpFailureNotACasConflict() throws Exception {
        try (MockWebServer server = new MockWebServer()) {
            server.enqueue(new MockResponse().setResponseCode(409));
            WebDavTransport v3 = new WebDavTransport(server.url("/dav/").toString(), "", "", false);
            IOException conflict = assertThrows(IOException.class, () -> v3.publish(new byte[] {1}, "\"old\"", ALLOWED));
            assertEquals(409, WebDavDiagnostic.from(conflict).httpStatus);
            assertEquals("/dav/dottyback-plain-v3", take(server).getPath());
        }
    }

    private static WebDavPcTransport transport(MockWebServer server) {
        return new WebDavPcTransport(new OkHttpClient.Builder().callTimeout(3, TimeUnit.SECONDS).build(),
                server.url("/dav/").toString(), "", "");
    }

    private static RecordedRequest take(MockWebServer server) throws InterruptedException {
        RecordedRequest request = server.takeRequest(2, TimeUnit.SECONDS);
        assertNotNull(request);
        return request;
    }
}
