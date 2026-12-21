package com.fongmi.android.tv.playback.vod;

/** Session-local timing and admission; no position change is counted as actual playing time. */
public final class NextEpisodePolicy {
    private static final int MAX_INTERRUPTED_RECOVERIES = 2;
    private static final long PENDING_COOLDOWN_WINDOW_MS = 2_500;
    public enum Action { WAIT, CANCEL, RESOLVE, REFRESH, PROJECT }
    public record Decision(Action action, String reason) {}
    public record Sample(long now, long duration, long position, float speed, long bufferedMediaMs,
                         boolean fullTail, boolean playing, boolean ready, boolean firstFrame,
                         boolean seekPending, boolean allowed) {}
    private long previous = -1;
    private boolean previousPlaying;
    private long played;
    private long healthySince = -1;
    private long cooldownUntil;
    private boolean runwayEntered;
    private int attempts;
    private int interruptedRecoveries;
    private boolean lateUsed;
    private long leadMs = 27_000;
    private long observedResolveMs = -1;
    private int projections;
    private boolean alwaysPreload;

    public NextEpisodePolicy() {
        this(false);
    }

    public NextEpisodePolicy(boolean alwaysPreload) {
        this.alwaysPreload = alwaysPreload;
    }

    public synchronized void setAlwaysPreload(boolean alwaysPreload) {
        this.alwaysPreload = alwaysPreload;
    }

    public synchronized boolean isAlwaysPreload() {
        return alwaysPreload;
    }

