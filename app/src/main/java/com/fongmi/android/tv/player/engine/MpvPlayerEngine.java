package com.fongmi.android.tv.player.engine;

import android.text.TextUtils;

import androidx.media3.common.MimeTypes;
import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.MediaEdition;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MediaMetadata;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.Tracks;
import androidx.media3.common.VideoSize;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.mpvplayer.MpvPlayer;
import androidx.media3.mpvplayer.MpvPlayerConfig;
import androidx.annotation.Nullable;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.bean.Sub;
import com.fongmi.android.tv.bean.Track;

import java.util.function.Consumer;
import com.fongmi.android.tv.player.AudioPlaybackDiagnostics;
import com.fongmi.android.tv.player.PlayerHelper;
import com.fongmi.android.tv.player.PlaybackRoute;
import com.fongmi.android.tv.player.PlaybackResourceClassifier;
import com.fongmi.android.tv.player.PlaybackTrace;
import com.fongmi.android.tv.player.codec.CodecCapabilityInspector;
import com.fongmi.android.tv.player.exo.ExoUtil;
import com.fongmi.android.tv.player.exo.TrackUtil;
import com.fongmi.android.tv.player.lut.MpvLutShader;
import com.fongmi.android.tv.player.lut.LutSetting;
import com.fongmi.android.tv.player.mpv.MpvConfigStore;
import com.fongmi.android.tv.player.mpv.MpvAutoControlPolicy;
import com.fongmi.android.tv.player.mpv.MpvAutoOutputPolicy;
import com.fongmi.android.tv.player.mpv.MpvVulkanBackendPolicy;
import com.fongmi.android.tv.setting.PlayerSetting;
import com.fongmi.android.tv.setting.MpvPerformanceSetting;
import com.fongmi.android.tv.setting.PlaybackPerformanceCatalog;
import com.fongmi.android.tv.setting.PlaybackPerformanceSetting;
import com.fongmi.android.tv.utils.ResUtil;
import com.fongmi.android.tv.utils.Util;
import com.github.catvod.crawler.SpiderDebug;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;

import is.xyz.mpv.MPVLib;
import is.xyz.mpv.VulkanCapabilities;

@UnstableApi
public class MpvPlayerEngine implements PlayerEngine {

    static final String DV7_PRESERVE = "preserve";
    static final String DV7_P81 = "p81";
    static final String DV7_HDR10 = "hdr10";
    static final String DV7_FEL = "fel";
    static final String DV8_PRESERVE = "preserve";
    static final String DV8_HDR10 = "hdr10";
    static final String HWDEC_SOFTWARE_FALLBACK_OPTION = "hwdec-software-fallback";

    private MpvPlayer player;
    private PlaySpec spec;
    record ProtectedVod(PlaySpec spec, String id, String uri, AutoCloseable lease) {}
    static final class VodOwnership {
        ProtectedVod pending;
        ProtectedVod active;
        private boolean advancing;
        private boolean stoppedDuringAdvance;
        final java.util.function.Consumer<ProtectedVod> close;
        VodOwnership(java.util.function.Consumer<ProtectedVod> close) { this.close = close; }
        boolean matchesPending(PlaySpec spec, String id, String uri) {
            return pending != null && pending.spec() == spec && pending.id().equals(id) && pending.uri().equals(uri);
        }
        void cancelPending() {
            ProtectedVod old = pending;
            pending = null;
            close(old);
        }
        void clear() {
            cancelPending();
            if (advancing) {
                stoppedDuringAdvance = true;
                return;
            }
            ProtectedVod old = active;
            active = null;
            close(old);
        }
        private void close(ProtectedVod value) {
            if (value != null) close.accept(value);
        }
        void advance(ProtectedVod next, Runnable disarm, Runnable start,
                     BiConsumer<RuntimeException, Runnable> failure) {
            ProtectedVod oldPending = pending;
            ProtectedVod oldActive = active;
            pending = null;
            active = next;
            advancing = true;
            stoppedDuringAdvance = false;
            try {
                disarm.run();
                start.run();
                if (stoppedDuringAdvance) throw new IllegalStateException("Prepared MPV start cancelled");
            } catch (RuntimeException error) {
                advancing = false;
                active = null;
                var released = new java.util.concurrent.atomic.AtomicBoolean();
                failure.accept(error, () -> {
                    if (!released.compareAndSet(false, true)) return;
                    close(next);
                    if (oldPending != next && oldPending != oldActive) close(oldPending);
                    if (oldActive != next) close(oldActive);
                });
                return;
            }
            advancing = false;
            if (oldPending != next && oldPending != oldActive) close(oldPending);
            if (oldActive != next) close(oldActive);
        }
    }
    private final VodOwnership vodOwnership = new VodOwnership(MpvPlayerEngine::closeProtectedVod);
    private boolean playWhenReady;
    private boolean retriedFormat;
    private boolean surfaceDirect;
    private Boolean surfaceDirectOverride;
    private boolean lutAllowed = true;
    private Boolean vulkanRenderOverride;
    private String vulkanBackendOverride;
    private String vulkanBackend = MpvVulkanBackendPolicy.AUTO;
    private boolean vulkanRenderer;
    private String hwdecOverride;
    private String configuredHwdec = "no";
    private String dv7HandlingOption;
    private String dv8HandlingOption = DV8_PRESERVE;
    private boolean dv7P81FallbackTried;
    private boolean dv7FelOutput;
    private boolean initialSubtitleSurfaceRequested;
    private String initialSubtitleTrackId;
    private final BiConsumer<Integer, Integer> videoSizeProbeListener;
    private int decode;

    public MpvPlayerEngine(int decode, boolean lutAllowed, Player.Listener listener, BiConsumer<Integer, Integer> videoSizeProbeListener) {
        this.decode = decode;
        this.lutAllowed = lutAllowed;
        this.videoSizeProbeListener = videoSizeProbeListener;
        resetDv7HandlingForNewItem();
        resetDv8HandlingForNewItem();
        this.player = buildPlayer(listener);
    }

    @Override
    public Player getPlayer() {
        return player;
    }

    @Override
    public void release() {
        player.release();
        clearProtectedVodLeases();
    }

    public void prepareTerminalRelease() {
        player.prepareTerminalRelease();
    }

    @Override
    public Player rebuild(Player.Listener listener) {
        player.release();
        cancelProtectedVod();
        PlaybackTrace.log("player-engine", getPlaybackTraceId(), "rebuild mpv decode=%d", decode);
        return player = buildPlayer(listener);
    }

    public void prepareSubtitleForNewItem(@Nullable Track track) {
        boolean requested = track != null;
        initialSubtitleSurfaceRequested = requested;
        initialSubtitleTrackId = persistedSubtitleTrackId(track);
        player.setInitialOsdSurfaceRequested(requested);
        player.setInitialTrackSelectionGateRequested(requested);
        player.setInitialSubtitleTrackId(initialSubtitleTrackId);
    }

    public void retainSubtitleSurfaceForCurrentItem() {
        if (initialSubtitleSurfaceRequested) return;
        initialSubtitleSurfaceRequested = true;
        player.setInitialOsdSurfaceRequested(true);
    }

    public void completeInitialSubtitleTrackRestore() {
        player.releaseInitialTrackSelectionGate();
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
        automaticRecoveryOptions = java.util.Map.of();
        if (player != null) player.setPreparedVodDecoderOptions(automaticRecoveryOptions);
    }

    private java.util.Map<String, String> automaticRecoveryOptions = java.util.Map.of();

    public void beginAutomaticSoftwareRecovery() {
        automaticRecoveryOptions = player.decoderOptionsForNextItem();
        decode = SOFT;
    }

    @Override
    public boolean isHard() {
        return decode == HARD;
    }

