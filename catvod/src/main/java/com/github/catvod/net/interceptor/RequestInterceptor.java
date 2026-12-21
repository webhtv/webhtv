package com.github.catvod.net.interceptor;

import androidx.annotation.NonNull;

import com.github.catvod.utils.Auth;

import java.io.IOException;
import java.util.concurrent.ConcurrentHashMap;

import okhttp3.HttpUrl;
import okhttp3.Interceptor;
import okhttp3.Request;
import okhttp3.Response;

public class RequestInterceptor implements Interceptor {

    private record Origin(String scheme, String host, int port) {
        static Origin of(HttpUrl url) { return new Origin(url.scheme(), url.host(), url.port()); }
    }

    private final ConcurrentHashMap<String, String> authMap;
    private final ConcurrentHashMap<Origin, String> originAuth = new ConcurrentHashMap<>();

    public RequestInterceptor() {
        authMap = new ConcurrentHashMap<>();
    }

    public void clear() {
        authMap.clear();
        originAuth.clear();
    }

    public Interceptor isolatedPlayback(HttpUrl episode) {
        var sessionAuth = new ConcurrentHashMap<Origin, String>();
        String initial = episode.queryParameter("auth");
        Origin episodeOrigin = Origin.of(episode);
        if (initial == null) initial = originAuth.get(episodeOrigin);
        if (initial != null) sessionAuth.put(episodeOrigin, initial);
        return chain -> {
            Request request = chain.request();
            HttpUrl url = request.url();
            Origin origin = Origin.of(url);
            String token = url.queryParameter("auth");
            if (token != null) sessionAuth.put(origin, token);
            else {
                token = sessionAuth.get(origin);
                if (token != null) request = request.newBuilder().url(url.newBuilder().addQueryParameter("auth", token).build()).build();
            }
            return chain.proceed(request);
        };
    }

    @NonNull
    @Override
    public Response intercept(@NonNull Chain chain) throws IOException {
        Request request = chain.request();
        if (request.tag(Auth.Context.class) != null) return chain.proceed(request);
        Request.Builder builder = request.newBuilder();
        HttpUrl url = request.url();
        checkAuth(url, builder);
        return chain.proceed(builder.build());
    }

    private void checkAuth(HttpUrl url, Request.Builder builder) {
        String host = url.host();
        String auth = url.queryParameter("auth");
        if (auth != null) {
            authMap.put(host, auth);
            originAuth.put(Origin.of(url), auth);
        } else {
            String inherited = authMap.get(host);
            if (inherited != null) builder.url(url.newBuilder().addQueryParameter("auth", inherited).build());
        }
    }
}
