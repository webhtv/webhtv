package com.fongmi.android.tv.player.exo;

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

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, manifest = Config.NONE, application = android.app.Application.class)
public class ExoVideoHardwareDecodeTest {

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
                    selector.getDecoderInfos("video/hevc", true, true));
        }
    }

    @Test
    public void preferModePreservesFullPlatformOrder() throws Exception {
        var software = codec("c2.android.hevc.decoder", false, true);
        var hardware = codec("vendor.hevc.decoder", true, false);
        var expected = List.of(software, hardware);
        var selector = selector(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER,
                (mime, secure, tunneled) -> expected);
        assertEquals(expected, selector.getDecoderInfos("video/hevc", false, false));
    }

    @Test
    public void api23DolbyVisionIsRejectedBeforePlatformQueryInEveryMode() throws Exception {
        int sdk = Build.VERSION.SDK_INT;
        org.robolectric.util.ReflectionHelpers.setStaticField(Build.VERSION.class, "SDK_INT", 23);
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
            org.robolectric.util.ReflectionHelpers.setStaticField(Build.VERSION.class, "SDK_INT", sdk);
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

    private static MediaCodecInfo codec(String name, boolean hardware, boolean software) {
        return MediaCodecInfo.newInstance(name, "video/hevc", "video/hevc", null,
                hardware, software, !software, false, false);
    }
}
