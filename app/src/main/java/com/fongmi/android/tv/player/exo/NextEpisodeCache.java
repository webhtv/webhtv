package com.fongmi.android.tv.player.exo;

import android.net.Uri;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;

import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.datasource.DataSource;
import androidx.media3.datasource.DataSourceInputStream;
import androidx.media3.datasource.DataSpec;
import androidx.media3.datasource.TransferListener;
import androidx.media3.datasource.cache.Cache;
import androidx.media3.datasource.cache.CacheDataSource;
import androidx.media3.datasource.cache.CacheKeyFactory;
import androidx.media3.datasource.cache.CacheWriter;
import androidx.media3.exoplayer.hls.playlist.HlsMediaPlaylist;
import androidx.media3.exoplayer.hls.playlist.HlsPlaylistParser;
import androidx.media3.exoplayer.offline.DownloadHelper;
import androidx.media3.exoplayer.offline.DownloadRequest;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import okhttp3.HttpUrl;

/** One speculative cache write, never a playback source or a playlist item. */
final class NextEpisodeCache {
    private static final String PROCESS = java.util.UUID.randomUUID().toString();
    private static volatile Ready ready;

    record Ready(String identity, String key, long deadline, NextEpisodeRequest.Version version) {}

    static void publishReady(String identity, String key, long deadline) {
        publishReady(identity, key, deadline, null);
    }

    static void publishReady(String identity, String key, long deadline, NextEpisodeRequest.Version version) {
        if (deadline > SystemClock.elapsedRealtime()) ready = new Ready(identity, key, deadline, version);
    }

    static void discardReady() { ready = null; }

    static String readyKey(String identity, long now) {
        Ready current = ready(identity, now);
        return current == null ? null : current.key();
    }

    static Ready ready(String identity, long now) {
        Ready current = ready;
        return current != null && current.deadline() > now && current.identity().equals(identity) ? current : null;
    }

    private static final long STARTUP_MS = 5_000;
    private static final int MAX_BYTES = 2 * 1024 * 1024;

    private final CacheDataSource.Factory download;
    private final CacheDataSource.Factory lookup;
    private final DataSource.Factory upstream;
    private final BooleanSupplier allowed;
    private final CountDownLatch rangeReady = new CountDownLatch(1);
    private volatile boolean cancelled;
    private volatile DownloadRequest.ByteRange range;
    private int remaining = MAX_BYTES;
    private int openSources;
    private boolean written;

    NextEpisodeCache(Cache cache, DataSource.Factory factory, Map<String, String> headers) {
        this(cache, factory, headers, () -> true, null);
    }

    NextEpisodeCache(Cache cache, DataSource.Factory factory, Map<String, String> headers, BooleanSupplier allowed, String identity) {
        this.allowed = allowed;
        upstream = () -> new BudgetedSource(factory.createDataSource());
        download = new CacheDataSource.Factory().setCache(cache).setUpstreamDataSourceFactory(upstream)
                .setCacheKeyFactory(scopedKey(headers, identity));
        lookup = new CacheDataSource.Factory().setCache(cache).setUpstreamDataSourceFactory(upstream)
                .setCacheWriteDataSinkFactory(null).setCacheKeyFactory(MediaSourceFactory.cacheKeyFactory(headers));
    }

    static String identity(String content, String uri, String format) {
        return MediaSourceFactory.cacheNamespace(Map.of("Content", content, "Uri", uri,
                "Format", format == null ? "" : format, "Process", PROCESS));
    }

    static CacheKeyFactory scopedKey(Map<String, String> headers, String identity) {
        CacheKeyFactory ordinary = MediaSourceFactory.cacheKeyFactory(headers);
        return identity == null ? ordinary : spec -> "next-episode|" + identity + "|" + ordinary.buildCacheKey(spec);
    }

    void prefetch(MediaItem item, boolean hls) throws IOException, InterruptedException {
        try {
            Uri uri = Objects.requireNonNull(item.localConfiguration).uri;
            if (hls) prefetchHls(uri);
            else prefetchProgressive(item, uri);
        } finally {
            cancel();
            boolean interrupted = false;
            synchronized (this) {
                while (openSources != 0) {
                    try { wait(); } catch (InterruptedException ignored) { interrupted = true; }
                }
            }
            if (interrupted) Thread.currentThread().interrupt();
        }
    }

    void cancel() {
        cancelled = true;
        rangeReady.countDown();
    }

    private void prefetchProgressive(MediaItem item, Uri uri) throws IOException, InterruptedException {
        HandlerThread thread = new HandlerThread("next-episode-range");
        thread.start();
        Handler handler = new Handler(thread.getLooper());
        DownloadHelper[] helper = new DownloadHelper[1];
        handler.post(() -> {
            if (cancelled) return;
            try {
                helper[0] = new DownloadHelper.Factory().setDataSourceFactory(lookup).create(item);
                helper[0].prepare(new DownloadHelper.Callback() {
                    @Override public void onPrepared(DownloadHelper source, boolean tracksInfoAvailable) {
                        try {
                            range = source.getDownloadRequest(null, 0, STARTUP_MS).byteRange;
                        } catch (RuntimeException ignored) {
                            // Missing or unseekable startup range is not eligible.
                        } finally {
                            rangeReady.countDown();
                        }
                    }

                    @Override public void onPrepareError(DownloadHelper source, IOException error) {
                        rangeReady.countDown();
                    }
                });
            } catch (RuntimeException ignored) {
                rangeReady.countDown();
            }
        });
        try {
            if (!rangeReady.await(10, TimeUnit.SECONDS) || cancelled) return;
            DownloadRequest.ByteRange startup = range;
            if (startup == null || startup.offset < 0 || startup.length <= 0
                    || startup.length > MAX_BYTES || startup.offset > MAX_BYTES - startup.length) return;
            write(spec(uri, 0, startup.offset + startup.length).buildUpon()
                    .setHttpRequestHeaders(Map.of("Icy-MetaData", "1")).build());
        } finally {
            handler.post(() -> {
                if (helper[0] != null) helper[0].release();
                thread.quitSafely();
            });
            thread.join();
        }
    }

