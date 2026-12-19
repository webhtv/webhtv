package com.github.catvod.net;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;

import com.github.catvod.net.interceptor.ResponseInterceptor;

import org.junit.Test;

import java.io.IOException;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.zip.Deflater;

import okhttp3.Interceptor;
import okhttp3.MediaType;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;
import okio.Buffer;
import okio.ForwardingSource;
import okio.Okio;

public class ResponseInterceptorTest {
    private static final byte[] PAYLOAD = "zlib deflate response".getBytes(StandardCharsets.UTF_8);
    private static final MediaType TYPE = MediaType.get("text/plain; charset=utf-8");
    private final Request request = new Request.Builder().url("http://example.test/start").build();
    private final ResponseInterceptor interceptor = new ResponseInterceptor();

    @Test public void decodesZlibAcrossSplitPrefixAndPreservesMetadata() throws IOException {
        TrackingSource source = new TrackingSource(compress(false));
        source.chunkSize = 1;
        try (Response response = deflate(source)) {
            assertEquals(200, response.code());
            assertNull(response.header("Content-Encoding"));
            assertNull(response.header("Content-Length"));
            assertEquals("keep", response.header("X-Test"));
            assertEquals(TYPE, response.body().contentType());
            assertEquals(-1, response.body().contentLength());
            assertSame(response.body().source(), response.body().source());
            assertArrayEquals(PAYLOAD, response.body().bytes());
        }
        assertEquals(1, source.closes);
    }

    @Test public void decodesRawDeflateForLegacyServers() throws IOException {
        try (Response response = deflate(new TrackingSource(compress(true)))) {
            assertArrayEquals(PAYLOAD, response.body().bytes());
        }
    }

    @Test public void closingWithoutReadingReleasesSource() throws IOException {
        TrackingSource source = new TrackingSource(compress(true));
        Response response = deflate(source);
        assertEquals(0, source.closes);
        response.close();
        assertEquals(1, source.closes);
    }

    @Test public void redirectClosesDiscarded406Body() throws IOException {
        Request target = request.newBuilder().url("http://example.test/target").build();
        Response redirect = response(request, 302, new TrackingSource(new byte[0]))
                .header("Location", target.url().toString()).build();
        intercept(redirect).close();
        TrackingSource source = new TrackingSource(PAYLOAD);
        try (Response rewritten = intercept(response(target, 406, source).build())) {
            assertEquals(302, rewritten.code());
            assertEquals(request.url().toString(), rewritten.header("Location"));
            assertEquals(1, source.closes);
        }
    }

    @Test public void malformedAndTruncatedReadsCloseSourceImmediately() throws IOException {
        byte[] wrapped = compress(false);
        for (byte[] bytes : new byte[][]{{7, 0}, {0x78}, Arrays.copyOf(wrapped, wrapped.length - 1)}) {
            TrackingSource source = new TrackingSource(bytes);
            try (Response response = deflate(source)) {
                assertThrows(IOException.class, () -> response.body().source().readByteArray());
                assertEquals(1, source.closes);
            }
        }
    }

    @Test public void unsupportedDictionaryDoesNotSilentlyReturnEmptyData() {
        TrackingSource source = new TrackingSource(new byte[]{0x78, 0x20, 0, 0, 0, 1});
        assertThrows(IOException.class, () -> {
            try (Response response = deflate(source)) {
                response.body().source().readByteArray();
            }
        });
        assertEquals(1, source.closes);
    }

    @Test public void prefixFailureRetainsCloseException() {
        TrackingSource source = new TrackingSource(new byte[0]);
        source.readFailure = new IOException("prefix");
        source.closeFailure = new IOException("close");
        IOException failure = assertThrows(IOException.class, () -> deflate(source));
        assertSame(source.readFailure, failure);
        assertArrayEquals(new Throwable[]{source.closeFailure}, failure.getSuppressed());
        assertEquals(1, source.closes);
    }

    @Test public void lazyReadFailureRetainsCloseException() throws IOException {
        TrackingSource source = new TrackingSource(new byte[]{0x78, (byte) 0x9c});
        try (Response response = deflate(source)) {
            source.readFailure = new IOException("read");
            source.closeFailure = new IOException("close");
            IOException failure = assertThrows(IOException.class, () -> response.body().source().readByteArray());
            assertSame(source.readFailure, failure);
            assertArrayEquals(new Throwable[]{source.closeFailure}, failure.getSuppressed());
            assertEquals(1, source.closes);
        }
    }

    private Response deflate(TrackingSource source) throws IOException {
        return intercept(response(request, 200, source).header("Content-Encoding", "Deflate")
                .header("Content-Length", String.valueOf(source.length)).header("X-Test", "keep").build());
    }

    private Response.Builder response(Request request, int code, TrackingSource source) {
        return new Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(code).message("test")
                .body(ResponseBody.create(Okio.buffer(source), TYPE, source.length));
    }

    private Response intercept(Response response) throws IOException {
        Interceptor.Chain chain = (Interceptor.Chain) Proxy.newProxyInstance(Interceptor.Chain.class.getClassLoader(),
                new Class<?>[]{Interceptor.Chain.class}, (proxy, method, args) -> {
                    if (method.getName().equals("request")) return response.request();
                    if (method.getName().equals("proceed")) return response;
                    throw new AssertionError(method);
                });
        return interceptor.intercept(chain);
    }

    private byte[] compress(boolean raw) {
        Deflater deflater = new Deflater(Deflater.DEFAULT_COMPRESSION, raw);
        try {
            deflater.setInput(PAYLOAD);
            deflater.finish();
            Buffer out = new Buffer();
            byte[] buffer = new byte[128];
            while (!deflater.finished()) out.write(buffer, 0, deflater.deflate(buffer));
            return out.readByteArray();
        } finally {
            deflater.end();
        }
    }

    private static final class TrackingSource extends ForwardingSource {
        final int length;
        int closes;
        int chunkSize = Integer.MAX_VALUE;
        IOException readFailure;
        IOException closeFailure;

        TrackingSource(byte[] bytes) {
            super(new Buffer().write(bytes));
            length = bytes.length;
        }

        @Override public long read(Buffer sink, long byteCount) throws IOException {
            if (readFailure != null) throw readFailure;
            return super.read(sink, Math.min(byteCount, chunkSize));
        }

        @Override public void close() throws IOException {
            closes++;
            super.close();
            if (closeFailure != null) throw closeFailure;
        }
    }
}
