package com.fongmi.android.tv.ui.custom;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.view.View;

import com.fongmi.android.tv.App;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.ConscryptMode;
import org.robolectric.annotation.GraphicsMode;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = App.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@ConscryptMode(ConscryptMode.Mode.OFF)
public class MiniProgressViewTest {

    @Test
    public void fiveIdenticalProgressUpdatesRequestOnlyOneRedraw() {
        CountingView view = view();
        for (int i = 0; i < 5; i++) view.setProgress(25, 100);
        assertEquals("unchanged progress must not schedule duplicate redraws", 1, view.invalidations);
    }

    @Test
    public void positionAndDurationChangesStillRequestRedrawEvenAtSameFraction() {
        CountingView view = view();
        view.setProgress(25, 100);
        view.setProgress(30, 100);
        assertEquals(2, view.invalidations);
        view.setProgress(30, 200);
        assertEquals("duration affects drawing even with identical position", 3, view.invalidations);
        view.setProgress(60, 400);
        assertEquals("same fraction with different state must still redraw", 4, view.invalidations);
        view.setProgress(60, 400);
        assertEquals(4, view.invalidations);
    }

    @Test
    public void differentInputsWithIdenticalClampedValuesDoNotRepeatRedraw() {
        CountingView view = view();
        view.setProgress(250, 200);
        view.setProgress(200, 200);
        view.setProgress(Long.MAX_VALUE, 200);
        assertEquals("position clamps to duration", 1, view.invalidations);
        view.setProgress(-10, -1);
        assertEquals(2, view.invalidations);
        view.setProgress(0, 0);
        view.setProgress(5, 0);
        view.setProgress(Long.MIN_VALUE, Long.MIN_VALUE);
        assertEquals("invalid duration always normalizes both values to zero", 2, view.invalidations);
    }

    @Test
    public void initialZeroStateIsAlreadyEmptyAndDoesNotNeedRedraw() {
        CountingView view = view();
        view.setProgress(0, 0);
        view.setProgress(99, -1);
        assertEquals(0, view.invalidations);
        Bitmap bitmap = render(view, 100);
        assertEquals(0, bitmap.getPixel(10, 2));
        bitmap.recycle();
    }

    @Test
    public void drawingKeepsTrackColorAndPlayedBoundary() {
        CountingView view = view();
        view.setProgress(25, 100);
        Bitmap bitmap = render(view, 100);
        assertBluePixel(bitmap, 10, 244);
        assertBluePixel(bitmap, 24, 244);
        assertBluePixel(bitmap, 25, 72);
        assertBluePixel(bitmap, 90, 72);
        bitmap.recycle();
    }

    @Test
    public void drawingPreservesClampingAndClearsUnknownDuration() {
        CountingView view = view();
        view.setProgress(-5, 100);
        Bitmap emptyProgress = render(view, 100);
        assertBluePixel(emptyProgress, 10, 72);
        emptyProgress.recycle();
        view.setProgress(200, 100);
        Bitmap fullProgress = render(view, 100);
        assertBluePixel(fullProgress, 90, 244);
        fullProgress.recycle();
        view.setProgress(200, 0);
        Bitmap noDuration = render(view, 100);
        assertEquals(0, noDuration.getPixel(90, 2));
        noDuration.recycle();
    }

    @Test
    public void unchangedProgressDrawsCorrectlyAfterResizeAndVisibilityChange() {
        CountingView view = view();
        view.setProgress(25, 100);
        Bitmap initial = render(view, 100);
        assertBluePixel(initial, 24, 244);
        initial.recycle();
        view.setVisibility(View.GONE);
        view.setVisibility(View.VISIBLE);
        int beforeSameUpdate = view.invalidations;
        view.setProgress(25, 100);
        assertEquals("a repeated update must not replace platform layout invalidation", beforeSameUpdate, view.invalidations);
        Bitmap resized = render(view, 200);
        assertBluePixel(resized, 49, 244);
        assertBluePixel(resized, 50, 72);
        resized.recycle();
    }

    private static CountingView view() {
        CountingView view = new CountingView(RuntimeEnvironment.getApplication());
        view.invalidations = 0;
        return view;
    }

    private static Bitmap render(MiniProgressView view, int width) {
        view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(4, View.MeasureSpec.EXACTLY));
        view.layout(0, 0, width, 4);
        Bitmap bitmap = Bitmap.createBitmap(width, 4, Bitmap.Config.ARGB_8888);
        view.draw(new Canvas(bitmap));
        return bitmap;
    }

    private static void assertBluePixel(Bitmap bitmap, int x, int alpha) {
        int color = bitmap.getPixel(x, 2);
        assertEquals("track and played source-over alpha", alpha, (color >>> 24));
        assertTrue("red channel within premultiplied round-trip precision", Math.abs(((color >>> 16) & 0xFF) - 33) <= 2);
        assertTrue("green channel within premultiplied round-trip precision", Math.abs(((color >>> 8) & 0xFF) - 150) <= 2);
        assertTrue("blue channel within premultiplied round-trip precision", Math.abs((color & 0xFF) - 243) <= 2);
    }

    private static final class CountingView extends MiniProgressView {
        int invalidations;

        CountingView(Context context) {
            super(context);
        }

        @Override
        public void invalidate() {
            invalidations++;
            super.invalidate();
        }
    }
}