    public synchronized Decision evaluate(Sample sample, boolean active, long startBy,
                                          boolean projected, boolean mpv) {
        long interval = previous < 0 ? 0 : sample.now() - previous;
        boolean gap = previous >= 0 && (interval < 0 || interval > 1_500);
        boolean actual = sample.playing() && !sample.seekPending();
        if (actual && previousPlaying && interval > 0 && !gap) played += interval;
        previous = sample.now();
        previousPlaying = actual;
        String denial = !sample.ready() ? "player_not_ready" : !sample.playing() ? "not_playing"
                : sample.seekPending() ? "seek_pending" : !sample.firstFrame() ? "first_frame_pending"
                : sample.duration() <= 0 ? "duration_unavailable"
                : !Float.isFinite(sample.speed()) || sample.speed() <= 0 ? "speed_invalid"
                : sample.position() < 0 || sample.position() >= sample.duration() ? "position_unavailable"
                : gap ? "sample_gap" : !sample.allowed() ? "policy_denied" : null;
        double runway = wallTime(sample.bufferedMediaMs(), sample.speed());
        if (denial == null && !sample.fullTail() && !hasRunway(runway, runwayEntered)) denial = "runway_low";
        if (denial != null) {
            healthySince = -1;
            runwayEntered = false;
            if (active) cooldownUntil = Math.max(cooldownUntil, sample.now() + (alwaysPreload ? 2_000 : 5_000));
            return new Decision(active ? Action.CANCEL : Action.WAIT, denial);
        }
        runwayEntered = true;
        if (healthySince < 0) healthySince = sample.now();
        long steady = sample.fullTail() ? clamp(sample.duration() / 10, 250, 1_000) : (alwaysPreload ? 1_000 : 2_000);
        if (active) return new Decision(Action.WAIT, "in_flight");
        if (sample.now() < cooldownUntil || sample.now() - healthySince < steady)
            return new Decision(Action.WAIT, "waiting_steady_foreground");
        if (!alwaysPreload && played < actualPlayingThresholdMs(sample.duration()))
            return new Decision(Action.WAIT, "waiting_actual_playback");
        if (attempts == 0) return new Decision(Action.RESOLVE, alwaysPreload ? "resolving_always" : "resolving_early");
        double remaining = wallTime(sample.duration() - sample.position(), sample.speed());
        boolean coversStart = NextEpisodeResolution.canStartBy(startBy, sample.now(), remaining);
        if (attempts < 2 && !lateUsed && remaining <= leadMs && !coversStart)
            return new Decision(Action.REFRESH, "refreshing_late");
        if (startBy > sample.now() && !projected && projections < 2 && (!mpv || coversStart))
            return new Decision(Action.PROJECT, "projecting_prepared_result");
        return new Decision(Action.WAIT, attempts >= 2 ? "resolve_budget_exhausted" : "waiting_late_window");
    }
    public synchronized boolean startedResolve(boolean late) {
        if (attempts >= 2 || late && lateUsed) return false;
        attempts++;
        if (late) lateUsed = true;
        projections = 0;
        return true;
    }
    /** Refunds a cancelled attempt that left no published result, up to a bounded cap per episode. */
    public synchronized boolean resolveCancelled(boolean late) {
        if (interruptedRecoveries >= MAX_INTERRUPTED_RECOVERIES || attempts <= 0) return false;
        if (late && !lateUsed) return false;
        attempts--;
        if (late) lateUsed = false;
        interruptedRecoveries++;
        return true;
    }
    /** Side-effect-free check: would this session start a resolve/refresh/projection once traffic clears? */
    public synchronized boolean wantsResolveSoon(Sample sample, long startBy, boolean projected,
                                                 boolean mpv, boolean canProject) {
        if (!sample.ready() || !sample.playing() || sample.seekPending() || !sample.firstFrame()
                || sample.duration() <= 0 || !Float.isFinite(sample.speed()) || sample.speed() <= 0
                || sample.position() < 0 || sample.position() >= sample.duration() || !sample.allowed()) {
            return false;
        }
        double runway = wallTime(sample.bufferedMediaMs(), sample.speed());
        if (!sample.fullTail() && !hasRunway(runway, false)) return false;
        if (sample.now() + PENDING_COOLDOWN_WINDOW_MS < cooldownUntil) return false;
        if (!alwaysPreload && played < actualPlayingThresholdMs(sample.duration())) return false;
        if (attempts == 0) return true;
        double remaining = wallTime(sample.duration() - sample.position(), sample.speed());
        boolean coversStart = NextEpisodeResolution.canStartBy(startBy, sample.now(), remaining);
        if (attempts < 2 && !lateUsed && remaining <= leadMs && !coversStart) return true;
        return canProject && startBy > sample.now() && !projected && projections < 2 && (!mpv || coversStart);
    }
    public synchronized boolean startedProjection() { return projections++ < 2; }
    public synchronized void observedTiming(long resolveMs, long prepareMs, long timeoutMs) {
        if (resolveMs >= 0) observedResolveMs = resolveMs;
        if (observedResolveMs >= 0) leadMs = refreshLeadMs(observedResolveMs, prepareMs, timeoutMs);
    }
    public synchronized void projectionUnsupported() { projections = 2; }
    public synchronized void discontinuity(long now) {
        previousPlaying = false;
        healthySince = -1;
        runwayEntered = false;
        cooldownUntil = Math.max(cooldownUntil, now + (alwaysPreload ? 2_000 : 5_000));
    }
    public synchronized long playedMs() { return played; }
    public synchronized int attempts() { return attempts; }
    public static long actualPlayingThresholdMs(long duration) {
        return duration > 0 && duration <= 180_000 ? clamp(duration / 10, 500, 3_000) : 15_000;
    }
    /** Both engines need six seconds to start, but only three to keep foreground-safe work alive. */
    public static boolean hasRunway(double bufferedWallMs, boolean entered) {
        return bufferedWallMs >= (entered ? 3_000 : 6_000);
    }
    public static double wallTime(long mediaMs, float speed) {
        return mediaMs >= 0 && Float.isFinite(speed) && speed > 0 ? mediaMs / (double) speed : Double.NaN;
    }
    public static long refreshLeadMs(long resolveMs, long prepareMs, long timeoutMs) {
        if (resolveMs < 0) return 32_000;
        long warmMargin = prepareMs > 0 ? Math.min(prepareMs, 8_000) : (resolveMs >= 6_000 ? 4_000 : 0);
        long safety = resolveMs >= 6_000 ? 6_000 : 3_000;
        return clamp(resolveMs + Math.max(3_000, resolveMs / 4) + warmMargin + safety, 8_000, timeoutMs + 13_000);
    }
    private static long clamp(long value, long minimum, long maximum) {
        return Math.max(minimum, Math.min(maximum, value));
    }
}
