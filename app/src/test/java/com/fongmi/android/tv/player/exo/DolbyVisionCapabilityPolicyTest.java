package com.fongmi.android.tv.player.exo;

import android.app.Application;
import android.media.MediaCodecInfo.CodecProfileLevel;
import android.media.MediaFormat;

import androidx.media3.common.C;
import androidx.media3.common.ColorInfo;
import androidx.media3.common.Format;
import androidx.media3.common.MimeTypes;

import androidx.media3.exoplayer.mediacodec.MediaCodecInfo;
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.MediaCodecInfoBuilder;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, manifest = Config.NONE, application = Application.class)
public class DolbyVisionCapabilityPolicyTest {

    @Test
    public void enforcesApi23And24GuardsSafely() {
        assertFalse(DolbyVisionCapabilityPolicy.isPlatformDolbyVisionAvailable(23));
        assertTrue(DolbyVisionCapabilityPolicy.isPlatformDolbyVisionAvailable(24));
        assertEquals(
                DolbyVisionCapabilityPolicy.DisplaySupport.UNSUPPORTED,
                DolbyVisionCapabilityPolicy.inspectDisplayDolbyVisionSupport(null, 23));
        assertEquals(
                DolbyVisionCapabilityPolicy.DisplaySupport.UNKNOWN,
                DolbyVisionCapabilityPolicy.inspectDisplayDolbyVisionSupport(null, 29));
    }

    @Test
    public void rawFrameworkProfileAndLevelValuesAreNotInterchangeable() {
        assertEquals(128, DolbyVisionCapabilityPolicy.PROFILE_DVHE_DTB);
        assertEquals(32, DolbyVisionCapabilityPolicy.parseDolbyVisionLevelMask("dvhe.08.06"));
        assertEquals(256, DolbyVisionCapabilityPolicy.parseDolbyVisionLevelMask("DVH1.08.09,mp4a.40.2"));
        assertEquals(0, DolbyVisionCapabilityPolicy.parseDolbyVisionLevelMask("dvhe.08.14"));
    }

    private static MediaCodecInfo decoder(String mime, int profile, int level) {
        CodecProfileLevel advertised = new CodecProfileLevel();
        advertised.profile = profile;
        advertised.level = level;
        var caps = MediaCodecInfoBuilder.CodecCapabilitiesBuilder.newBuilder()
                .setMediaFormat(MediaFormat.createVideoFormat(mime, 1920, 1080))
                .setColorFormats(new int[]{0x7F420888})
                .setProfileLevels(new CodecProfileLevel[]{advertised}).build();
        return MediaCodecInfo.newInstance("vendor.decoder." + profile, mime, mime, caps,
                true, false, true, false, false);
    }

    @Test
    public void scopedSelectorForwardsFlagsAndKeepsOnlyP7DvDecodersForP7() throws Exception {
        var p5 = decoder(MimeTypes.VIDEO_DOLBY_VISION, 32, 32);
        var p7 = decoder(MimeTypes.VIDEO_DOLBY_VISION, 128, 32);
        var p8 = decoder(MimeTypes.VIDEO_DOLBY_VISION, 256, 32);
        var hevc = decoder(MimeTypes.VIDEO_H265, 2, 32);
        MediaCodecSelector selector = (mime, secure, tunneled) -> {
            assertTrue(secure);
            assertTrue(tunneled);
            return mime.equals(MimeTypes.VIDEO_H265) ? List.of(hevc) : List.of(p5, p8, p7);
        };
        Format source = new Format.Builder().setSampleMimeType(MimeTypes.VIDEO_DOLBY_VISION)
                .setCodecs("dvhe.07.06").build();
        var scoped = DolbyVisionCapabilityPolicy.selectorForFormat(selector, source);
        assertEquals(List.of(p7), scoped.getDecoderInfos(MimeTypes.VIDEO_DOLBY_VISION, true, true));
        scoped = DolbyVisionCapabilityPolicy.selectorForFormat(selector,
                DolbyVisionP81ExtractorsFactory.asProfile81(source));
        assertEquals(List.of(p8, p7), scoped.getDecoderInfos(MimeTypes.VIDEO_DOLBY_VISION, true, true));
        assertEquals(List.of(hevc), scoped.getDecoderInfos(MimeTypes.VIDEO_H265, true, true));
    }

