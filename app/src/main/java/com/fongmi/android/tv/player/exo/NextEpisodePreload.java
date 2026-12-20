package com.fongmi.android.tv.player.exo;

import androidx.annotation.Nullable;

import android.app.ActivityManager;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;
import android.os.PowerManager;

import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.Player;
import androidx.media3.mpvplayer.VodMpvQueueTransport;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.api.SiteApi;
import com.fongmi.android.tv.api.config.VodConfig;
import com.fongmi.android.tv.bean.Result;
import com.fongmi.android.tv.player.PlaybackAutoContext;
import com.fongmi.android.tv.player.PlaybackAutoContextStore;
import com.fongmi.android.tv.player.PlaybackResourceClassifier;
import com.fongmi.android.tv.player.engine.PlaySpec;
import com.fongmi.android.tv.playback.vod.NextEpisodePolicy;
import com.fongmi.android.tv.playback.vod.NextEpisodeResolution;
import com.fongmi.android.tv.playback.vod.isolation.VodResolveClient;
import com.fongmi.android.tv.setting.PlayerSetting;
import com.fongmi.android.tv.setting.PreloadSetting;
import com.fongmi.android.tv.playback.vod.ShortVodTailBufferPolicy;
import com.fongmi.android.tv.web.WebHomeInlineVodStore;
import com.github.catvod.net.OkHttp;
import com.github.catvod.crawler.SpiderDebug;

import java.io.IOException;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import okhttp3.HttpUrl;

/** Main-thread owner of a single speculative next-episode task. */
public final class NextEpisodePreload {
    private static final long PENDING_RESOLVE_WINDOW_MS = 3_500;
    private static final Executor WORKER = Executors.newSingleThreadExecutor();
    private static Job active;
    private static volatile ShortVodTailBufferPolicy.Permit shortVodTailPermit;
    private record PendingResolve(PlaybackAutoContext.SessionToken session, long untilMs) {}
    private static volatile PendingResolve pendingResolve;

    public static boolean isShortVodTailBufferAllowed(Player owner, MediaItem item,
            PlaybackAutoContext.SessionToken session, long nowMs) {
        var permit = shortVodTailPermit;
        return PreloadSetting.isNextEpisodePreload() && permit != null
                && permit.matches(owner, item, session, nowMs);
    }

    public record Target(String content, String site, String line, String current, String flag, String next) {}

    private NextEpisodePolicy policy = new NextEpisodePolicy();
    private AutoPreloadPolicy autoPolicy = new AutoPreloadPolicy();
    private volatile boolean foregroundAdmitted;
    private volatile LocalProxyPreloadPolicy.Coverage localProxyCoverage;
    private volatile String localProxyOrigin;
    private RegisteredProxyRoute registeredProxyRoute;
    private volatile long sampledAt;
    private NextEpisodePolicy.Sample diagnosticSample;
    private long diagnosticCreated = -1;
    private boolean autoObservedPlayable;
    private final NextEpisodeResolution.Recovery recovery = new NextEpisodeResolution.Recovery();
    public record OffsetPreloadCandidate(PlaybackAutoContext.SessionToken session, MediaItem current, SiteApi.PreparedVodPlayer prepared, String origin, boolean loopback, long createdAtMs) {}
    public static int offsetStartMs(long openingMs, long durationMs) { return (int) Math.max(0L, Math.min(Math.max(0L, openingMs), Math.max(0L, durationMs - 1))); }
    public static long offsetTargetMs(long durationMs, long openingMs) { return Math.max(0L, Math.min(PreloadSetting.NEXT_EPISODE_OFFSET_PRELOAD_MS, Math.max(0L, durationMs - openingMs))); }
    public static boolean shouldAdvanceBeforeDurationEnd(long positionMs, long durationMs, long endingMs) { return durationMs > 0 && positionMs >= Math.max(0L, durationMs - Math.max(0L, endingMs)); }
    private record Resolved(PlaybackAutoContext.SessionToken session, MediaItem current, SiteApi.PreparedVodPlayer payload, PlaylistDraft playlistResult) {}
    private record RegisteredProxyRoute(String streamUrl, String targetUrl) {
        boolean isCurrent() {
            return targetUrl.equals(com.fongmi.android.tv.server.proxy.MultiThreadProxy.resolveRegisteredTargetUrl(streamUrl));
        }
    }

    private final NextEpisodeResolution<Resolved> resolved = new NextEpisodeResolution<>();
    private SiteApi.PreparedVodPlayer heldRaw;
    @Nullable private OffsetPreloadCandidate offsetCandidate;
    private boolean jarLoopback;
    private int jarRebufferBaseline;
    private String jarLoopbackOrigin;
    private Target candidate;
    private Player player;
    private MediaItem current;
    private PlaybackAutoContext.SessionToken currentSession;
    static final class DiagnosticThrottle {
        private String previous;
        private long emittedAt = -1;

        boolean allow(String key, long now) {
            if (java.util.Objects.equals(previous, key) && now >= emittedAt && now - emittedAt < 5_000) return false;
            previous = key;
            emittedAt = now;
            return true;
        }
    }

    private final DiagnosticThrottle phaseDiagnostics = new DiagnosticThrottle();
    private final DiagnosticThrottle sampleDiagnostics = new DiagnosticThrottle();
    private final DiagnosticThrottle schedulerDiagnostics = new DiagnosticThrottle();
    private String lastPhase;
    private String lastMpvForegroundReason;
    private String lastLocalQueueRefusal;
    private boolean attempted;
    private PlaylistDraft lastDraft;
    private boolean mpvForegroundRetryUsed;
    private long mpvWarmStartMs;

    public void tick(Player exo, Target target, long now, boolean queueAllowed, boolean mpv) {
        boolean frame = exo instanceof androidx.media3.mpvplayer.MpvPlayer nativeMpv
                ? nativeMpv.vodForegroundSample().state() == Player.STATE_READY
                : exo instanceof androidx.media3.exoplayer.ExoPlayer media3 && media3.getVideoFormat() != null;
        boolean seek = exo instanceof androidx.media3.mpvplayer.MpvPlayer nativeMpv
                && nativeMpv.vodForegroundSample().seekTargetPending();
        tick(exo, target, now, queueAllowed, mpv, frame, seek);
    }

    public void tick(Player exo, Target target, long now, boolean queueAllowed, boolean mpv,
                     boolean firstFrame, boolean seekPending) {
        tick(exo, target, now, queueAllowed, mpv, firstFrame, seekPending, 0);
    }

    public void tick(Player exo, Target target, long now, boolean queueAllowed, boolean mpv,
                     boolean firstFrame, boolean seekPending, long endingSkipMs) {
        tick(exo, target, now, queueAllowed, mpv, firstFrame, seekPending, endingSkipMs, 0L);
    }

