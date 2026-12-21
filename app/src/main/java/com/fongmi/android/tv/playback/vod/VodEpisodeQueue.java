package com.fongmi.android.tv.playback.vod;

import android.net.Uri;

import androidx.media3.common.MediaItem;
import androidx.media3.common.MediaMetadata;
import androidx.media3.common.Player;
import androidx.media3.common.Tracks;
import androidx.media3.mpvplayer.MpvPlayer;
import androidx.media3.mpvplayer.VodMpvQueueTransport;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.api.SiteApi;
import com.fongmi.android.tv.bean.Result;
import com.fongmi.android.tv.player.PlaybackAutoContext;
import com.fongmi.android.tv.player.PlayerManager;
import com.fongmi.android.tv.player.engine.PlaySpec;
import com.fongmi.android.tv.player.engine.PlayerEngine.VodAdvanceResult;
import com.fongmi.android.tv.player.exo.NextEpisodePreload;
import com.fongmi.android.tv.setting.PlayerSetting;
import com.fongmi.android.tv.ui.player.ShortDramaQueueCoordinator;
import com.fongmi.android.tv.utils.Task;

import java.io.IOException;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.Future;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Predicate;

/** Owns the single native successor of the current VOD page. Main-thread only. */
public final class VodEpisodeQueue implements Player.Listener {
    public record Cutover(NextEpisodePreload.Target target, NextEpisodePreload.PlaylistDraft draft,
                          long predecessorPosition, long predecessorDuration, SourceHandoff handoff,
                          long startPositionMs) {
        public Cutover(NextEpisodePreload.Target target, NextEpisodePreload.PlaylistDraft draft,
                       long predecessorPosition, long predecessorDuration, SourceHandoff handoff) {
            this(target, draft, predecessorPosition, predecessorDuration, handoff, 0L);
        }
        private Cutover committed() {
            return new Cutover(target, draft, predecessorPosition, predecessorDuration,
                    new SourceHandoff(draft.prepared(), draft.mpv()), startPositionMs);
        }
    }

    public static final class SourceHandoff {
        private final SiteApi.PreparedVodPlayer prepared;
        private final boolean mpv;

        private SourceHandoff(SiteApi.PreparedVodPlayer prepared, boolean mpv) {
            this.prepared = prepared;
            this.mpv = mpv;
        }

        public SiteApi.PreparedVodPlayer prepared() { return prepared; }
        public boolean mpv() { return mpv; }
    }

    private record Pending(PlayerManager owner, Player player, MediaItem previous, NextEpisodePreload.Target target,
                           NextEpisodePreload.PlaylistDraft draft, String mediaId, PlaySpec spec,
                           long startPositionMs, Runnable releaseTraffic) {}

    private final ShortDramaQueueCoordinator state = new ShortDramaQueueCoordinator();
    private final Predicate<NextEpisodePreload.Target> stillSelected;
    private final Predicate<NextEpisodePreload.Target> explicitSelected;
    private final Consumer<Cutover> beforeCommit;
    private final Consumer<Cutover> onCommit;
    private final BiConsumer<Cutover, Boolean> onFallback;
    private Pending pending;
    private ShortDramaQueueCoordinator.ExplicitClaim explicitClaim;
    private boolean explicitStarting;
    private ExplicitProjection explicitProjection;
    private Result applying;
    private NextEpisodePreload.Target refused;
    private long predecessorPosition;
    private long predecessorDuration;
    private NextEpisodePreload.Target tracedTarget;
    private String queuePhase;
    private long queueTracedAt = -1;

    public VodEpisodeQueue(Predicate<NextEpisodePreload.Target> stillSelected, Consumer<Cutover> beforeCommit,
                           Consumer<Cutover> onCommit, BiConsumer<Cutover, Boolean> onFallback) {
        this(stillSelected, stillSelected, beforeCommit, onCommit, onFallback);
    }

    public VodEpisodeQueue(Predicate<NextEpisodePreload.Target> stillSelected,
                           Predicate<NextEpisodePreload.Target> explicitSelected,
                           Consumer<Cutover> beforeCommit,
                           Consumer<Cutover> onCommit, BiConsumer<Cutover, Boolean> onFallback) {
        this.stillSelected = stillSelected;
        this.explicitSelected = explicitSelected != null ? explicitSelected : stillSelected;
        this.beforeCommit = beforeCommit;
        this.onCommit = onCommit;
        this.onFallback = onFallback;
    }

