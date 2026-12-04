package androidx.media3.mpvplayer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.github.catvod.crawler.diagnostics.DiagnosticEvent;
import com.github.catvod.crawler.diagnostics.DiagnosticLogBuffer;

import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.Test;

public class MpvVodQueueEvidenceTest {
    @Test public void mediaClockAndFirstPositiveReadArePublishedWithinTheSameLock() {
        var owner = new AtomicReference<MpvVodQueueEvidence>();
        var evidence = new MpvVodQueueEvidence(() -> {
            assertTrue(Thread.holdsLock(owner.get()));
            return 110L;
        });
        owner.set(evidence);
        assertNotEquals(evidence.id(), new MpvVodQueueEvidence().id());
        evidence.noteMediaRead(-1);
        evidence.noteMediaRead(0);
        assertNull(evidence.firstMediaRead());
        assertEquals("not_observed", evidence.mediaTiming(100L));
        evidence.noteMediaRead(128);
        evidence.noteMediaRead(256);
        assertEquals(new MpvVodQueueEvidence.MediaRead(110L, 128), evidence.firstMediaRead());
        assertEquals("end_unobserved", evidence.mediaTiming(null));
        assertEquals("before_eof_observed", evidence.mediaTiming(111L));
        assertEquals("at_or_after_eof_observed", evidence.mediaTiming(110L));
        assertEquals("at_or_after_eof_observed", evidence.mediaTiming(109L));
    }

    @Test public void seekLandingNeedsAcceptedNonOverlappingCommandAndNewNativeSeekRestart() {
        var evidence = new MpvVodQueueEvidence();
        var rejected = evidence.beginAdSeek(5, 1000L, 1200L, 8000L);
        assertFalse(rejected.track(false, false));
        rejected.noteSeekStarted(5, 1150L);
        rejected.noteRestart(5, 1300L);
        assertFalse(rejected.landed(5, 1350L, 8000L));
        assertFalse(evidence.beginAdSeek(5, 1000L, 1200L, 8000L).track(true, true));
        var seek = evidence.beginAdSeek(5, 1000L, 1200L, 8000L);
        assertNotEquals(rejected.id(), seek.id());
        assertTrue(seek.track(true, false));
        seek.noteSeekStarted(5, 999L);
        seek.noteSeekStarted(6, 1150L);
        seek.noteRestart(5, 1180L);
        assertFalse(seek.landed(5, 1190L, 8000L));
        seek.noteSeekStarted(5, 1200L);
        seek.noteRestart(5, 1199L);
        assertFalse(seek.landed(5, 1240L, 8000L));
        seek.noteRestart(5, 1300L);
        assertFalse(seek.landed(5, 1299L, 8000L));
        assertFalse(seek.landed(6, 1350L, 8000L));
        assertFalse(seek.landed(5, 1350L, 1220L));
        assertTrue(seek.landed(5, 1350L, 8015L));
        assertFalse(seek.landed(5, 1000L + TimeUnit.SECONDS.toNanos(16), 8000L));
    }

    @Test public void allProductionPhasesSurviveTheDiagnosticSchemaAndReachTheBuffer() {
        var evidence = new MpvVodQueueEvidence(() -> 100L);
        evidence.noteMediaRead(16);
        var seek = evidence.beginAdSeek(1, 150L, 1200L, 8000L);
        var sample = new MpvPlayer.VodForegroundSample(3, true, false, 744155, 766933,
                22720, 766875, false, false, true);
        var phases = List.of(evidence.queued(), evidence.read(evidence.firstMediaRead(), 140L),
                evidence.foregroundBlocked("tail_not_confirmed", sample),
                evidence.finished(true, 140L), evidence.finished(false, null), evidence.adPlan(2, true),
                evidence.adSeekRequested(seek, true, false), evidence.adSeekLanded(seek, 7990L));
        var clock = new DiagnosticLogBuffer.Clock() {
            @Override public long wallMillis() { return 1700000000000L; }
            @Override public long monotonicNanos() { return 200L; }
        };
        var store = new DiagnosticLogBuffer.Persistence() {
            @Override public void clear() { }
            @Override public List<String> restore(int maxBytes) { return List.of(); }
            @Override public void append(List<String> lines, List<String> pinned) { }
            @Override public DiagnosticLogBuffer.Export export(String header, List<String> pinned) { throw new AssertionError(); }
            @Override public long bytes() { return 0; }
        };
        try (var buffer = new DiagnosticLogBuffer(DiagnosticLogBuffer.Limits.standard(), store, clock)) {
            buffer.start(false);
            for (var phase : phases) {
                var event = new DiagnosticEvent(MpvVodQueueEvidence.EVENT_NAME, "p-test-1", "player-1", 1, 1);
                evidence.decorate(event, phase);
                buffer.event(event);
            }
            var preparing = new DiagnosticEvent(MpvVodQueueEvidence.EVENT_NAME, "p-test-1", "player-1", 1, 1);
            MpvVodQueueEvidence.decoratePreparation(preparing, "prepare_interrupted", "tail_not_confirmed", sample);
            buffer.event(preparing);
            var disabledProbe = new DiagnosticEvent(MpvVodQueueEvidence.EVENT_NAME, "p-test-1", "player-1", 1, 1);
            MpvVodQueueEvidence.decoratePreparation(disabledProbe, "prepare_probe_disabled", "seek_discontinuity", sample);
            buffer.event(disabledProbe);
            var text = buffer.snapshot(0, buffer.runId(), buffer.generation()).text();
            assertTrue(text.contains("prepare_probe_disabled"));
            assertTrue(text.contains("seek_discontinuity"));
            assertTrue(text.contains("prepare_interrupted"));
            assertTrue(text.contains("vod-preparation"));
            assertTrue(text.contains("tail_not_confirmed"));
            assertTrue(text.contains("766875"));
            for (var phase : phases) assertTrue(phase.phase(), text.contains("\"value\":\"" + phase.phase() + "\""));
            assertTrue(text.contains("\"event\":\"mpv.event\""));
            assertTrue(text.contains("\"value\":\"vod-queue\""));
            assertTrue(text.contains("\"operationId\":{\"status\":\"known\",\"value\":" + evidence.id()));
            assertTrue(text.contains("before_eof_observed"));
        }
    }
}