    public void tick(Player exo, Target target, long now, boolean queueAllowed, boolean mpv,
                     boolean firstFrame, boolean seekPending, long endingSkipMs, long openingSkipMs) {
        MediaItem item = exo == null ? null : exo.getCurrentMediaItem();
        if (item == null || target == null || WebHomeInlineVodStore.KEY.equals(target.site())
                || !PreloadSetting.isNextEpisodePreload()) {
            reportBlocked(item == null ? "no_media_item" : target == null ? "no_target"
                    : WebHomeInlineVodStore.KEY.equals(target.site()) ? "inline_source" : "preload_disabled");
            return;
        }
        if (mpv && !queueAllowed && !PlayerSetting.isAutoPlay()) {
            rejectMpvQueue("mpv_auto_advance_disabled");
            return;
        }
        boolean python = SiteApi.supportsPythonPreload(target.site());
        boolean typeFour = !python && SiteApi.supportsTypeFourPreload(target.site());
        boolean jar = !python && !typeFour && SiteApi.supportsJarPreload(target.site());
        if (mpv && !python && !typeFour && !jar) { rejectMpvQueue("mpv_source_unsupported"); return; }
        var context = PlaybackAutoContextStore.process().snapshot();
        var session = context.session();
        if (exo != player || item != current || !target.equals(candidate) || !session.equals(currentSession)) {
            reset();
            player = exo; current = item; candidate = target; currentSession = session;
        }
        mpvWarmStartMs = mpv ? Math.max(0L, openingSkipMs) : 0L;
        var nativeSample = exo instanceof androidx.media3.mpvplayer.MpvPlayer nativeMpv ? nativeMpv.vodForegroundSample() : null;
        seekPending |= nativeSample != null && nativeSample.seekTargetPending();
        long duration = nativeSample == null ? exo.getDuration() : nativeSample.durationMs();
        long playbackEnd = duration > 0 && endingSkipMs > 0 ? Math.max(0, duration - endingSkipMs) : duration;
        long position = nativeSample == null ? exo.getCurrentPosition() : nativeSample.positionMs();
        long buffered = nativeSample == null ? exo.getTotalBufferedDuration() : nativeSample.bufferedMs();
        var parameters = exo.getPlaybackParameters();
        float speed = parameters == null ? Float.NaN : parameters.speed;
        boolean playing = nativeSample == null ? exo.isPlaying() && !exo.isPlayingAd()
                : nativeSample.playing() && !nativeSample.playingAd();
        boolean ready = exo.getPlaybackState() == Player.STATE_READY;
        boolean tail = nativeSample == null ? NextEpisodeResolution.bufferedToEnd(playbackEnd, exo.getBufferedPosition())
                : playbackEnd > 0 && !seekPending && mpvBufferBlockReason(nativeSample) == null;
        var local = item.localConfiguration;
        String uri = local == null ? "" : local.uri.toString();
        String registeredProxyTarget = com.fongmi.android.tv.server.proxy.MultiThreadProxy.resolveRegisteredTargetUrl(uri);
        HttpUrl currentUrl = HttpUrl.parse(uri);
        boolean appStream = currentUrl != null && "127.0.0.1".equals(currentUrl.host())
                && currentUrl.encodedPath().startsWith(com.fongmi.android.tv.server.proxy.MultiThreadProxyServer.STREAM_PATH_PREFIX);
        registeredProxyRoute = registeredProxyTarget == null ? null : new RegisteredProxyRoute(uri, registeredProxyTarget);
        String routeUri = registeredProxyTarget != null ? registeredProxyTarget : uri;
        var proxyOrigin = python && !appStream && registeredProxyTarget == null && local != null && local.drmConfiguration == null
                && !exo.isCurrentMediaItemLive() ? LocalProxyPreloadPolicy.proxyOrigin(uri) : null;
        var resource = PlaybackBytePositionDataSource.latestResourceClassification();
        boolean progressive = resource != null
                && resource.protocol() == PlaybackAutoContext.Protocol.PROGRESSIVE_HTTP;
        String cacheKey = local == null ? "" : local.customCacheKey == null ? uri : local.customCacheKey;
        var coverage = proxyOrigin == null ? null : exo instanceof androidx.media3.mpvplayer.MpvPlayer nativeMpv
                ? LocalProxyPreloadPolicy.proveMpvRemainder(nativeMpv, uri) : LocalProxyPreloadPolicy.proveRemainder(
                MediaSourceFactory.getCache(), cacheKey, position, duration, exo.getBufferedPosition(),
                PlaybackBytePositionDataSource.snapshot(), progressive,
                exo.isCurrentMediaItemLive(), exo.isPlayingAd(), seekPending);
        boolean proxyCacheComplete = coverage != null;
        boolean renderedFirstFrame = firstFrame;
        if (proxyCacheComplete && exo instanceof androidx.media3.mpvplayer.MpvPlayer nativeMpv
                && nativeMpv.hasCurrentLocalProxyReadEvidence(item, uri)) firstFrame = true;
        localProxyOrigin = proxyOrigin == null ? null : uri;
        localProxyCoverage = coverage;
        tail |= proxyCacheComplete;
        boolean externalLoopback = SiteApi.externalLoopbackOrigin(uri) != null && proxyOrigin == null;
        boolean always = PreloadSetting.isNextEpisodeAlwaysPreload();
        boolean directRouteAllowed = local != null && local.drmConfiguration == null && !exo.isCurrentMediaItemLive()
                && (externalLoopback
                || ((python || typeFour || jar || always) && SiteApi.isRemotePreparedHttpShape(routeUri))
                || SiteApi.isRemoteDirectUrlShape(routeUri)
                || SiteApi.isFileUrl(uri));
        boolean routeAllowed = (!appStream || registeredProxyTarget != null) && LocalProxyPreloadPolicy.allowCurrentRoute(
                directRouteAllowed, uri, python, proxyCacheComplete);
        boolean protectedQueueAllowed = queueAllowed && (proxyOrigin == null || proxyCacheComplete);
        boolean mpvWarmProjectionAllowed = mpv && !queueAllowed && PlayerSetting.isAutoPlay() && proxyOrigin == null;
        boolean projectionAllowed = protectedQueueAllowed || mpvWarmProjectionAllowed;
        Job owned = active != null && active.owner == this ? active : null;
        var memory = ExoMemoryPressureCoordinator.process().currentDecision(session);
        var analytics = PlaybackAnalyticsListener.getSnapshot();
        double bufferedWall = NextEpisodePolicy.wallTime(buffered, speed);
        // A proved complete tail has no time-to-starvation buffer requirement; measured samples stay unchanged.
        long policyBuffer = tail && !seekPending ? Long.MAX_VALUE
                : Double.isFinite(bufferedWall) ? (long) bufferedWall : 0;
        String denial = systemBlock(session);
        boolean tailBufferAllowed = proxyOrigin != null && playing && ready && renderedFirstFrame
                && !seekPending && !exo.isPlayingAd() && denial == null
                && Float.isFinite(speed) && speed > 0;
        shortVodTailPermit = ShortVodTailBufferPolicy.targetDurationMs(tailBufferAllowed, duration, position) > 0
                ? new ShortVodTailBufferPolicy.Permit(exo, item, session, now) : null;
        boolean proxySerialResolveAllowed = LocalProxyPreloadPolicy.mayResolveSerial(uri, python,
                proxyCacheComplete, duration > 0 && !exo.isCurrentMediaItemLive(), playing, ready, firstFrame,
                speed, exo.isPlayingAd(), seekPending, denial == null, memory == null || !memory.preloadPaused());
        var inputs = AutoPreloadPolicy.Inputs.capture(now, session,
                com.fongmi.android.tv.player.PlaybackRoute.classify(uri), policyBuffer, selectedBitrate(exo),
                analytics.rebufferCount(), exo.isLoading(), PlaybackAnalyticsListener.getBufferTrend(),
                PlaybackAnalyticsListener.getThroughputSnapshot(), context,
                memory != null && memory.preloadPaused(), owned != null && !owned.cancelled);
        if (mpv && session.active() && session.equals(context.session())) {
            inputs = new AutoPreloadPolicy.Inputs(inputs.session(), true, inputs.route(), inputs.bufferedMs(),
                    inputs.mediaBitrateBitsPerSecond(), inputs.rebufferCount(), inputs.loading(), inputs.trend(),
                    inputs.throughput(), AutoPreloadPolicy.SystemEvidence.capture(context.device(), now),
                    inputs.memoryPreloadPaused(), inputs.preloadActive(), inputs.foregroundEofRecoveryAgeMs(),
                    inputs.nowElapsedMs());
        }
        if (firstFrame && ready && duration > 0 && Float.isFinite(speed) && speed > 0) autoObservedPlayable = true;
        var auto = autoObservedPlayable
                ? proxySerialResolveAllowed ? new AutoPreloadPolicy.Decision(PreloadSetting.MIN_THREADS,
                        Math.max(1, PreloadSetting.getPreloadDurationMs(PlayerSetting.EXO)),
                        "SERIAL_PROXY", "current_disk_cache_complete") : autoPolicy.evaluate(inputs)
                : new AutoPreloadPolicy.Decision(0, 0, "paused", "first-frame-pending");
        var traffic = ExoPreloadTrafficCoordinator.process();
        boolean alwaysReady = always && denial == null && ready && playing && firstFrame && !seekPending
                && Float.isFinite(speed) && speed > 0 && (tail || NextEpisodePolicy.hasRunway(bufferedWall, false))
                && (memory == null || !memory.preloadPaused());
        boolean admittedWithoutTraffic = routeAllowed && denial == null && (auto.enabled() || alwaysReady)
                && (jar || protectedQueueAllowed || always);
        boolean trafficActive = !mpv && traffic.isActive(session);
        boolean admitted = admittedWithoutTraffic && (mpv || owned != null || !trafficActive);
        var saved = resolved.peek(key(target), now);
        boolean usable = saved != null && SiteApi.canReuseExoPlaylistResult(saved.payload());
        if (heldRaw != null && !SiteApi.canReuseExoPlaylistResult(heldRaw)) {
            if (offsetCandidate != null && offsetCandidate.prepared() == heldRaw
                    && (!always || !SiteApi.matchesQueuedExoVodScope(heldRaw))) {
                offsetCandidate = null;
            }
            clearResolved();
            saved = null;
            usable = false;
        }
        if (!usable && lastDraft != null && !lastDraft.isQueuedScopeCurrent()) {
            clearDraft(); clearResolved();
        }
        var draft = usable ? saved.playlistResult() : null;
        if (draft != null && !draft.isCurrent()) { clearDraft(); clearResolved(); draft = null; usable = false; }
        var activeOffset = offsetCandidate != null && offsetCandidate.current() == current
                && offsetCandidate.session().equals(session)
                && SiteApi.matchesQueuedExoVodScope(offsetCandidate.prepared()) ? offsetCandidate : null;
        long deadline = usable ? NextEpisodeResolution.startBy(saved.payload().created())
                : activeOffset != null ? NextEpisodeResolution.startBy(activeOffset.createdAtMs()) : -1;
        var sample = new NextEpisodePolicy.Sample(now, playbackEnd, position, speed, buffered, tail,
                playing, ready, firstFrame, seekPending, admitted);
        diagnosticSample = sample;
        diagnosticCreated = usable ? saved.payload().created() : activeOffset != null ? activeOffset.createdAtMs() : -1;
        policy.setAlwaysPreload(PreloadSetting.isNextEpisodeAlwaysPreload());
        int rebuffers = analytics.rebufferCount();
        if (jarLoopback && rebuffers > jarRebufferBaseline) { jarLoopback = false; if (owned != null && !owned.cancelled) { owned.cancel(); SpiderDebug.log("exo-next-episode", "actor=offset-preload phase=foreground_rebuffer_paused"); } }
        var decision = policy.evaluate(sample, owned != null && !owned.cancelled, deadline, draft != null, mpv);
        String sampleKey = session.generation() + ":" + decision.action() + ":" + decision.reason()
                + ":" + auto.reason() + ":" + denial + ":" + routeAllowed + ":" + proxyCacheComplete
                + ":" + playing + ":" + ready + ":" + firstFrame + ":" + seekPending + ":" + tail;
        if (sampleDiagnostics.allow(sampleKey, now)) {
            String nativeBlock = nativeSample == null ? null
                    : mpvRunwayBlockReason(nativeSample, speed, owned != null && !owned.cancelled);
            emitDiagnostic("actor=admission phase=" + decision.action() + " reason=" + decision.reason()
                    + " session=" + session.generation() + " engine=" + (mpv ? "mpv" : "exo")
                    + " sourceType=" + (python ? "python" : typeFour ? "type_four" : "other")
                    + " positionMs=" + position + " durationMs=" + duration + " bufferedMs=" + buffered
                    + " speed=" + speed + " playing=" + playing + " ready=" + ready + " firstFrame=" + firstFrame
                    + " renderedFirstFrame=" + renderedFirstFrame + " seekPending=" + seekPending + " fullTail=" + tail
                    + " queueAllowed=" + queueAllowed + " protectedQueueAllowed=" + protectedQueueAllowed
                    + " routeAllowed=" + routeAllowed + " proxy=" + (proxyOrigin != null)
                    + " proxyCacheComplete=" + proxyCacheComplete + " proxySerial=" + proxySerialResolveAllowed
                    + " systemBlock=" + (denial == null ? "none" : denial) + " autoEnabled=" + auto.enabled()
                    + " autoReason=" + auto.reason() + " workerActive=" + (active != null)
                    + " workerOwned=" + (owned != null) + " workerCancelled=" + (active != null && active.cancelled)
                    + " draftReady=" + (draft != null)
                    + (nativeSample == null ? "" : " nativeBufferedPositionMs=" + nativeSample.bufferedPositionMs()
                    + " cacheEof=" + nativeSample.cacheEof() + " nativeFullyBuffered=" + nativeSample.nativeFullyBuffered()
                    + " nativeBlock=" + (nativeBlock == null ? "none" : nativeBlock)));
        }
        if (owned != null) owned.updatePlaybackWindow(now, playbackEnd, position, speed);
        if (!mpv && owned == null) {
            boolean wantsWork = admittedWithoutTraffic && (policy.wantsResolveSoon(
                    new NextEpisodePolicy.Sample(now, playbackEnd, position, speed, buffered, tail,
                            playing, ready, firstFrame, seekPending, true),
                    deadline, draft != null, false, protectedQueueAllowed && (python || typeFour))
                    || (protectedQueueAllowed && trafficActive && draft != null && draft.canQueueAt(exo, now)));
            if (wantsWork) armPendingResolve(session, now + PENDING_RESOLVE_WINDOW_MS);
            else clearPendingResolve(session);
        }
        sampledAt = now;
        foregroundAdmitted = routeAllowed && denial == null && (auto.enabled() || alwaysReady)
                && playing && ready && firstFrame && !seekPending
                && Float.isFinite(speed) && speed > 0 && (tail || NextEpisodePolicy.hasRunway(bufferedWall, true));
        if (decision.action() == NextEpisodePolicy.Action.CANCEL) {
            if (owned != null) { owned.traceCancel(decision.reason()); owned.cancel(); }
            trace(denial != null ? denial : !auto.enabled() ? "auto_" + auto.reason() : decision.reason());
            return;
        }
        if (active != null) {
            trace(active.cancelled ? "waiting_cancelled_worker" : owned == null ? "waiting_worker_slot" : "resolving");
            return;
        }
        if (decision.action() == NextEpisodePolicy.Action.WAIT) {
            trace(proxyOrigin != null && !proxyCacheComplete ? "proxy_waiting_current_disk_cache"
                    : !routeAllowed ? "unsupported_current_route" : denial != null ? denial
                    : !auto.enabled() ? "auto_" + auto.reason() : decision.reason());
            return;
        }
        boolean projection = decision.action() == NextEpisodePolicy.Action.PROJECT;
        if (projection && (!projectionAllowed || !(python || typeFour))) { trace("projection_blocked"); return; }
        if (decision.action() == NextEpisodePolicy.Action.REFRESH) { clearDraft(); clearResolved(); }
        var registration = mpv ? null : traffic.acquire(session, ExoPreloadTrafficCoordinator.Source.CUSTOM);
        if (!mpv && !registration.active()) { trace("waiting_system_or_traffic"); return; }
        boolean projectNow = canAttemptQueueProjection(projectionAllowed, mpv, proxyOrigin != null,
                projection ? deadline : NextEpisodeResolution.startBy(now), now,
                NextEpisodePolicy.wallTime(playbackEnd - position, speed));
        trace(proxySerialResolveAllowed && decision.action() == NextEpisodePolicy.Action.RESOLVE
                ? "proxy_serial_resolving" : decision.reason());
        Job job = new Job(this, exo, target, session, registration, python, typeFour, projectNow, mpv,
                projection && usable ? saved.payload() : null);
        job.late = decision.action() == NextEpisodePolicy.Action.REFRESH;
        clearPendingResolve(session);
        active = job;
        exo.addListener(job);
        WORKER.execute(job);
    }

