package com.fongmi.android.tv.player.engine;

import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
import android.os.Build;

import androidx.media3.common.C;
import androidx.media3.common.Effect;
import androidx.media3.common.Format;
import androidx.media3.common.MediaEdition;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MediaMetadata;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.PlaybackParameters;
import androidx.media3.common.Player;
import androidx.media3.common.Timeline;
import androidx.media3.common.Tracks;
import androidx.media3.exoplayer.ExoPlaybackException;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.source.MediaSource;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.bean.Track;
import com.fongmi.android.tv.player.AudioPlaybackDiagnostics;
import com.fongmi.android.tv.player.PlaybackTrace;
import com.fongmi.android.tv.player.PlaybackResourceClassifier;
import com.fongmi.android.tv.player.audio.PlaybackMediaClock;
import com.fongmi.android.tv.player.audio.PlaybackMediaSignalHub;
import com.fongmi.android.tv.player.exo.ErrorMsgProvider;
import com.fongmi.android.tv.player.exo.ExoAudioOutputState;
import com.fongmi.android.tv.player.exo.ExoAudioSpeedTransition;
import com.fongmi.android.tv.player.exo.ExoSpeedAudioRenderer;
import com.fongmi.android.tv.player.exo.ExoDecoderRuntimeProfiles;
import com.fongmi.android.tv.player.DolbyVisionFormatLabel;
import com.fongmi.android.tv.player.exo.ExoDecoderRuntimeSession;
import com.fongmi.android.tv.player.exo.ExoCompressedAudioDirectPolicy;
import com.fongmi.android.tv.player.exo.ExoDolbyVisionPlaybackState;
import com.fongmi.android.tv.player.exo.ExoFrameSchedulingPlayerSettings;
import com.fongmi.android.tv.player.exo.ExoFrameSchedulingSessionLock;
import com.fongmi.android.tv.api.SiteApi;
import com.fongmi.android.tv.bean.Result;
import com.fongmi.android.tv.player.exo.ExoOffsetPreloader;
import com.fongmi.android.tv.player.exo.ExoUtil;
import com.fongmi.android.tv.player.exo.ass.ExoAssSession;
import com.fongmi.android.tv.player.exo.subtitle.ExoSubtitleSession;
import com.fongmi.android.tv.player.exo.ExoTunnelingProgressWatchdog;
import com.fongmi.android.tv.player.exo.ExoTunnelingRuntimeState;
import com.fongmi.android.tv.player.exo.ExoTunnelingWatchdog;
import com.fongmi.android.tv.player.exo.PlaybackBytePositionDataSource;
import com.fongmi.android.tv.player.exo.MediaSourceFactory;
import com.fongmi.android.tv.player.exo.PlaybackAnalyticsListener;
import com.fongmi.android.tv.player.exo.PreCache;
import com.fongmi.android.tv.player.exo.TrackUtil;
import com.fongmi.android.tv.setting.ExoPerformanceSetting;
import com.fongmi.android.tv.setting.PlaybackPerformanceSetting;
import com.fongmi.android.tv.setting.PlayerSetting;
import com.fongmi.android.tv.setting.PreloadSetting;
import com.fongmi.android.tv.utils.ResUtil;
import com.github.catvod.crawler.SpiderDebug;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

public class ExoPlayerEngine implements PlayerEngine {

    private final ErrorMsgProvider provider;
    private final PreCache preCache;
    private final Set<String> attemptedFormats;
    private final ExoDecoderRuntimeSession decoderRuntimeSession;
    private final ExoCompressedAudioDirectPolicy compressedAudioDirectPolicy;
    private final ExoAudioSpeedTransition audioSpeedTransition = new ExoAudioSpeedTransition();
    private final ExoDolbyVisionPlaybackState dolbyVisionPlaybackState;
    private final ExoFrameSchedulingSessionLock frameSchedulingSessionLock;
    private final PlaybackMediaSignalHub mediaSignals;
    private final PlaybackMediaClock mediaClock;
    private final AtomicBoolean pcmFallbackInProgress = new AtomicBoolean();
    private final AtomicLong pcmFallbackRequestSeq = new AtomicLong();
    private final AtomicLong pcmFallbackScheduledAttempt =
            new AtomicLong(Long.MIN_VALUE);
    private volatile long audioOutputAttemptGeneration;
    private PlaySpec spec;
    private PlaySpec queuedSpec;
    private String queuedMediaId;
    private PlaySpec queuedVod;
    private String queuedVodId;
    private com.fongmi.android.tv.player.exo.LocalProxyPreloadTask.QueueLease queuedProxyLease;
    private com.fongmi.android.tv.player.exo.LocalProxyPreloadTask.QueueLease activeProxyLease;
    private ExoPlayer.PreloadConfiguration previousVodPreload;
    private ExoOffsetPreloader offsetPreloader;
    private PlaySpec activeOffsetPreloadSpec;
    private boolean activeOffsetPreloadRecoveryUsed;
    private String activeFormat;
    private ExoPlayer player;
    private ExoAssSession assSession;
    private ExoSubtitleSession subtitleSession;
    private int decode;
    private boolean playWhenReady;
    private boolean cacheSessionActive;
    private boolean tunnelingFallbackAttempted;
    private boolean tunnelingEnabledForSession;
    private boolean decoderRuntimeEnabledForPlayer;
    private boolean dv7Hdr10FallbackEnabledForPlayer;
    private boolean decoderPrewarmingEnabledForPlayer;
    private boolean dolbyVisionP81RuntimeFailureObserved;
    private boolean dolbyVisionFallbackPreparedForNextStart;
    private PlaySpec dolbyVisionFallbackSpec;
    private ExoFrameSchedulingPlayerSettings frameSchedulingSettings;
    private ExoFrameSchedulingPlayerSettings pendingFrameSchedulingSettings;
    private ExoDecoderRuntimeSession.OutputConfig frameSchedulingOutput;
    private PlaybackResourceClassifier.Classification resourceClassification;
    private long byteSessionSequence = -1;
    private final ExoTunnelingWatchdog tunnelingWatchdog = new ExoTunnelingWatchdog();
    private final ExoTunnelingProgressWatchdog tunnelingProgressWatchdog = new ExoTunnelingProgressWatchdog();
    private final Runnable tunnelingWatchdogRunnable = this::onTunnelingWatchdogTimeout;
    private final Runnable tunnelingProgressWatchdogRunnable = this::checkTunnelingProgress;
    private final Runnable decoderRuntimeStableRunnable = this::onDecoderRuntimeStable;
    private boolean firstFrameRendered;
    private boolean decoderRuntimeStableScheduled;
    private final Player.Listener tunnelingWatchdogListener = new Player.Listener() {
        @Override
        public void onRenderedFirstFrame() {
            firstFrameRendered = true;
            if (SpiderDebug.isEnabled()) {
                var dv = dolbyVisionPlaybackState.snapshot();
                if (dv.sourceFormat() != null) {
                    SpiderDebug.log("exo-dv", "first frame: %s",
                            DolbyVisionFormatLabel.codecText(
                                    getVideoPlaybackDetails(), dv.dualLayerJoined(), dv.rpuElType()));
                }
            }
            recordDecoderRuntimeFirstFrame();
            tunnelingWatchdog.onFirstFrame();
            App.removeCallbacks(tunnelingWatchdogRunnable);
            if (player.isPlaying()) armTunnelingProgressWatchdog();
            armDecoderRuntimeStableWindow();
        }

        @Override
        public void onIsPlayingChanged(boolean isPlaying) {
            if (isPlaying) compressedAudioDirectPolicy.setSelectedAudioFormat(player.getAudioFormat());
            if (isPlaying && firstFrameRendered) {
                armTunnelingProgressWatchdog();
                armDecoderRuntimeStableWindow();
            } else if (!isPlaying) {
                cancelTunnelingProgressWatchdog();
                cancelDecoderRuntimeStableWindow();
            }
        }

        @Override
        public void onTracksChanged(Tracks tracks) {
            compressedAudioDirectPolicy.setSelectedAudioFormat(player.getAudioFormat());
        }

        @Override
        public void onPlaybackStateChanged(int state) {
            if (state == Player.STATE_READY && offsetPreloader != null) offsetPreloader.finishHandoff();
            if (state == Player.STATE_READY && player.isPlaying() && firstFrameRendered) {
                armTunnelingProgressWatchdog();
                armDecoderRuntimeStableWindow();
            } else if (state != Player.STATE_READY) {
                cancelTunnelingProgressWatchdog();
                cancelDecoderRuntimeStableWindow();
            }
        }

        @Override
        public void onPositionDiscontinuity(Player.PositionInfo oldPosition, Player.PositionInfo newPosition, int reason) {
            if (queuedProxyLease != null && newPosition.mediaItem != null
                    && Objects.equals(queuedVodId, newPosition.mediaItem.mediaId)) queuedProxyLease.beginTransition(queuedVodId);
            if (player.isPlaying() && firstFrameRendered) armTunnelingProgressWatchdog();
        }

        @Override
        public void onPlayerError(@androidx.annotation.NonNull PlaybackException error) {
            tunnelingWatchdog.onError();
            App.removeCallbacks(tunnelingWatchdogRunnable);
            cancelTunnelingProgressWatchdog();
            cancelDecoderRuntimeStableWindow();
            logPlaybackError(error);
        }
    };

    /**
     * 失败原因必须无条件进 logcat：release 构建里 SpiderDebug 默认关闭，直播排障
     * （EXO 落到黑屏、随后被降级到其它内核）时曾拿不到 errorCode 与 cause 链。
     */
    private static void logPlaybackError(PlaybackException error) {
        StringBuilder chain = new StringBuilder();
        int depth = 0;
        for (Throwable t = error.getCause(); t != null && depth++ < 8 && chain.length() < 512;
             t = t.getCause() == t ? null : t.getCause()) {
            if (chain.length() > 0) chain.append(" <- ");
            chain.append(t.getClass().getSimpleName());
            if (t.getMessage() != null) chain.append('(').append(t.getMessage().replace('\n', ' ')).append(')');
        }
        android.util.Log.e("TV-exo-error", "code=" + error.getErrorCodeName() + " message=" + error.getMessage()
                + " causeChain=" + chain, error);
    }

