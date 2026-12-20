package com.fongmi.android.tv.utils;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.bumptech.glide.Priority;
import com.bumptech.glide.load.DataSource;
import com.bumptech.glide.load.data.DataFetcher;
import com.bumptech.glide.load.model.ModelLoader;
import com.bumptech.glide.load.model.ModelLoaderFactory;
import com.bumptech.glide.load.model.MultiModelLoaderFactory;
import com.github.catvod.crawler.SpiderDebug;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import okhttp3.Call;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/**
 * {@link PictureModel} 的下载器：网络交给我们，缓存/解码交给 Glide。
 *
 * <p>客户端沿用播放器那份 OkHttp（自带 DoH 解析与代理规则），协议交给 ALPN 协商（与浏览器
 * 一致，能上 HTTP/2 就上）；取图先按浏览器的方式一条请求顺序读到底，只有收不满/报错时才退到
 * 64KB 分段并发补齐。
 */
public final class PictureModelLoader implements ModelLoader<PictureModel, InputStream> {

    private static final int CONNECT_TIMEOUT = 10_000;
    private static final int READ_TIMEOUT = 30_000;
    private static final int CHUNK_BYTES = 64 * 1024;
    private static final int CHUNK_TIMEOUT = 20_000;
    private static final int FAIL_FAST_MS = 15_000;
    private static final int MAX_BYTES = 48 * 1024 * 1024;

    private static final OkHttpClient CLIENT = com.github.catvod.net.OkHttp.player().newBuilder()
            .connectTimeout(CONNECT_TIMEOUT, TimeUnit.MILLISECONDS)
            .readTimeout(READ_TIMEOUT, TimeUnit.MILLISECONDS)
            .callTimeout(READ_TIMEOUT + CONNECT_TIMEOUT, TimeUnit.MILLISECONDS)
            .followRedirects(true)
            .retryOnConnectionFailure(true)
            .eventListener(Timing.EVENTS)
            .build();

    private static final ExecutorService CHUNKS = Executors.newFixedThreadPool(5);

    @Nullable
    @Override
    public LoadData<InputStream> buildLoadData(@NonNull PictureModel model, int width, int height, @NonNull com.bumptech.glide.load.Options options) {
        return new LoadData<>(new ObjectKey(model), new Fetcher(model));
    }

    @Override
    public boolean handles(@NonNull PictureModel model) {
        return !model.getUrl().isEmpty();
    }

    /** 缓存键：直接用地址，小窗/全屏尺寸不同也共用同一份下载结果。 */
    private static final class ObjectKey implements com.bumptech.glide.load.Key {

        private final PictureModel model;

        private ObjectKey(PictureModel model) {
            this.model = model;
        }

        @Override
        public void updateDiskCacheKey(@NonNull java.security.MessageDigest messageDigest) {
            messageDigest.update(model.getUrl().getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof ObjectKey && model.getUrl().equals(((ObjectKey) o).model.getUrl());
        }

        @Override
        public int hashCode() {
            return model.getUrl().hashCode();
        }
    }

    private static final class Fetcher implements DataFetcher<InputStream> {

        private final PictureModel model;
        private volatile Call call;

        private Fetcher(PictureModel model) {
            this.model = model;
        }

        @Override
        public void loadData(@NonNull Priority priority, @NonNull com.bumptech.glide.load.data.DataFetcher.DataCallback<? super InputStream> callback) {
            long start = System.currentTimeMillis();
            // 先照浏览器的做法：一条请求、顺序读到底。之前一上来就 64KB×5 并发分段，
            // 对不认识 Range 或按连接限速的图床反而更慢（多连接互相抢带宽、每段各自 TTFB）。
            byte[] data = streamed();
            long streamedCost = System.currentTimeMillis() - start;
            // 只有「快速失败」（拒绝、被截断、空包）才值得并发分段补；真慢（等首字节十几秒）
            // 再分段只会把时间叠加，所以直接带上 Referer/UA 整段重试一次。
            if (data == null && streamedCost <= FAIL_FAST_MS) data = fetchChunked();
            if (data == null) data = single(true);
            if (data == null) {
                SpiderDebug.log("picture", "image failed url=%s streamed=%dms", model.getUrl(), streamedCost);
                callback.onLoadFailed(new IOException("picture failed"));
                return;
            }
            callback.onDataReady(new ByteArrayInputStream(data));
        }

