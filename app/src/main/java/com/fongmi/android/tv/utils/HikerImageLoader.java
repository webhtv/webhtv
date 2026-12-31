package com.fongmi.android.tv.utils;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.bumptech.glide.Priority;
import com.bumptech.glide.load.DataSource;
import com.bumptech.glide.load.data.DataFetcher;
import com.bumptech.glide.load.model.ModelLoader;
import com.bumptech.glide.load.model.ModelLoaderFactory;
import com.bumptech.glide.load.model.MultiModelLoaderFactory;
import com.fongmi.hiker.service.parser.JSEngine;
import com.github.catvod.crawler.SpiderDebug;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/**
 * 海阔规则图片下载器：先按规则头取原始字节，再按 {@code @js=} 脚本解出真实图片流。
 *
 * <p>下载复用项目自己的 OkHttp（与 {@link PictureModelLoader} 同一份客户端，图床认它），
 * 缓存/解码/线程仍交给 Glide。脚本执行失败时回落原始字节并记日志——宁可显示错图，
 * 也不能把整条列表的图片位变成空白而无从排查。
 */
public final class HikerImageLoader implements ModelLoader<HikerImageModel, HikerImageBytes> {

    private static final String TAG = "hiker";
    private static final long TIMEOUT_SEC = 30;

    private static final OkHttpClient CLIENT = com.github.catvod.net.OkHttp.player().newBuilder()
            .connectTimeout(TIMEOUT_SEC, TimeUnit.SECONDS)
            .readTimeout(TIMEOUT_SEC, TimeUnit.SECONDS)
            .followRedirects(true)
            .retryOnConnectionFailure(true)
            .build();

    @Nullable
    @Override
    public LoadData<HikerImageBytes> buildLoadData(@NonNull HikerImageModel model, int width, int height,
                                                  @NonNull com.bumptech.glide.load.Options options) {
        return new LoadData<>(new CacheKey(model.toString()), new Fetcher(model));
    }

    /** 磁盘缓存键：地址 + 脚本摘要，换脚本就是另一张图。 */
    private static final class CacheKey implements com.bumptech.glide.load.Key {

        private final String key;

        private CacheKey(String key) {
            this.key = key;
        }

        @Override
        public void updateDiskCacheKey(@NonNull java.security.MessageDigest messageDigest) {
            messageDigest.update(key.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof CacheKey && key.equals(((CacheKey) o).key);
        }

        @Override
        public int hashCode() {
            return key.hashCode();
        }
    }

    @Override
    public boolean handles(@NonNull HikerImageModel model) {
        return !model.getUrl().isEmpty();
    }

    private static final class Fetcher implements DataFetcher<HikerImageBytes> {

        private final HikerImageModel model;

        private Fetcher(HikerImageModel model) {
            this.model = model;
        }