    public ExoPlayerEngine(int decode, Player.Listener listener) {
        this(decode, listener, null, null);
    }

    public ExoPlayerEngine(
            int decode,
            Player.Listener listener,
            PlaybackMediaSignalHub mediaSignals,
            PlaybackMediaClock mediaClock) {
        this.mediaSignals = mediaSignals;
        this.mediaClock = mediaClock;
        this.decoderRuntimeSession = ExoDecoderRuntimeProfiles.process().newSession();
        this.compressedAudioDirectPolicy = new ExoCompressedAudioDirectPolicy(App.get());
        this.compressedAudioDirectPolicy.setInitializationFailureListener(
                this::onVendorDirectInitializationFailure);
        this.dolbyVisionPlaybackState = new ExoDolbyVisionPlaybackState();
        this.decoderRuntimeEnabledForPlayer =
                PlaybackPerformanceSetting.isAuto(PlayerSetting.EXO);
        this.dv7Hdr10FallbackEnabledForPlayer =
                PlaybackPerformanceSetting.isDv7Hdr10FallbackEnabled();
        this.decoderPrewarmingEnabledForPlayer =
                PreloadSetting.shouldPrewarmDecoder();
        this.frameSchedulingSettings =
                ExoFrameSchedulingPlayerSettings.capture(decode);
        this.frameSchedulingSessionLock =
                new ExoFrameSchedulingSessionLock(
                        frameSchedulingSettings.decision());
        this.frameSchedulingOutput = ExoDecoderRuntimeProfiles.currentOutput(
                ExoUtil.isTunnelingEnabled(decode, false));
        MediaSourceFactory.acquireCacheSession();
        this.assSession = ExoAssSession.createIfEnabled(App.get(), ExoUtil.isTunnelingEnabled(decode, false));
        this.subtitleSession = new ExoSubtitleSession();
        try {
            ExoUtil.PlayerComponents components = ExoUtil.buildPlayerComponents(
                    decode,
                    listener,
                    false,
                    decoderRuntimeSession,
                    frameSchedulingSettings,
                    dolbyVisionPlaybackState,
                    compressedAudioDirectPolicy,
                    assSession,
                    subtitleSession,
                    mediaSignals,
                    mediaClock,
                    decoderPrewarmingEnabledForPlayer);
            this.player = components.player();
            this.offsetPreloader = new ExoOffsetPreloader(
                    components.player(), components.loadControl(),
                    components.bandwidthMeter(), components.renderersFactory());
        } catch (RuntimeException | Error e) {
            if (assSession != null) assSession.release();
            subtitleSession.release();
            MediaSourceFactory.releaseCacheSession();
            throw e;
        }
        this.cacheSessionActive = true;
        this.provider = new ErrorMsgProvider();
        this.preCache = new PreCache();
        this.attemptedFormats = new HashSet<>();
        this.decode = decode;
        this.tunnelingEnabledForSession = ExoUtil.isTunnelingEnabled(decode, false);
        this.firstFrameRendered = false;
        this.player.addListener(tunnelingWatchdogListener);
    }

    @Override
    public boolean appendVodPlaylistItem(PlaySpec next, String mediaId) {
        return appendVodPlaylistItem(next, mediaId, null);
    }

    public boolean appendVodPlaylistItem(PlaySpec next, String mediaId,
            com.fongmi.android.tv.player.exo.LocalProxyPreloadTask.QueueLease localLease) {
        if (player == null || next == null || queuedVod != null || spec == null || spec.getDrm() != null
                || !com.fongmi.android.tv.setting.PlayerSetting.isAutoPlay()
                || spec.isParseSource() || next.getDrm() != null || next.isParseSource()
                || !com.fongmi.android.tv.setting.PreloadSetting.isNextEpisodePreload()
                || (localLease == null ? !com.fongmi.android.tv.api.SiteApi.usesPreparedTransport(next.getParseResult())
                        : !localLease.matches(next.getUrl(), mediaId))
                || player.getMediaItemCount() != 1 || player.getCurrentMediaItemIndex() != 0
                || player.getCurrentMediaItem() == null || mediaId.equals(player.getCurrentMediaItem().mediaId)
                || player.isCurrentMediaItemLive() || player.isPlayingAd() || player.getShuffleModeEnabled()
                || player.getRepeatMode() != Player.REPEAT_MODE_OFF || player.getVideoFormat() == null
                || MimeTypes.VIDEO_DOLBY_VISION.equals(player.getVideoFormat().sampleMimeType)) return false;
        var hdr = dolbyVisionPlaybackState.snapshot();
        if (hdr.hdr10FallbackActive() || hdr.p81ConversionActive()) return false;
        try {
            MediaItem item = ExoUtil.getExoMediaItem(next, decode).buildUpon().setMediaId(mediaId).build();
            var source = localLease == null ? ExoUtil.createQueuedVodSource(item, assSession)
                    : ExoUtil.createQueuedVodSource(item, assSession, localLease);
            queuedProxyLease = localLease;
            queuedVod = next;
            queuedVodId = mediaId;
            previousVodPreload = player.getPreloadConfiguration();
            player.addMediaSource(source);
            long preloadUs = PreloadSetting.isNextEpisodeAlwaysPreload()
                    ? PreloadSetting.NEXT_EPISODE_OFFSET_PRELOAD_MS * 1_000L
                    : 5_000_000L;
            player.setPreloadConfiguration(new ExoPlayer.PreloadConfiguration(preloadUs));
            return true;
        } catch (RuntimeException refused) {
            cancelVodPlaylistItem();
            return false;
        }
    }

    public boolean hasRenderedVodFrame() {
        return firstFrameRendered;
    }

    @Override
    public VodAdvanceResult advancePreparedVod(PlaySpec next, String mediaId,
            @androidx.annotation.Nullable androidx.media3.mpvplayer.VodMpvQueueTransport transport) {
        if (transport != null || player == null || next == null || spec == null
                || mediaId == null || mediaId.isBlank() || spec.getDrm() != null || next.getDrm() != null
                || spec.isParseSource() || next.isParseSource() || next.getUrl() == null || next.getUrl().isBlank()
                || (!com.fongmi.android.tv.api.SiteApi.usesPreparedTransport(next.getParseResult())
                        && (queuedProxyLease == null || queuedVod != next || !queuedProxyLease.matches(next.getUrl(), mediaId)))
                || player.getCurrentMediaItem() == null || mediaId.equals(player.getCurrentMediaItem().mediaId)
                || player.isCurrentMediaItemLive() || player.isPlayingAd() || player.getShuffleModeEnabled()
                || player.getRepeatMode() != Player.REPEAT_MODE_OFF || player.getVideoFormat() == null
                || MimeTypes.VIDEO_DOLBY_VISION.equals(player.getVideoFormat().sampleMimeType)) {
            return VodAdvanceResult.REJECTED;
        }
        var hdr = dolbyVisionPlaybackState.snapshot();
        if (hdr.hdr10FallbackActive() || hdr.p81ConversionActive()) return VodAdvanceResult.REJECTED;
        if (queuedVod != null || queuedVodId != null) {
            if (queuedVod != next || !Objects.equals(queuedVodId, mediaId)
                    || player.getMediaItemCount() != 2 || player.getCurrentMediaItemIndex() != 0
                    || !mediaId.equals(player.getMediaItemAt(1).mediaId)) return VodAdvanceResult.REJECTED;
            if (queuedProxyLease != null && !queuedProxyLease.beginTransition(mediaId)) return VodAdvanceResult.REJECTED;
            try {
                player.seekToDefaultPosition(1);
                return VodAdvanceResult.PENDING_TRANSITION;
            } catch (RuntimeException refused) {
                MediaItem current = player.getCurrentMediaItem();
                return current != null && mediaId.equals(current.mediaId)
                        ? VodAdvanceResult.PENDING_TRANSITION : VodAdvanceResult.REJECTED;
            }
        }
        if (player.getMediaItemCount() != 1 || player.getCurrentMediaItemIndex() != 0) {
            return VodAdvanceResult.REJECTED;
        }
        start(next, 0, true);
        return VodAdvanceResult.STARTED;
    }

    @Override
    public boolean commitVodPlaylistItem(PlaySpec next, String mediaId) {
        if (player == null || queuedVod != next || !Objects.equals(queuedVodId, mediaId)
                || player.getMediaItemCount() != 2 || player.getCurrentMediaItemIndex() != 1
                || player.getCurrentMediaItem() == null || !mediaId.equals(player.getCurrentMediaItem().mediaId)) return false;
        if (queuedProxyLease != null && !queuedProxyLease.activate(mediaId)) return false;
        closeActiveProxyLease();
        activeProxyLease = queuedProxyLease;
        queuedProxyLease = null;
        restoreVodPreloadConfiguration();
        queuedVod = null;
        queuedVodId = null;
        spec = next;
        activeFormat = next.getFormat();
        resetAttemptedFormats();
        subtitleSession.reset();
        resourceClassification = PlaybackResourceClassifier.classifyRequest(next.getUrl(), next.getFormat(), activeFormat);
        playWhenReady = player.getPlayWhenReady();
        firstFrameRendered = false;
        compressedAudioDirectPolicy.prepareForPlayback(spec.getUrl(), false);
        cancelTunnelingProgressWatchdog();
        cancelDecoderRuntimeStableWindow();
        armTunnelingWatchdog();
        preCache.stop("vod-queue-transition");
        player.removeMediaItems(0, 1);
        return true;
    }

    @Override
    public boolean claimVodQueueRefusal(Throwable error) {
        return queuedVod != null && queuedVodId != null
                && com.fongmi.android.tv.api.SiteApi.isPreparedTransportRefusalFor(error, queuedVodId)
                && (queuedProxyLease != null
                        || com.fongmi.android.tv.api.SiteApi.claimPreparedTransportRefusal(queuedVod.getParseResult(), error));
    }

    public boolean claimLocalProxyPlaybackRefusal(Throwable error, String mediaId) {
        if (activeProxyLease == null || !com.fongmi.android.tv.api.SiteApi.isPreparedTransportRefusalFor(error, mediaId)) return false;
        closeActiveProxyLease();
        return true;
    }

