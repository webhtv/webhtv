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

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;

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
        assertEquals(0, bitmap.getPixel(10, bitmap.getHeight() - 1));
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
        assertEquals(0, noDuration.getPixel(90, noDuration.getHeight() - 1));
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

    @Test
    @Config(qualifiers = "mdpi")
    public void mdpiRendersHalfCoveredTopPixelInsteadOfRoundingBackToTwoPixels() throws IOException {
        assertThinTrack("mdpi", 2, 36);
    }

    @Test
    @Config(qualifiers = "hdpi")
    public void hdpiRendersQuarterCoveredTopPixelAndPreservesBottomEdge() throws IOException {
        assertThinTrack("hdpi", 3, 18);
    }

    @Test
    @Config(qualifiers = "xhdpi")
    public void xhdpiLeavesTopPixelClearForThreePixelTrack() throws IOException {
        assertThinTrack("xhdpi", 4, 0);
    }

    private static void assertThinTrack(String density, int height, int topAlpha) throws IOException {
        CountingView view = view();
        view.setProgress(50, 100);
        Bitmap bitmap = render(view, 640);
        capturePreview(bitmap, density);
        assertEquals(height, bitmap.getHeight());
        assertEquals("fractional track coverage must survive density rounding", topAlpha,
                (bitmap.getPixel(480, 0) >>> 24), 1);
        assertBluePixel(bitmap, 160, 244);
        assertBluePixel(bitmap, 480, 72);
        assertTrue("played edge must become thinner along with the track",
                (bitmap.getPixel(160, 0) >>> 24) < (bitmap.getPixel(160, height - 1) >>> 24));
        bitmap.recycle();
    }

    private static void capturePreview(Bitmap bar, String density) throws IOException {
        String directory = System.getenv("MINI_PROGRESS_CAPTURE_DIR");
        if (directory == null) return;
        File output = new File(directory);
        if (!output.isDirectory() && !output.mkdirs()) throw new IOException("Cannot create " + output);
        for (int background : new int[]{0xFF151515, 0xFFE6E6E6}) {
            Bitmap preview = Bitmap.createBitmap(bar.getWidth(), 120, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(preview);
            canvas.drawColor(background);
            canvas.drawBitmap(bar, 0, preview.getHeight() - bar.getHeight(), null);
            String theme = background == 0xFF151515 ? "dark" : "light";
            try (FileOutputStream stream = new FileOutputStream(new File(output, density + "-" + theme + ".png"))) {
                if (!preview.compress(Bitmap.CompressFormat.PNG, 100, stream)) throw new IOException("PNG capture failed");
            }
            preview.recycle();
        }
    }

    private static CountingView view() {
        CountingView view = new CountingView(RuntimeEnvironment.getApplication());
        view.invalidations = 0;
        return view;
    }

    private static Bitmap render(MiniProgressView view, int width) {
        int height = Math.max(1, Math.round(2 * view.getResources().getDisplayMetrics().density));
        view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
        view.layout(0, 0, width, height);
        Bitmap bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        view.draw(new Canvas(bitmap));
        return bitmap;
    }

    private static void assertBluePixel(Bitmap bitmap, int x, int alpha) {
        int color = bitmap.getPixel(x, bitmap.getHeight() - 1);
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
