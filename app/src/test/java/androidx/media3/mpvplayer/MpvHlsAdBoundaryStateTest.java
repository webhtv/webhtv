package androidx.media3.mpvplayer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class MpvHlsAdBoundaryStateTest {
    private static final HlsAdTimeline.Range AD = new HlsAdTimeline.Range(496320, 512786);

    @Test
    public void nativeLastProgrammeFrameCanEndBeforeTheBoundary() {
        MpvHlsAdBoundaryState state = new MpvHlsAdBoundaryState();
        state.arm(AD);
        assertEquals(512786, state.consumeEof(496280, false));
        assertTrue(state.pending());
        assertNull(state.range());
    }

    @Test
    public void earlyNetworkEofAndUnrelatedPositionsAreNotAds() {
        MpvHlsAdBoundaryState state = new MpvHlsAdBoundaryState();
        state.arm(AD);
        assertEquals(-1, state.consumeEof(420000, false));
        assertEquals(-1, state.consumeEof(700000, false));
        assertFalse(state.pending());
    }

    @Test
    public void pendingManualSeekCannotBeMistakenForTheClipEnd() {
        MpvHlsAdBoundaryState state = new MpvHlsAdBoundaryState();
        state.arm(AD);
        assertEquals(-1, state.consumeEof(496320, true));
        assertFalse(state.pending());
    }

    @Test
    public void duplicateEofCannotConsumeTheNextBoundaryBeforeRestart() {
        MpvHlsAdBoundaryState state = new MpvHlsAdBoundaryState();
        state.arm(AD);
        assertEquals(512786, state.consumeEof(496280, false));
        state.arm(new HlsAdTimeline.Range(1000000, 1010000));
        assertEquals(-1, state.consumeEof(1000000, false));
        state.playbackRestarted(496280);
        assertTrue(state.pending());
        state.playbackRestarted(512800);
        assertFalse(state.pending());
        assertEquals(1010000, state.consumeEof(999960, false));
    }

    @Test
    public void restartAtAdTargetMustKeepOwnershipOfLateEndEvents() {
        MpvHlsAdBoundaryState state = new MpvHlsAdBoundaryState();
        state.arm(AD);
        assertEquals(512786, state.consumeEof(496280, false));
        state.playbackRestarted(512786);

        assertFalse(state.pending());
        assertFalse(state.canYieldNativeEndEvents(false));
    }

    @Test
    public void delayedAndDuplicateEofRemainAdsAfterRestart() {
        var state = new MpvHlsAdBoundaryState();
        state.arm(AD);
        state.consumeEof(496280, false);
        state.playbackRestarted(512786);
        state.arm(new HlsAdTimeline.Range(620000, 630000));

        assertTrue(state.suppressesEof(512786, 989387));
        assertTrue(state.suppressesEof(512786, 989387));
        assertTrue(state.suppressesEof(496280, 989387));
        assertEquals(-1, state.consumeEof(512786, false));
        assertEquals(new HlsAdTimeline.Range(620000, 630000), state.range());
    }

    @Test
    public void observedProgressReleasesLateEofProtection() {
        var state = new MpvHlsAdBoundaryState();
        state.skipStarted(512786);
        state.playbackRestarted(512786);
        state.playbackPositionChanged(513036);
        assertTrue(state.suppressesEof(513036, 989387));
        assertFalse(state.canYieldNativeEndEvents(false));
        state.playbackPositionChanged(513037);
        assertFalse(state.suppressesEof(513037, 989387));
        assertFalse(state.suppressesEof(512786, 989387));
        assertTrue(state.canYieldNativeEndEvents(false));
    }

    @Test
    public void positionBeforeRestartDoesNotReleasePendingSkip() {
        var state = new MpvHlsAdBoundaryState();
        state.skipStarted(512786);
        state.playbackPositionChanged(600000);
        assertTrue(state.pending());
        assertTrue(state.suppressesEof(496280, 989387));
        state.playbackRestarted(512786);
        assertTrue(state.suppressesEof(512786, 989387));
    }

    @Test
    public void proactiveAdSkipAlsoProtectsBothEofOrders() {
        var state = new MpvHlsAdBoundaryState();
        state.skipStarted(315546);
        assertNull(state.range());
        assertTrue(state.suppressesEof(297143, 989387));
        state.playbackRestarted(315546);
        assertFalse(state.pending());
        assertTrue(state.suppressesEof(315546, 989387));
        state.playbackPositionChanged(315797);
        assertFalse(state.suppressesEof(315797, 989387));
    }

    @Test
    public void naturalEofAndShortFinalProgrammeAreNotSuppressed() {
        var state = new MpvHlsAdBoundaryState();
        state.skipStarted(512786);
        state.playbackRestarted(512786);
        assertFalse(state.suppressesEof(989387, 989387));
        assertFalse(state.suppressesEof(512986, 512986));
        assertFalse(state.suppressesEof(512969, 512986));
        assertFalse(state.suppressesEof(700000, 989387));
    }

    @Test
    public void realFileEndWinsEvenBeforeTheAdSeekRestartArrives() {
        var state = new MpvHlsAdBoundaryState();
        state.skipStarted(989387);
        assertTrue(state.suppressesEof(972000, 989387));
        assertFalse(state.suppressesEof(989387, 989387));
        assertFalse(state.suppressesEof(989370, 989387));
    }

    @Test
    public void unknownDurationStillReleasesProtectionOnProgress() {
        var state = new MpvHlsAdBoundaryState();
        state.skipStarted(512786);
        state.playbackRestarted(512786);
        assertTrue(state.suppressesEof(512786, -1));
        state.playbackPositionChanged(513037);
        assertFalse(state.suppressesEof(513037, -1));
    }

    @Test
    public void lateEofProtectionDoesNotConsumeTheFollowingAd() {
        var state = new MpvHlsAdBoundaryState();
        state.arm(AD);
        state.consumeEof(496280, false);
        state.arm(new HlsAdTimeline.Range(620000, 630000));
        state.playbackRestarted(512786);
        state.playbackPositionChanged(513037);
        assertFalse(state.suppressesEof(619983, 989387));
        assertEquals(630000, state.consumeEof(619983, false));
        assertTrue(state.suppressesEof(619983, 989387));
    }

    @Test
    public void resetAfterRestartClearsLateEofProtection() {
        var state = new MpvHlsAdBoundaryState();
        state.skipStarted(512786);
        state.playbackRestarted(512786);
        state.clear();
        assertFalse(state.pending());
        assertFalse(state.suppressesEof(512786, 989387));
        assertTrue(state.canYieldNativeEndEvents(false));
    }

    @Test
    public void mediaAndManualResetForgetOldBoundaryAndEof() {
        MpvHlsAdBoundaryState state = new MpvHlsAdBoundaryState();
        state.arm(AD);
        state.consumeEof(496280, false);
        state.clear();
        assertNull(state.range());
        assertFalse(state.pending());
        assertEquals(-1, state.consumeEof(496320, false));
    }

    @Test
    public void committedPlanBelongsOnlyToItsLeaseAndSurvivesSeekBoundaryReset() {
        var state = new MpvHlsAdBoundaryState();
        var plan = HlsAdTimelineTest.middleAd("2");
        String current = "http://127.0.0.1:4321/current/index.m3u8";
        String other = "http://127.0.0.1:4321/other/index.m3u8";
        assertNull(state.committedTimeline(current));
        state.bindCommittedTimeline(current, plan);
        assertEquals(6000L, state.committedTimeline(current).skipTargetMs(5000));
        assertNull(state.committedTimeline(other));
        state.arm(plan.nextRange(0));
        assertEquals(6000L, state.consumeEof(4000, false));
        state.clear();
        assertFalse(state.pending());
        assertEquals(plan, state.committedTimeline(current));
        state.bindCommittedTimeline(other, HlsAdTimeline.NONE);
        assertNull(state.committedTimeline(current));
        assertEquals(HlsAdTimeline.NONE, state.committedTimeline(other));
        state.bindCommittedTimeline(null, null);
        assertNull(state.committedTimeline(other));
    }

    @Test
    public void queueCanTakeEndEventsOnlyAfterAnAdSeekAndNativeOptionRestoration() {
        var state = new MpvHlsAdBoundaryState();
        var plan = HlsAdTimelineTest.middleAd("2");
        state.arm(state.nextNativeRange(plan, 0, false));
        assertFalse(state.canYieldNativeEndEvents(true));
        assertEquals(6000L, state.consumeEof(4000, false));
        assertFalse(state.canYieldNativeEndEvents(true));
        state.playbackRestarted(6000);
        assertFalse(state.pending());
        assertFalse(state.canYieldNativeEndEvents(true));
        assertFalse(state.canYieldNativeEndEvents(false));
        state.playbackPositionChanged(6251);
        assertTrue(state.canYieldNativeEndEvents(false));
    }

    @Test
    public void queuedPlaybackUsesSourceTimeWithoutProducingAnAdClipEof() {
        var state = new MpvHlsAdBoundaryState();
        var plan = HlsAdTimelineTest.middleAd("2");
        assertTrue(state.canYieldNativeEndEvents(false));
        state.arm(state.nextNativeRange(plan, 0, true));
        assertNull(state.range());
        assertEquals(-1L, state.consumeEof(4000, false));
        assertEquals(6000L, plan.skipTargetMs(4000));
        assertEquals(-1L, state.consumeEof(8000, false));
    }

    @Test
    public void nextBoundaryFollowsSourceTimeInBothSeekDirections() {
        HlsAdTimeline timeline = HlsAdTimelineTest.middleAd("2");
        assertEquals(new HlsAdTimeline.Range(4000, 6000), timeline.nextRange(0));
        assertEquals(new HlsAdTimeline.Range(4000, 6000), timeline.nextRange(4000));
        assertNull(timeline.nextRange(6000));
        assertEquals(new HlsAdTimeline.Range(4000, 6000), timeline.nextRange(1000));
        assertNull(HlsAdTimeline.NONE.nextRange(1000));
    }


    @Test public void matchesOnlyTheNativeSixSignificantDigitEndReadback() {
        assertTrue(MpvHlsAdBoundaryState.sameOptionValue("1696.994", "1696.99"));
        assertTrue(MpvHlsAdBoundaryState.sameOptionValue("1698.116", "1698.12"));
        assertTrue(MpvHlsAdBoundaryState.sameOptionValue("1819.000", "1819"));
        assertFalse(MpvHlsAdBoundaryState.sameOptionValue("1696.994", "1697"));
        assertFalse(MpvHlsAdBoundaryState.sameOptionValue("1696.994", "1696.993"));
        assertFalse(MpvHlsAdBoundaryState.sameOptionValue("1696.994", "+1696.994"));
        assertFalse(MpvHlsAdBoundaryState.sameOptionValue("1696.994", "1696.99%"));
    }
}