    @Override
    public void cancelVodPlaylistItem() {
        if (queuedVod == null) return;
        restoreVodPreloadConfiguration();
        if (player != null) {
            int nextIndex = player.getCurrentMediaItemIndex() + 1;
            if (nextIndex >= 0 && nextIndex < player.getMediaItemCount()
                    && Objects.equals(queuedVodId, player.getMediaItemAt(nextIndex).mediaId)) {
                player.removeMediaItem(nextIndex);
            }
        }
        queuedVod = null;
        queuedVodId = null;
        if (queuedProxyLease != null) queuedProxyLease.close();
        queuedProxyLease = null;
    }

    private void closeActiveProxyLease() {
        if (activeProxyLease != null) activeProxyLease.close();
        activeProxyLease = null;
    }

    private void restoreVodPreloadConfiguration() {
        if (player != null && previousVodPreload != null) player.setPreloadConfiguration(previousVodPreload);
        previousVodPreload = null;
    }

    public boolean preloadOffsetVod(
            String targetKey,
            String mediaId,
            PlaySpec nextSpec,
            Result result,
            SiteApi.PreparedVodPlayer prepared,
            long startPositionMs,
            long targetBufferMs,
            long createdAtMs,
            boolean fromLoopback) {
        if (offsetPreloader == null || player == null || nextSpec == null
                || !PreloadSetting.isNextEpisodePreload()
                || nextSpec.getDrm() != null || nextSpec.isParseSource()
                || player.isCurrentMediaItemLive() || player.isPlayingAd()
                || player.getRepeatMode() != Player.REPEAT_MODE_OFF) {
            return false;
        }
        return offsetPreloader.preload(targetKey, mediaId, nextSpec, result, prepared,
                startPositionMs, targetBufferMs, createdAtMs, fromLoopback, decode, assSession);
    }

    public void setOffsetPreloadLoadingAllowed(boolean allowed) {
        if (offsetPreloader != null) offsetPreloader.setLoadingAllowed(allowed);
    }

    public void cancelOffsetPreloadVod() {
        if (offsetPreloader != null) offsetPreloader.cancel();
    }

    public boolean hasOffsetPreloadedVod(@androidx.annotation.Nullable String targetKey) {
        return offsetPreloader != null && offsetPreloader.peekMatching(targetKey) != null;
    }

    public long peekOffsetPreloadDurationMs(@androidx.annotation.Nullable String mediaId) {
        return offsetPreloader == null ? C.TIME_UNSET : offsetPreloader.peekDurationMs(mediaId);
    }

    @androidx.annotation.Nullable
    public ExoOffsetPreloader.Slot activateOffsetPreloadedVod(
            String targetKey,
            long startPositionMs,
            boolean playWhenReady) {
        if (offsetPreloader == null || player == null || targetKey == null) return null;
        ExoOffsetPreloader.Slot slot = offsetPreloader.takeMatching(targetKey);
        if (slot == null) return null;
        long position = Math.max(0L, startPositionMs);
        cancelVodPlaylistItem();
        closeActiveProxyLease();
        PlaySpec nextSpec = slot.spec();
        prepareDolbyVisionForStart(nextSpec);
        finishDecoderRuntimeAttempt();
        lockCompatibleFrameSchedulingDecision();
        this.spec = nextSpec;
        this.activeFormat = nextSpec.getFormat();
        this.resourceClassification = PlaybackResourceClassifier.classifyRequest(
                nextSpec.getUrl(), nextSpec.getFormat(), nextSpec.getFormat());
        this.playWhenReady = playWhenReady;
        if (decoderRuntimeEnabledForPlayer) {
            decoderRuntimeSession.beginPlayback(nextSpec.getPlaybackTraceId());
            decoderRuntimeSession.beginAttempt(
                    ExoDecoderRuntimeProfiles.currentOutput(tunnelingEnabledForSession),
                    android.os.SystemClock.elapsedRealtime());
        }
        resetAttemptedFormats();
        compressedAudioDirectPolicy.prepareForPlayback(nextSpec.getUrl(), false);
        firstFrameRendered = false;
        cancelTunnelingProgressWatchdog();
        cancelDecoderRuntimeStableWindow();
        armTunnelingWatchdog();
        dolbyVisionPlaybackState.resetAttempt();
        PlaybackAnalyticsListener.finishSession(player.getCurrentPosition());
        PlaybackAnalyticsListener.beginSession(
                nextSpec.getPlaybackTraceId(),
                frameSchedulingSessionLock.sessionDecision(),
                frameSchedulingOutput,
                frameSchedulingSettings.codecQueueModeLabel());
        byteSessionSequence = PlaybackBytePositionDataSource.resourceSessionSequence();
        ExoPerformanceSetting.beginAutoSession();
        subtitleSession.reset();
        preCache.stop("offset-preload-activate");
        activeOffsetPreloadSpec = nextSpec;
        activeOffsetPreloadRecoveryUsed = false;
        if (!playWhenReady) player.pause();
        SpiderDebug.log("exo-next-episode",
                "actor=offset-preload phase=activated startMs=%d preloadedStartMs=%d bufferedMs=%d ready=%s loopback=%s",
                position, slot.startPositionMs(), slot.bufferedMs(), slot.isReady(), slot.fromLoopback());
        offsetPreloader.armHandoffFastStart(slot);
        player.setMediaSource(slot.mediaSource(), position);
        preCache.start(player, slot.mediaSource().getMediaItem(), nextSpec.getPlaybackTraceId(),
                nextSpec.getPlaybackRoute(), null);
        player.prepare();
        if (playWhenReady) player.play();
        return slot;
    }

    public boolean claimOffsetPreloadRefusal(Throwable error) {
        if (activeOffsetPreloadSpec == null || activeOffsetPreloadSpec != spec
                || activeOffsetPreloadRecoveryUsed
                || !ExoOffsetPreloader.isRecoverableOffsetPreloadError(error)) {
            return false;
        }
        activeOffsetPreloadRecoveryUsed = true;
        activeOffsetPreloadSpec = null;
        return true;
    }

    @Override
    public Player getPlayer() {
        return player;
    }

    public ExoAssSession getAssSession() {
        return assSession;
    }

    public ExoSubtitleSession getSubtitleSession() {
        return subtitleSession;
    }

    @Override
    public void release() {
        invalidateAudioSpeedTransition();
        audioOutputAttemptGeneration++;
        cancelVodPlaylistItem();
        closeActiveProxyLease();
        compressedAudioDirectPolicy.resetOutputProgress();
        Runnable cacheRelease = null;
        if (cacheSessionActive) {
            cacheSessionActive = false;
            cacheRelease = MediaSourceFactory::releaseCacheSession;
        }
        preCache.release(cacheRelease);
        cancelTunnelingWatchdog();
        cancelTunnelingProgressWatchdog();
        cancelDecoderRuntimeStableWindow();
        finishDecoderRuntimeAttempt();
        PlaybackAnalyticsListener.finishSession(player.getCurrentPosition());
        dolbyVisionPlaybackState.reset();
        dolbyVisionP81RuntimeFailureObserved = false;
        dolbyVisionFallbackPreparedForNextStart = false;
        dolbyVisionFallbackSpec = null;
        if (offsetPreloader != null) offsetPreloader.release();
        activeOffsetPreloadSpec = null;
        if (assSession != null) assSession.release();
        subtitleSession.release();
        player.release();
    }

    @Override
    public Player rebuild(Player.Listener listener) {
        invalidateAudioSpeedTransition();
        cancelVodPlaylistItem();
        ExoFrameSchedulingPlayerSettings schedulingSettings =
                settingsForRebuild();
        audioOutputAttemptGeneration++;
        compressedAudioDirectPolicy.resetOutputProgress();
        preCache.stop("engine-rebuild");
        cancelTunnelingWatchdog();
        cancelTunnelingProgressWatchdog();
        cancelDecoderRuntimeStableWindow();
        finishDecoderRuntimeAttempt();
        PlaybackAnalyticsListener.finishSession(player.getCurrentPosition());
        dolbyVisionPlaybackState.resetAttempt();
        if (offsetPreloader != null) offsetPreloader.release();
        activeOffsetPreloadSpec = null;
        if (assSession != null) assSession.release();
        subtitleSession.release();
        player.release();
        PlaybackTrace.log("player-engine", getPlaybackTraceId(), "rebuild decode=%d", decode);
        tunnelingEnabledForSession = ExoUtil.isTunnelingEnabled(decode, tunnelingFallbackAttempted);
        decoderRuntimeEnabledForPlayer =
                PlaybackPerformanceSetting.isAuto(PlayerSetting.EXO);
        dv7Hdr10FallbackEnabledForPlayer =
                PlaybackPerformanceSetting.isDv7Hdr10FallbackEnabled();
        decoderPrewarmingEnabledForPlayer =
                PreloadSetting.shouldPrewarmDecoder();
        frameSchedulingOutput = ExoDecoderRuntimeProfiles.currentOutput(
                tunnelingEnabledForSession);
        assSession = ExoAssSession.createIfEnabled(App.get(), tunnelingEnabledForSession);
        subtitleSession = new ExoSubtitleSession();
        ExoUtil.PlayerComponents components = ExoUtil.buildPlayerComponents(
                decode,
                listener,
                tunnelingFallbackAttempted,
                decoderRuntimeSession,
                schedulingSettings,
                dolbyVisionPlaybackState,
                compressedAudioDirectPolicy,
                assSession,
                subtitleSession,
                mediaSignals,
                mediaClock,
                decoderPrewarmingEnabledForPlayer);
        player = components.player();
        offsetPreloader = new ExoOffsetPreloader(
                components.player(), components.loadControl(),
                components.bandwidthMeter(), components.renderersFactory());
        frameSchedulingSettings = schedulingSettings;
        frameSchedulingSessionLock.onRendererRebuilt(
                schedulingSettings.decision());
        player.addListener(tunnelingWatchdogListener);
        return player;
    }

    public boolean prepareFrameSchedulingForNextPlayback() {
        ExoFrameSchedulingPlayerSettings desired =
                ExoFrameSchedulingPlayerSettings.capture(decode);
        if (!frameSchedulingSettings.samePlayerConfiguration(desired)) {
            pendingFrameSchedulingSettings = desired;
            return true;
        }
        pendingFrameSchedulingSettings = null;
        frameSchedulingSessionLock.lockForNextPlayback(desired.decision());
        return false;
    }

