package com.fongmi.android.tv.player.exo;

import static androidx.media3.extractor.ts.DefaultTsPayloadReaderFactory.FLAG_ENABLE_HDMV_DTS_AUDIO_STREAMS;

import android.net.Uri;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.util.Util;
import androidx.media3.common.PriorityTaskManager;
import androidx.media3.database.StandaloneDatabaseProvider;
import androidx.media3.datasource.DataSource;
import androidx.media3.datasource.DefaultDataSource;
import androidx.media3.datasource.HttpDataSource;
import androidx.media3.datasource.cache.Cache;
import androidx.media3.datasource.cache.CacheDataSource;
import androidx.media3.datasource.cache.CacheKeyFactory;
import androidx.media3.datasource.cache.CacheSpan;
import androidx.media3.datasource.cache.ContentMetadata;
import androidx.media3.datasource.cache.ContentMetadataMutations;
import androidx.media3.datasource.cache.DefaultContentMetadata;
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor;
import androidx.media3.datasource.cache.SimpleCache;
import androidx.media3.datasource.okhttp.OkHttpDataSource;
import androidx.media3.exoplayer.drm.DrmSessionManagerProvider;
import androidx.media3.exoplayer.hls.HlsMediaSource;
import androidx.media3.exoplayer.source.ConcatenatingMediaSource2;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;
import androidx.media3.exoplayer.source.MediaSource;
import androidx.media3.exoplayer.source.MergingMediaSource;
import androidx.media3.exoplayer.source.SingleSampleMediaSource;
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy;
import androidx.media3.extractor.DefaultExtractorsFactory;
import androidx.media3.extractor.ExtractorsFactory;
import androidx.media3.extractor.ts.TsExtractor;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.cache.CacheCenter;
import com.fongmi.android.tv.cache.CacheModuleId;
import com.fongmi.android.tv.cache.CachePolicyStore;
import com.fongmi.android.tv.cache.PlaybackCacheBudget;
import com.fongmi.android.tv.player.cenc.CencDataSource;
import com.fongmi.android.tv.player.exo.ass.AssFontSet;
import com.fongmi.android.tv.player.exo.ass.ExoAssSession;
import com.fongmi.android.tv.player.cache.DiskCacheCapacityPolicy;
import com.fongmi.android.tv.setting.PlaybackPerformanceSetting;
import com.fongmi.android.tv.setting.PlayerSetting;
import com.fongmi.android.tv.setting.PreloadSetting;
import com.fongmi.android.tv.utils.FileUtil;
import com.fongmi.android.tv.utils.UrlUtil;
import com.github.catvod.crawler.SpiderDebug;
import com.github.catvod.net.OkHttp;
import com.github.catvod.utils.Auth;
import com.github.catvod.utils.Path;
import com.google.common.base.Ascii;

import java.io.File;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.NavigableSet;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

import okhttp3.Call;

public class MediaSourceFactory implements MediaSource.Factory {

    private static final String CONCAT_SOURCE_SEPARATOR = "***";
    private static final String CONCAT_SOURCE_SEPARATOR_REGEX = "\\*\\*\\*";
    private static final String CONCAT_DURATION_SEPARATOR = "|||";
    private static final String CONCAT_DURATION_SEPARATOR_REGEX = "\\|\\|\\|";
    private static final PriorityTaskManager PLAYBACK_PRIORITY_MANAGER = new PriorityTaskManager();
    private static final CacheCapacityState CACHE_CAPACITY_STATE = new CacheCapacityState();
    /** 直播合并源会返回 200 空体，media3 默认不重试这类 manifest 解析失败，这里统一兜一层。 */
    private static final LiveManifestRetryPolicy LIVE_LOAD_ERROR_POLICY = new LiveManifestRetryPolicy();

    private static StandaloneDatabaseProvider databaseProvider;
    private static Cache cache;

    private final DefaultMediaSourceFactory defaultMediaSourceFactory;
    @Nullable private final LiveSession live;
    private OkHttpDataSource.Factory httpDataSourceFactory;
    private DataSource.Factory dataSourceFactory;
    private ExtractorsFactory extractorsFactory;
    @Nullable private final ExoDolbyVisionPlaybackState dolbyVisionPlaybackState;
    @Nullable private final ExoAssSession assSession;

    public MediaSourceFactory() {
        this(null);
    }

    MediaSourceFactory(
            @Nullable ExoDolbyVisionPlaybackState dolbyVisionPlaybackState) {
        this(dolbyVisionPlaybackState, null);
    }

    MediaSourceFactory(@Nullable ExoDolbyVisionPlaybackState dolbyVisionPlaybackState,
            @Nullable ExoAssSession assSession) {
        this(dolbyVisionPlaybackState, assSession, null);
    }

    private MediaSourceFactory(@Nullable ExoDolbyVisionPlaybackState dolbyVisionPlaybackState,
                               @Nullable ExoAssSession assSession, @Nullable LiveSession live) {
        this.dolbyVisionPlaybackState = dolbyVisionPlaybackState;
        this.assSession = assSession;
        this.live = live;
        defaultMediaSourceFactory = new DefaultMediaSourceFactory(getDataSourceFactory(), getExtractorsFactory()).setLoadOnlySelectedTracks(PlaybackPerformanceSetting.isLoadOnlySelectedTracksEnabled());
    }

    public static final class LiveSession {
        private final Auth.Context auth;
        final Cache cache;

        public LiveSession(Auth.Context auth) {
            this(auth, getCache());
        }

        LiveSession(Auth.Context auth, Cache sharedCache) {
            this.auth = auth;
            this.cache = auth == Auth.Context.NONE ? sharedCache : new LiveCache(sharedCache);
        }