        /**
         * 顺序流式下载（与浏览器一致）：一条 GET、边收边攒。
         *
         * <p>首字节与总耗时分开打点，能直接看出慢在「等首字节」还是「传太慢」；
         * 收不满（长度对不上）也算失败，交给分段/重试补齐。
         */
        private byte[] streamed() {
            long start = System.currentTimeMillis();
            Response response = null;
            long firstByte = 0;
            try {
                Call newCall = CLIENT.newCall(build(model, false, null));
                call = newCall;
                response = newCall.execute();
                if (!response.isSuccessful() || response.body() == null) return null;
                long declared = response.body().contentLength();
                InputStream in = response.body().byteStream();
                ByteArrayOutputStream out = new ByteArrayOutputStream(declared > 0 && declared < MAX_BYTES ? (int) declared : 8192);
                byte[] buffer = new byte[16 * 1024];
                int read;
                while ((read = in.read(buffer)) != -1) {
                    if (firstByte == 0) firstByte = System.currentTimeMillis() - start;
                    out.write(buffer, 0, read);
                    if (out.size() > MAX_BYTES) throw new IOException("too-large");
                }
                long cost = System.currentTimeMillis() - start;
                byte[] data = out.toByteArray();
                if (data.length < 1024) return null;
                if (declared > 0 && data.length < declared) {
                    SpiderDebug.log("picture", "image stream truncated url=%s got=%d want=%d ms=%d", model.getUrl(), data.length, declared, cost);
                    return null;
                }
                SpiderDebug.log("picture", "image stream url=%s bytes=%d first=%dms ms=%d proto=%s", model.getUrl(), data.length, firstByte, cost, response.protocol());
                return data;
            } catch (Throwable e) {
                SpiderDebug.log("picture", "image stream fail url=%s reason=%s ms=%d", model.getUrl(), e.getClass().getSimpleName() + ":" + e.getMessage(), System.currentTimeMillis() - start);
                return null;
            } finally {
                if (response != null) {
                    try {
                        response.close();
                    } catch (Throwable ignored) {
                    }
                }
            }
        }

        @Override
        public void cleanup() {
        }

        @Override
        public void cancel() {
            try {
                Call current = call;
                if (current != null) current.cancel();
            } catch (Throwable ignored) {
            }
        }

        @NonNull
        @Override
        public Class<InputStream> getDataClass() {
            return InputStream.class;
        }

        @NonNull
        @Override
        public DataSource getDataSource() {
            return DataSource.REMOTE;
        }

        private byte[] single(boolean retryHeaders) {
            long start = System.currentTimeMillis();
            try {
                byte[] data = execute(build(model, retryHeaders, null));
                if (data != null) SpiderDebug.log("picture", "image ok url=%s bytes=%d ms=%d", model.getUrl(), data.length, System.currentTimeMillis() - start);
                return data;
            } catch (Throwable e) {
                SpiderDebug.log("picture", "image fail url=%s reason=%s ms=%d", model.getUrl(), e.getClass().getSimpleName() + ":" + e.getMessage(), System.currentTimeMillis() - start);
                return null;
            }
        }

        private byte[] fetchChunked() {
            try {
                byte[] head;
                long total;
                Response response = null;
                try {
                    response = executeResponse(build(model, false, "bytes=0-" + (CHUNK_BYTES - 1)));
                    if (response == null || response.body() == null) return null;
                    if (response.code() == 200) {
                        byte[] whole = readAll(response.body().byteStream());
                        return whole.length < 1024 ? null : whole;
                    }
                    if (response.code() != 206) return null;
                    total = parseTotal(response.header("Content-Range"));
                    head = readAll(response.body().byteStream());
                } finally {
                    if (response != null) response.close();
                }
                if (total <= 0 || total > MAX_BYTES) return null;
                if (head.length >= total) return head;
                int count = (int) ((total - head.length + CHUNK_BYTES - 1) / CHUNK_BYTES);
                if (count <= 0 || count > 12) return null;
                final byte[][] parts = new byte[count][];
                List<Future<?>> futures = new java.util.ArrayList<>();
                for (int i = 0; i < count; i++) {
                    final long from = head.length + (long) i * CHUNK_BYTES;
                    final long to = Math.min(from + CHUNK_BYTES - 1, total - 1);
                    final int slot = i;
                    futures.add(CHUNKS.submit(() -> parts[slot] = range(from, to)));
                }
                for (Future<?> future : futures) {
                    try {
                        future.get(CHUNK_TIMEOUT, TimeUnit.MILLISECONDS);
                    } catch (Throwable ignored) {
                    }
                }
                ByteArrayOutputStream out = new ByteArrayOutputStream((int) Math.min(total, MAX_BYTES));
                out.write(head);
                for (byte[] part : parts) {
                    if (part == null) return null;
                    out.write(part);
                }
                byte[] data = out.toByteArray();
                if (data.length < total) return null;
                SpiderDebug.log("picture", "image chunked=%d len=%d url=%s", count, data.length, model.getUrl());
                return data;
            } catch (Throwable e) {
                SpiderDebug.log("picture", "image chunked failed url=%s reason=%s", model.getUrl(), e.getClass().getSimpleName());
                return null;
            }
        }

        private byte[] range(long from, long to) {
            try {
                return execute(build(model, false, "bytes=" + from + "-" + to));
            } catch (Throwable e) {
                return null;
            }
        }