    public boolean requiresDv7Hdr10FallbackRebuild() {
        return dv7Hdr10FallbackEnabledForPlayer
                != PlaybackPerformanceSetting
                .isDv7Hdr10FallbackEnabled();
    }

    public boolean requiresDecoderPrewarmingRebuild() {
        return decoderPrewarmingEnabledForPlayer
                != PreloadSetting.shouldPrewarmDecoder();
    }

    /**
     * Arms the one-shot HDR10 retry for a DV7-to-P8.1 attempt that never renders
     * its first frame. This is deliberately narrower than the decoder-error
     * fallback: the P8.1 conversion must already be active for this session.
     */
    public boolean prepareDv7Hdr10FallbackForFirstFrameTimeout() {
        ExoDolbyVisionPlaybackState.Snapshot snapshot =
                dolbyVisionPlaybackState.snapshot();
        if (!isHard()
                || firstFrameRendered
                || spec == null
                || dolbyVisionPlaybackState.isHdr10FallbackRequested()
                || !(snapshot.p81ConversionActive()
                        || dolbyVisionPlaybackState.isP81ConversionAttempted())
                || dolbyVisionFallbackPreparedForNextStart) {
            return false;
        }
        dolbyVisionFallbackPreparedForNextStart = true;
        dolbyVisionFallbackSpec = spec;
        dolbyVisionPlaybackState.requestHdr10Fallback();
        PlaybackTrace.log(
                "exo-dv",
                getPlaybackTraceId(),
                "first-frame timeout; prepare one-shot HDR10 fallback");
        return true;
    }

    private ExoFrameSchedulingPlayerSettings settingsForRebuild() {
        ExoFrameSchedulingPlayerSettings pending =
                pendingFrameSchedulingSettings;
        pendingFrameSchedulingSettings = null;
        if (pending != null) return pending;
        String specTraceId = spec == null
                ? PlaybackTrace.NONE
                : PlaybackTrace.normalize(spec.getPlaybackTraceId());
        if (spec != null
                && !PlaybackTrace.NONE.equals(specTraceId)
                && specTraceId.equals(
                PlaybackAnalyticsListener.getPlaybackTraceId())) {
            return frameSchedulingSettings.withDecision(
                    frameSchedulingSessionLock.sessionDecision());
        }
        return ExoFrameSchedulingPlayerSettings.capture(decode);
    }

    public boolean disableTunnelingForSession() {
        // A confirmed P8.1 decoder failure must retry as HDR10, not rebuild the
        // same failing P8.1 path once merely to disable tunneling.
        if (dolbyVisionP81RuntimeFailureObserved
                || !tunnelingEnabledForSession
                || tunnelingFallbackAttempted) return false;
        tunnelingFallbackAttempted = true;
        tunnelingEnabledForSession = false;
        frameSchedulingOutput = ExoDecoderRuntimeProfiles.currentOutput(false);
        cancelTunnelingProgressWatchdog();
        cancelTunnelingWatchdog();
        int failures = ExoTunnelingRuntimeState.recordFailure(ExoUtil.getTunnelingRuntimeKey(decode));
        PlaybackTrace.log("exo-tunnel", getPlaybackTraceId(), "disable tunneling for current session");
        PlaybackTrace.log("exo-tunnel", getPlaybackTraceId(), "runtime failure count=%d blacklisted=%s", failures, failures >= ExoTunnelingRuntimeState.BLACKLIST_THRESHOLD);
        return true;
    }

    private void armTunnelingWatchdog() {
        if (!tunnelingEnabledForSession) return;
        tunnelingWatchdog.arm(android.os.SystemClock.elapsedRealtime());
        App.post(tunnelingWatchdogRunnable, ExoTunnelingWatchdog.FIRST_FRAME_TIMEOUT_MS);
    }

    private void cancelTunnelingWatchdog() {
        tunnelingWatchdog.reset();
        App.removeCallbacks(tunnelingWatchdogRunnable);
    }

    private void armTunnelingProgressWatchdog() {
        if (!tunnelingEnabledForSession || !firstFrameRendered || !player.isPlaying() || player.getPlaybackState() != Player.STATE_READY) return;
        tunnelingProgressWatchdog.arm(android.os.SystemClock.elapsedRealtime(), player.getCurrentPosition());
        App.post(tunnelingProgressWatchdogRunnable, 1_000L);
    }

    private void cancelTunnelingProgressWatchdog() {
        tunnelingProgressWatchdog.reset();
        App.removeCallbacks(tunnelingProgressWatchdogRunnable);
    }

    private void armDecoderRuntimeStableWindow() {
        if (!decoderRuntimeEnabledForPlayer
                || !isHard()
                || decoderRuntimeStableScheduled
                || !firstFrameRendered
                || !player.isPlaying()
                || player.getPlaybackState() != Player.STATE_READY) {
            return;
        }
        decoderRuntimeStableScheduled = true;
        App.post(
                decoderRuntimeStableRunnable,
                ExoDecoderRuntimeSession.STABLE_PLAYBACK_WINDOW_MS);
    }

    private void cancelDecoderRuntimeStableWindow() {
        decoderRuntimeStableScheduled = false;
        App.removeCallbacks(decoderRuntimeStableRunnable);
    }

    private void onDecoderRuntimeStable() {
        decoderRuntimeStableScheduled = false;
        if (!decoderRuntimeEnabledForPlayer
                || !isHard()
                || !firstFrameRendered
                || !player.isPlaying()
                || player.getPlaybackState() != Player.STATE_READY) {
            return;
        }
        decoderRuntimeSession.recordStable(
                currentDecoderRuntimeEvidence(),
                android.os.SystemClock.elapsedRealtime(),
                System.currentTimeMillis());
    }

    private void recordDecoderRuntimeFirstFrame() {
        if (!decoderRuntimeEnabledForPlayer || !isHard()) return;
        decoderRuntimeSession.recordFirstFrame(
                currentDecoderRuntimeEvidence(),
                System.currentTimeMillis());
    }

    private void checkTunnelingProgress() {
        if (!tunnelingEnabledForSession || !firstFrameRendered || !player.isPlaying() || player.getPlaybackState() != Player.STATE_READY) return;
        long nowMs = android.os.SystemClock.elapsedRealtime();
        long positionMs = player.getCurrentPosition();
        if (tunnelingProgressWatchdog.shouldTimeout(nowMs, positionMs)) {
            long position = Math.max(0, positionMs);
            boolean wasPlayWhenReady = player.getPlayWhenReady();
            if (!disableTunnelingForSession()) return;
            PlaybackTrace.log("exo-tunnel", getPlaybackTraceId(), "progress watchdog fallback position=%d", position);
            player.stop();
            startInternal(position, wasPlayWhenReady);
            return;
        }
        tunnelingProgressWatchdog.observe(nowMs, positionMs);
        App.post(tunnelingProgressWatchdogRunnable, 1_000L);
    }

    private void onTunnelingWatchdogTimeout() {
        if (!tunnelingWatchdog.shouldTimeout(android.os.SystemClock.elapsedRealtime())) return;
        long position = Math.max(0, player.getCurrentPosition());
        boolean wasPlayWhenReady = player.getPlayWhenReady();
        if (!disableTunnelingForSession()) return;
        PlaybackTrace.log("exo-tunnel", getPlaybackTraceId(), "first-frame watchdog fallback position=%d", position);
        player.stop();
        startInternal(position, wasPlayWhenReady);
    }

    @Override
    public boolean isRepeatOne() {
        return player.getRepeatMode() == Player.REPEAT_MODE_ONE;
    }

    @Override
    public void setRepeatOne(boolean repeat) {
        player.setRepeatMode(repeat ? Player.REPEAT_MODE_ONE : Player.REPEAT_MODE_OFF);
    }

    @Override
    public int getDecode() {
        return decode;
    }

    @Override
    public void setDecode(int decode) {
        this.decode = decode;
    }

    @Override
    public boolean isHard() {
        return decode == HARD;
    }

    @Override
    public String getDecodeText() {
        return ResUtil.getStringArray(R.array.select_decode)[decode];
    }

    @Override
    public String getRenderDiagnostics() {
        String key = ExoUtil.getTunnelingRuntimeKey(decode);
        int failures = ExoTunnelingRuntimeState.failureCount(key);
        return String.format(Locale.US, "tunnel requested %s / fallback %s / failures %d / blacklisted %s",
                tunnelingEnabledForSession ? "yes" : "no",
                tunnelingFallbackAttempted ? "yes" : "no",
                failures,
                ExoTunnelingRuntimeState.isBlacklisted(key) ? "yes" : "no");
    }

    @Override
    public void start(PlaySpec spec) {
        start(spec, true);
    }

    @Override
    public void start(PlaySpec spec, boolean playWhenReady) {
        if (this.spec != spec) closeActiveProxyLease();
        prepareDolbyVisionForStart(spec);
        finishDecoderRuntimeAttempt();
        lockCompatibleFrameSchedulingDecision();
        this.spec = spec;
        this.activeFormat = spec.getFormat();
        this.resourceClassification = PlaybackResourceClassifier.classifyRequest(spec.getUrl(), spec.getFormat(), spec.getFormat());
        this.playWhenReady = playWhenReady;
        if (decoderRuntimeEnabledForPlayer) {
            decoderRuntimeSession.beginPlayback(spec.getPlaybackTraceId());
        }
        resetAttemptedFormats();
        PlaybackTrace.log("player-engine", getPlaybackTraceId(), "start decode=%d format=%s play=%s headers=%s urlLen=%d", decode, spec.getFormat(), playWhenReady, spec.getHeaders() == null ? 0 : spec.getHeaders().size(), spec.getUrl() == null ? 0 : spec.getUrl().length());
        startInternal(C.TIME_UNSET, playWhenReady);
    }

