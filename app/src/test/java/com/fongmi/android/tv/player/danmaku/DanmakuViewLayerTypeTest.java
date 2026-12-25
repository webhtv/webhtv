package com.fongmi.android.tv.player.danmaku;

import android.view.View;

import androidx.media3.ui.danmaku.DanmakuConfig;
import androidx.media3.ui.danmaku.DanmakuView;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import static org.junit.Assert.assertEquals;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = {27, 28})
public class DanmakuViewLayerTypeTest {

    @Test
    public void onlyShadowNeedsAnOffscreenLayer() {
        DanmakuView view = new DanmakuView(RuntimeEnvironment.getApplication());
        try {
            assertEquals(View.LAYER_TYPE_NONE, view.getLayerType());
            for (int style : new int[]{DanmakuConfig.STYLE_NONE, DanmakuConfig.STYLE_PROJECTION, DanmakuConfig.STYLE_STROKE}) {
                view.setConfig(new DanmakuConfig.Builder().setStyleMode(DanmakuConfig.STYLE_SHADOW).build());
                assertEquals(View.LAYER_TYPE_SOFTWARE, view.getLayerType());
                view.setConfig(new DanmakuConfig.Builder().setStyleMode(style).build());
                assertEquals("style=" + style, View.LAYER_TYPE_NONE, view.getLayerType());
            }
        } finally {
            view.release();
        }
    }
}