        public MediaSource createMediaSource(MediaItem item, @Nullable ExoDolbyVisionPlaybackState dolbyVision,
                                             @Nullable ExoAssSession ass) {
            return new MediaSourceFactory(dolbyVision, ass, this).createMediaSource(item);
        }

        OkHttpDataSource.Factory http(okhttp3.Call.Factory client, Map<String, String> headers) {
            return createHttpDataSourceFactory(OkHttp.withAuth(client, auth), requestHeaders(headers));
        }

        Cache cacheFor(Map<String, String> headers) {
            return scopedCache(cache, requestHeaders(headers));
        }

        private static Map<String, String> requestHeaders(Map<String, String> headers) {
            return Auth.withoutAuthorization(sanitizeHeaders(headers));
        }

        DataSource.Factory upstream(Map<String, String> headers) {
            return createUpstreamDataSourceFactory(http(OkHttp.player(), headers), true);
        }
    }

    // PreCacheHelper accepts a Cache, not a CacheKeyFactory. Share one view with playback.
    private static final class LiveCache implements Cache {
        private final Cache delegate;
        private final String namespace = "live:" + UUID.randomUUID() + ":";
        private final AtomicLong next = new AtomicLong();
        private final Map<String, String> keys = new ConcurrentHashMap<>();
        private final Map<String, DefaultContentMetadata> metadata = new ConcurrentHashMap<>();

        LiveCache(Cache delegate) { this.delegate = delegate; }

        private String key(String key) { return keys.computeIfAbsent(key, ignored -> namespace + next.incrementAndGet()); }

        @Override public long getUid() { return delegate.getUid(); }
        @Override public void release() { /* Playback does not own the shared cache. */ }
        @Override public NavigableSet<CacheSpan> addListener(String key, Listener listener) { return delegate.addListener(key(key), listener); }
        @Override public void removeListener(String key, Listener listener) { delegate.removeListener(key(key), listener); }
        @Override public NavigableSet<CacheSpan> getCachedSpans(String key) { return delegate.getCachedSpans(key(key)); }
        @Override public Set<String> getKeys() {
            Set<String> cached = delegate.getKeys();
            Set<String> result = new HashSet<>();
            keys.forEach((key, mapped) -> { if (cached.contains(mapped)) result.add(key); });
            return result;
        }
        @Override public long getCacheSpace() { return delegate.getCacheSpace(); }
        @Override public CacheSpan startReadWrite(String key, long position, long length) throws InterruptedException, CacheException {
            return delegate.startReadWrite(key(key), position, length);
        }
        @Override public CacheSpan startReadWriteNonBlocking(String key, long position, long length) throws CacheException {
            return delegate.startReadWriteNonBlocking(key(key), position, length);
        }
        @Override public File startFile(String key, long position, long length) throws CacheException { return delegate.startFile(key(key), position, length); }
        @Override public void commitFile(File file, long length) throws CacheException { delegate.commitFile(file, length); }
        @Override public void releaseHoleSpan(CacheSpan span) { delegate.releaseHoleSpan(span); }
        @Override public void removeResource(String key) {
            delegate.removeResource(key(key));
            metadata.remove(key);
        }
        @Override public void removeSpan(CacheSpan span) { delegate.removeSpan(span); }
        @Override public boolean isCached(String key, long position, long length) { return delegate.isCached(key(key), position, length); }
        @Override public long getCachedLength(String key, long position, long length) { return delegate.getCachedLength(key(key), position, length); }
        @Override public long getCachedBytes(String key, long position, long length) { return delegate.getCachedBytes(key(key), position, length); }
        @Override public void applyContentMetadataMutations(String key, ContentMetadataMutations mutations) {
            // Redirected URIs can contain query credentials; keep them with the active session.
            metadata.compute(key, (ignored, value) -> (value == null ? DefaultContentMetadata.EMPTY : value).copyWithMutationsApplied(mutations));
        }
        @Override public ContentMetadata getContentMetadata(String key) { return metadata.getOrDefault(key, DefaultContentMetadata.EMPTY); }
    }

    static DataSource.Factory createUpstreamDataSourceFactory(Map<String, String> headers) {
        return createUpstreamDataSourceFactory(OkHttp.player(), headers);
    }

    static DataSource.Factory createNextEpisodeUpstream(okhttp3.Call.Factory client, Map<String, String> headers) {
        return createUpstreamDataSourceFactory(client, headers, false);
    }

    static DataSource.Factory createUpstreamDataSourceFactory(okhttp3.Call.Factory client, Map<String, String> headers) {
        return createUpstreamDataSourceFactory(client, headers, true);
    }

    private static DataSource.Factory createUpstreamDataSourceFactory(okhttp3.Call.Factory client, Map<String, String> headers, boolean wait) {
        return createUpstreamDataSourceFactory(createHttpDataSourceFactory(client, headers), wait);
    }

    private static DataSource.Factory createUpstreamDataSourceFactory(OkHttpDataSource.Factory factory, boolean wait) {
        DataSource.Factory upstream = new DefaultDataSource.Factory(App.get(), factory);
        DataSource.Factory transport = wait ? new HttpEofRecoveryDataSource.Factory(upstream, false) : upstream;
        return new PriorityTaskDataSource.Factory(transport, PLAYBACK_PRIORITY_MANAGER, C.PRIORITY_PLAYBACK_PRELOAD, wait);
    }

    /** The two phases that decide which ceiling applies to the playback cache. */
    private enum CapacityPhase {
        /** A player session is open: the preload setting decides, so playback keeps its headroom. */
        PLAYBACK,
        /** Nothing plays: the total limit decides, so the cache converges once playback ends. */
        IDLE
    }

    /**
     * The cache every playback consumer uses, created for the playback phase.
     *
     * <p>Playback is the only reason a cache exists, so the no-argument form stays playback-phase;
     * the idle phase is requested explicitly wherever nothing plays.</p>
     */
    static synchronized Cache getCache() {
        return getCache(CapacityPhase.PLAYBACK);
    }

