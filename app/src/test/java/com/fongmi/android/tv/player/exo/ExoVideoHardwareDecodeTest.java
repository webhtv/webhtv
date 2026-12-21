package com.fongmi.android.tv.player.exo;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.os.Build;

import androidx.media3.exoplayer.DefaultRenderersFactory;
import androidx.media3.exoplayer.mediacodec.MediaCodecInfo;
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.util.ReflectionHelpers;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;

/**
 * The video half of the "hard decode has no hardware path" proof, plus the source guards that keep
 * the three participants of that contract aligned: the hardware predicate, the decoder list the
 * hard-decode renderers are built with, and the verdict the OSD prints.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, manifest = Config.NONE, application = android.app.Application.class)
public class ExoVideoHardwareDecodeTest {

    private static final String VIDEO_MIME = "video/hevc";
    private static final String EXO_UTIL_PATH =
            "app/src/main/java/com/fongmi/android/tv/player/exo/ExoUtil.java";
    private static final String PLAYER_MANAGER_PATH =
            "app/src/main/java/com/fongmi/android/tv/player/PlayerManager.java";
    private static final String OSD_PATH =
            "app/src/main/java/com/fongmi/android/tv/ui/custom/PlayerOsdController.java";

    @Test
    public void softwareOnlyDecoderThatClaimsHardware_isNotAHardwarePath() {
        assertFalse(ExoUtil.hasHardwareVideoDecoder(
                fixed(List.of(codec("c2.vendor.hevc.decoder", true, true))), VIDEO_MIME));
    }

    @Test
    public void hardwareDecoder_isAHardwarePath() {
        assertTrue(ExoUtil.hasHardwareVideoDecoder(
                fixed(List.of(codec("c2.vendor.hevc.decoder", true, false))), VIDEO_MIME));
    }

    @Test
    public void allSoftwareDecoders_areNotAHardwarePath() {
        assertFalse(ExoUtil.hasHardwareVideoDecoder(
                fixed(List.of(
                        codec("c2.android.hevc.decoder", false, true),
                        codec("omx.google.hevc.decoder", false, true))),
                VIDEO_MIME));
    }

    @Test
    public void emptyDecoderList_isNotEvidenceOfSoftwareFallback() {
        assertTrue(ExoUtil.hasHardwareVideoDecoder(fixed(List.of()), VIDEO_MIME));
    }

    @Test
    public void nullAndNonVideoMime_areNotThisChecksBusiness() {
        assertTrue(ExoUtil.hasHardwareVideoDecoder(fixed(List.of()), null));
        assertTrue(ExoUtil.hasHardwareVideoDecoder(fixed(List.of()), "audio/mp4a-latm"));
    }

    @Test
    public void failedQuery_keepsTheCurrentMode() throws Exception {
        // DecoderQueryException has no accessible constructor, so this branch is guarded at the
        // source level the way the other untestable branches in this area already are.
        String source = readSource(EXO_UTIL_PATH);

        assertTrue(source.contains("} catch (androidx.media3.exoplayer.mediacodec.MediaCodecUtil.DecoderQueryException e) {"));
        assertTrue(source.contains("// A failed query must never change the user-visible decode mode."));
    }

    @Test
    public void videoSelector_reusesTheSharedHardwarePredicate() throws Exception {
        String source = readSource(EXO_UTIL_PATH);

        assertTrue(source.contains("return info.hardwareAccelerated && !info.softwareOnly;"));
        assertEquals(2, occurrences(source, "isHardwareDecoder(info)"));
        assertFalse(source.contains("if (info.hardwareAccelerated) return true;"));
        assertFalse(source.contains("if (info.hardwareAccelerated) hardwareInfos.add(info);"));
    }

    @Test
    public void platformSoftwareFallback_isGatedByTheDecoderFallbackSwitch() throws Exception {
        String source = readSource(EXO_UTIL_PATH);

        assertTrue(source.contains("hardwareInfos.isEmpty() && PlaybackPerformanceSetting.isDecoderFallbackEnabled() ? infos : hardwareInfos"));
    }

    @Test
    public void autoFallback_decidesOnTheSelectedVideoTrack() throws Exception {
        String source = readSource(PLAYER_MANAGER_PATH);

        assertTrue(source.contains("Format selected = getSelectedFormat(tracks, C.TRACK_TYPE_VIDEO);"));
        assertTrue(source.contains("return !ExoUtil.hasHardwareVideoDecoder(selected.sampleMimeType);"));
        assertTrue(source.contains("return hasTrack(tracks, C.TRACK_TYPE_VIDEO) && !hasHandledTrack(tracks, C.TRACK_TYPE_VIDEO);"));
        assertFalse(source.contains("firstDecodableVideoFormat"));
    }

    @Test
    public void videoVerdict_coversEveryUndecodableSupportCode() throws Exception {
        String source = readSource(OSD_PATH);

        assertTrue(source.contains("!videoTrack.selected() && !videoTrack.isHandled()"));
        assertTrue(source.contains("supportText(videoTrack.support())"));
        assertTrue(source.contains("C.FORMAT_UNSUPPORTED_DRM"));
    }

    @Test
    public void hardModesKeepHardwareWhenPlatformSoftwareIsListedFirst() throws Exception {
        var software = codec("c2.android.hevc.decoder", false, true);
        var hardware = codec("vendor.hevc.decoder", true, false);
        for (int mode : new int[]{DefaultRenderersFactory.EXTENSION_RENDERER_MODE_OFF,
                DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON}) {
            var selector = selector(mode, (mime, secure, tunneled) -> {
                assertTrue(secure);
                assertTrue(tunneled);
                return List.of(software, hardware);
            });
            assertEquals("ON must not bypass hardware-first filtering", List.of(hardware),
                    selector.getDecoderInfos(VIDEO_MIME, true, true));
        }
    }

    @Test
    public void preferModePreservesFullPlatformOrder() throws Exception {
        var software = codec("c2.android.hevc.decoder", false, true);
        var hardware = codec("vendor.hevc.decoder", true, false);
        var expected = List.of(software, hardware);
        var selector = selector(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER,
                (mime, secure, tunneled) -> expected);
        assertEquals(expected, selector.getDecoderInfos(VIDEO_MIME, false, false));
    }

    @Test
    public void api23DolbyVisionIsRejectedBeforePlatformQueryInEveryMode() throws Exception {
        int sdk = Build.VERSION.SDK_INT;
        ReflectionHelpers.setStaticField(Build.VERSION.class, "SDK_INT", 23);
        try {
            for (int mode : new int[]{DefaultRenderersFactory.EXTENSION_RENDERER_MODE_OFF,
                    DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON,
                    DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER}) {
                var selector = selector(mode, (mime, secure, tunneled) -> {
                    throw new AssertionError("unsupported platform DV query must never run");
                });
                assertTrue(selector.getDecoderInfos("video/dolby-vision", false, false).isEmpty());
            }
        } finally {
            ReflectionHelpers.setStaticField(Build.VERSION.class, "SDK_INT", sdk);
        }
    }

    private static MediaCodecSelector selector(int mode, MediaCodecSelector delegate) throws Exception {
        Class<?> type = Class.forName(ExoUtil.class.getName() + "$FfmpegRenderersFactory");
        var constructor = type.getDeclaredConstructors()[0];
        constructor.setAccessible(true);
        Object[] arguments = new Object[constructor.getParameterCount()];
        var types = constructor.getParameterTypes();
        for (int i = 0; i < types.length; i++) {
            if (types[i] == Context.class) arguments[i] = RuntimeEnvironment.getApplication();
            else if (types[i] == int.class) arguments[i] = i == 2 ? mode
                    : DefaultRenderersFactory.EXTENSION_RENDERER_MODE_OFF;
            else if (types[i] == boolean.class) arguments[i] = false;
            else if (types[i] == ExoDecoderRuntimeSession.OutputConfig.class)
                arguments[i] = ExoDecoderRuntimeSession.OutputConfig.unknown();
        }
        Object factory = constructor.newInstance(arguments);
        var method = type.getDeclaredMethod("getVideoCodecSelector", MediaCodecSelector.class);
        method.setAccessible(true);
        return (MediaCodecSelector) method.invoke(factory, delegate);
    }

    private static MediaCodecSelector fixed(List<MediaCodecInfo> infos) {
        return (mimeType, secure, tunneling) -> infos;
    }

    private static MediaCodecInfo codec(
            String name, boolean hardwareAccelerated, boolean softwareOnly) {
        return MediaCodecInfo.newInstance(
                name,
                VIDEO_MIME,
                VIDEO_MIME,
                null,
                hardwareAccelerated,
                softwareOnly,
                !softwareOnly,
                false,
                false);
    }

    private static int occurrences(String source, String needle) {
        int count = 0;
        for (int i = source.indexOf(needle); i >= 0; i = source.indexOf(needle, i + needle.length())) {
            count++;
        }
        return count;
    }

    private static String readSource(String relativePath) throws Exception {
        File root = new File(System.getProperty("user.dir"));
        while (root != null && !new File(root, relativePath).isFile()) root = root.getParentFile();
        assertNotNull("Unable to locate project root from " + System.getProperty("user.dir"), root);
        return Files.readString(new File(root, relativePath).toPath(), StandardCharsets.UTF_8);
    }
}
