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
        PlayerOsdDiagnosticsTextBindingTest.DiagnosticsSourceShadow.class,
        PlayerOsdDiagnosticsTextBindingTest.PlayerShadow.class,
        PlayerOsdDiagnosticsConcatTest.ConcatObserver.class})
@ConscryptMode(ConscryptMode.Mode.OFF)
public class PlayerOsdDiagnosticsConcatTest {

    private boolean originalDiagnostics;

    @Before
    public void enableDiagnostics() {
        originalDiagnostics = PlayerSetting.isOsdDiagnostics();
        PlayerSetting.putOsdDiagnostics(true);
        ConcatObserver.calls = 0;
    }

    @After
    public void restoreSettings() {
        PlayerSetting.putOsdDiagnostics(originalDiagnostics);
        ConcatObserver.calls = 0;
    }

    @Test
    public void observerCallsThroughToTheRealConcatenationMethod() throws Exception {
        Class<?> type = Class.forName(PlayerOsdController.class.getName() + "$DiagnosticsText");
        var constructor = type.getDeclaredConstructor(String.class, String.class);
        constructor.setAccessible(true);
        Object text = constructor.newInstance("State: playing", "Device: TV");
        String merged = ReflectionHelpers.callInstanceMethod(text, "all");
        assertEquals("State: playing\nDevice: TV", merged);
        assertEquals("the observer must see an actual all() invocation", 1, ConcatObserver.calls);
    }

    @Test
    public void landscapeDoesNotCombineColumnsOnlyToCheckVisibility() {
        Fixture fixture = new Fixture();
        for (int i = 0; i < 5; i++) fixture.bind(fixture.player);
        fixture.assertText("State: playing", "Device: TV", View.VISIBLE, View.VISIBLE);
        assertEquals(5, fixture.content.reads);
        System.out.println("c43-concat orientation=landscape binds=5 allCalls=" + ConcatObserver.calls);
        assertEquals(0, ConcatObserver.calls);
    }

    @Test
    public void portraitCombinesColumnsOnlyOncePerFreshBinding() {
        Fixture fixture = new Fixture();
        fixture.resize(720, 1280);
        for (int i = 0; i < 5; i++) fixture.bind(fixture.player);
        fixture.assertText("State: playing\nDevice: TV", "Device: TV", View.GONE, View.VISIBLE);
        assertEquals(5, fixture.content.reads);
        System.out.println("c43-concat orientation=portrait binds=5 allCalls=" + ConcatObserver.calls);
        assertEquals(5, ConcatObserver.calls);
    }

    @Test
    public void nullEmptySingleColumnAndWhitespaceKeepOriginalVisibility() {
        String[][] cases = {
                {null, null, "", "", "", "gone"},
                {"", "", "", "", "", "gone"},
                {null, "", "", "", "", "gone"},
                {"", null, "", "", "", "gone"},
                {"State", null, "State", "State", "", "visible"},
                {"State", "", "State", "State", "", "visible"},
                {"", "Device", "", "\nDevice", "Device", "visible"},
                {null, "Device", "", "null\nDevice", "Device", "visible"},
                {" ", "", " ", " ", "", "visible"},
                {"", " ", "", "\n ", " ", "visible"}
        };
        for (boolean landscape : new boolean[]{true, false}) {
            Fixture fixture = new Fixture();
            fixture.resize(landscape ? 1280 : 720, landscape ? 720 : 1280);
            for (String[] scenario : cases) {
                fixture.content.main = scenario[0];
                fixture.content.extra = scenario[1];
                fixture.bind(fixture.player);
                int panelVisibility = scenario[5].equals("gone") ? View.GONE : View.VISIBLE;
                int extraVisibility = landscape && !scenario[4].isEmpty() ? View.VISIBLE : View.GONE;
                fixture.assertText(scenario[landscape ? 2 : 3], scenario[4], extraVisibility, panelVisibility);
            }
        }
    }

    @Test
    public void orientationAndContentChangesDoNotReuseStaleCombinedText() {
        Fixture fixture = new Fixture();
        fixture.bind(fixture.player);
        fixture.assertText("State: playing", "Device: TV", View.VISIBLE, View.VISIBLE);
        fixture.resize(720, 1280);
        fixture.bind(fixture.player);
        fixture.assertText("State: playing\nDevice: TV", "Device: TV", View.GONE, View.VISIBLE);
        fixture.content.main = "State: paused";
        fixture.content.extra = "";
        fixture.bind(fixture.player);
        fixture.assertText("State: paused", "", View.GONE, View.VISIBLE);
        fixture.content.main = "";
        fixture.bind(fixture.player);
        fixture.assertText("", "", View.GONE, View.GONE);
        fixture.content.main = "State: ready";
        fixture.content.extra = "Device: other TV";
        fixture.resize(1280, 720);
        fixture.bind(fixture.player);
        fixture.assertText("State: ready", "Device: other TV", View.VISIBLE, View.VISIBLE);
        assertEquals(5, fixture.content.reads);
        assertEquals(3, ConcatObserver.calls);
    }

    @Test
    public void hiddenPathsDoNotReadOrCombineUntilFreshContentReturns() {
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
        assertEquals(0, fixture.content.reads);
        assertEquals(0, ConcatObserver.calls);
        ReflectionHelpers.setField(fixture.controller, "controlsVisible", false);
        fixture.content.main = "State: ready";
        fixture.bind(fixture.player);
        fixture.assertText("State: ready", "Device: TV", View.VISIBLE, View.VISIBLE);
        assertEquals(1, fixture.content.reads);
        assertEquals(0, ConcatObserver.calls);
    }

    private static final class Fixture {
        final PlayerManager player = new PlayerManager(null);
        final View root;
        final View panel;
        final TextView main;
        final TextView extra;
        final PlayerOsdController controller;
        final PlayerOsdDiagnosticsTextBindingTest.DiagnosticsSourceShadow content;

        Fixture() {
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
                    }, 14f);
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

        void assertText(String mainText, String extraText, int extraVisibility, int panelVisibility) {
            assertEquals(mainText, main.getText().toString());
            assertEquals(extraText, extra.getText().toString());
            assertEquals(extraVisibility, extra.getVisibility());
            assertEquals(panelVisibility, panel.getVisibility());
        }
    }

    @Implements(className = "com.fongmi.android.tv.ui.custom.PlayerOsdController$DiagnosticsText", isInAndroidSdk = false)
    public static class ConcatObserver {
        static int calls;
        @RealObject Object real;

        @Implementation
        protected String all() {
            calls++;
            return Shadow.directlyOn(real, real.getClass().getName(), "all");
        }
    }
}