    @Override
    public void start(PlaySpec spec, long position, boolean playWhenReady) {
        if (this.spec != spec) closeActiveProxyLease();
        prepareDolbyVisionForStart(spec);
        finishDecoderRuntimeAttempt();
        lockCompatibleFrameSchedulingDecision();
        this.spec = spec;
        this.activeFormat = spec.getFormat();
        this.resourceClassification = PlaybackResourceClassifier.classifyRequest(spec.getUrl(), spec.getFormat(), spec.getFormat());
        this.playWhenReady = playWhenReady;
        if (decoderRuntimeEnabledForPlayer) {
            decoderRuntimeSession.beginPlayback(spec.getPlaybackTraceId());
        }
        resetAttemptedFormats();
        PlaybackTrace.log("player-engine", getPlaybackTraceId(), "start decode=%d format=%s position=%d play=%s headers=%s urlLen=%d", decode, spec.getFormat(), position, playWhenReady, spec.getHeaders() == null ? 0 : spec.getHeaders().size(), spec.getUrl() == null ? 0 : spec.getUrl().length());
        startInternal(position, playWhenReady);
    }

    @Override
    public boolean supportsPlaylistQueue() {
        return player != null && PreCache.isPlaylistPreloadEnabled()
                && ExoUtil.supportsPlaylistPreload(player)
                && !player.isCurrentMediaItemLive()
                && !player.getShuffleModeEnabled()
                && player.getRepeatMode() == Player.REPEAT_MODE_OFF
                && !dolbyVisionPlaybackState.snapshot().hdr10FallbackActive()
                && !dolbyVisionPlaybackState.snapshot().p81ConversionActive()
                && !dolbyVisionPlaybackState.isHdr10FallbackRequested()
                && !dolbyVisionPlaybackState.isP81ConversionAttempted();
    }

    @Override
    public boolean appendPlaylistItem(PlaySpec queuedSpec, String mediaId) {
        if (!supportsPlaylistQueue() || queuedSpec == null || mediaId == null || mediaId.isBlank()) return false;
        // Only an empty next slot is appendable. Consumed items are removed at commit,
        // never by a later append (which could transiently grow the playlist to three).
        if (queuedMediaId != null || player.getCurrentMediaItemIndex() != 0
                || player.getMediaItemCount() != 1
                || mediaId.equals(player.getCurrentMediaItem().mediaId)
                || queuedSpec.getDrm() != null || queuedSpec.isParseSource()) return false;
        try {
            MediaItem item = ExoUtil.getMediaItem(queuedSpec, decode, mediaId);
            // The future extractor must not mutate the active renderer's DV state.
            MediaSource source = ExoUtil.createMediaSource(item, new ExoDolbyVisionPlaybackState());
            // Queue success is intentionally only this append. Do not call stop, clear,
            // setMediaItem, setMediaSource, prepare, or rebuild the active player here.
            player.addMediaSource(source);
            this.queuedSpec = queuedSpec.copyWithFormat(queuedSpec.getFormat());
            this.queuedMediaId = mediaId;
            return true;
        } catch (RuntimeException error) {
            PlaybackTrace.log(
                    "player-engine",
                    getPlaybackTraceId(),
                    "playlist append failed mediaId=%s error=%s",
                    mediaId,
                    error.getClass().getSimpleName());
            return false;
        }
    }

    @Override
    public boolean removePlaylistItemsAfterCurrent() {
        if (player == null) return false;
        preCache.setPlaylistPreloadDurationMs(player, 0);
        queuedSpec = null;
        queuedMediaId = null;
        int currentIndex = player.getCurrentMediaItemIndex();
        int itemCount = player.getMediaItemCount();
        if (currentIndex < 0 || currentIndex >= itemCount) return false;
        if (currentIndex + 1 < itemCount) player.removeMediaItems(currentIndex + 1, itemCount);
        return true;
    }

    @Override
    public boolean setPlaylistPreloadDurationMs(long durationMs) {
        if (player == null) return false;
        if (durationMs > 0 && (!supportsPlaylistQueue() || queuedMediaId == null)) return false;
        return preCache.setPlaylistPreloadDurationMs(player, durationMs);
    }

    @Override
    public boolean commitPlaylistTransition(PlaySpec nextSpec) {
        if (player == null || nextSpec == null || queuedSpec == null
                || player.getCurrentMediaItem() == null
                || !Objects.equals(queuedMediaId, player.getCurrentMediaItem().mediaId)
                || !Objects.equals(queuedSpec.getKey(), nextSpec.getKey())
                || !Objects.equals(queuedSpec.getUrl(), nextSpec.getUrl())
                || !Objects.equals(queuedSpec.getHeaders(), nextSpec.getHeaders())
                || player.getCurrentMediaItemIndex() != 1
                || player.getMediaItemCount() != 2) return false;
        preCache.setPlaylistPreloadDurationMs(player, 0);
        spec = nextSpec;
        queuedSpec = null;
        queuedMediaId = null;
        attemptedFormats.clear();
        attemptedFormats.add(nextSpec.getFormat());
        prepareDolbyVisionForStart(nextSpec);
        activeFormat = nextSpec.getFormat();
        playWhenReady = player.getPlayWhenReady();
        resourceClassification = PlaybackResourceClassifier.classifyRequest(
                nextSpec.getUrl(), nextSpec.getFormat(), nextSpec.getFormat());
        preCache.onMediaItemTransition(
                player,
                player.getCurrentMediaItem(),
                nextSpec.getPlaybackTraceId(),
                nextSpec.getPlaybackRoute());
        // This is a playlist mutation, not a new playback start. It also makes the
        // slot available before the UI can enqueue the following episode.
        player.removeMediaItems(0, 1);
        return true;
    }

    @Override
    public void restart(PlaySpec spec, long position, boolean playWhenReady) {
        prepareDolbyVisionForStart(spec);
        finishDecoderRuntimeAttempt();
        this.spec = spec;
        this.activeFormat = spec.getFormat();
        this.resourceClassification = PlaybackResourceClassifier.classifyRequest(spec.getUrl(), spec.getFormat(), spec.getFormat());
        this.playWhenReady = playWhenReady;
        if (decoderRuntimeEnabledForPlayer) {
            decoderRuntimeSession.beginPlayback(spec.getPlaybackTraceId());
        }
        resetAttemptedFormats();
        PlaybackTrace.log("player-engine", getPlaybackTraceId(), "restart decode=%d format=%s position=%d play=%s headers=%s urlLen=%d", decode, spec.getFormat(), position, playWhenReady, spec.getHeaders() == null ? 0 : spec.getHeaders().size(), spec.getUrl() == null ? 0 : spec.getUrl().length());
        preCache.stop("engine-restart");
        player.stop();
        startInternal(position, playWhenReady);
    }

    private void lockCompatibleFrameSchedulingDecision() {
        ExoFrameSchedulingPlayerSettings desired =
                ExoFrameSchedulingPlayerSettings.capture(decode);
        if (frameSchedulingSettings.samePlayerConfiguration(desired)) {
            frameSchedulingSessionLock.lockForNextPlayback(
                    desired.decision());
        }
    }

    @Override
    public void stop() {
        audioOutputAttemptGeneration++;
        cancelVodPlaylistItem();
        cancelOffsetPreloadVod();
        activeOffsetPreloadSpec = null;
        compressedAudioDirectPolicy.resetOutputProgress();
        preCache.stop("player-stop");
        cancelDecoderRuntimeStableWindow();
        finishDecoderRuntimeAttempt();
        PlaybackAnalyticsListener.finishSession(player.getCurrentPosition());
        subtitleSession.reset();
        player.stop();
    }

    @Override
    public void setMetadata(MediaMetadata data) {
        MediaItem current = player.getCurrentMediaItem();
        if (current != null) player.replaceMediaItem(player.getCurrentMediaItemIndex(), current.buildUpon().setMediaMetadata(data).build());
    }

    @Override
    public boolean isLive() {
        return TimelineStreamKindPolicy.isLive(player.getDuration(), player.isCurrentMediaItemLive());
    }

    @Override
    public boolean isVod() {
        return TimelineStreamKindPolicy.isVod(player.getDuration(), player.isCurrentMediaItemLive());
    }

    @Override
    public PlaybackResourceClassifier.Classification getResourceClassification() {
        PlaybackResourceClassifier.Classification current = resourceClassification;
        if (current == null) {
            current = PlaybackResourceClassifier.classifyRequest(spec == null ? null : spec.getUrl(), spec == null ? null : spec.getFormat(), spec == null ? null : spec.getFormat());
        }
        if (byteSessionSequence >= 0 && PlaybackBytePositionDataSource.resourceSessionSequence() == byteSessionSequence) {
            PlaybackResourceClassifier.Classification observed = PlaybackBytePositionDataSource.latestResourceClassification();
            current = PlaybackResourceClassifier.merge(current, observed);
        }
        if (player == null) return current;
        try {
            return PlaybackResourceClassifier.observePlayer(current, player.isCurrentMediaItemLive(), player.getDuration());
        } catch (Throwable ignored) {
            return current;
        }
    }

    @Override
    public void setTrack(List<Track> tracks) {
        List<Track> allowed = new ArrayList<>(tracks.size());
        for (Track track : tracks) {
            if (subtitleSession.canSelectPrimary(player, track)) allowed.add(track);
        }
        if (!allowed.isEmpty()) TrackUtil.setTrackSelection(player, allowed);
    }

    @Override
    public void resetTrack() {
        subtitleSession.reset();
        TrackUtil.reset(player);
    }

    @Override
    public boolean supportsSecondarySubtitle() {
        return true;
    }

    @Override
    public boolean isPrimarySubtitleSelected(Format format) {
        return subtitleSession.isPrimarySelected(format);
    }

    @Override
    public boolean isSecondarySubtitleSelected(Format format) {
        return subtitleSession.isSecondarySelected(format);
    }

    @Override
    public void setSecondarySubtitleTrack(Track track) {
        boolean selected = subtitleSession.selectSecondary(player, track);
        PlaybackTrace.log("exo-subtitle", getPlaybackTraceId(), "role=secondary accepted=%s disabled=%s",
                selected, track == null || track.isDisabled());
    }

    @Override
    public void restoreVideoTrack() {
        TrackUtil.enable(player, C.TRACK_TYPE_VIDEO);
    }

    @Override
    public boolean haveTrack(int type) {
        return TrackUtil.count(getCurrentTracks(), type) > 0;
    }

    @Override
    public Tracks getCurrentTracks() {
        return player.getCurrentTracks();
    }

    @Override
    public boolean supportsVideoEffects() {
        return true;
    }

