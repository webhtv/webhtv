package com.fongmi.android.tv.player.mpv;

import com.fongmi.android.tv.player.mpv.MpvDv5PlaybackPolicy.Action;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class MpvDv5PlaybackPolicyTest {

    private final MpvDv5PlaybackPolicy policy = new MpvDv5PlaybackPolicy();

    @Test
    public void requireSelectedProfileAndActualSoftwareEvidence() {
        assertTrue(software(5, "no", "hevc"));
        assertTrue(software(5, "none", ""));
        assertTrue(software(5, "", "hevc"));
        assertFalse(software(5, "", ""));
        assertFalse(software(5, "", "hevc_mediacodec"));
        assertFalse(software(5, "mediacodec-copy", "hevc"));
        assertFalse(software(5, "mediacodec", "hevc"));
        assertFalse(software(7, "no", "hevc"));
        assertFalse(software(-1, "no", "hevc"));
    }

    @Test
    public void onlyLegacyGpuCanRequireAnOpenGlRemap() {
        assertTrue(MpvDv5PlaybackPolicy.needsMapping("gpu", true, false));
        assertFalse(MpvDv5PlaybackPolicy.needsMapping("gpu-next", true, false));
        assertFalse(MpvDv5PlaybackPolicy.needsMapping("", true, false));
        assertFalse(MpvDv5PlaybackPolicy.needsMapping("mediacodec_embed", true, false));
        assertFalse(MpvDv5PlaybackPolicy.needsMapping("gpu", false, false));
        assertFalse(MpvDv5PlaybackPolicy.needsMapping("gpu", true, true));
    }

    @Test
    public void reportedDropsAndSkewRequireTwoConsecutiveBadWindows() {
        assertFalse(sample(5, 139, 1598));
        assertFalse(sample(10, 274, 4322));
        assertTrue(sample(15, 480, 5218));
    }

    @Test
    public void laterSamplesStillDivergeWithEffectsOff() {
        assertFalse(sample(20, 636, -7100));
        assertFalse(sample(25, 849, -7941));
        assertTrue(sample(30, 1001, -9915));
    }

    @Test
    public void steadyDelaySkewAloneAndRecoveryAreNotOverload() {
        assertFalse(sample(5, 100, 2000));
        assertFalse(sample(10, 210, 2000));
        assertFalse(sample(15, 320, 2000));
        assertFalse(sample(20, 320, 3500));
        assertFalse(sample(25, 320, 4800));
        assertFalse(sample(30, 460, 6000));
        assertFalse(sample(35, 580, 100));
        assertFalse(sample(40, 700, 200));
    }

    @Test
    public void interruptSeekNewItemAndInvalidSamplesBreakTheWindow() {
        for (int scenario = 0; scenario < 8; scenario++) {
            policy.reset();
            assertFalse(sample(5, 139, 1598));
            assertFalse(sample(10, 274, 4322));
            switch (scenario) {
                case 0 -> policy.reset();
                case 1 -> assertFalse(overloaded(2, 0, 15000, 15000, 480, 5.218));
                case 2 -> assertFalse(overloaded(1, 1, 15000, 15000, 480, 5.218));
                case 3 -> assertFalse(overloaded(1, 0, 15000, 10000, 480, 5.218));
                case 4 -> assertFalse(overloaded(1, 0, 15000, 80000, 480, 5.218));
                case 5 -> assertFalse(overloaded(1, 0, 15000, 15000, 480, Double.NaN));
                case 6 -> assertFalse(sample(15, 5, 5218));
                case 7 -> assertFalse(sample(35, 480, 5218));
            }
            assertFalse(sample(20, 636, 7100));
        }
    }

    @Test
    public void nopAn00SlowVideoClockRequestsCatchUpEvenWithoutOutputDrops() {
        // After the seek: relative wall time, time-pos and avsync, rounded to milliseconds.
        long[][] observed = {
                {0, 1210667, 700}, {5035, 1214167, 2316}, {10077, 1217550, 3978},
                {15107, 1220633, 5862}, {20152, 1223833, 7756}, {25206, 1227167, 9490},
                {30246, 1230233, 11350}, {35290, 1232267, 14460}, {40340, 1234717, 17041},
                {45385, 1237200, 19607}, {50417, 1240000, 21838}, {55486, 1243117, 23814},
                {60559, 1246017, 25940}, {65618, 1248833, 28215}, {70684, 1251383, 30665},
                {75740, 1253900, 33214}, {80787, 1256167, 36076}, {85837, 1258617, 38643},
                {90879, 1261183, 41128}, {95944, 1263783, 43565}, {100984, 1265767, 46605},
                {101895, 1266100, 47207}
        };
        for (long[] row : observed) {
            Action expected = switch ((int) row[0]) {
                case 10077 -> Action.CATCH_UP;
                case 25206 -> Action.WARN_DRIFT;
                default -> Action.NONE;
            };
            assertEquals("wall ms=" + row[0], expected,
                    policy.evaluate(1, 0, row[0], row[1], 0, row[2] / 1000d, 60, 60));
        }
    }

    @Test
    public void zeroDropsRequirePositiveGrowingLagAndMatchingLostVideoTime() {
        for (double skew : new double[]{0.05, 2.0, -2.0, 6.0}) {
            policy.beginItem();
            assertEquals(Action.NONE, policy.evaluate(1, 0, 0, 0, 0, 0, 60, 60));
            // Normal progress despite skew, or a slow clock unrelated to the direction/size of skew.
            long progress = skew == 2.0 ? 5000 : 3000;
            assertEquals(Action.NONE, policy.evaluate(1, 0, 5000, progress, 0, skew, 60, 60));
            assertEquals(Action.NONE, policy.evaluate(1, 0, 10000, 2 * progress, 0, 2 * skew, 60, 60));
        }
    }

    @Test
    public void staleCountsOrInterruptedProgressDoNotTriggerCatchUp() {
        for (long counter : new long[]{-1, 0}) {
            policy.beginItem();
            assertEquals(Action.NONE, policy.evaluate(1, 0, 0, 0, 10, 0, 60, 60));
            assertEquals(Action.NONE, policy.evaluate(1, 0, 5000, 3000, 10, 2, 60, 60));
            assertEquals(Action.NONE, policy.evaluate(1, 0, 10000, 6000, counter, 4, 60, 60));
            assertEquals(Action.NONE, policy.evaluate(1, 0, 15000, 9000, 20, 6, 60, 60));
            assertEquals(Action.NONE, policy.evaluate(1, 0, 20000, 9000, 20, 8, 60, 60));
            assertEquals(Action.NONE, policy.evaluate(1, 0, 25000, 12000, 20, 10, 60, 60));
        }
    }

    @Test
    public void recoveryAndSeekDoNotRearmCatchUpButNextItemDoes() {
        assertEquals(Action.NONE, policy.evaluate(1, 0, 0, 0, 0, 0, 60, 60));
        assertEquals(Action.NONE, policy.evaluate(1, 0, 5000, 3000, 0, 2, 60, 60));
        assertEquals(Action.NONE, policy.evaluate(1, 1, 10000, 100000, 0, 0, 60, 60));
        assertEquals(Action.NONE, policy.evaluate(1, 1, 15000, 103000, 0, 2, 60, 60));
        assertEquals(Action.CATCH_UP, policy.evaluate(1, 1, 20000, 106000, 0, 4, 60, 60));
        assertEquals(Action.NONE, policy.evaluate(1, 1, 25000, 111000, 0, 0.1, 60, 60));
        assertEquals(Action.NONE, policy.evaluate(1, 1, 30000, 116000, 0, 0.1, 60, 60));
        policy.reset();
        assertEquals(Action.NONE, policy.evaluate(2, 0, 35000, 120000, 0, 0, 60, 60));
        assertEquals(Action.NONE, policy.evaluate(2, 0, 40000, 123000, 0, 2, 60, 60));
        assertEquals(Action.WARN_DRIFT, policy.evaluate(2, 0, 45000, 126000, 0, 4, 60, 60));
        policy.beginItem();
        assertEquals(Action.NONE, policy.evaluate(3, 0, 0, 0, 0, 0, 60, 60));
        assertEquals(Action.NONE, policy.evaluate(3, 0, 5000, 3000, 0, 2, 60, 60));
        assertEquals(Action.CATCH_UP, policy.evaluate(3, 0, 10000, 6000, 0, 4, 60, 60));
    }

    @Test
    public void slowVideoClockDoesNotHideSustainedDriftOn5561() {
        // Relative wall times, media positions and counters after the gpu-next rebuild.
        assertFalse(overloaded(1, 0, 0, 6485, 141, 2.255));
        assertFalse(overloaded(1, 0, 5277, 8563, 250, 5.406));
        assertEquals(Action.CATCH_UP, policy.evaluate(1, 0, 10608, 11000, 379, 7.963, 60, 0));
    }

    @Test
    public void synchronized5561RetryWarnsOnceAndDoesNotHideLaterDrift() {
        assertEquals(Action.NONE, policy.evaluate(1, 0, 0, 51580, 162, 0, 60, 0));
        assertEquals(Action.NONE, policy.evaluate(1, 0, 6692, 58112, 484, 0.126, 60, 0));
        assertEquals(Action.WARN_DROPS, policy.evaluate(1, 0, 11796, 63175, 746, 0.024, 60, 0));
        assertEquals(Action.NONE, policy.evaluate(1, 0, 16895, 68222, 968, 0.006, 60, 0));
        policy.reset(); // same item, interrupted or rebuilt
        assertEquals(Action.NONE, heavyDrops(0));
        assertEquals(Action.NONE, heavyDrops(1));
        assertEquals(Action.NONE, heavyDrops(2));
        assertEquals(Action.NONE, policy.evaluate(2, 0, 15000, 15000, 750, 2, 60, 0));
        assertEquals(Action.WARN_DRIFT, policy.evaluate(2, 0, 20000, 20000, 1000, 3, 60, 0));
        policy.beginItem();
        assertEquals(Action.NONE, heavyDrops(0));
        assertEquals(Action.NONE, heavyDrops(1));
        assertEquals(Action.WARN_DROPS, heavyDrops(2));
    }

    @Test
    public void aSlowClockAloneOrTooLittleProgressDoesNotLowerTheBar() {
        assertFalse(overloaded(1, 0, 0, 0, 0, 3));
        assertFalse(overloaded(1, 0, 5000, 2000, 110, 3.6));
        assertFalse(overloaded(1, 0, 10000, 4000, 220, 4.2));
        assertFalse(overloaded(1, 0, 15000, 4700, 330, 7));
        assertFalse(overloaded(1, 0, 20000, 6700, 440, 9));
        assertFalse(overloaded(1, 1, 25000, 8700, 550, 11));
        assertFalse(overloaded(1, 1, 30000, 10700, 660, 13));
    }

    @Test
    public void highDropsRequireTwoContinuousWindowsAndKnownSourceRate() {
        for (int i = 0; i < 3; i++) {
            assertEquals(Action.NONE, policy.evaluate(2, 0, i * 5000, i * 5000, i * 240, 0, 0, 0));
        }
        policy.reset();
        assertEquals(Action.NONE, heavyDrops(0));
        assertEquals(Action.NONE, heavyDrops(1));
        policy.reset(); // speed change between ticks
        assertEquals(Action.NONE, heavyDrops(2));
        assertEquals(Action.NONE, heavyDrops(3));
        assertEquals(Action.NONE, policy.evaluate(2, 1, 20000, 20000, 1000, 0, 60, 0));
        assertEquals(Action.NONE, policy.evaluate(2, 1, 25000, 25000, 1250, 0, 60, 0));
        assertEquals(Action.NONE, policy.evaluate(2, 1, 30000, 30000, 10, 0, 60, 0));
        assertEquals(Action.NONE, policy.evaluate(2, 1, 35000, 35000, 260, 0, 60, 0));
    }

    @Test
    public void normalCadenceConversionAndModerateDropsDoNotWarn() {
        for (int i = 0; i < 3; i++) {
            assertEquals(Action.NONE, policy.evaluate(1, 0, i * 5000, i * 5000, i * 180, 0, 60, 24));
        }
        policy.reset();
        for (int i = 0; i < 3; i++) {
            assertEquals(Action.NONE, policy.evaluate(1, 0, i * 5000, i * 5000, i * 100, 0, 60, 60));
        }
    }

    private Action heavyDrops(int tick) {
        return policy.evaluate(2, 0, tick * 5000, tick * 5000, tick * 250, 0, 60, 0);
    }

    private boolean overloaded(int preparation, long interruption, long time, long position,
                               long dropped, double skew) {
        return policy.evaluate(preparation, interruption, time, position, dropped, skew, 60, 0)
                == Action.WARN_DRIFT;
    }

    @Test
    public void driftTakesPriorityOverAnAdvisoryAndDoesNotNeedFrameRates() {
        for (float fps : new float[]{60, 0, Float.NaN}) {
            policy.beginItem();
            assertEquals(Action.NONE, policy.evaluate(1, 0, 0, 0, 0, -1, fps, 0));
            assertEquals(Action.NONE, policy.evaluate(1, 0, 5000, 2000, 220, -3, fps, 0));
            assertEquals(Action.WARN_DRIFT, policy.evaluate(1, 0, 10000, 4000, 440, -4, fps, 0));
        }
    }

    @Test
    public void slowProgressWithSteadyDelayOrReversingDriftDoesNotWarn() {
        assertEquals(Action.NONE, policy.evaluate(1, 0, 0, 0, 0, 0, 60, 60));
        assertEquals(Action.NONE, policy.evaluate(1, 0, 5000, 2000, 100, 4, 60, 60));
        assertEquals(Action.NONE, policy.evaluate(1, 0, 10000, 4000, 200, -6, 60, 60));
        assertEquals(Action.NONE, policy.evaluate(1, 0, 15000, 6000, 300, -8, 60, 60));
        assertEquals(Action.NONE, policy.evaluate(1, 0, 20000, 8000, 400, -8, 60, 60));
    }

    private static boolean software(int profile, String hwdec, String decoder) {
        return MpvDv5PlaybackPolicy.isSoftwareProfile5(profile, hwdec, decoder);
    }

    private boolean sample(long seconds, long dropped, long skewMs) {
        return overloaded(1, 0, seconds * 1000, seconds * 1000, dropped, skewMs / 1000d);
    }
}