    public void offer(PlayerManager owner, NextEpisodePreload.Target target, NextEpisodePreload.PlaylistDraft draft,
                      MediaMetadata metadata) {
        if (explicitProjection != null) return;
        if (explicitClaim != null) {
            if (!explicitStarting && pending != null && !pending.draft().isQueuedScopeCurrent()) failQueuedItem(false);
            return;
        }
        if (isRefused(target)) { trace(target, "fallback_previously_refused"); return; }
        if (pending != null) {
            boolean nativeHandoff = pending.player() instanceof androidx.media3.mpvplayer.MpvPlayer mpv
                    && mpv.isProtectedVodTransitioning(pending.mediaId());
            boolean sameTarget = owner == pending.owner() && owner.getPlayer() == pending.player()
                    && pending.target().equals(target);
            if (sameTarget && !pending.draft().isMpvAdPolicyCurrent()) {
                trace(pending.target(), "mpv_hls_ad_policy_changed");
                if (nativeHandoff) failQueuedItem(true);
                else cancel();
                return;
            }
            boolean same = sameTarget && pending.draft().isQueuedScopeCurrent();
            if (!same || !nativeHandoff && pending.player().getCurrentMediaItem() != pending.previous()) {
                trace(pending.target(), "detached_scope_changed");
                if (sameTarget && nativeHandoff) failQueuedItem(true);
                else cancel();
            } else if (!nativeHandoff && pending.player() instanceof androidx.media3.mpvplayer.MpvPlayer mpv) {
                var block = pending.draft().mpvForegroundQueueBlock(mpv);
                if (block == null) {
                    samplePredecessor(pending.player());
                } else if (block.retainQueuedSuccessor()) {
                    trace(pending.target(), "waiting_foreground_tail");
                    samplePredecessor(pending.player());
                } else {
                    mpv.logVodForegroundBlock(pending.mediaId(), "foreground_blocked", block.reason(), block.sample());
                    detachWaitingForeground(pending);
                }
            } else if (!nativeHandoff && !pending.draft().foregroundAllowsQueue(pending.player())) {
                detachWaitingForeground(pending);
            } else samplePredecessor(pending.player());
            return;
        }
        if (owner == null || target == null || !stillSelected.test(target)) return;
        if (draft == null || !draft.isCurrent() || !matchesDraft(target, draft)) {
            trace(target, "waiting_valid_draft");
            return;
        }
        Player nativePlayer = owner.getPlayer();
        if (nativePlayer == null || nativePlayer.getCurrentMediaItem() == null || target.current().equals(target.next())) return;
        if (draft.mpv() && nativePlayer instanceof androidx.media3.mpvplayer.MpvPlayer mpv
                && !mpv.canYieldVodQueueEndEvents()) {
            trace(target, "waiting_mpv_ad_boundary");
            return;
        }
        MediaItem previous = nativePlayer.getCurrentMediaItem();
        Result result = draft.result();
        String path = Uri.parse(result.getRealUrl()).getPath();
        if (path == null) return;
        boolean hls = androidx.media3.common.MimeTypes.APPLICATION_M3U8.equals(result.getFormat())
                || draft.mpv() && path.toLowerCase(Locale.ROOT).endsWith(".m3u8");
        var kind = hls ? ShortDramaQueueCoordinator.MediaKind.HLS : ShortDramaQueueCoordinator.MediaKind.PROGRESSIVE_HTTP;
        var current = new ShortDramaQueueCoordinator.Episode(target.current(), "", 0);
        var next = new ShortDramaQueueCoordinator.Episode(target.next(), "", 1);
        var generation = state.begin(new ShortDramaQueueCoordinator.Session(target.content(), target.site(), target.line(),
                target.flag(), List.of(current, next), 0, false)).generation();
        String queueUri = okhttp3.HttpUrl.get(result.getRealUrl()).uri().toASCIIString();
        var slot = state.acceptResolved(generation, next,
                new ShortDramaQueueCoordinator.ResolvedItem(queueUri, result.getHeader(), result.getFormat(), kind));
        if (slot == null) { trace(target, "candidate_not_eligible"); return; }
        Runnable releaseTraffic = draft.takeTrafficLease(nativePlayer);
        if (releaseTraffic == null) {
            trace(target, "waiting_foreground_or_traffic");
            state.invalidate();
            return;
        }
        var transport = draft.mpv() ? draft.takeTransport() : null;
        var mpvListener = draft.mpv() ? new androidx.media3.mpvplayer.MpvPlayer.VodQueueListener() {
            @Override public boolean canTransition(String mediaId) {
                return pending != null && pending.mediaId().equals(mediaId) && pending.draft().isQueuedScopeCurrent();
            }
            @Override public void onTransition(String mediaId, long position, long duration) {
                if (pending == null || !pending.mediaId().equals(mediaId)) return;
                predecessorPosition = position;
                predecessorDuration = duration;
                var item = nativePlayer.getCurrentMediaItem();
                if (item != null && mediaId.equals(item.mediaId)) advance(item, Player.MEDIA_ITEM_TRANSITION_REASON_AUTO, true);
            }
            @Override public void onPredecessorFailed(String mediaId) {
                if (pending != null && pending.mediaId().equals(mediaId)) {
                    refused = pending.target();
                    cancel();
                }
            }
            @Override public void onRefused(String mediaId, boolean predecessorEnded) {
                if (pending == null || !pending.mediaId().equals(mediaId)) return;
                failQueuedItem(predecessorEnded);
            }
        } : null;
        var localLease = draft.usesExoLocalProxyQueue() ? draft.leaseLocalProxyQueue(slot.mediaId()) : null;
        PlaySpec spec = draft.usesExoLocalProxyQueue()
                ? owner.appendLocalProxyPreparedVod(result, slot.mediaId(), metadata, localLease)
                : owner.appendPreparedVod(result, slot.mediaId(), metadata, transport, mpvListener);
        if (spec == null) {
            trace(target, "engine_declined_queue");
            if (localLease != null) localLease.close();
            if (transport != null) com.fongmi.android.tv.utils.Task.execute(transport::close);
            releaseTraffic.run();
            state.invalidate();
            return;
        }
        if (draft.usesLocalProxyQueue()) draft.markLocalQueueAttached();
        pending = new Pending(owner, nativePlayer, previous, target, draft, slot.mediaId(), spec, 0L, releaseTraffic);
        samplePredecessor(nativePlayer);
        nativePlayer.addListener(this);
        trace(target, "queued");
    }

