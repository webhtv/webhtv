package com.fongmi.android.tv.player.exo;

import android.os.Looper;

import androidx.annotation.Nullable;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.datasource.HttpDataSource;
import androidx.media3.common.C;
import androidx.media3.common.Timeline;
import androidx.media3.exoplayer.DefaultLoadControl;
import androidx.media3.exoplayer.RendererCapabilities;
import androidx.media3.exoplayer.analytics.PlayerId;
import androidx.media3.exoplayer.source.TrackGroupArray;
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector;
import androidx.media3.exoplayer.trackselection.ExoTrackSelection;
import androidx.media3.exoplayer.upstream.Allocator;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.LoadControl;
import androidx.media3.exoplayer.RenderersFactory;
import androidx.media3.exoplayer.source.MediaSource;
import androidx.media3.exoplayer.source.preload.PreloadException;
import androidx.media3.exoplayer.source.preload.PreloadMediaSource;
import androidx.media3.exoplayer.trackselection.TrackSelector;
import androidx.media3.exoplayer.upstream.BandwidthMeter;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.player.PlaybackAutoContext;
import com.fongmi.android.tv.api.SiteApi;
import com.fongmi.android.tv.player.exo.MediaSourceFactory;
import com.fongmi.android.tv.bean.Result;
import com.fongmi.android.tv.player.PlaybackAutoContextStore;
import com.fongmi.android.tv.player.engine.PlaySpec;
import com.fongmi.android.tv.player.exo.ass.ExoAssSession;
import com.github.catvod.crawler.SpiderDebug;

import java.io.IOException;
import java.util.Objects;

/** Manages a single Media3 PreloadMediaSource pre-buffered at an arbitrary opening offset (~10s). */
public final class ExoOffsetPreloader {

    public static final long DEFAULT_TARGET_BUFFER_MS = 10_000L;
    public static final long MIN_TARGET_BUFFER_MS = 5_000L;
    public static final long OFFSET_TOLERANCE_MS = 1_500L;

    public static final class Slot {
        private final String targetKey;
        private final String mediaId;
        private final PlaySpec spec;
        private final Result result;
        private final SiteApi.PreparedVodPlayer prepared;
        private final PreloadMediaSource mediaSource;
        private final long startPositionMs;
        private final long targetBufferMs;
        private final long createdAtMs;
        private final boolean fromLoopback;
        private volatile long bufferedDurationUs;
        private volatile boolean ready;
        private volatile boolean failed;
        private volatile boolean handedOff;
        private volatile boolean released;
        private boolean preloadOwnerReleased;
        private PlaybackAutoContext.SessionToken session;
        private MediaItem predecessor;
        private ExoPreloadTrafficCoordinator.Registration traffic;

        Slot(String targetKey, String mediaId, PlaySpec spec, Result result,
             SiteApi.PreparedVodPlayer prepared, PreloadMediaSource mediaSource,
             long startPositionMs, long targetBufferMs, long createdAtMs, boolean fromLoopback) {
            this.targetKey = targetKey;
            this.mediaId = mediaId;
            this.spec = spec;
            this.result = result;
            this.prepared = prepared;
            this.mediaSource = mediaSource;
            this.startPositionMs = startPositionMs;
            this.targetBufferMs = targetBufferMs;
            this.createdAtMs = createdAtMs;
            this.fromLoopback = fromLoopback;
        }

        public String targetKey() { return targetKey; }
        public String mediaId() { return mediaId; }
        public PlaySpec spec() { return spec; }
        public Result result() { return result; }
        public SiteApi.PreparedVodPlayer prepared() { return prepared; }
        public PreloadMediaSource mediaSource() { return mediaSource; }
        public long startPositionMs() { return startPositionMs; }
        public long targetBufferMs() { return targetBufferMs; }
        public long createdAtMs() { return createdAtMs; }
        public boolean fromLoopback() { return fromLoopback; }
        public long bufferedMs() { return Math.max(0L, bufferedDurationUs / 1_000L); }
        public boolean isReady() { return ready && !failed && !released; }
        public boolean isUsable() { return !failed && !released; }
    }

    private final ExoPlayer player;
    private final LoadControl loadControl;
    private final BandwidthMeter bandwidthMeter;
    private final RenderersFactory renderersFactory;
    @Nullable private DefaultTrackSelector preloadTrackSelector;
    @Nullable private Slot currentSlot;
    @Nullable private Slot activeSlot;
    private volatile boolean loadingAllowed = true;
    private volatile long admittedAtMs;
    private boolean released;

