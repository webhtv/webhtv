package com.fongmi.android.tv.player.exo;

import androidx.annotation.Nullable;
import androidx.media3.datasource.cache.Cache;
import androidx.media3.datasource.cache.ContentMetadata;

import okhttp3.HttpUrl;

/** Eligibility checks for the deployed local segmented-playback helper. */
public final class LocalProxyPreloadPolicy {

    private static final int FIRST_PORT = 5000;
    private static final int LAST_PORT = 5009;

    private LocalProxyPreloadPolicy() {}

    public static @Nullable Origin proxyOrigin(String raw) {
        HttpUrl uri = raw == null ? null : HttpUrl.parse(raw);
        if (uri == null || !"http".equals(uri.scheme()) || !"127.0.0.1".equals(uri.host())
                || uri.port() < FIRST_PORT || uri.port() > LAST_PORT
                || !uri.username().isEmpty() || !uri.password().isEmpty()
                || uri.fragment() != null || uri.encodedPath().equals("/")
                || isControlPath(uri.pathSegments().get(0))) return null;
        return new Origin(uri.scheme(), uri.host(), uri.port());
    }

    public static boolean sameProxyOrigin(Origin current, String candidate) {
        return current != null && current.equals(proxyOrigin(candidate));
    }

    static @Nullable Coverage proveRemainder(@Nullable Cache cache, String cacheKey,
            long positionMs, long durationMs, long bufferedEndMs,
            @Nullable PlaybackBytePositionDataSource.Snapshot bytes, boolean progressive,
            boolean live, boolean playingAd, boolean seekPending) {
        if (durationMs <= 0 || positionMs < 0 || positionMs >= durationMs
                || bufferedEndMs < positionMs || live || playingAd || seekPending) return null;
        if (bufferedEndMs >= durationMs) return new Coverage(null, "", 0, 0);
        if (!progressive || cache == null || cacheKey == null || cacheKey.isBlank()) return null;
        try {
            long total = ContentMetadata.getContentLength(cache.getContentMetadata(cacheKey));
            if (total <= 0 || bytes != null && bytes.contentLengthBytes() > 0
                    && bytes.contentLengthBytes() != total) return null;
            var whole = new Coverage(cache, cacheKey, 0, total);
            if (whole.isCurrent()) return whole;
            if (bytes == null || !bytes.byteSlopeEligible() || bytes.positionBytes() < 0
                    || bytes.contentLengthBytes() != total) return null;
            long prefix = Math.min(bytes.positionBytes(), total);
            var remaining = new Coverage(cache, cacheKey, prefix, total, bytes.streamToken(),
                    PlaybackBytePositionDataSource.resourceSessionSequence());
            return remaining.isCurrent() ? remaining : null;
        } catch (RuntimeException unavailable) {
            return null;
        }
    }

    static Coverage proveMpvRemainder(androidx.media3.mpvplayer.MpvPlayer player, String uri) {
        var proof = player.localProxyTailCoverage(uri);
        return proof == null ? null : new Coverage(proof);
    }

    static final class Coverage {
        private java.util.function.BooleanSupplier nativeProof;
        private final Cache cache;
        private final String key;
        private final long prefixBytes;
        private final long totalBytes;
        private final long streamToken;
        private final long resourceSession;

        private Coverage(java.util.function.BooleanSupplier nativeProof) {
            this(null, "", 0, 0);
            this.nativeProof = nativeProof;
        }

        private Coverage(@Nullable Cache cache, String key, long prefixBytes, long totalBytes) {
            this(cache, key, prefixBytes, totalBytes, -1, -1);
        }

        private Coverage(@Nullable Cache cache, String key, long prefixBytes, long totalBytes,
                long streamToken, long resourceSession) {
            this.cache = cache;
            this.key = key;
            this.prefixBytes = prefixBytes;
            this.totalBytes = totalBytes;
            this.streamToken = streamToken;
            this.resourceSession = resourceSession;
        }

        boolean isCurrent() {
            if (nativeProof != null) return nativeProof.getAsBoolean();
            if (cache == null) return true;
            try {
                if (streamToken >= 0) {
                    var current = PlaybackBytePositionDataSource.snapshot();
                    if (!current.byteSlopeEligible() || current.streamToken() != streamToken
                            || current.contentLengthBytes() != totalBytes || current.positionBytes() < prefixBytes
                            || PlaybackBytePositionDataSource.resourceSessionSequence() != resourceSession) return false;
                }
                if (ContentMetadata.getContentLength(cache.getContentMetadata(key)) != totalBytes) return false;
                long end = prefixBytes;
                for (var span : cache.getCachedSpans(key)) {
                    if (span.position < 0 || span.length <= 0 || span.position > Long.MAX_VALUE - span.length) return false;
                    if (span.position + span.length <= end) continue;
                    if (!span.isCached || span.position > end
                            || span.file == null || !span.file.isFile()
                            || span.file.length() < span.length) return false;
                    end = span.position + span.length;
                    if (end >= totalBytes) return true;
                }
                return end >= totalBytes;
            } catch (RuntimeException unavailable) {
                return false;
            }
        }
    }

    public static boolean mayResolveSerial(String currentUri, boolean python, boolean completeCacheRemainder,
            boolean finiteVod, boolean playing, boolean ready, boolean firstFrame, float speed,
            boolean playingAd, boolean seekPending, boolean networkAllowed, boolean memoryAllowed) {
        return python && proxyOrigin(currentUri) != null && completeCacheRemainder && finiteVod
                && playing && ready && firstFrame && Float.isFinite(speed) && speed > 0
                && !playingAd && !seekPending && networkAllowed && memoryAllowed;
    }

    public static boolean allowCurrentRoute(boolean directRouteAllowed, String currentUri,
            boolean pythonSource, boolean completeCacheRemainder) {
        return directRouteAllowed || pythonSource && proxyOrigin(currentUri) != null && completeCacheRemainder;
    }

    private static boolean isControlPath(String firstSegment) {
        return "status".equalsIgnoreCase(firstSegment) || "player".equalsIgnoreCase(firstSegment)
                || "task".equalsIgnoreCase(firstSegment) || "version".equalsIgnoreCase(firstSegment);
    }

    public record Origin(String scheme, String host, int port) {
        public Origin {
            if (!"http".equals(scheme) || !"127.0.0.1".equals(host)
                    || port < FIRST_PORT || port > LAST_PORT)
                throw new IllegalArgumentException("invalid local proxy origin");
        }
    }
}
