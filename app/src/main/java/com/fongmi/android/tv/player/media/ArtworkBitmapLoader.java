package com.fongmi.android.tv.player.media;

import android.content.ContentResolver;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.net.Uri;

import androidx.annotation.NonNull;
import androidx.media3.common.util.BitmapLoader;
import androidx.media3.datasource.DataSourceBitmapLoader;
import androidx.media3.session.MediaSession;

import com.bumptech.glide.load.model.GlideUrl;
import com.fongmi.android.tv.utils.ImgUtil;
import com.fongmi.android.tv.utils.Task;
import com.fongmi.android.tv.utils.UrlUtil;
import com.github.catvod.net.OkHttp;
import com.google.common.io.ByteStreams;
import com.google.common.util.concurrent.Futures;
import com.google.common.util.concurrent.ListenableFuture;
import com.google.common.util.concurrent.MoreExecutors;
import com.google.common.util.concurrent.SettableFuture;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.Response;
import okhttp3.ResponseBody;

public final class ArtworkBitmapLoader implements BitmapLoader {

    static final long MAX_ARTWORK_BYTES = 16L * 1024 * 1024;

    interface CallFactory {
        Call newCall(String url, Map<String, String> headers);
    }

    private final BitmapLoader decoder;
    private final CallFactory callFactory;
    private final Context context;
    private final long maxArtworkBytes;

    public ArtworkBitmapLoader(Context context) {
        this(context, new DataSourceBitmapLoader.Builder(context)
                .setMaximumOutputDimension(MediaSession.getBitmapDimensionLimit(context) * 2 - 1)
                .build(), OkHttp::newCall, MAX_ARTWORK_BYTES);
    }

    ArtworkBitmapLoader(Context context, BitmapLoader decoder, CallFactory callFactory, long maxArtworkBytes) {
        this.context = context.getApplicationContext();
        this.decoder = Objects.requireNonNull(decoder);
        this.callFactory = Objects.requireNonNull(callFactory);
        this.maxArtworkBytes = maxArtworkBytes;
    }

    @Override
    public boolean supportsMimeType(@NonNull String mimeType) {
        return decoder.supportsMimeType(mimeType);
    }

    @NonNull
    @Override
    public ListenableFuture<Bitmap> decodeBitmap(@NonNull byte[] data) {
        return decoder.decodeBitmap(data);
    }

    @NonNull
    @Override
    public ListenableFuture<Bitmap> loadBitmap(@NonNull Uri uri) {
        try {
            if (ContentResolver.SCHEME_ANDROID_RESOURCE.equals(uri.getScheme()) && context.getPackageName().equals(uri.getAuthority())) {
                return Task.executor().submit(() -> loadResource(uri));
            }
            Object model = ImgUtil.getUrl(uri.toString());
            if (!(model instanceof GlideUrl url)) return decoder.loadBitmap(uri);
            String scheme = UrlUtil.scheme(url.toStringUrl());
            if (!"http".equals(scheme) && !"https".equals(scheme)) return decoder.loadBitmap(uri);
            return Futures.transformAsync(loadBytes(url), data -> decoder.decodeBitmap(Objects.requireNonNull(data)), MoreExecutors.directExecutor());
        } catch (RuntimeException error) {
            return Futures.immediateFailedFuture(error);
        }
    }

    private Bitmap loadResource(Uri uri) throws IOException {
        List<String> path = uri.getPathSegments();
        int id = path.size() == 1 ? Integer.parseInt(path.get(0)) : context.getResources().getIdentifier(path.get(1), path.get(0), uri.getAuthority());
        if (id == 0) throw new IOException("Missing artwork resource: " + uri);
        Drawable drawable = Objects.requireNonNull(context.getDrawable(id));
        int width = Math.max(1, drawable.getIntrinsicWidth());
        int height = Math.max(1, drawable.getIntrinsicHeight());
        float scale = Math.min(1, (MediaSession.getBitmapDimensionLimit(context) * 2 - 1f) / Math.max(width, height));
        Bitmap bitmap = Bitmap.createBitmap(Math.max(1, Math.round(width * scale)), Math.max(1, Math.round(height * scale)), Bitmap.Config.ARGB_8888);
        drawable.setBounds(0, 0, bitmap.getWidth(), bitmap.getHeight());
        drawable.draw(new Canvas(bitmap));
        return bitmap;
    }

    private ListenableFuture<byte[]> loadBytes(@NonNull GlideUrl url) {
        Call call = callFactory.newCall(url.toStringUrl(), url.getHeaders());
        SettableFuture<byte[]> future = SettableFuture.create();
        future.addListener(() -> {
            if (future.isCancelled()) call.cancel();
        }, MoreExecutors.directExecutor());
        call.enqueue(new ArtworkCallback(future, maxArtworkBytes));
        return future;
    }

    private static byte[] readBytes(@NonNull Response response, long limit) throws IOException {
        if (!response.isSuccessful()) throw new IOException("HTTP " + response.code() + " " + response.message());
        ResponseBody body = response.body();
        if (body == null) throw new IOException("Empty artwork");
        if (body.contentLength() > limit) throw new IOException("Artwork size limit exceeded");
        byte[] data = ByteStreams.toByteArray(ByteStreams.limit(body.byteStream(), limit + 1));
        if (data.length == 0) throw new IOException("Empty artwork");
        if (data.length > limit) throw new IOException("Artwork size limit exceeded");
        return data;
    }

    private record ArtworkCallback(SettableFuture<byte[]> future, long limit) implements Callback {

        @Override
        public void onFailure(@NonNull Call call, @NonNull IOException error) {
            future.setException(error);
        }

        @Override
        public void onResponse(@NonNull Call call, @NonNull Response response) {
            try (response) {
                if (!future.isCancelled()) future.set(readBytes(response, limit));
            } catch (IOException error) {
                future.setException(error);
            }
        }
    }
}