    static String hardwareDecodeSoftwareFallbackOption(int decode) {
        // Omit the hard-mode override: mpv's finite native retry threshold applies.
        // Explicit software must remain allowed to open its decoder.
        return decode == HARD ? null : "yes";
    }

    static int decodeModeForDisplay(int requested, String hwdec, boolean observed) {
        return switch (decoderKind(hwdec, observed)) {
            case SOFTWARE -> SOFT;
            case HARDWARE -> HARD;
            default -> requested;
        };
    }

    public boolean isHardwareOutputEligible() {
        return hardwareOutputEligible(decode, player.getObservedHwdecCurrent(), player.hasObservedHwdecCurrent());
    }

    static boolean hardwareOutputEligible(int requested, String hwdec, boolean observed) {
        return requested == HARD && decodeModeForDisplay(requested, hwdec, observed) == HARD;
    }

    @Override
    public String getDecodeText() {
        return ResUtil.getStringArray(R.array.select_decode)[decode];
    }

    @Override
    public void start(PlaySpec spec) {
        start(spec, true);
    }

    @Override
    public void start(PlaySpec spec, boolean playWhenReady) {
        start(spec, 0, playWhenReady);
    }

    @Override
    public void start(PlaySpec spec, long position, boolean playWhenReady) {
        start(spec, position, playWhenReady, null);
    }

    private void start(PlaySpec spec, long position, boolean playWhenReady, @Nullable MediaItem preparedItem) {
        cancelProtectedVod();
        if (com.fongmi.android.tv.api.SiteApi.usesPreparedTransport(spec.getParseResult()) && !hasProtectedVodLease(spec)) {
            player.refuseUnleasedPreparedVod();
            return;
        }
        if (vodOwnership.active != null && vodOwnership.active.spec() != spec) {
            closeProtectedVod(vodOwnership.active);
            vodOwnership.active = null;
        }
        this.spec = spec;
        this.playWhenReady = playWhenReady;
        this.retriedFormat = false;
        player.setPlaybackTraceId(spec.getPlaybackTraceId());
        PlaybackTrace.log("player-engine", getPlaybackTraceId(), "start mpv decode=%d position=%d play=%s urlLen=%d headers=%d", decode, position, playWhenReady, spec.getUrl() == null ? 0 : spec.getUrl().length(), spec.getHeaders() == null ? 0 : spec.getHeaders().size());
        com.fongmi.android.tv.player.PlaybackInputDiagnostics.finalInput(spec, position);
        MediaItem item = preparedItem == null ? mediaItemForPlayback(spec) : preparedItem;
        if (position > 0) player.setMediaItem(item, position);
        else player.setMediaItem(item);
        if (preparedItem != null && vodOwnership.stoppedDuringAdvance)
            throw new IllegalStateException("Prepared MPV start cancelled");
        var transport = vodOwnership.active != null && vodOwnership.active.spec() == spec
                && vodOwnership.active.lease() instanceof androidx.media3.mpvplayer.VodMpvQueueTransport lease ? lease : null;
        player.bindCommittedVodAdTimeline(transport);
        player.prepare();
        if (playWhenReady) player.play();
        else player.pause();
    }

    @Override
    public VodAdvanceResult advancePreparedVod(PlaySpec next, String mediaId,
            @Nullable androidx.media3.mpvplayer.VodMpvQueueTransport transport) {
        return advancePreparedVod(next, mediaId, transport, 0);
    }

    @Override
    public VodAdvanceResult advancePreparedVod(PlaySpec next, String mediaId,
            @Nullable androidx.media3.mpvplayer.VodMpvQueueTransport transport, long startPositionMs) {
        if (next == null || mediaId == null || mediaId.isEmpty() || player == null
                || next == spec || next.getDrm() != null || next.isParseSource()
                || !(com.fongmi.android.tv.api.SiteApi.usesPreparedTransport(next.getParseResult())
                || transport != null && transport.isLocalProxyLease()
                || vodOwnership.pending != null && vodOwnership.pending.lease() instanceof androidx.media3.mpvplayer.VodMpvQueueTransport pending
                && pending.isLocalProxyLease())) return VodAdvanceResult.REJECTED;
        ProtectedVod reserved;
        if (transport == null) {
            reserved = vodOwnership.pending;
            if (reserved == null || !(reserved.lease() instanceof androidx.media3.mpvplayer.VodMpvQueueTransport lease)
                    || !vodOwnership.matchesPending(next, mediaId, lease.playbackUrl())
                    || !lease.matchesPreparedSource(next.getUrl(), next.getHeaders())) return VodAdvanceResult.REJECTED;
        } else {
            if (vodOwnership.pending != null && (vodOwnership.pending.spec() == next
                    || vodOwnership.pending.id().equals(mediaId) || vodOwnership.pending.lease() == transport)
                    || vodOwnership.active != null && (vodOwnership.active.lease() == transport
                    || vodOwnership.active.id().equals(mediaId))
                    || !transport.matchesPreparedSource(next.getUrl(), next.getHeaders())) return VodAdvanceResult.REJECTED;
            reserved = new ProtectedVod(next, mediaId, transport.playbackUrl(), transport);
        }
        if (!player.canStartPreparedVod()) return VodAdvanceResult.REJECTED;
        var acceptedTransport = (androidx.media3.mpvplayer.VodMpvQueueTransport) reserved.lease();
        // Construct before taking ownership: malformed metadata must leave a fresh lease with its caller.
        final MediaItem item;
        try {
            item = protectedMediaItem(next, reserved).buildUpon().setMediaId(mediaId).build();
        } catch (RuntimeException refused) {
            return VodAdvanceResult.REJECTED;
        }
        if (!acceptedTransport.beginLocalProxyTransition() || !acceptedTransport.activateLocalProxy()) return VodAdvanceResult.REJECTED;
        vodOwnership.advance(reserved, player::cancelProtectedVod, () -> {
            if (player.usePreparedVodDecoderOptions()) decode = HARD;
            start(next, Math.max(0L, startPositionMs), true, item);
        }, player::failPreparedVodStart);
        return VodAdvanceResult.STARTED;
    }

    public boolean hasProtectedVodLease(PlaySpec target) {
        return vodOwnership.active != null && vodOwnership.active.spec() == target;
    }

    public boolean appendProtectedVod(PlaySpec next, String mediaId, String proxyUri, AutoCloseable lease,
                                      MpvPlayer.VodQueueListener listener) {
        if (next == null || mediaId == null || lease == null || vodOwnership.pending != null || player == null
                || next.getDrm() != null || next.isParseSource()) return false;
        MediaItem item = ExoUtil.getMediaItem(next, decode).buildUpon().setMediaId(mediaId).build();
        if (!(lease instanceof androidx.media3.mpvplayer.VodMpvQueueTransport transport)
                || !transport.playbackUrl().equals(proxyUri)
                || !player.appendProtectedVod(item, transport, listener)) return false;
        vodOwnership.pending = new ProtectedVod(next, mediaId, proxyUri, lease);
        return true;
    }

    public boolean commitProtectedVod(PlaySpec next, String mediaId) {
        if (vodOwnership.pending == null || vodOwnership.pending.spec() != next
                || !vodOwnership.pending.id().equals(mediaId) || !player.isProtectedVodCurrent(mediaId)
                || !(vodOwnership.pending.lease() instanceof androidx.media3.mpvplayer.VodMpvQueueTransport transport)
                || !transport.activateLocalProxy()) return false;
        closeProtectedVod(vodOwnership.active);
        vodOwnership.active = vodOwnership.pending;
        vodOwnership.pending = null;
        spec = next;
        playWhenReady = player.getPlayWhenReady();
        retriedFormat = false;
        player.setPlaybackTraceId(next.getPlaybackTraceId());
        player.completeProtectedVod(mediaId, transport);
        if (player.hasPreparedVodDecoderOptions()) decode = HARD;
        return true;
    }