    @Override
    public void setVideoEffects(List<Effect> effects) {
        if (SpiderDebug.isEnabled()) {
            Format format = getVideoFormat();
            SpiderDebug.log("lut-exo", "set effects=%d state=%d position=%d video=%s",
                    effects == null ? 0 : effects.size(),
                    player.getPlaybackState(),
                    player.getCurrentPosition(),
                    format == null ? "unknown" : format.width + "x" + format.height + "/" + format.sampleMimeType);
        }
        player.setVideoEffects(effects);
        com.fongmi.android.tv.player.exo.ExoDiagnosticCollector.effects(player, effects);
    }

    @Override
    public Format getVideoFormat() {
        return player.getVideoFormat();
    }

    @Override
    public PlaybackFactsSnapshot getPlaybackFactsSnapshot() {
        PlaybackAnalyticsListener.Snapshot analytics = PlaybackAnalyticsListener.getSnapshot();
        boolean currentAnalyticsSession = !PlaybackTrace.NONE.equals(getPlaybackTraceId())
                && getPlaybackTraceId().equals(PlaybackAnalyticsListener.getPlaybackTraceId());
        Format analyticsVideo = currentAnalyticsSession ? analytics.videoFormat() : null;
        Format analyticsAudio = currentAnalyticsSession ? analytics.audioFormat() : null;
        Format selectedVideo = analyticsVideo != null
                ? analyticsVideo : TrackUtil.explicitlySelectedFormat(getCurrentTracks(), C.TRACK_TYPE_VIDEO);
        Format selectedAudio = analyticsAudio != null
                ? analyticsAudio : TrackUtil.explicitlySelectedFormat(getCurrentTracks(), C.TRACK_TYPE_AUDIO);
        return new PlaybackFactsSnapshot(
                selectedVideo,
                selectedAudio,
                analyticsVideo,
                analyticsAudio,
                currentAnalyticsSession ? analytics.videoDecoderName() : "",
                currentAnalyticsSession ? analytics.audioDecoderName() : "",
                DecoderKind.UNKNOWN,
                null,
                "",
                "",
                currentAnalyticsSession ? tunnelingEnabledForSession : null);
    }

    @Override
    public AudioPlaybackDiagnostics.Snapshot getAudioPlaybackDiagnostics() {
        PlaybackAnalyticsListener.Snapshot analytics =
                PlaybackAnalyticsListener.getSnapshot();
        boolean currentAnalyticsSession = !PlaybackTrace.NONE.equals(
                getPlaybackTraceId()) && getPlaybackTraceId().equals(
                PlaybackAnalyticsListener.getPlaybackTraceId());
        Format selected = currentAnalyticsSession && analytics.audioFormat() != null
                ? analytics.audioFormat()
                : TrackUtil.explicitlySelectedFormat(getCurrentTracks(), C.TRACK_TYPE_AUDIO);
        AudioPlaybackDiagnostics.Track original =
                AudioPlaybackDiagnostics.track(selected, "");
        ExoAudioOutputState.Snapshot output =
                currentAnalyticsSession
                        ? compressedAudioDirectPolicy.getAudioOutputSnapshot()
                        : ExoAudioOutputState.Snapshot.empty();
        String decoderName = currentAnalyticsSession
                ? analytics.audioDecoderName() : "";
        PlaybackException error = player == null ? null : player.getPlayerError();
        if (isAudioDiagnosticsFailure(error, selected)) {
            AudioPlaybackDiagnostics.FailureReason failureReason =
                    AudioPlaybackDiagnostics.failureReason(error.errorCode);
            AudioPlaybackDiagnostics.DecodeMode attemptedDecode = audioDecodeMode(
                    original, decoderName);
            AudioPlaybackDiagnostics.OutputMode attemptedOutput = output.offload()
                    ? AudioPlaybackDiagnostics.OutputMode.OFFLOAD
                    : AudioPlaybackDiagnostics.OutputMode.UNKNOWN;
            return new AudioPlaybackDiagnostics.Snapshot(original, original,
                    attemptedDecode, decoderName, attemptedOutput, 0, 0, false,
                    "", AudioPlaybackDiagnostics.lastAttemptLevel(
                            failureReason, attemptedOutput, attemptedDecode),
                    AudioPlaybackDiagnostics.RuntimeState.FAILED, failureReason);
        }
        if (!output.initialized()) {
            return new AudioPlaybackDiagnostics.Snapshot(original, original,
                    AudioPlaybackDiagnostics.DecodeMode.UNKNOWN,
                    decoderName,
                    AudioPlaybackDiagnostics.OutputMode.UNKNOWN,
                    0, 0, false, "");
        }
        AudioPlaybackDiagnostics.OutputMode outputMode = output.offload()
                ? AudioPlaybackDiagnostics.OutputMode.OFFLOAD
                : androidx.media3.common.util.Util.isEncodingLinearPcm(output.encoding())
                ? AudioPlaybackDiagnostics.OutputMode.PCM
                : AudioPlaybackDiagnostics.OutputMode.PASSTHROUGH;
        AudioPlaybackDiagnostics.Track active = outputMode
                == AudioPlaybackDiagnostics.OutputMode.PCM
                ? original
                : AudioPlaybackDiagnostics.encodedTrack(original, output.encoding());
        String reason = isDtsCoreDowngrade(original, active)
                ? "dts-hd-core" : "";
        AudioPlaybackDiagnostics.DecodeMode decodeMode = outputMode
                == AudioPlaybackDiagnostics.OutputMode.PCM
                ? audioDecodeMode(active, decoderName)
                : AudioPlaybackDiagnostics.DecodeMode.NONE;
        return new AudioPlaybackDiagnostics.Snapshot(original, active,
                decodeMode, decoderName, outputMode, output.channels(),
                output.sampleRate(), output.tunneling(), reason);
    }

    public boolean isTunnelingEnabledForSession() {
        return tunnelingEnabledForSession;
    }

    /**
     * Forwards the rate the app is applying so the compressed-direct policy can refuse a vendor
     * output that cannot implement it. Must happen before the player applies the parameters: the
     * format/output claim is decided during configuration, not by the rate value seen later.
     */
    public void setPlaybackSpeed(float speed) {
        compressedAudioDirectPolicy.setSpeedPcmEnabled(!tunnelingEnabledForSession);
        compressedAudioDirectPolicy.setPlaybackSpeed(speed);
    }

    public boolean applyPlaybackParametersForSpeed(PlaybackParameters parameters, Runnable rejected) {
        compressedAudioDirectPolicy.setSpeedPcmEnabled(!tunnelingEnabledForSession);
        ExoAudioSpeedTransition.Request request = audioSpeedTransition.request(parameters);
        if (tunnelingEnabledForSession) return false;
        ExoSpeedAudioRenderer audio = compressedAudioDirectPolicy.getSpeedAudioRenderer();
        if (audio == null || (!audio.needsPcmTransition() && !audioSpeedTransition.pending())) {
            compressedAudioDirectPolicy.setPlaybackSpeed(parameters.speed);
            return false;
        }
        audioSpeedTransition.begin(request);
        ExoPlayer expectedPlayer = player;
        long expectedAttempt = audioOutputAttemptGeneration;
        audio.setSpeedListener(new ExoSpeedAudioRenderer.Listener() {
            @Override
            public void onReady(ExoAudioSpeedTransition.Request ready) {
                App.post(() -> {
                    if (player != expectedPlayer || audioOutputAttemptGeneration != expectedAttempt
                            || !audioSpeedTransition.complete(ready)) return;
                    expectedPlayer.setPlaybackParameters(ready.parameters());
                    PlaybackTrace.log("exo-audio-direct", getPlaybackTraceId(),
                            "speed pcm-configured=%.3f generation=%d", ready.parameters().speed, ready.generation());
                });
            }

            @Override
            public void onUnavailable(ExoAudioSpeedTransition.Request unavailable) {
                App.post(() -> {
                    if (player != expectedPlayer || audioOutputAttemptGeneration != expectedAttempt
                            || !audioSpeedTransition.complete(unavailable)) return;
                    PlaybackTrace.log("exo-audio-direct", getPlaybackTraceId(),
                            "speed pcm-unavailable=%.3f generation=%d", unavailable.parameters().speed,
                            unavailable.generation());
                    rejected.run();
                });
            }
        });
        expectedPlayer.createMessage(audio).setType(ExoSpeedAudioRenderer.MSG_SET_AUDIO_SPEED)
                .setPayload(request).send();
        return true;
    }

    private void invalidateAudioSpeedTransition() {
        audioSpeedTransition.invalidate();
        compressedAudioDirectPolicy.setPcmSpeedTransitionPending(false);
        ExoSpeedAudioRenderer audio = compressedAudioDirectPolicy.getSpeedAudioRenderer();
        if (audio != null) audio.setSpeedListener(null);
    }

    private boolean isAudioDiagnosticsFailure(PlaybackException error, Format selectedAudio) {
        if (error == null) return false;
        if (isAudioOutputFailure(error)) return true;
        AudioPlaybackDiagnostics.FailureReason reason =
                AudioPlaybackDiagnostics.failureReason(error.errorCode);
        if (reason != AudioPlaybackDiagnostics.FailureReason.DECODER_INIT
                && reason != AudioPlaybackDiagnostics.FailureReason.DECODER_RUNTIME) {
            return false;
        }
        if (error instanceof ExoPlaybackException exoError
                && exoError.type == ExoPlaybackException.TYPE_RENDERER) {
            if (exoError.rendererFormat != null) {
                return MimeTypes.isAudio(exoError.rendererFormat.sampleMimeType);
            }
            return TrackUtil.explicitlySelectedFormat(
                    getCurrentTracks(), C.TRACK_TYPE_VIDEO) == null;
        }
        return selectedAudio != null && MimeTypes.isAudio(selectedAudio.sampleMimeType);
    }

