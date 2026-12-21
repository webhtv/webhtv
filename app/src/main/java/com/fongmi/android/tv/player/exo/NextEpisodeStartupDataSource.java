package com.fongmi.android.tv.player.exo;

import android.net.Uri;

import androidx.annotation.Nullable;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.datasource.ByteArrayDataSource;
import androidx.media3.datasource.DataSource;
import androidx.media3.datasource.DataSourceException;
import androidx.media3.datasource.DataSpec;
import androidx.media3.datasource.TransferListener;
import androidx.media3.datasource.cache.Cache;
import androidx.media3.datasource.cache.CacheDataSource;
import androidx.media3.datasource.cache.CacheKeyFactory;
import androidx.media3.datasource.cache.ContentMetadata;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Never splices a speculative prefix into a new network representation. */
final class NextEpisodeStartupDataSource implements DataSource {
    private static final int MAX_BYTES = 2 * 1024 * 1024;

    private final Cache cache;
    private final DataSource.Factory ordinary;
    private final Map<String, String> headers;
    private final MediaItem item;
    private final List<TransferListener> listeners = new ArrayList<>();
    private DataSource active;
    private NextEpisodeRequest.Version adopted;
    private byte[] prefix;
    private int prefixPosition;

    NextEpisodeStartupDataSource(Cache cache, DataSource.Factory ordinary, Map<String, String> headers, MediaItem item) {
        this.cache = cache;
        this.ordinary = ordinary;
        this.headers = headers;
        this.item = item;
    }

    @Override public long open(DataSpec spec) throws IOException {
        if (adopted != null) return openContinuation(spec, adopted);
        if (spec.httpMethod == DataSpec.HTTP_METHOD_GET && spec.httpBody == null && supportedHeaders(spec, null)
                && cache.getCachedLength(CacheKeyFactory.DEFAULT.buildCacheKey(spec), spec.position, 1) <= 0) {
            long warmLength = tryOpenWarm(spec);
            if (warmLength != C.LENGTH_UNSET) return warmLength;
        }
        active = ordinary.createDataSource();
        listeners.forEach(active::addTransferListener);
        return active.open(spec);
    }

    private long tryOpenWarm(DataSpec spec) throws IOException {
        var local = item.localConfiguration;
        if (local == null) return C.LENGTH_UNSET;
        String parent = local.uri.toString();
        String identity = NextEpisodeCache.identity(item.mediaId, parent, local.mimeType);
        NextEpisodeCache.Ready ready = current(identity);
        if (ready == null || !NextEpisodeRequest.unchanged(parent, headers)
                || !local.uri.equals(spec.uri) && !NextEpisodeRequest.unchanged(spec.uri.toString(), headers)) return C.LENGTH_UNSET;
        String key = NextEpisodeCache.scopedKey(headers, ready.key()).buildCacheKey(spec);
        boolean hls = androidx.media3.common.util.Util.inferContentTypeForUriAndMimeType(local.uri, local.mimeType) == C.CONTENT_TYPE_HLS;
        if (hls) {
            if (!spec.httpRequestHeaders.isEmpty()) return C.LENGTH_UNSET;
            long storedLength = ContentMetadata.getContentLength(cache.getContentMetadata(key));
            long length = spec.length == C.LENGTH_UNSET ? storedLength - spec.position : spec.length;
            byte[] warm = readWarm(spec, key, length);
            if (warm == null || current(identity) != ready) return C.LENGTH_UNSET;
            active = new ByteArrayDataSource(warm);
            listeners.forEach(active::addTransferListener);
            return active.open(new DataSpec.Builder().setUri(spec.uri).build());
        }
        NextEpisodeRequest.Version version = ready.version();
        if (version == null || spec.position != 0 || spec.length != C.LENGTH_UNSET
                || !version.uri().equals(spec.uri.toString())) return C.LENGTH_UNSET;
        long prefixLength = cache.getCachedLength(key, 0, Math.min(MAX_BYTES, version.length() - 1));
        byte[] warm = readWarm(spec, key, prefixLength);
        if (warm == null || current(identity) != ready) return C.LENGTH_UNSET;
        try {
            long remaining = openContinuation(spec.subrange(prefixLength), version);
            if (remaining != version.length() - prefixLength || current(identity) != ready) {
                close();
                return C.LENGTH_UNSET;
            }
            prefix = warm;
            adopted = version;
            return version.length();
        } catch (IOException rejected) {
            try { close(); } catch (IOException ignored) { }
            return C.LENGTH_UNSET;
        }
    }