    @Test
    public void distinguishesBackwardCompatibleP7FromIptPqc2FullRangeP7() {
        Format standardP7 = new Format.Builder()
                .setSampleMimeType(MimeTypes.VIDEO_DOLBY_VISION)
                .setCodecs("dvhe.07.06")
                .setColorInfo(new ColorInfo.Builder()
                        .setColorSpace(C.COLOR_SPACE_BT2020)
                        .setColorRange(C.COLOR_RANGE_LIMITED)
                        .setColorTransfer(C.COLOR_TRANSFER_ST2084)
                        .build())
                .build();
        assertTrue(DolbyVisionCapabilityPolicy.isBackwardCompatibleProfile7(standardP7));

        Format iptPqc2P7 = new Format.Builder()
                .setSampleMimeType(MimeTypes.VIDEO_DOLBY_VISION)
                .setCodecs("dvhe.07.06")
                .setColorInfo(new ColorInfo.Builder()
                        .setColorSpace(C.COLOR_SPACE_BT2020)
                        .setColorRange(C.COLOR_RANGE_FULL)
                        .setColorTransfer(C.COLOR_TRANSFER_ST2084)
                        .build())
                .build();
        assertFalse(DolbyVisionCapabilityPolicy.isBackwardCompatibleProfile7(iptPqc2P7));
        assertFalse(ExoUtil.shouldUseDolbyVisionHdr10Fallback(iptPqc2P7, true));
        assertEquals(DolbyVisionP81ExtractorsFactory.PlaybackPath.UNSUPPORTED,
                DolbyVisionP81ExtractorsFactory.defaultResolvePlaybackPath(iptPqc2P7, true));
        assertFalse(ExoUtil.shouldUseDolbyVisionHdr10Fallback(iptPqc2P7.buildUpon()
                .setColorInfo(new ColorInfo.Builder().setColorRange(C.COLOR_RANGE_FULL).build()).build(), true));
    }

    @Test
    public void onlyClearP7PlaylistProbesThePlannedOutputWithoutActivatingConversion() {
        Format playlist = new Format.Builder().setContainerMimeType(MimeTypes.APPLICATION_M3U8)
                .setSampleMimeType(MimeTypes.VIDEO_DOLBY_VISION).setCodecs("dvhe.07.06").build();
        var state = new ExoDolbyVisionPlaybackState();
        DolbyVisionP81ExtractorsFactory.PathResolver resolver = (f, retry) -> retry
                ? DolbyVisionP81ExtractorsFactory.PlaybackPath.HDR10
                : DolbyVisionP81ExtractorsFactory.PlaybackPath.P81;
        Format probe = DolbyVisionHlsExtractorFactory.trackSelectionFormat(playlist, state, resolver);
        assertEquals("dvhe.08.06", probe.codecs);
        assertFalse(DolbyVisionP81ExtractorsFactory.isConvertedP81(probe));
        assertFalse(state.snapshot().p81ConversionActive());
        Format actual = DolbyVisionP81ExtractorsFactory.asProfile81(playlist);
        state.activateP81(playlist, actual);
        Format variant = actual.buildUpon().setCodecs(playlist.codecs)
                .setContainerMimeType(MimeTypes.VIDEO_MP4).build();
        assertTrue(DolbyVisionP81ExtractorsFactory.isConvertedP81(
                DolbyVisionHlsExtractorFactory.trackSelectionFormat(variant, state, resolver)));
        state.requestHdr10Fallback();
        assertEquals(MimeTypes.VIDEO_H265, DolbyVisionHlsExtractorFactory.trackSelectionFormat(
                playlist, state, resolver).sampleMimeType);
        for (Format other : List.of(playlist.buildUpon().setCryptoType(C.CRYPTO_TYPE_FRAMEWORK).build(),
                playlist.buildUpon().setContainerMimeType(MimeTypes.VIDEO_MP4).build(),
                playlist.buildUpon().setCodecs("dvhe.05.06").build())) {
            assertTrue(other == DolbyVisionHlsExtractorFactory.trackSelectionFormat(other, state, resolver));
        }
        assertTrue(playlist == DolbyVisionHlsExtractorFactory.trackSelectionFormat(playlist, null, resolver));
    }

