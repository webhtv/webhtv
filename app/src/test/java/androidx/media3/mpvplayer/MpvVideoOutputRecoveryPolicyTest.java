package androidx.media3.mpvplayer;

import static androidx.media3.mpvplayer.MpvVideoOutputRecoveryPolicy.Decision.DECODER_INIT_FAILED;
import static androidx.media3.mpvplayer.MpvVideoOutputRecoveryPolicy.Decision.NONE;
import static androidx.media3.mpvplayer.MpvVideoOutputRecoveryPolicy.Decision.NO_VIDEO_OUTPUT;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public final class MpvVideoOutputRecoveryPolicyTest {
    @Test public void directNativeSafetyDoesNotChangeGpuFallbackConfiguration() {
        assertEquals("no", MpvVideoOutputRecoveryPolicy.nativeSoftwareFallbackOption("mediacodec_embed", null));
        assertEquals("no", MpvVideoOutputRecoveryPolicy.nativeSoftwareFallbackOption("mediacodec_embed", "yes"));
        assertEquals(null, MpvVideoOutputRecoveryPolicy.nativeSoftwareFallbackOption("gpu", null));
        assertEquals("yes", MpvVideoOutputRecoveryPolicy.nativeSoftwareFallbackOption("gpu-next", "yes"));
        for (String vo : new String[]{"mediacodec_embed", "gpu", "gpu-next"}) {
            assertEquals("explicit refusal survives every renderer", "no",
                    MpvVideoOutputRecoveryPolicy.nativeSoftwareFallbackOption(vo, "no"));
        }
    }

    private static final long ITEM = 2;
    private final MpvVideoOutputRecoveryPolicy policy = new MpvVideoOutputRecoveryPolicy();

    @Test public void realVideoWithNoOutputAndNoSelectedDecoderRecoversAfterGrace() {
        policy.begin(ITEM);
        assertEquals(NONE, policy.evaluate(ITEM, 100, true, true, false));
        assertEquals(NONE, policy.evaluate(ITEM, 8_099, true, true, false));
        assertEquals(NO_VIDEO_OUTPUT, policy.evaluate(ITEM, 8_100, true, true, false));
        assertEquals(NONE, policy.evaluate(ITEM, 16_100, true, true, false));
    }

    @Test public void attributableDecoderInitFailureGetsShorterGrace() {
        policy.begin(ITEM);
        policy.noteDecoderInitFailure(ITEM);
        assertEquals(NONE, policy.evaluate(ITEM, 100, true, true, false));
        assertEquals(NONE, policy.evaluate(ITEM, 1_099, true, true, false));
        assertEquals(DECODER_INIT_FAILED, policy.evaluate(ITEM, 1_100, true, true, false));
    }

    @Test public void eventuallySubmittedFramePermanentlyDisarmsMissingOutputForItem() {
        policy.begin(ITEM);
        policy.evaluate(ITEM, 100, true, true, false);
        policy.noteSubmitted(ITEM);
        assertEquals(NONE, policy.evaluate(ITEM, 30_000, true, true, false));
        assertEquals(NONE, policy.evaluate(ITEM, 30_001, true, false, false));
        assertEquals(NONE, policy.evaluate(ITEM, 45_000, true, true, false));
    }

    @Test public void staleItemCannotReportOrDisarmCurrentItem() {
        policy.begin(1);
        policy.evaluate(1, 10, true, true, false);
        policy.begin(ITEM);
        policy.noteSubmitted(1);
        policy.noteDecoderInitFailure(1);
        assertEquals(NONE, policy.evaluate(1, 15_000, true, true, false));
        assertEquals(NONE, policy.evaluate(ITEM, 15_000, true, true, false));
        assertEquals(NO_VIDEO_OUTPUT, policy.evaluate(ITEM, 23_000, true, true, false));
    }

    @Test public void audioOnlyOrCoverAndExplicitlyDisabledVideoCannotRecover() {
        assertFalse(MpvVideoOutputRecoveryPolicy.isMotionVideoTrack("audio", false, false));
        assertFalse(MpvVideoOutputRecoveryPolicy.isMotionVideoTrack("video", true, false));
        assertFalse(MpvVideoOutputRecoveryPolicy.isMotionVideoTrack("video", false, true));
        assertTrue(MpvVideoOutputRecoveryPolicy.isMotionVideoTrack("video", false, false));
        policy.begin(ITEM);
        policy.noteDecoderInitFailure(ITEM);
        assertEquals(NONE, policy.evaluate(ITEM, 1, false, true, false));
        assertEquals(NONE, policy.evaluate(ITEM, 20_000, false, true, false));
    }

    @Test public void pauseBufferSeekEndOrMissingSurfaceRestartsGrace() {
        policy.begin(ITEM);
        assertEquals(NONE, policy.evaluate(ITEM, 100, true, true, false));
        assertEquals(NONE, policy.evaluate(ITEM, 7_000, true, false, false));
        assertEquals(NONE, policy.evaluate(ITEM, 20_000, true, false, false));
        assertEquals(NONE, policy.evaluate(ITEM, 20_100, true, true, false));
        assertEquals(NONE, policy.evaluate(ITEM, 28_099, true, true, false));
        assertEquals(NO_VIDEO_OUTPUT, policy.evaluate(ITEM, 28_100, true, true, false));
    }

    @Test public void nativeAlreadySoftwareDoesNotCauseAnotherRecovery() {
        policy.begin(ITEM);
        policy.noteDecoderInitFailure(ITEM);
        assertEquals(NONE, policy.evaluate(ITEM, 100, true, true, true));
        assertEquals(NONE, policy.evaluate(ITEM, 10_000, true, true, true));
    }

    @Test public void configuredSoftwareWithoutNativeSignalNeverArmsOutputRecovery() {
        boolean software = MpvVideoOutputRecoveryPolicy.isSoftwareMode("no", false, "");
        assertTrue(software);
        policy.begin(ITEM);
        assertEquals(NONE, policy.evaluate(ITEM, 100, true, true, software));
        assertEquals(NONE, policy.evaluate(ITEM, 30_000, true, true, software));
    }

    @Test public void configuredSoftwareWithoutNativeSignalIgnoresDecoderFailure() {
        policy.begin(ITEM);
        policy.noteDecoderInitFailure(ITEM);
        boolean software = MpvVideoOutputRecoveryPolicy.isSoftwareMode("no", false, null);
        assertEquals(NONE, policy.evaluate(ITEM, 100, true, true, software));
        assertEquals(NONE, policy.evaluate(ITEM, 10_000, true, true, software));
    }

    @Test public void configuredHardwareWithoutNativeSignalStillRecoversMissingOutput() {
        boolean software = MpvVideoOutputRecoveryPolicy.isSoftwareMode(
                "mediacodec,mediacodec-copy", false, "");
        assertFalse(software);
        assertFalse(MpvVideoOutputRecoveryPolicy.isSoftwareMode("auto", false, "no"));
        assertTrue(MpvVideoOutputRecoveryPolicy.isSoftwareMode("auto", true, "no"));
        assertTrue(MpvVideoOutputRecoveryPolicy.isSoftwareMode("auto", true, "none"));
        assertFalse(MpvVideoOutputRecoveryPolicy.isSoftwareMode("auto", true, "mediacodec"));
        policy.begin(ITEM);
        assertEquals(NONE, policy.evaluate(ITEM, 100, true, true, software));
        assertEquals(NO_VIDEO_OUTPUT, policy.evaluate(ITEM, 8_100, true, true, software));
    }

    @Test public void nativeVideoDeselectionAfterFailureIsNotAnExplicitRefusal() {
        assertFalse(MpvVideoOutputRecoveryPolicy.isExplicitVideoDisabled("", null));
        assertFalse(MpvVideoOutputRecoveryPolicy.isExplicitVideoDisabled("auto", null));
        assertTrue(MpvVideoOutputRecoveryPolicy.isExplicitVideoDisabled("no", null));
        assertTrue(MpvVideoOutputRecoveryPolicy.isExplicitVideoDisabled("auto", "no"));
        policy.begin(ITEM);
        policy.noteDecoderInitFailure(ITEM);
        assertEquals(NONE, policy.evaluate(ITEM, 0, true, true, false));
        assertEquals(DECODER_INIT_FAILED, policy.evaluate(ITEM, 1_000, true, true, false));
    }

    @Test public void ignoresRecoverableCodecWarningsAndAudioFailures() {
        assertFalse(MpvVideoOutputRecoveryPolicy.isDecoderInitFailure("vd",
                "Decoder init failed for h264_mediacodec"));
        assertFalse(MpvVideoOutputRecoveryPolicy.isDecoderInitFailure("ad",
                "Failed to initialize a decoder for codec 'aac'."));
        assertTrue(MpvVideoOutputRecoveryPolicy.isDecoderInitFailure("vd",
                "Failed to initialize a decoder for codec 'h264'."));
    }
}
