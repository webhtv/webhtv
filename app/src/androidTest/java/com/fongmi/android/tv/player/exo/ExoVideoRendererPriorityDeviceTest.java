package com.fongmi.android.tv.player.exo;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.util.Base64;

import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.Player;
import androidx.media3.common.TrackGroup;
import androidx.media3.common.util.ParsableByteArray;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.RendererCapabilities;
import androidx.media3.exoplayer.trackselection.MappingTrackSelector;
import androidx.media3.extractor.HevcConfig;
import androidx.test.platform.app.InstrumentationRegistry;

import com.fongmi.android.tv.player.engine.PlayerEngine;

import org.junit.Test;

import java.util.concurrent.atomic.AtomicReference;

public class ExoVideoRendererPriorityDeviceTest {
    // Codec configuration retained from the failing HEVC Main/L150 preload, without a source URL.
    private static final String INCIDENT_HVCC = "AQFgAAAAAAAAAAAAlvAA/P34+AAAFwSgAAEAHEABDAL//wFgAAADAAADAAADAAADAJYAAJ3OSBKhAAEAQUIBAwFgAAADAAADAAADAAADAJYAAKACHIAeBZZ3OTJJRCyREkmJmX2fXmzl/XjOIEOagICAggAAAwACAAADADwQogABAAdEAcElPAiQJwABAClOAQUkLKLeCbUXR9u7VaT+f8L8TkJ5dGVWQzEtdjEuOS4wLjctb3QggA==";

    @Test public void softModePrefersFfmpegForIncidentHevc() throws Exception {
        checkSelection(PlayerEngine.SOFT, "hvc1.1.6.L150", true);
    }

    @Test public void softModeKeepsFfmpegWhenOnlyDeclaredLevelChanges() throws Exception {
        checkSelection(PlayerEngine.SOFT, "hvc1.1.6.L186", true);
    }

    @Test public void hardModeKeepsPlatformAndDolbyVisionFallback() throws Exception {
        checkSelection(PlayerEngine.HARD, "hvc1.1.6.L150", false);
    }

    private void checkSelection(int decode, String codecs, boolean expectFfmpeg) throws Exception {
        var failure = new AtomicReference<Throwable>();
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            ExoPlayer player = null;
            try {
                player = ExoUtil.buildPlayer(decode, new Player.Listener() {});
                var hevc = HevcConfig.parse(new ParsableByteArray(Base64.decode(INCIDENT_HVCC, Base64.NO_WRAP)));
                var format = new Format.Builder().setSampleMimeType(MimeTypes.VIDEO_H265)
                        .setCodecs(codecs).setWidth(1080).setHeight(1920).setFrameRate(30)
                        .setAverageBitrate(596113).setInitializationData(hevc.initializationData).build();
                var capabilities = new RendererCapabilities[player.getRendererCount()];
                int ffmpeg = -1, platform = -1, fallback = -1, dv5 = -1;
                var evidence = new StringBuilder("ESP14_RENDERER decode=" + decode + " codecs=" + codecs);
                for (int i = 0; i < capabilities.length; i++) {
                    var renderer = player.getRenderer(i);
                    capabilities[i] = renderer.getCapabilities();
                    if (renderer.getTrackType() != C.TRACK_TYPE_VIDEO) continue;
                    String type = renderer.getClass().getSimpleName();
                    int support = RendererCapabilities.getFormatSupport(capabilities[i].supportsFormat(format));
                    evidence.append(" [").append(i).append(':').append(type).append(':').append(support).append(']');
                    if (type.equals("FfmpegVideoRenderer")) ffmpeg = i;
                    else if (type.equals("DolbyVisionHdr10FallbackRenderer")) fallback = i;
                    else if (type.contains("DolbyVision") || type.contains("Dv5")) dv5 = i;
                    else if (platform < 0) platform = i;
                }
                var select = MappingTrackSelector.class.getDeclaredMethod("findRenderer",
                        RendererCapabilities[].class, TrackGroup.class, int[].class, boolean.class);
                select.setAccessible(true);
                int selected = (Integer) select.invoke(null, capabilities, new TrackGroup(format),
                        new int[capabilities.length], false);
                evidence.append(" selected=").append(selected);
                System.out.println(evidence);
                assertTrue("ordinary platform renderer must remain", platform >= 0);
                assertTrue("DV HDR10 fallback remains after the platform renderer", fallback > platform);
                if (expectFfmpeg) {
                    assertTrue("FFmpeg renderer must be available", ffmpeg >= 0);
                    if (dv5 >= 0) assertTrue("DV-specific renderer retains its earlier priority", dv5 < ffmpeg);
                    assertEquals("SOFT must select FFmpeg for supported ordinary HEVC: " + evidence, ffmpeg, selected);
                    assertTrue("PREFER must precede the ordinary platform renderer: " + evidence, ffmpeg < platform);
                } else {
                    assertEquals("HARD must not introduce FFmpeg video", -1, ffmpeg);
                    assertEquals("HARD keeps ordinary HEVC on the platform renderer", platform, selected);
                }
            } catch (Throwable error) {
                failure.set(error);
            } finally {
                if (player != null) player.release();
            }
        });
        if (failure.get() != null) throw new AssertionError(failure.get());
    }
}