    public boolean hasExplicitRequest() {
        return explicitClaim != null || explicitProjection != null;
    }

    public boolean projectExplicitMpv(PlayerManager owner, NextEpisodePreload.Target target,
            SiteApi.PreparedVodPlayer raw, MediaMetadata metadata, Runnable fallback) {
        return projectExplicitMpv(owner, target, raw, metadata, 0L, fallback);
    }

    public boolean projectExplicitMpv(PlayerManager owner, NextEpisodePreload.Target target,
            SiteApi.PreparedVodPlayer raw, MediaMetadata metadata, long startPositionMs, Runnable fallback) {
        if (pending != null || hasExplicitRequest() || owner == null || target == null || raw == null
                || !explicitSelected.test(target) || !(owner.getPlayer() instanceof MpvPlayer mpv)
                || mpv.getCurrentMediaItem() == null) return false;
        explicitProjection = new ExplicitProjection(owner, mpv, target, raw, metadata, startPositionMs, fallback);
        explicitProjection.submit();
        trace(target, "explicit_next_projecting");
        return true;
    }

    static String explicitProjectionFailure(Throwable failure) {
        if (failure instanceof IOException io) {
            return "reason=" + VodMpvQueueTransport.refusalReason(io)
                    + " destination=" + VodMpvQueueTransport.refusalDestination(io);
        }
        return "reason=runtime destination=unknown";
    }

    private final class ExplicitProjection {
        private final PlayerManager owner;
        private final MpvPlayer player;
        private final MediaItem previous;
        private final PlaybackAutoContext.SessionToken session;
        private final NextEpisodePreload.Target target;
        private final SiteApi.PreparedVodPlayer raw;
        private final MediaMetadata metadata;
        private final long startPositionMs;
        private final Runnable fallback;
        private final long selectedHlsBitrate;
        private final Runnable timeout = this::timedOut;
        private Future<?> worker;
        private VodMpvQueueTransport lease;
        private boolean cancelled;
        private final long startedAt = android.os.SystemClock.elapsedRealtime();
        private volatile long workerStartedAt = -1;
        private volatile boolean transportBound;