    public ExoOffsetPreloader(
            ExoPlayer player,
            LoadControl loadControl,
            BandwidthMeter bandwidthMeter,
            RenderersFactory renderersFactory) {
        this.player = player;
        this.loadControl = loadControl;
        this.bandwidthMeter = bandwidthMeter;
        this.renderersFactory = renderersFactory;
    }

    public boolean preload(
            String targetKey,
            String mediaId,
            PlaySpec spec,
            Result result,
            SiteApi.PreparedVodPlayer prepared,
            long startPositionMs,
            long targetBufferMs,
            long createdAtMs,
            boolean fromLoopback,
            int decode,
            @Nullable ExoAssSession assSession) {
        if (released || player == null || loadControl == null || bandwidthMeter == null || renderersFactory == null
                || targetKey == null || mediaId == null || spec == null || result == null || prepared == null) {
            return false;
        }
        long normalizedStartMs = normalizeStartMs(startPositionMs);
        long normalizedTargetMs = normalizeTargetMs(targetBufferMs);
        Slot existing = currentSlot;
        if (existing != null && existing.isUsable() && existing.targetKey.equals(targetKey)
                && shouldReuseExistingSlot(existing.spec.getUrl(), spec.getUrl(),
                        existing.createdAtMs, createdAtMs, existing.startPositionMs, normalizedStartMs)) {
            return true;
        }
        cancel();
        TrackSelector foregroundSelector = player.getTrackSelector();
        Looper playbackLooper = player.getPlaybackLooper();
        if (foregroundSelector == null || playbackLooper == null) return false;
        var session = PlaybackAutoContextStore.process().snapshot().session();
        var traffic = ExoPreloadTrafficCoordinator.process().acquire(session, ExoPreloadTrafficCoordinator.Source.MEDIA3);
        if (!traffic.active()) return false;
        try {
            RendererCapabilities[] capabilities = new RendererCapabilities[player.getRendererCount()];
            for (int i = 0; i < capabilities.length; i++) capabilities[i] = player.getRenderer(i).getCapabilities();
            DefaultTrackSelector trackSelector = new DefaultTrackSelector(App.get());
            trackSelector.setParameters(foregroundSelector.getParameters());
            preloadTrackSelector = trackSelector;
            MediaItem item = ExoUtil.getExoMediaItem(spec, decode)
                    .buildUpon().setMediaId(mediaId).build();
            MediaSource.Factory sourceFactory = new MediaSourceFactory(new ExoDolbyVisionPlaybackState(), assSession);
            MediaSource innerSource = sourceFactory.createMediaSource(item);
            Slot[] holder = new Slot[1];
            long targetUs = normalizedTargetMs * 1_000L;
            PreloadMediaSource.PreloadControl control = new PreloadMediaSource.PreloadControl() {
                @Override
                public boolean onSourcePrepared(PreloadMediaSource mediaSource) {
                    Slot slot = holder[0];
                    return canLoad(slot);
                }

                @Override
                public boolean onTracksSelected(PreloadMediaSource mediaSource) {
                    Slot slot = holder[0];
                    return canLoad(slot);
                }

                @Override
                public boolean onContinueLoadingRequested(PreloadMediaSource mediaSource, long bufferedDurationUs) {
                    Slot slot = holder[0];
                    if (slot == null) return false;
                    slot.bufferedDurationUs = Math.max(0L, bufferedDurationUs);
                    if (hasReachedBufferTarget(bufferedDurationUs, targetUs)) {
                        if (!slot.ready) {
                            slot.ready = true;
                            if (slot.traffic != null) slot.traffic.close();
                            SpiderDebug.log("exo-next-episode",
                                    "actor=offset-preload phase=buffered startMs=%d bufferedMs=%d targetMs=%d loopback=%s",
                                    slot.startPositionMs, slot.bufferedMs(), slot.targetBufferMs, slot.fromLoopback);
                        }
                        return false;
                    }
                    return canLoad(slot);
                }

                @Override
                public void onUsedByPlayer(PreloadMediaSource mediaSource) {
                    Slot slot = holder[0];
                    if (slot != null) slot.handedOff = true;
                }

                @Override
                public void onLoadedToTheEndOfSource(PreloadMediaSource mediaSource) {
                    Slot slot = holder[0];
                    if (slot != null && !slot.ready) {
                        slot.ready = true;
                        if (slot.traffic != null) slot.traffic.close();
                        SpiderDebug.log("exo-next-episode",
                                "actor=offset-preload phase=loaded_to_end startMs=%d bufferedMs=%d loopback=%s",
                                slot.startPositionMs, slot.bufferedMs(), slot.fromLoopback);
                    }
                }

                @Override
                public void onPreloadError(PreloadException error, PreloadMediaSource mediaSource) {
                    Slot slot = holder[0];
                    if (slot != null) {
                        slot.failed = true;
                        if (slot.traffic != null) slot.traffic.close();
                        SpiderDebug.log("exo-next-episode",
                                "actor=offset-preload phase=error startMs=%d loopback=%s error=%s",
                                slot.startPositionMs, slot.fromLoopback,
                                error == null || error.getCause() == null ? "unknown" : error.getCause().getClass().getSimpleName());
                    }
                }
            };
            PreloadMediaSource.Factory factory = new PreloadMediaSource.Factory(
                    sourceFactory, control, trackSelector, bandwidthMeter,
                    capabilities, loadControl, playbackLooper);
            PreloadMediaSource preloadSource = factory.createMediaSource(innerSource);
            Slot slot = new Slot(targetKey, mediaId, spec, result, prepared, preloadSource,
                    normalizedStartMs, normalizedTargetMs, createdAtMs, fromLoopback);
            slot.session = session;
            slot.predecessor = player.getCurrentMediaItem();
            slot.traffic = traffic;
            holder[0] = slot;
            currentSlot = slot;
            SpiderDebug.log("exo-next-episode",
                    "actor=offset-preload phase=start startMs=%d targetMs=%d loopback=%s",
                    normalizedStartMs, normalizedTargetMs, fromLoopback);
            new android.os.Handler(playbackLooper).post(() -> {
                if (slot.released) return;
                trackSelector.init(() -> { }, bandwidthMeter);
                preloadSource.preload(normalizedStartMs * 1_000L);
            });
            return true;
        } catch (RuntimeException failure) {
            SpiderDebug.log("exo-next-episode",
                    "actor=offset-preload phase=init_failed error=%s",
                    failure.getClass().getSimpleName());
            traffic.close();
            cancel();
            return false;
        }
    }

