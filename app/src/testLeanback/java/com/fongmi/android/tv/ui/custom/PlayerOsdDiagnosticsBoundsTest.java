package com.fongmi.android.tv.ui.custom;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.util.AttributeSet;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.TextView;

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
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = App.class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class PlayerOsdDiagnosticsBoundsTest {

    @Test
    public void fiveUnchangedBoundsUpdatesDoNotRequestTextLayout() {
        Fixture fixture = new Fixture();
        fixture.resize(1000, 600);
        fixture.bind();
        fixture.main.requests = 0;
        fixture.extra.requests = 0;
        for (int i = 0; i < 5; i++) fixture.bind();
        System.out.println("c31-layout-requests binds=5 main=" + fixture.main.requests + " extra=" + fixture.extra.requests);
        assertEquals("main bounds must not request layout again", 0, fixture.main.requests);
        assertEquals("extra bounds must not request layout again", 0, fixture.extra.requests);
    }

    @Test
    public void resizeAndOrientationStillUpdateBothViewsFromCurrentRoot() {
        Fixture fixture = new Fixture();
        fixture.resize(1000, 600);
        fixture.bind();
        fixture.assertBounds(980, 504, 0.96f);
        fixture.resize(600, 1000);
        fixture.bind();
        fixture.assertBounds(588, 1000, 0.92f);
        fixture.resize(800, 600);
        fixture.bind();
        fixture.assertBounds(784, 504, 0.96f);
    }

    @Test
    public void externalBoundsChangesAreRestoredWithoutAnInputCache() {
        Fixture fixture = new Fixture();
        fixture.resize(1000, 600);
        fixture.bind();
        fixture.main.setMaxWidth(17);
        fixture.extra.setMaxHeight(23);
        fixture.bind();
        fixture.assertBounds(980, 504, 0.96f);
    }

    @Test
    public void emsAndLinesModesReturnToPixelBoundsOnNextUpdate() {
        Fixture fixture = new Fixture();
        fixture.resize(1000, 600);
        fixture.bind();
        fixture.main.setMaxEms(20);
        fixture.main.setMaxLines(3);
        fixture.extra.setMaxEms(20);
        fixture.extra.setMaxLines(3);
        assertEquals(-1, fixture.main.getMaxWidth());
        assertEquals(-1, fixture.extra.getMaxHeight());
        fixture.bind();
        fixture.assertBounds(980, 504, 0.96f);
        assertEquals(-1, fixture.main.getMaxLines());
        assertEquals(-1, fixture.extra.getMaxEms());
    }

    @Test
    public void sameScenarioLayoutCanBeCapturedForBeforeAfterReview() throws IOException {
        Fixture fixture = new Fixture();
        fixture.main.setText("Playback diagnostics\nVideo: 1920 x 1080\nPosition: 01:23 / 42:00");
        fixture.extra.setText("Audio: stereo\nNetwork: 2.0 MB/s\nFrames: 0 dropped");
        fixture.main.setVisibility(View.VISIBLE);
        fixture.extra.setVisibility(View.VISIBLE);
        fixture.panel.setVisibility(View.VISIBLE);
        fixture.resize(1280, 720);
        fixture.bind();
        fixture.resize(1280, 720);
        fixture.assertBounds(1254, 605, 0.96f);
        assertTrue(fixture.main.getWidth() > 0);
        assertTrue(fixture.extra.getHeight() > 0);
        String directory = System.getenv("WEBHTV_TVPERF_EVIDENCE_DIR");
        if (directory == null || directory.isEmpty()) return;
        File folder = new File(directory);
        if (!folder.isDirectory() && !folder.mkdirs()) throw new IOException("Cannot create capture directory");
        Bitmap bitmap = Bitmap.createBitmap(1280, 720, Bitmap.Config.ARGB_8888);
        bitmap.eraseColor(0xFF101010);
        fixture.root.draw(new Canvas(bitmap));
        try (FileOutputStream output = new FileOutputStream(new File(folder, "c31-current.png"))) {
            assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output));
        } finally {
            bitmap.recycle();
        }
    }

    private static final class Fixture {
        final View root;
        final View panel;
        final CountingTextView main;
        final CountingTextView extra;
        final PlayerOsdController controller;

        Fixture() {
            Context context = new ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.Theme_App);
            LayoutInflater inflater = LayoutInflater.from(context).cloneInContext(context);
            inflater.setFactory2(new LayoutInflater.Factory2() {
                @Override
                public View onCreateView(View parent, String name, Context context, AttributeSet attrs) {
                    int id = attrs.getAttributeResourceValue("http://schemas.android.com/apk/res/android", "id", 0);
                    return name.equals(MaterialTextView.class.getName()) && (id == R.id.osdDiagnostics || id == R.id.osdDiagnosticsExtra)
                            ? new CountingTextView(context, attrs) : null;
                }

                @Override
                public View onCreateView(String name, Context context, AttributeSet attrs) {
                    return onCreateView(null, name, context, attrs);
                }
            });
            root = inflater.inflate(R.layout.view_player_osd, null, false);
            panel = root.findViewById(R.id.osdDiagnosticsPanel);
            main = root.findViewById(R.id.osdDiagnostics);
            extra = root.findViewById(R.id.osdDiagnosticsExtra);
            controller = new PlayerOsdController(root, root.findViewById(R.id.osdTopLeft), root.findViewById(R.id.osdTopRight),
                    root.findViewById(R.id.osdBottomLeft), root.findViewById(R.id.osdBottomRight), main,
                    root.findViewById(R.id.osdMiniProgress), new PlayerOsdController.Source() {
                        @Override
                        public PlayerManager getPlayer() { return null; }

                        @Override
                        public String getTitle() { return ""; }
                    }, 14f);
        }

        void resize(int width, int height) {
            root.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
            root.layout(0, 0, width, height);
        }

        void bind() {
            ReflectionHelpers.callInstanceMethod(controller, "updateDiagnosticsWidth");
        }

        void assertBounds(int width, int height, float scale) {
            for (TextView view : new TextView[]{main, extra}) {
                assertEquals(width, view.getMaxWidth());
                assertEquals(height, view.getMaxHeight());
                assertEquals(scale, view.getTextScaleX(), 0.0001f);
            }
        }
    }

    public static class CountingTextView extends MaterialTextView {
        int requests;

        public CountingTextView(Context context, AttributeSet attrs) {
            super(context, attrs);
        }

        @Override
        public void requestLayout() {
            requests++;
            super.requestLayout();
        }
    }
}