        private ExplicitProjection(PlayerManager owner, MpvPlayer player, NextEpisodePreload.Target target,
                SiteApi.PreparedVodPlayer raw, MediaMetadata metadata, long startPositionMs, Runnable fallback) {
            this.owner = owner;
            this.player = player;
            this.previous = player.getCurrentMediaItem();
            this.session = owner.getPlaybackAutoContext().session();
            this.target = target;
            this.raw = raw;
            this.metadata = metadata;
            this.startPositionMs = Math.max(0L, startPositionMs);
            this.fallback = fallback;
            this.selectedHlsBitrate = player.selectedHlsBitrateForPreload();
        }

        void submit() {
            worker = Task.submit(this::run);
            long remaining = NextEpisodeResolution.startBy(raw.created()) - android.os.SystemClock.elapsedRealtime();
            App.post(timeout, Math.max(0, Math.min(remaining, 5_000)));
        }

        private void timedOut() {
            if (explicitProjection != this) return;
            explicitProjection = null;
            logProjection("explicit_projection_deadline",
                    android.os.SystemClock.elapsedRealtime() >= NextEpisodeResolution.startBy(raw.created())
                            ? "reason=raw_freshness_deadline" : "reason=projection_deadline");
            cancel();
            if (stillCurrent()) {
                trace(target, "explicit_next_projection_timeout");
                fallback.run();
            }
        }

        private boolean stillCurrent() {
            return owner.getPlayer() == player && player.getCurrentMediaItem() == previous
                    && session.equals(owner.getPlaybackAutoContext().session()) && explicitSelected.test(target);
        }

        private void run() {
            workerStartedAt = android.os.SystemClock.elapsedRealtime();
            NextEpisodePreload.PlaylistDraft draft = null;
            try { draft = NextEpisodePreload.projectExplicitMpv(raw, session, selectedHlsBitrate, startPositionMs, this::own); }
            catch (IOException | RuntimeException failure) {
                logProjection("explicit_projection_refused", explicitProjectionFailure(failure));
            }
            var completion = draft;
            App.post(() -> finish(completion));
        }

        private synchronized void own(VodMpvQueueTransport transport) {
            transportBound = true;
            if (cancelled) transport.close();
            else lease = transport;
        }

        private void logProjection(String phase, String detail) {
            long now = android.os.SystemClock.elapsedRealtime();
            long workerStart = workerStartedAt;
            boolean wasCancelled;
            synchronized (this) { wasCancelled = cancelled; }
            com.github.catvod.crawler.SpiderDebug.log("exo-next-episode",
                    "actor=queue phase=%s %s elapsedMs=%d rawAgeMs=%d workerDelayMs=%d transportBound=%s cancelled=%s",
                    phase, detail, now - startedAt, now - raw.created(),
                    workerStart < 0 ? -1 : workerStart - startedAt, transportBound, wasCancelled);
        }

        void cancel() {
            App.removeCallbacks(timeout);
            VodMpvQueueTransport transport;
            synchronized (this) {
                cancelled = true;
                transport = lease;
                lease = null;
            }
            worker.cancel(true);
            if (transport != null) Task.execute(transport::close);
        }

        private void finish(NextEpisodePreload.PlaylistDraft draft) {
            try {
                if (explicitProjection != this) return;
                explicitProjection = null;
                App.removeCallbacks(timeout);
                synchronized (this) { lease = null; }
                if (!stillCurrent()) return;
                if (draft == null || !advanceExplicit(owner, target, draft, metadata, startPositionMs)) {
                    logProjection("explicit_projection_fallback", draft == null
                            ? "reason=no_draft" : "reason=advance_rejected");
                    trace(target, "explicit_next_projection_fallback");
                    fallback.run();
                }
            } finally {
                if (draft != null) draft.closeUnused();
            }
        }
    }

    public boolean advanceExplicit(PlayerManager owner, NextEpisodePreload.Target target,
            NextEpisodePreload.PlaylistDraft draft, MediaMetadata metadata) {
        return advanceExplicit(owner, target, draft, metadata, 0L);
    }

