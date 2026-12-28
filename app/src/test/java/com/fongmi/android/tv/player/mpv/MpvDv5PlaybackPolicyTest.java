package com.fongmi.android.tv.player.mpv;

import org.junit.Test;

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
                case 1 -> assertFalse(policy.overloaded(2, 0, 15000, 15000, 480, 5.218));
                case 2 -> assertFalse(policy.overloaded(1, 1, 15000, 15000, 480, 5.218));
                case 3 -> assertFalse(policy.overloaded(1, 0, 15000, 10000, 480, 5.218));
                case 4 -> assertFalse(policy.overloaded(1, 0, 15000, 80000, 480, 5.218));
                case 5 -> assertFalse(policy.overloaded(1, 0, 15000, 15000, 480, Double.NaN));
                case 6 -> assertFalse(sample(15, 5, 5218));
                case 7 -> assertFalse(sample(35, 480, 5218));
            }
            assertFalse(sample(20, 636, 7100));
        }
    }

    private static boolean software(int profile, String hwdec, String decoder) {
        return MpvDv5PlaybackPolicy.isSoftwareProfile5(profile, hwdec, decoder);
    }

    private boolean sample(long seconds, long dropped, long skewMs) {
        return policy.overloaded(1, 0, seconds * 1000, seconds * 1000, dropped, skewMs / 1000d);
    }
}
