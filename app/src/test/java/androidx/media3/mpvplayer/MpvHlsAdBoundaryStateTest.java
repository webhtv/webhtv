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

    @Test
    public void adOptionRestoreMatchesNormalizedNumericValuesAndHandlesUnobservedCache() {
        var state = new MpvHlsAdBoundaryState();
        state.recordAppliedOption("end", "599.680");
        state.recordAppliedOption("end", "1053.440");
        // libmpv formats file-local-options/end="599.680" as "599.68"; restore must recognize them as equal.
        assertTrue(MpvHlsAdBoundaryState.sameOptionValue("599.680", "599.68"));
        assertTrue(MpvHlsAdBoundaryState.sameOptionValue("1053.440", "1053.44"));
        assertTrue(MpvHlsAdBoundaryState.sameOptionValue("always", "always"));
        assertFalse("distinct user-overridden end must not be overwritten",
                MpvHlsAdBoundaryState.sameOptionValue("599.680", "1200.0"));
        assertFalse(MpvHlsAdBoundaryState.sameOptionValue("599.680", "none"));
        // Unobserved/null current value must still allow restoring our own applied clip end.
        assertTrue("missing cached property must not silently skip restoring file-local-options/end",
                state.shouldRestoreOption("end", "1053.440", "none", null));
        assertTrue(state.shouldRestoreOption("end", "1053.440", "none", "1053.44"));
        // Stale observer cache still holding pre-write original or an earlier armed ad boundary must still restore.
        assertTrue("stale pre-write original in cache must still send restore",
                state.shouldRestoreOption("end", "1053.440", "none", "none"));
        assertTrue("stale earlier ad boundary in cache must still restore current boundary",
                state.shouldRestoreOption("end", "1053.440", "none", "599.68"));
        assertFalse("explicit user override must be preserved",
                state.shouldRestoreOption("end", "1053.440", "none", "1500"));
    }

    @Test
    public void staleSelfEchoDoesNotPoisonBaselineAcrossConsecutiveSeeks() {
        var state = new MpvHlsAdBoundaryState();
        assertEquals("none", state.resolveBaselineOption("end", "none", "none"));
        assertEquals("yes", state.resolveBaselineOption("keep-open", "yes", "no"));
        state.recordAppliedOption("end", "1819.000");
        state.recordAppliedOption("keep-open", "always");
        // Manual seek clears active range/pending state, but must retain applied/baseline history for this file.
        state.clear();
        // Stale async observer echoes of our own writes must not be mistaken for user-configured options.
        assertEquals("none", state.resolveBaselineOption("end", "1819", "none"));
        assertEquals("yes", state.resolveBaselineOption("keep-open", "always", "no"));
        // A genuinely distinct user option is still respected.
        assertEquals("1500", state.resolveBaselineOption("end", "1500", "none"));
        // New file resets baseline and applied option history.
        state.resetFileOptions();
        assertEquals("1819", state.resolveBaselineOption("end", "1819", "none"));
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
