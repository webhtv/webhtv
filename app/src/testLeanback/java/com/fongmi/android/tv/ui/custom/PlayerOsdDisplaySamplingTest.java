package com.fongmi.android.tv.ui.custom;

import android.content.Context;
import android.hardware.display.DisplayManager;
import android.util.AttributeSet;
import android.view.Display;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.FrameLayout;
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
import org.robolectric.shadow.api.Shadow;
import org.robolectric.shadows.ShadowDisplay;
import org.robolectric.shadows.ShadowDisplayManager;
import org.robolectric.util.ReflectionHelpers;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = App.class, shadows = {
        PlayerOsdNetworkStrategyTest.PlayerShadow.class,
        PlayerOsdNetworkStrategyTest.ControllerShadow.class,
        PlayerOsdNetworkStrategyTest.GpuShadow.class,
        PlayerOsdNetworkStrategyTest.ResourceShadow.class,
        PlayerOsdDisplaySamplingTest.CountingDisplayShadow.class})
@ConscryptMode(ConscryptMode.Mode.OFF)
public class PlayerOsdDisplaySamplingTest {

    private boolean originalDiagnostics;
    private Locale originalLocale;
    private final List<Integer> displayIds = new ArrayList<>();

    @Before
    public void enableDiagnostics() {
        originalDiagnostics = PlayerSetting.isOsdDiagnostics();
        originalLocale = Locale.getDefault();
        PlayerSetting.putOsdDiagnostics(true);
        Locale.setDefault(Locale.US);
    }

    @After
    public void restoreState() {
        PlayerSetting.putOsdDiagnostics(originalDiagnostics);
        Locale.setDefault(originalLocale);
        for (int id : displayIds) ShadowDisplayManager.removeDisplay(id);
        displayIds.clear();
    }

    @Test
    public void refreshCounterDelegatesToRobolectricsRealDisplayBehavior() {
        Display display = createDisplay();
        CountingDisplayShadow shadow = Shadow.extract(display);
        shadow.setRefreshRate(55.5f);
        shadow.reads = 0;
        assertEquals(55.5f, display.getRefreshRate(), 0f);
        assertEquals(1, shadow.reads);
    }

    @Test
    public void fiveRefreshesQueryOneDisplayAndRefreshRateEach() {
        Fixture fixture = new Fixture();
        for (int i = 0; i < 5; i++) fixture.bind(fixture.player);
        fixture.assertCurrent("current 60 Hz");
        System.out.println("c48-display binds=5 displayReads=" + fixture.root.displayReads
                + " refreshReads=" + fixture.displayShadow.reads);
        assertEquals("one display lookup per screen diagnostics refresh", 5, fixture.root.displayReads);
        assertEquals("one current refresh rate per screen diagnostics refresh", 5, fixture.displayShadow.reads);
    }

    @Test
    public void rateAndDisplayChangesAreReadAgainOnTheNextRefresh() {
        Fixture fixture = new Fixture();
        fixture.bind(fixture.player);
        fixture.assertCurrent("current 60 Hz");
        fixture.displayShadow.setRefreshRate(59.94f);
        fixture.bind(fixture.player);
        fixture.assertCurrent("current 59.94 Hz");
        Display replacement = createDisplay();
        CountingDisplayShadow replacementShadow = Shadow.extract(replacement);
        replacementShadow.setRefreshRate(75f);
        replacementShadow.reads = 0;
        fixture.root.display = replacement;
        fixture.bind(fixture.player);
        fixture.assertCurrent("current 75 Hz");
        assertEquals(3, fixture.root.displayReads);
        assertEquals(2, fixture.displayShadow.reads);
        assertEquals(1, replacementShadow.reads);
    }

    @Test
    public void missingDisplayKeepsMetricsFallbackAndRecovers() {
        Fixture fixture = new Fixture();
        fixture.root.display = null;
        fixture.bind(fixture.player);
        assertTrue(fixture.screenText(), fixture.screenText().startsWith("app "));
        fixture.assertCurrent("");
        assertEquals(0, fixture.displayShadow.reads);
        fixture.root.display = fixture.display;
        fixture.displayShadow.setRefreshRate(50f);
        fixture.bind(fixture.player);
        fixture.assertCurrent("current 50 Hz");
        assertEquals(2, fixture.root.displayReads);
        assertEquals(1, fixture.displayShadow.reads);
    }