        private byte[] execute(Request request) throws IOException {
            Response response = executeResponse(request);
            if (response == null) return null;
            try {
                if (!response.isSuccessful() || response.body() == null) return null;
                byte[] data = readAll(response.body().byteStream());
                return data.length < 1024 ? null : data;
            } finally {
                response.close();
            }
        }

        @Nullable
        private Response executeResponse(Request request) throws IOException {
            Call newCall = CLIENT.newCall(request);
            call = newCall;
            return newCall.execute();
        }
    }

    private static Request build(PictureModel model, boolean retryHeaders, String range) {
        Request.Builder builder = new Request.Builder().url(model.getUrl()).get()
                .header("Accept", "image/avif,image/webp,image/*,*/*;q=0.8");
        for (Map.Entry<String, String> entry : model.getHeaders().entrySet()) {
            try {
                builder.header(entry.getKey(), entry.getValue());
            } catch (Throwable ignored) {
            }
        }
        if (retryHeaders) {
            builder.header("Referer", originOf(model.getUrl()));
            builder.header("User-Agent", "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36");
        }
        if (range != null) builder.header("Range", range);
        return builder.build();
    }

    private static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int read;
        while ((read = in.read(buffer)) != -1) {
            out.write(buffer, 0, read);
            if (out.size() > MAX_BYTES) throw new IOException("too-large");
        }
        return out.toByteArray();
    }

    private static long parseTotal(String contentRange) {
        if (contentRange == null) return -1;
        int slash = contentRange.lastIndexOf('/');
        if (slash < 0) return -1;
        try {
            return Long.parseLong(contentRange.substring(slash + 1).trim());
        } catch (Throwable e) {
            return -1;
        }
    }

    private static String originOf(String url) {
        try {
            int scheme = url.indexOf("://");
            int start = scheme < 0 ? 0 : scheme + 3;
            int end = url.indexOf('/', start);
            return end < 0 ? url : url.substring(0, end) + "/";
        } catch (Throwable ignore) {
            return url;
        }
    }

    /** 网络计时：dns / connect / tls / 首字节 / 总耗时 + 远端地址。 */
    private static final class Timing extends okhttp3.EventListener {

        private static final Map<Call, long[]> STARTS = new java.util.concurrent.ConcurrentHashMap<>();
        private static final Map<Call, String> ADDRS = new java.util.concurrent.ConcurrentHashMap<>();
        static final Timing EVENTS = new Timing();

        private static void mark(Call call, int slot) {
            long[] times = STARTS.get(call);
            if (times == null) return;
            synchronized (times) {
                if (times[slot] == 0) times[slot] = System.currentTimeMillis();
            }
        }

        private void report(Call call, IOException error) {
            long[] times = STARTS.remove(call);
            if (times == null) return;
            long dns = cost(times, 1);
            long connect = cost(times, 2);
            long tls = cost(times, 3);
            long headers = cost(times, 4);
            long all = System.currentTimeMillis() - times[0];
            String addr = ADDRS.remove(call);
            if (error == null) {
                SpiderDebug.log("picture", "net call host=%s dns=%d connect=%d tls=%d headers=%d all=%d addr=%s",
                        call.request().url().host(), dns, connect, tls, headers, all, addr);
            } else {
                SpiderDebug.log("picture", "net failed host=%s dns=%d connect=%d tls=%d headers=%d all=%d addr=%s reason=%s",
                        call.request().url().host(), dns, connect, tls, headers, all, addr, error.getClass().getSimpleName());
            }
        }

        private static long cost(long[] times, int slot) {
            long value;
            synchronized (times) {
                value = times[slot];
            }
            return value == 0 ? -1 : value - times[0];
        }

        @Override
        public void callStart(Call call) {
            STARTS.put(call, new long[]{System.currentTimeMillis(), 0, 0, 0, 0});
        }

        @Override
        public void dnsEnd(Call call, String domainName, List<java.net.InetAddress> inetAddressList) {
            mark(call, 1);
        }

        @Override
        public void connectEnd(Call call, java.net.InetSocketAddress socketAddress, java.net.Proxy proxy, okhttp3.Protocol protocol) {
            mark(call, 2);
            try {
                ADDRS.put(call, (socketAddress == null ? "?" : String.valueOf(socketAddress.getAddress())) + "/" + protocol);
            } catch (Throwable ignored) {
            }
        }

        @Override
        public void secureConnectEnd(Call call, okhttp3.Handshake handshake) {
            mark(call, 3);
        }

        @Override
        public void responseHeadersStart(Call call) {
            mark(call, 4);
        }

        @Override
        public void callEnd(Call call) {
            report(call, null);
        }

        @Override
        public void callFailed(Call call, IOException e) {
            report(call, e);
        }
    }

    public static final class Factory implements ModelLoaderFactory<PictureModel, InputStream> {

        @NonNull
        @Override
        public ModelLoader<PictureModel, InputStream> build(@NonNull MultiModelLoaderFactory multiFactory) {
            return new PictureModelLoader();
        }

        @Override
        public void teardown() {
        }
    }
}