    private static synchronized Cache getCache(CapacityPhase phase) {
        if (cache != null) return cache;
        File dir = Path.exoCache();
        DiskCacheCapacityPolicy.Decision decision = resolveCapacity(dir, FileUtil.getDirectorySize(dir), phase);
        long capacityBytes = initialCapacityBytes(decision);
        Cache created = new SimpleCache(dir, new LeastRecentlyUsedCacheEvictor(capacityBytes), getDatabaseProvider());
        cache = created;
        CACHE_CAPACITY_STATE.recordCreated(capacityBytes);
        if (SpiderDebug.isEnabled()) SpiderDebug.log("exo-cache", "created capacityBytes=%d phase=%s policy=%s existingBytes=%d availableBytes=%d reserveBytes=%d", capacityBytes, phase, decision.state(), decision.existingCacheBytes(), decision.availableStorageBytes(), decision.reserveBytes());
        return created;
    }

    public static synchronized void acquireCacheSession() {
        DiskCacheCapacityPolicy.Decision decision = refreshPendingCacheCapacity(CapacityPhase.PLAYBACK);
        if (isReliable(decision) && CACHE_CAPACITY_STATE.canReleasePending()) rebuildCacheLocked("next-player-session", CapacityPhase.PLAYBACK);
        CACHE_CAPACITY_STATE.acquireSession();
    }

    /**
     * Converges the cache once the last player session ends.
     *
     * <p>This is where the total limit takes effect for the playback cache. Rebuilding with the
     * smaller idle capacity makes SimpleCache evict down to it while it loads its index, so the
     * shrink happens now rather than at the next write.</p>
     */
    public static synchronized void releaseCacheSession() {
        CACHE_CAPACITY_STATE.releaseSession();
        DiskCacheCapacityPolicy.Decision decision = refreshPendingCacheCapacity(CapacityPhase.IDLE);
        if (isReliable(decision) && CACHE_CAPACITY_STATE.canReleasePending()) rebuildCacheLocked("last-player-release", CapacityPhase.IDLE);
    }

    public static synchronized boolean clearCacheIfIdle() {
        if (CACHE_CAPACITY_STATE.activeSessions() > 0) return false;
        if (!releaseCacheLocked("manual-cache-clear")) {
            if (cache != null) return false;
        }
        Path.clear(Path.exoCache());
        try {
            getCache(CapacityPhase.IDLE);
            return true;
        } catch (RuntimeException error) {
            if (SpiderDebug.isEnabled()) SpiderDebug.log("exo-cache", "manual-clear-rebuild-failed error=%s", error.getClass().getSimpleName());
            return false;
        }
    }

    private static StandaloneDatabaseProvider getDatabaseProvider() {
        if (databaseProvider == null) databaseProvider = new StandaloneDatabaseProvider(App.get());
        return databaseProvider;
    }

    private static DiskCacheCapacityPolicy.Decision resolveCapacity(File dir, long existingCacheBytes, CapacityPhase phase) {
        FileUtil.StorageSpace storage = FileUtil.getStorageSpace(dir);
        return DiskCacheCapacityPolicy.resolve(storage.available(), desiredCapacityBytes(phase), existingCacheBytes, storage.availableBytes(), storage.totalBytes());
    }

    /**
     * The ceiling for the requested phase.
     *
     * <p>Playback answers to the preload setting so buffering, seeking and re-buffering keep the
     * headroom the user configured. The total limit answers for the idle phase instead, where it is
     * what makes the largest cache on the device converge as soon as playback ends.</p>
     */
    private static long desiredCapacityBytes(CapacityPhase phase) {
        return PlaybackCacheBudget.capacityBytes(
                phase == CapacityPhase.PLAYBACK,
                CachePolicyStore.getTotalLimitBytes(),
                playbackCeilingBytes(),
                CacheCenter.get().cachedOthersBytes(CacheModuleId.EXO));
    }

    /**
     * The preload ceiling, lowered by the playback limit the cache panel stores.
     *
     * <p>The panel row would otherwise persist a preference that no code reads: the capacity the
     * player computes is the only thing that bounds this cache. An unset limit reports zero and
     * leaves the preload setting deciding alone.</p>
     */
    private static long playbackCeilingBytes() {
        return PlaybackCacheBudget.ceilingBytes(
                PreloadSetting.getPreloadSizeBytes(PlayerSetting.EXO),
                CachePolicyStore.getLimit(CacheModuleId.EXO));
    }

    private static long initialCapacityBytes(DiskCacheCapacityPolicy.Decision decision) {
        if (!isReliable(decision)) return decision.existingCacheBytes();
        return decision.effectiveCapacityBytes();
    }

    static synchronized long getCacheCapacityBytes() {
        DiskCacheCapacityPolicy.Decision decision = refreshPendingCacheCapacity(CapacityPhase.PLAYBACK);
        return cache == null ? initialCapacityBytes(decision) : CACHE_CAPACITY_STATE.actualCapacityBytes();
    }

    static synchronized long getPendingCacheCapacityBytes() {
        refreshPendingCacheCapacity(CapacityPhase.IDLE);
        return CACHE_CAPACITY_STATE.pendingCapacityBytes();
    }

    /**
     * The capacity the cache converges to once playback ends, for display.
     *
     * <p>Always answers with the idle figure: that is the number the panel promises, and it must
     * not depend on whether a player currently holds a larger playback-phase capacity. Never scans
     * the disk, so the settings panel can call it on the UI thread.</p>
     */
    public static synchronized long targetCapacityBytes() {
        return desiredCapacityBytes(CapacityPhase.IDLE);
    }