    private static long selectedBitrate(Player player) {
        var estimate = PlaybackAnalyticsListener.getMediaBitrateEstimate();
        if (estimate.reliable()) return estimate.bitrateBitsPerSecond();
        var video = TrackUtil.selectedFormat(player.getCurrentTracks(), C.TRACK_TYPE_VIDEO);
        var audio = TrackUtil.selectedFormat(player.getCurrentTracks(), C.TRACK_TYPE_AUDIO);
        return ExoPlaybackDiagnostics.combinedBitrate(video, audio);
    }

    private void rejectMpvQueue(String reason) { reportBlocked(reason); }

    public void reportBlocked(String reason) {
        String previous = lastPhase;
        reset();
        lastPhase = previous;
        trace(reason);
    }

    private static NextEpisodeResolution.Key key(Target target) {
        return new NextEpisodeResolution.Key(target.content(), target.site(), target.line(), target.flag(), target.next());
    }

    private boolean claimMpvForegroundRetry(PlaylistDraft draft, boolean ready) {
        if (!ready || !attempted || mpvForegroundRetryUsed || draft == null
                || !draft.mpvForegroundYielded || !draft.isQueuedScopeCurrent()) return false;
        mpvForegroundRetryUsed = true;
        return true;
    }

    private void traceBufferGate(Player gate, androidx.media3.mpvplayer.MpvPlayer.VodForegroundSample sample,
                                 String reason, boolean interrupting) {
        boolean repeat = "waiting_foreground_buffer".equals(lastPhase)
                && (sample == null || java.util.Objects.equals(lastMpvForegroundReason, reason));
        if (sample != null && (interrupting || !repeat)) {
            ((androidx.media3.mpvplayer.MpvPlayer) gate).logVodForegroundBlock(null,
                    interrupting ? "prepare_interrupted" : "prepare_wait", reason, sample);
        }
        if (repeat) return;
        lastPhase = "waiting_foreground_buffer";
        lastMpvForegroundReason = reason;
        long duration = sample == null ? gate.getDuration() : sample.durationMs();
        long buffered = sample == null ? gate.getTotalBufferedDuration() : sample.bufferedMs();
        boolean tail = NextEpisodeResolution.bufferedToEnd(duration,
                sample == null ? gate.getBufferedPosition() : sample.bufferedPositionMs());
        com.github.catvod.crawler.SpiderDebug.log("exo-next-episode",
                "actor=prepare phase=waiting_foreground_buffer playing=%s state=%d bufferedMs=%d positionMs=%d durationMs=%d tail=%s",
                sample == null ? gate.isPlaying() : sample.playing(), sample == null ? gate.getPlaybackState() : sample.state(),
                buffered, sample == null ? gate.getCurrentPosition() : sample.positionMs(), duration, tail);
        if (com.fongmi.android.tv.BuildConfig.DEBUG) android.util.Log.i("E-SP14-RESOLVE",
                "phase=waiting_foreground_buffer bufferedMs=" + buffered + " tail=" + tail);
    }

    public void traceScheduler(String phase, boolean mpv) {
        long session = PlaybackAutoContextStore.process().snapshot().session().generation();
        if (schedulerDiagnostics.allow(session + ":" + phase + ":" + mpv, android.os.SystemClock.elapsedRealtime())) {
            emitDiagnostic("actor=scheduler phase=" + phase + " session=" + session
                    + " engine=" + (mpv ? "mpv" : "other"));
        }
    }

    private static void emitDiagnostic(String message) {
        com.github.catvod.crawler.SpiderDebug.log("exo-next-episode", "%s", message);
        if (com.fongmi.android.tv.BuildConfig.DEBUG) android.util.Log.i("E-SP14-RESOLVE", message);
    }

    private void trace(String phase) {
        long session = currentSession == null ? 0 : currentSession.generation();
        if (!phaseDiagnostics.allow(session + ":" + phase, android.os.SystemClock.elapsedRealtime())) return;
        String previous = lastPhase;
        lastPhase = phase;
        var sample = diagnosticSample;
        long now = sample == null ? android.os.SystemClock.elapsedRealtime() : sample.now();
        double runway = sample == null ? Double.NaN : NextEpisodePolicy.wallTime(sample.bufferedMediaMs(), sample.speed());
        double remaining = sample == null ? Double.NaN : NextEpisodePolicy.wallTime(sample.duration() - sample.position(), sample.speed());
        long age = diagnosticCreated < 0 ? -1 : now - diagnosticCreated;
        com.github.catvod.crawler.SpiderDebug.log("exo-next-episode",
                "actor=prepare phase=%s previous=%s session=%d actualPlayMs=%d runwayWallMs=%.0f remainingWallMs=%.0f rawAgeMs=%d attempts=%d",
                phase, previous == null ? "unobserved" : previous, currentSession == null ? 0 : currentSession.generation(),
                policy.playedMs(), runway, remaining, age, policy.attempts());
        if (com.fongmi.android.tv.BuildConfig.DEBUG) android.util.Log.i("E-SP14-RESOLVE",
                "actor=prepare phase=" + phase + " session=" + session + " actualPlayMs=" + policy.playedMs());
    }



    /** Foreground worker only: caller owns cancellation and must prove explicit adjacent intent. */
    public static PlaylistDraft projectExplicitMpv(SiteApi.PreparedVodPlayer raw,
            PlaybackAutoContext.SessionToken session, long selectedHlsBitrate,
            java.util.function.Consumer<VodMpvQueueTransport> own) throws IOException {
        return projectExplicitMpv(raw, session, selectedHlsBitrate, 0L, own);
    }

    public static PlaylistDraft projectExplicitMpv(SiteApi.PreparedVodPlayer raw,
            PlaybackAutoContext.SessionToken session, long selectedHlsBitrate, long warmStartMs,
            java.util.function.Consumer<VodMpvQueueTransport> own) throws IOException {
        if (raw == null || session == null || own == null || !SiteApi.canReuseExoPlaylistResult(raw)
                || !session.equals(PlaybackAutoContextStore.process().snapshot().session())) return null;
        Result result = SiteApi.prepareMpvPlaylistResult(raw);
        if (result == null) return null;
        var policy = com.fongmi.android.tv.setting.Setting.adblockPolicy();
        var spec = PlaySpec.from(result, "", androidx.media3.common.MediaMetadata.EMPTY);
        spec.setHeaders(new java.util.HashMap<>(spec.getHeaders()));
        VodMpvQueueTransport lease = VodMpvQueueTransport.openBound(result.getRealUrl(), spec.checkUa().getHeaders(),
                policy.enabled(), selectedHlsBitrate, Math.max(0L, warmStartMs), own);
        boolean transferred = false;
        try {
            String mime = lease.manifestMimeType();
            if (mime != null) result.setFormat(mime.contains("mpegurl") ? MimeTypes.APPLICATION_M3U8 : mime);
            var draft = new PlaylistDraft(result, raw, session, true, lease);
            if (!draft.isCurrent() || !policy.equals(com.fongmi.android.tv.setting.Setting.adblockPolicy())) return null;
            transferred = true;
            return draft;
        } finally {
            if (!transferred) lease.close();
        }
    }

