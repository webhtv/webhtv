package com.fongmi.android.tv.player.engine;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

public final class MpvHardwareDecodePolicyTest {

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