    public boolean advanceExplicit(PlayerManager owner, NextEpisodePreload.Target target,
            NextEpisodePreload.PlaylistDraft draft, MediaMetadata metadata, long startPositionMs) {
        if (explicitClaim != null) return pending != null && pending.owner() == owner && pending.target().equals(target);
        if (owner == null || target == null || !explicitSelected.test(target)) return false;
        Player nativePlayer = owner.getPlayer();
        if (nativePlayer == null || nativePlayer.getCurrentMediaItem() == null) return false;
        Pending entry = pending;
        VodMpvQueueTransport transport = null;
        if (entry != null) {
            if (entry.owner() != owner || entry.player() != nativePlayer || !entry.target().equals(target)
                    || entry.previous() != nativePlayer.getCurrentMediaItem() || !entry.draft().isCurrent()) return false;
        } else {
            if (draft == null || !draft.isCurrent() || !matchesDraft(target, draft)
                    || target.current().equals(target.next())) return false;
            Result result = draft.result();
            boolean hls = androidx.media3.common.MimeTypes.APPLICATION_M3U8.equals(result.getFormat());
            var current = new ShortDramaQueueCoordinator.Episode(target.current(), "", 0);
            var next = new ShortDramaQueueCoordinator.Episode(target.next(), "", 1);
            long generation = state.begin(new ShortDramaQueueCoordinator.Session(target.content(), target.site(),
                    target.line(), target.flag(), List.of(current, next), 0, false)).generation();
            var kind = hls ? ShortDramaQueueCoordinator.MediaKind.HLS : ShortDramaQueueCoordinator.MediaKind.PROGRESSIVE_HTTP;
            var slot = state.acceptResolved(generation, next, new ShortDramaQueueCoordinator.ResolvedItem(
                    result.getRealUrl(), result.getHeader(), result.getFormat(), kind));
            var localLease = slot != null && draft.usesExoLocalProxyQueue() ? draft.leaseLocalProxyQueue(slot.mediaId()) : null;
            PlaySpec spec = slot == null ? null : draft.usesExoLocalProxyQueue()
                    ? owner.appendLocalProxyPreparedVod(result, slot.mediaId(), metadata, localLease)
                    : owner.createPreparedVodSpec(result, metadata);
            if (spec == null) { if (localLease != null) localLease.close(); state.invalidate(); return false; }
            if (draft.usesLocalProxyQueue()) draft.markLocalQueueAttached();
            transport = draft.mpv() ? draft.takeTransport() : null;
            entry = new Pending(owner, nativePlayer, nativePlayer.getCurrentMediaItem(), target, draft,
                    slot.mediaId(), spec, Math.max(0L, startPositionMs), () -> {});
            pending = entry;
            nativePlayer.addListener(this);
        }
        samplePredecessor(nativePlayer);
        explicitClaim = state.claimExplicitNext(state.snapshot().generation(), entry.mediaId());
        if (explicitClaim == null) {
            if (transport != null) com.fongmi.android.tv.utils.Task.execute(transport::close);
            cancel();
            return false;
        }
        VodAdvanceResult outcome;
        explicitStarting = true;
        try {
            outcome = startPositionMs > 0 ? owner.advancePreparedVod(entry.spec(), entry.mediaId(), transport, startPositionMs) : owner.advancePreparedVod(entry.spec(), entry.mediaId(), transport);
        } catch (RuntimeException failure) {
            trace(target, "explicit_next_start_failed");
            if (transport != null) Task.execute(transport::close);
            if (pending != entry || explicitClaim == null) return true;
            if (nativePlayer.getCurrentMediaItem() != entry.previous()) {
                failQueuedItem(true);
                return true;
            }
            cancel();
            return false;
        } finally { explicitStarting = false; }
        if (outcome == VodAdvanceResult.REJECTED) {
            if (transport != null) com.fongmi.android.tv.utils.Task.execute(transport::close);
            cancel();
            return false;
        }
        if (outcome == VodAdvanceResult.STARTED) {
            entry.draft().markActive();
            finishExplicit(entry, false);
        } else {
            maybeFinishExplicitTransition();
        }
        trace(target, "explicit_next_accepted");
        return true;
    }

    private static boolean matchesDraft(NextEpisodePreload.Target target, NextEpisodePreload.PlaylistDraft draft) {
        var raw = draft.prepared();
        return raw.key().equals(target.site()) && raw.flag().equals(target.flag()) && raw.id().equals(target.next());
    }

    private void maybeFinishExplicitTransition() {
        Pending entry = pending;
        if (entry == null || explicitClaim == null || explicitStarting || entry.draft().mpv()) return;
        Player player = entry.player();
        MediaItem item = player.getCurrentMediaItem();
        if (item == null || !entry.mediaId().equals(item.mediaId) || player.getPlaybackState() != Player.STATE_READY) return;
        if (player.isCurrentMediaItemLive() || !hasSupportedSuccessorVideo(player.getCurrentTracks())) {
            failQueuedItem(true);
            return;
        }
        finishExplicit(entry, true);
    }

