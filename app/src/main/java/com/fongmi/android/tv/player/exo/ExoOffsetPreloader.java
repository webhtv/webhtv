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
import androidx.media3.exoplayer.source.WrappingMediaSource;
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
        private PlaySpec spec;
        private Result result;
        private SiteApi.PreparedVodPlayer prepared;
        private final PreloadMediaSource mediaSource;
        private final long startPositionMs;
        private final long targetBufferMs;
        private long createdAtMs;
        private final boolean fromLoopback;
        private volatile long bufferedDurationUs;
        private volatile long durationMs = C.TIME_UNSET;
        private volatile boolean ready;
        private volatile boolean loadedToEnd;
        private volatile boolean failed;
        private volatile boolean handedOff;
        private volatile boolean released;
        private boolean preloadOwnerReleased;
        private PlaybackAutoContext.SessionToken session;
        private MediaItem predecessor;
        private ExoPreloadTrafficCoordinator.Registration traffic;
        private DefaultTrackSelector trackSelector;
        private volatile boolean usedByPlayer;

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
        public long durationMs() { return durationMs; }
        public boolean isLoadedToEnd() { return loadedToEnd; }
        public boolean isReady() { return ready && !failed && !released; }
        public boolean isUsable() { return !failed && !released; }
        public boolean wasUsedByPlayer() { return usedByPlayer; }
    }

    private final ExoPlayer player;
    private final LoadControl loadControl;
    private final BandwidthMeter bandwidthMeter;
    private final RenderersFactory renderersFactory;
    @Nullable private final OffsetPreloadLoadControl offsetPreloadLoadControl;
    @Nullable private Slot currentSlot;
    @Nullable private Slot activeSlot;
    private static final long ADMISSION_WINDOW_MS = 5_000L;
    private volatile boolean loadingAllowed;
    private volatile long admittedAtMs;
    @Nullable private Runnable admissionExpiry;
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
        this.offsetPreloadLoadControl = loadControl instanceof OffsetPreloadLoadControl bounded ? bounded : null;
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
                || targetKey == null || mediaId == null || spec == null || result == null || prepared == null
                || !SiteApi.matchesQueuedExoVodScope(prepared)) {
            return false;
        }
        long normalizedStartMs = normalizeStartMs(startPositionMs);
        long normalizedTargetMs = normalizeTargetMs(targetBufferMs);
        Slot existing = currentSlot;
        if (existing != null && existing == peekMatching(targetKey)
                && sameMediaInput(existing, mediaId, spec, normalizedTargetMs, fromLoopback)
                && shouldReuseExistingSlot(existing.spec.getUrl(), spec.getUrl(),
                        existing.createdAtMs, createdAtMs, existing.startPositionMs, normalizedStartMs)) {
            if (createdAtMs > existing.createdAtMs && SiteApi.canReuseExoPlaylistResult(prepared)) {
                existing.spec = spec;
                existing.result = result;
                existing.prepared = prepared;
                existing.createdAtMs = createdAtMs;
                SpiderDebug.log("exo-next-episode",
                        "actor=offset-preload phase=refreshed_in_place startMs=%d bufferedMs=%d ready=%s",
                        existing.startPositionMs, existing.bufferedMs(), existing.isReady());
            }
            if (isAdmissionFresh(loadingAllowed, admittedAtMs, android.os.SystemClock.elapsedRealtime(), ADMISSION_WINDOW_MS)) {
                setLoadingAllowed(true);
            } else if (!existing.isReady()) {
                cancel();
                return false;
            }
            return true;
        }
        if (!isAdmissionFresh(loadingAllowed, admittedAtMs, android.os.SystemClock.elapsedRealtime(), ADMISSION_WINDOW_MS)) {
            if (existing == null || !existing.isReady()) cancel();
            return false;
        }
        cancel();
        if (offsetPreloadLoadControl != null) offsetPreloadLoadControl.beginOffsetWindow(
                normalizedStartMs * 1_000L, normalizedTargetMs * 1_000L);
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
            MediaItem item = ExoUtil.getExoMediaItem(spec, decode)
                    .buildUpon().setMediaId(mediaId).build();
            MediaSource.Factory sourceFactory = new MediaSourceFactory(new ExoDolbyVisionPlaybackState(), assSession);
            Slot[] holder = new Slot[1];
            MediaSource innerSource = new DurationCaptureMediaSource(sourceFactory.createMediaSource(item), durationMs -> {
                Slot slot = holder[0];
                if (slot != null && durationMs > 0) slot.durationMs = durationMs;
            });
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
                    // Media3 passes mediaPeriod.getBufferedPositionUs() - periodStartPositionUs here (already relative).
                    // LoadControl.shouldContinueLoading receives the absolute position and subtracts windowStartUs itself.
                    Slot slot = holder[0];
                    if (slot == null) return false;
                    slot.bufferedDurationUs = Math.max(0L, bufferedDurationUs);
                    if (isPreloadBufferTargetSatisfied(bufferedDurationUs, targetUs, false)) {
                        if (!slot.ready) {
                            slot.ready = true;
                            if (offsetPreloadLoadControl != null) offsetPreloadLoadControl.endOffsetWindow();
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
                    if (slot != null) {
                        slot.handedOff = true;
                        slot.usedByPlayer = true;
                        if (slot.traffic != null) slot.traffic.close();
                        SpiderDebug.log("exo-next-episode",
                                "actor=offset-preload phase=used_by_player startMs=%d bufferedMs=%d ready=%s",
                                slot.startPositionMs, slot.bufferedMs(), slot.ready);
                    }
                }

                @Override
                public void onLoadedToTheEndOfSource(PreloadMediaSource mediaSource) {
                    Slot slot = holder[0];
                    if (slot != null && !slot.ready) {
                        slot.loadedToEnd = true;
                        slot.ready = true;
                        if (offsetPreloadLoadControl != null) offsetPreloadLoadControl.endOffsetWindow();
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
            slot.trackSelector = trackSelector;
            holder[0] = slot;
            currentSlot = slot;
            setLoadingAllowed(true);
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

    public long peekDurationMs(@Nullable String mediaId) {
        Slot slot = currentSlot;
        if (slot == null || mediaId == null || !slot.isUsable() || !mediaId.equals(slot.mediaId)
                || !samePredecessor(slot.predecessor, player.getCurrentMediaItem())
                || !slot.session.equals(PlaybackAutoContextStore.process().snapshot().session())
                || !SiteApi.matchesQueuedExoVodScope(slot.prepared)) {
            return C.TIME_UNSET;
        }
        return slot.durationMs;
    }

    public void armHandoffFastStart(@Nullable Slot slot) {
        if (offsetPreloadLoadControl == null || slot == null) return;
        offsetPreloadLoadControl.armHandoffFastStart(slot.bufferedMs(), slot.isLoadedToEnd());
    }

    public void clearHandoffFastStart() {
        if (offsetPreloadLoadControl != null) offsetPreloadLoadControl.clearHandoffFastStart();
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

    static long nextAdmissionAt(boolean wasAllowed, boolean allowed, long currentAdmittedAtMs, long nowMs) {
        return allowed ? nowMs : 0L;
    }

    static boolean isAdmissionFresh(boolean allowed, long admittedAtMs, long nowMs, long windowMs) {
        return allowed && admittedAtMs > 0L && nowMs >= admittedAtMs && nowMs - admittedAtMs <= windowMs;
    }

    private void cancelAdmissionExpiry() {
        Runnable expiry = admissionExpiry;
        admissionExpiry = null;
        Looper looper = player == null ? null : player.getPlaybackLooper();
        if (expiry != null && looper != null) new android.os.Handler(looper).removeCallbacks(expiry);
    }

    private void scheduleAdmissionExpiry(long admitted) {
        cancelAdmissionExpiry();
        Looper looper = player == null ? null : player.getPlaybackLooper();
        if (looper == null) return;
        android.os.Handler handler = new android.os.Handler(looper);
        Runnable expiry = new Runnable() {
            @Override public void run() {
                if (!loadingAllowed || admittedAtMs != admitted || currentSlot == null || currentSlot.isReady()) return;
                long now = android.os.SystemClock.elapsedRealtime();
                if (now < admitted || now - admitted < ADMISSION_WINDOW_MS) {
                    handler.postDelayed(this, Math.max(1L, ADMISSION_WINDOW_MS - Math.max(0L, now - admitted)));
                    return;
                }
                setLoadingAllowed(false);
            }
        };
        admissionExpiry = expiry;
        handler.postDelayed(expiry, ADMISSION_WINDOW_MS);
    }

    public void setLoadingAllowed(boolean allowed) {
        if (allowed) {
            admittedAtMs = nextAdmissionAt(loadingAllowed, true, admittedAtMs, android.os.SystemClock.elapsedRealtime());
            loadingAllowed = true;
            scheduleAdmissionExpiry(admittedAtMs);
            return;
        }
        loadingAllowed = false;
        admittedAtMs = 0L;
        cancelAdmissionExpiry();
        if (currentSlot != null && !currentSlot.isReady()) cancel();
    }

    private boolean canLoad(@Nullable Slot slot) {
        long now = android.os.SystemClock.elapsedRealtime();
        return slot != null && slot == currentSlot
                && shouldContinuePreloading(slot, isMemoryPreloadPaused())
                && isAdmissionFresh(loadingAllowed, admittedAtMs, now, ADMISSION_WINDOW_MS);
    }

    private void releasePreloadOwner(@Nullable Slot slot, boolean releaseSource) {
        if (slot == null || slot.preloadOwnerReleased) return;
        slot.preloadOwnerReleased = true;
        if (slot.traffic != null) slot.traffic.close();
        if (releaseSource) {
            try { slot.mediaSource.releasePreloadMediaSource(); } catch (RuntimeException ignored) { }
        }
        DefaultTrackSelector selector = slot.trackSelector;
        slot.trackSelector = null;
        if (selector != null && player != null && player.getPlaybackLooper() != null) {
            new android.os.Handler(player.getPlaybackLooper()).post(selector::release);
        }
    }

    public void finishHandoff() {
        Slot slot = activeSlot;
        if (slot == null) return;
        activeSlot = null;
        if (offsetPreloadLoadControl != null) offsetPreloadLoadControl.endOffsetWindow();
        // Release PlayerId.PRELOAD ownership once the player has attached the source so future releaseSourceInternal frees it.
        releasePreloadOwner(slot, true);
    }

    public void cancel() {
        loadingAllowed = false;
        admittedAtMs = 0L;
        cancelAdmissionExpiry();
        Slot slot = currentSlot;
        currentSlot = null;
        if (slot != null) {
            slot.released = true;
            releasePreloadOwner(slot, true);
        }
        if (offsetPreloadLoadControl != null) offsetPreloadLoadControl.endOffsetWindow();
    }

    public void release() {
        released = true;
        clearHandoffFastStart();
        cancel();
        finishHandoff();
    }

    private static final class DurationCaptureMediaSource extends WrappingMediaSource {
        private final java.util.function.LongConsumer onDuration;
        private final Timeline.Window window = new Timeline.Window();

        DurationCaptureMediaSource(MediaSource mediaSource, java.util.function.LongConsumer onDuration) {
            super(mediaSource);
            this.onDuration = onDuration;
        }

        @Override
        protected void onChildSourceInfoRefreshed(Timeline timeline) {
            if (timeline != null && timeline.getWindowCount() > 0) {
                long durationMs = timeline.getWindow(0, window).getDurationMs();
                if (durationMs > 0 && durationMs != C.TIME_UNSET) onDuration.accept(durationMs);
            }
            super.onChildSourceInfoRefreshed(timeline);
        }
    }

    static final int PRELOAD_TARGET_BUFFER_BYTES = 64 * 1024 * 1024;
    static final int MIN_UNKNOWN_PRELOAD_BYTES = 2 * 1024 * 1024;
    static final int MIN_KNOWN_PRELOAD_BYTES = 512 * 1024;
    static final long HANDOFF_FAST_START_WINDOW_MS = 3_000L;
    static final long HANDOFF_FAST_START_MIN_BUFFER_US = 1_500_000L;

    static final class OffsetPreloadLoadControl implements LoadControl {
        private final LoadControl foreground;
        private final LoadControl preload;
        private volatile boolean windowActive;
        private volatile long windowStartUs;
        private volatile long windowTargetUs;
        private volatile int selectedBitrateBitsPerSecond;
        private volatile int preloadByteBudget = MIN_UNKNOWN_PRELOAD_BYTES;
        private volatile long handoffFastStartUntilMs;
        private volatile boolean handoffFastStartLoadedToEnd;


        OffsetPreloadLoadControl(LoadControl foreground) {
            this.foreground = foreground;
            this.preload = new DefaultLoadControl.Builder()
                    .setPlayerTargetBufferBytes(PlayerId.PRELOAD.name, PRELOAD_TARGET_BUFFER_BYTES)
                    .build();
        }

        void beginOffsetWindow(long startUs, long targetUs) {
            windowStartUs = Math.max(0L, startUs);
            windowTargetUs = Math.max(0L, targetUs);
            selectedBitrateBitsPerSecond = 0;
            preloadByteBudget = MIN_UNKNOWN_PRELOAD_BYTES;
            windowActive = windowTargetUs > 0;
        }

        void endOffsetWindow() { windowActive = false; }

        void armHandoffFastStart(long bufferedMs, boolean loadedToEnd) {
            if (!loadedToEnd && bufferedMs < HANDOFF_FAST_START_MIN_BUFFER_US / 1_000L) {
                clearHandoffFastStart();
                return;
            }
            handoffFastStartLoadedToEnd = loadedToEnd;
            handoffFastStartUntilMs = android.os.SystemClock.elapsedRealtime() + HANDOFF_FAST_START_WINDOW_MS;
        }

        void clearHandoffFastStart() {
            handoffFastStartUntilMs = 0L;
            handoffFastStartLoadedToEnd = false;
        }

        private LoadControl owner(PlayerId id) { return PlayerId.PRELOAD.equals(id) ? preload : foreground; }
        @Override public void onPrepared(PlayerId id) { owner(id).onPrepared(id); }
        @Override public void onStopped(PlayerId id) {
            if (!PlayerId.PRELOAD.equals(id)) clearHandoffFastStart();
            owner(id).onStopped(id);
        }
        @Override public void onReleased(PlayerId id) {
            if (!PlayerId.PRELOAD.equals(id)) clearHandoffFastStart();
            owner(id).onReleased(id);
        }
        @Override public void onTracksSelected(Parameters p, TrackGroupArray groups, ExoTrackSelection[] tracks) {
            owner(p.playerId).onTracksSelected(p, groups, tracks);
            if (PlayerId.PRELOAD.equals(p.playerId)) {
                int declared = selectedBitrateBitsPerSecond(tracks);
                int[] dims = maxSelectedVideoDimensions(tracks);
                long observed = PlaybackAnalyticsListener.getMediaBitrateEstimate().bitrateBitsPerSecond();
                int bitrate = effectivePreloadBitrateBitsPerSecond(declared, dims[0], dims[1], observed);
                selectedBitrateBitsPerSecond = bitrate;
                preloadByteBudget = estimatedOffsetPreloadByteBudget(bitrate, windowTargetUs);
                SpiderDebug.log("exo-next-episode",
                        "actor=offset-preload phase=budget bitrateBps=%d declaredBps=%d observedBps=%d size=%dx%d targetMs=%d byteBudget=%d",
                        bitrate, declared, observed, dims[0], dims[1], windowTargetUs / 1_000L, preloadByteBudget);
            }
        }
        @Override public Allocator getAllocator(PlayerId id) { return owner(id).getAllocator(id); }
        @Override public long getBackBufferDurationUs(PlayerId id) { return owner(id).getBackBufferDurationUs(id); }
        @Override public boolean retainBackBufferFromKeyframe(PlayerId id) { return owner(id).retainBackBufferFromKeyframe(id); }
        @Override public boolean shouldContinueLoading(Parameters p) {
            if (PlayerId.PRELOAD.equals(p.playerId)) {
                // PreloadMediaSource sends absolute mediaPeriod.getBufferedPositionUs() as bufferedDurationUs.
                // Subtract opening offset so >=50s opening does not falsely hit DefaultLoadControl.maxBufferUs.
                if (!windowActive || windowTargetUs <= 0 || isMemoryPreloadPaused()) return false;
                long relativeBufferedUs = Math.max(0L, p.bufferedDurationUs - windowStartUs);
                long allocated = preload.getAllocator(p.playerId).getTotalBytesAllocated();
                return relativeBufferedUs < windowTargetUs
                        && shouldContinuePreloadBytes(allocated, preloadByteBudget, false);
            }
            return foreground.shouldContinueLoading(p);
        }
        @Override public boolean shouldStartPlayback(Parameters p) {
            if (!PlayerId.PRELOAD.equals(p.playerId) && handoffFastStartUntilMs > 0L) {
                long now = android.os.SystemClock.elapsedRealtime();
                if (p.rebuffering || now > handoffFastStartUntilMs) {
                    clearHandoffFastStart();
                } else if (handoffFastStartLoadedToEnd || p.bufferedDurationUs >= HANDOFF_FAST_START_MIN_BUFFER_US) {
                    clearHandoffFastStart();
                    return true;
                }
            }
            return owner(p.playerId).shouldStartPlayback(p);
        }
        @Override public boolean shouldContinuePreloading(PlayerId id, Timeline t, MediaSource.MediaPeriodId period, long bufferedUs) {
            return foreground.shouldContinuePreloading(id, t, period, bufferedUs);
        }
    }

    static int selectedBitrateBitsPerSecond(@Nullable ExoTrackSelection[] selections) {
        if (selections == null) return 0;
        int bitrate = 0;
        for (ExoTrackSelection selection : selections) {
            if (selection == null) continue;
            androidx.media3.common.Format format = selection.getSelectedFormat();
            if (format != null && format.bitrate > bitrate) bitrate = format.bitrate;
        }
        return Math.max(0, bitrate);
    }

    private static int[] maxSelectedVideoDimensions(@Nullable ExoTrackSelection[] selections) {
        int width = 0;
        int height = 0;
        if (selections != null) {
            for (ExoTrackSelection selection : selections) {
                if (selection == null) continue;
                androidx.media3.common.Format format = selection.getSelectedFormat();
                if (format == null) continue;
                if (format.width > width) width = format.width;
                if (format.height > height) height = format.height;
            }
        }
        return new int[]{width, height};
    }

    static int effectivePreloadBitrateBitsPerSecond(int declaredBitsPerSecond, int videoWidth, int videoHeight,
                                                    long observedForegroundBitsPerSecond) {
        long floor = 0L;
        if (videoWidth >= 3500 || videoHeight >= 2000) floor = 10_000_000L;
        else if (videoWidth >= 1200 || videoHeight >= 700) floor = 3_500_000L;
        else if (videoWidth >= 700 || videoHeight >= 400) floor = 1_800_000L;
        long effective = Math.max(Math.max(0L, declaredBitsPerSecond), floor);
        if (observedForegroundBitsPerSecond > 0L) effective = Math.max(effective, observedForegroundBitsPerSecond);
        return (int) Math.min(Integer.MAX_VALUE, effective);
    }

    static int estimatedOffsetPreloadByteBudget(int bitrateBitsPerSecond, long targetDurationUs) {
        if (targetDurationUs <= 0) return MIN_UNKNOWN_PRELOAD_BYTES;
        if (bitrateBitsPerSecond <= 0) return MIN_UNKNOWN_PRELOAD_BYTES;
        long estimate = (long) Math.ceil((bitrateBitsPerSecond * (targetDurationUs / 1_000_000d) / 8d) * 1.25d);
        return (int) Math.max(MIN_KNOWN_PRELOAD_BYTES,
                Math.min(PRELOAD_TARGET_BUFFER_BYTES, estimate));
    }

    public static LoadControl withBoundedOffsetPreloading(LoadControl foreground) {
        return new OffsetPreloadLoadControl(foreground);
    }
    private static boolean isMemoryPreloadPaused() {
        var session = PlaybackAutoContextStore.process().snapshot().session();
        var memory = ExoMemoryPressureCoordinator.process().currentDecision(session);
        return memory != null && memory.preloadPaused();
    }

    static boolean isPreloadBufferTargetSatisfied(long bufferedDurationUs, long targetBufferUs, boolean loadedToEnd) {
        return loadedToEnd || hasReachedBufferTarget(bufferedDurationUs, targetBufferUs);
    }

    static boolean shouldContinuePreloadBytes(long totalBytesAllocated, long maxBytes, boolean memoryPaused) {
        return !memoryPaused && totalBytesAllocated < maxBytes;
    }

    static boolean withinOpeningOffsetPreloadWindow(long offsetMs, long bufferedDurationUs, long targetBufferUs, boolean loadedToEnd) {
        return offsetMs >= 0 && isPreloadBufferTargetSatisfied(bufferedDurationUs, targetBufferUs, loadedToEnd);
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
                && existingStartMs == nextStartMs;
    }

    /** Creation time is freshness metadata, not the identity of the buffered MediaPeriod. */
    static boolean sameMediaInput(Slot existing, String mediaId, PlaySpec next,
                                  long targetMs, boolean loopback) {
        return existing != null && existing.spec != null && existing.isUsable()
                && Objects.equals(existing.mediaId, mediaId)
                && Objects.equals(existing.spec.getHeaders(), next.getHeaders())
                && Objects.equals(existing.spec.getFormat(), next.getFormat())
                && Objects.equals(existing.spec.getDrm(), next.getDrm())
                && ExoUtil.getExoMediaItem(existing.spec, 0).localConfiguration.subtitleConfigurations.equals(
                        ExoUtil.getExoMediaItem(next, 0).localConfiguration.subtitleConfigurations)
                && existing.spec.isParseSource() == next.isParseSource()
                && existing.targetBufferMs == targetMs && existing.fromLoopback == loopback;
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
