package com.fongmi.android.tv.playback.vod;

import org.junit.Test;
import static org.junit.Assert.*;

public class NextEpisodePolicyTest {
    private NextEpisodePolicy.Sample sample(long now, long duration, long position, float speed,
            long buffer, boolean tail, boolean playing, boolean seek, boolean allowed) {
        return new NextEpisodePolicy.Sample(now, duration, position, speed, buffer, tail,
                playing, true, true, seek, allowed);
    }
    private NextEpisodePolicy.Decision tick(NextEpisodePolicy policy, long now, long duration,
            long position, float speed, long buffer, boolean tail) {
        return policy.evaluate(sample(now, duration, position, speed, buffer, tail, true, false, true), false, -1, false, false);
    }
    @Test public void adaptiveActualPlayingThresholdsAndFullTailSteady() {
        long[] durations = {5_000, 12_000, 105_000, 180_001};
        long[] thresholds = {500, 1_200, 3_000, 15_000};
        for (int i=0;i<durations.length;i++) {
            var policy = new NextEpisodePolicy();
            for (long now=0;now<thresholds[i];now+=100) {
                assertEquals(NextEpisodePolicy.Action.WAIT, tick(policy, now, durations[i], 0, 1, durations[i], true).action());
            }
            assertEquals("duration="+durations[i], NextEpisodePolicy.Action.RESOLVE,
                    tick(policy, thresholds[i], durations[i], 0, 1, durations[i], true).action());
        }
    }
    @Test public void twiceSpeedUsesWallRunwayAndHysteresis() {
        var policy = new NextEpisodePolicy();
        for (long now=0;now<=3_000;now+=500) assertEquals(NextEpisodePolicy.Action.WAIT,
                tick(policy, now, 105_000, 20_000, 2, 10_000, false).action());
        for (long now=3_500;now<5_500;now+=500) assertEquals(NextEpisodePolicy.Action.WAIT,
                tick(policy, now, 105_000, 20_000, 2, 12_000, false).action());
        assertEquals(NextEpisodePolicy.Action.RESOLVE, tick(policy, 5_500,105_000,20_000,2,12_000,false).action());
        policy.startedResolve(false);
        assertEquals(NextEpisodePolicy.Action.WAIT, policy.evaluate(sample(6_000,105_000,20_000,2,6_000,false,true,false,true),true,-1,false,false).action());
        assertEquals(NextEpisodePolicy.Action.CANCEL, policy.evaluate(sample(6_500,105_000,20_000,2,5_998,false,true,false,true),true,-1,false,false).action());
    }
    @Test public void mpvResolvesWithPartialRunwayAndYieldsBelowThreeWallSeconds() {
        var policy = new NextEpisodePolicy(true);
        var low = sample(0, 2_700_000, 20_000, 2, 11_999, false, true, false, true);
        assertFalse(policy.wantsResolveSoon(low, -1, false, true, true));
        assertEquals("runway_low", policy.evaluate(low, false, -1, false, true).reason());
        var start = sample(500, 2_700_000, 21_000, 2, 12_000, false, true, false, true);
        assertTrue(policy.wantsResolveSoon(start, -1, false, true, true));
        assertEquals(NextEpisodePolicy.Action.WAIT, policy.evaluate(start, false, -1, false, true).action());
        var ready = sample(1_500, 2_700_000, 23_000, 2, 12_000, false, true, false, true);
        assertEquals(NextEpisodePolicy.Action.RESOLVE, policy.evaluate(ready, false, -1, false, true).action());
        assertTrue(policy.startedResolve(false));
        var keep = sample(2_000, 2_700_000, 24_000, 2, 6_000, false, true, false, true);
        assertEquals("in_flight", policy.evaluate(keep, true, -1, false, true).reason());
        var drop = sample(2_500, 2_700_000, 25_000, 2, 5_999, false, true, false, true);
        assertEquals(NextEpisodePolicy.Action.CANCEL, policy.evaluate(drop, true, -1, false, true).action());
    }