    public static final class PlaylistDraft {
        private final Result result;
        private final SiteApi.PreparedVodPlayer prepared;
        private final PlaybackAutoContext.SessionToken session;
        private final boolean mpv;
        private final com.fongmi.android.tv.setting.Setting.AdblockPolicy hlsAdPolicy;
        private VodMpvQueueTransport transport;
        private boolean mpvForegroundYielded;
        private boolean activePlayback;
        private NextEpisodePreload localProxyOwner;
        private boolean localRawTransferred;
        private boolean localQueueAttached;

        private PlaylistDraft(Result result, SiteApi.PreparedVodPlayer prepared, PlaybackAutoContext.SessionToken session,
                              boolean mpv, VodMpvQueueTransport transport) {
            this.result = result;
            this.prepared = prepared;
            this.session = session;
            this.mpv = mpv;
            this.hlsAdPolicy = transport == null || transport.hlsAdblockAtPrepare() == null ? null
                    : com.fongmi.android.tv.setting.Setting.adblockPolicy();
            this.transport = transport;
        }

        public Result result() { return result; }
        public SiteApi.PreparedVodPlayer prepared() { return prepared; }
        public boolean mpv() { return mpv; }
        @androidx.annotation.Nullable
        public LocalProxyPreloadTask.QueueLease leaseLocalProxyQueue(String mediaId) {
            if (localProxyOwner == null || !isCurrent()) return null;
            try {
                return SiteApi.leaseLocalProxyQueue(prepared, mediaId, () -> isCurrent()
                        && localProxyOwner.localProxyQueuePermitted(prepared), () -> isCurrent() && systemAllows(session));
            } catch (IOException refused) { return null; }
        }
        public boolean usesLocalProxyQueue() { return localProxyOwner != null; }
        public boolean usesExoLocalProxyQueue() { return localProxyOwner != null && !mpv; }
        public void markLocalQueueAttached() { localQueueAttached = true; }
        public void detachLocalQueue() { localQueueAttached = false; closeUnused(); }

        public long startBy() { return NextEpisodeResolution.startBy(prepared.created()); }
        public void markActive() { activePlayback = true; }
        public boolean canQueueAt(Player player, long now) {
            return player != null && player.getDuration() > 0 && player.getCurrentPosition() >= 0
                    && isCurrent() && NextEpisodeResolution.canStartBy(startBy(), now,
                    NextEpisodePolicy.wallTime(player.getDuration() - player.getCurrentPosition(),
                            player.getPlaybackParameters().speed));
        }
        public void markForegroundYielded() {
            if (mpv && transport == null) mpvForegroundYielded = true;
        }
        public VodMpvQueueTransport takeTransport() {
            var old = transport;
            transport = null;
            return old;
        }
        public void closeUnused() {
            if (localRawTransferred && !localQueueAttached && !activePlayback) {
                SiteApi.releaseLocalProxyPrepared(prepared);
                localRawTransferred = false;
            }
            var unused = takeTransport();
            if (unused != null) com.fongmi.android.tv.utils.Task.execute(unused::close);
        }
        public boolean isCurrent() {
            return android.os.SystemClock.elapsedRealtime() < startBy() && session.equals(PlaybackAutoContextStore.process().snapshot().session())
                    && SiteApi.canReuseExoPlaylistResult(prepared) && isMpvAdPolicyCurrent();
        }

        public boolean isMpvAdPolicyCurrent() {
            return hlsAdPolicy == null || hlsAdPolicy.equals(com.fongmi.android.tv.setting.Setting.adblockPolicy());
        }

        public boolean isQueuedScopeCurrent() {
            return (activePlayback || android.os.SystemClock.elapsedRealtime() < startBy())
                    && session.equals(PlaybackAutoContextStore.process().snapshot().session())
                    && SiteApi.matchesQueuedExoVodScope(prepared) && (!mpv || isMpvAdPolicyCurrent());
        }

        public MpvForegroundBlock mpvForegroundQueueBlock(androidx.media3.mpvplayer.MpvPlayer player) {
            String reason = systemBlock(session);
            if (reason == null && !com.fongmi.android.tv.setting.PlayerSetting.isAutoPlay()) reason = "autoplay_disabled";
            var sample = player.vodForegroundSample();
            if (reason == null) reason = usesLocalProxyQueue()
                    ? player.hasLocalProxyTailCoverage(localProxyOwner.localProxyOrigin) ? null : "tail_not_confirmed"
                    : mpvRunwayBlockReason(sample, player.getPlaybackParameters().speed, true);
            return reason == null ? null : new MpvForegroundBlock(reason, sample);
        }

        public boolean foregroundAllowsQueue(Player player) {
            if (localProxyOwner != null && !localProxyOwner.localProxyQueuePermitted(prepared)) return false;
            if (!systemAllows(session) || !com.fongmi.android.tv.setting.PlayerSetting.isAutoPlay()
                    || !player.isPlaying() || player.isPlayingAd() || player.getPlaybackState() != Player.STATE_READY) return false;
            return safeBuffer(player) || !mpv && NextEpisodeResolution.bufferedToEnd(player.getDuration(), player.getBufferedPosition());
        }

        public Runnable takeTrafficLease(Player player) {
            if (!canQueueAt(player, android.os.SystemClock.elapsedRealtime()) || !foregroundAllowsQueue(player)) return null;
            if (mpv) return transport == null ? null : () -> { };
            var coordinator = ExoPreloadTrafficCoordinator.process();
            if (coordinator.isActive(session)) return null;
            var lease = coordinator.acquire(session, ExoPreloadTrafficCoordinator.Source.MEDIA3);
            return lease.active() ? lease::close : null;
        }
    }

    private void publishOffsetCandidate(SiteApi.PreparedVodPlayer prepared, PlaybackAutoContext.SessionToken session, boolean jar, long timingMs) {
        if (!PreloadSetting.isNextEpisodePreload() || current == null || prepared == null || !session.equals(currentSession)
                || !SiteApi.matchesQueuedExoVodScope(prepared)) return;
        String origin = SiteApi.preparedExternalLoopbackOrigin(prepared);
        boolean loopback = origin != null;
        offsetCandidate = new OffsetPreloadCandidate(session, current, prepared, origin, loopback, prepared.created());
        if (heldRaw != prepared) SiteApi.releaseLocalProxyPrepared(heldRaw);
        heldRaw = prepared;
        SpiderDebug.log("exo-next-episode", "actor=offset-preload phase=prepared jar=%s loopback=%s resolveMs=%d", jar, loopback, timingMs);
    }

    @Nullable public OffsetPreloadCandidate peekOffsetCandidate(Player activePlayer, Target target, long now) {
        var c = offsetCandidate;
        boolean fresh = PreloadSetting.isNextEpisodeAlwaysPreload()
                || NextEpisodeResolution.isFresh(c == null ? -1 : c.createdAtMs(), now);
        if (activePlayer == null || activePlayer != player || target == null || !target.equals(candidate)
                || activePlayer.getCurrentMediaItem() != current || !PreloadSetting.isNextEpisodePreload() || c == null
                || c.current() != current || !c.session().equals(PlaybackAutoContextStore.process().snapshot().session())
                || !fresh || !SiteApi.matchesQueuedExoVodScope(c.prepared())) return null;
        return c;
    }

    public boolean isForegroundAdmitted() { return foregroundAdmitted; }
    public void clearOffsetCandidate() { offsetCandidate = null; }

    @Nullable public OffsetPreloadCandidate takeOffsetCandidate(Player activePlayer, Target target, long now) {
        var c = peekOffsetCandidate(activePlayer, target, now);
        if (c == null) return null;
        cancelOwned(); clearDraft(); resolved.clear(); offsetCandidate = null;
        if (heldRaw == c.prepared()) heldRaw = null;
        return c;
    }

    public PlaylistDraft peekPlaylistResult(Player activePlayer, Target target, long now) {
        if (activePlayer == null || activePlayer != player || target == null || !target.equals(candidate)
                || activePlayer.getCurrentMediaItem() != current || !PreloadSetting.isNextEpisodePreload()) return null;
        var entry = resolved.peek(new NextEpisodeResolution.Key(target.content(), target.site(), target.line(), target.flag(), target.next()), now);
        if (entry == null || entry.current() != current
                || !entry.session().equals(PlaybackAutoContextStore.process().snapshot().session())) return null;
        var draft = entry.playlistResult();
        if (draft != null && !draft.isMpvAdPolicyCurrent()) {
            draft.closeUnused();
            if (lastDraft == draft) lastDraft = null;
            clearResolved();
            trace("mpv_hls_ad_policy_changed");
            return null;
        }
        return draft != null && draft.mpvForegroundYielded ? null : draft;
    }

    /** Transfers only a completed, protected projection; never waits for its worker. */
    public PlaylistDraft takePlaylistResult(Player activePlayer, Target target, long now) {
        Resolved entry = matchingResult(activePlayer, target, now);
        PlaylistDraft draft = entry == null ? null : entry.playlistResult();
        if (draft == null || !draft.isCurrent() || draft.mpvForegroundYielded) return null;
        cancelOwned();
        if (draft.usesLocalProxyQueue()) {
            draft.localRawTransferred = true;
            if (heldRaw == entry.payload()) heldRaw = null;
        }
        clearResolved();
        if (lastDraft == draft) lastDraft = null;
        trace("manual_projected_result_reserved");
        return draft;
    }

    /** Raw is validated identity, not a protected MPV transport or permission to skip foreground validation. */
    public SiteApi.PreparedVodPlayer takeRawPrepared(Player activePlayer, Target target, long now) {
        Resolved entry = matchingResult(activePlayer, target, now);
        if (entry == null || entry.playlistResult() != null
                || SiteApi.prepareMpvPlaylistResult(entry.payload()) == null) return null;
        cancelOwned();
        clearResolved();
        clearDraft();
        trace("manual_raw_result_reserved");
        return entry.payload();
    }

    /** Restores a fresh raw payload when explicit cutover declines before taking playback ownership. */
    public void restoreUnconsumedPrepared(Player activePlayer, Target target, PlaylistDraft draft) {
        if (draft == null || draft.usesLocalProxyQueue()) return;
        restoreUnconsumedRaw(activePlayer, target, draft.prepared());
    }