    @Override
    public VideoPlaybackDetails getVideoPlaybackDetails() {
        PlaybackAnalyticsListener.Snapshot analytics =
                PlaybackAnalyticsListener.getSnapshot();
        boolean currentAnalyticsSession = !PlaybackTrace.NONE.equals(
                getPlaybackTraceId()) && getPlaybackTraceId().equals(
                PlaybackAnalyticsListener.getPlaybackTraceId());
        ExoDolbyVisionPlaybackState.Snapshot fallback =
                dolbyVisionPlaybackState.snapshot();
        boolean transformed = fallback.hdr10FallbackActive()
                || fallback.p81ConversionActive()
                || fallback.nativePassthroughActive();
        Format selected = TrackUtil.explicitlySelectedFormat(
                getCurrentTracks(), C.TRACK_TYPE_VIDEO);
        Format runtime = currentAnalyticsSession
                ? analytics.videoFormat() : null;
        Format source = transformed
                && fallback.sourceFormat() != null
                ? fallback.sourceFormat()
                : selected != null ? selected : runtime;
        Format output = transformed
                && fallback.outputFormat() != null
                ? fallback.outputFormat()
                : runtime != null ? runtime : player.getVideoFormat();
        int[] profileLevel = dolbyVisionProfileLevel(source);
        String sourceCodecs = source == null || source.codecs == null
                ? "" : source.codecs;
        String decodedCodec = output == null ? ""
                : output.codecs != null && !output.codecs.isBlank()
                ? output.codecs
                : output.sampleMimeType == null ? "" : output.sampleMimeType;
        return new VideoPlaybackDetails(
                sourceCodecs,
                profileLevel[0],
                profileLevel[1],
                decodedCodec,
                currentAnalyticsSession ? analytics.videoDecoderName() : "",
                "",
                output == null ? null : output.colorInfo,
                fallback.hdr10FallbackActive(),
                fallback.p81ConversionActive());
    }

    @Override
    public long getDroppedFrames() {
        return PlaybackAnalyticsListener.getSnapshot().droppedFrames();
    }

    @Override
    public String getPlaybackTraceId() {
        return spec == null ? PlaybackTrace.NONE : spec.getPlaybackTraceId();
    }

    @Override
    public boolean haveTitle() {
        return !player.getCurrentMediaEditions().isEmpty();
    }

    @Override
    public List<MediaEdition> getCurrentMediaEditions() {
        return player.getCurrentMediaEditions();
    }

    @Override
    public boolean selectEdition(MediaEdition edition) {
        return player.selectEdition(edition);
    }

    @Override
    public String getErrorMessage(PlaybackException e) {
        return provider.get(e);
    }

    @Override
    public ErrorAction handleError(PlaybackException e) {
        boolean directAudioFailure = isAudioOutputFailure(e)
                || compressedAudioDirectPolicy.requestPcmFallbackForStuckPlayback(e);
        boolean requestedFallback = directAudioFailure
                && compressedAudioDirectPolicy.consumePcmFallbackRequest();
        boolean fallbackAlreadyPending = pcmFallbackInProgress.get()
                || pcmFallbackScheduledAttempt.get() == audioOutputAttemptGeneration;
        if (directAudioFailure && (requestedFallback || fallbackAlreadyPending)) {
            if (requestPcmFallback()) {
                PlaybackTrace.log(
                        "player-engine",
                        getPlaybackTraceId(),
                        "audio output direct failed; restarted current item with PCM");
                return ErrorAction.RECOVERED;
            }
        }
        ErrorAction action = switch (e.errorCode) {
            case PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW -> seekToDefaultPosition();
            case PlaybackException.ERROR_CODE_DECODER_INIT_FAILED, PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED, PlaybackException.ERROR_CODE_DECODING_FAILED -> ErrorAction.DECODE;
            case PlaybackException.ERROR_CODE_IO_UNSPECIFIED, PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED, PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED, PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED, PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED -> retryFormat(e.errorCode);
            default -> ErrorAction.FATAL;
        };
        PlaybackTrace.log("player-engine", getPlaybackTraceId(), "handleError code=%d action=%s decode=%d format=%s originalFormat=%s", e.errorCode, action, decode, activeFormat, spec == null ? null : spec.getFormat());
        return action;
    }

    private void onVendorDirectInitializationFailure() {
        compressedAudioDirectPolicy.consumePcmFallbackRequest();
        long attempt = audioOutputAttemptGeneration;
        long request = pcmFallbackRequestSeq.incrementAndGet();
        pcmFallbackScheduledAttempt.set(attempt);
        App.post(() -> {
            if (request != pcmFallbackRequestSeq.get()
                    || attempt != audioOutputAttemptGeneration
                    || pcmFallbackScheduledAttempt.get() != attempt) return;
            pcmFallbackScheduledAttempt.compareAndSet(attempt, Long.MIN_VALUE);
            retryAudioOutputWithPcm();
        });
    }

    /**
     * One-shot recovery for a standard offload output that accepted payload but was never consumed.
     *
     * <p>The generic startup timeout can only switch the decode mode or the kernel, and neither of
     * those changes the output mode that is actually failing, so this has to run before it. The
     * configuration stays disabled for this engine, which keeps the next selection on the PCM path.
     */
    public boolean recoverStalledOffloadOutputWithPcm() {
        if (player == null || spec == null) return false;
        if (!compressedAudioDirectPolicy.requestOffloadStallRecovery()) return false;
        PlaybackTrace.log(
                "player-engine",
                getPlaybackTraceId(),
                "offload output accepted payload without consuming it; restarted current item with PCM");
        return requestPcmFallback();
    }

    private boolean requestPcmFallback() {
        if (pcmFallbackInProgress.get()
                || pcmFallbackScheduledAttempt.get() == audioOutputAttemptGeneration) {
            return true;
        }
        return retryAudioOutputWithPcm();
    }

    private boolean retryAudioOutputWithPcm() {
        if (!pcmFallbackInProgress.compareAndSet(false, true)) return false;
        try {
            if (player == null || spec == null) return false;
            long position = Math.max(0, player.getCurrentPosition());
            boolean shouldPlay = playWhenReady;
            preCache.stop("audio-output-pcm-fallback");
            startInternal(position, shouldPlay, true);
            if (SpiderDebug.isEnabled()) {
                SpiderDebug.log(
                        "exo-audio-direct",
                        "fallback=pcm position=%d play=%s format=%s",
                        position,
                        shouldPlay,
                        activeFormat);
            }
            return true;
        } catch (RuntimeException error) {
            PlaybackTrace.log(
                    "player-engine",
                    getPlaybackTraceId(),
                    "audio output PCM fallback failed type=%s message=%s",
                    error.getClass().getSimpleName(),
                    error.getMessage());
            return false;
        } finally {
            pcmFallbackInProgress.set(false);
        }
    }

    private static boolean isAudioOutputFailure(PlaybackException error) {
        if (error == null) return false;
        return error.errorCode == PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED
                || error.errorCode == PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED
                || error.errorCode == PlaybackException.ERROR_CODE_AUDIO_TRACK_OFFLOAD_INIT_FAILED
                || error.errorCode == PlaybackException.ERROR_CODE_AUDIO_TRACK_OFFLOAD_WRITE_FAILED;
    }

    public boolean observeDecoderRuntimeFailure(PlaybackException error) {
        if (!isHard() || error == null) return false;
        cancelDecoderRuntimeStableWindow();
        ExoDecoderRuntimeSession.Evidence evidence = decoderRuntimeEvidence(error);
        ExoDolbyVisionPlaybackState.Snapshot snapshot =
                dolbyVisionPlaybackState.snapshot();
        dolbyVisionP81RuntimeFailureObserved = !dolbyVisionPlaybackState
                .isHdr10FallbackRequested()
                && (snapshot.p81ConversionActive()
                        || dolbyVisionPlaybackState.isP81ConversionAttempted());
        boolean observed = decoderRuntimeEnabledForPlayer
                && decoderRuntimeSession.recordFatalFailure(
                evidence,
                error.errorCode,
                android.os.SystemClock.elapsedRealtime(),
                System.currentTimeMillis());
        return dolbyVisionP81RuntimeFailureObserved || observed;
    }

    public boolean prepareDecoderRuntimeFallback() {
        if (dolbyVisionP81RuntimeFailureObserved) {
            dolbyVisionP81RuntimeFailureObserved = false;
            if (!isHard()
                    || spec == null
                    || dolbyVisionPlaybackState.isHdr10FallbackRequested()
                    || dolbyVisionFallbackPreparedForNextStart) {
                return false;
            }
            dolbyVisionFallbackPreparedForNextStart = true;
            dolbyVisionFallbackSpec = spec;
            dolbyVisionPlaybackState.requestHdr10Fallback();
            PlaybackTrace.log(
                    "exo-dv",
                    getPlaybackTraceId(),
                    "P8.1 decoder failed; prepare one-shot HDR10 fallback");
            return true;
        }
        boolean prepared = decoderRuntimeEnabledForPlayer
                && isHard()
                && decoderRuntimeSession.prepareRuntimeFallback();
        if (!prepared) return false;
        return true;
    }

    public boolean isDolbyVisionP81RuntimeFailurePending() {
        return dolbyVisionP81RuntimeFailureObserved;
    }

    public void stopAutomaticPreload(String reason) {
        preCache.stopAutomatic(reason);
    }

    /** Discards the stale RTSP queue and seeks only when Media3 exposes a live default edge. */
    public boolean recoverRtspLiveEdge() {
        if (player == null
                || !player.isCurrentMediaItemLive()
                || !player.isCommandAvailable(Player.COMMAND_SEEK_TO_DEFAULT_POSITION)) {
            return false;
        }
        Timeline timeline = player.getCurrentTimeline();
        int index = player.getCurrentMediaItemIndex();
        if (timeline.isEmpty() || index < 0 || index >= timeline.getWindowCount()) return false;
        Timeline.Window window = timeline.getWindow(index, new Timeline.Window());
        if (!window.isLive() || !window.isDynamic) return false;
        preCache.stop("rtsp-live-edge-recovery");
        PlaybackTrace.log("exo-rtsp-live", getPlaybackTraceId(),
                "action=seek-live-edge");
        player.seekToDefaultPosition();
        player.prepare();
        return true;
    }

    private void startInternal() {
        startInternal(C.TIME_UNSET, true);
    }

    private void startInternal(long position) {
        startInternal(position, true);
    }

    private void startInternal(long position, boolean playWhenReady) {
        startInternal(position, playWhenReady, false);
    }