    /**
     * Applies a freshly configured limit without waiting for the next player release.
     *
     * <p>Refuses while any player session holds the cache: shrinking a SimpleCache a running
     * player is reading would cut the buffering headroom it was promised. The release path
     * converges later instead.</p>
     */
    public static synchronized boolean enforceCapacityNow() {
        DiskCacheCapacityPolicy.Decision decision = refreshPendingCacheCapacity(CapacityPhase.IDLE);
        if (!isReliable(decision) || !CACHE_CAPACITY_STATE.canReleasePending()) return false;
        rebuildCacheLocked("limit-changed", CapacityPhase.IDLE);
        return true;
    }

    static synchronized ExoCacheWritePolicy.Decision getCacheWriteDecision() {
        DiskCacheCapacityPolicy.Decision capacity = refreshPendingCacheCapacity(CapacityPhase.PLAYBACK);
        long actualCapacityBytes = cache == null ? 0 : CACHE_CAPACITY_STATE.actualCapacityBytes();
        return ExoCacheWritePolicy.resolve(capacity, actualCapacityBytes);
    }

    private static DiskCacheCapacityPolicy.Decision refreshPendingCacheCapacity(CapacityPhase phase) {
        File dir = Path.exoCache();
        long existingCacheBytes = cache == null ? FileUtil.getDirectorySize(dir) : cache.getCacheSpace();
        DiskCacheCapacityPolicy.Decision decision = resolveCapacity(dir, existingCacheBytes, phase);
        if (isReliable(decision)) CACHE_CAPACITY_STATE.report(decision.effectiveCapacityBytes());
        return decision;
    }

    private static boolean isReliable(DiskCacheCapacityPolicy.Decision decision) {
        return decision.state() != DiskCacheCapacityPolicy.State.UNAVAILABLE;
    }

    private static void rebuildCacheLocked(String reason, CapacityPhase phase) {
        if (!releaseCacheLocked(reason)) return;
        try {
            getCache(phase);
        } catch (RuntimeException e) {
            if (SpiderDebug.isEnabled()) SpiderDebug.log("exo-cache", "rebuild-failed reason=%s phase=%s error=%s", reason, phase, e.getClass().getSimpleName());
        }
    }

    private static boolean releaseCacheLocked(String reason) {
        if (cache == null) return false;
        Cache releasing = cache;
        long actual = CACHE_CAPACITY_STATE.actualCapacityBytes();
        long pending = CACHE_CAPACITY_STATE.pendingCapacityBytes();
        try {
            releasing.release();
            cache = null;
            CACHE_CAPACITY_STATE.recordReleased();
            if (SpiderDebug.isEnabled()) SpiderDebug.log("exo-cache", "released reason=%s actualCapacityBytes=%d pendingCapacityBytes=%d activeSessions=%d", reason, actual, pending, CACHE_CAPACITY_STATE.activeSessions());
            return true;
        } catch (RuntimeException e) {
            if (SpiderDebug.isEnabled()) SpiderDebug.log("exo-cache", "release-failed reason=%s error=%s activeSessions=%d", reason, e.getClass().getSimpleName(), CACHE_CAPACITY_STATE.activeSessions());
            return false;
        }
    }

    public static boolean isConcatenatingUrl(String url) {
        return url != null && url.contains(CONCAT_SOURCE_SEPARATOR) && url.contains(CONCAT_DURATION_SEPARATOR);
    }

    @NonNull
    @Override
    public MediaSource.Factory setDrmSessionManagerProvider(@NonNull DrmSessionManagerProvider drmSessionManagerProvider) {
        return this;
    }

    @NonNull
    @Override
    public MediaSource.Factory setLoadErrorHandlingPolicy(@NonNull LoadErrorHandlingPolicy loadErrorHandlingPolicy) {
        return this;
    }

    @NonNull
    @Override
    public @C.ContentType int[] getSupportedTypes() {
        return defaultMediaSourceFactory.getSupportedTypes();
    }

    @NonNull
    @Override
    public MediaSource createMediaSource(@NonNull MediaItem mediaItem) {
        Map<String, String> headers = ExoUtil.extractHeaders(mediaItem);
        String url = mediaItem.requestMetadata.mediaUri != null ? mediaItem.requestMetadata.mediaUri.toString() : "";
        AssFontSet fonts = assSession == null ? null : assSession.createMediaFonts();
        boolean prepared = mediaItem.requestMetadata.extras != null
                && mediaItem.requestMetadata.extras.getBoolean(com.fongmi.android.tv.api.SiteApi.PREPARED_TRANSPORT);
        MediaSource source;
        if (!prepared && isConcatenatingUrl(url)) {
            source = createConcatenatingMediaSource(mediaItem, url, createItemMediaSourceFactory(headers, fonts, mediaItem));
        } else if (prepared || (live == null && NextEpisodePreload.canReadStartupCache(mediaItem))) {
            source = createPlaybackSourceWithStartupCache(mediaItem, headers, fonts, prepared);
        } else if (shouldUseDolbyVisionHlsFactory(mediaItem)) {
            source = createDolbyVisionHlsMediaSource(getDataSourceFactory(headers), mediaItem);
        } else {
            source = createItemMediaSourceFactory(headers, fonts, mediaItem).createMediaSource(mediaItem);
        }
        return assSession == null ? source : assSession.bindMediaSource(source, fonts);
    }

