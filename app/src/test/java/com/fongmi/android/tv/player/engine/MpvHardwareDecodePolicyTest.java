package com.fongmi.android.tv.player.engine;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

@org.robolectric.annotation.ConscryptMode(org.robolectric.annotation.ConscryptMode.Mode.OFF)
@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner.class)
@org.robolectric.annotation.Config(sdk = 28, application = MpvHardwareDecodePolicyTest.TestApp.class)
public final class MpvHardwareDecodePolicyTest {
    public static class TestApp extends com.fongmi.android.tv.App {
        @Override public void onCreate() { com.github.catvod.Init.set(this); }
    }

    @Test public void exhaustedInitialVideoRecoveryUsesLocalizedDecodeFailure() throws Exception {
        Class<?> type = Class.forName("sun.misc.Unsafe");
        var singleton = type.getDeclaredField("theUnsafe");
        singleton.setAccessible(true);
        var engine = (MpvPlayerEngine) type.getMethod("allocateInstance", Class.class)
                .invoke(singleton.get(null), MpvPlayerEngine.class);
        var error = new androidx.media3.common.PlaybackException("MPV_VIDEO_DECODE_RECOVERY: NO_VIDEO_OUTPUT",
                null, androidx.media3.common.PlaybackException.ERROR_CODE_DECODING_FAILED);
        assertEquals(com.fongmi.android.tv.utils.ResUtil.getString(
                com.fongmi.android.tv.R.string.error_play_mpv_decode_failed), engine.getErrorMessage(error));
    }
    @Test public void nativeSoftwareFallbackCannotReenterHardwareOnlyOutput() {
        for (String software : new String[]{"no", "none"}) {
            org.junit.Assert.assertFalse(MpvPlayerEngine.hardwareOutputEligible(PlayerEngine.HARD, software, true));
        }
        org.junit.Assert.assertTrue(MpvPlayerEngine.hardwareOutputEligible(PlayerEngine.HARD, "mediacodec-copy", true));
        org.junit.Assert.assertTrue(MpvPlayerEngine.hardwareOutputEligible(PlayerEngine.HARD, "", false));
        org.junit.Assert.assertTrue(MpvPlayerEngine.hardwareOutputEligible(PlayerEngine.HARD, "no", false));
        org.junit.Assert.assertFalse(MpvPlayerEngine.hardwareOutputEligible(PlayerEngine.SOFT, "mediacodec", true));
        org.junit.Assert.assertFalse(MpvPlayerEngine.hardwareOutputEligible(PlayerEngine.SOFT, "", false));
    }

    @Test
    public void hardwareModeKeepsNativeAutomaticSoftwareFallbackDefault() {
        assertEquals("hwdec-software-fallback",
                MpvPlayerEngine.HWDEC_SOFTWARE_FALLBACK_OPTION);
        assertNull(MpvPlayerEngine.hardwareDecodeSoftwareFallbackOption(PlayerEngine.HARD));
    }

    @Test
    public void explicitSoftwareModeAllowsSoftwareDecoder() {
        assertEquals("yes", MpvPlayerEngine.hardwareDecodeSoftwareFallbackOption(PlayerEngine.SOFT));
    }

    @Test
    public void displayedDecodeFollowsObservedMpvDecoderAndKeepsRequestedModeWhenUnknown() {
        assertEquals(PlayerEngine.SOFT, MpvPlayerEngine.decodeModeForDisplay(PlayerEngine.HARD, "no", true));
        assertEquals(PlayerEngine.SOFT, MpvPlayerEngine.decodeModeForDisplay(PlayerEngine.HARD, "none", true));
        assertEquals(PlayerEngine.HARD, MpvPlayerEngine.decodeModeForDisplay(PlayerEngine.SOFT, "mediacodec-copy", true));
        assertEquals(PlayerEngine.HARD, MpvPlayerEngine.decodeModeForDisplay(PlayerEngine.HARD, "", false));
    }
}
