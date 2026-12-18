package com.fongmi.android.tv.player.extractor;

import android.net.Uri;

import com.fongmi.android.tv.bean.Result;
import com.github.catvod.Init;
import com.github.catvod.net.OkHttp;
import com.github.catvod.utils.Auth;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import okhttp3.Call;
import okhttp3.Headers;
import okhttp3.HttpUrl;
import okhttp3.Request;
import okhttp3.Response;

final class ThunderDownload {
    private static final int LIMIT = 16 * 1024 * 1024;

    // The destination lives in a fresh private directory and is only passed to the SDK on success.
    static void copy(String url, Result result, File target, Thunder.Request owner) throws Exception {
        Uri uri = Uri.parse(url);
        HttpUrl http = HttpUrl.parse(url);
        if (http != null) {
            download(http, result, target, owner);
        } else if ("content".equalsIgnoreCase(uri.getScheme())) {
            try (InputStream input = Init.context().getContentResolver().openInputStream(uri)) {
                write(input, target, owner);
            }
        } else {
            String path = uri.getScheme() == null ? url : uri.getPath();
            if (path == null || !new File(path).isAbsolute() || !new File(path).isFile())
                throw new IOException("Unavailable torrent");
            try (InputStream input = new FileInputStream(path)) {
                write(input, target, owner);
            }
        }
    }

    private static void download(HttpUrl origin, Result result, File target, Thunder.Request owner) throws Exception {
        Map<String, String> headers = result.getHeader();
        Auth.Context auth = Auth.Context.forPlayback(origin, Auth.authorization(headers), result.getAuth());
        Request request = new Request.Builder().url(origin).headers(Headers.of(Auth.withoutAuthorization(headers)))
                .removeHeader("Proxy-Authorization").removeHeader("Host").tag(Auth.Context.class, auth).build();
        // The shared redirector retains arbitrary headers (including Cookie) across origins.
        var client = OkHttp.noRedirect();
        for (int hop = 0; hop <= 10; hop++) {
            Call call = client.newCall(auth.prepare(request));
            call.timeout().timeout(owner.remaining(), TimeUnit.NANOSECONDS);
            owner.attach(call);
            try (Response response = call.execute()) {
                Request challenge = auth.challenge(response);
                if (challenge != null) {
                    request = challenge;
                    continue;
                }
                if (response.isRedirect()) {
                    String location = response.header("Location");
                    HttpUrl next = location == null ? null : request.url().resolve(location);
                    if (next == null || next.uri().getUserInfo() != null && !sameOrigin(origin, next)
                            || (request.url().isHttps() && !next.isHttps())) throw new IOException("Unsafe torrent redirect");
                    if (sameOrigin(request.url(), next)) {
                        request = auth.redirect(request.newBuilder().url(next).build());
                    } else {
                        auth = Auth.Context.NONE;
                        request = new Request.Builder().url(next).tag(Auth.Context.class, auth).build();
                    }
                    continue;
                }
                if (response.code() != 200 || response.body() == null || response.body().contentLength() > LIMIT)
                    throw new IOException("Invalid torrent response: " + response.code());
                write(response.body().byteStream(), target, owner);
                return;
            } finally {
                owner.detach();
            }
        }
        throw new IOException("Too many torrent redirects");
    }

    private static boolean sameOrigin(HttpUrl a, HttpUrl b) {
        return a.scheme().equals(b.scheme()) && a.host().equals(b.host()) && a.port() == b.port();
    }

    private static void write(InputStream input, File target, Thunder.Request owner) throws Exception {
        if (input == null) throw new IOException("Missing torrent data");
        try (FileOutputStream output = new FileOutputStream(target)) {
            byte[] buffer = new byte[16384];
            int total = 0;
            for (int count; (count = input.read(buffer)) != -1; ) {
                owner.remaining();
                if ((total += count) > LIMIT) throw new IOException("Torrent too large");
                output.write(buffer, 0, count);
            }
            if (total == 0) throw new IOException("Empty torrent");
        }
    }
}