    @Test public void mpvPartialRunwayRefreshesExpiredResultAndProjectsOnlyWhenFreshThroughStart() {
        var policy = new NextEpisodePolicy(true);
        assertTrue(policy.startedResolve(false));
        var nearEnd = sample(50_000, 100_000, 80_000, 1, 10_000, false, true, false, true);
        assertEquals(NextEpisodePolicy.Action.WAIT, policy.evaluate(nearEnd, false, -1, false, true).action());
        var steady = sample(51_000, 100_000, 81_000, 1, 10_000, false, true, false, true);
        assertEquals(NextEpisodePolicy.Action.REFRESH, policy.evaluate(steady, false, -1, false, true).action());
        assertTrue(policy.startedResolve(true));
        assertEquals(NextEpisodePolicy.Action.WAIT, policy.evaluate(steady, false, 72_999, false, true).action());
        assertEquals(NextEpisodePolicy.Action.PROJECT, policy.evaluate(steady, false, 73_000, false, true).action());
    }

    @Test public void pauseSeekGapsAndMissingFirstFrameNeverInventPlayingTime() {
        var policy = new NextEpisodePolicy();
        tick(policy,0,12_000,0,2,12_000,true);
        policy.evaluate(sample(500,12_000,11_000,2,12_000,true,false,false,true),false,-1,false,false);
        policy.evaluate(sample(1_000,12_000,11_000,2,12_000,true,true,true,true),false,-1,false,false);
        assertEquals(0,policy.playedMs());
        tick(policy,50_000,12_000,11_000,2,12_000,true);
        assertEquals(0,policy.playedMs());
        for(long now=50_100;now<51_200;now+=100) assertEquals(NextEpisodePolicy.Action.WAIT,tick(policy,now,12_000,0,2,12_000,true).action());
        assertEquals(NextEpisodePolicy.Action.RESOLVE,tick(policy,51_200,12_000,0,2,12_000,true).action());
        var noFrame = new NextEpisodePolicy();
        assertEquals(NextEpisodePolicy.Action.WAIT,noFrame.evaluate(new NextEpisodePolicy.Sample(0,5_000,0,1,5_000,true,true,true,false,false,true),false,-1,false,false).action());
        assertEquals(NextEpisodePolicy.Action.WAIT,tick(new NextEpisodePolicy(),0,-1,0,1,60_000,false).action());
        assertEquals(NextEpisodePolicy.Action.WAIT,tick(new NextEpisodePolicy(),0,5_000,0,Float.NaN,5_000,true).action());
    }
    @Test public void observedOneAndThirteenSecondResolutionLeadAndOnlyTwoActualStarts() {
        assertEquals(8_000,NextEpisodePolicy.refreshLeadMs(1_000,0,25_000));
        assertEquals(23_250,NextEpisodePolicy.refreshLeadMs(13_000,1_000,25_000));
        assertEquals(32_000,NextEpisodePolicy.refreshLeadMs(-1,0,25_000));
        assertEquals(27_250,NextEpisodePolicy.refreshLeadMs(13_000,5_000,25_000));
        var policy = new NextEpisodePolicy();
        for(long now=0;now<=3_000;now+=500) tick(policy,now,105_000,now,1,105_000,true);
        assertTrue(policy.startedResolve(false));
        policy.observedTiming(1_000,0,25_000);
        assertEquals(NextEpisodePolicy.Action.WAIT,policy.evaluate(sample(3_500,105_000,96_000,1,105_000,true,true,false,true),false,5_000,true,false).action());
        assertEquals(NextEpisodePolicy.Action.REFRESH,policy.evaluate(sample(4_000,105_000,97_000,1,105_000,true,true,false,true),false,5_000,true,false).action());
        assertTrue(policy.startedResolve(true));
        assertFalse(policy.startedResolve(true));
        policy.evaluate(sample(4_500,105_000,97_000,1,105_000,true,false,true,false),true,-1,false,false);
        for(long now=5_000;now<=80_000;now+=500) assertNotEquals(NextEpisodePolicy.Action.REFRESH,policy.evaluate(sample(now,105_000,100_000,1,105_000,true,true,false,true),false,-1,false,false).action());
        assertEquals(2,policy.attempts());
    }
    @Test public void measuredResolveJitterStillLeavesThreeSecondsForNaturalStart() {
        long lead = NextEpisodePolicy.refreshLeadMs(17_600, 100, 25_000);
        assertTrue("measured next resolve slowdown must retain the natural-start margin", lead - 19_500 - 100 >= 3_000);
        long fastLead = NextEpisodePolicy.refreshLeadMs(1_000, 0, 25_000);
        assertEquals("fast results must not be renewed far ahead of their raw TTL", 8_000, fastLead);
        assertTrue(30_000 - (fastLead - 1_000) >= 3_000);
        assertTrue("worst-case timing remains bounded", NextEpisodePolicy.refreshLeadMs(25_000, 8_000, 25_000) <= 38_000);
    }