    public void cancelProtectedVod() {
        if (player != null) player.cancelProtectedVod();
        vodOwnership.cancelPending();
    }

    private void clearProtectedVodLeases() {
        cancelProtectedVod();
        vodOwnership.clear();
    }

    private static void closeProtectedVod(ProtectedVod value) {
        if (value == null) return;
        com.fongmi.android.tv.utils.Task.execute(() -> {
            try { value.lease().close(); } catch (Exception ignored) { }
        });
    }

    private MediaItem mediaItemForPlayback(PlaySpec target) {
        MediaItem item = ExoUtil.getMediaItem(target, decode);
        var transport = vodOwnership.active != null && vodOwnership.active.spec() == target
                && vodOwnership.active.lease() instanceof androidx.media3.mpvplayer.VodMpvQueueTransport lease ? lease : null;
        return transport == null ? item : protectedMediaItem(item, vodOwnership.active);
    }

    private MediaItem protectedMediaItem(PlaySpec target, ProtectedVod value) {
        return protectedMediaItem(ExoUtil.getMediaItem(target, decode), value);
    }

    private MediaItem protectedMediaItem(MediaItem item, ProtectedVod value) {
        if (value.lease() instanceof androidx.media3.mpvplayer.VodMpvQueueTransport transport && transport.isLocalProxyLease()) {
            return item.buildUpon().setRequestMetadata(new MediaItem.RequestMetadata.Builder()
                    .setMediaUri(item.localConfiguration.uri).setExtras(new android.os.Bundle()).build()).build();
        }
        var local = android.net.Uri.parse(value.uri());
        var extras = new android.os.Bundle();
        if (!(value.lease() instanceof androidx.media3.mpvplayer.VodMpvQueueTransport transport) || !transport.isLocalProxyLease())
            extras.putBoolean(com.fongmi.android.tv.api.SiteApi.PREPARED_TRANSPORT, true);
        return item.buildUpon().setUri(local).setRequestMetadata(new MediaItem.RequestMetadata.Builder()
                .setMediaUri(local).setExtras(extras).build()).build();
    }

    @Override
    public void restart(PlaySpec spec, long position, boolean playWhenReady) {
        player.stop();
        start(spec, position, playWhenReady);
    }