    @Override
    public void onPlaybackStateChanged(int state) {
        if (state == Player.STATE_READY) maybeFinishExplicitTransition();
    }

    @Override
    public void onTracksChanged(Tracks tracks) {
        maybeFinishExplicitTransition();
    }

    private void finishExplicit(Pending entry, boolean commitEngine) {
        if (entry != pending || explicitClaim == null) return;
        if (entry.owner().getPlayer() != entry.player() || !explicitSelected.test(entry.target())
                || !entry.draft().isQueuedScopeCurrent()) {
            failQueuedItem(true);
            return;
        }
        var transition = state.commitExplicitNext(explicitClaim);
        explicitClaim = null;
        if (transition == null) { failQueuedItem(true); return; }
        take();
        state.invalidate();
        if (commitEngine && !entry.owner().commitPreparedVod(entry.spec(), entry.mediaId())) {
            cancelEntry(entry);
            refused = entry.target();
            onFallback.accept(cutover(entry), true);
            return;
        }
        entry.draft().markActive();
        Cutover cutover = cutover(entry);
        beforeCommit.accept(cutover);
        applying = entry.draft().result();
        try { onCommit.accept(cutover.committed()); }
        finally { applying = null; }
    }

    private void detachWaitingForeground(Pending entry) {
        trace(entry.target(), "detached_waiting_foreground");
        var yielded = entry.draft();
        cancel();
        yielded.markForegroundYielded();
    }

    private void trace(NextEpisodePreload.Target target, String phase) {
        long now = android.os.SystemClock.elapsedRealtime();
        if (java.util.Objects.equals(tracedTarget, target) && phase.equals(queuePhase)
                && now >= queueTracedAt && now - queueTracedAt < 5_000) return;
        tracedTarget = target;
        queuePhase = phase;
        queueTracedAt = now;
        String message = "actor=queue phase=" + phase + " session="
                + com.fongmi.android.tv.player.PlaybackAutoContextStore.process().snapshot().session().generation()
                + " pending=" + (pending != null) + " explicit=" + hasExplicitRequest();
        com.github.catvod.crawler.SpiderDebug.log("exo-next-episode", "%s", message);
        if (com.fongmi.android.tv.BuildConfig.DEBUG) android.util.Log.i("E-SP8-QUEUE", message);
    }

    private void samplePredecessor(Player player) {
        predecessorPosition = PlayerManager.getProgressPosition(player);
        predecessorDuration = player.getDuration();
    }

    public boolean isRefused(NextEpisodePreload.Target target) {
        if (target == null || refused == null) return false;
        if (refused.equals(target)) return true;
        refused = null;
        return false;
    }

    public boolean isApplying(Result result) { return result != null && result == applying; }

    public void cancel() {
        ExplicitProjection projection = explicitProjection;
        explicitProjection = null;
        if (projection != null) projection.cancel();
        explicitClaim = null;
        Pending entry = take();
        state.invalidate();
        if (entry != null) {
            cancelEntry(entry);
        }
    }

    public boolean failQueuedItem() {
        return failQueuedItem(false);
    }

    private boolean failQueuedItem(boolean predecessorEnded) {
        boolean explicit = explicitClaim != null;
        explicitClaim = null;
        Pending entry = take();
        state.invalidate();
        if (entry == null) return false;
        if (entry.owner().getPlayer() != entry.player()) { cancelEntry(entry); return true; }
        MediaItem active = entry.player().getCurrentMediaItem();
        boolean moved = active != null && entry.mediaId().equals(active.mediaId);
        boolean ended = entry.player().getPlaybackState() == Player.STATE_ENDED;
        boolean atEnd = predecessorDuration > 0 && entry.player().getCurrentPosition() >= predecessorDuration - 250;
        cancelEntry(entry);
        refused = entry.target();
        if (explicit || !entry.draft().mpv() || predecessorEnded || moved || ended || atEnd || !entry.player().isPlaying()) {
            onFallback.accept(cutover(entry), explicit || predecessorEnded || moved || ended || atEnd);
        }
        return true;
    }

    private void cancelEntry(Pending entry) {
        entry.owner().cancelPreparedVod(entry.player());
        if (entry.draft().usesLocalProxyQueue()) entry.draft().detachLocalQueue();
    }