    public void restoreUnconsumedRaw(Player activePlayer, Target target, SiteApi.PreparedVodPlayer raw) {
        if (activePlayer == null || activePlayer != player || target == null || !target.equals(candidate)
                || activePlayer.getCurrentMediaItem() != current || raw == null
                || SiteApi.isLocalProxyPreparedResult(raw) || !SiteApi.canReuseExoPlaylistResult(raw)
                || currentSession == null || !currentSession.equals(PlaybackAutoContextStore.process().snapshot().session())) {
            return;
        }
        long now = android.os.SystemClock.elapsedRealtime();
        if (!NextEpisodeResolution.isFresh(raw.created(), now)) return;
        resolved.publish(key(target), new Resolved(currentSession, current, raw, null), raw.created());
        trace("manual_result_restored");
    }

    private Resolved matchingResult(Player activePlayer, Target target, long now) {
        if (activePlayer == null || activePlayer != player || target == null || !target.equals(candidate)
                || activePlayer.getCurrentMediaItem() != current || !PreloadSetting.isNextEpisodePreload()) return null;
        Resolved entry = resolved.peek(key(target), now);
        return entry != null && now < NextEpisodeResolution.startBy(entry.payload().created())
                && entry.current() == current && entry.session().equals(currentSession)
                && entry.session().equals(PlaybackAutoContextStore.process().snapshot().session())
                && SiteApi.canReuseExoPlaylistResult(entry.payload()) ? entry : null;
    }

    public SiteApi.PreparedVodPlayer takePrepared(Player activePlayer, String content, String site,
                                                      String line, String flag, String id) {
        if (activePlayer != player || !PreloadSetting.isNextEpisodePreload()) {
            trace("fallback_scope_or_disabled");
            clearDraft();
            clearResolved();
            return null;
        }
        var prepared = resolved.take(new NextEpisodeResolution.Key(content, site, line, flag, id),
                android.os.SystemClock.elapsedRealtime());
        if (heldRaw != null && (prepared == null || heldRaw != prepared.payload()))
            SiteApi.releaseLocalProxyPrepared(heldRaw);
        heldRaw = null;
        cancelOwned();
        clearDraft();
        if (prepared == null || prepared.current() != activePlayer.getCurrentMediaItem()
                || !prepared.session().equals(PlaybackAutoContextStore.process().snapshot().session())) {
            if (prepared != null) SiteApi.releaseLocalProxyPrepared(prepared.payload());
            trace("fallback_no_result");
            return null;
        }
        if (!SiteApi.canReuseExoPlaylistResult(prepared.payload())
                || SiteApi.isLocalProxyPreparedResult(prepared.payload())
                && !SiteApi.isPreparedLocalProxyOrigin(prepared.payload(), localProxyOrigin)) {
            SiteApi.releaseLocalProxyPrepared(prepared.payload());
            trace("fallback_requires_ordinary_resolution");
            return null;
        }
        trace("fallback_reuse_result");
        return prepared.payload();
    }

    private static boolean canAttemptQueueProjection(boolean allowed, boolean mpv, boolean localProxy,
            long startBy, long now, double remainingWallMs) {
        return allowed && (!mpv || localProxy || NextEpisodeResolution.canStartBy(startBy, now, remainingWallMs));
    }

    private static void recordJobResolutionTiming(NextEpisodePolicy policy, String localProxyOrigin, boolean hasDraft,
            long resolveMs, long prepareMs, long timeoutMs) {
        recordResolutionTiming(policy, localProxyOrigin != null, resolveMs, prepareMs, timeoutMs);
    }

    private static void recordResolutionTiming(NextEpisodePolicy policy, boolean nativeProxyQueue,
            long resolveMs, long prepareMs, long timeoutMs) {
        if (!nativeProxyQueue) policy.observedTiming(resolveMs, prepareMs, timeoutMs);
    }

    static long warmLocalProxyPrefix(LocalProxyPreloadTask proxy, java.util.function.BooleanSupplier available)
            throws java.io.IOException {
        var warmCache = MediaSourceFactory.getCache();
        if (!MediaSourceFactory.getCacheWriteDecision().writeAllowed() || !available.getAsBoolean()) return 0;
        return proxy.warm(warmCache, 64 * 1024);
    }

    private boolean localProxySampleCurrent(long now) {
        if (player instanceof androidx.media3.mpvplayer.MpvPlayer nativeMpv)
            return nativeMpv.hasCurrentLocalProxyReadEvidence(current, localProxyOrigin);
        return now >= sampledAt && now - sampledAt <= 1_500;
    }

    private boolean localProxyQueuePermitted(SiteApi.PreparedVodPlayer prepared) {
        long now = android.os.SystemClock.elapsedRealtime();
        var coverage = localProxyCoverage;
        String denied = !foregroundAdmitted ? "foreground_not_admitted"
                : !localProxySampleCurrent(now) ? "native_read_evidence"
                : coverage == null || !coverage.isCurrent() ? "tail_coverage"
                : !NextEpisodeResolution.isFresh(prepared.created(), now) ? "raw_expired"
                : !SiteApi.canReuseExoPlaylistResult(prepared) ? "source_scope"
                : !SiteApi.isPreparedLocalProxyOrigin(prepared, localProxyOrigin) ? "helper_origin"
                : currentSession == null || !currentSession.equals(PlaybackAutoContextStore.process().snapshot().session()) ? "session_changed"
                : !systemAllows(currentSession) ? "system_gate" : null;
        if (denied != null && !denied.equals(lastLocalQueueRefusal)) {
            com.github.catvod.crawler.SpiderDebug.log("exo-next-episode", "actor=queue phase=proxy_permission_lost reason=%s", denied);
        }
        lastLocalQueueRefusal = denied;
        return denied == null;
    }

    private void clearResolved() {
        resolved.clear();
        SiteApi.releaseLocalProxyPrepared(heldRaw);
        heldRaw = null;
    }

    private void clearDraft() {
        if (lastDraft != null) lastDraft.closeUnused();
        lastDraft = null;
    }

    public void reset() {
        var permit = shortVodTailPermit;
        if (permit != null && permit.owner() == player) shortVodTailPermit = null;
        clearPendingResolve(currentSession);
        cancelOwned();
        clearDraft();
        clearResolved();
        policy = new NextEpisodePolicy();
        autoPolicy = new AutoPreloadPolicy();
        foregroundAdmitted = false;
        localProxyOrigin = null;
        registeredProxyRoute = null;
        localProxyCoverage = null;
        autoObservedPlayable = false;
        diagnosticSample = null;
        diagnosticCreated = -1;
        candidate = null;
        offsetCandidate = null;
        jarLoopback = false;
        jarLoopbackOrigin = null;
        current = null;
        player = null;
        currentSession = null;
        lastPhase = null;
        lastMpvForegroundReason = null;
        attempted = false;
        mpvForegroundRetryUsed = false;
        mpvWarmStartMs = 0L;
        recovery.reset();
    }

    private void cancelOwned() {
        if (active != null && active.owner == this) active.cancel();
    }

    static boolean yieldToCurrentEpisode() {
        Job current = active;
        if (current != null) {
            if (current.mediaBusy) {
                current.cancel();
                return true;
            }
            return !current.cancelled;
        }
        return hasPendingResolve(android.os.SystemClock.elapsedRealtime());
    }

    private static void armPendingResolve(PlaybackAutoContext.SessionToken session, long untilMs) {
        if (session == null || !session.active()) return;
        pendingResolve = new PendingResolve(session, untilMs);
    }

    private static void clearPendingResolve(@Nullable PlaybackAutoContext.SessionToken session) {
        PendingResolve current = pendingResolve;
        if (current != null && (session == null || current.session().equals(session))) pendingResolve = null;
    }

    private static boolean hasPendingResolve(long now) {
        PendingResolve current = pendingResolve;
        if (current == null) return false;
        if (now >= current.untilMs() || !PreloadSetting.isNextEpisodePreload()) {
            pendingResolve = null;
            return false;
        }
        var context = PlaybackAutoContextStore.process().snapshot();
        if (!context.active() || !current.session().equals(context.session())) {
            pendingResolve = null;
            return false;
        }
        return true;
    }

    static void armPendingResolveForTest(PlaybackAutoContext.SessionToken session, long untilMs) {
        armPendingResolve(session, untilMs);
    }

    static void clearPendingResolveForTest() {
        pendingResolve = null;
    }

    public record MpvForegroundBlock(String reason, androidx.media3.mpvplayer.MpvPlayer.VodForegroundSample sample) {
        public boolean retainQueuedSuccessor() {
            if (sample == null || sample.state() != Player.STATE_READY || !sample.playing() || sample.playingAd()
                    || sample.seekTargetPending() || sample.nativeFullyBuffered() || sample.durationMs() <= 0
                    || sample.positionMs() < 0 || sample.bufferedPositionMs() < 0
                    || NextEpisodeResolution.bufferedToEnd(sample.durationMs(), sample.bufferedPositionMs())) return false;
            long duration = sample.durationMs();
            if ("at_end_without_full_tail".equals(reason)) return sample.positionMs() >= duration;
            if (sample.positionMs() >= duration
                    || !("tail_not_confirmed".equals(reason) || "runway_low".equals(reason))) return false;
            return sample.bufferedMs() >= 0 && sample.bufferedMs() < duration - sample.positionMs();
        }
    }

    // Keep full-tail evidence strict: ordinary runway must not bypass the auto policy or proxy proof.
    private static String mpvBufferBlockReason(androidx.media3.mpvplayer.MpvPlayer.VodForegroundSample sample) {
        if (sample.seekTargetPending()) return "seek_pending";
        if (sample.state() != Player.STATE_READY) return "player_not_ready";
        if (sample.playingAd()) return "playing_ad";
        if (!sample.playing()) return "not_playing";
        long duration = sample.durationMs();
        if (duration <= 0) return "duration_unavailable";
        if (sample.nativeFullyBuffered() || NextEpisodeResolution.bufferedToEnd(duration, sample.bufferedPositionMs()))
            return null;
        long position = sample.positionMs();
        if (position >= duration) return "at_end_without_full_tail";
        return sample.bufferedMs() >= duration - position ? null : "tail_not_confirmed";
    }

    private static String mpvRunwayBlockReason(androidx.media3.mpvplayer.MpvPlayer.VodForegroundSample sample,
                                                float speed, boolean entered) {
        String reason = mpvBufferBlockReason(sample);
        if (reason != null && !"tail_not_confirmed".equals(reason)) return reason;
        if (!Float.isFinite(speed) || speed <= 0) return "speed_invalid";
        if (sample.positionMs() < 0) return "position_unavailable";
        if (reason == null) return null;
        return NextEpisodePolicy.hasRunway(NextEpisodePolicy.wallTime(sample.bufferedMs(), speed), entered)
                ? null : "runway_low";
    }

