package com.fongmi.android.tv.ui.custom;

import android.view.LayoutInflater;
import android.view.View;
import android.widget.TextView;

import androidx.appcompat.view.ContextThemeWrapper;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.player.PlayerManager;
import com.fongmi.android.tv.setting.PlayerSetting;

import org.junit.After;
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
import org.robolectric.util.ReflectionHelpers;

import static org.junit.Assert.assertEquals;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = App.class, shadows = {
        PlayerOsdDiagnosticsSizeReuseTest.SizeObserver.class,
        PlayerOsdDiagnosticsTextBindingTest.PlayerShadow.class})
@ConscryptMode(ConscryptMode.Mode.OFF)
public class PlayerOsdDiagnosticsSizeReuseTest {

    private boolean originalDiagnostics;

    @Before
    public void enableDiagnostics() {
        originalDiagnostics = PlayerSetting.isOsdDiagnostics();
        PlayerSetting.putOsdDiagnostics(true);
    }

    @After
    public void restoreSettings() {
        PlayerSetting.putOsdDiagnostics(originalDiagnostics);
    }

    @Test
    public void observerCallsRealSizeCalculationForBothOrientations() {
        Fixture fixture = new Fixture();
        float landscape = ReflectionHelpers.callInstanceMethod(fixture.controller, "getDiagnosticsSp");
        assertEquals(10.2f, landscape, 0.001f);
        fixture.resize(720, 1280);
        float portrait = ReflectionHelpers.callInstanceMethod(fixture.controller, "getDiagnosticsSp");
        assertEquals(8.0f, portrait, 0.001f);
        assertEquals(2, fixture.content.sizeReads);
    }

    @Test
    public void fivePanelBindingsCalculateOneSizeForBothColumnsEachTime() {
        Fixture fixture = new Fixture();
        for (int i = 0; i < 5; i++) fixture.bind(fixture.player);
        fixture.assertDiagnosticsSize(10.2f);
        fixture.assertText("State: playing", "Device: TV", View.VISIBLE, View.VISIBLE);
        assertEquals(5, fixture.content.reads);
        System.out.println("c54-panel binds=5 sizeReads=" + fixture.content.sizeReads);
        assertEquals("both columns share the current panel binding size", 5, fixture.content.sizeReads);
    }

    @Test
    public void fiveTextSizeBindingsCalculateOneDiagnosticSizeEachTime() {
        Fixture fixture = new Fixture();
        for (int i = 0; i < 5; i++) fixture.bindTextSize(18f);
        fixture.assertDiagnosticsSize(10.2f);
        float expected = 18f * fixture.root.getResources().getDisplayMetrics().scaledDensity;
        for (int id : new int[]{R.id.osdTopLeft, R.id.osdTopRight, R.id.osdBottomLeft, R.id.osdBottomRight}) {
            assertEquals(expected, ((TextView) fixture.root.findViewById(id)).getTextSize(), 0.001f);
        }
        assertEquals(0, fixture.content.reads);
        System.out.println("c54-text-size binds=5 sizeReads=" + fixture.content.sizeReads);
        assertEquals("both columns share the current text size binding result", 5, fixture.content.sizeReads);
    }

    @Test
    public void bothEntrypointsRecomputeSizeOnEveryOrientationChange() {
        Fixture fixture = new Fixture();
        int[][] sizes = {{1280, 720}, {720, 1280}, {720, 720}, {720, 1280}, {1280, 720}};
        float[] expected = {10.2f, 8f, 10.2f, 8f, 10.2f};
        for (int i = 0; i < sizes.length; i++) {
            fixture.resize(sizes[i][0], sizes[i][1]);
            fixture.bind(fixture.player);
            fixture.assertDiagnosticsSize(expected[i]);
            fixture.bindTextSize(14f);
            fixture.assertDiagnosticsSize(expected[i]);
        }
        assertEquals(5, fixture.content.reads);
        assertEquals(10, fixture.content.sizeReads);
    }

    @Test
    public void miniSizeCapStillAppliesIndependentlyOfPersistentTextSize() {
        float[] caps = {6f, 8f, 9f, 10.2f, 14f};
        float[] landscape = {6f, 8f, 9f, 10.2f, 10.2f};
        float[] portrait = {6f, 8f, 8f, 8f, 8f};
        int reads = 0;
        for (int i = 0; i < caps.length; i++) {
            Fixture fixture = new Fixture(caps[i]);
            fixture.bind(fixture.player);
            fixture.assertDiagnosticsSize(landscape[i]);
            fixture.bindTextSize(24f);
            fixture.assertDiagnosticsSize(landscape[i]);
            fixture.resize(720, 1280);
            fixture.bind(fixture.player);
            fixture.assertDiagnosticsSize(portrait[i]);
            fixture.bindTextSize(4f);
            fixture.assertDiagnosticsSize(portrait[i]);
            reads += fixture.content.sizeReads;
        }
        assertEquals(20, reads);
    }