    private Pending take() {
        Pending entry = pending;
        pending = null;
        if (entry != null) {
            entry.player().removeListener(this);
            entry.releaseTraffic().run();
        }
        return entry;
    }

    @Override
    public void onPositionDiscontinuity(Player.PositionInfo oldPosition, Player.PositionInfo newPosition, int reason) {
        Pending entry = pending;
        if (entry == null || !Objects.equals(oldPosition.mediaItem, entry.previous())) return;
        if (newPosition.mediaItem != null && entry.mediaId().equals(newPosition.mediaItem.mediaId)) {
            predecessorPosition = predecessorDuration >= 0
                    ? Math.max(0, Math.min(oldPosition.positionMs, predecessorDuration)) : Math.max(0, oldPosition.positionMs);
        } else if (reason == Player.DISCONTINUITY_REASON_SEEK
                || !entry.draft().mpv() && reason == Player.DISCONTINUITY_REASON_SEEK_ADJUSTMENT) {
            trace(entry.target(), "detached_by_seek");
            cancel();
        }
    }

    @Override
    public void onMediaItemTransition(MediaItem item, int reason) {
        if (pending == null || pending.draft().mpv()) return;
        advance(item, reason, false);
    }

    private void advance(MediaItem item, int reason, boolean mpv) {
        Pending entry = pending;
        if (entry == null || item == null || !entry.mediaId().equals(item.mediaId)) return;
        if (explicitClaim != null) {
            maybeFinishExplicitTransition();
            return;
        }
        take();
        var transition = state.onMediaItemTransition(state.snapshot().generation(), item.mediaId,
                reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO ? ShortDramaQueueCoordinator.TransitionReason.AUTO
                        : ShortDramaQueueCoordinator.TransitionReason.MANUAL);
        state.invalidate();
        if (entry.owner().getPlayer() != entry.player()) { cancelEntry(entry); return; }
        Cutover cutover = cutover(entry);
        if (transition == null || !entry.draft().isQueuedScopeCurrent() || !PlayerSetting.isAutoPlay() || !stillSelected.test(entry.target())
                || !mpv && (entry.player().isCurrentMediaItemLive()
                        || !hasSupportedSuccessorVideo(entry.player().getCurrentTracks()))) {
            cancelEntry(entry);
            refused = entry.target();
            onFallback.accept(cutover, true);
            return;
        }
        if (!entry.owner().commitPreparedVod(entry.spec(), entry.mediaId())) {
            cancelEntry(entry);
            refused = entry.target();
            trace(entry.target(), "fallback_commit_rejected");
            onFallback.accept(cutover, true);
            return;
        }
        entry.draft().markActive();
        beforeCommit.accept(cutover);
        applying = entry.draft().result();
        try {
            onCommit.accept(cutover.committed());
            com.github.catvod.crawler.SpiderDebug.log("exo-next-episode", "actor=queue phase=native_transition engine=%s",
                    entry.draft().mpv() ? "mpv" : "exo");
            if (com.fongmi.android.tv.BuildConfig.DEBUG) android.util.Log.i("E-SP8-QUEUE",
                    "actor=queue phase=native_transition engine=" + (entry.draft().mpv() ? "mpv" : "exo"));
        } finally { applying = null; }
    }

    private static boolean hasSupportedSuccessorVideo(androidx.media3.common.Tracks tracks) {
        boolean video = false;
        for (var group : tracks.getGroups()) {
            if (group.getType() != androidx.media3.common.C.TRACK_TYPE_VIDEO) continue;
            for (int i = 0; i < group.length; i++) {
                if (!group.isTrackSelected(i)) continue;
                var format = group.getTrackFormat(i);
                String codec = format.codecs == null ? "" : format.codecs.toLowerCase(Locale.ROOT);
                if (!java.util.Set.of("video/avc", "video/hevc", "video/av01", "video/x-vnd.on2.vp9")
                        .contains(java.util.Objects.toString(format.sampleMimeType, ""))
                        || codec.contains("dvhe") || codec.contains("dvh1") || codec.contains("dva1") || codec.contains("dvav")) return false;
                video = true;
            }
        }
        return video;
    }

    private Cutover cutover(Pending entry) {
        return new Cutover(entry.target(), entry.draft(), predecessorPosition, predecessorDuration, null, entry.startPositionMs());
    }
}