    private void prefetchHls(Uri uri) throws IOException {
        HlsMediaPlaylist vod;
        try (DataSourceInputStream manifest = new DataSourceInputStream(upstream.createDataSource(), spec(uri, 0, C.LENGTH_UNSET))) {
            manifest.open();
            if (!(new HlsPlaylistParser().parse(uri, manifest) instanceof HlsMediaPlaylist playlist)) return;
            vod = playlist;
        }
        if (!vod.hasEndTag || vod.playlistType != HlsMediaPlaylist.PLAYLIST_TYPE_VOD
                || vod.startOffsetUs != C.TIME_UNSET && vod.startOffsetUs != 0 || vod.protectionSchemes != null) return;
        var ranges = new LinkedHashMap<Uri, SegmentRange>();
        for (HlsMediaPlaylist.Segment segment : vod.segments) {
            if (segment.relativeStartTimeUs >= STARTUP_MS * 1000) break;
            if (segment.initializationSegment != null && !addSegment(uri, segment.initializationSegment, ranges)) return;
            if (!addSegment(uri, segment, ranges)) return;
        }
        for (SegmentRange segment : ranges.values()) write(spec(segment.uri(), segment.offset(), segment.length()));
    }

    private static boolean addSegment(Uri manifest, HlsMediaPlaylist.Segment segment, Map<Uri, SegmentRange> ranges) {
        if (segment.drmInitData != null || segment.fullSegmentEncryptionKeyUri != null || segment.hasGapTag) return false;
        HttpUrl parent = HttpUrl.parse(manifest.toString());
        HttpUrl child = parent == null ? null : parent.resolve(segment.url);
        if (child == null || !sameOrigin(parent, child)) return false;
        Uri uri = Uri.parse(child.toString());
        var range = new SegmentRange(uri, segment.byteRangeOffset, segment.byteRangeLength);
        // Never accumulate different response extents into the same speculative resource key.
        SegmentRange existing = ranges.putIfAbsent(uri, range);
        return existing == null || existing.equals(range);
    }

    private static boolean sameOrigin(HttpUrl a, HttpUrl b) {
        return a.scheme().equals(b.scheme()) && a.host().equals(b.host()) && a.port() == b.port()
                && b.username().isEmpty() && b.password().isEmpty();
    }

    private record SegmentRange(Uri uri, long offset, long length) {}

    private static DataSpec spec(Uri uri, long offset, long length) {
        return new DataSpec.Builder().setUri(uri).setPosition(offset).setLength(length).build();
    }

    boolean hasWrittenData() { return written; }

    private void write(DataSpec spec) throws IOException {
        checkRunning();
        new CacheWriter(download.createDataSource(), spec, null, (length, cached, added) -> {
            if (added > 0) written = true;
        }).cache();
    }

    private void checkRunning() throws InterruptedIOException {
        if (cancelled) throw new InterruptedIOException("next episode prefetch cancelled");
    }

    private final class BudgetedSource implements DataSource {
        private final DataSource delegate;
        private boolean opened;

        BudgetedSource(DataSource delegate) { this.delegate = delegate; }

        @Override public long open(DataSpec spec) throws IOException {
            synchronized (NextEpisodeCache.this) {
                checkRunning();
                if (remaining == 0) throw new InterruptedIOException("next episode payload budget exhausted");
                openSources++;
                opened = true;
            }
            try {
                if (!allowed.getAsBoolean()) throw new InterruptedIOException("next episode prefetch suppressed");
                long length = delegate.open(spec);
                if (!spec.uri.equals(delegate.getUri())) throw new IOException("next episode response changed URL");
                checkRunning();
                return length;
            } catch (IOException | RuntimeException failure) {
                try { close(); } catch (IOException closeError) { failure.addSuppressed(closeError); }
                throw failure;
            }
        }

        @Override public int read(byte[] bytes, int offset, int length) throws IOException {
            if (length == 0) return 0;
            int reserved;
            synchronized (NextEpisodeCache.this) {
                checkRunning();
                reserved = Math.min(remaining, length);
                if (reserved == 0) throw new InterruptedIOException("next episode payload budget exhausted");
                remaining -= reserved;
            }
            int actual = 0;
            try {
                actual = delegate.read(bytes, offset, reserved);
                checkRunning();
                return actual;
            } finally {
                synchronized (NextEpisodeCache.this) { remaining += reserved - Math.max(0, actual); }
            }
        }

        @Override public void close() throws IOException {
            if (!opened) return;
            try {
                delegate.close();
            } finally {
                synchronized (NextEpisodeCache.this) {
                    opened = false;
                    openSources--;
                    NextEpisodeCache.this.notifyAll();
                }
            }
        }

        @Override public void addTransferListener(TransferListener listener) { delegate.addTransferListener(listener); }
        @Override public Uri getUri() { return delegate.getUri(); }
        @Override public Map<String, List<String>> getResponseHeaders() { return delegate.getResponseHeaders(); }
    }
}