    private static boolean safeBuffer(Player player) {
        if (player instanceof androidx.media3.mpvplayer.MpvPlayer mpv)
            return mpvRunwayBlockReason(mpv.vodForegroundSample(), mpv.getPlaybackParameters().speed, false) == null;
        long duration = player.getDuration();
        return player.isPlaying() && player.getPlaybackState() == Player.STATE_READY
                && !player.isPlayingAd() && duration > 0
                && Float.isFinite(player.getPlaybackParameters().speed) && player.getPlaybackParameters().speed > 0
                && (NextEpisodePolicy.hasRunway(NextEpisodePolicy.wallTime(player.getTotalBufferedDuration(), player.getPlaybackParameters().speed), false)
                || NextEpisodeResolution.bufferedToEnd(duration, player.getBufferedPosition()));
    }

    private static boolean systemAllows(PlaybackAutoContext.SessionToken session) {
        return systemBlock(session) == null;
    }

    private static String systemBlock(PlaybackAutoContext.SessionToken session) {
        App app = App.get();
        ConnectivityManager connectivity = app.getSystemService(ConnectivityManager.class);
        NetworkCapabilities network = connectivity == null ? null : connectivity.getNetworkCapabilities(connectivity.getActiveNetwork());
        if (network == null) return "network_unavailable";
        if (!network.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) return "network_unvalidated";
        if (!network.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)) return "metered_network";
        PowerManager power = app.getSystemService(PowerManager.class);
        if (power == null) return "power_status_unavailable";
        if (power.isPowerSaveMode()) return "power_save";
        if (android.os.Build.VERSION.SDK_INT >= 29 && power.getCurrentThermalStatus() >= PowerManager.THERMAL_STATUS_SEVERE)
            return "thermal_limit";
        var memory = ExoMemoryPressureCoordinator.process().currentDecision(session);
        if (memory != null && memory.preloadPaused()) return "memory_policy_paused";
        ActivityManager manager = app.getSystemService(ActivityManager.class);
        if (manager == null) return "memory_status_unavailable";
        var info = new ActivityManager.MemoryInfo();
        manager.getMemoryInfo(info);
        return info.lowMemory ? "device_low_memory" : null;
    }

    private record Publication(String identity, String key, long deadline, NextEpisodeRequest.Version version) {}

    private record PlaybackWindow(long sampledAt, double remainingWallMs) {
        double remainingAt(long now) {
            long age = now - sampledAt;
            return age >= 0 && age <= 1_500 && Double.isFinite(remainingWallMs)
                    ? Math.max(0, remainingWallMs - age) : Double.NaN;
        }
    }

    private static final class Job implements Runnable, Player.Listener {
        private final NextEpisodePreload owner;
        private final Player player;
        private final Target target;
        private final PlaybackAutoContext.SessionToken session;
        private final boolean python;
        private final boolean typeFour;
        private final boolean jar;
        private final boolean mpv;
        private final String localProxyOrigin;
        private final RegisteredProxyRoute registeredProxyRoute;
        private final VodResolveClient resolver;
        private final SiteApi.PreparedVodPlayer reuse;
        private final ExoPreloadTrafficCoordinator.Registration registration;
        private final int configuration = VodConfig.getCid();
        private final NextEpisodeRequest.TransferCancellation transfer = new NextEpisodeRequest.TransferCancellation();
        private volatile NextEpisodeCache task;
        private volatile LocalProxyPreloadTask localProxyTask;
        private String localProxyStage = "not_started";
        private volatile long localProxyRawCreated = -1;
        private volatile boolean mediaBusy;
        private volatile boolean cancelled;
        private volatile boolean rawResolveStarted;
        private boolean interrupted;
        private volatile boolean playlistAllowed;
        private volatile okhttp3.Call playlistProbe;
        private volatile okhttp3.Call typeFourProbe;
        private volatile VodMpvQueueTransport mpvProbe;
        private boolean detached;
        private boolean late;
        private final NextEpisodePolicy timingPolicy;
        private long startedAt;
        private long resolveMs = -1;
        private long prepareMs;
        private long projectionStartedAt = -1;
        private volatile PlaybackWindow playbackWindow;
        private final long selectedHlsBitrate;
        private final long warmStartMs;

        Job(NextEpisodePreload owner, Player player, Target target, PlaybackAutoContext.SessionToken session,
            ExoPreloadTrafficCoordinator.Registration registration, boolean python, boolean typeFour, boolean playlistAllowed, boolean mpv,
            SiteApi.PreparedVodPlayer reuse) {
            this.owner = owner;
            this.timingPolicy = owner.policy;
            this.player = player;
            this.target = target;
            this.session = session;
            this.registration = registration;
            this.python = python;
            this.typeFour = typeFour;
            this.jar = !python && !typeFour && SiteApi.supportsJarPreload(target.site());
            this.mpv = mpv;
            this.localProxyOrigin = owner.localProxyOrigin;
            this.registeredProxyRoute = owner.registeredProxyRoute;
            this.playlistAllowed = playlistAllowed;
            this.reuse = reuse;
            long now = android.os.SystemClock.elapsedRealtime();
            if (player != null) updatePlaybackWindow(now, player.getDuration(), player.getCurrentPosition(),
                    player.getPlaybackParameters().speed);
            else playbackWindow = new PlaybackWindow(now, Double.NaN);
            selectedHlsBitrate = player instanceof androidx.media3.mpvplayer.MpvPlayer nativePlayer
                    ? nativePlayer.selectedHlsBitrateForPreload() : 0;
            warmStartMs = mpv ? Math.max(0L, owner.mpvWarmStartMs) : 0L;
            this.resolver = python && reuse == null ? new VodResolveClient(App.get()) : null;
        }

        void updatePlaybackWindow(long now, long duration, long position, float speed) {
            playbackWindow = new PlaybackWindow(now, duration > 0 && position >= 0 && position < duration
                    ? NextEpisodePolicy.wallTime(duration - position, speed) : Double.NaN);
        }

        @Override public void onEvents(Player player, Player.Events events) {
            if (player.getCurrentMediaItem() != owner.current) {
                traceCancel("event_media_identity");
                cancel();
            } else if (!player.isPlaying() || player.isPlayingAd() || player.getPlaybackState() != Player.STATE_READY
                    || !runtimeRunway(player)) interruptForBuffer("event_buffer_gate");
        }

        @Override public void onPositionDiscontinuity(Player.PositionInfo from, Player.PositionInfo to, int reason) {
            if (reason != Player.DISCONTINUITY_REASON_SEEK && reason != Player.DISCONTINUITY_REASON_SEEK_ADJUSTMENT) return;
            if (java.util.Objects.equals(from.mediaItem, owner.current) && java.util.Objects.equals(to.mediaItem, owner.current))
                requestRecovery("interrupted_by_seek");
            if (mpv && playlistAllowed && !cancelled && active == this
                    && player instanceof androidx.media3.mpvplayer.MpvPlayer nativeMpv) {
                nativeMpv.logVodForegroundBlock(null, "prepare_probe_disabled", "seek_discontinuity",
                        nativeMpv.vodForegroundSample());
            }
            owner.autoPolicy.disrupt(android.os.SystemClock.elapsedRealtime());
            timingPolicy.discontinuity(android.os.SystemClock.elapsedRealtime());
            cancel();
        }

        void interruptForBuffer(String reason) {
            int state = player.getPlaybackState();
            if (player.getPlayWhenReady() && (state == Player.STATE_READY || state == Player.STATE_BUFFERING))
                requestRecovery("interrupted_by_foreground_buffer");
            traceCancel(reason);
            cancel();
        }

        private void requestRecovery(String reason) {
            if (!mpv && (python || typeFour) && active == this && sameScope()) {
                interrupted = true;
                owner.recovery.request();
                owner.trace(reason);
            }
        }

        void traceCancel(String reason) {
            if (mpv && !cancelled && com.fongmi.android.tv.BuildConfig.DEBUG) android.util.Log.d("P12-MPV-QUEUE",
                    "cancel_reason=" + reason + " state=" + player.getPlaybackState() + " playing=" + player.isPlaying()
                            + " bufferMs=" + player.getTotalBufferedDuration() + " pos=" + player.getCurrentPosition());
        }

        private void ownPlaylistProbe(okhttp3.Call call) {
            playlistProbe = call;
            if (!playlistAllowed || !available()) call.cancel();
        }

        void stopPlaylistProbe() {
            playlistAllowed = false;
            okhttp3.Call call = playlistProbe;
            if (call != null) call.cancel();
            VodMpvQueueTransport lease = mpvProbe;
            if (lease != null) com.fongmi.android.tv.utils.Task.execute(lease::close);
        }

        void cancel() {
            synchronized (this) { cancelled = true; }
            var resolve = typeFourProbe;
            if (resolve != null) resolve.cancel();
            stopPlaylistProbe();
            NextEpisodeCache current = task;
            if (current != null) current.cancel();
            transfer.cancel();
            var proxy = localProxyTask;
            if (proxy != null) proxy.close();
            if (resolver != null) resolver.close();
            if (!detached) {
                detached = true;
                player.removeListener(this);
            }
        }

        @Override public void run() {
            Publication completed = null;
            SiteApi.PreparedVodPlayer preparedResult = null;
            PlaylistDraft playlistResult = null;
            boolean resolveRecorded = false;
            try {
                if (!available()) return;
                startedAt = android.os.SystemClock.elapsedRealtime();
                if (reuse == null) {
                    if (!timingPolicy.startedResolve(late)) return;
                    resolveRecorded = true;
                    owner.attempted = true;
                }
                if (jar) {
                    owner.jarRebufferBaseline = PlaybackAnalyticsListener.getSnapshot().rebufferCount();
                    owner.jarLoopback = false;
                    if (reuse == null) preparedResult = SiteApi.preloadJarPlayer(target.site(), target.flag(), target.next(), owner.current == null || owner.current.localConfiguration == null ? null : owner.current.localConfiguration.uri.toString(), () -> cancelled || !available());
                    else preparedResult = reuse;
                    if (preparedResult != null && !cancelled) {
                        owner.jarLoopbackOrigin = SiteApi.preparedExternalLoopbackOrigin(preparedResult);
                        owner.jarLoopback = owner.jarLoopbackOrigin != null;
                    }
                    return;
                }
                if (python || typeFour) {
                    if (reuse == null) {
                        if (localProxyOrigin != null) {
                            localProxyStage = "verify_helper";
                            localProxyTask = LocalProxyPreloadTask.open(localProxyOrigin, OkHttp.player(),
                                    call -> { typeFourProbe = call; if (cancelled) call.cancel(); }, this::available);
                            if (!available()) return;
                        }
                        localProxyStage = "resolve_source";
                        rawResolveStarted = true;
                        if (com.fongmi.android.tv.BuildConfig.DEBUG) android.util.Log.i("E-SP14-RESOLVE", "candidate_start");
                        java.util.function.Consumer<okhttp3.Call> ownMediaProbe = !mpv && playlistAllowed ? this::ownPlaylistProbe : null;
                        owner.jarLoopbackOrigin = null;
                preparedResult = typeFour ? SiteApi.preloadTypeFourPlayer(target.site(), target.flag(), target.next(), call -> {
                            typeFourProbe = call;
                            if (cancelled) call.cancel();
                        }, ownMediaProbe, mpv)
                                : SiteApi.preloadPythonPlayer(target.site(), target.flag(), target.next(), resolver, ownMediaProbe, mpv, localProxyOrigin);
                    } else {
                        preparedResult = reuse;
                    }
                    if (mpv && com.fongmi.android.tv.BuildConfig.DEBUG) android.util.Log.d("P12-MPV-QUEUE", "resolved=" + (preparedResult != null) + " queueAllowed=" + playlistAllowed + " cancelled=" + cancelled);
                    if (preparedResult != null && localProxyTask != null) {
                        var sourcePrepared = preparedResult;
                        localProxyRawCreated = sourcePrepared.created();
                        preparedResult = null;
                        var proxy = localProxyTask;
                        Result source = Result.fromJson(sourcePrepared.raw());
                        var sourceUrl = HttpUrl.parse(source.getUrl().v());
                        com.github.catvod.crawler.SpiderDebug.log("exo-next-episode",
                                "actor=prepare phase=proxy_source_shape parse=%d jx=%d drm=%s multi=%s playUrl=%s message=%s fragment=%s cencMarker=%s subs=%d danmaku=%d",
                                source.getParse(), source.getJx(), source.getDrm() != null, source.getUrl().isMulti(),
                                !source.getPlayUrl().isEmpty(), source.hasMsg(), sourceUrl != null && sourceUrl.fragment() != null,
                                source.getUrl().v().contains("#hg-cenc="), source.getSubs().size(), source.getDanmaku().size());
                        localProxyStage = "register_task";
                        var rewritten = proxy.register(source, sourcePrepared.headers());
                        if (!beginMedia()) return;
                        MediaSourceFactory.acquireCacheSession();
                        try {
                            localProxyStage = "warm_media";
                            if (warmLocalProxyPrefix(proxy, this::available) <= 0 || !available()) return;
                        } finally {
                            MediaSourceFactory.releaseCacheSession();
                            mediaBusy = false;
                        }
                        com.github.catvod.crawler.SpiderDebug.log("exo-next-episode",
                                "actor=prepare phase=proxy_media_warmed bytes=%d", proxy.warmedBytes());
                        localProxyStage = "bind_result";
                        var local = SiteApi.bindLocalProxyPrepared(sourcePrepared, rewritten, proxy, localProxyOrigin);
                        if (local == null) { preparedResult = null; return; }
                        preparedResult = local;
                        localProxyTask = null;
                    }
                    if (preparedResult != null) {
                        var raw = preparedResult;
                        if (reuse == null) resolveMs = Math.max(0, raw.created() - startedAt);
                        if (reuse == null) App.post(() -> publishPrepared(raw, null));
                        if (playlistAllowed && available() && timingPolicy.startedProjection()) {
                            projectionStartedAt = android.os.SystemClock.elapsedRealtime();
                            Result queueResult = localProxyOrigin != null ? SiteApi.prepareLocalProxyQueueResult(raw)
                                    : mpv ? SiteApi.prepareMpvPlaylistResult(raw)
                                    : SiteApi.prepareExoPlaylistResult(raw, this::ownPlaylistProbe, true);
                            if (mpv && queueResult == null) {
                                com.github.catvod.crawler.SpiderDebug.log("exo-next-episode", "actor=prepare phase=mpv_result_not_direct");
                            }
                            if (queueResult != null && playlistAllowed && available()) {
                                VodMpvQueueTransport proxy = null;
                                var adPolicy = mpv ? com.fongmi.android.tv.setting.Setting.adblockPolicy() : null;
                                if (mpv) {
                                    long now = android.os.SystemClock.elapsedRealtime();
                                    PlaybackWindow window = playbackWindow;
                                    if (!NextEpisodeResolution.canStartBy(NextEpisodeResolution.startBy(raw.created()),
                                            now, window.remainingAt(now))) return;
                                    var spec = PlaySpec.from(queueResult, target.content(), androidx.media3.common.MediaMetadata.EMPTY);
                                    spec.setHeaders(new java.util.HashMap<>(spec.getHeaders()));
                                    try {
                                        if (localProxyOrigin != null) {
                                            var localLease = SiteApi.leaseLocalProxyQueue(raw, "mpv-proxy-" + raw.id(),
                                                    () -> owner.localProxyQueuePermitted(raw),
                                                    () -> SiteApi.canReuseExoPlaylistResult(raw) && systemAllows(session));
                                            proxy = VodMpvQueueTransport.openLocalProxyBound(localLease, lease -> {
                                                mpvProbe = lease;
                                                if (!playlistAllowed || cancelled) lease.close();
                                            });
                                        } else proxy = VodMpvQueueTransport.openBound(queueResult.getRealUrl(), spec.checkUa().getHeaders(),
                                                adPolicy.enabled(), selectedHlsBitrate, warmStartMs, lease -> {
                                            mpvProbe = lease;
                                            if (!playlistAllowed || cancelled) lease.close();
                                        });
                                    } catch (java.io.IOException refused) {
                                        com.github.catvod.crawler.SpiderDebug.log("exo-next-episode",
                                                "actor=prepare phase=mpv_transport_refused reason=%s destination=%s",
                                                VodMpvQueueTransport.refusalReason(refused),
                                                VodMpvQueueTransport.refusalDestination(refused));
                                        return;
                                    } finally { mpvProbe = null; }
                                    String manifestMime = proxy.manifestMimeType();
                                    if (manifestMime != null) queueResult.setFormat(manifestMime.contains("mpegurl")
                                            ? MimeTypes.APPLICATION_M3U8 : manifestMime);
                                    if (manifestMime != null && manifestMime.contains("mpegurl")) {
                                        com.github.catvod.crawler.SpiderDebug.log("exo-next-episode",
                                                "actor=prepare phase=hls_media_warm status=%s", proxy.hlsWarmStatus());
                                    }
                                }
                                var draft = new PlaylistDraft(queueResult, raw, session, mpv, proxy);
                                if (localProxyOrigin != null) draft.localProxyOwner = owner;
                                if (draft.hlsAdPolicy != null && !draft.hlsAdPolicy.equals(adPolicy)) {
                                    draft.closeUnused();
                                    return;
                                }
                                playlistResult = draft;
                                if (mpv && com.fongmi.android.tv.BuildConfig.DEBUG) android.util.Log.d("P12-MPV-QUEUE", "lease_ready");
                            }
                        }
                    }
                    return;
                }
                if (reuse != null) { preparedResult = reuse; return; }
                preparedResult = SiteApi.preloadDirectPlayer(target.site(), target.flag(), target.next());
                if (preparedResult != null) return;
                Result result = SiteApi.directPlayerContentForPreload(target.site(), target.flag(), target.next());
                if (!available() || !eligible(result)) return;
                PlaySpec spec = PlaySpec.from(result, "", null).checkUa();
                var classification = PlaybackResourceClassifier.classifyRequest(spec.getUrl(), null, spec.getFormat());
                boolean hls = classification.protocol() == PlaybackAutoContext.Protocol.HLS;
                if (!hls && classification.protocol() != PlaybackAutoContext.Protocol.PROGRESSIVE_HTTP) return;
                if (classification.streamKind() == PlaybackAutoContext.StreamKind.LIVE
                        || classification.streamKind() == PlaybackAutoContext.StreamKind.LOW_LATENCY_LIVE) return;
                if (!beginMedia()) return;
                MediaSourceFactory.acquireCacheSession();
                try {
                    if (!MediaSourceFactory.getCacheWriteDecision().writeAllowed() || !available()) return;
                    Map<String, String> headers = Map.copyOf(spec.getHeaders());
                    var policy = new NextEpisodeRequest(hls ? null : spec.getUrl());
                    var clientBuilder = OkHttp.withoutRedirects(OkHttp.player().newBuilder())
                            .callTimeout(5, TimeUnit.SECONDS).retryOnConnectionFailure(false).eventListener(transfer);
                    clientBuilder.interceptors().remove(OkHttp.authInterceptor());
                    clientBuilder.interceptors().remove(OkHttp.requestInterceptor());
                    clientBuilder.networkInterceptors().remove(OkHttp.responseInterceptor());
                    clientBuilder.addNetworkInterceptor(policy::intercept);
                    var upstream = MediaSourceFactory.createNextEpisodeUpstream(clientBuilder.build(), headers);
                    String identity = NextEpisodeCache.identity(target.content(), spec.getUrl(), spec.getFormat());
                    String writeKey = java.util.UUID.randomUUID().toString();
                    var cache = new NextEpisodeCache(MediaSourceFactory.getCache(), upstream, headers, this::available, writeKey);
                    task = cache;
                    if (cancelled) cache.cancel();
                    var item = new MediaItem.Builder().setUri(spec.getUrl());
                    if (hls) item.setMimeType(MimeTypes.APPLICATION_M3U8);
                    cache.prefetch(item.build(), hls);
                    if (cache.hasWrittenData()) completed = new Publication(identity, writeKey, policy.deadline(), policy.version());
                } finally {
                    MediaSourceFactory.releaseCacheSession();
                    mediaBusy = false;
                }
            } catch (Exception blocked) {
                emitDiagnostic("actor=resolver phase=failed session=" + session.generation()
                        + " engine=" + (mpv ? "mpv" : "exo") + " cancelled=" + cancelled
                        + " errorType=" + blocked.getClass().getSimpleName());
                if (localProxyOrigin != null && !cancelled) com.github.catvod.crawler.SpiderDebug.log("exo-next-episode",
                        "actor=prepare phase=proxy_preparation_declined stage=%s reason=%s",
                        localProxyStage, LocalProxyPreloadTask.refusalReason(blocked));
                if (mpv && !cancelled && com.fongmi.android.tv.BuildConfig.DEBUG)
                    android.util.Log.d("P12-MPV-QUEUE", "queue_preparation_declined " + blocked.getClass().getSimpleName());
            } finally {
                if (preparedResult != null) prepareMs = Math.max(0, android.os.SystemClock.elapsedRealtime()
                        - (reuse == null ? preparedResult.created() : projectionStartedAt < 0
                        ? android.os.SystemClock.elapsedRealtime() : projectionStartedAt));
                Publication result = completed;
                SiteApi.PreparedVodPlayer prepared = preparedResult;
                PlaylistDraft nextPlaylistResult = playlistResult;
                boolean recorded = resolveRecorded;
                App.post(() -> {
                    if (prepared != null && !cancelled && nextPlaylistResult == null
                            && (jar || reuse == null)) {
                        owner.publishOffsetCandidate(prepared, session, jar, resolveMs + prepareMs);
                    }
                    if (prepared != null) recordJobResolutionTiming(timingPolicy,
                            localProxyOrigin, nextPlaylistResult != null, resolveMs, prepareMs, typeFour ? 8_000 : 25_000);
                    if (prepared != null && nextPlaylistResult == null
                            && (playlistAllowed || localProxyOrigin != null) && !cancelled)
                        timingPolicy.projectionUnsupported();
                    if (prepared != null && nextPlaylistResult != null) {
                        if (playlistAllowed) publishPrepared(prepared, nextPlaylistResult);
                        else nextPlaylistResult.closeUnused();
                    } else if ((python || typeFour) && active == this && sameScope() && !interrupted) {
                        owner.trace(cancelled && prepared == null ? "resolver_cancelled"
                                : prepared == null ? "resolver_no_usable_result"
                                : localProxyOrigin != null ? "proxy_media_ready" : "queue_projection_unavailable");
                    }
                    boolean unpublishedByCancel = recorded && cancelled && reuse == null
                            && (prepared == null || (owner.heldRaw != prepared
                            && (owner.offsetCandidate == null || owner.offsetCandidate.prepared() != prepared)));
                    if (unpublishedByCancel && timingPolicy.resolveCancelled(late) && timingPolicy.attempts() == 0) {
                        owner.attempted = false;
                    }
                    if (result != null && active == this && available()
                            && player.getCurrentMediaItem() == owner.current && safeBuffer(player)) {
                        NextEpisodeCache.publishReady(result.identity(), result.key(), result.deadline(), result.version());
                    }
                    cancel();
                    if (registration != null) registration.close();
                    if (active == this) active = null;
                });
            }
        }

        private synchronized boolean beginMedia() {
            if (cancelled) return false;
            mediaBusy = true;
            return true;
        }


    private void publishPrepared(SiteApi.PreparedVodPlayer prepared, PlaylistDraft next) {
            if (!sameScope() || !SiteApi.canReuseExoPlaylistResult(prepared)
                    || !available() || !owner.foregroundAdmitted) {
                if (mpv && com.fongmi.android.tv.BuildConfig.DEBUG) android.util.Log.d("P12-MPV-QUEUE",
                        "publication_declined active=" + (active == this) + " valid=" + available()
                                + " bufferMs=" + player.getTotalBufferedDuration() + " cancelled=" + cancelled
                                + " sameItem=" + (player.getCurrentMediaItem() == owner.current));
                if (next != null) next.closeUnused();
                SiteApi.releaseLocalProxyPrepared(prepared);
                return;
            }
            if (next != null && !next.isMpvAdPolicyCurrent()) {
                next.closeUnused();
                owner.trace("mpv_hls_ad_policy_changed");
                return;
            }
            owner.trace(next == null ? "prepared_result_ready" : "queue_draft_ready");
            if (next != null) {
                if (owner.lastDraft != null) owner.lastDraft.closeUnused();
                owner.lastDraft = next;
            }
            if (owner.heldRaw != prepared) SiteApi.releaseLocalProxyPrepared(owner.heldRaw);
            owner.heldRaw = prepared;
            owner.resolved.publish(new NextEpisodeResolution.Key(target.content(), target.site(), target.line(),
                    target.flag(), target.next()), new Resolved(session, owner.current, prepared, next), prepared.created());
            if (next == null && com.fongmi.android.tv.BuildConfig.DEBUG)
                android.util.Log.i("E-SP14-RESOLVE", "candidate_ready");
        }

        private boolean runtimeRunway(Player player) {
            if (localProxyOrigin != null) {
                var coverage = owner.localProxyCoverage;
                return coverage != null && coverage.isCurrent();
            }
            if (player instanceof androidx.media3.mpvplayer.MpvPlayer nativeMpv)
                return mpvRunwayBlockReason(nativeMpv.vodForegroundSample(), nativeMpv.getPlaybackParameters().speed, true) == null;
            return Float.isFinite(player.getPlaybackParameters().speed) && player.getPlaybackParameters().speed > 0
                    && (NextEpisodeResolution.bufferedToEnd(player.getDuration(), player.getBufferedPosition())
                    || NextEpisodePolicy.hasRunway(NextEpisodePolicy.wallTime(player.getTotalBufferedDuration(), player.getPlaybackParameters().speed), true));
        }

        private boolean sameScope() {
            return active == this && owner.player == player && target.equals(owner.candidate)
                    && player.getCurrentMediaItem() == owner.current && configuration == VodConfig.getCid()
                    && PreloadSetting.isNextEpisodePreload()
                    && session.equals(PlaybackAutoContextStore.process().snapshot().session());
        }

        private boolean available() {
            long now = android.os.SystemClock.elapsedRealtime();
            return !cancelled && owner.foregroundAdmitted && now >= owner.sampledAt && now - owner.sampledAt <= 1_500
                    && (registeredProxyRoute == null || registeredProxyRoute.isCurrent())
                    && (localProxyOrigin == null || owner.localProxyCoverage != null
                    && owner.localProxyCoverage.isCurrent()
                    && (localProxyRawCreated < 0 || NextEpisodeResolution.isFresh(localProxyRawCreated, now)))
                    && configuration == VodConfig.getCid() && PreloadSetting.isNextEpisodePreload() && systemAllows(session)
                    && session.equals(PlaybackAutoContextStore.process().snapshot().session());
        }
    }

    static okhttp3.Response checkResponse(okhttp3.Interceptor.Chain chain) throws IOException {
        var request = chain.request();
        if (request.url().queryParameter("auth") != null) throw new IOException("stateful auth query");
        var response = chain.proceed(request);
        String range = request.header("Range");
        if (!response.isSuccessful() || !response.cacheControl().isPublic() || response.cacheControl().noStore()
                || response.cacheControl().isPrivate() || response.header("Vary") != null
                || response.header("Set-Cookie") != null || response.header("Content-Encoding") != null
                || response.header("Icy-MetaInt") != null
                || !validRange(range, response)) {
            response.close();
            throw new IOException("response not eligible for next episode cache");
        }
        return response;
    }

    static boolean validRange(String range, okhttp3.Response response) {
        if (range == null) return response.code() == 200 && response.header("Content-Range") == null;
        if (response.code() != 206 || !range.startsWith("bytes=")
                || response.headers("Content-Range").size() != 1) return false;
        String value = response.header("Content-Range", "");
        var requested = range.substring(6).split("-", -1);
        var actual = value.startsWith("bytes ") ? value.substring(6).split("[-/]", -1) : new String[0];
        if (requested.length != 2 || actual.length != 3) return false;
        try {
            long first = Long.parseLong(actual[0]);
            long last = Long.parseLong(actual[1]);
            long size = Long.parseLong(actual[2]);
            if (first < 0 || last < first || last >= size || first != Long.parseLong(requested[0])) return false;
            long expectedEnd = requested[1].isEmpty() ? size - 1 : Math.min(size - 1, Long.parseLong(requested[1]));
            return last == expectedEnd && response.body().contentLength() == last - first + 1;
        } catch (NumberFormatException invalid) {
            return false;
        }
    }

    public static final String STARTUP_CACHE_EXTRA = "com.fongmi.android.tv.extra.NEXT_EPISODE_CACHE";

    static boolean canReadStartupCache(MediaItem item) {
        if (item.localConfiguration == null || item.requestMetadata.extras == null
                || !item.requestMetadata.extras.getBoolean(STARTUP_CACHE_EXTRA)) return false;
        String identity = NextEpisodeCache.identity(item.mediaId, item.localConfiguration.uri.toString(),
                item.localConfiguration.mimeType);
        return NextEpisodeCache.readyKey(identity, android.os.SystemClock.elapsedRealtime()) != null;
    }

    public static void discardReady() {
        NextEpisodeCache.discardReady();
        if (active != null) active.cancel();
    }

    public static MediaItem enableStartupCache(MediaItem item, long position) {
        if (!PreloadSetting.isNextEpisodePreload() || position != C.TIME_UNSET && position != 0
                || item.localConfiguration == null || item.localConfiguration.drmConfiguration != null) return item;
        var original = item.requestMetadata;
        var extras = original.extras == null ? new android.os.Bundle() : new android.os.Bundle(original.extras);
        extras.putBoolean(STARTUP_CACHE_EXTRA, true);
        return item.buildUpon().setRequestMetadata(original.buildUpon().setExtras(extras).build()).build();
    }

    public static boolean eligible(Result result) {
        if (result == null || result.hasMsg() || result.getDrm() != null || result.needParse()
                || result.shouldUseParse() || result.getUrl().isMulti()) return false;
        String uri = result.getRealUrl();
        HttpUrl url = HttpUrl.parse(uri);
        return url != null && url.username().isEmpty() && url.password().isEmpty()
                && url.queryParameter("auth") == null && !UrlLocal.isLocal(url.host()) && !MediaSourceFactory.isConcatenatingUrl(uri);
    }

    private static final class UrlLocal {
        static boolean isLocal(String host) {
            return host.equals("localhost") || host.endsWith(".localhost") || host.equals("::1")
                    || host.startsWith("127.") || host.equals("0.0.0.0") || host.startsWith("::ffff:");
        }
    }
}