        @Override
        public void loadData(@NonNull Priority priority, @NonNull DataCallback<? super HikerImageBytes> callback) {
            long start = System.currentTimeMillis();
            SpiderDebug.log(TAG, "图片取证 开始 url=%s 头=%s js=%d", HikerImageLoader.clip(model.getUrl()),
                    model.getHeaders().keySet(), model.getJs() == null ? 0 : model.getJs().length());
            byte[] raw = download();
            if (raw == null) {
                SpiderDebug.log(TAG, "hiker 图片下载失败 url=%s cost=%dms", HikerImageLoader.clip(model.getUrl()), System.currentTimeMillis() - start);
                callback.onLoadFailed(new IOException("hiker image failed"));
                return;
            }
            byte[] result;
            if (model.getJs().isEmpty()) {
                result = raw;
            } else {
                InputStream decoded = null;
                try {
                    // 手册：脚本拿 InputStream、返回 InputStream；也容许返回 byte[]/字符串
                    Object out = JSEngine.getInstance().decodeImage(model.getJs(), new ByteArrayInputStream(raw), model.getHeaders());
                    if (out instanceof InputStream) decoded = (InputStream) out;
                    else if (out instanceof byte[]) decoded = new ByteArrayInputStream((byte[]) out);
                    else if (out instanceof CharSequence) decoded = new ByteArrayInputStream(out.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    else SpiderDebug.log(TAG, "hiker 图片 @js 返回类型不认识 type=%s，回落原始字节", out == null ? "null" : out.getClass().getName());
                } catch (Throwable e) {
                    SpiderDebug.log(TAG, "hiker 图片 @js 解密异常，回落原始字节 url=%s err=%s", HikerImageLoader.clip(model.getUrl()), e.toString());
                }
                result = decoded == null ? raw : readAll(decoded, raw);
            }
            // 密文长度和明文长度分开记：只记密文长度时，「解密成功但解出来是空流」看不出来
            SpiderDebug.log(TAG, "hiker 图片 url=%s 密文=%dB 明文=%dB 头=%s js=%d cost=%dms", HikerImageLoader.clip(model.getUrl()),
                    raw.length, result.length, magic(result), model.getJs().length(), System.currentTimeMillis() - start);
            // 交出去的是「解完密的字节」这种专用数据类型，解码交给 HikerImageBitmapDecoder，
            // 不再让 Glide 的通用 InputStream/ByteBuffer 解码链（ImageDecoder、VideoDecoder/MMR）参与。
            callback.onDataReady(new HikerImageBytes(result, magic(result), raw.length));
        }

        private static byte[] readAll(InputStream stream, byte[] fallback) {
            try {
                java.io.ByteArrayOutputStream buffer = new java.io.ByteArrayOutputStream(Math.max(64, stream.available()));
                byte[] chunk = new byte[8192];
                int n;
                while ((n = stream.read(chunk)) > 0) buffer.write(chunk, 0, n);
                return buffer.size() == 0 ? fallback : buffer.toByteArray();
            } catch (Throwable e) {
                SpiderDebug.log(TAG, "hiker 图片解密结果读取异常，回落原始字节 err=%s", e.toString());
                return fallback;
            }
        }

        private static String magic(byte[] bytes) {
            return HikerImageBytes.magicOf(bytes);
        }

        private byte[] download() {
            Request.Builder builder;
            try {
                builder = new Request.Builder().url(model.getUrl());
            } catch (Throwable e) {
                SpiderDebug.log(TAG, "hiker 图片地址非法 url=%s err=%s", model.getUrl(), e.toString());
                return null;
            }
            for (Map.Entry<String, String> entry : model.getHeaders().entrySet()) {
                try {
                    builder.header(entry.getKey(), entry.getValue());
                } catch (Throwable e) {
                    SpiderDebug.log(TAG, "hiker 图片头被忽略 key=%s err=%s", entry.getKey(), e.toString());
                }
            }
            Response response = null;
            try {
                response = CLIENT.newCall(builder.build()).execute();
                if (!response.isSuccessful() || response.body() == null) {
                    SpiderDebug.log(TAG, "hiker 图片响应异常 url=%s code=%d", model.getUrl(), response.code());
                    return null;
                }
                return response.body().bytes();
            } catch (Throwable e) {
                SpiderDebug.log(TAG, "hiker 图片请求异常 url=%s err=%s", model.getUrl(), e.toString());
                return null;
            } finally {
                if (response != null) response.close();
            }
        }

        @Override
        public void cleanup() {
        }

        @Override
        public void cancel() {
        }

        @NonNull
        @Override
        public Class<HikerImageBytes> getDataClass() {
            return HikerImageBytes.class;
        }

        @NonNull
        @Override
        public DataSource getDataSource() {
            return DataSource.REMOTE;
        }
    }

    /** 日志里只留地址主体：规则图的地址后面还挂着整段 {@code @js=} 脚本。 */
    static String clip(String url) {
        if (url == null) return "null";
        return url.length() > 120 ? url.substring(0, 120) + "…" : url;
    }

    public static final class Factory implements ModelLoaderFactory<HikerImageModel, HikerImageBytes> {
        @NonNull
        @Override
        public ModelLoader<HikerImageModel, HikerImageBytes> build(@NonNull MultiModelLoaderFactory multiFactory) {
            return new HikerImageLoader();
        }

        @Override
        public void teardown() {
        }
    }
}
