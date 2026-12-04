package androidx.media3.mpvplayer;

import com.github.catvod.crawler.diagnostics.DiagnosticEvent;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

final class MpvVodQueueEvidence {
    static final String EVENT_NAME = "mpv.event";
    private static final AtomicLong IDS = new AtomicLong();
    private final long id = IDS.incrementAndGet();
    private final LongSupplier nanoClock;
    private volatile MediaRead firstMediaRead;
    private long seekId;

    record MediaRead(long observedNanos, int bytes) { }
    record Report(String phase, Consumer<DiagnosticEvent> facts) { }

    MpvVodQueueEvidence() { this(System::nanoTime); }
    MpvVodQueueEvidence(LongSupplier nanoClock) { this.nanoClock = nanoClock; }

    long id() { return id; }

    void noteMediaRead(int bytes) {
        if (bytes <= 0 || firstMediaRead != null) return;
        synchronized (this) {
            if (firstMediaRead == null) firstMediaRead = new MediaRead(nanoClock.getAsLong(), bytes);
        }
    }

    synchronized MediaRead firstMediaRead() { return firstMediaRead; }

    String mediaTiming(Long eofObservedNanos) { return mediaTiming(firstMediaRead(), eofObservedNanos); }

    private static String mediaTiming(MediaRead read, Long eofObservedNanos) {
        if (read == null) return "not_observed";
        if (eofObservedNanos == null) return "end_unobserved";
        return eofObservedNanos - read.observedNanos() > 0
                ? "before_eof_observed" : "at_or_after_eof_observed";
    }

    void decorate(DiagnosticEvent event, Report report) {
        event.observed("operation", "vod-queue").observed("operationId", id).observed("phase", report.phase())
                .pin("mpv-vod-queue-" + report.phase());
        report.facts().accept(event);
    }

    private static void foregroundFacts(DiagnosticEvent event, String reason, MpvPlayer.VodForegroundSample sample) {
        event.observed("reason", reason).observed("state", sample.state()).observed("positionMs", sample.positionMs())
                .observed("durationMs", sample.durationMs()).observed("bufferedMs", sample.bufferedMs())
                .observed("value", sample.bufferedPositionMs()).observed("flags", sample.flags());
    }

    static void decoratePreparation(DiagnosticEvent event, String phase, String reason, MpvPlayer.VodForegroundSample sample) {
        event.observed("operation", "vod-preparation").observed("phase", phase).pin("mpv-vod-" + phase);
        foregroundFacts(event, reason, sample);
    }

    Report foregroundBlocked(String reason, MpvPlayer.VodForegroundSample sample) {
        return new Report("foreground_blocked", event -> foregroundFacts(event, reason, sample));
    }

    Report queued() { return new Report("queued", event -> event.observed("outcome", "native_armed")); }

    Report read(MediaRead read, Long eofObservedNanos) {
        return new Report("first_media_read", event -> event.observed("bytes", read.bytes())
                .observed("reason", mediaTiming(read, eofObservedNanos)));
    }

    Report finished(boolean committed, Long eofObservedNanos) {
        String timing = mediaTiming(eofObservedNanos);
        return new Report(committed ? "committed" : "cancelled", event -> event.observed("reason", timing));
    }

    Report adPlan(int ranges, boolean enabled) {
        return new Report("ad_plan_bound", event -> event.observed("count", ranges)
                .observed("mode", enabled ? "ad_filter_enabled" : "ad_filter_disabled"));
    }

    Report adSeekRequested(AdSeek seek, boolean accepted, boolean overlapping) {
        return new Report("ad_seek_requested", event -> event.observed("count", seek.id())
                .observed("positionMs", seek.fromMs()).requested("positionMs", seek.targetMs())
                .observed("result", accepted ? "accepted" : "rejected")
                .observed("reason", overlapping ? "overlapping_seek" : "automatic_ad_skip"));
    }

    Report adSeekLanded(AdSeek seek, long actualMs) {
        return new Report("ad_seek_landed", event -> event.observed("count", seek.id())
                .requested("positionMs", seek.targetMs()).observed("positionMs", actualMs));
    }

    AdSeek beginAdSeek(long generation, long requestedNanos, long fromMs, long targetMs) {
        return new AdSeek(++seekId, generation, requestedNanos, fromMs, targetMs);
    }

    static final class AdSeek {
        private final long id, generation, requestedNanos, fromMs, targetMs;
        private boolean tracking;
        private Long seekNanos, restartNanos;

        private AdSeek(long id, long generation, long requestedNanos, long fromMs, long targetMs) {
            this.id = id;
            this.generation = generation;
            this.requestedNanos = requestedNanos;
            this.fromMs = fromMs;
            this.targetMs = targetMs;
        }

        long id() { return id; }
        long fromMs() { return fromMs; }
        long targetMs() { return targetMs; }

        boolean track(boolean accepted, boolean overlapping) { return tracking = accepted && !overlapping; }

        void noteSeekStarted(long generation, long receivedNanos) {
            if (seekNanos == null && accepts(generation, receivedNanos)) seekNanos = receivedNanos;
        }

        void noteRestart(long generation, long receivedNanos) {
            if (seekNanos != null && receivedNanos - seekNanos >= 0 && restartNanos == null
                    && accepts(generation, receivedNanos)) restartNanos = receivedNanos;
        }

        private boolean accepts(long generation, long receivedNanos) {
            long elapsed = receivedNanos - requestedNanos;
            return tracking && this.generation == generation && elapsed >= 0
                    && elapsed <= TimeUnit.MILLISECONDS.toNanos(MpvSeekPositionState.TARGET_TIMEOUT_MS);
        }

        boolean landed(long generation, long receivedNanos, long actualMs) {
            return restartNanos != null && receivedNanos - restartNanos >= 0 && accepts(generation, receivedNanos)
                    && targetMs > fromMs && actualMs > fromMs
                    && Math.abs(actualMs - targetMs) <= MpvSeekPositionState.TARGET_TOLERANCE_MS;
        }
    }
}