    private void startInternal(long position, boolean playWhenReady, boolean pcmRetry) {
        invalidateAudioSpeedTransition();
        audioOutputAttemptGeneration++;
        cancelVodPlaylistItem();
        cancelOffsetPreloadVod();
        activeOffsetPreloadSpec = null;
        activeOffsetPreloadRecoveryUsed = false;
        compressedAudioDirectPolicy.prepareForPlayback(spec.getUrl(), pcmRetry);
        preCache.setPlaylistPreloadDurationMs(player, 0);
        queuedSpec = null;
        queuedMediaId = null;
        this.playWhenReady = playWhenReady;
        firstFrameRendered = false;
        cancelTunnelingProgressWatchdog();
        cancelDecoderRuntimeStableWindow();
        armTunnelingWatchdog();
        finishDecoderRuntimeAttempt();
        dolbyVisionPlaybackState.resetAttempt();
        PlaybackAnalyticsListener.finishSession(player.getCurrentPosition());
        PlaybackAnalyticsListener.beginSession(
                spec.getPlaybackTraceId(),
                frameSchedulingSessionLock.sessionDecision(),
                frameSchedulingOutput,
                frameSchedulingSettings.codecQueueModeLabel());
        if (decoderRuntimeEnabledForPlayer) {
            decoderRuntimeSession.beginAttempt(
                    ExoDecoderRuntimeProfiles.currentOutput(tunnelingEnabledForSession),
                    android.os.SystemClock.elapsedRealtime());
        }
        byteSessionSequence = PlaybackBytePositionDataSource.resourceSessionSequence();
        PlaybackTrace.log("player-engine", getPlaybackTraceId(), "prepare position=%d decode=%d format=%s originalFormat=%s play=%s", position, decode, activeFormat, spec.getFormat(), playWhenReady);
        ExoPerformanceSetting.beginAutoSession();
        if (!playWhenReady) player.pause();
        MediaItem item = ExoUtil.getExoMediaItem(spec.forExo(activeFormat), decode);
        item = com.fongmi.android.tv.player.exo.ExoDiagnosticCollector.prepare(player, item, spec.getPlaybackTraceId());
        subtitleSession.reset();
        item = com.fongmi.android.tv.player.exo.NextEpisodePreload.enableStartupCache(item, position);
        var live = spec.getAuth() == null ? null : new MediaSourceFactory.LiveSession(spec.getAuth());
        if (live == null) player.setMediaItem(item, position);
        else player.setMediaSource(live.createMediaSource(item, dolbyVisionPlaybackState, assSession), position);
        preCache.start(player, item, spec.getPlaybackTraceId(), spec.getPlaybackRoute(), live);
        player.prepare();
        if (playWhenReady) player.play();
    }

    private void finishDecoderRuntimeAttempt() {
        if (!decoderRuntimeEnabledForPlayer) return;
        decoderRuntimeSession.finishAttempt(
                currentDecoderRuntimeEvidence(),
                android.os.SystemClock.elapsedRealtime(),
                System.currentTimeMillis());
    }

    private void prepareDolbyVisionForStart(PlaySpec nextSpec) {
        if (dolbyVisionFallbackPreparedForNextStart
                && isSameDolbyVisionPlayback(dolbyVisionFallbackSpec, nextSpec)) {
            dolbyVisionPlaybackState.resetAttempt();
        } else {
            dolbyVisionPlaybackState.reset();
        }
        dolbyVisionFallbackPreparedForNextStart = false;
        dolbyVisionFallbackSpec = null;
        dolbyVisionP81RuntimeFailureObserved = false;
    }

    static boolean isSameDolbyVisionPlayback(
            PlaySpec expected, PlaySpec actual) {
        if (expected == actual) return true;
        if (expected == null || actual == null) return false;
        return Objects.equals(expected.getPlaybackTraceId(), actual.getPlaybackTraceId())
                && Objects.equals(expected.getKey(), actual.getKey())
                && Objects.equals(expected.getUrl(), actual.getUrl());
    }

    private ExoDecoderRuntimeSession.Evidence currentDecoderRuntimeEvidence() {
        PlaybackAnalyticsListener.Snapshot analytics =
                PlaybackAnalyticsListener.getSnapshot();
        Format format = analytics.videoFormat() == null
                ? player.getVideoFormat() : analytics.videoFormat();
        String decoderName = analytics.videoDecoderName();
        boolean secure = isSecureDecoderName(decoderName);
        return new ExoDecoderRuntimeSession.Evidence(
                decoderName,
                format,
                secure,
                analytics.droppedFrames(),
                PlaybackAnalyticsListener.getFrameTimingSnapshot().codecErrorCount(),
                PlaybackAnalyticsListener.playTimeMs());
    }

    private ExoDecoderRuntimeSession.Evidence decoderRuntimeEvidence(
            PlaybackException error) {
        PlaybackAnalyticsListener.Snapshot analytics =
                PlaybackAnalyticsListener.getSnapshot();
        PlaybackAnalyticsListener.DecoderFailureEvidence failure =
                PlaybackAnalyticsListener.getDecoderFailureEvidence(error);
        String decoderName = failure.decoderName();
        boolean secure = failure.secureDecoderRequired()
                || isSecureDecoderName(decoderName);
        return new ExoDecoderRuntimeSession.Evidence(
                decoderName,
                failure.format(),
                secure,
                analytics.droppedFrames(),
                PlaybackAnalyticsListener.getFrameTimingSnapshot().codecErrorCount(),
                PlaybackAnalyticsListener.playTimeMs());
    }

    private static boolean isSecureDecoderName(String decoderName) {
        if (decoderName == null || decoderName.isBlank()) return false;
        String lower = decoderName.toLowerCase(Locale.US);
        return lower.contains(".secure")
                || lower.contains("secure.decoder")
                || lower.endsWith("-secure");
    }

    private AudioPlaybackDiagnostics.DecodeMode audioDecodeMode(
            AudioPlaybackDiagnostics.Track track, String decoderName) {
        if (track != null && "PCM".equalsIgnoreCase(track.codec())) {
            return AudioPlaybackDiagnostics.DecodeMode.NONE;
        }
        if (decoderName == null || decoderName.isBlank()) {
            return AudioPlaybackDiagnostics.DecodeMode.UNKNOWN;
        }
        String lower = decoderName.toLowerCase(Locale.US);
        if (lower.startsWith("omx.google.") || lower.startsWith("c2.android.")
                || lower.contains("ffmpeg") || lower.contains("software")
                || lower.contains("libopus") || lower.contains("libflac")) {
            return AudioPlaybackDiagnostics.DecodeMode.SOFTWARE;
        }
        try {
            for (MediaCodecInfo info : new MediaCodecList(
                    MediaCodecList.ALL_CODECS).getCodecInfos()) {
                if (!info.getName().equalsIgnoreCase(decoderName)) continue;
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    return info.isHardwareAccelerated()
                            ? AudioPlaybackDiagnostics.DecodeMode.HARDWARE
                            : AudioPlaybackDiagnostics.DecodeMode.SOFTWARE;
                }
                return lower.contains("google") || lower.contains("android")
                        ? AudioPlaybackDiagnostics.DecodeMode.SOFTWARE
                        : AudioPlaybackDiagnostics.DecodeMode.HARDWARE;
            }
        } catch (Throwable ignored) {
        }
        if (lower.startsWith("omx.") || lower.startsWith("c2.")) {
            return AudioPlaybackDiagnostics.DecodeMode.HARDWARE;
        }
        return AudioPlaybackDiagnostics.DecodeMode.UNKNOWN;
    }

    private boolean isDtsCoreDowngrade(AudioPlaybackDiagnostics.Track original,
                                       AudioPlaybackDiagnostics.Track active) {
        if (original == null || active == null) return false;
        String source = original.codec().toLowerCase(Locale.US);
        return "DTS Core".equals(active.codec())
                && (source.contains("dts-hd") || source.contains("dts:x"));
    }

    private static int[] dolbyVisionProfileLevel(Format format) {
        if (format == null) return new int[]{C.INDEX_UNSET, C.INDEX_UNSET};
        String codecs = format.codecs == null ? "" : format.codecs.trim();
        int comma = codecs.indexOf(',');
        if (comma >= 0) codecs = codecs.substring(0, comma).trim();
        String lower = codecs.toLowerCase(Locale.US);
        boolean dolbyVision = MimeTypes.VIDEO_DOLBY_VISION.equals(
                format.sampleMimeType) || lower.startsWith("dvhe.")
                || lower.startsWith("dvh1.") || lower.startsWith("dvav.")
                || lower.startsWith("dva1.");
        if (!dolbyVision) return new int[]{C.INDEX_UNSET, C.INDEX_UNSET};
        String[] parts = lower.split("\\.");
        return new int[]{parseDolbyVisionPart(parts, 1),
                parseDolbyVisionPart(parts, 2)};
    }

    private static int parseDolbyVisionPart(String[] parts, int index) {
        if (parts == null || index < 0 || index >= parts.length) {
            return C.INDEX_UNSET;
        }
        try {
            return Integer.parseInt(parts[index]);
        } catch (NumberFormatException ignored) {
            return C.INDEX_UNSET;
        }
    }

    private ErrorAction seekToDefaultPosition() {
        player.seekToDefaultPosition();
        player.prepare();
        return ErrorAction.RECOVERED;
    }

    private ErrorAction retryFormat(int errorCode) {
        String format = ExoUtil.getMimeType(errorCode);
        String key = formatKey(format);
        if (format == null || attemptedFormats.contains(key)) {
            PlaybackTrace.log("player-engine", getPlaybackTraceId(), "retryFormat stopped errorCode=%d attempted=%s", errorCode, attemptedFormats);
            return ErrorAction.FATAL;
        }
        attemptedFormats.add(key);
        activeFormat = format;
        PlaybackTrace.log("player-engine", getPlaybackTraceId(), "retryFormat errorCode=%d newFormat=%s position=%d", errorCode, format, player.getCurrentPosition());
        startInternal(player.getCurrentPosition());
        return ErrorAction.RECOVERED;
    }

    private void resetAttemptedFormats() {
        attemptedFormats.clear();
        attemptedFormats.add(formatKey(activeFormat));
    }

    private String formatKey(String format) {
        return format == null || format.isBlank() ? "<auto>" : format.toLowerCase(Locale.ROOT);
    }
}