    @Test
    public void hiddenPanelDoesNotComputeSizeAndRestoresCurrentOrientation() {
        Fixture fixture = new Fixture();
        fixture.bind(null);
        assertEquals(View.GONE, fixture.panel.getVisibility());
        PlayerSetting.putOsdDiagnostics(false);
        fixture.bind(fixture.player);
        assertEquals(View.GONE, fixture.panel.getVisibility());
        PlayerSetting.putOsdDiagnostics(true);
        ReflectionHelpers.setField(fixture.controller, "controlsVisible", true);
        fixture.bind(fixture.player);
        assertEquals(View.GONE, fixture.panel.getVisibility());
        ReflectionHelpers.setField(fixture.controller, "controlsVisible", false);
        ReflectionHelpers.setField(fixture.controller, "diagnosticsVisible", false);
        fixture.bind(fixture.player);
        assertEquals(View.GONE, fixture.panel.getVisibility());
        assertEquals(0, fixture.content.sizeReads);
        fixture.resize(720, 1280);
        ReflectionHelpers.setField(fixture.controller, "diagnosticsVisible", true);
        fixture.bind(fixture.player);
        fixture.assertDiagnosticsSize(8f);
        fixture.assertText("State: playing\nDevice: TV", "Device: TV", View.GONE, View.VISIBLE);
        assertEquals(1, fixture.content.sizeReads);
    }

    @Test
    public void bothEntrypointsRepairExternallyChangedTextSizes() {
        Fixture fixture = new Fixture();
        fixture.main.setTextSize(32f);
        fixture.extra.setTextSize(28f);
        fixture.bind(fixture.player);
        fixture.assertDiagnosticsSize(10.2f);
        fixture.main.setTextSize(3f);
        fixture.extra.setTextSize(4f);
        fixture.bindTextSize(14f);
        fixture.assertDiagnosticsSize(10.2f);
        assertEquals(2, fixture.content.sizeReads);
    }

    private static final class Fixture {
        final PlayerManager player = new PlayerManager(null);
        final View root;
        final View panel;
        final TextView main;
        final TextView extra;
        final PlayerOsdController controller;
        final SizeObserver content;

        Fixture() { this(14f); }

        Fixture(float miniSp) {
            var context = new ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.Theme_App);
            root = LayoutInflater.from(context).inflate(R.layout.view_player_osd, null, false);
            panel = root.findViewById(R.id.osdDiagnosticsPanel);
            main = root.findViewById(R.id.osdDiagnostics);
            extra = root.findViewById(R.id.osdDiagnosticsExtra);
            controller = new PlayerOsdController(root, root.findViewById(R.id.osdTopLeft), root.findViewById(R.id.osdTopRight),
                    root.findViewById(R.id.osdBottomLeft), root.findViewById(R.id.osdBottomRight), main,
                    root.findViewById(R.id.osdMiniProgress), new PlayerOsdController.Source() {
                        @Override
                        public PlayerManager getPlayer() { return player; }

                        @Override
                        public String getTitle() { return ""; }
                    }, miniSp);
            content = Shadow.extract(controller);
            ReflectionHelpers.setField(controller, "diagnosticsVisible", true);
            resize(1280, 720);
        }

        void resize(int width, int height) {
            root.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
            root.layout(0, 0, width, height);
        }

        void bind(PlayerManager player) {
            ReflectionHelpers.callInstanceMethod(controller, "setDiagnosticsPanel",
                    ReflectionHelpers.ClassParameter.from(PlayerManager.class, player));
        }

        void bindTextSize(float sp) {
            ReflectionHelpers.callInstanceMethod(controller, "setTextSize",
                    ReflectionHelpers.ClassParameter.from(float.class, sp));
        }

        void assertDiagnosticsSize(float sp) {
            float px = sp * root.getResources().getDisplayMetrics().scaledDensity;
            assertEquals(px, main.getTextSize(), 0.001f);
            assertEquals(px, extra.getTextSize(), 0.001f);
        }

        void assertText(String mainText, String extraText, int extraVisibility, int panelVisibility) {
            assertEquals(mainText, main.getText().toString());
            assertEquals(extraText, extra.getText().toString());
            assertEquals(extraVisibility, extra.getVisibility());
            assertEquals(panelVisibility, panel.getVisibility());
        }
    }

    @Implements(PlayerOsdController.class)
    public static class SizeObserver extends PlayerOsdDiagnosticsTextBindingTest.DiagnosticsSourceShadow {
        int sizeReads;
        @RealObject PlayerOsdController real;

        @Implementation
        protected float getDiagnosticsSp() {
            sizeReads++;
            return Shadow.directlyOn(real, PlayerOsdController.class, "getDiagnosticsSp");
        }
    }
}