    MediaSource createLocalProxyQueuedSource(MediaItem item, LocalProxyPreloadTask.QueueLease lease) {
        if (item.localConfiguration == null || !lease.matches(item.localConfiguration.uri.toString(), item.mediaId))
            throw new IllegalArgumentException("Invalid local proxy queue lease");
        AssFontSet fonts = assSession == null ? null : assSession.createMediaFonts();
        DataSource.Factory media = lease.dataSourceFactory(getCache());
        java.util.Set<String> subtitles = new java.util.HashSet<>();
        for (var subtitle : item.localConfiguration.subtitleConfigurations) subtitles.add(subtitle.uri.toString());
        var remoteClient = com.fongmi.android.tv.api.SiteApi.preparedMediaClient(OkHttp.player(),
                okhttp3.HttpUrl.get(lease.playbackUrl()), item.mediaId);
        DataSource.Factory sidecars = new OkHttpDataSource.Factory(lease.sidecarCalls(remoteClient));
        DataSource.Factory scoped = () -> new DataSource() {
            private DataSource delegate;
            private final java.util.List<androidx.media3.datasource.TransferListener> listeners = new java.util.ArrayList<>();
            @Override public long open(androidx.media3.datasource.DataSpec spec) throws java.io.IOException {
                if (!lease.isCurrent()) throw new com.fongmi.android.tv.api.SiteApi.PreparedTransportRefused(item.mediaId);
                if (lease.playbackUrl().equals(spec.uri.toString())) delegate = media.createDataSource();
                else {
                    if (!subtitles.contains(spec.uri.toString())) throw new com.fongmi.android.tv.api.SiteApi.PreparedTransportRefused(item.mediaId);
                    com.fongmi.android.tv.api.SiteApi.checkPreparedDataSpec(spec);
                    delegate = sidecars.createDataSource();
                }
                for (var listener : listeners) delegate.addTransferListener(listener);
                try { return delegate.open(spec.buildUpon().setHttpRequestHeaders(Map.of()).build()); }
                catch (java.io.IOException failure) {
                    var refused = new com.fongmi.android.tv.api.SiteApi.PreparedTransportRefused(item.mediaId);
                    refused.initCause(failure); throw refused;
                }
            }
            @Override public int read(byte[] buffer, int offset, int length) throws java.io.IOException {
                if (!lease.isCurrent()) throw new com.fongmi.android.tv.api.SiteApi.PreparedTransportRefused(item.mediaId);
                try { return delegate.read(buffer, offset, length); }
                catch (java.io.IOException failure) {
                    var refused = new com.fongmi.android.tv.api.SiteApi.PreparedTransportRefused(item.mediaId);
                    refused.initCause(failure); throw refused;
                }
            }
            @Override public Uri getUri() { return delegate == null ? null : delegate.getUri(); }
            @Override public Map<String, List<String>> getResponseHeaders() { return delegate == null ? Map.of() : delegate.getResponseHeaders(); }
            @Override public void addTransferListener(androidx.media3.datasource.TransferListener listener) { listeners.add(listener); }
            @Override public void close() throws java.io.IOException { if (delegate != null) delegate.close(); }
        };
        var priority = new PriorityTaskDataSource.Factory(scoped, PLAYBACK_PRIORITY_MANAGER, C.PRIORITY_PLAYBACK_PRELOAD, false);
        var extractors = Media3DiagnosticBridge.extractors(buildExtractorsFactory(fonts), item);
        MediaSource source = new DefaultMediaSourceFactory(priority, extractors)
                .setLoadOnlySelectedTracks(PlaybackPerformanceSetting.isLoadOnlySelectedTracksEnabled()).createMediaSource(item);
        return assSession == null ? source : assSession.bindMediaSource(source, fonts);
    }

    private MediaSource createPlaybackSourceWithStartupCache(MediaItem item, Map<String, String> headers,
                                                              @Nullable AssFontSet fonts, boolean prepared) {
        var client = OkHttp.player();
        if (prepared) {
            var episode = okhttp3.HttpUrl.get(item.localConfiguration.uri.toString());
            client = com.fongmi.android.tv.api.SiteApi.preparedMediaClient(client, episode, item.mediaId);
        }
        var http = live == null ? createHttpDataSourceFactory(client, headers) : live.http(client, headers);
        DataSource.Factory cache = prepared
                ? new androidx.media3.datasource.ResolvingDataSource.Factory(getCacheDataSource(new DefaultDataSource.Factory(App.get(), http), headers),
                        spec -> {
                            try { return com.fongmi.android.tv.api.SiteApi.checkPreparedDataSpec(spec); }
                            catch (com.fongmi.android.tv.api.SiteApi.PreparedTransportRefused refused) {
                                throw new com.fongmi.android.tv.api.SiteApi.PreparedTransportRefused(item.mediaId);
                            }
                        })
                : createPlaybackCacheDataSource(getCache(), new DefaultDataSource.Factory(App.get(), http), headers, item);
        var adblock = new ExoHlsAdblockDataSource.Factory(cache);
        var tracked = new PlaybackBytePositionDataSource.Factory(adblock);
        var prioritized = new PriorityTaskDataSource.Factory(tracked, PLAYBACK_PRIORITY_MANAGER, C.PRIORITY_PLAYBACK, false);
        var extractors = fonts != null || item.localConfiguration != null
                && item.localConfiguration.tag instanceof com.fongmi.android.tv.player.PlaybackDiagnosticCollector.Context
                ? Media3DiagnosticBridge.extractors(buildExtractorsFactory(fonts), item) : getExtractorsFactory();
        return createDolbyVisionAwareMediaSource(prioritized, extractors, item);
    }

    private MediaSource createDolbyVisionAwareMediaSource(
            DataSource.Factory dataSourceFactory,
            ExtractorsFactory extractorsFactory,
            MediaItem item) {
        if (shouldUseDolbyVisionHlsFactory(item)) {
            return createDolbyVisionHlsMediaSource(dataSourceFactory, item);
        }
        return new DefaultMediaSourceFactory(dataSourceFactory, extractorsFactory)
                .setLoadErrorHandlingPolicy(LIVE_LOAD_ERROR_POLICY)
                .setLoadOnlySelectedTracks(PlaybackPerformanceSetting.isLoadOnlySelectedTracksEnabled())
                .createMediaSource(item);
    }

