package com.fongmi.android.tv.ui.custom;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.util.AttributeSet;
import android.view.LayoutInflater;
import android.view.View;

import androidx.appcompat.view.ContextThemeWrapper;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.player.PlayerManager;
import com.google.android.material.textview.MaterialTextView;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.ConscryptMode;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.util.ReflectionHelpers;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = App.class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class PlayerOsdTextColorBindingTest {

    private static final int WHITE = 0xFFFFFFFF;
    private static final int BLACK = 0xFF000000;

    @Test
    public void fiveWhiteTextSizeBindingsSkipAllSixColorResets() {
        Fixture fixture = new Fixture();
        fixture.setAllColors(WHITE);
        fixture.resetColorCalls();
        for (int i = 0; i < 5; i++) fixture.bindTextSize(14f);
        for (CountingTextView view : fixture.views) assertEquals("already-white OSD color should not be reset", 0, view.colorCalls);
    }

    @Test
    public void externalNonWhiteColorsAreRestoredIndividually() {
        Fixture fixture = new Fixture();
        fixture.setAllColors(WHITE);
        fixture.topLeft.setTextColor(BLACK);
        fixture.extra.setTextColor(BLACK);
        fixture.resetColorCalls();
        fixture.bindTextSize(14f);
        for (CountingTextView view : fixture.views) {
            int wantCalls = view == fixture.topLeft || view == fixture.extra ? 1 : 0;
            assertEquals(wantCalls, view.colorCalls);
            assertEquals(WHITE, view.getCurrentTextColor());
            assertFalse(view.getTextColors().isStateful());
        }
    }

    @Test
    public void statefulColorsAreStillCollapsedToSolidWhite() {
        Fixture fixture = new Fixture();
        fixture.setAllColors(WHITE);
        ColorStateList selector = new ColorStateList(
                new int[][]{{android.R.attr.state_pressed}, new int[0]}, new int[]{BLACK, WHITE});
        fixture.topRight.setTextColor(selector);
        assertEquals(WHITE, fixture.topRight.getCurrentTextColor());
        fixture.resetColorCalls();
        fixture.bindTextSize(14f);
        assertEquals(1, fixture.topRight.colorCalls);
        assertFalse("controller still replaces stateful selectors with solid white", fixture.topRight.getTextColors().isStateful());
        assertEquals(WHITE, fixture.topRight.getCurrentTextColor());
    }

    @Test
    public void sameScenarioOdsAppearanceCanBeCapturedForBeforeAfterReview() throws IOException {
        Fixture fixture = new Fixture();
        fixture.setTextAndVisibility();
        fixture.setAllColors(WHITE);
        fixture.resize(1280, 720);
        fixture.bindTextSize(14f);
        fixture.resize(1280, 720);
        String directory = System.getenv("WEBHTV_TVPERF_EVIDENCE_DIR");
        if (directory == null || directory.isEmpty()) return;
        File folder = new File(directory);
        if (!folder.isDirectory() && !folder.mkdirs()) throw new IOException("Cannot create capture directory");
        Bitmap bitmap = Bitmap.createBitmap(1280, 720, Bitmap.Config.ARGB_8888);
        bitmap.eraseColor(0xFF101010);
        fixture.root.draw(new Canvas(bitmap));
        try (FileOutputStream output = new FileOutputStream(new File(folder, "c34-current.png"))) {
            assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output));
        } finally {
            bitmap.recycle();
        }
    }

    private static final class Fixture {
        final CountingTextView topLeft;
        final CountingTextView topRight;
        final CountingTextView bottomLeft;
        final CountingTextView bottomRight;
        final CountingTextView diagnostics;
        final CountingTextView extra;
        final CountingTextView[] views;
        final View root;
        final PlayerOsdController controller;

        Fixture() {
            Context context = new ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.Theme_App);
            LayoutInflater inflater = LayoutInflater.from(context).cloneInContext(context);
            inflater.setFactory2(new LayoutInflater.Factory2() {
                @Override
                public View onCreateView(View parent, String name, Context context, AttributeSet attrs) {
                    int id = attrs.getAttributeResourceValue("http://schemas.android.com/apk/res/android", "id", 0);
                    return name.equals(MaterialTextView.class.getName()) && textId(id) ? new CountingTextView(context, attrs) : null;
                }

                @Override
                public View onCreateView(String name, Context context, AttributeSet attrs) {
                    return onCreateView(null, name, context, attrs);
                }
            });
            root = inflater.inflate(R.layout.view_player_osd, null, false);
            topLeft = root.findViewById(R.id.osdTopLeft);
            topRight = root.findViewById(R.id.osdTopRight);
            bottomLeft = root.findViewById(R.id.osdBottomLeft);
            bottomRight = root.findViewById(R.id.osdBottomRight);
            diagnostics = root.findViewById(R.id.osdDiagnostics);
            extra = root.findViewById(R.id.osdDiagnosticsExtra);
            views = new CountingTextView[]{topLeft, topRight, bottomLeft, bottomRight, diagnostics, extra};
            controller = new PlayerOsdController(root, topLeft, topRight, bottomLeft, bottomRight, diagnostics,
                    root.findViewById(R.id.osdMiniProgress), new PlayerOsdController.Source() {
                        @Override
                        public PlayerManager getPlayer() { return null; }

                        @Override
                        public String getTitle() { return ""; }
                    }, 14f);
            resize(1280, 720);
        }

        void bindTextSize(float sp) {
            ReflectionHelpers.callInstanceMethod(controller, "setTextSize",
                    ReflectionHelpers.ClassParameter.from(float.class, sp));
        }

        void setAllColors(int color) {
            for (CountingTextView view : views) view.setTextColor(color);
        }

        void resetColorCalls() {
            for (CountingTextView view : views) view.colorCalls = 0;
        }

        void setTextAndVisibility() {
            topLeft.setText("Playback title\n3840 x 2160");
            topRight.setText("20:30:18");
            bottomLeft.setText("00:12:34 / 01:58:20");
            bottomRight.setText("12.8 MB/s");
            diagnostics.setText("Playback diagnostics\nVideo: 1920 x 1080\nFrames: 0 dropped");
            extra.setText("Device: TV\nAudio: stereo");
            for (CountingTextView view : views) view.setVisibility(View.VISIBLE);
            root.findViewById(R.id.osdDiagnosticsPanel).setVisibility(View.VISIBLE);
        }

        void resize(int width, int height) {
            root.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
            root.layout(0, 0, width, height);
        }

        private boolean textId(int id) {
            return id == R.id.osdTopLeft || id == R.id.osdTopRight || id == R.id.osdBottomLeft
                    || id == R.id.osdBottomRight || id == R.id.osdDiagnostics || id == R.id.osdDiagnosticsExtra;
        }
    }

    public static class CountingTextView extends MaterialTextView {
        int colorCalls;

        public CountingTextView(Context context, AttributeSet attrs) {
            super(context, attrs);
        }

        @Override
        public void setTextColor(int color) {
            colorCalls++;
            super.setTextColor(color);
        }
    }
}