    @Nullable
    public Slot peekMatching(@Nullable String targetKey) {
        Slot slot = currentSlot;
        if (slot == null || targetKey == null || !slot.isUsable() || !slot.targetKey.equals(targetKey)
                || !samePredecessor(slot.predecessor, player.getCurrentMediaItem())
                || !slot.session.equals(PlaybackAutoContextStore.process().snapshot().session())
                || !SiteApi.matchesQueuedExoVodScope(slot.prepared)) {
            return null;
        }
        return slot;
    }

    @Nullable
    public Slot takeMatching(@Nullable String targetKey) {
        Slot slot = peekMatching(targetKey);
        if (slot == null) return null;
        currentSlot = null;
        slot.handedOff = true;
        if (slot.traffic != null) slot.traffic.close();
        activeSlot = slot;
        return slot;
    }

    private static boolean samePredecessor(@Nullable MediaItem a, @Nullable MediaItem b) {
        if (a == b) return true;
        if (a == null || b == null) return false;
        if (!Objects.equals(a.mediaId, b.mediaId)) return false;
        return a.localConfiguration != null && b.localConfiguration != null
                && Objects.equals(a.localConfiguration.uri, b.localConfiguration.uri);
    }

    public void setLoadingAllowed(boolean allowed) {
        loadingAllowed = allowed;
        admittedAtMs = android.os.SystemClock.elapsedRealtime();
        if (!allowed && currentSlot != null && !currentSlot.isReady()) cancel();
    }

    private boolean canLoad(@Nullable Slot slot) {
        long now = android.os.SystemClock.elapsedRealtime();
        return shouldContinuePreloading(slot, isMemoryPreloadPaused()) && loadingAllowed
                && now >= admittedAtMs && now - admittedAtMs <= 1500;
    }

    private void releasePreloadOwner(@Nullable Slot slot, boolean releaseSource) {
        if (slot == null || slot.preloadOwnerReleased) return;
        slot.preloadOwnerReleased = true;
        if (slot.traffic != null) slot.traffic.close();
        if (releaseSource && !slot.handedOff) slot.mediaSource.releasePreloadMediaSource();
    }

    public void finishHandoff() {
        releasePreloadOwner(activeSlot, false);
        activeSlot = null;
    }