    private boolean shouldUseDolbyVisionHlsFactory(@Nullable MediaItem item) {
        if (item == null || item.localConfiguration == null) {
            return false;
        }
        if (!MediaItem.ClippingConfiguration.UNSET.equals(item.clippingConfiguration)
                || item.localConfiguration.adsConfiguration != null) {
            return false;
        }
        int type = Util.inferContentTypeForUriAndMimeType(
                item.localConfiguration.uri, item.localConfiguration.mimeType);
        return type == C.CONTENT_TYPE_HLS;
    }

    private MediaSource createDolbyVisionHlsMediaSource(
            DataSource.Factory dataSourceFactory, MediaItem item) {
        MediaSource primary = new HlsMediaSource.Factory(dataSourceFactory)
                .setExtractorFactory(new DolbyVisionHlsExtractorFactory(dolbyVisionPlaybackState))
                .setLoadErrorHandlingPolicy(LIVE_LOAD_ERROR_POLICY)
                .createMediaSource(item);
        List<MediaItem.SubtitleConfiguration> subtitles =
                item.localConfiguration.subtitleConfigurations;
        if (subtitles.isEmpty()) return primary;
        // Match DefaultMediaSourceFactory's default (parseSubtitlesDuringExtraction=false)
        // so external sidecar subtitles (including SSA/ASS) keep SingleSampleMediaSource.
        MediaSource[] sources = new MediaSource[subtitles.size() + 1];
        sources[0] = primary;
        for (int i = 0; i < subtitles.size(); i++) {
            MediaItem.SubtitleConfiguration sub = subtitles.get(i);
            sources[i + 1] = new SingleSampleMediaSource.Factory(dataSourceFactory)
                    .setLoadErrorHandlingPolicy(LIVE_LOAD_ERROR_POLICY)
                    .createMediaSource(sub, C.TIME_UNSET);
        }
        return new MergingMediaSource(sources);
    }

