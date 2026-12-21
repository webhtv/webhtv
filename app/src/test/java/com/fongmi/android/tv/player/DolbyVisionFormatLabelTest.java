package com.fongmi.android.tv.player;

import com.fongmi.android.tv.player.engine.PlayerEngine;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class DolbyVisionFormatLabelTest {

    @Test
    public void nativeDv7KeepsTheOriginalCodecText() {
        PlayerEngine.VideoPlaybackDetails details = details(false);

        assertEquals("Dolby Vision DV.07",
                DolbyVisionFormatLabel.formatName(details));
        assertEquals("dvhe.07.06",
                DolbyVisionFormatLabel.codecText(details));
    }

    @Test
    public void fallbackDv7MarksHdr10BesideTheCodec() {
        PlayerEngine.VideoPlaybackDetails details = details(true);

        assertEquals("Dolby Vision DV.07",
                DolbyVisionFormatLabel.formatName(details));
        assertEquals("dvhe.07.06（降级HDR10）",
                DolbyVisionFormatLabel.codecText(details));
    }

    @Test
    public void p81ConversionMarksUpgradeBesideTheSourceCodec() {
        PlayerEngine.VideoPlaybackDetails details = new PlayerEngine.VideoPlaybackDetails(
                "dvhe.07.06", 8, 6, "dvhe.08.06",
                "c2.qti.hevc.decoder", "", null, false, true);

        assertEquals("Dolby Vision DV.07",
                DolbyVisionFormatLabel.formatName(details));
        assertEquals("dvhe.07.06（升级P8.1）",
                DolbyVisionFormatLabel.codecText(details));
    }

    @Test
    public void formatsDualLayerAndFelMelLabels() {
        PlayerEngine.VideoPlaybackDetails nativeDv7 = new PlayerEngine.VideoPlaybackDetails(
                "dvhe.07.06", 7, 6, "dvhe.07.06", "c2.vendor.dv", "", null, false, false);
        assertEquals("dvhe.07.06（双层直通·FEL）",
                DolbyVisionFormatLabel.codecText(nativeDv7, true, "FEL"));
        assertEquals("dvhe.07.06（MEL）",
                DolbyVisionFormatLabel.codecText(nativeDv7, false, "mel"));

        PlayerEngine.VideoPlaybackDetails p81 = new PlayerEngine.VideoPlaybackDetails(
                "dvhe.07.06", 7, 6, "dvhe.08.06", "c2.vendor.dv", "", null, false, true);
        assertEquals("dvhe.07.06（双层转P8.1·FEL）",
                DolbyVisionFormatLabel.codecText(p81, true, "FEL"));
    }

    private static PlayerEngine.VideoPlaybackDetails details(
            boolean fallback) {
        return new PlayerEngine.VideoPlaybackDetails(
                "dvhe.07.06", 7, 6, "video/hevc",
                "c2.qti.hevc.decoder", "", null, fallback);
    }
}