    @Test public void lateProjectionTimingKeepsOwnEarlyResolveMeasurement() throws Exception {
        var policy = new NextEpisodePolicy();
        policy.observedTiming(13_000, 0, 25_000);
        policy.observedTiming(-1, 1_000, 25_000);
        var lead = NextEpisodePolicy.class.getDeclaredField("leadMs"); lead.setAccessible(true);
        assertEquals(23_250, lead.getLong(policy));
    }

    @Test public void finishedResultCoveringNaturalStartDoesNotRefreshOrRenew() {
        var policy = new NextEpisodePolicy();
        for(long now=0;now<=3_000;now+=500) tick(policy,now,105_000,now,1,105_000,true);
        policy.startedResolve(false);
        policy.observedTiming(1_000,0,25_000);
        assertEquals(NextEpisodePolicy.Action.WAIT,policy.evaluate(sample(3_500,105_000,100_000,1,105_000,true,true,false,true),false,12_000,true,true).action());
    }

    @Test public void alwaysPreloadResolvesImmediatelyAfterSteadyWindowAndStillRefreshesBeforeEnding() {
        var policy = new NextEpisodePolicy(true);
        assertEquals(NextEpisodePolicy.Action.WAIT, tick(policy, 0, 105_000, 90_000, 1, 105_000, true).action());
        assertEquals(NextEpisodePolicy.Action.WAIT, tick(policy, 500, 105_000, 90_000, 1, 105_000, true).action());
        var early = tick(policy, 1_000, 105_000, 90_000, 1, 105_000, true);
        assertEquals(NextEpisodePolicy.Action.RESOLVE, early.action());
        assertEquals("resolving_always", early.reason());
        assertTrue(policy.startedResolve(false));
        policy.observedTiming(8_000, 500, 25_000);

        // Same continuous playback timeline with 18_000ms remaining (> leadMs 17_500) stays WAIT.
        var beforeLead = tick(policy, 2_000, 105_000, 87_000, 1, 105_000, true);
        assertEquals(NextEpisodePolicy.Action.WAIT, beforeLead.action());
        // 17_400ms remaining (<= leadMs 17_500) triggers proactive REFRESH for late URL freshness.
        var refresh = tick(policy, 2_100, 105_000, 87_600, 1, 105_000, true);
        assertEquals(NextEpisodePolicy.Action.REFRESH, refresh.action());
        assertEquals("refreshing_late", refresh.reason());
    }
    @Test public void alwaysPreloadUsesShortSeekCooldown() {
        var policy = new NextEpisodePolicy(true);
        policy.discontinuity(10_000);
        assertEquals(NextEpisodePolicy.Action.WAIT, tick(policy, 11_000, 2_579_729, 2_560_000, 1, 10_000, false).action());
        assertEquals(NextEpisodePolicy.Action.RESOLVE, tick(policy, 12_000, 2_579_729, 2_561_000, 1, 10_000, false).action());
    }