    @Test
    public void nonpositiveAndNonfiniteRatesKeepExistingFormattingRules() {
        Fixture fixture = new Fixture();
        float[] rates = {0f, -1f, Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY};
        String[] displays = {"", "", "current NaN Hz", "current ∞ Hz", ""};
        for (int i = 0; i < rates.length; i++) {
            fixture.displayShadow.setRefreshRate(rates[i]);
            fixture.bind(fixture.player);
            fixture.assertCurrent(displays[i]);
        }
        assertEquals(rates.length, fixture.root.displayReads);
        assertEquals(rates.length, fixture.displayShadow.reads);
    }

    @Test
    public void hiddenAndMissingPlayerPathsReadNothingUntilRestored() {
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
        assertEquals(0, fixture.root.displayReads);
        assertEquals(0, fixture.displayShadow.reads);
        ReflectionHelpers.setField(fixture.controller, "diagnosticsVisible", true);
        fixture.bind(fixture.player);
        fixture.assertCurrent("current 60 Hz");
        assertEquals(View.VISIBLE, fixture.panel.getVisibility());
        assertEquals(1, fixture.root.displayReads);
        assertEquals(1, fixture.displayShadow.reads);
    }

    private Display createDisplay() {
        int id = ShadowDisplayManager.addDisplay("w1280dp-h720dp");
        displayIds.add(id);
        DisplayManager manager = (DisplayManager) RuntimeEnvironment.getApplication()
                .getSystemService(Context.DISPLAY_SERVICE);
        return manager.getDisplay(id);
    }

    private final class Fixture {
        final PlayerManager player = new PlayerManager(null);
        final CountingRoot root;
        final Display display = createDisplay();
        final CountingDisplayShadow displayShadow = Shadow.extract(display);
        final PlayerOsdController controller;
        final TextView extra;
        final View panel;

        Fixture() {
            Context context = new ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.Theme_App);
            LayoutInflater inflater = LayoutInflater.from(context).cloneInContext(context);
            inflater.setFactory2(new LayoutInflater.Factory2() {
                @Override
                public View onCreateView(View parent, String name, Context context, AttributeSet attrs) {
                    return parent == null && name.equals("FrameLayout") ? new CountingRoot(context, attrs) : null;
                }

                @Override
                public View onCreateView(String name, Context context, AttributeSet attrs) {
                    return onCreateView(null, name, context, attrs);
                }
            });
            root = (CountingRoot) inflater.inflate(R.layout.view_player_osd, null, false);
            extra = root.findViewById(R.id.osdDiagnosticsExtra);
            panel = root.findViewById(R.id.osdDiagnosticsPanel);
            root.display = display;
            displayShadow.setRefreshRate(60f);
            controller = new PlayerOsdController(root, root.findViewById(R.id.osdTopLeft), root.findViewById(R.id.osdTopRight),
                    root.findViewById(R.id.osdBottomLeft), root.findViewById(R.id.osdBottomRight),
                    root.findViewById(R.id.osdDiagnostics), root.findViewById(R.id.osdMiniProgress),
                    new PlayerOsdController.Source() {
                        @Override
                        public PlayerManager getPlayer() { return player; }

                        @Override
                        public String getTitle() { return ""; }
                    }, 14f);
            ReflectionHelpers.setField(controller, "diagnosticsVisible", true);
            root.measure(View.MeasureSpec.makeMeasureSpec(1280, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY));
            root.layout(0, 0, 1280, 720);
            root.displayReads = 0;
            displayShadow.reads = 0;
        }

        void bind(PlayerManager player) {
            ReflectionHelpers.callInstanceMethod(controller, "setDiagnosticsPanel",
                    ReflectionHelpers.ClassParameter.from(PlayerManager.class, player));
        }

        String screenText() {
            for (String line : extra.getText().toString().split("\n")) {
                if (line.startsWith("屏幕  ")) return line.substring("屏幕  ".length());
            }
            fail("missing screen diagnostics row");
            return "";
        }

        void assertCurrent(String expected) {
            for (String part : screenText().split(" / ")) {
                if (!part.startsWith("current ")) continue;
                assertEquals(expected, part);
                return;
            }
            assertEquals("unexpectedly missing current refresh-rate text", "", expected);
        }
    }

    public static class CountingRoot extends FrameLayout {
        Display display;
        int displayReads;

        public CountingRoot(Context context, AttributeSet attrs) { super(context, attrs); }

        @Override
        public Display getDisplay() { displayReads++; return display; }
    }

    @Implements(Display.class)
    public static class CountingDisplayShadow extends ShadowDisplay {
        int reads;

        @Implementation
        protected float getRefreshRate() {
            reads++;
            return super.getRefreshRate();
        }
    }
}