    private long openContinuation(DataSpec spec, NextEpisodeRequest.Version version) throws IOException {
        if (!version.uri().equals(spec.uri.toString()) || spec.httpMethod != DataSpec.HTTP_METHOD_GET
                || spec.httpBody != null || !supportedHeaders(spec, version)) {
            throw new IOException("MP4 continuation is not a range of the verified representation");
        }
        if (spec.position > version.length()) {
            throw new DataSourceException(PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE);
        }
        if (spec.position == version.length()) {
            active = new ByteArrayDataSource(new byte[1]);
            listeners.forEach(active::addTransferListener);
            return active.open(new DataSpec.Builder().setUri(spec.uri).setPosition(1).build());
        }
        active = MediaSourceFactory.versionedContinuation(headers, version).createDataSource();
        listeners.forEach(active::addTransferListener);
        long available = version.length() - spec.position;
        long length = spec.length == C.LENGTH_UNSET ? available : Math.min(available, spec.length);
        Map<String, String> conditional = new java.util.HashMap<>();
        for (var header : spec.httpRequestHeaders.entrySet()) {
            if (header.getKey().equalsIgnoreCase("Icy-MetaData")) conditional.put("Icy-MetaData", header.getValue());
        }
        conditional.put("If-Match", version.etag());
        conditional.put("If-Range", version.etag());
        return active.open(spec.buildUpon().setLength(length).setHttpRequestHeaders(conditional).build());
    }

    private static boolean supportedHeaders(DataSpec spec, @Nullable NextEpisodeRequest.Version version) {
        for (var header : spec.httpRequestHeaders.entrySet()) {
            String name = header.getKey();
            String value = header.getValue();
            if (name.equalsIgnoreCase("Icy-MetaData") && "1".equals(value)) continue;
            if (version != null && name.equalsIgnoreCase("If-Range") && version.etag().equals(value)) continue;
            return false;
        }
        return true;
    }

    private static NextEpisodeCache.Ready current(String identity) {
        return NextEpisodeCache.ready(identity, android.os.SystemClock.elapsedRealtime());
    }

    private byte[] readWarm(DataSpec spec, String key, long length) {
        if (length <= 0 || length > MAX_BYTES || !cache.isCached(key, spec.position, length)) return null;
        var cacheOnly = new CacheDataSource.Factory().setCache(cache).setCacheWriteDataSinkFactory(null)
                .setEventListener(PlaybackCacheMetrics.listener()).createDataSource();
        try {
            cacheOnly.open(spec.buildUpon().setKey(key).setLength(length).build());
            byte[] bytes = new byte[(int) length];
            for (int offset = 0; offset < length; ) {
                int read = cacheOnly.read(bytes, offset, bytes.length - offset);
                if (read <= 0) return null;
                offset += read;
            }
            return bytes;
        } catch (IOException ignored) {
            return null;
        } finally {
            try { cacheOnly.close(); } catch (IOException ignored) { }
        }
    }

    @Override public int read(byte[] bytes, int offset, int length) throws IOException {
        if (prefix == null) return active.read(bytes, offset, length);
        int count = Math.min(length, prefix.length - prefixPosition);
        System.arraycopy(prefix, prefixPosition, bytes, offset, count);
        prefixPosition += count;
        if (prefixPosition == prefix.length) prefix = null;
        return count;
    }
    @Override public @Nullable Uri getUri() { return active == null ? null : active.getUri(); }
    @Override public Map<String, List<String>> getResponseHeaders() { return active == null ? Map.of() : active.getResponseHeaders(); }
    @Override public void addTransferListener(TransferListener listener) {
        listeners.add(listener);
        if (active != null) active.addTransferListener(listener);
    }
    @Override public void close() throws IOException {
        prefix = null;
        prefixPosition = 0;
        if (active == null) return;
        try { active.close(); } finally { active = null; }
    }
}