    @Test
    public void p81MarkerSurvivesManifestMergeButDoesNotTagNativeP8() {
        Format source = new Format.Builder().setSampleMimeType(MimeTypes.VIDEO_DOLBY_VISION)
                .setCodecs("dvhe.07.06").build();
        Format out = DolbyVisionP81ExtractorsFactory.asProfile81(source);
        assertTrue(DolbyVisionP81ExtractorsFactory.isConvertedP81(out.withManifestFormatInfo(source)));
        assertFalse(DolbyVisionP81ExtractorsFactory.isConvertedP81(source.buildUpon()
                .setCodecs("dvhe.08.06").build()));
        Format custom = source.buildUpon().setCustomData("app").build();
        assertEquals("app", DolbyVisionP81ExtractorsFactory.asProfile81(custom).customData);
    }

    @Test
    public void onlyPromotesExistingCandidateForConvertedP81OnSupportedDisplay() {
        var hidden = decoder(MimeTypes.VIDEO_DOLBY_VISION, 128, 32);
        var hevc = decoder(MimeTypes.VIDEO_H265, 2, 32);
        Format source = new Format.Builder().setSampleMimeType(MimeTypes.VIDEO_DOLBY_VISION)
                .setCodecs("dvhe.07.06").setWidth(1920).setHeight(1080).setFrameRate(24).build();
        var converted = DolbyVisionP81ExtractorsFactory.asProfile81(source).buildUpon().setId("v").build();
        var original = List.of(hevc, hidden);
        var yes = DolbyVisionCapabilityPolicy.DisplaySupport.SUPPORTED;
        assertEquals(List.of(hidden, hevc), DolbyVisionCapabilityPolicy.promoteHiddenDv8(
                null, converted, original, true, yes));
        assertEquals(original, DolbyVisionCapabilityPolicy.promoteHiddenDv8(
                null, converted, original, false, yes));
        assertEquals(original, DolbyVisionCapabilityPolicy.promoteHiddenDv8(
                null, converted, original, true, DolbyVisionCapabilityPolicy.DisplaySupport.UNKNOWN));
        assertEquals(original, DolbyVisionCapabilityPolicy.promoteHiddenDv8(
                null, converted.buildUpon().setCustomData(null).build(), original, true, yes));
    }

    @Test
    public void hiddenRecoveryNeverBypassesLevelSizeBitrateOrDrmLimits() {
        var hidden = decoder(MimeTypes.VIDEO_DOLBY_VISION, 128, 32);
        Format converted = new Format.Builder().setSampleMimeType(MimeTypes.VIDEO_DOLBY_VISION)
                .setCodecs("dvhe.08.06").setWidth(1920).setHeight(1080).setFrameRate(24).build();
        assertTrue(DolbyVisionCapabilityPolicy.isHiddenDv8HardwareCandidate(hidden, converted));
        for (Format rejected : List.of(
                converted.buildUpon().setWidth(Format.NO_VALUE).build(),
                converted.buildUpon().setHeight(Format.NO_VALUE).build(),
                converted.buildUpon().setWidth(8192).setHeight(4320).build(),
                converted.buildUpon().setCodecs("dvhe.08.09").build(),
                converted.buildUpon().setCodecs("dvhe.08.99").build(),
                converted.buildUpon().setPeakBitrate(Integer.MAX_VALUE).build(),
                converted.buildUpon().setCryptoType(C.CRYPTO_TYPE_FRAMEWORK).build())) {
            assertFalse(rejected.toString(),
                    DolbyVisionCapabilityPolicy.isHiddenDv8HardwareCandidate(hidden, rejected));
        }
        for (int mask : new int[]{32, 256}) {
            assertFalse(DolbyVisionCapabilityPolicy.isHiddenDv8HardwareCandidate(
                    decoder(MimeTypes.VIDEO_DOLBY_VISION, mask, 32), converted));
        }
    }
}
