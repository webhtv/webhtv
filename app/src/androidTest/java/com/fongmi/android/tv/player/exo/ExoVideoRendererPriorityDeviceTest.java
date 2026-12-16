package com.fongmi.android.tv.player.exo;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.app.Instrumentation;
import android.graphics.Bitmap;
import android.os.Handler;
import android.os.Looper;
import android.util.Base64;
import android.view.PixelCopy;
import android.view.SurfaceView;
import android.view.TextureView;
import android.view.View;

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
import androidx.media3.ui.PlayerView;
import androidx.test.platform.app.InstrumentationRegistry;

import com.fongmi.android.tv.R;
import com.fongmi.android.tv.player.engine.PlayerEngine;
import com.fongmi.android.tv.setting.PlaybackPerformanceSetting;

import org.junit.Test;

import java.util.Arrays;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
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
        checkHardSelection(false);
    }

    @Test public void hardModeWithDecoderFallbackKeepsOrdinaryHevcOnPlatform() throws Exception {
        checkHardSelection(true);
    }

    private void checkHardSelection(boolean fallbackEnabled) throws Exception {
        boolean previous = PlaybackPerformanceSetting.isDecoderFallbackEnabled();
        try {
            PlaybackPerformanceSetting.putDecoderFallbackEnabled(fallbackEnabled);
            checkSelection(PlayerEngine.HARD, "hvc1.1.6.L150", false);
        } finally {
            PlaybackPerformanceSetting.putDecoderFallbackEnabled(previous);
        }
    }

    @Test public void optInRealSourceNaturalNextRendersAndAdvances() throws Exception {
        var originalArgs = InstrumentationRegistry.getArguments();
        var args = new android.os.Bundle(originalArgs);
        org.junit.Assume.assumeTrue("live source requires explicit opt-in",
                "true".equals(args.getString("esp14LocalProxyLive")));
        var instrumentation = InstrumentationRegistry.getInstrumentation();
        int previousPlayer = com.fongmi.android.tv.setting.PlayerSetting.getPlayer();
        boolean mpv = "true".equals(args.getString("esp14MpvProxy"));
        String title = args.getString("esp14HistoryTitle");
        if (title != null) args.putString("esp14HistorySiteKey",
                com.fongmi.android.tv.bean.History.get().stream()
                        .filter(history -> title.equals(history.getVodName())).findFirst().orElseThrow().getSiteKey());
        var monitor = new android.app.Instrumentation.ActivityMonitor(
                com.fongmi.android.tv.ui.activity.VideoActivity.class.getName(), null, false);
        instrumentation.addMonitor(monitor);
        try {
            InstrumentationRegistry.registerInstance(instrumentation, args);
            instrumentation.runOnMainSync(() -> com.fongmi.android.tv.setting.PlayerSetting.putPlayer(mpv
                    ? com.fongmi.android.tv.setting.PlayerSetting.MPV : com.fongmi.android.tv.setting.PlayerSetting.EXO));
            new NextEpisodeMediaSourceDeviceTest().optInSameSourceLocalProxySerialPreload();
            var page = (com.fongmi.android.tv.ui.activity.VideoActivity) monitor.getLastActivity();
            org.junit.Assert.assertNotNull(page);
            var method = com.fongmi.android.tv.ui.activity.PlaybackActivity.class.getDeclaredMethod("player");
            method.setAccessible(true);
            var owner = (com.fongmi.android.tv.player.PlayerManager) method.invoke(page);
            long[] positions = new long[2];
            int[] rendered = new int[2];
            var item = new AtomicReference<String>();
            var surface = new AtomicReference<View>();
            if (mpv) instrumentation.runOnMainSync(() -> {
                PlayerView view = page.findViewById(R.id.exo);
                surface.set(view.getVideoSurfaceView());
            });
            var pictureBefore = mpv ? captureMpvPicture(instrumentation, surface.get()) : null;
            instrumentation.runOnMainSync(() -> {
                positions[0] = owner.getPlayer().getCurrentPosition();
                item.set(owner.getPlayer().getCurrentMediaItem().mediaId);
                if (!mpv) rendered[0] = ((ExoPlayer) owner.getPlayer()).getVideoDecoderCounters().renderedOutputBufferCount;
                owner.getPlayer().play();
            });
            android.os.SystemClock.sleep(2_200);
            var pictureAfter = mpv ? captureMpvPicture(instrumentation, surface.get()) : null;
            instrumentation.runOnMainSync(() -> {
                positions[1] = owner.getPlayer().getCurrentPosition();
                assertEquals("progress must belong to the same successor", item.get(), owner.getPlayer().getCurrentMediaItem().mediaId);
                assertTrue("successor keeps playing", owner.getPlayer().isPlaying());
                assertTrue("successor advances after actual output", positions[1] >= positions[0] + 1_500);
                if (mpv) {
                    assertTrue("MPV successor submits a video frame", owner.hasRenderedVodFrame());
                    assertTrue("MPV successor picture changes on the video surface", !Arrays.equals(pictureBefore, pictureAfter));
                } else {
                    rendered[1] = ((ExoPlayer) owner.getPlayer()).getVideoDecoderCounters().renderedOutputBufferCount;
                    assertTrue("EXO successor submits new output buffers, not just advancing audio", rendered[1] > rendered[0]);
                }
                owner.getPlayer().pause();
            });
            var report = new android.os.Bundle();
            report.putString("stream", "ESP14_PRIORITY_LIVE engine=" + (mpv ? "MPV" : "EXO")
                    + " outputVerified=true" + (mpv
                    ? " pictureChanged=true"
                    : " renderedBefore=" + rendered[0] + " renderedAfter=" + rendered[1])
                    + " positionBefore=" + positions[0] + " positionAfter=" + positions[1] + "\n");
            instrumentation.sendStatus(2, report);
        } finally {
            instrumentation.runOnMainSync(() -> {
                com.fongmi.android.tv.setting.PlayerSetting.putPlayer(previousPlayer);
                if (monitor.getLastActivity() != null) monitor.getLastActivity().finish();
            });
            instrumentation.removeMonitor(monitor);
            InstrumentationRegistry.registerInstance(instrumentation, originalArgs);
        }
    }

    private static int[] captureMpvPicture(Instrumentation instrumentation, View view) throws InterruptedException {
        int size = 64;
        var bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        if (view instanceof SurfaceView surface) {
            var ready = new CountDownLatch(1);
            var result = new int[1];
            PixelCopy.request(surface, bitmap, status -> {
                result[0] = status;
                ready.countDown();
            }, new Handler(Looper.getMainLooper()));
            assertTrue("MPV video surface copy completed", ready.await(3, TimeUnit.SECONDS));
            assertEquals("MPV video surface has a submitted buffer", PixelCopy.SUCCESS, result[0]);
        } else if (view instanceof TextureView texture) {
            instrumentation.runOnMainSync(() -> assertTrue("MPV video texture has a submitted buffer",
                    texture.isAvailable() && texture.getBitmap(bitmap) != null));
        } else {
            throw new AssertionError("MPV picture test requires a video surface");
        }
        int center = size / 2;
        int[] pixels = new int[center * center];
        bitmap.getPixels(pixels, 0, center, size / 4, size / 4, center, center);
        bitmap.recycle();
        return pixels;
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
                int ffmpeg = -1, compatFfmpeg = -1, platform = -1, fallback = -1, dv5 = -1;
                var evidence = new StringBuilder("ESP14_RENDERER decode=" + decode + " codecs=" + codecs);
                for (int i = 0; i < capabilities.length; i++) {
                    var renderer = player.getRenderer(i);
                    capabilities[i] = renderer.getCapabilities();
                    if (renderer.getTrackType() != C.TRACK_TYPE_VIDEO) continue;
                    String type = renderer.getClass().getSimpleName();
                    int support = RendererCapabilities.getFormatSupport(capabilities[i].supportsFormat(format));
                    evidence.append(" [").append(i).append(':').append(type).append(':').append(support).append(']');
                    if (type.equals("FfmpegVideoRenderer")) ffmpeg = i;
                    else if (type.equals("CompatFfmpegVideoRenderer")) compatFfmpeg = i;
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
                    assertEquals("HARD must not use the preferred FFmpeg renderer", -1, ffmpeg);
                    if (PlaybackPerformanceSetting.isDecoderFallbackEnabled()) {
                        assertTrue("HARD fallback stays after the platform renderer", compatFfmpeg > platform);
                    } else {
                        assertEquals("HARD without fallback must not register FFmpeg", -1, compatFfmpeg);
                    }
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