    @Override
    public void stop() {
        player.stop();
        clearProtectedVodLeases();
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
    public SubtitleAddition addSubtitle(Sub sub, Consumer<Boolean> onCompleted) {
        if (player == null || sub == null || sub.isEmpty()) return SubtitleAddition.REJECTED;
        if (!player.canAddSubtitle()) return SubtitleAddition.REJECTED;
        retainSubtitleSurfaceForCurrentItem();
        return player.addSubtitle(ExoUtil.buildSubtitleConfig(sub), onCompleted) ? SubtitleAddition.SUBMITTED : SubtitleAddition.REJECTED;
    }

    @Override
    public void cancelPendingSubtitleSelection() {
        if (player != null) player.cancelPendingSubtitleSelection();
    }

    @Override
    public void setTrack(List<Track> tracks) {
        for (Track track : tracks) {
            if (track.isDisabled() && track.getType() == C.TRACK_TYPE_TEXT) {
                initialSubtitleTrackId = null;
                player.setInitialSubtitleTrackId(null);
                player.setTrackSelection(C.TRACK_TYPE_TEXT, "no");
                continue;
            }
            String id = resolveMpvTrackId(track);
            if (id != null) {
                if (track.getType() == C.TRACK_TYPE_TEXT) {
                    initialSubtitleTrackId = id;
                    player.setInitialSubtitleTrackId(id);
                }
                player.setTrackSelection(track.getType(), id);
            } else {
                SpiderDebug.log("mpv", "select track failed: no mpv id type=%d name=%s format=%s", track.getType(), track.getName(), track.getFormat());
            }
        }
    }

    @Override
    public void resetTrack() {
        player.resetTrackSelection();
    }

    @Override
    public void restoreVideoTrack() {
        player.restoreVideoTrackSelection();
    }

    @Override
    public boolean haveTrack(int type) {
        return TrackUtil.count(getCurrentTracks(), type) > 0;
    }

    @Override
    public Tracks getCurrentTracks() {
        return player.getCurrentTracksSnapshot();
    }

    public VideoSize getVideoSizeSnapshot() {
        return player.getVideoSizeSnapshot();
    }

    @Override
    public Format getVideoFormat() {
        return TrackUtil.selectedFormat(getCurrentTracks(), C.TRACK_TYPE_VIDEO);
    }

    @Override
    public void setVideoAspect(float aspectRatio, boolean stretch) {
        player.setVideoAspect(aspectRatio, stretch);
    }

    @Override
    public PlaybackFactsSnapshot getPlaybackFactsSnapshot() {
        Format video = TrackUtil.explicitlySelectedFormat(getCurrentTracks(), C.TRACK_TYPE_VIDEO);
        Format audio = TrackUtil.explicitlySelectedFormat(getCurrentTracks(), C.TRACK_TYPE_AUDIO);
        String hwdec = player.getObservedHwdecCurrent();
        String currentVo = player.getObservedCurrentVideoOutput();
        return new PlaybackFactsSnapshot(
                video,
                audio,
                video,
                audio,
                "",
                "",
                decoderKind(hwdec, player.hasObservedHwdecCurrent()),
                null,
                hwdec,
                currentVo,
                null);
    }

    @Override
    public RuntimeMetrics getRuntimeMetrics() {
        PlayerCacheState cache = player.getCachedCacheState();
        long inputBytesPerSecond = cache.rawInputBytesPerSecond();
        long bandwidth = inputBytesPerSecond > Long.MAX_VALUE / 8L
                ? Long.MAX_VALUE : inputBytesPerSecond * 8L;
        Format video = TrackUtil.explicitlySelectedFormat(getCurrentTracks(), C.TRACK_TYPE_VIDEO);
        Format audio = TrackUtil.explicitlySelectedFormat(getCurrentTracks(), C.TRACK_TYPE_AUDIO);
        long mediaBitrate = safeAdd(formatBitrate(video), formatBitrate(audio));
        float frameRate = player.getObservedDisplayFrameRate();
        return new RuntimeMetrics(
                bandwidth > 0 ? bandwidth : null,
                mediaBitrate > 0 ? mediaBitrate : null,
                frameRate > 0 ? frameRate : null,
                player.hasObservedDroppedFrames() ? player.getObservedDroppedFrames() : null);
    }

    public MpvPlayer.FrameTimingSnapshot getFrameTimingSnapshot() {
        return player.getFrameTimingSnapshot();
    }

    /** True while the current BUFFERING window was opened by a seek rather than a stall. */
    public boolean isSeekBuffering() {
        return player.isSeekBuffering();
    }

    @Override
    public boolean supportsNativeLut() {
        return !isSurfaceDirect();
    }

    public boolean isSurfaceDirect() {
        if (player.isAndroidFelActive()) return false;
        String observed = player.getObservedCurrentVideoOutput();
        if (!observed.isEmpty()) return "mediacodec_embed".equals(observed);
        return surfaceDirect;
    }

    public boolean isConfiguredSurfaceDirect() {
        return surfaceDirect;
    }

    public boolean hasSubmittedVideoFrame() {
        return player.hasSubmittedVideoFrame();
    }

    public boolean isNativeOutputSelectionReady() {
        return player.isNativeOutputSelectionReady();
    }

    public void setSurfaceDirectOverride(@Nullable Boolean value) {
        surfaceDirectOverride = value;
    }

    // 直播等场景会禁用 LUT，此时不能因为全局 LUT 开关而放弃电视直出，
    // 否则与 PlayerManager 的 lutAllowed && LutSetting.isEnabled() 判断相反，
    // 会在启播后多触发一次播放器重建。仅影响下一次 buildConfig()。
    public void setLutAllowed(boolean allowed) {
        lutAllowed = allowed;
    }

    public void setVulkanBackendOverride(@Nullable String value) {
        vulkanBackendOverride = value;
    }

    public void setVulkanRenderOverride(@Nullable Boolean value) {
        vulkanRenderOverride = value;
    }

    public boolean isVulkanRenderer() {
        if (player.isAndroidFelActive()) return player.isObservedVulkanRenderer();
        return vulkanRenderer;
    }

    public boolean shouldFallbackVulkanToStable() {
        return isVulkanRenderer() && MpvVulkanBackendPolicy.isAutomaticConfig()
                && !MpvVulkanBackendPolicy.STABLE.equals(vulkanBackend);
    }

    public void forceMediaCodecCopy() {
        hwdecOverride = "mediacodec-copy";
    }

    public boolean clearHwdecOverride() {
        boolean changed = hwdecOverride != null;
        hwdecOverride = null;
        return changed;
    }

    public boolean isMediaCodecCopyOnly() {
        return "mediacodec-copy".equals(configuredHwdec);
    }

    public MpvPlayer.AutoCacheBaselineResult applyAutoCacheBaseline(
            String traceId, long forwardBytes, long backBytes) {
        player.setPlaybackTraceId(traceId);
        return player.applyAutoCacheBaseline(forwardBytes, backBytes);
    }

    /** Observer-only native cache counters; this never performs a synchronous property query. */
    public PlayerCacheState getAutoCacheSnapshot() {
        return player.getCachedCacheState();
    }

    public void clearAutoCacheBaseline() {
        player.clearAutoCacheBaseline();
    }

    public boolean updateAutomaticPreloadControl(
            boolean automatic,
            boolean resourceAllowed,
            boolean trafficAllowed) {
        return player.updateAutomaticPreloadControl(
                automatic, resourceAllowed, trafficAllowed);
    }

    public void requestAutomaticHlsPreload(long positionMs) {
        player.requestAutomaticHlsPreload(positionMs);
    }

    public void stopAutomaticHlsPreload() {
        player.updateAutomaticPreloadControl(true, false, false);
    }

    public MpvPlayer.AutoHlsBitrateResult applyAutoHlsBitrate(
            String traceId, String option) {
        player.setPlaybackTraceId(traceId);
        return player.applyAutoHlsBitrate(option);
    }

    public void clearAutoHlsBitrate() {
        player.clearAutoHlsBitrate();
    }

    public boolean sendScriptMessage(String message, String... args) {
        return player.sendScriptMessage(message, args);
    }

    /** Cached track/proxy HLS state; this method never performs a native query. */
    public MpvPlayer.AutoHlsRuntimeSnapshot getAutoHlsRuntimeSnapshot() {
        return player.getAutoHlsRuntimeSnapshot();
    }

    /** Proxy-only upstream and disk facts; this never performs a native query. */
    public MpvPlayer.AutoHlsPreloadRuntimeSnapshot getAutoHlsPreloadRuntimeSnapshot() {
        return player.getAutoHlsPreloadRuntimeSnapshot();
    }

    @Override
    public void setNativeLutShader(MpvLutShader shader) {
        player.setLutShader(shader);
    }

    @Override
    public void setNativeLutPreviewProgress(float progress) {
        player.setLutPreviewProgress(progress);
    }

    @Override
    public PlayerCacheState getCacheState() {
        return player.getCacheState();
    }

    @Override
    public String getRenderDiagnostics() {
        return player.getRenderDiagnostics();
    }

    @Override
    public String getRuntimeDiagnostics() {
        return player.getRuntimeDiagnostics();
    }

    @Override
    public String getGpuLoadDiagnostics() {
        return player.getGpuLoadDiagnostics();
    }

    @Override
    public void setGpuLoadDiagnosticsEnabled(boolean enabled) {
        player.setGpuLoadDiagnosticsEnabled(enabled);
    }

    @Override
    public VideoPlaybackDetails getVideoPlaybackDetails() {
        MpvPlayer.VideoTrackDiagnostics details =
                player.getSelectedVideoTrackDiagnostics();
        // A failed direct MediaCodec attempt can make mpv report vid=no while
        // retaining the actual video track in track-list. Preserve that source
        // metadata so automatic output can move to GPU instead of treating a
        // failed Dolby Vision stream as ordinary video.
        if (details == null || (details.dolbyVisionProfile() <= 0
                && details.sourceCodecs().isEmpty())) {
            MpvPlayer.VideoTrackDiagnostics available =
                    player.getAvailableVideoTrackDiagnostics();
            if (available != null && (!available.sourceCodecs().isEmpty()
                    || available.dolbyVisionProfile() > 0)) {
                details = available;
            }
        }
        String currentVo = player.getObservedCurrentVideoOutput();
        int reportedProfile = details.dolbyVisionProfile() > 0
                ? details.dolbyVisionProfile() : details.sourceDolbyVisionProfile();
        int reportedLevel = details.dolbyVisionLevel() > 0
                ? details.dolbyVisionLevel() : details.sourceDolbyVisionLevel();
        boolean fallbackConfigured = isConfiguredDv7Hdr10Fallback(
                details, isHard(), isDv7Hdr10Active())
                || isConfiguredDv8Hdr10Fallback(details, isHard(), isDv8Hdr10Active());
        return new VideoPlaybackDetails(
                details.sourceCodecs(),
                reportedProfile,
                reportedLevel,
                details.decodedCodec(),
                details.decoderName(),
                player.getObservedHwdecCurrent(),
                details.outputColorInfo(),
                isDolbyVisionHdr10Fallback(details, currentVo) && !isDv7FelOutputEnabled()
                        || fallbackConfigured,
                details.sourceDolbyVisionProfile() == 7 && isDv7P81Active());
    }

    @Override
    public AudioPlaybackDiagnostics.Snapshot getAudioPlaybackDiagnostics() {
        return player.getAudioPlaybackDiagnostics();
    }

    static boolean isConfiguredDv7Hdr10Fallback(
            MpvPlayer.VideoTrackDiagnostics details,
            boolean hardDecode,
            boolean fallbackEnabled) {
        return details != null && sourceDolbyVisionProfile(details) == 7
                && hardDecode && fallbackEnabled;
    }

    static boolean isConfiguredDv8Hdr10Fallback(
            MpvPlayer.VideoTrackDiagnostics details,
            boolean hardDecode,
            boolean fallbackEnabled) {
        return details != null && sourceDolbyVisionProfile(details) == 8
                && hardDecode && fallbackEnabled;
    }

    private static int sourceDolbyVisionProfile(MpvPlayer.VideoTrackDiagnostics details) {
        return details.sourceDolbyVisionProfile() > 0
                ? details.sourceDolbyVisionProfile() : details.dolbyVisionProfile();
    }

    static boolean isDolbyVisionHdr10Fallback(
            MpvPlayer.VideoTrackDiagnostics details, String currentVo) {
        if (details == null || sourceDolbyVisionProfile(details) != 7
                || currentVo == null) return false;
        String output = currentVo.trim().toLowerCase(java.util.Locale.US);
        return output.equals("gpu") || output.startsWith("gpu-next");
    }

    public boolean resetDv7HandlingForNewItem() {
        String previous = dv7HandlingOption;
        dv7FelOutput = false;
        int preferredMode = PlaybackPerformanceSetting.getMpvDv7HandlingMode();
        MpvAutoOutputPolicy.DolbyVisionSupport nativeDv7 =
                preferredMode == PlaybackPerformanceSetting.DV7_HANDLING_FEL
                        ? MpvAutoOutputPolicy.DolbyVisionSupport.UNKNOWN
                        : CodecCapabilityInspector.dolbyVisionProfileSupport(
                        App.get(), 7, 6, null, null, 0, 0);
        MpvAutoOutputPolicy.DolbyVisionSupport profile81 =
                preferredMode == PlaybackPerformanceSetting.DV7_HANDLING_P81
                        ? CodecCapabilityInspector.dolbyVisionProfileSupport(
                        App.get(), 8, 6, null, null, 0, 0)
                        : MpvAutoOutputPolicy.DolbyVisionSupport.UNKNOWN;
        dv7HandlingOption = selectDv7Handling(nativeDv7, profile81, preferredMode);
        dv7P81FallbackTried = false;
        return !dv7HandlingOption.equals(previous);
    }

    public boolean resetDv8HandlingForNewItem() {
        String previous = dv8HandlingOption;
        dv8HandlingOption = DV8_PRESERVE;
        return !dv8HandlingOption.equals(previous);
    }

    public boolean updateDv8Handling(
            MpvAutoOutputPolicy.DolbyVisionSupport nativeDv8,
            MpvAutoOutputPolicy.DolbyVisionSupport hevcHdr10) {
        String selected = selectDv8Handling(nativeDv8, hevcHdr10);
        if (selected.equals(dv8HandlingOption)) return false;
        dv8HandlingOption = selected;
        return true;
    }

    static String selectDv8Handling(
            MpvAutoOutputPolicy.DolbyVisionSupport nativeDv8,
            MpvAutoOutputPolicy.DolbyVisionSupport hevcHdr10) {
        return nativeDv8 == MpvAutoOutputPolicy.DolbyVisionSupport.UNSUPPORTED
                && hevcHdr10 == MpvAutoOutputPolicy.DolbyVisionSupport.SUPPORTED
                ? DV8_HDR10 : DV8_PRESERVE;
    }

    public boolean updateDv7Handling(
            MpvAutoOutputPolicy.DolbyVisionSupport nativeDv7,
            MpvAutoOutputPolicy.DolbyVisionSupport profile81) {
        String selected = selectDv7Handling(nativeDv7, profile81,
                PlaybackPerformanceSetting.getMpvDv7HandlingMode());
        if (selected.equals(dv7HandlingOption)) return false;
        dv7HandlingOption = selected;
        dv7P81FallbackTried = false;
        return true;
    }

    static String selectDv7Handling(
            MpvAutoOutputPolicy.DolbyVisionSupport nativeDv7,
            MpvAutoOutputPolicy.DolbyVisionSupport profile81,
            int preferredMode) {
        if (preferredMode == PlaybackPerformanceSetting.DV7_HANDLING_FEL) {
            return DV7_FEL;
        }
        if (nativeDv7 == MpvAutoOutputPolicy.DolbyVisionSupport.SUPPORTED) {
            return DV7_PRESERVE;
        }
        if (preferredMode == PlaybackPerformanceSetting.DV7_HANDLING_P81
                && profile81 == MpvAutoOutputPolicy.DolbyVisionSupport.SUPPORTED) {
            return DV7_P81;
        }
        return DV7_HDR10;
    }

    public boolean prepareDv7P81Hdr10Fallback() {
        if (!isDv7P81Active() || dv7P81FallbackTried) return false;
        dv7P81FallbackTried = true;
        dv7HandlingOption = DV7_HDR10;
        PlaybackTrace.log("mpv-dv", getPlaybackTraceId(),
                "P8.1 failed; prepare one-shot HDR10 fallback");
        return true;
    }

    public boolean isDv7NativeActive() {
        return DV7_PRESERVE.equals(dv7HandlingOption);
    }

    public boolean isDv7P81Active() {
        return DV7_P81.equals(dv7HandlingOption);
    }

    public boolean isDv7Hdr10Active() {
        return DV7_HDR10.equals(dv7HandlingOption);
    }

    public boolean isDv7FelRequested() {
        return DV7_FEL.equals(dv7HandlingOption);
    }

    public boolean isDv7FelOutputEnabled() {
        return player.isAndroidFelActive();
    }

    /** Native selects the actual track before VO/decoder creation. Never guess
     * from an available track or rebuild the player after this observation. */
    public boolean updateDv7FelOutputForCurrentItem() {
        boolean enabled = player.isAndroidFelActive();
        if (dv7FelOutput == enabled) return false;
        dv7FelOutput = enabled;
        return true;
    }

    static String dv7DemuxerOption(String handling) {
        return DV7_FEL.equals(handling) ? DV7_PRESERVE : handling;
    }

    public boolean isDv8Hdr10Active() {
        return DV8_HDR10.equals(dv8HandlingOption);
    }

    public String getDv8HandlingOption() {
        return dv8HandlingOption;
    }

    public String getDv7HandlingOption() {
        return dv7HandlingOption;
    }

    @Override
    public long getDroppedFrames() {
        return player.getDroppedFrames();
    }

    @Override
    public String getPlaybackTraceId() {
        return spec == null ? PlaybackTrace.NONE : spec.getPlaybackTraceId();
    }

    @Override
    public PlaybackRoute.Resolution getEffectivePlaybackRoute() {
        PlaybackRoute.Resolution current = player.getPlaybackRouteResolution();
        if (current.route() != PlaybackRoute.OTHER) return current;
        return spec == null ? current : spec.getPlaybackRoute();
    }

    @Override
    public PlaybackResourceClassifier.Classification getResourceClassification() {
        return player.getResourceClassification();
    }

    @Override
    public boolean supportsSubtitleStyle() {
        return true;
    }

    @Override
    public String getAudioSpdifCodecs() {
        return player.getAudioSpdifCodecs();
    }

    @Override
    public void setSubtitleStyle(float textSize, float position) {
        player.setSubtitleStyle(textSize, position);
    }

    @Override
    public boolean supportsSecondarySubtitle() {
        return !isSurfaceDirect();
    }

    @Override
    public boolean isSecondarySubtitleSelected(Format format) {
        return format != null && player.isSecondarySubtitleSelected(parseMpvTrackId(format.id));
    }

    @Override
    public void setSecondarySubtitleTrack(Track track) {
        if (track == null) return;
        if (track.isDisabled() && track.getType() == C.TRACK_TYPE_TEXT) {
            player.setSecondarySubtitleTrackSelection("no");
            return;
        }
        String id = resolveMpvTrackId(track);
        if (id != null) {
            player.setSecondarySubtitleTrackSelection(id);
        } else {
            SpiderDebug.log("mpv", "select secondary subtitle failed: no mpv id name=%s format=%s", track.getName(), track.getFormat());
        }
    }

    @Override
    public boolean haveTitle() {
        return !getCurrentMediaEditions().isEmpty();
    }

    @Override
    public List<MediaEdition> getCurrentMediaEditions() {
        return player.getCurrentMediaEditions();
    }

    @Override
    public boolean selectEdition(MediaEdition edition) {
        return player.selectEdition(edition);
    }

    private String findMpvTrackId(Track track) {
        if (track == null || track.getFormat() == null) return null;
        List<Format> candidates = new ArrayList<>();
        for (Tracks.Group group : getCurrentTracks().getGroups()) {
            if (group.getType() != track.getType()) continue;
            for (int i = 0; i < group.length; i++) {
                if (!group.isTrackSupported(i)) continue;
                candidates.add(group.getTrackFormat(i));
            }
        }
        Format matched = findPersistedMpvTrack(track, candidates);
        if (matched == null) return null;
        String id = parseMpvTrackId(matched.id);
        if (id != null) {
            SpiderDebug.log("mpv",
                    "restore persisted track matched type=%d id=%s name=%s format=%s",
                    track.getType(), id, track.getName(), track.getFormat());
        }
        return id;
    }

    private String resolveMpvTrackId(Track track) {
        if (track == null) return null;
        String id = parseMpvTrackId(track.getPlayerId());
        // playerId is supplied by the currently visible track list. Only persisted
        // preferences from an earlier playback need the legacy description fallback.
        return id != null ? id : findMpvTrackId(track);
    }

    @Nullable
    static Format findPersistedMpvTrack(Track track, List<Format> candidates) {
        if (track == null || track.getFormat() == null
                || candidates == null || candidates.isEmpty()) return null;
        List<PersistedTrackCandidate> descriptors = new ArrayList<>();
        for (Format format : candidates) {
            descriptors.add(format == null ? null : new PersistedTrackCandidate(
                    PlayerHelper.describeFormat(format),
                    format.id,
                    format.sampleMimeType,
                    format.codecs,
                    format.sampleRate,
                    format.channelCount,
                    format.language,
                    format.label));
        }
        int index = findPersistedMpvTrackIndex(track.getFormat(), descriptors);
        return index >= 0 ? candidates.get(index) : null;
    }

    static int findPersistedMpvTrackIndex(
            String persisted, List<PersistedTrackCandidate> candidates) {
        if (persisted == null || candidates == null || candidates.isEmpty()) return -1;
        int bestIndex = -1;
        int bestScore = -1;
        for (int index = 0; index < candidates.size(); index++) {
            PersistedTrackCandidate candidate = candidates.get(index);
            if (candidate == null) continue;
            if (persisted.equals(candidate.description())) return index;
            int score = persistedTrackMatchScore(persisted, candidate);
            if (score <= bestScore) continue;
            bestIndex = index;
            bestScore = score;
        }
        return bestScore >= 40 ? bestIndex : -1;
    }

    static int persistedTrackMatchScore(
            String persisted, PersistedTrackCandidate candidate) {
        if (persisted == null || candidate == null) return -1;
        boolean persistedHasMime = hasPersistedMimeToken(persisted);
        if (persistedHasMime && (candidate.sampleMimeType() == null
                || !hasPersistedToken(persisted, candidate.sampleMimeType()))) return -1;
        int score = persistedHasMime ? 100 : 0;
        if (candidate.codecs() != null && hasPersistedToken(persisted, candidate.codecs())) score += 40;
        if (candidate.sampleRate() > 0 && hasPersistedToken(persisted, String.valueOf(candidate.sampleRate()))) score += 10;
        if (candidate.channelCount() > 0 && hasPersistedToken(persisted, String.valueOf(candidate.channelCount()))) score += 10;
        if (candidate.language() != null && hasPersistedToken(persisted, candidate.language())) score += 5;
        if (candidate.label() != null && hasPersistedToken(persisted, candidate.label())) score += 3;
        String persistedId = firstPersistedToken(persisted);
        String candidateId = parseMpvTrackId(candidate.id());
        if (candidateId != null && candidateId.equals(parseMpvTrackId(persistedId))) score++;
        return score;
    }

    record PersistedTrackCandidate(
            String description,
            String id,
            String sampleMimeType,
            String codecs,
            int sampleRate,
            int channelCount,
            String language,
            String label) {
    }

    private static boolean hasPersistedMimeToken(String persisted) {
        for (String token : persisted.split(",")) {
            String value = token.trim().toLowerCase(java.util.Locale.US);
            if (value.startsWith("audio/") || value.startsWith("video/")
                    || value.startsWith("text/") || value.startsWith("application/")) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasPersistedToken(String persisted, String expected) {
        if (expected == null || expected.isBlank()) return false;
        for (String token : persisted.split(",")) {
            if (token.trim().equalsIgnoreCase(expected.trim())) return true;
        }
        return false;
    }

    private static String firstPersistedToken(String persisted) {
        int comma = persisted.indexOf(',');
        return (comma < 0 ? persisted : persisted.substring(0, comma)).trim();
    }

    @Nullable
    static String persistedSubtitleTrackId(@Nullable Track track) {
        if (track == null || track.getType() != C.TRACK_TYPE_TEXT
                || !track.isSelected() || track.isDisabled()
                || track.getFormat() == null) return null;
        String token = firstPersistedToken(track.getFormat());
        int separator = token.indexOf(':');
        if (separator <= 0 || separator + 1 >= token.length()) return null;
        try {
            if (Integer.parseInt(token.substring(0, separator))
                    != C.TRACK_TYPE_TEXT) return null;
        } catch (NumberFormatException ignored) {
            return null;
        }
        String id = parseMpvTrackId(token.substring(separator + 1));
        return id == null || id.isBlank() || "auto".equalsIgnoreCase(id)
                || "no".equalsIgnoreCase(id) ? null : id;
    }

    private static String parseMpvTrackId(String id) {
        if (id == null) return null;
        int index = id.indexOf(':');
        return index >= 0 && index + 1 < id.length() ? id.substring(index + 1) : id;
    }

    @Override
    public String getErrorMessage(PlaybackException e) {
        String message = e.getMessage();
        if (startsWith(message, MpvPlayer.ERROR_HLS_PLAYBACK_FAILED)) return ResUtil.getString(R.string.error_play_mpv_hls_unsupported);
        if (startsWith(message, MpvPlayer.ERROR_LOAD_FAILED)) return ResUtil.getString(R.string.error_play_mpv_load_failed);
        if (startsWith(message, MpvPlayer.ERROR_NETWORK_FAILED)) return ResUtil.getString(R.string.error_play_mpv_network_failed);
        if (startsWith(message, MpvPlayer.ERROR_DRM_UNSUPPORTED)) return ResUtil.getString(R.string.error_play_mpv_drm_unsupported);
        if (startsWith(message, MpvPlayer.ERROR_UNEXPECTED_IMAGE)) return ResUtil.getString(R.string.error_play_mpv_unexpected_image);
        if (startsWith(message, MpvPlayer.ERROR_NO_AV_DATA)) return ResUtil.getString(R.string.error_play_mpv_no_av);
        if (startsWith(message, MpvPlayer.ERROR_INVALID_MEDIA_DATA)) return ResUtil.getString(R.string.error_play_mpv_invalid_data);
        if (startsWith(message, MpvPlayer.ERROR_DECODE_FAILED)
                || startsWith(message, MpvPlayer.ERROR_VIDEO_DECODE_RECOVERY)) return ResUtil.getString(R.string.error_play_mpv_decode_failed);
        if (startsWith(message, MpvPlayer.ERROR_VIDEO_OUTPUT_FAILED)) return ResUtil.getString(R.string.error_play_mpv_video_output);
        return e.getMessage();
    }

    @Override
    public ErrorAction handleError(PlaybackException e) {
        PlaybackTrace.log("player-engine", getPlaybackTraceId(), "handleError mpv code=%d message=%s format=%s retried=%s urlLen=%d", e.errorCode, e.getMessage(), spec == null ? null : spec.getFormat(), retriedFormat, spec == null || spec.getUrl() == null ? 0 : spec.getUrl().length());
        if (shouldRetryFormat(e)) return retryFormat();
        return ErrorAction.FATAL;
    }

    private boolean shouldRetryFormat(PlaybackException e) {
        if (retriedFormat || spec == null || spec.getFormat() != null || isPreparedLeaseMissing(spec)) return false;
        String message = e.getMessage();
        if (isTerminalMpvError(message)) return false;
        return e.errorCode == PlaybackException.ERROR_CODE_IO_UNSPECIFIED
                || e.errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED
                || e.errorCode == PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED
                || e.errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED
                || e.errorCode == PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED;
    }

    private boolean isPreparedLeaseMissing(PlaySpec target) {
        return com.fongmi.android.tv.api.SiteApi.usesPreparedTransport(target.getParseResult()) && !hasProtectedVodLease(target);
    }

    private ErrorAction retryFormat() {
        if (spec == null || isPreparedLeaseMissing(spec)) return ErrorAction.FATAL;
        retriedFormat = true;
        spec.setFormat(MimeTypes.APPLICATION_M3U8);
        long position = Math.max(0, player.getCurrentPosition());
        PlaybackTrace.log("player-engine", getPlaybackTraceId(), "retryFormat mpv newFormat=%s position=%d", spec.getFormat(), position);
        player.stop();
        MediaItem item = mediaItemForPlayback(spec);
        if (position > 0) player.setMediaItem(item, position);
        else player.setMediaItem(item);
        player.prepare();
        if (playWhenReady) player.play();
        else player.pause();
        return ErrorAction.RECOVERED;
    }

    private boolean isTerminalMpvError(String message) {
        return startsWith(message, MpvPlayer.ERROR_HLS_PLAYBACK_FAILED)
                || startsWith(message, MpvPlayer.ERROR_NETWORK_FAILED)
                || startsWith(message, MpvPlayer.ERROR_DRM_UNSUPPORTED)
                || startsWith(message, MpvPlayer.ERROR_UNEXPECTED_IMAGE)
                || startsWith(message, MpvPlayer.ERROR_NO_AV_DATA)
                || startsWith(message, MpvPlayer.ERROR_INVALID_MEDIA_DATA)
                || startsWith(message, MpvPlayer.ERROR_DECODE_FAILED)
                || startsWith(message, MpvPlayer.ERROR_VIDEO_DECODE_RECOVERY)
                || startsWith(message, MpvPlayer.ERROR_VIDEO_OUTPUT_FAILED);
    }

    private boolean startsWith(String message, String prefix) {
        return message != null && message.startsWith(prefix);
    }

    private static DecoderKind decoderKind(String hwdec, boolean observed) {
        if (!observed) return DecoderKind.UNKNOWN;
        if (hwdec == null || hwdec.isBlank()) return DecoderKind.SOFTWARE;
        String value = hwdec.trim().toLowerCase(java.util.Locale.US);
        return value.equals("no") || value.equals("none") || value.equals("software")
                ? DecoderKind.SOFTWARE : DecoderKind.HARDWARE;
    }

    private MpvPlayer buildPlayer(Player.Listener listener) {
        MpvPlayer player = new MpvPlayer(App.get(), buildConfig());
        player.setPreparedVodDecoderOptions(automaticRecoveryOptions);
        player.setInitialOsdSurfaceRequested(initialSubtitleSurfaceRequested);
        player.setInitialTrackSelectionGateRequested(
                initialSubtitleSurfaceRequested);
        player.setInitialSubtitleTrackId(initialSubtitleTrackId);
        if (PlaybackPerformanceSetting.isAuto(
                PlayerSetting.MPV,
                PlaybackPerformanceCatalog.PRELOAD)) {
            player.updateAutomaticPreloadControl(true, false, false);
        }
        player.setVideoSizeProbeListener(videoSizeProbeListener);
        player.addListener(listener);
        return player;
    }

    private MpvPlayerConfig buildConfig() {
        MpvConfigStore.ensureReady();
        MpvConfigStore.ensureCustomButtonScript();
        boolean zeroCopyBlocked = MpvPerformanceSetting.isZeroCopyBlocked();
        boolean autoDirectEligible = !zeroCopyBlocked && MpvAutoOutputPolicy.canStartSurfaceDirect(
                decode == HARD,
                Util.isLeanback(),
                MpvPerformanceSetting.isInterpolation() || lutAllowed && LutSetting.isEnabled(),
                MpvConfigStore.hasGpuVideoProcessing());
        surfaceDirect = (surfaceDirectOverride == null
                ? MpvPerformanceSetting.shouldUseSurfaceDirect(autoDirectEligible, Util.isLeanback(), decode == HARD)
                : surfaceDirectOverride && decode == HARD && !zeroCopyBlocked);
        boolean requestVulkan = vulkanRenderOverride != null
                ? vulkanRenderOverride
                : PlayerSetting.getMpvRender() == PlayerSetting.MPV_RENDER_VULKAN;
        boolean nativeVulkan = MPVLib.isBundledVulkanEnabled(App.get());
        boolean deviceVulkan13 = MPVLib.isDeviceVulkan13Capable(App.get());
        VulkanCapabilities ordinaryCapabilities = !surfaceDirect && requestVulkan
                && !deviceVulkan13 ? MPVLib.getOrdinaryVulkanCapabilities() : null;
        boolean deviceVulkan = deviceVulkan13 || ordinaryCapabilities != null
                && ordinaryCapabilities.supports(decode == HARD);
        boolean useVulkan = !surfaceDirect && requestVulkan && nativeVulkan && deviceVulkan;
        boolean felVulkan = nativeVulkan && deviceVulkan13 && (requestVulkan
                || vulkanRenderOverride == null && decode == HARD
                && PlaybackPerformanceSetting.isAuto(
                        PlayerSetting.MPV, PlaybackPerformanceCatalog.MPV_RENDER));
        boolean felAutoVulkan = vulkanRenderOverride == null && decode == HARD
                && PlaybackPerformanceSetting.isAuto(
                        PlayerSetting.MPV, PlaybackPerformanceCatalog.MPV_RENDER);
        vulkanRenderer = useVulkan;
        String configuredBackend = MpvVulkanBackendPolicy.configuredBackend();
        String appBackendOverride = MpvVulkanBackendPolicy.appOverride();
        boolean automaticBackend = configuredBackend.isEmpty()
                || MpvVulkanBackendPolicy.AUTO.equals(configuredBackend);
        String automaticOverride = vulkanBackendOverride != null
                ? vulkanBackendOverride : MpvVulkanBackendPolicy.automaticOverride();
        vulkanBackend = automaticBackend && !automaticOverride.isEmpty()
                ? automaticOverride
                : configuredBackend.isEmpty() ? MpvVulkanBackendPolicy.AUTO : configuredBackend;
        boolean useGpuNext = !surfaceDirect && (useVulkan || decode != HARD);
        if (requestVulkan && !surfaceDirect && !useVulkan) SpiderDebug.log("player-engine", "mpv render requested=vulkan but unavailable native=%s capabilities=%s; fallback=opengl", nativeVulkan, ordinaryCapabilities == null ? "not-probed" : ordinaryCapabilities.diagnostic());
        String hwdec = surfaceDirect ? "mediacodec" : resolveGpuHwdec(zeroCopyBlocked);
        configuredHwdec = hwdec;
        SpiderDebug.log("player-engine", "mpv output mode=%s direct=%s zeroCopyBlocked=%s hwdec=%s render requested=%s nativeVulkan=%s deviceVulkan=%s decode=%s actual=%s/%s fel=%s", MpvPerformanceSetting.getOutputModeText(), surfaceDirect, zeroCopyBlocked, hwdec, requestVulkan ? "vulkan" : "opengl", nativeVulkan, deviceVulkan, decode == HARD ? "hard" : "soft", surfaceDirect ? "surface" : useVulkan ? "vulkan" : "opengl", surfaceDirect ? "mediacodec_embed" : useGpuNext ? "gpu-next" : "gpu", dv7FelOutput);
        MpvPlayerConfig.Builder builder = MpvPlayerConfig.builder(App.get())
                .configDir(MpvConfigStore.configDir())
                .hwdec(hwdec)
                .audioSpdif(resolveAudioSpdifCodecs())
                .multichannelPcm(MpvPerformanceSetting.isMultichannelPcm())
                .logLevel("all=warn") // Diagnostic verbosity follows DebugLogStore; mpv.conf remains a separate user baseline.
                .demuxerMaxBytes(getDemuxerMaxBytes())
                .demuxerMaxBackBytes(getDemuxerMaxBackBytes())
                .cacheSeconds(getCacheTargetSeconds())
                .demuxerReadaheadSeconds(MpvPlayerConfig.DEFAULT_DEMUXER_READAHEAD_SECONDS)
                .demuxerHysteresisSeconds(MpvPlayerConfig.DEFAULT_DEMUXER_HYSTERESIS_SECONDS)
                .rebufferMs(MpvPerformanceSetting.getRebufferMs())
                .performanceOptionsPriority(MpvPerformanceSetting.isPerformancePriority())
                .automaticCacheTime(PlaybackPerformanceSetting.isAuto(
                        PlayerSetting.MPV,
                        PlaybackPerformanceCatalog.BUFFER_TIME))
                .automaticHlsVariant(PlaybackPerformanceSetting.isAuto(
                        PlayerSetting.MPV,
                        PlaybackPerformanceCatalog.MPV_HLS_BITRATE))
                .deferStartupTrackRefresh(DV7_P81.equals(getDv7HandlingOption()))
                .restoreFelAutomaticSubtitles(isDv7FelRequested()
                        && TextUtils.isEmpty(MpvConfigStore.getOptionValue("sid")))
                .option("framedrop", MpvPerformanceSetting.getFrameDropOption())
                .option("video-sync", MpvPerformanceSetting.getSyncOption())
                .option("interpolation", MpvPerformanceSetting.isInterpolation() ? "yes" : "no")
                .option("hls-bitrate", MpvPerformanceSetting.getHlsBitrateOption())
                .option("demuxer-dovi-profile7",
                        dv7DemuxerOption(getDv7HandlingOption()))
                .option("android-dovi-fel", isDv7FelRequested() ? "yes" : "no")
                .option("android-dovi-fel-vulkan", felVulkan ? felAutoVulkan ? "auto" : "yes" : "no")
                .option("demuxer-dovi-profile8",
                        getDv8HandlingOption());
        if ((useVulkan || isDv7FelRequested() && felVulkan) && !appBackendOverride.isEmpty()) {
            builder.option(MpvVulkanBackendPolicy.OPTION, appBackendOverride);
        } else if ((useVulkan || isDv7FelRequested() && felVulkan) && automaticBackend && !automaticOverride.isEmpty()) {
            builder.option(MpvVulkanBackendPolicy.OPTION, automaticOverride);
        }
        // Native enforces faithful decoding only on the selected FEL chain.
        // Keep the ordinary content preferences intact in a reused player.
        String softwareFallback = hardwareDecodeSoftwareFallbackOption(decode);
        if (softwareFallback != null) builder.option(HWDEC_SOFTWARE_FALLBACK_OPTION, softwareFallback);
        applySoftDecodeOptions(builder);
        if (surfaceDirect) {
            builder.vo("mediacodec_embed")
                    .option("sid", "no")
                    .gpuApi("")
                    .openglEs(false);
        } else if (useVulkan) {
            builder.vo("gpu-next")
                    .gpuContext("androidvk")
                    .gpuApi("vulkan")
                    .openglEs(false);
        } else if (useGpuNext) {
            // The legacy gpu renderer restores the original pre-Dolby-Vision
            // color representation. Software-decoded Profile 5 frames need
            // gpu-next/libplacebo to apply their per-frame DOVI mapping.
            // FEL additionally needs its enhancement-layer upload/NLQ path.
            builder.vo("gpu-next")
                    .gpuContext("android")
                    .gpuApi("opengl")
                    .openglEs(true);
        } else {
            // Keep the OpenGL override complete. Leaving gpu-api empty would
            // allow gpu-api=vulkan from mpv.conf to survive the performance
            // overlay and create an invalid android + Vulkan mixed context.
            builder.vo("gpu")
                    .gpuContext("android")
                    .gpuApi("opengl")
                    .openglEs(true);
        }
        return builder.build();
    }

    private String resolveGpuHwdec(boolean zeroCopyBlocked) {
        if (decode != HARD) return "no";
        if (zeroCopyBlocked) return "mediacodec-copy";
        return hwdecOverride == null ? MpvPerformanceSetting.getHwdecOption() : hwdecOverride;
    }

    private void applySoftDecodeOptions(MpvPlayerConfig.Builder builder) {
        int mode = MpvPerformanceSetting.getSoftTuneMode();
        if (mode == MpvPerformanceSetting.SOFT_TUNE_OFF) return;
        // MPV can silently fall back from MediaCodec while the engine still represents a hard-decode request.
        // Prime the libavcodec fallback so 4K software decoding does not start with the expensive defaults.
        builder.option("vd-lavc-fast", "yes");
        builder.option("vd-lavc-threads", "0");
        builder.option("vd-lavc-skiploopfilter", mode == MpvPerformanceSetting.SOFT_TUNE_AGGRESSIVE ? "nonkey" : "nonref");
    }

    private String resolveAudioSpdifCodecs() {
        boolean enabled = PlayerSetting.isAudioPassThrough(PlayerSetting.MPV);
        String codecs = enabled ? MpvAudioCapabilities.getAudioSpdifCodecs(App.get())
                : String.join(",", MpvAudioCapabilities.getAudioCompressedCodecs(App.get()));
        SpiderDebug.log("mpv-audio", "configured passthrough=%s codecs=%s",
                enabled, codecs.isEmpty() ? "pcm" : codecs);
        return codecs;
    }

    private long getDemuxerMaxBytes() {
        if (PlaybackPerformanceSetting.isAuto(
                PlayerSetting.MPV,
                PlaybackPerformanceCatalog.BUFFER_BYTES)) {
            return MpvAutoControlPolicy.MIN_FORWARD_BYTES;
        }
        int bytes = PlayerSetting.getBufferBytes(PlayerSetting.MPV);
        return bytes > 0 ? bytes : MpvPlayerConfig.DEFAULT_DEMUXER_BYTES;
    }

    private long getDemuxerMaxBackBytes() {
        if (PlaybackPerformanceSetting.isAuto(
                PlayerSetting.MPV,
                PlaybackPerformanceCatalog.BACK_BUFFER)) {
            return MpvAutoControlPolicy.INITIAL_BACK_BYTES;
        }
        if (PlayerSetting.getBackBufferMs(PlayerSetting.MPV) <= 0) return 0;
        long forward = getDemuxerMaxBytes();
        return switch (PlayerSetting.getBackBufferOption(PlayerSetting.MPV)) {
            case 1 -> Math.max(16L * 1024 * 1024, forward / 4);
            case 2 -> Math.max(32L * 1024 * 1024, forward / 2);
            case 3 -> forward;
            default -> 0;
        };
    }

    private int getDemuxerReadAheadSeconds() {
        return Math.min(120, Math.max(15, PlayerSetting.getBuffer(PlayerSetting.MPV) * 4));
    }

    private int getCacheTargetSeconds() {
        return Math.min(60, Math.max(15, PlayerSetting.getBuffer(PlayerSetting.MPV) * 3));
    }

    public long getConfiguredForwardCacheBytes() {
        return getDemuxerMaxBytes();
    }

    public long getConfiguredBackCacheBytes() {
        return getDemuxerMaxBackBytes();
    }

    private static long formatBitrate(Format format) {
        if (format == null) return 0;
        if (format.averageBitrate > 0) return format.averageBitrate;
        if (format.peakBitrate > 0) return format.peakBitrate;
        return Math.max(0, format.bitrate);
    }

    private static long safeAdd(long first, long second) {
        if (first <= 0) return Math.max(0, second);
        if (second <= 0) return first;
        return first > Long.MAX_VALUE - second ? Long.MAX_VALUE : first + second;
    }
}