    public void cancel() {
        Slot slot = currentSlot;
        currentSlot = null;
        if (slot != null) {
            slot.released = true;
            releasePreloadOwner(slot, true);
        }
        DefaultTrackSelector selector = preloadTrackSelector;
        preloadTrackSelector = null;
        if (selector != null) new android.os.Handler(player.getPlaybackLooper()).post(selector::release);
    }

    public void release() {
        released = true;
        cancel();
        finishHandoff();
    }

    public static LoadControl withBoundedOffsetPreloading(LoadControl foreground) {
        LoadControl preload = new DefaultLoadControl.Builder()
                .setPlayerTargetBufferBytes(PlayerId.PRELOAD.name, 64 * 1024 * 1024)
                .build();
        return new LoadControl() {
            private LoadControl owner(PlayerId id) { return PlayerId.PRELOAD.equals(id) ? preload : foreground; }
            @Override public void onPrepared(PlayerId id) { owner(id).onPrepared(id); }
            @Override public void onStopped(PlayerId id) { owner(id).onStopped(id); }
            @Override public void onReleased(PlayerId id) { owner(id).onReleased(id); }
            @Override public void onTracksSelected(Parameters p, TrackGroupArray groups, ExoTrackSelection[] tracks) {
                owner(p.playerId).onTracksSelected(p, groups, tracks);
            }
            @Override public Allocator getAllocator(PlayerId id) { return owner(id).getAllocator(id); }
            @Override public long getBackBufferDurationUs(PlayerId id) { return owner(id).getBackBufferDurationUs(id); }
            @Override public boolean retainBackBufferFromKeyframe(PlayerId id) { return owner(id).retainBackBufferFromKeyframe(id); }
            @Override public boolean shouldContinueLoading(Parameters p) {
                return (!PlayerId.PRELOAD.equals(p.playerId) || !isMemoryPreloadPaused()) && owner(p.playerId).shouldContinueLoading(p);
            }
            @Override public boolean shouldStartPlayback(Parameters p) { return owner(p.playerId).shouldStartPlayback(p); }
            @Override public boolean shouldContinuePreloading(PlayerId id, Timeline t, MediaSource.MediaPeriodId period, long bufferedUs) {
                return foreground.shouldContinuePreloading(id, t, period, bufferedUs);
            }
        };
    }
    private static boolean isMemoryPreloadPaused() {
        var session = PlaybackAutoContextStore.process().snapshot().session();
        var memory = ExoMemoryPressureCoordinator.process().currentDecision(session);
        return memory != null && memory.preloadPaused();
    }

    static long normalizeStartMs(long startPositionMs) {
        return Math.max(0L, startPositionMs);
    }

    static long normalizeTargetMs(long targetBufferMs) {
        return Math.min(DEFAULT_TARGET_BUFFER_MS, Math.max(MIN_TARGET_BUFFER_MS,
                targetBufferMs > 0 ? targetBufferMs : DEFAULT_TARGET_BUFFER_MS));
    }

    static boolean shouldReuseExistingSlot(
            @Nullable String existingUrl,
            @Nullable String nextUrl,
            long existingCreatedAtMs,
            long nextCreatedAtMs,
            long existingStartMs,
            long nextStartMs) {
        return Objects.equals(existingUrl, nextUrl)
                && nextCreatedAtMs <= existingCreatedAtMs
                && existingStartMs == nextStartMs;
    }

    static boolean hasReachedBufferTarget(long bufferedDurationUs, long targetBufferUs) {
        return targetBufferUs > 0 && bufferedDurationUs >= targetBufferUs;
    }

    static boolean shouldContinuePreloading(Slot slot, boolean memoryPreloadPaused) {
        return slot != null && !slot.released && !slot.failed && !slot.handedOff && !memoryPreloadPaused;
    }

    /** True for HTTP/IO/parsing errors typically caused by expired signed URLs or closed proxy tasks. */
    public static boolean isRecoverableOffsetPreloadError(@Nullable Throwable error) {
        if (error instanceof PlaybackException playback) {
            int code = playback.errorCode;
            if (code >= PlaybackException.ERROR_CODE_IO_UNSPECIFIED
                    && code <= PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE) {
                return true;
            }
            if (code == PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED
                    || code == PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED
                    || code == PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED
                    || code == PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED) {
                return true;
            }
        }
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof HttpDataSource.InvalidResponseCodeException
                    || cause instanceof HttpDataSource.HttpDataSourceException
                    || cause instanceof IOException) {
                return true;
            }
            if (cause == cause.getCause()) break;
        }
        return false;
    }
}
