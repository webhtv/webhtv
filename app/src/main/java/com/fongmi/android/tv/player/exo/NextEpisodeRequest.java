package com.fongmi.android.tv.player.exo;

import android.os.SystemClock;

import com.github.catvod.net.OkHttp;

import java.io.IOException;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import okhttp3.CookieJar;
import okhttp3.Interceptor;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/** Fail closed if foreground interceptors would change a speculative resource request. */
final class NextEpisodeRequest {
    private static final long MAX_FRESH_MS = 120_000;

    private static final class ProbeHolder {
        static final OkHttpClient INSTANCE = newProbe(OkHttp.requestInterceptor(), OkHttp.responseInterceptor());
    }

    static OkHttpClient newProbe(Interceptor query, Interceptor headers) {
        // No network call: 204 also avoids response-side redirect and decoding state.
        return new OkHttpClient.Builder().addInterceptor(query).addInterceptor(headers)
                .addInterceptor(chain -> new Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                        .code(204).message("No Content").body(ResponseBody.create(new byte[0], null)).build())
                .build();
    }

    static boolean unchanged(String uri, Map<String, String> headers) {
        try {
            var builder = new Request.Builder().url(uri);
            headers.forEach(builder::header);
            return unchanged(builder.build(), ProbeHolder.INSTANCE);
        } catch (IllegalArgumentException invalid) {
            return false;
        }
    }

    static boolean unchanged(Request request, OkHttpClient probe) {
        if (request.url().queryParameter("auth") != null || !request.url().username().isEmpty()
                || !request.url().password().isEmpty() || request.header("Cookie") != null
                || request.header("Authorization") != null || request.header("Proxy-Authorization") != null
                || request.header("Cache-Control") != null || request.header("Pragma") != null
                || request.headers().names().stream().anyMatch(name -> name.regionMatches(true, 0, "If-", 0, 3))
                || OkHttp.player().cookieJar() != CookieJar.NO_COOKIES) return false;
        try (Response observed = probe.newCall(request).execute()) {
            return observed.request().url().equals(request.url()) && observed.request().headers().equals(request.headers());
        } catch (IOException | RuntimeException failure) {
            return false;
        }
    }

    static final class TransferCancellation extends okhttp3.EventListener {
        private final java.util.Set<okhttp3.Call> running = java.util.concurrent.ConcurrentHashMap.newKeySet();
        private volatile boolean cancelled;

        @Override public void callStart(okhttp3.Call call) {
            running.add(call);
            if (cancelled) call.cancel();
        }

        @Override public void callEnd(okhttp3.Call call) { running.remove(call); }

        @Override public void callFailed(okhttp3.Call call, IOException error) { running.remove(call); }

        void cancel() {
            cancelled = true;
            for (okhttp3.Call call : running) call.cancel();
        }
    }

    record Version(String uri, String etag, long length) {}

    private final AtomicLong deadline = new AtomicLong(Long.MAX_VALUE);
    private final String versionedUri;
    private Version version;
    private boolean unusableVersion;

    NextEpisodeRequest() { this(null); }

    NextEpisodeRequest(String versionedUri) { this.versionedUri = versionedUri; }

    synchronized Version version() { return unusableVersion ? null : version; }

    private synchronized void recordVersion(Response response) {
        if (versionedUri == null) return;
        String uri = response.request().url().toString();
        String tag = strongEtag(response);
        long length = contentSize(response);
        if (!versionedUri.equals(uri) || tag == null || length <= 0) {
            unusableVersion = true;
            return;
        }
        Version observed = new Version(uri, tag, length);
        if (version == null) version = observed;
        else if (!version.equals(observed)) unusableVersion = true;
    }

    private static String strongEtag(Response response) {
        var tags = response.headers("ETag");
        return tags.size() == 1 && isStrongEtag(tags.get(0)) ? tags.get(0) : null;
    }

    static boolean isStrongEtag(String value) {
        if (value == null || value.length() < 2 || value.charAt(0) != '\"' || value.charAt(value.length() - 1) != '\"') return false;
        for (int i = 1; i < value.length() - 1; i++) {
            if (value.charAt(i) <= ' ' || value.charAt(i) == '\"' || value.charAt(i) > 126) return false;
        }
        return true;
    }

    private static long contentSize(Response response) {
        if (response.code() == 200) return response.body().contentLength();
        String range = response.header("Content-Range", "");
        try {
            return Long.parseLong(range.substring(range.lastIndexOf('/') + 1));
        } catch (NumberFormatException invalid) {
            return -1;
        }
    }

    static Response openVersionedSuffix(Interceptor.Chain chain, Version version) throws IOException {
        Request request = chain.request();
        String range = request.header("Range");
        if (!request.url().toString().equals(version.uri()) || !version.etag().equals(request.header("If-Match"))
                || !version.etag().equals(request.header("If-Range")) || range == null
                || !unchanged(request.newBuilder().removeHeader("If-Match").removeHeader("If-Range").build(),
                        ProbeHolder.INSTANCE)) throw new IOException("unverified MP4 continuation request");
        Response response = chain.proceed(request);
        if (response.code() == 206 && version.etag().equals(strongEtag(response))
                && contentSize(response) == version.length() && response.header("Content-Encoding") == null
                && response.header("Icy-MetaInt") == null
                && NextEpisodePreload.validRange(range, response)) return response;
        response.close();
        throw new IOException("MP4 representation changed before continuation");
    }

    Response intercept(Interceptor.Chain chain) throws IOException {
        if (!unchanged(chain.request(), ProbeHolder.INSTANCE)) throw new IOException("foreground request differs");
        long requestedAt = SystemClock.elapsedRealtime();
        Response response = NextEpisodePreload.checkResponse(chain);
        long receivedAt = SystemClock.elapsedRealtime();
        long freshMs = freshnessMs(response, System.currentTimeMillis(), receivedAt - requestedAt);
        if (freshMs <= 0) {
            response.close();
            throw new IOException("next episode response is not fresh");
        }
        deadline.accumulateAndGet(receivedAt + freshMs, Math::min);
        recordVersion(response);
        return response;
    }

    long deadline() {
        long value = deadline.get();
        return value == Long.MAX_VALUE ? 0 : value;
    }

    static long freshnessMs(Response response, long wallTime, long responseDelayMs) {
        int maxAge = response.cacheControl().maxAgeSeconds();
        if (maxAge <= 0 || response.cacheControl().noCache()) return 0;
        var date = response.headers().getDate("Date");
        long age = date == null ? 0 : Math.max(0, wallTime - date.getTime());
        try {
            long reportedAge = Long.parseLong(response.header("Age", "0"));
            if (reportedAge < 0 || reportedAge > Integer.MAX_VALUE) return 0;
            long lifetimeMs = maxAge * 1000L;
            if (responseDelayMs >= lifetimeMs) return 0;
            long correctedAge = Math.max(age, reportedAge * 1000L + responseDelayMs);
            return Math.max(0, Math.min(MAX_FRESH_MS, lifetimeMs - correctedAge));
        } catch (NumberFormatException invalid) {
            return 0;
        }
    }
}