    @Test public void cancelledEarlyResolveRecoversWithinBoundedCapAndPreservesLateRefresh() {
        var policy = new NextEpisodePolicy(true);
        assertEquals(NextEpisodePolicy.Action.WAIT, tick(policy, 0, 2_700_000, 10_000, 1, 60_000, false).action());
        assertEquals(NextEpisodePolicy.Action.RESOLVE, tick(policy, 1_000, 2_700_000, 11_000, 1, 60_000, false).action());
        assertTrue(policy.startedResolve(false));
        assertEquals(1, policy.attempts());

        // 1st cancellation (e.g. intro-skip seek) refunds early budget and retries after short cooldown + steady.
        policy.discontinuity(2_000);
        assertTrue(policy.resolveCancelled(false));
        assertEquals(0, policy.attempts());
        assertEquals(NextEpisodePolicy.Action.WAIT, tick(policy, 2_000, 2_700_000, 652_000, 1, 60_000, false).action());
        assertEquals(NextEpisodePolicy.Action.WAIT, tick(policy, 3_000, 2_700_000, 653_000, 1, 60_000, false).action());
        assertEquals(NextEpisodePolicy.Action.RESOLVE, tick(policy, 4_000, 2_700_000, 654_000, 1, 60_000, false).action());
        assertTrue(policy.startedResolve(false));

        // 2nd cancellation (e.g. brief pause) also refunds.
        assertTrue(policy.resolveCancelled(false));
        assertEquals(0, policy.attempts());
        assertEquals(NextEpisodePolicy.Action.RESOLVE, tick(policy, 5_000, 2_700_000, 655_000, 1, 60_000, false).action());
        assertTrue(policy.startedResolve(false));

        // 3rd cancellation hits the recovery cap so repeated scrubs cannot storm the resolver.
        assertFalse(policy.resolveCancelled(false));
        assertEquals(1, policy.attempts());
        assertEquals("waiting_late_window", tick(policy, 6_000, 2_700_000, 656_000, 1, 60_000, false).reason());

        // Late refresh budget near episode end is still preserved.
        assertEquals(NextEpisodePolicy.Action.REFRESH, tick(policy, 7_000, 2_700_000, 2_680_000, 1, 20_000, false).action());
    }

    @Test public void cancelledLateRefreshCanRecoverOnceBeforeCap() {
        var policy = new NextEpisodePolicy(true);
        assertTrue(policy.startedResolve(false));
        policy.observedTiming(4_000, 0, 25_000);
        assertTrue(policy.startedResolve(true));
        assertEquals(2, policy.attempts());
        assertTrue(policy.resolveCancelled(true));
        assertEquals(1, policy.attempts());
        assertEquals(NextEpisodePolicy.Action.WAIT, tick(policy, 10_000, 100_000, 95_000, 1, 5_000, true).action());
        assertEquals(NextEpisodePolicy.Action.REFRESH, tick(policy, 11_000, 100_000, 96_000, 1, 4_000, true).action());
        assertTrue(policy.startedResolve(true));
        assertFalse(policy.startedResolve(true));
    }

    @Test public void wantsResolveSoonTracksWorkWithoutMutatingPolicyState() {
        var policy = new NextEpisodePolicy(true);
        var healthy = sample(5_000, 2_700_000, 650_000, 1, 60_000, false, true, false, true);
        assertTrue(policy.wantsResolveSoon(healthy, -1, false, false, true));
        assertEquals(0, policy.playedMs());
        assertTrue(policy.startedResolve(false));
        // Already resolved early and far from ending -> no immediate work, PreCache may run freely.
        assertFalse(policy.wantsResolveSoon(healthy, -1, false, false, true));
        // Inside late refresh window -> needs resolve soon.
        var late = sample(6_000, 2_700_000, 2_680_000, 1, 20_000, false, true, false, true);
        assertTrue(policy.wantsResolveSoon(late, -1, false, false, true));
        // When not playing or low buffer -> never holds back PreCache.
        assertFalse(policy.wantsResolveSoon(sample(6_000, 2_700_000, 2_680_000, 1, 20_000, false, false, false, true), -1, false, false, true));
        assertFalse(policy.wantsResolveSoon(sample(6_000, 2_700_000, 2_680_000, 1, 2_000, false, true, false, true), -1, false, false, true));
    }
}
