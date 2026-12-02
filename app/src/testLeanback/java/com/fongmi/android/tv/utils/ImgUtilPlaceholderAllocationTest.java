package com.fongmi.android.tv.utils;

import android.graphics.drawable.ShapeDrawable;
import android.graphics.drawable.shapes.RoundRectShape;
import android.view.View;
import android.widget.ImageView;

import com.fongmi.android.tv.App;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.ConscryptMode;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.annotation.RealObject;
import org.robolectric.shadow.api.Shadow;

import jahirfiquitiva.libs.textdrawable.TextDrawable;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.robolectric.util.ReflectionHelpers.ClassParameter.from;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = App.class,
        instrumentedPackages = "jahirfiquitiva.libs.textdrawable",
        shadows = ImgUtilPlaceholderAllocationTest.CountingBuilder.class)
@ConscryptMode(ConscryptMode.Mode.OFF)
public class ImgUtilPlaceholderAllocationTest {

    @Before
    public void resetCounter() {
        CountingBuilder.count = 0;
        CountingBuilder.lastBuilt = null;
    }

    @Test
    public void vodFallbackBuildsOnlyItsDisplayedRoundRect() {
        ImageView image = new ImageView(RuntimeEnvironment.getApplication());
        ImgUtil.load("电影", "", image, true);

        assertPlaceholder(image, "电");
        assertEquals(ImageView.ScaleType.CENTER_CROP, image.getScaleType());
        assertEquals(View.VISIBLE, image.getVisibility());
    }

    @Test
    public void emptyNonVodFallbackKeepsItsGlyphAndVisibility() {
        ImageView image = new ImageView(RuntimeEnvironment.getApplication());
        ImgUtil.load(null, "", image, false);

        assertPlaceholder(image, "！");
        assertEquals(ImageView.ScaleType.FIT_CENTER, image.getScaleType());
        assertEquals(View.GONE, image.getVisibility());
    }

    private static void assertPlaceholder(ImageView image, String glyph) {
        assertEquals("only the displayed drawable should be built", 1, CountingBuilder.count);
        assertSame(CountingBuilder.lastBuilt, image.getDrawable());
        assertTrue(((ShapeDrawable) image.getDrawable()).getShape() instanceof RoundRectShape);
        assertEquals(glyph, CountingBuilder.glyph);
        assertEquals(ColorGenerator.get400(glyph), CountingBuilder.color);
    }

    @Implements(value = TextDrawable.Builder.class, isInAndroidSdk = false)
    public static class CountingBuilder {
        private static int count;
        private static String glyph;
        private static int color;
        private static TextDrawable lastBuilt;

        @RealObject private TextDrawable.Builder real;

        @Implementation
        protected TextDrawable build(String text, int background) {
            count++;
            glyph = text;
            color = background;
            lastBuilt = Shadow.directlyOn(real, TextDrawable.Builder.class, "build",
                    from(String.class, text), from(int.class, background));
            return lastBuilt;
        }
    }
}