    static DataSource.Factory createPlaybackCacheDataSource(Cache cache, DataSource.Factory upstream,
                                                             Map<String, String> headers, MediaItem item) {
        var ordinary = new CacheDataSource.Factory().setCache(cache)
                .setUpstreamDataSourceFactory(new HttpEofRecoveryDataSource.Factory(upstream, true))
                .setCacheKeyFactory(cacheKeyFactory(headers))
                .setCacheWriteDataSinkFactory(null).setEventListener(PlaybackCacheMetrics.listener())
                .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR);
        return () -> new NextEpisodeStartupDataSource(cache, ordinary, headers, item);
    }

    static DataSource.Factory versionedContinuation(Map<String, String> headers, NextEpisodeRequest.Version version) {
        var client = OkHttp.withoutRedirects(OkHttp.player().newBuilder())
                // A natural switch can occur long after the speculative HTTP/1 connection went idle.
                .connectionPool(new okhttp3.ConnectionPool(0, 1, java.util.concurrent.TimeUnit.SECONDS))
                .retryOnConnectionFailure(false).connectTimeout(2, java.util.concurrent.TimeUnit.SECONDS);
        client.interceptors().remove(OkHttp.authInterceptor());
        client.interceptors().remove(OkHttp.requestInterceptor());
        client.networkInterceptors().remove(OkHttp.responseInterceptor());
        client.addNetworkInterceptor(chain -> NextEpisodeRequest.openVersionedSuffix(chain, version));
        var http = new OkHttpDataSource.Factory(client.build());
        applyHeaders(http, headers);
        return new HttpEofRecoveryDataSource.Factory(http);
    }

    private MediaSource createConcatenatingMediaSource(
            MediaItem mediaItem, String url, DefaultMediaSourceFactory itemFactory) {
        ConcatenatingMediaSource2.Builder builder = new ConcatenatingMediaSource2.Builder();
        for (String split : url.split(CONCAT_SOURCE_SEPARATOR_REGEX)) {
            String[] info = split.split(CONCAT_DURATION_SEPARATOR_REGEX);
            if (info.length >= 2) {
                builder.add(itemFactory.createMediaSource(
                        mediaItem.buildUpon().setUri(UrlUtil.uri(info[0])).build()),
                        Long.parseLong(info[1]));
            }
        }
        return builder.build();
    }

    private ExtractorsFactory getExtractorsFactory() {
        if (extractorsFactory == null) extractorsFactory = buildExtractorsFactory(null);
        return extractorsFactory;
    }

    private ExtractorsFactory buildExtractorsFactory(@Nullable AssFontSet fonts) {
            ExtractorsFactory defaults = new DefaultExtractorsFactory()
                    .setTsExtractorFlags(FLAG_ENABLE_HDMV_DTS_AUDIO_STREAMS)
                    .setTsExtractorTimestampSearchBytes(
                            TsExtractor.DEFAULT_TIMESTAMP_SEARCH_BYTES * 10);
            ExtractorsFactory withApe = new ExtractorsFactory() {
                @Override
                public androidx.media3.extractor.Extractor[] createExtractors() {
                    return prependApe(defaults.createExtractors());
                }

                @Override
                public androidx.media3.extractor.Extractor[] createExtractors(
                        Uri uri, Map<String, List<String>> responseHeaders) {
                    return prependApe(defaults.createExtractors(uri, responseHeaders));
                }
            };
            return new DolbyVisionP81ExtractorsFactory(withApe, dolbyVisionPlaybackState, fonts);
    }

    private static androidx.media3.extractor.Extractor[] prependApe(
            androidx.media3.extractor.Extractor[] defaults) {
        androidx.media3.extractor.Extractor[] extractors =
                new androidx.media3.extractor.Extractor[defaults.length + 1];
        extractors[0] = new ApeExtractor();
        System.arraycopy(defaults, 0, extractors, 1, defaults.length);
        return extractors;
    }

    private DataSource.Factory getDataSourceFactory() {
        if (dataSourceFactory == null) {
            DataSource.Factory cacheDataSource = getCacheDataSource(
                    new DefaultDataSource.Factory(App.get(), getHttpDataSourceFactory()),
                    Map.of());
            DataSource.Factory adblockDataSource = new ExoHlsAdblockDataSource.Factory(cacheDataSource);
            DataSource.Factory trackedDataSource = new PlaybackBytePositionDataSource.Factory(adblockDataSource);
            dataSourceFactory = new CencDataSource.Factory(new PriorityTaskDataSource.Factory(trackedDataSource, PLAYBACK_PRIORITY_MANAGER, C.PRIORITY_PLAYBACK, false));
        }
        return dataSourceFactory;
    }

    private DataSource.Factory getDataSourceFactory(Map<String, String> headers) {
        OkHttpDataSource.Factory httpFactory = live == null ? createHttpDataSourceFactory(OkHttp.player(), headers)
                : live.http(OkHttp.player(), headers);
        DataSource.Factory upstreamFactory = new DefaultDataSource.Factory(App.get(), httpFactory);
        DataSource.Factory cacheDataSource = getCacheDataSource(upstreamFactory, headers);
        DataSource.Factory adblockDataSource = new ExoHlsAdblockDataSource.Factory(cacheDataSource);
        DataSource.Factory trackedDataSource = new PlaybackBytePositionDataSource.Factory(adblockDataSource);
        return new CencDataSource.Factory(new PriorityTaskDataSource.Factory(
                trackedDataSource, PLAYBACK_PRIORITY_MANAGER, C.PRIORITY_PLAYBACK, false));
    }

    private DefaultMediaSourceFactory createItemMediaSourceFactory(
            Map<String, String> headers, @Nullable AssFontSet fonts, @Nullable MediaItem mediaItem) {
        ExtractorsFactory itemExtractors = fonts != null || mediaItem != null
                && mediaItem.localConfiguration != null
                && mediaItem.localConfiguration.tag instanceof com.fongmi.android.tv.player.PlaybackDiagnosticCollector.Context
                ? Media3DiagnosticBridge.extractors(buildExtractorsFactory(fonts), mediaItem)
                : getExtractorsFactory();
        return new DefaultMediaSourceFactory(getDataSourceFactory(headers), itemExtractors)
                .setLoadErrorHandlingPolicy(LIVE_LOAD_ERROR_POLICY)
                .setLoadOnlySelectedTracks(PlaybackPerformanceSetting.isLoadOnlySelectedTracksEnabled());
    }

    private CacheDataSource.Factory getCacheDataSource(
            DataSource.Factory upstreamFactory, Map<String, String> headers) {
        return new CacheDataSource.Factory()
                .setCache(live == null ? getCache() : live.cacheFor(headers))
                // Foreground path: these recoveries are the signal preload yields to.
                .setUpstreamDataSourceFactory(new HttpEofRecoveryDataSource.Factory(upstreamFactory, true))
                .setCacheWriteDataSinkFactory(null)
                .setCacheKeyFactory(live == null ? cacheKeyFactory(headers) : CacheKeyFactory.DEFAULT)
                .setEventListener(PlaybackCacheMetrics.listener())
                .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR);
    }

    private OkHttpDataSource.Factory getHttpDataSourceFactory() {
        if (httpDataSourceFactory == null) {
            httpDataSourceFactory = live == null ? new OkHttpDataSource.Factory(OkHttp.player()) : live.http(OkHttp.player(), Map.of());
        }
        return httpDataSourceFactory;
    }

    private static void applyHeaders(OkHttpDataSource.Factory factory, Map<String, String> headers) {
        Map<String, String> sanitized = sanitizeHeaders(headers);
        String userAgent = removeUserAgentHeader(sanitized);
        factory.setUserAgent(userAgent).setDefaultRequestProperties(sanitized);
    }

    static OkHttpDataSource.Factory createHttpDataSourceFactory(
            Call.Factory client, Map<String, String> headers) {
        // Keep the player's CookieJar, redirect policy, proxy and connection pool unchanged.
        OkHttpDataSource.Factory factory = new OkHttpDataSource.Factory(client);
        applyHeaders(factory, headers);
        return factory;
    }

    /**
     * Builds a cache namespace from request headers without putting credentials into the cache
     * key. The namespace is shared by the foreground MediaSource and any future item-scoped
     * preload for the same immutable request snapshot.
     */
    static String cacheNamespace(Map<String, String> headers) {
        Map<String, String> sanitized = sanitizeHeaders(headers);
        String userAgent = removeUserAgentHeader(sanitized);
        if (userAgent != null) sanitized.put("User-Agent", userAgent);
        // No request identity was added: retain the existing URL/custom-key cache hits.
        if (sanitized.isEmpty()) return "";
        TreeMap<String, String> normalized = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        normalized.putAll(sanitized);
        boolean hasCaseVariants = normalized.size() != sanitized.size();
        // Media3 retains case variants until OkHttp builds the request. Do not guess which
        // credential wins or silently discard one when computing its cache identity.
        if (hasCaseVariants) normalized = new TreeMap<>(sanitized);
        StringBuilder value = new StringBuilder();
        value.append(hasCaseVariants ? 'D' : 'S');
        for (Map.Entry<String, String> entry : normalized.entrySet()) {
            String name = hasCaseVariants ? entry.getKey() : Ascii.toLowerCase(entry.getKey());
            // Length-prefix fields: cache lookup happens before HTTP validation, so newline
            // delimiters would allow even a rejected header to alias valid cached credentials.
            value.append(name.length()).append(':').append(name)
                    .append(entry.getValue().length()).append(':').append(entry.getValue());
        }
        return sha256(value.toString());
    }

    static CacheKeyFactory cacheKeyFactory(Map<String, String> headers) {
        String namespace = cacheNamespace(headers);
        return dataSpec -> cacheKey(namespace, dataSpec.key == null ? dataSpec.uri.toString() : dataSpec.key);
    }

    static String cacheKey(Map<String, String> headers, String resourceKey) {
        return cacheKey(cacheNamespace(headers), resourceKey);
    }

    private static String cacheKey(String namespace, String resourceKey) {
        return namespace.isEmpty() ? resourceKey : namespace + "|" + resourceKey;
    }

    /**
     * Gives Media3's PreCacheHelper an item-scoped view of the shared cache.  PreCacheHelper does
     * not expose CacheKeyFactory, so the scope has to be applied at the Cache boundary.  The
     * foreground CacheDataSource uses the same {@link #cacheKey(Map, String)} contract.
     */
    static Cache scopedCache(Map<String, String> headers) {
        return scopedCache(getCache(), headers);
    }

    static Cache scopedCache(Cache delegate, Map<String, String> headers) {
        return new ScopedCache(delegate, cacheNamespace(headers));
    }

    private static final class ScopedCache implements Cache {

        private final Cache delegate;
        private final String namespace;
        private final String prefix;

        private ScopedCache(Cache delegate, String namespace) {
            this.delegate = delegate;
            this.namespace = namespace;
            this.prefix = namespace.isEmpty() ? "" : namespace + "|";
        }

        private String key(String rawKey) {
            return cacheKey(namespace, rawKey);
        }

        @Override
        public long getUid() {
            return delegate.getUid();
        }

        @Override
        public void release() {
            // The process cache is shared by foreground playback and other sessions.
        }

        @Override
        public NavigableSet<CacheSpan> addListener(String rawKey, Listener listener) {
            return delegate.addListener(key(rawKey), listener);
        }

        @Override
        public void removeListener(String rawKey, Listener listener) {
            delegate.removeListener(key(rawKey), listener);
        }

        @Override
        public NavigableSet<CacheSpan> getCachedSpans(String rawKey) {
            return delegate.getCachedSpans(key(rawKey));
        }

        @Override
        public Set<String> getKeys() {
            Set<String> keys = new TreeSet<>();
            for (String key : delegate.getKeys()) {
                if (key.startsWith(prefix)) keys.add(key.substring(prefix.length()));
            }
            return keys;
        }

        @Override
        public long getCacheSpace() {
            return delegate.getCacheSpace();
        }

        @Override
        public CacheSpan startReadWrite(String rawKey, long position, long length)
                throws InterruptedException, CacheException {
            return delegate.startReadWrite(key(rawKey), position, length);
        }

        @Override
        public CacheSpan startReadWriteNonBlocking(String rawKey, long position, long length)
                throws CacheException {
            return delegate.startReadWriteNonBlocking(key(rawKey), position, length);
        }

        @Override
        public File startFile(String rawKey, long position, long length) throws CacheException {
            return delegate.startFile(key(rawKey), position, length);
        }

        @Override
        public void commitFile(File file, long length) throws CacheException {
            delegate.commitFile(file, length);
        }

        @Override
        public void releaseHoleSpan(CacheSpan holeSpan) {
            delegate.releaseHoleSpan(holeSpan);
        }

        @Override
        public void removeResource(String rawKey) {
            delegate.removeResource(key(rawKey));
        }

        @Override
        public void removeSpan(CacheSpan span) {
            delegate.removeSpan(span);
        }

        @Override
        public boolean isCached(String rawKey, long position, long length) {
            return delegate.isCached(key(rawKey), position, length);
        }

        @Override
        public long getCachedLength(String rawKey, long position, long length) {
            return delegate.getCachedLength(key(rawKey), position, length);
        }

        @Override
        public long getCachedBytes(String rawKey, long position, long length) {
            return delegate.getCachedBytes(key(rawKey), position, length);
        }

        @Override
        public void applyContentMetadataMutations(String rawKey, ContentMetadataMutations mutations)
                throws CacheException {
            delegate.applyContentMetadataMutations(key(rawKey), mutations);
        }

        @Override
        public ContentMetadata getContentMetadata(String rawKey) {
            return delegate.getContentMetadata(key(rawKey));
        }
    }

    private static String sha256(String value) {
        try {
            // Preserve every code unit, including malformed headers that HTTP will reject.
            // UTF-8's replacement of unpaired surrogates would alias a literal '?' credential.
            MessageDigest hash = MessageDigest.getInstance("SHA-256");
            for (int i = 0; i < value.length(); i++) {
                hash.update((byte) (value.charAt(i) >>> 8));
                hash.update((byte) value.charAt(i));
            }
            byte[] digest = hash.digest();
            StringBuilder result = new StringBuilder(digest.length * 2);
            for (byte item : digest) result.append(String.format(Locale.ROOT, "%02x", item));
            return result.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new AssertionError("SHA-256 is required by the Android runtime", e);
        }
    }

    static Map<String, String> sanitizeHeaders(Map<String, String> headers) {
        Map<String, String> sanitized = new LinkedHashMap<>();
        if (headers == null || headers.isEmpty()) return sanitized;
        for (Map.Entry<String, String> entry : headers.entrySet()) {
            if (entry.getKey() == null || entry.getValue() == null) continue;
            String key = entry.getKey().trim();
            if (key.isEmpty()) continue;
            sanitized.put(key, entry.getValue().trim());
        }
        return sanitized;
    }

    static String removeUserAgentHeader(Map<String, String> headers) {
        String userAgent = null;
        Iterator<Map.Entry<String, String>> iterator = headers.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<String, String> entry = iterator.next();
            if (!"User-Agent".equalsIgnoreCase(entry.getKey())) continue;
            String value = entry.getValue().trim();
            if (!value.isEmpty()) userAgent = value;
            iterator.remove();
        }
        return userAgent;
    }
}
